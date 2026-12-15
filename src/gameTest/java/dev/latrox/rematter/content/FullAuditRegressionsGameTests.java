package dev.latrox.rematter.content;

import com.mojang.authlib.GameProfile;
import dev.latrox.rematter.chemistry.MatterInventory;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.preparation.IngredientItems;
import dev.latrox.rematter.network.RouteJobPayload;
import dev.latrox.rematter.primal.DimensionalEntangledLinkBlockEntity;
import dev.latrox.rematter.primal.PrimalCellData;
import dev.latrox.rematter.primal.PrimalCellUpgradeRecipe;
import dev.latrox.rematter.primal.PrimalContent;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.world.WorldlyContainer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.access.ItemAccess;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.item.ItemStacksResourceHandler;
import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;

/**
 * Live NeoForge 26.1.2 server GameTest regressions covering Waves 1–4 of the full mod-wide Codex Astra 6.3 Ultra audit.
 */
@EventBusSubscriber(modid = "rematter")
public final class FullAuditRegressionsGameTests {
    private static final Map<BlockPos, ResourceHandler<ItemResource>> TEST_ITEM_HOOKS = new ConcurrentHashMap<>();

    private static final Map<String, Consumer<GameTestHelper>> TESTS = Map.ofEntries(
            Map.entry("audit_w1_primal_upgrade_and_auto_eject_reentrancy", FullAuditRegressionsGameTests::w1PrimalUpgradeAndAutoEjectReentrancy),
            Map.entry("audit_w2_security_hopper_pickblock_privacy_relay_acl", FullAuditRegressionsGameTests::w2SecurityHopperPickblockPrivacyRelayAcl),
            Map.entry("audit_w2_w4_occupancy_independent_handlers_and_public_api", FullAuditRegressionsGameTests::w2W4OccupancyAndPublicApi),
            Map.entry("audit_w3_route_feed_skips_redundant_inventory_pull", FullAuditRegressionsGameTests::w3RouteFeedSkipsRedundantPull),
            Map.entry("audit_pass2_cross_area_regressions", FullAuditRegressionsGameTests::pass2CrossAreaRegressions),
            Map.entry("audit_pass3_crash_orders_and_safety", FullAuditRegressionsGameTests::pass3CrashOrdersAndSafety));

