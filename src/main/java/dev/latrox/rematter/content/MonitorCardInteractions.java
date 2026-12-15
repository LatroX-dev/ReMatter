package dev.latrox.rematter.content;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.common.util.FakePlayer;
import static dev.latrox.rematter.content.ConfigurationCardInteractions.canChangeSecurityViaCard;
import static dev.latrox.rematter.content.ConfigurationCardInteractions.isDeniedSecurityOnlyPaste;
import static dev.latrox.rematter.content.ConfigurationCardInteractions.requireNonZeroMask;

/** Captures targets and checks every affected monitor before changing a wall. */
final class MonitorCardInteractions {
    private MonitorCardInteractions() {}

    static InteractionResult interactMachinePortMonitorTarget(Player player, ServerLevel server, BlockPos pos,
                                                                      Direction face, ItemStack stack) {
        if (!(server.getBlockEntity(pos) instanceof MachinePortBlockEntity port)) return InteractionResult.PASS;
        var controller = port.controller(face);
        if (controller == null) controller = port.controller(null);
        if (controller == null || controller.hasUnsupportedData()) return InteractionResult.PASS;
        boolean readable = controller.kind().isEnergyMatrix() || controller.kind().isEnergyReactor() || controller.energyCapacity() > 0L;
        if (!readable) return InteractionResult.PASS;
        if (!controller.canAccess(player)) {
            player.sendOverlayMessage(Component.translatable("message.rematter.private_machine"));
            return InteractionResult.FAIL;
        }
        stack.set(ConfigurationCardData.TYPE.get(),
                ConfigurationCardData.fromMonitorTarget(server.dimension(), pos, face, controller.kind().id()));
        player.sendOverlayMessage(Component.translatable("message.rematter.config_card.monitor_target_selected",
                pos.getX(), pos.getY(), pos.getZ()));
        ModSounds.play(server, pos, ModSounds.CONFIG_CARD_READ);
        return InteractionResult.SUCCESS;
    }

    private static boolean allInteractable(ServerLevel server, Player player, java.util.List<BlockPos> positions) {
        for (BlockPos p : positions) {
            if (!server.mayInteract(player, p)) return false;
        }
        return true;
    }

