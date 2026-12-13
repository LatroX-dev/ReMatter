package dev.latrox.rematter.research;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jspecify.annotations.Nullable;

/** Versioned server knowledge and operation journal. Reads never turn team knowledge into personal knowledge. */
public final class ResearchLedger {
    public static final int SCHEMA = 1;
    private static final int MAX_IDENTITIES = 65_536, MAX_ENTRIES = 32_768, MAX_OPERATIONS = 262_144;
    public enum Milestone { INDUSTRIAL_REACTOR, INDUSTRIAL_PREPARATOR }
    private final Map<ResearchIdentity, Knowledge> knowledge = new HashMap<>();
    private final Map<UUID, Set<String>> dimensions = new HashMap<>();
    private final Map<UUID, Set<Milestone>> milestones = new HashMap<>();
    private final Set<UUID> overrides = new HashSet<>();
    final Map<UUID, ResearchSessions.Session> sessions = new LinkedHashMap<>();
    final Map<UUID, ResearchSessions.RefundClaim> refunds = new LinkedHashMap<>();
    final Set<UUID> payments = new HashSet<>();
    final Map<UUID, CellChange> cellChanges = new LinkedHashMap<>();
    final Map<UUID, EnergyChange> energyChanges = new LinkedHashMap<>();
    final Map<UUID, ConversionClaims.Claim> conversions = new LinkedHashMap<>();
    final Map<UUID, ConversionClaims.OrdinaryCredit> ordinaryCredits = new LinkedHashMap<>();
    private Map<UUID, List<CellChange>> cellIndex;
    private Map<UUID, List<EnergyChange>> energyByMachineIndex;
    private Map<UUID, List<ConversionClaims.OrdinaryCredit>> creditByCellIndex;
    private Map<UUID, List<ConversionClaims.Claim>> claimsByMachineIndex;
    private Map<UUID, List<ConversionClaims.Claim>> openClaimsByMachineIndex;
    private Map<UUID, Map<UUID, Integer>> completedClaimsByMachineOwnerIndex;
    long authorityRevision;
    private boolean durable;
    private Runnable boundary = () -> {};
    private @Nullable JsonObject opaque;
    private boolean lockedCorrupt;
    private Runnable changed = () -> {};
    private final SnapshotJournal<JsonObject> journal = new SnapshotJournal<>() {
        @Override protected JsonObject createSnapshot() { return toJson(); }
        @Override protected void revertToSnapshot(JsonObject state) { restore(fromJson(state)); }
        @Override protected void onRootCommit(JsonObject state) { changed.run(); }
    };
    public ResearchLedger() {}
    static ResearchLedger lockedOpaque() {
        var ledger = new ResearchLedger();
        ledger.lockedCorrupt = true;
        return ledger;
    }
    public void onChanged(Runnable callback) { changed = java.util.Objects.requireNonNull(callback); }
    public boolean writable() { return opaque == null && !lockedCorrupt; }
    void requireWritable() { if (!writable()) throw new ResearchPersistenceException("Unknown or locked research save schema; state preserved"); }
    void invalidateConversionIndices() {
        claimsByMachineIndex = null;
        openClaimsByMachineIndex = null;
        completedClaimsByMachineOwnerIndex = null;
        creditByCellIndex = null;
    }
    void invalidateEnergyIndex() { energyByMachineIndex = null; }
    void updateSnapshots(TransactionContext tx) { requireWritable(); journal.updateSnapshots(tx); }
    void changed() { changed.run(); }
    void authority(Runnable boundary) { this.boundary = boundary; durable = true; }
    void persistBoundary() { authorityRevision = Math.incrementExact(authorityRevision); changed(); boundary.run(); }
    boolean needsCellRecord() { return durable; }
    public record CellChange(UUID cellId, UUID operation, long delta, ResearchIdentity identity) {
        public CellChange {
            java.util.Objects.requireNonNull(cellId); java.util.Objects.requireNonNull(operation); java.util.Objects.requireNonNull(identity);
            if (delta == 0 || delta < -256_000 || delta > 256_000) throw new IllegalArgumentException("Invalid research cell payment");
        }
    }
    public record EnergyChange(UUID machine, UUID operation, UUID owner, long energy) {
        public EnergyChange {
            java.util.Objects.requireNonNull(machine); java.util.Objects.requireNonNull(operation); java.util.Objects.requireNonNull(owner);
            if (energy < 1 || energy > 1_200_000) throw new IllegalArgumentException("Invalid research energy payment");
        }
    }
    public void recordEnergyChange(EnergyChange payment, TransactionContext tx) {
        updateSnapshots(tx); var previous = energyChanges.get(payment.operation());
        if (previous != null && !previous.equals(payment)) throw new IllegalStateException("Research energy payment identity/signature changed");
        if (previous == null && energyChanges.size() >= MAX_OPERATIONS) throw new ResearchPersistenceException("Energy authority journal full");
        if (energyChanges.putIfAbsent(payment.operation(), payment) == null) energyByMachineIndex = null;
    }
    public List<EnergyChange> energyChangesForMachine(UUID machine) {
        if (energyByMachineIndex == null) {
            var index = new HashMap<UUID, List<EnergyChange>>();
            for (var change : energyChanges.values()) index.computeIfAbsent(change.machine(), ignored -> new ArrayList<>()).add(change);
            index.replaceAll((id, changes) -> List.copyOf(changes));
            energyByMachineIndex = Map.copyOf(index);
        }
        return energyByMachineIndex.getOrDefault(machine, List.of());
    }
    public Map<UUID, Long> outstandingEnergy(UUID machine, Map<UUID, Long> settled) {
        var owed = new LinkedHashMap<UUID, Long>();
        for (var change : energyChangesForMachine(machine)) {
            long paid = settled.getOrDefault(change.operation(), 0L);
            if (paid < 0 || paid > change.energy()) throw new IllegalArgumentException("Invalid local research energy receipt");
            if (paid < change.energy()) owed.put(change.operation(), change.energy() - paid);
        }
        return Map.copyOf(owed);
    }
    public void recordCellChange(CellChange payment, TransactionContext tx) {
        updateSnapshots(tx);
        var previous = cellChanges.get(payment.operation());
        if (previous != null && !previous.equals(payment)) throw new IllegalStateException("Research payment identity/signature changed");
        if (previous == null && cellChanges.size() >= MAX_OPERATIONS) throw new ResearchPersistenceException("Cell authority journal full");
        if (cellChanges.putIfAbsent(payment.operation(), payment) == null) cellIndex = null;
    }
    List<ConversionClaims.OrdinaryCredit> creditsForCell(UUID cellId) {
        if (creditByCellIndex == null) {
            var index = new HashMap<UUID, List<ConversionClaims.OrdinaryCredit>>();
            for (var credit : ordinaryCredits.values()) index.computeIfAbsent(credit.cellId(), ignored -> new ArrayList<>()).add(credit);
            index.replaceAll((id, list) -> List.copyOf(list));
            creditByCellIndex = Map.copyOf(index);
        }
        return creditByCellIndex.getOrDefault(cellId, List.of());
    }
    private void ensureClaimIndices() {
        if (claimsByMachineIndex != null) return;
        var all = new HashMap<UUID, List<ConversionClaims.Claim>>();
        var open = new HashMap<UUID, List<ConversionClaims.Claim>>();
        var completed = new HashMap<UUID, Map<UUID, Integer>>();
        for (var claim : conversions.values()) {
            all.computeIfAbsent(claim.machine, ignored -> new ArrayList<>()).add(claim);
            if (claim.remaining > 0L) {
                open.computeIfAbsent(claim.machine, ignored -> new ArrayList<>()).add(claim);
            } else {
                completed.computeIfAbsent(claim.machine, ignored -> new HashMap<>())
                        .merge(claim.owner, 1, Integer::sum);
            }
        }
        all.replaceAll((id, list) -> List.copyOf(list));
        open.replaceAll((id, list) -> List.copyOf(list));
        completed.replaceAll((id, byOwner) -> Map.copyOf(byOwner));
        claimsByMachineIndex = Map.copyOf(all);
        openClaimsByMachineIndex = Map.copyOf(open);
        completedClaimsByMachineOwnerIndex = Map.copyOf(completed);
    }
    List<ConversionClaims.Claim> claimsForMachine(UUID machine) {
        ensureClaimIndices();
        return claimsByMachineIndex.getOrDefault(machine, List.of());
    }
    List<ConversionClaims.Claim> openClaimsForMachine(UUID machine) {
        ensureClaimIndices();
        return openClaimsByMachineIndex.getOrDefault(machine, List.of());
    }
    int completedClaimCount(UUID owner, UUID machine) {
        ensureClaimIndices();
        var byOwner = completedClaimsByMachineOwnerIndex.get(machine);
        return byOwner == null ? 0 : byOwner.getOrDefault(owner, 0);
    }
    public List<CellChange> changesForCell(UUID cellId) {
        if (cellIndex == null) {
            var index = new HashMap<UUID, List<CellChange>>();
            for (var change : cellChanges.values()) index.computeIfAbsent(change.cellId(), ignored -> new ArrayList<>()).add(change);
            index.replaceAll((id, changes) -> List.copyOf(changes)); cellIndex = Map.copyOf(index);
        }
        return cellIndex.getOrDefault(cellId, List.of());
    }
    private Knowledge mutable(ResearchIdentity id) {
        requireWritable();
        if (!knowledge.containsKey(id) && knowledge.size() >= MAX_IDENTITIES) throw new ResearchPersistenceException("Research identity limit");
        return knowledge.computeIfAbsent(id, ignored -> new Knowledge());
    }
    public Set<String> knownFamilies(ResearchContext context) {
        var result = new TreeSet<String>();
        for (var id : context.readable()) {
            var found = knowledge.get(id);
            if (found != null) found.families.forEach((family, path) -> { if (path != LearningPath.STARTING) result.add(family); });
        }
        return Set.copyOf(result);
    }
    public boolean knows(ResearchContext context, String family) {
        for (var id : context.readable()) {
            var found = knowledge.get(id);
            if (found != null) {
                var path = found.families.get(family);
                if (path != null && path != LearningPath.STARTING) return true;
            }
        }
        return false;
    }
    public Set<SubstanceKey> knownSubstances(ResearchContext context) {
        return knownSubstances(context, null);
    }
    public Set<SubstanceKey> knownSubstances(ResearchContext context, @Nullable ResearchCatalogue catalogue) {
        var result = new TreeSet<SubstanceKey>();
        for (var id : context.readable()) {
            var found = knowledge.get(id);
            if (found == null) continue;
            var excluded = legacyStartingOnlySubstances(found, catalogue);
            if (excluded.isEmpty()) result.addAll(found.substances);
            else for (var key : found.substances) if (!excluded.contains(key)) result.add(key);
        }
        return Set.copyOf(result);
    }
    private static Set<SubstanceKey> legacyStartingOnlySubstances(Knowledge found, @Nullable ResearchCatalogue catalogue) {
        if (catalogue == null || found.families.isEmpty()) return Set.of();
        boolean hasStarting = false;
        for (var path : found.families.values()) {
            if (path == LearningPath.STARTING) { hasStarting = true; break; }
        }
        if (!hasStarting) return Set.of();
        var startingSubs = new HashSet<SubstanceKey>();
        var nonStartingSubs = new HashSet<SubstanceKey>();
        for (var entry : found.families.entrySet()) {
            var fam = catalogue.family(entry.getKey()).orElse(null);
            if (fam == null) continue;
            if (entry.getValue() == LearningPath.STARTING) startingSubs.addAll(fam.substances());
            else nonStartingSubs.addAll(fam.substances());
        }
        startingSubs.removeAll(nonStartingSubs);
        startingSubs.removeAll(found.directSubstances);
        return startingSubs;
    }
    public int earnedFamilies(ResearchContext context) {
        var result = new HashSet<String>();
        for (var id : context.readable()) {
            var found = knowledge.get(id);
            if (found != null) found.families.forEach((family, path) -> { if (path.earned()) result.add(family); });
        }
        return result.size();
    }
    public @Nullable LearningPath path(ResearchContext context, String family) {
        for (var id : context.readable()) {
            var found = knowledge.get(id);
            if (found != null) {
                var p = found.families.get(family);
                if (p != null && p != LearningPath.STARTING) return p;
            }
        }
        return null;
    }
    /** Read-only capacity check across both personal and active team identities; never mutates the ledger. */
    public boolean canLearn(ResearchContext context, MaterialResearch family, LearningPath path) {
        return canLearn(context, family, path, null);
    }
    public boolean canLearn(ResearchContext context, MaterialResearch family, LearningPath path, @Nullable ResearchCatalogue catalogue) {
        if (!writable()) return false;
        var ownId = ResearchIdentity.player(context.owner());
        var own = knowledge.get(ownId);
        if (own != null && !fitsGrant(own, family, path)) return false;
        int neededIdentities = own == null ? 1 : 0;
        if (context.identity().kind() != ResearchIdentity.Kind.PLAYER) {
            var team = knowledge.get(context.identity());
            if (team != null && !fitsGrant(team, family, path)) return false;
            if (team == null) neededIdentities++;
        }
        return knowledge.size() + neededIdentities <= MAX_IDENTITIES;
    }
    /** Read-only substance-capacity check across both personal and active team identities; never mutates the ledger. */
    public boolean canLearnSubstances(ResearchContext context, Set<SubstanceKey> learned, @Nullable ResearchCatalogue catalogue) {
        if (!writable()) return false;
        if (learned.stream().anyMatch(key -> key.id().toString().equals("rematter:primal_matter"))) return false;
        var ownId = ResearchIdentity.player(context.owner());
        var own = knowledge.get(ownId);
        if (own != null && !fitsLearnedSubstances(own, learned, catalogue)) return false;
        int neededIdentities = own == null ? 1 : 0;
        if (context.identity().kind() != ResearchIdentity.Kind.PLAYER) {
            var team = knowledge.get(context.identity());
            if (team != null && !fitsLearnedSubstances(team, learned, catalogue)) return false;
            if (team == null) neededIdentities++;
        }
        return knowledge.size() + neededIdentities <= MAX_IDENTITIES;
    }
    public boolean learn(ResearchContext context, MaterialResearch family, LearningPath path) {
        return learn(context, family, path, null);
    }
    public boolean learn(ResearchContext context, MaterialResearch family, LearningPath path, @Nullable ResearchCatalogue catalogue) {
        requireWritable(); boolean newToView = !knows(context, family.id());
        var own = mutable(ResearchIdentity.player(context.owner()));
        var team = context.identity().kind() != ResearchIdentity.Kind.PLAYER ? mutable(context.identity()) : null;
        if (!fitsGrant(own, family, path) || (team != null && !fitsGrant(team, family, path))) {
            throw new ResearchPersistenceException("Knowledge entry limit");
        }
        grant(own, family, path, catalogue);
        if (team != null) grant(team, family, path, catalogue);
        changed(); return newToView;
    }
    private static boolean fitsGrant(Knowledge target, MaterialResearch family, LearningPath path) {
        if (path == LearningPath.STARTING) return true;
        int extraFamilies = target.families.containsKey(family.id()) ? 0 : 1;
        int extraSubs = 0;
        for (var k : family.substances()) if (!target.substances.contains(k)) extraSubs++;
        return target.families.size() + extraFamilies <= MAX_ENTRIES && target.substances.size() + extraSubs <= MAX_ENTRIES;
    }
    public void grant(ResearchIdentity identity, MaterialResearch family, LearningPath path) {
        grant(identity, family, path, null);
    }
    public void grant(ResearchIdentity identity, MaterialResearch family, LearningPath path, @Nullable ResearchCatalogue catalogue) {
        grant(mutable(identity), family, path, catalogue); changed();
    }
    private static void migrateLegacyDirectSubstances(Knowledge target, @Nullable ResearchCatalogue catalogue) {
        if (!target.legacyDirectMigrationPending) return;
        if (target.families.isEmpty()) {
            // Unambiguously family-free legacy substances were learned directly (e.g. direct Water decomposition).
            target.directSubstances.addAll(target.substances);
            target.legacyDirectMigrationPending = false;
            return;
        }
        if (catalogue == null) return;
        var coveredByFamilies = new HashSet<SubstanceKey>();
        for (var famId : target.families.keySet()) {
            catalogue.family(famId).ifPresent(f -> coveredByFamilies.addAll(f.substances()));
        }
        for (var key : target.substances) {
            if (!coveredByFamilies.contains(key)) target.directSubstances.add(key);
        }
        target.legacyDirectMigrationPending = false;
    }
    private static void grant(Knowledge target, MaterialResearch family, LearningPath path, @Nullable ResearchCatalogue catalogue) {
        if (path == LearningPath.STARTING) return;
        migrateLegacyDirectSubstances(target, catalogue);
        int extraFamilies = target.families.containsKey(family.id()) ? 0 : 1;
        int extraSubs = 0;
        for (var k : family.substances()) if (!target.substances.contains(k)) extraSubs++;
        if (target.families.size() + extraFamilies > MAX_ENTRIES || target.substances.size() + extraSubs > MAX_ENTRIES) {
            throw new ResearchPersistenceException("Knowledge entry limit");
        }
        var previous = target.families.get(family.id());
        if (previous == null || previous == LearningPath.STARTING || (!previous.earned() && path.earned())) {
            target.families.put(family.id(), path);
        }
        target.substances.addAll(family.substances());
    }
    private static boolean purgeLegacyStarting(Knowledge target, @Nullable ResearchCatalogue catalogue) {
        migrateLegacyDirectSubstances(target, catalogue);
        var excluded = legacyStartingOnlySubstances(target, catalogue);
        boolean hasStarting = false;
        for (var path : target.families.values()) {
            if (path == LearningPath.STARTING) { hasStarting = true; break; }
        }
        if (!hasStarting) return false;
        target.substances.removeAll(excluded);
        target.families.entrySet().removeIf(e -> e.getValue() == LearningPath.STARTING);
        return true;
    }
    public void learnSubstances(ResearchContext context, Set<SubstanceKey> learned) {
        learnSubstances(context, learned, null);
    }
    public void learnSubstances(ResearchContext context, Set<SubstanceKey> learned, @Nullable ResearchCatalogue catalogue) {
        requireWritable();
        if (learned.stream().anyMatch(key -> key.id().toString().equals("rematter:primal_matter"))) throw new IllegalArgumentException("Reserved resource");
        var own = mutable(ResearchIdentity.player(context.owner()));
        var team = context.identity().kind() != ResearchIdentity.Kind.PLAYER ? mutable(context.identity()) : null;
        if (!fitsLearnedSubstances(own, learned, catalogue) || (team != null && !fitsLearnedSubstances(team, learned, catalogue))) {
            throw new ResearchPersistenceException("Knowledge entry limit");
        }
        purgeLegacyStarting(own, catalogue);
        own.substances.addAll(learned);
        own.directSubstances.addAll(learned);
        if (team != null) {
            purgeLegacyStarting(team, catalogue);
            team.substances.addAll(learned);
            team.directSubstances.addAll(learned);
        }
        changed();
    }
    private static boolean fitsLearnedSubstances(Knowledge target, Set<SubstanceKey> learned, @Nullable ResearchCatalogue catalogue) {
        var nextDirect = new HashSet<>(target.directSubstances);
        if (target.legacyDirectMigrationPending) {
            if (target.families.isEmpty()) {
                nextDirect.addAll(target.substances);
            } else if (catalogue != null) {
                var covered = new HashSet<SubstanceKey>();
                for (var famId : target.families.keySet()) {
                    catalogue.family(famId).ifPresent(f -> covered.addAll(f.substances()));
                }
                for (var key : target.substances) {
                    if (!covered.contains(key)) nextDirect.add(key);
                }
            }
        }
        var excluded = legacyStartingOnlySubstances(target, catalogue);
        excluded = excluded.isEmpty() ? excluded : excluded.stream().filter(k -> !nextDirect.contains(k)).collect(java.util.stream.Collectors.toSet());
        var nextSubs = new HashSet<>(target.substances);
        nextSubs.removeAll(excluded);
        nextSubs.addAll(learned);
        nextDirect.addAll(learned);
        return nextSubs.size() <= MAX_ENTRIES && nextDirect.size() <= MAX_ENTRIES;
    }
    public boolean revoke(ResearchIdentity identity, String family) {
        return revoke(identity, family, null);
    }
    public boolean revoke(ResearchIdentity identity, String family, @Nullable ResearchCatalogue catalogue) {
        requireWritable(); var target = knowledge.get(identity);
        if (target != null) migrateLegacyDirectSubstances(target, catalogue);
        boolean removed = target != null && target.families.remove(family) != null;
        if (removed && catalogue != null) {
            purgeLegacyStarting(target, catalogue);
            var revokedFam = catalogue.family(family).orElse(null);
            if (revokedFam != null) {
                var stillCovered = new HashSet<SubstanceKey>();
                for (var entry : target.families.entrySet()) {
                    if (entry.getValue() == LearningPath.STARTING) continue;
                    catalogue.family(entry.getKey()).ifPresent(f -> stillCovered.addAll(f.substances()));
                }
                for (var key : revokedFam.substances()) {
                    if (!stillCovered.contains(key) && !target.directSubstances.contains(key)) target.substances.remove(key);
                }
            }
        }
        if (removed) changed(); return removed;
    }
    /** Explicit membership event contribution is one-way: personal -> team, never team -> personal. Returns false without mutating if entry limits would be exceeded. */
    public boolean contributePersonal(UUID player, ResearchIdentity team) {
        return contributePersonal(player, team, null);
    }
    public boolean contributePersonal(UUID player, ResearchIdentity team, @Nullable ResearchCatalogue catalogue) {
        if (team.kind() == ResearchIdentity.Kind.PLAYER) return true;
        requireWritable(); var own = knowledge.get(ResearchIdentity.player(player)); if (own == null) return true;
        var existingTarget = knowledge.get(team);
        var ownExcluded = legacyStartingOnlySubstances(own, catalogue);
        // Pre-validate projected post-purge + post-merge entry counts BEFORE mutating target.
        var projFamilies = new HashSet<String>();
        var projSubs = new HashSet<SubstanceKey>();
        var projDirect = new HashSet<SubstanceKey>();
        if (existingTarget != null) {
            var targetExcluded = legacyStartingOnlySubstances(existingTarget, catalogue);
            existingTarget.families.forEach((f, p) -> { if (p != LearningPath.STARTING) projFamilies.add(f); });
            existingTarget.substances.forEach(s -> { if (!targetExcluded.contains(s)) projSubs.add(s); });
            projDirect.addAll(existingTarget.directSubstances);
            if (existingTarget.legacyDirectMigrationPending) {
                if (existingTarget.families.isEmpty()) projDirect.addAll(existingTarget.substances);
                else if (catalogue != null) {
                    var cov = new HashSet<SubstanceKey>();
                    for (var f : existingTarget.families.keySet()) catalogue.family(f).ifPresent(fam -> cov.addAll(fam.substances()));
                    for (var s : existingTarget.substances) if (!cov.contains(s)) projDirect.add(s);
                }
            }
        }
        own.families.forEach((f, p) -> { if (p != LearningPath.STARTING) projFamilies.add(f); });
        own.substances.forEach(s -> { if (!ownExcluded.contains(s)) projSubs.add(s); });
        own.directSubstances.forEach(s -> { if (!ownExcluded.contains(s)) projDirect.add(s); });
        if (own.legacyDirectMigrationPending) {
            if (own.families.isEmpty()) own.substances.forEach(s -> { if (!ownExcluded.contains(s)) projDirect.add(s); });
            else if (catalogue != null) {
                var cov = new HashSet<SubstanceKey>();
                for (var f : own.families.keySet()) catalogue.family(f).ifPresent(fam -> cov.addAll(fam.substances()));
                for (var s : own.substances) if (!cov.contains(s) && !ownExcluded.contains(s)) projDirect.add(s);
            }
        }
        if (existingTarget == null && knowledge.size() >= MAX_IDENTITIES) {
            return false;
        }
        if (projFamilies.size() > MAX_ENTRIES || projSubs.size() > MAX_ENTRIES || projDirect.size() > MAX_ENTRIES) {
            return false;
        }
        var target = mutable(team);
        migrateLegacyDirectSubstances(own, catalogue);
        boolean updated = purgeLegacyStarting(target, catalogue);
        for (var key : own.substances) {
            if (!ownExcluded.contains(key) && target.substances.add(key)) updated = true;
        }
        for (var key : own.directSubstances) {
            if (!ownExcluded.contains(key) && target.directSubstances.add(key)) updated = true;
        }
        for (var entry : own.families.entrySet()) {
            if (entry.getValue() == LearningPath.STARTING) continue;
            var previous = target.families.get(entry.getKey());
            if (previous == null || previous == LearningPath.STARTING || (!previous.earned() && entry.getValue().earned())) { target.families.put(entry.getKey(), entry.getValue()); updated = true; }
        }
        if (updated) changed();
        return true;
    }
    public boolean visit(UUID owner, String dimension) {
        requireWritable(); SubstanceId.parse(dimension);
        var existing = dimensions.get(owner);
        if (existing == null) {
            if (dimensions.size() >= MAX_IDENTITIES) return false;
            var created = new HashSet<String>();
            created.add(dimension);
            dimensions.put(owner, created);
            changed();
            return true;
        }
        if (existing.contains(dimension) || existing.size() >= MAX_ENTRIES) return false;
        existing.add(dimension);
        changed();
        return true;
    }
    public Set<String> visited(UUID owner) { return Set.copyOf(dimensions.getOrDefault(owner, Set.of())); }
    public boolean milestone(UUID owner, Milestone milestone) {
        requireWritable();
        var existing = milestones.get(owner);
        if (existing == null) {
            if (milestones.size() >= MAX_IDENTITIES) return false;
            var created = new HashSet<Milestone>();
            created.add(milestone);
            milestones.put(owner, created);
            changed();
            return true;
        }
        if (existing.add(milestone)) { changed(); return true; }
        return false;
    }
    public boolean hasMilestone(UUID owner, Milestone milestone) { return milestones.getOrDefault(owner, Set.of()).contains(milestone); }
    public boolean overrideDiscovery(UUID owner, boolean allow) {
        requireWritable();
        if (allow) {
            if (overrides.contains(owner) || overrides.size() >= MAX_IDENTITIES) return false;
            overrides.add(owner);
            changed();
            return true;
        }
        if (overrides.remove(owner)) { changed(); return true; }
        return false;
    }
    public boolean hasDiscoveryOverride(UUID owner) { return overrides.contains(owner); }
    public boolean discoveryAllowed(ResearchContext context, int minimumKnown) {
        return overrides.contains(context.owner()) || earnedFamilies(context) >= minimumKnown
                && hasMilestone(context.owner(), Milestone.INDUSTRIAL_REACTOR)
                && hasMilestone(context.owner(), Milestone.INDUSTRIAL_PREPARATOR);
    }
    boolean hasPayment(UUID id) { return payments.contains(id); }
    void addPayment(UUID id) {
        if (!payments.contains(id) && payments.size() >= MAX_OPERATIONS) throw new ResearchPersistenceException("Research payment journal is full");
        payments.add(id);
    }
    public JsonObject toJson() {
        if (opaque != null) return opaque.deepCopy();
        var root = new JsonObject(); root.addProperty("schema", SCHEMA);
        var owners = new JsonObject();
        new TreeMap<>(knowledge.entrySet().stream().collect(java.util.stream.Collectors.toMap(e -> e.getKey().key(), Map.Entry::getValue)))
                .forEach((id, value) -> {
                    var obj = new JsonObject(); var families = new JsonObject();
                    new TreeMap<>(value.families).forEach((family, path) -> families.addProperty(family, path.name()));
                    obj.add("families", families); var keys = new JsonArray();
                    new TreeSet<>(value.substances).forEach(key -> keys.add(key.id() + "|" + key.phase().name()));
                    obj.add("substances", keys);
                    if (!value.legacyDirectMigrationPending) {
                        var direct = new JsonArray();
                        new TreeSet<>(value.directSubstances).forEach(key -> direct.add(key.id() + "|" + key.phase().name()));
                        obj.add("direct_substances", direct);
                    }
                    owners.add(id, obj);
                });
        root.addProperty("authority_revision", authorityRevision);
        var conversionArray = new JsonArray(); conversions.values().forEach(claim -> conversionArray.add(claim.toJson())); root.add("conversions", conversionArray);
        var outputArray = new JsonArray(); ordinaryCredits.values().forEach(credit -> {
            var obj = new JsonObject(); obj.addProperty("cell", credit.cellId().toString()); obj.addProperty("operation", credit.operation().toString()); obj.addProperty("claim", credit.claim().toString()); obj.addProperty("owner", credit.owner().toString());
            obj.addProperty("target", credit.target().id().toString()); obj.addProperty("phase", credit.target().phase().name()); obj.addProperty("amount", credit.amount()); outputArray.add(obj);
        }); root.add("ordinary_credits", outputArray);
        var cells = new JsonArray();
        cellChanges.values().forEach(change -> {
            var obj = new JsonObject(); obj.addProperty("cell", change.cellId().toString()); obj.addProperty("operation", change.operation().toString());
            obj.addProperty("delta", change.delta()); obj.addProperty("identity", change.identity().key()); cells.add(obj);
        });
        root.add("cell_changes", cells);
        var energy = new JsonArray();
        energyChanges.values().forEach(change -> {
            var obj = new JsonObject(); obj.addProperty("machine", change.machine().toString()); obj.addProperty("operation", change.operation().toString());
            obj.addProperty("owner", change.owner().toString()); obj.addProperty("energy", change.energy()); energy.add(obj);
        }); root.add("energy_changes", energy);
        root.add("knowledge", owners); var visits = new JsonObject();
        dimensions.forEach((owner, ids) -> visits.add(owner.toString(), strings(new TreeSet<>(ids)))); root.add("dimensions", visits);
        var built = new JsonObject(); milestones.forEach((owner, ids) -> built.add(owner.toString(), strings(ids.stream().map(Enum::name).sorted().toList()))); root.add("milestones", built);
        root.add("overrides", strings(overrides.stream().map(UUID::toString).sorted().toList()));
        root.add("payments", strings(payments.stream().map(UUID::toString).sorted().toList()));
        var runs = new JsonArray(); sessions.values().forEach(session -> runs.add(session.toJson())); root.add("sessions", runs);
        var claims = new JsonArray(); refunds.values().forEach(claim -> claims.add(claim.toJson())); root.add("refunds", claims);
        return root;
    }
    private static JsonArray strings(Iterable<String> values) { var array = new JsonArray(); values.forEach(array::add); return array; }
    public static ResearchLedger fromJson(JsonObject root) {
        var result = new ResearchLedger();
        if (!root.has("schema") || root.get("schema").getAsInt() != SCHEMA) { result.opaque = root.deepCopy(); return result; }
        result.authorityRevision = root.get("authority_revision").getAsLong();
        if (result.authorityRevision < 0) throw new IllegalArgumentException("Invalid authority revision");
        bound(root.getAsJsonArray("conversions").size(), MAX_IDENTITIES);
        root.getAsJsonArray("conversions").forEach(e -> { var claim = ConversionClaims.Claim.fromJson(e.getAsJsonObject()); if (result.conversions.putIfAbsent(claim.id, claim) != null) throw new IllegalArgumentException("Duplicate conversion claim"); });
        bound(root.getAsJsonArray("ordinary_credits").size(), MAX_OPERATIONS);
        root.getAsJsonArray("ordinary_credits").forEach(e -> {
            var obj = e.getAsJsonObject(); var credit = new ConversionClaims.OrdinaryCredit(UUID.fromString(obj.get("cell").getAsString()), UUID.fromString(obj.get("operation").getAsString()), UUID.fromString(obj.get("claim").getAsString()), UUID.fromString(obj.get("owner").getAsString()), SubstanceKey.of(obj.get("target").getAsString(), Phase.valueOf(obj.get("phase").getAsString())), obj.get("amount").getAsLong());
            if (result.ordinaryCredits.putIfAbsent(credit.operation(), credit) != null) throw new IllegalArgumentException("Duplicate ordinary output credit");
        });
        bound(root.getAsJsonArray("cell_changes").size(), MAX_OPERATIONS);
        root.getAsJsonArray("cell_changes").forEach(e -> {
            var obj = e.getAsJsonObject(); var change = new CellChange(UUID.fromString(obj.get("cell").getAsString()), UUID.fromString(obj.get("operation").getAsString()), obj.get("delta").getAsLong(), ResearchIdentity.parse(obj.get("identity").getAsString()));
            if (result.cellChanges.putIfAbsent(change.operation(), change) != null) throw new IllegalArgumentException("Duplicate authority payment");
        });
        bound(root.getAsJsonArray("energy_changes").size(), MAX_OPERATIONS);
        root.getAsJsonArray("energy_changes").forEach(e -> {
            var obj = e.getAsJsonObject(); var change = new EnergyChange(UUID.fromString(obj.get("machine").getAsString()), UUID.fromString(obj.get("operation").getAsString()), UUID.fromString(obj.get("owner").getAsString()), obj.get("energy").getAsLong());
            if (result.energyChanges.putIfAbsent(change.operation(), change) != null) throw new IllegalArgumentException("Duplicate energy authority payment");
        });
        var owners = root.getAsJsonObject("knowledge"); bound(owners.size(), MAX_IDENTITIES);
        owners.entrySet().forEach(entry -> {
            var key = ResearchIdentity.parse(entry.getKey()); var obj = entry.getValue().getAsJsonObject(); var value = new Knowledge();
            var learned = obj.getAsJsonObject("families"); bound(learned.size(), MAX_ENTRIES);
            learned.entrySet().forEach(e -> { SubstanceId.parse(e.getKey()); value.families.put(e.getKey(), LearningPath.valueOf(e.getValue().getAsString())); });
            var substances = obj.getAsJsonArray("substances"); bound(substances.size(), MAX_ENTRIES);
            substances.forEach(e -> { var parts = e.getAsString().split("\\|", -1); if (parts.length != 2) throw new IllegalArgumentException("Invalid saved substance"); value.substances.add(SubstanceKey.of(parts[0], Phase.valueOf(parts[1]))); });
            if (obj.has("direct_substances")) {
                var direct = obj.getAsJsonArray("direct_substances"); bound(direct.size(), MAX_ENTRIES);
                direct.forEach(e -> { var parts = e.getAsString().split("\\|", -1); if (parts.length != 2) throw new IllegalArgumentException("Invalid saved direct substance"); value.directSubstances.add(SubstanceKey.of(parts[0], Phase.valueOf(parts[1]))); });
                value.legacyDirectMigrationPending = false;
            } else if (!value.substances.isEmpty()) {
                value.legacyDirectMigrationPending = true;
            }
            result.knowledge.put(key, value);
        });
        var visits = root.getAsJsonObject("dimensions"); bound(visits.size(), MAX_IDENTITIES);
        visits.entrySet().forEach(e -> { var set = new HashSet<String>(); bound(e.getValue().getAsJsonArray().size(), MAX_ENTRIES); e.getValue().getAsJsonArray().forEach(v -> { SubstanceId.parse(v.getAsString()); set.add(v.getAsString()); }); result.dimensions.put(UUID.fromString(e.getKey()), set); });
        var built = root.getAsJsonObject("milestones"); bound(built.size(), MAX_IDENTITIES);
        built.entrySet().forEach(e -> { var set = new HashSet<Milestone>(); e.getValue().getAsJsonArray().forEach(v -> set.add(Milestone.valueOf(v.getAsString()))); result.milestones.put(UUID.fromString(e.getKey()), set); });
        bound(root.getAsJsonArray("overrides").size(), MAX_IDENTITIES); root.getAsJsonArray("overrides").forEach(e -> result.overrides.add(UUID.fromString(e.getAsString())));
        bound(root.getAsJsonArray("payments").size(), MAX_OPERATIONS); root.getAsJsonArray("payments").forEach(e -> result.payments.add(UUID.fromString(e.getAsString())));
        bound(root.getAsJsonArray("sessions").size(), MAX_IDENTITIES); root.getAsJsonArray("sessions").forEach(e -> { var session = ResearchSessions.Session.fromJson(e.getAsJsonObject()); if (result.sessions.putIfAbsent(session.id, session) != null) throw new IllegalArgumentException("Duplicate research session"); });
        bound(root.getAsJsonArray("refunds").size(), MAX_IDENTITIES); root.getAsJsonArray("refunds").forEach(e -> { var claim = ResearchSessions.RefundClaim.fromJson(e.getAsJsonObject()); if (result.refunds.putIfAbsent(claim.id, claim) != null) throw new IllegalArgumentException("Duplicate refund claim"); });
        var creditsByClaim = new HashMap<UUID, long[]>();
        for (var credit : result.ordinaryCredits.values()) {
            var claim = result.conversions.get(credit.claim());
            if (claim == null) throw new IllegalArgumentException("Orphan ordinary output credit");
            if (!credit.owner().equals(claim.owner) || !credit.target().equals(claim.target)) throw new IllegalArgumentException("Output credit owner/target mismatch");
            var totals = creditsByClaim.computeIfAbsent(credit.claim(), ignored -> new long[2]);
            totals[0] = Math.addExact(totals[0], credit.amount());
            totals[1]++;
        }
        for (var claim : result.conversions.values()) {
            var totals = creditsByClaim.get(claim.id);
            long credited = totals == null ? 0L : totals[0];
            long count = totals == null ? 0L : totals[1];
            if (credited != claim.produced - claim.remaining || count != claim.sequence) throw new IllegalArgumentException("Output credit/claim balance mismatch");
        }
        ResearchSessions.validateLoaded(result);
        return result;
    }
    private static void bound(int value, int maximum) { if (value > maximum) throw new IllegalArgumentException("Research data exceeds supported limits"); }
    private void restore(ResearchLedger other) {
        knowledge.clear(); knowledge.putAll(other.knowledge); dimensions.clear(); dimensions.putAll(other.dimensions);
        milestones.clear(); milestones.putAll(other.milestones); overrides.clear(); overrides.addAll(other.overrides);
        sessions.clear(); sessions.putAll(other.sessions); refunds.clear(); refunds.putAll(other.refunds); payments.clear(); payments.addAll(other.payments);
        cellChanges.clear(); cellChanges.putAll(other.cellChanges); cellIndex = null;
        energyChanges.clear(); energyChanges.putAll(other.energyChanges); energyByMachineIndex = null;
        conversions.clear(); conversions.putAll(other.conversions);
        ordinaryCredits.clear(); ordinaryCredits.putAll(other.ordinaryCredits);
        creditByCellIndex = null; claimsByMachineIndex = null; openClaimsByMachineIndex = null; completedClaimsByMachineOwnerIndex = null;
        authorityRevision = other.authorityRevision; opaque = other.opaque; lockedCorrupt = other.lockedCorrupt;
    }
    private static final class Knowledge {
        final Map<String, LearningPath> families = new HashMap<>();
        final Set<SubstanceKey> substances = new HashSet<>();
        final Set<SubstanceKey> directSubstances = new HashSet<>();
        boolean legacyDirectMigrationPending;
    }
}
