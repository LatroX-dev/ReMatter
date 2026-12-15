package dev.latrox.rematter.content;

import dev.latrox.rematter.energy.EnergyCubeBlockEntity;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import static dev.latrox.rematter.content.ConfigurationCardInteractions.canChangeSecurityViaCard;
import static dev.latrox.rematter.content.ConfigurationCardInteractions.isDeniedSecurityOnlyPaste;
import static dev.latrox.rematter.content.ConfigurationCardInteractions.requireNonZeroMask;

/** Copies and applies card settings for individual storage, transport and control devices. */
final class DeviceCardInteractions {
    private DeviceCardInteractions() {}

    static InteractionResult interactLevelEmitter(Player player, ServerLevel server, BlockPos pos, ItemStack stack) {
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

    static InteractionResult interactPressurizedTank(Player player, ServerLevel server, BlockPos pos, ItemStack stack) {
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

    static InteractionResult interactPipeValve(Player player, ServerLevel server, BlockPos pos, ItemStack stack) {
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

    static InteractionResult interactStorageBin(Player player, ServerLevel server, BlockPos pos, ItemStack stack) {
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

    static InteractionResult interactFluidPump(Player player, ServerLevel server, BlockPos pos, ItemStack stack) {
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

    static InteractionResult interactChargingPad(Player player, ServerLevel server, BlockPos pos, ItemStack stack) {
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

    static InteractionResult interactMatterVoid(Player player, ServerLevel server, BlockPos pos, ItemStack stack) {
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

    static InteractionResult interactTransportPipe(Player player, ServerLevel server, BlockPos pos,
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

    static InteractionResult interactEnergyCube(Player player, ServerLevel server, BlockPos pos, ItemStack stack) {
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
