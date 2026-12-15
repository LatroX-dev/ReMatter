package dev.latrox.rematter.content;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.item.VanillaContainerWrapper;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import org.jspecify.annotations.Nullable;

/** Owns click timing and transfers between a player and a bin in a shared transaction. */
final class StorageBinPlayerTransfers {
    private final StorageBinBlockEntity bin;
    private boolean handTransferring;

    // Per-player input timing is transient and never stored on the item or in the world.
    private @Nullable UUID lastInsertPlayer;
    private ItemResource lastInsertResource = ItemResource.EMPTY;
    private long lastInsertTick = Long.MIN_VALUE;
    private final Map<UUID, Long> lastLeftClickExtractTick = new HashMap<>();

    StorageBinPlayerTransfers(StorageBinBlockEntity bin) {
        this.bin = bin;
    }

    private void clearDoubleClickWindow() {
        lastInsertTick = Long.MIN_VALUE;
        lastInsertPlayer = null;
        lastInsertResource = ItemResource.EMPTY;
    }

    boolean hasActiveDoubleClickWindow(Player player) {
        if (!(bin.getLevel() instanceof ServerLevel server) || bin.storedItem().isEmpty()
                || lastInsertPlayer == null || lastInsertResource.isEmpty()) return false;
        long delta = server.getGameTime() - lastInsertTick;
        if (!player.getUUID().equals(lastInsertPlayer) || delta < 0L || delta > 10L) return false;
        if (!bin.storedItem().equals(lastInsertResource)) {
            clearDoubleClickWindow();
            return false;
        }
        return true;
    }

    boolean tryDoubleClickDeposit(Player player) {
        if (!hasActiveDoubleClickWindow(player)) return false;
        clearDoubleClickWindow();
        depositAllMatching(player);
        return true;
    }

    int depositFromPlayerSlot(Player player, int invSlot) {
        if (handTransferring || !(bin.getLevel() instanceof ServerLevel) || !bin.networkLive() || player.isSpectator()) return 0;
        if (Transaction.getLifecycle() != Transaction.Lifecycle.NONE) return 0;
        if (!bin.canAccess(player)) return 0;
        var inv = player.getInventory();
        if (invSlot < 0 || invSlot >= inv.getContainerSize()) return 0;
        ItemStack st = inv.getItem(invSlot);
        if (st.isEmpty()) return 0;
        ItemResource res = ItemResource.of(st);
        if (!bin.acceptsItem(res)) return 0;

        handTransferring = true;
        try {
            var invWrapper = VanillaContainerWrapper.of(inv);
            int want = st.getCount();
            int accepted;
            try (var sim = Transaction.openRoot()) {
                accepted = bin.insertInternal(res, want, sim);
            }
            if (accepted <= 0 || !bin.networkLive()) return 0;
            try (var tx = Transaction.openRoot()) {
                int taken = invWrapper.extract(invSlot, res, accepted, tx);
                if (taken > 0) {
                    int inserted = bin.insertInternal(res, taken, tx);
                    if (inserted == taken) {
                        tx.commit();
                        return inserted;
                    }
                }
            }
            return 0;
        } finally {
            handTransferring = false;
        }
    }

    boolean insertFromPlayerHand(Player player, InteractionHand hand) {
        if (handTransferring || !(bin.getLevel() instanceof ServerLevel server) || !bin.networkLive() || player.isSpectator()) return false;
        if (Transaction.getLifecycle() != Transaction.Lifecycle.NONE) return false;
        if (!server.mayInteract(player, bin.getBlockPos()) || !bin.interact(player)) return false;

        int slotIdx = hand == InteractionHand.MAIN_HAND
                ? player.getInventory().getSelectedSlot() : Inventory.SLOT_OFFHAND;
        ItemStack handStack = player.getInventory().getItem(slotIdx);
        if (handStack.isEmpty()) return false;

        ItemResource heldRes = ItemResource.of(handStack);
        boolean matchesStored = !bin.storedItem().isEmpty() && bin.storedItem().equals(heldRes);
        boolean doubleClick = matchesStored && heldRes.equals(lastInsertResource) && hasActiveDoubleClickWindow(player);

        int movedTotal = depositFromPlayerSlot(player, slotIdx);
        if (doubleClick) {
            clearDoubleClickWindow();
            movedTotal += depositAllMatching(player);
            return movedTotal > 0 || matchesStored;
        }
        if (movedTotal > 0) {
            lastInsertPlayer = player.getUUID();
            lastInsertResource = heldRes;
            lastInsertTick = server.getGameTime();
            return true;
        }
        if (!matchesStored && player.getUUID().equals(lastInsertPlayer)) {
            clearDoubleClickWindow();
        }
        return false;
    }

