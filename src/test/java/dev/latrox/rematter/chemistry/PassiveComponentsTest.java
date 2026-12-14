package dev.latrox.rematter.chemistry;

import com.google.gson.JsonParser;
import dev.latrox.rematter.data.ChemistryDocuments;
import dev.latrox.rematter.network.CatalogWireCodec;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.zip.DeflaterOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class PassiveComponentsTest {
    @Test
    void defaultsMatchVerifiedShippedAllowlist() {
        Set<String> expected = Set.of(
                "quality_food:quality",
                "aquaculture:fish_weight",
                "aquaculture:fish_size",
                "starcatcher:caught_fish_info",
                "productivefarming:growth",
                "productivefarming:yield",
                "productivefarming:resistance",
                "productivefarming:mutability");
        assertEquals(expected, PassiveComponents.DEFAULTS);
        assertEquals(expected, BuiltinChemistry.create().passiveComponents());
        assertEquals(expected, ShippedChemistry.standalone().passiveComponents());
    }

    @Test
    void vanillaReMatterAndKnownStatefulComponentsAreStrictlyForbidden() {
        for (String forbidden : List.of(
                "minecraft:damage",
                "minecraft:enchantments",
                "minecraft:stored_enchantments",
                "minecraft:custom_data",
                "minecraft:block_entity_data",
                "minecraft:container",
                "minecraft:bundle_contents",
                "minecraft:potion_contents",
                "minecraft:custom_name",
                "rematter:matter_cell",
                "rematter:pressurized_canister",
                "rematter:wrench_mode",
                "aquaculture:rod_inventory",
                "starcatcher:bucketed_fish",
                "starcatcher:tackle_box_items",
                "starcatcher:tackle_box_skin",
                "starcatcher:bait",
                "starcatcher:hook",
                "starcatcher:bobber",
                "starcatcher:modifiers",
                "starcatcher:netherite_upgraded",
                "productivefarming:is_lit",
                "productivefarming:charges",
                "productivefarming:pollen_block",
                "productivefarming:color")) {
            assertTrue(PassiveComponents.isForbidden(forbidden), "Expected forbidden: " + forbidden);
            assertFalse(PassiveComponents.isValidAllowlistId(forbidden), "Must not allow: " + forbidden);
            assertFalse(PassiveComponents.isValidConfigEntry(forbidden), "Config must reject: " + forbidden);
            assertThrows(IllegalArgumentException.class, () -> PassiveComponents.validateAllowlistId(forbidden), forbidden);
            assertThrows(IllegalArgumentException.class,
                    () -> ChemistryRegistry.builder().addPassiveComponent(forbidden), forbidden);
        }

        // Invalid syntax and oversize IDs
        for (String bad : List.of("", "quality_food", "Quality:Foo", "mod:a:b", "mod:" + "a".repeat(125))) {
            assertFalse(PassiveComponents.isValidId(bad), "Expected invalid: " + bad);
            assertFalse(PassiveComponents.isValidAllowlistId(bad), "Expected invalid allowlist: " + bad);
            assertFalse(PassiveComponents.isValidBlockEntry(bad), "Expected invalid block entry: " + bad);
        }
        // Valid third-party passive component passes both allowlist and blocklist validation
        assertTrue(PassiveComponents.isValidAllowlistId("farmersdelight:freshness"));
        assertTrue(PassiveComponents.isValidConfigEntry("farmersdelight:freshness"));
        assertTrue(PassiveComponents.isValidBlockEntry("quality_food:quality"));
    }

    @Test
    void chemistryDocumentsValidatePassiveComponentFiles() {
        var valid = JsonParser.parseString("""
                {"schema_version":1,"components":["custom:grade","custom:origin"]}
                """).getAsJsonObject();
        assertEquals(Set.of("custom:grade", "custom:origin"), ChemistryDocuments.passiveComponents(valid));

        // Empty array, duplicate, forbidden, non-string all rejected
        assertThrows(IllegalArgumentException.class, () -> ChemistryDocuments.passiveComponents(
                JsonParser.parseString("""
                        {"schema_version":1,"components":[]}
                        """).getAsJsonObject()));
        assertThrows(IllegalArgumentException.class, () -> ChemistryDocuments.passiveComponents(
                JsonParser.parseString("""
                        {"schema_version":1,"components":["custom:grade","custom:grade"]}
                        """).getAsJsonObject()));
        assertThrows(IllegalArgumentException.class, () -> ChemistryDocuments.passiveComponents(
                JsonParser.parseString("""
                        {"schema_version":1,"components":["minecraft:custom_data"]}
                        """).getAsJsonObject()));
        assertThrows(IllegalArgumentException.class, () -> ChemistryDocuments.passiveComponents(
                JsonParser.parseString("""
                        {"schema_version":1,"components":["aquaculture:rod_inventory"]}
                        """).getAsJsonObject()));
        assertThrows(IllegalArgumentException.class, () -> ChemistryDocuments.passiveComponents(
                JsonParser.parseString("""
                        {"schema_version":1,"components":[123]}
                        """).getAsJsonObject()));
    }

    @Test
    void dataPackOverlayCanExtendAndDisablePassiveComponentGroups(@TempDir Path temp) throws Exception {
        Path addFile = temp.resolve("data/custom/rematter/passive_components/harvest.json");
        Files.createDirectories(addFile.getParent());
        Files.writeString(addFile, """
                {"schema_version":1,"components":["custom:harvest_tier"]}
                """, StandardCharsets.UTF_8);

        Path disableQuality = temp.resolve("data/rematter/rematter/passive_components/quality_food.json");
        Files.createDirectories(disableQuality.getParent());
        Files.writeString(disableQuality, """
                {"schema_version":1,"disabled":true}
                """, StandardCharsets.UTF_8);

        ChemistryRegistry loaded = ShippedChemistry.load(ShippedChemistry.MAIN_RESOURCES, temp);
        assertTrue(loaded.allowsPassiveComponent("custom:harvest_tier"));
        assertFalse(loaded.allowsPassiveComponent("quality_food:quality"));
        assertTrue(loaded.allowsPassiveComponent("aquaculture:fish_weight"));
        assertTrue(loaded.allowsPassiveComponent("starcatcher:caught_fish_info"));
        assertTrue(loaded.allowsPassiveComponent("productivefarming:growth"));
    }

    @Test
    void wireCodecRoundTripsAndRejectsDuplicateOrForbiddenPassiveComponents() throws Exception {
        ChemistryRegistry original = ChemistryFixtures.copyOf(ShippedChemistry.standalone())
                .addPassiveComponent("custom:harvest_tier")
                .build();
        ChemistryRegistry decoded = CatalogWireCodec.decode(CatalogWireCodec.encode(original));
        assertEquals(original.passiveComponents(), decoded.passiveComponents());
        assertTrue(decoded.allowsPassiveComponent("custom:harvest_tier"));
        assertTrue(decoded.allowsPassiveComponent("quality_food:quality"));

        // Wire payload with duplicate passive component is rejected
        byte[] dupWire = encodeEmptyWithPassive(List.of("custom:dup", "custom:dup"));
        assertThrows(IllegalArgumentException.class, () -> CatalogWireCodec.decode(dupWire));

        // Wire payload with forbidden passive component is rejected
        byte[] forbiddenWire = encodeEmptyWithPassive(List.of("minecraft:custom_data"));
        assertThrows(IllegalArgumentException.class, () -> CatalogWireCodec.decode(forbiddenWire));

        // Builder exceeding MAX_ENTRIES is rejected
        var builder = ChemistryRegistry.builder();
        for (int i = 0; i <= PassiveComponents.MAX_ENTRIES; i++) {
            builder.addPassiveComponent("custom:c" + i);
        }
        assertThrows(IllegalArgumentException.class, builder::build);

        // Real v15 wire payloads: negative count, MAX_ENTRIES+1, 129-char ID, invalid UTF-8, truncated last entry, trailing zlib bytes
        assertThrows(IllegalArgumentException.class, () -> CatalogWireCodec.decode(encodeRawWithPassiveCount(-1)));
        assertThrows(IllegalArgumentException.class, () -> CatalogWireCodec.decode(encodeRawWithPassiveCount(PassiveComponents.MAX_ENTRIES + 1)));
        List<String> oversizedList = new java.util.ArrayList<>(PassiveComponents.MAX_ENTRIES + 1);
        for (int i = 0; i <= PassiveComponents.MAX_ENTRIES; i++) oversizedList.add("custom:w" + i);
        assertThrows(IllegalArgumentException.class, () -> CatalogWireCodec.decode(encodeEmptyWithPassive(oversizedList)));
        assertThrows(IllegalArgumentException.class,
                () -> CatalogWireCodec.decode(encodeEmptyWithPassive(List.of("mod:" + "a".repeat(PassiveComponents.MAX_ID_LENGTH - 3)))));
        assertThrows(IllegalArgumentException.class, () -> CatalogWireCodec.decode(encodeInvalidUtf8Passive()));
        assertThrows(IllegalArgumentException.class, () -> CatalogWireCodec.decode(encodeTruncatedLastPassive()));

        byte[] validWire = CatalogWireCodec.encode(original);
        byte[] withTrailingCompressed = java.util.Arrays.copyOf(validWire, validWire.length + 1);
        withTrailingCompressed[validWire.length] = 0x42;
        assertThrows(IllegalArgumentException.class, () -> CatalogWireCodec.decode(withTrailingCompressed));
    }

    private static byte[] compressRaw(byte[] raw) throws Exception {
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        try (DeflaterOutputStream zip = new DeflaterOutputStream(compressed)) {
            zip.write(raw);
        }
        return compressed.toByteArray();
    }

    private static byte[] encodeRawWithPassiveCount(int declaredCount) throws Exception {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(raw)) {
            out.writeInt(CatalogWireCodec.VERSION);
            for (int i = 0; i < 7; i++) out.writeInt(0);
            out.writeInt(declaredCount);
        }
        return compressRaw(raw.toByteArray());
    }

    private static byte[] encodeInvalidUtf8Passive() throws Exception {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(raw)) {
            out.writeInt(CatalogWireCodec.VERSION);
            for (int i = 0; i < 7; i++) out.writeInt(0);
            out.writeInt(1);
            byte[] badUtf8 = new byte[] { 'm', 'o', 'd', ':', (byte) 0xFF, (byte) 0xFE };
            out.writeInt(badUtf8.length);
            out.write(badUtf8);
        }
        return compressRaw(raw.toByteArray());
    }

    private static byte[] encodeTruncatedLastPassive() throws Exception {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(raw)) {
            out.writeInt(CatalogWireCodec.VERSION);
            for (int i = 0; i < 7; i++) out.writeInt(0);
            out.writeInt(2);
            byte[] first = "custom:ok".getBytes(StandardCharsets.UTF_8);
            out.writeInt(first.length);
            out.write(first);
            byte[] second = "custom:cut".getBytes(StandardCharsets.UTF_8);
            out.writeInt(second.length);
            out.write(second, 0, second.length - 3);
        }
        return compressRaw(raw.toByteArray());
    }

    private static byte[] encodeEmptyWithPassive(List<String> passive) throws Exception {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(raw)) {
            out.writeInt(CatalogWireCodec.VERSION);
            for (int i = 0; i < 7; i++) out.writeInt(0); // substances, profiles, fluids, processes, sources, synthesis, aliases
            out.writeInt(passive.size());
            for (String id : passive) {
                byte[] utf = id.getBytes(StandardCharsets.UTF_8);
                out.writeInt(utf.length);
                out.write(utf);
            }
        }
        return compressRaw(raw.toByteArray());
    }
}
