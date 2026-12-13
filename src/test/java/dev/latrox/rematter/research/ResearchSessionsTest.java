package dev.latrox.rematter.research;

import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.junit.jupiter.api.Test;
import static dev.latrox.rematter.research.ResearchLedgerTest.*;
import static org.junit.jupiter.api.Assertions.*;

class ResearchSessionsTest {
    private final ResearchContext context = ResearchContext.personal(OWNER);
    private final MaterialResearch sand = family("sand", DiscoveryTier.I, "");
    private final MaterialResearch quartz = family("quartz", DiscoveryTier.I, "");
    private ResearchLedger enabled() { var ledger = new ResearchLedger(); ledger.overrideDiscovery(OWNER, true); return ledger; }
    private ResearchSessions engine(ResearchLedger ledger, MaterialResearch... families) { return new ResearchSessions(ledger, new ResearchCatalogue(List.of(families)), 32, new Random(7)); }
    private static final class Pay implements ResearchSessions.Payment, ResearchSessions.EnergyDebit {
        long primal, energy, tickEnergy; int calls;
        @Override public boolean debit(UUID op, long primal, long energy, TransactionContext tx) { this.primal += primal; this.energy += energy; calls++; return true; }
        @Override public boolean debit(long energy, TransactionContext tx) { this.tickEnergy += energy; return true; }
        long totalEnergy() { return energy + tickEnergy; }
    }
    private ResearchSessions.Result tick(ResearchSessions engine, UUID id, long tick, ResearchSessions.Payment payment) {
        ResearchSessions.EnergyDebit tickDebit = payment instanceof ResearchSessions.EnergyDebit debit ? debit : (due, tx) -> true;
        return engine.advance(context, id, tick, true, true, DiscoveryTier.STEP_ENERGY, DiscoveryTier.STEP_TICKS, payment, tickDebit);
    }
    @Test void discoveryIsPaidInFourStepsAndCannotRunFasterThroughAnotherMachine() {
        var ledger = enabled(); var engine = engine(ledger, sand, quartz); var payment = new Pay();
        var id = engine.beginDiscovery(context, DiscoveryTier.I, true, 600_000).orElseThrow().id();
        assertEquals(ResearchSessions.Result.PAID, tick(engine, id, 0, payment));
        assertEquals(ResearchSessions.Result.WAITING, tick(engine, id, 0, payment));
        assertEquals(1, engine.session(context, id).orElseThrow().elapsedTicks());
        for (int i = 1; i < 5_999; i++) tick(engine, id, i, payment);
        assertTrue(ledger.knownFamilies(context).isEmpty());
        assertEquals(ResearchSessions.Result.LEARNED, tick(engine, id, 5_999, payment));
        assertEquals(1, ledger.knownFamilies(context).size()); assertTrue(ledger.knownFamilies(context).contains(engine.session(context, id).orElseThrow().resultFamily())); assertEquals(Set.of(SILICA), ledger.knownSubstances(context));
        assertEquals(16_000, payment.primal); assertEquals(1_600, payment.energy); assertEquals(2_400_000, payment.totalEnergy()); assertEquals(4, payment.calls);
        var second = engine.beginDiscovery(context, DiscoveryTier.I, true, 600_000).orElseThrow();
        assertNotEquals(id, second.id()); assertEquals(1, second.candidates());
    }
    @Test void perTickResearchEnergyPausesWhenPowerDropsAndSurvivesReload() {
        var ledger = enabled(); var engine = engine(ledger, sand);
        var id = engine.beginDiscovery(context, DiscoveryTier.I, true, 600_000).orElseThrow().id();
        long[] buffer = {32_000L}; long[] paidTotal = {0L};
        ResearchSessions.Payment pay = (op, primal, fe, tx) -> {
            if (buffer[0] < fe) return false;
            buffer[0] -= fe; paidTotal[0] += fe; return true;
        };
        ResearchSessions.EnergyDebit tickDebit = (fe, tx) -> {
            if (buffer[0] < fe) return false;
            buffer[0] -= fe; paidTotal[0] += fe; return true;
        };
        for (int t = 0; t < 80; t++) {
            var res = engine.advance(context, id, t, true, true, 600_000, 1_500, pay, tickDebit);
            assertEquals(t == 0 ? ResearchSessions.Result.PAID : ResearchSessions.Result.WORKING, res);
        }
        assertEquals(0L, buffer[0]);
        assertEquals(32_000L, paidTotal[0]);
        assertEquals(ResearchSessions.Result.WAITING, engine.advance(context, id, 80, true, true, 600_000, 1_500, pay, tickDebit));
        var json = ledger.toJson();
        assertEquals(32_000L, json.getAsJsonArray("sessions").get(0).getAsJsonObject().get("energy_paid").getAsLong());
        var reloaded = ResearchLedger.fromJson(json);
        var resumed = engine(reloaded, sand);
        for (int t = 80; t < 6_000; t++) {
            if (buffer[0] < 400) buffer[0] = 32_000L;
            var res = resumed.advance(context, id, t, true, true, 600_000, 1_500, pay, tickDebit);
            if (t == 5_999) assertEquals(ResearchSessions.Result.LEARNED, res);
            else assertTrue(res == ResearchSessions.Result.PAID || res == ResearchSessions.Result.WORKING);
        }
        assertEquals(2_400_000L, paidTotal[0]);
        // Legacy session JSON without energy_paid paid the full step FE upfront, so restore energyPerStep without double charging.
        json.getAsJsonArray("sessions").get(0).getAsJsonObject().remove("energy_paid");
        var legacy = ResearchLedger.fromJson(json);
        assertEquals(600_000L, legacy.toJson().getAsJsonArray("sessions").get(0).getAsJsonObject().get("energy_paid").getAsLong());
    }
    @Test void cancellationReloadAndDifferentMachineResumeSameHiddenOrder() {
        var ledger = enabled(); var engine = engine(ledger, sand, quartz);
        var id = engine.beginDiscovery(context, DiscoveryTier.I, true, 600_000).orElseThrow().id();
        assertEquals("", engine.session(context, id).orElseThrow().resultFamily());
        tick(engine, id, 1, new Pay()); engine.pause(context, id);
        var before = ledger.toJson().getAsJsonArray("sessions").get(0).getAsJsonObject().get("order").deepCopy();
        var loaded = ResearchLedger.fromJson(ledger.toJson());
        var resumed = new ResearchSessions(loaded, new ResearchCatalogue(List.of(sand, quartz)), 32, new Random(999));
        assertEquals(id, resumed.beginDiscovery(context, DiscoveryTier.I, true, 600_000).orElseThrow().id());
        assertEquals(before, loaded.toJson().getAsJsonArray("sessions").get(0).getAsJsonObject().get("order"));
        assertEquals(1, resumed.session(context, id).orElseThrow().paidSteps());
        assertFalse(resumed.session(ResearchContext.personal(UUID.randomUUID()), id).isPresent());
    }
    @Test void analysisOfPlannedCandidateUsesNextUnknownWithoutAnotherRoll() {
        var ledger = enabled(); var engine = engine(ledger, sand, quartz); var pay = new Pay();
        var id = engine.beginDiscovery(context, DiscoveryTier.I, true, 600_000).orElseThrow().id();
        String planned = ledger.toJson().getAsJsonArray("sessions").get(0).getAsJsonObject().getAsJsonArray("order").get(0).getAsString();
        var first = planned.equals(sand.id()) ? sand : quartz; var other = first == sand ? quartz : sand;
        tick(engine, id, 0, pay); ledger.learn(context, first, LearningPath.ANALYSIS);
        for (int i = 1; i < 6_000; i++) tick(engine, id, i, pay);
        assertEquals(LearningPath.DISCOVERY, ledger.path(context, other.id())); assertEquals(16_000, pay.primal);
        assertEquals(ResearchSessions.State.COMPLETE, engine.session(context, id).orElseThrow().state());
    }
    @Test void exhaustedPoolStopsDebitsAndCreatesExactlyOneCapacityAwareRefund() {
        var ledger = enabled(); var engine = engine(ledger, sand); var pay = new Pay();
        var id = engine.beginDiscovery(context, DiscoveryTier.I, true, 600_000).orElseThrow().id(); tick(engine, id, 0, pay);
        ledger.learn(context, sand, LearningPath.ANALYSIS);
        assertEquals(ResearchSessions.Result.REFUND_DUE, tick(engine, id, 1, pay));
        assertEquals(ResearchSessions.Result.UNAVAILABLE, tick(engine, id, 2, pay)); assertEquals(1, pay.calls);
        var claims = engine.refundClaims(context); assertEquals(1, claims.size());
        assertEquals(0, engine.claimRefund(context, claims.getFirst(), 4_000, (op, amount, tx) -> 0));
        assertEquals(1_000, engine.claimRefund(context, claims.getFirst(), 1_000, (op, amount, tx) -> amount));
        assertEquals(3_000, engine.refundDue(context));
        var loaded = ResearchLedger.fromJson(ledger.toJson()); var resumed = engine(loaded, sand);
        assertEquals(3_000, resumed.claimRefund(context, claims.getFirst(), 9_000, (op, amount, tx) -> amount));
        assertEquals(0, resumed.claimRefund(context, claims.getFirst(), 9_000, (op, amount, tx) -> fail("Paid claim must not replay")));
        assertEquals(0, resumed.refundDue(context)); assertTrue(resumed.beginDiscovery(context, DiscoveryTier.I, true, 600_000).isEmpty());
    }
    @Test void missingOrChangedDefinitionsPauseWithoutRefundOrReroll() {
        var ledger = enabled(); var engine = engine(ledger, sand, quartz);
        var id = engine.beginDiscovery(context, DiscoveryTier.I, true, 600_000).orElseThrow().id(); tick(engine, id, 0, new Pay());
        var changed = engine(ledger, sand);
        assertEquals(ResearchSessions.Result.PAUSED, tick(changed, id, 1, (op, primal, energy, tx) -> fail("Must not debit changed definition")));
        assertEquals(ResearchSessions.State.DEFINITION_CHANGED, changed.session(context, id).orElseThrow().state());
        assertEquals(0, changed.refundDue(context)); assertEquals(id, changed.beginDiscovery(context, DiscoveryTier.I, true, 600_000).orElseThrow().id());
    }
    @Test void dimensionsAreOwnerProofAndTierCannotMixCandidates() {
        var ledger = enabled(); var end = family("end_stone", DiscoveryTier.III, "minecraft:the_end"); var engine = engine(ledger, sand, end);
        assertTrue(engine.beginDiscovery(context, DiscoveryTier.III, true, 600_000).isEmpty());
        ledger.visit(UUID.randomUUID(), "minecraft:the_end"); assertEquals(0, engine.available(context, DiscoveryTier.III));
        ledger.visit(OWNER, "minecraft:the_end");
        var view = engine.beginDiscovery(context, DiscoveryTier.III, true, 600_000).orElseThrow(); assertEquals(16, view.totalSteps()); assertEquals(1, view.candidates());
        var order = ledger.toJson().getAsJsonArray("sessions").get(0).getAsJsonObject().getAsJsonArray("order"); assertEquals(List.of(end.id()), order.asList().stream().map(e -> e.getAsString()).toList());
    }
    @Test void derivedFamilyDoesNotTeachUnknownConstituentsOrOtherEquivalentFamily() {
        var ledger = new ResearchLedger(); var engine = engine(ledger, sand, quartz);
        assertTrue(engine.beginDerive(context, sand.id(), true, 256_000, 1_800).isEmpty());
        ledger.learnSubstances(context, Set.of(SILICA));
        var id = engine.beginDerive(context, sand.id(), true, 256_000, 1_800).orElseThrow().id();
        long[] paid = {0L};
        for (int i = 0; i < 1_800; i++) engine.advance(context, id, i, false, true, 256_000, 1_800,
                (op, primal, energy, tx) -> { paid[0] += energy; return true; },
                (energy, tx) -> { paid[0] += energy; return true; });
        assertEquals(256_000L, paid[0]);
        assertTrue(ledger.knows(context, sand.id())); assertFalse(ledger.knows(context, quartz.id())); assertEquals(Set.of(SILICA), ledger.knownSubstances(context));
    }
    @Test void startingKnowledgeSuppliesDeriveConstituentsWithoutBecomingEarnedProgress() {
        var start = starting(sand); var ledger = new ResearchLedger(); var engine = engine(ledger, start, quartz);
        assertFalse(engine.canDerive(context, start)); assertTrue(engine.canDerive(context, quartz));
        assertTrue(engine.beginDerive(context, start.id(), true, 256_000, 1_800).isEmpty());
        assertEquals(1, engine.available(context, DiscoveryTier.I));
        assertTrue(engine.beginDiscovery(context, DiscoveryTier.I, true, 600_000).isEmpty());
        assertTrue(ledger.knownFamilies(context).isEmpty()); assertTrue(ledger.knownSubstances(context).isEmpty()); assertEquals(0, ledger.earnedFamilies(context));
        var id = engine.beginDerive(context, quartz.id(), true, 256_000, 1_800).orElseThrow().id();
        for (int i = 0; i < 1_800; i++) engine.advance(context, id, i, false, true, 256_000, 1_800,
                (op, primal, energy, tx) -> true, (energy, tx) -> true);
        assertEquals(quartz.id(), engine.session(context, id).orElseThrow().resultFamily());
        assertEquals(Set.of(quartz.id()), ledger.knownFamilies(context)); assertEquals(1, ledger.earnedFamilies(context));
        assertFalse(engine.canDerive(context, quartz)); assertEquals(0, engine.available(context, DiscoveryTier.I));
    }
    @Test void discoveryNeverRollsStartingKnowledgeAndReplacesOnlyWithAnotherUnknownFamily() {
        var start = starting(sand); var glass = family("glass", DiscoveryTier.I, "");
        var ledger = enabled(); var engine = engine(ledger, start, quartz, glass); var pay = new Pay();
        assertEquals(2, engine.available(context, DiscoveryTier.I));
        var view = engine.beginDiscovery(context, DiscoveryTier.I, true, 600_000).orElseThrow(); assertEquals(2, view.candidates());
        var order = ledger.toJson().getAsJsonArray("sessions").get(0).getAsJsonObject().getAsJsonArray("order");
        assertEquals(Set.of(quartz.id(), glass.id()), order.asList().stream().map(e -> e.getAsString()).collect(java.util.stream.Collectors.toSet()));
        var planned = order.get(0).getAsString().equals(quartz.id()) ? quartz : glass; var replacement = planned == quartz ? glass : quartz;
        tick(engine, view.id(), 0, pay); ledger.learn(context, planned, LearningPath.ANALYSIS);
        assertEquals(1, engine.session(context, view.id()).orElseThrow().candidates());
        for (int i = 1; i < 6_000; i++) tick(engine, view.id(), i, pay);
        assertEquals(replacement.id(), engine.session(context, view.id()).orElseThrow().resultFamily());
        assertEquals(LearningPath.DISCOVERY, ledger.path(context, replacement.id())); assertFalse(ledger.knows(context, start.id()));
        assertEquals(2, ledger.earnedFamilies(context)); assertEquals(16_000, pay.primal);
        assertEquals(0, engine.available(context, DiscoveryTier.I)); assertTrue(engine.beginDiscovery(context, DiscoveryTier.I, true, 600_000).isEmpty());
        assertEquals(0, engine.refundDue(context));
    }
    private static MaterialResearch starting(MaterialResearch family) {
        return new MaterialResearch(family.id(), family.name(), family.items(), family.substances(), family.derive(), true,
                family.discoveryTier(), family.requiredDimension(), family.derivePrimal());
    }
    @Test void failedDebitOrDurableWriteRollsBackProgressAndKnowledge() {
        var ledger = enabled(); var engine = engine(ledger, sand); var id = engine.beginDiscovery(context, DiscoveryTier.I, true, 600_000).orElseThrow().id();
        var before = ledger.toJson(); assertEquals(ResearchSessions.Result.WAITING, tick(engine, id, 0, (op, primal, energy, tx) -> false)); assertEquals(before, ledger.toJson());
        ledger.authority(() -> { throw new IllegalStateException("Disk unavailable"); });
        assertThrows(IllegalStateException.class, () -> tick(engine, id, 0, (op, primal, energy, tx) -> {
            ledger.recordCellChange(new ResearchLedger.CellChange(UUID.randomUUID(), op, -primal, context.identity()), tx); ledger.recordEnergyChange(new ResearchLedger.EnergyChange(UUID.randomUUID(), op, OWNER, energy), tx); return true;
        }));
        assertEquals(before, ledger.toJson());
    }
    @Test void durablePaymentsMustHaveCellAuthorityRecord() {
        var ledger = enabled(); ledger.authority(() -> {}); var engine = engine(ledger, sand);
        var id = engine.beginDiscovery(context, DiscoveryTier.I, true, 600_000).orElseThrow().id();
        assertThrows(IllegalStateException.class, () -> tick(engine, id, 0, (op, primal, energy, tx) -> true));
        assertEquals(0, engine.session(context, id).orElseThrow().paidSteps());
    }
    @Test void authorityReceiptMustMatchExactPriceAndRefundAmount() {
        var ledger = enabled(); ledger.authority(() -> {}); var engine = engine(ledger, sand);
        var id = engine.beginDiscovery(context, DiscoveryTier.I, true, 600_000).orElseThrow().id(); var cell = UUID.randomUUID(); var machine = UUID.randomUUID();
        assertThrows(IllegalStateException.class, () -> tick(engine, id, 0, (op, primal, energy, tx) -> {
            ledger.recordCellChange(new ResearchLedger.CellChange(cell, op, -1, context.identity()), tx);
            ledger.recordEnergyChange(new ResearchLedger.EnergyChange(machine, op, OWNER, energy), tx); return true;
        }));
        assertEquals(0, engine.session(context, id).orElseThrow().paidSteps());
        tick(engine, id, 0, (op, primal, energy, tx) -> {
            ledger.recordCellChange(new ResearchLedger.CellChange(cell, op, -primal, context.identity()), tx);
            ledger.recordEnergyChange(new ResearchLedger.EnergyChange(machine, op, OWNER, energy), tx); return true;
        });
        ledger.learn(context, sand, LearningPath.ANALYSIS); tick(engine, id, 1, (op, primal, energy, tx) -> fail("Exhausted pool must not pay again"));
        var claim = engine.refundClaims(context).getFirst();
        assertThrows(IllegalStateException.class, () -> engine.claimRefund(context, claim, 4_000, (op, amount, tx) -> {
            ledger.recordCellChange(new ResearchLedger.CellChange(cell, op, 1, context.identity()), tx); return amount;
        }));
        assertEquals(4_000, engine.refundDue(context));
    }
    @Test void changedIdentityCannotAdvanceOldPaidSession() {
        var ledger = enabled(); var team = ResearchIdentity.team(UUID.randomUUID());
        var joined = new ResearchContext(OWNER, team, List.of(ResearchIdentity.player(OWNER), team)); var engine = engine(ledger, sand);
        var id = engine.beginDiscovery(joined, DiscoveryTier.I, true, 600_000).orElseThrow().id();
        assertEquals(ResearchSessions.Result.UNAVAILABLE, tick(engine, id, 0, (op, primal, energy, tx) -> fail("Former team session is inaccessible")));
        assertTrue(engine.sessions(context).isEmpty()); assertTrue(engine.session(joined, id).isPresent());
    }
    @Test void completedSessionCompactsOrderAndScopedSignatureIgnoresUnrelatedFamily() {
        var ledger = enabled();
        var engine = engine(ledger, sand, quartz);
        var pay = new Pay();
        var id = engine.beginDiscovery(context, DiscoveryTier.I, true, 600_000).orElseThrow().id();
        assertEquals(ResearchSessions.Result.PAID, tick(engine, id, 0, pay));
        // Adding an unrelated family in another tier must NOT trigger DEFINITION_CHANGED on this session.
        var extra = family("extra_late", DiscoveryTier.II, "");
        var expanded = engine(ledger, sand, quartz, extra);
        assertEquals(ResearchSessions.Result.WORKING, tick(expanded, id, 1, pay));
        for (int t = 2; t < 5_999; t++) tick(expanded, id, t, pay);
        assertEquals(ResearchSessions.Result.LEARNED, tick(expanded, id, 5_999, pay));
        var orderArr = ledger.toJson().getAsJsonArray("sessions").get(0).getAsJsonObject().getAsJsonArray("order");
        assertEquals(1, orderArr.size(), "Completed discovery session must compact its hidden order list");
    }
    @Test void settleDefinitionChangedCreatesRefundForPaidSession() {
        var ledger = enabled();
        var engine = engine(ledger, sand, quartz);
        var id = engine.beginDiscovery(context, DiscoveryTier.I, true, 600_000).orElseThrow().id();
        assertEquals(ResearchSessions.Result.PAID, tick(engine, id, 0, new Pay()));
        var changed = engine(ledger, sand);
        assertEquals(ResearchSessions.Result.PAUSED, tick(changed, id, 1, (op, primal, energy, tx) -> fail("Must not debit")));
        assertTrue(changed.settleDefinitionChanged(context, id), "Player must be able to settle DEFINITION_CHANGED session");
        assertEquals(4_000L, changed.refundDue(context));
        assertFalse(changed.settleDefinitionChanged(context, id), "Double settlement must be rejected");
    }
    @Test void legacyStartingLearningPathAndOversizedFamilyAreHandledSafely() {
        var ledger = new ResearchLedger();
        ledger.learn(context, sand, LearningPath.ANALYSIS);
        var json = ledger.toJson();
        json.getAsJsonObject("knowledge").getAsJsonObject(context.identity().key())
                .getAsJsonObject("families").addProperty("rematter:legacy_start", "STARTING");
        var reloaded = ResearchLedger.fromJson(json);
        assertNull(reloaded.path(context, "rematter:legacy_start"), "Deprecated STARTING entries must be ignored on load");
        assertEquals(LearningPath.ANALYSIS, reloaded.path(context, sand.id()));
        assertThrows(IllegalArgumentException.class, () -> new MaterialResearch(
                "rematter:" + "a".repeat(300), "Too Long", Set.of("minecraft:sand"), Set.of(SILICA),
                true, false, DiscoveryTier.I, "", 4_000L));
    }
    @Test void upgradePriceChangeDoesNotTriggerDefinitionChangedAndPendingStepEnergyStaysBounded() {
        var ledger = enabled();
        var engine = engine(ledger, sand, quartz);
        var pay = new Pay();
        var id = engine.beginDiscovery(context, DiscoveryTier.I, true, 600_000).orElseThrow().id();
        assertEquals(ResearchSessions.Result.PAID, tick(engine, id, 0, pay));
        // Swapping Speed/Efficiency upgrades changes live energy/ticks passed into advance(),
        // but MUST NOT trigger DEFINITION_CHANGED or allow a refund exploit.
        assertEquals(ResearchSessions.Result.WORKING,
                engine.advance(context, id, 1, true, true, 450_000, 1_500, pay, (e, tx) -> true, UUID.randomUUID()));
        assertEquals(ResearchSessions.State.ACTIVE, engine.session(context, id).orElseThrow().state());

        // 256 distinct machines in the same step succeed; the 257th waits cleanly so JSON stays reloadable.
        for (int i = 0; i < 255; i++) {
            assertEquals(ResearchSessions.Result.WORKING,
                    engine.advance(context, id, 2L + i, true, true, 600_000, 1_500, pay, (e, tx) -> true, UUID.randomUUID()));
        }
        assertEquals(ResearchSessions.Result.WAITING,
                engine.advance(context, id, 300L, true, true, 600_000, 1_500, pay, (e, tx) -> true, UUID.randomUUID()));
        var reloaded = ResearchLedger.fromJson(ledger.toJson());
        assertEquals(ResearchSessions.State.ACTIVE, engine(reloaded, sand, quartz).session(context, id).orElseThrow().state());
    }
    @Test void legacyStartingEntriesDoNotSuppressAdminSharedGrantsOrLeakStartingSubstances() {
        var ledger = new ResearchLedger();
        var cat = new ResearchCatalogue(List.of(sand, quartz));
        ledger.learn(context, quartz, LearningPath.ANALYSIS);
        var json = ledger.toJson();
        var ownKnow = json.getAsJsonObject("knowledge").getAsJsonObject(context.identity().key());
        ownKnow.getAsJsonObject("families").addProperty(sand.id(), "STARTING");
        var extraSub = dev.latrox.rematter.chemistry.SubstanceKey.of("rematter:legacy_only", dev.latrox.rematter.chemistry.Phase.SOLID);
        var sandWithExtra = new MaterialResearch(sand.id(), sand.name(), sand.items(), Set.of(extraSub), true, false, DiscoveryTier.I, "", 4_000);
        ownKnow.getAsJsonArray("substances").add("rematter:legacy_only|SOLID");
        var cat2 = new ResearchCatalogue(List.of(sandWithExtra, quartz));

        var reloaded = ResearchLedger.fromJson(json);
        assertFalse(reloaded.knownSubstances(context, cat2).contains(extraSub),
                "Legacy STARTING-only substances must be excluded from knownSubstances(ctx, catalogue)");
        var team = ResearchIdentity.team(UUID.randomUUID());
        reloaded.contributePersonal(OWNER, team, cat2);
        var peer = UUID.randomUUID();
        var peerCtx = new ResearchContext(peer, team, List.of(ResearchIdentity.player(peer), team));
        assertFalse(reloaded.knownSubstances(peerCtx, cat2).contains(extraSub),
                "contributePersonal must not copy legacy STARTING-only substances to teams");

        // SHARED and ADMIN grants MUST overwrite a legacy STARTING family entry.
        reloaded.grant(context.identity(), sandWithExtra, LearningPath.SHARED);
        assertTrue(reloaded.knows(context, sandWithExtra.id()));
        assertEquals(LearningPath.SHARED, reloaded.path(context, sandWithExtra.id()));

        // Direct fluid/process learnSubstances preserves genuinely learned substances even after legacy STARTING,
        // AND survives granting & revoking a family that shares the same substance!
        var reloaded2 = ResearchLedger.fromJson(json);
        reloaded2.learnSubstances(context, Set.of(extraSub), cat2);
        assertTrue(reloaded2.knownSubstances(context, cat2).contains(extraSub),
                "Explicit learnSubstances must remain visible even when legacy STARTING previously held that substance");
        reloaded2.grant(context.identity(), sandWithExtra, LearningPath.ADMIN);
        assertTrue(reloaded2.revoke(context.identity(), sandWithExtra.id(), cat2));
        assertTrue(reloaded2.knownSubstances(context, cat2).contains(extraSub),
                "A3-P2-4: Directly decomposed substance must survive granting and revoking a family sharing it");
        assertTrue(reloaded2.revoke(context.identity(), quartz.id(), cat2));
        assertFalse(reloaded2.knownSubstances(context, cat2).contains(SILICA),
                "Revoking the sole family owning SILICA must remove stale SILICA from substances");

        // A3-P2-5: A destination team with legacy STARTING mud must purge STARTING before contributePersonal
        // so newly contributed personal Water/extraSub knowledge is never suppressed!
        var teamLegacyId = ResearchIdentity.team(UUID.randomUUID());
        var teamJson = ledger.toJson();
        var teamKnowObj = new com.google.gson.JsonObject();
        var teamFams = new com.google.gson.JsonObject();
        teamFams.addProperty(sandWithExtra.id(), "STARTING");
        teamKnowObj.add("families", teamFams);
        var teamSubs = new com.google.gson.JsonArray();
        teamSubs.add("rematter:legacy_only|SOLID");
        teamKnowObj.add("substances", teamSubs);
        teamJson.getAsJsonObject("knowledge").add(teamLegacyId.key(), teamKnowObj);
        var teamLedger = ResearchLedger.fromJson(teamJson);
        teamLedger.learnSubstances(context, Set.of(extraSub), cat2);
        teamLedger.contributePersonal(OWNER, teamLegacyId, cat2);
        var teamPeer = UUID.randomUUID();
        var teamPeerCtx = new ResearchContext(teamPeer, teamLegacyId, List.of(ResearchIdentity.player(teamPeer), teamLegacyId));
        assertTrue(teamLedger.knownSubstances(teamPeerCtx, cat2).contains(extraSub),
                "A3-P2-5: Legacy STARTING on destination team must not suppress newly contributed personal substance knowledge");

        // A3-P2-3: Legacy Schema-1 save with ONLY directly decomposed substance (no families, no direct_substances field)
        // must survive granting and then revoking a family that shares that substance!
        var legacyWaterJson = new com.google.gson.JsonObject();
        legacyWaterJson.addProperty("schema", 1);
        legacyWaterJson.addProperty("authority_revision", 0);
        for (String arr : new String[]{"conversions", "ordinary_credits", "cell_changes", "energy_changes", "overrides", "payments", "sessions", "refunds"}) {
            legacyWaterJson.add(arr, new com.google.gson.JsonArray());
        }
        legacyWaterJson.add("dimensions", new com.google.gson.JsonObject());
        legacyWaterJson.add("milestones", new com.google.gson.JsonObject());
        var legacyKnowledge = new com.google.gson.JsonObject();
        var legacyOwn = new com.google.gson.JsonObject();
        legacyOwn.add("families", new com.google.gson.JsonObject());
        var legacySubs = new com.google.gson.JsonArray();
        legacySubs.add("rematter:legacy_only|SOLID");
        legacyOwn.add("substances", legacySubs);
        legacyKnowledge.add(context.identity().key(), legacyOwn);
        legacyWaterJson.add("knowledge", legacyKnowledge);
        var legacyWaterLedger = ResearchLedger.fromJson(legacyWaterJson);
        legacyWaterLedger.grant(context.identity(), sandWithExtra, LearningPath.ADMIN, cat2);
        assertTrue(legacyWaterLedger.revoke(context.identity(), sandWithExtra.id(), cat2));
        assertTrue(legacyWaterLedger.knownSubstances(context, cat2).contains(extraSub),
                "A3-P2-3: Legacy Schema-1 directly decomposed substance (no direct_substances) must survive grant+revoke");

        // A3-P1-B: contributePersonal into a team already at 32,768 families rejects cleanly (returns false, no throw, no mutation)!
        var fullTeamId = ResearchIdentity.team(UUID.randomUUID());
        var fullJson = legacyWaterLedger.toJson();
        var fullTeamObj = new com.google.gson.JsonObject();
        var fullFams = new com.google.gson.JsonObject();
        for (int i = 0; i < 32_768; i++) fullFams.addProperty("rematter:hist_" + i, "ANALYSIS");
        fullTeamObj.add("families", fullFams);
        fullTeamObj.add("substances", new com.google.gson.JsonArray());
        fullTeamObj.add("direct_substances", new com.google.gson.JsonArray());
        fullJson.getAsJsonObject("knowledge").add(fullTeamId.key(), fullTeamObj);
        var fullLedger = ResearchLedger.fromJson(fullJson);
        fullLedger.grant(context.identity(), quartz, LearningPath.ANALYSIS, cat2);
        assertFalse(fullLedger.contributePersonal(OWNER, fullTeamId, cat2),
                "A3-P1-B: contributePersonal at 32,768 team families must return false without throwing");
        assertEquals(32_768, fullLedger.toJson().getAsJsonObject("knowledge").getAsJsonObject(fullTeamId.key()).getAsJsonObject("families").size(),
                "A3-P1-B: Rejected contributePersonal must leave destination team untouched at 32,768 families");

        // A3-P1-B follow-up: subsequent analysis/discovery/derivation against that full team must pre-check capacity cleanly without throwing!
        var fullTeamCtx = new ResearchContext(OWNER, fullTeamId, List.of(ResearchIdentity.player(OWNER), fullTeamId));
        var extraFam = family("post_full", DiscoveryTier.I, "");
        var cat3 = new ResearchCatalogue(List.of(sand, quartz, extraFam));
        assertFalse(fullLedger.canLearn(fullTeamCtx, extraFam, LearningPath.ANALYSIS, cat3),
                "A3-P1-B: canLearn must reject new family when active team is at 32,768 entries without mutating ledger");
        var fullSessions = new ResearchSessions(fullLedger, cat3, 1, new Random(1));
        assertTrue(fullSessions.beginDerive(fullTeamCtx, extraFam.id(), true, ResearchSessions.DERIVE_ENERGY, ResearchSessions.DERIVE_TICKS).isEmpty(),
                "A3-P1-B: beginDerive must refuse when team is at 32,768 families");
        assertEquals(0, fullSessions.available(fullTeamCtx, DiscoveryTier.I),
                "A3-P1-B: available discovery candidates must exclude families that exceed team capacity");

        // A3-P2-4: ScrollModel.syncSelected keeps user's scrolled viewport offset intact across background data refreshes.
        var scroll = new dev.latrox.rematter.client.ui.ScrollModel(3);
        scroll.setSize(20);
        scroll.select(0);
        scroll.setOffset(7);
        scroll.syncSelected(0);
        assertEquals(7, scroll.offset(), "A3-P2-4: syncSelected must never snap a user-scrolled offset back to row 0");
        assertEquals(0, scroll.selected());

        // A1-P1: BatchReservations.Ticket retains uncommitted paid lane count via lastRemaining() even after expiry!
        var reservations = new dev.latrox.rematter.content.BatchReservations();
        var ironKey = dev.latrox.rematter.chemistry.SubstanceKey.of("rematter:iron", dev.latrox.rematter.chemistry.Phase.SOLID);
        var ticket = reservations.reserve(UUID.randomUUID(), "topoA", Set.of("drive1"), 10L,
                Map.of(ironKey, 10_000L), 100_000L, Map.of(ironKey, 1_000L), Map.of(), 4, 100_000L, 1_000L, 4L, 0L, null);
        assertNotNull(ticket);
        assertEquals(4, ticket.remaining());
        // Another reservation 5 ticks later expires the stale ticket (touched=10 < 15-2).
        reservations.reserve(UUID.randomUUID(), "topoB", Set.of("drive2"), 15L,
                Map.of(ironKey, 10_000L), 100_000L, Map.of(ironKey, 1_000L), Map.of(), 1, 100_000L, 1_000L, 1L, 0L, null);
        assertFalse(ticket.valid());
        assertEquals(0, ticket.remaining());
        assertEquals(4, ticket.lastRemaining(), "A1-P1: Expired ticket must still expose its 4 uncommitted lanes via lastRemaining()");

        // A2-P2-A: MatterNetworkInventory.planTransferKeys exposes exact executable prefix plannedLanes (1 of 2)!
        var soilKey = dev.latrox.rematter.chemistry.SubstanceKey.of("rematter:soil", dev.latrox.rematter.chemistry.Phase.SOLID);
        var clayKey = dev.latrox.rematter.chemistry.SubstanceKey.of("rematter:clay", dev.latrox.rematter.chemistry.Phase.SOLID);
        var soilSource = new dev.latrox.rematter.chemistry.MatterInventory(100_000L, 1, soilKey::equals);
        assertTrue(soilSource.apply(Map.of(), Map.of(soilKey, 20_000L)));
        var driveA = new dev.latrox.rematter.chemistry.MatterInventory(2_000L, 64);
        var driveB = new dev.latrox.rematter.chemistry.MatterInventory(1_000L, 64);
        var netInv = new dev.latrox.rematter.chemistry.MatterNetworkInventory(List.of(soilSource, driveA, driveB));
        var prefixPlan = netInv.planTransferKeys(Map.of(soilKey, 2_000L), Map.of(clayKey, 2_000L), 2);
        assertNotNull(prefixPlan);
        assertEquals(1, prefixPlan.plannedLanes(),
                "A2-P2-A: planTransferKeys must report plannedLanes=1 when only 1 of 2 lanes fits partitioned drives");
    }
    @Test void dimensionMilestoneAndOverrideLimitsRejectOverflowWithoutCorruptingReload() {
        // A3-P1 (Pass 8): dimensions (65,536 owners & 32,768 dims/owner), milestones (65,536 owners),
        // and overrides (65,536 owners) must reject the 65,537th / 32,769th entry without throwing or
        // corrupting ResearchLedger.fromJson(toJson()).
        var root = new ResearchLedger().toJson();
        var dimsObj = root.getAsJsonObject("dimensions");
        var milesObj = root.getAsJsonObject("milestones");
        var overArr = root.getAsJsonArray("overrides");
        UUID firstOwner = new UUID(0L, 1L);
        var firstOwnerDims = new com.google.gson.JsonArray();
        for (int d = 0; d < 32_768; d++) firstOwnerDims.add("rematter:dim_" + d);
        dimsObj.add(firstOwner.toString(), firstOwnerDims);
        var singleOverworld = new com.google.gson.JsonArray();
        singleOverworld.add("minecraft:overworld");
        var singleMilestone = new com.google.gson.JsonArray();
        singleMilestone.add(ResearchLedger.Milestone.INDUSTRIAL_REACTOR.name());
        milesObj.add(firstOwner.toString(), singleMilestone);
        overArr.add(firstOwner.toString());
        for (int i = 1; i < 65_536; i++) {
            String uid = new UUID(0L, i + 1L).toString();
            dimsObj.add(uid, singleOverworld.deepCopy());
            milesObj.add(uid, singleMilestone.deepCopy());
            overArr.add(uid);
        }
        var capped = ResearchLedger.fromJson(root);
        assertTrue(capped.writable());
        UUID extraOwner = new UUID(1L, 999L);
        assertFalse(capped.visit(extraOwner, "minecraft:overworld"),
                "65,537th owner in dimensions must be rejected cleanly");
        assertFalse(capped.visit(firstOwner, "rematter:dim_overflow"),
                "32,769th dimension for an owner must be rejected cleanly");
        assertFalse(capped.milestone(extraOwner, ResearchLedger.Milestone.INDUSTRIAL_REACTOR),
                "65,537th owner in milestones must be rejected cleanly");
        assertFalse(capped.overrideDiscovery(extraOwner, true),
                "65,537th owner in overrides must be rejected cleanly");
        assertFalse(capped.hasDiscoveryOverride(extraOwner),
                "Rejected 65,537th override must not mark owner as having override");
        assertTrue(capped.hasDiscoveryOverride(firstOwner));
        assertFalse(capped.overrideDiscovery(firstOwner, true),
                "Re-applying an already-enabled discovery override must report no change (false)");
        // Admin-grant precondition check: offline UUID with empty visited() and rejected visit() must not write unreadable knowledge!
        assertTrue(capped.visited(extraOwner).isEmpty() && !capped.visit(extraOwner, "minecraft:overworld"));
        // Existing entries remain updatable inside limits, and round-trip reload stays writable!
        assertTrue(capped.milestone(firstOwner, ResearchLedger.Milestone.INDUSTRIAL_PREPARATOR));
        var reloaded = ResearchLedger.fromJson(capped.toJson());
        assertTrue(reloaded.writable(), "Ledger must reload cleanly and remain writable after rejecting boundary overflows");
        assertTrue(reloaded.visited(extraOwner).isEmpty());
        assertEquals(32_768, reloaded.visited(firstOwner).size());
        assertFalse(reloaded.hasMilestone(extraOwner, ResearchLedger.Milestone.INDUSTRIAL_REACTOR));
        assertTrue(reloaded.hasMilestone(firstOwner, ResearchLedger.Milestone.INDUSTRIAL_PREPARATOR));
    }
    @Test void pendingStepEnergyExposesExactPerMachineProgressForCrashOffset() {
        var ledger = enabled();
        var engine = engine(ledger, sand, quartz);
        var pay = new Pay();
        UUID machineId = UUID.randomUUID();
        var id = engine.beginDiscovery(context, DiscoveryTier.I, true, 600_000).orElseThrow().id();
        assertEquals(ResearchSessions.Result.PAID, engine.advance(context, id, 0, true, true, 600_000, 1_500, pay, (e, tx) -> true, machineId));
        assertEquals(0L, engine.pendingStepEnergy(context, id, 0, machineId));
        for (int i = 1; i <= 10; i++) {
            assertEquals(ResearchSessions.Result.WORKING,
                    engine.advance(context, id, i, true, true, 600_000, 1_500, pay, (e, tx) -> true, machineId));
        }
        assertEquals(4_000L, engine.pendingStepEnergy(context, id, 0, machineId));
    }
}
