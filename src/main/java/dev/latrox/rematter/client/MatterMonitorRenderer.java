package dev.latrox.rematter.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.latrox.rematter.chemistry.ReservedSubstances;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.client.MatterMonitorRenderState.CachedText;
import dev.latrox.rematter.client.MatterMonitorRenderState.LayoutKind;
import dev.latrox.rematter.client.MatterMonitorRenderState.PreparedLayout;
import dev.latrox.rematter.client.MatterMonitorRenderState.PreparedRow;
import dev.latrox.rematter.content.MatterMonitorBlock;
import dev.latrox.rematter.content.MatterMonitorBlockEntity;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.AlertLevel;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.DisplayMode;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.OverviewData;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.ThresholdMode;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.WallRow;
import dev.latrox.rematter.content.MatterMonitorOptions;
import dev.latrox.rematter.content.MatterMonitorOptions.AccentTheme;
import dev.latrox.rematter.content.MatterMonitorOptions.ValueFormat;
import dev.latrox.rematter.content.MatterMonitorWall;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.resources.model.sprite.SpriteGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Draws crisp emissive live telemetry, Z-fighting-free disjoint fill bars, smooth Ore-Gen-style area charts
 * with Y/X axes and gridlines, custom headers, Watchlist/Top-N tables, Stalled-Worker diagnostics,
 * and optional CRIT breathing alert frames directly onto the Matter Monitor's dark glass screen (1x1 up to 5x3).
 */
public final class MatterMonitorRenderer implements BlockEntityRenderer<MatterMonitorBlockEntity, MatterMonitorRenderState> {
    private static final String[] WHITE_SPRITE = {"entity/effect_light"};
    private static volatile int reloadEpoch;

    private record LayoutKey(
            DisplayMode displayMode, @Nullable SubstanceKey target, ThresholdMode thresholdMode,
            int warnThreshold, int critThreshold, int wallWidth, int wallHeight,
            boolean showBar, boolean watchlistActive, String customName,
            MatterMonitorOptions options,
            long primaryValue, long secondaryValue, long trendValue, boolean networkReady,
            String detailLabel, int detailColor, String detailUnit, String detailSub,
            OverviewData overview, List<WallRow> wallRows, int historyHash, int historyLen,
            boolean locked, String language, Font font, int epoch) {}

    private record CachedEntry(LayoutKey key, byte[] historySnapshot, PreparedLayout layout) {}

    private record ChartLabel(CachedText text, float rightX, float centerY, float scale) {}

    private final Font font;
    private final SpriteGetter spriteGetter;
    private @Nullable SpriteUv whiteAtlas;
    private final Map<MatterMonitorBlockEntity, CachedEntry> layoutCache = new WeakHashMap<>();

    public MatterMonitorRenderer(BlockEntityRendererProvider.Context context) {
        this.font = context.font();
        this.spriteGetter = context.sprites();
    }

    static void invalidateTextCaches() {
        reloadEpoch++;
    }

    @Override public MatterMonitorRenderState createRenderState() { return new MatterMonitorRenderState(); }
    @Override public int getViewDistance() { return 64; }
    @Override public boolean shouldRenderOffScreen() { return true; }

    @Override
    public boolean shouldRender(MatterMonitorBlockEntity monitor, Vec3 camera) {
        if (!monitor.isWallMaster()) return false;
        return BlockEntityRenderer.super.shouldRender(monitor, camera);
    }

    @Override
    public AABB getRenderBoundingBox(MatterMonitorBlockEntity monitor) {
        BlockPos pos = monitor.getBlockPos();
        int w = monitor.wallWidth();
        int h = monitor.wallHeight();
        if (w <= 1 && h <= 1) return new AABB(pos);
        Direction facing = monitor.getBlockState().getValue(MatterMonitorBlock.FACING);
        Direction right = MatterMonitorWall.wallRight(facing);
        BlockPos far = pos.relative(right, w - 1).above(h - 1);
        return new AABB(
                Math.min(pos.getX(), far.getX()),
                Math.min(pos.getY(), far.getY()),
                Math.min(pos.getZ(), far.getZ()),
                Math.max(pos.getX(), far.getX()) + 1.0,
                Math.max(pos.getY(), far.getY()) + 1.0,
                Math.max(pos.getZ(), far.getZ()) + 1.0);
    }

    @Override
    public void extractRenderState(MatterMonitorBlockEntity monitor, MatterMonitorRenderState state, float partialTick,
                                   Vec3 cameraPosition, ModelFeatureRenderer.@Nullable CrumblingOverlay breakProgress) {
        BlockEntityRenderer.super.extractRenderState(monitor, state, partialTick, cameraPosition, breakProgress);
        state.facing = monitor.getBlockState().getValue(MatterMonitorBlock.FACING);
        state.wallWidth = monitor.wallWidth();
        state.wallHeight = monitor.wallHeight();
        state.isMaster = monitor.isWallMaster();
        if (whiteAtlas == null) whiteAtlas = SpriteUv.resolve(spriteGetter, WHITE_SPRITE);
        state.whiteSprite = whiteAtlas;
        state.quads.clear();
        if (!state.isMaster) {
            state.prepared = null;
            return;
        }
        var mc = Minecraft.getInstance();
        String lang = mc != null && mc.getLanguageManager() != null ? mc.getLanguageManager().getSelected() : "";
        byte[] hist = monitor.history();
        var key = new LayoutKey(
                monitor.displayMode(), monitor.target(), monitor.thresholdMode(),
                monitor.warnThreshold(), monitor.critThreshold(), state.wallWidth, state.wallHeight,
                monitor.showBar(), monitor.watchlistActive(), monitor.customName(),
                monitor.options(),
                monitor.primaryValue(), monitor.secondaryValue(), monitor.trendValue(), monitor.networkReady(),
                monitor.detailLabel(), monitor.detailColor(), monitor.detailUnit(), monitor.detailSub(),
                monitor.overview(), monitor.wallRows(), Arrays.hashCode(hist), hist.length,
                monitor.clientLocked(), lang, font, reloadEpoch);
        var cached = layoutCache.get(monitor);
        if (cached != null && cached.key().equals(key) && Arrays.equals(cached.historySnapshot(), hist)) {
            state.prepared = cached.layout();
        } else {
            var built = buildLayout(key, hist);
            layoutCache.put(monitor, new CachedEntry(key, hist, built));
            state.prepared = built;
        }
    }

