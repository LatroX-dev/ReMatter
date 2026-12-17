package dev.latrox.rematter.content;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.celltransfer.CellTransferStationBlock;
import dev.latrox.rematter.celltransfer.CellTransferStationBlockEntity;
import dev.latrox.rematter.energy.EnergyCubeBlock;
import dev.latrox.rematter.energy.EnergyCubeBlockEntity;
import dev.latrox.rematter.energy.EnergyMatrixCellBlock;
import dev.latrox.rematter.energy.EnergyMatrixProviderBlock;
import dev.latrox.rematter.primal.DimensionalEntangledLinkBlock;
import dev.latrox.rematter.primal.DimensionalEntangledLinkBlockEntity;
import dev.latrox.rematter.primal.EntangledLinkBlock;
import dev.latrox.rematter.primal.EntangledLinkBlockEntity;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.block.BreakBlockEvent;
import org.jspecify.annotations.Nullable;

/** Handles Matter Wrench mode dispatch (Ports / Rotate / Dismantle) and generic #c:tools/wrench & #c:wrenches compatibility. */
@EventBusSubscriber(modid = ReMatter.MOD_ID)
public final class WrenchInteractions {
    private static final TagKey<Item> LEGACY_WRENCHES = ItemTags.create(Identifier.fromNamespaceAndPath("c", "wrenches"));

    private WrenchInteractions() {}

