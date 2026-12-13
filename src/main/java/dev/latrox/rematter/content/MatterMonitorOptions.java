package dev.latrox.rematter.content;

import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.jspecify.annotations.Nullable;

/**
 * Extended display, Ore-Gen chart, wall grid, list, and alert options for a {@link MatterMonitorBlockEntity}.
 * Immutable and backward-compatible with Rev 6 saves and Configuration Cards (missing keys default to {@link #DEFAULT}).
 */
public record MatterMonitorOptions(
        boolean showHeader,
        AccentTheme accentTheme,
        ValueFormat valueFormat,
        boolean showTrend,
        TextDensity textDensity,
        boolean showGraph,
        GraphScale graphScale,
        GraphWindow graphWindow,
        int gridWidth,
        int gridHeight,
        boolean lockInWorldCycle,
        ListSort listSort,
        int maxListRows,
        RedstoneAlertRule redstoneRule,
        boolean alertPulse) {

    public static final int MIN_LIST_ROWS = 3;
    public static final int MAX_LIST_ROWS = MatterMonitorWall.MAX_WATCHLIST;

    public static final MatterMonitorOptions DEFAULT = new MatterMonitorOptions(
            true, AccentTheme.AUTO, ValueFormat.BOTH, true, TextDensity.NORMAL,
            true, GraphScale.FIXED_100, GraphWindow.NORMAL,
            0, 0, false, ListSort.HIGHEST, MAX_LIST_ROWS,
            RedstoneAlertRule.WARN_AND_CRIT, false);

    public enum AccentTheme {
        AUTO("auto"),
        CYAN("cyan"),
        GREEN("green"),
        AMBER("amber"),
        RED("red"),
        VIOLET("violet"),
        BLUE("blue"),
        WHITE("white");

        private final String id;
        AccentTheme(String id) { this.id = id; }
        public String id() { return id; }
        public AccentTheme next() { var v = values(); return v[(ordinal() + 1) % v.length]; }
        public AccentTheme previous() { var v = values(); return v[Math.floorMod(ordinal() - 1, v.length)]; }
        public static @Nullable AccentTheme tryLoad(@Nullable String raw) {
            if (raw == null || raw.isEmpty()) return null;
            for (var v : values()) {
                if (v.id.equalsIgnoreCase(raw) || v.name().equalsIgnoreCase(raw)) return v;
            }
            return null;
        }
        public static AccentTheme load(@Nullable String raw) {
            var parsed = tryLoad(raw);
            return parsed != null ? parsed : AUTO;
        }
    }

    public enum ValueFormat {
        BOTH("both"),
        AMOUNT_ONLY("amount"),
        PERCENT_ONLY("percent");

        private final String id;
        ValueFormat(String id) { this.id = id; }
        public String id() { return id; }
        public ValueFormat next() { var v = values(); return v[(ordinal() + 1) % v.length]; }
        public ValueFormat previous() { var v = values(); return v[Math.floorMod(ordinal() - 1, v.length)]; }
        public static @Nullable ValueFormat tryLoad(@Nullable String raw) {
            if (raw == null || raw.isEmpty()) return null;
            for (var v : values()) {
                if (v.id.equalsIgnoreCase(raw) || v.name().equalsIgnoreCase(raw)) return v;
            }
            return null;
        }
        public static ValueFormat load(@Nullable String raw) {
            var parsed = tryLoad(raw);
            return parsed != null ? parsed : BOTH;
        }
    }

    public enum TextDensity {
        COMPACT("compact", 0.82F),
        NORMAL("normal", 1.00F),
        LARGE("large", 1.22F);

        private final String id;
        private final float scaleFactor;
        TextDensity(String id, float scaleFactor) { this.id = id; this.scaleFactor = scaleFactor; }
        public String id() { return id; }
        public float scaleFactor() { return scaleFactor; }
        public TextDensity next() { var v = values(); return v[(ordinal() + 1) % v.length]; }
        public TextDensity previous() { var v = values(); return v[Math.floorMod(ordinal() - 1, v.length)]; }
        public static @Nullable TextDensity tryLoad(@Nullable String raw) {
            if (raw == null || raw.isEmpty()) return null;
            for (var v : values()) {
                if (v.id.equalsIgnoreCase(raw) || v.name().equalsIgnoreCase(raw)) return v;
            }
            return null;
        }
        public static TextDensity load(@Nullable String raw) {
            var parsed = tryLoad(raw);
            return parsed != null ? parsed : NORMAL;
        }
    }

    public enum GraphScale {
        FIXED_100("fixed"),
        AUTO_ZOOM("auto");

        private final String id;
        GraphScale(String id) { this.id = id; }
        public String id() { return id; }
        public GraphScale next() { var v = values(); return v[(ordinal() + 1) % v.length]; }
        public static @Nullable GraphScale tryLoad(@Nullable String raw) {
            if (raw == null || raw.isEmpty()) return null;
            for (var v : values()) {
                if (v.id.equalsIgnoreCase(raw) || v.name().equalsIgnoreCase(raw)) return v;
            }
            return null;
        }
        public static GraphScale load(@Nullable String raw) {
            var parsed = tryLoad(raw);
            return parsed != null ? parsed : FIXED_100;
        }
    }

    /** Sample cadence (exact multiples of the 20-tick monitor poll) yielding ~25s, ~1.2m, or ~10m across 24 points. */
    public enum GraphWindow {
        FAST("fast", 20L),
        NORMAL("normal", 60L),
        SLOW("slow", 500L);

        private final String id;
        private final long sampleIntervalTicks;
        GraphWindow(String id, long sampleIntervalTicks) {
            this.id = id;
            this.sampleIntervalTicks = sampleIntervalTicks;
        }
        public String id() { return id; }
        public long sampleIntervalTicks() { return sampleIntervalTicks; }
        public GraphWindow next() { var v = values(); return v[(ordinal() + 1) % v.length]; }
        public GraphWindow previous() { var v = values(); return v[Math.floorMod(ordinal() - 1, v.length)]; }
        public static @Nullable GraphWindow tryLoad(@Nullable String raw) {
            if (raw == null || raw.isEmpty()) return null;
            for (var v : values()) {
                if (v.id.equalsIgnoreCase(raw) || v.name().equalsIgnoreCase(raw)) return v;
            }
            return null;
        }
        public static GraphWindow load(@Nullable String raw) {
            var parsed = tryLoad(raw);
            return parsed != null ? parsed : NORMAL;
        }
    }

    public enum ListSort {
        HIGHEST("highest"),
        LOWEST("lowest"),
        NAME("name");

        private final String id;
        ListSort(String id) { this.id = id; }
        public String id() { return id; }
        public ListSort next() { var v = values(); return v[(ordinal() + 1) % v.length]; }
        public ListSort previous() { var v = values(); return v[Math.floorMod(ordinal() - 1, v.length)]; }
        public static @Nullable ListSort tryLoad(@Nullable String raw) {
            if (raw == null || raw.isEmpty()) return null;
            for (var v : values()) {
                if (v.id.equalsIgnoreCase(raw) || v.name().equalsIgnoreCase(raw)) return v;
            }
            return null;
        }
        public static ListSort load(@Nullable String raw) {
            var parsed = tryLoad(raw);
            return parsed != null ? parsed : HIGHEST;
        }
    }

    public enum RedstoneAlertRule {
        WARN_AND_CRIT("warn_crit"),
        CRIT_ONLY("crit_only"),
        INVERTED("inverted");

        private final String id;
        RedstoneAlertRule(String id) { this.id = id; }
        public String id() { return id; }
        public RedstoneAlertRule next() { var v = values(); return v[(ordinal() + 1) % v.length]; }
        public RedstoneAlertRule previous() { var v = values(); return v[Math.floorMod(ordinal() - 1, v.length)]; }
        public static @Nullable RedstoneAlertRule tryLoad(@Nullable String raw) {
            if (raw == null || raw.isEmpty()) return null;
            for (var v : values()) {
                if (v.id.equalsIgnoreCase(raw) || v.name().equalsIgnoreCase(raw)) return v;
            }
            return null;
        }
        public static RedstoneAlertRule load(@Nullable String raw) {
            var parsed = tryLoad(raw);
            return parsed != null ? parsed : WARN_AND_CRIT;
        }
    }

    public MatterMonitorOptions {
        accentTheme = accentTheme == null ? AccentTheme.AUTO : accentTheme;
        valueFormat = valueFormat == null ? ValueFormat.BOTH : valueFormat;
        textDensity = textDensity == null ? TextDensity.NORMAL : textDensity;
        graphScale = graphScale == null ? GraphScale.FIXED_100 : graphScale;
        graphWindow = graphWindow == null ? GraphWindow.NORMAL : graphWindow;
        listSort = listSort == null ? ListSort.HIGHEST : listSort;
        redstoneRule = redstoneRule == null ? RedstoneAlertRule.WARN_AND_CRIT : redstoneRule;
        maxListRows = Math.clamp(maxListRows, MIN_LIST_ROWS, MAX_LIST_ROWS);
        if (gridWidth <= 0 || gridHeight <= 0) {
            gridWidth = 0;
            gridHeight = 0;
        } else {
            gridWidth = Math.clamp(gridWidth, 1, MatterMonitorWall.MAX_WIDTH);
            gridHeight = Math.clamp(gridHeight, 1, MatterMonitorWall.MAX_HEIGHT);
        }
    }

    public boolean hasExplicitGrid() { return gridWidth > 0 && gridHeight > 0; }
    public boolean isDefault() { return equals(DEFAULT); }

    public MatterMonitorOptions withShowHeader(boolean v) {
        return new MatterMonitorOptions(v, accentTheme, valueFormat, showTrend, textDensity, showGraph, graphScale, graphWindow, gridWidth, gridHeight, lockInWorldCycle, listSort, maxListRows, redstoneRule, alertPulse);
    }
    public MatterMonitorOptions withAccentTheme(AccentTheme v) {
        return new MatterMonitorOptions(showHeader, v, valueFormat, showTrend, textDensity, showGraph, graphScale, graphWindow, gridWidth, gridHeight, lockInWorldCycle, listSort, maxListRows, redstoneRule, alertPulse);
    }
    public MatterMonitorOptions withValueFormat(ValueFormat v) {
        return new MatterMonitorOptions(showHeader, accentTheme, v, showTrend, textDensity, showGraph, graphScale, graphWindow, gridWidth, gridHeight, lockInWorldCycle, listSort, maxListRows, redstoneRule, alertPulse);
    }
    public MatterMonitorOptions withShowTrend(boolean v) {
        return new MatterMonitorOptions(showHeader, accentTheme, valueFormat, v, textDensity, showGraph, graphScale, graphWindow, gridWidth, gridHeight, lockInWorldCycle, listSort, maxListRows, redstoneRule, alertPulse);
    }
    public MatterMonitorOptions withTextDensity(TextDensity v) {
        return new MatterMonitorOptions(showHeader, accentTheme, valueFormat, showTrend, v, showGraph, graphScale, graphWindow, gridWidth, gridHeight, lockInWorldCycle, listSort, maxListRows, redstoneRule, alertPulse);
    }
    public MatterMonitorOptions withShowGraph(boolean v) {
        return new MatterMonitorOptions(showHeader, accentTheme, valueFormat, showTrend, textDensity, v, graphScale, graphWindow, gridWidth, gridHeight, lockInWorldCycle, listSort, maxListRows, redstoneRule, alertPulse);
    }
    public MatterMonitorOptions withGraphScale(GraphScale v) {
        return new MatterMonitorOptions(showHeader, accentTheme, valueFormat, showTrend, textDensity, showGraph, v, graphWindow, gridWidth, gridHeight, lockInWorldCycle, listSort, maxListRows, redstoneRule, alertPulse);
    }
    public MatterMonitorOptions withGraphWindow(GraphWindow v) {
        return new MatterMonitorOptions(showHeader, accentTheme, valueFormat, showTrend, textDensity, showGraph, graphScale, v, gridWidth, gridHeight, lockInWorldCycle, listSort, maxListRows, redstoneRule, alertPulse);
    }
    public MatterMonitorOptions withGrid(int w, int h) {
        return new MatterMonitorOptions(showHeader, accentTheme, valueFormat, showTrend, textDensity, showGraph, graphScale, graphWindow, w, h, lockInWorldCycle, listSort, maxListRows, redstoneRule, alertPulse);
    }
    public MatterMonitorOptions withLockInWorldCycle(boolean v) {
        return new MatterMonitorOptions(showHeader, accentTheme, valueFormat, showTrend, textDensity, showGraph, graphScale, graphWindow, gridWidth, gridHeight, v, listSort, maxListRows, redstoneRule, alertPulse);
    }
    public MatterMonitorOptions withListSort(ListSort v) {
        return new MatterMonitorOptions(showHeader, accentTheme, valueFormat, showTrend, textDensity, showGraph, graphScale, graphWindow, gridWidth, gridHeight, lockInWorldCycle, v, maxListRows, redstoneRule, alertPulse);
    }
    public MatterMonitorOptions withMaxListRows(int v) {
        return new MatterMonitorOptions(showHeader, accentTheme, valueFormat, showTrend, textDensity, showGraph, graphScale, graphWindow, gridWidth, gridHeight, lockInWorldCycle, listSort, v, redstoneRule, alertPulse);
    }
    public MatterMonitorOptions withRedstoneRule(RedstoneAlertRule v) {
        return new MatterMonitorOptions(showHeader, accentTheme, valueFormat, showTrend, textDensity, showGraph, graphScale, graphWindow, gridWidth, gridHeight, lockInWorldCycle, listSort, maxListRows, v, alertPulse);
    }
    public MatterMonitorOptions withAlertPulse(boolean v) {
        return new MatterMonitorOptions(showHeader, accentTheme, valueFormat, showTrend, textDensity, showGraph, graphScale, graphWindow, gridWidth, gridHeight, lockInWorldCycle, listSort, maxListRows, redstoneRule, v);
    }

    /** Computes Redstone alarm strength according to {@code rule} (callers MUST still gate PUBLIC & ready!). */
    public static int alarmStrength(MatterMonitorBlockEntity.AlertLevel alert, RedstoneAlertRule rule) {
        RedstoneAlertRule r = rule == null ? RedstoneAlertRule.WARN_AND_CRIT : rule;
        return switch (r) {
            case WARN_AND_CRIT -> switch (alert) {
                case WARN -> 7;
                case CRIT -> 15;
                default -> 0;
            };
            case CRIT_ONLY -> alert == MatterMonitorBlockEntity.AlertLevel.CRIT ? 15 : 0;
            case INVERTED -> switch (alert) {
                case GOOD -> 15;
                case WARN -> 8;
                case CRIT, NONE -> 0;
            };
        };
    }

    /** Computes exact [minPct, maxPct] Y-axis range for the Ore-Gen chart (Fixed 0..100 or Auto-Zoom). */
    public static int[] computeChartBounds(byte[] samples, GraphScale scale) {
        if (scale != GraphScale.AUTO_ZOOM || samples == null || samples.length == 0) {
            return new int[]{0, 100};
        }
        int min = 100;
        int max = 0;
        for (byte b : samples) {
            int v = Math.clamp(b & 0xFF, 0, 100);
            if (v < min) min = v;
            if (v > max) max = v;
        }
        int span = max - min;
        int pad = Math.max(2, (span + 4) / 5);
        int lo = Math.max(0, min - pad);
        int hi = Math.min(100, max + pad);
        if (hi - lo < 10) {
            int mid = (min + max) / 2;
            lo = Math.max(0, mid - 5);
            hi = Math.min(100, lo + 10);
            if (hi - lo < 10) lo = Math.max(0, hi - 10);
        }
        return new int[]{lo, hi};
    }

    public void writeBuf(RegistryFriendlyByteBuf buf) {
        int flags = (showHeader ? 1 : 0)
                | (showTrend ? 2 : 0)
                | (showGraph ? 4 : 0)
                | (lockInWorldCycle ? 8 : 0)
                | (alertPulse ? 16 : 0);
        buf.writeVarInt(flags);
        buf.writeEnum(accentTheme);
        buf.writeEnum(valueFormat);
        buf.writeEnum(textDensity);
        buf.writeEnum(graphScale);
        buf.writeEnum(graphWindow);
        buf.writeVarInt(gridWidth);
        buf.writeVarInt(gridHeight);
        buf.writeEnum(listSort);
        buf.writeVarInt(maxListRows);
        buf.writeEnum(redstoneRule);
    }

    public static MatterMonitorOptions readBuf(RegistryFriendlyByteBuf buf) {
        int flags = buf.readVarInt();
        AccentTheme accent = buf.readEnum(AccentTheme.class);
        ValueFormat fmt = buf.readEnum(ValueFormat.class);
        TextDensity density = buf.readEnum(TextDensity.class);
        GraphScale scale = buf.readEnum(GraphScale.class);
        GraphWindow window = buf.readEnum(GraphWindow.class);
        int gw = buf.readVarInt();
        int gh = buf.readVarInt();
        ListSort sort = buf.readEnum(ListSort.class);
        int rows = buf.readVarInt();
        RedstoneAlertRule rule = buf.readEnum(RedstoneAlertRule.class);
        return new MatterMonitorOptions(
                (flags & 1) != 0, accent, fmt, (flags & 2) != 0, density,
                (flags & 4) != 0, scale, window, gw, gh,
                (flags & 8) != 0, sort, rows, rule, (flags & 16) != 0);
    }

    public void saveTo(ValueOutput output) {
        if (!showHeader) output.putBoolean("show_header", false);
        if (accentTheme != AccentTheme.AUTO) output.putString("accent_theme", accentTheme.id());
        if (valueFormat != ValueFormat.BOTH) output.putString("value_format", valueFormat.id());
        if (!showTrend) output.putBoolean("show_trend", false);
        if (textDensity != TextDensity.NORMAL) output.putString("text_density", textDensity.id());
        if (!showGraph) output.putBoolean("show_graph", false);
        if (graphScale != GraphScale.FIXED_100) output.putString("graph_scale", graphScale.id());
        if (graphWindow != GraphWindow.NORMAL) output.putString("graph_window", graphWindow.id());
        if (hasExplicitGrid()) {
            output.putInt("grid_w", gridWidth);
            output.putInt("grid_h", gridHeight);
        }
        if (lockInWorldCycle) output.putBoolean("lock_cycle", true);
        if (listSort != ListSort.HIGHEST) output.putString("list_sort", listSort.id());
        if (maxListRows != MAX_LIST_ROWS) output.putInt("max_rows", maxListRows);
        if (redstoneRule != RedstoneAlertRule.WARN_AND_CRIT) output.putString("redstone_rule", redstoneRule.id());
        if (alertPulse) output.putBoolean("alert_pulse", true);
    }

    public static MatterMonitorOptions loadLenient(CompoundTag raw) {
        int gw = raw.getIntOr("grid_w", 0);
        int gh = raw.getIntOr("grid_h", 0);
        return new MatterMonitorOptions(
                raw.getBooleanOr("show_header", true),
                AccentTheme.load(raw.getStringOr("accent_theme", "auto")),
                ValueFormat.load(raw.getStringOr("value_format", "both")),
                raw.getBooleanOr("show_trend", true),
                TextDensity.load(raw.getStringOr("text_density", "normal")),
                raw.getBooleanOr("show_graph", true),
                GraphScale.load(raw.getStringOr("graph_scale", "fixed")),
                GraphWindow.load(raw.getStringOr("graph_window", "normal")),
                gw, gh,
                raw.getBooleanOr("lock_cycle", false),
                ListSort.load(raw.getStringOr("list_sort", "highest")),
                raw.getIntOr("max_rows", MAX_LIST_ROWS),
                RedstoneAlertRule.load(raw.getStringOr("redstone_rule", "warn_crit")),
                raw.getBooleanOr("alert_pulse", false));
    }

    public void writeUpdateTag(CompoundTag tag) {
        if (!showHeader) tag.putBoolean("sh", false);
        if (accentTheme != AccentTheme.AUTO) tag.putString("at", accentTheme.id());
        if (valueFormat != ValueFormat.BOTH) tag.putString("vf", valueFormat.id());
        if (!showTrend) tag.putBoolean("st", false);
        if (textDensity != TextDensity.NORMAL) tag.putString("td", textDensity.id());
        if (!showGraph) tag.putBoolean("sg", false);
        if (graphScale != GraphScale.FIXED_100) tag.putString("gs", graphScale.id());
        if (graphWindow != GraphWindow.NORMAL) tag.putString("gw", graphWindow.id());
        if (hasExplicitGrid()) {
            tag.putInt("gx", gridWidth);
            tag.putInt("gy", gridHeight);
        }
        if (lockInWorldCycle) tag.putBoolean("lc", true);
        if (listSort != ListSort.HIGHEST) tag.putString("ls", listSort.id());
        if (maxListRows != MAX_LIST_ROWS) tag.putInt("mr", maxListRows);
        if (redstoneRule != RedstoneAlertRule.WARN_AND_CRIT) tag.putString("rr", redstoneRule.id());
        if (alertPulse) tag.putBoolean("ap", true);
    }

    public static MatterMonitorOptions readUpdateTag(ValueInput input) {
        return new MatterMonitorOptions(
                input.getBooleanOr("sh", true),
                AccentTheme.load(input.getStringOr("at", "auto")),
                ValueFormat.load(input.getStringOr("vf", "both")),
                input.getBooleanOr("st", true),
                TextDensity.load(input.getStringOr("td", "normal")),
                input.getBooleanOr("sg", true),
                GraphScale.load(input.getStringOr("gs", "fixed")),
                GraphWindow.load(input.getStringOr("gw", "normal")),
                input.getIntOr("gx", 0),
                input.getIntOr("gy", 0),
                input.getBooleanOr("lc", false),
                ListSort.load(input.getStringOr("ls", "highest")),
                input.getIntOr("mr", MAX_LIST_ROWS),
                RedstoneAlertRule.load(input.getStringOr("rr", "warn_crit")),
                input.getBooleanOr("ap", false));
    }

    public void writeCardNbt(CompoundTag tag) {
        if (!showHeader) tag.putBoolean("show_header", false);
        if (accentTheme != AccentTheme.AUTO) tag.putString("accent_theme", accentTheme.id());
        if (valueFormat != ValueFormat.BOTH) tag.putString("value_format", valueFormat.id());
        if (!showTrend) tag.putBoolean("show_trend", false);
        if (textDensity != TextDensity.NORMAL) tag.putString("text_density", textDensity.id());
        if (!showGraph) tag.putBoolean("show_graph", false);
        if (graphScale != GraphScale.FIXED_100) tag.putString("graph_scale", graphScale.id());
        if (graphWindow != GraphWindow.NORMAL) tag.putString("graph_window", graphWindow.id());
        if (hasExplicitGrid()) {
            tag.putInt("grid_w", gridWidth);
            tag.putInt("grid_h", gridHeight);
        }
        if (lockInWorldCycle) tag.putBoolean("lock_cycle", true);
        if (listSort != ListSort.HIGHEST) tag.putString("list_sort", listSort.id());
        if (maxListRows != MAX_LIST_ROWS) tag.putInt("max_rows", maxListRows);
        if (redstoneRule != RedstoneAlertRule.WARN_AND_CRIT) tag.putString("redstone_rule", redstoneRule.id());
        if (alertPulse) tag.putBoolean("alert_pulse", true);
    }

    /** Strict Configuration Card parser rejecting wrong tag types, unknown enum IDs, or out-of-range values. */
    public static @Nullable MatterMonitorOptions readCardNbtStrict(CompoundTag tag) {
        Boolean sh = readBool(tag, "show_header", true);
        Boolean st = readBool(tag, "show_trend", true);
        Boolean sg = readBool(tag, "show_graph", true);
        Boolean lc = readBool(tag, "lock_cycle", false);
        Boolean ap = readBool(tag, "alert_pulse", false);
        if (sh == null || st == null || sg == null || lc == null || ap == null) return null;

        String atRaw = readStr(tag, "accent_theme", "auto", 32);
        String vfRaw = readStr(tag, "value_format", "both", 32);
        String tdRaw = readStr(tag, "text_density", "normal", 32);
        String gsRaw = readStr(tag, "graph_scale", "fixed", 32);
        String gwRaw = readStr(tag, "graph_window", "normal", 32);
        String lsRaw = readStr(tag, "list_sort", "highest", 32);
        String rrRaw = readStr(tag, "redstone_rule", "warn_crit", 32);
        if (atRaw == null || vfRaw == null || tdRaw == null || gsRaw == null || gwRaw == null || lsRaw == null || rrRaw == null) {
            return null;
        }
        AccentTheme at = AccentTheme.tryLoad(atRaw);
        ValueFormat vf = ValueFormat.tryLoad(vfRaw);
        TextDensity td = TextDensity.tryLoad(tdRaw);
        GraphScale gs = GraphScale.tryLoad(gsRaw);
        GraphWindow gw = GraphWindow.tryLoad(gwRaw);
        ListSort ls = ListSort.tryLoad(lsRaw);
        RedstoneAlertRule rr = RedstoneAlertRule.tryLoad(rrRaw);
        if (at == null || vf == null || td == null || gs == null || gw == null || ls == null || rr == null) {
            return null;
        }

        boolean hasGw = tag.contains("grid_w");
        boolean hasGh = tag.contains("grid_h");
        if (hasGw != hasGh) return null;
        int gridW = 0;
        int gridH = 0;
        if (hasGw) {
            if (!(tag.get("grid_w") instanceof IntTag iw) || !(tag.get("grid_h") instanceof IntTag ih)) return null;
            int wVal = iw.value();
            int hVal = ih.value();
            boolean bothZero = wVal == 0 && hVal == 0;
            boolean validExplicit = wVal >= 1 && wVal <= MatterMonitorWall.MAX_WIDTH
                    && hVal >= 1 && hVal <= MatterMonitorWall.MAX_HEIGHT;
            if (!bothZero && !validExplicit) return null;
            gridW = wVal;
            gridH = hVal;
        }

        Integer mr = readInt(tag, "max_rows", MAX_LIST_ROWS, MIN_LIST_ROWS, MAX_LIST_ROWS);
        if (mr == null) return null;

        return new MatterMonitorOptions(sh, at, vf, st, td, sg, gs, gw, gridW, gridH, lc, ls, mr, rr, ap);
    }

    private static @Nullable Boolean readBool(CompoundTag tag, String key, boolean def) {
        if (!tag.contains(key)) return def;
        if (tag.get(key) instanceof ByteTag b && (b.value() == 0 || b.value() == 1)) return b.value() == 1;
        return null;
    }

    private static @Nullable Integer readInt(CompoundTag tag, String key, int def, int min, int max) {
        if (!tag.contains(key)) return def;
        if (tag.get(key) instanceof IntTag i && i.value() >= min && i.value() <= max) return i.value();
        return null;
    }

    private static @Nullable String readStr(CompoundTag tag, String key, String def, int maxLen) {
        if (!tag.contains(key)) return def;
        if (tag.get(key) instanceof StringTag s && s.value().length() <= maxLen) return s.value();
        return null;
    }
}
