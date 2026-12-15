package dev.latrox.rematter.content;

import static dev.latrox.rematter.content.MatterMonitorBlockEntity.HISTORY_SIZE;

import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.util.Arrays;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jspecify.annotations.Nullable;

/**
 * One panel's bounded sparkline. A storage target has both a logical key and a live block
 * entity identity. Hold the latter weakly so a monitor never keeps a remote chunk alive.
 */
final class MonitorHistory {
    private static final byte[] EMPTY = new byte[0];

    private byte[] samples = EMPTY;
    private long lastTick = Long.MIN_VALUE;
    private long peak = 1L;
    private String sourceKey = "";
    private @Nullable WeakReference<BlockEntity> source;

    void reset() {
        samples = EMPTY;
        lastTick = Long.MIN_VALUE;
        peak = 1L;
    }

    boolean isEmpty() { return samples.length == 0; }

    byte[] copy() { return isEmpty() ? EMPTY : samples.clone(); }

    boolean matches(byte[] sent) { return Arrays.equals(samples, sent); }

    private boolean sameSource(String key, @Nullable BlockEntity block) {
        return sourceKey.equals(key) && (source == null ? null : source.get()) == block;
    }

    boolean stale(String key, @Nullable BlockEntity block) {
        return !sourceKey.isEmpty() && !sameSource(key, block);
    }

    /** Track the source even on single tiles so stale public packets can be suppressed. */
    void observe(boolean ready, String key, @Nullable BlockEntity block) {
        if (!ready) {
            reset();
            sourceKey = "";
            source = null;
        } else if (!sameSource(key, block)) {
            reset();
            sourceKey = key;
            source = block == null ? null : new WeakReference<>(block);
        }
    }

    void recordAmount(long amount, long now, long interval) {
        peak = Math.max(peak, amount);
        recordPercent(MatterMonitorWall.safePercent(amount, peak), now, interval);
    }

    void recordPercent(int percent, long now, long interval) {
        if (!isEmpty() && lastTick != Long.MIN_VALUE && now >= lastTick && now - lastTick < interval) return;
        lastTick = now;
        byte value = (byte) Math.clamp(percent, 0, 100);
        if (samples.length < HISTORY_SIZE) {
            samples = Arrays.copyOf(samples, samples.length + 1);
        } else {
            System.arraycopy(samples, 1, samples, 0, HISTORY_SIZE - 1);
        }
        samples[samples.length - 1] = value;
    }

    void read(ByteBuffer input) {
        samples = new byte[Math.min(HISTORY_SIZE, input.remaining())];
        input.get(samples);
        for (int i = 0; i < samples.length; i++) {
            samples[i] = (byte) Math.clamp(samples[i] & 0xFF, 0, 100);
        }
    }
}
