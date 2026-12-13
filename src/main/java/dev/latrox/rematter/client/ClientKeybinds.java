package dev.latrox.rematter.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.content.MachineMenu;
import dev.latrox.rematter.content.PressurizedCanisterData;
import dev.latrox.rematter.content.TerminalBatchPlanner.TargetKind;
import dev.latrox.rematter.network.OpenWirelessTerminalPayload;
import java.util.Locale;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import net.neoforged.neoforge.client.settings.KeyConflictContext;

/** Configurable client hotkeys for ReMatter handheld tools and the Synthesis Route Finder. */
@EventBusSubscriber(modid = ReMatter.MOD_ID, value = Dist.CLIENT)
public final class ClientKeybinds {
    public static final KeyMapping.Category CATEGORY =
            new KeyMapping.Category(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "general"));
    public static final KeyMapping OPEN_WIRELESS_TERMINAL = new KeyMapping(
            "key.rematter.open_wireless_terminal",
            KeyConflictContext.IN_GAME,
            InputConstants.UNKNOWN,
            CATEGORY);
    public static final KeyMapping TOGGLE_DISCOVERY_LENS = new KeyMapping(
            "key.rematter.toggle_discovery_lens",
            KeyConflictContext.IN_GAME,
            InputConstants.UNKNOWN,
            CATEGORY);
    public static final KeyMapping OPEN_ROUTE_FINDER = new KeyMapping(
            "key.rematter.open_route_finder",
            KeyConflictContext.UNIVERSAL,
            InputConstants.UNKNOWN,
            CATEGORY);
    public static final KeyMapping OPEN_MATTER_ATLAS = new KeyMapping(
            "key.rematter.open_matter_atlas",
            KeyConflictContext.IN_GAME,
            InputConstants.UNKNOWN,
            CATEGORY);

    private ClientKeybinds() {}

    @SubscribeEvent
    public static void registerKeys(RegisterKeyMappingsEvent event) {
        event.registerCategory(CATEGORY);
        event.register(OPEN_WIRELESS_TERMINAL);
        event.register(TOGGLE_DISCOVERY_LENS);
        event.register(OPEN_ROUTE_FINDER);
        event.register(OPEN_MATTER_ATLAS);
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.screen != null) return;
        while (OPEN_WIRELESS_TERMINAL.consumeClick()) {
            ClientPacketDistributor.sendToServer(OpenWirelessTerminalPayload.INSTANCE);
        }
        while (TOGGLE_DISCOVERY_LENS.consumeClick()) {
            if (!DiscoveryLensState.carriedOrEquipped(minecraft.player)) {
                minecraft.gui.setOverlayMessage(
                        Component.translatable("message.rematter.discovery_lens.none_carried"), false);
            } else {
                boolean active = DiscoveryLensState.toggle();
                minecraft.gui.setOverlayMessage(
                        Component.translatable(active
                                ? "message.rematter.discovery_lens.enabled"
                                : "message.rematter.discovery_lens.disabled"),
                        false);
            }
        }
        while (OPEN_ROUTE_FINDER.consumeClick()) {
            ClientRouteContext.open(null, null, null, null, 1);
        }
        while (OPEN_MATTER_ATLAS.consumeClick()) {
            minecraft.setScreen(new MatterAtlasScreen(null, UiPalette.ACCENT));
        }
    }

    @SubscribeEvent
    @SuppressWarnings("removal")
    public static void onScreenKeyPressed(ScreenEvent.KeyPressed.Pre event) {
        if (OPEN_ROUTE_FINDER.isUnbound()) return;
        var keyEvent = event.getKeyEvent();
        if (!OPEN_ROUTE_FINDER.matches(keyEvent)) return;
        Screen screen = event.getScreen();
        if (screen instanceof SynthesisRouteScreen) return;
        if (screen.getFocused() instanceof EditBox edit && edit.canConsumeInput()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;

        double mx = mc.mouseHandler.getScaledXPos(mc.getWindow());
        double my = mc.mouseHandler.getScaledYPos(mc.getWindow());
        MachineMenu openMenu = mc.player.containerMenu instanceof MachineMenu mm ? mm : null;

        // 1. Hovered JEI / EMI ingredient (item, fluid, or ReMatter substance)
        var viewerTarget = ClientRouteContext.viewerTargetUnderMouse(mx, my);
        if (viewerTarget.isPresent()) {
            var t = viewerTarget.get();
            event.setCanceled(true);
            ClientRouteContext.open(openMenu, t.kind(), t.id(), t.phase(), 1);
            return;
        }
        // 2. Hovered substance badge inside any ReMatter screen
        if (screen instanceof SubstanceHoverProvider provider) {
            var hovered = provider.substanceAt(mx, my);
            if (hovered.isPresent()) {
                var key = hovered.get().key();
                event.setCanceled(true);
                ClientRouteContext.open(openMenu, TargetKind.SUBSTANCE, key.id().toString(),
                        key.phase().name().toLowerCase(Locale.ROOT), 1);
                return;
            }
        }
        // 3. Hovered item slot in any container screen (inventory, chest, machine, crafting table)
        if (screen instanceof AbstractContainerScreen<?> container) {
            var slot = container.getSlotUnderMouse();
            if (slot != null && slot.hasItem()) {
                ItemStack stack = slot.getItem();
                if (PressurizedCanisterData.read(stack) instanceof PressurizedCanisterData.State.Matter matter) {
                    event.setCanceled(true);
                    ClientRouteContext.open(openMenu, TargetKind.SUBSTANCE, matter.key().id().toString(),
                            matter.key().phase().name().toLowerCase(Locale.ROOT), 1);
                    return;
                }
                String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
                event.setCanceled(true);
                ClientRouteContext.open(openMenu, TargetKind.SYNTHESIS_ITEM, itemId, "", 1);
                return;
            }
        }
        // 4. General open with search list
        event.setCanceled(true);
        ClientRouteContext.open(openMenu, null, null, null, 1);
    }
}
