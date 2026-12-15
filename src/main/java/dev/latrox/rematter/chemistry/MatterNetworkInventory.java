package dev.latrox.rematter.chemistry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.HashSet;
import java.util.function.ToLongFunction;
import org.jspecify.annotations.Nullable;

/**
 * An immutable membership view over existing inventories. Reads and network splits never move matter.
 * Batches are planned on disposable copies of only the members they touch, and committed to those
 * physical owners under the same lock. The caller owns connectivity/permission checks and must mark
 * the member owners dirty after a commit.
 */
public final class MatterNetworkInventory implements MatterStore {
    public static final int MAX_MEMBERS = 384;

    /** Per-member withdrawal and deposit permissions derived from relay direction and filters. */
    public interface MemberPolicy {
        MemberPolicy UNRESTRICTED = new UnrestrictedPolicy();
        boolean canWithdraw(SubstanceKey key);
        boolean canDeposit(SubstanceKey key);
        boolean allowsAnyWithdraw();
        boolean allowsAnyDeposit();
    }

    private record UnrestrictedPolicy() implements MemberPolicy {
        @Override public boolean canWithdraw(SubstanceKey key) { return true; }
        @Override public boolean canDeposit(SubstanceKey key) { return true; }
        @Override public boolean allowsAnyWithdraw() { return true; }
        @Override public boolean allowsAnyDeposit() { return true; }
    }

    public record VoidRule(VoidPolicy policy, MemberPolicy access) {
        public VoidRule { Objects.requireNonNull(policy); Objects.requireNonNull(access); }
        public boolean accepts(SubstanceKey key) { return policy.accepts(key) && access.canDeposit(key); }
    }

    private final List<MatterInventory> members;
    private final List<MemberPolicy> policies;
    private final VoidPolicy voidPolicy;
    private final List<VoidRule> voidRules;
    private final boolean restricted;
    private long aggregatedRevision = -1;
    private @Nullable Map<SubstanceKey, Long> aggregatedContents;

    public MatterNetworkInventory(List<MatterInventory> members) {
        this(members, VoidPolicy.NONE);
    }

    public MatterNetworkInventory(List<MatterInventory> members, VoidPolicy voidPolicy) {
        this(members, voidPolicy, Collections.nCopies(members.size(), MemberPolicy.UNRESTRICTED),
                voidPolicy.present() ? List.of(new VoidRule(voidPolicy, MemberPolicy.UNRESTRICTED)) : List.of());
    }

    public MatterNetworkInventory(List<MatterInventory> members, VoidPolicy voidPolicy,
                                  List<MemberPolicy> policies, List<VoidRule> voidRules) {
        this.members = List.copyOf(members);
        this.policies = List.copyOf(policies);
        this.voidPolicy = Objects.requireNonNull(voidPolicy, "voidPolicy");
        this.voidRules = List.copyOf(voidRules);
        if (this.policies.size() != this.members.size())
            throw new IllegalArgumentException("Member policy count mismatch");
        boolean anyRestricted = false;
        for (var policy : this.policies) {
            if (policy != MemberPolicy.UNRESTRICTED) { anyRestricted = true; break; }
        }
        if (!anyRestricted) {
            for (var rule : this.voidRules) {
                if (rule.access() != MemberPolicy.UNRESTRICTED) { anyRestricted = true; break; }
            }
        }
        this.restricted = anyRestricted;
        if ((this.members.isEmpty() && !voidPolicy.present()) || this.members.size() > MAX_MEMBERS)
            throw new IllegalArgumentException("Invalid network size");
        var identities = Collections.newSetFromMap(new IdentityHashMap<MatterInventory, Boolean>());
        for (var member : this.members) if (!identities.add(member)) throw new IllegalArgumentException("Duplicate inventory owner");
        synchronized (MatterInventory.MUTATION_LOCK) { validateTotals(); }
    }

