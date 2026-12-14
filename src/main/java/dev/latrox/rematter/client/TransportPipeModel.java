package dev.latrox.rematter.client;

import com.mojang.math.Quadrant;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.latrox.rematter.content.PipeAxisShape;
import dev.latrox.rematter.content.PipeConnectionMode;
import dev.latrox.rematter.content.TransportPipeBlock;
import dev.latrox.rematter.content.TransportPipeBlockEntity;
import java.util.List;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.block.dispatch.Variant;
import net.minecraft.client.resources.model.ModelBaker;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.model.DynamicBlockStateModel;
import net.neoforged.neoforge.client.model.block.CustomUnbakedBlockStateModel;

/**
 * Dynamic chunk-mesh model for ReMatter Fluid Pipes & Gas Pipes.
 * Reads the packed per-side {@link PipeConnectionMode} from {@link TransportPipeBlockEntity#SIDES_DATA}
 * (falling back to the 6 boolean blockstate arms when rendered without a block entity) and derives
 * straight-run vs junction geometry deterministically — cutting pipe blockstates from 375,000 down to 384.
 */
public final class TransportPipeModel implements DynamicBlockStateModel {
    public static final Identifier ID = Identifier.fromNamespaceAndPath("rematter", "transport_pipe");
    private static final Direction[] DIRS = Direction.values();

    private final BlockStateModelPart center;
    private final BlockStateModelPart straightZ;
    private final BlockStateModelPart straightX;
    private final BlockStateModelPart straightY;
    /** [dir.ordinal()][modeIdx 0=pipe, 1=normal, 2=extract, 3=insert, 4=configured] */
    private final BlockStateModelPart[][] arms;
    private final Material.Baked particle;
    @BakedQuad.MaterialFlags private final int flags;

    private TransportPipeModel(BlockStateModelPart center,
                               BlockStateModelPart straightZ,
                               BlockStateModelPart straightX,
                               BlockStateModelPart straightY,
                               BlockStateModelPart[][] arms) {
        this.center = center;
        this.straightZ = straightZ;
        this.straightX = straightX;
        this.straightY = straightY;
        this.arms = arms;
        this.particle = center.particleMaterial();
        int all = center.materialFlags() | straightZ.materialFlags() | straightX.materialFlags() | straightY.materialFlags();
        for (var dirArms : arms) {
            for (var p : dirArms) all |= p.materialFlags();
        }
        this.flags = all;
    }

    private static int packedSides(BlockAndTintGetter level, BlockPos pos, BlockState state) {
        Integer fromBe = level.getModelData(pos).get(TransportPipeBlockEntity.SIDES_DATA);
        if (fromBe != null) return fromBe;
        int packed = 0;
        if (state.getBlock() instanceof TransportPipeBlock) {
            for (Direction d : DIRS) {
                if (TransportPipeBlock.isConnected(state, d)) {
                    packed |= (PipeConnectionMode.PIPE.ordinal() << (d.ordinal() * 3));
                }
            }
        }
        return packed;
    }

    @Override
    public void collectParts(BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random,
                             List<BlockStateModelPart> output) {
        int packed = packedSides(level, pos, state);
        boolean n = TransportPipeBlockEntity.unpackMode(packed, Direction.NORTH).isConnected();
        boolean s = TransportPipeBlockEntity.unpackMode(packed, Direction.SOUTH).isConnected();
        boolean e = TransportPipeBlockEntity.unpackMode(packed, Direction.EAST).isConnected();
        boolean w = TransportPipeBlockEntity.unpackMode(packed, Direction.WEST).isConnected();
        boolean u = TransportPipeBlockEntity.unpackMode(packed, Direction.UP).isConnected();
        boolean d = TransportPipeBlockEntity.unpackMode(packed, Direction.DOWN).isConnected();

        switch (PipeAxisShape.of(n, s, e, w, u, d)) {
            case JUNCTION -> output.add(center);
            case STRAIGHT_Z -> output.add(straightZ);
            case STRAIGHT_X -> output.add(straightX);
            case STRAIGHT_Y -> output.add(straightY);
        }

        for (Direction dir : DIRS) {
            PipeConnectionMode mode = TransportPipeBlockEntity.unpackMode(packed, dir);
            int modeIdx = switch (mode) {
                case PIPE -> 0;
                case NORMAL -> 1;
                case EXTRACT -> 2;
                case INSERT -> 3;
                case CONFIGURED -> 4;
                case NONE -> -1;
            };
            if (modeIdx >= 0) {
                output.add(arms[dir.ordinal()][modeIdx]);
            }
        }
    }

