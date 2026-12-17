package dev.latrox.rematter.network;

import dev.latrox.rematter.chemistry.*;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.util.Arrays;
import java.util.Map;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;
import java.io.ByteArrayInputStream;

import static org.junit.jupiter.api.Assertions.*;

class CatalogWireCodecTest {
    @Test
    void completeCatalogueRetainsExactChemistryAndExplicitSynthesisPermissions() throws Exception {
        ChemistryRegistry original = ChemistryFixtures.copyOf(ShippedChemistry.standalone())
                .addProfile(new MaterialProfile("example:copper_sample", 9, Map.of(BuiltinChemistry.COPPER, 17L), 31, 59, 7))
                .addProfile(new MaterialProfile("example:asymmetric_alloy", 1,
                        Map.of(BuiltinChemistry.GOLD, 500L), Map.of(BuiltinChemistry.GOLD, 4_000L), 36_000, 72_000, 200))
                .addFluidProfile(new FluidProfile("example:molten_copper", 144, Map.of(BuiltinChemistry.COPPER, 1_000L), 1, 2, 3))
                .build();
        ChemistryRegistry received = CatalogWireCodec.decode(CatalogWireCodec.encode(original));
        assertEquals(java.util.List.copyOf(original.substances()), java.util.List.copyOf(received.substances()));
        assertEquals(java.util.List.copyOf(original.profiles()), java.util.List.copyOf(received.profiles()));
        assertEquals(java.util.List.copyOf(original.fluidProfiles()), java.util.List.copyOf(received.fluidProfiles()));
        assertEquals(java.util.List.copyOf(original.processes()), java.util.List.copyOf(received.processes()));
        assertFalse(original.synthesisPolicy().entries().isEmpty());
        assertEquals(original.synthesisPolicy().entries(), received.synthesisPolicy().entries());
        assertFalse(original.synthesisPolicy().canonicalAliases().isEmpty());
        assertEquals(original.synthesisPolicy().canonicalAliases(), received.synthesisPolicy().canonicalAliases());
        assertEquals(original.passiveComponents(), received.passiveComponents());
        assertTrue(received.allowsPassiveComponent("quality_food:quality"));
        assertFalse(received.synthesisPolicy().category("example:copper_sample").isPresent());
        ProcessRecipe electrolysis = received.recipe(SubstanceId.parse("rematter:water_electrolysis")).orElseThrow();
        assertEquals(Map.of(BuiltinChemistry.HYDROGEN, 1_000L, BuiltinChemistry.OXYGEN, 500L), electrolysis.outputs());
    }

    @Test
    void emptyCatalogueIsValidBeforeServerSynchronization() {
        ChemistryRegistry empty = CatalogWireCodec.decode(CatalogWireCodec.encode(ChemistryRegistry.builder().build()));
        assertTrue(empty.substances().isEmpty());
        assertTrue(empty.profiles().isEmpty());
        assertTrue(empty.fluidProfiles().isEmpty());
        assertTrue(empty.processes().isEmpty());
        assertTrue(empty.synthesisPolicy().entries().isEmpty());
        assertTrue(empty.passiveComponents().isEmpty());
    }

    @Test
    void truncatedCompressedAndUncompressedPayloadsAreRejected() throws Exception {
        byte[] wire = CatalogWireCodec.encode(BuiltinChemistry.create());
        assertThrows(IllegalArgumentException.class, () -> CatalogWireCodec.decode(Arrays.copyOf(wire, wire.length / 2)));
        byte[] raw = new InflaterInputStream(new ByteArrayInputStream(wire)).readAllBytes();
        assertThrows(IllegalArgumentException.class, () -> CatalogWireCodec.decode(compress(Arrays.copyOf(raw, raw.length - 1))));
        assertThrows(IllegalArgumentException.class, () -> CatalogWireCodec.decode(compress(Arrays.copyOf(raw, raw.length + 1))));
    }

