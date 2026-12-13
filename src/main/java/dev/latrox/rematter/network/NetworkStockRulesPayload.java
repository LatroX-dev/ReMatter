package dev.latrox.rematter.network;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.client.ClientNetworkStockRules;
import dev.latrox.rematter.content.MachineKind;
import dev.latrox.rematter.content.MachineMenu;
import dev.latrox.rematter.content.MachineSnapshot;
import dev.latrox.rematter.content.NetworkStockRulesSavedData;
import dev.latrox.rematter.content.NetworkStockRulesSavedData.BatchPreset;
import dev.latrox.rematter.content.NetworkStockRulesSavedData.StandingRule;
import dev.latrox.rematter.content.TerminalBatchPlanner.TargetKind;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** Synchronizes and updates per-owner central Standing Rules and saved Batch Presets. */
public final class NetworkStockRulesPayload {
    private NetworkStockRulesPayload() {}

    private static StandingRule readRule(RegistryFriendlyByteBuf buf) {
        return new StandingRule(
                buf.readUtf(NetworkStockRulesSavedData.MAX_ID_LENGTH),
                buf.readEnum(TargetKind.class),
                buf.readUtf(MachineSnapshot.MAX_SUBSTANCE_ID_LENGTH),
                buf.readUtf(NetworkStockRulesSavedData.MAX_PHASE_LENGTH),
                buf.readVarLong(),
                buf.readVarInt(),
                buf.readBoolean());
    }

    private static void writeRule(RegistryFriendlyByteBuf buf, StandingRule r) {
        buf.writeUtf(r.id(), NetworkStockRulesSavedData.MAX_ID_LENGTH);
        buf.writeEnum(r.targetKind());
        buf.writeUtf(r.targetId(), MachineSnapshot.MAX_SUBSTANCE_ID_LENGTH);
        buf.writeUtf(r.phase(), NetworkStockRulesSavedData.MAX_PHASE_LENGTH);
        buf.writeVarLong(r.minStock());
        buf.writeVarInt(r.batchSize());
        buf.writeBoolean(r.enabled());
    }

    private static BatchPreset readPreset(RegistryFriendlyByteBuf buf) {
        return new BatchPreset(
                buf.readUtf(NetworkStockRulesSavedData.MAX_NAME_LENGTH),
                buf.readEnum(TargetKind.class),
                buf.readUtf(MachineSnapshot.MAX_SUBSTANCE_ID_LENGTH),
                buf.readUtf(NetworkStockRulesSavedData.MAX_PHASE_LENGTH),
                buf.readVarInt());
    }

    private static void writePreset(RegistryFriendlyByteBuf buf, BatchPreset p) {
        buf.writeUtf(p.name(), NetworkStockRulesSavedData.MAX_NAME_LENGTH);
        buf.writeEnum(p.targetKind());
        buf.writeUtf(p.targetId(), MachineSnapshot.MAX_SUBSTANCE_ID_LENGTH);
        buf.writeUtf(p.phase(), NetworkStockRulesSavedData.MAX_PHASE_LENGTH);
        buf.writeVarInt(p.batches());
    }

