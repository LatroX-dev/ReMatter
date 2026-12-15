package dev.latrox.rematter.content;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.MaterialProfile;
import dev.latrox.rematter.content.RouteFeedPlacement.FeedRequest;
import dev.latrox.rematter.content.RouteFeedPlacement.PlannedFeeds;
import dev.latrox.rematter.content.RouteFeedSelection.ResolvedFeedPlan;
import dev.latrox.rematter.content.RouteJobValidation.ResolvedAnchor;
import dev.latrox.rematter.content.RouteJobValidation.SubstanceGoal;
import dev.latrox.rematter.content.RouteJobValidation.ValidFeed;
import dev.latrox.rematter.network.RouteJobPayload;
import java.util.List;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * Dispatches Route Finder actions after verifying terminal access on the server.
 * Inventory-backed requests commit their item transfers before the downstream job starts.
 */
public final class RouteJobHandler {
    private RouteJobHandler() {}

    public static void handle(ServerPlayer player, RouteJobPayload payload) {
        handle(player, payload, ReMatter.chemistry());
    }

    static void handle(ServerPlayer player, RouteJobPayload payload, ChemistryRegistry chemistry) {
        ResolvedAnchor resolved = RouteJobValidation.resolveAnchor(player, payload.containerId());
        if (resolved == null) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.no_terminal"));
            return;
        }
        if (!resolved.network().ready()) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.network_not_ready"));
            return;
        }
        switch (payload.action()) {
            case START_NETWORK_JOB -> handleStartNetworkJob(player, resolved, payload, chemistry);
            case FEED_AND_START_JOB -> handleFeedAndStartJob(player, resolved, payload, chemistry);
            case FEED_UNLOCK_SAMPLE -> handleFeedUnlockSample(player, resolved, payload, chemistry);
        }
    }

    private static void handleStartNetworkJob(
            ServerPlayer player, ResolvedAnchor resolved, RouteJobPayload payload, ChemistryRegistry chemistry) {
        var ctx = TerminalJobCoordinator.buildNetworkContext(resolved.level(), resolved.owner(), player, resolved.network());
        TerminalBatchPlanner.PlanResult result;
        if (payload.targetKind() == TerminalBatchPlanner.TargetKind.SUBSTANCE) {
            SubstanceGoal goal = RouteJobValidation.substanceGoal(player, payload, chemistry, ctx);
            if (goal == null) return;
            result = TerminalBatchPlanner.planSubstanceUnits(chemistry, goal.key(), goal.deficit(), ctx);
        } else {
            result = TerminalBatchPlanner.plan(
                    chemistry, payload.targetKind(), payload.targetId(), payload.phase(), payload.batches(), ctx);
        }
        if (!result.executable()) {
            player.sendOverlayMessage(RouteJobValidation.statusMessage(result.status()));
            return;
        }
        RouteJobCommit.submit(player, resolved, payload, result);
    }

    private static void handleFeedAndStartJob(
            ServerPlayer player, ResolvedAnchor resolved, RouteJobPayload payload, ChemistryRegistry chemistry) {
        if (payload.feeds().isEmpty()) {
            handleStartNetworkJob(player, resolved, payload, chemistry);
            return;
        }

        // Check complete server stock before pulling any inventory items from the player.
        var baseCtx = TerminalJobCoordinator.buildNetworkContext(resolved.level(), resolved.owner(), player, resolved.network());
        if (payload.targetKind() == TerminalBatchPlanner.TargetKind.SUBSTANCE) {
            SubstanceRouteJob.handle(player, resolved, payload, chemistry, baseCtx);
            return;
        }
        var basePlan = TerminalBatchPlanner.plan(
                chemistry, payload.targetKind(), payload.targetId(), payload.phase(), payload.batches(), baseCtx);
        if (basePlan.executable()) {
            // Complete server stock already satisfies the request; never consume unnecessary inventory items.
            RouteJobCommit.submit(player, resolved, payload, basePlan);
            return;
        }
        if (basePlan.status() == TerminalBatchPlanner.Status.FORBIDDEN_TARGET
                || basePlan.status() == TerminalBatchPlanner.Status.REQUIRES_PRESSURE
                || (basePlan.status() == TerminalBatchPlanner.Status.REQUIRES_RESEARCH
                        && !baseCtx.allowsSynthesis().test(payload.targetId()))) {
            player.sendOverlayMessage(RouteJobValidation.statusMessage(basePlan.status()));
            return;
        }
        // Validate every offered feed before selecting the minimal executable batch vector.
        List<ValidFeed> validFeeds = RouteJobValidation.validateFeeds(player, payload, chemistry);
        if (validFeeds == null) return;

        int[] availBatches = new int[validFeeds.size()];
        for (int i = 0; i < validFeeds.size(); i++) {
            ValidFeed vf = validFeeds.get(i);
            availBatches[i] = vf.requestedCount() / vf.profile().itemCount();
        }
        Inventory inv = player.getInventory();
        List<MachineBlockEntity> decomposers = RouteJobValidation.availableDecomposers(resolved.network(), player);
        ResolvedFeedPlan resolvedPlan;
        try {
            resolvedPlan = RouteFeedSelection.selectExecutable(
                    baseCtx.stock(),
                    validFeeds,
                    new int[validFeeds.size()],
                    availBatches,
                    stock -> TerminalBatchPlanner.plan(
                            chemistry, payload.targetKind(), payload.targetId(), payload.phase(), payload.batches(),
                            RouteFeedSelection.withStock(baseCtx, stock)),
                    inv, decomposers, chemistry);
        } catch (ArithmeticException overflow) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.invalid_feed"));
            return;
        }

        // Require an executable downstream job backed by owned, placeable feeds.
        var plan = resolvedPlan.plan();
        PlannedFeeds planned = resolvedPlan.plannedFeeds();
        if (planned == null || plan == null || !plan.executable()) {
            if (resolvedPlan.failureMessageKey() != null) {
                player.sendOverlayMessage(Component.translatable(resolvedPlan.failureMessageKey()));
            } else {
                player.sendOverlayMessage(RouteJobValidation.statusMessage(plan != null ? plan.status() : basePlan.status()));
            }
            return;
        }
        RouteJobCommit.feedAndStart(player, resolved, payload, inv, plan, planned, chemistry);
    }

    private static void handleFeedUnlockSample(
            ServerPlayer player, ResolvedAnchor resolved, RouteJobPayload payload, ChemistryRegistry chemistry) {
        if (payload.feeds().isEmpty()) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.invalid_feed"));
            return;
        }
        var feed = payload.feeds().getFirst();
        Identifier key = Identifier.tryParse(feed.itemId());
        if (key == null || !BuiltInRegistries.ITEM.containsKey(key)
                || !SynthesisRoutePlanner.isFeedstockCandidate(chemistry.synthesisPolicy(), id -> true, feed.itemId())) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.invalid_feed"));
            return;
        }
        MaterialProfile profile = chemistry.profile(feed.itemId()).orElse(null);
        if (profile == null || feed.count() != profile.itemCount()) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.invalid_feed"));
            return;
        }
        Item item = BuiltInRegistries.ITEM.getValue(key);
        int count = profile.itemCount();
        Inventory inv = player.getInventory();
        if (!RouteFeedPlacement.hasUsableFeedInventory(inv, item, count, count, chemistry)) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.missing_inventory"));
            return;
        }
        List<MachineBlockEntity> decomposers = RouteJobValidation.availableDecomposers(resolved.network(), player);
        PlannedFeeds planned = RouteFeedPlacement.plan(inv, decomposers, List.of(new FeedRequest(item, count, count)), chemistry);
        if (planned == null) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.no_decomposer"));
            return;
        }
        if (!RouteJobCommit.transferWithoutJob(player, inv, planned, chemistry)) return;
        ModSounds.play(player.level(), player.blockPosition(), ModSounds.TERMINAL_ORDER);
        player.sendOverlayMessage(Component.translatable("message.rematter.route.fed_sample",
                count, item.getName(new ItemStack(item))));
    }

    /** Only untouched or passive-metadata-only, un-enchanted, undamaged stacks are eligible for automated route feeding. */
    public static boolean isCleanFeedStack(ItemStack stack) {
        return isCleanFeedStack(stack, ReMatter.chemistry());
    }

    public static boolean isCleanFeedStack(ItemStack stack, ChemistryRegistry chemistry) {
        return RouteJobValidation.isCleanFeedStack(stack, chemistry);
    }
}
