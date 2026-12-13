package dev.latrox.rematter.compat.mekanism;

import dev.latrox.rematter.chemistry.MatterStore;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.MatterStoreJournal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jspecify.annotations.Nullable;

/**
 * Transactional chemical bridge for a Matter storage block, backed by a single shared
 * {@link MatterStoreJournal} per physical Drive accessed through a weak supplier so cached
 * capability handlers never retain strong references to unloaded Drives or Worlds.
 */
final class ChemicalTransfers {
    private final Supplier<@Nullable MatterStoreJournal> journalSupplier;
    private final BooleanSupplier automationAllowed;
    private final Predicate<SubstanceKey> known;
    private final Predicate<ChemicalMappings.Mapping> exportable;
    private final List<ChemicalMappings.Mapping> mappings;

    /** Standalone constructor for unit tests (creates its own dedicated journal). */
    ChemicalTransfers(Supplier<? extends MatterStore> inventory, BooleanSupplier automationAllowed,
                      Predicate<SubstanceKey> known, Predicate<ChemicalMappings.Mapping> exportable,
                      Runnable committed, List<ChemicalMappings.Mapping> mappings) {
        MatterStoreJournal dedicated = new MatterStoreJournal(inventory, committed);
        this(() -> dedicated, automationAllowed, known, exportable, mappings);
    }

    /** Shared-journal constructor (accepts a weak-backed supplier to avoid Strong -> WeakHashMap key cycles). */
    ChemicalTransfers(Supplier<@Nullable MatterStoreJournal> journalSupplier, BooleanSupplier automationAllowed,
                      Predicate<SubstanceKey> known, Predicate<ChemicalMappings.Mapping> exportable,
                      List<ChemicalMappings.Mapping> mappings) {
        this.journalSupplier = Objects.requireNonNull(journalSupplier, "journalSupplier");
        this.automationAllowed = Objects.requireNonNull(automationAllowed, "automationAllowed");
        this.known = Objects.requireNonNull(known, "known");
        this.exportable = Objects.requireNonNull(exportable, "exportable");
        this.mappings = List.copyOf(mappings);
    }

    int size() {
        return mappings.size();
    }

    boolean isInTransaction() {
        MatterStoreJournal j = journalSupplier.get();
        return j != null && j.isInTransaction();
    }

    String chemicalId(int index) { return mapping(index).chemicalId(); }

    boolean isEnabled(int index) {
        var mapping = mapping(index);
        MatterStoreJournal j = journalSupplier.get();
        return j != null && automationAllowed.getAsBoolean() && j.currentInventory() != null && known.test(mapping.matter());
    }

    long amount(int index) {
        MatterStoreJournal j = journalSupplier.get();
        MatterStore store = j != null && isEnabled(index) && exportable.test(mapping(index)) ? j.currentInventory() : null;
        return store != null ? store.amount(mapping(index).matter()) / mapping(index).unitsPerChemical() : 0;
    }

    long capacity(int index) {
        MatterStoreJournal j = journalSupplier.get();
        MatterStore store = j != null && isEnabled(index) ? j.currentInventory() : null;
        if (store == null) return 0;
        var mapping = mapping(index);
        long finite = store.capacity() / mapping.unitsPerChemical();
        return store.voidsOverflow(mapping.matter()) ? Math.max(finite, Integer.MAX_VALUE) : finite;
    }

    boolean isValid(int index, String chemicalId) {
        return mapping(index).chemicalId().equals(chemicalId) && isEnabled(index);
    }

    int insert(int index, String chemicalId, int amount, TransactionContext transaction) {
        checkArguments(amount, transaction);
        if (!isValid(index, chemicalId) || amount == 0) return 0;
        MatterStoreJournal j = journalSupplier.get();
        if (j == null) return 0;
        MatterStore target = j.currentInventory();
        if (target == null) return 0;
        var mapping = mapping(index);
        int accepted;
        if (target.voidsOverflow(mapping.matter())) {
            accepted = amount;
        } else {
            long availableSpace = 0L;
            var members = target.members();
            for (int i = 0; i < members.size(); i++) {
                var member = members.get(i);
                if (target.canDepositMember(i, mapping.matter()) && member.hasTypeSpace(Map.of(), Map.of(mapping.matter(), 1L))) {
                    long free = Math.max(0L, member.freeSpace());
                    availableSpace = availableSpace > Long.MAX_VALUE - free ? Long.MAX_VALUE : availableSpace + free;
                }
            }
            accepted = (int) Math.min(amount, availableSpace / mapping.unitsPerChemical());
        }
        if (accepted == 0) return 0;
        long internal = Math.multiplyExact((long) accepted, mapping.unitsPerChemical());
        MatterStore live = j.prepareForMutation(transaction);
        if (live == null) return 0;
        return live.apply(Map.of(), Map.of(mapping.matter(), internal)) ? accepted : 0;
    }

    int extract(int index, String chemicalId, int amount, TransactionContext transaction) {
        checkArguments(amount, transaction);
        if (!isValid(index, chemicalId) || amount == 0 || !exportable.test(mapping(index))) return 0;
        MatterStoreJournal j = journalSupplier.get();
        if (j == null) return 0;
        MatterStore source = j.currentInventory();
        if (source == null) return 0;
        var mapping = mapping(index);
        int extracted = (int) Math.min(amount, source.amount(mapping.matter()) / mapping.unitsPerChemical());
        if (extracted == 0) return 0;
        long internal = Math.multiplyExact((long) extracted, mapping.unitsPerChemical());
        MatterStore live = j.prepareForMutation(transaction);
        if (live == null) return 0;
        return live.apply(Map.of(mapping.matter(), internal), Map.of()) ? extracted : 0;
    }

    private ChemicalMappings.Mapping mapping(int index) {
        return mappings.get(index);
    }

    private static void checkArguments(int amount, TransactionContext transaction) {
        if (amount < 0) throw new IllegalArgumentException("Chemical amount must be non-negative");
        Objects.requireNonNull(transaction, "transaction");
    }
}
