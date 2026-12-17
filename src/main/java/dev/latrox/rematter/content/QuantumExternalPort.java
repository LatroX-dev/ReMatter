package dev.latrox.rematter.content;

import dev.latrox.rematter.content.QuantumConnectorBlock.Mode;
import java.util.UUID;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.transfer.TransferPreconditions;
import net.neoforged.neoforge.transfer.energy.EnergyHandler;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jspecify.annotations.Nullable;

/** Mounted-side adapter for third-party generators that only push and machines that only pull. */
record QuantumExternalPort(QuantumConnectorBlockEntity link, Direction side, @Nullable UUID binding) implements EnergyHandler {
    static @Nullable EnergyHandler create(QuantumConnectorBlockEntity link, @Nullable Direction side) {
        return side != null && side == link.face().getOpposite() && link.mode() != Mode.BIDIRECTIONAL
                && link.live() ? new QuantumExternalPort(link, side, link.networkId()) : null;
    }

    private @Nullable QuantumNetwork connected() {
        if (!(link.getLevel() instanceof ServerLevel level) || !link.live() || side != link.face().getOpposite()
                || link.mode() == Mode.BIDIRECTIONAL || link.redstonePaused()) return null;
        var net = link.network();
        if (net == null || !net.id().equals(binding) || !net.online() || net.router.transferring()) return null;
        var pos = link.target();
        var chunk = CablePowerAccess.loaded(level, pos);
        if (chunk == null || chunk.getBlockEntity(pos) == null) return null;
        var block = chunk.getBlockState(pos).getBlock();
        // ReMatter devices use the router's owner-aware handlers and priority ordering exclusively.
        return block instanceof QuantumDeviceBlock || CablePowerAccess.isReMatterEnergyEndpoint(block)
                || CablePowerAccess.isReMatterConduitOrAuxiliary(block) ? null : net;
    }

    @Override public long getAmountAsLong() {
        var net = connected();
        return net == null ? 0 : net.buffer.getAmountAsLong();
    }

    @Override public long getCapacityAsLong() {
        return connected() == null ? 0 : QuantumControllerBlockEntity.CAPACITY;
    }

    @Override public int insert(int amount, TransactionContext tx) { return transfer(amount, true, tx); }
    @Override public int extract(int amount, TransactionContext tx) { return transfer(amount, false, tx); }

    private int transfer(int amount, boolean input, TransactionContext tx) {
        TransferPreconditions.checkNonNegative(amount);
        var net = connected();
        if (net == null || link.mode() != (input ? Mode.INPUT : Mode.OUTPUT)) return 0;
        long tick = net.registry.time();
        int allowed = Math.min(amount, link.allowance(tick, input));
        int moved = net.transferPort(allowed, input, tx);
        link.flow.record(tick, input ? moved : -moved, tx);
        return moved;
    }
}