    private static int accentOverride(AccentTheme theme) {
        return switch (theme) {
            case CYAN -> UiPalette.ACCENT;
            case GREEN -> UiPalette.PORT_ENERGY_INPUT;
            case AMBER -> UiPalette.AMBER;
            case RED -> UiPalette.EMBER;
            case VIOLET -> UiPalette.VIOLET;
            case BLUE -> UiPalette.BLUE;
            case WHITE -> UiPalette.TEXT;
            case AUTO -> 0;
        };
    }

    private PreparedLayout buildLayout(LayoutKey key, byte[] history) {
        var opts = key.options();
        int customAccent = accentOverride(opts.accentTheme());
        CachedText title = key.locked() || !opts.showHeader() || key.customName().isEmpty()
                ? CachedText.EMPTY
                : cachedText(key.customName().toUpperCase(Locale.ROOT));
        if (key.locked()) {
            return standardLayout(CachedText.EMPTY, "LOCKED", UiPalette.AMBER, "PRIVATE", UiPalette.MUTED, "", UiPalette.MUTED,
                    false, -1, 0, new byte[0], UiPalette.ACCENT, opts, AlertLevel.NONE);
        }
        if (!key.networkReady()) {
            String offlineSub = switch (key.displayMode()) {
                case TANK_LEVEL -> "NO STORAGE";
                case QUANTUM_ENERGY -> "NO NETWORK";
                default -> "OFFLINE";
            };
            return standardLayout(title, offlineSub, UiPalette.WARNING, "--", UiPalette.MUTED, "", UiPalette.MUTED,
                    false, -1, 0, new byte[0], UiPalette.WARNING, opts, AlertLevel.NONE);
        }
        boolean isWall = key.wallWidth() >= 2 || key.wallHeight() >= 2;
        if (key.displayMode() == DisplayMode.OVERVIEW) {
            var ov = key.overview();
            int pwrPct = MatterMonitorBlockEntity.safePercent(ov.energyStored(), ov.energyCap());
            int matPct = MatterMonitorBlockEntity.safePercent(ov.storageUsed(), ov.storageCap());
            int priPct = MatterMonitorBlockEntity.safePercent(ov.primalStored(), ov.primalCap());
            AlertLevel alert = MatterMonitorBlockEntity.evaluateAlert(key.thresholdMode(), key.warnThreshold(), key.critThreshold(), pwrPct);
            int pwrBase = customAccent != 0 ? customAccent : UiPalette.EMBER;
            int pwrCol = alertColor(alert, pwrBase);
            int matCol = customAccent != 0 ? UiPalette.tint(customAccent, 0.15F) : UiPalette.ACCENT;
            int priCol = customAccent != 0 ? UiPalette.multiply(customAccent, 0.82F) : UiPalette.PRIMAL;
            if (!isWall) {
                String l1 = "PWR " + pwrPct + "%";
                String l2 = "RUN " + ov.activeWorkers() + "/" + ov.totalWorkers();
                String l3 = ov.stalledWorkers() > 0L ? ov.stalledWorkers() + " ERR" : "MAT " + matPct + "%";
                int c3 = ov.stalledWorkers() > 0L ? UiPalette.WARNING : (customAccent != 0 ? customAccent : UiPalette.ACCENT_BRIGHT);
                return standardLayout(title, l1, customAccent != 0 ? customAccent : UiPalette.ACCENT_BRIGHT,
                        l2, UiPalette.TEXT, l3, c3, key.showBar(), pwrPct, pwrCol, new byte[0], pwrCol, opts, alert);
            }
            String pwrLine = "PWR " + pwrPct + "%"
                    + (opts.showTrend() ? " (" + (ov.netFePerTick() >= 0L ? "+" : "") + Quantities.compact(ov.netFePerTick()) + "/t)" : "");
            String matLine = "MAT " + matPct + "% (" + Quantities.compact(ov.storageUsed()) + ")";
            String priLine = "PRIMAL " + (ov.primalCap() > 0L ? priPct + "%" : Quantities.compact(ov.primalStored()));
            String workLine = "WORKERS " + ov.activeWorkers() + "/" + ov.totalWorkers()
                    + (ov.stalledWorkers() > 0L ? "  [" + ov.stalledWorkers() + " STALLED]" : "  [NOMINAL]");
            int workCol = ov.stalledWorkers() > 0L ? UiPalette.WARNING : (customAccent != 0 ? customAccent : UiPalette.ACCENT_BRIGHT);
            return new PreparedLayout(
                    LayoutKind.MULTI_OVERVIEW, title,
                    cachedText(pwrLine), pwrCol,
                    cachedText(matLine), customAccent != 0 ? customAccent : UiPalette.ACCENT_BRIGHT,
                    cachedText(priLine), customAccent != 0 ? UiPalette.tint(customAccent, 0.25F) : UiPalette.PRIMAL_LIGHT,
                    cachedText(workLine), workCol,
                    key.showBar(),
                    pwrPct, pwrCol,
                    matPct, matCol,
                    priPct, priCol,
                    List.of(), history, pwrCol, opts, alert);
        }

        // Multi-panel Watchlist / Auto Top-N table for SUBSTANCE mode
        if (isWall && key.displayMode() == DisplayMode.SUBSTANCE && !key.wallRows().isEmpty()
                && (key.watchlistActive() || key.target() == null)) {
            var rows = prepareRows(key.wallRows(), opts.showTrend(), customAccent);
            String hdr = key.watchlistActive() ? "MATTER WATCHLIST" : "TOP MATTER STOCK";
            int totalPct = key.secondaryValue() > 0L ? MatterMonitorBlockEntity.safePercent(key.primaryValue(), key.secondaryValue()) : -1;
            // Match server computeReadingPercent: Auto Top-Stock with no target and no Watchlist has no alarm subject.
            boolean hasAlarmSubject = key.target() != null || key.watchlistActive();
            AlertLevel alert = hasAlarmSubject && totalPct >= 0
                    ? MatterMonitorBlockEntity.evaluateAlert(key.thresholdMode(), key.warnThreshold(), key.critThreshold(), totalPct)
                    : AlertLevel.NONE;
            int hdrCol = customAccent != 0 ? customAccent : UiPalette.ACCENT_BRIGHT;
            int barCol = alertColor(alert, customAccent != 0 ? customAccent : UiPalette.ACCENT);
            return new PreparedLayout(
                    LayoutKind.MULTI_ROWS, title,
                    cachedText(hdr), hdrCol,
                    CachedText.EMPTY, UiPalette.TEXT,
                    CachedText.EMPTY, UiPalette.MUTED,
                    CachedText.EMPTY, UiPalette.MUTED,
                    key.showBar(), totalPct, barCol,
                    -1, 0, -1, 0, rows, new byte[0], barCol, opts, alert);
        }

        // Multi-panel Stalled-Worker diagnostic table for NETWORK_STATUS mode
        if (isWall && key.displayMode() == DisplayMode.NETWORK_STATUS && !key.wallRows().isEmpty()) {
            var rows = prepareRows(key.wallRows(), opts.showTrend(), 0);
            String hdr = "WORKERS " + key.primaryValue() + "/" + key.secondaryValue() + "  [" + key.trendValue() + " STALLED]";
            int pct = key.secondaryValue() > 0L ? MatterMonitorBlockEntity.safePercent(key.primaryValue(), key.secondaryValue()) : -1;
            AlertLevel alert = pct >= 0
                    ? MatterMonitorBlockEntity.evaluateAlert(key.thresholdMode(), key.warnThreshold(), key.critThreshold(), pct)
                    : AlertLevel.NONE;
            int hdrCol = customAccent != 0 ? customAccent : UiPalette.AMBER;
            int barCol = alertColor(alert, hdrCol);
            return new PreparedLayout(
                    LayoutKind.MULTI_ROWS, title,
                    cachedText(hdr), hdrCol,
                    CachedText.EMPTY, UiPalette.TEXT,
                    CachedText.EMPTY, UiPalette.MUTED,
                    CachedText.EMPTY, UiPalette.MUTED,
                    key.showBar(), pct, barCol,
                    -1, 0, -1, 0, rows, new byte[0], barCol, opts, alert);
        }

        String line1 = "";
        String line2 = "";
        String line3 = "";
        int col1 = customAccent != 0 ? customAccent : UiPalette.ACCENT_BRIGHT;
        int col2 = UiPalette.TEXT;
        int col3 = UiPalette.MUTED;
        int barPct = -1;
        int barColor = customAccent != 0 ? customAccent : UiPalette.ACCENT;
        ValueFormat vf = opts.valueFormat();

        switch (key.displayMode()) {
            case SUBSTANCE -> {
                if (key.target() == null) {
                    line1 = "MATTER";
                    line2 = "UNSET";
                    line3 = "";
                    col1 = UiPalette.MUTED;
                } else {
                    boolean primal = ReservedSubstances.reserved(key.target());
                    String sym = SubstanceLabels.iconLabel(key.target().id());
                    line1 = primal ? "PRIMAL" : (sym.isEmpty() ? shortId(key.target().id().path()) : sym + " [" + key.target().phase().name().charAt(0) + "]");
                    int pct = key.secondaryValue() > 0L ? MatterMonitorBlockEntity.safePercent(key.primaryValue(), key.secondaryValue()) : -1;
                    barPct = pct;
                    String amt = Quantities.compact(key.primaryValue()) + (primal ? " u" : "");
                    line2 = switch (vf) {
                        case PERCENT_ONLY -> pct >= 0 ? pct + "%" : amt;
                        case AMOUNT_ONLY -> amt;
                        case BOTH -> pct >= 0 ? amt + " (" + pct + "%)" : amt;
                    };
                    line3 = opts.showTrend()
                            ? (key.trendValue() == 0L ? "0/m"
                                    : (key.trendValue() > 0 ? "+" : "") + Quantities.compact(key.trendValue()) + "/m")
                            : "";
                    col1 = customAccent != 0 ? customAccent : (primal ? UiPalette.PRIMAL_LIGHT : UiPalette.ACCENT_BRIGHT);
                    col3 = key.trendValue() > 0 ? UiPalette.ACCENT_BRIGHT : (key.trendValue() < 0 ? UiPalette.WARNING : UiPalette.MUTED);
                    barColor = customAccent != 0 ? customAccent : (primal ? UiPalette.PRIMAL : switch (key.target().phase()) {
                        case LIQUID -> UiPalette.LIQUID;
                        case GAS -> UiPalette.GAS;
                        default -> UiPalette.ACCENT;
                    });
                }
            }
            case NETWORK_ENERGY, QUANTUM_ENERGY -> {
                boolean quantum = key.displayMode() == DisplayMode.QUANTUM_ENERGY;
                line1 = quantum ? key.detailLabel() : "POWER";
                int pct = MatterMonitorBlockEntity.safePercent(key.primaryValue(), key.secondaryValue());
                String amount = Quantities.compact(key.primaryValue());
                line2 = switch (vf) {
                    case PERCENT_ONLY -> pct + "%";
                    case AMOUNT_ONLY -> amount + " FE";
                    case BOTH -> amount + (quantum ? " FE (" : " (") + pct + "%)";
                };
                if (opts.showTrend()) {
                    line3 = (key.trendValue() >= 0 ? "+" : "") + Quantities.compact(key.trendValue()) + " FE/t";
                    if (quantum && key.wallWidth() >= 2 && !key.detailSub().isEmpty()) {
                        // Side charts use half the panel. Keep narrow walls at a readable scale.
                        boolean sideChart = key.wallHeight() == 1 && opts.showGraph() && history.length > 0;
                        String detail = key.detailSub() + " · " + line3;
                        if (font.width(detail) <= key.wallWidth() * (sideChart ? 45 : 90)) line3 = detail;
                    }
                }
                int autoColor = quantum ? UiPalette.ensureScreenContrast(QuantumNetworkColors.argb(key.detailColor())) : UiPalette.EMBER;
                col1 = customAccent != 0 ? customAccent : autoColor;
                col3 = key.trendValue() >= 0 ? UiPalette.ACCENT_BRIGHT : UiPalette.WARNING;
                barPct = pct;
                barColor = col1;
            }
            case REACTOR_FLUX -> {
                line1 = "REACTOR";
                int pct = (int) Math.clamp(key.primaryValue() / 10L, 0L, 100L);
                line2 = vf == ValueFormat.AMOUNT_ONLY
                        ? "+" + Quantities.compact(key.trendValue()) + " FE/t"
                        : pct + "% FLUX";
                line3 = opts.showTrend() && vf != ValueFormat.AMOUNT_ONLY
                        ? "+" + Quantities.compact(key.trendValue()) + " FE/t" : "";
                col1 = customAccent != 0 ? customAccent : UiPalette.AMBER;
                col3 = key.trendValue() > 0 ? UiPalette.ACCENT_BRIGHT : UiPalette.MUTED;
                barPct = pct;
                barColor = customAccent != 0 ? customAccent : UiPalette.AMBER;
            }
            case NETWORK_STATUS -> {
                line1 = "NETWORK";
                int pct = key.secondaryValue() > 0L ? MatterMonitorBlockEntity.safePercent(key.primaryValue(), key.secondaryValue()) : -1;
                line2 = vf == ValueFormat.PERCENT_ONLY && pct >= 0
                        ? pct + "% RUN"
                        : key.primaryValue() + "/" + key.secondaryValue() + " RUN";
                line3 = opts.showTrend() ? (key.trendValue() > 0 ? key.trendValue() + " STALLED" : "NOMINAL") : "";
                col3 = key.trendValue() > 0 ? UiPalette.AMBER : UiPalette.ACCENT_BRIGHT;
                barPct = pct;
                barColor = customAccent != 0 ? customAccent : (key.trendValue() > 0 ? UiPalette.AMBER : UiPalette.ACCENT);
            }
            case TANK_LEVEL -> {
                line1 = formatTankTitle(key.detailLabel());
                int pct = MatterMonitorBlockEntity.safePercent(key.primaryValue(), key.secondaryValue());
                String unit = key.detailUnit().isEmpty() ? "" : " " + key.detailUnit();
                String amt = Quantities.compact(key.primaryValue()) + unit;
                switch (vf) {
                    case PERCENT_ONLY -> {
                        line2 = pct + "%";
                        line3 = opts.showTrend() && !key.detailSub().isEmpty() ? key.detailSub() : "";
                    }
                    case AMOUNT_ONLY -> {
                        line2 = amt;
                        line3 = opts.showTrend() ? "/ " + Quantities.compact(key.secondaryValue()) + unit : "";
                    }
                    case BOTH -> {
                        if (opts.showTrend()) {
                            line2 = amt;
                            line3 = !key.detailSub().isEmpty()
                                    ? pct + "% · " + key.detailSub()
                                    : pct + "% / " + Quantities.compact(key.secondaryValue());
                        } else {
                            line2 = amt + " (" + pct + "%)";
                            line3 = "";
                        }
                    }
                }
                barPct = pct;
                int autoCol = key.detailColor() != 0 ? UiPalette.ensureScreenContrast(key.detailColor()) : UiPalette.LIQUID;
                barColor = customAccent != 0 ? customAccent : autoCol;
                col1 = barColor;
            }
            default -> { line1 = ""; line2 = ""; line3 = ""; }
        }

        AlertLevel activeAlert = AlertLevel.NONE;
        if (barPct >= 0) {
            activeAlert = MatterMonitorBlockEntity.evaluateAlert(key.thresholdMode(), key.warnThreshold(), key.critThreshold(), barPct);
            int alertCol = alertColor(activeAlert, 0);
            if (alertCol != 0) {
                barColor = alertCol;
                if (activeAlert == AlertLevel.CRIT || activeAlert == AlertLevel.WARN) col2 = alertCol;
            }
        }
        return standardLayout(title, line1, col1, line2, col2, line3, col3,
                key.showBar(), barPct, barColor, history, barColor, opts, activeAlert);
    }

