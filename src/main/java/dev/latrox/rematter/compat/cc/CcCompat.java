package dev.latrox.rematter.compat.cc;

import com.mojang.logging.LogUtils;
import dan200.computercraft.api.peripheral.PeripheralCapability;
import dev.latrox.rematter.content.ChemicalTankBlockEntity;
import dev.latrox.rematter.content.MachineBlockEntity;
import dev.latrox.rematter.content.MatterMonitorBlockEntity;
import dev.latrox.rematter.content.ModContent;
import dev.latrox.rematter.content.SecurityMode;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import org.slf4j.Logger;

/** Optional CC:Tweaked peripheral capability registration. Exposes PUBLIC ReMatter devices only. */
public final class CcCompat {
    private static final Logger LOGGER = LogUtils.getLogger();

    private CcCompat() {}

    public static void register(IEventBus modBus) {
        modBus.addListener(CcCompat::registerCapabilities);
    }

    private static void registerCapabilities(RegisterCapabilitiesEvent event) {
        try {
            event.registerBlockEntity(
                    PeripheralCapability.get(),
                    ModContent.MACHINE_ENTITY.get(),
                    (MachineBlockEntity machine, net.minecraft.core.Direction side) ->
                            machine.securityMode() != SecurityMode.PUBLIC ? null : new MatterNetworkPeripheral(machine));
            event.registerBlockEntity(
                    PeripheralCapability.get(),
                    ModContent.MATTER_MONITOR_ENTITY.get(),
                    (MatterMonitorBlockEntity monitor, net.minecraft.core.Direction side) ->
                            monitor.securityMode() != SecurityMode.PUBLIC ? null : new MatterNetworkPeripheral(monitor));
            event.registerBlockEntity(
                    PeripheralCapability.get(),
                    ModContent.CHEMICAL_TANK_ENTITY.get(),
                    (ChemicalTankBlockEntity tank, net.minecraft.core.Direction side) ->
                            tank.securityMode() != SecurityMode.PUBLIC ? null : new ChemicalTankPeripheral(tank));
        } catch (LinkageError | RuntimeException incompatible) {
            LOGGER.warn("CC:Tweaked compatibility disabled during capability registration due to incompatible API", incompatible);
        }
    }
}
