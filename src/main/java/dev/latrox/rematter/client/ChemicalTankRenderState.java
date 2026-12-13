package dev.latrox.rematter.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.util.LightCoordsUtil;

/** Render state for the live fluid/gas column inside a Pressurized Tank. */
public final class ChemicalTankRenderState extends BlockEntityRenderState implements SubmitNodeCollector.CustomGeometryRenderer {
    public float fillFraction;
    public int color = UiPalette.ACCENT;
    public boolean gas;
    public boolean emissive = true;
    public float u0, v0, u1, v1;

    @Override
    public void render(PoseStack.Pose pose, VertexConsumer buffer) {
        if (fillFraction <= 0.0F || u1 <= u0 || v1 <= v0) return;
        float y0 = 2.5F;
        float maxH = 11.0F;
        float h = Math.max(0.5F, maxH * Math.clamp(fillFraction, 0.0F, 1.0F));
        float y1 = y0 + h;
        float minXZ = 2.1F;
        float maxXZ = 13.9F;
        int light = emissive ? LightCoordsUtil.FULL_BRIGHT : this.lightCoords;
        float vTop = v0 + (v1 - v0) * Math.clamp(h / 16.0F, 0.05F, 1.0F);
        BlockQuads.north(pose, buffer, minXZ, y0, maxXZ, y1, minXZ, u0, v0, u1, vTop, color, light);
        BlockQuads.south(pose, buffer, minXZ, y0, maxXZ, y1, maxXZ, u0, v0, u1, vTop, color, light);
        BlockQuads.west(pose, buffer, minXZ, y0, minXZ, y1, maxXZ, u0, v0, u1, vTop, color, light);
        BlockQuads.east(pose, buffer, maxXZ, y0, minXZ, y1, maxXZ, u0, v0, u1, vTop, color, light);
        BlockQuads.up(pose, buffer, minXZ, minXZ, maxXZ, maxXZ, y1, u0, v0, u1, v1, color, light);
        BlockQuads.down(pose, buffer, minXZ, minXZ, maxXZ, maxXZ, y0, u0, v0, u1, v1, color, light);
    }
}
