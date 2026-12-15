package dev.latrox.rematter.content;

import java.util.Locale;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.neoforged.neoforge.transfer.item.ItemResource;

/** Portable Storage Bin BlockItem preserving stored items, lock/void flags, and port modes across break/place & upgrades. */
public final class StorageBinItem extends BlockItem implements ItemDetails {
    private static final int BAR_COLOR = 0x57CDDB;
    private static final int PRIMAL_BAR_COLOR = 0x8A5CFF;
    private final StorageBinTier tier;

    public StorageBinItem(StorageBinBlock block, Properties properties) {
        super(block, properties.stacksTo(1));
        this.tier = block.tier();
    }

    public StorageBinTier tier() { return tier; }

    @Override public InteractionResult place(BlockPlaceContext context) {
        ItemStack stack = context.getItemInHand();
        var data = stack.get(DataComponents.BLOCK_ENTITY_DATA);
        if (data != null) {
            if (data.type() != ModContent.STORAGE_BIN_ENTITY.get()
                    || !StorageBinBlockEntity.validatePortableTag(
                            data.copyTagWithoutId(), tier, tier.capacity(), context.getLevel().registryAccess())) {
                return InteractionResult.FAIL;
            }
        }
        return super.place(context);
    }

    public int storedCount(ItemStack stack) {
        var data = stack.get(DataComponents.BLOCK_ENTITY_DATA);
        if (data == null || data.type() != ModContent.STORAGE_BIN_ENTITY.get()) return 0;
        CompoundTag raw = data.copyTagWithoutId();
        if (!StorageBinBlockEntity.validatePortableTag(raw, tier, tier.capacity(), null)) return 0;
        if (!(raw.get("count") instanceof IntTag)) return 0;
        return Math.clamp(raw.getIntOr("count", 0), 0, tier.capacity());
    }

    @Override public boolean isBarVisible(ItemStack stack) { return storedCount(stack) > 0; }

    @Override public int getBarWidth(ItemStack stack) {
        return Math.max(1, Math.round(13.0F * storedCount(stack) / Math.max(1, tier.capacity())));
    }

    @Override public int getBarColor(ItemStack stack) {
        return tier == StorageBinTier.PRIMAL ? PRIMAL_BAR_COLOR : BAR_COLOR;
    }

    @Override
    public void appendDetails(ItemStack stack, TooltipContext context, TooltipDisplay display,
                                Consumer<Component> tooltip, TooltipFlag flag) {
        var data = stack.get(DataComponents.BLOCK_ENTITY_DATA);
        if (data == null) return;
        CompoundTag raw = data.copyTagWithoutId();
        if (data.type() != ModContent.STORAGE_BIN_ENTITY.get()
                || !StorageBinBlockEntity.validatePortableTag(raw, tier, tier.capacity(), context.registries())) {
            tooltip.accept(Component.translatable("tooltip.rematter.storage_bin.locked").withStyle(ChatFormatting.RED));
            return;
        }
        int count = raw.getIntOr("count", 0);
        String capStr = String.format(Locale.US, "%,d", tier.capacity());
        if (raw.contains("item")) {
            var ops = context.registries() != null
                    ? context.registries().createSerializationContext(NbtOps.INSTANCE)
                    : NbtOps.INSTANCE;
            ItemResource res = ItemResource.CODEC.parse(ops, raw.get("item")).result().orElse(ItemResource.EMPTY);
            Component name = !res.isEmpty() ? res.toStack(1).getHoverName() : Component.literal("?");
            String cntStr = String.format(Locale.US, "%,d", count);
            tooltip.accept(Component.translatable("tooltip.rematter.storage_bin.stored",
                    name, cntStr, capStr).withStyle(ChatFormatting.AQUA));
        }
        if (raw.getBooleanOr("locked_filter", false)) {
            tooltip.accept(Component.translatable("screen.rematter.storage_bin.lock.on").withStyle(ChatFormatting.GOLD));
        }
        if (raw.getBooleanOr("void_overflow", false)) {
            tooltip.accept(Component.translatable("screen.rematter.storage_bin.void.on").withStyle(ChatFormatting.GOLD));
        }
    }
}
