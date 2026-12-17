package dev.latrox.rematter.compat.emi;

import com.mojang.logging.LogUtils;
import dev.emi.emi.api.EmiEntrypoint;
import dev.emi.emi.api.EmiApi;
import dev.emi.emi.api.EmiInitRegistry;
import dev.emi.emi.api.EmiPlugin;
import dev.emi.emi.api.EmiRegistry;
import dev.emi.emi.api.recipe.EmiRecipeCategory;
import dev.emi.emi.api.stack.EmiIngredient;
import dev.emi.emi.api.stack.EmiStack;
import dev.emi.emi.api.stack.EmiStackInteraction;
import dev.emi.emi.api.widget.Bounds;
import dev.emi.emi.runtime.EmiReloadManager;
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
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

/** Native SEMI/EMI integration; no JEI classes or recipe bridge are required. */
@EmiEntrypoint
public final class ReMatterEmiPlugin implements EmiPlugin {
    private static volatile ChemistryRegistry displayed;
    private static volatile List<PreparationRecipes.Entry> displayedPreparation = List.of();
    private static volatile java.util.Map<String, dev.latrox.rematter.content.generation.CrystalFuelData.Fuel> displayedCrystalFuels = java.util.Map.of();
    private static volatile boolean displayedCrystalFuelsSynced;
    private static boolean reloadWarningLogged;
    private static boolean screenHooksInstalled;
    private static boolean routeHoverInstalled;
    private static ViewerReturn viewerReturn;
    private record ViewerReturn(net.minecraft.client.gui.screens.Screen anchor,
                                net.minecraft.world.inventory.@org.jspecify.annotations.Nullable AbstractContainerMenu expectedMenu,
                                List<net.minecraft.client.gui.screens.Screen> layers) {}
    static {
        ClientChemistry.addListener(catalogue -> {
            if (catalogue != displayed) refreshRecipes();
        });
        PreparationRecipes.addClientListener(catalogue -> {
            if (catalogue != displayedPreparation) refreshRecipes();
        });
        dev.latrox.rematter.network.ClientCrystalFuels.addListener(fuels -> {
            if (!fuels.equals(displayedCrystalFuels)
                    || dev.latrox.rematter.network.ClientCrystalFuels.isSynced() != displayedCrystalFuelsSynced) {
                refreshRecipes();
            }
        });
    }

    private static void refreshRecipes() {
        if (Minecraft.getInstance().level == null) return;
        // SEMI 1.1.24 for 26.1.2 has no public API to rebuild after an extra native recipe sync.
        // The installed reload manager coalesces requests while a reload is already running.
        try {
            if (EmiReloadManager.getStatus() != 0) EmiReloadManager.reload();
        } catch (LinkageError | RuntimeException exception) {
            if (!reloadWarningLogged) {
                reloadWarningLogged = true;
                LogUtils.getLogger().warn("ReMatter cannot refresh this SEMI version after recipe sync; reconnect to refresh recipes", exception);
            }
        }
    }