    static InteractionResult interactMatterMonitor(Player player, ServerLevel server, BlockPos pos, ItemStack stack) {
        if (!(server.getBlockEntity(pos) instanceof MatterMonitorBlockEntity clicked) || clicked.locked()) {
            return InteractionResult.FAIL;
        }
        MatterMonitorBlockEntity master = clicked.findLoadedWallMaster();
        if (master == null || master.locked() || !server.mayInteract(player, master.getBlockPos())) {
            return InteractionResult.FAIL;
        }
        UUID existingOwner = master.owner();
        if (!master.canAccess(player) || !master.stillValid(player)) {
            if (existingOwner != null) master.interact(player);
            return InteractionResult.FAIL;
        }
        UUID plannedOwner = existingOwner != null ? existingOwner
                : (!(player instanceof FakePlayer) && !player.isSpectator() ? player.getUUID() : null);
        if (player.isShiftKeyDown()) {
            // Validate access, reach, and spawn protection on BOTH old unowned wall tiles AND the post-claim component before claiming (P2-03).
            if (existingOwner == null) {
                if (!allInteractable(server, player, master.wallPositions())) return InteractionResult.FAIL;
                var predictedForCopy = MatterMonitorWall.previewWallAfterPaste(
                        server, clicked, master, clicked.wallLinked(), plannedOwner, master.securityMode(), false);
                if (!server.mayInteract(player, predictedForCopy.masterPos())
                        || !allInteractable(server, player, predictedForCopy.positions())
                        || !allInteractable(server, player, predictedForCopy.affectedComponent())) {
                    return InteractionResult.FAIL;
                }
            }
            if (!master.interact(player) || !master.stillValid(player)) return InteractionResult.FAIL;
            master = clicked.findLoadedWallMaster();
            if (master == null || master.locked() || !server.mayInteract(player, master.getBlockPos())) {
                return InteractionResult.FAIL;
            }
            var remoteDim = master.remoteTargetPos() != null ? server.dimension() : null;
            var setup = new ConfigurationCardData.MatterMonitorSetup(
                    master.displayMode(), master.target(), master.thresholdMode(),
                    master.warnThreshold(), master.critThreshold(), master.securityMode(),
                    clicked.wallLinked(), master.showBar(), master.redstoneAlarm(),
                    master.storageFilter(), master.storageSlot(), master.watchlist(),
                    remoteDim, master.remoteTargetPos(), master.remoteTargetFace(), master.remoteTargetLabel(),
                    master.options());
            stack.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromMatterMonitor(setup));
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.copied", master.getDisplayName()));
            ModSounds.play(server, pos, ModSounds.CONFIG_CARD_READ);
            return InteractionResult.SUCCESS;
        }
        var data = stack.get(ConfigurationCardData.TYPE.get());
        var monitorTarget = data == null ? null : data.monitorTarget().orElse(null);
        if (monitorTarget != null) {
            if (!monitorTarget.dimension().equals(server.dimension())) {
                player.sendOverlayMessage(Component.translatable("message.rematter.config_card.monitor_target_dimension"));
                return InteractionResult.FAIL;
            }
            // Preview post-claim wall & component so claiming an unowned wall validates BOTH old claimed tiles AND new merged tiles (P2-03 / P2-04).
            if (existingOwner == null && !allInteractable(server, player, master.wallPositions())) {
                return InteractionResult.FAIL;
            }
            var predictedForTarget = MatterMonitorWall.previewWallAfterPaste(
                    server, clicked, master, clicked.wallLinked(), plannedOwner, master.securityMode(), false);
            if (!server.mayInteract(player, predictedForTarget.masterPos())
                    || !allInteractable(server, player, predictedForTarget.positions())
                    || !allInteractable(server, player, predictedForTarget.affectedComponent())) {
                return InteractionResult.FAIL;
            }
            if (predictedForTarget.masterPos().distSqr(monitorTarget.pos())
                    > (long) MatterMonitorBlockEntity.MAX_REMOTE_RANGE * MatterMonitorBlockEntity.MAX_REMOTE_RANGE) {
                player.sendOverlayMessage(Component.translatable("message.rematter.config_card.monitor_target_range",
                        MatterMonitorBlockEntity.MAX_REMOTE_RANGE));
                return InteractionResult.FAIL;
            }
            // Validate remote target ONCE before claiming ownership or mutating state (P2-04).
            var targetCheck = master.checkRemoteTargetAt(
                    server, player, predictedForTarget.masterPos(), predictedForTarget.positions(),
                    plannedOwner, master.securityMode(), monitorTarget.pos(), monitorTarget.face());
            if (!targetCheck.valid()) {
                player.sendOverlayMessage(Component.translatable("message.rematter.config_card.monitor_target_invalid"));
                return InteractionResult.FAIL;
            }
            if (!master.interact(player) || !master.stillValid(player)) return InteractionResult.FAIL;
            MatterMonitorBlockEntity resolvedMaster = clicked.findLoadedWallMaster();
            if (resolvedMaster == null || resolvedMaster.locked()
                    || !server.mayInteract(player, resolvedMaster.getBlockPos())) {
                return InteractionResult.FAIL;
            }
            resolvedMaster.applyValidatedRemoteTarget(
                    monitorTarget.pos(), monitorTarget.face(), monitorTarget.label(), targetCheck.blockId(), true);
            player.sendOverlayMessage(Component.translatable("message.rematter.config_card.monitor_target_bound",
                    monitorTarget.pos().getX(), monitorTarget.pos().getY(), monitorTarget.pos().getZ(), resolvedMaster.getDisplayName()));
            ModSounds.play(server, pos, ModSounds.CONFIG_CARD_WRITE);
            return InteractionResult.SUCCESS;
        }

