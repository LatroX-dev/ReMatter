package dev.latrox.rematter.client;

import static dev.latrox.rematter.client.UiPalette.*;

import dev.latrox.rematter.client.ui.DarkButton;
import dev.latrox.rematter.content.FluidPumpBlock;
import dev.latrox.rematter.content.FluidPumpBlockEntity;
import dev.latrox.rematter.content.FluidPumpMenu;
import dev.latrox.rematter.content.LoadedChunks;
import dev.latrox.rematter.content.MachineEnergyPolicy;
import dev.latrox.rematter.content.MachinePortMode;
import dev.latrox.rematter.network.FluidPumpPayload;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import org.anti_ad.mc.ipn.api.IPNIgnore;
import org.anti_ad.mc.ipn.api.IPNPlayerSideOnly;
import org.jspecify.annotations.Nullable;

/**
 * Classic ReMatter 3-tab Fluid Pump GUI:
 * Main Pump tab (left vertical FE meter, live fluid header & gauge, intake depth, cycle telemetry, Drain Fill & Dump),
 * dedicated Upgrades tab (classic Speed & Efficiency rows), and Settings tab (General / Sides / Access).
 */
@IPNIgnore
@IPNPlayerSideOnly
public final class FluidPumpScreen extends AbstractContainerScreen<FluidPumpMenu> {
    private enum Tab { STATUS, UPGRADES, SETTINGS }
    private enum SettingsSection { GENERAL, SIDES, ACCESS }

    private static final int ACCENT_COLOR = UiPalette.MINT;

    private SideDiagram diagram;
    private DarkButton statusTab, upgradesTab, settingsTab, generalSubTab, sidesSubTab, accessSubTab;
    private DarkButton pauseBtn, drainFillBtn, dumpBtn;
    private DeviceGeneralPanel generalPanel;
    private DeviceAccessPanel accessPanel;
    private Tab tab = Tab.STATUS;
    private SettingsSection settingsSection = SettingsSection.GENERAL;

