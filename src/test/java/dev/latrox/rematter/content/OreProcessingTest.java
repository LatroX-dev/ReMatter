package dev.latrox.rematter.content;

import com.google.gson.JsonParser;
import dev.latrox.rematter.chemistry.BuiltinChemistry;
import dev.latrox.rematter.chemistry.ChemistryFixtures;
import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.MaterialProfile;
import dev.latrox.rematter.chemistry.MatterInventory;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ProcessType;
import dev.latrox.rematter.chemistry.ShippedChemistry;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.chemistry.SynthesisCategory;
import dev.latrox.rematter.data.ChemistryDocuments;
import dev.latrox.rematter.research.ResearchService;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OreProcessingTest {
    private static final SubstanceKey IRON = BuiltinChemistry.IRON;
    private static final SubstanceKey COPPER = BuiltinChemistry.COPPER;
    private static final SubstanceKey GOLD = BuiltinChemistry.GOLD;
    private static final SubstanceKey SILICA = BuiltinChemistry.SILICA;
    private static final SubstanceKey NICKEL = SubstanceKey.of("rematter:nickel", Phase.SOLID);
    private static final SubstanceKey SILVER = SubstanceKey.of("rematter:silver", Phase.SOLID);
    private static final SubstanceKey LEAD = SubstanceKey.of("rematter:lead", Phase.SOLID);

    @Test
    void shippedClassificationMatchesOnlyNonSynthesizableMetalOresRawAndRawBlocks() {
        ChemistryRegistry registry = ShippedChemistry.standalone();
        var policy = registry.synthesisPolicy();

        int oreCount = 0;
        int rawCount = 0;
        int rawBlockCount = 0;
        int mineralOreCount = 0;
        for (var profile : registry.profiles()) {
            var kind = OreProcessing.classify(profile, policy);
            if (kind.isEmpty()) continue;
            assertFalse(policy.allowsItem(profile.itemId()), "Eligible item must not allow synthesis: " + profile.itemId());
            assertFalse(policy.allowsItem(policy.canonicalTarget(profile.itemId())),
                    "Eligible item canonical target must not allow synthesis: " + profile.itemId());
            switch (kind.get()) {
                case ORE -> oreCount++;
                case RAW -> rawCount++;
                case RAW_BLOCK -> rawBlockCount++;
                case MINERAL_ORE -> mineralOreCount++;
            }
        }
        assertEquals(210, oreCount, "Metal ore block count");
        assertEquals(75, rawCount, "Raw metal ore count");
        assertEquals(63, rawBlockCount, "Raw metal storage block count");
        assertEquals(79, mineralOreCount, "Mineral/chemistry/gem/debris ore block count");

        assertEquals(Optional.of(OreProcessing.InputKind.ORE),
                OreProcessing.classify(registry.profile("resourceunified:raw_cinnabar_ore").orElseThrow(), policy));
        assertEquals(Optional.of(OreProcessing.InputKind.ORE),
                OreProcessing.classify(registry.profile("resourceunified:deepslate_raw_cinnabar_ore").orElseThrow(), policy));
        assertEquals(Optional.of(OreProcessing.InputKind.RAW),
                OreProcessing.classify(registry.profile("resourceunified:raw_cinnabar").orElseThrow(), policy));
        assertEquals(Optional.of(OreProcessing.InputKind.RAW),
                OreProcessing.classify(registry.profile("ftbic:aluminum_raw_ore").orElseThrow(), policy));

        for (String includedMineral : Set.of(
                "minecraft:diamond_ore",
                "minecraft:emerald_ore",
                "minecraft:coal_ore",
                "minecraft:redstone_ore",
                "minecraft:lapis_ore",
                "minecraft:nether_quartz_ore",
                "alltheores:salt_ore",
                "alltheores:sulfur_ore",
                "resourceunified:salt_ore",
                "resourceunified:sulfur_ore",
                "resourceunified:fluorite_ore",
                "resourceunified:peridot_ore",
                "resourceunified:ruby_ore",
                "resourceunified:sapphire_ore",
                "mekanism:fluorite_ore",
                "minecraft:ancient_debris"
        )) {
            var profile = registry.profile(includedMineral).orElseThrow(() -> new AssertionError("Missing profile: " + includedMineral));
            assertEquals(Optional.of(OreProcessing.InputKind.MINERAL_ORE), OreProcessing.classify(profile, policy),
                    "Expected MINERAL_ORE: " + includedMineral);
        }

        for (String excluded : Set.of(
                "regions_unexplored:raw_redstone_block",
                "forbidden_arcanus:stella_arcanum",
                "mysticalagriculture:inferium_ore",
                "rftoolsbase:dimensionalshard_overworld",
                "minecraft:diamond",
                "minecraft:redstone",
                "minecraft:coal",
                "minecraft:netherite_scrap",
                "minecraft:netherite_ingot",
                "minecraft:iron_ingot",
                "farmersdelight:straw"
        )) {
            var profile = registry.profile(excluded).orElseThrow(() -> new AssertionError("Missing profile: " + excluded));
            assertTrue(OreProcessing.classify(profile, policy).isEmpty(), "Expected excluded: " + excluded);
        }

        // Anti-loop defense even if a custom pack enabled synthesis for raw_iron.
        var tampered = ChemistryFixtures.copyOf(registry)
                .allowSynthesis("minecraft:raw_iron", SynthesisCategory.RAW_MATERIAL)
                .build();
        var rawIron = tampered.profile("minecraft:raw_iron").orElseThrow();
        assertTrue(OreProcessing.classify(rawIron, tampered.synthesisPolicy()).isEmpty());
    }

    @Test
    void leachingModeDefaultsToOffAndRejectsCompactChemicalModes() {
        assertEquals(OreProcessing.LeachingMode.OFF, OreProcessing.LeachingMode.load(null));
        assertEquals(OreProcessing.LeachingMode.OFF, OreProcessing.LeachingMode.load(""));
        assertEquals(OreProcessing.LeachingMode.OFF, OreProcessing.LeachingMode.load("unknown"));
        assertEquals(OreProcessing.LeachingMode.OFF, OreProcessing.LeachingMode.load("OFF"));
        assertEquals(OreProcessing.LeachingMode.AUTO, OreProcessing.LeachingMode.load("auto"));

        assertTrue(OreProcessing.LeachingMode.OFF.allowed(false));
        assertTrue(OreProcessing.LeachingMode.OFF.allowed(true));
        for (var mode : java.util.List.of(
                OreProcessing.LeachingMode.AUTO,
                OreProcessing.LeachingMode.OXYGEN,
                OreProcessing.LeachingMode.HCL,
                OreProcessing.LeachingMode.SULFURIC_ACID
        )) {
            assertFalse(mode.allowed(false), mode + " must not be allowed on compact Decomposer");
            assertTrue(mode.allowed(true), mode + " must be allowed on Industrial Decomposer");
            assertEquals(OreProcessing.LeachingMode.OFF, mode.clamp(false));
            assertEquals(mode, mode.clamp(true));
        }

        for (var mode : OreProcessing.LeachingMode.values()) {
            assertEquals(OreProcessing.LeachingMode.OFF, mode.next(false));
        }
        assertEquals(OreProcessing.LeachingMode.AUTO, OreProcessing.LeachingMode.OFF.next(true));
        assertEquals(OreProcessing.LeachingMode.OXYGEN, OreProcessing.LeachingMode.AUTO.next(true));
        assertEquals(OreProcessing.LeachingMode.HCL, OreProcessing.LeachingMode.OXYGEN.next(true));
        assertEquals(OreProcessing.LeachingMode.SULFURIC_ACID, OreProcessing.LeachingMode.HCL.next(true));
        assertEquals(OreProcessing.LeachingMode.AQUA_REGIA, OreProcessing.LeachingMode.SULFURIC_ACID.next(true));
        assertEquals(OreProcessing.LeachingMode.OFF, OreProcessing.LeachingMode.AQUA_REGIA.next(true));
    }

    @Test
    void tiersScaleExactYieldsEnergyByproductsWithoutStackingAndPreserveNineToOneBlockParity() {
        ChemistryRegistry registry = ShippedChemistry.standalone();
        var rawIron = registry.profile("minecraft:raw_iron").orElseThrow();
        var ironOre = registry.profile("minecraft:iron_ore").orElseThrow();
        var rawIronBlock = registry.profile("minecraft:raw_iron_block").orElseThrow();
        var rawCopper = registry.profile("minecraft:raw_copper").orElseThrow();
        var copperOre = registry.profile("minecraft:copper_ore").orElseThrow();
        var goldOre = registry.profile("minecraft:gold_ore").orElseThrow();
        var rawSilver = registry.profile("alltheores:raw_silver").orElseThrow();
        var rawLead = registry.profile("alltheores:raw_lead").orElseThrow();
        var uraniumOre = registry.profile("alltheores:uranium_ore").orElseThrow();

        // Tier 0: Base dry (no upgrade, no chemical)
        var base = OreProcessing.resolve(registry, rawIron, MachineKind.DECOMPOSER, false, 0,
                OreProcessing.LeachingMode.AUTO, null, k -> 0L).orElseThrow();
        assertEquals(OreProcessing.Tier.BASE, base.tier());
        assertEquals(Map.of(), base.inputs());
        assertEquals(Map.of(IRON, 1_000L), base.outputs());
        assertEquals(rawIron.decompositionEnergy(), base.energy());

        // Tier 1: Mechanical Enrichment Upgrade only -> 1.5x Raw / 2.5x Ore / +50% FE
        var mechRaw = OreProcessing.resolve(registry, rawIron, MachineKind.DECOMPOSER, true, 0,
                OreProcessing.LeachingMode.AUTO, null, k -> 0L).orElseThrow();
        assertEquals(OreProcessing.Tier.MECHANICAL, mechRaw.tier());
        assertEquals(Map.of(), mechRaw.inputs());
        assertEquals(Map.of(IRON, 1_500L), mechRaw.outputs());
        assertEquals(rawIron.decompositionEnergy() * 150L / 100L, mechRaw.energy());

        var mechOre = OreProcessing.resolve(registry, ironOre, MachineKind.DECOMPOSER, true, 0,
                OreProcessing.LeachingMode.AUTO, null, k -> 0L).orElseThrow();
        assertEquals(OreProcessing.Tier.MECHANICAL, mechOre.tier());
        assertEquals(Map.of(IRON, 2_500L), mechOre.outputs());

        // Compact Decomposer NEVER uses O₂, HCl, or H₂SO₄ even when reagents are stocked and AUTO/OXYGEN is passed.
        MatterInventory store = new MatterInventory(1_000_000L);
        assertTrue(store.apply(Map.of(), Map.of(
                OreProcessing.OXYGEN, 10_000L,
                OreProcessing.HYDROGEN_CHLORIDE, 10_000L,
                OreProcessing.SULFURIC_ACID, 10_000L
        )));

        var compactDry = OreProcessing.resolve(registry, rawIron, MachineKind.DECOMPOSER, false, 0,
                OreProcessing.LeachingMode.AUTO, store, k -> 0L).orElseThrow();
        assertEquals(OreProcessing.Tier.BASE, compactDry.tier());
        assertEquals(Map.of(), compactDry.inputs());
        assertEquals(Map.of(IRON, 1_000L), compactDry.outputs());

        var compactUpgradeOnly = OreProcessing.resolve(registry, rawIron, MachineKind.DECOMPOSER, true, 0,
                OreProcessing.LeachingMode.OXYGEN, store, k -> 0L).orElseThrow();
        assertEquals(OreProcessing.Tier.MECHANICAL, compactUpgradeOnly.tier());
        assertEquals(Map.of(), compactUpgradeOnly.inputs());
        assertEquals(Map.of(IRON, 1_500L), compactUpgradeOnly.outputs());

        var compactCopperOre = OreProcessing.resolve(registry, copperOre, MachineKind.DECOMPOSER, true, 0,
                OreProcessing.LeachingMode.AUTO, store, k -> 0L).orElseThrow();
        assertEquals(OreProcessing.Tier.MECHANICAL, compactCopperOre.tier());
        assertEquals(Map.of(), compactCopperOre.inputs());
        assertEquals(Map.of(COPPER, 2_500L), compactCopperOre.outputs());

        // Tier 2: Industrial Decomposer Field 1 -> Oxygen (even with Upgrade installed -> non-stacking! 2.0x Raw / 3.0x Ore)
        var o2RawIron = OreProcessing.resolve(registry, rawIron, MachineKind.INDUSTRIAL_DECOMPOSER, true, 1,
                OreProcessing.LeachingMode.AUTO, store, k -> 0L).orElseThrow();
        assertEquals(OreProcessing.Tier.OXYGEN, o2RawIron.tier());
        assertEquals(Map.of(OreProcessing.OXYGEN, 250L), o2RawIron.inputs());
        assertEquals(Map.of(IRON, 2_000L), o2RawIron.outputs());

        var o2CopperOre = OreProcessing.resolve(registry, copperOre, MachineKind.INDUSTRIAL_DECOMPOSER, true, 1,
                OreProcessing.LeachingMode.AUTO, store, k -> 0L).orElseThrow();
        assertEquals(OreProcessing.Tier.OXYGEN, o2CopperOre.tier());
        assertEquals(Map.of(COPPER, 3_000L), o2CopperOre.outputs());

        var o2GoldOre = OreProcessing.resolve(registry, goldOre, MachineKind.INDUSTRIAL_DECOMPOSER, true, 1,
                OreProcessing.LeachingMode.AUTO, store, k -> 0L).orElseThrow();
        assertEquals(OreProcessing.Tier.OXYGEN, o2GoldOre.tier());
        assertEquals(Map.of(GOLD, 3_000L), o2GoldOre.outputs());

        // Tier 3: Industrial Decomposer Field 4 -> HCl (2.5x Raw / 4.0x Ore + trace byproducts)
        var hclRawCopper = OreProcessing.resolve(registry, rawCopper, MachineKind.INDUSTRIAL_DECOMPOSER, true, 4,
                OreProcessing.LeachingMode.AUTO, store, k -> 0L).orElseThrow();
        assertEquals(OreProcessing.Tier.HCL, hclRawCopper.tier());
        assertEquals(Map.of(OreProcessing.HYDROGEN_CHLORIDE, 250L), hclRawCopper.inputs());
        assertEquals(Map.of(COPPER, 2_500L, GOLD, 100L), hclRawCopper.outputs());

        var hclIronOre = OreProcessing.resolve(registry, ironOre, MachineKind.INDUSTRIAL_DECOMPOSER, false, 4,
                OreProcessing.LeachingMode.AUTO, store, k -> 0L).orElseThrow();
        assertEquals(OreProcessing.Tier.HCL, hclIronOre.tier());
        assertEquals(Map.of(IRON, 4_000L, NICKEL, 125L, SILICA, 125L), hclIronOre.outputs());

        // Tier 4: Industrial Decomposer Field 8 -> Sulfuric Acid (3.0x Raw / 5.0x Ore + rich byproducts)
        var acidIronOre = OreProcessing.resolve(registry, ironOre, MachineKind.INDUSTRIAL_DECOMPOSER, true, 8,
                OreProcessing.LeachingMode.AUTO, store, k -> 0L).orElseThrow();
        assertEquals(OreProcessing.Tier.SULFURIC_ACID, acidIronOre.tier());
        assertEquals(Map.of(OreProcessing.SULFURIC_ACID, 250L), acidIronOre.inputs());
        assertEquals(Map.of(IRON, 5_000L, NICKEL, 250L, SILICA, 250L), acidIronOre.outputs());

        var acidGoldOre = OreProcessing.resolve(registry, goldOre, MachineKind.INDUSTRIAL_DECOMPOSER, false, 8,
                OreProcessing.LeachingMode.AUTO, store, k -> 0L).orElseThrow();
        assertEquals(Map.of(GOLD, 5_000L, SILVER, 250L, SILICA, 250L), acidGoldOre.outputs());

        var acidRawSilver = OreProcessing.resolve(registry, rawSilver, MachineKind.INDUSTRIAL_DECOMPOSER, false, 8,
                OreProcessing.LeachingMode.AUTO, store, k -> 0L).orElseThrow();
        assertEquals(Map.of(SILVER, 3_000L, LEAD, 250L), acidRawSilver.outputs());

        var acidRawLead = OreProcessing.resolve(registry, rawLead, MachineKind.INDUSTRIAL_DECOMPOSER, false, 8,
                OreProcessing.LeachingMode.AUTO, store, k -> 0L).orElseThrow();
        assertEquals(Map.of(LEAD, 3_000L, SILVER, 250L), acidRawLead.outputs());

        var acidUraniumOre = OreProcessing.resolve(registry, uraniumOre, MachineKind.INDUSTRIAL_DECOMPOSER, false, 8,
                OreProcessing.LeachingMode.AUTO, store, k -> 0L).orElseThrow();
        assertEquals(Map.of(SubstanceKey.of("rematter:uranium", Phase.SOLID), 5_000L, LEAD, 250L, SILICA, 250L),
                acidUraniumOre.outputs());

        // Mineral / gem / chemistry / debris ore blocks scale moderately on 1.5x -> 2x -> 2.5x -> 3x without metal byproducts
        var ancientDebris = registry.profile("minecraft:ancient_debris").orElseThrow();
        var netherium = SubstanceKey.of("rematter:netherium", Phase.SOLID);
        assertEquals(Map.of(netherium, 1_500L), OreProcessing.resolve(registry, ancientDebris,
                MachineKind.DECOMPOSER, true, 0, OreProcessing.LeachingMode.AUTO, store, k -> 0L).orElseThrow().outputs());
        assertEquals(Map.of(netherium, 2_000L), OreProcessing.resolve(registry, ancientDebris,
                MachineKind.INDUSTRIAL_DECOMPOSER, true, 1, OreProcessing.LeachingMode.AUTO, store, k -> 0L).orElseThrow().outputs());
        assertEquals(Map.of(netherium, 2_500L), OreProcessing.resolve(registry, ancientDebris,
                MachineKind.INDUSTRIAL_DECOMPOSER, true, 4, OreProcessing.LeachingMode.AUTO, store, k -> 0L).orElseThrow().outputs());
        assertEquals(Map.of(netherium, 3_000L), OreProcessing.resolve(registry, ancientDebris,
                MachineKind.INDUSTRIAL_DECOMPOSER, true, 8, OreProcessing.LeachingMode.AUTO, store, k -> 0L).orElseThrow().outputs());

        var redstoneOre = registry.profile("minecraft:redstone_ore").orElseThrow();
        var arcanium = SubstanceKey.of("rematter:arcanium", Phase.SOLID);
        assertEquals(Map.of(arcanium, 3_000L, SILICA, 3_000L), OreProcessing.resolve(registry, redstoneOre,
                MachineKind.INDUSTRIAL_DECOMPOSER, false, 8, OreProcessing.LeachingMode.AUTO, store, k -> 0L).orElseThrow().outputs());

        // Exact 9x parity for RAW_BLOCK vs RAW across EVERY tier and machine kind (outputs, byproducts, and reagent cost)
        for (var machineKind : java.util.List.of(MachineKind.DECOMPOSER, MachineKind.INDUSTRIAL_DECOMPOSER)) {
            for (int field : new int[]{0, 4, 8}) {
                for (var mode : OreProcessing.LeachingMode.values()) {
                    var single = OreProcessing.resolve(registry, rawIron, machineKind, true, field, mode, store, k -> 0L).orElseThrow();
                    var block = OreProcessing.resolve(registry, rawIronBlock, machineKind, true, field, mode, store, k -> 0L).orElseThrow();
                    assertEquals(single.tier(), block.tier());
                    assertEquals(single.restriction(), block.restriction());
                    single.inputs().forEach((k, v) -> assertEquals(v * 9L, block.inputs().get(k)));
                    single.outputs().forEach((k, v) -> assertEquals(v * 9L, block.outputs().get(k)));
                    assertEquals(single.outputs().keySet(), block.outputs().keySet());
                }
            }
        }
    }

    @Test
    void leachingModesRespectNetworkReservesAndExplicitRestrictions() {
        ChemistryRegistry registry = ShippedChemistry.standalone();
        var rawIron = registry.profile("minecraft:raw_iron").orElseThrow();
        MatterInventory store = new MatterInventory(100_000L);
        assertTrue(store.apply(Map.of(), Map.of(
                OreProcessing.OXYGEN, 250L,
                OreProcessing.HYDROGEN_CHLORIDE, 250L,
                OreProcessing.SULFURIC_ACID, 250L
        )));

        // Reserve protects H₂SO₄ and HCl -> AUTO falls back cleanly to O₂
        var reserveAcidAndHcl = OreProcessing.resolve(registry, rawIron, MachineKind.INDUSTRIAL_DECOMPOSER, true, 8,
                OreProcessing.LeachingMode.AUTO, store,
                k -> (k.equals(OreProcessing.SULFURIC_ACID) || k.equals(OreProcessing.HYDROGEN_CHLORIDE)) ? 100L : 0L).orElseThrow();
        assertEquals(OreProcessing.Tier.OXYGEN, reserveAcidAndHcl.tier());

        // Reserve on O₂ too -> AUTO falls back to MECHANICAL Upgrade
        var allReservedWithUpgrade = OreProcessing.resolve(registry, rawIron, MachineKind.INDUSTRIAL_DECOMPOSER, true, 8,
                OreProcessing.LeachingMode.AUTO, store, k -> 100L).orElseThrow();
        assertEquals(OreProcessing.Tier.MECHANICAL, allReservedWithUpgrade.tier());

        // Mode OFF ignores chemicals completely on Industrial Decomposer (both with and without upgrade)
        var offModeWithUpgrade = OreProcessing.resolve(registry, rawIron, MachineKind.INDUSTRIAL_DECOMPOSER, true, 8,
                OreProcessing.LeachingMode.OFF, store, k -> 0L).orElseThrow();
        assertEquals(OreProcessing.Tier.MECHANICAL, offModeWithUpgrade.tier());
        assertEquals(Map.of(), offModeWithUpgrade.inputs());

        var offModeBase = OreProcessing.resolve(registry, rawIron, MachineKind.INDUSTRIAL_DECOMPOSER, false, 8,
                OreProcessing.LeachingMode.OFF, store, k -> 0L).orElseThrow();
        assertEquals(OreProcessing.Tier.BASE, offModeBase.tier());
        assertEquals(Map.of(), offModeBase.inputs());

        // Explicit H₂SO₄ on Field 4 returns requires_field restriction (no silent fallback)
        var tooLowField = OreProcessing.resolve(registry, rawIron, MachineKind.INDUSTRIAL_DECOMPOSER, true, 4,
                OreProcessing.LeachingMode.SULFURIC_ACID, store, k -> 0L).orElseThrow();
        assertEquals(OreProcessing.Tier.SULFURIC_ACID, tooLowField.tier());
        assertEquals("requires_field", tooLowField.restriction());

        // Explicit OXYGEN on Industrial Decomposer with empty store STILL demands 250 OXYGEN (MachineOperations readiness pauses)
        MatterInventory emptyStore = new MatterInventory(100_000L);
        var explicitMissing = OreProcessing.resolve(registry, rawIron, MachineKind.INDUSTRIAL_DECOMPOSER, true, 1,
                OreProcessing.LeachingMode.OXYGEN, emptyStore, k -> 0L).orElseThrow();
        assertEquals(OreProcessing.Tier.OXYGEN, explicitMissing.tier());
        assertEquals(Map.of(OreProcessing.OXYGEN, 250L), explicitMissing.inputs());
        assertEquals("", explicitMissing.restriction());

        // Passing OXYGEN to compact Decomposer clamps strictly to OFF (MECHANICAL with upgrade, empty chemical inputs)
        var compactClamped = OreProcessing.resolve(registry, rawIron, MachineKind.DECOMPOSER, true, 0,
                OreProcessing.LeachingMode.OXYGEN, emptyStore, k -> 0L).orElseThrow();
        assertEquals(OreProcessing.Tier.MECHANICAL, compactClamped.tier());
        assertEquals(Map.of(), compactClamped.inputs());
        assertEquals("", compactClamped.restriction());
    }

    @Test
    void configurationCardRoundTripsIndustrialLeachingAndClampsCompactDecomposer() {
        var indSetup = new ConfigurationCardData.MachineSetup(
                MachineKind.INDUSTRIAL_DECOMPOSER, 0, RedstoneMode.IGNORED,
                false, false, false, false, "", MachineSettings.DEFAULT,
                MachineSoundLevel.HIGH, null, false, false, OreProcessing.LeachingMode.HCL);
        var restoredInd = ConfigurationCardData.fromMachine(indSetup).machineSetup().orElseThrow();
        assertEquals(OreProcessing.LeachingMode.HCL, restoredInd.leachingMode());

        var compactSetup = new ConfigurationCardData.MachineSetup(
                MachineKind.DECOMPOSER, 0, RedstoneMode.IGNORED,
                false, false, false, false, "", MachineSettings.DEFAULT,
                MachineSoundLevel.HIGH, null, false, false, OreProcessing.LeachingMode.OXYGEN);
        var card = ConfigurationCardData.fromMachine(compactSetup);
        assertFalse(card.copyTag().contains("leaching_mode"));
        assertEquals(OreProcessing.LeachingMode.OFF, card.machineSetup().orElseThrow().leachingMode());
    }

    @Test
    void standaloneAcidAndHclChemicalChainsLoadWithoutExternalModRequirements() {
        ChemistryRegistry vanillaPlusRematter = ShippedChemistry.load(
                mod -> mod.equals("minecraft") || mod.equals("rematter"),
                ShippedChemistry.MAIN_RESOURCES);

        for (String processPath : Set.of(
                "salt_electrolysis",
                "hydrogen_chloride_synthesis",
                "sulfur_dioxide_synthesis",
                "sulfur_trioxide_synthesis",
                "sulfuric_acid_synthesis"
        )) {
            var recipe = vanillaPlusRematter.recipe(SubstanceId.parse("rematter:" + processPath))
                    .orElseThrow(() -> new AssertionError("Expected standalone process: " + processPath));
            assertNotEquals(ProcessType.TRANSMUTATION, recipe.type());
            assertEquals(vanillaPlusRematter.elementAmounts(recipe.inputs()),
                    vanillaPlusRematter.elementAmounts(recipe.outputs()), processPath);
        }
        assertEquals(4, vanillaPlusRematter.recipe(SubstanceId.parse("rematter:salt_electrolysis")).orElseThrow().minField());
        assertEquals(0, vanillaPlusRematter.recipe(SubstanceId.parse("rematter:hydrogen_chloride_synthesis")).orElseThrow().minField());
        assertEquals(0, vanillaPlusRematter.recipe(SubstanceId.parse("rematter:sulfuric_acid_synthesis")).orElseThrow().minField());
        assertTrue(vanillaPlusRematter.recipe(SubstanceId.parse("rematter:sulfuric_acid_synthesis")).orElseThrow()
                .outputs().containsKey(OreProcessing.SULFURIC_ACID));
    }

    @Test
    void baseTierAndBoundedDocumentsPreventArithmeticOverflows() {
        var extremeProfile = new MaterialProfile(
                "example:extreme_ore", 1,
                Map.of(IRON, Long.MAX_VALUE),
                Long.MAX_VALUE, Long.MAX_VALUE, ChemistryDocuments.MAX_PROFILE_TICKS);
        ChemistryRegistry reg = ChemistryFixtures.copyOf(BuiltinChemistry.create())
                .addProfile(extremeProfile)
                .build();
        var plan = OreProcessing.resolve(reg, extremeProfile, MachineKind.DECOMPOSER, false, 0,
                OreProcessing.LeachingMode.OFF, new MatterInventory(1L), k -> 0L).orElseThrow();
        assertEquals(OreProcessing.Tier.BASE, plan.tier());
        assertEquals(Map.of(IRON, Long.MAX_VALUE), plan.outputs());
        assertEquals(Long.MAX_VALUE, plan.energy());
        assertEquals(Integer.MAX_VALUE - 3, ResearchService.analysisTicks(extremeProfile));

        var okJson = JsonParser.parseString(String.format(java.util.Locale.ROOT,
                "{\"item\":\"example:extreme_ore\",\"matter\":[{\"substance\":\"rematter:iron\",\"phase\":\"solid\",\"amount\":%d}],\"decomposition_energy\":%d,\"synthesis_energy\":%d,\"ticks\":%d}",
                ChemistryDocuments.MAX_MATTER_TOTAL, ChemistryDocuments.MAX_PROFILE_ENERGY,
                ChemistryDocuments.MAX_PROFILE_ENERGY, ChemistryDocuments.MAX_PROFILE_TICKS)).getAsJsonObject();
        assertEquals(ChemistryDocuments.MAX_PROFILE_TICKS, ChemistryDocuments.materialProfile(okJson).ticks());

        var badTicks = JsonParser.parseString(String.format(java.util.Locale.ROOT,
                "{\"item\":\"example:bad\",\"matter\":[{\"substance\":\"rematter:iron\",\"phase\":\"solid\",\"amount\":1000}],\"decomposition_energy\":100,\"synthesis_energy\":200,\"ticks\":%d}",
                ChemistryDocuments.MAX_PROFILE_TICKS + 1)).getAsJsonObject();
        assertThrows(IllegalArgumentException.class, () -> ChemistryDocuments.materialProfile(badTicks));

        var badEnergy = JsonParser.parseString(String.format(java.util.Locale.ROOT,
                "{\"item\":\"example:bad\",\"matter\":[{\"substance\":\"rematter:iron\",\"phase\":\"solid\",\"amount\":1000}],\"decomposition_energy\":%d,\"synthesis_energy\":200,\"ticks\":100}",
                ChemistryDocuments.MAX_PROFILE_ENERGY + 1L)).getAsJsonObject();
        assertThrows(IllegalArgumentException.class, () -> ChemistryDocuments.materialProfile(badEnergy));

        var badMatter = JsonParser.parseString(String.format(java.util.Locale.ROOT,
                "{\"item\":\"example:bad\",\"matter\":[{\"substance\":\"rematter:iron\",\"phase\":\"solid\",\"amount\":%d},{\"substance\":\"rematter:copper\",\"phase\":\"solid\",\"amount\":1}],\"decomposition_energy\":100,\"synthesis_energy\":200,\"ticks\":100}",
                ChemistryDocuments.MAX_MATTER_TOTAL)).getAsJsonObject();
        assertThrows(IllegalArgumentException.class, () -> ChemistryDocuments.materialProfile(badMatter));
    }
}
