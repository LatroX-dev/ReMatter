package dev.latrox.rematter.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.latrox.rematter.client.anim.AnimClock;
import dev.latrox.rematter.content.QuantumControllerBlockEntity;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.resources.model.sprite.SpriteGetter;
import net.minecraft.core.Direction;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** A single suspended crystal. Its idle movement does not represent an energy transfer. */
public final class QuantumCrystalRenderer implements BlockEntityRenderer<QuantumControllerBlockEntity, QuantumCrystalRenderer.State> {
    private static final int PERIOD = 120;
    private final SpriteGetter sprites;
    private @Nullable SpriteUv atlas;

    public QuantumCrystalRenderer(BlockEntityRendererProvider.Context context) {
        sprites = context.sprites();
    }

    @Override public State createRenderState() { return new State(); }

    @Override public void extractRenderState(QuantumControllerBlockEntity controller, State state, float partialTick,
            Vec3 cameraPosition, ModelFeatureRenderer.@Nullable CrumblingOverlay breaking) {
        BlockEntityRenderer.super.extractRenderState(controller, state, partialTick, cameraPosition, breaking);
        if (atlas == null) atlas = SpriteUv.resolve(sprites, "quantum_gem_10x10");
        state.sprite = atlas;
        state.facing = controller.getBlockState().getValue(BlockStateProperties.HORIZONTAL_FACING);
        double t = AnimClock.now(partialTick) % PERIOD;
        state.turn = (float) (t / PERIOD);
        state.lift = .5F * (float) Math.sin(2 * Math.PI * state.turn);
    }

    @Override public void submit(State s, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
        pose.pushPose();
        pose.translate(.5F, .5F + s.lift / 16F, .5F);
        pose.mulPose(Axis.YP.rotationDegrees(-s.facing.toYRot()));
        pose.mulPose(Axis.YP.rotationDegrees(360F * s.turn));
        pose.mulPose(Axis.ZP.rotationDegrees(45F));
        collector.submitCustomGeometry(pose, RenderTypes.solidMovingBlock(), s);
        pose.popPose();
    }

    public static final class State extends BlockEntityRenderState implements SubmitNodeCollector.CustomGeometryRenderer {
        // At any yaw the horizontal reach is at most 2.25 sqrt(3) = 3.898 model pixels.
        // Tilt and hover together reach 2.25 sqrt(2) + 0.5 = 3.682 vertically. Both fit the 4 px clearance.
        private static final float H = 2.25F;
        private static final int FACE = UiPalette.WHITE;
        private static final int EDGE = UiPalette.multiply(FACE, .84F);
        private static final int BASE = UiPalette.multiply(FACE, .72F);
        private static final int LIGHT = LightCoordsUtil.FULL_BRIGHT;
        private @Nullable SpriteUv sprite;
        private Direction facing = Direction.SOUTH;
        private float turn, lift;

        @Override public void render(PoseStack.Pose pose, VertexConsumer buffer) {
            if (sprite == null) return;
            // The item and the rotating crystal share a 10 x 10 region of the same sprite.
            float u = sprite.u(0, 0), v = sprite.v(0, 0), U = sprite.u(0, 10), V = sprite.v(0, 10);
            BlockQuads.south(pose, buffer, -H, -H, H, H, H, u, v, U, V, FACE, LIGHT);
            BlockQuads.north(pose, buffer, -H, -H, H, H, -H, u, v, U, V, FACE, LIGHT);
            BlockQuads.east(pose, buffer, H, -H, -H, H, H, u, v, U, V, EDGE, LIGHT);
            BlockQuads.west(pose, buffer, -H, -H, -H, H, H, u, v, U, V, BASE, LIGHT);
            BlockQuads.up(pose, buffer, -H, -H, H, H, H, u, v, U, V, FACE, LIGHT);
            BlockQuads.down(pose, buffer, -H, -H, H, H, -H, u, v, U, V, BASE, LIGHT);
        }
    }
}
