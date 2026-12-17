package dev.latrox.rematter.content;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.preparation.PreparationTier;
import dev.latrox.rematter.network.TerminalDevicesPayload;
import dev.latrox.rematter.primal.EntangledLinks.DimPos;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.jspecify.annotations.Nullable;

/** Owns manual and terminal orders, including the actor whose storage permissions govern a batch. */
final class MachineOrderControl {
    /** Recheck worker availability between chunks of a planned terminal job. */
    private static final int TERMINAL_DISPATCH_LIMIT = 64;
    private MachineSettings settings = MachineSettings.DEFAULT;
    private long ventedTotal;
    private boolean networkJobs;
    private TerminalJobCoordinator.@Nullable StepRuntime terminalStep;
    /** Persisted actor UUID when a non-owner starts/queues manual work on a PUBLIC/shared machine. */
    private @Nullable UUID manualBatchRequester;

    private final MachineBlockEntity machine;
    private final MachineControl control;
    private final MachineWork work;

    MachineOrderControl(MachineBlockEntity machine, MachineControl control, MachineWork work) {
        this.machine = machine;
        this.control = control;
        this.work = work;
        networkJobs = machine.supportsNetworkJobs();
    }

    MachineSettings settings() { return settings; }
    long ventedTotal() { return ventedTotal; }
    boolean networkJobs() { return networkJobs; }

    void save(ValueOutput output) {
        MachineWorkPersistence.saveControl(output, machine, manualBatchRequester);
        MachineWorkPersistence.saveSettings(output, settings, ventedTotal);
    }

    void loadSettings(ValueInput input) {
        settings = MachineWorkPersistence.loadSettings(input);
        ventedTotal = input.getLongOr("vented_total", 0);
        if (ventedTotal < 0) throw new IllegalArgumentException("Invalid vent counter");
    }

    void loadNetworkMode(ValueInput input) {
        networkJobs = machine.supportsNetworkJobs() && input.getBooleanOr("network_jobs", false);
    }

    /** A malformed requester must lock the machine rather than silently grant the owner's access. */
    boolean loadControl(ValueInput input) {
        MachineWorkPersistence.loadControl(input, control);
        manualBatchRequester = null;
        var savedRequester = input.getString("batch_requester");
        if (savedRequester.isEmpty()) return true;
        manualBatchRequester = MachineSchema.owner(savedRequester.get());
        return manualBatchRequester != null;
    }

    boolean targetActive() { return settings.target() > 0 && control.runState().repeat(); }

    boolean hasManualWork() {
        if (machine.networkControlled()) return machine.networkWorker().readyClaim();
        if (!control.runState().running() || control.runState().queuedBatches() == 0 || !machine.industrialStructureReady()) return false;
        var operation = machine.operations().operation(ReMatter.chemistry());
        if (operation == null) return false;
        boolean storage = machine.kind() != MachineKind.ANALYZER && !PreparationTier.isPreparation(machine.kind());
        var network = storage ? machine.matterNetwork(false) : null;
        var activeStore = network == null ? null : machine.activeNetworkInventory(network);
        return (network == null || (network.ready() && activeStore != null))
                && machine.operations().readiness(storage, activeStore, operation).equals("ready");
    }

