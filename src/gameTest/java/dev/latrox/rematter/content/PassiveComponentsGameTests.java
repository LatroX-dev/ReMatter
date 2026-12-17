package dev.latrox.rematter.content;

import com.mojang.serialization.Codec;
import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.generation.CrystalFuelData;
import dev.latrox.rematter.content.preparation.AssayPlan;
import dev.latrox.rematter.content.preparation.PreparationInput;
import dev.latrox.rematter.content.preparation.PreparationInventoryPlan;
import dev.latrox.rematter.content.preparation.PreparationRecipes;
import dev.latrox.rematter.network.CatalogWireCodec;
import dev.latrox.rematter.network.ClientChemistry;
import dev.latrox.rematter.network.RouteJobPayload;
import dev.latrox.rematter.primal.PrimalCells;
import dev.latrox.rematter.primal.PrimalContent;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Rotation;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.registries.RegisterEvent;
import net.neoforged.neoforge.transfer.transaction.Transaction;

/**
 * Live server GameTests for ReMatter passive metadata DataComponent allowlist:
 * Quality Food, Aquaculture, Starcatcher, Productive Farming passive tags in Decomposer (1x and N>1 batches),
 * Analyzer, Preparator, Sinter Furnace, Assay, Route Finder feeding, ToolSalvage (with damage & empty devices),
 * Discovery Lens client-synced plan, and strict rejection of removed defaults, enchantments, and stateful tags.
 */
@EventBusSubscriber(modid = "rematter")
public final class PassiveComponentsGameTests {
    private static final Map<String, Consumer<GameTestHelper>> TESTS = Map.ofEntries(
            Map.entry("component_recovery_preserves_container_contents", PassiveComponentsGameTests::containerRecovery),
            Map.entry("passive_components_decomposer_yield_damage_and_rejections", PassiveComponentsGameTests::decomposerYieldDamageAndRejections),
            Map.entry("passive_components_analyzer_preparator_sinter_and_assay", PassiveComponentsGameTests::analyzerPreparatorSinterAndAssay),
            Map.entry("passive_components_route_feeding_and_client_sync", PassiveComponentsGameTests::routeFeedingAndClientSync),
            Map.entry("passive_components_audit_regressions", PassiveComponentsGameTests::auditRegressions));

