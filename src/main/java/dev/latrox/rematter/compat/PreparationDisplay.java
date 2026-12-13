package dev.latrox.rematter.compat;

import dev.latrox.rematter.client.Quantities;
import dev.latrox.rematter.content.MachineKind;
import dev.latrox.rematter.content.preparation.PreparationRecipes;
import dev.latrox.rematter.content.preparation.PreparationStep;
import dev.latrox.rematter.content.preparation.PreparationTier;
import dev.latrox.rematter.content.preparation.PreparationWork;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;

/** The same synchronized physical recipe, presented with each eligible machine's base costs, all outputs, precision and steps. */
public record PreparationDisplay(Identifier sourceId, MachineKind machine, Ingredient primary,
                                 Optional<Ingredient> secondary, Optional<Ingredient> tertiary,
                                 int primaryCount, int secondaryCount, int tertiaryCount,
                                 List<Output> resultOutputs, int baseEnergy, int workTicks,
                                 int minimumTier, String process, int minPrecision, List<PreparationStep> steps) {
    /** Value-equality output descriptor so PreparationDisplay remains a stable JEI/map key. */
    public record Output(Item item, int count) {
        public ItemStack stack() { return new ItemStack(item, count); }
    }

    public static final List<MachineKind> MACHINES = List.of(MachineKind.HAND_PREPARATOR,
            MachineKind.PREPARATOR, MachineKind.INDUSTRIAL_PREPARATOR, MachineKind.SINTER_FURNACE);

    public PreparationDisplay {
        resultOutputs = List.copyOf(resultOutputs);
        steps = List.copyOf(steps);
    }

    public static List<PreparationDisplay> from(List<PreparationRecipes.Entry> entries) {
        var result = new ArrayList<PreparationDisplay>();
        for (var entry : entries) for (var machine : MACHINES) {
            if (!PreparationTier.permits(machine, entry.minimumTier(), entry.process(), entry.minPrecision())) continue;
            var outputs = entry.results().stream()
                    .map(stack -> new Output(stack.getItem(), stack.getCount()))
                    .toList();
            var sortedSteps = entry.steps().stream()
                    .sorted(Comparator.comparingInt(Enum::ordinal))
                    .toList();
            result.add(new PreparationDisplay(entry.id(), machine, entry.primary(), entry.secondary(), entry.tertiary(),
                    entry.primaryCount(), entry.secondaryCount(), entry.tertiaryCount(), outputs,
                    entry.energy(), entry.ticks(), entry.minimumTier(), entry.process(), entry.minPrecision(), sortedSteps));
        }
        return List.copyOf(result);
    }

    public Item resultItem() { return resultOutputs.getFirst().item(); }
    public int resultCount() { return resultOutputs.getFirst().count(); }
    public boolean manual() { return PreparationTier.manual(machine); }
    public long energy() { return Math.multiplyExact((long) baseEnergy, PreparationTier.energyMultiplier(machine)); }
    public int ticks() { return (workTicks + PreparationTier.speed(machine) - 1) / PreparationTier.speed(machine); }
    public int cranks() { return (workTicks + PreparationWork.CRANK_WORK - 1) / PreparationWork.CRANK_WORK; }
    public ItemStack output() { return resultOutputs.getFirst().stack(); }
    public List<ItemStack> outputs() { return resultOutputs.stream().map(Output::stack).toList(); }

    public Component outputSummary() {
        var primary = output().getHoverName();
        return resultOutputs.size() <= 1
                ? primary
                : Component.translatable("gui.rematter.preparation_outputs_summary", primary, resultOutputs.size() - 1);
    }

    public Optional<Component> precisionNote() {
        return minPrecision > 0
                ? Optional.of(Component.translatable("gui.rematter.preparation_min_precision", minPrecision))
                : Optional.empty();
    }

    public Optional<Component> stepsNote() {
        if (steps.isEmpty()) return Optional.empty();
        var list = ComponentUtils.formatList(steps, step -> Component.translatable("gui.rematter.preparation_step." + step.id()));
        return Optional.of(Component.translatable("gui.rematter.preparation_steps", list));
    }

    public Component requirementsLine() {
        var parts = new ArrayList<Component>();
        precisionNote().ifPresent(parts::add);
        stepsNote().ifPresent(parts::add);
        if (parts.isEmpty()) return Component.empty();
        var combined = Component.empty();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) combined.append(" · ");
            combined.append(parts.get(i));
        }
        return combined;
    }

    public List<Component> infoTooltip() {
        var lines = new ArrayList<Component>();
        lines.add(note());
        precisionNote().ifPresent(lines::add);
        stepsNote().ifPresent(lines::add);
        lines.add(inputsNote());
        lines.add(Component.translatable("gui.rematter.preparation_plain_inputs"));
        return lines;
    }

    public Component cost() {
        return manual() ? Component.translatable("gui.rematter.preparation_cranks", cranks())
                : Component.translatable(PreparationTier.industrial(machine) ? "gui.rematter.preparation_minimum_cost"
                : "gui.rematter.preparation_cost", energy(), ticks());
    }
    public Component note() {
        return Component.translatable(machine==MachineKind.SINTER_FURNACE ? "gui.rematter.sintering_note" : manual() ? "gui.rematter.preparation_manual"
                : PreparationTier.industrial(machine) ? "gui.rematter.preparation_industrial"
                : "gui.rematter.preparation_base");
    }
    public Component inputsNote() {
        return Component.translatable("gui.rematter.preparation_counted_inputs");
    }
    public Identifier recipeId() { return recipeId(machine, sourceId); }

    /** One display per source recipe and machine, so the source and machine alone make a stable synthetic ID. */
    static Identifier recipeId(MachineKind machine, Identifier source) {
        return Identifier.fromNamespaceAndPath("rematter", "/preparation/" + machine.id() + "/" + source.getNamespace() + "/" + source.getPath());
    }
    /** The visible cost value: cranks for manual work, otherwise FE with FE/t rate. */
    public Component costValue() {
        return manual() ? Component.translatable("gui.rematter.viewer.cranks", cranks()) : Quantities.energyWithRate(energy(), ticks());
    }
    public Component timeValue() { return Quantities.durationWithTicks(ticks()); }
}
