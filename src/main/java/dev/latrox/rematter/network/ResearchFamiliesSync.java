package dev.latrox.rematter.network;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.research.DiscoveryTier;
import dev.latrox.rematter.research.MaterialResearch;
import dev.latrox.rematter.research.ResearchCatalogue;
import dev.latrox.rematter.research.ResearchData;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.TreeSet;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** Synchronizes public research family membership and derivation metadata (read-only display only). */
public final class ResearchFamiliesSync {
    public static final int VERSION = 4;
    public static final String PROTOCOL = Integer.toString(VERSION);
    public static final int MAX_COMPRESSED_BYTES = 1_048_576;
    private static final int MAX_RAW_BYTES = 8_388_608;
    private static final int MAX_FAMILIES = 8_192;

    private static volatile ResearchCatalogue cachedCatalogue;
    private static volatile Payload cachedPayload;

    private ResearchFamiliesSync() {}

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar(PROTOCOL).playToClient(Payload.TYPE, Payload.CODEC, (payload, context) ->
                ClientResearchFamilies.accept(decode(payload.bytes())));
    }

    public static void sync(OnDatapackSyncEvent event) {
        ResearchCatalogue catalogue = ResearchData.current();
        if (catalogue != cachedCatalogue) {
            cachedPayload = new Payload(encode(catalogue));
            cachedCatalogue = catalogue;
        }
        Payload payload = cachedPayload;
        event.getRelevantPlayers()
                .filter(player -> !(player instanceof FakePlayer))
                .forEach(player -> PacketDistributor.sendToPlayer(player, payload));
    }

    public static byte[] encode(ResearchCatalogue catalogue) {
        try {
            var raw = new LimitedBytes(MAX_RAW_BYTES);
            var out = new DataOutputStream(raw);
            out.writeInt(VERSION);
            var families = catalogue.families();
            out.writeInt(families.size());
            for (MaterialResearch family : families) {
                out.writeUTF(family.id());
                out.writeUTF(family.name());
                out.writeBoolean(family.derive());
                out.writeBoolean(family.startingKnowledge());
                out.writeByte(family.discoveryTier() == null ? 0 : family.discoveryTier().ordinal() + 1);
                out.writeUTF(family.requiredDimension());
                out.writeLong(family.derivePrimal());
                out.writeInt(family.items().size());
                // Sorted item IDs often differ only by a color or block shape.
                // Store how much of the previous tail to replace, then the new suffix.
                String previous = "";
                for (String item : new TreeSet<>(family.items())) {
                    ItemIdDelta.write(out, previous, item, MaterialResearch.MAX_ID_LENGTH);
                    previous = item;
                }
                out.writeInt(family.substances().size());
                for (SubstanceKey key : new TreeSet<>(family.substances())) {
                    out.writeUTF(key.id().toString());
                    out.writeByte(key.phase().ordinal());
                }
            }
            out.flush();
            var compressed = new LimitedBytes(MAX_COMPRESSED_BYTES);
            try (var deflater = new Deflater(Deflater.BEST_COMPRESSION);
                 var zip = new DeflaterOutputStream(compressed, deflater)) {
                raw.writeTo(zip);
            }
            return compressed.toByteArray();
        } catch (IOException problem) {
            throw new IllegalArgumentException("Cannot encode research families", problem);
        }
    }

    public static ResearchCatalogue decode(byte[] compressed) {
        if (compressed.length == 0 || compressed.length > MAX_COMPRESSED_BYTES) {
            throw new IllegalArgumentException("Invalid research families payload size");
        }
        try {
            var raw = new LimitedBytes(MAX_RAW_BYTES);
            try (var zip = new InflaterInputStream(new ByteArrayInputStream(compressed))) {
                zip.transferTo(raw);
            }
            var in = new DataInputStream(new ByteArrayInputStream(raw.toByteArray()));
            if (in.readInt() != VERSION) {
                throw new IllegalArgumentException("Unsupported research families protocol version");
            }
            int familyCount = count(in, MAX_FAMILIES);
            var families = new ArrayList<MaterialResearch>(familyCount);
            int remaining = ChemistryRegistry.MAX_MATERIAL_PROFILES;
            for (int i = 0; i < familyCount; i++) {
                String id = in.readUTF();
                String name = in.readUTF();
                boolean derive = in.readBoolean();
                boolean starting = in.readBoolean();
                int tierCode = in.readUnsignedByte();
                DiscoveryTier tier = tierCode == 0 ? null : DiscoveryTier.of(tierCode);
                String dimension = in.readUTF();
                long derivePrimal = in.readLong();
                int itemCount = count(in, Math.min(MaterialResearch.MAX_ITEMS, remaining));
                remaining -= itemCount;
                var items = new TreeSet<String>();
                String previous = "";
                for (int j = 0; j < itemCount; j++) {
                    String item = ItemIdDelta.read(in, previous, MaterialResearch.MAX_ID_LENGTH);
                    if (item.compareTo(previous) <= 0) throw new IllegalArgumentException("Unsorted research items");
                    items.add(item);
                    previous = item;
                }
                int subCount = count(in, MaterialResearch.MAX_SUBSTANCES);
                var substances = new TreeSet<SubstanceKey>();
                for (int j = 0; j < subCount; j++) {
                    var subId = SubstanceId.parse(in.readUTF());
                    int phaseIdx = in.readUnsignedByte();
                    if (phaseIdx >= Phase.values().length) throw new IllegalArgumentException("Invalid phase");
                    substances.add(new SubstanceKey(subId, Phase.values()[phaseIdx]));
                }
                families.add(new MaterialResearch(id, name, items, substances, derive, starting, tier, dimension, derivePrimal));
            }
            if (in.read() != -1) {
                throw new IllegalArgumentException("Trailing research families bytes");
            }
            return new ResearchCatalogue(families);
        } catch (IOException problem) {
            throw new IllegalArgumentException("Cannot decode research families", problem);
        }
    }

    private static int count(DataInputStream in, int max) throws IOException {
        int value = in.readInt();
        if (value < 0 || value > max) throw new IllegalArgumentException("Research family count out of bounds: " + value);
        return value;
    }

    private static final class LimitedBytes extends ByteArrayOutputStream {
        private final int limit;
        LimitedBytes(int limit) { this.limit = limit; }
        @Override public synchronized void write(int b) { check(1); super.write(b); }
        @Override public synchronized void write(byte[] b, int off, int len) { check(len); super.write(b, off, len); }
        private void check(int len) {
            if (len < 0 || count > limit - len) throw new IllegalArgumentException("Research families payload exceeds limit");
        }
    }

    public record Payload(byte[] bytes) implements CustomPacketPayload {
        public static final Type<Payload> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "research_families"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Payload> CODEC = new StreamCodec<>() {
            @Override public Payload decode(RegistryFriendlyByteBuf buffer) {
                return new Payload(buffer.readByteArray(MAX_COMPRESSED_BYTES));
            }
            @Override public void encode(RegistryFriendlyByteBuf buffer, Payload payload) {
                buffer.writeByteArray(payload.bytes);
            }
        };
        public Payload {
            if (bytes.length == 0 || bytes.length > MAX_COMPRESSED_BYTES) {
                throw new IllegalArgumentException("Invalid research families payload size");
            }
            bytes = bytes.clone();
        }
        @Override public byte[] bytes() { return bytes.clone(); }
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }
}
