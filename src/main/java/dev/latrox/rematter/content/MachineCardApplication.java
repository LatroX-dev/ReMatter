package dev.latrox.rematter.content;

import dev.latrox.rematter.content.ConfigurationCardData.MachineSetup;
import net.minecraft.world.entity.player.Player;

/** Interprets an already decoded card for one destination. Each change still uses the destination's live permissions. */
record MachineCardApplication(boolean sides, boolean redstone, boolean mode, boolean filter, boolean security) {
    static MachineCardApplication resolve(MachineBlockEntity machine, Player player, MachineSetup setup,
                                          int mask, boolean allowSecurity) {
        boolean security = (mask & ConfigurationCardData.MASK_SECURITY) != 0 && allowSecurity
                && setup.securityMode() != null
                && ConfigurationCardInteractions.canChangeSecurityViaCard(player, machine.networkOwner());
        return new MachineCardApplication(
                (mask & ConfigurationCardData.MASK_SIDES) != 0,
                (mask & ConfigurationCardData.MASK_REDSTONE) != 0,
                (mask & ConfigurationCardData.MASK_MODE) != 0,
                (mask & ConfigurationCardData.MASK_FILTER) != 0,
                security);
    }

    boolean hasConfiguration() {
        return sides || redstone || mode || filter;
    }

    /** Returns whether the actor must remain bound to the resulting job. */
    boolean applyControls(MachineBlockEntity machine, MachineStructureLink structure, Player player, MachineSetup setup) {
        if (redstone) {
            machine.setRedstoneMode(setup.redstoneMode());
            machine.setSoundLevel(setup.soundLevel());
        }
        if (mode) {
            if (IndustrialStructure.isIndustrial(machine.kind()) && setup.sourceKind() == machine.kind()) {
                structure.setBlueprint(setup.blueprint());
                structure.setPreviewEnabled(setup.structurePreview());
            }
            if (machine.automation() != setup.automation()) machine.toggleAutomation();
            if (MachineBlockEntity.supportsAutoEject(machine.kind()) && machine.autoEject() != setup.autoEject()) {
                machine.toggleAutoEject();
            }
            if (machine.kind() == MachineKind.INDUSTRIAL_DECOMPOSER && setup.sourceKind() == MachineKind.INDUSTRIAL_DECOMPOSER) {
                machine.setLeachingMode(setup.leachingMode());
            }
            if (machine.supportsNetworkJobs() && machine.networkJobs() != setup.networkJobs()
                    && machine.canManageSecurity(player)) machine.toggleNetworkJobs(player);
        }
        if (machine.networkControlled()) return false;
        if (filter) applyFilter(machine, player, setup);
        if (mode) {
            if (machine.supportsBatchControl() && machine.runState().repeat() != setup.repeat()) machine.toggleRepeat(player);
            if (machine.running() != setup.running()) machine.toggleRunning(player);
        }
        return (redstone || mode || filter) && !machine.ownedBy(player.getUUID())
                && (machine.runState().running() || machine.targetActive() || machine.hasActiveTerminalStep()
                    || machine.kind().isEnergyReactor() || machine.kind() == MachineKind.PRIMAL_REACTOR);
    }

    private static void applyFilter(MachineBlockEntity machine, Player player, MachineSetup setup) {
        if (!setup.selection().isEmpty()) machine.selectRecipe(setup.selection(), player);
        var copied = setup.settings();
        var requested = new MachineSettings(copied.target(), copied.targetSubstance(), copied.targetPhase(),
                machine.canRemove(player) ? copied.ventedGases() : machine.settings().ventedGases(),
                machine.canManageSecurity(player) ? copied.networkReserve() : machine.settings().networkReserve());
        if (!machine.configure(player, requested)
                && ((machine.canRemove(player) && !copied.ventedGases().isEmpty())
                    || (machine.canManageSecurity(player) && copied.networkReserve() > 0L))) {
            // Incompatible targets still allow independently authorized vent and reserve settings.
            machine.configure(player, new MachineSettings(0, "", "",
                    machine.canRemove(player) ? copied.ventedGases() : machine.settings().ventedGases(),
                    machine.canManageSecurity(player) ? copied.networkReserve() : machine.settings().networkReserve()));
        }
    }
}
