package dev.latrox.rematter.content.generation;

import dev.latrox.rematter.content.LoadedChunks;
import dev.latrox.rematter.content.MachineBlock;
import dev.latrox.rematter.content.MachineEnergyPolicy;
import dev.latrox.rematter.content.MachineKind;
import dev.latrox.rematter.content.MatterLimits;
import dev.latrox.rematter.content.PassiveGeneratorPartBlock;
import dev.latrox.rematter.primal.PrimalContent;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.material.FluidState;

/**
 * Pure environmental generation rules, capacities, and diagnostics for ReMatter's four passive generators.
 * Passive generators consume and create zero matter; they trade space, altitude, dimension, or world features
 * for steady utility/outpost FE/t without replacing fuel-driven Crystal Generators or the Energy Reactor.
 */
public final class PassiveGenerators {
    public static final int THERMAL_HEAT_LOW = 48;
    public static final int THERMAL_HEAT_LAVA = 96;
    public static final int THERMAL_NETHER_PERCENT = 125;
    public static final int THERMAL_MAX_OVERWORLD = 192;
    public static final int THERMAL_MAX_NETHER = 240;

    public static final int SOLAR_PEAK = 224;
    public static final int SOLAR_RAIN_PERCENT = 35;
    public static final int SOLAR_THUNDER_PERCENT = 25;

    public static final int WIND_MIN_Y = 64;
    public static final int WIND_MAX_Y = 192;
    public static final int WIND_BASE_MIN = 48;
    public static final int WIND_BASE_MAX = 256;
    public static final int WIND_RAIN_PERCENT = 125;
    public static final int WIND_THUNDER_PERCENT = 150;
    public static final int WIND_MAX_STORM = 384;
    public static final int WIND_SPACING_RADIUS = 2;

    public static final int RESONANCE_PER_ORE = 128;
    public static final int RESONANCE_BASE_MAX_ORES = 5;
    public static final int RESONANCE_MAX_ORES = RESONANCE_BASE_MAX_ORES;
    public static final int RESONANCE_RANGE = 5;
    public static final int RESONANCE_MAX_RANGE = 7;
    public static final int RESONANCE_MAX_ORE_RATE = RESONANCE_PER_ORE * RESONANCE_BASE_MAX_ORES;
    public static final int RESONANCE_END_VOID_RATE = 512;
    public static final int RESONANCE_END_VOID_BONUS_PER_UPGRADE = 64;

    public static final int TIER1_MAX_PUSH = 2_048;
    public static final int TIER2_MAX_PUSH = 4_096;

    /**
     * Snapshot of an environmental evaluation.
     *
     * @param rate             effective FE/t available right now (0 when blocked)
     * @param maxRate          rated maximum FE/t for UI scaling
     * @param status           {@code "generating"} when {@code rate > 0}, otherwise a {@code status.rematter.*} key
     * @param primaryKey       factor 1 key (suffix under {@code screen.rematter.passive.factor.})
     * @param primaryValue     numeric detail for factor 1 (e.g. base FE, insolation %, nacelle Y, ore count)
     * @param secondaryKey     factor 2 key (suffix under {@code screen.rematter.passive.factor.})
     * @param secondaryPercent multiplier or percentage for factor 2 (e.g. 100..200)
     */
    public record Evaluation(
            int rate,
            int maxRate,
            String status,
            String primaryKey,
            int primaryValue,
            String secondaryKey,
            int secondaryPercent) {
        public static final Evaluation IDLE = new Evaluation(0, 1, "paused", "none", 0, "none", 100);

        public int permille() {
            if (rate <= 0 || maxRate <= 0) return 0;
            return Math.clamp((int) Math.round(rate * 1000.0 / maxRate), 1, 1000);
        }
    }

    private PassiveGenerators() {}

