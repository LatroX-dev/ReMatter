package dev.latrox.rematter.client;

import dev.latrox.rematter.content.QuantumColor;
import dev.latrox.rematter.content.QuantumControllerBlockEntity;
import org.junit.jupiter.api.Test;

import dev.latrox.rematter.content.QuantumColor;
import static dev.latrox.rematter.client.UiPalette.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class QuantumNetworkColorsTest {
    @Test void linkedInlaysUseTheSameSwatchAsBothScreens() {
        int[] savedOrder = {BLUE, NETWORK_VIOLET, NETWORK_LILAC, EMBER,
                NETWORK_ORANGE, NETWORK_AMBER, NETWORK_GREEN, NETWORK_TURQUOISE};
        assertEquals(QuantumControllerBlockEntity.COLOR_COUNT, savedOrder.length);
        for (int i = 0; i < savedOrder.length; i++) {
            assertEquals(savedOrder[i], QuantumNetworkColors.argb(i));
            assertEquals(rgb(savedOrder[i]), QuantumNetworkColors.rgb(i));
            for (int layer = 0; layer < QuantumNetworkColors.INLAY_LAYERS; layer++) {
                assertEquals(savedOrder[i], QuantumNetworkColors.inlay(layer, i));
            }
        }
    }

    @Test void allPairsRemainDistinctOnTheConnectorAndInLightenedNetworkLabels() {
        for (int i = 0; i < QuantumControllerBlockEntity.COLOR_COUNT; i++) {
            int first = QuantumNetworkColors.argb(i);
            assertTrue(contrast(first, RECESS) >= 4.5, "Dark selection mark on swatch " + i);
            assertTrue(contrast(tint(first, .35f), BACKGROUND) >= 4.5, "Network label " + i);
            for (int j = 0; j < i; j++) {
                int second = QuantumNetworkColors.argb(j);
                assertTrue(distance(first, second) >= .15, "Swatches " + i + " and " + j);
                assertTrue(distance(tint(first, .42f), tint(second, .42f)) >= .085, "Labels " + i + " and " + j);
            }
        }
    }

    private static double linear(int value) {
        double x = (value & 255) / 255.0;
        return x <= .04045 ? x / 12.92 : Math.pow((x + .055) / 1.055, 2.4);
    }

    private static double luminance(int color) {
        return .2126 * linear(color >> 16) + .7152 * linear(color >> 8) + .0722 * linear(color);
    }

    private static double contrast(int light, int dark) {
        return (luminance(light) + .05) / (luminance(dark) + .05);
    }

    // Measure perceptual separation in OKLab. Similar RGB distances can hide close neighbours.
    private static double[] oklab(int color) {
        double r = linear(color >> 16), g = linear(color >> 8), b = linear(color);
        double l = Math.cbrt(.4122214708 * r + .5363325363 * g + .0514459929 * b);
        double m = Math.cbrt(.2119034982 * r + .6806995451 * g + .1073969566 * b);
        double s = Math.cbrt(.0883024619 * r + .2817188376 * g + .6299787005 * b);
        return new double[]{.2104542553 * l + .7936177850 * m - .0040720468 * s,
                1.9779984951 * l - 2.4285922050 * m + .4505937099 * s,
                .0259040371 * l + .7827717662 * m - .8086757660 * s};
    }

    private static double distance(int first, int second) {
        var a = oklab(first);
        var b = oklab(second);
        return Math.hypot(a[0] - b[0], Math.hypot(a[1] - b[1], a[2] - b[2]));
    }

    @Test void customTintsPreserveAllChannelsOnBothLayers() {
        for (int color : new int[]{0, 0xffffff, 0x123456, 0xff6ad5, 0x0000ff, 0xff0000, 0x00ff00}) {
            int value = QuantumNetworkColors.custom(color);
            assertTrue(QuantumColor.valid(value));
            assertEquals(color, QuantumNetworkColors.rgb(value));
            for (int layer = 0; layer < QuantumNetworkColors.INLAY_LAYERS; layer++) {
                assertEquals(withAlpha(color, 255), QuantumNetworkColors.inlay(layer, value));
            }
        }
    }

    @Test void missingColorsAndInactiveLayersStayNeutral() {
        assertEquals(BORDER, QuantumNetworkColors.argb(-1));
        assertEquals(BORDER, QuantumNetworkColors.argb(QuantumControllerBlockEntity.COLOR_COUNT));
        for (int layer = 0; layer < 2; layer++) {
            assertEquals(SLOT_EDGE, QuantumNetworkColors.inlay(layer, -1));
            assertEquals(SLOT_EDGE, QuantumNetworkColors.inlay(layer, 8));
        }
        assertEquals(SLOT_EDGE, QuantumNetworkColors.inlay(-1, 0));
        assertEquals(SLOT_EDGE, QuantumNetworkColors.inlay(QuantumNetworkColors.INLAY_LAYERS, 0));
    }
}
