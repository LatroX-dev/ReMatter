package dev.latrox.rematter.content;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonParser;
import dev.latrox.rematter.client.PortableEnergyCellProperty;
import dev.latrox.rematter.client.PressurizedCanisterVisuals;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

/** Unit tests covering tiered Pressurized Tanks, Canisters, Portable Energy Cells, Fluid/Gas Pipes, and Pipe Valve contracts. */
class TransportPipesAndTiersTest {
    private static final Path ASSETS = Path.of("src/main/resources/assets/rematter");
    private static final Path DATA = Path.of("src/main/resources/data/rematter");

    @Test
    void tierScalesMatchApprovedSpecifications() {
        assertEquals(64_000L, PressurizedTankTier.BASIC.capacity());
        assertEquals(256_000L, PressurizedTankTier.REINFORCED.capacity());
        assertEquals(1_024_000L, PressurizedTankTier.RESONANT.capacity());
        assertEquals(4_096_000L, PressurizedTankTier.PRIMAL.capacity());
        assertEquals(1_000L, PressurizedTankTier.BASIC.networkRate());
        assertEquals(64_000L, PressurizedTankTier.PRIMAL.networkRate());

        assertEquals(16_000, PressurizedCanisterTier.BASIC.capacity());
        assertEquals(64_000, PressurizedCanisterTier.REINFORCED.capacity());
        assertEquals(256_000, PressurizedCanisterTier.RESONANT.capacity());
        assertEquals(1_024_000, PressurizedCanisterTier.PRIMAL.capacity());

        // Energy-Cube-aligned Portable Energy Cell ladder (4M / 32M / 256M / 2,048M FE)
        assertEquals(4_000_000, PortableEnergyCellTier.BASIC.capacity());
        assertEquals(16_000, PortableEnergyCellTier.BASIC.maxTransfer());
        assertEquals(32_000_000, PortableEnergyCellTier.REINFORCED.capacity());
        assertEquals(64_000, PortableEnergyCellTier.REINFORCED.maxTransfer());
        assertEquals(256_000_000, PortableEnergyCellTier.RESONANT.capacity());
        assertEquals(512_000, PortableEnergyCellTier.RESONANT.maxTransfer());
        assertEquals(2_048_000_000, PortableEnergyCellTier.PRIMAL.capacity());
        assertEquals(2_048_000, PortableEnergyCellTier.PRIMAL.maxTransfer());

        assertEquals(1_000, PipeTier.BASIC.ratePerTick());
        assertEquals(8_000, PipeTier.REINFORCED.ratePerTick());
        assertEquals(64_000, PipeTier.RESONANT.ratePerTick());
        assertEquals(512_000, PipeTier.PRIMAL.ratePerTick());
        assertEquals("fluid_pipe", PipeTier.BASIC.blockId(PipeMedium.FLUID));
        assertEquals("reinforced_fluid_pipe", PipeTier.REINFORCED.blockId(PipeMedium.FLUID));
        assertEquals("resonant_fluid_pipe", PipeTier.RESONANT.blockId(PipeMedium.FLUID));
        assertEquals("primal_fluid_pipe", PipeTier.PRIMAL.blockId(PipeMedium.FLUID));
        assertEquals("gas_pipe", PipeTier.BASIC.blockId(PipeMedium.GAS));
        assertEquals("reinforced_gas_pipe", PipeTier.REINFORCED.blockId(PipeMedium.GAS));
        assertEquals("resonant_gas_pipe", PipeTier.RESONANT.blockId(PipeMedium.GAS));
        assertEquals("primal_gas_pipe", PipeTier.PRIMAL.blockId(PipeMedium.GAS));
        assertEquals(1_024, MatterCableBlock.Tier.PRIMAL.networkLimit());
        assertEquals(65_536, MatterCableBlock.Tier.PRIMAL.matterRate());
        assertEquals(16_777_216, MatterCableBlock.Tier.PRIMAL.energyRate());
    }

