package dev.latrox.rematter.client;

import static dev.latrox.rematter.client.UiPalette.*;

import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ReservedSubstances;
import dev.latrox.rematter.client.ui.DarkButton;
import dev.latrox.rematter.client.ui.ScrollBar;
import dev.latrox.rematter.client.ui.ScrollModel;
import dev.latrox.rematter.content.CellPartitionData;
import dev.latrox.rematter.content.LoadedChunks;
import dev.latrox.rematter.content.MachinePortMode;
import dev.latrox.rematter.content.MatterVoidBlock;
import dev.latrox.rematter.content.MatterVoidBlockEntity;
import dev.latrox.rematter.content.MatterVoidMenu;
import dev.latrox.rematter.network.ClientChemistry;
import dev.latrox.rematter.network.MatterVoidPayload;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import org.anti_ad.mc.ipn.api.IPNIgnore;
import org.anti_ad.mc.ipn.api.IPNPlayerSideOnly;
import org.jspecify.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * Clean 3-tab Matter Void GUI matching ReMatter's classic Pressurized Tank layout:
 * Tab 0 (Void): clear Whitelist/Blacklist summary, manual trash slot, and voided total.
 * Tab 1 (Filter): categorized icon picker (All / Items / Fluids / Gases), search, and 8 ghost-clickable filter slots.
 * Tab 2 (Settings): General / Sides / Access.
 */
@IPNIgnore
@IPNPlayerSideOnly
public final class MatterVoidScreen extends AbstractContainerScreen<MatterVoidMenu> {
    private enum Tab { VOID, FILTER, SETTINGS }
    private enum SettingsSection { GENERAL, SIDES, ACCESS }
    private enum Category { ALL, ITEMS, FLUIDS, GASES }
    private enum Kind { ITEM, FLUID, GAS }

    private static final int W = 236, H = 216;
    private static final int ACCENT_COLOR = UiPalette.EMBER;
    private static final int GRID_COLS = 11, GRID_ROWS = 2, GRID_X = 12, GRID_Y = 78, TILE = 18;

    private record ResourceChoice(Identifier id, Kind kind, String displayLabel, ItemStack itemIcon, FluidResource fluidRes) {}

    private final ScrollModel scroll = new ScrollModel(GRID_ROWS);
    private final ScrollBar bar = new ScrollBar(scroll);
    private final List<FilterSlotButton> filterSlots = new ArrayList<>();
    private final List<PickerTileButton> pickerTiles = new ArrayList<>();

    private SideDiagram diagram;
    private DarkButton voidTab, filterTab, settingsTab, generalSubTab, sidesSubTab, accessSubTab;
    private DarkButton pauseBtn, modeBtn, openFilterBtn;
    private DarkButton catAllBtn, catItemsBtn, catFluidsBtn, catGasesBtn;
    private DarkButton clearFilterBtn, addIdBtn;
    private DeviceGeneralPanel generalPanel;
    private DeviceAccessPanel accessPanel;
    private EditBox resourceBox;

    private Tab tab = Tab.VOID;
    private SettingsSection settingsSection = SettingsSection.GENERAL;
    private Category category = Category.ALL;
    private final MatterVoidMenu.DraftState draft = new MatterVoidMenu.DraftState();
    private List<ResourceChoice> pickerItems = List.of();

