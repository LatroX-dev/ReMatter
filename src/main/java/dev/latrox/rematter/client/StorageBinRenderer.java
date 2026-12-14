package dev.latrox.rematter.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.latrox.rematter.content.StorageBinBlock;
import dev.latrox.rematter.content.StorageBinBlockEntity;
import java.util.List;
import net.minecraft.client.gui.Font;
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
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Renders the stored 3D item icon, formatted count, fill bar, and crisp glowing Padlock (Lock) /
 * Disposal Can (Void Overflow) icon badges directly on the recessed front display of a Storage Bin.
 */
public final class StorageBinRenderer implements BlockEntityRenderer<StorageBinBlockEntity, StorageBinRenderState> {
    private static final String[] WHITE_SPRITE = {"entity/effect_light"};

    /** 10x10 padlock glyph matching UiIcon.LOCKED (top-to-bottom rows). */
    private static final String[] LOCK_GLYPH = {
            "..######..",
            ".##....##.",
            ".##....##.",
            ".##....##.",
            "##########",
            "##########",
            "####..####",
            "####..####",
            "##########",
            "##########"
    };

    /** 10x10 disposal-bin glyph matching UiIcon.VOID (top-to-bottom rows). */
    private static final String[] VOID_GLYPH = {
            "...####...",
            "##########",
            "##########",
            "..........",
            ".########.",
            ".#.#..#.#.",
            ".#.#..#.#.",
            ".#.#..#.#.",
            ".#.#..#.#.",
            "..######.."
    };

    private final ItemModelResolver itemResolver;
    private final Font font;
    private final SpriteGetter spriteGetter;
    private @Nullable SpriteUv whiteAtlas;

    public StorageBinRenderer(BlockEntityRendererProvider.Context context) {
        this.itemResolver = context.itemModelResolver();
        this.font = context.font();
        this.spriteGetter = context.sprites();
    }

    @Override public StorageBinRenderState createRenderState() { return new StorageBinRenderState(); }
    @Override public int getViewDistance() { return 48; }

    @Override
    public void extractRenderState(StorageBinBlockEntity bin, StorageBinRenderState state, float partialTick,
                                   Vec3 cameraPosition, ModelFeatureRenderer.@Nullable CrumblingOverlay breakProgress) {
        BlockEntityRenderer.super.extractRenderState(bin, state, partialTick, cameraPosition, breakProgress);
        if (whiteAtlas == null) whiteAtlas = SpriteUv.resolve(spriteGetter, WHITE_SPRITE);
        state.whiteSprite = whiteAtlas;
        state.quads.clear();
        state.active = false;
        state.hasItem = false;
        state.lockedFilter = false;
        state.voidOverflow = false;
        state.itemState.clear();
        state.countText = FormattedCharSequence.EMPTY;
        state.countWidth = 0;
        state.privateText = FormattedCharSequence.EMPTY;
        state.privateWidth = 0;

        var blockState = bin.getBlockState();
        state.facing = blockState.hasProperty(StorageBinBlock.FACING) ? blockState.getValue(StorageBinBlock.FACING) : Direction.NORTH;
        state.privateHidden = bin.clientPrivateHidden();
        state.accentColor = switch (bin.tier()) {
            case BASIC -> UiPalette.TIER_BASIC;
            case REINFORCED -> UiPalette.TIER_REINFORCED;
            case RESONANT -> UiPalette.TIER_RESONANT;
            case PRIMAL -> UiPalette.PRIMAL;
        };

        if (state.privateHidden) {
            String lockTxt = "LOCKED";
            state.privateText = Component.literal(lockTxt).getVisualOrderText();
            state.privateWidth = font.width(lockTxt);
            emitFramedBadge(state.quads, -0.105F, -0.025F, 0.21F, LOCK_GLYPH, UiPalette.AMBER,
                    UiPalette.mix(UiPalette.RECESS, UiPalette.AMBER, 0.45F), UiPalette.RECESS);
            state.active = true;
            return;
        }

        var itemRes = bin.storedItem();
        int count = bin.storedCount();
        state.lockedFilter = bin.lockedFilter();
        state.voidOverflow = bin.voidOverflow();
        if (itemRes.isEmpty() && !state.lockedFilter && !state.voidOverflow) return;

        if (!itemRes.isEmpty()) {
            ItemStack stack = itemRes.toStack(1);
            itemResolver.updateForTopItem(state.itemState, stack, ItemDisplayContext.GUI, bin.getLevel(), null, 0);
            state.hasItem = !state.itemState.isEmpty();
            String cntStr = Quantities.compact(count);
            state.countText = Component.literal(cntStr).getVisualOrderText();
            state.countWidth = font.width(cntStr);
        }

        state.fillFraction = Math.clamp(count / (float) Math.max(1, bin.capacity()), 0.0F, 1.0F);

        // Top-left Lock badge (crisp glowing Amber padlock, strictly disjoint from center item & bezel)
        if (state.lockedFilter) {
            emitFramedBadge(state.quads, -0.325F, 0.160F, 0.140F, LOCK_GLYPH, UiPalette.AMBER,
                    UiPalette.mix(UiPalette.RECESS, UiPalette.AMBER, 0.55F), UiPalette.RECESS);
        }
        // Top-right Void Overflow badge (crisp glowing Ember disposal can matching UiIcon.VOID)
        if (state.voidOverflow) {
            emitFramedBadge(state.quads, 0.185F, 0.160F, 0.140F, VOID_GLYPH, UiPalette.EMBER,
                    UiPalette.mix(UiPalette.RECESS, UiPalette.EMBER, 0.55F), UiPalette.RECESS);
        }
        // Sleek bottom fill bar across the display floor (strictly disjoint filled + track segments)
        if (state.hasItem) {
            float barX0 = -0.315F, barX1 = 0.315F, barY0 = -0.298F, barY1 = -0.278F;
            float fillEnd = barX0 + (barX1 - barX0) * state.fillFraction;
            int fillCol = (state.fillFraction >= 0.999F && state.voidOverflow) ? UiPalette.EMBER
                    : state.fillFraction >= 0.95F ? UiPalette.AMBER : state.accentColor;
            if (fillEnd > barX0 + 0.002F) {
                state.quads.add(new StorageBinRenderState.Quad(barX0, barY0, fillEnd, barY1, fillCol));
            }
            if (fillEnd < barX1 - 0.002F) {
                state.quads.add(new StorageBinRenderState.Quad(fillEnd, barY0, barX1, barY1, UiPalette.PANEL));
            }
        }
        state.active = true;
    }

