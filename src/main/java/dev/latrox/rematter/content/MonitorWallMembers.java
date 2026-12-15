package dev.latrox.rematter.content;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.jspecify.annotations.Nullable;

/** Resolve and update wall members using loaded chunks only. Security changes precede telemetry refreshes. */
final class MonitorWallMembers {
    private MonitorWallMembers() {}

    static @Nullable MatterMonitorBlockEntity master(MatterMonitorBlockEntity monitor) {
        if (monitor.isRemoved() || monitor.getLevel() == null) return null;
        if (monitor.locked()) return monitor.isWallMaster() ? monitor : null;
        if (monitor.isWallMaster()) {
            if (monitor.getLevel() instanceof ServerLevel server
                    && server.getChunkSource().getChunkNow(monitor.getBlockPos().getX() >> 4, monitor.getBlockPos().getZ() >> 4) == null) {
                return null;
            }
            return monitor;
        }
        BlockState state = monitor.getBlockState();
        if (!(state.getBlock() instanceof MatterMonitorBlock)) return null;
        Direction facing = state.getValue(MatterMonitorBlock.FACING);
        Direction left = MatterMonitorWall.wallLeft(facing);
        BlockPos masterPos = monitor.getBlockPos().relative(left, monitor.masterOffsetX()).below(monitor.masterOffsetY());
        if (monitor.getLevel() instanceof ServerLevel server) {
            var chunk = server.getChunkSource().getChunkNow(masterPos.getX() >> 4, masterPos.getZ() >> 4);
            if (chunk == null) return null;
            BlockState masterState = chunk.getBlockState(masterPos);
            if (!(masterState.getBlock() instanceof MatterMonitorBlock)
                    || masterState.getValue(MatterMonitorBlock.FACING) != facing) {
                return null;
            }
            if (chunk.getBlockEntity(masterPos) instanceof MatterMonitorBlockEntity candidate
                    && !candidate.isRemoved() && !candidate.locked() && candidate.isWallMaster()
                    && candidate.wallLinked() && monitor.wallLinked()
                    && candidate.securityMode() == monitor.securityMode() && Objects.equals(candidate.owner(), monitor.owner())
                    && candidate.wallWidth() == monitor.wallWidth() && candidate.wallHeight() == monitor.wallHeight()
                    && monitor.masterOffsetX() < candidate.wallWidth() && monitor.masterOffsetY() < candidate.wallHeight()) {
                return candidate;
            }
            return null;
        }
        return monitor.getLevel().getBlockEntity(masterPos) instanceof MatterMonitorBlockEntity candidate
                && !candidate.isRemoved() && !candidate.locked() && candidate.isWallMaster() ? candidate : null;
    }

    static List<BlockPos> positions(MatterMonitorBlockEntity monitor) {
        if (!monitor.isWallMaster() || (monitor.wallWidth() <= 1 && monitor.wallHeight() <= 1)) return List.of(monitor.getBlockPos());
        BlockState state = monitor.getBlockState();
        if (!(state.getBlock() instanceof MatterMonitorBlock)) return List.of(monitor.getBlockPos());
        Direction right = MatterMonitorWall.wallRight(state.getValue(MatterMonitorBlock.FACING));
        var list = new ArrayList<BlockPos>(monitor.wallWidth() * monitor.wallHeight());
        for (int dx = 0; dx < monitor.wallWidth(); dx++) {
            for (int dy = 0; dy < monitor.wallHeight(); dy++) {
                list.add(monitor.getBlockPos().relative(right, dx).above(dy));
            }
        }
        return list;
    }

    static boolean stillValid(MatterMonitorBlockEntity monitor, Player player) {
        if (monitor.locked() || !monitor.canAccess(player) || monitor.isRemoved() || monitor.getLevel() == null || monitor.getLevel().getBlockEntity(monitor.getBlockPos()) != monitor) return false;
        if (monitor.wallWidth() <= 1 && monitor.wallHeight() <= 1) return Container.stillValidBlockEntity(monitor, player);
        BlockState state = monitor.getBlockState();
        if (!(state.getBlock() instanceof MatterMonitorBlock)) return Container.stillValidBlockEntity(monitor, player);
        Direction right = MatterMonitorWall.wallRight(state.getValue(MatterMonitorBlock.FACING));
        BlockPos farCorner = monitor.getBlockPos().relative(right, monitor.wallWidth() - 1).above(monitor.wallHeight() - 1);
        AABB box = new AABB(
                Math.min(monitor.getBlockPos().getX(), farCorner.getX()),
                Math.min(monitor.getBlockPos().getY(), farCorner.getY()),
                Math.min(monitor.getBlockPos().getZ(), farCorner.getZ()),
                Math.max(monitor.getBlockPos().getX(), farCorner.getX()) + 1.0,
                Math.max(monitor.getBlockPos().getY(), farCorner.getY()) + 1.0,
                Math.max(monitor.getBlockPos().getZ(), farCorner.getZ()) + 1.0);
        return box.distanceToSqr(player.position()) <= 64.0;
    }

