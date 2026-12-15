package dev.latrox.rematter.chemistry;

import java.util.*;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;

/** Plans one batch without touching live cells. Every branch shares the same work budget. */
final class MatterOutputAllocator {
    private static final int MAX_PLANS = 256;
    private static final int WORK_BUDGET = 2_000_000;
    private MatterOutputAllocator() {}

    record Allocation(List<Map<SubstanceKey, Long>> withdrawals, List<Map<SubstanceKey, Long>> deposits,
                      long stored) {}
    private record Pile(int input, int cell, long amount) {}
    private record Target(int output, int cell) {}

    static @Nullable Allocation allocate(List<MatterInventory> cells, List<MatterNetworkInventory.MemberPolicy> policies,
                                         Map<SubstanceKey, Long> inputs, Map<SubstanceKey, Long> outputs,
                                         boolean typesOnly, Predicate<SubstanceKey> voidsOverflow) {
        var budget = new Budget();
        try {
            var inputKeys = List.copyOf(inputs.keySet());
            var piles = new ArrayList<Pile>();
            var canReleaseSpace = new boolean[cells.size()];
            var canReleaseType = new boolean[cells.size()];
            for (int i = 0; i < inputKeys.size(); i++) {
                var key = inputKeys.get(i);
                if (ReservedSubstances.reserved(key)) return null;
                long demand = inputs.get(key);
                long available = 0;
                for (int c = 0; c < cells.size(); c++) {
                    budget.work();
                    if (!policies.get(c).canWithdraw(key)) continue;
                    long amount = cells.get(c).amount(key);
                    if (amount <= 0) continue;
                    available = Math.addExact(available, amount);
                    piles.add(new Pile(i, c, amount));
                    canReleaseSpace[c] = true;
                    if (amount <= demand) canReleaseType[c] = true;
                }
                if (available < demand) return null;
            }
            // Prefer emptying small piles when several sources can provide the same input.
            piles.sort(Comparator.comparingLong(Pile::amount).thenComparingInt(Pile::cell));

            var required = new ArrayList<SubstanceKey>();
            var optional = new ArrayList<SubstanceKey>();
            for (var key : outputs.keySet()) {
                if (ReservedSubstances.reserved(key)) return null;
                if (!voidsOverflow.test(key)) required.add(key);
                else if (!typesOnly) optional.add(key);
            }
            var outputKeys = new ArrayList<>(required);
            outputKeys.addAll(optional);
            var targets = new ArrayList<Target>();
            // Even a partial withdrawal can make room, but only emptying a pile releases its type.
            int[] destinations = new int[cells.size()];
            int count = 0;
            for (int c = 0; c < cells.size() && !outputKeys.isEmpty(); c++) {
                if (typesOnly || canReleaseSpace[c] || cells.get(c).freeSpace() > 0) destinations[count++] = c;
            }
            for (int k = 0; k < outputKeys.size(); k++) {
                var key = outputKeys.get(k);
                // Existing types first to limit fragmentation.
                for (int pass = 0; pass < 2; pass++) {
                    for (int i = 0; i < count; i++) {
                        budget.work();
                        int c = destinations[i];
                        var cell = cells.get(c);
                        if (cell.occupiesType(key) != (pass == 0)) continue;
                        if (pass == 1 && cell.typeCount() == cell.maximumTypes() && !canReleaseType[c]) continue;
                        if (policies.get(c).canDeposit(key) && cell.accepts(key)) targets.add(new Target(k, c));
                    }
                }
            }
            return new Problem(cells, inputKeys, inputs, piles, outputKeys, outputs, required.size(), targets, typesOnly)
                    .search(budget);
        } catch (BudgetExceeded exhausted) {
            // A partial search cannot establish that overflow is unavoidable.
            return null;
        }
    }