    public FluidPumpScreen(FluidPumpMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, 216, 216);
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("screen.rematter.fluid_pump." + key, args);
    }

    private static Component ui(String key, Object... args) {
        return Component.translatable("screen.rematter.ui." + key, args);
    }

    @Override protected void init() {
        super.init();
        leftPos = Math.max(23, leftPos);

        statusTab = addRenderableWidget(DarkButton.icon(UiIcon.LIQUID, tr("status"), tr("status_hint"),
                leftPos - 22, topPos + 18, 24, 22, b -> switchTab(Tab.STATUS)));
        upgradesTab = addRenderableWidget(DarkButton.icon(UiIcon.SLOT_UPGRADE, ui("tab_upgrades"), ui("tab_upgrades_hint"),
                leftPos - 22, topPos + 42, 24, 22, b -> switchTab(Tab.UPGRADES)));
        settingsTab = DeviceGeneralPanel.createSettingsTab(this::addRenderableWidget, leftPos, topPos, 2, ACCENT_COLOR,
                () -> switchTab(Tab.SETTINGS));

        boolean initPaused = menu.paused();
        pauseBtn = addRenderableWidget(DarkButton.labelIcon(initPaused ? UiIcon.START : UiIcon.PAUSE,
                tr(initPaused ? "start" : "pause"), tr(initPaused ? "start_hint" : "pause_hint"),
                leftPos + 24, topPos + 101, 60, 18, b -> clickBtn(FluidPumpMenu.TOGGLE_PAUSED)));
        boolean initCobble = menu.replaceDrainedWithCobble();
        drainFillBtn = addRenderableWidget(DarkButton.labelIcon(initCobble ? UiIcon.SOLID : UiIcon.VENT,
                tr(initCobble ? "fill_cobble_short" : "fill_air_short"), tr("fill_hint"),
                leftPos + 88, topPos + 101, 92, 18, b -> clickBtn(FluidPumpMenu.TOGGLE_REPLACE_DRAINED)));
        dumpBtn = addRenderableWidget(DarkButton.icon(UiIcon.VOID, tr("dump"), tr("dump_hint"),
                leftPos + 184, topPos + 101, 24, 18, b -> clickBtn(FluidPumpMenu.CLEAR_TANK)));

        generalSubTab = DeviceGeneralPanel.createSubTab(this::addRenderableWidget, UiIcon.GENERAL,
                Component.translatable("screen.rematter.settings.section.general"),
                Component.translatable("screen.rematter.settings.section_hint.general"),
                leftPos + 8, topPos + 20, ACCENT_COLOR, () -> { settingsSection = SettingsSection.GENERAL; refresh(); });
        sidesSubTab = DeviceGeneralPanel.createSubTab(this::addRenderableWidget, UiIcon.SIDES,
                Component.translatable("screen.rematter.settings.section.sides"),
                tr("sides_hint"), leftPos + 32, topPos + 20, ACCENT_COLOR, () -> { settingsSection = SettingsSection.SIDES; refresh(); });
        accessSubTab = DeviceGeneralPanel.createSubTab(this::addRenderableWidget, UiIcon.ACCESS,
                Component.translatable("screen.rematter.settings.section.access"),
                Component.translatable("screen.rematter.settings.section_hint.access"),
                leftPos + 56, topPos + 20, ACCENT_COLOR, () -> { settingsSection = SettingsSection.ACCESS; refresh(); });

        generalPanel = new DeviceGeneralPanel(font, this::addRenderableWidget, leftPos + 8, topPos + 38, imageWidth - 16, ACCENT_COLOR, title,
                menu::securityMode, menu::canManageSecurity, () -> true,
                forward -> clickBtn(forward ? FluidPumpMenu.CYCLE_SECURITY : FluidPumpMenu.CYCLE_SECURITY_BACK),
                menu::customName,
                clean -> ClientPacketDistributor.sendToServer(new FluidPumpPayload.Rename(menu.containerId, clean)),
                null, null)
                .restrictRenameToManager()
                .withServerSyncVersion(menu::clientSyncVersion);

        accessPanel = new DeviceAccessPanel(font, this::addRenderableWidget, leftPos + 8, topPos + 40, imageWidth - 16, ACCENT_COLOR,
                () -> true, menu::redstoneMode,
                forward -> clickBtn(forward ? FluidPumpMenu.CYCLE_REDSTONE : FluidPumpMenu.CYCLE_REDSTONE_BACK),
                null, menu::automationAllowed, () -> clickBtn(FluidPumpMenu.TOGGLE_AUTOMATION));

        diagram = new SideDiagram(new SideDiagram.Host() {
            @Override public SideDiagram.Look look(MachinePortMode.Side side) {
                if (side == MachinePortMode.Side.FRONT) {
                    return new SideDiagram.Look(SideDiagram.Face.PLAIN, 0, null, true,
                            side.label().copy().append("\n")
                                    .append(Component.translatable("port.rematter.closed.front")).append("\n")
                                    .append(Component.translatable("port.rematter.closed_hint.front")), inspectNeighbor(side));
                }
                if (side == MachinePortMode.Side.TOP) {
                    return new SideDiagram.Look(SideDiagram.Face.OPEN, 0, null, true,
                            side.label().copy().append("\n")
                                    .append(Component.translatable("port.rematter.closed.open_top")).append("\n")
                                    .append(Component.translatable("port.rematter.closed_hint.open_top")), inspectNeighbor(side));
                }
                if (side == MachinePortMode.Side.BOTTOM) {
                    return new SideDiagram.Look(SideDiagram.Face.PLAIN, ACCENT_COLOR, UiIcon.LIQUID, true,
                            tr("intake_side"), inspectNeighbor(side));
                }
                var mode = menu.portMode(side);
                return new SideDiagram.Look(mode == MachinePortMode.DISABLED ? SideDiagram.Face.PLAIN : SideDiagram.Face.PLATE,
                        mode.color(), UiIcon.port(mode), false,
                        Component.translatable("screen.rematter.settings.side_hint", side.label(), mode.label(), mode.meaning()), inspectNeighbor(side));
            }
            @Override public void step(MachinePortMode.Side side, boolean forward) {
                if (side != MachinePortMode.Side.BOTTOM && side != MachinePortMode.Side.FRONT && side != MachinePortMode.Side.TOP) {
                    clickBtn(side.ordinal() + (forward ? 0 : 6));
                }
            }
            @Override public boolean editable() { return true; }
        }, font, leftPos + 18, topPos + 38, this::addRenderableWidget);
        diagram.show(MachinePortMode.Side.BACK);
        refresh();
    }

    @Override protected void setInitialFocus() {}

    private void switchTab(Tab next) {
        tab = next;
        TextInputFocus.blurAny(this);
        refresh();
    }

    private void clickBtn(int id) {
        if (minecraft != null && minecraft.gameMode != null) {
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, id);
        }
    }

    private SideDiagram.@Nullable Neighbor inspectNeighbor(MachinePortMode.Side side) {
        if (minecraft == null || minecraft.level == null || !LoadedChunks.contains(minecraft.level, menu.position())) return null;
        var state = minecraft.level.getBlockState(menu.position());
        if (!state.hasProperty(FluidPumpBlock.FACING)) return null;
        return SideDiagram.inspectNeighbor(minecraft.level, menu.position(), state.getValue(FluidPumpBlock.FACING), side);
    }

    public List<Rect2i> viewerExclusionAreas() {
        var areas = new ArrayList<Rect2i>(3);
        for (var button : new DarkButton[]{statusTab, upgradesTab, settingsTab}) {
            if (button != null && button.visible) {
                areas.add(new Rect2i(button.getX(), button.getY(), button.getWidth(), button.getHeight()));
            }
        }
        return areas;
    }

    @Override protected boolean hasClickedOutside(double mx, double my, int x, int y) {
        for (var r : viewerExclusionAreas()) {
            if (mx >= r.getX() && mx < r.getX() + r.getWidth() && my >= r.getY() && my < r.getY() + r.getHeight()) return false;
        }
        return super.hasClickedOutside(mx, my, x, y);
    }

    private boolean showingStatus() { return tab == Tab.STATUS; }
    private boolean showingUpgrades() { return tab == Tab.UPGRADES; }
    private boolean showingGeneral() { return tab == Tab.SETTINGS && settingsSection == SettingsSection.GENERAL; }
    private boolean showingSides() { return tab == Tab.SETTINGS && settingsSection == SettingsSection.SIDES; }
    private boolean showingAccess() { return tab == Tab.SETTINGS && settingsSection == SettingsSection.ACCESS; }

    private FluidResource currentFluidResource() {
        Identifier fid = Identifier.tryParse(menu.fluidId());
        if (fid != null && BuiltInRegistries.FLUID.containsKey(fid)) {
            Fluid fl = BuiltInRegistries.FLUID.getValue(fid);
            if (fl != Fluids.EMPTY) return FluidResource.of(fl);
        }
        return FluidResource.EMPTY;
    }

    private void refresh() {
        menu.setActiveTab(switch (tab) {
            case STATUS -> FluidPumpMenu.TAB_MAIN;
            case UPGRADES -> FluidPumpMenu.TAB_UPGRADES;
            case SETTINGS -> FluidPumpMenu.TAB_SETTINGS;
        });
        boolean main = showingStatus();
        boolean upg = showingUpgrades();
        boolean inSettings = tab == Tab.SETTINGS;

        statusTab.setAccent(ACCENT_COLOR);
        statusTab.setSelected(main);
        upgradesTab.setAccent(ACCENT_COLOR);
        upgradesTab.setSelected(upg);
        upgradesTab.setTooltip(Tooltip.create(ui("tab_upgrades").copy().append("\n")
                .append(tr("upgrades_summary", menu.installedSpeedUpgrades(), menu.installedEfficiencyUpgrades()))));
        settingsTab.setAccent(ACCENT_COLOR);
        settingsTab.setSelected(inSettings);

        boolean paused = menu.paused();
        pauseBtn.visible = pauseBtn.active = main;
        pauseBtn.setAccent(paused ? WARNING : ACCENT_COLOR);
        pauseBtn.setSelected(paused);
        pauseBtn.setIcon(paused ? UiIcon.START : UiIcon.PAUSE);
        pauseBtn.setMessage(tr(paused ? "start" : "pause"));
        pauseBtn.setTooltip(Tooltip.create(tr(paused ? "start" : "pause").copy().append("\n")
                .append(tr(paused ? "start_hint" : "pause_hint"))));

        boolean cobble = menu.replaceDrainedWithCobble();
        drainFillBtn.visible = drainFillBtn.active = main;
        drainFillBtn.setAccent(ACCENT_COLOR);
        drainFillBtn.setSelected(cobble);
        drainFillBtn.setIcon(cobble ? UiIcon.SOLID : UiIcon.VENT);
        drainFillBtn.setMessage(tr(cobble ? "fill_cobble_short" : "fill_air_short"));
        drainFillBtn.setTooltip(Tooltip.create(tr(cobble ? "fill_cobble" : "fill_air").copy().append("\n").append(tr("fill_hint"))));

        dumpBtn.visible = main;
        dumpBtn.active = main && menu.fluidAmount() > 0;
        dumpBtn.setAccent(UiPalette.EMBER);

        generalSubTab.visible = generalSubTab.active = inSettings;
        generalSubTab.setAccent(ACCENT_COLOR);
        generalSubTab.setSelected(showingGeneral());
        sidesSubTab.visible = sidesSubTab.active = inSettings;
        sidesSubTab.setAccent(ACCENT_COLOR);
        sidesSubTab.setSelected(showingSides());
        accessSubTab.visible = accessSubTab.active = inSettings;
        accessSubTab.setAccent(ACCENT_COLOR);
        accessSubTab.setSelected(showingAccess());

        if (generalPanel != null) generalPanel.refresh(showingGeneral(), ACCENT_COLOR);
        if (accessPanel != null) accessPanel.refresh(showingAccess(), ACCENT_COLOR);
        diagram.update(showingSides());
    }

    @Override protected void containerTick() { super.containerTick(); refresh(); }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (generalPanel != null && generalPanel.handlesClick(this, event)) return true;
        TextInputFocus.beforeMouseClick(this, event);
        return super.mouseClicked(event, doubleClick);
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if (generalPanel != null && generalPanel.handlesKey(event)) return true;
        return super.keyPressed(event);
    }

    @Override public boolean charTyped(CharacterEvent event) {
        if (generalPanel != null && generalPanel.handlesChar(event)) return true;
        return super.charTyped(event);
    }

    @Override public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float partial) {
        super.extractBackground(g, mx, my, partial);
        ScreenChrome.panel(g, leftPos, topPos, imageWidth, imageHeight);
        g.fill(leftPos + 8, topPos + 17, leftPos + imageWidth - 8, topPos + 18, BORDER);
        g.fill(leftPos + 8, topPos + 17, leftPos + 56, topPos + 18, ACCENT_COLOR);

        if (tab == Tab.SETTINGS) {
            if (showingGeneral() && generalPanel != null) generalPanel.extractBackground(g);
            return;
        }

        if (showingStatus()) {
            // Classic ReMatter left vertical FE energy bar (matching MachineScreen pixel-for-pixel)
            ScreenChrome.inset(g, leftPos + 8, topPos + 19, 12, 56);
            int fill = (int) Math.clamp(52L * menu.energy() / FluidPumpBlockEntity.ENERGY_CAPACITY, 0L, 52L);
            if (fill > 0) {
                g.fill(leftPos + 10, topPos + 73 - fill, leftPos + 18, topPos + 73,
                        menu.energy() < menu.energyPerBucket() ? WARNING : ACCENT_COLOR);
            }

            // Classic top telemetry header card + live fluid gauge strip
            ScreenChrome.inset(g, leftPos + 24, topPos + 19, 184, 22);
            g.fill(leftPos + 28, topPos + 36, leftPos + 204, topPos + 39, HIGHLIGHT);
            int fw = (int) Math.clamp(176L * menu.fluidAmount() / FluidPumpBlockEntity.TANK_CAPACITY, 0L, 176L);
            FluidResource fluidRes = currentFluidResource();
            int fColor = fluidRes.isEmpty() ? ACCENT_COLOR : ChemicalTankRenderer.fluidTint(fluidRes);
            if (fw > 0) {
                g.fill(leftPos + 28, topPos + 36, leftPos + 28 + fw, topPos + 39, fColor);
                g.fill(leftPos + 28, topPos + 36, leftPos + 28 + fw, topPos + 37, tint(fColor, 0.25F));
            }
            if (!fluidRes.isEmpty()) {
                ChemicalTankRenderer.drawFluidSprite(g, leftPos + 27, topPos + 21, 13, fluidRes);
            } else {
                ScreenChrome.icon(g, UiIcon.LIQUID, leftPos + 26, topPos + 20, MUTED);
            }

            // Middle telemetry pills: Intake Depth & Cycle Rate
            ScreenChrome.inset(g, leftPos + 24, topPos + 44, 92, 18);
            ScreenChrome.icon(g, UiIcon.LOCATE, leftPos + 26, topPos + 45, menu.intakeDepth() > 0 ? ACCENT_COLOR : MUTED);
            ScreenChrome.inset(g, leftPos + 120, topPos + 44, 88, 18);
            ScreenChrome.icon(g, UiIcon.TIME, leftPos + 122, topPos + 45, ACCENT_COLOR);
        } else if (showingUpgrades()) {
            // Classic ReMatter Upgrades rows (matching MachineScreen.drawUpgrades)
            ScreenChrome.inset(g, leftPos + 8, topPos + 20, 200, 20);
            ScreenChrome.inset(g, leftPos + 8, topPos + 41, 200, 20);
            ScreenChrome.inset(g, leftPos + 8, topPos + 62, 200, 50);
        }

        // Render active slots with classic edge highlights and ghost icons
        for (int i = 0; i < menu.slots.size(); i++) {
            var slot = menu.slots.get(i);
            if (!slot.isActive()) continue;
            int edge = i < FluidPumpBlockEntity.SLOT_COUNT ? UPGRADE : SLOT_EDGE;
            ScreenChrome.slot(g, leftPos + slot.x - 1, topPos + slot.y - 1);
            g.fill(leftPos + slot.x - 1, topPos + slot.y - 1, leftPos + slot.x + 17, topPos + slot.y, edge);
            if (i == FluidPumpBlockEntity.SLOT_SPEED && !slot.hasItem()) {
                ScreenChrome.icon(g, UiIcon.SLOT_SPEED, leftPos + slot.x, topPos + slot.y, GHOST);
            } else if (i == FluidPumpBlockEntity.SLOT_EFFICIENCY && !slot.hasItem()) {
                ScreenChrome.icon(g, UiIcon.SLOT_EFFICIENCY, leftPos + slot.x, topPos + slot.y, GHOST);
            }
        }
    }

    @Override protected void extractLabels(GuiGraphicsExtractor g, int mx, int my) {
        DeviceGeneralPanel.drawTitle(g, font, menu.customName(), title, imageWidth - 16);
        if (tab == Tab.SETTINGS) {
            String sectionTitle = Component.translatable(switch (settingsSection) {
                case GENERAL -> "screen.rematter.settings.section.general";
                case SIDES -> "screen.rematter.settings.section.sides";
                case ACCESS -> "screen.rematter.settings.section.access";
            }).getString();
            ScreenChrome.text(g, font, sectionTitle, 82, 25, 126, TEXT);
            if (showingGeneral() && generalPanel != null) {
                generalPanel.extractLabels(g, leftPos, topPos);
            } else if (showingAccess() && accessPanel != null) {
                accessPanel.extractLabels(g, leftPos, topPos);
            } else if (showingSides()) {
                var side = diagram.shown();
                int y = 94;
                if (side == MachinePortMode.Side.FRONT) {
                    ScreenChrome.text(g, font, side.label().getString() + " · "
                            + Component.translatable("port.rematter.closed.front").getString(), 18, y, 180, MUTED);
                    ScreenChrome.twoLines(g, font, Component.translatable("port.rematter.closed_hint.front").getString(),
                            18, y + 11, 180, MUTED);
                } else if (side == MachinePortMode.Side.TOP) {
                    ScreenChrome.text(g, font, side.label().getString() + " · "
                            + Component.translatable("port.rematter.closed.open_top").getString(), 18, y, 180, MUTED);
                    ScreenChrome.twoLines(g, font, Component.translatable("port.rematter.closed_hint.open_top").getString(),
                            18, y + 11, 180, MUTED);
                } else if (side == MachinePortMode.Side.BOTTOM) {
                    ScreenChrome.icon(g, UiIcon.LIQUID, 18, y - 3, ACCENT_COLOR);
                    ScreenChrome.text(g, font, side.label().getString(), 36, y + 1, 162, TEXT);
                    ScreenChrome.twoLines(g, font, tr("intake_side").getString(), 18, y + 12, 180, MUTED);
                } else {
                    var mode = menu.portMode(side);
                    ScreenChrome.icon(g, UiIcon.port(mode), 18, y - 3, mode.color());
                    ScreenChrome.text(g, font, side.label().getString() + " · " + mode.label().getString(), 36, y + 1, 162,
                            mode == MachinePortMode.DISABLED ? MUTED : TEXT);
                    ScreenChrome.twoLines(g, font, mode.meaning().getString(), 18, y + 12, 180, MUTED);
                }
            }
            return;
        }

        ScreenChrome.text(g, font, Component.translatable("screen.rematter.inventory").getString(), 27, 123, 180, MUTED);

        if (showingUpgrades()) {
            int spd = menu.installedSpeedUpgrades();
            int eff = menu.installedEfficiencyUpgrades();
            int ratePerSec = Math.round(FluidPumpBlockEntity.BUCKET_AMOUNT * 20.0F / Math.max(1, menu.cycleTicks()));
            ScreenChrome.text(g, font, ui("speed").getString() + " (" + spd + "/" + MachineEnergyPolicy.MAX_UPGRADES + ")",
                    35, 21, 168, TEXT);
            ScreenChrome.text(g, font, tr("upgrade_speed_row", Quantities.seconds(menu.cycleTicks()), Quantities.number(ratePerSec)).getString(),
                    35, 31, 168, spd > 0 ? ACCENT_COLOR : MUTED);

            ScreenChrome.text(g, font, ui("efficiency").getString() + " (" + eff + "/" + MachineEnergyPolicy.MAX_UPGRADES + ")",
                    35, 42, 168, TEXT);
            ScreenChrome.text(g, font, tr("upgrade_efficiency_row", Quantities.number(menu.energyPerBucket())).getString(),
                    35, 52, 168, eff > 0 ? ACCENT_COLOR : MUTED);

            ScreenChrome.icon(g, UiIcon.ENERGY, 10, 66, ACCENT_COLOR);
            ScreenChrome.text(g, font, tr("upgrade_totals_line", Quantities.number(ratePerSec), Quantities.number(menu.energyPerBucket())).getString(),
                    28, 70, 176, TEXT);
            g.fill(12, 84, 204, 85, BORDER);
            ScreenChrome.twoLines(g, font, tr("upgrade_note").getString(), 12, 88, 190, MUTED);
            return;
        }

        // Main status tab labels
        FluidResource fluidRes = currentFluidResource();
        String fluidName = fluidRes.isEmpty() ? tr("empty").getString() : fluidRes.getHoverName().getString();
        String headerLine = fluidName + " · " + Quantities.compact(menu.fluidAmount()) + " / "
                + Quantities.compact(FluidPumpBlockEntity.TANK_CAPACITY) + " mB";
        ScreenChrome.text(g, font, headerLine, 44, 23, 160, fluidRes.isEmpty() ? MUTED : TEXT);

        String depthStr = menu.intakeDepth() > 0
                ? tr("depth_blocks", menu.intakeDepth()).getString()
                : tr("depth_direct").getString();
        ScreenChrome.text(g, font, depthStr, 43, 49, 70, menu.intakeDepth() > 0 ? TEXT : MUTED);

        int ratePerSec = Math.round(FluidPumpBlockEntity.BUCKET_AMOUNT * 20.0F / Math.max(1, menu.cycleTicks()));
        ScreenChrome.text(g, font, Quantities.number(ratePerSec) + " mB/s", 139, 49, 66, TEXT);

        // Classic info row (energy cost + cycle time)
        ScreenChrome.icon(g, UiIcon.ENERGY, 22, 67, MUTED);
        String costStr = Quantities.number(menu.energyPerBucket()) + " FE / B";
        ScreenChrome.text(g, font, costStr, 38, 71, 90, MUTED);
        ScreenChrome.icon(g, UiIcon.TIME, 130, 67, MUTED);
        ScreenChrome.text(g, font, Quantities.seconds(menu.cycleTicks()), 146, 71, 60, MUTED);

        // Classic status icon + text
        String stKey = menu.statusKey();
        boolean pumping = "pumping".equals(stKey);
        boolean pausedSt = "paused".equals(stKey);
        boolean quiet = "idle".equals(stKey) || "redstone_off".equals(stKey);
        UiIcon stIcon = pumping ? UiIcon.STATUS_WORKING : pausedSt ? UiIcon.STATUS_WAITING
                : quiet ? UiIcon.STATUS_IDLE : UiIcon.STATUS_BLOCKED;
        int stCol = pumping ? ACCENT_COLOR : pausedSt ? WARNING : quiet ? MUTED : WARNING;
        ScreenChrome.icon(g, stIcon, 22, 83, UiPalette.WHITE);
        ScreenChrome.text(g, font, tr("status." + stKey).getString(), 38, 87, 168, stCol);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
        super.extractRenderState(g, mx, my, partial);
        int x = mx - leftPos, y = my - topPos;
        if (showingStatus()) {
            if (x >= 8 && x < 20 && y >= 19 && y < 75) {
                g.setComponentTooltipForNextFrame(font, List.of(
                        Component.literal(Quantities.number(menu.energy()) + " / "
                                + Quantities.number(FluidPumpBlockEntity.ENERGY_CAPACITY) + " FE"),
                        tr("energy_cost_tip", Quantities.number(menu.energyPerBucket()))), mx, my);
            } else if (x >= 24 && x < 208 && y >= 19 && y < 41) {
                FluidResource fluidRes = currentFluidResource();
                Component name = fluidRes.isEmpty() ? tr("empty") : fluidRes.getHoverName();
                g.setComponentTooltipForNextFrame(font, List.of(
                        name,
                        Component.literal(Quantities.number(menu.fluidAmount()) + " / "
                                + Quantities.number(FluidPumpBlockEntity.TANK_CAPACITY) + " mB")), mx, my);
            } else if (x >= 24 && x < 116 && y >= 44 && y < 62) {
                g.setComponentTooltipForNextFrame(font, List.of(tr("intake_tip")), mx, my);
            }
        } else if (showingUpgrades()) {
            var s0 = menu.getSlot(FluidPumpBlockEntity.SLOT_SPEED);
            if (!s0.hasItem() && x >= s0.x && x < s0.x + 16 && y >= s0.y && y < s0.y + 16) {
                g.setComponentTooltipForNextFrame(font, List.of(Component.translatable("item.rematter.speed_upgrade")), mx, my);
            }
            var s1 = menu.getSlot(FluidPumpBlockEntity.SLOT_EFFICIENCY);
            if (!s1.hasItem() && x >= s1.x && x < s1.x + 16 && y >= s1.y && y < s1.y + 16) {
                g.setComponentTooltipForNextFrame(font, List.of(Component.translatable("item.rematter.efficiency_upgrade")), mx, my);
            }
        }
    }
}
