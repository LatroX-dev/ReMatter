package dev.latrox.rematter.compat.emi;

import dev.emi.emi.api.recipe.EmiRecipe;
import dev.emi.emi.api.recipe.EmiRecipeCategory;
import dev.emi.emi.api.stack.EmiIngredient;
import dev.emi.emi.api.stack.EmiStack;
import dev.emi.emi.api.widget.WidgetHolder;
import dev.latrox.rematter.compat.PreparationDisplay;
import dev.latrox.rematter.client.UiPalette;
import dev.latrox.rematter.client.ScreenChrome;
import dev.latrox.rematter.client.UiIcon;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

record PreparationEmiRecipe(EmiRecipeCategory category, PreparationDisplay display,
                            List<EmiIngredient> inputs, List<EmiStack> outputs) implements EmiRecipe {
    PreparationEmiRecipe(EmiRecipeCategory category, PreparationDisplay display) {
        this(category, display, ingredients(display), display.outputs().stream().map(EmiStack::of).toList());
    }
    private static List<EmiIngredient> ingredients(PreparationDisplay display) {
        var inputs = new ArrayList<EmiIngredient>();
        inputs.add(EmiIngredient.of(display.primary(),display.primaryCount()));
        display.secondary().ifPresent(value -> inputs.add(EmiIngredient.of(value,display.secondaryCount())));
        display.tertiary().ifPresent(value -> inputs.add(EmiIngredient.of(value,display.tertiaryCount())));
        return List.copyOf(inputs);
    }
    @Override public EmiRecipeCategory getCategory() { return category; }
    @Override public Identifier getId() { return display.recipeId(); }
    @Override public List<EmiIngredient> getInputs() { return inputs; }
    @Override public List<EmiStack> getOutputs() { return outputs; }
    @Override public int getDisplayWidth() { return 190; }
    @Override public int getDisplayHeight() { return 126; }
    @Override public void addWidgets(WidgetHolder widgets) {
        widgets.addDrawable(0,0,getDisplayWidth(),getDisplayHeight(),(graphics,mouseX,mouseY,delta) -> {
            ScreenChrome.panel(graphics,0,0,getDisplayWidth(),getDisplayHeight());
            ScreenChrome.inset(graphics,4,48,getDisplayWidth()-8,74);
        });
        EmiWidgets.icon(widgets,UiIcon.SLOT_INPUT,6,3,List.of(Component.translatable("gui.rematter.preparation_inputs")));
        widgets.addText(Component.translatable("gui.rematter.preparation_inputs"),22,5,UiPalette.TEXT,false);
        EmiWidgets.icon(widgets,UiIcon.SLOT_OUTPUT,112,3,List.of(Component.translatable("gui.rematter.viewer.output")));
        widgets.addText(Component.translatable("gui.rematter.viewer.output"),128,5,UiPalette.TEXT,false);
        for (int i = 0; i < inputs.size(); i++) widgets.addSlot(inputs.get(i),6+i*22,21);
        for (int i = 0; i < outputs.size(); i++) widgets.addSlot(outputs.get(i),112+i*24,21).recipeContext(this);
        // Manual work has no elapsed-time promise or automatically filling arrow.
        if (display.manual()) EmiWidgets.icon(widgets,UiIcon.ARROW_RIGHT,84,25,List.of(display.note()));
        else widgets.addFillingArrow(78,21,Math.toIntExact(Math.max(1L,display.ticks())*50));
        EmiWidgets.icon(widgets,display.manual()?UiIcon.CRANK:UiIcon.ENERGY,8,52,List.of(display.cost()));
        EmiWidgets.value(widgets,display.costValue().getString(),24,54,154,UiPalette.TEXT);
        if (!display.manual()) {
            EmiWidgets.icon(widgets,UiIcon.TIME,8,70,List.of(display.cost()));
            EmiWidgets.value(widgets,display.timeValue().getString(),24,72,154,UiPalette.MUTED);
        }
        String reqText = display.requirementsLine().getString();
        if (!reqText.isEmpty()) {
            var reqLines = new ArrayList<Component>();
            display.precisionNote().ifPresent(reqLines::add);
            display.stepsNote().ifPresent(reqLines::add);
            EmiWidgets.icon(widgets,UiIcon.MACHINE,8,86,reqLines);
            EmiWidgets.value(widgets,reqText,24,88,154,UiPalette.TEXT);
        }
        var outputNames = display.outputs().stream()
                .map(stack -> (Component) Component.literal(stack.getCount() + "x ").append(stack.getHoverName()))
                .toList();
        EmiWidgets.icon(widgets,UiIcon.RECIPE,8,104,outputNames);
        EmiWidgets.value(widgets,display.outputSummary().getString(),24,106,138,UiPalette.ACCENT);
        EmiWidgets.icon(widgets,UiIcon.INFO,168,104,display.infoTooltip());
    }
}
