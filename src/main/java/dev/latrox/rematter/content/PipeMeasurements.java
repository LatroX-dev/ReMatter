package dev.latrox.rematter.content;

import static dev.latrox.rematter.content.PipeNetwork.MAX_VISITED_NODES;
import static dev.latrox.rematter.content.PipeNetwork.chunkLoaded;
import static dev.latrox.rematter.content.PipeNetwork.isExternalBlockChunkSafe;

import dev.latrox.rematter.chemistry.MatterStore;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ReservedSubstances;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.PipeNetwork.AccessContext;
import dev.latrox.rematter.content.PipeNetwork.Measurement;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.item.ItemResource;
import org.jspecify.annotations.Nullable;

/** Read-only traversal for level emitters. Unloaded branches produce incomplete readings. */
final class PipeMeasurements {
    private PipeMeasurements() {}

    // Reading is bidirectional through open axial valves, even on a one-way connection.
    // Closed, locked, inaccessible and resource-filtered branches stop the measurement.
    // A missing chunk or an exhausted visit budget marks the reading incomplete.

    private record MeasureNode(BlockPos pos, @Nullable Direction enteredFace,
                               @Nullable UUID nodeOwner, SecurityMode nodeMode) {}

    static Measurement measureFromSides(ServerLevel level, BlockPos origin, List<Direction> sides,
                                        PipeMedium medium, AccessContext originCtx, @Nullable Identifier filter) {
        var visitedConduits = new HashSet<Long>();
        var measuredChannels = new HashSet<String>();
        var queue = new ArrayDeque<MeasureNode>();
        boolean connected = false;
        boolean complete = true;
        long total = 0L;
        Identifier companionFilter = medium == PipeMedium.GAS ? GasExternalBridge.companionId(filter) : null;

        for (Direction d : sides) {
            BlockPos adj = origin.relative(d);
            if (!chunkLoaded(level, adj)) {
                complete = false;
                continue;
            }
            BlockState adjState = level.getBlockState(adj);
            Direction faceOnAdj = d.getOpposite();
            Block adjBlock = adjState.getBlock();

            if (adjBlock instanceof TransportPipeBlock pipe && pipe.medium() == medium) {
                if (level.getBlockEntity(adj) instanceof TransportPipeBlockEntity pipeBe
                        && pipeBe.networkLive()
                        && pipeBe.sideOverride(faceOnAdj) != PipeSideOverride.DISABLED
                        && originCtx.allowsTransit(level, pipeBe.owner(), pipeBe.securityMode())) {
                    connected = true;
                    if (visitedConduits.add(adj.asLong())) {
                        queue.add(new MeasureNode(adj, faceOnAdj, pipeBe.owner(), pipeBe.securityMode()));
                    }
                }
            } else if (adjBlock instanceof PipeValveBlock) {
                if (PipeValveBlock.connectsSide(adjState, faceOnAdj)
                        && level.getBlockEntity(adj) instanceof PipeValveBlockEntity valve
                        && valve.networkLive() && !valve.locked()
                        && originCtx.allowsTransit(level, valve.owner(), valve.securityMode())
                        && valve.isOpen()
                        && (filter == null || valve.allowsResource(medium, filter, companionFilter))) {
                    connected = true;
                    if (visitedConduits.add(adj.asLong())) {
                        queue.add(new MeasureNode(adj, faceOnAdj, valve.owner(), valve.securityMode()));
                    }
                }
            } else {
                MeasureEndpoint ep = measureSingleEndpoint(level, adj, adjState, faceOnAdj, medium, originCtx, originCtx, filter, measuredChannels);
                if (ep.connectable) {
                    connected = true;
                    total = GasExternalBridge.saturatingAdd(total, ep.amount);
                }
            }
        }

        while (!queue.isEmpty()) {
            if (visitedConduits.size() >= MAX_VISITED_NODES) {
                complete = false;
                break;
            }
            MeasureNode cur = queue.poll();
            AccessContext curCtx = new AccessContext(cur.nodeOwner, cur.nodeMode);
            BlockState curState = level.getBlockState(cur.pos);

            if (curState.getBlock() instanceof PipeValveBlock) {
                if (cur.enteredFace == null) continue;
                Direction exitDir = cur.enteredFace.getOpposite();
                BlockPos nextPos = cur.pos.relative(exitDir);
                if (!chunkLoaded(level, nextPos)) {
                    complete = false;
                    continue;
                }
                Direction faceOnNext = exitDir.getOpposite();
                BlockState nextState = level.getBlockState(nextPos);
                Block nextBlock = nextState.getBlock();
                if (nextBlock instanceof TransportPipeBlock nextPipe && nextPipe.medium() == medium) {
                    if (level.getBlockEntity(nextPos) instanceof TransportPipeBlockEntity nextBe
                            && nextBe.networkLive()
                            && nextBe.sideOverride(faceOnNext) != PipeSideOverride.DISABLED
                            && curCtx.allowsConduitLink(level, nextBe.owner(), nextBe.securityMode())
                            && originCtx.allowsTransit(level, nextBe.owner(), nextBe.securityMode())) {
                        if (visitedConduits.add(nextPos.asLong())) {
                            queue.add(new MeasureNode(nextPos, faceOnNext, nextBe.owner(), nextBe.securityMode()));
                        }
                    }
                } else if (nextBlock instanceof PipeValveBlock) {
                    if (PipeValveBlock.connectsSide(nextState, faceOnNext)
                            && level.getBlockEntity(nextPos) instanceof PipeValveBlockEntity nextValve
                            && nextValve.networkLive() && !nextValve.locked()
                            && curCtx.allowsConduitLink(level, nextValve.owner(), nextValve.securityMode())
                            && originCtx.allowsTransit(level, nextValve.owner(), nextValve.securityMode())
                            && nextValve.isOpen()
                            && (filter == null || nextValve.allowsResource(medium, filter, companionFilter))) {
                        if (visitedConduits.add(nextPos.asLong())) {
                            queue.add(new MeasureNode(nextPos, faceOnNext, nextValve.owner(), nextValve.securityMode()));
                        }
                    }
                } else {
                    MeasureEndpoint ep = measureSingleEndpoint(level, nextPos, nextState, faceOnNext, medium, originCtx, curCtx, filter, measuredChannels);
                    if (ep.connectable) {
                        total = GasExternalBridge.saturatingAdd(total, ep.amount);
                    }
                }
                continue;
            }

            if (!(curState.getBlock() instanceof TransportPipeBlock curPipe) || curPipe.medium() != medium) continue;
            if (!(level.getBlockEntity(cur.pos) instanceof TransportPipeBlockEntity curBe) || !curBe.networkLive()) continue;

            for (Direction dir : Direction.values()) {
                if (curBe.sideOverride(dir) == PipeSideOverride.DISABLED) continue;
                BlockPos adj = cur.pos.relative(dir);
                if (!chunkLoaded(level, adj)) {
                    complete = false;
                    continue;
                }
                Direction faceOnAdj = dir.getOpposite();
                BlockState adjState = level.getBlockState(adj);
                Block adjBlock = adjState.getBlock();

                if (adjBlock instanceof TransportPipeBlock other && other.medium() == medium) {
                    if (level.getBlockEntity(adj) instanceof TransportPipeBlockEntity otherBe
                            && otherBe.networkLive()
                            && otherBe.sideOverride(faceOnAdj) != PipeSideOverride.DISABLED
                            && curCtx.allowsConduitLink(level, otherBe.owner(), otherBe.securityMode())
                            && originCtx.allowsTransit(level, otherBe.owner(), otherBe.securityMode())) {
                        if (visitedConduits.add(adj.asLong())) {
                            queue.add(new MeasureNode(adj, faceOnAdj, otherBe.owner(), otherBe.securityMode()));
                        }
                    }
                } else if (adjBlock instanceof PipeValveBlock) {
                    if (PipeValveBlock.connectsSide(adjState, faceOnAdj)
                            && level.getBlockEntity(adj) instanceof PipeValveBlockEntity valve
                            && valve.networkLive() && !valve.locked()
                            && curCtx.allowsConduitLink(level, valve.owner(), valve.securityMode())
                            && originCtx.allowsTransit(level, valve.owner(), valve.securityMode())
                            && valve.isOpen()
                            && (filter == null || valve.allowsResource(medium, filter, companionFilter))) {
                        if (visitedConduits.add(adj.asLong())) {
                            queue.add(new MeasureNode(adj, faceOnAdj, valve.owner(), valve.securityMode()));
                        }
                    }
                } else {
                    MeasureEndpoint ep = measureSingleEndpoint(level, adj, adjState, faceOnAdj, medium, originCtx, curCtx, filter, measuredChannels);
                    if (ep.connectable) {
                        total = GasExternalBridge.saturatingAdd(total, ep.amount);
                    }
                }
            }
        }
        return new Measurement(connected, total, complete);
    }

