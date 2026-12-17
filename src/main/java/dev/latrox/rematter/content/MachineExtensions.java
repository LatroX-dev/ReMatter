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
import net.neoforged.neoforge.transfer.energy.EnergyHandler;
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
    private OreProcessing.LeachingMode leachingMode = OreProcessing.LeachingMode.OFF;
    private static final int MAX_LOCAL_RESEARCH_STEP_RECEIPTS = 256;
    private static final long MAX_RESEARCH_ENERGY_CREDIT = 16_000_000L;
    static final int RESEARCH_SESSIONS_PAGE_SIZE = MachineResearchPages.SESSIONS;
    static final int RESEARCH_MATERIALS_PAGE_SIZE = MachineResearchPages.MATERIALS;
    private long persistenceBackoffUntil = Long.MIN_VALUE;
    private int activeResearchStepIndex;
    private record EnergyState(int amount,long revision,long partial,long credit,long conversionPaid,Map<UUID,Long> stepPaid,Map<UUID,StepReceiptMeta> stepMeta){}
    private final SnapshotJournal<EnergyState> energyJournal=new SnapshotJournal<>(){
        @Override protected EnergyState createSnapshot(){return new EnergyState((int)machine.energy().getAmountAsLong(),energyReceiptRevision,partialEnergyDebt,researchEnergyCredit,conversionEnergyPaid,Map.copyOf(localResearchEnergyPaid),Map.copyOf(localResearchStepMeta));}
        @Override protected void revertToSnapshot(EnergyState state){machine.setEnergySilent(state.amount());energyReceiptRevision=state.revision();partialEnergyDebt=state.partial();researchEnergyCredit=state.credit();conversionEnergyPaid=state.conversionPaid();localResearchEnergyPaid.clear();localResearchEnergyPaid.putAll(state.stepPaid());localResearchStepMeta.clear();localResearchStepMeta.putAll(state.stepMeta());}
        @Override protected void onRootCommit(EnergyState originalState){if(machine.energy().getAmountAsLong()!=originalState.amount())machine.publishEnergyChanged();}
    };

    private final MachineFuelBatch fuelBatch = new MachineFuelBatch();
    private final EnergyMatrixController matrix;
    private final EnergyReactorController reactor;
    private final PrimalReactorController primalReactor;
    private final MachineGenerator generator;

    MachineExtensions(MachineBlockEntity machine) {
        this.machine = machine;
        primal = new PrimalCells.Journal(() -> machine.stack(MachineCellAccess.PRIMAL_SLOT));
        sourceCell = new PrimalCells.Journal(() -> machine.stack(0));
        var distribution = new MachineEnergyDistribution();
        matrix = new EnergyMatrixController(machine);
        reactor = new EnergyReactorController(machine, fuelBatch, primal, distribution);
        primalReactor = new PrimalReactorController(machine, primal);
        generator = new MachineGenerator(machine, fuelBatch, distribution, energyJournal);
    }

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
        if(TransferState.hasOpenTransaction())throw new IllegalStateException("Identity checkpoint inside transfer");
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
        if(machine.kind().passiveGenerator()){generator.tickPassiveGenerator();return true;}
        if(machine.kind().crystalGenerator()){generator.tickCrystalGenerator();return true;}
        if(machine.kind().isEnergyMatrix()){matrix.tick();return true;}
        if(machine.kind().isEnergyReactor()){reactor.tick();return true;}
        try{
            if((machine.kind()==MachineKind.ANALYZER||machine.kind()==MachineKind.PRIMAL_CONVERTER)
                    &&level().getGameTime()<persistenceBackoffUntil){
                machine.work().processedThisTick=false;
                machine.work().status="unsupported_data";
                return true;
            }
            if(machine.kind()==MachineKind.PRIMAL_CONVERTER){tickConverter();return true;}
            if(machine.kind()==MachineKind.PRIMAL_REACTOR){primalReactor.tick();return true;}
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

    int primalStability() { return primalReactor.primalStability(); }
    int primalMaxStability() { return primalReactor.primalMaxStability(); }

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

    long matrixEnergy() { return matrix.matrixEnergy(); }
    long matrixCapacity() { return matrix.matrixCapacity(); }
    long matrixTransferRate() { return matrix.matrixTransferRate(); }
    long matrixInRate() { return matrix.matrixInRate(); }
    long matrixOutRate() { return matrix.matrixOutRate(); }
    boolean matrixAutoOutput() { return matrix.matrixAutoOutput(); }
    int matrixFillPermille() { return matrix.matrixFillPermille(); }
    EnergyHandler matrixPortEnergy(BlockPos portPos, Direction side, MachinePortMode portMode) { return matrix.matrixPortEnergy(portPos, side, portMode); }

    long reactorEnergy() { return reactor.reactorEnergy(); }
    long reactorCapacity() { return reactor.reactorCapacity(); }
    long reactorMaxOutputRate() { return reactor.reactorMaxOutputRate(); }
    long reactorGenRate() { return reactor.reactorGenRate(); }
    long reactorOutRate() { return reactor.reactorOutRate(); }
    int reactorFlux() { return reactor.reactorFlux(); }
    EnergyReactorRecipes.FuelMode reactorFuelMode() { return reactor.reactorFuelMode(); }
    EnergyReactorRecipes.MatterFuelFilter reactorMatterFilter() { return reactor.reactorMatterFilter(); }
    EnergyReactorRecipes.CoolantMode reactorCoolantMode() { return reactor.reactorCoolantMode(); }
    boolean reactorAllowNetworkPrimal() { return reactor.reactorAllowNetworkPrimal(); }
    boolean reactorCooled() { return reactor.reactorCooled(); }
    void setReactorEnergyForTest(long energy) { reactor.setReactorEnergyForTest(energy); }
    EnergyHandler reactorPortEnergy() { return reactor.reactorPortEnergy(); }

    int generationRate() { return generator.generationRate(); }
    int maxGeneratorPushRate() { return generator.maxGeneratorPushRate(); }
    void invalidatePassiveEval() { generator.invalidatePassiveEval(); }
    PassiveGenerators.Evaluation passiveEvaluation() { return generator.passiveEvaluation(); }
    int passiveOutputPermille() { return generator.passiveOutputPermille(); }
    boolean passiveResonanceVoid() { return generator.passiveResonanceVoid(); }
    EnergyHandler output() { return generator.output(); }

    static int distributeEnergyFairly(EnergyHandler source, List<EnergyHandler> sinks, long maxTotalOffer, int startCursor) {
        return MachineEnergyDistribution.distributeEnergyFairly(source, sinks, maxTotalOffer, startCursor);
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
                    matrix.toggleOutput();
                    return true;
                }
                case SET_REACTOR_FUEL_MODE, SET_REACTOR_MATTER_FILTER, SET_REACTOR_COOLANT_MODE, TOGGLE_REACTOR_NET_PRIMAL -> {
                    return reactor.configure(user, request);
                }
                case SET_LEACHING_MODE->{
                    if(machine.kind()!=MachineKind.INDUSTRIAL_DECOMPOSER || machine.networkControlled())return false;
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
                case ASSAY->{if(machine.kind()!=MachineKind.INDUSTRIAL_PREPARATOR||machine.networkControlled())return false;assay=!assay;machine.resetProgress();}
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
        return MachineResearchPages.pages(total, RESEARCH_MATERIALS_PAGE_SIZE);
    }
    int researchSessionsPages(net.minecraft.world.entity.player.@Nullable Player viewer){
        if(machine.kind()!=MachineKind.ANALYZER||!owned()||(viewer!=null&&!canActResearch(viewer)))return 1;
        int total=engine().sessions(context()).size();
        return MachineResearchPages.pages(total, RESEARCH_SESSIONS_PAGE_SIZE);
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
        fuelBatch.appendView(out);
        out.addProperty("generationRate", generationRate());
        out.addProperty("liveGenerationRate", machine.work().energyRate);
        out.addProperty("fuelEnabled", !CrystalFuelData.fuels().isEmpty());
        out.add("fuelIds", JSON.toJsonTree(CrystalFuelData.fuels().keySet()));
        if (machine.kind().passiveGenerator()) generator.appendPassiveView(out);
        out.addProperty("conversionTarget",conversionTarget);out.addProperty("conversionAmount",conversionAmount);out.addProperty("converting",converting);out.addProperty("researchRunning",researchRunning);
        out.addProperty("researchEnabled",ResearchConfig.enabled());
        if(IndustrialStructure.isIndustrial(machine.kind())){
            for(var entry:industrialInitView().entrySet())out.add(entry.getKey(),entry.getValue());
        }
        if (machine.kind() == MachineKind.PRIMAL_REACTOR) primalReactor.appendView(out, viewer, reserve);
        if (machine.kind().isEnergyMatrix()) matrix.appendView(out);
        if (machine.kind().isEnergyReactor()) reactor.appendView(out, viewer, reserve);
        if(machine.kind().decomposition()){
            out.addProperty("leachingMode",leachingMode().id());
            out.addProperty("enrichmentInstalled",machine.hasEnrichmentUpgrade());
            out.addProperty("leachingField",machine.industrialField());
            String activeTier="";
            var reg=ReMatter.chemistry();
            var profile=MachineOperations.profile(reg,machine.stack(0));
            if(profile!=null&&ToolSalvage.plan(reg,profile,machine.stack(0)).map(p->!p.damaged()).orElse(false)){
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
                MachineResearchPages.append(out, engine().sessions(context()), researchId,
                        ResearchService.materials(level().getServer(), owner()), known, sessionsPage, materialsPage, showKnown);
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

    boolean hasResources() {
        return fuelBatch.hasResources() || conversionEnergyPaid > 0 || matrixEnergy() > 0 || reactorEnergy() > 0;
    }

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
        if (machine.kind() == MachineKind.PRIMAL_REACTOR) primalReactor.save(out);
        if (machine.kind().isEnergyMatrix()) matrix.save(out);
        if (machine.kind().isEnergyReactor()) reactor.save(out);
        if(assay)out.putBoolean("assay",true);
        if(machine.kind()==MachineKind.INDUSTRIAL_DECOMPOSER&&leachingMode()!=OreProcessing.LeachingMode.OFF)out.putString("leaching_mode",leachingMode().id());
        if (machine.kind().crystalGenerator()) fuelBatch.save(out, true);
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
        primalReactor.load(in);
        matrix.load(in);
        reactor.load(in);
        leachingMode=OreProcessing.LeachingMode.load(in.getStringOr("leaching_mode","off")).clamp(machine.kind()==MachineKind.INDUSTRIAL_DECOMPOSER);
        fuelBatch.load(in, machine.kind().crystalGenerator() || machine.kind().isEnergyReactor());
    }
}
