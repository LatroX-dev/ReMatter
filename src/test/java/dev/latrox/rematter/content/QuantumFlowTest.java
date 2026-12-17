package dev.latrox.rematter.content;

import static org.junit.jupiter.api.Assertions.assertEquals;

import net.neoforged.neoforge.transfer.transaction.Transaction;
import org.junit.jupiter.api.Test;

class QuantumFlowTest {
    @Test void abortedProbesNeverAffectReadingsOrRateLimits() {
        var flow = new QuantumFlow();
        try (var tx = Transaction.openRoot()) {
            flow.record(5, 400, tx);
            try (var child = Transaction.open(tx)) {
                flow.record(5, 300, child);
                assertEquals(300, flow.allowance(5, 1000, true));
            }
            assertEquals(600, flow.allowance(5, 1000, true));
            try (var child = Transaction.open(tx)) {
                flow.record(5, 125, child);
                child.commit();
            }
            assertEquals(525, flow.input(5));
        }
        assertEquals(0, flow.input(5));
        assertEquals(1000, flow.allowance(5, 1000, false));
    }

    @Test void customLimitAndDirectionAreSharedUntilTheNextTick() {
        var flow = new QuantumFlow();
        try (var tx = Transaction.openRoot()) {
            flow.record(15, -48, tx);
            flow.record(15, -12, tx);
            tx.commit();
        }
        assertEquals(-60, flow.rate(15));
        assertEquals(4, flow.allowance(15, 64, false));
        assertEquals(0, flow.allowance(15, 32, false));
        assertEquals(0, flow.allowance(15, 0, true));
        assertEquals(64, flow.allowance(16, 64, true));
        assertEquals(0, flow.rate(16));
    }

    @Test void unlimitedFitsNeoForgeAndControllerTotalsUseLongs() {
        var flow = new QuantumFlow();
        try (var tx = Transaction.openRoot()) {
            flow.record(44, Integer.MAX_VALUE, tx);
            assertEquals(0, flow.allowance(44, 0, true));
            flow.record(44, Integer.MAX_VALUE, tx);
            flow.record(44, -Integer.MAX_VALUE, tx);
            tx.commit();
        }
        assertEquals(4294967294L, flow.input(44));
        assertEquals(2147483647L, flow.output(44));
        assertEquals(Integer.MAX_VALUE, flow.allowance(45, 0, false));
    }

    @Test void chargingGroupsAreDisjointForEveryHotbarSelection() {
        for (int selected = 0; selected < 9; selected++) {
            assertEquals(0, QuantumCharger.group(-1, selected));
            for (int slot = 0; slot < 9; slot++) assertEquals(slot == selected ? 1 : 32, QuantumCharger.group(slot, selected));
            for (int slot = 9; slot < 36; slot++) assertEquals(2, QuantumCharger.group(slot, selected));
            for (int slot = 36; slot < 40; slot++) assertEquals(4, QuantumCharger.group(slot, selected));
            assertEquals(16, QuantumCharger.group(40, selected));
            assertEquals(0, QuantumCharger.group(41, selected));
            assertEquals(0, QuantumCharger.group(42, selected));
        }
    }
}