    @Override public List<MatterInventory> members() { return members; }
    /** The access rules for a physical member in this immutable network view. */
    public MemberPolicy memberPolicy(int index) { return policies.get(index); }
    @Override public boolean canDepositMember(int index, SubstanceKey key) { return policies.get(index).canDeposit(key); }
    @Override public boolean voidsOverflow(SubstanceKey key) {
        if (!restricted) return voidPolicy.accepts(key);
        for (var rule : voidRules) if (rule.accepts(key)) return true;
        return false;
    }
    @Override public Object voidSignature() {
        return restricted ? List.of(voidPolicy, policies, voidRules) : voidPolicy;
    }
    @Override public long capacity() {
        if (!restricted) return sum(MatterInventory::capacity);
        synchronized (MatterInventory.MUTATION_LOCK) {
            validateTotals();
            long total = 0;
            for (int i = 0; i < members.size(); i++) {
                var p = policies.get(i);
                if (p.allowsAnyWithdraw() || p.allowsAnyDeposit()) total = Math.addExact(total, members.get(i).capacity());
            }
            return total;
        }
    }
    @Override public long total() {
        if (!restricted) return sum(MatterInventory::total);
        long sum = 0;
        for (long amt : contents().values()) sum = Math.addExact(sum, amt);
        return sum;
    }
    @Override public long freeSpace() {
        if (!restricted) return sum(MatterInventory::freeSpace);
        synchronized (MatterInventory.MUTATION_LOCK) {
            validateTotals();
            long total = 0;
            for (int i = 0; i < members.size(); i++) {
                if (policies.get(i).allowsAnyDeposit()) total = Math.addExact(total, members.get(i).freeSpace());
            }
            return total;
        }
    }
    @Override public int typeCount() { return contents().size(); }
    @Override public long amount(SubstanceKey key) {
        Objects.requireNonNull(key);
        if (!restricted) return sum(member -> member.amount(key));
        synchronized (MatterInventory.MUTATION_LOCK) {
            validateTotals();
            long total = 0;
            for (int i = 0; i < members.size(); i++) {
                if (policies.get(i).canWithdraw(key)) total = Math.addExact(total, members.get(i).amount(key));
            }
            return total;
        }
    }

    /** A repeated read of one substance from this network's fixed membership and relay perspective. */
    public final class AmountObservation {
        private final SubstanceKey key;
        private final List<MatterInventory> sources = new ArrayList<>();
        private long sourceRevision = -1;

        private AmountObservation(SubstanceKey key) { this.key = Objects.requireNonNull(key); }

        public boolean matches(MatterNetworkInventory inventory, SubstanceKey target) {
            return MatterNetworkInventory.this == inventory && key.equals(target);
        }

        public long amount() {
            synchronized (MatterInventory.MUTATION_LOCK) {
                long currentRevision = revision();
                if (sourceRevision != currentRevision) {
                    validateTotals();
                    sources.clear();
                    for (int i = 0; i < members.size(); i++) {
                        var member = members.get(i);
                        if (member.occupiesType(key) && policies.get(i).canWithdraw(key)) sources.add(member);
                    }
                    sourceRevision = currentRevision;
                }
                // A Cell can lose or regain its binding without a quantity revision.
                // Only amount() decides whether its stored quantity is currently readable.
                long total = 0;
                for (var member : sources) total = Math.addExact(total, member.amount(key));
                return total;
            }
        }
    }

    public AmountObservation observeAmount(SubstanceKey key) { return new AmountObservation(key); }

    @Override public Map<SubstanceKey, Long> contents() {
        synchronized (MatterInventory.MUTATION_LOCK) {
            // Aggregates are rebuilt only after a member changed; repeated reads of unchanged stock share one map.
            validateTotals();
            long revision = revision();
            if (revision == aggregatedRevision && aggregatedContents != null) return aggregatedContents;
            var result = new TreeMap<SubstanceKey, Long>();
            for (int i = 0; i < members.size(); i++) {
                var policy = policies.get(i);
                if (!policy.allowsAnyWithdraw()) continue;
                members.get(i).contents().forEach((key, amount) -> {
                    if (policy.canWithdraw(key)) result.merge(key, amount, Math::addExact);
                });
            }
            aggregatedContents = Collections.unmodifiableMap(result);
            aggregatedRevision = revision;
            return aggregatedContents;
        }
    }
    @Override public long revision() {
        synchronized (MatterInventory.MUTATION_LOCK) {
            // Every member counter only grows, so the sum changes whenever any member changes.
            long revision = 0;
            for (var member : members) revision += member.revision();
            return revision;
        }
    }

    private long sum(ToLongFunction<MatterInventory> value) {
        synchronized (MatterInventory.MUTATION_LOCK) {
            validateTotals();
            long total = 0;
            for (var member : members) total = Math.addExact(total, value.applyAsLong(member));
            return total;
        }
    }
    private void validateTotals() {
        long capacity = 0, total = 0;
        for (var member : members) {
            capacity = Math.addExact(capacity, member.capacity());
            total = Math.addExact(total, member.total());
        }
        if (total > capacity) throw new IllegalStateException("Network exceeds member capacity");
    }

