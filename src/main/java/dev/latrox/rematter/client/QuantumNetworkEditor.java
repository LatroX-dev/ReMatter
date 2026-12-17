package dev.latrox.rematter.client;

import static dev.latrox.rematter.client.QuantumScreen.*;
import static dev.latrox.rematter.client.UiPalette.*;

import dev.latrox.rematter.content.CustomNames;
import dev.latrox.rematter.content.SecurityMode;
import dev.latrox.rematter.network.QuantumPayload;
import dev.latrox.rematter.network.QuantumPayload.Operation;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/** A connector can create and join a network. Only a controller offers edits to an existing network. */
final class QuantumNetworkEditor {
    private static final SecurityMode[] ACCESS = {SecurityMode.PRIVATE, SecurityMode.TRUSTED, SecurityMode.PUBLIC};
    private final QuantumScreen s;
    final QuantumColorPicker colors;
    private EditBox name;
    private int color;
    private SecurityMode access = SecurityMode.PRIVATE;
    private boolean creating, dirty;

    QuantumNetworkEditor(QuantumScreen screen) {
        s = screen;
        colors = new QuantumColorPicker(s, this::setColor);
    }

    private QuantumPayload state() { return s.getMenu().state(); }
    boolean creating() { return creating; }
    void reset() { creating = dirty = false; }
    boolean canCreate() { return state().manager() && state().host().canCreate(); }
    boolean editable(@Nullable QuantumPayload state) {
        return creating ? state != null && state.manager() && state.host().canCreate()
                : s.getMenu().controller() && managesNetwork(state);
    }

    private boolean shown() {
        return s.on(Tab.NETWORK) && (creating || s.getMenu().controller() && state().network() != null);
    }

    void init(QuantumNetworkPanel networks) {
        name = s.input(name, 125, 92, 180, "name", CustomNames.MAX_LENGTH);
        name.setResponder(v -> dirty = true);
        for (int i = 0; i < QuantumPayload.COLORS; ++i) {
            int index = i;
            s.hit(this::shown, 119 + i * 21, 111, 19, 22, "color_" + i, "color_hint", () -> setColor(index))
                    .enabled = () -> editable(state());
        }
        s.hit(this::shown, 287, 111, 24, 22, "pick_color", "pick_color_hint", () -> colors.open(color))
                .enabled = () -> editable(state());
        colors.init();
        for (int i = 0; i < ACCESS.length; ++i) {
            var choice = ACCESS[i];
            s.hit(this::shown, 9 + i * 102, 160, 98, 22, "access_" + choice.getSerializedName(),
                    "allow_" + choice.getSerializedName(), () -> { access = choice; dirty = true; })
                    .enabled = () -> editable(state());
        }
        s.hit(() -> shown() && !creating && editable(state()), 9, 205, 23, 22, "remove", "remove_hint",
                () -> s.show(View.REMOVE)).enabled = () -> state().host().removable();
        s.hit(() -> shown() && !creating && editable(state()), 36, 205, 122, 22, "reset", "reset_hint",
                () -> { reset(); s.refresh(); });
        s.hit(() -> shown() && creating, 9, 205, 149, 22, "back", "back_hint", this::back);
        s.hit(() -> shown() && !creating && editable(state()), 162, 205, 149, 22, "save", "save_hint", this::save)
                .enabled = this::valid;
        s.hit(() -> shown() && creating, 162, 205, 149, 22, "create", "create_hint", this::save)
                .enabled = this::valid;
        s.hit(() -> s.on(Tab.NETWORK) && !creating && !networks.empty() && state().manager(),
                155, 21, 21, 21, "create", "create_hint", this::create).enabled = this::canCreate;
        s.hit(() -> s.showing(View.REMOVE), 9, 205, 149, 22, "back", "back_hint", this::back);
        s.hit(() -> s.showing(View.REMOVE), 162, 205, 149, 22, "remove", "remove_hint", () -> {
            if (managesNetwork(state()) && state().host().removable()) {
                s.send(Operation.REMOVE, 0, 0, "", state().network().id());
            }
            s.show(View.PAGE);
        });
    }

    boolean click(MouseButtonEvent event) {
        return colors.click(event) || TextInputFocus.clickInset(s, name, event, s.getLeftPos() + 119,
                s.getTopPos() + 86, 192, 20);
    }

    void refresh(@Nullable QuantumPayload state) {
        if (!editable(state)) reset();
        colors.refresh();
        name.visible = state != null && shown();
        name.active = name.visible && editable(state);
        if (!name.active) TextInputFocus.blur(s, name);
        if (name.visible && !creating && !dirty && !name.isFocused()) {
            var saved = state.network();
            if (!name.getValue().equals(saved.name())) name.setValue(saved.name());
            color = saved.color();
            access = saved.access();
            dirty = false;
        }
    }

