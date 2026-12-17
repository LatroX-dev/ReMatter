package dev.latrox.rematter.network;

import dev.latrox.rematter.chemistry.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.Inflater;

/** Versioned, bounded catalogue transport. Contains recipes, never player inventories. */
public final class CatalogWireCodec {
    public static final int MAX_COMPRESSED_BYTES = 524_288;
    private static final int MAX_RAW_BYTES = 16_777_216;
    private static final int MAX_RECORDS = ChemistryRegistry.MAX_SYNTHESIS_ENTRIES;
    private static final int MAX_AMOUNTS = 1_024;
    public static final int VERSION = 18;
    private static final int MAX_STRING_LENGTH = 512;

    private CatalogWireCodec() {}

    public static byte[] encode(ChemistryRegistry registry) {
        try {
            BoundedBytes raw = new BoundedBytes(MAX_RAW_BYTES);
            DataOutputStream out = new DataOutputStream(raw);
            out.writeInt(VERSION);
            writeCount(out, registry.substances().size(), ChemistryRegistry.MAX_SUBSTANCES);
            for (SubstanceDefinition value : registry.substances()) {
                string(out, value.id().toString());
                string(out, value.translationKey());
                string(out, value.symbol());
                string(out, value.kind().name());
                writeCount(out, value.composition().elements().size(), MAX_AMOUNTS);
                for (var element : value.composition().elements().entrySet()) {
                    string(out, element.getKey().toString()); out.writeLong(element.getValue());
                }
                writeCount(out, value.phases().size(), Phase.values().length);
                for (Phase phase : Phase.values()) if (value.phases().contains(phase)) string(out, phase.name());
            }
            writeCount(out, registry.profiles().size(), ChemistryRegistry.MAX_MATERIAL_PROFILES);
            // The registry iterates in ID order. Keep the two columns separate to give
            // DEFLATE a longer run of similar suffixes, then similar material records.
            String previous = "";
            for (MaterialProfile value : registry.profiles()) {
                ItemIdDelta.write(out, previous, value.itemId(), MAX_STRING_LENGTH);
                previous = value.itemId();
            }
            var indices = new HashMap<SubstanceKey, Integer>();
            for (var definition : registry.substances()) {
                for (Phase phase : Phase.values()) {
                    if (definition.phases().contains(phase)) {
                        indices.put(new SubstanceKey(definition.id(), phase), indices.size());
                    }
                }
            }
            for (MaterialProfile value : registry.profiles()) {
                out.writeByte(value.itemCount());
                profileAmounts(out, value.matter(), indices);
                boolean customSynth = !value.synthesisMatter().equals(value.matter());
                out.writeBoolean(customSynth);
                if (customSynth) profileAmounts(out, value.synthesisMatter(), indices);
                CatalogNumber.write(out, value.decompositionEnergy());
                CatalogNumber.write(out, value.synthesisEnergy());
                CatalogNumber.write(out, value.ticks());
            }
            writeCount(out, registry.fluidProfiles().size(), ChemistryRegistry.MAX_FLUID_PROFILES);
            for (FluidProfile value : registry.fluidProfiles()) {
                string(out, value.fluidId()); out.writeInt(value.amount()); amounts(out, value.matter());
                out.writeLong(value.decompositionEnergy()); out.writeLong(value.synthesisEnergy()); out.writeInt(value.ticks());
            }
            writeCount(out, registry.processes().size(), ChemistryRegistry.MAX_PROCESSES);
            for (ProcessRecipe value : registry.processes()) {
                string(out, value.id().toString()); string(out, value.type().name());
                amounts(out, value.inputs()); amounts(out, value.outputs());
                out.writeLong(value.energy()); out.writeInt(value.ticks()); string(out, value.requiresAdvancement());
                out.writeInt(value.minField());out.writeBoolean(value.requiresKnownOutputs());string(out,value.product()==null?"":value.product().toString());string(out,value.catalyst());
            }
            writeCount(out, registry.environmentSources().size(), ChemistryRegistry.MAX_PROCESSES);
            for (EnvironmentSource value : registry.environmentSources()) {
                string(out, value.id().toString()); amounts(out, value.outputs());
                out.writeLong(value.energy()); out.writeInt(value.ticks()); out.writeBoolean(value.requiresOpenAir());
                string(out, value.probeBelow());
                writeCount(out, value.dimensions().size(), 32);
                for (String dimension : new TreeSet<>(value.dimensions())) string(out, dimension);
                writeCount(out, value.biomes().size(), 64);
                for (String biome : new TreeSet<>(value.biomes())) string(out, biome);
                writeCount(out, value.biomeTags().size(), 32);
                for (String tag : new TreeSet<>(value.biomeTags())) string(out, tag);
                out.writeInt(value.minY());
                out.writeInt(value.maxY());
            }
            writeCount(out, registry.synthesisPolicy().entries().size(), MAX_RECORDS);
            for (var entry : registry.synthesisPolicy().entries().entrySet()) {
                string(out, entry.getKey()); string(out, entry.getValue().name());
                var requirement = registry.synthesisPolicy().requirement(entry.getKey());
                string(out, requirement.machine()); out.writeInt(requirement.tier()); string(out, requirement.advancement());
            }
            writeCount(out, registry.synthesisPolicy().canonicalAliases().size(), MAX_RECORDS);
            for (var alias : registry.synthesisPolicy().canonicalAliases().entrySet()) {
                string(out, alias.getKey()); string(out, alias.getValue());
            }
            writeCount(out, registry.passiveComponents().size(), PassiveComponents.MAX_ENTRIES);
            for (String componentId : registry.passiveComponents()) {
                string(out, componentId);
            }
            out.flush();
            // The first player after a reload pays for compression on the server thread.
            // Keep the expensive pass available for packs close to the packet limit.
            try {
                return compress(raw, Deflater.DEFAULT_COMPRESSION);
            } catch (IllegalArgumentException tooLarge) {
                return compress(raw, Deflater.BEST_COMPRESSION);
            }
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot encode chemistry catalogue", error);
        }
    }

