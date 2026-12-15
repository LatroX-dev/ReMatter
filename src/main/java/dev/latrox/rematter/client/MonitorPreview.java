package dev.latrox.rematter.client;

import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.MachineKind;
import dev.latrox.rematter.content.MatterMonitorBlockEntity;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.AlertLevel;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.DisplayMode;
import dev.latrox.rematter.content.MatterMonitorMenu;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/** Renders the live reading and the mode-specific preview above the monitor controls. */
record MonitorPreview(MatterMonitorMenu menu, Font font) {
    static final int ACCENT = UiPalette.machineAccent(MachineKind.TERMINAL);

    static Component tr(String key, Object... args) {
        return Component.translatable("screen.rematter.matter_monitor." + key, args);
    }

    void draw(GuiGraphicsExtractor g, boolean targetTab) {
        boolean ready = menu.networkReady();
        ScreenChrome.icon(g, ready ? UiIcon.NETWORK_ONLINE : UiIcon.NETWORK_OFFLINE, 12, 22, ready ? UiPalette.ACCENT_BRIGHT : UiPalette.MUTED);
        ScreenChrome.text(g, font, previewLine(), 32, 26, 204, ready ? UiPalette.TEXT : UiPalette.WARNING);

        if (targetTab) {
            if (menu.displayMode() == DisplayMode.SUBSTANCE) {
                String watchLine = tr("watchlist_footer", menu.watchlist().size(), MatterMonitorBlockEntity.MAX_WATCHLIST).getString();
                ScreenChrome.text(g, font, watchLine, 12, 206, 224, UiPalette.MUTED);
                return;
            }
            int contentY = menu.displayMode() == DisplayMode.TANK_LEVEL ? 92 : 74;
            int row = 0;
            for (var part : font.split(tr("mode_hint." + menu.displayMode().id()), 210)) {
                if (row >= 3) break;
                g.text(font, part, 18, contentY + row++ * 10, UiPalette.MUTED, false);
            }
            if (menu.displayMode() == DisplayMode.TANK_LEVEL && menu.remotePos() != null) {
                String remoteInfo = tr("remote_bound_line",
                        menu.remotePos().getX(), menu.remotePos().getY(), menu.remotePos().getZ(),
                        menu.remoteLabel().isEmpty() ? "" : " · " + menu.remoteLabel()).getString();
                ScreenChrome.text(g, font, remoteInfo, 18, contentY + 34, 210, UiPalette.ACCENT_BRIGHT);
            }
            drawModePreviewExtras(g, ready, contentY);
            int hintRow = 0;
            for (var part : font.split(tr("wall_cycle_hint"), 210)) {
                if (hintRow >= 2) break;
                g.text(font, part, 18, 194 + hintRow++ * 10, UiPalette.DISABLED, false);
            }
        }
    }

    private void drawModePreviewExtras(GuiGraphicsExtractor g, boolean ready, int contentY) {
        if (!ready) return;
        if (menu.displayMode() == DisplayMode.OVERVIEW) {
            var ov = menu.overview();
            int pwrPct = MatterMonitorBlockEntity.safePercent(ov.energyStored(), ov.energyCap());
            int matPct = MatterMonitorBlockEntity.safePercent(ov.storageUsed(), ov.storageCap());
            int priPct = MatterMonitorBlockEntity.safePercent(ov.primalStored(), ov.primalCap());
            drawMiniBar(g, 18, contentY + 38, 210, tr("overview_power", pwrPct, (ov.netFePerTick() >= 0L ? "+" : "") + Quantities.compact(ov.netFePerTick())).getString(), pwrPct, UiPalette.EMBER);
            drawMiniBar(g, 18, contentY + 55, 210, tr("overview_matter", matPct, Quantities.compact(ov.storageUsed())).getString(), matPct, UiPalette.ACCENT);
            drawMiniBar(g, 18, contentY + 72, 210, tr("overview_primal", priPct, Quantities.compact(ov.primalStored())).getString(), priPct, UiPalette.PRIMAL);
            return;
        }
        int pct = currentPercent();
        if (pct >= 0) {
            AlertLevel alert = MatterMonitorBlockEntity.evaluateAlert(menu.thresholdMode(), menu.warnThreshold(), menu.critThreshold(), pct);
            int col = switch (alert) {
                case GOOD -> UiPalette.PORT_ENERGY_INPUT;
                case WARN -> UiPalette.AMBER;
                case CRIT -> UiPalette.EMBER;
                case NONE -> menu.displayMode() == DisplayMode.TANK_LEVEL && menu.detailColor() != 0
                        ? UiPalette.ensureScreenContrast(menu.detailColor()) : ACCENT;
            };
            String barText = menu.detailSub().isEmpty() ? pct + "%" : pct + "% · " + menu.detailSub();
            drawMiniBar(g, 18, contentY + 52, 210, barText, pct, col);
        }
    }