    @Override public void initialize(EmiInitRegistry registry) {
        registry.addIngredientSerializer(MatterEmiStack.class, new MatterEmiStack.Serializer());
        if (!screenHooksInstalled) {
            screenHooksInstalled = true;
            net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.HIGHEST,
                    ReMatterEmiPlugin::layerKeyPressed);
            net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(ReMatterEmiPlugin::restoreViewerLayers);
        }
    }

    @Override public void register(EmiRegistry registry) {
        SubstanceDetails.installViewer(new SubstanceDetails.Viewer() {
            @Override public boolean available() { return dev.emi.emi.config.EmiConfig.enabled; }
            @Override public java.util.Optional<Component> recipesKey() { return keyboardBindingText(dev.emi.emi.config.EmiConfig.viewRecipes); }
            @Override public java.util.Optional<Component> usesKey() { return keyboardBindingText(dev.emi.emi.config.EmiConfig.viewUses); }
            @Override public void recipes(SubstanceDetails.Hover value) { showEmiStack(matterStack(value), false); }
            @Override public void uses(SubstanceDetails.Hover value) { showEmiStack(matterStack(value), true); }
            @Override public void itemRecipes(ItemStack stack) { showEmiStack(EmiStack.of(stack), false); }
            @Override public void itemUses(ItemStack stack) { showEmiStack(EmiStack.of(stack), true); }
            @Override public void fluidRecipes(net.minecraft.world.level.material.Fluid fluid) { showEmiStack(EmiStack.of(fluid), false); }
            @Override public void fluidUses(net.minecraft.world.level.material.Fluid fluid) { showEmiStack(EmiStack.of(fluid), true); }
        });
        registry.addGenericStackProvider((screen, x, y) -> {
            if (screen instanceof SubstanceHoverProvider provider) {
                var hovered = provider.substanceAt(x, y);
                if (hovered.isPresent()) {
                    // Not mouse-clickable: left click keeps the machine's favourite/filter action and right click opens details.
                    // EMI still discovers this ingredient for its native (including rebound) recipe/use key bindings.
                    return new EmiStackInteraction(matterStack(hovered.get()), null, false);
                }
                var resource = provider.resourceAt(x, y);
                if (resource.isPresent()) {
                    EmiStack resolved = resolveResource(resource.get());
                    if (resolved != null) return new EmiStackInteraction(resolved, null, false);
                }
            }
            if (screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> container) {
                var slot = container.getHoveredSlot();
                if (slot != null && slot.hasItem()
                        && dev.latrox.rematter.content.PressurizedCanisterData.read(slot.getItem())
                                instanceof dev.latrox.rematter.content.PressurizedCanisterData.State.Matter matter) {
                    return new EmiStackInteraction(new MatterEmiStack(matter.key(), 1), null, false);
                }
            }
            return EmiStackInteraction.EMPTY;
        });
        if (!routeHoverInstalled) {
            routeHoverInstalled = true;
            dev.latrox.rematter.client.ClientRouteContext.installViewerHoverResolver((mx, my) -> {
                if (!dev.emi.emi.config.EmiConfig.enabled || EmiApi.isSearchFocused()) return java.util.Optional.empty();
                var hovered = EmiApi.getHoveredStack(true);
                if (hovered == null || hovered.isEmpty()) return java.util.Optional.empty();
                var stacks = hovered.getStack().getEmiStacks();
                if (stacks.isEmpty()) return java.util.Optional.empty();
                var first = stacks.getFirst();
                Object key = first.getKey();
                if (key instanceof dev.latrox.rematter.chemistry.SubstanceKey k) {
                    return java.util.Optional.of(new dev.latrox.rematter.client.ClientRouteContext.HoveredTarget(
                            dev.latrox.rematter.content.TerminalBatchPlanner.TargetKind.SUBSTANCE,
                            k.id().toString(), k.phase().name().toLowerCase(java.util.Locale.ROOT)));
                }
                if (key instanceof net.minecraft.world.item.Item item) {
                    return java.util.Optional.of(new dev.latrox.rematter.client.ClientRouteContext.HoveredTarget(
                            dev.latrox.rematter.content.TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM,
                            BuiltInRegistries.ITEM.getKey(item).toString(), ""));
                }
                if (key instanceof net.minecraft.world.level.material.Fluid fluid) {
                    return java.util.Optional.of(new dev.latrox.rematter.client.ClientRouteContext.HoveredTarget(
                            dev.latrox.rematter.content.TerminalBatchPlanner.TargetKind.SYNTHESIS_FLUID,
                            BuiltInRegistries.FLUID.getKey(fluid).toString(), ""));
                }
                return java.util.Optional.empty();
            });
        }
        registry.addScreenBoundsProvider(ProcessSelectionScreen.class, ReMatterEmiPlugin::substanceBounds);
        registry.addScreenBoundsProvider(PrimalTargetScreen.class, ReMatterEmiPlugin::substanceBounds);
        registry.addScreenBoundsProvider(SubstanceDetailsScreen.class, ReMatterEmiPlugin::substanceBounds);
        registry.addScreenBoundsProvider(NetworkReservesScreen.class, ReMatterEmiPlugin::substanceBounds);
        registry.addScreenBoundsProvider(dev.latrox.rematter.client.SynthesisRouteScreen.class, ReMatterEmiPlugin::substanceBounds);
        registry.addExclusionArea(MachineScreen.class, (screen, consumer) -> {
            for (var area : screen.viewerExclusionAreas())
                consumer.accept(new Bounds(area.getX(), area.getY(), area.getWidth(), area.getHeight()));
        });
        registry.addExclusionArea(EnergyCubeScreen.class, (screen, consumer) -> {
            for (var area : screen.viewerExclusionAreas())
                consumer.accept(new Bounds(area.getX(), area.getY(), area.getWidth(), area.getHeight()));
        });
        registry.addExclusionArea(CellTransferScreen.class, (screen, consumer) -> {
            for (var area : screen.viewerExclusionAreas())
                consumer.accept(new Bounds(area.getX(), area.getY(), area.getWidth(), area.getHeight()));
        });
        registry.addDragDropHandler(ChemicalTankScreen.class, (screen, ingredient, x, y) -> {
            var bounds = screen.filterDropBounds();
            if (bounds == null || x < bounds.getX() || x >= bounds.getX() + bounds.getWidth()
                    || y < bounds.getY() || y >= bounds.getY() + bounds.getHeight()) {
                return false;
            }
            for (var emiStack : ingredient.getEmiStacks()) {
                Object key = emiStack.getKey();
                if (key instanceof dev.latrox.rematter.chemistry.SubstanceKey sk) {
                    var f = dev.latrox.rematter.content.TankFilter.tryMatter(sk);
                    if (f != null && screen.acceptExternalFilter(f)) return true;
                } else if (key instanceof net.minecraft.world.level.material.Fluid fluid) {
                    var fid = BuiltInRegistries.FLUID.getKey(fluid);
                    var f = dev.latrox.rematter.content.TankFilter.tryFluid(fid);
                    if (f != null && screen.acceptExternalFilter(f)) return true;
                } else if (key instanceof net.minecraft.world.item.Item) {
                    var f = ChemicalTankScreen.filterFromItem(emiStack.getItemStack());
                    if (f != null && screen.acceptExternalFilter(f)) return true;
                }
            }
            return false;
        });
        registry.addExclusionArea(WirelessAccessPointScreen.class, (screen, consumer) -> {
            for (var area : screen.viewerExclusionAreas())
                consumer.accept(new Bounds(area.getX(), area.getY(), area.getWidth(), area.getHeight()));
        });
        registry.addExclusionArea(QuantumScreen.class, (screen, consumer) -> {
            for (var area : screen.viewerExclusionAreas())
                consumer.accept(new Bounds(area.getX(), area.getY(), area.getWidth(), area.getHeight()));
        });
        registry.addExclusionArea(MatterLevelEmitterScreen.class, (screen, consumer) -> {
            for (var area : screen.viewerExclusionAreas())
                consumer.accept(new Bounds(area.getX(), area.getY(), area.getWidth(), area.getHeight()));
        });
        registry.addExclusionArea(MatterMonitorScreen.class, (screen, consumer) -> {
            for (var area : screen.viewerExclusionAreas())
                consumer.accept(new Bounds(area.getX(), area.getY(), area.getWidth(), area.getHeight()));
        });
        registry.addExclusionArea(ConfigurationCardScreen.class, (screen, consumer) -> {
            for (var area : screen.viewerExclusionAreas())
                consumer.accept(new Bounds(area.getX(), area.getY(), area.getWidth(), area.getHeight()));
        });
        registry.addExclusionArea(ChemicalTankScreen.class, (screen, consumer) -> {
            for (var area : screen.viewerExclusionAreas())
                consumer.accept(new Bounds(area.getX(), area.getY(), area.getWidth(), area.getHeight()));
        });
        registry.addExclusionArea(MatterCableRelayScreen.class, (screen, consumer) -> {
            for (var area : screen.viewerExclusionAreas())
                consumer.accept(new Bounds(area.getX(), area.getY(), area.getWidth(), area.getHeight()));
        });
        registry.addExclusionArea(PipeValveScreen.class, (screen, consumer) -> {
            for (var area : screen.viewerExclusionAreas())
                consumer.accept(new Bounds(area.getX(), area.getY(), area.getWidth(), area.getHeight()));
        });
        registry.addExclusionArea(SpatialAnchorScreen.class, (screen, consumer) -> {
            for (var area : screen.viewerExclusionAreas())
                consumer.accept(new Bounds(area.getX(), area.getY(), area.getWidth(), area.getHeight()));
        });
        registry.addExclusionArea(DimensionalEntangledLinkScreen.class, (screen, consumer) -> {
            for (var area : screen.viewerExclusionAreas())
                consumer.accept(new Bounds(area.getX(), area.getY(), area.getWidth(), area.getHeight()));
        });
        registry.addExclusionArea(EntangledLinkScreen.class, (screen, consumer) -> {
            for (var area : screen.viewerExclusionAreas())
                consumer.accept(new Bounds(area.getX(), area.getY(), area.getWidth(), area.getHeight()));
        });
        registry.addExclusionArea(dev.latrox.rematter.client.StorageBinScreen.class, (screen, consumer) -> {
            for (var area : screen.viewerExclusionAreas())
                consumer.accept(new Bounds(area.getX(), area.getY(), area.getWidth(), area.getHeight()));
        });
        registry.addExclusionArea(dev.latrox.rematter.client.FluidPumpScreen.class, (screen, consumer) -> {
            for (var area : screen.viewerExclusionAreas())
                consumer.accept(new Bounds(area.getX(), area.getY(), area.getWidth(), area.getHeight()));
        });
        registry.addExclusionArea(dev.latrox.rematter.client.ChargingPadScreen.class, (screen, consumer) -> {
            for (var area : screen.viewerExclusionAreas())
                consumer.accept(new Bounds(area.getX(), area.getY(), area.getWidth(), area.getHeight()));
        });
        registry.addExclusionArea(dev.latrox.rematter.client.MatterVoidScreen.class, (screen, consumer) -> {
            for (var area : screen.viewerExclusionAreas())
                consumer.accept(new Bounds(area.getX(), area.getY(), area.getWidth(), area.getHeight()));
        });
        registry.addExclusionArea(dev.latrox.rematter.client.PipeConnectorScreen.class, (screen, consumer) -> {
            for (var area : screen.viewerExclusionAreas())
                consumer.accept(new Bounds(area.getX(), area.getY(), area.getWidth(), area.getHeight()));
        });
        ChemistryRegistry catalogue = ClientChemistry.current();
        displayed = catalogue;
        displayedPreparation = PreparationRecipes.clientRecipes();
        displayedCrystalFuels = dev.latrox.rematter.network.ClientCrystalFuels.current();
        displayedCrystalFuelsSynced = dev.latrox.rematter.network.ClientCrystalFuels.isSynced();
        var preparationCategories = new EnumMap<MachineKind, EmiRecipeCategory>(MachineKind.class);
        for (var machine : PreparationDisplay.MACHINES) {
            var preparation = new EmiRecipeCategory(Identifier.fromNamespaceAndPath("rematter", "preparation/" + machine.id()),
                    EmiStack.of(ModContent.MACHINES.get(machine).get())) {
                @Override public Component getName() { return Component.translatable("block.rematter." + machine.id()); }
            };
            preparationCategories.put(machine, preparation);
            registry.addCategory(preparation);
            registry.addWorkstation(preparation, (EmiStack) preparation.icon);
        }
        registry.addWorkstation(dev.emi.emi.api.recipe.VanillaEmiRecipeCategories.SMELTING,
                EmiStack.of(ModContent.MACHINES.get(MachineKind.SINTER_FURNACE).get()));
        for (var recipe : PreparationDisplay.from(displayedPreparation))
            registry.addRecipe(new PreparationEmiRecipe(preparationCategories.get(recipe.machine()), recipe));
        var crystalFuelCategories = new EnumMap<MachineKind, EmiRecipeCategory>(MachineKind.class);
        for (var machine : dev.latrox.rematter.compat.CrystalFuelDisplay.MACHINES) {
            var fuelCategory = new EmiRecipeCategory(Identifier.fromNamespaceAndPath("rematter", "crystal_fuel/" + machine.id()),
                    EmiStack.of(ModContent.MACHINES.get(machine).get())) {
                @Override public Component getName() { return Component.translatable("block.rematter." + machine.id()); }
            };
            crystalFuelCategories.put(machine, fuelCategory);
            registry.addCategory(fuelCategory);
            registry.addWorkstation(fuelCategory, (EmiStack) fuelCategory.icon);
        }
        for (var fuel : dev.latrox.rematter.compat.CrystalFuelDisplay.from(displayedCrystalFuels))
            registry.addRecipe(new CrystalFuelEmiRecipe(crystalFuelCategories.get(fuel.machine()), fuel));
        var energyReactorCategory = new EmiRecipeCategory(Identifier.fromNamespaceAndPath("rematter", "energy_reactor"),
                EmiStack.of(ModContent.MACHINES.get(MachineKind.ENERGY_REACTOR).get())) {
            @Override public Component getName() { return Component.translatable("block.rematter.energy_reactor_controller"); }
        };
        registry.addCategory(energyReactorCategory);
        registry.addWorkstation(energyReactorCategory, (EmiStack) energyReactorCategory.icon);
        registry.removeEmiStacks(EmiStack.of(ModContent.AUTOMATION_PATTERN.get()));
        registry.removeEmiStacks(EmiStack.of(ModContent.RECOVERED_MATTER.get()));
        for (var reactorEntry : EnergyReactorDisplay.entries(catalogue, displayedCrystalFuels, displayedCrystalFuelsSynced)) {
            registry.addRecipe(new EnergyReactorEmiRecipe(energyReactorCategory, reactorEntry));
        }
        var passiveGenCategory = new EmiRecipeCategory(Identifier.fromNamespaceAndPath("rematter", "passive_generation"),
                EmiStack.of(ModContent.MACHINES.get(MachineKind.THERMAL_GRADIENT_GENERATOR).get())) {
            @Override public Component getName() { return Component.translatable("gui.rematter.passive_gen.category"); }
        };
        registry.addCategory(passiveGenCategory);
        for (var machine : dev.latrox.rematter.compat.PassiveGeneratorDisplay.MACHINES) {
            registry.addWorkstation(passiveGenCategory, EmiStack.of(ModContent.MACHINES.get(machine).get()));
        }
        for (var passiveEntry : dev.latrox.rematter.compat.PassiveGeneratorDisplay.entries()) {
            registry.addRecipe(new PassiveGeneratorEmiRecipe(passiveGenCategory, passiveEntry));
        }
        var categories = new EnumMap<ChemistryViewer.Category, EmiRecipeCategory>(ChemistryViewer.Category.class);
        for (var value : ChemistryViewer.Category.values()) {
            var machines = value.machines();
            var category = new EmiRecipeCategory(Identifier.fromNamespaceAndPath("rematter", value.id()),
                    EmiStack.of(ModContent.MACHINES.get(machines.getFirst()).get())) {
                @Override public Component getName() { return value.title(); }
            };
            categories.put(value, category);
            registry.addCategory(category);
            for (var machine : machines) registry.addWorkstation(category, EmiStack.of(ModContent.MACHINES.get(machine).get()));
        }
        var entries = ChemistryViewer.entries(catalogue);
        ChemistryViewer.substances(entries).forEach(key -> registry.addEmiStack(new MatterEmiStack(key, 1)));
        for (var entry : entries) {
            var inputs = new ArrayList<EmiIngredient>();
            if (!entry.consumedChoices().isEmpty()) inputs.add(ingredient(entry.consumedChoices()));
            entry.inputs().forEach(matter -> inputs.add(new MatterEmiStack(matter.key(), matter.amount())));
            var outputs = new ArrayList<EmiStack>();
            entry.produced().ifPresent(resource -> outputs.add(stack(resource)));
            entry.outputs().forEach(matter -> outputs.add(new MatterEmiStack(matter.key(), matter.amount())));
            registry.addRecipe(new ChemistryEmiRecipe(categories.get(entry.category()), entry.id(), inputs, outputs,
                    entry.energy(), entry.ticks(), entry.notes(), entry.researchTargets(), entry.requiredKnownProduct()));
        }
    }

    private static MatterEmiStack matterStack(SubstanceDetails.Hover value) {
        // A ghost filter has zero stored units; recipe lookup still asks about one formula unit of the same phase.
        return new MatterEmiStack(value.key(), Math.max(1, value.amount()));
    }
    /** SEMI's generic label prefers mouse binds; these rows deliberately reserve both mouse buttons. */
    private static java.util.Optional<Component> keyboardBindingText(dev.emi.emi.input.EmiBind binding) {
        var keys = binding.boundKeys.stream().filter(key -> !key.isUnbound()
                && key.key().getType() != com.mojang.blaze3d.platform.InputConstants.Type.MOUSE).toList();
        if (keys.isEmpty()) return java.util.Optional.empty();
        var label = Component.empty();
        for (var key : keys) {
            if (!label.getSiblings().isEmpty()) label.append(" / ");
            label.append(key.getKeyText(net.minecraft.ChatFormatting.RESET));
        }
        return java.util.Optional.of(label.withStyle(style -> style.withColor(dev.latrox.rematter.client.UiPalette.MUTED & 0xffffff)));
    }
    private static Bounds substanceBounds(SubstanceHoverProvider screen) {
        var area = screen.substancePanelBounds();
        return new Bounds(area.getX(), area.getY(), area.getWidth(), area.getHeight());
    }

    private static EmiStack resolveResource(SubstanceHoverProvider.ResourceHover resource) {
        Identifier key = Identifier.tryParse(resource.id());
        if (key == null) return null;
        if (resource.fluid()) {
            return BuiltInRegistries.FLUID.containsKey(key) ? EmiStack.of(BuiltInRegistries.FLUID.getValue(key)) : null;
        }
        return BuiltInRegistries.ITEM.containsKey(key) ? EmiStack.of(new ItemStack(BuiltInRegistries.ITEM.getValue(key))) : null;
    }

    /** Pop only overlay layers so the anchor screen stays live for EMI's Back/Close history. */
    private static void showEmiStack(EmiStack target, boolean uses) {
        if (target == null || target.isEmpty()) return;
        var minecraft = Minecraft.getInstance();
        var layers = new ArrayList<net.minecraft.client.gui.screens.Screen>();
        while (minecraft.screen instanceof SubstanceScreenLayer layer && layer.isOverlayLayer()) {
            layers.add(minecraft.screen);
            minecraft.popGuiLayer();
        }
        if (!layers.isEmpty() && minecraft.screen != null) {
            net.minecraft.world.inventory.AbstractContainerMenu expectedMenu =
                    minecraft.screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> container
                            ? container.getMenu()
                            : null;
            viewerReturn = new ViewerReturn(minecraft.screen, expectedMenu, List.copyOf(layers.reversed()));
        }
        if (uses) EmiApi.displayUses(target); else EmiApi.displayRecipes(target);
        // No matching recipe leaves SEMI on the anchor screen; return the layers immediately in that case.
        restoreViewerLayers(null);
    }

    /** Runs after an actual native EMI Back/Close, not while a recipe result is being shown. */
    private static void restoreViewerLayers(net.neoforged.neoforge.client.event.ClientTickEvent.Post event) {
        var context = viewerReturn;
        if (context == null) return;
        var minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.screen == null
                || (context.expectedMenu() != null && minecraft.player.containerMenu != context.expectedMenu())) {
            viewerReturn = null;
            return;
        }
        if (minecraft.screen != context.anchor()) return;
        viewerReturn = null;
        for (var layer : context.layers()) minecraft.pushGuiLayer(layer);
    }

    /** Run before SEMI's global key handler so a normal Screen layer retains its real container context. */
    private static void layerKeyPressed(net.neoforged.neoforge.client.event.ScreenEvent.KeyPressed.Pre event) {
        if (!(event.getScreen() instanceof SubstanceScreenLayer layer) || !SubstanceDetails.viewerAvailable() || EmiApi.isSearchFocused()) return;
        if (event.getScreen().getFocused() instanceof net.minecraft.client.gui.components.EditBox text && text.canConsumeInput()) return;
        var key = event.getKeyEvent();
        boolean recipes = dev.emi.emi.config.EmiConfig.viewRecipes.matchesKey(key.key(), key.scancode());
        boolean uses = dev.emi.emi.config.EmiConfig.viewUses.matchesKey(key.key(), key.scancode());
        if (!recipes && !uses) return;
        var minecraft = Minecraft.getInstance();
        double mx = minecraft.mouseHandler.getScaledXPos(minecraft.getWindow());
        double my = minecraft.mouseHandler.getScaledYPos(minecraft.getWindow());
        var hover = layer.substanceAt(mx, my);
        if (hover.isPresent()) {
            event.setCanceled(true);
            showEmiStack(matterStack(hover.get()), !recipes && uses);
            return;
        }
        var resource = layer.resourceAt(mx, my);
        if (resource.isPresent()) {
            EmiStack resolved = resolveResource(resource.get());
            if (resolved != null) {
                event.setCanceled(true);
                showEmiStack(resolved, !recipes && uses);
            }
        }
    }

    private static EmiIngredient ingredient(List<ChemistryViewer.Resource> resources) {
        if (resources.size() == 1) return stack(resources.getFirst());
        long amount = resources.getFirst().amount();
        return EmiIngredient.of(resources.stream()
                .map(resource -> EmiStack.of(BuiltInRegistries.ITEM.getValue(resource.id())))
                .toList(), amount);
    }

    private static EmiStack stack(ChemistryViewer.Resource resource) {
        return resource.fluid() ? EmiStack.of(BuiltInRegistries.FLUID.getValue(resource.id()), resource.amount())
                : EmiStack.of(new ItemStack(BuiltInRegistries.ITEM.getValue(resource.id()), resource.amount()));
    }
}
