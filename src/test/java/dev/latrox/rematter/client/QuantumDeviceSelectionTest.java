package dev.latrox.rematter.client;

import static dev.latrox.rematter.client.QuantumDeviceBrowser.reconcile;
import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.latrox.rematter.client.QuantumBatchPanel.Settings;
import dev.latrox.rematter.client.QuantumDeviceBrowser.Location;
import dev.latrox.rematter.client.QuantumDeviceBrowser.Selection;
import dev.latrox.rematter.content.QuantumConnectorBlock.Mode;
import dev.latrox.rematter.content.RedstoneMode;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

class QuantumDeviceSelectionTest {
    private static Location pos(String dimension, int x) {
        return new Location(Identifier.parse(dimension), new BlockPos(x, 65, 0));
    }

    @Test void onlyPositiveEvidenceAtTheSameLocationInvalidatesASelection() {
        var a = pos("minecraft:overworld", 7);
        var b = pos("minecraft:overworld", 8);
        var aKey = new UUID(0, 7);
        var bKey = new UUID(0, 8);
        var settings = new Settings(Mode.INPUT, 32, 4, RedstoneMode.LOW);
        var selected = new LinkedHashMap<UUID, Selection>();
        selected.put(aKey, new Selection(a, settings));
        selected.put(bKey, new Selection(b, settings));

        // Removal on page one shifts #7 back from page two. Its revision may still be valid.
        reconcile(selected, b, bKey);
        reconcile(selected, pos("minecraft:overworld", 9), new UUID(0, 9));
        reconcile(selected, null, null);
        reconcile(selected, pos("minecraft:the_nether", 7), new UUID(0, 10));
        reconcile(selected, a, aKey);
        assertEquals(Set.of(aKey, bKey), selected.keySet());

        // A replacement cannot inherit a check. An offline row at a known position cannot keep one.
        reconcile(selected, a, new UUID(0, 11));
        assertEquals(Set.of(bKey), selected.keySet());
        reconcile(selected, b, null);
        assertEquals(Set.of(), selected.keySet());
    }
}
