package dev.latrox.rematter.content;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.MatterNetworkInventory;
import dev.latrox.rematter.chemistry.MatterStore;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ProcessType;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.preparation.PreparationTier;
import dev.latrox.rematter.content.preparation.PreparationWork;
import dev.latrox.rematter.guide.GuidanceEvent;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.server.level.ServerLevel;
import org.jspecify.annotations.Nullable;

/** Reserves inputs, advances paid lanes, and revalidates the live network before committing each product. */
final class MachineBatchProcessor {
    private static final Map<ServerLevel, BatchReservations> PLANNING = new java.util.WeakHashMap<>();
    private final MachineStorageSession storageSession = new MachineStorageSession();
    private MachineMatterNetwork boundNetwork;
    /** Not saved: spaces the product chime of a Material Synthesizer whose batches follow each other closely. */
    private long nextSynthesizerChime;
    private boolean committingOwnedState;
    private final ControllerThroughput transferWork = new ControllerThroughput();

    private final MachineBlockEntity machine;
    private final MachineWork work;
    private final MachineControl control;
    private final MachineOperations operations;

    MachineBatchProcessor(MachineBlockEntity machine, MachineControl control) {
        this.machine = machine;
        this.control = control;
        work = machine.work();
        operations = machine.operations();
    }

    boolean committing() { return committingOwnedState; }

    static void clearPlanning() { PLANNING.clear(); }

    private BatchReservations planning() {
        return PLANNING.computeIfAbsent((ServerLevel) machine.getLevel(), ignored -> new BatchReservations());
    }

    boolean advanceTransfer(String signature, long units) {
        var network = machine.matterNetwork(false);
        return network.ready() && network.advanceTransfer(machine, transferWork, signature, units,
                machine.getLevel().getGameTime(), Map.of(), Map.of());
    }

    void completeTransfer() { transferWork.completed(); }

    void reset(boolean retainTransfer, MachineEnergyBuffer energy) {
        if (!retainTransfer) transferWork.completed();
        if (work.ticket != null && machine.getLevel() instanceof ServerLevel server) {
            var book = PLANNING.get(server);
            if (book != null) book.release(machine.networkWorkerId());
        }
        energy.refund(work);
        work.ticket = null;
        work.reset();
        storageSession.clear();
        boundNetwork = null;
    }

    void tick(ChemistryRegistry registry) {
        if (!machine.industrialStructureReady()) {
            String diagnostic = IndustrialStructure.inspect(machine).diagnostic();
            if (boundNetwork != null || work.progress > 0 || work.energyPaid > 0) restartChangedBatch(diagnostic);
            else work.status = diagnostic;
            return;
        }
        // Analysis and physical preparation are independent of the matter network.
        boolean needsStorage = machine.kind() != MachineKind.ANALYZER && !PreparationTier.isPreparation(machine.kind());
        MachineMatterNetwork network = needsStorage ? machine.matterNetwork(false) : null;
        MatterNetworkInventory activeNetInv = network == null ? null : machine.activeNetworkInventory(network);
        if (network != null && (!network.ready() || activeNetInv == null)) {
            String missingStatus = network.ready() ? "no_storage" : network.status();
            if (boundNetwork != null) restartChangedBatch(missingStatus);
            else work.status = missingStatus;
            return;
        }
        if (network != null && !acceptsNetwork(network, activeNetInv)) {
            restartChangedBatch("storage_changed");
            return;
        }
        var runState = control.runState();
        if (!runState.running()) {
            pause(registry, runState);
            return;
        }
        if (!machine.redstoneAllowsWork()) {
            if (work.ticket != null) {
                if (work.ticket.valid()) planning().touch(work.ticket, machine.getLevel().getGameTime());
                else releasePausedTicket(false);
            }
            work.status = "redstone_paused";
            return;
        }
        var operation = operations.operation(registry);
        if (operation == null) {
            work.status = operations.inputStatus(registry);
            machine.resetProgress();
            return;
        }
        if (work.ticket != null && !work.ticket.valid()) {
            if (!restorePaidLanes()) machine.resetProgressRetainingTransfer();
        }
        if (machine.targetActive() && network != null && network.hasManualWork(machine)) {
            machine.resetProgress();
            work.status = "manual_priority";
            return;
        }
        int speed = machine.speed();
        String fingerprint = operation.signature() + ":" + operation.cost() + ":" + operation.ticks() + ":" + speed + ":" + machine.parallelCapacity();
        if (IndustrialStructure.isIndustrial(machine.kind())) fingerprint += ":" + IndustrialStructure.inspect(machine).layoutFingerprint();
        if (!fingerprint.equals(work.job)) { machine.resetProgressRetainingTransfer(); work.job = fingerprint; }
        work.duration = operation.ticks();
        long firstTickPerBatch = MachineEnergyPolicy.stepEnergy(operation.cost(), 0, speed, work.duration, 0);
        int activeLanes = work.activeLanes();
        long requiredNow = activeLanes > 0
                ? MachineEnergyPolicy.stepEnergy(Math.multiplyExact(operation.cost(), activeLanes), work.progress, speed, work.duration, work.energyPaid)
                : firstTickPerBatch;
        String reason = operations.readiness(needsStorage, activeNetInv, operation, requiredNow);
        if (!reason.equals("ready")) {
            if (work.ticket != null && work.ticket.valid()) planning().touch(work.ticket, machine.getLevel().getGameTime());
            work.status = reason;
            return;
        }

        if (work.ticket == null && !reserve(operation, runState, network, activeNetInv, firstTickPerBatch)) return;
        planning().touch(work.ticket, machine.getLevel().getGameTime());
        if (activeNetInv != null) {
            storageSession.bind(activeNetInv);
            boundNetwork = network;
        }
        advance(operation, speed, network);
    }