    public static int bufferCapacity(MachineKind kind) {
        return switch (kind) {
            case THERMAL_GRADIENT_GENERATOR, PHOTOVOLTAIC_GENERATOR, WIND_GENERATOR -> MatterLimits.PASSIVE_TIER1_ENERGY;
            case RESONANCE_GENERATOR -> MatterLimits.PASSIVE_TIER2_ENERGY;
            default -> 0;
        };
    }

    public static int maxOutputRate(MachineKind kind) {
        return switch (kind) {
            case THERMAL_GRADIENT_GENERATOR, PHOTOVOLTAIC_GENERATOR -> TIER1_MAX_PUSH;
            case WIND_GENERATOR, RESONANCE_GENERATOR -> TIER2_MAX_PUSH;
            default -> 0;
        };
    }

    public static int ratedMax(MachineKind kind) {
        return switch (kind) {
            case THERMAL_GRADIENT_GENERATOR -> THERMAL_MAX_OVERWORLD;
            case PHOTOVOLTAIC_GENERATOR -> SOLAR_PEAK;
            case WIND_GENERATOR -> WIND_MAX_STORM;
            case RESONANCE_GENERATOR -> RESONANCE_MAX_ORE_RATE;
            default -> 0;
        };
    }

    /** Number of automatic structural part blocks placed above the base block. */
    public static int extraHeight(MachineKind kind) {
        return switch (kind) {
            case WIND_GENERATOR -> 2;
            case RESONANCE_GENERATOR -> 1;
            default -> 0;
        };
    }

    public static int resonanceRange(int efficiencyUpgrades) {
        int clamped = Math.clamp(efficiencyUpgrades, 0, MachineEnergyPolicy.MAX_UPGRADES);
        return Math.min(RESONANCE_MAX_RANGE, RESONANCE_RANGE + clamped / 2);
    }

    public static int resonanceMaxOres(int efficiencyUpgrades) {
        int clamped = Math.clamp(efficiencyUpgrades, 0, MachineEnergyPolicy.MAX_UPGRADES);
        return RESONANCE_BASE_MAX_ORES + clamped;
    }

    public static int resonanceMaxOreRate(int efficiencyUpgrades) {
        return resonanceMaxOres(efficiencyUpgrades) * RESONANCE_PER_ORE;
    }

    public static int resonanceEndVoidRate(int efficiencyUpgrades) {
        int clamped = Math.clamp(efficiencyUpgrades, 0, MachineEnergyPolicy.MAX_UPGRADES);
        return RESONANCE_END_VOID_RATE + clamped * RESONANCE_END_VOID_BONUS_PER_UPGRADE;
    }

    public static Evaluation evaluate(ServerLevel level, BlockPos pos, Direction facing, MachineKind kind) {
        return evaluate(level, pos, facing, kind, 0);
    }

    public static Evaluation evaluate(ServerLevel level, BlockPos pos, Direction facing, MachineKind kind, int efficiencyUpgrades) {
        return switch (kind) {
            case THERMAL_GRADIENT_GENERATOR -> evaluateThermalWorld(level, pos);
            case PHOTOVOLTAIC_GENERATOR -> evaluateSolarWorld(level, pos);
            case WIND_GENERATOR -> evaluateWindWorld(level, pos, facing);
            case RESONANCE_GENERATOR -> evaluateResonanceWorld(level, pos, efficiencyUpgrades);
            default -> Evaluation.IDLE;
        };
    }

    // ---- 1. Thermal Gradient Generator (Seebeck solid-state) ----

