package dev.latrox.rematter.client;

import static dev.latrox.rematter.client.QuantumScreen.*;
import static dev.latrox.rematter.client.UiPalette.*;
import static dev.latrox.rematter.network.QuantumPayload.NETWORK_PAGE;

import dev.latrox.rematter.client.ui.DarkButton;
import dev.latrox.rematter.content.QuantumTelemetry.Network;
import dev.latrox.rematter.network.QuantumPayload;
import dev.latrox.rematter.network.QuantumPayload.Operation;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/** The visible page, viewed network and charging source can all differ. Only an explicit choice changes either ID. */
final class QuantumNetworkPanel {
    enum Purpose { VIEW, TARGET }
    private final QuantumScreen s;
    private final Control[] choices = new Control[NETWORK_PAGE];
    private Purpose purpose = Purpose.VIEW;
    private DarkButton previous, next;

    QuantumNetworkPanel(QuantumScreen screen) { s = screen; }
    boolean readOnlyPicker() { return s.showing(View.PICKER) && purpose == Purpose.VIEW; }
    boolean pickingTarget() { return s.showing(View.PICKER) && purpose == Purpose.TARGET; }
    boolean canPick(QuantumPayload state) { return state.manager() || state.host().networkTotal() > 1; }
    private QuantumPayload state() { return s.getMenu().state(); }

    boolean connecting() { return !s.getMenu().controller() && s.on(Tab.NETWORK) && !s.editor.creating(); }

    private boolean networkPage() {
        return s.showing(View.PAGE) && !s.on(Tab.SETTINGS) && !s.on(Tab.ANCHOR) && !s.editor.creating();
    }

    boolean empty() {
        var menu = s.getMenu();
        if (!networkPage() || state() == null) return false;
        if (menu.controller()) return state().network() == null;
        return connecting() && !state().bound() && !menu.loadingNetworks() && menu.networkTotal() == 0;
    }

    void init() {
        s.hit(() -> empty() && state().manager(), 74, 164, 172, 22, "create", "create_hint", s.editor::create)
                .enabled = s.editor::canCreate;
        if (!s.getMenu().controller()) {
            s.control(Tab.TRANSFER, 9, 47, 302, 29, "network", "choose_hint", () -> s.select(Tab.NETWORK));
            return;
        }
        s.hit(() -> empty() && state().host().networkTotal() > 0, 74, 133, 172, 22, "picker", "picker_hint",
                () -> pick(Purpose.VIEW)).readOnlyAction = true;
        var strip = s.hit(() -> networkPage() && !empty(),
                9, 47, 302, 29, "picker", null, () -> pick(Purpose.VIEW));
        strip.readOnlyAction = true;
        strip.enabled = () -> canPick(state());
        previous = s.tool(UiIcon.PREVIOUS, 267, 21, "previous", () -> page(-1));
        next = s.tool(UiIcon.NEXT, 290, 21, "next", () -> page(1));
        for (int i = 0; i < choices.length; i++) {
            int row = i;
            var choice = s.hit(() -> s.showing(View.PICKER) && row < state().host().networks().size(),
                    9, 45 + row * 20, 302, 19, "network", null, () -> choose(row));
            choice.readOnlyAction = true;
            choices[i] = choice;
        }
        s.hit(() -> s.showing(View.PICKER), 9, 207, 147, 20, "back", "back_hint", this::back).readOnlyAction = true;
        s.hit(() -> readOnlyPicker() && state().manager(), 162, 207, 149, 20,
                "create", "create_hint", s.editor::create).enabled = s.editor::canCreate;
    }

    void drawEmpty(QuantumPayload state) {
        boolean choose = s.getMenu().controller() && state.host().networkTotal() > 0;
        s.icon(state.manager() ? UiIcon.WIRELESS : UiIcon.LOCKED, 15, 96, MUTED);
        s.hint(tr(!state.manager() ? "readonly" : choose ? "picker_hint"
                : connecting() ? "create_connect" : "create_first"), 38, 96, 266);
        if (choose) s.option(74, 133, 172, 22, UiIcon.EXCHANGE, tr("picker"), SKY, false, true);
        if (state.manager()) createButton(74, 164, 172, 22);
    }