    private record MeasureEndpoint(boolean connectable, long amount) {
        static final MeasureEndpoint NONE = new MeasureEndpoint(false, 0L);
    }

    private static MeasureEndpoint measureSingleEndpoint(
                                                         ServerLevel level, BlockPos pos, BlockState state, Direction face,
                                                         PipeMedium medium, AccessContext originCtx, AccessContext lastEdgeCtx,
                                                         @Nullable Identifier filter, Set<String> measuredChannels) {
        Block block = state.getBlock();
        if (state.isAir()
                || block instanceof TransportPipeBlock
                || block instanceof PipeValveBlock
                || block instanceof MatterLevelEmitterBlock
                || block instanceof MatterCableBlock
                || block instanceof MatterCableRelayBlock) {
            return MeasureEndpoint.NONE;
        }

        // 1. Pressurized Tank
        if (block instanceof MatterVoidBlock) {
            return MeasureEndpoint.NONE;
        }
        if (block instanceof ChemicalTankBlock) {
            if (medium == PipeMedium.ITEM) return MeasureEndpoint.NONE;
            if (!ChemicalTankBlock.connectsSide(state, face)) return MeasureEndpoint.NONE;
            if (!(level.getBlockEntity(pos) instanceof ChemicalTankBlockEntity tank)) return MeasureEndpoint.NONE;
            boolean ok = medium == PipeMedium.FLUID
                    ? tank.allowsFluidSide(face, originCtx) && tank.allowsFluidSide(face, lastEdgeCtx)
                    : tank.allowsChemicalSide(face, originCtx) && tank.allowsChemicalSide(face, lastEdgeCtx);
            if (!ok) return MeasureEndpoint.NONE;
            String key = "block:" + pos.asLong();
            if (!measuredChannels.add(key)) return new MeasureEndpoint(true, 0L);
            if (medium == PipeMedium.FLUID) {
                var bridge = tank.internalFluidBridge();
                FluidResource res = bridge.getResource(0);
                if (res.isEmpty()) return new MeasureEndpoint(true, 0L);
                if (filter != null && !filter.equals(BuiltInRegistries.FLUID.getKey(res.getFluid()))) {
                    return new MeasureEndpoint(true, 0L);
                }
                return new MeasureEndpoint(true, Math.max(0L, bridge.getAmountAsLong(0)));
            }
            if (tank.storedAmount() <= 0L) return new MeasureEndpoint(true, 0L);
            SubstanceKey sub = tank.storedSubstance();
            if (sub != null) {
                if (sub.phase() != Phase.GAS || ReservedSubstances.reserved(sub)) return new MeasureEndpoint(true, 0L);
                Identifier subId = Identifier.tryParse(sub.id().toString());
                if (filter != null && !GasExternalBridge.idsEquivalent(filter, subId)) {
                    return new MeasureEndpoint(true, 0L);
                }
                return new MeasureEndpoint(true, Math.max(0L, tank.storedAmount()));
            }
            Identifier ext = tank.storedExternalChemical();
            if (ext != null && GasExternalBridge.isValidExternalChemical(ext)) {
                if (filter != null && !GasExternalBridge.idsEquivalent(filter, ext)) {
                    return new MeasureEndpoint(true, 0L);
                }
                long scale = GasExternalBridge.unitsPerExternalChemical(ext);
                return new MeasureEndpoint(true, GasExternalBridge.saturatingMultiply(Math.max(0L, tank.storedAmount()), scale));
            }
            return new MeasureEndpoint(true, 0L);
        }

        // 2. ReMatter Machine / Machine Port / Energy Cube (deduplicated by physical controller + medium!)
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof MachineBlockEntity machine) {
            if (medium == PipeMedium.FLUID) {
                if (!machine.allowsFluidPipeAccess(face, originCtx.owner(), originCtx.mode())
                        || !machine.allowsFluidPipeAccess(face, lastEdgeCtx.owner(), lastEdgeCtx.mode())) return MeasureEndpoint.NONE;
                String key = "machine:" + machine.getBlockPos().asLong() + ":fluid";
                if (!measuredChannels.add(key)) return new MeasureEndpoint(true, 0L);
                return new MeasureEndpoint(true, measureFluidHandler(machine.fluidTank(), filter));
            }
            if (medium == PipeMedium.ITEM) {
                if (!machine.allowsItemPipeAccess(face, originCtx.owner(), originCtx.mode())
                        || !machine.allowsItemPipeAccess(face, lastEdgeCtx.owner(), lastEdgeCtx.mode())) return MeasureEndpoint.NONE;
                var items = machine.sidedItems(face);
                if (items == null) return MeasureEndpoint.NONE;
                String key = "machine:" + machine.getBlockPos().asLong() + ":item";
                if (!measuredChannels.add(key)) return new MeasureEndpoint(true, 0L);
                return new MeasureEndpoint(true, measureItemHandler(items, filter));
            }
            if (!machine.allowsGasPipeAccess(face, originCtx.owner(), originCtx.mode())
                    || !machine.allowsGasPipeAccess(face, lastEdgeCtx.owner(), lastEdgeCtx.mode())) return MeasureEndpoint.NONE;
            String key = "machine:" + machine.getBlockPos().asLong() + ":gas";
            if (!measuredChannels.add(key)) return new MeasureEndpoint(true, 0L);
            return new MeasureEndpoint(true, measureDriveGas(machine, filter));
        }