    private static Evaluation evaluateThermalWorld(ServerLevel level, BlockPos pos) {
        BlockPos below = pos.below();
        BlockPos above = pos.above();
        BlockState belowState = level.getBlockState(below);
        FluidState belowFluid = level.getFluidState(below);
        BlockState aboveState = level.getBlockState(above);
        FluidState aboveFluid = level.getFluidState(above);
        boolean inNether = level.dimension().equals(Level.NETHER);

        String heatKey;
        int heatBase;
        if (belowState.is(Blocks.LAVA) || belowFluid.is(FluidTags.LAVA)) {
            heatKey = "heat_lava";
            heatBase = THERMAL_HEAT_LAVA;
        } else if (belowState.is(Blocks.MAGMA_BLOCK)) {
            heatKey = "heat_magma";
            heatBase = THERMAL_HEAT_LOW;
        } else if ((belowState.is(Blocks.CAMPFIRE) || belowState.is(Blocks.SOUL_CAMPFIRE))
                && belowState.hasProperty(CampfireBlock.LIT) && belowState.getValue(CampfireBlock.LIT)) {
            heatKey = "heat_campfire";
            heatBase = THERMAL_HEAT_LOW;
        } else if (belowState.is(Blocks.FIRE) || belowState.is(Blocks.SOUL_FIRE)) {
            heatKey = "heat_fire";
            heatBase = THERMAL_HEAT_LOW;
        } else {
            heatKey = "heat_none";
            heatBase = 0;
        }

        String coolKey;
        int coolPct;
        if (aboveState.is(Blocks.BLUE_ICE)) {
            coolKey = "cool_blue_ice";
            coolPct = 200;
        } else if (aboveState.is(Blocks.PACKED_ICE)) {
            coolKey = "cool_packed_ice";
            coolPct = 175;
        } else if (aboveState.is(Blocks.ICE)) {
            coolKey = "cool_ice";
            coolPct = 150;
        } else if (aboveState.is(Blocks.WATER) || aboveFluid.is(FluidTags.WATER)
                || aboveState.is(Blocks.SNOW_BLOCK) || aboveState.is(Blocks.POWDER_SNOW)) {
            coolKey = "cool_water_snow";
            coolPct = 125;
        } else {
            coolKey = "cool_air";
            coolPct = 100;
        }

        return evaluateThermal(heatBase, heatKey, coolPct, coolKey, inNether);
    }

    public static Evaluation evaluateThermal(int heatBase, String heatKey, int coolPercent, String coolKey, boolean inNether) {
        int maxRate = inNether ? THERMAL_MAX_NETHER : THERMAL_MAX_OVERWORLD;
        if (heatBase <= 0) {
            return new Evaluation(0, maxRate, "requires_heat_source", heatKey, 0, coolKey, coolPercent);
        }
        int effectiveBase = inNether ? (heatBase * THERMAL_NETHER_PERCENT) / 100 : heatBase;
        int rate = (int) Math.round(effectiveBase * (coolPercent / 100.0));
        return new Evaluation(Math.max(1, rate), maxRate, "generating", heatKey, effectiveBase, coolKey, coolPercent);
    }

    // ---- 2. Photovoltaic Collector (solid-state monocrystalline solar) ----

    private static boolean hasSunlitAtmosphere(ServerLevel level) {
        DimensionType dimType = level.dimensionType();
        return dimType.hasSkyLight()
                && !dimType.hasCeiling()
                && dimType.skybox() == DimensionType.Skybox.OVERWORLD
                && !level.dimension().equals(Level.END);
    }

    private static boolean transmitsOverheadSunlight(BlockState aboveState) {
        if (!aboveState.propagatesSkylightDown() || aboveState.getLightDampening() > 0) return false;
        if (aboveState.useShapeForLightOcclusion()
                && (Block.isFaceFull(aboveState.getFaceOcclusionShape(Direction.DOWN), Direction.DOWN)
                || Block.isFaceFull(aboveState.getFaceOcclusionShape(Direction.UP), Direction.UP))) {
            return false;
        }
        return true;
    }

    private static Evaluation evaluateSolarWorld(ServerLevel level, BlockPos pos) {
        boolean hasSun = hasSunlitAtmosphere(level);
        BlockPos above = pos.above();
        BlockState aboveState = level.getBlockState(above);
        boolean canSeeSky = hasSun
                && transmitsOverheadSunlight(aboveState)
                && level.canSeeSky(above);
        return evaluateSolar(hasSun, canSeeSky, level.getDefaultClockTime(), level.isRaining(), level.isThundering());
    }

