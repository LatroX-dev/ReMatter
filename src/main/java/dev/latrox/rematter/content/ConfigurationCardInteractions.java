package dev.latrox.rematter.content;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.celltransfer.CellTransferStationBlock;
import dev.latrox.rematter.celltransfer.CellTransferStationBlockEntity;
import dev.latrox.rematter.energy.EnergyCubeBlock;
import dev.latrox.rematter.primal.DimensionalEntangledLinkBlock;
import dev.latrox.rematter.primal.EntangledLinkBlock;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import org.jspecify.annotations.Nullable;

/** Copy/paste and Entangled Link pairing behavior for Configuration Cards across all ReMatter devices. */
@EventBusSubscriber(modid = ReMatter.MOD_ID)
public final class ConfigurationCardInteractions {
    private ConfigurationCardInteractions() {}

    @SubscribeEvent
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getItemStack().getItem() instanceof ConfigurationCardItem)) return;
        if (event.getUseBlock() == net.minecraft.util.TriState.FALSE
                || event.getUseItem() == net.minecraft.util.TriState.FALSE) {
            event.setUseItem(net.minecraft.util.TriState.FALSE);
            return;
        }
        InteractionResult result = interact(event.getEntity(), event.getLevel(), event.getPos(), event.getItemStack(), event.getHitVec());
        if (result != InteractionResult.PASS) {
            event.setCancellationResult(result);
            event.setCanceled(true);
        }
    }

    public static InteractionResult interact(@Nullable Player player, Level level, BlockPos pos, ItemStack stack, BlockHitResult hit) {
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof PassiveGeneratorPartBlock) {
            BlockPos basePos = PassiveGeneratorPartBlock.validBasePos(pos, state);
            var part = PassiveGeneratorPartBlock.partOf(state);
            BlockState baseState = basePos == null ? null : level.getBlockState(basePos);
            if (basePos != null && part != null && baseState.getBlock() instanceof MachineBlock mb && mb.kind() == part.baseKind()) {
                pos = basePos;
                state = baseState;
            }
        }
        Block block = state.getBlock();
        boolean isReMatterConfigBlock = (block instanceof EntangledLinkBlock) || (block instanceof DimensionalEntangledLinkBlock)
                || (block instanceof MachineBlock)
                || (block instanceof EnergyCubeBlock) || (block instanceof MatterLevelEmitterBlock)
                || (block instanceof CellTransferStationBlock)
                || (block instanceof ChemicalTankBlock)
                || (block instanceof StorageBinBlock)
                || (block instanceof FluidPumpBlock)
                || (block instanceof ChargingPadBlock)
                || (block instanceof MatterVoidBlock)
                || (block instanceof PipeValveBlock)
                || (block instanceof TransportPipeBlock)
                || (block instanceof MatterMonitorBlock);
        if (!isReMatterConfigBlock) {
            if (player == null || !player.isShiftKeyDown()) return InteractionResult.PASS;
            if (block instanceof MachinePortBlock) {
                if (player.isSpectator() || !player.mayUseItemAt(pos, hit.getDirection(), stack)) return InteractionResult.FAIL;
                if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
                if (!server.mayInteract(player, pos)) return InteractionResult.FAIL;
                return MonitorCardInteractions.interactMachinePortMonitorTarget(player, server, pos, hit.getDirection(), stack);
            }
            var blockKey = BuiltInRegistries.BLOCK.getKey(block);
            if (blockKey != null && ReMatter.MOD_ID.equals(blockKey.getNamespace())) {
                return InteractionResult.PASS;
            }
            if (!(level instanceof ServerLevel server)) {
                boolean maybeReadable = level.getBlockEntity(pos) != null
                        || level.getCapability(Capabilities.Fluid.BLOCK, pos, hit.getDirection()) != null
                        || level.getCapability(Capabilities.Energy.BLOCK, pos, hit.getDirection()) != null
                        || level.getCapability(Capabilities.Item.BLOCK, pos, hit.getDirection()) != null;
                return maybeReadable ? InteractionResult.SUCCESS : InteractionResult.PASS;
            }
            if (player.isSpectator() || !player.mayUseItemAt(pos, hit.getDirection(), stack) || !server.mayInteract(player, pos)) {
                return InteractionResult.FAIL;
            }
            if (!MatterMonitorBlockEntity.hasAnyExternalReadableCap(server, pos, hit.getDirection())) {
                return InteractionResult.PASS;
            }
            String label = blockKey != null ? blockKey.getPath() : "storage";
            stack.set(ConfigurationCardData.TYPE.get(),
                    ConfigurationCardData.fromMonitorTarget(server.dimension(), pos, hit.getDirection(), label));
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.monitor_target_selected",
                    pos.getX(), pos.getY(), pos.getZ()));
            ModSounds.play(server, pos, ModSounds.CONFIG_CARD_READ);
            return InteractionResult.SUCCESS;
        }
        if (player == null || player.isSpectator() || !player.mayUseItemAt(pos, hit.getDirection(), stack)) {
            return InteractionResult.FAIL;
        }
        if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
        if (!server.mayInteract(player, pos)) return InteractionResult.FAIL;

        if (block instanceof EntangledLinkBlock) return LinkCardInteractions.interactLink(player, server, pos, stack);
        if (block instanceof DimensionalEntangledLinkBlock) return LinkCardInteractions.interactDimensionalLink(player, server, pos, stack);
        if (block instanceof CellTransferStationBlock) return interactCellStation(player, server, pos, stack);
        if (block instanceof MachineBlock) return interactMachine(player, server, pos, state, stack, hit);
        if (block instanceof MatterLevelEmitterBlock) return DeviceCardInteractions.interactLevelEmitter(player, server, pos, stack);
        if (block instanceof ChemicalTankBlock) return DeviceCardInteractions.interactPressurizedTank(player, server, pos, stack);
        if (block instanceof StorageBinBlock) return DeviceCardInteractions.interactStorageBin(player, server, pos, stack);
        if (block instanceof FluidPumpBlock) return DeviceCardInteractions.interactFluidPump(player, server, pos, stack);
        if (block instanceof ChargingPadBlock) return DeviceCardInteractions.interactChargingPad(player, server, pos, stack);
        if (block instanceof MatterVoidBlock) return DeviceCardInteractions.interactMatterVoid(player, server, pos, stack);
        if (block instanceof PipeValveBlock) return DeviceCardInteractions.interactPipeValve(player, server, pos, stack);
        if (block instanceof TransportPipeBlock) return DeviceCardInteractions.interactTransportPipe(player, server, pos, stack, hit);
        if (block instanceof MatterMonitorBlock) return MonitorCardInteractions.interactMatterMonitor(player, server, pos, stack);
        return DeviceCardInteractions.interactEnergyCube(player, server, pos, stack);
    }

    /**
     * Strict owner-only security rule for Configuration Card pastes:
     * only the real non-FakePlayer owner of an already-owned target may modify its {@link SecurityMode} via card.
     * Operators, guests, trusted teammates, FakePlayers, and unowned targets are rejected.
     */
    public static boolean canChangeSecurityViaCard(Player player, @Nullable UUID existingOwner) {
        return existingOwner != null && !player.isSpectator() && !(player instanceof FakePlayer)
                && existingOwner.equals(player.getUUID());
    }

    static boolean hasEffectiveMask(ConfigurationCardData data, String kind) {
        return (data.applyMask() & ConfigurationCardData.applicableMaskForKind(kind)) != 0;
    }

    static boolean requireNonZeroMask(Player player, ConfigurationCardData data, String kind) {
        if (!hasEffectiveMask(data, kind)) {
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.nothing_selected"));
            return false;
        }
        return true;
    }

    static boolean isDeniedSecurityOnlyPaste(Player player, int mask, String kind,
                                                     @Nullable SecurityMode desiredSecurity,
                                                     @Nullable UUID existingOwner) {
        int effective = mask & ConfigurationCardData.applicableMaskForKind(kind);
        if (effective != ConfigurationCardData.MASK_SECURITY) return false;
        if (desiredSecurity == null || !canChangeSecurityViaCard(player, existingOwner)) {
            if (!canChangeSecurityViaCard(player, existingOwner)) {
                player.sendOverlayMessage(Component.translatable("message.rematter.private_machine"));
            }
            return true;
        }
        return false;
    }

    private static InteractionResult interactCellStation(Player player, ServerLevel server, BlockPos pos, ItemStack stack) {
        if (!(server.getBlockEntity(pos) instanceof CellTransferStationBlockEntity station) || station.locked()) {
            return InteractionResult.FAIL;
        }
        if (player.isShiftKeyDown()) {
            if (!station.interact(player) || !station.stillValid(player)) return InteractionResult.FAIL;
            var copied = station.copyCardFilter(player).orElse(null);
            if (copied == null) return InteractionResult.FAIL;
            stack.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromCellFilter(copied));
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.cell_filter_copied"));
            ModSounds.play(server, pos, ModSounds.CONFIG_CARD_READ);
            return InteractionResult.SUCCESS;
        }
        if (!station.canAccess(player) || !station.stillValid(player)) {
            if (station.owner() != null) station.interact(player);
            return InteractionResult.FAIL;
        }
        var data = stack.get(ConfigurationCardData.TYPE.get());
        var setup = data == null ? null : data.cellFilterSetup().orElse(null);
        if (setup == null) {
            player.sendOverlayMessage(Component.translatable(data == null
                    ? "message.rematter.config_card.empty_hint" : "message.rematter.config_card.incompatible"));
            return InteractionResult.FAIL;
        }
        if (!requireNonZeroMask(player, data, "cell_filter")) return InteractionResult.FAIL;
        if (!station.interact(player) || !station.stillValid(player)) return InteractionResult.FAIL;
        if (!station.applyCardFilter(player, setup.spec())) return InteractionResult.FAIL;
        player.sendOverlayMessage(Component.translatable("message.rematter.config_card.cell_filter_pasted"));
        ModSounds.play(server, pos, ModSounds.CONFIG_CARD_WRITE);
        return InteractionResult.SUCCESS;
    }

    private static InteractionResult interactMachine(Player player, ServerLevel server, BlockPos pos, BlockState state, ItemStack stack, BlockHitResult hit) {
        if (!(server.getBlockEntity(pos) instanceof MachineBlockEntity machine) || machine.hasUnsupportedData()) {
            return InteractionResult.FAIL;
        }
        UUID existingOwner = machine.networkOwner();
        if (machine.kind() == MachineKind.DRIVE && hit.getDirection() == state.getValue(MachineBlock.FACING)) {
            int bay = DriveBayInteraction.hitBay(pos, state.getValue(MachineBlock.FACING), hit);
            int slot = MachineCellAccess.slotForBay(MachineKind.DRIVE, bay);
            ItemStack bayCell = slot >= 0 ? machine.getItem(slot) : ItemStack.EMPTY;
            if (ConfigurationCardData.canPartitionCell(bayCell)) {
                if (player.isShiftKeyDown()) {
                    var spec = CellPartitionData.read(bayCell).orElse(null);
                    if (spec != null) {
                        if (!machine.interact(player) || !machine.stillValid(player)) return InteractionResult.FAIL;
                        stack.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromCellFilter(spec));
                        player.sendOverlayMessage(Component.translatable("message.rematter.config_card.cell_filter_copied"));
                        ModSounds.play(server, pos, ModSounds.CONFIG_CARD_READ);
                        return InteractionResult.SUCCESS;
                    }
                } else {
                    var data = stack.get(ConfigurationCardData.TYPE.get());
                    var cellFilter = data == null ? null : data.cellFilterSetup().orElse(null);
                    if (cellFilter != null) {
                        if (!machine.canAccess(player) || !machine.stillValid(player)) {
                            if (existingOwner != null) machine.interact(player);
                            return InteractionResult.FAIL;
                        }
                        if (!requireNonZeroMask(player, data, "cell_filter")) return InteractionResult.FAIL;
                        if (!machine.interact(player) || !machine.stillValid(player)) return InteractionResult.FAIL;
                        if (!machine.applyBayCellPartition(player, slot, cellFilter.spec())) return InteractionResult.FAIL;
                        player.sendOverlayMessage(Component.translatable("message.rematter.config_card.cell_filter_pasted"));
                        ModSounds.play(server, pos, ModSounds.CONFIG_CARD_WRITE);
                        return InteractionResult.SUCCESS;
                    }
                }
            }
        }
        if (player.isShiftKeyDown()) {
            if (!machine.interact(player) || !machine.stillValid(player)) return InteractionResult.FAIL;
            IndustrialBlueprint copiedBlueprint = machine.customIndustrialBlueprint();
            if (copiedBlueprint == null && IndustrialStructure.isIndustrial(machine.kind())) {
                copiedBlueprint = machine.industrialBlueprint();
            }
            var setup = new ConfigurationCardData.MachineSetup(
                    machine.kind(),
                    PortSides.pack(machine::portMode),
                    machine.redstoneMode(),
                    machine.running(),
                    machine.runState().repeat(),
                    machine.automation(),
                    machine.networkJobs(),
                    machine.selectedId(),
                    machine.settings(),
                    machine.soundLevel(),
                    copiedBlueprint,
                    machine.structurePreviewEnabled(),
                    machine.autoEject(),
                    machine.leachingMode(),
                    machine.securityMode());
            stack.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromMachine(setup));
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.copied", machine.getDisplayName()));
            ModSounds.play(server, pos, ModSounds.CONFIG_CARD_READ);
            return InteractionResult.SUCCESS;
        }
        if (!machine.canAccess(player) || !machine.stillValid(player)) {
            if (existingOwner != null) machine.interact(player);
            return InteractionResult.FAIL;
        }
        var data = stack.get(ConfigurationCardData.TYPE.get());
        var setup = data == null ? null : data.machineSetup().orElse(null);
        if (setup == null) {
            player.sendOverlayMessage(Component.translatable(data == null
                    ? "message.rematter.config_card.empty_hint" : "message.rematter.config_card.incompatible"));
            return InteractionResult.FAIL;
        }
        if (!requireNonZeroMask(player, data, "machine")) return InteractionResult.FAIL;
        int mask = data.applyMask();
        if (isDeniedSecurityOnlyPaste(player, mask, "machine", setup.securityMode(), existingOwner)) {
            return InteractionResult.FAIL;
        }
        if (!machine.interact(player) || !machine.stillValid(player)) return InteractionResult.FAIL;
        boolean allowSecurity = canChangeSecurityViaCard(player, existingOwner);
        if (!machine.applyCopiedSetup(player, setup, mask, allowSecurity)) return InteractionResult.FAIL;
        player.sendOverlayMessage(Component.translatable("message.rematter.config_card.pasted", machine.getDisplayName()));
        ModSounds.play(server, pos, ModSounds.CONFIG_CARD_WRITE);
        return InteractionResult.SUCCESS;
    }
}
