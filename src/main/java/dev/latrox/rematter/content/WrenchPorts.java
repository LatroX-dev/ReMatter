package dev.latrox.rematter.content;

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
import net.minecraft.world.phys.BlockHitResult;

/** Port cycling, conduit toggles and controller assembly for the wrench. */
final class WrenchPorts {
    private WrenchPorts() {}

    static InteractionResult configure(Player player, Level level, BlockPos pos, BlockState state, BlockHitResult hit) {
        if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
        Block block = state.getBlock();
        if (block instanceof MachineBlock) {
            if (!(server.getBlockEntity(pos) instanceof MachineBlockEntity machine) || !machine.interact(player) || !machine.stillValid(player)) {
                return InteractionResult.FAIL;
            }
            if (IndustrialStructure.isIndustrial(machine.kind())) {
                if (!IndustrialStructure.inspect(machine).formed()) {
                    IndustrialAutoBuilder.build(server, player, machine);
                    return InteractionResult.SUCCESS;
                }
                player.sendOverlayMessage(Component.translatable("message.rematter.wrench_no_ports"));
                return InteractionResult.FAIL;
            }
            if (!MachinePortMode.configurable(machine.kind())) {
                player.sendOverlayMessage(Component.translatable("message.rematter.wrench_no_ports"));
                return InteractionResult.FAIL;
            }
            Direction front = state.getValue(MachineBlock.FACING);
            var side = MachinePortMode.Side.local(front, hit.getDirection());
            var closed = PortSides.closed(machine.kind(), side);
            if (closed != null) {
                player.sendOverlayMessage(Component.translatable("port.rematter.closed." + closed.name().toLowerCase(java.util.Locale.ROOT)));
                return InteractionResult.SUCCESS;
            }
            return cycleMachine(player, server, pos, machine, side, hit.getDirection());
        }
        if (block instanceof EnergyCubeBlock) {
            if (!(server.getBlockEntity(pos) instanceof EnergyCubeBlockEntity cube) || !cube.interact(player)) {
                return InteractionResult.FAIL;
            }
            var side = MachinePortMode.Side.local(state.getValue(EnergyCubeBlock.FACING), hit.getDirection());
            if (!cube.cycleSide(player, side)) return InteractionResult.FAIL;
            player.sendSystemMessage(Component.translatable("port.rematter.side_mode", side.label(), cube.sideMode(side).label()));
            return configured(server, pos);
        }
        if (block instanceof MachinePortBlock) {
            if (!(server.getBlockEntity(pos) instanceof MachinePortBlockEntity port)) return InteractionResult.FAIL;
            var controller = port.controller(hit.getDirection());
            if (controller == null) controller = port.controller(null);
            if (controller == null) {
                player.sendOverlayMessage(Component.translatable("message.rematter.wrench_no_ports"));
                return InteractionResult.FAIL;
            }
            Direction outward = port.outward();
            if (!controller.interact(player) || outward == null || !port.cycleMode(player, outward)) return InteractionResult.FAIL;
            player.sendSystemMessage(Component.translatable("port.rematter.mode_message", port.mode().label()));
            return configured(server, pos);
        }
        if (block instanceof EntangledLinkBlock) {
            if (!(server.getBlockEntity(pos) instanceof EntangledLinkBlockEntity link) || !link.interact(player)) {
                return InteractionResult.FAIL;
            }
            var side = MachinePortMode.Side.local(state.getValue(EntangledLinkBlock.FACING), hit.getDirection());
            if (!EntangledLinkBlockEntity.isConfigurableSide(side)) {
                player.sendOverlayMessage(Component.translatable(side == MachinePortMode.Side.FRONT ? "port.rematter.closed.front" : "port.rematter.closed.emitter_top"));
                return InteractionResult.SUCCESS;
            }
            if (!link.cyclePort(player, side, true)) return InteractionResult.FAIL;
            player.sendSystemMessage(Component.translatable("port.rematter.side_mode", side.label(), link.portMode(side).label()));
            return configured(server, pos);
        }
        if (block instanceof DimensionalEntangledLinkBlock) {
            if (!(server.getBlockEntity(pos) instanceof DimensionalEntangledLinkBlockEntity dlink) || !dlink.interact(player)) {
                return InteractionResult.FAIL;
            }
            var side = MachinePortMode.Side.local(state.getValue(DimensionalEntangledLinkBlock.FACING), hit.getDirection());
            if (!DimensionalEntangledLinkBlockEntity.isConfigurableSide(side)) {
                player.sendOverlayMessage(Component.translatable(side == MachinePortMode.Side.FRONT ? "port.rematter.closed.front" : "port.rematter.closed.emitter_top"));
                return InteractionResult.SUCCESS;
            }
            if (!dlink.cyclePort(player, side, true)) return InteractionResult.FAIL;
            player.sendSystemMessage(Component.translatable("port.rematter.side_mode", side.label(), dlink.portMode(side).label()));
            return configured(server, pos);
        }
        if (block instanceof SpatialAnchorBlock) {
            if (!(server.getBlockEntity(pos) instanceof SpatialAnchorBlockEntity anchor) || !anchor.interact(player)) {
                return InteractionResult.FAIL;
            }
            var side = MachinePortMode.Side.local(state.getValue(SpatialAnchorBlock.FACING), hit.getDirection());
            if (!SpatialAnchorBlockEntity.isConfigurableSide(side)) {
                player.sendOverlayMessage(Component.translatable(side == MachinePortMode.Side.FRONT ? "port.rematter.closed.front" : "port.rematter.closed.emitter_top"));
                return InteractionResult.SUCCESS;
            }
            if (!anchor.cyclePort(player, side, true)) return InteractionResult.FAIL;
            player.sendSystemMessage(Component.translatable("port.rematter.side_mode", side.label(), anchor.portMode(side).label()));
            return configured(server, pos);
        }
        if (block instanceof ChemicalTankBlock) {
            if (!(server.getBlockEntity(pos) instanceof ChemicalTankBlockEntity tank) || !tank.interact(player)) {
                return InteractionResult.FAIL;
            }
            var side = MachinePortMode.Side.local(state.getValue(ChemicalTankBlock.FACING), hit.getDirection());
            if (side == MachinePortMode.Side.FRONT) {
                player.sendOverlayMessage(Component.translatable("port.rematter.closed.front"));
                return InteractionResult.SUCCESS;
            }
            if (!tank.cyclePortMode(player, hit.getDirection(), true)) return InteractionResult.FAIL;
            player.sendSystemMessage(Component.translatable("port.rematter.side_mode", side.label(), tank.portMode(side).label()));
            return configured(server, pos);
        }
        if (block instanceof StorageBinBlock) {
            if (!(server.getBlockEntity(pos) instanceof StorageBinBlockEntity bin) || !bin.interact(player)) {
                return InteractionResult.FAIL;
            }
            var side = MachinePortMode.Side.local(state.getValue(StorageBinBlock.FACING), hit.getDirection());
            if (side == MachinePortMode.Side.FRONT) {
                player.sendOverlayMessage(Component.translatable("port.rematter.closed.front"));
                return InteractionResult.SUCCESS;
            }
            if (!bin.stepSideMode(side, true)) return InteractionResult.FAIL;
            player.sendSystemMessage(Component.translatable("port.rematter.side_mode", side.label(), bin.sideMode(side).label()));
            return configured(server, pos);
        }
        if (block instanceof FluidPumpBlock) {
            if (!(server.getBlockEntity(pos) instanceof FluidPumpBlockEntity pump) || !pump.interact(player)) {
                return InteractionResult.FAIL;
            }
            var side = MachinePortMode.Side.local(state.getValue(FluidPumpBlock.FACING), hit.getDirection());
            if (side == MachinePortMode.Side.FRONT || side == MachinePortMode.Side.TOP || side == MachinePortMode.Side.BOTTOM) {
                String closedKey = side == MachinePortMode.Side.FRONT ? "port.rematter.closed.front"
                        : side == MachinePortMode.Side.TOP ? "port.rematter.closed.open_top"
                        : "port.rematter.closed.environmental";
                player.sendOverlayMessage(Component.translatable(closedKey));
                return InteractionResult.SUCCESS;
            }
            if (!pump.stepPortMode(side, true)) return InteractionResult.FAIL;
            player.sendSystemMessage(Component.translatable("port.rematter.side_mode", side.label(), pump.portMode(side).label()));
            return configured(server, pos);
        }
        if (block instanceof ChargingPadBlock) {
            if (!(server.getBlockEntity(pos) instanceof ChargingPadBlockEntity pad) || !pad.interact(player)) {
                return InteractionResult.FAIL;
            }
            var side = MachinePortMode.Side.local(state.getValue(ChargingPadBlock.FACING), hit.getDirection());
            if (side != MachinePortMode.Side.BOTTOM) {
                String closedKey = side == MachinePortMode.Side.TOP ? "port.rematter.closed.environmental"
                        : side == MachinePortMode.Side.FRONT ? "port.rematter.closed.front" : "port.rematter.closed.structure";
                player.sendOverlayMessage(Component.translatable(closedKey));
                return InteractionResult.SUCCESS;
            }
            if (!pad.stepPortMode(side, true)) return InteractionResult.FAIL;
            player.sendSystemMessage(Component.translatable("port.rematter.side_mode", side.label(), pad.portMode(side).label()));
            return configured(server, pos);
        }
        if (block instanceof MatterVoidBlock) {
            if (!(server.getBlockEntity(pos) instanceof MatterVoidBlockEntity mv) || !mv.interact(player)) {
                return InteractionResult.FAIL;
            }
            var side = MachinePortMode.Side.local(state.getValue(MatterVoidBlock.FACING), hit.getDirection());
            if (side == MachinePortMode.Side.FRONT) {
                player.sendOverlayMessage(Component.translatable("port.rematter.closed.front"));
                return InteractionResult.SUCCESS;
            }
            if (!mv.stepPortMode(side, true)) return InteractionResult.FAIL;
            player.sendSystemMessage(Component.translatable("port.rematter.side_mode", side.label(), mv.portMode(side).label()));
            return configured(server, pos);
        }
        if (block instanceof TransportPipeBlock) {
            return TransportPipeBlock.toggleSideInteraction(player, server, pos, hit);
        }
        if (block instanceof MatterCableBlock) {
            return MatterCableBlock.toggleSideInteraction(player, server, pos, hit);
        }
        player.sendOverlayMessage(Component.translatable("message.rematter.wrench_no_ports"));
        return InteractionResult.SUCCESS;
    }

    static InteractionResult cycleMachine(Player player, ServerLevel server, BlockPos pos,
                                          MachineBlockEntity machine, MachinePortMode.Side side, Direction face) {
        if (!machine.cyclePort(player, face)) return InteractionResult.FAIL;
        player.sendSystemMessage(Component.translatable("port.rematter.side_mode", side.label(), machine.portMode(side).label()));
        return configured(server, pos);
    }

    private static InteractionResult configured(ServerLevel server, BlockPos pos) {
        ModSounds.play(server, pos, ModSounds.WRENCH_CONFIGURE, 1.0F, 0.96F + server.getRandom().nextFloat() * 0.08F);
        return InteractionResult.SUCCESS;
    }
}
