package dev.latrox.rematter.content;

import dev.latrox.rematter.content.PipeNetwork.AccessContext;
import dev.latrox.rematter.content.PipeNetwork.PipeFlowHop;
import dev.latrox.rematter.content.PipeNetwork.SinkRoute;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jspecify.annotations.Nullable;

/**
 * One synchronous search from one arm. All destinations share predecessor nodes.
 * Never retain a search across a transfer, side change or tick.
 */
final class PipeRouting {
    private final ServerLevel level;
    private final BlockPos start;
    private final @Nullable Direction entry;
    private final PipeMedium medium;
    private final AccessContext origin;
    private final @Nullable BlockPos source;
    private final @Nullable Direction sourceFace;
    private final @Nullable BlockPos partner;
    private final @Nullable MachineBlockEntity sourceController;
    private @Nullable List<Target> unfiltered;

    PipeRouting(ServerLevel level, BlockPos start, @Nullable Direction entry, PipeMedium medium,
                AccessContext origin, @Nullable BlockPos source, @Nullable Direction sourceFace) {
        this.level = level;
        this.start = start;
        this.entry = entry;
        this.medium = medium;
        this.origin = origin;
        this.source = source;
        this.sourceFace = sourceFace;
        BlockPos other = null;
        MachineBlockEntity controller = null;
        if (source != null && PipeNetwork.chunkLoaded(level, source)) {
            BlockState state = level.getBlockState(source);
            if (medium == PipeMedium.ITEM && state.getBlock() instanceof ChestBlock
                    && state.hasProperty(ChestBlock.TYPE) && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
                other = source.relative(ChestBlock.getConnectedDirection(state));
            } else if (state.getBlock() instanceof MachinePortBlock
                    && level.getBlockEntity(source) instanceof MachinePortBlockEntity port) {
                controller = port.controller(sourceFace);
            } else if (state.getBlock() instanceof MachineBlock && level.getBlockEntity(source) instanceof MachineBlockEntity machine) {
                controller = machine;
            }
        }
        partner = other;
        sourceController = controller;
    }

    private record BfsNode(BlockPos pos, @Nullable Direction enteredFace, long minRate,
                           @Nullable TransportPipeBlockEntity pipe, @Nullable PipeValveBlockEntity valve,
                           @Nullable UUID nodeOwner, SecurityMode nodeMode,
                           @Nullable BfsNode parent, int depth) {}

    record Target(BlockPos endpointPos, Direction endpointFace, int priority, AccessContext lastEdgeCtx, BfsNode tail) {
        /** Only explicit inspection callers need a copy of the complete route. */
        SinkRoute snapshot() {
            var pipes = new ArrayList<TransportPipeBlockEntity>();
            var valves = new ArrayList<PipeValveBlockEntity>();
            var hops = new ArrayList<PipeFlowHop>();
            Direction exit = endpointFace.getOpposite();
            for (var node = tail; node != null; node = node.parent) {
                if (node.pipe != null) {
                    pipes.add(node.pipe);
                    hops.add(new PipeFlowHop(node.pipe, node.enteredFace, exit, node.depth));
                } else {
                    valves.add(node.valve);
                }
                if (node.enteredFace != null) exit = node.enteredFace.getOpposite();
            }
            return new SinkRoute(endpointPos, endpointFace, tail.minRate, priority, lastEdgeCtx,
                    List.copyOf(pipes.reversed()), List.copyOf(valves.reversed()), List.copyOf(hops.reversed()));
        }

        long rateHint() {
            return tail.minRate;
        }

        long remainingBudget(long tick) {
            long cap = Long.MAX_VALUE;
            for (var node = tail; node != null && cap > 0; node = node.parent) {
                cap = Math.min(cap, node.pipe != null
                        ? node.pipe.remainingBudget(tick) : node.valve.remainingBudget(tick));
            }
            return cap;
        }

        void reserve(long tick, long amount, TransactionContext tx) {
            for (var node = tail; node != null; node = node.parent) {
                if (node.pipe != null) node.pipe.reserveBudget(tick, amount, tx);
                else node.valve.reserveBudget(tick, amount, tx);
            }
        }

