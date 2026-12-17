package dev.latrox.rematter.compat.jei;

import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.client.CellTransferScreen;
import dev.latrox.rematter.client.DimensionalEntangledLinkScreen;
import dev.latrox.rematter.client.EntangledLinkScreen;
import dev.latrox.rematter.client.EnergyCubeScreen;
import dev.latrox.rematter.client.MachineScreen;
import dev.latrox.rematter.client.ChemicalTankScreen;
import dev.latrox.rematter.client.ConfigurationCardScreen;
import dev.latrox.rematter.client.MatterLevelEmitterScreen;
import dev.latrox.rematter.client.MatterMonitorScreen;
import dev.latrox.rematter.client.MatterCableRelayScreen;
import dev.latrox.rematter.client.PipeValveScreen;
import dev.latrox.rematter.client.NetworkReservesScreen;
import dev.latrox.rematter.client.PrimalTargetScreen;
import dev.latrox.rematter.client.ProcessSelectionScreen;
import dev.latrox.rematter.client.SpatialAnchorScreen;
import dev.latrox.rematter.client.SubstanceDetails;
import dev.latrox.rematter.client.SubstanceDetailsScreen;
import dev.latrox.rematter.client.SubstanceHoverProvider;
import dev.latrox.rematter.client.SubstanceScreenLayer;
import dev.latrox.rematter.client.UiPalette;
import dev.latrox.rematter.client.WirelessAccessPointScreen;
import dev.latrox.rematter.client.QuantumScreen;
import dev.latrox.rematter.compat.ChemistryViewer;
import dev.latrox.rematter.compat.EnergyReactorDisplay;
import dev.latrox.rematter.content.MachineKind;
import dev.latrox.rematter.content.ModContent;
import dev.latrox.rematter.compat.PreparationDisplay;
import dev.latrox.rematter.content.preparation.PreparationRecipes;
import dev.latrox.rematter.network.ClientChemistry;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.gui.builder.IClickableIngredientFactory;
import mezz.jei.api.gui.handlers.IGuiContainerHandler;
import mezz.jei.api.gui.handlers.IGuiProperties;
import mezz.jei.api.gui.handlers.IScreenHandler;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.types.IRecipeType;
import mezz.jei.api.registration.IGuiHandlerRegistration;
import mezz.jei.api.registration.IModIngredientRegistration;
import mezz.jei.api.registration.IRecipeCatalystRegistration;
import mezz.jei.api.registration.IRecipeCategoryRegistration;
import mezz.jei.api.registration.IRecipeRegistration;
import mezz.jei.api.runtime.IClickableIngredient;
import mezz.jei.api.runtime.IJeiKeyMapping;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.neoforged.fml.ModList;

/** Client-only discovery is performed by JEI; normal ReMatter startup never touches this class. */
@JeiPlugin
public final class ReMatterJeiPlugin implements IModPlugin {
    private static final Map<ChemistryViewer.Category, IRecipeType<ChemistryViewer.Entry>> TYPES = new EnumMap<>(ChemistryViewer.Category.class);
    private static final Map<MachineKind, IRecipeType<PreparationDisplay>> PREPARATION_TYPES = new EnumMap<>(MachineKind.class);
    private static final Map<MachineKind, IRecipeType<dev.latrox.rematter.compat.CrystalFuelDisplay>> CRYSTAL_FUEL_TYPES = new EnumMap<>(MachineKind.class);
    private static final IRecipeType<EnergyReactorDisplay> ENERGY_REACTOR_TYPE = IRecipeType.create("rematter", "energy_reactor", EnergyReactorDisplay.class);
    private static final IRecipeType<dev.latrox.rematter.compat.PassiveGeneratorDisplay> PASSIVE_GENERATOR_TYPE = IRecipeType.create("rematter", "passive_generation", dev.latrox.rematter.compat.PassiveGeneratorDisplay.class);
    static {
        for (var category : ChemistryViewer.Category.values()) TYPES.put(category,
                IRecipeType.create("rematter", category.id(), ChemistryViewer.Entry.class));
        for (var machine : PreparationDisplay.MACHINES) PREPARATION_TYPES.put(machine,
                IRecipeType.create("rematter", "preparation/" + machine.id(), PreparationDisplay.class));
        for (var machine : dev.latrox.rematter.compat.CrystalFuelDisplay.MACHINES) CRYSTAL_FUEL_TYPES.put(machine,
                IRecipeType.create("rematter", "crystal_fuel/" + machine.id(), dev.latrox.rematter.compat.CrystalFuelDisplay.class));
    }
    private final Map<ChemistryViewer.Entry, ChemistryViewer.Entry> knownRecipes = new HashMap<>();
    private List<ChemistryViewer.Entry> visibleRecipes = List.of();
    private List<MatterIngredient> visibleIngredients = List.of();
    private final Map<PreparationDisplay, PreparationDisplay> knownPreparation = new HashMap<>();
    private List<PreparationDisplay> visiblePreparation = List.of();
    private final Map<dev.latrox.rematter.compat.CrystalFuelDisplay, dev.latrox.rematter.compat.CrystalFuelDisplay> knownCrystalFuels = new HashMap<>();
    private List<dev.latrox.rematter.compat.CrystalFuelDisplay> visibleCrystalFuels = List.of();
    private final Map<EnergyReactorDisplay, EnergyReactorDisplay> knownEnergyReactor = new HashMap<>();
    private List<EnergyReactorDisplay> visibleEnergyReactor = List.of();
    private IJeiRuntime runtime;
    private static boolean routeHoverInstalled;
    private final Consumer<ChemistryRegistry> catalogueListener = this::refresh;
    private final Consumer<List<PreparationRecipes.Entry>> preparationListener = this::refreshPreparation;
    private final Consumer<Map<String, dev.latrox.rematter.content.generation.CrystalFuelData.Fuel>> crystalFuelListener = this::refreshCrystalFuels;

