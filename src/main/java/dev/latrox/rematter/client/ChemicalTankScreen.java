package dev.latrox.rematter.client;

import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ReservedSubstances;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.client.ui.DarkButton;
import dev.latrox.rematter.client.ui.ScrollBar;
import dev.latrox.rematter.client.ui.ScrollModel;
import dev.latrox.rematter.content.ChemicalTankBlock;
import dev.latrox.rematter.content.ChemicalTankBlockEntity;
import dev.latrox.rematter.content.ChemicalTankBlockEntity.TransferMode;
import dev.latrox.rematter.content.ChemicalTankMenu;
import dev.latrox.rematter.content.GasExternalBridge;
import dev.latrox.rematter.content.LoadedChunks;
import dev.latrox.rematter.content.MachineKind;
import dev.latrox.rematter.content.MachinePortMode;
import dev.latrox.rematter.content.PressurizedCanisterData;
import dev.latrox.rematter.content.PressurizedCanisterItem;
import dev.latrox.rematter.content.TankFilter;
import dev.latrox.rematter.network.ChemicalTankPayload;
import dev.latrox.rematter.network.ClientChemistry;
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
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import net.neoforged.neoforge.transfer.access.ItemAccess;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import org.jspecify.annotations.Nullable;

/**
 * 3-tab screen for Pressurized Tanks: Storage & Container Fill/Drain Slots,
 * Typed Filter (All / Fluids / Matter / Chemicals with fluid sprites, 1-click Lock Current, and Ghost/EMI/JEI drop),
 * and Settings (General + Sides).
 */
