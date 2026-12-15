package dev.latrox.rematter.content;

import dev.latrox.rematter.guide.GuidanceEvent;
import dev.latrox.rematter.guide.GuidanceProgress;
import dev.latrox.rematter.research.MaterialResearch;
import dev.latrox.rematter.research.ResearchData;
import dev.latrox.rematter.research.ResearchService;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.Level;

/**
 * Pure-information Research Data Disk.
 * Sneak + Right-Click writes the player's researched material families to the disk.
 * Right-Click studies a written disk to import unknown families into the player's ledger.
 */
public final class ResearchDataDiskItem extends Item implements ItemDetails {
    public ResearchDataDiskItem(Properties properties) {
        super(properties.stacksTo(1));
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (player.isSpectator()) return InteractionResult.PASS;
        if (level.isClientSide()) return InteractionResult.SUCCESS;
        if (!(player instanceof ServerPlayer serverPlayer)) return InteractionResult.PASS;

        var server = serverPlayer.level().getServer();
        if (!ResearchService.available(server)) {
            serverPlayer.sendOverlayMessage(Component.translatable("message.rematter.research_disk.unavailable"));
            return InteractionResult.FAIL;
        }

        if (player.isShiftKeyDown()) {
            var known = ResearchService.knownFamilies(server, serverPlayer.getUUID());
            var nonStarting = ResearchData.current().families().stream()
                    .filter(f -> !f.startingKnowledge() && known.contains(f.id()))
                    .map(MaterialResearch::id)
                    .toList();
            if (nonStarting.isEmpty()) {
                serverPlayer.sendOverlayMessage(Component.translatable("message.rematter.research_disk.nothing_to_write"));
                return InteractionResult.FAIL;
            }
            stack.set(ResearchDiskData.TYPE.get(), ResearchDiskData.create(serverPlayer.getGameProfile().name(), nonStarting));
            serverPlayer.sendOverlayMessage(Component.translatable("message.rematter.research_disk.written", nonStarting.size()));
            return InteractionResult.SUCCESS;
        }

        ResearchDiskData data = stack.get(ResearchDiskData.TYPE.get());
        if (data == null || !data.valid()) {
            serverPlayer.sendOverlayMessage(Component.translatable("message.rematter.research_disk.empty_hint"));
            return InteractionResult.FAIL;
        }
        List<String> families = data.families();
        if (families.isEmpty()) {
            serverPlayer.sendOverlayMessage(Component.translatable("message.rematter.research_disk.empty_hint"));
            return InteractionResult.FAIL;
        }
        int imported = ResearchService.importShared(server, serverPlayer.getUUID(), families);
        if (imported > 0) {
            dev.latrox.rematter.network.ResearchKnowledgeSync.refresh(serverPlayer);
            GuidanceProgress.award(serverPlayer.level(), serverPlayer.getUUID(), GuidanceEvent.RESEARCH_SHARED);
            serverPlayer.sendOverlayMessage(Component.translatable("message.rematter.research_disk.imported", imported, families.size()));
        } else {
            serverPlayer.sendOverlayMessage(Component.translatable("message.rematter.research_disk.already_known", families.size()));
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    public void appendDetails(ItemStack stack, TooltipContext context, TooltipDisplay display, Consumer<Component> tooltip, TooltipFlag flag) {
        var data = stack.get(ResearchDiskData.TYPE.get());
        if (data == null || !data.valid() || data.families().isEmpty()) {
            tooltip.accept(Component.translatable("tooltip.rematter.research_disk.empty").withStyle(ChatFormatting.GRAY));
            tooltip.accept(Component.translatable("tooltip.rematter.research_disk.write_hint").withStyle(ChatFormatting.DARK_GRAY));
            return;
        }
        int count = data.families().size();
        String author = data.author();
        tooltip.accept(Component.translatable(author.isEmpty()
                        ? "tooltip.rematter.research_disk.stored"
                        : "tooltip.rematter.research_disk.stored_by", count, author)
                .withStyle(ChatFormatting.AQUA));
        tooltip.accept(Component.translatable("tooltip.rematter.research_disk.read_hint").withStyle(ChatFormatting.GRAY));
        tooltip.accept(Component.translatable("tooltip.rematter.research_disk.write_hint").withStyle(ChatFormatting.DARK_GRAY));
    }
}
