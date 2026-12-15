package dev.latrox.rematter.content;

import static dev.latrox.rematter.content.MatterMonitorBlockEntity.MAX_REMOTE_RANGE;
import static dev.latrox.rematter.content.MonitorReadingCodec.cleanDetailLabel;
import static dev.latrox.rematter.content.MonitorReadingCodec.fluidHintColor;

import dev.latrox.rematter.content.MatterMonitorBlockEntity.Reading;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.StorageFilter;
import dev.latrox.rematter.energy.EnergyCubeBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.material.Fluid;
import org.jspecify.annotations.Nullable;

/** Resolves rear-panel and remote storage with source identity for stale-reading detection. */
final class MonitorStorageSampler {
    private MonitorStorageSampler() {}

    record StorageSample(Reading reading, String sourceKey, @Nullable BlockEntity sourceBe) {
        static final StorageSample EMPTY = new StorageSample(Reading.EMPTY, "", null);
    }

    static StorageSample sample(MatterMonitorBlockEntity monitor, ServerLevel server, @Nullable Player viewer) {
        BlockPos remoteTargetPos = monitor.remoteTargetPos();
        if (remoteTargetPos != null) {
            Identifier remoteTargetBlock = monitor.remoteTargetBlock();
            if (monitor.getBlockPos().distSqr(remoteTargetPos) > (long) MAX_REMOTE_RANGE * MAX_REMOTE_RANGE
                    || !server.getWorldBorder().isWithinBounds(remoteTargetPos)
                    || !MonitorExternalStorage.isExternalTargetChunkSafe(server, remoteTargetPos)) {
                return StorageSample.EMPTY;
            }
            var chunk = server.getChunkSource().getChunkNow(remoteTargetPos.getX() >> 4, remoteTargetPos.getZ() >> 4);
            if (chunk == null) return StorageSample.EMPTY;
            Identifier currentId = BuiltInRegistries.BLOCK.getKey(chunk.getBlockState(remoteTargetPos).getBlock());
            if (remoteTargetBlock != null && !remoteTargetBlock.equals(currentId)) {
                return StorageSample.EMPTY;
            }
            Reading remote = readBlockAt(monitor, server, remoteTargetPos, monitor.remoteTargetFace(), viewer);
            if (remote == null) return StorageSample.EMPTY;
            BlockEntity be = chunk.getBlockEntity(remoteTargetPos);
            String key = "remote:" + remoteTargetPos.asLong() + ":" + currentId + ":" + monitor.storageFilter().id() + ":" + monitor.storageSlot();
            return new StorageSample(remote, key, be);
        }
        Direction facing = monitor.getBlockState().getValue(MatterMonitorBlock.FACING);
        Direction rearDir = facing.getOpposite();
        StorageSample emptyFallback = null;
        for (BlockPos panelPos : monitor.wallPositions()) {
            BlockPos rearPos = panelPos.relative(rearDir);
            if (!MonitorExternalStorage.isExternalTargetChunkSafe(server, rearPos)) continue;
            Reading found = readBlockAt(monitor, server, rearPos, facing, viewer);
            if (found != null) {
                var chunk = server.getChunkSource().getChunkNow(rearPos.getX() >> 4, rearPos.getZ() >> 4);
                Identifier blockId = chunk == null ? null : BuiltInRegistries.BLOCK.getKey(chunk.getBlockState(rearPos).getBlock());
                BlockEntity be = chunk == null ? null : chunk.getBlockEntity(rearPos);
                String key = "rear:" + rearPos.asLong() + ":" + blockId + ":" + monitor.storageFilter().id() + ":" + monitor.storageSlot();
                if (found.primary() > 0L) return new StorageSample(found, key, be);
                if (emptyFallback == null) emptyFallback = new StorageSample(found, key, be);
            }
        }
        return emptyFallback != null ? emptyFallback : StorageSample.EMPTY;
    }

