package dev.latrox.rematter.client;

import static dev.latrox.rematter.client.UiPalette.*;

import dev.latrox.rematter.client.ui.DarkButton;
import dev.latrox.rematter.content.ChargingPadBlock;
import dev.latrox.rematter.content.ChargingPadBlockEntity;
import dev.latrox.rematter.content.ChargingPadMenu;
import dev.latrox.rematter.content.LoadedChunks;
import dev.latrox.rematter.content.MachinePortMode;
import dev.latrox.rematter.network.ChargingPadPayload;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import org.anti_ad.mc.ipn.api.IPNIgnore;
import org.anti_ad.mc.ipn.api.IPNPlayerSideOnly;
import org.jspecify.annotations.Nullable;

/** Charging Pad GUI: FE meter, 4 item charging bays, wireless pad status, and General/Sides/Access Settings. */
@IPNIgnore
@IPNPlayerSideOnly
public final class ChargingPadScreen extends AbstractContainerScreen<ChargingPadMenu> {
    private enum Tab { CHARGE, SETTINGS }
    private enum SettingsSection { GENERAL, SIDES, ACCESS }

    private static final int ACCENT_COLOR = UiPalette.EMBER;

    private SideDiagram diagram;
    private DarkButton chargeTab, settingsTab, generalSubTab, sidesSubTab, accessSubTab;
    private DeviceGeneralPanel generalPanel;
    private DeviceAccessPanel accessPanel;
    private Tab tab = Tab.CHARGE;
    private SettingsSection settingsSection = SettingsSection.GENERAL;