        var setup = data == null ? null : data.matterMonitorSetup().orElse(null);
        if (setup == null) {
            player.sendOverlayMessage(Component.translatable(data == null
                    ? "message.rematter.config_card.empty_hint" : "message.rematter.config_card.incompatible"));
            return InteractionResult.FAIL;
        }
        if (!requireNonZeroMask(player, data, "matter_monitor")) return InteractionResult.FAIL;
        int mask = data.applyMask();
        if (isDeniedSecurityOnlyPaste(player, mask, "matter_monitor", setup.securityMode(), existingOwner)) {
            return InteractionResult.FAIL;
        }
        boolean changeLink = (mask & ConfigurationCardData.MASK_MODE) != 0 && clicked.wallLinked() != setup.wallLinked();
        boolean plannedLinked = (mask & ConfigurationCardData.MASK_MODE) != 0 ? setup.wallLinked() : clicked.wallLinked();
        boolean detachingToSolo = changeLink && !setup.wallLinked();
        MatterMonitorBlockEntity gridTarget = (!plannedLinked || !clicked.wallLinked()) ? clicked : master;
        int plannedGridW = (mask & ConfigurationCardData.MASK_MODE) != 0
                ? setup.options().gridWidth() : gridTarget.options().gridWidth();
        int plannedGridH = (mask & ConfigurationCardData.MASK_MODE) != 0
                ? setup.options().gridHeight() : gridTarget.options().gridHeight();
        boolean changeGrid = (mask & ConfigurationCardData.MASK_MODE) != 0
                && (gridTarget.options().gridWidth() != plannedGridW || gridTarget.options().gridHeight() != plannedGridH);
        boolean changeSecurity = (mask & ConfigurationCardData.MASK_SECURITY) != 0 && setup.securityMode() != null
                && canChangeSecurityViaCard(player, existingOwner);
        SecurityMode plannedSecurity = changeSecurity ? setup.securityMode() : master.securityMode();
        // Preview the exact final wall master & footprint BEFORE mutating or claiming ownership (P2-03 / P2-04).
        var predictedWall = MatterMonitorWall.previewWallAfterPaste(
                server, clicked, master, plannedLinked, plannedOwner, plannedSecurity,
                changeSecurity && !detachingToSolo, plannedGridW, plannedGridH, changeGrid);
        // Reject any paste whose old wall, predicted wall, master, or repartitioned component touches a protected area (e.g. spawn protection boundary).
        if (!server.mayInteract(player, predictedWall.masterPos())
                || !allInteractable(server, player, predictedWall.positions())
                || !allInteractable(server, player, predictedWall.affectedComponent())
                || !allInteractable(server, player, master.wallPositions())) {
            return InteractionResult.FAIL;
        }

        boolean pasteRemote = (mask & ConfigurationCardData.MASK_FILTER) != 0 && setup.remotePos() != null;
        MatterMonitorBlockEntity.RemoteTargetCheck remoteCheck = MatterMonitorBlockEntity.RemoteTargetCheck.INVALID;
        if (pasteRemote) {
            if (setup.remoteDimension() == null || !setup.remoteDimension().equals(server.dimension())) {
                player.sendOverlayMessage(Component.translatable("message.rematter.config_card.monitor_target_dimension"));
                return InteractionResult.FAIL;
            }
            if (predictedWall.masterPos().distSqr(setup.remotePos())
                    > (long) MatterMonitorBlockEntity.MAX_REMOTE_RANGE * MatterMonitorBlockEntity.MAX_REMOTE_RANGE) {
                player.sendOverlayMessage(Component.translatable("message.rematter.config_card.monitor_target_range",
                        MatterMonitorBlockEntity.MAX_REMOTE_RANGE));
                return InteractionResult.FAIL;
            }
            remoteCheck = master.checkRemoteTargetAt(
                    server, player, predictedWall.masterPos(), predictedWall.positions(),
                    plannedOwner, plannedSecurity, setup.remotePos(), setup.remoteFace());
            if (!remoteCheck.valid()) {
                player.sendOverlayMessage(Component.translatable("message.rematter.config_card.monitor_target_invalid"));
                return InteractionResult.FAIL;
            }
        }