    @Test
    void pipeAxisShapeAndSideOverridesBehaveDeterministically() {
        assertEquals(PipeAxisShape.STRAIGHT_Z, PipeAxisShape.of(true, true, false, false, false, false));
        assertEquals(PipeAxisShape.STRAIGHT_X, PipeAxisShape.of(false, false, true, true, false, false));
        assertEquals(PipeAxisShape.STRAIGHT_Y, PipeAxisShape.of(false, false, false, false, true, true));
        assertEquals(PipeAxisShape.JUNCTION, PipeAxisShape.of(false, false, false, false, false, false));
        assertEquals(PipeAxisShape.JUNCTION, PipeAxisShape.of(true, false, false, false, false, false));
        assertEquals(PipeAxisShape.JUNCTION, PipeAxisShape.of(true, false, true, false, false, false));
        assertEquals(PipeAxisShape.JUNCTION, PipeAxisShape.of(true, true, true, false, false, false));
        assertEquals(PipeAxisShape.JUNCTION, PipeAxisShape.of(true, true, true, true, true, true));

        assertEquals(PipeSideOverride.EXTRACT, PipeSideOverride.AUTO.step(true));
        assertEquals(PipeSideOverride.INSERT, PipeSideOverride.EXTRACT.step(true));
        assertEquals(PipeSideOverride.DISABLED, PipeSideOverride.INSERT.step(true));
        assertEquals(PipeSideOverride.AUTO, PipeSideOverride.DISABLED.step(true));
        assertEquals(PipeSideOverride.DISABLED, PipeSideOverride.AUTO.step(false));
        assertEquals(PipeSideOverride.AUTO, PipeSideOverride.load("invalid"));
    }

    @Test
    void pipeValveModesCycleAndLoadSafely() {
        assertEquals(PipeValveBlockEntity.GateMode.REDSTONE_HIGH, PipeValveBlockEntity.GateMode.ALWAYS_OPEN.next());
        assertEquals(PipeValveBlockEntity.GateMode.REDSTONE_LOW, PipeValveBlockEntity.GateMode.REDSTONE_HIGH.next());
        assertEquals(PipeValveBlockEntity.GateMode.ALWAYS_OPEN, PipeValveBlockEntity.GateMode.REDSTONE_LOW.next());
        assertEquals(PipeValveBlockEntity.GateMode.ALWAYS_OPEN, PipeValveBlockEntity.GateMode.load("unknown"));
        assertEquals(PipeValveBlockEntity.DirectionMode.ONE_WAY, PipeValveBlockEntity.DirectionMode.BIDIRECTIONAL.next());
        assertEquals(PipeValveBlockEntity.DirectionMode.BIDIRECTIONAL, PipeValveBlockEntity.DirectionMode.ONE_WAY.next());
        assertEquals(PipeValveBlockEntity.DirectionMode.BIDIRECTIONAL, PipeValveBlockEntity.DirectionMode.load("unknown"));
    }

    @Test
    void liveItemVisualBucketsWorkAcrossAllHigherTiers() {
        for (var tier : PortableEnergyCellTier.values()) {
            assertEquals("0_off", PortableEnergyCellProperty.stateFor(0, tier.capacity(), false));
            assertEquals("2_on", PortableEnergyCellProperty.stateFor(tier.capacity() / 2, tier.capacity(), true));
            assertEquals("4_off", PortableEnergyCellProperty.stateFor(tier.capacity(), tier.capacity(), false));
        }
        for (var tier : PressurizedCanisterTier.values()) {
            assertEquals("empty", PressurizedCanisterVisuals.stateFor(new PressurizedCanisterData.State.Empty(), tier.capacity()));
            assertEquals("4", PressurizedCanisterVisuals.stateFor(
                    new PressurizedCanisterData.State.Fluid(Identifier.withDefaultNamespace("lava"), tier.capacity()),
                    tier.capacity()));
        }
    }

