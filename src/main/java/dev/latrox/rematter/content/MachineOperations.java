package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.MaterialProfile;
import dev.latrox.rematter.chemistry.MatterStore;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.preparation.PreparationInput;
import dev.latrox.rematter.content.preparation.PreparationRecipe;
import dev.latrox.rematter.content.preparation.PreparationRecipes;
import dev.latrox.rematter.content.preparation.PreparationTier;
import dev.latrox.rematter.content.preparation.PreparationWork;
import dev.latrox.rematter.content.preparation.PreparationInventoryPlan;
import dev.latrox.rematter.content.preparation.AssayPlan;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.TreeMap;
import dev.latrox.rematter.chemistry.Phase;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.item.crafting.SmeltingRecipe;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import org.jspecify.annotations.Nullable;

/** Builds the next batch from a machine's inputs or selection. Nothing here consumes or reserves resources. */
public final class MachineOperations {
    static final int ANALYSIS_ENERGY = 500;
    static final int ANALYSIS_TICKS = 40;
    public static final long SMELTING_BASE_ENERGY = 1_600L;
    public static final int SMELTING_BASE_TICKS = 100;

    public static int smeltingTicks(int rawCookingTime) {
        long half = (Math.max(1L, rawCookingTime) + 1L) / 2L;
        return (int) Math.max(20L, Math.min(PreparationWork.MAX_TICKS, half));
    }

    public static int smeltingTicks(SmeltingRecipe recipe) {
        return smeltingTicks(recipe.cookingTime());
    }

    public static long smeltingBaseEnergy(SmeltingRecipe recipe) {
        int ticks = smeltingTicks(recipe);
        long scaled = Math.round(SMELTING_BASE_ENERGY * (ticks / (double) SMELTING_BASE_TICKS));
        return Math.max(100L, Math.min(PreparationWork.MAX_ENERGY, scaled));
    }

    /** Shared pure base FE calculation per machine kind for environmental sources (before upgrades / focus). */
    public static long environmentBaseEnergy(MachineKind kind, dev.latrox.rematter.chemistry.EnvironmentSource source) {
        return kind == MachineKind.ATMOSPHERIC_COLLECTOR ? Math.max(1L, source.energy() / 2L) : source.energy();
    }

    /** Shared pure base duration calculation per machine kind for environmental sources (min 20 ticks for collector). */
    public static int environmentBaseTicks(MachineKind kind, dev.latrox.rematter.chemistry.EnvironmentSource source) {
        return kind == MachineKind.ATMOSPHERIC_COLLECTOR ? Math.max(20, source.ticks() / 2) : source.ticks();
    }

    /** One complete batch: matter moved through storage plus a deferred physical commit. */
    record Operation(String signature, Map<SubstanceKey, Long> inputs, Map<SubstanceKey, Long> outputs,
                     long cost, int ticks, BooleanSupplier ready, Runnable finish, ItemStack visualResult,
                     dev.latrox.rematter.chemistry.@Nullable EnvironmentSource environmentSource) {
        Operation(String signature, Map<SubstanceKey, Long> inputs, Map<SubstanceKey, Long> outputs,
                  long cost, int ticks, BooleanSupplier ready, Runnable finish) {
            this(signature, inputs, outputs, cost, ticks, ready, finish, ItemStack.EMPTY, null);
        }
        Operation(String signature, Map<SubstanceKey, Long> inputs, Map<SubstanceKey, Long> outputs,
                  long cost, int ticks, BooleanSupplier ready, Runnable finish, ItemStack visualResult) {
            this(signature, inputs, outputs, cost, ticks, ready, finish, visualResult, null);
        }
        boolean canFinish() { return ready.getAsBoolean(); }
    }

    private final MachineBlockEntity machine;
    private final MachineReadiness readiness = new MachineReadiness();
    private @Nullable PreparationRecipe lastPreparationRecipe;
    private String lastSmeltingSignature = "";
    private final RecipeManager.CachedCheck<SingleRecipeInput, SmeltingRecipe> smeltingCheck = RecipeManager.createCheck(RecipeType.SMELTING);
    private @Nullable Object cachedSmeltRecipeMap;
    private @Nullable ChemistryRegistry cachedSmeltChemistry;
    private boolean cachedSmeltValid;
    private ItemStack cachedSmeltPrimary = ItemStack.EMPTY;
    private @Nullable RecipeHolder<SmeltingRecipe> cachedSmeltResult;
    private ItemStack cachedSmeltOutput = ItemStack.EMPTY;
    private @Nullable Object cachedPrepRecipeMap;
    private @Nullable ChemistryRegistry cachedPrepChemistry;
    private boolean cachedPrepValid;
    private boolean cachedPrepAssay;
    private boolean cachedPrepRoles;
    private String cachedPrepHardware = "";
    private ItemStack cachedPrepPrimary = ItemStack.EMPTY;
    private ItemStack cachedPrepSecondary = ItemStack.EMPTY;
    private ItemStack cachedPrepTertiary = ItemStack.EMPTY;
    private @Nullable RecipeHolder<PreparationRecipe> cachedPrepResult;
    private @Nullable Object cachedEligibleCatalogue;
    private String cachedEligibleHardware = "";
    private java.util.List<PreparationRecipes.Entry> cachedEligibleEntries = java.util.List.of();
    private @Nullable PreparationRecipe cachedPlanRecipe;
    private @Nullable ChemistryRegistry cachedPlanChemistry;
    private int cachedPlanMaxStack;
    private ItemStack cachedPlanSlot0 = ItemStack.EMPTY;
    private ItemStack cachedPlanSlot1 = ItemStack.EMPTY;
    private ItemStack cachedPlanSlot3 = ItemStack.EMPTY;
    private ItemStack cachedPlanSlot4 = ItemStack.EMPTY;
    private java.util.Optional<PreparationInventoryPlan> cachedPlanResult = java.util.Optional.empty();
    private String restriction="";