    private List<PreparedRow> prepareRows(List<WallRow> raw, boolean showTrend, int accentOverride) {
        var list = new ArrayList<PreparedRow>(raw.size());
        for (var r : raw) {
            int baseCol = accentOverride != 0 ? accentOverride
                    : (r.color() != 0 ? UiPalette.ensureScreenContrast(r.color()) : UiPalette.ACCENT);
            CachedText right = showTrend ? cachedText(r.rightText()) : CachedText.EMPTY;
            list.add(new PreparedRow(cachedText(r.label()), cachedText(r.detail()), right, r.pct(), baseCol));
        }
        return List.copyOf(list);
    }

    private PreparedLayout standardLayout(CachedText title, String l1, int c1, String l2, int c2, String l3, int c3,
                                          boolean showBar, int barPct, int barColor, byte[] history, int chartColor,
                                          MatterMonitorOptions opts, AlertLevel activeAlert) {
        return new PreparedLayout(
                LayoutKind.STANDARD, title,
                cachedText(l1), c1,
                cachedText(l2), c2,
                cachedText(l3), c3,
                CachedText.EMPTY, 0,
                showBar,
                barPct, barColor,
                -1, 0,
                -1, 0,
                List.of(), history, chartColor, opts, activeAlert);
    }

    private CachedText cachedText(String text) {
        if (text == null || text.isEmpty()) return CachedText.EMPTY;
        return new CachedText(Component.literal(text).getVisualOrderText(), font.width(text));
    }

