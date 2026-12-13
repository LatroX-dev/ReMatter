package dev.latrox.rematter.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.AlertLevel;
import dev.latrox.rematter.content.MatterMonitorOptions;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.util.LightCoordsUtil;
import org.jspecify.annotations.Nullable;

/**
 * Render state snapshot for the wall-mounted Matter Monitor telemetry display.
 * Emits flat emissive disjoint quads & smooth Ore-Gen chart trapezoids directly onto the glass plane via {@link #render}.
 */
public final class MatterMonitorRenderState extends BlockEntityRenderState implements SubmitNodeCollector.CustomGeometryRenderer {
    /** General vertical-sided trapezoid (or axis-aligned rectangle via 5-arg ctor) on the glass plane z = 0. */
    public record Quad(float x0, float y0b, float y0t, float x1, float y1b, float y1t, int color) {
        public Quad(float x0, float y0, float x1, float y1, int color) {
            this(x0, y0, y1, x1, y0, y1, color);
        }
    }

    public record CachedText(net.minecraft.util.FormattedCharSequence visual, int width) {
        public static final CachedText EMPTY = new CachedText(net.minecraft.util.FormattedCharSequence.EMPTY, 0);
        public boolean isEmpty() { return width <= 0; }
    }

    public record PreparedRow(CachedText label, CachedText detail, CachedText rightText, int pct, int color) {}

    public enum LayoutKind { STANDARD, MULTI_OVERVIEW, MULTI_ROWS }

    public record PreparedLayout(
            LayoutKind kind,
            CachedText title,
            CachedText line1, int col1,
            CachedText line2, int col2,
            CachedText line3, int col3,
            CachedText line4, int col4,
            boolean showBar,
            int bar1Pct, int bar1Color,
            int bar2Pct, int bar2Color,
            int bar3Pct, int bar3Color,
            List<PreparedRow> rows,
            byte[] history,
            int chartColor,
            MatterMonitorOptions options,
            AlertLevel activeAlert) {}

    public Direction facing = Direction.NORTH;
    public int wallWidth = 1;
    public int wallHeight = 1;
    public boolean isMaster = true;
    public @Nullable PreparedLayout prepared;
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
            // Counter-clockwise when viewed from +Z (front of screen); normal points (0, 0, +1).
            buffer.addVertex(pose, q.x0, q.y0b, 0.0F).setColor(r, g, b, a).setUv(u0, v1)
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightCoordsUtil.FULL_BRIGHT).setNormal(pose, 0.0F, 0.0F, 1.0F);
            buffer.addVertex(pose, q.x1, q.y1b, 0.0F).setColor(r, g, b, a).setUv(u1, v1)
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightCoordsUtil.FULL_BRIGHT).setNormal(pose, 0.0F, 0.0F, 1.0F);
            buffer.addVertex(pose, q.x1, q.y1t, 0.0F).setColor(r, g, b, a).setUv(u1, v0)
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightCoordsUtil.FULL_BRIGHT).setNormal(pose, 0.0F, 0.0F, 1.0F);
            buffer.addVertex(pose, q.x0, q.y0t, 0.0F).setColor(r, g, b, a).setUv(u0, v0)
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightCoordsUtil.FULL_BRIGHT).setNormal(pose, 0.0F, 0.0F, 1.0F);
        }
    }
}
