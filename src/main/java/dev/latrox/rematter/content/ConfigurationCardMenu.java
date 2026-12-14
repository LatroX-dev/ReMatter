package dev.latrox.rematter.content;

import dev.latrox.rematter.energy.EnergyCubeSideMode;
import dev.latrox.rematter.network.ConfigurationCardPayload;
import java.util.Objects;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jspecify.annotations.Nullable;

/**
 * Server-authoritative editor menu for a held {@link ConfigurationCardItem}.
 * Locks strictly to the player's opened hand/hotbar slot so card mutations can never target another stack.
 */
@org.anti_ad.mc.ipn.api.IPNIgnore
@org.anti_ad.mc.ipn.api.IPNPlayerSideOnly
public final class ConfigurationCardMenu extends AbstractContainerMenu {
    private static final int[] VALVE_RATE_PRESETS = {0, 100, 1_000, 8_000, 64_000, 512_000};
    private static final RedstoneMode[] SIMPLE_REDSTONE = {RedstoneMode.IGNORED, RedstoneMode.HIGH, RedstoneMode.LOW};

    private static RedstoneMode stepSimpleRedstone(RedstoneMode cur, boolean forward) {
        int idx = 0;
        for (int i = 0; i < SIMPLE_REDSTONE.length; i++) {
            if (SIMPLE_REDSTONE[i] == cur) { idx = i; break; }
        }
        return SIMPLE_REDSTONE[Math.floorMod(idx + (forward ? 1 : -1), SIMPLE_REDSTONE.length)];
    }

    private static int stepPortList(int packed, MachinePortMode.Side targetSide,
                                    java.util.List<MachinePortMode> allowed, boolean forward) {
        return PortSides.pack(side -> {
            MachinePortMode cur = PortSides.unpack(packed, side);
            if (side != targetSide) return cur;
            int idx = allowed.indexOf(cur);
            if (idx < 0) idx = 0;
            return allowed.get(Math.floorMod(idx + (forward ? 1 : -1), allowed.size()));
        });
    }

    private final Player player;
    private final int lockedInventorySlot;
    private final @Nullable InteractionHand openedHand;
    private final @Nullable ItemStack openedStack;
    private @Nullable ConfigurationCardData clientData;
    private @Nullable ConfigurationCardData lastSentData;
    private boolean initialSent;

    public ConfigurationCardMenu(int id, Inventory playerInventory, RegistryFriendlyByteBuf buf) {
        super(ModContent.CONFIGURATION_CARD_MENU.get(), id);
        this.player = playerInventory.player;
        this.lockedInventorySlot = buf.readVarInt();
        this.openedHand = null;
        this.openedStack = null;
        this.clientData = buf.readBoolean() ? ConfigurationCardData.STREAM_CODEC.decode(buf) : null;
    }

    public ConfigurationCardMenu(int id, Inventory playerInventory, InteractionHand openedHand, ItemStack openedStack) {
        super(ModContent.CONFIGURATION_CARD_MENU.get(), id);
        this.player = playerInventory.player;
        this.openedHand = Objects.requireNonNull(openedHand);
        this.openedStack = Objects.requireNonNull(openedStack);
        this.lockedInventorySlot = openedHand == InteractionHand.OFF_HAND
                ? Inventory.SLOT_OFFHAND
                : playerInventory.getSelectedSlot();
    }

    public static void writeInit(RegistryFriendlyByteBuf buf, int lockedInventorySlot, @Nullable ConfigurationCardData data) {
        ConfigurationCardData safe = data == null ? null : data.sanitizedForMenu();
        buf.writeVarInt(lockedInventorySlot);
        buf.writeBoolean(safe != null);
        if (safe != null) ConfigurationCardData.STREAM_CODEC.encode(buf, safe);
    }

    public int lockedInventorySlot() { return lockedInventorySlot; }

    public @Nullable ConfigurationCardData cardData() {
        if (player.level().isClientSide()) return clientData;
        ItemStack stack = heldCardStack();
        if (stack.isEmpty()) return null;
        var raw = stack.get(ConfigurationCardData.TYPE.get());
        return raw == null ? null : raw.sanitizedForMenu();
    }

    public void acceptSync(@Nullable ConfigurationCardData data) {
        this.clientData = data;
    }

