package dev.latrox.rematter.compat.integrateddynamics;

import com.mojang.logging.LogUtils;
import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.content.ChemicalTankBlockEntity;
import dev.latrox.rematter.content.SecurityMode;
import dev.latrox.rematter.content.TerminalMonitorCollector;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import org.cyclops.integrateddynamics.api.part.PartTarget;
import org.cyclops.integrateddynamics.api.part.aspect.IAspectRead;
import org.cyclops.integrateddynamics.core.evaluate.variable.ValueTypeBoolean;
import org.cyclops.integrateddynamics.core.evaluate.variable.ValueTypeInteger;
import org.cyclops.integrateddynamics.core.evaluate.variable.ValueTypeLong;
import org.cyclops.integrateddynamics.core.evaluate.variable.ValueTypeString;
import org.cyclops.integrateddynamics.core.part.PartTypes;
import org.cyclops.integrateddynamics.part.aspect.Aspects;
import org.cyclops.integrateddynamics.part.aspect.read.AspectReadBuilders;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * Optional Integrated Dynamics Machine Reader aspects for ReMatter networks and Chemical Buffer Tanks.
 * Read-only, targeted per-metric queries limited to {@link SecurityMode#PUBLIC} devices.
 */
public final class IntegratedDynamicsCompat {
    private static final Logger LOGGER = LogUtils.getLogger();

    private record TargetPos(ServerLevel level, BlockPos pos) {}

    private IntegratedDynamicsCompat() {}

    public static void register(IEventBus modBus) {
        modBus.addListener(IntegratedDynamicsCompat::onCommonSetup);
    }

    private static void onCommonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(IntegratedDynamicsCompat::registerAspects);
    }

    private static @Nullable TargetPos targetPos(PartTarget target) {
        var current = ServerLifecycleHooks.getCurrentServer();
        if (current == null || !current.isSameThread()) return null;
        var dimPos = target.getTarget().getPos();
        Level level = dimPos.getLevel(true);
        if (!(level instanceof ServerLevel server) || server.getServer() != current) return null;
        return new TargetPos(server, dimPos.getBlockPos());
    }

    private static Optional<ChemicalTankBlockEntity> targetTank(PartTarget target) {
        TargetPos tp = targetPos(target);
        if (tp == null || !tp.level().isLoaded(tp.pos())) return Optional.empty();
        if (tp.level().getBlockEntity(tp.pos()) instanceof ChemicalTankBlockEntity tank
                && !tank.isRemoved() && !tank.locked() && tank.securityMode() == SecurityMode.PUBLIC) {
            return Optional.of(tank);
        }
        return Optional.empty();
    }

    private static void registerAspects() {
        try {
            IAspectRead<ValueTypeBoolean.ValueBoolean, ValueTypeBoolean> networkReady = AspectReadBuilders.BUILDER_BOOLEAN
                    .handle(data -> {
                        TargetPos tp = targetPos(data.getLeft());
                        return ValueTypeBoolean.ValueBoolean.of(
                                tp != null && TerminalMonitorCollector.publicNetworkReady(tp.level(), tp.pos()));
                    })
                    .byMod(ReMatter.MOD_ID)
                    .appendKind("rematter_network_ready")
                    .buildRead();

            IAspectRead<ValueTypeLong.ValueLong, ValueTypeLong> matterUsed = AspectReadBuilders.BUILDER_LONG
                    .handle(data -> {
                        TargetPos tp = targetPos(data.getLeft());
                        return ValueTypeLong.ValueLong.of(
                                tp == null ? 0L : TerminalMonitorCollector.publicMatterUsed(tp.level(), tp.pos()));
                    })
                    .byMod(ReMatter.MOD_ID)
                    .appendKind("rematter_matter_used")
                    .buildRead();

            IAspectRead<ValueTypeLong.ValueLong, ValueTypeLong> matterCapacity = AspectReadBuilders.BUILDER_LONG
                    .handle(data -> {
                        TargetPos tp = targetPos(data.getLeft());
                        return ValueTypeLong.ValueLong.of(
                                tp == null ? 0L : TerminalMonitorCollector.publicMatterCapacity(tp.level(), tp.pos()));
                    })
                    .byMod(ReMatter.MOD_ID)
                    .appendKind("rematter_matter_capacity")
                    .buildRead();

            IAspectRead<ValueTypeLong.ValueLong, ValueTypeLong> energyStored = AspectReadBuilders.BUILDER_LONG
                    .handle(data -> {
                        TargetPos tp = targetPos(data.getLeft());
                        return ValueTypeLong.ValueLong.of(
                                tp == null ? 0L : TerminalMonitorCollector.publicEnergy(tp.level(), tp.pos()).stored());
                    })
                    .byMod(ReMatter.MOD_ID)
                    .appendKind("rematter_energy_stored")
                    .buildRead();

            IAspectRead<ValueTypeLong.ValueLong, ValueTypeLong> energyCapacity = AspectReadBuilders.BUILDER_LONG
                    .handle(data -> {
                        TargetPos tp = targetPos(data.getLeft());
                        return ValueTypeLong.ValueLong.of(
                                tp == null ? 0L : TerminalMonitorCollector.publicEnergy(tp.level(), tp.pos()).capacity());
                    })
                    .byMod(ReMatter.MOD_ID)
                    .appendKind("rematter_energy_capacity")
                    .buildRead();

            IAspectRead<ValueTypeLong.ValueLong, ValueTypeLong> energyNetRate = AspectReadBuilders.BUILDER_LONG
                    .handle(data -> {
                        TargetPos tp = targetPos(data.getLeft());
                        if (tp == null) return ValueTypeLong.ValueLong.of(0L);
                        var power = TerminalMonitorCollector.publicEnergy(tp.level(), tp.pos());
                        return ValueTypeLong.ValueLong.of(power.generatedPerTick() - power.consumedPerTick());
                    })
                    .byMod(ReMatter.MOD_ID)
                    .appendKind("rematter_energy_net_rate")
                    .buildRead();

            IAspectRead<ValueTypeInteger.ValueInteger, ValueTypeInteger> stalledWorkers = AspectReadBuilders.BUILDER_INTEGER
                    .handle(data -> {
                        TargetPos tp = targetPos(data.getLeft());
                        return ValueTypeInteger.ValueInteger.of(
                                tp == null ? 0 : TerminalMonitorCollector.publicStalledWorkers(tp.level(), tp.pos()));
                    })
                    .byMod(ReMatter.MOD_ID)
                    .appendKind("rematter_stalled_workers")
                    .buildRead();

            IAspectRead<ValueTypeLong.ValueLong, ValueTypeLong> tankAmount = AspectReadBuilders.BUILDER_LONG
                    .handle(data -> ValueTypeLong.ValueLong.of(
                            targetTank(data.getLeft()).map(ChemicalTankBlockEntity::storedAmount).orElse(0L)))
                    .byMod(ReMatter.MOD_ID)
                    .appendKind("rematter_tank_amount")
                    .buildRead();

            IAspectRead<ValueTypeString.ValueString, ValueTypeString> tankSubstance = AspectReadBuilders.BUILDER_STRING
                    .handle(data -> ValueTypeString.ValueString.of(
                            targetTank(data.getLeft())
                                    .map(ChemicalTankBlockEntity::storedSubstance)
                                    .map(k -> k.id().toString())
                                    .orElse("")))
                    .byMod(ReMatter.MOD_ID)
                    .appendKind("rematter_tank_substance")
                    .buildRead();

            Aspects.REGISTRY.register(PartTypes.MACHINE_READER, List.of(
                    networkReady, matterUsed, matterCapacity,
                    energyStored, energyCapacity, energyNetRate,
                    stalledWorkers, tankAmount, tankSubstance));
        } catch (LinkageError | RuntimeException incompatible) {
            LOGGER.warn("Integrated Dynamics compatibility disabled during aspect registration due to incompatible API", incompatible);
        }
    }
}
