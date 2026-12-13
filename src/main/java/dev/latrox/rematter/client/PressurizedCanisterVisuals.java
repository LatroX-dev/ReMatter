package dev.latrox.rematter.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import dev.latrox.rematter.content.PressurizedCanisterData;
import dev.latrox.rematter.content.PressurizedCanisterItem;
import java.awt.Color;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.item.ItemTintSource;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.item.properties.select.SelectItemModelProperty;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterColorHandlersEvent;
import net.neoforged.neoforge.client.event.RegisterSelectItemModelPropertyEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import org.jspecify.annotations.Nullable;

/**
 * Live fill-level model property (empty, 1..4, locked) and dynamic content ItemTintSource
 * for the Pressurized Canister. Chemical liquids/gases inherit their ReMatter SubstanceIcon hue,
 * while physical fluids resolve their real Minecraft / modded fluid tint or still-sprite colour.
 */
@EventBusSubscriber(modid = "rematter", value = Dist.CLIENT)
public final class PressurizedCanisterVisuals {
    private static final Map<Identifier, Integer> FLUID_COLOR_CACHE = new ConcurrentHashMap<>();
    private static volatile @Nullable Object cachedFluidModelSet;

    private PressurizedCanisterVisuals() {}

    static void clearCache() {
        FLUID_COLOR_CACHE.clear();
        cachedFluidModelSet = null;
    }

    @SubscribeEvent
    public static void registerSelectProperty(RegisterSelectItemModelPropertyEvent event) {
        event.register(Identifier.fromNamespaceAndPath("rematter", "pressurized_canister_state"), StateProperty.TYPE);
    }

    @SubscribeEvent
    public static void registerTintSource(RegisterColorHandlersEvent.ItemTintSources event) {
        event.register(Identifier.fromNamespaceAndPath("rematter", "pressurized_canister_content"), ContentTint.MAP_CODEC);
    }

    public static String stateFor(PressurizedCanisterData.State state, int capacity) {
        return switch (state) {
            case PressurizedCanisterData.State.Empty ignored -> "empty";
            case PressurizedCanisterData.State.Locked ignored -> "locked";
            case PressurizedCanisterData.State.Matter matter -> levelName(matter.amount(), capacity);
            case PressurizedCanisterData.State.Fluid fluid -> levelName(fluid.amount(), capacity);
        };
    }

    static String levelName(int amount, int capacity) {
        if (amount <= 0 || capacity <= 0) return "empty";
        long pct = ((long) amount * 100L + capacity - 1L) / capacity;
        if (pct <= 25L) return "1";
        if (pct <= 50L) return "2";
        if (pct <= 75L) return "3";
        return "4";
    }

    static int fluidColor(Identifier fluidId) {
        if (fluidId == null) return UiPalette.FLUID_FALLBACK;
        int curated = curatedFluidColor(fluidId);
        if (curated != 0) return curated;
        var mc = Minecraft.getInstance();
        Object modelSet = mc != null && mc.getModelManager() != null ? mc.getModelManager().getFluidStateModelSet() : null;
        if (modelSet != cachedFluidModelSet) {
            FLUID_COLOR_CACHE.clear();
            cachedFluidModelSet = modelSet;
        }
        return FLUID_COLOR_CACHE.computeIfAbsent(fluidId, PressurizedCanisterVisuals::resolveLiveFluidColor);
    }

    static int curatedFluidColor(Identifier fluidId) {
        if (fluidId.getNamespace().equals("minecraft")) {
            return switch (fluidId.getPath()) {
                case "water", "flowing_water" -> UiPalette.FLUID_WATER;
                case "lava", "flowing_lava" -> UiPalette.FLUID_LAVA;
                case "milk" -> UiPalette.FLUID_MILK;
                default -> 0;
            };
        }
        if (fluidId.getPath().equals("milk")) {
            return UiPalette.FLUID_MILK;
        }
        return 0;
    }