    MachineOperations(MachineBlockEntity machine) { this.machine = machine; }

    static String itemId(ItemStack stack) { return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(); }

    /** The single material-profile lookup for a sample or decomposition input. */
    static @Nullable MaterialProfile profile(ChemistryRegistry registry, ItemStack stack) {
        return stack.isEmpty() ? null : registry.profile(itemId(stack)).orElse(null);
    }

    void forgetPreparationRecipe() {
        lastPreparationRecipe = null;
        lastSmeltingSignature = "";
        cachedSmeltValid = false;
        cachedSmeltRecipeMap = null;
        cachedSmeltChemistry = null;
        cachedSmeltPrimary = ItemStack.EMPTY;
        cachedSmeltResult = null;
        cachedSmeltOutput = ItemStack.EMPTY;
        cachedPrepValid = false;
        cachedPrepResult = null;
        cachedPrepRecipeMap = null;
        cachedPrepChemistry = null;
        cachedPrepPrimary = ItemStack.EMPTY;
        cachedPrepSecondary = ItemStack.EMPTY;
        cachedPrepTertiary = ItemStack.EMPTY;
        cachedEligibleCatalogue = null;
        cachedEligibleHardware = "";
        cachedEligibleEntries = java.util.List.of();
        cachedPlanRecipe = null;
        cachedPlanChemistry = null;
        cachedPlanSlot0 = ItemStack.EMPTY;
        cachedPlanSlot1 = ItemStack.EMPTY;
        cachedPlanSlot3 = ItemStack.EMPTY;
        cachedPlanSlot4 = ItemStack.EMPTY;
        cachedPlanResult = java.util.Optional.empty();
    }

    private java.util.Optional<PreparationInventoryPlan> simulatedPreparationPlan(PreparationRecipe recipe, ChemistryRegistry registry) {
        int maxStack = machine.getMaxStackSize();
        ItemStack s0 = machine.stack(0), s1 = machine.stack(1), s3 = machine.stack(3), s4 = machine.stack(4);
        if (cachedPlanRecipe == recipe && cachedPlanChemistry == registry && cachedPlanMaxStack == maxStack
                && ItemStack.matches(s0, cachedPlanSlot0)
                && ItemStack.matches(s1, cachedPlanSlot1)
                && ItemStack.matches(s3, cachedPlanSlot3)
                && ItemStack.matches(s4, cachedPlanSlot4)) {
            return cachedPlanResult;
        }
        var plan = PreparationInventoryPlan.simulate(recipe, machine::stack, maxStack, registry);
        cachedPlanRecipe = recipe;
        cachedPlanChemistry = registry;
        cachedPlanMaxStack = maxStack;
        cachedPlanSlot0 = s0.copy();
        cachedPlanSlot1 = s1.copy();
        cachedPlanSlot3 = s3.copy();
        cachedPlanSlot4 = s4.copy();
        cachedPlanResult = plan;
        return plan;
    }
    boolean mixingPreparation() { return lastPreparationRecipe != null && !lastPreparationRecipe.singleInput(); }

    @Nullable Operation operation(ChemistryRegistry registry) {
        return operation(registry,true);
    }
    /** A read-only plan may describe a locked selection; only operation() authorizes execution. */
    @Nullable Operation previewOperation(ChemistryRegistry registry) { return operation(registry,false); }
    private @Nullable Operation operation(ChemistryRegistry registry,boolean enforceAccess) {
        restriction="";
        MachineKind kind = machine.kind();
        if (PreparationTier.isPreparation(kind)) return machine.assayMode()?assay(registry):preparation(registry,enforceAccess);
        if (kind == MachineKind.ANALYZER || kind.decomposition()) return sample(registry, kind);
        var choice = machine.selectedChoice();
        if (choice == null) return null;
        if (kind.synthesis()) return synthesis(registry, choice,enforceAccess);
        if (MachineRouting.environmentSources(kind)) {
            var source=registry.environmentSource(SubstanceId.parse(choice.id())).orElse(null);
            if(source!=null){
                if(!MachineRouting.supportsSource(kind,source))return null;
                long baseEnergy = environmentBaseEnergy(kind, source);
                if (kind == MachineKind.DEEP_EXTRACTOR && machine.hasExtractionFocus()) {
                    baseEnergy = Math.max(1L, baseEnergy / 2L);
                }
                int baseTicks = environmentBaseTicks(kind, source);
                return new Operation(choice.id(),Map.of(),source.outputs(),machine.cost(baseEnergy),baseTicks,
                        () -> machine.matchesEnvironment(source),
                        () -> {
                            if (source.deepExtraction()) {
                                machine.awardOwnerGuidance(dev.latrox.rematter.guide.GuidanceEvent.DEEP_EXTRACTION);
                            }
                        }, ItemStack.EMPTY, source);
            }
        }
        var recipe = registry.recipe(SubstanceId.parse(choice.id())).orElse(null);
        if (recipe == null || !MachineRouting.supports(kind,recipe)) return null;
        if(enforceAccess) {
            String blockReason = machine.processRestriction(recipe);
            if (!blockReason.isEmpty()) { restriction = blockReason; return null; }
        }
        if(enforceAccess&&!machine.progressAllows(recipe.requiresAdvancement())) { restriction="requires_advancement";return null; }
        return new Operation(choice.id(), recipe.inputs(), recipe.outputs(), machine.cost(recipe.energy()), recipe.ticks(),
                () -> machine.progressAllows(recipe.requiresAdvancement())&&machine.allowsProcess(recipe), () -> {
                    machine.learnProcess(recipe.inputs(),recipe.outputs());
                    if (!recipe.catalyst().isEmpty()) {
                        machine.awardOwnerGuidance(dev.latrox.rematter.guide.GuidanceEvent.CATALYZED_CHEMISTRY);
                    }
                    if (recipe.type() == dev.latrox.rematter.chemistry.ProcessType.TRANSMUTATION) {
                        machine.awardOwnerGuidance(dev.latrox.rematter.guide.GuidanceEvent.TRANSMUTATION);
                    }
                });
    }

