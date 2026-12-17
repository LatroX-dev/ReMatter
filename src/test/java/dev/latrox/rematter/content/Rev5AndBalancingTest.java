package dev.latrox.rematter.content;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonParser;
import dev.latrox.rematter.celltransfer.CellTransferMenu;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.client.CellTransferScreen;
import dev.latrox.rematter.client.ChemicalTankScreen;
import dev.latrox.rematter.client.ConfigurationCardScreen;
import dev.latrox.rematter.client.DimensionalEntangledLinkScreen;
import dev.latrox.rematter.client.EnergyCubeScreen;
import dev.latrox.rematter.client.EntangledLinkScreen;
import dev.latrox.rematter.client.MachineScreen;
import dev.latrox.rematter.client.MatterCableRelayScreen;
import dev.latrox.rematter.client.MatterLevelEmitterScreen;
import dev.latrox.rematter.client.MatterMonitorScreen;
import dev.latrox.rematter.client.PipeValveScreen;
import dev.latrox.rematter.client.SpatialAnchorScreen;
import dev.latrox.rematter.client.WirelessAccessPointScreen;
import dev.latrox.rematter.energy.EnergyCubeMenu;
import dev.latrox.rematter.guide.ItemGuidance;
import dev.latrox.rematter.primal.DimensionalEntangledLinkMenu;
import dev.latrox.rematter.primal.EntangledLinkMenu;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.resources.Identifier;
import org.anti_ad.mc.ipn.api.IPNIgnore;
import org.anti_ad.mc.ipn.api.IPNPlayerSideOnly;
import org.junit.jupiter.api.Test;

/** Unit tests for Rev 5 features, balancing invariants, Primal cables/pipes, TankFilter, Monitor walls, Config Card mask, and IPN hints. */
final class Rev5AndBalancingTest {
    private static final Path RESOURCES = Path.of("src/main/resources");

    @Test
    void primalCableAndPipeTiersMatchDesignSpecs() {
        assertEquals(1_024, MatterCableBlock.Tier.PRIMAL.networkLimit());
        assertEquals(65_536, MatterCableBlock.Tier.PRIMAL.matterRate());
        assertEquals(16_777_216, MatterCableBlock.Tier.PRIMAL.energyRate());
        assertEquals(512_000, PipeTier.PRIMAL.ratePerTick());
        assertEquals("primal_fluid_pipe", PipeTier.PRIMAL.blockId(PipeMedium.FLUID));
        assertEquals("primal_gas_pipe", PipeTier.PRIMAL.blockId(PipeMedium.GAS));
        assertTrue(ItemGuidance.forItem("rematter:primal_matter_cable").isPresent());
        assertTrue(ItemGuidance.forItem("rematter:primal_fluid_pipe").isPresent());
        assertTrue(ItemGuidance.forItem("rematter:primal_gas_pipe").isPresent());
        // Pure Primal route (ordinal 3) must NOT collide with NO_CABLE sentinel; cableless route must still resolve to 0 (BASIC).
        assertEquals(MatterCableBlock.Tier.PRIMAL.ordinal(), ControllerThroughput.bestTier(
                "worker", Set.of("drive"),
                java.util.Map.of("cable", MatterCableBlock.Tier.PRIMAL.ordinal()),
                java.util.Map.of("worker", List.of("cable"), "cable", List.of("worker", "drive"), "drive", List.of("cable"))));
        assertEquals(0, ControllerThroughput.bestTier(
                "worker", Set.of("drive"),
                java.util.Map.of(),
                java.util.Map.of("worker", List.of("drive"), "drive", List.of("worker"))));
    }

