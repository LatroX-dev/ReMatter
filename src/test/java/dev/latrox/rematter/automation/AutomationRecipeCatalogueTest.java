package dev.latrox.rematter.automation;

import dev.latrox.rematter.chemistry.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static dev.latrox.rematter.automation.AutomationPort.*;

class AutomationRecipeCatalogueTest {
    @Test void everyAllowedItemFluidAndProcessIsOfferedWithoutAnIronSpecialCase() {
        var registry=ShippedChemistry.standalone();
        assertFalse(registry.profiles().isEmpty());assertFalse(registry.fluidProfiles().isEmpty());
        var recipes=AutomationRecipeCatalogue.chemistry(registry,id->true,id->true);
        // A single index avoids searching the entire catalogue for each profile.
        var generated = new HashMap<String, Recipe>();
        var products = new HashMap<String, Set<Map<Resource, Long>>>();
        for (var recipe : recipes) {
            assertNull(generated.put(recipe.id(), recipe), recipe.id());
            products.computeIfAbsent(recipe.workerKind(), ignored -> new HashSet<>()).add(recipe.outputs());
        }
        var policy = registry.synthesisPolicy();
        for (var profile : registry.profiles()) {
            var item = Map.of(Resource.item(profile.itemId()), (long) profile.itemCount());
            var worker = policy.requirement(profile.itemId()).machine();
            assertEquals(policy.allowsItem(profile.itemId()),
                    products.getOrDefault(worker, Set.of()).contains(item), profile.itemId());
            var recipe = generated.get(AutomationRecipeCatalogue.id("decompose_item", profile.itemId()));
            assertNotNull(recipe, profile.itemId());
            assertEquals("decomposer", recipe.workerKind());
            assertEquals(item, recipe.inputs());
            assertEquals(AutomationRecipeCatalogue.matter(profile.matter()), recipe.outputs(), profile.itemId());
        }
        for (var profile : registry.fluidProfiles()) {
            var fluid = Map.of(Resource.fluid(profile.fluidId()), (long) profile.amount());
            assertEquals(policy.allowsFluid(profile.fluidId()),
                    products.getOrDefault("material_synthesizer", Set.of()).contains(fluid), profile.fluidId());
        }
        for (var process : registry.processes()) {
            var recipe = generated.get(AutomationRecipeCatalogue.id("process", process.id().toString()));
            assertNotNull(recipe, process.id()::toString);
            assertEquals(AutomationRecipeCatalogue.matter(process.inputs()),recipe.inputs());
            assertEquals(AutomationRecipeCatalogue.matter(process.outputs()),recipe.outputs());
            assertEquals(process.energy(),recipe.energy());assertEquals(process.ticks(),recipe.ticks());
        }
        assertTrue(recipes.stream().anyMatch(r->r.outputs().size()>1));
        assertTrue(recipes.stream().flatMap(r->r.outputs().keySet().stream()).anyMatch(r->r.phase().equals("gas")));
    }
    @Test void missingOptionalRegistrationsAreNotAdvertisedAsAirOrEmptyFluids() {
        var recipes=AutomationRecipeCatalogue.chemistry(ShippedChemistry.standalone(),id->false,id->false);
        assertFalse(recipes.isEmpty());
        assertTrue(recipes.stream().flatMap(r->r.inputs().keySet().stream()).allMatch(r->r.kind()==Kind.MATTER));
        assertTrue(recipes.stream().flatMap(r->r.outputs().keySet().stream()).allMatch(r->r.kind()==Kind.MATTER));
    }
    @Test void ordersCanOnlyTakeAndMakeDefinedSubstances() {
        var registry=ShippedChemistry.standalone();
        var matter=AutomationRecipeCatalogue.chemistry(registry,id->true,id->true).stream()
                .flatMap(r->java.util.stream.Stream.concat(r.inputs().keySet().stream(),r.outputs().keySet().stream()))
                .filter(r->r.kind()==Kind.MATTER).map(Resource::matterKey).distinct().toList();
        assertFalse(matter.isEmpty());
        assertTrue(matter.stream().allMatch(registry::isKnown));
        var undefined=new SubstanceKey(SubstanceId.parse("example:removed"),Phase.SOLID);
        var removed=ChemistryFixtures.copyOf(registry).addProfile(new MaterialProfile("example:sample",1,Map.of(undefined,1L),1,1,1));
        assertThrows(IllegalArgumentException.class,removed::build);
    }
    @Test void networksAreOfferedOnlyDefinedStock() {
        var registry=ShippedChemistry.standalone();
        var undefined=new SubstanceKey(SubstanceId.parse("example:removed"),Phase.SOLID);
        var unsupportedPhase=new SubstanceKey(BuiltinChemistry.IRON.id(),Phase.GAS);
        assertFalse(registry.isKnown(unsupportedPhase));
        var defined=Map.of(BuiltinChemistry.IRON,5L,BuiltinChemistry.OXYGEN,7L);
        assertSame(defined,DefinedMatter.offered(registry,defined));
        var mixed=new TreeMap<>(defined);mixed.put(undefined,3L);mixed.put(unsupportedPhase,2L);
        assertEquals(defined,DefinedMatter.offered(registry,mixed));
        assertEquals(Map.of(),DefinedMatter.offered(registry,Map.of(undefined,1L)));
    }
    @Test void revisionChangesWithCostTimingPhaseAndEveryByproduct() {
        var input=Map.of(Resource.item("test:feed"),1L);var output=Map.of(Resource.fluid("test:water"),1000L);
        var a=AutomationRecipeCatalogue.recipe("test:recipe","decomposer",input,output,100,20);
        assertNotEquals(a.revision(),AutomationRecipeCatalogue.recipe(a.id(),a.workerKind(),input,output,101,20).revision());
        assertNotEquals(a.revision(),AutomationRecipeCatalogue.recipe(a.id(),a.workerKind(),input,output,100,21).revision());
        var more=new TreeMap<>(output);more.put(Resource.matter(BuiltinChemistry.OXYGEN),5L);
        assertNotEquals(a.revision(),AutomationRecipeCatalogue.recipe(a.id(),a.workerKind(),input,more,100,20).revision());
        assertEquals(a,AutomationRecipeCatalogue.recipe(a.id(),a.workerKind(),new HashMap<>(input),new HashMap<>(output),100,20));
    }
}
