package dev.latrox.rematter.client;

import static dev.latrox.rematter.client.UiPalette.*;

import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.client.ui.DarkButton;
import dev.latrox.rematter.client.ui.ScrollBar;
import dev.latrox.rematter.client.ui.ScrollModel;
import dev.latrox.rematter.content.MachineMenu;
import dev.latrox.rematter.content.MachineSnapshot.StockKey;
import dev.latrox.rematter.content.NetworkStockRulesSavedData;
import dev.latrox.rematter.content.NetworkStockRulesSavedData.StandingRule;
import dev.latrox.rematter.content.TerminalBatchPlanner;
import dev.latrox.rematter.content.TerminalBatchPlanner.CatalogTarget;
import dev.latrox.rematter.content.TerminalBatchPlanner.TargetKind;
import dev.latrox.rematter.network.ClientChemistry;
import dev.latrox.rematter.network.NetworkStockRulesPayload;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import org.jspecify.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/** Searchable central auto-stocking Standing Rules editor opened from a Matter Terminal. */
public final class NetworkStockRulesScreen extends SubstanceScreenLayer {
    private static final int W = 328, H = 212, ROW_H = 18;
    private static final long[] MIN_PRESETS = {1_000L, 10_000L, 50_000L, 250_000L};

    private final MachineMenu menu;
    private final int accent;
    private final ScrollModel scroll = new ScrollModel(8);
    private final ScrollBar bar = new ScrollBar(scroll);
    private final List<RowButton> rowButtons = new ArrayList<>();
    private final List<DarkButton> presetButtons = new ArrayList<>();

    private record Entry(String ruleId, TargetKind kind, String targetId, String phase,
                         @Nullable SubstanceKey substanceKey, String name, @Nullable StandingRule rule) {}

    private List<Entry> allEntries = List.of();
    private List<Entry> filtered = List.of();
    private @Nullable Entry focused;
    private EditBox search, minStockBox, batchSizeBox;
    private DarkButton enabledBtn, saveBtn, removeBtn, closeBtn;
    private boolean draftEnabled = true;
    private boolean updatingDraft;
    private int lastRulesRev = -1;
    private long lastResearchRev = -1L;
    private dev.latrox.rematter.chemistry.@Nullable ChemistryRegistry lastCatalogue;
    private int left, top, listX, listW, listTop, detailX, detailW;

    public NetworkStockRulesScreen(MachineMenu menu) {
        super(Component.translatable("screen.rematter.stock_rules.title"));
        this.menu = menu;
        this.accent = machineAccent(menu.kind());
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("screen.rematter.stock_rules." + key, args);
    }

