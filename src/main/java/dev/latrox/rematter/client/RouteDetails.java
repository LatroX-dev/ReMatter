package dev.latrox.rematter.client;

import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.RecoveryGuide;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.MachineKind;
import dev.latrox.rematter.content.MachineRouting;
import dev.latrox.rematter.content.ModContent;
import dev.latrox.rematter.content.TerminalBatchPlanner.TargetKind;
import dev.latrox.rematter.content.SynthesisRoutePlanner;
import dev.latrox.rematter.content.SynthesisRoutePlanner.AcquisitionRoute;
import dev.latrox.rematter.content.SynthesisRoutePlanner.FeedstockUse;
import dev.latrox.rematter.content.SynthesisRoutePlanner.ProcessStep;
import dev.latrox.rematter.content.SynthesisRoutePlanner.RoutePlan;
import dev.latrox.rematter.network.ClientChemistry;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.jspecify.annotations.Nullable;

/** Builds the icon and text rows of the route, research and source panels. */
record RouteDetails(Font font) {
    static final int TEXT_LINE_H = 11;
    private static final int ICON_ROW_H = 18;

    enum RouteTab { FASTEST, AUTOMATED, SOURCES }
    enum RowKind { TEXT, ITEM, FLUID, SUBSTANCE }

    record DetailRow(
            RowKind kind,
            List<FormattedCharSequence> lines,
            int color,
            int height,
            String resourceId,
            List<String> variantIds,
            boolean allowRouteJump,
            @Nullable SubstanceKey substanceKey,
            long substanceAmount) {
        static DetailRow text(FormattedCharSequence seq, int color) {
            return new DetailRow(RowKind.TEXT, List.of(seq), color, TEXT_LINE_H, "", List.of(), false, null, 0L);
        }
        static DetailRow spacer() {
            return new DetailRow(RowKind.TEXT, List.of(), UiPalette.MUTED, 5, "", List.of(), false, null, 0L);
        }
        static DetailRow item(List<FormattedCharSequence> lines, int color, String itemId, List<String> variants, boolean allowRouteJump) {
            int h = Math.max(ICON_ROW_H, lines.size() * TEXT_LINE_H + 4);
            return new DetailRow(RowKind.ITEM, lines, color, h, itemId, variants, allowRouteJump, null, 0L);
        }
        static DetailRow fluid(List<FormattedCharSequence> lines, int color, String fluidId, boolean allowRouteJump) {
            int h = Math.max(ICON_ROW_H, lines.size() * TEXT_LINE_H + 4);
            return new DetailRow(RowKind.FLUID, lines, color, h, fluidId, List.of(), allowRouteJump, null, 0L);
        }
        static DetailRow substance(List<FormattedCharSequence> lines, int color, SubstanceKey key, long amount) {
            int h = Math.max(ICON_ROW_H, lines.size() * TEXT_LINE_H + 4);
            return new DetailRow(RowKind.SUBSTANCE, lines, color, h, "", List.of(), true, key, amount);
        }
        boolean interactive() { return kind != RowKind.TEXT; }
    }

    static Component tr(String key, Object... args) {
        return Component.translatable("screen.rematter.route." + key, args);
    }

