package dev.latrox.rematter.content;

import net.neoforged.neoforge.transfer.transaction.Transaction;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ControllerEnergyBudgetTest {
    @Test void nativeAndForeignSidesShareAbsoluteControllerLimit(){
        var budget=new ControllerEnergyBudget();
        try(var tx=Transaction.openRoot()){
            assertEquals(4096,budget.insert(1,100000,4096,tx,n->n));
            assertEquals(0,budget.insert(1,100000,4096,tx,n->n));
            assertEquals(520192,budget.insert(1,600000,0,tx,n->n));
            assertEquals(0,budget.insert(1,600000,524288,tx,n->n));tx.commit();
        }
        try(var tx=Transaction.openRoot()){assertEquals(524288,budget.insert(2,600000,524288,tx,n->n));tx.commit();}
    }
    @Test void simulationAndNestedAbortDoNotConsumeAllowances(){
        var budget=new ControllerEnergyBudget();
        try(var simulation=Transaction.openRoot()){assertEquals(2048,budget.insert(1,10000,2048,simulation,n->n));}
        try(var outer=Transaction.openRoot()){
            assertEquals(1000,budget.insert(1,1000,2048,outer,n->n));
            try(var nested=Transaction.open(outer)){assertEquals(1048,budget.insert(1,10000,2048,nested,n->n));}
            assertEquals(1048,budget.insert(1,10000,2048,outer,n->n));outer.commit();
        }
        try(var tx=Transaction.openRoot()){assertEquals(0,budget.insert(1,1,2048,tx,n->n));}
    }
    @Test void rejectionLeavesEnergyAndBudgetAtSource(){
        var budget=new ControllerEnergyBudget();
        try(var tx=Transaction.openRoot()){
            assertEquals(0,budget.insert(1,2048,2048,tx,n->0));
            assertEquals(128,budget.insert(1,2048,2048,tx,n->128));
            assertEquals(1920,budget.insert(1,2048,2048,tx,n->n));tx.commit();
        }
    }
    @Test void betterNativeConnectionReplacesRateRatherThanAdding(){
        var budget=new ControllerEnergyBudget();
        try(var tx=Transaction.openRoot()){
            assertEquals(2048,budget.insert(1,99999,2048,tx,n->n));
            assertEquals(14336,budget.insert(1,99999,16384,tx,n->n));
            assertEquals(0,budget.insert(1,99999,16384,tx,n->n));tx.commit();
        }
    }
    @Test void endgameReactorsUseHigherControllerInputCapsMatchingResonantCables(){
        assertEquals(524_288,ControllerEnergyBudget.maxInput(MachineKind.REACTOR));
        assertEquals(524_288,ControllerEnergyBudget.maxInput(MachineKind.INDUSTRIAL_REACTOR));
        assertEquals(1_048_576,ControllerEnergyBudget.maxInput(MachineKind.TRANSMUTATION_REACTOR));
        assertEquals(4_194_304,ControllerEnergyBudget.maxInput(MachineKind.PRIMAL_REACTOR));
        assertEquals(4_194_304,MatterCableBlock.Tier.RESONANT.energyRate());

        var primalBudget=new ControllerEnergyBudget(ControllerEnergyBudget.maxInput(MachineKind.PRIMAL_REACTOR));
        try(var tx=Transaction.openRoot()){
            assertEquals(4_194_304,primalBudget.insert(1,8_000_000,MatterCableBlock.Tier.RESONANT.energyRate(),tx,n->n));
            assertEquals(0,primalBudget.insert(1,1_000,0,tx,n->n));
            tx.commit();
        }
    }
    @Test void energyHandlerUtilMoveSplitsSharedGeneratorBudgetAcrossMultipleSinksWithoutStarvation(){
        var outputBudget=new ControllerEnergyBudget();
        int[] sourceBuffer={10_000};
        var source=new net.neoforged.neoforge.transfer.energy.EnergyHandler(){
            @Override public long getAmountAsLong(){return sourceBuffer[0];}
            @Override public long getCapacityAsLong(){return 2_048_000L;}
            @Override public int insert(int amount,net.neoforged.neoforge.transfer.transaction.TransactionContext tx){return 0;}
            @Override public int extract(int amount,net.neoforged.neoforge.transfer.transaction.TransactionContext tx){
                return outputBudget.insert(1,Math.min(amount,sourceBuffer[0]),2048,tx,allowed->{
                    var journal=new net.neoforged.neoforge.transfer.transaction.SnapshotJournal<Integer>(){
                        @Override protected Integer createSnapshot(){return sourceBuffer[0];}
                        @Override protected void revertToSnapshot(Integer snap){sourceBuffer[0]=snap;}
                    };
                    journal.updateSnapshots(tx);
                    sourceBuffer[0]-=allowed;
                    return allowed;
                });
            }
        };
        var smallSink=new net.neoforged.neoforge.transfer.energy.SimpleEnergyHandler(256,256,0);
        var largeSink=new net.neoforged.neoforge.transfer.energy.SimpleEnergyHandler(64_000,8_192,0);
        try(var tx=Transaction.openRoot()){
            assertEquals(256,net.neoforged.neoforge.transfer.energy.EnergyHandlerUtil.move(source,smallSink,2048,tx));
            tx.commit();
        }
        try(var tx=Transaction.openRoot()){
            assertEquals(1792,net.neoforged.neoforge.transfer.energy.EnergyHandlerUtil.move(source,largeSink,2048,tx));
            tx.commit();
        }
        assertEquals(256,smallSink.getAmountAsLong());
        assertEquals(1792,largeSink.getAmountAsLong());
        assertEquals(7952,sourceBuffer[0]);
    }

    @Test void fairShareDistributionSplitsEvenlyBetweenTwoHugeSinksAcrossMultipleTicksWithoutStarvation(){
        var outputBudget=new ControllerEnergyBudget();
        long[] currentTick={1L};
        int[] sourceBuffer={100_000};
        var source=new net.neoforged.neoforge.transfer.energy.EnergyHandler(){
            @Override public long getAmountAsLong(){return sourceBuffer[0];}
            @Override public long getCapacityAsLong(){return 2_048_000L;}
            @Override public int insert(int amount,net.neoforged.neoforge.transfer.transaction.TransactionContext tx){return 0;}
            @Override public int extract(int amount,net.neoforged.neoforge.transfer.transaction.TransactionContext tx){
                return outputBudget.insert(currentTick[0],Math.min(amount,sourceBuffer[0]),2048,tx,allowed->{
                    var journal=new net.neoforged.neoforge.transfer.transaction.SnapshotJournal<Integer>(){
                        @Override protected Integer createSnapshot(){return sourceBuffer[0];}
                        @Override protected void revertToSnapshot(Integer snap){sourceBuffer[0]=snap;}
                    };
                    journal.updateSnapshots(tx);
                    sourceBuffer[0]-=allowed;
                    return allowed;
                });
            }
        };
        var sinkA=new net.neoforged.neoforge.transfer.energy.SimpleEnergyHandler(500_000,100_000,0);
        var sinkB=new net.neoforged.neoforge.transfer.energy.SimpleEnergyHandler(500_000,100_000,0);
        int cursor=0;
        for(int t=1;t<=10;t++){
            currentTick[0]=t;
            int budget=outputBudget.remaining(t,2048);
            assertEquals(2048,budget);
            cursor=MachineExtensions.distributeEnergyFairly(source,java.util.List.of(sinkA,sinkB),budget,cursor);
            assertEquals(0,outputBudget.remaining(t,2048));
        }
        assertEquals(10_240,sinkA.getAmountAsLong());
        assertEquals(10_240,sinkB.getAmountAsLong());
        assertEquals(100_000-20_480,sourceBuffer[0]);

        // Odd remainder budget (3 FE/t) rotates cleanly across ticks so neither huge sink is favored.
        var oddSinkA=new net.neoforged.neoforge.transfer.energy.SimpleEnergyHandler(100,100,0);
        var oddSinkB=new net.neoforged.neoforge.transfer.energy.SimpleEnergyHandler(100,100,0);
        cursor=0;
        for(int t=11;t<=12;t++){
            currentTick[0]=t;
            cursor=MachineExtensions.distributeEnergyFairly(source,java.util.List.of(oddSinkA,oddSinkB),3L,cursor);
        }
        assertEquals(3,oddSinkA.getAmountAsLong());
        assertEquals(3,oddSinkB.getAmountAsLong());
    }
}
