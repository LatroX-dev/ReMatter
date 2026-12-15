package dev.latrox.rematter.client;

import static dev.latrox.rematter.client.MachineReadout.moduleDetail;
import static dev.latrox.rematter.client.MachineReadout.number;
import static dev.latrox.rematter.client.MachineReadout.tr;
import static dev.latrox.rematter.client.MachineScreen.inside;
import static dev.latrox.rematter.client.UiPalette.BORDER;
import static dev.latrox.rematter.client.UiPalette.MUTED;
import static dev.latrox.rematter.client.UiPalette.TEXT;
import static dev.latrox.rematter.client.UiPalette.WARNING;

import dev.latrox.rematter.content.IndustrialBlueprint;
import dev.latrox.rematter.content.IndustrialModuleKind;
import dev.latrox.rematter.content.IndustrialStructure;
import dev.latrox.rematter.content.ModContent;
import dev.latrox.rematter.energy.EnergyMatrixCellTier;
import dev.latrox.rematter.energy.EnergyMatrixProviderTier;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/** Parts, costs and hover details for the layout selected in the settings tab. */
record MachineBlueprintPanel(MachineReadout readout, MachineSettingsPanel settingsPanel, Font font) {
    void drawBlueprintOverview(GuiGraphicsExtractor g) {
        var bp = settingsPanel.currentBlueprint();
        var bom = settingsPanel.blueprintBom();
        var perf = bp.performance();
        int totalMissing = bom.stream().mapToInt(IndustrialBlueprint.PartRequirement::missing).sum();
        String primaryLine = readout.kind().isEnergyMatrix()
                ? tr("blueprint.effects_matrix", Quantities.compact(perf.matrixCapacity()),
                          Quantities.compact(perf.matrixTransferRate()))
                          .getString()
                : readout.kind().isEnergyReactor()
                ? tr("blueprint.effects_energy_reactor", Quantities.compact(perf.reactorCapacity()),
                          Quantities.compact(perf.reactorMaxOutputRate()))
                          .getString()
                : tr("blueprint.effects_primary", bp.workRate(), bp.laneRoom(), bp.totalModules(), bp.slotCapacity())
                          .getString();
        text(g, primaryLine, 12, 134, 192, readout.accent());
        String secondary = readout.kind().isEnergyMatrix() || readout.kind().isEnergyReactor()
                ? tr("blueprint.mounts", bp.totalModules(), bp.slotCapacity()).getString()
                : IndustrialStructure.usesReactorModules(readout.kind())
                ? tr("blueprint.effects_reactor", perf.field(), number(perf.processRoom())).getString()
                : tr("blueprint.effects_preparator", bp.separation(), bp.grinding(), bp.mixing(), bp.separation())
                          .getString();
        text(g, secondary, 12, 145, 192, TEXT);
        boolean formed = readout.menu().snapshot().structure().formed();
        String partsHeader = tr("blueprint.required_parts").getString();
        String statusLabel = (totalMissing > 0 ? tr("blueprint.missing_total", totalMissing)
                        : formed               ? tr("blueprint.complete")
                                               : readout.statusText())
                                     .getString();
        int statusW = Math.min(106, font.width(statusLabel));
        text(g, partsHeader, 12, 156, 192 - statusW - 4, MUTED);
        text(g, statusLabel, 204 - statusW, 156, statusW, formed && totalMissing == 0 ? readout.accent() : WARNING);
        g.fill(12, 166, 204, 167, BORDER);
        int shown = Math.min(7, bom.size());
        int startX = 12 + (192 - shown * 24) / 2;
        for (int i = 0; i < shown; i++) {
            var req = bom.get(i);
            int cx = startX + i * 24;
            ScreenChrome.inset(g, cx, 169, 22, 35);
            ItemStack icon = bomItemStack(req.material());
            if (!icon.isEmpty()) g.fakeItem(icon, cx + 3, 171);
            String countText = Integer.toString(req.required());
            int tw = Math.min(18, font.width(countText));
            text(g, countText, cx + (22 - tw) / 2, 190, 18, req.missing() > 0 ? WARNING : TEXT);
            g.fill(cx + 2, 201, cx + 20, 203, req.missing() > 0 ? WARNING : readout.accent());
        }
    }