    @Override
    public void submit(MatterMonitorRenderState state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
        var prepared = state.prepared;
        if (!state.isMaster || prepared == null) return;
        int w = Math.max(1, state.wallWidth);
        int h = Math.max(1, state.wallHeight);
        float centerX = (w - 1) * 0.5F;
        float centerY = (h - 1) * 0.5F;

        float glassW = w - 0.25F;
        float glassH = h - 0.375F;

        pose.pushPose();
        pose.translate(0.5F, 0.5F, 0.5F);
        pose.mulPose(Axis.YP.rotationDegrees(-state.facing.toYRot()));
        pose.translate(centerX, centerY, 0.0F);

        float contentLeft = -glassW * 0.5F;
        float contentRight = glassW * 0.5F;
        float contentTop = glassH * 0.5F;
        float contentBot = -glassH * 0.5F;

        // Optional subtle CRIT breathing perimeter frame (strictly disjoint outer ring, zero Z-fighting).
        if (prepared.options().alertPulse() && prepared.activeAlert() == AlertLevel.CRIT) {
            float frame = Math.clamp(Math.min(glassW, glassH) * 0.028F, 0.014F, 0.032F);
            double phase = (System.nanoTime() * 1.0e-9) * Math.PI * 1.6;
            float pulse = 0.35F + 0.65F * (0.5F + 0.5F * (float) Math.sin(phase));
            int pulseCol = UiPalette.mix(UiPalette.PANEL, UiPalette.EMBER, pulse);
            state.quads.add(new MatterMonitorRenderState.Quad(contentLeft, contentTop - frame, contentRight, contentTop, pulseCol));
            state.quads.add(new MatterMonitorRenderState.Quad(contentLeft, contentBot, contentRight, contentBot + frame, pulseCol));
            state.quads.add(new MatterMonitorRenderState.Quad(contentLeft, contentBot + frame, contentLeft + frame, contentTop - frame, pulseCol));
            state.quads.add(new MatterMonitorRenderState.Quad(contentRight - frame, contentBot + frame, contentRight, contentTop - frame, pulseCol));
            contentLeft += frame * 1.4F;
            contentRight -= frame * 1.4F;
            contentTop -= frame * 1.4F;
            contentBot += frame * 1.4F;
            glassW = Math.max(0.25F, contentRight - contentLeft);
            glassH = Math.max(0.25F, contentTop - contentBot);
        }

        boolean hasTitle = !prepared.title().isEmpty();
        float titleY = 0.0F;
        float titleScale = 0.0F;
        if (hasTitle) {
            float headerH = Math.clamp(glassH * 0.16F, 0.095F, 0.24F);
            titleY = contentTop - headerH * 0.46F;
            float maxTitleScale = Math.min(headerH * 0.072F, 0.0155F * Math.min(w, h));
            titleScale = prepared.title().width() > 0
                    ? Math.min(maxTitleScale, (glassW * 0.88F) / prepared.title().width()) : maxTitleScale;
            float divH = Math.clamp(glassH * 0.010F, 0.006F, 0.016F);
            float divY = contentTop - headerH;
            state.quads.add(new MatterMonitorRenderState.Quad(-glassW * 0.44F, divY, glassW * 0.44F, divY + divH, UiPalette.BORDER));
            contentTop = divY - divH * 1.5F;
        }

        switch (prepared.kind()) {
            case MULTI_OVERVIEW -> renderMultiOverview(state, prepared, pose, collector, glassW, contentBot, contentTop, w, h);
            case MULTI_ROWS -> renderMultiRows(state, prepared, pose, collector, glassW, contentBot, contentTop, w, h);
            case STANDARD -> renderStandardLayout(state, prepared, pose, collector, glassW, contentBot, contentTop, w, h);
        }

        if (hasTitle) {
            pose.pushPose();
            pose.translate(0.0F, 0.0F, -0.239F);
            drawCenteredAt(collector, pose, prepared.title(), 0.0F, titleY, titleScale, UiPalette.MUTED);
            pose.popPose();
        }

        pose.popPose();
    }

