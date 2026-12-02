package dev.latrox.rematter.client;

import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import org.jspecify.annotations.Nullable;

/**
 * Keeps text inputs unfocused until the player explicitly clicks into them,
 * clears focus when clicking outside the input, and keeps {@link Screen#getFocused()}
 * synchronized with {@link EditBox#isFocused()} so re-clicking always works.
 */
final class TextInputFocus {
    private TextInputFocus() {}

    static void blur(@Nullable Screen screen, @Nullable EditBox box) {
        if (box == null) return;
        if (screen != null && screen.getFocused() == box) {
            screen.setFocused(null);
        } else if (box.isFocused()) {
            box.setFocused(false);
        }
    }

    static void blurAny(@Nullable Screen screen) {
        if (screen != null && screen.getFocused() instanceof EditBox) {
            screen.setFocused(null);
        }
    }

    static void beforeMouseClick(Screen screen, MouseButtonEvent event) {
        if (screen.getFocused() instanceof EditBox box
                && (!box.isFocused() || !box.isMouseOver(event.x(), event.y()))) {
            screen.setFocused(null);
        }
    }

    static boolean clickInset(Screen screen, @Nullable EditBox box, MouseButtonEvent event,
                              int x, int y, int width, int height) {
        if (event.button() != 0 || box == null || !box.visible || !box.active) return false;
        double mx = event.x(), my = event.y();
        if (mx < x || mx >= x + width || my < y || my >= y + height) return false;
        if (box.isMouseOver(mx, my)) return false;
        var child = screen.getChildAt(mx, my);
        if (child.isPresent() && child.get() != box) return false;
        boolean alreadyFocused = screen.getFocused() == box && box.isFocused();
        if (screen.getFocused() == box && !box.isFocused()) {
            screen.setFocused(null);
        }
        if (!alreadyFocused) {
            screen.setFocused(box);
        }
        if (mx < box.getX()) {
            box.moveCursorToStart(event.hasShiftDown());
        } else if (mx >= box.getX() + box.getWidth() || !alreadyFocused) {
            box.moveCursorToEnd(event.hasShiftDown());
        }
        return true;
    }

    static boolean clickSearchInset(Screen screen, @Nullable EditBox box, MouseButtonEvent event,
                                    int x, int y, int width, int height) {
        if (event.button() == 1) {
            if (box == null || !box.visible || !box.active) return false;
            double mx = event.x(), my = event.y();
            if (mx < x || mx >= x + width || my < y || my >= y + height) return false;
            var child = screen.getChildAt(mx, my);
            if (child.isPresent() && child.get() != box) return false;
            if (screen.getFocused() instanceof EditBox other && other != box) {
                screen.setFocused(null);
            }
            if (!box.getValue().isEmpty()) {
                box.setValue("");
            }
            return true;
        }
        return clickInset(screen, box, event, x, y, width, height);
    }
}
