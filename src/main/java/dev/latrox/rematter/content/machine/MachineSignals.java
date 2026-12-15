package dev.latrox.rematter.content.machine;

import dev.latrox.rematter.content.IndustrialStructure;
import dev.latrox.rematter.content.MachineBlock;
import dev.latrox.rematter.content.MachineBlockEntity;
import dev.latrox.rematter.content.MachinePortBlockEntity;
import dev.latrox.rematter.content.MachinePortMode;
import dev.latrox.rematter.content.PortSides;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;

/** Read-only, chunk-safe sampling shared by machine controls and port automation. */
public final class MachineSignals {
    private MachineSignals() {}

    private static boolean signalAreaLoaded(Level level, BlockPos center) {
        if (!(level instanceof ServerLevel server)) return level != null;
        var chunkSource = server.getChunkSource();
        int minCx = (center.getX() - 3) >> 4, maxCx = (center.getX() + 3) >> 4;
        int minCz = (center.getZ() - 3) >> 4, maxCz = (center.getZ() + 3) >> 4;
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                if (chunkSource.getChunkNow(cx, cz) == null) return false;
            }
        }
        return true;
    }
    /**
     * Evaluates Redstone control signal without force-loading unloaded neighbor chunks.
     * Returns {@code null} when a required signal border chunk is not loaded.
     */
    public static @Nullable Boolean evaluate(MachineBlockEntity machine) {
        Level level = machine.getLevel();
        BlockPos worldPosition = machine.getBlockPos();
        if (level == null) return Boolean.FALSE;
        if (!signalAreaLoaded(level, worldPosition)) return null;
        if (!IndustrialStructure.isIndustrial(machine.kind())) {
            if (MachinePortMode.configurable(machine.kind())) {
                Direction front = machine.getBlockState().getValue(MachineBlock.FACING);
                boolean hasDedicated = false;
                boolean dedicatedSignal = false;
                for (var side : MachinePortMode.Side.values()) {
                    if (!PortSides.available(machine.kind(), side)) continue;
                    if (machine.portMode(side) == MachinePortMode.REDSTONE) {
                        hasDedicated = true;
                        Direction worldSide = side.world(front);
                        if (!dedicatedSignal && level.getSignal(worldPosition.relative(worldSide), worldSide) > 0) {
                            dedicatedSignal = true;
                        }
                    }
                }
                if (hasDedicated) return dedicatedSignal;
            }
            return level.hasNeighborSignal(worldPosition);
        }
        if (level.hasNeighborSignal(worldPosition)) return Boolean.TRUE;
        var formation = IndustrialStructure.inspect(machine);
        if (!formation.formed()) return Boolean.FALSE;
        boolean hasDedicated = false;
        boolean dedicatedSignal = false;
        boolean autoSignal = false;
        boolean sawUnknown = false;
        for (var port : formation.ports()) {
            if (level instanceof ServerLevel server
                    && server.getChunkSource().getChunkNow(port.position().getX() >> 4, port.position().getZ() >> 4) == null) {
                sawUnknown = true;
                continue;
            }
            if (!(level.getBlockEntity(port.position()) instanceof MachinePortBlockEntity pbe)) continue;
            var mode = pbe.mode();
            if (mode == MachinePortMode.REDSTONE) {
                hasDedicated = true;
                if (!signalAreaLoaded(level, port.position())) { sawUnknown = true; continue; }
                if (!dedicatedSignal && level.hasNeighborSignal(port.position())) dedicatedSignal = true;
            } else if (mode == MachinePortMode.AUTOMATIC) {
                if (!signalAreaLoaded(level, port.position())) { sawUnknown = true; continue; }
                if (!autoSignal && level.hasNeighborSignal(port.position())) autoSignal = true;
            }
        }
        if (hasDedicated) return dedicatedSignal ? Boolean.TRUE : (sawUnknown ? null : Boolean.FALSE);
        return autoSignal ? Boolean.TRUE : (sawUnknown ? null : Boolean.FALSE);
    }
}
