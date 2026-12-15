package dev.latrox.rematter.content;

import dev.latrox.rematter.primal.DimensionalEntangledLinkBlockEntity;
import dev.latrox.rematter.primal.EntangledLinkBlockEntity;
import dev.latrox.rematter.primal.EntangledLinks;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.common.util.FakePlayer;

/** Pairs Entangled Links using the origin on a Configuration Card. */
final class LinkCardInteractions {
    private LinkCardInteractions() {}

    static InteractionResult interactLink(Player player, ServerLevel server, BlockPos pos, ItemStack stack) {
        if (!(server.getBlockEntity(pos) instanceof EntangledLinkBlockEntity link)) return InteractionResult.FAIL;
        if (!link.canAccess(player)) {
            player.sendOverlayMessage(Component.translatable("message.rematter.private_machine"));
            return InteractionResult.FAIL;
        }
        if (player.isShiftKeyDown()) {
            stack.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromLink(server.dimension(), pos));
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.link_selected",
                    pos.getX(), pos.getY(), pos.getZ()));
            ModSounds.play(server, pos, ModSounds.CONFIG_CARD_READ);
            return InteractionResult.SUCCESS;
        }
        var data = stack.get(ConfigurationCardData.TYPE.get());
        var origin = data == null ? null : data.linkOrigin().orElse(null);
        if (origin == null) {
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.empty_hint"));
            return InteractionResult.FAIL;
        }
        if (origin.dimensional()) {
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.incompatible"));
            return InteractionResult.FAIL;
        }
        if (!origin.dimension().equals(server.dimension())) {
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.link_dimension"));
            return InteractionResult.FAIL;
        }
        if (origin.pos().equals(pos)) {
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.link_same"));
            return InteractionResult.FAIL;
        }
        if (!EntangledLinks.withinRange(origin.pos(), pos)) {
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.link_out_of_range", EntangledLinks.MAX_DISTANCE));
            return InteractionResult.FAIL;
        }
        if (EntangledLinks.loaded(server, origin.pos()).isEmpty()) {
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.link_unloaded"));
            return InteractionResult.FAIL;
        }
        if (!EntangledLinks.pair(server, origin.pos(), pos, player)) {
            player.sendOverlayMessage(Component.translatable("message.rematter.private_machine"));
            return InteractionResult.FAIL;
        }
        MatterCableBlock.refreshLoadedAround(server, origin.pos());
        MatterCableBlock.refreshLoadedAround(server, pos);
        stack.remove(ConfigurationCardData.TYPE.get());
        player.sendOverlayMessage(Component.translatable("message.rematter.config_card.link_paired"));
        ModSounds.play(server, pos, ModSounds.ENTANGLED_PAIR);
        return InteractionResult.SUCCESS;
    }

    static InteractionResult interactDimensionalLink(Player player, ServerLevel server, BlockPos pos, ItemStack stack) {
        if (!(server.getBlockEntity(pos) instanceof DimensionalEntangledLinkBlockEntity link)) return InteractionResult.FAIL;
        if (!link.canAccess(player)) {
            if (link.owner() != null) link.interact(player);
            else player.sendOverlayMessage(Component.translatable("message.rematter.private_machine"));
            return InteractionResult.FAIL;
        }
        if (player.isShiftKeyDown()) {
            if (!link.interact(player)) return InteractionResult.FAIL;
            stack.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromDimensionalLink(server.dimension(), pos));
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.dimensional_link_selected",
                    server.dimension().identifier().toString(), pos.getX(), pos.getY(), pos.getZ()));
            ModSounds.play(server, pos, ModSounds.CONFIG_CARD_READ);
            return InteractionResult.SUCCESS;
        }
        var data = stack.get(ConfigurationCardData.TYPE.get());
        var origin = data == null ? null : data.linkOrigin().orElse(null);
        if (origin == null) {
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.empty_hint"));
            return InteractionResult.FAIL;
        }
        if (!origin.dimensional()) {
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.incompatible"));
            return InteractionResult.FAIL;
        }
        if (origin.dimension().equals(server.dimension()) && origin.pos().equals(pos)) {
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.link_same"));
            return InteractionResult.FAIL;
        }
        ServerLevel originLevel = server.getServer().getLevel(origin.dimension());
        var originLink = originLevel == null ? null : EntangledLinks.loadedDimensional(originLevel, origin.pos()).orElse(null);
        if (originLink == null) {
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.link_unloaded"));
            return InteractionResult.FAIL;
        }
        if (!originLink.canAccess(player)) {
            player.sendOverlayMessage(Component.translatable("message.rematter.private_machine"));
            return InteractionResult.FAIL;
        }
        UUID projectedOwner = link.owner() != null
                ? link.owner()
                : (!(player instanceof FakePlayer) && !player.isSpectator() ? player.getUUID() : null);
        if (!MachineAccess.canConnect(originLevel, originLink.owner(), originLink.securityMode(), projectedOwner, link.securityMode())) {
            player.sendOverlayMessage(Component.translatable("message.rematter.private_machine"));
            return InteractionResult.FAIL;
        }
        if (!link.interact(player)) return InteractionResult.FAIL;
        if (!EntangledLinks.pairDimensional(originLevel, origin.pos(), server, pos, player)) {
            player.sendOverlayMessage(Component.translatable("message.rematter.private_machine"));
            return InteractionResult.FAIL;
        }
        stack.remove(ConfigurationCardData.TYPE.get());
        player.sendOverlayMessage(Component.translatable("message.rematter.config_card.dimensional_link_paired"));
        ModSounds.play(server, pos, ModSounds.ENTANGLED_PAIR);
        return InteractionResult.SUCCESS;
    }
}