        if (be instanceof MachinePortBlockEntity port) {
            var controller = port.controller(face);
            if (controller == null || !controller.automation()) return MeasureEndpoint.NONE;
            if (!originCtx.allowsEndpoint(level, controller.networkOwner(), controller.securityMode())
                    || !lastEdgeCtx.allowsEndpoint(level, controller.networkOwner(), controller.securityMode())) return MeasureEndpoint.NONE;
            if (medium == PipeMedium.FLUID) {
                if ((!port.mode().allows(MachinePortMode.FLUID_INPUT) && !port.mode().allows(MachinePortMode.FLUID_OUTPUT))
                        || (!controller.kind().decomposition() && !controller.kind().synthesis())) {
                    return MeasureEndpoint.NONE;
                }
                String key = "machine:" + controller.getBlockPos().asLong() + ":fluid";
                if (!measuredChannels.add(key)) return new MeasureEndpoint(true, 0L);
                return new MeasureEndpoint(true, measureFluidHandler(controller.fluidTank(), filter));
            }
            if (medium == PipeMedium.ITEM) {
                if (!port.mode().allows(MachinePortMode.ITEM_INPUT) && !port.mode().allows(MachinePortMode.ITEM_OUTPUT)) {
                    return MeasureEndpoint.NONE;
                }
                ResourceHandler<ItemResource> cap = level.getCapability(Capabilities.Item.BLOCK, pos, face);
                if (cap == null) return MeasureEndpoint.NONE;
                String key = "machine:" + controller.getBlockPos().asLong() + ":item";
                if (!measuredChannels.add(key)) return new MeasureEndpoint(true, 0L);
                return new MeasureEndpoint(true, measureItemHandler(cap, filter));
            }
            if (!port.mode().allows(MachinePortMode.CHEMICAL) || !controller.chemicalAutomationAllowed()) {
                return MeasureEndpoint.NONE;
            }
            String key = "machine:" + controller.getBlockPos().asLong() + ":gas";
            if (!measuredChannels.add(key)) return new MeasureEndpoint(true, 0L);
            return new MeasureEndpoint(true, measureDriveGas(controller, filter));
        }

