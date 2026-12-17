package dev.latrox.rematter.chemistry;

import dev.latrox.rematter.automation.AutomationRecipeCatalogue;
import dev.latrox.rematter.content.MachineKind;
import dev.latrox.rematter.network.CatalogWireCodec;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Verifies canonical synthesis unification, mod-priority fallback, migration aliases, and decomposer retention. */
class SynthesisUnifierTest {
    @Test
    void shippedCatalogueUnifiesCrossModDuplicatesUsingReForgingPriorityWhileRetainingAllDecomposerProfiles() {
        ChemistryRegistry unified = ShippedChemistry.standalone();
        ChemistryRegistry raw = ShippedChemistry.loadUnunified(ShippedChemistry.MAIN_RESOURCES);

        assertTrue(raw.synthesisPolicy().entries().size() > unified.synthesisPolicy().entries().size() + 150,
                "Expected >150 duplicate cross-mod synthesis entries to collapse");
        assertEquals(raw.profiles().size(), unified.profiles().size(),
                "Unification must never remove Decomposer or Analyzer profiles");

        // Canonical winners matching default priority (minecraft -> resourceunified -> alltheores -> mekanism -> ae2 -> ... -> rematter -> jaopca)
        assertTrue(unified.synthesisPolicy().allowsItem("resourceunified:copper_dust"));
        assertTrue(unified.synthesisPolicy().allowsItem("resourceunified:iron_dust"));
        assertTrue(unified.synthesisPolicy().allowsItem("resourceunified:gold_dust"));
        assertTrue(unified.synthesisPolicy().allowsItem("resourceunified:steel_ingot"));
        assertTrue(unified.synthesisPolicy().allowsItem("resourceunified:tin_ingot"));
        assertTrue(unified.synthesisPolicy().allowsItem("resourceunified:lead_ingot"));
        assertTrue(unified.synthesisPolicy().allowsItem("resourceunified:silver_ingot"));
        assertTrue(unified.synthesisPolicy().allowsItem("resourceunified:quartz_dust"));
        assertTrue(unified.synthesisPolicy().allowsItem("resourceunified:silicon"));
        assertTrue(unified.synthesisPolicy().allowsItem("ae2:ender_dust"));
        assertTrue(unified.synthesisPolicy().allowsItem("resourceunified:salt_dust"));
        assertTrue(unified.synthesisPolicy().allowsItem("resourceunified:glowstone_block"));

        // Non-canonical duplicates are hidden from synthesis, remain in Decomposer, and alias to canonical target.
        for (var entry : Map.ofEntries(
                Map.entry("alltheores:copper_dust", "resourceunified:copper_dust"),
                Map.entry("rematter:copper_dust", "resourceunified:copper_dust"),
                Map.entry("mekanism:dust_iron", "resourceunified:iron_dust"),
                Map.entry("oritech:steel_ingot", "resourceunified:steel_ingot"),
                Map.entry("mekanism:dust_quartz", "resourceunified:quartz_dust"),
                Map.entry("enderio:powdered_quartz", "resourceunified:quartz_dust"),
                Map.entry("ae2:silicon", "resourceunified:silicon"),
                Map.entry("enderio:silicon", "resourceunified:silicon"),
                Map.entry("stellaris:silicon", "resourceunified:silicon"),
                Map.entry("rematter:ender_pearl_powder", "ae2:ender_dust"),
                Map.entry("alltheores:salt_dust", "resourceunified:salt_dust"),
                Map.entry("bakeries:salt", "resourceunified:salt_dust"),
                Map.entry("croptopia:salt", "resourceunified:salt_dust"),
                Map.entry("mekanism:salt", "resourceunified:salt_dust"),
                Map.entry("nautec:salt", "resourceunified:salt_dust"),
                Map.entry("refurbished_furniture:sea_salt", "resourceunified:salt_dust"),
                Map.entry("jaopca:storage_blocks.glowstone", "resourceunified:glowstone_block")
        ).entrySet()) {
            assertTrue(unified.profile(entry.getKey()).isPresent(), "Decomposer must retain " + entry.getKey());
            assertFalse(unified.synthesisPolicy().allowsItem(entry.getKey()), "Duplicate must not be offered: " + entry.getKey());
            assertEquals(entry.getValue(), unified.synthesisPolicy().canonicalTarget(entry.getKey()), entry.getKey());
        }
        assertTrue(unified.profile("croptopia:salt_ore").isPresent());
        assertFalse(unified.synthesisPolicy().allowsItem("croptopia:salt_ore"));
        assertTrue(unified.profile("resourceunified:ender_pearl_dust").isPresent());
        assertEquals(9, unified.profile("resourceunified:ender_pearl_dust").orElseThrow().itemCount());
        assertFalse(unified.synthesisPolicy().allowsItem("resourceunified:ender_pearl_dust"));

        // Distinct natural materials are never collapsed together.
        for (String distinct : List.of(
                "minecraft:oak_log", "minecraft:birch_log", "minecraft:spruce_log",
                "minecraft:stone", "minecraft:cobblestone", "minecraft:deepslate", "minecraft:cobbled_deepslate",
                "minecraft:sand", "minecraft:sandstone", "minecraft:glass", "minecraft:gravel",
                "minecraft:glowstone", "resourceunified:glowstone_block",
                "minecraft:white_wool", "minecraft:red_wool", "minecraft:blue_wool",
                "minecraft:red_dye", "minecraft:blue_dye", "minecraft:magenta_dye")) {
            assertTrue(unified.synthesisPolicy().allowsItem(distinct), "Distinct natural item must stay synthesizable: " + distinct);
        }

        // Compact & industrial synthesizer policy and Automation expose only the canonical copper dust.
        for (MachineKind kind : List.of(MachineKind.SYNTHESIZER, MachineKind.INDUSTRIAL_SYNTHESIZER)) {
            assertTrue(unified.synthesisPolicy().allowsMachine("resourceunified:copper_dust", kind.id()), kind.id());
            assertFalse(unified.synthesisPolicy().allowsMachine("alltheores:copper_dust", kind.id()), kind.id());
            assertFalse(unified.synthesisPolicy().allowsMachine("rematter:copper_dust", kind.id()), kind.id());
            assertFalse(unified.synthesisPolicy().allowsMachine("mekanism:dust_copper", kind.id()), kind.id());
        }

        var automationIds = AutomationRecipeCatalogue.chemistry(unified, id -> true, id -> true).stream()
                .map(r -> r.id()).collect(java.util.stream.Collectors.toSet());
        assertTrue(automationIds.contains("rematter:automation/synthesize_item/resourceunified/copper_dust"));
        assertFalse(automationIds.contains("rematter:automation/synthesize_item/alltheores/copper_dust"));
        assertFalse(automationIds.contains("rematter:automation/synthesize_item/rematter/copper_dust"));
        assertTrue(automationIds.contains("rematter:automation/decompose_item/rematter/copper_dust"));
        assertTrue(automationIds.contains("rematter:automation/decompose_item/resourceunified/copper_dust"));

        // The previous 131,072 byte budget for 11,841 profiles allowed 11.07 bytes each.
        // Include all metadata in the per-profile budget and retain two thirds of the packet for packs.
        byte[] encoded = CatalogWireCodec.encode(unified);
        assertTrue(encoded.length <= unified.profiles().size() * 11
                        && encoded.length < CatalogWireCodec.MAX_COMPRESSED_BYTES / 3,
                "Encoded catalogue grew unexpectedly: " + encoded.length + " bytes");
    }