    /** Cell indices and eligibility stay fixed while alternate allocations are explored. */
    private record Problem(List<MatterInventory> cells, List<SubstanceKey> inputKeys, Map<SubstanceKey, Long> inputs,
                           List<Pile> piles, List<SubstanceKey> outputKeys, Map<SubstanceKey, Long> outputs,
                           int requiredCount, List<Target> targets, boolean typesOnly) {
        @Nullable Allocation search(Budget budget) {
            var pending = new ArrayDeque<BitSet>();
            var visited = new HashSet<BitSet>();
            pending.add(new BitSet());
            Allocation best = null;
            while (!pending.isEmpty()) {
                var constraints = pending.removeLast();
                if (!visited.add(constraints)) continue;
                if (visited.size() > MAX_PLANS) return null;
                var candidate = route(constraints, budget);
                if (candidate == null || best != null && candidate.stored() <= best.stored()) continue;

                int conflict = typeConflict(candidate);
                if (conflict < 0) {
                    best = candidate;
                    if (typesOnly || best.stored() == MatterAmounts.total(outputs)) return best;
                } else {
                    alternatives(pending, constraints, candidate, conflict);
                }
            }
            return best;
        }

        /**
         * An output can use either existing room (cell -> sink) or room made by consuming a
         * particular input (cell -> input -> sink). The latter edges cap the total release
         * at the recipe demand, including when several cells must each supply just a part.
         */
        private @Nullable Allocation route(BitSet constraints, Budget budget) {
            long[] remaining = new long[inputKeys.size()];
            for (int i = 0; i < remaining.length; i++) remaining[i] = inputs.get(inputKeys.get(i));
            var releases = new Edge[piles.size()];
            if (outputKeys.isEmpty()) return new Allocation(withdrawals(remaining, releases, constraints),
                    emptyRows(cells.size()), 0);

            long[] space = new long[cells.size()];
            for (int c = 0; c < cells.size(); c++) space[c] = cells.get(c).freeSpace();
            // The first bits force entire input piles to be consumed. Later bits forbid specific deposits.
            for (int p = constraints.nextSetBit(0); p >= 0 && p < piles.size(); p = constraints.nextSetBit(p + 1)) {
                var pile = piles.get(p);
                if (pile.amount() > remaining[pile.input()]) return null;
                remaining[pile.input()] -= pile.amount();
                space[pile.cell()] = Math.addExact(space[pile.cell()], pile.amount());
            }

            int cellStart = outputKeys.size();
            int inputStart = cellStart + cells.size();
            int source = inputStart + inputKeys.size();
            int sink = source + 1;
            var flow = new Flow(sink + 1, budget);
            var deposits = new Edge[targets.size()];
            for (int t = 0; t < targets.size(); t++) {
                if (constraints.get(piles.size() + t)) continue;
                var target = targets.get(t);
                long amount = outputs.get(outputKeys.get(target.output()));
                deposits[t] = flow.add(target.output(), cellStart + target.cell(), amount);
            }
            for (int c = 0; c < cells.size(); c++) {
                if (typesOnly || space[c] > 0) flow.add(cellStart + c, sink, typesOnly ? Long.MAX_VALUE : space[c]);
            }
            if (!typesOnly) {
                for (int i = 0; i < remaining.length; i++) flow.add(inputStart + i, sink, remaining[i]);
                for (int p = 0; p < piles.size(); p++) {
                    if (constraints.get(p)) continue;
                    var pile = piles.get(p);
                    releases[p] = flow.add(cellStart + pile.cell(), inputStart + pile.input(), pile.amount());
                }
            }

            // The second pass can reroute mandatory products, but cannot undo their saturated source edges.
            long required = connectOutputs(flow, source, 0, requiredCount);
            if (flow.maximum(source, sink, required) != required) return null;
            long optional = connectOutputs(flow, source, requiredCount, outputKeys.size());
            long stored = Math.addExact(required, flow.maximum(source, sink, optional));
            var put = emptyRows(cells.size());
            for (int t = 0; t < targets.size(); t++) {
                if (deposits[t] == null || deposits[t].sent() == 0) continue;
                var target = targets.get(t);
                add(put, target.cell(), outputKeys.get(target.output()), deposits[t].sent());
            }
            return new Allocation(withdrawals(remaining, releases, constraints), put, stored);
        }

        private long connectOutputs(Flow flow, int source, int first, int end) {
            long total = 0;
            for (int k = first; k < end; k++) {
                long amount = outputs.get(outputKeys.get(k));
                flow.add(source, k, amount);
                total = Math.addExact(total, amount);
            }
            return total;
        }

        private List<Map<SubstanceKey, Long>> withdrawals(long[] remaining, Edge[] releases, BitSet constraints) {
            var take = emptyRows(cells.size());
            for (int p = 0; p < piles.size(); p++) {
                if (releases[p] != null) remaining[piles.get(p).input()] -= releases[p].sent();
            }
            // After reserving all room needed by the outputs, any eligible pile may supply the rest.
            for (int p = 0; p < piles.size(); p++) {
                var pile = piles.get(p);
                long amount = releases[p] == null ? 0 : releases[p].sent();
                if (constraints.get(p)) amount = pile.amount();
                long extra = Math.min(remaining[pile.input()], pile.amount() - amount);
                remaining[pile.input()] -= extra;
                if (amount + extra > 0) add(take, pile.cell(), inputKeys.get(pile.input()), amount + extra);
            }
            return take;
        }

        private int typeConflict(Allocation candidate) {
            for (int c = 0; c < cells.size(); c++) {
                var cell = cells.get(c);
                var put = candidate.deposits().get(c);
                if (put.isEmpty() || put.size() <= cell.maximumTypes() - cell.typeCount()) continue;
                if (!cell.hasTypeSpace(candidate.withdrawals().get(c), put)) return c;
            }
            return -1;
        }

        private void alternatives(ArrayDeque<BitSet> pending, BitSet constraints, Allocation candidate, int cell) {
            // A legal assignment must omit a used product here or empty another existing type.
            // Each branch fixes one additional decision, never iterating over quantity units.
            for (int t = 0; t < targets.size(); t++) {
                var target = targets.get(t);
                if (target.cell() == cell && candidate.deposits().get(cell).containsKey(outputKeys.get(target.output())))
                    branch(pending, constraints, piles.size() + t);
            }
            for (int p = 0; p < piles.size(); p++) {
                var pile = piles.get(p);
                if (pile.cell() != cell) continue;
                var key = inputKeys.get(pile.input());
                if (pile.amount() <= inputs.get(key) && candidate.withdrawals().get(cell).getOrDefault(key, 0L) < pile.amount())
                    branch(pending, constraints, p);
            }
        }
    }

