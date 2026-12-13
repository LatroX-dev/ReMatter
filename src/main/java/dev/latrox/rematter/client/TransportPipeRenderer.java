package dev.latrox.rematter.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.latrox.rematter.content.PipeMedium;
import dev.latrox.rematter.content.TransportPipeBlock;
import dev.latrox.rematter.content.TransportPipeBlockEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.resources.model.sprite.SpriteGetter;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.fluids.FluidStack;
import org.jspecify.annotations.Nullable;

/** Renders the live physical fluid stream inside transparent clear-glass Fluid Pipes. */
public final class TransportPipeRenderer implements BlockEntityRenderer<TransportPipeBlockEntity, TransportPipeRenderState> {
    private static final String[] SPRITES = {"entity/effect_light"};
    private final SpriteGetter sprites;
    private @Nullable SpriteUv resolved;

    public TransportPipeRenderer(BlockEntityRendererProvider.Context context) {
        this.sprites = context.sprites();
    }

    @Override public TransportPipeRenderState createRenderState() { return new TransportPipeRenderState(); }
    @Override public int getViewDistance() { return 64; }

    @Override
    public void extractRenderState(TransportPipeBlockEntity pipe, TransportPipeRenderState state, float partialTick,
                                   Vec3 cameraPosition, ModelFeatureRenderer.@Nullable CrumblingOverlay breakProgress) {
        BlockEntityRenderer.super.extractRenderState(pipe, state, partialTick, cameraPosition, breakProgress);
        state.active = false;
        if (pipe.medium() != PipeMedium.FLUID) return;
        var fluidRes = pipe.displayFluid();
        if (fluidRes.isEmpty()) return;

        if (resolved == null) resolved = SpriteUv.resolve(sprites, SPRITES);
        state.u0 = resolved.u(0, 0);
        state.v0 = resolved.v(0, 0);
        state.u1 = resolved.u(0, 16);
        state.v1 = resolved.v(0, 16);

        Fluid fluid = fluidRes.getFluid();
        state.emissive = fluid.getFluidType().getLightLevel() > 0;
        Identifier fid = BuiltInRegistries.FLUID.getKey(fluid);
        state.color = fid != null ? PressurizedCanisterVisuals.fluidColor(fid) : UiPalette.FLUID_FALLBACK;
        try {
            var mc = Minecraft.getInstance();
            if (mc != null && mc.getModelManager() != null) {
                var model = mc.getModelManager().getFluidStateModelSet().get(fluid.defaultFluidState());
                if (model != null) {
                    var mat = model.stillMaterial();
                    if (mat != null && mat.sprite() != null) {
                        var sp = mat.sprite();
                        state.u0 = sp.getU0();
                        state.v0 = sp.getV0();
                        state.u1 = sp.getU1();
                        state.v1 = sp.getV1();
                        var tintSrc = model.fluidTintSource();
                        state.color = tintSrc != null
                                ? UiPalette.withAlpha(tintSrc.colorAsStack(new FluidStack(fluid, 1000)), 255)
                                : UiPalette.WHITE;
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // Keep safe fallback tint if atlas is unavailable.
        }

        BlockState blockState = pipe.getBlockState();
        if (blockState.getBlock() instanceof TransportPipeBlock) {
            state.north = TransportPipeBlock.isConnected(blockState, Direction.NORTH);
            state.south = TransportPipeBlock.isConnected(blockState, Direction.SOUTH);
            state.east = TransportPipeBlock.isConnected(blockState, Direction.EAST);
            state.west = TransportPipeBlock.isConnected(blockState, Direction.WEST);
            state.up = TransportPipeBlock.isConnected(blockState, Direction.UP);
            state.down = TransportPipeBlock.isConnected(blockState, Direction.DOWN);
            state.active = true;
        }
    }

    @Override
    public void submit(TransportPipeRenderState state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
        if (!state.active) return;
        collector.submitCustomGeometry(pose, RenderTypes.solidMovingBlock(), state);
    }
}