    @Test
    void packsWithoutReSourceFallBackCleanlyToAllTheOresMekanismAndAe2() {
        ChemistryRegistry withoutReSource = ShippedChemistry.load(
                mod -> !mod.equals("resourceunified"), true, ShippedChemistry.MAIN_RESOURCES);
        assertTrue(withoutReSource.profiles().stream().noneMatch(p -> p.itemId().startsWith("resourceunified:")));
        assertTrue(withoutReSource.synthesisPolicy().allowsItem("alltheores:copper_dust"));
        assertTrue(withoutReSource.synthesisPolicy().allowsItem("alltheores:steel_ingot"));
        assertTrue(withoutReSource.synthesisPolicy().allowsItem("mekanism:dust_quartz"));
        assertTrue(withoutReSource.synthesisPolicy().allowsItem("ae2:silicon"));
        assertTrue(withoutReSource.synthesisPolicy().allowsItem("alltheores:salt_dust"));
        assertTrue(withoutReSource.synthesisPolicy().allowsItem("jaopca:storage_blocks.glowstone"));
        assertEquals("alltheores:copper_dust", withoutReSource.synthesisPolicy().canonicalTarget("rematter:copper_dust"));
        assertEquals("mekanism:dust_quartz", withoutReSource.synthesisPolicy().canonicalTarget("enderio:powdered_quartz"));
        assertEquals("ae2:silicon", withoutReSource.synthesisPolicy().canonicalTarget("enderio:silicon"));
    }