    private static void branch(ArrayDeque<BitSet> pending, BitSet current, int bit) {
        if (pending.size() >= MAX_PLANS) throw new BudgetExceeded();
        var next = (BitSet) current.clone();
        next.set(bit);
        pending.add(next);
    }

    private static List<Map<SubstanceKey, Long>> emptyRows(int count) {
        return new ArrayList<>(Collections.nCopies(count, Map.of()));
    }

    private static void add(List<Map<SubstanceKey, Long>> rows, int cell, SubstanceKey key, long amount) {
        if (rows.get(cell).isEmpty()) rows.set(cell, new TreeMap<>());
        rows.get(cell).put(key, amount);
    }

    private static final class Budget {
        private int remaining = WORK_BUDGET;

        void work() {
            if (--remaining < 0) throw new BudgetExceeded();
        }
    }

    private static final class BudgetExceeded extends RuntimeException {
        private BudgetExceeded() { super(null, null, false, false); }
    }

    private static final class Edge {
        final int target, reverse;
        final long initial;
        long remaining;

        Edge(int target, int reverse, long capacity) {
            this.target = target;
            this.reverse = reverse;
            this.initial = capacity;
            this.remaining = capacity;
        }

        long sent() { return initial - remaining; }
    }

    /** Dinic's algorithm. Both product passes operate on the same residual graph. */
    private static final class Flow {
        private final List<List<Edge>> graph;
        private final Budget budget;
        private final int[] depth, next;

        Flow(int size, Budget budget) {
            this.budget = budget;
            graph = new ArrayList<>(size);
            for (int i = 0; i < size; i++) graph.add(new ArrayList<>());
            depth = new int[size];
            next = new int[size];
        }

        Edge add(int from, int to, long capacity) {
            budget.work();
            var edge = new Edge(to, graph.get(to).size(), capacity);
            graph.get(from).add(edge);
            graph.get(to).add(new Edge(from, graph.get(from).size() - 1, 0));
            return edge;
        }

        long maximum(int source, int sink, long wanted) {
            long sent = 0;
            while (sent < wanted && levels(source, sink)) {
                Arrays.fill(next, 0);
                long part;
                while (sent < wanted && (part = send(source, sink, wanted - sent)) > 0) {
                    sent = Math.addExact(sent, part);
                }
            }
            return sent;
        }

        private boolean levels(int source, int sink) {
            Arrays.fill(depth, -1);
            depth[source] = 0;
            var queue = new ArrayDeque<Integer>();
            queue.add(source);
            while (!queue.isEmpty()) {
                int node = queue.removeFirst();
                for (var edge : graph.get(node)) {
                    budget.work();
                    if (edge.remaining > 0 && depth[edge.target] < 0) {
                        depth[edge.target] = depth[node] + 1;
                        queue.add(edge.target);
                    }
                }
            }
            return depth[sink] >= 0;
        }

        private long send(int node, int sink, long amount) {
            if (node == sink) return amount;
            for (; next[node] < graph.get(node).size(); next[node]++) {
                budget.work();
                var edge = graph.get(node).get(next[node]);
                if (edge.remaining <= 0 || depth[edge.target] != depth[node] + 1) continue;
                long sent = send(edge.target, sink, Math.min(amount, edge.remaining));
                if (sent > 0) {
                    edge.remaining -= sent;
                    graph.get(edge.target).get(edge.reverse).remaining += sent;
                    return sent;
                }
            }
            return 0;
        }
    }
}
