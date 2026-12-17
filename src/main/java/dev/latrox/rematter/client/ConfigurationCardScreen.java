package dev.latrox.rematter.client;

import dev.latrox.rematter.client.ui.DarkButton;
import dev.latrox.rematter.content.ConfigurationCardData;
import dev.latrox.rematter.content.ConfigurationCardMenu;
import dev.latrox.rematter.content.MachinePortMode;
import dev.latrox.rematter.content.MachinePortMode.Side;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.DisplayMode;
import dev.latrox.rematter.content.PipeDistributionMode;
import dev.latrox.rematter.content.PipeSideOverride;
import dev.latrox.rematter.content.PortSides;
import dev.latrox.rematter.content.RedstoneMode;
import dev.latrox.rematter.content.SecurityMode;
import dev.latrox.rematter.content.StorageBinSideMode;
import dev.latrox.rematter.energy.EnergyCubeSideMode;
import dev.latrox.rematter.network.ConfigurationCardPayload;
import dev.latrox.rematter.network.ConfigurationCardPayload.Action;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import org.anti_ad.mc.ipn.api.IPNIgnore;
import org.anti_ad.mc.ipn.api.IPNPlayerSideOnly;
import org.jspecify.annotations.Nullable;

/**
 * Interactive editor for a held Configuration Card:
 * lets players inspect stored setups, toggle per-section ApplyMask flags, edit port sides & settings in place,
 * or clear the card cleanly.
 */
@IPNIgnore
@IPNPlayerSideOnly
public final class ConfigurationCardScreen extends AbstractContainerScreen<ConfigurationCardMenu> {
    private static final int WIDTH = 228;
    private static final int HEIGHT = 200;
    private static final int ACCENT = UiPalette.ACCENT;
    private static final String[] MASK_KEYS = {"sides", "mode", "filter", "redstone", "security", "thresholds"};

    private final DarkButton[] maskButtons = new DarkButton[6];
    private DarkButton editBtn0, editBtn1, editBtn2, editBtn3, editBtn4, editBtn5;
    private DarkButton resetMaskBtn, clearCardBtn;
    private SideDiagram sideDiagram;

