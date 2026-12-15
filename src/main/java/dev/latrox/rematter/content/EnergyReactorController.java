package dev.latrox.rematter.content;

import com.google.gson.JsonObject;
import dev.latrox.rematter.chemistry.MatterNetworkInventory;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.generation.CrystalFuelData;
import dev.latrox.rematter.network.MachineActionPayload;
import dev.latrox.rematter.primal.PrimalCells;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.transfer.access.ItemAccess;
import net.neoforged.neoforge.transfer.energy.EnergyHandler;
import net.neoforged.neoforge.transfer.energy.EnergyHandlerUtil;
import net.neoforged.neoforge.transfer.item.VanillaContainerWrapper;
import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jspecify.annotations.Nullable;

/** Fuel selection, coolant, flux, generation and output of a formed Energy Reactor. */
final class EnergyReactorController {
    private final MachineBlockEntity machine;
    private boolean chargingSlot;

    private final MachineFuelBatch batch;
    private final PrimalCells.Journal primal;
    private final MachineEnergyDistribution distribution;
    private long reactorEnergy, reactorLastGenRate, reactorLastOutRate, reactorTickOut;
    private long reactorRateTick = Long.MIN_VALUE;
    private int reactorFlux;
    private EnergyReactorRecipes.FuelMode reactorFuelMode = EnergyReactorRecipes.FuelMode.CRYSTAL;
    private EnergyReactorRecipes.MatterFuelFilter reactorMatterFilter = EnergyReactorRecipes.MatterFuelFilter.AUTO;
    private EnergyReactorRecipes.CoolantMode reactorCoolantMode = EnergyReactorRecipes.CoolantMode.AUTO;
    private boolean reactorAllowNetworkPrimal = true;
    private boolean reactorCooled;
    private String reactorActiveFuel = "";
    private String reactorActiveCoolant = "";
    private record ReactorState(long energy, long tickOut) {}
    private final SnapshotJournal<ReactorState> reactorJournal = new SnapshotJournal<>() {
        @Override protected ReactorState createSnapshot() { return new ReactorState(reactorEnergy, reactorTickOut); }
        @Override protected void revertToSnapshot(ReactorState state) {
            reactorEnergy = state.energy();
            reactorTickOut = state.tickOut();
        }
        @Override protected void onRootCommit(ReactorState originalState) {
            if (reactorEnergy != originalState.energy()) machine.setChanged();
        }
    };

    EnergyReactorController(MachineBlockEntity machine, MachineFuelBatch batch, PrimalCells.Journal primal,
                            MachineEnergyDistribution distribution) {
        this.machine = machine;
        this.batch = batch;
        this.primal = primal;
        this.distribution = distribution;
    }

    private ServerLevel level() {
        return (ServerLevel) machine.getLevel();
    }

    long reactorEnergy() { return reactorEnergy; }
    long reactorCapacity() {
        return machine.kind().isEnergyReactor() && machine.industrialStructureReady()
                ? IndustrialStructure.inspect(machine).performance().reactorCapacity() : 0L;
    }

    long reactorMaxOutputRate() {
        return machine.kind().isEnergyReactor() && machine.industrialStructureReady()
                ? IndustrialStructure.inspect(machine).performance().reactorMaxOutputRate() : 0L;
    }

    long reactorGenRate() { return reactorLastGenRate; }
    long reactorOutRate() { return reactorLastOutRate; }
    int reactorFlux() { return reactorFlux; }
    EnergyReactorRecipes.FuelMode reactorFuelMode() { return reactorFuelMode; }
    EnergyReactorRecipes.MatterFuelFilter reactorMatterFilter() { return reactorMatterFilter; }
    EnergyReactorRecipes.CoolantMode reactorCoolantMode() { return reactorCoolantMode; }
    boolean reactorAllowNetworkPrimal() { return reactorAllowNetworkPrimal; }
    boolean reactorCooled() { return reactorCooled; }
    void setReactorEnergyForTest(long energy) { this.reactorEnergy = Math.max(0L, energy); }

