package dev.latrox.rematter.content;

import com.mojang.serialization.MapCodec;
import dev.latrox.rematter.ReMatter;
import java.util.function.Supplier;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.jspecify.annotations.Nullable;

/**
 * Special 1-item crafting recipe that safely empties any unlocked, non-empty
 * {@link PressurizedCanisterItem} (any tier) back into an empty canister of the same tier
 * while preserving custom names and never destroying locked/unknown-schema data.
 */
public final class CanisterEmptyRecipe extends CustomRecipe {
    public static final CanisterEmptyRecipe INSTANCE = new CanisterEmptyRecipe();
    public static final MapCodec<CanisterEmptyRecipe> MAP_CODEC = MapCodec.unit(INSTANCE);
    public static final StreamCodec<RegistryFriendlyByteBuf, CanisterEmptyRecipe> STREAM_CODEC = StreamCodec.unit(INSTANCE);

    private static final DeferredRegister<RecipeSerializer<?>> SERIALIZERS =
            DeferredRegister.create(Registries.RECIPE_SERIALIZER, ReMatter.MOD_ID);

    public static final Supplier<RecipeSerializer<CanisterEmptyRecipe>> SERIALIZER =
            SERIALIZERS.register("canister_empty", () -> new RecipeSerializer<>(MAP_CODEC, STREAM_CODEC));

    private CanisterEmptyRecipe() {}

    public static void register(IEventBus bus) {
        SERIALIZERS.register(bus);
    }

    private static @Nullable ItemStack singleFilledCanister(CraftingInput input) {
        if (input.ingredientCount() != 1) return null;
        ItemStack found = null;
        for (int i = 0; i < input.size(); i++) {
            ItemStack stack = input.getItem(i);
            if (stack.isEmpty()) continue;
            if (found != null) return null;
            found = stack;
        }
        if (found == null || !(found.getItem() instanceof PressurizedCanisterItem) || found.getCount() != 1) {
            return null;
        }
        var state = PressurizedCanisterData.read(found);
        return (state instanceof PressurizedCanisterData.State.Matter
                || state instanceof PressurizedCanisterData.State.Fluid) ? found : null;
    }

    @Override
    public boolean matches(CraftingInput input, Level level) {
        return singleFilledCanister(input) != null;
    }

    @Override
    public ItemStack assemble(CraftingInput input) {
        ItemStack source = singleFilledCanister(input);
        if (source == null) return ItemStack.EMPTY;
        ItemStack emptied = source.copyWithCount(1);
        PressurizedCanisterData.writeEmpty(emptied);
        return emptied;
    }

    @Override
    public RecipeSerializer<? extends CustomRecipe> getSerializer() {
        return SERIALIZER.get();
    }
}
