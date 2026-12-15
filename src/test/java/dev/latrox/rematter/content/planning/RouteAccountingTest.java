package dev.latrox.rematter.content.planning;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.MachineKind;
import dev.latrox.rematter.content.SynthesisRoutePlanner.ProcessStep;
import dev.latrox.rematter.content.TerminalBatchPlanner;
import java.math.BigInteger;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RouteAccountingTest {
    private static final SubstanceKey WATER = SubstanceKey.of("rematter:water", Phase.LIQUID);
    private static final SubstanceKey SILICA = SubstanceKey.of("rematter:silica", Phase.SOLID);

    @Test
    void repeatedStepAcceptsExactLimitAndPreservesPreviousEntryOnFailure() {
        var steps = new LinkedHashMap<String, ProcessStep>();
        int limit = TerminalBatchPlanner.MAX_STEP_BATCHES;
        assertTrue(RouteAccounting.mergeStepBounded(steps, step(limit - 1, 20L)));
        assertTrue(RouteAccounting.mergeStepBounded(steps, step(1, 5L)));
        var merged = steps.firstEntry().getValue();
        assertEquals(limit, merged.batches());
        assertEquals(25L, merged.energy());
        assertFalse(RouteAccounting.mergeStepBounded(steps, step(1, 1L)));
        assertSame(merged, steps.firstEntry().getValue());

        steps.clear();
        var original = step(1, Long.MAX_VALUE);
        assertTrue(RouteAccounting.mergeStepBounded(steps, original));
        assertThrows(ArithmeticException.class, () -> RouteAccounting.mergeStepBounded(steps, step(1, 1L)));
        assertSame(original, steps.firstEntry().getValue());
    }

    private static ProcessStep step(int batches, long energy) {
        return new ProcessStep(MachineKind.REACTOR, "rematter:example", batches, energy, 1, 0, "", "");
    }

    @Test
    void sharedOutputAccountingCreditsOnlyUnusedProducts() {
        var products = Map.of(WATER, 7L, SILICA, 10L);
        var remaining = new HashMap<>(Map.of(SILICA, 13L));
        var surplus = new HashMap<>(Map.of(WATER, 1L));
        RouteAccounting.applyProduction(products, 2, remaining, surplus);
        assertTrue(remaining.isEmpty());
        assertEquals(Map.of(WATER, 15L, SILICA, 7L), surplus);
        var stock = new HashMap<>(Map.of(WATER, 1L));
        RouteAccounting.creditOutputs(products, 2, SILICA, 13L, stock);
        assertEquals(surplus, stock);
    }

    @Test
    void purityAndTotalsRemainExactBeyondLongRange() {
        var total = RouteAccounting.sumMatterExact(Map.of(WATER, Long.MAX_VALUE, SILICA, Long.MAX_VALUE));
        var half = BigInteger.valueOf(Long.MAX_VALUE);
        assertEquals(half.shiftLeft(1), total);
        assertEquals(50, RouteAccounting.purityPercentExact(half, total, 0));
        assertEquals(1, RouteAccounting.purityPercentExact(BigInteger.ONE, BigInteger.valueOf(200), 0));
        assertEquals(0, RouteAccounting.purityPercentExact(BigInteger.ONE, BigInteger.valueOf(201), 0));
    }
}