    List<DetailRow> rows(@Nullable RoutePlan currentPlan, RouteTab activeTab, int rightColWidth) {
        List<DetailRow> out = new ArrayList<>();
        int wrapW = Math.max(90, rightColWidth - 16);
        int iconWrapW = Math.max(70, rightColWidth - 36);
        if (currentPlan == null) {
            addWrappedText(out, tr("select_prompt"), UiPalette.MUTED, wrapW);
        } else if (currentPlan.status() == SynthesisRoutePlanner.Status.NOT_SYNTHESIZABLE) {
            appendRecovery(out, currentPlan, wrapW, iconWrapW);
        } else if (currentPlan.status() == SynthesisRoutePlanner.Status.UNKNOWN_TARGET) {
            addWrappedText(out, tr("unknown_target"), UiPalette.WARNING, wrapW);
        } else if (currentPlan.status() == SynthesisRoutePlanner.Status.BATCH_LIMIT_EXCEEDED) {
            addWrappedText(out, Component.translatable("screen.rematter.terminal.request.status.batch_limit_exceeded"),
                    UiPalette.WARNING, wrapW);
        } else {
            var plan = currentPlan;
            if (!plan.excludedSampleIds().isEmpty()) {
                var names = Component.empty();
                for (String id : plan.excludedSampleIds()) {
                    if (!names.getSiblings().isEmpty()) names.append(", ");
                    names.append(SubstanceNames.item(id));
                }
                int extra = Math.max(0, plan.excludedTotalCount() - plan.excludedSampleIds().size());
                Component excl = extra > 0 ? tr("excluded_more", names, extra) : tr("excluded", names);
                addWrappedText(out, excl, UiPalette.MUTED, wrapW);
            }

            if (plan.unlock().locked()) {
                var u = plan.unlock();
                String fam = u.familyName().isEmpty() ? targetLabel(plan).getString() : u.familyName();
                addWrappedText(out, u.derivable()
                        ? tr("unlock.header_derive", fam, Quantities.number(u.derivePrimal()))
                        : tr("unlock.header_locked", fam), UiPalette.PRIMAL_LIGHT, wrapW);
                for (var s : u.substances()) {
                    Component subName = SubstanceNames.labelled(s.key());
                    if (s.known()) {
                        addSubstanceRow(out, tr("unlock.sub_known", subName), UiPalette.ACCENT, s.key(), 1000L, iconWrapW);
                    } else if (!s.sampleItemId().isEmpty()) {
                        Component sample = formatVariantName(s.sampleItemId(), s.sampleVariants());
                        addItemRow(out, tr(s.sampleInInventory() ? "unlock.sub_missing_bag" : "unlock.sub_missing", subName, sample),
                                s.sampleInInventory() ? UiPalette.PORT_ENERGY_INPUT : UiPalette.WARNING,
                                s.sampleItemId(), s.sampleVariantIds(), true, iconWrapW);
                    } else {
                        addSubstanceRow(out, tr("unlock.sub_missing_none", subName), UiPalette.WARNING, s.key(), 1000L, iconWrapW);
                    }
                }
                if (!u.allSubstancesKnown() && !u.bestOneItemSample().isEmpty()) {
                    Component sample = formatVariantName(u.bestOneItemSample(), u.bestOneItemVariants());
                    int sampleCount = unlockSampleCount(u.bestOneItemSample());
                    addItemRow(out, tr(u.bestOneItemInInventory() ? "unlock.one_item_bag" : "unlock.one_item", sampleCount, sample),
                            UiPalette.PRIMAL_CORE_SOFT, u.bestOneItemSample(), u.bestOneItemVariantIds(), true, iconWrapW);
                } else if (u.allSubstancesKnown() && u.derivable()) {
                    addWrappedText(out, tr("unlock.ready_to_derive", Quantities.number(u.derivePrimal())), UiPalette.ACCENT, wrapW);
                }
                out.add(DetailRow.spacer());
            }

            switch (activeTab) {
                case FASTEST -> appendRoutes(out, plan.quickRoutes(), wrapW, iconWrapW, tr("no_quick_routes"));
                case AUTOMATED -> appendRoutes(out, plan.automatedRoutes(), wrapW, iconWrapW, tr("no_auto_routes"));
                case SOURCES -> appendSourcesBySubstance(out, plan, wrapW, iconWrapW);
            }
        }
        return List.copyOf(out);
    }