    private void advanceReactorRateWindow(long now) {
        if (reactorRateTick == now) return;
        reactorLastOutRate = (reactorRateTick != Long.MIN_VALUE && now == reactorRateTick + 1L) ? reactorTickOut : 0L;
        reactorTickOut = 0L;
        reactorRateTick = now;
    }

    private int extractReactorEnergy(int amount, TransactionContext tx) {
        net.neoforged.neoforge.transfer.TransferPreconditions.checkNonNegative(amount);
        if (!machine.networkLive() || !machine.kind().isEnergyReactor() || !machine.industrialStructureReady()) return 0;
        advanceReactorRateWindow(level().getGameTime());
        long rate = reactorMaxOutputRate();
        long budget = Math.max(0L, rate - reactorTickOut);
        int taken = (int) Math.min((long) amount, Math.min(reactorEnergy, budget));
        if (taken > 0) {
            reactorJournal.updateSnapshots(tx);
            reactorEnergy -= taken;
            reactorTickOut += taken;
        }
        return taken;
    }

    private final EnergyHandler reactorSource = new EnergyHandler() {
        @Override public long getAmountAsLong() { return machine.networkLive() && machine.industrialStructureReady() ? reactorEnergy : 0L; }
        @Override public long getCapacityAsLong() { return machine.networkLive() && machine.industrialStructureReady() ? reactorCapacity() : 0L; }
        @Override public int insert(int amount, TransactionContext tx) { return 0; }
        @Override public int extract(int amount, TransactionContext tx) { return extractReactorEnergy(amount, tx); }
    };

    EnergyHandler reactorPortEnergy() {
        return reactorSource;
    }

    private void pushReactorEnergy(IndustrialStructure.Formation formation, long maxOut) {
        if (!machine.networkLive() || machine.hasUnsupportedData() || !machine.industrialStructureReady()) return;
        // Charge slot always has strict priority over external port output.
        chargeReactorSlot(maxOut);
        if (!machine.networkLive() || machine.hasUnsupportedData() || !machine.industrialStructureReady()) return;
        var liveFormation = IndustrialStructure.inspect(machine);
        if (!liveFormation.formed()) return;
        long liveMaxOut = liveFormation.performance().reactorMaxOutputRate();
        long remainingBudget = Math.max(0L, liveMaxOut - reactorTickOut);
        if (reactorEnergy <= 0L || remainingBudget <= 0L) return;
        List<EnergyHandler> sinks = new ArrayList<>();
        for (var port : liveFormation.ports()) {
            if (!LoadedChunks.contains(level(), port.position())) continue;
            if (!(level().getBlockEntity(port.position()) instanceof MachinePortBlockEntity portEntity)
                    || (portEntity.controller(port.outward()) != machine && portEntity.controller(null) != machine)
                    || (!portEntity.mode().allows(MachinePortMode.POWER_OUTPUT) && portEntity.mode() != MachinePortMode.POWER)) continue;
            BlockPos target = port.position().relative(port.outward());
            if (level().getChunkSource().getChunkNow(target.getX() >> 4, target.getZ() >> 4) == null) continue;
            if (level().getBlockEntity(target) instanceof MachinePortBlockEntity otherPort
                    && otherPort.controller(port.outward().getOpposite()) == machine) continue;
            var sink = level().getCapability(Capabilities.Energy.BLOCK, target, port.outward().getOpposite());
            if (sink == null || sink == reactorSource) continue;
            MatterCablePower.energizeIfCable(sink);
            sinks.add(sink);
        }
        distribution.push(reactorSource, sinks, Math.min(reactorEnergy, remainingBudget));
    }

