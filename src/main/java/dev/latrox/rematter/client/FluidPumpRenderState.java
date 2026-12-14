package dev.latrox.rematter.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.core.Direction;
import net.minecraft.util.LightCoordsUtil;

/** Render state for the Fluid Pump's reciprocating crosshead piston collar and extendable vertical intake shaft. */
public final class FluidPumpRenderState extends BlockEntityRenderState implements SubmitNodeCollector.CustomGeometryRenderer {
    public Direction facing = Direction.NORTH;
    public int intakeDepth;
    public boolean active;
    public float pulsePhase;
    public float pistonPhase;
    public float u0, v0, u1, v1;

    @Override
    public void render(PoseStack.Pose pose, VertexConsumer buffer) {
        emitGeometry(pose, buffer, facing, intakeDepth, active, pulsePhase, pistonPhase, u0, v0, u1, v1, this.lightCoords);
    }

    /** Pure geometry emission shared by the BER and headless JUnit tests (zero BlockEntityRenderState bootstrap dependency). */
    public static void emitGeometry(PoseStack.Pose pose, VertexConsumer buffer,
                                    Direction facing, int intakeDepth, boolean active,
                                    float pulsePhase, float pistonPhase,
                                    float u0, float v0, float u1, float v1, int lightCoords) {
        if (u1 <= u0 || v1 <= v0) return;
        // 1. Live reciprocating steel & copper hydraulic crosshead yoke sliding along the exposed piston rod (y=11.25..13.50)
        float stroke = active ? (0.5F - 0.5F * (float) Math.cos(pistonPhase * Math.PI * 2.0)) : 0.0F;
        float yokeY = 11.25F + stroke * 1.50F;
        drawRotatedBox(pose, buffer, facing, 6.25F, 9.75F, yokeY, yokeY + 1.0F, 4.75F, 8.25F,
                u0, v0, u1, v1, UiPalette.SLOT_EDGE, lightCoords);
        drawRotatedBox(pose, buffer, facing, 6.0F, 10.0F, yokeY + 0.25F, yokeY + 0.75F, 4.5F, 8.5F,
                u0, v0, u1, v1, UiPalette.CONTACT, lightCoords);

        if (intakeDepth <= 0) return;
        float bottomY = -16.0F * intakeDepth - 2.0F;
        // 2. Main 4x4 steel intake well pipe extending straight down into the liquid surface
        drawBox(pose, buffer, 6.0F, 10.0F, bottomY, 0.0F, 6.0F, 10.0F, u0, v0, u1, v1, UiPalette.BORDER, lightCoords);
        // Segmented copper/steel pipe coupling collars every block + intake strainer bell at the bottom tip
        for (int i = 1; i <= intakeDepth; i++) {
            float cy = -16.0F * i;
            drawBox(pose, buffer, 5.5F, 10.5F, cy - 1.0F, cy + 1.0F, 5.5F, 10.5F, u0, v0, u1, v1, UiPalette.CONTACT, lightCoords);
        }
        drawBox(pose, buffer, 5.0F, 11.0F, bottomY - 1.5F, bottomY + 1.5F, 5.0F, 11.0F, u0, v0, u1, v1, UiPalette.SLOT_EDGE, lightCoords);
        // Subtle upward-traveling Mint hydraulic flow pulse along the shaft while pumping
        if (active) {
            float span = -bottomY;
            float py = bottomY + pulsePhase * span;
            float p0 = Math.max(bottomY, py - 2.0F);
            float p1 = Math.min(0.0F, py + 2.0F);
            if (p1 > p0) {
                drawBox(pose, buffer, 5.75F, 10.25F, p0, p1, 5.75F, 10.25F, u0, v0, u1, v1, UiPalette.MINT, LightCoordsUtil.FULL_BRIGHT);
            }
        }
    }

    /** Rotates a NORTH-facing model-pixel box around (8, 8) to match the Fluid Pump's horizontal FACING. */
    private static void drawRotatedBox(PoseStack.Pose pose, VertexConsumer buffer, Direction facing,
                                       float x0, float x1, float y0, float y1, float z0, float z1,
                                       float u0, float v0, float u1, float v1, int color, int light) {
        switch (facing) {
            case EAST -> drawBox(pose, buffer, 16.0F - z1, 16.0F - z0, y0, y1, x0, x1, u0, v0, u1, v1, color, light);
            case SOUTH -> drawBox(pose, buffer, 16.0F - x1, 16.0F - x0, y0, y1, 16.0F - z1, 16.0F - z0, u0, v0, u1, v1, color, light);
            case WEST -> drawBox(pose, buffer, z0, z1, y0, y1, 16.0F - x1, 16.0F - x0, u0, v0, u1, v1, color, light);
            default -> drawBox(pose, buffer, x0, x1, y0, y1, z0, z1, u0, v0, u1, v1, color, light);
        }
    }

    private static void drawBox(PoseStack.Pose pose, VertexConsumer buffer,
                                float x0, float x1, float y0, float y1, float z0, float z1,
                                float u0, float v0, float u1, float v1, int color, int light) {
        BlockQuads.north(pose, buffer, x0, y0, x1, y1, z0, u0, v0, u1, v1, color, light);
        BlockQuads.south(pose, buffer, x0, y0, x1, y1, z1, u0, v0, u1, v1, color, light);
        BlockQuads.west(pose, buffer, x0, y0, z0, y1, z1, u0, v0, u1, v1, color, light);
        BlockQuads.east(pose, buffer, x1, y0, z0, y1, z1, u0, v0, u1, v1, color, light);
        BlockQuads.up(pose, buffer, x0, z0, x1, z1, y1, u0, v0, u1, v1, color, light);
        BlockQuads.down(pose, buffer, x0, z0, x1, z1, y0, u0, v0, u1, v1, color, light);
    }
}