    boolean configure(Player player, MachineSettings next) {
        if (machine.networkControlled()) return false;
        boolean reserveOnly = machine.kind().isEnergyReactor() || machine.kind() == MachineKind.PRIMAL_CONVERTER;
        if (!machine.networkLive() || player.isSpectator() || !machine.canAccess(player)) return false;
        if (!reserveOnly && (!machine.kind().processes() || machine.kind() == MachineKind.ANALYZER
                || PreparationTier.manual(machine.kind()))) return false;
        if (terminalStep != null && !terminalStep.mayCancel(player)) return false;
        if (next.networkReserve() != settings.networkReserve() && !machine.canManageSecurity(player)) return false;
        if (reserveOnly) {
            if (next.target() != 0 || !next.targetSubstance().isEmpty() || !next.ventedGases().isEmpty()) return false;
            if (next.equals(settings)) return true;
            settings = next;
            onActorConfigured(player);
            machine.setChanged();
            return true;
        }
        if (!next.ventedGases().equals(settings.ventedGases()) && !machine.canRemove(player)) return false;
        for (String gas : next.ventedGases()) {
            if (!ReMatter.chemistry().isKnown(SubstanceKey.of(gas, Phase.GAS))) return false;
        }
        boolean physical = machine.kind().synthesis() || PreparationTier.isPreparation(machine.kind());
        if (physical) {
            if (!next.targetSubstance().isEmpty()) return false;
            long maximum = machine.selectedId().startsWith(MachineChoices.FLUID_PREFIX)
                    ? MachineBlockEntity.TANK_CAPACITY : 64;
            if (next.target() > maximum) return false;
        } else if (next.target() > 0) {
            var op = machine.operations().operation(ReMatter.chemistry());
            if (op == null || next.targetSubstance().isEmpty() || !op.outputs().containsKey(SubstanceKey.of(next.targetSubstance(),
                    Phase.valueOf(next.targetPhase().toUpperCase(Locale.ROOT))))) return false;
        }
        boolean hadTarget = targetActive();
        boolean targetChanged = next.target() != settings.target()
                || !next.targetSubstance().equals(settings.targetSubstance())
                || !next.targetPhase().equals(settings.targetPhase());
        if (next.equals(settings)) return true;
        if (targetChanged) interruptTerminalStep();
        settings = next;
        machine.resetProgress();
        if (targetChanged) {
            if (next.target() > 0) {
                control.runState(MachineRunState.automatic());
                updateManualBatchRequester(player, true);
            } else if (hadTarget) {
                control.runState(MachineRunState.manual());
                if (work.progress == 0 && work.energyPaid == 0) manualBatchRequester = null;
            }
        }
        // Any effective setting change by a non-owner while work can continue (including active terminalStep,
        // manual queue after clearing a stale target, or Primal Reactor) must bind store access to that actor.
        if (!machine.ownedBy(player.getUUID()) && (control.runState().running() || control.runState().queuedBatches() > 0
                || targetActive() || terminalStep != null || machine.kind() == MachineKind.PRIMAL_REACTOR)) {
            manualBatchRequester = player.getUUID();
        }
        machine.setChanged();
        return true;
    }

    boolean cycleRedstoneMode(@Nullable Player actor) {
        if (!machine.networkLive() || !RedstoneMode.controllable(machine.kind())) return false;
        if (terminalStep != null && actor != null && !terminalStep.mayCancel(actor)) return false;
        RedstoneMode next = RedstoneMode.supportsPulse(machine.kind()) ? machine.redstoneMode().next() : machine.redstoneMode().stepSimple(true);
        machine.setRedstoneMode(next);
        if (actor != null && !machine.ownedBy(actor.getUUID()) && (control.runState().running() || targetActive())) {
            manualBatchRequester = actor.getUUID();
        }
        return true;
    }

    boolean toggleNetworkJobs(@Nullable Player actor) {
        if (!machine.networkLive() || !machine.supportsNetworkJobs()) return false;
        if (actor != null && (!machine.canManageSecurity(actor) || (terminalStep != null && !terminalStep.mayCancel(actor)))) return false;
        if (machine.networkControlled()) machine.networkWorker().release();
        networkJobs = !networkJobs;
        machine.setChanged();
        return true;
    }

    void toggleRunning(@Nullable Player actor) {
        if (terminalStep != null && actor != null && !terminalStep.mayCancel(actor)) return;
        if (machine.networkControlled()) return;
        if (control.runState().queuedBatches() == 0) updateManualBatchRequester(actor, !control.runState().running());
        else if (terminalStep == null && actor != null && !ownsQueue(actor)) return;
        control.toggleRunning();
        if (!control.runState().running() && work.progress == 0 && work.energyPaid == 0 && !targetActive()) clearManualBatchRequester();
    }

