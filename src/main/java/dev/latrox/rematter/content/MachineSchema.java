package dev.latrox.rematter.content;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.MapLike;
import com.mojang.serialization.RecordBuilder;
import java.util.stream.Stream;
import java.util.List;
import net.minecraft.nbt.NbtOps;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.ValueInput;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.transfer.StacksResourceHandler;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;

/** The single machine data schema. Data in any other shape is kept opaque: never interpreted, truncated or deleted. */
final class MachineSchema {
    static final int VERSION = 3;
    /** 0.8.x / 0.9.0 / 0.10.0 machines persisted 14 slots before Mass Compression (14) and Anchor Upgrade (15) were added. */
    static final int MIN_LEGACY_INVENTORY_SIZE = 14;
    private static final Set<String> POWER_KEYS = Set.of("energy");

    static final Codec<Tag> RAW_TAG_CODEC = Codec.PASSTHROUGH.xmap(
            dynamic -> dynamic.convert(NbtOps.INSTANCE).getValue(), tag -> new Dynamic<>(NbtOps.INSTANCE, tag));
    private static final Set<String> BLOCK_ENTITY_METADATA = Set.of("id", "x", "y", "z", "components");
    /** Every stored key except the block-entity metadata that vanilla writes itself. */
    static final MapCodec<CompoundTag> STORED_DATA = new MapCodec<>() {
        @Override public <T> Stream<T> keys(DynamicOps<T> ops) { return Stream.empty(); }
        @Override public <T> DataResult<CompoundTag> decode(DynamicOps<T> ops, MapLike<T> input) {
            var tag = new CompoundTag();
            input.entries().forEach(entry -> ops.getStringValue(entry.getFirst()).result()
                    .filter(key -> !BLOCK_ENTITY_METADATA.contains(key))
                    .ifPresent(key -> tag.put(key, ops.convertTo(NbtOps.INSTANCE, entry.getSecond()))));
            return DataResult.success(tag);
        }
        @Override public <T> RecordBuilder<T> encode(CompoundTag input, DynamicOps<T> ops, RecordBuilder<T> prefix) {
            for (String key : input.keySet()) prefix.add(key, NbtOps.INSTANCE.convertTo(ops, input.get(key)));
            return prefix;
        }
    };

    record Preview(Optional<List<ItemStack>> items, @Nullable String rejection) {}

    /** Validate the entire saved inventory, tank and upgrade-dependent power limit before mutation. */
    static Preview preview(ValueInput input, MachineKind kind, int slotCount, int tankCount) {
        var context = input.lookup().createSerializationContext(NbtOps.INSTANCE);
        var savedItems = input.read("items", RAW_TAG_CODEC).flatMap(raw -> ItemStack.OPTIONAL_CODEC.listOf().parse(context, raw).result());
        var savedTank = input.childOrEmpty("tank").read(StacksResourceHandler.VALUE_IO_KEY, RAW_TAG_CODEC)
                .flatMap(raw -> FluidStack.OPTIONAL_CODEC.listOf().parse(context, raw).result());
        String rejection = MachineSchema.rejection(input.getInt("schema"), input.getString("owner"),
                savedItems.map(List::size), slotCount, savedTank.map(List::size), tankCount,
                input.read("power", RAW_TAG_CODEC));
        if (rejection == null && savedItems.isPresent()) {
            var previewStacks = savedItems.get();
            int expectedEffCount = 0;
            if (MachineEnergyPolicy.supportsEfficiencyUpgrade(kind)) {
                ItemStack effStack = previewStacks.size() > MachineCellAccess.EFFICIENCY_SLOT
                        ? previewStacks.get(MachineCellAccess.EFFICIENCY_SLOT) : ItemStack.EMPTY;
                if (!IndustrialStructure.isIndustrial(kind) && MachineEnergyPolicy.supportsUpgrades(kind)
                        && effStack.isEmpty() && previewStacks.size() > MachineCellAccess.SPEED_SLOT
                        && previewStacks.get(MachineCellAccess.SPEED_SLOT).is(ModContent.EFFICIENCY_UPGRADE.get())) {
                    effStack = previewStacks.get(MachineCellAccess.SPEED_SLOT);
                }
                if (effStack.is(ModContent.EFFICIENCY_UPGRADE.get())) {
                    expectedEffCount = Math.clamp(effStack.getCount(), 0, MachineEnergyPolicy.MAX_UPGRADES);
                }
            }
            int expectedCap = MachineEnergyPolicy.energyCapacity(kind, expectedEffCount);
            int savedPowerEnergy = input.childOrEmpty("power").getIntOr("energy", 0);
            if (savedPowerEnergy > expectedCap) {
                rejection = "saved energy " + savedPowerEnergy + " exceeds capacity " + expectedCap;
            }
        }
        return new Preview(savedItems, rejection);
    }

