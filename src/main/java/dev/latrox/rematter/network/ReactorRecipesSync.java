package dev.latrox.rematter.network;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ReservedSubstances;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.EnergyReactorFuelData;
import dev.latrox.rematter.content.EnergyReactorRecipes;
import dev.latrox.rematter.content.PrimalCondensationData;
import dev.latrox.rematter.content.PrimalReactorRecipes;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** Synchronizes datapack-loaded Energy Reactor matter fuels and Primal Reactor condensation tiers to clients. */
public final class ReactorRecipesSync {
    public static final int MAX_ENTRIES = 64;
    public static final int MAX_INPUTS = 16;
    public static final int MAX_ID_LENGTH = 128;
    public static final int MAX_TRANSLATION_KEY_LENGTH = 128;

    private ReactorRecipesSync() {}

    public static void validateInputs(Map<SubstanceKey, Long> inputs, long maxAmount) {
        if (inputs.isEmpty() || inputs.size() > MAX_INPUTS) {
            throw new IllegalArgumentException("Invalid reactor input count");
        }
        for (var entry : inputs.entrySet()) {
            if (entry.getKey().id().toString().length() > MAX_ID_LENGTH || ReservedSubstances.reserved(entry.getKey())
                    || entry.getValue() <= 0L || entry.getValue() > maxAmount) {
                throw new IllegalArgumentException("Invalid reactor input: " + entry.getKey());
            }
        }
    }

    private static int bounded(int value, int maximum) {
        if (value < 0 || value > maximum) throw new IllegalArgumentException("Invalid reactor packet value: " + value);
        return value;
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToClient(Payload.TYPE, Payload.CODEC, (payload, context) -> context.enqueueWork(() -> {
            boolean changed = !payload.fuels().equals(EnergyReactorFuelData.clientFuels())
                    || !payload.tiers().equals(PrimalCondensationData.clientTiers());
            EnergyReactorFuelData.acceptClientSync(payload.fuels());
            PrimalCondensationData.acceptClientSync(payload.tiers());
            // The catalogue packet may already have notified recipe viewers during this reload.
            if (changed) ClientChemistry.accept(ClientChemistry.current());
        }));
    }

    public static void sync(OnDatapackSyncEvent event) {
        Payload payload = new Payload(EnergyReactorFuelData.activeFuels(), PrimalCondensationData.serverTiers());
        event.getRelevantPlayers()
                .filter(player -> !(player instanceof FakePlayer))
                .forEach(player -> PacketDistributor.sendToPlayer(player, payload));
    }

    public record Payload(List<EnergyReactorRecipes.MatterFuel> fuels,
                          List<PrimalReactorRecipes.CondensationTier> tiers) implements CustomPacketPayload {
        public static final Type<Payload> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "reactor_recipes_sync"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Payload> CODEC = new StreamCodec<>() {
            @Override
            public Payload decode(RegistryFriendlyByteBuf buf) {
                int fuelCount = bounded(buf.readVarInt(), MAX_ENTRIES);
                List<EnergyReactorRecipes.MatterFuel> fuels = new ArrayList<>(fuelCount);
                for (int i = 0; i < fuelCount; i++) {
                    String id = buf.readUtf(MAX_ID_LENGTH);
                    long fe = buf.readVarLong();
                    Map<SubstanceKey, Long> inputs = readInputs(buf);
                    fuels.add(new EnergyReactorRecipes.MatterFuel(id, fe, inputs));
                }
                int tierCount = bounded(buf.readVarInt(), MAX_ENTRIES);
                List<PrimalReactorRecipes.CondensationTier> tiers = new ArrayList<>(tierCount);
                for (int i = 0; i < tierCount; i++) {
                    String id = buf.readUtf(MAX_ID_LENGTH);
                    String tr = buf.readUtf(MAX_TRANSLATION_KEY_LENGTH);
                    Map<SubstanceKey, Long> inputs = readInputs(buf);
                    long primal = buf.readVarLong();
                    long energy = buf.readVarLong();
                    int ticks = buf.readVarInt();
                    tiers.add(new PrimalReactorRecipes.CondensationTier(id, tr, inputs, primal, energy, ticks));
                }
                return new Payload(fuels, tiers);
            }

            @Override
            public void encode(RegistryFriendlyByteBuf buf, Payload p) {
                buf.writeVarInt(p.fuels.size());
                for (var fuel : p.fuels) {
                    buf.writeUtf(fuel.id(), MAX_ID_LENGTH);
                    buf.writeVarLong(fuel.fePerCorePerTick());
                    writeInputs(buf, fuel.inputsPerCorePerTick());
                }
                buf.writeVarInt(p.tiers.size());
                for (var tier : p.tiers) {
                    buf.writeUtf(tier.id(), MAX_ID_LENGTH);
                    buf.writeUtf(tier.translationKey(), MAX_TRANSLATION_KEY_LENGTH);
                    writeInputs(buf, tier.inputs());
                    buf.writeVarLong(tier.primalOutput());
                    buf.writeVarLong(tier.energy());
                    buf.writeVarInt(tier.ticks());
                }
            }

            private Map<SubstanceKey, Long> readInputs(RegistryFriendlyByteBuf buf) {
                int count = bounded(buf.readVarInt(), MAX_INPUTS);
                Map<SubstanceKey, Long> map = new LinkedHashMap<>(count);
                for (int i = 0; i < count; i++) {
                    String sub = buf.readUtf(MAX_ID_LENGTH);
                    Phase phase = Phase.values()[bounded(buf.readVarInt(), Phase.values().length - 1)];
                    long amt = buf.readVarLong();
                    if (map.putIfAbsent(SubstanceKey.of(sub, phase), amt) != null) {
                        throw new IllegalArgumentException("Duplicate reactor input");
                    }
                }
                return Map.copyOf(map);
            }

            private void writeInputs(RegistryFriendlyByteBuf buf, Map<SubstanceKey, Long> map) {
                buf.writeVarInt(map.size());
                for (var entry : map.entrySet()) {
                    buf.writeUtf(entry.getKey().id().toString(), MAX_ID_LENGTH);
                    buf.writeVarInt(entry.getKey().phase().ordinal());
                    buf.writeVarLong(entry.getValue());
                }
            }
        };

        // Validate once at both boundaries. Only immutable, validated payloads can reach encode.
        public Payload {
            bounded(fuels.size(), MAX_ENTRIES);
            bounded(tiers.size(), MAX_ENTRIES);
            fuels = List.copyOf(fuels);
            var ids = new HashSet<String>();
            for (var fuel : fuels) {
                EnergyReactorFuelData.validate(fuel);
                if (!ids.add(fuel.id())) throw new IllegalArgumentException("Duplicate reactor fuel");
            }
            ids.clear();
            var frozen = new ArrayList<PrimalReactorRecipes.CondensationTier>(tiers.size());
            for (var tier : tiers) {
                PrimalCondensationData.validate(tier);
                if (!ids.add(tier.id())) throw new IllegalArgumentException("Duplicate condensation tier");
                frozen.add(new PrimalReactorRecipes.CondensationTier(tier.id(), tier.translationKey(),
                        Map.copyOf(tier.inputs()), tier.primalOutput(), tier.energy(), tier.ticks()));
            }
            tiers = List.copyOf(frozen);
        }

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }
}
