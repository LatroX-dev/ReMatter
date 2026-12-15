package dev.latrox.rematter.content;

import com.google.gson.JsonObject;
import dev.latrox.rematter.content.generation.CrystalBurner;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

/** Remainder and original size of a crystal batch, shared by generator and reactor accounting. */
final class MachineFuelBatch {
    final CrystalBurner burner = new CrystalBurner();
    private long total;

    void started(long amount) {
        total = amount;
    }

    boolean hasResources() {
        return burner.remaining() > 0 || !burner.readable();
    }

    void appendView(JsonObject out) {
        long remaining = burner.remaining();
        out.addProperty("fuelRemaining", remaining);
        out.addProperty("fuelBatchTotal", remaining > 0L ? Math.max(total, remaining) : 0L);
    }

    void save(ValueOutput out, boolean includeTotal) {
        out.store("crystal_burner", CompoundTag.CODEC, burner.save());
        if (includeTotal && total > 0L && burner.remaining() > 0L) out.putLong("fuel_batch_total", total);
    }

    void load(ValueInput in, boolean usesFuel) {
        if (usesFuel) {
            in.read("crystal_burner", CompoundTag.CODEC).ifPresent(burner::load);
            total = burner.readable() && burner.remaining() > 0L
                    ? Math.max(in.getLongOr("fuel_batch_total", 0L), burner.remaining()) : 0L;
        } else {
            total = 0L;
        }
    }
}