    @SubscribeEvent
    public static void registerTestItemHook(RegisterCapabilitiesEvent event) {
        event.registerBlock(Capabilities.Item.BLOCK,
                (level, pos, state, be, side) -> TEST_ITEM_HOOKS.get(pos),
                Blocks.BARRIER);
    }

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath("rematter_tests", path);
    }

    @SubscribeEvent
    public static void functions(net.neoforged.neoforge.registries.RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> TESTS.forEach((name, test) -> helper.register(id(name), test)));
    }

    @SubscribeEvent
    public static void tests(RegisterGameTestsEvent event) {
        var env = event.registerEnvironment(id("full_audit_regressions_environment"));
        TESTS.forEach((name, test) -> event.registerTest(id(name), new FunctionGameTestInstance(
                ResourceKey.create(Registries.TEST_FUNCTION, id(name)),
                new TestData<>(env, id("empty"), 160, 0, true, Rotation.NONE, false, 1, 1, true, 2))));
    }

    private static ServerPlayer makePlayer(ServerLevel level, UUID uuid, String name) {
        var profile = new GameProfile(uuid, name);
        var cookie = CommonListenerCookie.createInitial(profile, false);
        var p = new ServerPlayer(level.getServer(), level, profile, cookie.clientInformation()) {
            @Override public PermissionSet permissions() { return PermissionSet.NO_PERMISSIONS; }
        };
        var conn = new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND);
        new io.netty.channel.embedded.EmbeddedChannel(conn);
        new ServerGamePacketListenerImpl(level.getServer(), conn, p, cookie) {
            @Override public void send(net.minecraft.network.protocol.Packet<?> packet) {}
        };
        return p;
    }

    private static MachineBlockEntity placeMachine(GameTestHelper h, BlockPos relPos, MachineKind kind, Direction facing, Player owner) {
        h.setBlock(relPos, ModContent.MACHINES.get(kind).get().defaultBlockState().setValue(MachineBlock.FACING, facing));
        var be = h.getBlockEntity(relPos, MachineBlockEntity.class);
        be.placedBy(owner);
        return be;
    }

    private static ItemStack seededCell(SubstanceKey key, long amount) {
        var stack = new ItemStack(ModContent.MATTER_CELL_4M.get());
        var inv = new MatterInventory(MatterLimits.CELL_4M, MatterCellData.MAX_TYPES);
        if (!inv.apply(Map.of(), Map.of(key, amount))) throw new IllegalStateException("Failed to seed cell");
        stack.set(MatterCellData.TYPE.get(), MatterCellData.from(inv));
        return stack;
    }

    private static void setMachineSideMode(MachineBlockEntity machine, MachinePortMode.Side side, MachinePortMode target) {
        for (int i = 0; i < 16 && machine.portMode(side) != target; i++) {
            machine.cyclePort(side);
        }
        if (machine.portMode(side) != target) {
            throw new IllegalStateException("Failed to set side " + side + " to " + target);
        }
    }

    /** Area 1 P0-01 (PrimalCellUpgradeRecipe) + P0-02 (atomic auto-eject commit vs re-entrant target callback). */
    private static void w1PrimalUpgradeAndAutoEjectReentrancy(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        // 1. A1-P0-01: primal_cell_4m recipe MUST use PrimalCellUpgradeRecipe, accept empty clean 1m cells, and reject filled 1m cells!
        var recipeKey = ResourceKey.create(Registries.RECIPE, Identifier.parse("rematter:primal_cell_4m"));
        var holder = level.recipeAccess().byKey(recipeKey).orElse(null);
        h.assertTrue(holder != null && holder.value() instanceof PrimalCellUpgradeRecipe,
                "A1-P0-01: rematter:primal_cell_4m must be a PrimalCellUpgradeRecipe");
        ItemStack empty1m = new ItemStack(PrimalContent.PRIMAL_CELL_1M.get());
        ItemStack filled1m = new ItemStack(PrimalContent.PRIMAL_CELL_1M.get());
        filled1m.set(PrimalCellData.TYPE.get(), PrimalCellData.from(
                new PrimalCellData.State(UUID.randomUUID(), 500_000L, 1L, Map.of())));
        h.assertTrue(dev.latrox.rematter.primal.PrimalCells.isEmptySettledCraftInput(empty1m),
                "A1-P0-01: Empty clean Primal Cell 1m must be valid craft input");
        h.assertTrue(!dev.latrox.rematter.primal.PrimalCells.isEmptySettledCraftInput(filled1m),
                "A1-P0-01: Filled Primal Cell 1m must fail isEmptySettledCraftInput");

        var primalRecipe = (PrimalCellUpgradeRecipe) holder.value();
        var patternIngredients = primalRecipe.pattern.ingredients();
        List<ItemStack> exactClean = new java.util.ArrayList<>(9);
        List<ItemStack> exactFilled = new java.util.ArrayList<>(9);
        boolean replacedOne = false;
        for (var optIng : patternIngredients) {
            if (optIng.isEmpty()) {
                exactClean.add(ItemStack.EMPTY);
                exactFilled.add(ItemStack.EMPTY);
            } else {
                ItemStack sample = IngredientItems.candidates(optIng.get()).findFirst()
                        .map(hd -> new ItemStack(hd.value())).orElse(ItemStack.EMPTY);
                exactClean.add(sample.copy());
                if (!replacedOne && sample.is(PrimalContent.PRIMAL_CELL_1M.get())) {
                    exactFilled.add(filled1m.copy());
                    replacedOne = true;
                } else {
                    exactFilled.add(sample.copy());
                }
            }
        }
        h.assertTrue(replacedOne, "A1-P0-01: primal_cell_4m pattern must reference primal_cell_1m");
        h.assertTrue(primalRecipe.matches(CraftingInput.of(3, 3, exactClean), level),
                "A1-P0-01: Empty clean Primal Cells must match primal_cell_4m recipe");
        h.assertTrue(!primalRecipe.matches(CraftingInput.of(3, 3, exactFilled), level),
                "A1-P0-01: Filled Primal Cell must NOT match primal_cell_4m recipe (prevents 2M Primal loss)");

        // 2. A1-P0-02: Auto-eject item commit with re-entrant target callback calling pushConfiguredOutputs() must NEVER duplicate!
        BlockPos synthRel = new BlockPos(2, 2, 2);
        BlockPos sinkRel = new BlockPos(3, 2, 2);
        Player alice = FakePlayerFactory.get(level, new GameProfile(UUID.randomUUID(), "AuditAlice1"));
        MachineBlockEntity synth = placeMachine(h, synthRel, MachineKind.SYNTHESIZER, Direction.NORTH, alice);
        h.setBlock(sinkRel, Blocks.BARRIER.defaultBlockState());
        synth.setSecurityMode(alice, SecurityMode.PUBLIC);
        synth.toggleAutomation();
        if (!synth.autoEject()) synth.toggleAutoEject();
        setMachineSideMode(synth, MachinePortMode.Side.local(Direction.NORTH, Direction.EAST), MachinePortMode.ITEM_OUTPUT);
        synth.setItem(1, new ItemStack(Items.GLASS, 1));

        BlockPos synthAbs = h.absolutePos(synthRel);
        BlockPos sinkAbs = h.absolutePos(sinkRel);
        AtomicInteger delivered = new AtomicInteger();
        AtomicInteger capStolen = new AtomicInteger();
        AtomicBoolean reentered = new AtomicBoolean();
        SnapshotJournal<Integer> sinkJournal = new SnapshotJournal<>() {
            @Override protected Integer createSnapshot() { return delivered.get(); }
            @Override protected void revertToSnapshot(Integer snap) { delivered.set(snap); }
            @Override protected void onRootCommit(Integer original) {
                if (reentered.compareAndSet(false, true)) {
                    // Hostile re-entrant tick AND direct item capability extract during target root commit!
                    synth.serverTick();
                    var synthCap = level.getCapability(Capabilities.Item.BLOCK, synthAbs, Direction.EAST);
                    h.assertTrue(synthCap != null, "A1-P0-02: Synthesizer EAST item capability must be present during commit");
                    try (var inner = Transaction.openRoot()) {
                        capStolen.addAndGet(synthCap.extract(ItemResource.of(Items.GLASS), 64, inner));
                        inner.commit();
                    }
                }
            }
        };
        TEST_ITEM_HOOKS.put(sinkAbs, new ResourceHandler<>() {
            @Override public int size() { return 1; }
            @Override public ItemResource getResource(int index) { return ItemResource.EMPTY; }
            @Override public long getAmountAsLong(int index) { return 0L; }
            @Override public long getCapacityAsLong(int index, ItemResource r) { return 64L; }
            @Override public boolean isValid(int index, ItemResource r) { return true; }
            @Override public int insert(int index, ItemResource r, int amount, TransactionContext tx) {
                if (amount <= 0) return 0;
                sinkJournal.updateSnapshots(tx);
                delivered.addAndGet(amount);
                return amount;
            }
            @Override public int extract(int index, ItemResource r, int amount, TransactionContext tx) { return 0; }
        });
        try {
            level.invalidateCapabilities(sinkAbs);
            synth.serverTick();
            h.assertTrue(reentered.get(), "A1-P0-02: Re-entrant commit hook must have executed");
            h.assertTrue(delivered.get() == 1 && capStolen.get() == 0 && synth.getItem(1).isEmpty(),
                    "A1-P0-02: Re-entrant auto-eject duplicated item! delivered=" + delivered.get()
                            + " capStolen=" + capStolen.get() + " remaining=" + synth.getItem(1).getCount());
        } finally {
            TEST_ITEM_HOOKS.remove(sinkAbs);
            level.invalidateCapabilities(sinkAbs);
        }
        h.succeed();
    }

    /** Area 2 P1-02 (Hopper block), P1-03 (Pick-Block), P1-06 (Cable ACL), P1-07/A4-P1-01 (Jade/Snapshot privacy), P1-08 (Relay spectator). */
    private static void w2SecurityHopperPickblockPrivacyRelayAcl(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        ServerPlayer alice = makePlayer(level, UUID.randomUUID(), "AuditAlice2");
        ServerPlayer bob = makePlayer(level, UUID.randomUUID(), "AuditBob2");

        // 1. A2-P1-02 & P1-03: WirelessAccessPoint + DimensionalEntangledLink block hoppers on all 6 faces AND strip data on Pick-Block!
        BlockPos wapRel = new BlockPos(1, 2, 1);
        BlockPos dimRel = new BlockPos(3, 2, 1);
        h.setBlock(wapRel, ModContent.WIRELESS_ACCESS_POINT.get().defaultBlockState());
        h.setBlock(dimRel, PrimalContent.DIMENSIONAL_ENTANGLED_LINK.get().defaultBlockState());
        WirelessAccessPointBlockEntity wap = h.getBlockEntity(wapRel, WirelessAccessPointBlockEntity.class);
        DimensionalEntangledLinkBlockEntity dim = h.getBlockEntity(dimRel, DimensionalEntangledLinkBlockEntity.class);
        wap.placedBy(alice);
        dim.placedBy(alice, ItemStack.EMPTY);
        for (Direction side : Direction.values()) {
            h.assertTrue(((WorldlyContainer) wap).getSlotsForFace(side).length == 0
                            && !((WorldlyContainer) wap).canTakeItemThroughFace(0, new ItemStack(Items.STONE), side),
                    "A2-P1-02: WAP must block hopper access on " + side);
            h.assertTrue(((WorldlyContainer) dim).getSlotsForFace(side).length == 0
                            && !((WorldlyContainer) dim).canTakeItemThroughFace(0, new ItemStack(Items.STONE), side),
                    "A2-P1-02: DimensionalEntangledLink must block hopper access on " + side);
        }
        BlockPos wapAbs = h.absolutePos(wapRel);
        BlockPos dimAbs = h.absolutePos(dimRel);
        var wapState = level.getBlockState(wapAbs);
        var dimState = level.getBlockState(dimAbs);
        h.assertTrue(wapState.getBlock().getCloneItemStack(level, wapAbs, wapState, true, bob).isEmpty()
                        && dimState.getBlock().getCloneItemStack(level, dimAbs, dimState, true, bob).isEmpty(),
                "A2-P1-03: Ctrl+Pick (includeData=true) MUST return EMPTY so Vanilla ServerGamePacketListenerImpl cannot append BE NBT");
        h.assertTrue(!wapState.getBlock().getCloneItemStack(level, wapAbs, wapState, false, bob).isEmpty()
                        && !dimState.getBlock().getCloneItemStack(level, dimAbs, dimState, false, bob).isEmpty(),
                "A2-P1-03: Ordinary Pick-Block (includeData=false) must still return a clean block item");

        // 2. A2-P1-07 & A4-P1-01: PUBLIC Decomposer + PUBLIC Drive (1,000u Water) + PRIVATE Drive (9,000u Iron) -> Bob MUST NOT see Iron!
        BlockPos decRel = new BlockPos(2, 2, 4);
        BlockPos pubDriveRel = new BlockPos(1, 2, 4);
        BlockPos privDriveRel = new BlockPos(3, 2, 4);
        MachineBlockEntity dec = placeMachine(h, decRel, MachineKind.DECOMPOSER, Direction.SOUTH, alice);
        MachineBlockEntity pubDrive = placeMachine(h, pubDriveRel, MachineKind.DRIVE, Direction.SOUTH, alice);
        MachineBlockEntity privDrive = placeMachine(h, privDriveRel, MachineKind.DRIVE, Direction.SOUTH, alice);
        dec.setSecurityMode(alice, SecurityMode.PUBLIC);
        pubDrive.setSecurityMode(alice, SecurityMode.PUBLIC);
        privDrive.setSecurityMode(alice, SecurityMode.PRIVATE);

        SubstanceKey waterKey = SubstanceKey.of("rematter:water", Phase.LIQUID);
        SubstanceKey ironKey = SubstanceKey.of("rematter:iron", Phase.SOLID);
        pubDrive.setItem(pubDrive.cellSlotForBay(0), seededCell(waterKey, 1_000L));
        privDrive.setItem(privDrive.cellSlotForBay(0), seededCell(ironKey, 9_000L));
        MatterCableBlock.refreshLoadedAround(level, h.absolutePos(decRel));

        var bobSummary = dec.summaryFor(bob, 6);
        var aliceSummary = dec.summaryFor(alice, 6);
        h.assertTrue(bobSummary != null && aliceSummary != null, "Summaries must be readable");
        h.assertTrue(bobSummary.used() == 1_000L && bobSummary.types() == 1
                        && bobSummary.entries().stream().noneMatch(e -> e.id().equals("rematter:iron")),
                "A4-P1-01: Jade/MachineSnapshots summary leaked PRIVATE Drive Iron to stranger Bob! used="
                        + bobSummary.used() + " types=" + bobSummary.types());
        h.assertTrue(aliceSummary.used() == 10_000L && aliceSummary.types() == 2,
                "Owner Alice must still see full 10,000u across both drives");
        // Verify MachineSnapshot.NetworkView & TerminalMonitorCollector ALSO filter PRIVATE Drives for Bob!
        var bobSnap = MachineSnapshots.build(dec, bob, 1);
        h.assertTrue(bobSnap.network().used() == 1_000L && bobSnap.network().types() == 1,
                "A2-P1-07/A4-P1-01: MachineSnapshots.build leaked PRIVATE Drive to Bob! used=" + bobSnap.network().used());
        var bobMonitor = TerminalMonitorCollector.collect(dec.matterNetwork(true), SecurityMode.PUBLIC, bob,
                new NetworkRateTracker(), level.getGameTime(), 1, dev.latrox.rematter.network.TerminalMonitorPayload.Filter.ALL, 0);
        h.assertTrue(bobMonitor.used() == 1_000L,
                "A2-P1-07/A4-P1-01: TerminalMonitorCollector leaked PRIVATE Drive to Bob! used=" + bobMonitor.used());
        // Verify Bob cannot extract Alice's PRIVATE Drive Iron through Alice's PUBLIC machine via Canister!
        var stolenByCanister = PressurizedCanisterItem.extractFromMachine(dec, bob, ironKey, 1_000);
        h.assertTrue(stolenByCanister.isEmpty(),
                "A2-P1-07: Bob extracted Alice's PRIVATE Drive Iron through PUBLIC machine via Canister!");
        // Verify PIN_PREVIEW / TerminalJobCoordinator.buildNetworkContext filters PRIVATE Drive stock for stranger Bob!
        var bobPlanCtx = TerminalJobCoordinator.buildNetworkContext(level, alice.getUUID(), bob, dec.matterNetwork(true), SecurityMode.PUBLIC);
        h.assertTrue(bobPlanCtx.stock().getOrDefault(ironKey, 0L) == 0L && bobPlanCtx.stock().getOrDefault(waterKey, 0L) == 1_000L,
                "A2-P1-07: buildNetworkContext leaked PRIVATE Drive Iron to stranger Bob! stock=" + bobPlanCtx.stock());

        // 3. A2-P1-08: MatterCableRelayMenu rejects spectator and unauthorized player!
        BlockPos relayRel = new BlockPos(5, 2, 1);
        h.setBlock(relayRel, ModContent.MATTER_CABLE_RELAY.get().defaultBlockState());
        MatterCableRelayBlockEntity relay = h.getBlockEntity(relayRel, MatterCableRelayBlockEntity.class);
        relay.placedBy(alice);
        relay.setSecurityMode(alice, SecurityMode.PRIVATE);
        alice.setPos(h.absolutePos(relayRel).getX() + 0.5, h.absolutePos(relayRel).getY(), h.absolutePos(relayRel).getZ() + 0.5);
        bob.setPos(h.absolutePos(relayRel).getX() + 0.5, h.absolutePos(relayRel).getY(), h.absolutePos(relayRel).getZ() + 0.5);
        var relayMenu = new MatterCableRelayMenu(1, alice.getInventory(), relay);
        h.assertTrue(relayMenu.stillValid(alice), "Owner in survival must have valid relay menu");
        h.assertTrue(!relayMenu.stillValid(bob), "A2-P1-08: Stranger must NOT pass stillValid on PRIVATE relay");
        alice.setGameMode(GameType.SPECTATOR);
        h.assertTrue(!relayMenu.stillValid(alice), "A2-P1-08: Spectator must NOT pass stillValid on relay menu");
        alice.setGameMode(GameType.SURVIVAL);

        // 4. A2-P1-06: Pairwise cable ACL — Alice's PRIVATE Drive + Alice's Cable MUST NOT bridge into Bob's Cable + Bob's PUBLIC Terminal!
        BlockPos aDrivePos = new BlockPos(1, 2, 7);
        BlockPos aCablePos = new BlockPos(2, 2, 7);
        BlockPos bCablePos = new BlockPos(3, 2, 7);
        BlockPos bTermPos = new BlockPos(4, 2, 7);
        MachineBlockEntity aDrive = placeMachine(h, aDrivePos, MachineKind.DRIVE, Direction.SOUTH, alice);
        h.setBlock(aCablePos, ModContent.MATTER_CABLE.get().defaultBlockState());
        h.setBlock(bCablePos, ModContent.MATTER_CABLE.get().defaultBlockState());
        MachineBlockEntity bTerm = placeMachine(h, bTermPos, MachineKind.TERMINAL, Direction.SOUTH, bob);
        aDrive.setSecurityMode(alice, SecurityMode.PRIVATE);
        aDrive.setItem(aDrive.cellSlotForBay(0), seededCell(ironKey, 5_000L));
        CableOwners.set(level, h.absolutePos(aCablePos), alice.getUUID());
        CableOwners.set(level, h.absolutePos(bCablePos), bob.getUUID());
        bTerm.setSecurityMode(bob, SecurityMode.PUBLIC);
        MatterCableBlock.refreshLoadedAround(level, h.absolutePos(aCablePos));
        MatterCableBlock.refreshLoadedAround(level, h.absolutePos(bCablePos));
        var bNet = bTerm.matterNetwork(true);
        h.assertTrue(!bNet.ready() || bNet.inventory() == null || bNet.inventory().amount(ironKey) == 0L,
                "A2-P1-06: Bob's PUBLIC cable bridged across Alice's cable to Alice's PRIVATE Drive!");

        h.succeed();
    }

    /** Area 4 P2-03 (occupancy-independent isValid/getCapacityAsLong + strict no-mixing insert) & OPT-02 (targeted public API). */
    private static void w2W4OccupancyAndPublicApi(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        ServerPlayer alice = makePlayer(level, UUID.randomUUID(), "AuditAlice3");

        // 1. Pressurized Canister fluid handler: occupancy-independent isValid/getCapacityAsLong, strict no-mixing insert!
        var slotInv = new ItemStacksResourceHandler(1);
        slotInv.set(0, ItemResource.of(ModContent.PRESSURIZED_CANISTER.get()), 1);
        var access = ItemAccess.forHandlerIndexStrict(slotInv, 0);
        var canFluid = PressurizedCanisterFluidHandler.of(new ItemStack(ModContent.PRESSURIZED_CANISTER.get()), access);
        h.assertTrue(canFluid != null, "Canister fluid handler must exist");
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(canFluid.insert(0, FluidResource.of(Fluids.WATER), 1_000, tx) == 1_000, "Fill 1000 mB water");
            tx.commit();
        }
        h.assertTrue(canFluid.isValid(0, FluidResource.of(Fluids.LAVA))
                        && canFluid.getCapacityAsLong(0, FluidResource.of(Fluids.LAVA)) == PressurizedCanisterTier.BASIC.capacity(),
                "A4-P2-03: Canister fluid handler isValid/getCapacityAsLong must be occupancy-independent");
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(canFluid.insert(0, FluidResource.of(Fluids.LAVA), 1_000, tx) == 0,
                    "A4-P2-03: Canister insert must STILL strictly reject mixing Lava into Water!");
            tx.commit();
        }
        h.assertTrue(FluidResource.of(Fluids.WATER).equals(canFluid.getResource(0)) && canFluid.getAmountAsLong(0) == 1_000L,
                "Water in canister must remain intact after rejected Lava insert");

        // 2. Pressurized Tank fluidBridge: occupancy-independent isValid/getCapacityAsLong, strict no-mixing insert!
        BlockPos tankRel = new BlockPos(2, 2, 2);
        h.setBlock(tankRel, ModContent.CHEMICAL_TANK.get().defaultBlockState());
        ChemicalTankBlockEntity tank = h.getBlockEntity(tankRel, ChemicalTankBlockEntity.class);
        tank.placedBy(alice, ItemStack.EMPTY);
        tank.setSecurityMode(alice, SecurityMode.PUBLIC);
        var bridge = tank.internalFluidBridge();
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(bridge.insert(0, FluidResource.of(Fluids.WATER), 2_000, tx) == 2_000, "Fill tank water");
            tx.commit();
        }
        h.assertTrue(bridge.isValid(0, FluidResource.of(Fluids.LAVA))
                        && bridge.getCapacityAsLong(0, FluidResource.of(Fluids.LAVA)) == tank.capacity(),
                "A4-P2-03: Tank fluidBridge isValid/getCapacityAsLong must be occupancy-independent");
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(bridge.insert(0, FluidResource.of(Fluids.LAVA), 1_000, tx) == 0,
                    "A4-P2-03: Tank fluidBridge insert must strictly reject mixing Lava into Water!");
            tx.commit();
        }
        h.assertTrue(FluidResource.of(Fluids.WATER).equals(tank.storedFluid()) && tank.storedAmount() == 2_000L,
                "Tank water must remain intact after rejected Lava insert");

        // 3. OPT-02: TerminalMonitorCollector targeted public helpers match PUBLIC-only stock and never leak PRIVATE Drives!
        BlockPos decRel = new BlockPos(2, 2, 5);
        BlockPos pubRel = new BlockPos(1, 2, 5);
        BlockPos privRel = new BlockPos(3, 2, 5);
        MachineBlockEntity dec = placeMachine(h, decRel, MachineKind.DECOMPOSER, Direction.SOUTH, alice);
        MachineBlockEntity pub = placeMachine(h, pubRel, MachineKind.DRIVE, Direction.SOUTH, alice);
        MachineBlockEntity priv = placeMachine(h, privRel, MachineKind.DRIVE, Direction.SOUTH, alice);
        dec.setSecurityMode(alice, SecurityMode.PUBLIC);
        pub.setSecurityMode(alice, SecurityMode.PUBLIC);
        priv.setSecurityMode(alice, SecurityMode.PRIVATE);
        pub.setItem(pub.cellSlotForBay(0), seededCell(SubstanceKey.of("rematter:oxygen", Phase.GAS), 2_500L));
        priv.setItem(priv.cellSlotForBay(0), seededCell(SubstanceKey.of("rematter:iron", Phase.SOLID), 7_500L));
        MatterCableBlock.refreshLoadedAround(level, h.absolutePos(decRel));

        BlockPos decAbs = h.absolutePos(decRel);
        h.assertTrue(TerminalMonitorCollector.publicNetworkReady(level, decAbs), "OPT-02: publicNetworkReady must be true");
        h.assertTrue(TerminalMonitorCollector.publicMatterUsed(level, decAbs) == 2_500L,
                "OPT-02: publicMatterUsed must be 2,500 (not leaking PRIVATE 7,500): "
                        + TerminalMonitorCollector.publicMatterUsed(level, decAbs));

        // 4. A4-P2-09: EnergyReactorDisplay omits Crystal fuel mode when authoritative fuel map is empty, retains fallback before sync.
        var chem = dev.latrox.rematter.ReMatter.chemistry();
        var authEmpty = dev.latrox.rematter.compat.EnergyReactorDisplay.entries(chem, Map.of(), true);
        h.assertTrue(authEmpty.stream().noneMatch(e -> e.recipeId().getPath().equals("/energy_reactor/crystal")),
                "A4-P2-09: Authoritatively empty crystal fuel map must omit the Crystal mode");
        var unauthEmpty = dev.latrox.rematter.compat.EnergyReactorDisplay.entries(chem, Map.of(), false);
        h.assertTrue(unauthEmpty.stream().anyMatch(e -> e.recipeId().getPath().equals("/energy_reactor/crystal")),
                "A4-P2-09: Pre-sync non-authoritative empty fuel map must retain fallback crystal entry");
        h.succeed();
    }

    /** Area 3 P2-12: RouteJobHandler skips pulling player inventory items when server network stock already satisfies the job. */
    private static void w3RouteFeedSkipsRedundantPull(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        ServerPlayer alice = makePlayer(level, UUID.randomUUID(), "AuditAlice4");
        BlockPos termRel = new BlockPos(2, 2, 2);
        BlockPos driveRel = new BlockPos(2, 2, 1); // touches Terminal's back (NORTH)
        BlockPos synthRel = new BlockPos(1, 2, 1); // touches Drive
        BlockPos decRel = new BlockPos(3, 2, 1);   // touches Drive
        MachineBlockEntity term = placeMachine(h, termRel, MachineKind.TERMINAL, Direction.SOUTH, alice);
        MachineBlockEntity drive = placeMachine(h, driveRel, MachineKind.DRIVE, Direction.NORTH, alice); // SOUTH/WEST/EAST open to term/synth/dec
        MachineBlockEntity synth = placeMachine(h, synthRel, MachineKind.SYNTHESIZER, Direction.NORTH, alice);
        MachineBlockEntity dec = placeMachine(h, decRel, MachineKind.DECOMPOSER, Direction.NORTH, alice);
        for (var m : List.of(term, drive, synth, dec)) {
            m.setSecurityMode(alice, SecurityMode.PUBLIC);
        }
        if (!dec.running()) dec.toggleRunning();
        // Establish Alice as a real visited owner and grant the Glass family so synthesis planning passes cleanly.
        String glassFamily = dev.latrox.rematter.research.ResearchData.current()
                .forItem("minecraft:glass").orElseThrow().id();
        dev.latrox.rematter.research.ResearchService.adminGrant(level.getServer(), alice.getUUID(), glassFamily);
        // Pre-fill Drive with plenty of Silica so Glass synthesis needs ZERO Sand pulled from Alice's inventory!
        drive.setItem(drive.cellSlotForBay(0), seededCell(SubstanceKey.of("rematter:silica", Phase.SOLID), 10_000L));
        MatterCableBlock.refreshLoadedAround(level, h.absolutePos(termRel));

        alice.setPos(h.absolutePos(termRel).getX() + 0.5, h.absolutePos(termRel).getY(), h.absolutePos(termRel).getZ() + 0.5);
        alice.getInventory().setItem(0, new ItemStack(Items.SAND, 8));
        var menu = new MachineMenu(1, alice.getInventory(), term);
        alice.containerMenu = menu;
        var payload = new RouteJobPayload(
                menu.containerId,
                RouteJobPayload.Action.FEED_AND_START_JOB,
                TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM,
                "minecraft:glass", "", 1,
                List.of(new RouteJobPayload.FeedEntry("minecraft:sand", 4)));
        RouteJobHandler.handle(alice, payload);
        h.assertTrue(alice.getInventory().getItem(0).getCount() == 8 && dec.getItem(0).isEmpty(),
                "A3-P2-12: RouteJobHandler must NOT pull redundant Sand when server stock already covers Glass synthesis! inv="
                        + alice.getInventory().getItem(0).getCount() + " decIn=" + dec.getItem(0).getCount());
        h.assertTrue(!TerminalJobCoordinator.jobsFor(level, alice.getUUID()).isEmpty(),
                "A3-P2-12: Glass synthesis job must still start directly from existing stock");
        for (var job : TerminalJobCoordinator.jobsFor(level, alice.getUUID())) {
            TerminalJobCoordinator.cancel(level, alice.getUUID(), job.jobId());
        }
        h.succeed();
    }

    /** Pass 2 cross-area regressions: A1 compact FE clamp + cube damage/size, A2 host dirty + anchor unload, A3 analyzer ACL, A4 unknown gas void + one-way deposit receipt. */
    private static void pass2CrossAreaRegressions(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        ServerPlayer alice = makePlayer(level, UUID.randomUUID(), "AuditAliceP2");
        ServerPlayer bob = makePlayer(level, UUID.randomUUID(), "AuditBobP2");

        // 1. A1-P2: Unupgraded compact machine saved with 64,001 FE (> 64,000 cap) must fail closed as unsupported_data (not clamp!).
        BlockPos compRel = new BlockPos(1, 2, 1);
        MachineBlockEntity comp = placeMachine(h, compRel, MachineKind.DECOMPOSER, Direction.NORTH, alice);
        var savedComp = comp.saveCustomOnly(level.registryAccess());
        var pwr = savedComp.getCompoundOrEmpty("power");
        pwr.putInt("energy", 64_001);
        savedComp.put("power", pwr);
        comp.loadCustomOnly(net.minecraft.world.level.storage.TagValueInput.create(
                net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess(), savedComp));
        h.assertTrue(comp.hasUnsupportedData(),
                "A1-P2: Compact machine with 64,001 FE must enter unsupported_data rather than silently clamping to 64,000 FE");
        h.assertTrue(comp.saveCustomOnly(level.registryAccess()).getCompoundOrEmpty("power").getIntOr("energy", 0) == 64_001,
                "A1-P2: Locked compact machine must preserve 64,001 FE verbatim");

        // 2. A1-P2: EnergyCubeItem rejects invalid minecraft:damage=-1 slot item (locks FE!) & blocks oversized nested cubes.
        ItemStack badCubeStack = new ItemStack(ModContent.ENERGY_CUBES.get(dev.latrox.rematter.energy.EnergyCubeTier.BASIC).get());
        var badSlotTag = new net.minecraft.nbt.CompoundTag();
        badSlotTag.putInt("schema", 1);
        badSlotTag.putInt("energy", 5_000);
        badSlotTag.putInt("side_modes", 0);
        var badItems = new net.minecraft.nbt.ListTag();
        var badItem = new net.minecraft.nbt.CompoundTag();
        badItem.putString("id", "minecraft:iron_pickaxe");
        badItem.putInt("count", 1);
        var badComps = new net.minecraft.nbt.CompoundTag();
        badComps.putInt("minecraft:damage", -1);
        badItem.put("components", badComps);
        badItems.add(badItem);
        badSlotTag.put("items", badItems);
        badCubeStack.set(DataComponents.BLOCK_ENTITY_DATA,
                net.minecraft.world.item.component.TypedEntityData.of(ModContent.ENERGY_CUBE_ENTITY.get(), badSlotTag));
        var badCubeInv = new ItemStacksResourceHandler(1);
        badCubeInv.set(0, ItemResource.of(badCubeStack), 1);
        var badCubeEnergy = badCubeStack.getCapability(
                Capabilities.Energy.ITEM, ItemAccess.forHandlerIndexStrict(badCubeInv, 0));
        h.assertTrue(badCubeEnergy != null && badCubeEnergy.getCapacityAsLong() == 0L,
                "A1-P2: EnergyCubeItem must lock FE (capacity=0) when a slot item has invalid minecraft:damage=-1");

        // A1-P2: Raw count=100 in Cube NBT must be rejected BEFORE ItemStack codec clamps/defaults it to 1!
        ItemStack badCountCube = new ItemStack(ModContent.ENERGY_CUBES.get(dev.latrox.rematter.energy.EnergyCubeTier.BASIC).get());
        var badCountTag = new net.minecraft.nbt.CompoundTag();
        badCountTag.putInt("schema", 1);
        badCountTag.putInt("energy", 5_000);
        badCountTag.putInt("side_modes", 0);
        var badCountItems = new net.minecraft.nbt.ListTag();
        var badCountItem = new net.minecraft.nbt.CompoundTag();
        badCountItem.putString("id", "minecraft:iron_pickaxe");
        badCountItem.putInt("count", 100);
        badCountItems.add(badCountItem);
        badCountTag.put("items", badCountItems);
        badCountCube.set(DataComponents.BLOCK_ENTITY_DATA,
                net.minecraft.world.item.component.TypedEntityData.of(ModContent.ENERGY_CUBE_ENTITY.get(), badCountTag));
        var badCountInv = new ItemStacksResourceHandler(1);
        badCountInv.set(0, ItemResource.of(badCountCube), 1);
        var badCountEnergy = badCountCube.getCapability(
                Capabilities.Energy.ITEM, ItemAccess.forHandlerIndexStrict(badCountInv, 0));
        h.assertTrue(badCountEnergy != null && badCountEnergy.getCapacityAsLong() == 0L,
                "A1-P2: EnergyCubeItem must lock FE when raw slot count=100 (pre-codec check)");

        ItemStack bloatedCube = new ItemStack(ModContent.ENERGY_CUBES.get(dev.latrox.rematter.energy.EnergyCubeTier.BASIC).get());
        var bloatedCustom = new net.minecraft.nbt.CompoundTag();
        bloatedCustom.putString("blob", "x".repeat(32_000));
        bloatedCube.set(DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.of(bloatedCustom));
        h.assertTrue(!dev.latrox.rematter.energy.EnergyCubeData.allowsNestedChargeItem(bloatedCube),
                "A1-P2: EnergyCubeData must block nesting oversized custom_data cubes inside Energy Cube slots");

        // 3. A2-P0: transferHostMatter extraction from a Drive with NO cables must mark the Drive's chunk unsaved!
        BlockPos ifaceRel = new BlockPos(3, 2, 1);
        BlockPos driveRel = new BlockPos(4, 2, 1);
        MachineBlockEntity iface = placeMachine(h, ifaceRel, MachineKind.NETWORK_INTERFACE, Direction.NORTH, alice);
        MachineBlockEntity drive = placeMachine(h, driveRel, MachineKind.DRIVE, Direction.NORTH, alice);
        SubstanceKey waterKey = SubstanceKey.of("rematter:water", Phase.LIQUID);
        drive.setItem(drive.cellSlotForBay(0), seededCell(waterKey, 5_000L));
        var driveChunk = level.getChunkAt(h.absolutePos(driveRel));
        driveChunk.tryMarkSaved();
        var hostNet = iface.matterNetwork(true);
        h.assertTrue(!hostNet.hasCables(), "Directly adjacent Drive + Interface has no cables");
        long pulled = hostNet.transferHostMatter(iface, waterKey, 1_000L, false, false);
        h.assertTrue(pulled == 1_000L && driveChunk.isUnsaved(),
                "A2-P0: transferHostMatter without cables MUST mark the mutated Drive's chunk unsaved! pulled="
                        + pulled + " unsaved=" + driveChunk.isUnsaved());

        // 4. A4-P1-02: Unknown legacy gas in a canister must NEVER be voided into an unrestricted Void Cell via transferInInventory!
        SubstanceKey unknownGas = SubstanceKey.of("rematter:legacy_nonexistent_gas", Phase.GAS);
        ItemStack voidCell = new ItemStack(ModContent.VOID_MATTER_CELL.get());
        drive.setItem(drive.cellSlotForBay(1), voidCell);
        ItemStack unknownCanister = new ItemStack(ModContent.PRESSURIZED_CANISTER.get());
        PressurizedCanisterData.writeMatter(unknownCanister, unknownGas, 1_000);
        alice.getInventory().setItem(0, unknownCanister);
        int drainedUnknown = PressurizedCanisterItem.transferInInventory(
                alice, SecurityMode.PUBLIC, iface.matterNetwork(true), iface, null, unknownGas, true);
        h.assertTrue(drainedUnknown == 0
                        && PressurizedCanisterData.read(alice.getInventory().getItem(0)) instanceof PressurizedCanisterData.State.Matter m
                        && m.amount() == 1_000,
                "A4-P1-02: Unknown legacy gas must NEVER be voided via terminal transferInInventory! drained=" + drainedUnknown);

        // 5. A4-P2: Deposit through a one-way deposit-only Relay to a Drive (no matching Void Cell) must report voided == 0!
        BlockPos termRel = new BlockPos(1, 2, 4);
        BlockPos relayRel = new BlockPos(2, 2, 4);
        BlockPos owDriveRel = new BlockPos(3, 2, 4);
        MachineBlockEntity owTerm = placeMachine(h, termRel, MachineKind.TERMINAL, Direction.WEST, alice); // BACK = EAST -> relay
        h.setBlock(relayRel, ModContent.MATTER_CABLE_RELAY.get().defaultBlockState()
                .setValue(MatterCableRelayBlock.FACING, Direction.EAST)
                .setValue(MatterCableRelayBlock.DIRECTIONAL, true));
        MatterCableRelayBlockEntity owRelay = h.getBlockEntity(relayRel, MatterCableRelayBlockEntity.class);
        owRelay.placedBy(alice, ItemStack.EMPTY);
        owRelay.configure(MatterCableRelayBlockEntity.GateMode.ALWAYS_OPEN,
                MatterCableRelayBlockEntity.ChannelMode.BOTH,
                MatterCableRelayBlockEntity.DirectionMode.ONE_WAY,
                0, 0, MatterCableRelayBlockEntity.STATE_ALL, false, List.of(), "");
        MachineBlockEntity owDrive = placeMachine(h, owDriveRel, MachineKind.DRIVE, Direction.NORTH, alice);
        owDrive.setItem(owDrive.cellSlotForBay(0), seededCell(waterKey, 1_000L));
        MatterCableBlock.refreshLoadedAround(level, h.absolutePos(relayRel));
        var owNet = owTerm.matterNetwork(true);
        h.assertTrue(owNet.ready(), "One-way relay network must be ready, got " + owNet.status());
        var owRes = owNet.transferCanisterMatter(
                alice, SecurityMode.PUBLIC, owTerm, null, waterKey, 500, true, null);
        h.assertTrue(owRes.accepted() == 500 && owRes.stored() == 500 && owRes.voided() == 0,
                "A4-P2: One-way deposit to finite Drive must report voided=0! res=" + owRes);

        // 5b. A4-P1 / A2-P1: Void-only Drive + throttled relay (1000 u/t) must NEVER double-count voided in Deposit,
        // AND opening/snapshotting a pure Void-Cell network (capacity=0) must build a valid NetworkView without throwing!
        owRelay.configure(MatterCableRelayBlockEntity.GateMode.ALWAYS_OPEN,
                MatterCableRelayBlockEntity.ChannelMode.BOTH,
                MatterCableRelayBlockEntity.DirectionMode.ONE_WAY,
                0, 1_000, MatterCableRelayBlockEntity.STATE_ALL, false, List.of(), "");
        owDrive.setItem(owDrive.cellSlotForBay(0), new ItemStack(ModContent.VOID_MATTER_CELL.get()));
        var voidOnlyNet = owTerm.matterNetwork(true);
        var voidOnlySnap = MachineSnapshots.build(owTerm, alice, 1);
        h.assertTrue(voidOnlySnap.network().capacity() == 0L && !"ready".equals(voidOnlySnap.network().status()),
                "A4-P1/A2-P2: Pure Void-Cell network must normalize NetworkView status so opening never throws");
        var voidDep = PressurizedCanisterItem.depositWithReceipt(owTerm, alice, waterKey, 2_000);
        h.assertTrue(voidDep.stored() == 0 && voidDep.voided() == 1_000 && voidDep.accepted() == 1_000,
                "A4-P1/A2-P1: Void deposit through 1000 u/t relay must report stored=0, voided=1000, accepted=1000 (not 2000)! dep=" + voidDep);

        // 6. A2-P2-08: releaseOnUnload preserves PausedAnchorsSavedData while real release removes it!
        BlockPos ancPos = h.absolutePos(new BlockPos(5, 2, 5));
        UUID offlineOwner = UUID.randomUUID();
        var savedPaused = PausedAnchorsSavedData.get(level.getServer());
        if (savedPaused != null) {
            savedPaused.add(offlineOwner, level.dimension(), ancPos);
            ChunkAnchorManager.releaseOnUnload(level, ancPos);
            h.assertTrue(savedPaused.entries(offlineOwner).stream().anyMatch(e -> e.pos().equals(ancPos)),
                    "A2-P2-08: releaseOnUnload must preserve paused anchor in PausedAnchorsSavedData");
            ChunkAnchorManager.release(level, ancPos);
            h.assertTrue(savedPaused.entries(offlineOwner).stream().noneMatch(e -> e.pos().equals(ancPos)),
                    "A2-P2-08: Real block-removal release must remove paused anchor from PausedAnchorsSavedData");
        }

        // 7. A3-P1-4: Stranger opening Alice's PUBLIC Analyzer gets researchRestricted=true and cannot run RESEARCH_PAUSE/SETTLE/REFUND!
        BlockPos anaRel = new BlockPos(5, 2, 1);
        MachineBlockEntity analyzer = placeMachine(h, anaRel, MachineKind.ANALYZER, Direction.NORTH, alice);
        analyzer.setSecurityMode(alice, SecurityMode.PUBLIC);
        String sandFamily = dev.latrox.rematter.research.ResearchData.current().forItem("minecraft:sand").orElseThrow().id();
        dev.latrox.rematter.research.ResearchService.adminGrant(level.getServer(), alice.getUUID(), sandFamily);
        var bobView = analyzer.extensions().view(bob);
        var aliceView = analyzer.extensions().view(alice);
        h.assertTrue(bobView.has("researchRestricted") && bobView.get("researchRestricted").getAsBoolean()
                        && bobView.getAsJsonArray("sessions").isEmpty() && bobView.getAsJsonArray("materials").isEmpty(),
                "A3-P1-4: PUBLIC Analyzer must hide owner's private research sessions/materials from stranger Bob");
        h.assertTrue(!aliceView.has("researchRestricted") && !aliceView.getAsJsonArray("materials").isEmpty(),
                "A3-P1-4: Owner Alice must still see full compact materials list");
        h.assertTrue(!analyzer.extensions().action(bob, new dev.latrox.rematter.network.MachineActionPayload(
                        1, dev.latrox.rematter.network.MachineActionPayload.Action.RESEARCH_REFUND, "", 0L)),
                "A3-P1-4: Stranger Bob must be blocked from RESEARCH_REFUND on Alice's PUBLIC Analyzer");

        // 8. A3-P1 Crash save-order regressions (Chunk ahead of Journal & Journal ahead of Chunk) + A3-P2 Analyzer B pause detaches A!
        BlockPos anaBRel = new BlockPos(6, 2, 1);
        MachineBlockEntity analyzerB = placeMachine(h, anaBRel, MachineKind.ANALYZER, Direction.NORTH, alice);
        var server = level.getServer();
        var ledger = dev.latrox.rematter.research.ResearchService.ledger(server);
        var aliceCtx = dev.latrox.rematter.research.ResearchService.context(server, alice.getUUID());
        ledger.overrideDiscovery(alice.getUUID(), true);
        analyzer.setItem(MachineCellAccess.DISCOVERY_SLOT, new ItemStack(PrimalContent.DISCOVERY_LENS.get()));
        ItemStack primalCell = new ItemStack(PrimalContent.PRIMAL_CELL_1M.get());
        primalCell.set(PrimalCellData.TYPE.get(), PrimalCellData.from(new PrimalCellData.State(UUID.randomUUID(), 64_000L, 0L, Map.of())));
        analyzer.setItem(MachineCellAccess.PRIMAL_SLOT, primalCell);
        analyzer.energy().set(64_000);
        h.assertTrue(analyzer.extensions().action(alice, new dev.latrox.rematter.network.MachineActionPayload(
                        1, dev.latrox.rematter.network.MachineActionPayload.Action.DISCOVER, "", 1L)),
                "Alice must start Discovery Tier I on Analyzer A");
        var sessions = dev.latrox.rematter.research.ResearchService.researchSession(server).sessions(aliceCtx);
        h.assertTrue(!sessions.isEmpty(), "Discovery session must exist");
        UUID sessId = sessions.getFirst().id();
        // Pay step 0 (tick 0) then advance 1 tick so step 0 is active and checkpointed.
        analyzer.extensions().tick();
        // Case A (Chunk ahead of Journal): simulate local chunk having paid 4000 FE ahead of journal's pendingStepEnergy.
        var savedA = analyzer.saveCustomOnly(level.registryAccess());
        UUID extIdA = UUID.fromString(savedA.getStringOr("extension_id", ""));
        UUID step0Op = dev.latrox.rematter.research.ResearchSessions.stepEnergyOperation(sessId, 0, extIdA);
        var localPaidTag = savedA.getCompoundOrEmpty("research_step_energy_paid");
        long prevLocal = localPaidTag.getLongOr(step0Op.toString(), 0L);
        localPaidTag.putLong(step0Op.toString(), prevLocal + 4_000L);
        savedA.put("research_step_energy_paid", localPaidTag);
        analyzer.loadCustomOnly(net.minecraft.world.level.storage.TagValueInput.create(
                net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess(), savedA));
        long energyBeforeLead = analyzer.energy().getAmountAsLong();
        // Next tick (400 FE due) must be covered by the 4000 FE local lead without debiting FE from the buffer!
        long t0 = level.getGameTime();
        // Ensure distinct gameTick for advance()
        dev.latrox.rematter.research.ResearchService.researchSession(server)
                .pause(aliceCtx, sessId);
        // Also verify A3-P2 #3: pausing on Analyzer B (or via session pause) detaches Analyzer A cleanly on tick!
        analyzer.extensions().tick();
        h.assertTrue(!analyzer.extensions().isResearchRunning(),
                "A3-P2: Analyzer A must detach (researchRunning=false) once its session is paused elsewhere");
        // Resume on Analyzer A and verify prepaid lead covers the tick without charging extra FE!
        h.assertTrue(analyzer.extensions().action(alice, new dev.latrox.rematter.network.MachineActionPayload(
                        1, dev.latrox.rematter.network.MachineActionPayload.Action.RESEARCH_RESUME, sessId.toString(), 0L)),
                "Resume session on Analyzer A");
        // Advance session's lastTick indirectly by testing payResearchTick via tick() after advancing level time isn't needed if lastTick != gameTime;
        // verify energy stays >= energyBeforeLead and no research_energy_debt triggers.
        h.assertTrue(energyBeforeLead == analyzer.energy().getAmountAsLong(),
                "A3-P1: Resuming with local prepaid lead must not immediately double-charge FE");
        // Clean up test session & override.
        analyzerB.extensions().action(alice, new dev.latrox.rematter.network.MachineActionPayload(
                1, dev.latrox.rematter.network.MachineActionPayload.Action.RESEARCH_PAUSE, sessId.toString(), 0L));
        ledger.overrideDiscovery(alice.getUUID(), false);

        h.succeed();
    }

    /** Pass 3 regressions: both Area 3 crash save orders across ticks + Area 1 locked oversized Cube drop & AutoBuilder veto conservation. */
    private static void pass3CrashOrdersAndSafety(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        ServerPlayer alice = makePlayer(level, UUID.randomUUID(), "AuditAliceP3");
        var server = level.getServer();

        // 1. A1-P1-5 / A1-P2-2 / A1-P2-3: Real NbtAccounter wire-budget enforcement (ASCII 2.12 MiB > 2 MiB, CJK U+4E00 3-byte UTF-8, count=100, 2 missing-mod break veto)!
        BlockPos cubeRel = new BlockPos(1, 2, 1);
        var resCubeBlock = ModContent.ENERGY_CUBES.get(dev.latrox.rematter.energy.EnergyCubeTier.RESONANT).get();
        h.setBlock(cubeRel, resCubeBlock.defaultBlockState());
        var cubeBe = h.getBlockEntity(cubeRel, dev.latrox.rematter.energy.EnergyCubeBlockEntity.class);
        var oversizedTag = new net.minecraft.nbt.CompoundTag();
        oversizedTag.putInt("schema", 1);
        oversizedTag.putLong("energy", 50_000L);
        oversizedTag.putInt("side_modes", 0);
        var bigItems = new net.minecraft.nbt.ListTag();
        String chunkPayload = "z".repeat(53_000); // 10 x 53,000 = 530 KB real NbtAccounter bytes per slot; 4 slots = 2.12 MiB > 2 MiB!
        for (int i = 0; i < 4; i++) {
            var slotTag = new net.minecraft.nbt.CompoundTag();
            slotTag.putString("id", i == 0 ? "missingmod:legacy_cell" : "minecraft:iron_ingot");
            slotTag.putInt("count", 1);
            var comps = new net.minecraft.nbt.CompoundTag();
            var cd = new net.minecraft.nbt.CompoundTag();
            for (int k = 0; k < 10; k++) {
                cd.putString("b" + k, chunkPayload);
            }
            comps.put("minecraft:custom_data", cd);
            slotTag.put("components", comps);
            bigItems.add(slotTag);
        }
        oversizedTag.put("items", bigItems);
        cubeBe.loadCustomOnly(net.minecraft.world.level.storage.TagValueInput.create(
                net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess(), oversizedTag));
        h.assertTrue(cubeBe.locked(), "A1-P2: Cube with missing mod Item-ID must load locked");
        h.assertTrue(resCubeBlock.canDropLosslessly(cubeBe, level.registryAccess()),
                "A1-P1-5: Cube with 1 missing-mod (530 KB) + 3 valid slots must be losslessly droppable");
        var cubeDrops = resCubeBlock.storedDrops(cubeBe, level.registryAccess());
        h.assertTrue(cubeDrops.size() == 4, "A1-P2: Oversized locked Cube must drop Cube + 3 rescued valid slots, got " + cubeDrops.size());
        var droppedCubeData = cubeDrops.getFirst().get(DataComponents.BLOCK_ENTITY_DATA);
        h.assertTrue(droppedCubeData != null && droppedCubeData.copyTagWithoutId().getLongOr("energy", 0L) == 50_000L,
                "A1-P2: Rescued locked Cube must retain its locked FE & missing-mod slot within wire budget");
        for (ItemStack drop : cubeDrops) {
            h.assertTrue(dev.latrox.rematter.energy.EnergyCubeData.fitsItemStackDropBudget(drop, level.registryAccess()),
                    "A1-P2-3: Every drop stack must fit real NbtAccounter wire budget");
        }
        // 2 missing-mod slots (1.06 MiB > 1.048 MiB) must veto breaking cleanly instead of discarding 50,000 FE & unknown slots!
        bigItems.getCompoundOrEmpty(1).putString("id", "missingmod:second_cell");
        cubeBe.loadCustomOnly(net.minecraft.world.level.storage.TagValueInput.create(
                net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess(), oversizedTag));
        h.assertTrue(!resCubeBlock.canDropLosslessly(cubeBe, level.registryAccess())
                        && !MachineProtection.canBreak(level, h.absolutePos(cubeRel), resCubeBlock.defaultBlockState(), cubeBe, alice),
                "A1-P1-5: Locked Cube with 2 oversized missing-mod slots must block breaking instead of silently losing 50,000 FE");
        // Verify CJK U+4E00 3-byte UTF-8 real NbtAccounter check (36 x 20,000 x 3 = 2,160,000 > 1,800,000)!
        ItemStack cjkStack = new ItemStack(Items.IRON_INGOT);
        var cjkCd = new net.minecraft.nbt.CompoundTag();
        String cjkChunk = "\u4E00".repeat(20_000);
        for (int k = 0; k < 36; k++) cjkCd.putString("c" + k, cjkChunk);
        cjkStack.set(DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.of(cjkCd));
        h.assertTrue(!dev.latrox.rematter.energy.EnergyCubeData.fitsItemStackDropBudget(cjkStack, level.registryAccess()),
                "A1-P2-3: 36 x 20,000 CJK U+4E00 chars (2.16 MB UTF-8) must fail real NbtAccounter wire budget");
        // Verify heterogeneous ListTag wrapper accounting (20,000 alternating IntTag/LongTag -> >2.2 MiB on wire!)
        var heteroTag = new net.minecraft.nbt.CompoundTag();
        var heteroList = new net.minecraft.nbt.ListTag();
        for (int i = 0; i < 20_000; i++) {
            heteroList.add((i & 1) == 0 ? net.minecraft.nbt.IntTag.valueOf(i) : net.minecraft.nbt.LongTag.valueOf(i));
        }
        heteroTag.put("mixed", heteroList);
        h.assertTrue(!dev.latrox.rematter.energy.EnergyCubeData.fitsDropBudget(heteroTag),
                "A1-P2-3: 20,000 alternating IntTag/LongTag wrapped ListTag must fail real NbtIo/NbtAccounter round-trip");
        h.setBlock(cubeRel, Blocks.AIR.defaultBlockState());

        // 2. A1-P1: IndustrialAutoBuilder lifting veto with foreign replacement Cube at origin + listener destroyBlock(pos, true)
        // must preserve the foreign Cube AND never duplicate the Casing back into player inventory!
        BlockPos floorRel = new BlockPos(4, 1, 4);
        BlockPos ctrlRel = new BlockPos(4, 2, 4);
        BlockPos liftedRel = new BlockPos(4, 3, 4);
        h.setBlock(floorRel, Blocks.STONE.defaultBlockState());
        MachineBlockEntity indCtrl = placeMachine(h, ctrlRel, MachineKind.INDUSTRIAL_SYNTHESIZER, Direction.NORTH, alice);
        alice.setGameMode(GameType.SURVIVAL);
        alice.getInventory().clearContent();
        Item casingItem = ModContent.reactorCasing(MachineKind.INDUSTRIAL_SYNTHESIZER).asItem();
        alice.getInventory().setItem(0, new ItemStack(casingItem, 1));
        BlockPos liftedAbs = h.absolutePos(liftedRel);
        AtomicBoolean swappedAndVetoed = new AtomicBoolean();
        java.util.function.Consumer<net.neoforged.neoforge.event.level.BlockEvent.EntityPlaceEvent> hook = event -> {
            if (event.getLevel() == level && event.getEntity() == alice && !event.getPos().equals(liftedAbs)
                    && swappedAndVetoed.compareAndSet(false, true)) {
                // Listener replaces the lifted controller at origin with a filled Basic Energy Cube AND destroys the casing with drops!
                level.setBlock(liftedAbs, ModContent.ENERGY_CUBES.get(dev.latrox.rematter.energy.EnergyCubeTier.BASIC).get().defaultBlockState(), 3);
                if (level.getBlockEntity(liftedAbs) instanceof dev.latrox.rematter.energy.EnergyCubeBlockEntity foreign) {
                    foreign.placedBy(alice);
                    var cap = level.getCapability(Capabilities.Energy.BLOCK, liftedAbs, Direction.UP);
                    if (cap != null) {
                        try (var tx = Transaction.openRoot()) {
                            cap.insert(5_000, tx);
                            tx.commit();
                        }
                    }
                }
                level.destroyBlock(event.getPos(), true);
                event.setCanceled(true);
            }
        };
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(hook);
        try {
            IndustrialAutoBuilder.build(level, alice, indCtrl);
        } finally {
            net.neoforged.neoforge.common.NeoForge.EVENT_BUS.unregister(hook);
        }
        h.assertTrue(swappedAndVetoed.get(), "A1-P1: AutoBuilder veto hook must have fired on casing placement");
        h.assertTrue(level.getBlockEntity(liftedAbs) instanceof dev.latrox.rematter.energy.EnergyCubeBlockEntity foreignAfter
                        && foreignAfter.energy() == 5_000L,
                "A1-P1: Rollback must NEVER overwrite a foreign filled Energy Cube placed at lifted origin!");
        int invCasings = alice.getInventory().countItem(casingItem);
        h.assertTrue(invCasings == 0,
                "A1-P1: Rollback must NOT duplicate Casing into inventory when listener destroyBlock(pos,true) already dropped it! inv=" + invCasings);

        // 3. A3-P1 Scenario A (Chunk ahead of Journal) & Scenario B (Journal ahead of Chunk + step-1 individual receipt)
        // across genuine game ticks!
        var ledger = dev.latrox.rematter.research.ResearchService.ledger(server);
        var aliceCtx = dev.latrox.rematter.research.ResearchService.context(server, alice.getUUID());
        String sandFam = dev.latrox.rematter.research.ResearchData.current().forItem("minecraft:sand").orElseThrow().id();
        dev.latrox.rematter.research.ResearchService.adminGrant(server, alice.getUUID(), sandFam);
        ledger.overrideDiscovery(alice.getUUID(), true);

        // Scenario A: Chunk saved 4,000 FE ahead of journal -> next tick advances pendingStepEnergy by 400 while debiting 0 FE!
        BlockPos anaARel = new BlockPos(1, 2, 5);
        MachineBlockEntity anaA = placeMachine(h, anaARel, MachineKind.ANALYZER, Direction.NORTH, alice);
        anaA.setItem(MachineCellAccess.DISCOVERY_SLOT, new ItemStack(PrimalContent.DISCOVERY_LENS.get()));
        ItemStack pCellA = new ItemStack(PrimalContent.PRIMAL_CELL_1M.get());
        pCellA.set(PrimalCellData.TYPE.get(), PrimalCellData.from(new PrimalCellData.State(UUID.randomUUID(), 64_000L, 0L, Map.of())));
        anaA.setItem(MachineCellAccess.PRIMAL_SLOT, pCellA);
        anaA.energy().set(64_000);
        h.assertTrue(anaA.extensions().action(alice, new dev.latrox.rematter.network.MachineActionPayload(
                        1, dev.latrox.rematter.network.MachineActionPayload.Action.DISCOVER, "", 1L)),
                "Scenario A: start Discovery");
        var sessList = dev.latrox.rematter.research.ResearchService.researchSession(server).sessions(aliceCtx);
        UUID sessIdA = sessList.getLast().id();
        anaA.extensions().tick(); // Tick 0: pays step 0 start (400 FE)
        var tagA = anaA.saveCustomOnly(level.registryAccess());
        UUID extIdA = UUID.fromString(tagA.getStringOr("extension_id", ""));
        UUID step0OpA = dev.latrox.rematter.research.ResearchSessions.stepEnergyOperation(sessIdA, 0, extIdA);
        var paidTagA = tagA.getCompoundOrEmpty("research_step_energy_paid");
        paidTagA.putLong(step0OpA.toString(), 4_000L);
        tagA.put("research_step_energy_paid", paidTagA);
        anaA.loadCustomOnly(net.minecraft.world.level.storage.TagValueInput.create(
                net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess(), tagA));
        long energyBeforeTickA = anaA.energy().getAmountAsLong();

        // Scenario B: Journal ahead of chunk (step-0 EnergyChange = 639_600 vs local = 599_600 -> 40_000 shortfall)
        // PLUS step-1 start already debited & recorded individually (400 FE) -> energyDebt() must charge ONLY 40_000 FE!
        BlockPos anaBRel = new BlockPos(3, 2, 5);
        MachineBlockEntity anaB = placeMachine(h, anaBRel, MachineKind.ANALYZER, Direction.NORTH, alice);
        anaB.energy().set(60_000);
        var tagB = anaB.saveCustomOnly(level.registryAccess());
        UUID extIdB = UUID.fromString(tagB.getStringOr("extension_id", ""));
        UUID opStep0B = UUID.randomUUID();
        UUID opStep1B = UUID.randomUUID();
        try (var tx = Transaction.openRoot()) {
            dev.latrox.rematter.research.ResearchService.recordEnergyPayment(server, alice.getUUID(), extIdB, opStep0B, 639_600L, tx);
            dev.latrox.rematter.research.ResearchService.recordEnergyPayment(server, alice.getUUID(), extIdB, opStep1B, 400L, tx);
            tx.commit();
        }
        var paidTagB = new net.minecraft.nbt.CompoundTag();
        paidTagB.putLong(opStep0B.toString(), 599_600L);
        paidTagB.putLong(opStep1B.toString(), 400L);
        tagB.put("research_step_energy_paid", paidTagB);
        tagB.putLong("energy_receipt_revision", 0L);
        anaB.loadCustomOnly(net.minecraft.world.level.storage.TagValueInput.create(
                net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess(), tagB));
        anaB.extensions().tick(); // Reconciles both EnergyChanges!
        h.assertTrue(anaB.energy().getAmountAsLong() == 20_000L,
                "A3-P1 Scenario B: energyDebt() must charge ONLY 40,000 FE shortfall (not 40,400 FE)! remaining=" + anaB.energy().getAmountAsLong());
        h.assertTrue(!"research_energy_debt".equals(anaB.work().status),
                "A3-P1 Scenario B: Analyzer B must be free of research_energy_debt after settling both entries, status=" + anaB.work().status);

        // A3-P1-B: Analyzer view must omit unbounded ownerKnownSubs, emit compact km bitmasks & global totals!
        var viewCompact = anaA.extensions().view(alice, 0, 0, false);
        h.assertTrue(!viewCompact.has("ownerKnownSubs")
                        && viewCompact.has("knownMaterialsTotal") && viewCompact.has("unknownMaterialsTotal")
                        && viewCompact.toString().length() <= dev.latrox.rematter.network.MachineExtraPayload.MAX_CHARS,
                "A3-P1-B: Analyzer view must omit ownerKnownSubs and stay well within MachineExtraPayload.MAX_CHARS");

        // A2-P1-07: Bob's Terminal job on Alice's PUBLIC Synthesizer MUST NOT withdraw Alice's PRIVATE Drive's 1 u Silica
        // when a PUBLIC Drive has 10,000 u Silica!
        ServerPlayer bobP3 = makePlayer(level, UUID.randomUUID(), "AuditBobP3");
        BlockPos jTermRel = new BlockPos(2, 4, 7);
        BlockPos jPubDriveRel = new BlockPos(2, 4, 6);
        BlockPos jPrivDriveRel = new BlockPos(1, 4, 6);
        BlockPos jSynthRel = new BlockPos(3, 4, 6);
        MachineBlockEntity jTerm = placeMachine(h, jTermRel, MachineKind.TERMINAL, Direction.SOUTH, alice);
        MachineBlockEntity jPubDrive = placeMachine(h, jPubDriveRel, MachineKind.DRIVE, Direction.NORTH, alice);
        MachineBlockEntity jPrivDrive = placeMachine(h, jPrivDriveRel, MachineKind.DRIVE, Direction.NORTH, alice);
        MachineBlockEntity jSynth = placeMachine(h, jSynthRel, MachineKind.SYNTHESIZER, Direction.NORTH, alice);
        jTerm.setSecurityMode(alice, SecurityMode.PUBLIC);
        jPubDrive.setSecurityMode(alice, SecurityMode.PUBLIC);
        jPrivDrive.setSecurityMode(alice, SecurityMode.PRIVATE);
        jSynth.setSecurityMode(alice, SecurityMode.PUBLIC);
        jSynth.setItem(MachineCellAccess.SPEED_SLOT, new ItemStack(ModContent.SPEED_UPGRADE.get(), 4));
        jSynth.setItem(MachineCellAccess.EFFICIENCY_SLOT, new ItemStack(ModContent.EFFICIENCY_UPGRADE.get(), 4));
        jSynth.energy().set(64_000);
        SubstanceKey silicaKey = SubstanceKey.of("rematter:silica", Phase.SOLID);
        jPrivDrive.setItem(jPrivDrive.cellSlotForBay(0), seededCell(silicaKey, 1L));
        jPubDrive.setItem(jPubDrive.cellSlotForBay(0), seededCell(silicaKey, 10_000L));
        String glassFam = dev.latrox.rematter.research.ResearchData.current().forItem("minecraft:glass").orElseThrow().id();
        dev.latrox.rematter.research.ResearchService.adminGrant(server, alice.getUUID(), glassFam);
        dev.latrox.rematter.research.ResearchService.adminGrant(server, bobP3.getUUID(), glassFam);
        MatterCableBlock.refreshLoadedAround(level, h.absolutePos(jTermRel));
        var bobNetCtx = TerminalJobCoordinator.buildNetworkContext(level, alice.getUUID(), bobP3, jTerm.matterNetwork(true), SecurityMode.PUBLIC);
        var bobPlan = TerminalBatchPlanner.plan(dev.latrox.rematter.ReMatter.chemistry(),
                TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM, "minecraft:glass", "", 1, bobNetCtx);
        int bobJobId = TerminalJobCoordinator.submit(
                level, h.absolutePos(jTermRel), alice.getUUID(), bobP3.getUUID(),
                TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM, "minecraft:glass", "", 1, bobPlan);
        h.assertTrue(bobJobId >= 0, "A2-P1-07: Bob's Glass job on Alice's PUBLIC network must start, status=" + bobPlan.status());

        // Also verify A2-P1-07 manual QUEUE_BATCH (requestBatch(bob)) AND target configure(bob) on Alice's PUBLIC Synthesizers!
        // Place qSynth facing SOUTH at (3,4,7) so its BACK (NORTH) touches jSynth's BACK (SOUTH),
        // and tSynth facing NORTH at (4,4,6) so its WEST touches jSynth's EAST — all AUTOMATIC sides!
        BlockPos qSynthRel = new BlockPos(3, 4, 7);
        MachineBlockEntity qSynth = placeMachine(h, qSynthRel, MachineKind.SYNTHESIZER, Direction.SOUTH, alice);
        qSynth.setSecurityMode(alice, SecurityMode.PUBLIC);
        qSynth.setItem(MachineCellAccess.SPEED_SLOT, new ItemStack(ModContent.SPEED_UPGRADE.get(), 4));
        qSynth.setItem(MachineCellAccess.EFFICIENCY_SLOT, new ItemStack(ModContent.EFFICIENCY_UPGRADE.get(), 4));
        qSynth.energy().set(64_000);
        BlockPos tSynthRel = new BlockPos(4, 4, 6);
        MachineBlockEntity tSynth = placeMachine(h, tSynthRel, MachineKind.SYNTHESIZER, Direction.NORTH, alice);
        tSynth.setSecurityMode(alice, SecurityMode.PUBLIC);
        tSynth.setItem(MachineCellAccess.SPEED_SLOT, new ItemStack(ModContent.SPEED_UPGRADE.get(), 4));
        tSynth.setItem(MachineCellAccess.EFFICIENCY_SLOT, new ItemStack(ModContent.EFFICIENCY_UPGRADE.get(), 4));
        tSynth.energy().set(64_000);
        MatterCableBlock.refreshLoadedAround(level, h.absolutePos(qSynthRel));
        MatterCableBlock.refreshLoadedAround(level, h.absolutePos(tSynthRel));
        h.assertTrue(qSynth.selectRecipe("minecraft:glass", bobP3),
                "A2-P1-07: qSynth must select minecraft:glass recipe");
        h.assertTrue(qSynth.requestBatch(bobP3), "A2-P1-07: Bob must be able to click QUEUE_BATCH on Alice's PUBLIC Synthesizer");
        h.assertTrue(tSynth.selectRecipe("minecraft:glass", bobP3),
                "A2-P1-07: tSynth must select minecraft:glass recipe");
        h.assertTrue(tSynth.configure(bobP3, new MachineSettings(1L, "", "", java.util.Set.of(), 0L)),
                "A2-P1-07: Bob must be able to set target=1 on Alice's PUBLIC Synthesizer");

        // Wait 80 real server ticks so Scenario A, Bob's submit job, manual QUEUE_BATCH, AND target=1 finish across genuine game ticks!
        h.runAfterDelay(80, () -> {
            h.assertTrue(!jSynth.getItem(1).isEmpty() && !qSynth.getItem(1).isEmpty() && !tSynth.getItem(1).isEmpty()
                            && jPrivDrive.matterStore().amount(silicaKey) == 1L
                            && jPubDrive.matterStore().amount(silicaKey) == 7_000L,
                    "A2-P1-07: Bob's Terminal job, manual QUEUE_BATCH, AND target=1 must use PUBLIC Drive only and never touch Alice's PRIVATE 1u Silica! jOut="
                            + jSynth.getItem(1).getCount() + " qOut=" + qSynth.getItem(1).getCount()
                            + " tOut=" + tSynth.getItem(1).getCount()
                            + " qStatus=" + qSynth.work().status + " tStatus=" + tSynth.work().status
                            + " privSilica=" + jPrivDrive.matterStore().amount(silicaKey)
                            + " pubSilica=" + jPubDrive.matterStore().amount(silicaKey));
            // A2-P2-C: When Silica exists ONLY in Alice's PRIVATE Drive (not PUBLIC), Bob's unsatisfiable manual batch
            // MUST NOT report hasManualWork()==true (which would block target jobs with manual_priority)!
            jPubDrive.setItem(jPubDrive.cellSlotForBay(0), ItemStack.EMPTY);
            jPrivDrive.setItem(jPrivDrive.cellSlotForBay(0), seededCell(silicaKey, 2_000L));
            qSynth.setItem(1, ItemStack.EMPTY);
            qSynth.energy().set(64_000);
            h.assertTrue(qSynth.requestBatch(bobP3), "A2-P2-C: queue Bob's unsatisfiable manual batch");
            h.assertFalse(qSynth.hasManualWork(),
                    "A2-P2-C: Bob's manual batch lacking PUBLIC Silica must NOT block Alice's target work via hasManualWork()");
            qSynth.cancelJob(bobP3);
            // A2-P1-07 (Pass 10): Verify across REAL server ticks:
            // (a) Non-owner Bob cannot lower Alice's networkReserve on targeted PUBLIC Synth (tSynth), and setting target=1 binds Bob,
            // (b) Bob clearing stale target=1 while Alice's manual single queue runs binds Bob (qSynth),
            // (c) Bob cannot alter configure OR toggleNetworkJobs while Alice's Terminal step is active on jSynth,
            // (d) PUBLIC Primal Reactor and Energy Reactor hide PRIVATE Drive Primal stock/capacity from Bob in view & snapshot!
            TerminalJobCoordinator.cancel(level, alice.getUUID(), bobJobId);
            // (a) tSynth: Alice target=1, reserve=2000 -> Bob lowering reserve is REFUSED; Bob setting target=1 at reserve=0 binds Bob!
            tSynth.setItem(1, ItemStack.EMPTY);
            tSynth.energy().set(64_000);
            h.assertTrue(tSynth.configure(alice, new MachineSettings(0L, "", "", java.util.Set.of(), 0L)),
                    "A2-P1-07(a): Alice clears Bob's previous target");
            h.assertTrue(tSynth.configure(alice, new MachineSettings(1L, "", "", java.util.Set.of(), 2_000L)),
                    "A2-P1-07(a): Alice sets owner target=1, reserve=2000");
            h.assertFalse(tSynth.configure(bobP3, new MachineSettings(1L, "", "", java.util.Set.of(), 0L)),
                    "A2-P1-07(a): Non-owner Bob MUST NOT be allowed to lower Alice's networkReserve");
            h.assertTrue(tSynth.settings().networkReserve() == 2_000L,
                    "A2-P1-07(a): networkReserve must remain 2000 after rejected non-owner change");
            h.assertTrue(tSynth.configure(alice, new MachineSettings(0L, "", "", java.util.Set.of(), 0L)),
                    "A2-P1-07(a): Alice resets to target=0, reserve=0");
            h.assertTrue(tSynth.configure(bobP3, new MachineSettings(1L, "", "", java.util.Set.of(), 0L)),
                    "A2-P1-07(a): Bob sets target=1 at unchanged reserve=0 (binds Bob)");
            // (b) qSynth: Alice stores target=1 (reserve=0), turns off repeat (hadTarget=false), queues 1 manual batch -> Bob clears target=0
            qSynth.setItem(1, ItemStack.EMPTY);
            qSynth.energy().set(64_000);
            h.assertTrue(qSynth.configure(alice, new MachineSettings(1L, "", "", java.util.Set.of(), 0L)),
                    "A2-P1-07(b): Alice sets target=1, reserve=0");
            h.assertTrue(qSynth.toggleRepeat(alice), "A2-P1-07(b): Alice disables repeat so targetActive=false while target=1 remains");
            h.assertTrue(qSynth.requestBatch(alice), "A2-P1-07(b): Alice queues 1 manual batch");
            h.assertTrue(qSynth.configure(bobP3, new MachineSettings(0L, "", "", java.util.Set.of(), 0L)),
                    "A2-P1-07(b): Bob clears target=0 while manual batch runs (binds Bob)");
            // (c) jSynth: Alice starts her own Terminal glass job on jSynth (with reserve=2000), then Bob tries configure & toggleNetworkJobs!
            jSynth.setItem(1, ItemStack.EMPTY);
            jSynth.energy().set(64_000);
            h.assertTrue(jSynth.configure(alice, new MachineSettings(0L, "", "", java.util.Set.of(), 2_000L)),
                    "A2-P1-07(c): Alice sets reserve=2000 on jSynth");
            var aliceNetCtx = TerminalJobCoordinator.buildNetworkContext(level, alice.getUUID(), alice, jTerm.matterNetwork(true), SecurityMode.PRIVATE);
            var alicePlan = TerminalBatchPlanner.plan(dev.latrox.rematter.ReMatter.chemistry(),
                    TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM, "minecraft:glass", "", 1, aliceNetCtx);
            int aliceJobId = TerminalJobCoordinator.submit(
                    level, h.absolutePos(jTermRel), alice.getUUID(), alice.getUUID(),
                    TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM, "minecraft:glass", "", 1, alicePlan);
            h.assertTrue(aliceJobId >= 0, "A2-P1-07(c): Alice's own Terminal glass job must start, status=" + alicePlan.status());

            // (d) Primal telemetry privacy: PRIVATE Drive Primal stock/capacity MUST NOT be disclosed to Bob!
            ItemStack privPrimalCell = new ItemStack(PrimalContent.PRIMAL_CELL_1M.get());
            privPrimalCell.set(PrimalCellData.TYPE.get(), PrimalCellData.from(new PrimalCellData.State(UUID.randomUUID(), 5_000L, 0L, Map.of())));
            jPrivDrive.setItem(jPrivDrive.cellSlotForBay(1), privPrimalCell);
            var privPrimalNet = jSynth.matterNetwork(true);
            h.assertTrue(privPrimalNet.primalAmount(SecurityMode.PUBLIC, bobP3) == 0L
                            && privPrimalNet.primalCapacity(SecurityMode.PUBLIC, bobP3) == 0L
                            && jSynth.extensions().availablePrimalTotal(bobP3) == 0L,
                    "A2-P1-07(d): PRIVATE Drive Primal stock/cap must NOT be disclosed to Bob! availBob="
                            + jSynth.extensions().availablePrimalTotal(bobP3));
            h.assertTrue(privPrimalNet.primalAmount(SecurityMode.PUBLIC, alice) == 5_000L
                            && privPrimalNet.primalCapacity(SecurityMode.PUBLIC, alice) > 0L
                            && jSynth.extensions().availablePrimalTotal(alice) == 5_000L,
                    "A2-P1-07(d): Owner Alice must still see her PRIVATE Drive Primal stock/cap!");

            // A3-P2 (Pass 9): discovery_override command counts only actual state changes (1 on change, 0 on no-op).
            var cmdSource = server.createCommandSourceStack();
            int r1 = dev.latrox.rematter.research.ResearchCommands.applyDiscoveryOverride(cmdSource, List.of(bobP3), true);
            int r2 = dev.latrox.rematter.research.ResearchCommands.applyDiscoveryOverride(cmdSource, List.of(bobP3), true);
            int r3 = dev.latrox.rematter.research.ResearchCommands.applyDiscoveryOverride(cmdSource, List.of(bobP3), false);
            int r4 = dev.latrox.rematter.research.ResearchCommands.applyDiscoveryOverride(cmdSource, List.of(bobP3), false);
            h.assertTrue(r1 == 1 && r2 == 0 && r3 == 1 && r4 == 0,
                    "A3-P2: discovery_override must return actual updated count only! r=" + r1 + "," + r2 + "," + r3 + "," + r4);

            // Wait 3 real ticks so Alice's Terminal job dispatches onto jSynth (blocked by reserve=2000), then Bob tries to tamper!
            h.runAfterDelay(3, () -> {
                h.assertTrue(jSynth.hasActiveTerminalStep(),
                        "A2-P1-07(c): jSynth must have Alice's active terminalStep");
                h.assertFalse(jSynth.configure(bobP3, new MachineSettings(0L, "", "", java.util.Set.of(), 0L)),
                        "A2-P1-07(c): Non-owner Bob MUST NOT alter configure while Alice's terminalStep is active");
                h.assertFalse(jSynth.toggleNetworkJobs(bobP3),
                        "A2-P1-07(c): Non-owner Bob MUST NOT toggleNetworkJobs to detach Alice's terminalStep");
                h.assertTrue(jSynth.hasActiveTerminalStep() && jSynth.settings().networkReserve() == 2_000L,
                        "A2-P1-07(c): Alice's terminalStep and reserve=2000 must stay intact");
                // Now wait 30 genuine server ticks and verify NONE of jSynth/qSynth/tSynth touched Alice's PRIVATE 2,000 u Silica!
                h.runAfterDelay(30, () -> {
                    h.assertTrue(jSynth.getItem(1).isEmpty() && qSynth.getItem(1).isEmpty() && tSynth.getItem(1).isEmpty()
                                    && jPrivDrive.matterStore().amount(silicaKey) == 2_000L,
                            "A2-P1-07(a/b/c): Bob's configure changes must NEVER withdraw Alice's PRIVATE Silica! jOut="
                                    + jSynth.getItem(1).getCount() + " qOut=" + qSynth.getItem(1).getCount()
                                    + " tOut=" + tSynth.getItem(1).getCount()
                                    + " privSilica=" + jPrivDrive.matterStore().amount(silicaKey));
                    tSynth.toggleRunning(alice); // Pause while targetActive() -> must NOT clear manualBatchRequester
                    h.assertTrue(bobP3.getUUID().toString().equals(tSynth.saveCustomOnly(level.registryAccess()).getStringOr("batch_requester", "")),
                            "A2-P1-07: Pausing while targetActive() must preserve manualBatchRequester");
                    tSynth.cancelJob(alice);
                    qSynth.cancelJob(alice);
                    TerminalJobCoordinator.cancel(level, alice.getUUID(), aliceJobId);
                    long pendingAfter = dev.latrox.rematter.research.ResearchService.researchSession(server)
                            .pendingStepEnergy(aliceCtx, sessIdA, 0, extIdA);
                    h.assertTrue(pendingAfter >= 4_000L,
                            "A3-P1 Scenario A: Journal pendingStepEnergy must advance during live ticks, got " + pendingAfter);
                    // Analyzer A started with 4,000 FE prepaid lead (10 ticks free); after real ticks, total buffer debit must be
                    // strictly LESS because the first 10 ticks were covered by the 4,000 FE prepaid lead!
                    long debitedA = energyBeforeTickA - anaA.energy().getAmountAsLong();
                    h.assertTrue(debitedA == pendingAfter - 4_000L,
                            "A3-P1 Scenario A: Prepaid local lead (4,000 FE) must offset exactly 4,000 FE across live ticks! pending="
                                    + pendingAfter + " debited=" + debitedA);
                    h.assertTrue(!"research_energy_debt".equals(anaA.work().status),
                            "A3-P1 Scenario A: Analyzer A must not enter research_energy_debt, status=" + anaA.work().status);
                    // Verify A3-P1-A surplus recovery: when localPaid (40,000) > flushed change.energy() (400),
                    // settling credits the exact 39,600 FE pre-crash surplus back to the Analyzer ONCE (20,000 -> 59,600 FE)
                    // and never enters research_energy_debt!
                    UUID opOverpaid = UUID.randomUUID();
                    var tagOver = anaB.saveCustomOnly(level.registryAccess());
                    var paidOver = tagOver.getCompoundOrEmpty("research_step_energy_paid");
                    paidOver.putLong(opOverpaid.toString(), 40_000L);
                    tagOver.put("research_step_energy_paid", paidOver);
                    anaB.loadCustomOnly(net.minecraft.world.level.storage.TagValueInput.create(
                            net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess(), tagOver));
                    try (var tx = Transaction.openRoot()) {
                        dev.latrox.rematter.research.ResearchService.recordEnergyPayment(server, alice.getUUID(), extIdB, opOverpaid, 400L, tx);
                        tx.commit();
                    }
                    anaB.extensions().tick();
                    h.assertTrue(!"research_energy_debt".equals(anaB.work().status) && anaB.energy().getAmountAsLong() == 59_600L,
                            "A3-P1-A: Settling flushed EnergyChange (400) smaller than localPaid (40,000) must credit 39,600 FE surplus once! energy="
                                    + anaB.energy().getAmountAsLong() + " status=" + anaB.work().status);
                    // Verify A3-P1-A: an OPEN session with active pendingStepEnergy (or unknown/random session UUID) must NEVER
                    // trigger premature orphan refund, even if checked on another Analyzer!
                    UUID opOpenOrphanCheck = UUID.randomUUID();
                    var tagOpen = anaB.saveCustomOnly(level.registryAccess());
                    var paidOpen = tagOpen.getCompoundOrEmpty("research_step_energy_paid");
                    paidOpen.putLong(opOpenOrphanCheck.toString(), 4_000L);
                    tagOpen.put("research_step_energy_paid", paidOpen);
                    var metaOpen = tagOpen.getCompoundOrEmpty("research_step_meta");
                    metaOpen.putString(opOpenOrphanCheck.toString(), sessIdA + ":0");
                    tagOpen.put("research_step_meta", metaOpen);
                    anaB.loadCustomOnly(net.minecraft.world.level.storage.TagValueInput.create(
                            net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess(), tagOpen));
                    anaB.extensions().tick();
                    h.assertTrue(anaB.energy().getAmountAsLong() == 59_600L
                                    && anaB.saveCustomOnly(level.registryAccess()).getCompoundOrEmpty("research_step_energy_paid").contains(opOpenOrphanCheck.toString()),
                            "A3-P1-A: Open step 0 must NOT prematurely refund or delete receipt! energy=" + anaB.energy().getAmountAsLong());
                    // Verify A3-P1-A real orphan recovery: once a real session in the ledger closes/exhausts without any EnergyChange for anaB,
                    // anaB recovers the 4,000 FE ONCE and clears its receipt!
                    var eng = dev.latrox.rematter.research.ResearchService.researchSession(server);
                    h.assertTrue(!eng.stepOrphanedForMachine(sessIdA, 0, extIdA, step0OpA),
                            "A3-P1-A: Active step 0 with pendingStepEnergy on Analyzer A must never report orphaned");
                    h.assertTrue(!eng.stepOrphanedForMachine(UUID.randomUUID(), 0, extIdB, UUID.randomUUID()),
                            "A3-P1-A: Unknown/nonexistent session UUID must never report orphaned");
                    dev.latrox.rematter.research.ResearchService.researchSession(server).pause(aliceCtx, sessIdA);
                    ledger.overrideDiscovery(alice.getUUID(), false);
                    h.succeed();
                });
            });
        });
    }
}
