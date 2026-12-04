package dev.latrox.rematter.client;

import dev.latrox.rematter.content.MachineKind;
import dev.latrox.rematter.content.TerminalBatchPlanner;
import dev.latrox.rematter.content.TerminalBatchPlanner.CatalogTarget;
import dev.latrox.rematter.content.TerminalBatchPlanner.PlanStep;
import dev.latrox.rematter.content.TerminalBatchPlanner.StepKind;
import dev.latrox.rematter.content.TerminalBatchPlanner.TargetKind;
import dev.latrox.rematter.network.TerminalBatchPlanPayload;
import dev.latrox.rematter.network.TerminalBatchRequestPayload;
import java.util.List;
import java.util.stream.IntStream;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TerminalRequestScreenTest {
    @Test void jobViewPollsWithoutARecipeAndPlanViewResumesTheSelectedQuantity() {
        var selected = new CatalogTarget(TargetKind.SUBSTANCE, "example:copper", "solid", 1, true);
        var poll = new TerminalBatchRequestPayload(7, TerminalBatchRequestPayload.Action.POLL,
                TargetKind.SUBSTANCE, "", "", 0, 0);
        assertEquals(poll, TerminalRequestScreen.refreshRequest(7, true, selected, 3));
        assertEquals(poll, TerminalRequestScreen.refreshRequest(7, false, null, 3));
        assertEquals(new TerminalBatchRequestPayload(7, TerminalBatchRequestPayload.Action.PREVIEW,
                selected.kind(), selected.id(), selected.phase(), 3, 0),
                TerminalRequestScreen.refreshRequest(7, false, selected, 3));
    }

    @Test void everyQuotedStepIsDisplayedInExecutionOrderAfterTheBlockers() {
        var steps = IntStream.range(0, TerminalBatchPlanner.MAX_STEPS)
                .mapToObj(index -> new PlanStep(StepKind.PROCESS, MachineKind.REACTOR, "example:step_" + index, 1, 200))
                .toList();
        var missing = new TerminalBatchPlanPayload.MissingRow("example:steam", "gas", 2, 0);
        var plan = new TerminalBatchPlanPayload(7, TargetKind.SUBSTANCE, "example:copper", "solid", 3,
                TerminalBatchPlanner.Status.MISSING_INPUTS, steps, List.of(missing), List.of(MachineKind.REACTOR),
                3200L, List.of(), false, "", List.of(), 0);

        var lines = TerminalRequestScreen.planDetails(plan);
        assertEquals(List.of("status.missing_inputs", "missing_input", "missing_machine", "total_energy"),
                lines.subList(0, 4).stream().map(line -> translation(line).getKey()
                        .substring("screen.rematter.terminal.request.".length())).toList());
        assertEquals(steps.size() + 4, lines.size());
        for (int i = 0; i < steps.size(); i++) {
            var stepLine = translation(lines.get(i + 4));
            assertEquals("screen.rematter.terminal.request.step_line", stepLine.getKey());
            assertEquals(steps.get(i).choiceId(), ((Component) stepLine.getArgs()[1]).getString());
        }
    }

    private static TranslatableContents translation(Component line) {
        return (TranslatableContents) line.getContents();
    }
}
