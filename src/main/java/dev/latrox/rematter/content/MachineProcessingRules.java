package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.MaterialProfile;
import dev.latrox.rematter.chemistry.MatterAmounts;
import dev.latrox.rematter.chemistry.MatterStore;
import dev.latrox.rematter.chemistry.ProcessRecipe;
import dev.latrox.rematter.chemistry.ProcessType;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.preparation.PreparationRecipe;
import dev.latrox.rematter.content.preparation.PreparationTier;
import dev.latrox.rematter.research.LearningPath;
import dev.latrox.rematter.research.ResearchData;
import dev.latrox.rematter.research.ResearchService;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerLevel;
import org.jspecify.annotations.Nullable;

/** Resolves process prerequisites, installed upgrades, capacity and energy costs against the current structure. */
final class MachineProcessingRules {
    private final MachineBlockEntity machine;

    MachineProcessingRules(MachineBlockEntity machine) {
        this.machine = machine;
    }

    boolean hasExtractionFocus() {
        return machine.kind() == MachineKind.DEEP_EXTRACTOR
                && machine.stack(MachineCellAccess.PRESSURE_SLOT).is(ModContent.EXTRACTION_FOCUS_UPGRADE.get());
    }

    boolean hasMassCompression() {
        return machine.kind() == MachineKind.PRIMAL_REACTOR
                && machine.stack(MachineCellAccess.MASS_COMPRESSION_SLOT).is(ModContent.MASS_COMPRESSION_UPGRADE.get());
    }

    boolean hasEnrichmentUpgrade() {
        return machine.kind() == MachineKind.DECOMPOSER
                && machine.stack(MachineCellAccess.PRESSURE_SLOT).is(ModContent.ENRICHMENT_UPGRADE.get())
                || machine.kind() == MachineKind.INDUSTRIAL_DECOMPOSER
                && machine.stack(MachineCellAccess.MASS_COMPRESSION_SLOT).is(ModContent.ENRICHMENT_UPGRADE.get());
    }

    int industrialField() {
        if (!IndustrialStructure.isIndustrial(machine.kind()) || machine.getLevel() == null) return 0;
        var formation = IndustrialStructure.inspect(machine);
        return formation.formed() ? formation.performance().field() : 0;
    }

    Optional<OreProcessing.Plan> resolveOreProcessing(ChemistryRegistry registry, MaterialProfile profile,
                                                      @Nullable MatterStore store) {
        return OreProcessing.resolve(registry, profile, machine.kind(), hasEnrichmentUpgrade(), industrialField(),
                machine.leachingMode(), store, machine::effectiveNetworkReserve);
    }

    int crystallizationTier() {
        if (!machine.kind().synthesis()) return 1;
        if (machine.kind() == MachineKind.INDUSTRIAL_SYNTHESIZER) return machine.industrialStructureReady() ? 2 : 1;
        return machine.stack(MachineCellAccess.PRESSURE_SLOT).is(ModContent.PRESSURE_MODULE.get())
                || machine.stack(2).is(ModContent.PRESSURE_MODULE.get()) ? 2 : 1;
    }

    int parallelCapacity() {
        if (!IndustrialStructure.isIndustrial(machine.kind())) return 1;
        var formation = IndustrialStructure.inspect(machine);
        if (!formation.formed()) return 1;
        var upgrade = machine.stack(MachineCellAccess.PARALLEL_SLOT);
        int installed = upgrade.is(ModContent.PARALLEL_UPGRADE.get()) ? Math.min(3, upgrade.getCount()) : 0;
        return Math.min(1 + installed, formation.laneRoom(machine.kind()));
    }

    boolean researchAllows(String material) {
        return machine.getLevel() instanceof ServerLevel server
                && ResearchService.allowsSynthesis(server, machine.networkOwner(), material);
    }

    boolean knownMaterial(String material) {
        return machine.getLevel() instanceof ServerLevel server && ResearchData.current().forItem(material)
                .map(f -> ResearchService.knownFamilies(server.getServer(), machine.networkOwner()).contains(f.id()))
                .orElse(false);
    }