    private void pause(ChemistryRegistry registry, MachineRunState runState) {
        if (work.ticket != null) releasePausedTicket(true);
        if (work.progress == 0 && work.energyPaid == 0 && !machine.targetActive()) machine.clearManualBatchRequester();
        if (machine.kind() == MachineKind.ANALYZER) {
            work.status = operations.hasValidAnalysis(registry, machine.analysis()) ? "analyzed"
                    : operations.analyzableSample(registry) ? "analysis_needed" : operations.inputStatus(registry);
        } else work.status = machine.supportsBatchControl() && !runState.repeat() && runState.queuedBatches() == 0
                ? "awaiting_request" : "paused";
    }

    // Preserve the paid lane count even if the ticket expired while the chunk was not ticking.
    private void releasePausedTicket(boolean releaseReservation) {
        int paidLanes = work.ticket.lastRemaining();
        if (work.progress > 0 && work.energyPaid > 0 && paidLanes > 0) work.restoredLanes = paidLanes;
        if (releaseReservation) planning().release(machine.networkWorkerId());
        work.ticket = null;
    }

    private boolean restorePaidLanes() {
        if (work.ticket == null || work.progress <= 0 || work.energyPaid <= 0) return false;
        int paidLanes = work.ticket.lastRemaining();
        if (paidLanes <= 0) return false;
        work.restoredLanes = paidLanes;
        work.ticket = null;
        return true;
    }

    private boolean reserve(MachineOperations.Operation operation, MachineRunState runState,
                            @Nullable MachineMatterNetwork network, @Nullable MatterNetworkInventory store,
                            long firstTickPerBatch) {
        int limit = machine.capacityForInputs(operation.inputs(), machine.parallelCapacity());
        int restoring = work.restoredLanes;
        if (restoring > 0) {
            // Queued batches limit future work, not the number of already-paid lanes.
            limit = Math.min(limit, restoring);
        } else if (machine.supportsBatchControl() && !runState.repeat()) {
            limit = Math.min(limit, runState.queuedBatches());
        }
        var outputs = operations.storedOutputs(operation);
        SubstanceKey targetKey = null;
        if (machine.targetActive() && !machine.settings().targetSubstance().isEmpty()) {
            targetKey = SubstanceKey.of(machine.settings().targetSubstance(),
                    Phase.valueOf(machine.settings().targetPhase().toUpperCase(Locale.ROOT)));
            if (!outputs.containsKey(targetKey)) {
                work.status = "target_unavailable";
                return false;
            }
        }
        if (store != null && restoring == 0 && limit > 1 && (!operation.inputs().isEmpty() || !outputs.isEmpty())) {
            var feasible = store.planTransferKeys(operation.inputs(), outputs, limit);
            if (feasible != null) limit = Math.min(limit, feasible.plannedLanes());
        }
        try {
            work.ticket = planning().reserve(machine.networkWorkerId(), network == null ? machine : network.planningKey(),
                    store == null ? Set.of(machine) : Set.copyOf(store.members()), machine.getLevel().getGameTime(),
                    reserveAdjustedContents(store, operation.inputs()), store == null ? Long.MAX_VALUE : store.capacity(),
                    operation.inputs(), outputs, limit, machine.availableWorkEnergy(), restoring > 0 ? 0L : firstTickPerBatch,
                    operations.physicalLimit(operation), machine.targetActive() ? machine.settings().target() : 0,
                    targetKey, store == null ? key -> false : store::voidsOverflow);
        } catch (ArithmeticException invalidQuantity) {
            work.status = "invalid_quantity";
            return false;
        }
        if (restoring > 0 && work.ticket != null && work.ticket.remaining() != restoring) {
            // Keep the paid count and FE intact until all original lanes can resume.
            planning().release(machine.networkWorkerId());
            work.ticket = null;
        }
        if (work.ticket == null) {
            work.status = machine.targetActive() ? "target_reached" : "resources_reserved";
            return false;
        }
        if (restoring > 0) work.restoredLanes = 0;
        return true;
    }

