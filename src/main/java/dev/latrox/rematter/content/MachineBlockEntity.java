package dev.latrox.rematter.content;

import static dev.latrox.rematter.content.MachineSchema.RAW_TAG_CODEC;
import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.EnvironmentSource;
import dev.latrox.rematter.chemistry.MaterialProfile;
import dev.latrox.rematter.chemistry.MatterInventory;
import dev.latrox.rematter.chemistry.MatterNetworkInventory;
import dev.latrox.rematter.chemistry.MatterStore;
import dev.latrox.rematter.chemistry.ProcessRecipe;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.chemistry.VoidPolicy;
import dev.latrox.rematter.content.generation.PassiveGenerators;
import dev.latrox.rematter.content.machine.MachineSignals;
import dev.latrox.rematter.content.preparation.PreparationRecipe;
import dev.latrox.rematter.content.preparation.PreparationTier;
import dev.latrox.rematter.guide.GuidanceEvent;
import dev.latrox.rematter.guide.GuidanceProgress;
import dev.latrox.rematter.network.MachineProgressPayload;
import dev.latrox.rematter.network.TerminalDevicesPayload;
import dev.latrox.rematter.research.LearningPath;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.WorldlyContainer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.model.data.ModelData;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.energy.EnergyHandler;
import net.neoforged.neoforge.transfer.energy.SimpleEnergyHandler;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.fluid.FluidStacksResourceHandler;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.transaction.RootCommitJournal;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jspecify.annotations.Nullable;

/**
 * Server-owned machine state and tick orchestration. Inputs remain untouched until the entire output can commit.
 * Pricing, operations, selection, cell bays, network jobs, side roles, visuals and menu views live in collaborators.
 */
public class MachineBlockEntity extends BlockEntity implements WorldlyContainer, MenuProvider {
    public static final int MAX_ENERGY_CAPACITY = MatterLimits.MAX_MACHINE_ENERGY;
    public static final int TANK_CAPACITY = MatterLimits.MACHINE_FLUID;
    private final MachineInventory slots = new MachineInventory(this);
    private final MachineCellBays bays = slots.bays;
    private final MachineSideConfig sides = new MachineSideConfig();
    private final MachineWork work = new MachineWork();
    private final MachineVisuals visuals = new MachineVisuals();
    private final VisualActivity activity = new VisualActivity();
    private final MachineOperations operations = new MachineOperations(this);
    private final MachineProcessingRules rules = new MachineProcessingRules(this);
    private final MachineControl control = new MachineControl(this);
    private final NetworkJobWorker worker = new NetworkJobWorker(this);
    private final MachineOrderControl orders = new MachineOrderControl(this, control, work);
    private final MachineStructureLink structure = new MachineStructureLink(this);
    private @Nullable CompoundTag unsupportedData;
    private final MachineInstallation installation = new MachineInstallation(this, sides, structure);
    private boolean automation = true;
    private boolean autoEject;
    private MachineAutomationHost automationHost;
    private final MachineNetworkTransfers transfers = new MachineNetworkTransfers(this);
    /** Transient: suppresses drops while IndustrialAutoBuilder moves a temporary lifted controller. */
    private boolean suppressTemporaryDrops;
    void setSuppressTemporaryDrops(boolean suppress) { suppressTemporaryDrops = suppress; }
    boolean suppressTemporaryDrops() { return suppressTemporaryDrops; }
    private final MachineClientSync clientSync = new MachineClientSync();
    private final MachineRedstone redstone = new MachineRedstone(this);
    private MachineSoundLevel soundLevel = MachineSoundLevel.HIGH;

    private boolean ticking;
    private final MachineEnergyBuffer energy;
    private final MachineExtensions extensions = new MachineExtensions(this);
    private final MachineBatchProcessor batches = new MachineBatchProcessor(this, control);
    private final MachineExecution execution = new MachineExecution(this, control, work, clientSync, batches);

    MachineExtensions extensions() { return extensions; }
    void setEnergySilent(int nextEnergy) { energy.setSilent(nextEnergy); }
    void bufferChanged() { if (!batches.committing()) setChanged(); }
    void publishEnergyChanged() { if (!batches.committing() && isLiveServerMachine()) setChanged(); }
    public long refundedWorkEnergy() { return energy.refunded(); }
    long availableWorkEnergy() { return energy.available(); }
    void consumeWorkEnergy(long amount) { energy.consume(amount); }

    private final FluidStacksResourceHandler fluids = new FluidStacksResourceHandler(1, TANK_CAPACITY) {
        @Override public boolean isValid(int index, FluidResource resource) {
            return isLiveServerMachine() && !networkControlled() && (kind().decomposition() || kind().synthesis())
                    && !resource.isEmpty() && resource.isComponentsPatchEmpty()
                    && ReMatter.chemistry().fluidProfile(BuiltInRegistries.FLUID.getKey(resource.getFluid()).toString()).isPresent();
        }
        @Override protected void onContentsChanged(int index, FluidStack previous) { bufferChanged(); }
    };

    private final MachinePortAccess ports = new MachinePortAccess(this, redstone, fluids);
    private final RootCommitJournal inputTransferCommit = new RootCommitJournal(() -> {
        resetAnalysis();
        setChanged();
    });
    private final RootCommitJournal itemVisualCommit = new RootCommitJournal(this::publishItemVisuals);
    private final MatterStoreJournal matterStoreJournal = new MatterStoreJournal(this::matterStore, this::setChanged);

    public MachineBlockEntity(BlockPos pos, BlockState state) {
        super(ModContent.MACHINE_ENTITY.get(), pos, state);
        energy = new MachineEnergyBuffer(this, ControllerEnergyBudget.maxInput(kind()));
        energy.syncCapacity(energyCapacity());
    }
    boolean supportsBatchControl() { return MachineControl.batchControl(kind()); }
    public MachineKind kind() { return ((MachineBlock) getBlockState().getBlock()).kind(); }
    public int speedUpgradeCount() { return MachineEquipment.speedUpgradeCount(this); }
    public int efficiencyUpgradeCount() { return MachineEquipment.efficiencyUpgradeCount(this); }
    public int parallelUpgradeCount() { return MachineEquipment.parallelUpgradeCount(this); }
    public int energyCapacity() {
        return MachineEnergyPolicy.energyCapacity(kind(), efficiencyUpgradeCount());
    }
    void syncEnergyCapacity() { energy.syncCapacity(); }
    boolean tryInstallUpgrade(Player player, ItemStack held) { return slots.tryInstallUpgrade(player, held); }
    public String customName() { return installation.customName(); }
    public void setCustomName(String next) { installation.setCustomName(next); }
    public boolean hasAnchorUpgrade() { return slots.hasAnchorUpgrade(); }
    public ChunkAnchorManager.Status anchorStatus() { return installation.anchorStatus(); }
    public Set<ChunkPos> desiredAnchorChunks() { return installation.desiredAnchorChunks(); }
    public void syncChunkAnchor() { installation.syncChunkAnchor(); }
    @Override public void onLoad() {
        super.onLoad();
        if (level instanceof ServerLevel server) {
            syncChunkAnchor();
            if (PassiveGenerators.extraHeight(kind()) > 0) {
                server.scheduleTick(worldPosition, getBlockState().getBlock(), 1);
            }
        }
    }

