package dev.latrox.rematter.content.planning;

import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.SynthesisRoutePlanner.FeedstockUse;
import dev.latrox.rematter.content.SynthesisRoutePlanner.ProcessStep;
import dev.latrox.rematter.content.TerminalBatchPlanner;
import java.math.BigInteger;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Exact arithmetic and per-step limits shared by inventory, decomposer and automated routes. */
final class RouteAccounting {
    private RouteAccounting() {}

    static boolean mergeStepBounded(LinkedHashMap<String, ProcessStep> map, ProcessStep step) {
        String key = step.machine().name() + ":" + step.choiceId();
        ProcessStep prev = map.get(key);
        if (prev == null) {
            if (step.batches() <= 0 || step.batches() > TerminalBatchPlanner.MAX_STEP_BATCHES) return false;
            map.put(key, step);
            return true;
        }
        long sumBatches = (long) prev.batches() + (long) step.batches();
        if (sumBatches > TerminalBatchPlanner.MAX_STEP_BATCHES) return false;
        map.put(key, new ProcessStep(
                prev.machine(), prev.choiceId(),
                (int) sumBatches,
                Math.addExact(prev.energy(), step.energy()),
                Math.addExact(prev.ticks(), step.ticks()),
                Math.max(prev.minField(), step.minField()),
                prev.catalyst().isEmpty() ? step.catalyst() : prev.catalyst(),
                prev.dimensionHint().isEmpty() ? step.dimensionHint() : prev.dimensionHint()));
        return true;
    }

    static void applyProduction(
            Map<SubstanceKey, Long> matter, int batches, Map<SubstanceKey, Long> remaining, Map<SubstanceKey, Long> surplus) {
        for (var m : matter.entrySet()) {
            long produced = Math.multiplyExact(m.getValue(), (long) batches);
            long req = remaining.getOrDefault(m.getKey(), 0L);
            long used = Math.min(req, produced);
            if (req > used) remaining.put(m.getKey(), req - used);
            else remaining.remove(m.getKey());
            long extra = produced - used;
            if (extra > 0L) surplus.merge(m.getKey(), extra, Math::addExact);
        }
    }

    static void creditOutputs(
            Map<SubstanceKey, Long> outputs, int batches, SubstanceKey target, long consumed, Map<SubstanceKey, Long> stock) {
        for (var out : outputs.entrySet()) {
            long produced = Math.multiplyExact(out.getValue(), (long) batches);
            long leftover = out.getKey().equals(target) ? Math.max(0L, produced - consumed) : produced;
            if (leftover > 0L) stock.merge(out.getKey(), leftover, Math::addExact);
        }
    }

    static BigInteger sumMatterExact(Map<SubstanceKey, Long> matter) {
        BigInteger sum = BigInteger.ZERO;
        for (long v : matter.values()) {
            if (v > 0L) sum = sum.add(BigInteger.valueOf(v));
        }
        return sum;
    }

    static int purityPercentExact(BigInteger useful, BigInteger totalRaw, int emptyDefault) {
        if (totalRaw.signum() <= 0) return emptyDefault;
        if (useful.signum() <= 0) return 0;
        BigInteger num = useful.multiply(BigInteger.valueOf(200L)).add(totalRaw);
        BigInteger den = totalRaw.shiftLeft(1);
        BigInteger pct = num.divide(den);
        if (pct.compareTo(BigInteger.valueOf(100L)) >= 0) return 100;
        return Math.max(0, pct.intValue());
    }

    static double purityDoubleExact(BigInteger useful, BigInteger totalMatter) {
        if (totalMatter.signum() <= 0 || useful.signum() <= 0) return 0.0;
        return Math.clamp(useful.doubleValue() * 100.0 / totalMatter.doubleValue(), 0.0, 100.0);
    }

    static long sumFeedEnergyExact(List<FeedstockUse> feeds) {
        long sum = 0L;
        for (var f : feeds) sum = Math.addExact(sum, f.energy());
        return sum;
    }

    static int sumFeedTicksExact(List<FeedstockUse> feeds) {
        int sum = 0;
        for (var f : feeds) sum = Math.addExact(sum, f.ticks());
        return sum;
    }

    static int sumFeedBatchesExact(List<FeedstockUse> feeds) {
        int sum = 0;
        for (var f : feeds) sum = Math.addExact(sum, f.batches());
        return sum;
    }

    static long ceilDiv(long a, long b) {
        return a <= 0L ? 0L : (a - 1L) / b + 1L;
    }

    static long ceilMultiple(long value, long unit) {
        return Math.multiplyExact(ceilDiv(value, unit), unit);
    }
}
