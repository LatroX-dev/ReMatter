package dev.latrox.rematter.client;

import static dev.latrox.rematter.client.MachineReadout.number;
import static dev.latrox.rematter.client.MachineReadout.tr;
import static dev.latrox.rematter.client.MachineReadout.ui;
import static dev.latrox.rematter.client.MachineScreen.inside;
import static dev.latrox.rematter.client.UiPalette.ACCENT_BRIGHT;
import static dev.latrox.rematter.client.UiPalette.BORDER;
import static dev.latrox.rematter.client.UiPalette.MUTED;
import static dev.latrox.rematter.client.UiPalette.TEXT;
import static dev.latrox.rematter.client.UiPalette.WARNING;

import dev.latrox.rematter.content.IndustrialStructure;
import dev.latrox.rematter.content.MachineCellAccess;
import dev.latrox.rematter.content.MachineEnergyPolicy;
import dev.latrox.rematter.content.MachineKind;
import dev.latrox.rematter.content.ModContent;
import dev.latrox.rematter.content.generation.PassiveGenerators;
import dev.latrox.rematter.network.ClientChunkMaps;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/** Upgrade rows, anchor status and the matching hover targets. */
record MachineUpgradesPanel(MachineReadout readout, Font font) {
    boolean hasThirdUpgradeSlot() {
        return readout.menu().slots.get(MachineCellAccess.PARALLEL_SLOT).isActive();
    }

    boolean hasFourthUpgradeSlot() {
        return readout.menu().slots.get(MachineCellAccess.MASS_COMPRESSION_SLOT).isActive();
    }

