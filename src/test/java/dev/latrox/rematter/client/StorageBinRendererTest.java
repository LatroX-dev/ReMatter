package dev.latrox.rematter.client;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Verifies the Storage Bin's 3D display badges emit strictly disjoint quads inside their exact bounds (zero Z-fighting). */
class StorageBinRendererTest {
    @Test void lockAndVoidBadgesEmitStrictlyDisjointQuadsWithinBounds() {
        String[] lock = {
                "..######..", ".##....##.", ".##....##.", ".##....##.", "##########",
                "##########", "####..####", "####..####", "##########", "##########"
        };
        String[] voidBin = {
                "...####...", "##########", "##########", "..........", ".########.",
                ".#.#..#.#.", ".#.#..#.#.", ".#.#..#.#.", ".#.#..#.#.", "..######.."
        };
        List<StorageBinRenderState.Quad> quads = new ArrayList<>();
        StorageBinRenderer.emitFramedBadge(quads, -0.325F, 0.160F, 0.140F, lock, UiPalette.AMBER, UiPalette.BORDER, UiPalette.RECESS);
        StorageBinRenderer.emitFramedBadge(quads, 0.185F, 0.160F, 0.140F, voidBin, UiPalette.EMBER, UiPalette.BORDER, UiPalette.RECESS);

        assertFalse(quads.isEmpty());
        assertTrue(quads.stream().anyMatch(q -> q.color() == UiPalette.AMBER), "Lock badge must draw Amber pixels");
        assertTrue(quads.stream().anyMatch(q -> q.color() == UiPalette.EMBER), "Void badge must draw Ember pixels");
        for (int i = 0; i < quads.size(); i++) {
            var a = quads.get(i);
            assertTrue(a.x1() > a.x0() && a.y1() > a.y0(), "Every badge quad must have positive area");
            assertTrue(a.x0() >= -0.326F && a.x1() <= 0.326F && a.y0() >= 0.159F && a.y1() <= 0.301F,
                    "Badge quad must remain inside top display corners");
            for (int j = i + 1; j < quads.size(); j++) {
                var b = quads.get(j);
                boolean overlapX = Math.min(a.x1(), b.x1()) - Math.max(a.x0(), b.x0()) > 1e-5F;
                boolean overlapY = Math.min(a.y1(), b.y1()) - Math.max(a.y0(), b.y0()) > 1e-5F;
                assertFalse(overlapX && overlapY, "Badge quads must never overlap: " + a + " vs " + b);
            }
        }
    }
}
