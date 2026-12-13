package dev.latrox.rematter.compat.curios;

import dev.latrox.rematter.compat.CuriosSupport;
import dev.latrox.rematter.content.ModContent;
import dev.latrox.rematter.content.PortableEnergyCellItem;
import dev.latrox.rematter.content.WirelessMatterTerminalItem;
import dev.latrox.rematter.content.WirelessTerminalData;
import dev.latrox.rematter.energy.EnergyCubeItem;
import dev.latrox.rematter.primal.PrimalContent;
import java.util.Optional;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import top.theillusivec4.curios.api.CuriosApi;
import top.theillusivec4.curios.api.SlotContext;
import top.theillusivec4.curios.api.SlotResult;
import top.theillusivec4.curios.api.type.capability.ICurioItem;

/** Optional Curios 15.0.0 bridge for Wireless Matter Terminal, Portable Energy Cell, Spectrometer Lens, and Discovery Lens. */
public final class CuriosCompat {
    private CuriosCompat() {}

    public static void register(IEventBus modBus) {
        modBus.addListener(CuriosCompat::onCommonSetup);
    }

    private static void onCommonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(() -> {
            CuriosApi.registerCurio(ModContent.WIRELESS_MATTER_TERMINAL.get(), new ICurioItem() {
                @Override public boolean canEquipFromUse(SlotContext slotContext, ItemStack stack) { return false; }
            });
            ICurioItem portableCellCurio = new ICurioItem() {
                @Override public boolean canEquipFromUse(SlotContext slotContext, ItemStack stack) { return false; }
                @Override public void curioTick(SlotContext slotContext, ItemStack stack) {
                    if (slotContext.entity() instanceof Player player && !player.level().isClientSide()) {
                        var handler = CuriosApi.getCuriosInventory(player).orElse(null);
                        if (handler != null) {
                            handler.findCurio(slotContext.identifier(), slotContext.index()).ifPresent(result -> {
                                if (result.stack() == stack) {
                                    String key = "curio:" + player.getUUID() + ":"
                                            + slotContext.identifier() + ":" + slotContext.index();
                                    PortableEnergyCellItem.tickInCurio(player, result.getItemAccess(),
                                            () -> curioStack(player, slotContext.identifier(), slotContext.index()),
                                            key, stack);
                                }
                            });
                        }
                    }
                }
            };
            ModContent.PORTABLE_ENERGY_CELLS.values().forEach(cell -> CuriosApi.registerCurio(cell.get(), portableCellCurio));
            CuriosApi.registerCurio(ModContent.SPECTROMETER_LENS.get(), new ICurioItem() {
                @Override public boolean canEquipFromUse(SlotContext slotContext, ItemStack stack) { return true; }
            });
            CuriosApi.registerCurio(PrimalContent.DISCOVERY_LENS.get(), new ICurioItem() {
                @Override public boolean canEquipFromUse(SlotContext slotContext, ItemStack stack) { return true; }
            });
        });
    }

    public static ItemStack findSpectrometerLens(Player player) {
        var handler = CuriosApi.getCuriosInventory(player).orElse(null);
        if (handler == null) return ItemStack.EMPTY;
        var discovery = handler.findCurios(PrimalContent.DISCOVERY_LENS.get());
        if (!discovery.isEmpty()) return discovery.getFirst().stack();
        var spectrometer = handler.findCurios(ModContent.SPECTROMETER_LENS.get());
        if (!spectrometer.isEmpty()) return spectrometer.getFirst().stack();
        return ItemStack.EMPTY;
    }

    public static boolean hasDiscoveryLens(Player player) {
        return !findSpectrometerLens(player).isEmpty();
    }

    public static Optional<CuriosSupport.CurioSlot> findWirelessTerminal(Player player) {
        var handler = CuriosApi.getCuriosInventory(player).orElse(null);
        if (handler == null) return Optional.empty();
        var results = handler.findCurios(ModContent.WIRELESS_MATTER_TERMINAL.get());
        if (results.isEmpty()) return Optional.empty();
        SlotResult fallback = null;
        SlotResult linkedFallback = null;
        for (SlotResult result : results) {
            ItemStack stack = result.stack();
            if (fallback == null) fallback = result;
            var link = stack.get(WirelessTerminalData.LINK.get());
            boolean linked = link != null && link.target().isPresent();
            if (linked && linkedFallback == null) linkedFallback = result;
            if (linked && WirelessMatterTerminalItem.energy(stack) >= WirelessMatterTerminalItem.OPEN_COST) {
                return Optional.of(toSlot(result));
            }
        }
        SlotResult chosen = linkedFallback != null ? linkedFallback : fallback;
        return chosen == null ? Optional.empty() : Optional.of(toSlot(chosen));
    }

    public static ItemStack curioStack(Player player, String identifier, int index) {
        var handler = CuriosApi.getCuriosInventory(player).orElse(null);
        if (handler == null) return ItemStack.EMPTY;
        return handler.findCurio(identifier, index).map(SlotResult::stack).orElse(ItemStack.EMPTY);
    }

    public static java.util.List<CuriosSupport.CurioTarget> energyTargets(Player player) {
        var handler = CuriosApi.getCuriosInventory(player).orElse(null);
        if (handler == null) return java.util.List.of();
        var targets = new java.util.ArrayList<CuriosSupport.CurioTarget>();
        for (SlotResult result : handler.findCurios(stack -> !stack.isEmpty())) {
            ItemStack candidate = result.stack();
            if (candidate.isEmpty()
                    || candidate.getItem() instanceof PortableEnergyCellItem
                    || candidate.getItem() instanceof EnergyCubeItem) {
                continue;
            }
            String key = "curio:" + player.getUUID() + ":"
                    + result.slotContext().identifier() + ":" + result.slotContext().index();
            targets.add(new CuriosSupport.CurioTarget(key, result.getItemAccess(), candidate));
        }
        return targets;
    }

    private static CuriosSupport.CurioSlot toSlot(SlotResult result) {
        return new CuriosSupport.CurioSlot(result.slotContext().identifier(), result.slotContext().index(), result.stack());
    }
}