        void showFluid(FluidResource resource) {
            for (var node = tail; node != null; node = node.parent) {
                if (node.pipe != null && node.pipe.networkLive()) node.pipe.markFluidFlow(resource);
            }
        }

        void showItem(ItemResource resource) {
            Direction exit = endpointFace.getOpposite();
            for (var node = tail; node != null; node = node.parent) {
                if (node.pipe != null && node.pipe.networkLive()) {
                    node.pipe.markItemFlow(resource, node.enteredFace, exit, node.depth);
                }
                if (node.enteredFace != null) exit = node.enteredFace.getOpposite();
            }
        }
    }

    /**
     * A rejected simulation has not changed stock or budget. Only share the search between
     * those probes when no destination or valve can distinguish the resource IDs.
     * Endpoints and budgets are resolved live before the real transfer.
     */
    List<Target> receivers(@Nullable Identifier primary, @Nullable Identifier secondary) {
        if (!PipeNetwork.chunkLoaded(level, start)) return List.of();
        var first = level.getBlockEntity(start);
        long tick = level.getGameTime();
        BfsNode root;
        boolean share = true;
        if (first instanceof TransportPipeBlockEntity pipe && pipe.medium() == medium && pipe.networkLive()) {
            if (entry != null && (pipe.sideOverride(entry) == PipeSideOverride.DISABLED
                    || !pipe.connectorRedstoneAllows(level, entry)
                    || !pipe.connectorAllowsResource(entry, primary, secondary))) return List.of();
            if (!origin.allowsConduitLink(level, pipe.owner(), pipe.securityMode())) return List.of();
            if (unfiltered != null) return unfiltered;
            root = new BfsNode(start, entry, pipe.remainingBudget(tick), pipe, null,
                    pipe.owner(), pipe.securityMode(), null, 0);
        } else if (entry != null && first instanceof PipeValveBlockEntity valve
                && PipeValveBlock.connectsSide(level.getBlockState(start), entry)
                && valve.networkLive() && !valve.locked()
                && origin.allowsConduitLink(level, valve.owner(), valve.securityMode())
                && valve.allowsDirection(entry, entry.getOpposite())
                && valve.allowsResource(medium, primary, secondary)) {
            root = new BfsNode(start, entry, valve.remainingBudget(tick), null, valve,
                    valve.owner(), valve.securityMode(), null, 0);
            share = false;
        } else return List.of();
        if (root.minRate <= 0) return List.of();

        var routes = new ArrayList<Target>();
        var visited = new HashSet<Long>();
        var queue = new ArrayDeque<BfsNode>();
        visited.add(start.asLong());
        queue.add(root);
        while (!queue.isEmpty()) {
            var cur = queue.removeFirst();
            if (cur.pipe != null ? !cur.pipe.networkLive() : !cur.valve.networkLive() || cur.valve.locked()) continue;
            var edge = new AccessContext(cur.nodeOwner, cur.nodeMode);
            for (Direction dir : Direction.values()) {
                // Valves only exit axially. Connector filters are evaluated at device endpoints.
                if (cur.valve != null && (cur.enteredFace == null || dir != cur.enteredFace.getOpposite())) continue;
                var mode = cur.pipe == null ? PipeSideOverride.AUTO : cur.pipe.sideOverride(dir);
                if (mode == PipeSideOverride.DISABLED) continue;
                BlockPos pos = cur.pos.relative(dir);
                if (!PipeNetwork.chunkLoaded(level, pos)) continue;
                Direction face = dir.getOpposite();
                BlockState state = level.getBlockState(pos);
                if (state.getBlock() instanceof TransportPipeBlock pipeBlock) {
                    if (pipeBlock.medium() != medium || visited.size() >= PipeNetwork.MAX_VISITED_NODES
                            || visited.contains(pos.asLong())) continue;
                    if (!(level.getBlockEntity(pos) instanceof TransportPipeBlockEntity pipe)
                            || !pipe.networkLive() || pipe.sideOverride(face) == PipeSideOverride.DISABLED
                            || !edge.allowsConduitLink(level, pipe.owner(), pipe.securityMode())
                            || !origin.allowsTransit(level, pipe.owner(), pipe.securityMode())) continue;
                    long budget = pipe.remainingBudget(tick);
                    if (budget <= 0) continue;
                    visited.add(pos.asLong());
                    queue.add(new BfsNode(pos, face, Math.min(cur.minRate, budget), pipe, null,
                            pipe.owner(), pipe.securityMode(), cur, cur.depth + 1));
                } else if (state.getBlock() instanceof PipeValveBlock) {
                    if (visited.size() >= PipeNetwork.MAX_VISITED_NODES || visited.contains(pos.asLong())
                            || !PipeValveBlock.connectsSide(state, face)
                            || !(level.getBlockEntity(pos) instanceof PipeValveBlockEntity valve)
                            || !valve.networkLive() || valve.locked()
                            || !edge.allowsConduitLink(level, valve.owner(), valve.securityMode())
                            || !origin.allowsTransit(level, valve.owner(), valve.securityMode())
                            || !valve.allowsDirection(face, face.getOpposite())) continue;
                    if (!valve.filterIds().isEmpty()) share = false;
                    if (!valve.allowsResource(medium, primary, secondary)) continue;
                    long budget = valve.remainingBudget(tick);
                    if (budget <= 0) continue;
                    visited.add(pos.asLong());
                    queue.add(new BfsNode(pos, face, Math.min(cur.minRate, budget), null, valve,
                            valve.owner(), valve.securityMode(), cur, cur.depth + 1));
                } else if (mode != PipeSideOverride.EXTRACT && !state.isAir()) {
                    int priority = 0;
                    if (cur.pipe != null) {
                        if (!cur.pipe.connectorRedstoneAllows(level, dir)) continue;
                        var config = cur.pipe.connectorConfig(dir);
                        if (!config.filterIds().isEmpty()) share = false;
                        if (!cur.pipe.connectorAllowsResource(dir, primary, secondary)) continue;
                        priority = config.priority();
                    }
                    // Each (position, face) borders exactly one conduit, visited at most once.
                    if (isReachableSinkEndpoint(pos, state, face, edge)) {
                        routes.add(new Target(pos, face, priority, edge, cur));
                    }
                }
            }
        }
        routes.sort((a, b) -> Integer.compare(b.priority(), a.priority()));
        if (share) unfiltered = routes;
        return routes;
    }

