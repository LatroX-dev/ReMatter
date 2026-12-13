package dev.latrox.rematter.energy;

import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.MapLike;
import com.mojang.serialization.RecordBuilder;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;

/** Structural validation precedes reading any stored energy or items. Rejected data is carried unchanged. */
public final class EnergyCubeData {
    static final int SCHEMA = 1;
    // LevelChunk adds keepPacked when persisting a block entity; it is not device payload.
    private static final Set<String> METADATA = Set.of("id", "x", "y", "z", "components", "keepPacked");
    private static final Set<String> KEYS = Set.of(
            "schema", "energy", "items", "discharge_items", "side_modes",
            "owner", "security", "custom_name", "redstone_mode", "automation");

    static final MapCodec<CompoundTag> RAW = new MapCodec<>() {
        @Override public <T> Stream<T> keys(DynamicOps<T> ops) { return Stream.empty(); }
        @Override public <T> DataResult<CompoundTag> decode(DynamicOps<T> ops, MapLike<T> input) {
            var raw = new CompoundTag();
            input.entries().forEach(entry -> ops.getStringValue(entry.getFirst()).result()
                    .filter(key -> !METADATA.contains(key))
                    .ifPresent(key -> raw.put(key, ops.convertTo(NbtOps.INSTANCE, entry.getSecond()))));
            return DataResult.success(raw);
        }
        @Override public <T> RecordBuilder<T> encode(CompoundTag raw, DynamicOps<T> ops, RecordBuilder<T> prefix) {
            for (String key : raw.keySet()) prefix.add(key, NbtOps.INSTANCE.convertTo(ops, raw.get(key)));
            return prefix;
        }
    };

    private EnergyCubeData() {}

    static @Nullable String rejection(CompoundTag raw, EnergyCubeTier tier, boolean itemsDecoded, int itemCount) {
        boolean hasDischarge = raw.contains("discharge_items");
        int dischargeCount = hasDischarge && raw.get("discharge_items") instanceof ListTag list ? list.size() : tier.dischargingSlots();
        boolean dischargeValid = !hasDischarge || raw.get("discharge_items") instanceof ListTag;
        return rejection(raw, tier, itemsDecoded, itemCount, dischargeValid, dischargeCount);
    }

    /** Reads stored FE accepting both schema-1 IntTag and 64-bit LongTag payloads; returns -1 for invalid types. */
    static long readEnergy(CompoundTag raw) {
        var tag = raw.get("energy");
        if (tag instanceof LongTag) return raw.getLongOr("energy", -1L);
        if (tag instanceof IntTag) return raw.getIntOr("energy", -1);
        return -1L;
    }

    static @Nullable String rejection(CompoundTag raw, EnergyCubeTier tier,
                                      boolean itemsDecoded, int itemCount,
                                      boolean dischargeDecoded, int dischargeCount) {
        if (!(raw.get("schema") instanceof IntTag) || raw.getIntOr("schema", -1) != SCHEMA) return "unknown schema";
        if (!KEYS.containsAll(raw.keySet())) return "unknown fields";
        var energyTag = raw.get("energy");
        if (!(energyTag instanceof LongTag) && !(energyTag instanceof IntTag)) return "invalid energy type";
        long energy = readEnergy(raw);
        if (energy < 0L || energy > tier.capacity()) return "energy outside capacity";
        if (!(raw.get("side_modes") instanceof IntTag) || !validModes(raw.getIntOr("side_modes", -1))) return "invalid side modes";
        if (!(raw.get("items") instanceof ListTag) || !itemsDecoded || itemCount != tier.chargingSlots()) return "unreadable items";
        if (raw.contains("discharge_items") && (!(raw.get("discharge_items") instanceof ListTag)
                || !dischargeDecoded || dischargeCount != tier.dischargingSlots())) {
            return "unreadable discharge items";
        }
        if (raw.contains("owner") && (!(raw.get("owner") instanceof StringTag) || owner(raw.getStringOr("owner", "")) == null)) {
            return "invalid owner";
        }
        if (raw.contains("security") && (!(raw.get("security") instanceof StringTag) || !dev.latrox.rematter.content.SecurityMode.validName(raw.getStringOr("security", "")))) {
            return "invalid security mode";
        }
        if (raw.contains("custom_name") && !(raw.get("custom_name") instanceof StringTag)) {
            return "invalid custom name";
        }
        if (raw.contains("redstone_mode") && (!(raw.get("redstone_mode") instanceof StringTag)
                || !dev.latrox.rematter.content.RedstoneMode.validSimpleName(raw.getStringOr("redstone_mode", "")))) {
            return "invalid redstone mode";
        }
        if (raw.contains("automation") && !(raw.get("automation") instanceof ByteTag)) {
            return "invalid automation flag";
        }
        return null;
    }

