package dev.latrox.rematter.content;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.network.NetworkReservesPayload;
import dev.latrox.rematter.network.NetworkStockRulesPayload;
import dev.latrox.rematter.network.TerminalBatchPlanPayload;
import dev.latrox.rematter.network.TerminalBatchRequestPayload;
import dev.latrox.rematter.primal.EntangledLinks.DimPos;
import dev.latrox.rematter.research.ResearchData;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jspecify.annotations.Nullable;

/** Server-side terminal requests. Resolve the active anchor and validate the sender at execution time. */
final class TerminalMenuActions {
    private TerminalMenuActions() {}

    static boolean useCanister(MachineMenu menu, ServerPlayer user, String substanceId, String phase,
                               boolean drainToNetwork) {
        var anchor = menu.activeTerminalAnchor();
        if (anchor == null || menu.kind() != MachineKind.TERMINAL || user.containerMenu != menu
                || !TerminalNetwork.isValidAnchor(anchor, user)) {
            return false;
        }
        SubstanceKey selected = null;
        if (!substanceId.isEmpty() && !phase.isEmpty()) {
            try {
                selected = SubstanceKey.of(
                        substanceId,
                        Phase.valueOf(phase.toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException invalid) {
                return false;
            }
        }
        var pulseOrigin = anchor instanceof TerminalAnchor.Wired wired ? wired.terminal() : null;
        SecurityMode anchorMode = anchor instanceof TerminalAnchor.Wired wired ? wired.terminal().securityMode()
                : anchor instanceof TerminalAnchor.Wireless wireless ? wireless.accessPoint().securityMode() : SecurityMode.PUBLIC;
        DimPos originKey = anchor instanceof TerminalAnchor.Wired wired && wired.terminal().getLevel() != null
                ? new DimPos(wired.terminal().getLevel().dimension(), wired.terminal().getBlockPos())
                : anchor instanceof TerminalAnchor.Wireless wireless && wireless.accessPoint().getLevel() != null
                        ? new DimPos(wireless.accessPoint().getLevel().dimension(), wireless.accessPoint().getBlockPos())
                        : null;
        int moved = PressurizedCanisterItem.transferInInventory(
                user, anchorMode, anchor.matterNetwork(true), pulseOrigin, originKey, selected, drainToNetwork);
        if (moved <= 0) return false;
        ModSounds.play(user.level(), user.blockPosition(), drainToNetwork ? ModSounds.CANISTER_EMPTY : ModSounds.CANISTER_FILL);
        return true;
    }

    static boolean handleBatch(MachineMenu menu, ServerPlayer user, TerminalBatchRequestPayload request) {
        if (user.containerMenu != menu || request.containerId() != menu.containerId || user.isSpectator() || !menu.stillValid(user)) return false;
        var anchor = menu.activeTerminalAnchor();
        var machine = menu.machine();
        boolean pin = request.action() == TerminalBatchRequestPayload.Action.PIN_PREVIEW;
        UUID owner;
        BlockEntity requestAnchor;
        if (pin) {
            if (machine == null || (menu.kind() != MachineKind.DRIVE && menu.kind() != MachineKind.REACTOR)
                    || !machine.canAccess(user)) return false;
            owner = machine.networkOwner();
            requestAnchor = machine;
        } else {
            if (anchor == null || menu.kind() != MachineKind.TERMINAL || !TerminalNetwork.isValidAnchor(anchor, user)) return false;
            owner = anchor.owner();
            requestAnchor = switch (anchor) {
                case TerminalAnchor.Wired wired -> wired.terminal();
                case TerminalAnchor.Wireless wireless -> wireless.accessPoint();
            };
        }
        if (owner == null || !(requestAnchor.getLevel() instanceof ServerLevel serverLevel)) return false;
        var chemistry = ReMatter.chemistry();
        if (request.action() == TerminalBatchRequestPayload.Action.CANCEL) {
            TerminalJobCoordinator.cancel(anchor, user, request.jobId());
        }

        TerminalBatchPlanner.PlanResult result;
        boolean targetResearchMissing = false;
        String sample = "";
        List<LabGoalMaterials.Row> materials = List.of();
        if (request.action() == TerminalBatchRequestPayload.Action.POLL
                || request.targetId().isEmpty() || request.batches() <= 0) {
            result = new TerminalBatchPlanner.PlanResult(
                    TerminalBatchPlanner.Status.FORBIDDEN_TARGET, List.of(), List.of(), List.of(), 0L, 0);
        } else {
            var network = pin ? machine.matterNetwork(false) : anchor.matterNetwork(true);
            SecurityMode mode = pin ? machine.securityMode()
                    : (anchor instanceof TerminalAnchor.Wired w ? w.terminal().securityMode()
                    : ((TerminalAnchor.Wireless) anchor).accessPoint().securityMode());
            var ctx = TerminalJobCoordinator.buildNetworkContext(serverLevel, owner, user, network, mode);
            result = TerminalBatchPlanner.plan(
                    chemistry, request.targetKind(), request.targetId(), request.phase(), request.batches(), ctx);
            if (result.status() == TerminalBatchPlanner.Status.REQUIRES_RESEARCH) {
                targetResearchMissing = switch (request.targetKind()) {
                    case SYNTHESIS_ITEM, SYNTHESIS_FLUID -> !ctx.allowsSynthesis().test(request.targetId());
                    case SUBSTANCE -> !ctx.knowsSubstance().test(SubstanceKey.of(request.targetId(),
                            Phase.valueOf(request.phase().toUpperCase(Locale.ROOT))));
                };
            }
            if (targetResearchMissing) {
                sample = LabGoalMaterials.researchSample(chemistry, ResearchData.current(),
                        request.targetKind(), request.targetId(), request.phase(), ctx.knowsSubstance(),
                        id -> BuiltInRegistries.ITEM.containsKey(Identifier.parse(id)));
            }
            if (pin) {
                materials = LabGoalMaterials.summarize(chemistry, result.steps(), request.targetKind(), request.targetId(),
                        request.phase(), request.batches(), ctx.stock());
            }
            if (request.action() == TerminalBatchRequestPayload.Action.SUBMIT
                    && result.executable()) {
                int jobId = TerminalJobCoordinator.submit(
                        serverLevel, requestAnchor.getBlockPos(), owner, user.getUUID(),
                        request.targetKind(), request.targetId(), request.phase(), request.batches(), result);
                if (jobId > 0) {
                    ModSounds.play(user.level(), user.blockPosition(), ModSounds.TERMINAL_ORDER);
                    var refreshedCtx = TerminalJobCoordinator.buildNetworkContext(serverLevel, owner, user, anchor.matterNetwork(false), mode);
                    result = TerminalBatchPlanner.plan(
                            chemistry, request.targetKind(), request.targetId(), request.phase(), request.batches(), refreshedCtx);
                }
            }
        }

        var missingRows = result.missingInputs().stream()
                .limit(TerminalBatchPlanPayload.MAX_MISSING_ROWS)
                .map(m -> new TerminalBatchPlanPayload.MissingRow(
                        m.key().id().toString(),
                        m.key().phase().name().toLowerCase(Locale.ROOT),
                        m.missing(),
                        m.available()))
                .toList();
        List<TerminalJobCoordinator.JobSummary> activeJobs = pin ? List.of() : TerminalJobCoordinator.jobsFor(anchor, user);
        PacketDistributor.sendToPlayer(user, new TerminalBatchPlanPayload(
                menu.containerId,
                request.targetKind(),
                request.targetId(),
                request.phase(),
                request.batches(),
                result.status(),
                result.steps(),
                missingRows,
                result.missingMachines(),
                result.totalEnergy(),
                activeJobs,
                targetResearchMissing, sample,
                materials.subList(0, Math.min(materials.size(), TerminalBatchPlanPayload.MAX_MATERIAL_ROWS)),
                materials.size()));
        return true;
    }

    static void updateGlobalReserve(MachineMenu menu, ServerPlayer user, MachineSnapshot.StockKey key, long amount) {
        UUID owner = resolveEditableTerminalOwner(menu, user);
        if (owner == null) return;
        NetworkReservesSavedData.get(user.level().getServer()).set(owner, key, amount);
        NetworkReservesPayload.syncToPlayer(user, owner);
    }

    private static @Nullable UUID resolveEditableTerminalOwner(MachineMenu menu, ServerPlayer user) {
        if (menu.kind() != MachineKind.TERMINAL || user.containerMenu != menu || !menu.stillValid(user) || user.isSpectator()) return null;
        var machine = menu.machine();
        UUID owner = null;
        if (machine != null) {
            if (!machine.canAccess(user)) return null;
            owner = machine.networkOwner();
        } else if (menu.activeTerminalAnchor() instanceof TerminalAnchor.Wireless wireless) {
            var net = wireless.matterNetwork(false);
            if (!net.managementAvailable()) return null;
            owner = wireless.owner();
        }
        if (owner == null || !MachineAccess.canManage(owner, user) || user.level().getServer() == null) return null;
        return owner;
    }

    static void upsertStockRule(MachineMenu menu, ServerPlayer user, NetworkStockRulesSavedData.StandingRule rule) {
        UUID owner = resolveEditableTerminalOwner(menu, user);
        if (owner == null) return;
        NetworkStockRulesSavedData.get(user.level().getServer()).upsertRule(owner, rule);
        NetworkStockRulesPayload.syncToPlayer(user, owner);
    }

    static void removeStockRule(MachineMenu menu, ServerPlayer user, String ruleId) {
        UUID owner = resolveEditableTerminalOwner(menu, user);
        if (owner == null) return;
        NetworkStockRulesSavedData.get(user.level().getServer()).removeRule(owner, ruleId);
        NetworkStockRulesPayload.syncToPlayer(user, owner);
    }

    static void saveBatchPreset(MachineMenu menu, ServerPlayer user, NetworkStockRulesSavedData.BatchPreset preset) {
        UUID owner = resolveEditableTerminalOwner(menu, user);
        if (owner == null) return;
        NetworkStockRulesSavedData.get(user.level().getServer()).savePreset(owner, preset);
        NetworkStockRulesPayload.syncToPlayer(user, owner);
    }

    static void deleteBatchPreset(MachineMenu menu, ServerPlayer user, String presetName) {
        UUID owner = resolveEditableTerminalOwner(menu, user);
        if (owner == null) return;
        NetworkStockRulesSavedData.get(user.level().getServer()).deletePreset(owner, presetName);
        NetworkStockRulesPayload.syncToPlayer(user, owner);
    }
}