    private ItemStack heldCardStack() {
        if (openedHand == null || openedStack == null) return ItemStack.EMPTY;
        var inv = player.getInventory();
        if (openedHand == InteractionHand.MAIN_HAND && inv.getSelectedSlot() != lockedInventorySlot) {
            return ItemStack.EMPTY;
        }
        ItemStack current = player.getItemInHand(openedHand);
        if (current != openedStack) return ItemStack.EMPTY;
        return !current.isEmpty() && current.getCount() == 1 && current.getItem() instanceof ConfigurationCardItem
                ? current : ItemStack.EMPTY;
    }

    private void writeCardData(ItemStack stack, @Nullable ConfigurationCardData next) {
        if (next == null) stack.remove(ConfigurationCardData.TYPE.get());
        else stack.set(ConfigurationCardData.TYPE.get(), next);
        player.getInventory().setChanged();
    }

    public boolean handleAction(ServerPlayer user, ConfigurationCardPayload.Action action, int arg) {
        if (user != player || user.containerMenu != this || user.isSpectator() || !stillValid(user)) return false;
        ItemStack stack = heldCardStack();
        if (stack.isEmpty()) return false;
        var data = stack.get(ConfigurationCardData.TYPE.get());

        if (action == ConfigurationCardPayload.Action.CLEAR_CARD) {
            if (data == null) return false;
            writeCardData(stack, null);
            ModSounds.play(user.level(), user.blockPosition(), ModSounds.CONFIG_CARD_CLEAR);
            pushSyncNow(user);
            return true;
        }
        if (data == null) return false;
        ConfigurationCardData safeData = data.sanitizedForMenu();
        if (safeData == null) return false;

        ConfigurationCardData next = switch (action) {
            case TOGGLE_MASK_BIT -> {
                if (arg < 0 || arg > 5) yield null;
                int bit = 1 << arg;
                if ((ConfigurationCardData.applicableMaskForKind(safeData.kind()) & bit) == 0) yield null;
                yield safeData.withApplyMask(safeData.applyMask() ^ bit);
            }
            case RESET_MASK -> ConfigurationCardData.applicableMaskForKind(safeData.kind()) == 0
                    ? null : safeData.withApplyMask(ConfigurationCardData.MASK_ALL);
            case CYCLE_SECURITY -> cycleSecurity(safeData, arg >= 0);
            case CYCLE_REDSTONE -> cycleRedstone(safeData, arg >= 0);
            case CYCLE_MODE -> cycleMode(safeData, arg >= 0);
            case TOGGLE_SECONDARY -> toggleSecondary(safeData, arg >= 0);
            case TOGGLE_TERTIARY -> toggleTertiary(safeData, arg >= 0);
            case TOGGLE_QUATERNARY -> toggleQuaternary(safeData, arg >= 0);
            case STEP_SIDE -> stepSide(safeData, arg);
            case CLEAR_CARD -> null;
        };
        if (next == null || next.equals(data)) return false;
        writeCardData(stack, next);
        ModSounds.play(user.level(), user.blockPosition(), ModSounds.PORT_CYCLE);
        pushSyncNow(user);
        return true;
    }

    private static SecurityMode stepSecurity(@Nullable SecurityMode cur, boolean forward) {
        SecurityMode base = cur == null ? SecurityMode.PUBLIC : cur;
        return forward ? base.next() : base.previous();
    }

