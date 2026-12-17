package dev.latrox.rematter.content;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.content.preparation.PreparationTier;
import dev.latrox.rematter.guide.GuidanceEvent;
import dev.latrox.rematter.research.ResearchLedger;
import dev.latrox.rematter.research.ResearchService;
import net.minecraft.server.level.ServerLevel;

/** Synchronizes recipe selection with the live registry and dispatches each server tick to the proper processor. */
final class MachineExecution {
    AnalysisState analysis = AnalysisState.EMPTY;
    private ChemistryRegistry lastRegistry;
    /** Whether this tick found the matter network of a Terminal or a Network Interface ready. */
    boolean networkOnline;

    private final MachineBlockEntity machine;
    private final MachineControl control;
    private final MachineWork work;
    private final MachineClientSync clientSync;
    private final MachineBatchProcessor batches;

    MachineExecution(MachineBlockEntity machine, MachineControl control, MachineWork work,
                     MachineClientSync clientSync, MachineBatchProcessor batches) {
        this.machine = machine;
        this.control = control;
        this.work = work;
        this.clientSync = clientSync;
        this.batches = batches;
    }

    void resetRegistry() {
        lastRegistry = null;
    }

    void recordMilestones() {
        if (IndustrialStructure.isIndustrial(machine.kind()) && IndustrialStructure.inspect(machine).formed()
                && machine.getLevel() instanceof ServerLevel server) {
            if (machine.kind() == MachineKind.INDUSTRIAL_REACTOR) {
                ResearchService.recordIndustrial(server, machine.networkOwner(), ResearchLedger.Milestone.INDUSTRIAL_REACTOR);
            } else if (machine.kind() == MachineKind.INDUSTRIAL_PREPARATOR) {
                ResearchService.recordIndustrial(server, machine.networkOwner(), ResearchLedger.Milestone.INDUSTRIAL_PREPARATOR);
            }
            machine.guidance(GuidanceEvent.INDUSTRIAL_SCALE);
            if (machine.kind() == MachineKind.ENERGY_MATRIX) {
                machine.guidance(GuidanceEvent.ENERGY_MATRIX);
            }
        }
    }

    boolean syncSelectionCatalogue(ChemistryRegistry registry) {
        if (!restoreSelection(registry, false)) return false;
        return !pauseIfUnavailable();
    }

    private boolean pauseIfUnavailable() {
        if (!control.selectionUnavailable()) return false;
        if (control.runState().running()) {
            control.runState(control.runState().pause());
            machine.setChanged();
        }
        return true;
    }

    private boolean restoreSelection(ChemistryRegistry registry, boolean invalidatePreparation) {
        if (registry == lastRegistry) return true;
        boolean initialLoad = lastRegistry == null;
        lastRegistry = registry;
        if (invalidatePreparation) machine.operations().forgetPreparationRecipe();
        if (!initialLoad || work.restoredLanes == 0) machine.resetProgress();
        if (control.restore(registry)) return true;
        machine.resetProgress();
        machine.interruptTerminalStep();
        return false;
    }

    ChemistryRegistry syncRegistry() {
        ChemistryRegistry registry = ReMatter.chemistry();
        if (!analysis.isEmpty() && !machine.operations().hasValidAnalysis(registry, analysis)) {
            analysis = AnalysisState.EMPTY;
            machine.setChanged();
        }
        if (!restoreSelection(registry, true)) work.status = "selection_unavailable";
        return registry;
    }

    void tickMachine() {
        ChemistryRegistry registry = syncRegistry();
        if (machine.extensions().tick()) return;
        if (machine.kind() == MachineKind.ANALYZER) {
            var profile = MachineOperations.profile(registry, machine.stack(0));
            if (profile != null && PassiveItemComponents.hasOnlyPassiveComponents(machine.stack(0), registry)
                    && machine.knownMaterial(profile.itemId())) {
                if (!analysis.matches(profile.itemId(), true, profile)) machine.completeAnalysis(profile);
                work.status = "analyzed";
                control.runState(control.runState().pause());
                return;
            }
        }
        if (machine.kind() == MachineKind.NETWORK_INTERFACE) {
            var host = machine.automationHost();
            host.tick();
            work.status = host.status();
            networkOnline = machine.matterNetwork(false).ready();
            return;
        }
        if (machine.networkControlled()) {
            machine.networkWorker().tick();
            return;
        }
        if (pauseIfUnavailable()) {
            work.status = "selection_unavailable";
            return;
        }
        if (machine.supportsBatchControl() && !control.hasSelection()) {
            work.status = "choose_process";
            return;
        }
        if (PreparationTier.manual(machine.kind())) {
            clientSync.tickManualPreparation(machine, registry);
            return;
        }
        if (machine.kind().isStorage()) {
            work.status = machine.storageStatus();
            return;
        }
        if (machine.kind() == MachineKind.TERMINAL) {
            var network = machine.matterNetwork(false);
            work.status = network.status();
            networkOnline = network.ready();
            return;
        }
        batches.tick(registry);
    }
}
