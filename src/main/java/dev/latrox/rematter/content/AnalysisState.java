package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.MaterialProfile;
import dev.latrox.rematter.chemistry.SubstanceId;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.WeakHashMap;

/** A completed inspection is valid only for the exact sample and material profile that was scanned. */
public record AnalysisState(String itemId, String profileFingerprint) {
    public static final AnalysisState EMPTY = new AnalysisState("", "");
    private static final Map<MaterialProfile, String> FINGERPRINT_CACHE = Collections.synchronizedMap(new WeakHashMap<>());

    public AnalysisState {
        Objects.requireNonNull(itemId);
        Objects.requireNonNull(profileFingerprint);
        if (!itemId.isEmpty() || !profileFingerprint.isEmpty()) {
            SubstanceId.parse(itemId);
            if (!profileFingerprint.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Invalid analysis fingerprint");
        }
    }

    public static AnalysisState completed(MaterialProfile profile) {
        return new AnalysisState(profile.itemId(), fingerprint(profile));
    }

    /** Unsupported/malformed derived data is discarded; no resource or processing state is reconstructed. */
    public static AnalysisState restore(String itemId, String fingerprint) {
        try { return new AnalysisState(itemId, fingerprint); }
        catch (IllegalArgumentException invalid) { return EMPTY; }
    }

    public boolean isEmpty() { return itemId.isEmpty(); }

    public boolean matches(String currentItemId, boolean componentFree, MaterialProfile currentProfile) {
        return !isEmpty() && componentFree && itemId.equals(currentItemId) && currentProfile != null
                && itemId.equals(currentProfile.itemId()) && profileFingerprint.equals(fingerprint(currentProfile));
    }

    private static String fingerprint(MaterialProfile profile) {
        String cached = FINGERPRINT_CACHE.get(profile);
        if (cached != null) return cached;
        // Every field is unambiguously delimited; identifiers and enum names cannot contain newlines.
        StringBuilder canonical = new StringBuilder("analysis-profile-v1\n")
                .append(profile.itemId()).append('\n').append(profile.itemCount()).append('\n')
                .append(profile.decompositionEnergy()).append('\n').append(profile.synthesisEnergy()).append('\n')
                .append(profile.ticks()).append('\n');
        new TreeMap<>(profile.matter()).forEach((key, amount) -> canonical.append(key.id()).append('\n')
                .append(key.phase().name()).append('\n').append(amount).append('\n'));
        try {
            String computed = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.toString().getBytes(StandardCharsets.UTF_8)));
            FINGERPRINT_CACHE.put(profile, computed);
            return computed;
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
}