    private boolean preparationRolesReady() { return !machine.recoverySlot(3)&&!machine.recoverySlot(4); }

    boolean preparationCatalogueValid() {
        return machine.getLevel() instanceof ServerLevel server && PreparationRecipes.serverCatalogue(server).valid();
    }

    private @Nullable Operation preparation(ChemistryRegistry registry,boolean enforceAccess) {
        if (!preparationCatalogueValid()) return null;
        var holder=preparationRecipe(registry);
        if(holder==null) {
            if (machine.kind() == MachineKind.SINTER_FURNACE) {
                return smelting(registry, enforceAccess);
            }
            return null;
        }
        var recipe=holder.value();var result=recipe.result();
        String recipeId = holder.id().identifier().toString();
        if (enforceAccess && (recipe != lastPreparationRecipe || !lastSmeltingSignature.isEmpty())) {
            if (!machine.work().job.startsWith(recipeId + ":")) {
                machine.resetProgress();
            }
            lastPreparationRecipe = recipe;
            lastSmeltingSignature = "";
        }
        return new Operation(recipeId,Map.of(),Map.of(),preparationCost(recipe),recipe.ticks(),
                ()->machine.preparationPermits(recipe)&&preparationRolesReady()
                        &&simulatedPreparationPlan(recipe,dev.latrox.rematter.ReMatter.chemistry()).isPresent(),
                ()->{
                    if(!machine.preparationPermits(recipe)||!preparationRolesReady())throw new IllegalStateException("Preparation access changed during batch commit");
                    var plan=PreparationInventoryPlan.simulate(recipe,machine::stack,machine.getMaxStackSize(),dev.latrox.rematter.ReMatter.chemistry()).orElseThrow(()->new IllegalStateException("Preparation slots changed during batch commit"));
                    if(!plan.commit(machine::stack,machine::putStack))throw new IllegalStateException("Preparation inventory changed during batch commit");
                    machine.addRecoveryOutputs(plan.recoveryMask());
                    cachedPlanRecipe = null;
                    cachedPlanChemistry = null;
                },result);
    }

    private @Nullable Operation smelting(ChemistryRegistry registry, boolean enforceAccess) {
        if (!preparationRolesReady() || !machine.stack(3).isEmpty() || !machine.stack(4).isEmpty()) return null;
        var holder = smeltingRecipe(registry);
        if (holder == null) return null;
        ItemStack primary = machine.stack(0);
        if (primary.isEmpty()) return null;
        ItemStack expectedInput = primary.copyWithCount(1);
        ItemStack result = smeltingOutput(holder);
        if (result.isEmpty()) return null;
        var recipe = holder.value();
        String sig = "smelting:" + holder.id().identifier() + ":" + itemId(primary);
        if (enforceAccess && (!sig.equals(lastSmeltingSignature) || lastPreparationRecipe != null)) {
            if (!machine.work().job.startsWith(sig + ":")) {
                machine.resetProgress();
            }
            lastPreparationRecipe = null;
            lastSmeltingSignature = sig;
        }
        return new Operation(sig, Map.of(), Map.of(), smeltingCost(recipe), smeltingTicks(recipe),
                () -> machine.kind() == MachineKind.SINTER_FURNACE
                        && !machine.assayMode()
                        && preparationRolesReady()
                        && machine.stack(3).isEmpty()
                        && machine.stack(4).isEmpty()
                        && !machine.stack(0).isEmpty()
                        && ItemStack.isSameItemSameComponents(machine.stack(0), expectedInput)
                        && fitsOutput(result),
                () -> {
                    if (machine.kind() != MachineKind.SINTER_FURNACE
                            || machine.assayMode()
                            || !preparationRolesReady()
                            || !machine.stack(3).isEmpty()
                            || !machine.stack(4).isEmpty()
                            || machine.stack(0).isEmpty()
                            || !ItemStack.isSameItemSameComponents(machine.stack(0), expectedInput)
                            || !fitsOutput(result)) {
                        throw new IllegalStateException("Smelting inputs or destination changed during batch commit");
                    }
                    machine.stack(0).shrink(1);
                    putOutput(result);
                },
                result);
    }