    private void chargeReactorSlot(long maxOut) {
        if (chargingSlot || !machine.networkLive() || TransferState.hasOpenTransaction()) return;
        if (reactorEnergy <= 0L || machine.stack(1).isEmpty() || machine.stack(1).getCount() != 1) return;
        chargingSlot = true;
        try {
            long remainingBudget = Math.max(0L, maxOut - reactorTickOut);
            int offer = (int) Math.min(Integer.MAX_VALUE, Math.min(reactorEnergy, remainingBudget));
            if (offer <= 0) return;
            var itemHandler = VanillaContainerWrapper.of(machine);
            var sink = ItemAccess.forHandlerIndexStrict(itemHandler, 1).getCapability(Capabilities.Energy.ITEM);
            if (sink == null || sink.getAmountAsLong() >= sink.getCapacityAsLong() || !machine.networkLive()) return;
            try (var tx = Transaction.openRoot()) {
                if (EnergyHandlerUtil.move(reactorSource, sink, offer, tx) > 0) tx.commit();
            }
        } finally {
            chargingSlot = false;
        }
    }

    private void decayReactorFlux(int step) {
        if (reactorFlux > 0) {
            reactorFlux = Math.max(0, reactorFlux - step);
            machine.setChanged();
        }
    }

    /** Recheck the complete debit against the freshly validated actor-scoped network, including overlapping fuel and coolant. */
    private @Nullable List<MatterNetworkInventory.MemberActivity> commitReactorInputs(
            MachineMatterNetwork network, Map<SubstanceKey, Long> inputs) {
        var inventory = machine.activeNetworkInventory(network);
        if (!network.ready() || inventory == null) return null;
        for (var entry : inputs.entrySet()) {
            if (inventory.amount(entry.getKey()) - entry.getValue() < machine.effectiveNetworkReserve(entry.getKey())) {
                return null;
            }
        }
        return machine.commitNetworkMatter(inventory, inputs, Map.of());
    }