    public static Evaluation evaluateSolar(boolean hasSkyLight, boolean canSeeSky, long clockTime, boolean raining, boolean thundering) {
        if (!hasSkyLight) {
            return new Evaluation(0, SOLAR_PEAK, "requires_open_sky", "sky_none", 0, "weather_clear", 100);
        }
        String weatherKey = thundering ? "weather_thunder" : raining ? "weather_rain" : "weather_clear";
        int weatherPct = thundering ? SOLAR_THUNDER_PERCENT : raining ? SOLAR_RAIN_PERCENT : 100;
        if (!canSeeSky) {
            return new Evaluation(0, SOLAR_PEAK, "requires_open_sky", "sky_blocked", 0, weatherKey, weatherPct);
        }
        int dayTick = (int) Math.floorMod(clockTime, 24_000L);
        double insolation;
        if (dayTick >= 12_500 && dayTick < 23_500) {
            return new Evaluation(0, SOLAR_PEAK, "requires_daylight", "solar_night", 0, weatherKey, weatherPct);
        } else if (dayTick >= 23_500) {
            insolation = 0.45 * ((dayTick - 23_500) / 500.0);
        } else if (dayTick > 12_000) {
            insolation = 0.45 * ((12_500 - dayTick) / 500.0);
        } else {
            insolation = 0.45 + 0.55 * Math.sin(Math.PI * (dayTick / 12_000.0));
        }
        int insolationPct = Math.clamp((int) Math.round(insolation * 100.0), 0, 100);
        int rate = (int) Math.round(SOLAR_PEAK * insolation * (weatherPct / 100.0));
        if (rate <= 0) {
            return new Evaluation(0, SOLAR_PEAK, "requires_daylight", "solar_night", 0, weatherKey, weatherPct);
        }
        return new Evaluation(rate, SOLAR_PEAK, "generating", "solar_insolation", insolationPct, weatherKey, weatherPct);
    }

    // ---- 3. Atmospheric Wind Turbine (1x3x1 tower + 3-blade rotor) ----

    private static Evaluation evaluateWindWorld(ServerLevel level, BlockPos pos, Direction facing) {
        BlockPos midPos = pos.above();
        BlockPos topPos = pos.above(2);
        if (!PassiveGeneratorPartBlock.matches(level.getBlockState(midPos), PassiveGeneratorPartBlock.Part.WIND_MID, facing)
                || !PassiveGeneratorPartBlock.matches(level.getBlockState(topPos), PassiveGeneratorPartBlock.Part.WIND_TOP, facing)) {
            return new Evaluation(0, WIND_MAX_STORM, "structure_incomplete", "wind_altitude", topPos.getY(), "weather_clear", 100);
        }
        boolean hasAtmosphere = hasSunlitAtmosphere(level);
        boolean airflowClear = hasAtmosphere && isWindAirflowClear(level, pos, topPos, facing);
        return evaluateWind(hasAtmosphere, airflowClear, topPos.getY(), level.isRaining(), level.isThundering());
    }

