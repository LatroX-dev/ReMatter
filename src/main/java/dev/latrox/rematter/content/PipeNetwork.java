package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.PipeRouting.Target;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jspecify.annotations.Nullable;

/**
 * Server-side item, fluid and gas transfers and level sensing. A successful transfer
 * reserves every conduit budget and updates distribution cursors in the same transaction.
 * Visual state changes only after the root transaction commits.
 */
public final class PipeNetwork {
    public static final int MAX_VISITED_NODES = 1_024;

    private PipeNetwork() {}

    /** Security origin propagated across every conduit hop, endpoint check, and sensor query. */
    public record AccessContext(@Nullable UUID owner, SecurityMode mode) {
        public static final AccessContext ANONYMOUS_PUBLIC = new AccessContext(null, SecurityMode.PUBLIC);

        public boolean allowsTransit(ServerLevel level, @Nullable UUID nodeOwner, SecurityMode nodeMode) {
            return MachineMatterNetwork.visible(mode, nodeMode)
                    && MachineAccess.canLinkCable(level, owner, mode, nodeOwner, nodeMode);
        }

        /** Symmetric conduit-to-conduit link check (prevents PRIVATE/TRUSTED pipes routing through PUBLIC conduits). */
        public boolean allowsConduitLink(ServerLevel level, @Nullable UUID nodeOwner, SecurityMode nodeMode) {
            return mode == nodeMode && MachineAccess.canLinkCable(level, owner, mode, nodeOwner, nodeMode);
        }

        public boolean allowsEndpoint(ServerLevel level, @Nullable UUID endpointOwner, SecurityMode endpointMode) {
            return MachineMatterNetwork.visible(mode, endpointMode)
                    && MachineAccess.canConnectCableToDevice(level, owner, mode, endpointOwner, endpointMode);
        }
    }

    public record PipeFlowHop(TransportPipeBlockEntity pipe, @Nullable Direction fromDir,
                              @Nullable Direction toDir, int hopIndex) {}

    public record SinkRoute(BlockPos endpointPos, Direction endpointFace, long pathRate,
                            int priority, AccessContext lastEdgeCtx,
                            List<TransportPipeBlockEntity> pipes, List<PipeValveBlockEntity> valves,
                            List<PipeFlowHop> pipeHops) {}