    void tick() {
        var work = machine.work();
        long now = level().getGameTime();
        advanceReactorRateWindow(now);
        reactorLastGenRate = 0L;
        reactorCooled = false;
        reactorActiveFuel = "";
        reactorActiveCoolant = "";
        if (!machine.industrialStructureReady()) {
            decayReactorFlux(EnergyReactorRecipes.FLUX_DECAY_PER_TICK);
            work.status = IndustrialStructure.inspect(machine).diagnostic();
            return;
        }
        var formation = IndustrialStructure.inspect(machine);
        var perf = formation.performance();
        int fuelCores = perf.fuelCores();
        int coils = perf.inductionCoils();
        long cap = perf.reactorCapacity();
        long maxOut = perf.reactorMaxOutputRate();

        // Always allow draining existing buffer (including any overhang after shrinking) through formed POWER ports.
        pushReactorEnergy(formation, maxOut);
        if (!machine.networkLive() || machine.hasUnsupportedData()) return;
        if (!machine.industrialStructureReady()) {
            decayReactorFlux(EnergyReactorRecipes.FLUX_DECAY_PER_TICK);
            work.status = IndustrialStructure.inspect(machine).diagnostic();
            return;
        }
        var postFormation = IndustrialStructure.inspect(machine);
        if (!postFormation.formed() || !postFormation.performance().equals(perf)) {
            if (!postFormation.formed()) {
                decayReactorFlux(EnergyReactorRecipes.FLUX_DECAY_PER_TICK);
                work.status = postFormation.diagnostic();
            }
            return;
        }
        formation = postFormation;
        perf = postFormation.performance();
        fuelCores = perf.fuelCores();
        coils = perf.inductionCoils();
        cap = perf.reactorCapacity();
        maxOut = perf.reactorMaxOutputRate();

        if (!machine.running()) {
            decayReactorFlux(EnergyReactorRecipes.FLUX_DECAY_PER_TICK);
            work.status = "paused";
            return;
        }
        boolean burningCrystalRemainder = reactorFuelMode == EnergyReactorRecipes.FuelMode.CRYSTAL && batch.burner.remaining() > 0L;
        if (!machine.redstoneAllowsGenerator(burningCrystalRemainder)) {
            decayReactorFlux(EnergyReactorRecipes.FLUX_DECAY_PER_TICK);
            work.status = "redstone_paused";
            return;
        }

        // Safe auto-throttle: zero fuel burned when the 64-bit internal buffer is full.
        long room = Math.max(0L, cap - reactorEnergy);
        if (room <= 0L) {
            decayReactorFlux(EnergyReactorRecipes.FLUX_STANDBY_DECAY_PER_TICK);
            work.status = "energy_full";
            return;
        }

        // Optional coolant check (AUTO prefers stronger Nitrogen Cryo Overdrive first, falling back to Water).
        var network = machine.matterNetwork(false);
        var activeNetInv = network.ready() ? machine.activeNetworkInventory(network) : null;
        SubstanceKey coolantKey = null;
        long coolantNeeded = EnergyReactorRecipes.coolantCost(fuelCores, reactorFlux);
        if (reactorCoolantMode != EnergyReactorRecipes.CoolantMode.OFF
                && network.ready() && activeNetInv != null && coolantNeeded > 0L) {
            if (reactorCoolantMode.allowsNitrogen()
                    && activeNetInv.amount(EnergyReactorRecipes.NITROGEN_COOLANT) - coolantNeeded >= machine.effectiveNetworkReserve(EnergyReactorRecipes.NITROGEN_COOLANT)) {
                coolantKey = EnergyReactorRecipes.NITROGEN_COOLANT;
            } else if (reactorCoolantMode.allowsNitrogen()
                    && activeNetInv.amount(EnergyReactorRecipes.LIQUID_NITROGEN_COOLANT) - coolantNeeded >= machine.effectiveNetworkReserve(EnergyReactorRecipes.LIQUID_NITROGEN_COOLANT)) {
                coolantKey = EnergyReactorRecipes.LIQUID_NITROGEN_COOLANT;
            } else if (reactorCoolantMode.allowsWater()
                    && activeNetInv.amount(EnergyReactorRecipes.WATER_COOLANT) - coolantNeeded >= machine.effectiveNetworkReserve(EnergyReactorRecipes.WATER_COOLANT)) {
                coolantKey = EnergyReactorRecipes.WATER_COOLANT;
            }
        }
        var coolantTier = EnergyReactorRecipes.CoolantTier.fromKey(coolantKey);
        boolean cooled = coolantTier.cooled();

        long produced = 0L;
        String failStatus = "generator_fuel";
        switch (reactorFuelMode) {
            case CRYSTAL -> {
                long burnDemand = EnergyReactorRecipes.effectiveFuelCost(EnergyReactorRecipes.CRYSTAL_FE_PER_CORE, fuelCores, reactorFlux, coolantTier);
                long expectedOut = EnergyReactorRecipes.effectiveOutputPerTick(EnergyReactorRecipes.CRYSTAL_FE_PER_CORE, fuelCores, coils, reactorFlux, coolantTier);
                long scaledBurnDemand = room < expectedOut ? Math.max(1L, (Math.multiplyExact(burnDemand, room) + expectedOut - 1L) / Math.max(1L, expectedOut)) : burnDemand;
                var fuel = CrystalFuelData.fuel(machine.stack(0)).orElse(null);
                CrystalFuelData.Fuel usableFuel = null;
                int usableItems = 0;
                boolean allowNewBatch = machine.redstoneAllowsWork();
                if (fuel != null && allowNewBatch) {
                    long bonusPct = 100L + EnergyReactorRecipes.coilBonusPercent(coils) + coolantTier.outputBonusPercent();
                    long discountPct = Math.max(1L, 100L - coolantTier.fuelDiscountPercent());
                    long maxCrystalOut = (fuel.energy() * bonusPct + discountPct - 1L) / discountPct;
                    long minRoom = Math.min(cap, Math.max(fuel.energy(), maxCrystalOut));
                    long fittingBatches = minRoom > 0L ? room / minRoom : 0L;
                    if (machine.redstoneMode() == RedstoneMode.PULSE) {
                        fittingBatches = Math.min(fittingBatches, 1L);
                    }
                    if (fittingBatches > 0L) {
                        long maxItems = Math.min(machine.stack(0).getCount() / fuel.count(), fittingBatches) * fuel.count();
                        usableFuel = fuel;
                        usableItems = (int) maxItems;
                    }
                }
                var plan = batch.burner.tickMulti(scaledBurnDemand, usableFuel, usableItems);
                if (!batch.burner.apply(plan)) {
                    failStatus = "unsupported_data";
                    break;
                }
                if (plan.changesState()) {
                    if (plan.consumedItems() > 0) {
                        machine.stack(0).shrink(plan.consumedItems());
                        machine.consumeRedstonePulse();
                        batch.started(plan.nextRemaining() > 0L
                                ? Math.max(plan.producedEnergy() + plan.nextRemaining(), fuel != null ? (long) (plan.consumedItems() / fuel.count()) * fuel.energy() : 0L)
                                : 0L);
                    } else if (plan.nextRemaining() == 0L) {
                        batch.started(0L);
                    }
                    if (cooled && plan.producedEnergy() > 0L) {
                        long actualCoolant = EnergyReactorRecipes.scaledCoolantCost(coolantNeeded, plan.producedEnergy(), burnDemand);
                        var deepNet = machine.matterNetwork(true);
                        if (actualCoolant > 0L && deepNet.ready() && machine.activeNetworkInventory(deepNet) != null) {
                            var act = commitReactorInputs(deepNet, Map.of(coolantKey, actualCoolant));
                            if (act != null) {
                                deepNet.markChanged();
                                machine.publishNetworkActivity(deepNet, act);
                            } else {
                                cooled = false;
                                coolantKey = null;
                                coolantTier = EnergyReactorRecipes.CoolantTier.NONE;
                            }
                        } else {
                            cooled = false;
                            coolantKey = null;
                            coolantTier = EnergyReactorRecipes.CoolantTier.NONE;
                        }
                    }
                    long fullOut = EnergyReactorRecipes.effectiveOutputPerTick(EnergyReactorRecipes.CRYSTAL_FE_PER_CORE, fuelCores, coils, reactorFlux, coolantTier);
                    long effectiveDemand = EnergyReactorRecipes.effectiveFuelCost(EnergyReactorRecipes.CRYSTAL_FE_PER_CORE, fuelCores, reactorFlux, coolantTier);
                    produced = EnergyReactorRecipes.crystalProducedEnergy(fullOut, effectiveDemand, plan.producedEnergy(), room);
                    reactorActiveFuel = "crystal";
                } else {
                    failStatus = !batch.burner.readable() ? "unsupported_data" : (fuel != null && usableFuel == null) ? "waiting_buffer_room" : "generator_fuel";
                }
            }
            case MATTER -> {
                if (!network.ready() || activeNetInv == null) {
                    failStatus = network.ready() ? "no_storage" : network.status();
                    break;
                }
                EnergyReactorRecipes.MatterFuel chosen = null;
                Map<SubstanceKey, Long> inputs = null;
                boolean blockedByReserve = false;
                for (var candidate : EnergyReactorRecipes.activeMatterFuels()) {
                    if (!reactorMatterFilter.accepts(candidate.id())) continue;
                    var req = new LinkedHashMap<SubstanceKey, Long>();
                    boolean enough = true;
                    boolean reserveHit = false;
                    for (var entry : candidate.inputsPerCorePerTick().entrySet()) {
                        long need = EnergyReactorRecipes.effectiveFuelCost(entry.getValue(), fuelCores, reactorFlux, coolantTier);
                        long have = activeNetInv.amount(entry.getKey());
                        long reserve = machine.effectiveNetworkReserve(entry.getKey());
                        if (have < need) {
                            enough = false;
                            break;
                        }
                        if (have - need < reserve) {
                            enough = false;
                            reserveHit = true;
                            break;
                        }
                        req.put(entry.getKey(), need);
                    }
                    if (enough) {
                        chosen = candidate;
                        inputs = req;
                        break;
                    }
                    if (reserveHit) blockedByReserve = true;
                }
                if (chosen == null) {
                    failStatus = blockedByReserve ? "network_reserve" : "missing_matter";
                    break;
                }
                long expectedOut = EnergyReactorRecipes.effectiveOutputPerTick(
                        chosen.fePerCorePerTick(), fuelCores, coils, reactorFlux, coolantTier);
                if (room < Math.min(cap, expectedOut)) {
                    failStatus = "waiting_buffer_room";
                    break;
                }
                if (cooled) {
                    inputs.merge(coolantKey, coolantNeeded, Math::addExact);
                }
                var deepNet = machine.matterNetwork(true);
                var deepInv = deepNet.ready() ? machine.activeNetworkInventory(deepNet) : null;
                if (!deepNet.ready() || deepInv == null) {
                    failStatus = deepNet.ready() ? "storage_changed" : deepNet.status();
                    break;
                }
                var act = commitReactorInputs(deepNet, inputs);
                if (act == null && cooled) {
                    cooled = false;
                    coolantKey = null;
                    coolantTier = EnergyReactorRecipes.CoolantTier.NONE;
                    inputs.clear();
                    for (var entry : chosen.inputsPerCorePerTick().entrySet()) {
                        inputs.put(entry.getKey(), EnergyReactorRecipes.effectiveFuelCost(entry.getValue(), fuelCores, reactorFlux, coolantTier));
                    }
                    act = commitReactorInputs(deepNet, inputs);
                }
                if (act == null) {
                    failStatus = machine.violatesNetworkReserve(deepInv, inputs)
                            ? "network_reserve" : "missing_matter";
                    break;
                }
                deepNet.markChanged();
                machine.publishNetworkActivity(deepNet, act);
                machine.consumeRedstonePulse();
                produced = Math.min(room, EnergyReactorRecipes.effectiveOutputPerTick(chosen.fePerCorePerTick(), fuelCores, coils, reactorFlux, coolantTier));
                reactorActiveFuel = chosen.id();
            }
            case PRIMAL -> {
                long neededPrimal = EnergyReactorRecipes.effectiveFuelCost(EnergyReactorRecipes.PRIMAL_UR_PER_CORE_PER_TICK, fuelCores, reactorFlux, coolantTier);
                var localView = PrimalCells.view(primal.stack());
                long localAmt = localView.readable() ? localView.amount() : 0L;
                long localNeeded = Math.min(neededPrimal, localAmt);
                long networkNeeded = neededPrimal - localNeeded;
                long expectedOut = EnergyReactorRecipes.effectiveOutputPerTick(
                        EnergyReactorRecipes.PRIMAL_FE_PER_CORE, fuelCores, coils, reactorFlux, coolantTier);
                if (room < Math.min(cap, expectedOut)) {
                    failStatus = "waiting_buffer_room";
                    break;
                }
                if (networkNeeded > 0 && !reactorAllowNetworkPrimal) {
                    failStatus = "missing_primal";
                    break;
                }
                var storeFilter = machine.activeStoreFilter();
                var deepNet = networkNeeded > 0 || cooled ? machine.matterNetwork(true) : null;
                if (networkNeeded > 0) {
                    long available = deepNet.primalStorageReadable() ? deepNet.primalAmount(storeFilter) : 0;
                    if (available < networkNeeded || available - networkNeeded < machine.effectivePrimalNetworkReserve()) {
                        failStatus = available < networkNeeded ? "missing_primal" : "network_reserve";
                        break;
                    }
                }
                List<MatterNetworkInventory.MemberActivity> coolantActivity = List.of();
                try (var tx = Transaction.openRoot()) {
                    if (PrimalCells.debit(primal, localNeeded, tx) != localNeeded
                            || networkNeeded > 0 && deepNet.debitPrimal(machine, networkNeeded, tx, storeFilter) != networkNeeded) {
                        failStatus = "missing_primal";
                        break;
                    }
                    if (cooled) {
                        var storage = machine.activeNetworkInventory(deepNet);
                        boolean hasCoolant = deepNet.ready() && storage != null
                                && storage.amount(coolantKey) - coolantNeeded >= machine.effectiveNetworkReserve(coolantKey);
                        coolantActivity = hasCoolant ? storage.applyTracked(Map.of(coolantKey, coolantNeeded), Map.of()) : null;
                        if (coolantActivity == null) {
                            failStatus = "storage_changed";
                            break;
                        }
                    }
                    tx.commit();
                }
                if (!coolantActivity.isEmpty()) {
                    deepNet.markChanged(coolantActivity);
                    machine.publishNetworkActivity(deepNet, coolantActivity);
                }
                machine.consumeRedstonePulse();
                produced = Math.min(room, EnergyReactorRecipes.effectiveOutputPerTick(EnergyReactorRecipes.PRIMAL_FE_PER_CORE, fuelCores, coils, reactorFlux, coolantTier));
                reactorActiveFuel = "primal";
            }
        }

        if (produced > 0L) {
            reactorEnergy = Math.min(cap, reactorEnergy + produced);
            machine.guidance(dev.latrox.rematter.guide.GuidanceEvent.ENERGY_REACTOR);
            reactorLastGenRate = produced;
            reactorCooled = cooled;
            reactorActiveCoolant = coolantKey == null ? "" : coolantKey.id().toString();
            reactorFlux = Math.min(EnergyReactorRecipes.MAX_FLUX, reactorFlux + EnergyReactorRecipes.FLUX_RAMP_PER_TICK);
            work.processedThisTick = true;
            work.energyRate = produced;
            work.status = "generating";
            machine.setChanged();
            // Push newly produced energy on the same tick for crisp continuous flow.
            pushReactorEnergy(formation, maxOut);
        } else {
            decayReactorFlux("waiting_buffer_room".equals(failStatus)
                    ? EnergyReactorRecipes.FLUX_STANDBY_DECAY_PER_TICK
                    : EnergyReactorRecipes.FLUX_DECAY_PER_TICK);
            work.status = failStatus;
        }
    }

