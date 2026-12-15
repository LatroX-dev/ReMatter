package dev.latrox.rematter.content;

import com.mojang.serialization.Dynamic;
import com.mojang.serialization.DynamicOps;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;

/** Decode saved slots without normalizing malformed amounts or discarding unknown components. */
public final class StoredItemStacks {
    private StoredItemStacks() {}

    private static final Set<String> ITEM_ENTRY_KEYS = Set.of("Slot", "id", "count", "components");
    private static final Set<String> STANDALONE_ITEM_KEYS = Set.of("id", "count", "components");

    static boolean isStrictIntTag(net.minecraft.nbt.@Nullable Tag tag) {
        return tag instanceof ByteTag || tag instanceof net.minecraft.nbt.ShortTag || tag instanceof IntTag;
    }

    private static boolean validCount(CompoundTag stack, int maxPerSlot) {
        if (!stack.contains("count")) return true;
        if (!isStrictIntTag(stack.get("count"))) return false;
        int count = stack.getIntOr("count", 0);
        return count >= 1 && count <= Math.min(99, maxPerSlot);
    }

    /**
     * An empty compound is a vacant slot. A missing count means one, but an invalid explicit count
     * must be rejected before the vanilla codec can silently replace it with one.
     */
    public static Optional<List<ItemStack>> parseSlotList(Dynamic<?> value, int maxPerSlot) {
        Tag raw = value.getValue() instanceof Tag tag ? tag : value.convert(NbtOps.INSTANCE).getValue();
        if (!(raw instanceof ListTag slots)) return Optional.empty();
        for (var entry : slots) {
            if (!(entry instanceof CompoundTag stack) || !validCount(stack, maxPerSlot)) return Optional.empty();
        }
        return value.read(ItemStack.OPTIONAL_CODEC.listOf()).result();
    }

    /**
     * Strictly decodes a standalone serialized {@link ItemStack} compound without letting {@code ItemStack.CODEC}'s
     * {@code intRange(1,99).orElse(1)} silently turn invalid raw counts ({@code -1}, {@code 0}, {@code 100}) into {@code 1},
     * and without dropping unknown fields or accepting unregistered/air IDs.
     */
    private static @Nullable ItemStack parseStrictItemStack(CompoundTag itemTag, DynamicOps<Tag> ops, int maxPerSlot) {
        if (itemTag.isEmpty()) return null;
        for (String key : itemTag.keySet()) {
            if (!STANDALONE_ITEM_KEYS.contains(key)) return null;
        }
        if (!validCount(itemTag, maxPerSlot)) return null;
        int expectedCount = itemTag.getIntOr("count", 1);
        if (!(itemTag.get("id") instanceof StringTag idTag)) return null;
        Identifier itemId = Identifier.tryParse(idTag.value());
        if (itemId == null || !BuiltInRegistries.ITEM.containsKey(itemId)
                || BuiltInRegistries.ITEM.getValue(itemId) == net.minecraft.world.item.Items.AIR) {
            return null;
        }
        var parsed = ItemStack.CODEC.parse(ops, itemTag);
        if (parsed.isError()) return null;
        ItemStack stack = parsed.getOrThrow();
        if (stack.isEmpty() || stack.getCount() != expectedCount
                || stack.getCount() > Math.min(maxPerSlot, stack.getMaxStackSize())) {
            return null;
        }
        return stack;
    }

    /**
     * Strictly decodes a ContainerHelper {@code "Items"} list into a fresh slot list without silently dropping
     * unknown items, unknown entry fields, ignoring out-of-range slots, or overwriting duplicate slot numbers.
     * Returns {@code null} on any malformed, duplicate, unregistered, oversized, or disallowed entry so the caller keeps raw NBT locked.
     */
    static @Nullable NonNullList<ItemStack> parseStrictContainerItems(
            CompoundTag raw, DynamicOps<Tag> ops, int slotCount, int maxPerSlot,
            java.util.function.BiPredicate<Integer, ItemStack> validator) {
        NonNullList<ItemStack> out = NonNullList.withSize(slotCount, ItemStack.EMPTY);
        if (!raw.contains("Items")) return out;
        if (!(raw.get("Items") instanceof ListTag listTag)) return null;
        boolean[] seen = new boolean[slotCount];
        for (var tag : listTag) {
            if (!(tag instanceof CompoundTag entry)) return null;
            for (String key : entry.keySet()) {
                if (!ITEM_ENTRY_KEYS.contains(key)) return null;
            }
            if (!isStrictIntTag(entry.get("Slot"))) return null;
            int slot = ((net.minecraft.nbt.NumericTag) entry.get("Slot")).intValue();
            if (slot < 0 || slot >= slotCount || seen[slot]) return null;
            seen[slot] = true;
            CompoundTag itemTag = entry.copy();
            itemTag.remove("Slot");
            ItemStack stack = parseStrictItemStack(itemTag, ops, maxPerSlot);
            if (stack == null || !validator.test(slot, stack)) {
                return null;
            }
            out.set(slot, stack);
        }
        return out;
    }
}