    @Override
    protected void init() {
        rememberLayout();
        left = (width - W) / 2;
        top = (height - H) / 2;
        listX = left + 8;
        listW = 156;
        listTop = top + 42;
        detailX = listX + listW + 6;
        detailW = left + W - 8 - detailX;
        scroll.setVisibleRows(8);

        String prevSearch = search == null ? "" : search.getValue();
        search = addRenderableWidget(new EditBox(font, listX + 18, top + 25, listW - 22, 12, tr("search")));
        search.setMaxLength(128);
        search.setBordered(false);
        search.setTextColor(TEXT);
        search.setHint(tr("search").copy().withStyle(s -> s.withColor(MUTED & 0xffffff)));
        search.setValue(prevSearch);
        search.setResponder(v -> { scroll.reset(); rebuildFilter(); });

        rowButtons.clear();
        for (int i = 0; i < scroll.visibleRows(); i++) {
            int row = i;
            rowButtons.add(addRenderableWidget(new RowButton(Button.builder(Component.empty(), b -> selectRow(row))
                    .bounds(listX, listTop + i * ROW_H, listW - 7, ROW_H))));
        }
        bar.setBounds(listX + listW - 5, listTop, 5, scroll.visibleRows() * ROW_H);

        minStockBox = addRenderableWidget(new EditBox(font, detailX + 6, top + 56, detailW - 12, 16, tr("min_stock")));
        minStockBox.setMaxLength(13);
        minStockBox.setFilter(s -> s.matches("[0-9]*"));
        minStockBox.setTextColor(TEXT);
        minStockBox.setHint(Component.literal("10000"));

        batchSizeBox = addRenderableWidget(new EditBox(font, detailX + 6, top + 84, 58, 16, tr("batch_size")));
        batchSizeBox.setMaxLength(2);
        batchSizeBox.setFilter(s -> s.matches("[0-9]*"));
        batchSizeBox.setTextColor(TEXT);
        batchSizeBox.setHint(Component.literal("1"));

        enabledBtn = addRenderableWidget(DarkButton.labelIcon(
                draftEnabled ? UiIcon.STATUS_WORKING : UiIcon.STATUS_IDLE,
                tr("enabled_on"), tr("enabled_hint"),
                detailX + 70, top + 83, detailW - 76, 18, b -> {
                    draftEnabled = !draftEnabled;
                    refreshControls();
                }));
        enabledBtn.setAccent(accent);

        presetButtons.clear();
        int pw = (detailW - 16) / 2;
        for (int i = 0; i < MIN_PRESETS.length; i++) {
            long val = MIN_PRESETS[i];
            int col = i % 2;
            int row = i / 2;
            var btn = addRenderableWidget(DarkButton.labelIcon(
                    UiIcon.STOCK,
                    Component.literal(Quantities.compact(val)),
                    tr("preset_hint", Quantities.number(val)),
                    detailX + 6 + col * (pw + 4), top + 105 + row * 18, pw, 16,
                    b -> {
                        minStockBox.setValue(Long.toString(val));
                        saveSelected();
                    }));
            btn.setAccent(accent);
            presetButtons.add(btn);
        }

        saveBtn = addRenderableWidget(DarkButton.labelIcon(UiIcon.CONFIRM, tr("save"), tr("save_hint"),
                detailX + 6, top + 143, (detailW - 16) / 2, 18, b -> saveSelected()));
        saveBtn.setAccent(accent);

        removeBtn = addRenderableWidget(DarkButton.labelIcon(UiIcon.CLEAR, tr("remove"), tr("remove_hint"),
                detailX + 10 + (detailW - 16) / 2, top + 143, (detailW - 16) / 2, 18, b -> removeSelected()));
        removeBtn.setAccent(accent);

        closeBtn = addRenderableWidget(DarkButton.labelIcon(UiIcon.CANCEL, Component.translatable("screen.rematter.recipes.close"),
                Component.translatable("screen.rematter.recipes.close_hint"),
                detailX + detailW - 56, top + H - 24, 52, 18, b -> onClose()));
        closeBtn.setAccent(accent);

        rebuildEntries();
    }

    private void rebuildEntries() {
        boolean rulesChanged = lastRulesRev != ClientNetworkStockRules.revision();
        lastRulesRev = ClientNetworkStockRules.revision();
        lastResearchRev = ClientResearchState.revision();
        lastCatalogue = ClientChemistry.current();
        var ruleMap = new LinkedHashMap<String, StandingRule>();
        for (var r : ClientNetworkStockRules.rules()) ruleMap.put(r.id(), r);

        var targets = TerminalBatchPlanner.listTargets(
                lastCatalogue,
                id -> { var k = Identifier.tryParse(id); return k != null && BuiltInRegistries.ITEM.containsKey(k); },
                id -> { var k = Identifier.tryParse(id); return k != null && BuiltInRegistries.FLUID.containsKey(k); },
                ClientResearchState::known,
                ClientResearchState::knownSubstance,
                ClientResearchState.enabled());

        var entries = new LinkedHashMap<String, Entry>();
        for (StandingRule r : ruleMap.values()) {
            SubstanceKey sk = parseSubstance(r.targetKind(), r.targetId(), r.phase());
            entries.put(r.id(), new Entry(r.id(), r.targetKind(), r.targetId(), r.phase(), sk, displayName(r.targetKind(), r.targetId(), r.phase(), sk), r));
        }
        for (CatalogTarget t : targets) {
            if (!t.unlocked() || t.kind() != TargetKind.SUBSTANCE) continue;
            String key = StandingRule.keyFor(t.kind(), t.id(), t.phase());
            if (entries.containsKey(key)) continue;
            SubstanceKey sk = parseSubstance(t.kind(), t.id(), t.phase());
            entries.put(key, new Entry(key, t.kind(), t.id(), t.phase(), sk, displayName(t.kind(), t.id(), t.phase(), sk), null));
        }

        allEntries = entries.values().stream()
                .sorted(Comparator.comparing((Entry e) -> e.rule() == null)
                        .thenComparing(e -> e.rule() != null && !e.rule().enabled())
                        .thenComparing(Entry::name, String.CASE_INSENSITIVE_ORDER))
                .toList();

        if (focused != null) {
            String prevId = focused.ruleId();
            var prevRule = focused.rule();
            focused = allEntries.stream().filter(e -> e.ruleId().equals(prevId)).findFirst().orElse(null);
            if (focused != null && rulesChanged && !java.util.Objects.equals(prevRule, focused.rule())) {
                loadFocus(focused);
            }
        }
        rebuildFilter();
    }

