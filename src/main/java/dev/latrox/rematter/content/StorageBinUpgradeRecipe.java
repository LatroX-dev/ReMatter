package dev.latrox.rematter.content;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.latrox.rematter.ReMatter;
import java.util.function.Supplier;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.component.TypedEntityData;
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
 * Lossless tier-upgrade crafting recipe for Storage Bins (Basic -> Reinforced -> Resonant -> Primal),
 * preserving stored items, lock/void flags, port settings, and custom names while rejecting corrupt
 * or unknown-schema source bins.
 */
public final class StorageBinUpgradeRecipe extends ShapedRecipe {
    private static final DeferredRegister<RecipeSerializer<?>> SERIALIZERS =
            DeferredRegister.create(Registries.RECIPE_SERIALIZER, ReMatter.MOD_ID);

    public static final MapCodec<ShapedRecipe> MAP_CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
            Recipe.CommonInfo.MAP_CODEC.forGetter(o -> ((StorageBinUpgradeRecipe) o).commonInfo),
            CraftingRecipe.CraftingBookInfo.MAP_CODEC.forGetter(o -> ((StorageBinUpgradeRecipe) o).bookInfo),
            ShapedRecipePattern.MAP_CODEC.forGetter(o -> o.pattern),
            ItemStackTemplate.CODEC.fieldOf("result").forGetter(o -> ((StorageBinUpgradeRecipe) o).resultTemplate)
    ).apply(i, StorageBinUpgradeRecipe::new));

    public static final StreamCodec<RegistryFriendlyByteBuf, ShapedRecipe> STREAM_CODEC = StreamCodec.composite(
            Recipe.CommonInfo.STREAM_CODEC, o -> ((StorageBinUpgradeRecipe) o).commonInfo,
            CraftingRecipe.CraftingBookInfo.STREAM_CODEC, o -> ((StorageBinUpgradeRecipe) o).bookInfo,
            ShapedRecipePattern.STREAM_CODEC, o -> o.pattern,
            ItemStackTemplate.STREAM_CODEC, o -> ((StorageBinUpgradeRecipe) o).resultTemplate,
            StorageBinUpgradeRecipe::new
    );

    public static final Supplier<RecipeSerializer<ShapedRecipe>> SERIALIZER =
            SERIALIZERS.register("storage_bin_upgrade_shaped", () -> new RecipeSerializer<>(MAP_CODEC, STREAM_CODEC));

    private final ItemStackTemplate resultTemplate;

    public StorageBinUpgradeRecipe(Recipe.CommonInfo commonInfo,
                                   CraftingRecipe.CraftingBookInfo bookInfo,
                                   ShapedRecipePattern pattern,
                                   ItemStackTemplate resultTemplate) {
        super(commonInfo, bookInfo, pattern, resultTemplate);
        this.resultTemplate = resultTemplate;
    }

    public static void register(IEventBus bus) { SERIALIZERS.register(bus); }
    public ItemStackTemplate resultTemplate() { return resultTemplate; }
    @Override public RecipeSerializer<ShapedRecipe> getSerializer() { return SERIALIZER.get(); }

    private static boolean hasOnlyAllowedBinComponents(ItemStack stack) {
        for (var entry : stack.getComponentsPatch().entrySet()) {
            DataComponentType<?> type = entry.getKey();
            if (entry.getValue().isEmpty()) return false;
            if (type != DataComponents.BLOCK_ENTITY_DATA && type != DataComponents.CUSTOM_NAME) {
                return false;
            }
        }
        return true;
    }

    private @Nullable ItemStack findValidSource(CraftingInput input, @Nullable Level level) {
        if (resultTemplate.count() != 1) return null;
        if (!(resultTemplate.item().value() instanceof StorageBinItem targetBin)) return null;
        var registries = level != null ? level.registryAccess()
                : (net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer() != null
                ? net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer().registryAccess() : null);
        ItemStack source = null;
        for (int i = 0; i < input.size(); i++) {
            ItemStack st = input.getItem(i);
            if (st.isEmpty()) continue;
            if (st.getItem() instanceof StorageBinItem srcBin) {
                if (source != null || st.getCount() != 1) return null;
                if (srcBin.tier().capacity() > targetBin.tier().capacity()) return null;
                if (!hasOnlyAllowedBinComponents(st)) return null;
                var data = st.get(DataComponents.BLOCK_ENTITY_DATA);
                if (data != null) {
                    if (data.type() != ModContent.STORAGE_BIN_ENTITY.get()) return null;
                    CompoundTag raw = data.copyTagWithoutId();
                    if (!StorageBinBlockEntity.validatePortableTag(raw, srcBin.tier(), targetBin.tier().capacity(), registries)) {
                        return null;
                    }
                }
                source = st;
            }
        }
        return source;
    }

    @Override public boolean matches(CraftingInput input, Level level) {
        return super.matches(input, level) && findValidSource(input, level) != null;
    }

    @Override public ItemStack assemble(CraftingInput input) {
        ItemStack source = findValidSource(input, null);
        if (source == null) return ItemStack.EMPTY;
        ItemStack result = super.assemble(input);
        if (result.isEmpty()) return ItemStack.EMPTY;
        var data = source.get(DataComponents.BLOCK_ENTITY_DATA);
        if (data != null) {
            CompoundTag clean = data.copyTagWithoutId();
            clean.remove("owner");
            clean.remove("security");
            result.set(DataComponents.BLOCK_ENTITY_DATA, TypedEntityData.of(ModContent.STORAGE_BIN_ENTITY.get(), clean));
        }
        var customName = source.get(DataComponents.CUSTOM_NAME);
        if (customName != null) {
            result.set(DataComponents.CUSTOM_NAME, customName);
        }
        return result;
    }
}