    private void drawMiniBar(GuiGraphicsExtractor g, int x, int y, int w, String label, int pct, int color) {
        ScreenChrome.text(g, font, label, x, y, w, UiPalette.TEXT);
        int barY = y + 9;
        int fill = Math.clamp(pct * w / 100, 0, w);
        if (fill > 0) g.fill(x, barY, x + fill, barY + 3, color);
        if (fill < w) g.fill(x + fill, barY, x + w, barY + 3, UiPalette.PANEL);
    }

    private int currentPercent() {
        return switch (menu.displayMode()) {
            case NETWORK_ENERGY, TANK_LEVEL -> menu.secondaryValue() > 0L
                    ? MatterMonitorBlockEntity.safePercent(menu.primaryValue(), menu.secondaryValue()) : -1;
            case REACTOR_FLUX -> (int) Math.clamp(menu.primaryValue() / 10L, 0L, 100L);
            case NETWORK_STATUS -> menu.secondaryValue() > 0L
                    ? MatterMonitorBlockEntity.safePercent(menu.primaryValue(), menu.secondaryValue()) : -1;
            default -> -1;
        };
    }

    private String previewLine() {
        if (!menu.networkReady()) {
            return tr(menu.displayMode() == DisplayMode.TANK_LEVEL ? "no_tank" : "offline").getString();
        }
        return switch (menu.displayMode()) {
            case SUBSTANCE -> {
                SubstanceKey shown = effectivePrimaryTarget(menu);
                if (shown == null) {
                    yield menu.watchlist().isEmpty() ? tr("unset").getString()
                            : tr("watchlist_active", menu.watchlist().size()).getString();
                }
                yield SubstanceNames.labelled(shown).getString() + ": " + Quantities.compact(menu.primaryValue())
                        + (menu.trendValue() == 0L ? "" : " (" + (menu.trendValue() > 0 ? "+" : "") + Quantities.compact(menu.trendValue()) + "/m)");
            }
            case NETWORK_ENERGY -> Quantities.compact(menu.primaryValue()) + " / " + Quantities.compact(menu.secondaryValue()) + " FE ("
                    + (menu.trendValue() >= 0 ? "+" : "") + Quantities.compact(menu.trendValue()) + " FE/t)";
            case REACTOR_FLUX -> (menu.primaryValue() / 10L) + "% Flux · +" + Quantities.compact(menu.trendValue()) + " FE/t";
            case NETWORK_STATUS -> menu.primaryValue() + "/" + menu.secondaryValue() + " active · " + menu.trendValue() + " stalled";
            case TANK_LEVEL -> {
                String lbl = menu.detailLabel().isEmpty() ? "Storage" : menu.detailLabel();
                int pct = MatterMonitorBlockEntity.safePercent(menu.primaryValue(), menu.secondaryValue());
                String unit = menu.detailUnit().isEmpty() ? "" : " " + menu.detailUnit();
                yield lbl + ": " + Quantities.compact(menu.primaryValue()) + " / " + Quantities.compact(menu.secondaryValue()) + unit + " (" + pct + "%)";
            }
            case OVERVIEW -> {
                var ov = menu.overview();
                int pwrPct = MatterMonitorBlockEntity.safePercent(ov.energyStored(), ov.energyCap());
                yield "PWR " + pwrPct + "% · " + ov.activeWorkers() + "/" + ov.totalWorkers() + " active · " + ov.stalledWorkers() + " stalled";
            }
        };
    }

    static @Nullable SubstanceKey effectivePrimaryTarget(MatterMonitorMenu menu) {
        boolean wall = menu.wallWidth() >= 2 || menu.wallHeight() >= 2;
        return (wall && !menu.watchlist().isEmpty()) ? menu.watchlist().get(0) : menu.target();
    }
}
