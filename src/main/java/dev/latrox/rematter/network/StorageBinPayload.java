package dev.latrox.rematter.network;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.content.CustomNames;
import dev.latrox.rematter.content.RedstoneMode;
import dev.latrox.rematter.content.StorageBinMenu;
import dev.latrox.rematter.content.StorageBinSideMode;
import dev.latrox.rematter.content.StorageBinTier;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** Authorized viewer sync and rename packet for ReMatter Storage Bins. */
public record StorageBinPayload(
        int containerId, int tier, boolean locked, int count,
        boolean lockedFilter, boolean voidOverflow, int sideModes,
        int redstoneMode, boolean automationAllowed, String customName, ItemStack previewItem
) implements CustomPacketPayload {
    public static final Type<StorageBinPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "storage_bin"));

    public StorageBinPayload {
        var t = StorageBinTier.byIndex(tier);
        if (containerId < 0 || count < 0 || count > t.capacity()
                || !StorageBinSideMode.validPacked(sideModes)
                || redstoneMode < 0 || redstoneMode >= RedstoneMode.values().length) {
            throw new IllegalArgumentException("Invalid storage bin snapshot");
        }
        customName = CustomNames.sanitize(customName);
        previewItem = previewItem == null ? ItemStack.EMPTY : previewItem.copyWithCount(1);
    }

    public static final StreamCodec<RegistryFriendlyByteBuf, StorageBinPayload> CODEC = new StreamCodec<>() {
        @Override public StorageBinPayload decode(RegistryFriendlyByteBuf buf) {
            return new StorageBinPayload(
                    buf.readVarInt(), buf.readVarInt(), buf.readBoolean(), buf.readVarInt(),
                    buf.readBoolean(), buf.readBoolean(), buf.readVarInt(),
                    buf.readVarInt(), buf.readBoolean(), buf.readUtf(CustomNames.MAX_LENGTH),
                    ItemStack.OPTIONAL_STREAM_CODEC.decode(buf));
        }

        @Override public void encode(RegistryFriendlyByteBuf buf, StorageBinPayload p) {
            buf.writeVarInt(p.containerId());
            buf.writeVarInt(p.tier());
            buf.writeBoolean(p.locked());
            buf.writeVarInt(p.count());
            buf.writeBoolean(p.lockedFilter());
            buf.writeBoolean(p.voidOverflow());
            buf.writeVarInt(p.sideModes());
            buf.writeVarInt(p.redstoneMode());
            buf.writeBoolean(p.automationAllowed());
            buf.writeUtf(p.customName(), CustomNames.MAX_LENGTH);
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, p.previewItem());
        }
    };

    public record Rename(int containerId, String customName) implements CustomPacketPayload {
        public static final Type<Rename> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "storage_bin_rename"));
        public Rename { customName = CustomNames.sanitize(customName); }
        public static final StreamCodec<RegistryFriendlyByteBuf, Rename> CODEC = new StreamCodec<>() {
            @Override public Rename decode(RegistryFriendlyByteBuf buf) {
                return new Rename(buf.readVarInt(), buf.readUtf(CustomNames.MAX_LENGTH));
            }
            @Override public void encode(RegistryFriendlyByteBuf buf, Rename p) {
                buf.writeVarInt(p.containerId());
                buf.writeUtf(p.customName(), CustomNames.MAX_LENGTH);
            }
        };
        @Override public Type<Rename> type() { return TYPE; }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1");
        registrar.playToClient(TYPE, CODEC, (payload, context) -> {
            if (context.player().containerMenu instanceof StorageBinMenu menu && menu.containerId == payload.containerId) {
                menu.accept(payload);
            }
        });
        registrar.playToServer(Rename.TYPE, Rename.CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer sp && !sp.isSpectator()
                    && sp.containerMenu instanceof StorageBinMenu menu && menu.containerId == payload.containerId) {
                menu.renameFromClient(sp, payload.customName());
            }
        });
    }

    @Override public Type<StorageBinPayload> type() { return TYPE; }
}
