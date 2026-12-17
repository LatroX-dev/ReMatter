package dev.latrox.rematter.chemistry;

import dev.latrox.rematter.automation.AutomationPort;
import dev.latrox.rematter.automation.AutomationRecipeCatalogue;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A strictly positive weight that cannot increase on any edge also bounds arbitrary
 * combinations of those edges. This only covers closed catalogue routes. Environmental
 * sources, external machines and crafting recipes must be accounted for separately.
 */
class ClosedCycleBalanceTest {
    private static final ChemistryRegistry REGISTRY = ShippedChemistry.standalone();
    private static final SubstanceId ARCANIUM = SubstanceId.parse("rematter:arcanium");

    private static long weight(Map<SubstanceKey, Long> matter) {
        long value = 0;
        for (var entry : REGISTRY.elementAmounts(matter).entrySet()) {
            // Recovering amethyst uses one arcanium and one vitalium per SiO2.
            // Two positive units for arcanium cover the second oxygen in that route.
            long units = ARCANIUM.equals(entry.getKey()) ? 2 : 1;
            value = Math.addExact(value, Math.multiplyExact(units, entry.getValue()));
        }
        assertTrue(value > 0);
        return value;
    }

    @Test void noClosedTransformationCreatesWeightEvenAcrossIndustrialTransmutations() {
        for (var process : REGISTRY.processes()) {
            assertTrue(weight(process.inputs()) >= weight(process.outputs()), process.id()::toString);
        }
    }

    @Test void closedItemCyclesIncludeAllCanonicalAlternatives() {
        var policy = REGISTRY.synthesisPolicy();
        for (var profile : REGISTRY.profiles()) {
            var id = policy.canonicalTarget(profile.itemId());
            if (!policy.allowsItem(id)) continue;
            var target = REGISTRY.profile(id).orElseThrow();
            // Compare whole batches at their common multiple without rounding.
            long paid = Math.multiplyExact(weight(target.synthesisMatter()), profile.itemCount());
            long recovered = Math.multiplyExact(weight(profile.matter()), target.itemCount());
            assertTrue(paid >= recovered, () -> id + " to " + profile.itemId() + " gained " + (recovered - paid));
        }
    }

    @Test void automatedBatchesCannotGainWeightWhenRoutedThroughItemsOrFluids() {
        for (var route : AutomationRecipeCatalogue.chemistry(REGISTRY, id -> true, id -> true)) {
            long cost = transferWeight(route.inputs());
            long earned = transferWeight(route.outputs());
            assertTrue(cost >= earned, () -> route.id() + " gained " + (earned - cost));
        }
    }

    private static long transferWeight(Map<AutomationPort.Resource, Long> resources) {
        long total = 0;
        for (var entry : resources.entrySet()) {
            var key = entry.getKey();
            long amount = entry.getValue();
            long value = switch (key.kind()) {
                case MATTER -> weight(Map.of(key.matterKey(), amount));
                case ITEM -> {
                    var item = REGISTRY.profile(key.id()).orElseThrow();
                    assertEquals(0, amount % item.itemCount(), key.id());
                    yield Math.multiplyExact(amount / item.itemCount(), weight(item.matter()));
                }
                case FLUID -> {
                    var fluid = REGISTRY.fluidProfile(key.id()).orElseThrow();
                    assertEquals(0, amount % fluid.amount(), key.id());
                    yield Math.multiplyExact(amount / fluid.amount(), weight(fluid.matter()));
                }
            };
            total = Math.addExact(total, value);
        }
        return total;
    }
}
