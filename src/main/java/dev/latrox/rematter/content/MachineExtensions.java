package dev.latrox.rematter.content;

import com.google.gson.*;
import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.chemistry.*;
import dev.latrox.rematter.content.generation.*;
import dev.latrox.rematter.network.MachineActionPayload;
import dev.latrox.rematter.primal.*;
import dev.latrox.rematter.research.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.transfer.access.ItemAccess;
import net.neoforged.neoforge.transfer.energy.EnergyHandler;
import net.neoforged.neoforge.transfer.energy.EnergyHandlerUtil;
import net.neoforged.neoforge.transfer.item.VanillaContainerWrapper;
import net.neoforged.neoforge.transfer.transaction.*;
import org.jspecify.annotations.Nullable;

/** Explicit non-chemistry operations. Ordinary recipes and automation never acquire this payment reserve. */
final class MachineExtensions {
    private static final Gson JSON=new Gson();
    private final MachineBlockEntity machine;
    private UUID machineId=UUID.randomUUID(), researchId, conversionId;
    private String conversionTarget="";
    private long conversionAmount=1000;
    private int conversionProgress;
    private long conversionEnergyPaid;
    private boolean converting, assay, researchRunning;
    private boolean identityCheckpoint;
    private final Set<UUID> checkpointedCells=new HashSet<>();
    private long energyReceiptRevision,partialEnergyDebt,researchEnergyCredit;
    private record StepReceiptMeta(UUID sessionId, int stepIndex) {}
    private final Map<UUID, Long> localResearchEnergyPaid = new LinkedHashMap<>();
    private final Map<UUID, StepReceiptMeta> localResearchStepMeta = new LinkedHashMap<>();
    private @Nullable UUID activeResearchStepOp;
    private long converterFullRetryTick = Long.MIN_VALUE;
    private long converterFullInventoryRev = Long.MIN_VALUE;
    private long checkpointRetryTick;
    private long checkpointBackoffTicks = 100L;
    private final PrimalCells.Journal primal;
    private final PrimalCells.Journal sourceCell;
    private final CrystalBurner burner=new CrystalBurner();
    private long fuelBatchTotal;
    private PassiveGenerators.Evaluation passiveEval=PassiveGenerators.Evaluation.IDLE;
    private long passiveEvalTick=Long.MIN_VALUE;
    private final ControllerEnergyBudget outputBudget=new ControllerEnergyBudget();
    private int primalStability;
    private OreProcessing.LeachingMode leachingMode = OreProcessing.LeachingMode.OFF;
    private long matrixEnergy, matrixLastInRate, matrixLastOutRate, matrixTickIn, matrixTickOut;
    private long matrixRateTick = Long.MIN_VALUE;
    private boolean matrixAutoOutput = true;
    private int matrixPushDepth;
    private final Map<BlockPos, Long> matrixDirectInputTicks = new HashMap<>();
    private record MatrixState(long energy, long tickIn, long tickOut) {}
    private final SnapshotJournal<MatrixState> matrixJournal = new SnapshotJournal<>() {
        @Override protected MatrixState createSnapshot() { return new MatrixState(matrixEnergy, matrixTickIn, matrixTickOut); }
        @Override protected void revertToSnapshot(MatrixState state) {
            matrixEnergy = state.energy();
            matrixTickIn = state.tickIn();
            matrixTickOut = state.tickOut();
        }
        @Override protected void onRootCommit(MatrixState originalState) {
            if (matrixEnergy != originalState.energy()) machine.setChanged();
        }
    };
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
    private static final int MAX_LOCAL_RESEARCH_STEP_RECEIPTS = 256;
    private static final long MAX_RESEARCH_ENERGY_CREDIT = 16_000_000L;
    static final int RESEARCH_SESSIONS_PAGE_SIZE = 32;
    static final int RESEARCH_MATERIALS_PAGE_SIZE = 128;
    private long persistenceBackoffUntil = Long.MIN_VALUE;
    private int activeResearchStepIndex;
    private boolean chargingSlot;
    private record EnergyState(int amount,long revision,long partial,long credit,long conversionPaid,Map<UUID,Long> stepPaid,Map<UUID,StepReceiptMeta> stepMeta){}
    private final SnapshotJournal<EnergyState> energyJournal=new SnapshotJournal<>(){
        @Override protected EnergyState createSnapshot(){return new EnergyState((int)machine.energy().getAmountAsLong(),energyReceiptRevision,partialEnergyDebt,researchEnergyCredit,conversionEnergyPaid,Map.copyOf(localResearchEnergyPaid),Map.copyOf(localResearchStepMeta));}
        @Override protected void revertToSnapshot(EnergyState state){machine.setEnergySilent(state.amount());energyReceiptRevision=state.revision();partialEnergyDebt=state.partial();researchEnergyCredit=state.credit();conversionEnergyPaid=state.conversionPaid();localResearchEnergyPaid.clear();localResearchEnergyPaid.putAll(state.stepPaid());localResearchStepMeta.clear();localResearchStepMeta.putAll(state.stepMeta());}
        @Override protected void onRootCommit(EnergyState originalState){if(machine.energy().getAmountAsLong()!=originalState.amount())machine.publishEnergyChanged();}
    };
    MachineExtensions(MachineBlockEntity machine){this.machine=machine;primal=new PrimalCells.Journal(()->machine.stack(MachineCellAccess.PRIMAL_SLOT));sourceCell=new PrimalCells.Journal(()->machine.stack(0));}
    boolean assayMode(){return assay&&machine.kind()==MachineKind.INDUSTRIAL_PREPARATOR;}
    OreProcessing.LeachingMode leachingMode(){return leachingMode.clamp(machine.kind()==MachineKind.INDUSTRIAL_DECOMPOSER);}
    void setLeachingMode(OreProcessing.LeachingMode mode){leachingMode=mode.clamp(machine.kind()==MachineKind.INDUSTRIAL_DECOMPOSER);}
    boolean isResearchRunning(){return researchRunning&&researchId!=null;}
    private ServerLevel level(){return (ServerLevel)machine.getLevel();}
    private UUID owner(){return machine.networkOwner();}
    private boolean owned(){return machine.networkLive()&&ResearchService.realOwner(level().getServer(),owner());}
    private ResearchSessions engine(){return ResearchService.researchSession(level().getServer());}
    private ResearchContext context(){return ResearchService.context(level().getServer(),owner());}
    private boolean lens(){return machine.stack(MachineCellAccess.DISCOVERY_SLOT).is(PrimalContent.DISCOVERY_LENS.get());}
    private boolean network(){return machine.matterNetwork(false).ready();}
    private int deriveTicks(){return Math.max(1,(ResearchSessions.DERIVE_TICKS+machine.speed()-1)/Math.max(1,machine.speed()));}
    private long deriveEnergy(){return machine.cost(ResearchSessions.DERIVE_ENERGY);}
    private long discoveryEnergy(){return machine.cost(DiscoveryTier.STEP_ENERGY);}
    private boolean pay(UUID operation,long units,long energy,TransactionContext tx){
        long available=researchEnergyCredit+machine.energy().getAmountAsLong();
        if(!owned()||energy>available)return false;
        if(energy>0L&&!canRecordLocalStepEnergy(operation))return false;
        var debit=primal.prepareDebit(operation,units);if(debit.isEmpty())return false;
        ResearchService.recordCellPayment(level().getServer(),owner(),debit.get(),-units,tx);
        ResearchService.recordEnergyPayment(level().getServer(),owner(),machineId,operation,energy,tx);
        energyJournal.updateSnapshots(tx);
        if(!debit.get().apply(tx))return false;
        long fromCredit=Math.min(researchEnergyCredit,energy);
        researchEnergyCredit-=fromCredit;
        long fromBuffer=energy-fromCredit;
        if(fromBuffer>0L)machine.setEnergySilent(Math.toIntExact(machine.energy().getAmountAsLong()-fromBuffer));
        // Record this step's payment individually so even if an earlier flushed step has an unpaid shortfall,
        // energyDebt() never double-charges this newly paid operation.
        if(energy>0L)recordLocalStepEnergy(operation,energy,null);
        var changes=ResearchService.energyChanges(level().getServer(),machineId);
        while(energyReceiptRevision<changes.size()){
            var change=changes.get(Math.toIntExact(energyReceiptRevision));
            long local=localResearchEnergyPaid.getOrDefault(change.operation(),0L);
            if(local>=change.energy()&&partialEnergyDebt==0L){
                long surplus=local-change.energy();
                if(surplus>0L&&availableCreditCapacity()<surplus)break;
                localResearchEnergyPaid.remove(change.operation());
                localResearchStepMeta.remove(change.operation());
                if(surplus>0L)creditRecoveredEnergySilent(surplus);
                energyReceiptRevision++;
            }else break;
        }
        machine.work().energyRate=energy;return true;
    }
    private boolean canActResearch(net.minecraft.world.entity.player.@Nullable Player user){
        if(!owned()||user==null||user.isSpectator())return false;
        if(owner().equals(user.getUUID()))return true;
        return ResearchService.context(level().getServer(),user.getUUID()).identity().equals(context().identity());
    }
    private boolean canRecordLocalStepEnergy(UUID stepOp){
        if(localResearchEnergyPaid.containsKey(stepOp)||localResearchEnergyPaid.size()<MAX_LOCAL_RESEARCH_STEP_RECEIPTS)return true;
        var changes=ResearchService.energyChanges(level().getServer(),machineId);
        int settledCount=(int)Math.min(energyReceiptRevision,changes.size());
        if(settledCount>0){
            var settledOps=new HashSet<UUID>(settledCount);
            for(int i=0;i<settledCount;i++)settledOps.add(changes.get(i).operation());
            localResearchEnergyPaid.keySet().removeIf(settledOps::contains);
            localResearchStepMeta.keySet().removeIf(settledOps::contains);
        }
        return localResearchEnergyPaid.size()<MAX_LOCAL_RESEARCH_STEP_RECEIPTS;
    }
    private boolean payResearchTick(long due,@Nullable TransactionContext tx){
        if(!owned())return false;
        long netDue=due;
        if(activeResearchStepOp!=null&&due>0L&&researchId!=null){
            // If the chunk saved ahead of the research journal before a crash, offset this tick against the
            // already-debited local FE lead so we never double-charge FE or exceed journal energy at flush.
            long localRecorded=localResearchEnergyPaid.getOrDefault(activeResearchStepOp,0L);
            long journalPending=engine().pendingStepEnergy(context(),researchId,activeResearchStepIndex,machineId);
            long prepaidLead=Math.max(0L,localRecorded-journalPending);
            if(prepaidLead>0L){
                netDue=Math.max(0L,due-prepaidLead);
            }
        }
        long available=researchEnergyCredit+machine.energy().getAmountAsLong();
        if(netDue>available)return false;
        if(activeResearchStepOp!=null&&netDue>0L&&!canRecordLocalStepEnergy(activeResearchStepOp))return false;
        if(netDue==0L){
            if(activeResearchStepOp!=null&&researchId!=null){
                localResearchStepMeta.putIfAbsent(activeResearchStepOp,new StepReceiptMeta(researchId,activeResearchStepIndex));
            }
            machine.work().energyRate=0L;
            return true;
        }
        var meta=researchId==null?null:new StepReceiptMeta(researchId,activeResearchStepIndex);
        if(tx!=null){
            energyJournal.updateSnapshots(tx);
            long fromCredit=Math.min(researchEnergyCredit,netDue);
            researchEnergyCredit-=fromCredit;
            long fromBuffer=netDue-fromCredit;
            if(fromBuffer>0L)machine.setEnergySilent(Math.toIntExact(machine.energy().getAmountAsLong()-fromBuffer));
            if(activeResearchStepOp!=null)recordLocalStepEnergy(activeResearchStepOp,netDue,meta);
            machine.work().energyRate=netDue;
            return true;
        }
        long fromCredit=Math.min(researchEnergyCredit,netDue);
        researchEnergyCredit-=fromCredit;
        long fromBuffer=netDue-fromCredit;
        if(fromBuffer>0L)machine.energy().set(Math.toIntExact(machine.energy().getAmountAsLong()-fromBuffer));
        if(activeResearchStepOp!=null)recordLocalStepEnergy(activeResearchStepOp,netDue,meta);
        machine.work().energyRate=netDue;machine.setChanged();return true;
    }
    private void recordLocalStepEnergy(UUID stepOp,long due,@Nullable StepReceiptMeta meta){
        localResearchEnergyPaid.merge(stepOp,due,Math::addExact);
        if(meta!=null)localResearchStepMeta.putIfAbsent(stepOp,meta);
    }
    private long availableCreditCapacity(){
        long room=Math.max(0L,machine.energyCapacity()-machine.energy().getAmountAsLong());
        long creditRoom=Math.max(0L,MAX_RESEARCH_ENERGY_CREDIT-researchEnergyCredit);
        return room>Long.MAX_VALUE-creditRoom?Long.MAX_VALUE:room+creditRoom;
    }
    private void creditRecoveredEnergySilent(long surplus){
        if(surplus<=0L)return;
        long room=Math.max(0L,machine.energyCapacity()-machine.energy().getAmountAsLong());
        long direct=Math.min(room,surplus);
        if(direct>0L)machine.setEnergySilent(Math.toIntExact(machine.energy().getAmountAsLong()+direct));
        long overflow=surplus-direct;
        if(overflow>0L)researchEnergyCredit=Math.min(MAX_RESEARCH_ENERGY_CREDIT,researchEnergyCredit+overflow);
    }
    private void drainRecoveredEnergyCredit(){
        if(researchEnergyCredit<=0L)return;
        long room=Math.max(0L,machine.energyCapacity()-machine.energy().getAmountAsLong());
        long direct=Math.min(room,researchEnergyCredit);
        if(direct>0L){
            researchEnergyCredit-=direct;
            machine.energy().set(Math.toIntExact(machine.energy().getAmountAsLong()+direct));
            machine.setChanged();
        }
    }
    private boolean payConversion(UUID operation,long units,long energy,TransactionContext tx){
        long available=conversionEnergyPaid+machine.energy().getAmountAsLong();
        if(!owned()||energy>available)return false;
        var debit=primal.prepareDebit(operation,units);if(debit.isEmpty())return false;
        ResearchService.recordCellPayment(level().getServer(),owner(),debit.get(),-units,tx);
        ResearchService.recordEnergyPayment(level().getServer(),owner(),machineId,operation,energy,tx);
        energyJournal.updateSnapshots(tx);
        if(!debit.get().apply(tx))return false;
        long fromPaid=Math.min(conversionEnergyPaid,energy);
        conversionEnergyPaid-=fromPaid;
        long remaining=energy-fromPaid;
        if(remaining>0)machine.setEnergySilent(Math.toIntExact(machine.energy().getAmountAsLong()-remaining));
        energyReceiptRevision=ResearchService.energyChanges(level().getServer(),machineId).size();partialEnergyDebt=0;return true;
    }
    /** Reconcile authority-new/BE-old energy before that buffer can run work or emit power. */
    private boolean energyDebt(){
        var debts=ResearchService.energyChanges(level().getServer(),machineId);
        if(energyReceiptRevision>debts.size())return true;
        while(energyReceiptRevision<debts.size()){
            var change=debts.get(Math.toIntExact(energyReceiptRevision));
            long localPaid=localResearchEnergyPaid.getOrDefault(change.operation(),0L);
            if(localPaid<0L)return true;
            long remaining=Math.max(0L,change.energy()-localPaid-partialEnergyDebt);
            if(remaining==0L){
                long surplus=Math.max(0L,localPaid-change.energy());
                if(surplus>0L){
                    long canCredit=Math.min(surplus,availableCreditCapacity());
                    if(canCredit<surplus){
                        if(canCredit>0L){
                            creditRecoveredEnergySilent(canCredit);
                            localResearchEnergyPaid.put(change.operation(),localPaid-canCredit);
                            machine.publishEnergyChanged();
                            machine.setChanged();
                        }
                        // Not an unpaid debt: defer remaining surplus until buffer or credit has room so 0 FE is ever capped away.
                        return false;
                    }
                    creditRecoveredEnergySilent(surplus);
                    machine.publishEnergyChanged();
                }
                localResearchEnergyPaid.remove(change.operation());
                localResearchStepMeta.remove(change.operation());
                energyReceiptRevision++;partialEnergyDebt=0;machine.setChanged();
                continue;
            }
            long fromCredit=Math.min(remaining,researchEnergyCredit);
            if(fromCredit>0){researchEnergyCredit-=fromCredit;partialEnergyDebt+=fromCredit;remaining-=fromCredit;machine.setChanged();}
            long fromConversion=Math.min(remaining,conversionEnergyPaid);
            if(fromConversion>0){conversionEnergyPaid-=fromConversion;partialEnergyDebt+=fromConversion;remaining-=fromConversion;machine.setChanged();}
            long paid=Math.min(remaining,machine.energy().getAmountAsLong());
            if(paid>0){machine.energy().set((int)(machine.energy().getAmountAsLong()-paid));partialEnergyDebt+=paid;machine.setChanged();}
            if(paid<remaining)return true;
            localResearchEnergyPaid.remove(change.operation());
            localResearchStepMeta.remove(change.operation());
            energyReceiptRevision++;partialEnergyDebt=0;machine.setChanged();
        }
        reconcileOrphanedStepReceipts();
        drainRecoveredEnergyCredit();
        return false;
    }
    /** Credits pre-crash local step FE once if another Analyzer completed or closed that step without a journal entry for this machine. */
    private void reconcileOrphanedStepReceipts(){
        if(localResearchEnergyPaid.isEmpty()||localResearchStepMeta.isEmpty()||!owned())return;
        var eng=engine();
        boolean changed=false;
        var it=localResearchStepMeta.entrySet().iterator();
        while(it.hasNext()){
            var entry=it.next();
            UUID op=entry.getKey();
            var meta=entry.getValue();
            Long stored=localResearchEnergyPaid.get(op);
            if(stored==null){it.remove();continue;}
            if(eng.stepOrphanedForMachine(meta.sessionId(),meta.stepIndex(),machineId,op)){
                long canCredit=Math.min(stored,availableCreditCapacity());
                if(canCredit<stored){
                    if(canCredit>0L){
                        creditRecoveredEnergySilent(canCredit);
                        localResearchEnergyPaid.put(op,stored-canCredit);
                        machine.publishEnergyChanged();
                        changed=true;
                    }
                    continue; // Keep remaining uncredited surplus on the receipt until buffer/credit drains.
                }
                localResearchEnergyPaid.remove(op);
                it.remove();
                if(stored>0L){
                    creditRecoveredEnergySilent(stored);
                    machine.publishEnergyChanged();
                }
                changed=true;
            }
        }
        if(changed)machine.setChanged();
    }
    private boolean checkpoint(boolean ordinaryOutput){
        if(level().getGameTime()<checkpointRetryTick)return false;
        if(Transaction.getCurrentOpenedTransaction()!=null)throw new IllegalStateException("Identity checkpoint inside transfer");
        var containers=new LinkedHashSet<MachineBlockEntity>();containers.add(machine);
        if(ordinaryOutput)containers.addAll(machine.matterNetwork(true).checkpointStores());
        var server=level().getServer();
        var containerLevels=new IdentityHashMap<MachineBlockEntity,ServerLevel>();
        for(var container:containers){
            if(!(container.getLevel() instanceof ServerLevel containerLevel)||containerLevel.getServer()!=server||!container.networkLive()){
                return false;
            }
            containerLevels.put(container,containerLevel);
        }
        boolean changed=false;
        for(var container:containers){
            var extension=container.extensions();var ids=new HashSet<>(container.establishCellIdentities());
            if(container==machine){
                var stack=primal.stack();var state=PrimalCells.state(stack);
                if(state.isPresent()){
                    var value=state.get();
                    if(value.cellId().equals(new UUID(0,0))){value=new PrimalCellData.State(UUID.randomUUID(),value.amount(),value.authorityRevision(),value.receipts());stack.set(PrimalCellData.TYPE.get(),PrimalCellData.from(value));}
                    ids.add(value.cellId());
                }
            }
            if(!extension.identityCheckpoint||!extension.checkpointedCells.containsAll(ids)){extension.identityCheckpoint=true;extension.checkpointedCells.clear();extension.checkpointedCells.addAll(ids);container.setChanged();changed=true;}
        }
        if(!changed)return true;
        server.saveEverything(true,true,true);
        try{
            for(var container:containers){
                var containerLevel=containerLevels.get(container);
                if(containerLevel==null||container.getLevel()!=containerLevel||!container.networkLive())throw new java.io.IOException("Payment container unloaded during save");
                var saved=IdentityCheckpointReader.blockEntity(containerLevel,container.getBlockPos()).orElseThrow(()->new java.io.IOException("Missing saved payment container"));
                var extension=container.extensions();
                if(!saved.getStringOr("extension_id","").equals(extension.machineId.toString())||!saved.getBooleanOr("identity_checkpoint",false))throw new java.io.IOException("Controller identity was not saved");
                var items=ItemStack.OPTIONAL_CODEC.listOf().parse(containerLevel.registryAccess().createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE),saved.get("items")).getOrThrow();
                for(int slot=0;slot<MachineCellAccess.INVENTORY_SIZE;slot++){
                    var current=container.stack(slot);
                    if(current.getItem() instanceof MatterCellItem||current.getItem() instanceof PrimalCellItem)
                        if(items.size()<=slot||!ItemStack.matches(current,items.get(slot)))throw new java.io.IOException("Cell identity was not saved");
                }
            }
            checkpointBackoffTicks=100L;
            return true;
        }catch(java.io.IOException|RuntimeException failure){
            for(var container:containers){container.extensions().identityCheckpoint=false;container.extensions().checkpointedCells.clear();container.setChanged();}
            checkpointRetryTick=level().getGameTime()+checkpointBackoffTicks;
            checkpointBackoffTicks=Math.min(1200L,checkpointBackoffTicks*2L);
            ReMatter.LOGGER.error("Research/conversion paused: payment identities failed physical save readback",failure);return false;
        }
    }
    boolean tick(){
        if(!machine.networkLive())return false;
        if((machine.kind()==MachineKind.ANALYZER||machine.kind()==MachineKind.PRIMAL_CONVERTER)&&!ResearchService.financialReady(level().getServer())){machine.work().status="unsupported_data";return true;}
        if((machine.kind()==MachineKind.ANALYZER||machine.kind()==MachineKind.PRIMAL_CONVERTER||energyReceiptRevision>0||partialEnergyDebt>0||researchEnergyCredit>0||!localResearchEnergyPaid.isEmpty())&&energyDebt()){
            machine.work().status="research_energy_debt";return true;
        }
        if(researchEnergyCredit>0L)drainRecoveredEnergyCredit();
        if(machine.kind().passiveGenerator()){tickPassiveGenerator();return true;}
        if(machine.kind().crystalGenerator()){tickGenerator();return true;}
        if(machine.kind().isEnergyMatrix()){tickEnergyMatrix();return true;}
        if(machine.kind().isEnergyReactor()){tickEnergyReactor();return true;}
        try{
            if((machine.kind()==MachineKind.ANALYZER||machine.kind()==MachineKind.PRIMAL_CONVERTER)
                    &&level().getGameTime()<persistenceBackoffUntil){
                machine.work().processedThisTick=false;
                machine.work().status="unsupported_data";
                return true;
            }
            if(machine.kind()==MachineKind.PRIMAL_CONVERTER){tickConverter();return true;}
            if(machine.kind()==MachineKind.PRIMAL_REACTOR){tickPrimalReactor();return true;}
            if(machine.kind()!=MachineKind.ANALYZER||!researchRunning||researchId==null)return false;
            if(!owned()){machine.work().status="research_owner";return true;}
            // Detach before redstone gating so pausing/closing the session on Analyzer B never waits to swallow a pending pulse on A.
            var info=engine().tickInfo(context(),researchId).orElse(null);
            if(info==null){
                researchRunning=false;
                machine.work().processedThisTick=false;
                machine.work().status="research_identity_changed";
                machine.setChanged();
                return true;
            }
            if(info.closed()){
                researchRunning=false;
                machine.work().progress=info.completedSteps()*info.stepTicks()+info.elapsedTicks();
                machine.work().duration=info.totalSteps()*info.stepTicks();
                machine.work().processedThisTick=false;
                machine.work().status=info.state()==ResearchSessions.State.COMPLETE?"research_complete":info.refundDue()>0L?"research_refund":"research_complete";
                machine.setChanged();
                return true;
            }
            if(info.state()==ResearchSessions.State.PAUSED||info.state()==ResearchSessions.State.DEFINITION_CHANGED){
                researchRunning=false;
                machine.work().processedThisTick=false;
                machine.work().status="research_paused";
                machine.setChanged();
                return true;
            }
            if(!machine.redstoneAllowsWork()){machine.work().status="redstone_paused";return true;}
            long energy=info.mode()==ResearchSessions.Mode.DISCOVERY?discoveryEnergy():deriveEnergy();
            int ticks=info.mode()==ResearchSessions.Mode.DISCOVERY?DiscoveryTier.STEP_TICKS:deriveTicks();
            if(!checkpoint(false)){machine.work().status="identity_checkpoint";return true;}
            activeResearchStepIndex=info.completedSteps();
            activeResearchStepOp=ResearchSessions.stepEnergyOperation(researchId,info.completedSteps(),machineId);
            ResearchSessions.Result result;
            try{
                result=engine().advance(context(),researchId,level().getGameTime(),lens(),network(),energy,ticks,this::pay,this::payResearchTick,machineId);
            }finally{
                activeResearchStepOp=null;
                activeResearchStepIndex=0;
            }
            if(result==ResearchSessions.Result.LEARNED&&info.mode()==ResearchSessions.Mode.DERIVE)machine.guidance(dev.latrox.rematter.guide.GuidanceEvent.ON_PAPER);
            var updated=engine().tickInfo(context(),researchId).orElse(info);
            // Settle our just-flushed step FE watermark immediately when no delta remains.
            if(result==ResearchSessions.Result.LEARNED||result==ResearchSessions.Result.REFUND_DUE||result==ResearchSessions.Result.PAID)energyDebt();
            machine.work().progress=updated.completedSteps()*updated.stepTicks()+updated.elapsedTicks();
            machine.work().duration=updated.totalSteps()*updated.stepTicks();
            machine.work().processedThisTick=result==ResearchSessions.Result.PAID||result==ResearchSessions.Result.WORKING||result==ResearchSessions.Result.LEARNED;
            machine.work().status=switch(result){
                case LEARNED->"research_complete";
                case REFUND_DUE->"research_refund";
                case PAUSED->"research_paused";
                case UNAVAILABLE->updated.closed()?(updated.state()==ResearchSessions.State.COMPLETE?"research_complete":updated.refundDue()>0L?"research_refund":"research_complete"):"research_paused";
                case WAITING->"research_payment";
                default->"researching";
            };
            if(result==ResearchSessions.Result.LEARNED||result==ResearchSessions.Result.REFUND_DUE
                    ||(result==ResearchSessions.Result.UNAVAILABLE&&updated.closed())){
                researchRunning=false;
                machine.consumeRedstonePulse();
                if(result==ResearchSessions.Result.LEARNED&&machine.soundGain()>0.0F)ModSounds.play(level(),machine.getBlockPos(),ModSounds.ANALYZER_COMPLETE,machine.soundGain(),1.0F);
            }else if(result==ResearchSessions.Result.PAUSED&&(updated.state()==ResearchSessions.State.PAUSED||updated.state()==ResearchSessions.State.DEFINITION_CHANGED)){
                researchRunning=false;
            }
            machine.setChanged();return true;
        }catch(ResearchPersistenceException failure){
            ReMatter.LOGGER.error("Research/conversion persistence failure on {} at {}; machine paused fail-closed",machine.kind().id(),machine.getBlockPos(),failure);
            persistenceBackoffUntil=level().getGameTime()+200L;
            if(machine.kind()==MachineKind.ANALYZER)researchRunning=false;
            if(machine.kind()==MachineKind.PRIMAL_CONVERTER&&conversionEnergyPaid==0L){converting=false;conversionProgress=0;}
            machine.work().processedThisTick=false;
            machine.work().status="unsupported_data";
            machine.setChanged();
            return true;
        }
    }
    int primalStability() { return primalStability; }
    int primalMaxStability() {
        return machine.kind() == MachineKind.PRIMAL_REACTOR
                ? PrimalReactorRecipes.seedMaxStability(machine.stack(MachineCellAccess.DISCOVERY_SLOT)) : 0;
    }
    long availablePrimalTotal() {
        return availablePrimalTotal(null);
    }
    long availablePrimalTotal(net.minecraft.world.entity.player.@Nullable Player viewer) {
        var local = PrimalCells.view(primal.stack());
        long localAmount = local.readable() ? local.amount() : 0L;
        var net = machine.matterNetwork(false);
        long netAmount = viewer == null ? net.primalAmount() : net.primalAmount(machine.securityMode(), viewer);
        return Math.addExact(localAmount, netAmount);
    }
    long matrixEnergy() { return matrixEnergy; }
    long matrixCapacity() {
        return machine.kind().isEnergyMatrix() && machine.industrialStructureReady()
                ? IndustrialStructure.inspect(machine).performance().matrixCapacity() : 0L;
    }
    long matrixTransferRate() {
        return machine.kind().isEnergyMatrix() && machine.industrialStructureReady()
                ? IndustrialStructure.inspect(machine).performance().matrixTransferRate() : 0L;
    }
    long matrixInRate() { return matrixLastInRate; }
    long matrixOutRate() { return matrixLastOutRate; }
    boolean matrixAutoOutput() { return matrixAutoOutput; }
    int matrixFillPermille() {
        long cap = matrixCapacity();
        if (cap <= 0L || matrixEnergy <= 0L) return 0;
        return (int) Math.clamp(Math.min(matrixEnergy, cap) * 1_000L / cap, 0L, 1_000L);
    }

    private void advanceMatrixRateWindow(long now) {
        if (matrixRateTick == now) return;
        matrixLastInRate = (matrixRateTick != Long.MIN_VALUE && now == matrixRateTick + 1L) ? matrixTickIn : 0L;
        matrixLastOutRate = (matrixRateTick != Long.MIN_VALUE && now == matrixRateTick + 1L) ? matrixTickOut : 0L;
        matrixTickIn = 0L;
        matrixTickOut = 0L;
        matrixRateTick = now;
    }

    private int insertMatrixEnergy(int amount, TransactionContext tx) {
        net.neoforged.neoforge.transfer.TransferPreconditions.checkNonNegative(amount);
        if (!machine.networkLive() || !machine.kind().isEnergyMatrix() || !machine.industrialStructureReady()) return 0;
        advanceMatrixRateWindow(level().getGameTime());
        long cap = matrixCapacity();
        long rate = matrixTransferRate();
        long room = Math.max(0L, cap - matrixEnergy);
        long budget = Math.max(0L, rate - matrixTickIn);
        int added = (int) Math.min((long) amount, Math.min(room, budget));
        if (added > 0) {
            matrixJournal.updateSnapshots(tx);
            matrixEnergy += added;
            matrixTickIn += added;
        }
        return added;
    }

    private int extractMatrixEnergy(int amount, TransactionContext tx) {
        net.neoforged.neoforge.transfer.TransferPreconditions.checkNonNegative(amount);
        if (!machine.networkLive() || !machine.kind().isEnergyMatrix() || !machine.industrialStructureReady()) return 0;
        advanceMatrixRateWindow(level().getGameTime());
        long rate = matrixTransferRate();
        long budget = Math.max(0L, rate - matrixTickOut);
        int taken = (int) Math.min((long) amount, Math.min(matrixEnergy, budget));
        if (taken > 0) {
            matrixJournal.updateSnapshots(tx);
            matrixEnergy -= taken;
            matrixTickOut += taken;
        }
        return taken;
    }

    private final EnergyHandler matrixItemSink = new EnergyHandler() {
        @Override public long getAmountAsLong() { return matrixEnergy; }
        @Override public long getCapacityAsLong() { return matrixCapacity(); }
        @Override public int insert(int amount, TransactionContext tx) { return insertMatrixEnergy(amount, tx); }
        @Override public int extract(int amount, TransactionContext tx) { return 0; }
    };

    private final EnergyHandler matrixItemSource = new EnergyHandler() {
        @Override public long getAmountAsLong() { return matrixEnergy; }
        @Override public long getCapacityAsLong() { return matrixCapacity(); }
        @Override public int insert(int amount, TransactionContext tx) { return 0; }
        @Override public int extract(int amount, TransactionContext tx) { return extractMatrixEnergy(amount, tx); }
    };

    EnergyHandler matrixPortEnergy(BlockPos portPos, Direction side, MachinePortMode portMode) {
        BlockPos immutablePort = portPos.immutable();
        boolean allowInsert = portMode == MachinePortMode.AUTOMATIC || portMode == MachinePortMode.POWER;
        boolean allowExtract = portMode == MachinePortMode.AUTOMATIC || portMode == MachinePortMode.POWER_OUTPUT;
        return new EnergyHandler() {
            @Override public long getAmountAsLong() { return machine.networkLive() && machine.industrialStructureReady() ? matrixEnergy : 0L; }
            @Override public long getCapacityAsLong() { return machine.networkLive() && machine.industrialStructureReady() ? matrixCapacity() : 0L; }
            @Override public int insert(int amount, TransactionContext tx) {
                net.neoforged.neoforge.transfer.TransferPreconditions.checkNonNegative(amount);
                if (!allowInsert || matrixPushDepth > 0) return 0;
                int added = insertMatrixEnergy(amount, tx);
                if (added > 0 && isDirectMatrixNeighbor(immutablePort, side)) {
                    long tick = level().getGameTime();
                    new RootCommitJournal(() -> matrixDirectInputTicks.put(immutablePort, tick)).updateSnapshots(tx);
                }
                return added;
            }
            @Override public int extract(int amount, TransactionContext tx) {
                net.neoforged.neoforge.transfer.TransferPreconditions.checkNonNegative(amount);
                return allowExtract ? extractMatrixEnergy(amount, tx) : 0;
            }
        };
    }

    private boolean isDirectMatrixNeighbor(BlockPos portPos, Direction outward) {
        return MatterCablePower.isDirectEnergyNeighbor(level(), portPos.relative(outward));
    }

    private void tickEnergyMatrix() {
        var work = machine.work();
        long now = level().getGameTime();
        advanceMatrixRateWindow(now);
        if (!machine.industrialStructureReady()) {
            work.status = IndustrialStructure.inspect(machine).diagnostic();
            return;
        }
        var formation = IndustrialStructure.inspect(machine);
        long cap = formation.performance().matrixCapacity();
        long rate = formation.performance().matrixTransferRate();
        var itemHandler = VanillaContainerWrapper.of(machine);

        // 1. Drain discharge item in slot 0 into the matrix.
        if (!chargingSlot && machine.networkLive() && Transaction.getCurrentOpenedTransaction() == null
                && !machine.stack(0).isEmpty() && machine.stack(0).getCount() == 1
                && matrixEnergy < cap && matrixTickIn < rate) {
            chargingSlot = true;
            try {
                var source = ItemAccess.forHandlerIndexStrict(itemHandler, 0).getCapability(Capabilities.Energy.ITEM);
                int offer = (int) Math.min(Integer.MAX_VALUE, Math.max(0L, rate - matrixTickIn));
                if (source != null && offer > 0 && source.getAmountAsLong() > 0 && machine.networkLive()) {
                    try (var tx = Transaction.openRoot()) {
                        if (EnergyHandlerUtil.move(source, matrixItemSink, offer, tx) > 0) tx.commit();
                    }
                }
            } finally {
                chargingSlot = false;
            }
        }
        if (!machine.networkLive() || machine.hasUnsupportedData()) return;
        if (!machine.industrialStructureReady()) {
            work.status = IndustrialStructure.inspect(machine).diagnostic();
            return;
        }
        formation = IndustrialStructure.inspect(machine);
        cap = formation.performance().matrixCapacity();
        rate = formation.performance().matrixTransferRate();

        // 2. Charge item in slot 1 FIRST so internal charging always has priority over external output.
        if (!chargingSlot && machine.networkLive() && Transaction.getCurrentOpenedTransaction() == null
                && !machine.stack(1).isEmpty() && machine.stack(1).getCount() == 1
                && matrixEnergy > 0 && matrixTickOut < rate) {
            chargingSlot = true;
            try {
                var sink = ItemAccess.forHandlerIndexStrict(itemHandler, 1).getCapability(Capabilities.Energy.ITEM);
                int offer = (int) Math.min(Integer.MAX_VALUE, Math.max(0L, rate - matrixTickOut));
                if (sink != null && offer > 0 && sink.getAmountAsLong() < sink.getCapacityAsLong() && machine.networkLive()) {
                    try (var tx = Transaction.openRoot()) {
                        if (EnergyHandlerUtil.move(matrixItemSource, sink, offer, tx) > 0) tx.commit();
                    }
                }
            } finally {
                chargingSlot = false;
            }
        }
        if (!machine.networkLive() || machine.hasUnsupportedData()) return;
        if (!machine.industrialStructureReady()) {
            work.status = IndustrialStructure.inspect(machine).diagnostic();
            return;
        }
        formation = IndustrialStructure.inspect(machine);
        cap = formation.performance().matrixCapacity();
        rate = formation.performance().matrixTransferRate();

        // 3. Push remaining surplus power out of formed POWER_OUTPUT ports (always) and AUTOMATIC ports (when Auto-Output is enabled), while Redstone allows.
        if (matrixEnergy > 0 && matrixTickOut < rate && machine.redstoneAllowsWork()) {
            for (var port : formation.ports()) {
                if (!machine.networkLive() || machine.hasUnsupportedData() || !machine.industrialStructureReady()
                        || !machine.redstoneAllowsWork()) break;
                var liveFormation = IndustrialStructure.inspect(machine);
                if (!liveFormation.formed()) break;
                rate = liveFormation.performance().matrixTransferRate();
                if (matrixEnergy <= 0 || matrixTickOut >= rate) break;
                if (!level().hasChunkAt(port.position())) continue;
                if (!(level().getBlockEntity(port.position()) instanceof MachinePortBlockEntity portEntity)) continue;
                if (portEntity.controller(port.outward()) != machine && portEntity.controller(null) != machine) continue;
                var portMode = portEntity.mode();
                boolean pushes = portMode == MachinePortMode.POWER_OUTPUT
                        || (matrixAutoOutput && portMode == MachinePortMode.AUTOMATIC);
                if (!pushes) continue;
                long lastIn = matrixDirectInputTicks.getOrDefault(port.position(), -10L);
                if (portMode == MachinePortMode.AUTOMATIC && now - lastIn <= 1L) continue;
                BlockPos target = port.position().relative(port.outward());
                if (level().getChunkSource().getChunkNow(target.getX() >> 4, target.getZ() >> 4) == null) continue;
                if (level().getBlockEntity(target) instanceof MachinePortBlockEntity otherPort
                        && otherPort.controller(port.outward().getOpposite()) == machine) continue;
                var sink = level().getCapability(Capabilities.Energy.BLOCK, target, port.outward().getOpposite());
                if (sink == null) continue;
                MatterCablePower.energizeIfCable(sink);
                int offer = (int) Math.min(Integer.MAX_VALUE, Math.max(0L, rate - matrixTickOut));
                if (offer <= 0) break;
                matrixPushDepth++;
                try (var tx = Transaction.openRoot()) {
                    if (EnergyHandlerUtil.move(matrixItemSource, sink, offer, tx) > 0) tx.commit();
                } finally {
                    matrixPushDepth--;
                }
            }
        }
        if (!machine.networkLive() || machine.hasUnsupportedData()) return;

        boolean flowing = matrixTickIn > 0 || matrixTickOut > 0;
        work.processedThisTick = flowing || matrixEnergy > 0;
        work.energyRate = flowing ? Math.max(matrixTickIn, matrixTickOut) : 0L;
        work.status = cap > 0 && matrixEnergy >= cap ? "energy_full" : flowing ? "working" : "ready";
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

    private int pushRoundRobin;

    private static int moveEnergy(EnergyHandler source, EnergyHandler sink, int offer) {
        if (offer <= 0) return 0;
        try (var tx = Transaction.openRoot()) {
            int moved = EnergyHandlerUtil.move(source, sink, offer, tx);
            if (moved > 0) tx.commit();
            return moved;
        }
    }

    private void distributeEnergyFairly(EnergyHandler source, List<EnergyHandler> sinks, long maxTotalOffer) {
        if (sinks.isEmpty() || maxTotalOffer <= 0L || source.getAmountAsLong() <= 0L) return;
        pushRoundRobin = distributeEnergyFairly(source, sinks, maxTotalOffer, pushRoundRobin);
    }

    static int distributeEnergyFairly(EnergyHandler source, List<EnergyHandler> sinks, long maxTotalOffer, int startCursor) {
        int n = sinks.size();
        if (n == 0 || maxTotalOffer <= 0L) return startCursor;
        long remaining = Math.min(maxTotalOffer, source.getAmountAsLong());
        if (remaining <= 0L) return startCursor;
        int start = Math.floorMod(startCursor, n);
        long baseShare = remaining / n;
        long extra = remaining % n;
        for (int i = 0; i < n; i++) {
            long offer = baseShare + (i < extra ? 1L : 0L);
            if (offer <= 0L) continue;
            int idx = (start + i) % n;
            while (offer > 0L) {
                int step = (int) Math.min(Integer.MAX_VALUE, offer);
                int moved = moveEnergy(source, sinks.get(idx), step);
                remaining -= moved;
                offer -= moved;
                if (moved < step) break;
            }
        }
        for (int i = 0; i < n && remaining > 0L; i++) {
            int idx = (start + i) % n;
            while (remaining > 0L) {
                int step = (int) Math.min(Integer.MAX_VALUE, remaining);
                int moved = moveEnergy(source, sinks.get(idx), step);
                remaining -= moved;
                if (moved < step) break;
            }
        }
        return startCursor + 1;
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
            if (!level().hasChunkAt(port.position())) continue;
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
        distributeEnergyFairly(reactorSource, sinks, Math.min(reactorEnergy, remainingBudget));
    }

    private void chargeReactorSlot(long maxOut) {
        if (chargingSlot || !machine.networkLive() || Transaction.getCurrentOpenedTransaction() != null) return;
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

    private void tickEnergyReactor() {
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
        boolean burningCrystalRemainder = reactorFuelMode == EnergyReactorRecipes.FuelMode.CRYSTAL && burner.remaining() > 0L;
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
                var plan = burner.tickMulti(scaledBurnDemand, usableFuel, usableItems);
                if (!burner.apply(plan)) {
                    failStatus = "unsupported_data";
                    break;
                }
                if (plan.changesState()) {
                    if (plan.consumedItems() > 0) {
                        machine.stack(0).shrink(plan.consumedItems());
                        machine.consumeRedstonePulse();
                        fuelBatchTotal = plan.nextRemaining() > 0L
                                ? Math.max(plan.producedEnergy() + plan.nextRemaining(), fuel != null ? (long) (plan.consumedItems() / fuel.count()) * fuel.energy() : 0L)
                                : 0L;
                    } else if (plan.nextRemaining() == 0L) {
                        fuelBatchTotal = 0L;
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
                    failStatus = !burner.readable() ? "unsupported_data" : (fuel != null && usableFuel == null) ? "waiting_buffer_room" : "generator_fuel";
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

    private void tickPrimalReactor() {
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
        if (machine.energy().getAmountAsLong() < due) {
            decayPrimalStability();
            work.status = "insufficient_energy";
            return;
        }
        if (!inProgress) {
            work.job = jobFingerprint;
            work.restoredLanes = lanes;
        }
        if (due > 0) {
            machine.setEnergySilent((int) (machine.energy().getAmountAsLong() - due));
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
        if (!owned() || ResearchService.knownSubstances(level(), owner()).stream()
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
        if (machine.energy().getAmountAsLong() < due) {
            decayPrimalStability();
            work.status = "insufficient_energy";
            return;
        }
        if (!inProgress) {
            work.job = jobFingerprint;
            work.restoredLanes = lanes;
        }
        if (due > 0) {
            machine.setEnergySilent((int) (machine.energy().getAmountAsLong() - due));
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

    private PrimalPricing.Quote quote(){
        var known=ResearchService.knownSubstances(level(),owner());
        return PrimalPricing.quote(ReMatter.chemistry(),SubstanceKey.of(conversionTarget,Phase.SOLID),conversionAmount,id->known.stream().anyMatch(k->k.id().equals(id)));
    }
    private void tickConverter(){
        var work=machine.work();
        if(!owned()){work.status="research_owner";return;}
        var openClaims=ResearchService.openConversionClaims(level().getServer(),owner(),machineId);
        for(var claim:openClaims){
            var network=machine.matterNetwork(true);
            if(!network.ready()){work.status=network.status();return;}
            long invRev=network.inventory()!=null?network.inventory().revision():Long.MIN_VALUE;
            long now=level().getGameTime();
            if(now<converterFullRetryTick&&invRev==converterFullInventoryRev){work.status="output_full";return;}
            if(!ConverterDestination.observe(network,claim.target(),claim.remaining()).ready()){
                converterFullRetryTick=now+10L;converterFullInventoryRev=invRev;
                work.status="output_full";return;
            }
            if(!checkpoint(true)){work.status="identity_checkpoint";return;}
            long paid=ResearchService.claimConversion(level().getServer(),owner(),claim.id(),claim.remaining(),
                    (op,target,amount,tx)->network.credit(machine,op,target,amount,tx));
            if(paid==0){
                converterFullRetryTick=now+10L;converterFullInventoryRev=invRev;
                work.status="output_full";return;
            }
            converterFullRetryTick=Long.MIN_VALUE;
            network.markChanged();work.status="ready";machine.setChanged();return;
        }
        if(!converting){work.status="awaiting_request";return;}
        if(!machine.redstoneAllowsWork()){work.status="redstone_paused";return;}
        PrimalPricing.Quote quote;
        try{quote=quote();}catch(IllegalArgumentException|ArithmeticException invalid){work.status="requires_research";return;}
        var network=machine.matterNetwork(true);
        if(!network.ready()){work.status=network.status();return;}
        if(!ConverterDestination.observe(network,quote.target(),quote.output()).ready()){work.status="output_full";return;}
        if(PrimalCells.view(primal.stack()).amount()<quote.primal()){work.status="research_payment";return;}
        long due=MachineEnergyPolicy.stepEnergy(quote.energy(),conversionProgress,1,quote.ticks(),conversionEnergyPaid);
        if(machine.energy().getAmountAsLong()<due){work.status="research_payment";return;}
        if(due>0){
            machine.setEnergySilent((int)(machine.energy().getAmountAsLong()-due));
            conversionEnergyPaid+=due;
            work.energyRate=due;
        }
        conversionProgress=Math.min(quote.ticks(),conversionProgress+1);work.progress=conversionProgress;work.duration=quote.ticks();work.processedThisTick=true;work.status="working";
        boolean transferred=machine.advanceNetworkTransfer(conversionId.toString(),quote.output());
        if(conversionProgress<quote.ticks()){machine.setChanged();return;}
        if(!transferred){work.status="cable_limited";return;}
        if(!checkpoint(true)){work.status="identity_checkpoint";return;}
        var result=ResearchService.commitConversion(level().getServer(),owner(),machineId,conversionId,quote.target(),quote.output(),quote.energy(),this::payConversion);
        if(result.isPresent()){converting=false;conversionId=null;conversionProgress=0;conversionEnergyPaid=0;machine.consumeRedstonePulse();machine.completeNetworkTransfer();work.status="ready";machine.guidance(dev.latrox.rematter.guide.GuidanceEvent.ONE_WAY);}
        else work.status="research_payment";
        machine.setChanged();
    }
    boolean action(MachineActionPayload request){
        return action(null,request);
    }
    boolean action(net.minecraft.world.entity.player.@Nullable Player user, MachineActionPayload request) {
        if (!machine.networkLive()) return false;
        if (request.action() == MachineActionPayload.Action.BLUEPRINT_BUILD) {
            if (user == null || !IndustrialStructure.isIndustrial(machine.kind()) || IndustrialStructure.inspect(machine).formed()) return false;
            var res = IndustrialAutoBuilder.build(level(), user, machine);
            return res != IndustrialAutoBuilder.Result.DENIED;
        }
        try{
            switch(request.action()){
                case BLUEPRINT_STEP_UP,BLUEPRINT_STEP_DOWN->{
                    if(!IndustrialStructure.isIndustrial(machine.kind())||IndustrialStructure.inspect(machine).formed())return false;
                    var param=IndustrialBlueprint.Parameter.valueOf(request.target());
                    int step=Math.clamp((int)Math.max(1L,request.amount()),1,16);
                    return machine.adjustIndustrialBlueprint(param,request.action()==MachineActionPayload.Action.BLUEPRINT_STEP_UP?step:-step);
                }
                case BLUEPRINT_RESET->{
                    return IndustrialStructure.isIndustrial(machine.kind())&&!IndustrialStructure.inspect(machine).formed()&&machine.resetIndustrialBlueprint();
                }
                case TOGGLE_MATRIX_OUTPUT->{
                    if(!machine.kind().isEnergyMatrix())return false;
                    matrixAutoOutput=!matrixAutoOutput;
                    machine.setChanged();
                    return true;
                }
                case SET_REACTOR_FUEL_MODE->{
                    if(!machine.kind().isEnergyReactor())return false;
                    var next=EnergyReactorRecipes.FuelMode.load(request.target());
                    if(reactorFuelMode==next)return false;
                    reactorFuelMode=next;
                    machine.onActorConfigured(user);
                    machine.setChanged();
                    return true;
                }
                case SET_REACTOR_MATTER_FILTER->{
                    if(!machine.kind().isEnergyReactor())return false;
                    var next=request.target().isEmpty()?reactorMatterFilter.next():EnergyReactorRecipes.MatterFuelFilter.load(request.target());
                    if(reactorMatterFilter==next)return false;
                    reactorMatterFilter=next;
                    machine.onActorConfigured(user);
                    machine.setChanged();
                    return true;
                }
                case SET_REACTOR_COOLANT_MODE->{
                    if(!machine.kind().isEnergyReactor())return false;
                    var next=request.target().isEmpty()?reactorCoolantMode.next():EnergyReactorRecipes.CoolantMode.load(request.target());
                    if(reactorCoolantMode==next)return false;
                    reactorCoolantMode=next;
                    machine.onActorConfigured(user);
                    machine.setChanged();
                    return true;
                }
                case TOGGLE_REACTOR_NET_PRIMAL->{
                    if(!machine.kind().isEnergyReactor())return false;
                    reactorAllowNetworkPrimal=!reactorAllowNetworkPrimal;
                    machine.onActorConfigured(user);
                    machine.setChanged();
                    return true;
                }
                case SET_LEACHING_MODE->{
                    if(machine.kind()!=MachineKind.INDUSTRIAL_DECOMPOSER)return false;
                    var next=request.target().isEmpty()?leachingMode().next(true):OreProcessing.LeachingMode.load(request.target()).clamp(true);
                    if(leachingMode()==next)return false;
                    leachingMode=next;
                    if (user != null && !machine.ownedBy(user.getUUID())
                            && (machine.running() || machine.targetActive() || machine.hasActiveTerminalStep())) {
                        machine.onActorConfigured(user);
                    }
                    machine.resetProgress();
                    machine.setChanged();
                    return true;
                }
                case SET_CUSTOM_NAME->{
                    machine.setCustomName(request.target());
                    return true;
                }
                default->{}
            }
        }catch(IllegalArgumentException invalid){return false;}
        if(!owned()||!ResearchService.financialReady(level().getServer()))return false;
        try{
            switch(request.action()){
                case LOAD_PRIMAL->{
                    if(machine.kind()!=MachineKind.ANALYZER&&machine.kind()!=MachineKind.PRIMAL_CONVERTER)return false;
                    try(var tx=Transaction.openRoot()){
                        long moved=machine.stack(0).getItem() instanceof PrimalCellItem?PrimalCells.transfer(sourceCell,primal,Long.MAX_VALUE,tx):PrimalCells.load(primal,machine.stack(0),64,tx);
                        if(moved==0)return false;tx.commit();machine.guidance(dev.latrox.rematter.guide.GuidanceEvent.SOMETHING_OLDER);machine.setChanged();return true;
                    }
                }
                case CONVERT_SELECT->{
                    if(machine.kind()!=MachineKind.PRIMAL_CONVERTER||converting||request.amount()<250||request.amount()>8000
                            ||!ResearchService.openConversionClaims(level().getServer(),owner(),machineId).isEmpty())return false;
                    String previous=conversionTarget;long oldAmount=conversionAmount;conversionTarget=request.target();conversionAmount=request.amount();
                    try{quote();}catch(RuntimeException invalid){conversionTarget=previous;conversionAmount=oldAmount;return false;}
                    conversionProgress=0;conversionId=null;
                }
                case CONVERT_START->{
                    if(machine.kind()!=MachineKind.PRIMAL_CONVERTER||converting||conversionEnergyPaid>0
                            ||!ResearchService.hasHeadroomForNewOperation(level().getServer())
                            ||!ResearchService.openConversionClaims(level().getServer(),owner(),machineId).isEmpty())return false;
                    quote();conversionId=UUID.randomUUID();conversionProgress=0;conversionEnergyPaid=0;converting=true;persistenceBackoffUntil=Long.MIN_VALUE;
                }
                case CONVERT_CANCEL->{
                    if(machine.kind()!=MachineKind.PRIMAL_CONVERTER)return false;
                    if(conversionEnergyPaid>0){
                        long restored=Math.min(machine.energyCapacity(),machine.energy().getAmountAsLong()+conversionEnergyPaid);
                        machine.setEnergySilent((int)restored);conversionEnergyPaid=0;
                    }
                    converting=false;conversionId=null;conversionProgress=0;persistenceBackoffUntil=Long.MIN_VALUE;
                    machine.work().progress=0;machine.work().duration=0;machine.work().processedThisTick=false;
                    machine.completeNetworkTransfer();
                }
                case ASSAY->{if(machine.kind()!=MachineKind.INDUSTRIAL_PREPARATOR||machine.networkJobs())return false;assay=!assay;machine.resetProgress();}
                case DERIVE->{
                    if(machine.kind()!=MachineKind.ANALYZER||(user!=null&&!canActResearch(user))||!ResearchService.hasHeadroomForNewOperation(level().getServer()))return false;
                    var begun=engine().beginDerive(context(),request.target(),network(),deriveEnergy(),deriveTicks());if(begun.isEmpty())return false;
                    researchId=begun.get().id();researchRunning=true;persistenceBackoffUntil=Long.MIN_VALUE;machine.resetProgress();
                }
                case DISCOVER->{
                    if(machine.kind()!=MachineKind.ANALYZER||(user!=null&&!canActResearch(user))||!ResearchService.hasHeadroomForNewOperation(level().getServer()))return false;
                    var begun=engine().beginDiscovery(context(),DiscoveryTier.of(Math.toIntExact(request.amount())),lens(),discoveryEnergy());if(begun.isEmpty())return false;
                    researchId=begun.get().id();researchRunning=true;persistenceBackoffUntil=Long.MIN_VALUE;machine.resetProgress();
                }
                case RESEARCH_PAUSE->{
                    if(machine.kind()!=MachineKind.ANALYZER||(user!=null&&!canActResearch(user)))return false;
                    UUID id=request.target().isEmpty()?researchId:UUID.fromString(request.target());
                    if(id==null||engine().session(context(),id).isEmpty())return false;
                    engine().pause(context(),id);
                    if(id.equals(researchId))researchRunning=false;
                }
                case RESEARCH_RESUME->{
                    if(machine.kind()!=MachineKind.ANALYZER||(user!=null&&!canActResearch(user)))return false;
                    UUID id=request.target().isEmpty()?researchId:UUID.fromString(request.target());if(id==null||engine().resume(context(),id).isEmpty())return false;
                    researchId=id;researchRunning=true;persistenceBackoffUntil=Long.MIN_VALUE;
                }
                case RESEARCH_SETTLE->{
                    if(machine.kind()!=MachineKind.ANALYZER||(user!=null&&!canActResearch(user)))return false;
                    UUID id=request.target().isEmpty()?researchId:UUID.fromString(request.target());
                    if(id==null||!engine().settleDefinitionChanged(context(),id))return false;
                    if(id.equals(researchId))researchRunning=false;
                }
                case RESEARCH_REFUND->{
                    if(machine.kind()!=MachineKind.ANALYZER||(user!=null&&!canActResearch(user)))return false;
                    if(!checkpoint(false))return false;
                    long total=0;
                    for(var claim:engine().refundClaims(context()))total+=engine().claimRefund(context(),claim,PrimalCells.view(primal.stack()).capacity()-PrimalCells.view(primal.stack()).amount(),
                            (op,amount,tx)->{var prepared=primal.prepareRefund(op,amount);if(prepared.isEmpty())return 0;ResearchService.recordCellPayment(level().getServer(),owner(),prepared.get(),amount,tx);return prepared.get().apply(tx)?amount:0;});
                    if(total==0)return false;
                }
                default->{return false;}
            }
            machine.setChanged();return true;
        }catch(IllegalArgumentException|ArithmeticException|ResearchPersistenceException invalid){return false;}
    }
    int researchMaterialsPages(net.minecraft.world.entity.player.@Nullable Player viewer,boolean showKnown){
        if(machine.kind()!=MachineKind.ANALYZER||!owned()||(viewer!=null&&!canActResearch(viewer)))return 1;
        long total=ResearchService.materials(level().getServer(),owner()).stream().filter(m->m.known()==showKnown).count();
        return Math.max(1,(int)((total+RESEARCH_MATERIALS_PAGE_SIZE-1)/RESEARCH_MATERIALS_PAGE_SIZE));
    }
    int researchSessionsPages(net.minecraft.world.entity.player.@Nullable Player viewer){
        if(machine.kind()!=MachineKind.ANALYZER||!owned()||(viewer!=null&&!canActResearch(viewer)))return 1;
        int total=engine().sessions(context()).size();
        return Math.max(1,(total+RESEARCH_SESSIONS_PAGE_SIZE-1)/RESEARCH_SESSIONS_PAGE_SIZE);
    }
    private static String encodeKnownSubstanceMask(Set<SubstanceKey> familySubs, Set<SubstanceKey> ownerKnown) {
        if (familySubs.isEmpty()) return "";
        var sorted = new ArrayList<>(familySubs);
        sorted.sort(Comparator.naturalOrder());
        int n = sorted.size();
        int hexLen = (n + 3) / 4;
        char[] hex = new char[hexLen];
        for (int g = 0; g < hexLen; g++) {
            int nibble = 0;
            for (int b = 0; b < 4; b++) {
                int idx = g * 4 + b;
                if (idx < n && ownerKnown.contains(sorted.get(idx))) nibble |= (1 << b);
            }
            hex[g] = Character.forDigit(nibble, 16);
        }
        return new String(hex);
    }
    JsonObject view(){return view(null,0,0,false);}
    JsonObject view(net.minecraft.world.entity.player.@Nullable Player viewer){return view(viewer,0,0,false);}
    JsonObject view(net.minecraft.world.entity.player.@Nullable Player viewer,int materialsPage,int sessionsPage){return view(viewer,materialsPage,sessionsPage,false);}
    JsonObject view(net.minecraft.world.entity.player.@Nullable Player viewer,int materialsPage,int sessionsPage,boolean showKnown){
        var out=new JsonObject();out.addProperty("blockX",machine.getBlockPos().getX());out.addProperty("blockY",machine.getBlockPos().getY());out.addProperty("blockZ",machine.getBlockPos().getZ());
        out.addProperty("customName",machine.customName());
        var ast=machine.anchorStatus();
        out.addProperty("anchorInstalled",machine.hasAnchorUpgrade());
        out.addProperty("anchorActive",ast.active());
        out.addProperty("anchorForced",ast.forcedChunks());
        out.addProperty("anchorTotal",ast.ownerTotalChunks());
        out.addProperty("anchorMax",ast.maxChunks());
        out.addProperty("anchorReason",ast.reason());
        out.addProperty("matterRate",network()?machine.matterTransferRate():128);out.addProperty("assay",assayMode());out.addProperty("recoveryMask",machine.recoveryMask());
        var reserve=PrimalCells.view(primal.stack());out.addProperty("primal",reserve.amount());out.addProperty("primalCapacity",reserve.capacity());out.addProperty("primalReadable",reserve.readable());
        if(machine.kind()==MachineKind.DRIVE){out.addProperty("primal",machine.drivePrimalAmount());out.addProperty("primalCapacity",machine.drivePrimalCapacity());}
        out.addProperty("fuelRemaining",burner.remaining());out.addProperty("fuelBatchTotal",burner.remaining()>0L?Math.max(fuelBatchTotal,burner.remaining()):0L);out.addProperty("generationRate",generationRate());out.addProperty("liveGenerationRate",machine.work().energyRate);out.addProperty("fuelEnabled",!CrystalFuelData.fuels().isEmpty());out.add("fuelIds",JSON.toJsonTree(CrystalFuelData.fuels().keySet()));
        if(machine.kind().passiveGenerator()){
            var eval=refreshPassiveEval(false);
            out.addProperty("generationRate",eval.maxRate());
            out.addProperty("passiveRate",eval.rate());
            out.addProperty("passiveMaxRate",eval.maxRate());
            out.addProperty("passiveStatus",eval.status());
            out.addProperty("passivePrimaryKey",eval.primaryKey());
            out.addProperty("passivePrimaryValue",eval.primaryValue());
            out.addProperty("passiveSecondaryKey",eval.secondaryKey());
            out.addProperty("passiveSecondaryPercent",eval.secondaryPercent());
            if(machine.kind()==MachineKind.RESONANCE_GENERATOR){
                int eff=machine.efficiencyUpgradeCount();
                out.addProperty("passiveRange",PassiveGenerators.resonanceRange(eff));
                out.addProperty("passiveMaxOres",PassiveGenerators.resonanceMaxOres(eff));
                out.addProperty("passiveEndVoidRate",PassiveGenerators.resonanceEndVoidRate(eff));
            }
        }
        out.addProperty("conversionTarget",conversionTarget);out.addProperty("conversionAmount",conversionAmount);out.addProperty("converting",converting);out.addProperty("researchRunning",researchRunning);
        out.addProperty("researchEnabled",ResearchConfig.enabled());
        if(IndustrialStructure.isIndustrial(machine.kind())){
            for(var entry:industrialInitView().entrySet())out.add(entry.getKey(),entry.getValue());
        }
        if(machine.kind()==MachineKind.PRIMAL_REACTOR){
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
        if(machine.kind().isEnergyMatrix()){
            var perf=machine.industrialStructureReady()?IndustrialStructure.inspect(machine).performance():IndustrialPerformance.EMPTY;
            out.addProperty("matrixEnergy",matrixEnergy);
            out.addProperty("matrixCapacity",perf.matrixCapacity());
            out.addProperty("matrixTransferRate",perf.matrixTransferRate());
            out.addProperty("matrixInRate",matrixLastInRate);
            out.addProperty("matrixOutRate",matrixLastOutRate);
            out.addProperty("matrixAutoOutput",matrixAutoOutput);
            out.addProperty("matrixCells",perf.matrixCells());
            out.addProperty("matrixProviders",perf.matrixProviders());
        }
        if(machine.kind().isEnergyReactor()){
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
        if(machine.kind().decomposition()){
            out.addProperty("leachingMode",leachingMode().id());
            out.addProperty("enrichmentInstalled",machine.hasEnrichmentUpgrade());
            out.addProperty("leachingField",machine.industrialField());
            String activeTier="";
            var profile=MachineOperations.profile(ReMatter.chemistry(),machine.stack(0));
            if(profile!=null&&ToolSalvage.plan(profile,machine.stack(0)).map(p->!p.damaged()).orElse(false)){
                var net=machine.matterNetwork(false);
                var store=net.ready()?(viewer==null?net.inventory():net.telemetryInventory(machine.securityMode(),viewer)):null;
                activeTier=machine.resolveOreProcessing(ReMatter.chemistry(),profile,store)
                        .map(plan->plan.tier().id()).orElse("");
            }
            out.addProperty("activeOreTier",activeTier);
        }
        if(!owned()){
            if(machine.kind().synthesis())appendSynthesisStock(out,viewer);
            return out;
        }
        if(machine.kind().synthesis()){
            var knownTargets=new JsonArray();
            for(var choice:MachineChoices.forKind(machine.kind(),ReMatter.chemistry())){String target=choice.id().startsWith(MachineChoices.FLUID_PREFIX)?choice.id().substring(MachineChoices.FLUID_PREFIX.length()):choice.id();if(machine.researchAllows(target))knownTargets.add(target);}
            out.add("knownTargets",knownTargets);
        }
        var known=ResearchService.knownSubstances(level(),owner());var targets=new JsonArray();
        if(machine.kind()==MachineKind.PRIMAL_CONVERTER){
            var openClaims=ResearchService.openConversionClaims(level().getServer(),owner(),machineId);
            long pendingTotal=0L;
            var boundedClaims=new JsonArray();
            for(var c:openClaims){
                pendingTotal=Math.addExact(pendingTotal,c.remaining());
                if(boundedClaims.size()<16)boundedClaims.add(JSON.toJsonTree(c));
            }
            out.add("conversionClaims",boundedClaims);
            out.addProperty("conversionPendingTotal",pendingTotal);
            out.addProperty("conversionCompletedCount",ResearchService.completedConversionCount(level().getServer(),owner(),machineId));
            for(var key:PrimalPricing.targets(ReMatter.chemistry(),id->true)){
                var quote=PrimalPricing.quote(ReMatter.chemistry(),key,conversionAmount,id->true);var row=new JsonObject();
                row.addProperty("id",key.id().toString());row.addProperty("known",known.stream().anyMatch(k->k.id().equals(key.id())));
                row.addProperty("primal",quote.primal());row.addProperty("energy",quote.energy());row.addProperty("ticks",quote.ticks());
                row.addProperty("ratio",PrimalPricing.grade(key.id()).orElseThrow().primalPerUnit);targets.add(row);
            }
            if(!openClaims.isEmpty()){
                var first=openClaims.getFirst();
                out.add("conversionDestination",ConverterDestination.observe(machine.matterNetwork(true),first.target(),first.remaining(),viewer,machine.securityMode()).json());
            }else if(!conversionTarget.isEmpty()){
                try{var quote=quote();out.add("conversionDestination",ConverterDestination.observe(machine.matterNetwork(true),quote.target(),quote.output(),viewer,machine.securityMode()).json());}
                catch(IllegalArgumentException|ArithmeticException invalid){out.add("conversionDestination",ConverterDestination.missing("choose_target").json());}
            }else out.add("conversionDestination",ConverterDestination.missing("choose_target").json());
        }
        out.add("targets",targets);
        if(machine.kind().synthesis())appendSynthesisStock(out,viewer);
        if(machine.kind()==MachineKind.ANALYZER){
            out.addProperty("researchEnabled",ResearchConfig.enabled());
            out.addProperty("deriveEnergy",deriveEnergy());out.addProperty("deriveTicks",deriveTicks());out.addProperty("discoveryStepEnergy",discoveryEnergy());out.addProperty("lens",lens());
            if(viewer!=null&&!canActResearch(viewer)){
                out.addProperty("researchRestricted",true);
                out.addProperty("researchRunning",false);
                out.addProperty("knownCount",0);
                var discovery=new JsonArray();for(int i=0;i<DiscoveryTier.values().length;i++)discovery.add(0);out.add("discovery",discovery);
                out.addProperty("discoveryAllowed",false);out.addProperty("deriveReady",false);out.addProperty("refundDue",0L);
                out.add("sessions",new JsonArray());out.add("materials",new JsonArray());
            }else{
                out.addProperty("researchRunning",researchRunning);
                out.addProperty("knownCount",ResearchService.knownFamilies(level().getServer(),owner()).size());
                var discovery=new JsonArray();for(var tier:DiscoveryTier.values())discovery.add(engine().available(context(),tier));out.add("discovery",discovery);
                out.addProperty("discoveryAllowed",lens()&&ResearchService.ledger(level().getServer()).discoveryAllowed(context(),ResearchConfig.discoveryMinimum()));
                out.addProperty("deriveReady",network()&&reserve.readable());out.addProperty("refundDue",engine().refundDue(context()));
                if(researchId!=null){
                    out.addProperty("boundSessionId",researchId.toString());
                    engine().session(context(),researchId).ifPresent(session->out.add("research",JSON.toJsonTree(session)));
                }
                var openSessions=new ArrayList<>(engine().sessions(context()));
                openSessions.sort(Comparator.<ResearchSessions.View>comparingInt(s->s.id().equals(researchId)?0:1)
                        .thenComparingInt(s->switch(s.state()){case ACTIVE->0;case DEFINITION_CHANGED->1;case INELIGIBLE->2;case PAUSED->3;default->4;})
                        .thenComparing(ResearchSessions.View::id));
                out.addProperty("openSessionCount",openSessions.size());
                int totalSessPages=Math.max(1,(openSessions.size()+RESEARCH_SESSIONS_PAGE_SIZE-1)/RESEARCH_SESSIONS_PAGE_SIZE);
                int clampedSessPage=Math.clamp(sessionsPage,0,totalSessPages-1);
                out.addProperty("sessionsPage",clampedSessPage);
                out.addProperty("sessionsPages",totalSessPages);
                var allMaterials=ResearchService.materials(level().getServer(),owner());
                int knownTotal=0;
                var filteredMaterials=new ArrayList<ResearchService.MaterialView>(allMaterials.size());
                for(var m:allMaterials){
                    if(m.known())knownTotal++;
                    if(m.known()==showKnown)filteredMaterials.add(m);
                }
                filteredMaterials.sort(Comparator.comparing(ResearchService.MaterialView::name,String.CASE_INSENSITIVE_ORDER).thenComparing(ResearchService.MaterialView::id));
                int unknownTotal=allMaterials.size()-knownTotal;
                int totalMatPages=Math.max(1,(filteredMaterials.size()+RESEARCH_MATERIALS_PAGE_SIZE-1)/RESEARCH_MATERIALS_PAGE_SIZE);
                int clampedMatPage=Math.clamp(materialsPage,0,totalMatPages-1);
                out.addProperty("materialsShowKnown",showKnown);
                out.addProperty("knownMaterialsTotal",knownTotal);
                out.addProperty("unknownMaterialsTotal",unknownTotal);
                out.addProperty("materialsPage",clampedMatPage);
                out.addProperty("materialsPages",totalMatPages);
                out.addProperty("materialsTotal",filteredMaterials.size());
                int baseLen=out.toString().length()+64;
                int remainingBudget=Math.max(0,dev.latrox.rematter.network.MachineExtraPayload.MAX_CHARS-baseLen);
                int sessionsBudget=Math.min(65536,remainingBudget/3);
                var sessionsArr=new JsonArray();
                int sessStart=clampedSessPage*RESEARCH_SESSIONS_PAGE_SIZE;
                int sessEnd=Math.min(openSessions.size(),sessStart+RESEARCH_SESSIONS_PAGE_SIZE);
                int sessionsUsed=2;
                for(int i=sessStart;i<sessEnd;i++){
                    var el=JSON.toJsonTree(openSessions.get(i));
                    int len=el.toString().length()+1;
                    if(sessionsUsed+len>sessionsBudget)break;
                    sessionsArr.add(el);
                    sessionsUsed+=len;
                }
                out.add("sessions",sessionsArr);
                int matBudget=Math.max(0,dev.latrox.rematter.network.MachineExtraPayload.MAX_CHARS-out.toString().length()-512);
                var materials=new JsonArray();
                boolean truncated=false;
                int used=2;
                int matStart=clampedMatPage*RESEARCH_MATERIALS_PAGE_SIZE;
                int matEnd=Math.min(filteredMaterials.size(),matStart+RESEARCH_MATERIALS_PAGE_SIZE);
                for(int i=matStart;i<matEnd;i++){
                    var material=filteredMaterials.get(i);
                    var row=new JsonObject();
                    row.addProperty("id",material.id());
                    if(material.known())row.addProperty("k",true);
                    if(material.canDerive())row.addProperty("d",true);
                    if(!material.learningPath().isEmpty())row.addProperty("p",material.learningPath());
                    String km=encodeKnownSubstanceMask(material.substances(),known);
                    if(!km.isEmpty())row.addProperty("km",km);
                    int rowLen=row.toString().length()+1;
                    if(used+rowLen>matBudget){truncated=true;break;}
                    materials.add(row);
                    used+=rowLen;
                }
                out.add("materials",materials);
                if(truncated)out.addProperty("materialsTruncated",true);
            }
        }
        return out;
    }
    private void appendSynthesisStock(JsonObject out, net.minecraft.world.entity.player.@Nullable Player viewer) {
        var net = machine.matterNetwork(false);
        var inv = net.ready() ? (viewer == null ? net.inventory() : net.telemetryInventory(machine.securityMode(), viewer)) : null;
        if (!net.ready() || inv == null) {
            populateSynthesisStockForView(out, false, Map.of(), List.of());
            return;
        }
        var registry = ReMatter.chemistry();
        var needed = new java.util.TreeSet<SubstanceKey>();
        for (var choice : MachineChoices.forKind(machine.kind(), registry)) {
            String id = choice.id();
            if (id.startsWith(MachineChoices.FLUID_PREFIX)) {
                registry.fluidProfile(id.substring(MachineChoices.FLUID_PREFIX.length())).ifPresent(p -> needed.addAll(p.matter().keySet()));
            } else {
                registry.profile(id).ifPresent(p -> needed.addAll(p.synthesisMatter().keySet()));
            }
        }
        populateSynthesisStockForView(out, true, inv.contents(), needed);
    }

    /**
     * Appends synthesis stock fields strictly inside {@link dev.latrox.rematter.network.MachineExtraPayload#MAX_CHARS}.
     * Must be invoked after all other view fields (including {@code knownTargets} and {@code targets}) have been added.
     * If {@code out} already sits within the wrapper overhead of the payload cap, no fields are added so previously
     * sendable views never fail serialization.
     */
    static void populateSynthesisStockForView(JsonObject out, boolean ready, Map<SubstanceKey, Long> contents, Iterable<SubstanceKey> needed) {
        int existingChars = out.toString().length();
        // Exact JSON wrapper overhead:
        //   not ready -> ,"synthesisStockReady":false,"synthesisStockComplete":true   (58 chars)
        //   ready     -> ,"synthesisStockReady":true,"synthesisStockComplete":false,"synthesisStock": (76 chars) + stockObj (>=2 chars)
        int maxChars = dev.latrox.rematter.network.MachineExtraPayload.MAX_CHARS;
        if (!ready) {
            if (existingChars + 58 > maxChars) return;
            out.addProperty("synthesisStockReady", false);
            out.addProperty("synthesisStockComplete", true);
            return;
        }
        int remainingForObject = maxChars - existingChars - 76;
        if (remainingForObject < 2) return;
        out.addProperty("synthesisStockReady", true);
        populateSynthesisStock(out, contents, needed, 1024, Math.min(96_000, remainingForObject));
    }

    static void populateSynthesisStock(JsonObject out, Map<SubstanceKey, Long> contents, Iterable<SubstanceKey> needed,
                                       int maxEntries, int maxChars) {
        var stockObj = new JsonObject();
        boolean complete = true;
        int count = 0;
        int usedChars = 2; // "{}"
        for (var key : needed) {
            long amount = contents.getOrDefault(key, 0L);
            if (amount <= 0L) continue;
            String entryKey = key.id() + "|" + key.phase().name().toLowerCase(Locale.ROOT);
            // Conservative upper bound for JSON key/value/quotes/colon/comma plus any escaping overhead.
            int entryCost = entryKey.length() + Long.toString(amount).length() + 6;
            if (count >= maxEntries || usedChars + entryCost > maxChars) {
                complete = false;
                break;
            }
            stockObj.addProperty(entryKey, amount);
            usedChars += entryCost;
            count++;
        }
        out.addProperty("synthesisStockComplete", complete);
        out.add("synthesisStock", stockObj);
    }

    JsonObject industrialInitView(){
        var out=new JsonObject();
        if(!IndustrialStructure.isIndustrial(machine.kind()))return out;
        var f=IndustrialStructure.inspect(machine);
        out.addProperty("field",f.performance().field());out.addProperty("precision",f.performance().precision());out.addProperty("processRoom",f.performance().processRoom());
        var construction=IndustrialStructure.constructionView(machine);
        out.addProperty("blueprintCustom",machine.hasCustomBlueprint());
        out.add("blueprint",construction.blueprint().toJson());
        var bomArr=new JsonArray();
        for(var req:construction.bill()){
            var item=new JsonObject();
            item.addProperty("material",req.material().name());
            item.addProperty("blockKey",req.blockKey());
            item.addProperty("required",req.required());
            item.addProperty("missing",req.missing());
            bomArr.add(item);
        }
        out.add("blueprintBom",bomArr);
        return out;
    }
    int generationRate(){
        if(machine.kind().passiveGenerator())return passiveEval.maxRate()>0?passiveEval.maxRate():PassiveGenerators.ratedMax(machine.kind());
        return machine.kind()==MachineKind.INDUSTRIAL_CRYSTAL_GENERATOR?CrystalBurner.INDUSTRIAL_RATE:CrystalBurner.STANDARD_RATE;
    }
    int maxGeneratorPushRate(){
        if(machine.kind().passiveGenerator())return PassiveGenerators.maxOutputRate(machine.kind());
        return machine.kind()==MachineKind.INDUSTRIAL_CRYSTAL_GENERATOR?16384:2048;
    }
    void invalidatePassiveEval(){passiveEvalTick=Long.MIN_VALUE;}
    PassiveGenerators.Evaluation passiveEvaluation(){return passiveEval;}
    int passiveOutputPermille(){
        if(!machine.kind().passiveGenerator()||!"generating".equals(machine.work().status))return 0;
        return passiveEval.permille();
    }
    boolean passiveResonanceVoid(){
        return machine.kind()==MachineKind.RESONANCE_GENERATOR
                &&"generating".equals(machine.work().status)
                &&"resonance_void".equals(passiveEval.primaryKey());
    }
    private PassiveGenerators.Evaluation refreshPassiveEval(boolean force){
        long now=level().getGameTime();
        int period=(machine.kind()==MachineKind.WIND_GENERATOR||machine.kind()==MachineKind.RESONANCE_GENERATOR)?10:4;
        int offset=Math.floorMod((int)machine.getBlockPos().asLong(),period);
        if(force||passiveEvalTick==Long.MIN_VALUE||now-passiveEvalTick>=period||((now+offset)%period==0&&now!=passiveEvalTick)){
            var facing=machine.getBlockState().hasProperty(MachineBlock.FACING)?machine.getBlockState().getValue(MachineBlock.FACING):Direction.NORTH;
            passiveEval=PassiveGenerators.evaluate(level(),machine.getBlockPos(),facing,machine.kind(),machine.efficiencyUpgradeCount());
            passiveEvalTick=now;
        }
        return passiveEval;
    }
    private void tickPassiveGenerator(){
        pushEnergy();
        if(!machine.networkLive())return;
        var work=machine.work();
        if(!machine.running()){work.status="paused";return;}
        if(!machine.redstoneAllowsWork()){work.status="redstone_paused";return;}
        long cap=machine.energyCapacity();
        long bufferSpace=cap-machine.energy().getAmountAsLong();
        if(bufferSpace<=0){work.status="energy_full";return;}
        var eval=refreshPassiveEval(false);
        if(eval.rate()<=0){work.status=eval.status();return;}
        long produced=Math.min(eval.rate(),bufferSpace);
        machine.setEnergySilent((int)(machine.energy().getAmountAsLong()+produced));
        if(produced>0)machine.consumeRedstonePulse();
        work.energyRate=produced;
        work.processedThisTick=produced>0;
        work.status="generating";
        machine.setChanged();
        pushEnergy();
    }
    private void tickGenerator(){
        pushEnergy();
        if(!machine.networkLive())return;
        var work=machine.work();
        if(!machine.running()){work.status="paused";return;}
        if(!machine.redstoneAllowsGenerator(burner.remaining()>0)){work.status="redstone_paused";return;}
        var fuel=CrystalFuelData.fuel(machine.stack(0)).orElse(null);
        long cap=machine.energyCapacity();
        long bufferSpace=cap-machine.energy().getAmountAsLong();
        var plan=burner.tick(bufferSpace,cap,generationRate(),fuel,machine.stack(0).getCount());
        if(!burner.apply(plan)){work.status="unsupported_data";return;}
        if(plan.changesState()){
            if(plan.consumedItems()>0){
                machine.consumeRedstonePulse();
                fuelBatchTotal=plan.nextRemaining()>0L?(fuel!=null?fuel.energy():plan.producedEnergy()+plan.nextRemaining()):0L;
            }else if(plan.nextRemaining()==0L){
                fuelBatchTotal=0L;
            }
            machine.stack(0).shrink(plan.consumedItems());machine.setEnergySilent((int)(machine.energy().getAmountAsLong()+plan.producedEnergy()));work.energyRate=plan.producedEnergy();work.processedThisTick=plan.producedEnergy()>0;work.status="generating";machine.setChanged();
            // Push newly produced energy on the same tick so draining to 0 never creates a 1-tick brownout.
            pushEnergy();
        }
        else work.status=!burner.readable()?"unsupported_data":bufferSpace<=0?"energy_full":fuel!=null?"waiting_buffer_room":"generator_fuel";
    }
    private final EnergyHandler output=new EnergyHandler(){
        public long getAmountAsLong(){return machine.energy().getAmountAsLong();}
        public long getCapacityAsLong(){return machine.energyCapacity();}
        public int insert(int amount,TransactionContext tx){return 0;}
        public int extract(int amount,TransactionContext tx){
            if(amount<0)throw new IllegalArgumentException("Negative energy");if(!machine.networkLive()||!machine.kind().generator())return 0;
            int rate=maxGeneratorPushRate();
            return outputBudget.insert(level().getGameTime(),Math.min(amount,(int)machine.energy().getAmountAsLong()),rate,tx,allowed->{energyJournal.updateSnapshots(tx);machine.setEnergySilent((int)machine.energy().getAmountAsLong()-allowed);return allowed;});
        }
    };
    EnergyHandler output(){return output;}
    private void pushEnergy(){
        if(!machine.networkLive()||machine.hasUnsupportedData())return;
        int maxPush=maxGeneratorPushRate();
        // Charge slot always has strict priority over external cables/neighbors.
        chargeGeneratorSlot(maxPush);
        if(!machine.networkLive()||machine.hasUnsupportedData())return;
        maxPush=maxGeneratorPushRate();
        long available=machine.energy().getAmountAsLong();
        if(available<=0L)return;
        int remainingBudget=outputBudget.remaining(level().getGameTime(),maxPush);
        if(remainingBudget<=0)return;
        List<EnergyHandler> sinks=new ArrayList<>();
        for(var side:Direction.values()){
            if(!machine.allowsPowerOutput(side))continue;
            var pos=machine.getBlockPos().relative(side);
            if(level().getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4)==null)continue;
            var handler=level().getCapability(Capabilities.Energy.BLOCK,pos,side.getOpposite());
            if(handler==null||handler==output)continue;
            MatterCablePower.energizeIfCable(handler);
            sinks.add(handler);
        }
        distributeEnergyFairly(output,sinks,Math.min(available,remainingBudget));
    }
    private void chargeGeneratorSlot(int maxPush){
        if(chargingSlot||!machine.networkLive()||Transaction.getCurrentOpenedTransaction()!=null)return;
        if(machine.stack(1).isEmpty()||machine.stack(1).getCount()!=1)return;
        chargingSlot=true;
        try{
            long available=machine.energy().getAmountAsLong();
            int remainingBudget=outputBudget.remaining(level().getGameTime(),maxPush);
            int offer=(int)Math.min(available,remainingBudget);
            if(offer<=0)return;
            var itemHandler=VanillaContainerWrapper.of(machine);
            var sink=ItemAccess.forHandlerIndexStrict(itemHandler,1).getCapability(Capabilities.Energy.ITEM);
            if(sink==null||sink.getAmountAsLong()>=sink.getCapacityAsLong()||!machine.networkLive())return;
            try(var tx=Transaction.openRoot()){
                if(EnergyHandlerUtil.move(output,sink,offer,tx)>0)tx.commit();
            }
        }finally{
            chargingSlot=false;
        }
    }
    boolean hasResources(){return burner.remaining()>0||!burner.readable()||conversionEnergyPaid>0||matrixEnergy>0||reactorEnergy>0;}
    void save(ValueOutput out){
        if(machine.kind()==MachineKind.ANALYZER||machine.kind()==MachineKind.PRIMAL_CONVERTER||energyReceiptRevision>0||partialEnergyDebt>0||researchEnergyCredit>0||!localResearchEnergyPaid.isEmpty()||identityCheckpoint||!checkpointedCells.isEmpty()){
            out.putString("extension_id",machineId.toString());out.putBoolean("identity_checkpoint",identityCheckpoint);out.store("checkpointed_cells",com.mojang.serialization.Codec.STRING.listOf(),checkpointedCells.stream().map(UUID::toString).sorted().toList());out.putLong("energy_receipt_revision",energyReceiptRevision);out.putLong("partial_energy_debt",partialEnergyDebt);
            if(researchEnergyCredit>0L)out.putLong("research_energy_credit",researchEnergyCredit);
            if(!localResearchEnergyPaid.isEmpty()){
                var paidTag=new CompoundTag();
                localResearchEnergyPaid.forEach((op,val)->paidTag.putLong(op.toString(),val));
                out.store("research_step_energy_paid",CompoundTag.CODEC,paidTag);
            }
            if(!localResearchStepMeta.isEmpty()){
                var metaTag=new CompoundTag();
                localResearchStepMeta.forEach((op,m)->metaTag.putString(op.toString(),m.sessionId()+":"+m.stepIndex()));
                out.store("research_step_meta",CompoundTag.CODEC,metaTag);
            }
        }
        if(researchId!=null){out.putString("research_session",researchId.toString());out.putBoolean("research_running",researchRunning);}
        if(machine.kind()==MachineKind.PRIMAL_CONVERTER){
            out.putString("conversion_target",conversionTarget);out.putLong("conversion_amount",conversionAmount);out.putBoolean("converting",converting);out.putInt("conversion_progress",conversionProgress);
            if(conversionEnergyPaid>0)out.putLong("conversion_energy_paid",conversionEnergyPaid);
            if(conversionId!=null)out.putString("conversion_id",conversionId.toString());
        }
        if(machine.kind()==MachineKind.PRIMAL_REACTOR&&primalStability>0)out.putInt("primal_stability",primalStability);
        if(machine.kind().isEnergyMatrix()){
            if(matrixEnergy>0)out.putLong("matrix_energy",matrixEnergy);
            if(!matrixAutoOutput)out.putBoolean("matrix_auto_output",false);
        }
        if(machine.kind().isEnergyReactor()){
            if(reactorEnergy>0)out.putLong("reactor_energy",reactorEnergy);
            if(reactorFlux>0)out.putInt("reactor_flux",reactorFlux);
            if(reactorFuelMode!=EnergyReactorRecipes.FuelMode.CRYSTAL)out.putString("reactor_fuel_mode",reactorFuelMode.id());
            if(reactorMatterFilter!=EnergyReactorRecipes.MatterFuelFilter.AUTO)out.putString("reactor_matter_filter",reactorMatterFilter.id());
            if(reactorCoolantMode!=EnergyReactorRecipes.CoolantMode.AUTO)out.putString("reactor_coolant_mode",reactorCoolantMode.id());
            if(!reactorAllowNetworkPrimal)out.putBoolean("reactor_network_primal",false);
            out.store("crystal_burner",CompoundTag.CODEC,burner.save());
        }
        if(assay)out.putBoolean("assay",true);
        if(machine.kind()==MachineKind.INDUSTRIAL_DECOMPOSER&&leachingMode()!=OreProcessing.LeachingMode.OFF)out.putString("leaching_mode",leachingMode().id());
        if(machine.kind().crystalGenerator()){
            out.store("crystal_burner",CompoundTag.CODEC,burner.save());
            if(fuelBatchTotal>0L&&burner.remaining()>0L)out.putLong("fuel_batch_total",fuelBatchTotal);
        }
    }
    private static UUID storedIdentity(String raw){
        UUID id=UUID.fromString(raw);
        if(!id.toString().equals(raw))throw new IllegalArgumentException("Noncanonical payment identity");
        return id;
    }
    void load(ValueInput in){
        String rawId=in.getStringOr("extension_id","");
        machineId=rawId.isEmpty()?UUID.randomUUID():storedIdentity(rawId);
        if(!rawId.isEmpty()&&!rawId.equals(machineId.toString()))throw new IllegalArgumentException("Invalid extension identity");
        identityCheckpoint=in.getBooleanOr("identity_checkpoint",false);checkpointedCells.clear();
        var cellIds=in.read("checkpointed_cells",com.mojang.serialization.Codec.STRING.listOf()).orElse(List.of());
        if(cellIds.size()>MachineCellAccess.INVENTORY_SIZE)throw new IllegalArgumentException("Too many cell identities");
        for(var id:cellIds)if(!checkpointedCells.add(storedIdentity(id)))throw new IllegalArgumentException("Duplicate cell identity");
        energyReceiptRevision=in.getLongOr("energy_receipt_revision",0);partialEnergyDebt=in.getLongOr("partial_energy_debt",0);
        researchEnergyCredit=in.getLongOr("research_energy_credit",0L);
        localResearchEnergyPaid.clear();
        localResearchStepMeta.clear();
        in.read("research_step_energy_paid",CompoundTag.CODEC).ifPresent(tag->{
            if(tag.keySet().size()>MAX_LOCAL_RESEARCH_STEP_RECEIPTS)throw new IllegalArgumentException("Too many research step energy receipts");
            for(String key:tag.keySet()){
                UUID op=storedIdentity(key);
                long val=tag.getLongOr(key,-1L);
                if(val<1L||val>1_200_000L)throw new IllegalArgumentException("Invalid local research step energy receipt");
                localResearchEnergyPaid.put(op,val);
            }
        });
        in.read("research_step_meta",CompoundTag.CODEC).ifPresent(tag->{
            if(tag.keySet().size()>MAX_LOCAL_RESEARCH_STEP_RECEIPTS)throw new IllegalArgumentException("Too many research step metadata entries");
            for(String key:tag.keySet()){
                UUID op=storedIdentity(key);
                String raw=tag.getStringOr(key,"");
                int sep=raw.lastIndexOf(':');
                if(sep<=0||sep>=raw.length()-1)throw new IllegalArgumentException("Invalid research step metadata");
                UUID sid=storedIdentity(raw.substring(0,sep));
                int stepIdx=Integer.parseInt(raw.substring(sep+1));
                if(stepIdx<0||stepIdx>64)throw new IllegalArgumentException("Invalid research step index");
                if(localResearchEnergyPaid.containsKey(op))localResearchStepMeta.put(op,new StepReceiptMeta(sid,stepIdx));
            }
        });
        if(energyReceiptRevision<0||energyReceiptRevision>262144||partialEnergyDebt<0||partialEnergyDebt>1200000||researchEnergyCredit<0||researchEnergyCredit>MAX_RESEARCH_ENERGY_CREDIT||rawId.isEmpty()&&(identityCheckpoint||energyReceiptRevision>0||partialEnergyDebt>0||researchEnergyCredit>0||!localResearchEnergyPaid.isEmpty()))throw new IllegalArgumentException("Invalid energy payment watermark");
        researchId=null;conversionId=null;
        if(in.getString("research_session").isPresent())researchId=storedIdentity(in.getString("research_session").orElseThrow());
        researchRunning=in.getBooleanOr("research_running",false);assay=in.getBooleanOr("assay",false);
        conversionTarget=in.getStringOr("conversion_target","");conversionAmount=in.getLongOr("conversion_amount",1000);converting=in.getBooleanOr("converting",false);conversionProgress=in.getIntOr("conversion_progress",0);
        conversionEnergyPaid=in.getLongOr("conversion_energy_paid",0);
        if(in.getString("conversion_id").isPresent())conversionId=storedIdentity(in.getString("conversion_id").orElseThrow());
        // Migrate legacy interrupted conversions where converting was cleared while conversionEnergyPaid remained positive.
        if(!converting&&conversionEnergyPaid>0&&conversionEnergyPaid<=1_200_000&&conversionId!=null&&!conversionTarget.isEmpty()){
            converting=true;
        }
        if(converting&&conversionId==null||conversionAmount<250||conversionAmount>8000||conversionAmount%250!=0||conversionProgress<0||conversionProgress>12000||conversionEnergyPaid<0||conversionEnergyPaid>1_200_000||(!converting&&conversionEnergyPaid!=0)||researchRunning&&researchId==null)throw new IllegalArgumentException("Invalid retained research or conversion job");
        primalStability=Math.clamp(in.getIntOr("primal_stability",0),0,PrimalReactorRecipes.MAX_STABILITY);
        matrixEnergy=in.getLongOr("matrix_energy",0L);
        if(matrixEnergy<0L)throw new IllegalArgumentException("Invalid matrix energy");
        matrixAutoOutput=in.getBooleanOr("matrix_auto_output",true);
        reactorEnergy=in.getLongOr("reactor_energy",0L);
        if(reactorEnergy<0L)throw new IllegalArgumentException("Invalid reactor energy");
        reactorFlux=Math.clamp(in.getIntOr("reactor_flux",0),0,EnergyReactorRecipes.MAX_FLUX);
        reactorFuelMode=EnergyReactorRecipes.FuelMode.load(in.getStringOr("reactor_fuel_mode","crystal"));
        reactorMatterFilter=EnergyReactorRecipes.MatterFuelFilter.load(in.getStringOr("reactor_matter_filter","auto"));
        reactorCoolantMode=EnergyReactorRecipes.CoolantMode.load(in.getStringOr("reactor_coolant_mode","auto"));
        reactorAllowNetworkPrimal=in.getBooleanOr("reactor_network_primal",true);
        leachingMode=OreProcessing.LeachingMode.load(in.getStringOr("leaching_mode","off")).clamp(machine.kind()==MachineKind.INDUSTRIAL_DECOMPOSER);
        if(machine.kind().crystalGenerator()||machine.kind().isEnergyReactor()){
            in.read("crystal_burner",CompoundTag.CODEC).ifPresent(burner::load);
            fuelBatchTotal=burner.readable()&&burner.remaining()>0L?Math.max(in.getLongOr("fuel_batch_total",0L),burner.remaining()):0L;
        }else fuelBatchTotal=0L;
    }
}
