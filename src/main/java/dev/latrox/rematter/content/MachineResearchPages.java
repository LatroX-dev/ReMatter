package dev.latrox.rematter.content;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.network.MachineExtraPayload;
import dev.latrox.rematter.research.ResearchService.MaterialView;
import dev.latrox.rematter.research.ResearchSessions;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Encodes an authorized Analyzer view using only the payload space left by the other machine fields. */
final class MachineResearchPages {
    private static final Gson JSON = new Gson();
    static final int SESSIONS = 32;
    static final int MATERIALS = 128;

    private MachineResearchPages() {}

    static int pages(long count, int size) {
        return Math.max(1, (int) ((count + size - 1) / size));
    }

    static void append(JsonObject out, List<ResearchSessions.View> sessions, @Nullable UUID activeSession,
                       List<MaterialView> materials, Set<SubstanceKey> known, int sessionsPage, int materialsPage,
                       boolean showKnown) {
        var openSessions = new ArrayList<>(sessions);
        openSessions.sort(Comparator.<ResearchSessions.View>comparingInt(s -> s.id().equals(activeSession) ? 0 : 1)
                .thenComparingInt(s -> switch (s.state()) {
                    case ACTIVE -> 0;
                    case DEFINITION_CHANGED -> 1;
                    case INELIGIBLE -> 2;
                    case PAUSED -> 3;
                    default -> 4;
                })
                .thenComparing(ResearchSessions.View::id));
        int sessionPages = pages(openSessions.size(), SESSIONS);
        int sessionPage = Math.clamp(sessionsPage, 0, sessionPages - 1);
        out.addProperty("openSessionCount", openSessions.size());
        out.addProperty("sessionsPage", sessionPage);
        out.addProperty("sessionsPages", sessionPages);

        int knownCount = 0;
        var filtered = new ArrayList<MaterialView>(materials.size());
        for (var material : materials) {
            if (material.known()) knownCount++;
            if (material.known() == showKnown) filtered.add(material);
        }
        filtered.sort(Comparator.comparing(MaterialView::name, String.CASE_INSENSITIVE_ORDER).thenComparing(MaterialView::id));
        int materialPages = pages(filtered.size(), MATERIALS);
        int materialPage = Math.clamp(materialsPage, 0, materialPages - 1);
        out.addProperty("materialsShowKnown", showKnown);
        out.addProperty("knownMaterialsTotal", knownCount);
        out.addProperty("unknownMaterialsTotal", materials.size() - knownCount);
        out.addProperty("materialsPage", materialPage);
        out.addProperty("materialsPages", materialPages);
        out.addProperty("materialsTotal", filtered.size());

        int remaining = Math.max(0, MachineExtraPayload.MAX_CHARS - out.toString().length() - 64);
        int sessionBudget = Math.min(65_536, remaining / 3);
        out.add("sessions", sessionRows(openSessions, sessionPage, sessionBudget));
        int materialBudget = Math.max(0, MachineExtraPayload.MAX_CHARS - out.toString().length() - 512);
        appendMaterials(out, filtered, materialPage, known, materialBudget);
    }

    private static JsonArray sessionRows(List<ResearchSessions.View> sessions, int page, int budget) {
        var rows = new JsonArray();
        int used = 2;
        int start = page * SESSIONS;
        int end = Math.min(sessions.size(), start + SESSIONS);
        for (int i = start; i < end; i++) {
            var row = JSON.toJsonTree(sessions.get(i));
            int length = row.toString().length() + 1;
            if (used + length > budget) break;
            rows.add(row);
            used += length;
        }
        return rows;
    }

    private static void appendMaterials(JsonObject out, List<MaterialView> filtered, int page, Set<SubstanceKey> known, int budget) {
        var rows = new JsonArray();
        int used = 2;
        int start = page * MATERIALS;
        int end = Math.min(filtered.size(), start + MATERIALS);
        for (int i = start; i < end; i++) {
            var material = filtered.get(i);
            var row = new JsonObject();
            row.addProperty("id", material.id());
            if (material.known()) row.addProperty("k", true);
            if (material.canDerive()) row.addProperty("d", true);
            if (!material.learningPath().isEmpty()) row.addProperty("p", material.learningPath());
            String mask = encodeKnownSubstanceMask(material.substances(), known);
            if (!mask.isEmpty()) row.addProperty("km", mask);
            int length = row.toString().length() + 1;
            if (used + length > budget) break;
            rows.add(row);
            used += length;
        }
        out.add("materials", rows);
        if (rows.size() < end - start) out.addProperty("materialsTruncated", true);
    }

    private static String encodeKnownSubstanceMask(Set<SubstanceKey> familySubs, Set<SubstanceKey> ownerKnown) {
        if (familySubs.isEmpty()) return "";
        var sorted = new ArrayList<>(familySubs);
        sorted.sort(Comparator.naturalOrder());
        int n = sorted.size();
        int hexLen = (n + 3) / 4;
        char[] hex = new char[hexLen];
        for (int g = 0; g < hexLen; g++) {
            int nibble = 0;
            for (int b = 0; b < 4; b++) {
                int idx = g * 4 + b;
                if (idx < n && ownerKnown.contains(sorted.get(idx))) nibble |= (1 << b);
            }
            hex[g] = Character.forDigit(nibble, 16);
        }
        return new String(hex);
    }
}
