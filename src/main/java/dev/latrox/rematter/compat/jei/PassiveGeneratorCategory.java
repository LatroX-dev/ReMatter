package dev.latrox.rematter.compat.jei;

import dev.latrox.rematter.client.ScreenChrome;
import dev.latrox.rematter.client.UiIcon;
import dev.latrox.rematter.client.UiPalette;
import dev.latrox.rematter.compat.PassiveGeneratorDisplay;
import dev.latrox.rematter.content.MachineKind;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.builder.ITooltipBuilder;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.helpers.IGuiHelper;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.recipe.types.IRecipeType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

final class PassiveGeneratorCategory implements IRecipeCategory<PassiveGeneratorDisplay> {
    private static final int WIDTH = 196, HEIGHT = 88;
    private final IDrawable icon;

    PassiveGeneratorCategory(IGuiHelper gui) {
        this.icon = gui.createDrawableItemStack(new ItemStack(ReMatterJeiPlugin.machine(MachineKind.THERMAL_GRADIENT_GENERATOR)));
    }

    @Override public IRecipeType<PassiveGeneratorDisplay> getRecipeType() { return ReMatterJeiPlugin.passiveGeneratorType(); }
    @Override public Component getTitle() { return Component.translatable("gui.rematter.passive_gen.category"); }
    @Override public IDrawable getIcon() { return icon; }
    @Override public int getWidth() { return WIDTH; }
    @Override public int getHeight() { return HEIGHT; }
    @Override public Identifier getRegistryName(PassiveGeneratorDisplay recipe) { return recipe.recipeId(); }

    @Override
    public void setRecipe(IRecipeLayoutBuilder builder, PassiveGeneratorDisplay recipe, IFocusGroup focuses) {
        builder.addSlot(RecipeIngredientRole.RENDER_ONLY, 7, 17)
                .addIngredient(VanillaTypes.ITEM_STACK, recipe.generatorStack());
        int x = 31;
        for (var ref : recipe.referenceBlocks()) {
            builder.addSlot(RecipeIngredientRole.INPUT, x, 17)
                    .addIngredient(VanillaTypes.ITEM_STACK, ref);
            x += 20;
        }
    }

    @Override
    public void draw(PassiveGeneratorDisplay recipe, IRecipeSlotsView view, GuiGraphicsExtractor g, double mx, double my) {
        var font = Minecraft.getInstance().font;
        int accent = UiPalette.machineAccent(recipe.machine());
        ScreenChrome.panel(g, 0, 0, WIDTH, HEIGHT);
        ScreenChrome.inset(g, 4, 42, WIDTH - 8, 42);
        ScreenChrome.icon(g, UiIcon.ENERGY, 4, 2, accent);
        ScreenChrome.text(g, font, Component.translatable("block.rematter." + recipe.machine().id()).getString(), 20, 4, 170, accent);

        ScreenChrome.slot(g, 6, 16);
        int x = 30;
        for (int i = 0; i < recipe.referenceBlocks().size(); i++) {
            ScreenChrome.slot(g, x, 16);
            x += 20;
        }
        ScreenChrome.icon(g, UiIcon.ARROW_RIGHT, 96, 17, accent);
        ScreenChrome.text(g, font, recipe.outputSummary().getString(), 114, 21, 78, accent);

        ScreenChrome.text(g, font, recipe.primaryRule().getString(), 8, 46, 164, UiPalette.TEXT);
        ScreenChrome.text(g, font, recipe.secondaryRule().getString(), 8, 59, 164, UiPalette.MUTED);
        ScreenChrome.text(g, font, Component.translatable("gui.rematter.passive_gen.zero_fuel").getString(), 8, 72, 164, UiPalette.ACCENT);
        ScreenChrome.icon(g, UiIcon.INFO, 174, 56, UiPalette.MUTED);
    }

    @Override
    public void getTooltip(ITooltipBuilder tooltip, PassiveGeneratorDisplay recipe, IRecipeSlotsView view, double mx, double my) {
        if (mx >= 172 && mx <= 192 && my >= 52 && my <= 74) {
            tooltip.add(recipe.note());
        }
    }
}
