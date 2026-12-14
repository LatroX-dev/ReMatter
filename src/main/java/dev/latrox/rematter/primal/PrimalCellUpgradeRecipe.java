package dev.latrox.rematter.primal;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.latrox.rematter.ReMatter;
import java.util.function.Supplier;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapedRecipePattern;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * Shaped crafting recipe for upgrading Primal Cells (such as crafting a 4M cell from two 1M cells)
 * that strictly requires every input Primal Cell to be readable, empty, settled with the server
 * research authority, and free of unknown item components so stored Primal Matter is never destroyed.
 */
public final class PrimalCellUpgradeRecipe extends ShapedRecipe {
    private static final DeferredRegister<RecipeSerializer<?>> SERIALIZERS =
            DeferredRegister.create(Registries.RECIPE_SERIALIZER, ReMatter.MOD_ID);

    public static final MapCodec<ShapedRecipe> MAP_CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
            Recipe.CommonInfo.MAP_CODEC.forGetter(o -> ((PrimalCellUpgradeRecipe) o).commonInfo),
            CraftingRecipe.CraftingBookInfo.MAP_CODEC.forGetter(o -> ((PrimalCellUpgradeRecipe) o).bookInfo),
            ShapedRecipePattern.MAP_CODEC.forGetter(o -> o.pattern),
            ItemStackTemplate.CODEC.fieldOf("result").forGetter(o -> ((PrimalCellUpgradeRecipe) o).resultTemplate)
    ).apply(i, PrimalCellUpgradeRecipe::new));

    public static final StreamCodec<RegistryFriendlyByteBuf, ShapedRecipe> STREAM_CODEC = StreamCodec.composite(
            Recipe.CommonInfo.STREAM_CODEC, o -> ((PrimalCellUpgradeRecipe) o).commonInfo,
            CraftingRecipe.CraftingBookInfo.STREAM_CODEC, o -> ((PrimalCellUpgradeRecipe) o).bookInfo,
            ShapedRecipePattern.STREAM_CODEC, o -> o.pattern,
            ItemStackTemplate.STREAM_CODEC, o -> ((PrimalCellUpgradeRecipe) o).resultTemplate,
            PrimalCellUpgradeRecipe::new
    );

    public static final Supplier<RecipeSerializer<ShapedRecipe>> SERIALIZER =
            SERIALIZERS.register("primal_cell_upgrade_shaped", () -> new RecipeSerializer<>(MAP_CODEC, STREAM_CODEC));

    private final ItemStackTemplate resultTemplate;

    public PrimalCellUpgradeRecipe(Recipe.CommonInfo commonInfo,
                                   CraftingRecipe.CraftingBookInfo bookInfo,
                                   ShapedRecipePattern pattern,
                                   ItemStackTemplate resultTemplate) {
        super(commonInfo, bookInfo, pattern, resultTemplate);
        this.resultTemplate = resultTemplate;
    }

    public static void register(IEventBus bus) {
        SERIALIZERS.register(bus);
    }

    public ItemStackTemplate resultTemplate() {
        return resultTemplate;
    }

    @Override
    public RecipeSerializer<ShapedRecipe> getSerializer() {
        return SERIALIZER.get();
    }

    private static boolean validatePrimalInputs(CraftingInput input) {
        for (int i = 0; i < input.size(); i++) {
            ItemStack stack = input.getItem(i);
            if (stack.isEmpty()) continue;
            if (stack.getItem() instanceof PrimalCellItem
                    && (stack.getCount() != 1 || !PrimalCells.isEmptySettledCraftInput(stack))) {
                return false;
            }
        }
        return true;
    }

    @Override
    public boolean matches(CraftingInput input, Level level) {
        return super.matches(input, level) && validatePrimalInputs(input);
    }

    @Override
    public ItemStack assemble(CraftingInput input) {
        if (!validatePrimalInputs(input)) {
            return ItemStack.EMPTY;
        }
        return super.assemble(input);
    }
}
