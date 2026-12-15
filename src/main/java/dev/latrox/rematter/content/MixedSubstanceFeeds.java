package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.DirectSubstanceFeeds.DirectSubstanceSelection;
import dev.latrox.rematter.content.RouteFeedPlacement.PlannedFeeds;
import dev.latrox.rematter.content.RouteFeedSelection.ResolvedFeedPlan;
import dev.latrox.rematter.content.RouteJobValidation.SubstanceGoal;
import dev.latrox.rematter.content.RouteJobValidation.ValidFeed;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import org.jspecify.annotations.Nullable;

/** One bounded search for a substance supplied by both decomposition and downstream processing. */
final class MixedSubstanceFeeds {
    sealed interface Result permits Ready, Failure {}
    record Ready(TerminalBatchPlanner.PlanResult plan, @Nullable PlannedFeeds feeds) implements Result {}
    record Failure(Component message) implements Result {}

    private record Partial(int[] batches, Map<SubstanceKey, Long> stock, long remaining) {}

    private final ChemistryRegistry chemistry;
    private final TerminalBatchPlanner.NetworkContext baseCtx;
    private final SubstanceGoal goal;
    private final List<ValidFeed> validFeeds;
    private final Inventory inv;
    private final List<MachineBlockEntity> decomposers;
    private final int[] maximum;
    private final List<Integer> direct = new ArrayList<>();
    private boolean missing;
    private boolean blocked;
    private boolean overflow;
    private TerminalBatchPlanner.@Nullable Status fallback;

    MixedSubstanceFeeds(ChemistryRegistry chemistry, TerminalBatchPlanner.NetworkContext baseCtx, SubstanceGoal goal,
                        List<ValidFeed> validFeeds, Inventory inv, List<MachineBlockEntity> decomposers) {
        this.chemistry = chemistry;
        this.baseCtx = baseCtx;
        this.goal = goal;
        this.validFeeds = validFeeds;
        this.inv = inv;
        this.decomposers = decomposers;
        maximum = new int[validFeeds.size()];
        for (int i = 0; i < maximum.length; i++) {
            ValidFeed feed = validFeeds.get(i);
            maximum[i] = feed.requestedCount() / feed.profile().itemCount();
            if (yieldPerBatch(i) > 0) direct.add(i);
        }
    }

    private long yieldPerBatch(int index) {
        return validFeeds.get(index).profile().matter().getOrDefault(goal.key(), 0L);
    }

    /** Test slot-bounded alternatives in order. Never move an item while comparing candidates. */
    Result select(DirectSubstanceSelection first) {
        if (direct.isEmpty()) return indirectOnly();
        missing = first.anyMissingInventory();
        blocked = first.anyNoDecomposer();
        List<int[]> capacities;
        try {
            capacities = capacities();
        } catch (ArithmeticException invalid) {
            return failure("message.rematter.route.invalid_feed");
        }

        Set<List<Integer>> seen = new HashSet<>();
        for (int[] cap : capacities) {
            List<Integer> key = new ArrayList<>(cap.length);
            for (int count : cap) key.add(count);
            if (!seen.add(key)) continue;
            var active = direct.stream().filter(i -> cap[i] > 0).toList();
            // The payload limits the number of feeds. Prefer larger direct subsets, including the empty subset last.
            int lastMask = (1 << active.size()) - 1;
            for (int size = active.size(); size >= 0; size--) {
                for (int mask = lastMask; mask >= 0; mask--) {
                    if (Integer.bitCount(mask) != size) continue;
                    Partial partial;
                    try {
                        partial = decompose(cap, active, mask);
                    } catch (ArithmeticException invalid) {
                        overflow = true;
                        continue;
                    }
                    // Full direct coverage was already considered before this search.
                    if (partial.remaining() == 0) continue;
                    var result = evaluate(partial, cap);
                    if (result != null) return result;
                }
            }
        }
        return diagnose();
    }

    private Result indirectOnly() {
        var base = TerminalBatchPlanner.planSubstanceUnits(chemistry, goal.key(), goal.deficit(), baseCtx);
        if (base.executable()) return new Ready(base, null);
        ResolvedFeedPlan candidate;
        try {
            candidate = RouteFeedSelection.selectExecutable(
                    baseCtx.stock(), validFeeds, new int[maximum.length], maximum,
                    stock -> TerminalBatchPlanner.planSubstanceUnits(
                            chemistry, goal.key(), goal.deficit(), RouteFeedSelection.withStock(baseCtx, stock)),
                    inv, decomposers, chemistry);
        } catch (ArithmeticException invalid) {
            return failure("message.rematter.route.invalid_feed");
        }
        if (candidate.plannedFeeds() != null && candidate.plan() != null && candidate.plan().executable()) {
            return new Ready(candidate.plan(), candidate.plannedFeeds());
        }
        if (candidate.failureMessageKey() != null) return failure(candidate.failureMessageKey());
        return new Failure(RouteJobValidation.statusMessage(candidate.plan() == null ? base.status() : candidate.plan().status()));
    }