    private static boolean isWindAirflowClear(ServerLevel level, BlockPos basePos, BlockPos nacellePos, Direction facing) {
        BlockPos aboveNacelle = nacellePos.above();
        if (!level.getBlockState(aboveNacelle).isAir() || !level.canSeeSky(aboveNacelle)) {
            return false;
        }
        // Check exact 3x3 front rotor swept plane in front of the nacelle (matches rendered 2.5-block rotor bounds).
        BlockPos rotorCenter = nacellePos.relative(facing);
        Direction right = facing.getClockWise();
        for (int dh = -1; dh <= 1; dh++) {
            for (int dy = -1; dy <= 1; dy++) {
                BlockPos p = rotorCenter.relative(right, dh).above(dy);
                if (!LoadedChunks.contains(level, p)) return false;
                BlockState state = level.getBlockState(p);
                if (!state.getCollisionShape(level, p).isEmpty()) return false;
            }
        }
        // Symmetric base-to-base spacing rule: no other Wind Turbine base within horizontal radius 2 and vertical span 3.
        var cursor = new BlockPos.MutableBlockPos();
        for (int dx = -WIND_SPACING_RADIUS; dx <= WIND_SPACING_RADIUS; dx++) {
            for (int dz = -WIND_SPACING_RADIUS; dz <= WIND_SPACING_RADIUS; dz++) {
                if (dx == 0 && dz == 0) continue;
                for (int dy = -3; dy <= 3; dy++) {
                    cursor.set(basePos.getX() + dx, basePos.getY() + dy, basePos.getZ() + dz);
                    if (!LoadedChunks.contains(level, cursor)) continue;
                    BlockState other = level.getBlockState(cursor);
                    if (other.getBlock() instanceof MachineBlock mb && mb.kind() == MachineKind.WIND_GENERATOR) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    public static Evaluation evaluateWind(boolean hasSkyLight, boolean airflowClear, int nacelleY, boolean raining, boolean thundering) {
        String weatherKey = thundering ? "weather_thunder" : raining ? "weather_rain" : "weather_clear";
        int weatherPct = thundering ? WIND_THUNDER_PERCENT : raining ? WIND_RAIN_PERCENT : 100;
        if (!hasSkyLight) {
            return new Evaluation(0, WIND_MAX_STORM, "requires_open_sky", "sky_none", nacelleY, weatherKey, weatherPct);
        }
        if (!airflowClear) {
            return new Evaluation(0, WIND_MAX_STORM, "airflow_obstructed", "wind_altitude", nacelleY, weatherKey, weatherPct);
        }
        int clampedY = Math.clamp(nacelleY, WIND_MIN_Y, WIND_MAX_Y);
        int base = WIND_BASE_MIN + (int) Math.round((clampedY - WIND_MIN_Y) * (double) (WIND_BASE_MAX - WIND_BASE_MIN) / (WIND_MAX_Y - WIND_MIN_Y));
        int rate = (int) Math.round(base * (weatherPct / 100.0));
        return new Evaluation(Math.max(1, rate), WIND_MAX_STORM, "generating", "wind_altitude", nacelleY, weatherKey, weatherPct);
    }

    // ---- 4. Resonance Generator (1x2x1 open pylon + floating harmonic core) ----

    /**
     * Pre-sorted relative (dx, dy, dz) offsets per scan radius (1..RESONANCE_MAX_RANGE) in the exact deterministic
     * distance-to-core (0,1,0) then (dy, dx, dz) order so both server ore-counting and client beam lookup stop early.
     */
    private static final int[][][] RESONANCE_OFFSETS = buildResonanceOffsets();

    private static int[][][] buildResonanceOffsets() {
        int[][][] tables = new int[RESONANCE_MAX_RANGE + 1][][];
        for (int r = 1; r <= RESONANCE_MAX_RANGE; r++) {
            var list = new java.util.ArrayList<int[]>((2 * r + 1) * (2 * r + 1) * (2 * r + 1));
            for (int dy = -r; dy <= r; dy++) {
                for (int dx = -r; dx <= r; dx++) {
                    for (int dz = -r; dz <= r; dz++) {
                        if (dx == 0 && dz == 0 && (dy == 0 || dy == 1)) continue;
                        list.add(new int[]{dx, dy, dz});
                    }
                }
            }
            list.sort((a, b) -> {
                int da = a[0] * a[0] + (a[1] - 1) * (a[1] - 1) + a[2] * a[2];
                int db = b[0] * b[0] + (b[1] - 1) * (b[1] - 1) + b[2] * b[2];
                int cmp = Integer.compare(da, db);
                if (cmp != 0) return cmp;
                cmp = Integer.compare(a[1], b[1]);
                if (cmp != 0) return cmp;
                cmp = Integer.compare(a[0], b[0]);
                return cmp != 0 ? cmp : Integer.compare(a[2], b[2]);
            });
            tables[r] = list.toArray(int[][]::new);
        }
        return tables;
    }

    private static Evaluation evaluateResonanceWorld(ServerLevel level, BlockPos pos, int efficiencyUpgrades) {
        BlockState baseState = level.getBlockState(pos);
        Direction facing = baseState.hasProperty(MachineBlock.FACING) ? baseState.getValue(MachineBlock.FACING) : Direction.NORTH;
        int maxRate = resonanceMaxOreRate(efficiencyUpgrades);
        BlockPos topPos = pos.above();
        if (!PassiveGeneratorPartBlock.matches(level.getBlockState(topPos), PassiveGeneratorPartBlock.Part.RESONANCE_TOP, facing)) {
            return new Evaluation(0, maxRate, "structure_incomplete", "resonance_none", 0, "none", 100);
        }
        int range = resonanceRange(efficiencyUpgrades);
        int maxOres = resonanceMaxOres(efficiencyUpgrades);
        int oreCount = countResonanceOres(level, pos, range, maxOres);
        boolean endVoid = level.dimension().equals(Level.END) && hasOpenVoidBelow(level, pos);
        return evaluateResonance(oreCount, endVoid, efficiencyUpgrades);
    }

    /** Counts up to {@code maxOres} Primal Ore blocks within {@code range}, stopping immediately upon saturation without allocating BlockPos instances. */
    public static int countResonanceOres(Level level, BlockPos basePos, int range, int maxOres) {
        int clampedRange = Math.clamp(range, 1, RESONANCE_MAX_RANGE);
        int clampedLimit = Math.clamp(maxOres, 1, resonanceMaxOres(MachineEnergyPolicy.MAX_UPGRADES));
        int[][] offsets = RESONANCE_OFFSETS[clampedRange];
        var cursor = new BlockPos.MutableBlockPos();
        int bx = basePos.getX(), by = basePos.getY(), bz = basePos.getZ();
        int minY = level.getMinY(), maxY = level.getMaxY();
        int minCx = (bx - clampedRange) >> 4, maxCx = (bx + clampedRange) >> 4;
        int minCz = (bz - clampedRange) >> 4, maxCz = (bz + clampedRange) >> 4;
        int spanZ = maxCz - minCz + 1;
        var chunks = new net.minecraft.world.level.chunk.LevelChunk[(maxCx - minCx + 1) * spanZ];
        var chunkSource = level.getChunkSource();
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                chunks[(cx - minCx) * spanZ + (cz - minCz)] = chunkSource.getChunkNow(cx, cz);
            }
        }
        int count = 0;
        for (int[] off : offsets) {
            int y = by + off[1];
            if (y < minY || y > maxY) continue;
            int x = bx + off[0];
            int z = bz + off[2];
            var chunk = chunks[((x >> 4) - minCx) * spanZ + ((z >> 4) - minCz)];
            if (chunk == null) continue;
            cursor.set(x, y, z);
            if (isPrimalOre(chunk.getBlockState(cursor))) {
                if (++count >= clampedLimit) return count;
            }
        }
        return count;
    }

    /**
     * Finds up to {@link #RESONANCE_BASE_MAX_ORES} nearest Primal Ore blocks within {@link #RESONANCE_RANGE} blocks
     * around the Resonance Generator base in deterministic distance-then-coordinate order.
     */
    public static java.util.List<BlockPos> findResonanceOres(Level level, BlockPos basePos) {
        return findResonanceOres(level, basePos, RESONANCE_RANGE, RESONANCE_BASE_MAX_ORES);
    }

    /**
     * Finds up to {@code maxOres} nearest Primal Ore blocks within {@code range} blocks (capped at {@link #RESONANCE_MAX_RANGE})
     * around the Resonance Generator base in deterministic distance-then-coordinate order.
     * Shared by server FE evaluation and client harmonic beam rendering.
     */
    public static java.util.List<BlockPos> findResonanceOres(Level level, BlockPos basePos, int range, int maxOres) {
        int clampedRange = Math.clamp(range, 1, RESONANCE_MAX_RANGE);
        int clampedLimit = Math.clamp(maxOres, 1, resonanceMaxOres(MachineEnergyPolicy.MAX_UPGRADES));
        int[][] offsets = RESONANCE_OFFSETS[clampedRange];
        var found = new java.util.ArrayList<BlockPos>(clampedLimit);
        var cursor = new BlockPos.MutableBlockPos();
        int bx = basePos.getX(), by = basePos.getY(), bz = basePos.getZ();
        int minY = level.getMinY(), maxY = level.getMaxY();
        int minCx = (bx - clampedRange) >> 4, maxCx = (bx + clampedRange) >> 4;
        int minCz = (bz - clampedRange) >> 4, maxCz = (bz + clampedRange) >> 4;
        int spanZ = maxCz - minCz + 1;
        var chunks = new net.minecraft.world.level.chunk.LevelChunk[(maxCx - minCx + 1) * spanZ];
        var chunkSource = level.getChunkSource();
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                chunks[(cx - minCx) * spanZ + (cz - minCz)] = chunkSource.getChunkNow(cx, cz);
            }
        }
        for (int[] off : offsets) {
            int y = by + off[1];
            if (y < minY || y > maxY) continue;
            int x = bx + off[0];
            int z = bz + off[2];
            var chunk = chunks[((x >> 4) - minCx) * spanZ + ((z >> 4) - minCz)];
            if (chunk == null) continue;
            cursor.set(x, y, z);
            if (isPrimalOre(chunk.getBlockState(cursor))) {
                found.add(cursor.immutable());
                if (found.size() >= clampedLimit) break;
            }
        }
        return found;
    }