    long drivePrimalAmount() { return kind() == MachineKind.DRIVE ? bays.primalAmount() : 0; }
    long drivePrimalCapacity() { return kind() == MachineKind.DRIVE ? bays.primalCapacity() : 0; }
    long drivePrimalFreeSpace() { return kind() == MachineKind.DRIVE ? bays.primalFreeSpace() : 0; }
    long creditDrivePrimal(long amount, TransactionContext tx) { return kind() == MachineKind.DRIVE ? bays.creditPrimal(amount, tx) : 0; }
    long debitDrivePrimal(long amount, TransactionContext tx) { return kind() == MachineKind.DRIVE ? bays.debitPrimal(amount, tx) : 0; }
    public boolean hasExtractionFocus() { return rules.hasExtractionFocus(); }
    public boolean hasMassCompression() { return rules.hasMassCompression(); }
    public boolean hasEnrichmentUpgrade() { return rules.hasEnrichmentUpgrade(); }
    public OreProcessing.LeachingMode leachingMode() { return extensions.leachingMode(); }
    public void setLeachingMode(OreProcessing.LeachingMode mode) {
        if (networkControlled()) return;
        extensions.setLeachingMode(mode);
        resetProgress();
        setChanged();
    }
    int industrialField() { return rules.industrialField(); }
    Optional<OreProcessing.Plan> resolveOreProcessing(ChemistryRegistry registry, MaterialProfile profile, @Nullable MatterStore store) {
        return rules.resolveOreProcessing(registry, profile, store);
    }

    public long matrixEnergy() { return extensions.matrixEnergy(); }
    public long matrixCapacity() { return extensions.matrixCapacity(); }
    public long matrixTransferRate() { return extensions.matrixTransferRate(); }
    public long matrixInRate() { return extensions.matrixInRate(); }
    public long matrixOutRate() { return extensions.matrixOutRate(); }
    public boolean matrixAutoOutput() { return extensions.matrixAutoOutput(); }
    public long reactorEnergy() { return extensions.reactorEnergy(); }
    public long reactorCapacity() { return extensions.reactorCapacity(); }
    public long reactorMaxOutputRate() { return extensions.reactorMaxOutputRate(); }
    public long reactorGenRate() { return extensions.reactorGenRate(); }
    public long reactorOutRate() { return extensions.reactorOutRate(); }
    public int reactorFlux() { return extensions.reactorFlux(); }
    public EnergyReactorRecipes.FuelMode reactorFuelMode() { return extensions.reactorFuelMode(); }
    public boolean reactorCooled() { return extensions.reactorCooled(); }
    public int primalStability() { return extensions.primalStability(); }
    public int primalMaxStability() { return extensions.primalMaxStability(); }
    public int visualMatrixFill() { return clientSync.visualMatrixFill(level, extensions.matrixFillPermille()); }
    public int visualPrimalStability() { return clientSync.visualPrimalStability(level, extensions.primalStability()); }
    public int visualReactorFlux() { return clientSync.visualReactorFlux(level, extensions.reactorFlux()); }
    public boolean visualReactorCooled() { return clientSync.visualReactorCooled(level, extensions.reactorCooled()); }
    public int visualPassivePermille() { return clientSync.visualPassivePermille(level, extensions.passiveOutputPermille()); }
    public PassiveGenerators.Evaluation passiveEvaluation() { return extensions.passiveEvaluation(); }

    String installedCatalystId() { return MachineEquipment.installedCatalystId(this); }
    boolean hasCatalyst(String required) { return MachineEquipment.hasCatalyst(this, required); }
    public static boolean isChemistryCatalyst(ItemStack stack, ChemistryRegistry registry) {
        return MachineEquipment.isChemistryCatalyst(stack, registry);
    }

    String biomeId() { return MachineEnvironment.biomeId(this); }
    boolean hasBiomeTag(String tagId) { return MachineEnvironment.hasBiomeTag(this, tagId); }
    boolean matchesEnvironment(EnvironmentSource source) { return MachineEnvironment.matches(this, source); }
    boolean hasOpenAirAccess() { return MachineEnvironment.hasOpenAirAccess(this); }
    boolean hasProbeBelow(String probe) { return MachineEnvironment.hasProbeBelow(this, probe); }

    public record ReactorTelemetry(int flux, long generatedPerTick, long energyStored, long energyCapacity, boolean cooled) {}
    public String machineStatus() { return work.status == null ? "idle" : work.status; }
    public ReactorTelemetry reactorTelemetry() {
        return new ReactorTelemetry(
                extensions.reactorFlux(),
                extensions.reactorGenRate(),
                extensions.reactorEnergy(),
                extensions.reactorCapacity(),
                extensions.reactorCooled());
    }
    void awardOwnerGuidance(GuidanceEvent event) {
        if (level instanceof ServerLevel server && installation.owner() != null) {
            GuidanceProgress.award(server, installation.owner(), event);
        }
    }
    boolean syncSelectionCatalogue(ChemistryRegistry registry) { return execution.syncSelectionCatalogue(registry); }
    void completeRunLanes(int lanes) {
        if (!supportsBatchControl() || lanes <= 0) return;
        if (control.runState().running()) control.runState(control.runState().completedLanes(lanes));
    }
    Set<UUID> establishCellIdentities() { return bays.establishIdentities(); }
    Optional<UUID> creditConvertedMatter(UUID op, SubstanceKey key, long amount, TransactionContext tx) { return bays.credit(op, key, amount, tx); }
    int conversionBay(SubstanceKey key, long amount) { return bays.conversionBay(key, amount); }
    boolean running() { return control.runState().running(); }
    boolean allowsPowerOutput(Direction side) { return allowsPort(side, MachinePortMode.POWER_OUTPUT) || allowsPort(side, MachinePortMode.POWER); }
    public SimpleEnergyHandler energy() { return energy; }
    public FluidStacksResourceHandler fluids() { return fluids; }
    public MachineSettings settings() { return orders.settings(); }
    public long ventedTotal() { return orders.ventedTotal(); }
    public int crystallizationTier() { return rules.crystallizationTier(); }
    public int parallelCapacity() { return rules.parallelCapacity(); }
    int assignedBatches() {
        return networkControlled() ? worker.parallelRunning() : work.ticket == null ? 0 : work.ticket.remaining();
    }

    public int parallelRunning() {
        int assigned = assignedBatches();
        return assigned == 0 ? 0 : Math.min(assigned, parallelCapacity());
    }

