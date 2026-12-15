package dev.latrox.rematter.content;

import java.util.List;
import net.neoforged.neoforge.transfer.energy.EnergyHandler;
import net.neoforged.neoforge.transfer.energy.EnergyHandlerUtil;
import net.neoforged.neoforge.transfer.transaction.Transaction;

/** Shares a rotating start and redistributes unused offers without exceeding the source budget. */
final class MachineEnergyDistribution {
    private int pushRoundRobin;

    private static int moveEnergy(EnergyHandler source, EnergyHandler sink, int offer) {
        if (offer <= 0) return 0;
        try (var tx = Transaction.openRoot()) {
            int moved = EnergyHandlerUtil.move(source, sink, offer, tx);
            if (moved > 0) tx.commit();
            return moved;
        }
    }

    void push(EnergyHandler source, List<EnergyHandler> sinks, long maxTotalOffer) {
        if (sinks.isEmpty() || maxTotalOffer <= 0L || source.getAmountAsLong() <= 0L) return;
        pushRoundRobin = distributeEnergyFairly(source, sinks, maxTotalOffer, pushRoundRobin);
    }

    static int distributeEnergyFairly(EnergyHandler source, List<EnergyHandler> sinks, long maxTotalOffer, int startCursor) {
        int n = sinks.size();
        if (n == 0 || maxTotalOffer <= 0L) return startCursor;
        long remaining = Math.min(maxTotalOffer, source.getAmountAsLong());
        if (remaining <= 0L) return startCursor;
        int start = Math.floorMod(startCursor, n);
        long baseShare = remaining / n;
        long extra = remaining % n;
        for (int i = 0; i < n; i++) {
            long offer = baseShare + (i < extra ? 1L : 0L);
            if (offer <= 0L) continue;
            int idx = (start + i) % n;
            while (offer > 0L) {
                int step = (int) Math.min(Integer.MAX_VALUE, offer);
                int moved = moveEnergy(source, sinks.get(idx), step);
                remaining -= moved;
                offer -= moved;
                if (moved < step) break;
            }
        }
        for (int i = 0; i < n && remaining > 0L; i++) {
            int idx = (start + i) % n;
            while (remaining > 0L) {
                int step = (int) Math.min(Integer.MAX_VALUE, remaining);
                int moved = moveEnergy(source, sinks.get(idx), step);
                remaining -= moved;
                if (moved < step) break;
            }
        }
        return startCursor + 1;
    }
}
