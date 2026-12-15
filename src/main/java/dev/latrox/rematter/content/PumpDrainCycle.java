package dev.latrox.rematter.content;

import static dev.latrox.rematter.content.FluidPumpBlockEntity.BUCKET_AMOUNT;
import static dev.latrox.rematter.content.FluidPumpBlockEntity.MAX_INTAKE_DEPTH;
import static dev.latrox.rematter.content.FluidPumpBlockEntity.TANK_CAPACITY;
import static dev.latrox.rematter.content.FluidPumpBlockEntity.isUpdateRegionLoaded;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.block.BreakBlockEvent;
import net.neoforged.neoforge.transfer.energy.SimpleEnergyHandler;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.fluid.FluidStacksResourceHandler;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import org.jspecify.annotations.Nullable;

/** Checks the intake and stages each world change until the matching energy and fluid transfer commits. */
final class PumpDrainCycle {
    private enum InfiniteWaterCheck { CONFIRMED, NOT_INFINITE, UNLOADED_WAIT }

    private final FluidPumpBlockEntity pump;
    private final SimpleEnergyHandler energy;
    private final FluidStacksResourceHandler tank;
    private final PumpPoolScan scan;
    private int intakeProbeCooldown;
    private int cooldown;

    PumpDrainCycle(FluidPumpBlockEntity pump, SimpleEnergyHandler energy, FluidStacksResourceHandler tank,
                   PumpPoolScan scan) {
        this.pump = pump;
        this.energy = energy;
        this.tank = tank;
        this.scan = scan;
    }

    void resetCooldown() {
        cooldown = 0;
    }

    private @Nullable Player resolveActor(ServerLevel server) {
        if (pump.owner() == null) return null;
        ServerPlayer online = server.getServer().getPlayerList().getPlayer(pump.owner());
        if (online != null) return online;
        return FakePlayerFactory.get(server, new GameProfile(pump.owner(), "[ReMatterPump]"));
    }

    void tick(ServerLevel server) {
        // Check security consistency / pause / redstone / tank space / energy before pumping.
        if (!pump.hasConsistentOwnership()) {
            pump.setIntakeDepth(server, 0);
            pump.setStatusAndActive(server, "idle", false);
            return;
        }
        if (pump.paused()) {
            cooldown = 0;
            probeIntakeForVisuals(server);
            pump.setStatusAndActive(server, "paused", false);
            return;
        }
        if (!pump.redstoneAllows(server)) {
            probeIntakeForVisuals(server);
            pump.setStatusAndActive(server, "redstone_off", false);
            return;
        }
        if (tank.getAmountAsLong(0) > TANK_CAPACITY - BUCKET_AMOUNT) {
            probeIntakeForVisuals(server);
            pump.setStatusAndActive(server, "tank_full", false);
            return;
        }
        int cost = pump.energyPerBucket();
        if (energy.getAmountAsLong() < cost) {
            probeIntakeForVisuals(server);
            pump.setStatusAndActive(server, "low_energy", false);
            return;
        }

        // Auto-extend vertical intake column up to 64 blocks down through air/flowing fluid in the same chunk.
        BlockPos intakeAnchor = resolveIntakeAnchor(server);
        if (intakeAnchor == null) {
            scan.invalidate();
            pump.setStatusAndActive(server, "no_fluid", false);
            return;
        }
        var anchorChunk = server.getChunkSource().getChunkNow(intakeAnchor.getX() >> 4, intakeAnchor.getZ() >> 4);
        if (anchorChunk == null) {
            pump.setStatusAndActive(server, "no_fluid", false);
            return;
        }
        BlockState anchorState = anchorChunk.getBlockState(intakeAnchor);
        FluidState anchorFluid = anchorState.getFluidState();
        if (!(anchorState.getBlock() instanceof LiquidBlock) || anchorFluid.isEmpty() || !anchorFluid.isSource()) {
            scan.invalidate();
            pump.setStatusAndActive(server, "no_fluid", false);
            return;
        }
        Fluid fluidType = anchorFluid.getType();
        FluidResource res = FluidResource.of(fluidType);
        if (!tank.getResource(0).isEmpty() && !tank.getResource(0).equals(res)) {
            pump.setStatusAndActive(server, "tank_mismatch", false);
            return;
        }
        // Require owner authorization for pumping fluid sources.
        Player actor = resolveActor(server);
        if (actor == null) {
            pump.setStatusAndActive(server, "no_fluid", false);
            return;
        }

        if (++cooldown < pump.cycleTicks()) {
            pump.setStatusAndActive(server, "pumping", true);
            return;
        }
        cooldown = 0;

        InfiniteWaterCheck waterCheck = checkInfiniteWater(server, intakeAnchor, fluidType);
        if (waterCheck == InfiniteWaterCheck.UNLOADED_WAIT) {
            pump.setStatusAndActive(server, "no_fluid", false);
            return;
        }

        if (waterCheck == InfiniteWaterCheck.CONFIRMED) {
            scan.invalidate();
            if (!server.mayInteract(actor, intakeAnchor) || pump.installedState() == null) {
                pump.setStatusAndActive(server, "no_fluid", false);
                return;
            }
            try (var tx = Transaction.openRoot()) {
                int takenFe = energy.extract(cost, tx);
                int insertedFluid = tank.insert(0, res, BUCKET_AMOUNT, tx);
                if (takenFe == cost && insertedFluid == BUCKET_AMOUNT) {
                    tx.commit();
                    pump.setStatusAndActive(server, "pumping", true);
                    return;
                }
            }
            pump.setStatusAndActive(server, "tank_full", false);
            return;
        }

        drainFinitePool(server, actor, intakeAnchor, fluidType, res, cost);
    }

