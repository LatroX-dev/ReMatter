package dev.latrox.rematter.content;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.latrox.rematter.ReMatter;
import java.util.function.Supplier;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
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
import org.jspecify.annotations.Nullable;

/**
 * Shaped crafting recipe for upgrading Matter Cells ({@code 4M -> 16M -> 64M -> 256M}) while
 * safely preserving stored substance quantities, cell authority identity, partition filters, and
 * custom names. Refuses unreadable, unknown-schema, or extra-component source cells so stored
 * matter is never silently discarded.
 */
public final class MatterCellUpgradeRecipe extends ShapedRecipe {
    private static final DeferredRegister<RecipeSerializer<?>> SERIALIZERS =
            DeferredRegister.create(Registries.RECIPE_SERIALIZER, ReMatter.MOD_ID);

    public static final MapCodec<ShapedRecipe> MAP_CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
            Recipe.CommonInfo.MAP_CODEC.forGetter(o -> ((MatterCellUpgradeRecipe) o).commonInfo),
            CraftingRecipe.CraftingBookInfo.MAP_CODEC.forGetter(o -> ((MatterCellUpgradeRecipe) o).bookInfo),
            ShapedRecipePattern.MAP_CODEC.forGetter(o -> o.pattern),
            ItemStackTemplate.CODEC.fieldOf("result").forGetter(o -> ((MatterCellUpgradeRecipe) o).resultTemplate)
    ).apply(i, MatterCellUpgradeRecipe::new));

    public static final StreamCodec<RegistryFriendlyByteBuf, ShapedRecipe> STREAM_CODEC = StreamCodec.composite(
            Recipe.CommonInfo.STREAM_CODEC, o -> ((MatterCellUpgradeRecipe) o).commonInfo,
            CraftingRecipe.CraftingBookInfo.STREAM_CODEC, o -> ((MatterCellUpgradeRecipe) o).bookInfo,
            ShapedRecipePattern.STREAM_CODEC, o -> o.pattern,
            ItemStackTemplate.STREAM_CODEC, o -> ((MatterCellUpgradeRecipe) o).resultTemplate,
            MatterCellUpgradeRecipe::new
    );

    public static final Supplier<RecipeSerializer<ShapedRecipe>> SERIALIZER =
            SERIALIZERS.register("matter_cell_upgrade_shaped", () -> new RecipeSerializer<>(MAP_CODEC, STREAM_CODEC));

    private final ItemStackTemplate resultTemplate;

    public MatterCellUpgradeRecipe(Recipe.CommonInfo commonInfo,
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

    private static boolean hasOnlyAllowedCellComponents(ItemStack stack) {
        var cellType = MatterCellData.TYPE.get();
        var partType = CellPartitionData.TYPE.get();
        for (var entry : stack.getComponentsPatch().entrySet()) {
            DataComponentType<?> type = entry.getKey();
            if (entry.getValue().isEmpty()) return false;
            if (type != cellType && type != partType && type != DataComponents.CUSTOM_NAME) {
                return false;
            }
        }
        return true;
    }

    private @Nullable ItemStack findValidSourceCell(CraftingInput input) {
        if (!(resultTemplate.item().value() instanceof MatterCellItem targetCell)) return null;
        ItemStack source = null;
        for (int i = 0; i < input.size(); i++) {
            ItemStack stack = input.getItem(i);
            if (stack.isEmpty()) continue;
            if (stack.getItem() instanceof MatterCellItem srcCell) {
                if (source != null) return null;
                if (srcCell.capacity() > targetCell.capacity()) return null;
                if (!hasOnlyAllowedCellComponents(stack)) return null;
                if (srcCell.open(stack).isEmpty()) return null;
                source = stack;
            }
        }
        return source;
    }

    @Override
    public boolean matches(CraftingInput input, Level level) {
        return super.matches(input, level) && findValidSourceCell(input) != null;
    }

    @Override
    public ItemStack assemble(CraftingInput input) {
        ItemStack source = findValidSourceCell(input);
        if (source == null) return ItemStack.EMPTY;
        ItemStack result = super.assemble(input);
        if (result.isEmpty() || !(result.getItem() instanceof MatterCellItem targetCell)) {
            return ItemStack.EMPTY;
        }
        MatterCellData data = source.get(MatterCellData.TYPE.get());
        if (data != null) {
            result.set(MatterCellData.TYPE.get(), data);
        }
        CellPartitionData partition = source.get(CellPartitionData.TYPE.get());
        if (partition != null) {
            result.set(CellPartitionData.TYPE.get(), partition);
        }
        var customName = source.get(DataComponents.CUSTOM_NAME);
        if (customName != null) {
            result.set(DataComponents.CUSTOM_NAME, customName);
        }
        return targetCell.open(result).isPresent() ? result : ItemStack.EMPTY;
    }
}
