package dev.latrox.rematter.content;

import dev.latrox.rematter.primal.EntangledLinks.DimPos;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/** Finds the highest-throughput path from one cable, preferring fewer hops at equal rates. */
final class CablePowerRoutes {
    private record Visit(DimPos node, int rate, int distance) {}
    private final DimPos origin;
    private final Map<DimPos, Integer> rates = new HashMap<>(), distances = new HashMap<>();
    private final Map<DimPos, DimPos> previous = new HashMap<>();

    CablePowerRoutes(DimPos origin, Map<DimPos, Integer> limits, Map<DimPos, List<DimPos>> neighbors) {
        this.origin = origin;
        var queue = new PriorityQueue<Visit>(Comparator.comparingInt(Visit::rate).reversed()
                .thenComparingInt(Visit::distance).thenComparing(Visit::node));
        int initial = limits.getOrDefault(origin, 0);
        if (initial == 0) return;
        rates.put(origin, initial);
        distances.put(origin, 0);
        previous.put(origin, origin);
        queue.add(new Visit(origin, initial, 0));
        while (!queue.isEmpty()) {
            var current = queue.remove();
            if (current.rate != rates.get(current.node) || current.distance != distances.get(current.node)) continue;
            for (var next : neighbors.getOrDefault(current.node, List.of())) {
                int rate = Math.min(current.rate, limits.getOrDefault(next, 0)), distance = current.distance + 1;
                int previousRate = rates.getOrDefault(next, 0);
                if (rate > previousRate || rate == previousRate && distance < distances.getOrDefault(next, Integer.MAX_VALUE)) {
                    rates.put(next, rate);
                    distances.put(next, distance);
                    previous.put(next, current.node);
                    queue.add(new Visit(next, rate, distance));
                }
            }
        }
    }

    int rate(DimPos target) { return rates.getOrDefault(target, 0); }
    int distance(DimPos target) { return distances.getOrDefault(target, Integer.MAX_VALUE); }
    Set<DimPos> reachableNodes() { return Collections.unmodifiableSet(rates.keySet()); }
    List<DimPos> path(DimPos target) {
        if (!previous.containsKey(target)) return List.of();
        var result = new ArrayList<DimPos>();
        for (var node = target; !node.equals(origin); node = previous.get(node)) result.add(node);
        result.add(origin);
        Collections.reverse(result);
        return result;
    }
}