    /** A typed amount adds recipe executions to this exact selection without interrupting other work. */
    boolean queueBatches(Player actor, String expectedRecipe, long count) {
        if (!machine.networkLive() || actor.isSpectator() || !machine.canAccess(actor) || !machine.supportsBatchControl()
                || machine.networkControlled() || terminalStep != null || !machine.industrialStructureReady()) return false;
        var current = control.runState();
        var next = current.appendBatches(count);
        if (next.isEmpty() || !control.selectedId().equals(expectedRecipe)) return false;
        var selected = control.selectedChoice();
        if (selected == null || !selected.id().equals(expectedRecipe)) return false;
        boolean fresh = current.queuedBatches() == 0;
        if (fresh) {
            if (work.ticket != null || work.progress > 0 || work.energyPaid > 0 || work.restoredLanes > 0) return false;
            updateManualBatchRequester(actor, true);
        } else if (!ownsQueue(actor)) {
            return false;
        }
        control.runState(next.orElseThrow());
        machine.setChanged();
        return true;
    }

    private boolean ownsQueue(Player actor) {
        UUID id = actor.getUUID();
        return manualBatchRequester == null ? machine.ownedBy(id) : manualBatchRequester.equals(id);
    }

    boolean requestBatch(@Nullable Player actor) {
        if (machine.networkControlled()) return false;
        if (terminalStep != null && actor != null && !terminalStep.mayCancel(actor)) return false;
        if (terminalStep == null && actor != null && control.runState().queuedBatches() > 0 && !ownsQueue(actor)) return false;
        interruptTerminalStep();
        boolean starting = !control.runState().running() && work.progress == 0 && work.energyPaid == 0;
        if (!control.requestBatch()) return false;
        updateManualBatchRequester(actor, starting);
        return true;
    }

    boolean toggleRepeat(@Nullable Player actor) {
        if (machine.networkControlled()) return false;
        if (terminalStep != null && actor != null && !terminalStep.mayCancel(actor)) return false;
        interruptTerminalStep();
        boolean starting = !control.runState().running() && work.progress == 0 && work.energyPaid == 0;
        if (!control.toggleRepeat()) return false;
        updateManualBatchRequester(actor, starting);
        if (!control.runState().running() && work.progress == 0 && work.energyPaid == 0 && !targetActive()) manualBatchRequester = null;
        return true;
    }

    void onActorConfigured(@Nullable Player actor) {
        if (actor == null) return;
        if (!machine.ownedBy(actor.getUUID())) {
            manualBatchRequester = actor.getUUID();
        } else if (terminalStep == null) {
            manualBatchRequester = null;
        }
    }

    void clearManualBatchRequester() {
        if (control.runState().queuedBatches() == 0) manualBatchRequester = null;
    }

    boolean hasActiveTerminalStep() {
        return terminalStep != null;
    }

    private void updateManualBatchRequester(@Nullable Player actor, boolean startingFresh) {
        if (actor == null) return;
        UUID actorId = actor.getUUID();
        boolean isOwner = machine.ownedBy(actorId);
        if (isOwner) {
            if (startingFresh) manualBatchRequester = null;
        } else {
            // Non-owner manual starts/queues strictly bind store access to the requester until the queue drains.
            manualBatchRequester = actorId;
        }
    }

    boolean cancelJob(Player player) {
        if (!machine.canAccess(player) || (terminalStep != null && !terminalStep.mayCancel(player))) return false;
        return cancelJob();
    }

