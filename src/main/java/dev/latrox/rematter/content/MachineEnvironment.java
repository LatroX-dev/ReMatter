package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.EnvironmentSource;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Live location checks for environmental sources. No result is cached across block changes. */
final class MachineEnvironment {
    private MachineEnvironment() {}

    static String biomeId(MachineBlockEntity machine) {
        var level = machine.getLevel();
        if (level == null) return "";
        return level.getBiome(machine.getBlockPos()).unwrapKey().map(k -> k.identifier().toString()).orElse("");
    }

    static boolean hasBiomeTag(MachineBlockEntity machine, String tagId) {
        var level = machine.getLevel();
        if (level == null || tagId == null || tagId.isEmpty()) return false;
        try {
            var tagKey = TagKey.create(Registries.BIOME, Identifier.parse(tagId));
            return level.getBiome(machine.getBlockPos()).is(tagKey);
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    static boolean matches(MachineBlockEntity machine, EnvironmentSource source) {
        var level = machine.getLevel();
        if (level == null) return false;
        return source.matchesLocation(level.dimension().identifier().toString(), machine::hasOpenAirAccess,
                machine::hasProbeBelow, machine::biomeId, machine::hasBiomeTag, machine.getBlockPos().getY());
    }

    static boolean hasOpenAirAccess(MachineBlockEntity machine) {
        var level = machine.getLevel();
        if (level == null) return false;
        BlockPos intake = machine.getBlockPos().above();
        if (IndustrialStructure.isIndustrial(machine.kind())) {
            var shape = IndustrialStructure.inspect(machine).shape();
            if (shape != null) intake = machine.getBlockPos().above(shape.height() - 1);
        }
        return level.getBlockState(intake).isAir() && level.canSeeSky(intake);
    }

    static boolean hasProbeBelow(MachineBlockEntity machine, String probe) {
        var level = machine.getLevel();
        if (level == null || probe == null || probe.isEmpty()) return false;
        BlockPos worldPosition = machine.getBlockPos();
        BlockPos below = worldPosition.below();
        if (!LoadedChunks.contains(level, below)) return false;
        BlockState state = level.getBlockState(below);
        return switch (probe) {
            case "deepslate" -> worldPosition.getY() <= 0
                    && (state.is(Blocks.DEEPSLATE)
                    || state.is(Blocks.COBBLED_DEEPSLATE)
                    || state.is(Blocks.TUFF)
                    || state.is(Blocks.BEDROCK));
            case "water" -> {
                var f1 = level.getFluidState(below);
                var f2 = level.getFluidState(below.below());
                yield f1.is(FluidTags.WATER) && f1.isSource()
                        && f2.is(FluidTags.WATER);
            }
            case "lava" -> {
                var f1 = level.getFluidState(below);
                yield f1.is(FluidTags.LAVA) && f1.isSource();
            }
            case "void" -> {
                int minY = level.getMinY();
                if (below.getY() < minY) yield true;
                var cursor = new BlockPos.MutableBlockPos(worldPosition.getX(), below.getY(), worldPosition.getZ());
                for (int y = below.getY(); y >= minY; y--) {
                    cursor.setY(y);
                    if (!level.getBlockState(cursor).isAir()) yield false;
                }
                yield true;
            }
            default -> false;
        };
    }
}
