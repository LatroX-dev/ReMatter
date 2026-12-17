package dev.latrox.rematter.content;

import dev.latrox.rematter.energy.QuantumMenu;
import dev.latrox.rematter.network.ChunkMapPayload;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.TicketStorage;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForgeMod;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;

/** Real device menus, native chunk tickets and player-wide quota accounting. */
@EventBusSubscriber(modid = "rematter")
public final class QuantumAnchorGameTests {
    private static final BlockPos HUB = new BlockPos(2, 2, 3);
    private static final BlockPos LINK = new BlockPos(5, 2, 3);
    private static final Map<String, Consumer<GameTestHelper>> TESTS = Map.of(
            "quantum_anchor_menu_access", QuantumAnchorGameTests::access,
            "quantum_anchor_save_and_load", QuantumAnchorGameTests::reload,
            "quantum_anchor_late_claim", QuantumAnchorGameTests::claim,
            "quantum_anchor_portable_controller", h -> portable(h, ModContent.QUANTUM_CONTROLLER.get()),
            "quantum_anchor_portable_connector", h -> portable(h, ModContent.QUANTUM_CONNECTOR.get()),
            "quantum_anchor_rotation", QuantumAnchorGameTests::rotation,
            "quantum_anchor_boundary_and_quota", QuantumAnchorGameTests::quota);

    private static Identifier id(String path) { return Identifier.fromNamespaceAndPath("rematter_tests", path); }

