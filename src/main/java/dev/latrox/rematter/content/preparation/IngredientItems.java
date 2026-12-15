package dev.latrox.rematter.content.preparation;

import java.util.stream.Stream;
import net.minecraft.core.Holder;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.crafting.Ingredient;

/** Display candidates only. A custom ingredient may also constrain stack components. */
public final class IngredientItems {
    private IngredientItems() {}

    public static Stream<Holder<Item>> candidates(Ingredient ingredient) {
        var custom = ingredient.getCustomIngredient();
        return custom != null ? custom.items() : ingredient.getValues().stream();
    }
}
