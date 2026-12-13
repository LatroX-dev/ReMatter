package dev.latrox.rematter.content;

import com.mojang.serialization.Codec;
import dev.latrox.rematter.ReMatter;
import io.netty.buffer.ByteBuf;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;
import java.util.function.Supplier;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * Pure-information research snapshot stored on a Research Data Disk.
 * Contains only material family IDs and author metadata — never matter, items, or energy.
 */
public final class ResearchDiskData {
    public static final int SCHEMA = 1;
    public static final int MAX_FAMILIES = 2048;
    public static final int MAX_FAMILY_ID_LEN = 128;

    public static final Codec<ResearchDiskData> CODEC = CompoundTag.CODEC.xmap(ResearchDiskData::new, ResearchDiskData::copyTag);
    public static final StreamCodec<ByteBuf, ResearchDiskData> STREAM_CODEC = ByteBufCodecs.COMPOUND_TAG.map(ResearchDiskData::new, ResearchDiskData::copyTag);
    public static final Supplier<DataComponentType<ResearchDiskData>> TYPE = () -> Registration.TYPE.get();

    private static final class Registration {
        private static final DeferredRegister.DataComponents COMPONENTS =
                DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE, ReMatter.MOD_ID);
        private static final Supplier<DataComponentType<ResearchDiskData>> TYPE =
                COMPONENTS.registerComponentType("research_disk",
                        builder -> builder.persistent(CODEC).networkSynchronized(STREAM_CODEC));
    }

    public static void register(IEventBus bus) { Registration.COMPONENTS.register(bus); }

    private final CompoundTag raw;

    public ResearchDiskData(CompoundTag raw) { this.raw = Objects.requireNonNull(raw).copy(); }
    public CompoundTag copyTag() { return raw.copy(); }

    public static ResearchDiskData create(String authorName, Collection<String> familyIds) {
        var tag = new CompoundTag();
        tag.putInt("schema", SCHEMA);
        tag.putString("author", CustomNames.sanitize(authorName));
        var sorted = new TreeSet<String>();
        for (String id : familyIds) {
            if (id != null && !id.isEmpty() && id.length() <= MAX_FAMILY_ID_LEN) {
                sorted.add(id);
                if (sorted.size() >= MAX_FAMILIES) break;
            }
        }
        var list = new ListTag();
        for (String id : sorted) list.add(StringTag.valueOf(id));
        tag.put("families", list);
        return new ResearchDiskData(tag);
    }

    public boolean valid() {
        return raw.get("schema") instanceof IntTag && raw.getIntOr("schema", -1) == SCHEMA;
    }

    public String author() {
        return valid() ? CustomNames.sanitize(raw.getStringOr("author", "")) : "";
    }

    public List<String> families() {
        if (!valid()) return List.of();
        var list = raw.getList("families").orElse(null);
        if (list == null) return List.of();
        var out = new ArrayList<String>(Math.min(MAX_FAMILIES, list.size()));
        for (int i = 0; i < Math.min(MAX_FAMILIES, list.size()); i++) {
            Tag element = list.get(i);
            element.asString().filter(s -> !s.isEmpty() && s.length() <= MAX_FAMILY_ID_LEN).ifPresent(out::add);
        }
        return List.copyOf(out);
    }

    @Override public boolean equals(Object o) { return o instanceof ResearchDiskData other && raw.equals(other.raw); }
    @Override public int hashCode() { return raw.hashCode(); }
}
