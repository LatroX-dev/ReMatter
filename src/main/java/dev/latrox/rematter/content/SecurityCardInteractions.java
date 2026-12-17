package dev.latrox.rematter.content;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.celltransfer.CellTransferStationBlock;
import dev.latrox.rematter.celltransfer.CellTransferStationBlockEntity;
import dev.latrox.rematter.energy.EnergyCubeBlock;
import dev.latrox.rematter.energy.EnergyCubeBlockEntity;
import dev.latrox.rematter.primal.DimensionalEntangledLinkBlock;
import dev.latrox.rematter.primal.DimensionalEntangledLinkBlockEntity;
import dev.latrox.rematter.primal.EntangledLinkBlock;
import dev.latrox.rematter.primal.EntangledLinkBlockEntity;
import dev.latrox.rematter.primal.EntangledLinks;
import dev.latrox.rematter.primal.EntangledLinks.DimPos;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import org.jspecify.annotations.Nullable;

/**
 * Applies {@link SecurityMode} from a {@link SecurityCardItem} to either a single ReMatter device (Right-Click)
 * or every manageable ReMatter device connected to the same loaded network (Sneak + Right-Click).
 */
@EventBusSubscriber(modid = ReMatter.MOD_ID)
public final class SecurityCardInteractions {
    public static final int MAX_SWEEP_SCAN = MachineMatterNetwork.SCAN_BUDGET;

    public record SweepResult(int totalOwned, int changed, int skippedOthers) {}

    private SecurityCardInteractions() {}

