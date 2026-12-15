package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.DirectSubstanceFeeds.DirectSubstanceSelection;
import dev.latrox.rematter.content.RouteFeedPlacement.PlannedFeeds;
import dev.latrox.rematter.content.RouteJobValidation.ResolvedAnchor;
import dev.latrox.rematter.content.RouteJobValidation.SubstanceGoal;
import dev.latrox.rematter.content.RouteJobValidation.ValidFeed;
import dev.latrox.rematter.network.RouteJobPayload;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;

/** Chooses between direct, indirect and mixed production before committing a substance request. */
final class SubstanceRouteJob {
    private SubstanceRouteJob() {}

    /**
     * Handles Route Finder inventory-to-Decomposer feeding for a {@link TerminalBatchPlanner.TargetKind#SUBSTANCE} goal.
     * Matches {@link SynthesisRoutePlanner#plan}'s 1,000 u per quantity unit, supports direct decomposition when feedstocks
     * cover the full deficit without requiring chemical-process machines, and falls back to authoritative process-chain
     * planning (e.g. Dirt -> Soil -> Silica -> Silicon) when feedstocks supply downstream chemical inputs.
     */
    static void handle(
            ServerPlayer player,
            ResolvedAnchor resolved,
            RouteJobPayload payload,
            ChemistryRegistry chemistry,
            TerminalBatchPlanner.NetworkContext baseCtx) {
        SubstanceGoal goal = RouteJobValidation.substanceGoal(player, payload, chemistry, baseCtx);
        if (goal == null) return;
        SubstanceKey targetKey = goal.key();
        long directDeficit = goal.deficit();
        List<ValidFeed> validFeeds = RouteJobValidation.validateFeeds(player, payload, chemistry);
        if (validFeeds == null) return;

        Inventory inv = player.getInventory();
        List<MachineBlockEntity> decomposers = RouteJobValidation.availableDecomposers(resolved.network(), player);

        // Avoid reserving a downstream job when decomposition alone supplies the entire deficit.
        DirectSubstanceSelection direct;
        try {
            direct = DirectSubstanceFeeds.select(directDeficit, targetKey, validFeeds, inv, decomposers, chemistry);
        } catch (ArithmeticException overflow) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.invalid_feed"));
            return;
        }
        if (direct.plannedFeeds() != null) {
            PlannedFeeds planned = direct.plannedFeeds();
            if (!RouteJobCommit.transferWithoutJob(player, inv, planned, chemistry)) return;
            dev.latrox.rematter.guide.GuidanceProgress.award(
                    resolved.level(), player.getUUID(), dev.latrox.rematter.guide.GuidanceEvent.ROUTE_PLANNER);
            ModSounds.play(player.level(), player.blockPosition(), ModSounds.TERMINAL_ORDER);
            int totalFed = planned.totalItems();
            player.sendOverlayMessage(Component.translatable("message.rematter.route.fed_substance",
                    totalFed, targetKey.id().toString()));
            return;
        }

        var search = new MixedSubstanceFeeds(chemistry, baseCtx, goal, validFeeds, inv, decomposers);
        switch (search.select(direct)) {
            case MixedSubstanceFeeds.Failure(var message) -> player.sendOverlayMessage(message);
            case MixedSubstanceFeeds.Ready(var plan, var feeds) -> {
                if (feeds == null) RouteJobCommit.submit(player, resolved, payload, plan);
                else RouteJobCommit.feedAndStart(player, resolved, payload, inv, plan, feeds, chemistry);
            }
        }
    }
}
