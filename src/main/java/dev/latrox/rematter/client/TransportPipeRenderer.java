package dev.latrox.rematter.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.latrox.rematter.content.PipeMedium;
import dev.latrox.rematter.content.PipeTier;
import dev.latrox.rematter.content.TransportPipeBlock;
import dev.latrox.rematter.content.TransportPipeBlockEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.sprite.SpriteGetter;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.fluids.FluidStack;
import org.jspecify.annotations.Nullable;

/** Renders the live physical fluid stream inside Fluid Pipes and miniature gliding items inside transparent Item Pipes. */
public final class TransportPipeRenderer implements BlockEntityRenderer<TransportPipeBlockEntity, TransportPipeRenderState> {
    private static final String[] SPRITES = {"entity/effect_light"};
    private final SpriteGetter sprites;
    private final ItemModelResolver itemResolver;
    private @Nullable SpriteUv resolved;

    public TransportPipeRenderer(BlockEntityRendererProvider.Context context) {
        this.sprites = context.sprites();
        this.itemResolver = context.itemModelResolver();
    }

    @Override public TransportPipeRenderState createRenderState() { return new TransportPipeRenderState(); }
    @Override public int getViewDistance() { return 64; }

    /** Wave spacing (in blocks) between consecutive gliding items along a pipe path. */
    public static final float ITEM_WAVE_SPACING = 1.5F;

    public static float itemSpeed(PipeTier tier) {
        return switch (tier) {
            case BASIC -> 0.075F;
            case REINFORCED -> 0.115F;
            case RESONANT -> 0.165F;
            case PRIMAL -> 0.225F;
        };
    }

    /**
     * Computes the seamless local block coordinate (0..1) of a gliding item inside a pipe hop.
     * Returns {@code null} during the inter-item spacing gap when the wave sits inside an adjacent pipe,
     * guaranteeing continuous hand-off at exact block boundaries across straight runs, 90° corners, and vertical shafts.
     */
    public static float @Nullable [] computeFlowPosition(@Nullable Direction fromDir, @Nullable Direction toDir,
                                                         int hopIndex, double worldTimeTicks, float speedBlocksPerTick) {
        Direction inDir = fromDir != null ? fromDir : (toDir != null ? toDir.getOpposite() : null);
        Direction outDir = toDir != null ? toDir : (fromDir != null ? fromDir.getOpposite() : null);
        if (inDir == null && outDir == null) {
            return new float[]{0.5F, 0.5F, 0.5F};
        }
        double raw = worldTimeTicks * speedBlocksPerTick - hopIndex;
        double wrapped = raw - Math.floor(raw / ITEM_WAVE_SPACING) * ITEM_WAVE_SPACING;
        if (wrapped > 1.0) {
            return null;
        }
        float t = (float) wrapped;
        float x = 0.5F;
        float y = 0.5F;
        float z = 0.5F;
        if (t <= 0.5F) {
            float u = 1.0F - 2.0F * t;
            x += 0.5F * u * inDir.getStepX();
            y += 0.5F * u * inDir.getStepY();
            z += 0.5F * u * inDir.getStepZ();
        } else {
            float u = 2.0F * t - 1.0F;
            x += 0.5F * u * outDir.getStepX();
            y += 0.5F * u * outDir.getStepY();
            z += 0.5F * u * outDir.getStepZ();
        }
        return new float[]{x, y, z};
    }

    @Override
    public void extractRenderState(TransportPipeBlockEntity pipe, TransportPipeRenderState state, float partialTick,
                                   Vec3 cameraPosition, ModelFeatureRenderer.@Nullable CrumblingOverlay breakProgress) {
        BlockEntityRenderer.super.extractRenderState(pipe, state, partialTick, cameraPosition, breakProgress);
        state.active = false;
        state.hasItem = false;
        state.itemState.clear();
        if (pipe.medium() == PipeMedium.ITEM) {
            var itemRes = pipe.displayItem();
            if (itemRes.isEmpty()) return;
            double worldTime = (pipe.getLevel() != null ? pipe.getLevel().getGameTime() : 0L) + partialTick;
            float[] pos = computeFlowPosition(pipe.displayFlowFrom(), pipe.displayFlowTo(),
                    pipe.displayFlowHop(), worldTime, itemSpeed(pipe.tier()));
            if (pos == null) return;
            ItemStack stack = itemRes.toStack(1);
            if (stack.isEmpty()) return;
            itemResolver.updateForTopItem(state.itemState, stack, ItemDisplayContext.FIXED, pipe.getLevel(), null, 0);
            if (state.itemState.isEmpty()) return;
            state.itemX = pos[0];
            state.itemY = pos[1];
            state.itemZ = pos[2];
            state.itemSpin = (float) ((worldTime * 6.0) % 360.0);
            state.hasItem = true;
            return;
        }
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
        if (state.active) {
            collector.submitCustomGeometry(pose, RenderTypes.solidMovingBlock(), state);
        }
        if (state.hasItem && !state.itemState.isEmpty()) {
            var bounds = state.itemState.getModelBoundingBox();
            double sx = Math.max(0.001, bounds.getXsize());
            double sy = Math.max(0.001, bounds.getYsize());
            double sz = Math.max(0.001, bounds.getZsize());
            if (!Double.isFinite(sx) || !Double.isFinite(sy) || !Double.isFinite(sz)) return;
            float maxExtent = (float) Math.max(sx, Math.max(sy, sz));
            float scale = 0.175F / maxExtent; // fits cleanly inside the 3.2px borosilicate guide tube!
            pose.pushPose();
            pose.translate(state.itemX, state.itemY, state.itemZ);
            pose.mulPose(Axis.YP.rotationDegrees(state.itemSpin));
            pose.scale(scale, scale, scale);
            pose.translate(-(bounds.minX + bounds.maxX) * 0.5, -(bounds.minY + bounds.maxY) * 0.5, -(bounds.minZ + bounds.maxZ) * 0.5);
            state.itemState.submit(pose, collector, state.lightCoords, OverlayTexture.NO_OVERLAY, 0);
            pose.popPose();
        }
    }
}