    private void createButton(int x, int y, int width, int height) {
        boolean create = s.editor.canCreate();
        s.option(x, y, width, height, UiIcon.PLUS, tr(create ? "create" : "maximum"), SKY, create, create);
    }

    void refresh(@Nullable QuantumPayload state) {
        if (!s.getMenu().controller()) return;
        boolean picker = state != null && s.showing(View.PICKER);
        previous.visible = next.visible = picker && state.host().networkTotal() > NETWORK_PAGE;
        previous.active = previous.visible && state.host().networkOffset() > 0;
        next.active = next.visible && state.host().networkOffset() + NETWORK_PAGE < state.host().networkTotal();
        if (!picker) return;
        var list = state.host().networks();
        for (int i = 0; i < list.size(); ++i) {
            var n = list.get(i);
            var text = Component.literal(n.name()).append(" · ").append(n.id().toString().substring(0, 8))
                    .append(" · ").append(n.access().label());
            if (!text.equals(choices[i].getMessage())) {
                choices[i].setMessage(text);
                choices[i].setTooltip(Tooltip.create(text));
            }
        }
    }

    void page(int delta) {
        var host = state().host();
        int offset = host.networkOffset() + delta * NETWORK_PAGE;
        if (offset >= 0 && offset < host.networkTotal()) s.send(Operation.NETWORK_WINDOW, offset, 0, "", null);
    }

    boolean back() {
        if (!s.showing(View.PICKER)) return false;
        s.show(purpose == Purpose.TARGET ? View.REMOTE : View.PAGE);
        return true;
    }

    void pick(Purpose purpose) {
        this.purpose = purpose;
        s.show(View.PICKER);
    }

    private void choose(int i) {
        var list = state().host().networks();
        if (i >= list.size()) return;
        var network = list.get(i);
        switch (purpose) {
            case VIEW -> s.send(Operation.VIEW, 0, 0, "", network.id());
            case TARGET -> { s.target(network); return; }
        }
        s.show(View.PAGE);
    }

    private @Nullable UUID selected(QuantumPayload state) {
        return switch (purpose) {
            case VIEW -> state.network() == null ? null : state.network().id();
            case TARGET -> s.target();
        };
    }

    static Component display(List<Network> list, Network n) {
        boolean duplicate = list.stream().anyMatch(o -> !o.id().equals(n.id()) && o.name().equals(n.name()));
        return Component.literal(duplicate ? n.name() + " · " + n.id().toString().substring(0, 8) : n.name());
    }

    void drawPicker(QuantumPayload state) {
        s.icon(UiIcon.WIRELESS, 9, 24, BLUE);
        Component title = switch (purpose) {
            case VIEW -> tr("picker");
            case TARGET -> tr("target");
        };
        s.text(title, 31, 28, 166, TEXT);
        var host = state.host();
        var list = host.networks();
        if (next.visible) s.right(tr("page", 1 + host.networkOffset() / NETWORK_PAGE,
                1 + (host.networkTotal() - 1) / NETWORK_PAGE), 262, 28, 59, SKY);
        var current = selected(state);
        for (int i = 0; i < list.size(); i++) {
            var n = list.get(i);
            int y = 45 + 20 * i;
            s.inset(9, y, 302, 19);
            s.icon(UiIcon.NETWORK_ONLINE, 15, y + 2, QuantumNetworkColors.argb(n.color()));
            int hue = tint(QuantumNetworkColors.argb(n.color()), .42f);
            s.text(display(list, n), 36, y + 6, 148, n.id().equals(current) ? hue : TEXT);
            if (n.id().equals(host.chargingSource())) s.icon(UiIcon.ENERGY, 187, y + 2, SKY);
            s.icon(SecurityUi.icon(n.access()), 207, y + 2, MUTED);
            s.text(n.access().label(), 227, y + 6, 58, MUTED);
            if (n.id().equals(current)) s.icon(UiIcon.CONFIRM, 288, y + 2, IN);
        }
        s.option(9, 207, 147, 20, UiIcon.BACK, tr("back"), MUTED, false, true);
        if (readOnlyPicker() && state.manager()) createButton(162, 207, 149, 20);
    }
}