    private MachineSchema() {}

    /** Null when stored machine data can be read; otherwise the reason it must stay opaque. */
    static @Nullable String rejection(Optional<Integer> schema, Optional<String> owner, Optional<Integer> storedItems, int inventorySize,
                                      Optional<Integer> storedTanks, int tankCount) {
        return rejection(schema, owner, storedItems, inventorySize, storedTanks, tankCount, Optional.empty());
    }

    static @Nullable String rejection(Optional<Integer> schema, Optional<String> owner, Optional<Integer> storedItems, int inventorySize,
                                      Optional<Integer> storedTanks, int tankCount, Optional<Tag> rawPower) {
        if (schema.isEmpty() || schema.get() != VERSION) return "unsupported schema " + schema.map(String::valueOf).orElse("(missing)");
        if (owner.isPresent() && owner(owner.get()) == null) return "malformed owner";
        if (storedItems.isEmpty()) return "unreadable items";
        boolean legacySlotUpgrade = inventorySize == MachineCellAccess.INVENTORY_SIZE
                && storedItems.get() >= MIN_LEGACY_INVENTORY_SIZE
                && storedItems.get() < inventorySize;
        if (storedItems.get() != inventorySize && !legacySlotUpgrade) {
            return storedItems.get() + " item slots instead of " + inventorySize;
        }
        if (storedTanks.isEmpty()) return "unreadable tank";
        if (storedTanks.get() != tankCount) return storedTanks.get() + " tanks instead of " + tankCount;
        if (rawPower.isPresent()) {
            String powerProblem = powerRejection(rawPower.get());
            if (powerProblem != null) return powerProblem;
        }
        return null;
    }

    /** Validates the persisted {@code power} compound so malformed or future energy shapes stay opaque instead of zeroing. */
    static @Nullable String powerRejection(Tag rawPower) {
        if (!(rawPower instanceof CompoundTag compound)) return "unreadable power";
        if (!POWER_KEYS.containsAll(compound.keySet())) return "unknown power fields";
        if (compound.contains("energy")) {
            if (!(compound.get("energy") instanceof IntTag) || compound.getIntOr("energy", -1) < 0) {
                return "unreadable power energy";
            }
        }
        return null;
    }

    /** Only the canonical UUID form that this mod writes. */
    static @Nullable UUID owner(String value) {
        try {
            UUID parsed = UUID.fromString(value);
            return parsed.toString().equals(value) ? parsed : null;
        } catch (IllegalArgumentException malformed) { return null; }
    }

    /** A stored selection that could never be a choice identifier is dropped instead of reaching clients. */
    static String selection(String saved) {
        if (saved.isEmpty() || saved.length() > MachineSnapshot.MAX_CHOICE_ID_LENGTH) return "";
        String id = saved.startsWith(MachineChoices.FLUID_PREFIX) ? saved.substring(MachineChoices.FLUID_PREFIX.length())
                : saved.startsWith(PrimalReactorRecipes.MANIFEST_PREFIX) ? saved.substring(PrimalReactorRecipes.MANIFEST_PREFIX.length())
                : saved;
        return id.indexOf(':') > 0 && Identifier.tryParse(id) != null ? saved : "";
    }
}
