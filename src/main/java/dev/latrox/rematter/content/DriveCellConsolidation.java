package dev.latrox.rematter.content;

import dev.latrox.rematter.primal.PrimalCellItem;
import dev.latrox.rematter.primal.PrimalCells;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jspecify.annotations.Nullable;

/** One root transaction for a single drive or the accessible drives of a connected network. */
final class DriveCellConsolidation {
    private static final int MAX_NETWORK_CONSOLIDATION_OPS = 2_048;

    private record RelayStamp(MatterCableRelayBlockEntity relay, long revision) {}
    private record Bay(MachineBlockEntity drive, int slot, ItemStack captured) {
        ItemStack current() { return drive.stack(slot); }

        boolean unchanged() {
            var stack = current();
            return stack == captured && (stack.isEmpty() || stack.getCount() == 1);
        }
    }

    private final Player player;
    private final @Nullable MachineBlockEntity local;
    private final List<RelayStamp> relays = new ArrayList<>();
    private final List<Bay> captured = new ArrayList<>();
    private final Set<MachineBlockEntity> touched = new HashSet<>();
    private boolean crossDrive;
    private int operations;
    private long ordinaryMoved;
    private long primalMoved;

    private DriveCellConsolidation(Player player, @Nullable MachineBlockEntity local) {
        this.player = player;
        this.local = local;
    }

    static boolean single(MachineBlockEntity drive, Player player) {
        if (!drive.networkLive() || !(drive.getLevel() instanceof ServerLevel)
                || drive.kind() != MachineKind.DRIVE || player.isSpectator()
                || !drive.canAccess(player) || !drive.stillValid(player)
                || TransferState.hasOpenTransaction() || !drive.cellsConsolidatable()) return false;
        var job = new DriveCellConsolidation(player, drive);
        job.capture(drive);
        drive.detachForConsolidation();
        try {
            if (!job.consolidate()) return false;
        } finally {
            drive.remountAfterConsolidation(true);
        }
        ModSounds.play(drive.getLevel(), drive.getBlockPos(), ModSounds.CELL_TRANSFER);
        return true;
    }

    static boolean network(MachineMatterNetwork network, Player player) {
        if (network == null || player == null || player.isSpectator()
                || TransferState.hasOpenTransaction()
                || !network.managementAvailable() || "unknown_schema".equals(network.status())) return false;
        var drives = new ArrayList<MachineBlockEntity>();
        for (var drive : network.machines()) {
            if (drive.kind() == MachineKind.DRIVE && drive.networkLive() && drive.canAccess(player)
                    && drive.cellsConsolidatable() && drive.getLevel() instanceof ServerLevel) drives.add(drive);
        }
        if (drives.isEmpty()) return false;
        drives.sort(Comparator.comparing((MachineBlockEntity m) -> m.getLevel().dimension().identifier().toString())
                .thenComparing(BlockEntity::getBlockPos));
        var job = new DriveCellConsolidation(player, null);
        job.crossDrive = drives.size() >= 2;
        for (var member : network.memberEntities()) {
            if (member instanceof MatterCableRelayBlockEntity relay) {
                job.relays.add(new RelayStamp(relay, relay.stateRevision()));
                if (relay.hasRoutingConstraint() || relay.matterLimit() > 0 || !relay.allowsMatter()) {
                    job.crossDrive = false;
                }
            }
        }

        boolean committed = false;
        int detached = 0;
        try {
            for (var drive : drives) {
                drive.detachForConsolidation();
                detached++;
                job.capture(drive);
            }
            committed = job.consolidate();
        } finally {
            for (int i = 0; i < detached; ++i) {
                var drive = drives.get(i);
                drive.remountAfterConsolidation(committed && job.touched.contains(drive));
            }
        }
        if (committed) ModSounds.play(player.level(), player.blockPosition(), ModSounds.CELL_TRANSFER);
        return committed;
    }

    private void capture(MachineBlockEntity drive) {
        for (int bay = 0; bay < MachineCellAccess.DRIVE_BAYS; bay++) {
            int slot = MachineCellAccess.slotForBay(MachineKind.DRIVE, bay);
            captured.add(new Bay(drive, slot, drive.stack(slot)));
        }
    }

    private boolean valid() {
        for (var stamp : relays) {
            if (stamp.relay.isRemoved() || stamp.relay.stateRevision() != stamp.revision) return false;
        }
        if (local != null && (!local.networkLive() || !local.canAccess(player) || !local.stillValid(player))) return false;
        for (var bay : captured) {
            if (local == null && (!bay.drive.networkLive() || !bay.drive.canAccess(player))) return false;
            if (!bay.unchanged()) return false;
        }
        return true;
    }

    private boolean permitted(Bay source, Bay target) {
        // A single drive is cheap to recheck in full. Network transfers check only the pair until commit.
        if (local != null) return valid();
        return source.drive.networkLive() && target.drive.networkLive()
                && source.drive.canAccess(player) && target.drive.canAccess(player)
                && source.current() == source.captured && target.current() == target.captured
                && source.captured.getCount() == 1 && target.captured.getCount() == 1;
    }