        if (medium == PipeMedium.ITEM && be instanceof StorageBinBlockEntity bin) {
            if (!bin.allowsPipeAccess(face, originCtx) || !bin.allowsPipeAccess(face, lastEdgeCtx)) {
                return MeasureEndpoint.NONE;
            }
            String key = "block:" + pos.asLong();
            if (!measuredChannels.add(key)) return new MeasureEndpoint(true, 0L);
            if (bin.storedItem().isEmpty() || bin.storedCount() <= 0) return new MeasureEndpoint(true, 0L);
            if (filter != null && !filter.equals(BuiltInRegistries.ITEM.getKey(bin.storedItem().getItem()))) {
                return new MeasureEndpoint(true, 0L);
            }
            return new MeasureEndpoint(true, bin.storedCount());
        }
        if (medium == PipeMedium.ITEM && be instanceof dev.latrox.rematter.energy.EnergyCubeBlockEntity cube) {
            if (cube.locked()
                    || !originCtx.allowsEndpoint(level, cube.owner(), cube.securityMode())
                    || !lastEdgeCtx.allowsEndpoint(level, cube.owner(), cube.securityMode())) return MeasureEndpoint.NONE;
            var items = cube.sidedItems(face);
            if (items == null) return MeasureEndpoint.NONE;
            String key = "block:" + pos.asLong();
            if (!measuredChannels.add(key)) return new MeasureEndpoint(true, 0L);
            return new MeasureEndpoint(true, measureItemHandler(items, filter));
        }