    @Test
    void reSourceUnifiedPacksWithoutAllTheOresOrJaopcaServeCanonicalTargetsAndProtectOriginals() {
        ChemistryRegistry reSourcePack = ShippedChemistry.load(
                mod -> !mod.equals("alltheores") && !mod.equals("jaopca"), true, ShippedChemistry.MAIN_RESOURCES);

        assertTrue(reSourcePack.profiles().stream().noneMatch(p -> p.itemId().startsWith("alltheores:") || p.itemId().startsWith("jaopca:")));
        assertTrue(reSourcePack.profiles().stream().noneMatch(p ->
                p.itemId().startsWith("resourceunified:lumivex") || p.itemId().startsWith("resourceunified:rhevon")));

        for (String canonical : List.of(
                "resourceunified:peridot_gem", "resourceunified:ruby_gem", "resourceunified:sapphire_gem",
                "resourceunified:cinnabar_gem", "resourceunified:sulfur_dust", "resourceunified:salt_dust",
                "resourceunified:fluorite_gem", "resourceunified:graphite_ingot", "resourceunified:diamond_dust",
                "resourceunified:bronze_ingot", "resourceunified:steel_ingot", "resourceunified:brass_ingot",
                "resourceunified:electrum_ingot", "resourceunified:invar_ingot", "resourceunified:lumium_ingot",
                "resourceunified:signalum_ingot", "resourceunified:enderium_ingot", "resourceunified:silicon")) {
            assertTrue(reSourcePack.synthesisPolicy().allowsItem(canonical), "Expected canonical ReSource output: " + canonical);
        }

        // Manufactured forms and single-mod signature outputs stay recovery-only on resourceunified.
        for (String recoveryOnly : List.of(
                "resourceunified:iron_plate", "resourceunified:steel_gear", "resourceunified:copper_wire",
                "resourceunified:aluminum_rod", "resourceunified:tin_ore", "resourceunified:raw_silver",
                "resourceunified:coal_dust", "resourceunified:ender_pearl_dust",
                "resourceunified:manasteel_ingot", "resourceunified:dark_steel_ingot", "resourceunified:adamant_ingot",
                "resourceunified:boron_ingot", "resourceunified:titanium_ingot", "resourceunified:amber_gem")) {
            assertTrue(reSourcePack.profile(recoveryOnly).isPresent(), "Expected recovery profile: " + recoveryOnly);
            assertFalse(reSourcePack.synthesisPolicy().allowsItem(recoveryOnly), "Must remain non-synthesizable: " + recoveryOnly);
        }

        // Native single-mod signature materials retain their own synthesis rules without resourceunified takeover.
        assertFalse(reSourcePack.synthesisPolicy().allowsItem("botania:manasteel_ingot"));
        assertTrue(reSourcePack.synthesisPolicy().allowsItem("enderio:dark_steel_ingot"));
        assertTrue(reSourcePack.synthesisPolicy().allowsItem("oritech:adamant_ingot"));
        assertTrue(reSourcePack.synthesisPolicy().allowsItem("colossal_reactors:boron_ingot"));
        assertTrue(reSourcePack.synthesisPolicy().allowsItem("stellaris:titanium_ingot"));
        assertTrue(reSourcePack.synthesisPolicy().allowsItem("thaumaturge:amber"));
        // 9x salt block parity with resourceunified:salt_dust
        assertEquals(ChemistryFixtures.matterFor(reSourcePack.profile("resourceunified:salt_dust").orElseThrow(), 9),
                reSourcePack.profile("resourceunified:salt_block").orElseThrow().matter());
    }

    @Test
    void standaloneModWithoutExternalModsFallsBackCleanlyToReMatterPowders() {
        ChemistryRegistry vanillaOnly = ShippedChemistry.load(mod -> mod.equals("minecraft") || mod.equals("rematter"),
                true, ShippedChemistry.MAIN_RESOURCES);
        for (String dust : List.of("rematter:copper_dust", "rematter:iron_dust", "rematter:gold_dust",
                "rematter:ender_pearl_powder")) {
            assertTrue(vanillaOnly.synthesisPolicy().allowsItem(dust), "Standalone fallback must keep " + dust);
        }
        for (String workshopPowder : List.of("rematter:diamond_powder", "rematter:lapis_dust",
                "rematter:emerald_dust", "rematter:amethyst_dust")) {
            assertFalse(vanillaOnly.synthesisPolicy().allowsItem(workshopPowder), "Workshop powder stays recovery-only: " + workshopPowder);
        }
        assertTrue(vanillaOnly.synthesisPolicy().canonicalAliases().isEmpty());
    }

    @Test
    void disablingUnificationRestoresAllDuplicateOutputs() {
        var allowed = Map.of(
                "alltheores:copper_dust", SynthesisCategory.RAW_MATERIAL,
                "mekanism:dust_copper", SynthesisCategory.RAW_MATERIAL,
                "rematter:copper_dust", SynthesisCategory.RAW_MATERIAL);
        var reqs = Map.of(
                "alltheores:copper_dust", SynthesisRequirement.DEFAULT,
                "mekanism:dust_copper", SynthesisRequirement.DEFAULT,
                "rematter:copper_dust", SynthesisRequirement.DEFAULT);
        var groups = Map.of(
                "alltheores:copper_dust", "dust:copper",
                "mekanism:dust_copper", "dust:copper",
                "rematter:copper_dust", "dust:copper");

        var disabled = SynthesisUnifier.apply(allowed, reqs, groups, false, SynthesisConfig.DEFAULT_MOD_PRIORITY);
        assertEquals(allowed.keySet(), disabled.allowed().keySet());
        assertTrue(disabled.aliases().isEmpty());

        var customPriority = SynthesisUnifier.apply(allowed, reqs, groups, true, List.of("mekanism", "alltheores"));
        assertEquals(Set.of("mekanism:dust_copper"), customPriority.allowed().keySet());
        assertEquals("mekanism:dust_copper", customPriority.aliases().get("alltheores:copper_dust"));
        assertEquals("mekanism:dust_copper", customPriority.aliases().get("rematter:copper_dust"));
    }
}
