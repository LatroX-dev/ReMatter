package dev.latrox.rematter.content;

import java.util.function.Consumer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.neoforged.neoforge.common.tooltip.TooltipLocation;
import net.neoforged.neoforge.event.RegisterTooltipAppendersEvent;

/** Adds item-specific lines before component tooltips, on both logical sides. */
public interface ItemDetails {
    void appendDetails(ItemStack stack, Item.TooltipContext context, TooltipDisplay display,
                       Consumer<Component> tooltip, TooltipFlag flag);

    static void register(RegisterTooltipAppendersEvent event) {
        event.registerAppender(TooltipLocation.POST_CUSTOM, (stack, context, display, player, flag, output) -> {
            if (stack.getItem() instanceof ItemDetails item) {
                item.appendDetails(stack, context, display, output, flag);
            }
        });
    }
}