    public static boolean isPrimalOre(BlockState state) {
        return state.is(PrimalContent.DEEPSLATE_PRIMAL_ORE.get())
                || state.is(PrimalContent.NETHER_PRIMAL_ORE.get())
                || state.is(PrimalContent.END_PRIMAL_ORE.get());
    }

    private static boolean hasOpenVoidBelow(ServerLevel level, BlockPos pos) {
        int minY = level.getMinY();
        int startY = pos.getY() - 1;
        if (startY < minY) return true;
        var cursor = new BlockPos.MutableBlockPos(pos.getX(), startY, pos.getZ());
        for (int y = startY; y >= minY; y--) {
            cursor.setY(y);
            if (!level.getBlockState(cursor).isAir()) return false;
        }
        return true;
    }

    public static Evaluation evaluateResonance(int adjacentPrimalOres, boolean openEndVoid) {
        return evaluateResonance(adjacentPrimalOres, openEndVoid, 0);
    }

    public static Evaluation evaluateResonance(int adjacentPrimalOres, boolean openEndVoid, int efficiencyUpgrades) {
        int maxOres = resonanceMaxOres(efficiencyUpgrades);
        int maxRate = resonanceMaxOreRate(efficiencyUpgrades);
        int countedOres = Math.clamp(adjacentPrimalOres, 0, maxOres);
        int oreRate = countedOres * RESONANCE_PER_ORE;
        int voidRate = openEndVoid ? resonanceEndVoidRate(efficiencyUpgrades) : 0;
        if (oreRate == 0 && voidRate == 0) {
            return new Evaluation(0, maxRate, "requires_resonance_source", "resonance_none", 0, "none", 100);
        }
        if (oreRate >= voidRate) {
            return new Evaluation(oreRate, maxRate, "generating", "resonance_ore", countedOres, "resonance_vein", 100);
        }
        return new Evaluation(voidRate, maxRate, "generating", "resonance_void", 1, "resonance_end", 100);
    }
}