    private void advance(MachineOperations.Operation operation, int speed, @Nullable MachineMatterNetwork network) {
        long totalBatchEnergy = Math.multiplyExact(operation.cost(), work.ticket.remaining());
        long due = MachineEnergyPolicy.stepEnergy(totalBatchEnergy, work.progress, speed, work.duration, work.energyPaid);
        if (machine.availableWorkEnergy() < due) { work.status = PreparationTier.isPreparation(machine.kind()) ? "energy" : "insufficient_energy"; return; }
        int plannedLanes = work.ticket.remaining();
        long perLaneUnits = ControllerThroughput.units(operation.inputs().values(), operation.outputs().values(), 1);
        var transferProgress = network == null
                ? new MachineMatterNetwork.TransferProgress(true, plannedLanes)
                : network.advanceTransferPlanned(machine, transferWork, operation.signature(),
                        perLaneUnits, machine.getLevel().getGameTime(), operation.inputs(), operations.storedOutputs(operation),
                        plannedLanes, machine.activeStoreFilter());
        boolean transferred = transferProgress.complete();
        if (due > 0) {
            machine.consumeWorkEnergy(due);
            work.energyPaid += due;
            work.energyRate = due;
        }
        work.progress = (int) Math.min(work.duration, (long) work.progress + speed);
        machine.visuals().capture(machine.stack(0), operation.visualResult(), work.progress, work.duration);
        work.processedThisTick = true;
        boolean preparation = PreparationTier.isPreparation(machine.kind());
        work.preparationStage = preparation ? PreparationWork.stage(work.progress, work.duration) : -1;
        work.preparationMixing = preparation && operations.mixingPreparation();
        work.status = preparation ? PreparationWork.stageName(work.preparationStage, work.preparationMixing, machine.kind() == MachineKind.SINTER_FURNACE) : "working";
        machine.setChanged();
        if (work.progress < work.duration) return;
        if (!transferred) { work.status = "cable_limited"; return; }
        finish(operation, network != null, perLaneUnits, transferProgress.lanes());
    }

    private void finish(MachineOperations.Operation operation, boolean needsStorage, long perLaneUnits, int transferredLanes) {
        if (!machine.industrialStructureReady()) {
            restartChangedBatch(IndustrialStructure.inspect(machine).diagnostic());
            return;
        }
        // A deep check must still find the same owner, devices and mounted inventories.
        var network = needsStorage ? machine.matterNetwork(true) : null;
        var store = network == null ? null : machine.activeNetworkInventory(network);
        if (network != null && !acceptsNetwork(network, store)) {
            restartChangedBatch(!network.ready() ? network.status() : store == null ? "no_storage" : "storage_changed");
            return;
        }
        String reason = operations.readiness(needsStorage, store, operation, 0);
        if (!reason.equals("ready")) {
            work.status = reason;
            work.processedThisTick = false;
            return;
        }
        var ticket = work.ticket;
        if (ticket == null || !ticket.valid()) {
            if (!restorePaidLanes()) machine.resetProgress();
            work.status = "storage_changed";
            return;
        }
        if (!machine.terminalStepConnected()) {
            machine.interruptTerminalStep();
            work.status = "storage_changed";
            return;
        }
        int batches = Math.min(ticket.remaining(), Math.max(1, transferredLanes));
        for (int batch = 0; batch < batches; batch++) {
            long unpaid = Math.max(0L, operation.cost() - work.energyPaid);
            reason = operations.readiness(needsStorage, store, operation, unpaid);
            if (!reason.equals("ready")) {
                stopAfterPartialCommit(batch, perLaneUnits, reason);
                return;
            }
            long fluidBefore = machine.fluids().getAmountAsLong(0);
            var activity = commitLane(operation, network, store, ticket);
            if (activity == null) {
                stopAfterPartialCommit(batch, perLaneUnits, "output_full");
                return;
            }
            awardGuidance(fluidBefore);
            if (network != null) machine.publishNetworkActivity(network, activity);
        }
        if (ticket.valid() && ticket.remaining() > 0) {
            stopAfterPartialCommit(batches, perLaneUnits, "output_full");
            return;
        }
        complete();
    }

    private void stopAfterPartialCommit(int committed, long perLaneUnits, String reason) {
        if (committed > 0) transferWork.consumeCompleted(Math.multiplyExact(perLaneUnits, committed));
        work.status = reason;
        work.processedThisTick = false;
    }

