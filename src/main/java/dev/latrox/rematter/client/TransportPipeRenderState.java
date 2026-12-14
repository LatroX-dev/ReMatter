package dev.latrox.rematter.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.util.LightCoordsUtil;

/** Render state for live fluid flowing inside clear-glass Fluid Pipes and items gliding inside transparent Item Pipes. */
public final class TransportPipeRenderState extends BlockEntityRenderState implements SubmitNodeCollector.CustomGeometryRenderer {
    public boolean active;
    public int color = UiPalette.FLUID_FALLBACK;
    public boolean emissive;
    public float u0, v0, u1, v1;
    public boolean north, south, east, west, up, down;
    public boolean hasItem;
    public final ItemStackRenderState itemState = new ItemStackRenderState();
    public float itemX = 0.5F;
    public float itemY = 0.5F;
    public float itemZ = 0.5F;
    public float itemSpin;

    @Override
    public void render(PoseStack.Pose pose, VertexConsumer buffer) {
        if (!active || u1 <= u0 || v1 <= v0) return;
        int light = emissive ? LightCoordsUtil.FULL_BRIGHT : this.lightCoords;
        float min = 6.6F;
        float max = 9.4F;
        float uSpan = (u1 - u0) * 0.25F;
        float vSpan = (v1 - v0) * 0.25F;
        float cu1 = u0 + uSpan;
        float cv1 = v0 + vSpan;

        // Center fluid core
        drawBox(pose, buffer, min, min, min, max, max, max, u0, v0, cu1, cv1, color, light,
                !north, !south, !west, !east, !up, !down);

        // Connected fluid arms
        float armU1 = u0 + (u1 - u0) * 0.45F;
        if (north) drawBox(pose, buffer, min, min, 0.0F, max, max, min, u0, v0, armU1, cv1, color, light, false, false, true, true, true, true);
        if (south) drawBox(pose, buffer, min, min, max, max, max, 16.0F, u0, v0, armU1, cv1, color, light, false, false, true, true, true, true);
        if (west) drawBox(pose, buffer, 0.0F, min, min, min, max, max, u0, v0, armU1, cv1, color, light, true, true, false, false, true, true);
        if (east) drawBox(pose, buffer, max, min, min, 16.0F, max, max, u0, v0, armU1, cv1, color, light, true, true, false, false, true, true);
        if (down) drawBox(pose, buffer, min, 0.0F, min, max, min, max, u0, v0, cu1, v0 + (v1 - v0) * 0.45F, color, light, true, true, true, true, false, false);
        if (up) drawBox(pose, buffer, min, max, min, max, 16.0F, max, u0, v0, cu1, v0 + (v1 - v0) * 0.45F, color, light, true, true, true, true, false, false);
    }

    private static void drawBox(PoseStack.Pose pose, VertexConsumer buffer,
                                float x0, float y0, float z0, float x1, float y1, float z1,
                                float u0, float v0, float u1, float v1, int color, int light,
                                boolean fn, boolean fs, boolean fw, boolean fe, boolean fu, boolean fd) {
        if (fn) BlockQuads.north(pose, buffer, x0, y0, x1, y1, z0, u0, v0, u1, v1, color, light);
        if (fs) BlockQuads.south(pose, buffer, x0, y0, x1, y1, z1, u0, v0, u1, v1, color, light);
        if (fw) BlockQuads.west(pose, buffer, x0, y0, z0, y1, z1, u0, v0, u1, v1, color, light);
        if (fe) BlockQuads.east(pose, buffer, x1, y0, z0, y1, z1, u0, v0, u1, v1, color, light);
        if (fu) BlockQuads.up(pose, buffer, x0, z0, x1, z1, y1, u0, v0, u1, v1, color, light);
        if (fd) BlockQuads.down(pose, buffer, x0, z0, x1, z1, y0, u0, v0, u1, v1, color, light);
    }
}
