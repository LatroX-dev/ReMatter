package dev.latrox.rematter.compat.ae2;

import dev.latrox.rematter.automation.AutomationPort;
import dev.latrox.rematter.automation.AutomationRecipeCatalogue;
import dev.latrox.rematter.automation.OrderLedger;
import dev.latrox.rematter.automation.OrderLedgerCodec;
import dev.latrox.rematter.chemistry.ShippedChemistry;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RecipePatternsTest {
    private static AutomationPort.Recipe recipe() {
        return new AutomationPort.Recipe("rematter:test/process", "revision-1", "reactor",
                Map.of(AutomationPort.Resource.item("minecraft:iron_ingot"), 2L,
                        AutomationPort.Resource.fluid("minecraft:water"), 1_000L,
                        new AutomationPort.Resource(AutomationPort.Kind.MATTER, "missing:retained", "gas"), 9_007_199_254_740_993L),
                Map.of(AutomationPort.Resource.item("minecraft:gold_ingot"), 1L,
                        new AutomationPort.Resource(AutomationPort.Kind.MATTER, "missing:retained", "liquid"), 3L), 4_000, 80);
    }

    @Test void completeRecipeSurvivesWithoutALoadedHostOrSubstanceDefinition() {
        assertEquals(recipe(), RecipePatterns.decode(RecipePatterns.encode(recipe())));
    }

    @Test void numericTypesAndUnknownFieldsCannotChangeAStoredRecipe() {
        var numeric = RecipePatterns.encode(recipe());
        numeric.putDouble("energy", 4_000);
        assertThrows(IllegalArgumentException.class, () -> RecipePatterns.decode(numeric));
        var extra = RecipePatterns.encode(recipe());
        extra.putBoolean("free", true);
        assertThrows(IllegalArgumentException.class, () -> RecipePatterns.decode(extra));
        var future = RecipePatterns.encode(recipe());
        future.putInt("schema", 2);
        assertThrows(IllegalArgumentException.class, () -> RecipePatterns.decode(future));
    }

    @Test void duplicateAndFractionalInputRowsAreRejected() {
        var duplicate = RecipePatterns.encode(recipe());
        var rows = duplicate.getList("inputs").orElseThrow();
        rows.add(rows.getCompound(0).orElseThrow().copy());
        assertThrows(IllegalArgumentException.class, () -> RecipePatterns.decode(duplicate));
        var fractional = RecipePatterns.encode(recipe());
        fractional.getList("inputs").orElseThrow().getCompound(0).orElseThrow().putDouble("amount", 1.5);
        assertThrows(IllegalArgumentException.class, () -> RecipePatterns.decode(fractional));
    }

    @Test void phaseAndRecipeRevisionRemainInTheDefinition() {
        var original = recipe();
        var revised = new AutomationPort.Recipe(original.id(), "revision-2", original.workerKind(), original.inputs(),
                original.outputs(), original.energy(), original.ticks());
        assertNotEquals(RecipePatterns.encode(original), RecipePatterns.encode(revised));
        var decoded = RecipePatterns.decode(RecipePatterns.encode(original));
        assertTrue(decoded.inputs().containsKey(new AutomationPort.Resource(AutomationPort.Kind.MATTER, "missing:retained", "gas")));
        assertFalse(decoded.inputs().containsKey(new AutomationPort.Resource(AutomationPort.Kind.MATTER, "missing:retained", "liquid")));
    }

    @Test void restoringCpuPatternsKeepsTheServerRevisionForEveryGatedRecipe() {
        int gated = 0;
        var catalogue = AutomationRecipeCatalogue.chemistry(ShippedChemistry.standalone(), item -> true, fluid -> true);
        for (var live : catalogue) {
            if (live.requiredTier() == 1 && live.requiresAdvancement().isEmpty()) continue;
            var restored = RecipePatterns.decode(RecipePatterns.encode(live));
            assertTrue(RecipePatterns.matchesRevision(live, restored), live.id());
            assertEquals(RecipePatterns.encode(live), RecipePatterns.encode(restored));
            var changed = AutomationRecipeCatalogue.recipe(live.id(), live.workerKind(), live.inputs(), live.outputs(),
                    live.energy(), live.ticks(), live.requiresAdvancement(), live.requiredTier() == 1 ? 2 : 1);
            assertFalse(RecipePatterns.matchesRevision(changed, restored));
            gated++;
        }
        assertTrue(gated > 0);
    }

    @Test void individualPatternPushesFillAndDrainTheQueueWithoutDoubleWithdrawal() {
        var input = AutomationPort.Resource.item("minecraft:iron_ingot");
        var output = AutomationPort.Resource.matter(dev.latrox.rematter.chemistry.BuiltinChemistry.IRON);
        var live = AutomationRecipeCatalogue.recipe("rematter:test/decompose", "decomposer",
                Map.of(input, 1L), Map.of(output, 1000L), 4000, 20);
        var restored = RecipePatterns.decode(RecipePatterns.encode(live));
        var worker = UUID.randomUUID();
        var ledger = new OrderLedger();
        long received = 0;
        for (int group = 0; group < 64; group++) {
            for (int i = 0; i < OrderLedger.MAX_ORDERS; i++) {
                assertTrue(ledger.accept(live, 1, restored.inputs(), AutomationPort.Action.EXECUTE));
            }
            assertFalse(ledger.accept(live, 1, restored.inputs(), AutomationPort.Action.EXECUTE));
            ledger = OrderLedgerCodec.readBytes(OrderLedgerCodec.writeBytes(ledger)).ledger().orElseThrow();
            for (var order : ledger.snapshot().orders()) {
                assertTrue(ledger.claim(order.id(), worker, live.revision()));
                assertTrue(ledger.advance(order.id(), worker, live.revision(), live.ticks()));
                assertTrue(ledger.complete(order.id(), worker, live.revision()));
                assertFalse(ledger.complete(order.id(), worker, live.revision()));
            }
            for (var delivery : ledger.pendingOutputs()) {
                assertEquals(output, delivery.resource());
                assertTrue(ledger.beginDelivery(delivery.orderId(), output, delivery.amount()));
                ledger.finishDelivery(delivery.orderId(), output, delivery.amount());
                received += delivery.amount();
            }
            assertTrue(ledger.isEmpty());
        }
        assertEquals(64L * OrderLedger.MAX_ORDERS * 1000, received);
    }
}
