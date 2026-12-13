package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.MatterInventory;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import static dev.latrox.rematter.content.MachineMatterNetwork.FITS;
import static dev.latrox.rematter.content.MachineMatterNetwork.TOO_LARGE;
import static org.junit.jupiter.api.Assertions.*;

class MachineMatterNetworkTest {
    private static final int BASIC = MatterCableBlock.Tier.BASIC.ordinal();
    private static final int REINFORCED = MatterCableBlock.Tier.REINFORCED.ordinal();
    private static final int RESONANT = MatterCableBlock.Tier.RESONANT.ordinal();
    private static final int PRIMAL = MatterCableBlock.Tier.PRIMAL.ordinal();
    private static final UUID OWNER = UUID.fromString("00000000-0000-0000-0000-00000000000a");

    @Test void oneWeakerForeignCableCannotCapAStrongerNetwork() {
        assertEquals(REINFORCED, MachineMatterNetwork.nextStage(BASIC, 301, false, BASIC));
        assertEquals(FITS, MachineMatterNetwork.nextStage(REINFORCED, 300, false, RESONANT));
    }
    @Test void aForeignCableBranchOfAnyTierAddsNothingToTheNetworkItTouches() {
        // A Decomposer at x=0 reaches a Drive at x=11 over ten cables; another player hangs 300 cables off x=5.
        var parents = new HashMap<BlockPos, BlockPos>();
        for (int x = 1; x <= 11; x++) parents.put(at(x, 0), at(x - 1, 0));
        parents.put(at(5, 1), at(5, 0));
        for (int z = 2; z <= 300; z++) parents.put(at(5, z), at(5, z - 1));
        var routed = MachineMatterNetwork.routed(parents, List.of(at(0, 0), at(11, 0)));
        assertEquals(12, routed.size());
        assertFalse(routed.contains(at(5, 1)));
        assertEquals(FITS, MachineMatterNetwork.nextStage(BASIC, routed.size(), false, BASIC));
        // A device on the branch makes its route part of the network.
        assertEquals(12 + 300, MachineMatterNetwork.routed(parents, List.of(at(0, 0), at(11, 0), at(5, 300))).size());
    }
    @Test void networksWithinTheirWeakestCableLimitFitAtOnce() {
        assertEquals(FITS, MachineMatterNetwork.nextStage(BASIC, 256, false, BASIC));
        assertEquals(FITS, MachineMatterNetwork.nextStage(BASIC, 384, false, REINFORCED));
        assertEquals(FITS, MachineMatterNetwork.nextStage(BASIC, 512, false, RESONANT));
        assertEquals(FITS, MachineMatterNetwork.nextStage(BASIC, 1024, false, PRIMAL));
        assertEquals(FITS, MachineMatterNetwork.nextStage(BASIC, 3, false, -1));
    }
    @Test void everyStageProgressesAndTheStrongestTierIsTheLastResort() {
        assertEquals(RESONANT, MachineMatterNetwork.nextStage(REINFORCED, 385, false, REINFORCED));
        assertEquals(PRIMAL, MachineMatterNetwork.nextStage(RESONANT, 513, false, RESONANT));
        assertEquals(TOO_LARGE, MachineMatterNetwork.nextStage(PRIMAL, 1025, false, PRIMAL));
        assertEquals(TOO_LARGE, MachineMatterNetwork.nextStage(BASIC, 1024, true, BASIC));
        assertEquals(TOO_LARGE, MachineMatterNetwork.nextStage(PRIMAL, 1024, true, PRIMAL));
        assertEquals(TOO_LARGE, MachineMatterNetwork.nextStage(BASIC, 257, false, -1));
        for (int stage = BASIC; stage < TOO_LARGE; stage++)
            for (int weakest = stage; weakest <= PRIMAL; weakest++) {
                int next = MachineMatterNetwork.nextStage(stage, 2000, false, weakest);
                assertTrue(next == TOO_LARGE || next > stage);
            }
    }
    @Test void cableRoutesDoNotChangeTheBatchBindingButEndpointsDo() {
        var cell = new MatterInventory(1000, 4);
        var drive = device(0, "drive", List.of(cell));
        var reactor = device(4, "reactor", List.of());
        var route = network(OWNER, List.of(drive, cable(1, BASIC), cable(2, BASIC), cable(3, BASIC), reactor));
        var detour = network(OWNER, List.of(drive, cable(1, BASIC), cable(2, RESONANT), cable(3, BASIC), cable(9, BASIC), reactor));
        assertTrue(route.sameTopology(detour));
        assertTrue(detour.sameTopology(route));
        var otherCell = network(OWNER, List.of(device(0, "drive", List.of(new MatterInventory(1000, 4))), cable(1, BASIC), reactor));
        assertFalse(route.sameTopology(otherCell));
        var withoutReactor = network(OWNER, List.of(drive, cable(1, BASIC)));
        assertFalse(route.sameTopology(withoutReactor));
        var foreign = network(UUID.fromString("00000000-0000-0000-0000-00000000000b"), List.of(drive, reactor));
        assertFalse(route.sameTopology(foreign));
        assertFalse(route.sameTopology(null));
    }
    private static BlockPos at(int x, int z) { return new BlockPos(x, 64, z); }
    private static MachineMatterNetwork network(UUID owner, List<MachineMatterNetwork.Node> nodes) {
        var sorted = new ArrayList<>(nodes);
        sorted.sort(java.util.Comparator.comparing(MachineMatterNetwork.Node::position));
        return new MachineMatterNetwork(owner, SecurityMode.PUBLIC, sorted, Set.of(), List.of(), "ready", 0, List.of(), null);
    }
    private static MachineMatterNetwork.Node device(int x, String block, List<MatterInventory> inventories) {
        return new MachineMatterNetwork.Node(new BlockPos(x, 64, 0), block, -1, null, null, null, "", "ready", inventories);
    }
    private static MachineMatterNetwork.Node cable(int x, int tier) {
        return new MachineMatterNetwork.Node(new BlockPos(x, 64, 0), "cable", tier, null, null, null, "", "", List.of());
    }
}
