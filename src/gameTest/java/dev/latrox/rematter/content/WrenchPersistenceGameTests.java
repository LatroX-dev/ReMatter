package dev.latrox.rematter.content;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.BlockHitResult;

/** Cross-check changes made by a wrench against the saved machine and the live wall. */
final class WrenchPersistenceGameTests {
    private WrenchPersistenceGameTests() {}

    private static BlockHitResult hit(BlockPos pos, Direction face) {
        return new BlockHitResult(pos.getCenter(), face, pos, false);
    }

    static void machine(GameTestHelper h) {
        try (var connection = MenuPacketCapture.connect(h.getLevel())) {
            var owner = connection.player();
            var pos = new BlockPos(4, 2, 4);
            var level = h.getLevel();
            var state = ModContent.MACHINES.get(MachineKind.DECOMPOSER).get().defaultBlockState()
                    .setValue(MachineBlock.FACING, Direction.NORTH);
            h.setBlock(pos, state);
            var machine = h.getBlockEntity(pos, MachineBlockEntity.class);
            var world = machine.getBlockPos();
            owner.setPos(world.getCenter());
            machine.placedBy(owner);
            var wrench = new ItemStack(ModContent.MATTER_WRENCH.get());
            var original = machine.portMode(MachinePortMode.Side.BACK);
            h.assertTrue(WrenchInteractions.interact(owner, level, world, wrench, hit(world, Direction.SOUTH)).consumesAction(),
                    "Back port did not accept the wrench");
            var changed = machine.portMode(MachinePortMode.Side.BACK);
            h.assertTrue(original != changed && machine.automation() && !machine.autoEject(), "Unexpected new installation defaults");
            machine.toggleAutomation();
            h.assertTrue(machine.toggleAutoEject() && machine.setSecurityMode(owner, SecurityMode.PRIVATE), "Configure machine");
            machine.setSoundLevel(MachineSoundLevel.LOW);
            machine.setItem(0, new ItemStack(Items.COBBLESTONE, 8));
            machine.energy().set(1638);
            var saved = machine.saveWithoutMetadata(level.registryAccess());
            machine.toggleAutomation();
            machine.toggleAutoEject();
            machine.setSoundLevel(MachineSoundLevel.HIGH);
            machine.setItem(0, ItemStack.EMPTY);
            machine.energy().set(0);
            machine.setSecurityMode(owner, SecurityMode.PUBLIC);
            WrenchInteractions.interact(owner, level, world, wrench, hit(world, Direction.SOUTH));
            machine.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), saved));
            h.assertTrue(machine.networkLive() && machine.ownedBy(owner.getUUID()) && machine.securityMode() == SecurityMode.PRIVATE
                    && !machine.automation() && machine.autoEject() && machine.portMode(MachinePortMode.Side.BACK) == changed
                    && machine.soundLevel() == MachineSoundLevel.LOW && machine.energy().getAmountAsLong() == 1638
                    && machine.getItem(0).is(Items.COBBLESTONE) && machine.getItem(0).getCount() == 8,
                    "Reload lost port, automation, ownership, sound, power or contents");
            saved.remove("automation");
            saved.remove("auto_eject");
            saved.remove("sound_volume");
            saved.putBoolean("sound_muted", true);
            machine.toggleAutomation();
            machine.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), saved));
            h.assertTrue(!machine.automation() && !machine.autoEject() && machine.soundMuted(),
                    "Missing legacy access fields enabled automation or ignored mute");
        }
        h.succeed();
    }

    static void staleMonitorClaim(GameTestHelper h) {
        try (var connection = MenuPacketCapture.connect(h.getLevel())) {
            var owner = connection.player();
            var pos = new BlockPos(4, 2, 4);
            var state = ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH);
            h.setBlock(pos, state);
            h.setBlock(pos.west(), state);
            var master = h.getBlockEntity(pos, MatterMonitorBlockEntity.class);
            var solo = h.getBlockEntity(pos.west(), MatterMonitorBlockEntity.class);
            owner.setPos(master.getBlockPos().getCenter());
            solo.setWallLinked(false);
            // Old saved bounds may outlive a member until the next wall recomputation.
            master.applyWallGeometry(2, 1, 0, 0);
            master.claimUnownedBeforeCardApply(owner);
            h.assertTrue(owner.getUUID().equals(master.owner()) && solo.owner() == null,
                    "A stale wall rectangle claimed an unrelated solo monitor");
        }
        h.succeed();
    }

    static void monitor(GameTestHelper h) {
        try (var a = MenuPacketCapture.connect(h.getLevel()); var b = MenuPacketCapture.connect(h.getLevel())) {
            var level = h.getLevel();
            var owner = a.player();
            var pos = new BlockPos(4, 2, 4);
            var state = ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH);
            h.setBlock(pos, state);
            h.setBlock(pos.west(), state);
            var master = h.getBlockEntity(pos, MatterMonitorBlockEntity.class);
            var member = h.getBlockEntity(pos.west(), MatterMonitorBlockEntity.class);
            var world = member.getBlockPos();
            owner.setPos(world.getCenter());
            b.player().setPos(world.getCenter());
            MatterMonitorWall.recomputeAround(level, world, Direction.NORTH);
            h.assertTrue(master.interact(owner) && master.wallWidth() == 2 && member.findLoadedWallMaster() == master
                    && owner.getUUID().equals(member.owner()), "Claim did not cover the loaded wall");
            h.assertTrue(master.setSecurityMode(owner, SecurityMode.PRIVATE), "Set private wall");
            var wrench = new ItemStack(ModContent.MATTER_WRENCH.get());
            wrench.set(WrenchMode.TYPE.get(), WrenchMode.ROTATE);
            var hit = hit(world, Direction.NORTH);
            long previous = member.wallGeneration();
            h.assertTrue(!WrenchInteractions.interact(b.player(), level, world, wrench, hit).consumesAction()
                    && member.wallGeneration() == previous && member.findLoadedWallMaster() == master,
                    "Rejected rotation changed another player's wall");
            h.assertTrue(WrenchInteractions.interact(owner, level, world, wrench, hit).consumesAction()
                    && member.getBlockState().getValue(MatterMonitorBlock.FACING) == Direction.EAST
                    && member.wallGeneration() > previous && member.isWallMaster() && !member.isMultiPanelWall()
                    && !master.isMultiPanelWall() && !member.canAccess(b.player()),
                    "Rotation retained stale membership or lost privacy");
        }
        h.succeed();
    }
}