    boolean cancelJob() {
        if (!machine.networkLive() || machine.networkControlled()) return false;
        if (terminalStep != null) {
            var step = terminalStep;
            if (step.cancelParentJob()) return true;
            interruptTerminalStep();
            return true;
        }
        if (machine.supportsBatchControl()) {
            var state = control.runState();
            if (!state.repeat() && state.queuedBatches() == 0 && work.progress == 0 && work.energyPaid == 0) return false;
            control.cancel();
            manualBatchRequester = null;
            work.status = "awaiting_request";
            work.processedThisTick = false;
            machine.setChanged();
            return true;
        }
        if (!machine.kind().processes() || machine.kind() == MachineKind.PRIMAL_CONVERTER || PreparationTier.manual(machine.kind())) return false;
        if (machine.kind() == MachineKind.ANALYZER && machine.extensions().isResearchRunning()) return false;
        if (work.progress == 0 && work.energyPaid == 0) return false;
        machine.resetProgress();
        control.runState(control.runState().pause());
        work.status = "paused";
        work.processedThisTick = false;
        machine.setChanged();
        return true;
    }

    void select(int offset, @Nullable Player actor) {
        if (machine.networkControlled() || (terminalStep != null && actor != null && !terminalStep.mayCancel(actor))) return;
        String before = control.selectedId();
        control.select(offset);
        if (actor != null && !before.equals(control.selectedId())) {
            updateManualBatchRequester(actor, !control.runState().running() && work.progress == 0 && work.energyPaid == 0);
        }
    }

    boolean selectRecipe(String exactId, @Nullable Player actor) {
        if (machine.networkControlled() || (terminalStep != null && actor != null && !terminalStep.mayCancel(actor))) return false;
        String before = control.selectedId();
        if (!control.select(exactId)) return false;
        if (actor != null && !before.equals(control.selectedId())) {
            updateManualBatchRequester(actor, !control.runState().running() && work.progress == 0 && work.energyPaid == 0);
        }
        return true;
    }

    boolean applyCopiedSetup(Player player, ConfigurationCardData.MachineSetup setup, int applyMask, boolean allowSecurity,
                             MachineSideConfig sides, MachineStructureLink structure) {
        if (!(machine.getLevel() instanceof ServerLevel server) || !machine.networkLive() || player.isSpectator() || !machine.canAccess(player)) return false;
        var application = MachineCardApplication.resolve(machine, player, setup, applyMask, allowSecurity);
        if (!application.hasConfiguration()) {
            if (!application.security()) return false;
            boolean ok = machine.setSecurityMode(player, setup.securityMode());
            if (ok) {
                server.invalidateCapabilities(machine.getBlockPos());
                machine.sendClientUpdateNow();
                machine.setChanged();
            }
            return ok;
        }
        if (terminalStep != null && !terminalStep.mayCancel(player)) return false;
        machine.ensureRegistryLoaded();
        boolean portsChanged = application.sides() && sides.applyCopied(machine.kind(), setup.packedPorts());
        if (application.applyControls(machine, structure, player, setup)) manualBatchRequester = player.getUUID();
        if (application.security()) machine.setSecurityMode(player, setup.securityMode());
        if (portsChanged) {
            machine.touchObservations();
            MatterCableBlock.refreshLoadedAround(server, machine.getBlockPos());
        }
        server.invalidateCapabilities(machine.getBlockPos());
        machine.sendClientUpdateNow();
        machine.setChanged();
        return true;
    }

    boolean terminalStepConnected() {
        return terminalStep == null || terminalStep.connectedTo(machine);
    }

    void batchCommitted(long vented) {
        ventedTotal = vented > Long.MAX_VALUE - ventedTotal ? Long.MAX_VALUE : ventedTotal + vented;
        if (!machine.supportsBatchControl()) return;
        if (control.runState().running()) control.runState(control.runState().completed());
        if (terminalStep != null) {
            terminalStep.completedBatches++;
            if (control.runState().queuedBatches() == 0) {
                terminalStep.worker = null;
                terminalStep = null;
            }
        }
    }

    @Nullable Predicate<MachineBlockEntity> activeStoreFilter() {
        Predicate<MachineBlockEntity> stepFilter = terminalStep != null ? terminalStep::canUseStore : null;
        Predicate<MachineBlockEntity> manualFilter = null;
        if (manualBatchRequester != null && machine.getLevel() instanceof ServerLevel sl) {
            UUID requester = manualBatchRequester;
            manualFilter = store -> {
                ServerLevel storeLevel = store.getLevel() instanceof ServerLevel s ? s : sl;
                return TerminalJobCoordinator.canUseDevice(storeLevel, store.getBlockPos(), requester, store.networkOwner(), store.securityMode());
            };
        }
        if (stepFilter != null && manualFilter != null) return stepFilter.and(manualFilter);
        return stepFilter != null ? stepFilter : manualFilter;
    }

