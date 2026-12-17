package dev.latrox.rematter.client;

import dev.latrox.rematter.primal.PrimalPricing;

/** Client-side draft rules matching CONVERT_SELECT and the server's price quote. */
final class PrimalOutputAmount {
    static final long STEP = PrimalPricing.MINIMUM_OUTPUT;
    static final long MAX = 8_000;

    private PrimalOutputAmount() {}

    /** Zero marks an incomplete or invalid draft and must never be submitted. */
    static long parse(String text) {
        if (text.isEmpty() || text.length() > 4) return 0;
        long amount = 0;
        for (int i = 0; i < text.length(); i++) {
            char digit = text.charAt(i);
            if (digit < '0' || digit > '9') return 0;
            amount = amount * 10 + digit - '0';
        }
        return amount >= STEP && amount <= MAX && amount % STEP == 0 ? amount : 0;
    }
}
