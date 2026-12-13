package dev.latrox.rematter.client.anim;

import dev.latrox.rematter.content.MachineBlock;
import dev.latrox.rematter.content.MachineBlockEntity;
import dev.latrox.rematter.content.MachineKind;
import java.util.Map;
import java.util.WeakHashMap;

/** One work envelope per machine, shared by the mechanism that is drawn and the sound that follows it. */
public final class MachineMotions {
    private static final Map<MachineBlockEntity,WorkEnvelope> MOTIONS=new WeakHashMap<>();
    private MachineMotions() {}
    /** Deterministic [0, 1) rotor & blade-cue phase offset per Wind Generator position so adjacent turbines stay desynced. */
    public static double windPhaseOffset(net.minecraft.core.BlockPos pos) {
        long mixed = pos.asLong() * 0x9E3779B97F4A7C15L;
        mixed ^= (mixed >>> 32);
        return Math.floorMod(mixed, 1000L) / 1000.0;
    }

    /** The one canonical sample. A second call with the same clock value changes nothing. */
    public static WorkEnvelope sample(MachineBlockEntity machine,double clock){
        var kind=machine.kind();
        double base=dev.latrox.rematter.content.IndustrialStructure.usesReactorModules(kind)?2:kind==MachineKind.INDUSTRIAL_PREPARATOR?4:1;
        var work=MOTIONS.computeIfAbsent(machine,key->new WorkEnvelope());
        if(kind==MachineKind.WIND_GENERATOR){
            work.setTargetTempo(0.75+0.65*Math.clamp(machine.visualPassivePermille()/1000.0,0.0,1.0));
        }
        work.sample(clock,machine.getBlockState().getValue(MachineBlock.ACTIVE),machine.visualDuration()>0,machine.visualProgress(),machine.visualDuration(),base);
        return work;
    }
}
