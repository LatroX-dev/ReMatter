package dev.latrox.rematter.client;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import dev.latrox.rematter.content.PortableEnergyCellItem;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.item.properties.select.SelectItemModelProperty;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterSelectItemModelPropertyEvent;
import org.jspecify.annotations.Nullable;

/** Live charge-level (0..4) and Auto-Charge LED (off/on) model selector for Portable Energy Cells. */
@EventBusSubscriber(modid = "rematter", value = Dist.CLIENT)
public final class PortableEnergyCellProperty implements SelectItemModelProperty<String> {
    private static final PortableEnergyCellProperty INSTANCE = new PortableEnergyCellProperty();
    private static final Type<PortableEnergyCellProperty, String> TYPE = Type.create(MapCodec.unit(INSTANCE), Codec.STRING);

    @SubscribeEvent
    public static void register(RegisterSelectItemModelPropertyEvent event) {
        event.register(Identifier.fromNamespaceAndPath("rematter", "portable_energy_cell_state"), TYPE);
    }

    public static String stateFor(int energy, int capacity, boolean autoCharge) {
        int clamped = Math.max(0, energy);
        int bars;
        if (clamped <= 0 || capacity <= 0) {
            bars = 0;
        } else {
            long pct = ((long) clamped * 100L + capacity - 1L) / capacity;
            if (pct <= 25L) bars = 1;
            else if (pct <= 50L) bars = 2;
            else if (pct <= 75L) bars = 3;
            else bars = 4;
        }
        return bars + (autoCharge ? "_on" : "_off");
    }

    @Override
    public String get(ItemStack stack, @Nullable ClientLevel level, @Nullable LivingEntity owner,
                      int seed, ItemDisplayContext context) {
        if (!(stack.getItem() instanceof PortableEnergyCellItem)) {
            return "0_off";
        }
        return stateFor(PortableEnergyCellItem.energy(stack), PortableEnergyCellItem.CAPACITY,
                PortableEnergyCellItem.autoCharge(stack));
    }

    @Override
    public Codec<String> valueCodec() {
        return Codec.STRING;
    }

    @Override
    public Type<PortableEnergyCellProperty, String> type() {
        return TYPE;
    }
}
