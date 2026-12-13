package dev.latrox.rematter.compat.jei;

import dev.latrox.rematter.client.Quantities;
import dev.latrox.rematter.client.ScreenChrome;
import dev.latrox.rematter.client.UiIcon;
import dev.latrox.rematter.client.UiPalette;
import dev.latrox.rematter.compat.EnergyReactorDisplay;
import dev.latrox.rematter.content.MachineKind;
import java.util.List;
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

final class EnergyReactorCategory implements IRecipeCategory<EnergyReactorDisplay> {
    private static final int WIDTH = 196, HEIGHT = 130, FOOTER_Y = 96;
    private static final int GRID_COLS = 4, GRID_STEP = 19;
    private final IDrawable icon;

    EnergyReactorCategory(IGuiHelper gui) {
        this.icon = gui.createDrawableItemStack(new ItemStack(ReMatterJeiPlugin.machine(MachineKind.ENERGY_REACTOR)));
    }

    private static int totalSlots(EnergyReactorDisplay recipe) {
        return (recipe.itemInputs().isEmpty() ? 0 : 1) + recipe.matterInputs().size();
    }

    /** Shared slot origin (frame x, frame y) supporting up to 16 inputs in a 4x4 grid above FOOTER_Y. */
    private static int slotX(int index, int total) {
        return total <= 2 ? 6 : 6 + (index % GRID_COLS) * GRID_STEP;
    }

    private static int slotY(int index, int total) {
        return total <= 2 ? 16 + index * 20 : 16 + (index / GRID_COLS) * GRID_STEP;
    }

    @Override public IRecipeType<EnergyReactorDisplay> getRecipeType() { return ReMatterJeiPlugin.energyReactorType(); }
    @Override public Component getTitle() { return Component.translatable("block.rematter.energy_reactor_controller"); }
    @Override public IDrawable getIcon() { return icon; }
    @Override public int getWidth() { return WIDTH; }
    @Override public int getHeight() { return HEIGHT; }
    @Override public Identifier getRegistryName(EnergyReactorDisplay recipe) { return recipe.recipeId(); }

    @Override
    public void setRecipe(IRecipeLayoutBuilder builder, EnergyReactorDisplay recipe, IFocusGroup focuses) {
        int total = totalSlots(recipe);
        int index = 0;
        if (!recipe.itemInputs().isEmpty()) {
            builder.addSlot(RecipeIngredientRole.INPUT, slotX(index, total) + 1, slotY(index, total) + 1)
                    .addIngredients(mezz.jei.api.constants.VanillaTypes.ITEM_STACK, recipe.itemInputStacks());
            index++;
        }
        var matters = recipe.matterInputs();
        int maxDirect = total > 16 ? 15 : matters.size();
        for (int i = 0; i < Math.min(maxDirect, matters.size()); i++) {
            var m = matters.get(i);
            builder.addSlot(RecipeIngredientRole.INPUT, slotX(index, total) + 1, slotY(index, total) + 1)
                    .add(MatterIngredient.TYPE, new MatterIngredient(m.key(), m.amount()));
            index++;
        }
        if (total > 16 && matters.size() > maxDirect) {
            var overflow = matters.subList(maxDirect, matters.size()).stream()
                    .map(m -> new MatterIngredient(m.key(), m.amount())).toList();
            builder.addSlot(RecipeIngredientRole.INPUT, slotX(index, total) + 1, slotY(index, total) + 1)
                    .addIngredients(MatterIngredient.TYPE, overflow);
        }
    }

    @Override
    public void draw(EnergyReactorDisplay recipe, IRecipeSlotsView view, GuiGraphicsExtractor g, double mx, double my) {
        var font = Minecraft.getInstance().font;
        int total = totalSlots(recipe);
        ScreenChrome.panel(g, 0, 0, WIDTH, HEIGHT);
        ScreenChrome.inset(g, 4, FOOTER_Y - 2, WIDTH - 8, 32);
        ScreenChrome.icon(g, UiIcon.SLOT_INPUT, 4, 2, UiPalette.TEXT);
        g.text(font, Component.translatable("gui.rematter.viewer.input"), 20, 4, UiPalette.TEXT, false);
        ScreenChrome.icon(g, recipe.coolantEntry() ? UiIcon.LIQUID : UiIcon.ENERGY, 110, 2,
                recipe.coolantEntry() ? UiPalette.LIQUID : UiPalette.ACCENT);
        g.text(font, Component.translatable("gui.rematter.viewer.output"), 126, 4, UiPalette.TEXT, false);

        int index = 0;
        if (!recipe.itemInputs().isEmpty()) {
            int sx = slotX(index, total), sy = slotY(index, total);
            ScreenChrome.slot(g, sx, sy);
            if (total <= 2) {
                ScreenChrome.text(g, font, recipe.consumptionSummary().getString(), 27, sy + 5, 56, UiPalette.ACCENT_BRIGHT);
            }
            index++;
        }
        int visibleMatters = Math.min(recipe.matterInputs().size(), 16 - index);
        for (int i = 0; i < visibleMatters; i++) {
            var m = recipe.matterInputs().get(i);
            int sx = slotX(index, total), sy = slotY(index, total);
            ScreenChrome.slot(g, sx, sy);
            if (total <= 2) {
                ScreenChrome.text(g, font, Quantities.number(m.amount()) + " u/t", 27, sy + 5, 56, UiPalette.ACCENT_BRIGHT);
            }
            index++;
        }
        ScreenChrome.icon(g, UiIcon.ARROW_RIGHT, 90, 20, UiPalette.ACCENT);
        ScreenChrome.text(g, font, recipe.outputSummary().getString(), 114, 21, 78,
                recipe.coolantEntry() ? UiPalette.LIQUID : UiPalette.ACCENT);

        ScreenChrome.text(g, font, recipe.title().getString(), 8, FOOTER_Y + 3, 162, UiPalette.TEXT);
        ScreenChrome.text(g, font, recipe.consumptionSummary().getString(), 8, FOOTER_Y + 15, 162, UiPalette.MUTED);
        ScreenChrome.icon(g, UiIcon.INFO, 174, FOOTER_Y + 11, UiPalette.MUTED);
    }

    @Override
    public void getTooltip(ITooltipBuilder tooltip, EnergyReactorDisplay recipe, IRecipeSlotsView view, double mx, double my) {
        if (mx >= 172 && mx <= 192 && my >= FOOTER_Y + 8 && my <= FOOTER_Y + 28) {
            tooltip.add(recipe.note());
        }
    }
}
