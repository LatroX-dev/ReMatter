package dev.latrox.rematter.client;

import dev.latrox.rematter.chemistry.ReservedSubstances;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.compat.SubstanceInformation;
import dev.latrox.rematter.network.ClientChemistry;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** Complete substance facts and optional viewer actions; loading this class never loads an optional mod. */
public final class SubstanceDetails {
    public record Hover(SubstanceKey key, long amount, boolean amountKnown) {
        public Hover { if (key == null || amount < 0) throw new IllegalArgumentException("Invalid hovered substance"); }
        public Hover(SubstanceKey key, long amount) { this(key, amount, true); }
        public static Hover unknownAmount(SubstanceKey key) { return new Hover(key, 0L, false); }
    }

    /** Installed by the native viewer plugin only when that viewer is present. */
    public interface Viewer {
        boolean available();
        Optional<Component> recipesKey();
        Optional<Component> usesKey();
        void recipes(Hover value);
        void uses(Hover value);
        default void itemRecipes(net.minecraft.world.item.ItemStack stack) {}
        default void itemUses(net.minecraft.world.item.ItemStack stack) {}
        default void fluidRecipes(net.minecraft.world.level.material.Fluid fluid) {}
        default void fluidUses(net.minecraft.world.level.material.Fluid fluid) {}
    }

    private static volatile Viewer viewer;
    private SubstanceDetails() {}
    public static void installViewer(Viewer value) { viewer = java.util.Objects.requireNonNull(value); }
    public static boolean viewerAvailable() { return viewer != null && viewer.available(); }
    public static Component tr(String key, Object... args) { return Component.translatable("screen.rematter.substance." + key, args); }

    public static List<Component> tooltip(Hover hover, boolean detailsAction) {
        var info = SubstanceInformation.inspect(ClientChemistry.current(), hover.key(), hover.amount());
        var lines = new ArrayList<Component>();
        lines.add(SubstanceNames.labelled(hover.key()));
        lines.add(tr("amount", hover.amountKnown()
                ? Quantities.matter(Quantities.number(hover.amount()))
                : Component.literal("—")));
        lines.add(tr("phase", SubstanceNames.phase(hover.key().phase())));
        info.definition().ifPresent(definition -> lines.add(tr("kind", kind(definition.kind()))));
        if (info.definition().isEmpty()) lines.add(Component.translatable("screen.rematter.unknown_substance_hint"));
        lines.add(tr("identity", hover.key().id().toString()));
        if (detailsAction) lines.add(tr("details_hint"));
        if (detailsAction && viewerAvailable()) {
            var recipes = viewer.recipesKey(); var uses = viewer.usesKey();
            if (recipes.isPresent() && uses.isPresent()) lines.add(tr("viewer_keys", recipes.get(), uses.get()));
            else if (recipes.isPresent()) lines.add(tr("viewer_recipes_key", recipes.get()));
            else if (uses.isPresent()) lines.add(tr("viewer_uses_key", uses.get()));
            else lines.add(tr("viewer_buttons"));
        }
        return lines;
    }

    public static List<Component> information(Hover hover) {
        var lines = new ArrayList<Component>(informationBase(hover));
        var sources = topSources(hover);
        if (!sources.isEmpty()) {
            lines.add(tr("top_sources"));
            for (var source : sources) {
                lines.add(SynthesisRouteScreen.formatSourceOption(source));
            }
        }
        lines.add(tr("read_only"));
        return lines;
    }

    public static List<Component> informationBase(Hover hover) {
        var info = SubstanceInformation.inspect(ClientChemistry.current(), hover.key(), hover.amount());
        var lines = new ArrayList<Component>(tooltip(hover, false));
        if (ReservedSubstances.reserved(hover.key())) {
            lines.add(tr("primal_storage"));
        } else info.definition().ifPresent(definition -> {
            lines.add(tr("formula", definition.symbol().isBlank() ? tr("not_defined") : Component.literal(definition.symbol())));
            var phases = Component.empty();
            definition.phases().stream().sorted().forEach(phase -> {
                if (!phases.getSiblings().isEmpty()) phases.append(", ");
                phases.append(SubstanceNames.phase(phase));
            });
            lines.add(tr("phases", phases));
            lines.add(tr(definition.kind() == dev.latrox.rematter.chemistry.SubstanceKind.MIXTURE ? "composition_mixture" : "composition"));
            for (var element : info.elements()) {
                Component name = element.definition().map(SubstanceNames::name).orElseGet(() -> Component.literal(element.id().toString()));
                // An element's stored gas may carry a molecular symbol (H₂, O₂). The composition
                // already supplies atomic counts, so name the element without reusing that symbol.
                lines.add(tr("element", name, Quantities.number(element.count())));
            }
        });
        return lines;
    }

    public static List<dev.latrox.rematter.content.SynthesisRoutePlanner.SubstanceSourceOption> topSources(Hover hover) {
        if (ReservedSubstances.reserved(hover.key())) return List.of();
        return dev.latrox.rematter.content.SynthesisRoutePlanner.topSourcesForSubstance(
                ClientRouteContext.create(null), hover.key(), java.util.Set.of(), 5);
    }

    private static Component kind(dev.latrox.rematter.chemistry.SubstanceKind kind) { return switch(kind) {
        case ELEMENT -> tr("kind.element");
        case ALLOTROPE -> tr("kind.allotrope");
        case COMPOUND -> tr("kind.compound");
        case MIXTURE -> tr("kind.mixture");
    }; }
    public static MutableComponent joined(List<Component> lines) {
        var result = Component.empty();
        for (var line : lines) { if (!result.getSiblings().isEmpty()) result.append("\n"); result.append(line); }
        return result;
    }
    public static void open(Hover hover, int accent) {
        var minecraft = Minecraft.getInstance();
        if (minecraft.player != null) minecraft.pushGuiLayer(new SubstanceDetailsScreen(hover, minecraft.player.containerMenu, accent));
    }
    public static void recipes(Hover hover) { if (viewerAvailable()) viewer.recipes(hover); }
    public static void uses(Hover hover) { if (viewerAvailable()) viewer.uses(hover); }
    public static void itemRecipes(net.minecraft.world.item.ItemStack stack) { if (viewerAvailable() && !stack.isEmpty()) viewer.itemRecipes(stack); }
    public static void itemUses(net.minecraft.world.item.ItemStack stack) { if (viewerAvailable() && !stack.isEmpty()) viewer.itemUses(stack); }
    public static void fluidRecipes(net.minecraft.world.level.material.Fluid fluid) { if (viewerAvailable() && fluid != null) viewer.fluidRecipes(fluid); }
    public static void fluidUses(net.minecraft.world.level.material.Fluid fluid) { if (viewerAvailable() && fluid != null) viewer.fluidUses(fluid); }
    public static Optional<Component> viewerRecipesKey() { return viewerAvailable() ? viewer.recipesKey() : Optional.empty(); }
    public static Optional<Component> viewerUsesKey() { return viewerAvailable() ? viewer.usesKey() : Optional.empty(); }
}
