package dev.latrox.rematter.content;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.ShippedChemistry;
import dev.latrox.rematter.content.preparation.PreparationWork;
import dev.latrox.rematter.network.MatterVoidPayload;
import dev.latrox.rematter.network.PipeConnectorPayload;
import io.netty.buffer.Unpooled;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.Identifier;
import net.neoforged.neoforge.network.connection.ConnectionType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Unit tests for the 0.58.0 recipe/balance overhaul, Primal rebalance, Item Pipes, Storage Bins & utility devices. */
class Overhaul0580Test {
    private static final Path RECIPE_DIR = Path.of("src/main/resources/data/rematter/recipe");
    private static final Path LOOT_DIR = Path.of("src/main/resources/data/rematter/loot_table/blocks");
    private static final Path WORLDGEN_DIR = Path.of("src/main/resources/data/rematter/worldgen");

    private static JsonObject readJson(Path p) throws Exception {
        return JsonParser.parseString(Files.readString(p)).getAsJsonObject();
    }

    @Test
    void allFourConduitFamiliesYieldEightAndFollowStrict8Plus1RingAndBasicPreSinter() throws Exception {
        Set<String> postSinter = Set.of(
                "rematter:rhevon_ingot", "rematter:lumivex_ingot", "rematter:virelite_ceramic",
                "rematter:diamond_lattice", "rematter:ender_conductor", "rematter:netherite_sheath",
                "rematter:optical_circuit", "rematter:resonant_circuit", "rematter:primal_crystal");

        for (String family : List.of("matter_cable", "fluid_pipe", "gas_pipe", "item_pipe")) {
            // 1. Basic tier: outputs 8, craftable strictly before Sinter Furnace
            JsonObject basic = readJson(RECIPE_DIR.resolve(family + ".json"));
            assertEquals(8, basic.getAsJsonObject("result").get("count").getAsInt(), family + " must output 8");
            for (var entry : basic.getAsJsonObject("key").entrySet()) {
                String ing = entry.getValue().getAsString();
                assertFalse(postSinter.contains(ing), family + " must be craftable before Sinter Furnace, found " + ing);
            }

            // 2. Upgraded tiers: strictly 8x previous + 1x center core -> 8
            String[][] upgrades = {
                    {"reinforced_" + family, family, "rematter:diamond_lattice"},
                    {"resonant_" + family, "reinforced_" + family, "rematter:ender_conductor"},
                    {"primal_" + family, "resonant_" + family, "rematter:primal_crystal"},
            };
            for (String[] u : upgrades) {
                JsonObject rec = readJson(RECIPE_DIR.resolve(u[0] + ".json"));
                assertEquals(8, rec.getAsJsonObject("result").get("count").getAsInt(), u[0] + " must output 8");
                JsonArray pat = rec.getAsJsonArray("pattern");
                assertEquals(3, pat.size(), u[0]);
                char outer = pat.get(0).getAsString().charAt(0);
                char center = pat.get(1).getAsString().charAt(1);
                String outerRow = "" + outer + outer + outer;
                String midRow = "" + outer + center + outer;
                assertEquals(List.of(outerRow, midRow, outerRow),
                        List.of(pat.get(0).getAsString(), pat.get(1).getAsString(), pat.get(2).getAsString()),
                        u[0] + " must use 8-ring pattern");
                JsonObject key = rec.getAsJsonObject("key");
                assertEquals("rematter:" + u[1], key.get(String.valueOf(outer)).getAsString(), u[0] + " outer ring must be previous tier");
                assertEquals(u[2], key.get(String.valueOf(center)).getAsString(), u[0] + " center must be " + u[2]);
            }
        }
    }

    @Test
    void cellHousingAppearsStrictlyInCellRecipesOnly() throws Exception {
        List<String> nonCellUsers = new ArrayList<>();
        try (var stream = Files.list(RECIPE_DIR)) {
            for (Path path : stream.filter(p -> p.toString().endsWith(".json")).toList()) {
                String text = Files.readString(path);
                if (!text.contains("rematter:cell_housing")) continue;
                String name = path.getFileName().toString().replace(".json", "");
                if (name.equals("cell_housing")) continue;
                boolean isCell = name.startsWith("matter_cell_") || name.equals("void_matter_cell")
                        || name.startsWith("primal_cell_");
                if (!isCell) nonCellUsers.add(name);
            }
        }
        assertEquals(List.of(), nonCellUsers, "cell_housing must only appear in Cell recipes");
    }

    @Test
    void primalCrystalOneShardFortuneOreDropsAndBoostedWorldgen() throws Exception {
        // Primal Crystal: 1x primal_shard + 1x matrix_crystal, 64k FE, 600t
        JsonObject pc = readJson(RECIPE_DIR.resolve("primal_crystal.json"));
        assertEquals(64_000, pc.get("energy").getAsInt());
        assertEquals(600, pc.get("ticks").getAsInt());
        assertEquals("rematter:primal_shard", pc.get("primary").getAsString());
        assertEquals("rematter:matrix_crystal", pc.get("secondary").getAsString());
        assertEquals("rematter:primal_crystal", pc.getAsJsonObject("result").get("id").getAsString());
        assertEquals(1, pc.getAsJsonObject("result").get("count").getAsInt());

        // Ore crushing recipes: 2x basic, 3x industrial (precision 4)
        JsonObject ore2 = readJson(RECIPE_DIR.resolve("primal_shard_from_ore.json"));
        assertEquals(2, ore2.getAsJsonObject("result").get("count").getAsInt());
        JsonObject ore3 = readJson(RECIPE_DIR.resolve("primal_shard_from_ore_industrial.json"));
        assertEquals(3, ore3.getAsJsonObject("result").get("count").getAsInt());
        assertEquals(4, ore3.get("min_precision").getAsInt());

        // Fortune ore_drops + explosion_decay on all 3 Primal Ores
        for (String ore : List.of("deepslate_primal_ore", "nether_primal_ore", "end_primal_ore")) {
            String loot = Files.readString(LOOT_DIR.resolve(ore + ".json"));
            assertTrue(loot.contains("minecraft:apply_bonus"), ore + " missing apply_bonus");
            assertTrue(loot.contains("minecraft:fortune"), ore + " missing fortune enchantment");
            assertTrue(loot.contains("minecraft:ore_drops"), ore + " missing ore_drops formula");
            assertTrue(loot.contains("minecraft:explosion_decay"), ore + " missing explosion_decay");
        }

        // Boosted worldgen counts & vein sizes
        assertEquals(5, readJson(WORLDGEN_DIR.resolve("configured_feature/deepslate_primal_ore.json")).getAsJsonObject("config").get("size").getAsInt());
        assertEquals(6, readJson(WORLDGEN_DIR.resolve("configured_feature/nether_primal_ore.json")).getAsJsonObject("config").get("size").getAsInt());
        assertEquals(6, readJson(WORLDGEN_DIR.resolve("configured_feature/end_primal_ore.json")).getAsJsonObject("config").get("size").getAsInt());
    }

