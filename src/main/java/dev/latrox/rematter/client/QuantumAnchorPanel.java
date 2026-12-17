package dev.latrox.rematter.client;

import static dev.latrox.rematter.client.QuantumScreen.*;
import static dev.latrox.rematter.client.UiPalette.*;

import dev.latrox.rematter.network.ChunkMapPayload;
import dev.latrox.rematter.network.ClientChunkMaps;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import org.jspecify.annotations.Nullable;

/** A single upgrade covers this device and, on a chunk boundary, the connector's attached block. */
final class QuantumAnchorPanel {
    private static final int MAP_X = 9, MAP_Y = 23, CELL = 5;
    private static final Component UPGRADE_NAME = Component.translatable("item.rematter.anchor_upgrade");
    private final QuantumScreen s;
    private boolean initialized, requested, active;
    private int total, chunks;

    QuantumAnchorPanel(QuantumScreen screen) { s = screen; }

    void refresh() {
        var menu = s.getMenu();
        boolean visible = s.on(Tab.ANCHOR);
        menu.setAnchorTab(visible);
        if (!visible || !menu.canManageAnchor()) {
            requested = false;
            return;
        }
        // Request on entry or a coverage change. Repainting the screen never polls the server.
        if (requested && active == menu.anchorActive() && total == menu.ownerTotalChunks()
                && chunks == menu.anchorChunks()) return;
        // Container IDs can be reused. Clear the previous menu's map once, then retain ours on rapid tab switches.
        if (!initialized) {
            ClientChunkMaps.clear();
            initialized = true;
        }
        requested = true;
        active = menu.anchorActive();
        total = menu.ownerTotalChunks();
        chunks = menu.anchorChunks();
        ClientPacketDistributor.sendToServer(new ChunkMapPayload.Request(menu.containerId));
    }

    private Component coverage() {
        if (s.getMenu().controller()) return tr("anchor_controller");
        return tr(chunks == 2 ? "anchor_boundary" : "anchor_connector");
    }

    void draw(int x, int y) {
        var menu = s.getMenu();
        boolean owner = menu.canManageAnchor();
        s.inset(119, 23, 192, 24);
        s.icon(UiIcon.LOCATE, 124, 27, SKY);
        s.text(UPGRADE_NAME, 145, 31, 135, TEXT);
        s.inset(119, 51, 192, 76);
        if (owner) {
            var map = ClientChunkMaps.forContainer(menu.containerId);
            var cell = ChunkMapWidget.cellAt(x, y, MAP_X, MAP_Y, CELL);
            ChunkMapWidget.draw(s.g, MAP_X, MAP_Y, CELL, map, active, SKY, cell == null ? -1 : cell.bitIndex());
            drawStatus();
            s.g.fill(10, 134, 16, 140, active ? ACCENT_BRIGHT : SKY);
            s.text(Component.translatable("screen.rematter.chunk_map.legend_this"), 19, 133, 57, TEXT);
            s.g.fill(81, 134, 87, 140, WARNING);
            s.text(Component.translatable("screen.rematter.chunk_map.legend_other"), 90, 133, 40, MUTED);
            if (map != null) {
                s.right(Component.translatable("screen.rematter.chunk_map.chunk_coords",
                        map.centerChunkX(), map.centerChunkZ()), 310, 133, 114, MUTED);
            }
        } else {
            int size = ChunkMapWidget.pixelSize(CELL);
            s.inset(MAP_X, MAP_Y, size, size);
            s.icon(UiIcon.LOCKED, MAP_X + size / 2 - 8, MAP_Y + size / 2 - 8, MUTED);
            s.icon(UiIcon.LOCKED, 287, 27, MUTED);
            s.hint(tr("anchor_owner"), 126, 78, 178);
        }
        var inventory = Component.translatable("screen.rematter.inventory");
        s.text(inventory, 160 - Math.min(56, s.widthOf(inventory)) / 2, 133, 56, MUTED);
        for (var slot : menu.slots) {
            if (!slot.isActive()) continue;
            ScreenChrome.slot(s.g, slot.x - 1, slot.y - 1);
            if (slot == menu.slots.getFirst()) {
                s.line(slot.x - 1, slot.y - 1, 18, UPGRADE);
                if (!slot.hasItem()) s.icon(UiIcon.LOCATE, slot.x, slot.y, GHOST);
            }
        }
    }

    private void drawStatus() {
        var menu = s.getMenu();
        boolean installed = menu.slots.getFirst().hasItem();
        int max = menu.maxChunks();
        int color = !installed ? MUTED : active ? IN : WARNING;
        s.icon(!installed ? UiIcon.LOCATE : active ? UiIcon.STATUS_WORKING : UiIcon.STATUS_BLOCKED,
                124, 53, !installed ? MUTED : WHITE);
        s.text(tr(!installed ? "anchor_empty" : active ? "anchor_active" : "anchor_paused"), 145, 57, 159, color);
        s.text(Component.translatable("screen.rematter.spatial_anchor.quota", total, max),
                126, 72, 179, total >= max && !active ? WARNING : TEXT);
        s.line(126, 84, 178, BORDER);
        s.hint(coverage(), 126, 90, 178);
        s.text(tr("anchor_no_cost"), 126, 114, 178, SKY);
    }

    @Nullable List<Component> hint(int x, int y) {
        var menu = s.getMenu();
        if (!menu.canManageAnchor()) return null;
        var tip = ChunkMapWidget.tooltip(x, y, MAP_X, MAP_Y, CELL, ClientChunkMaps.forContainer(menu.containerId), active);
        if (tip != null) return tip;
        var slot = menu.slots.getFirst();
        if (slot.isActive() && !slot.hasItem() && x >= slot.x && x < slot.x + 16 && y >= slot.y && y < slot.y + 16) {
            return List.of(UPGRADE_NAME, coverage(), tr("anchor_no_cost"));
        }
        return null;
    }
}