    int depositAllMatching(Player player) {
        if (handTransferring || !(bin.getLevel() instanceof ServerLevel) || !bin.networkLive() || bin.storedItem().isEmpty()
                || player.isSpectator() || !bin.canAccess(player)) return 0;
        if (Transaction.getLifecycle() != Transaction.Lifecycle.NONE) return 0;
        ItemResource target = bin.storedItem();
        var inv = player.getInventory();
        int moved = 0;
        for (int i = 0; i < 36; i++) {
            if (!bin.networkLive() || !bin.storedItem().equals(target)) break;
            if (bin.storedCount() >= bin.capacity() && !bin.voidOverflow()) break;
            ItemStack st = inv.getItem(i);
            if (st.isEmpty() || !ItemResource.of(st).equals(target)) continue;
            moved += depositFromPlayerSlot(player, i);
        }
        return moved;
    }

    ItemStack tryLeftClickExtract(Player player, int maxItems) {
        if (!(bin.getLevel() instanceof ServerLevel server)) return ItemStack.EMPTY;
        long now = server.getGameTime();
        Long prev = lastLeftClickExtractTick.get(player.getUUID());
        if (prev != null && now >= prev && now - prev < StorageBinBlockEntity.LEFT_CLICK_EXTRACT_COOLDOWN_TICKS) {
            return ItemStack.EMPTY;
        }
        ItemStack extracted = extractToPlayer(player, maxItems);
        if (!extracted.isEmpty()) {
            if (lastLeftClickExtractTick.size() >= 64) {
                lastLeftClickExtractTick.entrySet().removeIf(e -> now - e.getValue() >= StorageBinBlockEntity.LEFT_CLICK_EXTRACT_COOLDOWN_TICKS);
                if (lastLeftClickExtractTick.size() >= 64) lastLeftClickExtractTick.clear();
            }
            lastLeftClickExtractTick.put(player.getUUID(), now);
        }
        return extracted;
    }

    ItemStack extractToPlayer(Player player, int maxItems) {
        if (handTransferring || !(bin.getLevel() instanceof ServerLevel) || !bin.networkLive()
                || bin.storedCount() <= 0 || bin.storedItem().isEmpty() || maxItems <= 0
                || player.isSpectator() || !bin.canAccess(player)) {
            return ItemStack.EMPTY;
        }
        if (Transaction.getLifecycle() != Transaction.Lifecycle.NONE) return ItemStack.EMPTY;

        handTransferring = true;
        try {
            ItemResource res = bin.storedItem();
            int limit = Math.min(maxItems, res.toStack(1).getMaxStackSize());
            var invWrapper = VanillaContainerWrapper.of(player.getInventory());
            int moved;
            try (var tx = Transaction.openRoot()) {
                int avail;
                try (var sim = Transaction.open(tx)) {
                    avail = bin.extractInternal(res, limit, sim);
                }
                if (avail <= 0) return ItemStack.EMPTY;
                int accepted = invWrapper.insert(res, avail, tx);
                if (accepted <= 0) return ItemStack.EMPTY;
                int taken = bin.extractInternal(res, accepted, tx);
                if (taken != accepted) return ItemStack.EMPTY;
                tx.commit();
                moved = taken;
            }
            return res.toStack(moved);
        } finally {
            handTransferring = false;
        }
    }
}