    private static @Nullable ConfigurationCardData cycleSecurity(ConfigurationCardData data, boolean forward) {
        int mask = data.applyMask();
        return switch (data.kind()) {
            case "machine" -> data.machineSetup().map(s -> ConfigurationCardData.fromMachine(
                    new ConfigurationCardData.MachineSetup(
                            s.sourceKind(), s.packedPorts(), s.redstoneMode(), s.running(), s.repeat(),
                            s.automation(), s.networkJobs(), s.selection(), s.settings(), s.soundLevel(),
                            s.blueprint(), s.structurePreview(), s.autoEject(), s.leachingMode(),
                            stepSecurity(s.securityMode(), forward)), mask)).orElse(null);
            case "energy_cube" -> data.energyCubeSetup().map(s -> ConfigurationCardData.fromEnergyCube(
                    new ConfigurationCardData.EnergyCubeSetup(s.sourceTier(), s.packedSideModes(),
                            stepSecurity(s.securityMode(), forward)), mask)).orElse(null);
            case "level_emitter" -> data.levelEmitterSetup().map(s -> ConfigurationCardData.fromLevelEmitter(
                    new ConfigurationCardData.EmitterSetup(s.sensorMode(), s.target(), s.resourceFilter(), s.threshold(),
                            s.emitWhenBelow(), s.hysteresisEnabled(), s.resetThreshold(),
                            stepSecurity(s.securityMode(), forward)), mask)).orElse(null);
            case "pressurized_tank" -> data.pressurizedTankSetup().map(s -> ConfigurationCardData.fromPressurizedTank(
                    new ConfigurationCardData.PressurizedTankSetup(s.sourceTier(), s.transferMode(), s.filter(),
                            s.voidExcess(), s.packedPortModes(), stepSecurity(s.securityMode(), forward)), mask)).orElse(null);
            case "pipe_valve" -> data.pipeValveSetup().map(s -> ConfigurationCardData.fromPipeValve(
                    new ConfigurationCardData.PipeValveSetup(s.gateMode(), s.directionMode(), s.rateLimit(),
                            s.filterWhitelist(), s.filterIds(), stepSecurity(s.securityMode(), forward)), mask)).orElse(null);
            case "pipe_connector" -> data.pipeConnectorSetup().map(s -> ConfigurationCardData.fromPipeConnector(
                    new ConfigurationCardData.PipeConnectorSetup(s.medium(), s.sideOverride(), s.distribution(),
                            s.priority(), s.redstoneMode(), s.filterWhitelist(), s.filterIds(),
                            stepSecurity(s.securityMode(), forward)), mask)).orElse(null);
            case "storage_bin" -> data.storageBinSetup().map(s -> ConfigurationCardData.fromStorageBin(
                    new ConfigurationCardData.StorageBinSetup(s.sourceTier(), s.voidOverflow(), s.packedSideModes(),
                            s.redstoneMode(), s.automation(), stepSecurity(s.securityMode(), forward)), mask)).orElse(null);
            case "fluid_pump" -> data.fluidPumpSetup().map(s -> ConfigurationCardData.fromFluidPump(
                    new ConfigurationCardData.FluidPumpSetup(s.packedPortModes(), s.redstoneMode(), s.automation(),
                            s.replaceDrainedWithCobble(), s.paused(), stepSecurity(s.securityMode(), forward)), mask)).orElse(null);
            case "charging_pad" -> data.chargingPadSetup().map(s -> ConfigurationCardData.fromChargingPad(
                    new ConfigurationCardData.ChargingPadSetup(s.packedPortModes(), s.redstoneMode(), s.automation(),
                            stepSecurity(s.securityMode(), forward)), mask)).orElse(null);
            case "matter_void" -> data.matterVoidSetup().map(s -> ConfigurationCardData.fromMatterVoid(
                    new ConfigurationCardData.MatterVoidSetup(s.filterWhitelist(), s.filterIds(), s.packedPortModes(),
                            s.redstoneMode(), s.automation(), s.paused(), stepSecurity(s.securityMode(), forward)), mask)).orElse(null);
            case "matter_monitor" -> data.matterMonitorSetup().map(s -> ConfigurationCardData.fromMatterMonitor(
                    new ConfigurationCardData.MatterMonitorSetup(s.displayMode(), s.target(), s.thresholdMode(),
                            s.warnThreshold(), s.critThreshold(), stepSecurity(s.securityMode(), forward),
                            s.wallLinked(), s.showBar(), s.redstoneAlarm(), s.storageFilter(), s.storageSlot(),
                            s.watchlist(), s.remoteDimension(), s.remotePos(), s.remoteFace(), s.remoteLabel(), s.options()), mask)).orElse(null);
            default -> null;
        };
    }