    void afterTransfer() {
        unfiltered = null;
    }

    private boolean isReachableSinkEndpoint(BlockPos pos, BlockState state, Direction face, AccessContext lastEdgeCtx) {
        if (pos.equals(source)) {
            if (medium == PipeMedium.ITEM || face == sourceFace || state.getBlock() instanceof MachineBlock
                    || state.getBlock() instanceof MachinePortBlock || state.getBlock() instanceof ChemicalTankBlock
                    || state.getBlock() instanceof FluidPumpBlock) return false;
        }
        if (pos.equals(partner)) return false;
        Block block = state.getBlock();
        if (state.isAir()
                || block instanceof TransportPipeBlock
                || block instanceof PipeValveBlock
                || block instanceof MatterLevelEmitterBlock
                || block instanceof MatterCableBlock
                || block instanceof MatterCableRelayBlock) {
            return false;
        }
        if (block instanceof MatterVoidBlock) {
            if (!(level.getBlockEntity(pos) instanceof MatterVoidBlockEntity mv)) return false;
            return mv.allowsPipeInput(face, medium, origin) && mv.allowsPipeInput(face, medium, lastEdgeCtx);
        }
        if (block instanceof ChemicalTankBlock) {
            if (medium == PipeMedium.ITEM) return false;
            if (!ChemicalTankBlock.connectsSide(state, face)) return false;
            if (!(level.getBlockEntity(pos) instanceof ChemicalTankBlockEntity tank)) return false;
            return medium == PipeMedium.FLUID
                    ? tank.allowsFluidInput(face, origin) && tank.allowsFluidInput(face, lastEdgeCtx)
                    : tank.allowsChemicalInput(face, origin) && tank.allowsChemicalInput(face, lastEdgeCtx);
        }
        if (block instanceof MachineBlock) {
            if (!(level.getBlockEntity(pos) instanceof MachineBlockEntity machine) || machine == sourceController) return false;
            return switch (medium) {
                case FLUID -> machine.allowsFluidPipeAccess(face, origin.owner(), origin.mode())
                        && machine.allowsFluidPipeAccess(face, lastEdgeCtx.owner(), lastEdgeCtx.mode())
                        && machine.allowsPort(face, MachinePortMode.FLUID_INPUT);
                case GAS -> machine.allowsGasPipeAccess(face, origin.owner(), origin.mode())
                        && machine.allowsGasPipeAccess(face, lastEdgeCtx.owner(), lastEdgeCtx.mode());
                case ITEM -> machine.allowsItemPipeAccess(face, origin.owner(), origin.mode())
                        && machine.allowsItemPipeAccess(face, lastEdgeCtx.owner(), lastEdgeCtx.mode())
                        && machine.allowsPort(face, MachinePortMode.ITEM_INPUT);
            };
        }
        if (block instanceof MachinePortBlock) {
            if (!(level.getBlockEntity(pos) instanceof MachinePortBlockEntity port)) return false;
            var controller = port.controller(face);
            if (controller == null || !controller.automation()) return false;
            if (controller == sourceController) return false;
            if (!origin.allowsEndpoint(level, controller.networkOwner(), controller.securityMode())
                    || !lastEdgeCtx.allowsEndpoint(level, controller.networkOwner(), controller.securityMode())) return false;
            return switch (medium) {
                case FLUID -> port.mode().allows(MachinePortMode.FLUID_INPUT);
                case GAS -> port.mode().allows(MachinePortMode.CHEMICAL) && controller.chemicalAutomationAllowed();
                case ITEM -> port.mode().allows(MachinePortMode.ITEM_INPUT);
            };
        }
        if (medium == PipeMedium.ITEM && block instanceof StorageBinBlock) {
            if (!(level.getBlockEntity(pos) instanceof StorageBinBlockEntity bin)) return false;
            return bin.allowsPipeInsert(face, origin) && bin.allowsPipeInsert(face, lastEdgeCtx);
        }
        if (medium == PipeMedium.ITEM && block instanceof ChargingPadBlock) {
            if (!(level.getBlockEntity(pos) instanceof ChargingPadBlockEntity pad)) return false;
            return pad.allowsPipeAccess(face, origin) && pad.allowsPipeAccess(face, lastEdgeCtx)
                    && pad.worldPortMode(face).allows(MachinePortMode.ITEM_INPUT);
        }
        if (medium == PipeMedium.ITEM && block instanceof dev.latrox.rematter.energy.EnergyCubeBlock) {
            if (!(level.getBlockEntity(pos) instanceof dev.latrox.rematter.energy.EnergyCubeBlockEntity cube) || cube.locked()) return false;
            return origin.allowsEndpoint(level, cube.owner(), cube.securityMode())
                    && lastEdgeCtx.allowsEndpoint(level, cube.owner(), cube.securityMode())
                    && cube.sidedItems(face) != null;
        }
        if (origin.mode() != SecurityMode.PUBLIC || lastEdgeCtx.mode() != SecurityMode.PUBLIC) {
            return false;
        }
        return switch (medium) {
            case FLUID -> {
                if (!PipeNetwork.isExternalWriteRegionSafe(level, pos)) yield false;
                var sink = level.getCapability(Capabilities.Fluid.BLOCK, pos, face);
                // Foreign machines may expose separate input and output tanks on the same block.
                yield sink != null && (!pos.equals(source) || sourceFace == null
                        || sink != level.getCapability(Capabilities.Fluid.BLOCK, pos, sourceFace));
            }
            case GAS -> PipeNetwork.isExternalWriteRegionSafe(level, pos)
                    && GasExternalBridge.hasExternalEndpoint(level, pos, face);
            case ITEM -> PipeNetwork.isExternalWriteRegionSafe(level, pos)
                    && level.getCapability(Capabilities.Item.BLOCK, pos, face) != null;
        };
    }
}