    @SubscribeEvent
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        ItemStack stack = event.getItemStack();
        Player player = event.getEntity();
        // Allow bare-mainhand Sneak+Right-Click on ReMatter conduits & configurable port sides even when a
        // non-block item (Shield, Food, Totem, Tool) is held in the offhand (Vanilla otherwise suppresses useWithoutItem).
        // Also allow Sneak+Right-Click with a Pressurized Canister on Tanks/Machines/Ports even with an occupied offhand.
        // Never override an explicit TriState.FALSE veto from protection/claim listeners!
        if (event.getUseBlock() == net.minecraft.util.TriState.DEFAULT
                && player != null && !player.isSpectator() && player.isShiftKeyDown()) {
            BlockState targetState = event.getLevel().getBlockState(event.getPos());
            if (event.getUseItem() != net.minecraft.util.TriState.FALSE
                    && stack.getItem() instanceof PressurizedCanisterItem && stack.getCount() == 1
                    && canisterSneakTarget(targetState)) {
                event.setUseBlock(net.minecraft.util.TriState.TRUE);
                return;
            }
            if (event.getHand() == net.minecraft.world.InteractionHand.MAIN_HAND
                    && stack.isEmpty()
                    && !player.getOffhandItem().isEmpty()
                    && !(player.getOffhandItem().getItem() instanceof net.minecraft.world.item.BlockItem)
                    && sneakConfigurable(targetState, event.getFace())) {
                event.setUseBlock(net.minecraft.util.TriState.TRUE);
                return;
            }
        }
        if (event.getUseBlock() == net.minecraft.util.TriState.FALSE
                || event.getUseItem() == net.minecraft.util.TriState.FALSE) return;
        if (!(stack.getItem() instanceof MatterWrenchItem)
                && !stack.is(Tags.Items.TOOLS_WRENCH)
                && !stack.is(LEGACY_WRENCHES)) return;
        InteractionResult result = interact(player, event.getLevel(), event.getPos(), stack, event.getHitVec());
        if (result.consumesAction()) {
            event.setCancellationResult(result);
            event.setCanceled(true);
        }
    }

    static boolean canisterSneakTarget(BlockState state) {
        Block block = state.getBlock();
        return block instanceof ChemicalTankBlock
                || block instanceof MachineBlock
                || (block instanceof MachinePortBlock && state.getValue(MachinePortBlock.FORMED));
    }

    static boolean sneakConfigurable(BlockState state, @Nullable Direction clickedFace) {
        Block block = state.getBlock();
        if (block instanceof TransportPipeBlock || block instanceof MatterCableBlock || block instanceof EnergyCubeBlock) {
            return true;
        }
        if (clickedFace == null) return false;
        if (block instanceof ChemicalTankBlock) {
            return ChemicalTankBlock.connectsSide(state, clickedFace);
        }
        if (block instanceof StorageBinBlock) {
            return MachinePortMode.Side.local(state.getValue(StorageBinBlock.FACING), clickedFace) != MachinePortMode.Side.FRONT;
        }
        if (block instanceof FluidPumpBlock) {
            var side = MachinePortMode.Side.local(state.getValue(FluidPumpBlock.FACING), clickedFace);
            return side != MachinePortMode.Side.FRONT && side != MachinePortMode.Side.TOP && side != MachinePortMode.Side.BOTTOM;
        }
        if (block instanceof ChargingPadBlock) {
            return clickedFace == Direction.DOWN;
        }
        if (block instanceof MatterVoidBlock) {
            return MachinePortMode.Side.local(state.getValue(MatterVoidBlock.FACING), clickedFace) != MachinePortMode.Side.FRONT;
        }
        if (block instanceof MachineBlock mb) {
            if (!MachinePortMode.configurable(mb.kind())) return false;
            var side = MachinePortMode.Side.local(state.getValue(MachineBlock.FACING), clickedFace);
            return PortSides.closed(mb.kind(), side) == null;
        }
        if (block instanceof MachinePortBlock) {
            return state.getValue(MachinePortBlock.FORMED);
        }
        if (block instanceof SpatialAnchorBlock) {
            return SpatialAnchorBlock.connectsSide(state, clickedFace);
        }
        if (block instanceof EntangledLinkBlock) {
            return EntangledLinkBlock.connectsSide(state, clickedFace);
        }
        if (block instanceof DimensionalEntangledLinkBlock) {
            return DimensionalEntangledLinkBlock.connectsSide(state, clickedFace);
        }
        return false;
    }

    public static boolean wrenchable(BlockState state) {
        Block block = state.getBlock();
        return block instanceof MachineBlock
                || block instanceof PassiveGeneratorPartBlock
                || block instanceof EnergyCubeBlock
                || block instanceof CellTransferStationBlock
                || block instanceof WirelessAccessPointBlock
                || block instanceof MatterLevelEmitterBlock
                || block instanceof MatterMonitorBlock
                || block instanceof ChemicalTankBlock
                || block instanceof StorageBinBlock
                || block instanceof FluidPumpBlock
                || block instanceof QuantumDeviceBlock
                || block instanceof ChargingPadBlock
                || block instanceof MatterVoidBlock
                || block instanceof MatterCableRelayBlock
                || block instanceof TransportPipeBlock
                || block instanceof PipeValveBlock
                || block instanceof SpatialAnchorBlock
                || block instanceof MatterCableBlock
                || block instanceof MachinePortBlock
                || block instanceof IndustrialModuleBlock
                || block instanceof EnergyMatrixCellBlock
                || block instanceof EnergyMatrixProviderBlock
                || block instanceof EntangledLinkBlock
                || block instanceof DimensionalEntangledLinkBlock
                || ModContent.isAnyReactorCasing(state)
                || ModContent.isAnyReactorGlass(state);
    }

    public static InteractionResult interact(@Nullable Player player, Level level, BlockPos pos, ItemStack stack, BlockHitResult hit) {
        BlockState state = level.getBlockState(pos);
        // Let non-ReMatter blocks handle #c:tools/wrench / #c:wrenches (including Shift+Right-Click dismantle on Mekanism,
        // AE2, Refined Storage, Powah, Ender IO, Oritech, Pipez, LaserIO, etc.). Shift+Right-Click in air still cycles mode.
        if (!wrenchable(state)) return InteractionResult.PASS;
        if (stack.getItem() instanceof MatterWrenchItem && player != null && !player.isSpectator() && player.isShiftKeyDown()) {
            if (!level.isClientSide()) MatterWrenchItem.cycleMode(stack, player, level);
            return InteractionResult.SUCCESS;
        }
        if (player == null || player.isSpectator() || !player.mayUseItemAt(pos, hit.getDirection(), stack)) {
            return InteractionResult.FAIL;
        }
        if (stack.getItem() instanceof MatterWrenchItem) {
            WrenchMode mode = MatterWrenchItem.mode(stack);
            if (state.getBlock() instanceof PassiveGeneratorPartBlock) {
                if (mode == WrenchMode.PORTS) {
                    if (!level.isClientSide()) player.sendOverlayMessage(Component.translatable("port.rematter.closed.structure"));
                    return InteractionResult.SUCCESS;
                }
                BlockPos basePos = PassiveGeneratorPartBlock.validBasePos(pos, state);
                var baseKind = PassiveGeneratorPartBlock.partOf(state);
                BlockState baseState = basePos == null ? null : level.getBlockState(basePos);
                if (basePos == null || baseKind == null || !(baseState.getBlock() instanceof MachineBlock mb) || mb.kind() != baseKind.baseKind()) {
                    return InteractionResult.FAIL;
                }
                pos = basePos;
                state = baseState;
            }
            return switch (mode) {
                case PORTS -> configurePortsOnly(player, level, pos, state, hit);
                case ROTATE -> rotateOnly(player, level, pos, state);
                case DISMANTLE -> level instanceof ServerLevel server ? dismantle(player, server, pos, state, stack) : InteractionResult.SUCCESS;
            };
        }
        if (state.getBlock() instanceof PassiveGeneratorPartBlock) {
            BlockPos basePos = PassiveGeneratorPartBlock.validBasePos(pos, state);
            var baseKind = PassiveGeneratorPartBlock.partOf(state);
            BlockState baseState = basePos == null ? null : level.getBlockState(basePos);
            if (basePos == null || baseKind == null || !(baseState.getBlock() instanceof MachineBlock mb) || mb.kind() != baseKind.baseKind()) {
                return InteractionResult.FAIL;
            }
            pos = basePos;
            state = baseState;
        }
        if (player.isShiftKeyDown()) {
            return level instanceof ServerLevel server ? dismantle(player, server, pos, state, stack) : InteractionResult.SUCCESS;
        }
        return configureOrRotate(player, level, pos, state, hit);
    }

    private static InteractionResult configurePortsOnly(Player player, Level level, BlockPos pos, BlockState state, BlockHitResult hit) {
        Block block = state.getBlock();
        if (block instanceof MachineBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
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
            if (!machine.cyclePort(player, hit.getDirection())) return InteractionResult.FAIL;
            player.sendSystemMessage(Component.translatable("port.rematter.side_mode", side.label(), machine.portMode(side).label()));
            ModSounds.play(server, pos, ModSounds.WRENCH_CONFIGURE, 1.0F, 0.96F + server.getRandom().nextFloat() * 0.08F);
            return InteractionResult.SUCCESS;
        }
        if (block instanceof EnergyCubeBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
            if (!(server.getBlockEntity(pos) instanceof EnergyCubeBlockEntity cube) || !cube.interact(player)) {
                return InteractionResult.FAIL;
            }
            var side = MachinePortMode.Side.local(state.getValue(EnergyCubeBlock.FACING), hit.getDirection());
            if (!cube.cycleSide(player, side)) return InteractionResult.FAIL;
            player.sendSystemMessage(Component.translatable("port.rematter.side_mode", side.label(), cube.sideMode(side).label()));
            ModSounds.play(server, pos, ModSounds.WRENCH_CONFIGURE, 1.0F, 0.96F + server.getRandom().nextFloat() * 0.08F);
            return InteractionResult.SUCCESS;
        }
        if (block instanceof MachinePortBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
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
            ModSounds.play(server, pos, ModSounds.WRENCH_CONFIGURE, 1.0F, 0.96F + server.getRandom().nextFloat() * 0.08F);
            return InteractionResult.SUCCESS;
        }
        if (block instanceof EntangledLinkBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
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
            ModSounds.play(server, pos, ModSounds.WRENCH_CONFIGURE, 1.0F, 0.96F + server.getRandom().nextFloat() * 0.08F);
            return InteractionResult.SUCCESS;
        }
        if (block instanceof DimensionalEntangledLinkBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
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
            ModSounds.play(server, pos, ModSounds.WRENCH_CONFIGURE, 1.0F, 0.96F + server.getRandom().nextFloat() * 0.08F);
            return InteractionResult.SUCCESS;
        }
        if (block instanceof SpatialAnchorBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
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
            ModSounds.play(server, pos, ModSounds.WRENCH_CONFIGURE, 1.0F, 0.96F + server.getRandom().nextFloat() * 0.08F);
            return InteractionResult.SUCCESS;
        }
        if (block instanceof ChemicalTankBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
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
            ModSounds.play(server, pos, ModSounds.WRENCH_CONFIGURE, 1.0F, 0.96F + server.getRandom().nextFloat() * 0.08F);
            return InteractionResult.SUCCESS;
        }
        if (block instanceof StorageBinBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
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
            ModSounds.play(server, pos, ModSounds.WRENCH_CONFIGURE, 1.0F, 0.96F + server.getRandom().nextFloat() * 0.08F);
            return InteractionResult.SUCCESS;
        }
        if (block instanceof FluidPumpBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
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
            ModSounds.play(server, pos, ModSounds.WRENCH_CONFIGURE, 1.0F, 0.96F + server.getRandom().nextFloat() * 0.08F);
            return InteractionResult.SUCCESS;
        }
        if (block instanceof ChargingPadBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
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
            ModSounds.play(server, pos, ModSounds.WRENCH_CONFIGURE, 1.0F, 0.96F + server.getRandom().nextFloat() * 0.08F);
            return InteractionResult.SUCCESS;
        }
        if (block instanceof MatterVoidBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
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
            ModSounds.play(server, pos, ModSounds.WRENCH_CONFIGURE, 1.0F, 0.96F + server.getRandom().nextFloat() * 0.08F);
            return InteractionResult.SUCCESS;
        }
        if (block instanceof TransportPipeBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
            return TransportPipeBlock.toggleSideInteraction(player, server, pos, hit);
        }
        if (block instanceof MatterCableBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
            return MatterCableBlock.toggleSideInteraction(player, server, pos, hit);
        }
        if (!level.isClientSide()) player.sendOverlayMessage(Component.translatable("message.rematter.wrench_no_ports"));
        return InteractionResult.SUCCESS;
    }

    private static InteractionResult rotateOnly(Player player, Level level, BlockPos pos, BlockState state) {
        Block block = state.getBlock();
        if (block instanceof MachineBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
            if (!(server.getBlockEntity(pos) instanceof MachineBlockEntity machine) || !machine.interact(player) || !machine.stillValid(player)) {
                return InteractionResult.FAIL;
            }
            if (!machine.canRemove(player)) {
                player.sendSystemMessage(Component.translatable("message.rematter.private_machine"));
                return InteractionResult.FAIL;
            }
            Direction next = state.getValue(MachineBlock.FACING).getClockWise();
            server.setBlock(pos, state.setValue(MachineBlock.FACING, next), Block.UPDATE_ALL);
            machine.afterRotation(server);
            ModSounds.play(server, pos, ModSounds.WRENCH_ROTATE, 1.0F, 0.96F + server.getRandom().nextFloat() * 0.08F);
            return InteractionResult.SUCCESS;
        }
        if (block instanceof EnergyCubeBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
            if (!(server.getBlockEntity(pos) instanceof EnergyCubeBlockEntity cube) || !cube.interact(player)) {
                return InteractionResult.FAIL;
            }
            if (!cube.canRemove(player)) {
                player.sendSystemMessage(Component.translatable("message.rematter.private_machine"));
                return InteractionResult.FAIL;
            }
            Direction next = state.getValue(EnergyCubeBlock.FACING).getClockWise();
            server.setBlock(pos, state.setValue(EnergyCubeBlock.FACING, next), Block.UPDATE_ALL);
            cube.afterRotation(server);
            ModSounds.play(server, pos, ModSounds.WRENCH_ROTATE, 1.0F, 0.96F + server.getRandom().nextFloat() * 0.08F);
            return InteractionResult.SUCCESS;
        }
        if (block instanceof WirelessAccessPointBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
            if (!(server.getBlockEntity(pos) instanceof WirelessAccessPointBlockEntity ap) || !ap.interact(player)) {
                return InteractionResult.FAIL;
            }
            if (!ap.canRemove(player)) {
                player.sendSystemMessage(Component.translatable("message.rematter.private_machine"));
                return InteractionResult.FAIL;
            }
            Direction next = state.getValue(WirelessAccessPointBlock.FACING).getClockWise();
            server.setBlock(pos, state.setValue(WirelessAccessPointBlock.FACING, next), Block.UPDATE_ALL);
            ap.afterRotation(server);
            ModSounds.play(server, pos, ModSounds.WRENCH_ROTATE, 1.0F, 0.96F + server.getRandom().nextFloat() * 0.08F);
            return InteractionResult.SUCCESS;
        }
        if (block instanceof MatterLevelEmitterBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
            if (!(server.getBlockEntity(pos) instanceof MatterLevelEmitterBlockEntity emitter) || !emitter.interact(player)) {
                return InteractionResult.FAIL;
            }
            if (!emitter.canRemove(player)) {
                player.sendSystemMessage(Component.translatable("message.rematter.private_machine"));
                return InteractionResult.FAIL;
            }
            Direction previous = state.getValue(MatterLevelEmitterBlock.FACING);
            Direction next = previous.getClockWise();
            server.setBlock(pos, state.setValue(MatterLevelEmitterBlock.FACING, next), Block.UPDATE_ALL);
            emitter.afterRotation(server, previous);
            ModSounds.play(server, pos, ModSounds.WRENCH_ROTATE, 1.0F, 0.96F + server.getRandom().nextFloat() * 0.08F);
            return InteractionResult.SUCCESS;
        }
        if (block instanceof MatterMonitorBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
            if (!(server.getBlockEntity(pos) instanceof MatterMonitorBlockEntity monitor) || monitor.locked() || !monitor.interact(player)) {
                return InteractionResult.FAIL;
            }
            if (!monitor.canRemove(player)) {
                player.sendSystemMessage(Component.translatable("message.rematter.private_machine"));
                return InteractionResult.FAIL;
            }
            Direction previous = state.getValue(MatterMonitorBlock.FACING);
            Direction next = previous.getClockWise();
            server.setBlock(pos, state.setValue(MatterMonitorBlock.FACING, next), Block.UPDATE_ALL);
            monitor.afterRotation(server, previous);
            ModSounds.play(server, pos, ModSounds.WRENCH_ROTATE, 1.0F, 0.96F + server.getRandom().nextFloat() * 0.08F);
            return InteractionResult.SUCCESS;
        }
        if (block instanceof ChemicalTankBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
            if (!(server.getBlockEntity(pos) instanceof ChemicalTankBlockEntity tank) || !tank.interact(player)) {
                return InteractionResult.FAIL;
            }
            if (player.isSpectator() || tank.locked()) return InteractionResult.FAIL;
            Direction next = state.getValue(ChemicalTankBlock.FACING).getClockWise();
            server.setBlock(pos, state.setValue(ChemicalTankBlock.FACING, next), Block.UPDATE_ALL);
            tank.afterRotation(server);
            ModSounds.play(server, pos, ModSounds.WRENCH_ROTATE, 1.0F, 0.96F + server.getRandom().nextFloat() * 0.08F);
            return InteractionResult.SUCCESS;
        }
        if (block instanceof StorageBinBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
            if (!(server.getBlockEntity(pos) instanceof StorageBinBlockEntity bin) || bin.locked() || !bin.interact(player)) {
                return InteractionResult.FAIL;
            }
            if (!bin.canRemove(player)) {
                player.sendSystemMessage(Component.translatable("message.rematter.private_machine"));
                return InteractionResult.FAIL;
            }
            Direction next = state.getValue(StorageBinBlock.FACING).getClockWise();
            server.setBlock(pos, state.setValue(StorageBinBlock.FACING, next), Block.UPDATE_ALL);
            bin.afterRotation(server);
            ModSounds.play(server, pos, ModSounds.WRENCH_ROTATE, 1.0F, 0.96F + server.getRandom().nextFloat() * 0.08F);
            return InteractionResult.SUCCESS;
        }
        if (block instanceof FluidPumpBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
            if (!(server.getBlockEntity(pos) instanceof FluidPumpBlockEntity pump) || !pump.interact(player)) {
                return InteractionResult.FAIL;
            }
            if (!pump.canRemove(player)) {
                player.sendSystemMessage(Component.translatable("message.rematter.private_machine"));
                return InteractionResult.FAIL;
            }
            Direction next = state.getValue(FluidPumpBlock.FACING).getClockWise();
            server.setBlock(pos, state.setValue(FluidPumpBlock.FACING, next), Block.UPDATE_ALL);
            server.invalidateCapabilities(pos);
            TransportPipeBlock.refreshAround(server, pos);
            ModSounds.play(server, pos, ModSounds.WRENCH_ROTATE, 1.0F, 0.96F + server.getRandom().nextFloat() * 0.08F);
            return InteractionResult.SUCCESS;
        }
        if (block instanceof QuantumControllerBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
            if (!(server.getBlockEntity(pos) instanceof QuantumControllerBlockEntity hub) || !server.mayInteract(player, pos)
                    || !hub.interact(player) || !hub.canManageSecurity(player)) return InteractionResult.FAIL;
            Direction next = state.getValue(QuantumControllerBlock.FACING).getClockWise();
            server.setBlock(pos, state.setValue(QuantumControllerBlock.FACING, next), Block.UPDATE_ALL);
            hub.refresh();
            ModSounds.play(server, pos, ModSounds.WRENCH_ROTATE);
            return InteractionResult.SUCCESS;
        }
        if (block instanceof ChargingPadBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
            if (!(server.getBlockEntity(pos) instanceof ChargingPadBlockEntity pad) || !pad.interact(player)) {
                return InteractionResult.FAIL;
            }
            if (!pad.canRemove(player)) {
                player.sendSystemMessage(Component.translatable("message.rematter.private_machine"));
                return InteractionResult.FAIL;
            }
            Direction next = state.getValue(ChargingPadBlock.FACING).getClockWise();
            server.setBlock(pos, state.setValue(ChargingPadBlock.FACING, next), Block.UPDATE_ALL);
            server.invalidateCapabilities(pos);
            TransportPipeBlock.refreshAround(server, pos);
            ModSounds.play(server, pos, ModSounds.WRENCH_ROTATE, 1.0F, 0.96F + server.getRandom().nextFloat() * 0.08F);
            return InteractionResult.SUCCESS;
        }
        if (block instanceof MatterVoidBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
            if (!(server.getBlockEntity(pos) instanceof MatterVoidBlockEntity mv) || !mv.interact(player)) {
                return InteractionResult.FAIL;
            }
            if (!mv.canRemove(player)) {
                player.sendSystemMessage(Component.translatable("message.rematter.private_machine"));
                return InteractionResult.FAIL;
            }
            Direction next = state.getValue(MatterVoidBlock.FACING).getClockWise();
            server.setBlock(pos, state.setValue(MatterVoidBlock.FACING, next), Block.UPDATE_ALL);
            server.invalidateCapabilities(pos);
            TransportPipeBlock.refreshAround(server, pos);
            ModSounds.play(server, pos, ModSounds.WRENCH_ROTATE, 1.0F, 0.96F + server.getRandom().nextFloat() * 0.08F);
            return InteractionResult.SUCCESS;
        }
        if (block instanceof MatterCableRelayBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
            if (!(server.getBlockEntity(pos) instanceof MatterCableRelayBlockEntity valve) || !valve.interact(player)) {
                return InteractionResult.FAIL;
            }
            if (!valve.canRemove(player)) {
                player.sendSystemMessage(Component.translatable("message.rematter.private_machine"));
                return InteractionResult.FAIL;
            }
            Direction cur = state.getValue(MatterCableRelayBlock.FACING);
            Direction next;
            if (valve.isOneWay()) {
                next = Direction.values()[(cur.ordinal() + 1) % Direction.values().length];
            } else {
                next = switch (cur.getAxis()) {
                    case Z -> Direction.EAST;
                    case X -> Direction.UP;
                    case Y -> Direction.NORTH;
                };
            }
            server.setBlock(pos, state.setValue(MatterCableRelayBlock.FACING, next), Block.UPDATE_ALL);
            valve.afterRotation(server);
            ModSounds.play(server, pos, ModSounds.WRENCH_ROTATE, 1.0F, 0.96F + server.getRandom().nextFloat() * 0.08F);
            return InteractionResult.SUCCESS;
        }
        if (block instanceof PipeValveBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
            if (!(server.getBlockEntity(pos) instanceof PipeValveBlockEntity valve) || !valve.interact(player)) {
                return InteractionResult.FAIL;
            }
            if (!valve.canRemove(player)) {
                player.sendSystemMessage(Component.translatable("message.rematter.private_machine"));
                return InteractionResult.FAIL;
            }
            Direction cur = state.getValue(PipeValveBlock.FACING);
            Direction next;
            if (valve.isOneWay()) {
                next = Direction.values()[(cur.ordinal() + 1) % Direction.values().length];
            } else {
                next = switch (cur.getAxis()) {
                    case Z -> Direction.EAST;
                    case X -> Direction.UP;
                    case Y -> Direction.NORTH;
                };
            }
            server.setBlock(pos, state.setValue(PipeValveBlock.FACING, next), Block.UPDATE_ALL);
            valve.afterRotation(server);
            ModSounds.play(server, pos, ModSounds.WRENCH_ROTATE, 1.0F, 0.96F + server.getRandom().nextFloat() * 0.08F);
            return InteractionResult.SUCCESS;
        }
        if (block instanceof MachinePortBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
            if (!(server.getBlockEntity(pos) instanceof MachinePortBlockEntity port)) return InteractionResult.FAIL;
            if (port.controller(null) != null) {
                player.sendOverlayMessage(Component.translatable("message.rematter.wrench_not_rotatable"));
                return InteractionResult.FAIL;
            }
            if (IndustrialStructure.controllersUsing(server, pos).stream().anyMatch(m -> !m.canRemove(player))) {
                player.sendSystemMessage(Component.translatable("message.rematter.private_machine"));
                return InteractionResult.FAIL;
            }
            Direction next = Direction.values()[(state.getValue(MachinePortBlock.FACING).ordinal() + 1) % Direction.values().length];
            server.setBlock(pos, state.setValue(MachinePortBlock.FACING, next), Block.UPDATE_ALL);
            ChunkRevisions.touchLoaded(server, pos);
            MatterCableBlock.refreshLoadedAround(server, pos);
            ModSounds.play(server, pos, ModSounds.WRENCH_ROTATE, 1.0F, 0.96F + server.getRandom().nextFloat() * 0.08F);
            return InteractionResult.SUCCESS;
        }
        if (block instanceof CellTransferStationBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
            if (!(server.getBlockEntity(pos) instanceof CellTransferStationBlockEntity station) || !station.interact(player)) {
                return InteractionResult.FAIL;
            }
            if (!station.canRemove(player)) {
                player.sendSystemMessage(Component.translatable("message.rematter.private_machine"));
                return InteractionResult.FAIL;
            }
            server.setBlock(pos, state.setValue(CellTransferStationBlock.FACING, state.getValue(CellTransferStationBlock.FACING).getClockWise()), Block.UPDATE_ALL);
            ModSounds.play(server, pos, ModSounds.WRENCH_ROTATE, 1.0F, 0.96F + server.getRandom().nextFloat() * 0.08F);
            return InteractionResult.SUCCESS;
        }
        if (block instanceof IndustrialModuleBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
            if (IndustrialStructure.controllersUsing(server, pos).stream().anyMatch(m -> !m.canRemove(player))) {
                player.sendSystemMessage(Component.translatable("message.rematter.private_machine"));
                return InteractionResult.FAIL;
            }
            server.setBlock(pos, state.setValue(IndustrialModuleBlock.FACING, state.getValue(IndustrialModuleBlock.FACING).getClockWise()), Block.UPDATE_ALL);
            ChunkRevisions.touchLoaded(server, pos);
            ModSounds.play(server, pos, ModSounds.WRENCH_ROTATE, 1.0F, 0.96F + server.getRandom().nextFloat() * 0.08F);
            return InteractionResult.SUCCESS;
        }
        if (block instanceof EntangledLinkBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
            if (!(server.getBlockEntity(pos) instanceof EntangledLinkBlockEntity link) || !link.interact(player)) {
                return InteractionResult.FAIL;
            }
            if (!link.canRemove(player)) {
                player.sendSystemMessage(Component.translatable("message.rematter.private_machine"));
                return InteractionResult.FAIL;
            }
            Direction next = state.getValue(EntangledLinkBlock.FACING).getClockWise();
            server.setBlock(pos, state.setValue(EntangledLinkBlock.FACING, next), Block.UPDATE_ALL);
            link.afterRotation(server);
            ModSounds.play(server, pos, ModSounds.WRENCH_ROTATE, 1.0F, 0.96F + server.getRandom().nextFloat() * 0.08F);
            return InteractionResult.SUCCESS;
        }
        if (block instanceof DimensionalEntangledLinkBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
            if (!(server.getBlockEntity(pos) instanceof DimensionalEntangledLinkBlockEntity dlink) || !dlink.interact(player)) {
                return InteractionResult.FAIL;
            }
            if (!dlink.canRemove(player)) {
                player.sendSystemMessage(Component.translatable("message.rematter.private_machine"));
                return InteractionResult.FAIL;
            }
            Direction next = state.getValue(DimensionalEntangledLinkBlock.FACING).getClockWise();
            server.setBlock(pos, state.setValue(DimensionalEntangledLinkBlock.FACING, next), Block.UPDATE_ALL);
            dlink.afterRotation(server);
            ModSounds.play(server, pos, ModSounds.WRENCH_ROTATE, 1.0F, 0.96F + server.getRandom().nextFloat() * 0.08F);
            return InteractionResult.SUCCESS;
        }
        if (block instanceof SpatialAnchorBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
            if (!(server.getBlockEntity(pos) instanceof SpatialAnchorBlockEntity anchor) || !anchor.interact(player)) {
                return InteractionResult.FAIL;
            }
            if (!anchor.canRemove(player)) {
                player.sendSystemMessage(Component.translatable("message.rematter.private_machine"));
                return InteractionResult.FAIL;
            }
            Direction next = state.getValue(SpatialAnchorBlock.FACING).getClockWise();
            server.setBlock(pos, state.setValue(SpatialAnchorBlock.FACING, next), Block.UPDATE_ALL);
            anchor.afterRotation(server);
            ModSounds.play(server, pos, ModSounds.WRENCH_ROTATE, 1.0F, 0.96F + server.getRandom().nextFloat() * 0.08F);
            return InteractionResult.SUCCESS;
        }
        if (!level.isClientSide()) player.sendOverlayMessage(Component.translatable("message.rematter.wrench_not_rotatable"));
        return InteractionResult.SUCCESS;
    }

    private static InteractionResult configureOrRotate(Player player, Level level, BlockPos pos, BlockState state, BlockHitResult hit) {
        Block block = state.getBlock();
        if (block instanceof MachineBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
            if (!(server.getBlockEntity(pos) instanceof MachineBlockEntity machine) || !machine.interact(player) || !machine.stillValid(player)) {
                return InteractionResult.FAIL;
            }
            Direction front = state.getValue(MachineBlock.FACING);
            var side = MachinePortMode.Side.local(front, hit.getDirection());
            if (MachinePortMode.configurable(machine.kind()) && PortSides.available(machine.kind(), side)) {
                if (!machine.cyclePort(player, hit.getDirection())) return InteractionResult.FAIL;
                player.sendSystemMessage(Component.translatable("port.rematter.side_mode", side.label(), machine.portMode(side).label()));
                ModSounds.play(server, pos, ModSounds.WRENCH_CONFIGURE, 1.0F, 0.96F + server.getRandom().nextFloat() * 0.08F);
                return InteractionResult.SUCCESS;
            }
            return rotateOnly(player, level, pos, state);
        }
        if (block instanceof EnergyCubeBlock) {
            return configurePortsOnly(player, level, pos, state, hit);
        }
        if (block instanceof EntangledLinkBlock) {
            var side = MachinePortMode.Side.local(state.getValue(EntangledLinkBlock.FACING), hit.getDirection());
            return EntangledLinkBlockEntity.isConfigurableSide(side) ? configurePortsOnly(player, level, pos, state, hit) : rotateOnly(player, level, pos, state);
        }
        if (block instanceof DimensionalEntangledLinkBlock) {
            var side = MachinePortMode.Side.local(state.getValue(DimensionalEntangledLinkBlock.FACING), hit.getDirection());
            return DimensionalEntangledLinkBlockEntity.isConfigurableSide(side) ? configurePortsOnly(player, level, pos, state, hit) : rotateOnly(player, level, pos, state);
        }
        if (block instanceof SpatialAnchorBlock) {
            var side = MachinePortMode.Side.local(state.getValue(SpatialAnchorBlock.FACING), hit.getDirection());
            return SpatialAnchorBlockEntity.isConfigurableSide(side) ? configurePortsOnly(player, level, pos, state, hit) : rotateOnly(player, level, pos, state);
        }
        if (block instanceof MachinePortBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
            if (server.getBlockEntity(pos) instanceof MachinePortBlockEntity port
                    && (port.controller(hit.getDirection()) != null || port.controller(null) != null)) {
                return configurePortsOnly(player, level, pos, state, hit);
            }
            return rotateOnly(player, level, pos, state);
        }
        if (block instanceof ChemicalTankBlock) {
            var side = MachinePortMode.Side.local(state.getValue(ChemicalTankBlock.FACING), hit.getDirection());
            return side != MachinePortMode.Side.FRONT ? configurePortsOnly(player, level, pos, state, hit) : rotateOnly(player, level, pos, state);
        }
        if (block instanceof StorageBinBlock) {
            var side = MachinePortMode.Side.local(state.getValue(StorageBinBlock.FACING), hit.getDirection());
            return side != MachinePortMode.Side.FRONT ? configurePortsOnly(player, level, pos, state, hit) : rotateOnly(player, level, pos, state);
        }
        if (block instanceof FluidPumpBlock) {
            var side = MachinePortMode.Side.local(state.getValue(FluidPumpBlock.FACING), hit.getDirection());
            return (side != MachinePortMode.Side.FRONT && side != MachinePortMode.Side.BOTTOM)
                    ? configurePortsOnly(player, level, pos, state, hit) : rotateOnly(player, level, pos, state);
        }
        if (block instanceof QuantumControllerBlock) {
            return sneakConfigurable(state, hit.getDirection()) ? configurePortsOnly(player, level, pos, state, hit)
                    : rotateOnly(player, level, pos, state);
        }
        if (block instanceof ChargingPadBlock) {
            return hit.getDirection() == Direction.DOWN
                    ? configurePortsOnly(player, level, pos, state, hit) : rotateOnly(player, level, pos, state);
        }
        if (block instanceof MatterVoidBlock) {
            var side = MachinePortMode.Side.local(state.getValue(MatterVoidBlock.FACING), hit.getDirection());
            return side != MachinePortMode.Side.FRONT ? configurePortsOnly(player, level, pos, state, hit) : rotateOnly(player, level, pos, state);
        }
        if (block instanceof MatterCableBlock || block instanceof TransportPipeBlock) {
            return configurePortsOnly(player, level, pos, state, hit);
        }
        if (block instanceof CellTransferStationBlock || block instanceof IndustrialModuleBlock
                || block instanceof WirelessAccessPointBlock || block instanceof MatterLevelEmitterBlock
                || block instanceof MatterMonitorBlock
                || block instanceof MatterCableRelayBlock || block instanceof PipeValveBlock) {
            return rotateOnly(player, level, pos, state);
        }
        return InteractionResult.PASS;
    }

    private static InteractionResult dismantle(Player player, ServerLevel server, BlockPos pos, BlockState state, ItemStack wrench) {
        BlockEntity be = server.getBlockEntity(pos);
        if (be instanceof MachineBlockEntity machine && IndustrialStructure.isIndustrial(machine.kind())) {
            var formation = IndustrialStructure.inspect(machine);
            if (formation.formed() && formation.shape() != null) {
                return dismantleFormedStructure(player, server, pos, state, machine, formation, wrench);
            }
        }
        if (!canDismantle(player, server, pos, state, be)) return InteractionResult.FAIL;
        BreakBlockEvent breakEvent = NeoForge.EVENT_BUS.post(new BreakBlockEvent(server, pos, state, player));
        if (breakEvent.isCanceled()) return InteractionResult.FAIL;

        List<ItemStack> drops = Block.getDrops(state, server, pos, be, player, wrench);
        boolean keepDrops = !player.isCreative() || hasPortableState(be);
        // Break and loot hooks may have filled the tank or replaced the block.
        if (blockChangedOrTankProtected(server, pos, state, be, player)) return InteractionResult.FAIL;
        if (!server.removeBlock(pos, false)) return InteractionResult.FAIL;
        if (keepDrops) {
            for (ItemStack drop : drops) {
                if (!drop.isEmpty()) player.getInventory().placeItemBackInInventory(drop.copy());
            }
        }
        ModSounds.play(server, pos, ModSounds.WRENCH_DISMANTLE, 1.0F, 0.97F + server.getRandom().nextFloat() * 0.06F);
        return InteractionResult.SUCCESS;
    }

    private record DismantleEntry(BlockPos pos, BlockState state, @Nullable BlockEntity be, boolean isPort) {}

    private static InteractionResult dismantleFormedStructure(
            Player player,
            ServerLevel server,
            BlockPos controllerPos,
            BlockState controllerState,
            MachineBlockEntity controller,
            IndustrialStructure.Formation formation,
            ItemStack wrench) {
        if (!canDismantle(player, server, controllerPos, controllerState, controller)) return InteractionResult.FAIL;
        var shape = formation.shape();
        if (shape == null) return InteractionResult.FAIL;
        Direction facing = controllerState.getValue(MachineBlock.FACING);

        var interiorEntries = new ArrayList<DismantleEntry>();
        var shellEntries = new ArrayList<DismantleEntry>();
        var exactLayout = new java.util.LinkedHashMap<Long, IndustrialStructure.Material>();
        boolean anyGlass = false;
        boolean verticalGlass = false;

        for (var cell : IndustrialStructure.layout(shape)) {
            if (cell.role() == IndustrialStructure.Role.CONTROLLER) continue;
            BlockPos cellPos = IndustrialStructure.worldPosition(controllerPos, facing, cell).immutable();
            if (!LoadedChunks.contains(server, cellPos)) return InteractionResult.FAIL;
            BlockState cellState = server.getBlockState(cellPos);
            if (cellState.isAir()) continue;
            if (!wrenchable(cellState)) return InteractionResult.FAIL;
            BlockEntity cellBe = server.getBlockEntity(cellPos);
            if (!canDismantle(player, server, cellPos, cellState, cellBe)) return InteractionResult.FAIL;
            var exactMat = IndustrialStructure.materialAt(server, controller, cellPos);
            if (exactMat != IndustrialStructure.Material.AIR
                    && exactMat != IndustrialStructure.Material.CONTROLLER
                    && exactMat != IndustrialStructure.Material.OTHER
                    && exactMat != IndustrialStructure.Material.UNLOADED) {
                exactLayout.put(IndustrialBlueprint.localCoordKey(cell.x(), cell.y(), cell.depth()), exactMat);
            }
            if (ModContent.isAnyReactorGlass(cellState)) {
                anyGlass = true;
                if (cell.outward() != null && cell.outward().getAxis().isVertical()) verticalGlass = true;
            }
            var entry = new DismantleEntry(cellPos, cellState, cellBe, cellState.getBlock() instanceof MachinePortBlock);
            if (cell.role() == IndustrialStructure.Role.INTERIOR) interiorEntries.add(entry);
            else shellEntries.add(entry);
        }

        // Validate BreakBlockEvent atomically across the entire structure before removing any block.
        if (NeoForge.EVENT_BUS.post(new BreakBlockEvent(server, controllerPos, controllerState, player)).isCanceled()) {
            return InteractionResult.FAIL;
        }
        for (var entry : interiorEntries) {
            if (NeoForge.EVENT_BUS.post(new BreakBlockEvent(server, entry.pos, entry.state, player)).isCanceled()) {
                return InteractionResult.FAIL;
            }
        }
        for (var entry : shellEntries) {
            if (NeoForge.EVENT_BUS.post(new BreakBlockEvent(server, entry.pos, entry.state, player)).isCanceled()) {
                return InteractionResult.FAIL;
            }
        }

        // Re-validate live world states, world border, and per-cell mayInteract after BreakBlockEvent hooks before mutating any block or awarding drops.
        if (!LoadedChunks.contains(server, controllerPos) || !server.getWorldBorder().isWithinBounds(controllerPos)
                || !server.mayInteract(player, controllerPos)
                || !server.getBlockState(controllerPos).equals(controllerState) || server.getBlockEntity(controllerPos) != controller) {
            return InteractionResult.FAIL;
        }
        for (var entry : interiorEntries) {
            if (!LoadedChunks.contains(server, entry.pos) || !server.getWorldBorder().isWithinBounds(entry.pos)
                    || !server.mayInteract(player, entry.pos)
                    || !server.getBlockState(entry.pos).equals(entry.state)
                    || server.getBlockEntity(entry.pos) != entry.be) return InteractionResult.FAIL;
        }
        for (var entry : shellEntries) {
            if (!LoadedChunks.contains(server, entry.pos) || !server.getWorldBorder().isWithinBounds(entry.pos)
                    || !server.mayInteract(player, entry.pos)
                    || !server.getBlockState(entry.pos).equals(entry.state)
                    || server.getBlockEntity(entry.pos) != entry.be) return InteractionResult.FAIL;
        }

        // Preserve exact layout (including Matrix Cell/Provider tiers, mixed glass & ports) on the controller item.
        var detectedStyle = !anyGlass ? IndustrialBlueprint.ShellStyle.FULL_CASING
                : verticalGlass ? IndustrialBlueprint.ShellStyle.ALL_GLASS
                : IndustrialBlueprint.ShellStyle.SIDES_GLASS;
        controller.setIndustrialBlueprint(IndustrialBlueprint.fromFormation(controller.kind(), formation)
                .withShellStyle(detectedStyle)
                .withExactLayout(exactLayout));

        // Remove interior -> shell -> controller, awarding drops strictly for blocks whose removal actually succeeded.
        var allDrops = new ArrayList<ItemStack>();
        int removed = 0;
        for (var entry : interiorEntries) {
            BlockEntity liveBe = server.getBlockEntity(entry.pos);
            List<ItemStack> drops = (!player.isCreative() || hasPortableState(liveBe))
                    ? Block.getDrops(entry.state, server, entry.pos, liveBe, player, wrench)
                    : List.of();
            if (server.removeBlock(entry.pos, false)) {
                collectStackedDrops(allDrops, drops);
                ChunkRevisions.touchLoaded(server, entry.pos);
                removed++;
            }
        }
        for (var entry : shellEntries) {
            BlockEntity liveBe = server.getBlockEntity(entry.pos);
            List<ItemStack> drops = (!player.isCreative() || hasPortableState(liveBe))
                    ? Block.getDrops(entry.state, server, entry.pos, liveBe, player, wrench)
                    : List.of();
            if (server.removeBlock(entry.pos, false)) {
                collectStackedDrops(allDrops, drops);
                ChunkRevisions.touchLoaded(server, entry.pos);
                if (entry.isPort) MatterCableBlock.refreshLoadedAround(server, entry.pos);
                removed++;
            }
        }
        List<ItemStack> controllerDrops = (!player.isCreative() || hasPortableState(controller))
                ? Block.getDrops(controllerState, server, controllerPos, controller, player, wrench)
                : List.of();
        if (server.removeBlock(controllerPos, false)) {
            collectStackedDrops(allDrops, controllerDrops);
            ChunkRevisions.touchLoaded(server, controllerPos);
            removed++;
        }

        for (ItemStack drop : allDrops) {
            if (!drop.isEmpty()) player.getInventory().placeItemBackInInventory(drop.copy());
        }
        player.sendOverlayMessage(Component.translatable("message.rematter.wrench_dismantled_structure",
                controllerState.getBlock().getName(), removed));
        ModSounds.play(server, controllerPos, ModSounds.WRENCH_DISMANTLE, 1.0F, 0.92F + server.getRandom().nextFloat() * 0.06F);
        return InteractionResult.SUCCESS;
    }

    private static void collectStackedDrops(List<ItemStack> merged, List<ItemStack> incoming) {
        for (ItemStack raw : incoming) {
            if (raw.isEmpty()) continue;
            ItemStack remaining = raw.copy();
            for (ItemStack existing : merged) {
                if (ItemStack.isSameItemSameComponents(existing, remaining) && existing.getCount() < existing.getMaxStackSize()) {
                    int add = Math.min(remaining.getCount(), existing.getMaxStackSize() - existing.getCount());
                    existing.grow(add);
                    remaining.shrink(add);
                    if (remaining.isEmpty()) break;
                }
            }
            if (!remaining.isEmpty()) merged.add(remaining);
        }
    }

    private static boolean blockChangedOrTankProtected(ServerLevel server, BlockPos pos, BlockState state,
                                                         @Nullable BlockEntity be, Player player) {
        return !server.isLoaded(pos) || server.getBlockState(pos) != state || server.getBlockEntity(pos) != be
                || !MachineProtection.canBreak(server, pos, state, be, player)
                || be instanceof ChemicalTankBlockEntity tank && !tank.canRemove(player)
                || be instanceof StorageBinBlockEntity bin && (!bin.canRemove(player) || !bin.canDropLosslessly(server.registryAccess()))
                || be instanceof PipeValveBlockEntity valve && !valve.canRemove(player)
                || be instanceof FluidPumpBlockEntity pump && !pump.canRemove(player);
    }

    private static boolean canDismantle(Player player, ServerLevel server, BlockPos pos, BlockState state, @Nullable BlockEntity be) {
        if (!server.getWorldBorder().isWithinBounds(pos) || !server.mayInteract(player, pos)) {
            return false;
        }
        if (!MachineProtection.canBreak(server, pos, state, be, player)) {
            if (be instanceof ChemicalTankBlockEntity tank) {
                tank.explainRemovalBlock(player);
                return false;
            }
            if (be instanceof PipeValveBlockEntity valve) {
                valve.explainRemovalBlock(player);
                return false;
            }
            if (be instanceof FluidPumpBlockEntity pump) {
                pump.explainRemovalBlock(player);
                return false;
            }
            boolean cellBlocked = be instanceof MachineBlockEntity machine && machine.canRemove(player) && !machine.canRemoveCell();
            if (!cellBlocked) player.sendSystemMessage(Component.translatable("message.rematter.private_machine"));
            return false;
        }
        return true;
    }

    private static boolean hasPortableState(@Nullable BlockEntity be) {
        return be instanceof MachineBlockEntity m && m.hasStoredResources()
                || be instanceof EnergyCubeBlockEntity c && c.hasStoredContents()
                || be instanceof ChemicalTankBlockEntity t && t.hasPortableState()
                || be instanceof StorageBinBlockEntity b && b.hasPortableState()
                || be instanceof FluidPumpBlockEntity fp && !fp.isEmpty()
                || be instanceof QuantumDeviceBlockEntity
                || be instanceof ChargingPadBlockEntity cp && !cp.isEmpty()
                || be instanceof CellTransferStationBlockEntity s && s.hasStoredContents()
                || be instanceof WirelessAccessPointBlockEntity ap && !ap.isEmpty()
                || be instanceof DimensionalEntangledLinkBlockEntity d && !d.isEmpty()
                || be instanceof MachinePortBlockEntity p && p.mode() != MachinePortMode.AUTOMATIC;
    }
}
