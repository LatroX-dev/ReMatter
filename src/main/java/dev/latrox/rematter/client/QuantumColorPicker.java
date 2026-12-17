package dev.latrox.rematter.client;

import static dev.latrox.rematter.client.QuantumScreen.*;
import static dev.latrox.rematter.client.UiPalette.*;

import dev.latrox.rematter.network.QuantumPayload;
import java.util.HexFormat;
import java.util.function.IntConsumer;
import java.util.regex.Pattern;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** RGB changes stay local until the player accepts the colour and then saves the network. */
final class QuantumColorPicker {
    private static final String[] CHANNELS = {"red", "green", "blue"};
    private static final int LEFT = 80, WIDTH = 160;
    private static final Pattern HEX = Pattern.compile("#?[0-9a-fA-F]{0,6}");
    private final QuantumScreen s;
    private final IntConsumer accept;
    private EditBox hex;
    private int rgb, dragging = -1;
    private boolean valid;

    QuantumColorPicker(QuantumScreen screen, IntConsumer accept) {
        this.s = screen;
        this.accept = accept;
    }

    private boolean open() { return s.showing(View.COLOR); }
    private static int top(int channel) { return 85 + 32 * channel; }

    void init() {
        hex = s.input(hex, 200, 57, 103, "hex", 32);
        hex.setFilter(text -> HEX.matcher(text).matches());
        hex.setResponder(text -> {
            int value = parse(text);
            valid = value >= 0;
            if (valid) rgb = value;
        });
        for (int i = 0; i < CHANNELS.length; i++) {
            int channel = i;
            s.hit(this::open, 51, top(i), 20, 21, "color_less", null, () -> step(channel, -1))
                    .enabled = () -> component(rgb, channel) > 0;
            s.hit(this::open, 291, top(i), 20, 21, "color_more", null, () -> step(channel, 1))
                    .enabled = () -> component(rgb, channel) < 255;
        }
        s.hit(this::open, 9, 205, 149, 22, "back", "back_hint", () -> s.show(View.PAGE));
        s.hit(this::open, 162, 205, 149, 22, "use_color", "use_color_hint", this::apply).enabled = () -> valid;
    }

    void open(int color) {
        hex.setValue(format(QuantumNetworkColors.rgb(color)));
        s.show(View.COLOR);
        s.setFocused(hex);
        hex.moveCursorToEnd(false);
        hex.setHighlightPos(0);
    }

    void refresh() {
        hex.visible = hex.active = open();
        if (!open()) {
            dragging = -1;
            TextInputFocus.blur(s, hex);
        }
    }

    static int parse(String value) {
        int start = value.startsWith("#") ? 1 : 0;
        if (value.length() != 6 + start || !HEX.matcher(value).matches()) return -1;
        return Integer.parseInt(value, start, value.length(), 16);
    }

    static String format(int rgb) { return "#" + HexFormat.of().withUpperCase().toHexDigits(rgb, 6); }

    static int component(int rgb, int channel) { return rgb >> (16 - 8 * channel) & 255; }

    static int replace(int rgb, int channel, int value) {
        int shift = 16 - 8 * channel;
        return rgb & ~(255 << shift) | Math.clamp(value, 0, 255) << shift;
    }

    static int slider(double x) {
        return (int)Math.round(Math.clamp((x - LEFT) / (WIDTH - 1), 0, 1) * 255);
    }

    private void step(int channel, int amount) {
        hex.setValue(format(replace(rgb, channel, component(rgb, channel) + amount)));
    }

    boolean click(MouseButtonEvent event) {
        if (!open() || event.button() != 0) return false;
        int left = s.getLeftPos(), top = s.getTopPos();
        double x = event.x() - left, y = event.y() - top;
        if (x >= LEFT - 4 && x < LEFT + WIDTH + 4) {
            for (int i = 0; i < CHANNELS.length; i++) {
                if (y >= top(i) && y < top(i) + 21) {
                    TextInputFocus.blur(s, hex);
                    dragging = i;
                    return drag(event);
                }
            }
        }
        return TextInputFocus.clickInset(s, hex, event, left + 194, top + 50, 117, 22);
    }

    boolean drag(MouseButtonEvent event) {
        if (!open() || dragging < 0 || event.button() != 0) return false;
        hex.setValue(format(replace(rgb, dragging, slider(event.x() - s.getLeftPos()))));
        return true;
    }

    boolean release() {
        if (dragging < 0) return false;
        dragging = -1;
        return true;
    }

    void apply() {
        if (!open() || !valid) return;
        accept.accept(QuantumNetworkColors.custom(rgb));
        s.show(View.PAGE);
    }

    void drawButton(int color) {
        s.inset(287, 111, 24, 22);
        if (color < QuantumPayload.COLORS) {
            s.line(290, 114, 6, EMBER);
            s.line(296, 114, 6, NETWORK_GREEN);
            s.line(302, 114, 6, BLUE);
            s.text(Component.literal("RGB"), 290, 119, 18, TEXT);
        } else {
            int value = QuantumNetworkColors.argb(color);
            s.g.fill(289, 113, 309, 131, value);
            int luma = 299 * component(value, 0) + 587 * component(value, 1) + 114 * component(value, 2);
            s.icon(UiIcon.CONFIRM, 291, 114, luma < 127000 ? WHITE : RECESS);
        }
    }

    void draw() {
        s.icon(UiIcon.NETWORK_ONLINE, 9, 24, SKY);
        s.text(tr("pick_color"), 31, 28, 271, TEXT);
        s.inset(9, 47, 133, 28);
        s.g.fill(11, 49, 140, 73, withAlpha(rgb, 255));
        s.right(tr("hex"), 186, 57, 38, MUTED);
        s.inset(194, 50, 117, 22);
        if (!valid || hex.isFocused()) s.line(195, 70, 115, valid ? SKY : WARNING);
        for (int i = 0; i < CHANNELS.length; i++) drawChannel(i);
        s.text(tr(valid ? "pick_color_hint" : "hex_hint"), 12, 185, 296, valid ? MUTED : WARNING);
        s.option(9, 205, 149, 22, UiIcon.BACK, tr("back"), MUTED, false);
        s.option(162, 205, 149, 22, UiIcon.CONFIRM, tr("use_color"), SKY, valid, valid);
    }

    private void drawChannel(int channel) {
        int y = top(channel), value = component(rgb, channel);
        s.text(tr(CHANNELS[channel]), 12, y + 7, 37, MUTED);
        s.inset(51, y, 20, 21);
        s.icon(UiIcon.MINUS, 53, y + 3, value > 0 ? SKY : DISABLED);
        s.inset(LEFT - 4, y, WIDTH + 8, 21);
        for (int x = 0; x < WIDTH; x += 5) {
            int sample = replace(rgb, channel, x * 255 / (WIDTH - 5));
            s.g.fill(LEFT + x, y + 4, LEFT + x + 5, y + 17, withAlpha(sample, 255));
        }
        int thumb = LEFT + Math.round((WIDTH - 1) * value / 255f);
        s.g.fill(thumb - 2, y + 1, thumb + 3, y + 20, RECESS);
        s.g.fill(thumb - 1, y + 2, thumb + 2, y + 19, WHITE);
        s.right(Component.literal(Integer.toString(value)), 279, y + 7, 30, TEXT);
        s.inset(291, y, 20, 21);
        s.icon(UiIcon.PLUS, 293, y + 3, value < 255 ? SKY : DISABLED);
    }
}
