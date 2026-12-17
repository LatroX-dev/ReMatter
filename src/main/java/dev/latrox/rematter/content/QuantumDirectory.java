package dev.latrox.rematter.content;

import dev.latrox.rematter.content.QuantumConnectorBlock.Mode;
import dev.latrox.rematter.network.QuantumDevices;
import dev.latrox.rematter.network.QuantumDevices.Row;
import dev.latrox.rematter.network.QuantumPayload;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import org.jspecify.annotations.Nullable;

/** Filter during the normal telemetry walk. Retain only the requested page and a fallback if it disappears. */
public final class QuantumDirectory {
    private final QuantumDevices query;
    private final String needle;
    private final List<Row> first = new ArrayList<>(QuantumDevices.PAGE);
    private final List<Row> page = new ArrayList<>(QuantumDevices.PAGE);
    private int total;

    public QuantumDirectory(QuantumDevices query) {
        this.query = query;
        needle = normalize(query.search());
    }

    private static String normalize(String text) {
        return text.toLowerCase(Locale.ROOT).replace('_', ' ').strip();
    }

    private boolean matches(Identifier id) {
        // "Mine" should match a named mine, not every location in "minecraft:overworld".
        return normalize(needle.indexOf(':') >= 0 ? id.toString() : id.getPath()).contains(needle);
    }

    private boolean mode(Mode mode) { return query.mode() == 0 || query.mode() == mode.ordinal() + 1; }

    boolean wants(Mode mode) { return query.status() != QuantumDevices.OFFLINE && mode(mode); }

    void loaded(QuantumTelemetry.Link item, ServerLevel world, QuantumConnectorBlockEntity link) {
        var pos = item.editable() == null ? null : GlobalPos.of(world.dimension(), link.getBlockPos());
        add(item, true, pos);
    }

    void offline(QuantumNetwork net, Player viewer) {
        if (query.status() == QuantumDevices.LOADED || !net.canManage(viewer)) return;
        for (var entry : QuantumOfflineIndex.offline(net, viewer)) {
            if (mode(entry.mode())) add(new QuantumTelemetry.Link(entry.block(), entry.deviceName(),
                    entry.connectorName(), entry.mode(), 0, 0, 0, null), false, entry.position());
        }
    }

    private void add(QuantumTelemetry.Link item, boolean loaded, @Nullable GlobalPos pos) {
        if (!needle.isEmpty() && !normalize(item.deviceName()).contains(needle)
                && !normalize(item.connectorName()).contains(needle)
                && !matches(BuiltInRegistries.BLOCK.getKey(item.block()))
                && (pos == null || !matches(pos.dimension().identifier()))) return;
        int i = total++;
        boolean visible = i >= query.offset() && page.size() < QuantumDevices.PAGE;
        if (!visible && i >= QuantumDevices.PAGE) return;
        var row = new Row(QuantumPayload.Link.from(item), loaded, pos);
        if (i < QuantumDevices.PAGE) first.add(row);
        if (visible) page.add(row);
    }

    public QuantumDevices.Page result() {
        return query.offset() >= total ? new QuantumDevices.Page(query.firstPage(), first, total)
                : new QuantumDevices.Page(query, page, total);
    }
}
