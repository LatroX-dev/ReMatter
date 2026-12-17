package dev.latrox.rematter.content;

import dev.latrox.rematter.celltransfer.CellTransferStationBlock;
import dev.latrox.rematter.celltransfer.CellTransferStationBlockEntity;
import dev.latrox.rematter.energy.EnergyCubeBlock;
import dev.latrox.rematter.energy.EnergyCubeBlockEntity;
import dev.latrox.rematter.primal.DimensionalEntangledLinkBlock;
import dev.latrox.rematter.primal.DimensionalEntangledLinkBlockEntity;
import dev.latrox.rematter.primal.EntangledLinkBlock;
import dev.latrox.rematter.primal.EntangledLinkBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/** Rotation permissions, orientation and neighbour updates for each supported block. */
final class WrenchRotation {
    private WrenchRotation() {}

    static InteractionResult rotate(Player player, Level level, BlockPos pos, BlockState state) {
        if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
        Block block = state.getBlock();
        if (block instanceof MachineBlock) {
            if (!(server.getBlockEntity(pos) instanceof MachineBlockEntity machine) || !machine.interact(player) || !machine.stillValid(player)) {
                return InteractionResult.FAIL;
            }
            if (!machine.canRemove(player)) return denied(player);
            Direction next = state.getValue(MachineBlock.FACING).getClockWise();
            server.setBlock(pos, state.setValue(MachineBlock.FACING, next), Block.UPDATE_ALL);
            machine.afterRotation(server);
            return rotated(server, pos);
        }
        if (block instanceof EnergyCubeBlock) {
            if (!(server.getBlockEntity(pos) instanceof EnergyCubeBlockEntity cube) || !cube.interact(player)) {
                return InteractionResult.FAIL;
            }
            if (!cube.canRemove(player)) return denied(player);
            Direction next = state.getValue(EnergyCubeBlock.FACING).getClockWise();
            server.setBlock(pos, state.setValue(EnergyCubeBlock.FACING, next), Block.UPDATE_ALL);
            cube.afterRotation(server);
            return rotated(server, pos);
        }
        if (block instanceof WirelessAccessPointBlock) {
            if (!(server.getBlockEntity(pos) instanceof WirelessAccessPointBlockEntity ap) || !ap.interact(player)) {
                return InteractionResult.FAIL;
            }
            if (!ap.canRemove(player)) return denied(player);
            Direction next = state.getValue(WirelessAccessPointBlock.FACING).getClockWise();
            server.setBlock(pos, state.setValue(WirelessAccessPointBlock.FACING, next), Block.UPDATE_ALL);
            ap.afterRotation(server);
            return rotated(server, pos);
        }
        if (block instanceof MatterLevelEmitterBlock) {
            if (!(server.getBlockEntity(pos) instanceof MatterLevelEmitterBlockEntity emitter) || !emitter.interact(player)) {
                return InteractionResult.FAIL;
            }
            if (!emitter.canRemove(player)) return denied(player);
            Direction previous = state.getValue(MatterLevelEmitterBlock.FACING);
            Direction next = previous.getClockWise();
            server.setBlock(pos, state.setValue(MatterLevelEmitterBlock.FACING, next), Block.UPDATE_ALL);
            emitter.afterRotation(server, previous);
            return rotated(server, pos);
        }
        if (block instanceof MatterMonitorBlock) {
            if (!(server.getBlockEntity(pos) instanceof MatterMonitorBlockEntity monitor) || monitor.locked() || !monitor.interact(player)) {
                return InteractionResult.FAIL;
            }
            if (!monitor.canRemove(player)) return denied(player);
            Direction previous = state.getValue(MatterMonitorBlock.FACING);
            Direction next = previous.getClockWise();
            server.setBlock(pos, state.setValue(MatterMonitorBlock.FACING, next), Block.UPDATE_ALL);
            monitor.afterRotation(server, previous);
            return rotated(server, pos);
        }
        if (block instanceof ChemicalTankBlock) {
            if (!(server.getBlockEntity(pos) instanceof ChemicalTankBlockEntity tank) || !tank.interact(player)) {
                return InteractionResult.FAIL;
            }
            if (player.isSpectator() || tank.locked()) return InteractionResult.FAIL;
            Direction next = state.getValue(ChemicalTankBlock.FACING).getClockWise();
            server.setBlock(pos, state.setValue(ChemicalTankBlock.FACING, next), Block.UPDATE_ALL);
            tank.afterRotation(server);
            return rotated(server, pos);
        }
        if (block instanceof StorageBinBlock) {
            if (!(server.getBlockEntity(pos) instanceof StorageBinBlockEntity bin) || bin.locked() || !bin.interact(player)) {
                return InteractionResult.FAIL;
            }
            if (!bin.canRemove(player)) return denied(player);
            Direction next = state.getValue(StorageBinBlock.FACING).getClockWise();
            server.setBlock(pos, state.setValue(StorageBinBlock.FACING, next), Block.UPDATE_ALL);
            bin.afterRotation(server);
            return rotated(server, pos);
        }
        if (block instanceof FluidPumpBlock) {
            if (!(server.getBlockEntity(pos) instanceof FluidPumpBlockEntity pump) || !pump.interact(player)) {
                return InteractionResult.FAIL;
            }
            if (!pump.canRemove(player)) return denied(player);
            Direction next = state.getValue(FluidPumpBlock.FACING).getClockWise();
            server.setBlock(pos, state.setValue(FluidPumpBlock.FACING, next), Block.UPDATE_ALL);
            server.invalidateCapabilities(pos);
            TransportPipeBlock.refreshAround(server, pos);
            return rotated(server, pos);
        }
        if (block instanceof QuantumControllerBlock) {
            if (!(server.getBlockEntity(pos) instanceof QuantumControllerBlockEntity hub) || !server.mayInteract(player, pos)
                    || !hub.interact(player) || !hub.canManageSecurity(player)) return InteractionResult.FAIL;
            Direction next = state.getValue(QuantumControllerBlock.FACING).getClockWise();
            server.setBlock(pos, state.setValue(QuantumControllerBlock.FACING, next), Block.UPDATE_ALL);
            hub.refresh();
            ModSounds.play(server, pos, ModSounds.WRENCH_ROTATE);
            return InteractionResult.SUCCESS;
        }
        if (block instanceof ChargingPadBlock) {
            if (!(server.getBlockEntity(pos) instanceof ChargingPadBlockEntity pad) || !pad.interact(player)) {
                return InteractionResult.FAIL;
            }
            if (!pad.canRemove(player)) return denied(player);
            Direction next = state.getValue(ChargingPadBlock.FACING).getClockWise();
            server.setBlock(pos, state.setValue(ChargingPadBlock.FACING, next), Block.UPDATE_ALL);
            server.invalidateCapabilities(pos);
            TransportPipeBlock.refreshAround(server, pos);
            return rotated(server, pos);
        }
        if (block instanceof MatterVoidBlock) {
            if (!(server.getBlockEntity(pos) instanceof MatterVoidBlockEntity mv) || !mv.interact(player)) {
                return InteractionResult.FAIL;
            }
            if (!mv.canRemove(player)) return denied(player);
            Direction next = state.getValue(MatterVoidBlock.FACING).getClockWise();
            server.setBlock(pos, state.setValue(MatterVoidBlock.FACING, next), Block.UPDATE_ALL);
            server.invalidateCapabilities(pos);
            TransportPipeBlock.refreshAround(server, pos);
            return rotated(server, pos);
        }
        if (block instanceof MatterCableRelayBlock) {
            if (!(server.getBlockEntity(pos) instanceof MatterCableRelayBlockEntity valve) || !valve.interact(player)) {
                return InteractionResult.FAIL;
            }
            if (!valve.canRemove(player)) return denied(player);
            Direction cur = state.getValue(MatterCableRelayBlock.FACING);
            Direction next = nextFlowDirection(cur, valve.isOneWay());
            server.setBlock(pos, state.setValue(MatterCableRelayBlock.FACING, next), Block.UPDATE_ALL);
            valve.afterRotation(server);
            return rotated(server, pos);
        }
        if (block instanceof PipeValveBlock) {
            if (!(server.getBlockEntity(pos) instanceof PipeValveBlockEntity valve) || !valve.interact(player)) {
                return InteractionResult.FAIL;
            }
            if (!valve.canRemove(player)) return denied(player);
            Direction cur = state.getValue(PipeValveBlock.FACING);
            Direction next = nextFlowDirection(cur, valve.isOneWay());
            server.setBlock(pos, state.setValue(PipeValveBlock.FACING, next), Block.UPDATE_ALL);
            valve.afterRotation(server);
            return rotated(server, pos);
        }
        if (block instanceof MachinePortBlock) {
            if (!(server.getBlockEntity(pos) instanceof MachinePortBlockEntity port)) return InteractionResult.FAIL;
            if (port.controller(null) != null) {
                player.sendOverlayMessage(Component.translatable("message.rematter.wrench_not_rotatable"));
                return InteractionResult.FAIL;
            }
            if (IndustrialStructure.controllersUsing(server, pos).stream().anyMatch(m -> !m.canRemove(player))) return denied(player);
            Direction next = nextFlowDirection(state.getValue(MachinePortBlock.FACING), true);
            server.setBlock(pos, state.setValue(MachinePortBlock.FACING, next), Block.UPDATE_ALL);
            ChunkRevisions.touchLoaded(server, pos);
            MatterCableBlock.refreshLoadedAround(server, pos);
            return rotated(server, pos);
        }
        if (block instanceof CellTransferStationBlock) {
            if (!(server.getBlockEntity(pos) instanceof CellTransferStationBlockEntity station) || !station.interact(player)) {
                return InteractionResult.FAIL;
            }
            if (!station.canRemove(player)) return denied(player);
            server.setBlock(pos, state.setValue(CellTransferStationBlock.FACING, state.getValue(CellTransferStationBlock.FACING).getClockWise()), Block.UPDATE_ALL);
            return rotated(server, pos);
        }
        if (block instanceof IndustrialModuleBlock) {
            if (IndustrialStructure.controllersUsing(server, pos).stream().anyMatch(m -> !m.canRemove(player))) return denied(player);
            server.setBlock(pos, state.setValue(IndustrialModuleBlock.FACING, state.getValue(IndustrialModuleBlock.FACING).getClockWise()), Block.UPDATE_ALL);
            ChunkRevisions.touchLoaded(server, pos);
            return rotated(server, pos);
        }
        if (block instanceof EntangledLinkBlock) {
            if (!(server.getBlockEntity(pos) instanceof EntangledLinkBlockEntity link) || !link.interact(player)) {
                return InteractionResult.FAIL;
            }
            if (!link.canRemove(player)) return denied(player);
            Direction next = state.getValue(EntangledLinkBlock.FACING).getClockWise();
            server.setBlock(pos, state.setValue(EntangledLinkBlock.FACING, next), Block.UPDATE_ALL);
            link.afterRotation(server);
            return rotated(server, pos);
        }
        if (block instanceof DimensionalEntangledLinkBlock) {
            if (!(server.getBlockEntity(pos) instanceof DimensionalEntangledLinkBlockEntity dlink) || !dlink.interact(player)) {
                return InteractionResult.FAIL;
            }
            if (!dlink.canRemove(player)) return denied(player);
            Direction next = state.getValue(DimensionalEntangledLinkBlock.FACING).getClockWise();
            server.setBlock(pos, state.setValue(DimensionalEntangledLinkBlock.FACING, next), Block.UPDATE_ALL);
            dlink.afterRotation(server);
            return rotated(server, pos);
        }
        if (block instanceof SpatialAnchorBlock) {
            if (!(server.getBlockEntity(pos) instanceof SpatialAnchorBlockEntity anchor) || !anchor.interact(player)) {
                return InteractionResult.FAIL;
            }
            if (!anchor.canRemove(player)) return denied(player);
            Direction next = state.getValue(SpatialAnchorBlock.FACING).getClockWise();
            server.setBlock(pos, state.setValue(SpatialAnchorBlock.FACING, next), Block.UPDATE_ALL);
            anchor.afterRotation(server);
            return rotated(server, pos);
        }
        player.sendOverlayMessage(Component.translatable("message.rematter.wrench_not_rotatable"));
        return InteractionResult.SUCCESS;
    }

    private static InteractionResult rotated(ServerLevel server, BlockPos pos) {
        ModSounds.play(server, pos, ModSounds.WRENCH_ROTATE, 1.0F, 0.96F + server.getRandom().nextFloat() * 0.08F);
        return InteractionResult.SUCCESS;
    }

    private static InteractionResult denied(Player player) {
        player.sendSystemMessage(Component.translatable("message.rematter.private_machine"));
        return InteractionResult.FAIL;
    }

    /** One-way flow uses every face. For two-way flow only the axis matters. */
    static Direction nextFlowDirection(Direction current, boolean oneWay) {
        if (oneWay) {
            Direction[] faces = Direction.values();
            return faces[(current.ordinal() + 1) % faces.length];
        }
        return switch (current.getAxis()) {
            case Z -> Direction.EAST;
            case X -> Direction.UP;
            case Y -> Direction.NORTH;
        };
    }
}