    @Test
    void storageBinSpecsSideModeValidationAndConfigCardSanitization() {
        assertEquals(4_096, StorageBinTier.BASIC.capacity());
        assertEquals(16_384, StorageBinTier.REINFORCED.capacity());
        assertEquals(65_536, StorageBinTier.RESONANT.capacity());
        assertEquals(1_048_576, StorageBinTier.PRIMAL.capacity());

        int defSides = StorageBinSideMode.defaultPacked();
        assertTrue(StorageBinSideMode.validPacked(defSides));
        assertEquals(StorageBinSideMode.DISABLED, StorageBinSideMode.unpack(defSides, MachinePortMode.Side.FRONT));
        // FRONT must NEVER be non-DISABLED in validPacked
        int badFront = StorageBinSideMode.pack(defSides, MachinePortMode.Side.FRONT, StorageBinSideMode.INPUT);
        assertFalse(StorageBinSideMode.validPacked(badFront));
        // Upper junk bits rejected
        assertFalse(StorageBinSideMode.validPacked(defSides | (1 << 20)));

        // PipeTier item pacing
        assertEquals(4, PipeTier.BASIC.itemBatchSize());
        assertEquals(20, PipeTier.BASIC.itemIntervalTicks());
        assertEquals(64, PipeTier.PRIMAL.itemBatchSize());
        assertEquals(1, PipeTier.PRIMAL.itemIntervalTicks());

        // ConfigurationCardData strict round-trip & bloat stripping for all 4 new setups
        var binSetup = new ConfigurationCardData.StorageBinSetup(
                StorageBinTier.RESONANT, true, StorageBinSideMode.pack(defSides, MachinePortMode.Side.BACK, StorageBinSideMode.AUTO_EJECT),
                RedstoneMode.HIGH, false, SecurityMode.TRUSTED);
        var binCard = ConfigurationCardData.fromStorageBin(binSetup, ConfigurationCardData.MASK_SIDES | ConfigurationCardData.MASK_MODE);
        CompoundTag bloated = binCard.copyTag();
        bloated.putString("bloat", "X".repeat(16_384));
        var cleanBin = new ConfigurationCardData(bloated).sanitizedForMenu();
        assertNotNull(cleanBin);
        assertFalse(cleanBin.copyTag().contains("bloat"));
        assertEquals(binSetup, cleanBin.storageBinSetup().orElseThrow());

        var mvSetup = new ConfigurationCardData.MatterVoidSetup(
                true, List.of(Identifier.withDefaultNamespace("cobblestone"), Identifier.withDefaultNamespace("water")),
                PortSides.sanitizeMatterVoidPorts(0), RedstoneMode.LOW, true, SecurityMode.PRIVATE);
        var cleanMv = ConfigurationCardData.fromMatterVoid(mvSetup).sanitizedForMenu();
        assertNotNull(cleanMv);
        assertEquals(mvSetup, cleanMv.matterVoidSetup().orElseThrow());

        var pumpSetup = new ConfigurationCardData.FluidPumpSetup(
                PortSides.sanitizeFluidPumpPorts(0), RedstoneMode.HIGH, false, false, SecurityMode.PUBLIC);
        assertEquals(pumpSetup, ConfigurationCardData.fromFluidPump(pumpSetup).sanitizedForMenu().fluidPumpSetup().orElseThrow());
        var pumpSetupCobble = new ConfigurationCardData.FluidPumpSetup(
                PortSides.sanitizeFluidPumpPorts(0), RedstoneMode.IGNORED, true, true, SecurityMode.PRIVATE);
        assertEquals(pumpSetupCobble, ConfigurationCardData.fromFluidPump(pumpSetupCobble).sanitizedForMenu().fluidPumpSetup().orElseThrow());
        CompoundTag badPumpReplace = ConfigurationCardData.fromFluidPump(pumpSetupCobble).copyTag();
        badPumpReplace.putString("replace_drained", "yes");
        assertTrue(new ConfigurationCardData(badPumpReplace).fluidPumpSetup().isEmpty());

        var padSetup = new ConfigurationCardData.ChargingPadSetup(
                PortSides.sanitizeChargingPadPorts(0), RedstoneMode.IGNORED, true, SecurityMode.TRUSTED);
        assertEquals(padSetup, ConfigurationCardData.fromChargingPad(padSetup).sanitizedForMenu().chargingPadSetup().orElseThrow());
    }

    @Test
    void allNewCraftableProfilesExistAndAreRecoveryOnly() {
        ChemistryRegistry registry = ShippedChemistry.standalone();
        List<String> expected = List.of(
                "rematter:item_pipe", "rematter:reinforced_item_pipe", "rematter:resonant_item_pipe", "rematter:primal_item_pipe",
                "rematter:storage_bin", "rematter:reinforced_storage_bin", "rematter:resonant_storage_bin", "rematter:primal_storage_bin",
                "rematter:fluid_pump", "rematter:charging_pad", "rematter:matter_void");
        for (String id : expected) {
            var profile = registry.profile(id).orElseThrow(() -> new AssertionError("Missing profile for " + id));
            assertFalse(profile.matter().isEmpty(), id + " should recover non-empty matter");
            assertFalse(registry.synthesisPolicy().allowsItem(id), id + " must stay recovery-only (synthesis=false)");
        }
    }

