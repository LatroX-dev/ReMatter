package dev.latrox.rematter.content;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.celltransfer.CellTransferStationBlockEntity;
import dev.latrox.rematter.energy.EnergyCubeBlock;
import dev.latrox.rematter.energy.EnergyCubeBlockEntity;
import dev.latrox.rematter.energy.EnergyMatrixCellBlock;
import dev.latrox.rematter.energy.EnergyMatrixProviderBlock;
import dev.latrox.rematter.primal.DimensionalEntangledLinkBlockEntity;
import dev.latrox.rematter.primal.EntangledLinkBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.level.block.BreakBlockEvent;
import org.jspecify.annotations.Nullable;

/**
 * A device owner's contents and network components cannot be accessed or destroyed indirectly by breaking or
 * exploding the block. Pistons cannot move owned devices, casing, or glass, and explosions spare owned devices
 * and the parts of formed or claimed chambers, since neither names a player.
 */
@EventBusSubscriber(modid = ReMatter.MOD_ID)
public final class MachineProtection {
    private static final ThreadLocal<Boolean> CHECKING_BASE_BREAK = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private MachineProtection() {}

    /** Shared break-permission check covering every owned ReMatter block and claimed industrial shell part. */
    public static boolean canBreak(ServerLevel level, BlockPos pos, BlockState state, @Nullable BlockEntity be, Player player) {
        if (state.getBlock() instanceof MatterCableBlock && !CableOwners.canRemove(level, pos, player)) {
            return false;
        }
        if (be instanceof MachineBlockEntity machine && (!machine.canRemove(player) || !machine.canRemoveCell())) {
            return false;
        }
        if (be instanceof CellTransferStationBlockEntity station && !station.canRemove(player)) return false;
        if (be instanceof EnergyCubeBlockEntity cube) {
            if (!cube.canRemove(player)) return false;
            if (state.getBlock() instanceof EnergyCubeBlock cubeBlock && !cubeBlock.canDropLosslessly(cube, level.registryAccess())) {
                return false;
            }
        }
        if (be instanceof WirelessAccessPointBlockEntity ap && !ap.canRemove(player)) return false;
        if (be instanceof MatterLevelEmitterBlockEntity emitter && !emitter.canRemove(player)) return false;
        if (be instanceof MatterMonitorBlockEntity monitor && !monitor.canRemove(player)) return false;
        if (state.getBlock() instanceof MatterMonitorBlock && !(be instanceof MatterMonitorBlockEntity)) return false;
        if (state.getBlock() instanceof ChemicalTankBlock
                && (!(be instanceof ChemicalTankBlockEntity tank) || !tank.canRemove(player))) return false;
        if (state.getBlock() instanceof StorageBinBlock
                && (!(be instanceof StorageBinBlockEntity bin) || !bin.canRemove(player)
                || !bin.canDropLosslessly(level.registryAccess()))) return false;
        if (state.getBlock() instanceof FluidPumpBlock
                && (!(be instanceof FluidPumpBlockEntity pump) || !pump.canRemove(player))) return false;
        if (state.getBlock() instanceof QuantumDeviceBlock
                && (!(be instanceof QuantumDeviceBlockEntity device) || !device.canRemove(player))) return false;
        if (state.getBlock() instanceof ChargingPadBlock
                && (!(be instanceof ChargingPadBlockEntity pad) || !pad.canRemove(player))) return false;
        if (state.getBlock() instanceof MatterVoidBlock
                && (!(be instanceof MatterVoidBlockEntity mv) || !mv.canRemove(player))) return false;
        if (be instanceof MatterCableRelayBlockEntity relay && !relay.canRemove(player)) return false;
        if (state.getBlock() instanceof PipeValveBlock
                && (!(be instanceof PipeValveBlockEntity valve) || !valve.canRemove(player))) return false;
        if (state.getBlock() instanceof TransportPipeBlock
                && (!(be instanceof TransportPipeBlockEntity pipe) || !pipe.canRemove(player))) return false;
        if (be instanceof SpatialAnchorBlockEntity anchor && !anchor.canRemove(player)) return false;
        if (be instanceof EntangledLinkBlockEntity link && !link.canRemove(player)) return false;
        if (be instanceof DimensionalEntangledLinkBlockEntity dlink && !dlink.canRemove(player)) return false;
        if (state.getBlock() instanceof PassiveGeneratorPartBlock) {
            var base = PassiveGeneratorPartBlock.baseEntity(level, pos, state);
            if (base != null && !base.canRemove(player)) return false;
        }
        if (shellPart(state)
                && IndustrialStructure.controllersUsing(level, pos).stream().anyMatch(machine -> !machine.canRemove(player))) {
            return false;
        }
        return true;
    }

