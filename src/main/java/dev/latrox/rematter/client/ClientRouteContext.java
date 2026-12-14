package dev.latrox.rematter.client;

import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.chemistry.SynthesisConfig;
import dev.latrox.rematter.content.MachineMenu;
import dev.latrox.rematter.content.RouteJobHandler;
import dev.latrox.rematter.content.SynthesisRoutePlanner;
import dev.latrox.rematter.content.TerminalBatchPlanner.TargetKind;
import dev.latrox.rematter.content.WirelessMatterTerminalItem;
import dev.latrox.rematter.content.WirelessTerminalData;
import dev.latrox.rematter.network.ClientChemistry;
import dev.latrox.rematter.network.ClientResearchFamilies;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluid;
import org.jspecify.annotations.Nullable;

/** Client-side bridge assembling SynthesisRoutePlanner inputs and optional JEI/EMI hover lookup. */
public final class ClientRouteContext {
    public record HoveredTarget(TargetKind kind, String id, String phase) {}

    /** Optional hover resolver installed by JEI or EMI plugins; never loads optional mods directly. */
    @FunctionalInterface
    public interface ViewerHoverResolver {
        Optional<HoveredTarget> targetUnderMouse(double mouseX, double mouseY);
    }

    private static final CopyOnWriteArrayList<ViewerHoverResolver> VIEWER_RESOLVERS = new CopyOnWriteArrayList<>();

    private ClientRouteContext() {}

    public static void installViewerHoverResolver(ViewerHoverResolver resolver) {
        VIEWER_RESOLVERS.add(Objects.requireNonNull(resolver));
    }

    public static Optional<HoveredTarget> viewerTargetUnderMouse(double mouseX, double mouseY) {
        for (var resolver : VIEWER_RESOLVERS) {
            try {
                var found = resolver.targetUnderMouse(mouseX, mouseY);
                if (found.isPresent()) return found;
            } catch (RuntimeException ignored) {
                // Keep client input safe if an optional viewer version changes behavior.
            }
        }
        return Optional.empty();
    }

    public static SynthesisRoutePlanner.Context create(@Nullable MachineMenu menu) {
        Minecraft mc = Minecraft.getInstance();
        var chemistry = ClientChemistry.current();
        Map<String, Integer> bag = new HashMap<>();
        String dim = "";
        if (mc.player != null) {
            var inv = mc.player.getInventory();
            int limit = Math.min(net.minecraft.world.entity.player.Inventory.INVENTORY_SIZE, inv.getContainerSize());
            Map<net.neoforged.neoforge.transfer.item.ItemResource, Integer> byResource = new HashMap<>();
            for (int i = 0; i < limit; i++) {
                ItemStack stack = inv.getItem(i);
                if (!RouteJobHandler.isCleanFeedStack(stack, chemistry)) continue;
                byResource.merge(net.neoforged.neoforge.transfer.item.ItemResource.of(stack), stack.getCount(), Integer::sum);
            }
            for (var entry : byResource.entrySet()) {
                String id = BuiltInRegistries.ITEM.getKey(entry.getKey().getItem()).toString();
                int batchSize = chemistry.profile(id).map(dev.latrox.rematter.chemistry.MaterialProfile::itemCount).orElse(1);
                int usable = (entry.getValue() / Math.max(1, batchSize)) * Math.max(1, batchSize);
                if (usable > 0) bag.merge(id, usable, Integer::sum);
            }
            if (mc.level != null) {
                dim = mc.level.dimension().identifier().toString();
            }
        }
        Map<SubstanceKey, Long> stock = new HashMap<>();
        if (menu != null) {
            for (var row : menu.stock().entries()) {
                try {
                    var key = new SubstanceKey(
                            SubstanceId.parse(row.key().id()),
                            Phase.valueOf(row.key().phase().toUpperCase(Locale.ROOT)));
                    stock.merge(key, row.amount(), Math::addExact);
                } catch (IllegalArgumentException ignored) {}
            }
        }
        return new SynthesisRoutePlanner.Context(
                ClientChemistry.current(),
                ClientResearchFamilies.current(),
                id -> {
                    Identifier key = Identifier.tryParse(id);
                    return key != null && BuiltInRegistries.ITEM.containsKey(key);
                },
                id -> {
                    Identifier key = Identifier.tryParse(id);
                    return key != null && BuiltInRegistries.FLUID.containsKey(key);
                },
                SynthesisConfig.modPriority(),
                stock,
                bag,
                ClientResearchState.enabled(),
                ClientResearchState::known,
                ClientResearchState::knownSubstance,
                dim);
    }