    @Test
    void hostileSizeVersionAndCountFieldsAreRejectedBeforeAllocation() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> CatalogWireCodec.decode(new byte[0]));
        assertThrows(IllegalArgumentException.class, () -> CatalogWireCodec.decode(new byte[CatalogWireCodec.MAX_COMPRESSED_BYTES + 1]));
        assertThrows(IllegalArgumentException.class, () -> CatalogWireCodec.decode(compress(ints(99, 0, 0, 0, 0))));
        assertThrows(IllegalArgumentException.class, () -> CatalogWireCodec.decode(compress(ints(1, 0, 0, 0, 0))));
        assertThrows(IllegalArgumentException.class, () -> CatalogWireCodec.decode(compress(ints(2, -1))));
        assertThrows(IllegalArgumentException.class, () -> CatalogWireCodec.decode(compress(ints(2, Integer.MAX_VALUE))));
        assertThrows(IllegalArgumentException.class, () -> CatalogWireCodec.decode(compress(ints(2, 1, Integer.MAX_VALUE))));
        assertThrows(IllegalArgumentException.class, () -> CatalogWireCodec.decode(compress(ints(CatalogWireCodec.VERSION, -1))));
        assertThrows(IllegalArgumentException.class, () -> CatalogWireCodec.decode(compress(ints(CatalogWireCodec.VERSION, Integer.MAX_VALUE))));
        assertThrows(IllegalArgumentException.class, () -> CatalogWireCodec.decode(compress(ints(CatalogWireCodec.VERSION, 1, Integer.MAX_VALUE))));
    }

    @Test
    void compressedPayloadCannotInflateBeyondTheBound() throws Exception {
        byte[] oversized = compress(new byte[16_777_217]);
        assertTrue(oversized.length < CatalogWireCodec.MAX_COMPRESSED_BYTES);
        assertThrows(IllegalArgumentException.class, () -> CatalogWireCodec.decode(oversized));
    }

    @Test
    void boundedDeltasSupportShorterIdsAcrossGroupsAndRejectInvalidPrefixes() throws Exception {
        String longest = "a:" + "x".repeat(510);
        var buffer = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(buffer)) {
            ItemIdDelta.write(out, "", longest, 512);
            ItemIdDelta.write(out, longest, "a:x", 512);
            ItemIdDelta.write(out, "a:x", "other:item", 512);
            assertThrows(IllegalArgumentException.class, () -> ItemIdDelta.write(out, longest, longest + "x", 512));
        }
        try (var in = new java.io.DataInputStream(new ByteArrayInputStream(buffer.toByteArray()))) {
            assertEquals(longest, ItemIdDelta.read(in, "", 512));
            assertEquals("a:x", ItemIdDelta.read(in, longest, 512));
            assertEquals("other:item", ItemIdDelta.read(in, "a:x", 512));
            assertEquals(-1, in.read());
        }
        for (int header : new int[]{1 << 16, -1, 513}) {
            byte[] raw = ints(CatalogWireCodec.VERSION, 0, 1, header);
            assertThrows(IllegalArgumentException.class, () -> CatalogWireCodec.decode(compress(raw)));
        }
        var tooLong = new java.io.DataInputStream(new ByteArrayInputStream(new byte[]{0, 1}));
        assertThrows(IllegalArgumentException.class, () -> ItemIdDelta.read(tooLong, longest, 512));
        var excess = new java.io.DataInputStream(new ByteArrayInputStream(new byte[]{1, 0}));
        assertThrows(IllegalArgumentException.class, () -> ItemIdDelta.read(excess, "", 512));
    }

    @Test
    void compactNumbersAreCanonicalBoundedAndExact() throws Exception {
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        long[] values = {0, 1, 127, 128, 512, 16_383, 16_384, Integer.MAX_VALUE, 1L << 56, Long.MAX_VALUE};
        for (long value : values) CatalogNumber.write(out, value);
        assertThrows(IllegalArgumentException.class, () -> CatalogNumber.write(out, -1));
        var in = new java.io.DataInputStream(new ByteArrayInputStream(bytes.toByteArray()));
        for (long value : values) assertEquals(value, CatalogNumber.read(in, value));
        assertEquals(-1, in.read());
        for (byte[] bad : new byte[][]{{-128, 0}, {-127, 0}, {-1,-1,-1,-1,-1,-1,-1,-1,-1,1}}) {
            var input = new java.io.DataInputStream(new ByteArrayInputStream(bad));
            assertThrows(IllegalArgumentException.class, () -> CatalogNumber.read(input, Long.MAX_VALUE));
        }
        var truncated = new java.io.DataInputStream(new ByteArrayInputStream(new byte[]{-128}));
        assertThrows(java.io.EOFException.class, () -> CatalogNumber.read(truncated, Long.MAX_VALUE));
        var aboveInt = new java.io.DataInputStream(new ByteArrayInputStream(new byte[]{-128,-128,-128,-128,8}));
        assertThrows(IllegalArgumentException.class, () -> CatalogNumber.read(aboveInt, Integer.MAX_VALUE));
    }

    @Test
    void maximumProfileCostsSurviveCatalogueSync() {
        var profile = new MaterialProfile("example:large", 64, Map.of(BuiltinChemistry.COPPER, 1L),
                Long.MAX_VALUE, 1L << 62, Integer.MAX_VALUE);
        var original = ChemistryFixtures.copyOf(BuiltinChemistry.create()).addProfile(profile).build();
        var received = CatalogWireCodec.decode(CatalogWireCodec.encode(original));
        assertEquals(profile, received.profile(profile.itemId()).orElseThrow());
    }

    @Test
    void serverRejectsUntransportableNamesBeforeSync() {
        SubstanceId id = SubstanceId.parse("example:long_name");
        ChemistryRegistry catalogue = ChemistryRegistry.builder().addSubstance(new SubstanceDefinition(id,
                "a".repeat(513), "X", SubstanceKind.ELEMENT, new Composition(Map.of(id, 1L)), java.util.Set.of(Phase.SOLID))).build();
        assertThrows(IllegalArgumentException.class, () -> CatalogWireCodec.encode(catalogue));
    }

    @Test void largeCatalogueRoundTripsEveryProfileAndPermission() {
        var builder = ChemistryFixtures.copyOf(BuiltinChemistry.create());
        for (int i = 0; i < 2_000; i++) {
            String id = "example:material_" + i;
            builder.addProfile(new MaterialProfile(id, i % 2 == 0 ? 9 : 1,
                    Map.of(BuiltinChemistry.COPPER, 1_000L + i), 10 + i, 20 + i, 100));
            if (i % 3 == 0) builder.allowSynthesis(id, SynthesisCategory.RAW_MATERIAL);
        }
        var original = builder.build();
        var restored = CatalogWireCodec.decode(CatalogWireCodec.encode(original));
        assertEquals(java.util.List.copyOf(original.profiles()), java.util.List.copyOf(restored.profiles()));
        assertEquals(original.synthesisPolicy().entries(), restored.synthesisPolicy().entries());
        assertTrue(restored.profile("example:material_1999").isPresent());
    }

    @Test
    void packetLocalIndicesKeepPhasesDistinctAndRequireKnownUniqueKeys() throws Exception {
        byte[] valid = phaseCatalogue("test:z", 0, 1);
        var original = CatalogWireCodec.decode(valid);
        var first = original.profile("test:a").orElseThrow();
        assertEquals(Map.of(SubstanceKey.of("test:x", Phase.SOLID), 123L,
                SubstanceKey.of("test:x", Phase.GAS), 456L), first.matter());
        assertEquals(7, original.profile("test:z").orElseThrow().itemCount());
        // The fixture uses default compression. Compare the decoded layout to the production encoder.
        byte[] encoded = CatalogWireCodec.encode(original);
        try (var expected = new InflaterInputStream(new ByteArrayInputStream(valid));
             var actual = new InflaterInputStream(new ByteArrayInputStream(encoded))) {
            assertArrayEquals(expected.readAllBytes(), actual.readAllBytes());
        }
        assertArrayEquals(encoded, CatalogWireCodec.encode(CatalogWireCodec.decode(encoded)));
        for (byte[] invalid : java.util.List.of(phaseCatalogue("test:z", 1, 1),
                phaseCatalogue("test:z", 0, 2), phaseCatalogue("test:z", 0, 65535),
                phaseCatalogue("test:a", 0, 1), phaseCatalogue("test:0", 0, 1))) {
            assertThrows(IllegalArgumentException.class, () -> CatalogWireCodec.decode(invalid));
        }
    }

    private static byte[] phaseCatalogue(String second, int firstKey, int secondKey) throws Exception {
        var id = SubstanceId.parse("test:x");
        var definition = new SubstanceDefinition(id, "X", "X", SubstanceKind.ELEMENT,
                new Composition(Map.of(id, 1L)), java.util.Set.of(Phase.SOLID, Phase.GAS));
        var bare = ChemistryRegistry.builder().addSubstance(definition).build();
        var input = new ByteArrayInputStream(CatalogWireCodec.encode(bare));
        byte[] header = new InflaterInputStream(input).readAllBytes();
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            // Replace the empty profile column. All six remaining tables stay empty.
            out.write(header, 0, header.length - 7 * Integer.BYTES);
            out.writeInt(2);
            ItemIdDelta.write(out, "", "test:a", 512);
            ItemIdDelta.write(out, "test:a", second, 512);
            for (int batch : new int[]{1, 7}) {
                out.writeByte(batch);
                out.writeInt(2);
                out.writeShort(firstKey);
                out.writeLong(123L);
                out.writeShort(secondKey);
                out.writeLong(456L);
                out.writeBoolean(false);
                out.writeByte(10);
                out.writeByte(20);
                out.writeByte(3);
            }
            out.write(header, header.length - 6 * Integer.BYTES, 6 * Integer.BYTES);
        }
        return compress(bytes.toByteArray());
    }

    @Test
    void syncProtocolTracksWireCodecVersion() {
        assertEquals(Integer.toString(CatalogWireCodec.VERSION), CatalogSync.PROTOCOL);
        assertTrue(CatalogWireCodec.VERSION >= 18);
    }

    private static byte[] ints(int... values) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            for (int value : values) out.writeInt(value);
        }
        return bytes.toByteArray();
    }

    private static byte[] compress(byte[] raw) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DeflaterOutputStream out = new DeflaterOutputStream(bytes)) { out.write(raw); }
        return bytes.toByteArray();
    }
}
