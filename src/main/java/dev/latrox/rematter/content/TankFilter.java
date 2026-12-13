package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ReservedSubstances;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.network.CellTransferPayload;
import java.util.Locale;
import java.util.Objects;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import org.jspecify.annotations.Nullable;

/**
 * Typed Pressurized Tank intake filter supporting ReMatter liquid/gas Matter substances,
 * physical Vanilla/Modded NeoForge fluids, and non-radioactive external Mekanism chemicals.
 * Strict type separation guarantees physical fluids, ReMatter substances, and external chemicals never cross-match.
 */
public record TankFilter(Kind kind, @Nullable SubstanceKey matter, @Nullable Identifier resourceId)
        implements Comparable<TankFilter> {

    public enum Kind {
        NONE("none"),
        MATTER("matter"),
        FLUID("fluid"),
        CHEMICAL("chemical");

        private final String id;
        Kind(String id) { this.id = id; }
        public String id() { return id; }

        public static @Nullable Kind tryLoad(@Nullable String raw) {
            if (raw == null || raw.isEmpty()) return null;
            for (Kind k : values()) {
                if (k.id.equals(raw)) return k;
            }
            return null;
        }
    }

    public static final TankFilter NONE = new TankFilter(Kind.NONE, null, null);
    private static final Identifier EMPTY_FLUID_ID = Identifier.withDefaultNamespace("empty");

    public TankFilter {
        Objects.requireNonNull(kind, "kind");
        switch (kind) {
            case NONE -> {
                if (matter != null || resourceId != null) {
                    throw new IllegalArgumentException("NONE TankFilter must carry no payload");
                }
            }
            case MATTER -> {
                if (matter == null || resourceId != null
                        || matter.phase() == Phase.SOLID
                        || ReservedSubstances.reserved(matter)
                        || matter.id().toString().length() > CellPartitionData.MAX_ID_LENGTH) {
                    throw new IllegalArgumentException("Invalid MATTER TankFilter: " + matter);
                }
            }
            case FLUID -> {
                if (matter != null || resourceId == null
                        || EMPTY_FLUID_ID.equals(resourceId)
                        || resourceId.toString().length() > CellPartitionData.MAX_ID_LENGTH) {
                    throw new IllegalArgumentException("Invalid FLUID TankFilter: " + resourceId);
                }
            }
            case CHEMICAL -> {
                if (matter != null || resourceId == null
                        || resourceId.toString().length() > CellPartitionData.MAX_ID_LENGTH) {
                    throw new IllegalArgumentException("Invalid CHEMICAL TankFilter: " + resourceId);
                }
            }
        }
    }

    public static TankFilter ofMatter(@Nullable SubstanceKey key) {
        if (key == null) return NONE;
        return new TankFilter(Kind.MATTER, key, null);
    }

    public static TankFilter ofFluid(@Nullable Identifier fluidId) {
        if (fluidId == null || EMPTY_FLUID_ID.equals(fluidId)) return NONE;
        return new TankFilter(Kind.FLUID, null, fluidId);
    }

    public static TankFilter ofChemical(@Nullable Identifier chemicalId) {
        if (chemicalId == null) return NONE;
        return new TankFilter(Kind.CHEMICAL, null, chemicalId);
    }

    public static @Nullable TankFilter tryMatter(@Nullable SubstanceKey key) {
        if (key == null || key.phase() == Phase.SOLID || ReservedSubstances.reserved(key)
                || key.id().toString().length() > CellPartitionData.MAX_ID_LENGTH) return null;
        return new TankFilter(Kind.MATTER, key, null);
    }

    public static @Nullable TankFilter tryFluid(@Nullable Identifier id) {
        if (id == null || EMPTY_FLUID_ID.equals(id) || id.toString().length() > CellPartitionData.MAX_ID_LENGTH) return null;
        return new TankFilter(Kind.FLUID, null, id);
    }

    public static @Nullable TankFilter tryChemical(@Nullable Identifier id) {
        if (id == null || id.toString().length() > CellPartitionData.MAX_ID_LENGTH) return null;
        return new TankFilter(Kind.CHEMICAL, null, id);
    }

    public boolean isNone() { return kind == Kind.NONE; }

    public boolean matchesFluid(@Nullable FluidResource resource) {
        if (resource == null || resource.isEmpty()) return false;
        if (kind == Kind.NONE) return true;
        if (kind != Kind.FLUID) return false;
        Identifier key = BuiltInRegistries.FLUID.getKey(resource.getFluid());
        return Objects.equals(resourceId, key);
    }

    public boolean matchesSubstance(@Nullable SubstanceKey key) {
        if (key == null || key.phase() == Phase.SOLID || ReservedSubstances.reserved(key)) return false;
        if (kind == Kind.NONE) return true;
        return kind == Kind.MATTER && Objects.equals(matter, key);
    }

    public boolean matchesExternalChemical(@Nullable Identifier chemicalId) {
        if (chemicalId == null) return false;
        if (kind == Kind.NONE) return true;
        return kind == Kind.CHEMICAL && Objects.equals(resourceId, chemicalId);
    }

    /** Human-readable identifier string used by CC:Tweaked and diagnostics. */
    public String compactString() {
        return switch (kind) {
            case NONE -> "";
            case MATTER -> matter.id().toString() + "[" + matter.phase().name().toLowerCase(Locale.ROOT) + "]";
            case FLUID -> "fluid:" + resourceId;
            case CHEMICAL -> "chem:" + resourceId;
        };
    }

    public void writeNbt(ValueOutput output) {
        switch (kind) {
            case NONE -> {}
            case MATTER -> {
                output.putString("filter_kind", Kind.MATTER.id());
                output.putString("filter_id", matter.id().toString());
                output.putString("filter_phase", matter.phase().name().toLowerCase(Locale.ROOT));
            }
            case FLUID -> {
                output.putString("filter_kind", Kind.FLUID.id());
                output.putString("filter_id", resourceId.toString());
            }
            case CHEMICAL -> {
                output.putString("filter_kind", Kind.CHEMICAL.id());
                output.putString("filter_id", resourceId.toString());
            }
        }
    }

    public void writeNbt(CompoundTag tag) {
        switch (kind) {
            case NONE -> {}
            case MATTER -> {
                tag.putString("filter_kind", Kind.MATTER.id());
                tag.putString("filter_id", matter.id().toString());
                tag.putString("filter_phase", matter.phase().name().toLowerCase(Locale.ROOT));
            }
            case FLUID -> {
                tag.putString("filter_kind", Kind.FLUID.id());
                tag.putString("filter_id", resourceId.toString());
            }
            case CHEMICAL -> {
                tag.putString("filter_kind", Kind.CHEMICAL.id());
                tag.putString("filter_id", resourceId.toString());
            }
        }
    }

    /**
     * Strict NBT decoder supporting both legacy matter-only (filter_id + filter_phase without filter_kind)
     * and v2 typed filters (filter_kind + filter_id [+ filter_phase]).
     * Returns {@code null} on any malformed or unknown field so callers preserve unknown schemas safely.
     */
    public static @Nullable TankFilter readNbtStrict(CompoundTag raw) {
        boolean hasKind = raw.contains("filter_kind");
        boolean hasId = raw.contains("filter_id");
        boolean hasPhase = raw.contains("filter_phase");
        if (!hasKind && !hasId && !hasPhase) return NONE;

        if (!hasKind) {
            // Legacy v1/v2 matter filter: requires exact StringTag filter_id + filter_phase.
            return readMatterFields(raw);
        }
        if (!(raw.get("filter_kind") instanceof StringTag kindTag)) return null;
        Kind parsed = Kind.tryLoad(kindTag.value());
        if (parsed == null || parsed == Kind.NONE) return null;
        return switch (parsed) {
            case MATTER -> readMatterFields(raw);
            case FLUID -> {
                if (hasPhase || !(raw.get("filter_id") instanceof StringTag idTag)) yield null;
                yield tryFluid(Identifier.tryParse(idTag.value()));
            }
            case CHEMICAL -> {
                if (hasPhase || !(raw.get("filter_id") instanceof StringTag idTag)) yield null;
                yield tryChemical(Identifier.tryParse(idTag.value()));
            }
            case NONE -> null;
        };
    }

    /**
     * Strict decoder for a dedicated nested {@code filter} compound inside Configuration Card NBT:
     * rejects empty tags, unknown extra keys, and {@link #NONE}.
     */
    public static @Nullable TankFilter readCardNbtStrict(CompoundTag raw) {
        if (raw.isEmpty()) return null;
        for (String key : raw.keySet()) {
            if (!"filter_kind".equals(key) && !"filter_id".equals(key) && !"filter_phase".equals(key)) {
                return null;
            }
        }
        TankFilter parsed = readNbtStrict(raw);
        return parsed == null || parsed.isNone() ? null : parsed;
    }

    private static @Nullable TankFilter readMatterFields(CompoundTag raw) {
        if (!(raw.get("filter_id") instanceof StringTag idTag) || !(raw.get("filter_phase") instanceof StringTag phaseTag)) {
            return null;
        }
        String rawId = idTag.value();
        String rawPhase = phaseTag.value();
        if (rawId.length() > CellPartitionData.MAX_ID_LENGTH) return null;
        try {
            Phase p = Phase.valueOf(rawPhase.toUpperCase(Locale.ROOT));
            if (p == Phase.SOLID) return null;
            return tryMatter(new SubstanceKey(SubstanceId.parse(rawId), p));
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    public static void writeBuf(RegistryFriendlyByteBuf buf, @Nullable TankFilter filter) {
        TankFilter f = filter == null ? NONE : filter;
        buf.writeEnum(f.kind);
        switch (f.kind) {
            case NONE -> {}
            case MATTER -> CellTransferPayload.writeKey(buf, f.matter);
            case FLUID, CHEMICAL -> buf.writeUtf(f.resourceId.toString(), CellPartitionData.MAX_ID_LENGTH);
        }
    }

    public static TankFilter readBuf(RegistryFriendlyByteBuf buf) {
        Kind kind = buf.readEnum(Kind.class);
        return switch (kind) {
            case NONE -> NONE;
            case MATTER -> {
                SubstanceKey key = CellTransferPayload.readKey(buf);
                TankFilter f = tryMatter(key);
                if (f == null) throw new IllegalArgumentException("Invalid MATTER TankFilter on wire: " + key);
                yield f;
            }
            case FLUID -> {
                String raw = buf.readUtf(CellPartitionData.MAX_ID_LENGTH);
                Identifier id = Identifier.tryParse(raw);
                TankFilter f = tryFluid(id);
                if (f == null) throw new IllegalArgumentException("Invalid FLUID TankFilter on wire: " + raw);
                yield f;
            }
            case CHEMICAL -> {
                String raw = buf.readUtf(CellPartitionData.MAX_ID_LENGTH);
                Identifier id = Identifier.tryParse(raw);
                TankFilter f = tryChemical(id);
                if (f == null) throw new IllegalArgumentException("Invalid CHEMICAL TankFilter on wire: " + raw);
                yield f;
            }
        };
    }

    /** True iff this filter resolves to a live registered target on the current server/client. */
    public boolean isValidInRegistry() {
        return switch (kind) {
            case NONE, MATTER -> true;
            case FLUID -> resourceId != null && BuiltInRegistries.FLUID.containsKey(resourceId)
                    && BuiltInRegistries.FLUID.getValue(resourceId) != Fluids.EMPTY;
            case CHEMICAL -> resourceId != null && GasExternalBridge.isValidExternalChemical(resourceId);
        };
    }

    @Override
    public int compareTo(TankFilter other) {
        int c = Integer.compare(this.kind.ordinal(), other.kind.ordinal());
        if (c != 0) return c;
        return switch (this.kind) {
            case NONE -> 0;
            case MATTER -> this.matter.compareTo(other.matter);
            case FLUID, CHEMICAL -> this.resourceId.compareTo(other.resourceId);
        };
    }
}
