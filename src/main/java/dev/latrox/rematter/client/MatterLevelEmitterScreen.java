package dev.latrox.rematter.client;

import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ReservedSubstances;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.client.ui.DarkButton;
import dev.latrox.rematter.client.ui.ScrollBar;
import dev.latrox.rematter.client.ui.ScrollModel;
import dev.latrox.rematter.content.CellPartitionData;
import dev.latrox.rematter.content.MachineKind;
import dev.latrox.rematter.content.MachineSnapshot;
import dev.latrox.rematter.content.MatterLevelEmitterBlockEntity;
import dev.latrox.rematter.content.MatterLevelEmitterMenu;
import dev.latrox.rematter.network.ClientChemistry;
import dev.latrox.rematter.network.MatterLevelEmitterPayload;
import dev.latrox.rematter.network.StockFavoriteTogglePayload;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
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
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import org.jspecify.annotations.Nullable;
import org.anti_ad.mc.ipn.api.IPNIgnore;
import org.anti_ad.mc.ipn.api.IPNPlayerSideOnly;
import org.lwjgl.glfw.GLFW;

/** Console for Matter Level Emitter: sensor mode, substance picker, threshold + hysteresis inputs, >= / < comparison toggle, live telemetry, and unified Device tab. */
@IPNIgnore
@IPNPlayerSideOnly
public final class MatterLevelEmitterScreen extends AbstractContainerScreen<MatterLevelEmitterMenu>
        implements SubstanceHoverProvider {
    private static final int WIDTH = 236;
    private static final int HEIGHT = 206;
    private static final int COLUMNS = 11;
    private static final int ROWS = 4;
    private static final int GRID_X = 12;
    private static final int GRID_Y = 118;
    private static final int PITCH = 18;
    private static final int ACCENT = UiPalette.machineAccent(MachineKind.DRIVE);

    private record ResourceChoice(Identifier id, String label) {}

    private final ScrollModel scroll = new ScrollModel(ROWS);
    private final ScrollBar bar = new ScrollBar(scroll);
    private final List<SubstanceTile> tiles = new ArrayList<>();
    private final List<ResourcePickRow> resourceRows = new ArrayList<>();
    private List<ResourceChoice> resourceChoices = List.of();
    private DarkButton mainTab, deviceTab;
    private DarkButton sensorModeButton;
    private EditBox thresholdBox;
    private DarkButton hysteresisButton;
    private EditBox resetThresholdBox;
    private EditBox searchBox;
    private DarkButton modeButton;
    private DarkButton clearButton;
    private DeviceGeneralPanel devicePanel;
    private boolean deviceView;
    private ChemistryRegistry catalogue;
    private List<SubstanceKey> filtered = List.of();
    private record ConfigDraft(
            MatterLevelEmitterBlockEntity.SensorMode mode, @Nullable SubstanceKey target,
            long threshold, boolean emitBelow, boolean hysteresis, long resetThreshold,
            @Nullable Identifier resourceFilter) {}

    private boolean updatingThresholdBox;
    private boolean updatingResetBox;
    private long lastSyncedThreshold = -1L;
    private long lastSyncedReset = -1L;
    private int favoritesRevision = -1;
    private @Nullable SubstanceKey lastSyncedTarget;
    private @Nullable Identifier lastSyncedResourceFilter;
    private MatterLevelEmitterBlockEntity.SensorMode lastSyncedSensorMode = MatterLevelEmitterBlockEntity.SensorMode.SUBSTANCE;
    private ConfigDraft draft = new ConfigDraft(MatterLevelEmitterBlockEntity.SensorMode.SUBSTANCE, null, 0L, false, false, 0L, null);
    private @Nullable ConfigDraft pendingDraft;
    private int pendingDraftTicks;

    public MatterLevelEmitterScreen(MatterLevelEmitterMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, WIDTH, HEIGHT);
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("screen.rematter.level_emitter." + key, args);
    }

    @Override
    protected void init() {
        super.init();
        leftPos = Math.max(23, leftPos);

        mainTab = addRenderableWidget(DarkButton.icon(UiIcon.REDSTONE,
                title, tr("select_prompt"),
                leftPos - 22, topPos + 18, 24, 22, b -> { deviceView = false; refresh(); }));
        deviceTab = DeviceGeneralPanel.createSettingsTab(this::addRenderableWidget, leftPos, topPos, 1, ACCENT,
                () -> { deviceView = true; refresh(); });

        devicePanel = new DeviceGeneralPanel(font, this::addRenderableWidget, leftPos + 8, topPos + 20, imageWidth - 16, ACCENT, title,
                menu::securityMode, menu::canManageSecurity, () -> true,
                forward -> {
                    if (minecraft != null && minecraft.gameMode != null) {
                        minecraft.gameMode.handleInventoryButtonClick(menu.containerId,
                                forward ? MatterLevelEmitterMenu.CYCLE_SECURITY : MatterLevelEmitterMenu.CYCLE_SECURITY_BACK);
                    }
                },
                menu::customName,
                clean -> {
                    menu.setClientCustomName(clean);
                    ClientPacketDistributor.sendToServer(new MatterLevelEmitterPayload.Rename(menu.containerId, clean));
                },
                null, null);

        draft = currentMenuDraft();
        pendingDraft = null;
        pendingDraftTicks = 0;

        sensorModeButton = addRenderableWidget(DarkButton.labelIcon(
                sensorModeIcon(draft.mode()),
                sensorModeLabel(draft.mode()),
                sensorModeHint(draft.mode()),
                leftPos + 146, topPos + 20, 78, 16,
                b -> {
                    var nextMode = draft.mode().next();
                    long max = nextMode.maxThreshold();
                    long nextThresh = nextMode == MatterLevelEmitterBlockEntity.SensorMode.ENERGY_PERCENT
                            ? Math.min(25L, max)
                            : nextMode == MatterLevelEmitterBlockEntity.SensorMode.STALLED_MACHINES
                            ? 1L
                            : Math.clamp(draft.threshold(), 0L, max);
                    long nextReset = nextMode == MatterLevelEmitterBlockEntity.SensorMode.ENERGY_PERCENT
                            ? 80L
                            : Math.clamp(draft.resetThreshold(), 0L, max);
                    sendConfig(nextMode, draft.target(), nextThresh, draft.emitBelow(), draft.hysteresis(), nextReset,
                            isResourceMode(nextMode) ? draft.resourceFilter() : null);
                }));
        sensorModeButton.setAccent(ACCENT);

        modeButton = addRenderableWidget(DarkButton.labelIcon(
                UiIcon.REDSTONE,
                modeLabel(draft.emitBelow()),
                modeHint(draft.emitBelow()),
                leftPos + 12, topPos + 54, 96, 18,
                b -> sendConfig(draft.mode(), draft.target(), draft.threshold(), !draft.emitBelow(),
                        draft.hysteresis(), draft.resetThreshold(), draft.resourceFilter())));
        modeButton.setAccent(ACCENT);

        thresholdBox = addRenderableWidget(new EditBox(font, leftPos + 116, topPos + 59, 86, 12, tr("threshold")));
        thresholdBox.setMaxLength(13);
        thresholdBox.setBordered(false);
        thresholdBox.setTextColor(UiPalette.TEXT);
        thresholdBox.setFilter(text -> text.isEmpty() || text.chars().allMatch(Character::isDigit));
        updatingThresholdBox = true;
        thresholdBox.setValue(Long.toString(draft.threshold()));
        updatingThresholdBox = false;
        lastSyncedThreshold = draft.threshold();
        thresholdBox.setResponder(this::onThresholdEdited);

        clearButton = addRenderableWidget(DarkButton.icon(
                UiIcon.CLEAR, tr("clear_target"), tr("clear_target_hint"),
                leftPos + 206, topPos + 54, 18, 18,
                b -> {
                    if (isResourceMode(draft.mode())) {
                        sendConfig(draft.mode(), draft.target(), draft.threshold(), draft.emitBelow(),
                                draft.hysteresis(), draft.resetThreshold(), null);
                    } else {
                        sendConfig(draft.mode(), null, draft.threshold(), draft.emitBelow(),
                                draft.hysteresis(), draft.resetThreshold(), draft.resourceFilter());
                    }
                }));
        clearButton.setAccent(ACCENT);

        hysteresisButton = addRenderableWidget(DarkButton.labelIcon(
                draft.hysteresis() ? UiIcon.LOOP : UiIcon.LOOP_OFF,
                hysteresisLabel(draft.hysteresis()),
                tr("hysteresis_hint"),
                leftPos + 12, topPos + 74, 96, 18,
                b -> {
                    boolean nextHyst = !draft.hysteresis();
                    long nextReset = draft.resetThreshold();
                    if (nextHyst && nextReset == 0L) {
                        long max = draft.mode().maxThreshold();
                        nextReset = draft.emitBelow()
                                ? Math.min(max, Math.max(draft.threshold() + (max == 100L ? 40L : 1_000L), draft.threshold()))
                                : Math.max(0L, draft.threshold() / 2L);
                    }
                    sendConfig(draft.mode(), draft.target(), draft.threshold(), draft.emitBelow(), nextHyst, nextReset, draft.resourceFilter());
                }));
        hysteresisButton.setAccent(ACCENT);

        resetThresholdBox = addRenderableWidget(new EditBox(font, leftPos + 116, topPos + 79, 86, 12, tr("reset_threshold")));
        resetThresholdBox.setMaxLength(13);
        resetThresholdBox.setBordered(false);
        resetThresholdBox.setTextColor(UiPalette.TEXT);
        resetThresholdBox.setFilter(text -> text.isEmpty() || text.chars().allMatch(Character::isDigit));
        updatingResetBox = true;
        resetThresholdBox.setValue(Long.toString(draft.resetThreshold()));
        updatingResetBox = false;
        lastSyncedReset = draft.resetThreshold();
        resetThresholdBox.setResponder(this::onResetThresholdEdited);

        String query = searchBox == null ? "" : searchBox.getValue();
        searchBox = addRenderableWidget(new EditBox(font, leftPos + 30, topPos + 100, 190, 12, tr("search")));
        searchBox.setMaxLength(128);
        searchBox.setBordered(false);
        searchBox.setTextColor(UiPalette.TEXT);
        searchBox.setHint(tr("search").copy().withStyle(s -> s.withColor(UiPalette.MUTED & 0xffffff)));
        searchBox.setValue(query);
        searchBox.setResponder(v -> {
            scroll.reset();
            rebuild();
        });

        tiles.clear();
        for (int i = 0; i < COLUMNS * ROWS; i++) {
            int idx = i;
            tiles.add(addRenderableWidget(new SubstanceTile(Button.builder(Component.empty(), b -> selectTile(idx))
                    .bounds(leftPos + GRID_X + (i % COLUMNS) * PITCH, topPos + GRID_Y + (i / COLUMNS) * PITCH, PITCH, PITCH))));
        }
        resourceRows.clear();
        for (int i = 0; i < ROWS; i++) {
            int idx = i;
            resourceRows.add(addRenderableWidget(new ResourcePickRow(Button.builder(Component.empty(), b -> selectResourceRow(idx))
                    .bounds(leftPos + GRID_X, topPos + GRID_Y + i * PITCH, COLUMNS * PITCH, PITCH - 1))));
        }
        bar.setBounds(leftPos + GRID_X + COLUMNS * PITCH + 5, topPos + GRID_Y, 5, ROWS * PITCH);
        lastSyncedTarget = menu.target();
        lastSyncedResourceFilter = menu.resourceFilter();
        lastSyncedSensorMode = menu.sensorMode();
        rebuild();
    }

    @Override
    protected void setInitialFocus() {}

    public List<Rect2i> viewerExclusionAreas() {
        var areas = new ArrayList<Rect2i>(2);
        for (var btn : List.of(mainTab, deviceTab)) {
            if (btn != null && btn.visible) {
                areas.add(new Rect2i(btn.getX(), btn.getY(), btn.getWidth(), btn.getHeight()));
            }
        }
        return areas;
    }

    @Override
    protected boolean hasClickedOutside(double mx, double my, int x, int y) {
        for (var r : viewerExclusionAreas()) {
            if (mx >= r.getX() && mx < r.getX() + r.getWidth() && my >= r.getY() && my < r.getY() + r.getHeight()) return false;
        }
        return super.hasClickedOutside(mx, my, x, y);
    }

    private static boolean isResourceMode(MatterLevelEmitterBlockEntity.SensorMode mode) {
        return mode == MatterLevelEmitterBlockEntity.SensorMode.FLUID_LEVEL
                || mode == MatterLevelEmitterBlockEntity.SensorMode.GAS_LEVEL;
    }

    private static String sensorUnit(MatterLevelEmitterBlockEntity.SensorMode mode) {
        return switch (mode) {
            case SUBSTANCE, GAS_LEVEL -> " u";
            case ENERGY_PERCENT -> "%";
            case PRIMAL_STOCK -> " Ur";
            case STALLED_MACHINES -> "";
            case FLUID_LEVEL -> " mB";
        };
    }

    private static UiIcon sensorModeIcon(MatterLevelEmitterBlockEntity.SensorMode mode) {
        return switch (mode) {
            case SUBSTANCE -> UiIcon.MATTER;
            case ENERGY_PERCENT -> UiIcon.ENERGY;
            case PRIMAL_STOCK -> UiIcon.PRIMAL;
            case STALLED_MACHINES -> UiIcon.STATUS_WARNING;
            case FLUID_LEVEL -> UiIcon.LIQUID;
            case GAS_LEVEL -> UiIcon.GAS;
        };
    }

    private static Component sensorModeLabel(MatterLevelEmitterBlockEntity.SensorMode mode) {
        return tr("sensor." + mode.id());
    }

    private static Component sensorModeHint(MatterLevelEmitterBlockEntity.SensorMode mode) {
        return tr("sensor_hint." + mode.id());
    }

    private static Component hysteresisLabel(boolean enabled) {
        return tr(enabled ? "hysteresis_on" : "hysteresis_off");
    }

    private static Component modeLabel(boolean emitBelow) {
        return tr(emitBelow ? "mode_below" : "mode_above");
    }

    private static Component modeHint(boolean emitBelow) {
        return tr(emitBelow ? "mode_below_hint" : "mode_above_hint");
    }

    private ConfigDraft currentMenuDraft() {
        return new ConfigDraft(menu.sensorMode(), menu.target(), menu.threshold(), menu.emitWhenBelow(),
                menu.hysteresisEnabled(), menu.resetThreshold(), menu.resourceFilter());
    }

    private void onThresholdEdited(String text) {
        if (updatingThresholdBox) return;
        long max = draft.mode().maxThreshold();
        long next = 0L;
        if (!text.isEmpty()) {
            try {
                next = Math.clamp(Long.parseLong(text), 0L, max);
            } catch (NumberFormatException overflow) {
                next = max;
            }
        }
        lastSyncedThreshold = next;
        sendConfig(draft.mode(), draft.target(), next, draft.emitBelow(), draft.hysteresis(), draft.resetThreshold(), draft.resourceFilter());
    }

    private void onResetThresholdEdited(String text) {
        if (updatingResetBox) return;
        long max = draft.mode().maxThreshold();
        long next = 0L;
        if (!text.isEmpty()) {
            try {
                next = Math.clamp(Long.parseLong(text), 0L, max);
            } catch (NumberFormatException overflow) {
                next = max;
            }
        }
        lastSyncedReset = next;
        sendConfig(draft.mode(), draft.target(), draft.threshold(), draft.emitBelow(), draft.hysteresis(), next, draft.resourceFilter());
    }

    private void selectTile(int tileIndex) {
        int index = scroll.offset() * COLUMNS + tileIndex;
        if (index >= filtered.size()) return;
        SubstanceKey chosen = filtered.get(index);
        sendConfig(draft.mode(), chosen, draft.threshold(), draft.emitBelow(), draft.hysteresis(), draft.resetThreshold(), draft.resourceFilter());
    }

    private void selectResourceRow(int rowIndex) {
        int index = scroll.offset() + rowIndex;
        if (index < 0 || index >= resourceChoices.size()) return;
        Identifier chosen = resourceChoices.get(index).id();
        Identifier next = chosen.equals(draft.resourceFilter()) ? null : chosen;
        sendConfig(draft.mode(), draft.target(), draft.threshold(), draft.emitBelow(),
                draft.hysteresis(), draft.resetThreshold(), next);
    }

    private void sendConfig(MatterLevelEmitterBlockEntity.SensorMode mode, @Nullable SubstanceKey target,
                            long threshold, boolean emitWhenBelow, boolean hysteresis, long resetThreshold) {
        sendConfig(mode, target, threshold, emitWhenBelow, hysteresis, resetThreshold, draft.resourceFilter());
    }

    private void sendConfig(MatterLevelEmitterBlockEntity.SensorMode mode, @Nullable SubstanceKey target,
                            long threshold, boolean emitWhenBelow, boolean hysteresis, long resetThreshold,
                            @Nullable Identifier resourceFilter) {
        long max = mode.maxThreshold();
        long clampedThreshold = Math.clamp(threshold, 0L, max);
        long clampedReset = Math.clamp(resetThreshold, 0L, max);
        draft = new ConfigDraft(mode, target, clampedThreshold, emitWhenBelow, hysteresis, clampedReset, resourceFilter);
        pendingDraft = draft;
        pendingDraftTicks = 20;
        ClientPacketDistributor.sendToServer(new MatterLevelEmitterPayload.Configure(
                menu.containerId, mode, target,
                clampedThreshold, emitWhenBelow,
                hysteresis, clampedReset, resourceFilter));
    }

    private boolean favorite(SubstanceKey key) {
        return minecraft.player != null && StockFavorites.get().containsSubstance(minecraft.player.getUUID(), key);
    }

    private void togglePin(SubstanceKey key) {
        if (minecraft.player == null) return;
        var stockKey = new MachineSnapshot.StockKey(key.id().toString(), key.phase().name().toLowerCase(Locale.ROOT));
        StockFavorites.get().toggle(minecraft.player.getUUID(), stockKey);
        ClientPacketDistributor.sendToServer(new StockFavoriteTogglePayload(stockKey));
        rebuild();
    }

    private void rebuild() {
        catalogue = ClientChemistry.current();
        favoritesRevision = StockFavorites.get().revision();
        var keys = new TreeSet<SubstanceKey>();
        for (var definition : catalogue.substances()) {
            if (!ReservedSubstances.reserved(definition.id())) {
                for (var phase : definition.phases()) keys.add(new SubstanceKey(definition.id(), phase));
            }
        }
        keys.add(new SubstanceKey(ReservedSubstances.PRIMAL_MATTER, Phase.SOLID));
        if (menu.target() != null) keys.add(menu.target());

        String query = searchBox == null ? "" : searchBox.getValue().strip().toLowerCase(Locale.ROOT);
        filtered = keys.stream()
                .filter(key -> key.id().toString().length() <= CellPartitionData.MAX_ID_LENGTH)
                .filter(key -> query.isEmpty()
                        || key.id().toString().contains(query)
                        || SubstanceNames.labelled(key).getString().toLowerCase(Locale.ROOT).contains(query)
                        || SubstanceNames.phase(key.phase()).getString().toLowerCase(Locale.ROOT).contains(query)
                        || SubstanceLabels.matchesSymbol(SubstanceLabels.iconLabel(key.id()), query))
                .sorted(Comparator.comparing((SubstanceKey k) -> !k.equals(menu.target()))
                        .thenComparing(k -> !favorite(k)))
                .toList();
        scroll.setSize((filtered.size() + COLUMNS - 1) / COLUMNS);

        if (isResourceMode(menu.sensorMode())) {
            var map = new LinkedHashMap<Identifier, ResourceChoice>();
            if (menu.sensorMode() == MatterLevelEmitterBlockEntity.SensorMode.FLUID_LEVEL) {
                for (Fluid f : BuiltInRegistries.FLUID) {
                    if (f == Fluids.EMPTY || !f.isSource(f.defaultFluidState())) continue;
                    Identifier fid = BuiltInRegistries.FLUID.getKey(f);
                    if (fid != null && fid.toString().length() <= CellPartitionData.MAX_ID_LENGTH) {
                        map.putIfAbsent(fid, new ResourceChoice(fid, FluidResource.of(f).getHoverName().getString()));
                    }
                }
            } else {
                for (var def : catalogue.substances()) {
                    if (ReservedSubstances.reserved(def.id())) continue;
                    if (def.phases().contains(Phase.GAS)) {
                        Identifier gid = Identifier.tryParse(def.id().toString());
                        if (gid != null && gid.toString().length() <= CellPartitionData.MAX_ID_LENGTH) {
                            map.putIfAbsent(gid, new ResourceChoice(gid,
                                    SubstanceNames.substance(def.id().toString(), "gas", true).getString()));
                        }
                    }
                }
            }
            if (menu.resourceFilter() != null) {
                Identifier rf = menu.resourceFilter();
                map.putIfAbsent(rf, new ResourceChoice(rf, rf.toString()));
            }
            resourceChoices = map.values().stream()
                    .filter(c -> query.isEmpty()
                            || c.id().toString().toLowerCase(Locale.ROOT).contains(query)
                            || c.label().toLowerCase(Locale.ROOT).contains(query))
                    .sorted((a, b) -> {
                        boolean aSel = a.id().equals(menu.resourceFilter());
                        boolean bSel = b.id().equals(menu.resourceFilter());
                        if (aSel != bSel) return aSel ? -1 : 1;
                        return a.label().compareToIgnoreCase(b.label());
                    })
                    .toList();
            scroll.setSize(resourceChoices.size());
        } else {
            resourceChoices = List.of();
        }
        refresh();
    }

    private void refresh() {
        if (modeButton == null) return;
        mainTab.setAccent(ACCENT);
        mainTab.setSelected(!deviceView);
        deviceTab.setAccent(ACCENT);
        deviceTab.setSelected(deviceView);

        boolean main = !deviceView;
        boolean substanceMode = menu.sensorMode() == MatterLevelEmitterBlockEntity.SensorMode.SUBSTANCE;
        boolean resourceMode = isResourceMode(menu.sensorMode());
        sensorModeButton.visible = sensorModeButton.active = main;
        modeButton.visible = modeButton.active = main;
        thresholdBox.visible = thresholdBox.active = main;
        hysteresisButton.visible = hysteresisButton.active = main;
        resetThresholdBox.visible = main && menu.hysteresisEnabled();
        resetThresholdBox.active = main && menu.hysteresisEnabled();
        searchBox.visible = searchBox.active = main && (substanceMode || resourceMode);
        clearButton.visible = main && (substanceMode || resourceMode);
        clearButton.active = main && ((substanceMode && menu.target() != null) || (resourceMode && menu.resourceFilter() != null));
        if (!main) {
            TextInputFocus.blur(this, thresholdBox);
            TextInputFocus.blur(this, resetThresholdBox);
            TextInputFocus.blur(this, searchBox);
        } else {
            if (!menu.hysteresisEnabled()) TextInputFocus.blur(this, resetThresholdBox);
            if (!substanceMode && !resourceMode) TextInputFocus.blur(this, searchBox);
        }

        sensorModeButton.setIcon(sensorModeIcon(menu.sensorMode()));
        sensorModeButton.setMessage(sensorModeLabel(menu.sensorMode()));
        sensorModeButton.setTooltip(Tooltip.create(sensorModeLabel(menu.sensorMode()).copy().append("\n").append(sensorModeHint(menu.sensorMode()))));
        modeButton.setMessage(modeLabel(menu.emitWhenBelow()));
        modeButton.setTooltip(Tooltip.create(modeLabel(menu.emitWhenBelow()).copy().append("\n").append(modeHint(menu.emitWhenBelow()))));
        hysteresisButton.setIcon(menu.hysteresisEnabled() ? UiIcon.LOOP : UiIcon.LOOP_OFF);
        hysteresisButton.setMessage(hysteresisLabel(menu.hysteresisEnabled()));
        hysteresisButton.setSelected(menu.hysteresisEnabled());
        if (devicePanel != null) {
            devicePanel.refresh(deviceView, ACCENT);
        }

        var serverDraft = currentMenuDraft();
        if (pendingDraft != null) {
            if (serverDraft.equals(pendingDraft)) {
                pendingDraft = null;
                pendingDraftTicks = 0;
            } else if (--pendingDraftTicks <= 0) {
                pendingDraft = null;
                draft = serverDraft;
            }
        } else {
            draft = serverDraft;
        }
        if (!thresholdBox.isFocused()) {
            String canonical = Long.toString(draft.threshold());
            if (!canonical.equals(thresholdBox.getValue())) {
                updatingThresholdBox = true;
                thresholdBox.setValue(canonical);
                updatingThresholdBox = false;
            }
            lastSyncedThreshold = draft.threshold();
        }
        if (!resetThresholdBox.isFocused()) {
            String canonical = Long.toString(draft.resetThreshold());
            if (!canonical.equals(resetThresholdBox.getValue())) {
                updatingResetBox = true;
                resetThresholdBox.setValue(canonical);
                updatingResetBox = false;
            }
            lastSyncedReset = draft.resetThreshold();
        }

        for (int i = 0; i < tiles.size(); i++) {
            var tile = tiles.get(i);
            int index = scroll.offset() * COLUMNS + i;
            tile.key = index < filtered.size() ? filtered.get(index) : null;
            tile.visible = main && substanceMode && !filtered.isEmpty();
            tile.active = main && substanceMode && tile.key != null;
            tile.selected = tile.key != null && tile.key.equals(menu.target());
            if (tile.visible && tile.key != null) {
                long shownAmount = tile.selected ? menu.observedStock() : 0L;
                tile.setMessage(SubstanceNames.labelled(tile.key));
                tile.setTooltip(Tooltip.create(
                        SubstanceDetails.joined(SubstanceDetails.tooltip(new SubstanceDetails.Hover(tile.key, shownAmount), true))
                                .append("\n").append(tr(tile.selected ? "selected_substance" : "click_to_monitor"))
                                .append("\n").append(Component.translatable("screen.rematter.ui.pin_toggle"))));
            } else {
                tile.setMessage(Component.empty());
                tile.setTooltip(null);
            }
        }
        for (int i = 0; i < resourceRows.size(); i++) {
            var row = resourceRows.get(i);
            int idx = scroll.offset() + i;
            row.choice = idx < resourceChoices.size() ? resourceChoices.get(idx) : null;
            row.visible = main && resourceMode && !resourceChoices.isEmpty();
            row.active = main && resourceMode && row.choice != null;
            row.selected = row.choice != null && row.choice.id().equals(menu.resourceFilter());
            if (row.visible && row.choice != null) {
                row.setTooltip(Tooltip.create(Component.literal(row.choice.label() + "\n" + row.choice.id())));
            } else {
                row.setTooltip(null);
            }
        }
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        if (catalogue != ClientChemistry.current()
                || !Objects.equals(lastSyncedTarget, menu.target())
                || !Objects.equals(lastSyncedResourceFilter, menu.resourceFilter())
                || lastSyncedSensorMode != menu.sensorMode()
                || favoritesRevision != StockFavorites.get().revision()) {
            lastSyncedTarget = menu.target();
            lastSyncedResourceFilter = menu.resourceFilter();
            lastSyncedSensorMode = menu.sensorMode();
            rebuild();
        } else {
            refresh();
        }
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float partial) {
        super.extractBackground(g, mx, my, partial);
        ScreenChrome.panel(g, leftPos, topPos, imageWidth, imageHeight);
        g.fill(leftPos + 8, topPos + 17, leftPos + imageWidth - 8, topPos + 18, UiPalette.BORDER);
        g.fill(leftPos + 8, topPos + 17, leftPos + 56, topPos + 18, ACCENT);
        if (deviceView) {
            if (devicePanel != null) devicePanel.extractBackground(g);
            return;
        }

        ScreenChrome.inset(g, leftPos + 112, topPos + 54, 90, 18);
        if (menu.hysteresisEnabled()) {
            ScreenChrome.inset(g, leftPos + 112, topPos + 74, 90, 18);
        }
        if (menu.sensorMode() == MatterLevelEmitterBlockEntity.SensorMode.SUBSTANCE || isResourceMode(menu.sensorMode())) {
            ScreenChrome.inset(g, leftPos + 12, topPos + 96, 212, 18);
            ScreenChrome.icon(g, UiIcon.SEARCH, leftPos + 13, topPos + 97, UiPalette.MUTED);
            bar.extractRenderState(g);
        } else {
            ScreenChrome.inset(g, leftPos + 12, topPos + 98, 212, 92);
        }
    }

    @Override
    protected void extractLabels(GuiGraphicsExtractor g, int mx, int my) {
        DeviceGeneralPanel.drawTitle(g, font, menu.customName(), title, imageWidth - 16);
        if (deviceView) {
            if (devicePanel != null) devicePanel.extractLabels(g, leftPos, topPos);
            return;
        }

        boolean netReady = menu.networkReady();
        boolean emitting = menu.emitting();
        var sMode = menu.sensorMode();
        boolean substanceMode = sMode == MatterLevelEmitterBlockEntity.SensorMode.SUBSTANCE;
        UiIcon netIcon = netReady ? UiIcon.NETWORK_ONLINE : UiIcon.NETWORK_OFFLINE;
        int netTint = netReady ? UiPalette.ACCENT_BRIGHT : UiPalette.MUTED;
        ScreenChrome.icon(g, netIcon, 12, 20, netTint);

        UiIcon signalIcon = emitting ? UiIcon.STATUS_WORKING : UiIcon.STATUS_IDLE;
        ScreenChrome.icon(g, signalIcon, 28, 20, UiPalette.WHITE);
        Component signalText = (substanceMode && menu.target() == null)
                ? tr("status_unconfigured")
                : !netReady
                ? tr("status_offline")
                : tr(emitting ? "status_emitting" : "status_standby");
        int signalColor = emitting ? UiPalette.ACCENT_BRIGHT : !netReady ? UiPalette.WARNING : UiPalette.TEXT;
        ScreenChrome.text(g, font, signalText.getString(), 46, 24, 96, signalColor);

        String unit = sensorUnit(sMode);
        if (substanceMode) {
            var target = menu.target();
            if (target != null) {
                SubstanceIcon.draw(g, 12, 36, target);
                String stockLine = tr("stock_readout",
                        SubstanceNames.labelled(target).getString(),
                        Quantities.compact(menu.observedStock()) + unit,
                        Quantities.compact(menu.threshold()) + unit).getString();
                ScreenChrome.text(g, font, stockLine, 32, 40, 192, UiPalette.TEXT);
            } else {
                ScreenChrome.text(g, font, tr("select_prompt").getString(), 12, 40, 212, UiPalette.MUTED);
            }
            if (filtered.isEmpty()) {
                ScreenChrome.text(g, font, tr("no_matches").getString(), 16, 134, 194, UiPalette.MUTED);
            }
        } else if (isResourceMode(sMode)) {
            String label = menu.resourceFilter() == null
                    ? tr(sMode == MatterLevelEmitterBlockEntity.SensorMode.FLUID_LEVEL ? "any_fluid" : "any_gas").getString()
                    : menu.resourceFilter().getPath();
            String line = tr("stock_readout", label,
                    Quantities.compact(menu.observedStock()) + unit,
                    Quantities.compact(menu.threshold()) + unit).getString();
            ScreenChrome.text(g, font, line, 12, 40, 212, UiPalette.TEXT);
            if (resourceChoices.isEmpty()) {
                ScreenChrome.text(g, font, tr("no_matches").getString(), 16, 134, 194, UiPalette.MUTED);
            }
        } else {
            String line = tr("stock_readout",
                    sensorModeLabel(sMode).getString(),
                    Quantities.compact(menu.observedStock()) + unit,
                    Quantities.compact(menu.threshold()) + unit).getString();
            ScreenChrome.text(g, font, line, 12, 40, 212, UiPalette.TEXT);
            ScreenChrome.text(g, font, sensorModeHint(sMode).getString(), 18, 108, 200, UiPalette.TEXT);
            if (menu.hysteresisEnabled()) {
                String hLine = tr(menu.emitWhenBelow() ? "hysteresis_summary_below" : "hysteresis_summary_above",
                        Quantities.compact(menu.threshold()) + unit,
                        Quantities.compact(menu.resetThreshold()) + unit).getString();
                ScreenChrome.text(g, font, hLine, 18, 128, 200, UiPalette.ACCENT_BRIGHT);
            }
            if (sMode == MatterLevelEmitterBlockEntity.SensorMode.ENERGY_PERCENT) {
                int bw = 196;
                int fill = (int) Math.clamp((long) bw * menu.observedStock() / 100L, 0, bw);
                g.fill(18, 152, 18 + bw, 160, UiPalette.HIGHLIGHT);
                if (fill > 0) g.fill(18, 152, 18 + fill, 160, UiPalette.EMBER);
            }
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
        super.extractRenderState(g, mx, my, partial);
        if (deviceView) return;
        int x = mx - leftPos, y = my - topPos;
        String unit = sensorUnit(menu.sensorMode());
        if (menu.sensorMode() == MatterLevelEmitterBlockEntity.SensorMode.SUBSTANCE
                && menu.target() != null && x >= 12 && x < 224 && y >= 36 && y < 52) {
            g.setComponentTooltipForNextFrame(font, List.of(
                    SubstanceNames.labelled(menu.target()),
                    tr("exact_stock", Quantities.number(menu.observedStock()), Quantities.number(menu.threshold()))), mx, my);
        } else if (x >= 112 && x < 204 && y >= 54 && y < 72 && !thresholdBox.isFocused()) {
            g.setComponentTooltipForNextFrame(font, List.of(
                    tr("threshold"),
                    tr("threshold_hint", Quantities.number(menu.threshold()) + unit)), mx, my);
        } else if (menu.hysteresisEnabled() && x >= 112 && x < 204 && y >= 74 && y < 92 && !resetThresholdBox.isFocused()) {
            g.setComponentTooltipForNextFrame(font, List.of(
                    tr("reset_threshold"),
                    tr("reset_threshold_hint", Quantities.number(menu.resetThreshold()) + unit)), mx, my);
        }
    }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (!deviceView && (menu.sensorMode() == MatterLevelEmitterBlockEntity.SensorMode.SUBSTANCE || isResourceMode(menu.sensorMode()))
                && x >= leftPos + GRID_X && x < leftPos + GRID_X + COLUMNS * PITCH + 10
                && y >= topPos + GRID_Y && y < topPos + GRID_Y + ROWS * PITCH) {
            scroll.wheel(dy);
            refresh();
            return true;
        }
        return super.mouseScrolled(x, y, dx, dy);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (!deviceView) {
            if (TextInputFocus.clickInset(this, thresholdBox, event, leftPos + 112, topPos + 54, 90, 18)) return true;
            if (menu.hysteresisEnabled() && TextInputFocus.clickInset(this, resetThresholdBox, event, leftPos + 112, topPos + 74, 90, 18)) return true;
            if ((menu.sensorMode() == MatterLevelEmitterBlockEntity.SensorMode.SUBSTANCE || isResourceMode(menu.sensorMode()))
                    && TextInputFocus.clickSearchInset(this, searchBox, event, leftPos + 12, topPos + 96, 212, 18)) return true;
        } else if (devicePanel != null && devicePanel.handlesClick(this, event)) {
            return true;
        }
        TextInputFocus.beforeMouseClick(this, event);
        if (!deviceView && (menu.sensorMode() == MatterLevelEmitterBlockEntity.SensorMode.SUBSTANCE || isResourceMode(menu.sensorMode()))) {
            if (event.button() == 1 && menu.sensorMode() == MatterLevelEmitterBlockEntity.SensorMode.SUBSTANCE) {
                var hovered = substanceAt(event.x(), event.y());
                if (hovered.isPresent()) {
                    SubstanceDetails.open(hovered.get(), ACCENT);
                    return true;
                }
            }
            if (bar.mouseClicked(event.x(), event.y(), event.button())) {
                refresh();
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public Optional<SubstanceDetails.Hover> substanceAt(double x, double y) {
        if (deviceView || menu.sensorMode() != MatterLevelEmitterBlockEntity.SensorMode.SUBSTANCE) return Optional.empty();
        for (var tile : tiles) {
            if (tile.visible && tile.key != null
                    && x >= tile.getX() && x < tile.getX() + tile.getWidth()
                    && y >= tile.getY() && y < tile.getY() + tile.getHeight()) {
                long amount = tile.selected ? menu.observedStock() : 0L;
                return Optional.of(new SubstanceDetails.Hover(tile.key, amount));
            }
        }
        return Optional.empty();
    }

    @Override
    public Rect2i substancePanelBounds() {
        return new Rect2i(leftPos, topPos, imageWidth, imageHeight);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (!deviceView && (menu.sensorMode() == MatterLevelEmitterBlockEntity.SensorMode.SUBSTANCE || isResourceMode(menu.sensorMode()))
                && bar.mouseDragged(event.x(), event.y())) {
            refresh();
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
        if (devicePanel != null && devicePanel.handlesKey(event)) return true;
        if (!deviceView && !event.isEscape()
                && (thresholdBox.canConsumeInput() || resetThresholdBox.canConsumeInput() || searchBox.canConsumeInput())) {
            if (thresholdBox.isFocused()) {
                if (event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER) {
                    TextInputFocus.blur(this, thresholdBox);
                    updatingThresholdBox = true;
                    thresholdBox.setValue(Long.toString(draft.threshold()));
                    updatingThresholdBox = false;
                    return true;
                }
                if (thresholdBox.keyPressed(event)) return true;
            }
            if (resetThresholdBox.isFocused()) {
                if (event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER) {
                    TextInputFocus.blur(this, resetThresholdBox);
                    updatingResetBox = true;
                    resetThresholdBox.setValue(Long.toString(draft.resetThreshold()));
                    updatingResetBox = false;
                    return true;
                }
                if (resetThresholdBox.keyPressed(event)) return true;
            }
            if (searchBox.isFocused()) {
                if (isResourceMode(draft.mode())
                        && (event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER)) {
                    String raw = searchBox.getValue().strip().toLowerCase(Locale.ROOT);
                    if (!raw.isEmpty()) {
                        Identifier parsed = Identifier.tryParse(raw.contains(":") ? raw : "minecraft:" + raw);
                        if (parsed != null) {
                            sendConfig(draft.mode(), draft.target(), draft.threshold(), draft.emitBelow(),
                                    draft.hysteresis(), draft.resetThreshold(), parsed);
                            TextInputFocus.blur(this, searchBox);
                            return true;
                        }
                    }
                }
                if (searchBox.keyPressed(event)) return true;
            }
            if (event.key() != GLFW.GLFW_KEY_TAB) return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (devicePanel != null && devicePanel.handlesChar(event)) return true;
        if (!deviceView) {
            if (thresholdBox.isFocused()) return thresholdBox.charTyped(event);
            if (resetThresholdBox.isFocused()) return resetThresholdBox.charTyped(event);
            if (searchBox.isFocused()) return searchBox.charTyped(event);
        }
        return super.charTyped(event);
    }

    private final class ResourcePickRow extends Button {
        private @Nullable ResourceChoice choice;
        private boolean selected;

        private ResourcePickRow(Builder builder) { super(builder); }

        @Override protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float partial) {
            ScreenChrome.raised(g, getX(), getY(), getWidth(), getHeight(), selected || isHoveredOrFocused(), active);
            if (choice != null) {
                int color = PressurizedCanisterVisuals.fluidColor(choice.id());
                g.fill(getX() + 3, getY() + 3, getX() + 6, getY() + getHeight() - 3, color);
                String text = choice.label() + "  (" + choice.id() + ")";
                ScreenChrome.text(g, font, text, getX() + 9, getY() + 4, getWidth() - 12, selected ? ACCENT : UiPalette.TEXT);
            }
        }
    }

    private final class SubstanceTile extends Button {
        private @Nullable SubstanceKey key;
        private boolean selected;

        private SubstanceTile(Builder builder) {
            super(builder);
        }

        @Override
        public void onPress(InputWithModifiers input) {
            if (key != null && input.hasShiftDown()) {
                togglePin(key);
                return;
            }
            super.onPress(input);
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float partial) {
            ScreenChrome.raised(g, getX(), getY(), getWidth(), getHeight(), selected || isHoveredOrFocused(), active);
            if (key != null) {
                int iconAccent = ReservedSubstances.reserved(key) ? UiPalette.PRIMAL : ACCENT;
                SubstanceIcon.draw(g, getX() + 1, getY() + 1, key);
                if (favorite(key)) {
                    g.fill(getX() + getWidth() - 4, getY() + 2, getX() + getWidth() - 2, getY() + 4, UiPalette.AMBER);
                }
                if (selected) {
                    g.fill(getX() + 1, getY() + getHeight() - 2, getX() + getWidth() - 1, getY() + getHeight() - 1, iconAccent);
                }
            }
        }
    }
}
