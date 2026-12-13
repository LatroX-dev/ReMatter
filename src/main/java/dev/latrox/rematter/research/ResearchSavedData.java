package dev.latrox.rematter.research;

import com.mojang.serialization.Codec;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.latrox.rematter.ReMatter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.level.storage.LevelResource;
import org.jspecify.annotations.Nullable;

/** Overworld-owned save: dimensions and machines never create competing copies of a research identity. */
public final class ResearchSavedData extends SavedData {
    private static final Identifier SAVE_ID = Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "material_research");
    static final Codec<ResearchSavedData> CODEC = Codec.PASSTHROUGH.xmap(
            ResearchSavedData::decodeRaw,
            ResearchSavedData::encodeRaw);
    private static final SavedDataType<ResearchSavedData> TYPE = new SavedDataType<>(
            SAVE_ID, ResearchSavedData::new, CODEC);
    private static final Map<MinecraftServer, ResearchSavedData> UNREADABLE_LOCK = new ConcurrentHashMap<>();

    private ResearchLedger ledger;
    private @Nullable Dynamic<?> opaqueRaw;

    public ResearchSavedData() {
        this(new ResearchLedger(), null);
    }

    private ResearchSavedData(ResearchLedger ledger, @Nullable Dynamic<?> opaqueRaw) {
        this.ledger = ledger;
        this.opaqueRaw = opaqueRaw;
        ledger.onChanged(this::markChangedIfWritable);
    }

    private static ResearchSavedData decodeRaw(Dynamic<?> raw) {
        try {
            var json = raw.convert(JsonOps.INSTANCE).getValue();
            if (!json.isJsonObject()) throw new IllegalArgumentException("Expected research SavedData JSON object");
            var parsed = ResearchLedger.fromJson(json.getAsJsonObject());
            return new ResearchSavedData(parsed, parsed.writable() ? null : raw);
        } catch (RuntimeException invalid) {
            ReMatter.LOGGER.error("Corrupt research SavedData preserved read-only; repair or restore from backup", invalid);
            return new ResearchSavedData(ResearchLedger.lockedOpaque(), raw);
        }
    }

    private static Dynamic<?> encodeRaw(ResearchSavedData data) {
        if (data.opaqueRaw != null) return data.opaqueRaw;
        return new Dynamic<>(JsonOps.INSTANCE, data.ledger.toJson());
    }

    private void markChangedIfWritable() {
        if (ledger.writable()) setDirty();
    }

    @Override
    public boolean isDirty() {
        return ledger.writable() && super.isDirty();
    }

    public ResearchLedger ledger() { return ledger; }

    void replaceLedger(ResearchLedger ledger) {
        this.ledger = ledger;
        this.opaqueRaw = null;
        ledger.onChanged(this::markChangedIfWritable);
        if (ledger.writable()) setDirty();
    }

    static void stopped(MinecraftServer server) {
        UNREADABLE_LOCK.remove(server);
    }

    public static ResearchSavedData get(MinecraftServer server) {
        var locked = UNREADABLE_LOCK.get(server);
        if (locked != null) {
            ResearchAuthority.attach(server, locked);
            return locked;
        }
        var storage = server.overworld().getDataStorage();
        var existing = storage.get(TYPE);
        ResearchSavedData data;
        if (existing != null) {
            data = existing;
        } else {
            Path overworldData = net.minecraft.world.level.dimension.DimensionType
                    .getStorageFolder(net.minecraft.world.level.Level.OVERWORLD, server.getWorldPath(LevelResource.ROOT))
                    .resolve("data");
            Path dataFile = SAVE_ID.withSuffix(".dat").resolveAgainst(overworldData);
            if (Files.exists(dataFile)) {
                ReMatter.LOGGER.error("Existing research SavedData file at {} could not be read; locking research read-only to prevent overwrite", dataFile);
                data = UNREADABLE_LOCK.computeIfAbsent(server, ignored -> new ResearchSavedData(ResearchLedger.lockedOpaque(), null));
            } else {
                data = storage.computeIfAbsent(TYPE);
            }
        }
        ResearchAuthority.attach(server, data);
        return data;
    }
}