    @Override
    public Object createGeometryKey(BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random) {
        return new GeometryKey(this, packedSides(level, pos, state));
    }

    private record GeometryKey(TransportPipeModel model, int packedSides) {}

    @Override public Material.Baked particleMaterial() { return particle; }
    @Override @BakedQuad.MaterialFlags public int materialFlags() { return flags; }

    public record ModelRef(Identifier model) {
        public static final Codec<ModelRef> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Identifier.CODEC.fieldOf("model").forGetter(ModelRef::model)
        ).apply(instance, ModelRef::new));
    }

    public record Unbaked(ModelRef center, ModelRef straight,
                          ModelRef armPipe, ModelRef armNormal,
                          ModelRef armExtract, ModelRef armInsert,
                          ModelRef armConfigured) implements CustomUnbakedBlockStateModel {
        public static final MapCodec<Unbaked> MAP_CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
                ModelRef.CODEC.fieldOf("center").forGetter(Unbaked::center),
                ModelRef.CODEC.fieldOf("straight").forGetter(Unbaked::straight),
                ModelRef.CODEC.fieldOf("arm_pipe").forGetter(Unbaked::armPipe),
                ModelRef.CODEC.fieldOf("arm_normal").forGetter(Unbaked::armNormal),
                ModelRef.CODEC.fieldOf("arm_extract").forGetter(Unbaked::armExtract),
                ModelRef.CODEC.fieldOf("arm_insert").forGetter(Unbaked::armInsert),
                ModelRef.CODEC.fieldOf("arm_configured").forGetter(Unbaked::armConfigured)
        ).apply(instance, Unbaked::new));

        @Override public MapCodec<Unbaked> codec() { return MAP_CODEC; }

        @Override
        public void resolveDependencies(Resolver resolver) {
            resolver.markDependency(center.model());
            resolver.markDependency(straight.model());
            resolver.markDependency(armPipe.model());
            resolver.markDependency(armNormal.model());
            resolver.markDependency(armExtract.model());
            resolver.markDependency(armInsert.model());
            resolver.markDependency(armConfigured.model());
        }

        private static BlockStateModelPart bakeArm(ModelBaker baker, Identifier model, Direction dir) {
            var v = new Variant(model);
            v = switch (dir) {
                case NORTH -> v;
                case EAST -> v.withYRot(Quadrant.R90);
                case SOUTH -> v.withYRot(Quadrant.R180);
                case WEST -> v.withYRot(Quadrant.R270);
                case UP -> v.withXRot(Quadrant.R270);
                case DOWN -> v.withXRot(Quadrant.R90);
            };
            return v.bake(baker);
        }

        @Override
        public BlockStateModel bake(ModelBaker baker) {
            var bakedCenter = new Variant(center.model()).bake(baker);
            var bakedStraightZ = new Variant(straight.model()).bake(baker);
            var bakedStraightX = new Variant(straight.model()).withYRot(Quadrant.R90).bake(baker);
            var bakedStraightY = new Variant(straight.model()).withXRot(Quadrant.R90).bake(baker);
            var bakedArms = new BlockStateModelPart[6][5];
            for (Direction dir : DIRS) {
                int i = dir.ordinal();
                bakedArms[i][0] = bakeArm(baker, armPipe.model(), dir);
                bakedArms[i][1] = bakeArm(baker, armNormal.model(), dir);
                bakedArms[i][2] = bakeArm(baker, armExtract.model(), dir);
                bakedArms[i][3] = bakeArm(baker, armInsert.model(), dir);
                bakedArms[i][4] = bakeArm(baker, armConfigured.model(), dir);
            }
            return new TransportPipeModel(bakedCenter, bakedStraightZ, bakedStraightX, bakedStraightY, bakedArms);
        }
    }
}
