package dev.latrox.rematter.content.planning;

import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.MachineChoices;
import dev.latrox.rematter.content.MachineKind;
import dev.latrox.rematter.content.SynthesisRoutePlanner.ProcessStep;
import dev.latrox.rematter.content.TerminalBatchPlanner;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Shared synthesis costs and material requirements for all alternatives in one request. */
record RouteTarget(
        TerminalBatchPlanner.TargetKind kind,
        String id,
        int quantity,
        Map<SubstanceKey, Long> required,
        Map<SubstanceKey, Long> deficit,
        long energy,
        int ticks,
        int pressure,
        Set<String> excluded) {

    // A fully stocked network still offers routes for future batches.
    Map<SubstanceKey, Long> needed() {
        return deficit.isEmpty() ? required : deficit;
    }

    void appendSynthesisStep(List<ProcessStep> steps) {
        if (kind == TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM) {
            steps.add(new ProcessStep(MachineKind.SYNTHESIZER, id, quantity, energy, ticks, 0, "", ""));
        } else if (kind == TerminalBatchPlanner.TargetKind.SYNTHESIS_FLUID) {
            steps.add(new ProcessStep(MachineKind.SYNTHESIZER, MachineChoices.fluidChoiceId(id), quantity, energy, ticks, 0, "", ""));
        }
    }
}
