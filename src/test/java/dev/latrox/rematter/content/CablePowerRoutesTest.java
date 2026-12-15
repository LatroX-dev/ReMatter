package dev.latrox.rematter.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.latrox.rematter.primal.EntangledLinks.DimPos;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import org.junit.jupiter.api.Test;

final class CablePowerRoutesTest {
    private static DimPos node(String dimension, int x) {
        return new DimPos(ResourceKey.create(Registries.DIMENSION,
                Identifier.fromNamespaceAndPath("minecraft", dimension)), new BlockPos(x, 64, 0));
    }

    @Test
    void aWiderRouteCanCrossADimensionAndMustRespectOneWayEdges() {
        var entry = node("overworld", 0);
        var slow = node("overworld", 1);
        var target = node("overworld", 2);
        var first = node("the_nether", 0);
        var second = node("the_nether", 2);
        var rates = Map.of(entry, 500, slow, 10, target, 400, first, 350, second, 300);
        var graph = Map.of(entry, List.of(slow, first), slow, List.of(target),
                first, List.of(second), second, List.of(first, target));
        var routes = new CablePowerRoutes(entry, rates, graph);

        assertEquals(300, routes.rate(target));
        assertEquals(3, routes.distance(target));
        assertEquals(List.of(entry, first, second, target), routes.path(target));
        assertEquals(rates.keySet(), routes.reachableNodes());
        assertThrows(UnsupportedOperationException.class, () -> routes.reachableNodes().remove(second));

        var reverse = new CablePowerRoutes(target, rates, graph);
        assertEquals(Set.of(target), reverse.reachableNodes());
        assertTrue(reverse.path(entry).isEmpty());
        assertEquals(Integer.MAX_VALUE, reverse.distance(entry));
        assertEquals(0, reverse.rate(entry));
    }

    @Test
    void equalBottlenecksPreferTheShorterRouteDespiteACycle() {
        var entry = node("overworld", 0);
        var near = node("overworld", 1);
        var far = node("overworld", 2);
        var target = node("overworld", 3);
        var rates = Map.of(entry, 80, near, 50, far, 80, target, 40);
        var graph = Map.of(entry, List.of(far, near), far, List.of(near), near, List.of(far, target));
        var routes = new CablePowerRoutes(entry, rates, graph);
        assertEquals(List.of(entry, near, target), routes.path(target));
        assertEquals(40, routes.rate(target));
        assertEquals(2, routes.distance(target));
    }

    @Test
    void anUnratedOriginCannotSupplyAConnectedCable() {
        var entry = node("overworld", 0);
        var other = node("overworld", 1);
        var routes = new CablePowerRoutes(entry, Map.of(other, 50), Map.of(entry, List.of(other)));
        assertTrue(routes.reachableNodes().isEmpty());
        assertTrue(routes.path(other).isEmpty());
        assertEquals(0, routes.rate(other));
    }
}
