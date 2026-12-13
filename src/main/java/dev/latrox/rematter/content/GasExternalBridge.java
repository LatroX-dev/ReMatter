package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.SubstanceKey;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.transfer.access.ItemAccess;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jspecify.annotations.Nullable;

/**
 * Optional runtime hook populated by {@code MekanismCompat} when Mekanism is installed,
 * letting ReMatter Gas Pipes, Pipe Valves, Tanks, and Level Emitters interoperate with external
 * Mekanism chemical blocks without introducing any hard Mekanism class dependency into core Java.
 */
public final class GasExternalBridge {
    public record ExtractedGas(@Nullable SubstanceKey matterKey, @Nullable Identifier externalId, long amount) {
        public @Nullable Identifier filterId() {
            if (externalId != null) return externalId;
            return matterKey != null ? Identifier.tryParse(matterKey.id().toString()) : null;
        }
    }

    /** Read-only summary of an external chemical tank for telemetry displays like the Matter Monitor. */
    public record TankSummary(@Nullable Identifier chemicalId, long amount, long capacity, int tintColor) {}

    public interface Adapter {
        boolean hasExternalChemicalEndpoint(Level level, BlockPos pos, Direction side);

        /** Returns true iff {@code chemicalId} resolves in the active external chemical registry and is non-radioactive. */
        boolean isValidExternalChemical(Identifier chemicalId);

        /** Internal ReMatter units per 1 external chemical unit for mapped IDs, or 1 for unmapped external chemicals. */
        long unitsPerExternalChemical(Identifier chemicalId);

        /** Exact mapped external chemical ID for a known ReMatter substance ID, or {@code null} if unmapped. */
        @Nullable Identifier equivalentExternalId(Identifier matterId);

        /** Exact mapped ReMatter substance ID for a known external chemical ID, or {@code null} if unmapped. */
        @Nullable Identifier equivalentMatterId(Identifier externalId);

        /**
         * Measures external non-radioactive chemical stock normalized to internal ReMatter units ({@code u})
         * with overflow-safe saturating arithmetic, matching {@code filterId} via exact equivalence.
         */
        long measureExternalChemical(ServerLevel level, BlockPos pos, Direction side, @Nullable Identifier filterId);

        /**
         * Lists up to {@code maxCandidates} distinct extractable non-radioactive chemical candidates starting
         * from rotating {@code startSlotOffset}, probed against the real {@code maxAmount} budget (in internal u).
         */
        List<ExtractedGas> listExtractable(ServerLevel level, BlockPos pos, Direction side,
                                           long maxAmount, int startSlotOffset, int maxCandidates);

        long extractExternal(ServerLevel level, BlockPos pos, Direction side,
                             @Nullable SubstanceKey matterKey, @Nullable Identifier externalId,
                             long amount, TransactionContext tx);

        long insertExternal(ServerLevel level, BlockPos pos, Direction side,
                            @Nullable SubstanceKey matterKey, @Nullable Identifier externalId,
                            long amount, TransactionContext tx);

        /** True iff {@code stack} carries an external chemical item capability (e.g. Mekanism Chemical Tank). */
        default boolean isChemicalItem(ItemStack stack) { return false; }

        /** True iff {@code stack} currently stores a non-empty non-radioactive external chemical. */
        default boolean hasChemicalContents(ItemStack stack) { return false; }

        /** Lists all non-radioactive unmapped external chemical IDs available in the active external registry. */
        default List<Identifier> listExternalChemicals() { return List.of(); }

        /** Extracts the first non-empty non-radioactive chemical ID from a chemical container item, or null. */
        default @Nullable Identifier chemicalFromItem(ItemStack stack) { return null; }

        /** Read-only summary of the first non-empty (or first non-zero capacity) non-radioactive chemical tank at {@code pos}. */
        default @Nullable TankSummary readTankSummary(ServerLevel level, BlockPos pos, Direction side) {
            return readTankSummary(level, pos, side, -1);
        }

        /**
         * Read-only summary of a non-radioactive chemical tank at {@code pos}.
         * When {@code tankIndex < 0}, returns the first non-empty (or first non-zero capacity) tank;
         * otherwise inspects the exact 0-based tank index.
         */
        default @Nullable TankSummary readTankSummary(ServerLevel level, BlockPos pos, Direction side, int tankIndex) {
            return null;
        }

        /** Atomically drains non-radioactive external chemicals from {@code itemAccess} into {@code tank}. */
        default long drainChemicalItem(ItemAccess itemAccess, ChemicalTankBlockEntity tank, long maxRate, TransactionContext tx) {
            return 0L;
        }

