package dev.latrox.rematter.content;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.neoforged.neoforge.transfer.item.ItemResource;
import org.jspecify.annotations.Nullable;

/** Checks item eligibility, tag size and portable bin data before placement or an upgrade. */
final class StorageBinItemData {
    private StorageBinItemData() {}

    private static final Set<String> FIELDS_V1 = Set.of(
            "schema", "owner", "security", "custom_name", "item", "count",
            "locked_filter", "void_overflow", "side_modes", "redstone_mode", "automation");

    static boolean hasSupportedSchema(CompoundTag raw) {
        return raw != null && raw.get("schema") instanceof IntTag schema
                && schema.value() == StorageBinBlockEntity.SCHEMA && FIELDS_V1.containsAll(raw.keySet());
    }

    /** Rejects empty stacks and nested container/BE/bundle items to prevent recursive NBT chunk bombs. */
    static boolean isAllowedItem(ItemResource resource) {
        if (resource == null || resource.isEmpty()) return false;
        if (resource.has(DataComponents.BLOCK_ENTITY_DATA)
                || resource.has(DataComponents.CONTAINER)
                || resource.has(DataComponents.BUNDLE_CONTENTS)) {
            return false;
        }
        if (resource.getItem() instanceof StorageBinItem
                || resource.getItem() instanceof ChemicalTankItem
                || resource.getItem() instanceof dev.latrox.rematter.energy.EnergyCubeItem
                || resource.getItem() instanceof MatterCellItem
                || resource.getItem() instanceof dev.latrox.rematter.primal.PrimalCellItem) {
            return false;
        }
        return true;
    }

    static int nbtByteSize(Tag tag) {
        if (tag == null) return 0;
        var wrap = new CompoundTag();
        wrap.put("t", tag);
        var baos = new ByteArrayOutputStream(256);
        try (var out = new DataOutputStream(baos)) {
            NbtIo.write(wrap, out);
            return baos.size();
        } catch (IOException ignored) {
            return Integer.MAX_VALUE;
        }
    }

    static boolean validatePortableTag(CompoundTag raw, StorageBinTier sourceTier, int targetCapacity,
                                              HolderLookup.@Nullable Provider registries) {
        if (!hasSupportedSchema(raw)) return false;
        if (nbtByteSize(raw) > StorageBinBlockEntity.MAX_PORTABLE_NBT_BYTES) return false;
        if (raw.contains("owner")) {
            if (!(raw.get("owner") instanceof StringTag s)) return false;
            try { UUID.fromString(s.value()); } catch (IllegalArgumentException e) { return false; }
        }
        if (raw.contains("security")) {
            if (!(raw.get("security") instanceof StringTag s) || !SecurityMode.validName(s.value())) return false;
            if (!SecurityMode.PUBLIC.getSerializedName().equals(s.value()) && !raw.contains("owner")) return false;
        }
        if (raw.contains("custom_name") && !(raw.get("custom_name") instanceof StringTag)) return false;
        if (raw.contains("locked_filter") && !(raw.get("locked_filter") instanceof ByteTag)) return false;
        if (raw.contains("void_overflow") && !(raw.get("void_overflow") instanceof ByteTag)) return false;
        if (raw.contains("automation") && !(raw.get("automation") instanceof ByteTag)) return false;
        if (raw.contains("side_modes")) {
            if (!(raw.get("side_modes") instanceof IntTag)) return false;
            if (!StorageBinSideMode.validPacked(raw.getIntOr("side_modes", -1))) return false;
        }
        if (raw.contains("redstone_mode")) {
            if (!(raw.get("redstone_mode") instanceof StringTag s) || !RedstoneMode.validSimpleName(s.value())) return false;
        }
        int cnt = 0;
        if (raw.contains("count")) {
            if (!(raw.get("count") instanceof IntTag)) return false;
            cnt = raw.getIntOr("count", -1);
            if (cnt < 0 || cnt > sourceTier.capacity() || cnt > targetCapacity) return false;
        }
        boolean hasItem = raw.contains("item");
        if (cnt > 0 && !hasItem) return false;
        if (hasItem) {
            if (!(raw.get("item") instanceof CompoundTag itemTag) || itemTag.isEmpty()) return false;
            if (nbtByteSize(itemTag) > StorageBinBlockEntity.MAX_ITEM_TAG_BYTES) return false;
            if (!(itemTag.get("id") instanceof StringTag idTag)) return false;
            net.minecraft.resources.Identifier parsedId = net.minecraft.resources.Identifier.tryParse(idTag.value());
            if (parsedId == null || parsedId.equals(net.minecraft.resources.Identifier.withDefaultNamespace("air"))) return false;
            if (registries != null) {
                var ops = registries.createSerializationContext(NbtOps.INSTANCE);
                ItemResource parsed = ItemResource.CODEC.parse(ops, itemTag).result().orElse(null);
                if (parsed == null || parsed.isEmpty() || !isAllowedItem(parsed)) return false;
            } else {
                // Structural & nested-container rejection even when called without registry context.
                if (itemTag.contains("components") && itemTag.get("components") instanceof CompoundTag comps) {
                    if (comps.contains("minecraft:block_entity_data")
                            || comps.contains("minecraft:container")
                            || comps.contains("minecraft:bundle_contents")) {
                        return false;
                    }
                }
                if (net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(parsedId)) {
                    var item = net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(parsedId);
                    if (!isAllowedItem(ItemResource.of(item))) return false;
                }
            }
        }
        return true;
    }
}
