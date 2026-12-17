package dev.latrox.rematter.content;

import dev.latrox.rematter.content.preparation.PreparationTier;
import dev.latrox.rematter.energy.EnergyCubeBlock;
import dev.latrox.rematter.energy.EnergyCubeBlockEntity;
import dev.latrox.rematter.primal.DimensionalEntangledLinkBlock;
import dev.latrox.rematter.primal.EntangledLinkBlock;
import dev.latrox.rematter.primal.EntangledLinks;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.jspecify.annotations.Nullable;

/** Checks loaded cable security, physical connector sides and endpoint ownership. */
final class CablePowerAccess {
    private CablePowerAccess() {}

    record NodeSecurity(@Nullable UUID owner, SecurityMode mode) {
        boolean validEntry() { return owner != null || mode == SecurityMode.PUBLIC; }
    }

    static boolean isReMatterEnergyEndpoint(net.minecraft.world.level.block.Block block) {
        return block instanceof MachineBlock
                || block instanceof MachinePortBlock
                || block instanceof QuantumControllerBlock
                || block instanceof EnergyCubeBlock
                || block instanceof WirelessAccessPointBlock
                || block instanceof SpatialAnchorBlock
                || block instanceof FluidPumpBlock
                || block instanceof ChargingPadBlock;
    }

    static boolean isReMatterConduitOrAuxiliary(net.minecraft.world.level.block.Block block) {
        return block instanceof MatterCableBlock
                || block instanceof MatterCableRelayBlock
                || block instanceof EntangledLinkBlock
                || block instanceof DimensionalEntangledLinkBlock
                || block instanceof MatterLevelEmitterBlock;
    }

    static @Nullable NodeSecurity readNodeSecurity(ServerLevel level, BlockPos pos) {
        var chunk = loaded(level, pos);
        if (chunk == null) return null;
        var state = chunk.getBlockState(pos);
        if (state.getBlock() instanceof MatterCableBlock) {
            return new NodeSecurity(CableOwners.owner(level, pos), CableOwners.mode(level, pos));
        }
        if (state.getBlock() instanceof MatterCableRelayBlock) {
            if (chunk.getBlockEntity(pos) instanceof MatterCableRelayBlockEntity relay) {
                return new NodeSecurity(relay.owner(), relay.securityMode());
            }
            return null;
        }
        var link = EntangledLinks.loaded(level, pos).orElse(null);
        if (link != null) return new NodeSecurity(link.owner(), link.securityMode());
        var dlink = EntangledLinks.loadedDimensional(level, pos).orElse(null);
        if (dlink != null) return new NodeSecurity(dlink.owner(), dlink.securityMode());
        return null;
    }

    static boolean canAcceptIncomingSource(ServerLevel level, BlockPos originPos, Direction side, NodeSecurity entry) {
        BlockPos adjacent = originPos.relative(side);
        var incomingChunk = loaded(level, adjacent);
        if (incomingChunk == null) return false;
        var incomingEntity = incomingChunk.getBlockEntity(adjacent);
        if (incomingEntity instanceof QuantumControllerBlockEntity) return false;
        if (incomingEntity instanceof EnergyCubeBlockEntity cube) {
            return MachineAccess.canConnectCableToDevice(level, entry.owner(), entry.mode(), cube.owner(), cube.securityMode());
        }
        if (incomingEntity instanceof MachineBlockEntity machine) {
            return MachineAccess.canConnectCableToDevice(level, entry.owner(), entry.mode(), machine.networkOwner(), machine.securityMode());
        }
        if (incomingEntity instanceof MachinePortBlockEntity port) {
            var controller = port.controller(null);
            return controller != null && MachineAccess.canConnectCableToDevice(level, entry.owner(), entry.mode(),
                    controller.networkOwner(), controller.securityMode());
        }
        return true;
    }

    /** Applies the cable's physical side rules before consulting the endpoint's FE capability. Any other block may push FE in. */
    static boolean allowsEndpoint(BlockState state, Direction side) {
        if (state.getBlock() instanceof MachineBlock machine) {
            return (machine.kind().processes() || machine.kind().generator()) && !PreparationTier.manual(machine.kind())
                    && MatterCableConnectionPolicy.acceptsMachine(machine.kind(), state.getValue(MachineBlock.FACING), side);
        }
        if (state.getBlock() instanceof MachinePortBlock) {
            return MatterCableConnectionPolicy.acceptsPort(state.getValue(MachinePortBlock.FORMED),
                    state.getValue(MachinePortBlock.FACING), side.getOpposite());
        }
        if (state.getBlock() instanceof WirelessAccessPointBlock) {
            return WirelessAccessPointBlock.connectsSide(state, side);
        }
        if (state.getBlock() instanceof SpatialAnchorBlock) {
            return SpatialAnchorBlock.connectsSide(state, side);
        }
        if (state.getBlock() instanceof FluidPumpBlock) {
            return side != Direction.DOWN;
        }
        if (state.getBlock() instanceof QuantumControllerBlock) {
            return false;
        }
        if (state.getBlock() instanceof ChargingPadBlock) {
            return side != Direction.UP;
        }
        return !state.isAir();
    }

    static @Nullable LevelChunk loaded(ServerLevel level, BlockPos pos) {
        return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
    }

    /** The player an FE recipient belongs to: a machine's owner, or the owner of the chamber a port serves. */
    static @Nullable UUID owner(ServerLevel level, BlockPos position) {
        var entity = level.getBlockEntity(position);
        if (entity instanceof MachineBlockEntity machine) return machine.networkOwner();
        if (entity instanceof EnergyCubeBlockEntity cube) return cube.owner();
        if (entity instanceof WirelessAccessPointBlockEntity ap) return ap.owner();
        if (entity instanceof SpatialAnchorBlockEntity anchor) return anchor.owner();
        if (entity instanceof FluidPumpBlockEntity pump) return pump.owner();
        if (entity instanceof ChargingPadBlockEntity pad) return pad.owner();
        if (entity instanceof MachinePortBlockEntity port) {
            var controller = port.controller(null);
            return controller == null ? null : controller.networkOwner();
        }
        return null;
    }

    static SecurityMode endpointMode(ServerLevel level, BlockPos position) {
        var entity = level.getBlockEntity(position);
        if (entity instanceof MachineBlockEntity machine) return machine.securityMode();
        if (entity instanceof EnergyCubeBlockEntity cube) return cube.securityMode();
        if (entity instanceof WirelessAccessPointBlockEntity ap) return ap.securityMode();
        if (entity instanceof SpatialAnchorBlockEntity anchor) return anchor.securityMode();
        if (entity instanceof FluidPumpBlockEntity pump) return pump.securityMode();
        if (entity instanceof ChargingPadBlockEntity pad) return pad.securityMode();
        if (entity instanceof MachinePortBlockEntity port) {
            var controller = port.controller(null);
            return controller == null ? SecurityMode.PRIVATE : controller.securityMode();
        }
        return SecurityMode.PUBLIC;
    }
}
