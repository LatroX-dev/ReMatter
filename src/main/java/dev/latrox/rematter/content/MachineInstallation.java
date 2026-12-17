package dev.latrox.rematter.content;

import static dev.latrox.rematter.content.MachineSchema.RAW_TAG_CODEC;

import dev.latrox.rematter.guide.GuidanceEvent;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.common.util.FakePlayer;
import org.jspecify.annotations.Nullable;

/** Placement, ownership, local preferences, chunk tickets and connection changes for one machine. */
final class MachineInstallation {
    private @Nullable UUID owner;
    private SecurityMode securityMode = SecurityMode.PUBLIC;
    private String customName = "";
    private ChunkAnchorManager.Status anchorStatus = ChunkAnchorManager.Status.IDLE;

    private boolean automation = true;
    private boolean autoEject;
    private @Nullable MachineAutomationHost automationHost;
    private MachineSoundLevel soundLevel = MachineSoundLevel.HIGH;

    private final MachineBlockEntity machine;
    private final MachineSideConfig sides;
    private final MachineStructureLink structure;

    MachineInstallation(MachineBlockEntity machine, MachineSideConfig sides, MachineStructureLink structure) {
        this.machine = machine;
        this.sides = sides;
        this.structure = structure;
    }

    @Nullable UUID owner() { return owner; }
    SecurityMode securityMode() { return securityMode; }
    String customName() { return customName; }
    ChunkAnchorManager.Status anchorStatus() { return anchorStatus; }

    void saveIdentity(ValueOutput output) {
        if (owner != null) output.putString("owner", owner.toString());
        if (securityMode != SecurityMode.PUBLIC) output.putString("security", securityMode.getSerializedName());
        if (!customName.isEmpty()) output.putString("custom_name", customName);
    }

    void loadOwner(ValueInput input) {
        owner = input.getString("owner").map(MachineSchema::owner).orElse(null);
    }

    void loadPreferences(ValueInput input) {
        securityMode = SecurityMode.PUBLIC;
        customName = CustomNames.sanitize(input.getStringOr("custom_name", ""));
        securityMode = input.getString("security").map(SecurityMode::load).orElse(SecurityMode.PUBLIC);
    }

    void savePorts(ValueOutput output) {
        output.putBoolean("automation", automation);
        if (autoEject()) output.putBoolean("auto_eject", true);
        sides.save(output);
    }

    void loadPorts(ValueInput input) {
        // Old saves lacking an explicit access setting stay closed. Fresh placements opt in.
        automation = input.getBooleanOr("automation", false);
        autoEject = MachineBlockEntity.supportsAutoEject(machine.kind()) && input.getBooleanOr("auto_eject", false);
        sides.load(input, machine.kind());
    }

    void saveHost(ValueOutput output) {
        if (automationHost != null) output.store("automation_host", RAW_TAG_CODEC, automationHost.save());
    }

    void loadHost(ValueInput input) {
        if (machine.kind() == MachineKind.NETWORK_INTERFACE) {
            input.read("automation_host", RAW_TAG_CODEC).ifPresent(raw -> automationHost().load(raw));
        }
    }

    @Nullable MachineAutomationHost automationHost() {
        if (machine.kind() != MachineKind.NETWORK_INTERFACE) return null;
        if (automationHost == null) automationHost = new MachineAutomationHost(machine);
        return automationHost;
    }

    boolean hasHostContents() { return automationHost != null && automationHost.hasContents(); }

    void closeHost() {
        if (automationHost != null) automationHost.close();
    }

    boolean automation() { return automation; }

    void toggleAutomation() {
        automation = !automation;
        if (machine.getLevel() instanceof ServerLevel server) {
            MachinePortAccess.refreshConnections(server, machine.getBlockPos());
            for (var port : structure.ports()) {
                MachinePortAccess.refreshConnections(server, port.position());
            }
        }
        machine.setChanged();
    }

    boolean autoEject() { return autoEject && MachineBlockEntity.supportsAutoEject(machine.kind()); }

    boolean toggleAutoEject() {
        if (!machine.networkLive() || !MachineBlockEntity.supportsAutoEject(machine.kind())) return false;
        autoEject = !autoEject;
        machine.setChanged();
        return true;
    }

