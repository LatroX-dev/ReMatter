package dev.latrox.rematter.client;

import static dev.latrox.rematter.client.QuantumScreen.*;
import static dev.latrox.rematter.client.UiPalette.*;

import dev.latrox.rematter.network.QuantumPayload;
import dev.latrox.rematter.network.QuantumPayload.Operation;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;

/** Display order puts the hands next to each other without reassigning existing charging bits. */
final class QuantumChargingPanel {
    enum Target {
        MAIN_HAND(0, UiIcon.MANUAL), OFF_HAND(4, UiIcon.MANUAL),
        HOTBAR(5, UiIcon.SLOT_CELL), INVENTORY(1, UiIcon.STOCK),
        ARMOR(2, UiIcon.SLOT_UPGRADE), ACCESSORIES(3, UiIcon.SLOT_LENS);

        final int index;
        final UiIcon icon;
        Target(int index, UiIcon icon) { this.index = index; this.icon = icon; }
        String id() { return name().toLowerCase(Locale.ROOT); }
        int left() { return 9 + ordinal() % 2 * 153; }
        int top() { return 141 + ordinal() / 2 * 30; }
    }

    private static final int SOURCE_X = 37, SOURCE_WIDTH = 123;
    private static final int USE_X = 166, USE_Y = 91, USE_W = 139, USE_H = 26;
    private final QuantumScreen s;
    private @Nullable UUID offered;

    QuantumChargingPanel(QuantumScreen screen) { this.s = screen; }

    private boolean owner(QuantumPayload state) {
        return state.manager() && s.getMenu().isControllerOwner();
    }

    boolean isSource(QuantumPayload state) {
        return owner(state) && state.network() != null && state.network().id().equals(state.host().chargingSource());
    }

    private boolean canSwitch() {
        var state = s.getMenu().state();
        return s.on(Tab.CHARGING) && state != null && owner(state) && state.network() != null
                && !state.network().id().equals(state.host().chargingSource());
    }

    private void useForCharging() {
        // The server might have selected a fallback since the last frame. Only confirm the displayed network.
        if (canSwitch() && s.getMenu().state().network().id().equals(offered)) {
            s.send(Operation.CHARGE_NETWORK, 0, 0, "", offered);
        }
    }

    void init() {
        s.hit(this::canSwitch, USE_X, USE_Y, USE_W, USE_H, "use_for_charging", "use_for_charging_hint",
                this::useForCharging);
        for (var t : Target.values()) {
            s.hit(() -> s.on(Tab.CHARGING) && isSource(s.getMenu().state()),
                    t.left(), t.top(), 149, 26, t.id(), t.id() + "_hint",
                    () -> s.send(Operation.CHARGING, t.index, 0, "", null));
        }
    }

    void draw(QuantumPayload state) {
        offered = null;
        s.inset(9, 86, 302, 36);
        if (!owner(state)) {
            s.icon(UiIcon.LOCKED, 15, 96, MUTED);
            s.hint(tr("charging_owner"), 37, 95, 266);
            return;
        }
        if (!isSource(state)) {
            drawChoice(state);
            return;
        }
        drawCell(state);
        s.text(tr("groups"), 13, 128, 145, MUTED);
        s.right(tr("enabled_count", Integer.bitCount(state.chargingMask()), Target.values().length), 306, 128, 145, MUTED);
        for (var t : Target.values()) {
            int x = t.left(), y = t.top();
            boolean on = (state.chargingMask() & (1 << t.index)) != 0;
            int accent = on ? IN : MUTED;
            ScreenChrome.raised(s.g, x, y, 149, 26, on, true);
            if (on) s.line(x + 2, y + 24, 145, IN);
            s.icon(t.icon, x + 5, y + 5, accent);
            s.text(tr(t.id()), x + 26, y + 4, 97, TEXT);
            s.text(tr(on ? "enabled" : "disabled"), x + 26, y + 14, 97, accent);
            s.icon(on ? UiIcon.CONFIRM : UiIcon.DISABLED, x + 128, y + 5, accent);
        }
    }

    private void drawChoice(QuantumPayload state) {
        offered = state.network().id();
        var source = state.host().charging();
        int color = source == null ? MUTED : tint(QuantumNetworkColors.argb(source.color()), .42f);
        s.icon(UiIcon.ENERGY, 15, 96, color);
        s.text(tr("source"), SOURCE_X, 92, SOURCE_WIDTH, MUTED);
        s.text(source == null ? tr("no_source") : QuantumNetworkPanel.display(state.host().networks(), source),
                SOURCE_X, 106, SOURCE_WIDTH, color);
        s.option(USE_X, USE_Y, USE_W, USE_H, UiIcon.ENERGY, tr("use_for_charging"), SKY, true, true);
        s.icon(UiIcon.INFO, 15, 135, MUTED);
        s.hint(tr(source == null ? "charging_start" : "charging_switch"), 37, 134, 266);
    }

    void hint(List<Component> lines, QuantumPayload state, int x, int y) {
        if (y < 88 || y >= 116 || !owner(state)) return;
        if (isSource(state)) {
            lines.add(tr("charging_hint"));
            lines.add(rate(state.charging(), false));
            if (state.itemCapacity() != 0) lines.add(reserve(state.itemEnergy(), state.itemCapacity()));
        } else if (x >= SOURCE_X && x < SOURCE_X + SOURCE_WIDTH && y >= 105 && state.host().charging() != null) {
            var name = QuantumNetworkPanel.display(state.host().networks(), state.host().charging());
            if (s.widthOf(name) > SOURCE_WIDTH) lines.add(name);
        }
    }

    private void drawCell(QuantumPayload state) {
        var cell = new ItemStack(BuiltInRegistries.ITEM.getValue(state.chargingItem()));
        if (!cell.isEmpty()) {
            s.g.item(cell, 16, 88);
            s.text(cell.getHoverName(), 37, 93, 177, TEXT);
            s.bar(17, 106, 242, state.itemEnergy(), state.itemCapacity());
            s.right(percent(state.itemEnergy(), state.itemCapacity()), 301, 107, 39, SKY);
        } else {
            s.icon(UiIcon.ENERGY, 16, 96, MUTED);
            s.text(tr("idle"), 37, 100, 177, MUTED);
        }
        boolean active = state.charging() > 0;
        s.right(active ? Component.literal("+").append(rate(state.charging(), true))
                        : tr(state.paused() || state.chargingMask() == 0 ? "paused" : "waiting"),
                301, cell.isEmpty() ? 100 : 93, 84, active ? IN : MUTED);
    }
}