    public ConfigurationCardScreen(ConfigurationCardMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, WIDTH, HEIGHT);
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("screen.rematter.config_card." + key, args);
    }

    private void send(Action action, int arg) {
        ClientPacketDistributor.sendToServer(new ConfigurationCardPayload.Command(menu.containerId, action, arg));
    }

    private int stepDirection() {
        return minecraft != null && minecraft.hasShiftDown() ? -1 : 1;
    }

    @Override
    protected void init() {
        super.init();

        // Row 1 & 2 (y = 22, 41): 6 ApplyMask section toggles (66x16 each, 3px gap)
        for (int i = 0; i < 6; i++) {
            int bit = i;
            int col = i % 3;
            int row = i / 3;
            maskButtons[i] = addRenderableWidget(DarkButton.create(
                    tr("mask." + MASK_KEYS[i]),
                    tr("mask_hint." + MASK_KEYS[i]),
                    leftPos + 12 + col * 69, topPos + 22 + row * 19, 66, 16,
                    b -> send(Action.TOGGLE_MASK_BIT, bit)));
            maskButtons[i].setAccent(ACCENT);
        }

        // Interactive 6-face SideDiagram (visible when stored card has configurable port sides)
        sideDiagram = new SideDiagram(new CardSideHost(), font, leftPos + 24, topPos + 66, this::addRenderableWidget);

        // 6 reusable edit buttons positioned cleanly in 2 columns inside the editor inset
        editBtn0 = addRenderableWidget(DarkButton.create(Component.literal("-"), tr("edit_hint"),
                leftPos + 18, topPos + 123, 94, 16, b -> send(Action.CYCLE_MODE, stepDirection())));
        editBtn1 = addRenderableWidget(DarkButton.create(Component.literal("-"), tr("edit_hint"),
                leftPos + 116, topPos + 123, 94, 16, b -> send(Action.CYCLE_SECURITY, stepDirection())));
        editBtn2 = addRenderableWidget(DarkButton.create(Component.literal("-"), tr("edit_hint"),
                leftPos + 18, topPos + 143, 94, 16, b -> send(Action.CYCLE_REDSTONE, stepDirection())));
        editBtn3 = addRenderableWidget(DarkButton.create(Component.literal("-"), tr("edit_hint"),
                leftPos + 116, topPos + 143, 94, 16, b -> send(Action.TOGGLE_SECONDARY, stepDirection())));
        editBtn4 = addRenderableWidget(DarkButton.create(Component.literal("-"), tr("edit_hint"),
                leftPos + 18, topPos + 123, 94, 16, b -> send(Action.TOGGLE_TERTIARY, stepDirection())));
        editBtn5 = addRenderableWidget(DarkButton.create(Component.literal("-"), tr("edit_hint"),
                leftPos + 116, topPos + 123, 94, 16, b -> send(Action.TOGGLE_QUATERNARY, stepDirection())));
        for (var b : List.of(editBtn0, editBtn1, editBtn2, editBtn3, editBtn4, editBtn5)) b.setAccent(ACCENT);

        // Footer buttons (y = 176..192)
        resetMaskBtn = addRenderableWidget(DarkButton.create(tr("select_all"), tr("select_all_hint"),
                leftPos + 12, topPos + 176, 98, 16, b -> send(Action.RESET_MASK, 0)));
        resetMaskBtn.setAccent(ACCENT);

        clearCardBtn = addRenderableWidget(DarkButton.labelIcon(UiIcon.CLEAR, tr("clear"), tr("clear_hint"),
                leftPos + 114, topPos + 176, 102, 16, b -> send(Action.CLEAR_CARD, 0)));
        clearCardBtn.setAccent(UiPalette.EMBER);

        refresh();
    }

    @Override protected void setInitialFocus() {}

    public List<Rect2i> viewerExclusionAreas() { return List.of(); }

    private boolean hasSideDiagram(@Nullable ConfigurationCardData data) {
        if (data == null) return false;
        return switch (data.kind()) {
            case "pressurized_tank", "energy_cube", "storage_bin", "fluid_pump", "charging_pad", "matter_void" -> true;
            case "machine" -> data.machineSetup().map(s -> MachinePortMode.configurable(s.sourceKind())).orElse(false);
            default -> false;
        };
    }

    private void refresh() {
        if (resetMaskBtn == null) return;
        var data = menu.cardData();
        String kind = data == null ? "empty" : data.kind();
        int applicable = data == null ? 0 : ConfigurationCardData.applicableMaskForKind(kind);
        int mask = data == null ? 0 : data.applyMask();

        for (int i = 0; i < 6; i++) {
            int bit = 1 << i;
            boolean relevant = (applicable & bit) != 0;
            maskButtons[i].visible = true;
            maskButtons[i].active = relevant;
            maskButtons[i].setSelected(relevant && (mask & bit) != 0);
        }

        boolean showSides = hasSideDiagram(data);
        sideDiagram.update(showSides);

        for (var b : List.of(editBtn0, editBtn1, editBtn2, editBtn3, editBtn4, editBtn5)) {
            b.visible = b.active = false;
            b.setSelected(false);
        }

        if (data != null) {
            switch (kind) {
                case "machine" -> data.machineSetup().ifPresent(s -> {
                    int r1 = showSides ? topPos + 123 : topPos + 84;
                    int r2 = showSides ? topPos + 143 : topPos + 104;
                    configureBtn(editBtn0, leftPos + 18, r1, tr("val.automation", onOff(s.automation())), s.automation());
                    configureBtn(editBtn1, leftPos + 116, r1, securityLabel(s.securityMode()), s.securityMode() != null && s.securityMode() != SecurityMode.PUBLIC);
                    configureBtn(editBtn2, leftPos + 18, r2, Component.translatable("screen.rematter.redstone." + s.redstoneMode().getSerializedName()), s.redstoneMode() != dev.latrox.rematter.content.RedstoneMode.IGNORED);
                    configureBtn(editBtn3, leftPos + 116, r2, tr("val.auto_eject", onOff(s.autoEject())), s.autoEject());
                    if (!showSides) {
                        configureBtn(editBtn4, leftPos + 18, topPos + 124, tr("val.running", onOff(s.running())), s.running());
                        configureBtn(editBtn5, leftPos + 116, topPos + 124, tr("val.repeat", onOff(s.repeat())), s.repeat());
                    }
                });
                case "energy_cube" -> data.energyCubeSetup().ifPresent(s -> {
                    configureBtn(editBtn1, leftPos + 18, topPos + 132, securityLabel(s.securityMode()), s.securityMode() != null && s.securityMode() != SecurityMode.PUBLIC);
                    editBtn1.setWidth(192);
                });
                case "pressurized_tank" -> data.pressurizedTankSetup().ifPresent(s -> {
                    configureBtn(editBtn0, leftPos + 18, topPos + 123, Component.translatable("screen.rematter.chemical_tank.mode." + s.transferMode().id()), s.transferMode() != dev.latrox.rematter.content.ChemicalTankBlockEntity.TransferMode.BUFFER);
                    configureBtn(editBtn1, leftPos + 116, topPos + 123, securityLabel(s.securityMode()), s.securityMode() != null && s.securityMode() != SecurityMode.PUBLIC);
                    configureBtn(editBtn3, leftPos + 18, topPos + 143, tr("val.void_excess", onOff(s.voidExcess())), s.voidExcess());
                    editBtn3.setWidth(192);
                });
                case "pipe_valve" -> data.pipeValveSetup().ifPresent(s -> {
                    configureBtn(editBtn0, leftPos + 18, topPos + 84, Component.translatable("screen.rematter.pipe_valve.direction." + s.directionMode().key()), s.directionMode() == dev.latrox.rematter.content.PipeValveBlockEntity.DirectionMode.ONE_WAY);
                    configureBtn(editBtn1, leftPos + 116, topPos + 84, securityLabel(s.securityMode()), s.securityMode() != null && s.securityMode() != SecurityMode.PUBLIC);
                    configureBtn(editBtn2, leftPos + 18, topPos + 104, Component.translatable("screen.rematter.pipe_valve.gate." + s.gateMode().key()), s.gateMode() != dev.latrox.rematter.content.PipeValveBlockEntity.GateMode.ALWAYS_OPEN);
                    configureBtn(editBtn3, leftPos + 116, topPos + 104, tr(s.filterWhitelist() ? "val.whitelist" : "val.blacklist"), s.filterWhitelist());
                    configureBtn(editBtn4, leftPos + 18, topPos + 124, s.rateLimit() <= 0 ? tr("val.rate_unlimited") : tr("val.rate_cap", Quantities.compact(s.rateLimit())), s.rateLimit() > 0);
                    editBtn4.setWidth(192);
                });
                case "pipe_connector" -> data.pipeConnectorSetup().ifPresent(s -> {
                    configureBtn(editBtn0, leftPos + 18, topPos + 84,
                            Component.translatable("port.rematter.pipe_mode." + s.sideOverride().getSerializedName()),
                            s.sideOverride() != PipeSideOverride.AUTO);
                    configureBtn(editBtn1, leftPos + 116, topPos + 84,
                            securityLabel(s.securityMode()), s.securityMode() != null && s.securityMode() != SecurityMode.PUBLIC);
                    configureBtn(editBtn2, leftPos + 18, topPos + 104,
                            Component.translatable("screen.rematter.redstone." + s.redstoneMode().getSerializedName()),
                            s.redstoneMode() != RedstoneMode.IGNORED);
                    configureBtn(editBtn3, leftPos + 116, topPos + 104,
                            tr(s.filterWhitelist() ? "val.whitelist" : "val.blacklist"), s.filterWhitelist());
                    configureBtn(editBtn4, leftPos + 18, topPos + 124,
                            s.distribution().label(), s.distribution() != PipeDistributionMode.ROUND_ROBIN);
                    String prioStr = s.priority() > 0 ? "+" + s.priority() : String.valueOf(s.priority());
                    configureBtn(editBtn5, leftPos + 116, topPos + 124,
                            Component.translatable("screen.rematter.pipe_connector.priority_val", prioStr), s.priority() != 0);
                });
                case "storage_bin" -> data.storageBinSetup().ifPresent(s -> {
                    configureBtn(editBtn0, leftPos + 18, topPos + 123, tr("val.automation", onOff(s.automation())), s.automation());
                    configureBtn(editBtn1, leftPos + 116, topPos + 123, securityLabel(s.securityMode()), s.securityMode() != null && s.securityMode() != SecurityMode.PUBLIC);
                    configureBtn(editBtn2, leftPos + 18, topPos + 143, Component.translatable("screen.rematter.redstone." + s.redstoneMode().getSerializedName()), s.redstoneMode() != RedstoneMode.IGNORED);
                    configureBtn(editBtn3, leftPos + 116, topPos + 143, tr("val.void_overflow", onOff(s.voidOverflow())), s.voidOverflow());
                });
                case "fluid_pump" -> data.fluidPumpSetup().ifPresent(s -> {
                    configureBtn(editBtn0, leftPos + 18, topPos + 123, tr("val.automation", onOff(s.automation())), s.automation());
                    configureBtn(editBtn1, leftPos + 116, topPos + 123, securityLabel(s.securityMode()), s.securityMode() != null && s.securityMode() != SecurityMode.PUBLIC);
                    configureBtn(editBtn2, leftPos + 18, topPos + 143, Component.translatable("screen.rematter.redstone." + s.redstoneMode().getSerializedName()), s.redstoneMode() != RedstoneMode.IGNORED);
                    configureBtn(editBtn3, leftPos + 116, topPos + 143, tr(s.replaceDrainedWithCobble() ? "val.fill_cobble" : "val.fill_air"), s.replaceDrainedWithCobble());
                    configureBtn(editBtn4, leftPos + 18, topPos + 82, tr(s.paused() ? "val.paused" : "val.running_active"), s.paused());
                    editBtn4.setWidth(56);
                    if (s.paused()) editBtn4.setAccent(UiPalette.AMBER);
                });
                case "charging_pad" -> data.chargingPadSetup().ifPresent(s -> {
                    configureBtn(editBtn0, leftPos + 18, topPos + 123, tr("val.automation", onOff(s.automation())), s.automation());
                    configureBtn(editBtn1, leftPos + 116, topPos + 123, securityLabel(s.securityMode()), s.securityMode() != null && s.securityMode() != SecurityMode.PUBLIC);
                    configureBtn(editBtn2, leftPos + 18, topPos + 143, Component.translatable("screen.rematter.redstone." + s.redstoneMode().getSerializedName()), s.redstoneMode() != RedstoneMode.IGNORED);
                    editBtn2.setWidth(192);
                });
                case "matter_void" -> data.matterVoidSetup().ifPresent(s -> {
                    configureBtn(editBtn0, leftPos + 18, topPos + 123, tr("val.automation", onOff(s.automation())), s.automation());
                    configureBtn(editBtn1, leftPos + 116, topPos + 123, securityLabel(s.securityMode()), s.securityMode() != null && s.securityMode() != SecurityMode.PUBLIC);
                    configureBtn(editBtn2, leftPos + 18, topPos + 143, Component.translatable("screen.rematter.redstone." + s.redstoneMode().getSerializedName()), s.redstoneMode() != RedstoneMode.IGNORED);
                    configureBtn(editBtn3, leftPos + 116, topPos + 143, tr(s.filterWhitelist() ? "val.whitelist" : "val.blacklist"), s.filterWhitelist());
                    configureBtn(editBtn4, leftPos + 18, topPos + 82, tr(s.paused() ? "val.paused" : "val.running_active"), s.paused());
                    editBtn4.setWidth(56);
                    if (s.paused()) editBtn4.setAccent(UiPalette.AMBER);
                });
                case "matter_monitor" -> data.matterMonitorSetup().ifPresent(s -> {
                    configureBtn(editBtn0, leftPos + 18, topPos + 84, Component.translatable("screen.rematter.matter_monitor.mode." + s.displayMode().id()), true);
                    configureBtn(editBtn1, leftPos + 116, topPos + 84, securityLabel(s.securityMode()), s.securityMode() != null && s.securityMode() != SecurityMode.PUBLIC);
                    configureBtn(editBtn2, leftPos + 18, topPos + 104, Component.translatable(s.redstoneAlarm() ? "screen.rematter.matter_monitor.redstone_on" : "screen.rematter.matter_monitor.redstone_off"), s.redstoneAlarm());
                    configureBtn(editBtn3, leftPos + 116, topPos + 104, Component.translatable("screen.rematter.matter_monitor.threshold." + s.thresholdMode().id()), s.thresholdMode() != dev.latrox.rematter.content.MatterMonitorBlockEntity.ThresholdMode.OFF);
                    configureBtn(editBtn4, leftPos + 18, topPos + 124, Component.translatable("screen.rematter.matter_monitor.warn_pct", s.warnThreshold()), false);
                    configureBtn(editBtn5, leftPos + 116, topPos + 124, Component.translatable("screen.rematter.matter_monitor.crit_pct", s.critThreshold()), false);
                });
                case "level_emitter" -> data.levelEmitterSetup().ifPresent(s -> {
                    configureBtn(editBtn0, leftPos + 18, topPos + 84, tr(s.emitWhenBelow() ? "val.emit_below" : "val.emit_above"), s.emitWhenBelow());
                    configureBtn(editBtn1, leftPos + 116, topPos + 84, securityLabel(s.securityMode()), s.securityMode() != null && s.securityMode() != SecurityMode.PUBLIC);
                    configureBtn(editBtn2, leftPos + 18, topPos + 104, tr("val.hysteresis", onOff(s.hysteresisEnabled())), s.hysteresisEnabled());
                    editBtn2.setWidth(192);
                });
                default -> {}
            }
        }

        resetMaskBtn.active = data != null && applicable != 0 && (mask & applicable) != applicable;
        clearCardBtn.active = data != null;
    }

    private void configureBtn(DarkButton btn, int x, int y, Component label, boolean selected) {
        btn.setX(x);
        btn.setY(y);
        btn.setWidth(94);
        btn.setAccent(ACCENT);
        btn.setMessage(label);
        btn.setTooltip(Tooltip.create(tr("edit_hint")));
        btn.setSelected(selected);
        btn.visible = btn.active = true;
    }

    private static Component onOff(boolean value) {
        return Component.translatable(value ? "screen.rematter.on" : "screen.rematter.off");
    }

    private static Component securityLabel(@Nullable SecurityMode mode) {
        SecurityMode resolved = mode == null ? SecurityMode.PUBLIC : mode;
        return Component.translatable("screen.rematter.security." + resolved.getSerializedName());
    }

    @Override protected void containerTick() {
        super.containerTick();
        refresh();
    }

    @Override public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float partial) {
        super.extractBackground(g, mx, my, partial);
        ScreenChrome.panel(g, leftPos, topPos, imageWidth, imageHeight);
        g.fill(leftPos + 8, topPos + 17, leftPos + imageWidth - 8, topPos + 18, UiPalette.BORDER);
        g.fill(leftPos + 8, topPos + 17, leftPos + 64, topPos + 18, ACCENT);
        ScreenChrome.inset(g, leftPos + 12, topPos + 62, 204, 108);
    }

    @Override protected void extractLabels(GuiGraphicsExtractor g, int mx, int my) {
        ScreenChrome.text(g, font, title.getString(), 10, 6, 128, UiPalette.TEXT);
        var data = menu.cardData();
        String kindLabel = storedKindLabel(data).getString();
        int kw = Math.min(82, font.width(kindLabel));
        ScreenChrome.text(g, font, kindLabel, imageWidth - 10 - kw, 6, 82, data == null ? UiPalette.MUTED : ACCENT);

        if (data == null) {
            int row = 0;
            for (var part : font.split(tr("empty_body"), 192)) {
                if (row >= 8) break;
                g.text(font, part, 18, 72 + row++ * 11, UiPalette.MUTED, false);
            }
            return;
        }

        if (!hasSideDiagram(data)) {
            String summary = summaryLine(data);
            if (!summary.isEmpty()) {
                ScreenChrome.text(g, font, summary, 18, 69, 192, UiPalette.TEXT);
            }
            String sub = secondarySummary(data);
            if (!sub.isEmpty()) {
                int row = 0;
                for (var part : font.split(Component.literal(sub), 192)) {
                    if (row >= 3) break;
                    g.text(font, part, 18, 145 + row++ * 10, UiPalette.MUTED, false);
                }
            }
        } else if ("matter_void".equals(data.kind())) {
            data.matterVoidSetup().ifPresent(s -> ScreenChrome.text(
                    g, font, tr("summary.filters_short", s.filterIds().size()).getString(), 18, 68, 58, UiPalette.MUTED));
        }
    }

    private static Component storedKindLabel(@Nullable ConfigurationCardData data) {
        if (data == null) return tr("kind.empty");
        return switch (data.kind()) {
            case "machine" -> data.machineSetup().map(s -> (Component) Component.translatable("block.rematter." + s.sourceKind().id())).orElse(tr("kind.invalid"));
            case "pressurized_tank" -> data.pressurizedTankSetup().map(s -> (Component) Component.translatable("block.rematter." + s.sourceTier().id())).orElse(tr("kind.invalid"));
            case "energy_cube" -> data.energyCubeSetup().map(s -> (Component) Component.translatable("block.rematter." + s.sourceTier().id())).orElse(tr("kind.invalid"));
            case "pipe_valve" -> Component.translatable("block.rematter.pipe_valve");
            case "pipe_connector" -> tr("kind.pipe_connector");
            case "storage_bin" -> data.storageBinSetup().map(s -> (Component) Component.translatable("block.rematter." + s.sourceTier().id())).orElse(tr("kind.invalid"));
            case "fluid_pump" -> Component.translatable("block.rematter.fluid_pump");
            case "charging_pad" -> Component.translatable("block.rematter.charging_pad");
            case "matter_void" -> Component.translatable("block.rematter.matter_void");
            case "matter_monitor" -> Component.translatable("block.rematter.matter_monitor");
            case "monitor_target" -> tr("kind.monitor_target");
            case "level_emitter" -> Component.translatable("block.rematter.matter_level_emitter");
            case "cell_filter" -> tr("kind.cell_filter");
            case "link" -> tr("kind.link");
            default -> tr("kind.invalid");
        };
    }

    private static String summaryLine(ConfigurationCardData data) {
        return switch (data.kind()) {
            case "pipe_valve" -> data.pipeValveSetup().map(s -> tr("summary.valve_filters", s.filterIds().size()).getString()).orElse("");
            case "pipe_connector" -> data.pipeConnectorSetup().map(s -> tr("summary.pipe_connector",
                    Component.translatable("screen.rematter.pipe_connector.medium." + s.medium().id()),
                    s.filterIds().size()).getString()).orElse("");
            case "matter_void" -> data.matterVoidSetup().map(s -> tr("summary.valve_filters", s.filterIds().size()).getString()).orElse("");
            case "matter_monitor" -> data.matterMonitorSetup().map(s -> {
                String base = s.target() == null || s.displayMode() != DisplayMode.SUBSTANCE
                        ? Component.translatable("screen.rematter.matter_monitor.mode." + s.displayMode().id()).getString()
                        : SubstanceNames.labelled(s.target()).getString();
                String wallTag = !s.wallLinked() ? "Solo"
                        : (s.options().hasExplicitGrid() ? s.options().gridWidth() + "x" + s.options().gridHeight() : "Auto");
                String visTag = (s.showBar() ? "Bar" : "Text") + (s.options().showGraph() ? "+Graph" : "");
                return base + " · " + wallTag + " · " + visTag;
            }).orElse("");
            case "monitor_target" -> data.monitorTarget().map(t -> Component.translatable(
                    "tooltip.rematter.config_card.monitor_target",
                    t.pos().getX(), t.pos().getY(), t.pos().getZ()).getString()).orElse("");
            case "level_emitter" -> data.levelEmitterSetup().map(s -> {
                String base = Component.translatable("screen.rematter.level_emitter.sensor." + s.sensorMode().id()).getString()
                        + " · " + Quantities.compact(s.threshold());
                return s.resourceFilter() != null ? base + " · " + s.resourceFilter().getPath() : base;
            }).orElse("");
            case "cell_filter" -> data.cellFilterSetup().map(s -> s.spec().restricted()
                    ? Component.translatable("tooltip.rematter.config_card.cell_filter", s.spec().allowed().size()).getString()
                    : Component.translatable("tooltip.rematter.config_card.cell_filter_any").getString()).orElse("");
            case "link" -> data.linkOrigin().map(l -> l.dimensional()
                    ? Component.translatable("tooltip.rematter.config_card.dimensional_link",
                            l.dimension().identifier().toString(), l.pos().getX(), l.pos().getY(), l.pos().getZ()).getString()
                    : Component.translatable("tooltip.rematter.config_card.link",
                            l.pos().getX(), l.pos().getY(), l.pos().getZ()).getString()).orElse("");
            default -> "";
        };
    }

    private static String secondarySummary(ConfigurationCardData data) {
        return switch (data.kind()) {
            case "cell_filter", "link", "monitor_target" -> tr("paste_hint").getString();
            default -> "";
        };
    }

    private final class CardSideHost implements SideDiagram.Host {
        @Override public SideDiagram.Look look(Side side) {
            var data = menu.cardData();
            if (data == null) {
                return new SideDiagram.Look(SideDiagram.Face.PLAIN, UiPalette.BORDER, null, true, side.label());
            }
            if ("machine".equals(data.kind())) {
                var setup = data.machineSetup().orElse(null);
                if (setup == null || !MachinePortMode.configurable(setup.sourceKind(), side)) {
                    return new SideDiagram.Look(SideDiagram.Face.PLAIN, UiPalette.BORDER, null, true, side.label());
                }
                MachinePortMode mode = PortSides.unpack(setup.packedPorts(), side);
                return new SideDiagram.Look(
                        mode == MachinePortMode.DISABLED ? SideDiagram.Face.PLAIN : SideDiagram.Face.PLATE,
                        mode.ring(), null, false,
                        side.label().copy().append(": ").append(mode.label()));
            }
            if ("pressurized_tank".equals(data.kind())) {
                var setup = data.pressurizedTankSetup().orElse(null);
                if (setup == null || side == Side.FRONT) {
                    return new SideDiagram.Look(SideDiagram.Face.PLAIN, UiPalette.BORDER, null, true, side.label());
                }
                MachinePortMode mode = PortSides.unpack(setup.packedPortModes(), side);
                return new SideDiagram.Look(
                        mode == MachinePortMode.DISABLED ? SideDiagram.Face.PLAIN : SideDiagram.Face.PLATE,
                        mode.ring(), null, false,
                        side.label().copy().append(": ").append(mode.label()));
            }
            if ("energy_cube".equals(data.kind())) {
                var setup = data.energyCubeSetup().orElse(null);
                if (setup == null) return new SideDiagram.Look(SideDiagram.Face.PLAIN, UiPalette.BORDER, null, true, side.label());
                int ord = (setup.packedSideModes() >>> (side.ordinal() * 2)) & 3;
                var vals = EnergyCubeSideMode.values();
                var mode = ord < vals.length ? vals[ord] : EnergyCubeSideMode.INPUT;
                int ring = switch (mode) {
                    case INPUT -> UiPalette.PORT_ENERGY_INPUT;
                    case OUTPUT -> UiPalette.PORT_ENERGY_OUTPUT;
                    case INPUT_OUTPUT -> UiPalette.AMBER;
                    case DISABLED -> UiPalette.BORDER;
                };
                return new SideDiagram.Look(
                        mode == EnergyCubeSideMode.DISABLED ? SideDiagram.Face.PLAIN : SideDiagram.Face.PLATE,
                        ring, null, false,
                        side.label().copy().append(": ").append(mode.label()));
            }
            if ("storage_bin".equals(data.kind())) {
                var setup = data.storageBinSetup().orElse(null);
                if (setup == null || side == Side.FRONT) {
                    return new SideDiagram.Look(SideDiagram.Face.PLAIN, UiPalette.BORDER, null, true, side.label());
                }
                StorageBinSideMode mode = StorageBinSideMode.unpack(setup.packedSideModes(), side);
                return new SideDiagram.Look(
                        mode == StorageBinSideMode.DISABLED ? SideDiagram.Face.PLAIN : SideDiagram.Face.PLATE,
                        mode.color(), null, false,
                        side.label().copy().append(": ").append(mode.label()));
            }
            if ("fluid_pump".equals(data.kind())) {
                var setup = data.fluidPumpSetup().orElse(null);
                if (setup == null || side == Side.FRONT || side == Side.TOP || side == Side.BOTTOM) {
                    return new SideDiagram.Look(SideDiagram.Face.PLAIN, UiPalette.BORDER, null, true, side.label());
                }
                MachinePortMode mode = PortSides.unpack(setup.packedPortModes(), side);
                return new SideDiagram.Look(
                        mode == MachinePortMode.DISABLED ? SideDiagram.Face.PLAIN : SideDiagram.Face.PLATE,
                        mode.ring(), null, false,
                        side.label().copy().append(": ").append(mode.label()));
            }
            if ("charging_pad".equals(data.kind())) {
                var setup = data.chargingPadSetup().orElse(null);
                if (setup == null || side != Side.BOTTOM) {
                    return new SideDiagram.Look(SideDiagram.Face.PLAIN, UiPalette.BORDER, null, true, side.label());
                }
                MachinePortMode mode = PortSides.unpack(setup.packedPortModes(), side);
                return new SideDiagram.Look(
                        mode == MachinePortMode.DISABLED ? SideDiagram.Face.PLAIN : SideDiagram.Face.PLATE,
                        mode.ring(), null, false,
                        side.label().copy().append(": ").append(mode.label()));
            }
            if ("matter_void".equals(data.kind())) {
                var setup = data.matterVoidSetup().orElse(null);
                if (setup == null || side == Side.FRONT) {
                    return new SideDiagram.Look(SideDiagram.Face.PLAIN, UiPalette.BORDER, null, true, side.label());
                }
                MachinePortMode mode = PortSides.unpack(setup.packedPortModes(), side);
                return new SideDiagram.Look(
                        mode == MachinePortMode.DISABLED ? SideDiagram.Face.PLAIN : SideDiagram.Face.PLATE,
                        mode.ring(), null, false,
                        side.label().copy().append(": ").append(mode.label()));
            }
            return new SideDiagram.Look(SideDiagram.Face.PLAIN, UiPalette.BORDER, null, true, side.label());
        }

        @Override public void step(Side side, boolean forward) {
            send(Action.STEP_SIDE, side.ordinal() | (forward ? 0 : 16));
        }

        @Override public boolean editable() {
            return menu.cardData() != null;
        }

        @Override public boolean supportsNeighbors() {
            return false;
        }
    }
}
