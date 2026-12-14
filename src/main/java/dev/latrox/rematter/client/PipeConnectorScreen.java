package dev.latrox.rematter.client;

import static dev.latrox.rematter.client.UiPalette.*;

import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ReservedSubstances;
import dev.latrox.rematter.client.ui.DarkButton;
import dev.latrox.rematter.client.ui.ScrollBar;
import dev.latrox.rematter.client.ui.ScrollModel;
import dev.latrox.rematter.content.CellPartitionData;
import dev.latrox.rematter.content.PipeConnectionMode;
import dev.latrox.rematter.content.PipeConnectorConfig;
import dev.latrox.rematter.content.PipeConnectorMenu;
import dev.latrox.rematter.content.PipeDistributionMode;
import dev.latrox.rematter.content.PipeMedium;
import dev.latrox.rematter.content.PipeSideOverride;
import dev.latrox.rematter.content.RedstoneMode;
import dev.latrox.rematter.network.ClientChemistry;
import dev.latrox.rematter.network.PipeConnectorPayload;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import org.anti_ad.mc.ipn.api.IPNIgnore;
import org.anti_ad.mc.ipn.api.IPNPlayerSideOnly;
import org.jspecify.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * Clean 3-tab built-in Transport Pipe Connector GUI (Item, Fluid, Gas Pipes):
 * Tab 0 (Connector): Dynamic target bar or multi-endpoint chips for live connected devices, Mode, Distribution, Priority (-4..+4), Redstone, Filter summary.
 * Tab 1 (Filter): Medium-specific visual icon picker + search + Whitelist/Blacklist + 8 ghost-clickable filter slots, with target badge.
 * Tab 2 (Settings): Pipe Security (Public / Team / Private).
 */
@IPNIgnore
@IPNPlayerSideOnly
public final class PipeConnectorScreen extends AbstractContainerScreen<PipeConnectorMenu> {
    private enum Tab { CONNECTOR, FILTER, SETTINGS }

    private static final int W = 236, H = 216;
    private static final int GRID_COLS = 11, GRID_ROWS = 2, GRID_X = 12, GRID_Y = 78, TILE = 18;
    private static final Direction[] SIDE_ORDER = {
            Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST, Direction.UP, Direction.DOWN
    };

    private record ResourceChoice(Identifier id, String displayLabel, ItemStack itemIcon, FluidResource fluidRes) {}
    private record EndpointInfo(Direction side, ItemStack icon, Component blockName, Component dirLabel, boolean hasBlock) {}

    private final ScrollModel scroll = new ScrollModel(GRID_ROWS);
    private final ScrollBar bar = new ScrollBar(scroll);
    private final List<EndpointChipButton> endpointButtons = new ArrayList<>();
    private List<Direction> currentEndpoints = List.of();
    private final List<FilterSlotButton> filterSlots = new ArrayList<>();
    private final List<PickerTileButton> pickerTiles = new ArrayList<>();

    private DarkButton connectorTab, filterTab, settingsTab;
    private DarkButton modeBtn, distBtn, prioDecBtn, prioIncBtn, redstoneBtn, openFilterBtn;
    private DarkButton filterModeBtn, addIdBtn, clearFilterBtn;
    private DarkButton securityBtn;
    private EditBox searchBox;

    private Tab tab = Tab.CONNECTOR;
    private Direction selectedSide;
    private final PipeConnectorMenu.DraftState draft = new PipeConnectorMenu.DraftState();
    private List<ResourceChoice> pickerItems = List.of();

