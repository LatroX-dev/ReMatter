package dev.latrox.rematter.content;

import java.util.UUID;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;

/** Unifies a wired Matter Terminal block and a handheld/Curios Wireless Matter Terminal session. */
sealed interface TerminalAnchor permits TerminalAnchor.Wired, TerminalAnchor.Wireless {
    MachineMatterNetwork matterNetwork(boolean deep);
    @Nullable UUID owner();

    record Wired(MachineBlockEntity terminal) implements TerminalAnchor {
        @Override public MachineMatterNetwork matterNetwork(boolean deep) {
            return terminal.matterNetwork(deep);
        }
        @Override public @Nullable UUID owner() {
            return terminal.networkOwner();
        }
    }

    final class Wireless implements TerminalAnchor {
        private final WirelessAccessPointBlockEntity accessPoint;
        private final int lockedPlayerSlot;
        private final @Nullable String curioSlot;
        private final int curioIndex;
        private long nextCharge;

        Wireless(WirelessAccessPointBlockEntity accessPoint, int lockedPlayerSlot, @Nullable String curioSlot, int curioIndex) {
            this.accessPoint = accessPoint;
            this.lockedPlayerSlot = lockedPlayerSlot;
            this.curioSlot = curioSlot;
            this.curioIndex = curioIndex;
            this.nextCharge = accessPoint.getLevel().getGameTime() + WirelessMatterTerminalItem.SESSION_INTERVAL_TICKS;
        }

        Wireless(WirelessAccessPointBlockEntity accessPoint, int lockedPlayerSlot) {
            this(accessPoint, lockedPlayerSlot, null, -1);
        }

        WirelessAccessPointBlockEntity accessPoint() { return accessPoint; }
        int lockedPlayerSlot() { return lockedPlayerSlot; }

        /** The same session follows the player from the terminal to a remote device and back. */
        boolean paySessionInterval(Player player, long tick) {
            if (tick < nextCharge) return true;
            ItemStack held = resolveStack(player);
            if (!(held.getItem() instanceof WirelessMatterTerminalItem)) return false;
            if (!WirelessMatterTerminalItem.consumeEnergy(held, WirelessMatterTerminalItem.SESSION_INTERVAL_COST)) {
                WirelessMatterTerminalItem.setEnergy(held, 0);
                return false;
            }
            nextCharge = tick + WirelessMatterTerminalItem.SESSION_INTERVAL_TICKS;
            return true;
        }

        ItemStack resolveStack(Player player) {
            if (curioSlot != null && curioIndex >= 0) {
                return dev.latrox.rematter.compat.CuriosSupport.curioStack(player, curioSlot, curioIndex);
            }
            if (lockedPlayerSlot < 0 || lockedPlayerSlot >= player.getInventory().getContainerSize()) return ItemStack.EMPTY;
            return player.getInventory().getItem(lockedPlayerSlot);
        }

        @Override public MachineMatterNetwork matterNetwork(boolean deep) {
            return accessPoint.matterNetwork(deep);
        }

        @Override public @Nullable UUID owner() {
            return accessPoint.owner();
        }
    }
}