    @Override public boolean hasTypeSpace(Map<SubstanceKey, Long> inputs, Map<SubstanceKey, Long> outputs) {
        synchronized (MatterInventory.MUTATION_LOCK) {
            return plan(members, inputs, outputs, true) != null;
        }
    }

    @Override public boolean canApply(Map<SubstanceKey, Long> inputs, Map<SubstanceKey, Long> outputs) {
        synchronized (MatterInventory.MUTATION_LOCK) {
            return plan(members, inputs, outputs, false) != null;
        }
    }

    @Override public boolean apply(Map<SubstanceKey, Long> inputs, Map<SubstanceKey, Long> outputs) {
        return commit(inputs, outputs, null);
    }

    /** Identifies the physical cells that exchanged matter in a committed batch. */
    public record MemberActivity(MatterInventory inventory, boolean withdrew, boolean deposited) {}

    public @Nullable List<MemberActivity> applyTracked(Map<SubstanceKey, Long> inputs, Map<SubstanceKey, Long> outputs) {
        var activity = new ArrayList<MemberActivity>();
        return commit(inputs, outputs, activity) ? List.copyOf(activity) : null;
    }

    private boolean commit(Map<SubstanceKey, Long> inputs, Map<SubstanceKey, Long> outputs,
                           @Nullable List<MemberActivity> activity) {
        synchronized (MatterInventory.MUTATION_LOCK) {
            var lane = plan(members, inputs, outputs, false);
            if (lane == null) return false;
            // All touched copies have passed the same checks as a single-cell transaction.
            for (int i = 0; i < members.size(); i++) {
                if (lane.after().get(i) == members.get(i)) continue;
                if (activity != null) {
                    activity.add(new MemberActivity(members.get(i), !lane.allocation().withdrawals().get(i).isEmpty(),
                            !lane.allocation().deposits().get(i).isEmpty()));
                }
                members.get(i).replaceWithValidated(lane.after().get(i));
            }
            return true;
        }
    }

    private record Lane(List<MatterInventory> after, MatterOutputAllocator.Allocation allocation) {}

    /** One planner for readiness, actual application and the executable prefix simulated for cable routing. */
    private @Nullable Lane plan(List<MatterInventory> before, Map<SubstanceKey, Long> inputs,
                                Map<SubstanceKey, Long> outputs, boolean typesOnly) {
        try {
            validateTotals();
            var checkedInputs = MatterAmounts.copy(inputs);
            var checkedOutputs = MatterAmounts.copy(outputs);
            if (!aggregateFits(before, checkedInputs, checkedOutputs, typesOnly)) return null;
            var allocation = MatterOutputAllocator.allocate(before, policies, checkedInputs, checkedOutputs,
                    typesOnly, this::voidsOverflow);
            if (allocation == null) return null;
            if (typesOnly) return new Lane(before, allocation);

            var after = new ArrayList<>(before);
            for (int i = 0; i < before.size(); i++) {
                var take = allocation.withdrawals().get(i);
                var put = allocation.deposits().get(i);
                if (take.isEmpty() && put.isEmpty()) continue;
                var copy = before.get(i).planningCopy();
                if (!copy.apply(take, put)) return null;
                after.set(i, copy);
            }
            return new Lane(after, allocation);
        } catch (ArithmeticException overflow) {
            return null;
        }
    }

    /** Reject shortages before any working copies or flow graph are allocated. */
    private boolean aggregateFits(List<MatterInventory> cells, Map<SubstanceKey, Long> inputs,
                                  Map<SubstanceKey, Long> outputs, boolean typesOnly) {
        for (var input : inputs.entrySet()) {
            long available = 0;
            for (int i = 0; i < cells.size(); i++) {
                if (policies.get(i).canWithdraw(input.getKey()))
                    available = Math.addExact(available, cells.get(i).amount(input.getKey()));
            }
            if (available < input.getValue()) return false;
        }
        if (typesOnly) return true;
        long required = 0;
        for (var output : outputs.entrySet()) {
            if (!voidsOverflow(output.getKey())) required = Math.addExact(required, output.getValue());
        }
        long room = MatterAmounts.total(inputs);
        for (int i = 0; i < cells.size(); i++) {
            if (policies.get(i).allowsAnyDeposit()) room = Math.addExact(room, cells.get(i).freeSpace());
        }
        return room >= required;
    }

