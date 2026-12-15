package dev.latrox.rematter.content;

import dev.latrox.rematter.content.PipeRouting.Target;
import java.util.ArrayList;
import java.util.List;

/** Shared priority ordering and re-entry guard across all three transport media. */
final class PipeDistribution {
    private PipeDistribution() {}

    static final int MAX_EXTRACT_CANDIDATES = 16;
    static final int PRIORITY_BUCKETS = PipeConnectorConfig.MAX_PRIORITY - PipeConnectorConfig.MIN_PRIORITY + 1;
    private static final ThreadLocal<Boolean> ROUTING = ThreadLocal.withInitial(() -> false);

    static boolean routing() { return Boolean.TRUE.equals(ROUTING.get()); }
    static void enter() { ROUTING.set(true); }
    static void exit() { ROUTING.set(false); }

    record OrderedSink(Target route, int nextCursor, int tierSize) {}

    static List<OrderedSink> orderSinksByDistribution(
            List<Target> sinks, PipeDistributionMode mode, java.util.function.BiFunction<Integer, Integer, Integer> cursorByPriorityAndLen) {
        if (sinks.isEmpty()) return List.of();
        var out = new ArrayList<OrderedSink>(sinks.size());
        int i = 0;
        while (i < sinks.size()) {
            int prio = sinks.get(i).priority();
            int j = i + 1;
            while (j < sinks.size() && sinks.get(j).priority() == prio) j++;
            int len = j - i;
            switch (mode) {
                case NEAREST_FIRST -> {
                    for (int k = 0; k < len; k++) {
                        out.add(new OrderedSink(sinks.get(i + k), 0, 0));
                    }
                }
                case FARTHEST_FIRST -> {
                    for (int k = len - 1; k >= 0; k--) {
                        out.add(new OrderedSink(sinks.get(i + k), 0, 0));
                    }
                }
                case ROUND_ROBIN -> {
                    int start = Math.floorMod(cursorByPriorityAndLen.apply(prio, len), len);
                    for (int k = 0; k < len; k++) {
                        int localIdx = (start + k) % len;
                        out.add(new OrderedSink(sinks.get(i + localIdx), (localIdx + 1) % len, len));
                    }
                }
            }
            i = j;
        }
        return out;
    }

    static int priorityBucket(int priority) {
        return Math.clamp(priority, PipeConnectorConfig.MIN_PRIORITY, PipeConnectorConfig.MAX_PRIORITY)
                - PipeConnectorConfig.MIN_PRIORITY;
    }
}
