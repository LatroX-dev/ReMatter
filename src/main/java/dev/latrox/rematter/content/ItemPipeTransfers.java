package dev.latrox.rematter.content;

import static dev.latrox.rematter.content.PipeNetwork.isExternalWriteRegionSafe;

import dev.latrox.rematter.content.PipeNetwork.AccessContext;
import dev.latrox.rematter.content.PipeRouting.Target;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.item.ItemResource;
import org.jspecify.annotations.Nullable;

/** Resolves live item endpoints and maps transfer contents to filters and visuals. */
final class ItemPipeTransfers extends ResourcePipeTransfers<ItemResource> {
    static final ItemPipeTransfers INSTANCE = new ItemPipeTransfers();

    private ItemPipeTransfers() {
        super(PipeMedium.ITEM, ItemResource.EMPTY);
    }

    @Override Identifier id(ItemResource resource) {
        return BuiltInRegistries.ITEM.getKey(resource.getItem());
    }

    @Override void show(Target route, ItemResource resource) {
        route.showItem(resource);
    }

    @Override @Nullable ResourceHandler<ItemResource> resolveSource(
            ServerLevel level, BlockPos pos, Direction face, AccessContext originCtx) {
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof TransportPipeBlock || state.getBlock() instanceof PipeValveBlock
                || state.getBlock() instanceof ChemicalTankBlock) return null;
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof StorageBinBlockEntity bin) {
            return bin.allowsPipeExtract(face, originCtx) ? bin.pipeItemBridge(face) : null;
        }
        if (be instanceof ChargingPadBlockEntity pad) {
            return pad.allowsPipeAccess(face, originCtx) && pad.worldPortMode(face).allows(MachinePortMode.ITEM_OUTPUT)
                    ? pad.pipeItemBridge(face, originCtx) : null;
        }
        if (be instanceof MachineBlockEntity machine) {
            if (!machine.allowsItemPipeAccess(face, originCtx.owner(), originCtx.mode())
                    || !machine.allowsPort(face, MachinePortMode.ITEM_OUTPUT)) return null;
            return machine.sidedItems(face);
        }
        if (be instanceof MachinePortBlockEntity port) {
            var controller = port.controller(face);
            if (controller == null || !controller.automation() || !port.mode().allows(MachinePortMode.ITEM_OUTPUT)
                    || !originCtx.allowsEndpoint(level, controller.networkOwner(), controller.securityMode())) {
                return null;
            }
            return level.getCapability(Capabilities.Item.BLOCK, pos, face);
        }
        if (be instanceof dev.latrox.rematter.energy.EnergyCubeBlockEntity cube) {
            if (cube.locked() || !originCtx.allowsEndpoint(level, cube.owner(), cube.securityMode())) return null;
            return cube.sidedItems(face);
        }
        if (be != null && be.getClass().getPackageName().startsWith("dev.latrox.rematter.")) {
            return null;
        }
        if (originCtx.mode() != SecurityMode.PUBLIC || !isExternalWriteRegionSafe(level, pos)) return null;
        return level.getCapability(Capabilities.Item.BLOCK, pos, face);
    }

    @Override @Nullable ResourceHandler<ItemResource> resolveSink(
            ServerLevel level, BlockPos pos, Direction face, AccessContext originCtx, AccessContext lastEdgeCtx) {
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof TransportPipeBlock || state.getBlock() instanceof PipeValveBlock
                || state.getBlock() instanceof ChemicalTankBlock) return null;
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof StorageBinBlockEntity bin) {
            return bin.allowsPipeInsert(face, originCtx) && bin.allowsPipeInsert(face, lastEdgeCtx)
                    ? bin.pipeItemBridge(face) : null;
        }
        if (be instanceof MatterVoidBlockEntity mv) {
            return mv.allowsPipeInput(face, PipeMedium.ITEM, originCtx) && mv.allowsPipeInput(face, PipeMedium.ITEM, lastEdgeCtx)
                    ? mv.pipeItemBridge(face, originCtx) : null;
        }
        if (be instanceof ChargingPadBlockEntity pad) {
            return pad.allowsPipeAccess(face, originCtx) && pad.allowsPipeAccess(face, lastEdgeCtx)
                    && pad.worldPortMode(face).allows(MachinePortMode.ITEM_INPUT)
                    ? pad.pipeItemBridge(face, originCtx) : null;
        }
        if (be instanceof MachineBlockEntity machine) {
            if (!machine.allowsItemPipeAccess(face, originCtx.owner(), originCtx.mode())
                    || !machine.allowsItemPipeAccess(face, lastEdgeCtx.owner(), lastEdgeCtx.mode())
                    || !machine.allowsPort(face, MachinePortMode.ITEM_INPUT)) return null;
            return machine.sidedItems(face);
        }
        if (be instanceof MachinePortBlockEntity port) {
            var controller = port.controller(face);
            if (controller == null || !controller.automation() || !port.mode().allows(MachinePortMode.ITEM_INPUT)
                    || !originCtx.allowsEndpoint(level, controller.networkOwner(), controller.securityMode())
                    || !lastEdgeCtx.allowsEndpoint(level, controller.networkOwner(), controller.securityMode())) {
                return null;
            }
            return level.getCapability(Capabilities.Item.BLOCK, pos, face);
        }
        if (be instanceof dev.latrox.rematter.energy.EnergyCubeBlockEntity cube) {
            if (cube.locked()
                    || !originCtx.allowsEndpoint(level, cube.owner(), cube.securityMode())
                    || !lastEdgeCtx.allowsEndpoint(level, cube.owner(), cube.securityMode())) return null;
            return cube.sidedItems(face);
        }
        if (be != null && be.getClass().getPackageName().startsWith("dev.latrox.rematter.")) {
            return null;
        }
        if (originCtx.mode() != SecurityMode.PUBLIC || lastEdgeCtx.mode() != SecurityMode.PUBLIC
                || !isExternalWriteRegionSafe(level, pos)) return null;
        return level.getCapability(Capabilities.Item.BLOCK, pos, face);
    }
}