    private void appendRecovery(List<DetailRow> out, RoutePlan plan, int wrapW, int iconWrapW) {
        String id = plan.targetId();
        var registry = ClientChemistry.current();
        var source = registry.profile(id);
        if (plan.targetKind() != TargetKind.SYNTHESIS_ITEM
                || source.isEmpty()) {
            addWrappedText(out, tr("not_synthesizable.title", targetLabel(plan)), UiPalette.WARNING, wrapW);
            addWrappedText(out, tr("not_synthesizable.body"), UiPalette.TEXT, wrapW);
            addWrappedText(out, tr("not_synthesizable.hint"), UiPalette.MUTED, wrapW);
            return;
        }
        var profile = source.get();
        java.util.Optional<RecoveryGuide.Example> example;
        long inputs;
        try {
            example = RecoveryGuide.forItem(registry, id).map(row -> row.repeat(plan.quantity()));
            inputs = example.map(RecoveryGuide.Example::inputs).orElse((long) profile.itemCount() * plan.quantity());
            Math.multiplyExact(dev.latrox.rematter.chemistry.MatterAmounts.total(profile.matter()), inputs / profile.itemCount());
        } catch (ArithmeticException tooLarge) {
            addWrappedText(out, Component.translatable("screen.rematter.terminal.request.status.batch_limit_exceeded"),
                    UiPalette.WARNING, wrapW);
            return;
        }
        addItemRow(out, tr("recovery.input", Quantities.number(inputs), SubstanceNames.item(id)),
                UiPalette.TEXT, id, List.of(), false, iconWrapW);
        long batches = inputs / profile.itemCount();
        for (var entry : profile.matter().entrySet()) {
            var key = entry.getKey();
            long amount = Math.multiplyExact(entry.getValue(), batches);
            addSubstanceRow(out, tr("recovery.matter", Quantities.number(amount), SubstanceNames.labelled(key)),
                    phaseColor(key.phase()), key, amount, iconWrapW);
        }
        if (example.isEmpty()) {
            addWrappedText(out, tr("recovery.stored"), UiPalette.MUTED, wrapW);
            return;
        }
        var result = example.get();
        result.process(registry).ifPresent(recipe -> {
            MachineKind machine = MachineRouting.primary(recipe);
            Component name = Component.translatable(recipe.translationKey());
            Component machineName = Component.translatable("block.rematter." + machine.id());
            Component line = recipe.minField() > 0
                    ? tr("step_process_field", machineName, name, Quantities.number(result.cycles()), recipe.minField())
                    : tr("step_process", machineName, name, Quantities.number(result.cycles()));
            addItemRow(out, line, UiPalette.TEXT, "rematter:" + machine.id(), List.of(), false, iconWrapW);
            if (!recipe.catalyst().isEmpty()) {
                addItemRow(out, Component.translatable("gui.rematter.viewer.catalyst_required",
                        SubstanceNames.item(recipe.catalyst())), UiPalette.WARNING, recipe.catalyst(),
                        List.of(), false, iconWrapW);
            }
        });
        String target = result.targetId();
        addItemRow(out, tr("recovery.output", Quantities.number(result.outputs()), SubstanceNames.item(target)),
                UiPalette.ACCENT, target, List.of(), true, iconWrapW);
        if (ClientResearchState.enabled() && !ClientResearchState.known(target)) {
            addWrappedText(out, Component.translatable("tooltip.rematter.recovery.research"), UiPalette.WARNING, wrapW);
        }
        addWrappedText(out, tr("recovery.hint"), UiPalette.MUTED, wrapW);
    }

    static int tailVisibleRows(List<DetailRow> list, int viewportHeight) {
        int used = 0, count = 0;
        for (int i = list.size() - 1; i >= 0; i--) {
            int h = list.get(i).height();
            if (count > 0 && used + h > viewportHeight) break;
            used += h;
            count++;
        }
        return Math.max(1, count);
    }