    private void rebuildFilter() {
        String q = search == null ? "" : search.getValue().strip().toLowerCase(Locale.ROOT);
        filtered = allEntries.stream()
                .filter(e -> q.isEmpty()
                        || e.name().toLowerCase(Locale.ROOT).contains(q)
                        || e.targetId().toLowerCase(Locale.ROOT).contains(q)
                        || (e.substanceKey() != null && SubstanceLabels.matchesSymbol(SubstanceLabels.iconLabel(e.targetId()), q)))
                .toList();
        scroll.setSize(filtered.size());
        if (filtered.isEmpty()) {
            focused = null;
        } else if (focused == null) {
            loadFocus(filtered.getFirst());
        } else {
            String currentId = focused.ruleId();
            var match = filtered.stream().filter(e -> e.ruleId().equals(currentId)).findFirst().orElse(null);
            if (match != null) {
                // Keep the user's edited draft intact while the selected target remains in the filtered list.
                focused = match;
            } else {
                loadFocus(filtered.getFirst());
            }
        }
        refreshControls();
    }

    private void selectRow(int row) {
        int idx = scroll.offset() + row;
        if (idx < 0 || idx >= filtered.size()) return;
        loadFocus(filtered.get(idx));
        refreshControls();
    }

    private void loadFocus(Entry entry) {
        focused = entry;
        updatingDraft = true;
        if (entry.rule() != null) {
            minStockBox.setValue(Long.toString(entry.rule().minStock()));
            batchSizeBox.setValue(Integer.toString(entry.rule().batchSize()));
            draftEnabled = entry.rule().enabled();
        } else {
            minStockBox.setValue(entry.kind() == TargetKind.SUBSTANCE ? "10000" : "64");
            batchSizeBox.setValue("1");
            draftEnabled = true;
        }
        updatingDraft = false;
    }

    private void saveSelected() {
        if (focused == null) return;
        long minStock = parseLong(minStockBox.getValue(), 1L, NetworkStockRulesSavedData.MAX_MIN_STOCK, 1_000L);
        int batchSize = (int) parseLong(batchSizeBox.getValue(), 1L, NetworkStockRulesSavedData.MAX_BATCH_SIZE, 1L);
        var rule = new StandingRule(focused.ruleId(), focused.kind(), focused.targetId(), focused.phase(), minStock, batchSize, draftEnabled);
        if (!rule.valid()) return;
        ClientPacketDistributor.sendToServer(new NetworkStockRulesPayload.UpsertRule(menu.containerId, rule));
    }

    private void removeSelected() {
        if (focused == null || focused.rule() == null) return;
        ClientPacketDistributor.sendToServer(new NetworkStockRulesPayload.RemoveRule(menu.containerId, focused.ruleId()));
    }

    private static long parseLong(String raw, long min, long max, long fallback) {
        if (raw == null || raw.isEmpty()) return fallback;
        try {
            return Math.clamp(Long.parseLong(raw), min, max);
        } catch (NumberFormatException ignored) {
            return max;
        }
    }

