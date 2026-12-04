package dev.latrox.rematter.client;

import dev.latrox.rematter.network.StructureHintPayload;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ClientStructureHintsTest {
    private static final Identifier OVERWORLD = Identifier.withDefaultNamespace("overworld");
    private static final Identifier NETHER = Identifier.withDefaultNamespace("the_nether");

    @Test void remoteMenuRetainsItsDiagnosticWithoutRenderingItAtMatchingLocalCoordinates() {
        var overlay = new ClientStructureHints.Overlay();
        var hint = new StructureHintPayload(3, NETHER, BlockPos.ZERO, "block.rematter.reactor_casing", "");
        overlay.accept(hint, 100);
        overlay.keepWhileOpen(hint, 200);
        assertFalse(overlay.visible(OVERWORLD, 200));
        assertTrue(overlay.visible(NETHER, 201));
    }

    @Test void openMenuMaintainsItsOwnOverlayAndClosingStartsTheExpiry() {
        var overlay = new ClientStructureHints.Overlay();
        var hint = new StructureHintPayload(3, OVERWORLD, BlockPos.ZERO, "block.rematter.reactor_casing", "");
        var otherMenu = new StructureHintPayload(4, OVERWORLD, BlockPos.ZERO, "block.rematter.reactor_casing", "");
        overlay.accept(hint, 100);
        overlay.keepWhileOpen(hint, 24_090);
        assertTrue(overlay.visible(OVERWORLD, 24_120));
        overlay.keepWhileOpen(otherMenu, 48_000);
        assertTrue(overlay.visible(OVERWORLD, 48_090));
        assertFalse(overlay.visible(OVERWORLD, 48_091));
    }

    @Test void disablingOrCompletingAPreviewImmediatelyHidesIt() {
        var overlay = new ClientStructureHints.Overlay();
        var shown = new StructureHintPayload(3, OVERWORLD, BlockPos.ZERO, "block.rematter.reactor_casing", "");
        var disabled = new StructureHintPayload(3, OVERWORLD, shown.position(), shown.expected(), shown.orientation(),
                shown.entries(), true, shown.minBounds(), shown.maxBounds(), false);
        for (var cleared : java.util.List.of(disabled, StructureHintPayload.EMPTY)) {
            overlay.accept(shown, 5);
            assertTrue(overlay.visible(OVERWORLD, 5));
            overlay.accept(cleared, 6);
            overlay.keepWhileOpen(shown, 7);
            assertFalse(overlay.visible(OVERWORLD, 7));
        }
    }
}
