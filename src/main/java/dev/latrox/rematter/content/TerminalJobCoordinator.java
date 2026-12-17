package dev.latrox.rematter.content;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.EnvironmentSource;
import dev.latrox.rematter.chemistry.FluidProfile;
import dev.latrox.rematter.chemistry.MaterialProfile;
import dev.latrox.rematter.chemistry.MatterNetworkInventory;
import dev.latrox.rematter.chemistry.ProcessRecipe;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.research.ResearchConfig;
import dev.latrox.rematter.research.ResearchService;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.ToLongFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.jspecify.annotations.Nullable;

/**
 * Live, non-escrowing multi-step batch dispatcher for Matter Terminals (wired and wireless).
 * Holds zero resources; every step queues finite batches directly onto online network workers
 * as upstream intermediates arrive in network storage.
 */
@EventBusSubscriber(modid = ReMatter.MOD_ID)
public final class TerminalJobCoordinator {
    public static final int MAX_ACTIVE_JOBS_PER_OWNER = 8;
    private static final int TICK_INTERVAL = 5;

    private static final Map<MinecraftServer, Map<UUID, List<ActiveJob>>> JOBS = new IdentityHashMap<>();
    private static final AtomicInteger NEXT_JOB_ID = new AtomicInteger(1);

    public record JobSummary(
            int jobId,
            TerminalBatchPlanner.TargetKind targetKind,
            String targetId,
            String phase,
            int requestedBatches,
            int completedSteps,
            int totalSteps,
            int completedBatches,
            int totalBatches,
            String status) {}

    /** A live lease for one step. Only an authoritative, paid worker commit advances it. */
    static final class StepRuntime {
        final ActiveJob job;
        final TerminalBatchPlanner.PlanStep step;
        int completedBatches;
        @Nullable MachineBlockEntity worker;

        StepRuntime(ActiveJob job, TerminalBatchPlanner.PlanStep step) {
            this.job = job;
            this.step = step;
        }

        boolean done() { return completedBatches == step.batches(); }

        boolean connectedTo(MachineBlockEntity candidate) {
            if (worker != candidate || !job.level.isLoaded(job.anchorPos)) return false;
            var network = resolveAnchorNetwork(job.level, job.anchorPos, job.owner);
            return network != null && network.ready() && network.hasWorker(candidate)
                    && job.mayOperateSource(job.source()) && job.canUse(candidate) && canRunStep(candidate, ReMatter.chemistry(), this);
        }

        void release() {
            if (worker != null) worker.releaseTerminalStep(this);
        }

        boolean canUseStore(MachineBlockEntity store) {
            return job.canUse(store);
        }

        boolean mayCancel(Player player) { return job.mayManage(player); }

        boolean cancelParentJob() {
            return TerminalJobCoordinator.cancel(job.level, job.owner, job.jobId);
        }
    }

    static final class ActiveJob {
        final int jobId;
        final ServerLevel level;
        final BlockPos anchorPos;
        final UUID owner;
        final UUID requester;
        final TerminalBatchPlanner.TargetKind targetKind;
        final String targetId;
        final String phase;
        final int requestedBatches;
        final List<StepRuntime> steps;
        String status = "working";

        ActiveJob(
                int jobId,
                ServerLevel level,
                BlockPos anchorPos,
                UUID owner, UUID requester,
                TerminalBatchPlanner.TargetKind targetKind,
                String targetId,
                String phase,
                int requestedBatches,
                List<TerminalBatchPlanner.PlanStep> plannedSteps) {
            this.jobId = jobId;
            this.level = level;
            this.anchorPos = anchorPos.immutable();
            this.owner = owner;
            this.requester = requester;
            this.targetKind = targetKind;
            this.targetId = targetId;
            this.phase = phase;
            this.requestedBatches = requestedBatches;
            this.steps = plannedSteps.stream().map(step -> new StepRuntime(this, step)).toList();
        }

