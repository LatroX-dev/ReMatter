package dev.latrox.rematter.client;

import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ReservedSubstances;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.client.ui.DarkButton;
import dev.latrox.rematter.client.ui.ScrollBar;
import dev.latrox.rematter.client.ui.ScrollModel;
import dev.latrox.rematter.content.CellPartitionData;
import dev.latrox.rematter.content.CustomNames;
import dev.latrox.rematter.content.MachineKind;
import dev.latrox.rematter.content.MatterMonitorBlockEntity;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.AlertLevel;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.DisplayMode;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.StorageFilter;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.ThresholdMode;
import dev.latrox.rematter.content.MatterMonitorMenu;
import dev.latrox.rematter.content.MatterMonitorOptions;
import dev.latrox.rematter.content.MatterMonitorWall;
import dev.latrox.rematter.network.ClientChemistry;
import dev.latrox.rematter.network.MatterMonitorPayload;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import org.anti_ad.mc.ipn.api.IPNIgnore;
import org.anti_ad.mc.ipn.api.IPNPlayerSideOnly;
import org.jspecify.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * Four-tab configuration console for the wall-mounted Matter Monitor telemetry display
 * (Target & Mode, Display & Ore-Gen Graph, Wall/Grid & Alerts, and Device/Security).
 */
@IPNIgnore
@IPNPlayerSideOnly
public final class MatterMonitorScreen extends AbstractContainerScreen<MatterMonitorMenu>
        implements SubstanceHoverProvider {
    private static final int WIDTH = 248;
    private static final int HEIGHT = 232;
    private static final int COLUMNS = 12;
    private static final int ROWS = 6;
    private static final int GRID_X = 12;
    private static final int GRID_Y = 88;
    private static final int PITCH = 18;
    private static final int ACCENT = UiPalette.machineAccent(MachineKind.TERMINAL);

    private static final int TAB_TARGET = 0;
    private static final int TAB_DISPLAY = 1;
    private static final int TAB_WALL_ALERTS = 2;
    private static final int TAB_DEVICE = 3;

    private final ScrollModel scroll = new ScrollModel(ROWS);
    private final ScrollBar bar = new ScrollBar(scroll);
    private final List<SubstanceTile> tiles = new ArrayList<>();

    private DarkButton targetTab, displayTab, wallAlertTab, deviceTab;
    // Tab 0: Target & Mode
    private DarkButton modeButton, clearButton;
    private DarkButton storageFilterButton, storageSlotButton, clearRemoteButton;
    private EditBox searchBox;
    // Tab 1: Display & Graph
    private EditBox titleBox;
    private DarkButton saveTitleButton, showHeaderButton;
    private DarkButton accentButton, valueFormatButton;
    private DarkButton textDensityButton, showTrendButton;
    private DarkButton showBarButton, showGraphButton;
    private DarkButton graphScaleButton, graphWindowButton;
    private DarkButton listSortButton, listRowsButton;
    // Tab 2: Wall, Grid & Alerts
    private DarkButton wallLinkButton, gridModeButton, gridWidthButton, gridHeightButton;
    private DarkButton lockCycleButton;
    private DarkButton thresholdButton, warnButton, critButton;
    private DarkButton redstoneButton, redstoneRuleButton, alertPulseButton;
    // Tab 3: Device & Security
    private DeviceGeneralPanel devicePanel;

    private int activeTab = TAB_TARGET;
    private boolean titleBoxDirty;
    private boolean updatingTitleBox;
    private String lastSyncedTitle = "";
    private ChemistryRegistry catalogue;
    private List<SubstanceKey> filtered = List.of();
    private @Nullable SubstanceKey lastTarget;
    private DisplayMode lastMode = DisplayMode.SUBSTANCE;
    private List<SubstanceKey> lastWatchlist = List.of();

    public MatterMonitorScreen(MatterMonitorMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, WIDTH, HEIGHT);
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("screen.rematter.matter_monitor." + key, args);
    }

    private boolean isShiftHeld() {
        return minecraft != null && minecraft.hasShiftDown();
    }

    @Override
    protected void init() {
        super.init();
        leftPos = Math.max(23, leftPos);

        // Left-side 4 tabs (rows 0..3)
        targetTab = addRenderableWidget(DarkButton.icon(UiIcon.MONITOR, title, tr("tab_hint"),
                leftPos - 22, topPos + 18, 24, 22, b -> switchTab(TAB_TARGET)));
        displayTab = addRenderableWidget(DarkButton.icon(UiIcon.PREVIEW, tr("tab_display"), tr("tab_display_hint"),
                leftPos - 22, topPos + 42, 24, 22, b -> switchTab(TAB_DISPLAY)));
        wallAlertTab = addRenderableWidget(DarkButton.icon(UiIcon.REDSTONE, tr("tab_wall_alerts"), tr("tab_wall_alerts_hint"),
                leftPos - 22, topPos + 66, 24, 22, b -> switchTab(TAB_WALL_ALERTS)));
        deviceTab = DeviceGeneralPanel.createSettingsTab(this::addRenderableWidget, leftPos, topPos, 3, ACCENT,
                () -> switchTab(TAB_DEVICE));

        devicePanel = new DeviceGeneralPanel(font, this::addRenderableWidget, leftPos + 8, topPos + 20, imageWidth - 16, ACCENT, title,
                menu::securityMode, menu::canManageSecurity, () -> true,
                forward -> clickButton(forward ? MatterMonitorMenu.CYCLE_SECURITY : MatterMonitorMenu.CYCLE_SECURITY_BACK),
                menu::customName,
                this::sendRename,
                null, null);

        // === TAB 0: Target & Mode ===
        modeButton = addRenderableWidget(DarkButton.labelIcon(
                displayModeIcon(menu.displayMode()),
                tr("mode." + menu.displayMode().id()),
                tr("mode_hint." + menu.displayMode().id()),
                leftPos + 12, topPos + 42, 200, 18,
                b -> {
                    DisplayMode next = isShiftHeld()
                            ? DisplayMode.values()[Math.floorMod(menu.displayMode().ordinal() - 1, DisplayMode.values().length)]
                            : menu.displayMode().next();
                    sendConfig(next, menu.target(), menu.thresholdMode(),
                            menu.warnThreshold(), menu.critThreshold(), menu.showBar(), menu.redstoneAlarm(),
                            menu.storageFilter(), menu.storageSlot(), menu.watchlist(), menu.options());
                }));
        modeButton.setAccent(ACCENT);

        clearButton = addRenderableWidget(DarkButton.icon(UiIcon.CLEAR, tr("clear"), tr("clear_hint"),
                leftPos + 216, topPos + 42, 20, 18,
                b -> sendConfig(menu.displayMode(), null, menu.thresholdMode(),
                        menu.warnThreshold(), menu.critThreshold(), menu.showBar(), menu.redstoneAlarm(),
                        menu.storageFilter(), menu.storageSlot(), List.of(), menu.options())));
        clearButton.setAccent(ACCENT);

        storageFilterButton = addRenderableWidget(DarkButton.create(
                tr("storage_filter." + menu.storageFilter().id()),
                tr("storage_filter_hint"),
                leftPos + 12, topPos + 64, 102, 16,
                b -> {
                    StorageFilter next = isShiftHeld() ? menu.storageFilter().previous() : menu.storageFilter().next();
                    sendConfig(menu.displayMode(), menu.target(), menu.thresholdMode(),
                            menu.warnThreshold(), menu.critThreshold(), menu.showBar(), menu.redstoneAlarm(),
                            next, menu.storageSlot(), menu.watchlist(), menu.options());
                }));
        storageFilterButton.setAccent(ACCENT);

        storageSlotButton = addRenderableWidget(DarkButton.create(
                slotLabel(menu.storageSlot()),
                tr("storage_slot_hint"),
                leftPos + 118, topPos + 64, 62, 16,
                b -> {
                    int total = MatterMonitorBlockEntity.MAX_STORAGE_SLOT + 1;
                    int next = Math.floorMod(menu.storageSlot() + (isShiftHeld() ? -1 : 1), total);
                    sendConfig(menu.displayMode(), menu.target(), menu.thresholdMode(),
                            menu.warnThreshold(), menu.critThreshold(), menu.showBar(), menu.redstoneAlarm(),
                            menu.storageFilter(), next, menu.watchlist(), menu.options());
                }));
        storageSlotButton.setAccent(ACCENT);

        clearRemoteButton = addRenderableWidget(DarkButton.create(
                tr("unlink_remote"),
                tr("unlink_remote_hint"),
                leftPos + 184, topPos + 64, 52, 16,
                b -> clickButton(MatterMonitorMenu.CLEAR_REMOTE_TARGET)));
        clearRemoteButton.setAccent(UiPalette.WARNING);

        String q = searchBox == null ? "" : searchBox.getValue();
        searchBox = addRenderableWidget(new EditBox(font, leftPos + 30, topPos + 68, 200, 12, tr("search")));
        searchBox.setMaxLength(128);
        searchBox.setBordered(false);
        searchBox.setTextColor(UiPalette.TEXT);
        searchBox.setHint(tr("search").copy().withStyle(s -> s.withColor(UiPalette.MUTED & (UiPalette.WHITE >>> 8))));
        searchBox.setValue(q);
        searchBox.setResponder(v -> { scroll.reset(); rebuild(); });

        tiles.clear();
        for (int i = 0; i < COLUMNS * ROWS; i++) {
            int idx = i;
            tiles.add(addRenderableWidget(new SubstanceTile(Button.builder(Component.empty(), b -> selectTile(idx))
                    .bounds(leftPos + GRID_X + (i % COLUMNS) * PITCH, topPos + GRID_Y + (i / COLUMNS) * PITCH, PITCH, PITCH))));
        }
        bar.setBounds(leftPos + GRID_X + COLUMNS * PITCH + 4, topPos + GRID_Y, 5, ROWS * PITCH);

        // === TAB 1: Display & Ore-Gen Graph ===
        String curTitle = titleBoxDirty && titleBox != null ? titleBox.getValue() : menu.customName();
        titleBox = addRenderableWidget(new EditBox(font, leftPos + 16, topPos + 46, 128, 10, tr("title_placeholder")));
        titleBox.setMaxLength(CustomNames.MAX_LENGTH);
        titleBox.setBordered(false);
        titleBox.setTextColor(UiPalette.TEXT);
        titleBox.setHint(tr("title_placeholder").copy().withStyle(s -> s.withColor(UiPalette.MUTED & (UiPalette.WHITE >>> 8))));
        updatingTitleBox = true;
        titleBox.setValue(curTitle);
        updatingTitleBox = false;
        titleBox.setResponder(v -> { if (!updatingTitleBox) titleBoxDirty = true; });
        lastSyncedTitle = menu.customName();

        saveTitleButton = addRenderableWidget(DarkButton.icon(UiIcon.CONFIRM, tr("save_title"), tr("save_title_hint"),
                leftPos + 150, topPos + 42, 18, 16, b -> commitTitleBox()));
        saveTitleButton.setAccent(ACCENT);

        showHeaderButton = addRenderableWidget(DarkButton.create(
                tr("header_on"), tr("header_hint"),
                leftPos + 172, topPos + 42, 64, 16,
                b -> sendOptions(menu.options().withShowHeader(!menu.options().showHeader()))));
        showHeaderButton.setAccent(ACCENT);

        accentButton = addRenderableWidget(DarkButton.create(
                tr("accent.auto"), tr("accent_hint"),
                leftPos + 12, topPos + 64, 110, 16,
                b -> sendOptions(menu.options().withAccentTheme(
                        isShiftHeld() ? menu.options().accentTheme().previous() : menu.options().accentTheme().next()))));
        accentButton.setAccent(ACCENT);

        valueFormatButton = addRenderableWidget(DarkButton.create(
                tr("format.both"), tr("format_hint"),
                leftPos + 126, topPos + 64, 110, 16,
                b -> sendOptions(menu.options().withValueFormat(
                        isShiftHeld() ? menu.options().valueFormat().previous() : menu.options().valueFormat().next()))));
        valueFormatButton.setAccent(ACCENT);

        textDensityButton = addRenderableWidget(DarkButton.create(
                tr("density.normal"), tr("density_hint"),
                leftPos + 12, topPos + 84, 110, 16,
                b -> sendOptions(menu.options().withTextDensity(
                        isShiftHeld() ? menu.options().textDensity().previous() : menu.options().textDensity().next()))));
        textDensityButton.setAccent(ACCENT);

        showTrendButton = addRenderableWidget(DarkButton.create(
                tr("trend_on"), tr("trend_hint"),
                leftPos + 126, topPos + 84, 110, 16,
                b -> sendOptions(menu.options().withShowTrend(!menu.options().showTrend()))));
        showTrendButton.setAccent(ACCENT);

        showBarButton = addRenderableWidget(DarkButton.create(
                tr("bar_on"), tr("bar_hint"),
                leftPos + 12, topPos + 104, 110, 16,
                b -> sendConfig(menu.displayMode(), menu.target(), menu.thresholdMode(),
                        menu.warnThreshold(), menu.critThreshold(), !menu.showBar(), menu.redstoneAlarm(),
                        menu.storageFilter(), menu.storageSlot(), menu.watchlist(), menu.options())));
        showBarButton.setAccent(ACCENT);

        showGraphButton = addRenderableWidget(DarkButton.create(
                tr("graph_on"), tr("graph_hint"),
                leftPos + 126, topPos + 104, 110, 16,
                b -> sendOptions(menu.options().withShowGraph(!menu.options().showGraph()))));
        showGraphButton.setAccent(ACCENT);

        graphScaleButton = addRenderableWidget(DarkButton.create(
                tr("graph_scale.fixed"), tr("graph_scale_hint"),
                leftPos + 12, topPos + 124, 110, 16,
                b -> sendOptions(menu.options().withGraphScale(menu.options().graphScale().next()))));
        graphScaleButton.setAccent(ACCENT);

        graphWindowButton = addRenderableWidget(DarkButton.create(
                tr("graph_window.normal"), tr("graph_window_hint"),
                leftPos + 126, topPos + 124, 110, 16,
                b -> sendOptions(menu.options().withGraphWindow(
                        isShiftHeld() ? menu.options().graphWindow().previous() : menu.options().graphWindow().next()))));
        graphWindowButton.setAccent(ACCENT);

        listSortButton = addRenderableWidget(DarkButton.create(
                tr("list_sort.highest"), tr("list_sort_hint"),
                leftPos + 12, topPos + 144, 110, 16,
                b -> sendOptions(menu.options().withListSort(
                        isShiftHeld() ? menu.options().listSort().previous() : menu.options().listSort().next()))));
        listSortButton.setAccent(ACCENT);

        listRowsButton = addRenderableWidget(DarkButton.create(
                tr("list_rows", 6), tr("list_rows_hint"),
                leftPos + 126, topPos + 144, 110, 16,
                b -> {
                    int span = MatterMonitorOptions.MAX_LIST_ROWS - MatterMonitorOptions.MIN_LIST_ROWS + 1;
                    int curIdx = menu.options().maxListRows() - MatterMonitorOptions.MIN_LIST_ROWS;
                    int nextRows = MatterMonitorOptions.MIN_LIST_ROWS + Math.floorMod(curIdx + (isShiftHeld() ? -1 : 1), span);
                    sendOptions(menu.options().withMaxListRows(nextRows));
                }));
        listRowsButton.setAccent(ACCENT);

        // === TAB 2: Wall, Grid & Alerts ===
        wallLinkButton = addRenderableWidget(DarkButton.create(
                tr("wall_linked"), tr("wall_link_hint"),
                leftPos + 12, topPos + 44, 64, 16,
                b -> clickButton(MatterMonitorMenu.TOGGLE_WALL_LINKED)));
        wallLinkButton.setAccent(ACCENT);

        gridModeButton = addRenderableWidget(DarkButton.create(
                tr("grid_auto"), tr("grid_mode_hint"),
                leftPos + 80, topPos + 44, 68, 16,
                b -> {
                    var o = menu.options();
                    if (o.hasExplicitGrid()) {
                        sendOptions(o.withGrid(0, 0));
                    } else {
                        sendOptions(o.withGrid(Math.clamp(menu.wallWidth(), 1, MatterMonitorWall.MAX_WIDTH),
                                Math.clamp(menu.wallHeight(), 1, MatterMonitorWall.MAX_HEIGHT)));
                    }
                }));
        gridModeButton.setAccent(ACCENT);

        gridWidthButton = addRenderableWidget(DarkButton.create(
                tr("grid_w", 1), tr("grid_w_hint"),
                leftPos + 152, topPos + 44, 40, 16,
                b -> {
                    var o = menu.options();
                    int baseW = o.hasExplicitGrid() ? o.gridWidth() : Math.clamp(menu.wallWidth(), 1, MatterMonitorWall.MAX_WIDTH);
                    int baseH = o.hasExplicitGrid() ? o.gridHeight() : Math.clamp(menu.wallHeight(), 1, MatterMonitorWall.MAX_HEIGHT);
                    int nextW = 1 + Math.floorMod((baseW - 1) + (isShiftHeld() ? -1 : 1), MatterMonitorWall.MAX_WIDTH);
                    sendOptions(o.withGrid(nextW, baseH));
                }));
        gridWidthButton.setAccent(ACCENT);

        gridHeightButton = addRenderableWidget(DarkButton.create(
                tr("grid_h", 1), tr("grid_h_hint"),
                leftPos + 196, topPos + 44, 40, 16,
                b -> {
                    var o = menu.options();
                    int baseW = o.hasExplicitGrid() ? o.gridWidth() : Math.clamp(menu.wallWidth(), 1, MatterMonitorWall.MAX_WIDTH);
                    int baseH = o.hasExplicitGrid() ? o.gridHeight() : Math.clamp(menu.wallHeight(), 1, MatterMonitorWall.MAX_HEIGHT);
                    int nextH = 1 + Math.floorMod((baseH - 1) + (isShiftHeld() ? -1 : 1), MatterMonitorWall.MAX_HEIGHT);
                    sendOptions(o.withGrid(baseW, nextH));
                }));
        gridHeightButton.setAccent(ACCENT);

        lockCycleButton = addRenderableWidget(DarkButton.create(
                tr("cycle_unlocked"), tr("cycle_lock_hint"),
                leftPos + 12, topPos + 64, 224, 16,
                b -> sendOptions(menu.options().withLockInWorldCycle(!menu.options().lockInWorldCycle()))));
        lockCycleButton.setAccent(UiPalette.AMBER);

        thresholdButton = addRenderableWidget(DarkButton.create(
                tr("threshold." + menu.thresholdMode().id()), tr("threshold_hint"),
                leftPos + 12, topPos + 92, 74, 16,
                b -> {
                    ThresholdMode nextMode = menu.thresholdMode().next();
                    int w = menu.warnThreshold();
                    int c = menu.critThreshold();
                    if (nextMode == ThresholdMode.HIGH_ALERT && w > c) {
                        if (w == 30 && c == 10) { w = 70; c = 90; }
                        else { int t = w; w = c; c = t; }
                    } else if (nextMode == ThresholdMode.LOW_ALERT && w < c) {
                        if (w == 70 && c == 90) { w = 30; c = 10; }
                        else { int t = w; w = c; c = t; }
                    }
                    sendConfig(menu.displayMode(), menu.target(), nextMode,
                            w, c, menu.showBar(), menu.redstoneAlarm(),
                            menu.storageFilter(), menu.storageSlot(), menu.watchlist(), menu.options());
                }));
        thresholdButton.setAccent(ACCENT);

        warnButton = addRenderableWidget(DarkButton.create(
                tr("warn_pct", menu.warnThreshold()), tr("warn_hint"),
                leftPos + 90, topPos + 92, 71, 16,
                b -> stepThreshold(true, 10)));
        warnButton.setAccent(UiPalette.AMBER);

        critButton = addRenderableWidget(DarkButton.create(
                tr("crit_pct", menu.critThreshold()), tr("crit_hint"),
                leftPos + 165, topPos + 92, 71, 16,
                b -> stepThreshold(false, 5)));
        critButton.setAccent(UiPalette.EMBER);

        redstoneButton = addRenderableWidget(DarkButton.create(
                tr("redstone_off"), tr("redstone_hint"),
                leftPos + 12, topPos + 112, 108, 16,
                b -> sendConfig(menu.displayMode(), menu.target(), menu.thresholdMode(),
                        menu.warnThreshold(), menu.critThreshold(), menu.showBar(), !menu.redstoneAlarm(),
                        menu.storageFilter(), menu.storageSlot(), menu.watchlist(), menu.options())));
        redstoneButton.setAccent(UiPalette.EMBER);

        redstoneRuleButton = addRenderableWidget(DarkButton.create(
                tr("redstone_rule.warn_crit"), tr("redstone_rule_hint"),
                leftPos + 124, topPos + 112, 112, 16,
                b -> sendOptions(menu.options().withRedstoneRule(
                        isShiftHeld() ? menu.options().redstoneRule().previous() : menu.options().redstoneRule().next()))));
        redstoneRuleButton.setAccent(UiPalette.EMBER);

        alertPulseButton = addRenderableWidget(DarkButton.create(
                tr("pulse_off"), tr("pulse_hint"),
                leftPos + 12, topPos + 132, 224, 16,
                b -> sendOptions(menu.options().withAlertPulse(!menu.options().alertPulse()))));
        alertPulseButton.setAccent(UiPalette.EMBER);

        lastTarget = menu.target();
        lastMode = menu.displayMode();
        lastWatchlist = menu.watchlist();
        rebuild();
    }

    private void switchTab(int nextTab) {
        if (activeTab == nextTab) return;
        activeTab = nextTab;
        if (activeTab != TAB_TARGET) TextInputFocus.blur(this, searchBox);
        if (activeTab != TAB_DISPLAY) TextInputFocus.blur(this, titleBox);
        refresh();
    }

    private void sendRename(String raw) {
        String clean = CustomNames.sanitize(raw);
        menu.setClientCustomName(clean);
        ClientPacketDistributor.sendToServer(new MatterMonitorPayload.Rename(menu.containerId, clean));
    }

    private void commitTitleBox() {
        if (titleBox == null) return;
        String clean = CustomNames.sanitize(titleBox.getValue());
        updatingTitleBox = true;
        titleBox.setValue(clean);
        updatingTitleBox = false;
        titleBoxDirty = false;
        lastSyncedTitle = clean;
        sendRename(clean);
        TextInputFocus.blur(this, titleBox);
    }

    private void clickButton(int action) {
        if (minecraft != null && minecraft.gameMode != null) {
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, action);
        }
    }

    private Component slotLabel(int slot) {
        return slot <= 0 ? tr("storage_slot_auto") : tr("storage_slot_num", slot);
    }

    private void stepThreshold(boolean isWarn, int step) {
        int delta = isShiftHeld() ? -step : step;
        if (isWarn) {
            int next = Math.floorMod(menu.warnThreshold() + delta, 105);
            if (next > 100) next = 100;
            sendConfig(menu.displayMode(), menu.target(), menu.thresholdMode(), next, menu.critThreshold(),
                    menu.showBar(), menu.redstoneAlarm(), menu.storageFilter(), menu.storageSlot(), menu.watchlist(), menu.options());
        } else {
            int next = Math.floorMod(menu.critThreshold() + delta, 105);
            if (next > 100) next = 100;
            sendConfig(menu.displayMode(), menu.target(), menu.thresholdMode(), menu.warnThreshold(), next,
                    menu.showBar(), menu.redstoneAlarm(), menu.storageFilter(), menu.storageSlot(), menu.watchlist(), menu.options());
        }
    }

    @Override protected void setInitialFocus() {}

    public List<Rect2i> viewerExclusionAreas() {
        var areas = new ArrayList<Rect2i>(4);
        for (var btn : List.of(targetTab, displayTab, wallAlertTab, deviceTab)) {
            if (btn != null && btn.visible) areas.add(new Rect2i(btn.getX(), btn.getY(), btn.getWidth(), btn.getHeight()));
        }
        return areas;
    }

    private void selectTile(int idx) {
        int i = scroll.offset() * COLUMNS + idx;
        if (i >= filtered.size()) return;
        SubstanceKey chosen = filtered.get(i);
        if (isShiftHeld()) {
            var nextWatch = new ArrayList<>(menu.watchlist());
            if (nextWatch.contains(chosen)) {
                nextWatch.remove(chosen);
            } else if (nextWatch.size() < MatterMonitorBlockEntity.MAX_WATCHLIST) {
                nextWatch.add(chosen);
            }
            sendConfig(DisplayMode.SUBSTANCE, menu.target(), menu.thresholdMode(),
                    menu.warnThreshold(), menu.critThreshold(), menu.showBar(), menu.redstoneAlarm(),
                    menu.storageFilter(), menu.storageSlot(), nextWatch, menu.options());
            return;
        }
        sendConfig(DisplayMode.SUBSTANCE, chosen, menu.thresholdMode(),
                menu.warnThreshold(), menu.critThreshold(), menu.showBar(), menu.redstoneAlarm(),
                menu.storageFilter(), menu.storageSlot(), menu.watchlist(), menu.options());
    }

    private void sendOptions(MatterMonitorOptions nextOptions) {
        sendConfig(menu.displayMode(), menu.target(), menu.thresholdMode(),
                menu.warnThreshold(), menu.critThreshold(), menu.showBar(), menu.redstoneAlarm(),
                menu.storageFilter(), menu.storageSlot(), menu.watchlist(), nextOptions);
    }

    private void sendConfig(DisplayMode mode, @Nullable SubstanceKey target, ThresholdMode tMode, int warn, int crit,
                            boolean showBar, boolean redstoneAlarm, StorageFilter storageFilter,
                            int storageSlot, List<SubstanceKey> watchlist, MatterMonitorOptions options) {
        ClientPacketDistributor.sendToServer(new MatterMonitorPayload.Configure(
                menu.containerId, mode, target, tMode, warn, crit, showBar, redstoneAlarm,
                storageFilter, storageSlot, watchlist, options));
    }

    private void rebuild() {
        catalogue = ClientChemistry.current();
        var keys = new TreeSet<SubstanceKey>();
        for (var def : catalogue.substances()) {
            if (!ReservedSubstances.reserved(def.id())) {
                for (var phase : def.phases()) keys.add(new SubstanceKey(def.id(), phase));
            }
        }
        keys.add(new SubstanceKey(ReservedSubstances.PRIMAL_MATTER, Phase.SOLID));
        if (menu.target() != null) keys.add(menu.target());
        keys.addAll(menu.watchlist());

        String query = searchBox == null ? "" : searchBox.getValue().strip().toLowerCase(Locale.ROOT);
        var watch = menu.watchlist();
        filtered = keys.stream()
                .filter(k -> k.id().toString().length() <= CellPartitionData.MAX_ID_LENGTH)
                .filter(k -> query.isEmpty()
                        || k.id().toString().contains(query)
                        || SubstanceNames.labelled(k).getString().toLowerCase(Locale.ROOT).contains(query)
                        || SubstanceLabels.matchesSymbol(SubstanceLabels.iconLabel(k.id()), query))
                .sorted(Comparator.comparing((SubstanceKey k) -> !k.equals(menu.target()))
                        .thenComparing(k -> !watch.contains(k)))
                .toList();
        scroll.setSize((filtered.size() + COLUMNS - 1) / COLUMNS);
        refresh();
    }

    private static UiIcon displayModeIcon(DisplayMode mode) {
        return switch (mode) {
            case SUBSTANCE -> UiIcon.MATTER;
            case NETWORK_ENERGY -> UiIcon.ENERGY;
            case REACTOR_FLUX -> UiIcon.FUEL;
            case NETWORK_STATUS -> UiIcon.MACHINE;
            case TANK_LEVEL -> UiIcon.LIQUID;
            case OVERVIEW -> UiIcon.MONITOR;
        };
    }

    private void refresh() {
        if (modeButton == null) return;
        targetTab.setAccent(ACCENT);
        targetTab.setSelected(activeTab == TAB_TARGET);
        displayTab.setAccent(ACCENT);
        displayTab.setSelected(activeTab == TAB_DISPLAY);
        wallAlertTab.setAccent(ACCENT);
        wallAlertTab.setSelected(activeTab == TAB_WALL_ALERTS);
        deviceTab.setAccent(ACCENT);
        deviceTab.setSelected(activeTab == TAB_DEVICE);

        boolean isTarget = activeTab == TAB_TARGET;
        boolean isDisplay = activeTab == TAB_DISPLAY;
        boolean isWallAlert = activeTab == TAB_WALL_ALERTS;
        boolean isDevice = activeTab == TAB_DEVICE;
        boolean substanceMode = menu.displayMode() == DisplayMode.SUBSTANCE;
        boolean storageMode = menu.displayMode() == DisplayMode.TANK_LEVEL;
        var opts = menu.options();

        // Tab 0 widgets
        modeButton.visible = modeButton.active = isTarget;
        modeButton.setWidth(substanceMode ? 200 : 224);
        modeButton.setIcon(displayModeIcon(menu.displayMode()));
        modeButton.setMessage(tr("mode." + menu.displayMode().id()));
        modeButton.setTooltip(Tooltip.create(tr("mode_hint." + menu.displayMode().id())));

        clearButton.visible = isTarget && substanceMode;
        clearButton.active = isTarget && substanceMode && (menu.target() != null || !menu.watchlist().isEmpty());

        storageFilterButton.visible = storageFilterButton.active = isTarget && storageMode;
        storageFilterButton.setMessage(tr("storage_filter." + menu.storageFilter().id()));
        storageFilterButton.setTooltip(Tooltip.create(tr("storage_filter_hint")));

        storageSlotButton.visible = storageSlotButton.active = isTarget && storageMode;
        storageSlotButton.setMessage(slotLabel(menu.storageSlot()));
        storageSlotButton.setTooltip(Tooltip.create(tr("storage_slot_hint")));

        boolean hasRemote = menu.remotePos() != null;
        clearRemoteButton.visible = isTarget && storageMode;
        clearRemoteButton.active = isTarget && storageMode && hasRemote;
        clearRemoteButton.setTooltip(Tooltip.create(hasRemote
                ? tr("unlink_remote_bound", menu.remotePos().getX(), menu.remotePos().getY(), menu.remotePos().getZ())
                : tr("unlink_remote_hint")));

        searchBox.visible = searchBox.active = isTarget && substanceMode;
        if (!isTarget || !substanceMode) TextInputFocus.blur(this, searchBox);

        var watch = menu.watchlist();
        for (int i = 0; i < tiles.size(); i++) {
            var tile = tiles.get(i);
            int idx = scroll.offset() * COLUMNS + i;
            tile.key = idx < filtered.size() ? filtered.get(idx) : null;
            tile.visible = isTarget && substanceMode && !filtered.isEmpty();
            tile.active = isTarget && substanceMode && tile.key != null;
            tile.selected = tile.key != null && tile.key.equals(menu.target());
            tile.pinned = tile.key != null && watch.contains(tile.key);
            if (tile.visible && tile.key != null) {
                tile.setMessage(SubstanceNames.labelled(tile.key));
                var lines = new ArrayList<>(SubstanceDetails.tooltip(hoverFor(tile.key), true));
                lines.add(tr(tile.pinned ? "watchlist_unpin_hint" : "watchlist_pin_hint"));
                tile.setTooltip(Tooltip.create(SubstanceDetails.joined(lines)));
            } else {
                tile.setMessage(Component.empty());
                tile.setTooltip(null);
            }
        }

        // Tab 1 widgets (Display & Graph)
        String syncedName = menu.customName();
        if (!titleBoxDirty && !syncedName.equals(lastSyncedTitle)) {
            updatingTitleBox = true;
            titleBox.setValue(syncedName);
            updatingTitleBox = false;
            lastSyncedTitle = syncedName;
        }
        titleBox.visible = titleBox.active = isDisplay;
        if (!isDisplay) TextInputFocus.blur(this, titleBox);
        saveTitleButton.visible = isDisplay;
        saveTitleButton.active = isDisplay && (titleBoxDirty || !CustomNames.sanitize(titleBox.getValue()).equals(syncedName));

        showHeaderButton.visible = showHeaderButton.active = isDisplay;
        showHeaderButton.setSelected(opts.showHeader());
        showHeaderButton.setMessage(tr(opts.showHeader() ? "header_on" : "header_off"));

        accentButton.visible = accentButton.active = isDisplay;
        accentButton.setSelected(opts.accentTheme() != MatterMonitorOptions.AccentTheme.AUTO);
        accentButton.setMessage(tr("accent." + opts.accentTheme().id()));

        valueFormatButton.visible = valueFormatButton.active = isDisplay;
        valueFormatButton.setSelected(opts.valueFormat() != MatterMonitorOptions.ValueFormat.BOTH);
        valueFormatButton.setMessage(tr("format." + opts.valueFormat().id()));

        textDensityButton.visible = textDensityButton.active = isDisplay;
        textDensityButton.setSelected(opts.textDensity() != MatterMonitorOptions.TextDensity.NORMAL);
        textDensityButton.setMessage(tr("density." + opts.textDensity().id()));

        showTrendButton.visible = showTrendButton.active = isDisplay;
        showTrendButton.setSelected(opts.showTrend());
        showTrendButton.setMessage(tr(opts.showTrend() ? "trend_on" : "trend_off"));

        showBarButton.visible = showBarButton.active = isDisplay;
        showBarButton.setSelected(menu.showBar());
        showBarButton.setMessage(tr(menu.showBar() ? "bar_on" : "bar_off"));

        showGraphButton.visible = showGraphButton.active = isDisplay;
        showGraphButton.setSelected(opts.showGraph());
        showGraphButton.setMessage(tr(opts.showGraph() ? "graph_on" : "graph_off"));

        graphScaleButton.visible = isDisplay;
        graphScaleButton.active = isDisplay && opts.showGraph();
        graphScaleButton.setSelected(opts.showGraph() && opts.graphScale() == MatterMonitorOptions.GraphScale.AUTO_ZOOM);
        graphScaleButton.setMessage(tr("graph_scale." + opts.graphScale().id()));

        graphWindowButton.visible = isDisplay;
        graphWindowButton.active = isDisplay && opts.showGraph();
        graphWindowButton.setSelected(opts.showGraph() && opts.graphWindow() != MatterMonitorOptions.GraphWindow.NORMAL);
        graphWindowButton.setMessage(tr("graph_window." + opts.graphWindow().id()));

        listSortButton.visible = listSortButton.active = isDisplay;
        listSortButton.setSelected(opts.listSort() != MatterMonitorOptions.ListSort.HIGHEST);
        listSortButton.setMessage(tr("list_sort." + opts.listSort().id()));

        listRowsButton.visible = listRowsButton.active = isDisplay;
        listRowsButton.setSelected(opts.maxListRows() != MatterMonitorOptions.MAX_LIST_ROWS);
        listRowsButton.setMessage(tr("list_rows", opts.maxListRows()));

        // Tab 2 widgets (Wall, Grid & Alerts)
        boolean linked = menu.wallLinked();
        wallLinkButton.visible = wallLinkButton.active = isWallAlert;
        wallLinkButton.setSelected(linked);
        wallLinkButton.setMessage(tr(linked ? "wall_linked" : "wall_solo"));

        gridModeButton.visible = isWallAlert;
        gridModeButton.active = isWallAlert && linked;
        gridModeButton.setSelected(linked && opts.hasExplicitGrid());
        gridModeButton.setMessage(opts.hasExplicitGrid()
                ? tr("grid_fixed", opts.gridWidth(), opts.gridHeight())
                : tr("grid_auto"));
        gridModeButton.setTooltip(Tooltip.create(linked ? tr("grid_mode_hint") : tr("grid_requires_link_hint")));

        int shownW = opts.hasExplicitGrid() ? opts.gridWidth() : menu.wallWidth();
        int shownH = opts.hasExplicitGrid() ? opts.gridHeight() : menu.wallHeight();
        gridWidthButton.visible = isWallAlert;
        gridWidthButton.active = isWallAlert && linked;
        gridWidthButton.setSelected(linked && opts.hasExplicitGrid());
        gridWidthButton.setMessage(tr("grid_w", shownW));
        gridWidthButton.setTooltip(Tooltip.create(linked ? tr("grid_w_hint") : tr("grid_requires_link_hint")));

        gridHeightButton.visible = isWallAlert;
        gridHeightButton.active = isWallAlert && linked;
        gridHeightButton.setSelected(linked && opts.hasExplicitGrid());
        gridHeightButton.setMessage(tr("grid_h", shownH));
        gridHeightButton.setTooltip(Tooltip.create(linked ? tr("grid_h_hint") : tr("grid_requires_link_hint")));

        lockCycleButton.visible = lockCycleButton.active = isWallAlert;
        lockCycleButton.setSelected(opts.lockInWorldCycle());
        lockCycleButton.setMessage(tr(opts.lockInWorldCycle() ? "cycle_locked" : "cycle_unlocked"));

        boolean alertsOn = menu.thresholdMode() != ThresholdMode.OFF;
        thresholdButton.visible = thresholdButton.active = isWallAlert;
        thresholdButton.setSelected(alertsOn);
        thresholdButton.setMessage(tr("threshold." + menu.thresholdMode().id()));

        warnButton.visible = isWallAlert;
        warnButton.active = isWallAlert && alertsOn;
        warnButton.setMessage(tr("warn_pct", menu.warnThreshold()));

        critButton.visible = isWallAlert;
        critButton.active = isWallAlert && alertsOn;
        critButton.setMessage(tr("crit_pct", menu.critThreshold()));

        redstoneButton.visible = redstoneButton.active = isWallAlert;
        redstoneButton.setSelected(menu.redstoneAlarm());
        redstoneButton.setMessage(tr(menu.redstoneAlarm() ? "redstone_on" : "redstone_off"));

        redstoneRuleButton.visible = isWallAlert;
        redstoneRuleButton.active = isWallAlert && menu.redstoneAlarm();
        redstoneRuleButton.setSelected(menu.redstoneAlarm() && opts.redstoneRule() != MatterMonitorOptions.RedstoneAlertRule.WARN_AND_CRIT);
        redstoneRuleButton.setMessage(tr("redstone_rule." + opts.redstoneRule().id()));

        alertPulseButton.visible = isWallAlert;
        alertPulseButton.active = isWallAlert && alertsOn;
        alertPulseButton.setSelected(alertsOn && opts.alertPulse());
        alertPulseButton.setMessage(tr(opts.alertPulse() ? "pulse_on" : "pulse_off"));

        // Tab 3 widgets (Device & Security)
        if (devicePanel != null) devicePanel.refresh(isDevice, ACCENT);
    }

    @Override protected void containerTick() {
        super.containerTick();
        if (catalogue != ClientChemistry.current()
                || !Objects.equals(lastTarget, menu.target())
                || lastMode != menu.displayMode()
                || !lastWatchlist.equals(menu.watchlist())) {
            lastTarget = menu.target();
            lastMode = menu.displayMode();
            lastWatchlist = menu.watchlist();
            rebuild();
        } else {
            refresh();
        }
    }

    @Override public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float partial) {
        super.extractBackground(g, mx, my, partial);
        ScreenChrome.panel(g, leftPos, topPos, imageWidth, imageHeight);
        g.fill(leftPos + 8, topPos + 17, leftPos + imageWidth - 8, topPos + 18, UiPalette.BORDER);
        g.fill(leftPos + 8, topPos + 17, leftPos + 56, topPos + 18, ACCENT);
        if (activeTab == TAB_DEVICE) {
            if (devicePanel != null) devicePanel.extractBackground(g);
            return;
        }
        if (activeTab == TAB_TARGET) {
            if (menu.displayMode() == DisplayMode.SUBSTANCE) {
                ScreenChrome.inset(g, leftPos + 12, topPos + 64, 224, 18);
                ScreenChrome.icon(g, UiIcon.SEARCH, leftPos + 13, topPos + 65, UiPalette.MUTED);
                bar.extractRenderState(g);
            } else {
                int boxY = menu.displayMode() == DisplayMode.TANK_LEVEL ? 86 : 66;
                ScreenChrome.inset(g, leftPos + 12, topPos + boxY, 224, 220 - boxY);
            }
            return;
        }
        if (activeTab == TAB_DISPLAY) {
            ScreenChrome.inset(g, leftPos + 12, topPos + 42, 136, 16);
            ScreenChrome.inset(g, leftPos + 12, topPos + 168, 224, 52);
            return;
        }
        if (activeTab == TAB_WALL_ALERTS) {
            g.fill(leftPos + 12, topPos + 85, leftPos + imageWidth - 12, topPos + 86, UiPalette.BORDER);
            ScreenChrome.inset(g, leftPos + 12, topPos + 156, 224, 64);
        }
    }

    @Override protected void extractLabels(GuiGraphicsExtractor g, int mx, int my) {
        DeviceGeneralPanel.drawTitle(g, font, menu.customName(), title, imageWidth - 84);
        var opts = menu.options();
        String wallBadge = !menu.wallLinked()
                ? "1x1 Solo"
                : (opts.hasExplicitGrid()
                        ? menu.wallWidth() + "x" + menu.wallHeight() + " [" + opts.gridWidth() + "x" + opts.gridHeight() + "]"
                        : menu.wallWidth() + "x" + menu.wallHeight());
        int bw = font.width(wallBadge);
        g.text(font, wallBadge, imageWidth - 10 - bw, 6,
                menu.wallWidth() * menu.wallHeight() > 1 ? ACCENT : UiPalette.MUTED, false);

        if (activeTab == TAB_DEVICE) {
            if (devicePanel != null) devicePanel.extractLabels(g, leftPos, topPos);
            return;
        }

        boolean ready = menu.networkReady();
        ScreenChrome.icon(g, ready ? UiIcon.NETWORK_ONLINE : UiIcon.NETWORK_OFFLINE, 12, 22, ready ? UiPalette.ACCENT_BRIGHT : UiPalette.MUTED);
        ScreenChrome.text(g, font, previewLine(), 32, 26, 204, ready ? UiPalette.TEXT : UiPalette.WARNING);

        if (activeTab == TAB_TARGET) {
            if (menu.displayMode() == DisplayMode.SUBSTANCE) {
                String watchLine = tr("watchlist_footer", menu.watchlist().size(), MatterMonitorBlockEntity.MAX_WATCHLIST).getString();
                ScreenChrome.text(g, font, watchLine, 12, 206, 224, UiPalette.MUTED);
                return;
            }
            int contentY = menu.displayMode() == DisplayMode.TANK_LEVEL ? 92 : 74;
            int row = 0;
            for (var part : font.split(tr("mode_hint." + menu.displayMode().id()), 210)) {
                if (row >= 3) break;
                g.text(font, part, 18, contentY + row++ * 10, UiPalette.MUTED, false);
            }
            if (menu.displayMode() == DisplayMode.TANK_LEVEL && menu.remotePos() != null) {
                String remoteInfo = tr("remote_bound_line",
                        menu.remotePos().getX(), menu.remotePos().getY(), menu.remotePos().getZ(),
                        menu.remoteLabel().isEmpty() ? "" : " · " + menu.remoteLabel()).getString();
                ScreenChrome.text(g, font, remoteInfo, 18, contentY + 34, 210, UiPalette.ACCENT_BRIGHT);
            }
            drawModePreviewExtras(g, ready, contentY);
            int hintRow = 0;
            for (var part : font.split(tr("wall_cycle_hint"), 210)) {
                if (hintRow >= 2) break;
                g.text(font, part, 18, 194 + hintRow++ * 10, UiPalette.DISABLED, false);
            }
            return;
        }

        if (activeTab == TAB_DISPLAY) {
            int row = 0;
            for (var part : font.split(tr("display_tab_summary"), 210)) {
                if (row >= 4) break;
                g.text(font, part, 18, 174 + row++ * 10, UiPalette.MUTED, false);
            }
            return;
        }

        if (activeTab == TAB_WALL_ALERTS) {
            String gridSummary = !menu.wallLinked()
                    ? tr("wall_summary_solo").getString()
                    : (opts.hasExplicitGrid()
                            ? tr("wall_summary_fixed", menu.wallWidth(), menu.wallHeight(), opts.gridWidth(), opts.gridHeight()).getString()
                            : tr("wall_summary_auto", menu.wallWidth(), menu.wallHeight()).getString());
            ScreenChrome.text(g, font, gridSummary, 18, 162, 210, UiPalette.TEXT);
            int row = 0;
            for (var part : font.split(tr("wall_placement_tip"), 210)) {
                if (row >= 4) break;
                g.text(font, part, 18, 176 + row++ * 10, UiPalette.MUTED, false);
            }
        }
    }

    private void drawModePreviewExtras(GuiGraphicsExtractor g, boolean ready, int contentY) {
        if (!ready) return;
        if (menu.displayMode() == DisplayMode.OVERVIEW) {
            var ov = menu.overview();
            int pwrPct = MatterMonitorBlockEntity.safePercent(ov.energyStored(), ov.energyCap());
            int matPct = MatterMonitorBlockEntity.safePercent(ov.storageUsed(), ov.storageCap());
            int priPct = MatterMonitorBlockEntity.safePercent(ov.primalStored(), ov.primalCap());
            drawMiniBar(g, 18, contentY + 38, 210, tr("overview_power", pwrPct, (ov.netFePerTick() >= 0L ? "+" : "") + Quantities.compact(ov.netFePerTick())).getString(), pwrPct, UiPalette.EMBER);
            drawMiniBar(g, 18, contentY + 55, 210, tr("overview_matter", matPct, Quantities.compact(ov.storageUsed())).getString(), matPct, UiPalette.ACCENT);
            drawMiniBar(g, 18, contentY + 72, 210, tr("overview_primal", priPct, Quantities.compact(ov.primalStored())).getString(), priPct, UiPalette.PRIMAL);
            return;
        }
        int pct = currentPercent();
        if (pct >= 0) {
            AlertLevel alert = MatterMonitorBlockEntity.evaluateAlert(menu.thresholdMode(), menu.warnThreshold(), menu.critThreshold(), pct);
            int col = switch (alert) {
                case GOOD -> UiPalette.PORT_ENERGY_INPUT;
                case WARN -> UiPalette.AMBER;
                case CRIT -> UiPalette.EMBER;
                case NONE -> menu.displayMode() == DisplayMode.TANK_LEVEL && menu.detailColor() != 0
                        ? UiPalette.ensureScreenContrast(menu.detailColor()) : ACCENT;
            };
            String barText = menu.detailSub().isEmpty() ? pct + "%" : pct + "% · " + menu.detailSub();
            drawMiniBar(g, 18, contentY + 52, 210, barText, pct, col);
        }
    }

    private void drawMiniBar(GuiGraphicsExtractor g, int x, int y, int w, String label, int pct, int color) {
        ScreenChrome.text(g, font, label, x, y, w, UiPalette.TEXT);
        int barY = y + 9;
        int fill = Math.clamp(pct * w / 100, 0, w);
        if (fill > 0) g.fill(x, barY, x + fill, barY + 3, color);
        if (fill < w) g.fill(x + fill, barY, x + w, barY + 3, UiPalette.PANEL);
    }

    private int currentPercent() {
        return switch (menu.displayMode()) {
            case NETWORK_ENERGY, TANK_LEVEL -> menu.secondaryValue() > 0L
                    ? MatterMonitorBlockEntity.safePercent(menu.primaryValue(), menu.secondaryValue()) : -1;
            case REACTOR_FLUX -> (int) Math.clamp(menu.primaryValue() / 10L, 0L, 100L);
            case NETWORK_STATUS -> menu.secondaryValue() > 0L
                    ? MatterMonitorBlockEntity.safePercent(menu.primaryValue(), menu.secondaryValue()) : -1;
            default -> -1;
        };
    }

    private String previewLine() {
        if (!menu.networkReady()) {
            return tr(menu.displayMode() == DisplayMode.TANK_LEVEL ? "no_tank" : "offline").getString();
        }
        return switch (menu.displayMode()) {
            case SUBSTANCE -> {
                SubstanceKey shown = effectivePrimaryTarget();
                if (shown == null) {
                    yield menu.watchlist().isEmpty() ? tr("unset").getString()
                            : tr("watchlist_active", menu.watchlist().size()).getString();
                }
                yield SubstanceNames.labelled(shown).getString() + ": " + Quantities.compact(menu.primaryValue())
                        + (menu.trendValue() == 0L ? "" : " (" + (menu.trendValue() > 0 ? "+" : "") + Quantities.compact(menu.trendValue()) + "/m)");
            }
            case NETWORK_ENERGY -> Quantities.compact(menu.primaryValue()) + " / " + Quantities.compact(menu.secondaryValue()) + " FE ("
                    + (menu.trendValue() >= 0 ? "+" : "") + Quantities.compact(menu.trendValue()) + " FE/t)";
            case REACTOR_FLUX -> (menu.primaryValue() / 10L) + "% Flux · +" + Quantities.compact(menu.trendValue()) + " FE/t";
            case NETWORK_STATUS -> menu.primaryValue() + "/" + menu.secondaryValue() + " active · " + menu.trendValue() + " stalled";
            case TANK_LEVEL -> {
                String lbl = menu.detailLabel().isEmpty() ? "Storage" : menu.detailLabel();
                int pct = MatterMonitorBlockEntity.safePercent(menu.primaryValue(), menu.secondaryValue());
                String unit = menu.detailUnit().isEmpty() ? "" : " " + menu.detailUnit();
                yield lbl + ": " + Quantities.compact(menu.primaryValue()) + " / " + Quantities.compact(menu.secondaryValue()) + unit + " (" + pct + "%)";
            }
            case OVERVIEW -> {
                var ov = menu.overview();
                int pwrPct = MatterMonitorBlockEntity.safePercent(ov.energyStored(), ov.energyCap());
                yield "PWR " + pwrPct + "% · " + ov.activeWorkers() + "/" + ov.totalWorkers() + " active · " + ov.stalledWorkers() + " stalled";
            }
        };
    }

    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (activeTab == TAB_TARGET && menu.displayMode() == DisplayMode.SUBSTANCE
                && x >= leftPos + GRID_X && x < leftPos + GRID_X + COLUMNS * PITCH + 10
                && y >= topPos + GRID_Y && y < topPos + GRID_Y + ROWS * PITCH) {
            scroll.wheel(dy);
            refresh();
            return true;
        }
        return super.mouseScrolled(x, y, dx, dy);
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (activeTab == TAB_TARGET && menu.displayMode() == DisplayMode.SUBSTANCE) {
            if (TextInputFocus.clickSearchInset(this, searchBox, event, leftPos + 12, topPos + 64, 224, 18)) return true;
        } else if (activeTab == TAB_DISPLAY) {
            if (TextInputFocus.clickSearchInset(this, titleBox, event, leftPos + 12, topPos + 42, 136, 16)) return true;
        } else if (activeTab == TAB_DEVICE && devicePanel != null && devicePanel.handlesClick(this, event)) {
            return true;
        }
        TextInputFocus.beforeMouseClick(this, event);
        if (activeTab == TAB_TARGET && menu.displayMode() == DisplayMode.SUBSTANCE && bar.mouseClicked(event.x(), event.y(), event.button())) {
            refresh();
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (activeTab == TAB_TARGET && menu.displayMode() == DisplayMode.SUBSTANCE && bar.mouseDragged(event.x(), event.y())) {
            refresh();
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override public boolean mouseReleased(MouseButtonEvent event) {
        return super.mouseReleased(event) | bar.mouseReleased();
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if (activeTab == TAB_DEVICE && devicePanel != null && devicePanel.handlesKey(event)) return true;
        if (activeTab == TAB_DISPLAY && titleBox != null && titleBox.canConsumeInput()) {
            if (event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER) {
                commitTitleBox();
                return true;
            }
            if (!event.isEscape()) {
                if (titleBox.keyPressed(event)) return true;
                if (event.key() != GLFW.GLFW_KEY_TAB) return true;
            }
        }
        if (activeTab == TAB_TARGET && !event.isEscape() && searchBox.canConsumeInput()) {
            if (searchBox.keyPressed(event)) return true;
            if (event.key() != GLFW.GLFW_KEY_TAB) return true;
        }
        return super.keyPressed(event);
    }

    @Override public boolean charTyped(CharacterEvent event) {
        if (activeTab == TAB_DEVICE && devicePanel != null && devicePanel.handlesChar(event)) return true;
        if (activeTab == TAB_DISPLAY && titleBox != null && titleBox.isFocused()) return titleBox.charTyped(event);
        if (activeTab == TAB_TARGET && searchBox.isFocused()) return searchBox.charTyped(event);
        return super.charTyped(event);
    }

    private @Nullable SubstanceKey effectivePrimaryTarget() {
        boolean wall = menu.wallWidth() >= 2 || menu.wallHeight() >= 2;
        return (wall && !menu.watchlist().isEmpty()) ? menu.watchlist().get(0) : menu.target();
    }

    private SubstanceDetails.Hover hoverFor(SubstanceKey key) {
        if (menu.networkReady() && key.equals(effectivePrimaryTarget())) {
            return new SubstanceDetails.Hover(key, Math.max(0L, menu.primaryValue()));
        }
        return SubstanceDetails.Hover.unknownAmount(key);
    }

    @Override public Optional<SubstanceDetails.Hover> substanceAt(double x, double y) {
        if (activeTab != TAB_TARGET || menu.displayMode() != DisplayMode.SUBSTANCE) return Optional.empty();
        for (var tile : tiles) {
            if (tile.visible && tile.key != null && tile.isMouseOver(x, y)) {
                return Optional.of(hoverFor(tile.key));
            }
        }
        return Optional.empty();
    }

    @Override public Rect2i substancePanelBounds() { return new Rect2i(leftPos, topPos, imageWidth, imageHeight); }

    private final class SubstanceTile extends Button {
        private @Nullable SubstanceKey key;
        private boolean selected;
        private boolean pinned;
        private SubstanceTile(Builder builder) { super(builder); }
        @Override protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float partial) {
            ScreenChrome.raised(g, getX(), getY(), getWidth(), getHeight(), selected || isHoveredOrFocused(), active);
            if (key != null) {
                SubstanceIcon.draw(g, getX() + 1, getY() + 1, key);
                if (selected) g.fill(getX() + 1, getY() + getHeight() - 2, getX() + getWidth() - 1, getY() + getHeight() - 1, ACCENT);
                if (pinned) g.fill(getX() + getWidth() - 4, getY() + 2, getX() + getWidth() - 2, getY() + 4, UiPalette.AMBER);
            }
        }
    }
}