    private @Nullable Operation assay(ChemistryRegistry registry) {
        lastPreparationRecipe=null;
        if(machine.kind()!=MachineKind.INDUSTRIAL_PREPARATOR||!preparationRolesReady())return null;
        var input=machine.stack(0);if(input.isEmpty())return null;
        var plan=AssayPlan.create(registry,input,machine.knownMaterial(itemId(input))).orElse(null);if(plan==null)return null;
        if (!machine.canLearnMaterial(plan.itemId(), dev.latrox.rematter.research.LearningPath.ASSAY)) {
            restriction = "research_limit_reached";
            return null;
        }
        var result=plan.sample();
        return new Operation("rematter:assay/"+plan.itemId().replace(':','/')+":"+plan.energy(),Map.of(),Map.of(),machine.cost(plan.energy()),plan.ticks(),
                ()->machine.assayMode()&&preparationRolesReady()&&machine.stack(3).isEmpty()&&machine.stack(4).isEmpty()
                        &&plan.matches(machine.stack(0))&&fitsOutput(result)
                        &&machine.canLearnMaterial(plan.itemId(), dev.latrox.rematter.research.LearningPath.ASSAY),
                ()->{
                    if(!machine.assayMode()||!preparationRolesReady()||!machine.stack(3).isEmpty()||!machine.stack(4).isEmpty()||!plan.matches(machine.stack(0))||!fitsOutput(result))
                        throw new IllegalStateException("Assay inputs or destination changed during batch commit");
                    machine.stack(0).shrink(1);putOutput(result);
                    machine.learnMaterial(plan.itemId(),dev.latrox.rematter.research.LearningPath.ASSAY);
                },result);
    }

    private @Nullable Operation sample(ChemistryRegistry registry, MachineKind kind) {
        ItemStack input = machine.stack(0);
        boolean analyze = kind == MachineKind.ANALYZER;
        var salvage = analyze
                ? (PassiveItemComponents.hasOnlyPassiveComponents(input, registry)
                        ? java.util.Optional.ofNullable(profile(registry, input))
                                .map(p -> new ToolSalvage.Plan(p, p.matter(), 0, 0)).orElse(null)
                        : null)
                : ToolSalvage.plan(registry, input).orElse(null);
        if (salvage != null) {
            var profile = salvage.profile();
            if (analyze && !machine.canLearnMaterial(profile.itemId(), dev.latrox.rematter.research.LearningPath.ANALYSIS)) {
                restriction = "research_limit_reached";
                return null;
            }
            int requiredItems = analyze ? 1 : profile.itemCount();
            if (input.getCount() < requiredItems) return null;
            ItemStack expectedStack = input.copyWithCount(1);
            String sig = MachineSnapshot.ITEM_SOURCE + itemId(input) + ":" + requiredItems
                    + (salvage.damaged() ? "@" + salvage.damage() : "");
            Map<SubstanceKey, Long> inputs = Map.of();
            Map<SubstanceKey, Long> outputs = analyze ? Map.of() : salvage.matter();
            long baseEnergy = analyze ? Math.multiplyExact(2, profile.decompositionEnergy()) : profile.decompositionEnergy();
            if (kind.decomposition() && !salvage.damaged()) {
                var network = machine.matterNetwork(false);
                var store = network.ready() ? machine.activeNetworkInventory(network) : null;
                var orePlan = machine.resolveOreProcessing(registry, profile, store).orElse(null);
                if (orePlan != null) {
                    if (!orePlan.restriction().isEmpty()) {
                        restriction = orePlan.restriction();
                        return null;
                    }
                    inputs = orePlan.inputs();
                    outputs = orePlan.outputs();
                    baseEnergy = orePlan.energy();
                    if (orePlan.tier() != OreProcessing.Tier.BASE) {
                        sig = sig + ":ore=" + orePlan.tier().id();
                    }
                }
            }
            final boolean enrichedOre = !analyze && sig.contains(":ore=");
            return new Operation(sig, inputs, outputs,
                    machine.cost(baseEnergy),
                    analyze ? Math.multiplyExact(4, profile.ticks()) : profile.ticks(),
                    () -> machine.stack(0).getCount() >= requiredItems
                            && ItemStack.isSameItemSameComponents(machine.stack(0), expectedStack)
                            && (!analyze || machine.canLearnMaterial(profile.itemId(), dev.latrox.rematter.research.LearningPath.ANALYSIS)),
                    () -> {
                        if (analyze) {
                            machine.completeAnalysis(profile);
                            machine.learnMaterial(profile.itemId(), dev.latrox.rematter.research.LearningPath.ANALYSIS);
                        } else {
                            machine.stack(0).shrink(requiredItems);
                            if (!salvage.damaged()) {
                                machine.learnMaterial(profile.itemId(), dev.latrox.rematter.research.LearningPath.DECOMPOSITION);
                            }
                            if (enrichedOre) {
                                machine.awardOwnerGuidance(dev.latrox.rematter.guide.GuidanceEvent.ORE_ENRICHMENT);
                            }
                        }
                    },
                    analyze ? input : ItemStack.EMPTY);
        }
        if (!kind.decomposition()) return null;
        var fluids = machine.fluids();
        FluidResource fluid = fluids.getResource(0);
        var conversion = registry.fluidProfile(BuiltInRegistries.FLUID.getKey(fluid.getFluid()).toString()).orElse(null);
        if (conversion == null || !fluid.isComponentsPatchEmpty() || fluids.getAmountAsLong(0) < conversion.amount()) return null;
        return new Operation(MachineChoices.fluidChoiceId(conversion.fluidId()), Map.of(), conversion.matter(),
                machine.cost(conversion.decompositionEnergy()), conversion.ticks(),
                () -> fluids.getResource(0).equals(fluid) && fluids.getAmountAsLong(0) >= conversion.amount(),
                () -> {fluids.set(0,fluid,(int)fluids.getAmountAsLong(0)-conversion.amount());machine.learnMaterial(conversion.fluidId(),dev.latrox.rematter.research.LearningPath.DECOMPOSITION);});
    }