    private void appendRoutes(List<DetailRow> out, List<AcquisitionRoute> routes, int wrapW, int iconWrapW, Component emptyMsg) {
        if (routes.isEmpty()) {
            addWrappedText(out, emptyMsg, UiPalette.MUTED, wrapW);
            return;
        }
        for (int i = 0; i < routes.size(); i++) {
            var route = routes.get(i);
            int headerColor = switch (route.kind()) {
                case INVENTORY -> UiPalette.PORT_ENERGY_INPUT;
                case SYNERGY_DECOMPOSE -> UiPalette.ACCENT_BRIGHT;
                case PRIMAL_SHORTCUT -> UiPalette.PRIMAL_LIGHT;
                case AUTOMATED, CHEMISTRY_CHAIN -> UiPalette.VIOLET;
                default -> UiPalette.AMBER;
            };
            addWrappedText(out, Component.translatable(route.tagKey()), headerColor, wrapW);
            for (FeedstockUse feed : route.feedstocks()) {
                if (feed.fluid()) {
                    Component line = tr("feed_fluid", Quantities.number(feed.count()), SubstanceNames.fluid(feed.id()));
                    addFluidRow(out, line, UiPalette.LIQUID, feed.id(), true, iconWrapW);
                } else {
                    Component itemName = formatVariantName(feed.id(), feed.extraVariants());
                    Component line = feed.inInventory()
                            ? tr("feed_item_bag", feed.count(), itemName, feed.ownedCount())
                            : tr("feed_item", feed.count(), itemName);
                    addItemRow(out, line, feed.inInventory() ? UiPalette.PORT_ENERGY_INPUT : UiPalette.TEXT,
                            feed.id(), feed.variantIds(), true, iconWrapW);
                }
            }
            for (ProcessStep step : route.steps()) {
                if (step.machine() == MachineKind.DECOMPOSER && step.choiceId().equals("decompose")) continue;
                String machineItemId = BuiltInRegistries.ITEM.getKey(ModContent.MACHINES.get(step.machine()).get().asItem()).toString();
                if (step.machine() == MachineKind.PRIMAL_CONVERTER) {
                    addItemRow(out, tr("step_primal", SubstanceNames.substance(step.choiceId(), "solid", true),
                                    Quantities.number(Long.parseLong(step.dimensionHint().isEmpty() ? "0" : step.dimensionHint()))),
                            UiPalette.PRIMAL_LIGHT, machineItemId, List.of(), false, iconWrapW);
                } else if (step.machine() == MachineKind.SYNTHESIZER) {
                    Component req = route.requiredPressure() > 1
                            ? tr("step_synth_tier", route.requiredPressure(), step.batches())
                            : tr("step_synth", step.batches());
                    addItemRow(out, req, UiPalette.machineAccent(MachineKind.SYNTHESIZER), machineItemId, List.of(), false, iconWrapW);
                } else {
                    Component name = SubstanceNames.choice(step.machine(), step.choiceId());
                    Component machineName = Component.translatable("block.rematter." + step.machine().id());
                    Component line = step.minField() > 0
                            ? tr("step_process_field", machineName, name, step.batches(), step.minField())
                            : tr("step_process", machineName, name, step.batches());
                    addItemRow(out, line, UiPalette.TEXT, machineItemId, List.of(), false, iconWrapW);
                }
            }
            addWrappedText(out, tr("route_stats", Quantities.number(route.totalEnergy()), formatTime(route.totalTicks()), route.purityPercent()),
                    UiPalette.MUTED, wrapW);
            if (!route.noteKey().isEmpty()) {
                addWrappedText(out, Component.translatable(route.noteKey()), UiPalette.MUTED, wrapW);
            }
            if (i + 1 < routes.size()) out.add(DetailRow.spacer());
        }
    }

    private void appendSourcesBySubstance(List<DetailRow> out, RoutePlan plan, int wrapW, int iconWrapW) {
        boolean first = true;
        for (var entry : plan.sourcesBySubstance().entrySet()) {
            if (!first) out.add(DetailRow.spacer());
            first = false;
            SubstanceKey key = entry.getKey();
            long req = plan.requiredMatter().getOrDefault(key, 0L);
            addSubstanceRow(out, tr("source_header", SubstanceNames.labelled(key), SubstanceNames.phase(key.phase()), Quantities.number(req)),
                    phaseColor(key.phase()), key, req, iconWrapW);
            if (entry.getValue().isEmpty()) {
                addWrappedText(out, tr("source_none"), UiPalette.WARNING, wrapW);
                continue;
            }
            for (var opt : entry.getValue()) {
                Component line = formatSourceOption(opt);
                switch (opt.type()) {
                    case DECOMPOSE_ITEM -> addItemRow(out, line,
                            opt.inInventory() ? UiPalette.PORT_ENERGY_INPUT : UiPalette.TEXT,
                            opt.id(), opt.variantIds(), true, iconWrapW);
                    case DECOMPOSE_FLUID -> addFluidRow(out, line, UiPalette.LIQUID, opt.id(), true, iconWrapW);
                    case ENVIRONMENT -> addItemRow(out, line, UiPalette.VIOLET,
                            BuiltInRegistries.ITEM.getKey(ModContent.MACHINES.get(MachineKind.ATMOSPHERIC_COLLECTOR).get().asItem()).toString(),
                            List.of(), false, iconWrapW);
                    case PROCESS -> addItemRow(out, line, UiPalette.VIOLET,
                            BuiltInRegistries.ITEM.getKey(ModContent.MACHINES.get(opt.minField() > 0 ? MachineKind.INDUSTRIAL_REACTOR : MachineKind.REACTOR).get().asItem()).toString(),
                            List.of(), false, iconWrapW);
                    case PRIMAL -> addItemRow(out, line, UiPalette.PRIMAL_LIGHT,
                            BuiltInRegistries.ITEM.getKey(ModContent.MACHINES.get(MachineKind.PRIMAL_CONVERTER).get().asItem()).toString(),
                            List.of(), false, iconWrapW);
                }
            }
        }
    }

