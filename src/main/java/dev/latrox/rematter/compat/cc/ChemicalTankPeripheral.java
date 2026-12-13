package dev.latrox.rematter.compat.cc;

import dan200.computercraft.api.lua.LuaException;
import dan200.computercraft.api.lua.LuaFunction;
import dan200.computercraft.api.peripheral.IPeripheral;
import dev.latrox.rematter.api.ReMatterApi;
import dev.latrox.rematter.content.ChemicalTankBlockEntity;
import dev.latrox.rematter.content.SecurityMode;
import java.util.Locale;
import net.minecraft.server.level.ServerLevel;
import org.jspecify.annotations.Nullable;

/** Read-only CC:Tweaked peripheral for ReMatter's 1x1 Chemical Buffer Tank. */
public final class ChemicalTankPeripheral implements IPeripheral {
    private final ChemicalTankBlockEntity tank;

    public ChemicalTankPeripheral(ChemicalTankBlockEntity tank) {
        this.tank = tank;
    }

    @Override public String getType() { return "rematter_chemical_tank"; }
    @Override public Object getTarget() { return tank; }

    @Override
    public boolean equals(@Nullable IPeripheral other) {
        return other instanceof ChemicalTankPeripheral p && p.tank == this.tank;
    }

    private void requireAccess() throws LuaException {
        if (!(tank.getLevel() instanceof ServerLevel level) || !level.getServer().isSameThread()
                || tank.isRemoved() || !level.isLoaded(tank.getBlockPos())
                || level.getBlockEntity(tank.getBlockPos()) != tank || tank.locked()
                || tank.securityMode() != SecurityMode.PUBLIC) {
            throw new LuaException("Chemical tank unavailable or not public");
        }
    }

    @LuaFunction(mainThread = true)
    public String getStoredSubstance() throws LuaException {
        requireAccess();
        var key = tank.storedSubstance();
        return key == null ? "" : key.id().toString();
    }

    @LuaFunction(mainThread = true)
    public String getStoredPhase() throws LuaException {
        requireAccess();
        var key = tank.storedSubstance();
        return key == null ? "" : key.phase().name().toLowerCase(Locale.ROOT);
    }

    @LuaFunction(mainThread = true)
    public long getStoredAmount() throws LuaException {
        requireAccess();
        return tank.storedAmount();
    }

    @LuaFunction(mainThread = true)
    public long getCapacity() throws LuaException {
        requireAccess();
        return tank.capacity();
    }

    @LuaFunction(mainThread = true)
    public String getTransferMode() throws LuaException {
        requireAccess();
        return tank.transferMode().id();
    }

    @LuaFunction(mainThread = true)
    public String getFilter() throws LuaException {
        requireAccess();
        return tank.filter().compactString();
    }

    @LuaFunction(mainThread = true)
    public boolean isNetworkReady() throws LuaException {
        requireAccess();
        return ReMatterApi.networkAt((ServerLevel) tank.getLevel(), tank.getBlockPos())
                .map(view -> view.ready()).orElse(false);
    }
}