    private static int resolveLiveFluidColor(Identifier fluidId) {
        Fluid fluid = BuiltInRegistries.FLUID.getOptional(fluidId).orElse(Fluids.EMPTY);
        if (fluid == Fluids.EMPTY) {
            return deterministicFluidHue(fluidId);
        }
        int tint = UiPalette.WHITE;
        int spriteAvg = 0;
        try {
            var mc = Minecraft.getInstance();
            if (mc != null && mc.getModelManager() != null) {
                var model = mc.getModelManager().getFluidStateModelSet().get(fluid.defaultFluidState());
                if (model != null) {
                    var fluidTint = model.fluidTintSource();
                    if (fluidTint != null) {
                        tint = UiPalette.withAlpha(fluidTint.colorAsStack(new FluidStack(fluid, 1000)), 255);
                    }
                    var mat = model.stillMaterial();
                    if (mat != null && mat.sprite() != null) {
                        spriteAvg = sampleAverageSpriteColor(mat.sprite().contents().getOriginalImage());
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // Fall back cleanly if client atlas or native image has already been released.
        }
        if (spriteAvg != 0) {
            return multiplyRgb(spriteAvg, tint);
        }
        if (UiPalette.rgb(tint) != UiPalette.rgb(UiPalette.WHITE)) {
            return tint;
        }
        return deterministicFluidHue(fluidId);
    }

    private static int sampleAverageSpriteColor(@Nullable NativeImage image) {
        if (image == null) return 0;
        int width = Math.min(image.getWidth(), 32);
        int height = Math.min(image.getHeight(), Math.min(image.getWidth(), 32));
        long sumR = 0, sumG = 0, sumB = 0, count = 0;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int argb = image.getPixel(x, y);
                int alpha = (argb >>> 24) & 255;
                if (alpha < 64) continue;
                sumR += (argb >>> 16) & 255;
                sumG += (argb >>> 8) & 255;
                sumB += argb & 255;
                count++;
            }
        }
        if (count == 0) return 0;
        int r = (int) (sumR / count);
        int g = (int) (sumG / count);
        int b = (int) (sumB / count);
        return (255 << 24) | (r << 16) | (g << 8) | b;
    }

    private static int multiplyRgb(int first, int second) {
        int r = (((first >>> 16) & 255) * ((second >>> 16) & 255)) / 255;
        int g = (((first >>> 8) & 255) * ((second >>> 8) & 255)) / 255;
        int b = ((first & 255) * (second & 255)) / 255;
        return (255 << 24) | (r << 16) | (g << 8) | b;
    }

    static int deterministicFluidHue(Identifier id) {
        long hash = 1469598103934665603L;
        String text = id.toString();
        for (int i = 0; i < text.length(); i++) {
            hash = (hash ^ text.charAt(i)) * 1099511628211L;
        }
        float hue = (hash & 65535L) / 65536.0F;
        return UiPalette.withAlpha(Color.HSBtoRGB(hue, 0.58F, 0.88F), 255);
    }

    public static final class StateProperty implements SelectItemModelProperty<String> {
        static final StateProperty INSTANCE = new StateProperty();
        static final Type<StateProperty, String> TYPE = Type.create(MapCodec.unit(INSTANCE), Codec.STRING);

        @Override
        public String get(ItemStack stack, @Nullable ClientLevel level, @Nullable LivingEntity owner,
                          int seed, ItemDisplayContext context) {
            if (!(stack.getItem() instanceof PressurizedCanisterItem canister)) {
                return "empty";
            }
            return stateFor(PressurizedCanisterData.read(stack), canister.capacity());
        }

        @Override
        public Codec<String> valueCodec() {
            return Codec.STRING;
        }

        @Override
        public Type<StateProperty, String> type() {
            return TYPE;
        }
    }

    public record ContentTint() implements ItemTintSource {
        static final ContentTint INSTANCE = new ContentTint();
        static final MapCodec<ContentTint> MAP_CODEC = MapCodec.unit(INSTANCE);

        @Override
        public int calculate(ItemStack stack, @Nullable ClientLevel level, @Nullable LivingEntity entity) {
            if (!(stack.getItem() instanceof PressurizedCanisterItem)) {
                return UiPalette.WHITE;
            }
            return switch (PressurizedCanisterData.read(stack)) {
                case PressurizedCanisterData.State.Matter matter -> SubstanceIcon.canisterColor(matter.key());
                case PressurizedCanisterData.State.Fluid fluid -> fluidColor(fluid.fluidId());
                default -> UiPalette.WHITE;
            };
        }

        @Override
        public MapCodec<ContentTint> type() {
            return MAP_CODEC;
        }
    }
}