    private void flushQuads(MatterMonitorRenderState state, PoseStack pose, SubmitNodeCollector collector) {
        if (state.quads.isEmpty()) return;
        pose.pushPose();
        pose.translate(0.0F, 0.0F, -0.244F);
        collector.submitCustomGeometry(pose, RenderTypes.solidMovingBlock(), state);
        pose.popPose();
    }

    private void drawChartLabels(SubmitNodeCollector collector, PoseStack pose, List<ChartLabel> labels) {
        if (labels.isEmpty()) return;
        pose.pushPose();
        pose.translate(0.0F, 0.0F, -0.239F);
        for (var lbl : labels) {
            drawRightAt(collector, pose, lbl.text(), lbl.rightX(), lbl.centerY(), lbl.scale(), UiPalette.MUTED);
        }
        pose.popPose();
    }

    private void renderStandardLayout(MatterMonitorRenderState state, PreparedLayout p,
                                      PoseStack pose, SubmitNodeCollector collector,
                                      float glassW, float contentBot, float contentTop, int w, int h) {
        float availH = Math.max(0.25F, contentTop - contentBot);
        boolean solo = w <= 1 && h <= 1;
        boolean canGraph = !solo && p.options().showGraph() && p.history().length >= 1;
        boolean bottomChart = canGraph && h >= 2;
        boolean sideChart = canGraph && h == 1 && w >= 2;
        boolean drawBar = p.showBar() && p.bar1Pct() >= 0;

        var chartLabels = new ArrayList<ChartLabel>(3);
        float textCenterX = 0.0F;
        float textSpanW = glassW * 0.88F;
        float textTop = contentTop;
        float textBot = contentBot;

        if (bottomChart) {
            float chartH = availH * 0.42F;
            float chartW = glassW * 0.88F;
            float chartY = contentBot + availH * 0.05F;
            addOreGenChart(state, -chartW * 0.5F, chartY, chartW, chartH, p.history(), p.options().graphScale(), p.chartColor(), chartLabels);
            textBot = chartY + chartH + availH * 0.04F;
        } else if (sideChart) {
            float leftHalfW = glassW * 0.46F;
            float chartW = glassW * 0.44F;
            float chartH = availH * 0.78F;
            float chartX = glassW * 0.02F;
            float chartY = contentBot + availH * 0.11F;
            addOreGenChart(state, chartX, chartY, chartW, chartH, p.history(), p.options().graphScale(), p.chartColor(), chartLabels);
            textCenterX = -glassW * 0.25F;
            textSpanW = leftHalfW * 0.90F;
        }

        if (drawBar) {
            float barW = sideChart ? textSpanW : glassW * 0.84F;
            float barH = solo
                    ? Math.clamp(availH * 0.062F, 0.028F, 0.038F)
                    : Math.clamp(availH * 0.072F, 0.034F, 0.10F);
            float barY = textBot + availH * (solo ? 0.07F : 0.04F);
            addBar(state, textCenterX - barW * 0.5F, barY, barW, barH, p.bar1Pct(), p.bar1Color());
            textBot = barY + barH + availH * (solo ? 0.06F : 0.04F);
        }

        flushQuads(state, pose, collector);
        drawChartLabels(collector, pose, chartLabels);

        float textZoneH = Math.max(0.18F, textTop - textBot);
        float textCenterY = (textTop + textBot) * 0.5F;
        int lineCount = p.line3().isEmpty() ? (p.line2().isEmpty() ? 1 : 2) : 3;
        float lineSpanUnits = lineCount == 3 ? 35.0F : (lineCount == 2 ? 22.0F : 10.0F);
        float density = p.options().textDensity().scaleFactor();
        float maxScaleByH = (textZoneH * 0.86F) / lineSpanUnits;
        float baseScale = Math.min(maxScaleByH, 0.0106F * density * Math.min(glassW / 0.75F, availH / 0.625F));
        float maxTextPx = textSpanW / Math.max(0.0001F, baseScale);
        int longest = Math.max(p.line1().width(), Math.max(p.line2().width(), p.line3().width()));
        float scale = longest > maxTextPx && longest > 0 ? baseScale * (maxTextPx / longest) : baseScale;

        pose.pushPose();
        pose.translate(textCenterX, textCenterY, -0.239F);
        pose.scale(scale, -scale, scale);
        if (lineCount == 3) {
            drawCentered(collector, pose, p.line1(), -16.5F, p.col1());
            drawCentered(collector, pose, p.line2(), -4.0F, p.col2());
            drawCentered(collector, pose, p.line3(), 8.5F, p.col3());
        } else if (lineCount == 2) {
            drawCentered(collector, pose, p.line1(), -10.5F, p.col1());
            drawCentered(collector, pose, p.line2(), 2.5F, p.col2());
        } else {
            drawCentered(collector, pose, p.line1(), -4.0F, p.col1());
        }
        pose.popPose();
    }