    private static @Nullable ConfigurationCardData cycleRedstone(ConfigurationCardData data, boolean forward) {
        int mask = data.applyMask();
        return switch (data.kind()) {
            case "machine" -> data.machineSetup().map(s -> {
                var all = RedstoneMode.values();
                var next = all[Math.floorMod(s.redstoneMode().ordinal() + (forward ? 1 : -1), all.length)];
                return ConfigurationCardData.fromMachine(new ConfigurationCardData.MachineSetup(
                        s.sourceKind(), s.packedPorts(), next, s.running(), s.repeat(),
                        s.automation(), s.networkJobs(), s.selection(), s.settings(), s.soundLevel(),
                        s.blueprint(), s.structurePreview(), s.autoEject(), s.leachingMode(), s.securityMode()), mask);
            }).orElse(null);
            case "pipe_valve" -> data.pipeValveSetup().map(s -> {
                var all = PipeValveBlockEntity.GateMode.values();
                var next = all[Math.floorMod(s.gateMode().ordinal() + (forward ? 1 : -1), all.length)];
                return ConfigurationCardData.fromPipeValve(new ConfigurationCardData.PipeValveSetup(
                        next, s.directionMode(), s.rateLimit(), s.filterWhitelist(), s.filterIds(), s.securityMode()), mask);
            }).orElse(null);
            case "pipe_connector" -> data.pipeConnectorSetup().map(s -> ConfigurationCardData.fromPipeConnector(
                    new ConfigurationCardData.PipeConnectorSetup(s.medium(), s.sideOverride(), s.distribution(),
                            s.priority(), stepSimpleRedstone(s.redstoneMode(), forward), s.filterWhitelist(),
                            s.filterIds(), s.securityMode()), mask)).orElse(null);
            case "storage_bin" -> data.storageBinSetup().map(s -> ConfigurationCardData.fromStorageBin(
                    new ConfigurationCardData.StorageBinSetup(s.sourceTier(), s.voidOverflow(), s.packedSideModes(),
                            stepSimpleRedstone(s.redstoneMode(), forward), s.automation(), s.securityMode()), mask)).orElse(null);
            case "fluid_pump" -> data.fluidPumpSetup().map(s -> ConfigurationCardData.fromFluidPump(
                    new ConfigurationCardData.FluidPumpSetup(s.packedPortModes(), stepSimpleRedstone(s.redstoneMode(), forward),
                            s.automation(), s.replaceDrainedWithCobble(), s.paused(), s.securityMode()), mask)).orElse(null);
            case "charging_pad" -> data.chargingPadSetup().map(s -> ConfigurationCardData.fromChargingPad(
                    new ConfigurationCardData.ChargingPadSetup(s.packedPortModes(), stepSimpleRedstone(s.redstoneMode(), forward),
                            s.automation(), s.securityMode()), mask)).orElse(null);
            case "matter_void" -> data.matterVoidSetup().map(s -> ConfigurationCardData.fromMatterVoid(
                    new ConfigurationCardData.MatterVoidSetup(s.filterWhitelist(), s.filterIds(), s.packedPortModes(),
                            stepSimpleRedstone(s.redstoneMode(), forward), s.automation(), s.paused(), s.securityMode()), mask)).orElse(null);
            case "level_emitter" -> data.levelEmitterSetup().map(s -> ConfigurationCardData.fromLevelEmitter(
                    new ConfigurationCardData.EmitterSetup(s.sensorMode(), s.target(), s.resourceFilter(), s.threshold(),
                            s.emitWhenBelow(), !s.hysteresisEnabled(), s.resetThreshold(), s.securityMode()), mask)).orElse(null);
            case "matter_monitor" -> data.matterMonitorSetup().map(s -> ConfigurationCardData.fromMatterMonitor(
                    new ConfigurationCardData.MatterMonitorSetup(s.displayMode(), s.target(), s.thresholdMode(),
                            s.warnThreshold(), s.critThreshold(), s.securityMode(),
                            s.wallLinked(), s.showBar(), !s.redstoneAlarm(), s.storageFilter(), s.storageSlot(),
                            s.watchlist(), s.remoteDimension(), s.remotePos(), s.remoteFace(), s.remoteLabel(), s.options()), mask)).orElse(null);
            default -> null;
        };
    }