    private static @Nullable Reading readMachineBlock(MatterMonitorBlockEntity monitor, MachineBlockEntity machine,
                                                      @Nullable Player viewer) {
        StorageFilter storageFilter = monitor.storageFilter();
        if (storageFilter != StorageFilter.AUTO && storageFilter != StorageFilter.ENERGY) return null;
        if (monitor.storageSlot() > 1) return null;
        if (machine.isRemoved() || machine.hasUnsupportedData()) return null;
        if (!MonitorTargetAccess.allows(monitor, machine.networkOwner(), machine.securityMode(), viewer)) return null;
        if (!MachineMatterNetwork.visible(monitor.securityMode(), machine, viewer)) return null;
        if (machine.kind().isEnergyMatrix()) {
            long cap = machine.extensions().matrixCapacity();
            return cap > 0L ? Reading.storage(machine.extensions().matrixEnergy(), cap, "MATRIX", 0xFFE66A2C, "FE", "") : null;
        }
        if (machine.kind().isEnergyReactor()) {
            long cap = machine.extensions().reactorCapacity();
            return cap > 0L ? Reading.storage(machine.extensions().reactorEnergy(), cap, "REACTOR", 0xFFE66A2C, "FE", "") : null;
        }
        long eCap = machine.energyCapacity();
        if (eCap > 0L) {
            return Reading.storage(machine.energy().getAmountAsLong(), eCap,
                    cleanDetailLabel("rematter:" + machine.kind().id()), 0xFFE66A2C, "FE", "");
        }
        return null;
    }

    private static @Nullable Reading readBlockAt(MatterMonitorBlockEntity monitor, ServerLevel server, BlockPos targetPos,
                                                 Direction accessSide, @Nullable Player viewer) {
        var chunk = server.getChunkSource().getChunkNow(targetPos.getX() >> 4, targetPos.getZ() >> 4);
        if (chunk == null) return null;
        BlockEntity be = chunk.getBlockEntity(targetPos);
        StorageFilter storageFilter = monitor.storageFilter();
        int storageSlot = monitor.storageSlot();
        if (be instanceof ChemicalTankBlockEntity tank) {
            if (storageFilter == StorageFilter.ENERGY || storageFilter == StorageFilter.ITEMS) return null;
            if (storageSlot > 1) return null;
            if (!MonitorTargetAccess.allows(monitor, tank.owner(), tank.securityMode(), viewer)) return null;
            if (tank.locked()) return null;
            return readTank(tank, storageFilter);
        }
        if (be instanceof EnergyCubeBlockEntity cube) {
            if (storageFilter != StorageFilter.AUTO && storageFilter != StorageFilter.ENERGY) return null;
            if (storageSlot > 1) return null;
            if (!MonitorTargetAccess.allows(monitor, cube.owner(), cube.securityMode(), viewer) || cube.locked()) return null;
            return Reading.storage(cube.energy(), cube.tier().capacity(), "ENERGY", 0xFFE66A2C, "FE", "");
        }
        if (be instanceof StorageBinBlockEntity bin) {
            if (storageFilter != StorageFilter.AUTO && storageFilter != StorageFilter.ITEMS) return null;
            if (storageSlot > 1) return null;
            if (!MonitorTargetAccess.allows(monitor, bin.owner(), bin.securityMode(), viewer) || bin.locked()) return null;
            return readBin(bin);
        }
        if (be instanceof FluidPumpBlockEntity pump) {
            if (storageFilter == StorageFilter.CHEMICAL || storageFilter == StorageFilter.ITEMS) return null;
            if (storageSlot > 1) return null;
            if (!MonitorTargetAccess.allows(monitor, pump.owner(), pump.securityMode(), viewer) || pump.locked()) return null;
            return readPump(pump, storageFilter);
        }
        if (be instanceof ChargingPadBlockEntity pad) {
            if (storageFilter != StorageFilter.AUTO && storageFilter != StorageFilter.ENERGY) return null;
            if (storageSlot > 1) return null;
            if (!MonitorTargetAccess.allows(monitor, pad.owner(), pad.securityMode(), viewer) || pad.locked()) return null;
            return Reading.storage(pad.energyStored(), ChargingPadBlockEntity.ENERGY_CAPACITY,
                    pad.chargingActive() ? "CHARGING" : "ENERGY", pad.chargingActive() ? 0xFF4FE18E : 0xFFE66A2C, "FE", "");
        }
        if (be instanceof MachineBlockEntity machine) {
            return readMachineBlock(monitor, machine, viewer);
        }
        if (be instanceof MachinePortBlockEntity port) {
            // Never fall through to external capabilities on ReMatter multiblock ports (P0-02):
            // resolve the formed controller and enforce full ReMatter ownership/security checks.
            var controller = port.controller(accessSide);
            if (controller == null) controller = port.controller(null);
            return controller != null ? readMachineBlock(monitor, controller, viewer) : null;
        }
        // Any other ReMatter BlockEntity (pipes, valves, relays, links, anchors, monitors) must never leak via external fallbacks.
        if (be != null && be.getClass().getPackageName().startsWith("dev.latrox.rematter.")) {
            return null;
        }
        return MonitorExternalStorage.read(server, targetPos, accessSide, storageFilter, storageSlot);
    }

