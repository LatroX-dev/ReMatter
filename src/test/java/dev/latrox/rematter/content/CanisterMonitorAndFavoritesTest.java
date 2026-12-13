package dev.latrox.rematter.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.latrox.rematter.chemistry.BuiltinChemistry;
import dev.latrox.rematter.chemistry.MatterInventory;
import dev.latrox.rematter.chemistry.MatterNetworkInventory;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ReservedSubstances;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.MachineSnapshot.StockKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

final class CanisterMonitorAndFavoritesTest {
    @Test
    void stockFavoritesRoundTripImportLimitAndPreserveUnknownIdsAndFutureSchemas() {
        var saved = new StockFavoritesSavedData();
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();

        StockKey copper = new StockKey("rematter:copper", "solid");
        StockKey unknownModGas = new StockKey("futuremod:xenon_plasma", "gas");

        assertTrue(saved.toggle(alice, copper));
        assertTrue(saved.toggle(alice, unknownModGas));
        assertEquals(Set.of(copper, unknownModGas), saved.of(alice));

        // Toggle again removes copper while keeping unknownModGas.
        assertTrue(saved.toggle(alice, copper));
        assertEquals(Set.of(unknownModGas), saved.of(alice));

        // One-time import populates Bob when empty, then refuses to overwrite existing server pins.
        assertTrue(saved.importIfEmpty(bob, List.of(copper)));
        assertFalse(saved.importIfEmpty(bob, List.of(unknownModGas)));
        assertEquals(Set.of(copper), saved.of(bob));

        // Enforce MAX_PER_PLAYER bound.
        var many = new ArrayList<StockKey>();
        for (int i = 0; i < StockFavoritesSavedData.MAX_PER_PLAYER + 8; i++) {
            many.add(new StockKey("rematter:sub_" + i, "solid"));
        }
        UUID carol = UUID.randomUUID();
        assertTrue(saved.importIfEmpty(carol, many));
        assertEquals(StockFavoritesSavedData.MAX_PER_PLAYER, saved.of(carol).size());
        assertFalse(saved.toggle(carol, new StockKey("rematter:overflow", "gas")));

        // Round-trip via NBT preserves both players and unknown SubstanceIds.
        CompoundTag tag = saved.toTag();
        var restored = StockFavoritesSavedData.fromTag(tag);
        assertEquals(Set.of(unknownModGas), restored.of(alice));
        assertEquals(Set.of(copper), restored.of(bob));
        assertEquals(StockFavoritesSavedData.MAX_PER_PLAYER, restored.of(carol).size());

        // Unknown future schema is preserved verbatim and locked against destructive edits.
        var futureTag = new CompoundTag();
        futureTag.putInt("schema", 99);
        futureTag.putString("future_payload", "keep_me");
        var futureSaved = StockFavoritesSavedData.fromTag(futureTag);
        assertFalse(futureSaved.toggle(alice, copper));
        assertEquals(futureTag, futureSaved.toTag());
    }

    @Test
    void pressurizedCanisterDataValidatesPhasesRoundTripsAndFailsClosedOnTamperedTags() {
        assertTrue(PressurizedCanisterData.validMatter(BuiltinChemistry.HYDROGEN));
        assertTrue(PressurizedCanisterData.validMatter(BuiltinChemistry.WATER));
        assertFalse(PressurizedCanisterData.validMatter(BuiltinChemistry.COPPER));
        assertFalse(PressurizedCanisterData.validMatter(new SubstanceKey(ReservedSubstances.PRIMAL_MATTER, Phase.GAS)));

        SubstanceKey unknownGas = new SubstanceKey(SubstanceId.parse("futuremod:argon"), Phase.GAS);
        var matterData = PressurizedCanisterData.ofMatter(unknownGas, 12_500);
        var decodedMatter = assertInstanceOf(PressurizedCanisterData.State.Matter.class, matterData.decode());
        assertEquals(unknownGas, decodedMatter.key());
        assertEquals(12_500, decodedMatter.amount());

        Identifier lavaId = Identifier.withDefaultNamespace("lava");
        var fluidData = PressurizedCanisterData.ofFluid(lavaId, 4_000);
        var decodedFluid = assertInstanceOf(PressurizedCanisterData.State.Fluid.class, fluidData.decode());
        assertEquals(lavaId, decodedFluid.fluidId());
        assertEquals(4_000, decodedFluid.amount());

        assertThrows(IllegalArgumentException.class,
                () -> PressurizedCanisterData.ofMatter(BuiltinChemistry.COPPER, 1_000));
        assertThrows(IllegalArgumentException.class,
                () -> PressurizedCanisterData.ofMatter(BuiltinChemistry.HYDROGEN, PressurizedCanisterData.MAX_CAPACITY + 1));
        assertEquals(1_024_000, assertInstanceOf(PressurizedCanisterData.State.Matter.class,
                PressurizedCanisterData.ofMatter(BuiltinChemistry.HYDROGEN, PressurizedCanisterData.MAX_CAPACITY).decode()).amount());
        assertThrows(IllegalArgumentException.class,
                () -> PressurizedCanisterData.ofFluid(Identifier.withDefaultNamespace("empty"), 1_000));

        // Extra unknown tag keys or future schema decode as State.Locked while preserving raw tag untouched.
        CompoundTag extraKeyTag = matterData.copyTag();
        extraKeyTag.putString("unexpected", "extension");
        var lockedExtra = new PressurizedCanisterData(extraKeyTag);
        assertInstanceOf(PressurizedCanisterData.State.Locked.class, lockedExtra.decode());
        assertEquals(extraKeyTag, lockedExtra.copyTag());

        CompoundTag futureSchema = fluidData.copyTag();
        futureSchema.putInt("schema", 2);
        assertInstanceOf(PressurizedCanisterData.State.Locked.class, new PressurizedCanisterData(futureSchema).decode());
    }

