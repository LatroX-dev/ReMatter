package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.MaterialProfile;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.planning.ProductionIndex;
import dev.latrox.rematter.network.RouteJobPayload;
import dev.latrox.rematter.research.ResearchData;
import java.util.ArrayList;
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
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jspecify.annotations.Nullable;

/** Server-side checks for route access, research, input eligibility and circular feedstocks. */
final class RouteJobValidation {
    private RouteJobValidation() {}

    record ResolvedAnchor(
            ServerLevel level,
            BlockPos anchorPos,
            UUID owner,
            MachineMatterNetwork network) {}

    record ValidFeed(String itemId, Item item, MaterialProfile profile, int requestedCount) {}

    static @Nullable ResolvedAnchor resolveAnchor(ServerPlayer player, int containerId) {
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

    static List<MachineBlockEntity> availableDecomposers(MachineMatterNetwork network, ServerPlayer player) {
        List<MachineBlockEntity> list = new ArrayList<>();
        for (MachineBlockEntity worker : network.workers()) {
            if (!worker.kind().decomposition()) continue;
            if (!worker.canAccess(player)) continue;
            if (!(worker.getLevel() instanceof ServerLevel workerLevel)
                    || !workerLevel.mayInteract(player, worker.getBlockPos())) continue;
            if (worker.networkControlled() || !worker.industrialStructureReady() || !worker.redstoneAllowsWork()) continue;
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

    static boolean isCleanFeedStack(ItemStack stack, ChemistryRegistry chemistry) {
        return PassiveItemComponents.hasOnlyPassiveComponents(stack, chemistry)
                && !stack.isDamaged() && !PassiveItemComponents.hasEnchantmentState(stack);
    }

    /** Returns the still-missing quantity only after checking research and existing server stock. */
    record SubstanceGoal(SubstanceKey key, long deficit) {}

    static @Nullable SubstanceGoal substanceGoal(ServerPlayer player, RouteJobPayload payload,
            ChemistryRegistry chemistry, TerminalBatchPlanner.NetworkContext baseCtx) {
        SubstanceKey targetKey = resolveSubstanceTarget(chemistry, payload.targetId(), payload.phase());
        if (targetKey == null) {
            player.sendOverlayMessage(statusMessage(TerminalBatchPlanner.Status.FORBIDDEN_TARGET));
            return null;
        }
        if (!baseCtx.knowsSubstance().test(targetKey)) {
            player.sendOverlayMessage(statusMessage(TerminalBatchPlanner.Status.REQUIRES_RESEARCH));
            return null;
        }
        long requiredUnits;
        try {
            requiredUnits = Math.multiplyExact(1_000L, (long) payload.batches());
        } catch (ArithmeticException overflow) {
            player.sendOverlayMessage(statusMessage(TerminalBatchPlanner.Status.BATCH_LIMIT_EXCEEDED));
            return null;
        }
        long haveUnits = baseCtx.stock().getOrDefault(targetKey, 0L);
        if (haveUnits >= requiredUnits) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.already_stocked", targetKey.id().toString()));
            return null;
        }
        return new SubstanceGoal(targetKey, requiredUnits - haveUnits);
    }

    private static @Nullable SubstanceKey resolveSubstanceTarget(
            ChemistryRegistry chemistry, String targetId, String phaseText) {
        SubstanceKey targetKey;
        try {
            var phase = dev.latrox.rematter.chemistry.Phase.valueOf(phaseText.toUpperCase(Locale.ROOT));
            targetKey = new SubstanceKey(dev.latrox.rematter.chemistry.SubstanceId.parse(targetId), phase);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
        if (dev.latrox.rematter.chemistry.ReservedSubstances.reserved(targetKey) || !chemistry.isKnown(targetKey)) {
            return null;
        }
        return targetKey;
    }

    /** Combine duplicate entries before checking batch sizes. Every submitted feed must be eligible. */
    static @Nullable List<ValidFeed> validateFeeds(
            ServerPlayer player, RouteJobPayload payload, ChemistryRegistry chemistry) {
        var policy = chemistry.synthesisPolicy();
        Set<String> circular = circularSet(chemistry, payload.targetKind(), payload.targetId());
        Map<String, Integer> requestedByItem = new LinkedHashMap<>();
        for (var entry : payload.feeds()) {
            requestedByItem.merge(entry.itemId(), entry.count(), Integer::sum);
        }
        List<ValidFeed> validFeeds = new ArrayList<>(requestedByItem.size());
        for (var entry : requestedByItem.entrySet()) {
            String itemId = entry.getKey();
            int count = entry.getValue();
            if (circular.contains(itemId)) {
                player.sendOverlayMessage(Component.translatable("message.rematter.route.circular_feed"));
                return null;
            }
            Identifier key = Identifier.tryParse(itemId);
            if (key == null || !BuiltInRegistries.ITEM.containsKey(key)
                    || !SynthesisRoutePlanner.isFeedstockCandidate(policy, id -> true, itemId)) {
                player.sendOverlayMessage(Component.translatable("message.rematter.route.invalid_feed"));
                return null;
            }
            MaterialProfile profile = chemistry.profile(itemId).orElse(null);
            if (profile == null || count < profile.itemCount()) {
                player.sendOverlayMessage(Component.translatable("message.rematter.route.invalid_feed"));
                return null;
            }
            validFeeds.add(new ValidFeed(itemId, BuiltInRegistries.ITEM.getValue(key), profile, count));
        }
        return validFeeds;
    }

    private static Set<String> circularSet(ChemistryRegistry chemistry, TerminalBatchPlanner.TargetKind kind, String targetId) {
        Set<String> set = new HashSet<>();
        if (kind != TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM || targetId.isEmpty()) return set;
        set.add(targetId);
        String canonical = chemistry.synthesisPolicy().canonicalTarget(targetId);
        set.add(canonical);
        ResearchData.current().forItem(targetId).ifPresent(f -> set.addAll(f.items()));
        ResearchData.current().forItem(canonical).ifPresent(f -> set.addAll(f.items()));
        var index = ProductionIndex.of(chemistry);
        set.addAll(index.equivalents(canonical));
        chemistry.profile(targetId).ifPresent(profile -> set.addAll(index.sameComposition(profile.matter())));
        return set;
    }

    static Component statusMessage(TerminalBatchPlanner.Status status) {
        return switch (status) {
            case REQUIRES_OPEN_AIR -> Component.translatable("status.rematter.requires_open_air");
            case REQUIRES_CATALYST -> Component.translatable("status.rematter.requires_catalyst");
            case REQUIRES_PROBE_TARGET -> Component.translatable("status.rematter.requires_probe_target");
            default -> Component.translatable("screen.rematter.terminal.request.status." + status.name().toLowerCase(Locale.ROOT));
        };
    }
}
