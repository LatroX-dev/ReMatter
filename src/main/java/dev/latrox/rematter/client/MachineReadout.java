package dev.latrox.rematter.client;

import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.content.IndustrialStructure;
import dev.latrox.rematter.content.MachineCellAccess;
import dev.latrox.rematter.content.MachineChoices;
import dev.latrox.rematter.content.MachineEnergyPolicy;
import dev.latrox.rematter.content.MachineKind;
import dev.latrox.rematter.content.MachineMenu;
import dev.latrox.rematter.content.MachineSnapshot;
import dev.latrox.rematter.content.ModContent;
import dev.latrox.rematter.content.OreProcessing;
import dev.latrox.rematter.content.generation.PassiveGenerators;
import dev.latrox.rematter.content.preparation.PreparationTier;
import dev.latrox.rematter.content.preparation.PreparationWork;
import dev.latrox.rematter.network.ClientChemistry;
import dev.latrox.rematter.network.StructureHintPayload;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;

/** Resolves the labels and tooltips for the current machine snapshot in the player's language. */
record MachineReadout(MachineMenu menu) {
    MachineKind kind() {
        return menu.kind();
    }

    int accent() {
        return UiPalette.machineAccent(kind());
    }

    static Component tr(String key, Object... args) {
        return Component.translatable("screen.rematter." + key, args);
    }

    static Component ui(String key, Object... args) {
        return Component.translatable("screen.rematter.ui." + key, args);
    }

    static String number(long v) {
        return Quantities.number(v);
    }

    private static Component capacity(String used, String capacity) {
        return Component.translatable("screen.rematter.capacity", used, capacity);
    }

    static Component name(MachineSnapshot.Entry e) {
        return SubstanceNames.substance(e.id(), e.phase(), e.known());
    }

    static Component name(MachineSnapshot.Amount e) {
        return SubstanceNames.substance(e.id(), e.phase(), e.known());
    }

    private static String label(MachineSnapshot.Amount a) {
        return a.known() ? SubstanceLabels.shortLabel(a.id(), name(a).getString()) : name(a).getString();
    }

    boolean extraFlag(String key) {
        return menu.extras().has(key) && menu.extras().get(key).getAsBoolean();
    }

    long extraNumber(String key) {
        return menu.extras().has(key) ? menu.extras().get(key).getAsLong() : 0;
    }

    String extraString(String key) {
        return menu.extras().has(key) && menu.extras().get(key).isJsonPrimitive() ? menu.extras().get(key).getAsString()
                                                                                  : "";
    }

    Component energyLine() {
        return Component.translatable("screen.rematter.energy_buffer", number(menu.progress().energy()),
                number(menu.progress().energyCapacity()));
    }

    int installedUpgrades(int slot, Item item) {
        var stack = menu.slots.get(slot).getItem();
        return stack.is(item) ? Math.clamp(stack.getCount(), 0, MachineEnergyPolicy.MAX_UPGRADES) : 0;
    }

    Component upgradeSummaryLine() {
        int eff = installedUpgrades(MachineCellAccess.EFFICIENCY_SLOT, ModContent.EFFICIENCY_UPGRADE.get());
        if (menu.kind() == MachineKind.RESONANCE_GENERATOR) {
            int range = PassiveGenerators.resonanceRange(eff);
            int maxOres = PassiveGenerators.resonanceMaxOres(eff);
            int voidRate = PassiveGenerators.resonanceEndVoidRate(eff);
            return ui("resonance_tuning_stats", range, maxOres, number(voidRate));
        }
        int spd = installedUpgrades(MachineCellAccess.SPEED_SLOT, ModContent.SPEED_UPGRADE.get());
        return tr("upgrade_summary", spd, MachineEnergyPolicy.MAX_UPGRADES, MachineEnergyPolicy.speedMultiplier(spd),
                eff, MachineEnergyPolicy.MAX_UPGRADES, MachineEnergyPolicy.costPercent(spd, eff),
                MachineEnergyPolicy.bufferMultiplier(eff));
    }