    /** Strict structural empty check without registry decoding: every slot must be an empty compound and energy zero. */
    public static boolean isEmptyTag(CompoundTag raw, EnergyCubeTier tier) {
        if (!(raw.get("schema") instanceof IntTag) || raw.getIntOr("schema", -1) != SCHEMA) return false;
        if (!KEYS.containsAll(raw.keySet())) return false;
        var energyTag = raw.get("energy");
        if ((!(energyTag instanceof LongTag) && !(energyTag instanceof IntTag)) || readEnergy(raw) != 0L) return false;
        if (!(raw.get("side_modes") instanceof IntTag) || !validModes(raw.getIntOr("side_modes", -1))) return false;
        if (raw.contains("owner") && (!(raw.get("owner") instanceof StringTag) || owner(raw.getStringOr("owner", "")) == null)) return false;
        if (raw.contains("security") && (!(raw.get("security") instanceof StringTag) || !dev.latrox.rematter.content.SecurityMode.validName(raw.getStringOr("security", "")))) return false;
        if (raw.contains("custom_name") && !(raw.get("custom_name") instanceof StringTag)) return false;
        if (raw.contains("redstone_mode") && (!(raw.get("redstone_mode") instanceof StringTag)
                || !dev.latrox.rematter.content.RedstoneMode.validSimpleName(raw.getStringOr("redstone_mode", "")))) return false;
        if (raw.contains("automation") && !(raw.get("automation") instanceof ByteTag)) return false;
        if (!allEmptyCompounds(raw.get("items"), tier.chargingSlots())) return false;
        if (raw.contains("discharge_items") && !allEmptyCompounds(raw.get("discharge_items"), tier.dischargingSlots())) return false;
        return true;
    }

    private static final Set<String> ITEM_STACK_KEYS = Set.of("id", "count", "components");
    private static final int MAX_FOREIGN_BE_DEPTH = 8;
    private static final int MAX_FOREIGN_BE_BYTES = 16_384;

    private static boolean allEmptyCompounds(net.minecraft.nbt.@Nullable Tag tag, int expectedSize) {
        if (!(tag instanceof ListTag list) || list.size() != expectedSize) return false;
        for (var element : list) {
            if (!(element instanceof CompoundTag compound) || !compound.isEmpty()) return false;
        }
        return true;
    }

    /**
     * Strict item-list validation matching {@link #stackList} whenever a server registry is available,
     * plus offline structural + component-patch validation so unreadable slot data (e.g. negative damage)
     * keeps {@link EnergyCubeItem} strictly locked.
     */
    /** Pre-checks a single raw NBT item compound before ItemStack codec parsing (prevents count>1 clamping/defaulting to 1). */
    private static boolean validRawStackCompound(CompoundTag compound) {
        if (compound.isEmpty()) return true;
        if (!ITEM_STACK_KEYS.containsAll(compound.keySet())) return false;
        if (!(compound.get("id") instanceof StringTag)) return false;
        String rawId = compound.getStringOr("id", "");
        Identifier id = Identifier.tryParse(rawId);
        if (id == null || "minecraft:air".equals(rawId) || !BuiltInRegistries.ITEM.containsKey(id)) return false;
        if (compound.contains("count")) {
            if (!(compound.get("count") instanceof IntTag) || compound.getIntOr("count", -1) != 1) return false;
        }
        return true;
    }

    /** Pre-checks raw NBT item compounds before ItemStack codec parsing (prevents count>1 clamping/defaulting to 1). */
    private static boolean validRawStackList(ListTag list) {
        for (var element : list) {
            if (!(element instanceof CompoundTag compound)) return false;
            if (!validRawStackCompound(compound)) return false;
        }
        return true;
    }

