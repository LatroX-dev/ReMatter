package dev.latrox.rematter.content;

import dev.latrox.rematter.celltransfer.CellTransferStationBlockEntity;
import dev.latrox.rematter.energy.EnergyCubeBlockEntity;
import dev.latrox.rematter.primal.DimensionalEntangledLinkBlockEntity;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.block.BreakBlockEvent;
import org.jspecify.annotations.Nullable;

/** Protected single-block and multiblock removal, including portable contents and blueprints. */
final class WrenchDismantling {
    private WrenchDismantling() {}

    static InteractionResult dismantle(Player player, ServerLevel server, BlockPos pos, BlockState state, ItemStack wrench) {
        BlockEntity be = server.getBlockEntity(pos);
        if (be instanceof MachineBlockEntity machine && IndustrialStructure.isIndustrial(machine.kind())) {
            var formation = IndustrialStructure.inspect(machine);
            if (formation.formed() && formation.shape() != null) {
                return dismantleFormedStructure(player, server, pos, state, machine, formation, wrench);
            }
        }
        if (!canDismantle(player, server, pos, state, be)) return InteractionResult.FAIL;
        BreakBlockEvent breakEvent = NeoForge.EVENT_BUS.post(new BreakBlockEvent(server, pos, state, player));
        if (breakEvent.isCanceled()) return InteractionResult.FAIL;

        List<ItemStack> drops = Block.getDrops(state, server, pos, be, player, wrench);
        boolean keepDrops = !player.isCreative() || hasPortableState(be);
        // Break and loot hooks may have filled the tank or replaced the block.
        if (blockChangedOrTankProtected(server, pos, state, be, player)) return InteractionResult.FAIL;
        if (!server.removeBlock(pos, false)) return InteractionResult.FAIL;
        if (keepDrops) {
            for (ItemStack drop : drops) {
                if (!drop.isEmpty()) player.getInventory().placeItemBackInInventory(drop.copy());
            }
        }
        ModSounds.play(server, pos, ModSounds.WRENCH_DISMANTLE, 1.0F, 0.97F + server.getRandom().nextFloat() * 0.06F);
        return InteractionResult.SUCCESS;
    }

    private record DismantleEntry(BlockPos pos, BlockState state, @Nullable BlockEntity be, boolean isPort) {}