    private static boolean enabled() { return !ModList.get().isLoaded("emi"); }
    @Override public Identifier getPluginUid() { return Identifier.fromNamespaceAndPath("rematter", "chemistry"); }
    static IRecipeType<ChemistryViewer.Entry> type(ChemistryViewer.Category category) { return TYPES.get(category); }
    static IRecipeType<PreparationDisplay> preparationType(MachineKind kind) { return PREPARATION_TYPES.get(kind); }
    static IRecipeType<dev.latrox.rematter.compat.CrystalFuelDisplay> crystalFuelType(MachineKind kind) { return CRYSTAL_FUEL_TYPES.get(kind); }
    static IRecipeType<EnergyReactorDisplay> energyReactorType() { return ENERGY_REACTOR_TYPE; }
    static IRecipeType<dev.latrox.rematter.compat.PassiveGeneratorDisplay> passiveGeneratorType() { return PASSIVE_GENERATOR_TYPE; }
    static Block machine(MachineKind kind) { return ModContent.MACHINES.get(kind).get(); }

    @Override
    @SuppressWarnings({"rawtypes", "unchecked"})
    public void registerGuiHandlers(IGuiHandlerRegistration registration) {
        if (!enabled()) return;
        registration.addGuiContainerHandler(MachineScreen.class, new IGuiContainerHandler<MachineScreen>() {
            @Override public List<Rect2i> getGuiExtraAreas(MachineScreen screen) { return screen.viewerExclusionAreas(); }
        });
        registration.addGuiContainerHandler(EnergyCubeScreen.class, new IGuiContainerHandler<EnergyCubeScreen>() {
            @Override public List<Rect2i> getGuiExtraAreas(EnergyCubeScreen screen) { return screen.viewerExclusionAreas(); }
        });
        registration.addGuiContainerHandler(CellTransferScreen.class, new IGuiContainerHandler<CellTransferScreen>() {
            @Override public List<Rect2i> getGuiExtraAreas(CellTransferScreen screen) { return screen.viewerExclusionAreas(); }
        });
        registration.addGuiContainerHandler(WirelessAccessPointScreen.class, new IGuiContainerHandler<WirelessAccessPointScreen>() {
            @Override public List<Rect2i> getGuiExtraAreas(WirelessAccessPointScreen screen) { return screen.viewerExclusionAreas(); }
        });
        registration.addGuiContainerHandler(QuantumScreen.class, new IGuiContainerHandler<QuantumScreen>() {
            @Override public List<Rect2i> getGuiExtraAreas(QuantumScreen screen) { return screen.viewerExclusionAreas(); }
        });
        registration.addGuiContainerHandler(MatterLevelEmitterScreen.class, new IGuiContainerHandler<MatterLevelEmitterScreen>() {
            @Override public List<Rect2i> getGuiExtraAreas(MatterLevelEmitterScreen screen) { return screen.viewerExclusionAreas(); }
        });
        registration.addGuiContainerHandler(MatterMonitorScreen.class, new IGuiContainerHandler<MatterMonitorScreen>() {
            @Override public List<Rect2i> getGuiExtraAreas(MatterMonitorScreen screen) { return screen.viewerExclusionAreas(); }
        });
        registration.addGuiContainerHandler(ConfigurationCardScreen.class, new IGuiContainerHandler<ConfigurationCardScreen>() {
            @Override public List<Rect2i> getGuiExtraAreas(ConfigurationCardScreen screen) { return screen.viewerExclusionAreas(); }
        });
        registration.addGuiContainerHandler(ChemicalTankScreen.class, new IGuiContainerHandler<ChemicalTankScreen>() {
            @Override public List<Rect2i> getGuiExtraAreas(ChemicalTankScreen screen) { return screen.viewerExclusionAreas(); }
        });
        registration.addGhostIngredientHandler(ChemicalTankScreen.class, new mezz.jei.api.gui.handlers.IGhostIngredientHandler<>() {
            @Override
            public <I> List<Target<I>> getTargetsTyped(ChemicalTankScreen screen,
                                                       mezz.jei.api.ingredients.ITypedIngredient<I> ingredient,
                                                       boolean doStart) {
                var bounds = screen.filterDropBounds();
                if (bounds == null) return List.of();
                var resolved = resolveTankFilter(ingredient.getIngredient());
                if (resolved == null) return List.of();
                return List.of(new Target<>() {
                    @Override public Rect2i getArea() {
                        if (net.minecraft.client.Minecraft.getInstance().screen != screen) return new Rect2i(0, 0, 0, 0);
                        var live = screen.filterDropBounds();
                        return live != null ? live : new Rect2i(0, 0, 0, 0);
                    }
                    @Override public void accept(I ing) {
                        if (net.minecraft.client.Minecraft.getInstance().screen != screen) return;
                        if (screen.filterDropBounds() == null) return;
                        var fresh = resolveTankFilter(ing);
                        if (fresh != null) screen.acceptExternalFilter(fresh);
                    }
                });
            }

            @Override public void onComplete() {}

            private dev.latrox.rematter.content.@org.jspecify.annotations.Nullable TankFilter resolveTankFilter(Object obj) {
                if (obj instanceof MatterIngredient matter) {
                    return dev.latrox.rematter.content.TankFilter.tryMatter(matter.key());
                }
                if (obj instanceof net.neoforged.neoforge.fluids.FluidStack fs && !fs.isEmpty()) {
                    var fid = net.minecraft.core.registries.BuiltInRegistries.FLUID.getKey(fs.getFluid());
                    return dev.latrox.rematter.content.TankFilter.tryFluid(fid);
                }
                if (obj instanceof net.minecraft.world.item.ItemStack stack && !stack.isEmpty()) {
                    return ChemicalTankScreen.filterFromItem(stack);
                }
                return null;
            }
        });
        registration.addGuiContainerHandler(MatterCableRelayScreen.class, new IGuiContainerHandler<MatterCableRelayScreen>() {
            @Override public List<Rect2i> getGuiExtraAreas(MatterCableRelayScreen screen) { return screen.viewerExclusionAreas(); }
        });
        registration.addGuiContainerHandler(PipeValveScreen.class, new IGuiContainerHandler<PipeValveScreen>() {
            @Override public List<Rect2i> getGuiExtraAreas(PipeValveScreen screen) { return screen.viewerExclusionAreas(); }
        });
        registration.addGuiContainerHandler(SpatialAnchorScreen.class, new IGuiContainerHandler<SpatialAnchorScreen>() {
            @Override public List<Rect2i> getGuiExtraAreas(SpatialAnchorScreen screen) { return screen.viewerExclusionAreas(); }
        });
        registration.addGuiContainerHandler(DimensionalEntangledLinkScreen.class, new IGuiContainerHandler<DimensionalEntangledLinkScreen>() {
            @Override public List<Rect2i> getGuiExtraAreas(DimensionalEntangledLinkScreen screen) { return screen.viewerExclusionAreas(); }
        });
        registration.addGuiContainerHandler(EntangledLinkScreen.class, new IGuiContainerHandler<EntangledLinkScreen>() {
            @Override public List<Rect2i> getGuiExtraAreas(EntangledLinkScreen screen) { return screen.viewerExclusionAreas(); }
        });
        registration.addGuiContainerHandler(dev.latrox.rematter.client.StorageBinScreen.class, new IGuiContainerHandler<dev.latrox.rematter.client.StorageBinScreen>() {
            @Override public List<Rect2i> getGuiExtraAreas(dev.latrox.rematter.client.StorageBinScreen screen) { return screen.viewerExclusionAreas(); }
        });
        registration.addGuiContainerHandler(dev.latrox.rematter.client.FluidPumpScreen.class, new IGuiContainerHandler<dev.latrox.rematter.client.FluidPumpScreen>() {
            @Override public List<Rect2i> getGuiExtraAreas(dev.latrox.rematter.client.FluidPumpScreen screen) { return screen.viewerExclusionAreas(); }
        });
        registration.addGuiContainerHandler(dev.latrox.rematter.client.ChargingPadScreen.class, new IGuiContainerHandler<dev.latrox.rematter.client.ChargingPadScreen>() {
            @Override public List<Rect2i> getGuiExtraAreas(dev.latrox.rematter.client.ChargingPadScreen screen) { return screen.viewerExclusionAreas(); }
        });
        registration.addGuiContainerHandler(dev.latrox.rematter.client.MatterVoidScreen.class, new IGuiContainerHandler<dev.latrox.rematter.client.MatterVoidScreen>() {
            @Override public List<Rect2i> getGuiExtraAreas(dev.latrox.rematter.client.MatterVoidScreen screen) { return screen.viewerExclusionAreas(); }
        });
        registration.addGuiContainerHandler(dev.latrox.rematter.client.PipeConnectorScreen.class, new IGuiContainerHandler<dev.latrox.rematter.client.PipeConnectorScreen>() {
            @Override public List<Rect2i> getGuiExtraAreas(dev.latrox.rematter.client.PipeConnectorScreen screen) { return screen.viewerExclusionAreas(); }
        });
        var fluidHelper = registration.getJeiHelpers().getPlatformFluidHelper();
        registration.addGenericGuiContainerHandler(
                AbstractContainerScreen.class,
                new IGuiContainerHandler<AbstractContainerScreen<?>>() {
                    @Override
                    public Optional<? extends IClickableIngredient<?>> getClickableIngredientUnderMouse(
                            IClickableIngredientFactory builder,
                            AbstractContainerScreen<?> screen,
                            double mouseX,
                            double mouseY) {
                        if (screen instanceof SubstanceHoverProvider provider) {
                            var hovered = provider.substanceAt(mouseX, mouseY);
                            if (hovered.isPresent()) {
                                return clickableMatter(builder, hovered.get(), mouseX, mouseY);
                            }
                            var res = provider.resourceAt(mouseX, mouseY);
                            if (res.isPresent()) {
                                return clickableResource(builder, fluidHelper, res.get(), mouseX, mouseY);
                            }
                        }
                        var slot = screen.getHoveredSlot();
                        if (slot != null && slot.hasItem()
                                && dev.latrox.rematter.content.PressurizedCanisterData.read(slot.getItem())
                                        instanceof dev.latrox.rematter.content.PressurizedCanisterData.State.Matter matter) {
                            return builder.createBuilder(MatterIngredient.TYPE, new MatterIngredient(matter.key(), 1))
                                    .buildWithArea((int) mouseX - 8, (int) mouseY - 8, 16, 16);
                        }
                        return Optional.empty();
                    }
                });
        registration.addGuiScreenHandler(ProcessSelectionScreen.class, substanceLayerHandler(fluidHelper));
        registration.addGuiScreenHandler(PrimalTargetScreen.class, substanceLayerHandler(fluidHelper));
        registration.addGuiScreenHandler(SubstanceDetailsScreen.class, substanceLayerHandler(fluidHelper));
        registration.addGuiScreenHandler(NetworkReservesScreen.class, substanceLayerHandler(fluidHelper));
        registration.addGuiScreenHandler(dev.latrox.rematter.client.SynthesisRouteScreen.class, substanceLayerHandler(fluidHelper));
    }