    boolean canLearnMaterial(String material, LearningPath path) {
        return !(machine.getLevel() instanceof ServerLevel server)
                || ResearchService.canLearn(server, machine.networkOwner(), material, path);
    }

    void learnMaterial(String material, LearningPath path) {
        if (machine.getLevel() instanceof ServerLevel server) {
            ResearchService.learn(server, machine.networkOwner(), material, path);
        }
    }

    void learnProcess(Map<SubstanceKey, Long> inputs, Map<SubstanceKey, Long> outputs) {
        if (machine.getLevel() instanceof ServerLevel server) {
            ResearchService.learnProcess(server.getServer(), machine.networkOwner(), inputs, outputs);
        }
    }

    boolean progressAllows(String advancement) {
        return machine.getLevel() instanceof ServerLevel server
                && MachineProgression.allows(server, machine.networkOwner(), advancement);
    }

    boolean allowsProcess(ProcessRecipe recipe) {
        return processRestriction(recipe).isEmpty();
    }

    String processRestriction(ProcessRecipe recipe) {
        if (recipe.minField() == 0) return machine.hasCatalyst(recipe.catalyst()) ? "" : "requires_catalyst";
        return processRestriction(recipe, product -> machine.getLevel() instanceof ServerLevel server &&
                ResearchService.knowsProduct(server, machine.networkOwner(), product));
    }

    String processRestriction(ProcessRecipe recipe,
                              Predicate<SubstanceId> knownProduct) {
        if (recipe.minField() == 0) return machine.hasCatalyst(recipe.catalyst()) ? "" : "requires_catalyst";
        boolean reactorMatch = recipe.type() == ProcessType.TRANSMUTATION
                ? machine.kind() == MachineKind.TRANSMUTATION_REACTOR
                : machine.kind() == MachineKind.INDUSTRIAL_REACTOR;
        if (!reactorMatch || !machine.industrialStructureReady()) return "requires_field";
        var hardware = IndustrialStructure.inspect(machine).performance();
        if (hardware.field() < recipe.minField()) return "requires_field";
        if (!machine.hasCatalyst(recipe.catalyst())) return "requires_catalyst";
        if (recipe.requiresKnownOutputs() && !knownProduct.test(recipe.product())) return "requires_research";
        return "";
    }

    boolean preparationPermits(PreparationRecipe recipe) {
        if (!PreparationTier.permits(machine.kind(), recipe.minimumTier(), recipe.process(), recipe.minPrecision())) return false;
        if (!IndustrialStructure.isIndustrial(machine.kind())) return true;
        var formation = IndustrialStructure.inspect(machine);
        return formation.formed() && formation.performance().precision() >= recipe.minPrecision()
                && formation.performance().jobCapacity(recipe.steps()) > 0;
    }

    int capacityForInputs(Map<SubstanceKey, Long> inputs, int requested) {
        if (machine.kind() != MachineKind.INDUSTRIAL_REACTOR && machine.kind() != MachineKind.TRANSMUTATION_REACTOR) return requested;
        long per = MatterAmounts.total(inputs);
        if (per == 0) return requested;
        return (int) Math.min(requested, IndustrialStructure.inspect(machine).performance().processRoom() / per);
    }

    int speed() {
        if (PreparationTier.manual(machine.kind())) return 1;
        int base = hasExtractionFocus() ? 2 : IndustrialStructure.usesReactorModules(machine.kind()) ? 2 : PreparationTier.speed(machine.kind());
        if (IndustrialStructure.isIndustrial(machine.kind())) {
            var formation = IndustrialStructure.inspect(machine);
            if (formation.formed()) base = formation.baseWorkRate(machine.kind());
        }
        return MachineEnergyPolicy.speed(base, machine.speedUpgradeCount());
    }

    long cost(long base) {
        return MachineEnergyPolicy.combined(base, machine.speedUpgradeCount(), machine.efficiencyUpgradeCount());
    }

    int effectiveSavingPercent() {
        long actual = cost(1_000_000L);
        return actual >= 1_000_000L ? 0 : (int) ((1_000_000L - actual) * 100L / 1_000_000L);
    }
}