    private void renderMultiOverview(MatterMonitorRenderState state, PreparedLayout p,
                                     PoseStack pose, SubmitNodeCollector collector,
                                     float glassW, float contentBot, float contentTop, int w, int h) {
        float availH = Math.max(0.4F, contentTop - contentBot);
        boolean canGraph = p.options().showGraph() && p.history().length >= 1;
        boolean sideChart = canGraph && w >= 3 && h >= 2;
        boolean bottomChart = canGraph && !sideChart && h >= 2;
        var chartLabels = new ArrayList<ChartLabel>(3);

        float rowsBot = contentBot;
        if (bottomChart) {
            float ch = availH * 0.36F;
            float cw = glassW * 0.88F;
            float cy = contentBot + availH * 0.04F;
            addOreGenChart(state, -cw * 0.5F, cy, cw, ch, p.history(), p.options().graphScale(), p.chartColor(), chartLabels);
            rowsBot = cy + ch + availH * 0.04F;
        }
        float rowsH = Math.max(0.25F, contentTop - rowsBot);
        float leftX = -glassW * 0.45F;
        float rightEdge = sideChart ? glassW * 0.04F : glassW * 0.45F;
        float spanW = rightEdge - leftX;
        float barX = leftX + spanW * 0.48F;
        float barW = spanW * 0.50F;
        float rowH = rowsH / 4.4F;
        float barH = Math.clamp(rowH * 0.36F, 0.032F, 0.14F);

        float[] rowYs = {
                rowsBot + rowsH * 0.78F,
                rowsBot + rowsH * 0.54F,
                rowsBot + rowsH * 0.30F,
                rowsBot + rowsH * 0.10F
        };
        if (p.showBar()) {
            addBar(state, barX, rowYs[0] - barH * 0.5F, barW, barH, p.bar1Pct(), p.bar1Color());
            addBar(state, barX, rowYs[1] - barH * 0.5F, barW, barH, p.bar2Pct(), p.bar2Color());
            addBar(state, barX, rowYs[2] - barH * 0.5F, barW, barH, p.bar3Pct(), p.bar3Color());
        }
        if (sideChart) {
            float sx = glassW * 0.08F;
            float sw = glassW * 0.37F;
            float sy = contentBot + availH * 0.20F;
            float sh = availH * 0.66F;
            addOreGenChart(state, sx, sy, sw, sh, p.history(), p.options().graphScale(), p.chartColor(), chartLabels);
        }

        flushQuads(state, pose, collector);
        drawChartLabels(collector, pose, chartLabels);

        float density = p.options().textDensity().scaleFactor();
        float labelSpan = p.showBar() ? (barX - leftX) * 0.94F : spanW * 0.96F;
        float desiredScale = Math.min(rowH * 0.082F, 0.021F * density * Math.min(w, h));
        int maxLabelW = Math.max(p.line1().width(), Math.max(p.line2().width(), p.line3().width()));
        float scale = maxLabelW > 0 ? Math.min(desiredScale, labelSpan / maxLabelW) : desiredScale;
        float footerScale = p.line4().width() > 0 ? Math.min(desiredScale, (glassW * 0.90F) / p.line4().width()) : scale;

        pose.pushPose();
        pose.translate(0.0F, 0.0F, -0.239F);
        drawLeftAt(collector, pose, p.line1(), leftX, rowYs[0], scale, p.col1());
        drawLeftAt(collector, pose, p.line2(), leftX, rowYs[1], scale, p.col2());
        drawLeftAt(collector, pose, p.line3(), leftX, rowYs[2], scale, p.col3());
        drawCenteredAt(collector, pose, p.line4(), 0.0F, rowYs[3], footerScale, p.col4());
        pose.popPose();
    }

    private void renderMultiRows(MatterMonitorRenderState state, PreparedLayout p,
                                 PoseStack pose, SubmitNodeCollector collector,
                                 float glassW, float contentBot, float contentTop, int w, int h) {
        float availH = Math.max(0.4F, contentTop - contentBot);
        float leftX = -glassW * 0.45F;
        float totalW = glassW * 0.90F;
        float hdrH = Math.min(availH * 0.18F, 0.28F);
        float hdrY = contentTop - hdrH * 0.50F;
        float listTop = contentTop - hdrH - 0.02F;
        float listH = Math.max(0.2F, listTop - contentBot - 0.02F);

        int maxRows = Math.clamp(p.options().maxListRows(), MatterMonitorOptions.MIN_LIST_ROWS, MatterMonitorBlockEntity.MAX_WALL_ROWS);
        int count = Math.min(maxRows, p.rows().size());
        float slotH = listH / Math.max(1, count);
        boolean hasBars = p.showBar() && p.rows().stream().anyMatch(r -> r.pct() >= 0);

        for (int i = 0; i < count; i++) {
            PreparedRow row = p.rows().get(i);
            float rowTop = listTop - i * slotH;
            float rowBot = rowTop - slotH;
            if (hasBars && row.pct() >= 0) {
                float bh = Math.clamp(slotH * 0.16F, 0.016F, 0.048F);
                addBar(state, leftX, rowBot + slotH * 0.10F, totalW, bh, row.pct(), row.color());
            } else if (i > 0) {
                float sepH = Math.clamp(slotH * 0.03F, 0.005F, 0.012F);
                state.quads.add(new MatterMonitorRenderState.Quad(leftX, rowTop - sepH, leftX + totalW, rowTop, UiPalette.PANEL));
            }
        }

        flushQuads(state, pose, collector);

        float density = p.options().textDensity().scaleFactor();
        float hdrScale = p.line1().width() > 0
                ? Math.min(hdrH * 0.072F, (totalW * 0.96F) / p.line1().width()) : 0.012F;
        float maxRowScale = Math.min(slotH * (hasBars ? 0.056F : 0.068F), 0.017F * density * Math.min(w, h));

        pose.pushPose();
        pose.translate(0.0F, 0.0F, -0.239F);
        drawLeftAt(collector, pose, p.line1(), leftX, hdrY, hdrScale, p.col1());

        for (int i = 0; i < count; i++) {
            PreparedRow row = p.rows().get(i);
            float rowMidY = listTop - (i + (hasBars ? 0.40F : 0.50F)) * slotH;
            boolean hasRight = !row.rightText().isEmpty();
            float labelW = totalW * (hasRight ? 0.44F : 0.54F);
            float detailW = totalW * (hasRight ? 0.26F : 0.42F);
            float rightW = totalW * 0.26F;

            float s = maxRowScale;
            if (row.label().width() > 0) s = Math.min(s, labelW / row.label().width());
            if (row.detail().width() > 0) s = Math.min(s, detailW / row.detail().width());
            if (hasRight && row.rightText().width() > 0) s = Math.min(s, rightW / row.rightText().width());

            drawLeftAt(collector, pose, row.label(), leftX, rowMidY, s, hasBars ? row.color() : UiPalette.TEXT);
            if (!row.detail().isEmpty()) {
                float dx = hasRight ? leftX + totalW * 0.46F : leftX + totalW - row.detail().width() * s;
                drawLeftAt(collector, pose, row.detail(), dx, rowMidY, s, hasBars ? UiPalette.TEXT : row.color());
            }
            if (hasRight) {
                float rx = leftX + totalW - row.rightText().width() * s;
                drawLeftAt(collector, pose, row.rightText(), rx, rowMidY, s, UiPalette.MUTED);
            }
        }
        pose.popPose();
    }

