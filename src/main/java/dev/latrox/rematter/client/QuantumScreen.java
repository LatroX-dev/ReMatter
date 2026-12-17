package dev.latrox.rematter.client;

import static dev.latrox.rematter.client.UiPalette.*;

import dev.latrox.rematter.client.ui.DarkButton;
import dev.latrox.rematter.content.QuantumConnectorBlock.Mode;
import dev.latrox.rematter.content.QuantumTelemetry.Network;
import dev.latrox.rematter.energy.QuantumMenu;
import dev.latrox.rematter.network.QuantumFeedback;
import dev.latrox.rematter.network.QuantumPayload;
import dev.latrox.rematter.network.QuantumPayload.Action;
import dev.latrox.rematter.network.QuantumPayload.Operation;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.BooleanSupplier;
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
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import org.anti_ad.mc.ipn.api.IPNIgnore;
import org.anti_ad.mc.ipn.api.IPNPlayerSideOnly;
import org.jspecify.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/** The controller and connector share the same fixed frame, device settings and network identity strip. */
@IPNIgnore
@IPNPlayerSideOnly
public final class QuantumScreen extends AbstractContainerScreen<QuantumMenu> {
    private static final int W = 320, H = 236;
    static final int SKY = tint(BLUE, .42f), IN = PORT_ENERGY_INPUT, OUT = tint(PORT_ENERGY_OUTPUT, .35f);
    private static final int ROWS = 3;

    enum Tab {
        OVERVIEW(UiIcon.MONITOR), TRANSFER(UiIcon.EXCHANGE), NETWORK(UiIcon.WIRELESS),
        CHARGING(UiIcon.ENERGY), STATISTICS(UiIcon.STATISTICS), ANCHOR(UiIcon.LOCATE), SETTINGS(UiIcon.SETTINGS);
        final UiIcon icon;
        Tab(UiIcon icon) { this.icon = icon; }
        String id() { return name().toLowerCase(Locale.ROOT); }
    }

    private enum Section {
        GENERAL(UiIcon.GENERAL), ACCESS(UiIcon.ACCESS);
        final UiIcon icon;
        Section(UiIcon icon) { this.icon = icon; }
        String id() { return name().toLowerCase(Locale.ROOT); }
        Component label() { return Component.translatable("screen.rematter.settings.section." + id()); }
    }

    enum View { PAGE, PICKER, COLOR, REMOVE, REMOTE, DEVICES, BATCH }

    private Tab tab;
    private View view = View.PAGE;
    final QuantumNetworkEditor editor = new QuantumNetworkEditor(this);
    private final QuantumNetworkPanel networks = new QuantumNetworkPanel(this);
    private final QuantumChargingPanel charging = new QuantumChargingPanel(this);
    private final QuantumDeviceBrowser browser = new QuantumDeviceBrowser(this);
    private final QuantumRemotePanel remote = new QuantumRemotePanel(this);
    private final QuantumStatisticsPanel statistics = new QuantumStatisticsPanel(this);
    private final QuantumAnchorPanel anchor = new QuantumAnchorPanel(this);
    private @Nullable UUID viewed;
    private @Nullable QuantumFeedback feedback;
    private int feedbackTicks;
    private int window, requestedPage = -1;
    private Section section = Section.GENERAL;
    private final EnumMap<Tab, DarkButton> tabs = new EnumMap<>(Tab.class);
    private final EnumMap<Section, DarkButton> sections = new EnumMap<>(Section.class);
    private DeviceGeneralPanel generalPanel;
    private DeviceAccessPanel accessPanel;
    private EditBox limitBox;
    private int page;
    private boolean custom, limitDirty;
    private final List<Control> controls = new ArrayList<>();
    private final Control[] choices = new Control[ROWS];
    private DarkButton decrease, increase, previous, next, confirmLimit, disconnect;
    GuiGraphicsExtractor g;