    private @Nullable Operation synthesis(ChemistryRegistry registry, MachineChoices.Choice choice,boolean enforceAccess) {
        String target=choice.id().startsWith(MachineChoices.FLUID_PREFIX)?choice.id().substring(MachineChoices.FLUID_PREFIX.length()):choice.id();
        var requirement=registry.synthesisPolicy().requirement(target);
        if(!registry.synthesisPolicy().allowsMachine(target,machine.kind().id()))return null;
        if(enforceAccess&&!machine.researchAllows(target)){restriction="requires_research";return null;}
        if(enforceAccess&&machine.crystallizationTier()<requirement.tier()) {restriction="requires_pressure";return null;}
        if(enforceAccess&&!machine.progressAllows(requirement.advancement())) {restriction="requires_advancement";return null;}
        var conversion = choice.id().startsWith(MachineChoices.FLUID_PREFIX)
                ? registry.fluidProfile(choice.id().substring(MachineChoices.FLUID_PREFIX.length())).orElse(null) : null;
        if (conversion != null) {
            if (!registry.synthesisPolicy().allowsFluid(conversion.fluidId())) return null;
            var fluids = machine.fluids();
            var resource = FluidResource.of(BuiltInRegistries.FLUID.getValue(Identifier.parse(conversion.fluidId())));
            return new Operation(choice.id(), conversion.matter(), Map.of(),
                    machine.cost(conversion.synthesisEnergy()), conversion.ticks(),
                    () -> machine.researchAllows(target)&&(fluids.getResource(0).isEmpty() || fluids.getResource(0).equals(resource))
                            && fluids.getAmountAsLong(0) <= MachineBlockEntity.TANK_CAPACITY - conversion.amount(),
                    () -> fluids.set(0, resource, (int) fluids.getAmountAsLong(0) + conversion.amount()));
        }
        if (!registry.synthesisPolicy().allowsItem(choice.id())) return null;
        var profile = registry.profile(choice.id()).orElse(null);
        Identifier outputId = Identifier.parse(choice.id());
        if (!BuiltInRegistries.ITEM.containsKey(outputId)) return null;
        Item output = BuiltInRegistries.ITEM.getValue(outputId);
        if (profile == null || output == null) return null;
        var result = new ItemStack(output, profile.itemCount());
        return new Operation(choice.id() + ":" + profile.itemCount(), profile.synthesisMatter(), Map.of(), machine.cost(profile.synthesisEnergy()),
                profile.ticks(), () -> machine.researchAllows(target)&&fitsOutput(result), () -> putOutput(result), result);
    }

    String readiness(boolean needsStorage, @Nullable MatterStore store, Operation operation) {
        return readiness(needsStorage, store, operation, operation.cost());
    }

    String readiness(boolean needsStorage, @Nullable MatterStore store, Operation operation, long requiredEnergy) {
        long energy = machine.availableWorkEnergy();
        boolean canFinish = operation.canFinish();
        if (operation.environmentSource() != null && !canFinish) {
            return operation.environmentSource().deepExtraction() ? "requires_probe_target" : "requires_open_air";
        }
        if (PreparationTier.isPreparation(machine.kind())) {
            if(!preparationRolesReady())return "output_blocked";
            ItemStack primary = machine.stack(0), secondary = machine.stack(3), tertiary = machine.stack(4);
            var reg = dev.latrox.rematter.ReMatter.chemistry();
            return PreparationWork.readiness(!primary.isEmpty(), !secondary.isEmpty(), mixingPreparation(),
                    PassiveItemComponents.isEmptyOrPassive(primary, reg)
                            && PassiveItemComponents.isEmptyOrPassive(secondary, reg)
                            && PassiveItemComponents.isEmptyOrPassive(tertiary, reg),
                    true, canFinish, energy, requiredEnergy);
        }
        String status = readiness.checkRepeated(needsStorage, store, operation.inputs(), storedOutputs(operation), canFinish, energy, requiredEnergy);
        if (status.equals("ready") && needsStorage && machine.violatesNetworkReserve(store, operation.inputs())) {
            return "network_reserve";
        }
        return status;
    }

    String inputStatus(ChemistryRegistry registry) {
        if(!restriction.isEmpty())return restriction;
        MachineKind kind = machine.kind();
        if (PreparationTier.isPreparation(kind)) {
            if(!preparationRolesReady())return "output_blocked";
            if(machine.assayMode()){
                var input=machine.stack(0);
                if(input.isEmpty())return "insert_sample";
                if(!PassiveItemComponents.hasOnlyPassiveComponents(input,registry))return "unsupported_components";
                return profile(registry,input)==null?"unsupported_input":"output_blocked";
            }
            return preparationInputStatus(kind, registry);
        }
        if (machine.supportsBatchControl()) return "choose_process";
        ItemStack input = machine.stack(0);
        if (!input.isEmpty()) {
            if (kind.decomposition()) {
                if (!ToolSalvage.hasOnlyAllowedDamage(registry, input)) return "unsupported_components";
                var profile = profile(registry, input);
                if (profile == null) return "unsupported_input";
                if (ToolSalvage.plan(registry, profile, input).isEmpty()) return "unsupported_components";
                if (input.getCount() < profile.itemCount()) return "input_batch";
            } else {
                if (!PassiveItemComponents.hasOnlyPassiveComponents(input, registry)) return "unsupported_components";
                var profile = profile(registry, input);
                if (profile == null) return "unsupported_input";
            }
        }
        var fluids = machine.fluids();
        if (kind.decomposition() && !fluids.getResource(0).isEmpty()) {
            var fluid = fluids.getResource(0);
            if (!fluid.isComponentsPatchEmpty()) return "unsupported_components";
            var profile = registry.fluidProfile(BuiltInRegistries.FLUID.getKey(fluid.getFluid()).toString()).orElse(null);
            return profile == null ? "unsupported_input" : "input_batch";
        }
        return kind == MachineKind.ANALYZER ? "insert_sample" : "input";
    }

