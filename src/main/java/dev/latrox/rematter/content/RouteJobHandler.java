package dev.latrox.rematter.content;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.MaterialProfile;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.network.RouteJobPayload;
import dev.latrox.rematter.research.ResearchData;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jspecify.annotations.Nullable;

/**
 * Server-authoritative dispatcher for Route Finder actions:
 * starts verified multi-step Terminal jobs, or atomically moves clean raw/natural feedstocks
 * from the player's inventory into connected Decomposer input slot(s) and queues the downstream job.
 */
public final class RouteJobHandler {
    private RouteJobHandler() {}

    private record ResolvedAnchor(
            ServerLevel level,
            BlockPos anchorPos,
            UUID owner,
            MachineMatterNetwork network) {}

    private record SlotPlacement(MachineBlockEntity decomposer, Item item, int count) {}

    public static void handle(ServerPlayer player, RouteJobPayload payload) {
        ResolvedAnchor resolved = resolveAnchor(player, payload.containerId());
        if (resolved == null) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.no_terminal"));
            return;
        }
        if (!resolved.network().ready()) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.network_not_ready"));
            return;
        }
        switch (payload.action()) {
            case START_NETWORK_JOB -> handleStartNetworkJob(player, resolved, payload);
            case FEED_AND_START_JOB -> handleFeedAndStartJob(player, resolved, payload);
            case FEED_UNLOCK_SAMPLE -> handleFeedUnlockSample(player, resolved, payload);
        }
    }

    private static void handleStartNetworkJob(ServerPlayer player, ResolvedAnchor resolved, RouteJobPayload payload) {
        ChemistryRegistry chemistry = ReMatter.chemistry();
        var ctx = TerminalJobCoordinator.buildNetworkContext(resolved.level(), resolved.owner(), player, resolved.network());
        var result = TerminalBatchPlanner.plan(
                chemistry, payload.targetKind(), payload.targetId(), payload.phase(), payload.batches(), ctx);
        if (!result.executable()) {
            player.sendOverlayMessage(statusMessage(result.status()));
            return;
        }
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

    private static void handleFeedAndStartJob(ServerPlayer player, ResolvedAnchor resolved, RouteJobPayload payload) {
        if (payload.feeds().isEmpty()) {
            handleStartNetworkJob(player, resolved, payload);
            return;
        }
        ChemistryRegistry chemistry = ReMatter.chemistry();
        var policy = chemistry.synthesisPolicy();
        Set<String> circular = circularSet(chemistry, payload.targetKind(), payload.targetId());

        // 1. Check complete server stock BEFORE pulling any inventory items from the player.
        var baseCtx = TerminalJobCoordinator.buildNetworkContext(resolved.level(), resolved.owner(), player, resolved.network());
        var basePlan = TerminalBatchPlanner.plan(
                chemistry, payload.targetKind(), payload.targetId(), payload.phase(), payload.batches(), baseCtx);
        if (basePlan.executable()) {
            // Complete server stock already satisfies the request; never consume unnecessary inventory items.
            int jobId = TerminalJobCoordinator.submit(
                    resolved.level(), resolved.anchorPos(), resolved.owner(), player.getUUID(),
                    payload.targetKind(), payload.targetId(), payload.phase(), payload.batches(), basePlan);
            if (jobId <= 0) {
                player.sendOverlayMessage(Component.translatable("message.rematter.route.job_limit"));
                return;
            }
            ModSounds.play(player.level(), player.blockPosition(), ModSounds.TERMINAL_ORDER);
            player.sendOverlayMessage(Component.translatable("message.rematter.route.job_started", jobId, payload.batches()));
            return;
        }
        if (basePlan.status() != TerminalBatchPlanner.Status.MISSING_INPUTS) {
            player.sendOverlayMessage(statusMessage(basePlan.status()));
            return;
        }
        Map<SubstanceKey, Long> remainingDeficit = new HashMap<>();
        for (var miss : basePlan.missingInputs()) {
            if (miss.missing() > 0L) remainingDeficit.merge(miss.key(), miss.missing(), Math::addExact);
        }

        // 2. Validate every feedstock entry and trim to only the minimal items actually needed to cover real deficit
        Map<String, Integer> requestedByItem = new LinkedHashMap<>();
        for (var entry : payload.feeds()) {
            requestedByItem.merge(entry.itemId(), entry.count(), Integer::sum);
        }

        Map<SubstanceKey, Long> addedMatter = new HashMap<>();
        List<Map.Entry<Item, Integer>> verifiedFeeds = new ArrayList<>();
        Inventory inv = player.getInventory();

        for (var entry : requestedByItem.entrySet()) {
            String itemId = entry.getKey();
            int count = entry.getValue();
            if (circular.contains(itemId)) {
                player.sendOverlayMessage(Component.translatable("message.rematter.route.circular_feed"));
                return;
            }
            Identifier key = Identifier.tryParse(itemId);
            if (key == null || !BuiltInRegistries.ITEM.containsKey(key)
                    || !SynthesisRoutePlanner.isFeedstockCandidate(policy, id -> true, itemId)) {
                player.sendOverlayMessage(Component.translatable("message.rematter.route.invalid_feed"));
                return;
            }
            MaterialProfile profile = chemistry.profile(itemId).orElse(null);
            if (profile == null || count < profile.itemCount()) {
                player.sendOverlayMessage(Component.translatable("message.rematter.route.invalid_feed"));
                return;
            }
            int requestedBatches = count / profile.itemCount();
            int neededBatches = 0;
            for (var m : profile.matter().entrySet()) {
                long def = remainingDeficit.getOrDefault(m.getKey(), 0L);
                if (def > 0L && m.getValue() > 0L) {
                    long reqForKey = (def + m.getValue() - 1L) / m.getValue();
                    neededBatches = (int) Math.max(neededBatches, Math.min(requestedBatches, reqForKey));
                }
            }
            if (neededBatches <= 0) continue;
            int exactItems = neededBatches * profile.itemCount();
            Item item = BuiltInRegistries.ITEM.getValue(key);
            int cleanOwned = countCleanItems(inv, item);
            if (cleanOwned < exactItems) {
                player.sendOverlayMessage(Component.translatable("message.rematter.route.missing_inventory"));
                return;
            }
            verifiedFeeds.add(Map.entry(item, exactItems));
            try {
                for (var m : profile.matter().entrySet()) {
                    long produced = Math.multiplyExact(m.getValue(), (long) neededBatches);
                    addedMatter.merge(m.getKey(), produced, Math::addExact);
                    long def = remainingDeficit.getOrDefault(m.getKey(), 0L);
                    if (def > 0L) {
                        if (produced >= def) remainingDeficit.remove(m.getKey());
                        else remainingDeficit.put(m.getKey(), def - produced);
                    }
                }
            } catch (ArithmeticException overflow) {
                player.sendOverlayMessage(Component.translatable("message.rematter.route.invalid_feed"));
                return;
            }
        }
        if (verifiedFeeds.isEmpty()) {
            player.sendOverlayMessage(statusMessage(basePlan.status()));
            return;
        }

        // 3. Plan downstream job against current network stock + matter expected from the needed fed items
        Map<SubstanceKey, Long> virtualStock = new HashMap<>(baseCtx.stock());
        try {
            addedMatter.forEach((k, v) -> virtualStock.merge(k, v, Math::addExact));
        } catch (ArithmeticException overflow) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.invalid_feed"));
            return;
        }
        var virtualCtx = new TerminalBatchPlanner.NetworkContext(
                virtualStock,
                baseCtx.onlineKinds(),
                baseCtx.maxFieldCoils(),
                baseCtx.maxPressureTier(),
                baseCtx.dimensionId(),
                baseCtx.environmentWorkers(),
                baseCtx.allowsSynthesis(),
                baseCtx.knowsSubstance(),
                baseCtx.hasAdvancement(),
                baseCtx.transmutationWorkers(),
                baseCtx.chemicalWorkers());
        var plan = TerminalBatchPlanner.plan(
                chemistry, payload.targetKind(), payload.targetId(), payload.phase(), payload.batches(), virtualCtx);
        if (!plan.executable()) {
            player.sendOverlayMessage(statusMessage(plan.status()));
            return;
        }

        // 3. Plan exact Decomposer slot placements BEFORE removing any item from player inventory
        List<MachineBlockEntity> decomposers = availableDecomposers(resolved.network(), player);
        List<SlotPlacement> placements = planDecomposerPlacements(decomposers, verifiedFeeds);
        if (placements == null) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.no_decomposer"));
            return;
        }

        // 4. Commit job first (checks owner job limit), then atomically transfer inventory -> Decomposer(s)
        int jobId = TerminalJobCoordinator.submit(
                resolved.level(), resolved.anchorPos(), resolved.owner(), player.getUUID(),
                payload.targetKind(), payload.targetId(), payload.phase(), payload.batches(), plan);
        if (jobId <= 0) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.job_limit"));
            return;
        }

        for (var feed : verifiedFeeds) {
            consumeCleanItems(inv, feed.getKey(), feed.getValue());
        }
        for (var p : placements) {
            insertIntoInputSlot(p.decomposer(), p.item(), p.count());
        }
        player.inventoryMenu.broadcastChanges();
        ModSounds.play(player.level(), player.blockPosition(), ModSounds.TERMINAL_ORDER);
        int totalFed = verifiedFeeds.stream().mapToInt(Map.Entry::getValue).sum();
        player.sendOverlayMessage(Component.translatable("message.rematter.route.fed_and_started", totalFed, jobId, payload.batches()));
    }

    private static void handleFeedUnlockSample(ServerPlayer player, ResolvedAnchor resolved, RouteJobPayload payload) {
        if (payload.feeds().isEmpty()) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.invalid_feed"));
            return;
        }
        var feed = payload.feeds().getFirst();
        ChemistryRegistry chemistry = ReMatter.chemistry();
        Identifier key = Identifier.tryParse(feed.itemId());
        if (key == null || !BuiltInRegistries.ITEM.containsKey(key)
                || !SynthesisRoutePlanner.isFeedstockCandidate(chemistry.synthesisPolicy(), id -> true, feed.itemId())) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.invalid_feed"));
            return;
        }
        MaterialProfile profile = chemistry.profile(feed.itemId()).orElse(null);
        if (profile == null) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.invalid_feed"));
            return;
        }
        Item item = BuiltInRegistries.ITEM.getValue(key);
        int count = profile.itemCount();
        Inventory inv = player.getInventory();
        if (countCleanItems(inv, item) < count) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.missing_inventory"));
            return;
        }
        List<MachineBlockEntity> decomposers = availableDecomposers(resolved.network(), player);
        List<SlotPlacement> placements = planDecomposerPlacements(decomposers, List.of(Map.entry(item, count)));
        if (placements == null) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.no_decomposer"));
            return;
        }
        consumeCleanItems(inv, item, count);
        for (var p : placements) {
            insertIntoInputSlot(p.decomposer(), p.item(), p.count());
        }
        player.inventoryMenu.broadcastChanges();
        ModSounds.play(player.level(), player.blockPosition(), ModSounds.TERMINAL_ORDER);
        player.sendOverlayMessage(Component.translatable("message.rematter.route.fed_sample",
                count, item.getName(new ItemStack(item))));
    }

    private static @Nullable ResolvedAnchor resolveAnchor(ServerPlayer player, int containerId) {
        if (containerId >= 0 && player.containerMenu instanceof MachineMenu menu
                && menu.containerId == containerId && menu.stillValid(player)) {
            var active = menu.activeTerminalAnchor();
            if (active != null && TerminalNetwork.isValidAnchor(active, player)) {
                BlockEntity be = switch (active) {
                    case TerminalAnchor.Wired w -> w.terminal();
                    case TerminalAnchor.Wireless w -> w.accessPoint();
                };
                if (be.getLevel() instanceof ServerLevel sl && active.owner() != null
                        && sl.mayInteract(player, be.getBlockPos())) {
                    return new ResolvedAnchor(sl, be.getBlockPos(), active.owner(), active.matterNetwork(true));
                }
            }
            // Also support opening from Synthesizer / Analyzer / Drive connected to a network with an accessible Terminal
            MachineBlockEntity machine = menu.machine();
            if (machine != null && machine.canAccess(player) && machine.getLevel() instanceof ServerLevel sl
                    && sl.mayInteract(player, machine.getBlockPos())) {
                MachineMatterNetwork net = machine.matterNetwork(true);
                if (net.ready()) {
                    for (MachineBlockEntity member : net.machines()) {
                        if (member.kind() == MachineKind.TERMINAL && member.canAccess(player)
                                && member.networkOwner() != null && member.getLevel() instanceof ServerLevel termLevel
                                && termLevel.mayInteract(player, member.getBlockPos())) {
                            return new ResolvedAnchor(termLevel, member.getBlockPos(), member.networkOwner(), net);
                        }
                    }
                }
            }
        }
        // Fallback: carried or Curios-equipped Wireless Matter Terminal in range
        var wireless = WirelessMatterTerminalItem.prepareHotkeyOpen(player);
        if (wireless != null && TerminalNetwork.isValidAnchor(wireless, player)) {
            var ap = wireless.accessPoint();
            if (ap.getLevel() instanceof ServerLevel sl && wireless.owner() != null
                    && sl.mayInteract(player, ap.getBlockPos())) {
                return new ResolvedAnchor(sl, ap.getBlockPos(), wireless.owner(), wireless.matterNetwork(true));
            }
        }
        return null;
    }

    private static List<MachineBlockEntity> availableDecomposers(MachineMatterNetwork network, ServerPlayer player) {
        List<MachineBlockEntity> list = new ArrayList<>();
        for (MachineBlockEntity worker : network.workers()) {
            if (!worker.kind().decomposition()) continue;
            if (!worker.canAccess(player)) continue;
            if (!(worker.getLevel() instanceof ServerLevel workerLevel)
                    || !workerLevel.mayInteract(player, worker.getBlockPos())) continue;
            if (worker.networkJobs() || !worker.industrialStructureReady() || !worker.redstoneAllowsWork()) continue;
            if (!worker.runState().running()) continue;
            list.add(worker);
        }
        // Prefer Industrial Decomposers first, then empty input slots
        list.sort((a, b) -> {
            int ind = Boolean.compare(b.kind() == MachineKind.INDUSTRIAL_DECOMPOSER, a.kind() == MachineKind.INDUSTRIAL_DECOMPOSER);
            if (ind != 0) return ind;
            return Boolean.compare(!a.getItem(0).isEmpty(), !b.getItem(0).isEmpty());
        });
        return list;
    }

    private static @Nullable List<SlotPlacement> planDecomposerPlacements(
            List<MachineBlockEntity> decomposers,
            List<Map.Entry<Item, Integer>> feeds) {
        if (decomposers.isEmpty()) return null;
        // Track simulated slot 0 state per decomposer so multiple feedstocks never collide
        Map<MachineBlockEntity, ItemStack> simSlot = new HashMap<>();
        for (MachineBlockEntity d : decomposers) {
            simSlot.put(d, d.getItem(0).copy());
        }
        List<SlotPlacement> placements = new ArrayList<>();
        for (var feed : feeds) {
            Item item = feed.getKey();
            int remaining = feed.getValue();
            ItemStack probe = new ItemStack(item, 1);
            int maxStack = probe.getMaxStackSize();
            for (MachineBlockEntity d : decomposers) {
                if (remaining <= 0) break;
                if (!d.canPlaceItem(0, probe)) continue;
                ItemStack current = simSlot.get(d);
                if (current.isEmpty()) {
                    int fit = Math.min(remaining, Math.min(maxStack, d.getMaxStackSize()));
                    if (fit > 0) {
                        simSlot.put(d, new ItemStack(item, fit));
                        placements.add(new SlotPlacement(d, item, fit));
                        remaining -= fit;
                    }
                } else if (ItemStack.isSameItemSameComponents(current, probe)) {
                    int cap = Math.min(maxStack, d.getMaxStackSize());
                    int fit = Math.min(remaining, Math.max(0, cap - current.getCount()));
                    if (fit > 0) {
                        current.grow(fit);
                        placements.add(new SlotPlacement(d, item, fit));
                        remaining -= fit;
                    }
                }
            }
            if (remaining > 0) return null;
        }
        return placements;
    }

    private static void insertIntoInputSlot(MachineBlockEntity decomposer, Item item, int count) {
        ItemStack existing = decomposer.getItem(0);
        if (existing.isEmpty()) {
            decomposer.setItem(0, new ItemStack(item, count));
        } else {
            existing.grow(count);
            decomposer.setItem(0, existing);
        }
        decomposer.setChanged();
    }

    private static int countCleanItems(Inventory inv, Item item) {
        int total = 0;
        int limit = Math.min(Inventory.INVENTORY_SIZE, inv.getContainerSize());
        for (int i = 0; i < limit; i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty() && st.is(item) && isCleanFeedStack(st)) {
                total += st.getCount();
            }
        }
        return total;
    }

    private static void consumeCleanItems(Inventory inv, Item item, int count) {
        int rem = count;
        int limit = Math.min(Inventory.INVENTORY_SIZE, inv.getContainerSize());
        for (int i = 0; i < limit && rem > 0; i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty() && st.is(item) && isCleanFeedStack(st)) {
                int take = Math.min(rem, st.getCount());
                st.shrink(take);
                if (st.isEmpty()) inv.setItem(i, ItemStack.EMPTY);
                rem -= take;
            }
        }
        inv.setChanged();
    }

    /** Only untouched, un-enchanted, undamaged stacks without custom data are eligible for automated route feeding. */
    public static boolean isCleanFeedStack(ItemStack stack) {
        return !stack.isEmpty() && stack.isComponentsPatchEmpty() && !stack.isDamaged();
    }

    private static Set<String> circularSet(ChemistryRegistry chemistry, TerminalBatchPlanner.TargetKind kind, String targetId) {
        Set<String> set = new HashSet<>();
        if (kind != TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM || targetId.isEmpty()) return set;
        set.add(targetId);
        String canonical = chemistry.synthesisPolicy().canonicalTarget(targetId);
        set.add(canonical);
        ResearchData.current().forItem(targetId).ifPresent(f -> set.addAll(f.items()));
        ResearchData.current().forItem(canonical).ifPresent(f -> set.addAll(f.items()));
        chemistry.profile(targetId).ifPresent(targetProfile -> {
            for (MaterialProfile p : chemistry.profiles()) {
                if (SynthesisRoutePlanner.isExactMultiple(p.matter(), targetProfile.matter())) {
                    set.add(p.itemId());
                }
            }
        });
        return set;
    }

    private static Component statusMessage(TerminalBatchPlanner.Status status) {
        return switch (status) {
            case REQUIRES_OPEN_AIR -> Component.translatable("status.rematter.requires_open_air");
            case REQUIRES_CATALYST -> Component.translatable("status.rematter.requires_catalyst");
            case REQUIRES_PROBE_TARGET -> Component.translatable("status.rematter.requires_probe_target");
            default -> Component.translatable("screen.rematter.terminal.request.status." + status.name().toLowerCase(Locale.ROOT));
        };
    }
}