    static boolean setSecurityMode(MatterMonitorBlockEntity monitor, Player player, SecurityMode next,
                                   BiConsumer<MatterMonitorBlockEntity, SecurityMode> apply) {
        if (monitor.locked() || !monitor.networkLive() || player.isSpectator() || !monitor.canManageSecurity(player) || next == null) return false;
        if (monitor.securityMode() == next) return true;
        if (monitor.getLevel() instanceof ServerLevel server && monitor.getBlockState().getBlock() instanceof MatterMonitorBlock) {
            Direction facing = monitor.getBlockState().getValue(MatterMonitorBlock.FACING);
            Block block = monitor.getBlockState().getBlock();
            List<BlockPos> affectedPositions = new ArrayList<>();
            if (monitor.isWallMaster() && (monitor.wallWidth() > 1 || monitor.wallHeight() > 1)) {
                Direction right = MatterMonitorWall.wallRight(facing);
                var members = new ArrayList<MatterMonitorBlockEntity>(monitor.wallWidth() * monitor.wallHeight());
                for (int dx = 0; dx < monitor.wallWidth(); dx++) {
                    for (int dy = 0; dy < monitor.wallHeight(); dy++) {
                        BlockPos p = monitor.getBlockPos().relative(right, dx).above(dy);
                        affectedPositions.add(p);
                        var chunk = server.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4);
                        if (chunk != null && chunk.getBlockEntity(p) instanceof MatterMonitorBlockEntity member
                                && !member.isRemoved() && !member.locked() && Objects.equals(member.owner(), monitor.owner())
                                && member.wallWidth() == monitor.wallWidth() && member.wallHeight() == monitor.wallHeight()
                                && member.masterOffsetX() == dx && member.masterOffsetY() == dy) {
                            members.add(member);
                        }
                    }
                }
                // Apply security mode to ALL tiles FIRST so slaves and master agree before telemetry & alarm updates (P2-01).
                for (var member : members) {
                    apply.accept(member, next);
                }
            } else {
                affectedPositions.add(monitor.getBlockPos());
                apply.accept(monitor, next);
            }
            // Only linked panels participate in multi-panel wall topology; Solo panels never recompute neighbor walls (P2-02).
            if (monitor.wallLinked()) {
                MatterMonitorWall.recomputeAround(server, monitor.getBlockPos(), facing);
            }
            var resolvedMaster = monitor.findLoadedWallMaster();
            if (resolvedMaster != null) {
                resolvedMaster.refreshTelemetryNow();
            }
            for (BlockPos p : affectedPositions) {
                MatterMonitorBlock.notifyLoadedAlarmNeighbors(server, p, facing, block);
            }
            return true;
        }
        apply.accept(monitor, next);
        return true;
    }

    private static int networkScore(MachineMatterNetwork net) {
        if (!net.managementAvailable()) return 0;
        if (net.ready()) return 4;
        if (!net.machines().isEmpty()) return 3;
        if (net.hasCables()) return 2;
        return 1;
    }

    static MachineMatterNetwork network(MatterMonitorBlockEntity monitor, boolean deep) {
        MachineMatterNetwork best = monitor.matterNetworkDirect(deep);
        int bestScore = networkScore(best);
        if (bestScore >= 4 || !monitor.isWallMaster() || (monitor.wallWidth() <= 1 && monitor.wallHeight() <= 1)
                || !(monitor.getLevel() instanceof ServerLevel server)) {
            return best;
        }
        Direction facing = monitor.getBlockState().getValue(MatterMonitorBlock.FACING);
        Direction right = MatterMonitorWall.wallRight(facing);
        for (int dx = 0; dx < monitor.wallWidth(); dx++) {
            for (int dy = 0; dy < monitor.wallHeight(); dy++) {
                if (dx == 0 && dy == 0) continue;
                BlockPos p = monitor.getBlockPos().relative(right, dx).above(dy);
                var chunk = server.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4);
                if (chunk != null && chunk.getBlockEntity(p) instanceof MatterMonitorBlockEntity member
                        && !member.isRemoved() && member.wallLinked()
                        && member.securityMode() == monitor.securityMode() && Objects.equals(member.owner(), monitor.owner())
                        && member.wallWidth() == monitor.wallWidth() && member.wallHeight() == monitor.wallHeight()
                        && member.masterOffsetX() == dx && member.masterOffsetY() == dy) {
                    var memberNet = member.matterNetworkDirect(deep);
                    int score = networkScore(memberNet);
                    if (score > bestScore) {
                        best = memberNet;
                        bestScore = score;
                        if (bestScore >= 4) return best;
                    }
                }
            }
        }
        return best;
    }

    static void notifySelf(MatterMonitorBlockEntity monitor) {
        if (!(monitor.getLevel() instanceof ServerLevel server)) return;
        BlockState state = monitor.getBlockState();
        if (state.getBlock() instanceof MatterMonitorBlock) {
            MatterMonitorBlock.notifyLoadedAlarmNeighbors(server, monitor.getBlockPos(), state.getValue(MatterMonitorBlock.FACING), state.getBlock());
        }
    }

    static void notifyWall(MatterMonitorBlockEntity monitor) {
        if (!(monitor.getLevel() instanceof ServerLevel server)) return;
        BlockState masterState = monitor.getBlockState();
        if (!(masterState.getBlock() instanceof MatterMonitorBlock)) return;
        Direction facing = masterState.getValue(MatterMonitorBlock.FACING);
        Block block = masterState.getBlock();
        for (BlockPos p : monitor.wallPositions()) {
            MatterMonitorBlock.notifyLoadedAlarmNeighbors(server, p, facing, block);
        }
    }

    static void updateActive(MatterMonitorBlockEntity monitor, boolean active) {
        if (!(monitor.getLevel() instanceof ServerLevel server)) return;
        for (BlockPos p : monitor.wallPositions()) {
            var chunk = server.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4);
            if (chunk == null) continue;
            BlockState state = chunk.getBlockState(p);
            if (state.getBlock() instanceof MatterMonitorBlock && state.getValue(MatterMonitorBlock.ACTIVE) != active) {
                server.setBlock(p, state.setValue(MatterMonitorBlock.ACTIVE, active), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            }
        }
    }
}
