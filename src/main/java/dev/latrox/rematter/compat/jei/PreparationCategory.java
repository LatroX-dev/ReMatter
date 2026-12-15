package dev.latrox.rematter.compat.jei;

import dev.latrox.rematter.compat.PreparationDisplay;
import dev.latrox.rematter.client.UiPalette;
import dev.latrox.rematter.client.ScreenChrome;
import dev.latrox.rematter.client.UiIcon;
import dev.latrox.rematter.content.MachineKind;
import dev.latrox.rematter.content.ModContent;
import dev.latrox.rematter.content.preparation.IngredientItems;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.builder.ITooltipBuilder;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.helpers.IGuiHelper;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.recipe.types.IRecipeType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

final class PreparationCategory implements IRecipeCategory<PreparationDisplay> {
    private final MachineKind machine;
    private final IDrawable icon;
    PreparationCategory(MachineKind machine, IGuiHelper gui) {
        this.machine = machine;
        icon = gui.createDrawableIngredient(VanillaTypes.ITEM_STACK, new ItemStack(ModContent.MACHINES.get(machine).get()));
    }
    @Override public IRecipeType<PreparationDisplay> getRecipeType() { return ReMatterJeiPlugin.preparationType(machine); }
    @Override public Component getTitle() { return Component.translatable("block.rematter." + machine.id()); }
    @Override public int getWidth() { return 190; }
    @Override public int getHeight() { return 126; }
    @Override public IDrawable getIcon() { return icon; }
    @Override public void setRecipe(IRecipeLayoutBuilder builder, PreparationDisplay recipe, IFocusGroup focuses) {
        builder.addInputSlot(8, 23).setStandardSlotBackground().addItemStacks(stacks(recipe.primary(),recipe.primaryCount()));
        recipe.secondary().ifPresent(ingredient -> builder.addInputSlot(30, 23).setStandardSlotBackground().addItemStacks(stacks(ingredient,recipe.secondaryCount())));
        recipe.tertiary().ifPresent(ingredient -> builder.addInputSlot(52, 23).setStandardSlotBackground().addItemStacks(stacks(ingredient,recipe.tertiaryCount())));
        var outputs = recipe.outputs();
        for (int i = 0; i < outputs.size(); i++) {
            builder.addOutputSlot(114 + i * 24, 23).setOutputSlotBackground().add(outputs.get(i));
        }
    }
    private static java.util.List<ItemStack> stacks(net.minecraft.world.item.crafting.Ingredient ingredient,int count) {
        return IngredientItems.candidates(ingredient).map(holder->new ItemStack(holder,count)).filter(ingredient::test).toList();
    }
    @Override public void draw(PreparationDisplay recipe, IRecipeSlotsView slots, GuiGraphicsExtractor graphics, double mouseX, double mouseY) {
        ScreenChrome.panel(graphics,0,0,getWidth(),getHeight());
        ScreenChrome.inset(graphics,4,48,getWidth()-8,74);
        ScreenChrome.icon(graphics,UiIcon.SLOT_INPUT,4,1,UiPalette.ACCENT);
        graphics.text(Minecraft.getInstance().font,Component.translatable("gui.rematter.preparation_inputs"),22,5,UiPalette.TEXT,false);
        ScreenChrome.icon(graphics,UiIcon.SLOT_OUTPUT,110,1,UiPalette.ACCENT);
        graphics.text(Minecraft.getInstance().font,Component.translatable("gui.rematter.viewer.output"),128,5,UiPalette.TEXT,false);
        ScreenChrome.icon(graphics,UiIcon.ARROW_RIGHT,82,23,UiPalette.ACCENT);
        ScreenChrome.icon(graphics,recipe.manual()?UiIcon.CRANK:UiIcon.ENERGY,6,50,UiPalette.ACCENT);
        value(graphics,recipe.costValue().getString(),24,54,154,UiPalette.TEXT);
        if (!recipe.manual()) {
            ScreenChrome.icon(graphics,UiIcon.TIME,6,68,UiPalette.ACCENT);
            value(graphics,recipe.timeValue().getString(),24,72,154,UiPalette.MUTED);
        }
        String reqText = recipe.requirementsLine().getString();
        if (!reqText.isEmpty()) {
            ScreenChrome.icon(graphics,UiIcon.MACHINE,6,84,UiPalette.ACCENT);
            value(graphics,reqText,24,88,154,UiPalette.TEXT);
        }
        ScreenChrome.icon(graphics,UiIcon.RECIPE,6,102,UiPalette.ACCENT);
        value(graphics,recipe.outputSummary().getString(),24,106,138,UiPalette.ACCENT);
        ScreenChrome.icon(graphics,UiIcon.INFO,166,102,UiPalette.ACCENT);
    }
    private static void value(GuiGraphicsExtractor graphics,String text,int x,int y,int width,int color) {
        var font=Minecraft.getInstance().font;
        ScreenChrome.text(graphics,font,text,x,y,width,color);
    }
    @Override public void getTooltip(ITooltipBuilder tooltip, PreparationDisplay recipe, IRecipeSlotsView slots, double mouseX, double mouseY) {
        if (inside(mouseX,mouseY,6,3)) tooltip.add(Component.translatable("gui.rematter.preparation_inputs"));
        else if (inside(mouseX,mouseY,112,3)) tooltip.add(Component.translatable("gui.rematter.viewer.output"));
        else if (inside(mouseX,mouseY,8,52) || !recipe.manual() && inside(mouseX,mouseY,8,70)) tooltip.add(recipe.cost());
        else if (inside(mouseX,mouseY,8,86)) {
            recipe.precisionNote().ifPresent(tooltip::add);
            recipe.stepsNote().ifPresent(tooltip::add);
        } else if (inside(mouseX,mouseY,8,104)) {
            for (var stack : recipe.outputs()) {
                tooltip.add(Component.literal(stack.getCount() + "x ").append(stack.getHoverName()));
            }
        } else if (inside(mouseX,mouseY,168,104)) {
            recipe.infoTooltip().forEach(tooltip::add);
        }
    }
    private static boolean inside(double mouseX,double mouseY,int x,int y) {
        return mouseX>=x && mouseX<x+12 && mouseY>=y && mouseY<y+12;
    }
    @Override public Identifier getIdentifier(PreparationDisplay recipe) { return recipe.recipeId(); }
}