    @Test
    void configurationCardCellFilterRoundTripsUnrestrictedAndRestrictedSpecs() {
        var unrestrictedCard = ConfigurationCardData.fromCellFilter(CellPartitionData.ANY);
        assertEquals("cell_filter", unrestrictedCard.kind());
        var unrestricted = unrestrictedCard.cellFilterSetup().orElseThrow();
        assertFalse(unrestricted.spec().restricted());
        assertTrue(unrestricted.spec().allowed().isEmpty());

        var allowed = Set.of(BuiltinChemistry.COPPER, BuiltinChemistry.HYDROGEN);
        var restrictedCard = ConfigurationCardData.fromCellFilter(new CellPartitionData.Spec(true, allowed));
        var restricted = restrictedCard.cellFilterSetup().orElseThrow();
        assertTrue(restricted.spec().restricted());
        assertEquals(allowed, restricted.spec().allowed());
    }

    @Test
    void relayFilterChangesResetOnlyRatesWhoseVisibleCellsChanged() {
        var cell = new MatterInventory(64_000);
        var other = new MatterInventory(64_000);
        var water = BuiltinChemistry.WATER;
        var oxygen = BuiltinChemistry.OXYGEN;
        assertTrue(cell.apply(Map.of(), Map.of(water, 100L, oxygen, 25L)));
        var normal = new MatterNetworkInventory(List.of(cell, other));
        var hideWater = new MatterNetworkInventory.MemberPolicy() {
            public boolean canWithdraw(SubstanceKey key) { return !key.equals(water); }
            public boolean canDeposit(SubstanceKey key) { return true; }
            public boolean allowsAnyWithdraw() { return true; }
            public boolean allowsAnyDeposit() { return true; }
        };
        // A rescan visits the same physical cells in reverse order.
        var filtered = new MatterNetworkInventory(List.of(other, cell), dev.latrox.rematter.chemistry.VoidPolicy.NONE,
                List.of(MatterNetworkInventory.MemberPolicy.UNRESTRICTED, hideWater), List.of());
        var tracker = new NetworkRateTracker();
        tracker.recordSample(normal, 100);
        assertTrue(cell.apply(Map.of(oxygen, 1L), Map.of()));
        tracker.recordSample(filtered, 160);
        tracker.recordSample(filtered, 160);
        assertEquals(Map.of(oxygen, -20L), tracker.ratesPerMinute());

        assertTrue(cell.apply(Map.of(oxygen, 1L), Map.of(water, 5L)));
        tracker.recordSample(normal, 180);
        assertEquals(Map.of(oxygen, -30L), tracker.ratesPerMinute());
        assertTrue(cell.apply(Map.of(water, 105L), Map.of()));
        tracker.recordSample(normal, 200);
        assertEquals(-6300L, tracker.ratesPerMinute().get(water), "Report real consumption since the filter reopened");
        assertEquals(-24L, tracker.ratesPerMinute().get(oxygen), "Unchanged withdrawal rules retain their original window");
    }

    @Test
    void networkRateTrackerComputesPerMinuteDeltasWithoutCellSwapSpikes() {
        var cellA = new MatterInventory(64_000);
        assertTrue(cellA.apply(Map.of(), Map.of(BuiltinChemistry.HYDROGEN, 1_000L, BuiltinChemistry.COPPER, 5_000L)));
        var net1 = new MatterNetworkInventory(List.of(cellA));

        var tracker = new NetworkRateTracker();
        tracker.recordSample(net1, 100L);
        // Record another sample while the monitor is closed. Opening it must retain the full window.
        tracker.recordSample(net1, 130L);

        // +600 HYDROGEN and -300 COPPER over 60 ticks (3 seconds = 1/20 minute) -> +12,000 u/min and -6,000 u/min.
        assertTrue(net1.apply(Map.of(BuiltinChemistry.COPPER, 300L), Map.of(BuiltinChemistry.HYDROGEN, 600L)));
        tracker.recordSample(net1, 160L);
        Map<SubstanceKey, Long> rates = tracker.ratesPerMinute();
        assertEquals(12_000L, rates.get(BuiltinChemistry.HYDROGEN));
        assertEquals(-6_000L, rates.get(BuiltinChemistry.COPPER));

        // Simulate inserting a second pre-filled Matter Cell (+50,000 OXYGEN): member identity set changes,
        // so tracker resets its baseline and reports 0 spurious rate spike on the swap tick!
        var cellB = new MatterInventory(64_000);
        assertTrue(cellB.apply(Map.of(), Map.of(BuiltinChemistry.OXYGEN, 50_000L)));
        var net2 = new MatterNetworkInventory(List.of(cellA, cellB));
        tracker.recordSample(net2, 180L);
        assertTrue(tracker.ratesPerMinute().isEmpty(),
                "Mounting a pre-filled Matter Cell must not cause a fake production rate spike");

        // Subsequent real consumption on the 2-cell network is tracked accurately (-100 OXYGEN over 40 ticks -> -3,000 u/min).
        assertTrue(net2.apply(Map.of(BuiltinChemistry.OXYGEN, 100L), Map.of()));
        tracker.recordSample(net2, 220L);
        Map<SubstanceKey, Long> afterSwapRates = tracker.ratesPerMinute();
        assertEquals(-3_000L, afterSwapRates.get(BuiltinChemistry.OXYGEN));
    }
}
