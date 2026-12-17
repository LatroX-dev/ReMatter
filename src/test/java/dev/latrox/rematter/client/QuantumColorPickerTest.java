package dev.latrox.rematter.client;

import static dev.latrox.rematter.client.QuantumColorPicker.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.latrox.rematter.content.QuantumColor;
import java.util.List;
import org.junit.jupiter.api.Test;

final class QuantumColorPickerTest {
    @Test void hexAcceptsPastedOrTypedRgbIncludingBlackAndLeadingZeroes() {
        for (String value : List.of("000000", "000001", "0aBcDe", "FEff04", "FFFFFF")) {
            int expected = Integer.parseInt(value, 16);
            assertEquals(expected, parse(value));
            assertEquals(expected, parse("#" + value));
            assertEquals("#" + value.toUpperCase(java.util.Locale.ROOT), format(expected));
            int color = QuantumNetworkColors.custom(expected);
            assertTrue(QuantumColor.custom(color));
            assertEquals(expected, QuantumNetworkColors.rgb(color));
        }
    }

    @Test void incompleteInvalidAndAlphaValuesCannotBeApplied() {
        for (String value : List.of("", "#", "ABC", "12345", "#12345", "##12345", "1234567", "AA000000",
                "#000000FF", "0x0000", "FFFFFG", "ABCDEF ", " 01234", "-00001", "+00001", "１２３４５６")) {
            assertEquals(-1, parse(value), value);
        }
    }

    @Test void allChannelValuesAreReachableWithoutChangingTheOtherTwo() {
        int initial = parse("#AB04CF");
        for (int channel = 0; channel < 3; channel++) {
            for (int value = 0; value < 256; value++) {
                int rgb = replace(initial, channel, value);
                for (int other = 0; other < 3; other++) {
                    assertEquals(channel == other ? value : component(initial, other), component(rgb, other));
                }
                assertEquals(rgb, parse(format(rgb)));
            }
            assertEquals(0, component(replace(initial, channel, -1), channel));
            assertEquals(255, component(replace(initial, channel, 256), channel));
        }
    }

    @Test void draggingPastEitherEndClampsAndTheSliderIsMonotonic() {
        assertEquals(0, slider(-100));
        assertEquals(0, slider(80));
        assertEquals(128, slider(159.5));
        assertEquals(255, slider(239));
        assertEquals(255, slider(500));
        for (int x = 80; x < 239; x++) assertTrue(slider(x) < slider(x + 1));
    }
}