    private static @Nullable ConfigurationCardData cycleMode(ConfigurationCardData data, boolean forward) {
        int mask = data.applyMask();
        return switch (data.kind()) {
            case "machine" -> data.machineSetup().map(s -> ConfigurationCardData.fromMachine(
                    new ConfigurationCardData.MachineSetup(
                            s.sourceKind(), s.packedPorts(), s.redstoneMode(), s.running(), s.repeat(),
                            !s.automation(), s.networkJobs(), s.selection(), s.settings(), s.soundLevel(),
                            s.blueprint(), s.structurePreview(), s.autoEject(), s.leachingMode(), s.securityMode()), mask)).orElse(null);
            case "pressurized_tank" -> data.pressurizedTankSetup().map(s -> {
                var all = ChemicalTankBlockEntity.TransferMode.values();
                var next = all[Math.floorMod(s.transferMode().ordinal() + (forward ? 1 : -1), all.length)];
                return ConfigurationCardData.fromPressurizedTank(new ConfigurationCardData.PressurizedTankSetup(
                        s.sourceTier(), next, s.filter(), s.voidExcess(), s.packedPortModes(), s.securityMode()), mask);
            }).orElse(null);
            case "pipe_valve" -> data.pipeValveSetup().map(s -> ConfigurationCardData.fromPipeValve(
                    new ConfigurationCardData.PipeValveSetup(s.gateMode(), s.directionMode().next(),
                            s.rateLimit(), s.filterWhitelist(), s.filterIds(), s.securityMode()), mask)).orElse(null);
            case "pipe_connector" -> data.pipeConnectorSetup().map(s -> ConfigurationCardData.fromPipeConnector(
                    new ConfigurationCardData.PipeConnectorSetup(s.medium(), s.sideOverride().step(forward),
                            s.distribution(), s.priority(), s.redstoneMode(), s.filterWhitelist(),
                            s.filterIds(), s.securityMode()), mask)).orElse(null);
            case "storage_bin" -> data.storageBinSetup().map(s -> ConfigurationCardData.fromStorageBin(
                    new ConfigurationCardData.StorageBinSetup(s.sourceTier(), s.voidOverflow(), s.packedSideModes(),
                            s.redstoneMode(), !s.automation(), s.securityMode()), mask)).orElse(null);
            case "fluid_pump" -> data.fluidPumpSetup().map(s -> ConfigurationCardData.fromFluidPump(
                    new ConfigurationCardData.FluidPumpSetup(s.packedPortModes(), s.redstoneMode(), !s.automation(),
                            s.replaceDrainedWithCobble(), s.paused(), s.securityMode()), mask)).orElse(null);
            case "charging_pad" -> data.chargingPadSetup().map(s -> ConfigurationCardData.fromChargingPad(
                    new ConfigurationCardData.ChargingPadSetup(s.packedPortModes(), s.redstoneMode(), !s.automation(),
                            s.securityMode()), mask)).orElse(null);
            case "matter_void" -> data.matterVoidSetup().map(s -> ConfigurationCardData.fromMatterVoid(
                    new ConfigurationCardData.MatterVoidSetup(s.filterWhitelist(), s.filterIds(), s.packedPortModes(),
                            s.redstoneMode(), !s.automation(), s.paused(), s.securityMode()), mask)).orElse(null);
            case "matter_monitor" -> data.matterMonitorSetup().map(s -> {
                var all = MatterMonitorBlockEntity.DisplayMode.values();
                var next = all[Math.floorMod(s.displayMode().ordinal() + (forward ? 1 : -1), all.length)];
                return ConfigurationCardData.fromMatterMonitor(new ConfigurationCardData.MatterMonitorSetup(
                        next, s.target(), s.thresholdMode(), s.warnThreshold(), s.critThreshold(), s.securityMode(),
                        s.wallLinked(), s.showBar(), s.redstoneAlarm(), s.storageFilter(), s.storageSlot(),
                        s.watchlist(), s.remoteDimension(), s.remotePos(), s.remoteFace(), s.remoteLabel(), s.options()), mask);
            }).orElse(null);
            case "level_emitter" -> data.levelEmitterSetup().map(s -> ConfigurationCardData.fromLevelEmitter(
                    new ConfigurationCardData.EmitterSetup(s.sensorMode(), s.target(), s.resourceFilter(), s.threshold(),
                            !s.emitWhenBelow(), s.hysteresisEnabled(), s.resetThreshold(), s.securityMode()), mask)).orElse(null);
            default -> null;
        };
    }

