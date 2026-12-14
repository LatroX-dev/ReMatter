package dev.latrox.rematter.content;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.celltransfer.CellTransferStationBlock;
import dev.latrox.rematter.celltransfer.CellTransferStationBlockEntity;
import dev.latrox.rematter.energy.EnergyCubeBlock;
import dev.latrox.rematter.energy.EnergyCubeBlockEntity;
import dev.latrox.rematter.primal.DimensionalEntangledLinkBlock;
import dev.latrox.rematter.primal.DimensionalEntangledLinkBlockEntity;
import dev.latrox.rematter.primal.EntangledLinkBlock;
import dev.latrox.rematter.primal.EntangledLinkBlockEntity;
import dev.latrox.rematter.primal.EntangledLinks;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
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
                return interactMachinePortMonitorTarget(player, server, pos, hit.getDirection(), stack);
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

        if (block instanceof EntangledLinkBlock) return interactLink(player, server, pos, stack);
        if (block instanceof DimensionalEntangledLinkBlock) return interactDimensionalLink(player, server, pos, stack);
        if (block instanceof CellTransferStationBlock) return interactCellStation(player, server, pos, stack);
        if (block instanceof MachineBlock) return interactMachine(player, server, pos, state, stack, hit);
        if (block instanceof MatterLevelEmitterBlock) return interactLevelEmitter(player, server, pos, stack);
        if (block instanceof ChemicalTankBlock) return interactPressurizedTank(player, server, pos, stack);
        if (block instanceof StorageBinBlock) return interactStorageBin(player, server, pos, stack);
        if (block instanceof FluidPumpBlock) return interactFluidPump(player, server, pos, stack);
        if (block instanceof ChargingPadBlock) return interactChargingPad(player, server, pos, stack);
        if (block instanceof MatterVoidBlock) return interactMatterVoid(player, server, pos, stack);
        if (block instanceof PipeValveBlock) return interactPipeValve(player, server, pos, stack);
        if (block instanceof TransportPipeBlock) return interactTransportPipe(player, server, pos, stack, hit);
        if (block instanceof MatterMonitorBlock) return interactMatterMonitor(player, server, pos, stack);
        return interactEnergyCube(player, server, pos, stack);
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

    private static boolean isDeniedSecurityOnlyPaste(Player player, int mask, String kind,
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

    private static InteractionResult interactLevelEmitter(Player player, ServerLevel server, BlockPos pos, ItemStack stack) {
        if (!(server.getBlockEntity(pos) instanceof MatterLevelEmitterBlockEntity emitter)) {
            return InteractionResult.FAIL;
        }
        if (player.isShiftKeyDown()) {
            if (!emitter.canAccess(player) || !emitter.stillValid(player)) {
                if (emitter.owner() != null) emitter.interact(player);
                return InteractionResult.FAIL;
            }
            if (emitter.hasInvalidResourceFilter()) {
                player.sendOverlayMessage(Component.translatable("message.rematter.config_card.incompatible"));
                return InteractionResult.FAIL;
            }
            if (!emitter.interact(player) || !emitter.stillValid(player)) return InteractionResult.FAIL;
            var setup = new ConfigurationCardData.EmitterSetup(
                    emitter.sensorMode(), emitter.target(), emitter.resourceFilter(), emitter.threshold(),
                    emitter.emitWhenBelow(), emitter.hysteresisEnabled(), emitter.resetThreshold(),
                    emitter.securityMode());
            stack.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromLevelEmitter(setup));
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.copied", emitter.getDisplayName()));
            ModSounds.play(server, pos, ModSounds.CONFIG_CARD_READ);
            return InteractionResult.SUCCESS;
        }
        UUID existingOwner = emitter.owner();
        if (!emitter.canAccess(player) || !emitter.stillValid(player)) {
            if (existingOwner != null) emitter.interact(player);
            return InteractionResult.FAIL;
        }
        var data = stack.get(ConfigurationCardData.TYPE.get());
        var setup = data == null ? null : data.levelEmitterSetup().orElse(null);
        if (setup == null) {
            player.sendOverlayMessage(Component.translatable(data == null
                    ? "message.rematter.config_card.empty_hint" : "message.rematter.config_card.incompatible"));
            return InteractionResult.FAIL;
        }
        if (!requireNonZeroMask(player, data, "level_emitter")) return InteractionResult.FAIL;
        int mask = data.applyMask();
        if (isDeniedSecurityOnlyPaste(player, mask, "level_emitter", setup.securityMode(), existingOwner)) {
            return InteractionResult.FAIL;
        }
        boolean allowSecurity = canChangeSecurityViaCard(player, existingOwner);
        if (!emitter.canApplyCopiedSetup(player, setup, mask, allowSecurity)) {
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.incompatible"));
            return InteractionResult.FAIL;
        }
        if (!emitter.interact(player) || !emitter.stillValid(player)) return InteractionResult.FAIL;
        if (!emitter.applyCopiedSetup(player, setup, mask, allowSecurity)) {
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.incompatible"));
            return InteractionResult.FAIL;
        }
        player.sendOverlayMessage(Component.translatable("message.rematter.config_card.pasted", emitter.getDisplayName()));
        ModSounds.play(server, pos, ModSounds.CONFIG_CARD_WRITE);
        return InteractionResult.SUCCESS;
    }

    private static InteractionResult interactPressurizedTank(Player player, ServerLevel server, BlockPos pos, ItemStack stack) {
        if (!(server.getBlockEntity(pos) instanceof ChemicalTankBlockEntity tank) || tank.locked()) {
            return InteractionResult.FAIL;
        }
        if (player.isShiftKeyDown()) {
            if (!tank.interact(player) || !tank.stillValid(player)) return InteractionResult.FAIL;
            var setup = new ConfigurationCardData.PressurizedTankSetup(
                    tank.tier(), tank.transferMode(), tank.filter(), tank.voidExcess(),
                    tank.packedPortModes(), tank.securityMode());
            stack.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromPressurizedTank(setup));
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.copied", tank.getDisplayName()));
            ModSounds.play(server, pos, ModSounds.CONFIG_CARD_READ);
            return InteractionResult.SUCCESS;
        }
        UUID existingOwner = tank.owner();
        if (!tank.canAccess(player) || !tank.stillValid(player)) {
            if (existingOwner != null) tank.interact(player);
            return InteractionResult.FAIL;
        }
        var data = stack.get(ConfigurationCardData.TYPE.get());
        var setup = data == null ? null : data.pressurizedTankSetup().orElse(null);
        if (setup == null) {
            player.sendOverlayMessage(Component.translatable(data == null
                    ? "message.rematter.config_card.empty_hint" : "message.rematter.config_card.incompatible"));
            return InteractionResult.FAIL;
        }
        if (!requireNonZeroMask(player, data, "pressurized_tank")) return InteractionResult.FAIL;
        int mask = data.applyMask();
        if (isDeniedSecurityOnlyPaste(player, mask, "pressurized_tank", setup.securityMode(), existingOwner)) {
            return InteractionResult.FAIL;
        }
        boolean allowSecurity = canChangeSecurityViaCard(player, existingOwner);
        if (!tank.canApplyCopiedSetup(player, setup, mask, allowSecurity)) {
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.incompatible"));
            return InteractionResult.FAIL;
        }
        if (!tank.interact(player) || !tank.stillValid(player)) return InteractionResult.FAIL;
        if (!tank.applyCopiedSetup(player, setup, mask, allowSecurity)) {
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.incompatible"));
            return InteractionResult.FAIL;
        }
        player.sendOverlayMessage(Component.translatable("message.rematter.config_card.pasted", tank.getDisplayName()));
        ModSounds.play(server, pos, ModSounds.CONFIG_CARD_WRITE);
        return InteractionResult.SUCCESS;
    }

    private static InteractionResult interactPipeValve(Player player, ServerLevel server, BlockPos pos, ItemStack stack) {
        if (!(server.getBlockEntity(pos) instanceof PipeValveBlockEntity valve) || valve.locked()) {
            return InteractionResult.FAIL;
        }
        if (player.isShiftKeyDown()) {
            if (!valve.interact(player) || !valve.stillValid(player)) return InteractionResult.FAIL;
            var setup = new ConfigurationCardData.PipeValveSetup(
                    valve.gateMode(), valve.directionMode(), valve.rateLimit(),
                    valve.filterWhitelist(), valve.filterIds(), valve.securityMode());
            stack.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromPipeValve(setup));
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.copied", valve.getDisplayName()));
            ModSounds.play(server, pos, ModSounds.CONFIG_CARD_READ);
            return InteractionResult.SUCCESS;
        }
        UUID existingOwner = valve.owner();
        if (!valve.canAccess(player) || !valve.stillValid(player)) {
            if (existingOwner != null) valve.interact(player);
            return InteractionResult.FAIL;
        }
        var data = stack.get(ConfigurationCardData.TYPE.get());
        var setup = data == null ? null : data.pipeValveSetup().orElse(null);
        if (setup == null) {
            player.sendOverlayMessage(Component.translatable(data == null
                    ? "message.rematter.config_card.empty_hint" : "message.rematter.config_card.incompatible"));
            return InteractionResult.FAIL;
        }
        if (!requireNonZeroMask(player, data, "pipe_valve")) return InteractionResult.FAIL;
        int mask = data.applyMask();
        if (isDeniedSecurityOnlyPaste(player, mask, "pipe_valve", setup.securityMode(), existingOwner)) {
            return InteractionResult.FAIL;
        }
        if (!valve.interact(player) || !valve.stillValid(player)) return InteractionResult.FAIL;
        var nextGate = (mask & ConfigurationCardData.MASK_REDSTONE) != 0 ? setup.gateMode() : valve.gateMode();
        var nextDir = (mask & ConfigurationCardData.MASK_MODE) != 0 ? setup.directionMode() : valve.directionMode();
        int nextRate = (mask & ConfigurationCardData.MASK_THRESHOLDS) != 0 ? setup.rateLimit() : valve.rateLimit();
        boolean nextWl = (mask & ConfigurationCardData.MASK_FILTER) != 0 ? setup.filterWhitelist() : valve.filterWhitelist();
        var nextFilters = (mask & ConfigurationCardData.MASK_FILTER) != 0 ? setup.filterIds() : valve.filterIds();
        if ((mask & (ConfigurationCardData.MASK_REDSTONE | ConfigurationCardData.MASK_MODE | ConfigurationCardData.MASK_THRESHOLDS | ConfigurationCardData.MASK_FILTER)) != 0) {
            valve.configure(nextGate, nextDir, nextRate, nextWl, nextFilters);
        }
        if ((mask & ConfigurationCardData.MASK_SECURITY) != 0 && setup.securityMode() != null
                && canChangeSecurityViaCard(player, existingOwner)) {
            valve.setSecurityMode(player, setup.securityMode());
        }
        player.sendOverlayMessage(Component.translatable("message.rematter.config_card.pasted", valve.getDisplayName()));
        ModSounds.play(server, pos, ModSounds.CONFIG_CARD_WRITE);
        return InteractionResult.SUCCESS;
    }

    private static InteractionResult interactStorageBin(Player player, ServerLevel server, BlockPos pos, ItemStack stack) {
        if (!(server.getBlockEntity(pos) instanceof StorageBinBlockEntity bin) || bin.locked()) {
            return InteractionResult.FAIL;
        }
        if (player.isShiftKeyDown()) {
            if (!bin.canAccess(player) || !bin.stillValid(player)) {
                if (bin.owner() != null) bin.interact(player);
                return InteractionResult.FAIL;
            }
            if (!bin.interact(player) || !bin.stillValid(player)) return InteractionResult.FAIL;
            var setup = new ConfigurationCardData.StorageBinSetup(
                    bin.tier(), bin.voidOverflow(), bin.packedSideModes(),
                    bin.redstoneMode(), bin.automationAllowed(), bin.securityMode());
            stack.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromStorageBin(setup));
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.copied", bin.getDisplayName()));
            ModSounds.play(server, pos, ModSounds.CONFIG_CARD_READ);
            return InteractionResult.SUCCESS;
        }
        UUID existingOwner = bin.owner();
        if (!bin.canAccess(player) || !bin.stillValid(player)) {
            if (existingOwner != null) bin.interact(player);
            return InteractionResult.FAIL;
        }
        var data = stack.get(ConfigurationCardData.TYPE.get());
        var setup = data == null ? null : data.storageBinSetup().orElse(null);
        if (setup == null) {
            player.sendOverlayMessage(Component.translatable(data == null
                    ? "message.rematter.config_card.empty_hint" : "message.rematter.config_card.incompatible"));
            return InteractionResult.FAIL;
        }
        if (!requireNonZeroMask(player, data, "storage_bin")) return InteractionResult.FAIL;
        int mask = data.applyMask();
        if (isDeniedSecurityOnlyPaste(player, mask, "storage_bin", setup.securityMode(), existingOwner)) {
            return InteractionResult.FAIL;
        }
        if (!bin.interact(player) || !bin.stillValid(player)) return InteractionResult.FAIL;
        if ((mask & ConfigurationCardData.MASK_SIDES) != 0) bin.setAllSideModes(setup.packedSideModes());
        if ((mask & ConfigurationCardData.MASK_MODE) != 0) {
            bin.setVoidOverflowDirect(setup.voidOverflow());
            bin.setAutomationAllowed(setup.automation());
        }
        if ((mask & ConfigurationCardData.MASK_REDSTONE) != 0) bin.setRedstoneMode(setup.redstoneMode());
        if ((mask & ConfigurationCardData.MASK_SECURITY) != 0 && setup.securityMode() != null
                && canChangeSecurityViaCard(player, existingOwner)) {
            bin.setSecurityMode(player, setup.securityMode());
        }
        player.sendOverlayMessage(Component.translatable("message.rematter.config_card.pasted", bin.getDisplayName()));
        ModSounds.play(server, pos, ModSounds.CONFIG_CARD_WRITE);
        return InteractionResult.SUCCESS;
    }

    private static InteractionResult interactFluidPump(Player player, ServerLevel server, BlockPos pos, ItemStack stack) {
        if (!(server.getBlockEntity(pos) instanceof FluidPumpBlockEntity pump) || pump.locked()) return InteractionResult.FAIL;
        if (player.isShiftKeyDown()) {
            if (!pump.canAccess(player) || !pump.stillValid(player)) {
                if (pump.owner() != null) pump.interact(player);
                return InteractionResult.FAIL;
            }
            if (!pump.interact(player) || !pump.stillValid(player)) return InteractionResult.FAIL;
            var setup = new ConfigurationCardData.FluidPumpSetup(
                    pump.packedPortModes(), pump.redstoneMode(), pump.automationAllowed(),
                    pump.replaceDrainedWithCobble(), pump.paused(), pump.securityMode());
            stack.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromFluidPump(setup));
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.copied", pump.getDisplayName()));
            ModSounds.play(server, pos, ModSounds.CONFIG_CARD_READ);
            return InteractionResult.SUCCESS;
        }
        UUID existingOwner = pump.owner();
        if (!pump.canAccess(player) || !pump.stillValid(player)) {
            if (existingOwner != null) pump.interact(player);
            return InteractionResult.FAIL;
        }
        var data = stack.get(ConfigurationCardData.TYPE.get());
        var setup = data == null ? null : data.fluidPumpSetup().orElse(null);
        if (setup == null) {
            player.sendOverlayMessage(Component.translatable(data == null
                    ? "message.rematter.config_card.empty_hint" : "message.rematter.config_card.incompatible"));
            return InteractionResult.FAIL;
        }
        if (!requireNonZeroMask(player, data, "fluid_pump")) return InteractionResult.FAIL;
        int mask = data.applyMask();
        if (isDeniedSecurityOnlyPaste(player, mask, "fluid_pump", setup.securityMode(), existingOwner)) {
            return InteractionResult.FAIL;
        }
        if ((mask & ConfigurationCardData.MASK_SIDES) != 0 && !PortSides.validPackedFluidPumpPorts(setup.packedPortModes())) {
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.incompatible"));
            return InteractionResult.FAIL;
        }
        if (!pump.interact(player) || !pump.stillValid(player)) return InteractionResult.FAIL;
        if ((mask & ConfigurationCardData.MASK_SIDES) != 0) pump.setAllPortModes(setup.packedPortModes());
        if ((mask & ConfigurationCardData.MASK_MODE) != 0) {
            pump.setAutomationAllowed(setup.automation());
            pump.setReplaceDrainedWithCobble(setup.replaceDrainedWithCobble());
            pump.setPaused(setup.paused());
        }
        if ((mask & ConfigurationCardData.MASK_REDSTONE) != 0) pump.setRedstoneMode(setup.redstoneMode());
        if ((mask & ConfigurationCardData.MASK_SECURITY) != 0 && setup.securityMode() != null
                && canChangeSecurityViaCard(player, existingOwner)) {
            pump.setSecurityMode(player, setup.securityMode());
        }
        player.sendOverlayMessage(Component.translatable("message.rematter.config_card.pasted", pump.getDisplayName()));
        ModSounds.play(server, pos, ModSounds.CONFIG_CARD_WRITE);
        return InteractionResult.SUCCESS;
    }

    private static InteractionResult interactChargingPad(Player player, ServerLevel server, BlockPos pos, ItemStack stack) {
        if (!(server.getBlockEntity(pos) instanceof ChargingPadBlockEntity pad) || pad.locked()) return InteractionResult.FAIL;
        if (player.isShiftKeyDown()) {
            if (!pad.canAccess(player) || !pad.stillValid(player)) {
                if (pad.owner() != null) pad.interact(player);
                return InteractionResult.FAIL;
            }
            if (!pad.interact(player) || !pad.stillValid(player)) return InteractionResult.FAIL;
            var setup = new ConfigurationCardData.ChargingPadSetup(
                    pad.packedPortModes(), pad.redstoneMode(), pad.automationAllowed(), pad.securityMode());
            stack.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromChargingPad(setup));
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.copied", pad.getDisplayName()));
            ModSounds.play(server, pos, ModSounds.CONFIG_CARD_READ);
            return InteractionResult.SUCCESS;
        }
        UUID existingOwner = pad.owner();
        if (!pad.canAccess(player) || !pad.stillValid(player)) {
            if (existingOwner != null) pad.interact(player);
            return InteractionResult.FAIL;
        }
        var data = stack.get(ConfigurationCardData.TYPE.get());
        var setup = data == null ? null : data.chargingPadSetup().orElse(null);
        if (setup == null) {
            player.sendOverlayMessage(Component.translatable(data == null
                    ? "message.rematter.config_card.empty_hint" : "message.rematter.config_card.incompatible"));
            return InteractionResult.FAIL;
        }
        if (!requireNonZeroMask(player, data, "charging_pad")) return InteractionResult.FAIL;
        int mask = data.applyMask();
        if (isDeniedSecurityOnlyPaste(player, mask, "charging_pad", setup.securityMode(), existingOwner)) {
            return InteractionResult.FAIL;
        }
        if ((mask & ConfigurationCardData.MASK_SIDES) != 0 && !PortSides.validPackedChargingPadPorts(setup.packedPortModes())) {
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.incompatible"));
            return InteractionResult.FAIL;
        }
        if (!pad.interact(player) || !pad.stillValid(player)) return InteractionResult.FAIL;
        if ((mask & ConfigurationCardData.MASK_SIDES) != 0) pad.setAllPortModes(setup.packedPortModes());
        if ((mask & ConfigurationCardData.MASK_MODE) != 0) pad.setAutomationAllowed(setup.automation());
        if ((mask & ConfigurationCardData.MASK_REDSTONE) != 0) pad.setRedstoneMode(setup.redstoneMode());
        if ((mask & ConfigurationCardData.MASK_SECURITY) != 0 && setup.securityMode() != null
                && canChangeSecurityViaCard(player, existingOwner)) {
            pad.setSecurityMode(player, setup.securityMode());
        }
        player.sendOverlayMessage(Component.translatable("message.rematter.config_card.pasted", pad.getDisplayName()));
        ModSounds.play(server, pos, ModSounds.CONFIG_CARD_WRITE);
        return InteractionResult.SUCCESS;
    }

    private static InteractionResult interactMatterVoid(Player player, ServerLevel server, BlockPos pos, ItemStack stack) {
        if (!(server.getBlockEntity(pos) instanceof MatterVoidBlockEntity mv) || mv.locked()) return InteractionResult.FAIL;
        if (player.isShiftKeyDown()) {
            if (!mv.canAccess(player) || !mv.stillValid(player)) {
                if (mv.owner() != null) mv.interact(player);
                return InteractionResult.FAIL;
            }
            if (!mv.interact(player) || !mv.stillValid(player)) return InteractionResult.FAIL;
            var setup = new ConfigurationCardData.MatterVoidSetup(
                    mv.filterWhitelist(), mv.filterIds(), mv.packedPortModes(),
                    mv.redstoneMode(), mv.automationAllowed(), mv.paused(), mv.securityMode());
            stack.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromMatterVoid(setup));
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.copied", mv.getDisplayName()));
            ModSounds.play(server, pos, ModSounds.CONFIG_CARD_READ);
            return InteractionResult.SUCCESS;
        }
        UUID existingOwner = mv.owner();
        if (!mv.canAccess(player) || !mv.stillValid(player)) {
            if (existingOwner != null) mv.interact(player);
            return InteractionResult.FAIL;
        }
        var data = stack.get(ConfigurationCardData.TYPE.get());
        var setup = data == null ? null : data.matterVoidSetup().orElse(null);
        if (setup == null) {
            player.sendOverlayMessage(Component.translatable(data == null
                    ? "message.rematter.config_card.empty_hint" : "message.rematter.config_card.incompatible"));
            return InteractionResult.FAIL;
        }
        if (!requireNonZeroMask(player, data, "matter_void")) return InteractionResult.FAIL;
        int mask = data.applyMask();
        if (isDeniedSecurityOnlyPaste(player, mask, "matter_void", setup.securityMode(), existingOwner)) {
            return InteractionResult.FAIL;
        }
        if ((mask & ConfigurationCardData.MASK_SIDES) != 0 && !PortSides.validPackedMatterVoidPorts(setup.packedPortModes())) {
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.incompatible"));
            return InteractionResult.FAIL;
        }
        if ((mask & ConfigurationCardData.MASK_REDSTONE) != 0 && setup.redstoneMode() == RedstoneMode.PULSE) {
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.incompatible"));
            return InteractionResult.FAIL;
        }
        if ((mask & ConfigurationCardData.MASK_FILTER) != 0) {
            var filterIds = setup.filterIds();
            if (filterIds.size() > MatterVoidBlockEntity.MAX_FILTER_ENTRIES) {
                player.sendOverlayMessage(Component.translatable("message.rematter.config_card.incompatible"));
                return InteractionResult.FAIL;
            }
            var seen = new java.util.HashSet<net.minecraft.resources.Identifier>(filterIds.size());
            for (var id : filterIds) {
                if (id == null || id.getPath().isEmpty()
                        || id.toString().length() > CellPartitionData.MAX_ID_LENGTH || !seen.add(id)) {
                    player.sendOverlayMessage(Component.translatable("message.rematter.config_card.incompatible"));
                    return InteractionResult.FAIL;
                }
            }
        }
        if (!mv.interact(player) || !mv.stillValid(player)) return InteractionResult.FAIL;
        // Apply FILTER strictly BEFORE MODE (automation/paused) so a rejected filter can NEVER unpause disposal (P0-01).
        if ((mask & ConfigurationCardData.MASK_FILTER) != 0
                && !mv.configureFilter(setup.filterWhitelist(), setup.filterIds(), mv.customName())) {
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.incompatible"));
            return InteractionResult.FAIL;
        }
        if ((mask & ConfigurationCardData.MASK_SIDES) != 0) mv.setAllPortModes(setup.packedPortModes());
        if ((mask & ConfigurationCardData.MASK_REDSTONE) != 0) mv.setRedstoneMode(setup.redstoneMode());
        if ((mask & ConfigurationCardData.MASK_MODE) != 0) {
            mv.setAutomationAllowed(setup.automation());
            mv.setPaused(setup.paused());
        }
        if ((mask & ConfigurationCardData.MASK_SECURITY) != 0 && setup.securityMode() != null
                && canChangeSecurityViaCard(player, existingOwner)) {
            mv.setSecurityMode(player, setup.securityMode());
        }
        player.sendOverlayMessage(Component.translatable("message.rematter.config_card.pasted", mv.getDisplayName()));
        ModSounds.play(server, pos, ModSounds.CONFIG_CARD_WRITE);
        return InteractionResult.SUCCESS;
    }

    private static InteractionResult interactTransportPipe(Player player, ServerLevel server, BlockPos pos,
                                                           ItemStack stack, BlockHitResult hit) {
        if (!(server.getBlockEntity(pos) instanceof TransportPipeBlockEntity pipe) || pipe.locked()) {
            return InteractionResult.FAIL;
        }
        UUID existingOwner = pipe.owner();
        if (!pipe.canAccess(player) || !pipe.stillValid(player)) {
            if (existingOwner != null) pipe.interact(player);
            return InteractionResult.FAIL;
        }
        Direction dir = TransportPipeBlock.targetedSide(pos, hit.getLocation(), hit.getDirection());
        // Live, chunk-safe target verification before any claim/mutation: rejects unloaded, air, any pipe/valve/emitter,
        // and non-compatible blocks (even when locally DISABLED), while keeping re-enableable DISABLED real devices valid (P1-03).
        if (!pipe.isLiveDeviceEndpoint(server, dir, true)) {
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.incompatible"));
            return InteractionResult.FAIL;
        }
        Component pipeLabel = pipe.getBlockState().getBlock().getName();
        if (player.isShiftKeyDown()) {
            if (!pipe.interact(player) || !pipe.stillValid(player)) return InteractionResult.FAIL;
            PipeConnectorConfig cfg = pipe.connectorConfig(dir);
            var setup = new ConfigurationCardData.PipeConnectorSetup(
                    pipe.medium(), pipe.sideOverride(dir), cfg.distribution(), cfg.priority(),
                    cfg.redstoneMode(), cfg.filterWhitelist(), cfg.filterIds(), pipe.securityMode());
            stack.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromPipeConnector(setup));
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.copied", pipeLabel));
            ModSounds.play(server, pos, ModSounds.CONFIG_CARD_READ);
            return InteractionResult.SUCCESS;
        }
        var data = stack.get(ConfigurationCardData.TYPE.get());
        var setup = data == null ? null : data.pipeConnectorSetup().orElse(null);
        if (setup == null) {
            player.sendOverlayMessage(Component.translatable(data == null
                    ? "message.rematter.config_card.empty_hint" : "message.rematter.config_card.incompatible"));
            return InteractionResult.FAIL;
        }
        if (setup.medium() != pipe.medium()) {
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.incompatible"));
            return InteractionResult.FAIL;
        }
        if (!requireNonZeroMask(player, data, "pipe_connector")) return InteractionResult.FAIL;
        int mask = data.applyMask();
        if (isDeniedSecurityOnlyPaste(player, mask, "pipe_connector", setup.securityMode(), existingOwner)) {
            return InteractionResult.FAIL;
        }
        if (!pipe.interact(player) || !pipe.stillValid(player)) return InteractionResult.FAIL;
        PipeConnectorConfig cur = pipe.connectorConfig(dir);
        int connectorBits = ConfigurationCardData.MASK_MODE | ConfigurationCardData.MASK_FILTER
                | ConfigurationCardData.MASK_REDSTONE | ConfigurationCardData.MASK_THRESHOLDS;
        if ((mask & connectorBits) != 0) {
            PipeSideOverride nextOverride = (mask & ConfigurationCardData.MASK_MODE) != 0
                    ? setup.sideOverride() : pipe.sideOverride(dir);
            PipeDistributionMode nextDist = (mask & ConfigurationCardData.MASK_MODE) != 0
                    ? setup.distribution() : cur.distribution();
            int nextPrio = (mask & ConfigurationCardData.MASK_THRESHOLDS) != 0
                    ? setup.priority() : cur.priority();
            RedstoneMode nextRs = (mask & ConfigurationCardData.MASK_REDSTONE) != 0
                    ? setup.redstoneMode() : cur.redstoneMode();
            boolean nextWl = (mask & ConfigurationCardData.MASK_FILTER) != 0
                    ? setup.filterWhitelist() : cur.filterWhitelist();
            var nextFilters = (mask & ConfigurationCardData.MASK_FILTER) != 0
                    ? setup.filterIds() : cur.filterIds();
            if (!pipe.setConnectorConfig(player, dir, nextOverride,
                    new PipeConnectorConfig(nextDist, nextPrio, nextRs, nextWl, nextFilters))) {
                return InteractionResult.FAIL;
            }
        }
        if ((mask & ConfigurationCardData.MASK_SECURITY) != 0 && setup.securityMode() != null
                && canChangeSecurityViaCard(player, existingOwner)) {
            pipe.setSecurityMode(player, setup.securityMode());
        }
        player.sendOverlayMessage(Component.translatable("message.rematter.config_card.pasted", pipeLabel));
        ModSounds.play(server, pos, ModSounds.CONFIG_CARD_WRITE);
        return InteractionResult.SUCCESS;
    }

    private static InteractionResult interactMachinePortMonitorTarget(Player player, ServerLevel server, BlockPos pos,
                                                                      Direction face, ItemStack stack) {
        if (!(server.getBlockEntity(pos) instanceof MachinePortBlockEntity port)) return InteractionResult.PASS;
        var controller = port.controller(face);
        if (controller == null) controller = port.controller(null);
        if (controller == null || controller.hasUnsupportedData()) return InteractionResult.PASS;
        boolean readable = controller.kind().isEnergyMatrix() || controller.kind().isEnergyReactor() || controller.energyCapacity() > 0L;
        if (!readable) return InteractionResult.PASS;
        if (!controller.canAccess(player)) {
            player.sendOverlayMessage(Component.translatable("message.rematter.private_machine"));
            return InteractionResult.FAIL;
        }
        stack.set(ConfigurationCardData.TYPE.get(),
                ConfigurationCardData.fromMonitorTarget(server.dimension(), pos, face, controller.kind().id()));
        player.sendOverlayMessage(Component.translatable("message.rematter.config_card.monitor_target_selected",
                pos.getX(), pos.getY(), pos.getZ()));
        ModSounds.play(server, pos, ModSounds.CONFIG_CARD_READ);
        return InteractionResult.SUCCESS;
    }

    private static boolean allInteractable(ServerLevel server, Player player, java.util.List<BlockPos> positions) {
        for (BlockPos p : positions) {
            if (!server.mayInteract(player, p)) return false;
        }
        return true;
    }

    private static InteractionResult interactMatterMonitor(Player player, ServerLevel server, BlockPos pos, ItemStack stack) {
        if (!(server.getBlockEntity(pos) instanceof MatterMonitorBlockEntity clicked) || clicked.locked()) {
            return InteractionResult.FAIL;
        }
        MatterMonitorBlockEntity master = clicked.findLoadedWallMaster();
        if (master == null || master.locked() || !server.mayInteract(player, master.getBlockPos())) {
            return InteractionResult.FAIL;
        }
        UUID existingOwner = master.owner();
        if (!master.canAccess(player) || !master.stillValid(player)) {
            if (existingOwner != null) master.interact(player);
            return InteractionResult.FAIL;
        }
        UUID plannedOwner = existingOwner != null ? existingOwner
                : (!(player instanceof FakePlayer) && !player.isSpectator() ? player.getUUID() : null);
        if (player.isShiftKeyDown()) {
            // Validate access, reach, and spawn protection on BOTH old unowned wall tiles AND the post-claim component before claiming (P2-03).
            if (existingOwner == null) {
                if (!allInteractable(server, player, master.wallPositions())) return InteractionResult.FAIL;
                var predictedForCopy = MatterMonitorWall.previewWallAfterPaste(
                        server, clicked, master, clicked.wallLinked(), plannedOwner, master.securityMode(), false);
                if (!server.mayInteract(player, predictedForCopy.masterPos())
                        || !allInteractable(server, player, predictedForCopy.positions())
                        || !allInteractable(server, player, predictedForCopy.affectedComponent())) {
                    return InteractionResult.FAIL;
                }
            }
            if (!master.interact(player) || !master.stillValid(player)) return InteractionResult.FAIL;
            master = clicked.findLoadedWallMaster();
            if (master == null || master.locked() || !server.mayInteract(player, master.getBlockPos())) {
                return InteractionResult.FAIL;
            }
            var remoteDim = master.remoteTargetPos() != null ? server.dimension() : null;
            var setup = new ConfigurationCardData.MatterMonitorSetup(
                    master.displayMode(), master.target(), master.thresholdMode(),
                    master.warnThreshold(), master.critThreshold(), master.securityMode(),
                    clicked.wallLinked(), master.showBar(), master.redstoneAlarm(),
                    master.storageFilter(), master.storageSlot(), master.watchlist(),
                    remoteDim, master.remoteTargetPos(), master.remoteTargetFace(), master.remoteTargetLabel(),
                    master.options());
            stack.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromMatterMonitor(setup));
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.copied", master.getDisplayName()));
            ModSounds.play(server, pos, ModSounds.CONFIG_CARD_READ);
            return InteractionResult.SUCCESS;
        }
        var data = stack.get(ConfigurationCardData.TYPE.get());
        var monitorTarget = data == null ? null : data.monitorTarget().orElse(null);
        if (monitorTarget != null) {
            if (!monitorTarget.dimension().equals(server.dimension())) {
                player.sendOverlayMessage(Component.translatable("message.rematter.config_card.monitor_target_dimension"));
                return InteractionResult.FAIL;
            }
            // Preview post-claim wall & component so claiming an unowned wall validates BOTH old claimed tiles AND new merged tiles (P2-03 / P2-04).
            if (existingOwner == null && !allInteractable(server, player, master.wallPositions())) {
                return InteractionResult.FAIL;
            }
            var predictedForTarget = MatterMonitorWall.previewWallAfterPaste(
                    server, clicked, master, clicked.wallLinked(), plannedOwner, master.securityMode(), false);
            if (!server.mayInteract(player, predictedForTarget.masterPos())
                    || !allInteractable(server, player, predictedForTarget.positions())
                    || !allInteractable(server, player, predictedForTarget.affectedComponent())) {
                return InteractionResult.FAIL;
            }
            if (predictedForTarget.masterPos().distSqr(monitorTarget.pos())
                    > (long) MatterMonitorBlockEntity.MAX_REMOTE_RANGE * MatterMonitorBlockEntity.MAX_REMOTE_RANGE) {
                player.sendOverlayMessage(Component.translatable("message.rematter.config_card.monitor_target_range",
                        MatterMonitorBlockEntity.MAX_REMOTE_RANGE));
                return InteractionResult.FAIL;
            }
            // Validate remote target ONCE before claiming ownership or mutating state (P2-04).
            var targetCheck = master.checkRemoteTargetAt(
                    server, player, predictedForTarget.masterPos(), predictedForTarget.positions(),
                    plannedOwner, master.securityMode(), monitorTarget.pos(), monitorTarget.face());
            if (!targetCheck.valid()) {
                player.sendOverlayMessage(Component.translatable("message.rematter.config_card.monitor_target_invalid"));
                return InteractionResult.FAIL;
            }
            if (!master.interact(player) || !master.stillValid(player)) return InteractionResult.FAIL;
            MatterMonitorBlockEntity resolvedMaster = clicked.findLoadedWallMaster();
            if (resolvedMaster == null || resolvedMaster.locked()
                    || !server.mayInteract(player, resolvedMaster.getBlockPos())) {
                return InteractionResult.FAIL;
            }
            resolvedMaster.applyValidatedRemoteTarget(
                    monitorTarget.pos(), monitorTarget.face(), monitorTarget.label(), targetCheck.blockId(), true);
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.monitor_target_bound",
                    monitorTarget.pos().getX(), monitorTarget.pos().getY(), monitorTarget.pos().getZ(), resolvedMaster.getDisplayName()));
            ModSounds.play(server, pos, ModSounds.CONFIG_CARD_WRITE);
            return InteractionResult.SUCCESS;
        }

        var setup = data == null ? null : data.matterMonitorSetup().orElse(null);
        if (setup == null) {
            player.sendOverlayMessage(Component.translatable(data == null
                    ? "message.rematter.config_card.empty_hint" : "message.rematter.config_card.incompatible"));
            return InteractionResult.FAIL;
        }
        if (!requireNonZeroMask(player, data, "matter_monitor")) return InteractionResult.FAIL;
        int mask = data.applyMask();
        if (isDeniedSecurityOnlyPaste(player, mask, "matter_monitor", setup.securityMode(), existingOwner)) {
            return InteractionResult.FAIL;
        }
        boolean changeLink = (mask & ConfigurationCardData.MASK_MODE) != 0 && clicked.wallLinked() != setup.wallLinked();
        boolean plannedLinked = (mask & ConfigurationCardData.MASK_MODE) != 0 ? setup.wallLinked() : clicked.wallLinked();
        boolean detachingToSolo = changeLink && !setup.wallLinked();
        MatterMonitorBlockEntity gridTarget = (!plannedLinked || !clicked.wallLinked()) ? clicked : master;
        int plannedGridW = (mask & ConfigurationCardData.MASK_MODE) != 0
                ? setup.options().gridWidth() : gridTarget.options().gridWidth();
        int plannedGridH = (mask & ConfigurationCardData.MASK_MODE) != 0
                ? setup.options().gridHeight() : gridTarget.options().gridHeight();
        boolean changeGrid = (mask & ConfigurationCardData.MASK_MODE) != 0
                && (gridTarget.options().gridWidth() != plannedGridW || gridTarget.options().gridHeight() != plannedGridH);
        boolean changeSecurity = (mask & ConfigurationCardData.MASK_SECURITY) != 0 && setup.securityMode() != null
                && canChangeSecurityViaCard(player, existingOwner);
        SecurityMode plannedSecurity = changeSecurity ? setup.securityMode() : master.securityMode();
        // Preview the exact final wall master & footprint BEFORE mutating or claiming ownership (P2-03 / P2-04).
        var predictedWall = MatterMonitorWall.previewWallAfterPaste(
                server, clicked, master, plannedLinked, plannedOwner, plannedSecurity,
                changeSecurity && !detachingToSolo, plannedGridW, plannedGridH, changeGrid);
        // Reject any paste whose old wall, predicted wall, master, or repartitioned component touches a protected area (e.g. spawn protection boundary).
        if (!server.mayInteract(player, predictedWall.masterPos())
                || !allInteractable(server, player, predictedWall.positions())
                || !allInteractable(server, player, predictedWall.affectedComponent())
                || !allInteractable(server, player, master.wallPositions())) {
            return InteractionResult.FAIL;
        }

        boolean pasteRemote = (mask & ConfigurationCardData.MASK_FILTER) != 0 && setup.remotePos() != null;
        MatterMonitorBlockEntity.RemoteTargetCheck remoteCheck = MatterMonitorBlockEntity.RemoteTargetCheck.INVALID;
        if (pasteRemote) {
            if (setup.remoteDimension() == null || !setup.remoteDimension().equals(server.dimension())) {
                player.sendOverlayMessage(Component.translatable("message.rematter.config_card.monitor_target_dimension"));
                return InteractionResult.FAIL;
            }
            if (predictedWall.masterPos().distSqr(setup.remotePos())
                    > (long) MatterMonitorBlockEntity.MAX_REMOTE_RANGE * MatterMonitorBlockEntity.MAX_REMOTE_RANGE) {
                player.sendOverlayMessage(Component.translatable("message.rematter.config_card.monitor_target_range",
                        MatterMonitorBlockEntity.MAX_REMOTE_RANGE));
                return InteractionResult.FAIL;
            }
            remoteCheck = master.checkRemoteTargetAt(
                    server, player, predictedWall.masterPos(), predictedWall.positions(),
                    plannedOwner, plannedSecurity, setup.remotePos(), setup.remoteFace());
            if (!remoteCheck.valid()) {
                player.sendOverlayMessage(Component.translatable("message.rematter.config_card.monitor_target_invalid"));
                return InteractionResult.FAIL;
            }
        }

        // Snapshot baseline config from the pre-mutation master (so Solo detach or link-merge preserves masked fields cleanly).
        var priorWallPositions = master.wallPositions();
        var baseMode = master.displayMode();
        boolean baseShowBar = master.showBar();
        var baseTarget = master.target();
        var baseFilter = master.storageFilter();
        int baseSlot = master.storageSlot();
        var baseWatchlist = master.watchlist();
        boolean baseRedstone = master.redstoneAlarm();
        var baseTMode = master.thresholdMode();
        int baseWarn = master.warnThreshold();
        int baseCrit = master.critThreshold();
        var baseOptions = master.options();

        // All validations succeeded: claim ownership without premature wall-merge, then apply detach/security/grid/link in exact preview order.
        boolean claimedNow = false;
        if (existingOwner == null) {
            master.claimUnownedBeforeCardApply(player);
            claimedNow = master.owner() != null;
            if (!master.canAccess(player) || !master.stillValid(player)) return InteractionResult.FAIL;
        } else {
            if (!master.interact(player) || !master.stillValid(player)) return InteractionResult.FAIL;
        }
        MatterMonitorBlockEntity finalMaster;
        if (detachingToSolo) {
            clicked.setWallLinked(false);
            finalMaster = clicked.findLoadedWallMaster();
            if (finalMaster == null || finalMaster.locked()
                    || !server.mayInteract(player, finalMaster.getBlockPos())) {
                return InteractionResult.FAIL;
            }
            if (changeSecurity) {
                finalMaster.setSecurityMode(player, setup.securityMode());
                finalMaster = clicked.findLoadedWallMaster();
                if (finalMaster == null || finalMaster.locked()) return InteractionResult.FAIL;
            }
        } else {
            // Apply grid hint BEFORE security/linking so any recomputation already enforces the target WxH cap.
            if (changeGrid) {
                gridTarget.setGridHintBeforeRecompute(plannedGridW, plannedGridH);
            }
            if (changeSecurity) {
                MatterMonitorBlockEntity secMaster = clicked.findLoadedWallMaster();
                if (secMaster == null || secMaster.locked()) return InteractionResult.FAIL;
                secMaster.setSecurityMode(player, setup.securityMode());
            }
            if (changeLink) {
                clicked.setWallLinked(setup.wallLinked());
            } else if ((claimedNow || changeGrid) && clicked.wallLinked()
                    && gridTarget.getBlockState().getBlock() instanceof MatterMonitorBlock block) {
                Direction facing = gridTarget.getBlockState().getValue(MatterMonitorBlock.FACING);
                MatterMonitorWall.recomputeAround(server, gridTarget.getBlockPos(), facing);
                for (BlockPos p : priorWallPositions) {
                    MatterMonitorBlock.notifyLoadedAlarmNeighbors(server, p, facing, block);
                }
            }
            finalMaster = gridTarget.findLoadedWallMaster();
            if (finalMaster == null || finalMaster.locked()
                    || !server.mayInteract(player, finalMaster.getBlockPos())) {
                return InteractionResult.FAIL;
            }
        }
        var nextMode = (mask & ConfigurationCardData.MASK_MODE) != 0 ? setup.displayMode() : baseMode;
        boolean nextShowBar = (mask & ConfigurationCardData.MASK_MODE) != 0 ? setup.showBar() : baseShowBar;
        var nextTarget = (mask & ConfigurationCardData.MASK_FILTER) != 0 ? setup.target() : baseTarget;
        var nextFilter = (mask & ConfigurationCardData.MASK_FILTER) != 0 ? setup.storageFilter() : baseFilter;
        int nextSlot = (mask & ConfigurationCardData.MASK_FILTER) != 0 ? setup.storageSlot() : baseSlot;
        var nextWatchlist = (mask & ConfigurationCardData.MASK_FILTER) != 0 ? setup.watchlist() : baseWatchlist;
        boolean nextRedstone = (mask & ConfigurationCardData.MASK_REDSTONE) != 0 ? setup.redstoneAlarm() : baseRedstone;
        var nextTMode = (mask & ConfigurationCardData.MASK_THRESHOLDS) != 0 ? setup.thresholdMode() : baseTMode;
        int nextWarn = (mask & ConfigurationCardData.MASK_THRESHOLDS) != 0 ? setup.warnThreshold() : baseWarn;
        int nextCrit = (mask & ConfigurationCardData.MASK_THRESHOLDS) != 0 ? setup.critThreshold() : baseCrit;
        boolean maskMode = (mask & ConfigurationCardData.MASK_MODE) != 0;
        boolean maskRedstone = (mask & ConfigurationCardData.MASK_REDSTONE) != 0;
        boolean maskThresholds = (mask & ConfigurationCardData.MASK_THRESHOLDS) != 0;
        var srcOpt = setup.options();
        var nextOptions = new MatterMonitorOptions(
                maskMode ? srcOpt.showHeader() : baseOptions.showHeader(),
                maskMode ? srcOpt.accentTheme() : baseOptions.accentTheme(),
                maskMode ? srcOpt.valueFormat() : baseOptions.valueFormat(),
                maskMode ? srcOpt.showTrend() : baseOptions.showTrend(),
                maskMode ? srcOpt.textDensity() : baseOptions.textDensity(),
                maskMode ? srcOpt.showGraph() : baseOptions.showGraph(),
                maskMode ? srcOpt.graphScale() : baseOptions.graphScale(),
                maskMode ? srcOpt.graphWindow() : baseOptions.graphWindow(),
                maskMode ? srcOpt.gridWidth() : baseOptions.gridWidth(),
                maskMode ? srcOpt.gridHeight() : baseOptions.gridHeight(),
                maskMode ? srcOpt.lockInWorldCycle() : baseOptions.lockInWorldCycle(),
                maskMode ? srcOpt.listSort() : baseOptions.listSort(),
                maskMode ? srcOpt.maxListRows() : baseOptions.maxListRows(),
                maskRedstone ? srcOpt.redstoneRule() : baseOptions.redstoneRule(),
                maskThresholds ? srcOpt.alertPulse() : baseOptions.alertPulse());
        // If clearing/changing grid on gridTarget caused an adjacent explicitly-sized master to absorb it,
        // preserve that master's own grid dimensions so geometry and stored grid never diverge (P2-1).
        if (finalMaster != gridTarget) {
            nextOptions = nextOptions.withGrid(finalMaster.options().gridWidth(), finalMaster.options().gridHeight());
        }
        boolean applyRemoteOverride = (mask & ConfigurationCardData.MASK_FILTER) != 0;
        if ((mask & (ConfigurationCardData.MASK_MODE | ConfigurationCardData.MASK_FILTER
                | ConfigurationCardData.MASK_REDSTONE | ConfigurationCardData.MASK_THRESHOLDS)) != 0) {
            finalMaster.applyCardPaste(nextMode, nextTarget, nextTMode, nextWarn, nextCrit,
                    nextShowBar, nextRedstone, nextFilter, nextSlot, nextWatchlist, nextOptions,
                    applyRemoteOverride, pasteRemote ? setup.remotePos() : null, setup.remoteFace(),
                    pasteRemote ? setup.remoteLabel() : "",
                    pasteRemote ? remoteCheck.blockId() : null);
        }
        player.sendOverlayMessage(Component.translatable("message.rematter.config_card.pasted", finalMaster.getDisplayName()));
        ModSounds.play(server, pos, ModSounds.CONFIG_CARD_WRITE);
        return InteractionResult.SUCCESS;
    }

    private static InteractionResult interactLink(Player player, ServerLevel server, BlockPos pos, ItemStack stack) {
        if (!(server.getBlockEntity(pos) instanceof EntangledLinkBlockEntity link)) return InteractionResult.FAIL;
        if (!link.canAccess(player)) {
            player.sendOverlayMessage(Component.translatable("message.rematter.private_machine"));
            return InteractionResult.FAIL;
        }
        if (player.isShiftKeyDown()) {
            stack.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromLink(server.dimension(), pos));
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.link_selected",
                    pos.getX(), pos.getY(), pos.getZ()));
            ModSounds.play(server, pos, ModSounds.CONFIG_CARD_READ);
            return InteractionResult.SUCCESS;
        }
        var data = stack.get(ConfigurationCardData.TYPE.get());
        var origin = data == null ? null : data.linkOrigin().orElse(null);
        if (origin == null) {
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.empty_hint"));
            return InteractionResult.FAIL;
        }
        if (origin.dimensional()) {
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.incompatible"));
            return InteractionResult.FAIL;
        }
        if (!origin.dimension().equals(server.dimension())) {
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.link_dimension"));
            return InteractionResult.FAIL;
        }
        if (origin.pos().equals(pos)) {
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.link_same"));
            return InteractionResult.FAIL;
        }
        if (!EntangledLinks.withinRange(origin.pos(), pos)) {
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.link_out_of_range", EntangledLinks.MAX_DISTANCE));
            return InteractionResult.FAIL;
        }
        if (EntangledLinks.loaded(server, origin.pos()).isEmpty()) {
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.link_unloaded"));
            return InteractionResult.FAIL;
        }
        if (!EntangledLinks.pair(server, origin.pos(), pos, player)) {
            player.sendOverlayMessage(Component.translatable("message.rematter.private_machine"));
            return InteractionResult.FAIL;
        }
        MatterCableBlock.refreshLoadedAround(server, origin.pos());
        MatterCableBlock.refreshLoadedAround(server, pos);
        stack.remove(ConfigurationCardData.TYPE.get());
        player.sendOverlayMessage(Component.translatable("message.rematter.config_card.link_paired"));
        ModSounds.play(server, pos, ModSounds.ENTANGLED_PAIR);
        return InteractionResult.SUCCESS;
    }

    private static InteractionResult interactDimensionalLink(Player player, ServerLevel server, BlockPos pos, ItemStack stack) {
        if (!(server.getBlockEntity(pos) instanceof DimensionalEntangledLinkBlockEntity link)) return InteractionResult.FAIL;
        if (!link.canAccess(player)) {
            if (link.owner() != null) link.interact(player);
            else player.sendOverlayMessage(Component.translatable("message.rematter.private_machine"));
            return InteractionResult.FAIL;
        }
        if (player.isShiftKeyDown()) {
            if (!link.interact(player)) return InteractionResult.FAIL;
            stack.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromDimensionalLink(server.dimension(), pos));
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.dimensional_link_selected",
                    server.dimension().identifier().toString(), pos.getX(), pos.getY(), pos.getZ()));
            ModSounds.play(server, pos, ModSounds.CONFIG_CARD_READ);
            return InteractionResult.SUCCESS;
        }
        var data = stack.get(ConfigurationCardData.TYPE.get());
        var origin = data == null ? null : data.linkOrigin().orElse(null);
        if (origin == null) {
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.empty_hint"));
            return InteractionResult.FAIL;
        }
        if (!origin.dimensional()) {
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.incompatible"));
            return InteractionResult.FAIL;
        }
        if (origin.dimension().equals(server.dimension()) && origin.pos().equals(pos)) {
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.link_same"));
            return InteractionResult.FAIL;
        }
        ServerLevel originLevel = server.getServer().getLevel(origin.dimension());
        var originLink = originLevel == null ? null : EntangledLinks.loadedDimensional(originLevel, origin.pos()).orElse(null);
        if (originLink == null) {
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.link_unloaded"));
            return InteractionResult.FAIL;
        }
        if (!originLink.canAccess(player)) {
            player.sendOverlayMessage(Component.translatable("message.rematter.private_machine"));
            return InteractionResult.FAIL;
        }
        UUID projectedOwner = link.owner() != null
                ? link.owner()
                : (!(player instanceof FakePlayer) && !player.isSpectator() ? player.getUUID() : null);
        if (!MachineAccess.canConnect(originLevel, originLink.owner(), originLink.securityMode(), projectedOwner, link.securityMode())) {
            player.sendOverlayMessage(Component.translatable("message.rematter.private_machine"));
            return InteractionResult.FAIL;
        }
        if (!link.interact(player)) return InteractionResult.FAIL;
        if (!EntangledLinks.pairDimensional(originLevel, origin.pos(), server, pos, player)) {
            player.sendOverlayMessage(Component.translatable("message.rematter.private_machine"));
            return InteractionResult.FAIL;
        }
        stack.remove(ConfigurationCardData.TYPE.get());
        player.sendOverlayMessage(Component.translatable("message.rematter.config_card.dimensional_link_paired"));
        ModSounds.play(server, pos, ModSounds.ENTANGLED_PAIR);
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

    private static InteractionResult interactEnergyCube(Player player, ServerLevel server, BlockPos pos, ItemStack stack) {
        if (!(server.getBlockEntity(pos) instanceof EnergyCubeBlockEntity cube) || cube.locked()) {
            return InteractionResult.FAIL;
        }
        if (player.isShiftKeyDown()) {
            if (!cube.interact(player) || !cube.stillValid(player)) return InteractionResult.FAIL;
            var setup = new ConfigurationCardData.EnergyCubeSetup(cube.tier(), cube.packedSideModes(), cube.securityMode());
            stack.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromEnergyCube(setup, ConfigurationCardData.MASK_ALL));
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.copied", cube.getDisplayName()));
            ModSounds.play(server, pos, ModSounds.CONFIG_CARD_READ);
            return InteractionResult.SUCCESS;
        }
        UUID existingOwner = cube.owner();
        if (!cube.canAccess(player) || !cube.stillValid(player)) {
            if (existingOwner != null) cube.interact(player);
            return InteractionResult.FAIL;
        }
        var data = stack.get(ConfigurationCardData.TYPE.get());
        var setup = data == null ? null : data.energyCubeSetup().orElse(null);
        if (setup == null) {
            player.sendOverlayMessage(Component.translatable(data == null
                    ? "message.rematter.config_card.empty_hint" : "message.rematter.config_card.incompatible"));
            return InteractionResult.FAIL;
        }
        if (!requireNonZeroMask(player, data, "energy_cube")) return InteractionResult.FAIL;
        int mask = data.applyMask();
        if (isDeniedSecurityOnlyPaste(player, mask, "energy_cube", setup.securityMode(), existingOwner)) {
            return InteractionResult.FAIL;
        }
        if ((mask & ConfigurationCardData.MASK_SIDES) != 0
                && !dev.latrox.rematter.energy.EnergyCubeData.validModes(setup.packedSideModes())) {
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.incompatible"));
            return InteractionResult.FAIL;
        }
        if (!cube.interact(player) || !cube.stillValid(player)) return InteractionResult.FAIL;
        if ((mask & ConfigurationCardData.MASK_SIDES) != 0) {
            if (!cube.applyCopiedSides(player, setup.packedSideModes())) return InteractionResult.FAIL;
        }
        if ((mask & ConfigurationCardData.MASK_SECURITY) != 0 && setup.securityMode() != null
                && canChangeSecurityViaCard(player, existingOwner)) {
            cube.setSecurityMode(player, setup.securityMode());
        }
        player.sendOverlayMessage(Component.translatable("message.rematter.config_card.pasted", cube.getDisplayName()));
        ModSounds.play(server, pos, ModSounds.CONFIG_CARD_WRITE);
        return InteractionResult.SUCCESS;
    }
}