    private List<int[]> capacities() {
        var table = RouteFeedCapacity.compute(validFeeds, maximum, inv, decomposers, chemistry);
        List<int[]> priorities = new ArrayList<>();
        long[] weights = new long[maximum.length];
        for (int i = 0; i < weights.length; i++) weights[i] = yieldPerBatch(i);
        priorities.add(RouteFeedCapacity.maxYield(table, weights));
        priorities.addAll(RouteFeedCapacity.priorities(table, validFeeds));

        var allocations = RouteFeedCapacity.enumerate(table.maxSlots(), table.emptyCount(), priorities);
        List<int[]> capacities = new ArrayList<>(allocations.size() + 1);
        for (int[] allocation : allocations) {
            int[] cap = new int[maximum.length];
            for (int i = 0; i < cap.length; i++) cap[i] = table.cap(i, allocation[i]);
            capacities.add(cap);
        }
        if (!capacities.isEmpty()) capacities.add(indirect(capacities.getFirst()));
        return capacities;
    }

    private int[] indirect(int[] capacity) {
        int[] available = new int[capacity.length];
        for (int i = 0; i < capacity.length; i++) {
            if (yieldPerBatch(i) == 0L) available[i] = capacity[i];
        }
        return available;
    }

    /** Count the target against the deficit once. Only byproducts enter the downstream virtual stock. */
    private Partial decompose(int[] capacity, List<Integer> active, int mask) {
        int[] batches = new int[maximum.length];
        Map<SubstanceKey, Long> stock = new HashMap<>(baseCtx.stock());
        long remaining = goal.deficit();
        for (int bit = 0; bit < active.size() && remaining > 0; bit++) {
            if ((mask & (1 << bit)) == 0) continue;
            int index = active.get(bit);
            long perBatch = yieldPerBatch(index);
            int count = (int) Math.min(capacity[index], (remaining - 1L) / perBatch + 1L);
            if (count <= 0) continue;
            remaining = Math.max(0L, remaining - Math.multiplyExact(perBatch, (long) count));
            for (var output : validFeeds.get(index).profile().matter().entrySet()) {
                if (!output.getKey().equals(goal.key())) {
                    stock.merge(output.getKey(), Math.multiplyExact(output.getValue(), (long) count), Math::addExact);
                }
            }
            batches[index] = count;
        }
        return new Partial(batches, stock, remaining);
    }

    private @Nullable Ready evaluate(Partial partial, int[] capacity) {
        var initial = TerminalBatchPlanner.planSubstanceUnits(chemistry, goal.key(), partial.remaining(),
                RouteFeedSelection.withStock(baseCtx, partial.stock()));
        if (initial.executable()) {
            if (partial.remaining() == goal.deficit()) return new Ready(initial, null);
            if (!RouteFeedPlacement.hasUsableInventoryForAll(inv, validFeeds, partial.batches(), chemistry)) {
                missing = true;
                return null;
            }
            var feeds = RouteFeedPlacement.plan(inv, decomposers,
                    RouteFeedPlacement.buildFeedRequests(validFeeds, partial.batches()), chemistry);
            if (feeds != null) return new Ready(initial, feeds);
            blocked = true;
            return null;
        }

        ResolvedFeedPlan candidate;
        try {
            candidate = RouteFeedSelection.selectExecutable(
                    partial.stock(), validFeeds, partial.batches(), indirect(capacity),
                    stock -> TerminalBatchPlanner.planSubstanceUnits(
                            chemistry, goal.key(), partial.remaining(), RouteFeedSelection.withStock(baseCtx, stock)),
                    inv, decomposers, chemistry);
        } catch (ArithmeticException invalid) {
            overflow = true;
            return null;
        }
        if (candidate.plannedFeeds() != null && candidate.plan() != null && candidate.plan().executable()) {
            return new Ready(candidate.plan(), candidate.plannedFeeds());
        }
        if ("message.rematter.route.no_decomposer".equals(candidate.failureMessageKey())) {
            blocked = true;
        } else if ("message.rematter.route.missing_inventory".equals(candidate.failureMessageKey())) {
            missing = true;
        } else if (fallback == null) {
            fallback = candidate.plan() == null ? initial.status() : candidate.plan().status();
        }
        return null;
    }

    /** Distinguish a slot shortage from missing inventory and unavailable chemistry. */
    private Failure diagnose() {
        if (!blocked) {
            try {
                var full = decompose(maximum, direct, (1 << direct.size()) - 1);
                int[] available = indirect(maximum);
                if (full.remaining() > 0L) {
                    var all = RouteFeedSelection.stockWithFeeds(full.stock(), validFeeds, available);
                    var plan = TerminalBatchPlanner.planSubstanceUnits(
                            chemistry, goal.key(), full.remaining(), RouteFeedSelection.withStock(baseCtx, all));
                    if (plan.executable()) {
                        int[] combined = RouteFeedSelection.sumBatches(full.batches(), available);
                        if (RouteFeedPlacement.hasUsableInventoryForAll(inv, validFeeds, combined, chemistry)) blocked = true;
                        else missing = true;
                    } else if (fallback == null) {
                        fallback = plan.status();
                    }
                }
            } catch (ArithmeticException invalid) {
                overflow = true;
            }
        }
        if (blocked) return failure("message.rematter.route.no_decomposer");
        if (missing) return failure("message.rematter.route.missing_inventory");
        if (overflow) return failure("message.rematter.route.invalid_feed");
        return new Failure(RouteJobValidation.statusMessage(
                fallback == null ? TerminalBatchPlanner.Status.MISSING_INPUTS : fallback));
    }

    private static Failure failure(String key) {
        return new Failure(Component.translatable(key));
    }
}