    private static @Nullable ConfigurationCardData toggleSecondary(ConfigurationCardData data, boolean forward) {
        int mask = data.applyMask();
        return switch (data.kind()) {
            case "machine" -> data.machineSetup().map(s -> ConfigurationCardData.fromMachine(
                    new ConfigurationCardData.MachineSetup(
                            s.sourceKind(), s.packedPorts(), s.redstoneMode(), s.running(), s.repeat(),
                            s.automation(), s.networkJobs(), s.selection(), s.settings(), s.soundLevel(),
                            s.blueprint(), s.structurePreview(), !s.autoEject(), s.leachingMode(), s.securityMode()), mask)).orElse(null);
            case "pressurized_tank" -> data.pressurizedTankSetup().map(s -> ConfigurationCardData.fromPressurizedTank(
                    new ConfigurationCardData.PressurizedTankSetup(s.sourceTier(), s.transferMode(), s.filter(),
                            !s.voidExcess(), s.packedPortModes(), s.securityMode()), mask)).orElse(null);
            case "pipe_valve" -> data.pipeValveSetup().map(s -> ConfigurationCardData.fromPipeValve(
                    new ConfigurationCardData.PipeValveSetup(s.gateMode(), s.directionMode(), s.rateLimit(),
                            !s.filterWhitelist(), s.filterIds(), s.securityMode()), mask)).orElse(null);
            case "pipe_connector" -> data.pipeConnectorSetup().map(s -> ConfigurationCardData.fromPipeConnector(
                    new ConfigurationCardData.PipeConnectorSetup(s.medium(), s.sideOverride(), s.distribution(),
                            s.priority(), s.redstoneMode(), !s.filterWhitelist(), s.filterIds(), s.securityMode()), mask)).orElse(null);
            case "storage_bin" -> data.storageBinSetup().map(s -> ConfigurationCardData.fromStorageBin(
                    new ConfigurationCardData.StorageBinSetup(s.sourceTier(), !s.voidOverflow(), s.packedSideModes(),
                            s.redstoneMode(), s.automation(), s.securityMode()), mask)).orElse(null);
            case "fluid_pump" -> data.fluidPumpSetup().map(s -> ConfigurationCardData.fromFluidPump(
                    new ConfigurationCardData.FluidPumpSetup(s.packedPortModes(), s.redstoneMode(), s.automation(),
                            !s.replaceDrainedWithCobble(), s.paused(), s.securityMode()), mask)).orElse(null);
            case "matter_void" -> data.matterVoidSetup().map(s -> ConfigurationCardData.fromMatterVoid(
                    new ConfigurationCardData.MatterVoidSetup(!s.filterWhitelist(), s.filterIds(), s.packedPortModes(),
                            s.redstoneMode(), s.automation(), s.paused(), s.securityMode()), mask)).orElse(null);
            case "matter_monitor" -> data.matterMonitorSetup().map(s -> {
                var all = MatterMonitorBlockEntity.ThresholdMode.values();
                var next = all[Math.floorMod(s.thresholdMode().ordinal() + (forward ? 1 : -1), all.length)];
                return ConfigurationCardData.fromMatterMonitor(new ConfigurationCardData.MatterMonitorSetup(
                        s.displayMode(), s.target(), next, s.warnThreshold(), s.critThreshold(), s.securityMode(),
                        s.wallLinked(), s.showBar(), s.redstoneAlarm(), s.storageFilter(), s.storageSlot(),
                        s.watchlist(), s.remoteDimension(), s.remotePos(), s.remoteFace(), s.remoteLabel(), s.options()), mask);
            }).orElse(null);
            default -> null;
        };
    }

    private static @Nullable ConfigurationCardData toggleTertiary(ConfigurationCardData data, boolean forward) {
        int mask = data.applyMask();
        return switch (data.kind()) {
            case "machine" -> data.machineSetup().map(s -> ConfigurationCardData.fromMachine(
                    new ConfigurationCardData.MachineSetup(
                            s.sourceKind(), s.packedPorts(), s.redstoneMode(), !s.running(), s.repeat(),
                            s.automation(), s.networkJobs(), s.selection(), s.settings(), s.soundLevel(),
                            s.blueprint(), s.structurePreview(), s.autoEject(), s.leachingMode(), s.securityMode()), mask)).orElse(null);
            case "pipe_valve" -> data.pipeValveSetup().map(s -> {
                int idx = 0;
                for (int i = 0; i < VALVE_RATE_PRESETS.length; i++) {
                    if (VALVE_RATE_PRESETS[i] == s.rateLimit()) { idx = i; break; }
                    if (VALVE_RATE_PRESETS[i] > s.rateLimit()) { idx = Math.max(0, i - 1); break; }
                }
                int nextRate = VALVE_RATE_PRESETS[Math.floorMod(idx + (forward ? 1 : -1), VALVE_RATE_PRESETS.length)];
                return ConfigurationCardData.fromPipeValve(new ConfigurationCardData.PipeValveSetup(
                        s.gateMode(), s.directionMode(), nextRate, s.filterWhitelist(), s.filterIds(), s.securityMode()), mask);
            }).orElse(null);
            case "pipe_connector" -> data.pipeConnectorSetup().map(s -> ConfigurationCardData.fromPipeConnector(
                    new ConfigurationCardData.PipeConnectorSetup(s.medium(), s.sideOverride(), s.distribution().next(forward),
                            s.priority(), s.redstoneMode(), s.filterWhitelist(), s.filterIds(), s.securityMode()), mask)).orElse(null);
            case "fluid_pump" -> data.fluidPumpSetup().map(s -> ConfigurationCardData.fromFluidPump(
                    new ConfigurationCardData.FluidPumpSetup(s.packedPortModes(), s.redstoneMode(), s.automation(),
                            s.replaceDrainedWithCobble(), !s.paused(), s.securityMode()), mask)).orElse(null);
            case "matter_void" -> data.matterVoidSetup().map(s -> ConfigurationCardData.fromMatterVoid(
                    new ConfigurationCardData.MatterVoidSetup(s.filterWhitelist(), s.filterIds(), s.packedPortModes(),
                            s.redstoneMode(), s.automation(), !s.paused(), s.securityMode()), mask)).orElse(null);
            case "matter_monitor" -> data.matterMonitorSetup().map(s -> {
                int next = Math.floorMod(s.warnThreshold() + (forward ? 10 : -10), 105);
                if (next > 100) next = 100;
                return ConfigurationCardData.fromMatterMonitor(new ConfigurationCardData.MatterMonitorSetup(
                        s.displayMode(), s.target(), s.thresholdMode(), next, s.critThreshold(), s.securityMode(),
                        s.wallLinked(), s.showBar(), s.redstoneAlarm(), s.storageFilter(), s.storageSlot(),
                        s.watchlist(), s.remoteDimension(), s.remotePos(), s.remoteFace(), s.remoteLabel(), s.options()), mask);
            }).orElse(null);
            default -> null;
        };
    }

