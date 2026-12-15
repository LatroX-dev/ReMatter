package dev.latrox.rematter.content.monitor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Stable prefix of a sorted display list. A panel shows at most six rows, so insertion into
 * the visible prefix avoids retaining and sorting the complete network on every sample.
 */
public final class MonitorRows<T> {
    private final int limit;
    private final Comparator<? super T> order;
    private final ArrayList<T> rows;

    public MonitorRows(int limit, Comparator<? super T> order) {
        if (limit < 1) throw new IllegalArgumentException("Empty monitor");
        this.limit = limit;
        this.order = order;
        rows = new ArrayList<>(limit);
    }

    public void offer(T value) {
        int position = rows.size();
        while (position > 0 && order.compare(value, rows.get(position - 1)) < 0) position--;
        if (position == limit) return;
        if (rows.size() == limit) rows.removeLast();
        rows.add(position, value);
    }

    public List<T> visible() {
        return List.copyOf(rows);
    }
}