        @Nullable BlockEntity source() {
            if (!level.isLoaded(anchorPos)) return null;
            var be = level.getBlockEntity(anchorPos);
            if (be instanceof MachineBlockEntity terminal && terminal.kind() == MachineKind.TERMINAL
                    && owner.equals(terminal.networkOwner())) return terminal;
            if (be instanceof WirelessAccessPointBlockEntity ap && owner.equals(ap.owner())) return ap;
            return null;
        }

        boolean mayManage(Player viewer) {
            if (!requester.equals(viewer.getUUID()) && !MachineAccess.canManage(owner, viewer)) return false;
            var source = source();
            return source instanceof MachineBlockEntity terminal && terminal.canAccess(viewer)
                    || source instanceof WirelessAccessPointBlockEntity ap && ap.canAccess(viewer);
        }

        boolean visibleFrom(TerminalAnchor anchor, ServerPlayer viewer, boolean verifyRoute) {
            if (!mayManage(viewer)) return false;
            var source = source();
            return (anchor instanceof TerminalAnchor.Wired wired && source == wired.terminal())
                    || (anchor instanceof TerminalAnchor.Wireless wireless && source == wireless.accessPoint())
                    || anchor.matterNetwork(verifyRoute).memberEntities().contains(source);
        }

        boolean canUse(MachineBlockEntity worker) {
            ServerLevel workerLevel = worker.getLevel() instanceof ServerLevel sl ? sl : level;
            return canUseDevice(workerLevel, worker.getBlockPos(), requester, worker.networkOwner(), worker.securityMode());
        }

        boolean mayOperateSource(@Nullable BlockEntity source) {
            if (source instanceof MachineBlockEntity terminal) return canUse(terminal);
            if (source instanceof WirelessAccessPointBlockEntity ap) {
                ServerLevel apLevel = ap.getLevel() instanceof ServerLevel sl ? sl : level;
                return canUseDevice(apLevel, ap.getBlockPos(), requester, ap.owner(), ap.securityMode());
            }
            return false;
        }

        JobSummary summary() {
            int doneSteps = 0;
            int doneBatches = 0;
            int totalBatches = 0;
            for (StepRuntime s : steps) {
                if (s.done()) doneSteps++;
                doneBatches += Math.min(s.completedBatches, s.step.batches());
                totalBatches += s.step.batches();
            }
            return new JobSummary(
                    jobId,
                    targetKind,
                    targetId,
                    phase,
                    requestedBatches,
                    doneSteps,
                    steps.size(),
                    doneBatches,
                    totalBatches,
                    status);
        }
    }

