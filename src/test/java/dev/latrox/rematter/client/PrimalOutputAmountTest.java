package dev.latrox.rematter.client;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.latrox.rematter.primal.PrimalPricing;
import org.junit.jupiter.api.Test;

class PrimalOutputAmountTest {
    @Test void acceptsEveryServerStepWithinTheConverterLimit() {
        int accepted = 0;
        for (int i = 0; i <= 10_000; i++) {
            long expected = i >= 250 && i <= 8_000 && i % PrimalPricing.MINIMUM_OUTPUT == 0 ? i : 0;
            long parsed = PrimalOutputAmount.parse(Integer.toString(i));
            assertEquals(expected, parsed, "input " + i);
            if (parsed > 0) accepted++;
        }
        assertEquals(32, accepted);
    }

    @Test void refusesIncompleteNonDecimalAndOversizedDraftsWithoutRounding() {
        for (String invalid : new String[]{"", "25", "0", "249", "251", "7999", "8001", "8250", "80000",
                "02500", "-250", "+250", " 250", "250 ", "2.5", "1,000", "250u", "２５０", "9999999999999999999999"}) {
            assertEquals(0, PrimalOutputAmount.parse(invalid), invalid);
        }
        assertEquals(250, PrimalOutputAmount.parse("0250"));
    }
}