    private static Optional<? extends IClickableIngredient<?>> clickableMatter(
            IClickableIngredientFactory builder, SubstanceDetails.Hover hover, double mouseX, double mouseY) {
        return builder.createBuilder(MatterIngredient.TYPE, new MatterIngredient(hover.key(), Math.max(1, hover.amount())))
                .buildWithArea((int) mouseX - 8, (int) mouseY - 8, 16, 16);
    }

    private static <T extends SubstanceScreenLayer> IScreenHandler<T> substanceLayerHandler(
            mezz.jei.api.helpers.IPlatformFluidHelper<?> fluidHelper) {
        return new IScreenHandler<>() {
            @Override
            public IGuiProperties apply(T screen) {
                Rect2i bounds = screen.substancePanelBounds();
                return new IGuiProperties() {
                    @Override public Class<? extends Screen> screenClass() { return screen.getClass(); }
                    @Override public int guiLeft() { return bounds.getX(); }
                    @Override public int guiTop() { return bounds.getY(); }
                    @Override public int guiXSize() { return bounds.getWidth(); }
                    @Override public int guiYSize() { return bounds.getHeight(); }
                    @Override public int screenWidth() { return screen.width; }
                    @Override public int screenHeight() { return screen.height; }
                };
            }

            @Override
            public Optional<? extends IClickableIngredient<?>> getClickableIngredientUnderMouse(
                    IClickableIngredientFactory builder, T screen, double mouseX, double mouseY) {
                var sub = screen.substanceAt(mouseX, mouseY)
                        .flatMap(hover -> clickableMatter(builder, hover, mouseX, mouseY));
                if (sub.isPresent()) return sub;
                return screen.resourceAt(mouseX, mouseY).flatMap(res -> clickableResource(builder, fluidHelper, res, mouseX, mouseY));
            }
        };
    }