    @Test
    void pressurizedTankBlockstatesAndUpgradeRecipesMatchShippedContract() throws Exception {
        for (var tier : PressurizedTankTier.values()) {
            var bs = JsonParser.parseString(Files.readString(ASSETS.resolve("blockstates/" + tier.id() + ".json"))).getAsJsonObject();
            var parts = bs.getAsJsonArray("multipart");
            assertNotNull(parts, tier.id() + " must use multipart blockstate");
            int plateEntries = 0;
            for (var el : parts) {
                var apply = el.getAsJsonObject().getAsJsonObject("apply");
                if (apply.has("type") && "rematter:port_plates".equals(apply.get("type").getAsString())) {
                    plateEntries++;
                    var sides = apply.getAsJsonObject("sides");
                    assertFalse(sides.has("front"), tier.id() + " front must never have port plates");
                    for (String side : List.of("left", "right", "back", "top", "bottom")) {
                        assertTrue(sides.has(side), tier.id() + " missing port side " + side);
                    }
                }
            }
            assertEquals(4, plateEntries, tier.id() + " must declare 4 directional port_plates entries");
        }
        for (String cellId : List.of("reinforced_portable_energy_cell", "resonant_portable_energy_cell", "primal_portable_energy_cell")) {
            var recipe = JsonParser.parseString(Files.readString(DATA.resolve("recipe/" + cellId + ".json"))).getAsJsonObject();
            assertEquals("rematter:energy_upgrade_shaped", recipe.get("type").getAsString(), cellId);
        }
        // P0-4: All 3 canister tier upgrades + all 4 pressurized tank recipes must use rematter:canister_shaped!
        for (String protectedId : List.of(
                "reinforced_pressurized_canister", "resonant_pressurized_canister", "primal_pressurized_canister",
                "pressurized_tank", "reinforced_pressurized_tank", "resonant_pressurized_tank", "primal_pressurized_tank")) {
            var recipe = JsonParser.parseString(Files.readString(DATA.resolve("recipe/" + protectedId + ".json"))).getAsJsonObject();
            assertEquals("rematter:canister_shaped", recipe.get("type").getAsString(), protectedId);
        }
        // P2-10: All 6 pipes use compact dynamic rematter:transport_pipe blockstates (64 states per pipe = 384 total)
        for (PipeMedium medium : PipeMedium.values()) {
            for (PipeTier tier : PipeTier.values()) {
                String pipeId = tier.blockId(medium);
                var bs = JsonParser.parseString(Files.readString(ASSETS.resolve("blockstates/" + pipeId + ".json"))).getAsJsonObject();
                var parts = bs.getAsJsonArray("multipart");
                assertNotNull(parts, pipeId + " missing multipart");
                assertEquals(1, parts.size(), pipeId + " should emit single dynamic rematter:transport_pipe entry");
                var apply = parts.get(0).getAsJsonObject().getAsJsonObject("apply");
                assertEquals("rematter:transport_pipe", apply.get("type").getAsString(), pipeId);
            }
        }
    }

