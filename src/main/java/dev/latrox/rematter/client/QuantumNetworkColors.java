package dev.latrox.rematter.client;

import static dev.latrox.rematter.client.UiPalette.*;

import dev.latrox.rematter.content.QuantumColor;
import dev.latrox.rematter.content.QuantumConnectorBlockEntity;
import net.minecraft.client.color.block.BlockTintSource;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

/** Both consoles and the metal inlays use the same preset or explicit RGB value. */
final class QuantumNetworkColors {
    static final int INLAY_LAYERS = 2;
    private static final int[] SWATCHES = {
            BLUE, NETWORK_VIOLET, NETWORK_LILAC, EMBER,
            NETWORK_ORANGE, NETWORK_AMBER, NETWORK_GREEN, NETWORK_TURQUOISE
    };

    private QuantumNetworkColors() {}

    static int custom(int rgb) { return QuantumColor.encode(rgb); }

    static int argb(int index) {
        if (QuantumColor.custom(index)) return UiPalette.withAlpha(index, 255);
        return index >= 0 && index < SWATCHES.length ? SWATCHES[index] : BORDER;
    }

    static int inlay(int layer, int index) {
        return layer >= 0 && layer < INLAY_LAYERS && QuantumColor.valid(index)
                ? argb(index) : SLOT_EDGE;
    }

    static BlockTintSource tint(int layer) {
        return new BlockTintSource() {
            @Override public int color(BlockState state) { return SLOT_EDGE; }

            @Override public int colorInWorld(BlockState state, BlockAndTintGetter level, BlockPos pos) {
                Integer index = level.getModelData(pos).get(QuantumConnectorBlockEntity.NETWORK_COLOR);
                return inlay(layer, index == null ? -1 : index);
            }
        };
    }

    static int rgb(int index) { return UiPalette.rgb(argb(index)); }
}