    boolean configure(net.minecraft.world.entity.player.@Nullable Player user, MachineActionPayload request) {
        if (!machine.kind().isEnergyReactor()) return false;
        switch (request.action()) {
            case SET_REACTOR_FUEL_MODE -> {
                var next = EnergyReactorRecipes.FuelMode.load(request.target());
                if (reactorFuelMode == next) return false;
                reactorFuelMode = next;
            }
            case SET_REACTOR_MATTER_FILTER -> {
                var next = request.target().isEmpty() ? reactorMatterFilter.next()
                        : EnergyReactorRecipes.MatterFuelFilter.load(request.target());
                if (reactorMatterFilter == next) return false;
                reactorMatterFilter = next;
            }
            case SET_REACTOR_COOLANT_MODE -> {
                var next = request.target().isEmpty() ? reactorCoolantMode.next()
                        : EnergyReactorRecipes.CoolantMode.load(request.target());
                if (reactorCoolantMode == next) return false;
                reactorCoolantMode = next;
            }
            case TOGGLE_REACTOR_NET_PRIMAL -> reactorAllowNetworkPrimal = !reactorAllowNetworkPrimal;
            default -> { return false; }
        }
        machine.onActorConfigured(user);
        machine.setChanged();
        return true;
    }

    void appendView(JsonObject out, net.minecraft.world.entity.player.@Nullable Player viewer, PrimalCells.View reserve) {
        var perf=machine.industrialStructureReady()?IndustrialStructure.inspect(machine).performance():IndustrialPerformance.EMPTY;
        out.addProperty("reactorEnergy",reactorEnergy);
        out.addProperty("reactorCapacity",perf.reactorCapacity());
        out.addProperty("reactorMaxOutRate",perf.reactorMaxOutputRate());
        out.addProperty("reactorGenRate",reactorLastGenRate);
        out.addProperty("reactorOutRate",reactorLastOutRate);
        out.addProperty("reactorFlux",reactorFlux);
        out.addProperty("reactorFuelMode",reactorFuelMode.id());
        out.addProperty("reactorMatterFilter",reactorMatterFilter.id());
        out.addProperty("reactorCoolantMode",reactorCoolantMode.id());
        out.addProperty("reactorAllowNetPrimal",reactorAllowNetworkPrimal);
        out.addProperty("reactorCooled",reactorCooled);
        out.addProperty("reactorActiveFuel",reactorActiveFuel);
        out.addProperty("reactorActiveCoolant",reactorActiveCoolant);
        var activeCoolantTier = "rematter:nitrogen".equals(reactorActiveCoolant) ? EnergyReactorRecipes.CoolantTier.NITROGEN
                : "rematter:water".equals(reactorActiveCoolant) ? EnergyReactorRecipes.CoolantTier.WATER
                : EnergyReactorRecipes.CoolantTier.NONE;
        out.addProperty("reactorCoolantBonusPct",activeCoolantTier.outputBonusPercent());
        out.addProperty("reactorCoolantDiscountPct",activeCoolantTier.fuelDiscountPercent());
        out.addProperty("reactorFuelCores",perf.fuelCores());
        out.addProperty("reactorInductionCoils",perf.inductionCoils());
        out.addProperty("reactorCoilBonusPct",EnergyReactorRecipes.coilBonusPercent(perf.inductionCoils()));
        out.addProperty("reactorRunning",machine.running());
        var net=machine.matterNetwork(false);
        long netPrimalAmt=net.primalStorageReadable()?(viewer==null?net.primalAmount():net.primalAmount(machine.securityMode(),viewer)):0L;
        out.addProperty("primalTotal",Math.addExact(reserve.readable()?reserve.amount():0L,netPrimalAmt));
    }