    static boolean validPortableItemList(@Nullable Tag tag, int expectedSize) {
        if (!(tag instanceof ListTag list) || list.size() != expectedSize) return false;
        if (!validRawStackList(list)) return false;
        var server = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
        if (server != null) {
            var parsed = ItemStack.OPTIONAL_CODEC.listOf()
                    .parse(server.registryAccess().createSerializationContext(NbtOps.INSTANCE), tag).result();
            if (parsed.isEmpty()) return false;
            return parsed.get().stream().noneMatch(stack -> stack.getCount() > 1);
        }
        for (var element : list) {
            if (!(element instanceof CompoundTag compound) || compound.isEmpty()) continue;
            if (compound.contains("components")) {
                if (!(compound.get("components") instanceof CompoundTag comps)) return false;
                if (net.minecraft.core.component.DataComponentPatch.CODEC.parse(NbtOps.INSTANCE, comps).result().isEmpty()) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * Rescues any individually valid, decodable stacks from oversized locked Cube NBT so breaking a locked oversized
     * Cube can drop those items separately while verifying every rescued stack against Minecraft's real NbtAccounter quota.
     */
    static java.util.List<ItemStack> rescueOversizedLockedData(CompoundTag data, HolderLookup.Provider registries) {
        var extraDrops = new java.util.ArrayList<ItemStack>();
        var ops = registries.createSerializationContext(NbtOps.INSTANCE);
        for (String listKey : new String[]{"items", "discharge_items"}) {
            if (!(data.get(listKey) instanceof ListTag list)) continue;
            for (int i = 0; i < list.size(); i++) {
                if (fitsDropBudget(data)) return extraDrops;
                var elem = list.get(i);
                if (!(elem instanceof CompoundTag c) || c.isEmpty()) continue;
                // Strictly validate raw NBT (e.g. reject count=100) before codec decoding so invalid counts are never clamped to 1.
                if (!validRawStackCompound(c)) continue;
                var decoded = ItemStack.OPTIONAL_CODEC.parse(ops, c).result();
                if (decoded.isPresent() && !decoded.get().isEmpty() && fitsItemStackDropBudget(decoded.get(), registries)) {
                    extraDrops.add(decoded.get());
                    list.set(i, new CompoundTag());
                }
            }
        }
        return extraDrops;
    }

    static final int MAX_CUBE_DROP_NBT_BYTES = 1_048_576;
    private static final int MAX_SINGLE_STACK_DROP_NBT_BYTES = 1_800_000;
    private static final int MAX_NESTED_CUSTOM_DATA_BYTES = 16_384;

    public static boolean fitsDropBudget(CompoundTag data) {
        return fitsWireNbtBudget(data, 64, MAX_CUBE_DROP_NBT_BYTES);
    }

    /** Encodes a real drop ItemStack and verifies its full NBT matches Minecraft's NbtAccounter (including UTF-8 multi-byte chars). */
    public static boolean fitsItemStackDropBudget(ItemStack stack, HolderLookup.Provider registries) {
        if (stack.isEmpty()) return true;
        var encoded = ItemStack.OPTIONAL_CODEC.encodeStart(registries.createSerializationContext(NbtOps.INSTANCE), stack).result();
        if (encoded.isEmpty()) return false;
        return fitsWireNbtBudget(encoded.get(), 64, MAX_SINGLE_STACK_DROP_NBT_BYTES);
    }

    /**
     * Exact wire-quota validation backed by a real bounded Minecraft {@link net.minecraft.nbt.NbtIo} write +
     * {@link net.minecraft.nbt.NbtAccounter} read round-trip (captures heterogeneous ListTag wrappers, 3-byte
     * Modified UTF-8 strings, writeUTF 65,535-byte limits, and depth limits identically to the network codec).
     */
    static boolean fitsWireNbtBudget(Tag tag, int maxDepth, int maxBytes) {
        var out = new BoundedByteArrayOutputStream(maxBytes);
        try {
            net.minecraft.nbt.NbtIo.writeUnnamedTag(tag, new java.io.DataOutputStream(out));
            var in = new java.io.DataInputStream(new java.io.ByteArrayInputStream(out.toByteArray()));
            net.minecraft.nbt.NbtIo.readUnnamedTag(in, new net.minecraft.nbt.NbtAccounter(maxBytes, maxDepth));
            return true;
        } catch (java.io.IOException | net.minecraft.nbt.NbtAccounterException | IllegalArgumentException overflow) {
            return false;
        }
    }

    private static final class BoundedByteArrayOutputStream extends java.io.ByteArrayOutputStream {
        private final int limit;
        BoundedByteArrayOutputStream(int limit) { super(Math.min(limit, 1024)); this.limit = limit; }
        @Override public void write(int b) {
            if (count + 1 > limit) throw new IllegalArgumentException("NBT stream exceeds wire budget");
            super.write(b);
        }
        @Override public void write(byte[] b, int off, int len) {
            if (len < 0 || count > limit - len) throw new IllegalArgumentException("NBT stream exceeds wire budget");
            super.write(b, off, len);
        }
    }

    /**
     * Prevents recursive cube-in-cube or oversized nested items inside Energy Cube / generator charge slots
     * (which would otherwise exceed Minecraft's 512 NBT depth limit or 2 MiB wire budget).
     * Allows empty-bay Energy Cubes (depth <= 1) and ordinary non-container energy items within the per-slot NBT budget.
     */
    public static boolean allowsNestedChargeItem(ItemStack stack) {
        if (stack.isEmpty()) return false;
        var customData = stack.get(DataComponents.CUSTOM_DATA);
        if (customData != null && !fitsWireNbtBudget(customData.copyTag(), MAX_FOREIGN_BE_DEPTH, MAX_NESTED_CUSTOM_DATA_BYTES)) {
            return false;
        }
        if (stack.getItem() instanceof EnergyCubeItem cubeItem) {
            var data = stack.get(DataComponents.BLOCK_ENTITY_DATA);
            if (data == null) return true;
            if (data.type() != dev.latrox.rematter.content.ModContent.ENERGY_CUBE_ENTITY.get()) return false;
            var raw = data.copyTagWithoutId();
            if (!allEmptyCompounds(raw.get("items"), cubeItem.tier().chargingSlots())) return false;
            if (raw.contains("discharge_items") && !allEmptyCompounds(raw.get("discharge_items"), cubeItem.tier().dischargingSlots())) {
                return false;
            }
            return fitsWireNbtBudget(raw, MAX_FOREIGN_BE_DEPTH, MAX_FOREIGN_BE_BYTES);
        }
        var container = stack.get(DataComponents.CONTAINER);
        if (container != null && container.nonEmptyItems().iterator().hasNext()) return false;
        var bundle = stack.get(DataComponents.BUNDLE_CONTENTS);
        if (bundle != null && !bundle.isEmpty()) return false;
        var beData = stack.get(DataComponents.BLOCK_ENTITY_DATA);
        if (beData != null) {
            var raw = beData.copyTagWithoutId();
            if (hasNonEmptyListField(raw, "items") || hasNonEmptyListField(raw, "Items") || hasNonEmptyListField(raw, "discharge_items")) {
                return false;
            }
            if (!fitsWireNbtBudget(raw, MAX_FOREIGN_BE_DEPTH, MAX_FOREIGN_BE_BYTES)) return false;
        }
        return true;
    }

    private static boolean hasNonEmptyListField(CompoundTag tag, String key) {
        if (!(tag.get(key) instanceof ListTag list)) return false;
        for (var elem : list) {
            if (!(elem instanceof CompoundTag c) || !c.isEmpty()) return true;
        }
        return false;
    }

    static Optional<List<ItemStack>> items(CompoundTag raw, HolderLookup.Provider registries) {
        return stackList(raw, "items", registries);
    }

    static Optional<List<ItemStack>> dischargeItems(CompoundTag raw, HolderLookup.Provider registries) {
        if (!raw.contains("discharge_items")) return Optional.of(List.of());
        return stackList(raw, "discharge_items", registries);
    }

    private static Optional<List<ItemStack>> stackList(CompoundTag raw, String key, HolderLookup.Provider registries) {
        if (!(raw.get(key) instanceof ListTag list) || !validRawStackList(list)) return Optional.empty();
        return ItemStack.OPTIONAL_CODEC.listOf()
                .parse(registries.createSerializationContext(NbtOps.INSTANCE), list).result()
                .filter(stacks -> stacks.stream().noneMatch(stack -> stack.getCount() > 1));
    }

    public static boolean validModes(int packed) {
        if (packed < 0 || (packed >>> 12) != 0) return false;
        for (int i = 0; i < 6; i++) if (((packed >>> (i * 2)) & 3) >= EnergyCubeSideMode.values().length) return false;
        return true;
    }

    static @Nullable UUID owner(String value) {
        try {
            var id = UUID.fromString(value);
            return id.toString().equals(value) ? id : null;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }
}