    Component statusText() {
        var s = menu.snapshot();
        if (s.status().equals("structure") && IndustrialStructure.isIndustrial(menu.kind()))
            return Component.translatable("status.rematter." + s.structure().diagnostic());
        if ((menu.kind() == MachineKind.TRANSMUTATION_REACTOR || menu.kind() == MachineKind.REACTOR
                    || menu.kind() == MachineKind.INDUSTRIAL_REACTOR)
                && (s.status().equals("requires_catalyst") || s.status().equals("requires_field"))) {
            String recId = !s.preview().id().isEmpty() ? s.preview().id() : s.selectedId();
            if (!recId.isEmpty()) {
                try {
                    var rec = ClientChemistry.current().recipe(SubstanceId.parse(recId)).orElse(null);
                    if (rec != null) {
                        if (s.status().equals("requires_catalyst") && !rec.catalyst().isEmpty()) {
                            return Component.translatable("status.rematter.requires_catalyst_item",
                                    SubstanceNames.catalystRequirement(rec.catalyst()));
                        }
                        if (s.status().equals("requires_field") && rec.minField() > 0) {
                            return Component.translatable("status.rematter.requires_field_amount", rec.minField(),
                                    s.structure().coils() + s.structure().chambers());
                        }
                    }
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
        if (menu.kind() == MachineKind.DEEP_EXTRACTOR && s.status().equals("requires_probe_target")) {
            String srcId = !s.preview().id().isEmpty() ? s.preview().id() : s.selectedId();
            if (!srcId.isEmpty()) {
                try {
                    var src = ClientChemistry.current().environmentSource(SubstanceId.parse(srcId)).orElse(null);
                    if (src != null && src.deepExtraction()) return SubstanceNames.probeRequirement(src.probeBelow());
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
        if (menu.kind() == MachineKind.INDUSTRIAL_DECOMPOSER && s.status().equals("requires_field")) {
            var mode = OreProcessing.LeachingMode.load(extraString("leachingMode"));
            var tier = mode.explicitTier();
            int req = tier != null && tier.requiredField() > 0 ? tier.requiredField() : 4;
            return Component.translatable(
                    "status.rematter.requires_field_amount", req, (int) extraNumber("leachingField"));
        }
        return StatusText.of(s.status(), s.orders().stale(), s.orders().quarantined());
    }

    List<Component> recipeDetails(MachineSnapshot s) {
        var p = s.preview();
        var lines = new ArrayList<Component>();
        lines.add(previewTitle(s));
        if (menu.inputRole() && !PreparationTier.isPreparation(menu.kind()) && s.sampleBatchSize() > 1)
            lines.add(Component.translatable("screen.rematter.composition_batch", s.sampleBatchSize()));
        lines.add((menu.kind() == MachineKind.HAND_PREPARATOR)
                        ? Component.translatable("screen.rematter.crank_count",
                                  (p.ticks() + PreparationWork.CRANK_WORK - 1) / PreparationWork.CRANK_WORK)
                        : Component.translatable("screen.rematter.preview_cost", number(p.energy()),
                                  number(p.ticks() > 0 ? Math.ceilDiv(p.energy(), p.ticks()) : p.energy()),
                                  Quantities.seconds(p.ticks())));
        for (var a : p.inputs())
            lines.add(Component.translatable("screen.rematter.preview_input", label(a), SubstanceNames.phase(a.phase()),
                    number(a.required()), number(a.available())));
        for (var a : p.outputs())
            lines.add(Component.translatable(
                    "screen.rematter.preview_output", label(a), SubstanceNames.phase(a.phase()), number(a.required())));
        if ((menu.kind() == MachineKind.TRANSMUTATION_REACTOR || menu.kind() == MachineKind.REACTOR
                    || menu.kind() == MachineKind.INDUSTRIAL_REACTOR)
                && !p.id().isEmpty()) {
            try {
                var rec = ClientChemistry.current().recipe(SubstanceId.parse(p.id())).orElse(null);
                if (rec != null) {
                    if (rec.minField() > 0)
                        lines.add(Component.translatable("gui.rematter.viewer.min_field_required", rec.minField()));
                    if (!rec.catalyst().isEmpty())
                        lines.add(Component.translatable("gui.rematter.viewer.catalyst_required",
                                SubstanceNames.catalystRequirement(rec.catalyst())));
                }
            } catch (IllegalArgumentException ignored) {
            }
        }
        if (menu.kind() == MachineKind.DEEP_EXTRACTOR && !p.id().isEmpty()) {
            try {
                var src = ClientChemistry.current().environmentSource(SubstanceId.parse(p.id())).orElse(null);
                if (src != null && src.deepExtraction()) lines.add(SubstanceNames.probeRequirement(src.probeBelow()));
            } catch (IllegalArgumentException ignored) {
            }
        }
        if (p.inputs().stream().anyMatch(a -> !a.known()) || p.outputs().stream().anyMatch(a -> !a.known()))
            lines.add(tr("unknown_substance_hint"));
        if (!p.complete()) lines.add(tr("preview_partial"));
        return lines;
    }

    /** Every title is resolved from IDs in the player's own language. */
    Component previewTitle(MachineSnapshot s) {
        var p = s.preview();
        if (p.id().isEmpty())
            return s.selectedId().isEmpty() ? tr(menu.kind().selectable() ? "choose_recipe" : "add_input")
                                            : SubstanceNames.choice(menu.kind(), s.selectedId());
        if (s.networkControlled()) return orderTitle(p);
        if (p.id().startsWith(MachineSnapshot.ITEM_SOURCE))
            return SubstanceNames.item(p.id().substring(MachineSnapshot.ITEM_SOURCE.length()));
        if (PreparationTier.isPreparation(menu.kind())) return SubstanceNames.item(p.outputId());
        if (!menu.kind().selectable() && p.id().startsWith(MachineChoices.FLUID_PREFIX))
            return SubstanceNames.fluid(p.id().substring(MachineChoices.FLUID_PREFIX.length()));
        if ("rematter:primal_condensation".equals(p.id()))
            return Component.translatable("screen.rematter.primal_condensation");
        return SubstanceNames.choice(menu.kind(), p.id());
    }

    private Component orderTitle(MachineSnapshot.Preview p) {
        var title = Component.empty();
        for (var resource : p.resources()) {
            if (!title.getSiblings().isEmpty()) title.append(" + ");
            title.append(Component.translatable("screen.rematter.order_amount", number(resource.amount()),
                    resource.kind().equals("fluid") ? SubstanceNames.fluid(resource.id())
                                                    : SubstanceNames.item(resource.id())));
        }
        if (!p.resources().isEmpty()) title.append(" \u2192 ");
        Component output = switch (p.outputKind()) {
            case "item" ->
                Component.translatable(
                        "screen.rematter.order_amount", number(p.outputCount()), SubstanceNames.item(p.outputId()));
            case "fluid" ->
                Component.translatable(
                        "screen.rematter.order_amount", number(p.outputCount()), SubstanceNames.fluid(p.outputId()));
            default -> p.outputs().isEmpty() ? Component.literal(p.outputId()) : name(p.outputs().getFirst());
        };
        return title.append(output);
    }

    List<Component> structureDetails(MachineSnapshot s) {
        var lines = new ArrayList<Component>();
        if (!IndustrialStructure.isIndustrial(menu.kind())) return lines;
        var v = s.structure();
        if (v.width() > 0)
            lines.add(Component.translatable("screen.rematter.structure_size", v.width(), v.depth(), v.height()));
        if (!v.formed()) {
            lines.add(Component.translatable("status.rematter." + v.diagnostic()));
            lines.add(Component.translatable("screen.rematter.help_" + v.diagnostic()));
            lines.add(tr(menu.kind() == MachineKind.INDUSTRIAL_PREPARATOR ? "preparation_stack" : "reactor_stack"));
        } else {
            if (menu.kind().isEnergyMatrix()) {
                lines.add(Component.translatable("screen.rematter.energy_buffer",
                        Quantities.compact(extraNumber("matrixEnergy")),
                        Quantities.compact(extraNumber("matrixCapacity"))));
                lines.add(tr("matrix.max_rate", Quantities.compact(extraNumber("matrixTransferRate"))));
                moduleDetail(lines, "energy_matrix_cell", v.chambers(), "module_matrix_capacity");
                moduleDetail(lines, "energy_matrix_provider", v.coils(), "module_matrix_transfer");
                lines.add(tr("structure_scaling_hint"));
                return lines;
            }
            if (menu.kind().isEnergyReactor()) {
                lines.add(Component.translatable("screen.rematter.energy_buffer",
                        Quantities.compact(extraNumber("reactorEnergy")),
                        Quantities.compact(extraNumber("reactorCapacity"))));
                lines.add(tr("energy_reactor.max_out_rate", Quantities.compact(extraNumber("reactorMaxOutRate"))));
                moduleDetail(lines, "reactor_fuel_core", v.chambers(), "module_reactor_output");
                moduleDetail(lines, "reactor_induction_coil", v.coils(), "module_reactor_transfer");
                lines.add(tr("structure_scaling_hint"));
                return lines;
            }
            lines.add(Component.translatable("screen.rematter.structure_speed", v.workRate()));
            lines.add(energyLine());
            lines.add(upgradeSummaryLine());
            if (menu.kind() == MachineKind.INDUSTRIAL_PREPARATOR)
                lines.add(tr("structure_precision", v.separation()));
            else {
                int field = menu.kind() == MachineKind.TRANSMUTATION_REACTOR ? v.coils() + v.chambers() : v.coils();
                lines.add(tr("structure_field", field));
                lines.add(tr("structure_room", number(16_000L * v.chambers())));
            }
            addRouteDetails(lines, s);
            if (menu.kind() == MachineKind.INDUSTRIAL_PREPARATOR) {
                moduleDetail(lines, "grinding_unit", v.grinding(), "module_capacity");
                moduleDetail(lines, "mixing_basin", v.mixing(), "module_capacity");
                moduleDetail(lines, "separation_unit", v.separation(), "module_precision");
            } else if (menu.kind() == MachineKind.PRIMAL_REACTOR) {
                moduleDetail(lines, "primal_condenser_core", v.chambers(), "module_room");
                moduleDetail(lines, "particle_emitter", v.coils(), "module_field");
            } else if (menu.kind() == MachineKind.TRANSMUTATION_REACTOR) {
                moduleDetail(lines, "particle_emitter", v.chambers(), "module_room");
                moduleDetail(lines, "field_coil", v.coils(), "module_field");
            } else {
                moduleDetail(lines, "reaction_chamber", v.chambers(), "module_room");
                moduleDetail(lines, "field_coil", v.coils(), "module_field");
            }
            lines.add(tr("structure_scaling_hint"));
        }
        return lines;
    }

    static List<Component> structureHintDetails(StructureHintPayload hint, boolean previewEnabled) {
        var lines = new ArrayList<Component>();
        int total = Math.max(1, hint.entries().size());
        lines.add(total > 1 ? tr("missing_parts_count", total) : ui("missing_part"));
        lines.add(tr("blueprint.preview", tr(previewEnabled ? "on" : "off")));
        var counts = new LinkedHashMap<String, Integer>();
        for (var entry : hint.entries())
            counts.merge(entry.expected(), 1, Integer::sum);
        int shown = 0;
        for (var group : counts.entrySet()) {
            if (shown++ >= 6) break;
            lines.add("block.minecraft.air".equals(group.getKey())
                            ? tr("locate_clear_blocks", number(group.getValue()))
                            : Component.translatable("screen.rematter.order_amount", number(group.getValue()),
                                      Component.translatable(group.getKey())));
        }
        lines.add(tr("locate_part_hint"));
        return lines;
    }

    static void moduleDetail(List<Component> lines, String id, int count, String benefit) {
        lines.add(Component.translatable(
                "screen.rematter.module_detail", count, Component.translatable("block.rematter." + id), tr(benefit)));
    }

    void addRouteDetails(List<Component> lines, MachineSnapshot s) {
        if (s.network().status().equals("ready") && menu.extras().has("matterRate")) {
            long rate = extraNumber("matterRate");
            String tier = rate >= 8192 ? "Resonant" : rate >= 1024 ? "Reinforced" : "Basic";
            lines.add(tr("matter_route", tier, number(rate)));
            lines.add(tr("matter_route_hint"));
        }
    }

    List<Component> storageDetails(MachineSnapshot s) {
        var lines = new ArrayList<Component>();
        if ((menu.kind() == MachineKind.HAND_PREPARATOR)) {
            lines.add(tr("hand_powered"));
            lines.add(tr("crank_hint"));
            return lines;
        }
        if (menu.kind() == MachineKind.NETWORK_INTERFACE) lines.add(statusText());
        if (menu.diskRole() && extraNumber("primalCapacity") > 0)
            lines.add(ui("primal_reserve", number(extraNumber("primal")), number(extraNumber("primalCapacity"))));
        lines.add(tr("source_" + s.storageSource()));
        lines.add(capacity(number(s.used()), number(s.capacity())));
        if (menu.kind().processes() || menu.kind().generator()) lines.add(energyLine());
        if (menu.supportsUpgradesTab()) lines.add(upgradeSummaryLine());
        if (menu.diskRole()) {
            lines.add(Component.translatable("screen.rematter.drive_cells",
                    s.cells().stream().filter(MachineSnapshot.CellView::installed).count()));
            if (s.cells().stream().anyMatch(c -> c.installed() && !c.readable())) lines.add(tr("drive_blocked"));
            for (int bay = 0; bay < s.cells().size(); bay++) {
                var cell = s.cells().get(bay);
                if (!cell.installed()) continue;
                lines.add(Component.translatable("screen.rematter.drive_bay_detail",
                        Component.translatable("screen.rematter.drive_bay", bay + 1),
                        SubstanceNames.item(cell.itemId()),
                        cell.readable()
                                ? Component.translatable("screen.rematter.cell_types", cell.types(), cell.maxTypes())
                                : tr("cell_unreadable")));
            }
        }
        addRouteDetails(lines, s);
        var n = s.network();
        if (!n.status().equals("none") && (menu.view() == MachineMenu.View.CONFIGURATION || !menu.diskRole())) {
            lines.add(Component.translatable("screen.rematter.network_summary", n.nodes(), n.storages(), n.cells()));
            if (n.status().equals("ready") && n.storages() > 1 && !s.storageSource().equals("network"))
                lines.add(Component.translatable(
                        "screen.rematter.network_capacity", number(n.used()), number(n.capacity()), n.types()));
            else if (!n.status().equals("ready"))
                lines.add(Component.translatable("status.rematter." + n.status()));
        }
        if (s.fluidAmount() > 0)
            lines.add(Component.translatable(
                    "screen.rematter.fluid_amount", SubstanceNames.fluid(s.fluidId()), number(s.fluidAmount())));
        var stock = menu.stock();
        if (stock.truncated()) {
            lines.add(Component.translatable(
                    "screen.rematter.partial_contents_hint", stock.entries().size(), stock.totalTypes()));
            lines.add(tr("truncated_hint"));
        } else if (!stock.readable())
            lines.add(tr("contents_unavailable"));
        return lines;
    }
}
