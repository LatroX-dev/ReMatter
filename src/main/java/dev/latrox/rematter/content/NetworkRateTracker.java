package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.MatterInventory;
import dev.latrox.rematter.chemistry.MatterNetworkInventory;
import dev.latrox.rematter.chemistry.MatterNetworkInventory.MemberPolicy;
import dev.latrox.rematter.chemistry.SubstanceKey;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;

/**
 * Rolling server-side delta sampler for a {@link MatterNetworkInventory}.
 * Resets its baseline whenever the physical {@link MatterInventory} member identity set changes,
 * so inserting or removing a filled Matter Cell never produces a spurious production/consumption spike.
 * A relay visibility change starts a new measurement interval only for substances whose withdrawal rules changed.
 */
public final class NetworkRateTracker {
    public static final long WINDOW_TICKS = 100L;
    public static final long TICKS_PER_MINUTE = 1_200L;
    private static final int MAX_SAMPLES = 24;

    private record PolicyChange(MemberPolicy before, MemberPolicy after) {
        boolean affects(SubstanceKey key) {
            return (before.allowsAnyWithdraw() && before.canWithdraw(key))
                    != (after.allowsAnyWithdraw() && after.canWithdraw(key));
        }
    }

    private record Sample(long tick, long revision, Map<SubstanceKey, Long> contents,
                          MatterNetworkInventory inventory, List<PolicyChange> changes) {}

    private final Deque<Sample> samples = new ArrayDeque<>();

    public void reset() {
        samples.clear();
    }

    public void recordSample(@Nullable MatterNetworkInventory inventory, long nowTick) {
        if (inventory == null) {
            reset();
            return;
        }
        if (!samples.isEmpty() && nowTick < samples.peekLast().tick()) {
            samples.clear();
        }
        if (!samples.isEmpty() && samples.peekLast().tick() == nowTick) {
            samples.removeLast();
        }
        List<PolicyChange> changes = List.of();
        Sample previous = samples.peekLast();
        if (previous != null && previous.inventory() != inventory) {
            var transition = policyChanges(previous.inventory(), inventory);
            if (transition == null) samples.clear();
            else changes = transition;
        }
        samples.addLast(new Sample(nowTick, inventory.revision(), inventory.contents(), inventory, changes));
        while (samples.size() > 2) {
            var first = samples.removeFirst();
            var second = samples.peekFirst();
            if (second != null && nowTick - second.tick() < WINDOW_TICKS) {
                samples.addFirst(first);
                break;
            }
        }
        while (samples.size() > MAX_SAMPLES) {
            samples.removeFirst();
        }
    }

    public Map<SubstanceKey, Long> ratesPerMinute() {
        if (samples.size() < 2) return Map.of();
        Sample oldest = samples.peekFirst();
        Sample newest = samples.peekLast();
        long elapsed = newest.tick() - oldest.tick();
        if (elapsed <= 0 || oldest.revision() == newest.revision()) return Map.of();

        Set<SubstanceKey> union = new HashSet<>(oldest.contents().keySet());
        union.addAll(newest.contents().keySet());
        var transitions = samples.stream().filter(sample -> !sample.changes().isEmpty()).toList();
        // A key can disappear during the window and be consumed again after its baseline was reset.
        for (var transition : transitions) union.addAll(transition.contents().keySet());
        var rates = new TreeMap<SubstanceKey, Long>();
        for (SubstanceKey key : union) {
            Sample baseline = oldest;
            for (var transition : transitions) {
                if (transition.changes().stream().anyMatch(change -> change.affects(key))) baseline = transition;
            }
            if (baseline == newest) continue;
            long before = baseline.contents().getOrDefault(key, 0L);
            long after = newest.contents().getOrDefault(key, 0L);
            long delta = after - before;
            if (delta == 0L) continue;
            long perMin = Math.round((double) delta * TICKS_PER_MINUTE / (newest.tick() - baseline.tick()));
            if (perMin == 0L) {
                perMin = delta > 0 ? 1L : -1L;
            }
            rates.put(key, perMin);
        }
        return Collections.unmodifiableMap(rates);
    }

    /** Null denotes replacement of a physical cell. Traversal can reorder the same members. */
    private static @Nullable List<PolicyChange> policyChanges(MatterNetworkInventory previous, MatterNetworkInventory current) {
        if (previous.members().size() != current.members().size()) return null;
        var oldPolicies = new IdentityHashMap<MatterInventory, MemberPolicy>();
        for (int i = 0; i < previous.members().size(); i++) {
            oldPolicies.put(previous.members().get(i), previous.memberPolicy(i));
        }
        var changes = new LinkedHashSet<PolicyChange>();
        for (int i = 0; i < current.members().size(); i++) {
            var before = oldPolicies.get(current.members().get(i));
            if (before == null) return null;
            var after = current.memberPolicy(i);
            if (before != after) changes.add(new PolicyChange(before, after));
        }
        return List.copyOf(changes);
    }
}
