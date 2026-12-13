package dev.latrox.rematter.content;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.NetworkStockRulesSavedData.StandingRule;
import dev.latrox.rematter.content.TerminalBatchPlanner.TargetKind;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * Evaluates central Standing Rules for loaded Matter Terminals and dispatches non-escrowing
 * TerminalJobCoordinator batches onto idle, network-job-enabled workers whenever connected
 * Matter Network substance stock falls below target.
 * Deduplicates evaluations per network and bounds planning work per cycle.
 */
public final class NetworkStockRuleOrchestrator {
    private static final long EVAL_INTERVAL_TICKS = 40L;
    private static final long STALE_ENTRY_TICKS = 1_200L;
    private static final int MAX_CACHED_NETWORKS_PER_SERVER = 256;
    private static final int MAX_PLANS_PER_CYCLE = 8;

    private record NetworkEvalState(long lastEvalTick, int cursor) {}

    // Keys are weak MinecraftServer refs; values contain strictly Strings + primitives (zero back-references to Server/Level/BE).
    private static final Map<MinecraftServer, Map<String, NetworkEvalState>> NETWORK_STATES = new WeakHashMap<>();

    private NetworkStockRuleOrchestrator() {}

    static int cachedNetworkCount(MinecraftServer server) {
        synchronized (NETWORK_STATES) {
            var map = NETWORK_STATES.get(server);
            return map == null ? 0 : map.size();
        }
    }

    public static void tickTerminal(MachineBlockEntity terminal) {
        if (!(terminal.getLevel() instanceof ServerLevel server)) return;
        tickTerminalAt(terminal, server.getGameTime());
    }

    static void tickTerminalAt(MachineBlockEntity terminal, long tick) {
        if (terminal.kind() != MachineKind.TERMINAL || !(terminal.getLevel() instanceof ServerLevel server)) return;
        UUID owner = terminal.networkOwner();
        if (owner == null) return;
        if (Math.floorMod(tick + terminal.getBlockPos().asLong(), EVAL_INTERVAL_TICKS) != 0L) return;

        var minecraftServer = server.getServer();
        var rules = NetworkStockRulesSavedData.get(minecraftServer).rules(owner);
        if (rules.isEmpty()) return;

        var network = terminal.matterNetwork(false);
        if (!network.ready() || network.inventory() == null) return;

        // Deduplicate across multiple Terminals on the same Matter Network: evaluate at most once per interval.
        String netKey = network.orchestratorKey();
        int startCursor;
        synchronized (NETWORK_STATES) {
            var perNet = NETWORK_STATES.computeIfAbsent(minecraftServer, ignored -> new HashMap<>());
            if (perNet.size() >= 64) {
                perNet.values().removeIf(s -> tick < s.lastEvalTick || tick - s.lastEvalTick > STALE_ENTRY_TICKS);
                if (perNet.size() >= MAX_CACHED_NETWORKS_PER_SERVER) {
                    perNet.clear();
                }
            }
            var prev = perNet.get(netKey);
            if (prev != null && tick >= prev.lastEvalTick && tick - prev.lastEvalTick < EVAL_INTERVAL_TICKS) {
                return;
            }
            startCursor = prev == null ? 0 : prev.cursor;
            perNet.put(netKey, new NetworkEvalState(tick, startCursor));
        }
        int nextCursor = evaluateInternal(terminal, server, owner, network, rules, startCursor, MAX_PLANS_PER_CYCLE, new int[1]);
        synchronized (NETWORK_STATES) {
            var perNet = NETWORK_STATES.get(minecraftServer);
            if (perNet != null) {
                perNet.put(netKey, new NetworkEvalState(tick, nextCursor));
            }
        }
    }

    /** Evaluates standing rules immediately (also callable directly from tests). Returns number of jobs dispatched. */
    public static int evaluateNow(MachineBlockEntity terminal, ServerLevel server, UUID owner) {
        var rules = NetworkStockRulesSavedData.get(server.getServer()).rules(owner);
        if (rules.isEmpty()) return 0;
        var network = terminal.matterNetwork(false);
        if (!network.ready() || network.inventory() == null) return 0;
        int[] dispatched = {0};
        evaluateInternal(terminal, server, owner, network, rules, 0, NetworkStockRulesSavedData.MAX_RULES_PER_OWNER, dispatched);
        return dispatched[0];
    }

    private static int evaluateInternal(
            MachineBlockEntity terminal, ServerLevel server, UUID owner,
            MachineMatterNetwork network, java.util.List<StandingRule> rules,
            int startCursor, int maxPlans, int[] dispatchedOut) {
        if (rules.isEmpty()) return 0;

        var activeJobs = TerminalJobCoordinator.jobsFor(server, owner);
        if (activeJobs.size() >= TerminalJobCoordinator.MAX_ACTIVE_JOBS_PER_OWNER) return startCursor % rules.size();

        ChemistryRegistry chemistry = ReMatter.chemistry();
        TerminalBatchPlanner.NetworkContext ctx = null;
        int dispatched = 0;
        int plansRun = 0;
        int count = rules.size();
        int idx = Math.floorMod(startCursor, count);
        int scanned = 0;

        while (scanned < count && plansRun < maxPlans) {
            StandingRule rule = rules.get(idx);
            idx = (idx + 1) % count;
            scanned++;

            if (!rule.enabled() || !rule.valid() || rule.targetKind() != TargetKind.SUBSTANCE) continue;
            if (activeJobs.size() + dispatched >= TerminalJobCoordinator.MAX_ACTIVE_JOBS_PER_OWNER) break;

            boolean alreadyRunning = activeJobs.stream().anyMatch(j ->
                    j.targetKind() == rule.targetKind()
                            && j.targetId().equals(rule.targetId())
                            && j.phase().equals(rule.phase()));
            if (alreadyRunning) continue;

            long currentStock = observeStock(network, rule);
            if (currentStock < 0L || currentStock >= rule.minStock()) continue;

            if (ctx == null) {
                ctx = TerminalJobCoordinator.buildNetworkContext(server, owner, null, network);
            }
            plansRun++;
            var plan = TerminalBatchPlanner.plan(chemistry, rule.targetKind(), rule.targetId(), rule.phase(), rule.batchSize(), ctx);
            if (!plan.executable()) continue;
            int id = TerminalJobCoordinator.submit(
                    server, terminal.getBlockPos(), owner,
                    rule.targetKind(), rule.targetId(), rule.phase(), rule.batchSize(), plan);
            if (id > 0) dispatched++;
        }
        dispatchedOut[0] = dispatched;
        return idx;
    }

    /**
     * Observes authoritative connected Matter Network stock for substance standing rules.
     * Non-substance targets return -1 so external auto-eject buffers cannot cause runaway crafting.
     */
    public static long observeStock(MachineMatterNetwork network, StandingRule rule) {
        if (rule.targetKind() != TargetKind.SUBSTANCE) return -1L;
        var inv = network.ready() ? network.inventory() : null;
        if (inv == null) return -1L;
        try {
            var key = new SubstanceKey(SubstanceId.parse(rule.targetId()), Phase.valueOf(rule.phase().toUpperCase(Locale.ROOT)));
            return inv.amount(key);
        } catch (IllegalArgumentException invalid) {
            return -1L;
        }
    }
}