    void save(ValueOutput out) {
        if(reactorEnergy>0)out.putLong("reactor_energy",reactorEnergy);
        if(reactorFlux>0)out.putInt("reactor_flux",reactorFlux);
        if(reactorFuelMode!=EnergyReactorRecipes.FuelMode.CRYSTAL)out.putString("reactor_fuel_mode",reactorFuelMode.id());
        if(reactorMatterFilter!=EnergyReactorRecipes.MatterFuelFilter.AUTO)out.putString("reactor_matter_filter",reactorMatterFilter.id());
        if(reactorCoolantMode!=EnergyReactorRecipes.CoolantMode.AUTO)out.putString("reactor_coolant_mode",reactorCoolantMode.id());
        if(!reactorAllowNetworkPrimal)out.putBoolean("reactor_network_primal",false);
        batch.save(out, false);
    }

    void load(ValueInput in) {
        reactorEnergy=in.getLongOr("reactor_energy",0L);
        if(reactorEnergy<0L)throw new IllegalArgumentException("Invalid reactor energy");
        reactorFlux=Math.clamp(in.getIntOr("reactor_flux",0),0,EnergyReactorRecipes.MAX_FLUX);
        reactorFuelMode=EnergyReactorRecipes.FuelMode.load(in.getStringOr("reactor_fuel_mode","crystal"));
        reactorMatterFilter=EnergyReactorRecipes.MatterFuelFilter.load(in.getStringOr("reactor_matter_filter","auto"));
        reactorCoolantMode=EnergyReactorRecipes.CoolantMode.load(in.getStringOr("reactor_coolant_mode","auto"));
        reactorAllowNetworkPrimal=in.getBooleanOr("reactor_network_primal",true);
    }
}
