package dev.latrox.rematter.content;

import java.util.ArrayDeque;
import java.util.List;

/** Rolling minute of completed game seconds for one loaded network. No world writes or per-tick allocations. */
public final class QuantumStatistics {
    public static final int SECONDS = 60;
    public static final int TICKS = 20;
    public record Second(long input, long output, long charging) {}

    private final ArrayDeque<Second> completed = new ArrayDeque<>(SECONDS);
    private int ticks;
    private long input, output, charging;

    void record(long received, long delivered, long charged) {
        input = add(input, received);
        output = add(output, delivered);
        charging = add(charging, charged);
        if (++ticks != TICKS) return;
        if (completed.size() == SECONDS) completed.removeFirst();
        completed.addLast(new Second(input, output, charging));
        ticks = 0;
        input = output = charging = 0;
    }

    private static long add(long total, long value) {
        return total + Math.clamp(value, 0L, Long.MAX_VALUE - total);
    }

    List<Second> history() { return List.copyOf(completed); }
}
