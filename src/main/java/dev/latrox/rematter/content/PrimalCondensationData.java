package dev.latrox.rematter.content;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ReservedSubstances;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.data.ChemistryDocuments;
import dev.latrox.rematter.network.ReactorRecipesSync;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.neoforged.fml.LogicalSide;
import net.neoforged.fml.ModList;
import net.neoforged.fml.util.thread.EffectiveSide;
import net.neoforged.neoforge.event.AddServerReloadListenersEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

/**
 * Datapack-driven Primal Reactor Condensation tier registry ({@code data/<ns>/rematter/primal_condensation/*.json}).
 * Enforces real multi-phase matter collapse (never pure FE -> Ur from nothing).
 */
public final class PrimalCondensationData extends SimplePreparableReloadListener<List<PrimalReactorRecipes.CondensationTier>> {
    public static final long MAX_PRIMAL_OUTPUT = 1_000_000L;
    public static final long MAX_ENERGY = MachineEnergyPolicy.MAX_BATCH_ENERGY;
    public static final int MAX_TICKS = 100_000;
    private static final long MAX_INPUT = 10_000_000L;
    private static final int MAX_DOC_CHARS = 16_384;
    private static final Identifier RELOAD_ID = Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "primal_condensation");

    private static volatile @org.jspecify.annotations.Nullable List<PrimalReactorRecipes.CondensationTier> serverLoaded;
    private static volatile @org.jspecify.annotations.Nullable List<PrimalReactorRecipes.CondensationTier> clientSynced;

    private PrimalCondensationData() {}

    public static void register(AddServerReloadListenersEvent event) {
        event.addListener(RELOAD_ID, new PrimalCondensationData());
    }

    public static List<PrimalReactorRecipes.CondensationTier> serverTiers() {
        var loaded = serverLoaded;
        return loaded == null ? PrimalReactorRecipes.CONDENSATION_TIERS : loaded;
    }

    public static List<PrimalReactorRecipes.CondensationTier> clientTiers() {
        var synced = clientSynced;
        return synced == null ? serverTiers() : synced;
    }

    /** PrimalReactorRecipes is also used to build client menus and recipe viewer entries. */
    public static List<PrimalReactorRecipes.CondensationTier> activeTiers() {
        if (EffectiveSide.get() == LogicalSide.SERVER || clientSynced == null) return serverTiers();
        var server = ServerLifecycleHooks.getCurrentServer();
        return server != null && server.isSameThread() ? serverTiers() : clientTiers();
    }

    public static void acceptClientSync(List<PrimalReactorRecipes.CondensationTier> tiers) {
        clientSynced = List.copyOf(tiers);
    }

    public static void clearClientSync() {
        clientSynced = null;
    }

    public static Optional<PrimalReactorRecipes.CondensationTier> parse(Identifier sourceId, JsonObject json) {
        ChemistryDocuments.requireSchema(json);
        if (ChemistryDocuments.disabled(json)) return Optional.empty();
        String id = ChemistryDocuments.optionalString(json, "id", sourceId.toString());
        SubstanceId parsedId = SubstanceId.parse(id);
        String translationKey = ChemistryDocuments.optionalString(json, "translation_key",
                "process." + parsedId.namespace() + "." + parsedId.path().replace('/', '.'));
        var inputsJson = json.get("inputs");
        if (inputsJson == null || !inputsJson.isJsonArray() || inputsJson.getAsJsonArray().isEmpty()
                || inputsJson.getAsJsonArray().size() > ReactorRecipesSync.MAX_INPUTS) {
            throw new IllegalArgumentException("Invalid primal condensation input count: " + id);
        }
        Map<SubstanceKey, Long> inputs = new LinkedHashMap<>();
        for (JsonElement elem : inputsJson.getAsJsonArray()) {
            if (!elem.isJsonObject()) throw new IllegalArgumentException("Invalid input entry in condensation " + id);
            JsonObject obj = elem.getAsJsonObject();
            SubstanceKey key = SubstanceKey.of(
                    ChemistryDocuments.string(obj, "substance"),
                    Phase.valueOf(ChemistryDocuments.string(obj, "phase").toUpperCase(Locale.ROOT)));
            if (ReservedSubstances.reserved(key)) {
                throw new IllegalArgumentException("Primal condensation cannot take Primal Matter as input: " + id);
            }
            long amt = positiveLong(obj, "amount", MAX_INPUT);
            if (inputs.putIfAbsent(key, amt) != null) {
                throw new IllegalArgumentException("Duplicate substance in condensation " + id + ": " + key);
            }
        }
        long primalOutput = positiveLong(json, "primal_output", MAX_PRIMAL_OUTPUT);
        long energy = positiveLong(json, "energy", MAX_ENERGY);
        int ticks = (int) positiveLong(json, "ticks", MAX_TICKS);
        var tier = new PrimalReactorRecipes.CondensationTier(
                parsedId.toString(), translationKey, Map.copyOf(inputs), primalOutput, energy, ticks);
        validate(tier);
        return Optional.of(tier);
    }

    public static void validate(PrimalReactorRecipes.CondensationTier tier) {
        if (tier.id().length() > ReactorRecipesSync.MAX_ID_LENGTH || tier.translationKey().isBlank()
                || tier.translationKey().length() > ReactorRecipesSync.MAX_TRANSLATION_KEY_LENGTH
                || tier.primalOutput() <= 0L || tier.primalOutput() > MAX_PRIMAL_OUTPUT
                || tier.energy() <= 0L || tier.energy() > MAX_ENERGY
                || tier.ticks() <= 0 || tier.ticks() > MAX_TICKS) {
            throw new IllegalArgumentException("Invalid primal condensation: " + tier.id());
        }
        SubstanceId.parse(tier.id());
        ReactorRecipesSync.validateInputs(tier.inputs(), MAX_INPUT);
        EnumSet<Phase> phases = EnumSet.noneOf(Phase.class);
        for (var key : tier.inputs().keySet()) phases.add(key.phase());
        if (phases.size() < 2) {
            throw new IllegalArgumentException("Primal condensation must combine at least 2 physical phases: " + tier.id());
        }
    }

    private static long positiveLong(JsonObject json, String field, long max) {
        JsonElement val = json.get(field);
        if (val == null || !val.isJsonPrimitive() || !val.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException("Expected integer: " + field);
        }
        long n = val.getAsBigDecimal().longValueExact();
        if (n <= 0L || n > max) {
            throw new IllegalArgumentException(field + " out of bounds (1.." + max + "): " + n);
        }
        return n;
    }

    @Override
    protected List<PrimalReactorRecipes.CondensationTier> prepare(ResourceManager manager, ProfilerFiller profiler) {
        String dir = "rematter/primal_condensation";
        Map<Identifier, List<Resource>> resources = new TreeMap<>(manager.listResourceStacks(dir, id -> id.getPath().endsWith(".json")));
        if (resources.size() > ReactorRecipesSync.MAX_ENTRIES) {
            throw new IllegalArgumentException("Too many primal_condensation documents");
        }
        Map<String, PrimalReactorRecipes.CondensationTier> byId = new LinkedHashMap<>();
        for (var entry : resources.entrySet()) {
            Identifier source = entry.getKey();
            String path = source.getPath().substring(dir.length() + 1, source.getPath().length() - 5);
            Identifier logicalId = Identifier.fromNamespaceAndPath(source.getNamespace(), path);
            for (Resource resource : entry.getValue().reversed()) {
                try (Reader reader = resource.openAsReader()) {
                    JsonObject json = JsonParser.parseString(readBounded(reader)).getAsJsonObject();
                    if (!ChemistryDocuments.modsMet(json, ModList.get()::isLoaded)) continue;
                    String id = ChemistryDocuments.optionalString(json, "id", logicalId.toString());
                    Optional<PrimalReactorRecipes.CondensationTier> parsed = parse(logicalId, json);
                    if (parsed.isEmpty()) byId.remove(id);
                    else byId.put(parsed.get().id(), parsed.get());
                    break;
                } catch (RuntimeException | IOException error) {
                    throw new IllegalArgumentException("Invalid primal_condensation in " + source + ": " + error.getMessage(), error);
                }
            }
        }
        List<PrimalReactorRecipes.CondensationTier> out = new ArrayList<>(byId.values());
        out.sort(Comparator.comparingLong(PrimalReactorRecipes.CondensationTier::primalOutput)
                .thenComparing(PrimalReactorRecipes.CondensationTier::id));
        return List.copyOf(out);
    }

    @Override
    protected void apply(List<PrimalReactorRecipes.CondensationTier> tiers, ResourceManager manager, ProfilerFiller profiler) {
        serverLoaded = tiers;
        ReMatter.LOGGER.info("Loaded {} Primal Reactor condensation tiers", tiers.size());
    }

    private static String readBounded(Reader reader) throws IOException {
        StringBuilder sb = new StringBuilder();
        char[] buf = new char[1024];
        int n;
        while ((n = reader.read(buf)) != -1) {
            if (sb.length() + n > MAX_DOC_CHARS) throw new IOException("primal_condensation document too large");
            sb.append(buf, 0, n);
        }
        return sb.toString();
    }
}
