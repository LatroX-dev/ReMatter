package dev.latrox.rematter.compat.cc;

import dan200.computercraft.api.lua.LuaException;
import dan200.computercraft.api.lua.LuaFunction;
import dan200.computercraft.api.peripheral.IPeripheral;
import dev.latrox.rematter.api.MatterNetworkView;
import dev.latrox.rematter.api.ReMatterApi;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.MachineBlockEntity;
import dev.latrox.rematter.content.MatterMonitorBlockEntity;
import dev.latrox.rematter.content.SecurityMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jspecify.annotations.Nullable;

/** Read-only CC:Tweaked peripheral for ReMatter network machines and Matter Monitors. */
public final class MatterNetworkPeripheral implements IPeripheral {
    private static final int MAX_LIST_ENTRIES = 512;
    private final BlockEntity host;
    private final String peripheralType;

    public MatterNetworkPeripheral(MachineBlockEntity machine) {
        this.host = machine;
        this.peripheralType = "rematter_" + machine.kind().id();
    }

    public MatterNetworkPeripheral(MatterMonitorBlockEntity monitor) {
        this.host = monitor;
        this.peripheralType = "rematter_matter_monitor";
    }

    @Override public String getType() { return peripheralType; }
    @Override public Object getTarget() { return host; }

    @Override
    public boolean equals(@Nullable IPeripheral other) {
        return other instanceof MatterNetworkPeripheral p && p.host == this.host;
    }

    private boolean accessible() {
        if (!(host.getLevel() instanceof ServerLevel level) || !level.getServer().isSameThread()
                || host.isRemoved() || !level.isLoaded(host.getBlockPos())
                || level.getBlockEntity(host.getBlockPos()) != host) return false;
        return host instanceof MachineBlockEntity machine && machine.securityMode() == SecurityMode.PUBLIC
                || host instanceof MatterMonitorBlockEntity monitor && monitor.securityMode() == SecurityMode.PUBLIC;
    }

    private ServerLevel requireAccessible() throws LuaException {
        if (!accessible() || !(host.getLevel() instanceof ServerLevel level)) {
            throw new LuaException("Device unavailable or not public");
        }
        return level;
    }

    private Optional<MatterNetworkView> view() throws LuaException {
        ServerLevel level = requireAccessible();
        return ReMatterApi.networkAt(level, host.getBlockPos());
    }

    @LuaFunction(mainThread = true)
    public boolean isNetworkReady() throws LuaException {
        return view().map(MatterNetworkView::ready).orElse(false);
    }

    @LuaFunction(mainThread = true)
    public String getNetworkStatus() throws LuaException {
        return view().map(MatterNetworkView::status).orElse("missing_network");
    }

    @LuaFunction(mainThread = true)
    public long getMatterAmount(String substanceId, String phase) throws LuaException {
        if (substanceId == null || phase == null) throw new LuaException("substanceId and phase are required");
        SubstanceKey key;
        try {
            key = SubstanceKey.of(substanceId, Phase.valueOf(phase.toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException invalid) {
            throw new LuaException("Invalid substance or phase: " + substanceId + " [" + phase + "]");
        }
        return view().map(v -> v.amount(key)).orElse(0L);
    }

    @LuaFunction(mainThread = true)
    public List<Map<String, Object>> listMatter() throws LuaException {
        var opt = view();
        if (opt.isEmpty()) return List.of();
        List<Map<String, Object>> out = new ArrayList<>();
        for (var entry : opt.get().contents().entrySet()) {
            if (out.size() >= MAX_LIST_ENTRIES) break;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", entry.getKey().id().toString());
            row.put("phase", entry.getKey().phase().name().toLowerCase(Locale.ROOT));
            row.put("amount", entry.getValue());
            out.add(row);
        }
        return out;
    }

    @LuaFunction(mainThread = true)
    public long getUsedCapacity() throws LuaException {
        return view().map(MatterNetworkView::totalStored).orElse(0L);
    }

    @LuaFunction(mainThread = true)
    public long getCapacity() throws LuaException {
        return view().map(MatterNetworkView::capacity).orElse(0L);
    }

    @LuaFunction(mainThread = true)
    public long getFreeCapacity() throws LuaException {
        return view().map(MatterNetworkView::freeSpace).orElse(0L);
    }

    @LuaFunction(mainThread = true)
    public Map<String, Object> getEnergyStats() throws LuaException {
        var opt = view();
        Map<String, Object> map = new LinkedHashMap<>();
        long gen = opt.map(MatterNetworkView::energyGeneratedPerTick).orElse(0L);
        long use = opt.map(MatterNetworkView::energyConsumedPerTick).orElse(0L);
        map.put("generatedPerTick", gen);
        map.put("consumedPerTick", use);
        map.put("netPerTick", gen - use);
        map.put("stored", opt.map(MatterNetworkView::energyStored).orElse(0L));
        map.put("capacity", opt.map(MatterNetworkView::energyCapacity).orElse(0L));
        return map;
    }

    @LuaFunction(mainThread = true)
    public Map<String, Object> getWorkerStats() throws LuaException {
        var opt = view();
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("total", opt.map(MatterNetworkView::totalWorkers).orElse(0));
        map.put("working", opt.map(MatterNetworkView::workingWorkers).orElse(0));
        map.put("stalled", opt.map(MatterNetworkView::stalledWorkers).orElse(0));
        return map;
    }

    @LuaFunction(mainThread = true)
    public String getMachineKind() {
        if (!accessible()) return "";
        return host instanceof MachineBlockEntity m ? m.kind().id() : "matter_monitor";
    }

    @LuaFunction(mainThread = true)
    public String getMachineStatus() throws LuaException {
        requireAccessible();
        if (host instanceof MachineBlockEntity m) {
            return m.machineStatus();
        }
        if (host instanceof MatterMonitorBlockEntity m) {
            return m.networkReady() ? "ready" : "missing_network";
        }
        return "unknown";
    }

    @LuaFunction(mainThread = true)
    public Map<String, Object> getReactorStats() throws LuaException {
        requireAccessible();
        Map<String, Object> map = new LinkedHashMap<>();
        if (host instanceof MachineBlockEntity m && m.kind().isEnergyReactor()) {
            var t = m.reactorTelemetry();
            map.put("flux", t.flux());
            map.put("generatedPerTick", t.generatedPerTick());
            map.put("energyStored", t.energyStored());
            map.put("energyCapacity", t.energyCapacity());
            map.put("cooled", t.cooled());
        }
        return map;
    }
}
