package dev.latrox.rematter.content;

import com.google.gson.JsonObject;
import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.chemistry.MatterNetworkInventory;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.primal.PrimalCells;
import dev.latrox.rematter.research.ResearchService;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import org.jspecify.annotations.Nullable;

/** Primal Reactor stability and the distinct condensation and manifestation batch lifecycles. */
final class PrimalReactorController {
    private final MachineBlockEntity machine;
    private final PrimalCells.Journal primal;
    private int primalStability;

    PrimalReactorController(MachineBlockEntity machine, PrimalCells.Journal primal) {
        this.machine = machine;
        this.primal = primal;
    }

    private ServerLevel level() {
        return (ServerLevel) machine.getLevel();
    }

    int primalStability() { return primalStability; }
    int primalMaxStability() {
        return machine.kind() == MachineKind.PRIMAL_REACTOR
                ? PrimalReactorRecipes.seedMaxStability(machine.stack(MachineCellAccess.DISCOVERY_SLOT)) : 0;
    }

    private void decayPrimalStability() {
        if (primalStability > 0 && (level().getGameTime() & 1L) == 0L) {
            primalStability--;
            machine.setChanged();
        }
    }

    private void rampPrimalStability(int maxStability) {
        if ((level().getGameTime() & 1L) != 0L) return;
        if (primalStability < maxStability) {
            primalStability++;
            machine.setChanged();
        } else if (primalStability > maxStability) {
            primalStability--;
            machine.setChanged();
        }
    }

    void tick() {
        var work = machine.work();
        var registry = ReMatter.chemistry();
        if (!machine.syncSelectionCatalogue(registry)) {
            decayPrimalStability();
            work.status = "selection_unavailable";
            return;
        }
        if (!machine.industrialStructureReady()) {
            machine.resetProgress();
            decayPrimalStability();
            work.status = IndustrialStructure.inspect(machine).diagnostic();
            return;
        }
        var choice = machine.selectedChoice();
        if (choice == null) {
            machine.resetProgress();
            decayPrimalStability();
            work.status = "choose_process";
            return;
        }
        var runState = machine.runState();
        if (!runState.running()) {
            decayPrimalStability();
            work.status = !runState.repeat() && runState.queuedBatches() == 0 ? "awaiting_request" : "paused";
            return;
        }
        if (!machine.redstoneAllowsWork()) {
            decayPrimalStability();
            work.status = "redstone_paused";
            return;
        }
        int maxStability = PrimalReactorRecipes.seedMaxStability(machine.stack(MachineCellAccess.DISCOVERY_SLOT));
        if (maxStability <= 0) {
            decayPrimalStability();
            work.status = "requires_seed";
            return;
        }
        var tier = PrimalReactorRecipes.condensation(choice.id(), registry).orElse(null);
        if (tier != null) {
            tickPrimalCondensation(tier, runState, maxStability);
            return;
        }
        var manifest = PrimalReactorRecipes.manifestation(choice.id(), registry).orElse(null);
        if (manifest != null) {
            tickPrimalManifestation(manifest, runState, maxStability);
            return;
        }
        decayPrimalStability();
        work.status = "selection_unavailable";
    }

