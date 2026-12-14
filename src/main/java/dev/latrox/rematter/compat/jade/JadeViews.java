package dev.latrox.rematter.compat.jade;

import dev.latrox.rematter.content.PipeMedium;
import dev.latrox.rematter.content.PipeSideOverride;
import dev.latrox.rematter.content.TransportPipeBlockEntity;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import org.jspecify.annotations.Nullable;

/**
 * Pure server-side Jade payload builders with zero compileOnly Jade API imports,
 * shared between {@link AuxiliaryDataProviders} and live GameTests.
 */
public final class JadeViews {
    private JadeViews() {}

    /**
     * Authoritative server-side Jade view for a Transport Pipe arm:
     * exposes {@code side}/{@code sideMode} and connector routing/redstone/filter metadata ONLY when effective
     * (live connected device endpoint, or an active {@code DISABLED} block); suppresses dormant stored endpoint rules
     * when the arm currently faces a transit conduit, air, emitter, or unloaded neighbor.
     */
    public static CompoundTag transportPipe(TransportPipeBlockEntity pipe, @Nullable ServerLevel sl,
                                            Direction dir, boolean allowed) {
        CompoundTag view = new CompoundTag();
        view.putBoolean("locked", !allowed);
        if (!allowed) return view;
        view.putString("medium", pipe.medium().id());
        if (pipe.medium() == PipeMedium.ITEM) {
            view.putInt("rate", pipe.tier().itemBatchSize());
            view.putInt("interval", pipe.tier().itemIntervalTicks());
        } else {
            view.putInt("rate", pipe.tier().ratePerTick());
        }
        var cfg = pipe.connectorConfig(dir);
        var ov = pipe.sideOverride(dir);
        boolean activeEndpoint = sl != null && pipe.isLiveDeviceEndpoint(sl, dir, false);
        if (ov == PipeSideOverride.DISABLED) {
            view.putString("side", dir.getName());
            view.putString("sideMode", ov.getSerializedName());
        } else if (activeEndpoint) {
            view.putString("side", dir.getName());
            view.putString("sideMode", ov.getSerializedName());
            boolean hasRules = ov == PipeSideOverride.EXTRACT
                    || ov == PipeSideOverride.INSERT
                    || !cfg.isDefault();
            if (hasRules) {
                view.putBoolean("connector", true);
                view.putInt("priority", cfg.priority());
                view.putString("dist", cfg.distribution().getSerializedName());
                view.putString("redstone", cfg.redstoneMode().getSerializedName());
                view.putBoolean("filterWl", cfg.filterWhitelist());
                view.putInt("filterCount", cfg.filterIds().size());
            }
        }
        return view;
    }
}