        // 3. External Modded Fluid / Item / Mekanism Chemical Endpoint (PUBLIC conduits only!)
        if (lastEdgeCtx.mode() != SecurityMode.PUBLIC) return MeasureEndpoint.NONE;
        if (medium == PipeMedium.FLUID) {
            ResourceHandler<FluidResource> cap = level.getCapability(Capabilities.Fluid.BLOCK, pos, face);
            if (cap == null) return MeasureEndpoint.NONE;
            String key = "block:" + pos.asLong();
            if (!measuredChannels.add(key)) return new MeasureEndpoint(true, 0L);
            return new MeasureEndpoint(true, measureFluidHandler(cap, filter));
        }
        if (medium == PipeMedium.ITEM) {
            if (!isExternalBlockChunkSafe(level, pos)) return MeasureEndpoint.NONE;
            ResourceHandler<ItemResource> cap = level.getCapability(Capabilities.Item.BLOCK, pos, face);
            if (cap == null) return MeasureEndpoint.NONE;
            String key = "block:" + pos.asLong();
            if (!measuredChannels.add(key)) return new MeasureEndpoint(true, 0L);
            return new MeasureEndpoint(true, measureItemHandler(cap, filter));
        }
        if (!GasExternalBridge.hasExternalEndpoint(level, pos, face)) return MeasureEndpoint.NONE;
        String key = "block:" + pos.asLong();
        if (!measuredChannels.add(key)) return new MeasureEndpoint(true, 0L);
        GasExternalBridge.Adapter ext = GasExternalBridge.get();
        return new MeasureEndpoint(true, ext != null ? Math.max(0L, ext.measureExternalChemical(level, pos, face, filter)) : 0L);
    }

    private static long measureItemHandler(ResourceHandler<ItemResource> cap, @Nullable Identifier itemFilter) {
        long total = 0L;
        for (int i = 0; i < cap.size(); i++) {
            ItemResource res = cap.getResource(i);
            if (res.isEmpty()) continue;
            if (itemFilter != null) {
                Identifier id = BuiltInRegistries.ITEM.getKey(res.getItem());
                if (!itemFilter.equals(id)) continue;
            }
            total = GasExternalBridge.saturatingAdd(total, cap.getAmountAsLong(i));
        }
        return total;
    }

    private static long measureFluidHandler(ResourceHandler<FluidResource> cap, @Nullable Identifier fluidFilter) {
        long total = 0L;
        for (int i = 0; i < cap.size(); i++) {
            FluidResource res = cap.getResource(i);
            if (res.isEmpty()) continue;
            if (fluidFilter != null) {
                Identifier id = BuiltInRegistries.FLUID.getKey(res.getFluid());
                if (!fluidFilter.equals(id)) continue;
            }
            total = GasExternalBridge.saturatingAdd(total, cap.getAmountAsLong(i));
        }
        return total;
    }

    private static long measureDriveGas(MachineBlockEntity drive, @Nullable Identifier gasFilter) {
        MatterStore store = drive.matterStoreJournal().currentInventory();
        if (store == null) return 0L;
        long total = 0L;
        for (var entry : store.contents().entrySet()) {
            SubstanceKey key = entry.getKey();
            long amt = entry.getValue();
            if (amt <= 0L || key.phase() != Phase.GAS || ReservedSubstances.reserved(key)) continue;
            if (gasFilter != null) {
                Identifier subId = Identifier.tryParse(key.id().toString());
                if (!GasExternalBridge.idsEquivalent(gasFilter, subId)) continue;
            }
            total = GasExternalBridge.saturatingAdd(total, amt);
        }
        return total;
    }
}