    private static InteractionResult dismantleFormedStructure(
            Player player,
            ServerLevel server,
            BlockPos controllerPos,
            BlockState controllerState,
            MachineBlockEntity controller,
            IndustrialStructure.Formation formation,
            ItemStack wrench) {
        if (!canDismantle(player, server, controllerPos, controllerState, controller)) return InteractionResult.FAIL;
        var shape = formation.shape();
        if (shape == null) return InteractionResult.FAIL;
        Direction facing = controllerState.getValue(MachineBlock.FACING);

        var interiorEntries = new ArrayList<DismantleEntry>();
        var shellEntries = new ArrayList<DismantleEntry>();
        var exactLayout = new java.util.LinkedHashMap<Long, IndustrialStructure.Material>();
        boolean anyGlass = false;
        boolean verticalGlass = false;

        for (var cell : IndustrialStructure.layout(shape)) {
            if (cell.role() == IndustrialStructure.Role.CONTROLLER) continue;
            BlockPos cellPos = IndustrialStructure.worldPosition(controllerPos, facing, cell).immutable();
            if (!LoadedChunks.contains(server, cellPos)) return InteractionResult.FAIL;
            BlockState cellState = server.getBlockState(cellPos);
            if (cellState.isAir()) continue;
            if (!WrenchInteractions.wrenchable(cellState)) return InteractionResult.FAIL;
            BlockEntity cellBe = server.getBlockEntity(cellPos);
            if (!canDismantle(player, server, cellPos, cellState, cellBe)) return InteractionResult.FAIL;
            var exactMat = IndustrialStructure.materialAt(server, controller, cellPos);
            if (exactMat != IndustrialStructure.Material.AIR
                    && exactMat != IndustrialStructure.Material.CONTROLLER
                    && exactMat != IndustrialStructure.Material.OTHER
                    && exactMat != IndustrialStructure.Material.UNLOADED) {
                exactLayout.put(IndustrialBlueprint.localCoordKey(cell.x(), cell.y(), cell.depth()), exactMat);
            }
            if (ModContent.isAnyReactorGlass(cellState)) {
                anyGlass = true;
                if (cell.outward() != null && cell.outward().getAxis().isVertical()) verticalGlass = true;
            }
            var entry = new DismantleEntry(cellPos, cellState, cellBe, cellState.getBlock() instanceof MachinePortBlock);
            if (cell.role() == IndustrialStructure.Role.INTERIOR) interiorEntries.add(entry);
            else shellEntries.add(entry);
        }

        // Validate BreakBlockEvent atomically across the entire structure before removing any block.
        if (NeoForge.EVENT_BUS.post(new BreakBlockEvent(server, controllerPos, controllerState, player)).isCanceled()) {
            return InteractionResult.FAIL;
        }
        for (var entry : interiorEntries) {
            if (NeoForge.EVENT_BUS.post(new BreakBlockEvent(server, entry.pos, entry.state, player)).isCanceled()) {
                return InteractionResult.FAIL;
            }
        }
        for (var entry : shellEntries) {
            if (NeoForge.EVENT_BUS.post(new BreakBlockEvent(server, entry.pos, entry.state, player)).isCanceled()) {
                return InteractionResult.FAIL;
            }
        }

        // Re-validate live world states, world border, and per-cell mayInteract after BreakBlockEvent hooks before mutating any block or awarding drops.
        if (!LoadedChunks.contains(server, controllerPos) || !server.getWorldBorder().isWithinBounds(controllerPos)
                || !server.mayInteract(player, controllerPos)
                || !server.getBlockState(controllerPos).equals(controllerState) || server.getBlockEntity(controllerPos) != controller) {
            return InteractionResult.FAIL;
        }
        for (var entry : interiorEntries) {
            if (!LoadedChunks.contains(server, entry.pos) || !server.getWorldBorder().isWithinBounds(entry.pos)
                    || !server.mayInteract(player, entry.pos)
                    || !server.getBlockState(entry.pos).equals(entry.state)
                    || server.getBlockEntity(entry.pos) != entry.be) return InteractionResult.FAIL;
        }
        for (var entry : shellEntries) {
            if (!LoadedChunks.contains(server, entry.pos) || !server.getWorldBorder().isWithinBounds(entry.pos)
                    || !server.mayInteract(player, entry.pos)
                    || !server.getBlockState(entry.pos).equals(entry.state)
                    || server.getBlockEntity(entry.pos) != entry.be) return InteractionResult.FAIL;
        }

        // Preserve exact layout (including Matrix Cell/Provider tiers, mixed glass & ports) on the controller item.
        var detectedStyle = !anyGlass ? IndustrialBlueprint.ShellStyle.FULL_CASING
                : verticalGlass ? IndustrialBlueprint.ShellStyle.ALL_GLASS
                : IndustrialBlueprint.ShellStyle.SIDES_GLASS;
        controller.setIndustrialBlueprint(IndustrialBlueprint.fromFormation(controller.kind(), formation)
                .withShellStyle(detectedStyle)
                .withExactLayout(exactLayout));

        // Remove interior -> shell -> controller, awarding drops strictly for blocks whose removal actually succeeded.
        var allDrops = new ArrayList<ItemStack>();
        int removed = 0;
        for (var entry : interiorEntries) {
            BlockEntity liveBe = server.getBlockEntity(entry.pos);
            List<ItemStack> drops = (!player.isCreative() || hasPortableState(liveBe))
                    ? Block.getDrops(entry.state, server, entry.pos, liveBe, player, wrench)
                    : List.of();
            if (server.removeBlock(entry.pos, false)) {
                collectStackedDrops(allDrops, drops);
                ChunkRevisions.touchLoaded(server, entry.pos);
                removed++;
            }
        }
        for (var entry : shellEntries) {
            BlockEntity liveBe = server.getBlockEntity(entry.pos);
            List<ItemStack> drops = (!player.isCreative() || hasPortableState(liveBe))
                    ? Block.getDrops(entry.state, server, entry.pos, liveBe, player, wrench)
                    : List.of();
            if (server.removeBlock(entry.pos, false)) {
                collectStackedDrops(allDrops, drops);
                ChunkRevisions.touchLoaded(server, entry.pos);
                if (entry.isPort) MatterCableBlock.refreshLoadedAround(server, entry.pos);
                removed++;
            }
        }
        List<ItemStack> controllerDrops = (!player.isCreative() || hasPortableState(controller))
                ? Block.getDrops(controllerState, server, controllerPos, controller, player, wrench)
                : List.of();
        if (server.removeBlock(controllerPos, false)) {
            collectStackedDrops(allDrops, controllerDrops);
            ChunkRevisions.touchLoaded(server, controllerPos);
            removed++;
        }

        for (ItemStack drop : allDrops) {
            if (!drop.isEmpty()) player.getInventory().placeItemBackInInventory(drop.copy());
        }
        player.sendOverlayMessage(Component.translatable("message.rematter.wrench_dismantled_structure",
                controllerState.getBlock().getName(), removed));
        ModSounds.play(server, controllerPos, ModSounds.WRENCH_DISMANTLE, 1.0F, 0.92F + server.getRandom().nextFloat() * 0.06F);
        return InteractionResult.SUCCESS;
    }