    private boolean consolidate() {
        var restricted = new ArrayList<Bay>();
        var ordinary = new ArrayList<Bay>();
        var primal = new ArrayList<Bay>();
        for (var bay : captured) {
            if (bay.captured.getItem() instanceof MatterCellItem) {
                var spec = CellPartitionData.read(bay.captured);
                if (spec.isEmpty()) return false;
                (spec.get().restricted() ? restricted : ordinary).add(bay);
            } else if (bay.captured.getItem() instanceof PrimalCellItem) {
                if (local == null && !PrimalCells.view(bay.captured).readable()) return false;
                primal.add(bay);
            }
        }
        // Stable ordering retains the dimension, position and bay tie break from capture.
        restricted.sort(Comparator.comparingInt(bay -> CellPartitionData.read(bay.captured)
                .map(spec -> spec.allowed().size()).orElse(Integer.MAX_VALUE)));
        var journals = new ArrayList<PrimalCells.Journal>(primal.size());
        for (var bay : primal) journals.add(new PrimalCells.Journal(bay::current));
        try (var tx = Transaction.openRoot()) {
            for (int i = 0; i < restricted.size() && remaining(); i++) {
                Bay target = restricted.get(i);
                if (local == null && !ordinaryCellHasFreeSpace(target.captured)) continue;
                // Fill narrow partitions from unrestricted cells first, then from lower-priority partitions.
                boolean full = false;
                for (var source : ordinary) {
                    if (!remaining()) break;
                    if (moveOrdinary(source, target, tx)) {
                        full = true;
                        break;
                    }
                }
                if (!full) coalesce(restricted, i, tx);
            }
            for (int i = 0; i < ordinary.size() && remaining(); i++) {
                if (local != null || ordinaryCellHasFreeSpace(ordinary.get(i).captured)) coalesce(ordinary, i, tx);
            }
            coalescePrimal(primal, journals, tx);
            if (!valid() || (ordinaryMoved == 0L && primalMoved == 0L)) return false;
            tx.commit();
            return true;
        }
    }

    private boolean remaining() { return operations < MAX_NETWORK_CONSOLIDATION_OPS; }

    private void coalesce(List<Bay> cells, int index, TransactionContext tx) {
        for (int j = cells.size() - 1; j > index && remaining(); j--) {
            if (moveOrdinary(cells.get(j), cells.get(index), tx)) break;
        }
    }

    /** Returns true when the target is full and remaining sources can be skipped. */
    private boolean moveOrdinary(Bay source, Bay target, TransactionContext tx) {
        if (!crossDrive && source.drive != target.drive) return false;
        if (local == null && !ordinaryCellHasMatter(source.captured)) return false;
        operations++;
        long moved = MatterCellTransfers.move((ServerLevel) target.drive.getLevel(), source.captured, target.captured,
                source::current, target::current, () -> permitted(source, target), tx);
        if (moved <= 0L) return false;
        ordinaryMoved = Math.addExact(ordinaryMoved, moved);
        touched.add(source.drive);
        touched.add(target.drive);
        return local == null && !ordinaryCellHasFreeSpace(target.captured);
    }

    private void coalescePrimal(List<Bay> cells, List<PrimalCells.Journal> journals, TransactionContext tx) {
        for (int i = 0; i < cells.size() && remaining(); i++) {
            var target = cells.get(i);
            for (int j = cells.size() - 1; j > i && remaining(); j--) {
                var source = cells.get(j);
                if (!crossDrive && source.drive != target.drive) continue;
                if (local == null && PrimalCells.view(source.captured).amount() <= 0L) continue;
                operations++;
                long moved = PrimalCells.transfer(journals.get(j), journals.get(i), Long.MAX_VALUE, tx);
                if (moved > 0L) {
                    primalMoved = Math.addExact(primalMoved, moved);
                    touched.add(target.drive);
                    touched.add(source.drive);
                }
            }
        }
    }

    private static boolean ordinaryCellHasMatter(ItemStack stack) {
        if (!(stack.getItem() instanceof MatterCellItem item)) return false;
        var data = stack.get(MatterCellData.TYPE.get());
        if (data == null) return false;
        return data.resolve(item.capacity()).map(s -> !s.contents().isEmpty()).orElse(false);
    }

    private static boolean ordinaryCellHasFreeSpace(ItemStack stack) {
        if (!(stack.getItem() instanceof MatterCellItem item)) return false;
        var data = stack.get(MatterCellData.TYPE.get());
        if (data == null) return true;
        var resolved = data.resolve(item.capacity());
        if (resolved.isEmpty()) return false;
        long used = 0L;
        for (var row : resolved.get().contents()) {
            used += row.quantity();
            if (used >= item.capacity()) return false;
        }
        return used < item.capacity();
    }
}
