package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.MatterInventory;
import dev.latrox.rematter.chemistry.MatterNetworkInventory;
import dev.latrox.rematter.content.MachineMatterNetwork.Edge;
import dev.latrox.rematter.content.MachineMatterNetwork.Node;
import dev.latrox.rematter.primal.EntangledLinks.DimPos;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

/** Builds bounded pulse segments along a shortest-path tree without querying new chunks. */
final class MatterNetworkActivity {
    private MatterNetworkActivity() {}

    private static final int MAX_ACTIVITY_SEGMENTS = 4;
    private static final int MAX_ACTIVITY_SEGMENT_LENGTH = 64;
    private static final int WITHDRAWAL = 1;
    private static final int DEPOSIT = 2;

    static void pulse(List<Node> nodes, Set<Edge> edges, Set<DimPos> cablePositions,
                      ServerLevel level, BlockPos originPos, List<MatterNetworkInventory.MemberActivity> activity) {
        DimPos origin = new DimPos(level.dimension(), originPos);
        var touched = new IdentityHashMap<MatterInventory, MatterNetworkInventory.MemberActivity>();
        activity.forEach(move -> touched.put(move.inventory(), move));
        var destinations = new LinkedHashMap<DimPos, Integer>();
        var levelsByDim = new HashMap<ResourceKey<Level>, ServerLevel>();
        for (var node : nodes) {
            levelsByDim.putIfAbsent(node.level().dimension(), node.level());
            if (node.key().equals(origin)) continue;
            int directions = 0;
            for (var member : node.inventories()) {
                var move = touched.get(member);
                if (move == null) continue;
                if (move.withdrew()) directions |= WITHDRAWAL;
                if (move.deposited()) directions |= DEPOSIT;
            }
            if (directions != 0) destinations.put(node.key(), directions);
        }
        if (destinations.isEmpty()) return;

        var neighbors = new HashMap<DimPos, List<DimPos>>();
        for (var edge : edges) {
            neighbors.computeIfAbsent(edge.first(), ignored -> new ArrayList<>()).add(edge.second());
            neighbors.computeIfAbsent(edge.second(), ignored -> new ArrayList<>()).add(edge.first());
        }
        neighbors.values().forEach(list -> list.sort(Comparator.naturalOrder()));
        var previous = new HashMap<DimPos, DimPos>();
        previous.put(origin, origin);
        var pending = new ArrayDeque<DimPos>();
        pending.add(origin);
        while (!pending.isEmpty()) {
            var position = pending.removeFirst();
            for (var neighbor : neighbors.getOrDefault(position, List.of())) {
                if (previous.putIfAbsent(neighbor, position) == null) pending.addLast(neighbor);
            }
        }

        var emitted = new HashSet<List<DimPos>>();
        for (var destination : destinations.entrySet()) {
            if (!previous.containsKey(destination.getKey())) continue;
            var route = new ArrayList<DimPos>();
            for (var position = destination.getKey(); !position.equals(origin); position = previous.get(position)) {
                route.add(position);
            }
            if ((destination.getValue() & WITHDRAWAL) != 0) pulseRoute(cablePositions, levelsByDim, route, emitted);
            if ((destination.getValue() & DEPOSIT) != 0) {
                Collections.reverse(route);
                pulseRoute(cablePositions, levelsByDim, route, emitted);
            }
            if (emitted.size() >= MAX_ACTIVITY_SEGMENTS) return;
        }
    }

    private static void pulseRoute(Set<DimPos> cablePositions, Map<ResourceKey<Level>, ServerLevel> levelsByDim, List<DimPos> route, Set<List<DimPos>> emitted) {
        var segment = new ArrayList<DimPos>();
        ResourceKey<Level> currentDim = null;
        for (int i = 0; i <= route.size() && emitted.size() < MAX_ACTIVITY_SEGMENTS; i++) {
            DimPos step = i < route.size() ? route.get(i) : null;
            boolean isCable = step != null && cablePositions.contains(step);
            if (isCable && (currentDim == null || currentDim.equals(step.dimension()))) {
                currentDim = step.dimension();
                if (segment.size() < MAX_ACTIVITY_SEGMENT_LENGTH) segment.add(step);
            } else {
                if (!segment.isEmpty() && currentDim != null) {
                    var key = List.copyOf(segment);
                    ServerLevel segLevel = levelsByDim.get(currentDim);
                    if (segLevel != null && emitted.add(key)) {
                        MatterCableActivity.pulse(segLevel, segment.stream().map(DimPos::pos).toList());
                    }
                    segment.clear();
                    currentDim = null;
                }
                if (isCable && emitted.size() < MAX_ACTIVITY_SEGMENTS) {
                    currentDim = step.dimension();
                    segment.add(step);
                }
            }
        }
    }
}
