package dev.latrox.rematter.compat;

import dev.latrox.rematter.chemistry.EnvironmentSource;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ShippedChemistry;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.compat.kubejs.ReMatterKubeJSPlugin;
import dev.latrox.rematter.compat.rs.RsMatterKey;
import dev.latrox.rematter.content.MachineKind;
import dev.latrox.rematter.content.MachineOperations;
import dev.latrox.rematter.content.MachineRouting;
import dev.latrox.rematter.content.preparation.PreparationRecipe;
import dev.latrox.rematter.content.preparation.PreparationTier;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Targeted unit regressions for Area 4 (RS, KubeJS, viewers, synthesis policy, preparation routing). */
class AuditWave4RegressionsTest {
    @Test
    void rsNormalizeAmountHandlesDecimalsAndBoundsWithoutThrowing() {
        assertEquals(1L, RsMatterKey.TYPE.normalizeAmount(1.5));
        assertEquals(0L, RsMatterKey.TYPE.normalizeAmount(0.4));
        assertEquals(0L, RsMatterKey.TYPE.normalizeAmount(0.0));
        assertEquals(0L, RsMatterKey.TYPE.normalizeAmount(-5.0));
        assertEquals(0L, RsMatterKey.TYPE.normalizeAmount(Double.NaN));
        assertEquals(0L, RsMatterKey.TYPE.normalizeAmount(Double.NEGATIVE_INFINITY));
        assertEquals(0L, RsMatterKey.TYPE.normalizeAmount(Double.POSITIVE_INFINITY));
        assertEquals(9_007_199_254_740_991L, RsMatterKey.TYPE.normalizeAmount(9_007_199_254_740_991d));
        assertEquals(9_007_199_254_740_991L, RsMatterKey.TYPE.normalizeAmount(1e20));
    }

    @Test
    void kubeJsRejectsFractionalOrUnsafeAmountsWithContext() {
        var bindings = ReMatterKubeJSPlugin.Bindings.INSTANCE;
        var valid = bindings.process("reaction",
                List.of(Map.of("substance", "rematter:iron", "phase", "solid", "amount", 1000)),
                List.of(Map.of("substance", "rematter:iron", "phase", "solid", "amount", new BigDecimal("1000"))),
                1000L, 20, "");
        assertEquals(1000L, valid.getAsJsonArray("inputs").get(0).getAsJsonObject().get("amount").getAsLong());

        for (Object bad : List.of(1.9d, Double.NaN, Double.POSITIVE_INFINITY, 0, -10, 1e18d, "1.9")) {
            var ex = assertThrows(IllegalArgumentException.class, () -> bindings.materialProfile(
                    "example:test", 1,
                    List.of(Map.of("substance", "rematter:silicon", "phase", "solid", "amount", bad)),
                    1000L, 1000L, 20), "Must reject " + bad);
            assertTrue(ex.getMessage().contains("rematter:silicon") && ex.getMessage().contains("0"),
                    "Error must include substance and index: " + ex.getMessage());
        }
    }

    @Test
    void shippedSynthesisDisallowsProjectilesAndComponentsWhileKeepingProfiles() {
        var shipped = ShippedChemistry.standalone();
        for (String id : List.of("minecraft:wind_charge", "minecraft:ender_eye",
                "rematter:energy_core", "rematter:bore_core")) {
            assertFalse(shipped.synthesisPolicy().allowsItem(id), "Synthesis must be disabled for " + id);
            assertTrue(shipped.profile(id).isPresent(), "Decomposition profile must remain for " + id);
        }
    }

