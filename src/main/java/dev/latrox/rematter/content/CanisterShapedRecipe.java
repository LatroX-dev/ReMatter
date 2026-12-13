package dev.latrox.rematter.content;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.latrox.rematter.ReMatter;
import java.util.function.Supplier;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.BlockItem;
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
 * Shaped crafting recipe serializer for recipes that consume {@link PressurizedCanisterItem}
 * and/or {@link ChemicalTankBlock} items:
 * <ul>
 *   <li>When upgrading a {@link PressurizedCanisterItem} to a higher tier, preserves valid unlocked Matter or Fluid
 *       contents losslessly while rejecting locked, corrupted, unknown-schema, or stacked canisters.</li>
 *   <li>When upgrading a {@link ChemicalTankBlock} to a higher tier, preserves valid unlocked Fluid, Matter, or
 *       external Chemical contents plus typed filter, Void Excess, transfer mode, ports, and custom name while
 *       stripping owner/security and rejecting locked, corrupted, unknown-schema, slot-bearing, or stacked tanks.</li>
 *   <li>When crafting a Basic tank from a canister, strictly requires an empty, unlocked single canister.</li>
 * </ul>
 */
public final class CanisterShapedRecipe extends ShapedRecipe {
    private static final DeferredRegister<RecipeSerializer<?>> SERIALIZERS =
            DeferredRegister.create(Registries.RECIPE_SERIALIZER, ReMatter.MOD_ID);

