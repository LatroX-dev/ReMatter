package dev.latrox.rematter.compat.emi;

import dev.emi.emi.api.recipe.EmiRecipe;
import dev.emi.emi.api.recipe.EmiRecipeCategory;
import dev.emi.emi.api.stack.EmiIngredient;
import dev.emi.emi.api.stack.EmiStack;
import dev.emi.emi.api.widget.WidgetHolder;
import dev.latrox.rematter.client.ScreenChrome;
import dev.latrox.rematter.client.UiIcon;
import dev.latrox.rematter.client.UiPalette;
import dev.latrox.rematter.compat.PassiveGeneratorDisplay;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

record PassiveGeneratorEmiRecipe(EmiRecipeCategory category, PassiveGeneratorDisplay display,
                                 List<EmiIngredient> catalysts) implements EmiRecipe {
    PassiveGeneratorEmiRecipe(EmiRecipeCategory category, PassiveGeneratorDisplay display) {
        this(category, display, buildCatalysts(display));
    }

    private static List<EmiIngredient> buildCatalysts(PassiveGeneratorDisplay display) {
        var list = new ArrayList<EmiIngredient>();
        list.add(EmiStack.of(display.generatorStack()));
        for (var ref : display.referenceBlocks()) list.add(EmiStack.of(ref));
        return List.copyOf(list);
    }

    @Override public EmiRecipeCategory getCategory() { return category; }
    @Override public Identifier getId() { return display.recipeId(); }
    @Override public List<EmiIngredient> getInputs() { return List.of(); }
    @Override public List<EmiIngredient> getCatalysts() { return catalysts; }
    @Override public List<EmiStack> getOutputs() { return List.of(); }
    @Override public int getDisplayWidth() { return 196; }
    @Override public int getDisplayHeight() { return 88; }

    @Override public void addWidgets(WidgetHolder widgets) {
        int accent = UiPalette.machineAccent(display.machine());
        widgets.addDrawable(0, 0, getDisplayWidth(), getDisplayHeight(), (graphics, mx, my, delta) -> {
            ScreenChrome.panel(graphics, 0, 0, getDisplayWidth(), getDisplayHeight());
            ScreenChrome.inset(graphics, 4, 42, getDisplayWidth() - 8, 42);
        });
        Component title = Component.translatable("block.rematter." + display.machine().id());
        EmiWidgets.icon(widgets, UiIcon.ENERGY, 4, 2, List.of(title));
        EmiWidgets.value(widgets, title.getString(), 20, 4, 170, accent);

        widgets.addSlot(EmiStack.of(display.generatorStack()), 6, 16).catalyst(true);
        int x = 30;
        for (var ref : display.referenceBlocks()) {
            widgets.addSlot(EmiStack.of(ref), x, 16).catalyst(true);
            x += 20;
        }
        widgets.addFillingArrow(86, 17, 1000);
        EmiWidgets.value(widgets, display.outputSummary().getString(), 114, 21, 78, accent);

        EmiWidgets.value(widgets, display.primaryRule().getString(), 8, 46, 164, UiPalette.TEXT);
        EmiWidgets.value(widgets, display.secondaryRule().getString(), 8, 59, 164, UiPalette.MUTED);
        EmiWidgets.value(widgets, Component.translatable("gui.rematter.passive_gen.zero_fuel").getString(), 8, 72, 164, UiPalette.ACCENT);
        EmiWidgets.icon(widgets, UiIcon.INFO, 174, 56, List.of(display.note()));
    }
}