    /** Emits strictly disjoint filled + track quads on z=0 so fill bars can NEVER Z-fight at any camera angle. */
    private void addBar(MatterMonitorRenderState state, float x, float y, float w, float h, int pct, int fillColor) {
        int clamped = Math.clamp(pct, 0, 100);
        float fw = clamped <= 0 ? 0.0F : Math.min(w, Math.max(w * 0.03F, w * (clamped / 100.0F)));
        if (fw > 0.0F) {
            state.quads.add(new MatterMonitorRenderState.Quad(x, y, x + fw, y + h, fillColor));
        }
        if (fw < w) {
            state.quads.add(new MatterMonitorRenderState.Quad(x + fw, y, x + w, y + h, UiPalette.PANEL));
        }
    }

    /**
     * Emits a crisp Ore-Gen (JEI WorldGen) area-curve chart on z = 0 with zero overlapping quads:
     * Y-axis + tick marks + labels (100%/50%/0% or Auto-Zoom min..max), X-axis, subtle 25%/50%/75%/100%
     * horizontal gridlines, smooth Hermite-interpolated shaded area fill, and a bright continuous contour line.
     */
    private void addOreGenChart(MatterMonitorRenderState state, float x, float y, float w, float h,
                                byte[] samples, MatterMonitorOptions.GraphScale scale, int color,
                                List<ChartLabel> outLabels) {
        if (samples == null || samples.length < 1 || w <= 0.12F || h <= 0.08F) return;
        float labelGutter = Math.clamp(w * 0.17F, 0.14F, 0.34F);
        float axisT = Math.clamp(Math.min(w, h) * 0.018F, 0.006F, 0.014F);
        float tickLen = axisT * 1.6F;
        float axisX = x + labelGutter;
        float plotX = axisX + axisT;
        float plotY = y + axisT;
        float plotW = Math.max(0.06F, (x + w) - plotX);
        float plotH = Math.max(0.06F, (y + h) - plotY);
        float plotTop = plotY + plotH;

        // Crisp L-shaped Y-axis and X-axis (disjoint from plot interior).
        state.quads.add(new MatterMonitorRenderState.Quad(axisX, y, axisX + axisT, plotTop, UiPalette.SLOT_EDGE));
        state.quads.add(new MatterMonitorRenderState.Quad(axisX + axisT, y, x + w, plotY, UiPalette.SLOT_EDGE));

        // Subtle left-side axis ticks at 0%, 25%, 50%, 75%, 100%.
        float gridHalf = Math.clamp(plotH * 0.009F, 0.0025F, 0.0055F);
        float[] refYs = {
                plotY + plotH * 0.25F,
                plotY + plotH * 0.50F,
                plotY + plotH * 0.75F,
                plotTop - gridHalf
        };
        for (float ry : refYs) {
            state.quads.add(new MatterMonitorRenderState.Quad(axisX - tickLen, ry - gridHalf, axisX, ry + gridHalf, UiPalette.BORDER));
        }

        int[] bounds = MatterMonitorOptions.computeChartBounds(samples, scale);
        int lo = bounds[0];
        int hi = bounds[1];
        float span = Math.max(1.0F, hi - lo);

        CachedText lblTop = cachedText(hi + "%");
        CachedText lblMid = cachedText(((lo + hi) / 2) + "%");
        CachedText lblBot = cachedText(lo + "%");
        int maxLblW = Math.max(1, Math.max(lblTop.width(), Math.max(lblMid.width(), lblBot.width())));
        float lblRightX = axisX - tickLen - axisT * 0.9F;
        float maxLblSpan = Math.max(0.05F, lblRightX - x);
        float lblScale = Math.min(Math.clamp(plotH * 0.022F, 0.0038F, 0.0115F), maxLblSpan / maxLblW);
        outLabels.add(new ChartLabel(lblTop, lblRightX, plotTop - lblScale * 3.5F, lblScale));
        outLabels.add(new ChartLabel(lblMid, lblRightX, plotY + plotH * 0.50F, lblScale));
        outLabels.add(new ChartLabel(lblBot, lblRightX, plotY + lblScale * 3.5F, lblScale));

        int areaCol = UiPalette.mix(UiPalette.RECESS, color, 0.36F);
        int strokeCol = UiPalette.tint(color, 0.32F);
        int bgCol = UiPalette.RECESS;
        int gridCol = UiPalette.PANEL;
        float strokeH = Math.clamp(plotH * 0.052F, 0.009F, 0.022F);

        // Always use an exact integer multiple of (samples.length - 1) intervals so EVERY sample point
        // lands on an exact slice vertex (zero peak attenuation on isolated 100% spikes at any wall width).
        int slices;
        if (samples.length <= 1) {
            slices = 1;
        } else {
            int intervals = samples.length - 1;
            int subPerInterval = Math.clamp(Math.round((plotW * 38.0F) / intervals), 2, 4);
            slices = intervals * subPerInterval;
        }
        float sliceW = plotW / slices;
        float prevNorm = sampleCurveNorm(samples, 0.0F, lo, span);

        for (int s = 0; s < slices; s++) {
            float nextT = (s + 1) / (float) slices;
            float nextNorm = sampleCurveNorm(samples, nextT, lo, span);
            float sx0 = plotX + s * sliceW;
            float sx1 = (s == slices - 1) ? (x + w) : (plotX + (s + 1) * sliceW);

            float top0 = plotY + Math.clamp(prevNorm * plotH, strokeH, plotH);
            float top1 = plotY + Math.clamp(nextNorm * plotH, strokeH, plotH);
            float bot0 = Math.max(plotY, top0 - strokeH);
            float bot1 = Math.max(plotY, top1 - strokeH);

            // 1. Filled area under the Ore-Gen curve
            if (bot0 > plotY + 0.0005F || bot1 > plotY + 0.0005F) {
                state.quads.add(new MatterMonitorRenderState.Quad(sx0, plotY, bot0, sx1, plotY, bot1, areaCol));
            }
            // 2. Bright continuous curve contour line
            state.quads.add(new MatterMonitorRenderState.Quad(sx0, bot0, top0, sx1, bot1, top1, strokeCol));

            // 3. Dark chart background + horizontal 25%/50%/75%/100% gridlines strictly above the curve (zero overlap!)
            float curL = top0;
            float curR = top1;
            for (float ry : refYs) {
                float gBot = Math.max(plotY, ry - gridHalf);
                float gTop = Math.min(plotTop, ry + gridHalf);
                float bgTopL = Math.max(curL, Math.min(plotTop, gBot));
                float bgTopR = Math.max(curR, Math.min(plotTop, gBot));
                if (bgTopL > curL + 0.0004F || bgTopR > curR + 0.0004F) {
                    state.quads.add(new MatterMonitorRenderState.Quad(sx0, curL, bgTopL, sx1, curR, bgTopR, bgCol));
                }
                curL = bgTopL;
                curR = bgTopR;
                float glTopL = Math.max(curL, Math.min(plotTop, gTop));
                float glTopR = Math.max(curR, Math.min(plotTop, gTop));
                if (glTopL > curL + 0.0004F || glTopR > curR + 0.0004F) {
                    state.quads.add(new MatterMonitorRenderState.Quad(sx0, curL, glTopL, sx1, curR, glTopR, gridCol));
                }
                curL = glTopL;
                curR = glTopR;
            }
            if (plotTop > curL + 0.0004F || plotTop > curR + 0.0004F) {
                state.quads.add(new MatterMonitorRenderState.Quad(sx0, curL, plotTop, sx1, curR, plotTop, bgCol));
            }
            prevNorm = nextNorm;
        }
    }