    @Test
    void cellHousingIsUsedExclusivelyInDriveCellRecipesAndOldGeneratorIdsAreGone() throws Exception {
        Set<String> allowedCellRecipes = Set.of(
                "matter_cell_4m.json",
                "matter_cell_16m.json",
                "matter_cell_64m.json",
                "matter_cell_256m.json",
                "void_matter_cell.json",
                "primal_cell_16k.json",
                "primal_cell_64k.json",
                "primal_cell_256k.json",
                "primal_cell_1m.json",
                "primal_cell_4m.json");
        Path recipeDir = RESOURCES.resolve("data/rematter/recipe");
        try (var files = Files.list(recipeDir)) {
            for (Path recipe : files.filter(p -> p.toString().endsWith(".json")).toList()) {
                String name = recipe.getFileName().toString();
                String raw = Files.readString(recipe);
                var obj = JsonParser.parseString(raw).getAsJsonObject();
                String resultId = obj.has("result")
                        ? (obj.get("result").isJsonObject() ? obj.getAsJsonObject("result").get("id").getAsString() : obj.get("result").getAsString())
                        : "";
                if (!resultId.equals("rematter:cell_housing") && raw.contains("rematter:cell_housing")) {
                    assertTrue(allowedCellRecipes.contains(name),
                            "rematter:cell_housing must ONLY be used in Drive Cell recipes, found in: " + name);
                }
            }
        }
        // New technical components must have item definitions, recipes, and ItemGuidance specs.
        for (String component : List.of("resonant_circuit", "pressure_seal", "display_panel")) {
            assertTrue(Files.isRegularFile(RESOURCES.resolve("assets/rematter/items/" + component + ".json")), component);
            assertTrue(Files.isRegularFile(recipeDir.resolve(component + ".json")), component);
            assertEquals(ItemGuidance.Role.COMPONENT, ItemGuidance.forItem("rematter:" + component).orElseThrow().role());
        }
        // Old un-released passive generator IDs must not exist in ANY data/datapack JSON (recipes, tags, loot, research).
        List<String> legacyIds = List.of("wind_turbine", "photovoltaic_collector", "resonance_harvester");
        for (String legacy : legacyIds) {
            assertFalse(Files.exists(RESOURCES.resolve("assets/rematter/items/" + legacy + ".json")), legacy);
            assertFalse(Files.exists(recipeDir.resolve(legacy + ".json")), legacy);
        }
        for (Path root : List.of(RESOURCES.resolve("data/rematter"), Path.of("integrations/reforging/datapack"))) {
            try (var walk = Files.walk(root)) {
                for (Path file : walk.filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".json")).toList()) {
                    String content = Files.readString(file);
                    for (String legacy : legacyIds) {
                        assertFalse(content.contains(legacy), "Legacy generator ID '" + legacy + "' found in " + file);
                    }
                }
            }
        }
        // P0-01: All 5 Energy Matrix recipes must use rematter:energy_upgrade_shaped so filled cubes cannot lose FE/items.
        for (String matrixRecipe : List.of(
                "energy_matrix_controller.json",
                "energy_matrix_cell.json",
                "reinforced_energy_matrix_cell.json",
                "resonant_energy_matrix_cell.json",
                "primal_energy_matrix_cell.json")) {
            var obj = JsonParser.parseString(Files.readString(recipeDir.resolve(matrixRecipe))).getAsJsonObject();
            assertEquals("rematter:energy_upgrade_shaped", obj.get("type").getAsString(),
                    matrixRecipe + " must use rematter:energy_upgrade_shaped");
        }
        for (String renamed : List.of("wind_generator", "photovoltaic_generator", "resonance_generator", "thermal_gradient_generator")) {
            assertTrue(Files.isRegularFile(RESOURCES.resolve("assets/rematter/items/" + renamed + ".json")), renamed);
            assertTrue(Files.isRegularFile(recipeDir.resolve(renamed + ".json")), renamed);
            assertEquals(ItemGuidance.Role.GENERATOR, ItemGuidance.forItem("rematter:" + renamed).orElseThrow().role());
        }
    }

    @Test
    void tankFilterRoundTripsAllKindsAndRejectsMalformedNbt() {
        var matter = TankFilter.ofMatter(SubstanceKey.of("rematter:hydrogen", Phase.GAS));
        var fluid = TankFilter.ofFluid(Identifier.fromNamespaceAndPath("minecraft", "water"));
        var chem = TankFilter.ofChemical(Identifier.fromNamespaceAndPath("mekanism", "lithium"));

        for (var filter : List.of(TankFilter.NONE, matter, fluid, chem)) {
            CompoundTag tag = new CompoundTag();
            filter.writeNbt(tag);
            assertEquals(filter, TankFilter.readNbtStrict(tag));
        }

        CompoundTag badKind = new CompoundTag();
        badKind.putString("filter_kind", "plasma");
        assertNull(TankFilter.readNbtStrict(badKind));

        CompoundTag badType = new CompoundTag();
        badType.putInt("filter_kind", 42);
        assertNull(TankFilter.readNbtStrict(badType));

        CompoundTag missingMatterPhase = new CompoundTag();
        missingMatterPhase.putString("filter_kind", "matter");
        missingMatterPhase.putString("filter_substance", "rematter:hydrogen");
        assertNull(TankFilter.readNbtStrict(missingMatterPhase));

        CompoundTag invalidFluidId = new CompoundTag();
        invalidFluidId.putString("filter_kind", "fluid");
        invalidFluidId.putString("filter_id", "NOT A VALID ID!!!");
        assertNull(TankFilter.readNbtStrict(invalidFluidId));
    }

    @Test
    void monitorWallPartitionAndAlertEvaluationAreDeterministic() {
        // 5x3 full wall stays one single rectangle.
        var full5x3 = new java.util.HashSet<MatterMonitorWall.GridCoord>();
        for (int c = 0; c < 5; c++) for (int r = 0; r < 3; r++) full5x3.add(new MatterMonitorWall.GridCoord(c, r));
        var rects = MatterMonitorWall.partitionRectangles(full5x3);
        assertEquals(1, rects.size());
        assertEquals(new MatterMonitorWall.WallRect(0, 0, 5, 3), rects.getFirst());

        // 6x1 strip splits deterministically into 5x1 + 1x1 with zero overlap and full coverage.
        var strip6 = new java.util.HashSet<MatterMonitorWall.GridCoord>();
        for (int c = 0; c < 6; c++) strip6.add(new MatterMonitorWall.GridCoord(c, 0));
        var stripRects = MatterMonitorWall.partitionRectangles(strip6);
        assertEquals(2, stripRects.size());
        assertEquals(5, stripRects.get(0).width());
        assertEquals(1, stripRects.get(1).width());

        // L-shape of 3 tiles splits cleanly into 2x1 + 1x1 without gaps or overlap.
        var lShape = Set.of(
                new MatterMonitorWall.GridCoord(0, 0),
                new MatterMonitorWall.GridCoord(1, 0),
                new MatterMonitorWall.GridCoord(0, 1));
        var lRects = MatterMonitorWall.partitionRectangles(lShape);
        assertEquals(2, lRects.size());
        assertEquals(3, lRects.stream().mapToInt(MatterMonitorWall.WallRect::area).sum());

        // P2-04: Overflow-safe percentage boundaries including Long.MAX_VALUE / 100 and Long.MAX_VALUE.
        assertEquals(0, MatterMonitorWall.safePercent(0L, 0L));
        assertEquals(0, MatterMonitorWall.safePercent(100L, 0L));
        assertEquals(0, MatterMonitorWall.safePercent(-5L, 100L));
        assertEquals(0, MatterMonitorWall.safePercent(0L, Long.MAX_VALUE));
        assertEquals(100, MatterMonitorWall.safePercent(Long.MAX_VALUE, Long.MAX_VALUE));
        assertEquals(0, MatterMonitorWall.safePercent((Long.MAX_VALUE / 100L) - 1L, Long.MAX_VALUE));
        assertEquals(1, MatterMonitorWall.safePercent((Long.MAX_VALUE / 100L) + 1L, Long.MAX_VALUE));
        assertEquals(49, MatterMonitorWall.safePercent(Long.MAX_VALUE / 2L, Long.MAX_VALUE));
        assertEquals(50, MatterMonitorWall.safePercent((Long.MAX_VALUE / 2L) + 1L, Long.MAX_VALUE));
        assertEquals(99, MatterMonitorWall.safePercent(Long.MAX_VALUE - 1L, Long.MAX_VALUE));
    }

    @Test
    void configurationCardNewSetupsAndApplyMaskRoundTripCleanly() {
        int validTankPorts = PortSides.pack(side -> switch (side) {
            case FRONT -> MachinePortMode.DISABLED;
            case LEFT -> MachinePortMode.FLUID_OUTPUT;
            default -> MachinePortMode.AUTOMATIC;
        });
        var tankSetup = new ConfigurationCardData.PressurizedTankSetup(
                PressurizedTankTier.RESONANT,
                ChemicalTankBlockEntity.TransferMode.DRAIN_TO_NETWORK,
                TankFilter.ofFluid(Identifier.fromNamespaceAndPath("minecraft", "lava")),
                true,
                validTankPorts,
                SecurityMode.TRUSTED);
        var tankCard = ConfigurationCardData.fromPressurizedTank(tankSetup)
                .withApplyMask(ConfigurationCardData.MASK_SIDES | ConfigurationCardData.MASK_MODE);
        assertEquals("pressurized_tank", tankCard.kind());
        assertEquals(ConfigurationCardData.MASK_SIDES | ConfigurationCardData.MASK_MODE, tankCard.applyMask());
        assertTrue(tankCard.hasMask(ConfigurationCardData.MASK_SIDES));
        assertFalse(tankCard.hasMask(ConfigurationCardData.MASK_FILTER));
        assertEquals(tankSetup, tankCard.pressurizedTankSetup().orElseThrow());

        var monitorSetup = new ConfigurationCardData.MatterMonitorSetup(
                MatterMonitorBlockEntity.DisplayMode.OVERVIEW,
                SubstanceKey.of("rematter:iron", Phase.SOLID),
                MatterMonitorBlockEntity.ThresholdMode.LOW_ALERT,
                30,
                10,
                SecurityMode.PUBLIC);
        var monitorCard = ConfigurationCardData.fromMatterMonitor(monitorSetup);
        assertEquals("matter_monitor", monitorCard.kind());
        assertEquals(monitorSetup, monitorCard.matterMonitorSetup().orElseThrow());

        // P1-07: Level Emitter resourceFilter AND inactive non-zero resetThreshold round-trip cleanly.
        var emitterSetup = new ConfigurationCardData.EmitterSetup(
                MatterLevelEmitterBlockEntity.SensorMode.FLUID_LEVEL,
                null,
                Identifier.fromNamespaceAndPath("minecraft", "water"),
                5_000L,
                true,
                false,
                450L,
                SecurityMode.TRUSTED);
        var emitterCard = ConfigurationCardData.fromLevelEmitter(emitterSetup);
        assertEquals(emitterSetup, emitterCard.levelEmitterSetup().orElseThrow());
        assertEquals(450L, emitterCard.levelEmitterSetup().orElseThrow().resetThreshold());

        // P1-08: Strict parsing rejects wrong-typed optional fields, invalid masks, unknown tiers/enums, bad ports, and bad valve filters.
        CompoundTag badMask = tankCard.copyTag();
        badMask.putString("apply_mask", "all");
        var badMaskCard = new ConfigurationCardData(badMask);
        assertEquals("invalid", badMaskCard.kind());
        assertEquals(0, badMaskCard.applyMask());
        assertTrue(badMaskCard.pressurizedTankSetup().isEmpty());
        assertNull(badMaskCard.sanitizedForMenu());

        CompoundTag badMaskBits = tankCard.copyTag();
        badMaskBits.putInt("apply_mask", 0x100);
        assertEquals("invalid", new ConfigurationCardData(badMaskBits).kind());

        CompoundTag badFilterType = tankCard.copyTag();
        badFilterType.putString("filter", "minecraft:water");
        assertTrue(new ConfigurationCardData(badFilterType).pressurizedTankSetup().isEmpty());

        CompoundTag emptyFilterTag = tankCard.copyTag();
        emptyFilterTag.put("filter", new CompoundTag());
        assertNull(TankFilter.readCardNbtStrict(new CompoundTag()));
        assertTrue(new ConfigurationCardData(emptyFilterTag).pressurizedTankSetup().isEmpty());

        CompoundTag unknownFilterTag = tankCard.copyTag();
        CompoundTag unknownInner = new CompoundTag();
        unknownInner.putInt("unknown_future_key", 1);
        unknownFilterTag.put("filter", unknownInner);
        assertNull(TankFilter.readCardNbtStrict(unknownInner));
        assertTrue(new ConfigurationCardData(unknownFilterTag).pressurizedTankSetup().isEmpty());

        CompoundTag badTier = tankCard.copyTag();
        badTier.putString("source", "nonexistent_tier");
        assertTrue(new ConfigurationCardData(badTier).pressurizedTankSetup().isEmpty());

        CompoundTag badVoidExcess = tankCard.copyTag();
        badVoidExcess.put("void_excess", ByteTag.valueOf((byte) 2));
        assertTrue(new ConfigurationCardData(badVoidExcess).pressurizedTankSetup().isEmpty());

        CompoundTag badTankPortsNibble = tankCard.copyTag();
        badTankPortsNibble.putInt("ports", 0x123);
        assertTrue(new ConfigurationCardData(badTankPortsNibble).pressurizedTankSetup().isEmpty());
        assertFalse(PortSides.validPackedTankPorts(0x123));
        assertFalse(PortSides.validPackedTankPorts(0x0F000A));
        assertFalse(PortSides.validPackedTankPorts(0x0100000A));

        CompoundTag badValveTag = new CompoundTag();
        badValveTag.putInt("schema", ConfigurationCardData.SCHEMA);
        badValveTag.putString("kind", "pipe_valve");
        ListTag badFilters = new ListTag();
        badFilters.add(StringTag.valueOf("minecraft:water"));
        badFilters.add(StringTag.valueOf("NOT A VALID ID!!!"));
        badValveTag.put("filters", badFilters);
        assertTrue(new ConfigurationCardData(badValveTag).pipeValveSetup().isEmpty());

        // P1-08: sanitizedForMenu() strips arbitrary injected NBT bloat while preserving valid fields & apply_mask.
        CompoundTag bloatedTag = tankCard.copyTag();
        bloatedTag.putString("arbitrary_bloat", "X".repeat(32_768));
        var bloatedCard = new ConfigurationCardData(bloatedTag);
        var sanitized = bloatedCard.sanitizedForMenu();
        assertNotNull(sanitized);
        assertFalse(sanitized.copyTag().contains("arbitrary_bloat"));
        assertEquals(tankSetup, sanitized.pressurizedTankSetup().orElseThrow());
        assertEquals(tankCard.applyMask(), sanitized.applyMask());
    }

    @Test
    void allReMatterContainerScreensAndMenusCarryCompileOnlyIpnAnnotationsAndLoadWithoutIpnStub() throws Exception {
        // Dynamically discover EVERY concrete AbstractContainerScreen & AbstractContainerMenu subclass in compiled main classes!
        Path classesRoot = Path.of("build/classes/java/main");
        assertTrue(Files.isDirectory(classesRoot), "Expected compiled main classes at " + classesRoot);
        Set<Class<?>> discoveredScreens = new HashSet<>();
        Set<Class<?>> discoveredMenus = new HashSet<>();
        Class<?> screenBase = net.minecraft.client.gui.screens.inventory.AbstractContainerScreen.class;
        Class<?> menuBase = net.minecraft.world.inventory.AbstractContainerMenu.class;
        try (var walk = Files.walk(classesRoot.resolve("dev/latrox/rematter"))) {
            for (Path clsFile : walk.filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".class")).toList()) {
                String rel = classesRoot.relativize(clsFile).toString().replace('\\', '/');
                if (rel.contains("$")) continue;
                String className = rel.substring(0, rel.length() - ".class".length()).replace('/', '.');
                Class<?> cls = Class.forName(className, false, Rev5AndBalancingTest.class.getClassLoader());
                if (java.lang.reflect.Modifier.isAbstract(cls.getModifiers())) continue;
                if (screenBase.isAssignableFrom(cls)) discoveredScreens.add(cls);
                if (menuBase.isAssignableFrom(cls)) discoveredMenus.add(cls);
            }
        }
        assertEquals(19, discoveredScreens.size(), "Expected exactly 19 ReMatter container screens, found: " + discoveredScreens);
        assertEquals(19, discoveredMenus.size(), "Expected exactly 19 ReMatter container menus, found: " + discoveredMenus);
        for (Class<?> cls : discoveredScreens) {
            assertTrue(cls.isAnnotationPresent(IPNIgnore.class), cls.getName() + " missing @IPNIgnore");
            assertTrue(cls.isAnnotationPresent(IPNPlayerSideOnly.class), cls.getName() + " missing @IPNPlayerSideOnly");
        }
        for (Class<?> cls : discoveredMenus) {
            assertTrue(cls.isAnnotationPresent(IPNIgnore.class), cls.getName() + " missing @IPNIgnore");
            assertTrue(cls.isAnnotationPresent(IPNPlayerSideOnly.class), cls.getName() + " missing @IPNPlayerSideOnly");
        }

        // Verify isolated ClassLoader that explicitly blocks org.anti_ad.* can load and reflect annotations on all discovered menus and screens without IPN installed!
        ClassLoader noIpnParent = new ClassLoader(Rev5AndBalancingTest.class.getClassLoader()) {
            @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (name.startsWith("org.anti_ad.")) {
                    throw new ClassNotFoundException("IPN deliberately absent in standalone test: " + name);
                }
                return super.loadClass(name, resolve);
            }
        };
        try (var isolated = new URLClassLoader(new URL[]{classesRoot.toUri().toURL()}, noIpnParent) {
            @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (name.startsWith("org.anti_ad.")) {
                    throw new ClassNotFoundException("IPN deliberately absent: " + name);
                }
                if (name.startsWith("dev.latrox.rematter.")) {
                    Class<?> loaded = findLoadedClass(name);
                    if (loaded == null) loaded = findClass(name);
                    if (resolve) resolveClass(loaded);
                    return loaded;
                }
                return super.loadClass(name, resolve);
            }
        }) {
            for (Class<?> cls : discoveredMenus) {
                Class<?> reloaded = Class.forName(cls.getName(), false, isolated);
                assertEquals(0, reloaded.getDeclaredAnnotations().length,
                        "Expected missing optional IPN runtime annotations to be silently ignored on " + cls.getName());
            }
            for (Class<?> cls : discoveredScreens) {
                Class<?> reloaded = Class.forName(cls.getName(), false, isolated);
                assertEquals(0, reloaded.getDeclaredAnnotations().length,
                        "Expected missing optional IPN runtime annotations to be silently ignored on " + cls.getName());
            }
        }
    }

    @Test
    void voidAndFiniteCellsShareRoleAndAllGuidanceKeysExistInBothLanguages() throws Exception {
        for (String cell : List.of("matter_cell_4m", "matter_cell_16m", "matter_cell_64m", "matter_cell_256m", "void_matter_cell")) {
            assertEquals(ItemGuidance.Role.MATTER_CELL, ItemGuidance.forItem("rematter:" + cell).orElseThrow().role(), cell);
        }
        for (String primal : List.of("primal_cell_16k", "primal_cell_64k", "primal_cell_256k", "primal_cell_1m", "primal_cell_4m")) {
            assertEquals(ItemGuidance.Role.PRIMAL_CELL, ItemGuidance.forItem("rematter:" + primal).orElseThrow().role(), primal);
        }
        var en = JsonParser.parseString(Files.readString(RESOURCES.resolve("assets/rematter/lang/en_us.json"))).getAsJsonObject();
        var de = JsonParser.parseString(Files.readString(RESOURCES.resolve("assets/rematter/lang/de_de.json"))).getAsJsonObject();
        assertTrue(en.has("tooltip.rematter.guidance.hold_shift"));
        assertTrue(de.has("tooltip.rematter.guidance.hold_shift"));
        assertFalse(en.get("screen.rematter.config_card.mask_hint.security").getAsString().toLowerCase(java.util.Locale.ROOT).contains("operator"));
        assertFalse(de.get("screen.rematter.config_card.mask_hint.security").getAsString().toLowerCase(java.util.Locale.ROOT).contains("operator"));
        assertEquals(en.keySet(), de.keySet());
        var shiftItems = ItemGuidance.items().stream()
                .filter(id -> !ItemGuidance.forItem(id).orElseThrow().shiftDetails().isEmpty())
                .collect(Collectors.toSet());
        assertTrue(shiftItems.containsAll(Set.of(
                "rematter:crystal_generator", "rematter:resonance_generator", "rematter:pressurized_tank",
                "rematter:primal_matter_cable", "rematter:primal_fluid_pipe", "rematter:primal_gas_pipe",
                "rematter:matter_monitor", "rematter:configuration_card", "rematter:pipe_valve")));
    }
}
