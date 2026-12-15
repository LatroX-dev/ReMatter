package dev.latrox.rematter.content;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonObject;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.network.MachineExtraPayload;
import dev.latrox.rematter.research.ResearchService.MaterialView;
import dev.latrox.rematter.research.ResearchSessions;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MachineResearchPagesTest {
    private static MaterialView material(String id, boolean known, Set<SubstanceKey> substances) {
        return new MaterialView(id, id, Set.of(), substances, known, true, "derive", 100, 0);
    }

    private static ResearchSessions.View session(int index, ResearchSessions.State state) {
        return new ResearchSessions.View(new UUID(0, index), ResearchSessions.Mode.DERIVE, 0, "test:iron",
                state, 0, 0, 1, 0, 20, 100, 1_000, 1, 0, "");
    }

    @Test
    void keepsBoundSessionFirstAndClampsEachPageIndependently() {
        var active = session(999, ResearchSessions.State.PAUSED);
        var sessions = new ArrayList<ResearchSessions.View>();
        for (int i = 32; i >= 1; i--) sessions.add(session(i, ResearchSessions.State.ACTIVE));
        sessions.add(active);
        var materials = new ArrayList<MaterialView>();
        for (int i = 128; i >= 0; i--) materials.add(material("test:m" + (100 + i), false, Set.of()));
        materials.add(material("test:known", true, Set.of()));

        var out = new JsonObject();
        MachineResearchPages.append(out, sessions, active.id(), materials, Set.of(), -1, Integer.MAX_VALUE, false);
        assertEquals(2, out.get("sessionsPages").getAsInt());
        assertEquals(0, out.get("sessionsPage").getAsInt());
        assertEquals(32, out.getAsJsonArray("sessions").size());
        assertEquals(active.id().toString(), out.getAsJsonArray("sessions").get(0).getAsJsonObject().get("id").getAsString());
        assertEquals(1, out.get("materialsPage").getAsInt());
        assertEquals(129, out.get("materialsTotal").getAsInt());
        assertEquals(1, out.get("knownMaterialsTotal").getAsInt());
        assertEquals(1, out.getAsJsonArray("materials").size());
        assertEquals("test:m228", out.getAsJsonArray("materials").get(0).getAsJsonObject().get("id").getAsString());
        assertFalse(out.has("materialsTruncated"));
    }

    @Test
    void encodesSortedSubstancesAcrossHexDigitBoundary() {
        var a = SubstanceKey.of("test:a", Phase.SOLID);
        var b = SubstanceKey.of("test:b", Phase.SOLID);
        var c = SubstanceKey.of("test:c", Phase.SOLID);
        var d = SubstanceKey.of("test:d", Phase.SOLID);
        var e = SubstanceKey.of("test:e", Phase.SOLID);
        var row = material("test:metal", true, Set.of(c, e, b, d, a));
        var out = new JsonObject();
        MachineResearchPages.append(out, List.of(), null, List.of(row), Set.of(a, d, e), 0, 0, true);
        var encoded = out.getAsJsonArray("materials").get(0).getAsJsonObject();
        assertEquals("91", encoded.get("km").getAsString());
        assertTrue(encoded.get("k").getAsBoolean());
        assertTrue(encoded.get("d").getAsBoolean());
        assertEquals("derive", encoded.get("p").getAsString());
        assertEquals(1, out.get("sessionsPages").getAsInt());
    }

    @Test
    void leavesRoomForExistingPayloadAndOmitsIncompleteRows() {
        var out = new JsonObject();
        out.addProperty("existing", "x".repeat(MachineExtraPayload.MAX_CHARS - 700));
        var row = material("test:oversized_" + "a".repeat(900), false, Set.of());
        MachineResearchPages.append(out, List.of(), null, List.of(row), Set.of(), 0, 0, false);
        assertTrue(out.get("materialsTruncated").getAsBoolean());
        assertTrue(out.getAsJsonArray("materials").isEmpty());
        assertTrue(out.toString().length() <= MachineExtraPayload.MAX_CHARS);
    }
}