    private void setColor(int value) {
        color = value;
        dirty = true;
    }

    void create() {
        if (!canCreate()) return;
        s.select(Tab.NETWORK);
        creating = dirty = true;
        name.setValue("");
        access = SecurityMode.PRIVATE;
        color = 0;
        var list = s.getMenu().controller() ? state().host().networks() : s.getMenu().networks();
        for (int i = 0; i < QuantumPayload.COLORS; i++) {
            int index = i;
            if (list.stream().noneMatch(n -> n.color() == index)) { color = i; break; }
        }
        s.refresh();
        s.setFocused(name);
    }

    boolean back() {
        if (s.showing(View.REMOVE) || s.showing(View.COLOR)) s.show(View.PAGE);
        else if (creating) { reset(); s.show(View.PAGE); }
        else return false;
        return true;
    }

    void escapeField() { if (!creating) dirty = false; }
    private boolean valid() { return editable(state()) && !CustomNames.sanitize(name.getValue()).isBlank(); }

    void save() {
        if (!shown() || !valid()) return;
        s.send(creating ? Operation.CREATE : Operation.CONFIGURE, color, access.ordinal(),
                CustomNames.sanitize(name.getValue()), creating ? null : state().network().id());
        reset();
        s.show(View.PAGE);
    }

    void drawRemove(QuantumPayload state) {
        s.icon(UiIcon.WARNING, 9, 24, WARNING);
        s.text(tr("remove"), 31, 28, 270, TEXT);
        s.inset(9, 50, 302, 34);
        s.icon(UiIcon.NETWORK_ONLINE, 15, 59, QuantumNetworkColors.argb(state.network().color()));
        s.text(Component.literal(state.network().name()), 38, 63, 264, TEXT);
        s.hint(tr("remove_confirm"), 14, 102, 290);
        s.hint(tr("unloaded_warning"), 14, 136, 290);
        s.option(9, 205, 149, 22, UiIcon.BACK, tr("back"), MUTED, false);
        s.option(162, 205, 149, 22, UiIcon.NETWORK_REMOVE, tr("remove"), WARNING, true);
    }

    void drawHeader() {
        s.icon(UiIcon.NETWORK_ONLINE, 15, 53, QuantumNetworkColors.argb(color));
        s.text(tr(s.getMenu().controller() ? "new_hint" : "create_connect"), 37, 57, 265, MUTED);
    }

    void drawPlus(QuantumPayload state) {
        if (!creating && state.manager()) {
            s.inset(155, 21, 21, 21);
            s.icon(UiIcon.PLUS, 158, 24, canCreate() ? SKY : DISABLED);
        }
    }

    void draw(QuantumPayload state) {
        drawPlus(state);
        s.label(UiIcon.DEVICES, "name", 88);
        s.inset(119, 86, 192, 20);
        if (name.isFocused()) s.line(120, 104, 190, SKY);
        s.label(UiIcon.NETWORK_ONLINE, "color", 114);
        for (int i = 0; i < QuantumPayload.COLORS; ++i) {
            int x = 119 + i * 21;
            s.inset(x, 111, 19, 22);
            s.g.fill(x + 2, 113, x + 17, 131, QuantumNetworkColors.argb(i));
            if (i == color) s.icon(UiIcon.CONFIRM, x + 2, 114, RECESS);
        }
        colors.drawButton(color);
        s.line(9, 141, 302, BORDER);
        s.text(tr("access"), 12, 148, 296, MUTED);
        boolean edit = editable(state);
        for (int i = 0; i < ACCESS.length; ++i) {
            s.option(9 + i * 102, 160, 98, 22, SecurityUi.icon(ACCESS[i]), ACCESS[i].label(), SKY, access == ACCESS[i], edit);
        }
        if (!edit) {
            s.icon(UiIcon.LOCKED, 12, 195, MUTED);
            s.text(tr("readonly"), 33, 199, 271, MUTED);
            return;
        }
        s.text(tr(valid() ? "allow_" + access.getSerializedName() : "required"), 12, 190, 296, valid() ? MUTED : WARNING);
        if (creating) s.option(9, 205, 149, 22, UiIcon.BACK, tr("back"), MUTED, false);
        else {
            s.inset(9, 205, 23, 22);
            s.icon(UiIcon.NETWORK_REMOVE, 13, 208, state.host().removable() ? WARNING : DISABLED);
            s.option(36, 205, 122, 22, UiIcon.BACK, tr("reset"), MUTED, false);
        }
        s.option(162, 205, 149, 22, UiIcon.CONFIRM, tr(creating ? "create" : "save"), SKY, valid());
    }
}
