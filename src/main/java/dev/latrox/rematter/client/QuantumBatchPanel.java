package dev.latrox.rematter.client;

import static dev.latrox.rematter.client.QuantumScreen.*;
import static dev.latrox.rematter.client.UiPalette.*;
import static dev.latrox.rematter.network.QuantumBatch.*;

import dev.latrox.rematter.content.QuantumConnectorBlock.Mode;
import dev.latrox.rematter.content.RedstoneMode;
import dev.latrox.rematter.network.QuantumBatch;
import dev.latrox.rematter.network.QuantumPayload;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.MouseButtonEvent;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;

/** A paste is an editable preview. Only explicitly checked fields are sent as changes. */
final class QuantumBatchPanel {
    record Settings(Mode mode, int limit, int priority, RedstoneMode redstone) {
        static Settings from(QuantumPayload.Link link) {
            var remote = link.remote();
            return new Settings(link.mode(), remote.limit(), remote.priority(), remote.redstone());
        }
    }

    private final QuantumScreen s;
    private final QuantumDeviceBrowser browser;
    private EditBox limit, priority;
    private List<UUID> keys = List.of();
    private UUID network;
    private Mode mode;
    private RedstoneMode redstone;
    private int fields;
    private boolean custom, paste;

    QuantumBatchPanel(QuantumScreen screen, QuantumDeviceBrowser browser) {
        this.s = screen;
        this.browser = browser;
    }

    private boolean open() { return s.showing(View.BATCH); }
    private boolean selected(int field) { return (fields & field) != 0; }

    void init() {
        limit = s.input(limit, 205, 104, 70, "limit", 10);
        limit.setFilter(v -> v.matches("[0-9]*"));
        priority = s.input(priority, 120, 131, 80, "priority", 5);
        priority.setFilter(v -> v.matches("-?[0-9]*"));
        check(MODE, 70, "mode");
        check(LIMIT, 97, "limit");
        check(PRIORITY, 124, "priority");
        check(REDSTONE, 151, "gate");
        s.hit(() -> open() && selected(MODE), 114, 70, 197, 22, "mode", "change_mode_hint",
                () -> mode = Mode.values()[(mode.ordinal() + 1) % Mode.values().length]);
        s.hit(() -> open() && selected(LIMIT), 114, 97, 82, 22, "limit", "remote_limit_hint", () -> {
            custom = !custom;
            s.refresh();
            if (custom) s.setFocused(limit);
        });
        s.hit(() -> open() && selected(REDSTONE), 114, 151, 197, 22, "gate", "gate_hint",
                () -> redstone = redstone.stepSimple(true));
        s.hit(this::open, 9, 205, 149, 22, "back", "back_hint", browser::back);
        s.hit(this::open, 162, 205, 149, 22, "save", "batch_save_hint", this::save).enabled = this::valid;
    }

    private void check(int field, int y, String key) {
        s.hit(this::open, 9, y, 101, 22, key, "batch_field_hint", () -> toggle(field));
        s.hit(() -> open() && !selected(field), 114, y, 197, 22, key, "batch_field_hint", () -> toggle(field));
    }

    private void toggle(int field) {
        fields ^= field;
        s.refresh();
        if (selected(field) && field == PRIORITY) s.setFocused(priority);
        if (selected(field) && field == LIMIT && custom) s.setFocused(limit);
    }

    void begin(List<UUID> selection, Settings initial, boolean paste) {
        if (!managesNetwork(s.getMenu().state())) return;
        keys = selection;
        network = s.getMenu().state().network().id();
        this.paste = paste;
        fields = paste ? ALL : 0;
        mode = initial.mode();
        custom = initial.limit() > 0;
        limit.setValue(custom ? Integer.toString(initial.limit()) : "");
        priority.setValue(Integer.toString(initial.priority()));
        redstone = initial.redstone();
        s.show(View.BATCH);
    }

    boolean current(Set<UUID> selection) {
        return managesNetwork(s.getMenu().state()) && selection.size() == keys.size() && selection.containsAll(keys);
    }

    void refresh() {
        limit.visible = limit.active = open() && selected(LIMIT) && custom;
        priority.visible = priority.active = open() && selected(PRIORITY);
        if (!limit.visible) TextInputFocus.blur(s, limit);
        if (!priority.visible) TextInputFocus.blur(s, priority);
    }