    private void drainFinitePool(ServerLevel server, Player actor, BlockPos intakeAnchor,
                                 Fluid fluidType, FluidResource res, int cost) {
        if (!scan.advance(server, intakeAnchor, fluidType)) {
            continueScanNextTick(server);
            return;
        }
        while (true) {
            var selection = scan.poll(server, intakeAnchor, fluidType);
            if (!(selection instanceof PumpPoolScan.Target target)) {
                if (selection == PumpPoolScan.Status.WAITING) continueScanNextTick(server);
                else pump.setStatusAndActive(server, "no_fluid", false);
                return;
            }
            BlockPos drainPos = target.pos();
            BlockState drainState = target.state();
            if (!isUpdateRegionLoaded(server, drainPos) || !server.mayInteract(actor, drainPos)) continue;
            // Consult claim/protection listeners via BreakBlockEvent BEFORE modifying the world.
            BreakBlockEvent breakEvt = new BreakBlockEvent(server, drainPos, drainState, actor);
            NeoForge.EVENT_BUS.post(breakEvt);
            if (breakEvt.isCanceled()) {
                continue;
            }
            // Re-verify pump identity, energy/tank capacity, and exact source identity after hook callbacks!
            if (pump.installedState() == null || energy.getAmountAsLong() < cost
                    || tank.getAmountAsLong(0) > TANK_CAPACITY - BUCKET_AMOUNT
                    || (!tank.getResource(0).isEmpty() && !tank.getResource(0).equals(res))) {
                return;
            }
            if (!isUpdateRegionLoaded(server, drainPos)) {
                continue;
            }
            BlockState currentDrainState = server.getBlockState(drainPos);
            if (!currentDrainState.equals(drainState) || !server.mayInteract(actor, drainPos)) {
                continue;
            }
            if (!intakeAnchor.equals(resolveIntakeAnchor(server))
                    || !scan.pathStillLive(server, target, intakeAnchor, fluidType)) {
                scan.invalidate();
                continueScanNextTick(server);
                return;
            }
            // Dry-run energy & tank capacity before modifying the world block.
            try (var sim = Transaction.openRoot()) {
                if (energy.extract(cost, sim) != cost || tank.insert(0, res, BUCKET_AMOUNT, sim) != BUCKET_AMOUNT) {
                    pump.setStatusAndActive(server, "tank_full", false);
                    return;
                }
            }
            // Keep the 1x1 vertical bore open while matching fluid or a reachable vertical follow-up source remains beneath it.
            boolean keepBoreOpen = pump.replaceDrainedWithCobble()
                    && drainPos.getX() == pump.getBlockPos().getX()
                    && drainPos.getZ() == pump.getBlockPos().getZ()
                    && (isMatchingFluidBelow(server, drainPos, fluidType)
                    || scan.resolveNextVerticalAnchor(server, drainPos, fluidType) != null);
            BlockState replacement = (pump.replaceDrainedWithCobble() && !keepBoreOpen)
                    ? Blocks.COBBLESTONE.defaultBlockState()
                    : Blocks.AIR.defaultBlockState();
            BlockSnapshot snap = replacement.is(Blocks.COBBLESTONE)
                    ? BlockSnapshot.create(server.dimension(), server, drainPos) : null;
            // Stage replacement silently (zero neighbor/shape/plant updates until BOTH EntityPlaceEvent and FE+fluid commit succeed!).
            int silentFlags = Block.UPDATE_SKIP_ALL_SIDEEFFECTS;
            boolean staged = server.setBlock(drainPos, replacement, silentFlags);
            if (!staged || !server.getFluidState(drainPos).isEmpty()) {
                return;
            }
            if (snap != null) {
                BlockEvent.EntityPlaceEvent placeEvt = new BlockEvent.EntityPlaceEvent(snap, drainState, actor);
                NeoForge.EVENT_BUS.post(placeEvt);
                if (placeEvt.isCanceled()) {
                    if (isUpdateRegionLoaded(server, drainPos) && server.getBlockState(drainPos).equals(replacement)) {
                        server.setBlock(drainPos, drainState, silentFlags);
                    }
                    continue;
                }
                if (!isUpdateRegionLoaded(server, drainPos) || !server.getFluidState(drainPos).isEmpty()) {
                    return;
                }
            }
            // A placement callback can also sever the path. Only our own staged block may be restored.
            if (snap != null && !scan.pathStillLive(server, target, intakeAnchor, fluidType)) {
                if (server.getBlockState(drainPos).equals(replacement)) {
                    server.setBlock(drainPos, drainState, silentFlags);
                }
                scan.invalidate();
                if (pump.installedState() != null) continueScanNextTick(server);
                return;
            }
            boolean booked = false;
            if (pump.installedState() != null) {
                try (var tx = Transaction.openRoot()) {
                    int takenFe = energy.extract(cost, tx);
                    int insertedFluid = tank.insert(0, res, BUCKET_AMOUNT, tx);
                    if (takenFe == cost && insertedFluid == BUCKET_AMOUNT) {
                        tx.commit();
                        booked = true;
                    }
                }
            }
            if (booked) {
                // Emit the single vanilla notification & physics wave ONLY after commit (respecting any listener block swap).
                if (isUpdateRegionLoaded(server, drainPos) && server.getBlockState(drainPos).equals(replacement)) {
                    var commitChunk = server.getChunkSource().getChunkNow(drainPos.getX() >> 4, drainPos.getZ() >> 4);
                    if (commitChunk != null) {
                        drainState.affectNeighborsAfterRemoval(server, drainPos, false);
                        replacement.onPlace(server, drainPos, drainState, false);
                        server.markAndNotifyBlock(drainPos, commitChunk, drainState, replacement,
                                Block.UPDATE_ALL, Block.UPDATE_LIMIT);
                    }
                }
                if (pump.installedState() != null) {
                    pump.setStatusAndActive(server, "pumping", true);
                }
                return;
            }
            // Explicit side-effect-free compensation: restore source ONLY if drainPos still equals our staged replacement.
            if (isUpdateRegionLoaded(server, drainPos) && server.getBlockState(drainPos).equals(replacement)) {
                server.setBlock(drainPos, drainState, silentFlags);
            }
            if (pump.installedState() != null) {
                pump.setStatusAndActive(server, "tank_full", false);
            }
            return;
        }
    }

