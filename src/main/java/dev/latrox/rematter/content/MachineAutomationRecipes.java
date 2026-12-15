package dev.latrox.rematter.content;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.automation.AutomationPort.*;
import dev.latrox.rematter.automation.AutomationRecipeCatalogue;
import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.ProcessRecipe;
import dev.latrox.rematter.content.preparation.IngredientItems;
import dev.latrox.rematter.content.preparation.PreparationRecipe;
import dev.latrox.rematter.content.preparation.PreparationRecipes;
import dev.latrox.rematter.research.ResearchService;
import dev.latrox.rematter.content.preparation.PreparationNetworkPolicy;
import java.util.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import org.jspecify.annotations.Nullable;
import net.minecraft.world.item.crafting.Ingredient;

/** Server recipe variants retain exact physical ingredients, including counted three-input preparation and sintering. */
public final class MachineAutomationRecipes {
    private MachineAutomationRecipes() {}
    private record Catalogue(ChemistryRegistry chemistry, Object recipeMap, List<Recipe> recipes,
                             Map<String, ProcessRecipe> processes, Map<String, PreparationRecipe> preparations) {}
    private static final Map<MinecraftServer, Catalogue> CATALOGUES = new WeakHashMap<>();

    public static List<Recipe> catalogue(ServerLevel level) { return indexed(level).recipes(); }

