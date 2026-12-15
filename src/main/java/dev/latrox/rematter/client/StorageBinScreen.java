package dev.latrox.rematter.client;

import static dev.latrox.rematter.client.UiPalette.*;

import dev.latrox.rematter.client.ui.DarkButton;
import dev.latrox.rematter.content.LoadedChunks;
import dev.latrox.rematter.content.MachinePortMode;
import dev.latrox.rematter.content.StorageBinBlock;
import dev.latrox.rematter.content.StorageBinMenu;
import dev.latrox.rematter.content.StorageBinSideMode;
import dev.latrox.rematter.network.StorageBinPayload;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import org.anti_ad.mc.ipn.api.IPNIgnore;
import org.anti_ad.mc.ipn.api.IPNPlayerSideOnly;
import org.jspecify.annotations.Nullable;

/** Storage Bin configuration screen (Storage controls + unified Settings tab with General, Sides & Access sub-tabs). */
@IPNIgnore
@IPNPlayerSideOnly
public final class StorageBinScreen extends AbstractContainerScreen<StorageBinMenu> {
    private enum Tab { STORAGE, SETTINGS }
    private enum SettingsSection { GENERAL, SIDES, ACCESS }

    private SideDiagram diagram;
    private DarkButton storageTab, settingsTab, generalSubTab, sidesSubTab, accessSubTab;
    private DarkButton lockBtn, voidBtn, takeOneBtn, takeStackBtn, depositAllBtn;
    private DeviceGeneralPanel generalPanel;
    private DeviceAccessPanel accessPanel;
    private Tab tab = Tab.STORAGE;
    private SettingsSection settingsSection = SettingsSection.GENERAL;