    @SubscribeEvent public static void beforeBreak(BreakBlockEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        BlockPos pos = event.getPos();
        BlockState state = level.getBlockState(pos);
        if (!canBreak(level, pos, state, level.getBlockEntity(pos), event.getPlayer())) {
            if (level.getBlockEntity(pos) instanceof ChemicalTankBlockEntity tank) tank.explainRemovalBlock(event.getPlayer());
            else if (level.getBlockEntity(pos) instanceof PipeValveBlockEntity valve) valve.explainRemovalBlock(event.getPlayer());
            else if (level.getBlockEntity(pos) instanceof FluidPumpBlockEntity pump) pump.explainRemovalBlock(event.getPlayer());
            event.setCanceled(true);
            event.setNotifyClient(true);
            return;
        }
        // Breaking an upper passive-generator segment tears down its base block too:
        // authorize the base position through both mayInteract and BreakBlockEvent so external claim/block protections apply.
        if (!CHECKING_BASE_BREAK.get() && state.getBlock() instanceof PassiveGeneratorPartBlock partBlock) {
            BlockPos basePos = PassiveGeneratorPartBlock.validBasePos(pos, state);
            if (basePos != null) {
                BlockState baseState = level.getBlockState(basePos);
                if (baseState.getBlock() instanceof MachineBlock mb && mb.kind() == partBlock.baseKind()) {
                    if (!level.mayInteract(event.getPlayer(), basePos)) {
                        event.setCanceled(true);
                        event.setNotifyClient(true);
                        return;
                    }
                    CHECKING_BASE_BREAK.set(true);
                    try {
                        var baseEvent = new BreakBlockEvent(level, basePos, baseState, event.getPlayer());
                        NeoForge.EVENT_BUS.post(baseEvent);
                        if (baseEvent.isCanceled()) {
                            event.setCanceled(true);
                            event.setNotifyClient(true);
                        }
                    } finally {
                        CHECKING_BASE_BREAK.set(false);
                    }
                }
            }
        }
    }

    @SubscribeEvent public static void beforeDetonation(ExplosionEvent.Detonate event) {
        if (event.getLevel() instanceof ServerLevel level) event.getAffectedBlocks().removeIf(pos -> withstandsExplosion(level, pos));
    }

    @SubscribeEvent public static void beforeLivingDestroy(net.neoforged.neoforge.event.entity.living.LivingDestroyBlockEvent event) {
        if (event.getEntity().level() instanceof ServerLevel level && withstandsExplosion(level, event.getPos())) {
            event.setCanceled(true);
        }
    }

    static boolean withstandsExplosion(ServerLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof MatterCableBlock && CableOwners.owner(level, pos) != null) return true;
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof MachineBlockEntity machine && machine.networkOwner() != null) return true;
        if (be instanceof CellTransferStationBlockEntity station && station.owner() != null) return true;
        if (be instanceof EnergyCubeBlockEntity cube
                && (cube.owner() != null || cube.locked()
                || (state.getBlock() instanceof EnergyCubeBlock cubeBlock && !cubeBlock.canDropLosslessly(cube, level.registryAccess())))) {
            return true;
        }
        if (be instanceof WirelessAccessPointBlockEntity ap && ap.owner() != null) return true;
        if (be instanceof MatterLevelEmitterBlockEntity emitter && emitter.owner() != null) return true;
        if (state.getBlock() instanceof MatterMonitorBlock
                && (!(be instanceof MatterMonitorBlockEntity monitor) || monitor.owner() != null || monitor.locked())) return true;
        if (state.getBlock() instanceof ChemicalTankBlock
                && (!(be instanceof ChemicalTankBlockEntity tank) || tank.owner() != null || tank.hasStoredContents())) return true;
        if (state.getBlock() instanceof StorageBinBlock
                && (!(be instanceof StorageBinBlockEntity bin) || bin.owner() != null || bin.hasPortableState())) return true;
        if (state.getBlock() instanceof FluidPumpBlock
                && (!(be instanceof FluidPumpBlockEntity pump) || pump.owner() != null || !pump.isEmpty() || pump.storedFluidAmount() > 0L || pump.locked())) return true;
        if (state.getBlock() instanceof QuantumDeviceBlock
                && (!(be instanceof QuantumDeviceBlockEntity device) || device.owner() != null || device.locked())) return true;
        if (state.getBlock() instanceof ChargingPadBlock
                && (!(be instanceof ChargingPadBlockEntity pad) || pad.owner() != null || !pad.isEmpty() || pad.locked())) return true;
        if (state.getBlock() instanceof MatterVoidBlock
                && (!(be instanceof MatterVoidBlockEntity mv) || mv.owner() != null || mv.locked())) return true;
        if (be instanceof MatterCableRelayBlockEntity relay && relay.owner() != null) return true;
        if (state.getBlock() instanceof PipeValveBlock
                && (!(be instanceof PipeValveBlockEntity valve) || valve.owner() != null || valve.locked())) return true;
        if (state.getBlock() instanceof TransportPipeBlock
                && (!(be instanceof TransportPipeBlockEntity pipe) || pipe.owner() != null || pipe.locked())) return true;
        if (be instanceof SpatialAnchorBlockEntity anchor && anchor.owner() != null) return true;
        if (be instanceof EntangledLinkBlockEntity link && link.owner() != null) return true;
        if (be instanceof DimensionalEntangledLinkBlockEntity dlink && dlink.owner() != null) return true;
        if (state.getBlock() instanceof PassiveGeneratorPartBlock) {
            var base = PassiveGeneratorPartBlock.baseEntity(level, pos, state);
            if (base != null && base.networkOwner() != null) return true;
        }
        return shellPart(state) && !IndustrialStructure.controllersUsing(level, pos).isEmpty();
    }

    static boolean shellPart(BlockState state) {
        return ModContent.isAnyShellBlock(state)
                || state.getBlock() instanceof IndustrialModuleBlock
                || state.getBlock() instanceof EnergyMatrixCellBlock
                || state.getBlock() instanceof EnergyMatrixProviderBlock;
    }
}