    public boolean researchAllows(String material) { return rules.researchAllows(material); }
    boolean knownMaterial(String material) { return rules.knownMaterial(material); }
    boolean canLearnMaterial(String material, LearningPath path) {
        return rules.canLearnMaterial(material, path);
    }
    void learnMaterial(String material, LearningPath path) { rules.learnMaterial(material, path); }
    void learnProcess(Map<SubstanceKey, Long> inputs, Map<SubstanceKey, Long> outputs) { rules.learnProcess(inputs, outputs); }
    boolean allowsProcess(ProcessRecipe recipe) { return rules.allowsProcess(recipe); }
    String processRestriction(ProcessRecipe recipe) { return rules.processRestriction(recipe); }
    String processRestriction(ProcessRecipe recipe,
                              Predicate<SubstanceId> knownProduct) {
        return rules.processRestriction(recipe, knownProduct);
    }
    int recoveryMask() { return slots.recoveryMask(); }
    boolean assayMode() { return extensions.assayMode(); }
    boolean recoverySlot(int slot) { return slots.recoverySlot(slot); }
    void addRecoveryOutputs(int mask) { slots.addRecoveryOutputs(mask); }
    boolean preparationPermits(PreparationRecipe recipe) {
        return rules.preparationPermits(recipe);
    }
    int capacityForInputs(Map<SubstanceKey, Long> inputs, int requested) { return rules.capacityForInputs(inputs, requested); }
    boolean progressAllows(String advancement) { return rules.progressAllows(advancement); }

    boolean targetActive() { return orders.targetActive(); }
    boolean hasManualWork() { return orders.hasManualWork(); }
    static void clearPlanning() { MachineBatchProcessor.clearPlanning(); }
    public boolean configure(Player player, MachineSettings next) { return orders.configure(player, next); }
    ItemStack stack(int slot) { return slots.stack(slot); }
    void putStack(int slot, ItemStack stack) { slots.putStack(slot, stack); }
    MachineWork work() { return work; }
    public long currentEnergyRate() { return work.energyRate; }
    MachineVisuals visuals() { return visuals; }
    MachineOperations operations() { return operations; }
    NetworkJobWorker networkWorker() { return worker; }
    MachineRunState runState() { return control.runState(); }
    String selectedId() { return control.selectedId(); }
    AnalysisState analysis() { return execution.analysis; }
    void completeAnalysis(MaterialProfile profile) { execution.analysis = AnalysisState.completed(profile); }

    void resetAnalysis() {
        execution.analysis = AnalysisState.EMPTY;
        control.runState(MachineRunState.automatic());
    }

    /** The role a side really has: a side that can never be a connection reads as Disabled everywhere. */
    public MachinePortMode portMode(MachinePortMode.Side side) { return sides.mode(kind(), side); }
    public MachinePortMode portMode(Direction side) {
        return portMode(MachinePortMode.Side.local(getBlockState().getValue(MachineBlock.FACING), side));
    }
    /** Every capability, bridge and neighbour link asks here. A side-less query never opens a route around a side. */
    public boolean allowsPort(@Nullable Direction side, MachinePortMode role) {
        return side != null && portMode(side).allows(role);
    }
    public boolean acceptsMatter(Direction side) {
        return MatterCableConnectionPolicy.acceptsMachine(kind(), getBlockState().getValue(MachineBlock.FACING), side)
                && allowsPort(side, MachinePortMode.MATTER);
    }
    boolean cyclePort(MachinePortMode.Side side) { return cyclePort(side, true); }
    boolean cyclePort(MachinePortMode.Side side, boolean forward) { return installation.cyclePort(side, forward); }
    boolean cyclePort(Player player, Direction side) {
        return stillValid(player) && cyclePort(MachinePortMode.Side.local(getBlockState().getValue(MachineBlock.FACING), side));
    }
    /** The roles the port plates of this block show. */
    @Override public ModelData getModelData() {
        return ModelData.of(PortSides.PLATES, sides.visuals(kind()));
    }

