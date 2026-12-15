package dev.latrox.rematter.content;

import static dev.latrox.rematter.content.MatterMonitorBlockEntity.MAX_ITEM_SCAN_SLOTS;
import static dev.latrox.rematter.content.MonitorReadingCodec.cleanDetailLabel;
import static dev.latrox.rematter.content.MonitorReadingCodec.fluidHintColor;

import dev.latrox.rematter.content.MatterMonitorBlockEntity.Reading;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.StorageFilter;
import java.math.BigInteger;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.material.Fluid;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.item.ItemResource;
import org.jspecify.annotations.Nullable;

/** Guarded, bounded reads from external capabilities. Check both halves of a chest before every lookup. */
final class MonitorExternalStorage {
    private MonitorExternalStorage() {}

    private static final int MAX_TANK_SCAN_SLOTS = 64;

    /**
     * Checks chunk safety before calling {@code getCapability} on an external target:
     * for any double {@link ChestBlock} (including Trapped and Copper chests), BOTH halves must already be loaded
     * via {@code getChunkNow} so {@code DoubleBlockCombiner} never triggers a synchronous chunk load (P1-03).
     */
    static boolean isExternalTargetChunkSafe(ServerLevel server, BlockPos pos) {
        var chunk = server.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null) return false;
        BlockState state = chunk.getBlockState(pos);
        if (state.getBlock() instanceof ChestBlock
                && state.hasProperty(ChestBlock.TYPE)
                && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            BlockPos other = pos.relative(ChestBlock.getConnectedDirection(state));
            return server.getChunkSource().getChunkNow(other.getX() >> 4, other.getZ() >> 4) != null;
        }
        return true;
    }

    /**
     * Prevents passive or automated monitor reads from unpacking unopened Vanilla loot tables
     * ({@link RandomizableContainer#getLootTable()}) or bypassing Vanilla container locks (P2-06).
     */
    static boolean isBlockedVanillaContainer(ServerLevel server, BlockPos pos) {
        var chunk = server.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null) return true;
        if (isBlockedContainerEntity(chunk.getBlockEntity(pos))) return true;
        BlockState state = chunk.getBlockState(pos);
        if (state.getBlock() instanceof ChestBlock
                && state.hasProperty(ChestBlock.TYPE)
                && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            BlockPos other = pos.relative(ChestBlock.getConnectedDirection(state));
            var otherChunk = server.getChunkSource().getChunkNow(other.getX() >> 4, other.getZ() >> 4);
            if (otherChunk == null) return true;
            if (isBlockedContainerEntity(otherChunk.getBlockEntity(other))) return true;
        }
        return false;
    }

    private static boolean isBlockedContainerEntity(@Nullable BlockEntity be) {
        if (be instanceof RandomizableContainer rc && rc.getLootTable() != null) return true;
        return be instanceof BaseContainerBlockEntity base && base.isLocked();
    }

    /**
     * Checks whether an external non-ReMatter block offers at least one readable Fluid, Chemical, Energy, or Item
     * capability under the exact same chunk, loot/lock, and bounded-scan rules used during sampling (P1-03, P2-06, P2-12).
     */
    static boolean hasAnyExternalReadableCap(ServerLevel server, BlockPos pos, Direction accessFace) {
        if (!isExternalTargetChunkSafe(server, pos)) return false;
        if (isBlockedVanillaContainer(server, pos)) return false;
        if (readExternalFluidRaw(server, pos, accessFace, 0) != null) return true;
        if (GasExternalBridge.readTankSummary(server, pos, accessFace, -1) != null) return true;
        if (readExternalEnergyRaw(server, pos, accessFace) != null) return true;
        return hasReadableExternalItems(server, pos, accessFace);
    }

    static @Nullable Reading read(ServerLevel server, BlockPos targetPos, Direction accessSide,
                                  StorageFilter storageFilter, int storageSlot) {
        if (!isExternalTargetChunkSafe(server, targetPos)) return null;
        // Enforce Vanilla loot/lock protection uniformly across Fluid, Chemical, Energy, AND Item reads (P2-04).
        if (isBlockedVanillaContainer(server, targetPos)) return null;

        // 1. External FluidHandler (vanilla / modded tanks & machines)
        if (storageFilter == StorageFilter.AUTO || storageFilter == StorageFilter.FLUID) {
            Reading fluidReading = readExternalFluidRaw(server, targetPos, accessSide, storageSlot);
            if (fluidReading != null) return fluidReading;
        }
        // 2. External Mekanism ChemicalHandler
        if (storageFilter == StorageFilter.AUTO || storageFilter == StorageFilter.CHEMICAL) {
            int tankIdx = storageSlot > 0 ? storageSlot - 1 : -1;
            var chem = GasExternalBridge.readTankSummary(server, targetPos, accessSide, tankIdx);
            if (chem != null && chem.capacity() > 0L) {
                String label = chem.chemicalId() != null ? cleanDetailLabel(chem.chemicalId().toString()) : "EMPTY";
                int color = chem.tintColor() != 0 ? chem.tintColor() : 0xFFC7B882;
                String sub = storageSlot > 0 ? "TANK #" + storageSlot : "";
                return Reading.storage(chem.amount(), chem.capacity(), label, color, "u", sub);
            }
        }
        // 3. External EnergyHandler
        if ((storageFilter == StorageFilter.AUTO || storageFilter == StorageFilter.ENERGY) && storageSlot <= 1) {
            Reading energyReading = readExternalEnergyRaw(server, targetPos, accessSide);
            if (energyReading != null) return energyReading;
        }
        // 4. External ItemHandler (Vanilla chests/barrels, Sophisticated Storage, Functional Storage, Mekanism Bins, etc.)
        if (storageFilter == StorageFilter.AUTO || storageFilter == StorageFilter.ITEMS) {
            Reading itemReading = readExternalItems(server, targetPos, accessSide, storageSlot);
            if (itemReading != null) return itemReading;
        }
        return null;
    }

    private static @Nullable Reading readExternalEnergyRaw(ServerLevel server, BlockPos targetPos, Direction accessSide) {
        try {
            var energyCap = server.getCapability(Capabilities.Energy.BLOCK, targetPos, accessSide);
            if (energyCap == null) return null;
            long cap = energyCap.getCapacityAsLong();
            if (cap <= 0L) return null;
            long amt = Math.clamp(energyCap.getAmountAsLong(), 0L, cap);
            return Reading.storage(amt, cap, "ENERGY", 0xFFE66A2C, "FE", "");
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static @Nullable Reading readExternalFluidRaw(ServerLevel server, BlockPos targetPos, Direction accessSide, int slotSelection) {
        try {
            var fluidCap = server.getCapability(Capabilities.Fluid.BLOCK, targetPos, accessSide);
            if (fluidCap == null) return null;
            int size = fluidCap.size();
            if (size <= 0) return null;
            if (slotSelection > 0) {
                int idx = slotSelection - 1;
                if (idx >= size) return null;
                FluidResource res = fluidCap.getResource(idx);
                if (res == null) return null;
                long amt = Math.max(0L, fluidCap.getAmountAsLong(idx));
                String sub = "TANK #" + slotSelection;
                if (!res.isEmpty() && amt > 0L) {
                    Fluid fluid = res.getFluid();
                    Identifier id = BuiltInRegistries.FLUID.getKey(fluid);
                    long cap = Math.max(amt, fluidCap.getCapacityAsLong(idx, res));
                    if (cap <= 0L) return null;
                    String label = cleanDetailLabel(id != null ? id.toString() : "fluid");
                    return Reading.storage(amt, cap, label, fluidHintColor(fluid), "mB", sub);
                }
                long emptyCap = Math.max(0L, fluidCap.getCapacityAsLong(idx, FluidResource.EMPTY));
                return emptyCap > 0L ? Reading.storage(0L, emptyCap, "EMPTY", 0xFF5A6572, "mB", sub) : null;
            }
            int scanned = Math.min(size, MAX_TANK_SCAN_SLOTS);
            long firstEmptyCap = 0L;
            for (int i = 0; i < scanned; i++) {
                FluidResource res = fluidCap.getResource(i);
                if (res == null) continue;
                long amt = Math.max(0L, fluidCap.getAmountAsLong(i));
                if (!res.isEmpty() && amt > 0L) {
                    Fluid fluid = res.getFluid();
                    Identifier id = BuiltInRegistries.FLUID.getKey(fluid);
                    long cap = Math.max(amt, fluidCap.getCapacityAsLong(i, res));
                    if (cap <= 0L) continue;
                    String label = cleanDetailLabel(id != null ? id.toString() : "fluid");
                    return Reading.storage(amt, cap, label, fluidHintColor(fluid), "mB", "");
                }
                if (firstEmptyCap == 0L) {
                    firstEmptyCap = Math.max(0L, fluidCap.getCapacityAsLong(i, FluidResource.EMPTY));
                }
            }
            return firstEmptyCap > 0L ? Reading.storage(0L, firstEmptyCap, "EMPTY", 0xFF5A6572, "mB", "") : null;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static boolean hasReadableExternalItems(ServerLevel server, BlockPos targetPos, Direction accessSide) {
        if (!isExternalTargetChunkSafe(server, targetPos) || isBlockedVanillaContainer(server, targetPos)) return false;
        try {
            var itemCap = server.getCapability(Capabilities.Item.BLOCK, targetPos, accessSide);
            if (itemCap == null) return false;
            int size = itemCap.size();
            if (size <= 0) return false;
            int probe = Math.min(size, MAX_ITEM_SCAN_SLOTS);
            for (int i = 0; i < probe; i++) {
                ItemResource res = itemCap.getResource(i);
                if (res == null) continue;
                long amt = Math.max(0L, itemCap.getAmountAsLong(i));
                if (!res.isEmpty() && amt > 0L) return true;
                if (itemCap.getCapacityAsLong(i, ItemResource.EMPTY) > 0L) return true;
            }
            return false;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static @Nullable Reading readExternalItems(ServerLevel server, BlockPos targetPos, Direction accessSide, int storageSlot) {
        if (!isExternalTargetChunkSafe(server, targetPos) || isBlockedVanillaContainer(server, targetPos)) return null;
        try {
            var itemCap = server.getCapability(Capabilities.Item.BLOCK, targetPos, accessSide);
            if (itemCap == null) return null;
            int totalSize = itemCap.size();
            if (totalSize <= 0) return null;
            return storageSlot > 0 ? readItemSlot(itemCap, totalSize, storageSlot) : summarizeItems(itemCap, totalSize);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static @Nullable Reading readItemSlot(ResourceHandler<ItemResource> itemCap, int totalSize, int storageSlot) {
        int idx = storageSlot - 1;
        if (idx >= totalSize) return null;
        ItemResource res = itemCap.getResource(idx);
        if (res == null) return null;
        long amt = Math.max(0L, itemCap.getAmountAsLong(idx));
        long cap;
        if (!res.isEmpty() && amt > 0L) {
            cap = Math.max(amt, itemCap.getCapacityAsLong(idx, res));
        } else {
            long rawEmpty = Math.max(0L, itemCap.getCapacityAsLong(idx, ItemResource.EMPTY));
            cap = rawEmpty == Item.ABSOLUTE_MAX_STACK_SIZE ? Item.DEFAULT_MAX_STACK_SIZE : rawEmpty;
        }
        if (cap <= 0L) return null;
        String sub = "SLOT #" + storageSlot;
        if (!res.isEmpty() && amt > 0L) {
            Identifier id = BuiltInRegistries.ITEM.getKey(res.getItem());
            String label = cleanDetailLabel(id != null ? id.toString() : "item");
            return Reading.storage(amt, cap, label, 0xFFE3A94B, "items", sub);
        }
        return Reading.storage(0L, cap, "EMPTY", 0xFF5A6572, "items", sub);
    }

    private static @Nullable Reading summarizeItems(ResourceHandler<ItemResource> itemCap, int totalSize) {
        int scanned = Math.min(totalSize, MAX_ITEM_SCAN_SLOTS);
        long totalItems = 0L;
        long totalCap = 0L;
        BigInteger bigItems = null;
        BigInteger bigCap = null;
        int occupiedSlots = 0;
        int validSlots = 0;
        Map<Item, BigInteger> counts = null;
        Item dominant = null;
        BigInteger dominantCount = BigInteger.ZERO;
        for (int i = 0; i < scanned; i++) {
            ItemResource res = itemCap.getResource(i);
            if (res == null) continue;
            long amt = Math.max(0L, itemCap.getAmountAsLong(i));
            long slotCap;
            if (!res.isEmpty() && amt > 0L) {
                occupiedSlots++;
                slotCap = Math.max(amt, itemCap.getCapacityAsLong(i, res));
                if (bigItems != null) {
                    bigItems = bigItems.add(BigInteger.valueOf(amt));
                } else if (Long.MAX_VALUE - totalItems < amt) {
                    bigItems = BigInteger.valueOf(totalItems).add(BigInteger.valueOf(amt));
                } else {
                    totalItems += amt;
                }
                Item item = res.getItem();
                if (counts == null) counts = new HashMap<>(16);
                BigInteger prev = counts.get(item);
                BigInteger updated = prev == null ? BigInteger.valueOf(amt) : prev.add(BigInteger.valueOf(amt));
                counts.put(item, updated);
                if (updated.compareTo(dominantCount) > 0) {
                    dominantCount = updated;
                    dominant = item;
                }
            } else {
                long rawEmpty = Math.max(0L, itemCap.getCapacityAsLong(i, ItemResource.EMPTY));
                slotCap = rawEmpty == Item.ABSOLUTE_MAX_STACK_SIZE ? Item.DEFAULT_MAX_STACK_SIZE : rawEmpty;
            }
            if (slotCap <= 0L) continue;
            validSlots++;
            if (bigCap != null) {
                bigCap = bigCap.add(BigInteger.valueOf(slotCap));
            } else if (Long.MAX_VALUE - totalCap < slotCap) {
                bigCap = BigInteger.valueOf(totalCap).add(BigInteger.valueOf(slotCap));
            } else {
                totalCap += slotCap;
            }
        }
        if (validSlots == 0 && occupiedSlots == 0) return null;
        long finalItems = totalItems;
        long finalCap = totalCap;
        if (bigItems != null || bigCap != null) {
            BigInteger exactItems = bigItems != null ? bigItems : BigInteger.valueOf(totalItems);
            BigInteger exactCap = bigCap != null ? bigCap : BigInteger.valueOf(totalCap);
            long[] scaled = MatterMonitorWall.scaleOverflowingRatio(exactItems, exactCap);
            finalItems = scaled[0];
            finalCap = scaled[1];
        }
        if (finalCap <= 0L) return null;
        String label = dominant != null
                ? cleanDetailLabel(BuiltInRegistries.ITEM.getKey(dominant).toString())
                : "EMPTY";
        String sub = occupiedSlots + "/" + scanned + (totalSize > scanned ? "+ SLOTS" : " SLOTS");
        int color = finalItems > 0L ? 0xFFE3A94B : 0xFF5A6572;
        return Reading.storage(finalItems, finalCap, label, color, "items", sub);
    }
}
