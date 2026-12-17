package dev.latrox.rematter.network;

import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.research.MaterialResearch;
import dev.latrox.rematter.research.ResearchCatalogue;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.zip.DeflaterOutputStream;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ResearchFamiliesSyncTest {
    private static MaterialResearch family(String id, String... items) {
        return new MaterialResearch(id, "Test", Set.of(items), Set.of(SubstanceKey.of("rematter:iron", Phase.SOLID)),
                false, false, null, "", 4000);
    }

    @Test
    void largeFamiliesRoundTripAtTheItemLimitAndRejectAnExtraMember() {
        var ids = java.util.stream.IntStream.range(0, MaterialResearch.MAX_ITEMS)
                .mapToObj(i -> "example:part_" + i).toArray(String[]::new);
        var large = family("example:wood", ids);
        var packet = ResearchFamiliesSync.encode(new ResearchCatalogue(List.of(large)));
        var copy = ResearchFamiliesSync.decode(packet);
        assertEquals(large, copy.forItem(ids[ids.length - 1]).orElseThrow());
        assertArrayEquals(packet, ResearchFamiliesSync.encode(copy));
        var oversized = java.util.Arrays.copyOf(ids, ids.length + 1);
        oversized[ids.length] = "example:one_more";
        assertThrows(IllegalArgumentException.class, () -> family("example:wood", oversized));
    }

    @Test
    void fullLengthIdsPrefixesAndFamilyBoundariesAreReversible() {
        var a = family("test:a", "a:x", "a:xy", "a:" + "z".repeat(254), "b:x");
        var b = family("test:b", "b:y", "b:yellow", "b:yellow_block");
        var catalog = new ResearchCatalogue(List.of(b, a));
        byte[] wire = ResearchFamiliesSync.encode(catalog);
        var copy = ResearchFamiliesSync.decode(wire);
        assertEquals(catalog.fingerprint(), copy.fingerprint());
        assertArrayEquals(wire, ResearchFamiliesSync.encode(copy));
        assertArrayEquals(wire, ResearchFamiliesSync.encode(new ResearchCatalogue(List.of(a, b))));
    }

    @Test
    void rejectsImpossibleAndNonIncreasingDeltas() throws IOException {
        assertTrue(ResearchFamiliesSync.VERSION >= 4);
        assertEquals(Integer.toString(ResearchFamiliesSync.VERSION), ResearchFamiliesSync.PROTOCOL);
        // A complete family follows the edited value, so a truncated packet cannot cause the rejection.
        for (byte[] packet : List.of(delta(4, "a:b"), delta(0, ""), delta(1, "a"),
                delta(1, "z".repeat(255)), delta(3, "a:a"))) {
            assertThrows(IllegalArgumentException.class, () -> ResearchFamiliesSync.decode(packet));
        }
        assertTrue(ResearchFamiliesSync.decode(delta(1, "b")).forItem("a:b").isPresent());
    }

    private static byte[] delta(int remove, String suffix) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(new DeflaterOutputStream(bytes))) {
            out.writeInt(ResearchFamiliesSync.VERSION);
            out.writeInt(1);
            out.writeUTF("test:a");
            out.writeUTF("Test");
            out.writeBoolean(false);
            out.writeBoolean(false);
            out.writeByte(0);
            out.writeUTF("");
            out.writeLong(4000);
            out.writeInt(2);
            out.writeByte(0);
            out.writeByte(3);
            out.writeBytes("a:a");
            out.writeByte(remove);
            CatalogNumber.write(out, suffix.length());
            out.writeBytes(suffix);
            out.writeInt(1);
            out.writeUTF("rematter:iron");
            out.writeByte(Phase.SOLID.ordinal());
        }
        return bytes.toByteArray();
    }
}
