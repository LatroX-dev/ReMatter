package dev.latrox.rematter.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.content.ChemicalTankBlockEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.resources.model.sprite.SpriteGetter;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import org.jspecify.annotations.Nullable;

/**
 * Draws the live fluid, ReMatter chemical, or Mekanism chemical column inside a Pressurized Tank.
 * Real physical fluids use their authentic Minecraft/modded still sprite, tint, and luminosity (e.g. glowing Lava).
 */
public final class ChemicalTankRenderer implements BlockEntityRenderer<ChemicalTankBlockEntity, ChemicalTankRenderState> {
    private static final String[] SPRITES = {"entity/effect_light"};
    private final SpriteGetter sprites;
    private @Nullable SpriteUv resolved;

    public ChemicalTankRenderer(BlockEntityRendererProvider.Context context) {
        this.sprites = context.sprites();
    }

    @Override public ChemicalTankRenderState createRenderState() { return new ChemicalTankRenderState(); }
    @Override public int getViewDistance() { return 64; }

    @Override
    public void extractRenderState(ChemicalTankBlockEntity tank, ChemicalTankRenderState state, float partialTick,
                                   Vec3 cameraPosition, ModelFeatureRenderer.@Nullable CrumblingOverlay breakProgress) {
        BlockEntityRenderer.super.extractRenderState(tank, state, partialTick, cameraPosition, breakProgress);
        if (resolved == null) resolved = SpriteUv.resolve(sprites, SPRITES);

        long amount = tank.storedAmount();
        long cap = Math.max(1L, tank.capacity());
        state.fillFraction = 0.0F;
        state.emissive = true;
        state.gas = false;
        state.u0 = resolved.u(0, 0);
        state.v0 = resolved.v(0, 0);
        state.u1 = resolved.u(0, 16);
        state.v1 = resolved.v(0, 16);

        if (amount <= 0L) return;

        var fluidRes = tank.storedFluid();
        if (!fluidRes.isEmpty()) {
            state.fillFraction = Math.max(Float.MIN_NORMAL, (float) amount / (float) cap);
            applyFluidVisuals(fluidRes, state);
            return;
        }
        var key = tank.storedSubstance();
        if (key != null) {
            state.fillFraction = Math.max(Float.MIN_NORMAL, (float) amount / (float) cap);
            state.gas = key.phase() == Phase.GAS;
            // ReMatter Matter uses its luminous chemical tint so players can always visually
            // distinguish ReMatter Matter from physical Minecraft fluids (e.g. Water/Lava) in-world.
            state.color = SubstanceIcon.canisterColor(key);
            return;
        }
        Identifier extChem = tank.storedExternalChemical();
        if (extChem != null) {
            state.fillFraction = Math.max(Float.MIN_NORMAL, (float) amount / (float) cap);
            state.gas = true;
            state.color = PressurizedCanisterVisuals.fluidColor(extChem);
        }
    }

    static void applyFluidVisuals(FluidResource fluidRes, ChemicalTankRenderState state) {
        Fluid fluid = fluidRes.getFluid();
        FluidStack stack = fluidRes.toStack(1000);
        state.emissive = fluid.getFluidType().getLightLevel(stack) > 0;
        Identifier fid = BuiltInRegistries.FLUID.getKey(fluid);
        int fallbackColor = fid != null ? PressurizedCanisterVisuals.fluidColor(fid) : UiPalette.FLUID_FALLBACK;
        state.color = fallbackColor;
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
                                ? UiPalette.withAlpha(tintSrc.colorAsStack(stack), 255)
                                : UiPalette.WHITE;
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // Keep safe tinted fallback if atlas is unavailable.
        }
    }

    /** Draws a real still fluid sprite tinted for GUI slots/pickers, falling back to a crisp swatch if unavailable. */
    public static void drawFluidSprite(net.minecraft.client.gui.GuiGraphicsExtractor g, int x, int y, int size, FluidResource fluidRes) {
        if (fluidRes == null || fluidRes.isEmpty()) return;
        Fluid fluid = fluidRes.getFluid();
        FluidStack stack = fluidRes.toStack(1000);
        try {
            var mc = Minecraft.getInstance();
            if (mc != null && mc.getModelManager() != null) {
                var model = mc.getModelManager().getFluidStateModelSet().get(fluid.defaultFluidState());
                if (model != null && model.stillMaterial() != null && model.stillMaterial().sprite() != null) {
                    var sprite = model.stillMaterial().sprite();
                    int tint = model.fluidTintSource() != null
                            ? UiPalette.withAlpha(model.fluidTintSource().colorAsStack(stack), 255)
                            : UiPalette.WHITE;
                    g.blitSprite(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED, sprite, x, y, size, size, tint);
                    return;
                }
            }
        } catch (RuntimeException ignored) {
            // Fall through to tinted swatch fallback.
        }
        g.fill(x, y, x + size, y + size, fluidTint(fluidRes));
    }

    /** Resolves component-aware tint colour for GUI swatches and tooltips. */
    public static int fluidTint(FluidResource fluidRes) {
        if (fluidRes == null || fluidRes.isEmpty()) return UiPalette.FLUID_FALLBACK;
        Fluid fluid = fluidRes.getFluid();
        Identifier fid = BuiltInRegistries.FLUID.getKey(fluid);
        int fallbackColor = fid != null ? PressurizedCanisterVisuals.fluidColor(fid) : UiPalette.FLUID_FALLBACK;
        try {
            var mc = Minecraft.getInstance();
            if (mc != null && mc.getModelManager() != null) {
                var model = mc.getModelManager().getFluidStateModelSet().get(fluid.defaultFluidState());
                if (model != null && model.fluidTintSource() != null) {
                    return UiPalette.withAlpha(model.fluidTintSource().colorAsStack(fluidRes.toStack(1000)), 255);
                }
            }
        } catch (RuntimeException ignored) {
            // Fall back to static fluid tint when atlas/model manager is unavailable.
        }
        return fallbackColor;
    }

    @Override
    public void submit(ChemicalTankRenderState state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
        if (state.fillFraction <= 0.0F) return;
        collector.submitCustomGeometry(pose, RenderTypes.solidMovingBlock(), state);
    }
}