        // Snapshot baseline config from the pre-mutation master (so Solo detach or link-merge preserves masked fields cleanly).
        var priorWallPositions = master.wallPositions();
        var baseMode = master.displayMode();
        boolean baseShowBar = master.showBar();
        var baseTarget = master.target();
        var baseFilter = master.storageFilter();
        int baseSlot = master.storageSlot();
        var baseWatchlist = master.watchlist();
        boolean baseRedstone = master.redstoneAlarm();
        var baseTMode = master.thresholdMode();
        int baseWarn = master.warnThreshold();
        int baseCrit = master.critThreshold();
        var baseOptions = master.options();

        // All validations succeeded: claim ownership without premature wall-merge, then apply detach/security/grid/link in exact preview order.
        boolean claimedNow = false;
        if (existingOwner == null) {
            master.claimUnownedBeforeCardApply(player);
            claimedNow = master.owner() != null;
            if (!master.canAccess(player) || !master.stillValid(player)) return InteractionResult.FAIL;
        } else {
            if (!master.interact(player) || !master.stillValid(player)) return InteractionResult.FAIL;
        }
        MatterMonitorBlockEntity finalMaster;
        if (detachingToSolo) {
            clicked.setWallLinked(false);
            finalMaster = clicked.findLoadedWallMaster();
            if (finalMaster == null || finalMaster.locked()
                    || !server.mayInteract(player, finalMaster.getBlockPos())) {
                return InteractionResult.FAIL;
            }
            if (changeSecurity) {
                finalMaster.setSecurityMode(player, setup.securityMode());
                finalMaster = clicked.findLoadedWallMaster();
                if (finalMaster == null || finalMaster.locked()) return InteractionResult.FAIL;
            }
        } else {
            // Apply grid hint BEFORE security/linking so any recomputation already enforces the target WxH cap.
            if (changeGrid) {
                gridTarget.setGridHintBeforeRecompute(plannedGridW, plannedGridH);
            }
            if (changeSecurity) {
                MatterMonitorBlockEntity secMaster = clicked.findLoadedWallMaster();
                if (secMaster == null || secMaster.locked()) return InteractionResult.FAIL;
                secMaster.setSecurityMode(player, setup.securityMode());
            }
            if (changeLink) {
                clicked.setWallLinked(setup.wallLinked());
            } else if ((claimedNow || changeGrid) && clicked.wallLinked()
                    && gridTarget.getBlockState().getBlock() instanceof MatterMonitorBlock block) {
                Direction facing = gridTarget.getBlockState().getValue(MatterMonitorBlock.FACING);
                MatterMonitorWall.recomputeAround(server, gridTarget.getBlockPos(), facing);
                for (BlockPos p : priorWallPositions) {
                    MatterMonitorBlock.notifyLoadedAlarmNeighbors(server, p, facing, block);
                }
            }
            finalMaster = gridTarget.findLoadedWallMaster();
            if (finalMaster == null || finalMaster.locked()
                    || !server.mayInteract(player, finalMaster.getBlockPos())) {
                return InteractionResult.FAIL;
            }
        }
        var nextMode = (mask & ConfigurationCardData.MASK_MODE) != 0 ? setup.displayMode() : baseMode;
        boolean nextShowBar = (mask & ConfigurationCardData.MASK_MODE) != 0 ? setup.showBar() : baseShowBar;
        var nextTarget = (mask & ConfigurationCardData.MASK_FILTER) != 0 ? setup.target() : baseTarget;
        var nextFilter = (mask & ConfigurationCardData.MASK_FILTER) != 0 ? setup.storageFilter() : baseFilter;
        int nextSlot = (mask & ConfigurationCardData.MASK_FILTER) != 0 ? setup.storageSlot() : baseSlot;
        var nextWatchlist = (mask & ConfigurationCardData.MASK_FILTER) != 0 ? setup.watchlist() : baseWatchlist;
        boolean nextRedstone = (mask & ConfigurationCardData.MASK_REDSTONE) != 0 ? setup.redstoneAlarm() : baseRedstone;
        var nextTMode = (mask & ConfigurationCardData.MASK_THRESHOLDS) != 0 ? setup.thresholdMode() : baseTMode;
        int nextWarn = (mask & ConfigurationCardData.MASK_THRESHOLDS) != 0 ? setup.warnThreshold() : baseWarn;
        int nextCrit = (mask & ConfigurationCardData.MASK_THRESHOLDS) != 0 ? setup.critThreshold() : baseCrit;
        boolean maskMode = (mask & ConfigurationCardData.MASK_MODE) != 0;
        boolean maskRedstone = (mask & ConfigurationCardData.MASK_REDSTONE) != 0;
        boolean maskThresholds = (mask & ConfigurationCardData.MASK_THRESHOLDS) != 0;
        var srcOpt = setup.options();
        var nextOptions = new MatterMonitorOptions(
                maskMode ? srcOpt.showHeader() : baseOptions.showHeader(),
                maskMode ? srcOpt.accentTheme() : baseOptions.accentTheme(),
                maskMode ? srcOpt.valueFormat() : baseOptions.valueFormat(),
                maskMode ? srcOpt.showTrend() : baseOptions.showTrend(),
                maskMode ? srcOpt.textDensity() : baseOptions.textDensity(),
                maskMode ? srcOpt.showGraph() : baseOptions.showGraph(),
                maskMode ? srcOpt.graphScale() : baseOptions.graphScale(),
                maskMode ? srcOpt.graphWindow() : baseOptions.graphWindow(),
                maskMode ? srcOpt.gridWidth() : baseOptions.gridWidth(),
                maskMode ? srcOpt.gridHeight() : baseOptions.gridHeight(),
                maskMode ? srcOpt.lockInWorldCycle() : baseOptions.lockInWorldCycle(),
                maskMode ? srcOpt.listSort() : baseOptions.listSort(),
                maskMode ? srcOpt.maxListRows() : baseOptions.maxListRows(),
                maskRedstone ? srcOpt.redstoneRule() : baseOptions.redstoneRule(),
                maskThresholds ? srcOpt.alertPulse() : baseOptions.alertPulse());
        // If clearing/changing grid on gridTarget caused an adjacent explicitly-sized master to absorb it,
        // preserve that master's own grid dimensions so geometry and stored grid never diverge (P2-1).
        if (finalMaster != gridTarget) {
            nextOptions = nextOptions.withGrid(finalMaster.options().gridWidth(), finalMaster.options().gridHeight());
        }
        boolean applyRemoteOverride = (mask & ConfigurationCardData.MASK_FILTER) != 0;
        if ((mask & (ConfigurationCardData.MASK_MODE | ConfigurationCardData.MASK_FILTER
                | ConfigurationCardData.MASK_REDSTONE | ConfigurationCardData.MASK_THRESHOLDS)) != 0) {
            finalMaster.applyCardPaste(nextMode, nextTarget, nextTMode, nextWarn, nextCrit,
                    nextShowBar, nextRedstone, nextFilter, nextSlot, nextWatchlist, nextOptions,
                    applyRemoteOverride, pasteRemote ? setup.remotePos() : null, setup.remoteFace(),
                    pasteRemote ? setup.remoteLabel() : "",
                    pasteRemote ? remoteCheck.blockId() : null);
        }
        player.sendOverlayMessage(Component.translatable("message.rematter.config_card.pasted", finalMaster.getDisplayName()));
        ModSounds.play(server, pos, ModSounds.CONFIG_CARD_WRITE);
        return InteractionResult.SUCCESS;
    }
}
