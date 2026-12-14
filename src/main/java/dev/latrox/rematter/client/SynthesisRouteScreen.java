package dev.latrox.rematter.client;

import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.client.ui.DarkButton;
import dev.latrox.rematter.client.ui.ScrollBar;
import dev.latrox.rematter.client.ui.ScrollModel;
import dev.latrox.rematter.content.MachineChoices;
import dev.latrox.rematter.content.MachineKind;
import dev.latrox.rematter.content.MachineMenu;
import dev.latrox.rematter.content.ModContent;
import dev.latrox.rematter.content.SynthesisRoutePlanner;
import dev.latrox.rematter.content.SynthesisRoutePlanner.AcquisitionRoute;
import dev.latrox.rematter.content.SynthesisRoutePlanner.FeedstockUse;
import dev.latrox.rematter.content.SynthesisRoutePlanner.ProcessStep;
import dev.latrox.rematter.content.SynthesisRoutePlanner.RoutePlan;
import dev.latrox.rematter.content.SynthesisRoutePlanner.SourceType;
import dev.latrox.rematter.content.TerminalBatchPlanner;
import dev.latrox.rematter.content.TerminalBatchPlanner.CatalogTarget;
import dev.latrox.rematter.content.TerminalBatchPlanner.TargetKind;
import dev.latrox.rematter.network.ClientChemistry;
import dev.latrox.rematter.network.ClientResearchFamilies;
import dev.latrox.rematter.network.MachineActionPayload;
import dev.latrox.rematter.network.RouteJobPayload;
import dev.latrox.rematter.network.SelectProcessPayload;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import org.jspecify.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * Interactive Synthesis Route Finder overlay (and standalone hotkey screen).
 * Renders real item/fluid/machine icons with native EMI/JEI hover, tooltips, and click links,
 * and can start verified jobs or atomically feed clean feedstocks into connected Decomposers.
 */
public final class SynthesisRouteScreen extends SubstanceScreenLayer {
    private static final int ROW_H = 20;
    private static final int TEXT_LINE_H = 11;
    private static final int ICON_ROW_H = 18;

    private enum FilterMode { ALL, MATERIALS, SUBSTANCES }
    private enum RouteTab { FASTEST, AUTOMATED, SOURCES }
    private enum RowKind { TEXT, ITEM, FLUID, SUBSTANCE }