    @SubscribeEvent public static void functions(net.neoforged.neoforge.registries.RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, r -> TESTS.forEach((name, test) -> r.register(id(name), test)));
    }

    @SubscribeEvent public static void tests(RegisterGameTestsEvent event) {
        var env = event.registerEnvironment(id("quantum_anchor_environment"));
        TESTS.forEach((name, test) -> event.registerTest(id(name), new FunctionGameTestInstance(
                ResourceKey.create(Registries.TEST_FUNCTION, id(name)),
                new TestData<>(env, id("empty"), 100, 0, true, Rotation.NONE, false, 1, 1, true, 2))));
    }

    private static QuantumDeviceBlockEntity place(GameTestHelper h, BlockPos pos, QuantumDeviceBlock block,
                                                  ServerPlayer owner, ItemStack stack) {
        h.setBlock(pos, block);
        block.setPlacedBy(h.getLevel(), h.absolutePos(pos), h.getBlockState(pos), owner, stack);
        return h.getBlockEntity(pos, QuantumDeviceBlockEntity.class);
    }

    private static QuantumMenu open(GameTestHelper h, ServerPlayer player, QuantumDeviceBlockEntity device) {
        player.setPos(device.getBlockPos().getCenter());
        h.assertTrue(device.interact(player), "Device refused the menu fixture");
        var menu = new QuantumMenu(41, player.getInventory(), device);
        player.containerMenu = menu;
        menu.broadcastChanges();
        h.assertTrue(menu.stillValid(player) && menu.slots.size() == 37, "Expected one upgrade slot and player inventory");
        return menu;
    }

    private static int upgrades(QuantumMenu menu) {
        return menu.slots.subList(1, 37).stream().map(slot -> slot.getItem())
                .filter(stack -> stack.is(ModContent.ANCHOR_UPGRADE.get())).mapToInt(ItemStack::getCount).sum();
    }

    private static int forced(ServerPlayer player) {
        return ChunkAnchorManager.ownerChunkCount(player.level().getServer(), player.getUUID());
    }

    private static QuantumMenu install(GameTestHelper h, ServerPlayer player, QuantumDeviceBlockEntity device) {
        var menu = open(h, player, device);
        var slot = menu.getSlot(0);
        var upgrade = new ItemStack(ModContent.ANCHOR_UPGRADE.get());
        h.assertTrue(!device.hasAnchorUpgrade() && !device.anchorStatus().active() && !slot.hasItem()
                && slot.mayPlace(upgrade) && slot.getMaxStackSize(upgrade) == 1, "Anchor slot must start empty and accept one upgrade");
        menu.getSlot(1).setByPlayer(upgrade);
        h.assertTrue(!menu.quickMoveStack(player, 1).isEmpty() && !menu.getSlot(1).hasItem()
                && device.hasAnchorUpgrade() && slot.getItem().getCount() == 1, "Shift-click did not install exactly one upgrade");
        return menu;
    }

    private static void extract(GameTestHelper h, ServerPlayer player, QuantumDeviceBlockEntity device, QuantumMenu menu) {
        int before = upgrades(menu);
        h.assertTrue(!menu.quickMoveStack(player, 0).isEmpty() && !device.hasAnchorUpgrade() && !menu.getSlot(0).hasItem()
                && !device.anchorStatus().active() && upgrades(menu) == before + 1
                && menu.quickMoveStack(player, 0).isEmpty(), "Taking an upgrade must return exactly one item and stop anchoring");
    }

    private static void access(GameTestHelper h) {
        try (var a = MenuPacketCapture.connect(h.getLevel()); var b = MenuPacketCapture.connect(h.getLevel())) {
            var owner = a.player();
            var guest = b.player();
            var hub = QuantumConsoleGameTests.controller(h, owner);
            var net = hub.network(hub.chargingNetwork());
            net.buffer.set(9876);
            var guestMenu = open(h, guest, hub);
            var upgrade = new ItemStack(ModContent.ANCHOR_UPGRADE.get());
            guestMenu.getSlot(1).setByPlayer(upgrade);
            h.assertTrue(!guestMenu.getSlot(0).mayPlace(upgrade) && guestMenu.quickMoveStack(guest, 1).isEmpty()
                    && upgrades(guestMenu) == 1 && !hub.hasAnchorUpgrade(), "Public console accepted an upgrade from a visitor");
            var menu = open(h, owner, hub);
            var stone = new ItemStack(Items.STONE);
            menu.getSlot(1).setByPlayer(stone);
            h.assertTrue(!menu.getSlot(0).mayPlace(stone) && menu.quickMoveStack(owner, 1).isEmpty()
                    && !hub.hasAnchorUpgrade() && menu.getSlot(1).getItem().is(Items.STONE), "Accepted a non-upgrade");
            menu.getSlot(1).setByPlayer(ItemStack.EMPTY);
            owner.closeContainer();
            var equipped = install(h, owner, hub);
            h.assertTrue(hub.anchorStatus().active() && hub.anchorStatus().forcedChunks() == 1 && forced(owner) == 1
                    && forced(guest) == 0, "Controller anchor did not charge one chunk to the device owner");
            guestMenu.broadcastChanges();
            guestMenu.sendChunkMap(guest);
            h.assertTrue(!guestMenu.canManageAnchor() && !guestMenu.anchorActive() && guestMenu.ownerTotalChunks() == 0
                    && !guestMenu.getSlot(0).hasItem() && b.ofType(ChunkMapPayload.Sync.class).isEmpty(),
                    "Visitor received private anchor data from a shared console");
            h.assertTrue(!guestMenu.getSlot(0).mayPickup(guest) && guestMenu.quickMoveStack(guest, 0).isEmpty()
                    && equipped.quickMoveStack(guest, 0).isEmpty() && hub.hasAnchorUpgrade() && upgrades(guestMenu) == 1,
                    "Guest removed an upgrade via an open device menu");
            owner.closeContainer();
            h.assertTrue(equipped.quickMoveStack(owner, 0).isEmpty() && hub.hasAnchorUpgrade() && forced(owner) == 1,
                    "Closing the menu released the ticket or permitted a stale extraction");
            var reopened = open(h, owner, hub);
            h.assertTrue(reopened.getSlot(0).getItem().is(ModContent.ANCHOR_UPGRADE.get()), "Reopening lost the installed upgrade");
            owner.setPos(hub.getBlockPos().above(30).getCenter());
            h.assertTrue(reopened.quickMoveStack(owner, 0).isEmpty() && hub.hasAnchorUpgrade(), "Out-of-range extraction succeeded");
            owner.setPos(hub.getBlockPos().getCenter());
            for (int i = 1; i < 37; i++) reopened.getSlot(i).setByPlayer(new ItemStack(Items.STONE, 64));
            h.assertTrue(reopened.quickMoveStack(owner, 0).isEmpty() && hub.hasAnchorUpgrade() && forced(owner) == 1,
                    "Full inventory consumed the upgrade or released the ticket");
            reopened.getSlot(36).setByPlayer(ItemStack.EMPTY);
            extract(h, owner, hub, reopened);
            h.assertTrue(forced(owner) == 0 && net.buffer.getAmountAsLong() == 9876 && hub.chargingMask() == 0,
                    "Taking the upgrade left a ticket or altered charging");
            h.succeed();
        }
    }

    private static void portable(GameTestHelper h, QuantumDeviceBlock block) {
        try (var a = MenuPacketCapture.connect(h.getLevel()); var b = MenuPacketCapture.connect(h.getLevel())) {
            var owner = a.player();
            var device = place(h, HUB, block, owner, ItemStack.EMPTY);
            var net = device.createNetwork(owner, "Private grid", 0, SecurityMode.PRIVATE);
            install(h, owner, device);
            owner.closeContainer();
            var firstDrop = QuantumEnergyGameTests.collect(h, HUB, device);
            h.assertTrue(forced(owner) == 0, "Breaking a device retained its chunk ticket");
            var moved = place(h, LINK, block, owner, firstDrop);
            h.assertTrue(moved.hasAnchorUpgrade() && moved.anchorStatus().active() && forced(owner) == 1
                    && net.id().equals(moved.networkId()), "Same-owner move lost the upgrade, ticket or network");
            var secondDrop = QuantumEnergyGameTests.collect(h, LINK, moved);
            var recipient = b.player();
            var transferred = place(h, HUB, block, recipient, secondDrop);
            h.assertTrue(transferred.hasAnchorUpgrade() && transferred.anchorStatus().active() && forced(owner) == 0
                    && forced(recipient) == 1 && recipient.getUUID().equals(transferred.owner()) && transferred.networkId() == null,
                    "Transfer lost the physical upgrade, leaked a private binding or charged the former owner");
            var menu = open(h, recipient, transferred);
            extract(h, recipient, transferred, menu);
            var area = new AABB(h.absolutePos(HUB).getCenter(), h.absolutePos(LINK).getCenter()).inflate(2);
            h.assertTrue(upgrades(menu) == 1 && forced(recipient) == 0 && h.getLevel().getEntitiesOfClass(ItemEntity.class, area)
                    .stream().noneMatch(drop -> drop.getItem().is(ModContent.ANCHOR_UPGRADE.get())),
                    "Moving an upgraded block produced duplicate upgrade drops");
            h.succeed();
        }
    }

    private static void reload(GameTestHelper h) {
        try (var session = MenuPacketCapture.connect(h.getLevel())) {
            var owner = session.player();
            var hub = place(h, HUB, ModContent.QUANTUM_CONTROLLER.get(), owner, ItemStack.EMPTY);
            var link = place(h, LINK, ModContent.QUANTUM_CONNECTOR.get(), owner, ItemStack.EMPTY);
            install(h, owner, hub);
            owner.closeContainer();
            install(h, owner, link);
            owner.closeContainer();
            var level = h.getLevel();
            var registry = level.registryAccess();
            var hubTag = hub.saveWithoutMetadata(registry);
            var linkTag = link.saveWithoutMetadata(registry);
            h.setBlock(HUB, Blocks.AIR);
            h.setBlock(LINK, Blocks.AIR);
            h.assertTrue(forced(owner) == 0, "Removed devices left quota behind");
            h.setBlock(HUB, ModContent.QUANTUM_CONTROLLER.get());
            h.setBlock(LINK, ModContent.QUANTUM_CONNECTOR.get());
            var restoredHub = h.getBlockEntity(HUB, QuantumControllerBlockEntity.class);
            var restoredLink = h.getBlockEntity(LINK, QuantumConnectorBlockEntity.class);
            restoredHub.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registry, hubTag));
            restoredLink.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registry, linkTag));
            restoredHub.onLoad();
            restoredLink.onLoad();
            h.assertTrue(ModContent.QUANTUM_CONTROLLER.get().getTicker(level, h.getBlockState(HUB),
                    ModContent.QUANTUM_CONTROLLER_ENTITY.get()) == null && ModContent.QUANTUM_CONNECTOR.get().getTicker(
                    level, h.getBlockState(LINK), ModContent.QUANTUM_CONNECTOR_ENTITY.get()) == null,
                    "Anchor upgrades must not add permanent block entity tickers");
            h.runAfterDelay(4, () -> {
                var chunks = Set.copyOf(List.of(ChunkPos.containing(restoredHub.getBlockPos()),
                        ChunkPos.containing(restoredLink.getBlockPos())));
                h.assertTrue(restoredHub.hasAnchorUpgrade() && restoredHub.anchorStatus().active()
                        && restoredLink.hasAnchorUpgrade() && restoredLink.anchorStatus().active()
                        && forced(owner) == chunks.size(), "Reload did not restore both upgrades with exact quota accounting");
                h.setBlock(HUB, Blocks.AIR);
                h.setBlock(LINK, Blocks.AIR);
                h.assertTrue(forced(owner) == 0, "Reloaded devices retained tickets after removal");
                h.succeed();
            });
        }
    }

    private static void claim(GameTestHelper h) {
        try (var a = MenuPacketCapture.connect(h.getLevel())) {
            var link = place(h, LINK, ModContent.QUANTUM_CONNECTOR.get(), a.player(), ItemStack.EMPTY);
            install(h, a.player(), link);
            a.player().closeContainer();
            var registry = h.getLevel().registryAccess();
            var saved = link.saveWithoutMetadata(registry);
            saved.remove("owner");
            h.setBlock(LINK, Blocks.AIR);
            h.setBlock(LINK, ModContent.QUANTUM_CONNECTOR.get());
            var unclaimed = h.getBlockEntity(LINK, QuantumConnectorBlockEntity.class);
            unclaimed.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registry, saved));
            unclaimed.onLoad();
            h.runAfterDelay(4, () -> {
                try (var b = MenuPacketCapture.connect(h.getLevel()); var c = MenuPacketCapture.connect(h.getLevel())) {
                    h.assertTrue(unclaimed.owner() == null && unclaimed.hasAnchorUpgrade() && !unclaimed.anchorStatus().active(),
                            "An unclaimed upgrade must wait for an owner");
                    var owner = b.player();
                    var local = open(h, owner, unclaimed);
                    h.assertTrue(owner.getUUID().equals(unclaimed.owner()) && local.anchorActive() && forced(owner) == 1,
                            "First interaction after the scheduled load tick did not activate the installed upgrade");
                    var provider = c.player();
                    var grid = QuantumNetworks.get(h.getLevel()).create(provider.getUUID(), "Shared", 1, SecurityMode.PUBLIC);
                    h.assertTrue(unclaimed.selectNetwork(owner, grid.id()), "Connector could not join a different owner's network");
                    var external = open(h, provider, unclaimed);
                    h.assertTrue(!external.canManageAnchor() && external.quickMoveStack(provider, 0).isEmpty()
                            && forced(provider) == 0 && forced(owner) == 1, "Network ownership granted local anchor privileges");
                    grid.configure("Shared", 1, SecurityMode.PRIVATE);
                    extract(h, owner, unclaimed, local);
                    h.assertTrue(forced(owner) == 0, "A revoked network stranded the device owner's upgrade");
                    h.succeed();
                }
            });
        }
    }

    private static void spatial(ServerLevel level, ServerPlayer owner, BlockPos pos, int mask) {
        level.getChunk(pos);
        level.setBlock(pos, ModContent.SPATIAL_ANCHOR.get().defaultBlockState(), Block.UPDATE_ALL);
        var anchor = (SpatialAnchorBlockEntity) level.getBlockEntity(pos);
        anchor.placedBy(owner, ItemStack.EMPTY);
        anchor.setEnergyForTest(50000);
        anchor.configureMask(mask, RedstoneMode.IGNORED, "Quota");
        anchor.serverTick();
    }

    private static java.util.function.Predicate<ChunkPos> ticketed(ServerLevel level) {
        var tickets = level.getDataStorage().computeIfAbsent(TicketStorage.TYPE);
        var type = NeoForgeMod.BLOCK_WITH_NATURAL_SPAWNING_TICKET.value();
        return chunk -> tickets.getTickets(chunk.pack()).stream().anyMatch(ticket -> ticket.getType() == type);
    }

    private static void checkFacing(GameTestHelper h, ServerPlayer owner, QuantumConnectorBlockEntity link,
                                    ChunkPos here, ChunkPos neighbor, boolean acrossBoundary) {
        var expected = acrossBoundary ? Set.of(here, neighbor) : Set.of(here);
        var ticketed = ticketed(h.getLevel());
        boolean neighborLoaded = ticketed.test(neighbor);
        boolean correct = link.anchorChunks().equals(expected) && link.anchorStatus().forcedChunks() == expected.size()
                && ticketed.test(here) && neighborLoaded == acrossBoundary && forced(owner) == expected.size();
        if (!correct) {
            var reason = "Expected " + expected + ", got " + link.anchorStatus()
                    + " with neighbor ticket=" + neighborLoaded + " and quota=" + forced(owner);
            h.getLevel().removeBlock(link.getBlockPos(), false);
            h.fail(reason);
        }
    }

    private static void rotation(GameTestHelper h) {
        var level = h.getLevel();
        var edge = new BlockPos(4559, 150, 4384);
        var here = ChunkPos.containing(edge);
        var neighbor = ChunkPos.containing(edge.east());
        var ticketed = ticketed(level);
        try (var session = MenuPacketCapture.connect(level)) {
            var owner = session.player();
            // ChunkMap.prepareTickingChunk needs the full 3x3 area. GameTestServer advances
            // ticks without sleeping, so finish terrain generation before timing rotation.
            // A FULL chunk alone cannot tick blocks. Only the upgrade supplies those tickets.
            level.getChunk(edge);
            ChunkPos.rangeClosed(here, 1).forEach(chunk -> level.getChunk(chunk.x(), chunk.z()));
            h.assertTrue(!ticketed.test(here) && !ticketed.test(neighbor),
                    "Terrain preparation unexpectedly supplied native anchor tickets");
            level.setBlock(edge, ModContent.QUANTUM_CONNECTOR.get().defaultBlockState()
                    .setValue(QuantumConnectorBlock.FACING, Direction.WEST), Block.UPDATE_ALL);
            var link = (QuantumConnectorBlockEntity) level.getBlockEntity(edge);
            install(h, owner, link);
            owner.closeContainer();
            h.assertTrue(forced(owner) == 2 && ticketed.test(here) && ticketed.test(neighbor),
                    "Boundary fixture did not start with two native tickets");
            // A native ticket exists before a distant chunk can run the scheduled block tick for a new facing.
            h.runBeforeTestEnd(() -> {
                if (!link.isRemoved()) level.removeBlock(edge, false);
            });
            h.startSequence()
                    .thenWaitUntil(() -> {
                        h.assertTrue(level.areEntitiesLoaded(here.pack()), "The connector chunk did not load its entities");
                        h.assertTrue(level.isPositionTickingWithEntitiesLoaded(here.pack()),
                                "The connector chunk did not start ticking");
                    })
                    .thenExecute(() -> level.setBlock(edge, link.getBlockState()
                            .setValue(QuantumConnectorBlock.FACING, Direction.EAST), Block.UPDATE_ALL))
                    .thenExecuteAfter(3, () -> {
                        checkFacing(h, owner, link, here, neighbor, false);
                        level.setBlock(edge, link.getBlockState()
                                .setValue(QuantumConnectorBlock.FACING, Direction.WEST), Block.UPDATE_ALL);
                    })
                    .thenExecuteAfter(3, () -> {
                        checkFacing(h, owner, link, here, neighbor, true);
                        level.removeBlock(edge, false);
                        h.assertTrue(!ticketed.test(here) && !ticketed.test(neighbor) && forced(owner) == 0,
                                "Breaking the rotated connector did not release all native tickets");
                    })
                    .thenSucceed();
        }
    }

    private static void quota(GameTestHelper h) {
        var level = h.getLevel();
        // Isolate native tickets from the shared test grid. The connector faces west, so its target is in the next chunk.
        var edge = new BlockPos(4351, 150, 4352);
        var hubPos = edge.west(2);
        var large = edge.west(96);
        var small = edge.west(192);
        var here = ChunkPos.containing(edge);
        var neighbor = ChunkPos.containing(edge.east());
        var ticketed = ticketed(level);
        try (var session = MenuPacketCapture.connect(level)) {
            var owner = session.player();
            level.getChunk(edge);
            level.getChunk(edge.east());
            level.setBlock(edge.east(), Blocks.FURNACE.defaultBlockState(), Block.UPDATE_ALL);
            level.setBlock(edge, ModContent.QUANTUM_CONNECTOR.get().defaultBlockState()
                    .setValue(QuantumConnectorBlock.FACING, Direction.WEST), Block.UPDATE_ALL);
            level.setBlock(hubPos, ModContent.QUANTUM_CONTROLLER.get().defaultBlockState(), Block.UPDATE_ALL);
            var link = (QuantumConnectorBlockEntity) level.getBlockEntity(edge);
            var hub = (QuantumControllerBlockEntity) level.getBlockEntity(hubPos);
            h.assertTrue(!ticketed.test(here) && !ticketed.test(neighbor), "Unexpected native tickets before installation");
            spatial(level, owner, large, SpatialAnchorBlockEntity.MASK_5X5);
            spatial(level, owner, small, SpatialAnchorBlockEntity.MASK_1X1 | 31);
            h.assertTrue(forced(owner) == 31, "Expected 31 chunks from two spatial anchors");
            install(h, owner, hub);
            owner.closeContainer();
            h.assertTrue(hub.anchorChunks().equals(Set.of(here)) && forced(owner) == 32 && ticketed.test(here),
                    "Controller failed to use the final chunk in the shared quota");
            var menu = install(h, owner, link);
            h.assertTrue(link.anchorChunks().equals(Set.of(here, neighbor)) && !link.anchorStatus().active()
                    && link.anchorStatus().reason().equals("limit") && !ticketed.test(neighbor) && forced(owner) == 32,
                    "Cross-boundary connector ignored the shared quota or only partly installed tickets");
            level.removeBlock(small, false);
            h.assertTrue(link.anchorStatus().active() && link.anchorStatus().forcedChunks() == 2 && forced(owner) == 27
                    && ticketed.test(here) && ticketed.test(neighbor),
                    "Free quota did not resume the connector or double-counted the shared controller chunk");
            menu.broadcastChanges();
            menu.sendChunkMap(owner);
            menu.sendChunkMap(owner);
            var maps = session.ofType(ChunkMapPayload.Sync.class);
            h.assertTrue(menu.anchorActive() && menu.anchorChunks() == 2 && menu.ownerTotalChunks() == 27 && maps.size() == 1,
                    "Incorrect menu quota or duplicate map updates in one tick");
            var map = maps.getFirst().map();
            h.assertTrue((map.flagAt(2, 2) & ChunkMapSnapshot.FLAG_COVERED_THIS) != 0
                    && (map.flagAt(3, 2) & ChunkMapSnapshot.FLAG_COVERED_THIS) != 0
                    && (map.flagAt(2, 2) & ChunkMapSnapshot.FLAG_COVERED_OTHER) != 0,
                    "Map omitted the attached machine or the separate controller sharing the center chunk");
            extract(h, owner, link, menu);
            h.assertTrue(ticketed.test(here) && !ticketed.test(neighbor) && forced(owner) == 26,
                    "Removing the connector upgrade lost the controller ticket or retained the remote ticket");
            level.removeBlock(hubPos, false);
            level.removeBlock(large, false);
            h.assertTrue(!ticketed.test(here) && forced(owner) == 0, "Breaking the controller retained native tickets");
        } finally {
            for (var pos : Set.of(edge, edge.east(), hubPos, large, small)) level.removeBlock(pos, false);
        }
        h.succeed();
    }
}