    private String preparationInputStatus(MachineKind kind, ChemistryRegistry registry) {
        ItemStack primary = machine.stack(0), secondary = machine.stack(3), tertiary = machine.stack(4);
        if (primary.isEmpty()) return "input";
        if (!PassiveItemComponents.isEmptyOrPassive(primary, registry)
                || !PassiveItemComponents.isEmptyOrPassive(secondary, registry)
                || !PassiveItemComponents.isEmptyOrPassive(tertiary, registry))
            return "unsupported_components";
        if (!(machine.getLevel() instanceof ServerLevel server)) return "unsupported_input";
        var catalogue = PreparationRecipes.serverCatalogue(server);
        if (!catalogue.valid()) return "preparation_catalogue_invalid";
        var candidates = catalogue.entries().stream().filter(e -> e.recipe().acceptsPrimary(primary, registry)).toList();
        if (candidates.isEmpty()) {
            if (kind == MachineKind.SINTER_FURNACE && smeltingRecipe(registry) != null) {
                if (!secondary.isEmpty()) return "secondary_slot_occupied";
                if (!tertiary.isEmpty()) return "tertiary_slot_occupied";
            }
            return "unsupported_input";
        }
        var eligible = candidates.stream().filter(e -> PreparationTier.permits(kind, e.minimumTier(), e.process())).toList();
        if (eligible.isEmpty()) {
            if (kind == MachineKind.SINTER_FURNACE && smeltingRecipe(registry) != null) {
                if (!secondary.isEmpty()) return "secondary_slot_occupied";
                if (!tertiary.isEmpty()) return "tertiary_slot_occupied";
            }
            String process = kind == MachineKind.SINTER_FURNACE ? PreparationRecipe.SINTERING : PreparationRecipe.PREPARATION;
            return candidates.stream().anyMatch(e -> e.process().equals(process)) ? "preparation_tier" : "preparation_process";
        }
        var capable=eligible.stream().filter(e->machine.preparationPermits(e.recipe())).toList();
        if(capable.isEmpty())return "requires_precision";
        eligible=capable;
        if (eligible.stream().allMatch(e -> e.recipe().secondary().isEmpty()) && !secondary.isEmpty()) return "secondary_slot_occupied";
        if (eligible.stream().allMatch(e -> e.recipe().tertiary().isEmpty()) && !tertiary.isEmpty()) return "tertiary_slot_occupied";
        if (secondary.isEmpty() && eligible.stream().allMatch(e -> e.recipe().secondary().isPresent())) return "secondary_input";
        if (tertiary.isEmpty() && eligible.stream().allMatch(e -> e.recipe().tertiary().isPresent())) return "tertiary_input";
        boolean rightTypes = eligible.stream().anyMatch(e -> (e.recipe().secondary().isEmpty() ? secondary.isEmpty() : e.recipe().acceptsSecondary(secondary, registry))
                && (e.recipe().tertiary().isEmpty() ? tertiary.isEmpty() : e.recipe().acceptsTertiary(tertiary, registry)));
        return rightTypes ? "input_batch" : "unsupported_input";
    }

    /** Recipe-side slot acceptance for inputs; slot roles are checked by the machine. */
    boolean acceptsInput(int index, ItemStack stack, ChemistryRegistry registry) {
        if (!(machine.getLevel() instanceof ServerLevel server)) return false;
        if(PreparationTier.isPreparation(machine.kind())){
            if(!preparationRolesReady()||machine.recoverySlot(index))return false;
            if(machine.assayMode())return index==0&&PassiveItemComponents.hasOnlyPassiveComponents(stack,registry)&&profile(registry,stack)!=null;
            var catalogue = PreparationRecipes.serverCatalogue(server);
            if (!catalogue.valid()) return false;
            String hw = IndustrialStructure.isIndustrial(machine.kind())
                    ? IndustrialStructure.inspect(machine).layoutFingerprint() : "";
            if (cachedEligibleCatalogue != catalogue || !cachedEligibleHardware.equals(hw)) {
                cachedEligibleCatalogue = catalogue;
                cachedEligibleHardware = hw;
                cachedEligibleEntries = catalogue.entries().stream()
                        .filter(entry -> machine.preparationPermits(entry.recipe())).toList();
            }
            if (MachineInputPolicy.accepts(machine.kind(),index,stack,preparationInput(),registry,cachedEligibleEntries)) {
                return true;
            }
            if (machine.kind() == MachineKind.SINTER_FURNACE && index == 0
                    && PassiveItemComponents.hasOnlyPassiveComponents(stack, registry)) {
                return acceptsSmelting(server, stack);
            }
            return false;
        }
        return MachineInputPolicy.accepts(machine.kind(),index,stack,preparationInput(),registry,PreparationRecipes.serverCatalogue(server).entries());
    }