    public static boolean hasLinkedWirelessTerminal(@Nullable Player player) {
        if (player == null) return false;
        var curio = dev.latrox.rematter.compat.CuriosSupport.findWirelessTerminal(player);
        if (curio.isPresent() && isLinkedWithPower(curio.get().stack())) return true;
        var inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (st.getItem() instanceof WirelessMatterTerminalItem && isLinkedWithPower(st)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isLinkedWithPower(ItemStack stack) {
        var link = stack.get(WirelessTerminalData.LINK.get());
        return link != null && link.target().isPresent()
                && WirelessMatterTerminalItem.energy(stack) >= WirelessMatterTerminalItem.OPEN_COST;
    }

    public static boolean canStartRemoteJobs(@Nullable MachineMenu menu, @Nullable Player player) {
        if (menu != null && menu.routeTerminalAvailable() && menu.snapshot().network().status().equals("ready")) return true;
        return hasLinkedWirelessTerminal(player);
    }

    public static void open(@Nullable MachineMenu menu, @Nullable TargetKind kind, @Nullable String id, @Nullable String phase, int qty) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        SynthesisRouteScreen screen = new SynthesisRouteScreen(menu, kind, id, phase, qty, mc.screen != null);
        if (mc.screen != null) {
            mc.pushGuiLayer(screen);
        } else {
            mc.setScreen(screen);
        }
    }

    public static ItemStack resolveItemStack(String itemId) {
        Identifier key = Identifier.tryParse(itemId);
        return key != null && BuiltInRegistries.ITEM.containsKey(key)
                ? new ItemStack(BuiltInRegistries.ITEM.getValue(key))
                : ItemStack.EMPTY;
    }

    public static @Nullable Fluid resolveFluid(String fluidId) {
        Identifier key = Identifier.tryParse(fluidId);
        return key != null && BuiltInRegistries.FLUID.containsKey(key)
                ? BuiltInRegistries.FLUID.getValue(key)
                : null;
    }

    public static void drawResourceIcon(GuiGraphicsExtractor g, boolean fluid, String id, int x, int y, int fallbackColor) {
        if (fluid) {
            Fluid f = resolveFluid(id);
            if (f != null && f.getBucket() != net.minecraft.world.item.Items.AIR) {
                g.fakeItem(new ItemStack(f.getBucket()), x, y);
            } else {
                ScreenChrome.icon(g, UiIcon.LIQUID, x, y, UiPalette.LIQUID);
            }
            return;
        }
        ItemStack stack = resolveItemStack(id);
        if (!stack.isEmpty()) {
            g.fakeItem(stack, x, y);
        } else {
            ScreenChrome.icon(g, UiIcon.MATTER, x, y, fallbackColor);
        }
    }

    public static boolean openViewerForResource(boolean fluid, String id, boolean uses) {
        if (!SubstanceDetails.viewerAvailable()) return false;
        if (fluid) {
            Fluid f = resolveFluid(id);
            if (f == null) return false;
            if (uses) SubstanceDetails.fluidUses(f);
            else SubstanceDetails.fluidRecipes(f);
            return true;
        }
        ItemStack stack = resolveItemStack(id);
        if (stack.isEmpty()) return false;
        if (uses) SubstanceDetails.itemUses(stack);
        else SubstanceDetails.itemRecipes(stack);
        return true;
    }

    public static void renderResourceTooltip(
            Minecraft mc, Font font, GuiGraphicsExtractor g,
            boolean fluid, String id, List<String> variantIds,
            boolean directClick, boolean allowRouteJump, int mx, int my) {
        List<Component> lines = new ArrayList<>();
        ItemStack stack = fluid ? ItemStack.EMPTY : resolveItemStack(id);
        if (fluid) {
            lines.add(SubstanceNames.fluid(id));
            lines.add(Component.literal(id).withColor(UiPalette.rgb(UiPalette.MUTED)));
        } else if (!stack.isEmpty()) {
            lines.addAll(Screen.getTooltipFromItem(mc, stack));
        } else {
            lines.add(Component.literal(id));
        }
        if (variantIds != null && variantIds.size() > 1) {
            var also = Component.empty();
            int shown = 0;
            for (String v : variantIds) {
                if (v.equals(id)) continue;
                if (shown > 0) also.append(", ");
                also.append(SubstanceNames.item(v));
                if (++shown >= 4) break;
            }
            int rest = Math.max(0, variantIds.size() - 1 - shown);
            if (shown > 0) {
                lines.add((rest > 0
                        ? Component.translatable("screen.rematter.route.tooltip_variants_more", also, rest)
                        : Component.translatable("screen.rematter.route.tooltip_variants", also))
                        .copy().withColor(UiPalette.rgb(UiPalette.MUTED)));
            }
        }
        if (SubstanceDetails.viewerAvailable()) {
            if (directClick) {
                lines.add(Component.translatable("screen.rematter.route.tooltip_viewer_click")
                        .copy().withColor(UiPalette.rgb(UiPalette.ACCENT)));
            } else {
                lines.add(Component.translatable("screen.rematter.route.tooltip_target_viewer")
                        .copy().withColor(UiPalette.rgb(UiPalette.ACCENT)));
            }
        }
        if (allowRouteJump) {
            lines.add(Component.translatable("screen.rematter.route.tooltip_middle_route")
                    .copy().withColor(UiPalette.rgb(UiPalette.MUTED)));
        }
        if (!stack.isEmpty()) {
            g.setTooltipForNextFrame(font, lines, stack.getTooltipImage(), stack, mx, my);
        } else {
            g.setComponentTooltipForNextFrame(font, lines, mx, my);
        }
    }
}