    boolean click(MouseButtonEvent event) {
        int x = s.getLeftPos(), y = s.getTopPos();
        return TextInputFocus.clickInset(s, limit, event, x + 199, y + 97, 112, 22)
                || TextInputFocus.clickInset(s, priority, event, x + 114, y + 124, 94, 22);
    }

    private int limit() { return selected(LIMIT) && custom ? QuantumRemotePanel.parse(limit) : 0; }
    private int priority() { return selected(PRIORITY) ? QuantumRemotePanel.parse(priority) : 0; }

    private boolean validLimit() { return !selected(LIMIT) || !custom || limit() > 0; }
    private boolean validPriority() {
        int n = priority();
        return n >= -QuantumPayload.MAX_PRIORITY && n <= QuantumPayload.MAX_PRIORITY;
    }

    private boolean valid() { return fields != 0 && validLimit() && validPriority(); }

    void save() {
        var menu = s.getMenu();
        var state = menu.state();
        if (!open() || !managesNetwork(state) || !valid()
                || !state.network().id().equals(network)) return;
        ClientPacketDistributor.sendToServer(new QuantumBatch(menu.containerId, menu.position(), network, keys,
                fields, mode, limit(), priority(), redstone));
        browser.saved();
    }

    void draw(QuantumPayload state) {
        s.icon(paste ? UiIcon.QUEUE_ADD : UiIcon.SETTINGS, 9, 24, BLUE);
        s.text(tr(paste ? "paste_settings" : "batch"), 31, 28, 155, TEXT);
        s.right(QuantumNetworkPanel.display(state.host().networks(), state.network()), 305, 28, 109,
                tint(QuantumNetworkColors.argb(state.network().color()), .42f));
        s.inset(9, 44, 302, 22);
        s.icon(UiIcon.DEVICES, 13, 47, SKY);
        s.text(tr("targets", keys.size()), 34, 51, 91, TEXT);
        s.right(tr("batch_keep"), 305, 51, 174, MUTED);
        if (drawCheck(MODE, 70, "mode")) {
            UiIcon icon = switch (mode) {
                case INPUT -> UiIcon.LOAD;
                case OUTPUT -> UiIcon.EJECT;
                case BIDIRECTIONAL -> UiIcon.BIDIRECTIONAL;
            };
            s.option(114, 70, 197, 22, icon, tr(mode.getSerializedName()), SKY, true);
        }
        if (drawCheck(LIMIT, 97, "limit")) {
            s.option(114, 97, 82, 22, custom ? UiIcon.GENERAL : UiIcon.LOOP,
                    tr(custom ? "custom" : "unlimited"), SKY, true);
            if (custom) {
                field(limit, 199, 97, 112, validLimit());
                s.right(tr("unit"), 306, 104, 27, MUTED);
            } else s.text(tr("device_limit"), 201, 104, 107, MUTED);
        }
        if (drawCheck(PRIORITY, 124, "priority")) {
            field(priority, 114, 124, 94, validPriority());
            s.right(tr("priority_range"), 306, 131, 96, validPriority() ? MUTED : WARNING);
        }
        if (drawCheck(REDSTONE, 151, "gate")) {
            s.option(114, 151, 197, 22, UiIcon.LOOP, redstone.label(), SKY, true);
        }
        var hint = !validLimit() ? tr("range") : !validPriority() ? tr("priority_range") : tr("batch_field_hint");
        s.text(hint, 13, 185, 294, validLimit() && validPriority() ? MUTED : WARNING);
        s.option(9, 205, 149, 22, UiIcon.BACK, tr("back"), MUTED, false);
        s.option(162, 205, 149, 22, UiIcon.CONFIRM, tr("save"), SKY, valid(), valid());
    }

    private boolean drawCheck(int bit, int y, String key) {
        boolean active = selected(bit);
        s.checkbox(10, y + 2, active);
        s.text(tr(key), 33, y + 7, 75, active ? TEXT : MUTED);
        if (!active) {
            s.inset(114, y, 197, 22);
            s.icon(UiIcon.MINUS, 119, y + 3, MUTED);
            s.text(tr("unchanged"), 141, y + 7, 164, MUTED);
        }
        return active;
    }

    private void field(EditBox box, int x, int y, int width, boolean valid) {
        s.inset(x, y, width, 22);
        if (!valid || box.isFocused()) s.line(x + 1, y + 20, width - 2, valid ? SKY : WARNING);
    }
}
