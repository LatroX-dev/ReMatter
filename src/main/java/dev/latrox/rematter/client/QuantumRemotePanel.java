package dev.latrox.rematter.client;

import static dev.latrox.rematter.client.QuantumScreen.*;
import static dev.latrox.rematter.client.UiPalette.*;

import dev.latrox.rematter.content.CustomNames;
import dev.latrox.rematter.content.QuantumConnectorBlock.Mode;
import dev.latrox.rematter.content.QuantumTelemetry.Network;
import dev.latrox.rematter.content.RedstoneMode;
import dev.latrox.rematter.network.QuantumEdit;
import dev.latrox.rematter.network.QuantumPayload;
import java.util.UUID;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import org.jspecify.annotations.Nullable;

/** A draft belongs to one offered connector revision. A row reordering cannot retarget it. */
final class QuantumRemotePanel {
    private final QuantumScreen s;
    private EditBox label, limit, priority;
    private UUID source, key;
    private Network destination;
    private Component title;
    private Mode mode;
    private RedstoneMode redstone;
    private boolean custom;

    QuantumRemotePanel(QuantumScreen screen) { s = screen; }

    private boolean open() { return s.showing(View.REMOTE); }

    void init() {
        label = s.input(label, 116, 74, 188, "label", CustomNames.MAX_LENGTH);
        limit = s.input(limit, 205, 122, 70, "limit", 10);
        limit.setFilter(v -> v.matches("[0-9]*"));
        priority = s.input(priority, 116, 144, 82, "priority", 5);
        priority.setFilter(v -> v.matches("-?[0-9]*"));
        s.hit(this::open, 9, 45, 302, 21, "target", "target_hint",
                () -> s.pick(QuantumNetworkPanel.Purpose.TARGET));
        s.hit(this::open, 9, 92, 85, 21, "input", "input_hint", () -> mode = Mode.INPUT);
        s.hit(this::open, 98, 92, 88, 21, "output", "output_hint", () -> mode = Mode.OUTPUT);
        s.hit(this::open, 190, 92, 121, 21, "bidirectional", "bidirectional_hint", () -> mode = Mode.BIDIRECTIONAL);
        s.hit(this::open, 110, 117, 86, 20, "limit", "remote_limit_hint", () -> {
            custom = !custom;
            s.refresh();
            if (custom) s.setFocused(limit);
        });
        s.hit(this::open, 110, 161, 201, 20, "gate", "gate_hint", () -> redstone = redstone.stepSimple(true));
        s.hit(this::open, 9, 205, 149, 22, "back", "cancel_hint", () -> s.show(View.PAGE));
        s.hit(this::open, 162, 205, 149, 22, "save", "remote_save_hint", this::save).enabled = this::valid;
    }

    void edit(QuantumPayload.@Nullable Link link) {
        var state = s.getMenu().state();
        if (link == null || link.remote() == null || !managesNetwork(state)) return;
        var remote = link.remote();
        key = remote.key();
        destination = state.network();
        source = destination.id();
        title = deviceName(link);
        mode = link.mode();
        redstone = remote.redstone();
        label.setValue(link.connectorName());
        custom = remote.limit() > 0;
        limit.setValue(custom ? Integer.toString(remote.limit()) : "");
        priority.setValue(Integer.toString(remote.priority()));
        s.show(View.REMOTE);
    }

    UUID target() { return destination.id(); }
    void target(Network network) { destination = network; }

    boolean current(QuantumPayload state) {
        return managesNetwork(state) && state.network().id().equals(source)
                && state.links().stream().anyMatch(link -> link.remote() != null && link.remote().key().equals(key));
    }

    void refresh() {
        show(label, open());
        show(priority, open());
        show(limit, open() && custom);
    }

    private void show(EditBox field, boolean visible) {
        field.visible = field.active = visible;
        if (!visible) TextInputFocus.blur(s, field);
    }

    boolean click(MouseButtonEvent event) {
        int x = s.getLeftPos(), y = s.getTopPos();
        return TextInputFocus.clickInset(s, label, event, x + 110, y + 69, 201, 20)
                || TextInputFocus.clickInset(s, limit, event, x + 199, y + 117, 112, 20)
                || TextInputFocus.clickInset(s, priority, event, x + 110, y + 139, 94, 20);
    }

