package dev.latrox.rematter.content;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ReservedSubstances;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.data.ChemistryDocuments;
import dev.latrox.rematter.network.ReactorRecipesSync;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Comparator;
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
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.event.AddServerReloadListenersEvent;

/**
 * Datapack-driven Energy Reactor Matter Fuel registry ({@code data/<ns>/rematter/energy_reactor_fuel/*.json}).
 * Falls back cleanly to {@link EnergyReactorRecipes#MATTER_FUELS} outside a loaded world/datapack context.
 */
public final class EnergyReactorFuelData extends SimplePreparableReloadListener<List<EnergyReactorRecipes.MatterFuel>> {
    public static final long MAX_FE_PER_CORE_PER_TICK = 10_000_000L;
    public static final long MAX_INPUT_PER_CORE_PER_TICK = 1_000_000L;
    private static final int MAX_DOC_CHARS = 16_384;
    private static final Identifier RELOAD_ID = Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "energy_reactor_fuels");

    private static volatile @org.jspecify.annotations.Nullable List<EnergyReactorRecipes.MatterFuel> serverLoaded;
    private static volatile @org.jspecify.annotations.Nullable List<EnergyReactorRecipes.MatterFuel> clientSynced;

    private EnergyReactorFuelData() {}

    public static void register(AddServerReloadListenersEvent event) {
        event.addListener(RELOAD_ID, new EnergyReactorFuelData());
    }

    /** Server recipe lookups never consult the integrated client's last packet. */
    public static List<EnergyReactorRecipes.MatterFuel> activeFuels() {
        var loaded = serverLoaded;
        return loaded == null ? EnergyReactorRecipes.MATTER_FUELS : loaded;
    }

    public static List<EnergyReactorRecipes.MatterFuel> clientFuels() {
        var synced = clientSynced;
        return synced == null ? activeFuels() : synced;
    }

    public static void acceptClientSync(List<EnergyReactorRecipes.MatterFuel> fuels) {
        clientSynced = List.copyOf(fuels);
    }

    public static void clearClientSync() {
        clientSynced = null;
    }

    public static Optional<EnergyReactorRecipes.MatterFuel> parse(String fallbackId, JsonObject json) {
        ChemistryDocuments.requireSchema(json);
        if (ChemistryDocuments.disabled(json)) return Optional.empty();
        String id = ChemistryDocuments.optionalString(json, "id", fallbackId).toLowerCase(Locale.ROOT);
        long fe = positiveLong(json, "fe_per_core_per_tick", MAX_FE_PER_CORE_PER_TICK);
        var inputsJson = json.get("inputs");
        if (inputsJson == null || !inputsJson.isJsonArray() || inputsJson.getAsJsonArray().isEmpty()
                || inputsJson.getAsJsonArray().size() > ReactorRecipesSync.MAX_INPUTS) {
            throw new IllegalArgumentException("Invalid energy reactor fuel input count: " + id);
        }
        Map<SubstanceKey, Long> inputs = new LinkedHashMap<>();
        for (JsonElement elem : inputsJson.getAsJsonArray()) {
            if (!elem.isJsonObject()) throw new IllegalArgumentException("Invalid input entry in fuel " + id);
            JsonObject obj = elem.getAsJsonObject();
            SubstanceKey key = SubstanceKey.of(
                    ChemistryDocuments.string(obj, "substance"),
                    Phase.valueOf(ChemistryDocuments.string(obj, "phase").toUpperCase(Locale.ROOT)));
            if (ReservedSubstances.reserved(key)) {
                throw new IllegalArgumentException("Matter fuel cannot consume reserved Primal Matter: " + id);
            }
            long amt = positiveLong(obj, "amount", MAX_INPUT_PER_CORE_PER_TICK);
            if (inputs.putIfAbsent(key, amt) != null) {
                throw new IllegalArgumentException("Duplicate substance in fuel " + id + ": " + key);
            }
        }
        var fuel = new EnergyReactorRecipes.MatterFuel(id, fe, inputs);
        validate(fuel);
        return Optional.of(fuel);
    }

    public static void validate(EnergyReactorRecipes.MatterFuel fuel) {
        String id = fuel.id();
        if (id.isEmpty() || id.length() > ReactorRecipesSync.MAX_ID_LENGTH || !id.matches("[a-z0-9_./:-]+")
                || fuel.fePerCorePerTick() <= 0L || fuel.fePerCorePerTick() > MAX_FE_PER_CORE_PER_TICK) {
            throw new IllegalArgumentException("Invalid energy reactor fuel: " + id);
        }
        ReactorRecipesSync.validateInputs(fuel.inputsPerCorePerTick(), MAX_INPUT_PER_CORE_PER_TICK);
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
    protected List<EnergyReactorRecipes.MatterFuel> prepare(ResourceManager manager, ProfilerFiller profiler) {
        String dir = "rematter/energy_reactor_fuel";
        Map<Identifier, List<Resource>> resources = new TreeMap<>(manager.listResourceStacks(dir, id -> id.getPath().endsWith(".json")));
        if (resources.size() > ReactorRecipesSync.MAX_ENTRIES) {
            throw new IllegalArgumentException("Too many energy_reactor_fuel documents");
        }
        Map<String, EnergyReactorRecipes.MatterFuel> byId = new LinkedHashMap<>();
        for (var entry : resources.entrySet()) {
            Identifier source = entry.getKey();
            String path = source.getPath().substring(dir.length() + 1, source.getPath().length() - 5);
            for (Resource resource : entry.getValue().reversed()) {
                try (Reader reader = resource.openAsReader()) {
                    JsonObject json = JsonParser.parseString(readBounded(reader)).getAsJsonObject();
                    if (!ChemistryDocuments.modsMet(json, ModList.get()::isLoaded)) continue;
                    String id = ChemistryDocuments.optionalString(json, "id", path).toLowerCase(Locale.ROOT);
                    Optional<EnergyReactorRecipes.MatterFuel> parsed = parse(path, json);
                    if (parsed.isEmpty()) byId.remove(id);
                    else byId.put(parsed.get().id(), parsed.get());
                    break;
                } catch (RuntimeException | IOException error) {
                    throw new IllegalArgumentException("Invalid energy_reactor_fuel in " + source + ": " + error.getMessage(), error);
                }
            }
        }
        List<EnergyReactorRecipes.MatterFuel> out = new ArrayList<>(byId.values());
        out.sort(Comparator.comparingLong(EnergyReactorRecipes.MatterFuel::fePerCorePerTick).reversed()
                .thenComparing(EnergyReactorRecipes.MatterFuel::id));
        return List.copyOf(out);
    }

    @Override
    protected void apply(List<EnergyReactorRecipes.MatterFuel> fuels, ResourceManager manager, ProfilerFiller profiler) {
        serverLoaded = fuels;
        ReMatter.LOGGER.info("Loaded {} Energy Reactor matter fuels", fuels.size());
    }

    private static String readBounded(Reader reader) throws IOException {
        StringBuilder sb = new StringBuilder();
        char[] buf = new char[1024];
        int n;
        while ((n = reader.read(buf)) != -1) {
            if (sb.length() + n > MAX_DOC_CHARS) throw new IOException("energy_reactor_fuel document too large");
            sb.append(buf, 0, n);
        }
        return sb.toString();
    }
}
