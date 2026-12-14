package dev.latrox.rematter.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.latrox.rematter.client.anim.AnimClock;
import dev.latrox.rematter.client.anim.MachineMotions;
import dev.latrox.rematter.client.anim.WorkEnvelope;
import dev.latrox.rematter.content.FluidPumpBlock;
import dev.latrox.rematter.content.FluidPumpBlockEntity;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.resources.model.sprite.SpriteGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Draws the Fluid Pump's reciprocating crosshead piston collar and extendable vertical steel intake shaft. */
public final class FluidPumpRenderer implements BlockEntityRenderer<FluidPumpBlockEntity, FluidPumpRenderState> {
    private static final String[] SPRITES = {"entity/effect_light"};
    private final SpriteGetter sprites;
    private @Nullable SpriteUv resolved;

    public FluidPumpRenderer(BlockEntityRendererProvider.Context context) {
        this.sprites = context.sprites();
    }

    @Override public FluidPumpRenderState createRenderState() { return new FluidPumpRenderState(); }
    @Override public int getViewDistance() { return 96; }
    @Override public boolean shouldRenderOffScreen() { return true; }

    @Override
    public AABB getRenderBoundingBox(FluidPumpBlockEntity pump) {
        BlockPos pos = pump.getBlockPos();
        int depth = Math.max(1, pump.intakeDepth() + 1);
        return new AABB(pos.getX(), pos.getY() - depth, pos.getZ(), pos.getX() + 1.0, pos.getY() + 1.0, pos.getZ() + 1.0);
    }

    @Override
    public void extractRenderState(FluidPumpBlockEntity pump, FluidPumpRenderState state, float partialTick,
                                   Vec3 cameraPosition, ModelFeatureRenderer.@Nullable CrumblingOverlay breakProgress) {
        BlockEntityRenderer.super.extractRenderState(pump, state, partialTick, cameraPosition, breakProgress);
        if (resolved == null) resolved = SpriteUv.resolve(sprites, SPRITES);
        state.intakeDepth = Math.clamp(pump.intakeDepth(), 0, FluidPumpBlockEntity.MAX_INTAKE_DEPTH);
        var bs = pump.getBlockState();
        state.facing = bs.hasProperty(FluidPumpBlock.FACING) ? bs.getValue(FluidPumpBlock.FACING) : Direction.NORTH;
        double clock = AnimClock.now(partialTick);
        WorkEnvelope work = MachineMotions.sampleFluidPump(pump, clock);
        boolean blockActive = bs.hasProperty(FluidPumpBlock.ACTIVE) && bs.getValue(FluidPumpBlock.ACTIVE);
        state.active = blockActive || work.drive() > 0.001F;
        double period = Math.max(20.0, state.intakeDepth * 6.0);
        double pulseRaw = work.turns() / period;
        state.pulsePhase = (float) (pulseRaw - Math.floor(pulseRaw));
        double pistonRaw = work.turns() / 16.0 - MachineMotions.windPhaseOffset(pump.getBlockPos());
        state.pistonPhase = (float) (pistonRaw - Math.floor(pistonRaw));
        state.u0 = resolved.u(0, 0);
        state.v0 = resolved.v(0, 0);
        state.u1 = resolved.u(0, 16);
        state.v1 = resolved.v(0, 16);
    }

    @Override
    public void submit(FluidPumpRenderState state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
        collector.submitCustomGeometry(pose, RenderTypes.solidMovingBlock(), state);
    }
}