    private static final DataComponentType<Integer> QUALITY_FOOD_QUALITY = DataComponentType.<Integer>builder()
            .persistent(Codec.INT).networkSynchronized(ByteBufCodecs.VAR_INT).build();
    private static final DataComponentType<Integer> AQUA_FISH_WEIGHT = DataComponentType.<Integer>builder()
            .persistent(Codec.INT).networkSynchronized(ByteBufCodecs.VAR_INT).build();
    private static final DataComponentType<Integer> AQUA_ROD_INVENTORY = DataComponentType.<Integer>builder()
            .persistent(Codec.INT).networkSynchronized(ByteBufCodecs.VAR_INT).build();
    private static final DataComponentType<Integer> STARCATCHER_FISH_INFO = DataComponentType.<Integer>builder()
            .persistent(Codec.INT).networkSynchronized(ByteBufCodecs.VAR_INT).build();
    private static final DataComponentType<Integer> STARCATCHER_BUCKETED = DataComponentType.<Integer>builder()
            .persistent(Codec.INT).networkSynchronized(ByteBufCodecs.VAR_INT).build();
    private static final DataComponentType<Integer> PF_GROWTH = DataComponentType.<Integer>builder()
            .persistent(Codec.INT).networkSynchronized(ByteBufCodecs.VAR_INT).build();
    private static final DataComponentType<Integer> PF_CHARGES = DataComponentType.<Integer>builder()
            .persistent(Codec.INT).networkSynchronized(ByteBufCodecs.VAR_INT).build();
    private static final DataComponentType<Integer> UNREGISTERED_COMPONENT = DataComponentType.<Integer>builder()
            .persistent(Codec.INT).networkSynchronized(ByteBufCodecs.VAR_INT).build();

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath("rematter_tests", path);
    }

    @SubscribeEvent
    public static void functions(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> TESTS.forEach((name, test) -> helper.register(id(name), test)));
        event.register(Registries.DATA_COMPONENT_TYPE, helper -> {
            helper.register(Identifier.fromNamespaceAndPath("quality_food", "quality"), QUALITY_FOOD_QUALITY);
            helper.register(Identifier.fromNamespaceAndPath("aquaculture", "fish_weight"), AQUA_FISH_WEIGHT);
            helper.register(Identifier.fromNamespaceAndPath("aquaculture", "rod_inventory"), AQUA_ROD_INVENTORY);
            helper.register(Identifier.fromNamespaceAndPath("starcatcher", "caught_fish_info"), STARCATCHER_FISH_INFO);
            helper.register(Identifier.fromNamespaceAndPath("starcatcher", "bucketed_fish"), STARCATCHER_BUCKETED);
            helper.register(Identifier.fromNamespaceAndPath("productivefarming", "growth"), PF_GROWTH);
            helper.register(Identifier.fromNamespaceAndPath("productivefarming", "charges"), PF_CHARGES);
        });
    }

    @SubscribeEvent
    public static void tests(RegisterGameTestsEvent event) {
        var env = event.registerEnvironment(id("passive_components_environment"));
        TESTS.forEach((name, test) -> event.registerTest(id(name), new FunctionGameTestInstance(
                ResourceKey.create(Registries.TEST_FUNCTION, id(name)),
                new TestData<>(env, id("empty"), 120, 0, true, Rotation.NONE, false, 1, 1, true, 2))));
    }

    private static MachineBlockEntity placeMachine(GameTestHelper h, BlockPos rel, MachineKind kind, net.minecraft.world.entity.player.Player owner) {
        h.setBlock(rel, ModContent.MACHINES.get(kind).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.NORTH));
        var be = h.getBlockEntity(rel, MachineBlockEntity.class);
        be.placedBy(owner, ItemStack.EMPTY);
        return be;
    }

    private static void fillEnergy(MachineBlockEntity machine, int amount) {
        machine.energy().set(Math.min(amount, machine.energyCapacity()));
    }

    private static void advanceTick(GameTestHelper h, MachineBlockEntity... machines) {
        var level = h.getLevel();
        ((net.minecraft.world.level.storage.ServerLevelData) level.getLevelData())
                .setGameTime(Math.incrementExact(level.getGameTime()));
        for (var m : machines) {
            fillEnergy(m, m.energyCapacity());
            m.serverTick();
        }
    }

    private static void containerRecovery(GameTestHelper h) {
        var reg = ReMatter.chemistry();
        for (var item : List.of(Items.SHULKER_BOX, Items.BLUE_SHULKER_BOX, Items.COPPER_CHEST, Items.DISPENSER)) {
            var stack = new ItemStack(item);
            h.assertTrue(ToolSalvage.plan(reg, stack).isPresent(), "Missing empty container profile for " + item);
            var contents = ItemContainerContents.fromItems(List.of(new ItemStack(Items.DIAMOND, 3)));
            stack.set(DataComponents.CONTAINER, contents);
            h.assertTrue(ToolSalvage.plan(reg, stack).isEmpty(), "Salvaged a filled " + item);
            h.assertTrue(stack.get(DataComponents.CONTAINER) == contents, "Mutated contents of " + item);
        }
        for (var item : List.of(Items.BUNDLE, Items.BLUE_BUNDLE)) {
            var stack = new ItemStack(item);
            h.assertTrue(ToolSalvage.plan(reg, stack).isPresent(), "Missing empty bundle profile for " + item);
            var contents = new BundleContents(List.of(new ItemStackTemplate(Items.DIAMOND, 3)));
            stack.set(DataComponents.BUNDLE_CONTENTS, contents);
            h.assertTrue(ToolSalvage.plan(reg, stack).isEmpty(), "Salvaged a filled " + item);
            h.assertTrue(stack.get(DataComponents.BUNDLE_CONTENTS) == contents, "Mutated contents of " + item);
        }
        h.succeed();
    }

    private static void decomposerYieldDamageAndRejections(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        dev.latrox.rematter.research.ResearchService.ledger(level.getServer())
                .visit(owner.getUUID(), level.dimension().identifier().toString());
        ChemistryRegistry reg = ReMatter.chemistry();

        // 1. Place Drive (with cell in bay 0) + Decomposer connected directly
        var drive = placeMachine(h, new BlockPos(1, 2, 1), MachineKind.DRIVE, owner);
        drive.setItem(drive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
        var decomposer = placeMachine(h, new BlockPos(2, 2, 1), MachineKind.DECOMPOSER, owner);
        if (!decomposer.running()) decomposer.toggleRunning();
        MatterCableBlock.refreshLoadedAround(level, h.absolutePos(new BlockPos(1, 2, 1)));
        decomposer.setItem(MachineCellAccess.SPEED_SLOT, new ItemStack(ModContent.SPEED_UPGRADE.get(), 4));
        fillEnergy(decomposer, decomposer.energyCapacity());

        // 2. Single-item quality food (minecraft:apple, quality_food:quality = 3) -> exact 1:1 base matter
        var appleProfile = reg.profile("minecraft:apple").orElseThrow();
        ItemStack qualityApple = new ItemStack(Items.APPLE, 1);
        qualityApple.set(QUALITY_FOOD_QUALITY, 3);
        h.assertTrue(ToolSalvage.hasOnlyAllowedDamage(reg, qualityApple), "Quality apple should pass ToolSalvage");
        var applePlan = ToolSalvage.plan(reg, qualityApple).orElseThrow();
        h.assertTrue(!applePlan.damaged(), "Quality apple must not be treated as damaged");
        h.assertTrue(applePlan.matter().equals(appleProfile.matter()), "Quality apple must yield exact 1:1 base matter");
        h.assertTrue(decomposer.canPlaceItem(0, qualityApple), "Decomposer must accept quality apple");

        decomposer.setItem(0, qualityApple.copy());
        for (int t = 0; t < 120 && !decomposer.getItem(0).isEmpty(); t++) {
            advanceTick(h, drive, decomposer);
        }
        h.assertTrue(decomposer.getItem(0).isEmpty(),
                "Quality apple should have been decomposed, status=" + decomposer.work().status);
        var driveStore = drive.matterStore();
        h.assertTrue(driveStore != null && driveStore.contents().equals(appleProfile.matter()),
                "Decomposer must store exact 1:1 base matter for quality apple, got: "
                        + (driveStore == null ? "null" : driveStore.contents()));

        // 3. Multi-item batch (minecraft:snowball, itemCount = 4) with passive component -> full 1:1 batch yield
        var snowProfile = reg.profile("minecraft:snowball").orElseThrow();
        h.assertTrue(snowProfile.itemCount() == 4, "Expected snowball batch count 4");
        ItemStack qualitySnow = new ItemStack(Items.SNOWBALL, 4);
        qualitySnow.set(PF_GROWTH, 10);
        qualitySnow.set(QUALITY_FOOD_QUALITY, 2);
        var snowPlan = ToolSalvage.plan(reg, qualitySnow).orElseThrow();
        h.assertTrue(!snowPlan.damaged() && snowPlan.matter().equals(snowProfile.matter()),
                "Multi-item batch with passive metadata must yield full 1:1 matter");
        h.assertTrue(decomposer.canPlaceItem(0, qualitySnow), "Decomposer must accept 4x passive-metadata snowballs");

        // Partial batch of 3 gives input_batch (not unsupported_components!)
        ItemStack partialSnow = qualitySnow.copyWithCount(3);
        decomposer.setItem(0, partialSnow);
        advanceTick(h, drive, decomposer);
        h.assertTrue("input_batch".equals(decomposer.work().status),
                "3/4 quality snowballs should report input_batch, got: " + decomposer.work().status);

        long waterBefore = driveStore.amount(SubstanceKey.of("rematter:water", Phase.SOLID));
        decomposer.setItem(0, qualitySnow.copy());
        for (int t = 0; t < 120 && !decomposer.getItem(0).isEmpty(); t++) {
            advanceTick(h, drive, decomposer);
        }
        h.assertTrue(decomposer.getItem(0).isEmpty(),
                "4x quality snowballs should have been decomposed, status=" + decomposer.work().status);
        long waterAfter = driveStore.amount(SubstanceKey.of("rematter:water", Phase.SOLID));
        h.assertTrue(waterAfter - waterBefore == snowProfile.matter().get(SubstanceKey.of("rematter:water", Phase.SOLID)),
                "4x quality snowballs must yield exact 1:1 solid water");

        // 4. Fish passive tags (aquaculture:fish_weight + starcatcher:caught_fish_info)
        ItemStack qualityCod = new ItemStack(Items.COD, 1);
        qualityCod.set(AQUA_FISH_WEIGHT, 42);
        qualityCod.set(STARCATCHER_FISH_INFO, 7);
        h.assertTrue(decomposer.canPlaceItem(0, qualityCod), "Decomposer must accept cod with aquaculture/starcatcher passive tags");

        // 5. Damaged damageable item + passive metadata -> exact durability-scaled yield; enchanted + passive -> REJECTED
        ItemStack damagedPick = new ItemStack(Items.IRON_PICKAXE, 1);
        damagedPick.setDamageValue(125); // half of 250
        damagedPick.set(QUALITY_FOOD_QUALITY, 2);
        var pickPlan = ToolSalvage.plan(reg, damagedPick).orElseThrow();
        h.assertTrue(pickPlan.damaged() && pickPlan.damage() == 125
                        && pickPlan.matter().equals(Map.of(SubstanceKey.of("rematter:iron", Phase.SOLID), 1_500L,
                                SubstanceKey.of("rematter:cellulose", Phase.SOLID), 100L)),
                "Damaged pickaxe + passive metadata must scale strictly by durability");
        h.assertTrue(decomposer.canPlaceItem(0, damagedPick), "Decomposer must accept unenchanted damaged pickaxe + passive tag");

        ItemStack enchantedApple = qualityApple.copy();
        var unbreaking = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.UNBREAKING);
        enchantedApple.enchant(unbreaking, 1);
        h.assertTrue(ToolSalvage.plan(reg, enchantedApple).isEmpty(), "Enchanted item + passive tag must be rejected");
        h.assertTrue(!decomposer.canPlaceItem(0, enchantedApple), "Decomposer must reject enchanted quality item");

        // 6. Removed default component (Optional.empty() in patch) -> STRICTLY REJECTED
        ItemStack removedDefault = new ItemStack(Items.APPLE, 1);
        removedDefault.applyComponentsAndValidate(DataComponentPatch.builder().remove(DataComponents.MAX_STACK_SIZE).build());
        h.assertTrue(!PassiveItemComponents.hasOnlyPassiveComponents(removedDefault, reg), "Removed default component must fail passive check");
        h.assertTrue(ToolSalvage.plan(reg, removedDefault).isEmpty(), "Removed default component must fail ToolSalvage");
        h.assertTrue(!decomposer.canPlaceItem(0, removedDefault), "Decomposer must reject removed default component");

        ItemStack removedDefaultWithQuality = new ItemStack(Items.APPLE, 1);
        removedDefaultWithQuality.applyComponentsAndValidate(DataComponentPatch.builder()
                .remove(DataComponents.FOOD)
                .set(QUALITY_FOOD_QUALITY, 3)
                .build());
        h.assertTrue(ToolSalvage.plan(reg, removedDefaultWithQuality).isEmpty(),
                "Removed default component combined with passive metadata must still be rejected");

        // 7. Forbidden/stateful mod & vanilla components -> STRICTLY REJECTED
        ItemStack rodWithInv = new ItemStack(Items.COD, 1);
        rodWithInv.set(AQUA_ROD_INVENTORY, 1);
        h.assertTrue(!decomposer.canPlaceItem(0, rodWithInv), "aquaculture:rod_inventory must be rejected");

        ItemStack bucketedFish = new ItemStack(Items.COD, 1);
        bucketedFish.set(STARCATCHER_BUCKETED, 1);
        h.assertTrue(!decomposer.canPlaceItem(0, bucketedFish), "starcatcher:bucketed_fish must be rejected");

        ItemStack chargedCrop = new ItemStack(Items.WHEAT, 1);
        chargedCrop.set(PF_CHARGES, 5);
        h.assertTrue(!decomposer.canPlaceItem(0, chargedCrop), "productivefarming:charges must be rejected");

        ItemStack customDataApple = qualityApple.copy();
        CompoundTag tag = new CompoundTag();
        tag.putString("extra", "nope");
        customDataApple.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        h.assertTrue(!decomposer.canPlaceItem(0, customDataApple), "minecraft:custom_data must be rejected even with quality tag");

        ItemStack namedApple = qualityApple.copy();
        namedApple.set(DataComponents.CUSTOM_NAME, Component.literal("Special"));
        h.assertTrue(!decomposer.canPlaceItem(0, namedApple), "minecraft:custom_name must be rejected");

        ItemStack unregistered = new ItemStack(Items.APPLE, 1);
        unregistered.set(UNREGISTERED_COMPONENT, 1);
        h.assertTrue(!PassiveItemComponents.hasOnlyPassiveComponents(unregistered, reg), "Unregistered DataComponentType must fail closed");

        // 8. Empty recoverable device + passive metadata -> accepted; CrystalFuelData & PrimalCells remain strictly plain
        ItemStack emptyWrench = new ItemStack(ModContent.MATTER_WRENCH.get());
        emptyWrench.set(WrenchMode.TYPE.get(), WrenchMode.PORTS);
        emptyWrench.set(QUALITY_FOOD_QUALITY, 1);
        h.assertTrue(ToolSalvage.plan(reg, emptyWrench).isPresent(), "Empty recoverable wrench + passive metadata should pass ToolSalvage");

        ItemStack crystalWithQuality = new ItemStack(ModContent.MATRIX_CRYSTAL.get());
        crystalWithQuality.set(QUALITY_FOOD_QUALITY, 1);
        h.assertTrue(CrystalFuelData.fuel(crystalWithQuality).isEmpty(), "CrystalFuelData must stay strictly component-free");

        ItemStack primalShardWithQuality = new ItemStack(PrimalContent.PRIMAL_SHARD.get());
        primalShardWithQuality.set(QUALITY_FOOD_QUALITY, 1);
        h.assertTrue(PrimalCells.sourceUnits(primalShardWithQuality) == 0, "PrimalCells.sourceUnits must stay strictly component-free");

        h.succeed();
    }

    private static void analyzerPreparatorSinterAndAssay(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        dev.latrox.rematter.research.ResearchService.ledger(level.getServer())
                .visit(owner.getUUID(), level.dimension().identifier().toString());
        ChemistryRegistry reg = ReMatter.chemistry();

        // 1. Matter Analyzer accepts quality_food:quality apple, completes analysis, preserves sample, and hits fast-path when known
        var analyzer = placeMachine(h, new BlockPos(1, 2, 1), MachineKind.ANALYZER, owner);
        analyzer.setItem(MachineCellAccess.SPEED_SLOT, new ItemStack(ModContent.SPEED_UPGRADE.get(), 4));
        ItemStack qualityApple = new ItemStack(Items.APPLE, 1);
        qualityApple.set(QUALITY_FOOD_QUALITY, 3);
        h.assertTrue(analyzer.canPlaceItem(0, qualityApple), "Analyzer must accept quality apple");

        ItemStack damagedPick = new ItemStack(Items.IRON_PICKAXE, 1);
        damagedPick.setDamageValue(10);
        damagedPick.set(QUALITY_FOOD_QUALITY, 1);
        h.assertTrue(!analyzer.canPlaceItem(0, damagedPick), "Analyzer must still reject damaged items");

        analyzer.setItem(0, qualityApple.copy());
        for (int t = 0; t < 200 && !"analyzed".equals(analyzer.work().status); t++) {
            fillEnergy(analyzer, analyzer.energyCapacity());
            analyzer.serverTick();
        }
        h.assertTrue("analyzed".equals(analyzer.work().status),
                "Analyzer should reach analyzed for quality apple, got: " + analyzer.work().status);
        h.assertTrue(ItemStack.isSameItemSameComponents(analyzer.getItem(0), qualityApple),
                "Analyzer must preserve quality apple unchanged");
        h.assertTrue(analyzer.operations().hasValidAnalysis(reg, analyzer.analysis()),
                "hasValidAnalysis must stay true for quality apple");

        var snap = MachineSnapshots.build(analyzer, owner, 1);
        h.assertTrue(snap.preview().id().equals(MachineSnapshot.ITEM_SOURCE + "minecraft:apple"),
                "Analyzer snapshot preview must recognize quality apple");

        // Re-inserting another quality apple (different grade) for already-known family hits instant analyzed fast-path
        ItemStack grade2Apple = new ItemStack(Items.APPLE, 1);
        grade2Apple.set(QUALITY_FOOD_QUALITY, 2);
        analyzer.setItem(0, ItemStack.EMPTY);
        analyzer.serverTick();
        analyzer.setItem(0, grade2Apple.copy());
        analyzer.serverTick();
        h.assertTrue("analyzed".equals(analyzer.work().status),
                "Already-known quality apple must trigger fast-path analyzed status, got: " + analyzer.work().status);

        // 2. Preparator accepts ingredient carrying passive metadata and produces PLAIN output
        var prep = placeMachine(h, new BlockPos(3, 2, 1), MachineKind.PREPARATOR, owner);
        prep.setItem(MachineCellAccess.SPEED_SLOT, new ItemStack(ModContent.SPEED_UPGRADE.get(), 4));
        ItemStack qualityIron = new ItemStack(Items.IRON_INGOT, 1);
        qualityIron.set(QUALITY_FOOD_QUALITY, 1);
        h.assertTrue(prep.canPlaceItem(0, qualityIron), "Preparator must accept iron ingot with passive metadata");

        ItemStack statefulIron = new ItemStack(Items.IRON_INGOT, 1);
        statefulIron.set(PF_CHARGES, 3);
        h.assertTrue(!prep.canPlaceItem(0, statefulIron), "Preparator must reject stateful component");

        prep.setItem(0, qualityIron.copy());
        for (int t = 0; t < 200 && prep.getItem(1).isEmpty(); t++) {
            fillEnergy(prep, prep.energyCapacity());
            prep.serverTick();
        }
        h.assertTrue(prep.getItem(0).isEmpty() && !prep.getItem(1).isEmpty(),
                "Preparator should finish batch from passive-metadata input");
        h.assertTrue(prep.getItem(1).getComponentsPatch().isEmpty(),
                "Preparator output must remain strictly plain (no passive tag copied to output)");

        // 3. Sinter Furnace accepts blend carrying passive metadata and produces plain output
        var sinter = placeMachine(h, new BlockPos(5, 2, 1), MachineKind.SINTER_FURNACE, owner);
        sinter.setItem(MachineCellAccess.SPEED_SLOT, new ItemStack(ModContent.SPEED_UPGRADE.get(), 4));
        ItemStack qualityBlend = new ItemStack(ModContent.LUMIVEX_DUST.get(), 1);
        qualityBlend.set(PF_GROWTH, 5);
        h.assertTrue(sinter.canPlaceItem(0, qualityBlend), "Sinter Furnace must accept blend with passive metadata");
        var sinterRecipe = PreparationRecipes.serverCatalogue(level).entries().stream()
                .filter(e -> e.process().equals("sintering") && e.recipe().acceptsPrimary(qualityBlend, reg))
                .findFirst().orElseThrow();
        h.assertTrue(sinterRecipe.recipe().matches(new PreparationInput(qualityBlend, ItemStack.EMPTY, ItemStack.EMPTY), reg),
                "Sintering PreparationRecipe must match passive-metadata primary");
        h.assertTrue(PreparationInventoryPlan.simulate(sinterRecipe.recipe(),
                slot -> slot == 0 ? qualityBlend : ItemStack.EMPTY, 64, reg).isPresent(),
                "PreparationInventoryPlan must simulate passive-metadata sintering input");

        // 4. AssayPlan accepts quality item and returns exact unchanged sample WITH quality intact
        var assayPlan = AssayPlan.create(reg, qualityApple, false).orElseThrow();
        h.assertTrue(ItemStack.isSameItemSameComponents(assayPlan.sample(), qualityApple),
                "AssayPlan must preserve the sample's exact passive metadata component");
        h.assertTrue(assayPlan.matches(qualityApple), "AssayPlan must match identical quality sample");
        h.assertTrue(!assayPlan.matches(grade2Apple), "AssayPlan must not confuse different quality grades");
        h.assertTrue(AssayPlan.create(reg, statefulIron, false).isEmpty(), "AssayPlan must reject stateful component");

        h.succeed();
    }

    private static final java.util.Map<UUID, String> LAST_OVERLAY = new java.util.concurrent.ConcurrentHashMap<>();

    private static ServerPlayer makePlayer(ServerLevel level, UUID uuid, String name) {
        var profile = new com.mojang.authlib.GameProfile(uuid, name);
        var cookie = net.minecraft.server.network.CommonListenerCookie.createInitial(profile, false);
        var p = new ServerPlayer(level.getServer(), level, profile, cookie.clientInformation()) {
            @Override public net.minecraft.server.permissions.PermissionSet permissions() {
                return net.minecraft.server.permissions.PermissionSet.NO_PERMISSIONS;
            }
            @Override public void sendOverlayMessage(Component message) {
                LAST_OVERLAY.put(getUUID(), message.getString());
            }
        };
        var conn = new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND);
        new io.netty.channel.embedded.EmbeddedChannel(conn);
        new net.minecraft.server.network.ServerGamePacketListenerImpl(level.getServer(), conn, p, cookie) {
            @Override public void send(net.minecraft.network.protocol.Packet<?> packet) {}
        };
        return p;
    }

    private static void routeFeedingAndClientSync(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        ServerPlayer player = makePlayer(level, UUID.randomUUID(), "PassiveRouteTester");
        dev.latrox.rematter.research.ResearchService.ledger(level.getServer())
                .visit(player.getUUID(), level.dimension().identifier().toString());
        ChemistryRegistry reg = ReMatter.chemistry();

        // Place connected Terminal (BACK touches Drive) + Drive + Decomposer
        BlockPos driveRel = new BlockPos(2, 2, 1);
        BlockPos termRel = new BlockPos(2, 2, 2);
        BlockPos decRel = new BlockPos(3, 2, 1);
        var drive = placeMachine(h, driveRel, MachineKind.DRIVE, player);
        drive.setItem(drive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
        h.setBlock(termRel, ModContent.MACHINES.get(MachineKind.TERMINAL).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.SOUTH));
        var term = h.getBlockEntity(termRel, MachineBlockEntity.class);
        term.placedBy(player, ItemStack.EMPTY);
        var decomposer = placeMachine(h, decRel, MachineKind.DECOMPOSER, player);
        if (!decomposer.running()) decomposer.toggleRunning();
        MatterCableBlock.refreshLoadedAround(level, h.absolutePos(termRel));
        player.setPos(h.absolutePos(termRel).getX() + 0.5, h.absolutePos(termRel).getY(), h.absolutePos(termRel).getZ() + 0.5);
        advanceTick(h, drive, term, decomposer);

        // Give player Wireless Terminal bound to nothing -> open wired Terminal menu instead
        var menu = new MachineMenu(7, player.getInventory(), term);
        player.containerMenu = menu;

        // 1. Mixed incompatible quality snowballs (2 grade-1 + 2 grade-2, itemCount=4) must NOT falsely merge
        player.getInventory().clearContent();
        ItemStack snowG1 = new ItemStack(Items.SNOWBALL, 2);
        snowG1.set(QUALITY_FOOD_QUALITY, 1);
        ItemStack snowG2 = new ItemStack(Items.SNOWBALL, 2);
        snowG2.set(QUALITY_FOOD_QUALITY, 2);
        player.getInventory().setItem(0, snowG1);
        player.getInventory().setItem(1, snowG2);

        RouteJobHandler.handle(player, new RouteJobPayload(
                menu.containerId, RouteJobPayload.Action.FEED_UNLOCK_SAMPLE,
                TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM, "minecraft:snow_block", "", 1,
                List.of(new RouteJobPayload.FeedEntry("minecraft:snowball", 4))));
        h.assertTrue(decomposer.getItem(0).isEmpty(),
                "Incompatible mixed quality stacks (2+2 for batch 4) must not be merged into Decomposer");

        // 2. Homogeneous 4x quality snowballs (grade 3) ARE fed and preserve their exact quality_food:quality component!
        player.getInventory().clearContent();
        ItemStack snowG3 = new ItemStack(Items.SNOWBALL, 4);
        snowG3.set(QUALITY_FOOD_QUALITY, 3);
        player.getInventory().setItem(0, snowG3.copy());

        RouteJobHandler.handle(player, new RouteJobPayload(
                menu.containerId, RouteJobPayload.Action.FEED_UNLOCK_SAMPLE,
                TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM, "minecraft:snow_block", "", 1,
                List.of(new RouteJobPayload.FeedEntry("minecraft:snowball", 4))));
        h.assertTrue(player.getInventory().getItem(0).isEmpty(), "Quality snowballs should be removed from player inventory");
        h.assertTrue(decomposer.getItem(0).getCount() == 4
                        && ItemStack.isSameItemSameComponents(decomposer.getItem(0), snowG3),
                "RouteJobHandler must preserve exact passive components on fed items instead of stripping them");

        // 3. Plain stack is preferred before quality stack when both exist
        decomposer.setItem(0, ItemStack.EMPTY);
        player.getInventory().clearContent();
        ItemStack qualityApple = new ItemStack(Items.APPLE, 2);
        qualityApple.set(QUALITY_FOOD_QUALITY, 3);
        ItemStack plainApple = new ItemStack(Items.APPLE, 2);
        player.getInventory().setItem(0, qualityApple.copy());
        player.getInventory().setItem(1, plainApple.copy());

        RouteJobHandler.handle(player, new RouteJobPayload(
                menu.containerId, RouteJobPayload.Action.FEED_UNLOCK_SAMPLE,
                TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM, "minecraft:sugar", "", 1,
                List.of(new RouteJobPayload.FeedEntry("minecraft:apple", 1))));
        h.assertTrue(decomposer.getItem(0).is(Items.APPLE) && decomposer.getItem(0).getComponentsPatch().isEmpty(),
                "Plain stack should be preferred over quality stack during route feeding");
        h.assertTrue(player.getInventory().getItem(0).getCount() == 2
                        && player.getInventory().getItem(1).getCount() == 1,
                "Plain stack count should drop from 2 to 1 while quality stack stays untouched");

        // 4. Stateful component is never clean for feeding
        ItemStack badCod = new ItemStack(Items.COD, 4);
        badCod.set(AQUA_ROD_INVENTORY, 1);
        h.assertTrue(!RouteJobHandler.isCleanFeedStack(badCod, reg), "Stateful rod_inventory must not be clean feed stack");

        // 5. Client catalog wire sync -> Discovery Lens tooltip path (ToolSalvage.plan) & MachineInputPolicy match server
        ChemistryRegistry prevClient = ClientChemistry.current();
        try {
            ChemistryRegistry synced = CatalogWireCodec.decode(CatalogWireCodec.encode(reg));
            ClientChemistry.accept(synced);
            h.assertTrue(ToolSalvage.plan(ClientChemistry.current(), qualityApple).isPresent(),
                    "Synced ClientChemistry must allow Discovery Lens tooltip plan on quality_food:quality items");
            h.assertTrue(MachineInputPolicy.accepts(MachineKind.ANALYZER, 0, qualityApple,
                    new PreparationInput(ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY),
                    ClientChemistry.current(), List.of()),
                    "Synced ClientChemistry must allow client Analyzer slot placement for quality_food:quality items");

            ClientChemistry.clear();
            h.assertTrue(ToolSalvage.plan(ClientChemistry.current(), qualityApple).isEmpty(),
                    "Cleared ClientChemistry after logout must fail closed on passive components");
        } finally {
            ClientChemistry.accept(prevClient);
        }

        h.succeed();
    }

    @SuppressWarnings("unchecked")
    private static void auditRegressions(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        ChemistryRegistry reg = ReMatter.chemistry();
        ServerPlayer player = makePlayer(level, UUID.randomUUID(), "PassiveAuditTester");
        dev.latrox.rematter.research.ResearchService.ledger(level.getServer())
                .visit(player.getUUID(), level.dimension().identifier().toString());
        String glassFamily = dev.latrox.rematter.research.ResearchData.current()
                .forItem("minecraft:glass").orElseThrow().id();
        String coarseDirtFamily = dev.latrox.rematter.research.ResearchData.current()
                .forItem("minecraft:coarse_dirt").orElseThrow().id();
        dev.latrox.rematter.research.ResearchService.adminGrant(level.getServer(), player.getUUID(), glassFamily);
        dev.latrox.rematter.research.ResearchService.adminGrant(level.getServer(), player.getUUID(), coarseDirtFamily);

        // --- P2-1: Effective prototype damage, enchantments, and stored_enchantments (with & without passive patch) ---
        var unbreaking = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                .getOrThrow(Enchantments.UNBREAKING);
        var mutableEnch = new net.minecraft.world.item.enchantment.ItemEnchantments.Mutable(
                net.minecraft.world.item.enchantment.ItemEnchantments.EMPTY);
        mutableEnch.set(unbreaking, 1);
        var protoEnch = mutableEnch.toImmutable();

        var preDamagedProto = net.minecraft.core.component.DataComponentMap.builder()
                .addAll(Items.IRON_PICKAXE.components())
                .set(DataComponents.DAMAGE, 125)
                .build();
        ItemStack protoHalfPlain = new ItemStack(net.minecraft.core.Holder.direct(Items.IRON_PICKAXE, preDamagedProto), 1);
        ItemStack protoHalfQuality = protoHalfPlain.copy();
        protoHalfQuality.set(QUALITY_FOOD_QUALITY, 2);
        h.assertTrue(protoHalfPlain.getComponentsPatch().isEmpty(), "Prototype pre-damaged item should have empty patch");
        h.assertTrue(!PassiveItemComponents.hasOnlyPassiveComponents(protoHalfPlain, reg),
                "P2-1: Prototype pre-damaged item with empty patch must fail passive-only check");
        h.assertTrue(!PassiveItemComponents.hasOnlyPassiveComponents(protoHalfQuality, reg),
                "P2-1: Prototype pre-damaged item with passive patch must fail passive-only check");
        var planHalfPlain = ToolSalvage.plan(reg, protoHalfPlain);
        var planHalfQuality = ToolSalvage.plan(reg, protoHalfQuality);
        var fullPick = ToolSalvage.plan(reg, new ItemStack(Items.IRON_PICKAXE)).orElseThrow();
        h.assertTrue(planHalfPlain.isPresent() && planHalfPlain.get().damaged()
                        && planHalfQuality.isPresent() && planHalfQuality.get().damaged()
                        && planHalfPlain.get().matter().equals(planHalfQuality.get().matter())
                        && !planHalfPlain.get().matter().equals(fullPick.matter()),
                "P2-1: Prototype pre-damaged items must scale identically by durability with and without passive metadata");

        var brokenProto = net.minecraft.core.component.DataComponentMap.builder()
                .addAll(Items.IRON_PICKAXE.components())
                .set(DataComponents.DAMAGE, 250)
                .build();
        ItemStack protoBrokenPlain = new ItemStack(net.minecraft.core.Holder.direct(Items.IRON_PICKAXE, brokenProto), 1);
        ItemStack protoBrokenQuality = protoBrokenPlain.copy();
        protoBrokenQuality.set(QUALITY_FOOD_QUALITY, 2);
        h.assertTrue(ToolSalvage.plan(reg, protoBrokenPlain).isEmpty() && ToolSalvage.plan(reg, protoBrokenQuality).isEmpty(),
                "P2-1: Prototype damage at maxDamage must be rejected both plain and with passive metadata");

        var enchProto = net.minecraft.core.component.DataComponentMap.builder()
                .addAll(Items.APPLE.components())
                .set(DataComponents.ENCHANTMENTS, protoEnch)
                .build();
        ItemStack protoEnchPlain = new ItemStack(net.minecraft.core.Holder.direct(Items.APPLE, enchProto), 1);
        ItemStack protoEnchQuality = protoEnchPlain.copy();
        protoEnchQuality.set(QUALITY_FOOD_QUALITY, 2);
        h.assertTrue(!PassiveItemComponents.hasOnlyPassiveComponents(protoEnchPlain, reg)
                        && !PassiveItemComponents.hasOnlyPassiveComponents(protoEnchQuality, reg)
                        && ToolSalvage.plan(reg, protoEnchPlain).isEmpty()
                        && ToolSalvage.plan(reg, protoEnchQuality).isEmpty(),
                "P2-1: Prototype ENCHANTMENTS must be rejected both plain and with passive metadata");

        var storedEnchProto = net.minecraft.core.component.DataComponentMap.builder()
                .addAll(Items.APPLE.components())
                .set(DataComponents.STORED_ENCHANTMENTS, protoEnch)
                .build();
        ItemStack protoStoredPlain = new ItemStack(net.minecraft.core.Holder.direct(Items.APPLE, storedEnchProto), 1);
        ItemStack protoStoredQuality = protoStoredPlain.copy();
        protoStoredQuality.set(QUALITY_FOOD_QUALITY, 2);
        h.assertTrue(!PassiveItemComponents.hasOnlyPassiveComponents(protoStoredPlain, reg)
                        && !PassiveItemComponents.hasOnlyPassiveComponents(protoStoredQuality, reg)
                        && ToolSalvage.plan(reg, protoStoredPlain).isEmpty()
                        && ToolSalvage.plan(reg, protoStoredQuality).isEmpty(),
                "P2-1: Prototype STORED_ENCHANTMENTS must be rejected both plain and with passive metadata");

        // Normal prototype defaults (FOOD, DAMAGE=0) remain accepted plain and with passive metadata
        ItemStack normalAppleQ = new ItemStack(Items.APPLE);
        normalAppleQ.set(QUALITY_FOOD_QUALITY, 2);
        ItemStack normalPickQ = new ItemStack(Items.IRON_PICKAXE);
        normalPickQ.set(QUALITY_FOOD_QUALITY, 2);
        h.assertTrue(PassiveItemComponents.hasOnlyPassiveComponents(new ItemStack(Items.APPLE), reg)
                        && PassiveItemComponents.hasOnlyPassiveComponents(normalAppleQ, reg)
                        && PassiveItemComponents.hasOnlyPassiveComponents(new ItemStack(Items.IRON_PICKAXE), reg)
                        && PassiveItemComponents.hasOnlyPassiveComponents(normalPickQ, reg),
                "P2-1: Normal undamaged prototype defaults (FOOD, DAMAGE=0) must remain accepted");

        // --- Setup connected Terminal + Drive + Synthesizer + Matter Cable + 2 Decomposers for P1-1, P2-2, P2-3 ---
        BlockPos driveRel = new BlockPos(2, 2, 1);
        BlockPos termRel = new BlockPos(2, 2, 2);
        BlockPos synthRel = new BlockPos(1, 2, 1);
        BlockPos cableRel = new BlockPos(3, 2, 1);
        BlockPos dec1Rel = new BlockPos(4, 2, 1);
        BlockPos dec2Rel = new BlockPos(3, 2, 2);
        var drive = placeMachine(h, driveRel, MachineKind.DRIVE, player);
        drive.setItem(drive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
        h.setBlock(termRel, ModContent.MACHINES.get(MachineKind.TERMINAL).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.SOUTH));
        var term = h.getBlockEntity(termRel, MachineBlockEntity.class);
        term.placedBy(player, ItemStack.EMPTY);
        var synth = placeMachine(h, synthRel, MachineKind.SYNTHESIZER, player);
        h.setBlock(cableRel, ModContent.MATTER_CABLE.get().defaultBlockState());
        var dec1 = placeMachine(h, dec1Rel, MachineKind.DECOMPOSER, player);
        h.setBlock(dec2Rel, ModContent.MACHINES.get(MachineKind.DECOMPOSER).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.SOUTH));
        var dec2 = h.getBlockEntity(dec2Rel, MachineBlockEntity.class);
        dec2.placedBy(player, ItemStack.EMPTY);
        if (!dec1.running()) dec1.toggleRunning();
        if (!dec2.running()) dec2.toggleRunning();
        MatterCableBlock.refreshLoadedAround(level, h.absolutePos(cableRel));
        MatterCableBlock.refreshLoadedAround(level, h.absolutePos(termRel));
        player.setPos(h.absolutePos(termRel).getX() + 0.5, h.absolutePos(termRel).getY(), h.absolutePos(termRel).getZ() + 0.5);
        advanceTick(h, drive, term, synth, dec1, dec2);
        h.assertTrue(term.matterNetwork(true).workers().contains(dec1) && term.matterNetwork(true).workers().contains(dec2),
                "Both Decomposers must be connected to the test Matter Network");
        var menu = new MachineMenu(9, player.getInventory(), term);
        player.containerMenu = menu;

        // --- P2-3: FEED_UNLOCK_SAMPLE rejects mismatched count (1 instead of snowball's itemCount=4) ---
        player.getInventory().clearContent();
        ItemStack snow4 = new ItemStack(Items.SNOWBALL, 4);
        snow4.set(QUALITY_FOOD_QUALITY, 3);
        player.getInventory().setItem(0, snow4.copy());
        RouteJobHandler.handle(player, new RouteJobPayload(
                menu.containerId, RouteJobPayload.Action.FEED_UNLOCK_SAMPLE,
                TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM, "minecraft:snow_block", "", 1,
                List.of(new RouteJobPayload.FeedEntry("minecraft:snowball", 1))));
        h.assertTrue(player.getInventory().getItem(0).getCount() == 4
                        && dec1.getItem(0).isEmpty() && dec2.getItem(0).isEmpty(),
                "P2-3: FEED_UNLOCK_SAMPLE must reject stale count=1 when profile.itemCount()==4");

        // --- P2-2a: Single occupied Decomposer selects compatible quality group when plain does not fit ---
        if (dec2.running()) dec2.toggleRunning(); // Only dec1 available
        ItemStack snowQ1 = new ItemStack(Items.SNOWBALL, 4);
        snowQ1.set(QUALITY_FOOD_QUALITY, 1);
        dec1.setItem(0, snowQ1.copy());
        player.getInventory().clearContent();
        player.getInventory().setItem(0, new ItemStack(Items.SNOWBALL, 4));
        player.getInventory().setItem(1, snowQ1.copy());
        RouteJobHandler.handle(player, new RouteJobPayload(
                menu.containerId, RouteJobPayload.Action.FEED_UNLOCK_SAMPLE,
                TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM, "minecraft:snow_block", "", 1,
                List.of(new RouteJobPayload.FeedEntry("minecraft:snowball", 4))));
        h.assertTrue(dec1.getItem(0).getCount() == 8 && ItemStack.isSameItemSameComponents(dec1.getItem(0), snowQ1)
                        && player.getInventory().getItem(0).getCount() == 4
                        && player.getInventory().getItem(1).isEmpty(),
                "P2-2: Must fall back to compatible quality group when occupied Decomposer rejects plain stack");

        // --- P2-2b: Multi-feed backtracking prefers stacking compatible quality into occupied slot to keep empty slot for 2nd feed ---
        if (!dec2.running()) dec2.toggleRunning();
        ItemStack sandQ1 = new ItemStack(Items.SAND, 4);
        sandQ1.set(QUALITY_FOOD_QUALITY, 1);
        dec1.setItem(0, sandQ1.copy());
        dec2.setItem(0, ItemStack.EMPTY);
        player.getInventory().clearContent();
        player.getInventory().setItem(0, new ItemStack(Items.SAND, 1));
        ItemStack sandQ1One = sandQ1.copyWithCount(1);
        player.getInventory().setItem(1, sandQ1One.copy());
        player.getInventory().setItem(2, new ItemStack(Items.DIRT, 1));
        try {
            RouteJobHandler.handle(player, new RouteJobPayload(
                    menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                    TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM, "minecraft:coarse_dirt", "", 1,
                    List.of(new RouteJobPayload.FeedEntry("minecraft:sand", 1),
                            new RouteJobPayload.FeedEntry("minecraft:dirt", 1))));
            h.assertTrue(dec1.getItem(0).getCount() == 5 && ItemStack.isSameItemSameComponents(dec1.getItem(0), sandQ1One)
                            && dec2.getItem(0).is(Items.DIRT) && dec2.getItem(0).getCount() == 1
                            && player.getInventory().getItem(0).getCount() == 1
                            && player.getInventory().getItem(1).isEmpty()
                            && player.getInventory().getItem(2).isEmpty(),
                    "P2-2: Backtracking must place Quality-1 Sand into occupied dec1 so Plain Dirt fits in dec2"
                            + " (msg=" + LAST_OVERLAY.get(player.getUUID())
                            + ", dec1=" + dec1.getItem(0) + ", dec2=" + dec2.getItem(0)
                            + ", inv0=" + player.getInventory().getItem(0)
                            + ", inv1=" + player.getInventory().getItem(1)
                            + ", inv2=" + player.getInventory().getItem(2) + ")");
        } finally {
            for (var job : TerminalJobCoordinator.jobsFor(level, player.getUUID())) {
                TerminalJobCoordinator.cancel(level, player.getUUID(), job.jobId());
            }
        }

        // --- P1-1: Real first-time AdvancementEarnEvent callback during FEED_AND_START_JOB + job-limit rejection ---
        ServerPlayer advPlayer = makePlayer(level, UUID.randomUUID(), "PassiveAdvCallback");
        dev.latrox.rematter.research.ResearchService.ledger(level.getServer())
                .visit(advPlayer.getUUID(), level.dimension().identifier().toString());
        dev.latrox.rematter.research.ResearchService.adminGrant(level.getServer(), advPlayer.getUUID(), coarseDirtFamily);
        for (var m : List.of(drive, term, synth, dec1, dec2)) {
            m.setSecurityMode(player, SecurityMode.PUBLIC);
        }
        dec1.setItem(0, ItemStack.EMPTY);
        dec2.setItem(0, ItemStack.EMPTY);
        advPlayer.setPos(h.absolutePos(termRel).getX() + 0.5, h.absolutePos(termRel).getY(), h.absolutePos(termRel).getZ() + 0.5);
        var advMenu = new MachineMenu(10, advPlayer.getInventory(), term);
        advPlayer.containerMenu = advMenu;
        ItemStack sandQ2 = new ItemStack(Items.SAND, 2);
        sandQ2.set(QUALITY_FOOD_QUALITY, 2);
        ItemStack dirtQ2 = new ItemStack(Items.DIRT, 2);
        dirtQ2.set(QUALITY_FOOD_QUALITY, 2);
        advPlayer.getInventory().setItem(0, sandQ2.copy());
        advPlayer.getInventory().setItem(1, dirtQ2.copy());

        java.util.concurrent.atomic.AtomicBoolean listenerFired = new java.util.concurrent.atomic.AtomicBoolean(false);
        java.util.concurrent.atomic.AtomicBoolean transferredBeforeCallback = new java.util.concurrent.atomic.AtomicBoolean(false);
        java.util.function.Consumer<net.neoforged.neoforge.event.entity.player.AdvancementEvent.AdvancementEarnEvent> advListener = ev -> {
            if (ev.getEntity().getUUID().equals(advPlayer.getUUID())
                    && ev.getAdvancement().id().toString().equals(dev.latrox.rematter.guide.GuidanceEvent.ROUTE_PLANNER.advancement())) {
                listenerFired.set(true);
                int invSand = advPlayer.getInventory().getItem(0).getCount();
                int invDirt = advPlayer.getInventory().getItem(1).getCount();
                int placedCount = dec1.getItem(0).getCount() + dec2.getItem(0).getCount();
                transferredBeforeCallback.set(invSand == 1 && invDirt == 1 && placedCount == 2);
                // Mutate remaining player inventory synchronously inside advancement callback — must never cause phantom/duplicate transfer
                advPlayer.getInventory().setItem(0, ItemStack.EMPTY);
                advPlayer.getInventory().setItem(1, ItemStack.EMPTY);
            }
        };
        Map<UUID, ServerPlayer> playersByUuid = null;
        try {
            var field = net.minecraft.server.players.PlayerList.class.getDeclaredField("playersByUUID");
            field.setAccessible(true);
            playersByUuid = (Map<UUID, ServerPlayer>) field.get(level.getServer().getPlayerList());
            playersByUuid.put(advPlayer.getUUID(), advPlayer);
            net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(
                    net.neoforged.bus.api.EventPriority.NORMAL, false,
                    net.neoforged.neoforge.event.entity.player.AdvancementEvent.AdvancementEarnEvent.class,
                    advListener);

            RouteJobHandler.handle(advPlayer, new RouteJobPayload(
                    advMenu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                    TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM, "minecraft:coarse_dirt", "", 1,
                    List.of(new RouteJobPayload.FeedEntry("minecraft:sand", 1),
                            new RouteJobPayload.FeedEntry("minecraft:dirt", 1))));
            h.assertTrue(listenerFired.get(), "P1-1: Real route_planner AdvancementEarnEvent must fire on first job"
                    + " (msg=" + LAST_OVERLAY.get(advPlayer.getUUID())
                    + ", holder=" + (level.getServer().getAdvancements().get(Identifier.parse(dev.latrox.rematter.guide.GuidanceEvent.ROUTE_PLANNER.advancement())) != null)
                    + ", realOwner=" + dev.latrox.rematter.research.ResearchService.realOwner(level.getServer(), advPlayer.getUUID())
                    + ", foundOnline=" + (level.getServer().getPlayerList().getPlayer(advPlayer.getUUID()) != null)
                    + ", earned=" + dev.latrox.rematter.guide.GuidanceProgress.earned(level, advPlayer.getUUID())
                    + ", dec1=" + dec1.getItem(0) + ", dec2=" + dec2.getItem(0) + ")");
            h.assertTrue(transferredBeforeCallback.get(),
                    "P1-1: Inventory removal and Decomposer insertion must complete atomically BEFORE AdvancementEarnEvent fires");
            int totalPlaced = dec1.getItem(0).getCount() + dec2.getItem(0).getCount();
            h.assertTrue(totalPlaced == 2, "P1-1: Exactly 2 feedstock items must be placed despite synchronous inventory mutation in callback");

            // Fill remaining owner job slots to MAX_ACTIVE_JOBS_PER_OWNER and verify rejected job leaves inventory & Decomposers untouched
            for (int i = 0; i < 8; i++) {
                var baseCtx = TerminalJobCoordinator.buildNetworkContext(level, player.getUUID(), advPlayer, term.matterNetwork(true));
                var virtualStock = new java.util.HashMap<>(baseCtx.stock());
                virtualStock.put(SubstanceKey.of("rematter:silica", Phase.SOLID), 10_000L);
                virtualStock.put(SubstanceKey.of("rematter:soil", Phase.SOLID), 10_000L);
                var dummyPlan = TerminalBatchPlanner.plan(reg, TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM,
                        "minecraft:coarse_dirt", "", 1, new TerminalBatchPlanner.NetworkContext(
                                virtualStock, baseCtx.onlineKinds(), baseCtx.maxFieldCoils(), baseCtx.maxPressureTier(),
                                baseCtx.dimensionId(), baseCtx.environmentWorkers(), baseCtx.allowsSynthesis(),
                                baseCtx.knowsSubstance(), baseCtx.hasAdvancement(),
                                baseCtx.transmutationWorkers(), baseCtx.chemicalWorkers()));
                TerminalJobCoordinator.submit(level, h.absolutePos(termRel), player.getUUID(), advPlayer.getUUID(),
                        TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM, "minecraft:coarse_dirt", "", 1, dummyPlan);
            }
            dec1.setItem(0, ItemStack.EMPTY);
            dec2.setItem(0, ItemStack.EMPTY);
            advPlayer.getInventory().setItem(0, sandQ2.copy());
            advPlayer.getInventory().setItem(1, dirtQ2.copy());
            RouteJobHandler.handle(advPlayer, new RouteJobPayload(
                    advMenu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                    TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM, "minecraft:coarse_dirt", "", 1,
                    List.of(new RouteJobPayload.FeedEntry("minecraft:sand", 1),
                            new RouteJobPayload.FeedEntry("minecraft:dirt", 1))));
            h.assertTrue(advPlayer.getInventory().getItem(0).getCount() == 2
                            && advPlayer.getInventory().getItem(1).getCount() == 2
                            && dec1.getItem(0).isEmpty() && dec2.getItem(0).isEmpty(),
                    "P1-1: Rejected job at MAX_ACTIVE_JOBS_PER_OWNER must leave inventory and Decomposers completely untouched");
        } catch (ReflectiveOperationException reflectionError) {
            throw new RuntimeException(reflectionError);
        } finally {
            net.neoforged.neoforge.common.NeoForge.EVENT_BUS.unregister(advListener);
            if (playersByUuid != null) playersByUuid.remove(advPlayer.getUUID());
            for (var job : TerminalJobCoordinator.jobsFor(level, player.getUUID())) {
                TerminalJobCoordinator.cancel(level, player.getUUID(), job.jobId());
            }
        }

        // --- P2-4 & P2-5: Client MachineMenu Assay/recoveryMask parity & PreparationClientEvents cache clearing ---
        ChemistryRegistry prevClientChem = ClientChemistry.current();
        List<PreparationRecipes.Entry> prevClientPrep = PreparationRecipes.clientRecipes();
        try {
            ClientChemistry.accept(reg);
            var serverPreps = PreparationRecipes.serverRecipes(level);
            var prepEventMap = net.minecraft.world.item.crafting.RecipeMap.create(
                    level.getServer().getRecipeManager().getRecipes().stream()
                            .filter(holder -> holder.value() instanceof dev.latrox.rematter.content.preparation.PreparationRecipe)
                            .toList());
            dev.latrox.rematter.content.preparation.PreparationClientEvents.received(
                    new net.neoforged.neoforge.client.event.RecipesReceivedEvent(
                            java.util.Set.of(PreparationRecipes.TYPE.get()), prepEventMap));
            h.assertTrue(!PreparationRecipes.clientRecipes().isEmpty() && PreparationRecipes.clientRecipes().size() == serverPreps.size(),
                    "P2-5: Client preparation recipes should populate when type is included");

            var clientMenu = new MachineMenu(11, player.getInventory());
            var formedStruct = new MachineSnapshot.StructureView(5, 5, 5, 4, 2, "ready", 2, 2, 2, 0, 0, 0);
            var indPrepSnap = new MachineSnapshot(11, MachineKind.INDUSTRIAL_PREPARATOR.ordinal(), "ready",
                    -1, "", 0, 1, 0, 0, true, true, 0, "", false, 0,
                    MachineSnapshot.Preview.EMPTY, "none", formedStruct, MachineSnapshot.NetworkView.EMPTY,
                    false, false, "", MachineSnapshot.OrdersView.EMPTY, List.of());
            clientMenu.acceptSnapshot(indPrepSnap);

            ItemStack passiveClay = new ItemStack(Items.CLAY_BALL);
            passiveClay.set(QUALITY_FOOD_QUALITY, 2);
            var assayExtras = new com.google.gson.JsonObject();
            assayExtras.addProperty("assay", true);
            assayExtras.addProperty("recoveryMask", 0);
            clientMenu.acceptExtras(new dev.latrox.rematter.network.MachineExtraPayload(11, assayExtras.toString()));
            h.assertTrue(clientMenu.slots.get(0).mayPlace(normalAppleQ),
                    "P2-4: Client Assay mode must accept passive sample in slot 0");
            h.assertTrue(!clientMenu.slots.get(3).mayPlace(passiveClay) && !clientMenu.slots.get(4).mayPlace(passiveClay),
                    "P2-4: Client Assay mode must reject inputs on secondary/tertiary slots 3 and 4");

            var assayWithRecovery = new com.google.gson.JsonObject();
            assayWithRecovery.addProperty("assay", true);
            assayWithRecovery.addProperty("recoveryMask", 1 << 3);
            clientMenu.acceptExtras(new dev.latrox.rematter.network.MachineExtraPayload(11, assayWithRecovery.toString()));
            h.assertTrue(!clientMenu.slots.get(0).mayPlace(normalAppleQ),
                    "P2-4: Occupied recovery slot 3 must block Assay slot 0 on client just like server");

            var normalWithRecovery = new com.google.gson.JsonObject();
            normalWithRecovery.addProperty("assay", false);
            normalWithRecovery.addProperty("recoveryMask", 1 << 4);
            clientMenu.acceptExtras(new dev.latrox.rematter.network.MachineExtraPayload(11, normalWithRecovery.toString()));
            h.assertTrue(!clientMenu.slots.get(0).mayPlace(passiveClay)
                            && !clientMenu.slots.get(3).mayPlace(passiveClay)
                            && !clientMenu.slots.get(4).mayPlace(passiveClay),
                    "P2-4: Occupied recovery slot 4 must block all preparation inputs 0, 3, and 4 on client");

            // P2-5: Omitting PreparationRecipes.TYPE on reload clears stale client preparation recipes
            dev.latrox.rematter.content.preparation.PreparationClientEvents.received(
                    new net.neoforged.neoforge.client.event.RecipesReceivedEvent(
                            java.util.Set.of(), net.minecraft.world.item.crafting.RecipeMap.EMPTY));
            h.assertTrue(PreparationRecipes.clientRecipes().isEmpty(),
                    "P2-5: Omitting PreparationRecipes.TYPE in RecipesReceivedEvent must clear stale client recipes");
        } finally {
            ClientChemistry.accept(prevClientChem);
            if (prevClientPrep.isEmpty()) {
                PreparationRecipes.clearClient();
            } else {
                var restoreMap = net.minecraft.world.item.crafting.RecipeMap.create(
                        level.getServer().getRecipeManager().getRecipes().stream()
                                .filter(holder -> holder.value() instanceof dev.latrox.rematter.content.preparation.PreparationRecipe)
                                .toList());
                dev.latrox.rematter.content.preparation.PreparationClientEvents.received(
                        new net.neoforged.neoforge.client.event.RecipesReceivedEvent(
                                java.util.Set.of(PreparationRecipes.TYPE.get()), restoreMap));
            }
        }

        // --- P2-A: Mixed quality subgroups (1 plain + 2 A + 2 B) across 2 empty Decomposers requiring 4 Sand ---
        {
            var soilCell = new ItemStack(ModContent.MATTER_CELL_4M.get());
            var soilInv = new dev.latrox.rematter.chemistry.MatterInventory(
                    MatterLimits.CELL_4M, MatterCellData.MAX_TYPES);
            soilInv.apply(Map.of(), Map.of(SubstanceKey.of("rematter:soil", Phase.SOLID), 4_000L));
            soilCell.set(MatterCellData.TYPE.get(), MatterCellData.from(soilInv));
            drive.setItem(drive.cellSlotForBay(0), soilCell);
            dec1.setItem(0, ItemStack.EMPTY);
            dec2.setItem(0, ItemStack.EMPTY);
            player.getInventory().clearContent();
            ItemStack sandA2 = new ItemStack(Items.SAND, 2);
            sandA2.set(QUALITY_FOOD_QUALITY, 1);
            ItemStack sandB2 = new ItemStack(Items.SAND, 2);
            sandB2.set(QUALITY_FOOD_QUALITY, 2);
            player.getInventory().setItem(0, new ItemStack(Items.SAND, 1));
            player.getInventory().setItem(1, sandA2.copy());
            player.getInventory().setItem(2, sandB2.copy());
            try {
                RouteJobHandler.handle(player, new RouteJobPayload(
                        menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                        TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM, "minecraft:coarse_dirt", "", 8,
                        List.of(new RouteJobPayload.FeedEntry("minecraft:sand", 4))));
                int placedTotal = dec1.getItem(0).getCount() + dec2.getItem(0).getCount();
                boolean placedAandB = (ItemStack.isSameItemSameComponents(dec1.getItem(0), sandA2)
                                && ItemStack.isSameItemSameComponents(dec2.getItem(0), sandB2))
                        || (ItemStack.isSameItemSameComponents(dec1.getItem(0), sandB2)
                                && ItemStack.isSameItemSameComponents(dec2.getItem(0), sandA2));
                h.assertTrue(placedTotal == 4 && placedAandB
                                && player.getInventory().getItem(0).getCount() == 1
                                && player.getInventory().getItem(1).isEmpty()
                                && player.getInventory().getItem(2).isEmpty()
                                && !TerminalJobCoordinator.jobsFor(level, player.getUUID()).isEmpty(),
                        "P2-A: Must select 2 A + 2 B across 2 empty slots when 1 plain + 2 A fails (dec1="
                                + dec1.getItem(0) + ", dec2=" + dec2.getItem(0) + ", msg=" + LAST_OVERLAY.get(player.getUUID()) + ")");
            } finally {
                for (var job : TerminalJobCoordinator.jobsFor(level, player.getUUID())) {
                    TerminalJobCoordinator.cancel(level, player.getUUID(), job.jobId());
                }
            }
        }

        // --- P2-B: Mid-transfer RuntimeException must roll back slots AND abort the reserved job (no leak on next tick) ---
        {
            drive.setItem(drive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
            dec1.setItem(0, ItemStack.EMPTY);
            dec2.setItem(0, ItemStack.EMPTY);
            java.util.concurrent.atomic.AtomicBoolean armed = new java.util.concurrent.atomic.AtomicBoolean(false);
            java.util.concurrent.atomic.AtomicInteger emptyWrites = new java.util.concurrent.atomic.AtomicInteger(0);
            var errProfile = new com.mojang.authlib.GameProfile(UUID.randomUUID(), "PassiveErrTester");
            var errCookie = net.minecraft.server.network.CommonListenerCookie.createInitial(errProfile, false);
            var faultInvRef = new net.minecraft.world.entity.player.Inventory[1];
            ServerPlayer faultPlayer = new ServerPlayer(level.getServer(), level, errProfile, errCookie.clientInformation()) {
                @Override public net.minecraft.server.permissions.PermissionSet permissions() {
                    return net.minecraft.server.permissions.PermissionSet.NO_PERMISSIONS;
                }
                @Override public void sendOverlayMessage(Component message) {
                    LAST_OVERLAY.put(getUUID(), message.getString());
                }
                @Override public net.minecraft.world.entity.player.Inventory getInventory() {
                    return faultInvRef[0] != null ? faultInvRef[0] : super.getInventory();
                }
            };
            faultInvRef[0] = new net.minecraft.world.entity.player.Inventory(faultPlayer, new net.minecraft.world.entity.EntityEquipment()) {
                @Override public void setItem(int slot, ItemStack stack) {
                    if (armed.get() && stack.isEmpty() && emptyWrites.incrementAndGet() == 2) {
                        armed.set(false);
                        throw new IllegalStateException("Injected mid-transfer exception");
                    }
                    super.setItem(slot, stack);
                }
            };
            var errConn = new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND);
            new io.netty.channel.embedded.EmbeddedChannel(errConn);
            new net.minecraft.server.network.ServerGamePacketListenerImpl(level.getServer(), errConn, faultPlayer, errCookie) {
                @Override public void send(net.minecraft.network.protocol.Packet<?> packet) {}
            };
            dev.latrox.rematter.research.ResearchService.ledger(level.getServer())
                    .visit(faultPlayer.getUUID(), level.dimension().identifier().toString());
            dev.latrox.rematter.research.ResearchService.adminGrant(level.getServer(), faultPlayer.getUUID(), coarseDirtFamily);
            faultPlayer.setPos(h.absolutePos(termRel).getX() + 0.5, h.absolutePos(termRel).getY(), h.absolutePos(termRel).getZ() + 0.5);
            var faultMenu = new MachineMenu(12, faultPlayer.getInventory(), term);
            faultPlayer.containerMenu = faultMenu;
            ItemStack errSand = new ItemStack(Items.SAND, 1);
            errSand.set(QUALITY_FOOD_QUALITY, 1);
            ItemStack errDirt = new ItemStack(Items.DIRT, 1);
            errDirt.set(QUALITY_FOOD_QUALITY, 2);
            faultPlayer.getInventory().setItem(0, errSand.copy());
            faultPlayer.getInventory().setItem(1, errDirt.copy());

            boolean threw = false;
            armed.set(true);
            try {
                RouteJobHandler.handle(faultPlayer, new RouteJobPayload(
                        faultMenu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                        TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM, "minecraft:coarse_dirt", "", 1,
                        List.of(new RouteJobPayload.FeedEntry("minecraft:sand", 1),
                                new RouteJobPayload.FeedEntry("minecraft:dirt", 1))));
            } catch (IllegalStateException expected) {
                threw = expected.getMessage().equals("Injected mid-transfer exception");
            }
            h.assertTrue(threw, "P2-B: Injected mid-transfer RuntimeException must propagate");
            h.assertTrue(faultPlayer.getInventory().getItem(0).getCount() == 1
                            && ItemStack.isSameItemSameComponents(faultPlayer.getInventory().getItem(0), errSand)
                            && faultPlayer.getInventory().getItem(1).getCount() == 1
                            && ItemStack.isSameItemSameComponents(faultPlayer.getInventory().getItem(1), errDirt)
                            && dec1.getItem(0).isEmpty() && dec2.getItem(0).isEmpty(),
                    "P2-B: Exception during transfer must roll back all inventory and Decomposer slots");
            h.assertTrue(TerminalJobCoordinator.jobsFor(level, player.getUUID()).isEmpty(),
                    "P2-B: Exception during transfer must abort the reserved Terminal job");
            TerminalJobCoordinator.tickServer(level.getServer());
            h.assertTrue(TerminalJobCoordinator.jobsFor(level, player.getUUID()).isEmpty()
                            && dec1.getItem(0).isEmpty() && dec2.getItem(0).isEmpty(),
                    "P2-B: Next coordinator tick must find no leaked job after rolled-back exception");
        }

        // --- P2-C: Direct TargetKind.SUBSTANCE feed (qty 1, qty 2 with partial stock, full stock, unresearched) ---
        {
            drive.setItem(drive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
            dec1.setItem(0, ItemStack.EMPTY);
            dec2.setItem(0, ItemStack.EMPTY);
            player.getInventory().clearContent();
            ItemStack sandQ3 = new ItemStack(Items.SAND, 1);
            sandQ3.set(QUALITY_FOOD_QUALITY, 3);
            player.getInventory().setItem(0, sandQ3.copy());
            // Qty 1 (= 1000 u silica/solid), empty network, no Reactor -> directly feeds 1 Quality-3 Sand into Decomposer
            RouteJobHandler.handle(player, new RouteJobPayload(
                    menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                    TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:silica", "solid", 1,
                    List.of(new RouteJobPayload.FeedEntry("minecraft:sand", 1))));
            int fedQty1 = dec1.getItem(0).getCount() + dec2.getItem(0).getCount();
            ItemStack placedQty1 = !dec1.getItem(0).isEmpty() ? dec1.getItem(0) : dec2.getItem(0);
            h.assertTrue(fedQty1 == 1 && ItemStack.isSameItemSameComponents(placedQty1, sandQ3)
                            && player.getInventory().getItem(0).isEmpty(),
                    "P2-C: SUBSTANCE qty=1 (1000 u) must feed 1 Quality-3 Sand directly without requiring a Reactor (msg="
                            + LAST_OVERLAY.get(player.getUUID()) + ")");

            // Qty 2 (= 2000 u silica/solid) with 500 u already in Drive -> deficit 1500 u -> feeds 2 Sand out of 3
            var partialSilicaCell = new ItemStack(ModContent.MATTER_CELL_4M.get());
            var partialInv = new dev.latrox.rematter.chemistry.MatterInventory(
                    MatterLimits.CELL_4M, MatterCellData.MAX_TYPES);
            partialInv.apply(Map.of(), Map.of(SubstanceKey.of("rematter:silica", Phase.SOLID), 500L));
            partialSilicaCell.set(MatterCellData.TYPE.get(), MatterCellData.from(partialInv));
            drive.setItem(drive.cellSlotForBay(0), partialSilicaCell);
            dec1.setItem(0, ItemStack.EMPTY);
            dec2.setItem(0, ItemStack.EMPTY);
            player.getInventory().clearContent();
            player.getInventory().setItem(0, sandQ3.copyWithCount(3));
            RouteJobHandler.handle(player, new RouteJobPayload(
                    menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                    TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:silica", "solid", 2,
                    List.of(new RouteJobPayload.FeedEntry("minecraft:sand", 3))));
            int fedQty2 = dec1.getItem(0).getCount() + dec2.getItem(0).getCount();
            h.assertTrue(fedQty2 == 2 && player.getInventory().getItem(0).getCount() == 1,
                    "P2-C: SUBSTANCE qty=2 (2000 u) with 500 u stock must feed exactly 2 Sand and keep 1 in bag (fed="
                            + fedQty2 + ", bag=" + player.getInventory().getItem(0).getCount() + ")");

            // Qty 1 (= 1000 u) when 1000 u is already in Drive -> consumes ZERO items
            var fullSilicaCell = new ItemStack(ModContent.MATTER_CELL_4M.get());
            var fullInv = new dev.latrox.rematter.chemistry.MatterInventory(
                    MatterLimits.CELL_4M, MatterCellData.MAX_TYPES);
            fullInv.apply(Map.of(), Map.of(SubstanceKey.of("rematter:silica", Phase.SOLID), 1_000L));
            fullSilicaCell.set(MatterCellData.TYPE.get(), MatterCellData.from(fullInv));
            drive.setItem(drive.cellSlotForBay(0), fullSilicaCell);
            dec1.setItem(0, ItemStack.EMPTY);
            dec2.setItem(0, ItemStack.EMPTY);
            player.getInventory().clearContent();
            player.getInventory().setItem(0, sandQ3.copyWithCount(2));
            RouteJobHandler.handle(player, new RouteJobPayload(
                    menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                    TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:silica", "solid", 1,
                    List.of(new RouteJobPayload.FeedEntry("minecraft:sand", 2))));
            h.assertTrue(dec1.getItem(0).isEmpty() && dec2.getItem(0).isEmpty()
                            && player.getInventory().getItem(0).getCount() == 2,
                    "P2-C: SUBSTANCE already covered by network stock must consume zero inventory items");

            // Incomplete direct feed (qty=2 silica = 2000 u, empty Drive, only 1 Sand = 1000 u, no Reactor):
            // Client must NOT mark partial inventory route as feedable, and server must reject with zero pull
            drive.setItem(drive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
            dec1.setItem(0, ItemStack.EMPTY);
            dec2.setItem(0, ItemStack.EMPTY);
            player.getInventory().clearContent();
            player.getInventory().setItem(0, sandQ3.copyWithCount(1));
            var partialCtx = new SynthesisRoutePlanner.Context(
                    reg, dev.latrox.rematter.research.ResearchData.current(),
                    id -> net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(Identifier.parse(id)),
                    id -> net.minecraft.core.registries.BuiltInRegistries.FLUID.containsKey(Identifier.parse(id)),
                    dev.latrox.rematter.chemistry.SynthesisConfig.DEFAULT_MOD_PRIORITY,
                    Map.of(), Map.of("minecraft:sand", 1),
                    true,
                    id -> dev.latrox.rematter.research.ResearchService.allowsSynthesis(level.getServer(), player.getUUID(), id),
                    key -> dev.latrox.rematter.research.ResearchService.knownSubstances(level.getServer(), player.getUUID()).contains(key),
                    level.dimension().identifier().toString());
            var partialPlan = SynthesisRoutePlanner.plan(partialCtx, TerminalBatchPlanner.TargetKind.SUBSTANCE,
                    "rematter:silica", "solid", 2);
            h.assertTrue(partialPlan.quickRoutes().stream().noneMatch(SynthesisRoutePlanner.AcquisitionRoute::feedableFromInventory),
                    "P2-C: Partial inventory route (1 Sand for 2000 u Silica) must not be marked feedableFromInventory()");
            RouteJobHandler.handle(player, new RouteJobPayload(
                    menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                    TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:silica", "solid", 2,
                    List.of(new RouteJobPayload.FeedEntry("minecraft:sand", 1))));
            h.assertTrue(dec1.getItem(0).isEmpty() && dec2.getItem(0).isEmpty()
                            && player.getInventory().getItem(0).getCount() == 1,
                    "P2-C: Incomplete direct SUBSTANCE feed must be rejected with zero inventory pull");

            // OPT 1: Unresearched substance using allowlisted gold_ingot must fail explicitly with REQUIRES_RESEARCH,
            // and succeed on positive control after granting gold family
            drive.setItem(drive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
            dec1.setItem(0, ItemStack.EMPTY);
            dec2.setItem(0, ItemStack.EMPTY);
            player.getInventory().clearContent();
            ItemStack goldQ1 = new ItemStack(Items.GOLD_INGOT, 2);
            goldQ1.set(QUALITY_FOOD_QUALITY, 1);
            player.getInventory().setItem(0, goldQ1.copy());
            LAST_OVERLAY.remove(player.getUUID());
            RouteJobHandler.handle(player, new RouteJobPayload(
                    menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                    TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:gold", "solid", 1,
                    List.of(new RouteJobPayload.FeedEntry("minecraft:gold_ingot", 1))));
            String reqResearchMsg = Component.translatable("screen.rematter.terminal.request.status.requires_research").getString();
            h.assertTrue(dec1.getItem(0).isEmpty() && dec2.getItem(0).isEmpty()
                            && player.getInventory().getItem(0).getCount() == 2
                            && reqResearchMsg.equals(LAST_OVERLAY.get(player.getUUID())),
                    "OPT-1: Unresearched gold/solid with allowlisted gold_ingot must fail with REQUIRES_RESEARCH (msg="
                            + LAST_OVERLAY.get(player.getUUID()) + ")");
            String goldFamily = dev.latrox.rematter.research.ResearchData.current()
                    .forItem("minecraft:gold_ingot").orElseThrow().id();
            dev.latrox.rematter.research.ResearchService.adminGrant(level.getServer(), player.getUUID(), goldFamily);
            RouteJobHandler.handle(player, new RouteJobPayload(
                    menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                    TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:gold", "solid", 1,
                    List.of(new RouteJobPayload.FeedEntry("minecraft:gold_ingot", 1))));
            int fedGold = dec1.getItem(0).getCount() + dec2.getItem(0).getCount();
            h.assertTrue(fedGold == 1 && player.getInventory().getItem(0).getCount() == 1,
                    "OPT-1: After granting gold family, allowlisted Quality-1 Gold Ingot must feed cleanly for gold/solid");

            // Pass 3 P2: Indirect SUBSTANCE chemical-process chain (Dirt -> Soil -> Silica -> Silicon)
            h.assertTrue(dev.latrox.rematter.research.ResearchService.learnProcess(
                    level.getServer(), player.getUUID(),
                    Map.of(SubstanceKey.of("rematter:silica", Phase.SOLID), 1_000L),
                    Map.of(SubstanceKey.of("rematter:silicon", Phase.SOLID), 1_000L,
                            SubstanceKey.of("rematter:oxygen", Phase.GAS), 1_000L)),
                    "Player must learn silicon/solid via silica_electrolysis");
            drive.setItem(drive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
            dec1.setItem(0, ItemStack.EMPTY);
            dec2.setItem(0, ItemStack.EMPTY);
            player.getInventory().clearContent();
            ItemStack siDirtQ2 = new ItemStack(Items.DIRT, 3);
            siDirtQ2.set(QUALITY_FOOD_QUALITY, 2);
            player.getInventory().setItem(0, siDirtQ2.copy());

            // Without Reactor online: must fail with MISSING_MACHINES and untouched inventory/jobs
            LAST_OVERLAY.remove(player.getUUID());
            RouteJobHandler.handle(player, new RouteJobPayload(
                    menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                    TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:silicon", "solid", 1,
                    List.of(new RouteJobPayload.FeedEntry("minecraft:dirt", 1))));
            h.assertTrue(dec1.getItem(0).isEmpty() && dec2.getItem(0).isEmpty()
                            && player.getInventory().getItem(0).getCount() == 3
                            && TerminalJobCoordinator.jobsFor(level, player.getUUID()).isEmpty(),
                    "Pass3-P2: Indirect Dirt -> Silicon without Reactor must reject with zero inventory pull and zero jobs (msg="
                            + LAST_OVERLAY.get(player.getUUID()) + ")");

            // Connect a Reactor to cableRel at (3, 2, 0) facing NORTH (its SOUTH/BACK port touches cableRel at (3, 2, 1))
            BlockPos reactorRel = new BlockPos(3, 2, 0);
            var reactor = placeMachine(h, reactorRel, MachineKind.REACTOR, player);
            MatterCableBlock.refreshLoadedAround(level, h.absolutePos(cableRel));
            advanceTick(h, drive, term, synth, dec1, dec2, reactor);
            h.assertTrue(term.matterNetwork(true).workers().contains(reactor),
                    "Reactor must be connected to the test Matter Network");
            try {
                // Qty 1 (= 1000 u Silicon) with Quality-2 Dirt -> feeds 1 Quality-2 Dirt and starts soil_separation (1x) + silica_electrolysis (1x)
                RouteJobHandler.handle(player, new RouteJobPayload(
                        menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                        TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:silicon", "solid", 1,
                        List.of(new RouteJobPayload.FeedEntry("minecraft:dirt", 1))));
                int fedDirt = dec1.getItem(0).getCount() + dec2.getItem(0).getCount();
                ItemStack placedDirt = !dec1.getItem(0).isEmpty() ? dec1.getItem(0) : dec2.getItem(0);
                var jobs = TerminalJobCoordinator.jobsFor(level, player.getUUID());
                h.assertTrue(fedDirt == 1 && ItemStack.isSameItemSameComponents(placedDirt, siDirtQ2)
                                && player.getInventory().getItem(0).getCount() == 2
                                && jobs.size() == 1 && jobs.getFirst().totalSteps() == 2 && jobs.getFirst().totalBatches() == 2,
                        "Pass3-P2: Indirect Dirt -> Silicon qty=1 with Reactor must feed Quality-2 Dirt and queue 2-step Reactor job"
                                + " (fed=" + fedDirt + ", jobs=" + jobs + ", msg=" + LAST_OVERLAY.get(player.getUUID()) + ")");
                for (var job : jobs) {
                    TerminalJobCoordinator.cancel(level, player.getUUID(), job.jobId());
                }

                // Qty 2 (= 2000 u Silicon) with 2 Quality-2 Dirt -> feeds 2 Quality-2 Dirt and queues 2x soil_separation + 2x silica_electrolysis (4 total batches)
                dec1.setItem(0, ItemStack.EMPTY);
                dec2.setItem(0, ItemStack.EMPTY);
                RouteJobHandler.handle(player, new RouteJobPayload(
                        menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                        TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:silicon", "solid", 2,
                        List.of(new RouteJobPayload.FeedEntry("minecraft:dirt", 2))));
                int fedDirt2 = dec1.getItem(0).getCount() + dec2.getItem(0).getCount();
                var jobs2 = TerminalJobCoordinator.jobsFor(level, player.getUUID());
                h.assertTrue(fedDirt2 == 2 && player.getInventory().getItem(0).isEmpty()
                                && jobs2.size() == 1 && jobs2.getFirst().totalSteps() == 2 && jobs2.getFirst().totalBatches() == 4,
                        "Pass3-P2: Indirect Dirt -> Silicon qty=2 (2000 u) must scale Reactor job to 4 total batches"
                                + " (fed=" + fedDirt2 + ", jobs=" + jobs2 + ", msg=" + LAST_OVERLAY.get(player.getUUID()) + ")");
                for (var job : jobs2) {
                    TerminalJobCoordinator.cancel(level, player.getUUID(), job.jobId());
                }

                // --- Pass 4 P2-A: START_NETWORK_JOB for TargetKind.SUBSTANCE scales 1,000 u per qty minus existing stock ---
                {
                    var silicaKey = SubstanceKey.of("rematter:silica", Phase.SOLID);
                    var soilKey = SubstanceKey.of("rematter:soil", Phase.SOLID);
                    dec1.setItem(0, ItemStack.EMPTY);
                    dec2.setItem(0, ItemStack.EMPTY);
                    player.getInventory().clearContent();

                    // Case 1: qty=2 (2000 u Silica), 0 Silica + 2000 Soil in Drive -> 2 batches of soil_separation
                    var cell2kSoil = new ItemStack(ModContent.MATTER_CELL_4M.get());
                    var inv2kSoil = new dev.latrox.rematter.chemistry.MatterInventory(
                            MatterLimits.CELL_4M, MatterCellData.MAX_TYPES);
                    inv2kSoil.apply(Map.of(), Map.of(soilKey, 2_000L));
                    cell2kSoil.set(MatterCellData.TYPE.get(), MatterCellData.from(inv2kSoil));
                    drive.setItem(drive.cellSlotForBay(0), cell2kSoil);
                    RouteJobHandler.handle(player, new RouteJobPayload(
                            menu.containerId, RouteJobPayload.Action.START_NETWORK_JOB,
                            TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:silica", "solid", 2, List.of()));
                    var netJobsFull = TerminalJobCoordinator.jobsFor(level, player.getUUID());
                    h.assertTrue(netJobsFull.size() == 1 && netJobsFull.getFirst().totalSteps() == 1
                                    && netJobsFull.getFirst().totalBatches() == 2,
                            "Pass4-P2A: START_NETWORK_JOB qty=2 Silica with 2000 Soil must plan 2 soil_separation batches (jobs="
                                    + netJobsFull + ", msg=" + LAST_OVERLAY.get(player.getUUID()) + ")");
                    for (var job : netJobsFull) TerminalJobCoordinator.cancel(level, player.getUUID(), job.jobId());

                    // Case 2: qty=2 (2000 u Silica), 1000 Silica + 1000 Soil in Drive -> only 1 batch needed
                    var cellPartial = new ItemStack(ModContent.MATTER_CELL_4M.get());
                    var invPartial = new dev.latrox.rematter.chemistry.MatterInventory(
                            MatterLimits.CELL_4M, MatterCellData.MAX_TYPES);
                    invPartial.apply(Map.of(), Map.of(silicaKey, 1_000L, soilKey, 1_000L));
                    cellPartial.set(MatterCellData.TYPE.get(), MatterCellData.from(invPartial));
                    drive.setItem(drive.cellSlotForBay(0), cellPartial);
                    RouteJobHandler.handle(player, new RouteJobPayload(
                            menu.containerId, RouteJobPayload.Action.START_NETWORK_JOB,
                            TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:silica", "solid", 2, List.of()));
                    var netJobsPartial = TerminalJobCoordinator.jobsFor(level, player.getUUID());
                    h.assertTrue(netJobsPartial.size() == 1 && netJobsPartial.getFirst().totalSteps() == 1
                                    && netJobsPartial.getFirst().totalBatches() == 1,
                            "Pass4-P2A: START_NETWORK_JOB qty=2 Silica with 1000 Silica + 1000 Soil must plan 1 batch (jobs="
                                    + netJobsPartial + ", msg=" + LAST_OVERLAY.get(player.getUUID()) + ")");
                    for (var job : netJobsPartial) TerminalJobCoordinator.cancel(level, player.getUUID(), job.jobId());

                    // Case 3: qty=2 (2000 u Silica), 2000 Silica already in Drive -> already_stocked, 0 jobs
                    var cellStocked = new ItemStack(ModContent.MATTER_CELL_4M.get());
                    var invStocked = new dev.latrox.rematter.chemistry.MatterInventory(
                            MatterLimits.CELL_4M, MatterCellData.MAX_TYPES);
                    invStocked.apply(Map.of(), Map.of(silicaKey, 2_000L));
                    cellStocked.set(MatterCellData.TYPE.get(), MatterCellData.from(invStocked));
                    drive.setItem(drive.cellSlotForBay(0), cellStocked);
                    LAST_OVERLAY.remove(player.getUUID());
                    RouteJobHandler.handle(player, new RouteJobPayload(
                            menu.containerId, RouteJobPayload.Action.START_NETWORK_JOB,
                            TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:silica", "solid", 2, List.of()));
                    String alreadyMsg = Component.translatable("message.rematter.route.already_stocked", "rematter:silica").getString();
                    h.assertTrue(TerminalJobCoordinator.jobsFor(level, player.getUUID()).isEmpty()
                                    && alreadyMsg.equals(LAST_OVERLAY.get(player.getUUID())),
                            "Pass4-P2A: START_NETWORK_JOB qty=2 Silica with 2000 Silica stocked must report already_stocked and queue 0 jobs (msg="
                                    + LAST_OVERLAY.get(player.getUUID()) + ")");
                }

                // --- Pass 4 P2-B: Client planner -> Server RouteJobHandler end-to-end for mixed & intermediate routes ---
                {
                    // Case 1: Mixed Sand + Dirt -> 2,000 u Silica (client builds combined route -> server feeds both & queues 1x soil_separation)
                    drive.setItem(drive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
                    dec1.setItem(0, ItemStack.EMPTY);
                    dec2.setItem(0, ItemStack.EMPTY);
                    player.getInventory().clearContent();
                    ItemStack mixSandQ1 = new ItemStack(Items.SAND, 1);
                    mixSandQ1.set(QUALITY_FOOD_QUALITY, 1);
                    ItemStack mixDirtQ2 = new ItemStack(Items.DIRT, 1);
                    mixDirtQ2.set(QUALITY_FOOD_QUALITY, 2);
                    player.getInventory().setItem(0, mixSandQ1.copy());
                    player.getInventory().setItem(1, mixDirtQ2.copy());

                    var mixClientCtx = new SynthesisRoutePlanner.Context(
                            reg, dev.latrox.rematter.research.ResearchData.current(),
                            id -> net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(Identifier.parse(id)),
                            id -> net.minecraft.core.registries.BuiltInRegistries.FLUID.containsKey(Identifier.parse(id)),
                            dev.latrox.rematter.chemistry.SynthesisConfig.DEFAULT_MOD_PRIORITY,
                            Map.of(), Map.of("minecraft:sand", 1, "minecraft:dirt", 1),
                            true,
                            id -> dev.latrox.rematter.research.ResearchService.allowsSynthesis(level.getServer(), player.getUUID(), id),
                            key -> dev.latrox.rematter.research.ResearchService.knownSubstances(level.getServer(), player.getUUID()).contains(key),
                            level.dimension().identifier().toString());
                    var mixPlan = SynthesisRoutePlanner.plan(mixClientCtx, TerminalBatchPlanner.TargetKind.SUBSTANCE,
                            "rematter:silica", "solid", 2);
                    var mixRoute = mixPlan.quickRoutes().stream()
                            .filter(SynthesisRoutePlanner.AcquisitionRoute::feedableFromInventory)
                            .findFirst()
                            .orElse(null);
                    h.assertTrue(mixRoute != null && !mixRoute.isPureDecompose() && mixRoute.feedstocks().size() == 2,
                            "Pass4-P2B: Client planner must emit a feedable mixed Sand+Dirt route for 2000 u Silica");
                    List<RouteJobPayload.FeedEntry> mixEntries = mixRoute.feedstocks().stream()
                            .filter(f -> !f.fluid() && f.count() > 0 && f.count() <= RouteJobPayload.FeedEntry.MAX_FEED_COUNT)
                            .limit(RouteJobPayload.MAX_FEEDS)
                            .map(f -> new RouteJobPayload.FeedEntry(f.id(), f.count()))
                            .toList();
                    RouteJobHandler.handle(player, new RouteJobPayload(
                            menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                            TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:silica", "solid", 2, mixEntries));
                    ItemStack d1Mix = dec1.getItem(0);
                    ItemStack d2Mix = dec2.getItem(0);
                    boolean bothPlaced = (ItemStack.isSameItemSameComponents(d1Mix, mixSandQ1) && ItemStack.isSameItemSameComponents(d2Mix, mixDirtQ2))
                            || (ItemStack.isSameItemSameComponents(d1Mix, mixDirtQ2) && ItemStack.isSameItemSameComponents(d2Mix, mixSandQ1));
                    var mixJobs = TerminalJobCoordinator.jobsFor(level, player.getUUID());
                    h.assertTrue(bothPlaced && d1Mix.getCount() == 1 && d2Mix.getCount() == 1
                                    && player.getInventory().getItem(0).isEmpty() && player.getInventory().getItem(1).isEmpty()
                                    && mixJobs.size() == 1 && mixJobs.getFirst().totalSteps() == 1 && mixJobs.getFirst().totalBatches() == 1,
                            "Pass4-P2B: Mixed client Sand+Dirt route must feed both items and queue 1x soil_separation"
                                    + " (d1=" + d1Mix + ", d2=" + d2Mix + ", jobs=" + mixJobs + ", msg=" + LAST_OVERLAY.get(player.getUUID()) + ")");
                    for (var job : mixJobs) TerminalJobCoordinator.cancel(level, player.getUUID(), job.jobId());

                    // Case 2: Intermediate Sand -> 1,000 u Silicon (client emits [sand:1] + silica_electrolysis -> server feeds Sand & queues 1 step)
                    dec1.setItem(0, ItemStack.EMPTY);
                    dec2.setItem(0, ItemStack.EMPTY);
                    player.getInventory().clearContent();
                    player.getInventory().setItem(0, mixSandQ1.copy());
                    var interClientCtx = new SynthesisRoutePlanner.Context(
                            reg, dev.latrox.rematter.research.ResearchData.current(),
                            id -> net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(Identifier.parse(id)),
                            id -> net.minecraft.core.registries.BuiltInRegistries.FLUID.containsKey(Identifier.parse(id)),
                            dev.latrox.rematter.chemistry.SynthesisConfig.DEFAULT_MOD_PRIORITY,
                            Map.of(), Map.of("minecraft:sand", 1),
                            true,
                            id -> dev.latrox.rematter.research.ResearchService.allowsSynthesis(level.getServer(), player.getUUID(), id),
                            key -> dev.latrox.rematter.research.ResearchService.knownSubstances(level.getServer(), player.getUUID()).contains(key),
                            level.dimension().identifier().toString());
                    var interPlan = SynthesisRoutePlanner.plan(interClientCtx, TerminalBatchPlanner.TargetKind.SUBSTANCE,
                            "rematter:silicon", "solid", 1);
                    var interRoute = interPlan.quickRoutes().stream()
                            .filter(SynthesisRoutePlanner.AcquisitionRoute::feedableFromInventory)
                            .findFirst()
                            .orElse(null);
                    h.assertTrue(interRoute != null && interRoute.feedstocks().size() == 1
                                    && interRoute.feedstocks().getFirst().id().equals("minecraft:sand")
                                    && interRoute.feedstocks().getFirst().count() == 1,
                            "Pass4-P2B: Client planner must emit intermediate Sand route for 1000 u Silicon");
                    List<RouteJobPayload.FeedEntry> interEntries = interRoute.feedstocks().stream()
                            .map(f -> new RouteJobPayload.FeedEntry(f.id(), f.count()))
                            .toList();
                    RouteJobHandler.handle(player, new RouteJobPayload(
                            menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                            TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:silicon", "solid", 1, interEntries));
                    ItemStack placedSand = !dec1.getItem(0).isEmpty() ? dec1.getItem(0) : dec2.getItem(0);
                    int totalInterFed = dec1.getItem(0).getCount() + dec2.getItem(0).getCount();
                    var interJobs = TerminalJobCoordinator.jobsFor(level, player.getUUID());
                    h.assertTrue(totalInterFed == 1 && ItemStack.isSameItemSameComponents(placedSand, mixSandQ1)
                                    && player.getInventory().getItem(0).isEmpty()
                                    && interJobs.size() == 1 && interJobs.getFirst().totalSteps() == 1 && interJobs.getFirst().totalBatches() == 1,
                            "Pass4-P2B: Client intermediate Sand -> Silicon route must feed 1 Sand and queue 1-step silica_electrolysis"
                                    + " (fed=" + totalInterFed + ", jobs=" + interJobs + ", msg=" + LAST_OVERLAY.get(player.getUUID()) + ")");
                    for (var job : interJobs) TerminalJobCoordinator.cancel(level, player.getUUID(), job.jobId());

                    // --- Pass 4 OPT: Recomputed Stage-2 leaf deficit prevents over-pulling Dirt after Sand ---
                    dec1.setItem(0, ItemStack.EMPTY);
                    dec2.setItem(0, ItemStack.EMPTY);
                    player.getInventory().clearContent();
                    player.getInventory().setItem(0, mixSandQ1.copy());
                    player.getInventory().setItem(1, mixDirtQ2.copyWithCount(2));
                    RouteJobHandler.handle(player, new RouteJobPayload(
                            menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                            TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:silicon", "solid", 2,
                            List.of(
                                    new RouteJobPayload.FeedEntry("minecraft:sand", 1),
                                    new RouteJobPayload.FeedEntry("minecraft:dirt", 2))));
                    ItemStack optD1 = dec1.getItem(0);
                    ItemStack optD2 = dec2.getItem(0);
                    boolean optPlaced = (ItemStack.isSameItemSameComponents(optD1, mixSandQ1) && ItemStack.isSameItemSameComponents(optD2, mixDirtQ2))
                            || (ItemStack.isSameItemSameComponents(optD1, mixDirtQ2) && ItemStack.isSameItemSameComponents(optD2, mixSandQ1));
                    var optJobs = TerminalJobCoordinator.jobsFor(level, player.getUUID());
                    h.assertTrue(optPlaced && optD1.getCount() == 1 && optD2.getCount() == 1
                                    && player.getInventory().getItem(0).isEmpty()
                                    && player.getInventory().getItem(1).getCount() == 1
                                    && optJobs.size() == 1 && optJobs.getFirst().totalSteps() == 2 && optJobs.getFirst().totalBatches() == 3,
                            "Pass4-OPT: 2000 u Silicon with [sand:1, dirt:2] must pull only 1 Sand + 1 Dirt (leaving 1 Dirt in bag) and queue 3 batches"
                                    + " (d1=" + optD1 + ", d2=" + optD2 + ", bagDirt=" + player.getInventory().getItem(1).getCount()
                                    + ", jobs=" + optJobs + ", msg=" + LAST_OVERLAY.get(player.getUUID()) + ")");
                    for (var job : optJobs) TerminalJobCoordinator.cancel(level, player.getUUID(), job.jobId());

                    // --- Pass 5 P2-A: Oxygen in Drive biases silica_synthesis (115) over soil_separation (105),
                    //     but offered Dirt must still unlock soil_separation cleanly on client -> server ---
                    var oxygenKey = SubstanceKey.of("rematter:oxygen", Phase.GAS);
                    var soilKey5 = SubstanceKey.of("rematter:soil", Phase.SOLID);
                    var cell1kO2 = new ItemStack(ModContent.MATTER_CELL_4M.get());
                    var inv1kO2 = new dev.latrox.rematter.chemistry.MatterInventory(
                            MatterLimits.CELL_4M, MatterCellData.MAX_TYPES);
                    inv1kO2.apply(Map.of(), Map.of(oxygenKey, 1_000L));
                    cell1kO2.set(MatterCellData.TYPE.get(), MatterCellData.from(inv1kO2));
                    drive.setItem(drive.cellSlotForBay(0), cell1kO2);
                    dec1.setItem(0, ItemStack.EMPTY);
                    dec2.setItem(0, ItemStack.EMPTY);
                    player.getInventory().clearContent();
                    player.getInventory().setItem(0, mixDirtQ2.copy());

                    var o2ClientCtx = new SynthesisRoutePlanner.Context(
                            reg, dev.latrox.rematter.research.ResearchData.current(),
                            id -> net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(Identifier.parse(id)),
                            id -> net.minecraft.core.registries.BuiltInRegistries.FLUID.containsKey(Identifier.parse(id)),
                            dev.latrox.rematter.chemistry.SynthesisConfig.DEFAULT_MOD_PRIORITY,
                            Map.of(oxygenKey, 1_000L), Map.of("minecraft:dirt", 1),
                            true,
                            id -> dev.latrox.rematter.research.ResearchService.allowsSynthesis(level.getServer(), player.getUUID(), id),
                            key -> dev.latrox.rematter.research.ResearchService.knownSubstances(level.getServer(), player.getUUID()).contains(key),
                            level.dimension().identifier().toString());
                    var o2Plan = SynthesisRoutePlanner.plan(o2ClientCtx, TerminalBatchPlanner.TargetKind.SUBSTANCE,
                            "rematter:silica", "solid", 1);
                    var o2Route = o2Plan.quickRoutes().stream()
                            .filter(SynthesisRoutePlanner.AcquisitionRoute::feedableFromInventory)
                            .findFirst()
                            .orElse(null);
                    h.assertTrue(o2Route != null && o2Route.feedstocks().size() == 1
                                    && o2Route.feedstocks().getFirst().id().equals("minecraft:dirt")
                                    && o2Route.feedstocks().getFirst().count() == 1,
                            "Pass5-P2A: Client planner must emit Dirt -> soil_separation for 1000 u Silica with 1000 O2 in Drive");
                    List<RouteJobPayload.FeedEntry> o2Entries = o2Route.feedstocks().stream()
                            .map(f -> new RouteJobPayload.FeedEntry(f.id(), f.count()))
                            .toList();
                    RouteJobHandler.handle(player, new RouteJobPayload(
                            menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                            TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:silica", "solid", 1, o2Entries));
                    ItemStack placedO2Dirt = !dec1.getItem(0).isEmpty() ? dec1.getItem(0) : dec2.getItem(0);
                    int fedO2Dirt = dec1.getItem(0).getCount() + dec2.getItem(0).getCount();
                    var o2Jobs = TerminalJobCoordinator.jobsFor(level, player.getUUID());
                    h.assertTrue(fedO2Dirt == 1 && ItemStack.isSameItemSameComponents(placedO2Dirt, mixDirtQ2)
                                    && player.getInventory().getItem(0).isEmpty()
                                    && o2Jobs.size() == 1 && o2Jobs.getFirst().totalSteps() == 1 && o2Jobs.getFirst().totalBatches() == 1,
                            "Pass5-P2A: Dirt -> 1000 u Silica with 1000 O2 in Drive must feed Quality-2 Dirt and queue 1x soil_separation"
                                    + " (fed=" + fedO2Dirt + ", jobs=" + o2Jobs + ", msg=" + LAST_OVERLAY.get(player.getUUID()) + ")");
                    for (var job : o2Jobs) TerminalJobCoordinator.cancel(level, player.getUUID(), job.jobId());

                    // Mixed Sand + Dirt -> 2000 u Silica with 1000 O2 in Drive
                    dec1.setItem(0, ItemStack.EMPTY);
                    dec2.setItem(0, ItemStack.EMPTY);
                    player.getInventory().clearContent();
                    player.getInventory().setItem(0, mixSandQ1.copy());
                    player.getInventory().setItem(1, mixDirtQ2.copy());
                    var o2MixCtx = new SynthesisRoutePlanner.Context(
                            reg, dev.latrox.rematter.research.ResearchData.current(),
                            id -> net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(Identifier.parse(id)),
                            id -> net.minecraft.core.registries.BuiltInRegistries.FLUID.containsKey(Identifier.parse(id)),
                            dev.latrox.rematter.chemistry.SynthesisConfig.DEFAULT_MOD_PRIORITY,
                            Map.of(oxygenKey, 1_000L), Map.of("minecraft:sand", 1, "minecraft:dirt", 1),
                            true,
                            id -> dev.latrox.rematter.research.ResearchService.allowsSynthesis(level.getServer(), player.getUUID(), id),
                            key -> dev.latrox.rematter.research.ResearchService.knownSubstances(level.getServer(), player.getUUID()).contains(key),
                            level.dimension().identifier().toString());
                    var o2MixPlan = SynthesisRoutePlanner.plan(o2MixCtx, TerminalBatchPlanner.TargetKind.SUBSTANCE,
                            "rematter:silica", "solid", 2);
                    var o2MixRoute = o2MixPlan.quickRoutes().stream()
                            .filter(SynthesisRoutePlanner.AcquisitionRoute::feedableFromInventory)
                            .findFirst()
                            .orElse(null);
                    h.assertTrue(o2MixRoute != null && o2MixRoute.feedstocks().size() == 2,
                            "Pass5-P2A: Client planner must emit Sand+Dirt route for 2000 u Silica with 1000 O2 in Drive");
                    List<RouteJobPayload.FeedEntry> o2MixEntries = o2MixRoute.feedstocks().stream()
                            .map(f -> new RouteJobPayload.FeedEntry(f.id(), f.count()))
                            .toList();
                    RouteJobHandler.handle(player, new RouteJobPayload(
                            menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                            TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:silica", "solid", 2, o2MixEntries));
                    ItemStack o2D1 = dec1.getItem(0);
                    ItemStack o2D2 = dec2.getItem(0);
                    boolean o2Both = (ItemStack.isSameItemSameComponents(o2D1, mixSandQ1) && ItemStack.isSameItemSameComponents(o2D2, mixDirtQ2))
                            || (ItemStack.isSameItemSameComponents(o2D1, mixDirtQ2) && ItemStack.isSameItemSameComponents(o2D2, mixSandQ1));
                    var o2MixJobs = TerminalJobCoordinator.jobsFor(level, player.getUUID());
                    h.assertTrue(o2Both && o2D1.getCount() == 1 && o2D2.getCount() == 1
                                    && player.getInventory().getItem(0).isEmpty() && player.getInventory().getItem(1).isEmpty()
                                    && o2MixJobs.size() == 1 && o2MixJobs.getFirst().totalSteps() == 1 && o2MixJobs.getFirst().totalBatches() == 1,
                            "Pass5-P2A: Mixed Sand+Dirt -> 2000 u Silica with 1000 O2 must feed both items and queue 1x soil_separation"
                                    + " (d1=" + o2D1 + ", d2=" + o2D2 + ", jobs=" + o2MixJobs + ", msg=" + LAST_OVERLAY.get(player.getUUID()) + ")");
                    for (var job : o2MixJobs) TerminalJobCoordinator.cancel(level, player.getUUID(), job.jobId());

                    // --- Pass 5 P2-B: Unified stock balance for 2x Coarse Dirt with 1000 Soil + 1000 O2 in Drive ---
                    var cellSoilO2 = new ItemStack(ModContent.MATTER_CELL_4M.get());
                    var invSoilO2 = new dev.latrox.rematter.chemistry.MatterInventory(
                            MatterLimits.CELL_4M, MatterCellData.MAX_TYPES);
                    invSoilO2.apply(Map.of(), Map.of(soilKey5, 1_000L, oxygenKey, 1_000L));
                    cellSoilO2.set(MatterCellData.TYPE.get(), MatterCellData.from(invSoilO2));
                    drive.setItem(drive.cellSlotForBay(0), cellSoilO2);
                    dec1.setItem(0, ItemStack.EMPTY);
                    dec2.setItem(0, ItemStack.EMPTY);
                    player.getInventory().clearContent();

                    // Without Dirt in bag: START_NETWORK_JOB must NOT start an incomplete job
                    RouteJobHandler.handle(player, new RouteJobPayload(
                            menu.containerId, RouteJobPayload.Action.START_NETWORK_JOB,
                            TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM, "minecraft:coarse_dirt", "", 2, List.of()));
                    h.assertTrue(TerminalJobCoordinator.jobsFor(level, player.getUUID()).isEmpty(),
                            "Pass5-P2B: 2x Coarse Dirt with only 1000 Soil + 1000 O2 and no Dirt must queue 0 jobs");

                    // With 1 Quality-2 Dirt in bag: client -> server feeds 1 Dirt and queues 1x soil_separation + 2x coarse_dirt (2 steps, 3 batches)
                    player.getInventory().setItem(0, mixDirtQ2.copy());
                    var cdClientCtx = new SynthesisRoutePlanner.Context(
                            reg, dev.latrox.rematter.research.ResearchData.current(),
                            id -> net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(Identifier.parse(id)),
                            id -> net.minecraft.core.registries.BuiltInRegistries.FLUID.containsKey(Identifier.parse(id)),
                            dev.latrox.rematter.chemistry.SynthesisConfig.DEFAULT_MOD_PRIORITY,
                            Map.of(soilKey5, 1_000L, oxygenKey, 1_000L), Map.of("minecraft:dirt", 1),
                            true,
                            id -> dev.latrox.rematter.research.ResearchService.allowsSynthesis(level.getServer(), player.getUUID(), id),
                            key -> dev.latrox.rematter.research.ResearchService.knownSubstances(level.getServer(), player.getUUID()).contains(key),
                            level.dimension().identifier().toString());
                    var cdPlan = SynthesisRoutePlanner.plan(cdClientCtx, TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM,
                            "minecraft:coarse_dirt", "", 2);
                    var cdRoute = cdPlan.quickRoutes().stream()
                            .filter(SynthesisRoutePlanner.AcquisitionRoute::feedableFromInventory)
                            .findFirst()
                            .orElse(null);
                    h.assertTrue(cdRoute != null && cdRoute.feedstocks().size() == 1
                                    && cdRoute.feedstocks().getFirst().id().equals("minecraft:dirt")
                                    && cdRoute.feedstocks().getFirst().count() == 1,
                            "Pass5-P2B: Client planner must emit [dirt:1] + soil_separation + coarse_dirt with 1000 Soil + 1000 O2 in Drive");
                    List<RouteJobPayload.FeedEntry> cdEntries = cdRoute.feedstocks().stream()
                            .map(f -> new RouteJobPayload.FeedEntry(f.id(), f.count()))
                            .toList();
                    RouteJobHandler.handle(player, new RouteJobPayload(
                            menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                            TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM, "minecraft:coarse_dirt", "", 2, cdEntries));
                    ItemStack placedCdDirt = !dec1.getItem(0).isEmpty() ? dec1.getItem(0) : dec2.getItem(0);
                    int fedCdDirt = dec1.getItem(0).getCount() + dec2.getItem(0).getCount();
                    var cdJobs = TerminalJobCoordinator.jobsFor(level, player.getUUID());
                    h.assertTrue(fedCdDirt == 1 && ItemStack.isSameItemSameComponents(placedCdDirt, mixDirtQ2)
                                    && player.getInventory().getItem(0).isEmpty()
                                    && cdJobs.size() == 1 && cdJobs.getFirst().totalSteps() == 2 && cdJobs.getFirst().totalBatches() == 3,
                            "Pass5-P2B: 2x Coarse Dirt with 1000 Soil + 1000 O2 + 1 Quality-2 Dirt must feed Dirt and queue 2 steps / 3 batches"
                                    + " (fed=" + fedCdDirt + ", jobs=" + cdJobs + ", msg=" + LAST_OVERLAY.get(player.getUUID()) + ")");
                    for (var job : cdJobs) TerminalJobCoordinator.cancel(level, player.getUUID(), job.jobId());

                    // --- Pass 6 P2-A: 3 Glass with 500 Silica + 2000 Mineral Mix in Drive and 5 Quality-1 Coarse Dirt ---
                    //     Client offers all 5 Coarse Dirt, server must pull ONLY 1 (leaving 4 in bag) and queue 2x mineral_separation + 3x glass
                    var silicaKey6 = SubstanceKey.of("rematter:silica", Phase.SOLID);
                    var mineralKey6 = SubstanceKey.of("rematter:mineral_mix", Phase.SOLID);
                    var cellGlassMin = new ItemStack(ModContent.MATTER_CELL_4M.get());
                    var invGlassMin = new dev.latrox.rematter.chemistry.MatterInventory(
                            MatterLimits.CELL_4M, MatterCellData.MAX_TYPES);
                    invGlassMin.apply(Map.of(), Map.of(silicaKey6, 500L, mineralKey6, 2_000L));
                    cellGlassMin.set(MatterCellData.TYPE.get(), MatterCellData.from(invGlassMin));
                    drive.setItem(drive.cellSlotForBay(0), cellGlassMin);
                    dec1.setItem(0, ItemStack.EMPTY);
                    dec2.setItem(0, ItemStack.EMPTY);
                    player.getInventory().clearContent();
                    ItemStack coarseQ1 = new ItemStack(Items.COARSE_DIRT, 5);
                    coarseQ1.set(QUALITY_FOOD_QUALITY, 1);
                    player.getInventory().setItem(0, coarseQ1.copy());
                    var glassClientCtx = new SynthesisRoutePlanner.Context(
                            reg, dev.latrox.rematter.research.ResearchData.current(),
                            id -> net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(Identifier.parse(id)),
                            id -> net.minecraft.core.registries.BuiltInRegistries.FLUID.containsKey(Identifier.parse(id)),
                            dev.latrox.rematter.chemistry.SynthesisConfig.DEFAULT_MOD_PRIORITY,
                            Map.of(silicaKey6, 500L, mineralKey6, 2_000L), Map.of("minecraft:coarse_dirt", 5),
                            true,
                            id -> dev.latrox.rematter.research.ResearchService.allowsSynthesis(level.getServer(), player.getUUID(), id),
                            key -> dev.latrox.rematter.research.ResearchService.knownSubstances(level.getServer(), player.getUUID()).contains(key),
                            level.dimension().identifier().toString());
                    var glassPlan = SynthesisRoutePlanner.plan(glassClientCtx, TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM,
                            "minecraft:glass", "", 3);
                    var glassRoute = glassPlan.quickRoutes().stream()
                            .filter(SynthesisRoutePlanner.AcquisitionRoute::feedableFromInventory)
                            .findFirst()
                            .orElse(null);
                    h.assertTrue(glassRoute != null && glassRoute.feedstocks().size() == 1
                                    && glassRoute.feedstocks().getFirst().id().equals("minecraft:coarse_dirt")
                                    && glassRoute.feedstocks().getFirst().count() == 5,
                            "Pass6-P2A: Client planner must offer 5 Coarse Dirt for 3 Glass with 500 Silica + 2000 Mineral Mix");
                    List<RouteJobPayload.FeedEntry> glassEntries = glassRoute.feedstocks().stream()
                            .map(f -> new RouteJobPayload.FeedEntry(f.id(), f.count()))
                            .toList();
                    RouteJobHandler.handle(player, new RouteJobPayload(
                            menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                            TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM, "minecraft:glass", "", 3, glassEntries));
                    ItemStack placedCoarse = !dec1.getItem(0).isEmpty() ? dec1.getItem(0) : dec2.getItem(0);
                    int fedCoarse = dec1.getItem(0).getCount() + dec2.getItem(0).getCount();
                    var glassJobs = TerminalJobCoordinator.jobsFor(level, player.getUUID());
                    h.assertTrue(fedCoarse == 1 && ItemStack.isSameItemSameComponents(placedCoarse, coarseQ1)
                                    && player.getInventory().getItem(0).getCount() == 4
                                    && glassJobs.size() == 1 && glassJobs.getFirst().totalSteps() == 2 && glassJobs.getFirst().totalBatches() == 5,
                            "Pass6-P2A: Server must pull ONLY 1 Coarse Dirt (leaving 4 in bag) and queue 2x mineral_separation + 3x glass"
                                    + " (fed=" + fedCoarse + ", bag=" + player.getInventory().getItem(0).getCount()
                                    + ", jobs=" + glassJobs + ", msg=" + LAST_OVERLAY.get(player.getUUID()) + ")");
                    for (var job : glassJobs) TerminalJobCoordinator.cancel(level, player.getUUID(), job.jobId());

                    // --- Pass 6 P2-B: 2000 u Silica with 1000 Silicon + 2000 Oxygen in Drive and 2 Quality-2 Dirt ---
                    //     Full 2-batch soil_separation must beat partially-covered silica_synthesis (1000 Silicon < 2000 needed)
                    var siliconKey6 = SubstanceKey.of("rematter:silicon", Phase.SOLID);
                    var cellSiO2 = new ItemStack(ModContent.MATTER_CELL_4M.get());
                    var invSiO2 = new dev.latrox.rematter.chemistry.MatterInventory(
                            MatterLimits.CELL_4M, MatterCellData.MAX_TYPES);
                    invSiO2.apply(Map.of(), Map.of(siliconKey6, 1_000L, oxygenKey, 2_000L));
                    cellSiO2.set(MatterCellData.TYPE.get(), MatterCellData.from(invSiO2));
                    drive.setItem(drive.cellSlotForBay(0), cellSiO2);
                    dec1.setItem(0, ItemStack.EMPTY);
                    dec2.setItem(0, ItemStack.EMPTY);
                    player.getInventory().clearContent();
                    player.getInventory().setItem(0, mixDirtQ2.copyWithCount(2));
                    var siO2ClientCtx = new SynthesisRoutePlanner.Context(
                            reg, dev.latrox.rematter.research.ResearchData.current(),
                            id -> net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(Identifier.parse(id)),
                            id -> net.minecraft.core.registries.BuiltInRegistries.FLUID.containsKey(Identifier.parse(id)),
                            dev.latrox.rematter.chemistry.SynthesisConfig.DEFAULT_MOD_PRIORITY,
                            Map.of(siliconKey6, 1_000L, oxygenKey, 2_000L), Map.of("minecraft:dirt", 2),
                            true,
                            id -> dev.latrox.rematter.research.ResearchService.allowsSynthesis(level.getServer(), player.getUUID(), id),
                            key -> dev.latrox.rematter.research.ResearchService.knownSubstances(level.getServer(), player.getUUID()).contains(key),
                            level.dimension().identifier().toString());
                    var siO2Plan = SynthesisRoutePlanner.plan(siO2ClientCtx, TerminalBatchPlanner.TargetKind.SUBSTANCE,
                            "rematter:silica", "solid", 2);
                    var siO2Route = siO2Plan.quickRoutes().stream()
                            .filter(SynthesisRoutePlanner.AcquisitionRoute::feedableFromInventory)
                            .findFirst()
                            .orElse(null);
                    h.assertTrue(siO2Route != null && siO2Route.feedstocks().size() == 1
                                    && siO2Route.feedstocks().getFirst().id().equals("minecraft:dirt")
                                    && siO2Route.feedstocks().getFirst().count() == 2,
                            "Pass6-P2B: Client planner must emit [dirt:2] for 2000 u Silica with 1000 Silicon + 2000 O2");
                    List<RouteJobPayload.FeedEntry> siO2Entries = siO2Route.feedstocks().stream()
                            .map(f -> new RouteJobPayload.FeedEntry(f.id(), f.count()))
                            .toList();
                    RouteJobHandler.handle(player, new RouteJobPayload(
                            menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                            TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:silica", "solid", 2, siO2Entries));
                    ItemStack placedSiO2Dirt = !dec1.getItem(0).isEmpty() ? dec1.getItem(0) : dec2.getItem(0);
                    int fedSiO2Dirt = dec1.getItem(0).getCount() + dec2.getItem(0).getCount();
                    var siO2Jobs = TerminalJobCoordinator.jobsFor(level, player.getUUID());
                    h.assertTrue(fedSiO2Dirt == 2 && ItemStack.isSameItemSameComponents(placedSiO2Dirt, mixDirtQ2)
                                    && player.getInventory().getItem(0).isEmpty()
                                    && siO2Jobs.size() == 1 && siO2Jobs.getFirst().totalSteps() == 1 && siO2Jobs.getFirst().totalBatches() == 2,
                            "Pass6-P2B: 2000 u Silica with 1000 Silicon + 2000 O2 + 2 Quality-2 Dirt must feed 2 Dirt and queue 2x soil_separation"
                                    + " (fed=" + fedSiO2Dirt + ", jobs=" + siO2Jobs + ", msg=" + LAST_OVERLAY.get(player.getUUID()) + ")");
                    for (var job : siO2Jobs) TerminalJobCoordinator.cancel(level, player.getUUID(), job.jobId());

                    // --- Pass 6 P2-C: 114 Redstone Blocks (1,026,000 Arcanium + 1,026,000 Silica) with 1,026,000 Arcanium + 1,024,000 Soil ---
                    //     Base plan without Sand exceeds MAX_STEP_BATCHES (1026 > 1024), but 2 Sand brings it to 1024 <= 1024; 1 Sand must still fail
                    String redstoneFamily = dev.latrox.rematter.research.ResearchData.current()
                            .forItem("minecraft:redstone_block").orElseThrow().id();
                    dev.latrox.rematter.research.ResearchService.adminGrant(level.getServer(), player.getUUID(), redstoneFamily);
                    var arcaniumKey6 = SubstanceKey.of("rematter:arcanium", Phase.SOLID);
                    var cellRedstone = new ItemStack(ModContent.MATTER_CELL_4M.get());
                    var invRedstone = new dev.latrox.rematter.chemistry.MatterInventory(
                            MatterLimits.CELL_4M, MatterCellData.MAX_TYPES);
                    invRedstone.apply(Map.of(), Map.of(arcaniumKey6, 1_026_000L, soilKey5, 1_024_000L));
                    cellRedstone.set(MatterCellData.TYPE.get(), MatterCellData.from(invRedstone));
                    drive.setItem(drive.cellSlotForBay(0), cellRedstone);

                    // Negative: 1 Sand leaves 1,025 soil_separation batches (> 1024) -> must reject with zero pull and zero jobs
                    dec1.setItem(0, ItemStack.EMPTY);
                    dec2.setItem(0, ItemStack.EMPTY);
                    player.getInventory().clearContent();
                    player.getInventory().setItem(0, mixSandQ1.copyWithCount(1));
                    RouteJobHandler.handle(player, new RouteJobPayload(
                            menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                            TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM, "minecraft:redstone_block", "", 114,
                            List.of(new RouteJobPayload.FeedEntry("minecraft:sand", 1))));
                    h.assertTrue(dec1.getItem(0).isEmpty() && dec2.getItem(0).isEmpty()
                                    && player.getInventory().getItem(0).getCount() == 1
                                    && TerminalJobCoordinator.jobsFor(level, player.getUUID()).isEmpty(),
                            "Pass6-P2C: 114 Redstone Blocks with only 1 Sand (1025 batches > 1024) must reject with zero pull (msg="
                                    + LAST_OVERLAY.get(player.getUUID()) + ")");

                    // Positive: 2 Sand reduces soil_separation to exact 1,024 batches -> client + server must accept and queue 2 steps / 1138 batches
                    player.getInventory().setItem(0, mixSandQ1.copyWithCount(2));
                    var rsClientCtx = new SynthesisRoutePlanner.Context(
                            reg, dev.latrox.rematter.research.ResearchData.current(),
                            id -> net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(Identifier.parse(id)),
                            id -> net.minecraft.core.registries.BuiltInRegistries.FLUID.containsKey(Identifier.parse(id)),
                            dev.latrox.rematter.chemistry.SynthesisConfig.DEFAULT_MOD_PRIORITY,
                            Map.of(arcaniumKey6, 1_026_000L, soilKey5, 1_024_000L), Map.of("minecraft:sand", 2),
                            true,
                            id -> dev.latrox.rematter.research.ResearchService.allowsSynthesis(level.getServer(), player.getUUID(), id),
                            key -> dev.latrox.rematter.research.ResearchService.knownSubstances(level.getServer(), player.getUUID()).contains(key),
                            level.dimension().identifier().toString());
                    var rsPlan = SynthesisRoutePlanner.plan(rsClientCtx, TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM,
                            "minecraft:redstone_block", "", 114);
                    var rsRoute = rsPlan.quickRoutes().stream()
                            .filter(SynthesisRoutePlanner.AcquisitionRoute::feedableFromInventory)
                            .findFirst()
                            .orElse(null);
                    h.assertTrue(rsRoute != null && rsRoute.feedstocks().size() == 1
                                    && rsRoute.feedstocks().getFirst().id().equals("minecraft:sand")
                                    && rsRoute.feedstocks().getFirst().count() == 2,
                            "Pass6-P2C: Client planner must emit [sand:2] + 1024x soil_separation + 114x redstone_block");
                    List<RouteJobPayload.FeedEntry> rsEntries = rsRoute.feedstocks().stream()
                            .map(f -> new RouteJobPayload.FeedEntry(f.id(), f.count()))
                            .toList();
                    RouteJobHandler.handle(player, new RouteJobPayload(
                            menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                            TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM, "minecraft:redstone_block", "", 114, rsEntries));
                    ItemStack placedRsSand = !dec1.getItem(0).isEmpty() ? dec1.getItem(0) : dec2.getItem(0);
                    int fedRsSand = dec1.getItem(0).getCount() + dec2.getItem(0).getCount();
                    var rsJobs = TerminalJobCoordinator.jobsFor(level, player.getUUID());
                    h.assertTrue(fedRsSand == 2 && ItemStack.isSameItemSameComponents(placedRsSand, mixSandQ1)
                                    && player.getInventory().getItem(0).isEmpty()
                                    && rsJobs.size() == 1 && rsJobs.getFirst().totalSteps() == 2 && rsJobs.getFirst().totalBatches() == 1_138,
                            "Pass6-P2C: 114 Redstone Blocks with 2 Quality-1 Sand must feed 2 Sand and queue 1024 + 114 = 1138 batches"
                                    + " (fed=" + fedRsSand + ", jobs=" + rsJobs + ", msg=" + LAST_OVERLAY.get(player.getUUID()) + ")");
                    for (var job : rsJobs) TerminalJobCoordinator.cancel(level, player.getUUID(), job.jobId());

                    // --- Pass 7 P2-B: Pure direct SUBSTANCE feed trims redundant Sand when Sandstone alone covers 4,000 u Silica ---
                    ItemStack sandstoneQ2 = new ItemStack(Items.SANDSTONE, 1);
                    sandstoneQ2.set(QUALITY_FOOD_QUALITY, 2);
                    ItemStack sandstoneQ3 = new ItemStack(Items.SANDSTONE, 1);
                    sandstoneQ3.set(QUALITY_FOOD_QUALITY, 3);
                    ItemStack sandQ2Single = new ItemStack(Items.SAND, 1);
                    sandQ2Single.set(QUALITY_FOOD_QUALITY, 2);

                    var direct4kCtx = new SynthesisRoutePlanner.Context(
                            reg, dev.latrox.rematter.research.ResearchData.current(),
                            id -> net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(Identifier.parse(id)),
                            id -> net.minecraft.core.registries.BuiltInRegistries.FLUID.containsKey(Identifier.parse(id)),
                            dev.latrox.rematter.chemistry.SynthesisConfig.DEFAULT_MOD_PRIORITY,
                            Map.of(), Map.of("minecraft:sand", 1, "minecraft:sandstone", 1),
                            true,
                            id -> dev.latrox.rematter.research.ResearchService.allowsSynthesis(level.getServer(), player.getUUID(), id),
                            key -> dev.latrox.rematter.research.ResearchService.knownSubstances(level.getServer(), player.getUUID()).contains(key),
                            level.dimension().identifier().toString());
                    var direct4kPlan = SynthesisRoutePlanner.plan(direct4kCtx, TerminalBatchPlanner.TargetKind.SUBSTANCE,
                            "rematter:silica", "solid", 4);
                    var direct4kRoute = direct4kPlan.quickRoutes().stream()
                            .filter(SynthesisRoutePlanner.AcquisitionRoute::feedableFromInventory)
                            .findFirst()
                            .orElse(null);
                    h.assertTrue(direct4kRoute != null && direct4kRoute.isPureDecompose() && direct4kRoute.feedstocks().size() == 2,
                            "Pass7-P2B: Client planner must emit [sand:1, sandstone:1] direct route for 4000 u Silica");
                    List<RouteJobPayload.FeedEntry> direct4kEntries = direct4kRoute.feedstocks().stream()
                            .map(f -> new RouteJobPayload.FeedEntry(f.id(), f.count()))
                            .toList();

                    // Case 1: Two free Decomposers -> must place ONLY 1 Quality-2 Sandstone, keep Sand in bag, 0 jobs
                    drive.setItem(drive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
                    dec1.setItem(0, ItemStack.EMPTY);
                    dec2.setItem(0, ItemStack.EMPTY);
                    player.getInventory().clearContent();
                    player.getInventory().setItem(0, mixSandQ1.copy());
                    player.getInventory().setItem(1, sandstoneQ2.copy());
                    RouteJobHandler.handle(player, new RouteJobPayload(
                            menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                            TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:silica", "solid", 4, direct4kEntries));
                    ItemStack placed4kTwo = !dec1.getItem(0).isEmpty() ? dec1.getItem(0) : dec2.getItem(0);
                    int fed4kTwo = dec1.getItem(0).getCount() + dec2.getItem(0).getCount();
                    h.assertTrue(fed4kTwo == 1 && ItemStack.isSameItemSameComponents(placed4kTwo, sandstoneQ2)
                                    && ItemStack.isSameItemSameComponents(player.getInventory().getItem(0), mixSandQ1)
                                    && player.getInventory().getItem(0).getCount() == 1
                                    && player.getInventory().getItem(1).isEmpty()
                                    && TerminalJobCoordinator.jobsFor(level, player.getUUID()).isEmpty(),
                            "Pass7-P2B (2 Decomposers): 4000 u Silica with [sand:1, sandstone:1] must feed ONLY 1 Sandstone, keep Sand in bag, 0 jobs"
                                    + " (fed=" + fed4kTwo + ", placed=" + placed4kTwo + ", bag0=" + player.getInventory().getItem(0) + ")");

                    // Case 2: Only ONE free Decomposer (dec2 occupied by unrelated 64 Cobblestone) -> still feeds ONLY 1 Sandstone, keeps Sand, 0 jobs
                    dec1.setItem(0, ItemStack.EMPTY);
                    dec2.setItem(0, new ItemStack(Items.COBBLESTONE, 64));
                    player.getInventory().clearContent();
                    player.getInventory().setItem(0, mixSandQ1.copy());
                    player.getInventory().setItem(1, sandstoneQ2.copy());
                    RouteJobHandler.handle(player, new RouteJobPayload(
                            menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                            TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:silica", "solid", 4, direct4kEntries));
                    h.assertTrue(dec1.getItem(0).getCount() == 1 && ItemStack.isSameItemSameComponents(dec1.getItem(0), sandstoneQ2)
                                    && ItemStack.isSameItemSameComponents(player.getInventory().getItem(0), mixSandQ1)
                                    && player.getInventory().getItem(0).getCount() == 1
                                    && player.getInventory().getItem(1).isEmpty()
                                    && TerminalJobCoordinator.jobsFor(level, player.getUUID()).isEmpty(),
                            "Pass7-P2B (1 Decomposer): 4000 u Silica with [sand:1, sandstone:1] must feed ONLY 1 Sandstone, keep Sand in bag, 0 jobs"
                                    + " (dec1=" + dec1.getItem(0) + ", bag0=" + player.getInventory().getItem(0) + ")");

                    // Case 3: Negative control with only 1 Sand for 4000 u Silica -> zero pull, zero jobs
                    dec1.setItem(0, ItemStack.EMPTY);
                    player.getInventory().clearContent();
                    player.getInventory().setItem(0, mixSandQ1.copy());
                    RouteJobHandler.handle(player, new RouteJobPayload(
                            menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                            TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:silica", "solid", 4,
                            List.of(new RouteJobPayload.FeedEntry("minecraft:sand", 1))));
                    h.assertTrue(dec1.getItem(0).isEmpty()
                                    && player.getInventory().getItem(0).getCount() == 1
                                    && TerminalJobCoordinator.jobsFor(level, player.getUUID()).isEmpty(),
                            "Pass7-P2B negative: Only 1 Sand for 4000 u Silica must reject with zero pull and zero jobs");

                    // --- Pass 7 P2-A: 3000 u Silicon with 1000 Soil in Drive, ONLY 1 free Decomposer (dec2 blocked),
                    //     1 Sand Q1 + 1 Sand Q2 + 1 Sandstone Q3 -> must skip unplacable 2 Sand qualities, place 1 Sandstone Q3,
                    //     keep BOTH Sand Q1 and Sand Q2 in bag, and queue 3x silica_electrolysis (1 step, 3 batches) ---
                    var cell1kSoil = new ItemStack(ModContent.MATTER_CELL_4M.get());
                    var inv1kSoil = new dev.latrox.rematter.chemistry.MatterInventory(
                            MatterLimits.CELL_4M, MatterCellData.MAX_TYPES);
                    inv1kSoil.apply(Map.of(), Map.of(soilKey5, 1_000L));
                    cell1kSoil.set(MatterCellData.TYPE.get(), MatterCellData.from(inv1kSoil));
                    drive.setItem(drive.cellSlotForBay(0), cell1kSoil);
                    dec1.setItem(0, ItemStack.EMPTY);
                    dec2.setItem(0, new ItemStack(Items.COBBLESTONE, 64));
                    player.getInventory().clearContent();
                    player.getInventory().setItem(0, mixSandQ1.copy());
                    player.getInventory().setItem(1, sandQ2Single.copy());
                    player.getInventory().setItem(2, sandstoneQ3.copy());

                    var si3kCtx = new SynthesisRoutePlanner.Context(
                            reg, dev.latrox.rematter.research.ResearchData.current(),
                            id -> net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(Identifier.parse(id)),
                            id -> net.minecraft.core.registries.BuiltInRegistries.FLUID.containsKey(Identifier.parse(id)),
                            dev.latrox.rematter.chemistry.SynthesisConfig.DEFAULT_MOD_PRIORITY,
                            Map.of(soilKey5, 1_000L), Map.of("minecraft:sand", 2, "minecraft:sandstone", 1),
                            true,
                            id -> dev.latrox.rematter.research.ResearchService.allowsSynthesis(level.getServer(), player.getUUID(), id),
                            key -> dev.latrox.rematter.research.ResearchService.knownSubstances(level.getServer(), player.getUUID()).contains(key),
                            level.dimension().identifier().toString());
                    var si3kPlan = SynthesisRoutePlanner.plan(si3kCtx, TerminalBatchPlanner.TargetKind.SUBSTANCE,
                            "rematter:silicon", "solid", 3);
                    var si3kRoute = si3kPlan.quickRoutes().stream()
                            .filter(SynthesisRoutePlanner.AcquisitionRoute::feedableFromInventory)
                            .findFirst()
                            .orElse(null);
                    h.assertTrue(si3kRoute != null && si3kRoute.feedstocks().size() == 2
                                    && si3kRoute.feedstocks().get(0).id().equals("minecraft:sand")
                                    && si3kRoute.feedstocks().get(0).count() == 2
                                    && si3kRoute.feedstocks().get(1).id().equals("minecraft:sandstone")
                                    && si3kRoute.feedstocks().get(1).count() == 1,
                            "Pass7-P2A: Client planner must emit [sand:2, sandstone:1] for 3000 u Silicon with 1000 Soil");
                    List<RouteJobPayload.FeedEntry> si3kEntries = si3kRoute.feedstocks().stream()
                            .map(f -> new RouteJobPayload.FeedEntry(f.id(), f.count()))
                            .toList();
                    RouteJobHandler.handle(player, new RouteJobPayload(
                            menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                            TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:silicon", "solid", 3, si3kEntries));
                    var si3kJobs = TerminalJobCoordinator.jobsFor(level, player.getUUID());
                    h.assertTrue(dec1.getItem(0).getCount() == 1 && ItemStack.isSameItemSameComponents(dec1.getItem(0), sandstoneQ3)
                                    && ItemStack.isSameItemSameComponents(player.getInventory().getItem(0), mixSandQ1)
                                    && player.getInventory().getItem(0).getCount() == 1
                                    && ItemStack.isSameItemSameComponents(player.getInventory().getItem(1), sandQ2Single)
                                    && player.getInventory().getItem(1).getCount() == 1
                                    && player.getInventory().getItem(2).isEmpty()
                                    && si3kJobs.size() == 1 && si3kJobs.getFirst().totalSteps() == 1 && si3kJobs.getFirst().totalBatches() == 3,
                            "Pass7-P2A: With 1 free Decomposer, server must fall back to Sandstone Q3, keep both Sand qualities in bag, and queue 3x silica_electrolysis"
                                    + " (dec1=" + dec1.getItem(0) + ", bag0=" + player.getInventory().getItem(0)
                                    + ", bag1=" + player.getInventory().getItem(1) + ", jobs=" + si3kJobs + ", msg=" + LAST_OVERLAY.get(player.getUUID()) + ")");
                    for (var job : si3kJobs) TerminalJobCoordinator.cancel(level, player.getUUID(), job.jobId());
                    dec2.setItem(0, ItemStack.EMPTY);

                    // --- Pass 8 P2-A: 3000 u Silica, 2000 Soil in Drive, 1 Reactor, ONLY 1 free Decomposer (dec2 blocked),
                    //     1 Sand Q1 + 1 Sand Q2 -> must feed 1 Sand into dec1, keep the other Sand quality in bag, queue 2x soil_separation ---
                    var cell2kSoil8 = new ItemStack(ModContent.MATTER_CELL_4M.get());
                    var inv2kSoil8 = new dev.latrox.rematter.chemistry.MatterInventory(
                            MatterLimits.CELL_4M, MatterCellData.MAX_TYPES);
                    inv2kSoil8.apply(Map.of(), Map.of(soilKey5, 2_000L));
                    cell2kSoil8.set(MatterCellData.TYPE.get(), MatterCellData.from(inv2kSoil8));
                    drive.setItem(drive.cellSlotForBay(0), cell2kSoil8);
                    dec1.setItem(0, ItemStack.EMPTY);
                    dec2.setItem(0, new ItemStack(Items.COBBLESTONE, 64));
                    player.getInventory().clearContent();
                    player.getInventory().setItem(0, mixSandQ1.copy());
                    player.getInventory().setItem(1, sandQ2Single.copy());
                    var p8aCtx = new SynthesisRoutePlanner.Context(
                            reg, dev.latrox.rematter.research.ResearchData.current(),
                            id -> net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(Identifier.parse(id)),
                            id -> net.minecraft.core.registries.BuiltInRegistries.FLUID.containsKey(Identifier.parse(id)),
                            dev.latrox.rematter.chemistry.SynthesisConfig.DEFAULT_MOD_PRIORITY,
                            Map.of(soilKey5, 2_000L), Map.of("minecraft:sand", 2),
                            true,
                            id -> dev.latrox.rematter.research.ResearchService.allowsSynthesis(level.getServer(), player.getUUID(), id),
                            key -> dev.latrox.rematter.research.ResearchService.knownSubstances(level.getServer(), player.getUUID()).contains(key),
                            level.dimension().identifier().toString());
                    var p8aPlan = SynthesisRoutePlanner.plan(p8aCtx, TerminalBatchPlanner.TargetKind.SUBSTANCE,
                            "rematter:silica", "solid", 3);
                    var p8aRoute = p8aPlan.quickRoutes().stream()
                            .filter(SynthesisRoutePlanner.AcquisitionRoute::feedableFromInventory)
                            .findFirst()
                            .orElse(null);
                    h.assertTrue(p8aRoute != null && p8aRoute.feedstocks().size() == 1
                                    && p8aRoute.feedstocks().getFirst().id().equals("minecraft:sand")
                                    && p8aRoute.feedstocks().getFirst().count() == 2,
                            "Pass8-P2A: Client planner must emit [sand:2] for 3000 u Silica with 2000 Soil");
                    List<RouteJobPayload.FeedEntry> p8aEntries = p8aRoute.feedstocks().stream()
                            .map(f -> new RouteJobPayload.FeedEntry(f.id(), f.count()))
                            .toList();
                    RouteJobHandler.handle(player, new RouteJobPayload(
                            menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                            TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:silica", "solid", 3, p8aEntries));
                    ItemStack p8aPlaced = dec1.getItem(0);
                    ItemStack p8aBag0 = player.getInventory().getItem(0);
                    ItemStack p8aBag1 = player.getInventory().getItem(1);
                    boolean p8aExactSplit = (ItemStack.isSameItemSameComponents(p8aPlaced, mixSandQ1) && p8aBag0.isEmpty()
                                    && ItemStack.isSameItemSameComponents(p8aBag1, sandQ2Single) && p8aBag1.getCount() == 1)
                            || (ItemStack.isSameItemSameComponents(p8aPlaced, sandQ2Single) && p8aBag1.isEmpty()
                                    && ItemStack.isSameItemSameComponents(p8aBag0, mixSandQ1) && p8aBag0.getCount() == 1);
                    var p8aJobs = TerminalJobCoordinator.jobsFor(level, player.getUUID());
                    h.assertTrue(p8aPlaced.getCount() == 1 && p8aExactSplit
                                    && p8aJobs.size() == 1 && p8aJobs.getFirst().totalSteps() == 1 && p8aJobs.getFirst().totalBatches() == 2,
                            "Pass8-P2A: With 1 free Decomposer, 3000 u Silica + 2000 Soil + [sand:2 (Q1+Q2)] must feed 1 Sand and queue 2x soil_separation"
                                    + " (dec1=" + p8aPlaced + ", bag0=" + p8aBag0 + ", bag1=" + p8aBag1
                                    + ", jobs=" + p8aJobs + ", msg=" + LAST_OVERLAY.get(player.getUUID()) + ")");
                    for (var job : p8aJobs) TerminalJobCoordinator.cancel(level, player.getUUID(), job.jobId());

                    // --- Pass 8 P2-B: 6000 u Silicon, 2000 Soil in Drive, 1 Reactor, 2 free Decomposers,
                    //     3 Sand (2 Q1 + 1 Q2) + 3 Red Sand (2 Q1 + 1 Q2) -> must pick 2+2 split into 2 Decomposers,
                    //     keep 1 Q2 of each in bag, queue 2x soil_separation + 6x silica_electrolysis (2 steps, 8 batches) ---
                    dec1.setItem(0, ItemStack.EMPTY);
                    dec2.setItem(0, ItemStack.EMPTY);
                    ItemStack sand2Q1 = new ItemStack(Items.SAND, 2);
                    sand2Q1.set(QUALITY_FOOD_QUALITY, 1);
                    ItemStack redSand2Q1 = new ItemStack(Items.RED_SAND, 2);
                    redSand2Q1.set(QUALITY_FOOD_QUALITY, 1);
                    ItemStack redSand1Q2 = new ItemStack(Items.RED_SAND, 1);
                    redSand1Q2.set(QUALITY_FOOD_QUALITY, 2);
                    player.getInventory().clearContent();
                    player.getInventory().setItem(0, sand2Q1.copy());
                    player.getInventory().setItem(1, sandQ2Single.copy());
                    player.getInventory().setItem(2, redSand2Q1.copy());
                    player.getInventory().setItem(3, redSand1Q2.copy());

                    var p8bCtx = new SynthesisRoutePlanner.Context(
                            reg, dev.latrox.rematter.research.ResearchData.current(),
                            id -> net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(Identifier.parse(id)),
                            id -> net.minecraft.core.registries.BuiltInRegistries.FLUID.containsKey(Identifier.parse(id)),
                            dev.latrox.rematter.chemistry.SynthesisConfig.DEFAULT_MOD_PRIORITY,
                            Map.of(soilKey5, 2_000L), Map.of("minecraft:sand", 3, "minecraft:red_sand", 3),
                            true,
                            id -> dev.latrox.rematter.research.ResearchService.allowsSynthesis(level.getServer(), player.getUUID(), id),
                            key -> dev.latrox.rematter.research.ResearchService.knownSubstances(level.getServer(), player.getUUID()).contains(key),
                            level.dimension().identifier().toString());
                    var p8bPlan = SynthesisRoutePlanner.plan(p8bCtx, TerminalBatchPlanner.TargetKind.SUBSTANCE,
                            "rematter:silicon", "solid", 6);
                    var p8bRoute = p8bPlan.quickRoutes().stream()
                            .filter(SynthesisRoutePlanner.AcquisitionRoute::feedableFromInventory)
                            .findFirst()
                            .orElse(null);
                    h.assertTrue(p8bRoute != null && p8bRoute.feedstocks().size() == 2
                                    && p8bRoute.feedstocks().get(0).id().equals("minecraft:sand")
                                    && p8bRoute.feedstocks().get(0).count() == 3
                                    && p8bRoute.feedstocks().get(1).id().equals("minecraft:red_sand")
                                    && p8bRoute.feedstocks().get(1).count() == 3,
                            "Pass8-P2B: Client planner must emit exact [sand:3, red_sand:3] for 6000 u Silicon with 2000 Soil");
                    List<RouteJobPayload.FeedEntry> p8bEntries = p8bRoute.feedstocks().stream()
                            .map(f -> new RouteJobPayload.FeedEntry(f.id(), f.count()))
                            .toList();
                    RouteJobHandler.handle(player, new RouteJobPayload(
                            menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                            TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:silicon", "solid", 6, p8bEntries));
                    ItemStack p8bD1 = dec1.getItem(0);
                    ItemStack p8bD2 = dec2.getItem(0);
                    boolean p8bPlaced22 = (ItemStack.isSameItemSameComponents(p8bD1, sand2Q1) && p8bD1.getCount() == 2
                                    && ItemStack.isSameItemSameComponents(p8bD2, redSand2Q1) && p8bD2.getCount() == 2)
                            || (ItemStack.isSameItemSameComponents(p8bD1, redSand2Q1) && p8bD1.getCount() == 2
                                    && ItemStack.isSameItemSameComponents(p8bD2, sand2Q1) && p8bD2.getCount() == 2);
                    var p8bJobs = TerminalJobCoordinator.jobsFor(level, player.getUUID());
                    h.assertTrue(p8bPlaced22
                                    && player.getInventory().getItem(0).isEmpty()
                                    && ItemStack.isSameItemSameComponents(player.getInventory().getItem(1), sandQ2Single)
                                    && player.getInventory().getItem(1).getCount() == 1
                                    && player.getInventory().getItem(2).isEmpty()
                                    && ItemStack.isSameItemSameComponents(player.getInventory().getItem(3), redSand1Q2)
                                    && player.getInventory().getItem(3).getCount() == 1
                                    && p8bJobs.size() == 1 && p8bJobs.getFirst().totalSteps() == 2 && p8bJobs.getFirst().totalBatches() == 8,
                            "Pass8-P2B: 6000 u Silicon + 2000 Soil + 2 Decomposers must pick 2+2 Sand/RedSand Q1, keep Q2 blocks in bag, and queue 8 batches"
                                    + " (d1=" + p8bD1 + ", d2=" + p8bD2 + ", jobs=" + p8bJobs + ", msg=" + LAST_OVERLAY.get(player.getUUID()) + ")");
                    for (var job : p8bJobs) TerminalJobCoordinator.cancel(level, player.getUUID(), job.jobId());

                    // Pass 5 P2-A, Pass 6 P2-B, Pass 8 P2-A negative controls without Reactor: must reject with zero pull
                    level.removeBlock(h.absolutePos(reactorRel), false);
                    MatterCableBlock.refreshLoadedAround(level, h.absolutePos(cableRel));
                    advanceTick(h, drive, term, synth, dec1, dec2);
                    drive.setItem(drive.cellSlotForBay(0), cell1kO2);
                    dec1.setItem(0, ItemStack.EMPTY);
                    dec2.setItem(0, ItemStack.EMPTY);
                    player.getInventory().clearContent();
                    player.getInventory().setItem(0, mixDirtQ2.copy());
                    LAST_OVERLAY.remove(player.getUUID());
                    RouteJobHandler.handle(player, new RouteJobPayload(
                            menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                            TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:silica", "solid", 1, o2Entries));
                    String missingMachinesMsg = Component.translatable("screen.rematter.terminal.request.status.missing_machines").getString();
                    h.assertTrue(dec1.getItem(0).isEmpty() && dec2.getItem(0).isEmpty()
                                    && player.getInventory().getItem(0).getCount() == 1
                                    && TerminalJobCoordinator.jobsFor(level, player.getUUID()).isEmpty()
                                    && missingMachinesMsg.equals(LAST_OVERLAY.get(player.getUUID())),
                            "Pass5-P2A: Without Reactor, Dirt -> Silica with 1000 O2 must reject with MISSING_MACHINES and zero pull (msg="
                                    + LAST_OVERLAY.get(player.getUUID()) + ")");

                    drive.setItem(drive.cellSlotForBay(0), cellSiO2);
                    dec1.setItem(0, ItemStack.EMPTY);
                    dec2.setItem(0, ItemStack.EMPTY);
                    player.getInventory().clearContent();
                    player.getInventory().setItem(0, mixDirtQ2.copyWithCount(2));
                    LAST_OVERLAY.remove(player.getUUID());
                    RouteJobHandler.handle(player, new RouteJobPayload(
                            menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                            TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:silica", "solid", 2, siO2Entries));
                    h.assertTrue(dec1.getItem(0).isEmpty() && dec2.getItem(0).isEmpty()
                                    && player.getInventory().getItem(0).getCount() == 2
                                    && TerminalJobCoordinator.jobsFor(level, player.getUUID()).isEmpty()
                                    && missingMachinesMsg.equals(LAST_OVERLAY.get(player.getUUID())),
                            "Pass6-P2B: Without Reactor, 2 Dirt -> 2000 u Silica with 1000 Silicon + 2000 O2 must reject with MISSING_MACHINES and zero pull (msg="
                                    + LAST_OVERLAY.get(player.getUUID()) + ")");

                    // Pass 8 P2-A negative control without Reactor: 3000 u Silica + 2000 Soil + 1 free Decomposer + [sand:2] -> zero pull
                    drive.setItem(drive.cellSlotForBay(0), cell2kSoil8);
                    dec1.setItem(0, ItemStack.EMPTY);
                    dec2.setItem(0, new ItemStack(Items.COBBLESTONE, 64));
                    player.getInventory().clearContent();
                    player.getInventory().setItem(0, mixSandQ1.copy());
                    player.getInventory().setItem(1, sandQ2Single.copy());
                    RouteJobHandler.handle(player, new RouteJobPayload(
                            menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                            TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:silica", "solid", 3, p8aEntries));
                    h.assertTrue(dec1.getItem(0).isEmpty()
                                    && player.getInventory().getItem(0).getCount() == 1
                                    && player.getInventory().getItem(1).getCount() == 1
                                    && TerminalJobCoordinator.jobsFor(level, player.getUUID()).isEmpty(),
                            "Pass8-P2A negative: Without Reactor, 3000 u Silica + 2000 Soil + [sand:2] must reject with zero pull");

                    // --- Pass 8 P2-C: 8000 u Silica, empty Drive, NO Reactor, 3 Sand (2+1) + 3 Red Sand (2+1) + 1 Sandstone Q3 ---
                    //     With only 2 free Decomposers: must reject with zero pull;
                    //     With 3 free Decomposers (dec3 at former reactorRel): must feed 2 Sand Q1 + 2 Red Sand Q1 + 1 Sandstone Q3 (5 blocks),
                    //     leave 1 Sand Q2 + 1 Red Sand Q2 in bag, and queue 0 jobs.
                    drive.setItem(drive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
                    var p8cCtx = new SynthesisRoutePlanner.Context(
                            reg, dev.latrox.rematter.research.ResearchData.current(),
                            id -> net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(Identifier.parse(id)),
                            id -> net.minecraft.core.registries.BuiltInRegistries.FLUID.containsKey(Identifier.parse(id)),
                            dev.latrox.rematter.chemistry.SynthesisConfig.DEFAULT_MOD_PRIORITY,
                            Map.of(), Map.of("minecraft:sand", 3, "minecraft:red_sand", 3, "minecraft:sandstone", 1),
                            true,
                            id -> dev.latrox.rematter.research.ResearchService.allowsSynthesis(level.getServer(), player.getUUID(), id),
                            key -> dev.latrox.rematter.research.ResearchService.knownSubstances(level.getServer(), player.getUUID()).contains(key),
                            level.dimension().identifier().toString());
                    var p8cPlan = SynthesisRoutePlanner.plan(p8cCtx, TerminalBatchPlanner.TargetKind.SUBSTANCE,
                            "rematter:silica", "solid", 8);
                    var p8cRoute = p8cPlan.quickRoutes().stream()
                            .filter(SynthesisRoutePlanner.AcquisitionRoute::feedableFromInventory)
                            .findFirst()
                            .orElse(null);
                    h.assertTrue(p8cRoute != null && p8cRoute.isPureDecompose() && p8cRoute.feedstocks().size() == 3
                                    && p8cRoute.feedstocks().get(0).id().equals("minecraft:sand")
                                    && p8cRoute.feedstocks().get(0).count() == 3
                                    && p8cRoute.feedstocks().get(1).id().equals("minecraft:red_sand")
                                    && p8cRoute.feedstocks().get(1).count() == 3
                                    && p8cRoute.feedstocks().get(2).id().equals("minecraft:sandstone")
                                    && p8cRoute.feedstocks().get(2).count() == 1,
                            "Pass8-P2C: Client planner must emit exact [sand:3, red_sand:3, sandstone:1] for 8000 u Silica");
                    List<RouteJobPayload.FeedEntry> p8cEntries = p8cRoute.feedstocks().stream()
                            .map(f -> new RouteJobPayload.FeedEntry(f.id(), f.count()))
                            .toList();

                    // Negative with only 2 free Decomposers
                    dec1.setItem(0, ItemStack.EMPTY);
                    dec2.setItem(0, ItemStack.EMPTY);
                    player.getInventory().clearContent();
                    player.getInventory().setItem(0, sand2Q1.copy());
                    player.getInventory().setItem(1, sandQ2Single.copy());
                    player.getInventory().setItem(2, redSand2Q1.copy());
                    player.getInventory().setItem(3, redSand1Q2.copy());
                    player.getInventory().setItem(4, sandstoneQ3.copy());
                    LAST_OVERLAY.remove(player.getUUID());
                    RouteJobHandler.handle(player, new RouteJobPayload(
                            menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                            TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:silica", "solid", 8, p8cEntries));
                    String noDecompMsg = Component.translatable("message.rematter.route.no_decomposer").getString();
                    h.assertTrue(dec1.getItem(0).isEmpty() && dec2.getItem(0).isEmpty()
                                    && player.getInventory().getItem(0).getCount() == 2
                                    && player.getInventory().getItem(1).getCount() == 1
                                    && player.getInventory().getItem(2).getCount() == 2
                                    && player.getInventory().getItem(3).getCount() == 1
                                    && player.getInventory().getItem(4).getCount() == 1
                                    && TerminalJobCoordinator.jobsFor(level, player.getUUID()).isEmpty()
                                    && noDecompMsg.equals(LAST_OVERLAY.get(player.getUUID())),
                            "Pass8-P2C negative: With only 2 free Decomposers, 8000 u Silica direct feed must reject with no_decomposer and zero pull (msg="
                                    + LAST_OVERLAY.get(player.getUUID()) + ")");

                    // Positive with 3 free Decomposers (dec3 placed at reactorRel facing NORTH -> touches cableRel)
                    var dec3 = placeMachine(h, reactorRel, MachineKind.DECOMPOSER, player);
                    if (!dec3.running()) dec3.toggleRunning();
                    MatterCableBlock.refreshLoadedAround(level, h.absolutePos(cableRel));
                    advanceTick(h, drive, term, synth, dec1, dec2, dec3);
                    h.assertTrue(term.matterNetwork(true).workers().contains(dec3),
                            "Pass8-P2C: 3rd Decomposer must be connected to the test Matter Network");
                    RouteJobHandler.handle(player, new RouteJobPayload(
                            menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                            TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:silica", "solid", 8, p8cEntries));
                    List<ItemStack> placed3 = List.of(dec1.getItem(0), dec2.getItem(0), dec3.getItem(0));
                    boolean hasSand2 = placed3.stream().anyMatch(s -> s.getCount() == 2 && ItemStack.isSameItemSameComponents(s, sand2Q1));
                    boolean hasRed2 = placed3.stream().anyMatch(s -> s.getCount() == 2 && ItemStack.isSameItemSameComponents(s, redSand2Q1));
                    boolean hasStone1 = placed3.stream().anyMatch(s -> s.getCount() == 1 && ItemStack.isSameItemSameComponents(s, sandstoneQ3));
                    int totalPlaced3 = placed3.stream().mapToInt(ItemStack::getCount).sum();
                    h.assertTrue(hasSand2 && hasRed2 && hasStone1 && totalPlaced3 == 5
                                    && player.getInventory().getItem(0).isEmpty()
                                    && ItemStack.isSameItemSameComponents(player.getInventory().getItem(1), sandQ2Single)
                                    && player.getInventory().getItem(1).getCount() == 1
                                    && player.getInventory().getItem(2).isEmpty()
                                    && ItemStack.isSameItemSameComponents(player.getInventory().getItem(3), redSand1Q2)
                                    && player.getInventory().getItem(3).getCount() == 1
                                    && player.getInventory().getItem(4).isEmpty()
                                    && TerminalJobCoordinator.jobsFor(level, player.getUUID()).isEmpty(),
                            "Pass8-P2C: With 3 free Decomposers, 8000 u Silica must feed 2+2+1 (5 blocks), keep both Q2 blocks in bag, 0 jobs"
                                    + " (placed=" + placed3 + ", msg=" + LAST_OVERLAY.get(player.getUUID()) + ")");

                    // --- Pass 9 P2-A: 7,000 Pigment, 3 free Decomposers, 15 Light Gray Dye + 6 Black Dye + 1 Lilac ---
                    //     Joint optimization must select exact [4, 4, 1] (4*150 + 4*400 + 4800 = 7000, 9 items)
                    //     instead of [15, 0, 1] (7050, 16 items), keeping 11 Light Gray + 2 Black in bag, 0 jobs.
                    String flowerFamily = dev.latrox.rematter.research.ResearchData.current()
                            .forItem("minecraft:lilac").orElseThrow().id();
                    dev.latrox.rematter.research.ResearchService.adminGrant(level.getServer(), player.getUUID(), flowerFamily);
                    drive.setItem(drive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
                    dec1.setItem(0, ItemStack.EMPTY);
                    dec2.setItem(0, ItemStack.EMPTY);
                    dec3.setItem(0, ItemStack.EMPTY);
                    ItemStack lgDye15 = new ItemStack(Items.LIGHT_GRAY_DYE, 15);
                    lgDye15.set(QUALITY_FOOD_QUALITY, 1);
                    ItemStack blkDye6 = new ItemStack(Items.BLACK_DYE, 6);
                    blkDye6.set(QUALITY_FOOD_QUALITY, 2);
                    ItemStack lilac1 = new ItemStack(Items.LILAC, 1);
                    lilac1.set(QUALITY_FOOD_QUALITY, 3);
                    player.getInventory().clearContent();
                    player.getInventory().setItem(0, lgDye15.copy());
                    player.getInventory().setItem(1, blkDye6.copy());
                    player.getInventory().setItem(2, lilac1.copy());

                    var p9aCtx = new SynthesisRoutePlanner.Context(
                            reg, dev.latrox.rematter.research.ResearchData.current(),
                            id -> net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(Identifier.parse(id)),
                            id -> net.minecraft.core.registries.BuiltInRegistries.FLUID.containsKey(Identifier.parse(id)),
                            dev.latrox.rematter.chemistry.SynthesisConfig.DEFAULT_MOD_PRIORITY,
                            Map.of(), Map.of("minecraft:light_gray_dye", 15, "minecraft:black_dye", 6, "minecraft:lilac", 1),
                            true,
                            id -> dev.latrox.rematter.research.ResearchService.allowsSynthesis(level.getServer(), player.getUUID(), id),
                            key -> dev.latrox.rematter.research.ResearchService.knownSubstances(level.getServer(), player.getUUID()).contains(key),
                            level.dimension().identifier().toString());
                    var p9aPlan = SynthesisRoutePlanner.plan(p9aCtx, TerminalBatchPlanner.TargetKind.SUBSTANCE,
                            "rematter:pigment", "solid", 7);
                    var p9aRoute = p9aPlan.quickRoutes().stream()
                            .filter(SynthesisRoutePlanner.AcquisitionRoute::feedableFromInventory)
                            .findFirst()
                            .orElse(null);
                    h.assertTrue(p9aRoute != null && p9aRoute.isPureDecompose() && p9aRoute.feedstocks().size() == 3
                                    && p9aRoute.feedstocks().get(0).id().equals("minecraft:light_gray_dye")
                                    && p9aRoute.feedstocks().get(0).count() == 15
                                    && p9aRoute.feedstocks().get(1).id().equals("minecraft:black_dye")
                                    && p9aRoute.feedstocks().get(1).count() == 6
                                    && p9aRoute.feedstocks().get(2).id().equals("minecraft:lilac")
                                    && p9aRoute.feedstocks().get(2).count() == 1,
                            "Pass9-P2A: Client planner must emit exact [light_gray_dye:15, black_dye:6, lilac:1] for 7000 u Pigment");
                    List<RouteJobPayload.FeedEntry> p9aEntries = p9aRoute.feedstocks().stream()
                            .map(f -> new RouteJobPayload.FeedEntry(f.id(), f.count()))
                            .toList();
                    RouteJobHandler.handle(player, new RouteJobPayload(
                            menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                            TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:pigment", "solid", 7, p9aEntries));
                    List<ItemStack> p9aPlaced = List.of(dec1.getItem(0), dec2.getItem(0), dec3.getItem(0));
                    boolean hasLg4 = p9aPlaced.stream().anyMatch(s -> s.getCount() == 4 && ItemStack.isSameItemSameComponents(s, lgDye15));
                    boolean hasBlk4 = p9aPlaced.stream().anyMatch(s -> s.getCount() == 4 && ItemStack.isSameItemSameComponents(s, blkDye6));
                    boolean hasLilac1 = p9aPlaced.stream().anyMatch(s -> s.getCount() == 1 && ItemStack.isSameItemSameComponents(s, lilac1));
                    int p9aTotal = p9aPlaced.stream().mapToInt(ItemStack::getCount).sum();
                    h.assertTrue(hasLg4 && hasBlk4 && hasLilac1 && p9aTotal == 9
                                    && ItemStack.isSameItemSameComponents(player.getInventory().getItem(0), lgDye15)
                                    && player.getInventory().getItem(0).getCount() == 11
                                    && ItemStack.isSameItemSameComponents(player.getInventory().getItem(1), blkDye6)
                                    && player.getInventory().getItem(1).getCount() == 2
                                    && player.getInventory().getItem(2).isEmpty()
                                    && TerminalJobCoordinator.jobsFor(level, player.getUUID()).isEmpty(),
                            "Pass9-P2A: 7000 u Pigment must place exact [4 light_gray, 4 black, 1 lilac] (9 items), keep 11+2 in bag, 0 jobs"
                                    + " (placed=" + p9aPlaced + ", bag0=" + player.getInventory().getItem(0)
                                    + ", bag1=" + player.getInventory().getItem(1) + ", msg=" + LAST_OVERLAY.get(player.getUUID()) + ")");

                    // --- Pass 9 P2-B: 36,000 Pigment on 13 free Decomposers (vs 12 negative control) ---
                    //     7 distinct passive variants each of magenta_dye (100), light_gray_dye (150), black_dye (400), lilac (4800) = 28 slots.
                    //     Unique valid 13-slot allocation is [0, 0, 6, 7] (6*400 + 7*4800 = 36,000), beyond the 256-DFS cutoff without DP priority.
                    List<MachineBlockEntity> all13Decs = new java.util.ArrayList<>(List.of(dec1, dec2, dec3));
                    h.setBlock(new BlockPos(3, 3, 1), ModContent.MATTER_CABLE.get().defaultBlockState());
                    for (int cx = 3; cx <= 7; cx++) {
                        h.setBlock(new BlockPos(cx, 4, 1), ModContent.MATTER_CABLE.get().defaultBlockState());
                        var northDec = placeMachine(h, new BlockPos(cx, 4, 0), MachineKind.DECOMPOSER, player);
                        if (!northDec.running()) northDec.toggleRunning();
                        all13Decs.add(northDec);
                        BlockPos southRel = new BlockPos(cx, 4, 2);
                        h.setBlock(southRel, ModContent.MACHINES.get(MachineKind.DECOMPOSER).get()
                                .defaultBlockState().setValue(MachineBlock.FACING, Direction.SOUTH));
                        var southDec = h.getBlockEntity(southRel, MachineBlockEntity.class);
                        southDec.placedBy(player, ItemStack.EMPTY);
                        if (!southDec.running()) southDec.toggleRunning();
                        all13Decs.add(southDec);
                    }
                    MatterCableBlock.refreshLoadedAround(level, h.absolutePos(cableRel));
                    for (int cx = 3; cx <= 7; cx++) {
                        MatterCableBlock.refreshLoadedAround(level, h.absolutePos(new BlockPos(cx, 4, 1)));
                    }
                    List<MachineBlockEntity> tickMachines = new java.util.ArrayList<>(List.of(drive, term, synth));
                    tickMachines.addAll(all13Decs);
                    advanceTick(h, tickMachines.toArray(MachineBlockEntity[]::new));
                    var netWorkers13 = term.matterNetwork(true).workers();
                    h.assertTrue(all13Decs.size() == 13 && all13Decs.stream().allMatch(netWorkers13::contains),
                            "Pass9-P2B: All 13 Decomposers must be connected to the test Matter Network");

                    var p9bCtx = new SynthesisRoutePlanner.Context(
                            reg, dev.latrox.rematter.research.ResearchData.current(),
                            id -> net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(Identifier.parse(id)),
                            id -> net.minecraft.core.registries.BuiltInRegistries.FLUID.containsKey(Identifier.parse(id)),
                            dev.latrox.rematter.chemistry.SynthesisConfig.DEFAULT_MOD_PRIORITY,
                            Map.of(), Map.of(
                                    "minecraft:magenta_dye", 7,
                                    "minecraft:light_gray_dye", 7,
                                    "minecraft:black_dye", 7,
                                    "minecraft:lilac", 7),
                            true,
                            id -> dev.latrox.rematter.research.ResearchService.allowsSynthesis(level.getServer(), player.getUUID(), id),
                            key -> dev.latrox.rematter.research.ResearchService.knownSubstances(level.getServer(), player.getUUID()).contains(key),
                            level.dimension().identifier().toString());
                    var p9bPlan = SynthesisRoutePlanner.plan(p9bCtx, TerminalBatchPlanner.TargetKind.SUBSTANCE,
                            "rematter:pigment", "solid", 36);
                    var p9bRoute = p9bPlan.quickRoutes().stream()
                            .filter(SynthesisRoutePlanner.AcquisitionRoute::feedableFromInventory)
                            .findFirst()
                            .orElse(null);
                    h.assertTrue(p9bRoute != null && p9bRoute.isPureDecompose() && p9bRoute.feedstocks().size() == 4
                                    && p9bRoute.feedstocks().get(0).id().equals("minecraft:magenta_dye")
                                    && p9bRoute.feedstocks().get(0).count() == 7
                                    && p9bRoute.feedstocks().get(1).id().equals("minecraft:light_gray_dye")
                                    && p9bRoute.feedstocks().get(1).count() == 7
                                    && p9bRoute.feedstocks().get(2).id().equals("minecraft:black_dye")
                                    && p9bRoute.feedstocks().get(2).count() == 7
                                    && p9bRoute.feedstocks().get(3).id().equals("minecraft:lilac")
                                    && p9bRoute.feedstocks().get(3).count() == 7,
                            "Pass9-P2B: Client planner must emit exact [magenta:7, light_gray:7, black:7, lilac:7] for 36000 u Pigment");
                    List<RouteJobPayload.FeedEntry> p9bEntries = p9bRoute.feedstocks().stream()
                            .map(f -> new RouteJobPayload.FeedEntry(f.id(), f.count()))
                            .toList();

                    // Populate 28 single-item distinct quality stacks (7 each of magenta, light_gray, black, lilac)
                    Runnable reset28Bag = () -> {
                        player.getInventory().clearContent();
                        int slot = 0;
                        for (var item : List.of(Items.MAGENTA_DYE, Items.LIGHT_GRAY_DYE, Items.BLACK_DYE, Items.LILAC)) {
                            for (int q = 1; q <= 7; q++) {
                                ItemStack st = new ItemStack(item, 1);
                                st.set(QUALITY_FOOD_QUALITY, q);
                                player.getInventory().setItem(slot++, st);
                            }
                        }
                    };

                    // Negative control with only 12 free Decomposers (13th blocked -> max achievable 35,600 < 36,000)
                    for (var d : all13Decs) d.setItem(0, ItemStack.EMPTY);
                    all13Decs.getLast().setItem(0, new ItemStack(Items.COBBLESTONE, 64));
                    reset28Bag.run();
                    LAST_OVERLAY.remove(player.getUUID());
                    RouteJobHandler.handle(player, new RouteJobPayload(
                            menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                            TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:pigment", "solid", 36, p9bEntries));
                    long emptyCount12 = all13Decs.subList(0, 12).stream().filter(d -> d.getItem(0).isEmpty()).count();
                    int bagItems12 = 0;
                    for (int s = 0; s < 28; s++) bagItems12 += player.getInventory().getItem(s).getCount();
                    h.assertTrue(emptyCount12 == 12 && bagItems12 == 28
                                    && TerminalJobCoordinator.jobsFor(level, player.getUUID()).isEmpty()
                                    && noDecompMsg.equals(LAST_OVERLAY.get(player.getUUID())),
                            "Pass9-P2B negative: With only 12 free Decomposers (max 35,600 < 36,000), must reject with no_decomposer and zero pull (msg="
                                    + LAST_OVERLAY.get(player.getUUID()) + ")");

                    // Positive with all 13 free Decomposers -> unique [0, 0, 6, 7] places 6 Black Dye + 7 Lilac, leaves 7 Magenta + 7 Light Gray + 1 Black in bag
                    for (var d : all13Decs) d.setItem(0, ItemStack.EMPTY);
                    reset28Bag.run();
                    RouteJobHandler.handle(player, new RouteJobPayload(
                            menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                            TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:pigment", "solid", 36, p9bEntries));
                    int placedBlk = 0;
                    int placedLilac = 0;
                    int placedOther = 0;
                    for (var d : all13Decs) {
                        ItemStack st = d.getItem(0);
                        if (st.is(Items.BLACK_DYE) && st.getCount() == 1 && st.has(QUALITY_FOOD_QUALITY)) placedBlk++;
                        else if (st.is(Items.LILAC) && st.getCount() == 1 && st.has(QUALITY_FOOD_QUALITY)) placedLilac++;
                        else if (!st.isEmpty()) placedOther++;
                    }
                    int bagMag = 0, bagLg = 0, bagBlk = 0, bagLilac = 0;
                    for (int s = 0; s < 28; s++) {
                        ItemStack st = player.getInventory().getItem(s);
                        if (st.is(Items.MAGENTA_DYE)) bagMag += st.getCount();
                        else if (st.is(Items.LIGHT_GRAY_DYE)) bagLg += st.getCount();
                        else if (st.is(Items.BLACK_DYE)) bagBlk += st.getCount();
                        else if (st.is(Items.LILAC)) bagLilac += st.getCount();
                    }
                    h.assertTrue(placedBlk == 6 && placedLilac == 7 && placedOther == 0
                                    && bagMag == 7 && bagLg == 7 && bagBlk == 1 && bagLilac == 0
                                    && TerminalJobCoordinator.jobsFor(level, player.getUUID()).isEmpty(),
                            "Pass9-P2B: With 13 free Decomposers, 36000 u Pigment must place [0,0,6,7] (6 Black + 7 Lilac), keep 7+7+1 in bag, 0 jobs"
                                    + " (placed=" + placedBlk + " blk / " + placedLilac + " lilac / " + placedOther + " other, bag="
                                    + bagMag + "/" + bagLg + "/" + bagBlk + "/" + bagLilac + ", msg=" + LAST_OVERLAY.get(player.getUUID()) + ")");

                    // --- Pass 10 P2: Large valid datapack profile (Sand: 1000 Silica + 576,460,752,303,422,487 Iron = Long.MAX_VALUE / 16) ---
                    //     18,000 Silica target, empty network, no Reactor, 2 free Decomposers, 16 homogeneous Sand + 1 Q1 Red Sand + 1 Q2 Red Sand.
                    //     Client planner must compute exact 0% purity (no Long overflow to 100%); server must reject cleanly with no_decomposer,
                    //     no uncaught ArithmeticException, all 3 stacks untouched, and 0 jobs.
                    var silicaKey10 = SubstanceKey.of("rematter:silica", Phase.SOLID);
                    var ironKey10 = SubstanceKey.of("rematter:iron", Phase.SOLID);
                    var origSand10 = reg.profile("minecraft:sand").orElseThrow();
                    long hugeIron10 = (Long.MAX_VALUE / 16L) - 1_000L; // 576_460_752_303_422_487L
                    var hugeSand10 = new dev.latrox.rematter.chemistry.MaterialProfile(
                            "minecraft:sand",
                            origSand10.itemCount(),
                            Map.of(silicaKey10, 1_000L, ironKey10, hugeIron10),
                            origSand10.decompositionEnergy(),
                            origSand10.synthesisEnergy(),
                            origSand10.ticks());
                    var largeBuilder = dev.latrox.rematter.chemistry.ChemistryRegistry.builder();
                    reg.substances().forEach(largeBuilder::addSubstance);
                    for (var p : reg.profiles()) {
                        largeBuilder.addProfile(p.itemId().equals("minecraft:sand") ? hugeSand10 : p);
                    }
                    reg.fluidProfiles().forEach(largeBuilder::addFluidProfile);
                    reg.processes().forEach(largeBuilder::addProcess);
                    reg.environmentSources().forEach(largeBuilder::addEnvironmentSource);
                    largeBuilder.addPassiveComponents(reg.passiveComponents());
                    reg.synthesisPolicy().entries().forEach((id, cat) ->
                            largeBuilder.allowSynthesis(id, cat, reg.synthesisPolicy().requirement(id)));
                    largeBuilder.canonicalAliases(reg.synthesisPolicy().canonicalAliases());
                    var largeReg = largeBuilder.build();

                    var p10p2Ctx = new SynthesisRoutePlanner.Context(
                            largeReg, dev.latrox.rematter.research.ResearchData.current(),
                            id -> net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(Identifier.parse(id)),
                            id -> net.minecraft.core.registries.BuiltInRegistries.FLUID.containsKey(Identifier.parse(id)),
                            dev.latrox.rematter.chemistry.SynthesisConfig.DEFAULT_MOD_PRIORITY,
                            Map.of(), Map.of("minecraft:sand", 16, "minecraft:red_sand", 2),
                            true,
                            id -> dev.latrox.rematter.research.ResearchService.allowsSynthesis(level.getServer(), player.getUUID(), id),
                            key -> dev.latrox.rematter.research.ResearchService.knownSubstances(level.getServer(), player.getUUID()).contains(key),
                            level.dimension().identifier().toString());
                    var p10p2Plan = SynthesisRoutePlanner.plan(p10p2Ctx, TerminalBatchPlanner.TargetKind.SUBSTANCE,
                            "rematter:silica", "solid", 18);
                    var p10p2Route = p10p2Plan.quickRoutes().stream()
                            .filter(SynthesisRoutePlanner.AcquisitionRoute::feedableFromInventory)
                            .findFirst()
                            .orElse(null);
                    h.assertTrue(p10p2Route != null && p10p2Route.isPureDecompose()
                                    && p10p2Route.purityPercent() == 0
                                    && p10p2Route.feedstocks().size() == 2
                                    && p10p2Route.feedstocks().stream().anyMatch(f -> f.id().equals("minecraft:red_sand") && f.count() == 2)
                                    && p10p2Route.feedstocks().stream().anyMatch(f -> f.id().equals("minecraft:sand") && f.count() == 16),
                            "Pass10-P2: Client planner must emit [red_sand:2, sand:16] with exact 0% purity (no Long overflow)"
                                    + " (route=" + p10p2Route + ")");

                    // Keep only 2 Decomposers free (dec1, dec2); block the other 11 with Cobblestone
                    for (var d : all13Decs) d.setItem(0, ItemStack.EMPTY);
                    for (int bi = 2; bi < all13Decs.size(); bi++) {
                        all13Decs.get(bi).setItem(0, new ItemStack(Items.COBBLESTONE, 64));
                    }
                    player.getInventory().clearContent();
                    ItemStack p10Sand16 = new ItemStack(Items.SAND, 16);
                    ItemStack p10RedQ1 = new ItemStack(Items.RED_SAND, 1);
                    p10RedQ1.set(QUALITY_FOOD_QUALITY, 1);
                    ItemStack p10RedQ2 = new ItemStack(Items.RED_SAND, 1);
                    p10RedQ2.set(QUALITY_FOOD_QUALITY, 2);
                    player.getInventory().setItem(0, p10Sand16.copy());
                    player.getInventory().setItem(1, p10RedQ1.copy());
                    player.getInventory().setItem(2, p10RedQ2.copy());
                    LAST_OVERLAY.remove(player.getUUID());
                    List<RouteJobPayload.FeedEntry> p10p2Entries = p10p2Route.feedstocks().stream()
                            .map(f -> new RouteJobPayload.FeedEntry(f.id(), f.count()))
                            .toList();
                    RouteJobHandler.handle(player, new RouteJobPayload(
                            menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                            TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:silica", "solid", 18, p10p2Entries), largeReg);
                    h.assertTrue(dec1.getItem(0).isEmpty() && dec2.getItem(0).isEmpty()
                                    && ItemStack.isSameItemSameComponents(player.getInventory().getItem(0), p10Sand16)
                                    && player.getInventory().getItem(0).getCount() == 16
                                    && ItemStack.isSameItemSameComponents(player.getInventory().getItem(1), p10RedQ1)
                                    && player.getInventory().getItem(1).getCount() == 1
                                    && ItemStack.isSameItemSameComponents(player.getInventory().getItem(2), p10RedQ2)
                                    && player.getInventory().getItem(2).getCount() == 1
                                    && TerminalJobCoordinator.jobsFor(level, player.getUUID()).isEmpty()
                                    && noDecompMsg.equals(LAST_OVERLAY.get(player.getUUID())),
                            "Pass10-P2: Large valid profile must not overflow and must reject with no_decomposer, untouched bag, 0 jobs"
                                    + " (msg=" + LAST_OVERLAY.get(player.getUUID()) + ")");

                    // --- Pass 10 OPT: Single-feed pre-check before budget-limited branch-and-bound ---
                    //     4 equal-yield dyes (200 Pigment/item): [cyan:230 (5x46 qualities), gray:230, light_blue:230, orange:240].
                    //     With 17 free Decomposers and 138,000 Pigment already in network (deficit 48,000 = 240 items),
                    //     server must immediately pick [0, 0, 0, 240] (1 feed ID, 4 slots) instead of exhausting the 16,384-node budget.
                    List<MachineBlockEntity> all17Decs = new java.util.ArrayList<>(all13Decs);
                    for (int cx = 8; cx <= 9; cx++) {
                        h.setBlock(new BlockPos(cx, 4, 1), ModContent.MATTER_CABLE.get().defaultBlockState());
                        var northDec = placeMachine(h, new BlockPos(cx, 4, 0), MachineKind.DECOMPOSER, player);
                        if (!northDec.running()) northDec.toggleRunning();
                        all17Decs.add(northDec);
                        BlockPos southRel = new BlockPos(cx, 4, 2);
                        h.setBlock(southRel, ModContent.MACHINES.get(MachineKind.DECOMPOSER).get()
                                .defaultBlockState().setValue(MachineBlock.FACING, Direction.SOUTH));
                        var southDec = h.getBlockEntity(southRel, MachineBlockEntity.class);
                        southDec.placedBy(player, ItemStack.EMPTY);
                        if (!southDec.running()) southDec.toggleRunning();
                        all17Decs.add(southDec);
                    }
                    for (int cx = 7; cx <= 9; cx++) {
                        MatterCableBlock.refreshLoadedAround(level, h.absolutePos(new BlockPos(cx, 4, 1)));
                    }
                    List<MachineBlockEntity> tickMachines17 = new java.util.ArrayList<>(List.of(drive, term, synth));
                    tickMachines17.addAll(all17Decs);
                    advanceTick(h, tickMachines17.toArray(MachineBlockEntity[]::new));
                    var netWorkers17 = term.matterNetwork(true).workers();
                    h.assertTrue(all17Decs.size() == 17 && all17Decs.stream().allMatch(netWorkers17::contains),
                            "Pass10-OPT: All 17 Decomposers must be connected to the test Matter Network");

                    // Load 138,000 Pigment into the Matter Drive (186,000 target - 138,000 stock = 48,000 deficit = 240 items)
                    var pigmentKey10 = SubstanceKey.of("rematter:pigment", Phase.SOLID);
                    var cellPigment138k = new ItemStack(ModContent.MATTER_CELL_4M.get());
                    var invPigment138k = new dev.latrox.rematter.chemistry.MatterInventory(
                            MatterLimits.CELL_4M, MatterCellData.MAX_TYPES);
                    invPigment138k.apply(Map.of(), Map.of(pigmentKey10, 138_000L));
                    cellPigment138k.set(MatterCellData.TYPE.get(), MatterCellData.from(invPigment138k));
                    drive.setItem(drive.cellSlotForBay(0), cellPigment138k);

                    for (var d : all17Decs) d.setItem(0, ItemStack.EMPTY);
                    player.getInventory().clearContent();
                    int optSlot = 0;
                    for (int q = 1; q <= 5; q++) {
                        ItemStack cyanStack = new ItemStack(Items.CYAN_DYE, 46);
                        cyanStack.set(QUALITY_FOOD_QUALITY, q);
                        player.getInventory().setItem(optSlot++, cyanStack);
                    }
                    for (var dye : List.of(Items.GRAY_DYE, Items.LIGHT_BLUE_DYE)) {
                        player.getInventory().setItem(optSlot++, new ItemStack(dye, 64));
                        player.getInventory().setItem(optSlot++, new ItemStack(dye, 64));
                        player.getInventory().setItem(optSlot++, new ItemStack(dye, 64));
                        player.getInventory().setItem(optSlot++, new ItemStack(dye, 38));
                    }
                    player.getInventory().setItem(optSlot++, new ItemStack(Items.ORANGE_DYE, 64));
                    player.getInventory().setItem(optSlot++, new ItemStack(Items.ORANGE_DYE, 64));
                    player.getInventory().setItem(optSlot++, new ItemStack(Items.ORANGE_DYE, 64));
                    player.getInventory().setItem(optSlot++, new ItemStack(Items.ORANGE_DYE, 48));

                    List<RouteJobPayload.FeedEntry> p10OptEntries = List.of(
                            new RouteJobPayload.FeedEntry("minecraft:cyan_dye", 230),
                            new RouteJobPayload.FeedEntry("minecraft:gray_dye", 230),
                            new RouteJobPayload.FeedEntry("minecraft:light_blue_dye", 230),
                            new RouteJobPayload.FeedEntry("minecraft:orange_dye", 240));
                    RouteJobHandler.handle(player, new RouteJobPayload(
                            menu.containerId, RouteJobPayload.Action.FEED_AND_START_JOB,
                            TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:pigment", "solid", 186, p10OptEntries));
                    int placedOrangeSlots = 0;
                    int placedOrangeItems = 0;
                    int placedNonOrange = 0;
                    for (var d : all17Decs) {
                        ItemStack st = d.getItem(0);
                        if (st.is(Items.ORANGE_DYE)) {
                            placedOrangeSlots++;
                            placedOrangeItems += st.getCount();
                        } else if (!st.isEmpty()) {
                            placedNonOrange += st.getCount();
                        }
                    }
                    int bagCyan = 0, bagGray = 0, bagLb = 0, bagOrange = 0;
                    for (int s = 0; s < player.getInventory().getContainerSize(); s++) {
                        ItemStack st = player.getInventory().getItem(s);
                        if (st.is(Items.CYAN_DYE)) bagCyan += st.getCount();
                        else if (st.is(Items.GRAY_DYE)) bagGray += st.getCount();
                        else if (st.is(Items.LIGHT_BLUE_DYE)) bagLb += st.getCount();
                        else if (st.is(Items.ORANGE_DYE)) bagOrange += st.getCount();
                    }
                    h.assertTrue(placedOrangeSlots == 4 && placedOrangeItems == 240 && placedNonOrange == 0
                                    && bagCyan == 230 && bagGray == 230 && bagLb == 230 && bagOrange == 0
                                    && TerminalJobCoordinator.jobsFor(level, player.getUUID()).isEmpty(),
                            "Pass10-OPT: Must select single-feed [0,0,0,240] (240 Orange Dye in 4 slots), leaving all other dyes untouched"
                                    + " (orangeSlots=" + placedOrangeSlots + ", orangeItems=" + placedOrangeItems
                                    + ", other=" + placedNonOrange + ", bag=" + bagCyan + "/" + bagGray + "/" + bagLb + "/" + bagOrange
                                    + ", msg=" + LAST_OVERLAY.get(player.getUUID()) + ")");
                }
            } finally {
                for (var job : TerminalJobCoordinator.jobsFor(level, player.getUUID())) {
                    TerminalJobCoordinator.cancel(level, player.getUUID(), job.jobId());
                }
            }
        }

        h.succeed();
    }
}