    private record DetailRow(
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

    private record BadgeHit(int x, int y, int w, int h, SubstanceKey key, long amount) {}
    private record ResourceHit(int x, int y, int w, int h, boolean fluid, String id, List<String> variants, boolean allowRouteJump) {}

    private final @Nullable MachineMenu menu;
    private final boolean stacked;
    private final @Nullable TargetKind initialKind;
    private final @Nullable String initialId;
    private final @Nullable String initialPhase;
    private final int initialQty;

    private final ScrollModel targetScroll = new ScrollModel(6);
    private final ScrollBar targetBar = new ScrollBar(targetScroll);
    private final ScrollModel detailScroll = new ScrollModel(8);
    private final ScrollBar detailBar = new ScrollBar(detailScroll);
    private final List<TargetRowButton> targetRows = new ArrayList<>();
    private final List<DarkButton> filterButtons = new ArrayList<>();
    private final List<DarkButton> tabButtons = new ArrayList<>();
    private final List<BadgeHit> badgeHits = new ArrayList<>();
    private final List<ResourceHit> resourceHits = new ArrayList<>();

    private FilterMode activeFilter = FilterMode.ALL;
    private RouteTab activeTab = RouteTab.FASTEST;
    private List<CatalogTarget> allTargets = List.of();
    private List<CatalogTarget> filteredTargets = List.of();
    private @Nullable CatalogTarget selected;
    private @Nullable String nonSynthItemId;
    private @Nullable RoutePlan currentPlan;
    private List<DetailRow> detailRows = List.of();

    private ChemistryRegistry shownCatalogue;
    private long shownResearchRev = -1L;
    private long shownFamiliesRev = -1L;
    private net.minecraft.locale.Language shownLanguage;
    private int refreshTicks;

    private EditBox search;
    private EditBox quantityBox;
    private DarkButton pinButton;
    private DarkButton primaryActionButton;
    private DarkButton secondaryActionButton;

    private int left, top, panelWidth, panelHeight;
    private int leftColWidth, rightColX, rightColWidth, listTop, detailTop, footerY;
    private boolean initializedSelection;

    public SynthesisRouteScreen(
            @Nullable MachineMenu menu,
            @Nullable TargetKind initialKind,
            @Nullable String initialId,
            @Nullable String initialPhase,
            int initialQty,
            boolean stacked) {
        super(tr("title"));
        this.menu = menu;
        this.stacked = stacked;
        this.initialKind = initialKind;
        this.initialId = initialId;
        this.initialPhase = initialPhase;
        this.initialQty = Math.clamp(initialQty, 1, SynthesisRoutePlanner.MAX_QUANTITY);
    }

    @Override public boolean isOverlayLayer() { return stacked; }

    private static Component tr(String key, Object... args) {
        return Component.translatable("screen.rematter.route." + key, args);
    }

    private int accent() {
        return menu != null ? UiPalette.machineAccent(menu.kind()) : UiPalette.machineAccent(MachineKind.TERMINAL);
    }

    @Override
    protected void init() {
        rememberLayout();
        int accent = accent();
        panelWidth = Math.min(392, width - 12);
        panelHeight = Math.min(242, height - 12);
        left = (width - panelWidth) / 2;
        top = (height - panelHeight) / 2;
        leftColWidth = (panelWidth - 24) * 38 / 100;
        rightColX = left + 12 + leftColWidth + 4;
        rightColWidth = panelWidth - (rightColX - left) - 8;
        listTop = top + 60;
        detailTop = top + 84;
        footerY = top + panelHeight - 24;

        int visibleTargets = Math.max(3, (footerY - listTop - 4) / ROW_H);
        targetScroll.setVisibleRows(visibleTargets);

        String prevSearch = search == null ? "" : search.getValue();
        String prevQty = quantityBox == null ? Integer.toString(initialQty) : quantityBox.getValue();

        search = addRenderableWidget(new EditBox(font, left + 25, top + 25, leftColWidth - 21, 12, tr("search")));
        search.setMaxLength(96);
        search.setBordered(false);
        search.setTextColor(UiPalette.TEXT);
        search.setHint(tr("search").copy().withStyle(s -> s.withColor(UiPalette.rgb(UiPalette.MUTED))));
        search.setValue(prevSearch);
        search.setResponder(v -> {
            targetScroll.reset();
            applyFilter();
        });

        filterButtons.clear();
        String[] filterKeys = {"filter_all", "filter_items", "filter_substances"};
        String[] filterHints = {"filter_all_hint", "filter_items_hint", "filter_substances_hint"};
        int pillW = (leftColWidth - 4) / 3;
        for (int i = 0; i < FilterMode.values().length; i++) {
            FilterMode mode = FilterMode.values()[i];
            DarkButton btn = addRenderableWidget(DarkButton.create(
                    tr(filterKeys[i]), tr(filterHints[i]),
                    left + 8 + i * (pillW + 2), top + 41, pillW, 16,
                    b -> {
                        activeFilter = mode;
                        targetScroll.reset();
                        applyFilter();
                    }));
            btn.setAccent(accent);
            filterButtons.add(btn);
        }

        targetRows.clear();
        for (int i = 0; i < visibleTargets; i++) {
            int rowIdx = i;
            TargetRowButton rowBtn = addRenderableWidget(new TargetRowButton(
                    Button.builder(Component.empty(), b -> selectRow(rowIdx))
                            .bounds(left + 8, listTop + i * ROW_H, leftColWidth - 7, ROW_H - 1)));
            targetRows.add(rowBtn);
        }
        targetBar.setBounds(left + 8 + leftColWidth - 5, listTop, 5, visibleTargets * ROW_H - 1);

        int qtyY = top + 21;
        quantityBox = addRenderableWidget(new EditBox(font, rightColX + 28, qtyY + 4, 34, 12, tr("qty")));
        quantityBox.setMaxLength(3);
        quantityBox.setBordered(false);
        quantityBox.setFilter(v -> v.matches("[0-9]*"));
        quantityBox.setTextColor(UiPalette.TEXT);
        quantityBox.setValue(prevQty);
        quantityBox.setResponder(v -> recomputePlan());

        DarkButton minusBtn = addRenderableWidget(DarkButton.create(Component.literal("-"), tr("qty_hint"),
                rightColX + 66, qtyY, 16, 18, b -> adjustQty(-1)));
        DarkButton plusBtn = addRenderableWidget(DarkButton.create(Component.literal("+"), tr("qty_hint"),
                rightColX + 84, qtyY, 16, 18, b -> adjustQty(1)));
        DarkButton plus8Btn = addRenderableWidget(DarkButton.create(Component.literal("+8"), tr("qty_hint"),
                rightColX + 102, qtyY, 22, 18, b -> adjustQty(8)));
        for (var b : List.of(minusBtn, plusBtn, plus8Btn)) b.setAccent(accent);

        tabButtons.clear();
        String[] tabKeys = {"tab_fastest", "tab_automated", "tab_sources"};
        String[] tabHints = {"tab_fastest_hint", "tab_automated_hint", "tab_sources_hint"};
        int tabW = (rightColWidth - 4) / 3;
        for (int i = 0; i < RouteTab.values().length; i++) {
            RouteTab tab = RouteTab.values()[i];
            DarkButton btn = addRenderableWidget(DarkButton.create(
                    tr(tabKeys[i]), tr(tabHints[i]),
                    rightColX + i * (tabW + 2), top + 41, tabW, 16,
                    b -> {
                        activeTab = tab;
                        detailScroll.reset();
                        rebuildDetailRows();
                        refreshWidgets();
                    }));
            btn.setAccent(accent);
            tabButtons.add(btn);
        }

        int wellHeight = Math.max(40, footerY - 6 - detailTop);
        detailScroll.setVisibleRows(Math.max(3, wellHeight / 14));
        detailBar.setBounds(rightColX + rightColWidth - 7, detailTop, 5, wellHeight);

        pinButton = addRenderableWidget(DarkButton.labelIcon(
                UiIcon.TARGET, Component.translatable("screen.rematter.lab.pin"),
                Component.translatable("screen.rematter.lab.pin_hint"),
                left + 8, footerY, leftColWidth - 4, 18,
                b -> {
                    if (selected != null) PinnedLabGoal.of(selected, requestedQty()).toggle();
                    refreshWidgets();
                }));
        pinButton.setAccent(accent);

        primaryActionButton = addRenderableWidget(DarkButton.labelIcon(
                UiIcon.START, tr("action.start_job"), tr("action.start_job_hint"),
                rightColX, footerY, rightColWidth - 44, 18,
                b -> triggerPrimaryAction()));
        primaryActionButton.setAccent(accent);

        secondaryActionButton = addRenderableWidget(DarkButton.icon(
                UiIcon.CONFIRM, tr("action.start_network"), tr("action.start_network_hint"),
                rightColX + rightColWidth - 42, footerY, 18, 18,
                b -> triggerSecondaryAction()));
        secondaryActionButton.setAccent(accent);

        DarkButton closeBtn = addRenderableWidget(DarkButton.icon(
                UiIcon.CANCEL, tr("close"), tr("close_hint"),
                rightColX + rightColWidth - 20, footerY, 18, 18,
                b -> onClose()));
        closeBtn.setAccent(accent);

        reloadCatalogue();
    }

    private int requestedQty() {
        if (quantityBox == null || quantityBox.getValue().isEmpty()) return 1;
        try {
            return Math.clamp(Integer.parseInt(quantityBox.getValue()), 1, SynthesisRoutePlanner.MAX_QUANTITY);
        } catch (NumberFormatException ignored) {
            return 1;
        }
    }

    private void adjustQty(int delta) {
        quantityBox.setValue(Integer.toString(Math.clamp(requestedQty() + delta, 1, SynthesisRoutePlanner.MAX_QUANTITY)));
    }

    private void reloadCatalogue() {
        shownCatalogue = ClientChemistry.current();
        shownResearchRev = ClientResearchState.revision();
        shownFamiliesRev = ClientResearchFamilies.revision();
        shownLanguage = net.minecraft.locale.Language.getInstance();
        allTargets = TerminalBatchPlanner.listTargets(
                shownCatalogue,
                id -> {
                    Identifier k = Identifier.tryParse(id);
                    return k != null && BuiltInRegistries.ITEM.containsKey(k);
                },
                id -> {
                    Identifier k = Identifier.tryParse(id);
                    return k != null && BuiltInRegistries.FLUID.containsKey(k);
                },
                ClientResearchState::known,
                ClientResearchState::knownSubstance,
                ClientResearchState.enabled()).stream()
                .sorted(Comparator.comparing(CatalogTarget::unlocked).reversed()
                        .thenComparing(t -> targetDisplayName(t).getString(), String.CASE_INSENSITIVE_ORDER))
                .toList();

        if (!initializedSelection && initialId != null && !initialId.isEmpty()) {
            initializedSelection = true;
            selectTargetById(initialKind, initialId, initialPhase);
        }
        applyFilter();
    }

    private void selectTargetById(@Nullable TargetKind kind, String id, @Nullable String phase) {
        String canonical = kind == TargetKind.SYNTHESIS_ITEM
                ? shownCatalogue.synthesisPolicy().canonicalTarget(id)
                : id;
        CatalogTarget match = null;
        for (CatalogTarget t : allTargets) {
            if (kind != null && t.kind() != kind) continue;
            if (t.id().equals(id) || t.id().equals(canonical)) {
                if (phase == null || phase.isEmpty() || t.phase().equalsIgnoreCase(phase)) {
                    match = t;
                    break;
                }
            }
        }
        if (match != null) {
            selected = match;
            nonSynthItemId = null;
        } else if (kind == TargetKind.SYNTHESIS_ITEM) {
            selected = null;
            nonSynthItemId = id;
        }
    }

    private void applyFilter() {
        String q = search == null ? "" : search.getValue().strip().toLowerCase(Locale.ROOT);
        filteredTargets = allTargets.stream()
                .filter(t -> switch (activeFilter) {
                    case ALL -> true;
                    case MATERIALS -> t.kind() != TargetKind.SUBSTANCE;
                    case SUBSTANCES -> t.kind() == TargetKind.SUBSTANCE;
                })
                .filter(t -> q.isEmpty()
                        || targetDisplayName(t).getString().toLowerCase(Locale.ROOT).contains(q)
                        || t.id().toLowerCase(Locale.ROOT).contains(q)
                        || (t.kind() == TargetKind.SUBSTANCE
                                && SubstanceLabels.matchesSymbol(SubstanceLabels.iconLabel(t.id()), q)))
                .toList();

        targetScroll.setSize(filteredTargets.size());
        if (nonSynthItemId == null) {
            int idx = -1;
            if (selected != null) {
                for (int i = 0; i < filteredTargets.size(); i++) {
                    CatalogTarget c = filteredTargets.get(i);
                    if (c.kind() == selected.kind() && c.id().equals(selected.id()) && c.phase().equals(selected.phase())) {
                        idx = i;
                        break;
                    }
                }
            }
            if (idx >= 0) {
                targetScroll.select(idx);
                selected = filteredTargets.get(idx);
            } else if (!filteredTargets.isEmpty() && selected == null) {
                targetScroll.select(0);
                selected = filteredTargets.getFirst();
            }
        }
        recomputePlan();
    }

    private void selectRow(int visibleRow) {
        int idx = targetScroll.offset() + visibleRow;
        if (idx < 0 || idx >= filteredTargets.size()) return;
        targetScroll.select(idx);
        nonSynthItemId = null;
        selected = filteredTargets.get(idx);
        detailScroll.reset();
        recomputePlan();
    }

    private void recomputePlan() {
        var ctx = ClientRouteContext.create(menu);
        if (nonSynthItemId != null) {
            currentPlan = SynthesisRoutePlanner.plan(ctx, TargetKind.SYNTHESIS_ITEM, nonSynthItemId, "", requestedQty());
        } else if (selected != null) {
            currentPlan = SynthesisRoutePlanner.plan(ctx, selected.kind(), selected.id(), selected.phase(), requestedQty());
        } else {
            currentPlan = null;
        }
        rebuildDetailRows();
        refreshWidgets();
    }

    private void rebuildDetailRows() {
        List<DetailRow> out = new ArrayList<>();
        int wrapW = Math.max(90, rightColWidth - 16);
        int iconWrapW = Math.max(70, rightColWidth - 36);
        if (currentPlan == null) {
            addWrappedText(out, tr("select_prompt"), UiPalette.MUTED, wrapW);
        } else if (currentPlan.status() == SynthesisRoutePlanner.Status.NOT_SYNTHESIZABLE) {
            addItemRow(out, tr("not_synthesizable.title", SubstanceNames.item(currentPlan.targetId())),
                    UiPalette.WARNING, currentPlan.targetId(), List.of(), false, iconWrapW);
            addWrappedText(out, tr("not_synthesizable.body"), UiPalette.TEXT, wrapW);
            addWrappedText(out, tr("not_synthesizable.hint"), UiPalette.MUTED, wrapW);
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
        detailRows = List.copyOf(out);
        int viewportH = Math.max(TEXT_LINE_H, (footerY - 5) - detailTop);
        detailScroll.setVisibleRows(tailVisibleRows(detailRows, viewportH));
        detailScroll.setSize(detailRows.size());
    }

    private static int tailVisibleRows(List<DetailRow> list, int viewportHeight) {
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

    public static Component formatSourceOption(SynthesisRoutePlanner.SubstanceSourceOption opt) {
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

    private @Nullable AcquisitionRoute feedableInventoryRoute() {
        if (currentPlan == null || currentPlan.status() != SynthesisRoutePlanner.Status.OK) return null;
        for (var route : currentPlan.quickRoutes()) {
            if (route.feedableFromInventory()) return route;
        }
        return null;
    }

    private boolean canDeriveHere() {
        boolean restricted = menu != null && menu.extras().has("researchRestricted")
                && menu.extras().get("researchRestricted").getAsBoolean();
        return menu != null && menu.kind() == MachineKind.ANALYZER
                && !restricted
                && currentPlan != null && currentPlan.unlock().locked()
                && currentPlan.unlock().derivable()
                && currentPlan.unlock().allSubstancesKnown()
                && !currentPlan.unlock().familyId().isEmpty();
    }

    private boolean canSelectInSynthesizer() {
        return menu != null && menu.kind().synthesis()
                && currentPlan != null && currentPlan.status() == SynthesisRoutePlanner.Status.OK
                && !currentPlan.unlock().locked()
                && (currentPlan.targetKind() == TargetKind.SYNTHESIS_ITEM || currentPlan.targetKind() == TargetKind.SYNTHESIS_FLUID);
    }

    private int unlockSampleCount(String itemId) {
        return ClientChemistry.current().profile(itemId)
                .map(dev.latrox.rematter.chemistry.MaterialProfile::itemCount)
                .orElse(1);
    }

    private boolean canFeedUnlockSample() {
        return currentPlan != null && currentPlan.unlock().locked()
                && currentPlan.unlock().bestOneItemInInventory()
                && !currentPlan.unlock().bestOneItemSample().isEmpty()
                && ClientRouteContext.canStartRemoteJobs(menu, minecraft != null ? minecraft.player : null);
    }

    private void triggerPrimaryAction() {
        if (currentPlan == null || currentPlan.status() != SynthesisRoutePlanner.Status.OK) return;
        if (canDeriveHere()) {
            ClientPacketDistributor.sendToServer(new MachineActionPayload(
                    menu.containerId, MachineActionPayload.Action.DERIVE, currentPlan.unlock().familyId(), 0L));
            onClose();
            return;
        }
        if (canFeedUnlockSample()) {
            String sampleId = currentPlan.unlock().bestOneItemSample();
            ClientPacketDistributor.sendToServer(new RouteJobPayload(
                    menu != null ? menu.containerId : -1,
                    RouteJobPayload.Action.FEED_UNLOCK_SAMPLE,
                    currentPlan.targetKind(), currentPlan.targetId(), currentPlan.phase(), requestedQty(),
                    List.of(new RouteJobPayload.FeedEntry(sampleId, unlockSampleCount(sampleId)))));
            return;
        }
        if (canSelectInSynthesizer() && !ClientRouteContext.canStartRemoteJobs(menu, minecraft.player)) {
            String choiceId = currentPlan.targetKind() == TargetKind.SYNTHESIS_FLUID
                    ? MachineChoices.fluidChoiceId(currentPlan.targetId()) : currentPlan.targetId();
            ClientPacketDistributor.sendToServer(new SelectProcessPayload(menu.containerId, choiceId));
            onClose();
            return;
        }
        var feedRoute = feedableInventoryRoute();
        boolean remoteReady = ClientRouteContext.canStartRemoteJobs(menu, minecraft != null ? minecraft.player : null);
        boolean stockComplete = menu != null && menu.stock().readable() && menu.stock().complete();
        if (remoteReady && stockComplete && !currentPlan.unlock().locked() && feedRoute != null && !currentPlan.deficitMatter().isEmpty()) {
            List<RouteJobPayload.FeedEntry> feeds = feedRoute.feedstocks().stream()
                    .filter(f -> !f.fluid() && f.count() > 0 && f.count() <= RouteJobPayload.FeedEntry.MAX_FEED_COUNT)
                    .limit(RouteJobPayload.MAX_FEEDS)
                    .map(f -> new RouteJobPayload.FeedEntry(f.id(), f.count()))
                    .toList();
            if (!feeds.isEmpty()) {
                ClientPacketDistributor.sendToServer(new RouteJobPayload(
                        menu != null ? menu.containerId : -1,
                        RouteJobPayload.Action.FEED_AND_START_JOB,
                        currentPlan.targetKind(), currentPlan.targetId(), currentPlan.phase(), requestedQty(), feeds));
                return;
            }
        }
        if (remoteReady && !currentPlan.unlock().locked()) {
            triggerNetworkJobOnly();
            return;
        }
        if (canSelectInSynthesizer()) {
            selectInLocalSynthesizer();
        }
    }

    private void selectInLocalSynthesizer() {
        if (!canSelectInSynthesizer()) return;
        String choiceId = currentPlan.targetKind() == TargetKind.SYNTHESIS_FLUID
                ? MachineChoices.fluidChoiceId(currentPlan.targetId()) : currentPlan.targetId();
        ClientPacketDistributor.sendToServer(new SelectProcessPayload(menu.containerId, choiceId));
        onClose();
    }

    private void triggerSecondaryAction() {
        if (secondarySelectsLocal) {
            selectInLocalSynthesizer();
        } else {
            triggerNetworkJobOnly();
        }
    }

    private boolean secondarySelectsLocal;

    private void triggerNetworkJobOnly() {
        if (currentPlan == null || currentPlan.status() != SynthesisRoutePlanner.Status.OK || currentPlan.unlock().locked()) return;
        ClientPacketDistributor.sendToServer(new RouteJobPayload(
                menu != null ? menu.containerId : -1,
                RouteJobPayload.Action.START_NETWORK_JOB,
                currentPlan.targetKind(), currentPlan.targetId(), currentPlan.phase(), requestedQty(), List.of()));
    }

    private void refreshWidgets() {
        for (int i = 0; i < filterButtons.size(); i++) {
            filterButtons.get(i).setSelected(FilterMode.values()[i] == activeFilter);
        }
        for (int i = 0; i < tabButtons.size(); i++) {
            tabButtons.get(i).setSelected(RouteTab.values()[i] == activeTab);
        }
        for (int i = 0; i < targetRows.size(); i++) {
            TargetRowButton btn = targetRows.get(i);
            int idx = targetScroll.offset() + i;
            CatalogTarget target = idx < filteredTargets.size() ? filteredTargets.get(idx) : null;
            btn.target = target;
            btn.visible = btn.active = target != null;
            if (target != null) {
                btn.setMessage(targetDisplayName(target));
            }
        }
        PinnedLabGoal choice = selected == null ? null : PinnedLabGoal.of(selected, requestedQty());
        boolean pinned = choice != null && choice.equals(PinnedLabGoal.current());
        pinButton.active = choice != null;
        pinButton.setSelected(pinned);
        pinButton.setMessage(Component.translatable(pinned ? "screen.rematter.lab.unpin" : "screen.rematter.lab.pin"));

        boolean remoteReady = ClientRouteContext.canStartRemoteJobs(menu, minecraft != null ? minecraft.player : null);
        boolean stockComplete = menu != null && menu.stock().readable() && menu.stock().complete();
        boolean ok = currentPlan != null && currentPlan.status() == SynthesisRoutePlanner.Status.OK;
        var feedRoute = feedableInventoryRoute();

        secondaryActionButton.visible = secondaryActionButton.active = false;
        secondarySelectsLocal = false;
        if (!ok) {
            primaryActionButton.active = false;
            primaryActionButton.setIcon(UiIcon.START);
            primaryActionButton.setMessage(tr("action.start_job"));
            primaryActionButton.setTooltip(Tooltip.create(tr("action.unavailable_hint")));
        } else if (canDeriveHere()) {
            primaryActionButton.active = true;
            primaryActionButton.setIcon(UiIcon.DERIVE);
            primaryActionButton.setMessage(tr("action.derive"));
            primaryActionButton.setTooltip(Tooltip.create(tr("action.derive_hint")));
        } else if (canFeedUnlockSample()) {
            String sampleId = currentPlan.unlock().bestOneItemSample();
            primaryActionButton.active = true;
            primaryActionButton.setIcon(UiIcon.LOAD);
            primaryActionButton.setMessage(tr("action.feed_sample"));
            primaryActionButton.setTooltip(Tooltip.create(tr("action.feed_sample_hint",
                    unlockSampleCount(sampleId), SubstanceNames.item(sampleId))));
        } else if (currentPlan.unlock().locked()) {
            primaryActionButton.active = false;
            primaryActionButton.setIcon(UiIcon.LOCKED);
            primaryActionButton.setMessage(tr("action.locked"));
            primaryActionButton.setTooltip(Tooltip.create(tr("action.locked_hint")));
        } else if (remoteReady && stockComplete && feedRoute != null && !currentPlan.deficitMatter().isEmpty()) {
            boolean pureDecompose = currentPlan.targetKind() == TargetKind.SUBSTANCE && feedRoute.isPureDecompose();
            primaryActionButton.active = true;
            primaryActionButton.setIcon(UiIcon.START);
            primaryActionButton.setMessage(tr("action.feed_and_start"));
            primaryActionButton.setTooltip(Tooltip.create(tr(pureDecompose ? "action.feed_decompose_hint" : "action.feed_and_start_hint")));
            if (canSelectInSynthesizer() && (menu == null || !menu.routeTerminalAvailable())) {
                secondarySelectsLocal = true;
                secondaryActionButton.setIcon(UiIcon.RECIPE);
                secondaryActionButton.setTooltip(Tooltip.create(tr("action.select_recipe_hint")));
            } else {
                secondaryActionButton.setIcon(UiIcon.CONFIRM);
                secondaryActionButton.setTooltip(Tooltip.create(tr("action.start_network_hint")));
            }
            secondaryActionButton.visible = secondaryActionButton.active = true;
        } else if (remoteReady) {
            primaryActionButton.active = true;
            primaryActionButton.setIcon(UiIcon.CONFIRM);
            primaryActionButton.setMessage(tr("action.start_job"));
            primaryActionButton.setTooltip(Tooltip.create(tr("action.start_job_hint")));
            if (canSelectInSynthesizer()) {
                secondarySelectsLocal = true;
                secondaryActionButton.setIcon(UiIcon.RECIPE);
                secondaryActionButton.setTooltip(Tooltip.create(tr("action.select_recipe_hint")));
                secondaryActionButton.visible = secondaryActionButton.active = true;
            }
        } else if (canSelectInSynthesizer()) {
            primaryActionButton.active = true;
            primaryActionButton.setIcon(UiIcon.RECIPE);
            primaryActionButton.setMessage(tr("action.select_recipe"));
            primaryActionButton.setTooltip(Tooltip.create(tr("action.select_recipe_hint")));
        } else {
            primaryActionButton.active = false;
            primaryActionButton.setIcon(UiIcon.START);
            primaryActionButton.setMessage(tr("action.start_job"));
            primaryActionButton.setTooltip(Tooltip.create(tr("action.need_terminal_hint")));
        }
    }

    @Override
    public void tick() {
        if (menu != null && (minecraft.player == null || minecraft.player.containerMenu != menu)) {
            onClose();
            return;
        }
        if (shownCatalogue != ClientChemistry.current()
                || shownResearchRev != ClientResearchState.revision()
                || shownFamiliesRev != ClientResearchFamilies.revision()
                || shownLanguage != net.minecraft.locale.Language.getInstance()) {
            reloadCatalogue();
            return;
        }
        if (++refreshTicks >= 20) {
            refreshTicks = 0;
            recomputePlan();
        }
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
        if (!stacked) {
            g.fill(0, 0, width, height, UiPalette.withAlpha(UiPalette.RECESS, 160));
        }
        int accent = accent();
        ScreenChrome.panel(g, left, top, panelWidth, panelHeight);
        ScreenChrome.icon(g, UiIcon.LOCATE, left + 6, top + 1, accent);
        ScreenChrome.text(g, font, title.getString(), left + 24, top + 5, panelWidth - 32, UiPalette.TEXT);
        g.fill(left + 8, top + 17, left + panelWidth - 8, top + 18, UiPalette.BORDER);
        g.fill(left + 8, top + 17, left + 82, top + 18, accent);

        // Left search inset + scrollbar
        ScreenChrome.inset(g, left + 8, top + 21, leftColWidth, 18);
        ScreenChrome.icon(g, UiIcon.SEARCH, left + 9, top + 22, UiPalette.MUTED);
        targetBar.extractRenderState(g);
        if (filteredTargets.isEmpty()) {
            ScreenChrome.twoLines(g, font, tr("no_matches").getString(), left + 12, listTop + 8, leftColWidth - 16, UiPalette.MUTED);
        }

        // Right quantity box
        ScreenChrome.text(g, font, tr("qty_short").getString(), rightColX, top + 26, 26, UiPalette.MUTED);
        ScreenChrome.inset(g, rightColX + 25, top + 21, 39, 18);

        // Right target banner strip (target icon + required substance badges, all EMI/JEI hoverable!)
        ScreenChrome.inset(g, rightColX, top + 60, rightColWidth, 20);
        badgeHits.clear();
        resourceHits.clear();
        if (currentPlan != null && currentPlan.status() == SynthesisRoutePlanner.Status.OK) {
            int bx = rightColX + 3;
            int by = top + 62;
            if (currentPlan.targetKind() == TargetKind.SYNTHESIS_ITEM) {
                ItemStack tStack = ClientRouteContext.resolveItemStack(currentPlan.targetId());
                if (!tStack.isEmpty()) {
                    if (inside(mx, my, bx, by, 18, 16)) {
                        g.fill(bx, by, bx + 18, by + 16, UiPalette.SURFACE_ACTIVE);
                    }
                    g.fakeItem(tStack, bx + 1, by);
                    resourceHits.add(new ResourceHit(bx, by, 18, 16, false, currentPlan.targetId(), List.of(), false));
                    bx += 20;
                    g.fill(bx, by + 2, bx + 1, by + 14, UiPalette.BORDER);
                    bx += 4;
                }
            } else if (currentPlan.targetKind() == TargetKind.SYNTHESIS_FLUID) {
                if (inside(mx, my, bx, by, 18, 16)) {
                    g.fill(bx, by, bx + 18, by + 16, UiPalette.SURFACE_ACTIVE);
                }
                ClientRouteContext.drawResourceIcon(g, true, currentPlan.targetId(), bx + 1, by, UiPalette.LIQUID);
                resourceHits.add(new ResourceHit(bx, by, 18, 16, true, currentPlan.targetId(), List.of(), false));
                bx += 20;
                g.fill(bx, by + 2, bx + 1, by + 14, UiPalette.BORDER);
                bx += 4;
            }
            for (var entry : currentPlan.requiredMatter().entrySet()) {
                SubstanceKey key = entry.getKey();
                String amt = Quantities.number(entry.getValue());
                int chipW = 20 + font.width(amt) + 4;
                if (bx + chipW > rightColX + rightColWidth - 4) break;
                if (inside(mx, my, bx, by, chipW, 16)) {
                    g.fill(bx, by, bx + chipW, by + 16, UiPalette.SURFACE_ACTIVE);
                }
                SubstanceIcon.draw(g, bx, by, key);
                g.text(font, amt, bx + 18, by + 4, phaseColor(key.phase()), false);
                badgeHits.add(new BadgeHit(bx, by, chipW, 16, key, entry.getValue()));
                bx += chipW + 2;
            }
        } else if (currentPlan != null && currentPlan.status() == SynthesisRoutePlanner.Status.NOT_SYNTHESIZABLE) {
            ScreenChrome.text(g, font, tr("allowlist_only").getString(), rightColX + 5, top + 66, rightColWidth - 10, UiPalette.WARNING);
        } else if (currentPlan != null && currentPlan.status() == SynthesisRoutePlanner.Status.BATCH_LIMIT_EXCEEDED) {
            ScreenChrome.text(g, font,
                    Component.translatable("screen.rematter.terminal.request.status.batch_limit_exceeded").getString(),
                    rightColX + 5, top + 66, rightColWidth - 10, UiPalette.WARNING);
        }

        // Right scrollable detail well with interactive icon rows
        int detailBottom = footerY - 5;
        int wellH = detailBottom - detailTop + 2;
        ScreenChrome.inset(g, rightColX, detailTop - 2, rightColWidth, wellH);
        int rowW = rightColWidth - 13;
        int y = detailTop;
        int drawn = 0;
        for (int i = detailScroll.offset(); i < detailRows.size(); i++) {
            DetailRow row = detailRows.get(i);
            if (drawn > 0 && y + row.height() > detailBottom) break;
            int rx = rightColX + 3;
            boolean hovered = row.interactive() && inside(mx, my, rx, y, rowW, row.height());
            if (hovered) {
                g.fill(rx, y, rx + rowW, y + row.height(), UiPalette.SURFACE_ACTIVE);
                g.fill(rx, y, rx + 2, y + row.height(), accent);
            }
            int iconY = y + Math.max(1, (row.height() - 16) / 2);
            int textStart = y + Math.max(2, (row.height() - row.lines().size() * TEXT_LINE_H) / 2 + 1);
            switch (row.kind()) {
                case TEXT -> {
                    if (!row.lines().isEmpty()) g.text(font, row.lines().getFirst(), rightColX + 5, y + 1, row.color(), false);
                }
                case ITEM -> {
                    ClientRouteContext.drawResourceIcon(g, false, row.resourceId(), rx + 3, iconY, row.color());
                    for (int li = 0; li < row.lines().size(); li++) {
                        g.text(font, row.lines().get(li), rx + 22, textStart + li * TEXT_LINE_H, row.color(), false);
                    }
                    resourceHits.add(new ResourceHit(rx, y, rowW, row.height(), false, row.resourceId(), row.variantIds(), row.allowRouteJump()));
                }
                case FLUID -> {
                    ClientRouteContext.drawResourceIcon(g, true, row.resourceId(), rx + 3, iconY, UiPalette.LIQUID);
                    for (int li = 0; li < row.lines().size(); li++) {
                        g.text(font, row.lines().get(li), rx + 22, textStart + li * TEXT_LINE_H, row.color(), false);
                    }
                    resourceHits.add(new ResourceHit(rx, y, rowW, row.height(), true, row.resourceId(), List.of(), row.allowRouteJump()));
                }
                case SUBSTANCE -> {
                    if (row.substanceKey() != null) {
                        SubstanceIcon.draw(g, rx + 3, iconY, row.substanceKey());
                        badgeHits.add(new BadgeHit(rx, y, rowW, row.height(), row.substanceKey(), row.substanceAmount()));
                    }
                    for (int li = 0; li < row.lines().size(); li++) {
                        g.text(font, row.lines().get(li), rx + 22, textStart + li * TEXT_LINE_H, row.color(), false);
                    }
                }
            }
            y += row.height();
            drawn++;
        }
        if (detailScroll.scrollable()) detailBar.extractRenderState(g);

        super.extractRenderState(g, mx, my, partial);

        // Rich tooltips (substance badge -> SubstanceDetails tooltip; item/fluid row -> full MC/mod/EMI tooltip!)
        var hoveredSub = substanceAt(mx, my);
        if (hoveredSub.isPresent()) {
            g.setComponentTooltipForNextFrame(font, SubstanceDetails.tooltip(hoveredSub.get(), true), mx, my);
            return;
        }
        var hoveredRes = resourceHitAt(mx, my);
        if (hoveredRes.isPresent()) {
            var h = hoveredRes.get();
            ClientRouteContext.renderResourceTooltip(minecraft, font, g, h.fluid(), h.id(), h.variants(), true, h.allowRouteJump(), mx, my);
            return;
        }
        // Left target list hover tooltip (shows real item tooltip + RMB/EMI keys)
        for (TargetRowButton row : targetRows) {
            if (row.visible && row.target != null && inside(mx, my, row.getX(), row.getY(), row.getWidth(), row.getHeight())) {
                if (row.target.kind() == TargetKind.SYNTHESIS_ITEM) {
                    ClientRouteContext.renderResourceTooltip(minecraft, font, g, false, row.target.id(), List.of(), false, false, mx, my);
                } else if (row.target.kind() == TargetKind.SYNTHESIS_FLUID) {
                    ClientRouteContext.renderResourceTooltip(minecraft, font, g, true, row.target.id(), List.of(), false, false, mx, my);
                }
                break;
            }
        }
    }

    private Optional<ResourceHit> resourceHitAt(double x, double y) {
        for (var hit : resourceHits) {
            if (x >= hit.x() && x < hit.x() + hit.w() && y >= hit.y() && y < hit.y() + hit.h()) {
                return Optional.of(hit);
            }
        }
        return Optional.empty();
    }

    @Override
    public Optional<SubstanceDetails.Hover> substanceAt(double x, double y) {
        for (var hit : badgeHits) {
            if (x >= hit.x() && x < hit.x() + hit.w() && y >= hit.y() && y < hit.y() + hit.h()) {
                return Optional.of(new SubstanceDetails.Hover(hit.key(), hit.amount()));
            }
        }
        for (TargetRowButton row : targetRows) {
            if (row.visible && row.target != null && row.target.kind() == TargetKind.SUBSTANCE
                    && inside(x, y, row.getX(), row.getY(), row.getWidth(), row.getHeight())) {
                SubstanceKey key = parseSubstanceKey(row.target.id(), row.target.phase());
                if (key != null) return Optional.of(new SubstanceDetails.Hover(key, 1000L));
            }
        }
        return Optional.empty();
    }

    @Override
    public Optional<ResourceHover> resourceAt(double x, double y) {
        var hit = resourceHitAt(x, y);
        if (hit.isPresent()) {
            return Optional.of(new ResourceHover(hit.get().fluid(), hit.get().id()));
        }
        for (TargetRowButton row : targetRows) {
            if (row.visible && row.target != null && row.target.kind() != TargetKind.SUBSTANCE
                    && inside(x, y, row.getX(), row.getY(), row.getWidth(), row.getHeight())) {
                return Optional.of(new ResourceHover(row.target.kind() == TargetKind.SYNTHESIS_FLUID, row.target.id()));
            }
        }
        return Optional.empty();
    }

    @Override public Rect2i substancePanelBounds() { return new Rect2i(left, top, panelWidth, panelHeight); }
    @Override public int substanceAccent() { return accent(); }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (inside(x, y, rightColX, detailTop - 2, rightColWidth, footerY - detailTop)) {
            detailScroll.wheel(dy);
            return true;
        }
        if (inside(x, y, left + 8, listTop, leftColWidth, targetScroll.visibleRows() * ROW_H)) {
            targetScroll.wheel(dy);
            refreshWidgets();
            return true;
        }
        return super.mouseScrolled(x, y, dx, dy);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (TextInputFocus.clickSearchInset(this, search, event, left + 8, top + 21, leftColWidth, 18)) return true;
        if (TextInputFocus.clickInset(this, quantityBox, event, rightColX + 25, top + 21, 39, 18)) return true;
        TextInputFocus.beforeMouseClick(this, event);
        if (detailBar.mouseClicked(event.x(), event.y(), event.button()) || targetBar.mouseClicked(event.x(), event.y(), event.button())) {
            refreshWidgets();
            return true;
        }

        // Click on interactive item/fluid rows in the right panel -> EMI/JEI recipes (LMB), uses (RMB), or Route jump (MMB)
        var resHit = resourceHitAt(event.x(), event.y());
        if (resHit.isPresent()) {
            var h = resHit.get();
            if (event.button() == 0) {
                if (ClientRouteContext.openViewerForResource(h.fluid(), h.id(), false)) return true;
            } else if (event.button() == 1) {
                if (ClientRouteContext.openViewerForResource(h.fluid(), h.id(), true)) return true;
            } else if (event.button() == 2 && h.allowRouteJump()) {
                selectTargetById(h.fluid() ? TargetKind.SYNTHESIS_FLUID : TargetKind.SYNTHESIS_ITEM, h.id(), "");
                detailScroll.reset();
                applyFilter();
                return true;
            }
        }

        // Right-click on a left target list item/fluid -> open EMI/JEI recipes directly
        if (event.button() == 1) {
            for (TargetRowButton row : targetRows) {
                if (row.visible && row.target != null && row.target.kind() != TargetKind.SUBSTANCE
                        && inside(event.x(), event.y(), row.getX(), row.getY(), row.getWidth(), row.getHeight())) {
                    if (ClientRouteContext.openViewerForResource(row.target.kind() == TargetKind.SYNTHESIS_FLUID, row.target.id(), false)) {
                        return true;
                    }
                }
            }
        }

        // Click on substance badges/rows -> SubstanceDetails (RMB), EMI/JEI recipes (LMB in detail well), or Route jump (MMB)
        var subHit = substanceAt(event.x(), event.y());
        if (subHit.isPresent()) {
            if (event.button() == 1) {
                SubstanceDetails.open(subHit.get(), accent());
                return true;
            } else if (event.button() == 0 && inside(event.x(), event.y(), rightColX, top + 60, rightColWidth, footerY - top - 62)) {
                if (SubstanceDetails.viewerAvailable()) {
                    SubstanceDetails.recipes(subHit.get());
                    return true;
                }
                SubstanceDetails.open(subHit.get(), accent());
                return true;
            } else if (event.button() == 2) {
                var k = subHit.get().key();
                selectTargetById(TargetKind.SUBSTANCE, k.id().toString(), k.phase().name().toLowerCase(Locale.ROOT));
                detailScroll.reset();
                applyFilter();
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (detailBar.mouseDragged(event.x(), event.y()) || targetBar.mouseDragged(event.x(), event.y())) {
            refreshWidgets();
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        return super.mouseReleased(event) | targetBar.mouseReleased() | detailBar.mouseReleased();
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.isEscape()) {
            onClose();
            return true;
        }
        if (quantityBox != null && quantityBox.canConsumeInput()) {
            if (quantityBox.keyPressed(event)) return true;
            if (event.key() != GLFW.GLFW_KEY_TAB) return true;
        }
        if (search != null && search.canConsumeInput()) {
            if (search.keyPressed(event)) return true;
            if (event.key() != GLFW.GLFW_KEY_TAB) return true;
        }
        switch (event.key()) {
            case GLFW.GLFW_KEY_PAGE_UP -> detailScroll.scroll(-detailScroll.visibleRows());
            case GLFW.GLFW_KEY_PAGE_DOWN -> detailScroll.scroll(detailScroll.visibleRows());
            case GLFW.GLFW_KEY_HOME -> detailScroll.setOffset(0);
            case GLFW.GLFW_KEY_END -> detailScroll.setOffset(detailScroll.maxOffset());
            default -> { return super.keyPressed(event); }
        }
        return true;
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (quantityBox != null && quantityBox.isFocused()) return quantityBox.charTyped(event);
        if (search != null && search.isFocused()) return search.charTyped(event);
        return super.charTyped(event);
    }

    private static Component targetLabel(RoutePlan plan) {
        return switch (plan.targetKind()) {
            case SYNTHESIS_ITEM -> SubstanceNames.item(plan.targetId());
            case SYNTHESIS_FLUID -> SubstanceNames.fluid(plan.targetId());
            case SUBSTANCE -> SubstanceNames.substance(plan.targetId(), plan.phase(), true);
        };
    }

    private static Component targetDisplayName(CatalogTarget t) {
        return switch (t.kind()) {
            case SUBSTANCE -> {
                SubstanceKey key = parseSubstanceKey(t.id(), t.phase());
                yield key != null ? SubstanceNames.labelled(key) : Component.literal(t.id());
            }
            case SYNTHESIS_ITEM -> SubstanceNames.item(t.id());
            case SYNTHESIS_FLUID -> SubstanceNames.fluid(t.id());
        };
    }

    private static @Nullable SubstanceKey parseSubstanceKey(String id, String phase) {
        try {
            return new SubstanceKey(SubstanceId.parse(id), Phase.valueOf(phase.toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private static int phaseColor(Phase phase) {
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

    private static boolean inside(double x, double y, int l, int t, int w, int h) {
        return x >= l && x < l + w && y >= t && y < t + h;
    }

    private final class TargetRowButton extends DarkButton {
        private @Nullable CatalogTarget target;

        TargetRowButton(Button.Builder builder) {
            super(builder, null, false);
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float partial) {
            if (target == null) return;
            boolean chosen = nonSynthItemId == null && selected != null
                    && selected.kind() == target.kind()
                    && selected.id().equals(target.id())
                    && selected.phase().equals(target.phase());
            ScreenChrome.raised(g, getX(), getY(), getWidth(), getHeight(), chosen || isHoveredOrFocused(), true);

            if (!target.unlocked()) {
                ScreenChrome.icon(g, UiIcon.LOCKED, getX() + 2, getY() + 1, UiPalette.MUTED);
            } else if (target.kind() == TargetKind.SUBSTANCE) {
                SubstanceKey key = parseSubstanceKey(target.id(), target.phase());
                if (key != null) SubstanceIcon.draw(g, getX() + 2, getY() + 1, key);
            } else if (target.kind() == TargetKind.SYNTHESIS_ITEM) {
                ClientRouteContext.drawResourceIcon(g, false, target.id(), getX() + 2, getY() + 1, UiPalette.TEXT);
            } else {
                ClientRouteContext.drawResourceIcon(g, true, target.id(), getX() + 2, getY() + 1, UiPalette.LIQUID);
            }

            int textColor = target.unlocked() ? UiPalette.TEXT : UiPalette.MUTED;
            ScreenChrome.text(g, font, getMessage().getString(), getX() + 20, getY() + 5, getWidth() - 24, textColor);
            if (chosen) {
                g.fill(getX() + 1, getY() + getHeight() - 2, getX() + getWidth() - 1, getY() + getHeight() - 1, accent());
            }
        }
    }
}