    private static synchronized Catalogue indexed(ServerLevel level) {
        var server = level.getServer();
        var recipeMap = server.getRecipeManager().recipeMap();
        var chemistry = ReMatter.chemistry();
        var previous = CATALOGUES.get(server);
        if (previous != null && previous.chemistry() == chemistry && previous.recipeMap() == recipeMap) return previous;
        var processes = new HashMap<String, ProcessRecipe>();
        for (var process : chemistry.processes()) processes.put(AutomationRecipeCatalogue.id("process", process.id().toString()), process);
        var preparations = new HashMap<String, PreparationRecipe>();
        var result=new ArrayList<>(AutomationRecipeCatalogue.chemistry(chemistry,
                id->BuiltInRegistries.ITEM.containsKey(Identifier.parse(id)),id->BuiltInRegistries.FLUID.containsKey(Identifier.parse(id))));
        for(var entry:PreparationNetworkPolicy.exported(PreparationRecipes.serverRecipes(level),PreparationRecipes.Entry::networkRecipe)) {
            var primary=items(entry.primary());
            var secondary=entry.secondary().map(MachineAutomationRecipes::items).orElse(List.of(""));
            var tertiary=entry.tertiary().map(MachineAutomationRecipes::items).orElse(List.of(""));
            var outputs=new TreeMap<Resource,Long>();
            boolean plain=true;
            for(var output:entry.results()){
                if(!output.getComponentsPatch().isEmpty()){plain=false;break;}
                outputs.merge(Resource.item(BuiltInRegistries.ITEM.getKey(output.getItem()).toString()),(long)output.getCount(),Math::addExact);
            }
            if(!plain)continue;
            for(var a:primary)for(var b:secondary)for(var c:tertiary) {
                if(result.size()>=AutomationRecipeCatalogue.MAX_RECIPES)throw new IllegalArgumentException("Preparation variants exceed automation catalogue limit");
                var inputs=new TreeMap<Resource,Long>();inputs.put(Resource.item(a),(long)entry.primaryCount());
                if(!b.isEmpty())inputs.merge(Resource.item(b),(long)entry.secondaryCount(),Math::addExact);
                if(!c.isEmpty())inputs.merge(Resource.item(c),(long)entry.tertiaryCount(),Math::addExact);
                var base=AutomationRecipeCatalogue.id("prepare",entry.id().toString());
                // IDs remain stable under tag reordering or insertion of another variant.
                String identity=a+'\n'+b+'\n'+c+'\n'+entry.primaryCount()+":"+entry.secondaryCount()+":"+entry.tertiaryCount()+":"+entry.process()+":"+entry.minimumTier()+":"+entry.minPrecision()+":"+entry.steps();
                var fingerprint=UUID.nameUUIDFromBytes(identity.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                String worker=entry.process().equals("sintering")?MachineKind.SINTER_FURNACE.id():entry.minimumTier()==2?MachineKind.INDUSTRIAL_PREPARATOR.id():MachineKind.PREPARATOR.id();
                String id = base + "/" + fingerprint;
                result.add(AutomationRecipeCatalogue.recipe(id,worker,inputs,outputs,entry.energy(),entry.ticks()));
                preparations.put(id, entry.recipe());
            }
        }
        var catalogue = new Catalogue(chemistry, recipeMap, AutomationRecipeCatalogue.checked(result), Map.copyOf(processes), Map.copyOf(preparations));
        CATALOGUES.put(server, catalogue);
        return catalogue;
    }
    private static List<String> items(Ingredient ingredient) {
        return IngredientItems.candidates(ingredient).filter(holder->ingredient.test(new net.minecraft.world.item.ItemStack(holder))).map(holder->BuiltInRegistries.ITEM.getKey(holder.value()).toString()).distinct().sorted().toList();
    }
    public static boolean supports(MachineBlockEntity machine,Recipe recipe) {
        return supports(machine, recipe, null);
    }

    static boolean supports(MachineBlockEntity machine, Recipe recipe, ResearchService.@Nullable RecipeKnowledge knowledge) {
        if (!supports(machine.kind(), recipe) || machine.crystallizationTier() < recipe.requiredTier()) return false;
        if (knowledge == null && !machine.progressAllows(recipe.requiresAdvancement())) return false;
        if (machine.kind().synthesis()) {
            return recipe.outputs().keySet().stream().filter(resource -> resource.kind() == Kind.ITEM || resource.kind() == Kind.FLUID)
                    .allMatch(resource -> knowledge == null ? machine.researchAllows(resource.id()) : knowledge.allowsSynthesis(resource.id()));
        }
        if (recipe.id().startsWith("rematter:automation/process/")) {
            if (!(machine.getLevel() instanceof ServerLevel level)) return false;
            var process = indexed(level).processes().get(recipe.id());
            return process != null && MachineRouting.supports(machine.kind(), process)
                    && (knowledge == null ? machine.progressAllows(process.requiresAdvancement()) && machine.allowsProcess(process)
                    : machine.processRestriction(process, knowledge::knowsProduct).isEmpty());
        }
        if (recipe.id().startsWith("rematter:automation/prepare/")) {
            if (!(machine.getLevel() instanceof ServerLevel level)) return false;
            var preparation = indexed(level).preparations().get(recipe.id());
            return preparation != null && machine.preparationPermits(preparation);
        }
        return true;
    }
    public static boolean supports(MachineKind kind,Recipe recipe) {
        return kind.id().equals(recipe.workerKind()) || kind==MachineKind.INDUSTRIAL_REACTOR&&recipe.workerKind().equals(MachineKind.REACTOR.id())
                || kind==MachineKind.INDUSTRIAL_PREPARATOR&&recipe.workerKind().equals(MachineKind.PREPARATOR.id())
                || kind==MachineKind.INDUSTRIAL_DECOMPOSER&&recipe.workerKind().equals(MachineKind.DECOMPOSER.id())
                || kind==MachineKind.INDUSTRIAL_SYNTHESIZER&&recipe.workerKind().equals(MachineKind.SYNTHESIZER.id());
    }
    /** Per-recipe hardware room for simultaneous network jobs, in addition to height and upgrades. */
    static int capacity(MachineBlockEntity machine,Recipe recipe,int requested) {
        if(requested<1)return 0;
        if(machine.kind()==MachineKind.INDUSTRIAL_PREPARATOR&&recipe.id().startsWith("rematter:automation/prepare/")){
            if(!(machine.getLevel() instanceof ServerLevel server))return 0;
            var preparation = indexed(server).preparations().get(recipe.id());
            return preparation != null && machine.preparationPermits(preparation)
                    ? Math.min(requested, IndustrialStructure.inspect(machine).performance().jobCapacity(preparation.steps())) : 0;
        }
        return requested;
    }
}