    @Test
    void smeltingTicksOverflowSafeBoundaries() {
        assertEquals(20, MachineOperations.smeltingTicks(-50));
        assertEquals(20, MachineOperations.smeltingTicks(1));
        assertEquals(100, MachineOperations.smeltingTicks(200));
        assertEquals(101, MachineOperations.smeltingTicks(201));
        assertEquals(PreparationWork.MAX_TICKS, MachineOperations.smeltingTicks(Integer.MAX_VALUE));
    }

    @Test
    void strictCanonicalConfigCardPortValidationRejectsJunkAndClosedSides() {
        int pumpDef = PortSides.sanitizeFluidPumpPorts(0);
        assertTrue(PortSides.validPackedFluidPumpPorts(pumpDef));
        assertFalse(PortSides.validPackedFluidPumpPorts(pumpDef | (1 << 24)), "Upper bits must fail");
        assertFalse(PortSides.validPackedFluidPumpPorts(PortSides.with(pumpDef, MachinePortMode.Side.FRONT, MachinePortMode.AUTOMATIC)));
        assertFalse(PortSides.validPackedFluidPumpPorts(PortSides.with(pumpDef, MachinePortMode.Side.TOP, MachinePortMode.FLUID_OUTPUT)));
        assertFalse(PortSides.validPackedFluidPumpPorts(PortSides.with(pumpDef, MachinePortMode.Side.BOTTOM, MachinePortMode.FLUID_OUTPUT)));
        assertFalse(PortSides.validPackedFluidPumpPorts(PortSides.with(pumpDef, MachinePortMode.Side.LEFT, MachinePortMode.ITEM_INPUT)));

        int padDef = PortSides.sanitizeChargingPadPorts(0);
        assertTrue(PortSides.validPackedChargingPadPorts(padDef));
        assertFalse(PortSides.validPackedChargingPadPorts(padDef | (1 << 25)));
        assertFalse(PortSides.validPackedChargingPadPorts(PortSides.with(padDef, MachinePortMode.Side.TOP, MachinePortMode.POWER)));
        assertFalse(PortSides.validPackedChargingPadPorts(PortSides.with(padDef, MachinePortMode.Side.BOTTOM, MachinePortMode.FLUID_INPUT)));

        int voidDef = PortSides.sanitizeMatterVoidPorts(0);
        assertTrue(PortSides.validPackedMatterVoidPorts(voidDef));
        assertFalse(PortSides.validPackedMatterVoidPorts(voidDef | (1 << 26)));
        assertFalse(PortSides.validPackedMatterVoidPorts(PortSides.with(voidDef, MachinePortMode.Side.FRONT, MachinePortMode.AUTOMATIC)));
        assertFalse(PortSides.validPackedMatterVoidPorts(PortSides.with(voidDef, MachinePortMode.Side.BACK, MachinePortMode.POWER_OUTPUT)));

        // Raw ConfigurationCardData carrying non-canonical ports must be rejected cleanly
        var badPumpCard = ConfigurationCardData.fromFluidPump(new ConfigurationCardData.FluidPumpSetup(
                pumpDef, RedstoneMode.IGNORED, true, true, SecurityMode.PUBLIC)).copyTag();
        badPumpCard.putInt("ports", pumpDef | (1 << 24));
        assertTrue(new ConfigurationCardData(badPumpCard).fluidPumpSetup().isEmpty());

        var badPadCard = ConfigurationCardData.fromChargingPad(new ConfigurationCardData.ChargingPadSetup(
                padDef, RedstoneMode.IGNORED, true, SecurityMode.PUBLIC)).copyTag();
        badPadCard.putInt("ports", PortSides.with(padDef, MachinePortMode.Side.TOP, MachinePortMode.AUTOMATIC));
        assertTrue(new ConfigurationCardData(badPadCard).chargingPadSetup().isEmpty());

        var badVoidCard = ConfigurationCardData.fromMatterVoid(new ConfigurationCardData.MatterVoidSetup(
                false, List.of(), voidDef, RedstoneMode.IGNORED, true, SecurityMode.PUBLIC)).copyTag();
        badVoidCard.putInt("ports", PortSides.with(voidDef, MachinePortMode.Side.FRONT, MachinePortMode.AUTOMATIC));
        assertTrue(new ConfigurationCardData(badVoidCard).matterVoidSetup().isEmpty());
    }

    @Test
    void matterVoidConfigurePayloadRejectsMalformedCountsAndIds() {
        // Negative count must throw instead of silently becoming an empty blacklist
        var negBuf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.NEOFORGE);
        negBuf.writeVarInt(1);
        negBuf.writeVarInt(0);
        negBuf.writeVarInt(1);
        negBuf.writeBoolean(false);
        negBuf.writeVarInt(-1);
        assertThrows(IllegalArgumentException.class, () -> MatterVoidPayload.Configure.CODEC.decode(negBuf));