    private static @Nullable Reading readTank(ChemicalTankBlockEntity tank, StorageFilter storageFilter) {
        long cap = tank.capacity();
        long amt = tank.storedAmount();
        if ((storageFilter == StorageFilter.AUTO || storageFilter == StorageFilter.FLUID)
                && !tank.storedFluid().isEmpty() && amt > 0L) {
            Fluid fluid = tank.storedFluid().getFluid();
            Identifier id = BuiltInRegistries.FLUID.getKey(fluid);
            String label = cleanDetailLabel(id != null ? id.toString() : "fluid");
            return Reading.storage(amt, cap, label, fluidHintColor(fluid), "mB", "");
        }
        if ((storageFilter == StorageFilter.AUTO || storageFilter == StorageFilter.CHEMICAL)
                && tank.storedSubstance() != null && amt > 0L) {
            String label = cleanDetailLabel(tank.storedSubstance().id().toString());
            return Reading.storage(amt, cap, label, 0xFF38D4BA, "u", "");
        }
        if ((storageFilter == StorageFilter.AUTO || storageFilter == StorageFilter.CHEMICAL)
                && tank.storedExternalChemical() != null && amt > 0L) {
            String label = cleanDetailLabel(tank.storedExternalChemical().toString());
            return Reading.storage(amt, cap, label, 0xFFC7B882, "u", "");
        }
        if (amt > 0L) return null;
        return Reading.storage(0L, cap, "EMPTY", 0xFF5A6572, storageFilter == StorageFilter.CHEMICAL ? "u" : "mB", "");
    }

    private static Reading readBin(StorageBinBlockEntity bin) {
        long cap = bin.capacity();
        long cnt = bin.storedCount();
        var item = bin.storedItem();
        String label = item.isEmpty() ? "EMPTY" : cleanDetailLabel(BuiltInRegistries.ITEM.getKey(item.getItem()).toString());
        int col = item.isEmpty() ? 0xFF5A6572 : 0xFF3EF090;
        String flags = (bin.lockedFilter() ? "LOCK" : "")
                + (bin.lockedFilter() && bin.voidOverflow() ? "·" : "")
                + (bin.voidOverflow() ? "VOID" : "");
        return Reading.storage(cnt, cap, label, col, "", flags);
    }

    private static Reading readPump(FluidPumpBlockEntity pump, StorageFilter storageFilter) {
        long fluidAmt = pump.storedFluidAmount();
        if (storageFilter == StorageFilter.FLUID || (storageFilter == StorageFilter.AUTO && fluidAmt > 0L)) {
            var fluidRes = pump.storedFluid();
            if (!fluidRes.isEmpty() && fluidAmt > 0L) {
                Fluid f = fluidRes.getFluid();
                Identifier id = BuiltInRegistries.FLUID.getKey(f);
                return Reading.storage(fluidAmt, FluidPumpBlockEntity.TANK_CAPACITY,
                        cleanDetailLabel(id != null ? id.toString() : "fluid"), fluidHintColor(f), "mB", "");
            }
            return Reading.storage(0L, FluidPumpBlockEntity.TANK_CAPACITY, "EMPTY", 0xFF5A6572, "mB", "");
        }
        return Reading.storage(pump.energyStored(), FluidPumpBlockEntity.ENERGY_CAPACITY, "PUMP FE", 0xFFE66A2C, "FE", "");
    }
}
