package dev.latrox.rematter.client;

import static dev.latrox.rematter.client.UiPalette.*;

import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ReservedSubstances;
import dev.latrox.rematter.client.ui.DarkButton;
import dev.latrox.rematter.client.ui.ScrollBar;
import dev.latrox.rematter.client.ui.ScrollModel;
import dev.latrox.rematter.content.CellPartitionData;
import dev.latrox.rematter.content.PipeValveBlockEntity;
import dev.latrox.rematter.content.PipeValveBlockEntity.DirectionMode;
import dev.latrox.rematter.content.PipeValveBlockEntity.GateMode;
import dev.latrox.rematter.content.PipeValveMenu;
import dev.latrox.rematter.network.ClientChemistry;
import dev.latrox.rematter.network.PipeValvePayload;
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
import net.minecraft.core.Direction;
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
import org.jspecify.annotations.Nullable;
import org.anti_ad.mc.ipn.api.IPNIgnore;
import org.anti_ad.mc.ipn.api.IPNPlayerSideOnly;
import org.lwjgl.glfw.GLFW;

/** Three-tab configuration screen for the inline Fluid & Gas Pipe Valve (Routing, Resource Filter, Device Settings). */
@IPNIgnore
@IPNPlayerSideOnly
public final class PipeValveScreen extends AbstractContainerScreen<PipeValveMenu> {
    private static final int W = 236, H = 194;
    private static final int TAB_ROUTING = 0, TAB_FILTER = 1, TAB_DEVICE = 2;
    private static final int LIST_ROWS = 4, LIST_X = 8, LIST_Y = 111, ROW_H = 18;
    private static final int ACCENT = UiPalette.ACCENT;
    private static final int[] RATE_PRESETS = {0, 1_000, 4_000, 8_000, 16_000, 64_000};

    private record ResourceChoice(Identifier id, String displayLabel, boolean fluid, ItemStack itemIcon) {}

    private final ScrollModel scroll = new ScrollModel(LIST_ROWS);
    private final ScrollBar bar = new ScrollBar(scroll);
    private final List<FilterChipButton> filterChips = new ArrayList<>();
    private final List<ResourceRowButton> pickerRows = new ArrayList<>();

    private DarkButton routingTab, filterTab, deviceTab;
    private DarkButton directionBtn, reverseBtn, gateBtn, ratePresetBtn, applyBtn;
    private DarkButton filterModeBtn, addIdBtn, clearFilterBtn;
    private DeviceGeneralPanel devicePanel;
    private EditBox rateBox, resourceBox;

    private int activeTab = TAB_ROUTING;
    private GateMode draftGate;
    private DirectionMode draftDirection;
    private boolean draftWhitelist;
    private List<Identifier> draftFilter = List.of();
    private GateMode lastServerGate;
    private DirectionMode lastServerDirection;
    private int lastServerRate = -1;
    private boolean lastServerWhitelist;
    private List<Identifier> lastServerFilter = List.of();
    private boolean dirty, updating;
    private List<ResourceChoice> pickerItems = List.of();