    static Component formatSourceOption(SynthesisRoutePlanner.SubstanceSourceOption opt) {
        return switch (opt.type()) {
            case DECOMPOSE_ITEM -> {
                Component name = formatVariantName(opt.id(), opt.extraVariants());
                yield opt.inInventory()
                        ? tr("source_item_bag", name, Quantities.number(opt.yieldPerBatch()), opt.purityPercent(), opt.ownedCount())
                        : tr("source_item", name, Quantities.number(opt.yieldPerBatch()), opt.purityPercent());
            }
            case DECOMPOSE_FLUID -> tr("source_fluid", SubstanceNames.fluid(opt.id()),
                    Quantities.number(opt.inputBatchCount()), Quantities.number(opt.yieldPerBatch()));
            case ENVIRONMENT -> tr("source_env", SubstanceNames.choice(MachineKind.ATMOSPHERIC_COLLECTOR, opt.id()),
                    Quantities.number(opt.yieldPerBatch()));
            case PROCESS -> opt.minField() > 0
                    ? tr("source_process_field", SubstanceNames.choice(MachineKind.INDUSTRIAL_REACTOR, opt.id()),
                            Quantities.number(opt.yieldPerBatch()), opt.minField())
                    : tr("source_process", SubstanceNames.choice(MachineKind.REACTOR, opt.id()),
                            Quantities.number(opt.yieldPerBatch()));
            case PRIMAL -> tr("source_primal", Quantities.number(opt.inputBatchCount()), Quantities.number(opt.yieldPerBatch()));
        };
    }

    private static Component formatVariantName(String itemId, int extraVariants) {
        Component base = SubstanceNames.item(itemId);
        return extraVariants > 0 ? tr("variants", base, extraVariants) : base;
    }

    private void addWrappedText(List<DetailRow> out, Component text, int color, int wrapW) {
        for (var seq : font.split(text, wrapW)) {
            out.add(DetailRow.text(seq, color));
        }
    }

    private void addItemRow(List<DetailRow> out, Component text, int color, String itemId, List<String> variants, boolean allowRouteJump, int iconWrapW) {
        var split = font.split(text, iconWrapW);
        if (!split.isEmpty()) out.add(DetailRow.item(split, color, itemId, variants, allowRouteJump));
    }

    private void addFluidRow(List<DetailRow> out, Component text, int color, String fluidId, boolean allowRouteJump, int iconWrapW) {
        var split = font.split(text, iconWrapW);
        if (!split.isEmpty()) out.add(DetailRow.fluid(split, color, fluidId, allowRouteJump));
    }

    private void addSubstanceRow(List<DetailRow> out, Component text, int color, SubstanceKey key, long amount, int iconWrapW) {
        var split = font.split(text, iconWrapW);
        if (!split.isEmpty()) out.add(DetailRow.substance(split, color, key, amount));
    }

    static int unlockSampleCount(String itemId) {
        return ClientChemistry.current().profile(itemId)
                .map(dev.latrox.rematter.chemistry.MaterialProfile::itemCount)
                .orElse(1);
    }

    private static Component targetLabel(RoutePlan plan) {
        return switch (plan.targetKind()) {
            case SYNTHESIS_ITEM -> SubstanceNames.item(plan.targetId());
            case SYNTHESIS_FLUID -> SubstanceNames.fluid(plan.targetId());
            case SUBSTANCE -> SubstanceNames.substance(plan.targetId(), plan.phase(), true);
        };
    }

    static int phaseColor(Phase phase) {
        return switch (phase) {
            case SOLID -> UiPalette.ACCENT;
            case LIQUID -> UiPalette.LIQUID;
            case GAS -> UiPalette.GAS;
        };
    }

    private static String formatTime(int ticks) {
        int seconds = Math.max(1, (ticks + 19) / 20);
        return seconds >= 60 ? (seconds / 60) + "m " + (seconds % 60) + "s" : seconds + "s";
    }
}
