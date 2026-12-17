package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.content.RouteFeedPlacement.FeedStack;
import dev.latrox.rematter.content.RouteFeedPlacement.PlannedFeeds;
import dev.latrox.rematter.content.RouteFeedPlacement.SlotPlacement;
import dev.latrox.rematter.content.RouteJobValidation.ResolvedAnchor;
import dev.latrox.rematter.network.RouteJobPayload;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.transfer.item.ItemResource;
import org.jspecify.annotations.Nullable;

/** The commit boundary for terminal job reservations, atomic item movement, rollback and notification. */
final class RouteJobCommit {
    private RouteJobCommit() {}

    private record SlotRemoval(int slot, ItemResource resource, int count) {}

    static void submit(ServerPlayer player, ResolvedAnchor resolved, RouteJobPayload payload,
                       TerminalBatchPlanner.PlanResult result) {
        int jobId = TerminalJobCoordinator.submit(
                resolved.level(), resolved.anchorPos(), resolved.owner(), player.getUUID(),
                payload.targetKind(), payload.targetId(), payload.phase(), payload.batches(), result);
        if (jobId <= 0) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.job_limit"));
            return;
        }
        ModSounds.play(player.level(), player.blockPosition(), ModSounds.TERMINAL_ORDER);
        player.sendOverlayMessage(Component.translatable("message.rematter.route.job_started", jobId, payload.batches()));
    }

    /** Reserve capacity before moving items. Abort silently if the live slot checks fail. */
    static void feedAndStart(
            ServerPlayer player,
            ResolvedAnchor resolved,
            RouteJobPayload payload,
            Inventory inv,
            TerminalBatchPlanner.PlanResult plan,
            PlannedFeeds planned,
            ChemistryRegistry chemistry) {
        TerminalJobCoordinator.ActiveJob reserved = TerminalJobCoordinator.reserveJob(
                resolved.level(), resolved.anchorPos(), resolved.owner(), player.getUUID(),
                payload.targetKind(), payload.targetId(), payload.phase(), payload.batches(), plan);
        if (reserved == null) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.job_limit"));
            return;
        }

        List<MachineBlockEntity> touchedDecomposers = null;
        boolean committed = false;
        try {
            touchedDecomposers = applyAtomicFeedTransferSilent(
                    player, inv, planned.feeds(), planned.placements(), chemistry);
            if (touchedDecomposers == null) {
                player.sendOverlayMessage(Component.translatable("message.rematter.route.no_decomposer"));
                return;
            }
            committed = true;
        } finally {
            if (!committed) {
                TerminalJobCoordinator.abortReservedJob(reserved);
            }
        }
        notifyTransfer(player, inv, touchedDecomposers);
        TerminalJobCoordinator.activateJob(reserved);
        ModSounds.play(player.level(), player.blockPosition(), ModSounds.TERMINAL_ORDER);
        int totalFed = planned.totalItems();
        player.sendOverlayMessage(Component.translatable("message.rematter.route.fed_and_started", totalFed, reserved.jobId, payload.batches()));
    }

    static boolean transferWithoutJob(ServerPlayer player, Inventory inv, PlannedFeeds planned, ChemistryRegistry chemistry) {
        List<MachineBlockEntity> touchedDecomposers = applyAtomicFeedTransferSilent(
                player, inv, planned.feeds(), planned.placements(), chemistry);
        if (touchedDecomposers == null) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.no_decomposer"));
            return false;
        }
        notifyTransfer(player, inv, touchedDecomposers);
        return true;
    }

    private static void notifyTransfer(ServerPlayer player, Inventory inv, List<MachineBlockEntity> touchedDecomposers) {
        inv.setChanged();
        for (MachineBlockEntity d : touchedDecomposers) {
            d.setChanged();
        }
        player.inventoryMenu.broadcastChanges();
    }

    /**
     * Re-verifies every source inventory slot and every target Decomposer slot atomically right before mutation,
     * applies all removals and silent slot-0 insertions together, and rolls back completely on any mismatch.
     * Emits zero neighbor or advancement callbacks; the caller notifies after this returns non-null.
     */
    private static @Nullable List<MachineBlockEntity> applyAtomicFeedTransferSilent(
            ServerPlayer player,
            Inventory inv,
            List<FeedStack> feeds,
            List<SlotPlacement> placements,
            ChemistryRegistry chemistry) {
        if (feeds.isEmpty() || placements.isEmpty()) return null;

        // 1. Confirm conservation of quantities per exact ItemResource between feeds and placements.
        Map<ItemResource, Integer> expectedRemove = new LinkedHashMap<>();
        for (FeedStack feed : feeds) {
            if (feed.count() <= 0) return null;
            expectedRemove.merge(feed.resource(), feed.count(), Integer::sum);
        }
        Map<ItemResource, Integer> expectedPlace = new LinkedHashMap<>();
        for (SlotPlacement p : placements) {
            if (p.count() <= 0) return null;
            expectedPlace.merge(p.resource(), p.count(), Integer::sum);
        }
        if (!expectedRemove.equals(expectedPlace)) return null;

        // 2. Plan exact source inventory slot removals against live inventory.
        List<SlotRemoval> removals = new ArrayList<>();
        int invLimit = Math.min(Inventory.INVENTORY_SIZE, inv.getContainerSize());
        Map<Integer, Integer> reservedFromSlot = new HashMap<>();
        for (var entry : expectedRemove.entrySet()) {
            ItemResource resource = entry.getKey();
            int rem = entry.getValue();
            for (int slot = 0; slot < invLimit && rem > 0; slot++) {
                ItemStack st = inv.getItem(slot);
                if (st.isEmpty() || !RouteJobValidation.isCleanFeedStack(st, chemistry) || !ItemResource.of(st).equals(resource)) continue;
                int alreadyTaken = reservedFromSlot.getOrDefault(slot, 0);
                int available = st.getCount() - alreadyTaken;
                if (available <= 0) continue;
                int take = Math.min(rem, available);
                removals.add(new SlotRemoval(slot, resource, take));
                reservedFromSlot.put(slot, alreadyTaken + take);
                rem -= take;
            }
            if (rem != 0) return null;
        }

        // 3. Re-verify every target Decomposer's live permissions, component match, and cumulative capacity.
        Map<MachineBlockEntity, ItemStack> simTarget = new LinkedHashMap<>();
        for (SlotPlacement p : placements) {
            MachineBlockEntity d = p.decomposer();
            if (d.isRemoved() || !(d.getLevel() instanceof ServerLevel workerLevel)
                    || !d.kind().decomposition() || !d.canAccess(player)
                    || !workerLevel.mayInteract(player, d.getBlockPos())
                    || d.networkControlled() || !d.industrialStructureReady()
                    || !d.redstoneAllowsWork() || !d.runState().running()) {
                return null;
            }
            ItemStack probe = p.resource().toStack(1);
            if (!d.canPlaceItem(0, probe)) return null;
            ItemStack cur = simTarget.computeIfAbsent(d, be -> be.getItem(0).copy());
            int cap = Math.min(probe.getMaxStackSize(), d.getMaxStackSize());
            if (cur.isEmpty()) {
                if (p.count() > cap) return null;
                simTarget.put(d, p.resource().toStack(p.count()));
            } else {
                if (!ItemStack.isSameItemSameComponents(cur, probe) || p.count() > cap - cur.getCount()) {
                    return null;
                }
                cur.grow(p.count());
            }
        }

        // 4. Snapshot prior states, then mutate inventory and Decomposer slots silently with full rollback protection.
        Map<Integer, ItemStack> priorInv = new LinkedHashMap<>();
        for (SlotRemoval r : removals) {
            priorInv.computeIfAbsent(r.slot(), s -> inv.getItem(s).copy());
        }
        Map<MachineBlockEntity, ItemStack> priorDecomposers = new LinkedHashMap<>();
        for (MachineBlockEntity d : simTarget.keySet()) {
            priorDecomposers.put(d, d.getItem(0).copy());
        }

        try {
            for (SlotRemoval r : removals) {
                ItemStack st = inv.getItem(r.slot());
                if (st.isEmpty() || !ItemResource.of(st).equals(r.resource()) || st.getCount() < r.count()) {
                    rollbackSilentTransfer(inv, priorInv, priorDecomposers);
                    return null;
                }
                st.shrink(r.count());
                if (st.isEmpty()) inv.setItem(r.slot(), ItemStack.EMPTY);
            }
            for (SlotPlacement p : placements) {
                if (!p.decomposer().applyRouteFeedSilent(p.resource(), p.count())) {
                    rollbackSilentTransfer(inv, priorInv, priorDecomposers);
                    return null;
                }
            }
            return List.copyOf(priorDecomposers.keySet());
        } catch (RuntimeException error) {
            rollbackSilentTransfer(inv, priorInv, priorDecomposers);
            throw error;
        }
    }

    private static void rollbackSilentTransfer(
            Inventory inv,
            Map<Integer, ItemStack> priorInv,
            Map<MachineBlockEntity, ItemStack> priorDecomposers) {
        for (var entry : priorInv.entrySet()) {
            inv.setItem(entry.getKey(), entry.getValue().copy());
        }
        for (var entry : priorDecomposers.entrySet()) {
            entry.getKey().restoreRouteFeedSlotSilent(entry.getValue());
        }
    }
}