    private static @Nullable ConfigurationCardData toggleQuaternary(ConfigurationCardData data, boolean forward) {
        int mask = data.applyMask();
        return switch (data.kind()) {
            case "machine" -> data.machineSetup().map(s -> ConfigurationCardData.fromMachine(
                    new ConfigurationCardData.MachineSetup(
                            s.sourceKind(), s.packedPorts(), s.redstoneMode(), s.running(), !s.repeat(),
                            s.automation(), s.networkJobs(), s.selection(), s.settings(), s.soundLevel(),
                            s.blueprint(), s.structurePreview(), s.autoEject(), s.leachingMode(), s.securityMode()), mask)).orElse(null);
            case "pipe_connector" -> data.pipeConnectorSetup().map(s -> {
                int span = PipeConnectorConfig.MAX_PRIORITY - PipeConnectorConfig.MIN_PRIORITY + 1;
                int nextPrio = Math.floorMod((s.priority() - PipeConnectorConfig.MIN_PRIORITY) + (forward ? 1 : -1), span)
                        + PipeConnectorConfig.MIN_PRIORITY;
                return ConfigurationCardData.fromPipeConnector(new ConfigurationCardData.PipeConnectorSetup(
                        s.medium(), s.sideOverride(), s.distribution(), nextPrio,
                        s.redstoneMode(), s.filterWhitelist(), s.filterIds(), s.securityMode()), mask);
            }).orElse(null);
            case "matter_monitor" -> data.matterMonitorSetup().map(s -> {
                int next = Math.floorMod(s.critThreshold() + (forward ? 5 : -5), 105);
                if (next > 100) next = 100;
                return ConfigurationCardData.fromMatterMonitor(new ConfigurationCardData.MatterMonitorSetup(
                        s.displayMode(), s.target(), s.thresholdMode(), s.warnThreshold(), next, s.securityMode(),
                        s.wallLinked(), s.showBar(), s.redstoneAlarm(), s.storageFilter(), s.storageSlot(),
                        s.watchlist(), s.remoteDimension(), s.remotePos(), s.remoteFace(), s.remoteLabel(), s.options()), mask);
            }).orElse(null);
            default -> null;
        };
    }