    void drawUpgrades(GuiGraphicsExtractor g) {
        int eff = readout.installedUpgrades(MachineCellAccess.EFFICIENCY_SLOT, ModContent.EFFICIENCY_UPGRADE.get());
        int bufMult = MachineEnergyPolicy.bufferMultiplier(eff);
        int cap = Math.max(1, readout.menu().progress().energyCapacity());
        String capStr = Quantities.compact(cap);
        if (readout.kind() == MachineKind.RESONANCE_GENERATOR) {
            int range = PassiveGenerators.resonanceRange(eff);
            int maxOres = PassiveGenerators.resonanceMaxOres(eff);
            int voidRate = PassiveGenerators.resonanceEndVoidRate(eff);
            ScreenChrome.icon(g, UiIcon.ENERGY, 10, 22, readout.accent());
            text(g, ui("resonance_tuning_title").getString(), 28, 22, 176, TEXT);
            text(g, ui("resonance_tuning_stats", range, maxOres, number(voidRate)).getString(), 28, 31, 176,
                    readout.accent());

            text(g, ui("efficiency").getString() + " (" + eff + "/" + MachineEnergyPolicy.MAX_UPGRADES + ")", 35, 42,
                    168, TEXT);
            text(g, ui("resonance_efficiency_row", range, maxOres, capStr + " FE", bufMult).getString(), 35, 52, 168,
                    eff > 0 ? readout.accent() : MUTED);

            int line = 0;
            for (var part : font.split(tr("passive.hint.resonance_upgrade"), 190)) {
                if (line >= 4) break;
                g.text(font, part, 12, 67 + line++ * 10, MUTED, false);
            }
            return;
        }
        int spd = readout.installedUpgrades(MachineCellAccess.SPEED_SLOT, ModContent.SPEED_UPGRADE.get());
        int spdMult = MachineEnergyPolicy.speedMultiplier(spd);
        int surchargePct = Math.max(0, MachineEnergyPolicy.costPercent(spd, 0) - 100);
        int costPct = MachineEnergyPolicy.costPercent(spd, eff);

        text(g, ui("speed").getString() + " (" + spd + "/" + MachineEnergyPolicy.MAX_UPGRADES + ")", 35, 21, 168, TEXT);
        text(g, ui("upgrade_speed_row", spdMult, surchargePct).getString(), 35, 31, 168,
                spd > 0 ? readout.accent() : MUTED);

        text(g, ui("efficiency").getString() + " (" + eff + "/" + MachineEnergyPolicy.MAX_UPGRADES + ")", 35, 42, 168,
                TEXT);
        text(g, ui("upgrade_efficiency_row", costPct, capStr + " FE", bufMult).getString(), 35, 52, 168,
                eff > 0 ? readout.accent() : MUTED);

        boolean third = hasThirdUpgradeSlot();
        boolean fourth = hasFourthUpgradeSlot();
        if (third) {
            if (IndustrialStructure.isIndustrial(readout.kind())) {
                int par = readout.installedUpgrades(MachineCellAccess.PARALLEL_SLOT, ModContent.PARALLEL_UPGRADE.get());
                text(g, ui("parallel").getString() + " (" + par + "/3)", 35, 63, 168, TEXT);
                text(g, ui("upgrade_parallel_row", par).getString(), 35, 73, 168, par > 0 ? readout.accent() : MUTED);
            } else if (readout.kind() == MachineKind.DEEP_EXTRACTOR) {
                int focus = readout.menu()
                                    .slots.get(MachineCellAccess.PARALLEL_SLOT)
                                    .getItem()
                                    .is(ModContent.EXTRACTION_FOCUS_UPGRADE.get())
                        ? 1
                        : 0;
                text(g,
                        Component.translatable("item.rematter.extraction_focus_upgrade").getString() + " (" + focus
                                + "/1)",
                        35, 63, 168, TEXT);
                text(g, ui(focus > 0 ? "upgrade_focus_active" : "upgrade_focus_inactive").getString(), 35, 73, 168,
                        focus > 0 ? readout.accent() : MUTED);
            } else if (readout.kind() == MachineKind.DECOMPOSER) {
                int rec = readout.menu()
                                  .slots.get(MachineCellAccess.PARALLEL_SLOT)
                                  .getItem()
                                  .is(ModContent.ENRICHMENT_UPGRADE.get())
                        ? 1
                        : 0;
                text(g, Component.translatable("item.rematter.enrichment_upgrade").getString() + " (" + rec + "/1)", 35,
                        63, 168, TEXT);
                text(g, ui(rec > 0 ? "upgrade_enrichment_active" : "upgrade_enrichment_inactive").getString(), 35, 73,
                        168, rec > 0 ? readout.accent() : MUTED);
            } else {
                int press = readout.menu()
                                    .slots.get(MachineCellAccess.PARALLEL_SLOT)
                                    .getItem()
                                    .is(ModContent.PRESSURE_MODULE.get())
                        ? 1
                        : 0;
                text(g, Component.translatable("item.rematter.pressure_module").getString() + " (" + press + "/1)", 35,
                        63, 168, TEXT);
                text(g, ui(press > 0 ? "upgrade_pressure_active" : "upgrade_pressure_inactive").getString(), 35, 73,
                        168, press > 0 ? readout.accent() : MUTED);
            }
        }
        if (fourth) {
            if (readout.kind() == MachineKind.INDUSTRIAL_DECOMPOSER) {
                int rec = readout.menu()
                                  .slots.get(MachineCellAccess.MASS_COMPRESSION_SLOT)
                                  .getItem()
                                  .is(ModContent.ENRICHMENT_UPGRADE.get())
                        ? 1
                        : 0;
                text(g, Component.translatable("item.rematter.enrichment_upgrade").getString() + " (" + rec + "/1)", 35,
                        84, 168, TEXT);
                text(g, ui(rec > 0 ? "upgrade_enrichment_active" : "upgrade_enrichment_inactive").getString(), 35, 94,
                        168, rec > 0 ? readout.accent() : MUTED);
            } else {
                int comp = readout.menu()
                                   .slots.get(MachineCellAccess.MASS_COMPRESSION_SLOT)
                                   .getItem()
                                   .is(ModContent.MASS_COMPRESSION_UPGRADE.get())
                        ? 1
                        : 0;
                text(g,
                        Component.translatable("item.rematter.mass_compression_upgrade").getString() + " (" + comp
                                + "/1)",
                        35, 84, 168, TEXT);
                text(g, ui(comp > 0 ? "upgrade_compression_active" : "upgrade_compression_inactive").getString(), 35,
                        94, 168, comp > 0 ? readout.accent() : MUTED);
            }
        } else if (third) {
            ScreenChrome.icon(g, UiIcon.ENERGY, 10, 89, readout.accent());
            text(g, ui("upgrade_totals_line", spdMult, costPct, capStr).getString(), 28, 93, 176, TEXT);
        } else {
            ScreenChrome.icon(g, UiIcon.ENERGY, 10, 66, readout.accent());
            text(g, ui("upgrade_totals_line", spdMult, costPct, capStr).getString(), 28, 70, 176, TEXT);
            g.fill(12, 84, 204, 85, BORDER);
            int line = 0;
            for (var part : font.split(ui("upgrade_synergy_note"), 190)) {
                if (line >= 2) break;
                g.text(font, part, 12, 88 + line++ * 10, MUTED, false);
            }
        }
    }