    public MatterVoidScreen(MatterVoidMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, W, H);
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("screen.rematter.matter_void." + key, args);
    }

    @Override protected void init() {
        super.init();
        leftPos = Math.max(23, leftPos);
        draft.onInit(menu);

        // Classic left tab rail (Void / Filter / Settings)
        voidTab = addRenderableWidget(DarkButton.icon(UiIcon.VOID, tr("void_tab"), tr("void_tab_hint"),
                leftPos - 22, topPos + 18, 24, 22, b -> switchTab(Tab.VOID)));
        filterTab = addRenderableWidget(DarkButton.icon(UiIcon.SEARCH, tr("filter_tab"), tr("filter_tab_hint"),
                leftPos - 22, topPos + 42, 24, 22, b -> switchTab(Tab.FILTER)));
        settingsTab = DeviceGeneralPanel.createSettingsTab(this::addRenderableWidget, leftPos, topPos, 2, ACCENT_COLOR,
                () -> switchTab(Tab.SETTINGS));

        // --- Tab 0: Void / Disposal ---
        boolean initPaused = menu.paused();
        pauseBtn = addRenderableWidget(DarkButton.labelIcon(initPaused ? UiIcon.START : UiIcon.PAUSE,
                tr(initPaused ? "start" : "pause"), tr(initPaused ? "start_hint" : "pause_hint"),
                leftPos + 16, topPos + 26, 58, 18, b -> clickBtn(MatterVoidMenu.TOGGLE_PAUSED)));
        modeBtn = addRenderableWidget(DarkButton.labelIcon(UiIcon.EXCHANGE,
                Component.translatable(draft.whitelist()
                        ? "screen.rematter.config_card.val.whitelist"
                        : "screen.rematter.config_card.val.blacklist"),
                tr("mode_hint"),
                leftPos + 77, topPos + 26, 78, 18, b -> sendFilterConfig(!draft.whitelist(), draft.filterIds())));
        openFilterBtn = addRenderableWidget(DarkButton.labelIcon(UiIcon.SEARCH,
                tr("edit_filter", draft.filterIds().size()), tr("filter_tab_hint"),
                leftPos + 158, topPos + 26, 62, 18, b -> switchTab(Tab.FILTER)));

        // --- Tab 1: Filter ---
        catAllBtn = addRenderableWidget(DarkButton.create(tr("cat.all"), tr("cat_hint.all"),
                leftPos + 12, topPos + 20, 44, 16, b -> setCategory(Category.ALL)));
        catItemsBtn = addRenderableWidget(DarkButton.create(tr("cat.items"), tr("cat_hint.items"),
                leftPos + 58, topPos + 20, 52, 16, b -> setCategory(Category.ITEMS)));
        catFluidsBtn = addRenderableWidget(DarkButton.create(tr("cat.fluids"), tr("cat_hint.fluids"),
                leftPos + 112, topPos + 20, 54, 16, b -> setCategory(Category.FLUIDS)));
        catGasesBtn = addRenderableWidget(DarkButton.create(tr("cat.gases"), tr("cat_hint.gases"),
                leftPos + 168, topPos + 20, 56, 16, b -> setCategory(Category.GASES)));

        String query = resourceBox == null ? "" : resourceBox.getValue();
        resourceBox = addRenderableWidget(new EditBox(font, leftPos + 30, topPos + 41, 146, 12, tr("search")));
        resourceBox.setMaxLength(CellPartitionData.MAX_ID_LENGTH);
        resourceBox.setBordered(false);
        resourceBox.setTextColor(TEXT);
        resourceBox.setHint(tr("search").copy().withStyle(s -> s.withColor(MUTED & (WHITE >>> 8))));
        resourceBox.setValue(query);
        resourceBox.setResponder(v -> { scroll.reset(); rebuildChoices(); });

        addIdBtn = addRenderableWidget(DarkButton.icon(UiIcon.CONFIRM, tr("add_id"), tr("add_id_hint"),
                leftPos + 182, topPos + 38, 20, 16, b -> addTypedFilterId()));
        clearFilterBtn = addRenderableWidget(DarkButton.icon(UiIcon.CLEAR, tr("clear"), tr("clear_hint"),
                leftPos + 204, topPos + 38, 20, 16, b -> {
                    if (draft.filterIds().isEmpty()) return;
                    sendFilterConfig(draft.whitelist(), List.of());
                }));

        // 8 ghost-clickable active filter slots (18x18 each)
        filterSlots.clear();
        for (int i = 0; i < MatterVoidBlockEntity.MAX_FILTER_ENTRIES; i++) {
            int idx = i;
            filterSlots.add(addRenderableWidget(new FilterSlotButton(
                    Button.builder(Component.empty(), b -> onFilterSlotClick(idx))
                            .bounds(leftPos + 12 + i * 19, topPos + 57, 18, 18))));
        }

        // Categorized icon picker grid (2 rows x 11 tiles = 22 icons + scrollbar)
        pickerTiles.clear();
        for (int i = 0; i < GRID_COLS * GRID_ROWS; i++) {
            int idx = i;
            pickerTiles.add(addRenderableWidget(new PickerTileButton(
                    Button.builder(Component.empty(), b -> toggleGridTile(idx))
                            .bounds(leftPos + GRID_X + (i % GRID_COLS) * TILE,
                                    topPos + GRID_Y + (i / GRID_COLS) * TILE, TILE, TILE))));
        }
        bar.setBounds(leftPos + GRID_X + GRID_COLS * TILE + 5, topPos + GRID_Y, 5, GRID_ROWS * TILE);

        // --- Tab 2: Settings ---
        generalSubTab = DeviceGeneralPanel.createSubTab(this::addRenderableWidget, UiIcon.GENERAL,
                Component.translatable("screen.rematter.settings.section.general"),
                Component.translatable("screen.rematter.settings.section_hint.general"),
                leftPos + 8, topPos + 20, ACCENT_COLOR, () -> { settingsSection = SettingsSection.GENERAL; refresh(); });
        sidesSubTab = DeviceGeneralPanel.createSubTab(this::addRenderableWidget, UiIcon.SIDES,
                Component.translatable("screen.rematter.settings.section.sides"),
                tr("sides_hint"), leftPos + 32, topPos + 20, ACCENT_COLOR, () -> { settingsSection = SettingsSection.SIDES; refresh(); });
        accessSubTab = DeviceGeneralPanel.createSubTab(this::addRenderableWidget, UiIcon.ACCESS,
                Component.translatable("screen.rematter.settings.section.access"),
                Component.translatable("screen.rematter.settings.section_hint.access"),
                leftPos + 56, topPos + 20, ACCENT_COLOR, () -> { settingsSection = SettingsSection.ACCESS; refresh(); });

        generalPanel = new DeviceGeneralPanel(font, this::addRenderableWidget, leftPos + 8, topPos + 38, W - 16, ACCENT_COLOR, title,
                menu::securityMode, menu::canManageSecurity, () -> true,
                forward -> clickBtn(forward ? MatterVoidMenu.CYCLE_SECURITY : MatterVoidMenu.CYCLE_SECURITY_BACK),
                menu::customName,
                clean -> ClientPacketDistributor.sendToServer(new MatterVoidPayload.Rename(menu.containerId, clean)),
                null, null)
                .restrictRenameToManager()
                .withServerSyncVersion(menu::clientSyncVersion);

        accessPanel = new DeviceAccessPanel(font, this::addRenderableWidget, leftPos + 8, topPos + 40, W - 16, ACCENT_COLOR,
                () -> true, menu::redstoneMode,
                forward -> clickBtn(forward ? MatterVoidMenu.CYCLE_REDSTONE : MatterVoidMenu.CYCLE_REDSTONE_BACK),
                null, menu::automationAllowed, () -> clickBtn(MatterVoidMenu.TOGGLE_AUTOMATION));

        diagram = new SideDiagram(new SideDiagram.Host() {
            @Override public SideDiagram.Look look(MachinePortMode.Side side) {
                if (side == MachinePortMode.Side.FRONT) {
                    return new SideDiagram.Look(SideDiagram.Face.PLAIN, 0, null, true,
                            side.label().copy().append("\n")
                                    .append(Component.translatable("port.rematter.closed.front")).append("\n")
                                    .append(Component.translatable("port.rematter.closed_hint.front")), inspectNeighbor(side));
                }
                var mode = menu.portMode(side);
                return new SideDiagram.Look(mode == MachinePortMode.DISABLED ? SideDiagram.Face.PLAIN : SideDiagram.Face.PLATE,
                        mode.color(), UiIcon.port(mode), false,
                        Component.translatable("screen.rematter.settings.side_hint", side.label(), mode.label(), mode.meaning()), inspectNeighbor(side));
            }
            @Override public void step(MachinePortMode.Side side, boolean forward) {
                if (side != MachinePortMode.Side.FRONT) clickBtn(side.ordinal() + (forward ? 0 : 6));
            }
            @Override public boolean editable() { return true; }
        }, font, leftPos + 28, topPos + 38, this::addRenderableWidget);
        diagram.show(MachinePortMode.Side.BACK);

        rebuildChoices();
    }

    @Override protected void setInitialFocus() {}

    private void switchTab(Tab next) {
        tab = next;
        TextInputFocus.blurAny(this);
        clickBtn(switch (next) {
            case VOID -> MatterVoidMenu.SELECT_TAB_VOID;
            case FILTER -> MatterVoidMenu.SELECT_TAB_FILTER;
            case SETTINGS -> MatterVoidMenu.SELECT_TAB_SETTINGS;
        });
        if (next == Tab.FILTER) rebuildChoices();
        else refresh();
    }

    private void setCategory(Category next) {
        if (category == next) return;
        category = next;
        scroll.reset();
        rebuildChoices();
    }

    private void clickBtn(int id) {
        if (minecraft != null && minecraft.gameMode != null) {
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, id);
        }
    }

    private void sendFilterConfig(boolean nextWhitelist, List<Identifier> nextFilter) {
        ClientPacketDistributor.sendToServer(draft.recordLocalEdit(menu.containerId, nextWhitelist, nextFilter));
        refresh();
    }

    private void onFilterSlotClick(int idx) {
        // Clicking any filter slot while holding an item on cursor ghost-adds that item ID without consuming it!
        ItemStack carried = menu.getCarried();
        if (!carried.isEmpty()) {
            addIdentifier(BuiltInRegistries.ITEM.getKey(carried.getItem()));
            return;
        }
        var cur = draft.filterIds();
        if (idx >= 0 && idx < cur.size()) {
            var next = new ArrayList<>(cur);
            next.remove(idx);
            sendFilterConfig(draft.whitelist(), next);
        }
    }

    /** Idempotent add for typed IDs and ghost-dropped items — never removes an existing protected Blacklist entry. */
    private void addIdentifier(@Nullable Identifier id) {
        if (id == null || id.getPath().isEmpty() || id.toString().length() > CellPartitionData.MAX_ID_LENGTH) return;
        var cur = draft.filterIds();
        if (cur.contains(id) || cur.size() >= MatterVoidBlockEntity.MAX_FILTER_ENTRIES) return;
        var next = new ArrayList<>(cur);
        next.add(id);
        sendFilterConfig(draft.whitelist(), next);
    }

    private void toggleIdentifier(Identifier id) {
        if (id == null || id.getPath().isEmpty() || id.toString().length() > CellPartitionData.MAX_ID_LENGTH) return;
        var next = new ArrayList<>(draft.filterIds());
        if (next.contains(id)) {
            next.remove(id);
        } else {
            if (next.size() >= MatterVoidBlockEntity.MAX_FILTER_ENTRIES) return;
            next.add(id);
        }
        sendFilterConfig(draft.whitelist(), next);
    }

    private void toggleGridTile(int tileIdx) {
        ItemStack carried = menu.getCarried();
        if (!carried.isEmpty()) {
            addIdentifier(BuiltInRegistries.ITEM.getKey(carried.getItem()));
            return;
        }
        int index = scroll.offset() * GRID_COLS + tileIdx;
        if (index >= 0 && index < pickerItems.size()) {
            toggleIdentifier(pickerItems.get(index).id());
        }
    }

    private void addTypedFilterId() {
        if (resourceBox == null) return;
        String raw = resourceBox.getValue().strip().toLowerCase(Locale.ROOT);
        if (raw.isEmpty()) return;
        Identifier parsed = Identifier.tryParse(raw.contains(":") ? raw : "minecraft:" + raw);
        if (parsed != null && !parsed.getPath().isEmpty() && parsed.toString().length() <= CellPartitionData.MAX_ID_LENGTH) {
            if (!draft.filterIds().contains(parsed) && draft.filterIds().size() < MatterVoidBlockEntity.MAX_FILTER_ENTRIES) {
                addIdentifier(parsed);
            }
            resourceBox.setValue("");
        }
    }

    private static ResourceChoice describeIdentifier(Identifier id) {
        if (BuiltInRegistries.ITEM.containsKey(id)) {
            Item item = BuiltInRegistries.ITEM.getValue(id);
            if (item != Items.AIR) {
                ItemStack st = new ItemStack(item);
                return new ResourceChoice(id, Kind.ITEM, st.getHoverName().getString(), st, FluidResource.EMPTY);
            }
        }
        if (BuiltInRegistries.FLUID.containsKey(id)) {
            Fluid fluid = BuiltInRegistries.FLUID.getValue(id);
            if (fluid != Fluids.EMPTY) {
                FluidResource fr = FluidResource.of(fluid);
                return new ResourceChoice(id, Kind.FLUID, fr.getHoverName().getString(), ItemStack.EMPTY, fr);
            }
        }
        return new ResourceChoice(id, Kind.GAS,
                SubstanceNames.substance(id.toString(), "gas", true).getString(),
                ItemStack.EMPTY, FluidResource.EMPTY);
    }

    private void rebuildChoices() {
        var all = new LinkedHashMap<Identifier, ResourceChoice>();
        String query = resourceBox == null ? "" : resourceBox.getValue().strip().toLowerCase(Locale.ROOT);

        if (category == Category.ALL || category == Category.ITEMS) {
            if (minecraft != null && minecraft.player != null) {
                var inv = minecraft.player.getInventory();
                for (int i = 0; i < inv.getContainerSize(); i++) {
                    ItemStack st = inv.getItem(i);
                    if (st.isEmpty()) continue;
                    Identifier id = BuiltInRegistries.ITEM.getKey(st.getItem());
                    if (id != null && id.toString().length() <= CellPartitionData.MAX_ID_LENGTH) {
                        all.putIfAbsent(id, new ResourceChoice(id, Kind.ITEM, st.getHoverName().getString(),
                                st.copyWithCount(1), FluidResource.EMPTY));
                    }
                }
            }
            if (query.length() >= 2 || category == Category.ITEMS) {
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
                        all.put(id, new ResourceChoice(id, Kind.ITEM, name, st, FluidResource.EMPTY));
                        if (++added >= limit) break;
                    }
                }
            }
        }

        if (category == Category.ALL || category == Category.FLUIDS) {
            for (Fluid fluid : BuiltInRegistries.FLUID) {
                if (fluid == Fluids.EMPTY || !fluid.isSource(fluid.defaultFluidState())) continue;
                Identifier id = BuiltInRegistries.FLUID.getKey(fluid);
                if (id != null && id.toString().length() <= CellPartitionData.MAX_ID_LENGTH) {
                    FluidResource fr = FluidResource.of(fluid);
                    all.putIfAbsent(id, new ResourceChoice(id, Kind.FLUID, fr.getHoverName().getString(),
                            ItemStack.EMPTY, fr));
                }
            }
        }

        if (category == Category.ALL || category == Category.GASES) {
            var catalogue = ClientChemistry.current();
            if (catalogue != null) {
                for (var def : catalogue.substances()) {
                    if (ReservedSubstances.reserved(def.id())) continue;
                    if (def.phases().contains(Phase.GAS) || def.phases().contains(Phase.LIQUID)) {
                        Identifier id = Identifier.tryParse(def.id().toString());
                        if (id != null && id.toString().length() <= CellPartitionData.MAX_ID_LENGTH) {
                            all.putIfAbsent(id, new ResourceChoice(id, Kind.GAS,
                                    SubstanceNames.substance(def.id().toString(),
                                            def.phases().contains(Phase.GAS) ? "gas" : "liquid", true).getString(),
                                    ItemStack.EMPTY, FluidResource.EMPTY));
                        }
                    }
                }
            }
        }

        var curFilter = draft.filterIds();
        for (Identifier id : curFilter) {
            var described = describeIdentifier(id);
            if (category == Category.ALL
                    || (category == Category.ITEMS && described.kind() == Kind.ITEM)
                    || (category == Category.FLUIDS && described.kind() == Kind.FLUID)
                    || (category == Category.GASES && described.kind() == Kind.GAS)) {
                all.putIfAbsent(id, described);
            }
        }

        pickerItems = all.values().stream()
                .filter(c -> query.isEmpty()
                        || c.id().toString().toLowerCase(Locale.ROOT).contains(query)
                        || c.displayLabel().toLowerCase(Locale.ROOT).contains(query))
                .sorted((a, b) -> {
                    boolean aSel = curFilter.contains(a.id()), bSel = curFilter.contains(b.id());
                    if (aSel != bSel) return aSel ? -1 : 1;
                    return a.displayLabel().compareToIgnoreCase(b.displayLabel());
                })
                .toList();
        scroll.setSize((pickerItems.size() + GRID_COLS - 1) / GRID_COLS);
        refresh();
    }

    private SideDiagram.@Nullable Neighbor inspectNeighbor(MachinePortMode.Side side) {
        if (minecraft == null || minecraft.level == null || !LoadedChunks.contains(minecraft.level, menu.position())) return null;
        var state = minecraft.level.getBlockState(menu.position());
        if (!state.hasProperty(MatterVoidBlock.FACING)) return null;
        return SideDiagram.inspectNeighbor(minecraft.level, menu.position(), state.getValue(MatterVoidBlock.FACING), side);
    }

    public List<Rect2i> viewerExclusionAreas() {
        var areas = new ArrayList<Rect2i>(3);
        for (var b : new DarkButton[]{voidTab, filterTab, settingsTab}) {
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

    private boolean showingVoid() { return tab == Tab.VOID; }
    private boolean showingFilter() { return tab == Tab.FILTER; }
    private boolean showingGeneral() { return tab == Tab.SETTINGS && settingsSection == SettingsSection.GENERAL; }
    private boolean showingSides() { return tab == Tab.SETTINGS && settingsSection == SettingsSection.SIDES; }
    private boolean showingAccess() { return tab == Tab.SETTINGS && settingsSection == SettingsSection.ACCESS; }

    private void refresh() {
        if (modeBtn == null) return;
        if (draft.syncFromMenu(menu) && showingFilter()) {
            rebuildChoices();
            return;
        }

        boolean draftWhitelist = draft.whitelist();
        List<Identifier> draftFilter = draft.filterIds();

        menu.setActiveTab(switch (tab) {
            case VOID -> MatterVoidMenu.TAB_VOID;
            case FILTER -> MatterVoidMenu.TAB_FILTER;
            case SETTINGS -> MatterVoidMenu.TAB_SETTINGS;
        });

        boolean isVoid = showingVoid();
        boolean isFilter = showingFilter();
        boolean inSettings = tab == Tab.SETTINGS;

        voidTab.setAccent(ACCENT_COLOR);
        voidTab.setSelected(isVoid);
        filterTab.setAccent(ACCENT_COLOR);
        filterTab.setSelected(isFilter);
        settingsTab.setAccent(ACCENT_COLOR);
        settingsTab.setSelected(inSettings);

        // Tab 0 widgets
        boolean paused = menu.paused();
        pauseBtn.visible = pauseBtn.active = isVoid;
        pauseBtn.setIcon(paused ? UiIcon.START : UiIcon.PAUSE);
        pauseBtn.setAccent(paused ? PORT_ENERGY_INPUT : WARNING);
        pauseBtn.setSelected(!paused);
        Component pauseLbl = tr(paused ? "start" : "pause");
        pauseBtn.setMessage(pauseLbl);
        pauseBtn.setTooltip(net.minecraft.client.gui.components.Tooltip.create(
                pauseLbl.copy().append("\n").append(tr(paused ? "start_hint" : "pause_hint"))));

        modeBtn.visible = modeBtn.active = isVoid;
        modeBtn.setAccent(ACCENT_COLOR);
        modeBtn.setSelected(draftWhitelist);
        modeBtn.setMessage(Component.translatable(draftWhitelist
                ? "screen.rematter.config_card.val.whitelist"
                : "screen.rematter.config_card.val.blacklist"));

        openFilterBtn.visible = openFilterBtn.active = isVoid;
        openFilterBtn.setAccent(ACCENT_COLOR);
        openFilterBtn.setMessage(tr("edit_filter", draftFilter.size()));

        // Tab 1 widgets
        catAllBtn.visible = catAllBtn.active = isFilter;
        catAllBtn.setAccent(ACCENT_COLOR);
        catAllBtn.setSelected(category == Category.ALL);
        catItemsBtn.visible = catItemsBtn.active = isFilter;
        catItemsBtn.setAccent(ACCENT_COLOR);
        catItemsBtn.setSelected(category == Category.ITEMS);
        catFluidsBtn.visible = catFluidsBtn.active = isFilter;
        catFluidsBtn.setAccent(ACCENT_COLOR);
        catFluidsBtn.setSelected(category == Category.FLUIDS);
        catGasesBtn.visible = catGasesBtn.active = isFilter;
        catGasesBtn.setAccent(ACCENT_COLOR);
        catGasesBtn.setSelected(category == Category.GASES);

        resourceBox.visible = resourceBox.active = isFilter;
        if (!isFilter) TextInputFocus.blur(this, resourceBox);

        String typed = resourceBox.getValue().strip().toLowerCase(Locale.ROOT);
        Identifier typedId = typed.isEmpty() ? null : Identifier.tryParse(typed.contains(":") ? typed : "minecraft:" + typed);
        addIdBtn.visible = isFilter;
        addIdBtn.active = isFilter && typedId != null && !typedId.getPath().isEmpty()
                && typedId.toString().length() <= CellPartitionData.MAX_ID_LENGTH
                && !draftFilter.contains(typedId)
                && draftFilter.size() < MatterVoidBlockEntity.MAX_FILTER_ENTRIES;
        addIdBtn.setAccent(ACCENT_COLOR);

        clearFilterBtn.visible = isFilter;
        clearFilterBtn.active = isFilter && !draftFilter.isEmpty();
        clearFilterBtn.setAccent(ACCENT_COLOR);

        for (int i = 0; i < filterSlots.size(); i++) {
            var slot = filterSlots.get(i);
            slot.visible = isFilter;
            slot.active = isFilter;
            slot.choice = i < draftFilter.size() ? describeIdentifier(draftFilter.get(i)) : null;
        }
        int base = scroll.offset() * GRID_COLS;
        for (int i = 0; i < pickerTiles.size(); i++) {
            var tile = pickerTiles.get(i);
            int idx = base + i;
            if (isFilter && idx < pickerItems.size()) {
                tile.choice = pickerItems.get(idx);
                tile.selected = draftFilter.contains(tile.choice.id());
                tile.visible = tile.active = true;
            } else {
                tile.choice = null;
                tile.selected = false;
                tile.visible = tile.active = false;
            }
        }

        // Tab 2 widgets
        generalSubTab.visible = generalSubTab.active = inSettings;
        generalSubTab.setAccent(ACCENT_COLOR);
        generalSubTab.setSelected(showingGeneral());
        sidesSubTab.visible = sidesSubTab.active = inSettings;
        sidesSubTab.setAccent(ACCENT_COLOR);
        sidesSubTab.setSelected(showingSides());
        accessSubTab.visible = accessSubTab.active = inSettings;
        accessSubTab.setAccent(ACCENT_COLOR);
        accessSubTab.setSelected(showingAccess());

        if (generalPanel != null) generalPanel.refresh(showingGeneral(), ACCENT_COLOR);
        if (accessPanel != null) accessPanel.refresh(showingAccess(), ACCENT_COLOR);
        diagram.update(showingSides());
    }

    @Override protected void containerTick() { super.containerTick(); refresh(); }

    @Override public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (showingFilter() && scroll.maxOffset() > 0) {
            scroll.wheel(sy);
            refresh();
            return true;
        }
        return super.mouseScrolled(mx, my, sx, sy);
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (showingFilter() && TextInputFocus.clickSearchInset(this, resourceBox, event, leftPos + 12, topPos + 38, 168, 16)) return true;
        if (generalPanel != null && generalPanel.handlesClick(this, event)) return true;
        TextInputFocus.beforeMouseClick(this, event);
        if (showingFilter() && bar.mouseClicked(event.x(), event.y(), event.button())) { refresh(); return true; }
        return super.mouseClicked(event, doubleClick);
    }

    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (showingFilter() && bar.mouseDragged(event.x(), event.y())) { refresh(); return true; }
        return super.mouseDragged(event, dx, dy);
    }

    @Override public boolean mouseReleased(MouseButtonEvent event) {
        return super.mouseReleased(event) || bar.mouseReleased();
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if (generalPanel != null && generalPanel.handlesKey(event)) return true;
        if (event.isEscape()) { onClose(); return true; }
        if (showingFilter() && resourceBox != null && resourceBox.canConsumeInput()) {
            if (event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER) {
                addTypedFilterId();
                return true;
            }
            if (resourceBox.isFocused() && resourceBox.keyPressed(event)) return true;
            if (event.key() != GLFW.GLFW_KEY_TAB) return true;
        }
        return super.keyPressed(event);
    }

    @Override public boolean charTyped(CharacterEvent event) {
        if (generalPanel != null && generalPanel.handlesChar(event)) return true;
        if (showingFilter() && resourceBox != null && resourceBox.isFocused()) return resourceBox.charTyped(event);
        return super.charTyped(event);
    }

    @Override public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float partial) {
        super.extractBackground(g, mx, my, partial);
        ScreenChrome.panel(g, leftPos, topPos, W, H);
        g.fill(leftPos + 8, topPos + 17, leftPos + W - 8, topPos + 18, BORDER);
        g.fill(leftPos + 8, topPos + 17, leftPos + 56, topPos + 18, ACCENT_COLOR);

        if (tab == Tab.SETTINGS) {
            if (showingGeneral() && generalPanel != null) generalPanel.extractBackground(g);
            return;
        }

        if (showingVoid()) {
            // Card 1: Mode + plain-English behavior rule
            ScreenChrome.inset(g, leftPos + 12, topPos + 22, 212, 42);
            // Card 2: Manual Trash slot + Voided counter
            ScreenChrome.inset(g, leftPos + 12, topPos + 68, 212, 48);
            ScreenChrome.slot(g, leftPos + 21, topPos + 81);
            g.fill(leftPos + 21, topPos + 81, leftPos + 39, topPos + 82, ACCENT_COLOR);
            ScreenChrome.icon(g, UiIcon.VOID, leftPos + 22, topPos + 82, WARNING);
        } else if (showingFilter()) {
            ScreenChrome.inset(g, leftPos + 12, topPos + 38, 168, 16);
            ScreenChrome.icon(g, UiIcon.SEARCH, leftPos + 13, topPos + 38, MUTED);
            ScreenChrome.inset(g, leftPos + 168, topPos + 57, 56, 18);
            bar.extractRenderState(g);
        }

        // Player inventory slots (centered cleanly inside 236px width)
        int invX = leftPos + 37, invY = topPos + 131;
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) ScreenChrome.slot(g, invX + col * 18, invY + row * 18);
        }
        for (int col = 0; col < 9; col++) ScreenChrome.slot(g, invX + col * 18, invY + 58);
    }

    @Override protected void extractLabels(GuiGraphicsExtractor g, int mx, int my) {
        DeviceGeneralPanel.drawTitle(g, font, menu.customName(), title, W - 16);
        if (tab == Tab.SETTINGS) {
            String sectionTitle = Component.translatable(switch (settingsSection) {
                case GENERAL -> "screen.rematter.settings.section.general";
                case SIDES -> "screen.rematter.settings.section.sides";
                case ACCESS -> "screen.rematter.settings.section.access";
            }).getString();
            ScreenChrome.text(g, font, sectionTitle, 82, 25, 140, TEXT);
            if (showingGeneral() && generalPanel != null) {
                generalPanel.extractLabels(g, leftPos, topPos);
            } else if (showingAccess() && accessPanel != null) {
                accessPanel.extractLabels(g, leftPos, topPos);
            } else if (showingSides()) {
                var side = diagram.shown();
                int y = 94;
                if (side == MachinePortMode.Side.FRONT) {
                    ScreenChrome.text(g, font, side.label().getString() + " · "
                            + Component.translatable("port.rematter.closed.front").getString(), 18, y, 200, MUTED);
                    ScreenChrome.twoLines(g, font, Component.translatable("port.rematter.closed_hint.front").getString(),
                            18, y + 11, 200, MUTED);
                } else {
                    var mode = menu.portMode(side);
                    ScreenChrome.icon(g, UiIcon.port(mode), 18, y - 3, mode.color());
                    ScreenChrome.text(g, font, side.label().getString() + " · " + mode.label().getString(), 36, y + 1, 182,
                            mode == MachinePortMode.DISABLED ? MUTED : TEXT);
                    ScreenChrome.twoLines(g, font, mode.meaning().getString(), 18, y + 12, 200, MUTED);
                }
            }
            return;
        }

        ScreenChrome.text(g, font, Component.translatable("screen.rematter.inventory").getString(), 37, 123, 180, MUTED);

        boolean draftWhitelist = draft.whitelist();
        List<Identifier> draftFilter = draft.filterIds();
        if (showingVoid()) {
            // Crystal-clear 1-line summary of what will actually be destroyed (or safe Paused state)!
            Component ruleSummary;
            int summaryColor;
            if (menu.paused()) {
                ruleSummary = tr("summary.paused");
                summaryColor = WARNING;
            } else if (draftWhitelist) {
                if (draftFilter.isEmpty()) {
                    ruleSummary = tr("summary.whitelist_empty");
                    summaryColor = WARNING;
                } else {
                    ruleSummary = tr("summary.whitelist", draftFilter.size());
                    summaryColor = TEXT;
                }
            } else {
                if (draftFilter.isEmpty()) {
                    ruleSummary = tr("summary.blacklist_all");
                    summaryColor = ACCENT_COLOR;
                } else {
                    ruleSummary = tr("summary.blacklist", draftFilter.size());
                    summaryColor = TEXT;
                }
            }
            ScreenChrome.text(g, font, ruleSummary.getString(), 16, 50, 204, summaryColor);

            // Manual Trash & Voided Total labels
            ScreenChrome.text(g, font, tr("trash_title").getString(), 46, 75, 172, ACCENT_COLOR);
            ScreenChrome.text(g, font, tr("trash_hint").getString(), 46, 86, 172, MUTED);
            ScreenChrome.text(g, font, tr("voided", Quantities.compact(menu.voidedCount())).getString(),
                    46, 100, 172, TEXT);
        } else if (showingFilter()) {
            String badge = draftFilter.size() + " / " + MatterVoidBlockEntity.MAX_FILTER_ENTRIES
                    + " · " + tr(draftWhitelist ? "short_wl" : "short_bl").getString();
            ScreenChrome.text(g, font, badge, 172, 62, 48, draftWhitelist ? ACCENT_COLOR : MUTED);
        }
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
        super.extractRenderState(g, mx, my, partial);
        if (showingVoid()) {
            int x = mx - leftPos, y = my - topPos;
            if (x >= 21 && x < 39 && y >= 81 && y < 99) {
                g.setComponentTooltipForNextFrame(font, List.of(tr("trash_title"), tr("trash_hint")), mx, my);
            }
            return;
        }
        if (!showingFilter()) return;
        for (var slot : filterSlots) {
            if (slot.visible && slot.isHoveredOrFocused()) {
                if (slot.choice != null) {
                    g.setComponentTooltipForNextFrame(font, List.of(
                            Component.literal(slot.choice.displayLabel()),
                            Component.literal(slot.choice.id().toString()),
                            tr("click_remove")), mx, my);
                } else {
                    g.setComponentTooltipForNextFrame(font, List.of(tr("ghost_slot_hint")), mx, my);
                }
                return;
            }
        }
        for (var tile : pickerTiles) {
            if (tile.visible && tile.choice != null && tile.isHoveredOrFocused()) {
                g.setComponentTooltipForNextFrame(font, List.of(
                        Component.literal(tile.choice.displayLabel()),
                        Component.literal(tile.choice.id().toString()),
                        tr(tile.selected ? "click_remove" : "click_add")), mx, my);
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

    private final class FilterSlotButton extends Button {
        private @Nullable ResourceChoice choice;
        private FilterSlotButton(Builder builder) { super(builder); }
        @Override protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float partial) {
            ScreenChrome.slot(g, getX(), getY());
            if (choice != null) {
                if (isHoveredOrFocused()) {
                    g.fill(getX(), getY(), getX() + getWidth(), getY() + 1, WARNING);
                } else {
                    g.fill(getX(), getY(), getX() + getWidth(), getY() + 1, ACCENT_COLOR);
                }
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
                g.fill(getX(), getY(), getX() + getWidth(), getY() + 1, ACCENT_COLOR);
                g.fill(getX(), getY() + getHeight() - 1, getX() + getWidth(), getY() + getHeight(), ACCENT_COLOR);
            } else if (isHoveredOrFocused()) {
                g.fill(getX() + 1, getY() + 1, getX() + getWidth() - 1, getY() + getHeight() - 1, HIGHLIGHT);
            }
            if (choice != null) {
                drawChoiceIcon(g, choice, getX() + 1, getY() + 1);
            }
        }
    }
}
