package dev.latrox.rematter.client;

import static dev.latrox.rematter.client.QuantumScreen.*;
import static dev.latrox.rematter.client.UiPalette.*;
import static dev.latrox.rematter.content.QuantumStatistics.SECONDS;
import static dev.latrox.rematter.content.QuantumStatistics.TICKS;

import dev.latrox.rematter.network.QuantumPayload;
import dev.latrox.rematter.network.QuantumPayload.Sample;
import java.math.BigInteger;
import java.util.List;
import java.util.Locale;
import java.util.function.ToLongFunction;
import net.minecraft.network.chat.Component;

/** Three time-aligned traces share the same scale. Only complete game seconds contribute to the totals. */
final class QuantumStatisticsPanel {
    private static final int GRAPH = 94, TOP = 100, HEIGHT = 34, STEP = 2;
    private static final int WIDTH = SECONDS * STEP;
    private static final boolean FILLED = true;
    private record Trace(String name, UiIcon icon, int hue, ToLongFunction<Sample> read) {}
    private static final Trace[] TRACES = {
        new Trace("input", UiIcon.LOAD, IN, Sample::input),
        new Trace("machines", UiIcon.EJECT, OUT, Sample::output),
        new Trace("charging_rate", UiIcon.ENERGY, SKY, Sample::charging)
    };

    private final QuantumScreen s;
    private final BigInteger[] totals = new BigInteger[TRACES.length];
    private final long[] peaks = new long[TRACES.length];
    private List<Sample> samples;
    private long scale;
    private BigInteger balance;

    QuantumStatisticsPanel(QuantumScreen screen) { s = screen; }

    private void update(List<Sample> history) {
        if (history == samples) return;
        samples = history;
        scale = 1;
        for (int i = 0; i < TRACES.length; i++) {
            peaks[i] = 0;
            totals[i] = BigInteger.ZERO;
            for (var sample : samples) {
                long value = TRACES[i].read.applyAsLong(sample);
                peaks[i] = Math.max(peaks[i], value);
                totals[i] = totals[i].add(BigInteger.valueOf(value));
            }
            scale = Math.max(scale, peaks[i]);
        }
        balance = totals[0].subtract(totals[1]).subtract(totals[2]);
    }

    private static Component energy(BigInteger value) {
        return Quantities.energy(String.format(Locale.ROOT, "%,d", value));
    }

    private static Component average(BigInteger amount, int seconds) {
        int ticks = Math.max(1, seconds) * TICKS;
        return tr("rate", String.format(Locale.ROOT, "%,.2f", amount.doubleValue() / ticks)
                .replaceFirst("\\.00$", "").replaceFirst("(\\.[0-9])0$", "$1"));
    }

    private int start() { return GRAPH + (SECONDS - samples.size()) * STEP; }
    private int sampleAt(int x) { return x < start() || x >= GRAPH + WIDTH ? -1 : (x - start()) / STEP; }

    void draw(QuantumPayload state, int mx, int my) {
        update(state.host().history());
        s.text(tr("average"), 12, 86, 74, MUTED);
        s.text(tr("period", samples.size(), SECONDS), GRAPH, 86, WIDTH, MUTED);
        s.right(tr("total"), 305, 86, 85, MUTED);
        int selected = my >= TOP && my < TOP + TRACES.length * HEIGHT ? sampleAt(mx) : -1;
        for (int i = 0; i < TRACES.length; i++) {
            int y = TOP + i * HEIGHT;
            Trace t = TRACES[i];
            s.inset(9, y, 302, HEIGHT - 2);
            s.icon(t.icon, 13, y + 3, t.hue);
            s.text(tr(t.name), 32, y + 7, 57, TEXT);
            s.text(average(totals[i], samples.size()), 16, y + 20, 72, t.hue);
            s.right(energy(totals[i]), 304, y + 12, 83, TEXT);
            int floor = y + HEIGHT - 7;
            s.line(GRAPH, floor, WIDTH, BORDER);
            for (int x = GRAPH; x < GRAPH + WIDTH; x += 10 * STEP) {
                s.g.fill(x, y + 4, x + 1, floor, PANEL);
            }
            for (int j = 0; j < samples.size(); j++) {
                int x = start() + j * STEP;
                long value = t.read.applyAsLong(samples.get(j));
                int height = value == 0 ? 0 : Math.max(1, (int) Math.round((HEIGHT - 12) * ((double) value / scale)));
                if (FILLED && height > 0) s.g.fill(x, floor - height, x + STEP, floor, mix(RECESS, t.hue, .32f));
                if (j == selected) s.g.fill(x, y + 4, x + STEP, floor, SLOT_EDGE);
                s.line(x, floor - height, STEP, j == selected ? WHITE : t.hue);
            }
        }
        s.icon(UiIcon.STOCK, 10, 207, MUTED);
        s.text(tr(samples.isEmpty() ? "collecting" : "balance"), 31, 211, 147, MUTED);
        if (!samples.isEmpty()) s.right(energy(balance), 305, 211, 125, balance.signum() < 0 ? OUT : IN);
    }

    void hint(List<Component> lines, QuantumPayload state, int x, int y) {
        update(state.host().history());
        if (y < 82 || y > 227) return;
        if (y < TOP) { lines.add(tr("period_hint")); return; }
        if (samples.isEmpty()) { lines.add(tr("collecting")); return; }
        int row = (y - TOP) / HEIGHT;
        if (row >= TRACES.length) {
            lines.add(tr("metric_3"));
            lines.add(energy(balance));
            return;
        }
        int index = sampleAt(x);
        if (index >= 0) {
            lines.add(tr("sample", samples.size() - index));
            for (var trace : TRACES) {
                long amount = trace.read.applyAsLong(samples.get(index));
                lines.add(tr(trace.name).copy().append("  ").append(Quantities.energy(Quantities.number(amount))));
            }
        } else {
            lines.add(tr("metric_" + row));
            lines.add(tr("average").copy().append("  ").append(average(totals[row], samples.size())));
            lines.add(tr("peak").copy().append("  ").append(average(BigInteger.valueOf(peaks[row]), 1)));
            lines.add(tr("total").copy().append("  ").append(energy(totals[row])));
        }
    }
}
