package dev.latrox.rematter.content;

import java.util.Objects;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

/** Samples one live signal per tick for work. Dedicated ejection requests always read the live level. */
final class MachineRedstone {
    private final MachineBlockEntity machine;
    private RedstoneMode mode = RedstoneMode.IGNORED;
    private boolean lastPowered, pulsePending, sampled, unknown;
    private long sampleTick = Long.MIN_VALUE;

    MachineRedstone(MachineBlockEntity machine) {
        this.machine = machine;
    }

    RedstoneMode mode() { return RedstoneMode.controllable(machine.kind()) ? mode : RedstoneMode.IGNORED; }

    void configure(RedstoneMode next) {
        if (!RedstoneMode.controllable(machine.kind())) return;
        RedstoneMode sanitized = Objects.requireNonNull(next);
        if (!RedstoneMode.supportsPulse(machine.kind()) && sanitized == RedstoneMode.PULSE) {
            sanitized = RedstoneMode.IGNORED;
        }
        mode = sanitized;
        pulsePending = false;
        sampleTick = Long.MIN_VALUE;
        unknown = false;
        if (machine.getLevel() != null && mode != RedstoneMode.IGNORED) {
            sampleSignal(machine.getLevel().getGameTime());
            sampled = true;
        } else {
            sampled = false;
            lastPowered = false;
        }
        machine.setChanged();
    }

    private void sampleSignal(long gameTime) {
        Boolean signal = machine.evaluateRedstoneSignal();
        sampleTick = gameTime;
        if (signal == null) {
            unknown = true;
            return;
        }
        unknown = false;
        if (sampled && signal && !lastPowered && mode == RedstoneMode.PULSE) {
            pulsePending = true;
        }
        lastPowered = signal;
    }

    boolean allowsWork() {
        if (!RedstoneMode.controllable(machine.kind()) || mode == RedstoneMode.IGNORED) return true;
        if (machine.getLevel() != null && sampleTick != machine.getLevel().getGameTime()) {
            sampleSignal(machine.getLevel().getGameTime());
            sampled = true;
        }
        if (unknown) return false;
        return mode.permits(lastPowered, pulsePending);
    }

    boolean allowsGenerator(boolean burningBatchInProgress) {
        if (mode == RedstoneMode.PULSE && burningBatchInProgress) return true;
        return allowsWork();
    }

    void consumePulse() {
        if (mode == RedstoneMode.PULSE) pulsePending = false;
    }

    void sample() {
        if (!RedstoneMode.controllable(machine.kind()) || machine.getLevel() == null || mode == RedstoneMode.IGNORED) return;
        sampleSignal(machine.getLevel().getGameTime());
        sampled = true;
    }

    // A pulse gates batch start. Finished outputs can still leave after the edge has passed.
    boolean allowsEject() {
        if (!RedstoneMode.controllable(machine.kind()) || mode == RedstoneMode.IGNORED || mode == RedstoneMode.PULSE) {
            return true;
        }
        Boolean signal = machine.evaluateRedstoneSignal();
        return signal != null && mode.permits(signal, false);
    }

    void save(ValueOutput output) {
        if (mode != RedstoneMode.IGNORED) output.putString("redstone_mode", mode.getSerializedName());
        if (pulsePending) output.putBoolean("redstone_pulse", true);
    }

    void load(ValueInput input) {
        mode = input.getString("redstone_mode").map(RedstoneMode::load).orElse(RedstoneMode.IGNORED);
        if (!RedstoneMode.controllable(machine.kind())) mode = RedstoneMode.IGNORED;
        if (!RedstoneMode.supportsPulse(machine.kind()) && mode == RedstoneMode.PULSE) mode = RedstoneMode.IGNORED;
        pulsePending = mode == RedstoneMode.PULSE && input.getBooleanOr("redstone_pulse", false);
        sampled = false;
        sampleTick = Long.MIN_VALUE;
        unknown = false;
    }
}