    public record Sync(List<StandingRule> rules, List<BatchPreset> presets) implements CustomPacketPayload {
        public static final Type<Sync> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "stock_rules_sync"));
        public Sync {
            rules = rules.stream().filter(StandingRule::valid).limit(NetworkStockRulesSavedData.MAX_RULES_PER_OWNER).toList();
            presets = presets.stream().filter(BatchPreset::valid).limit(NetworkStockRulesSavedData.MAX_PRESETS_PER_OWNER).toList();
        }
        public static final StreamCodec<RegistryFriendlyByteBuf, Sync> CODEC = new StreamCodec<>() {
            @Override public Sync decode(RegistryFriendlyByteBuf buf) {
                int rc = MachineSnapshot.count(buf, NetworkStockRulesSavedData.MAX_RULES_PER_OWNER);
                var rList = new ArrayList<StandingRule>(rc);
                for (int i = 0; i < rc; i++) {
                    var r = readRule(buf);
                    if (r.valid()) rList.add(r);
                }
                int pc = MachineSnapshot.count(buf, NetworkStockRulesSavedData.MAX_PRESETS_PER_OWNER);
                var pList = new ArrayList<BatchPreset>(pc);
                for (int i = 0; i < pc; i++) {
                    var p = readPreset(buf);
                    if (p.valid()) pList.add(p);
                }
                return new Sync(rList, pList);
            }
            @Override public void encode(RegistryFriendlyByteBuf buf, Sync payload) {
                buf.writeVarInt(payload.rules.size());
                for (var r : payload.rules) writeRule(buf, r);
                buf.writeVarInt(payload.presets.size());
                for (var p : payload.presets) writePreset(buf, p);
            }
        };
        @Override public Type<Sync> type() { return TYPE; }
    }

    public record UpsertRule(int containerId, StandingRule rule) implements CustomPacketPayload {
        public static final Type<UpsertRule> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "stock_rule_upsert"));
        public UpsertRule {
            if (containerId < 0 || rule == null || !rule.valid()) throw new IllegalArgumentException("Invalid stock rule");
        }
        public static final StreamCodec<RegistryFriendlyByteBuf, UpsertRule> CODEC = new StreamCodec<>() {
            @Override public UpsertRule decode(RegistryFriendlyByteBuf buf) { return new UpsertRule(buf.readVarInt(), readRule(buf)); }
            @Override public void encode(RegistryFriendlyByteBuf buf, UpsertRule payload) {
                buf.writeVarInt(payload.containerId);
                writeRule(buf, payload.rule);
            }
        };
        @Override public Type<UpsertRule> type() { return TYPE; }
    }

    public record RemoveRule(int containerId, String ruleId) implements CustomPacketPayload {
        public static final Type<RemoveRule> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "stock_rule_remove"));
        public RemoveRule {
            ruleId = NetworkStockRulesSavedData.sanitizeId(ruleId);
            if (containerId < 0 || ruleId.isEmpty()) throw new IllegalArgumentException("Invalid rule removal");
        }
        public static final StreamCodec<RegistryFriendlyByteBuf, RemoveRule> CODEC = new StreamCodec<>() {
            @Override public RemoveRule decode(RegistryFriendlyByteBuf buf) {
                return new RemoveRule(buf.readVarInt(), buf.readUtf(NetworkStockRulesSavedData.MAX_ID_LENGTH));
            }
            @Override public void encode(RegistryFriendlyByteBuf buf, RemoveRule payload) {
                buf.writeVarInt(payload.containerId);
                buf.writeUtf(payload.ruleId, NetworkStockRulesSavedData.MAX_ID_LENGTH);
            }
        };
        @Override public Type<RemoveRule> type() { return TYPE; }
    }

    public record SavePreset(int containerId, BatchPreset preset) implements CustomPacketPayload {
        public static final Type<SavePreset> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "batch_preset_save"));
        public SavePreset {
            if (containerId < 0 || preset == null || !preset.valid()) throw new IllegalArgumentException("Invalid batch preset");
        }
        public static final StreamCodec<RegistryFriendlyByteBuf, SavePreset> CODEC = new StreamCodec<>() {
            @Override public SavePreset decode(RegistryFriendlyByteBuf buf) { return new SavePreset(buf.readVarInt(), readPreset(buf)); }
            @Override public void encode(RegistryFriendlyByteBuf buf, SavePreset payload) {
                buf.writeVarInt(payload.containerId);
                writePreset(buf, payload.preset);
            }
        };
        @Override public Type<SavePreset> type() { return TYPE; }
    }

    public record DeletePreset(int containerId, String name) implements CustomPacketPayload {
        public static final Type<DeletePreset> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "batch_preset_delete"));
        public DeletePreset {
            name = NetworkStockRulesSavedData.sanitizeName(name);
            if (containerId < 0 || name.isEmpty()) throw new IllegalArgumentException("Invalid preset deletion");
        }
        public static final StreamCodec<RegistryFriendlyByteBuf, DeletePreset> CODEC = new StreamCodec<>() {
            @Override public DeletePreset decode(RegistryFriendlyByteBuf buf) {
                return new DeletePreset(buf.readVarInt(), buf.readUtf(NetworkStockRulesSavedData.MAX_NAME_LENGTH));
            }
            @Override public void encode(RegistryFriendlyByteBuf buf, DeletePreset payload) {
                buf.writeVarInt(payload.containerId);
                buf.writeUtf(payload.name, NetworkStockRulesSavedData.MAX_NAME_LENGTH);
            }
        };
        @Override public Type<DeletePreset> type() { return TYPE; }
    }

    public static void syncToPlayer(ServerPlayer player, UUID owner) {
        var server = player.level().getServer();
        if (server == null || owner == null) return;
        var data = NetworkStockRulesSavedData.get(server);
        PacketDistributor.sendToPlayer(player, new Sync(data.rules(owner), data.presets(owner)));
    }

    public static void onPlayerLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            syncToPlayer(player, player.getUUID());
        }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1");
        registrar.playToClient(Sync.TYPE, Sync.CODEC, (payload, context) -> context.enqueueWork(() -> {
            ClientNetworkStockRules.acceptServerSync(payload.rules(), payload.presets());
        }));
        registrar.playToServer(UpsertRule.TYPE, UpsertRule.CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer player && !player.isSpectator()
                    && player.containerMenu instanceof MachineMenu menu
                    && menu.containerId == payload.containerId() && menu.kind() == MachineKind.TERMINAL) {
                menu.upsertStockRule(player, payload.rule());
            }
        });
        registrar.playToServer(RemoveRule.TYPE, RemoveRule.CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer player && !player.isSpectator()
                    && player.containerMenu instanceof MachineMenu menu
                    && menu.containerId == payload.containerId() && menu.kind() == MachineKind.TERMINAL) {
                menu.removeStockRule(player, payload.ruleId());
            }
        });
        registrar.playToServer(SavePreset.TYPE, SavePreset.CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer player && !player.isSpectator()
                    && player.containerMenu instanceof MachineMenu menu
                    && menu.containerId == payload.containerId() && menu.kind() == MachineKind.TERMINAL) {
                menu.saveBatchPreset(player, payload.preset());
            }
        });
        registrar.playToServer(DeletePreset.TYPE, DeletePreset.CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer player && !player.isSpectator()
                    && player.containerMenu instanceof MachineMenu menu
                    && menu.containerId == payload.containerId() && menu.kind() == MachineKind.TERMINAL) {
                menu.deleteBatchPreset(player, payload.name());
            }
        });
    }
}