    private void tickPrimalCondensation(PrimalReactorRecipes.CondensationTier tier, MachineRunState runState, int maxStability) {
        var work = machine.work();
        var network = machine.matterNetwork(false);
        var storeFilter = machine.activeStoreFilter();
        var inv = network.ready() ? machine.activeNetworkInventory(network) : null;
        if (!network.ready() || inv == null) {
            decayPrimalStability();
            work.status = network.ready() ? "no_storage" : network.status();
            return;
        }
        var localView = PrimalCells.view(primal.stack());
        long localCap = localView.readable() ? localView.capacity() : 0L;
        long localFree = localView.readable() ? Math.max(0L, localView.capacity() - localView.amount()) : 0L;
        long netCap = network.primalDepositCapacity(storeFilter);
        long netFree = network.primalFreeSpace(storeFilter);
        long totalCap = Math.addExact(localCap, netCap);
        long totalFree = Math.addExact(localFree, netFree);
        if (totalCap == 0L) {
            decayPrimalStability();
            work.status = "missing_cell";
            return;
        }
        boolean compressed = machine.hasMassCompression();
        Map<SubstanceKey, Long> perLaneInputs = tier.effectiveInputs(compressed);
        long outPerLane = PrimalReactorRecipes.condensationOutput(tier.primalOutput(), primalStability);
        long perLaneEnergy = machine.cost(tier.effectiveEnergy(compressed));
        String jobFingerprint = "primal_cond:" + tier.id() + ":" + (compressed ? 1 : 0) + ":" + perLaneEnergy
                + ":" + tier.ticks() + ":" + IndustrialStructure.inspect(machine).layoutFingerprint();
        boolean inProgress = work.progress > 0 || work.energyPaid > 0L;
        if (inProgress && (!jobFingerprint.equals(work.job) || work.restoredLanes < 1 || work.restoredLanes > 4)) {
            machine.resetProgress();
            inProgress = false;
        }
        int requestedLanes = machine.parallelCapacity();
        if (!runState.repeat()) requestedLanes = Math.min(requestedLanes, runState.queuedBatches());
        int spaceLanes = (int) Math.min(4L, totalFree / outPerLane);
        int stockLanes = inProgress ? work.restoredLanes : requestedLanes;
        boolean reserveHit = false;
        for (var entry : perLaneInputs.entrySet()) {
            long have = inv.amount(entry.getKey());
            long reserve = machine.effectiveNetworkReserve(entry.getKey());
            long usable = Math.max(0L, have - reserve);
            if (have >= entry.getValue() && usable < entry.getValue()) reserveHit = true;
            stockLanes = (int) Math.min(stockLanes, usable / entry.getValue());
        }
        int lanes;
        if (inProgress) {
            lanes = work.restoredLanes;
            if (spaceLanes < lanes) {
                decayPrimalStability();
                work.status = "output_full";
                return;
            }
            if (stockLanes < lanes) {
                decayPrimalStability();
                work.status = reserveHit ? "network_reserve" : "missing_matter";
                return;
            }
        } else {
            if (spaceLanes <= 0) {
                decayPrimalStability();
                work.status = "output_full";
                return;
            }
            if (stockLanes <= 0) {
                decayPrimalStability();
                work.status = reserveHit ? "network_reserve" : "missing_matter";
                return;
            }
            lanes = Math.min(requestedLanes, Math.min(spaceLanes, stockLanes));
            if (lanes <= 0) {
                decayPrimalStability();
                work.status = "awaiting_request";
                return;
            }
        }
        long batchEnergy = Math.multiplyExact(perLaneEnergy, lanes);
        int effSpeed = PrimalReactorRecipes.effectiveSpeed(machine.speed(), primalStability);
        work.duration = tier.ticks();
        long due = MachineEnergyPolicy.stepEnergy(batchEnergy, work.progress, effSpeed, work.duration, work.energyPaid);
        if (machine.availableWorkEnergy() < due) {
            decayPrimalStability();
            work.status = "insufficient_energy";
            return;
        }
        if (!inProgress) {
            work.job = jobFingerprint;
            work.restoredLanes = lanes;
        }
        if (due > 0) {
            machine.consumeWorkEnergy(due);
            work.energyPaid += due;
            work.energyRate = due;
        }
        work.progress = (int) Math.min(work.duration, (long) work.progress + effSpeed);
        work.processedThisTick = true;
        work.status = "working";
        rampPrimalStability(maxStability);
        machine.setChanged();
        if (work.progress < work.duration) return;

        var deepNet = machine.matterNetwork(true);
        var deepInv = deepNet.ready() ? machine.activeNetworkInventory(deepNet) : null;
        if (!deepNet.ready() || deepInv == null) {
            work.status = deepNet.ready() ? "storage_changed" : deepNet.status();
            work.processedThisTick = false;
            return;
        }
        var scaledInputs = new LinkedHashMap<SubstanceKey, Long>(perLaneInputs.size());
        for (var entry : perLaneInputs.entrySet()) {
            scaledInputs.put(entry.getKey(), Math.multiplyExact(entry.getValue(), lanes));
        }
        long outputUnits = Math.multiplyExact(outPerLane, lanes);
        List<MatterNetworkInventory.MemberActivity> cableActivity = null;
        boolean committed = false;
        String failStatus = "output_full";
        try (var tx = Transaction.openRoot()) {
            long remainingToCredit = outputUnits;
            if (localFree > 0 && remainingToCredit > 0) {
                remainingToCredit -= PrimalCells.credit(primal, remainingToCredit, tx);
            }
            if (remainingToCredit > 0) {
                remainingToCredit -= deepNet.creditPrimal(machine, remainingToCredit, tx, storeFilter);
            }
            if (remainingToCredit == 0) {
                cableActivity = deepInv.applyTracked(scaledInputs, Map.of());
                if (cableActivity != null) {
                    tx.commit();
                    committed = true;
                } else {
                    failStatus = "missing_matter";
                }
            }
        }
        if (!committed) {
            work.status = failStatus;
            work.processedThisTick = false;
            return;
        }
        deepNet.markChanged(cableActivity);
        machine.publishNetworkActivity(deepNet, cableActivity);
        machine.completeRunLanes(lanes);
        if (!machine.running() && !machine.targetActive()) machine.clearManualBatchRequester();
        machine.consumeRedstonePulse();
        work.progress = 0;
        work.energyPaid = 0;
        work.job = "";
        work.restoredLanes = 0;
        work.status = "ready";
        machine.guidance(dev.latrox.rematter.guide.GuidanceEvent.PRIMAL_REACTOR);
        machine.setChanged();
    }

