package dev.latrox.rematter.content;

import static dev.latrox.rematter.content.MatterMonitorBlockEntity.MAX_REMOTE_RANGE;

import dev.latrox.rematter.content.MatterMonitorBlockEntity.RemoteTargetCheck;
import dev.latrox.rematter.energy.EnergyCubeBlockEntity;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

/** Binding and live-read policy shared by all ReMatter storage targets. */
final class MonitorTargetAccess {
    private MonitorTargetAccess() {}

    /** Pure pre-check validating a remote target bind against a specific anchor master position & wall footprint. */
    static RemoteTargetCheck validate(MatterMonitorBlockEntity monitor, ServerLevel server, Player player,
                                      BlockPos anchorMasterPos, List<BlockPos> anchorWallPositions,
                                      @Nullable UUID effectiveOwner, SecurityMode effectiveSecurity,
                                      BlockPos targetPos, Direction accessFace) {
        if (monitor.locked() || targetPos == null || accessFace == null || monitor.isRemoved()) return RemoteTargetCheck.INVALID;
        if (targetPos.equals(anchorMasterPos) || anchorWallPositions.contains(targetPos)) return RemoteTargetCheck.INVALID;
        if (anchorMasterPos.distSqr(targetPos) > (long) MAX_REMOTE_RANGE * MAX_REMOTE_RANGE) return RemoteTargetCheck.INVALID;
        if (!server.getWorldBorder().isWithinBounds(targetPos)) return RemoteTargetCheck.INVALID;
        if (!MonitorExternalStorage.isExternalTargetChunkSafe(server, targetPos)) return RemoteTargetCheck.INVALID;
        var chunk = server.getChunkSource().getChunkNow(targetPos.getX() >> 4, targetPos.getZ() >> 4);
        if (chunk == null) return RemoteTargetCheck.INVALID;
        if (!server.mayInteract(player, targetPos)) return RemoteTargetCheck.INVALID;
        BlockState targetState = chunk.getBlockState(targetPos);
        Identifier blockId = BuiltInRegistries.BLOCK.getKey(targetState.getBlock());
        BlockEntity be = chunk.getBlockEntity(targetPos);
        if (be instanceof ChemicalTankBlockEntity tank) {
            boolean ok = !tank.locked() && tank.canAccess(player)
                    && allows(monitor, effectiveOwner, effectiveSecurity, tank.owner(), tank.securityMode(), player);
            return ok ? new RemoteTargetCheck(true, blockId) : RemoteTargetCheck.INVALID;
        }
        if (be instanceof StorageBinBlockEntity bin) {
            boolean ok = !bin.locked() && bin.canAccess(player)
                    && allows(monitor, effectiveOwner, effectiveSecurity, bin.owner(), bin.securityMode(), player);
            return ok ? new RemoteTargetCheck(true, blockId) : RemoteTargetCheck.INVALID;
        }
        if (be instanceof FluidPumpBlockEntity pump) {
            boolean ok = !pump.locked() && pump.canAccess(player)
                    && allows(monitor, effectiveOwner, effectiveSecurity, pump.owner(), pump.securityMode(), player);
            return ok ? new RemoteTargetCheck(true, blockId) : RemoteTargetCheck.INVALID;
        }
        if (be instanceof ChargingPadBlockEntity pad) {
            boolean ok = !pad.locked() && pad.canAccess(player)
                    && allows(monitor, effectiveOwner, effectiveSecurity, pad.owner(), pad.securityMode(), player);
            return ok ? new RemoteTargetCheck(true, blockId) : RemoteTargetCheck.INVALID;
        }
        if (be instanceof EnergyCubeBlockEntity cube) {
            boolean ok = !cube.locked() && cube.canAccess(player)
                    && allows(monitor, effectiveOwner, effectiveSecurity, cube.owner(), cube.securityMode(), player);
            return ok ? new RemoteTargetCheck(true, blockId) : RemoteTargetCheck.INVALID;
        }
        if (be instanceof MachineBlockEntity machine) {
            boolean readableEnergy = machine.kind().isEnergyMatrix() || machine.kind().isEnergyReactor() || machine.energyCapacity() > 0L;
            boolean ok = readableEnergy && !machine.hasUnsupportedData() && machine.canAccess(player)
                    && allows(monitor, effectiveOwner, effectiveSecurity, machine.networkOwner(), machine.securityMode(), player);
            return ok ? new RemoteTargetCheck(true, blockId) : RemoteTargetCheck.INVALID;
        }
        if (be instanceof MachinePortBlockEntity port) {
            var ctrl = port.controller(accessFace);
            if (ctrl == null) ctrl = port.controller(null);
            boolean ok = ctrl != null && !ctrl.hasUnsupportedData() && ctrl.canAccess(player)
                    && allows(monitor, effectiveOwner, effectiveSecurity, ctrl.networkOwner(), ctrl.securityMode(), player);
            return ok ? new RemoteTargetCheck(true, blockId) : RemoteTargetCheck.INVALID;
        }
        if (be != null && be.getClass().getPackageName().startsWith("dev.latrox.rematter.")) {
            return RemoteTargetCheck.INVALID;
        }
        if (MonitorExternalStorage.isBlockedVanillaContainer(server, targetPos)) return RemoteTargetCheck.INVALID;
        return MonitorExternalStorage.hasAnyExternalReadableCap(server, targetPos, accessFace)
                ? new RemoteTargetCheck(true, blockId)
                : RemoteTargetCheck.INVALID;
    }

    static boolean allows(MatterMonitorBlockEntity monitor, @Nullable UUID targetOwner, SecurityMode targetMode, @Nullable Player viewer) {
        return allows(monitor, monitor.owner(), monitor.securityMode(), targetOwner, targetMode, viewer);
    }

    private static boolean allows(MatterMonitorBlockEntity monitor, @Nullable UUID effectiveOwner,
                                  SecurityMode effectiveSecurity,
                                  @Nullable UUID targetOwner, SecurityMode targetMode, @Nullable Player viewer) {
        if (!MachineMatterNetwork.visible(effectiveSecurity, targetMode)) return false;
        if (!MachineAccess.canConnectCableToDevice(monitor.getLevel(), effectiveOwner, effectiveSecurity, targetOwner, targetMode)) return false;
        return viewer == null || MachineAccess.allows(monitor.getLevel(), targetOwner, targetMode, viewer);
    }
}
