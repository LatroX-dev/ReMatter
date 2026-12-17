package dev.latrox.rematter.content;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.storage.ValueInput;

/** One panel's position within a wall, including the generation used to reject stale menu actions. */
final class MonitorWallState {
    private int width;
    private int height;
    private int offsetX;
    private int offsetY;
    private boolean linked;
    private long generation = 1L;

    MonitorWallState() { reset(true); }

    int width() { return width; }
    int height() { return height; }
    int offsetX() { return offsetX; }
    int offsetY() { return offsetY; }
    boolean isMaster() { return offsetX == 0 && offsetY == 0; }
    boolean multiPanel() { return width > 1 || height > 1; }
    boolean linked() { return linked; }
    long generation() { return generation; }

    /** Restore silently. Only live topology changes publish updates and advance the generation. */
    void reset(boolean linked) {
        this.linked = linked;
        setGeometry(1, 1, 0, 0);
    }

    void placeSolo() { linked = false; }

    void load(CompoundTag raw) {
        linked = raw.getBooleanOr("wall_linked", true);
        setGeometry(raw.getIntOr("wall_w", 1), raw.getIntOr("wall_h", 1),
                raw.getIntOr("wall_ox", 0), raw.getIntOr("wall_oy", 0));
    }

    void readUpdate(ValueInput input) {
        linked = input.getBooleanOr("wl", true);
        setGeometry(input.getIntOr("ww", 1), input.getIntOr("wh", 1),
                input.getIntOr("ox", 0), input.getIntOr("oy", 0));
    }

    private boolean setGeometry(int w, int h, int x, int y) {
        w = Math.clamp(w, 1, MatterMonitorWall.MAX_WIDTH);
        h = Math.clamp(h, 1, MatterMonitorWall.MAX_HEIGHT);
        x = Math.clamp(x, 0, w - 1);
        y = Math.clamp(y, 0, h - 1);
        if (width == w && height == h && offsetX == x && offsetY == y) return false;
        width = w;
        height = h;
        offsetX = x;
        offsetY = y;
        return true;
    }

    void apply(MatterMonitorBlockEntity monitor, int w, int h, int x, int y) {
        if (!setGeometry(w, h, x, y)) return;
        generation++;
        monitor.setChanged();
        monitor.syncClient();
        MonitorWallMembers.notifySelf(monitor);
    }

    void setLinked(MatterMonitorBlockEntity monitor, boolean next) {
        if (monitor.locked() || linked == next) return;
        List<BlockPos> previous = List.of(monitor.getBlockPos());
        if (monitor.getLevel() instanceof ServerLevel) {
            var master = monitor.findLoadedWallMaster();
            if (master != null) previous = master.wallPositions();
        }
        linked = next;
        monitor.setChanged();
        monitor.syncClient();
        if (monitor.getLevel() instanceof ServerLevel server && monitor.getBlockState().getBlock() instanceof MatterMonitorBlock block) {
            recompute(monitor, server, block, previous, false);
        }
    }

    void refreshDisplay(MatterMonitorBlockEntity monitor, boolean gridChanged, List<BlockPos> previous) {
        if (gridChanged && linked && monitor.getLevel() instanceof ServerLevel server
                && monitor.getBlockState().getBlock() instanceof MatterMonitorBlock block) {
            recompute(monitor, server, block, previous, true);
        } else {
            monitor.refreshTelemetryNow();
            monitor.syncClient();
        }
    }

    /** Link changes were already sent. A display edit publishes after the new master has sampled. */
    private static void recompute(MatterMonitorBlockEntity monitor, ServerLevel server, Block block,
                                  List<BlockPos> previous, boolean publishDisplay) {
        Direction facing = monitor.getBlockState().getValue(MatterMonitorBlock.FACING);
        MatterMonitorWall.recomputeAround(server, monitor.getBlockPos(), facing);
        var master = monitor.findLoadedWallMaster();
        if (master != null) master.refreshTelemetryNow();
        if (publishDisplay) monitor.syncClient();
        for (BlockPos pos : previous) {
            MatterMonitorBlock.notifyLoadedAlarmNeighbors(server, pos, facing, block);
        }
    }

    void afterRotation(MatterMonitorBlockEntity monitor, ServerLevel server, Direction previousFacing) {
        if (monitor.locked()) return;
        generation++;
        monitor.cacheNetwork(null);
        apply(monitor, 1, 1, 0, 0);
        monitor.setChanged();
        monitor.touchTopology();
        BlockPos pos = monitor.getBlockPos();
        MatterMonitorWall.recomputeAround(server, pos, previousFacing);
        Direction currentFacing = monitor.getBlockState().getValue(MatterMonitorBlock.FACING);
        if (currentFacing != previousFacing) MatterMonitorWall.recomputeAround(server, pos, currentFacing);
        var master = monitor.findLoadedWallMaster();
        if (master != null) master.refreshTelemetryNow();
        // Both backing blocks need an update even if the numeric alarm signal stayed the same.
        Block block = monitor.getBlockState().getBlock();
        MatterMonitorBlock.notifyLoadedAlarmNeighbors(server, pos, previousFacing, block);
        if (currentFacing != previousFacing) {
            MatterMonitorBlock.notifyLoadedAlarmNeighbors(server, pos, currentFacing, block);
        }
    }
}