    static boolean chunkLoaded(ServerLevel level, BlockPos pos) {
        return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) != null;
    }

    /** Chunk-safe check for read-only external capability targets (guards both halves of double ChestBlocks against sync loads). */
    public static boolean isExternalBlockChunkSafe(ServerLevel level, BlockPos pos) {
        return MatterMonitorBlockEntity.isExternalTargetChunkSafe(level, pos);
    }

    /**
     * Chunk-safe write check for external Vanilla/modded containers & tanks whose {@code setChanged()} invokes
     * {@code Level.updateNeighbourForOutputSignal} up to 2 blocks out through solid conductors (including both halves of a double chest).
     */
    public static boolean isExternalWriteRegionSafe(ServerLevel level, BlockPos pos) {
        if (!isExternalBlockChunkSafe(level, pos) || !FluidPumpBlockEntity.isUpdateRegionLoaded(level, pos)) {
            return false;
        }
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof net.minecraft.world.level.block.ChestBlock
                && state.hasProperty(net.minecraft.world.level.block.ChestBlock.TYPE)
                && state.getValue(net.minecraft.world.level.block.ChestBlock.TYPE)
                != net.minecraft.world.level.block.state.properties.ChestType.SINGLE) {
            BlockPos partner = pos.relative(net.minecraft.world.level.block.ChestBlock.getConnectedDirection(state));
            return FluidPumpBlockEntity.isUpdateRegionLoaded(level, partner);
        }
        return true;
    }

    /** Returns detailed paths on request. Normal routing works directly on shared predecessor chains. */
    public static List<SinkRoute> findReceivers(
            ServerLevel level, BlockPos startPos, @Nullable Direction startEnteredFace,
            PipeMedium medium, AccessContext originCtx, @Nullable BlockPos excludePos, @Nullable Direction excludeFace,
            @Nullable Identifier primaryResourceId, @Nullable Identifier secondaryResourceId) {
        return new PipeRouting(level, startPos, startEnteredFace, medium, originCtx, excludePos, excludeFace)
                .receivers(primaryResourceId, secondaryResourceId).stream().map(Target::snapshot).toList();
    }

    public static boolean tickFluidExtract(ServerLevel level, TransportPipeBlockEntity extractor) {
        return FluidPipeTransfers.INSTANCE.tickExtract(level, extractor);
    }

    public static ResourceHandler<FluidResource> pipeFluidPushHandler(TransportPipeBlockEntity pipe, Direction enteredFace) {
        return FluidPipeTransfers.INSTANCE.pipeHandler(pipe, enteredFace);
    }

    public static ResourceHandler<FluidResource> valveFluidHandler(PipeValveBlockEntity valve, Direction enteredFace) {
        return FluidPipeTransfers.INSTANCE.valveHandler(valve, enteredFace);
    }

    public static int pushFluidTransactional(ServerLevel level, BlockPos hostPos, Direction enteredFace,
                                             AccessContext originCtx, FluidResource resource, int amount,
                                             TransactionContext tx) {
        return FluidPipeTransfers.INSTANCE.push(level, hostPos, enteredFace, originCtx, resource, amount, tx);
    }

    public static boolean tickItemExtract(ServerLevel level, TransportPipeBlockEntity extractor) {
        return ItemPipeTransfers.INSTANCE.tickExtract(level, extractor);
    }

    public static ResourceHandler<ItemResource> pipeItemPushHandler(TransportPipeBlockEntity pipe, Direction enteredFace) {
        return ItemPipeTransfers.INSTANCE.pipeHandler(pipe, enteredFace);
    }

    public static ResourceHandler<ItemResource> valveItemHandler(PipeValveBlockEntity valve, Direction enteredFace) {
        return ItemPipeTransfers.INSTANCE.valveHandler(valve, enteredFace);
    }

    public static int pushItemTransactional(ServerLevel level, BlockPos hostPos, Direction enteredFace,
                                            AccessContext originCtx, ItemResource resource, int amount,
                                            TransactionContext tx) {
        return ItemPipeTransfers.INSTANCE.push(level, hostPos, enteredFace, originCtx, resource, amount, tx);
    }

    /**
     * Unified, security-preserving auto-eject helper for ReMatter item sources (Storage Bins & Machines).
     * Routes directly into matching-security Item Pipes & Pipe Valves with real {@code originCtx},
     * authorizes adjacent ReMatter endpoints explicitly, and restricts external containers strictly to PUBLIC + chunk-safe.
     */
    public static int pushItemAutoEject(ServerLevel server, BlockPos sourcePos, Direction worldDir,
                                        AccessContext originCtx,
                                        ResourceHandler<ItemResource> source, int sourceSlot,
                                        ItemResource resource, int requested,
                                        @Nullable SnapshotJournal<?> commitHook) {
        return pushItemAutoEject(server, sourcePos, worldDir, originCtx, source, sourceSlot, resource, requested, commitHook, () -> true);
    }

    public static int pushItemAutoEject(ServerLevel server, BlockPos sourcePos, Direction worldDir,
                                        AccessContext originCtx,
                                        ResourceHandler<ItemResource> source, int sourceSlot,
                                        ItemResource resource, int requested,
                                        @Nullable SnapshotJournal<?> commitHook,
                                        java.util.function.BooleanSupplier sourceValid) {
        return ItemPipeTransfers.INSTANCE.autoEject(server, sourcePos, worldDir, originCtx, source, sourceSlot,
                resource, requested, commitHook, sourceValid);
    }

    /**
     * Unified, security-preserving auto-eject helper for ReMatter fluid sources (Fluid Pump & Machines).
     * Routes directly into matching-security Fluid Pipes & Pipe Valves with real {@code originCtx},
     * authorizes adjacent ReMatter endpoints explicitly, and restricts external targets strictly to PUBLIC.
     */
    public static int pushFluidAutoEject(ServerLevel server, BlockPos sourcePos, Direction worldDir,
                                         AccessContext originCtx,
                                         ResourceHandler<FluidResource> source, int sourceSlot,
                                         FluidResource resource, int requested) {
        return pushFluidAutoEject(server, sourcePos, worldDir, originCtx, source, sourceSlot, resource, requested, () -> true);
    }

    public static int pushFluidAutoEject(ServerLevel server, BlockPos sourcePos, Direction worldDir,
                                         AccessContext originCtx,
                                         ResourceHandler<FluidResource> source, int sourceSlot,
                                         FluidResource resource, int requested,
                                         java.util.function.BooleanSupplier sourceValid) {
        return FluidPipeTransfers.INSTANCE.autoEject(server, sourcePos, worldDir, originCtx, source, sourceSlot,
                resource, requested, null, sourceValid);
    }

    public static boolean tickGasExtract(ServerLevel level, TransportPipeBlockEntity extractor) {
        return GasPipeTransfers.tickGasExtract(level, extractor);
    }

    public static long insertGasIntoEndpoint(ServerLevel level, BlockPos pos, Direction face, AccessContext originCtx,
                                             @Nullable SubstanceKey matterKey, @Nullable Identifier extId,
                                             long amount, TransactionContext tx) {
        return GasPipeTransfers.insertGasIntoEndpoint(level, pos, face, originCtx, matterKey, extId, amount, tx);
    }

    public static long insertGasIntoEndpoint(ServerLevel level, BlockPos pos, Direction face,
                                             AccessContext originCtx, AccessContext lastEdgeCtx,
                                             @Nullable SubstanceKey matterKey, @Nullable Identifier extId,
                                             long amount, TransactionContext tx) {
        return GasPipeTransfers.insertGasIntoEndpoint(level, pos, face, originCtx, lastEdgeCtx, matterKey,
                extId, amount, tx);
    }

    public static long pushGasTransactional(ServerLevel level, BlockPos hostPos, Direction enteredFace,
                                            AccessContext originCtx,
                                            @Nullable SubstanceKey matterKey, @Nullable Identifier extId,
                                            long amount, TransactionContext tx) {
        return GasPipeTransfers.pushGasTransactional(level, hostPos, enteredFace, originCtx, matterKey, extId, amount, tx);
    }

    public record Measurement(boolean connected, long amount, boolean complete) {
        public boolean ready() { return connected && complete; }
    }

    public static Measurement measureFluidFromSides(ServerLevel level, BlockPos origin, List<Direction> sides,
                                                    AccessContext originCtx, @Nullable Identifier fluidFilter) {
        return PipeMeasurements.measureFromSides(level, origin, sides, PipeMedium.FLUID, originCtx, fluidFilter);
    }

    public static Measurement measureGasFromSides(ServerLevel level, BlockPos origin, List<Direction> sides,
                                                  AccessContext originCtx, @Nullable Identifier gasFilter) {
        return PipeMeasurements.measureFromSides(level, origin, sides, PipeMedium.GAS, originCtx, gasFilter);
    }

    public static Measurement measureItemFromSides(ServerLevel level, BlockPos origin, List<Direction> sides,
                                                   AccessContext originCtx, @Nullable Identifier itemFilter) {
        return PipeMeasurements.measureFromSides(level, origin, sides, PipeMedium.ITEM, originCtx, itemFilter);
    }
}