    void saveSound(ValueOutput output) {
        if (soundLevel == MachineSoundLevel.HIGH) return;
        output.putInt("sound_volume", soundLevel.level());
        if (soundLevel.muted()) output.putBoolean("sound_muted", true);
    }

    void loadSound(ValueInput input) {
        if (ModSounds.workingSound(machine.kind()) == null) {
            soundLevel = MachineSoundLevel.HIGH;
        } else {
            int fallbackLevel = input.getBooleanOr("sound_muted", false) ? 0 : MachineSoundLevel.HIGH.level();
            soundLevel = MachineSoundLevel.byLevel(input.getIntOr("sound_volume", fallbackLevel));
        }
    }

    MachineSoundLevel soundLevel() { return soundLevel; }

    void setSoundLevel(MachineSoundLevel next) {
        Objects.requireNonNull(next);
        if (ModSounds.workingSound(machine.kind()) == null || soundLevel == next) return;
        soundLevel = next;
        machine.sendClientUpdateNow();
        machine.setChanged();
    }

    void setCustomName(String next) {
        String clean = CustomNames.sanitize(next);
        if (customName.equals(clean)) return;
        customName = clean;
        machine.setChanged();
    }

    Set<ChunkPos> desiredAnchorChunks() {
        if (IndustrialStructure.isIndustrial(machine.kind())) {
            var formation = IndustrialStructure.inspect(machine);
            if (formation.formed() && formation.minBounds() != null && formation.maxBounds() != null) {
                int minCx = formation.minBounds().getX() >> 4, maxCx = formation.maxBounds().getX() >> 4;
                int minCz = formation.minBounds().getZ() >> 4, maxCz = formation.maxBounds().getZ() >> 4;
                var set = new HashSet<ChunkPos>();
                for (int cx = minCx; cx <= maxCx; cx++) {
                    for (int cz = minCz; cz <= maxCz; cz++) {
                        set.add(new ChunkPos(cx, cz));
                    }
                }
                if (!set.isEmpty()) return Set.copyOf(set);
            }
        }
        return ChunkAnchorManager.square(machine.getBlockPos(), 0);
    }

    void syncChunkAnchor() {
        if (!(machine.getLevel() instanceof ServerLevel server) || machine.isRemoved()) return;
        if (!machine.hasUnsupportedData() && owner != null && machine.hasAnchorUpgrade()) {
            anchorStatus = ChunkAnchorManager.sync(server, machine.getBlockPos(), owner, desiredAnchorChunks());
        } else {
            ChunkAnchorManager.release(server, machine.getBlockPos());
            anchorStatus = new ChunkAnchorManager.Status(false, 0,
                    ChunkAnchorManager.ownerChunkCount(server.getServer(), owner),
                    ChunkLoadingConfig.maxChunksPerPlayer(), "idle");
        }
    }

    boolean cyclePort(MachinePortMode.Side side, boolean forward) {
        if (!(machine.getLevel() instanceof ServerLevel server) || !machine.networkLive()) return false;
        MachinePortMode previous = sides.cycle(machine.kind(), side, forward);
        if (previous == null) return false;
        MachinePortMode next = sides.mode(machine.kind(), side);
        machine.setChanged();
        if (previous.allows(MachinePortMode.MATTER) != next.allows(MachinePortMode.MATTER)
                || previous.allows(MachinePortMode.POWER) != next.allows(MachinePortMode.POWER)
                || previous.allows(MachinePortMode.POWER_OUTPUT) != next.allows(MachinePortMode.POWER_OUTPUT)) {
            machine.touchObservations();
            MatterCableBlock.refreshLoadedAround(server, machine.getBlockPos());
        }
        MachinePortAccess.refreshConnections(server, machine.getBlockPos());
        machine.sendClientUpdateNow();
        return true;
    }

    boolean toggleStructurePreview() {
        if (!machine.networkLive() || !IndustrialStructure.isIndustrial(machine.kind())) return false;
        structure.setPreviewEnabled(!structure.previewEnabled());
        machine.sendClientUpdateNow();
        return true;
    }

    void setStructurePreviewEnabled(boolean enabled) {
        if (!IndustrialStructure.isIndustrial(machine.kind())) return;
        structure.setPreviewEnabled(enabled);
        machine.sendClientUpdateNow();
    }

