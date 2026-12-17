package dev.latrox.rematter.content;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.celltransfer.CellTransferStationBlock;
import dev.latrox.rematter.energy.EnergyCubeBlock;
import dev.latrox.rematter.energy.EnergyMatrixCellBlock;
import dev.latrox.rematter.energy.EnergyMatrixProviderBlock;
import dev.latrox.rematter.primal.DimensionalEntangledLinkBlock;
import dev.latrox.rematter.primal.DimensionalEntangledLinkBlockEntity;
import dev.latrox.rematter.primal.EntangledLinkBlock;
import dev.latrox.rematter.primal.EntangledLinkBlockEntity;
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
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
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
        // Tagged wrenches choose the action by face. Only the Matter Wrench has an explicit mode.
        WrenchMode mode = stack.getItem() instanceof MatterWrenchItem ? MatterWrenchItem.mode(stack) : null;
        if (state.getBlock() instanceof PassiveGeneratorPartBlock) {
            if (mode == WrenchMode.PORTS) {
                if (!level.isClientSide()) player.sendOverlayMessage(Component.translatable("port.rematter.closed.structure"));
                return InteractionResult.SUCCESS;
            }
            BlockPos basePos = PassiveGeneratorPartBlock.validBasePos(pos, state);
            var baseKind = PassiveGeneratorPartBlock.partOf(state);
            if (basePos == null || baseKind == null) return InteractionResult.FAIL;
            BlockState baseState = level.getBlockState(basePos);
            if (!(baseState.getBlock() instanceof MachineBlock mb) || mb.kind() != baseKind.baseKind()) {
                return InteractionResult.FAIL;
            }
            pos = basePos;
            state = baseState;
        }
        if (mode == null && !player.isShiftKeyDown()) return configureOrRotate(player, level, pos, state, hit);
        return switch (mode == null ? WrenchMode.DISMANTLE : mode) {
            case PORTS -> WrenchPorts.configure(player, level, pos, state, hit);
            case ROTATE -> WrenchRotation.rotate(player, level, pos, state);
            case DISMANTLE -> level instanceof ServerLevel server
                    ? WrenchDismantling.dismantle(player, server, pos, state, stack) : InteractionResult.SUCCESS;
        };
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
                return WrenchPorts.cycleMachine(player, server, pos, machine, side, hit.getDirection());
            }
            return WrenchRotation.rotate(player, level, pos, state);
        }
        if (block instanceof EnergyCubeBlock) {
            return WrenchPorts.configure(player, level, pos, state, hit);
        }
        if (block instanceof EntangledLinkBlock) {
            var side = MachinePortMode.Side.local(state.getValue(EntangledLinkBlock.FACING), hit.getDirection());
            return EntangledLinkBlockEntity.isConfigurableSide(side) ? WrenchPorts.configure(player, level, pos, state, hit) : WrenchRotation.rotate(player, level, pos, state);
        }
        if (block instanceof DimensionalEntangledLinkBlock) {
            var side = MachinePortMode.Side.local(state.getValue(DimensionalEntangledLinkBlock.FACING), hit.getDirection());
            return DimensionalEntangledLinkBlockEntity.isConfigurableSide(side) ? WrenchPorts.configure(player, level, pos, state, hit) : WrenchRotation.rotate(player, level, pos, state);
        }
        if (block instanceof SpatialAnchorBlock) {
            var side = MachinePortMode.Side.local(state.getValue(SpatialAnchorBlock.FACING), hit.getDirection());
            return SpatialAnchorBlockEntity.isConfigurableSide(side) ? WrenchPorts.configure(player, level, pos, state, hit) : WrenchRotation.rotate(player, level, pos, state);
        }
        if (block instanceof MachinePortBlock) {
            if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
            if (server.getBlockEntity(pos) instanceof MachinePortBlockEntity port
                    && (port.controller(hit.getDirection()) != null || port.controller(null) != null)) {
                return WrenchPorts.configure(player, level, pos, state, hit);
            }
            return WrenchRotation.rotate(player, level, pos, state);
        }
        if (block instanceof ChemicalTankBlock) {
            var side = MachinePortMode.Side.local(state.getValue(ChemicalTankBlock.FACING), hit.getDirection());
            return side != MachinePortMode.Side.FRONT ? WrenchPorts.configure(player, level, pos, state, hit) : WrenchRotation.rotate(player, level, pos, state);
        }
        if (block instanceof StorageBinBlock) {
            var side = MachinePortMode.Side.local(state.getValue(StorageBinBlock.FACING), hit.getDirection());
            return side != MachinePortMode.Side.FRONT ? WrenchPorts.configure(player, level, pos, state, hit) : WrenchRotation.rotate(player, level, pos, state);
        }
        if (block instanceof FluidPumpBlock) {
            var side = MachinePortMode.Side.local(state.getValue(FluidPumpBlock.FACING), hit.getDirection());
            return (side != MachinePortMode.Side.FRONT && side != MachinePortMode.Side.BOTTOM)
                    ? WrenchPorts.configure(player, level, pos, state, hit) : WrenchRotation.rotate(player, level, pos, state);
        }
        if (block instanceof QuantumControllerBlock) {
            return sneakConfigurable(state, hit.getDirection()) ? WrenchPorts.configure(player, level, pos, state, hit)
                    : WrenchRotation.rotate(player, level, pos, state);
        }
        if (block instanceof ChargingPadBlock) {
            return hit.getDirection() == Direction.DOWN
                    ? WrenchPorts.configure(player, level, pos, state, hit) : WrenchRotation.rotate(player, level, pos, state);
        }
        if (block instanceof MatterVoidBlock) {
            var side = MachinePortMode.Side.local(state.getValue(MatterVoidBlock.FACING), hit.getDirection());
            return side != MachinePortMode.Side.FRONT ? WrenchPorts.configure(player, level, pos, state, hit) : WrenchRotation.rotate(player, level, pos, state);
        }
        if (block instanceof MatterCableBlock || block instanceof TransportPipeBlock) {
            return WrenchPorts.configure(player, level, pos, state, hit);
        }
        if (block instanceof CellTransferStationBlock || block instanceof IndustrialModuleBlock
                || block instanceof WirelessAccessPointBlock || block instanceof MatterLevelEmitterBlock
                || block instanceof MatterMonitorBlock
                || block instanceof MatterCableRelayBlock || block instanceof PipeValveBlock) {
            return WrenchRotation.rotate(player, level, pos, state);
        }
        return InteractionResult.PASS;
    }
}