    public PipeValveScreen(PipeValveMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, W, H);
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("screen.rematter.pipe_valve." + key, args);
    }

    private static Component dirLabel(Direction d) {
        return Component.translatable("direction.rematter." + d.getName());
    }

    public List<Rect2i> viewerExclusionAreas() {
        var areas = new ArrayList<Rect2i>(3);
        for (var btn : List.of(routingTab, filterTab, deviceTab)) {
            if (btn != null && btn.visible) {
                areas.add(new Rect2i(btn.getX(), btn.getY(), btn.getWidth(), btn.getHeight()));
            }
        }
        return areas;
    }

    @Override protected boolean hasClickedOutside(double mx, double my, int x, int y) {
        for (var r : viewerExclusionAreas()) {
            if (mx >= r.getX() && mx < r.getX() + r.getWidth() && my >= r.getY() && my < r.getY() + r.getHeight()) return false;
        }
        return super.hasClickedOutside(mx, my, x, y);
    }

    @Override protected void init() {
        super.init();
        leftPos = Math.max(23, leftPos);
        syncDraftFromMenu();

        routingTab = addRenderableWidget(DarkButton.icon(UiIcon.EXCHANGE,
                title, tr("tab_routing_hint"),
                leftPos - 22, topPos + 18, 24, 22, b -> { activeTab = TAB_ROUTING; refreshWidgets(); }));
        filterTab = addRenderableWidget(DarkButton.icon(UiIcon.LIQUID,
                tr("tab_filter"), tr("tab_filter_hint"),
                leftPos - 22, topPos + 42, 24, 22, b -> { activeTab = TAB_FILTER; rebuildChoices(); }));
        deviceTab = DeviceGeneralPanel.createSettingsTab(this::addRenderableWidget, leftPos, topPos, 2, ACCENT,
                () -> { activeTab = TAB_DEVICE; refreshWidgets(); });

        devicePanel = new DeviceGeneralPanel(font, this::addRenderableWidget, leftPos + 8, topPos + 20, W - 16, ACCENT, title,
                menu::securityMode, menu::canManageSecurity, () -> true,
                forward -> {
                    if (minecraft != null && minecraft.gameMode != null) {
                        minecraft.gameMode.handleInventoryButtonClick(menu.containerId,
                                forward ? PipeValveMenu.CYCLE_SECURITY : PipeValveMenu.CYCLE_SECURITY_BACK);
                    }
                },
                menu::customName,
                this::sendConfig,
                null, null);

        // --- Tab 0: Routing ---
        directionBtn = addRenderableWidget(DarkButton.labelIcon(UiIcon.EXCHANGE,
                tr("direction", tr("direction." + draftDirection.key())), tr("direction_hint"),
                leftPos + 8, topPos + 44, 152, 18, b -> {
                    draftDirection = draftDirection.next();
                    sendConfig(menu.customName());
                }));
        directionBtn.setAccent(ACCENT);

        reverseBtn = addRenderableWidget(DarkButton.labelIcon(UiIcon.LOOP,
                tr("reverse"), tr("reverse_hint"),
                leftPos + 164, topPos + 44, 64, 18, b -> {
                    if (minecraft != null && minecraft.gameMode != null) {
                        minecraft.gameMode.handleInventoryButtonClick(menu.containerId, PipeValveMenu.REVERSE_DIRECTION);
                    }
                }));
        reverseBtn.setAccent(ACCENT);

        gateBtn = addRenderableWidget(DarkButton.labelIcon(UiIcon.REDSTONE,
                tr("gate", tr("gate." + draftGate.key())), tr("gate_hint"),
                leftPos + 8, topPos + 68, W - 16, 18, b -> {
                    draftGate = draftGate.next();
                    sendConfig(menu.customName());
                }));
        gateBtn.setAccent(ACCENT);

        rateBox = addRenderableWidget(new EditBox(font, leftPos + 8, topPos + 106, 142, 16, tr("rate_limit")));
        rateBox.setMaxLength(7);
        rateBox.setFilter(s -> s.matches("[0-9]*"));
        rateBox.setTextColor(TEXT);
        rateBox.setValue(Integer.toString(menu.rateLimit()));
        rateBox.setResponder(v -> { if (!updating) dirty = true; });

        ratePresetBtn = addRenderableWidget(DarkButton.labelIcon(UiIcon.LIQUID, tr("preset"), tr("rate_preset_hint"),
                leftPos + 154, topPos + 105, 74, 18, b -> cyclePreset()));
        ratePresetBtn.setAccent(ACCENT);

        applyBtn = addRenderableWidget(DarkButton.labelIcon(UiIcon.CONFIRM, tr("apply"), tr("apply_hint"),
                leftPos + 154, topPos + 168, 74, 18, b -> sendConfig(menu.customName())));
        applyBtn.setAccent(ACCENT);

        // --- Tab 1: Resource Filter ---
        filterModeBtn = addRenderableWidget(DarkButton.labelIcon(UiIcon.LIQUID,
                tr(draftWhitelist ? "filter_whitelist" : "filter_blacklist"), tr("filter_mode_hint"),
                leftPos + 8, topPos + 22, 108, 18, b -> {
                    draftWhitelist = !draftWhitelist;
                    sendConfig(menu.customName());
                }));
        filterModeBtn.setAccent(ACCENT);

        clearFilterBtn = addRenderableWidget(DarkButton.icon(UiIcon.CLEAR,
                tr("filter_clear"), tr("filter_clear_hint"),
                leftPos + 210, topPos + 22, 18, 18, b -> {
                    draftFilter = List.of();
                    sendConfig(menu.customName());
                }));
        clearFilterBtn.setAccent(ACCENT);

        filterChips.clear();
        for (int i = 0; i < PipeValveBlockEntity.MAX_FILTER_ENTRIES; i++) {
            int idx = i;
            int col = i % 4;
            int row = i / 4;
            filterChips.add(addRenderableWidget(new FilterChipButton(Button.builder(Component.empty(), b -> removeFilterIndex(idx))
                    .bounds(leftPos + 8 + col * 55, topPos + 44 + row * 19, 53, 17))));
        }

        String query = resourceBox == null ? "" : resourceBox.getValue();
        resourceBox = addRenderableWidget(new EditBox(font, leftPos + 26, topPos + 90, 160, 12, tr("filter_search")));
        resourceBox.setMaxLength(CellPartitionData.MAX_ID_LENGTH);
        resourceBox.setBordered(false);
        resourceBox.setTextColor(TEXT);
        resourceBox.setHint(tr("filter_search").copy().withStyle(s -> s.withColor(MUTED & 0xffffff)));
        resourceBox.setValue(query);
        resourceBox.setResponder(v -> {
            scroll.reset();
            rebuildChoices();
        });

        addIdBtn = addRenderableWidget(DarkButton.icon(UiIcon.CONFIRM,
                tr("filter_add_id"), tr("filter_add_id_hint"),
                leftPos + 210, topPos + 86, 18, 18, b -> addTypedFilterId()));
        addIdBtn.setAccent(ACCENT);

        pickerRows.clear();
        for (int i = 0; i < LIST_ROWS; i++) {
            int idx = i;
            pickerRows.add(addRenderableWidget(new ResourceRowButton(Button.builder(Component.empty(), b -> toggleChoiceRow(idx))
                    .bounds(leftPos + LIST_X, topPos + LIST_Y + i * ROW_H, W - 24, ROW_H - 1))));
        }
        bar.setBounds(leftPos + W - 13, topPos + LIST_Y, 5, LIST_ROWS * ROW_H - 1);

        rebuildChoices();
    }

    @Override protected void setInitialFocus() {}

    private void syncDraftFromMenu() {
        draftGate = menu.gateMode();
        draftDirection = menu.directionMode();
        draftWhitelist = menu.filterWhitelist();
        draftFilter = menu.filterIds();
        lastServerGate = draftGate;
        lastServerDirection = draftDirection;
        lastServerRate = menu.rateLimit();
        lastServerWhitelist = draftWhitelist;
        lastServerFilter = draftFilter;
    }

    private void removeFilterIndex(int idx) {
        if (idx < 0 || idx >= draftFilter.size()) return;
        var next = new ArrayList<>(draftFilter);
        next.remove(idx);
        draftFilter = List.copyOf(next);
        sendConfig(menu.customName());
    }

    private void toggleIdentifier(Identifier id) {
        if (id == null || id.toString().length() > CellPartitionData.MAX_ID_LENGTH) return;
        var next = new ArrayList<>(draftFilter);
        if (next.contains(id)) {
            next.remove(id);
        } else {
            if (next.size() >= PipeValveBlockEntity.MAX_FILTER_ENTRIES) return;
            next.add(id);
        }
        draftFilter = List.copyOf(next);
        sendConfig(menu.customName());
    }

    private void toggleChoiceRow(int rowIndex) {
        int index = scroll.offset() + rowIndex;
        if (index < 0 || index >= pickerItems.size()) return;
        toggleIdentifier(pickerItems.get(index).id());
    }

    private void addTypedFilterId() {
        if (resourceBox == null) return;
        String raw = resourceBox.getValue().strip().toLowerCase(Locale.ROOT);
        if (raw.isEmpty()) return;
        Identifier parsed = Identifier.tryParse(raw.contains(":") ? raw : "minecraft:" + raw);
        if (parsed != null) {
            toggleIdentifier(parsed);
            resourceBox.setValue("");
        }
    }

    private void cyclePreset() {
        int cur = parseRate();
        int next = RATE_PRESETS[0];
        for (int p : RATE_PRESETS) {
            if (p > cur) { next = p; break; }
        }
        updating = true;
        rateBox.setValue(Integer.toString(next));
        updating = false;
        sendConfig(menu.customName());
    }

    private int parseRate() {
        if (rateBox == null) return 0;
        String raw = rateBox.getValue().strip();
        if (raw.isEmpty()) return 0;
        try { return (int) Math.clamp(Long.parseLong(raw), 0L, PipeValveBlockEntity.MAX_RATE_LIMIT); }
        catch (NumberFormatException ignored) { return 0; }
    }

    private void sendConfig(String nextName) {
        int rate = parseRate();
        dirty = false;
        ClientPacketDistributor.sendToServer(new PipeValvePayload.Configure(
                menu.containerId, draftGate, draftDirection, rate, draftWhitelist, draftFilter, nextName));
        refreshWidgets();
    }

    private static String readableLabel(Identifier id) {
        if (BuiltInRegistries.FLUID.containsKey(id)) {
            Fluid fluid = BuiltInRegistries.FLUID.getValue(id);
            if (fluid != Fluids.EMPTY) {
                return FluidResource.of(fluid).getHoverName().getString();
            }
        }
        if (BuiltInRegistries.ITEM.containsKey(id)) {
            Item item = BuiltInRegistries.ITEM.getValue(id);
            if (item != Items.AIR) {
                return new ItemStack(item).getHoverName().getString();
            }
        }
        String path = id.getPath();
        return path.isEmpty() ? id.toString() : path;
    }

    private static ItemStack itemIconFor(Identifier id) {
        if (BuiltInRegistries.ITEM.containsKey(id)) {
            Item item = BuiltInRegistries.ITEM.getValue(id);
            if (item != Items.AIR) return new ItemStack(item);
        }
        return ItemStack.EMPTY;
    }

    private void rebuildChoices() {
        var all = new LinkedHashMap<Identifier, ResourceChoice>();
        String query = resourceBox == null ? "" : resourceBox.getValue().strip().toLowerCase(Locale.ROOT);
        for (Fluid fluid : BuiltInRegistries.FLUID) {
            if (fluid == Fluids.EMPTY || !fluid.isSource(fluid.defaultFluidState())) continue;
            Identifier id = BuiltInRegistries.FLUID.getKey(fluid);
            if (id != null && id.toString().length() <= CellPartitionData.MAX_ID_LENGTH) {
                all.putIfAbsent(id, new ResourceChoice(id, FluidResource.of(fluid).getHoverName().getString(), true, ItemStack.EMPTY));
            }
        }
        var catalogue = ClientChemistry.current();
        if (catalogue != null) {
            for (var def : catalogue.substances()) {
                if (ReservedSubstances.reserved(def.id())) continue;
                if (def.phases().contains(Phase.GAS) || def.phases().contains(Phase.LIQUID)) {
                    Identifier id = Identifier.tryParse(def.id().toString());
                    if (id != null && id.toString().length() <= CellPartitionData.MAX_ID_LENGTH) {
                        all.putIfAbsent(id, new ResourceChoice(id,
                                SubstanceNames.substance(def.id().toString(),
                                        def.phases().contains(Phase.GAS) ? "gas" : "liquid", true).getString(),
                                false, ItemStack.EMPTY));
                    }
                }
            }
        }
        // Always offer items currently in the player's inventory for 1-click Item Pipe valve filtering.
        if (minecraft != null && minecraft.player != null) {
            var inv = minecraft.player.getInventory();
            for (int i = 0; i < inv.getContainerSize(); i++) {
                ItemStack st = inv.getItem(i);
                if (st.isEmpty()) continue;
                Identifier id = BuiltInRegistries.ITEM.getKey(st.getItem());
                if (id != null && id.toString().length() <= CellPartitionData.MAX_ID_LENGTH) {
                    all.putIfAbsent(id, new ResourceChoice(id, st.getHoverName().getString(), false, st.copyWithCount(1)));
                }
            }
        }
        // When searching with 2+ characters, also match registered items (bounded to 64 matches for smooth typing).
        if (query.length() >= 2) {
            int addedItems = 0;
            for (Item item : BuiltInRegistries.ITEM) {
                if (item == Items.AIR) continue;
                Identifier id = BuiltInRegistries.ITEM.getKey(item);
                if (id == null || id.toString().length() > CellPartitionData.MAX_ID_LENGTH || all.containsKey(id)) continue;
                String idStr = id.toString().toLowerCase(Locale.ROOT);
                String name = new ItemStack(item).getHoverName().getString();
                if (idStr.contains(query) || name.toLowerCase(Locale.ROOT).contains(query)) {
                    all.put(id, new ResourceChoice(id, name, false, new ItemStack(item)));
                    if (++addedItems >= 64) break;
                }
            }
        }
        for (Identifier id : draftFilter) {
            all.putIfAbsent(id, new ResourceChoice(id, readableLabel(id), BuiltInRegistries.FLUID.containsKey(id), itemIconFor(id)));
        }

        pickerItems = all.values().stream()
                .filter(c -> query.isEmpty()
                        || c.id().toString().toLowerCase(Locale.ROOT).contains(query)
                        || c.displayLabel().toLowerCase(Locale.ROOT).contains(query))
                .sorted((a, b) -> {
                    boolean aSel = draftFilter.contains(a.id());
                    boolean bSel = draftFilter.contains(b.id());
                    if (aSel != bSel) return aSel ? -1 : 1;
                    return a.displayLabel().compareToIgnoreCase(b.displayLabel());
                })
                .toList();
        scroll.setSize(pickerItems.size());
        refreshWidgets();
    }

    private void refreshWidgets() {
        if (gateBtn == null) return;
        routingTab.setAccent(ACCENT);
        routingTab.setSelected(activeTab == TAB_ROUTING);
        filterTab.setAccent(ACCENT);
        filterTab.setSelected(activeTab == TAB_FILTER);
        deviceTab.setAccent(ACCENT);
        deviceTab.setSelected(activeTab == TAB_DEVICE);

        boolean serverChanged = menu.gateMode() != lastServerGate
                || menu.directionMode() != lastServerDirection
                || menu.rateLimit() != lastServerRate
                || menu.filterWhitelist() != lastServerWhitelist
                || !menu.filterIds().equals(lastServerFilter);
        if (!dirty && serverChanged) {
            boolean filterChanged = !menu.filterIds().equals(lastServerFilter);
            syncDraftFromMenu();
            updating = true;
            rateBox.setValue(Integer.toString(lastServerRate));
            updating = false;
            if (filterChanged && activeTab == TAB_FILTER) {
                rebuildChoices();
                return;
            }
        }

        boolean routing = activeTab == TAB_ROUTING;
        boolean filter = activeTab == TAB_FILTER;
        boolean device = activeTab == TAB_DEVICE;

        directionBtn.visible = directionBtn.active = routing;
        reverseBtn.visible = routing;
        reverseBtn.active = routing && draftDirection == DirectionMode.ONE_WAY;
        gateBtn.visible = gateBtn.active = routing;
        rateBox.visible = rateBox.active = routing;
        ratePresetBtn.visible = ratePresetBtn.active = routing;
        applyBtn.visible = applyBtn.active = routing;
        if (!routing) TextInputFocus.blur(this, rateBox);

        directionBtn.setMessage(tr("direction", tr("direction." + draftDirection.key())));
        directionBtn.setSelected(draftDirection == DirectionMode.ONE_WAY);
        gateBtn.setMessage(tr("gate", tr("gate." + draftGate.key())));
        gateBtn.setSelected(draftGate != GateMode.ALWAYS_OPEN);

        int rate = parseRate();
        ratePresetBtn.setMessage(rate == 0 ? tr("unlimited") : Component.literal(Quantities.compact(rate) + "/t"));

        filterModeBtn.visible = filterModeBtn.active = filter;
        filterModeBtn.setMessage(tr(draftWhitelist ? "filter_whitelist" : "filter_blacklist"));
        filterModeBtn.setSelected(draftWhitelist);
        clearFilterBtn.visible = filter;
        clearFilterBtn.active = filter && !draftFilter.isEmpty();
        resourceBox.visible = resourceBox.active = filter;
        addIdBtn.visible = filter;
        String typed = resourceBox.getValue().strip();
        addIdBtn.active = filter && !typed.isEmpty() && Identifier.tryParse(typed.contains(":") ? typed : "minecraft:" + typed) != null;
        if (!filter) TextInputFocus.blur(this, resourceBox);

        for (int i = 0; i < filterChips.size(); i++) {
            var chip = filterChips.get(i);
            chip.id = i < draftFilter.size() ? draftFilter.get(i) : null;
            chip.label = chip.id == null ? "" : readableLabel(chip.id);
            chip.visible = filter;
            chip.active = filter && chip.id != null;
            if (filter && chip.id != null) {
                chip.setTooltip(Tooltip.create(Component.literal(chip.label + "\n" + chip.id)
                        .append("\n").append(tr("filter_click_remove"))));
            } else {
                chip.setTooltip(null);
            }
        }

        for (int i = 0; i < pickerRows.size(); i++) {
            var row = pickerRows.get(i);
            int idx = scroll.offset() + i;
            row.choice = idx < pickerItems.size() ? pickerItems.get(idx) : null;
            row.visible = filter && !pickerItems.isEmpty();
            row.active = filter && row.choice != null;
            row.selected = row.choice != null && draftFilter.contains(row.choice.id());
            if (row.visible && row.choice != null) {
                row.setTooltip(Tooltip.create(Component.literal(row.choice.displayLabel() + "\n" + row.choice.id())
                        .append("\n").append(tr(row.selected ? "filter_click_remove" : "filter_click_add"))));
            } else {
                row.setTooltip(null);
            }
        }

        if (devicePanel != null) devicePanel.refresh(device, ACCENT);
    }

    @Override protected void containerTick() {
        super.containerTick();
        refreshWidgets();
    }

    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (activeTab == TAB_FILTER && x >= leftPos + LIST_X && x < leftPos + W - 6
                && y >= topPos + LIST_Y && y < topPos + LIST_Y + LIST_ROWS * ROW_H) {
            scroll.wheel(dy);
            refreshWidgets();
            return true;
        }
        return super.mouseScrolled(x, y, dx, dy);
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (activeTab == TAB_FILTER && TextInputFocus.clickSearchInset(this, resourceBox, event, leftPos + 8, topPos + 86, 198, 18)) {
            return true;
        }
        if (activeTab == TAB_DEVICE && devicePanel != null && devicePanel.handlesClick(this, event)) {
            return true;
        }
        TextInputFocus.beforeMouseClick(this, event);
        if (activeTab == TAB_FILTER && bar.mouseClicked(event.x(), event.y(), event.button())) {
            refreshWidgets();
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (activeTab == TAB_FILTER && bar.mouseDragged(event.x(), event.y())) {
            refreshWidgets();
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override public boolean mouseReleased(MouseButtonEvent event) {
        boolean changed = bar.mouseReleased();
        return super.mouseReleased(event) || changed;
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if (devicePanel != null && devicePanel.handlesKey(event)) return true;
        if (event.isEscape()) { onClose(); return true; }
        if (activeTab == TAB_ROUTING && rateBox != null && rateBox.isFocused()) {
            if (event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER) {
                sendConfig(menu.customName());
                TextInputFocus.blur(this, rateBox);
                return true;
            }
            if (rateBox.keyPressed(event)) return true;
            if (event.key() != GLFW.GLFW_KEY_TAB) return true;
        } else if (activeTab == TAB_FILTER && resourceBox != null && resourceBox.canConsumeInput()) {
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
        if (devicePanel != null && devicePanel.handlesChar(event)) return true;
        if (activeTab == TAB_FILTER && resourceBox != null && resourceBox.isFocused()) {
            return resourceBox.charTyped(event);
        }
        return super.charTyped(event);
    }

    @Override public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float partial) {
        super.extractBackground(g, mx, my, partial);
        ScreenChrome.panel(g, leftPos, topPos, W, H);
        g.fill(leftPos + 8, topPos + 17, leftPos + W - 8, topPos + 18, BORDER);
        g.fill(leftPos + 8, topPos + 17, leftPos + 56, topPos + 18, ACCENT);
        if (activeTab == TAB_DEVICE) {
            if (devicePanel != null) devicePanel.extractBackground(g);
            return;
        }
        if (activeTab == TAB_FILTER) {
            ScreenChrome.inset(g, leftPos + 8, topPos + 86, 198, 18);
            ScreenChrome.icon(g, UiIcon.SEARCH, leftPos + 9, topPos + 87, MUTED);
            bar.extractRenderState(g);
            return;
        }
        ScreenChrome.inset(g, leftPos + 8, topPos + 21, W - 16, 16);
    }

    @Override protected void extractLabels(GuiGraphicsExtractor g, int mx, int my) {
        DeviceGeneralPanel.drawTitle(g, font, menu.customName(), title, W - 16);
        if (activeTab == TAB_DEVICE) {
            if (devicePanel != null) devicePanel.extractLabels(g, leftPos, topPos);
            return;
        }
        if (activeTab == TAB_FILTER) {
            String countStr = tr("filter_count", draftFilter.size(), PipeValveBlockEntity.MAX_FILTER_ENTRIES).getString();
            ScreenChrome.text(g, font, countStr, 120, 27, 86, draftFilter.isEmpty() ? MUTED : TEXT);
            if (pickerItems.isEmpty()) {
                ScreenChrome.text(g, font, tr("filter_no_matches").getString(), 14, 122, 200, MUTED);
            }
            return;
        }

        boolean open = menu.isOpen();
        ScreenChrome.icon(g, open ? UiIcon.STATUS_WORKING : UiIcon.STATUS_BLOCKED, 9, 21, -1);
        String flowSummary = menu.directionMode() == DirectionMode.ONE_WAY
                ? tr("flow_endpoints", dirLabel(menu.facing().getOpposite()), dirLabel(menu.facing())).getString()
                : tr("direction.bidirectional").getString();
        String stateText = tr(open ? "state_open" : "state_closed").getString()
                + " · " + tr(menu.redstonePowered() ? "rs_high" : "rs_low").getString()
                + " · " + flowSummary;
        ScreenChrome.text(g, font, stateText, 27, 25, W - 40, open ? ACCENT : WARNING);

        ScreenChrome.text(g, font, tr("rate_limit").getString(), 8, 95, W - 16, MUTED);
        ScreenChrome.text(g, font, tr("footer_hint").getString(), 8, 172, 140, MUTED);
    }

    private final class FilterChipButton extends Button {
        private @Nullable Identifier id;
        private String label = "";

        private FilterChipButton(Builder builder) { super(builder); }

        @Override protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float partial) {
            ScreenChrome.inset(g, getX(), getY(), getWidth(), getHeight());
            if (id != null) {
                int color = PressurizedCanisterVisuals.fluidColor(id);
                g.fill(getX() + 2, getY() + 2, getX() + 5, getY() + getHeight() - 2, color);
                ScreenChrome.text(g, font, label, getX() + 7, getY() + 5, getWidth() - 9, TEXT);
                if (isHoveredOrFocused()) {
                    g.fill(getX() + 1, getY() + getHeight() - 2, getX() + getWidth() - 1, getY() + getHeight() - 1, WARNING);
                }
            }
        }
    }

    private final class ResourceRowButton extends Button {
        private @Nullable ResourceChoice choice;
        private boolean selected;

        private ResourceRowButton(Builder builder) { super(builder); }

        @Override protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float partial) {
            ScreenChrome.raised(g, getX(), getY(), getWidth(), getHeight(), selected || isHoveredOrFocused(), active);
            if (choice != null) {
                if (!choice.itemIcon().isEmpty()) {
                    g.item(choice.itemIcon(), getX() + 2, getY() + 1);
                    String text = choice.displayLabel() + "  (" + choice.id() + ")";
                    ScreenChrome.text(g, font, text, getX() + 20, getY() + 5, getWidth() - 24, selected ? ACCENT : TEXT);
                } else {
                    int color = PressurizedCanisterVisuals.fluidColor(choice.id());
                    g.fill(getX() + 3, getY() + 3, getX() + 7, getY() + getHeight() - 3, color);
                    String text = choice.displayLabel() + "  (" + choice.id() + ")";
                    ScreenChrome.text(g, font, text, getX() + 10, getY() + 5, getWidth() - 14, selected ? ACCENT : TEXT);
                }
            }
        }
    }
}