@org.anti_ad.mc.ipn.api.IPNIgnore
@org.anti_ad.mc.ipn.api.IPNPlayerSideOnly
public final class ChemicalTankScreen extends AbstractContainerScreen<ChemicalTankMenu>
        implements SubstanceHoverProvider {
    private enum Tab { STORAGE, FILTER, SETTINGS }
    private enum SettingsSection { GENERAL, SIDES }
    private enum FilterCategory { ALL, FLUIDS, MATTER, CHEMICALS }

    private static final int WIDTH = 236;
    private static final int HEIGHT = 216;
    private static final int COLUMNS = 11;
    private static final int ROWS = 3;
    private static final int GRID_X = 12;
    private static final int GRID_Y = 57;
    private static final int PITCH = 18;
    private static final int ACCENT = UiPalette.machineAccent(MachineKind.DRIVE);

    private final ScrollModel scroll = new ScrollModel(ROWS);
    private final ScrollBar bar = new ScrollBar(scroll);
    private final List<FilterTile> tiles = new ArrayList<>();
    private DarkButton storageTab, filterTab, settingsTab, generalSubTab, sidesSubTab;
    private DarkButton modeButton, voidExcessBtn, dumpBtn;
    private DarkButton catAllBtn, catFluidsBtn, catMatterBtn, catChemBtn;
    private DarkButton lockCurrentBtn, clearFilterBtn;
    private EditBox searchBox;
    private DeviceGeneralPanel devicePanel;
    private SideDiagram diagram;
    private Tab tab = Tab.STORAGE;
    private SettingsSection settingsSection = SettingsSection.GENERAL;
    private FilterCategory filterCategory = FilterCategory.ALL;
    private ChemistryRegistry catalogue;
    private List<TankFilter> filtered = List.of();
    private TankFilter lastFilter = TankFilter.NONE;

    public ChemicalTankScreen(ChemicalTankMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, WIDTH, HEIGHT);
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("screen.rematter.chemical_tank." + key, args);
    }

    @Override
    protected void init() {
        super.init();
        leftPos = Math.max(23, leftPos);

        storageTab = addRenderableWidget(DarkButton.icon(UiIcon.LIQUID, title, tr("tab_hint"),
                leftPos - 22, topPos + 18, 24, 22, b -> switchTab(Tab.STORAGE)));
        filterTab = addRenderableWidget(DarkButton.icon(UiIcon.SEARCH, tr("filter_tab"), tr("filter_tab_hint"),
                leftPos - 22, topPos + 42, 24, 22, b -> switchTab(Tab.FILTER)));
        settingsTab = DeviceGeneralPanel.createSettingsTab(this::addRenderableWidget, leftPos, topPos, 2, ACCENT,
                () -> switchTab(Tab.SETTINGS));

        generalSubTab = DeviceGeneralPanel.createSubTab(this::addRenderableWidget, UiIcon.GENERAL,
                Component.translatable("screen.rematter.settings.section.general"),
                Component.translatable("screen.rematter.settings.section_hint.general"),
                leftPos + 8, topPos + 20, ACCENT,
                () -> { settingsSection = SettingsSection.GENERAL; refresh(); });
        sidesSubTab = DeviceGeneralPanel.createSubTab(this::addRenderableWidget, UiIcon.SIDES,
                Component.translatable("screen.rematter.settings.section.sides"),
                tr("sides_hint"), leftPos + 32, topPos + 20, ACCENT,
                () -> { settingsSection = SettingsSection.SIDES; refresh(); });

        devicePanel = new DeviceGeneralPanel(font, this::addRenderableWidget, leftPos + 8, topPos + 38, imageWidth - 16, ACCENT, title,
                menu::securityMode, menu::canManageSecurity, () -> !menu.locked(),
                forward -> {
                    if (minecraft != null && minecraft.gameMode != null) {
                        minecraft.gameMode.handleInventoryButtonClick(menu.containerId,
                                forward ? ChemicalTankMenu.CYCLE_SECURITY : ChemicalTankMenu.CYCLE_SECURITY_BACK);
                    }
                },
                menu::customName,
                clean -> {
                    menu.setClientCustomName(clean);
                    ClientPacketDistributor.sendToServer(new ChemicalTankPayload.Rename(menu.containerId, clean));
                },
                null, null);

        diagram = new SideDiagram(new SideDiagram.Host() {
            @Override public SideDiagram.Look look(MachinePortMode.Side side) {
                return DeviceGeneralPanel.portLook(side, side != MachinePortMode.Side.FRONT,
                        menu.portMode(side), inspectNeighbor(side));
            }
            @Override public void step(MachinePortMode.Side side, boolean forward) {
                if (minecraft != null && minecraft.gameMode != null && side != MachinePortMode.Side.FRONT) {
                    minecraft.gameMode.handleInventoryButtonClick(menu.containerId,
                            side.ordinal() + (forward ? ChemicalTankMenu.CYCLE_PORT_BASE : ChemicalTankMenu.CYCLE_PORT_BACK_BASE));
                }
            }
            @Override public boolean editable() { return !menu.locked(); }
        }, font, leftPos + 28, topPos + 38, this::addRenderableWidget);
        diagram.show(MachinePortMode.Side.LEFT);

        modeButton = addRenderableWidget(DarkButton.labelIcon(
                transferModeIcon(menu.transferMode()),
                tr("mode." + menu.transferMode().id()),
                tr("mode_hint." + menu.transferMode().id()),
                leftPos + 12, topPos + 50, 156, 18,
                b -> sendConfig(menu.transferMode().next(), menu.filter(), false)));
        modeButton.setAccent(ACCENT);

        voidExcessBtn = addRenderableWidget(DarkButton.icon(UiIcon.VOID,
                tr(menu.voidExcess() ? "void_excess.on" : "void_excess.off"),
                tr(menu.voidExcess() ? "void_excess_hint.on" : "void_excess_hint.off"),
                leftPos + 172, topPos + 50, 24, 18,
                b -> {
                    if (minecraft != null && minecraft.gameMode != null) {
                        minecraft.gameMode.handleInventoryButtonClick(menu.containerId, ChemicalTankMenu.TOGGLE_VOID_EXCESS);
                    }
                }));
        voidExcessBtn.setAccent(UiPalette.AMBER);

        dumpBtn = addRenderableWidget(DarkButton.icon(UiIcon.CANCEL, tr("dump"), tr("dump_hint"),
                leftPos + 200, topPos + 50, 24, 18,
                b -> sendConfig(menu.transferMode(), menu.filter(), true)));
        dumpBtn.setAccent(UiPalette.EMBER);

        // Filter tab category buttons (y = 21, h = 16)
        catAllBtn = addRenderableWidget(DarkButton.create(tr("category.all"), tr("category_hint.all"),
                leftPos + 12, topPos + 21, 46, 16, b -> setCategory(FilterCategory.ALL)));
        catFluidsBtn = addRenderableWidget(DarkButton.create(tr("category.fluids"), tr("category_hint.fluids"),
                leftPos + 60, topPos + 21, 52, 16, b -> setCategory(FilterCategory.FLUIDS)));
        catMatterBtn = addRenderableWidget(DarkButton.create(tr("category.matter"), tr("category_hint.matter"),
                leftPos + 114, topPos + 21, 52, 16, b -> setCategory(FilterCategory.MATTER)));
        catChemBtn = addRenderableWidget(DarkButton.create(tr("category.chemicals"), tr("category_hint.chemicals"),
                leftPos + 168, topPos + 21, 56, 16, b -> setCategory(FilterCategory.CHEMICALS)));
        for (var btn : List.of(catAllBtn, catFluidsBtn, catMatterBtn, catChemBtn)) btn.setAccent(ACCENT);

        // Filter tab action buttons (y = 39, h = 16)
        lockCurrentBtn = addRenderableWidget(DarkButton.icon(UiIcon.LOCKED, tr("lock_current"), tr("lock_current_hint"),
                leftPos + 182, topPos + 39, 20, 16, b -> lockCurrentContent()));
        lockCurrentBtn.setAccent(UiPalette.AMBER);

        clearFilterBtn = addRenderableWidget(DarkButton.icon(UiIcon.CLEAR, tr("clear_filter"), tr("clear_filter_hint"),
                leftPos + 204, topPos + 39, 20, 16,
                b -> sendConfig(menu.transferMode(), TankFilter.NONE, false)));
        clearFilterBtn.setAccent(ACCENT);

        String q = searchBox == null ? "" : searchBox.getValue();
        searchBox = addRenderableWidget(new EditBox(font, leftPos + 30, topPos + 42, 146, 12, tr("search")));
        searchBox.setMaxLength(128);
        searchBox.setBordered(false);
        searchBox.setTextColor(UiPalette.TEXT);
        searchBox.setHint(tr("search").copy().withStyle(s -> s.withColor(UiPalette.MUTED & (UiPalette.WHITE >>> 8))));
        searchBox.setValue(q);
        searchBox.setResponder(v -> { scroll.reset(); rebuild(); });

        tiles.clear();
        for (int i = 0; i < COLUMNS * ROWS; i++) {
            int idx = i;
            tiles.add(addRenderableWidget(new FilterTile(Button.builder(Component.empty(), b -> selectTile(idx))
                    .bounds(leftPos + GRID_X + (i % COLUMNS) * PITCH, topPos + GRID_Y + (i / COLUMNS) * PITCH, PITCH, PITCH))));
        }
        bar.setBounds(leftPos + GRID_X + COLUMNS * PITCH + 5, topPos + GRID_Y, 5, ROWS * PITCH);
        lastFilter = menu.filter();
        rebuild();
    }

    @Override protected void setInitialFocus() {}

    private void setCategory(FilterCategory next) {
        if (filterCategory == next) return;
        filterCategory = next;
        scroll.reset();
        rebuild();
    }

    private SideDiagram.@Nullable Neighbor inspectNeighbor(MachinePortMode.Side side) {
        if (minecraft == null || minecraft.level == null || !LoadedChunks.contains(minecraft.level, menu.position())) return null;
        var state = minecraft.level.getBlockState(menu.position());
        if (!state.hasProperty(ChemicalTankBlock.FACING)) return null;
        return SideDiagram.inspectNeighbor(minecraft.level, menu.position(), state.getValue(ChemicalTankBlock.FACING), side);
    }

    public List<Rect2i> viewerExclusionAreas() {
        var areas = new ArrayList<Rect2i>(3);
        for (var btn : List.of(storageTab, filterTab, settingsTab)) {
            if (btn != null && btn.visible) areas.add(new Rect2i(btn.getX(), btn.getY(), btn.getWidth(), btn.getHeight()));
        }
        return areas;
    }

    /** Target drop bounds for EMI / JEI ghost filter drags while on the Filter tab. */
    public @Nullable Rect2i filterDropBounds() {
        if (!showingFilter()) return null;
        return new Rect2i(leftPos + GRID_X, topPos + 39, COLUMNS * PITCH + 12, ROWS * PITCH + 22);
    }

    /** Applies a filter dragged from EMI/JEI or clicked with a ghost container item without consuming any item. */
    public boolean acceptExternalFilter(@Nullable TankFilter next) {
        if (menu.locked() || next == null || next.isNone()) return false;
        sendConfig(menu.transferMode(), next, false);
        return true;
    }

    /** Resolves a typed TankFilter from any Pressurized Canister, Fluid container/bucket, or Mekanism Chemical item. */
    public static @Nullable TankFilter filterFromItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        if (stack.getItem() instanceof PressurizedCanisterItem) {
            var state = PressurizedCanisterData.read(stack);
            if (state instanceof PressurizedCanisterData.State.Matter m) return TankFilter.tryMatter(m.key());
            if (state instanceof PressurizedCanisterData.State.Fluid f) return TankFilter.tryFluid(f.fluidId());
            return null;
        }
        var fluidCap = ItemAccess.forStack(stack).getCapability(Capabilities.Fluid.ITEM);
        if (fluidCap != null) {
            for (int i = 0; i < fluidCap.size(); i++) {
                FluidResource res = fluidCap.getResource(i);
                if (!res.isEmpty() && fluidCap.getAmountAsLong(i) > 0L) {
                    Identifier fid = BuiltInRegistries.FLUID.getKey(res.getFluid());
                    TankFilter f = TankFilter.tryFluid(fid);
                    if (f != null) return f;
                }
            }
        }
        Identifier cid = GasExternalBridge.chemicalFromItem(stack);
        if (cid != null) {
            var adapter = GasExternalBridge.get();
            if (adapter != null) {
                Identifier mappedMatter = adapter.equivalentMatterId(cid);
                if (mappedMatter != null) {
                    TankFilter mf = TankFilter.tryMatter(SubstanceKey.of(mappedMatter.toString(), Phase.GAS));
                    if (mf != null) return mf;
                }
            }
            return TankFilter.tryChemical(cid);
        }
        return null;
    }

    private TankFilter currentContentFilter() {
        if (menu.storedAmount() <= 0L) return TankFilter.NONE;
        if (!menu.displayFluid().isEmpty()) {
            Identifier fid = BuiltInRegistries.FLUID.getKey(menu.displayFluid().getFluid());
            TankFilter f = TankFilter.tryFluid(fid);
            if (f != null) return f;
        }
        if (menu.storedSubstance() != null) {
            TankFilter f = TankFilter.tryMatter(menu.storedSubstance());
            if (f != null) return f;
        }
        String cid = menu.storedContentId();
        if (cid.startsWith("fluid:")) {
            TankFilter f = TankFilter.tryFluid(Identifier.tryParse(cid.substring(6)));
            if (f != null) return f;
        } else if (cid.startsWith("chem:")) {
            TankFilter f = TankFilter.tryChemical(Identifier.tryParse(cid.substring(5)));
            if (f != null) return f;
        }
        return TankFilter.NONE;
    }

    private void lockCurrentContent() {
        TankFilter cur = currentContentFilter();
        if (!cur.isNone()) sendConfig(menu.transferMode(), cur, false);
    }

    @Override protected boolean hasClickedOutside(double mx, double my, int x, int y) {
        for (var r : viewerExclusionAreas()) {
            if (mx >= r.getX() && mx < r.getX() + r.getWidth() && my >= r.getY() && my < r.getY() + r.getHeight()) return false;
        }
        return super.hasClickedOutside(mx, my, x, y);
    }

    private void selectTile(int idx) {
        if (!menu.getCarried().isEmpty()) {
            TankFilter ghost = filterFromItem(menu.getCarried());
            if (ghost != null) {
                acceptExternalFilter(ghost);
                return;
            }
        }
        int i = scroll.offset() * COLUMNS + idx;
        if (i >= filtered.size()) return;
        sendConfig(menu.transferMode(), filtered.get(i), false);
    }

    private void sendConfig(TransferMode mode, TankFilter filter, boolean clear) {
        ClientPacketDistributor.sendToServer(new ChemicalTankPayload.Configure(
                menu.containerId, mode, filter == null ? TankFilter.NONE : filter, clear));
    }

    private void rebuild() {
        catalogue = ClientChemistry.current();
        var entries = new TreeSet<TankFilter>();
        TankFilter active = menu.filter();
        if (active != null && !active.isNone()) entries.add(active);

        if (filterCategory == FilterCategory.ALL || filterCategory == FilterCategory.FLUIDS) {
            for (var entry : BuiltInRegistries.FLUID.entrySet()) {
                Fluid fluid = entry.getValue();
                if (fluid == Fluids.EMPTY || !fluid.isSource(fluid.defaultFluidState())) continue;
                TankFilter f = TankFilter.tryFluid(entry.getKey().identifier());
                if (f != null) entries.add(f);
            }
        }
        if (filterCategory == FilterCategory.ALL || filterCategory == FilterCategory.MATTER) {
            for (var def : catalogue.substances()) {
                if (ReservedSubstances.reserved(def.id())) continue;
                for (var phase : def.phases()) {
                    if (phase != Phase.SOLID) {
                        TankFilter f = TankFilter.tryMatter(new SubstanceKey(def.id(), phase));
                        if (f != null) entries.add(f);
                    }
                }
            }
        }
        if (filterCategory == FilterCategory.ALL || filterCategory == FilterCategory.CHEMICALS) {
            for (Identifier cid : GasExternalBridge.listExternalChemicals()) {
                TankFilter f = TankFilter.tryChemical(cid);
                if (f != null) entries.add(f);
            }
        }

        String query = searchBox == null ? "" : searchBox.getValue().strip().toLowerCase(Locale.ROOT);
        filtered = entries.stream()
                .filter(f -> matchesCategory(f, filterCategory))
                .filter(f -> matchesQuery(f, query))
                .sorted(Comparator.comparing((TankFilter f) -> !f.equals(active)))
                .toList();
        scroll.setSize((filtered.size() + COLUMNS - 1) / COLUMNS);
        refresh();
    }

    private static boolean matchesCategory(TankFilter f, FilterCategory cat) {
        return switch (cat) {
            case ALL -> !f.isNone();
            case FLUIDS -> f.kind() == TankFilter.Kind.FLUID;
            case MATTER -> f.kind() == TankFilter.Kind.MATTER;
            case CHEMICALS -> f.kind() == TankFilter.Kind.CHEMICAL;
        };
    }

    private static boolean matchesQuery(TankFilter f, String query) {
        if (query.isEmpty()) return true;
        return switch (f.kind()) {
            case NONE -> false;
            case MATTER -> f.matter().id().toString().contains(query)
                    || SubstanceNames.labelled(f.matter()).getString().toLowerCase(Locale.ROOT).contains(query)
                    || SubstanceLabels.matchesSymbol(SubstanceLabels.iconLabel(f.matter().id()), query);
            case FLUID -> f.resourceId().toString().contains(query)
                    || fluidLabel(f.resourceId()).getString().toLowerCase(Locale.ROOT).contains(query);
            case CHEMICAL -> f.resourceId().toString().contains(query);
        };
    }

    private static Component fluidLabel(Identifier id) {
        if (id != null && BuiltInRegistries.FLUID.containsKey(id)) {
            Fluid f = BuiltInRegistries.FLUID.getValue(id);
            if (f != Fluids.EMPTY) return FluidResource.of(f).getHoverName();
        }
        return Component.literal(id == null ? "" : id.toString());
    }

    private static UiIcon transferModeIcon(TransferMode mode) {
        return switch (mode) {
            case DRAIN_TO_NETWORK -> UiIcon.PORT_FLUID_IN;
            case FILL_FROM_NETWORK -> UiIcon.PORT_FLUID_OUT;
            case BUFFER -> UiIcon.LIQUID;
        };
    }

    private void switchTab(Tab next) {
        if (tab == next) return;
        tab = next;
        boolean storage = showingStorage();
        menu.setShowingStorage(storage);
        if (minecraft != null && minecraft.gameMode != null) {
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId,
                    storage ? ChemicalTankMenu.TAB_STORAGE : ChemicalTankMenu.TAB_OTHER);
        }
        refresh();
    }

    private boolean showingStorage() { return tab == Tab.STORAGE; }
    private boolean showingFilter() { return tab == Tab.FILTER; }
    private boolean showingGeneral() { return tab == Tab.SETTINGS && settingsSection == SettingsSection.GENERAL; }
    private boolean showingSides() { return tab == Tab.SETTINGS && settingsSection == SettingsSection.SIDES; }

    private void refresh() {
        if (modeButton == null) return;
        menu.setShowingStorage(showingStorage());
        storageTab.setAccent(ACCENT);
        storageTab.setSelected(showingStorage());
        filterTab.setAccent(ACCENT);
        filterTab.setSelected(showingFilter());
        settingsTab.setAccent(ACCENT);
        settingsTab.setSelected(tab == Tab.SETTINGS);

        boolean inStorage = showingStorage();
        boolean inFilter = showingFilter();
        boolean inSettings = tab == Tab.SETTINGS;

        modeButton.visible = modeButton.active = inStorage;
        modeButton.setIcon(transferModeIcon(menu.transferMode()));
        modeButton.setMessage(tr("mode." + menu.transferMode().id()));
        modeButton.setTooltip(Tooltip.create(tr("mode_hint." + menu.transferMode().id())));
        boolean voidOn = menu.voidExcess();
        voidExcessBtn.visible = inStorage;
        voidExcessBtn.active = inStorage && !menu.locked();
        voidExcessBtn.setMessage(tr(voidOn ? "void_excess.on" : "void_excess.off"));
        voidExcessBtn.setSelected(voidOn);
        voidExcessBtn.setTooltip(Tooltip.create(Component.empty()
                .append(tr(voidOn ? "void_excess.on" : "void_excess.off"))
                .append("\n")
                .append(tr(voidOn ? "void_excess_hint.on" : "void_excess_hint.off"))));
        dumpBtn.visible = inStorage;
        dumpBtn.active = inStorage && menu.storedAmount() > 0L;

        catAllBtn.visible = catAllBtn.active = inFilter;
        catFluidsBtn.visible = catFluidsBtn.active = inFilter;
        catMatterBtn.visible = catMatterBtn.active = inFilter;
        boolean hasChemicals = !GasExternalBridge.listExternalChemicals().isEmpty()
                || menu.filter().kind() == TankFilter.Kind.CHEMICAL;
        catChemBtn.visible = inFilter;
        catChemBtn.active = inFilter && hasChemicals;
        catAllBtn.setSelected(filterCategory == FilterCategory.ALL);
        catFluidsBtn.setSelected(filterCategory == FilterCategory.FLUIDS);
        catMatterBtn.setSelected(filterCategory == FilterCategory.MATTER);
        catChemBtn.setSelected(filterCategory == FilterCategory.CHEMICALS);

        TankFilter curContent = currentContentFilter();
        lockCurrentBtn.visible = inFilter;
        lockCurrentBtn.active = inFilter && !menu.locked() && !curContent.isNone() && !curContent.equals(menu.filter());
        clearFilterBtn.visible = inFilter;
        clearFilterBtn.active = inFilter && !menu.filter().isNone();
        searchBox.visible = searchBox.active = inFilter;
        if (!inFilter) TextInputFocus.blur(this, searchBox);

        generalSubTab.visible = generalSubTab.active = inSettings;
        generalSubTab.setAccent(ACCENT);
        generalSubTab.setSelected(showingGeneral());
        sidesSubTab.visible = sidesSubTab.active = inSettings;
        sidesSubTab.setAccent(ACCENT);
        sidesSubTab.setSelected(showingSides());

        if (devicePanel != null) devicePanel.refresh(showingGeneral(), ACCENT);
        if (diagram != null) diagram.update(showingSides());

        for (int i = 0; i < tiles.size(); i++) {
            var tile = tiles.get(i);
            int idx = scroll.offset() * COLUMNS + i;
            tile.entry = idx < filtered.size() ? filtered.get(idx) : null;
            tile.visible = inFilter && !filtered.isEmpty();
            tile.active = inFilter && tile.entry != null;
            tile.selected = tile.entry != null && tile.entry.equals(menu.filter());
            if (tile.visible && tile.entry != null) {
                tile.setMessage(tileLabel(tile.entry));
                tile.setTooltip(Tooltip.create(tileTooltip(tile.entry)));
            } else {
                tile.setMessage(Component.empty());
                tile.setTooltip(null);
            }
        }
    }

    private static Component tileLabel(TankFilter entry) {
        return switch (entry.kind()) {
            case NONE -> Component.empty();
            case MATTER -> SubstanceNames.labelled(entry.matter());
            case FLUID -> fluidLabel(entry.resourceId());
            case CHEMICAL -> Component.literal(entry.resourceId().toString());
        };
    }

    private static Component tileTooltip(TankFilter entry) {
        return switch (entry.kind()) {
            case NONE -> Component.empty();
            case MATTER -> SubstanceDetails.joined(SubstanceDetails.tooltip(new SubstanceDetails.Hover(entry.matter(), 0L), true));
            case FLUID -> Component.empty()
                    .append(fluidLabel(entry.resourceId()))
                    .append(" [").append(tr("kind.fluid")).append("]\n")
                    .append(Component.literal(entry.resourceId().toString()));
            case CHEMICAL -> Component.empty()
                    .append(Component.literal(entry.resourceId().toString()))
                    .append(" [").append(tr("kind.chemical")).append("]");
        };
    }

    @Override protected void containerTick() {
        super.containerTick();
        if (catalogue != ClientChemistry.current() || !Objects.equals(lastFilter, menu.filter())) {
            lastFilter = menu.filter();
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

        if (showingGeneral() && devicePanel != null) {
            devicePanel.extractBackground(g);
        } else if (showingFilter()) {
            ScreenChrome.inset(g, leftPos + 12, topPos + 39, 166, 16);
            ScreenChrome.icon(g, UiIcon.SEARCH, leftPos + 13, topPos + 39, UiPalette.MUTED);
            bar.extractRenderState(g);
        } else if (showingStorage()) {
            ScreenChrome.icon(g, UiIcon.EXCHANGE, leftPos + 110, topPos + 85, ACCENT);
        }

        for (int i = 0; i < menu.slots.size(); i++) {
            var slot = menu.slots.get(i);
            if (!slot.isActive()) continue;
            ScreenChrome.slot(g, leftPos + slot.x - 1, topPos + slot.y - 1);
            if (i == ChemicalTankBlockEntity.SLOT_DRAIN && !slot.hasItem()) {
                ScreenChrome.icon(g, UiIcon.PORT_FLUID_IN, leftPos + slot.x, topPos + slot.y, UiPalette.GHOST);
            } else if (i == ChemicalTankBlockEntity.SLOT_FILL && !slot.hasItem()) {
                ScreenChrome.icon(g, UiIcon.PORT_FLUID_OUT, leftPos + slot.x, topPos + slot.y, UiPalette.GHOST);
            }
        }
    }

    @Override protected void extractLabels(GuiGraphicsExtractor g, int mx, int my) {
        DeviceGeneralPanel.drawTitle(g, font, menu.customName(), title, imageWidth - 16);
        if (tab == Tab.SETTINGS) {
            String sectionTitle = Component.translatable(showingGeneral()
                    ? "screen.rematter.settings.section.general"
                    : "screen.rematter.settings.section.sides").getString();
            ScreenChrome.text(g, font, sectionTitle, 60, 25, 160, UiPalette.TEXT);
            if (showingGeneral()) {
                if (devicePanel != null) devicePanel.extractLabels(g, leftPos, topPos);
            } else if (diagram != null) {
                var side = diagram.shown();
                int y = 92;
                if (side == MachinePortMode.Side.FRONT) {
                    ScreenChrome.text(g, font, Component.translatable("port.rematter.closed.front").getString(), 28, y + 1, 180, UiPalette.MUTED);
                    ScreenChrome.twoLines(g, font, Component.translatable("port.rematter.closed_hint.front").getString(), 28, y + 11, 180, UiPalette.MUTED);
                } else {
                    var mode = menu.portMode(side);
                    ScreenChrome.text(g, font, Component.translatable("port.rematter.side_mode", side.label(), mode.label()).getString(),
                            28, y + 1, 180, mode == MachinePortMode.DISABLED ? UiPalette.MUTED : UiPalette.TEXT);
                    ScreenChrome.twoLines(g, font, mode.meaning().getString(), 28, y + 11, 180, UiPalette.MUTED);
                }
            }
        } else if (showingFilter()) {
            TankFilter f = menu.filter();
            String status = f.isNone()
                    ? tr("ghost_hint").getString()
                    : tr("active_filter", tileLabel(f)).getString();
            ScreenChrome.text(g, font, status, 12, 113, 212, f.isNone() ? UiPalette.MUTED : ACCENT);
        } else if (showingStorage()) {
            var stored = menu.storedSubstance();
            String contentId = menu.storedContentId();
            long cap = Math.max(1L, menu.capacity());
            int tint = ACCENT;
            if (stored != null && menu.storedAmount() > 0L) {
                SubstanceIcon.draw(g, 12, 22, stored);
                String line = SubstanceNames.labelled(stored).getString() + " [" + tr("kind.matter").getString() + "] · "
                        + Quantities.compact(menu.storedAmount()) + " / " + Quantities.compact(cap) + " u";
                ScreenChrome.text(g, font, line, 32, 26, 192, UiPalette.TEXT);
                tint = SubstanceIcon.canisterColor(stored);
            } else if ((!menu.displayFluid().isEmpty() || !contentId.isEmpty()) && menu.storedAmount() > 0L) {
                boolean isFluid = !menu.displayFluid().isEmpty() || contentId.startsWith("fluid:");
                String label = !menu.displayFluid().isEmpty()
                        ? ChemicalTankBlockEntity.fluidDisplayName(menu.displayFluid()).getString()
                        : resolveExternalContentLabel(contentId);
                tint = !menu.displayFluid().isEmpty()
                        ? ChemicalTankRenderer.fluidTint(menu.displayFluid())
                        : resolveExternalContentColor(contentId);
                g.fill(12, 22, 28, 38, UiPalette.BORDER);
                if (!menu.displayFluid().isEmpty()) {
                    ChemicalTankRenderer.drawFluidSprite(g, 13, 23, 14, menu.displayFluid());
                } else {
                    g.fill(13, 23, 27, 37, tint);
                }
                String kindTag = tr(isFluid ? "kind.fluid" : "kind.chemical").getString();
                String unit = isFluid ? " mB" : " u";
                String line = label + " [" + kindTag + "] · " + Quantities.compact(menu.storedAmount())
                        + " / " + Quantities.compact(cap) + unit;
                ScreenChrome.text(g, font, line, 32, 26, 192, UiPalette.TEXT);
            } else {
                ScreenChrome.text(g, font, tr("empty").getString() + " (0 / " + Quantities.compact(cap) + ")",
                        12, 26, 212, UiPalette.MUTED);
            }
            int barW = 212;
            int fill = (int) Math.clamp((long) barW * menu.storedAmount() / cap, 0, barW);
            g.fill(12, 41, 12 + barW, 45, UiPalette.HIGHLIGHT);
            if (fill > 0) g.fill(12, 41, 12 + fill, 45, tint);

            ScreenChrome.text(g, font, tr("drain_label").getString(), 20, 73, 92, UiPalette.PORT_ENERGY_INPUT);
            ScreenChrome.text(g, font, tr("fill_label").getString(), 126, 73, 92, UiPalette.PORT_ENERGY_OUTPUT);
            ScreenChrome.icon(g, UiIcon.INFO, 14, 105, UiPalette.MUTED);
            ScreenChrome.text(g, font, tr("container_hint").getString(), 32, 109, 192, UiPalette.MUTED);
        }
        ScreenChrome.text(g, font, Component.translatable("screen.rematter.inventory").getString(), 37, 123, 180, UiPalette.MUTED);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
        super.extractRenderState(g, mx, my, partial);
        if (!showingStorage()) return;
        int x = mx - leftPos, y = my - topPos;
        for (int i = 0; i < ChemicalTankBlockEntity.SLOT_COUNT; i++) {
            var slot = menu.slots.get(i);
            if (!slot.hasItem() && x >= slot.x && x < slot.x + 16 && y >= slot.y && y < slot.y + 16) {
                g.setComponentTooltipForNextFrame(font, i == ChemicalTankBlockEntity.SLOT_DRAIN
                        ? List.of(tr("drain_slot"), tr("drain_slot_hint"))
                        : List.of(tr("fill_slot"), tr("fill_slot_hint")), mx, my);
            }
        }
    }

    private static String resolveExternalContentLabel(String contentId) {
        if (contentId.startsWith("fluid:")) {
            var id = Identifier.tryParse(contentId.substring(6));
            if (id != null && BuiltInRegistries.FLUID.containsKey(id)) {
                var fluid = BuiltInRegistries.FLUID.getValue(id);
                if (fluid != Fluids.EMPTY) {
                    return FluidResource.of(fluid).getHoverName().getString();
                }
            }
            return contentId.substring(6);
        }
        if (contentId.startsWith("chem:")) {
            return contentId.substring(5);
        }
        return contentId;
    }

    private static int resolveExternalContentColor(String contentId) {
        String raw = contentId.startsWith("fluid:") ? contentId.substring(6)
                : contentId.startsWith("chem:") ? contentId.substring(5) : contentId;
        var id = Identifier.tryParse(raw);
        return id != null ? PressurizedCanisterVisuals.fluidColor(id) : ACCENT;
    }

    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (showingFilter() && x >= leftPos + GRID_X && x < leftPos + GRID_X + COLUMNS * PITCH + 10
                && y >= topPos + GRID_Y && y < topPos + GRID_Y + ROWS * PITCH) {
            scroll.wheel(dy);
            refresh();
            return true;
        }
        return super.mouseScrolled(x, y, dx, dy);
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (showingFilter()) {
            // Ghost-item click: clicking anywhere in the filter grid/bar with a carried container sets filter without consuming item.
            if (!menu.getCarried().isEmpty()) {
                Rect2i drop = filterDropBounds();
                if (drop != null && event.x() >= drop.getX() && event.x() < drop.getX() + drop.getWidth()
                        && event.y() >= drop.getY() && event.y() < drop.getY() + drop.getHeight()) {
                    TankFilter ghost = filterFromItem(menu.getCarried());
                    if (ghost != null && acceptExternalFilter(ghost)) return true;
                }
            }
            if (TextInputFocus.clickSearchInset(this, searchBox, event, leftPos + 12, topPos + 39, 166, 16)) return true;
        } else if (showingGeneral() && devicePanel != null && devicePanel.handlesClick(this, event)) {
            return true;
        }
        TextInputFocus.beforeMouseClick(this, event);
        if (showingFilter() && bar.mouseClicked(event.x(), event.y(), event.button())) {
            refresh();
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (showingFilter() && bar.mouseDragged(event.x(), event.y())) {
            refresh();
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override public boolean mouseReleased(MouseButtonEvent event) { return super.mouseReleased(event) | bar.mouseReleased(); }

    @Override public boolean keyPressed(KeyEvent event) {
        if (showingGeneral() && devicePanel != null && devicePanel.handlesKey(event)) return true;
        if (showingFilter() && !event.isEscape() && searchBox.canConsumeInput()) {
            if (searchBox.keyPressed(event)) return true;
            if (event.key() != 258) return true;
        }
        return super.keyPressed(event);
    }

    @Override public boolean charTyped(CharacterEvent event) {
        if (showingGeneral() && devicePanel != null && devicePanel.handlesChar(event)) return true;
        if (showingFilter() && searchBox.isFocused()) return searchBox.charTyped(event);
        return super.charTyped(event);
    }

    @Override public Optional<SubstanceDetails.Hover> substanceAt(double x, double y) {
        if (!showingFilter()) return Optional.empty();
        for (var tile : tiles) {
            if (tile.visible && tile.entry != null && tile.entry.kind() == TankFilter.Kind.MATTER && tile.isMouseOver(x, y)) {
                return Optional.of(new SubstanceDetails.Hover(tile.entry.matter(), 0L));
            }
        }
        return Optional.empty();
    }

    @Override public Rect2i substancePanelBounds() { return new Rect2i(leftPos, topPos, imageWidth, imageHeight); }

    private final class FilterTile extends Button {
        private @Nullable TankFilter entry;
        private boolean selected;
        private FilterTile(Builder builder) { super(builder); }
        @Override protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float partial) {
            ScreenChrome.raised(g, getX(), getY(), getWidth(), getHeight(), selected || isHoveredOrFocused(), active);
            if (entry != null) {
                switch (entry.kind()) {
                    case MATTER -> SubstanceIcon.draw(g, getX() + 1, getY() + 1, entry.matter());
                    case FLUID -> {
                        Identifier fid = entry.resourceId();
                        Fluid fl = fid != null && BuiltInRegistries.FLUID.containsKey(fid)
                                ? BuiltInRegistries.FLUID.getValue(fid) : Fluids.EMPTY;
                        if (fl != Fluids.EMPTY) {
                            ChemicalTankRenderer.drawFluidSprite(g, getX() + 1, getY() + 1, 16, FluidResource.of(fl));
                        } else {
                            g.fill(getX() + 2, getY() + 2, getX() + 16, getY() + 16,
                                    fid != null ? PressurizedCanisterVisuals.fluidColor(fid) : ACCENT);
                        }
                    }
                    case CHEMICAL -> {
                        int col = PressurizedCanisterVisuals.fluidColor(entry.resourceId());
                        g.fill(getX() + 2, getY() + 2, getX() + 16, getY() + 16, col);
                        ScreenChrome.icon(g, UiIcon.GAS, getX() + 1, getY() + 1, UiPalette.WHITE);
                    }
                    case NONE -> {}
                }
                if (selected) g.fill(getX() + 1, getY() + getHeight() - 2, getX() + getWidth() - 1, getY() + getHeight() - 1, ACCENT);
            }
        }
    }
}