    public static final MapCodec<ShapedRecipe> MAP_CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
            Recipe.CommonInfo.MAP_CODEC.forGetter(o -> ((CanisterShapedRecipe) o).commonInfo),
            CraftingRecipe.CraftingBookInfo.MAP_CODEC.forGetter(o -> ((CanisterShapedRecipe) o).bookInfo),
            ShapedRecipePattern.MAP_CODEC.forGetter(o -> o.pattern),
            ItemStackTemplate.CODEC.fieldOf("result").forGetter(o -> ((CanisterShapedRecipe) o).resultTemplate)
    ).apply(i, CanisterShapedRecipe::new));

    public static final StreamCodec<RegistryFriendlyByteBuf, ShapedRecipe> STREAM_CODEC = StreamCodec.composite(
            Recipe.CommonInfo.STREAM_CODEC, o -> ((CanisterShapedRecipe) o).commonInfo,
            CraftingRecipe.CraftingBookInfo.STREAM_CODEC, o -> ((CanisterShapedRecipe) o).bookInfo,
            ShapedRecipePattern.STREAM_CODEC, o -> o.pattern,
            ItemStackTemplate.STREAM_CODEC, o -> ((CanisterShapedRecipe) o).resultTemplate,
            CanisterShapedRecipe::new
    );

    public static final Supplier<RecipeSerializer<ShapedRecipe>> SERIALIZER =
            SERIALIZERS.register("canister_shaped", () -> new RecipeSerializer<>(MAP_CODEC, STREAM_CODEC));

    private final ItemStackTemplate resultTemplate;

    public CanisterShapedRecipe(Recipe.CommonInfo commonInfo,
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

    private static ChemicalTankBlock targetTankBlock(ItemStackTemplate template) {
        return template.item().value() instanceof BlockItem bi && bi.getBlock() instanceof ChemicalTankBlock t ? t : null;
    }

    private static ChemicalTankBlock targetTankBlock(ItemStack stack) {
        return stack.getItem() instanceof BlockItem bi && bi.getBlock() instanceof ChemicalTankBlock t ? t : null;
    }

    @Override
    public boolean matches(CraftingInput input, Level level) {
        if (!super.matches(input, level)) return false;
        PressurizedCanisterItem targetCanister = resultTemplate.item().value() instanceof PressurizedCanisterItem c ? c : null;
        ChemicalTankBlock targetTank = targetTankBlock(resultTemplate);
        net.minecraft.core.HolderLookup.Provider registries = level == null ? null : level.registryAccess();
        int nonEmptyCanisters = 0;
        int statefulTanks = 0;

        for (int i = 0; i < input.size(); i++) {
            ItemStack stack = input.getItem(i);
            if (stack.isEmpty()) continue;

            if (stack.getItem() instanceof PressurizedCanisterItem) {
                if (stack.getCount() != 1) return false;
                var rawData = stack.get(PressurizedCanisterData.TYPE.get());
                var state = PressurizedCanisterData.read(stack);
                if (state instanceof PressurizedCanisterData.State.Locked) return false;

                if (targetCanister == null) {
                    // Non-canister outputs (e.g. Basic Pressurized Tank) strictly require empty canisters with no data tag.
                    if (rawData != null || !(state instanceof PressurizedCanisterData.State.Empty)) return false;
                } else {
                    if (state instanceof PressurizedCanisterData.State.Empty) {
                        if (rawData != null) return false;
                    } else if (state instanceof PressurizedCanisterData.State.Matter matter) {
                        if (matter.amount() > targetCanister.capacity()) return false;
                        nonEmptyCanisters++;
                    } else if (state instanceof PressurizedCanisterData.State.Fluid fluid) {
                        if (fluid.amount() > targetCanister.capacity()) return false;
                        nonEmptyCanisters++;
                    }
                    if (nonEmptyCanisters > 1) return false;
                }
            } else if (stack.getItem() instanceof BlockItem blockItem && blockItem.getBlock() instanceof ChemicalTankBlock sourceTank) {
                var data = stack.get(DataComponents.BLOCK_ENTITY_DATA);
                if (targetTank == null) {
                    if (data != null) return false;
                } else if (data != null) {
                    if (stack.getCount() != 1 || data.type() != ModContent.CHEMICAL_TANK_ENTITY.get()) return false;
                    var raw = data.copyTagWithoutId();
                    if (!ChemicalTankBlockEntity.validatePortableTag(raw, sourceTank.tier(), targetTank.tier().capacity(), registries)) {
                        return false;
                    }
                    if (++statefulTanks > 1) return false;
                }
            }
        }
        return true;
    }

    @Override
    public ItemStack assemble(CraftingInput input) {
        ItemStack result = super.assemble(input);
        if (result.isEmpty()) return result;

        PressurizedCanisterItem targetCanister = result.getItem() instanceof PressurizedCanisterItem c ? c : null;
        ChemicalTankBlock targetTank = targetTankBlock(result);
        int nonEmptyCanisters = 0;
        int statefulTanks = 0;

        for (int i = 0; i < input.size(); i++) {
            ItemStack stack = input.getItem(i);
            if (stack.isEmpty()) continue;
            if (stack.getItem() instanceof PressurizedCanisterItem) {
                if (stack.getCount() != 1) return ItemStack.EMPTY;
                var rawData = stack.get(PressurizedCanisterData.TYPE.get());
                var state = PressurizedCanisterData.read(stack);
                if (state instanceof PressurizedCanisterData.State.Locked) return ItemStack.EMPTY;

                if (targetCanister == null) {
                    if (rawData != null || !(state instanceof PressurizedCanisterData.State.Empty)) return ItemStack.EMPTY;
                } else {
                    if (state instanceof PressurizedCanisterData.State.Empty) {
                        if (rawData != null) return ItemStack.EMPTY;
                    } else if (state instanceof PressurizedCanisterData.State.Matter matter) {
                        if (matter.amount() > targetCanister.capacity() || ++nonEmptyCanisters > 1) return ItemStack.EMPTY;
                        PressurizedCanisterData.writeMatter(result, matter.key(), matter.amount());
                    } else if (state instanceof PressurizedCanisterData.State.Fluid fluid) {
                        if (fluid.amount() > targetCanister.capacity() || ++nonEmptyCanisters > 1) return ItemStack.EMPTY;
                        PressurizedCanisterData.writeFluid(result, fluid.fluidId(), fluid.amount());
                    }
                }
            } else if (stack.getItem() instanceof BlockItem blockItem && blockItem.getBlock() instanceof ChemicalTankBlock sourceTank) {
                var data = stack.get(DataComponents.BLOCK_ENTITY_DATA);
                if (targetTank == null) {
                    if (data != null) return ItemStack.EMPTY;
                } else {
                    String customName = CustomNames.fromStack(stack);
                    if (!customName.isEmpty()) CustomNames.applyToStack(result, customName);
                    if (data != null) {
                        if (stack.getCount() != 1 || data.type() != ModContent.CHEMICAL_TANK_ENTITY.get()
                                || ++statefulTanks > 1) return ItemStack.EMPTY;
                        var raw = data.copyTagWithoutId();
                        if (!ChemicalTankBlockEntity.validatePortableTag(raw, sourceTank.tier(), targetTank.tier().capacity(), null)) {
                            return ItemStack.EMPTY;
                        }
                        raw.remove("owner");
                        raw.remove("security");
                        raw.remove("slots");
                        raw.putInt("schema", 2);
                        result.set(DataComponents.BLOCK_ENTITY_DATA,
                                net.minecraft.world.item.component.TypedEntityData.of(ModContent.CHEMICAL_TANK_ENTITY.get(), raw));
                    }
                }
            }
        }
        return result;
    }
}