    private TerminalJobCoordinator() {}

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        var jobs = JOBS.remove(event.getServer());
        if (jobs != null) jobs.values().forEach(list -> list.forEach(job -> job.steps.forEach(StepRuntime::release)));
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (server.getTickCount() % TICK_INTERVAL != 0) return;
        tickServer(server);
    }

    public static void tickServer(MinecraftServer server) {
        var byOwner = JOBS.get(server);
        if (byOwner == null || byOwner.isEmpty()) return;
        ChemistryRegistry chemistry = ReMatter.chemistry();
        Iterator<Map.Entry<UUID, List<ActiveJob>>> ownerIt = byOwner.entrySet().iterator();
        while (ownerIt.hasNext()) {
            List<ActiveJob> list = ownerIt.next().getValue();
            list.removeIf(job -> tickJob(job, chemistry));
            if (list.isEmpty()) ownerIt.remove();
        }
    }

    public static TerminalBatchPlanner.NetworkContext buildNetworkContext(
            ServerLevel level, UUID owner, @Nullable ServerPlayer player, MachineMatterNetwork network) {
        return buildNetworkContext(level, owner, player, network, SecurityMode.PUBLIC);
    }

    public static TerminalBatchPlanner.NetworkContext buildNetworkContext(
            ServerLevel level, UUID owner, @Nullable ServerPlayer player, MachineMatterNetwork network, SecurityMode anchorMode) {
        MinecraftServer server = level.getServer();
        Map<SubstanceKey, Long> stock = new HashMap<>();
        MatterNetworkInventory inv = !network.ready() ? null
                : player != null ? network.telemetryInventory(anchorMode, player)
                : network.telemetryInventory(store -> {
                    ServerLevel sl = store.getLevel() instanceof ServerLevel s ? s : level;
                    return canUseDevice(sl, store.getBlockPos(), owner, store.networkOwner(), store.securityMode());
                });
        if (inv != null) {
            inv.contents().forEach(stock::put);
        }
        Set<MachineKind> onlineKinds = EnumSet.noneOf(MachineKind.class);
        Set<TerminalBatchPlanner.EnvironmentWorker> environmentWorkers = new HashSet<>();
        List<TerminalBatchPlanner.TransmutationWorker> transmutationWorkers = new ArrayList<>();
        List<TerminalBatchPlanner.ChemicalWorker> chemicalWorkers = new ArrayList<>();
        String dimId = level.dimension().identifier().toString();
        Map<String, Set<String>> probesByDimension = new HashMap<>();
        Set<String> allBiomeTags = new HashSet<>();
        for (EnvironmentSource src : ReMatter.chemistry().environmentSources()) {
            allBiomeTags.addAll(src.biomeTags());
            if (src.deepExtraction()) {
                for (String dimension : src.dimensions()) {
                    probesByDimension.computeIfAbsent(dimension, unused -> new HashSet<>()).add(src.probeBelow());
                }
            }
        }
        int maxField = 0;
        int maxPressure = 1;
        var workers = network.workers().stream().filter(TerminalJobCoordinator::eligibleTerminalWorker)
                .filter(worker -> {
                    ServerLevel wl = worker.getLevel() instanceof ServerLevel sl ? sl : level;
                    if (player != null) {
                        return worker.canAccess(player) && wl.mayInteract(player, worker.getBlockPos());
                    }
                    return canUseDevice(wl, worker.getBlockPos(), owner, worker.networkOwner(), worker.securityMode());
                }).toList();
        for (MachineBlockEntity worker : workers) {
            onlineKinds.add(worker.kind());
            if (MachineRouting.environmentSources(worker.kind()) && worker.getLevel() != null) {
                String dimension = worker.getLevel().dimension().identifier().toString();
                boolean extractor = worker.kind() == MachineKind.DEEP_EXTRACTOR;
                Set<String> probes = new HashSet<>();
                if (extractor) {
                    for (String probe : probesByDimension.getOrDefault(dimension, Set.of())) {
                        if (worker.hasProbeBelow(probe)) probes.add(probe);
                    }
                }
                Set<String> workerTags = new HashSet<>();
                for (String tag : allBiomeTags) {
                    if (worker.hasBiomeTag(tag)) workerTags.add(tag);
                }
                environmentWorkers.add(new TerminalBatchPlanner.EnvironmentWorker(
                        worker.kind(), dimension, !extractor && worker.hasOpenAirAccess(), probes,
                        worker.biomeId(), workerTags, worker.getBlockPos().getY()));
            }
            if (worker.kind() == MachineKind.INDUSTRIAL_REACTOR) {
                int field = IndustrialStructure.inspect(worker).performance().field();
                maxField = Math.max(maxField, field);
                chemicalWorkers.add(new TerminalBatchPlanner.ChemicalWorker(worker.kind(), field, worker.installedCatalystId()));
            } else if (worker.kind() == MachineKind.REACTOR) {
                chemicalWorkers.add(new TerminalBatchPlanner.ChemicalWorker(worker.kind(), 0, worker.installedCatalystId()));
            } else if (worker.kind() == MachineKind.TRANSMUTATION_REACTOR) {
                transmutationWorkers.add(new TerminalBatchPlanner.TransmutationWorker(
                        IndustrialStructure.inspect(worker).performance().field(), worker.installedCatalystId()));
            }
            if (worker.kind().synthesis()) {
                maxPressure = Math.max(maxPressure, worker.crystallizationTier());
            }
        }
        boolean researchOn = ResearchConfig.enabled();
        Set<SubstanceKey> knownSubs = researchOn && ResearchService.available(server)
                ? ResearchService.knownSubstances(server, owner)
                : Set.of();
        return new TerminalBatchPlanner.NetworkContext(
                stock,
                onlineKinds,
                maxField,
                maxPressure,
                dimId,
                environmentWorkers,
                id -> !researchOn || (ResearchService.available(server) && ResearchService.allowsSynthesis(server, owner, id)),
                key -> !researchOn || knownSubs.contains(key),
                (kind, choice, advancement) -> {
                    if (!MachineProgression.allows(level, owner, advancement)) return false;
                    boolean hasCapableWorker = false;
                    for (var worker : workers) {
                        if (!supportsProduction(worker, ReMatter.chemistry(), kind, choice)) continue;
                        hasCapableWorker = true;
                        if (worker.progressAllows(advancement)) return true;
                    }
                    // If the hardware itself is missing, let the planner report that requirement.
                    return !hasCapableWorker;
                },
                transmutationWorkers,
                chemicalWorkers);
    }

    static int submit(
            ServerLevel level,
            BlockPos anchorPos,
            UUID owner,
            TerminalBatchPlanner.TargetKind targetKind,
            String targetId,
            String phase,
            int requestedBatches,
            TerminalBatchPlanner.PlanResult plan) {
        return submit(level, anchorPos, owner, owner, targetKind, targetId, phase, requestedBatches, plan);
    }

    static int submit(ServerLevel level, BlockPos anchorPos, UUID owner, UUID requester,
                      TerminalBatchPlanner.TargetKind targetKind, String targetId, String phase,
                      int requestedBatches, TerminalBatchPlanner.PlanResult plan) {
        ActiveJob job = reserveJob(level, anchorPos, owner, requester, targetKind, targetId, phase, requestedBatches, plan);
        if (job == null) return -1;
        activateJob(job);
        return job.jobId;
    }

    /** Reserves a job slot in memory with zero external callbacks (no advancement events or ticks). */
    static @Nullable ActiveJob reserveJob(ServerLevel level, BlockPos anchorPos, UUID owner, UUID requester,
                                          TerminalBatchPlanner.TargetKind targetKind, String targetId, String phase,
                                          int requestedBatches, TerminalBatchPlanner.PlanResult plan) {
        if (!plan.executable()) return null;
        var byOwner = JOBS.computeIfAbsent(level.getServer(), ignored -> new HashMap<>());
        List<ActiveJob> list = byOwner.computeIfAbsent(owner, ignored -> new ArrayList<>());
        if (list.size() >= MAX_ACTIVE_JOBS_PER_OWNER) return null;
        int id = NEXT_JOB_ID.getAndIncrement();
        ActiveJob job = new ActiveJob(id, level, anchorPos, owner, requester, targetKind, targetId, phase, requestedBatches, plan.steps());
        list.add(job);
        return job;
    }

    /** Releases a previously reserved job before activation without emitting external callbacks. */
    static void abortReservedJob(ActiveJob job) {
        var byOwner = JOBS.get(job.level.getServer());
        if (byOwner == null) return;
        List<ActiveJob> list = byOwner.get(job.owner);
        if (list != null) list.remove(job);
    }

    /** Activates a reserved job after all physical item transfers are committed. */
    static void activateJob(ActiveJob job) {
        dev.latrox.rematter.guide.GuidanceProgress.award(job.level, job.requester, dev.latrox.rematter.guide.GuidanceEvent.ROUTE_PLANNER);
        tickJob(job, ReMatter.chemistry());
    }

    static boolean cancel(TerminalAnchor anchor, ServerPlayer viewer, int jobId) {
        if (!TerminalNetwork.isValidAnchor(anchor, viewer)) return false;
        for (var job : ownerJobs(viewer.level(), anchor.owner())) {
            if (job.jobId == jobId && job.visibleFrom(anchor, viewer, true)) return cancel(job.level, job.owner, jobId);
        }
        return false;
    }

    static boolean cancel(ServerLevel level, UUID owner, int jobId) {
        var byOwner = JOBS.get(level.getServer());
        if (byOwner == null) return false;
        List<ActiveJob> list = byOwner.get(owner);
        if (list == null) return false;
        for (Iterator<ActiveJob> it = list.iterator(); it.hasNext(); ) {
            ActiveJob job = it.next();
            if (job.jobId == jobId) {
                job.steps.forEach(StepRuntime::release);
                it.remove();
                return true;
            }
        }
        return false;
    }

    private static List<ActiveJob> ownerJobs(ServerLevel level, UUID owner) {
        var byOwner = JOBS.get(level.getServer());
        return byOwner == null ? List.of() : byOwner.getOrDefault(owner, List.of());
    }

    static List<JobSummary> jobsFor(TerminalAnchor anchor, ServerPlayer viewer) {
        if (!TerminalNetwork.isValidAnchor(anchor, viewer)) return List.of();
        return ownerJobs(viewer.level(), anchor.owner()).stream()
                .filter(job -> job.visibleFrom(anchor, viewer, false)).map(ActiveJob::summary).toList();
    }

    static List<JobSummary> jobsFor(ServerLevel level, UUID owner) {
        return ownerJobs(level, owner).stream().map(ActiveJob::summary).toList();
    }

    private static boolean tickJob(ActiveJob job, ChemistryRegistry chemistry) {
        if (job.steps.stream().allMatch(StepRuntime::done)) return true;
        if (!job.level.isLoaded(job.anchorPos)) {
            job.steps.forEach(StepRuntime::release);
            job.status = "network_unloaded";
            return false;
        }
        var source = job.source();
        if (source == null) {
            job.steps.forEach(StepRuntime::release);
            return true; // The loaded anchor was removed or changed owner.
        }
        if (!job.mayOperateSource(source)) {
            job.steps.forEach(StepRuntime::release);
            job.status = "waiting_worker";
            return false;
        }
        MachineMatterNetwork network = resolveAnchorNetwork(job.level, job.anchorPos, job.owner);
        if (network == null || !network.ready() || network.inventory() == null) {
            job.steps.forEach(StepRuntime::release);
            job.status = network == null ? "network_invalid" : network.status();
            return false;
        }
        MatterNetworkInventory inventory = network.telemetryInventory(job::canUse);
        if (inventory == null) {
            job.steps.forEach(StepRuntime::release);
            job.status = "no_storage";
            return false;
        }

        boolean anyInFlight = false;
        String blockedReason = null;
        for (StepRuntime rt : job.steps) {
            if (rt.worker != null && (!network.hasWorker(rt.worker) || !job.canUse(rt.worker)
                    || !canRunStep(rt.worker, chemistry, rt))) rt.release();
            if (rt.done()) continue;
            if (rt.worker != null) {
                anyInFlight = true;
                continue;
            }

            int remainingToDispatch = rt.step.batches() - rt.completedBatches;
            int affordable = affordableBatches(chemistry, inventory, rt.step, remainingToDispatch);
            if (affordable <= 0) {
                if (blockedReason == null) blockedReason = "waiting_inputs";
                continue;
            }
            MachineBlockEntity worker = selectWorker(network, chemistry, rt);
            if (worker == null) {
                if (blockedReason == null) blockedReason = waitingForWorker(network, chemistry, rt);
                continue;
            }
            if (worker.dispatchTerminalBatches(rt, affordable)) anyInFlight = true;
        }
        job.status = anyInFlight ? "working" : (blockedReason != null ? blockedReason : "working");
        return false;
    }

    private static int affordableBatches(
            ChemistryRegistry chemistry,
            MatterNetworkInventory inventory,
            TerminalBatchPlanner.PlanStep step,
            int maxBatches) {
        return affordableBatches(chemistry, inventory::amount, step, maxBatches);
    }

    static int affordableBatches(
            ChemistryRegistry chemistry,
            ToLongFunction<SubstanceKey> available,
            TerminalBatchPlanner.PlanStep step,
            int maxBatches) {
        Map<SubstanceKey, Long> inputs = switch (step.kind()) {
            case ENVIRONMENT -> Map.of();
            case PROCESS -> chemistry.recipe(SubstanceId.parse(step.choiceId()))
                    .map(ProcessRecipe::inputs)
                    .orElse(null);
            case SYNTHESIS_ITEM -> chemistry.profile(step.choiceId())
                    .map(MaterialProfile::synthesisMatter)
                    .orElse(null);
            case SYNTHESIS_FLUID -> {
                String fluidId = step.choiceId().startsWith(MachineChoices.FLUID_PREFIX)
                        ? step.choiceId().substring(MachineChoices.FLUID_PREFIX.length())
                        : step.choiceId();
                yield chemistry.fluidProfile(fluidId).map(FluidProfile::matter).orElse(null);
            }
        };
        if (inputs == null) return 0;
        if (inputs.isEmpty()) return maxBatches;
        long limit = maxBatches;
        for (var entry : inputs.entrySet()) {
            long avail = available.applyAsLong(entry.getKey());
            long possible = avail / entry.getValue();
            limit = Math.min(limit, possible);
            if (limit <= 0) return 0;
        }
        return (int) limit;
    }

    private static @Nullable MachineBlockEntity selectWorker(
            MachineMatterNetwork network, ChemistryRegistry chemistry, StepRuntime rt) {
        MachineBlockEntity fallback = null;
        for (MachineBlockEntity worker : network.workers()) {
            if (worker.queuedBatchCount() != 0 || !rt.job.canUse(worker) || !canRunStep(worker, chemistry, rt)) continue;
            if (worker.selectedId().equals(rt.step.choiceId())) return worker;
            if (fallback == null || worker.kind() == rt.step.preferredMachine()) {
                fallback = worker;
            }
        }
        return fallback;
    }

    static boolean eligibleTerminalWorker(MachineBlockEntity worker) {
        return worker.supportsBatchControl()
                && !worker.networkControlled()
                && worker.industrialStructureReady()
                && worker.redstoneAllowsWork()
                && !worker.runState().repeat();
    }

    private static boolean canRunStep(
            MachineBlockEntity worker, ChemistryRegistry chemistry, StepRuntime runtime) {
        var step = runtime.step;
        if (!eligibleTerminalWorker(worker)) {
            return false;
        }
        if (step.kind() == TerminalBatchPlanner.StepKind.ENVIRONMENT) {
            var source = chemistry.environmentSource(SubstanceId.parse(step.choiceId())).orElse(null);
            return source != null && MachineRouting.supportsSource(worker.kind(), source) && worker.getLevel() != null
                    && worker.matchesEnvironment(source);
        }
        if (!supportsProduction(worker, chemistry, step.kind(), step.choiceId())) return false;
        String advancement;
        if (step.kind() == TerminalBatchPlanner.StepKind.PROCESS) {
            advancement = chemistry.recipe(SubstanceId.parse(step.choiceId())).orElseThrow().requiresAdvancement();
        } else {
            String id = synthesisTarget(step.choiceId());
            if (!worker.researchAllows(id)) return false;
            advancement = chemistry.synthesisPolicy().requirement(id).advancement();
        }
        return advancement.isEmpty() || (MachineProgression.allows(runtime.job.level, runtime.job.owner, advancement)
                && worker.progressAllows(advancement));
    }

    private static boolean supportsProduction(MachineBlockEntity worker, ChemistryRegistry chemistry,
                                              TerminalBatchPlanner.StepKind kind, String choice) {
        if (kind == TerminalBatchPlanner.StepKind.PROCESS) {
            var recipe = chemistry.recipe(SubstanceId.parse(choice)).orElse(null);
            return recipe != null && MachineRouting.supports(worker.kind(), recipe) && worker.allowsProcess(recipe);
        }
        String id = synthesisTarget(choice);
        return worker.kind().synthesis() && chemistry.synthesisPolicy().allowsMachine(id, worker.kind().id())
                && chemistry.synthesisPolicy().requirement(id).tier() <= worker.crystallizationTier();
    }

    private static String synthesisTarget(String choice) {
        return choice.startsWith(MachineChoices.FLUID_PREFIX) ? choice.substring(MachineChoices.FLUID_PREFIX.length()) : choice;
    }

    private static String waitingForWorker(MachineMatterNetwork network, ChemistryRegistry chemistry, StepRuntime rt) {
        if (rt.step.kind() != TerminalBatchPlanner.StepKind.ENVIRONMENT) return "waiting_worker";
        var source = chemistry.environmentSource(SubstanceId.parse(rt.step.choiceId())).orElse(null);
        if (source == null) return "waiting_worker";
        boolean missingSite = false;
        for (var worker : network.workers()) {
            if (!rt.job.canUse(worker) || !eligibleTerminalWorker(worker) || !MachineRouting.supportsSource(worker.kind(), source)
                    || worker.getLevel() == null || !source.dimensions().contains(worker.getLevel().dimension().identifier().toString())) continue;
            if (canRunStep(worker, chemistry, rt)) return "waiting_worker";
            missingSite = true;
        }
        return missingSite ? (source.deepExtraction() ? "requires_probe_target" : "requires_open_air") : "waiting_worker";
    }

    private static @Nullable MachineMatterNetwork resolveAnchorNetwork(
            ServerLevel level, BlockPos pos, UUID owner) {
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof MachineBlockEntity terminal
                && terminal.kind() == MachineKind.TERMINAL
                && terminal.networkLive()
                && Objects.equals(terminal.networkOwner(), owner)) {
            return terminal.matterNetwork(false);
        }
        if (be instanceof WirelessAccessPointBlockEntity ap
                && ap.networkLive()
                && ap.powered()
                && Objects.equals(ap.owner(), owner)) {
            return ap.matterNetwork(false);
        }
        return null;
    }

    static boolean canUseDevice(ServerLevel targetLevel, BlockPos pos, UUID actor, @Nullable UUID deviceOwner, SecurityMode mode) {
        if (!targetLevel.getWorldBorder().isWithinBounds(pos)) return false;
        var server = targetLevel.getServer();
        var online = server.getPlayerList().getPlayer(actor);
        if (online != null) {
            return targetLevel.mayInteract(online, pos) && MachineAccess.allows(targetLevel, deviceOwner, mode, online);
        }
        int spawnRadius = server instanceof net.minecraft.server.dedicated.DedicatedServer dedicated ? dedicated.spawnProtectionRadius() : 0;
        var respawn = targetLevel.getRespawnData();
        if (spawnRadius > 0 && targetLevel.dimension() == respawn.dimension()
                && !server.getPlayerList().getOps().isEmpty()
                && !server.getPlayerList().isOp(new net.minecraft.server.players.NameAndId(actor, ""))) {
            int dx = Math.abs(pos.getX() - respawn.pos().getX());
            int dz = Math.abs(pos.getZ() - respawn.pos().getZ());
            if (Math.max(dx, dz) <= spawnRadius) return false;
        }
        boolean trusted = mode == SecurityMode.TRUSTED && MachineAccess.isTrusted(targetLevel, deviceOwner, actor);
        return MachineAccess.allows(deviceOwner, mode, actor, false, false, trusted);
    }
}
