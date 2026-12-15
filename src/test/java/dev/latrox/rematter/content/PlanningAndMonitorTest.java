package dev.latrox.rematter.content;

import static org.junit.jupiter.api.Assertions.*;

import dev.latrox.rematter.chemistry.*;
import dev.latrox.rematter.content.monitor.MonitorRows;
import dev.latrox.rematter.content.planning.ProductionIndex;
import java.math.BigInteger;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PlanningAndMonitorTest {
    @Test
    void visiblePrefixMatchesStableSortAcrossTiesAndLongNetworks() {
        record Reading(int index, int amount) {}
        Random random = new Random(593);
        for (int limit = 3; limit <= 6; limit++) {
            for (int sign : List.of(-1, 1)) {
                Comparator<Reading> order = Comparator.comparingInt(r -> r.amount * sign);
                var rows = new MonitorRows<>(limit, order);
                var expected = new ArrayList<Reading>();
                for (int i = 0; i < 8192; i++) {
                    var r = new Reading(i, random.nextInt(50));
                    rows.offer(r);
                    expected.add(r);
                    if (i < 9 || i == 8191) {
                        assertEquals(expected.stream().sorted(order).limit(limit).toList(), rows.visible());
                    }
                }
            }
        }
    }

    @Test
    void compositionIndexKeepsRationalRatiosPhasesAndReloadsDistinct() {
        var builder = ChemistryRegistry.builder();
        BuiltinChemistry.create().substances().forEach(builder::addSubstance);
        var matter = Map.of(BuiltinChemistry.IRON, 6L, BuiltinChemistry.WATER, 9L);
        builder.addProfile(new MaterialProfile("test:a", matter, 1, 1, 1));
        builder.addProfile(new MaterialProfile("test:b", Map.of(BuiltinChemistry.IRON, 4L, BuiltinChemistry.WATER, 6L), 1, 1, 1));
        builder.addProfile(new MaterialProfile("test:c", Map.of(BuiltinChemistry.IRON, 6L, BuiltinChemistry.STEAM, 9L), 1, 1, 1));
        builder.allowSynthesis("test:a", SynthesisCategory.RAW_MATERIAL);
        builder.canonicalAliases(Map.of("test:b", "test:a"));
        var registry = builder.build();
        var index = ProductionIndex.of(registry);
        assertSame(index, ProductionIndex.of(registry));
        assertEquals(List.of("test:a", "test:b"), index.equivalents("test:a"));
        long large = Long.MAX_VALUE / 6;
        assertEquals(List.of("test:a", "test:b"), index.sameComposition(
                Map.of(BuiltinChemistry.IRON, large * 2, BuiltinChemistry.WATER, large * 3)));
        assertTrue(index.sameComposition(Map.of(BuiltinChemistry.IRON, large * 2 + 1,
                BuiltinChemistry.WATER, large * 3)).isEmpty());
        assertTrue(ProductionIndex.of(BuiltinChemistry.create()).sameComposition(matter).isEmpty());
    }

    @Test
    void shippedRecipeAndSourceSelectionKeepsOriginalOrder() {
        var registry = ShippedChemistry.standalone();
        var index = ProductionIndex.of(registry);
        for (var substance : registry.substances()) {
            for (var phase : substance.phases()) {
                var key = new SubstanceKey(substance.id(), phase);
                assertEquals(registry.processes().stream().filter(r -> r.outputs().containsKey(key)).toList(),
                        index.recipes(key));
                assertEquals(registry.environmentSources().stream().filter(r -> r.outputs().containsKey(key)).toList(),
                        index.sources(key));
            }
        }
    }

    @Test
    void longComparatorValuesStayMonotone() {
        for (long capacity : List.of(Long.MAX_VALUE, Long.MAX_VALUE - 10, Long.MAX_VALUE / 2)) {
            for (int i = 1; i < 100; i++) {
                long value = capacity / 100 * i;
                int expected = 1 + BigInteger.valueOf(value).multiply(BigInteger.valueOf(14))
                        .divide(BigInteger.valueOf(capacity)).intValueExact();
                assertEquals(expected, MachineComparators.scale(value, capacity));
            }
        }
    }

    @Test
    void branchingGraphWithoutAnyFeedstockCannotProducePartialAutomatedRoute() {
        var b = ChemistryRegistry.builder();
        BuiltinChemistry.create().substances().forEach(b::addSubstance);
        var previous = BuiltinChemistry.CARBON;
        for (int depth = 1; depth <= 6; depth++) {
            var next = SubstanceKey.of("test:carbon_" + depth, Phase.SOLID);
            b.addSubstance(new SubstanceDefinition(next.id(), "test", "C", SubstanceKind.COMPOUND,
                    new Composition(Map.of(BuiltinChemistry.CARBON.id(), 1L)), Set.of(Phase.SOLID)));
            for (int path = 0; path < 12; path++) {
                b.addProcess(new ProcessRecipe(SubstanceId.parse("test:process_" + depth + "_" + path),
                        ProcessType.REACTION, Map.of(previous, 1000L), Map.of(next, 1000L), 100 + path, 1));
            }
            previous = next;
        }
        var ctx = new SynthesisRoutePlanner.Context(b.build(), null, null, null, List.of(),
                Map.of(), Map.of(), false, null, null, "minecraft:overworld");
        var result = assertTimeout(Duration.ofSeconds(5), () -> SynthesisRoutePlanner.plan(ctx,
                TerminalBatchPlanner.TargetKind.SUBSTANCE, "test:carbon_6", "solid", 1));
        assertTrue(result.automatedRoutes().isEmpty());
    }
}