    private static boolean isMatchingFluidBelow(ServerLevel server, BlockPos pos, Fluid fluidType) {
        if (pos.getY() <= server.getMinY()) return false;
        BlockPos under = pos.below();
        var underChunk = server.getChunkSource().getChunkNow(under.getX() >> 4, under.getZ() >> 4);
        if (underChunk == null) return false;
        BlockState underSt = underChunk.getBlockState(under);
        FluidState underFs = underSt.getFluidState();
        return underSt.getBlock() instanceof LiquidBlock && !underFs.isEmpty() && underFs.getType().isSame(fluidType);
    }

    private void probeIntakeForVisuals(ServerLevel server) {
        if (++intakeProbeCooldown < 10) return;
        intakeProbeCooldown = 0;
        resolveIntakeAnchor(server);
    }

    /**
     * Scans straight down from directly below the pump up to {@link FluidPumpBlockEntity#MAX_INTAKE_DEPTH} blocks inside the pump's own
     * loaded chunk, passing through air and flowing fluid until it reaches the first genuine {@link LiquidBlock} source.
     */
    private @Nullable BlockPos resolveIntakeAnchor(ServerLevel server) {
        int x = pump.getBlockPos().getX();
        int z = pump.getBlockPos().getZ();
        var chunk = server.getChunkSource().getChunkNow(x >> 4, z >> 4);
        if (chunk == null) {
            pump.setIntakeDepth(server, 0);
            return null;
        }
        int minY = server.getMinY();
        for (int depth = 1; depth <= MAX_INTAKE_DEPTH; depth++) {
            int y = pump.getBlockPos().getY() - depth;
            if (y < minY) break;
            BlockPos pos = new BlockPos(x, y, z);
            if (!server.getWorldBorder().isWithinBounds(pos)) break;
            BlockState st = chunk.getBlockState(pos);
            FluidState fs = st.getFluidState();
            if (st.getBlock() instanceof LiquidBlock && !fs.isEmpty() && fs.isSource()) {
                pump.setIntakeDepth(server, depth - 1);
                return pos;
            }
            if (st.isAir() || (st.getBlock() instanceof LiquidBlock && !fs.isSource())) {
                continue;
            }
            break;
        }
        pump.setIntakeDepth(server, 0);
        return null;
    }

