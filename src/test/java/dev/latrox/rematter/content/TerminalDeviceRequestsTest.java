package dev.latrox.rematter.content;

import dev.latrox.rematter.network.TerminalDeviceActionPayload;
import dev.latrox.rematter.network.TerminalDeviceActionPayload.Action;
import dev.latrox.rematter.network.TerminalDevicesPayload;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TerminalDeviceRequestsTest {
    private static final BlockPos POSITION = new BlockPos(3, 64, -9);
    private static final String RECIPE = "rematter:water_electrolysis";

    private static TerminalDevicesPayload.Device shown(String recipe, boolean canQueue) {
        return new TerminalDevicesPayload.Device(POSITION, MachineKind.REACTOR, "paused", recipe, 0, 0, 0, canQueue);
    }

    @Test void onlyDevicesInTheShownListCanBeOpenedOrQueued() {
        var open = new TerminalDeviceActionPayload(1, POSITION, Action.OPEN, "");
        assertTrue(TerminalDeviceRequests.permits(shown(RECIPE, true), open, 20, 19));
        assertFalse(TerminalDeviceRequests.permits(null, open, 20, 19));
        assertFalse(TerminalDeviceRequests.permits(null, new TerminalDeviceActionPayload(1, POSITION, Action.QUEUE_BATCH, RECIPE), 20, 19));
    }

    @Test void requestsMatchTheShownDimensionAndPositionForEachAction() {
        var nether = net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION,
                net.minecraft.resources.Identifier.withDefaultNamespace("the_nether"));
        var differentDimension = new dev.latrox.rematter.primal.EntangledLinks.DimPos(nether, POSITION);
        var shown = new TerminalDevicesPayload.Device(POSITION, MachineKind.REACTOR, "working", RECIPE, 1, 200, 1, true);
        for (var action : Action.values()) {
            String recipe = action == Action.QUEUE_BATCH ? RECIPE : "";
            assertTrue(TerminalDeviceRequests.permits(shown, new TerminalDeviceActionPayload(1, shown.location(), action, recipe), 20, 19));
            assertFalse(TerminalDeviceRequests.permits(shown, new TerminalDeviceActionPayload(1, differentDimension, action, recipe), 20, 19));
        }
    }

    @Test void queueingRequiresTheShownRecipeAndAQueueableDevice() {
        var queue = new TerminalDeviceActionPayload(1, POSITION, Action.QUEUE_BATCH, RECIPE);
        assertTrue(TerminalDeviceRequests.permits(shown(RECIPE, true), queue, 20, 19));
        assertFalse(TerminalDeviceRequests.permits(shown(RECIPE, false), queue, 20, 19));
        assertFalse(TerminalDeviceRequests.permits(shown("rematter:other_process", true), queue, 20, 19));
    }

    @Test void atMostOneRequestIsAcceptedPerTick() {
        var open = new TerminalDeviceActionPayload(1, POSITION, Action.OPEN, "");
        assertFalse(TerminalDeviceRequests.permits(shown(RECIPE, true), open, 20, 20));
        assertTrue(TerminalDeviceRequests.permits(shown(RECIPE, true), open, 0, Long.MIN_VALUE));
    }

    @Test void cancelRequiresAnActiveOrQueuedDevice() {
        var cancel = new TerminalDeviceActionPayload(1, POSITION, Action.CANCEL_JOB, "");
        assertFalse(TerminalDeviceRequests.permits(shown(RECIPE, true), cancel, 20, 19));
        var queued = new TerminalDevicesPayload.Device(POSITION, MachineKind.REACTOR, "working", RECIPE, 0, 0, 2, true);
        assertTrue(TerminalDeviceRequests.permits(queued, cancel, 20, 19));
        var active = new TerminalDevicesPayload.Device(POSITION, MachineKind.DECOMPOSER, "working", "", 15, 200, 0, false);
        assertTrue(TerminalDeviceRequests.permits(active, cancel, 20, 19));
    }
}