    void blueprintHoverTooltip(GuiGraphicsExtractor g, int x, int y, int mx, int my) {
        var bp = settingsPanel.currentBlueprint();
        var bom = settingsPanel.blueprintBom();
        var perf = bp.performance();
        int shown = Math.min(7, bom.size());
        int startX = 12 + (192 - shown * 24) / 2;
        for (int i = 0; i < shown; i++) {
            int cx = startX + i * 24;
            if (inside(x, y, cx, 169, 22, 35)) {
                var req = bom.get(i);
                tooltip(g,
                        List.of(Component.translatable(req.blockKey()),
                                tr("blueprint.part_required", number(req.required())),
                                req.missing() > 0 ? tr("blueprint.part_missing", number(req.missing()))
                                                  : tr("blueprint.part_placed")),
                        mx, my);
                return;
            }
        }
        var lines = new ArrayList<Component>();
        var sv = readout.menu().snapshot().structure();
        if (!sv.formed()) {
            lines.add(Component.translatable("status.rematter." + sv.diagnostic()));
            lines.add(Component.translatable("screen.rematter.help_" + sv.diagnostic()));
        }
        lines.add(Component.translatable("screen.rematter.structure_size", bp.width(), bp.depth(), bp.height()));
        if (readout.kind().isEnergyMatrix()) {
            lines.add(tr("blueprint.effects_matrix", Quantities.compact(perf.matrixCapacity()),
                    Quantities.compact(perf.matrixTransferRate())));
        } else if (readout.kind().isEnergyReactor()) {
            lines.add(tr("blueprint.effects_energy_reactor", Quantities.compact(perf.reactorCapacity()),
                    Quantities.compact(perf.reactorMaxOutputRate())));
            moduleDetail(lines, "reactor_fuel_core", bp.chambers(), "module_reactor_output");
            moduleDetail(lines, "reactor_induction_coil", bp.coils(), "module_reactor_transfer");
        } else {
            lines.add(Component.translatable("screen.rematter.structure_speed", bp.workRate()));
            lines.add(tr("blueprint.lanes", bp.laneRoom()));
            if (IndustrialStructure.usesReactorModules(readout.kind())) {
                lines.add(tr("structure_field", perf.field()));
                lines.add(tr("structure_room", number(perf.processRoom())));
            } else {
                lines.add(tr("structure_precision", bp.separation()));
                moduleDetail(lines, "grinding_unit", bp.grinding(), "module_capacity");
                moduleDetail(lines, "mixing_basin", bp.mixing(), "module_capacity");
                moduleDetail(lines, "separation_unit", bp.separation(), "module_precision");
            }
        }
        lines.add(tr("blueprint.required_parts"));
        for (var req : bom) {
            lines.add(req.missing() > 0 ? tr("blueprint.bom_line_missing", number(req.required()),
                                                  Component.translatable(req.blockKey()), number(req.missing()))
                                        : Component.translatable("screen.rematter.order_amount", number(req.required()),
                                                  Component.translatable(req.blockKey())));
        }
        tooltip(g, lines, mx, my);
    }

    private ItemStack bomItemStack(IndustrialStructure.Material mat) {
        return switch (mat) {
            case CONTROLLER -> new ItemStack(ModContent.MACHINES.get(readout.kind()).get());
            case CASING -> new ItemStack(ModContent.reactorCasing(readout.kind()));
            case GLASS -> new ItemStack(ModContent.reactorGlass(readout.kind()));
            case PORT -> new ItemStack(ModContent.machinePort(readout.kind()));
            case REACTION_CHAMBER ->
                new ItemStack(ModContent.INDUSTRIAL_MODULES.get(IndustrialModuleKind.REACTION_CHAMBER).get());
            case FIELD_COIL -> new ItemStack(ModContent.INDUSTRIAL_MODULES.get(IndustrialModuleKind.FIELD_COIL).get());
            case PARTICLE_EMITTER ->
                new ItemStack(ModContent.INDUSTRIAL_MODULES.get(IndustrialModuleKind.PARTICLE_EMITTER).get());
            case PRIMAL_CONDENSER_CORE ->
                new ItemStack(ModContent.INDUSTRIAL_MODULES.get(IndustrialModuleKind.PRIMAL_CONDENSER_CORE).get());
            case REACTOR_FUEL_CORE ->
                new ItemStack(ModContent.INDUSTRIAL_MODULES.get(IndustrialModuleKind.REACTOR_FUEL_CORE).get());
            case REACTOR_INDUCTION_COIL ->
                new ItemStack(ModContent.INDUSTRIAL_MODULES.get(IndustrialModuleKind.REACTOR_INDUCTION_COIL).get());
            case ENERGY_MATRIX_CELL ->
                new ItemStack(ModContent.ENERGY_MATRIX_CELLS.get(EnergyMatrixCellTier.BASIC).get());
            case REINFORCED_ENERGY_MATRIX_CELL ->
                new ItemStack(ModContent.ENERGY_MATRIX_CELLS.get(EnergyMatrixCellTier.REINFORCED).get());
            case RESONANT_ENERGY_MATRIX_CELL ->
                new ItemStack(ModContent.ENERGY_MATRIX_CELLS.get(EnergyMatrixCellTier.RESONANT).get());
            case PRIMAL_ENERGY_MATRIX_CELL ->
                new ItemStack(ModContent.ENERGY_MATRIX_CELLS.get(EnergyMatrixCellTier.PRIMAL).get());
            case ENERGY_MATRIX_PROVIDER ->
                new ItemStack(ModContent.ENERGY_MATRIX_PROVIDERS.get(EnergyMatrixProviderTier.BASIC).get());
            case REINFORCED_ENERGY_MATRIX_PROVIDER ->
                new ItemStack(ModContent.ENERGY_MATRIX_PROVIDERS.get(EnergyMatrixProviderTier.REINFORCED).get());
            case RESONANT_ENERGY_MATRIX_PROVIDER ->
                new ItemStack(ModContent.ENERGY_MATRIX_PROVIDERS.get(EnergyMatrixProviderTier.RESONANT).get());
            case PRIMAL_ENERGY_MATRIX_PROVIDER ->
                new ItemStack(ModContent.ENERGY_MATRIX_PROVIDERS.get(EnergyMatrixProviderTier.PRIMAL).get());
            case GRINDING_UNIT ->
                new ItemStack(ModContent.INDUSTRIAL_MODULES.get(IndustrialModuleKind.GRINDING_UNIT).get());
            case MIXING_BASIN ->
                new ItemStack(ModContent.INDUSTRIAL_MODULES.get(IndustrialModuleKind.MIXING_BASIN).get());
            case SEPARATION_UNIT ->
                new ItemStack(ModContent.INDUSTRIAL_MODULES.get(IndustrialModuleKind.SEPARATION_UNIT).get());
            default -> ItemStack.EMPTY;
        };
    }

    private void tooltip(GuiGraphicsExtractor g, List<Component> lines, int x, int y) {
        if (!lines.isEmpty()) g.setComponentTooltipForNextFrame(font, lines, x, y);
    }

    private void text(GuiGraphicsExtractor g, String v, int x, int y, int width, int color) {
        ScreenChrome.text(g, font, v, x, y, width, color);
    }
}