    boolean adjustIndustrialBlueprint(IndustrialBlueprint.Parameter parameter, int delta) {
        if (!machine.networkLive() || !IndustrialStructure.isIndustrial(machine.kind())) return false;
        boolean changed = structure.adjustBlueprint(parameter, delta);
        if (changed) machine.sendClientUpdateNow();
        return changed;
    }

    boolean resetIndustrialBlueprint() {
        if (!machine.networkLive() || !IndustrialStructure.isIndustrial(machine.kind())) return false;
        boolean changed = structure.resetBlueprint();
        if (changed) machine.sendClientUpdateNow();
        return changed;
    }

    void setIndustrialBlueprint(@Nullable IndustrialBlueprint blueprint) {
        structure.setBlueprint(blueprint);
        machine.sendClientUpdateNow();
    }

    void clearIndustrialProtectionClaim() {
        if (structure.clearClaim()) { machine.setChanged(); machine.touchObservations(); }
    }

    void afterRotation(ServerLevel server) {
        structure.refresh();
        if (machine.kind().passiveGenerator()) {
            PassiveGeneratorPartBlock.syncParts(server, machine.getBlockPos(), machine.kind(),
                    machine.getBlockState().getValue(MachineBlock.FACING), machine.getBlockState().getValue(MachineBlock.ACTIVE));
            machine.extensions().invalidatePassiveEval();
        }
        machine.touchObservations();
        MachinePortAccess.refreshConnections(server, machine.getBlockPos());
        MatterCableBlock.refreshLoadedAround(server, machine.getBlockPos());
        machine.sendClientUpdateNow();
        machine.setChanged();
    }

    void placedBy(@Nullable LivingEntity placer, ItemStack stack) {
        if (securityMode == SecurityMode.PUBLIC && !machine.hasUnsupportedData()) {
            securityMode = MachineAccess.placementDefault(machine.getLevel(), placer);
        }
        String fromItem = CustomNames.fromStack(stack);
        if (!fromItem.isEmpty() && !machine.hasUnsupportedData()) {
            customName = fromItem;
            machine.setChanged();
        }
        assignOwner(placer instanceof Player player && !(player instanceof FakePlayer) ? player.getUUID() : null);
        syncChunkAnchor();
        if (machine.kind() == MachineKind.HAND_PREPARATOR && placer instanceof Player player
                && !(player instanceof FakePlayer) && !player.isSpectator()) {
            machine.guidance(GuidanceEvent.START_WORKSHOP);
        }
    }

    private void assignOwner(@Nullable UUID next) {
        if (Objects.equals(owner, next)) return;
        machine.interruptTerminalStep();
        owner = next;
        machine.setChanged();
        machine.touchObservations();
        syncChunkAnchor();
        if (machine.getLevel() != null) machine.getLevel().invalidateCapabilities(machine.getBlockPos());
        if (machine.getLevel() instanceof ServerLevel server) {
            MatterCableBlock.refreshLoadedAround(server, machine.getBlockPos());
            TransportPipeBlock.refreshAround(server, machine.getBlockPos());
        }
    }

    boolean setSecurityMode(Player player, SecurityMode next) {
        if (!machine.networkLive() || player.isSpectator() || !machine.canManageSecurity(player) || next == null) return false;
        if (securityMode == next) return true;
        securityMode = next;
        machine.setChanged();
        machine.touchObservations();
        if (machine.getLevel() != null) machine.getLevel().invalidateCapabilities(machine.getBlockPos());
        if (machine.getLevel() instanceof ServerLevel server) {
            MatterCableBlock.refreshLoadedAround(server, machine.getBlockPos());
            TransportPipeBlock.refreshAround(server, machine.getBlockPos());
            MatterMonitorBlockEntity.refreshAdjacentLoadedMonitors(server, machine.getBlockPos());
        }
        return true;
    }

    boolean canAccess(Player player) {
        return MachineAccess.allows(machine.getLevel(), owner, securityMode, player);
    }

    boolean interact(Player player) {
        if (!player.level().isClientSide() && MachineAccess.claims(owner, player instanceof FakePlayer, player.isSpectator()))
            assignOwner(player.getUUID());
        return canUse(player);
    }

    boolean canUse(Player player) {
        boolean allowed = canAccess(player);
        if (!allowed && !player.level().isClientSide()) player.sendSystemMessage(Component.translatable("message.rematter.private_machine"));
        return allowed;
    }
}