    private void tickPrimalManifestation(PrimalReactorRecipes.ManifestationPlan plan, MachineRunState runState, int maxStability) {
        var work = machine.work();
        if (!machine.networkLive() || !ResearchService.realOwner(level().getServer(), machine.networkOwner())
                || ResearchService.knownSubstances(level(), machine.networkOwner()).stream()
                .noneMatch(k -> k.id().equals(plan.target().id()))) {
            decayPrimalStability();
            work.status = "requires_research";
            return;
        }
        var network = machine.matterNetwork(false);
        var storeFilter = machine.activeStoreFilter();
        var inv = network.ready() ? machine.activeNetworkInventory(network) : null;
        if (!network.ready() || inv == null) {
            decayPrimalStability();
            work.status = network.ready() ? "no_storage" : network.status();
            return;
        }
        var localView = PrimalCells.view(primal.stack());
        long localAmount = localView.readable() ? localView.amount() : 0L;
        long rawNetPrimal = network.primalAmount(storeFilter);
        long usableNetPrimal = Math.max(0L, rawNetPrimal - machine.effectivePrimalNetworkReserve());
        long totalPrimal = Math.addExact(localAmount, usableNetPrimal);
        long perLaneEnergy = machine.cost(plan.energy());
        String jobFingerprint = "primal_man:" + plan.id() + ":" + perLaneEnergy
                + ":" + plan.ticks() + ":" + IndustrialStructure.inspect(machine).layoutFingerprint();
        boolean inProgress = work.progress > 0 || work.energyPaid > 0L;
        if (inProgress && (!jobFingerprint.equals(work.job) || work.restoredLanes < 1 || work.restoredLanes > 4)) {
            machine.resetProgress();
            inProgress = false;
        }
        int requestedLanes = machine.parallelCapacity();
        if (!runState.repeat()) requestedLanes = Math.min(requestedLanes, runState.queuedBatches());
        int targetLaneCap = inProgress ? work.restoredLanes : requestedLanes;
        int primalLanes = (int) Math.min(4L, totalPrimal / plan.primalCost());
        long roomUnits = MachineBlockEntity.insertable(inv, plan.target(), Math.multiplyExact(plan.outputAmount(), Math.max(1, targetLaneCap)));
        int roomLanes = (int) Math.min(4L, roomUnits / plan.outputAmount());
        int lanes;
        if (inProgress) {
            lanes = work.restoredLanes;
            if (primalLanes < lanes) {
                decayPrimalStability();
                work.status = Math.addExact(localAmount, rawNetPrimal) >= Math.multiplyExact(plan.primalCost(), lanes)
                        ? "network_reserve" : "research_payment";
                return;
            }
            if (roomLanes < lanes) {
                decayPrimalStability();
                work.status = "output_full";
                return;
            }
        } else {
            if (primalLanes <= 0) {
                decayPrimalStability();
                work.status = Math.addExact(localAmount, rawNetPrimal) >= plan.primalCost() ? "network_reserve" : "research_payment";
                return;
            }
            if (roomLanes <= 0) {
                decayPrimalStability();
                work.status = "output_full";
                return;
            }
            lanes = Math.min(requestedLanes, Math.min(primalLanes, roomLanes));
            if (lanes <= 0) {
                decayPrimalStability();
                work.status = "awaiting_request";
                return;
            }
        }
        long batchEnergy = Math.multiplyExact(perLaneEnergy, lanes);
        int effSpeed = PrimalReactorRecipes.effectiveSpeed(machine.speed(), primalStability);
        work.duration = plan.ticks();
        long due = MachineEnergyPolicy.stepEnergy(batchEnergy, work.progress, effSpeed, work.duration, work.energyPaid);
        if (machine.availableWorkEnergy() < due) {
            decayPrimalStability();
            work.status = "insufficient_energy";
            return;
        }
        if (!inProgress) {
            work.job = jobFingerprint;
            work.restoredLanes = lanes;
        }
        if (due > 0) {
            machine.consumeWorkEnergy(due);
            work.energyPaid += due;
            work.energyRate = due;
        }
        work.progress = (int) Math.min(work.duration, (long) work.progress + effSpeed);
        work.processedThisTick = true;
        work.status = "working";
        rampPrimalStability(maxStability);
        machine.setChanged();
        if (work.progress < work.duration) return;

        var deepNet = machine.matterNetwork(true);
        var deepInv = deepNet.ready() ? machine.activeNetworkInventory(deepNet) : null;
        if (!deepNet.ready() || deepInv == null) {
            work.status = deepNet.ready() ? "storage_changed" : deepNet.status();
            work.processedThisTick = false;
            return;
        }
        long neededPrimal = Math.multiplyExact(plan.primalCost(), lanes);
        long outAmount = Math.multiplyExact(plan.outputAmount(), lanes);
        List<MatterNetworkInventory.MemberActivity> cableActivity = null;
        boolean committed = false;
        try (var tx = Transaction.openRoot()) {
            long left = neededPrimal;
            if (localAmount > 0 && left > 0) {
                left -= PrimalCells.debit(primal, left, tx);
            }
            if (left > 0) {
                left -= deepNet.debitPrimal(machine, left, tx, storeFilter);
            }
            if (left == 0) {
                cableActivity = deepInv.applyTracked(Map.of(), Map.of(plan.target(), outAmount));
                if (cableActivity != null) {
                    tx.commit();
                    committed = true;
                }
            }
        }
        if (!committed) {
            work.status = "output_full";
            work.processedThisTick = false;
            return;
        }
        deepNet.markChanged(cableActivity);
        machine.publishNetworkActivity(deepNet, cableActivity);
        machine.completeRunLanes(lanes);
        if (!machine.running() && !machine.targetActive()) machine.clearManualBatchRequester();
        machine.consumeRedstonePulse();
        work.progress = 0;
        work.energyPaid = 0;
        work.job = "";
        work.restoredLanes = 0;
        work.status = "ready";
        machine.guidance(dev.latrox.rematter.guide.GuidanceEvent.PRIMAL_REACTOR);
        machine.setChanged();
    }