    public ChargingPadScreen(ChargingPadMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, 216, 216);
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("screen.rematter.charging_pad." + key, args);
    }

    @Override protected void init() {
        super.init();
        leftPos = Math.max(23, leftPos);

        chargeTab = addRenderableWidget(DarkButton.icon(UiIcon.ENERGY, tr("charge"), tr("charge_hint"),
                leftPos - 22, topPos + 18, 24, 22, b -> { tab = Tab.CHARGE; refresh(); }));
        settingsTab = DeviceGeneralPanel.createSettingsTab(this::addRenderableWidget, leftPos, topPos, 1, ACCENT_COLOR,
                () -> { tab = Tab.SETTINGS; refresh(); });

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
                forward -> clickBtn(forward ? ChargingPadMenu.CYCLE_SECURITY : ChargingPadMenu.CYCLE_SECURITY_BACK),
                menu::customName,
                clean -> ClientPacketDistributor.sendToServer(new ChargingPadPayload.Rename(menu.containerId, clean)),
                null, null)
                .restrictRenameToManager()
                .withServerSyncVersion(menu::clientSyncVersion);

        accessPanel = new DeviceAccessPanel(font, this::addRenderableWidget, leftPos + 8, topPos + 40, imageWidth - 16, ACCENT_COLOR,
                () -> true, menu::redstoneMode,
                forward -> clickBtn(forward ? ChargingPadMenu.CYCLE_REDSTONE : ChargingPadMenu.CYCLE_REDSTONE_BACK),
                null, menu::automationAllowed, () -> clickBtn(ChargingPadMenu.TOGGLE_AUTOMATION));

        diagram = new SideDiagram(new SideDiagram.Host() {
            @Override public SideDiagram.Look look(MachinePortMode.Side side) {
                if (side == MachinePortMode.Side.TOP) {
                    return new SideDiagram.Look(SideDiagram.Face.OPEN, ACCENT_COLOR, UiIcon.ENERGY, true,
                            tr("pad_surface"), inspectNeighbor(side));
                }
                if (side != MachinePortMode.Side.BOTTOM) {
                    String key = side == MachinePortMode.Side.FRONT ? "front" : "structure";
                    return new SideDiagram.Look(SideDiagram.Face.PLAIN, 0, null, true,
                            side.label().copy().append("\n")
                                    .append(Component.translatable("port.rematter.closed." + key)).append("\n")
                                    .append(Component.translatable("port.rematter.closed_hint." + key)), inspectNeighbor(side));
                }
                var mode = menu.portMode(side);
                return new SideDiagram.Look(mode == MachinePortMode.DISABLED ? SideDiagram.Face.PLAIN : SideDiagram.Face.PLATE,
                        mode.color(), UiIcon.port(mode), false,
                        Component.translatable("screen.rematter.settings.side_hint", side.label(), mode.label(), mode.meaning()), inspectNeighbor(side));
            }
            @Override public void step(MachinePortMode.Side side, boolean forward) {
                if (side == MachinePortMode.Side.BOTTOM) clickBtn(side.ordinal() + (forward ? 0 : 6));
            }
            @Override public boolean editable() { return true; }
        }, font, leftPos + 18, topPos + 38, this::addRenderableWidget);
        diagram.show(MachinePortMode.Side.BOTTOM);
        refresh();
    }

    @Override protected void setInitialFocus() {}

    private void clickBtn(int id) {
        if (minecraft != null && minecraft.gameMode != null) {
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, id);
        }
    }

    private SideDiagram.@Nullable Neighbor inspectNeighbor(MachinePortMode.Side side) {
        if (minecraft == null || minecraft.level == null || !LoadedChunks.contains(minecraft.level, menu.position())) return null;
        var state = minecraft.level.getBlockState(menu.position());
        if (!state.hasProperty(ChargingPadBlock.FACING)) return null;
        return SideDiagram.inspectNeighbor(minecraft.level, menu.position(), state.getValue(ChargingPadBlock.FACING), side);
    }

    public List<Rect2i> viewerExclusionAreas() {
        var areas = new ArrayList<Rect2i>(2);
        for (var button : new DarkButton[]{chargeTab, settingsTab}) {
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

    private boolean showingGeneral() { return tab == Tab.SETTINGS && settingsSection == SettingsSection.GENERAL; }
    private boolean showingSides() { return tab == Tab.SETTINGS && settingsSection == SettingsSection.SIDES; }
    private boolean showingAccess() { return tab == Tab.SETTINGS && settingsSection == SettingsSection.ACCESS; }

    private void refresh() {
        menu.setSettings(tab != Tab.CHARGE);
        boolean inSettings = tab == Tab.SETTINGS;
        chargeTab.setAccent(ACCENT_COLOR);
        chargeTab.setSelected(tab == Tab.CHARGE);
        settingsTab.setAccent(ACCENT_COLOR);
        settingsTab.setSelected(inSettings);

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

        ScreenChrome.inset(g, leftPos + 10, topPos + 24, imageWidth - 20, 48);
        int bx = leftPos + 18, by = topPos + 54, bw = imageWidth - 36, bh = 10;
        ScreenChrome.inset(g, bx, by, bw, bh);
        int fill = Math.round((bw - 2) * (menu.energy() / (float) ChargingPadBlockEntity.ENERGY_CAPACITY));
        if (fill > 0) g.fill(bx + 1, by + 1, bx + 1 + fill, by + bh - 1, ACCENT_COLOR);

        for (int i = 0; i < ChargingPadBlockEntity.SLOT_COUNT; i++) {
            ScreenChrome.slot(g, leftPos + 63 + i * 24, topPos + 83);
            if (menu.getSlot(i).getItem().isEmpty()) {
                ScreenChrome.icon(g, UiIcon.ENERGY, leftPos + 64 + i * 24, topPos + 84, MUTED);
            }
        }

        int invX = leftPos + 27, invY = topPos + 131;
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) ScreenChrome.slot(g, invX + col * 18, invY + row * 18);
        }
        for (int col = 0; col < 9; col++) ScreenChrome.slot(g, invX + col * 18, invY + 58);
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
                if (side == MachinePortMode.Side.BOTTOM) {
                    var mode = menu.portMode(MachinePortMode.Side.BOTTOM);
                    ScreenChrome.icon(g, UiIcon.port(mode), 18, y - 3, mode.color());
                    ScreenChrome.text(g, font, side.label().getString() + " · " + mode.label().getString(), 36, y + 1, 162,
                            mode == MachinePortMode.DISABLED ? MUTED : TEXT);
                    ScreenChrome.twoLines(g, font, mode.meaning().getString(), 18, y + 12, 180, MUTED);
                } else if (side == MachinePortMode.Side.TOP) {
                    ScreenChrome.icon(g, UiIcon.ENERGY, 18, y - 3, ACCENT_COLOR);
                    ScreenChrome.text(g, font, side.label().getString(), 36, y + 1, 162, TEXT);
                    ScreenChrome.twoLines(g, font, tr("pad_surface").getString(), 18, y + 12, 180, MUTED);
                } else {
                    ScreenChrome.text(g, font, side.label().getString() + " · "
                            + Component.translatable("port.rematter.closed.front").getString(), 18, y, 180, MUTED);
                    ScreenChrome.twoLines(g, font, Component.translatable("port.rematter.closed_hint.front").getString(),
                            18, y + 11, 180, MUTED);
                }
            }
            return;
        }
        ScreenChrome.text(g, font, Component.translatable("screen.rematter.inventory").getString(), 27, 123, 180, MUTED);
        String state = tr(menu.chargingActive() ? "state.charging" : "state.standby").getString();
        ScreenChrome.text(g, font, state, 18, 30, imageWidth - 36, menu.chargingActive() ? ACCENT_COLOR : MUTED);
        String fe = Quantities.number(menu.energy()) + " / " + Quantities.number(ChargingPadBlockEntity.ENERGY_CAPACITY) + " FE";
        ScreenChrome.text(g, font, fe, 18, 42, imageWidth - 36, TEXT);
        ScreenChrome.text(g, font, tr("bays").getString(), 64, 106, 120, MUTED);
    }
}