        // Count > 8 must throw
        var overBuf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.NEOFORGE);
        overBuf.writeVarInt(1);
        overBuf.writeVarInt(0);
        overBuf.writeVarInt(1);
        overBuf.writeBoolean(false);
        overBuf.writeVarInt(9);
        assertThrows(IllegalArgumentException.class, () -> MatterVoidPayload.Configure.CODEC.decode(overBuf));

        // Invalid identifier entry must throw instead of dropping entry from blacklist
        var badIdBuf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.NEOFORGE);
        badIdBuf.writeVarInt(1);
        badIdBuf.writeVarInt(0);
        badIdBuf.writeVarInt(1);
        badIdBuf.writeBoolean(false);
        badIdBuf.writeVarInt(1);
        badIdBuf.writeUtf("NOT VALID::ID");
        assertThrows(IllegalArgumentException.class, () -> MatterVoidPayload.Configure.CODEC.decode(badIdBuf));

        // Empty-path identifier "minecraft:" must throw
        var emptyPathBuf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.NEOFORGE);
        emptyPathBuf.writeVarInt(1);
        emptyPathBuf.writeVarInt(0);
        emptyPathBuf.writeVarInt(1);
        emptyPathBuf.writeBoolean(false);
        emptyPathBuf.writeVarInt(1);
        emptyPathBuf.writeUtf("minecraft:");
        assertThrows(IllegalArgumentException.class, () -> MatterVoidPayload.Configure.CODEC.decode(emptyPathBuf));

        // Duplicate entries must throw
        var dupBuf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.NEOFORGE);
        dupBuf.writeVarInt(1);
        dupBuf.writeVarInt(0);
        dupBuf.writeVarInt(1);
        dupBuf.writeBoolean(false);
        dupBuf.writeVarInt(2);
        dupBuf.writeUtf("minecraft:diamond");
        dupBuf.writeUtf("minecraft:diamond");
        assertThrows(IllegalArgumentException.class, () -> MatterVoidPayload.Configure.CODEC.decode(dupBuf));

        // Negative expectedRevision AND negative clientSeq must throw
        var negRevBuf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.NEOFORGE);
        negRevBuf.writeVarInt(1);
        negRevBuf.writeVarInt(-1);
        negRevBuf.writeVarInt(1);
        negRevBuf.writeBoolean(false);
        negRevBuf.writeVarInt(0);
        assertThrows(IllegalArgumentException.class, () -> MatterVoidPayload.Configure.CODEC.decode(negRevBuf));

        var negSeqBuf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.NEOFORGE);
        negSeqBuf.writeVarInt(1);
        negSeqBuf.writeVarInt(0);
        negSeqBuf.writeVarInt(-1);
        negSeqBuf.writeBoolean(false);
        negSeqBuf.writeVarInt(0);
        assertThrows(IllegalArgumentException.class, () -> MatterVoidPayload.Configure.CODEC.decode(negSeqBuf));

        // Deliberate valid empty list & dedicated Rename packet round-trip cleanly
        var okBuf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.NEOFORGE);
        MatterVoidPayload.Configure.CODEC.encode(okBuf, new MatterVoidPayload.Configure(2, 4, 7, false, List.of()));
        var decoded = MatterVoidPayload.Configure.CODEC.decode(okBuf);
        assertEquals(2, decoded.containerId());
        assertEquals(4, decoded.expectedRevision());
        assertEquals(7, decoded.clientSeq());
        assertFalse(decoded.filterWhitelist());
        assertEquals(List.of(), decoded.filterIds());

        var renameBuf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.NEOFORGE);
        MatterVoidPayload.Rename.CODEC.encode(renameBuf, new MatterVoidPayload.Rename(3, "Trash Unit"));
        var decodedRename = MatterVoidPayload.Rename.CODEC.decode(renameBuf);
        assertEquals(3, decodedRename.containerId());
        assertEquals("Trash Unit", decodedRename.customName());
    }

    @Test
    void pipeValveLangAndDocsAccuracyChecks() throws Exception {
        String en = Files.readString(Path.of("src/main/resources/assets/rematter/lang/en_us.json"));
        String de = Files.readString(Path.of("src/main/resources/assets/rematter/lang/de_de.json"));
        assertTrue(en.contains("items/t"), "English Pipe Valve rate cap must mention items/t");
        assertTrue(de.contains("Items/t"), "German Pipe Valve rate cap must mention Items/t");

        String visual = Files.readString(Path.of("docs/visual-style.md"));
        assertTrue(visual.contains("Fluid/Gas/Item Pipe Extract/Insert collars"), "visual-style.md must cover Item Pipe collars");

        String dataPacks = Files.readString(Path.of("docs/data-packs.md"));
        assertTrue(dataPacks.contains("one hand crank supplies 40 work units"), "data-packs.md must specify 40 work units");
        assertFalse(dataPacks.contains("one hand crank supplies 80 work units"), "data-packs.md must not say 80 work units");

        String primalGuide = Files.readString(Path.of("src/main/resources/assets/rematter/guides/rematter/guide/primal.md"));
        assertTrue(primalGuide.contains("requiring empty, settled Primal Cells"), "primal.md must state empty cell requirement");
    }

    @Test
    void pipeConnectorConfigStrictNbtAndFilteringRules() {
        assertTrue(PipeConnectorConfig.DEFAULT.isDefault());
        assertTrue(PipeConnectorConfig.DEFAULT.allowsResource(Identifier.withDefaultNamespace("iron_ingot"), null));

        var cfg = new PipeConnectorConfig(
                PipeDistributionMode.FARTHEST_FIRST, 3, RedstoneMode.HIGH, true,
                List.of(Identifier.withDefaultNamespace("iron_ingot"), Identifier.withDefaultNamespace("gold_ingot")));
        assertFalse(cfg.isDefault());
        assertTrue(cfg.allowsResource(Identifier.withDefaultNamespace("iron_ingot"), null));
        assertTrue(cfg.allowsResource(null, Identifier.withDefaultNamespace("gold_ingot")));
        assertFalse(cfg.allowsResource(Identifier.withDefaultNamespace("diamond"), null));

        // Strict round-trip via NBT
        CompoundTag saved = cfg.toTag();
        assertEquals(cfg, PipeConnectorConfig.fromTagStrict(saved));
        assertEquals(PipeConnectorConfig.DEFAULT, PipeConnectorConfig.fromTagStrict(new CompoundTag()));

        // Clamping in constructor (priority, PULSE redstone, duplicate & >8 filters)
        List<Identifier> tenIds = new ArrayList<>();
        for (int i = 0; i < 10; i++) tenIds.add(Identifier.withDefaultNamespace("item_" + i));
        tenIds.add(Identifier.withDefaultNamespace("item_0"));
        var clamped = new PipeConnectorConfig(PipeDistributionMode.NEAREST_FIRST, 99, RedstoneMode.PULSE, false, tenIds);
        assertEquals(PipeConnectorConfig.MAX_PRIORITY, clamped.priority());
        assertEquals(RedstoneMode.IGNORED, clamped.redstoneMode());
        assertEquals(PipeConnectorConfig.MAX_FILTER_ENTRIES, clamped.filterIds().size());

        // Strict parser MUST reject unknown keys, out-of-range priority, PULSE redstone, bad distribution, bad/dup filter IDs
        CompoundTag unknownKey = cfg.toTag();
        unknownKey.putInt("extra", 1);
        assertNull(PipeConnectorConfig.fromTagStrict(unknownKey));

        CompoundTag badPrio = cfg.toTag();
        badPrio.putInt("priority", 5);
        assertNull(PipeConnectorConfig.fromTagStrict(badPrio));

        CompoundTag pulseRs = cfg.toTag();
        pulseRs.putString("redstone", "pulse");
        assertNull(PipeConnectorConfig.fromTagStrict(pulseRs));

        CompoundTag badDist = cfg.toTag();
        badDist.putString("distribution", "random");
        assertNull(PipeConnectorConfig.fromTagStrict(badDist));

        CompoundTag dupFilters = new CompoundTag();
        var dupList = new net.minecraft.nbt.ListTag();
        dupList.add(net.minecraft.nbt.StringTag.valueOf("minecraft:stone"));
        dupList.add(net.minecraft.nbt.StringTag.valueOf("minecraft:stone"));
        dupFilters.put("filters", dupList);
        assertNull(PipeConnectorConfig.fromTagStrict(dupFilters));

        // A04: Non-binary whitelist bytes (2b, -1b), empty-path IDs ("minecraft:"), and 247-char unprefixed paths (257 after normalization) MUST fail strictly!
        for (byte badWl : new byte[]{2, -1}) {
            CompoundTag badWlTag = new CompoundTag();
            badWlTag.putByte("whitelist", badWl);
            assertNull(PipeConnectorConfig.fromTagStrict(badWlTag), "whitelist=" + badWl + "b must be rejected");
        }
        for (byte okWl : new byte[]{0, 1}) {
            CompoundTag okWlTag = new CompoundTag();
            okWlTag.putByte("whitelist", okWl);
            var parsedWl = PipeConnectorConfig.fromTagStrict(okWlTag);
            assertNotNull(parsedWl);
            assertEquals(okWl == 1, parsedWl.filterWhitelist());
        }
        CompoundTag emptyPathTag = new CompoundTag();
        var emptyPathList = new net.minecraft.nbt.ListTag();
        emptyPathList.add(net.minecraft.nbt.StringTag.valueOf("minecraft:"));
        emptyPathTag.put("filters", emptyPathList);
        assertNull(PipeConnectorConfig.fromTagStrict(emptyPathTag), "Empty-path ID 'minecraft:' must be rejected");

        CompoundTag overflowNormTag = new CompoundTag();
        var overflowNormList = new net.minecraft.nbt.ListTag();
        overflowNormList.add(net.minecraft.nbt.StringTag.valueOf("a".repeat(247))); // becomes "minecraft:" + 247 = 257 > 256!
        overflowNormTag.put("filters", overflowNormList);
        assertNull(PipeConnectorConfig.fromTagStrict(overflowNormTag), "247-char unprefixed path (>256 normalized) must be rejected");

        CompoundTag maxNormTag = new CompoundTag();
        var maxNormList = new net.minecraft.nbt.ListTag();
        maxNormList.add(net.minecraft.nbt.StringTag.valueOf("a".repeat(246))); // becomes "minecraft:" + 246 = 256 == max!
        maxNormTag.put("filters", maxNormList);
        var maxNormParsed = PipeConnectorConfig.fromTagStrict(maxNormTag);
        assertNotNull(maxNormParsed);
        assertEquals(1, maxNormParsed.filterIds().size());

        // A05: PipeConnectorPayload.ConfigureSide.CODEC strict write validation
        var badDirBuf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.NEOFORGE);
        badDirBuf.writeVarInt(1); badDirBuf.writeVarInt(1); badDirBuf.writeVarInt(6); // invalid Direction
        badDirBuf.writeVarInt(0); cfg.encode(badDirBuf);
        assertThrows(IllegalArgumentException.class, () -> PipeConnectorPayload.ConfigureSide.CODEC.decode(badDirBuf));

        var badOvBuf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.NEOFORGE);
        badOvBuf.writeVarInt(1); badOvBuf.writeVarInt(1); badOvBuf.writeVarInt(Direction.EAST.ordinal());
        badOvBuf.writeVarInt(99); cfg.encode(badOvBuf); // invalid PipeSideOverride
        assertThrows(IllegalArgumentException.class, () -> PipeConnectorPayload.ConfigureSide.CODEC.decode(badOvBuf));

        var badPrioBuf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.NEOFORGE);
        badPrioBuf.writeVarInt(1); badPrioBuf.writeVarInt(1); badPrioBuf.writeVarInt(Direction.EAST.ordinal());
        badPrioBuf.writeVarInt(PipeSideOverride.EXTRACT.ordinal());
        badPrioBuf.writeVarInt(0); badPrioBuf.writeVarInt(5); badPrioBuf.writeVarInt(0); badPrioBuf.writeBoolean(false); badPrioBuf.writeVarInt(0);
        assertThrows(IllegalArgumentException.class, () -> PipeConnectorPayload.ConfigureSide.CODEC.decode(badPrioBuf));

        var pulseBuf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.NEOFORGE);
        pulseBuf.writeVarInt(1); pulseBuf.writeVarInt(1); pulseBuf.writeVarInt(Direction.EAST.ordinal());
        pulseBuf.writeVarInt(PipeSideOverride.EXTRACT.ordinal());
        pulseBuf.writeVarInt(0); pulseBuf.writeVarInt(0); pulseBuf.writeVarInt(RedstoneMode.PULSE.ordinal()); pulseBuf.writeBoolean(false); pulseBuf.writeVarInt(0);
        assertThrows(IllegalArgumentException.class, () -> PipeConnectorPayload.ConfigureSide.CODEC.decode(pulseBuf));

        var dupPktBuf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.NEOFORGE);
        dupPktBuf.writeVarInt(1); dupPktBuf.writeVarInt(1); dupPktBuf.writeVarInt(Direction.EAST.ordinal());
        dupPktBuf.writeVarInt(PipeSideOverride.INSERT.ordinal());
        dupPktBuf.writeVarInt(0); dupPktBuf.writeVarInt(0); dupPktBuf.writeVarInt(0); dupPktBuf.writeBoolean(true);
        dupPktBuf.writeVarInt(2); dupPktBuf.writeUtf("minecraft:iron_ingot"); dupPktBuf.writeUtf("minecraft:iron_ingot");
        assertThrows(IllegalArgumentException.class, () -> PipeConnectorPayload.ConfigureSide.CODEC.decode(dupPktBuf));

        var validPktBuf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.NEOFORGE);
        var sentPkt = new PipeConnectorPayload.ConfigureSide(4, 9, Direction.SOUTH, PipeSideOverride.INSERT, cfg);
        PipeConnectorPayload.ConfigureSide.CODEC.encode(validPktBuf, sentPkt);
        assertEquals(sentPkt, PipeConnectorPayload.ConfigureSide.CODEC.decode(validPktBuf));

        // Distribution enum cycling
        assertEquals(PipeDistributionMode.NEAREST_FIRST, PipeDistributionMode.ROUND_ROBIN.next(true));
        assertEquals(PipeDistributionMode.FARTHEST_FIRST, PipeDistributionMode.NEAREST_FIRST.next(true));
        assertEquals(PipeDistributionMode.ROUND_ROBIN, PipeDistributionMode.FARTHEST_FIRST.next(true));
        assertEquals(PipeDistributionMode.FARTHEST_FIRST, PipeDistributionMode.ROUND_ROBIN.next(false));
    }

    @Test
    void matterVoidDraftStatePreservesUnconfirmedEditsAcrossResizeAndModeToggle() {
        var diamond = Identifier.withDefaultNamespace("diamond");
        var gold = Identifier.withDefaultNamespace("gold_ingot");
        var emerald = Identifier.withDefaultNamespace("emerald");

        var draft = new MatterVoidMenu.DraftState();
        // Initial open: empty Blacklist, rev 0, syncVer 0, appliedSeq 0
        draft.onInit(false, List.of(), 0, 0, 0);
        assertFalse(draft.whitelist());
        assertEquals(List.of(), draft.filterIds());

        // 1. Add diamond (pkt1: rev=0, seq=1)
        var pkt1 = draft.recordLocalEdit(10, false, List.of(diamond));
        assertEquals(0, pkt1.expectedRevision());
        assertEquals(1, pkt1.clientSeq());
        assertEquals(List.of(diamond), pkt1.filterIds());

        // 2. Window resize triggers init() BEFORE server reply arrives (menu still shows empty rev 0, appliedSeq 0)
        draft.onInit(false, List.of(), 0, 0, 0);
        assertEquals(List.of(diamond), draft.filterIds(), "Resize init() must NEVER wipe unconfirmed diamond entry");
        assertEquals(0, draft.baseRevision());

        // 3. Add gold before reply 1 arrives (pkt2 must carry BOTH diamond & gold!)
        var nextList = new ArrayList<>(draft.filterIds());
        nextList.add(gold);
        var pkt2 = draft.recordLocalEdit(10, false, nextList);
        assertEquals(0, pkt2.expectedRevision());
        assertEquals(2, pkt2.clientSeq());
        assertEquals(List.of(diamond, gold), pkt2.filterIds());

        // 4. Delayed ack for pkt1 arrives (rev=1, appliedSeq=1 < pending=2) -> must keep [diamond, gold]
        draft.syncFromServer(false, List.of(diamond), 1, 1, 1);
        assertEquals(List.of(diamond, gold), draft.filterIds());

        // 5. Ack for pkt2 arrives (rev=2, appliedSeq=2 == pending=2) -> confirms [diamond, gold] & baseRevision=2
        draft.syncFromServer(false, List.of(diamond, gold), 2, 2, 2);
        assertEquals(List.of(diamond, gold), draft.filterIds());
        assertEquals(2, draft.baseRevision());

        // 6. Toggle Blacklist -> Whitelist across resize + delayed ack -> Whitelist preserved throughout!
        var pktMode = draft.recordLocalEdit(10, true, draft.filterIds());
        assertTrue(pktMode.filterWhitelist());
        assertEquals(3, pktMode.clientSeq());
        draft.onInit(false, List.of(diamond, gold), 2, 2, 2); // resize before ack!
        assertTrue(draft.whitelist(), "Resize init() must preserve unconfirmed Whitelist toggle");
        draft.syncFromServer(true, List.of(diamond, gold), 3, 3, 3);
        assertTrue(draft.whitelist());
        assertEquals(3, draft.baseRevision());

        // 7. Concurrent viewer rejection echo snaps cleanly to authoritative server state
        draft.recordLocalEdit(10, false, List.of()); // seq=4
        draft.syncFromServer(false, List.of(emerald), 5, 4, 4);
        assertEquals(List.of(emerald), draft.filterIds());
        assertEquals(5, draft.baseRevision());
    }

    @Test
    void pipeConnectorDraftStatePreservesPerSideEditsAcrossSwitchAndResize() {
        var srvOv = new java.util.EnumMap<Direction, PipeSideOverride>(Direction.class);
        var srvCfg = new java.util.EnumMap<Direction, PipeConnectorConfig>(Direction.class);
        for (Direction d : Direction.values()) {
            srvOv.put(d, PipeSideOverride.AUTO);
            srvCfg.put(d, PipeConnectorConfig.DEFAULT);
        }

        var draft = new PipeConnectorMenu.DraftState();
        draft.onInit(srvOv::get, srvCfg::get, 0, 0);

        // 1. Edit WEST: AUTO -> EXTRACT (seq=1)
        var p1 = draft.recordLocalEdit(20, Direction.WEST, PipeSideOverride.EXTRACT, PipeConnectorConfig.DEFAULT);
        assertEquals(1, p1.clientSeq());
        assertEquals(PipeSideOverride.EXTRACT, draft.overrideOf(Direction.WEST));

        // 2. Switch to NORTH and back to WEST before reply -> WEST must retain EXTRACT!
        draft.syncFromServer(srvOv::get, srvCfg::get, 0, 0, Direction.NORTH);
        draft.syncFromServer(srvOv::get, srvCfg::get, 0, 0, Direction.WEST);
        assertEquals(PipeSideOverride.EXTRACT, draft.overrideOf(Direction.WEST),
                "A03: Switching WEST -> NORTH -> WEST before ack must preserve pending EXTRACT override");

        // 3. Bump WEST priority to +1 -> sends BOTH EXTRACT and priority +1 (seq=2)!
        var prio1Cfg = new PipeConnectorConfig(PipeDistributionMode.ROUND_ROBIN, 1, RedstoneMode.IGNORED, false, List.of());
        var p2 = draft.recordLocalEdit(20, Direction.WEST, draft.overrideOf(Direction.WEST), prio1Cfg);
        assertEquals(PipeSideOverride.EXTRACT, p2.override());
        assertEquals(1, p2.config().priority());
        assertEquals(2, p2.clientSeq());

        // 4. Window resize (onInit) BEFORE ack -> still preserves EXTRACT + priority +1!
        draft.onInit(srvOv::get, srvCfg::get, 0, 0);
        assertEquals(PipeSideOverride.EXTRACT, draft.overrideOf(Direction.WEST));
        assertEquals(1, draft.configOf(Direction.WEST).priority());

        // 5. Delayed ack 1 arrives (appliedSeq=1 < pending[WEST]=2, NORTH updated by another player) -> NORTH updates, WEST keeps EXTRACT/+1!
        srvOv.put(Direction.WEST, PipeSideOverride.EXTRACT);
        srvOv.put(Direction.NORTH, PipeSideOverride.INSERT);
        draft.syncFromServer(srvOv::get, srvCfg::get, 1, 1, Direction.WEST);
        assertEquals(PipeSideOverride.INSERT, draft.overrideOf(Direction.NORTH), "Confirmed side NORTH updates cleanly");
        assertEquals(PipeSideOverride.EXTRACT, draft.overrideOf(Direction.WEST));
        assertEquals(1, draft.configOf(Direction.WEST).priority());

        // 6. Ack 2 arrives (appliedSeq=2) -> WEST confirms EXTRACT/+1
        srvCfg.put(Direction.WEST, prio1Cfg);
        draft.syncFromServer(srvOv::get, srvCfg::get, 2, 2, Direction.WEST);
        assertEquals(PipeSideOverride.EXTRACT, draft.overrideOf(Direction.WEST));
        assertEquals(1, draft.configOf(Direction.WEST).priority());

        // 7. Conduit arm EAST edited to EXTRACT+filter (seq=3), server normalizes back to AUTO+DEFAULT -> snaps cleanly!
        draft.recordLocalEdit(20, Direction.EAST, PipeSideOverride.EXTRACT, prio1Cfg);
        assertEquals(PipeSideOverride.EXTRACT, draft.overrideOf(Direction.EAST));
        draft.syncFromServer(srvOv::get, srvCfg::get, 3, 3, Direction.EAST); // server still has AUTO+DEFAULT on EAST!
        assertEquals(PipeSideOverride.AUTO, draft.overrideOf(Direction.EAST),
                "Server-normalized conduit side must snap back to AUTO upon ack");
        assertTrue(draft.configOf(Direction.EAST).isDefault());
    }

    @Test
    void rev6ConfigCardPipeConnectorMatterVoidPausedAndFluidPumpAudioProfile() throws Exception {
        // 1. PipeConnectorSetup strict round-trip, bloat stripping & malformed rejection
        var connSetup = new ConfigurationCardData.PipeConnectorSetup(
                PipeMedium.ITEM, PipeSideOverride.EXTRACT, PipeDistributionMode.FARTHEST_FIRST,
                -3, RedstoneMode.LOW, true,
                List.of(Identifier.withDefaultNamespace("iron_ingot"), Identifier.withDefaultNamespace("gold_ingot")),
                SecurityMode.TRUSTED);
        var connCard = ConfigurationCardData.fromPipeConnector(connSetup,
                ConfigurationCardData.MASK_MODE | ConfigurationCardData.MASK_THRESHOLDS);
        CompoundTag bloated = connCard.copyTag();
        bloated.putString("extra_junk", "Z".repeat(4096));
        var cleanConn = new ConfigurationCardData(bloated).sanitizedForMenu();
        assertNotNull(cleanConn);
        assertFalse(cleanConn.copyTag().contains("extra_junk"));
        assertEquals(connSetup, cleanConn.pipeConnectorSetup().orElseThrow());
        assertEquals(ConfigurationCardData.MASK_MODE | ConfigurationCardData.MASK_THRESHOLDS, cleanConn.applyMask());

        CompoundTag badMed = connCard.copyTag();
        badMed.putString("medium", "plasma");
        assertTrue(new ConfigurationCardData(badMed).pipeConnectorSetup().isEmpty());

        CompoundTag badPrio = connCard.copyTag();
        badPrio.putInt("priority", 9);
        assertTrue(new ConfigurationCardData(badPrio).pipeConnectorSetup().isEmpty());

        CompoundTag badPulse = connCard.copyTag();
        badPulse.putString("redstone_mode", "pulse");
        assertTrue(new ConfigurationCardData(badPulse).pipeConnectorSetup().isEmpty());

        // 2. MatterVoidSetup paused persistence & safe default (true) when absent + strict ByteTag rejection
        var mvPaused = new ConfigurationCardData.MatterVoidSetup(
                true, List.of(Identifier.withDefaultNamespace("dirt")),
                PortSides.sanitizeMatterVoidPorts(0), RedstoneMode.IGNORED, true, true, SecurityMode.PUBLIC);
        var mvActive = new ConfigurationCardData.MatterVoidSetup(
                true, List.of(Identifier.withDefaultNamespace("dirt")),
                PortSides.sanitizeMatterVoidPorts(0), RedstoneMode.IGNORED, true, false, SecurityMode.PUBLIC);
        assertTrue(ConfigurationCardData.fromMatterVoid(mvPaused).matterVoidSetup().orElseThrow().paused());
        assertFalse(ConfigurationCardData.fromMatterVoid(mvActive).matterVoidSetup().orElseThrow().paused());
        CompoundTag legacyMv = ConfigurationCardData.fromMatterVoid(mvActive).copyTag();
        legacyMv.remove("paused");
        assertTrue(new ConfigurationCardData(legacyMv).matterVoidSetup().orElseThrow().paused(),
                "Missing 'paused' field in older MatterVoid card must default safely to paused=true");
        CompoundTag badPaused = ConfigurationCardData.fromMatterVoid(mvActive).copyTag();
        badPaused.putString("paused", "false");
        assertTrue(new ConfigurationCardData(badPaused).matterVoidSetup().isEmpty());
        CompoundTag badPausedByte = ConfigurationCardData.fromMatterVoid(mvActive).copyTag();
        badPausedByte.putByte("paused", (byte) 2);
        assertTrue(new ConfigurationCardData(badPausedByte).matterVoidSetup().isEmpty());

        // P0-01: Empty-path filter ("minecraft:") and duplicate canonical IDs ("stone" + "minecraft:stone") MUST be rejected!
        CompoundTag emptyPathMv = ConfigurationCardData.fromMatterVoid(mvActive).copyTag();
        var emptyPathList = new net.minecraft.nbt.ListTag();
        emptyPathList.add(net.minecraft.nbt.StringTag.valueOf("minecraft:"));
        emptyPathMv.put("filters", emptyPathList);
        assertTrue(new ConfigurationCardData(emptyPathMv).matterVoidSetup().isEmpty(),
                "P0-01: MatterVoid card must reject empty-path identifier");
        assertNull(new ConfigurationCardData(emptyPathMv).sanitizedForMenu(),
                "P0-01: sanitizedForMenu must reject empty-path MatterVoid filter");

        CompoundTag dupCanonMv = ConfigurationCardData.fromMatterVoid(mvActive).copyTag();
        var dupCanonList = new net.minecraft.nbt.ListTag();
        dupCanonList.add(net.minecraft.nbt.StringTag.valueOf("stone"));
        dupCanonList.add(net.minecraft.nbt.StringTag.valueOf("minecraft:stone"));
        dupCanonMv.put("filters", dupCanonList);
        assertTrue(new ConfigurationCardData(dupCanonMv).matterVoidSetup().isEmpty(),
                "P0-01: MatterVoid card must reject duplicate canonical IDs");
        assertNull(new ConfigurationCardData(dupCanonMv).sanitizedForMenu(),
                "P0-01: sanitizedForMenu must reject duplicate canonical MatterVoid filters");

        // P2-04: Direct MatterVoidSetup constructor accepts intentionally empty list, strictly rejects null, empty path, overlong, duplicate, and >8 entries!
        int validVoidPorts = PortSides.sanitizeMatterVoidPorts(0);
        var emptyIntentional = new ConfigurationCardData.MatterVoidSetup(
                true, List.of(), validVoidPorts, RedstoneMode.IGNORED, true, true, SecurityMode.PUBLIC);
        assertTrue(emptyIntentional.filterIds().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new ConfigurationCardData.MatterVoidSetup(
                true, java.util.Arrays.asList((Identifier) null), validVoidPorts, RedstoneMode.IGNORED, true, false, SecurityMode.PUBLIC));
        assertThrows(IllegalArgumentException.class, () -> new ConfigurationCardData.MatterVoidSetup(
                true, List.of(Identifier.fromNamespaceAndPath("minecraft", "")), validVoidPorts, RedstoneMode.IGNORED, true, false, SecurityMode.PUBLIC));
        assertThrows(IllegalArgumentException.class, () -> new ConfigurationCardData.MatterVoidSetup(
                true, List.of(Identifier.fromNamespaceAndPath("minecraft", "a".repeat(247))), validVoidPorts, RedstoneMode.IGNORED, true, false, SecurityMode.PUBLIC));
        assertThrows(IllegalArgumentException.class, () -> new ConfigurationCardData.MatterVoidSetup(
                true, List.of(Identifier.parse("stone"), Identifier.withDefaultNamespace("stone")), validVoidPorts, RedstoneMode.IGNORED, true, false, SecurityMode.PUBLIC));
        var nineIds = java.util.stream.IntStream.range(0, 9)
                .mapToObj(i -> Identifier.withDefaultNamespace("item_" + i)).toList();
        assertThrows(IllegalArgumentException.class, () -> new ConfigurationCardData.MatterVoidSetup(
                true, nineIds, validVoidPorts, RedstoneMode.IGNORED, true, false, SecurityMode.PUBLIC));

        // 3. MachineAudioProfile loads fluid_pump with 16-tick piston cycle from shipped machine_audio.json
        var parsed = dev.latrox.rematter.client.MachineAudioProfile.parse(
                java.nio.file.Files.readString(java.nio.file.Path.of("src/main/resources/assets/rematter/machine_audio.json")));
        assertNull(parsed.failure());
        var pumpProfile = parsed.machines().get("fluid_pump");
        assertNotNull(pumpProfile, "machine_audio.json must define fluid_pump profile");
        assertEquals("fluid_pump", pumpProfile.role());
        assertEquals("rematter:fluid_pump_work", pumpProfile.loop().event());
        assertEquals(1, pumpProfile.cues().size());
        assertEquals("rematter:fluid_pump_cycle", pumpProfile.cues().getFirst().event());
        assertEquals(16.0, pumpProfile.cues().getFirst().period(), 1e-6);
        assertNotNull(pumpProfile.accent());
        assertEquals("rematter:fluid_pump_accent", pumpProfile.accent().event());
    }
}