    @SubscribeEvent
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getItemStack().getItem() instanceof SecurityCardItem)) return;
        InteractionResult result = interact(event.getEntity(), event.getLevel(), event.getPos(), event.getItemStack(), event.getHitVec());
        if (result.consumesAction()) {
            event.setCancellationResult(result);
            event.setCanceled(true);
        }
    }

    public static boolean supportsSecurityCard(Block block) {
        return block instanceof MachineBlock
                || block instanceof PassiveGeneratorPartBlock
                || block instanceof EnergyCubeBlock
                || block instanceof CellTransferStationBlock
                || block instanceof WirelessAccessPointBlock
                || block instanceof MatterLevelEmitterBlock
                || block instanceof MatterCableRelayBlock
                || block instanceof PipeValveBlock
                || block instanceof TransportPipeBlock
                || block instanceof ChemicalTankBlock
                || block instanceof StorageBinBlock
                || block instanceof FluidPumpBlock
                || block instanceof QuantumDeviceBlock
                || block instanceof ChargingPadBlock
                || block instanceof MatterVoidBlock
                || block instanceof MatterMonitorBlock
                || block instanceof SpatialAnchorBlock
                || block instanceof EntangledLinkBlock
                || block instanceof DimensionalEntangledLinkBlock
                || block instanceof MachinePortBlock
                || block instanceof MatterCableBlock;
    }

    public static InteractionResult interact(@Nullable Player player, Level level, BlockPos pos, ItemStack stack, BlockHitResult hit) {
        BlockState state = level.getBlockState(pos);
        Block block = state.getBlock();
        if (!supportsSecurityCard(block)) return InteractionResult.PASS;
        if (player == null || player.isSpectator() || !player.mayUseItemAt(pos, hit.getDirection(), stack)) {
            return InteractionResult.FAIL;
        }
        if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;

        if (block instanceof PassiveGeneratorPartBlock) {
            BlockPos basePos = PassiveGeneratorPartBlock.validBasePos(pos, state);
            var part = PassiveGeneratorPartBlock.partOf(state);
            BlockState baseState = basePos == null ? null : level.getBlockState(basePos);
            if (basePos == null || part == null || !(baseState.getBlock() instanceof MachineBlock mb) || mb.kind() != part.baseKind()) {
                return InteractionResult.FAIL;
            }
            pos = basePos;
            state = baseState;
            block = state.getBlock();
        }
        SecurityMode mode = SecurityCardItem.mode(stack);
        if (player.isShiftKeyDown()) {
            return applyNetwork(player, server, pos, mode);
        }
        if (block instanceof MatterCableBlock) {
            player.sendOverlayMessage(Component.translatable("message.rematter.security_card.cable_hint"));
            return InteractionResult.SUCCESS;
        }
        return applySingle(player, server, pos, hit, mode);
    }

    private static InteractionResult applySingle(Player player, ServerLevel server, BlockPos pos, BlockHitResult hit, SecurityMode mode) {
        BlockEntity be = server.getBlockEntity(pos);
        if (be instanceof MachinePortBlockEntity port) {
            be = port.controller(hit.getDirection());
            if (be == null) be = port.controller(null);
            if (be == null) {
                player.sendOverlayMessage(Component.translatable("message.rematter.security_card.unformed_port"));
                return InteractionResult.FAIL;
            }
        }
        if (be == null || !isOwnedSecurityDevice(be)) return InteractionResult.FAIL;
        if (isLocked(be)) {
            player.sendOverlayMessage(Component.translatable("status.rematter.unknown_schema"));
            return InteractionResult.FAIL;
        }
        if (!(be.getLevel() instanceof ServerLevel targetLevel) || !targetLevel.mayInteract(player, be.getBlockPos())) {
            return InteractionResult.FAIL;
        }
        if (ownerOf(be) == null && currentMode(be) != SecurityMode.PUBLIC) {
            player.sendOverlayMessage(Component.translatable("message.rematter.private_machine"));
            return InteractionResult.FAIL;
        }
        if (!canAccess(be, player) || be instanceof MachineBlockEntity machine && !machine.stillValid(player)) {
            player.sendOverlayMessage(Component.translatable("message.rematter.private_machine"));
            return InteractionResult.FAIL;
        }
        if (!canManage(be, player)) {
            player.sendOverlayMessage(Component.translatable("message.rematter.security.owner_only"));
            return InteractionResult.FAIL;
        }
        // Atomically claim ownerless PUBLIC devices on single-click before setting a non-PUBLIC security mode.
        if (ownerOf(be) == null && mode != SecurityMode.PUBLIC) {
            if (!claimOwnerIfUnowned(be, player)) return InteractionResult.FAIL;
        }
        if (!applyMode(be, player, mode)) return InteractionResult.FAIL;
        Component name = deviceName(server, be);
        player.sendOverlayMessage(Component.translatable("message.rematter.security_card.applied", name, mode.coloredLabel()));
        ModSounds.play(server, be.getBlockPos(), ModSounds.CONFIG_CARD_WRITE, 1.0F, 1.0F);
        return InteractionResult.SUCCESS;
    }

    private static InteractionResult applyNetwork(Player player, ServerLevel server, BlockPos origin, SecurityMode mode) {
        SweepResult result = sweepNetwork(server, player, origin, mode);
        if (result.totalOwned() == 0) {
            player.sendOverlayMessage(Component.translatable(result.skippedOthers() > 0
                    ? "message.rematter.security.owner_only"
                    : "message.rematter.security_card.network_none"));
            return InteractionResult.FAIL;
        }
        if (result.changed() == 0) {
            player.sendOverlayMessage(Component.translatable(
                    "message.rematter.security_card.network_unchanged", result.totalOwned(), mode.coloredLabel()));
            ModSounds.play(server, origin, ModSounds.CONFIG_CARD_READ, 1.0F, 0.95F);
            return InteractionResult.SUCCESS;
        }
        if (result.skippedOthers() > 0) {
            player.sendOverlayMessage(Component.translatable(
                    "message.rematter.security_card.network_applied_skipped",
                    result.changed(), mode.coloredLabel(), result.skippedOthers()));
        } else {
            player.sendOverlayMessage(Component.translatable(
                    "message.rematter.security_card.network_applied", result.changed(), mode.coloredLabel()));
        }
        ModSounds.play(server, origin, ModSounds.CONFIG_CARD_WRITE, 1.0F, 0.92F);
        return InteractionResult.SUCCESS;
    }

    /**
     * Bounded BFS across loaded ReMatter cables, devices, industrial ports, and paired Entangled Links.
     * Only devices where {@code player} is owner or operator are modified; foreign devices are never touched.
     */
    public static SweepResult sweepNetwork(ServerLevel server, Player player, BlockPos origin, SecurityMode mode) {
        var visited = new HashSet<DimPos>();
        var queue = new ArrayDeque<DimPos>();
        var manageable = Collections.newSetFromMap(new IdentityHashMap<BlockEntity, Boolean>());
        var manageableCables = new ArrayList<DimPos>();
        var skipped = Collections.newSetFromMap(new IdentityHashMap<BlockEntity, Boolean>());
        int skippedCables = 0;

        DimPos start = new DimPos(server.dimension(), origin);
        visited.add(start);
        queue.add(start);

        while (!queue.isEmpty() && visited.size() <= MAX_SWEEP_SCAN) {
            DimPos key = queue.removeFirst();
            ServerLevel level = key.resolveLevel(server.getServer());
            BlockPos current = key.pos();
            if (level == null || level.getChunkSource().getChunkNow(current.getX() >> 4, current.getZ() >> 4) == null) continue;
            BlockState state = level.getBlockState(current);
            Block block = state.getBlock();
            if (!supportsSecurityCard(block)) continue;

            BlockEntity be = level.getBlockEntity(current);
            if (block instanceof MatterCableBlock) {
                var cableOwner = CableOwners.owner(level, current);
                var cableMode = CableOwners.mode(level, current);
                boolean manageCable = cableOwner != null && MachineAccess.canManage(cableOwner, player);
                if (cableOwner != null && !manageCable) skippedCables++;
                if (!MachineAccess.allows(level, cableOwner, cableMode, player)) continue;
                if (manageCable) manageableCables.add(key);
            } else if (be instanceof MachinePortBlockEntity port) {
                var controller = port.controller(null);
                if (controller != null && !controller.canAccess(player)) {
                    skipped.add(controller);
                    continue;
                }
            } else if (be != null && isOwnedSecurityDevice(be)) {
                if (isLocked(be)) {
                    skipped.add(be);
                    continue;
                }
                if (ownerOf(be) == null) {
                    // Never sweep-modify ownerless devices (matches cableOwner != null above).
                    skipped.add(be);
                    if (currentMode(be) != SecurityMode.PUBLIC) continue;
                } else if (canManage(be, player)) {
                    manageable.add(be);
                } else {
                    skipped.add(be);
                    if (!canAccess(be, player)) continue;
                }
            } else {
                continue;
            }

            for (DimPos next : connectedNeighbors(level, player, current, block, be)) {
                if (visited.size() >= MAX_SWEEP_SCAN) break;
                if (visited.add(next)) queue.addLast(next);
            }
        }

        int changed = 0;
        int protectedSkipped = 0;
        for (BlockEntity device : manageable) {
            if (!(device.getLevel() instanceof ServerLevel targetLevel) || !targetLevel.mayInteract(player, device.getBlockPos())) {
                protectedSkipped++;
                continue;
            }
            SecurityMode before = currentMode(device);
            if (applyMode(device, player, mode) && before != mode) {
                changed++;
            }
        }
        int cablesChanged = 0;
        for (DimPos cable : manageableCables) {
            ServerLevel level = cable.resolveLevel(server.getServer());
            if (level == null || !level.mayInteract(player, cable.pos())) {
                protectedSkipped++;
                continue;
            }
            SecurityMode before = CableOwners.mode(level, cable.pos());
            if (CableOwners.setSecurityMode(level, cable.pos(), player, mode) && before != mode) {
                cablesChanged++;
            }
        }
        int totalEditable = Math.max(0, manageable.size() + manageableCables.size() - protectedSkipped);
        return new SweepResult(totalEditable, changed + cablesChanged, skipped.size() + skippedCables + protectedSkipped);
    }

    private static List<DimPos> connectedNeighbors(
            ServerLevel server, Player player, BlockPos pos, Block block, @Nullable BlockEntity be) {
        var neighbors = new ArrayList<DimPos>(8);
        if (be instanceof MachineBlockEntity machine && IndustrialStructure.isIndustrial(machine.kind())) {
            var formed = IndustrialStructure.inspect(machine);
            if (formed.formed()) {
                for (var port : formed.ports()) neighbors.add(new DimPos(server.dimension(), port.position()));
                return neighbors;
            }
        }
        for (Direction dir : Direction.values()) {
            if (block instanceof MatterCableBlock && CableOwners.isSideBlocked(server, pos, dir)) continue;
            BlockPos adj = pos.relative(dir);
            if (server.getChunkSource().getChunkNow(adj.getX() >> 4, adj.getZ() >> 4) != null
                    && server.getBlockState(adj).getBlock() instanceof MatterCableBlock
                    && CableOwners.isSideBlocked(server, adj, dir.getOpposite())) continue;
            neighbors.add(new DimPos(server.dimension(), adj));
        }
        if (be instanceof MachinePortBlockEntity port) {
            var controller = port.controller(null);
            if (controller != null) neighbors.add(new DimPos(server.dimension(), controller.getBlockPos()));
        } else if (be instanceof EntangledLinkBlockEntity) {
            EntangledLinks.linkedPeerForPlayer(server, pos, player).ifPresent(peer -> neighbors.add(new DimPos(server.dimension(), peer)));
        } else if (be instanceof DimensionalEntangledLinkBlockEntity link) {
            EntangledLinks.linkedDimensionalPeerForPlayer(server, link, player).ifPresent(neighbors::add);
        }
        return neighbors;
    }

    private static boolean isOwnedSecurityDevice(BlockEntity be) {
        return be instanceof MachineBlockEntity
                || be instanceof EnergyCubeBlockEntity
                || be instanceof CellTransferStationBlockEntity
                || be instanceof WirelessAccessPointBlockEntity
                || be instanceof MatterLevelEmitterBlockEntity
                || be instanceof MatterMonitorBlockEntity
                || be instanceof ChemicalTankBlockEntity
                || be instanceof StorageBinBlockEntity
                || be instanceof FluidPumpBlockEntity
                || be instanceof QuantumDeviceBlockEntity
                || be instanceof ChargingPadBlockEntity
                || be instanceof MatterVoidBlockEntity
                || be instanceof MatterCableRelayBlockEntity
                || be instanceof PipeValveBlockEntity
                || be instanceof TransportPipeBlockEntity
                || be instanceof SpatialAnchorBlockEntity
                || be instanceof EntangledLinkBlockEntity
                || be instanceof DimensionalEntangledLinkBlockEntity;
    }

    private static boolean isLocked(BlockEntity be) {
        if (be instanceof MachineBlockEntity machine) return machine.hasUnsupportedData();
        if (be instanceof EnergyCubeBlockEntity cube) return cube.locked();
        if (be instanceof CellTransferStationBlockEntity station) return station.locked();
        if (be instanceof MatterMonitorBlockEntity monitor) return monitor.locked();
        if (be instanceof ChemicalTankBlockEntity tank) return tank.locked();
        if (be instanceof StorageBinBlockEntity bin) return bin.locked();
        if (be instanceof FluidPumpBlockEntity pump) return pump.locked();
        if (be instanceof QuantumDeviceBlockEntity quantum) return quantum.locked();
        if (be instanceof ChargingPadBlockEntity pad) return pad.locked();
        if (be instanceof MatterVoidBlockEntity mv) return mv.locked();
        if (be instanceof PipeValveBlockEntity valve) return valve.locked();
        if (be instanceof TransportPipeBlockEntity pipe) return pipe.locked();
        return false;
    }

    private static java.util.@Nullable UUID ownerOf(BlockEntity be) {
        if (be instanceof MachineBlockEntity machine) return machine.networkOwner();
        if (be instanceof EnergyCubeBlockEntity cube) return cube.owner();
        if (be instanceof CellTransferStationBlockEntity station) return station.owner();
        if (be instanceof WirelessAccessPointBlockEntity ap) return ap.owner();
        if (be instanceof MatterLevelEmitterBlockEntity emitter) return emitter.owner();
        if (be instanceof MatterMonitorBlockEntity monitor) return monitor.owner();
        if (be instanceof ChemicalTankBlockEntity tank) return tank.owner();
        if (be instanceof StorageBinBlockEntity bin) return bin.owner();
        if (be instanceof FluidPumpBlockEntity pump) return pump.owner();
        if (be instanceof QuantumDeviceBlockEntity quantum) return quantum.owner();
        if (be instanceof ChargingPadBlockEntity pad) return pad.owner();
        if (be instanceof MatterVoidBlockEntity mv) return mv.owner();
        if (be instanceof MatterCableRelayBlockEntity relay) return relay.owner();
        if (be instanceof PipeValveBlockEntity valve) return valve.owner();
        if (be instanceof TransportPipeBlockEntity pipe) return pipe.owner();
        if (be instanceof SpatialAnchorBlockEntity anchor) return anchor.owner();
        if (be instanceof EntangledLinkBlockEntity link) return link.owner();
        if (be instanceof DimensionalEntangledLinkBlockEntity dlink) return dlink.owner();
        return null;
    }

    private static boolean claimOwnerIfUnowned(BlockEntity be, Player player) {
        if (player.isSpectator() || player instanceof net.neoforged.neoforge.common.util.FakePlayer) return false;
        if (be instanceof StorageBinBlockEntity bin) return bin.interact(player);
        if (be instanceof FluidPumpBlockEntity pump) return pump.interact(player);
        if (be instanceof QuantumDeviceBlockEntity quantum) return quantum.interact(player);
        if (be instanceof ChargingPadBlockEntity pad) return pad.interact(player);
        if (be instanceof MatterVoidBlockEntity mv) return mv.interact(player);
        if (be instanceof TransportPipeBlockEntity pipe) {
            if (pipe.locked() || pipe.securityMode() != SecurityMode.PUBLIC) return false;
            pipe.placedBy(player);
            return pipe.owner() != null;
        }
        return false;
    }

    private static boolean canAccess(BlockEntity be, Player player) {
        if (isLocked(be)) return false;
        if (be instanceof MachineBlockEntity machine) return machine.networkLive() && machine.canAccess(player);
        if (be instanceof EnergyCubeBlockEntity cube) return cube.canAccess(player) && !cube.locked();
        if (be instanceof CellTransferStationBlockEntity station) return station.canAccess(player) && !station.locked();
        if (be instanceof WirelessAccessPointBlockEntity ap) return ap.canAccess(player);
        if (be instanceof MatterLevelEmitterBlockEntity emitter) return emitter.canAccess(player);
        if (be instanceof MatterMonitorBlockEntity monitor) return monitor.canAccess(player);
        if (be instanceof ChemicalTankBlockEntity tank) return tank.canAccess(player);
        if (be instanceof StorageBinBlockEntity bin) return bin.canAccess(player) && !bin.locked();
        if (be instanceof FluidPumpBlockEntity pump) return pump.canAccess(player);
        if (be instanceof QuantumDeviceBlockEntity quantum) return quantum.canUse(player);
        if (be instanceof ChargingPadBlockEntity pad) return pad.canAccess(player);
        if (be instanceof MatterVoidBlockEntity mv) return mv.canAccess(player);
        if (be instanceof MatterCableRelayBlockEntity valve) return valve.canAccess(player);
        if (be instanceof PipeValveBlockEntity valve) return valve.canAccess(player);
        if (be instanceof TransportPipeBlockEntity pipe) return pipe.canAccess(player);
        if (be instanceof SpatialAnchorBlockEntity anchor) return anchor.canAccess(player);
        if (be instanceof EntangledLinkBlockEntity link) return link.canAccess(player);
        if (be instanceof DimensionalEntangledLinkBlockEntity dlink) return dlink.canAccess(player);
        return false;
    }

    private static boolean canManage(BlockEntity be, Player player) {
        if (isLocked(be)) return false;
        if (be instanceof MachineBlockEntity machine) return machine.canManageSecurity(player);
        if (be instanceof EnergyCubeBlockEntity cube) return !cube.locked() && cube.canManageSecurity(player);
        if (be instanceof CellTransferStationBlockEntity station) return !station.locked() && station.canManageSecurity(player);
        if (be instanceof WirelessAccessPointBlockEntity ap) return ap.canManageSecurity(player);
        if (be instanceof MatterLevelEmitterBlockEntity emitter) return emitter.canManageSecurity(player);
        if (be instanceof MatterMonitorBlockEntity monitor) return monitor.canManageSecurity(player);
        if (be instanceof ChemicalTankBlockEntity tank) return tank.canManageSecurity(player);
        if (be instanceof StorageBinBlockEntity bin) return !bin.locked() && bin.canManageSecurity(player);
        if (be instanceof FluidPumpBlockEntity pump) return pump.canManageSecurity(player);
        if (be instanceof QuantumDeviceBlockEntity quantum) return quantum.canManageSecurity(player);
        if (be instanceof ChargingPadBlockEntity pad) return pad.canManageSecurity(player);
        if (be instanceof MatterVoidBlockEntity mv) return mv.canManageSecurity(player);
        if (be instanceof MatterCableRelayBlockEntity valve) return valve.canManageSecurity(player);
        if (be instanceof PipeValveBlockEntity valve) return valve.canManageSecurity(player);
        if (be instanceof TransportPipeBlockEntity pipe) return pipe.canManageSecurity(player);
        if (be instanceof SpatialAnchorBlockEntity anchor) return anchor.canManageSecurity(player);
        if (be instanceof EntangledLinkBlockEntity link) return link.canManageSecurity(player);
        if (be instanceof DimensionalEntangledLinkBlockEntity dlink) return dlink.canManageSecurity(player);
        return false;
    }

    private static SecurityMode currentMode(BlockEntity be) {
        if (be instanceof MachineBlockEntity machine) return machine.securityMode();
        if (be instanceof EnergyCubeBlockEntity cube) return cube.securityMode();
        if (be instanceof CellTransferStationBlockEntity station) return station.securityMode();
        if (be instanceof WirelessAccessPointBlockEntity ap) return ap.securityMode();
        if (be instanceof MatterLevelEmitterBlockEntity emitter) return emitter.securityMode();
        if (be instanceof MatterMonitorBlockEntity monitor) return monitor.securityMode();
        if (be instanceof ChemicalTankBlockEntity tank) return tank.securityMode();
        if (be instanceof StorageBinBlockEntity bin) return bin.securityMode();
        if (be instanceof FluidPumpBlockEntity pump) return pump.securityMode();
        if (be instanceof QuantumDeviceBlockEntity quantum) return quantum.securityMode();
        if (be instanceof ChargingPadBlockEntity pad) return pad.securityMode();
        if (be instanceof MatterVoidBlockEntity mv) return mv.securityMode();
        if (be instanceof MatterCableRelayBlockEntity valve) return valve.securityMode();
        if (be instanceof PipeValveBlockEntity valve) return valve.securityMode();
        if (be instanceof TransportPipeBlockEntity pipe) return pipe.securityMode();
        if (be instanceof SpatialAnchorBlockEntity anchor) return anchor.securityMode();
        if (be instanceof EntangledLinkBlockEntity link) return link.securityMode();
        if (be instanceof DimensionalEntangledLinkBlockEntity dlink) return dlink.securityMode();
        return SecurityMode.PUBLIC;
    }

    private static boolean applyMode(BlockEntity be, Player player, SecurityMode mode) {
        if (be instanceof MachineBlockEntity machine) return machine.setSecurityMode(player, mode);
        if (be instanceof EnergyCubeBlockEntity cube) return cube.setSecurityMode(player, mode);
        if (be instanceof CellTransferStationBlockEntity station) return station.setSecurityMode(player, mode);
        if (be instanceof WirelessAccessPointBlockEntity ap) return ap.setSecurityMode(player, mode);
        if (be instanceof MatterLevelEmitterBlockEntity emitter) return emitter.setSecurityMode(player, mode);
        if (be instanceof MatterMonitorBlockEntity monitor) return monitor.setSecurityMode(player, mode);
        if (be instanceof ChemicalTankBlockEntity tank) return tank.setSecurityMode(player, mode);
        if (be instanceof StorageBinBlockEntity bin) return bin.setSecurityMode(player, mode);
        if (be instanceof FluidPumpBlockEntity pump) return pump.setSecurityMode(player, mode);
        if (be instanceof QuantumDeviceBlockEntity quantum) return quantum.setSecurityMode(player, mode);
        if (be instanceof ChargingPadBlockEntity pad) return pad.setSecurityMode(player, mode);
        if (be instanceof MatterVoidBlockEntity mv) return mv.setSecurityMode(player, mode);
        if (be instanceof MatterCableRelayBlockEntity valve) return valve.setSecurityMode(player, mode);
        if (be instanceof PipeValveBlockEntity valve) return valve.setSecurityMode(player, mode);
        if (be instanceof TransportPipeBlockEntity pipe) return pipe.setSecurityMode(player, mode);
        if (be instanceof SpatialAnchorBlockEntity anchor) return anchor.setSecurityMode(player, mode);
        if (be instanceof EntangledLinkBlockEntity link) return link.setSecurityMode(player, mode);
        if (be instanceof DimensionalEntangledLinkBlockEntity dlink) return dlink.setSecurityMode(player, mode);
        return false;
    }

    private static Component deviceName(ServerLevel server, BlockEntity be) {
        if (be instanceof MachineBlockEntity machine) return machine.getDisplayName();
        if (be instanceof EnergyCubeBlockEntity cube) return cube.getDisplayName();
        if (be instanceof CellTransferStationBlockEntity station) return station.getDisplayName();
        if (be instanceof WirelessAccessPointBlockEntity ap) return ap.getDisplayName();
        if (be instanceof MatterLevelEmitterBlockEntity emitter) return emitter.getDisplayName();
        if (be instanceof MatterMonitorBlockEntity monitor) return monitor.getDisplayName();
        if (be instanceof ChemicalTankBlockEntity tank) return tank.getDisplayName();
        if (be instanceof StorageBinBlockEntity bin) return bin.getDisplayName();
        if (be instanceof FluidPumpBlockEntity pump) return pump.getDisplayName();
        if (be instanceof QuantumDeviceBlockEntity quantum) return quantum.getDisplayName();
        if (be instanceof ChargingPadBlockEntity pad) return pad.getDisplayName();
        if (be instanceof MatterVoidBlockEntity mv) return mv.getDisplayName();
        if (be instanceof MatterCableRelayBlockEntity valve) return valve.getDisplayName();
        if (be instanceof PipeValveBlockEntity valve) return valve.getDisplayName();
        if (be instanceof SpatialAnchorBlockEntity anchor) return anchor.getDisplayName();
        if (be instanceof EntangledLinkBlockEntity link) return link.getDisplayName();
        if (be instanceof DimensionalEntangledLinkBlockEntity dlink) return dlink.getDisplayName();
        return server.getBlockState(be.getBlockPos()).getBlock().getName();
    }
}
