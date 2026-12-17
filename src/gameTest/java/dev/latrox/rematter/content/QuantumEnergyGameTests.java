package dev.latrox.rematter.content;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.content.MachinePortMode.Side;
import dev.latrox.rematter.content.QuantumConnectorBlock.Mode;
import dev.latrox.rematter.energy.EnergyCubeBlockEntity;
import dev.latrox.rematter.energy.EnergyCubeTier;
import dev.latrox.rematter.primal.PrimalContent;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.equipment.Equippable;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.transfer.transaction.Transaction;

/** Real loaded blocks, sided NeoForge energy handlers and server-side player inventories. */
@EventBusSubscriber(modid = "rematter")
public final class QuantumEnergyGameTests {
    private static final BlockPos HUB = new BlockPos(4, 2, 2);
    private static final Map<String, Consumer<GameTestHelper>> TESTS = Map.ofEntries(
            Map.entry("quantum_frame_color_and_binding", QuantumEnergyGameTests::frame),
            Map.entry("quantum_overview_device_and_connector_labels", QuantumEnergyGameTests::labels),
            Map.entry("quantum_private_cable_and_surplus", QuantumEnergyGameTests::cable),
            Map.entry("quantum_duplicate_identity_isolation", QuantumEnergyGameTests::duplicates),
            Map.entry("quantum_crafting_controller_and_pair", QuantumEnergyGameTests::crafting),
            Map.entry("quantum_loaded_dimensions", QuantumEnergyGameTests::dimensions),
            Map.entry("quantum_real_ticks_priority_and_limits", QuantumEnergyGameTests::distribution),
            Map.entry("quantum_console_has_no_power_ports", QuantumEnergyGameTests::ports),
            Map.entry("quantum_persisted_network_and_unknown_schema", QuantumEnergyGameTests::persistence),
            Map.entry("quantum_external_port_transactions", QuantumEnergyGameTests::externalPort),
            Map.entry("quantum_portable_devices_and_recovery", QuantumEnergyGameTests::move),
            Map.entry("quantum_wrench_and_card_permissions", QuantumEnergyGameTests::tools),
            Map.entry("quantum_network_access_and_detachment", QuantumEnergyGameTests::access),
            Map.entry("quantum_storage_shortfall_and_surplus", QuantumEnergyGameTests::storage),
            Map.entry("quantum_charging_opt_in_and_restore", QuantumEnergyGameTests::chargingSettings),
            Map.entry("quantum_charging_legacy_slot_migration", QuantumEnergyGameTests::legacyCharging),
            Map.entry("quantum_charging_independent_slots", QuantumEnergyGameTests::chargingSlots),
            Map.entry("quantum_charging_debits_owner_once", QuantumEnergyGameTests::charging));

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath("rematter_tests", path);
    }

    @SubscribeEvent public static void functions(net.neoforged.neoforge.registries.RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, r -> TESTS.forEach((name, test) -> r.register(id(name), test)));
    }

    @SubscribeEvent public static void tests(RegisterGameTestsEvent event) {
        var env = event.registerEnvironment(id("quantum_energy_environment"));
        TESTS.forEach((name, test) -> event.registerTest(id(name), new FunctionGameTestInstance(
                ResourceKey.create(Registries.TEST_FUNCTION, id(name)),
                new TestData<>(env, id("empty"), 100, 0, true, Rotation.NONE, false, 1, 1, true, 2))));
    }

    private static QuantumControllerBlockEntity controller(GameTestHelper h, Player player) {
        h.setBlock(HUB, ModContent.QUANTUM_CONTROLLER.get());
        var hub = h.getBlockEntity(HUB, QuantumControllerBlockEntity.class);
        h.assertTrue(hub.interact(player), "Controller could not be claimed");
        h.assertTrue(hub.networkId() == null && hub.chargingMask() == 0, "A console silently created or selected a network");
        var network = hub.createNetwork(player, "Energy", 0, SecurityMode.PRIVATE);
        h.assertTrue(network != null && network == selected(hub) && network.online(), "New network did not register");
        return hub;
    }

    private static QuantumNetwork selected(QuantumControllerBlockEntity hub) {
        return Objects.requireNonNull(hub.network(hub.networkId()));
    }

    private static QuantumConnectorBlockEntity connector(GameTestHelper h, Player player, BlockPos pos, Direction facing) {
        h.setBlock(pos, ModContent.QUANTUM_CONNECTOR.get().defaultBlockState().setValue(QuantumConnectorBlock.FACING, facing));
        var link = h.getBlockEntity(pos, QuantumConnectorBlockEntity.class);
        h.assertTrue(link.interact(player), "Connector could not be claimed");
        h.assertTrue(link.limit() == 0 && link.mode() == Mode.BIDIRECTIONAL, "Expected unlimited bidirectional default");
        return link;
    }

    private record Device(EnergyCubeBlockEntity cube, QuantumConnectorBlockEntity link) {}

    private static Device mount(GameTestHelper h, Player owner, QuantumControllerBlockEntity hub, int x, Mode mode) {
        var pos = new BlockPos(x, 2, 6);
        h.setBlock(pos, ModContent.ENERGY_CUBES.get(EnergyCubeTier.BASIC).get());
        var cube = h.getBlockEntity(pos, EnergyCubeBlockEntity.class);
        cube.placedBy(owner);
        Direction face = mode == Mode.OUTPUT ? Direction.UP : Direction.NORTH;
        if (mode == Mode.BIDIRECTIONAL) {
            var absolute = cube.getBlockPos();
            owner.setPos(absolute.getX() + .5, absolute.getY(), absolute.getZ() + .5);
            h.assertTrue(cube.cycleSide(owner, Side.FRONT), "Could not enable two-way cube face");
        }
        var link = connector(h, owner, pos.relative(face), face);
        link.setMode(mode);
        h.assertTrue(link.target().equals(cube.getBlockPos()) && link.endpoint() != null, "Wrong mounting face");
        h.assertTrue(link.selectNetwork(owner, hub.networkId()) && link.online(), "Could not join network");
        return new Device(cube, link);
    }

    private static void supply(GameTestHelper h, Device source, int amount) {
        try (var tx = Transaction.openRoot()) {
            var input = Objects.requireNonNull(source.cube.sidedEnergy(Direction.UP));
            h.assertTrue(input.insert(amount, tx) == amount, "Could not supply test FE");
            tx.commit();
        }
    }

    private static void crafting(GameTestHelper h) {
        var level = h.getLevel();
        var recipes = level.getServer().getRecipeManager();
        var blue = BuiltInRegistries.ITEM.getValue(Identifier.parse("rematter:blue_matrix_crystal"));
        var q = ModContent.RESONANT_CIRCUIT.get();
        var conductor = ModContent.ENDER_CONDUCTOR.get();
        var core = ModContent.ENERGY_CORE.get();
        var cable = ModContent.REINFORCED_MATTER_CABLE_ITEM.get();
        var hub = CraftingInput.of(3, 3, List.of(
                new ItemStack(q), new ItemStack(blue), new ItemStack(q),
                new ItemStack(conductor), new ItemStack(ModContent.MACHINE_FRAME.get()), new ItemStack(conductor),
                new ItemStack(Items.GLASS), new ItemStack(core), new ItemStack(PrimalContent.PRIMAL_CRYSTAL.get())));
        var pair = CraftingInput.of(3, 3, List.of(
                ItemStack.EMPTY, new ItemStack(blue), ItemStack.EMPTY,
                new ItemStack(conductor), new ItemStack(ModContent.OPTICAL_CIRCUIT.get()), new ItemStack(conductor),
                new ItemStack(cable), new ItemStack(core), new ItemStack(cable)));
        var controller = recipes.getRecipeFor(RecipeType.CRAFTING, hub, level).orElseThrow().value().assemble(hub);
        var links = recipes.getRecipeFor(RecipeType.CRAFTING, pair, level).orElseThrow().value().assemble(pair);
        h.assertTrue(controller.is(ModContent.QUANTUM_CONTROLLER_ITEM.get()) && controller.getCount() == 1
                && links.is(ModContent.QUANTUM_CONNECTOR_ITEM.get()) && links.getCount() == 2,
                "The two recipes must produce one controller and two connectors");
        h.succeed();
    }

    private static void dimensions(GameTestHelper h) {
        var nether = Objects.requireNonNull(h.getLevel().getServer().getLevel(Level.NETHER));
        var pos = new BlockPos(216, 160, 216);
        nether.getChunk(pos);
        h.assertTrue(nether.isEmptyBlock(pos) && nether.isEmptyBlock(pos.above()), "Expected an empty Nether fixture");
        try (var local = MenuPacketCapture.connect(h.getLevel()); var remote = MenuPacketCapture.connect(nether)) {
            var hub = controller(h, local.player());
            hub.configureNetwork(local.player(), hub.networkId(), "Crossing", 2, SecurityMode.PUBLIC);
            selected(hub).buffer.set(901);
            nether.setBlock(pos, ModContent.ENERGY_CUBES.get(EnergyCubeTier.BASIC).get().defaultBlockState(), Block.UPDATE_ALL);
            var cube = (EnergyCubeBlockEntity) Objects.requireNonNull(nether.getBlockEntity(pos));
            cube.placedBy(remote.player());
            nether.setBlock(pos.above(), ModContent.QUANTUM_CONNECTOR.get().defaultBlockState(), Block.UPDATE_ALL);
            var link = (QuantumConnectorBlockEntity) Objects.requireNonNull(nether.getBlockEntity(pos.above()));
            h.assertTrue(link.interact(remote.player()) && link.selectNetwork(remote.player(), hub.networkId()),
                    "Could not join the Overworld network in the Nether");
            h.assertTrue(link.networkColor() == 2, "Remote connector did not inherit controller color");
            hub.configureNetwork(local.player(), hub.networkId(), "Crossing", 4, SecurityMode.PUBLIC);
            h.assertTrue(link.networkColor() == 4, "Controller color did not update across dimensions");
            link.setMode(Mode.OUTPUT);
            link.setLimit(731);
            selected(hub).router.tick(h.getLevel());
            h.assertTrue(cube.energy() == 731 && selected(hub).buffer.getAmountAsLong() == 170,
                    "Cross-dimensional power did not respect the FE limit and exact debit");
        } finally {
            nether.setBlock(pos.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            nether.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        }
        h.succeed();
    }

    private static void distribution(GameTestHelper h) {
        // Wait for natural block entity registration, then sample exactly one and two server ticks.
        h.setBlock(HUB, ModContent.QUANTUM_CONTROLLER.get());
        h.runAfterDelay(2, () -> {
            try (var session = MenuPacketCapture.connect(h.getLevel())) {
                var owner = session.player();
                var hub = h.getBlockEntity(HUB, QuantumControllerBlockEntity.class);
                h.assertTrue(hub.interact(owner) && hub.createNetwork(owner, "Priority", 0, SecurityMode.PRIVATE) != null,
                        "Could not create a network on the loaded controller");
                var source = mount(h, owner, hub, 2, Mode.INPUT);
                var low = mount(h, owner, hub, 5, Mode.OUTPUT);
                var high = mount(h, owner, hub, 8, Mode.OUTPUT);
                source.link.setLimit(113);
                high.link.setLimit(72);
                high.link.setPriority(10);
                var net = selected(hub);
                supply(h, source, 226);
                h.setBlock(HUB, Blocks.AIR);
                h.runAfterDelay(1, () -> {
                    h.assertTrue(source.cube.energy() == 113 && high.cube.energy() == 72 && low.cube.energy() == 41,
                            "One tick must split 113 FE into 72 and 41 in priority order");
                    h.assertTrue(net.online() && net.buffer.getAmountAsLong() == 0, "Controller-free routing lost FE");
                    high.link.setRedstoneMode(RedstoneMode.HIGH);
                    h.runAfterDelay(1, () -> {
                        h.assertTrue(source.cube.energy() == 0 && high.cube.energy() == 72 && low.cube.energy() == 154,
                                "Gated connector drew FE or allowance failed to refresh");
                        h.succeed();
                    });
                });
            }
        });
    }

    private static void ports(GameTestHelper h) {
        try (var session = MenuPacketCapture.connect(h.getLevel())) {
            var hub = controller(h, session.player());
            var level = h.getLevel();
            var pos = hub.getBlockPos();
            for (var face : Direction.values()) {
                h.assertTrue(level.getCapability(Capabilities.Energy.BLOCK, pos, face) == null,
                        "Controller exposed FE on " + face);
                h.assertFalse(CablePowerAccess.allowsEndpoint(hub.getBlockState(), face),
                        "Matter Cable accepted the controller as an endpoint on " + face);
            }
            h.assertTrue(level.getCapability(Capabilities.Energy.BLOCK, pos, null) == null, "Unsided FE capability");
            h.succeed();
        }
    }

    private static void cable(GameTestHelper h) {
        try (var session = MenuPacketCapture.connect(h.getLevel())) {
            var owner = session.player();
            var hub = controller(h, owner);
            var net = selected(hub);
            var level = h.getLevel();
            var wire = HUB.south();
            var absolute = h.absolutePos(wire);
            h.setBlock(wire.below(), ModContent.ENERGY_CUBES.get(EnergyCubeTier.BASIC).get());
            var target = h.getBlockEntity(wire.below(), EnergyCubeBlockEntity.class);
            target.placedBy(owner);
            h.setBlock(wire, ModContent.MATTER_CABLE.get());
            CableOwners.set(level, absolute, owner.getUUID(), SecurityMode.PRIVATE);
            var link = connector(h, owner, wire.south(), Direction.SOUTH);
            link.setMode(Mode.OUTPUT);
            link.setSecurityMode(owner, SecurityMode.PRIVATE);
            h.assertTrue(link.selectNetwork(owner, net.id()) && link.endpoint() != null, "Could not mount a private cable");
            net.buffer.set(64);
            try (var tx = Transaction.openRoot()) {
                h.assertTrue(link.endpoint().insert(64, tx) == 64, "Same-owner cable refused the connector");
            }
            h.assertTrue(target.energy() == 0, "Cable simulation left stored FE");
            CableOwners.set(level, absolute, java.util.UUID.randomUUID(), SecurityMode.PRIVATE);
            net.router.tick(level);
            h.assertTrue(link.endpoint() == null && net.buffer.getAmountAsLong() == 64 && target.energy() == 0,
                    "Connector sent FE through a foreign private cable");
            CableOwners.set(level, absolute, owner.getUUID(), SecurityMode.PRIVATE);
            net.router.tick(level);
            h.assertTrue(target.energy() == 64 && net.buffer.getAmountAsLong() == 0,
                    "Restoring cable ownership did not deliver exactly the reserved FE");
            CableOwners.set(level, absolute, null);
            h.succeed();
        }
    }

    private static void frame(GameTestHelper h) {
        try (var session = MenuPacketCapture.connect(h.getLevel())) {
            var owner = session.player();
            var hub = controller(h, owner);
            var first = connector(h, owner, new BlockPos(2, 2, 5), Direction.UP);
            var second = connector(h, owner, new BlockPos(6, 2, 5), Direction.DOWN);
            h.assertTrue(first.networkColor() == -1 && second.networkColor() == -1, "Unbound connector has a network frame");
            h.assertTrue(first.selectNetwork(owner, hub.networkId()) && second.selectNetwork(owner, hub.networkId()),
                    "Could not join color test network");
            var registries = h.getLevel().registryAccess();
            first.setCustomName("Private name");
            first.setMode(Mode.INPUT);
            second.setMode(Mode.OUTPUT);
            hub.setRedstoneMode(RedstoneMode.HIGH);
            for (int i = 0; i < QuantumControllerBlockEntity.COLOR_COUNT; i++) {
                hub.configureNetwork(owner, hub.networkId(), "Private name", i, SecurityMode.PRIVATE);
                var tag = first.getUpdateTag(registries);
                h.assertTrue(tag.size() == 1 && tag.getIntOr("frame_color", -1) == i, "World update contained private data");
                h.assertTrue(first.networkColor() == i && second.networkColor() == i, "Recolor missed a connected face");
                h.assertTrue(Integer.valueOf(i).equals(first.getModelData().get(QuantumConnectorBlockEntity.NETWORK_COLOR)),
                        "Model inlays did not follow the network color");
                h.assertTrue(first.mode() == Mode.INPUT && second.mode() == Mode.OUTPUT, "Recolor changed the transfer mode");
            }
            h.assertTrue(!first.saveWithoutMetadata(registries).contains("frame_color"), "Connector persisted a stale network color");
            h.assertTrue(first.selectNetwork(owner, null) && first.networkColor() == -1, "Disconnected face retained its frame");
            h.assertTrue(Integer.valueOf(-1).equals(first.getModelData().get(QuantumConnectorBlockEntity.NETWORK_COLOR)),
                    "Detached model retained its color");
            hub.configureNetwork(owner, hub.networkId(), "Other", 2, SecurityMode.PUBLIC);
            h.assertTrue(first.networkColor() == -1 && second.networkColor() == 2, "Recolor leaked to disconnected face");
            int custom = 0x01_38_B4_A7;
            h.assertTrue(hub.configureNetwork(owner, hub.networkId(), "Custom", custom, SecurityMode.PUBLIC)
                    && second.networkColor() == custom
                    && Integer.valueOf(custom).equals(second.getModelData().get(QuantumConnectorBlockEntity.NETWORK_COLOR))
                    && second.getUpdateTag(registries).getIntOr("frame_color", -1) == custom,
                    "Custom RGB did not reach the model and update tag");
            hub.configureNetwork(owner, hub.networkId(), "Other", 2, SecurityMode.PUBLIC);
            var saved = hub.saveWithoutMetadata(registries);
            h.setBlock(HUB, Blocks.AIR);
            h.assertTrue(second.online() && second.networkColor() == 2, "Removing the console cleared a live frame");
            h.setBlock(HUB, ModContent.QUANTUM_CONTROLLER.get());
            var reload = h.getBlockEntity(HUB, QuantumControllerBlockEntity.class);
            reload.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registries, saved));
            h.assertTrue(second.networkColor() == 2, "Reconnected face did not recover its controller color");
            var newer = second.saveWithoutMetadata(registries);
            newer.putInt("schema", 99);
            second.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registries, newer));
            h.assertTrue(second.locked() && second.networkColor() == -1, "Unsupported connector kept its old network frame");
            h.succeed();
        }
    }

    private static void labels(GameTestHelper h) {
        try (var session = MenuPacketCapture.connect(h.getLevel()); var other = MenuPacketCapture.connect(h.getLevel())) {
            var owner = session.player();
            var guest = other.player();
            var hub = controller(h, owner);
            hub.setSecurityMode(owner, SecurityMode.PUBLIC);
            hub.configureNetwork(owner, hub.networkId(), "Aurora", 5, SecurityMode.PUBLIC);
            var reserve = mount(h, owner, hub, 5, Mode.BIDIRECTIONAL);
            reserve.cube.setSecurityMode(owner, SecurityMode.PUBLIC);
            reserve.link.setSecurityMode(owner, SecurityMode.PUBLIC);
            reserve.cube.setCustomName("Reserve");
            var info = QuantumTelemetry.read(hub, owner).links().getFirst();
            h.assertTrue(info.deviceName().equals("Reserve") && info.connectorName().isEmpty(),
                    "A bare connector hid the attached device name");
            reserve.link.setCustomName("Basement");
            reserve.cube.setCustomName("Backup");
            info = QuantumTelemetry.read(hub, guest).links().getFirst();
            h.assertTrue(info.deviceName().equals("Backup") && info.connectorName().equals("Basement"),
                    "A label replaced the device name or hid a live rename");
            reserve.cube.setSecurityMode(owner, SecurityMode.PRIVATE);
            info = QuantumTelemetry.read(hub, guest).links().getFirst();
            h.assertTrue(info.deviceName().isEmpty() && info.connectorName().equals("Basement"),
                    "Public connector disclosed a private device name");
            reserve.link.setSecurityMode(owner, SecurityMode.PRIVATE);
            info = QuantumTelemetry.read(hub, guest).links().getFirst();
            h.assertTrue(info.connectorName().isEmpty() && info.deviceName().isEmpty(), "Private connector disclosed its label");
            info = QuantumTelemetry.read(hub, owner).links().getFirst();
            h.assertTrue(info.deviceName().equals("Backup") && info.connectorName().equals("Basement"),
                    "Private equipment name hidden from owner");
            reserve.cube.setCustomName("");
            info = QuantumTelemetry.read(hub, owner).links().getFirst();
            h.assertTrue(info.deviceName().isEmpty() && info.block() == reserve.cube.getBlockState().getBlock(),
                    "Unnamed device lost its localizable type");
            h.succeed();
        }
    }

    private static void duplicates(GameTestHelper h) {
        try (var session = MenuPacketCapture.connect(h.getLevel())) {
            var owner = session.player();
            var hub = controller(h, owner);
            var output = mount(h, owner, hub, 8, Mode.OUTPUT);
            selected(hub).buffer.set(500);
            var backup = HUB.east();
            var registry = h.getLevel().registryAccess();
            h.setBlock(backup, ModContent.QUANTUM_CONTROLLER.get());
            var copy = h.getBlockEntity(backup, QuantumControllerBlockEntity.class);
            copy.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registry,
                    hub.saveWithoutMetadata(registry)));
            var net = selected(hub);
            h.assertTrue(selected(copy) == net && output.link.network() == net, "A second console split the network");
            net.router.tick(h.getLevel());
            h.assertTrue(output.cube.energy() == 500 && net.buffer.getAmountAsLong() == 0, "Shared consoles duplicated FE");
            h.setBlock(backup, Blocks.AIR);
            h.setBlock(HUB, Blocks.AIR);
            net.router.tick(h.getLevel());
            h.assertTrue(output.link.online() && output.cube.energy() == 500, "Removing the consoles changed the balance");
            h.succeed();
        }
    }

    private static void persistence(GameTestHelper h) {
        try (var session = MenuPacketCapture.connect(h.getLevel())) {
            var owner = session.player();
            var hub = controller(h, owner);
            var id = Objects.requireNonNull(hub.networkId());
            hub.configureNetwork(owner, hub.networkId(), "North grid", 3, SecurityMode.TRUSTED);
            hub.setChargingMask(10);
            selected(hub).buffer.set(54321);
            var pos = new BlockPos(2, 2, 6);
            var link = connector(h, owner, pos, Direction.WEST);
            h.assertTrue(link.selectNetwork(owner, id), "Owner could not bind the connector");
            link.setMode(Mode.INPUT);
            link.setPriority(-40);
            link.setLimit(Integer.MAX_VALUE);
            var registry = h.getLevel().registryAccess();
            var hubData = hub.saveWithoutMetadata(registry);
            var linkData = link.saveWithoutMetadata(registry);
            var state = link.getBlockState();
            h.setBlock(HUB, Blocks.AIR);
            h.assertTrue(link.online() && !hubData.contains("energy") && !hubData.contains("network_name")
                    && !hubData.contains("port_networks") && hubData.getIntOr("schema", -1) == 3,
                    "Portable console owned global network data or disconnected a live link");
            h.setBlock(pos, Blocks.AIR);

            h.setBlock(pos, state);
            var restoredLink = h.getBlockEntity(pos, QuantumConnectorBlockEntity.class);
            restoredLink.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registry, linkData));
            h.assertTrue(restoredLink.online() && id.equals(restoredLink.networkId()), "Lost binding while controller unloaded");
            h.setBlock(HUB, ModContent.QUANTUM_CONTROLLER.get());
            var restored = h.getBlockEntity(HUB, QuantumControllerBlockEntity.class);
            restored.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registry, hubData));
            h.assertTrue(restoredLink.network() == selected(restored) && restoredLink.online(), "Restored network did not reconnect");
            h.assertTrue(restoredLink.priority() == -40 && restoredLink.limit() == Integer.MAX_VALUE
                    && restoredLink.mode() == Mode.INPUT && restoredLink.face() == Direction.WEST, "Lost connector settings");
            h.assertTrue(selected(restored).buffer.getAmountAsLong() == 54321 && restored.chargingMask() == 10
                    && selected(restored).networkName().equals("North grid")
                    && selected(restored).networkColor() == 3 && selected(restored).networkAccess() == SecurityMode.TRUSTED
                    && owner.getUUID().equals(restored.owner()), "Lost controller settings or FE");

            hubData.putInt("schema", 99);
            hubData.putString("future_data", "keep");
            restored.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registry, hubData));
            h.assertTrue(restored.locked() && restoredLink.online() && !restored.online(), "Unknown data exposed an active controller");
            var preserved = restored.saveWithoutMetadata(registry);
            h.assertTrue(restoredLink.network().buffer.getAmountAsLong() == 54321 && !preserved.contains("energy") && preserved.getIntOr("schema", 0) == 99
                    && preserved.getStringOr("future_data", "").equals("keep"), "Lost future controller payload");
            h.succeed();
        }
    }

    private static void externalPort(GameTestHelper h) {
        try (var session = MenuPacketCapture.connect(h.getLevel())) {
            var owner = session.player();
            var hub = controller(h, owner);
            var level = h.getLevel();
            var target = new BlockPos(4, 2, 6);
            // A vanilla furnace has a block entity and no FE capability. Drive the adapter from the mounted face.
            h.setBlock(target, Blocks.FURNACE);
            var in = connector(h, owner, target.east(), Direction.EAST);
            var out = connector(h, owner, target.above(), Direction.UP);
            h.assertTrue(in.selectNetwork(owner, hub.networkId()) && out.selectNetwork(owner, hub.networkId()),
                    "External ports did not join the network");
            var energy = Capabilities.Energy.BLOCK;
            var pos = in.getBlockPos();
            var side = in.face().getOpposite();
            h.assertTrue(level.getCapability(energy, pos, side) == null, "Bidirectional adapter exposed passive FE access");
            in.setMode(Mode.INPUT);
            out.setMode(Mode.OUTPUT);
            in.setLimit(97);
            out.setLimit(23);
            for (var face : Direction.values()) {
                if (face != side) h.assertTrue(level.getCapability(energy, pos, face) == null,
                        "Exposed an external port on the wrong side");
            }
            var push = Objects.requireNonNull(level.getCapability(energy, pos, side));
            var pull = Objects.requireNonNull(level.getCapability(energy, out.getBlockPos(), out.face().getOpposite()));
            try (var tx = Transaction.openRoot()) {
                h.assertTrue(push.insert(200, tx) == 97 && push.insert(1, tx) == 0 && push.extract(1, tx) == 0
                        && pull.extract(200, tx) == 23 && pull.insert(1, tx) == 0, "Invalid direction or limit in simulation");
            }
            h.assertTrue(selected(hub).buffer.getAmountAsLong() == 0 && in.allowance(selected(hub).registry.time(), true) == 97
                    && out.allowance(selected(hub).registry.time(), false) == 23, "Aborted external transaction spent FE or quota");
            in.setRedstoneMode(RedstoneMode.HIGH);
            out.setMode(Mode.BIDIRECTIONAL);
            try (var tx = Transaction.openRoot()) {
                h.assertTrue(push.insert(97, tx) == 0, "Cached source bypassed redstone shutdown");
            }
            in.setRedstoneMode(RedstoneMode.IGNORED);
            try (var tx = Transaction.openRoot()) {
                h.assertTrue(push.insert(100, tx) == 97 && pull.extract(1, tx) == 0,
                        "Cached sink remained open after switching to bidirectional");
                tx.commit();
            }
            out.setMode(Mode.OUTPUT);
            try (var tx = Transaction.openRoot()) {
                h.assertTrue(push.insert(1, tx) == 0 && pull.extract(100, tx) == 23 && pull.extract(1, tx) == 0,
                        "Committed transfers ignored shared per-tick limits");
                tx.commit();
            }
            h.assertTrue(selected(hub).buffer.getAmountAsLong() == 74, "External transactions did not conserve FE");
            h.setBlock(target, ModContent.ENERGY_CUBES.get(EnergyCubeTier.BASIC).get());
            h.assertTrue(push.getCapacityAsLong() == 0 && pull.getCapacityAsLong() == 0,
                    "External adapter bypassed ReMatter endpoint permissions");
            h.succeed();
        }
    }

    static ItemStack collect(GameTestHelper h, BlockPos pos, QuantumDeviceBlockEntity device) {
        var drops = Block.getDrops(device.getBlockState(), h.getLevel(), device.getBlockPos(), device);
        h.assertTrue(drops.size() == 1 && drops.getFirst().getCount() == 1
                && drops.getFirst().is(device.getBlockState().getBlock().asItem()), "Missing or duplicate portable device");
        var portable = drops.getFirst();
        h.assertTrue(ToolSalvage.plan(ReMatter.chemistry(), new ItemStack(portable.getItem())).isPresent(),
                "A fresh Quantum device must support recovery");
        h.assertTrue(ToolSalvage.plan(ReMatter.chemistry(), portable).isEmpty(),
                "A device carrying FE or network settings must not be decomposed");
        h.setBlock(pos, Blocks.AIR);
        h.assertTrue(!device.live(), "Removed device remained live");
        return portable;
    }

    static QuantumControllerBlockEntity placeHub(GameTestHelper h, BlockPos pos, Player player, ItemStack stack) {
        var block = ModContent.QUANTUM_CONTROLLER.get();
        h.setBlock(pos, block);
        block.setPlacedBy(h.getLevel(), h.absolutePos(pos), h.getBlockState(pos), player, stack);
        var hub = h.getBlockEntity(pos, QuantumControllerBlockEntity.class);
        if (hub.networkId() == null) hub.onLoad();
        return hub;
    }

    private static QuantumConnectorBlockEntity placeLink(GameTestHelper h, BlockPos pos, Player player, ItemStack stack) {
        var block = ModContent.QUANTUM_CONNECTOR.get();
        h.setBlock(pos, block.defaultBlockState().setValue(QuantumConnectorBlock.FACING, Direction.WEST));
        block.setPlacedBy(h.getLevel(), h.absolutePos(pos), h.getBlockState(pos), player, stack);
        return h.getBlockEntity(pos, QuantumConnectorBlockEntity.class);
    }

    private static void move(GameTestHelper h) {
        try (var session = MenuPacketCapture.connect(h.getLevel()); var other = MenuPacketCapture.connect(h.getLevel())) {
            var owner = session.player();
            var recipient = other.player();
            var hub = controller(h, owner);
            var id = Objects.requireNonNull(hub.networkId());
            hub.configureNetwork(owner, hub.networkId(), "Farm grid", 3, SecurityMode.TRUSTED);
            hub.setSecurityMode(owner, SecurityMode.PRIVATE);
            hub.setChargingMask(10);
            selected(hub).buffer.set(52481);
            var pos = new BlockPos(2, 2, 6);
            var link = connector(h, owner, pos, Direction.NORTH);
            h.assertTrue(link.selectNetwork(owner, id), "Could not join original network");
            link.setMode(Mode.INPUT);
            link.setLimit(91);
            link.setPriority(-70);
            link.setSecurityMode(owner, SecurityMode.PRIVATE);
            var hubItem = collect(h, HUB, hub);
            h.assertTrue(link.online() && link.network().buffer.getAmountAsLong() == 52481, "Portable controller interrupted its network");
            var movedHub = placeHub(h, HUB.east(), owner, hubItem);
            h.assertTrue(owner.getUUID().equals(movedHub.owner()) && id.equals(movedHub.networkId())
                    && movedHub.securityMode() == SecurityMode.PRIVATE && selected(movedHub).networkAccess() == SecurityMode.TRUSTED
                    && selected(movedHub).networkName().equals("Farm grid") && selected(movedHub).networkColor() == 3
                    && movedHub.chargingMask() == 10 && selected(movedHub).buffer.getAmountAsLong() == 52481
                    && link.network() == selected(movedHub) && link.online(), "Moving the controller broke its network or stored FE");
            var movedLink = placeLink(h, pos.east(), owner, collect(h, pos, link));
            h.assertTrue(owner.getUUID().equals(movedLink.owner()) && movedLink.network() == selected(movedHub)
                    && movedLink.securityMode() == SecurityMode.PRIVATE && movedLink.mode() == Mode.INPUT
                    && movedLink.priority() == -70 && movedLink.limit() == 91 && movedLink.face() == Direction.WEST,
                    "Moving the connector lost settings or restored an obsolete attachment face");

            var transferredLink = placeLink(h, pos, recipient, collect(h, pos.east(), movedLink));
            h.assertTrue(recipient.getUUID().equals(transferredLink.owner()) && transferredLink.networkId() == null
                    && !transferredLink.online() && transferredLink.mode() == Mode.BIDIRECTIONAL
                    && transferredLink.limit() == 0 && transferredLink.priority() == 0, "Recipient inherited a network link");
            var transferredHub = placeHub(h, HUB, recipient, collect(h, HUB.east(), movedHub));
            h.assertTrue(recipient.getUUID().equals(transferredHub.owner()) && transferredHub.online()
                    && transferredHub.networkId() == null && transferredHub.chargingMask() == 0
                    && !transferredHub.canManageSecurity(owner) && !transferredHub.network(id).canManage(recipient)
                    && transferredHub.network(id).canManage(owner) && transferredHub.network(id).buffer.getAmountAsLong() == 52481,
                    "A portable console transferred a charging selection, energy or network ownership");
            h.succeed();
        }
    }

    private static void tools(GameTestHelper h) {
        try (var session = MenuPacketCapture.connect(h.getLevel()); var other = MenuPacketCapture.connect(h.getLevel())) {
            var owner = session.player();
            var visitor = other.player();
            var hub = controller(h, owner);
            var link = connector(h, owner, HUB.east(), Direction.EAST);
            var card = new ItemStack(ModContent.SECURITY_CARD.get());
            card.set(SecurityMode.TYPE.get(), SecurityMode.PRIVATE);
            var wrench = new ItemStack(ModContent.MATTER_WRENCH.get());
            var level = h.getLevel();
            for (var device : List.of(hub, link)) {
                var pos = device.getBlockPos();
                var hit = new BlockHitResult(Vec3.atCenterOf(pos).add(0, .5, 0), Direction.UP, pos, false);
                owner.setPos(pos.getX() + .5, pos.getY() + 1, pos.getZ() + .5);
                visitor.setPos(owner.getX(), owner.getY(), owner.getZ());
                h.assertTrue(!SecurityCardInteractions.interact(visitor, level, pos, card, hit).consumesAction()
                        && device.securityMode() == SecurityMode.PUBLIC, "Visitor changed public device permissions");
                h.assertTrue(SecurityCardInteractions.interact(owner, level, pos, card, hit).consumesAction()
                        && device.securityMode() == SecurityMode.PRIVATE, "Owner could not secure device with a card");
                wrench.set(WrenchMode.TYPE.get(), WrenchMode.DISMANTLE);
                h.assertTrue(!WrenchInteractions.interact(visitor, level, pos, wrench, hit).consumesAction()
                        && device.live(), "Visitor dismantled a private device");
            }
            wrench.set(WrenchMode.TYPE.get(), WrenchMode.ROTATE);
            var pos = hub.getBlockPos();
            var hit = new BlockHitResult(Vec3.atCenterOf(pos).add(0, .5, 0), Direction.UP, pos, false);
            var before = hub.getBlockState().getValue(QuantumControllerBlock.FACING);
            h.assertTrue(WrenchInteractions.interact(owner, level, pos, wrench, hit).consumesAction()
                    && hub.getBlockState().getValue(QuantumControllerBlock.FACING) == before.getClockWise()
                    && hub.online(), "Owner rotation did not preserve the live controller");
            h.succeed();
        }
    }

    private static void access(GameTestHelper h) {
        try (var session = MenuPacketCapture.connect(h.getLevel()); var other = MenuPacketCapture.connect(h.getLevel())) {
            var owner = session.player();
            var visitor = other.player();
            var hub = controller(h, owner);
            var id = Objects.requireNonNull(hub.networkId());
            var link = connector(h, visitor, new BlockPos(2, 3, 6), Direction.UP);
            h.assertTrue(!link.selectNetwork(visitor, id) && QuantumTelemetry.networks(visitor).stream()
                    .noneMatch(n -> n.id().equals(id)), "Private network was visible or selectable");
            hub.configureNetwork(owner, hub.networkId(), "Shared", 1, SecurityMode.PUBLIC);
            h.assertTrue(link.selectNetwork(visitor, id), "Could not join a public network");
            h.assertTrue(QuantumTelemetry.read(hub, owner).connections() == 0, "Empty contact counted as a device");
            var pos = new BlockPos(2, 2, 6);
            h.setBlock(pos, ModContent.ENERGY_CUBES.get(EnergyCubeTier.BASIC).get());
            var cube = h.getBlockEntity(pos, EnergyCubeBlockEntity.class);
            cube.placedBy(visitor);
            h.assertTrue(QuantumTelemetry.read(hub, owner).connections() == 1, "Attached cube missing from overview");
            hub.configureNetwork(owner, hub.networkId(), "Closed", 1, SecurityMode.PRIVATE);
            h.assertTrue(!link.online() && link.networkColor() == -1 && QuantumTelemetry.read(link, visitor).network() == null,
                    "Connector kept access after the owner changed network policy");
            hub.configureNetwork(owner, hub.networkId(), "Shared", 1, SecurityMode.PUBLIC);
            h.assertTrue(link.online(), "Renaming a network changed its identity");
            h.setBlock(pos, Blocks.AIR);
            h.assertTrue(link.endpoint() == null && QuantumTelemetry.read(hub, owner).connections() == 0,
                    "Detached cube still counted as a device");
            h.assertTrue(link.selectNetwork(visitor, null) && link.networkId() == null, "Explicit disconnect failed");
            h.succeed();
        }
    }

    private static void storage(GameTestHelper h) {
        try (var session = MenuPacketCapture.connect(h.getLevel())) {
            var owner = session.player();
            var hub = controller(h, owner);
            var source = mount(h, owner, hub, 2, Mode.INPUT);
            var reserve = mount(h, owner, hub, 5, Mode.BIDIRECTIONAL);
            var sink = mount(h, owner, hub, 8, Mode.OUTPUT);
            sink.link.setLimit(75);
            reserve.link.setLimit(50);
            supply(h, source, 125);
            selected(hub).router.tick(h.getLevel());
            h.assertTrue(source.cube.energy() == 0 && sink.cube.energy() == 75 && reserve.cube.energy() == 50,
                    "Production must supply the output before storing the exact surplus");
            h.assertTrue(selected(hub).buffer.getAmountAsLong() == 0, "Surplus was also credited to the controller");
            h.assertTrue(reserve.link.allowance(selected(hub).router.tick, true) == 0, "Storage could return FE in the same tick");
            // Disconnect and reconnect in the same tick. The spent connector allowance must still apply.
            h.assertTrue(sink.link.selectNetwork(owner, null) && sink.link.selectNetwork(owner, hub.networkId()),
                    "Could not rejoin the network");
            h.assertTrue(sink.link.allowance(selected(hub).router.tick, false) == 0, "Rejoining reset the live rate limit");
            h.runAfterDelay(2, () -> {
                h.assertTrue(sink.cube.energy() == 125 && reserve.cube.energy() == 0 && selected(hub).buffer.getAmountAsLong() == 0,
                        "Two-way storage did not cover the shortfall on later ticks");
                h.succeed();
            });
        }
    }

    private static void chargingSettings(GameTestHelper h) {
        try (var session = MenuPacketCapture.connect(h.getLevel())) {
            var hub = controller(h, session.player());
            var registry = h.getLevel().registryAccess();
            h.assertTrue(hub.chargingMask() == 0, "Charging was enabled at placement");
            for (int mask = 0; mask <= 63; mask++) {
                hub.setChargingMask(mask);
                var saved = hub.saveWithoutMetadata(registry);
                h.assertTrue(saved.getIntOr("charging_slots", -1) == mask && !saved.contains("charging_mask"),
                        "Ambiguous charging selection " + mask);
                hub.setChargingMask(mask ^ 63);
                hub.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registry, saved));
                h.assertTrue(!hub.locked() && hub.chargingMask() == mask, "Lost charging selection " + mask);
            }
            hub.setChargingMask(64);
            hub.setChargingMask(-1);
            h.assertTrue(hub.chargingMask() == 63, "Accepted an unsupported charging group");
            h.succeed();
        }
    }

    private static void legacyCharging(GameTestHelper h) {
        try (var session = MenuPacketCapture.connect(h.getLevel())) {
            var hub = controller(h, session.player());
            var registry = h.getLevel().registryAccess();
            var legacy = hub.saveWithoutMetadata(registry);
            legacy.putInt("schema", 1);
            legacy.remove("charging_slots");
            hub.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registry, legacy));
            h.assertTrue(!hub.locked() && hub.chargingMask() == 0, "Missing selection must leave all targets off");
            for (int mask = 0; mask <= 15; mask++) {
                legacy.putInt("charging_mask", mask);
                hub.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registry, legacy));
                int expected = (mask & 12) | ((mask & 1) != 0 ? 17 : 0) | ((mask & 2) != 0 ? 34 : 0);
                var migrated = hub.saveWithoutMetadata(registry);
                h.assertTrue(!hub.locked() && hub.chargingMask() == expected
                        && migrated.getIntOr("charging_slots", -1) == expected && !migrated.contains("charging_mask"),
                        "Changed the set of charged slots for legacy selection " + mask);
            }
            legacy.putString("charging_mask", "unknown");
            var unknown = legacy.copy();
            legacy.putInt("charging_mask", 16);
            var invalid = legacy.copy();
            legacy.putInt("charging_mask", 1);
            legacy.putInt("charging_slots", 1);
            var ambiguous = legacy.copy();
            legacy.remove("charging_mask");
            legacy.putInt("charging_slots", 64);
            var tooLarge = legacy.copy();
            legacy.putLong("charging_slots", 4294967297L);
            for (var raw : List.of(unknown, invalid, ambiguous, tooLarge, legacy)) {
                hub.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registry, raw));
                h.assertTrue(hub.locked() && !hub.online() && raw.equals(hub.saveWithoutMetadata(registry)),
                        "Unsafe charging data accepted or discarded");
            }
            h.succeed();
        }
    }

    private static void chargingSlots(GameTestHelper h) {
        try (var session = MenuPacketCapture.connect(h.getLevel())) {
            var owner = session.player();
            var hub = controller(h, owner);
            var inv = owner.getInventory();
            int[] slots = {0, 8, 9, 35, 36, 39, 40};
            for (int selected : new int[]{0, 8}) {
                inv.setSelectedSlot(selected);
                int[] groups = {selected == 0 ? 1 : 32, selected == 8 ? 1 : 32, 2, 2, 4, 4, 16};
                for (int mask : new int[]{0, 1, 16, 32, 2, 4, 8, 17, 34, 63}) {
                    for (int slot : slots) {
                        var cell = new ItemStack(ModContent.PORTABLE_ENERGY_CELL.get());
                        if (slot == 36 || slot == 39) {
                            cell.set(DataComponents.EQUIPPABLE, Equippable.builder(Inventory.EQUIPMENT_SLOT_MAPPING.get(slot)).build());
                        }
                        inv.setItem(slot, cell);
                    }
                    hub.setChargingMask(mask);
                    int amount = PortableEnergyCellItem.maxTransfer(inv.getItem(0));
                    selected(hub).buffer.set(amount * slots.length);
                    selected(hub).router.tick(h.getLevel(), owner);
                    int total = 0;
                    for (int i = 0; i < slots.length; i++) {
                        int expected = (groups[i] & mask) == 0 ? 0 : amount;
                        h.assertTrue(PortableEnergyCellItem.energy(inv.getItem(slots[i])) == expected,
                                "Wrong FE in slot " + slots[i] + " with hand " + selected + " and mask " + mask
                                        + ", received " + PortableEnergyCellItem.energy(inv.getItem(slots[i])));
                        total += expected;
                    }
                    h.assertTrue(selected(hub).router.charging == total && selected(hub).buffer.getAmountAsLong() + total == amount * slots.length,
                            "Charging did not conserve FE for mask " + mask);
                }
            }
            h.succeed();
        }
    }

    private static void charging(GameTestHelper h) {
        try (var session = MenuPacketCapture.connect(h.getLevel()); var other = MenuPacketCapture.connect(h.getLevel())) {
            var owner = session.player();
            var hub = controller(h, owner);
            var inv = owner.getInventory();
            owner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(ModContent.PORTABLE_ENERGY_CELL.get()));
            inv.setItem(12, new ItemStack(ModContent.PORTABLE_ENERGY_CELL.get()));
            other.player().setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(ModContent.PORTABLE_ENERGY_CELL.get()));
            selected(hub).buffer.set(700);
            selected(hub).router.tick(h.getLevel(), owner);
            h.assertTrue(selected(hub).buffer.getAmountAsLong() == 700 && selected(hub).router.charging == 0
                    && PortableEnergyCellItem.energy(owner.getMainHandItem()) == 0
                    && PortableEnergyCellItem.energy(inv.getItem(12)) == 0, "A new controller charged gear without opt-in");
            hub.setChargingMask(1);
            selected(hub).router.tick(h.getLevel(), other.player());
            h.assertTrue(selected(hub).buffer.getAmountAsLong() == 700 && PortableEnergyCellItem.energy(other.player().getMainHandItem()) == 0,
                    "Another player received the owner's charge");
            hub.setChargingMask(2);
            selected(hub).router.tick(h.getLevel(), owner);
            var totals = QuantumTelemetry.read(hub, owner);
            h.assertTrue(PortableEnergyCellItem.energy(inv.getItem(12)) == 700
                    && PortableEnergyCellItem.energy(owner.getMainHandItem()) == 0, "Inventory charging included a held item");
            h.assertTrue(selected(hub).buffer.getAmountAsLong() == 0 && totals.charging() == 700
                    && totals.output() == 0 && totals.connections() == 0, "Charging was counted twice or as a machine");
            selected(hub).buffer.set(90);
            hub.setChargingMask(0);
            selected(hub).router.tick(h.getLevel(), owner);
            h.assertTrue(selected(hub).buffer.getAmountAsLong() == 90 && selected(hub).router.charging == 0, "Disabled charging spent energy");
            hub.setChargingMask(1);
            selected(hub).router.tick(h.getLevel(), owner);
            h.assertTrue(PortableEnergyCellItem.energy(owner.getMainHandItem()) == 90
                    && PortableEnergyCellItem.energy(inv.getItem(12)) == 700 && selected(hub).buffer.getAmountAsLong() == 0,
                    "Only the held cell should receive the remaining FE");
            h.succeed();
        }
    }
}
