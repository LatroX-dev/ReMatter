package dev.latrox.rematter.chemistry;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MatterBatchAllocationTest {
    private static final SubstanceKey LIME = SubstanceKey.of("rematter:calcium_oxide", Phase.SOLID);
    private static final SubstanceKey CALCIUM = SubstanceKey.of("rematter:calcium", Phase.SOLID);
    private static final SubstanceKey OXYGEN = SubstanceKey.of("rematter:oxygen", Phase.GAS);
    private static final Map<SubstanceKey, Long> INPUT = Map.of(LIME, 1_000L);
    private static final Map<SubstanceKey, Long> OUTPUT = Map.of(CALCIUM, 1_000L, OXYGEN, 500L);
    private static final VoidPolicy VOID_OXYGEN = VoidPolicy.only(Set.of(OXYGEN));

    @Test void electrolysisKeepsBothProductsRegardlessOfBayOrder() {
        for (boolean reverse : List.of(false, true)) {
            var general = new MatterInventory(1_000, 1);
            assertEquals(1_000, general.insert(LIME, 1_000));
            var calcium = new MatterInventory(1_000, 1, CALCIUM::equals);
            var cells = reverse ? List.of(calcium, general) : List.of(general, calcium);
            var network = new MatterNetworkInventory(cells, VOID_OXYGEN);
            var before = network.snapshot();
            var plan = network.planTransferKeys(INPUT, OUTPUT);
            assertNotNull(plan);
            assertTrue(plan.voidedKeys().isEmpty());
            assertEquals(List.of(general), plan.depositedByKey().get(OXYGEN));
            assertEquals(List.of(calcium), plan.depositedByKey().get(CALCIUM));
            assertEquals(before, network.snapshot());
            assertTrue(network.apply(INPUT, OUTPUT));
            assertEquals(Map.of(OXYGEN, 500L), general.contents());
            assertEquals(Map.of(CALCIUM, 1_000L), calcium.contents());
        }
    }

    @Test void electrolysisSplitsWithdrawalAndPlansOnlyTheExecutablePrefix() {
        var a = new MatterInventory(2_500, 2, Set.of(LIME, CALCIUM)::contains);
        var b = new MatterInventory(2_000, 2, Set.of(LIME, OXYGEN)::contains);
        assertEquals(2_000, a.insert(LIME, 2_000));
        assertEquals(2_000, b.insert(LIME, 2_000));
        var network = new MatterNetworkInventory(List.of(a, b));
        var before = network.snapshot();
        assertTrue(network.canApply(INPUT, OUTPUT));
        var plan = network.planTransferKeys(INPUT, OUTPUT, 2);
        assertNotNull(plan);
        assertEquals(1, plan.plannedLanes());
        assertEquals(List.of(a, b), plan.withdrawnByKey().get(LIME));
        assertEquals(List.of(a), plan.depositedByKey().get(CALCIUM));
        assertEquals(List.of(b), plan.depositedByKey().get(OXYGEN));
        assertTrue(plan.voidedKeys().isEmpty());
        assertEquals(before, network.snapshot());

        assertEquals(List.of(new MatterNetworkInventory.MemberActivity(a, true, true),
                new MatterNetworkInventory.MemberActivity(b, true, true)), network.applyTracked(INPUT, OUTPUT));
        assertEquals(Map.of(LIME, 1_500L, CALCIUM, 1_000L), a.contents());
        assertEquals(Map.of(LIME, 1_500L, OXYGEN, 500L), b.contents());
        assertEquals(4_500, network.total());
        var full = network.snapshot();
        assertFalse(network.apply(INPUT, OUTPUT));
        assertNull(network.planTransferKeys(INPUT, OUTPUT));
        assertEquals(full, network.snapshot());
    }

    @Test void partialOverflowReroutesRequiredProductAndDiscardsOnlyTheShortfall() {
        var shared = new MatterInventory(1_000, 2);
        var calcium = new MatterInventory(425, 1, CALCIUM::equals);
        var network = new MatterNetworkInventory(List.of(shared, calcium), VOID_OXYGEN);
        var plan = network.planTransferKeys(Map.of(), OUTPUT);
        assertNotNull(plan);
        assertEquals(Set.of(OXYGEN), plan.voidedKeys());
        assertEquals(List.of(shared), plan.depositedByKey().get(OXYGEN));
        assertEquals(List.of(shared, calcium), plan.depositedByKey().get(CALCIUM));
        assertTrue(network.apply(Map.of(), OUTPUT));
        assertEquals(Map.of(CALCIUM, 575L, OXYGEN, 425L), shared.contents());
        assertEquals(Map.of(CALCIUM, 425L), calcium.contents());
    }

    @Test void multipleLanesReferencePhysicalOwnersAndAgreeWithSequentialCommits() {
        var shared = new MatterInventory(2_000, 2);
        shared.insert(LIME, 2_000);
        var calcium = new MatterInventory(2_000, 1, CALCIUM::equals);
        var network = new MatterNetworkInventory(List.of(shared, calcium), VOID_OXYGEN);
        var before = network.snapshot();
        var plan = network.planTransferKeys(INPUT, OUTPUT, 3);
        assertNotNull(plan);
        assertEquals(2, plan.plannedLanes());
        assertEquals(List.of(shared, shared), plan.withdrawnByKey().get(LIME));
        assertEquals(List.of(shared, shared), plan.depositedByKey().get(OXYGEN));
        assertEquals(List.of(calcium, calcium), plan.depositedByKey().get(CALCIUM));
        assertTrue(plan.voidedKeys().isEmpty());
        assertEquals(before, network.snapshot());
        for (int i = 0; i < plan.plannedLanes(); i++) assertTrue(network.apply(INPUT, OUTPUT));
        assertFalse(network.apply(INPUT, OUTPUT));
        assertEquals(Map.of(OXYGEN, 1_000L), shared.contents());
        assertEquals(Map.of(CALCIUM, 2_000L), calcium.contents());
    }

    @Test void excessiveTypeSearchNeverCommitsAnUnprovenOverflowPlan() {
        var cell = new MatterInventory(1_000, 1);
        cell.insert(LIME, 1_000);
        var network = new MatterNetworkInventory(List.of(cell), VoidPolicy.any());
        var output = new java.util.TreeMap<SubstanceKey, Long>();
        for (int i = 0; i < 300; i++) output.put(SubstanceKey.of("test:product_" + i, Phase.SOLID), 1L);
        var before = network.snapshot();
        assertNull(network.planTransferKeys(INPUT, output));
        assertFalse(network.apply(INPUT, output));
        assertEquals(before, network.snapshot());
    }

    @Test void voidableProductsAlsoShareStorageWhenTheFlexibleCellComesFirst() {
        var shared = new MatterInventory(1_000, 1);
        var calcium = new MatterInventory(1_000, 1, CALCIUM::equals);
        var network = new MatterNetworkInventory(List.of(shared, calcium), VoidPolicy.any());
        assertTrue(network.apply(Map.of(), OUTPUT));
        assertEquals(OUTPUT, network.contents());
        assertEquals(500, shared.amount(OXYGEN));
    }

    @Test void relayRestrictionsBlockSplitWithoutTouchingAnyCell() {
        var a = new MatterInventory(2_500, 2, Set.of(LIME, CALCIUM)::contains);
        var b = new MatterInventory(2_000, 2, Set.of(LIME, OXYGEN)::contains);
        a.insert(LIME, 2_000);
        b.insert(LIME, 2_000);
        var depositOnly = new MatterNetworkInventory.MemberPolicy() {
            @Override public boolean canWithdraw(SubstanceKey key) { return false; }
            @Override public boolean canDeposit(SubstanceKey key) { return true; }
            @Override public boolean allowsAnyWithdraw() { return false; }
            @Override public boolean allowsAnyDeposit() { return true; }
        };
        var network = new MatterNetworkInventory(List.of(a, b), VOID_OXYGEN,
                List.of(MatterNetworkInventory.MemberPolicy.UNRESTRICTED, depositOnly), List.of());
        var before = network.snapshot();
        assertFalse(network.canApply(INPUT, OUTPUT));
        assertTrue(network.hasTypeSpace(INPUT, OUTPUT));
        assertNull(network.planTransferKeys(INPUT, OUTPUT));
        assertFalse(network.apply(INPUT, OUTPUT));
        assertEquals(before, network.snapshot());
    }

    @Test void nearLongLimitNeverOverflowsWhenCapacityComesFromWithdrawal() {
        var cell = new MatterInventory(Long.MAX_VALUE, 2);
        cell.insert(LIME, Long.MAX_VALUE);
        var network = new MatterNetworkInventory(List.of(cell), VOID_OXYGEN);
        var input = Map.of(LIME, Long.MAX_VALUE);
        var output = Map.of(CALCIUM, Long.MAX_VALUE - 1, OXYGEN, 1L);
        assertTrue(network.apply(input, output));
        assertEquals(output, cell.contents());
    }

    @Test void fullCellsNeedAnEligibleWithdrawalBeforeProbingDeposits() {
        var probes = new java.util.concurrent.atomic.AtomicInteger();
        var full = new MatterInventory(2_000, 2, key -> {
            if (CALCIUM.equals(key)) probes.incrementAndGet();
            return true;
        });
        full.insert(LIME, 2_000);
        var available = new MatterInventory(1_000);
        var network = new MatterNetworkInventory(List.of(full, available));
        var calcium = Map.of(CALCIUM, 1_000L);
        assertTrue(network.apply(Map.of(), calcium));
        assertEquals(0, probes.get(), "An unrelated full cell cannot be a deposit target");
        assertFalse(network.canApply(Map.of(), calcium));
        assertTrue(network.hasTypeSpace(Map.of(), calcium), "Type checks must ignore volume");
        assertTrue(network.apply(INPUT, calcium), "A partial withdrawal creates space without freeing a type");
        assertEquals(Map.of(LIME, 1_000L, CALCIUM, 1_000L), full.contents());
    }

    @Test void tinyCellsMatchExhaustiveDistributionAcrossFiltersTypeLimitsAndOverflowPolicies() {
        // A 2 -> 2 + 1 recipe has few enough assignments to enumerate independently of the flow solver.
        var input = Map.of(LIME, 2L);
        var output = Map.of(CALCIUM, 2L, OXYGEN, 1L);
        for (int a = 0; a < 32; a++) {
            for (int b = 0; b < 32; b++) {
                for (int mode = 0; mode < 4; mode++) {
                    var left = new SmallCell(a);
                    var right = new SmallCell(b);
                    var overflow = switch (mode) {
                        case 0 -> VoidPolicy.NONE;
                        case 1 -> VOID_OXYGEN;
                        case 2 -> VoidPolicy.only(Set.of(CALCIUM));
                        default -> VoidPolicy.any();
                    };
                    var network = new MatterNetworkInventory(List.of(left.create(), right.create()), overflow);
                    int best = maxStored(left, right, overflow);
                    String context = "cells " + a + "/" + b + ", overflow " + mode;
                    var before = network.snapshot();
                    assertEquals(best >= 0, network.apply(input, output), context);
                    if (best < 0) {
                        assertEquals(before, network.snapshot(), context);
                    } else {
                        assertEquals(left.lime() + right.lime() - 2, network.amount(LIME), context);
                        assertEquals(best, network.amount(CALCIUM) + network.amount(OXYGEN), context);
                        if (!overflow.accepts(CALCIUM)) assertEquals(2, network.amount(CALCIUM), context);
                        if (!overflow.accepts(OXYGEN)) assertEquals(1, network.amount(OXYGEN), context);
                    }
                }
            }
        }
    }

    private record SmallCell(int bits) {
        int lime() { return bits & 3; }
        int types() { return 1 + ((bits >> 2) & 1); }
        boolean calcium() { return (bits & 8) != 0; }
        boolean oxygen() { return (bits & 16) != 0; }

        MatterInventory create() {
            var cell = new MatterInventory(3, types(), key -> LIME.equals(key)
                    || calcium() && CALCIUM.equals(key) || oxygen() && OXYGEN.equals(key));
            cell.insert(LIME, lime());
            return cell;
        }

        boolean fits(int consumed, int ca, int gas) {
            int rest = lime() - consumed;
            if (rest < 0 || rest + ca + gas > 3 || ca > 0 && !calcium() || gas > 0 && !oxygen()) return false;
            return (rest > 0 ? 1 : 0) + (ca > 0 ? 1 : 0) + gas <= types();
        }
    }

    private static int maxStored(SmallCell a, SmallCell b, VoidPolicy overflow) {
        int best = -1;
        for (int ca = overflow.accepts(CALCIUM) ? 0 : 2; ca <= 2; ca++) {
            for (int gas = overflow.accepts(OXYGEN) ? 0 : 1; gas <= 1; gas++) {
                for (int take = 0; take <= 2; take++) {
                    for (int metal = 0; metal <= ca; metal++) {
                        for (int oxygen = 0; oxygen <= gas; oxygen++) {
                            if (a.fits(take, metal, oxygen) && b.fits(2 - take, ca - metal, gas - oxygen))
                                best = Math.max(best, ca + gas);
                        }
                    }
                }
            }
        }
        return best;
    }
}