    public StorageBinScreen(StorageBinMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, 216, 216);
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("screen.rematter.storage_bin." + key, args);
    }

    private int accent() {
        return switch (menu.tier()) {
            case BASIC -> UiPalette.TIER_BASIC;
            case REINFORCED -> UiPalette.TIER_REINFORCED;
            case RESONANT -> UiPalette.TIER_RESONANT;
            case PRIMAL -> PRIMAL;
        };
    }

    @Override protected void init() {
        super.init();
        leftPos = Math.max(23, leftPos);
        int a = accent();

        storageTab = addRenderableWidget(DarkButton.icon(UiIcon.HOPPER, tr("storage"), tr("storage_hint"),
                leftPos - 22, topPos + 18, 24, 22, b -> { tab = Tab.STORAGE; refresh(); }));
        settingsTab = DeviceGeneralPanel.createSettingsTab(this::addRenderableWidget, leftPos, topPos, 1, a,
                () -> { tab = Tab.SETTINGS; refresh(); });

        generalSubTab = DeviceGeneralPanel.createSubTab(this::addRenderableWidget, UiIcon.GENERAL,
                Component.translatable("screen.rematter.settings.section.general"),
                Component.translatable("screen.rematter.settings.section_hint.general"),
                leftPos + 8, topPos + 20, a, () -> { settingsSection = SettingsSection.GENERAL; refresh(); });
        sidesSubTab = DeviceGeneralPanel.createSubTab(this::addRenderableWidget, UiIcon.SIDES,
                Component.translatable("screen.rematter.settings.section.sides"),
                tr("sides_hint"), leftPos + 32, topPos + 20, a, () -> { settingsSection = SettingsSection.SIDES; refresh(); });
        accessSubTab = DeviceGeneralPanel.createSubTab(this::addRenderableWidget, UiIcon.ACCESS,
                Component.translatable("screen.rematter.settings.section.access"),
                Component.translatable("screen.rematter.settings.section_hint.access"),
                leftPos + 56, topPos + 20, a, () -> { settingsSection = SettingsSection.ACCESS; refresh(); });

        lockBtn = addRenderableWidget(DarkButton.labelIcon(menu.lockedFilter() ? UiIcon.LOCKED : UiIcon.UNLOCKED,
                tr(menu.lockedFilter() ? "lock.on" : "lock.off"), tr("lock_hint"),
                leftPos + 10, topPos + 82, 95, 18, b -> clickBtn(StorageBinMenu.TOGGLE_LOCK)));
        voidBtn = addRenderableWidget(DarkButton.labelIcon(UiIcon.VOID,
                tr(menu.voidOverflow() ? "void.on" : "void.off"), tr("void_hint"),
                leftPos + 111, topPos + 82, 95, 18, b -> clickBtn(StorageBinMenu.TOGGLE_VOID)));
        takeOneBtn = addRenderableWidget(DarkButton.labelIcon(UiIcon.PORT_ITEM_OUT, tr("take_one"), tr("take_one_hint"),
                leftPos + 10, topPos + 104, 62, 18, b -> clickBtn(StorageBinMenu.EXTRACT_ONE)));
        takeStackBtn = addRenderableWidget(DarkButton.labelIcon(UiIcon.PORT_ITEM_OUT, tr("take_stack"), tr("take_stack_hint"),
                leftPos + 77, topPos + 104, 62, 18, b -> clickBtn(StorageBinMenu.EXTRACT_STACK)));
        depositAllBtn = addRenderableWidget(DarkButton.labelIcon(UiIcon.PORT_ITEM_IN, tr("deposit_all"), tr("deposit_all_hint"),
                leftPos + 144, topPos + 104, 62, 18, b -> clickBtn(StorageBinMenu.DEPOSIT_ALL)));

        generalPanel = new DeviceGeneralPanel(font, this::addRenderableWidget, leftPos + 8, topPos + 38, imageWidth - 16, a, title,
                menu::securityMode, menu::canManageSecurity, () -> !menu.locked(),
                forward -> clickBtn(forward ? StorageBinMenu.CYCLE_SECURITY : StorageBinMenu.CYCLE_SECURITY_BACK),
                menu::customName,
                clean -> ClientPacketDistributor.sendToServer(new StorageBinPayload.Rename(menu.containerId, clean)),
                null, null)
                .restrictRenameToManager()
                .withServerSyncVersion(menu::clientSyncVersion);

        accessPanel = new DeviceAccessPanel(font, this::addRenderableWidget, leftPos + 8, topPos + 40, imageWidth - 16, a,
                () -> !menu.locked(),
                menu::redstoneMode,
                forward -> clickBtn(forward ? StorageBinMenu.CYCLE_REDSTONE : StorageBinMenu.CYCLE_REDSTONE_BACK),
                null,
                menu::automationAllowed,
                () -> clickBtn(StorageBinMenu.TOGGLE_AUTOMATION));

        diagram = new SideDiagram(new SideDiagram.Host() {
            @Override public SideDiagram.Look look(MachinePortMode.Side side) {
                if (side == MachinePortMode.Side.FRONT) {
                    return new SideDiagram.Look(SideDiagram.Face.PLAIN, 0, null, true,
                            side.label().copy().append("\n")
                                    .append(Component.translatable("port.rematter.closed.front")).append("\n")
                                    .append(Component.translatable("port.rematter.closed_hint.front")), inspectNeighbor(side));
                }
                var mode = menu.sideMode(side);
                return new SideDiagram.Look(mode == StorageBinSideMode.DISABLED ? SideDiagram.Face.PLAIN : SideDiagram.Face.PLATE,
                        mode.color(), modeIcon(mode), false,
                        Component.translatable("screen.rematter.settings.side_hint", side.label(), mode.label(), mode.meaning()), inspectNeighbor(side));
            }
            @Override public void step(MachinePortMode.Side side, boolean forward) {
                if (side != MachinePortMode.Side.FRONT) clickBtn(side.ordinal() + (forward ? 0 : 6));
            }
            @Override public boolean editable() { return !menu.locked(); }
        }, font, leftPos + 18, topPos + 38, this::addRenderableWidget);
        diagram.show(MachinePortMode.Side.BACK);
        refresh();
    }

    @Override protected void setInitialFocus() {}

    private void clickBtn(int id) {
        if (minecraft != null && minecraft.gameMode != null) {
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, id);
        }
    }

    private static UiIcon modeIcon(StorageBinSideMode mode) {
        return switch (mode) {
            case INPUT_OUTPUT -> UiIcon.EXCHANGE;
            case INPUT -> UiIcon.PORT_ITEM_IN;
            case OUTPUT -> UiIcon.PORT_ITEM_OUT;
            case AUTO_EJECT -> UiIcon.EJECT;
            case DISABLED -> UiIcon.DISABLED;
        };
    }

    private SideDiagram.@Nullable Neighbor inspectNeighbor(MachinePortMode.Side side) {
        if (minecraft == null || minecraft.level == null || !LoadedChunks.contains(minecraft.level, menu.position())) return null;
        var state = minecraft.level.getBlockState(menu.position());
        if (!state.hasProperty(StorageBinBlock.FACING)) return null;
        return SideDiagram.inspectNeighbor(minecraft.level, menu.position(), state.getValue(StorageBinBlock.FACING), side);
    }

    public List<Rect2i> viewerExclusionAreas() {
        var areas = new ArrayList<Rect2i>(2);
        for (var button : new DarkButton[]{storageTab, settingsTab}) {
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
        menu.setSettings(tab != Tab.STORAGE);
        int a = accent();
        boolean storage = tab == Tab.STORAGE;
        boolean inSettings = tab == Tab.SETTINGS;

        storageTab.setAccent(a);
        storageTab.setSelected(storage);
        settingsTab.setAccent(a);
        settingsTab.setSelected(inSettings);

        generalSubTab.visible = generalSubTab.active = inSettings;
        generalSubTab.setAccent(a);
        generalSubTab.setSelected(showingGeneral());
        sidesSubTab.visible = sidesSubTab.active = inSettings;
        sidesSubTab.setAccent(a);
        sidesSubTab.setSelected(showingSides());
        accessSubTab.visible = accessSubTab.active = inSettings;
        accessSubTab.setAccent(a);
        accessSubTab.setSelected(showingAccess());

        boolean hasItem = !menu.previewItem().isEmpty();
        boolean editable = !menu.locked();
        lockBtn.visible = storage;
        lockBtn.active = storage && editable && (hasItem || menu.lockedFilter());
        lockBtn.setAccent(AMBER);
        lockBtn.setSelected(menu.lockedFilter());
        lockBtn.setIcon(menu.lockedFilter() ? UiIcon.LOCKED : UiIcon.UNLOCKED);
        Component lockLabel = tr(menu.lockedFilter() ? "lock.on" : "lock.off");
        lockBtn.setMessage(lockLabel);
        lockBtn.setTooltip(Tooltip.create(lockLabel.copy().append("\n").append(tr("lock_hint"))));

        voidBtn.visible = storage;
        voidBtn.active = storage && editable;
        voidBtn.setAccent(EMBER);
        voidBtn.setSelected(menu.voidOverflow());
        Component voidLabel = tr(menu.voidOverflow() ? "void.on" : "void.off");
        voidBtn.setMessage(voidLabel);
        voidBtn.setTooltip(Tooltip.create(voidLabel.copy().append("\n").append(tr("void_hint"))));

        takeOneBtn.visible = storage;
        takeOneBtn.active = storage && editable && menu.count() > 0;
        takeOneBtn.setAccent(a);

        takeStackBtn.visible = storage;
        takeStackBtn.active = storage && editable && menu.count() > 0;
        takeStackBtn.setAccent(a);

        depositAllBtn.visible = storage;
        depositAllBtn.active = storage && editable && hasItem;
        depositAllBtn.setAccent(a);

        if (generalPanel != null) generalPanel.refresh(showingGeneral(), a);
        if (accessPanel != null) accessPanel.refresh(showingAccess(), a);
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
        int a = accent();
        g.fill(leftPos + 8, topPos + 17, leftPos + imageWidth - 8, topPos + 18, BORDER);
        g.fill(leftPos + 8, topPos + 17, leftPos + 56, topPos + 18, a);

        if (tab == Tab.SETTINGS) {
            if (showingGeneral() && generalPanel != null) generalPanel.extractBackground(g);
            return;
        }

        // Storage card with item preview well + progress bar
        ScreenChrome.inset(g, leftPos + 10, topPos + 24, imageWidth - 20, 52);
        ScreenChrome.slot(g, leftPos + 16, topPos + 32);
        ItemStack preview = menu.previewItem();
        if (!preview.isEmpty()) {
            g.item(preview, leftPos + 17, topPos + 33);
        }

        // Fill meter bar
        int barX = leftPos + 16, barY = topPos + 62, barW = imageWidth - 32, barH = 8;
        ScreenChrome.inset(g, barX, barY, barW, barH);
        int fillW = Math.round((barW - 2) * (menu.count() / (float) Math.max(1, menu.capacity())));
        if (fillW > 0) {
            g.fill(barX + 1, barY + 1, barX + 1 + fillW, barY + barH - 1, a);
        }

        // Player inventory slots
        int invX = leftPos + 27, invY = topPos + 131;
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                ScreenChrome.slot(g, invX + col * 18, invY + row * 18);
            }
        }
        for (int col = 0; col < 9; col++) {
            ScreenChrome.slot(g, invX + col * 18, invY + 58);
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
                } else {
                    var mode = menu.sideMode(side);
                    ScreenChrome.icon(g, modeIcon(mode), 18, y - 3, mode.color());
                    ScreenChrome.text(g, font, side.label().getString() + " · " + mode.label().getString(), 36, y + 1, 162,
                            mode == StorageBinSideMode.DISABLED ? MUTED : TEXT);
                    ScreenChrome.twoLines(g, font, mode.meaning().getString(), 18, y + 12, 180, MUTED);
                }
            }
            return;
        }
        ScreenChrome.text(g, font, Component.translatable("screen.rematter.inventory").getString(), 27, 123, 180, MUTED);
        if (menu.locked()) {
            ScreenChrome.text(g, font, Component.translatable("status.rematter.unknown_schema").getString(),
                    40, 34, imageWidth - 54, WARNING);
            return;
        }
        ItemStack preview = menu.previewItem();
        String itemName = preview.isEmpty() ? tr("empty").getString() : preview.getHoverName().getString();
        ScreenChrome.text(g, font, itemName, 40, 31, imageWidth - 54, preview.isEmpty() ? MUTED : TEXT);

        String countLine = Quantities.number(menu.count()) + " / " + Quantities.number(menu.capacity());
        ScreenChrome.text(g, font, countLine, 40, 44, imageWidth - 54, accent());
    }
}