    private static Optional<? extends IClickableIngredient<?>> clickableResource(
            IClickableIngredientFactory builder,
            mezz.jei.api.helpers.IPlatformFluidHelper<?> fluidHelper,
            SubstanceHoverProvider.ResourceHover resource, double mouseX, double mouseY) {
        Identifier key = Identifier.tryParse(resource.id());
        if (key == null) return Optional.empty();
        if (resource.fluid()) {
            if (!net.minecraft.core.registries.BuiltInRegistries.FLUID.containsKey(key)) return Optional.empty();
            return clickableFluid(builder, fluidHelper, net.minecraft.core.registries.BuiltInRegistries.FLUID.getValue(key), mouseX, mouseY);
        }
        if (!net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(key)) return Optional.empty();
        var stack = new net.minecraft.world.item.ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(key));
        return builder.createBuilder(mezz.jei.api.constants.VanillaTypes.ITEM_STACK, stack)
                .buildWithArea((int) mouseX - 8, (int) mouseY - 8, 16, 16);
    }

    private static <F> Optional<? extends IClickableIngredient<?>> clickableFluid(
            IClickableIngredientFactory builder,
            mezz.jei.api.helpers.IPlatformFluidHelper<F> helper,
            net.minecraft.world.level.material.Fluid fluid, double mouseX, double mouseY) {
        F stack = helper.create(net.minecraft.core.registries.BuiltInRegistries.FLUID.wrapAsHolder(fluid), helper.bucketVolume());
        return builder.createBuilder(helper.getFluidIngredientType(), stack)
                .buildWithArea((int) mouseX - 8, (int) mouseY - 8, 16, 16);
    }

    @Override
    public void registerIngredients(IModIngredientRegistration registration) {
        if (!enabled()) return;
        visibleRecipes = ChemistryViewer.entries(ClientChemistry.current());
        visibleIngredients = ingredients(visibleRecipes);
        registration.register(MatterIngredient.TYPE, visibleIngredients, new MatterIngredient.Helper(), new MatterIngredient.Renderer(), MatterIngredient.CODEC);
    }
    @Override
    public void registerCategories(IRecipeCategoryRegistration registration) {
        if (!enabled()) return;
        for (var category : ChemistryViewer.Category.values()) registration.addRecipeCategories(new ChemistryCategory(category, registration.getJeiHelpers().getGuiHelper()));
        for (var machine : PreparationDisplay.MACHINES) registration.addRecipeCategories(new PreparationCategory(machine, registration.getJeiHelpers().getGuiHelper()));
        for (var machine : dev.latrox.rematter.compat.CrystalFuelDisplay.MACHINES) registration.addRecipeCategories(new CrystalFuelCategory(machine, registration.getJeiHelpers().getGuiHelper()));
        registration.addRecipeCategories(new EnergyReactorCategory(registration.getJeiHelpers().getGuiHelper()));
        registration.addRecipeCategories(new PassiveGeneratorCategory(registration.getJeiHelpers().getGuiHelper()));
    }
    @Override
    public void registerVanillaCategoryExtensions(mezz.jei.api.registration.IVanillaCategoryExtensionRegistration registration) {
        if (!enabled()) return;
        registration.getCraftingCategory().addExtension(
                dev.latrox.rematter.energy.EnergyUpgradeRecipe.class,
                new mezz.jei.api.recipe.category.extensions.vanilla.crafting.ICraftingCategoryExtension<>() {
                    @Override
                    public List<net.minecraft.world.item.crafting.display.SlotDisplay> getIngredients(
                            net.minecraft.world.item.crafting.RecipeHolder<dev.latrox.rematter.energy.EnergyUpgradeRecipe> holder) {
                        return holder.value().pattern.ingredients().stream()
                                .map(ing -> ing.map(net.minecraft.world.item.crafting.Ingredient::display)
                                        .orElse(net.minecraft.world.item.crafting.display.SlotDisplay.Empty.INSTANCE))
                                .toList();
                    }
                    @Override public int getWidth(net.minecraft.world.item.crafting.RecipeHolder<dev.latrox.rematter.energy.EnergyUpgradeRecipe> holder) { return holder.value().getWidth(); }
                    @Override public int getHeight(net.minecraft.world.item.crafting.RecipeHolder<dev.latrox.rematter.energy.EnergyUpgradeRecipe> holder) { return holder.value().getHeight(); }
                    @Override
                    public void setRecipe(
                            net.minecraft.world.item.crafting.RecipeHolder<dev.latrox.rematter.energy.EnergyUpgradeRecipe> holder,
                            mezz.jei.api.gui.builder.IRecipeLayoutBuilder builder,
                            mezz.jei.api.gui.ingredient.ICraftingGridHelper helper,
                            mezz.jei.api.recipe.IFocusGroup focuses) {
                        helper.createAndSetIngredientsFromDisplays(builder, getIngredients(holder), getWidth(holder), getHeight(holder));
                        helper.createAndSetOutputs(builder, new net.minecraft.world.item.crafting.display.SlotDisplay.ItemStackSlotDisplay(holder.value().resultTemplate()));
                    }
                });
        registration.getCraftingCategory().addExtension(
                dev.latrox.rematter.content.CanisterShapedRecipe.class,
                new mezz.jei.api.recipe.category.extensions.vanilla.crafting.ICraftingCategoryExtension<>() {
                    @Override
                    public List<net.minecraft.world.item.crafting.display.SlotDisplay> getIngredients(
                            net.minecraft.world.item.crafting.RecipeHolder<dev.latrox.rematter.content.CanisterShapedRecipe> holder) {
                        return holder.value().pattern.ingredients().stream()
                                .map(ing -> ing.map(net.minecraft.world.item.crafting.Ingredient::display)
                                        .orElse(net.minecraft.world.item.crafting.display.SlotDisplay.Empty.INSTANCE))
                                .toList();
                    }
                    @Override public int getWidth(net.minecraft.world.item.crafting.RecipeHolder<dev.latrox.rematter.content.CanisterShapedRecipe> holder) { return holder.value().getWidth(); }
                    @Override public int getHeight(net.minecraft.world.item.crafting.RecipeHolder<dev.latrox.rematter.content.CanisterShapedRecipe> holder) { return holder.value().getHeight(); }
                    @Override
                    public void setRecipe(
                            net.minecraft.world.item.crafting.RecipeHolder<dev.latrox.rematter.content.CanisterShapedRecipe> holder,
                            mezz.jei.api.gui.builder.IRecipeLayoutBuilder builder,
                            mezz.jei.api.gui.ingredient.ICraftingGridHelper helper,
                            mezz.jei.api.recipe.IFocusGroup focuses) {
                        helper.createAndSetIngredientsFromDisplays(builder, getIngredients(holder), getWidth(holder), getHeight(holder));
                        helper.createAndSetOutputs(builder, new net.minecraft.world.item.crafting.display.SlotDisplay.ItemStackSlotDisplay(holder.value().resultTemplate()));
                    }
                });
        registration.getCraftingCategory().addExtension(
                dev.latrox.rematter.content.MatterCellUpgradeRecipe.class,
                new mezz.jei.api.recipe.category.extensions.vanilla.crafting.ICraftingCategoryExtension<>() {
                    @Override
                    public List<net.minecraft.world.item.crafting.display.SlotDisplay> getIngredients(
                            net.minecraft.world.item.crafting.RecipeHolder<dev.latrox.rematter.content.MatterCellUpgradeRecipe> holder) {
                        return holder.value().pattern.ingredients().stream()
                                .map(ing -> ing.map(net.minecraft.world.item.crafting.Ingredient::display)
                                        .orElse(net.minecraft.world.item.crafting.display.SlotDisplay.Empty.INSTANCE))
                                .toList();
                    }
                    @Override public int getWidth(net.minecraft.world.item.crafting.RecipeHolder<dev.latrox.rematter.content.MatterCellUpgradeRecipe> holder) { return holder.value().getWidth(); }
                    @Override public int getHeight(net.minecraft.world.item.crafting.RecipeHolder<dev.latrox.rematter.content.MatterCellUpgradeRecipe> holder) { return holder.value().getHeight(); }
                    @Override
                    public void setRecipe(
                            net.minecraft.world.item.crafting.RecipeHolder<dev.latrox.rematter.content.MatterCellUpgradeRecipe> holder,
                            mezz.jei.api.gui.builder.IRecipeLayoutBuilder builder,
                            mezz.jei.api.gui.ingredient.ICraftingGridHelper helper,
                            mezz.jei.api.recipe.IFocusGroup focuses) {
                        helper.createAndSetIngredientsFromDisplays(builder, getIngredients(holder), getWidth(holder), getHeight(holder));
                        helper.createAndSetOutputs(builder, new net.minecraft.world.item.crafting.display.SlotDisplay.ItemStackSlotDisplay(holder.value().resultTemplate()));
                    }
                });
        registration.getCraftingCategory().addExtension(
                dev.latrox.rematter.primal.PrimalCellUpgradeRecipe.class,
                new mezz.jei.api.recipe.category.extensions.vanilla.crafting.ICraftingCategoryExtension<>() {
                    @Override
                    public List<net.minecraft.world.item.crafting.display.SlotDisplay> getIngredients(
                            net.minecraft.world.item.crafting.RecipeHolder<dev.latrox.rematter.primal.PrimalCellUpgradeRecipe> holder) {
                        return holder.value().pattern.ingredients().stream()
                                .map(ing -> ing.map(net.minecraft.world.item.crafting.Ingredient::display)
                                        .orElse(net.minecraft.world.item.crafting.display.SlotDisplay.Empty.INSTANCE))
                                .toList();
                    }
                    @Override public int getWidth(net.minecraft.world.item.crafting.RecipeHolder<dev.latrox.rematter.primal.PrimalCellUpgradeRecipe> holder) { return holder.value().getWidth(); }
                    @Override public int getHeight(net.minecraft.world.item.crafting.RecipeHolder<dev.latrox.rematter.primal.PrimalCellUpgradeRecipe> holder) { return holder.value().getHeight(); }
                    @Override
                    public void setRecipe(
                            net.minecraft.world.item.crafting.RecipeHolder<dev.latrox.rematter.primal.PrimalCellUpgradeRecipe> holder,
                            mezz.jei.api.gui.builder.IRecipeLayoutBuilder builder,
                            mezz.jei.api.gui.ingredient.ICraftingGridHelper helper,
                            mezz.jei.api.recipe.IFocusGroup focuses) {
                        helper.createAndSetIngredientsFromDisplays(builder, getIngredients(holder), getWidth(holder), getHeight(holder));
                        helper.createAndSetOutputs(builder, new net.minecraft.world.item.crafting.display.SlotDisplay.ItemStackSlotDisplay(holder.value().resultTemplate()));
                    }
                });
        registration.getCraftingCategory().addExtension(
                dev.latrox.rematter.content.StorageBinUpgradeRecipe.class,
                new mezz.jei.api.recipe.category.extensions.vanilla.crafting.ICraftingCategoryExtension<>() {
                    @Override
                    public List<net.minecraft.world.item.crafting.display.SlotDisplay> getIngredients(
                            net.minecraft.world.item.crafting.RecipeHolder<dev.latrox.rematter.content.StorageBinUpgradeRecipe> holder) {
                        return holder.value().pattern.ingredients().stream()
                                .map(ing -> ing.map(net.minecraft.world.item.crafting.Ingredient::display)
                                        .orElse(net.minecraft.world.item.crafting.display.SlotDisplay.Empty.INSTANCE))
                                .toList();
                    }
                    @Override public int getWidth(net.minecraft.world.item.crafting.RecipeHolder<dev.latrox.rematter.content.StorageBinUpgradeRecipe> holder) { return holder.value().getWidth(); }
                    @Override public int getHeight(net.minecraft.world.item.crafting.RecipeHolder<dev.latrox.rematter.content.StorageBinUpgradeRecipe> holder) { return holder.value().getHeight(); }
                    @Override
                    public void setRecipe(
                            net.minecraft.world.item.crafting.RecipeHolder<dev.latrox.rematter.content.StorageBinUpgradeRecipe> holder,
                            mezz.jei.api.gui.builder.IRecipeLayoutBuilder builder,
                            mezz.jei.api.gui.ingredient.ICraftingGridHelper helper,
                            mezz.jei.api.recipe.IFocusGroup focuses) {
                        helper.createAndSetIngredientsFromDisplays(builder, getIngredients(holder), getWidth(holder), getHeight(holder));
                        helper.createAndSetOutputs(builder, new net.minecraft.world.item.crafting.display.SlotDisplay.ItemStackSlotDisplay(holder.value().resultTemplate()));
                    }
                });
    }
    @Override
    public void registerRecipes(IRecipeRegistration registration) {
        if (!enabled()) return;
        visibleRecipes.forEach(recipe -> knownRecipes.put(recipe, recipe));
        for (var category : ChemistryViewer.Category.values()) registration.addRecipes(type(category), forCategory(visibleRecipes, category));
        visiblePreparation = PreparationDisplay.from(PreparationRecipes.clientRecipes());
        visiblePreparation.forEach(recipe -> knownPreparation.put(recipe, recipe));
        for (var machine : PreparationDisplay.MACHINES) registration.addRecipes(preparationType(machine), forMachine(visiblePreparation, machine));
        visibleCrystalFuels = dev.latrox.rematter.compat.CrystalFuelDisplay.from(dev.latrox.rematter.network.ClientCrystalFuels.current());
        visibleCrystalFuels.forEach(recipe -> knownCrystalFuels.put(recipe, recipe));
        for (var machine : dev.latrox.rematter.compat.CrystalFuelDisplay.MACHINES) registration.addRecipes(crystalFuelType(machine), forFuelMachine(visibleCrystalFuels, machine));
        visibleEnergyReactor = EnergyReactorDisplay.entries(ClientChemistry.current(),
                dev.latrox.rematter.network.ClientCrystalFuels.current(),
                dev.latrox.rematter.network.ClientCrystalFuels.isSynced());
        visibleEnergyReactor.forEach(recipe -> knownEnergyReactor.put(recipe, recipe));
        registration.addRecipes(energyReactorType(), visibleEnergyReactor);
        registration.addRecipes(passiveGeneratorType(), dev.latrox.rematter.compat.PassiveGeneratorDisplay.entries());
    }
    @Override
    public void registerRecipeCatalysts(IRecipeCatalystRegistration registration) {
        if (!enabled()) return;
        for (var category : ChemistryViewer.Category.values())
            for (var machine : category.machines()) registration.addCraftingStation(type(category), machine(machine));
        for (var machine : PreparationDisplay.MACHINES) registration.addCraftingStation(preparationType(machine), ModContent.MACHINES.get(machine).get());
        registration.addCraftingStation(mezz.jei.api.constants.RecipeTypes.SMELTING, ModContent.MACHINES.get(MachineKind.SINTER_FURNACE).get());
        for (var machine : dev.latrox.rematter.compat.CrystalFuelDisplay.MACHINES) registration.addCraftingStation(crystalFuelType(machine), ModContent.MACHINES.get(machine).get());
        registration.addCraftingStation(energyReactorType(), ModContent.MACHINES.get(MachineKind.ENERGY_REACTOR).get());
        for (var machine : dev.latrox.rematter.compat.PassiveGeneratorDisplay.MACHINES) {
            registration.addCraftingStation(passiveGeneratorType(), ModContent.MACHINES.get(machine).get());
        }
    }
    @Override public void onRuntimeAvailable(IJeiRuntime runtime) {
        if (!enabled()) return;
        this.runtime = runtime;
        if (!routeHoverInstalled) {
            routeHoverInstalled = true;
            dev.latrox.rematter.client.ClientRouteContext.installViewerHoverResolver((mx, my) -> {
                IJeiRuntime rt = this.runtime;
                if (rt == null) return Optional.empty();
                var opt = rt.getIngredientListOverlay().getIngredientUnderMouse()
                        .or(() -> rt.getBookmarkOverlay().getIngredientUnderMouse());
                if (opt.isEmpty()) return Optional.empty();
                Object ing = opt.get().getIngredient();
                if (ing instanceof MatterIngredient matter) {
                    var k = matter.key();
                    return Optional.of(new dev.latrox.rematter.client.ClientRouteContext.HoveredTarget(
                            dev.latrox.rematter.content.TerminalBatchPlanner.TargetKind.SUBSTANCE,
                            k.id().toString(), k.phase().name().toLowerCase(java.util.Locale.ROOT)));
                }
                if (ing instanceof net.minecraft.world.item.ItemStack stack && !stack.isEmpty()) {
                    return Optional.of(new dev.latrox.rematter.client.ClientRouteContext.HoveredTarget(
                            dev.latrox.rematter.content.TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM,
                            net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(), ""));
                }
                if (ing instanceof net.neoforged.neoforge.fluids.FluidStack fluid && !fluid.isEmpty()) {
                    return Optional.of(new dev.latrox.rematter.client.ClientRouteContext.HoveredTarget(
                            dev.latrox.rematter.content.TerminalBatchPlanner.TargetKind.SYNTHESIS_FLUID,
                            net.minecraft.core.registries.BuiltInRegistries.FLUID.getKey(fluid.getFluid()).toString(), ""));
                }
                return Optional.empty();
            });
        }
        runtime.getIngredientManager().removeIngredientsAtRuntime(
                mezz.jei.api.constants.VanillaTypes.ITEM_STACK,
                List.of(new net.minecraft.world.item.ItemStack(ModContent.AUTOMATION_PATTERN.get()),
                        new net.minecraft.world.item.ItemStack(ModContent.RECOVERED_MATTER.get())));
        SubstanceDetails.installViewer(new SubstanceDetails.Viewer() {
            @Override public boolean available() { return ReMatterJeiPlugin.this.runtime != null; }
            @Override public Optional<Component> recipesKey() { return keyLabel(ReMatterJeiPlugin.this.runtime, true); }
            @Override public Optional<Component> usesKey() { return keyLabel(ReMatterJeiPlugin.this.runtime, false); }
            @Override public void recipes(SubstanceDetails.Hover value) { showMatter(value, false); }
            @Override public void uses(SubstanceDetails.Hover value) { showMatter(value, true); }
            @Override public void itemRecipes(net.minecraft.world.item.ItemStack stack) { showItem(stack, false); }
            @Override public void itemUses(net.minecraft.world.item.ItemStack stack) { showItem(stack, true); }
            @Override public void fluidRecipes(net.minecraft.world.level.material.Fluid fluid) { showFluid(fluid, false); }
            @Override public void fluidUses(net.minecraft.world.level.material.Fluid fluid) { showFluid(fluid, true); }
        });
        ClientChemistry.removeListener(catalogueListener);
        ClientChemistry.addListener(catalogueListener);
        PreparationRecipes.removeClientListener(preparationListener);
        PreparationRecipes.addClientListener(preparationListener);
        dev.latrox.rematter.network.ClientCrystalFuels.removeListener(crystalFuelListener);
        dev.latrox.rematter.network.ClientCrystalFuels.addListener(crystalFuelListener);
        refresh(ClientChemistry.current());
        refreshPreparation(PreparationRecipes.clientRecipes());
        refreshCrystalFuels(dev.latrox.rematter.network.ClientCrystalFuels.current());
    }

    private static Optional<Component> keyLabel(IJeiRuntime rt, boolean recipes) {
        if (rt == null) return Optional.empty();
        IJeiKeyMapping mapping = recipes ? rt.getKeyMappings().getShowRecipe() : rt.getKeyMappings().getShowUses();
        if (mapping == null || mapping.isUnbound()) return Optional.empty();
        return Optional.of(mapping.getTranslatedKeyMessage().copy()
                .withStyle(style -> style.withColor(UiPalette.MUTED & 0xffffff)));
    }

    private void showMatter(SubstanceDetails.Hover value, boolean uses) {
        IJeiRuntime rt = this.runtime;
        if (rt == null) return;
        var role = uses ? RecipeIngredientRole.INPUT : RecipeIngredientRole.OUTPUT;
        var focus = rt.getJeiHelpers().getFocusFactory().createFocus(
                role, MatterIngredient.TYPE, new MatterIngredient(value.key(), Math.max(1, value.amount())));
        rt.getRecipesGui().show(focus);
    }

    private void showItem(net.minecraft.world.item.ItemStack stack, boolean uses) {
        IJeiRuntime rt = this.runtime;
        if (rt == null || stack.isEmpty()) return;
        var role = uses ? RecipeIngredientRole.INPUT : RecipeIngredientRole.OUTPUT;
        var focus = rt.getJeiHelpers().getFocusFactory().createFocus(
                role, mezz.jei.api.constants.VanillaTypes.ITEM_STACK, stack);
        rt.getRecipesGui().show(focus);
    }

    private void showFluid(net.minecraft.world.level.material.Fluid fluid, boolean uses) {
        IJeiRuntime rt = this.runtime;
        if (rt == null || fluid == null) return;
        showFluidTyped(rt, rt.getJeiHelpers().getPlatformFluidHelper(), fluid, uses);
    }

    private static <F> void showFluidTyped(
            IJeiRuntime rt, mezz.jei.api.helpers.IPlatformFluidHelper<F> helper,
            net.minecraft.world.level.material.Fluid fluid, boolean uses) {
        F stack = helper.create(net.minecraft.core.registries.BuiltInRegistries.FLUID.wrapAsHolder(fluid), helper.bucketVolume());
        var role = uses ? RecipeIngredientRole.INPUT : RecipeIngredientRole.OUTPUT;
        var focus = rt.getJeiHelpers().getFocusFactory().createFocus(role, helper.getFluidIngredientType(), stack);
        rt.getRecipesGui().show(focus);
    }
    @Override public void onRuntimeUnavailable() {
        ClientChemistry.removeListener(catalogueListener);
        PreparationRecipes.removeClientListener(preparationListener);
        dev.latrox.rematter.network.ClientCrystalFuels.removeListener(crystalFuelListener);
        runtime = null; knownRecipes.clear(); visibleRecipes = List.of(); visibleIngredients = List.of();
        knownPreparation.clear(); visiblePreparation = List.of();
        knownCrystalFuels.clear(); visibleCrystalFuels = List.of();
        knownEnergyReactor.clear(); visibleEnergyReactor = List.of();
    }

    private void refreshCrystalFuels(Map<String, dev.latrox.rematter.content.generation.CrystalFuelData.Fuel> fuels) {
        if (runtime == null) return;
        var desired = dev.latrox.rematter.compat.CrystalFuelDisplay.from(fuels);
        var manager = runtime.getRecipeManager();
        for (var machine : dev.latrox.rematter.compat.CrystalFuelDisplay.MACHINES) {
            var old = forFuelMachine(visibleCrystalFuels, machine);
            var next = forFuelMachine(desired, machine);
            manager.hideRecipes(crystalFuelType(machine), old.stream().filter(value -> !next.contains(value)).toList());
            List<dev.latrox.rematter.compat.CrystalFuelDisplay> fresh = new ArrayList<>();
            List<dev.latrox.rematter.compat.CrystalFuelDisplay> reveal = new ArrayList<>();
            for (var recipe : next) {
                var existing = knownCrystalFuels.putIfAbsent(recipe, recipe);
                if (existing == null) fresh.add(recipe);
                else if (!old.contains(existing)) reveal.add(existing);
            }
            if (!fresh.isEmpty()) manager.addRecipes(crystalFuelType(machine), fresh);
            if (!reveal.isEmpty()) manager.unhideRecipes(crystalFuelType(machine), reveal);
        }
        visibleCrystalFuels = desired;
        refreshEnergyReactor(ClientChemistry.current(), fuels);
    }

    private static List<dev.latrox.rematter.compat.CrystalFuelDisplay> forFuelMachine(List<dev.latrox.rematter.compat.CrystalFuelDisplay> recipes, MachineKind machine) {
        return recipes.stream().filter(recipe -> recipe.machine() == machine).toList();
    }

    private void refreshPreparation(List<PreparationRecipes.Entry> entries) {
        if (runtime == null) return;
        var desired = PreparationDisplay.from(entries);
        var manager = runtime.getRecipeManager();
        for (var machine : PreparationDisplay.MACHINES) {
            var old = forMachine(visiblePreparation, machine);
            var next = forMachine(desired, machine);
            manager.hideRecipes(preparationType(machine), old.stream().filter(value -> !next.contains(value)).toList());
            List<PreparationDisplay> fresh = new ArrayList<>();
            List<PreparationDisplay> reveal = new ArrayList<>();
            for (var recipe : next) {
                var existing = knownPreparation.putIfAbsent(recipe, recipe);
                if (existing == null) fresh.add(recipe);
                else if (!old.contains(existing)) reveal.add(existing);
            }
            if (!fresh.isEmpty()) manager.addRecipes(preparationType(machine), fresh);
            if (!reveal.isEmpty()) manager.unhideRecipes(preparationType(machine), reveal);
        }
        visiblePreparation = desired;
    }

    private static List<PreparationDisplay> forMachine(List<PreparationDisplay> recipes, MachineKind machine) {
        return recipes.stream().filter(recipe -> recipe.machine() == machine).toList();
    }

    private void refresh(ChemistryRegistry registry) {
        if (runtime == null) return;
        List<ChemistryViewer.Entry> desired = ChemistryViewer.entries(registry);
        List<MatterIngredient> ingredients = ingredients(desired);
        var ingredientManager = runtime.getIngredientManager();
        var current = Set.copyOf(ingredients);
        var previous = Set.copyOf(visibleIngredients);
        var removed = visibleIngredients.stream().filter(value -> !current.contains(value)).toList();
        var added = ingredients.stream().filter(value -> !previous.contains(value)).toList();
        if (!removed.isEmpty()) ingredientManager.removeIngredientsAtRuntime(MatterIngredient.TYPE, removed);
        if (!added.isEmpty()) ingredientManager.addIngredientsAtRuntime(MatterIngredient.TYPE, added);
        if (!ingredients.isEmpty()) ingredientManager.refreshIngredientsAtRuntime(MatterIngredient.TYPE, ingredients);
        visibleIngredients = ingredients;

        var manager = runtime.getRecipeManager();
        for (var category : ChemistryViewer.Category.values()) {
            var old = Set.copyOf(forCategory(visibleRecipes, category));
            var next = forCategory(desired, category);
            var kept = Set.copyOf(next);
            manager.hideRecipes(type(category), old.stream().filter(value -> !kept.contains(value)).toList());
            List<ChemistryViewer.Entry> fresh = new ArrayList<>();
            List<ChemistryViewer.Entry> reveal = new ArrayList<>();
            for (var recipe : next) {
                var existing = knownRecipes.putIfAbsent(recipe, recipe);
                if (existing == null) fresh.add(recipe);
                else if (!old.contains(existing)) reveal.add(existing);
            }
            if (!fresh.isEmpty()) manager.addRecipes(type(category), fresh);
            if (!reveal.isEmpty()) manager.unhideRecipes(type(category), reveal);
        }
        visibleRecipes = desired;
        refreshEnergyReactor(registry, dev.latrox.rematter.network.ClientCrystalFuels.current());
    }

    private void refreshEnergyReactor(ChemistryRegistry registry, Map<String, dev.latrox.rematter.content.generation.CrystalFuelData.Fuel> fuels) {
        if (runtime == null) return;
        var manager = runtime.getRecipeManager();
        var nextReactor = EnergyReactorDisplay.entries(registry, fuels, dev.latrox.rematter.network.ClientCrystalFuels.isSynced());
        var keptReactor = Set.copyOf(nextReactor);
        manager.hideRecipes(energyReactorType(), visibleEnergyReactor.stream().filter(value -> !keptReactor.contains(value)).toList());
        List<EnergyReactorDisplay> freshReactor = new ArrayList<>();
        List<EnergyReactorDisplay> revealReactor = new ArrayList<>();
        for (var recipe : nextReactor) {
            var existing = knownEnergyReactor.putIfAbsent(recipe, recipe);
            if (existing == null) freshReactor.add(recipe);
            else if (!visibleEnergyReactor.contains(existing)) revealReactor.add(existing);
        }
        if (!freshReactor.isEmpty()) manager.addRecipes(energyReactorType(), freshReactor);
        if (!revealReactor.isEmpty()) manager.unhideRecipes(energyReactorType(), revealReactor);
        visibleEnergyReactor = nextReactor;
    }

    private static List<ChemistryViewer.Entry> forCategory(List<ChemistryViewer.Entry> recipes, ChemistryViewer.Category category) {
        return recipes.stream().filter(recipe -> recipe.category() == category).toList();
    }
    private static List<MatterIngredient> ingredients(List<ChemistryViewer.Entry> recipes) {
        return ChemistryViewer.substances(recipes).stream().map(key -> new MatterIngredient(key, 1)).toList();
    }
}
