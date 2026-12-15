package dev.latrox.rematter.client;

import dev.latrox.rematter.chemistry.ShippedChemistry;
import dev.latrox.rematter.client.RouteDetails.DetailRow;
import dev.latrox.rematter.client.RouteTargets.FilterMode;
import dev.latrox.rematter.content.TerminalBatchPlanner.CatalogTarget;
import dev.latrox.rematter.content.TerminalBatchPlanner.TargetKind;
import java.util.List;
import net.minecraft.util.FormattedCharSequence;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class RouteDetailsTest {
    @Test
    void mixedHeightRowsStopAtTheLastFullRowWithoutHidingAnOversizedFinalRow() {
        var line = FormattedCharSequence.EMPTY;
        var rows = List.of(
                DetailRow.text(line, UiPalette.MUTED),
                DetailRow.fluid(List.of(line), UiPalette.MUTED, "minecraft:water", true),
                DetailRow.spacer(),
                DetailRow.item(List.of(line, line), UiPalette.MUTED, "minecraft:stone", List.of(), true));

        assertEquals(1, RouteDetails.tailVisibleRows(rows, 20));
        assertEquals(1, RouteDetails.tailVisibleRows(rows, 30));
        assertEquals(2, RouteDetails.tailVisibleRows(rows, 31));
        assertEquals(3, RouteDetails.tailVisibleRows(rows, 49));
        assertEquals(4, RouteDetails.tailVisibleRows(rows, 60));
    }

    @Test
    void targetSelectionDistinguishesFormsAndKeepsCatalogueOrder() {
        var fluid = new CatalogTarget(TargetKind.SYNTHESIS_FLUID, "minecraft:water", "", 1000, true);
        var liquid = new CatalogTarget(TargetKind.SUBSTANCE, "rematter:water", "liquid", 1, true);
        var gas = new CatalogTarget(TargetKind.SUBSTANCE, "rematter:water", "gas", 1, false);
        var targets = List.of(fluid, liquid, gas);
        var catalogue = ShippedChemistry.standalone();

        assertEquals(List.of(fluid), RouteTargets.filter(targets, FilterMode.MATERIALS, " "));
        assertEquals(List.of(liquid, gas), RouteTargets.filter(targets, FilterMode.SUBSTANCES, ""));
        assertSame(gas, RouteTargets.find(catalogue, targets, TargetKind.SUBSTANCE, liquid.id(), "GAS"));
        assertSame(liquid, RouteTargets.find(catalogue, targets, null, gas.id(), null));
        assertNull(RouteTargets.find(catalogue, targets, TargetKind.SUBSTANCE, liquid.id(), "solid"));
        assertNull(RouteTargets.find(catalogue, targets, TargetKind.SYNTHESIS_FLUID, liquid.id(), null));
    }
}