    @Nullable EnergyHandler sidedEnergy(@Nullable Direction side) { return ports.sidedEnergy(side); }
    @Nullable ResourceHandler<FluidResource> sidedFluids(@Nullable Direction side) { return ports.sidedFluids(side); }
    ResourceHandler<FluidResource> fluidTank() { return fluids; }
    ResourceHandler<FluidResource> industrialFluids() { return ports.industrialFluids(); }
    ResourceHandler<FluidResource> playerFluidHandler() { return ports.playerFluidHandler(); }
    public ResourceHandler<ItemResource> automatedItems(Direction side) { return ports.automatedItems(side); }
    @Nullable ResourceHandler<ItemResource> sidedItems(@Nullable Direction side) { return ports.sidedItems(side); }
    ResourceHandler<ItemResource> industrialItems() { return ports.industrialItems(); }
    public boolean automation() { return automation; }
    public static boolean supportsAutoEject(MachineKind kind) {
        return !IndustrialStructure.isIndustrial(kind)
                && (PreparationTier.isPreparation(kind) && !PreparationTier.manual(kind)
                || kind.synthesis() || kind == MachineKind.DECOMPOSER);
    }
    public boolean autoEject() { return autoEject && supportsAutoEject(kind()); }
    public boolean toggleAutoEject() {
        if (!isLiveServerMachine() || !supportsAutoEject(kind())) return false;
        autoEject = !autoEject;
        setChanged();
        return true;
    }
    boolean industrialStructureReady() { return !IndustrialStructure.isIndustrial(kind()) || IndustrialStructure.inspect(this).formed(); }
    public boolean industrialFormed() { return structure.formed(); }
    public int industrialWidth() { var shape = structure.visibleShape(); return shape == null ? 0 : shape.width(); }
    public int industrialHeight() { var shape = structure.visibleShape(); return shape == null ? 0 : shape.height(); }
    public int industrialDepth() { var shape = structure.visibleShape(); return shape == null ? 0 : shape.depth(); }
    public int industrialControllerColumn() { var shape = structure.visibleShape(); return shape == null ? 0 : shape.controllerColumn(); }
    IndustrialStructure.@Nullable ProtectionClaim industrialProtectionClaim() { return structure.claim(); }
    public boolean structurePreviewEnabled() { return structure.previewEnabled(); }
    public boolean toggleStructurePreview() { return installation.toggleStructurePreview(); }
    public void setStructurePreviewEnabled(boolean enabled) { installation.setStructurePreviewEnabled(enabled); }
    public boolean hasCustomBlueprint() { return structure.hasCustomBlueprint(); }
    public @Nullable IndustrialBlueprint customIndustrialBlueprint() { return structure.customBlueprint(); }
    public IndustrialBlueprint industrialBlueprint() { return structure.effectiveBlueprint(); }
    public boolean adjustIndustrialBlueprint(IndustrialBlueprint.Parameter parameter, int delta) {
        return installation.adjustIndustrialBlueprint(parameter, delta);
    }
    public boolean resetIndustrialBlueprint() { return installation.resetIndustrialBlueprint(); }
    public void setIndustrialBlueprint(@Nullable IndustrialBlueprint blueprint) {
        installation.setIndustrialBlueprint(blueprint);
    }
    /** Placement creates a new physical installation, even when a player copied full block data. */
    public void clearIndustrialProtectionClaim() { installation.clearIndustrialProtectionClaim(); }
    /**
     * State that networks and shells observe changed without a block change: owner, mounted cells, side roles or a
     * protection claim. Advancing this chunk's revision makes every cached observation of it check again.
     */
    void touchObservations() {
        if (!(level instanceof ServerLevel server)) return;
        var chunk = server.getChunkSource().getChunkNow(worldPosition.getX() >> 4, worldPosition.getZ() >> 4);
        if (chunk != null) ChunkRevisions.touch(chunk);
    }
    /** Visual authority only: a module never owns an inventory, energy buffer or persistent association. */
    public boolean isModuleVisuallyWorking(BlockPos modulePosition) {
        return isLiveServerMachine() && structure.moduleWorking(modulePosition, activity.showing(level.getGameTime(), 8));
    }
    @Override public void setRemoved() {
        interruptTerminalStep();
        resetProgress();
        worker.release();
        if (automationHost != null) automationHost.close();
        work.processedThisTick = false;
        structure.removed();
        if (level instanceof ServerLevel server) {
            ChunkAnchorManager.releaseOnUnload(server, worldPosition);
            PassiveGeneratorPartBlock.clearFailedPlacement(server, worldPosition, kind());
        }
        super.setRemoved();
    }
    /** MachineBlock carries the complete inventory in one block item, as a portable container. */
    @Override public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        // The vanilla default scatters every Container slot. Doing that as well as our packed
        // block drop would duplicate cells on creative breaks and empty survival drop contents.
    }
    boolean hasUnsupportedData() { return unsupportedData != null; }
    public RedstoneMode redstoneMode() { return redstone.mode(); }
    public MachineSoundLevel soundLevel() {
        return ModSounds.workingSound(kind()) == null ? MachineSoundLevel.MUTED : clientSync.soundLevel(level, soundLevel);
    }
    public float soundGain() { return soundLevel().gain(); }
    public boolean soundMuted() { return ModSounds.workingSound(kind()) != null && soundLevel().muted(); }
    public boolean cycleSoundLevel(boolean forward) {
        if (!isLiveServerMachine() || ModSounds.workingSound(kind()) == null) return false;
        setSoundLevel(forward ? soundLevel.next() : soundLevel.previous());
        return true;
    }
    public void setSoundLevel(MachineSoundLevel next) {
        Objects.requireNonNull(next);
        if (ModSounds.workingSound(kind()) == null || this.soundLevel == next) return;
        this.soundLevel = next;
        sendClientUpdate();
        setChanged();
    }
    public boolean toggleSoundMuted() {
        if (!isLiveServerMachine() || ModSounds.workingSound(kind()) == null) return false;
        setSoundMuted(!soundMuted());
        return true;
    }
    public void setSoundMuted(boolean muted) {
        setSoundLevel(muted ? MachineSoundLevel.MUTED : MachineSoundLevel.HIGH);
    }
    public boolean cycleRedstoneMode() {
        return cycleRedstoneMode(null);
    }
    public boolean cycleRedstoneMode(@Nullable Player actor) { return orders.cycleRedstoneMode(actor); }
    public void setRedstoneMode(RedstoneMode mode) { redstone.configure(mode); }
    @Nullable Boolean evaluateRedstoneSignal() {
        return MachineSignals.evaluate(this);
    }

    boolean isRedstonePowered() {
        Boolean signal = evaluateRedstoneSignal();
        return Boolean.TRUE.equals(signal);
    }
    boolean redstoneAllowsWork() { return redstone.allowsWork(); }
    boolean redstoneAllowsGenerator(boolean burningBatchInProgress) { return redstone.allowsGenerator(burningBatchInProgress); }
    void consumeRedstonePulse() { redstone.consumePulse(); }
    long effectiveNetworkReserve(SubstanceKey key) { return transfers.effectiveNetworkReserve(key); }
    long effectivePrimalNetworkReserve() { return transfers.effectivePrimalNetworkReserve(); }
    boolean violatesNetworkReserve(@Nullable MatterStore store, Map<SubstanceKey, Long> inputs) {
        return transfers.violatesNetworkReserve(store, inputs);
    }
    void afterRotation(ServerLevel server) { installation.afterRotation(server); }
    /** False for client copies, stale entities and machines whose stored data is kept unread. */
    private boolean isLiveServerMachine() {
        if (unsupportedData != null || isRemoved() || level == null || level.isClientSide()) return false;
        var server = level.getServer();
        return server != null && server.isSameThread() && LoadedChunks.contains(level, worldPosition)
                && level.getBlockEntity(worldPosition) == this;
    }
    private void sendClientUpdate() {
        level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
    }
    void sendClientUpdateNow() { sendClientUpdate(); }
    // Package-local discovery access never exposes a mutable aggregate to external callers.
    boolean networkLive() { return isLiveServerMachine(); }
    UUID networkOwner() { return installation.owner(); }
    boolean ownedBy(@Nullable UUID requester) { return requester != null && requester.equals(installation.owner()); }
    String networkStorageStatus() { return storageStatus(); }
    int networkCellCount() { return kind().isStorage() ? bays.installed() : 0; }
    List<MatterInventory> localMatterMembers() {
        return kind().isStorage() && storageStatus().equals("ready") ? matterStore().members() : List.of();
    }
    VoidPolicy localVoidPolicy() {
        return kind().isStorage() && storageStatus().equals("ready") ? bays.voidPolicy() : VoidPolicy.NONE;
    }
    /**
     * Placement makes the placing player the owner, whatever owner data the placed item carried. A fake player places
     * for the owner whose UUID it carries; a placement without any player leaves the machine unowned.
     */
    void placedBy(@Nullable LivingEntity placer) {
        placedBy(placer, ItemStack.EMPTY);
    }
    void placedBy(@Nullable LivingEntity placer, ItemStack stack) { installation.placedBy(placer, stack); }
    void guidance(GuidanceEvent event) {
        if (level instanceof ServerLevel server) GuidanceProgress.award(server, installation.owner(), event);
    }
    public SecurityMode securityMode() { return installation.securityMode(); }
    public boolean canManageSecurity(Player player) { return MachineAccess.canManage(installation.owner(), player); }
    public boolean setSecurityMode(Player player, SecurityMode next) { return installation.setSecurityMode(player, next); }
    public boolean cycleSecurityMode(Player player, boolean forward) {
        return setSecurityMode(player, forward ? installation.securityMode().next() : installation.securityMode().previous());
    }
    public boolean canAccess(Player player) { return installation.canAccess(player); }
    public boolean canRemove(Player player) {
        return canAccess(player);
    }
    /** A deliberate interaction: an unowned machine becomes the player's, then the usual access check applies. */
    public boolean interact(Player player) { return installation.interact(player); }
    /** The full local store has stable, flat, independently persisted cell members. */
    public MatterStore matterStore() { return bays.store(); }
    /** Single shared NeoForge SnapshotJournal for ALL transactional accesses to this Drive's local store. */
    public MatterStoreJournal matterStoreJournal() { return matterStoreJournal; }
    public int cellSlot() { return MachineCellAccess.slot(kind()); }
    public int cellBayCount() { return bays.count(); }
    public int cellSlotForBay(int bay) { return MachineCellAccess.slotForBay(kind(), bay); }
    public int[] cellSlots() {
        return IntStream.range(0, cellBayCount()).map(this::cellSlotForBay).toArray();
    }
    public List<MachineSnapshot.CellView> cellViews() { return bays.views(); }
    public boolean chemicalAutomationAllowed() { return ports.chemicalAutomationAllowed(); }
    public boolean allowsGasPipeAccess(@Nullable Direction side, @Nullable UUID actorOwner, SecurityMode actorMode) {
        return ports.allowsGasPipeAccess(side, actorOwner, actorMode);
    }
    public boolean allowsFluidPipeAccess(@Nullable Direction side, @Nullable UUID actorOwner, SecurityMode actorMode) {
        return !networkControlled() && ports.canConnectFluidPipe(side, actorOwner, actorMode);
    }
    public boolean allowsItemPipeAccess(@Nullable Direction side, @Nullable UUID actorOwner, SecurityMode actorMode) {
        return !networkControlled() && ports.canConnectItemPipe(side, actorOwner, actorMode);
    }
    /** Keep the physical connection and its settings while an interface temporarily owns the worker. */
    boolean canConnectPipe(PipeMedium medium, Direction side, @Nullable UUID actorOwner, SecurityMode actorMode) {
        return switch (medium) {
            case ITEM -> ports.canConnectItemPipe(side, actorOwner, actorMode);
            case FLUID -> ports.canConnectFluidPipe(side, actorOwner, actorMode);
            case GAS -> allowsGasPipeAccess(side, actorOwner, actorMode);
        };
    }
    public boolean visualResonanceVoid() {
        return clientSync.visualResonanceVoid(level, extensions.passiveResonanceVoid());
    }
    public int visualResonanceUpgrades() {
        return clientSync.visualResonanceUpgrades(level, efficiencyUpgradeCount());
    }
    public boolean canRemoveCell() { return slots.canRemoveCell(); }
    public boolean canRemoveCell(int slot) { return slots.canRemoveCell(slot); }
    public boolean prepareCellRemoval(int slot) { return slots.prepareCellRemoval(slot); }
    String storageStatus() {
        return kind().isStorage() ? bays.status() : "ready";
    }

    boolean cellsConsolidatable() { return bays.consolidatable(); }

    void detachForConsolidation() { slots.detachForConsolidation(); }

    void remountAfterConsolidation(boolean publish) { slots.remountAfterConsolidation(publish); }

    public boolean consolidateCells(Player player) { return DriveCellConsolidation.single(this, player); }

    /** Relay constraints limit the operation to consolidation within each accessible drive. */
    public static boolean consolidateNetworkCells(MachineMatterNetwork network, Player player) {
        return DriveCellConsolidation.network(network, player);
    }

    @Override public void setChanged() {
        if (bays != null) bays.flush();
        if (level instanceof ServerLevel server) {
            var chunk = server.getChunkSource().getChunkNow(worldPosition.getX() >> 4, worldPosition.getZ() >> 4);
            if (chunk != null) chunk.markUnsaved();
            if (FluidPumpBlockEntity.isUpdateRegionLoaded(server, worldPosition)) {
                server.updateNeighbourForOutputSignal(worldPosition, getBlockState().getBlock());
            }
        } else if (level != null) {
            super.setChanged();
        }
        // The tick publishes the final state once after all its transfers have settled.
        if (!ticking) publishItemVisuals();
    }
    /** Cached, component-free display stacks. Renderers must treat these as read-only. */
    public ItemStack visibleInputItem() { return visuals.input(); }
    public ItemStack visibleSecondaryItem() { return visuals.secondary(); }
    public ItemStack visibleTertiaryItem() { return visuals.tertiary(); }
    public ItemStack visibleOutputItem() { return visuals.output(); }
    /** Read-only plain item previews from the authoritative running recipe, never inventory contents. */
    public ItemStack visibleProcessInputItem() { return visuals.processInput(); }
    public ItemStack visibleProcessOutputItem() { return visuals.processOutput(); }
    public int visualProgress() { return visuals.progress(); }
    public int visualDuration() { return visuals.duration(); }
    /** Accepted manual work, independent of batch resets; client presentation only, never persisted. */
    public int visualCrankSequence() { return clientSync.visualCrankSequence(); }

    private void publishProcessVisuals() {
        if (isLiveServerMachine() && visuals.publishProcess(work.processedThisTick, work.progress, work.duration, level.getGameTime())) sendClientUpdate();
    }
    void publishProcessVisualsNow() { publishProcessVisuals(); }
    private boolean itemVisualsStable() {
        // Energy restoration also marks the machine dirty while a transaction is closing.
        return !clientSync.loadingItemVisuals() && !batches.committing() && Transaction.getLifecycle() == Transaction.Lifecycle.NONE;
    }
    private void publishItemVisuals() {
        if (!MachineVisuals.showsItems(kind()) || !itemVisualsStable() || !isLiveServerMachine()) return;
        if (visuals.refreshItems(kind(), this::stack)) sendClientUpdate();
    }
    void publishItemVisualsNow() { publishItemVisuals(); }
    public boolean hasVisibleCell() { return visibleCellMask() != 0; }
    public boolean hasVisibleCell(int bay) { return bay >= 0 && bay < cellBayCount() && (visibleCellMask() & 1 << bay) != 0; }
    public int visibleCellMask() { return clientSync.visibleMask(level, bays); }
    /** 0 absent, 1/2/3 Matter capacity tiers, 4 unreadable or foreign, 5/6/7 Primal capacity tiers. */
    public int visibleCellTier(int bay) { return clientSync.visibleTier(level, bays, bay); }
    public CellStatus visibleCellStatus(int bay) { return clientSync.visibleStatus(level, bays, bay); }
    public int preparationStage() { return PreparationTier.isPreparation(kind()) ? work.preparationStage : -1; }
    public boolean preparationMixing() { return PreparationTier.isPreparation(kind()) && work.preparationMixing; }
    @Override public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        clientSync.writeUpdateTag(this, tag, sides, visuals, bays, work, structure);
        return tag;
    }
    @Override public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
    @Override public void handleUpdateTag(ValueInput input) {
        clientSync.readUpdateTag(this, input, sides, visuals, work, structure);
    }
    @Override public void onDataPacket(Connection connection, ValueInput input) { handleUpdateTag(input); }
    public boolean canUse(Player player) { return installation.canUse(player); }
    public boolean hasStoredResources() {
        return extensions.hasResources() || unsupportedData != null || automationHost != null && automationHost.hasContents()
                || !isEmpty() || fluids.getAmountAsLong(0) > 0 || energy.getAmountAsLong() > 0
                || work.energyPaid > 0 || energy.refunded() > 0L;
    }
    public @Nullable MachineAutomationHost automationHost() {
        if (kind() != MachineKind.NETWORK_INTERFACE) return null;
        if (automationHost == null) automationHost = new MachineAutomationHost(this);
        return automationHost;
    }
    public boolean cycleAutomationBackend() {
        var host = automationHost();
        return host != null && host.cycleBackend();
    }
    /**
     * Hands the held resources of a stopped network delivery to the player: matter as recovery parcels, items into the
     * inventory or at the player's feet, fluids into this interface's tank while it has room. Whatever cannot be handed
     * out stays held by the order, which remains stopped until it holds nothing.
     */
    boolean releaseHeldOrder(ServerPlayer player, UUID orderId) { return transfers.releaseHeldOrder(player, orderId); }
    /** Permission to accept AE2/RS orders. Local work remains available until an order is assigned. */
    public boolean networkJobs() { return orders.networkJobs(); }
    boolean networkControlled() { return !worker.free(); }
    public boolean supportsNetworkJobs() { return kind().supportsNetworkJobs(); }
    public boolean toggleNetworkJobs() { return toggleNetworkJobs(null); }
    public boolean toggleNetworkJobs(@Nullable Player actor) { return orders.toggleNetworkJobs(actor); }
    UUID networkWorkerId() { return worker.id(); }
    static boolean isNetworkWorkEquipmentSlot(MachineKind kind, int slot) {
        return MachineEquipment.isNetworkWorkEquipmentSlot(kind, slot);
    }
    boolean acceptsNetworkWork() { return MachineEquipment.acceptsNetworkWork(this); }
    boolean tryBindNetworkOrder(MachineAutomationHost host, UUID order) { return worker.tryBind(host, order); }
    boolean hasNetworkOrder(MachineAutomationHost host, UUID order) { return worker.has(host, order); }
    boolean networkOrderFree() { return worker.free(); }
    boolean shouldYieldNetworkWork(String backend, boolean otherBackendReady) { return worker.shouldYield(backend, otherBackendReady); }
    void releaseNetworkOrder(MachineAutomationHost host, UUID order) { worker.release(host, order); }
    public void toggleAutomation() {
        automation = !automation;
        if (level instanceof ServerLevel server) {
            MachinePortAccess.refreshConnections(server, worldPosition);
            for (var port : structure.ports()) {
                MachinePortAccess.refreshConnections(server, port.position());
            }
        }
        setChanged();
    }
    public void toggleRunning() { toggleRunning(null); }
    public void toggleRunning(@Nullable Player actor) { orders.toggleRunning(actor); }
    public boolean requestBatch() { return requestBatch(null); }
    public boolean requestBatch(@Nullable Player actor) { return orders.requestBatch(actor); }
    boolean queueBatches(Player actor, String expectedRecipe, long count) {
        return orders.queueBatches(actor, expectedRecipe, count);
    }

    public boolean toggleRepeat() { return toggleRepeat(null); }
    public boolean toggleRepeat(@Nullable Player actor) { return orders.toggleRepeat(actor); }

    void onActorConfigured(@Nullable Player actor) { orders.onActorConfigured(actor); }

    void clearManualBatchRequester() { orders.clearManualBatchRequester(); }

    boolean hasActiveTerminalStep() { return orders.hasActiveTerminalStep(); }

    /** Cancels an active or queued manual/terminal job and refunds uncommitted FE up to buffer capacity. */
    public boolean cancelJob(Player player) { return orders.cancelJob(player); }

    public boolean cancelJob() { return orders.cancelJob(); }
    public void select(int offset) { select(offset, null); }
    public void select(int offset, @Nullable Player actor) { orders.select(offset, actor); }
    public boolean selectRecipe(String exactId) { return selectRecipe(exactId, null); }
    public boolean selectRecipe(String exactId, @Nullable Player actor) { return orders.selectRecipe(exactId, actor); }
    public List<MachineChoices.Choice> choices() { return control.choices(); }
    MachineChoices.@Nullable Choice selectedChoice() { return control.selectedChoice(); }
    int selectedIndex() { return control.selectedIndex(); }

    public void serverTick() {
        if (!isLiveServerMachine() || ticking) return;
        // A foreign transfer may roll back its member snapshots. Do not complete unrelated work inside it.
        if (TransferState.hasOpenTransaction()) return;
        ticking = true;
        try {
            redstone.sample();
            boolean structureChanged = structure.refresh();
            if (structureChanged) sendClientUpdate();
            if (hasAnchorUpgrade() && (structureChanged || (level.getGameTime() & 15L) == 0L)) syncChunkAnchor();
            execution.recordMilestones();
            work.processedThisTick = false;
            work.energyRate = 0;
            execution.networkOnline = false;
            visuals.beginTick();
            if (PreparationTier.isPreparation(kind())) work.preparationStage = -1;
            try {
                energy.drainCredit();
                execution.tickMachine();
                if (!isLiveServerMachine()) return;
                if (autoEject && ports.automationAllowed() && supportsAutoEject(kind())
                        && !TransferState.hasOpenTransaction() && level instanceof ServerLevel server) {
                    ports.pushConfiguredOutputs(server, itemVisualCommit);
                }
                if (!isLiveServerMachine()) return;
                if (kind() == MachineKind.TERMINAL) {
                    NetworkStockRuleOrchestrator.tickTerminal(this);
                }
            } finally {
                if (isLiveServerMachine()) {
                    clientSync.finishTick(this, bays, activity, structure, execution.networkOnline);
                }
            }
        } finally {
            ticking = false;
        }
    }
    public boolean crank(Player player) { return crank(player, null); }
    boolean crank(Player player, @Nullable TerminalAnchor terminal) { return clientSync.crank(this, player, terminal); }

    boolean applyCopiedSetup(Player player, ConfigurationCardData.MachineSetup setup) {
        return applyCopiedSetup(player, setup, ConfigurationCardData.MASK_ALL);
    }

    boolean applyCopiedSetup(Player player, ConfigurationCardData.MachineSetup setup, int applyMask) {
        return applyCopiedSetup(player, setup, applyMask, ConfigurationCardInteractions.canChangeSecurityViaCard(player, installation.owner()));
    }

    boolean applyCopiedSetup(Player player, ConfigurationCardData.MachineSetup setup, int applyMask, boolean allowSecurity) {
        return orders.applyCopiedSetup(player, setup, applyMask, allowSecurity, sides, structure);
    }

    boolean applyBayCellPartition(Player player, int slot, CellPartitionData.Spec spec) {
        return slots.applyBayCellPartition(player, slot, spec);
    }
    void ensureRegistryLoaded() {
        execution.syncRegistry();
    }

    boolean terminalStepConnected() { return orders.terminalStepConnected(); }

    void batchCommitted(long vented) { orders.batchCommitted(vented); }

    @Nullable Predicate<MachineBlockEntity> activeStoreFilter() { return orders.activeStoreFilter(); }

    @Nullable MatterNetworkInventory activeNetworkInventory(MachineMatterNetwork network) {
        var filter = activeStoreFilter();
        return filter == null ? network.inventory() : network.telemetryInventory(filter);
    }

    /** A null result means no matter was committed. Always tracks touched cell inventories so drives mark dirty reliably. */
    @Nullable List<MatterNetworkInventory.MemberActivity> commitNetworkMatter(MachineMatterNetwork network,
            Map<SubstanceKey, Long> inputs, Map<SubstanceKey, Long> outputs) {
        return commitNetworkMatter(network.inventory(), inputs, outputs);
    }

    @Nullable List<MatterNetworkInventory.MemberActivity> commitNetworkMatter(@Nullable MatterNetworkInventory inventory,
            Map<SubstanceKey, Long> inputs, Map<SubstanceKey, Long> outputs) {
        if (inventory == null) return null;
        return inventory.applyTracked(inputs, outputs);
    }

    void publishNetworkActivity(MachineMatterNetwork network, List<MatterNetworkInventory.MemberActivity> activity) {
        transfers.publishNetworkActivity(network, activity);
    }

    boolean advanceNetworkTransfer(String signature, long units) { return batches.advanceTransfer(signature, units); }
    void completeNetworkTransfer() { batches.completeTransfer(); }
    int matterTransferRate() { return matterNetwork(false).matterRate(this); }
    /** Work units per tick, from the machine tier, a formed structure and speed upgrades. */
    int speed() { return rules.speed(); }
    /** The FE price of one batch with the installed Mekanism-style Speed and Efficiency upgrades. */
    long cost(long base) { return rules.cost(base); }
    int effectiveSavingPercent() { return rules.effectiveSavingPercent(); }
    /** Exact current count in the configured scope. -1 means no readable stock observation. */
    public long targetStock() {
        return targetStockFor(null);
    }
    /** Viewer-scoped target stock so PUBLIC devices never disclose PRIVATE Drive quantities to unauthorized viewers. */
    public long targetStockFor(@Nullable Player viewer) { return orders.targetStockFor(viewer); }
    void resetProgress() { resetProgress(false); }
    /** Only a topology/layout restart retains work, still keyed to the exact job and quantity. */
    void resetProgressRetainingTransfer() { resetProgress(true); }
    private void resetProgress(boolean retainTransfer) { batches.reset(retainTransfer, energy); }

    void cacheNetwork(MachineMatterNetwork network) { transfers.cacheNetwork(network); }

    /**
     * The machine's matter network. One discovery serves every machine it found, so a change costs one bounded
     * scan per network instead of one per machine. A deep check re-reads every node once per game tick.
     */
    MachineMatterNetwork matterNetwork(boolean deep) { return transfers.matterNetwork(deep); }
    /** Recovery parcels restore their real quantity; unknown definitions remain storable by stable key. */
    public long recoverMatter(UUID actor, SubstanceKey key, long maximum) { return transfers.recoverMatter(actor, key, maximum); }
    static long insertable(MatterStore store, SubstanceKey key, long maximum) {
        return MatterStoreJournal.insertable(store, key, maximum);
    }
    /** Integrations must revalidate immediately before dispatching an order on the server thread. */
    public boolean isCurrentNetworkWorker(UUID requester, MachineBlockEntity worker) {
        if (!ownedBy(requester) || !isLiveServerMachine() || worker == null
                || !worker.ownedBy(requester) || !worker.isLiveServerMachine()) return false;
        var network = matterNetwork(true);
        return network.ready() && network.hasWorker(worker);
    }
    TerminalDevicesPayload.Device terminalDevice() {
        return terminalDevice(null);
    }
    TerminalDevicesPayload.Device terminalDevice(@Nullable Player viewer) { return orders.terminalDevice(viewer); }
    boolean queueFromTerminal(String expectedRecipe) {
        return queueFromTerminal(expectedRecipe, null);
    }
    boolean queueFromTerminal(String expectedRecipe, @Nullable Player actor) {
        return orders.queueFromTerminal(expectedRecipe, actor);
    }
    int queuedBatchCount() { return orders.queuedBatchCount(); }
    boolean dispatchTerminalBatches(TerminalJobCoordinator.StepRuntime step, int maxBatches) {
        return orders.dispatchTerminalBatches(step, maxBatches);
    }

    void interruptTerminalStep() { orders.interruptTerminalStep(); }

    void releaseTerminalStep(TerminalJobCoordinator.StepRuntime expected) { orders.releaseTerminalStep(expected); }

    public MachineSnapshot snapshot(int containerId) { return MachineSnapshots.build(this, null, containerId); }
    MachineSnapshot snapshot(@Nullable Player viewer, int containerId) { return MachineSnapshots.build(this, viewer, containerId); }
    MachineProgressPayload progress(int containerId) { return MachineSnapshots.progress(this, containerId); }
    /** A short read-only overlay for a viewer, scoped to drives the viewer is allowed to inspect. */
    public @Nullable Summary summaryFor(Player player, int rows) {
        return canAccess(player) ? MachineSnapshots.summary(this, player, rows) : null;
    }
    public record Summary(String status, int energy, int progress, int duration, long used, long capacity, String storageSource,
                          int types, List<MachineSnapshot.Entry> entries, boolean automation, int fluidAmount, String fluidId,
                          MachineSnapshot.StructureView structure, List<MachineSnapshot.CellView> cells, int staleOrders, int heldOrders) {
        public Summary { entries = List.copyOf(entries); cells = List.copyOf(cells); }
    }

    @Override protected void saveAdditional(ValueOutput output) {
        bays.flush();
        super.saveAdditional(output);
        if (unsupportedData != null) {
            output.store(unsupportedData.copy());
            return;
        }
        output.putInt("schema", MachineSchema.VERSION);
        if (slots.preparationRecoveryMask != 0) output.putInt("preparation_recovery_mask", slots.preparationRecoveryMask);
        installation.saveIdentity(output);
        output.putBoolean("automation", automation);
        if (autoEject && supportsAutoEject(kind())) output.putBoolean("auto_eject", true);
        sides.save(output);
        output.putBoolean("network_jobs", orders.networkJobs());
        if (automationHost != null) output.store("automation_host", RAW_TAG_CODEC, automationHost.save());
        orders.save(output);
        redstone.save(output);
        if (soundLevel != MachineSoundLevel.HIGH) {
            output.putInt("sound_volume", soundLevel.level());
            if (soundLevel.muted()) output.putBoolean("sound_muted", true);
        }
        structure.save(output);
        extensions.save(output);
        MachineWorkPersistence.saveAnalysis(output, execution.analysis);
        output.store("items", ItemStack.OPTIONAL_CODEC.listOf(), slots.snapshot());
        MachineWorkPersistence.saveProgress(output, work, networkControlled(), energy);
        fluids.serialize(output.child("tank"));
    }
    @Override protected void loadAdditional(ValueInput input) {
        clientSync.setLoadingItemVisuals(true);
        try {
            loadMachineState(input);
        } finally {
            clientSync.setLoadingItemVisuals(false);
        }
        // Data replaced in place, for example by a command, changes owner, cells and side roles at once.
        touchObservations();
        // The world save remains authoritative; visual state is derived, never persisted separately.
        if (itemVisualsStable()) {
            if (isLiveServerMachine()) publishItemVisuals();
            else visuals.refreshItems(kind(), this::stack);
        }
    }
    private void loadMachineState(ValueInput input) {
        super.loadAdditional(input);
        interruptTerminalStep();
        worker.release();
        energy.clearCredit();
        resetProgress();
        execution.resetRegistry();
        operations.forgetPreparationRecipe();
        transfers.clearNetwork();
        slots.resetItems();
        var preview = MachineSchema.preview(input, kind(), getContainerSize(), fluids.size());
        String rejection = preview.rejection();
        unsupportedData = null;
        if (rejection != null) {
            // Keep everything exactly as stored; the machine stays inert and its item carries the data unchanged.
            unsupportedData = BlockEntityRawData.readMachine(input);
            installation.loadOwner(input);
            ReMatter.LOGGER.warn("Machine data at {} is kept unchanged and inactive: {}", worldPosition, rejection);
            work.status = "unsupported_data";
            bays.mountAll();
            return;
        }
        installation.loadOwner(input);
        try {
            installation.loadPreferences(input);
            orders.loadSettings(input);
            energy.loadCredit(input);
            redstone.load(input);
            if (ModSounds.workingSound(kind()) == null) {
                soundLevel = MachineSoundLevel.HIGH;
            } else {
                int fallbackLevel = input.getBooleanOr("sound_muted", false) ? 0 : MachineSoundLevel.HIGH.level();
                soundLevel = MachineSoundLevel.byLevel(input.getIntOr("sound_volume", fallbackLevel));
            }
        } catch (RuntimeException invalidSettings) {
            retainUnsupportedData(input);
            return;
        }
        automation = input.getBooleanOr("automation", false);
        autoEject = supportsAutoEject(kind()) && input.getBooleanOr("auto_eject", false);
        sides.load(input, kind());
        orders.loadNetworkMode(input);
        if (kind() == MachineKind.NETWORK_INTERFACE) input.read("automation_host", RAW_TAG_CODEC).ifPresent(raw -> automationHost().load(raw));
        if (!orders.loadControl(input)) {
            retainUnsupportedData(input);
            return;
        }
        slots.preparationRecoveryMask = input.getIntOr("preparation_recovery_mask", 0) & 24;
        structure.load(input);
        try {
            extensions.load(input);
        } catch (RuntimeException invalidExtensions) {
            retainUnsupportedData(input);
            return;
        }
        execution.analysis = MachineWorkPersistence.loadAnalysis(input);
        slots.restore(preview.items().orElseThrow());
        energy.loadPower(input);
        MachineWorkPersistence.loadProgress(input, work, networkControlled());
        fluids.deserialize(input.childOrEmpty("tank"));
        bays.mountAll();
    }

    private void retainUnsupportedData(ValueInput input) {
        unsupportedData = BlockEntityRawData.readMachine(input);
        work.status = "unsupported_data";
        bays.mountAll();
    }

    @Override public Component getDisplayName() { return CustomNames.displayName(installation.customName(), "block.rematter." + kind().id()); }
    @Override public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return canUse(player) ? new MachineMenu(id, inventory, this) : null;
    }

    @Override public int getContainerSize() { return slots.getContainerSize(); }
    @Override public boolean isEmpty() { return slots.isEmpty(); }
    @Override public ItemStack getItem(int index) { return slots.getItem(index); }
    @Override public ItemStack removeItem(int index, int amount) { return slots.removeItem(index, amount); }
    @Override public ItemStack removeItemNoUpdate(int index) { return slots.removeItemNoUpdate(index); }
    @Override public void setItem(int index, ItemStack stack) { slots.setItem(index, stack); }
    @Override public void setItem(int index, ItemStack stack, boolean insideTransaction) {
        slots.setItem(index, stack, insideTransaction);
    }

    /** Atomically updates Decomposer slot 0 without emitting mid-batch neighbor callbacks; caller invokes setChanged(). */
    boolean applyRouteFeedSilent(ItemResource resource, int count) {
        return slots.applyRouteFeedSilent(resource, count);
    }

    /** Restores Decomposer slot 0 during silent route-transfer rollback without emitting callbacks. */
    void restoreRouteFeedSlotSilent(ItemStack previous) { slots.restoreRouteFeedSlotSilent(previous); }
    @Override public void onTransfer(int index, int amountChange, TransactionContext transaction) {
        if (index == 0 && amountChange != 0 && kind() == MachineKind.ANALYZER) inputTransferCommit.updateSnapshots(transaction);
        if (amountChange != 0 && MachineVisuals.showsItems(kind())
                && (index == 0 || index == 1 || (index == 3 || index == 4) && MachineVisuals.showsSecondaryItems(kind()))) {
            itemVisualCommit.updateSnapshots(transaction);
        }
    }
    @Override public boolean stillValid(Player player) { return canUse(player) && Container.stillValidBlockEntity(this, player); }
    @Override public boolean canPlaceItem(int index, ItemStack stack) { return MachineEquipment.accepts(this, index, stack); }
    @Override public boolean canTakeItem(Container target, int index, ItemStack stack) { return ports.canTakeItem(index); }
    @Override public int[] getSlotsForFace(Direction side) { return ports.slotsForFace(side); }
    @Override public boolean canPlaceItemThroughFace(int index, ItemStack stack, Direction side) {
        return ports.canPlaceItemThroughFace(index, stack, side);
    }
    @Override public boolean canTakeItemThroughFace(int index, ItemStack stack, Direction side) {
        return ports.canTakeItemThroughFace(index, side);
    }
    @Override public void clearContent() { slots.clearContent(); }
}