    private void refreshControls() {
        boolean canEdit = menu.canManageSecurity();
        boolean hasFocus = focused != null;
        minStockBox.active = canEdit && hasFocus;
        batchSizeBox.active = canEdit && hasFocus;
        enabledBtn.active = canEdit && hasFocus;
        enabledBtn.setIcon(draftEnabled ? UiIcon.STATUS_WORKING : UiIcon.STATUS_IDLE);
        enabledBtn.setMessage(tr(draftEnabled ? "enabled_on" : "enabled_off"));
        enabledBtn.setSelected(draftEnabled);
        saveBtn.active = canEdit && hasFocus;
        removeBtn.active = canEdit && hasFocus && focused.rule() != null;
        for (var p : presetButtons) p.active = canEdit && hasFocus;
        for (int i = 0; i < rowButtons.size(); i++) {
            int idx = scroll.offset() + i;
            var btn = rowButtons.get(i);
            btn.entry = idx < filtered.size() ? filtered.get(idx) : null;
            btn.visible = btn.active = btn.entry != null;
            btn.selected = btn.entry != null && focused != null && btn.entry.ruleId().equals(focused.ruleId());
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (lastRulesRev != ClientNetworkStockRules.revision()
                || lastResearchRev != ClientResearchState.revision()
                || lastCatalogue != ClientChemistry.current()) {
            rebuildEntries();
        }
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float partial) {
        super.extractBackground(g, mx, my, partial);
        ScreenChrome.panel(g, left, top, W, H);
        g.fill(left + 8, top + 17, left + W - 8, top + 18, BORDER);
        g.fill(left + 8, top + 17, left + 64, top + 18, accent);
        ScreenChrome.inset(g, listX, top + 21, listW, 18);
        ScreenChrome.icon(g, UiIcon.SEARCH, listX + 1, top + 22, MUTED);
        ScreenChrome.inset(g, detailX, top + 21, detailW, H - 52);
        bar.extractRenderState(g);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
        super.extractRenderState(g, mx, my, partial);
        ScreenChrome.text(g, font, title.getString(), left + 8, top + 6, W - 16, TEXT);
        if (focused != null) {
            int tx = detailX + 6;
            if (focused.substanceKey() != null) {
                SubstanceIcon.draw(g, tx, top + 26, focused.substanceKey());
                tx += 20;
            }
            ScreenChrome.text(g, font, focused.name(), tx, top + 28, detailX + detailW - tx - 6, TEXT);
            ScreenChrome.text(g, font, tr("min_stock").getString(), detailX + 6, top + 46, detailW - 12, MUTED);
            ScreenChrome.text(g, font, tr("batch_size").getString(), detailX + 6, top + 74, 60, MUTED);
            long live = currentStockFor(focused);
            String liveText = live < 0L ? "—" : Quantities.compact(live);
            ScreenChrome.text(g, font, tr("live_stock", liveText).getString(),
                    detailX + 6, top + 165, detailW - 12, live >= 0L ? ACCENT_BRIGHT : MUTED);
            if (!menu.canManageSecurity()) {
                ScreenChrome.text(g, font, tr("read_only").getString(), detailX + 6, top + 176, detailW - 12, WARNING);
            }
        } else {
            ScreenChrome.text(g, font, tr("select_hint").getString(), detailX + 6, top + 30, detailW - 12, MUTED);
        }
    }

    private long currentStockFor(Entry entry) {
        if (entry.substanceKey() == null || !menu.stock().readable()) return -1L;
        var key = new StockKey(entry.targetId(), entry.phase());
        for (var e : menu.stock().entries()) {
            if (e.key().equals(key)) return e.amount();
        }
        return menu.stock().complete() ? 0L : -1L;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (x >= listX && x < listX + listW && y >= listTop && y < listTop + scroll.visibleRows() * ROW_H) {
            scroll.wheel(dy);
            refreshControls();
            return true;
        }
        return super.mouseScrolled(x, y, dx, dy);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (TextInputFocus.clickSearchInset(this, search, event, listX, top + 21, listW, 18)) return true;
        if (TextInputFocus.clickInset(this, minStockBox, event, detailX + 6, top + 56, detailW - 12, 16)) return true;
        if (TextInputFocus.clickInset(this, batchSizeBox, event, detailX + 6, top + 84, 58, 16)) return true;
        TextInputFocus.beforeMouseClick(this, event);
        if (bar.mouseClicked(event.x(), event.y(), event.button())) {
            refreshControls();
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (bar.mouseDragged(event.x(), event.y())) {
            refreshControls();
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        boolean changed = bar.mouseReleased();
        return super.mouseReleased(event) || changed;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (!event.isEscape() && (search.canConsumeInput() || minStockBox.canConsumeInput() || batchSizeBox.canConsumeInput())) {
            if (event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER) {
                if (minStockBox.isFocused() || batchSizeBox.isFocused()) saveSelected();
                TextInputFocus.blur(this, minStockBox);
                TextInputFocus.blur(this, batchSizeBox);
                return true;
            }
            if (search.isFocused() && search.keyPressed(event)) return true;
            if (minStockBox.isFocused() && minStockBox.keyPressed(event)) return true;
            if (batchSizeBox.isFocused() && batchSizeBox.keyPressed(event)) return true;
            if (event.key() != GLFW.GLFW_KEY_TAB) return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (search.isFocused()) return search.charTyped(event);
        if (minStockBox.isFocused()) return minStockBox.charTyped(event);
        if (batchSizeBox.isFocused()) return batchSizeBox.charTyped(event);
        return super.charTyped(event);
    }

    @Override
    public Optional<SubstanceDetails.Hover> substanceAt(double x, double y) {
        for (var btn : rowButtons) {
            if (btn.visible && btn.entry != null && btn.entry.substanceKey() != null && btn.isMouseOver(x, y)) {
                long stock = currentStockFor(btn.entry);
                return Optional.of(stock >= 0L
                        ? new SubstanceDetails.Hover(btn.entry.substanceKey(), stock)
                        : SubstanceDetails.Hover.unknownAmount(btn.entry.substanceKey()));
            }
        }
        return Optional.empty();
    }

    @Override
    public Rect2i substancePanelBounds() {
        return new Rect2i(left, top, W, H);
    }

    private static @Nullable SubstanceKey parseSubstance(TargetKind kind, String id, String phase) {
        if (kind != TargetKind.SUBSTANCE) return null;
        try {
            return new SubstanceKey(SubstanceId.parse(id), Phase.valueOf(phase.toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static String displayName(TargetKind kind, String id, String phase, @Nullable SubstanceKey sk) {
        if (sk != null) return SubstanceNames.labelled(sk).getString();
        Identifier parsed = Identifier.tryParse(id);
        if (kind == TargetKind.SYNTHESIS_ITEM && parsed != null && BuiltInRegistries.ITEM.containsKey(parsed)) {
            return new ItemStack(BuiltInRegistries.ITEM.getValue(parsed)).getHoverName().getString();
        }
        if (kind == TargetKind.SYNTHESIS_FLUID && parsed != null && BuiltInRegistries.FLUID.containsKey(parsed)) {
            return BuiltInRegistries.FLUID.getValue(parsed).getFluidType().getDescription().getString();
        }
        return id;
    }

    private final class RowButton extends Button {
        private @Nullable Entry entry;
        private boolean selected;

        private RowButton(Builder builder) { super(builder); }

        @Override
        protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float partial) {
            if (entry == null) return;
            ScreenChrome.raised(g, getX(), getY(), getWidth(), getHeight(), selected || isHoveredOrFocused(), true);
            int textX = getX() + 4;
            if (entry.substanceKey() != null) {
                SubstanceIcon.draw(g, getX() + 1, getY() + 1, entry.substanceKey());
                textX = getX() + 20;
            } else if (entry.kind() == TargetKind.SYNTHESIS_ITEM) {
                Identifier id = Identifier.tryParse(entry.targetId());
                if (id != null && BuiltInRegistries.ITEM.containsKey(id)) {
                    g.item(new ItemStack(BuiltInRegistries.ITEM.getValue(id)), getX() + 1, getY() + 1);
                    textX = getX() + 20;
                }
            }
            String badge = entry.rule() == null ? "" : Quantities.compact(entry.rule().minStock());
            int badgeW = badge.isEmpty() ? 0 : font.width(badge) + 6;
            if (!badge.isEmpty()) {
                int col = entry.rule().enabled() ? ACCENT_BRIGHT : MUTED;
                ScreenChrome.text(g, font, badge, getX() + getWidth() - badgeW + 2, getY() + 5, badgeW, col);
            }
            ScreenChrome.text(g, font, entry.name(), textX, getY() + 5, Math.max(16, getWidth() - (textX - getX()) - badgeW - 2),
                    entry.rule() != null ? TEXT : MUTED);
            if (selected) {
                g.fill(getX() + 1, getY() + getHeight() - 2, getX() + getWidth() - 1, getY() + getHeight() - 1, accent);
            }
        }
    }
}