    public PipeConnectorScreen(PipeConnectorMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, W, H);
        this.selectedSide = menu.initialSide();
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("screen.rematter.pipe_connector." + key, args);
    }

    private int accent() {
        return switch (menu.tier()) {
            case BASIC -> TIER_BASIC;
            case REINFORCED -> TIER_REINFORCED;
            case RESONANT -> TIER_RESONANT;
            case PRIMAL -> PRIMAL;
        };
    }

    @Override protected void init() {
        super.init();
        leftPos = Math.max(23, leftPos);
        draft.onInit(menu);

        connectorTab = addRenderableWidget(DarkButton.icon(UiIcon.EXCHANGE, tr("tab_connector"), tr("tab_connector_hint"),
                leftPos - 22, topPos + 18, 24, 22, b -> switchTab(Tab.CONNECTOR)));
        filterTab = addRenderableWidget(DarkButton.icon(UiIcon.SEARCH, tr("tab_filter"), tr("tab_filter_hint"),
                leftPos - 22, topPos + 42, 24, 22, b -> switchTab(Tab.FILTER)));
        settingsTab = DeviceGeneralPanel.createSettingsTab(this::addRenderableWidget, leftPos, topPos, 2, accent(),
                () -> switchTab(Tab.SETTINGS));

        // --- Tab 0: Dynamic device-endpoint selector chips (shown ONLY when >=2 real device endpoints exist) ---
        endpointButtons.clear();
        for (int i = 0; i < SIDE_ORDER.length; i++) {
            int idx = i;
            endpointButtons.add(addRenderableWidget(new EndpointChipButton(
                    Button.builder(Component.translatable("direction.rematter." + SIDE_ORDER[i].getName()),
                                    b -> onEndpointChipClick(idx))
                            .bounds(leftPos + 12 + i * 22, topPos + 19, 20, 18))));
        }

        // Row 1 (y = 40): Side Mode + Distribution
        PipeSideOverride initOv = draftOverride();
        PipeConnectorConfig initCfg = draftConfig();
        var initSec = menu.securityMode();
        modeBtn = addRenderableWidget(DarkButton.labelIcon(UiIcon.EXCHANGE,
                Component.translatable("port.rematter.pipe_mode." + initOv.getSerializedName()), tr("mode_hint"),
                leftPos + 12, topPos + 40, 104, 18, b -> {
                    if (!hasSelectedEndpoint()) return;
                    sendSideConfig(draftOverride().step(true), draftConfig());
                }));
        distBtn = addRenderableWidget(DarkButton.labelIcon(UiIcon.LOOP,
                initCfg.distribution().label(), tr("dist_hint"),
                leftPos + 120, topPos + 40, 104, 18, b -> {
                    PipeConnectorConfig cur = draftConfig();
                    sendSideConfig(draftOverride(), new PipeConnectorConfig(cur.distribution().next(true),
                            cur.priority(), cur.redstoneMode(), cur.filterWhitelist(), cur.filterIds()));
                }));

        // Row 2 (y = 62): Priority (- / +) + Redstone Mode
        prioDecBtn = addRenderableWidget(DarkButton.icon(UiIcon.MINUS, tr("prio_dec"), tr("prio_hint"),
                leftPos + 12, topPos + 62, 18, 18, b -> adjustPriority(-1)));
        prioIncBtn = addRenderableWidget(DarkButton.icon(UiIcon.PLUS, tr("prio_inc"), tr("prio_hint"),
                leftPos + 98, topPos + 62, 18, 18, b -> adjustPriority(1)));
        redstoneBtn = addRenderableWidget(DarkButton.labelIcon(UiIcon.REDSTONE,
                Component.translatable("screen.rematter.redstone." + initCfg.redstoneMode().getSerializedName()), tr("redstone_hint"),
                leftPos + 120, topPos + 62, 104, 18, b -> {
                    PipeConnectorConfig cur = draftConfig();
                    sendSideConfig(draftOverride(), new PipeConnectorConfig(cur.distribution(), cur.priority(),
                            cur.redstoneMode().stepSimple(true), cur.filterWhitelist(), cur.filterIds()));
                }));

        // Row 3 (y = 88): Quick open Filter tab button
        openFilterBtn = addRenderableWidget(DarkButton.labelIcon(UiIcon.SEARCH,
                tr("edit_filter", initCfg.filterIds().size()), tr("tab_filter_hint"),
                leftPos + 150, topPos + 88, 70, 18, b -> switchTab(Tab.FILTER)));

        // --- Tab 1: Filter ---
        filterModeBtn = addRenderableWidget(DarkButton.labelIcon(UiIcon.EXCHANGE,
                Component.translatable(initCfg.filterWhitelist()
                        ? "screen.rematter.matter_void.whitelist" : "screen.rematter.matter_void.blacklist"),
                tr("filter_mode_hint"),
                leftPos + 12, topPos + 20, 134, 16, b -> {
                    PipeConnectorConfig cur = draftConfig();
                    sendSideConfig(draftOverride(), new PipeConnectorConfig(cur.distribution(), cur.priority(),
                            cur.redstoneMode(), !cur.filterWhitelist(), cur.filterIds()));
                }));
        clearFilterBtn = addRenderableWidget(DarkButton.labelIcon(UiIcon.CLEAR, tr("clear"), tr("clear_hint"),
                leftPos + 150, topPos + 20, 74, 16, b -> {
                    PipeConnectorConfig cur = draftConfig();
                    sendSideConfig(draftOverride(), new PipeConnectorConfig(cur.distribution(), cur.priority(),
                            cur.redstoneMode(), cur.filterWhitelist(), List.of()));
                }));

        String q = searchBox == null ? "" : searchBox.getValue();
        searchBox = addRenderableWidget(new EditBox(font, leftPos + 30, topPos + 41, 166, 12, tr("search")));
        searchBox.setMaxLength(CellPartitionData.MAX_ID_LENGTH);
        searchBox.setBordered(false);
        searchBox.setTextColor(TEXT);
        searchBox.setHint(tr("search").copy().withStyle(s -> s.withColor(MUTED & (WHITE >>> 8))));
        searchBox.setValue(q);
        searchBox.setResponder(v -> { scroll.reset(); rebuildChoices(); });

        addIdBtn = addRenderableWidget(DarkButton.icon(UiIcon.CONFIRM, tr("add_id"), tr("add_id_hint"),
                leftPos + 204, topPos + 38, 20, 16, b -> addTypedFilterId()));

        filterSlots.clear();
        for (int i = 0; i < PipeConnectorConfig.MAX_FILTER_ENTRIES; i++) {
            int idx = i;
            filterSlots.add(addRenderableWidget(new FilterSlotButton(
                    Button.builder(Component.empty(), b -> onFilterSlotClick(idx))
                            .bounds(leftPos + 12 + i * 19, topPos + 57, 18, 18))));
        }

        pickerTiles.clear();
        for (int i = 0; i < GRID_COLS * GRID_ROWS; i++) {
            int idx = i;
            pickerTiles.add(addRenderableWidget(new PickerTileButton(
                    Button.builder(Component.empty(), b -> toggleGridTile(idx))
                            .bounds(leftPos + GRID_X + (i % GRID_COLS) * TILE,
                                    topPos + GRID_Y + (i / GRID_COLS) * TILE, TILE, TILE))));
        }
        bar.setBounds(leftPos + GRID_X + GRID_COLS * TILE + 5, topPos + GRID_Y, 5, GRID_ROWS * TILE);

        // --- Tab 2: Settings (Pipe Security) ---
        securityBtn = addRenderableWidget(DarkButton.labelIcon(UiIcon.LOCKED,
                Component.translatable("screen.rematter.security." + initSec.getSerializedName()),
                Component.translatable("screen.rematter.security_hint." + initSec.getSerializedName()),
                leftPos + 12, topPos + 38, W - 24, 18, b -> {
                    if (minecraft != null && minecraft.gameMode != null) {
                        minecraft.gameMode.handleInventoryButtonClick(menu.containerId, PipeConnectorMenu.CYCLE_SECURITY);
                    }
                }));

        rebuildChoices();
    }

    @Override protected void setInitialFocus() {}

    private PipeSideOverride draftOverride() { return draft.overrideOf(selectedSide); }
    private PipeConnectorConfig draftConfig() { return draft.configOf(selectedSide); }

    private boolean hasSelectedEndpoint() {
        return !currentEndpoints.isEmpty() && menu.isDeviceEndpointSide(selectedSide);
    }

    private List<Direction> computeVisibleEndpoints() {
        var list = new ArrayList<Direction>(SIDE_ORDER.length);
        for (Direction d : SIDE_ORDER) {
            if (menu.isDeviceEndpointSide(d)) {
                list.add(d);
            }
        }
        return list;
    }

    private EndpointInfo inspectEndpoint(Direction d) {
        Component dirLabel = Component.translatable("direction.rematter." + d.getName());
        if (minecraft == null || minecraft.level == null) {
            return new EndpointInfo(d, ItemStack.EMPTY, dirLabel, dirLabel, false);
        }
        BlockPos neighborPos = menu.position().relative(d);
        if (!minecraft.level.hasChunkAt(neighborPos)) {
            return new EndpointInfo(d, ItemStack.EMPTY, dirLabel, dirLabel, false);
        }
        BlockState st = minecraft.level.getBlockState(neighborPos);
        if (st.isAir()) {
            return new EndpointInfo(d, ItemStack.EMPTY, dirLabel, dirLabel, false);
        }
        Block block = st.getBlock();
        Item item = block.asItem();
        if (item == Items.AIR && !st.getFluidState().isEmpty()) {
            item = st.getFluidState().getType().getBucket();
        }
        ItemStack icon = item == Items.AIR ? ItemStack.EMPTY : new ItemStack(item);
        return new EndpointInfo(d, icon, block.getName(), dirLabel, true);
    }

    private int sideAccentColor(Direction d) {
        PipeSideOverride ov = d == selectedSide ? draftOverride() : menu.sideOverride(d);
        if (ov == PipeSideOverride.DISABLED) return BORDER;
        if (ov == PipeSideOverride.EXTRACT) return PORT_ENERGY_OUTPUT;
        if (ov == PipeSideOverride.INSERT) return PORT_ENERGY_INPUT;
        var cm = menu.connectionMode(d);
        if (cm == PipeConnectionMode.EXTRACT) return PORT_ENERGY_OUTPUT;
        if (cm == PipeConnectionMode.INSERT) return PORT_ENERGY_INPUT;
        if (cm == PipeConnectionMode.CONFIGURED) return AMBER;
        return accent();
    }

    private void onEndpointChipClick(int idx) {
        if (idx >= 0 && idx < currentEndpoints.size()) {
            selectSide(currentEndpoints.get(idx));
        }
    }

    private void selectSide(Direction next) {
        if (selectedSide == next || !menu.isDeviceEndpointSide(next)) return;
        selectedSide = next;
        draft.syncFromMenu(menu, selectedSide);
        if (tab == Tab.FILTER) rebuildChoices();
        else refresh();
    }

    private void switchTab(Tab next) {
        if (next == Tab.FILTER && !hasSelectedEndpoint()) return;
        tab = next;
        TextInputFocus.blurAny(this);
        if (next == Tab.FILTER) rebuildChoices();
        else refresh();
    }

    private void adjustPriority(int delta) {
        if (!hasSelectedEndpoint()) return;
        PipeConnectorConfig cur = draftConfig();
        int next = Math.clamp(cur.priority() + delta, PipeConnectorConfig.MIN_PRIORITY, PipeConnectorConfig.MAX_PRIORITY);
        if (next == cur.priority()) return;
        sendSideConfig(draftOverride(), new PipeConnectorConfig(cur.distribution(), next, cur.redstoneMode(),
                cur.filterWhitelist(), cur.filterIds()));
    }

    private void sendSideConfig(PipeSideOverride nextOverride, PipeConnectorConfig nextConfig) {
        if (!hasSelectedEndpoint()) return;
        ClientPacketDistributor.sendToServer(draft.recordLocalEdit(menu.containerId, selectedSide, nextOverride, nextConfig));
        refresh();
    }

    private void onFilterSlotClick(int idx) {
        if (!hasSelectedEndpoint()) return;
        ItemStack carried = menu.getCarried();
        if (!carried.isEmpty() && menu.medium() == PipeMedium.ITEM) {
            addIdentifier(BuiltInRegistries.ITEM.getKey(carried.getItem()));
            return;
        }
        PipeConnectorConfig curCfg = draftConfig();
        var cur = curCfg.filterIds();
        if (idx >= 0 && idx < cur.size()) {
            var next = new ArrayList<>(cur);
            next.remove(idx);
            sendSideConfig(draftOverride(), new PipeConnectorConfig(curCfg.distribution(), curCfg.priority(),
                    curCfg.redstoneMode(), curCfg.filterWhitelist(), next));
        }
    }

    private void addIdentifier(@Nullable Identifier id) {
        if (!hasSelectedEndpoint() || id == null || id.getPath().isEmpty()
                || id.toString().length() > CellPartitionData.MAX_ID_LENGTH) return;
        PipeConnectorConfig curCfg = draftConfig();
        var cur = curCfg.filterIds();
        if (cur.contains(id) || cur.size() >= PipeConnectorConfig.MAX_FILTER_ENTRIES) return;
        var next = new ArrayList<>(cur);
        next.add(id);
        sendSideConfig(draftOverride(), new PipeConnectorConfig(curCfg.distribution(), curCfg.priority(),
                curCfg.redstoneMode(), curCfg.filterWhitelist(), next));
    }

    private void toggleIdentifier(Identifier id) {
        if (!hasSelectedEndpoint() || id == null || id.getPath().isEmpty()
                || id.toString().length() > CellPartitionData.MAX_ID_LENGTH) return;
        PipeConnectorConfig curCfg = draftConfig();
        var next = new ArrayList<>(curCfg.filterIds());
        if (next.contains(id)) {
            next.remove(id);
        } else {
            if (next.size() >= PipeConnectorConfig.MAX_FILTER_ENTRIES) return;
            next.add(id);
        }
        sendSideConfig(draftOverride(), new PipeConnectorConfig(curCfg.distribution(), curCfg.priority(),
                curCfg.redstoneMode(), curCfg.filterWhitelist(), next));
    }

    private void toggleGridTile(int tileIdx) {
        if (!hasSelectedEndpoint()) return;
        ItemStack carried = menu.getCarried();
        if (!carried.isEmpty() && menu.medium() == PipeMedium.ITEM) {
            addIdentifier(BuiltInRegistries.ITEM.getKey(carried.getItem()));
            return;
        }
        int index = scroll.offset() * GRID_COLS + tileIdx;
        if (index >= 0 && index < pickerItems.size()) toggleIdentifier(pickerItems.get(index).id());
    }

    private void addTypedFilterId() {
        if (!hasSelectedEndpoint() || searchBox == null) return;
        String raw = searchBox.getValue().strip().toLowerCase(Locale.ROOT);
        if (raw.isEmpty()) return;
        Identifier parsed = Identifier.tryParse(raw.contains(":") ? raw : "minecraft:" + raw);
        if (parsed != null && !parsed.getPath().isEmpty() && parsed.toString().length() <= CellPartitionData.MAX_ID_LENGTH) {
            addIdentifier(parsed);
            searchBox.setValue("");
        }
    }

    private ResourceChoice describeIdentifier(Identifier id) {
        if (menu.medium() == PipeMedium.ITEM && BuiltInRegistries.ITEM.containsKey(id)) {
            Item item = BuiltInRegistries.ITEM.getValue(id);
            if (item != Items.AIR) {
                ItemStack st = new ItemStack(item);
                return new ResourceChoice(id, st.getHoverName().getString(), st, FluidResource.EMPTY);
            }
        }
        if (menu.medium() == PipeMedium.FLUID && BuiltInRegistries.FLUID.containsKey(id)) {
            Fluid fluid = BuiltInRegistries.FLUID.getValue(id);
            if (fluid != Fluids.EMPTY) {
                FluidResource fr = FluidResource.of(fluid);
                return new ResourceChoice(id, fr.getHoverName().getString(), ItemStack.EMPTY, fr);
            }
        }
        if (menu.medium() == PipeMedium.GAS) {
            return new ResourceChoice(id, SubstanceNames.substance(id.toString(), "gas", true).getString(),
                    ItemStack.EMPTY, FluidResource.EMPTY);
        }
        return new ResourceChoice(id, id.getPath().isEmpty() ? id.toString() : id.getPath(), ItemStack.EMPTY, FluidResource.EMPTY);
    }

    private void rebuildChoices() {
        var all = new LinkedHashMap<Identifier, ResourceChoice>();
        String query = searchBox == null ? "" : searchBox.getValue().strip().toLowerCase(Locale.ROOT);

        if (menu.medium() == PipeMedium.ITEM) {
            if (minecraft != null && minecraft.player != null) {
                var inv = minecraft.player.getInventory();
                for (int i = 0; i < inv.getContainerSize(); i++) {
                    ItemStack st = inv.getItem(i);
                    if (st.isEmpty()) continue;
                    Identifier id = BuiltInRegistries.ITEM.getKey(st.getItem());
                    if (id != null && id.toString().length() <= CellPartitionData.MAX_ID_LENGTH) {
                        all.putIfAbsent(id, new ResourceChoice(id, st.getHoverName().getString(),
                                st.copyWithCount(1), FluidResource.EMPTY));
                    }
                }
            }
            int added = 0;
            int limit = query.length() >= 2 ? 128 : 66;
            for (Item item : BuiltInRegistries.ITEM) {
                if (item == Items.AIR) continue;
                Identifier id = BuiltInRegistries.ITEM.getKey(item);
                if (id == null || id.toString().length() > CellPartitionData.MAX_ID_LENGTH || all.containsKey(id)) continue;
                ItemStack st = new ItemStack(item);
                String name = st.getHoverName().getString();
                if (query.isEmpty() || id.toString().toLowerCase(Locale.ROOT).contains(query)
                        || name.toLowerCase(Locale.ROOT).contains(query)) {
                    all.put(id, new ResourceChoice(id, name, st, FluidResource.EMPTY));
                    if (++added >= limit) break;
                }
            }
        } else if (menu.medium() == PipeMedium.FLUID) {
            for (Fluid fluid : BuiltInRegistries.FLUID) {
                if (fluid == Fluids.EMPTY || !fluid.isSource(fluid.defaultFluidState())) continue;
                Identifier id = BuiltInRegistries.FLUID.getKey(fluid);
                if (id != null && id.toString().length() <= CellPartitionData.MAX_ID_LENGTH) {
                    FluidResource fr = FluidResource.of(fluid);
                    all.putIfAbsent(id, new ResourceChoice(id, fr.getHoverName().getString(), ItemStack.EMPTY, fr));
                }
            }
        } else {
            var catalogue = ClientChemistry.current();
            if (catalogue != null) {
                for (var def : catalogue.substances()) {
                    if (ReservedSubstances.reserved(def.id()) || !def.phases().contains(Phase.GAS)) continue;
                    Identifier id = Identifier.tryParse(def.id().toString());
                    if (id != null && id.toString().length() <= CellPartitionData.MAX_ID_LENGTH) {
                        all.putIfAbsent(id, new ResourceChoice(id,
                                SubstanceNames.substance(def.id().toString(), "gas", true).getString(),
                                ItemStack.EMPTY, FluidResource.EMPTY));
                    }
                }
            }
        }

        var curFilterIds = draftConfig().filterIds();
        for (Identifier id : curFilterIds) {
            all.putIfAbsent(id, describeIdentifier(id));
        }
        pickerItems = all.values().stream()
                .filter(c -> query.isEmpty()
                        || c.id().toString().toLowerCase(Locale.ROOT).contains(query)
                        || c.displayLabel().toLowerCase(Locale.ROOT).contains(query))
                .sorted((a, b) -> {
                    boolean aSel = curFilterIds.contains(a.id());
                    boolean bSel = curFilterIds.contains(b.id());
                    if (aSel != bSel) return aSel ? -1 : 1;
                    return a.displayLabel().compareToIgnoreCase(b.displayLabel());
                })
                .toList();
        scroll.setSize((pickerItems.size() + GRID_COLS - 1) / GRID_COLS);
        refresh();
    }

    public List<Rect2i> viewerExclusionAreas() {
        var areas = new ArrayList<Rect2i>(3);
        for (var b : new DarkButton[]{connectorTab, filterTab, settingsTab}) {
            if (b != null && b.visible) areas.add(new Rect2i(b.getX(), b.getY(), b.getWidth(), b.getHeight()));
        }
        return areas;
    }

    @Override protected boolean hasClickedOutside(double mx, double my, int x, int y) {
        for (var r : viewerExclusionAreas()) {
            if (mx >= r.getX() && mx < r.getX() + r.getWidth() && my >= r.getY() && my < r.getY() + r.getHeight()) return false;
        }
        return super.hasClickedOutside(mx, my, x, y);
    }

    private void refresh() {
        if (securityBtn == null) return;
        currentEndpoints = computeVisibleEndpoints();
        boolean hasEndpoint = !currentEndpoints.isEmpty();
        boolean sideSwitched = false;
        if (!hasEndpoint) {
            if (tab == Tab.FILTER) tab = Tab.CONNECTOR;
        } else if (!currentEndpoints.contains(selectedSide)) {
            selectedSide = currentEndpoints.getFirst();
            sideSwitched = true;
        }
        boolean filterChanged = draft.syncFromMenu(menu, selectedSide);
        if (hasEndpoint && tab == Tab.FILTER && (sideSwitched || filterChanged)) {
            rebuildChoices();
            return;
        }

        PipeSideOverride draftOverride = draftOverride();
        PipeConnectorConfig draftConfig = draftConfig();

        menu.setActiveTab(switch (tab) {
            case CONNECTOR -> PipeConnectorMenu.TAB_CONNECTOR;
            case FILTER -> PipeConnectorMenu.TAB_FILTER;
            case SETTINGS -> PipeConnectorMenu.TAB_SETTINGS;
        });

        int a = accent();
        boolean isConn = tab == Tab.CONNECTOR;
        boolean isFilt = tab == Tab.FILTER;
        boolean isSet = tab == Tab.SETTINGS;

        connectorTab.setAccent(a);
        connectorTab.setSelected(isConn);
        filterTab.setAccent(a);
        filterTab.active = hasEndpoint;
        filterTab.setSelected(isFilt);
        settingsTab.setAccent(a);
        settingsTab.setSelected(isSet);

        boolean multiEndpoint = isConn && currentEndpoints.size() >= 2;
        for (int i = 0; i < endpointButtons.size(); i++) {
            var btn = endpointButtons.get(i);
            if (multiEndpoint && i < currentEndpoints.size()) {
                Direction d = currentEndpoints.get(i);
                EndpointInfo info = inspectEndpoint(d);
                btn.setX(leftPos + 12 + i * 22);
                btn.setY(topPos + 19);
                btn.info = info;
                btn.borderColor = sideAccentColor(d);
                btn.selected = d == selectedSide;
                btn.setMessage(info.hasBlock()
                        ? info.blockName().copy().append(" (").append(info.dirLabel()).append(")")
                        : info.dirLabel());
                btn.visible = btn.active = true;
            } else {
                btn.info = null;
                btn.selected = false;
                btn.visible = btn.active = false;
            }
        }

        modeBtn.visible = isConn;
        modeBtn.active = isConn && hasEndpoint;
        modeBtn.setAccent(!hasEndpoint ? BORDER
                : draftOverride == PipeSideOverride.EXTRACT ? PORT_ENERGY_OUTPUT
                : draftOverride == PipeSideOverride.INSERT ? PORT_ENERGY_INPUT : a);
        modeBtn.setSelected(hasEndpoint && (draftOverride == PipeSideOverride.EXTRACT || draftOverride == PipeSideOverride.INSERT));
        Component modeLabel = Component.translatable("port.rematter.pipe_mode." + draftOverride.getSerializedName());
        modeBtn.setMessage(modeLabel);
        modeBtn.setTooltip(Tooltip.create(modeLabel.copy().append("\n").append(tr("mode_hint"))));
        modeBtn.setIcon(switch (draftOverride) {
            case EXTRACT -> UiIcon.EJECT;
            case INSERT -> UiIcon.PORT_ITEM_IN;
            case DISABLED -> UiIcon.DISABLED;
            case AUTO -> UiIcon.EXCHANGE;
        });

        distBtn.visible = isConn;
        distBtn.active = isConn && hasEndpoint && draftOverride != PipeSideOverride.DISABLED;
        distBtn.setAccent(a);
        Component distLabel = draftConfig.distribution().label();
        distBtn.setMessage(distLabel);
        distBtn.setTooltip(Tooltip.create(distLabel.copy().append("\n").append(tr("dist_hint"))));

        prioDecBtn.visible = isConn;
        prioDecBtn.active = isConn && hasEndpoint && draftConfig.priority() > PipeConnectorConfig.MIN_PRIORITY;
        prioDecBtn.setAccent(a);
        prioIncBtn.visible = isConn;
        prioIncBtn.active = isConn && hasEndpoint && draftConfig.priority() < PipeConnectorConfig.MAX_PRIORITY;
        prioIncBtn.setAccent(a);

        RedstoneMode rs = draftConfig.redstoneMode();
        redstoneBtn.visible = isConn;
        redstoneBtn.active = isConn && hasEndpoint;
        redstoneBtn.setAccent(hasEndpoint && rs != RedstoneMode.IGNORED ? EMBER : a);
        redstoneBtn.setSelected(hasEndpoint && rs != RedstoneMode.IGNORED);
        Component rsLabel = Component.translatable("screen.rematter.redstone." + rs.getSerializedName());
        redstoneBtn.setMessage(rsLabel);
        redstoneBtn.setTooltip(Tooltip.create(rsLabel.copy().append("\n").append(tr("redstone_hint"))));

        openFilterBtn.visible = isConn;
        openFilterBtn.active = isConn && hasEndpoint;
        openFilterBtn.setAccent(a);
        Component editFilterLabel = tr("edit_filter", draftConfig.filterIds().size());
        openFilterBtn.setMessage(editFilterLabel);
        openFilterBtn.setTooltip(Tooltip.create(editFilterLabel.copy().append("\n").append(tr("tab_filter_hint"))));

        // Filter tab widgets
        filterModeBtn.visible = filterModeBtn.active = isFilt;
        filterModeBtn.setAccent(a);
        filterModeBtn.setSelected(draftConfig.filterWhitelist());
        Component filterModeLabel = Component.translatable(draftConfig.filterWhitelist()
                ? "screen.rematter.matter_void.whitelist" : "screen.rematter.matter_void.blacklist");
        filterModeBtn.setMessage(filterModeLabel);
        filterModeBtn.setTooltip(Tooltip.create(filterModeLabel.copy().append("\n").append(tr("filter_mode_hint"))));

        clearFilterBtn.visible = isFilt;
        clearFilterBtn.active = isFilt && !draftConfig.filterIds().isEmpty();
        clearFilterBtn.setAccent(EMBER);

        searchBox.visible = searchBox.active = isFilt;
        if (!isFilt) TextInputFocus.blur(this, searchBox);

        String typed = searchBox.getValue().strip().toLowerCase(Locale.ROOT);
        Identifier typedId = typed.isEmpty() ? null : Identifier.tryParse(typed.contains(":") ? typed : "minecraft:" + typed);
        addIdBtn.visible = isFilt;
        addIdBtn.active = isFilt && typedId != null && !typedId.getPath().isEmpty()
                && typedId.toString().length() <= CellPartitionData.MAX_ID_LENGTH
                && !draftConfig.filterIds().contains(typedId)
                && draftConfig.filterIds().size() < PipeConnectorConfig.MAX_FILTER_ENTRIES;
        addIdBtn.setAccent(a);

        var activeIds = draftConfig.filterIds();
        for (int i = 0; i < filterSlots.size(); i++) {
            var slot = filterSlots.get(i);
            slot.visible = slot.active = isFilt;
            slot.choice = i < activeIds.size() ? describeIdentifier(activeIds.get(i)) : null;
        }
        int base = scroll.offset() * GRID_COLS;
        for (int i = 0; i < pickerTiles.size(); i++) {
            var tile = pickerTiles.get(i);
            int idx = base + i;
            if (isFilt && idx < pickerItems.size()) {
                tile.choice = pickerItems.get(idx);
                tile.selected = activeIds.contains(tile.choice.id());
                tile.visible = tile.active = true;
            } else {
                tile.choice = null;
                tile.selected = false;
                tile.visible = tile.active = false;
            }
        }

        // Settings tab
        var sec = menu.securityMode();
        securityBtn.visible = isSet;
        securityBtn.active = isSet && menu.canManageSecurity();
        securityBtn.setAccent(a);
        Component secLabel = Component.translatable("screen.rematter.security." + sec.getSerializedName());
        securityBtn.setMessage(secLabel);
        securityBtn.setTooltip(Tooltip.create(secLabel.copy().append("\n")
                .append(Component.translatable("screen.rematter.security_hint." + sec.getSerializedName()))));
    }

    @Override protected void containerTick() { super.containerTick(); refresh(); }

    @Override public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (tab == Tab.FILTER && scroll.maxOffset() > 0) {
            scroll.wheel(sy);
            refresh();
            return true;
        }
        return super.mouseScrolled(mx, my, sx, sy);
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (tab == Tab.FILTER && TextInputFocus.clickSearchInset(this, searchBox, event, leftPos + 12, topPos + 38, 188, 16)) return true;
        TextInputFocus.beforeMouseClick(this, event);
        if (tab == Tab.FILTER && bar.mouseClicked(event.x(), event.y(), event.button())) { refresh(); return true; }
        return super.mouseClicked(event, doubleClick);
    }

    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (tab == Tab.FILTER && bar.mouseDragged(event.x(), event.y())) { refresh(); return true; }
        return super.mouseDragged(event, dx, dy);
    }

    @Override public boolean mouseReleased(MouseButtonEvent event) {
        return super.mouseReleased(event) || bar.mouseReleased();
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if (event.isEscape()) { onClose(); return true; }
        if (tab == Tab.FILTER && searchBox != null && searchBox.canConsumeInput()) {
            if (event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER) {
                addTypedFilterId();
                return true;
            }
            if (searchBox.isFocused() && searchBox.keyPressed(event)) return true;
            if (event.key() != GLFW.GLFW_KEY_TAB) return true;
        }
        return super.keyPressed(event);
    }

    @Override public boolean charTyped(CharacterEvent event) {
        if (tab == Tab.FILTER && searchBox != null && searchBox.isFocused()) return searchBox.charTyped(event);
        return super.charTyped(event);
    }

    @Override public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float partial) {
        super.extractBackground(g, mx, my, partial);
        int a = accent();
        ScreenChrome.panel(g, leftPos, topPos, W, H);
        g.fill(leftPos + 8, topPos + 17, leftPos + W - 8, topPos + 18, BORDER);
        g.fill(leftPos + 8, topPos + 17, leftPos + 56, topPos + 18, a);

        if (tab == Tab.SETTINGS) {
            ScreenChrome.inset(g, leftPos + 12, topPos + 62, W - 24, 52);
            return;
        }

        if (tab == Tab.CONNECTOR) {
            if (currentEndpoints.isEmpty()) {
                ScreenChrome.inset(g, leftPos + 12, topPos + 19, W - 24, 18);
                g.fill(leftPos + 12, topPos + 19, leftPos + 14, topPos + 37, BORDER);
                ScreenChrome.icon(g, UiIcon.DISABLED, leftPos + 17, topPos + 20, MUTED);
            } else if (currentEndpoints.size() == 1) {
                int modeCol = sideAccentColor(selectedSide);
                // Single connected device endpoint: clean full-width target context bar (no 6-direction clutter)
                ScreenChrome.inset(g, leftPos + 12, topPos + 19, W - 24, 18);
                g.fill(leftPos + 12, topPos + 19, leftPos + 14, topPos + 37, modeCol);
                EndpointInfo info = inspectEndpoint(selectedSide);
                if (!info.icon().isEmpty()) {
                    g.item(info.icon(), leftPos + 17, topPos + 20);
                } else {
                    ScreenChrome.icon(g, UiIcon.EXCHANGE, leftPos + 17, topPos + 20, modeCol);
                }
            } else {
                int modeCol = sideAccentColor(selectedSide);
                // Multiple connected device endpoints: selected target summary right beside the endpoint chips
                int boxX = leftPos + 12 + currentEndpoints.size() * 22 + 2;
                int boxW = Math.max(40, leftPos + W - 12 - boxX);
                ScreenChrome.inset(g, boxX, topPos + 19, boxW, 18);
                g.fill(boxX, topPos + 19, boxX + 2, topPos + 37, modeCol);
            }
            // Priority value pill between [-] and [+]
            ScreenChrome.inset(g, leftPos + 32, topPos + 62, 64, 18);
            // Filter & Redstone status summary box
            ScreenChrome.inset(g, leftPos + 12, topPos + 84, W - 24, 34);
        } else if (tab == Tab.FILTER) {
            ScreenChrome.inset(g, leftPos + 12, topPos + 38, 188, 16);
            ScreenChrome.icon(g, UiIcon.SEARCH, leftPos + 13, topPos + 38, MUTED);
            ScreenChrome.inset(g, leftPos + 168, topPos + 57, 56, 18);
            bar.extractRenderState(g);
        }

        int invX = leftPos + 37, invY = topPos + 131;
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) ScreenChrome.slot(g, invX + col * 18, invY + row * 18);
        }
        for (int col = 0; col < 9; col++) ScreenChrome.slot(g, invX + col * 18, invY + 58);
    }

    @Override protected void extractLabels(GuiGraphicsExtractor g, int mx, int my) {
        if (tab == Tab.FILTER) {
            DeviceGeneralPanel.drawTitle(g, font, "", title, 106);
            EndpointInfo info = inspectEndpoint(selectedSide);
            String badge = info.hasBlock()
                    ? info.blockName().getString() + " · " + info.dirLabel().getString()
                    : info.dirLabel().getString();
            int bw = Math.min(104, font.width(badge));
            ScreenChrome.text(g, font, badge, W - 10 - bw, 6, 104, sideAccentColor(selectedSide));
        } else {
            DeviceGeneralPanel.drawTitle(g, font, "", title, W - 16);
        }
        if (tab == Tab.SETTINGS) {
            ScreenChrome.text(g, font, Component.translatable("screen.rematter.settings.section.general").getString(),
                    12, 24, W - 24, TEXT);
            ScreenChrome.twoLines(g, font, Component.translatable("screen.rematter.security_hint."
                    + menu.securityMode().getSerializedName()).getString(), 18, 70, W - 36, MUTED);
            return;
        }

        ScreenChrome.text(g, font, Component.translatable("screen.rematter.inventory").getString(), 37, 123, 180, MUTED);

        PipeConnectorConfig draftConfig = draftConfig();
        if (tab == Tab.CONNECTOR) {
            if (currentEndpoints.isEmpty()) {
                ScreenChrome.text(g, font, tr("no_endpoints").getString(), 37, 24, W - 53, MUTED);
                return;
            }
            if (currentEndpoints.size() == 1) {
                EndpointInfo info = inspectEndpoint(selectedSide);
                String label = info.hasBlock()
                        ? tr("target_single", info.blockName(), info.dirLabel()).getString()
                        : tr("target_dir_only", info.dirLabel()).getString();
                ScreenChrome.text(g, font, label, 37, 24, W - 53, TEXT);
            } else {
                EndpointInfo info = inspectEndpoint(selectedSide);
                int boxX = 12 + currentEndpoints.size() * 22 + 2;
                int boxW = Math.max(40, W - 12 - boxX);
                String label = info.hasBlock()
                        ? info.blockName().getString() + " · " + info.dirLabel().getString()
                        : info.dirLabel().getString();
                ScreenChrome.text(g, font, label, boxX + 5, 24, boxW - 8, TEXT);
            }
            String prioTxt = tr("priority_val", (draftConfig.priority() > 0 ? "+" : "") + draftConfig.priority()).getString();
            ScreenChrome.text(g, font, prioTxt, 36, 67, 56, draftConfig.priority() == 0 ? MUTED : accent());

            RedstoneMode rsMode = draftConfig.redstoneMode();
            boolean rsOk = rsMode == RedstoneMode.IGNORED
                    || (menu.redstoneRegionLoaded() && rsMode.permits(menu.redstoneActive(), false));
            String filterSummary = draftConfig.filterIds().isEmpty()
                    ? tr(draftConfig.filterWhitelist() ? "filter_empty_wl" : "filter_empty_bl").getString()
                    : tr(draftConfig.filterWhitelist() ? "filter_wl" : "filter_bl", draftConfig.filterIds().size()).getString();
            ScreenChrome.text(g, font, filterSummary, 16, 89, 130, draftConfig.filterWhitelist() && draftConfig.filterIds().isEmpty() ? WARNING : TEXT);

            String rsSummary = tr(rsOk ? "rs_active" : "rs_blocked").getString();
            ScreenChrome.text(g, font, rsSummary, 16, 102, 130, rsOk ? PORT_ENERGY_INPUT : WARNING);
        } else if (tab == Tab.FILTER) {
            String badge = draftConfig.filterIds().size() + " / " + PipeConnectorConfig.MAX_FILTER_ENTRIES
                    + " · " + Component.translatable(draftConfig.filterWhitelist()
                    ? "screen.rematter.matter_void.short_wl" : "screen.rematter.matter_void.short_bl").getString();
            ScreenChrome.text(g, font, badge, 172, 62, 48, draftConfig.filterWhitelist() ? accent() : MUTED);
        }
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
        super.extractRenderState(g, mx, my, partial);
        if (tab == Tab.CONNECTOR) {
            if (currentEndpoints.size() >= 2) {
                for (var btn : endpointButtons) {
                    if (btn.visible && btn.info != null && btn.isHoveredOrFocused()) {
                        PipeSideOverride ov = btn.info.side() == selectedSide ? draftOverride() : menu.sideOverride(btn.info.side());
                        Component modeLbl = Component.translatable("port.rematter.pipe_mode." + ov.getSerializedName());
                        g.setComponentTooltipForNextFrame(font, List.of(
                                btn.info.blockName(),
                                btn.info.dirLabel().copy().append(" · ").append(modeLbl),
                                tr("side_hint", btn.info.dirLabel())), mx, my);
                        return;
                    }
                }
                int boxX = leftPos + 12 + currentEndpoints.size() * 22 + 2;
                if (mx >= boxX && mx < leftPos + W - 12 && my >= topPos + 19 && my < topPos + 37) {
                    EndpointInfo info = inspectEndpoint(selectedSide);
                    Component modeLbl = Component.translatable("port.rematter.pipe_mode." + draftOverride().getSerializedName());
                    g.setComponentTooltipForNextFrame(font, List.of(
                            info.blockName(),
                            info.dirLabel().copy().append(" · ").append(modeLbl)), mx, my);
                    return;
                }
            } else if (currentEndpoints.size() == 1
                    && mx >= leftPos + 12 && mx < leftPos + W - 12 && my >= topPos + 19 && my < topPos + 37) {
                EndpointInfo info = inspectEndpoint(selectedSide);
                Component modeLbl = Component.translatable("port.rematter.pipe_mode." + draftOverride().getSerializedName());
                g.setComponentTooltipForNextFrame(font, List.of(
                        info.blockName(),
                        info.dirLabel().copy().append(" · ").append(modeLbl)), mx, my);
                return;
            }
            return;
        }
        if (tab != Tab.FILTER) return;
        for (var slot : filterSlots) {
            if (slot.visible && slot.isHoveredOrFocused()) {
                if (slot.choice != null) {
                    g.setComponentTooltipForNextFrame(font, List.of(
                            Component.literal(slot.choice.displayLabel()),
                            Component.literal(slot.choice.id().toString()),
                            Component.translatable("screen.rematter.matter_void.click_remove")), mx, my);
                } else {
                    g.setComponentTooltipForNextFrame(font, List.of(
                            Component.translatable("screen.rematter.matter_void.ghost_slot_hint")), mx, my);
                }
                return;
            }
        }
        for (var tile : pickerTiles) {
            if (tile.visible && tile.choice != null && tile.isHoveredOrFocused()) {
                g.setComponentTooltipForNextFrame(font, List.of(
                        Component.literal(tile.choice.displayLabel()),
                        Component.literal(tile.choice.id().toString()),
                        Component.translatable(tile.selected
                                ? "screen.rematter.matter_void.click_remove"
                                : "screen.rematter.matter_void.click_add")), mx, my);
                return;
            }
        }
    }

    private void drawChoiceIcon(GuiGraphicsExtractor g, ResourceChoice choice, int x, int y) {
        if (!choice.itemIcon().isEmpty()) {
            g.item(choice.itemIcon(), x, y);
        } else if (!choice.fluidRes().isEmpty()) {
            ChemicalTankRenderer.drawFluidSprite(g, x + 1, y + 1, 14, choice.fluidRes());
        } else {
            int color = PressurizedCanisterVisuals.fluidColor(choice.id());
            g.fill(x + 2, y + 2, x + 14, y + 14, color);
            g.fill(x + 2, y + 2, x + 14, y + 4, tint(color, 0.30F));
        }
    }

    private final class EndpointChipButton extends Button {
        private @Nullable EndpointInfo info;
        private int borderColor = BORDER;
        private boolean selected;
        private EndpointChipButton(Builder builder) { super(builder); }
        @Override protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float partial) {
            int x = getX(), y = getY(), w = getWidth(), h = getHeight();
            ScreenChrome.inset(g, x, y, w, h);
            if (selected) {
                g.fill(x, y, x + w, y + 1, borderColor);
                g.fill(x, y + h - 1, x + w, y + h, borderColor);
                g.fill(x, y, x + 1, y + h, borderColor);
                g.fill(x + w - 1, y, x + w, y + h, borderColor);
            } else {
                g.fill(x, y + h - 2, x + w, y + h, borderColor);
                if (isHoveredOrFocused()) {
                    g.fill(x + 1, y + 1, x + w - 1, y + h - 2, HIGHLIGHT);
                }
            }
            if (info != null && !info.icon().isEmpty()) {
                g.item(info.icon(), x + 2, y + 1);
            } else {
                ScreenChrome.icon(g, UiIcon.EXCHANGE, x + 2, y + 1, borderColor);
            }
        }
    }

    private final class FilterSlotButton extends Button {
        private @Nullable ResourceChoice choice;
        private FilterSlotButton(Builder builder) { super(builder); }
        @Override protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float partial) {
            ScreenChrome.slot(g, getX(), getY());
            if (choice != null) {
                g.fill(getX(), getY(), getX() + getWidth(), getY() + 1, isHoveredOrFocused() ? WARNING : accent());
                drawChoiceIcon(g, choice, getX() + 1, getY() + 1);
            } else if (isHoveredOrFocused()) {
                g.fill(getX() + 1, getY() + 1, getX() + getWidth() - 1, getY() + getHeight() - 1, HIGHLIGHT);
            }
        }
    }

    private final class PickerTileButton extends Button {
        private @Nullable ResourceChoice choice;
        private boolean selected;
        private PickerTileButton(Builder builder) { super(builder); }
        @Override protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float partial) {
            ScreenChrome.inset(g, getX(), getY(), getWidth(), getHeight());
            if (selected) {
                g.fill(getX(), getY(), getX() + getWidth(), getY() + 1, accent());
                g.fill(getX(), getY() + getHeight() - 1, getX() + getWidth(), getY() + getHeight(), accent());
            } else if (isHoveredOrFocused()) {
                g.fill(getX() + 1, getY() + 1, getX() + getWidth() - 1, getY() + getHeight() - 1, HIGHLIGHT);
            }
            if (choice != null) drawChoiceIcon(g, choice, getX() + 1, getY() + 1);
        }
    }
}