    private boolean acceptsSmelting(ServerLevel server, ItemStack stack) {
        if (stack.isEmpty()) return false;
        var input = new SingleRecipeInput(stack.copyWithCount(1));
        var holder = smeltingCheck.getRecipeFor(input, server).orElse(null);
        if (holder == null) return false;
        return !holder.value().assemble(input).isEmpty();
    }

    @Nullable RecipeHolder<SmeltingRecipe> smeltingRecipe(ChemistryRegistry registry) {
        if (machine.kind() != MachineKind.SINTER_FURNACE || machine.assayMode() || !preparationRolesReady()) return null;
        if (!(machine.getLevel() instanceof ServerLevel server) || !PreparationRecipes.serverCatalogue(server).valid()) return null;
        ItemStack primary = machine.stack(0);
        if (primary.isEmpty() || !PassiveItemComponents.hasOnlyPassiveComponents(primary, registry)) return null;
        var recipeMap = server.getServer().getRecipeManager().recipeMap();
        if (cachedSmeltValid && cachedSmeltRecipeMap == recipeMap && cachedSmeltChemistry == registry
                && ItemStack.isSameItemSameComponents(primary, cachedSmeltPrimary)) {
            return cachedSmeltResult;
        }
        var input = new SingleRecipeInput(primary.copyWithCount(1));
        var found = smeltingCheck.getRecipeFor(input, server).orElse(null);
        ItemStack assembled = found == null ? ItemStack.EMPTY : found.value().assemble(input);
        if (assembled.isEmpty()) {
            found = null;
        }
        cachedSmeltValid = true;
        cachedSmeltRecipeMap = recipeMap;
        cachedSmeltChemistry = registry;
        cachedSmeltPrimary = primary.copyWithCount(1);
        cachedSmeltResult = found;
        cachedSmeltOutput = assembled.copy();
        return found;
    }

    ItemStack smeltingOutput(RecipeHolder<SmeltingRecipe> holder) {
        if (cachedSmeltValid && cachedSmeltResult == holder && !cachedSmeltOutput.isEmpty()) {
            return cachedSmeltOutput.copy();
        }
        ItemStack primary = machine.stack(0);
        if (primary.isEmpty()) return ItemStack.EMPTY;
        return holder.value().assemble(new SingleRecipeInput(primary.copyWithCount(1)));
    }

    long smeltingCost(SmeltingRecipe recipe) {
        return machine.cost(smeltingBaseEnergy(recipe));
    }

    @Nullable RecipeHolder<PreparationRecipe> preparationRecipe() {
        return preparationRecipe(dev.latrox.rematter.ReMatter.chemistry());
    }

    @Nullable RecipeHolder<PreparationRecipe> preparationRecipe(ChemistryRegistry registry) {
        if (!(machine.getLevel() instanceof ServerLevel server) || !PreparationRecipes.serverCatalogue(server).valid()) return null;
        boolean assay = machine.assayMode();
        boolean rolesReady = preparationRolesReady();
        if (assay || !rolesReady) return null;
        var recipeMap = server.getServer().getRecipeManager().recipeMap();
        String hw = IndustrialStructure.isIndustrial(machine.kind())
                ? IndustrialStructure.inspect(machine).layoutFingerprint() : "";
        ItemStack p = machine.stack(0), s = machine.stack(3), t = machine.stack(4);
        if (cachedPrepValid && cachedPrepRecipeMap == recipeMap && cachedPrepChemistry == registry
                && cachedPrepAssay == assay
                && cachedPrepRoles == rolesReady && cachedPrepHardware.equals(hw)
                && ItemStack.matches(p, cachedPrepPrimary)
                && ItemStack.matches(s, cachedPrepSecondary)
                && ItemStack.matches(t, cachedPrepTertiary)) {
            return cachedPrepResult;
        }
        // Prefer the highest-tier / highest-precision eligible recipe deterministically (e.g. Industrial 3x Primal Ore over Basic 2x).
        var input = preparationInput();
        var found = recipeMap.byType(PreparationRecipes.TYPE.get()).stream()
                .filter(holder -> holder.value().matches(input, registry) && machine.preparationPermits(holder.value()))
                .min(java.util.Comparator
                        .comparingInt((RecipeHolder<PreparationRecipe> h) -> -h.value().minimumTier())
                        .thenComparingInt(h -> -h.value().minPrecision())
                        .thenComparing(h -> h.id().identifier().toString()))
                .orElse(null);
        cachedPrepValid = true;
        cachedPrepRecipeMap = recipeMap;
        cachedPrepChemistry = registry;
        cachedPrepAssay = assay;
        cachedPrepRoles = rolesReady;
        cachedPrepHardware = hw;
        cachedPrepPrimary = p.copy();
        cachedPrepSecondary = s.copy();
        cachedPrepTertiary = t.copy();
        cachedPrepResult = found;
        return found;
    }

    long preparationCost(PreparationRecipe recipe) {
        return machine.cost(MachineEnergyPolicy.scaled(recipe.energy(), PreparationTier.energyMultiplier(machine.kind())));
    }

    boolean hasValidAnalysis(ChemistryRegistry registry, AnalysisState analysis) {
        if (machine.kind() != MachineKind.ANALYZER) return false;
        ItemStack sample = machine.stack(0);
        if (sample.isEmpty()) return false;
        return analysis.matches(itemId(sample), PassiveItemComponents.hasOnlyPassiveComponents(sample, registry), profile(registry, sample));
    }

    boolean analyzableSample(ChemistryRegistry registry) {
        ItemStack sample = machine.stack(0);
        return PassiveItemComponents.hasOnlyPassiveComponents(sample, registry) && profile(registry, sample) != null;
    }