    private static @Nullable ConfigurationCardData stepSide(ConfigurationCardData data, int arg) {
        if ((arg & ~0x17) != 0) return null;
        int sideIdx = arg & 0x7;
        boolean forward = (arg & 16) == 0;
        var sides = MachinePortMode.Side.values();
        if (sideIdx >= sides.length) return null;
        var targetSide = sides[sideIdx];
        int mask = data.applyMask();

        return switch (data.kind()) {
            case "machine" -> data.machineSetup().map(s -> {
                if (!MachinePortMode.configurable(s.sourceKind(), targetSide)) return null;
                int nextPacked = PortSides.pack(side -> {
                    MachinePortMode cur = PortSides.unpack(s.packedPorts(), side);
                    return side == targetSide ? cur.step(s.sourceKind(), forward) : cur;
                });
                return ConfigurationCardData.fromMachine(new ConfigurationCardData.MachineSetup(
                        s.sourceKind(), nextPacked, s.redstoneMode(), s.running(), s.repeat(),
                        s.automation(), s.networkJobs(), s.selection(), s.settings(), s.soundLevel(),
                        s.blueprint(), s.structurePreview(), s.autoEject(), s.leachingMode(), s.securityMode()), mask);
            }).orElse(null);
            case "pressurized_tank" -> data.pressurizedTankSetup().map(s -> {
                if (targetSide == MachinePortMode.Side.FRONT) return null;
                var allowed = ChemicalTankBlockEntity.TANK_PORT_MODES;
                int nextPacked = PortSides.pack(side -> {
                    MachinePortMode cur = PortSides.unpack(s.packedPortModes(), side);
                    if (side != targetSide) return cur;
                    int idx = allowed.indexOf(cur);
                    if (idx < 0) idx = 0;
                    return allowed.get(Math.floorMod(idx + (forward ? 1 : -1), allowed.size()));
                });
                return ConfigurationCardData.fromPressurizedTank(new ConfigurationCardData.PressurizedTankSetup(
                        s.sourceTier(), s.transferMode(), s.filter(), s.voidExcess(), nextPacked, s.securityMode()), mask);
            }).orElse(null);
            case "energy_cube" -> data.energyCubeSetup().map(s -> {
                int shift = targetSide.ordinal() * 2;
                int ord = (s.packedSideModes() >>> shift) & 3;
                var vals = EnergyCubeSideMode.values();
                var cur = ord < vals.length ? vals[ord] : EnergyCubeSideMode.INPUT;
                var nextMode = forward ? cur.next() : cur.previous();
                int nextPacked = (s.packedSideModes() & ~(3 << shift)) | (nextMode.ordinal() << shift);
                return ConfigurationCardData.fromEnergyCube(new ConfigurationCardData.EnergyCubeSetup(
                        s.sourceTier(), nextPacked, s.securityMode()), mask);
            }).orElse(null);
            case "storage_bin" -> data.storageBinSetup().map(s -> {
                if (targetSide == MachinePortMode.Side.FRONT) return null;
                StorageBinSideMode cur = StorageBinSideMode.unpack(s.packedSideModes(), targetSide);
                int nextPacked = StorageBinSideMode.pack(s.packedSideModes(), targetSide, cur.step(forward));
                return ConfigurationCardData.fromStorageBin(new ConfigurationCardData.StorageBinSetup(
                        s.sourceTier(), s.voidOverflow(), nextPacked, s.redstoneMode(), s.automation(), s.securityMode()), mask);
            }).orElse(null);
            case "fluid_pump" -> data.fluidPumpSetup().map(s -> {
                if (targetSide == MachinePortMode.Side.FRONT || targetSide == MachinePortMode.Side.TOP
                        || targetSide == MachinePortMode.Side.BOTTOM) return null;
                int nextPacked = stepPortList(s.packedPortModes(), targetSide, PortSides.FLUID_PUMP_PORT_MODES, forward);
                return ConfigurationCardData.fromFluidPump(new ConfigurationCardData.FluidPumpSetup(
                        nextPacked, s.redstoneMode(), s.automation(), s.replaceDrainedWithCobble(), s.paused(), s.securityMode()), mask);
            }).orElse(null);
            case "charging_pad" -> data.chargingPadSetup().map(s -> {
                if (targetSide != MachinePortMode.Side.BOTTOM) return null;
                int nextPacked = stepPortList(s.packedPortModes(), targetSide, PortSides.CHARGING_PAD_PORT_MODES, forward);
                return ConfigurationCardData.fromChargingPad(new ConfigurationCardData.ChargingPadSetup(
                        nextPacked, s.redstoneMode(), s.automation(), s.securityMode()), mask);
            }).orElse(null);
            case "matter_void" -> data.matterVoidSetup().map(s -> {
                if (targetSide == MachinePortMode.Side.FRONT) return null;
                int nextPacked = stepPortList(s.packedPortModes(), targetSide, PortSides.MATTER_VOID_PORT_MODES, forward);
                return ConfigurationCardData.fromMatterVoid(new ConfigurationCardData.MatterVoidSetup(
                        s.filterWhitelist(), s.filterIds(), nextPacked, s.redstoneMode(), s.automation(), s.paused(), s.securityMode()), mask);
            }).orElse(null);
            default -> null;
        };
    }

    private void pushSyncNow(ServerPlayer sp) {
        var cur = cardData();
        initialSent = true;
        lastSentData = cur;
        PacketDistributor.sendToPlayer(sp, new ConfigurationCardPayload.Sync(containerId, cur));
    }

    @Override public void broadcastChanges() {
        super.broadcastChanges();
        if (!(player instanceof ServerPlayer sp) || !stillValid(player)) return;
        var cur = cardData();
        if (!initialSent || !Objects.equals(lastSentData, cur)) {
            pushSyncNow(sp);
        }
    }

    @Override public boolean stillValid(Player p) {
        return p == player && !p.isSpectator() && p.isAlive() && !heldCardStack().isEmpty();
    }

    @Override public ItemStack quickMoveStack(Player p, int index) { return ItemStack.EMPTY; }
}
