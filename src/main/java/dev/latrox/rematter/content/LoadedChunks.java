package dev.latrox.rematter.content;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LevelAccessor;

/** Non-loading, column-only presence check shared by server logic and client previews. */
public final class LoadedChunks {
    private LoadedChunks() {}

    public static boolean contains(LevelAccessor level, BlockPos pos) {
        return level.getChunkSource().hasChunk(
                SectionPos.blockToSectionCoord(pos.getX()), SectionPos.blockToSectionCoord(pos.getZ()));
    }
}