    private static byte[] compress(BoundedBytes raw, int level) throws IOException {
        var compressed = new BoundedBytes(MAX_COMPRESSED_BYTES);
        try (var deflater = new Deflater(level);
             var zip = new DeflaterOutputStream(compressed, deflater, 8192)) {
            raw.writeTo(zip);
        }
        return compressed.toByteArray();
    }

    public static ChemistryRegistry decode(byte[] compressed) {
        if (compressed.length == 0 || compressed.length > MAX_COMPRESSED_BYTES) {
            throw new IllegalArgumentException("Invalid chemistry catalogue size");
        }
        try {
            BoundedBytes raw = new BoundedBytes(MAX_RAW_BYTES);
            Inflater inflater = new Inflater();
            try {
                inflater.setInput(compressed);
                byte[] buffer = new byte[4096];
                while (!inflater.finished()) {
                    int n = inflater.inflate(buffer);
                    if (n > 0) {
                        raw.write(buffer, 0, n);
                    } else if (inflater.needsInput() || inflater.needsDictionary()) {
                        throw new IllegalArgumentException("Truncated or invalid chemistry catalogue");
                    }
                }
                if (inflater.getRemaining() != 0) {
                    throw new IllegalArgumentException("Trailing compressed chemistry catalogue data");
                }
            } catch (DataFormatException error) {
                throw new IllegalArgumentException("Invalid chemistry catalogue", error);
            } finally {
                inflater.end();
            }
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(raw.toByteArray()));
            if (in.readInt() != VERSION) throw new IllegalArgumentException("Unsupported chemistry catalogue version");
            ChemistryRegistry.Builder builder = ChemistryRegistry.builder();
            int substances = count(in, ChemistryRegistry.MAX_SUBSTANCES);
            var keys = new ArrayList<SubstanceKey>();
            for (int i = 0; i < substances; i++) {
                SubstanceId id = SubstanceId.parse(string(in));
                String translation = string(in), symbol = string(in);
                SubstanceKind kind = SubstanceKind.valueOf(string(in));
                Map<SubstanceId, Long> composition = new TreeMap<>();
                int elements = count(in, MAX_AMOUNTS);
                for (int e = 0; e < elements; e++) {
                    if (composition.putIfAbsent(SubstanceId.parse(string(in)), in.readLong()) != null) {
                        throw new IllegalArgumentException("Duplicate element in catalogue");
                    }
                }
                EnumSet<Phase> phases = EnumSet.noneOf(Phase.class);
                int phaseCount = count(in, Phase.values().length);
                for (int p = 0; p < phaseCount; p++) {
                    if (!phases.add(Phase.valueOf(string(in)))) throw new IllegalArgumentException("Duplicate phase");
                }
                builder.addSubstance(new SubstanceDefinition(id, translation, symbol, kind, new Composition(composition), phases));
                // EnumSet iteration follows the same phase order as the encoder.
                for (Phase phase : phases) keys.add(new SubstanceKey(id, phase));
            }
            int profiles = count(in, ChemistryRegistry.MAX_MATERIAL_PROFILES);
            String previous = "";
            var items = new ArrayList<String>(profiles);
            for (int i = 0; i < profiles; i++) {
                String item = ItemIdDelta.read(in, previous, MAX_STRING_LENGTH);
                if (item.compareTo(previous) <= 0) throw new IllegalArgumentException("Unsorted profile IDs");
                items.add(item);
                previous = item;
            }
            for (String item : items) {
                int count = in.readUnsignedByte();
                Map<SubstanceKey, Long> matter = profileAmounts(in, keys);
                Map<SubstanceKey, Long> synthMatter = in.readBoolean() ? profileAmounts(in, keys) : matter;
                builder.addProfile(new MaterialProfile(item, count, matter, synthMatter,
                        CatalogNumber.read(in, Long.MAX_VALUE), CatalogNumber.read(in, Long.MAX_VALUE),
                        (int) CatalogNumber.read(in, Integer.MAX_VALUE)));
            }
            int fluids = count(in, ChemistryRegistry.MAX_FLUID_PROFILES);
            for (int i = 0; i < fluids; i++) {
                builder.addFluidProfile(new FluidProfile(string(in), in.readInt(), amounts(in), in.readLong(), in.readLong(), in.readInt()));
            }
            int processes = count(in, ChemistryRegistry.MAX_PROCESSES);
            for (int i = 0; i < processes; i++) {
                builder.addProcess(new ProcessRecipe(SubstanceId.parse(string(in)), ProcessType.valueOf(string(in)),
                        amounts(in), amounts(in), in.readLong(), in.readInt(), string(in),in.readInt(),in.readBoolean(),optionalId(string(in)),string(in)));
            }
            int sources = count(in, ChemistryRegistry.MAX_PROCESSES);
            for (int i = 0; i < sources; i++) {
                var id = SubstanceId.parse(string(in)); var outputs = amounts(in); long energy = in.readLong(); int ticks = in.readInt();
                boolean open = in.readBoolean(); String probeBelow = string(in); int dimensions = count(in, 32); var worlds = new TreeSet<String>();
                for (int d = 0; d < dimensions; d++) if (!worlds.add(string(in))) throw new IllegalArgumentException("Duplicate source dimension");
                int biomeCount = count(in, 64); var biomes = new TreeSet<String>();
                for (int b = 0; b < biomeCount; b++) if (!biomes.add(string(in))) throw new IllegalArgumentException("Duplicate source biome");
                int tagCount = count(in, 32); var biomeTags = new TreeSet<String>();
                for (int t = 0; t < tagCount; t++) if (!biomeTags.add(string(in))) throw new IllegalArgumentException("Duplicate source biome tag");
                int minY = in.readInt();
                int maxY = in.readInt();
                builder.addEnvironmentSource(new EnvironmentSource(id, outputs, energy, ticks, worlds, open, probeBelow, biomes, biomeTags, minY, maxY));
            }
            int permissions = count(in, MAX_RECORDS);
            for (int i = 0; i < permissions; i++) {
                String id = string(in); var category = SynthesisCategory.valueOf(string(in));
                builder.allowSynthesis(id, category, new SynthesisRequirement(string(in), in.readInt(), string(in)));
            }
            int aliasCount = count(in, MAX_RECORDS);
            if (aliasCount > 0) {
                Map<String, String> aliases = new TreeMap<>();
                for (int i = 0; i < aliasCount; i++) {
                    if (aliases.putIfAbsent(string(in), string(in)) != null) {
                        throw new IllegalArgumentException("Duplicate canonical alias in catalogue");
                    }
                }
                builder.canonicalAliases(aliases);
            }
            int passiveCount = count(in, PassiveComponents.MAX_ENTRIES);
            if (passiveCount > 0) {
                Set<String> seenPassive = new HashSet<>(passiveCount);
                for (int i = 0; i < passiveCount; i++) {
                    String id = string(in);
                    if (!seenPassive.add(id)) {
                        throw new IllegalArgumentException("Duplicate passive component in catalogue");
                    }
                    builder.addPassiveComponent(id);
                }
            }
            if (in.read() != -1) throw new IllegalArgumentException("Trailing chemistry catalogue data");
            return builder.build();
        } catch (IOException error) {
            throw new IllegalArgumentException("Invalid chemistry catalogue", error);
        }
    }

    private static SubstanceId optionalId(String id){return id.isEmpty()?null:SubstanceId.parse(id);}

    // Indices are local to one packet, including the phase. Never persist them in a world.
    private static void profileAmounts(DataOutputStream out, Map<SubstanceKey, Long> amounts,
                                       Map<SubstanceKey, Integer> indices) throws IOException {
        writeCount(out, amounts.size(), MAX_AMOUNTS);
        for (var entry : amounts.entrySet()) {
            Integer index = indices.get(entry.getKey());
            if (index == null || index > 0xffff) throw new IllegalArgumentException("Invalid profile substance");
            out.writeShort(index);
            out.writeLong(entry.getValue());
        }
    }

    private static Map<SubstanceKey, Long> profileAmounts(DataInputStream in, List<SubstanceKey> keys) throws IOException {
        int count = count(in, Math.min(MAX_AMOUNTS, keys.size()));
        if (count == 0) throw new IllegalArgumentException("Empty profile amounts");
        var amounts = new TreeMap<SubstanceKey, Long>();
        for (int i = 0; i < count; i++) {
            int index = in.readUnsignedShort();
            if (index >= keys.size()) throw new IllegalArgumentException("Invalid profile substance index");
            if (amounts.putIfAbsent(keys.get(index), in.readLong()) != null) {
                throw new IllegalArgumentException("Duplicate profile substance");
            }
        }
        return amounts;
    }

    private static void amounts(DataOutputStream out, Map<SubstanceKey, Long> values) throws IOException {
        writeCount(out, values.size(), MAX_AMOUNTS);
        for (var value : values.entrySet()) {
            string(out, value.getKey().id().toString()); string(out, value.getKey().phase().name()); out.writeLong(value.getValue());
        }
    }

    private static Map<SubstanceKey, Long> amounts(DataInputStream in) throws IOException {
        Map<SubstanceKey, Long> values = new TreeMap<>();
        int count = count(in, MAX_AMOUNTS);
        for (int i = 0; i < count; i++) {
            SubstanceKey key = SubstanceKey.of(string(in), Phase.valueOf(string(in)));
            if (values.putIfAbsent(key, in.readLong()) != null) throw new IllegalArgumentException("Duplicate quantity");
        }
        return values;
    }

    private static void writeCount(DataOutputStream out, int count, int maximum) throws IOException {
        if (count < 0 || count > maximum) throw new IllegalArgumentException("Chemistry catalogue entry limit exceeded");
        out.writeInt(count);
    }

    private static int count(DataInputStream in, int maximum) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > maximum) throw new IllegalArgumentException("Invalid chemistry catalogue entry count");
        return count;
    }

    private static void string(DataOutputStream out, String value) throws IOException {
        if (value.length() > MAX_STRING_LENGTH) throw new IllegalArgumentException("Chemistry catalogue string exceeds 512 characters");
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        writeCount(out, bytes.length, 2_048); out.write(bytes);
    }

    private static String string(DataInputStream in) throws IOException {
        int count = count(in, 2_048);
        byte[] bytes = in.readNBytes(count);
        if (bytes.length != count) throw new EOFException("Truncated chemistry catalogue string");
        String value = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();
        if (value.length() > MAX_STRING_LENGTH) throw new IllegalArgumentException("Chemistry catalogue string exceeds 512 characters");
        return value;
    }

    private static final class BoundedBytes extends ByteArrayOutputStream {
        private final int maximum;
        BoundedBytes(int maximum) { this.maximum = maximum; }
        @Override public synchronized void write(int value) {
            if (count >= maximum) throw new IllegalArgumentException("Chemistry catalogue exceeds size limit");
            super.write(value);
        }
        @Override public synchronized void write(byte[] bytes, int offset, int length) {
            if (length > maximum - count) throw new IllegalArgumentException("Chemistry catalogue exceeds size limit");
            super.write(bytes, offset, length);
        }
    }
}