    private void continueScanNextTick(ServerLevel server) {
        cooldown = pump.cycleTicks() - 1;
        pump.setStatusAndActive(server, "pumping", true);
    }

    /**
     * Strictly verifies whether {@code below} belongs to a full 2x2 square of genuine water {@link LiquidBlock} sources.
     * Returns {@link InfiniteWaterCheck#UNLOADED_WAIT} if no complete loaded 2x2 is found but at least one candidate
     * square crosses into an unloaded chunk (so edge water pools are never wrongly drained).
     */
    private static InfiniteWaterCheck checkInfiniteWater(ServerLevel server, BlockPos below, Fluid fluidType) {
        if (fluidType != Fluids.WATER) return InfiniteWaterCheck.NOT_INFINITE;
        boolean sawUnloaded = false;
        int bx = below.getX(), by = below.getY(), bz = below.getZ();
        for (int ox = -1; ox <= 0; ox++) {
            for (int oz = -1; oz <= 0; oz++) {
                boolean squareComplete = true;
                boolean squareUnloaded = false;
                for (int dx = 0; dx <= 1 && squareComplete; dx++) {
                    for (int dz = 0; dz <= 1; dz++) {
                        int x = bx + ox + dx;
                        int z = bz + oz + dz;
                        var chunk = server.getChunkSource().getChunkNow(x >> 4, z >> 4);
                        if (chunk == null) {
                            squareUnloaded = true;
                            squareComplete = false;
                            break;
                        }
                        BlockState st = chunk.getBlockState(new BlockPos(x, by, z));
                        FluidState fs = st.getFluidState();
                        if (!(st.getBlock() instanceof LiquidBlock) || fs.getType() != Fluids.WATER || !fs.isSource()) {
                            squareComplete = false;
                            break;
                        }
                    }
                }
                if (squareComplete) return InfiniteWaterCheck.CONFIRMED;
                if (squareUnloaded) sawUnloaded = true;
            }
        }
        return sawUnloaded ? InfiniteWaterCheck.UNLOADED_WAIT : InfiniteWaterCheck.NOT_INFINITE;
    }
}