    long targetStockFor(@Nullable Player viewer) {
        if (settings.target() == 0) return 0;
        if (settings.targetSubstance().isEmpty()) {
            boolean fluid = machine.kind().synthesis() && machine.selectedId().startsWith(MachineChoices.FLUID_PREFIX);
            return fluid ? machine.fluids().getAmountAsLong(0) : machine.stack(1).getCount();
        }
        var network = machine.matterNetwork(false);
        if (!network.ready() || network.inventory() == null) return -1;
        var inv = viewer == null ? network.inventory() : network.telemetryInventory(machine.securityMode(), viewer);
        if (inv == null) return -1;
        return inv.amount(SubstanceKey.of(settings.targetSubstance(),
                Phase.valueOf(settings.targetPhase().toUpperCase(Locale.ROOT))));
    }

    TerminalDevicesPayload.Device terminalDevice(@Nullable Player viewer) {
        var choice = terminalChoice();
        var location = new DimPos(Objects.requireNonNull(machine.getLevel()).dimension(), machine.getBlockPos());
        int capacity = machine.parallelCapacity();
        return new TerminalDevicesPayload.Device(location, machine.kind(), work.status, choice == null ? "" : choice.id(),
                Math.min(work.progress, work.duration), work.duration,
                machine.supportsBatchControl() ? control.runState().queuedBatches() : 0, choice != null && canQueueFromTerminal(),
                settings.target(), targetStockFor(viewer), !settings.targetSubstance().isEmpty(),
                Math.min(machine.assignedBatches(), capacity), capacity,
                machine.customName());
    }

    boolean queueFromTerminal(String expectedRecipe, @Nullable Player actor) {
        var choice = terminalChoice();
        return choice != null && choice.id().equals(expectedRecipe) && canQueueFromTerminal() && requestBatch(actor);
    }

    private boolean canQueueFromTerminal() {
        var runState = control.runState();
        return !runState.repeat() && runState.queuedBatches() < MachineRunState.MAX_QUEUED_BATCHES;
    }

    private MachineChoices.@Nullable Choice terminalChoice() {
        if (!machine.supportsBatchControl() || machine.networkControlled()) return null;
        var choice = control.selectedChoice();
        return choice != null && choice.id().equals(control.selectedId()) ? choice : null;
    }

    int queuedBatchCount() {
        return machine.supportsBatchControl() ? control.runState().queuedBatches() : 0;
    }

    boolean dispatchTerminalBatches(TerminalJobCoordinator.StepRuntime step, int maxBatches) {
        if (terminalStep != null || step.worker != null || maxBatches <= 0 || !machine.supportsBatchControl()
                || machine.networkControlled() || !machine.industrialStructureReady() || !machine.redstoneAllowsWork()) return false;
        var run = control.runState();
        if (run.repeat() || run.queuedBatches() != 0 || !control.select(step.step.choiceId())) return false;
        int count = Math.min(maxBatches, TERMINAL_DISPATCH_LIMIT);
        control.runState(new MachineRunState(false, true, count));
        manualBatchRequester = null;
        terminalStep = step;
        step.worker = machine;
        machine.setChanged();
        return true;
    }

    void interruptTerminalStep() {
        if (terminalStep != null) releaseTerminalStep(terminalStep);
    }

    void releaseTerminalStep(TerminalJobCoordinator.StepRuntime expected) {
        if (expected != terminalStep) return;
        terminalStep = null;
        expected.worker = null;
        control.runState(MachineRunState.manual());
        if (!targetActive()) manualBatchRequester = null;
        machine.resetProgress();
        work.processedThisTick = false;
        machine.setChanged();
    }
}