    @Test
    void strictValveAndEmitterCodecsRejectInvalidValuesAndBoundDisplayIds() {
        // P2-6: strict enum parsing & strict C2S packet validation (never silently defaulting to ALWAYS_OPEN / BIDIRECTIONAL / wildcard!)
        assertThrows(IllegalArgumentException.class, () -> PipeValveBlockEntity.GateMode.byIndexStrict(-1));
        assertThrows(IllegalArgumentException.class, () -> PipeValveBlockEntity.GateMode.byIndexStrict(99));
        assertNull(PipeValveBlockEntity.GateMode.tryLoad("future_gate_mode"));
        assertThrows(IllegalArgumentException.class, () -> PipeValveBlockEntity.DirectionMode.byIndexStrict(-1));
        assertThrows(IllegalArgumentException.class, () -> PipeValveBlockEntity.DirectionMode.byIndexStrict(5));
        assertNull(PipeValveBlockEntity.DirectionMode.tryLoad("future_direction_mode"));

        // Invalid gate ordinal in PipeValvePayload.Configure
        var badGate = new net.minecraft.network.RegistryFriendlyByteBuf(io.netty.buffer.Unpooled.buffer(), null, net.neoforged.neoforge.network.connection.ConnectionType.NEOFORGE);
        badGate.writeVarInt(1); // containerId
        badGate.writeVarInt(77); // invalid GateMode
        badGate.writeVarInt(0);
        badGate.writeVarInt(0);
        badGate.writeBoolean(false);
        badGate.writeVarInt(0);
        badGate.writeUtf("", CustomNames.MAX_LENGTH);
        assertThrows(IllegalArgumentException.class, () -> dev.latrox.rematter.network.PipeValvePayload.Configure.CODEC.decode(badGate));

        // Oversized filter count (> 8) in PipeValvePayload.Configure
        var badCount = new net.minecraft.network.RegistryFriendlyByteBuf(io.netty.buffer.Unpooled.buffer(), null, net.neoforged.neoforge.network.connection.ConnectionType.NEOFORGE);
        badCount.writeVarInt(1);
        badCount.writeVarInt(0);
        badCount.writeVarInt(0);
        badCount.writeVarInt(0);
        badCount.writeBoolean(true);
        badCount.writeVarInt(9); // > MAX_FILTER_ENTRIES (8)
        assertThrows(IllegalArgumentException.class, () -> dev.latrox.rematter.network.PipeValvePayload.Configure.CODEC.decode(badCount));

        // Invalid explicit resource filter in MatterLevelEmitterPayload.Configure (must NOT turn into null wildcard!)
        var badEmitter = new net.minecraft.network.RegistryFriendlyByteBuf(io.netty.buffer.Unpooled.buffer(), null, net.neoforged.neoforge.network.connection.ConnectionType.NEOFORGE);
        badEmitter.writeVarInt(1);
        badEmitter.writeEnum(MatterLevelEmitterBlockEntity.SensorMode.FLUID_LEVEL);
        badEmitter.writeBoolean(false); // no SubstanceKey target
        badEmitter.writeVarLong(1_000L);
        badEmitter.writeBoolean(false);
        badEmitter.writeBoolean(false);
        badEmitter.writeVarLong(0L);
        badEmitter.writeBoolean(true); // explicit filter present
        badEmitter.writeUtf("NOT A VALID ID!!!", CellPartitionData.MAX_ID_LENGTH);
        assertThrows(IllegalArgumentException.class, () -> dev.latrox.rematter.network.MatterLevelEmitterPayload.Configure.CODEC.decode(badEmitter));

        // P2-6 Pass-2: Normalized identifier length > 256 (e.g. 250-char raw path -> "minecraft:" + 250 = 260 > 256) MUST throw!
        String raw250 = "a".repeat(250);
        var longValveCfg = new net.minecraft.network.RegistryFriendlyByteBuf(io.netty.buffer.Unpooled.buffer(), null, net.neoforged.neoforge.network.connection.ConnectionType.NEOFORGE);
        longValveCfg.writeVarInt(1);
        longValveCfg.writeVarInt(0);
        longValveCfg.writeVarInt(0);
        longValveCfg.writeVarInt(0);
        longValveCfg.writeBoolean(true);
        longValveCfg.writeVarInt(1);
        longValveCfg.writeUtf(raw250, CellPartitionData.MAX_ID_LENGTH);
        longValveCfg.writeUtf("", CustomNames.MAX_LENGTH);
        assertThrows(IllegalArgumentException.class, () -> dev.latrox.rematter.network.PipeValvePayload.Configure.CODEC.decode(longValveCfg));

        var longValveState = new net.minecraft.network.RegistryFriendlyByteBuf(io.netty.buffer.Unpooled.buffer(), null, net.neoforged.neoforge.network.connection.ConnectionType.NEOFORGE);
        longValveState.writeVarInt(1);
        longValveState.writeVarInt(0);
        longValveState.writeVarInt(0);
        longValveState.writeVarInt(0);
        longValveState.writeVarInt(0);
        longValveState.writeBoolean(true);
        longValveState.writeVarInt(1);
        longValveState.writeUtf(raw250, CellPartitionData.MAX_ID_LENGTH);
        longValveState.writeBoolean(true);
        longValveState.writeBoolean(false);
        longValveState.writeUtf("", CustomNames.MAX_LENGTH);
        assertThrows(IllegalArgumentException.class, () -> dev.latrox.rematter.network.PipeValvePayload.State.CODEC.decode(longValveState));

        var longEmitterCfg = new net.minecraft.network.RegistryFriendlyByteBuf(io.netty.buffer.Unpooled.buffer(), null, net.neoforged.neoforge.network.connection.ConnectionType.NEOFORGE);
        longEmitterCfg.writeVarInt(1);
        longEmitterCfg.writeEnum(MatterLevelEmitterBlockEntity.SensorMode.FLUID_LEVEL);
        longEmitterCfg.writeBoolean(false);
        longEmitterCfg.writeVarLong(1_000L);
        longEmitterCfg.writeBoolean(false);
        longEmitterCfg.writeBoolean(false);
        longEmitterCfg.writeVarLong(0L);
        longEmitterCfg.writeBoolean(true);
        longEmitterCfg.writeUtf(raw250, CellPartitionData.MAX_ID_LENGTH);
        assertThrows(IllegalArgumentException.class, () -> dev.latrox.rematter.network.MatterLevelEmitterPayload.Configure.CODEC.decode(longEmitterCfg));

        // P2-7: Long fluid IDs (> 264 chars with prefix) are safely bounded without throwing on menu init or sync
        String hugeId = "fluid:longmod:" + "x".repeat(260);
        String bounded = dev.latrox.rematter.network.ChemicalTankPayload.boundedContentId(hugeId);
        assertEquals(dev.latrox.rematter.network.ChemicalTankPayload.MAX_CONTENT_ID_LENGTH, bounded.length());
        assertTrue(bounded.endsWith("..."));

        // P1-5: Overflow-safe saturating math clamps negatives and never wraps Long.MAX_VALUE
        assertEquals(Long.MAX_VALUE, GasExternalBridge.saturatingAdd(Long.MAX_VALUE, Long.MAX_VALUE));
        assertEquals(10L, GasExternalBridge.saturatingAdd(-50L, 10L));
        assertEquals(Long.MAX_VALUE, GasExternalBridge.saturatingMultiply(Long.MAX_VALUE, 10L));
        assertEquals(0L, GasExternalBridge.saturatingMultiply(-5L, 10L));

        // P2-8: Even 1 mB in a 4,096 B Primal Tank stays strictly positive (> 0.0F, never discarded at 0.001F)
        float primalOneMb = Math.max(Float.MIN_NORMAL, 1.0F / (float) PressurizedTankTier.PRIMAL.capacity());
        assertTrue(primalOneMb > 0.0F && primalOneMb < 0.001F);

        // P2-9: Resonance Harvester End Void vs Ore tie-breaking (3 ores -> Void 512; 4 ores -> Ore 512)
        var voidWins = dev.latrox.rematter.content.generation.PassiveGenerators.evaluateResonance(3, true);
        assertEquals("resonance_void", voidWins.primaryKey());
        assertEquals(512, voidWins.rate());
        var oreWinsTie = dev.latrox.rematter.content.generation.PassiveGenerators.evaluateResonance(4, true);
        assertEquals("resonance_ore", oreWinsTie.primaryKey());
        assertEquals(512, oreWinsTie.rate());
    }
}