    public QuantumScreen(QuantumMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, Component.translatable(menu.controller()
                ? "block.rematter.quantum_energy_controller" : "block.rematter.quantum_energy_connector"), W, H);
        tab = menu.controller() ? Tab.OVERVIEW : Tab.TRANSFER;
    }

    static Component tr(String key, Object... args) {
        return Component.translatable("screen.rematter.quantum." + key, args);
    }

    void send(Operation operation, int value, int option, String name, @Nullable UUID network) {
        if (menu.manager() || operation == Operation.VIEW || operation == Operation.HISTORY
                || operation == Operation.WINDOW || operation == Operation.NETWORK_WINDOW) {
            ClientPacketDistributor.sendToServer(
                    new Action(menu.containerId, menu.position(), operation, value, option, name, network));
        }
    }

    private void send(Operation op, int value) { send(op, value, 0, "", null); }

    boolean on(Tab expected) { return view == View.PAGE && expected == tab; }
    static boolean managesNetwork(@Nullable QuantumPayload state) {
        return state != null && state.manager() && state.network() != null && state.host().canConfigure();
    }
    boolean showing(View expected) { return view == expected; }
    void show(View next) {
        TextInputFocus.blurAny(this);
        view = next;
        refresh();
    }

    void select(Tab nextTab) {
        if (nextTab == tab && view == View.PAGE && !editor.creating()) return;
        TextInputFocus.blurAny(this);
        if (browser.active()) browser.close();
        if (tab == Tab.ANCHOR) hoveredSlot = null;
        if (!menu.controller() && (nextTab == Tab.NETWORK || tab == Tab.NETWORK)) {
            send(Operation.BROWSE, nextTab == Tab.NETWORK ? 1 : 0);
        }
        if ((nextTab == Tab.STATISTICS) != (tab == Tab.STATISTICS)) {
            send(Operation.HISTORY, nextTab == Tab.STATISTICS ? 1 : 0);
        }
        requestedPage = -1;
        page = window / ROWS;
        tab = nextTab;
        section = Section.GENERAL;
        view = View.PAGE;
        editor.reset();
        limitDirty = false;
        refresh();
    }

    void pick(QuantumNetworkPanel.Purpose purpose) {
        networks.pick(purpose);
    }

    void target(Network network) {
        remote.target(network);
        show(View.REMOTE);
    }

    UUID target() { return remote.target(); }

    @Override protected void init() {
        super.init();
        leftPos = Math.max(22, leftPos);
        tabs.clear();
        sections.clear();
        controls.clear();
        var functions = menu.controller() ? new Tab[]{Tab.OVERVIEW, Tab.NETWORK, Tab.CHARGING, Tab.STATISTICS}
                : new Tab[]{Tab.TRANSFER, Tab.NETWORK};
        for (Tab entry : functions) {
            var hint = tr(!menu.controller() && entry == Tab.NETWORK ? "choose_hint" : entry.id() + "_hint");
            var button = addRenderableWidget(DarkButton.icon(entry.icon, tr(entry.id()), hint,
                    leftPos - 22, topPos + 18 + 24 * tabs.size(), 24, 22, b -> select(entry)));
            button.setAccent(BLUE);
            tabs.put(entry, button);
        }
        var anchorTab = addRenderableWidget(DarkButton.icon(Tab.ANCHOR.icon,
                Component.translatable("screen.rematter.ui.tab_anchor"),
                Component.translatable("screen.rematter.ui.tab_anchor_hint"),
                leftPos - 22, topPos + 18 + 24 * tabs.size(), 24, 22, b -> select(Tab.ANCHOR)));
        anchorTab.setAccent(BLUE);
        tabs.put(Tab.ANCHOR, anchorTab);
        tabs.put(Tab.SETTINGS, DeviceGeneralPanel.createSettingsTab(this::addRenderableWidget,
                leftPos, topPos, tabs.size(), BLUE, () -> select(Tab.SETTINGS)));
        for (Section sec : Section.values()) {
            sections.put(sec, DeviceGeneralPanel.createSubTab(this::addRenderableWidget, sec.icon,
                    sec.label(), Component.translatable("screen.rematter.settings.section_hint." + sec.id()),
                    leftPos + 8 + 24 * sections.size(), topPos + 20, BLUE, () -> { section = sec; refresh(); }));
        }
        generalPanel = new DeviceGeneralPanel(font, this::addRenderableWidget, leftPos + 8, topPos + 40, W - 16,
                BLUE, title, menu::securityMode, menu::manager, menu::manager,
                forward -> send(Operation.SECURITY, forward ? 1 : -1),
                menu::customName, clean -> send(Operation.RENAME, 0, 0, clean, null), null, null)
                .withServerSyncVersion(menu::syncVersion);
        accessPanel = new DeviceAccessPanel(font, this::addRenderableWidget, leftPos + 8, topPos + 40, W - 16,
                BLUE, menu::manager, menu::redstoneMode, forward -> send(Operation.REDSTONE, forward ? 1 : -1),
                null, null, null);
        int x = menu.controller() ? 204 : 267, y = menu.controller() ? 147 : 205;
        previous = tool(UiIcon.PREVIOUS, x, y, "previous", () -> changePage(-1));
        next = tool(UiIcon.NEXT, x + 23, y, "next", () -> changePage(1));
        editor.init(networks);
        networks.init();
        if (menu.controller()) initController();
        else initConnector();
        refresh();
    }

    private void initController() {
        remote.init();
        charging.init();
        browser.init();
        for (int i = 0; i < ROWS; ++i) {
            final int row = i;
            Control entry = hit(() -> on(Tab.OVERVIEW) && listedLink(row) != null,
                    9, 166 + i * 20, 302, 20, "remote", null, () -> remote.edit(listedLink(row)));
            entry.enabled = () -> managesNetwork(menu.state()) && listedLink(row).remote() != null;
        }
    }

    private QuantumPayload.@Nullable Link listedLink(int row) {
        var state = menu.state();
        int i = page * ROWS + row - window;
        return state != null && i >= 0 && i < state.links().size() ? state.links().get(i) : null;
    }

    private void initConnector() {
        limitBox = input(limitBox, 133, 194, 118, "limit", 10);
        limitBox.setFilter(v -> v.matches("[0-9]*"));
        limitBox.setResponder(v -> limitDirty = true);
        control(Tab.TRANSFER, 9, 134, 85, 22, "input", "input_hint", () -> send(Operation.MODE, Mode.INPUT.ordinal()));
        control(Tab.TRANSFER, 98, 134, 88, 22, "output", "output_hint", () -> send(Operation.MODE, Mode.OUTPUT.ordinal()));
        control(Tab.TRANSFER, 190, 134, 121, 22, "bidirectional", "bidirectional_hint",
                () -> send(Operation.MODE, Mode.BIDIRECTIONAL.ordinal()));
        control(Tab.TRANSFER, 127, 164, 94, 22, "unlimited", "unlimited_hint", () -> {
            limitDirty = false;
            send(Operation.LIMIT, 0);
            refresh();
        });
        control(Tab.TRANSFER, 225, 164, 86, 22, "custom", "custom_hint", () -> {
            custom = limitDirty = true;
            refresh();
        });
        confirmLimit = tool(UiIcon.CONFIRM, 291, 188, "apply_limit", this::saveLimit);
        decrease = tool(UiIcon.MINUS, 127, 210, "decrease", () -> {});
        increase = tool(UiIcon.PLUS, 291, 210, "increase", () -> {});
        decrease.setStepAction(single -> send(Operation.PRIORITY, single ? -1 : -10));
        increase.setStepAction(single -> send(Operation.PRIORITY, single ? 1 : 10));
        disconnect = tool(UiIcon.NETWORK_OFFLINE, 291, 80, "disconnect",
                () -> send(Operation.SELECT, 0, 0, "", null));
        for (int i = 0; i < ROWS; ++i) {
            final int index = i;
            choices[i] = hit(() -> networks.connecting() && listed(index) != null,
                    9, 103 + i * 32, 302, 29, "network", "choose_hint", () -> {
                var choice = listed(index);
                if (choice != null) send(Operation.SELECT, 0, 0, "", choice.id());
            });
        }
    }

    EditBox input(@Nullable EditBox old, int x, int y, int width, String key, int length) {
        var box = addRenderableWidget(new EditBox(font, leftPos + x, topPos + y, width, 10, tr(key)));
        box.setBordered(false);
        box.setMaxLength(length);
        box.setTextColor(TEXT);
        if (old != null) box.setValue(old.getValue());
        return box;
    }

    DarkButton tool(UiIcon glyph, int x, int y, String key, Runnable action) {
        var button = addRenderableWidget(DarkButton.icon(glyph, tr(key), tr(key + "_hint"),
                leftPos + x, topPos + y, 20, 19, b -> action.run()));
        button.setAccent(SKY);
        return button;
    }

    /** The panel draws each option's live value. A real button handles focus, hover, narration and activation. */
    static final class Control extends Button {
        private final BooleanSupplier shown;
        BooleanSupplier enabled = () -> true;
        boolean readOnlyAction;

        Control(BooleanSupplier shown, Builder builder) { super(builder); this.shown = shown; }
        @Override public void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
            if (isHoveredOrFocused() && active) {
                graphics.fill(getX() + 2, getY() + 1, getX() + getWidth() - 2, getY() + 2, SKY);
            }
        }
        @Override public boolean shouldTakeFocusAfterInteraction() { return visible; }
    }

    Control hit(BooleanSupplier shown, int x, int y, int w, int h, String key, @Nullable String hint, Runnable action) {
        var builder = Button.builder(tr(key), b -> action.run()).bounds(leftPos + x, topPos + y, w, h);
        if (hint != null) builder.tooltip(Tooltip.create(tr(key).copy().append("\n").append(tr(hint))));
        var button = addRenderableWidget(new Control(shown, builder));
        controls.add(button);
        return button;
    }

    Control control(Tab forTab, int x, int y, int w, int h, String key, String hint, Runnable action) {
        return hit(() -> on(forTab), x, y, w, h, key, hint, action);
    }

    private int parsedLimit() {
        try { return Integer.parseInt(limitBox.getValue()); }
        catch (NumberFormatException ignored) { return 0; }
    }

    private void saveLimit() {
        if (!menu.manager() || parsedLimit() <= 0) return;
        send(Operation.LIMIT, parsedLimit());
        TextInputFocus.blur(this, limitBox);
        limitDirty = false;
    }

    private @Nullable Network listed(int i) {
        int index = page * ROWS + i - window;
        var list = menu.networks();
        return index >= 0 && index < list.size() ? list.get(index) : null;
    }

    private int lastPage() {
        int count = on(Tab.OVERVIEW) && menu.state() != null ? menu.state().host().total()
                : networks.connecting() ? menu.networkTotal() : 0;
        return Math.max(0, count - 1) / ROWS;
    }

    private void changePage(int delta) {
        int nextPage = Math.clamp(page + delta, 0, lastPage());
        int size = menu.controller() ? QuantumPayload.MAX_LINKS : QuantumPayload.MAX_NETWORKS;
        int offset = nextPage * ROWS / size * size;
        if (offset != window) {
            requestedPage = nextPage;
            if (!menu.controller()) send(Operation.NETWORK_WINDOW, offset);
            else if (menu.state() != null && menu.state().network() != null) {
                send(Operation.WINDOW, offset, 0, "", menu.state().network().id());
            }
            return;
        }
        requestedPage = -1;
        page = nextPage;
        refresh();
    }

    /** Keep displaying the old page until the server actually supplies the requested window. */
    private void updateWindow(int offset, int size) {
        if (offset == window) return;
        int index = requestedPage * ROWS;
        page = index >= offset && index - offset < size ? requestedPage : offset / ROWS;
        window = offset;
        requestedPage = -1;
    }

    void refresh() {
        var state = menu.state();
        if (menu.controller() && state != null) {
            var id = state.network() == null ? null : state.network().id();
            if (!java.util.Objects.equals(viewed, id)) {
                viewed = id;
                editor.reset();
                browser.reset();
                view = View.PAGE;
                TextInputFocus.blurAny(this);
                page = window = 0;
                requestedPage = -1;
            }
            updateWindow(state.host().offset(), QuantumPayload.MAX_LINKS);
            if (!menu.manager() && view != View.PAGE && !networks.readOnlyPicker() && !browser.active()) view = View.PAGE;
            if (showing(View.REMOVE) && (!managesNetwork(state) || !state.host().removable())) view = View.PAGE;
            if ((showing(View.REMOTE) || networks.pickingTarget()) && !remote.current(state)) view = View.PAGE;
        } else if (!menu.controller()) {
            updateWindow(on(Tab.NETWORK) ? menu.networkOffset() : 0, QuantumPayload.MAX_NETWORKS);
        }
        if (showing(View.COLOR) && !editor.editable(state)) view = View.PAGE;
        anchor.refresh();
        editor.refresh(state);
        networks.refresh(state);
        if (menu.controller()) browser.refresh(state);
        boolean settings = on(Tab.SETTINGS);
        tabs.forEach((key, button) -> button.setSelected(tab == key));
        sections.forEach((key, button) -> {
            button.visible = button.active = settings;
            button.setSelected(key == section);
        });
        generalPanel.refresh(settings && section == Section.GENERAL, BLUE);
        accessPanel.refresh(settings && section == Section.ACCESS, BLUE);
        boolean editable = menu.manager();
        int last = lastPage();
        if (view == View.PAGE) page = Math.min(page, last);
        previous.visible = next.visible = last > 0;
        previous.active = page > 0;
        next.active = page < last;
        for (Control c : controls) {
            c.visible = state != null && c.shown.getAsBoolean();
            c.active = c.visible && (editable || c.readOnlyAction) && c.enabled.getAsBoolean();
        }
        if (menu.controller()) {
            remote.refresh();
        } else {
            if (state != null && (!editable || !limitDirty && !limitBox.isFocused())) {
                custom = state.limit() != 0;
                String value = custom ? Integer.toString(state.limit()) : "";
                if (!limitBox.getValue().equals(value)) limitBox.setValue(value);
                limitDirty = false;
            }
            decrease.visible = increase.visible = tab == Tab.TRANSFER && state != null;
            decrease.active = decrease.visible && editable && state.priority() > -QuantumPayload.MAX_PRIORITY;
            increase.active = increase.visible && editable && state.priority() < QuantumPayload.MAX_PRIORITY;
            limitBox.visible = decrease.visible && custom;
            limitBox.active = limitBox.visible && editable;
            if (!limitBox.active) TextInputFocus.blur(this, limitBox);
            confirmLimit.visible = limitBox.active;
            confirmLimit.active = confirmLimit.visible && parsedLimit() > 0;
            disconnect.visible = disconnect.active = networks.connecting() && editable && state != null && state.bound();
            for (int i = 0; i < choices.length; ++i) {
                var n = listed(i);
                Control choice = choices[i];
                if (choice.visible) {
                    var label = Component.literal(n.name()).append(" · ").append(n.id().toString().substring(0, 8))
                            .append(" · ").append(n.access().label());
                    if (!label.equals(choice.getMessage())) {
                        choice.setMessage(label);
                        choice.setTooltip(Tooltip.create(label.copy().append("\n").append(tr("choose_hint"))));
                    }
                }
            }
        }
    }

    @Override protected void setInitialFocus() {}
    @Override protected void containerTick() {
        super.containerTick();
        if (menu.controller()) browser.tick();
        var update = menu.takeFeedback();
        if (update != null) {
            feedback = update;
            feedbackTicks = update.error() ? 120 : 60;
        } else if (feedbackTicks > 0 && --feedbackTicks == 0) feedback = null;
        refresh();
    }

    public List<Rect2i> viewerExclusionAreas() {
        return tabs.values().stream().map(b -> new Rect2i(b.getX(), b.getY(), b.getWidth(), b.getHeight())).toList();
    }

    @Override protected boolean hasClickedOutside(double mx, double my, int x, int y) {
        return tabs.values().stream().noneMatch(b -> b.isMouseOver(mx, my)) && super.hasClickedOutside(mx, my, x, y);
    }

    @Override public boolean mouseScrolled(double mx, double my, double dx, double dy) {
        if (dy != 0 && mx >= leftPos && mx < leftPos + W && my >= topPos && my < topPos + H
                && (lastPage() > 0 || showing(View.DEVICES) || showing(View.PICKER))) {
            int delta = dy > 0 ? -1 : 1;
            if (showing(View.PICKER)) networks.page(delta);
            else if (showing(View.DEVICES)) browser.page(delta);
            else changePage(delta);
            return true;
        }
        return super.mouseScrolled(mx, my, dx, dy);
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (generalPanel.handlesClick(this, event) || editor.click(event)
                || menu.controller() && (remote.click(event) || browser.click(event))
                || TextInputFocus.clickInset(this, limitBox, event, leftPos + 127, topPos + 189, 161, 17)) return true;
        TextInputFocus.beforeMouseClick(this, event);
        return super.mouseClicked(event, doubleClick);
    }

    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        return editor.colors.drag(event) || super.mouseDragged(event, dx, dy);
    }

    @Override public boolean mouseReleased(MouseButtonEvent event) {
        boolean released = editor.colors.release();
        return super.mouseReleased(event) || released;
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if (generalPanel.handlesKey(event)) return true;
        if (getFocused() instanceof EditBox box && box.isFocused() && box.visible && box.active) {
            if (event.isEscape()) {
                TextInputFocus.blur(this, box);
                if (showing(View.COLOR)) return networks.back();
                if (on(Tab.NETWORK)) editor.escapeField();
                limitDirty = false;
                refresh();
            } else if (event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER) {
                if (showing(View.COLOR)) editor.colors.apply();
                else if (on(Tab.TRANSFER)) saveLimit();
                else if (showing(View.REMOTE)) remote.save();
                else if (browser.active()) browser.enter();
                else editor.save();
            } else box.keyPressed(event);
            return true;
        }
        if (event.isEscape()) {
            if (browser.active()) { browser.back(); return true; }
            if (networks.back() || editor.back()) return true;
            if (showing(View.REMOTE)) { show(View.PAGE); return true; }
        }
        return super.keyPressed(event);
    }

    @Override public boolean charTyped(CharacterEvent event) {
        if (generalPanel.handlesChar(event)) return true;
        return super.charTyped(event);
    }

    @Override public void extractBackground(GuiGraphicsExtractor graphics, int mx, int my, float partial) {
        super.extractBackground(graphics, mx, my, partial);
        refresh();
        g = graphics;
        ScreenChrome.panel(g, leftPos, topPos, W, H);
        if (on(Tab.SETTINGS) && section == Section.GENERAL) generalPanel.extractBackground(g);
        g.pose().pushMatrix();
        g.pose().translate(leftPos, topPos);
        if (feedback == null) DeviceGeneralPanel.drawTitle(g, font, menu.customName(), title, W - 16);
        else {
            int color = feedback.error() ? WARNING : IN;
            icon(feedback.error() ? UiIcon.WARNING : UiIcon.CONFIRM, 9, 1, color);
            text(feedback.message(), 30, 6, W - 39, color);
        }
        line(8, 17, W - 16, BORDER);
        var state = menu.state();
        Network identity = state == null ? null : state.network();
        line(8, 17, 48, identity == null ? BLUE : QuantumNetworkColors.argb(identity.color()));
        if (state != null && view == View.PICKER) networks.drawPicker(state);
        else if (state != null && view == View.COLOR) editor.colors.draw();
        else if (state != null && view == View.REMOVE) editor.drawRemove(state);
        else if (state != null && view == View.REMOTE) remote.draw(state);
        else if (state != null && browser.active()) browser.draw(state);
        else if (on(Tab.ANCHOR)) anchor.draw(mx - leftPos, my - topPos);
        else if (tab == Tab.SETTINGS) {
            text(section.label(), 58, 25, 250, TEXT);
            switch (section) {
                case GENERAL -> generalPanel.extractLabels(g, leftPos, topPos);
                case ACCESS -> accessPanel.extractLabels(g, leftPos, topPos);
            }
        } else {
            icon(editor.creating() ? UiIcon.PLUS : tab.icon, 9, 24, BLUE);
            text(tr(editor.creating() ? "create" : tab.id()), 31, 28, 120, TEXT);
            if (state == null) {
                right(tr("loading"), 306, 28, 116, MUTED);
            } else {
                header(state);
                if (networks.empty()) networks.drawEmpty(state);
                else switch (tab) {
                    case OVERVIEW -> overview(state);
                    case NETWORK -> { if (networks.connecting()) chooseNetwork(state); else editor.draw(state); }
                    case STATISTICS -> statistics.draw(state, mx - leftPos, my - topPos);
                    case CHARGING -> charging.draw(state);
                    case TRANSFER -> connector(state);
                    default -> { }
                }
            }
        }
        g.pose().popMatrix();
        g = null;
    }

    @Override protected void extractLabels(GuiGraphicsExtractor graphics, int mx, int my) {}

    private void header(QuantumPayload state) {
        // A console's redstone setting pauses its own charger. The network keeps transferring power.
        boolean paused = state.paused() && (!menu.controller() || on(Tab.CHARGING) && charging.isSource(state));
        boolean live = state.online() && !paused;
        var status = tr(paused ? "paused" : live ? "online" : "offline");
        int statusWidth = Math.min(92, font.width(status));
        if (!editor.creating() && !networks.empty()) {
            icon(live ? UiIcon.STATUS_WORKING : UiIcon.STATUS_WAITING, 286 - statusWidth, 24, WHITE);
            right(status, 306, 28, statusWidth, live ? IN : WARNING);
        }
        if (!menu.manager()) icon(UiIcon.LOCKED, 173, 24, MUTED);
        inset(9, 47, 302, 29);
        if (editor.creating()) {
            editor.drawHeader();
            return;
        }
        Network n = state.network();
        if (n == null) {
            icon(UiIcon.NETWORK_OFFLINE, 15, 53, MUTED);
            text(tr(state.bound() ? "unavailable" : networks.empty() ? "no_available" : "no_network"), 36, 57, 248, MUTED);
            if (on(Tab.TRANSFER) && state.manager()) icon(UiIcon.EXCHANGE, 289, 53, SKY);
            return;
        }
        int hue = tint(QuantumNetworkColors.argb(n.color()), .42f);
        icon(UiIcon.NETWORK_ONLINE, 15, 53, hue);
        int divider = Math.clamp(font.width(n.name()) + 47, 86, 128);
        text(Component.literal(n.name()), 36, 57, divider - 43, hue);
        g.fill(divider, 54, divider + 1, 69, BORDER);
        icon(SecurityUi.icon(n.access()), divider + 7, 53, MUTED);
        text(n.access().label(), divider + 27, 57, 49, MUTED);
        var summary = menu.controller() ? tr(state.connections() == 1 ? "one_connection" : "connections", state.connections())
                : tr(state.online() ? "connected" : "offline");
        boolean switchable = menu.controller() ? networks.canPick(state) : on(Tab.TRANSFER) && state.manager();
        right(summary, switchable ? 283 : 302, 57, (switchable ? 203 : 222) - divider, TEXT);
        if (switchable) icon(UiIcon.EXCHANGE, 289, 53, SKY);
    }

    private void chooseNetwork(QuantumPayload state) {
        editor.drawPlus(state);
        text(tr("available"), 12, 88, 187, MUTED);
        if (lastPage() > 0) right(tr("page", page + 1, lastPage() + 1), 281, 88, 79, SKY);
        int y = 103;
        for (int i = 0; i < ROWS; i++) {
            var n = listed(i);
            if (n == null) break;
            inset(9, y, 302, 29);
            icon(UiIcon.WIRELESS, 15, y + 6, tint(QuantumNetworkColors.argb(n.color()), .42f));
            text(QuantumNetworkPanel.display(menu.networks(), n), 36, y + 10, 178, TEXT);
            right(n.access().label(), 277, y + 10, 59, MUTED);
            if (state.network() != null && state.network().id().equals(n.id())) icon(UiIcon.CONFIRM, 286, y + 6, IN);
            y += 32;
        }
        icon(UiIcon.INFO, 10, y + 7, MUTED);
        String key = !menu.manager() ? "readonly" : menu.loadingNetworks() ? "loading"
                : menu.networks().isEmpty() ? "no_available" : "available_hint";
        text(tr(key), 31, y + 11, lastPage() > 0 ? 231 : 270, MUTED);
    }

    private void overview(QuantumPayload state) {
        long balance = state.input() - state.output() - state.charging();
        metric(9, UiIcon.LOAD, "input", state.input(), IN);
        metric(86, UiIcon.EJECT, "machines", state.output(), OUT);
        metric(162, UiIcon.ENERGY, "charging_rate", state.charging(), SKY);
        metric(239, UiIcon.STOCK, "surplus", balance, balance < 0 ? OUT : SKY);
        text(tr("storage"), 12, 125, 80, TEXT);
        right(reserve(state.stored(), state.capacity()), 272, 125, 175, MUTED);
        right(percent(state.stored(), state.capacity()), 308, 125, 33, SKY);
        bar(10, 137, 300, state.stored(), state.capacity());
        text(tr("device"), 14, 153, 40, MUTED);
        if (lastPage() > 0) text(tr("page", page + 1, lastPage() + 1), 81, 153, 66, SKY);
        text(tr("mode"), 152, 153, 48, MUTED);
        right(tr("transfer"), 300, 153, 51, MUTED);
        inset(9, 165, 302, 62);
        if (state.links().isEmpty()) text(tr("empty"), 17, 177, 283, MUTED);
        for (int i = 0; i < ROWS; ++i) {
            var link = listedLink(i);
            if (link == null) break;
            int y = 166 + i * 20;
            if (i > 0) line(15, y, 289, BACKGROUND);
            g.item(new ItemStack(BuiltInRegistries.BLOCK.getValue(link.block())), 16, y + 2);
            boolean labeled = !link.connectorName().isEmpty();
            text(deviceName(link), 37, y + (labeled ? 2 : 6), 111, TEXT);
            if (labeled) text(Component.literal(link.connectorName()), 37, y + 11, 111, MUTED);
            int hue = switch (link.mode()) { case INPUT -> IN; case OUTPUT -> OUT; case BIDIRECTIONAL -> SKY; };
            text(tr(link.mode().getSerializedName()), 152, y + 6, 75, hue);
            boolean edit = managesNetwork(state) && link.remote() != null;
            right(rate(Math.abs((long)link.rate()), true), edit ? 285 : 300, y + 6, edit ? 54 : 70, TEXT);
            if (edit) icon(UiIcon.NEXT, 291, y + 2, SKY);
        }
    }

    private void metric(int x, UiIcon glyph, String name, long value, int color) {
        inset(x, 86, 72, 33);
        icon(glyph, x + 3, 94, color);
        text(tr(name), x + 21, 92, 48, MUTED);
        var readout = rate(value, true);
        if (value > 0 && glyph == UiIcon.STOCK) readout = Component.literal("+").append(readout);
        text(readout, x + 21, 104, 48, color);
    }

    private void connector(QuantumPayload state) {
        inset(9, 83, 302, 29);
        if (state.links().isEmpty()) {
            icon(UiIcon.INFO, 16, 89, MUTED);
            text(tr("no_device"), 38, 94, 260, MUTED);
        } else {
            var link = state.links().getFirst();
            g.item(new ItemStack(BuiltInRegistries.BLOCK.getValue(link.block())), 16, 89);
            text(deviceName(link), 38, 94, 139, TEXT);
            right(direction(link, true), 302, 94, 121, SKY);
        }
        text(tr("transfer_mode"), 12, 121, 145, MUTED);
        if (!menu.manager()) right(tr("readonly"), 304, 121, 143, MUTED);
        option(9, 134, 85, 22, UiIcon.LOAD, tr("input"), IN, state.mode() == Mode.INPUT);
        option(98, 134, 88, 22, UiIcon.EJECT, tr("output"), OUT, state.mode() == Mode.OUTPUT);
        option(190, 134, 121, 22, UiIcon.BIDIRECTIONAL, tr("bidirectional"), SKY, state.mode() == Mode.BIDIRECTIONAL);
        label(UiIcon.ENERGY, "limit", 166);
        option(127, 164, 94, 22, UiIcon.LOOP, tr("unlimited"), SKY, !custom);
        option(225, 164, 86, 22, UiIcon.GENERAL, tr("custom"), SKY, custom);
        if (custom) {
            inset(127, 189, 161, 17);
            right(tr("unit"), 282, 194, 27, MUTED);
            if (limitBox.isFocused()) line(128, 204, 159, SKY);
            if (parsedLimit() <= 0) text(tr("range"), 12, 194, 110, WARNING);
        } else text(tr("device_limit"), 133, 194, 173, MUTED);
        label(UiIcon.STAR, "priority", 211);
        inset(150, 210, 138, 19);
        var number = Component.literal(Integer.toString(state.priority()));
        text(number, 150 + (138 - font.width(number)) / 2, 216, 138, TEXT);
    }

    static Component deviceName(QuantumPayload.Link link) {
        return link.deviceName().isEmpty() ? BuiltInRegistries.BLOCK.getValue(link.block()).getName()
                : Component.literal(link.deviceName());
    }

    private static Component direction(QuantumPayload.Link link, boolean compact) {
        if (link.rate() == 0) return tr("waiting");
        return tr(link.rate() > 0 ? "sending" : "receiving", rate(Math.abs((long)link.rate()), compact));
    }

    static Component reserve(long stored, long capacity) {
        return tr("reserve", Quantities.number(stored), Quantities.number(capacity));
    }

    static Component percent(long stored, long capacity) {
        double value = capacity <= 0 ? 0 : (double)stored * 100 / capacity;
        return Component.literal(String.format(Locale.ROOT, "%.1f", value).replaceFirst("\\.0$", "") + "%");
    }

    static Component rate(long value, boolean compact) {
        return tr("rate", compact ? Quantities.compact(value) : Quantities.number(value));
    }

    void checkbox(int x, int y, boolean checked) {
        ScreenChrome.slot(g, x, y);
        // The slot's recessed left edge would otherwise disappear against an inset list.
        g.fill(x, y, x + 1, y + 18, BORDER);
        if (checked) icon(UiIcon.CONFIRM, x + 1, y + 1, IN);
    }

    void label(UiIcon glyph, String key, int y) {
        icon(glyph, 12, y, MUTED);
        text(tr(key), 33, y + 4, 83, TEXT);
    }

    void bar(int x, int y, int w, long stored, long capacity) {
        inset(x, y, w, 10);
        int end = x + 2 + (capacity > 0 ? (int)((w - 4) * ((double)stored / capacity)) : 0);
        g.fill(x + 2, y + 2, end, y + 8, BLUE);
        g.fill(x + 2, y + 2, end, y + 3, SKY);
        for (int i = 1; i < 16; ++i) {
            int dx = x + 2 + i * (w - 4) / 16;
            g.fill(dx, y + 2, dx + 1, y + 8, SEAM);
        }
    }

    void option(int x, int y, int w, int h, UiIcon glyph, Component label, int accent, boolean selected) {
        option(x, y, w, h, glyph, label, accent, selected, menu.manager());
    }

    void option(int x, int y, int w, int h, UiIcon glyph, Component label, int accent, boolean selected, boolean enabled) {
        ScreenChrome.raised(g, x, y, w, h, selected, enabled);
        if (selected) {
            g.fill(x + 2, y + 2, x + w - 2, y + h - 2, mix(PANEL, accent, .18f));
            line(x + 2, y + h - 2, w - 4, accent);
        }
        int width = Math.min(font.width(label), w - 25), left = x + (w - width - 19) / 2;
        icon(glyph, left, y + (h - 16) / 2, selected ? accent : MUTED);
        text(label, left + 19, y + (h - 8) / 2, width, selected ? TEXT : MUTED);
    }

    int widthOf(Component text) { return font.width(text); }
    void hint(Component text, int x, int y, int width) {
        ScreenChrome.twoLines(g, font, text.getString(), x, y, width, MUTED);
    }
    void right(Component label, int x, int y, int width, int color) {
        text(label, x - Math.min(width, font.width(label)), y, width, color);
    }
    void text(Component label, int x, int y, int width, int color) {
        ScreenChrome.text(g, font, label.getString(), x, y, width, color);
    }
    void icon(UiIcon glyph, int x, int y, int color) { ScreenChrome.icon(g, glyph, x, y, color); }
    void line(int x, int y, int width, int color) { g.fill(x, y, x + width, y + 1, color); }
    void inset(int x, int y, int w, int h) { ScreenChrome.inset(g, x, y, w, h); }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mx, int my, float partial) {
        super.extractRenderState(graphics, mx, my, partial);
        var state = menu.state();
        int x = mx - leftPos, y = my - topPos;
        if (x < 9 || x > 311) return;
        if (feedback != null && y >= 1 && y < 17) {
            graphics.setComponentTooltipForNextFrame(font, List.of(feedback.message()), mx, my);
            return;
        }
        if (on(Tab.ANCHOR)) {
            var tooltip = anchor.hint(x, y);
            if (tooltip != null) graphics.setComponentTooltipForNextFrame(font, tooltip, mx, my);
            return;
        }
        if (state == null || view != View.PAGE && view != View.DEVICES || tab == Tab.SETTINGS
                || editor.creating() || networks.empty()) return;
        List<Component> lines = new ArrayList<>();
        if (view == View.DEVICES) {
            browser.hint(lines, x, y);
        } else if (y >= 47 && y < 76 && state.network() != null) {
            lines.add(Component.literal(state.network().name()));
            lines.add(tr("allow_" + state.network().access().getSerializedName()));
            if (menu.controller() && networks.canPick(state)) lines.add(tr("picker_hint"));
            if (on(Tab.TRANSFER) && state.manager()) lines.add(tr("choose_hint"));
        } else if (y >= 24 && y < 40 && !state.manager() && x >= 173 && x < 189) {
            lines.add(tr("readonly"));
        } else if (tab == Tab.STATISTICS) {
            statistics.hint(lines, state, x, y);
        } else if (tab == Tab.OVERVIEW) {
            if (y >= 86 && y < 119) {
                int index = x < 86 ? 0 : x < 162 ? 1 : x < 239 ? 2 : 3;
                long[] rates = {state.input(), state.output(), state.charging(),
                        state.input() - state.output() - state.charging()};
                lines.add(tr("metric_" + index));
                lines.add(rate(rates[index], false));
            } else if (y >= 122 && y < 147) {
                lines.add(tr("storage_hint"));
                lines.add(reserve(state.stored(), state.capacity()));
            } else if (y >= 166 && y < 226) {
                var link = listedLink((y - 166) / 20);
                if (link != null) {
                    describe(lines, link);
                    if (managesNetwork(state) && link.remote() != null) lines.add(tr("remote_hint"));
                }
            }
        } else if (tab == Tab.TRANSFER && y >= 83 && y < 112 && !state.links().isEmpty()) {
            describe(lines, state.links().getFirst());
        } else if (tab == Tab.CHARGING) {
            charging.hint(lines, state, x, y);
        }
        if (!lines.isEmpty()) graphics.setComponentTooltipForNextFrame(font, lines, mx, my);
    }

    static void describe(List<Component> lines, QuantumPayload.Link link) {
        lines.add(tr("device_name", deviceName(link)));
        if (!link.deviceName().isEmpty()) lines.add(BuiltInRegistries.BLOCK.getValue(link.block()).getName());
        if (!link.connectorName().isEmpty()) lines.add(tr("connector_name", Component.literal(link.connectorName())));
        lines.add(direction(link, false));
        if (link.capacity() > 0) lines.add(reserve(link.stored(), link.capacity()));
    }
}