    private @Nullable List<MatterNetworkInventory.MemberActivity> commitLane(MachineOperations.Operation operation,
            @Nullable MachineMatterNetwork network, @Nullable MatterNetworkInventory store, BatchReservations.Ticket ticket) {
        boolean changedOwnedState = false;
        committingOwnedState = true;
        try {
            var outputs = operations.storedOutputs(operation);
            List<MatterNetworkInventory.MemberActivity> activity = network == null
                    ? List.of() : machine.commitNetworkMatter(store, operation.inputs(), outputs);
            if (activity == null) return null;
            changedOwnedState = true;
            operation.finish().run();
            long fromPaid = Math.min(work.energyPaid, operation.cost());
            work.energyPaid -= fromPaid;
            long remaining = operation.cost() - fromPaid;
            if (remaining > 0) machine.consumeWorkEnergy(remaining);
            machine.batchCommitted(operations.ventedAmount(operation));
            planning().completed(ticket);
            return activity;
        } finally {
            committingOwnedState = false;
            if (changedOwnedState) {
                if (network != null) network.markChanged();
                machine.setChanged();
            }
        }
    }

    private void awardGuidance(long fluidBefore) {
        if (machine.kind().synthesis()) {
            machine.guidance(GuidanceEvent.PUT_IT_BACK);
            if (machine.fluids().getResource(0).getFluid() == net.minecraft.world.level.material.Fluids.LAVA
                    && machine.fluids().getAmountAsLong(0) - fluidBefore >= 1_000L) {
                machine.guidance(GuidanceEvent.SYNTHESIZED_LAVA);
            }
            var choice = machine.selectedChoice();
            if (choice != null) {
                String target = choice.id().startsWith(MachineChoices.FLUID_PREFIX)
                        ? choice.id().substring(MachineChoices.FLUID_PREFIX.length()) : choice.id();
                if (ReMatter.chemistry().synthesisPolicy().requirement(target).tier() > 1)
                    machine.guidance(GuidanceEvent.PROPER_TOOLS);
            }
        }
        if (machine.kind() == MachineKind.INDUSTRIAL_REACTOR) {
            var choice = machine.selectedChoice();
            if (choice != null) ReMatter.chemistry().recipe(SubstanceId.parse(choice.id()))
                    .filter(recipe -> recipe.requiresKnownOutputs() && recipe.type() == ProcessType.CRYSTALLIZATION)
                    .ifPresent(recipe -> machine.guidance(GuidanceEvent.GROWN_NOT_MINED));
        }
    }

    private void complete() {
        machine.consumeRedstonePulse();
        if (machine.kind() == MachineKind.ANALYZER && machine.soundGain() > 0.0F) {
            ModSounds.play(machine.getLevel(), machine.getBlockPos(), ModSounds.ANALYZER_COMPLETE, machine.soundGain(), 1.0F);
        }
        if (machine.kind().synthesis() && machine.soundGain() > 0.0F && machine.getLevel().getGameTime() >= nextSynthesizerChime) {
            nextSynthesizerChime = machine.getLevel().getGameTime() + 20;
            ModSounds.play(machine.getLevel(), machine.getBlockPos(), ModSounds.SYNTHESIZER_COMPLETE, machine.soundGain(), 1.0F);
        }
        transferWork.completed();
        machine.resetProgress();
        work.status = machine.kind() == MachineKind.ANALYZER ? "analyzed" : "ready";
        if (machine.kind() == MachineKind.ANALYZER) control.runState(control.runState().pause());
        if (!control.runState().running() && !machine.targetActive()) machine.clearManualBatchRequester();
    }

    private Map<SubstanceKey, Long> reserveAdjustedContents(@Nullable MatterStore store, Map<SubstanceKey, Long> inputs) {
        if (store == null) return Map.of();
        var raw = store.contents();
        if (inputs.isEmpty()) return raw;
        Map<SubstanceKey, Long> adjusted = null;
        for (var key : inputs.keySet()) {
            long reserve = machine.effectiveNetworkReserve(key);
            if (reserve <= 0L) continue;
            long have = raw.getOrDefault(key, 0L);
            long usable = Math.max(0L, have - reserve);
            if (usable != have) {
                if (adjusted == null) adjusted = new HashMap<>(raw);
                if (usable == 0L) adjusted.remove(key);
                else adjusted.put(key, usable);
            }
        }
        return adjusted == null ? raw : adjusted;
    }

    private boolean acceptsNetwork(MachineMatterNetwork network, @Nullable MatterStore activeStore) {
        return network.ready() && activeStore != null
                && (boundNetwork == null || boundNetwork.sameTopology(network))
                && storageSession.accepts(activeStore);
    }

    /**
     * The unpaid batch restarts against the changed network or structure. Nothing was consumed, and the run
     * state is kept, so repeat and queued work resumes by itself once the source is valid again.
     */
    private void restartChangedBatch(String diagnostic) {
        machine.resetProgressRetainingTransfer();
        work.processedThisTick = false;
        work.status = diagnostic;
    }
}
