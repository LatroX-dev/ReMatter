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
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import org.jspecify.annotations.Nullable;

/** Resolves live fluid endpoints and maps transfer contents to filters and visuals. */
final class FluidPipeTransfers extends ResourcePipeTransfers<FluidResource> {
    static final FluidPipeTransfers INSTANCE = new FluidPipeTransfers();

    private FluidPipeTransfers() {
        super(PipeMedium.FLUID, FluidResource.EMPTY);
    }

    @Override Identifier id(FluidResource resource) {
        return BuiltInRegistries.FLUID.getKey(resource.getFluid());
    }

    @Override void show(Target route, FluidResource resource) {
        route.showFluid(resource);
    }

    @Override @Nullable ResourceHandler<FluidResource> resolveSource(
            ServerLevel level, BlockPos pos, Direction face, AccessContext originCtx) {
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof TransportPipeBlock || state.getBlock() instanceof PipeValveBlock) return null;
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof FluidPumpBlockEntity pump) {
            return pump.allowsFluidPipeOutput(face, originCtx) ? pump.pipeFluidBridge(face, originCtx) : null;
        }
        if (be instanceof ChemicalTankBlockEntity tank) {
            return tank.allowsFluidOutput(face, originCtx) ? tank.internalFluidBridge() : null;
        }
        if (be instanceof MachineBlockEntity machine) {
            if (!machine.allowsFluidPipeAccess(face, originCtx.owner(), originCtx.mode())
                    || !machine.allowsPort(face, MachinePortMode.FLUID_OUTPUT)) return null;
            return level.getCapability(Capabilities.Fluid.BLOCK, pos, face);
        }
        if (be instanceof MachinePortBlockEntity port) {
            var controller = port.controller(face);
            if (controller == null || !controller.automation() || !port.mode().allows(MachinePortMode.FLUID_OUTPUT)
                    || !originCtx.allowsEndpoint(level, controller.networkOwner(), controller.securityMode())) {
                return null;
            }
            return level.getCapability(Capabilities.Fluid.BLOCK, pos, face);
        }
        if (originCtx.mode() != SecurityMode.PUBLIC || !isExternalWriteRegionSafe(level, pos)) return null;
        return level.getCapability(Capabilities.Fluid.BLOCK, pos, face);
    }

    @Override @Nullable ResourceHandler<FluidResource> resolveSink(
            ServerLevel level, BlockPos pos, Direction face, AccessContext originCtx, AccessContext lastEdgeCtx) {
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof TransportPipeBlock || state.getBlock() instanceof PipeValveBlock) return null;
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof MatterVoidBlockEntity mv) {
            return mv.allowsPipeInput(face, PipeMedium.FLUID, originCtx) && mv.allowsPipeInput(face, PipeMedium.FLUID, lastEdgeCtx)
                    ? mv.pipeFluidBridge(face, originCtx) : null;
        }
        if (be instanceof ChemicalTankBlockEntity tank) {
            return tank.allowsFluidInput(face, originCtx) && tank.allowsFluidInput(face, lastEdgeCtx)
                    ? tank.internalFluidBridge() : null;
        }
        if (be instanceof MachineBlockEntity machine) {
            if (!machine.allowsFluidPipeAccess(face, originCtx.owner(), originCtx.mode())
                    || !machine.allowsFluidPipeAccess(face, lastEdgeCtx.owner(), lastEdgeCtx.mode())
                    || !machine.allowsPort(face, MachinePortMode.FLUID_INPUT)) return null;
            return level.getCapability(Capabilities.Fluid.BLOCK, pos, face);
        }
        if (be instanceof MachinePortBlockEntity port) {
            var controller = port.controller(face);
            if (controller == null || !controller.automation() || !port.mode().allows(MachinePortMode.FLUID_INPUT)
                    || !originCtx.allowsEndpoint(level, controller.networkOwner(), controller.securityMode())
                    || !lastEdgeCtx.allowsEndpoint(level, controller.networkOwner(), controller.securityMode())) {
                return null;
            }
            return level.getCapability(Capabilities.Fluid.BLOCK, pos, face);
        }
        if (be != null && be.getClass().getPackageName().startsWith("dev.latrox.rematter.")) {
            return null;
        }
        if (originCtx.mode() != SecurityMode.PUBLIC || lastEdgeCtx.mode() != SecurityMode.PUBLIC
                || !isExternalWriteRegionSafe(level, pos)) return null;
        return level.getCapability(Capabilities.Fluid.BLOCK, pos, face);
    }
}