    void drawAnchor(GuiGraphicsExtractor g) {
        boolean installed = readout.menu().slots.get(MachineCellAccess.ANCHOR_SLOT).hasItem();
        boolean active = readout.extraFlag("anchorActive");
        long total = readout.extraNumber("anchorTotal");
        long max = Math.max(1L, readout.extraNumber("anchorMax"));
        text(g, Component.translatable("item.rematter.anchor_upgrade").getString(), 100, 30, 82, TEXT);

        ScreenChrome.icon(g,
                installed && active ? UiIcon.STATUS_WORKING
                        : installed ? UiIcon.STATUS_BLOCKED
                                    : UiIcon.LOCATE,
                98, 51,
                installed && active ? -1
                        : installed ? -1
                                    : MUTED);
        String anchorLine = !installed ? ui("upgrade_anchor_empty").getString()
                : active ? ui("upgrade_anchor_active", readout.extraNumber("anchorForced"), total, max).getString()
                         : ui("upgrade_anchor_inactive", total, max).getString();
        text(g, anchorLine, 115, 55, 90, installed && active ? readout.accent() : installed ? WARNING : MUTED);

        text(g, Component.translatable("screen.rematter.spatial_anchor.quota", total, max).getString(), 100, 68, 104,
                total >= max && !active ? WARNING : TEXT);
        int line = 0;
        for (var part : font.split(ui(IndustrialStructure.isIndustrial(readout.kind()) ? "anchor_multiblock_note"
                                                                                       : "anchor_machine_note"),
                     104)) {
            if (line >= 3) break;
            g.text(font, part, 100, 78 + line++ * 9, MUTED, false);
        }

        g.fill(12, 111, 18, 117, active ? ACCENT_BRIGHT : readout.accent());
        text(g, Component.translatable("screen.rematter.chunk_map.legend_this").getString(), 21, 110, 58, TEXT);
        g.fill(82, 111, 88, 117, WARNING);
        text(g, Component.translatable("screen.rematter.chunk_map.legend_other").getString(), 91, 110, 54, MUTED);
        var map = ClientChunkMaps.forContainer(readout.menu().containerId);
        if (map != null) {
            text(g,
                    Component
                            .translatable(
                                    "screen.rematter.chunk_map.chunk_coords", map.centerChunkX(), map.centerChunkZ())
                            .getString(),
                    148, 110, 58, MUTED);
        }
    }

    void upgradeTooltip(GuiGraphicsExtractor g, int x, int y, int mx, int my) {
        if (readout.kind() == MachineKind.RESONANCE_GENERATOR) {
            if (inside(x, y, 8, 20, 200, 20) || inside(x, y, 33, 41, 175, 20) || inside(x, y, 8, 62, 200, 50)) {
                tooltip(g, efficiencySlotDetails(), mx, my);
            }
        } else {
            boolean third = hasThirdUpgradeSlot();
            boolean fourth = hasFourthUpgradeSlot();
            if (inside(x, y, 33, 20, 175, 20))
                tooltip(g, speedSlotDetails(), mx, my);
            else if (inside(x, y, 33, 41, 175, 20))
                tooltip(g, efficiencySlotDetails(), mx, my);
            else if (third && inside(x, y, 33, 62, 175, 20))
                tooltip(g,
                        IndustrialStructure.isIndustrial(readout.kind())
                                ? List.of(ui("parallel"), tr("parallel_upgrade_hint"), tr("upgrade_install_hint"))
                                : readout.kind() == MachineKind.DEEP_EXTRACTOR
                                ? List.of(Component.translatable("item.rematter.extraction_focus_upgrade"),
                                          tr("focus_upgrade_hint"), tr("upgrade_install_hint"))
                                : readout.kind() == MachineKind.DECOMPOSER
                                ? List.of(Component.translatable("item.rematter.enrichment_upgrade"),
                                          tr("enrichment_upgrade_hint"), tr("upgrade_install_hint"))
                                : List.of(Component.translatable("item.rematter.pressure_module"),
                                          tr("pressure_upgrade_hint"), tr("upgrade_install_hint")),
                        mx, my);
            else if (fourth && inside(x, y, 33, 83, 175, 20))
                tooltip(g,
                        readout.kind() == MachineKind.INDUSTRIAL_DECOMPOSER
                                ? List.of(Component.translatable("item.rematter.enrichment_upgrade"),
                                          tr("enrichment_upgrade_hint"), tr("upgrade_install_hint"))
                                : List.of(Component.translatable("item.rematter.mass_compression_upgrade"),
                                          tr("mass_compression_hint"), tr("upgrade_install_hint")),
                        mx, my);
            else if (!fourth && inside(x, y, 8, third ? 83 : 62, 200, third ? 28 : 50))
                tooltip(g,
                        List.of(readout.upgradeSummaryLine(), ui("upgrade_synergy_note"), tr("upgrade_install_hint")),
                        mx, my);
        }
    }

    void anchorTooltip(GuiGraphicsExtractor g, int x, int y, int mx, int my) {
        var mapTip = ChunkMapWidget.tooltip(x, y, 8, 22, 4, ClientChunkMaps.forContainer(readout.menu().containerId),
                readout.extraFlag("anchorActive"));
        if (mapTip != null) tooltip(g, mapTip, mx, my);
    }

    List<Component> speedSlotDetails() {
        return List.of(ui("speed"), tr("speed_upgrade_hint"), tr("upgrade_install_hint"));
    }

    List<Component> efficiencySlotDetails() {
        if (readout.kind() == MachineKind.RESONANCE_GENERATOR) {
            return List.of(ui("efficiency"), tr("passive.hint.resonance_upgrade"), tr("upgrade_install_hint"));
        }
        return List.of(ui("efficiency"), tr("efficiency_upgrade_hint"), tr("upgrade_install_hint"));
    }

    private void tooltip(GuiGraphicsExtractor g, List<Component> lines, int x, int y) {
        if (!lines.isEmpty()) g.setComponentTooltipForNextFrame(font, lines, x, y);
    }

    private void text(GuiGraphicsExtractor g, String v, int x, int y, int width, int color) {
        ScreenChrome.text(g, font, v, x, y, width, color);
    }
}