    static int parse(EditBox field) {
        try { return Integer.parseInt(field.getValue()); }
        catch (NumberFormatException ignored) { return Integer.MIN_VALUE; }
    }

    private boolean validPriority() {
        int value = parse(priority);
        return value >= -QuantumPayload.MAX_PRIORITY && value <= QuantumPayload.MAX_PRIORITY;
    }

    private boolean valid() {
        return validPriority() && (!custom || parse(limit) > 0);
    }

    void save() {
        var menu = s.getMenu();
        var state = menu.state();
        if (open() && state != null && current(state) && valid()) {
            ClientPacketDistributor.sendToServer(new QuantumEdit(menu.containerId, menu.position(), source, key, destination.id(),
                    mode, custom ? parse(limit) : 0, parse(priority), label.getValue(), redstone));
            s.show(View.PAGE);
        }
    }

    void draw(QuantumPayload state) {
        s.icon(UiIcon.SETTINGS, 9, 24, BLUE);
        s.text(tr("remote"), 31, 28, 115, TEXT);
        s.right(title, 305, 28, 152, MUTED);
        // The destination may be on another page. The server verifies both networks when saving.
        var target = state.host().networks().stream().filter(n -> n.id().equals(destination.id()))
                .findFirst().orElse(destination);
        s.inset(9, 45, 302, 21);
        caption(UiIcon.WIRELESS, "target", 48);
        s.text(QuantumNetworkPanel.display(state.host().networks(), target),
                116, 52, 164, tint(QuantumNetworkColors.argb(target.color()), .42f));
        s.icon(UiIcon.EXCHANGE, 289, 48, SKY);

        caption(UiIcon.DEVICES, "label", 71);
        field(label, 110, 69, 201, true);
        s.option(9, 92, 85, 21, UiIcon.LOAD, tr("input"), IN, mode == Mode.INPUT);
        s.option(98, 92, 88, 21, UiIcon.EJECT, tr("output"), OUT, mode == Mode.OUTPUT);
        s.option(190, 92, 121, 21, UiIcon.BIDIRECTIONAL, tr("bidirectional"), SKY, mode == Mode.BIDIRECTIONAL);

        caption(UiIcon.ENERGY, "limit", 119);
        s.option(110, 117, 86, 20, custom ? UiIcon.GENERAL : UiIcon.LOOP,
                tr(custom ? "custom" : "unlimited"), SKY, true);
        if (custom) {
            field(limit, 199, 117, 112, parse(limit) > 0);
            s.right(tr("unit"), 306, 123, 27, MUTED);
        } else s.text(tr("device_limit"), 201, 123, 107, MUTED);
        caption(UiIcon.STAR, "priority", 141);
        field(priority, 110, 139, 94, validPriority());
        s.right(tr("priority_range"), 306, 145, 96, validPriority() ? MUTED : WARNING);
        caption(UiIcon.REDSTONE, "gate", 163);
        s.option(110, 161, 201, 20, UiIcon.LOOP, redstone.label(), SKY, true);
        Component hint = !validPriority() ? tr("priority_range")
                : custom && parse(limit) <= 0 ? tr("range") : !source.equals(destination.id()) ? tr("move_hint") : redstone.meaning();
        s.text(hint, 13, 189, 294, valid() ? MUTED : WARNING);
        s.option(9, 205, 149, 22, UiIcon.BACK, tr("back"), MUTED, false);
        s.option(162, 205, 149, 22, UiIcon.CONFIRM, tr("save"), SKY, valid());
    }

    private void caption(UiIcon icon, String key, int y) {
        s.icon(icon, 12, y, MUTED);
        s.text(tr(key), 33, y + 4, 73, TEXT);
    }

    private void field(EditBox box, int x, int y, int width, boolean valid) {
        s.inset(x, y, width, 20);
        if (!valid || box.isFocused()) s.line(x + 1, y + 18, width - 2, valid ? SKY : WARNING);
    }
}
