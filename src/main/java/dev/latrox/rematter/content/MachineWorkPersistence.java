package dev.latrox.rematter.content;

import com.mojang.serialization.Codec;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.jspecify.annotations.Nullable;

/** Persistent work and settings only. Live tickets and terminal assignments never survive a reload. */
final class MachineWorkPersistence {
    private MachineWorkPersistence() {}

    static void saveControl(ValueOutput output, MachineBlockEntity machine, @Nullable UUID manualRequester) {
        // Terminal orders belong to the current session. Never turn them into manual requests on reload.
        boolean terminal = machine.hasActiveTerminalStep();
        var run = terminal ? MachineRunState.manual() : machine.runState();
        output.putBoolean("running", run.running());
        output.putBoolean("repeat", run.repeat());
        output.putInt("queued_batches", run.queuedBatches());
        var work = machine.work();
        if (!terminal && manualRequester != null
                && (run.running() || run.queuedBatches() > 0 || work.progress > 0 || work.energyPaid > 0 || machine.targetActive()
                    || machine.kind().isEnergyReactor() || machine.kind() == MachineKind.PRIMAL_REACTOR)) {
            output.putString("batch_requester", manualRequester.toString());
        }
        output.putString("selection", machine.selectedId());
    }

    static void loadControl(ValueInput input, MachineControl control) {
        String savedSelection = input.getStringOr("selection", "");
        String selection = MachineSchema.selection(savedSelection);
        var runState = MachineRunState.restore(input.getBooleanOr("running", false), input.getBooleanOr("repeat", false),
                input.getIntOr("queued_batches", 0));
        control.load(selection.equals(savedSelection) ? runState : MachineRunState.manual(), selection);
    }

    static void saveSettings(ValueOutput output, MachineSettings settings, long ventedTotal) {
        output.putLong("target", settings.target());
        output.putString("target_substance", settings.targetSubstance());
        output.putString("target_phase", settings.targetPhase());
        output.store("vented_gases", Codec.STRING.listOf(), settings.ventedGases().stream().sorted().toList());
        if (settings.networkReserve() > 0L) output.putLong("network_reserve", settings.networkReserve());
        output.putLong("vented_total", ventedTotal);
    }

    static MachineSettings loadSettings(ValueInput input) {
        return new MachineSettings(input.getLongOr("target", 0), input.getStringOr("target_substance", ""),
                input.getStringOr("target_phase", ""),
                Set.copyOf(input.read("vented_gases", Codec.STRING.listOf()).orElse(List.of())),
                input.getLongOr("network_reserve", 0L));
    }

    static void saveAnalysis(ValueOutput output, AnalysisState analysis) {
        if (!analysis.isEmpty()) {
            ValueOutput savedAnalysis = output.child("analysis");
            savedAnalysis.putString("item", analysis.itemId());
            savedAnalysis.putString("profile", analysis.profileFingerprint());
        }
    }

    static AnalysisState loadAnalysis(ValueInput input) {
        ValueInput saved = input.childOrEmpty("analysis");
        return AnalysisState.restore(saved.getStringOr("item", ""), saved.getStringOr("profile", ""));
    }

    /** Preserve paid FE either in the resumable lane record or as a refund, never in both. */
    static void saveProgress(ValueOutput output, MachineWork work, boolean networkControlled, MachineEnergyBuffer energy) {
        int activeLanes = work.activeLanes();
        boolean resumable = work.progress > 0 && work.duration > 0 && !work.job.isEmpty() && !networkControlled && activeLanes > 0;
        if (resumable) {
            ValueOutput savedWork = output.child("work");
            savedWork.putString("job", work.job);
            savedWork.putInt("progress", work.progress);
            savedWork.putInt("duration", work.duration);
            savedWork.putLong("energy_paid", work.energyPaid);
            savedWork.putInt("lanes", activeLanes);
        }
        energy.savePower(output, resumable ? 0L : work.energyPaid);
    }

    static void loadProgress(ValueInput input, MachineWork work, boolean networkControlled) {
        ValueInput savedWork = input.childOrEmpty("work");
        String savedJob = savedWork.getStringOr("job", "");
        int savedProgress = savedWork.getIntOr("progress", 0);
        int savedDuration = savedWork.getIntOr("duration", 0);
        long savedEnergyPaid = savedWork.getLongOr("energy_paid", 0L);
        int savedLanes = savedWork.getIntOr("lanes", 0);
        if (!savedJob.isEmpty() && savedProgress > 0 && savedDuration > 0 && savedProgress <= savedDuration
                && savedEnergyPaid >= 0L && savedLanes >= 1 && savedLanes <= 4 && !networkControlled) {
            work.job = savedJob;
            work.progress = savedProgress;
            work.duration = savedDuration;
            work.energyPaid = savedEnergyPaid;
            work.restoredLanes = savedLanes;
        }
    }
}