    private static void collectStackedDrops(List<ItemStack> merged, List<ItemStack> incoming) {
        for (ItemStack raw : incoming) {
            if (raw.isEmpty()) continue;
            ItemStack remaining = raw.copy();
            for (ItemStack existing : merged) {
                if (ItemStack.isSameItemSameComponents(existing, remaining) && existing.getCount() < existing.getMaxStackSize()) {
                    int add = Math.min(remaining.getCount(), existing.getMaxStackSize() - existing.getCount());
                    existing.grow(add);
                    remaining.shrink(add);
                    if (remaining.isEmpty()) break;
                }
            }
            if (!remaining.isEmpty()) merged.add(remaining);
        }
    }

    private static boolean blockChangedOrTankProtected(ServerLevel server, BlockPos pos, BlockState state,
                                                         @Nullable BlockEntity be, Player player) {
        return !server.isLoaded(pos) || server.getBlockState(pos) != state || server.getBlockEntity(pos) != be
                || !MachineProtection.canBreak(server, pos, state, be, player)
                || be instanceof ChemicalTankBlockEntity tank && !tank.canRemove(player)
                || be instanceof StorageBinBlockEntity bin && (!bin.canRemove(player) || !bin.canDropLosslessly(server.registryAccess()))
                || be instanceof PipeValveBlockEntity valve && !valve.canRemove(player)
                || be instanceof FluidPumpBlockEntity pump && !pump.canRemove(player);
    }

    private static boolean canDismantle(Player player, ServerLevel server, BlockPos pos, BlockState state, @Nullable BlockEntity be) {
        if (!server.getWorldBorder().isWithinBounds(pos) || !server.mayInteract(player, pos)) {
            return false;
        }
        if (!MachineProtection.canBreak(server, pos, state, be, player)) {
            if (be instanceof ChemicalTankBlockEntity tank) {
                tank.explainRemovalBlock(player);
                return false;
            }
            if (be instanceof PipeValveBlockEntity valve) {
                valve.explainRemovalBlock(player);
                return false;
            }
            if (be instanceof FluidPumpBlockEntity pump) {
                pump.explainRemovalBlock(player);
                return false;
            }
            boolean cellBlocked = be instanceof MachineBlockEntity machine && machine.canRemove(player) && !machine.canRemoveCell();
            if (!cellBlocked) player.sendSystemMessage(Component.translatable("message.rematter.private_machine"));
            return false;
        }
        return true;
    }

    private static boolean hasPortableState(@Nullable BlockEntity be) {
        return be instanceof MachineBlockEntity m && m.hasStoredResources()
                || be instanceof EnergyCubeBlockEntity c && c.hasStoredContents()
                || be instanceof ChemicalTankBlockEntity t && t.hasPortableState()
                || be instanceof StorageBinBlockEntity b && b.hasPortableState()
                || be instanceof FluidPumpBlockEntity fp && !fp.isEmpty()
                || be instanceof QuantumDeviceBlockEntity
                || be instanceof ChargingPadBlockEntity cp && !cp.isEmpty()
                || be instanceof CellTransferStationBlockEntity s && s.hasStoredContents()
                || be instanceof WirelessAccessPointBlockEntity ap && !ap.isEmpty()
                || be instanceof DimensionalEntangledLinkBlockEntity d && !d.isEmpty()
                || be instanceof MachinePortBlockEntity p && p.mode() != MachinePortMode.AUTOMATIC;
    }
}