    private PreparationInput preparationInput() { return new PreparationInput(machine.stack(0), machine.stack(3), machine.stack(4)); }
    private boolean fitsOutput(ItemStack result) {
        ItemStack output = machine.stack(1);
        int maximum = Math.min(machine.getMaxStackSize(), result.getMaxStackSize());
        return result.getCount() <= maximum && (output.isEmpty()
                || (ItemStack.isSameItemSameComponents(output, result) && result.getCount() <= maximum - output.getCount()));
    }

    private void putOutput(ItemStack result) {
        if (machine.stack(1).isEmpty()) machine.putStack(1, result.copy());
        else machine.stack(1).grow(result.getCount());
    }

    /** Limit physical inputs and output slots independently of virtual stock reservations. */
    long physicalLimit(Operation operation) {
        if(PreparationTier.isPreparation(machine.kind())) {
            if(!preparationRolesReady())return 0;
            if(machine.assayMode())return operation.canFinish()?1:0;
            var reg=dev.latrox.rematter.ReMatter.chemistry();
            var holder=preparationRecipe(reg);
            if(holder==null) {
                if (machine.kind() == MachineKind.SINTER_FURNACE
                        && machine.stack(3).isEmpty() && machine.stack(4).isEmpty()) {
                    var smelt = smeltingRecipe(reg);
                    if (smelt == null) return 0;
                    var result = smeltingOutput(smelt);
                    if (result.isEmpty()) return 0;
                    var current = machine.stack(1);
                    if (!current.isEmpty() && !ItemStack.isSameItemSameComponents(current, result)) return 0;
                    long target = machine.targetActive() ? machine.settings().target() : 0;
                    int maxStack = Math.min(machine.getMaxStackSize(), result.getMaxStackSize());
                    long room = Math.min(maxStack - current.getCount(), target > 0 ? Math.max(0, target - current.getCount()) : Long.MAX_VALUE);
                    if (room <= 0) return 0;
                    return Math.min(machine.stack(0).getCount(), room / result.getCount());
                }
                return 0;
            }
            var recipe=holder.value();
            if(recipe.results().size()>1)return simulatedPreparationPlan(recipe,reg).isPresent()?1:0;
            long limit=machine.stack(0).getCount()/recipe.primaryCount();
            if(recipe.secondary().isPresent())limit=Math.min(limit,machine.stack(3).getCount()/recipe.secondaryCount());
            if(recipe.tertiary().isPresent())limit=Math.min(limit,machine.stack(4).getCount()/recipe.tertiaryCount());
            var result=recipe.result();var current=machine.stack(1);
            if(!current.isEmpty()&&!ItemStack.isSameItemSameComponents(current,result))return 0;
            long target=machine.targetActive()?machine.settings().target():0;
            long room=Math.min(result.getMaxStackSize()-current.getCount(),target>0?Math.max(0,target-current.getCount()):Long.MAX_VALUE);
            if(machine.kind()==MachineKind.INDUSTRIAL_PREPARATOR)
                limit=Math.min(limit,IndustrialStructure.inspect(machine).performance().jobCapacity(recipe.steps()));
            return Math.min(limit,room/result.getCount());
        }
        if(machine.kind().synthesis()) {
            var choice=machine.selectedChoice();if(choice==null)return 0;
            long target=machine.targetActive()?machine.settings().target():0;
            if(choice.id().startsWith(MachineChoices.FLUID_PREFIX)) {
                var p=dev.latrox.rematter.ReMatter.chemistry().fluidProfile(choice.id().substring(6)).orElse(null);
                if(p==null)return 0;long stored=machine.fluids().getAmountAsLong(0);
                return Math.max(0,Math.min(MachineBlockEntity.TANK_CAPACITY-stored,target>0?target-stored:Long.MAX_VALUE))/p.amount();
            }
            var p=dev.latrox.rematter.ReMatter.chemistry().profile(choice.id()).orElse(null);
            if(p==null)return 0;var out=machine.stack(1);
            long maximum=operation.visualResult().getMaxStackSize();
            return Math.max(0,Math.min(maximum-out.getCount(),target>0?target-out.getCount():Long.MAX_VALUE))/p.itemCount();
        }
        if(machine.kind().decomposition()) {
            if(operation.signature().startsWith(MachineChoices.FLUID_PREFIX)) {
                var p=dev.latrox.rematter.ReMatter.chemistry().fluidProfile(operation.signature().substring(MachineChoices.FLUID_PREFIX.length())).orElse(null);
                return p==null?0:machine.fluids().getAmountAsLong(0)/p.amount();
            }
            var input=machine.stack(0);
            var p=profile(dev.latrox.rematter.ReMatter.chemistry(),input);
            return p==null?0:input.getCount()/p.itemCount();
        }
        return Integer.MAX_VALUE;
    }

    Map<SubstanceKey,Long> storedOutputs(Operation operation) {
        var outputs=new TreeMap<>(operation.outputs());
        outputs.keySet().removeIf(key->key.phase()==Phase.GAS&&machine.settings().ventedGases().contains(key.id().toString()));
        return Map.copyOf(outputs);
    }
    long ventedAmount(Operation operation) {
        long amount=0;
        for(var entry:operation.outputs().entrySet())if(entry.getKey().phase()==Phase.GAS
                &&machine.settings().ventedGases().contains(entry.getKey().id().toString()))amount=Math.addExact(amount,entry.getValue());
        return amount;
    }
}