    void appendView(JsonObject out, net.minecraft.world.entity.player.@Nullable Player viewer, PrimalCells.View reserve) {
        out.addProperty("primalStability",primalStability);
        out.addProperty("primalMaxStability",primalMaxStability());
        out.addProperty("primalSpeedPct",PrimalReactorRecipes.speedMultiplierPercent(primalStability));
        out.addProperty("primalYieldPct",PrimalReactorRecipes.yieldBonusPercent(primalStability));
        var net=machine.matterNetwork(false);
        long netPrimalAmt=viewer==null?net.primalAmount():net.primalAmount(machine.securityMode(),viewer);
        long netPrimalCap=viewer==null?net.primalCapacity():net.primalCapacity(machine.securityMode(),viewer);
        out.addProperty("primalTotal",Math.addExact(reserve.readable()?reserve.amount():0L,netPrimalAmt));
        out.addProperty("primalTotalCap",Math.addExact(reserve.readable()?reserve.capacity():0L,netPrimalCap));
    }

    void save(ValueOutput out) {
        if (primalStability > 0) out.putInt("primal_stability", primalStability);
    }

    void load(ValueInput in) {
        primalStability = Math.clamp(in.getIntOr("primal_stability", 0), 0, PrimalReactorRecipes.MAX_STABILITY);
    }
}