    /**
     * Emits a 14x14 strictly disjoint pixel-art badge (1px border + 1px dark padding + 10x10 glyph)
     * with horizontal run-length merging so zero quads ever overlap (shader-safe, zero Z-fighting).
     */
    static void emitFramedBadge(List<StorageBinRenderState.Quad> out, float x0, float y0, float size,
                                String[] glyph, int fgColor, int borderColor, int bgColor) {
        final int grid = 14;
        float step = size / grid;
        for (int row = 0; row < grid; row++) {
            float qy1 = y0 + size - row * step;
            float qy0 = qy1 - step;
            int runStart = 0;
            int runColor = cellColor(row, 0, grid, glyph, fgColor, borderColor, bgColor);
            for (int col = 1; col <= grid; col++) {
                int c = col < grid ? cellColor(row, col, grid, glyph, fgColor, borderColor, bgColor) : 0;
                if (col == grid || c != runColor) {
                    out.add(new StorageBinRenderState.Quad(x0 + runStart * step, qy0, x0 + col * step, qy1, runColor));
                    runStart = col;
                    runColor = c;
                }
            }
        }
    }

    private static int cellColor(int row, int col, int grid, String[] glyph,
                                 int fgColor, int borderColor, int bgColor) {
        if (row == 0 || row == grid - 1 || col == 0 || col == grid - 1) return borderColor;
        int gr = row - 2;
        int gc = col - 2;
        if (gr >= 0 && gr < glyph.length && gc >= 0 && gc < glyph[gr].length() && glyph[gr].charAt(gc) == '#') {
            return fgColor;
        }
        return bgColor;
    }

    @Override
    public void submit(StorageBinRenderState state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
        if (!state.active) return;
        pose.pushPose();
        pose.translate(0.5F, 0.5F, 0.5F);
        float yaw = switch (state.facing) {
            case SOUTH -> 0.0F;
            case WEST -> -90.0F;
            case NORTH -> 180.0F;
            case EAST -> 90.0F;
            default -> 0.0F;
        };
        pose.mulPose(Axis.YP.rotationDegrees(yaw));
        pose.translate(0.0F, 0.0F, 0.452F);

        if (!state.quads.isEmpty()) {
            pose.pushPose();
            pose.translate(0.0F, 0.0F, 0.004F);
            collector.submitCustomGeometry(pose, RenderTypes.solidMovingBlock(), state);
            pose.popPose();
        }

        if (state.privateHidden) {
            if (state.privateWidth > 0) {
                pose.pushPose();
                pose.translate(0.0F, -0.115F, 0.006F);
                float pScale = 0.0115F;
                pose.scale(pScale, -pScale, pScale);
                collector.submitText(pose, -state.privateWidth / 2.0F, -4.0F, state.privateText,
                        false, Font.DisplayMode.NORMAL, LightCoordsUtil.FULL_BRIGHT, UiPalette.AMBER, 0, 0);
                pose.popPose();
            }
            pose.popPose();
            return;
        }

        if (state.hasItem && !state.itemState.isEmpty()) {
            var bounds = state.itemState.getModelBoundingBox();
            double sx = Math.max(0.001, bounds.getXsize());
            double sy = Math.max(0.001, bounds.getYsize());
            double sz = Math.max(0.001, bounds.getZsize());
            if (Double.isFinite(sx) && Double.isFinite(sy) && Double.isFinite(sz)) {
                // Scale strictly by visible 2D face dimensions (never shrink elongated 3D items like Matter Cells by Z depth).
                float scale = 0.36F / (float) Math.max(sx, sy);
                float zScale = Math.min(scale, 0.024F / (float) sz);
                pose.pushPose();
                pose.translate(0.0F, 0.025F, 0.018F);
                pose.scale(scale, scale, zScale);
                pose.translate(-(bounds.minX + bounds.maxX) * 0.5, -(bounds.minY + bounds.maxY) * 0.5, -(bounds.minZ + bounds.maxZ) * 0.5);
                state.itemState.submit(pose, collector, LightCoordsUtil.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, 0);
                pose.popPose();
            }
        }

        if (state.countWidth > 0) {
            pose.pushPose();
            pose.translate(0.0F, -0.215F, 0.006F);
            float tScale = 0.0125F;
            pose.scale(tScale, -tScale, tScale);
            collector.submitText(pose, -state.countWidth / 2.0F, -4.0F, state.countText,
                    false, Font.DisplayMode.NORMAL, LightCoordsUtil.FULL_BRIGHT, UiPalette.TEXT, 0, 0);
            pose.popPose();
        }

        pose.popPose();
    }
}