    /** Smooth C1 cubic Hermite interpolation across {@code samples} normalized to [0..1] over {@code [lo, lo + span]}. */
    private static float sampleCurveNorm(byte[] samples, float t, int lo, float span) {
        int n = samples.length;
        if (n <= 1) {
            int v = n == 1 ? Math.clamp(samples[0] & 0xFF, 0, 100) : 0;
            return Math.clamp((v - lo) / span, 0.0F, 1.0F);
        }
        float pos = Math.clamp(t, 0.0F, 1.0F) * (n - 1);
        int i0 = Math.min(n - 2, (int) pos);
        float u = pos - i0;
        float smooth = u * u * (3.0F - 2.0F * u);
        float v0 = Math.clamp(samples[i0] & 0xFF, 0, 100);
        float v1 = Math.clamp(samples[i0 + 1] & 0xFF, 0, 100);
        float interp = v0 + (v1 - v0) * smooth;
        return Math.clamp((interp - lo) / span, 0.0F, 1.0F);
    }

    private static int alertColor(AlertLevel alert, int fallback) {
        return switch (alert) {
            case GOOD -> UiPalette.PORT_ENERGY_INPUT;
            case WARN -> UiPalette.AMBER;
            case CRIT -> UiPalette.EMBER;
            case NONE -> fallback;
        };
    }

    private static String formatTankTitle(String raw) {
        if (raw == null || raw.isEmpty()) return "STORAGE";
        if ("EMPTY".equals(raw) || "ENERGY".equals(raw) || "MATRIX".equals(raw) || "REACTOR".equals(raw)) return raw;
        int colon = raw.indexOf(':');
        String path = colon >= 0 ? raw.substring(colon + 1) : raw;
        return shortId(path).toUpperCase(Locale.ROOT);
    }

    private static String shortId(String path) {
        String clean = path.replace('_', ' ');
        return clean.length() > 14 ? clean.substring(0, 14) : clean;
    }

    private static void drawCentered(SubmitNodeCollector collector, PoseStack pose, CachedText text, float y, int color) {
        if (text.isEmpty()) return;
        float x = -text.width() / 2.0F;
        collector.submitText(pose, x, y, text.visual(),
                false, Font.DisplayMode.NORMAL, LightCoordsUtil.FULL_BRIGHT, color, 0, 0);
    }

    private static void drawLeftAt(SubmitNodeCollector collector, PoseStack pose, CachedText text, float worldX, float worldY, float scale, int color) {
        if (text.isEmpty()) return;
        pose.pushPose();
        pose.translate(worldX, worldY, 0.0F);
        pose.scale(scale, -scale, scale);
        collector.submitText(pose, 0.0F, -4.0F, text.visual(),
                false, Font.DisplayMode.NORMAL, LightCoordsUtil.FULL_BRIGHT, color, 0, 0);
        pose.popPose();
    }

    private static void drawRightAt(SubmitNodeCollector collector, PoseStack pose, CachedText text, float rightWorldX, float worldY, float scale, int color) {
        if (text.isEmpty()) return;
        pose.pushPose();
        pose.translate(rightWorldX, worldY, 0.0F);
        pose.scale(scale, -scale, scale);
        collector.submitText(pose, -text.width(), -4.0F, text.visual(),
                false, Font.DisplayMode.NORMAL, LightCoordsUtil.FULL_BRIGHT, color, 0, 0);
        pose.popPose();
    }

    private static void drawCenteredAt(SubmitNodeCollector collector, PoseStack pose, CachedText text, float worldX, float worldY, float scale, int color) {
        if (text.isEmpty()) return;
        pose.pushPose();
        pose.translate(worldX, worldY, 0.0F);
        pose.scale(scale, -scale, scale);
        float x = -text.width() / 2.0F;
        collector.submitText(pose, x, -4.0F, text.visual(),
                false, Font.DisplayMode.NORMAL, LightCoordsUtil.FULL_BRIGHT, color, 0, 0);
        pose.popPose();
    }
}
