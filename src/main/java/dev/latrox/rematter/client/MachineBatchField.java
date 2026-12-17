package dev.latrox.rematter.client;

import static dev.latrox.rematter.client.MachineReadout.number;
import static dev.latrox.rematter.client.MachineReadout.tr;

import dev.latrox.rematter.client.ui.DarkButton;
import dev.latrox.rematter.content.MachineRunState;
import dev.latrox.rematter.content.MachineSnapshot;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** The number is a count of complete batches, independent of items or fluid per recipe. */
final class MachineBatchField extends EditBox {
    static final int WIDTH = 40;
    private static final int MAX_DIGITS = Integer.toString(MachineRunState.MAX_QUEUED_BATCHES).length();
    private final int left;
    private final int top;
    private final Font font;
    private String recipe = "";

    MachineBatchField(Font font, int left, int top) {
        super(font, left + 12, top + 5, WIDTH - 14, 12, tr("batch.label"));
        this.left = left;
        this.top = top;
        this.font = font;
        setBordered(false);
        // Keep extra digits for validation. Truncating a paste could turn 12345 into a valid 1234.
        setFilter(value -> value.chars().allMatch(c -> c >= '0' && c <= '9'));
        setHint(Component.literal("1"));
        setValue("1");
        visible = active = false;
    }

    static int amount(String value, int queued) {
        if (value.length() > MAX_DIGITS || queued < 0
                || !value.chars().allMatch(c -> c >= '0' && c <= '9')) return 0;
        int batches = value.isEmpty() ? 1 : Integer.parseInt(value);
        return batches <= MachineRunState.MAX_QUEUED_BATCHES - queued ? batches : 0;
    }

    void reset(Screen screen) {
        TextInputFocus.blur(screen, this);
        if (!getValue().equals("1")) setValue("1");
    }

    int request(MachineSnapshot snapshot) {
        if (!visible || !active || snapshot.networkControlled() || snapshot.repeat()
                || !recipe.equals(snapshot.selectedId()) || !recipe.equals(snapshot.preview().id())) return 0;
        return amount(getValue(), snapshot.queuedBatches());
    }

    void update(Screen screen, MachineSnapshot snapshot, DarkButton button, boolean show) {
        visible = active = show;
        if (!show) {
            TextInputFocus.blur(screen, this);
            return;
        }
        if (!recipe.equals(snapshot.selectedId())) {
            recipe = snapshot.selectedId();
            if (!getValue().equals("1")) setValue("1");
        }
        int count = request(snapshot);
        int space = MachineRunState.MAX_QUEUED_BATCHES - snapshot.queuedBatches();
        boolean add = snapshot.queuedBatches() > 0;
        button.setIcon(add ? UiIcon.QUEUE_ADD : count == 1 ? UiIcon.MAKE_ONE : UiIcon.START);
        button.setMessage(count == 1 ? MachineReadout.ui(add ? "add_one" : "make_one")
                : tr(add ? "batch.add" : "batch.make", count > 0 ? Integer.toString(count) : "–"));
        button.active = count > 0;
        setTextColor(count > 0 ? UiPalette.TEXT : UiPalette.WARNING);
        var tip = (space == 0 ? tr("batch.full", MachineRunState.MAX_QUEUED_BATCHES) : tr("batch.range", space)).copy();
        if (count > 0) {
            var p = snapshot.preview();
            if (p.outputKind().equals("item")) {
                tip.append("\n").append(tr("order_amount", number((long) count * p.outputCount()), SubstanceNames.item(p.outputId())));
            } else if (p.outputKind().equals("fluid")) {
                tip.append("\n").append(tr("batch.fluid", number((long) count * p.outputCount()), SubstanceNames.fluid(p.outputId())));
            } else {
                for (var output : p.outputs()) {
                    if (output.required() <= Long.MAX_VALUE / count) {
                        tip.append("\n").append(tr("order_amount", number(output.required() * count), MachineReadout.name(output)));
                    }
                }
            }
            if (add && !snapshot.running()) tip.append("\n").append(tr("batch.paused"));
        }
        setTooltip(Tooltip.create(tip));
        button.setTooltip(Tooltip.create(tip));
    }

    void background(GuiGraphicsExtractor graphics) {
        if (!visible) return;
        ScreenChrome.inset(graphics, left, top, WIDTH, 18);
        graphics.text(font, "×", left + 4, top + 5, UiPalette.MUTED, false);
    }

    boolean click(Screen screen, MouseButtonEvent event) {
        if (event.button() != 0 || !visible || !active || isFocused()
                || event.x() < left || event.x() >= left + WIDTH || event.y() < top || event.y() >= top + 18) return false;
        screen.setFocused(this);
        moveCursorToEnd(false);
        setHighlightPos(0);
        return true;
    }

    boolean handleKey(Screen screen, KeyEvent event, Runnable submit) {
        if (!visible || !active || !isFocused()) return false;
        switch (event.key()) {
            case GLFW.GLFW_KEY_TAB -> { return false; }
            case GLFW.GLFW_KEY_ESCAPE -> reset(screen);
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> {
                submit.run();
            }
            default -> keyPressed(event);
        }
        return true;
    }
}