    /** Physical owners used by the executable prefix of consecutive batches. */
    public record KeyTransferPlan(
            Map<SubstanceKey, List<MatterInventory>> withdrawnByKey,
            Map<SubstanceKey, List<MatterInventory>> depositedByKey,
            java.util.Set<SubstanceKey> voidedKeys,
            int plannedLanes) {}

    public @Nullable KeyTransferPlan planTransferKeys(Map<SubstanceKey, Long> inputs, Map<SubstanceKey, Long> outputs) {
        return planTransferKeys(inputs, outputs, 1);
    }

    public @Nullable KeyTransferPlan planTransferKeys(Map<SubstanceKey, Long> inputs, Map<SubstanceKey, Long> outputs,
                                                      int lanes) {
        if (lanes < 1) return null;
        synchronized (MatterInventory.MUTATION_LOCK) {
            var working = members;
            var withdrawn = new TreeMap<SubstanceKey, List<MatterInventory>>();
            var deposited = new TreeMap<SubstanceKey, List<MatterInventory>>();
            var voided = new HashSet<SubstanceKey>();
            int planned = 0;
            for (; planned < lanes; planned++) {
                var lane = plan(working, inputs, outputs, false);
                if (lane == null) break;
                working = lane.after();
                var remaining = new TreeMap<>(outputs);
                for (int i = 0; i < members.size(); i++) {
                    var owner = members.get(i);
                    for (var key : lane.allocation().withdrawals().get(i).keySet())
                        withdrawn.computeIfAbsent(key, k -> new ArrayList<>()).add(owner);
                    for (var entry : lane.allocation().deposits().get(i).entrySet()) {
                        deposited.computeIfAbsent(entry.getKey(), k -> new ArrayList<>()).add(owner);
                        remaining.merge(entry.getKey(), entry.getValue(), Math::subtractExact);
                    }
                }
                remaining.forEach((key, amount) -> { if (amount > 0) voided.add(key); });
            }
            return planned == 0 ? null : new KeyTransferPlan(withdrawn, deposited, voided, planned);
        }
    }

    /** Runtime rollback only. Persist each physical member normally; this record is not a resource container. */
    public Snapshot snapshot() {
        synchronized (MatterInventory.MUTATION_LOCK) {
            validateTotals();
            return new Snapshot(members.stream().map(member -> new MemberSnapshot(member, member.snapshot())).toList());
        }
    }
    public void restoreInPlace(Snapshot snapshot) {
        restoreInPlace(snapshot, null);
    }

    /** Restores every physical member from {@code snapshot}, optionally preserving exact per-member revisions on rollback. */
    public void restoreInPlace(Snapshot snapshot, long @Nullable [] restoredRevisions) {
        Objects.requireNonNull(snapshot);
        synchronized (MatterInventory.MUTATION_LOCK) {
            if(snapshot.members().size()!=members.size()) throw new IllegalArgumentException("Network membership changed");
            if (restoredRevisions != null && restoredRevisions.length != members.size()) {
                throw new IllegalArgumentException("Revision snapshot size mismatch");
            }
            var restored = new ArrayList<MatterInventory>(members.size());
            long totalCapacity=0;
            for(int i=0;i<members.size();i++) {
                var saved=snapshot.members().get(i); var member=members.get(i);
                if(saved.inventory()!=member) throw new IllegalArgumentException("Network member identity changed");
                var copy=MatterInventory.restore(saved.state(),member.maximumTypes());
                totalCapacity=Math.addExact(totalCapacity,copy.capacity());
                restored.add(copy);
            }
            for(int i=0;i<members.size();i++) {
                if (restoredRevisions != null) {
                    members.get(i).replaceWithValidated(restored.get(i), restoredRevisions[i]);
                } else {
                    members.get(i).replaceWithValidated(restored.get(i));
                }
            }
        }
    }
    public record MemberSnapshot(MatterInventory inventory, MatterInventory.Snapshot state) {
        public MemberSnapshot { Objects.requireNonNull(inventory); Objects.requireNonNull(state); }
    }
    public record Snapshot(List<MemberSnapshot> members) {
        public Snapshot { members=List.copyOf(members); }
    }
}
