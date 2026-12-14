package dev.latrox.rematter.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.LightCoordsUtil;
import org.jspecify.annotations.Nullable;

/** Render state for a Storage Bin's front-face 3D item display, count, fill bar, and crisp Lock/Void icon badges. */
public final class StorageBinRenderState extends BlockEntityRenderState implements SubmitNodeCollector.CustomGeometryRenderer {
    public record Quad(float x0, float y0, float x1, float y1, int color) {}

    public Direction facing = Direction.NORTH;
    public boolean active;
    public boolean privateHidden;
    public boolean hasItem;
    public boolean lockedFilter;
    public boolean voidOverflow;
    public final ItemStackRenderState itemState = new ItemStackRenderState();
    public FormattedCharSequence countText = FormattedCharSequence.EMPTY;
    public int countWidth;
    public FormattedCharSequence privateText = FormattedCharSequence.EMPTY;
    public int privateWidth;
    public float fillFraction;
    public int accentColor = UiPalette.ACCENT;
    public @Nullable SpriteUv whiteSprite;
    public final List<Quad> quads = new ArrayList<>();

    @Override
    public void render(PoseStack.Pose pose, VertexConsumer buffer) {
        if (whiteSprite == null || quads.isEmpty()) return;
        float u0 = whiteSprite.u(0, 4);
        float v0 = whiteSprite.v(0, 4);
        float u1 = whiteSprite.u(0, 12);
        float v1 = whiteSprite.v(0, 12);
        for (var q : quads) {
            int a = (q.color >>> 24) & 255;
            if (a == 0) a = 255;
            int r = (q.color >>> 16) & 255;
            int g = (q.color >>> 8) & 255;
            int b = q.color & 255;
            buffer.addVertex(pose, q.x0, q.y0, 0.0F).setColor(r, g, b, a).setUv(u0, v1)
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightCoordsUtil.FULL_BRIGHT).setNormal(pose, 0.0F, 0.0F, 1.0F);
            buffer.addVertex(pose, q.x1, q.y0, 0.0F).setColor(r, g, b, a).setUv(u1, v1)
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightCoordsUtil.FULL_BRIGHT).setNormal(pose, 0.0F, 0.0F, 1.0F);
            buffer.addVertex(pose, q.x1, q.y1, 0.0F).setColor(r, g, b, a).setUv(u1, v0)
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightCoordsUtil.FULL_BRIGHT).setNormal(pose, 0.0F, 0.0F, 1.0F);
            buffer.addVertex(pose, q.x0, q.y1, 0.0F).setColor(r, g, b, a).setUv(u0, v0)
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightCoordsUtil.FULL_BRIGHT).setNormal(pose, 0.0F, 0.0F, 1.0F);
        }
    }
}