    @Test
    void chemistryViewerMatchesMachineRoutingAndShowsProductKnowledgeAndCollectorRates() {
        var shipped = ShippedChemistry.standalone();
        var entries = ChemistryViewer.entries(shipped, id -> true, id -> true);
        for (var recipe : shipped.processes()) {
            var expectedCategory = ChemistryViewer.Category.of(recipe);
            var entryId = ChemistryViewer.recipeId(expectedCategory, "process",
                    Identifier.fromNamespaceAndPath(recipe.id().namespace(), recipe.id().path()));
            var shown = entries.stream().filter(e -> e.id().equals(entryId)).findFirst().orElseThrow(
                    () -> new AssertionError("Missing viewer entry for " + recipe.id()));
            assertEquals(MachineRouting.machines(recipe), shown.category().machines(),
                    "Workstation mismatch for " + recipe.id());
            if (recipe.minField() > 0) {
                assertFalse(shown.category().machines().contains(MachineKind.REACTOR),
                        "Chemical Processor must not appear for industrial process " + recipe.id());
            }
            if (recipe.requiresKnownOutputs()) {
                assertEquals(Optional.of(recipe.product()), shown.requiredKnownProduct(), recipe.id().toString());
                if (shown.catalyst().isEmpty()) {
                    boolean hasNote = shown.notes().stream()
                            .map(net.minecraft.network.chat.Component::getContents)
                            .filter(TranslatableContents.class::isInstance)
                            .map(TranslatableContents.class::cast)
                            .anyMatch(tc -> tc.getKey().equals("gui.rematter.viewer.requires_known_product"));
                    assertTrue(hasNote, "Missing requires_known_product note for " + recipe.id());
                }
            }
        }
        // Atmospheric Collector gets its own AIR_COLLECTION category with exact halved FE/ticks (min 20 ticks).
        var airOxygenCollector = entries.stream()
                .filter(e -> e.id().equals(ChemistryViewer.recipeId(
                        ChemistryViewer.Category.AIR_COLLECTION, "source", Identifier.parse("rematter:air_oxygen"))))
                .findFirst().orElseThrow();
        var airOxygenReactor = entries.stream()
                .filter(e -> e.id().equals(ChemistryViewer.recipeId(
                        ChemistryViewer.Category.AIR_SEPARATION, "source", Identifier.parse("rematter:air_oxygen"))))
                .findFirst().orElseThrow();
        assertEquals(List.of(MachineKind.ATMOSPHERIC_COLLECTOR), airOxygenCollector.category().machines());
        assertEquals(List.of(MachineKind.REACTOR, MachineKind.INDUSTRIAL_REACTOR), airOxygenReactor.category().machines());
        assertEquals(8_000L, airOxygenCollector.energy());
        assertEquals(200, airOxygenCollector.ticks());
        assertEquals(16_000L, airOxygenReactor.energy());
        assertEquals(400, airOxygenReactor.ticks());

        var fastSource = new EnvironmentSource(SubstanceId.parse("rematter:fast_air"),
                Map.of(SubstanceKey.of("rematter:oxygen", Phase.GAS), 10L),
                100L, 24, Set.of("minecraft:overworld"), true);
        assertEquals(20, MachineOperations.environmentBaseTicks(MachineKind.ATMOSPHERIC_COLLECTOR, fastSource));
        assertEquals(24, MachineOperations.environmentBaseTicks(MachineKind.REACTOR, fastSource));
    }

    @Test
    void routeJobFeedEntrySupportsFullPlayerInventoryCountWithoutClientCrash() {
        var entry = new dev.latrox.rematter.network.RouteJobPayload.FeedEntry("minecraft:porkchop", 288);
        assertEquals(288, entry.count());
        var max = new dev.latrox.rematter.network.RouteJobPayload.FeedEntry("minecraft:porkchop", 2_304);
        assertEquals(2_304, max.count());
        assertThrows(IllegalArgumentException.class,
                () -> new dev.latrox.rematter.network.RouteJobPayload.FeedEntry("minecraft:porkchop", 2_305));
    }

    @Test
    void preparationTierEnforcesMinPrecisionStatically() {
        assertFalse(PreparationTier.permits(MachineKind.HAND_PREPARATOR, 0, PreparationRecipe.PREPARATION, 1));
        assertFalse(PreparationTier.permits(MachineKind.PREPARATOR, 1, PreparationRecipe.PREPARATION, 4));
        assertFalse(PreparationTier.permits(MachineKind.SINTER_FURNACE, 1, PreparationRecipe.SINTERING, 1));
        assertTrue(PreparationTier.permits(MachineKind.INDUSTRIAL_PREPARATOR, 1, PreparationRecipe.PREPARATION, 4));
    }
}
