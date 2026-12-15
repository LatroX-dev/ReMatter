package dev.latrox.rematter.content;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DynamicOps;
import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.level.storage.ValueInput;

/** Detached payload for strict validation and lossless fallback when a device cannot read its schema. */
public record BlockEntityRawData(CompoundTag tag, DynamicOps<Tag> ops) {
    private static final Set<String> METADATA = Set.of("id", "x", "y", "z", "components");

    public static BlockEntityRawData read(ValueInput input) {
        return read(input, false);
    }

    /** Earlier machine schemas retained the chunk packing flag in opaque, unsupported payloads. */
    static CompoundTag readMachine(ValueInput input) {
        return read(input, true).tag();
    }

    private static BlockEntityRawData read(ValueInput input, boolean keepPackingFlag) {
        var tag = new CompoundTag();
        DynamicOps<Tag> ops = NbtOps.INSTANCE;
        for (String key : input.keySet()) {
            if (METADATA.contains(key) || (!keepPackingFlag && key.equals("keepPacked"))) continue;

            // The input owns its registry context, including during load before a level is attached.
            // Every present field must survive. Never accept a partially decoded inventory here.
            var field = input.read(key, Codec.PASSTHROUGH).orElseThrow();
            if (ops == NbtOps.INSTANCE && field.getOps() instanceof RegistryOps<?> registry) {
                ops = registry.withParent(NbtOps.INSTANCE);
            }
            // Avoid converting native lists to primitive arrays or sharing mutable data with the input.
            tag.put(key, field.getValue() instanceof Tag value ? value.copy() : field.convert(NbtOps.INSTANCE).getValue());
        }
        return new BlockEntityRawData(tag, ops);
    }
}
