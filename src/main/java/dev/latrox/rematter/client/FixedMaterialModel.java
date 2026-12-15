package dev.latrox.rematter.client;

import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.model.DynamicBlockStateModel;

/** Geometry depends on neighbours, while particle and render flags are fixed at bake time. */
interface FixedMaterialModel extends DynamicBlockStateModel {
    Material.Baked bakedParticle();

    @BakedQuad.MaterialFlags
    int bakedFlags();

    @Override
    default Material.Baked particleMaterial(BlockAndTintGetter level, BlockPos pos, BlockState state) {
        return bakedParticle();
    }

    @Override
    @BakedQuad.MaterialFlags
    default int materialFlags(BlockAndTintGetter level, BlockPos pos, BlockState state) {
        return bakedFlags();
    }

    /** @deprecated Required by the vanilla model interface. Use the contextual overload. */
    @Deprecated
    @Override
    default Material.Baked particleMaterial() {
        return bakedParticle();
    }

    /** @deprecated Required by the vanilla model interface. Use the contextual overload. */
    @Deprecated
    @Override
    @BakedQuad.MaterialFlags
    default int materialFlags() {
        return bakedFlags();
    }
}