        /** Atomically fills {@code itemAccess} from {@code tank}'s stored gas/chemical contents. */
        default long fillChemicalItem(ItemAccess itemAccess, ChemicalTankBlockEntity tank, long maxRate, TransactionContext tx) {
            return 0L;
        }
    }

    private static volatile @Nullable Adapter adapter;

    private GasExternalBridge() {}

    public static void install(@Nullable Adapter next) {
        adapter = next;
    }

    public static @Nullable Adapter get() {
        return adapter;
    }

    public static boolean hasExternalEndpoint(Level level, BlockPos pos, Direction side) {
        Adapter a = adapter;
        return a != null && a.hasExternalChemicalEndpoint(level, pos, side);
    }

    /** True iff an external chemical adapter is active and {@code id} resolves to a non-radioactive chemical. */
    public static boolean isValidExternalChemical(@Nullable Identifier id) {
        Adapter a = adapter;
        return id != null && a != null && a.isValidExternalChemical(id);
    }

    /** Internal ReMatter units per 1 external chemical unit for mapped IDs, or 1 when unmapped/no adapter. */
    public static long unitsPerExternalChemical(@Nullable Identifier id) {
        Adapter a = adapter;
        return (id == null || a == null) ? 1L : Math.max(1L, a.unitsPerExternalChemical(id));
    }

    /** Exact canonical equivalence between a ReMatter substance ID and its explicitly mapped external chemical ID. */
    public static boolean idsEquivalent(@Nullable Identifier a, @Nullable Identifier b) {
        if (a == null || b == null) return false;
        if (a.equals(b)) return true;
        Adapter ad = adapter;
        if (ad == null) return false;
        return Objects.equals(ad.equivalentExternalId(a), b) || Objects.equals(ad.equivalentMatterId(a), b);
    }

    /** Companion mapped ID (matter -> external or external -> matter) when explicitly mapped, else {@code null}. */
    public static @Nullable Identifier companionId(@Nullable Identifier id) {
        Adapter ad = adapter;
        if (id == null || ad == null) return null;
        Identifier ext = ad.equivalentExternalId(id);
        return ext != null ? ext : ad.equivalentMatterId(id);
    }

    public static boolean isChemicalItem(ItemStack stack) {
        Adapter a = adapter;
        return a != null && !stack.isEmpty() && a.isChemicalItem(stack);
    }

    public static boolean hasChemicalContents(ItemStack stack) {
        Adapter a = adapter;
        return a != null && !stack.isEmpty() && a.hasChemicalContents(stack);
    }

    public static List<Identifier> listExternalChemicals() {
        Adapter a = adapter;
        return a != null ? a.listExternalChemicals() : List.of();
    }

    public static @Nullable Identifier chemicalFromItem(ItemStack stack) {
        Adapter a = adapter;
        return a != null && !stack.isEmpty() ? a.chemicalFromItem(stack) : null;
    }

    public static @Nullable TankSummary readTankSummary(ServerLevel level, BlockPos pos, Direction side) {
        return readTankSummary(level, pos, side, -1);
    }

    public static @Nullable TankSummary readTankSummary(ServerLevel level, BlockPos pos, Direction side, int tankIndex) {
        Adapter a = adapter;
        return a != null ? a.readTankSummary(level, pos, side, tankIndex) : null;
    }

    public static long drainChemicalItem(ItemAccess itemAccess, ChemicalTankBlockEntity tank, long maxRate, TransactionContext tx) {
        Adapter a = adapter;
        return a != null ? a.drainChemicalItem(itemAccess, tank, maxRate, tx) : 0L;
    }

    public static long fillChemicalItem(ItemAccess itemAccess, ChemicalTankBlockEntity tank, long maxRate, TransactionContext tx) {
        Adapter a = adapter;
        return a != null ? a.fillChemicalItem(itemAccess, tank, maxRate, tx) : 0L;
    }

    /** Overflow-safe non-negative saturating addition (clamps negative operands to 0, saturates at Long.MAX_VALUE). */
    public static long saturatingAdd(long a, long b) {
        long ca = Math.max(0L, a);
        long cb = Math.max(0L, b);
        return ca > Long.MAX_VALUE - cb ? Long.MAX_VALUE : ca + cb;
    }

    /** Overflow-safe non-negative saturating multiplication (clamps negative operands to 0, saturates at Long.MAX_VALUE). */
    public static long saturatingMultiply(long a, long b) {
        if (a <= 0L || b <= 0L) return 0L;
        return a > Long.MAX_VALUE / b ? Long.MAX_VALUE : a * b;
    }
}
