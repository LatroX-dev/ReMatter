package dev.latrox.rematter.content.industrial;

import dev.latrox.rematter.chemistry.*;
import dev.latrox.rematter.content.*;
import dev.latrox.rematter.data.ChemistryDocuments;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class IndustrialProcessTest {
    private static final Path DATA=Path.of("src/main/resources/data/rematter/rematter/process");
    @Test void allShippedProceduresRespectConservationAndMachineRouting()throws Exception{
        var registry=ShippedChemistry.standalone();int count=0;
        try(var paths=Files.list(DATA)){
            for(var path:paths.toList()){
                var id=SubstanceId.parse("rematter:"+path.getFileName().toString().replace(".json",""));
                var process=ChemistryDocuments.process(id,ShippedChemistry.read(path));
                if(process.type()==ProcessType.TRANSMUTATION){
                    assertTrue(process.minField()==4||process.minField()==8||process.minField()==12,id.toString());
                    assertEquals(1,process.outputs().size(),"Transmutation must have zero byproducts: "+id);
                    assertNotNull(process.product(),id.toString());
                    assertTrue(process.outputs().keySet().stream().anyMatch(key->key.id().equals(process.product())),id.toString());
                    assertEquals(MachineKind.TRANSMUTATION_REACTOR,MachineRouting.primary(process),id.toString());
                    assertFalse(MachineRouting.supports(MachineKind.REACTOR,process),id.toString());
                    assertFalse(MachineRouting.supports(MachineKind.INDUSTRIAL_REACTOR,process),id.toString());
                    assertTrue(MachineRouting.supports(MachineKind.TRANSMUTATION_REACTOR,process),id.toString());
                    assertEquals(List.of(MachineKind.TRANSMUTATION_REACTOR),MachineRouting.machines(process),id.toString());
                } else if(process.minField()>0){
                    assertEquals(registry.elementAmounts(process.inputs()),registry.elementAmounts(process.outputs()),id.toString());
                    assertTrue(process.minField()==4||process.minField()==8,id.toString());
                    assertNotNull(process.product(),id.toString());
                    assertTrue(process.outputs().keySet().stream().anyMatch(key->key.id().equals(process.product())),id.toString());
                    assertEquals(MachineKind.INDUSTRIAL_REACTOR,MachineRouting.primary(process),id.toString());
                    assertFalse(MachineRouting.supports(MachineKind.REACTOR,process),id.toString());
                    assertTrue(MachineRouting.supports(MachineKind.INDUSTRIAL_REACTOR,process),id.toString());
                    assertEquals(List.of(MachineKind.INDUSTRIAL_REACTOR),MachineRouting.machines(process),id.toString());
                    assertTrue(MatterAmounts.total(process.outputs())<=8*MatterAmounts.total(process.inputs()),id.toString());
                } else {
                    assertEquals(registry.elementAmounts(process.inputs()),registry.elementAmounts(process.outputs()),id.toString());
                    assertEquals(MachineKind.REACTOR,MachineRouting.primary(process),id.toString());
                    assertTrue(MachineRouting.supports(MachineKind.REACTOR,process),id.toString());
                    assertTrue(MachineRouting.supports(MachineKind.INDUSTRIAL_REACTOR,process),id.toString());
                    assertTrue(MatterAmounts.total(process.outputs())<=8*MatterAmounts.total(process.inputs()),id.toString());
                }
                count++;
            }
        }
        assertEquals(62,count);
    }
    @Test void referencePackEnablesStandaloneIndustrialAndChemistryProcesses(){
        var registry=ShippedChemistry.load(ShippedChemistry.MAIN_RESOURCES,Path.of("integrations/reforging/datapack"));
        var expectedIds=ShippedChemistry.standalone().processes().stream()
                .map(ProcessRecipe::id)
                .collect(java.util.stream.Collectors.toCollection(TreeSet::new));
        var actualIds=registry.processes().stream()
                .map(ProcessRecipe::id)
                .collect(java.util.stream.Collectors.toCollection(TreeSet::new));
        assertEquals(expectedIds,actualIds);
        assertTrue(registry.recipe(SubstanceId.parse("rematter:quartz_growth")).isPresent());
        assertTrue(registry.recipe(SubstanceId.parse("rematter:alumina_reduction")).isPresent());
        assertTrue(registry.recipe(SubstanceId.parse("rematter:clay_synthesis")).isPresent());
        assertTrue(registry.recipe(SubstanceId.parse("rematter:sulfuric_acid_synthesis")).isPresent());
        assertTrue(registry.recipe(SubstanceId.parse("rematter:emerald_growth")).isPresent());
        assertTrue(registry.recipe(SubstanceId.parse("rematter:transmute_astrion")).isPresent());
    }
    @Test void unavailableUsefulProductsAreFilteredWithoutDiscardingBalancedDefinitions(){
        var registry=ShippedChemistry.load(mod->mod.equals("minecraft")||mod.equals("rematter"),ShippedChemistry.MAIN_RESOURCES);
        assertTrue(registry.recipe(SubstanceId.parse("rematter:alumina_reduction")).isEmpty());
        assertTrue(registry.recipe(SubstanceId.parse("rematter:quartz_growth")).isPresent());
        assertTrue(registry.recipe(SubstanceId.parse("rematter:diamond_growth")).isPresent());
    }
    @Test void evenElementBalancedProcessesCannotExpandMoreThanEightfold(){
        var carbon=BuiltinChemistry.CARBON;
        var concentrated=new SubstanceDefinition(SubstanceId.parse("test:concentrate"),"substance.test.concentrate","",SubstanceKind.MIXTURE,new Composition(Map.of(carbon.id(),100L)),Set.of(Phase.SOLID));
        var recipe=new ProcessRecipe(SubstanceId.parse("test:oversized"),ProcessType.SEPARATION,Map.of(new SubstanceKey(concentrated.id(),Phase.SOLID),1L),Map.of(carbon,100L),100,20);
        assertThrows(IllegalArgumentException.class,()->ChemistryFixtures.copyOf(BuiltinChemistry.create()).addSubstance(concentrated).addProcess(recipe).build());
    }
}
