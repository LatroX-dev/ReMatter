package dev.latrox.rematter.compat.jade;

import dev.latrox.rematter.client.SubstanceLabels;
import dev.latrox.rematter.client.StatusText;
import dev.latrox.rematter.client.SubstanceNames;
import dev.latrox.rematter.content.MachineBlock;
import dev.latrox.rematter.content.MachineBlockEntity;
import dev.latrox.rematter.content.MachinePortBlock;
import dev.latrox.rematter.content.MachinePortMode;
import dev.latrox.rematter.content.MatterCableBlock;
import dev.latrox.rematter.content.IndustrialStructure;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import snownee.jade.api.Accessor;
import snownee.jade.api.BlockAccessor;
import snownee.jade.api.IBlockComponentProvider;
import snownee.jade.api.ITooltip;
import snownee.jade.api.IWailaClientRegistration;
import snownee.jade.api.config.IPluginConfig;
import snownee.jade.api.view.ClientViewGroup;
import snownee.jade.api.view.EnergyView;
import snownee.jade.api.view.FluidView;
import snownee.jade.api.view.IClientExtensionProvider;
import snownee.jade.api.view.ItemView;
import snownee.jade.api.view.ProgressView;
import snownee.jade.api.view.ViewGroup;

/** Kept separate so dedicated servers never resolve Jade's tooltip implementation. */
final class JadeClient {
    private JadeClient() {}

    static void register(IWailaClientRegistration registration) {
        registration.registerBlockComponent(new StatusTooltip(), MachineBlock.class);
        registration.registerBlockComponent(new StatusTooltip(), dev.latrox.rematter.content.PassiveGeneratorPartBlock.class);
        registration.registerBlockComponent(new CableTooltip(), MatterCableBlock.class);
        registration.registerBlockComponent(new PortTooltip(), MachinePortBlock.class);
        registration.registerBlockComponent(new EnergyCubeTooltip(), dev.latrox.rematter.energy.EnergyCubeBlock.class);
        registration.registerBlockComponent(new AccessPointTooltip(), dev.latrox.rematter.content.WirelessAccessPointBlock.class);
        registration.registerBlockComponent(new EmitterTooltip(), dev.latrox.rematter.content.MatterLevelEmitterBlock.class);
        registration.registerBlockComponent(new MonitorTooltip(), dev.latrox.rematter.content.MatterMonitorBlock.class);
        registration.registerBlockComponent(new ChemicalTankTooltip(), dev.latrox.rematter.content.ChemicalTankBlock.class);
        registration.registerBlockComponent(new EntangledLinkTooltip(), dev.latrox.rematter.primal.EntangledLinkBlock.class);
        registration.registerBlockComponent(new DimensionalLinkTooltip(), dev.latrox.rematter.primal.DimensionalEntangledLinkBlock.class);
        registration.registerBlockComponent(new SpatialAnchorTooltip(), dev.latrox.rematter.content.SpatialAnchorBlock.class);
        registration.registerBlockComponent(new CableRelayTooltip(), dev.latrox.rematter.content.MatterCableRelayBlock.class);
        registration.registerBlockComponent(new TransportPipeTooltip(), dev.latrox.rematter.content.TransportPipeBlock.class);
        registration.registerBlockComponent(new PipeValveTooltip(), dev.latrox.rematter.content.PipeValveBlock.class);
        registration.registerBlockComponent(new CellTransferTooltip(), dev.latrox.rematter.celltransfer.CellTransferStationBlock.class);
        registration.registerBlockComponent(new StorageBinTooltip(), dev.latrox.rematter.content.StorageBinBlock.class);
        registration.registerBlockComponent(new FluidPumpTooltip(), dev.latrox.rematter.content.FluidPumpBlock.class);
        registration.registerBlockComponent(new ChargingPadTooltip(), dev.latrox.rematter.content.ChargingPadBlock.class);
        registration.registerBlockComponent(new MatterVoidTooltip(), dev.latrox.rematter.content.MatterVoidBlock.class);
        registration.registerItemStorageClient(new EmptyView<ItemStack, ItemView>(ReMatterJadePlugin.ITEMS));
        registration.registerFluidStorageClient(new EmptyView<FluidView.Data, FluidView>(ReMatterJadePlugin.FLUIDS));
        registration.registerEnergyStorageClient(new EmptyView<EnergyView.Data, EnergyView>(ReMatterJadePlugin.ENERGY));
        registration.registerProgressClient(new EmptyView<ProgressView.Data, ProgressView>(ReMatterJadePlugin.PROGRESS));
    }

    private static final class CableTooltip implements IBlockComponentProvider {
        @Override public Identifier getUid() { return ReMatterJadePlugin.CABLE; }
        @Override public void appendTooltip(ITooltip tooltip, BlockAccessor accessor, IPluginConfig config) {
            if (!(accessor.getBlockState().getBlock() instanceof MatterCableBlock cable)) return;
            tooltip.add(Component.translatable("jade.rematter.cable_channels").withStyle(ChatFormatting.AQUA));
            tooltip.add(Component.translatable("jade.rematter.cable_limit", cable.tier().networkLimit()).withStyle(ChatFormatting.AQUA));
            if (accessor.getServerData().contains(AuxiliaryDataProviders.CABLE_KEY)) {
                int mask = accessor.getServerData().getCompoundOrEmpty(AuxiliaryDataProviders.CABLE_KEY).getIntOr("blockedMask", 0);
                if (mask != 0) {
                    var sides = new java.util.ArrayList<String>();
                    for (net.minecraft.core.Direction d : net.minecraft.core.Direction.values()) {
                        if ((mask & (1 << d.get3DDataValue())) != 0) {
                            sides.add(Component.translatable("direction.rematter." + d.getName()).getString());
                        }
                    }
                    if (!sides.isEmpty()) {
                        tooltip.add(Component.translatable("jade.rematter.cable_blocked_sides", String.join(", ", sides))
                                .withStyle(ChatFormatting.GOLD));
                    }
                }
            }
            if (accessor.showDetails()) {
                tooltip.add(Component.translatable("jade.rematter.cable_connections", MatterCableBlock.connections(accessor.getBlockState())));
                tooltip.add(Component.translatable("jade.rematter.cable_disconnect_hint").withStyle(ChatFormatting.GRAY));
                tooltip.add(Component.translatable("jade.rematter.cable_limit_hint").withStyle(ChatFormatting.GRAY));
                tooltip.add(Component.translatable("jade.rematter.cable_activity_hint").withStyle(ChatFormatting.GRAY));
            }
        }
    }

    private static final class PortTooltip implements IBlockComponentProvider {
        @Override public Identifier getUid() { return ReMatterJadePlugin.PORT; }
        @Override public void appendTooltip(ITooltip tooltip, BlockAccessor accessor, IPluginConfig config) {
            var state = accessor.getBlockState();
            if (!state.getValue(MachinePortBlock.FORMED)) {
                tooltip.add(Component.translatable("jade.rematter.port_unformed").withStyle(ChatFormatting.GRAY));
                return;
            }
            tooltip.add(Component.translatable("port.rematter.mode_message", state.getValue(MachinePortBlock.MODE).label()));
            if (accessor.showDetails()) tooltip.add(Component.translatable("jade.rematter.port_change_hint").withStyle(ChatFormatting.GRAY));
        }
    }

    private record EmptyView<T, V>(Identifier uid) implements IClientExtensionProvider<T, V> {
        @Override public Identifier getUid() { return uid; }
        @Override public List<ClientViewGroup<V>> getClientGroups(Accessor<?> accessor, List<ViewGroup<T>> groups) { return List.of(); }
    }

    private static final class StatusTooltip implements IBlockComponentProvider {
        @Override public Identifier getUid() { return ReMatterJadePlugin.STATUS; }
        @Override
        public void appendTooltip(ITooltip tooltip, BlockAccessor accessor, IPluginConfig config) {
            if (!accessor.getServerData().contains(MachineDataProvider.DATA_KEY)) return;
            CompoundTag data = accessor.getServerData().getCompoundOrEmpty(MachineDataProvider.DATA_KEY);
            if (data.getBooleanOr("locked", true)) {
                tooltip.add(Component.translatable("message.rematter.private_machine").withStyle(ChatFormatting.GRAY));
                return;
            }
            String customName = data.getStringOr("customName", "");
            if (!customName.isEmpty()) {
                tooltip.add(Component.literal(customName).withStyle(ChatFormatting.AQUA));
            }
            tooltip.add(StatusText.of(data.getStringOr("status", "idle"), data.getIntOr("staleOrders", 0), data.getIntOr("heldOrders", 0)));
            if (data.getBooleanOr("anchorInstalled", false)) {
                boolean active = data.getBooleanOr("anchorActive", false);
                tooltip.add(Component.translatable(active ? "jade.rematter.anchor_active" : "jade.rematter.anchor_inactive",
                        data.getIntOr("anchorForced", 0), data.getIntOr("anchorTotal", 0), data.getIntOr("anchorMax", 16))
                        .withStyle(active ? ChatFormatting.AQUA : ChatFormatting.GOLD));
            }
            if(data.getLongOr("target",0)>0)tooltip.add(Component.translatable(data.getBooleanOr("targetNetwork",false)
                    ?"screen.rematter.target_network_count":"screen.rematter.target_local_count",
                    data.getLongOr("targetStock",-1)<0?"?":dev.latrox.rematter.client.Quantities.number(data.getLongOr("targetStock",0)),
                    dev.latrox.rematter.client.Quantities.number(data.getLongOr("target",0))));
            if(data.getIntOr("laneCapacity",1)>1)tooltip.add(Component.translatable("screen.rematter.parallel_state",data.getIntOr("lanes",0),data.getIntOr("laneCapacity",1)));
            if (accessor.showDetails() && accessor.getBlockEntity() instanceof MachineBlockEntity machine
                    && MachinePortMode.configurable(machine.kind())) {
                // A side that can never be a connection names its reason instead of a role.
                var side = MachinePortMode.Side.local(accessor.getBlockState().getValue(MachineBlock.FACING), accessor.getHitResult().getDirection());
                var closed = dev.latrox.rematter.content.PortSides.closed(machine.kind(), side);
                tooltip.add(closed != null ? Component.translatable("port.rematter.closed." + closed.name().toLowerCase(java.util.Locale.ROOT)).withStyle(ChatFormatting.GRAY)
                        : Component.translatable("port.rematter.mode_message", machine.portMode(side).label()));
            }
            var machineKind = accessor.getBlockState().getBlock() instanceof MachineBlock block ? block.kind()
                    : accessor.getBlockState().getBlock() instanceof dev.latrox.rematter.content.PassiveGeneratorPartBlock part ? part.baseKind() : null;
            boolean industrial = machineKind != null && IndustrialStructure.isIndustrial(machineKind);
            if (data.getBooleanOr("energyMatrix", false)) {
                long mEnergy = data.getLongOr("matrixEnergy", 0L);
                long mCap = data.getLongOr("matrixCapacity", 0L);
                tooltip.add(Component.translatable("jade.rematter.energy",
                        dev.latrox.rematter.client.Quantities.compact(mEnergy),
                        dev.latrox.rematter.client.Quantities.compact(mCap)).withStyle(ChatFormatting.GOLD));
                long inRate = data.getLongOr("matrixInRate", 0L);
                long outRate = data.getLongOr("matrixOutRate", 0L);
                long maxRate = data.getLongOr("matrixTransferRate", 0L);
                if (inRate > 0 || outRate > 0) {
                    tooltip.add(Component.translatable("jade.rematter.matrix_flow",
                            dev.latrox.rematter.client.Quantities.compact(inRate),
                            dev.latrox.rematter.client.Quantities.compact(outRate)).withStyle(ChatFormatting.AQUA));
                }
                if (maxRate > 0) {
                    tooltip.add(Component.translatable("jade.rematter.cube_rate",
                            dev.latrox.rematter.client.Quantities.compact(maxRate)).withStyle(ChatFormatting.GRAY));
                }
            }
            if (data.getBooleanOr("energyReactor", false)) {
                long rEnergy = data.getLongOr("reactorEnergy", 0L);
                long rCap = data.getLongOr("reactorCapacity", 0L);
                tooltip.add(Component.translatable("jade.rematter.energy",
                        dev.latrox.rematter.client.Quantities.compact(rEnergy),
                        dev.latrox.rematter.client.Quantities.compact(rCap)).withStyle(ChatFormatting.GOLD));
                long gen = data.getLongOr("reactorGenRate", 0L);
                if (gen > 0L) {
                    tooltip.add(Component.translatable("jade.rematter.energy_rate_gen",
                            dev.latrox.rematter.client.Quantities.compact(gen)).withStyle(ChatFormatting.GREEN));
                }
                int flux = data.getIntOr("reactorFlux", 0);
                String mode = data.getStringOr("reactorFuelMode", "crystal");
                boolean cooled = data.getBooleanOr("reactorCooled", false);
                tooltip.add(Component.translatable(cooled ? "jade.rematter.reactor_status_cooled" : "jade.rematter.reactor_status",
                        Component.translatable("screen.rematter.energy_reactor.mode." + mode),
                        flux / 10).withStyle(cooled ? ChatFormatting.AQUA : ChatFormatting.GOLD));
            }
            if (machineKind == dev.latrox.rematter.content.MachineKind.PRIMAL_REACTOR && data.contains("primalStability")) {
                int stab = data.getIntOr("primalStability", 0);
                int maxStab = data.getIntOr("primalMaxStability", 0);
                tooltip.add(Component.translatable("jade.rematter.primal_stability", stab / 10, maxStab / 10)
                        .withStyle(maxStab > 0 ? ChatFormatting.LIGHT_PURPLE : ChatFormatting.GOLD));
            }
            if (industrial && data.getIntOr("structureWidth", 0) > 0) {
                tooltip.add(Component.translatable("screen.rematter.structure_size", data.getIntOr("structureWidth", 0),
                        data.getIntOr("structureDepth", 0), data.getIntOr("structureHeight", 0)).withStyle(ChatFormatting.AQUA));
                if (accessor.showDetails() && data.getIntOr("structureColumns", 0) > 0) {
                    tooltip.add(Component.translatable("screen.rematter.structure_columns", data.getIntOr("structureColumns", 0)));
                    if (machineKind != dev.latrox.rematter.content.MachineKind.ENERGY_MATRIX
                            && machineKind != dev.latrox.rematter.content.MachineKind.ENERGY_REACTOR) {
                        tooltip.add(Component.translatable("screen.rematter.structure_speed", data.getIntOr("structureRate", 0)));
                    }
                    if (machineKind == dev.latrox.rematter.content.MachineKind.INDUSTRIAL_PREPARATOR) {
                        tooltip.add(Component.translatable("screen.rematter.structure_precision", data.getIntOr("separation", 0)));
                    } else if (machineKind == dev.latrox.rematter.content.MachineKind.ENERGY_MATRIX) {
                        tooltip.add(Component.translatable("jade.rematter.module_count", data.getIntOr("chambers", 0), Component.translatable("block.rematter.energy_matrix_cell")));
                        tooltip.add(Component.translatable("jade.rematter.module_count", data.getIntOr("coils", 0), Component.translatable("block.rematter.energy_matrix_provider")));
                    } else if (machineKind == dev.latrox.rematter.content.MachineKind.ENERGY_REACTOR) {
                        tooltip.add(Component.translatable("jade.rematter.module_count", data.getIntOr("chambers", 0), Component.translatable("block.rematter.reactor_fuel_core")));
                        tooltip.add(Component.translatable("jade.rematter.module_count", data.getIntOr("coils", 0), Component.translatable("block.rematter.reactor_induction_coil")));
                    } else {
                        int field = machineKind == dev.latrox.rematter.content.MachineKind.TRANSMUTATION_REACTOR
                                ? data.getIntOr("coils", 0) + data.getIntOr("chambers", 0)
                                : data.getIntOr("coils", 0);
                        tooltip.add(Component.translatable("screen.rematter.structure_field", field));
                        tooltip.add(Component.translatable("screen.rematter.structure_room", dev.latrox.rematter.client.Quantities.number(16_000L * data.getIntOr("chambers", 0))));
                    }
                    if (machineKind == dev.latrox.rematter.content.MachineKind.INDUSTRIAL_PREPARATOR) {
                        String[][] modules = {{"grinding", "grinding_unit"}, {"mixing", "mixing_basin"}, {"separation", "separation_unit"}};
                        for (var module : modules) {
                            int count = data.getIntOr(module[0], 0);
                            if (count > 0) tooltip.add(Component.translatable("jade.rematter.module_count", count, Component.translatable("block.rematter." + module[1])));
                        }
                    } else if (machineKind == dev.latrox.rematter.content.MachineKind.TRANSMUTATION_REACTOR) {
                        tooltip.add(Component.translatable("jade.rematter.module_count", data.getIntOr("chambers", 0), Component.translatable("block.rematter.particle_emitter")));
                        tooltip.add(Component.translatable("jade.rematter.module_count", data.getIntOr("coils", 0), Component.translatable("block.rematter.field_coil")));
                    } else if (machineKind == dev.latrox.rematter.content.MachineKind.PRIMAL_REACTOR) {
                        tooltip.add(Component.translatable("jade.rematter.module_count", data.getIntOr("chambers", 0), Component.translatable("block.rematter.primal_condenser_core")));
                        tooltip.add(Component.translatable("jade.rematter.module_count", data.getIntOr("coils", 0), Component.translatable("block.rematter.particle_emitter")));
                    } else if (machineKind != dev.latrox.rematter.content.MachineKind.ENERGY_MATRIX
                            && machineKind != dev.latrox.rematter.content.MachineKind.ENERGY_REACTOR) {
                        tooltip.add(Component.translatable("jade.rematter.module_count", data.getIntOr("chambers", 0), Component.translatable("block.rematter.reaction_chamber")));
                        tooltip.add(Component.translatable("jade.rematter.module_count", data.getIntOr("coils", 0), Component.translatable("block.rematter.field_coil")));
                    }
                }
            }
            String structureDiagnostic = data.getStringOr("structureDiagnostic", "none");
            if (industrial && !structureDiagnostic.equals("none") && !structureDiagnostic.equals("ready")
                    && !structureDiagnostic.equals(data.getStringOr("status", "idle")))
                tooltip.add(Component.translatable("status.rematter." + structureDiagnostic).withStyle(ChatFormatting.GOLD));
            if (data.getBooleanOr("hasEnergy", data.getBooleanOr("processes", false))) {
                tooltip.add(Component.translatable("jade.rematter.energy",
                        dev.latrox.rematter.client.Quantities.number(data.getIntOr("energy", 0)),
                        dev.latrox.rematter.client.Quantities.number(data.getIntOr("energyCapacity", 0))));
                long rate = data.getLongOr("energyRate", 0);
                if (rate > 0) {
                    boolean generator = data.getBooleanOr("generator", false);
                    tooltip.add(Component.translatable(generator ? "jade.rematter.energy_rate_gen" : "jade.rematter.energy_rate_draw",
                            dev.latrox.rematter.client.Quantities.number(rate))
                            .withStyle(generator ? ChatFormatting.GREEN : ChatFormatting.GOLD));
                }
            }
            if (accessor.showDetails()) {
                int spd = data.getIntOr("speedUpgrades", 0);
                int eff = data.getIntOr("efficiencyUpgrades", 0);
                if (spd > 0 || eff > 0) {
                    tooltip.add(Component.translatable("jade.rematter.upgrades",
                            spd, dev.latrox.rematter.content.MachineEnergyPolicy.MAX_UPGRADES,
                            eff, dev.latrox.rematter.content.MachineEnergyPolicy.MAX_UPGRADES)
                            .withStyle(ChatFormatting.AQUA));
                }
            }
            if (data.getBooleanOr("pressureInstalled", false)) {
                tooltip.add(Component.translatable("jade.rematter.pressure_installed").withStyle(ChatFormatting.AQUA));
            }
            if (data.getBooleanOr("enrichmentInstalled", false)) {
                tooltip.add(Component.translatable("jade.rematter.enrichment_installed").withStyle(ChatFormatting.AQUA));
            }
            if (data.contains("leachingMode")) {
                var mode = dev.latrox.rematter.content.OreProcessing.LeachingMode.load(data.getStringOr("leachingMode", "off"));
                tooltip.add(Component.translatable("screen.rematter.leaching_mode." + mode.id())
                        .withStyle(mode == dev.latrox.rematter.content.OreProcessing.LeachingMode.OFF
                                ? ChatFormatting.GRAY : ChatFormatting.AQUA));
            }
            if(data.getIntOr("cellBays",0)==6) {
                tooltip.add(Component.translatable("screen.rematter.drive_cells",data.getIntOr("cellsInstalled",0)).withStyle(ChatFormatting.AQUA));
                if(data.getBooleanOr("cellUnreadable",false))tooltip.add(Component.translatable("screen.rematter.drive_blocked").withStyle(ChatFormatting.GOLD));
            }
            long capacity = data.getLongOr("capacity", 0);
            if (!data.getStringOr("storageSource", "none").equals("none"))
                tooltip.add(Component.translatable("screen.rematter.source_" + data.getStringOr("storageSource", "none")).withStyle(ChatFormatting.AQUA));
            if (capacity > 0) tooltip.add(Component.translatable("jade.rematter.matter", data.getLongOr("matter", 0), capacity));
            int duration = data.getIntOr("duration", 0);
            if (duration > 0) tooltip.add(Component.translatable("jade.rematter.progress", data.getIntOr("progress", 0), duration));
            if (data.getIntOr("fluidAmount", 0) > 0) {
                tooltip.add(Component.translatable("jade.rematter.fluid", SubstanceNames.fluid(data.getStringOr("fluidId", "")),
                        data.getIntOr("fluidAmount", 0)));
            }
            tooltip.add(Component.translatable(data.getBooleanOr("automation", false)
                    ? "screen.rematter.automation_on" : "screen.rematter.automation_off").withStyle(ChatFormatting.GRAY));
            int shown = Math.clamp(data.getIntOr("shown", 0), 0, MachineDataProvider.DETAIL_ROWS);
            for (int i = 0; i < shown; i++) {
                CompoundTag entry = data.getCompoundOrEmpty("entry" + i);
                boolean known = entry.getBooleanOr("known", false);
                tooltip.add(Component.translatable("jade.rematter.substance", matterName(entry, known), SubstanceNames.phase(entry.getStringOr("phase", "")),
                        entry.getLongOr("amount", 0)).withStyle(known ? ChatFormatting.AQUA : ChatFormatting.GOLD));
            }
            int remaining = data.getIntOr("substances", 0) - shown;
            if (shown > 0 && remaining > 0) tooltip.add(Component.translatable("jade.rematter.more_substances", remaining).withStyle(ChatFormatting.GRAY));
        }

        private static Component matterName(CompoundTag entry, boolean known) {
            String id = entry.getStringOr("id", "");
            Component name = SubstanceNames.substance(id, entry.getStringOr("phase", ""), known);
            return known ? SubstanceLabels.withSymbol(id, name) : name;
        }
    }

    private static final class EnergyCubeTooltip implements IBlockComponentProvider {
        @Override public Identifier getUid() { return ReMatterJadePlugin.ENERGY_CUBE; }
        @Override public void appendTooltip(ITooltip tooltip, BlockAccessor accessor, IPluginConfig config) {
            if (!accessor.getServerData().contains(AuxiliaryDataProviders.CUBE_KEY)) return;
            CompoundTag data = accessor.getServerData().getCompoundOrEmpty(AuxiliaryDataProviders.CUBE_KEY);
            if (data.getBooleanOr("locked", true)) {
                tooltip.add(Component.translatable("message.rematter.private_machine").withStyle(ChatFormatting.GRAY));
                return;
            }
            tooltip.add(Component.translatable("jade.rematter.energy",
                    dev.latrox.rematter.client.Quantities.number(data.getLongOr("energy", 0L)),
                    dev.latrox.rematter.client.Quantities.number(data.getLongOr("capacity", 0L))));
            tooltip.add(Component.translatable("jade.rematter.cube_rate",
                    dev.latrox.rematter.client.Quantities.number(data.getIntOr("rate", 0))).withStyle(ChatFormatting.AQUA));
            String flow = data.getStringOr("flow", "none");
            if (!flow.equals("none")) {
                tooltip.add(Component.translatable("jade.rematter.cube_flow." + flow)
                        .withStyle(flow.equals("in") ? ChatFormatting.GREEN : ChatFormatting.GOLD));
            }
            String sideMode = data.getStringOr("sideMode", "");
            if (!sideMode.isEmpty()) {
                tooltip.add(Component.translatable("port.rematter.mode_message",
                        Component.translatable("screen.rematter.energy_cube.mode." + sideMode)).withStyle(ChatFormatting.GRAY));
            }
        }
    }

    private static final class AccessPointTooltip implements IBlockComponentProvider {
        @Override public Identifier getUid() { return ReMatterJadePlugin.ACCESS_POINT; }
        @Override public void appendTooltip(ITooltip tooltip, BlockAccessor accessor, IPluginConfig config) {
            if (!accessor.getServerData().contains(AuxiliaryDataProviders.ACCESS_POINT_KEY)) return;
            CompoundTag data = accessor.getServerData().getCompoundOrEmpty(AuxiliaryDataProviders.ACCESS_POINT_KEY);
            if (data.getBooleanOr("locked", true)) {
                tooltip.add(Component.translatable("message.rematter.private_machine").withStyle(ChatFormatting.GRAY));
                return;
            }
            String customName = data.getStringOr("customName", "");
            if (!customName.isEmpty()) {
                tooltip.add(Component.literal(customName).withStyle(ChatFormatting.AQUA));
            }
            boolean powered = data.getBooleanOr("powered", false);
            boolean matterReady = data.getBooleanOr("matterReady", false);
            String status = powered ? (matterReady ? "ready" : "missing_network") : "missing_power";
            tooltip.add(StatusText.of(status, 0, 0));
            tooltip.add(Component.translatable("jade.rematter.energy",
                    dev.latrox.rematter.client.Quantities.number(data.getIntOr("energy", 0)),
                    dev.latrox.rematter.client.Quantities.number(data.getIntOr("capacity", 0))));
            if (data.getBooleanOr("dimensional", false)) {
                tooltip.add(Component.translatable("jade.rematter.wireless_dimensional").withStyle(ChatFormatting.AQUA));
            } else {
                tooltip.add(Component.translatable("jade.rematter.wireless_range",
                        data.getIntOr("range", 0), data.getIntOr("boosters", 0)).withStyle(ChatFormatting.AQUA));
            }
            if (data.getBooleanOr("anchorActive", false)) {
                tooltip.add(Component.translatable("jade.rematter.anchor_loaded_single").withStyle(ChatFormatting.AQUA));
            }
            if (accessor.showDetails()) {
                tooltip.add(Component.translatable("jade.rematter.energy_rate_draw",
                        dev.latrox.rematter.client.Quantities.number(data.getIntOr("drain", 0))).withStyle(ChatFormatting.GRAY));
            }
        }
    }

    private static final class EmitterTooltip implements IBlockComponentProvider {
        @Override public Identifier getUid() { return ReMatterJadePlugin.EMITTER; }
        @Override public void appendTooltip(ITooltip tooltip, BlockAccessor accessor, IPluginConfig config) {
            if (!accessor.getServerData().contains(AuxiliaryDataProviders.EMITTER_KEY)) return;
            CompoundTag data = accessor.getServerData().getCompoundOrEmpty(AuxiliaryDataProviders.EMITTER_KEY);
            if (data.getBooleanOr("locked", true)) {
                tooltip.add(Component.translatable("message.rematter.private_machine").withStyle(ChatFormatting.GRAY));
                return;
            }
            boolean emitting = data.getBooleanOr("emitting", false);
            boolean ready = data.getBooleanOr("networkReady", false);
            tooltip.add(StatusText.of(emitting ? "emitting" : (ready ? "ready" : "missing_network"), 0, 0));
            String mode = data.getStringOr("sensorMode", "substance");
            String op = data.getBooleanOr("below", false) ? "<" : "≥";
            long thresh = data.getLongOr("threshold", 0);
            long obs = data.getLongOr("stock", 0);
            boolean hyst = data.getBooleanOr("hysteresis", false);
            long reset = data.getLongOr("resetThreshold", 0);
            if (!"substance".equals(mode)) {
                Component modeName = Component.translatable("screen.rematter.level_emitter.sensor." + mode);
                String rf = data.getStringOr("resourceFilter", "");
                if (!rf.isEmpty() && ("fluid_level".equals(mode) || "gas_level".equals(mode))) {
                    modeName = Component.literal(modeName.getString() + " (" + rf + ")");
                }
                String unit = switch (mode) {
                    case "energy_percent" -> "%";
                    case "primal_stock" -> " Ur";
                    case "fluid_level" -> " mB";
                    case "gas_level" -> " u";
                    default -> "";
                };
                tooltip.add(Component.translatable("jade.rematter.emitter_rule", modeName, op,
                        dev.latrox.rematter.client.Quantities.number(thresh) + unit).withStyle(ChatFormatting.AQUA));
                if (hyst) {
                    tooltip.add(Component.translatable("jade.rematter.emitter_hysteresis",
                            dev.latrox.rematter.client.Quantities.number(reset) + unit).withStyle(ChatFormatting.GOLD));
                }
                tooltip.add(Component.translatable("jade.rematter.emitter_stock",
                        dev.latrox.rematter.client.Quantities.number(obs) + unit).withStyle(ChatFormatting.GRAY));
            } else {
                String targetId = data.getStringOr("targetId", "");
                if (!targetId.isEmpty()) {
                    String phase = data.getStringOr("targetPhase", "solid");
                    Component name = SubstanceLabels.withSymbol(targetId, SubstanceNames.substance(targetId, phase, true));
                    tooltip.add(Component.translatable("jade.rematter.emitter_rule", name, op,
                            dev.latrox.rematter.client.Quantities.number(thresh) + " u").withStyle(ChatFormatting.AQUA));
                    if (hyst) {
                        tooltip.add(Component.translatable("jade.rematter.emitter_hysteresis",
                                dev.latrox.rematter.client.Quantities.number(reset) + " u").withStyle(ChatFormatting.GOLD));
                    }
                    tooltip.add(Component.translatable("jade.rematter.emitter_stock",
                            dev.latrox.rematter.client.Quantities.number(obs) + " u").withStyle(ChatFormatting.GRAY));
                } else {
                    tooltip.add(Component.translatable("jade.rematter.emitter_unset").withStyle(ChatFormatting.GRAY));
                }
            }
        }
    }

    private static final class MonitorTooltip implements IBlockComponentProvider {
        @Override public Identifier getUid() { return ReMatterJadePlugin.MONITOR; }
        @Override public void appendTooltip(ITooltip tooltip, BlockAccessor accessor, IPluginConfig config) {
            if (!accessor.getServerData().contains(AuxiliaryDataProviders.MONITOR_KEY)) return;
            CompoundTag data = accessor.getServerData().getCompoundOrEmpty(AuxiliaryDataProviders.MONITOR_KEY);
            if (data.getBooleanOr("locked", true)) {
                tooltip.add(Component.translatable("message.rematter.private_machine").withStyle(ChatFormatting.GRAY));
                return;
            }
            String customName = data.getStringOr("customName", "");
            if (!customName.isEmpty()) tooltip.add(Component.literal(customName).withStyle(ChatFormatting.AQUA));
            String mode = data.getStringOr("mode", "substance");
            tooltip.add(Component.translatable("screen.rematter.matter_monitor.mode." + mode).withStyle(ChatFormatting.GOLD));
            if (!data.getBooleanOr("ready", false)) {
                tooltip.add("quantum_energy".equals(mode) ? Component.translatable("screen.rematter.matter_monitor.no_quantum")
                        : StatusText.of("missing_network", 0, 0));
                return;
            }
            long p = data.getLongOr("p", 0L), s = data.getLongOr("s", 0L), t = data.getLongOr("t", 0L);
            switch (mode) {
                case "substance" -> {
                    String id = data.getStringOr("targetId", "");
                    if (!id.isEmpty()) {
                        Component name = SubstanceLabels.withSymbol(id, SubstanceNames.substance(id, data.getStringOr("targetPhase", "solid"), true));
                        tooltip.add(Component.literal(name.getString() + ": " + dev.latrox.rematter.client.Quantities.number(p)).withStyle(ChatFormatting.AQUA));
                    }
                }
                case "quantum_energy" -> {
                    tooltip.add(Component.literal(data.getStringOr("networkName", "")).withStyle(ChatFormatting.AQUA));
                    tooltip.add(Component.translatable("jade.rematter.quantum_energy",
                            dev.latrox.rematter.client.Quantities.compact(p), dev.latrox.rematter.client.Quantities.compact(s),
                            (t > 0 ? "+" : "") + dev.latrox.rematter.client.Quantities.compact(t)).withStyle(ChatFormatting.GOLD));
                }
                case "network_energy" -> tooltip.add(Component.translatable("jade.rematter.energy",
                        dev.latrox.rematter.client.Quantities.compact(p), dev.latrox.rematter.client.Quantities.compact(s)).withStyle(ChatFormatting.GOLD));
                case "reactor_flux" -> tooltip.add(Component.literal((p / 10L) + "% · +" + dev.latrox.rematter.client.Quantities.compact(t) + " FE/t").withStyle(ChatFormatting.GREEN));
                case "network_status" -> tooltip.add(Component.literal(p + "/" + s + " active · " + t + " stalled").withStyle(t > 0 ? ChatFormatting.GOLD : ChatFormatting.GREEN));
            }
        }
    }

    private static final class ChemicalTankTooltip implements IBlockComponentProvider {
        @Override public Identifier getUid() { return ReMatterJadePlugin.CHEMICAL_TANK; }
        @Override public void appendTooltip(ITooltip tooltip, BlockAccessor accessor, IPluginConfig config) {
            if (!accessor.getServerData().contains(AuxiliaryDataProviders.CHEMICAL_TANK_KEY)) return;
            CompoundTag data = accessor.getServerData().getCompoundOrEmpty(AuxiliaryDataProviders.CHEMICAL_TANK_KEY);
            if (data.getBooleanOr("locked", true)) {
                tooltip.add(Component.translatable("message.rematter.private_machine").withStyle(ChatFormatting.GRAY));
                return;
            }
            String customName = data.getStringOr("customName", "");
            if (!customName.isEmpty()) tooltip.add(Component.literal(customName).withStyle(ChatFormatting.AQUA));
            tooltip.add(Component.translatable("screen.rematter.chemical_tank.mode." + data.getStringOr("mode", "buffer")).withStyle(ChatFormatting.GRAY));
            String id = data.getStringOr("subId", "");
            String contentId = data.getStringOr("contentId", "");
            long amount = data.getLongOr("amount", 0L);
            long cap = data.getLongOr("capacity", 64_000L);
            if (!id.isEmpty() && amount > 0L) {
                Component name = SubstanceLabels.withSymbol(id, SubstanceNames.substance(id, data.getStringOr("subPhase", "liquid"), true));
                String kindTag = Component.translatable("screen.rematter.chemical_tank.kind.matter").getString();
                tooltip.add(Component.literal(name.getString() + " [" + kindTag + "] · "
                                + dev.latrox.rematter.client.Quantities.number(amount) + " / "
                                + dev.latrox.rematter.client.Quantities.number(cap) + " u")
                        .withStyle(ChatFormatting.AQUA));
            } else if ((!contentId.isEmpty() || data.contains("fluid")) && amount > 0L) {
                String label = contentId;
                boolean isFluid = contentId.startsWith("fluid:") || data.contains("fluid");
                if (data.contains("fluid") && accessor.getLevel() != null) {
                    var decoded = net.neoforged.neoforge.transfer.fluid.FluidResource.CODEC.parse(
                            accessor.getLevel().registryAccess().createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE),
                            data.get("fluid")).result();
                    if (decoded.isPresent() && !decoded.get().isEmpty()) {
                        label = dev.latrox.rematter.content.ChemicalTankBlockEntity.fluidDisplayName(decoded.get()).getString();
                    }
                } else if (isFluid) {
                    var fid = Identifier.tryParse(contentId.substring(6));
                    if (fid != null && net.minecraft.core.registries.BuiltInRegistries.FLUID.containsKey(fid)) {
                        var fluid = net.minecraft.core.registries.BuiltInRegistries.FLUID.getValue(fid);
                        if (fluid != net.minecraft.world.level.material.Fluids.EMPTY) {
                            label = net.neoforged.neoforge.transfer.fluid.FluidResource.of(fluid).getHoverName().getString();
                        }
                    }
                } else if (contentId.startsWith("chem:")) {
                    label = contentId.substring(5);
                }
                String kindTag = Component.translatable(isFluid
                        ? "screen.rematter.chemical_tank.kind.fluid"
                        : "screen.rematter.chemical_tank.kind.chemical").getString();
                String unit = isFluid ? " mB" : " u";
                tooltip.add(Component.literal(label + " [" + kindTag + "] · "
                                + dev.latrox.rematter.client.Quantities.number(amount) + " / "
                                + dev.latrox.rematter.client.Quantities.number(cap) + unit)
                        .withStyle(isFluid ? ChatFormatting.BLUE : ChatFormatting.AQUA));
            } else {
                tooltip.add(Component.translatable("screen.rematter.chemical_tank.empty").withStyle(ChatFormatting.GRAY));
            }
            if (data.getBooleanOr("voidExcess", false)) {
                tooltip.add(Component.translatable("screen.rematter.chemical_tank.void_excess.on").withStyle(ChatFormatting.GOLD));
            }
            String sideMode = data.getStringOr("sideMode", "");
            if (!sideMode.isEmpty() && accessor.showDetails()) {
                tooltip.add(Component.translatable("port.rematter.mode_message",
                        Component.translatable("port.rematter.mode." + sideMode)).withStyle(ChatFormatting.GRAY));
            }
        }
    }

    private static final class EntangledLinkTooltip implements IBlockComponentProvider {
        @Override public Identifier getUid() { return ReMatterJadePlugin.ENTANGLED_LINK; }
        @Override public void appendTooltip(ITooltip tooltip, BlockAccessor accessor, IPluginConfig config) {
            if (!accessor.getServerData().contains(AuxiliaryDataProviders.LINK_KEY)) return;
            CompoundTag data = accessor.getServerData().getCompoundOrEmpty(AuxiliaryDataProviders.LINK_KEY);
            if (data.getBooleanOr("locked", true)) {
                tooltip.add(Component.translatable("message.rematter.private_machine").withStyle(ChatFormatting.GRAY));
                return;
            }
            String customName = data.getStringOr("customName", "");
            if (!customName.isEmpty()) tooltip.add(Component.literal(customName).withStyle(ChatFormatting.AQUA));
            String state = data.getStringOr("state", "unpaired");
            int dist = data.getIntOr("distance", 0);
            if (state.equals("paired")) {
                tooltip.add(Component.translatable("screen.rematter.wrench_hud.link_paired", dist).withStyle(ChatFormatting.GREEN));
            } else if (state.equals("inactive")) {
                tooltip.add(Component.translatable("screen.rematter.wrench_hud.link_inactive", dist).withStyle(ChatFormatting.GOLD));
            } else {
                tooltip.add(Component.translatable("screen.rematter.wrench_hud.link_unpaired").withStyle(ChatFormatting.GRAY));
            }
        }
    }

    private static final class DimensionalLinkTooltip implements IBlockComponentProvider {
        @Override public Identifier getUid() { return ReMatterJadePlugin.DIMENSIONAL_LINK; }
        @Override public void appendTooltip(ITooltip tooltip, BlockAccessor accessor, IPluginConfig config) {
            if (!accessor.getServerData().contains(AuxiliaryDataProviders.DIMENSIONAL_LINK_KEY)) return;
            CompoundTag data = accessor.getServerData().getCompoundOrEmpty(AuxiliaryDataProviders.DIMENSIONAL_LINK_KEY);
            if (data.getBooleanOr("locked", true)) {
                tooltip.add(Component.translatable("message.rematter.private_machine").withStyle(ChatFormatting.GRAY));
                return;
            }
            String customName = data.getStringOr("customName", "");
            if (!customName.isEmpty()) tooltip.add(Component.literal(customName).withStyle(ChatFormatting.AQUA));
            String state = data.getStringOr("state", "unpaired");
            if (state.equals("paired")) {
                tooltip.add(Component.translatable("screen.rematter.dimensional_link.state_linked").withStyle(ChatFormatting.GREEN));
            } else if (state.equals("inactive")) {
                tooltip.add(Component.translatable("screen.rematter.dimensional_link.state_remote_unloaded").withStyle(ChatFormatting.GOLD));
            } else {
                tooltip.add(Component.translatable("screen.rematter.dimensional_link.state_unpaired").withStyle(ChatFormatting.GRAY));
            }
            String peerDim = data.getStringOr("peerDim", "");
            if (!peerDim.isEmpty()) {
                var pos = net.minecraft.core.BlockPos.of(data.getLongOr("peerPos", 0L));
                String dimLabel = dev.latrox.rematter.content.CustomNames.shortDimensionLabel(peerDim);
                tooltip.add(Component.literal((dimLabel.isEmpty() ? "Overworld" : dimLabel)
                        + " (" + pos.getX() + ", " + pos.getY() + ", " + pos.getZ() + ")").withStyle(ChatFormatting.GRAY));
            }
            if (data.getBooleanOr("anchorActive", false)) {
                tooltip.add(Component.translatable("jade.rematter.anchor_loaded_single").withStyle(ChatFormatting.AQUA));
            }
        }
    }

    private static final class SpatialAnchorTooltip implements IBlockComponentProvider {
        @Override public Identifier getUid() { return ReMatterJadePlugin.SPATIAL_ANCHOR; }
        @Override public void appendTooltip(ITooltip tooltip, BlockAccessor accessor, IPluginConfig config) {
            if (!accessor.getServerData().contains(AuxiliaryDataProviders.SPATIAL_ANCHOR_KEY)) return;
            CompoundTag data = accessor.getServerData().getCompoundOrEmpty(AuxiliaryDataProviders.SPATIAL_ANCHOR_KEY);
            if (data.getBooleanOr("locked", true)) {
                tooltip.add(Component.translatable("message.rematter.private_machine").withStyle(ChatFormatting.GRAY));
                return;
            }
            String customName = data.getStringOr("customName", "");
            if (!customName.isEmpty()) tooltip.add(Component.literal(customName).withStyle(ChatFormatting.AQUA));
            boolean active = data.getBooleanOr("active", false);
            tooltip.add(Component.translatable("screen.rematter.spatial_anchor.reason." + data.getStringOr("reason", "idle"))
                    .withStyle(active ? ChatFormatting.GREEN : ChatFormatting.GOLD));
            tooltip.add(Component.translatable("jade.rematter.anchor_active",
                    data.getIntOr("forced", 0), data.getIntOr("total", 0), data.getIntOr("max", 32))
                    .withStyle(active ? ChatFormatting.AQUA : ChatFormatting.GRAY));
            tooltip.add(Component.translatable("jade.rematter.energy",
                    dev.latrox.rematter.client.Quantities.number(data.getIntOr("energy", 0)),
                    dev.latrox.rematter.client.Quantities.number(data.getIntOr("capacity", 0))));
        }
    }

    private static final class CableRelayTooltip implements IBlockComponentProvider {
        @Override public Identifier getUid() { return ReMatterJadePlugin.CABLE_RELAY; }
        @Override public void appendTooltip(ITooltip tooltip, BlockAccessor accessor, IPluginConfig config) {
            if (!accessor.getServerData().contains(AuxiliaryDataProviders.CABLE_RELAY_KEY)) return;
            CompoundTag data = accessor.getServerData().getCompoundOrEmpty(AuxiliaryDataProviders.CABLE_RELAY_KEY);
            if (data.getBooleanOr("locked", true)) {
                tooltip.add(Component.translatable("message.rematter.private_machine").withStyle(ChatFormatting.GRAY));
                return;
            }
            String customName = data.getStringOr("customName", "");
            if (!customName.isEmpty()) tooltip.add(Component.literal(customName).withStyle(ChatFormatting.AQUA));
            boolean open = data.getBooleanOr("open", true);
            tooltip.add(Component.translatable(open ? "screen.rematter.cable_relay.state_open" : "screen.rematter.cable_relay.state_closed")
                    .withStyle(open ? ChatFormatting.GREEN : ChatFormatting.GOLD));
            String direction = data.getStringOr("direction", "bidirectional");
            if (direction.equals("one_way")) {
                tooltip.add(Component.translatable("screen.rematter.cable_relay.flow_endpoints",
                        Component.translatable("direction.rematter." + data.getStringOr("inSide", "south")),
                        Component.translatable("direction.rematter." + data.getStringOr("outSide", "north")))
                        .withStyle(ChatFormatting.GREEN));
            } else {
                tooltip.add(Component.translatable("screen.rematter.cable_relay.direction.bidirectional")
                        .withStyle(ChatFormatting.AQUA));
            }
            tooltip.add(Component.translatable("screen.rematter.cable_relay.channel." + data.getStringOr("channel", "both"))
                    .withStyle(ChatFormatting.AQUA));
            if (data.getBooleanOr("filterActive", false)) {
                boolean wl = data.getBooleanOr("whitelist", false);
                int count = data.getIntOr("filterCount", 0);
                tooltip.add(Component.translatable("jade.rematter.cable_relay_filter",
                        Component.translatable(wl ? "screen.rematter.cable_relay.filter_whitelist"
                                : "screen.rematter.cable_relay.filter_blacklist"),
                        count).withStyle(ChatFormatting.GOLD));
            }
        }
    }

    private static final class TransportPipeTooltip implements IBlockComponentProvider {
        @Override public Identifier getUid() { return ReMatterJadePlugin.TRANSPORT_PIPE; }
        @Override public void appendTooltip(ITooltip tooltip, BlockAccessor accessor, IPluginConfig config) {
            if (!accessor.getServerData().contains(AuxiliaryDataProviders.TRANSPORT_PIPE_KEY)) return;
            CompoundTag data = accessor.getServerData().getCompoundOrEmpty(AuxiliaryDataProviders.TRANSPORT_PIPE_KEY);
            if (data.getBooleanOr("locked", true)) {
                tooltip.add(Component.translatable("message.rematter.private_machine").withStyle(ChatFormatting.GRAY));
                return;
            }
            String medium = data.getStringOr("medium", "fluid");
            int rate = data.getIntOr("rate", 1_000);
            if ("item".equals(medium)) {
                int interval = Math.max(1, data.getIntOr("interval", 20));
                int perSec = (rate * 20) / interval;
                tooltip.add(Component.translatable("jade.rematter.pipe_rate.item",
                        dev.latrox.rematter.client.Quantities.number(rate),
                        dev.latrox.rematter.client.Quantities.number(interval),
                        dev.latrox.rematter.client.Quantities.number(perSec)).withStyle(ChatFormatting.AQUA));
            } else {
                tooltip.add(Component.translatable("jade.rematter.pipe_rate." + medium,
                        dev.latrox.rematter.client.Quantities.number(rate)).withStyle(ChatFormatting.AQUA));
            }
            String side = data.getStringOr("side", "");
            String sideMode = data.getStringOr("sideMode", "auto");
            if (!side.isEmpty()) {
                tooltip.add(Component.translatable("port.rematter.pipe_side_mode",
                        Component.translatable("direction.rematter." + side),
                        Component.translatable("port.rematter.pipe_mode." + sideMode)).withStyle(ChatFormatting.GRAY));
            }
            if (data.getBooleanOr("connector", false)) {
                int prio = data.getIntOr("priority", 0);
                String dist = data.getStringOr("dist", "round_robin");
                if (prio != 0 || !"round_robin".equals(dist) || "extract".equals(sideMode)) {
                    String prioTxt = (prio > 0 ? "+" : "") + prio;
                    tooltip.add(Component.translatable("jade.rematter.pipe_connector.routing",
                            Component.translatable("screen.rematter.pipe_connector.dist." + dist),
                            prioTxt).withStyle(ChatFormatting.AQUA));
                }
                String rs = data.getStringOr("redstone", "ignored");
                if (!"ignored".equals(rs)) {
                    tooltip.add(Component.translatable("jade.rematter.pipe_connector.redstone",
                            Component.translatable("screen.rematter.redstone." + rs)).withStyle(ChatFormatting.GOLD));
                }
                int fCnt = data.getIntOr("filterCount", 0);
                boolean fWl = data.getBooleanOr("filterWl", false);
                if (fCnt > 0 || fWl) {
                    tooltip.add(Component.translatable("jade.rematter.cable_relay_filter",
                            Component.translatable(fWl ? "screen.rematter.pipe_valve.filter_whitelist"
                                    : "screen.rematter.pipe_valve.filter_blacklist"),
                            fCnt).withStyle(ChatFormatting.GOLD));
                }
            }
        }
    }

    private static final class PipeValveTooltip implements IBlockComponentProvider {
        @Override public Identifier getUid() { return ReMatterJadePlugin.PIPE_VALVE; }
        @Override public void appendTooltip(ITooltip tooltip, BlockAccessor accessor, IPluginConfig config) {
            if (!accessor.getServerData().contains(AuxiliaryDataProviders.PIPE_VALVE_KEY)) return;
            CompoundTag data = accessor.getServerData().getCompoundOrEmpty(AuxiliaryDataProviders.PIPE_VALVE_KEY);
            if (data.getBooleanOr("locked", true)) {
                tooltip.add(Component.translatable("message.rematter.private_machine").withStyle(ChatFormatting.GRAY));
                return;
            }
            String customName = data.getStringOr("customName", "");
            if (!customName.isEmpty()) tooltip.add(Component.literal(customName).withStyle(ChatFormatting.AQUA));
            boolean open = data.getBooleanOr("open", true);
            tooltip.add(Component.translatable(open ? "screen.rematter.pipe_valve.state_open" : "screen.rematter.pipe_valve.state_closed")
                    .withStyle(open ? ChatFormatting.GREEN : ChatFormatting.GOLD));
            String direction = data.getStringOr("direction", "bidirectional");
            if (direction.equals("one_way")) {
                tooltip.add(Component.translatable("screen.rematter.pipe_valve.flow_endpoints",
                        Component.translatable("direction.rematter." + data.getStringOr("inSide", "south")),
                        Component.translatable("direction.rematter." + data.getStringOr("outSide", "north")))
                        .withStyle(ChatFormatting.GREEN));
            } else {
                tooltip.add(Component.translatable("screen.rematter.pipe_valve.direction.bidirectional")
                        .withStyle(ChatFormatting.AQUA));
            }
            int limit = data.getIntOr("rateLimit", 0);
            if (limit > 0) {
                tooltip.add(Component.translatable("jade.rematter.pipe_valve_rate",
                        dev.latrox.rematter.client.Quantities.compact(limit)).withStyle(ChatFormatting.AQUA));
            }
            int count = data.getIntOr("filterCount", 0);
            boolean wl = data.getBooleanOr("whitelist", false);
            if (count > 0 || wl) {
                tooltip.add(Component.translatable("jade.rematter.cable_relay_filter",
                        Component.translatable(wl ? "screen.rematter.pipe_valve.filter_whitelist"
                                : "screen.rematter.pipe_valve.filter_blacklist"),
                        count).withStyle(ChatFormatting.GOLD));
            }
        }
    }

    private static final class CellTransferTooltip implements IBlockComponentProvider {
        @Override public Identifier getUid() { return ReMatterJadePlugin.CELL_TRANSFER_STATION; }
        @Override public void appendTooltip(ITooltip tooltip, BlockAccessor accessor, IPluginConfig config) {
            if (!accessor.getServerData().contains(AuxiliaryDataProviders.STATION_KEY)) return;
            CompoundTag data = accessor.getServerData().getCompoundOrEmpty(AuxiliaryDataProviders.STATION_KEY);
            if (data.getBooleanOr("locked", true)) {
                tooltip.add(Component.translatable("message.rematter.private_machine").withStyle(ChatFormatting.GRAY));
                return;
            }
            tooltip.add(Component.translatable("screen.rematter.transfer.status." + data.getStringOr("status", "insert_cells"))
                    .withStyle(ChatFormatting.AQUA));
            if (data.getBooleanOr("srcInstalled", false)) {
                tooltip.add(Component.translatable("jade.rematter.transfer_source",
                        dev.latrox.rematter.client.Quantities.number(data.getLongOr("srcAmount", 0)),
                        dev.latrox.rematter.client.Quantities.number(data.getLongOr("srcCapacity", 0))).withStyle(ChatFormatting.GRAY));
            }
            if (data.getBooleanOr("dstInstalled", false)) {
                tooltip.add(Component.translatable("jade.rematter.transfer_target",
                        dev.latrox.rematter.client.Quantities.number(data.getLongOr("dstAmount", 0)),
                        dev.latrox.rematter.client.Quantities.number(data.getLongOr("dstCapacity", 0))).withStyle(ChatFormatting.GRAY));
            }
        }
    }

    private static final class StorageBinTooltip implements IBlockComponentProvider {
        @Override public Identifier getUid() { return ReMatterJadePlugin.STORAGE_BIN; }
        @Override public void appendTooltip(ITooltip tooltip, BlockAccessor accessor, IPluginConfig config) {
            if (!accessor.getServerData().contains(AuxiliaryDataProviders.STORAGE_BIN_KEY)) return;
            CompoundTag data = accessor.getServerData().getCompoundOrEmpty(AuxiliaryDataProviders.STORAGE_BIN_KEY);
            if (data.getBooleanOr("locked", true)) {
                tooltip.add(Component.translatable("message.rematter.private_machine").withStyle(ChatFormatting.GRAY));
                return;
            }
            String customName = data.getStringOr("customName", "");
            if (!customName.isEmpty()) tooltip.add(Component.literal(customName).withStyle(ChatFormatting.AQUA));
            int count = data.getIntOr("count", 0);
            int cap = data.getIntOr("capacity", 0);
            String itemId = data.getStringOr("itemId", "");
            if (!itemId.isEmpty()) {
                Identifier parsed = Identifier.tryParse(itemId);
                Component itemName = parsed != null && net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(parsed)
                        ? new ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(parsed)).getHoverName()
                        : Component.literal(itemId);
                tooltip.add(Component.translatable("jade.rematter.storage_bin.stored",
                        itemName,
                        dev.latrox.rematter.client.Quantities.number(count),
                        dev.latrox.rematter.client.Quantities.number(cap)).withStyle(ChatFormatting.GREEN));
            } else {
                tooltip.add(Component.translatable("jade.rematter.storage_bin.empty",
                        dev.latrox.rematter.client.Quantities.number(cap)).withStyle(ChatFormatting.GRAY));
            }
            boolean lock = data.getBooleanOr("lockFilter", false);
            boolean voidOv = data.getBooleanOr("voidOverflow", false);
            if (lock || voidOv) {
                String flags = (lock ? Component.translatable("screen.rematter.storage_bin.lock.on").getString() : "")
                        + (lock && voidOv ? " · " : "")
                        + (voidOv ? Component.translatable("screen.rematter.storage_bin.void.on").getString() : "");
                tooltip.add(Component.translatable("jade.rematter.storage_bin.flags", flags).withStyle(ChatFormatting.GOLD));
            }
        }
    }

    private static final class FluidPumpTooltip implements IBlockComponentProvider {
        @Override public Identifier getUid() { return ReMatterJadePlugin.FLUID_PUMP; }
        @Override public void appendTooltip(ITooltip tooltip, BlockAccessor accessor, IPluginConfig config) {
            if (!accessor.getServerData().contains(AuxiliaryDataProviders.FLUID_PUMP_KEY)) return;
            CompoundTag data = accessor.getServerData().getCompoundOrEmpty(AuxiliaryDataProviders.FLUID_PUMP_KEY);
            if (data.getBooleanOr("locked", true)) {
                tooltip.add(Component.translatable("message.rematter.private_machine").withStyle(ChatFormatting.GRAY));
                return;
            }
            String customName = data.getStringOr("customName", "");
            if (!customName.isEmpty()) tooltip.add(Component.literal(customName).withStyle(ChatFormatting.AQUA));
            String st = data.getStringOr("status", "idle");
            tooltip.add(Component.translatable("screen.rematter.fluid_pump.status." + st)
                    .withStyle("pumping".equals(st) ? ChatFormatting.GREEN : ChatFormatting.GOLD));
            int fAmt = data.getIntOr("fluidAmt", 0);
            int fCap = data.getIntOr("fluidCap", 0);
            String fId = data.getStringOr("fluidId", "");
            if (fAmt > 0 && !fId.isEmpty()) {
                Identifier parsed = Identifier.tryParse(fId);
                Component fName = parsed != null && net.minecraft.core.registries.BuiltInRegistries.FLUID.containsKey(parsed)
                        ? net.minecraft.core.registries.BuiltInRegistries.FLUID.getValue(parsed).getFluidType().getDescription()
                        : Component.literal(fId);
                tooltip.add(Component.translatable("jade.rematter.fluid_pump.buffer",
                        fName,
                        dev.latrox.rematter.client.Quantities.number(fAmt),
                        dev.latrox.rematter.client.Quantities.number(fCap)).withStyle(ChatFormatting.AQUA));
            } else {
                tooltip.add(Component.translatable("jade.rematter.fluid_pump.empty",
                        dev.latrox.rematter.client.Quantities.number(fCap)).withStyle(ChatFormatting.GRAY));
            }
            tooltip.add(Component.translatable("jade.rematter.energy",
                    dev.latrox.rematter.client.Quantities.number(data.getIntOr("energy", 0)),
                    dev.latrox.rematter.client.Quantities.number(data.getIntOr("energyCap", 0))).withStyle(ChatFormatting.GOLD));
            int depth = data.getIntOr("intakeDepth", 0);
            if (depth > 0) {
                tooltip.add(Component.translatable("jade.rematter.fluid_pump.intake", depth).withStyle(ChatFormatting.GRAY));
            }
            tooltip.add(Component.translatable(data.getBooleanOr("replaceDrained", true)
                    ? "screen.rematter.fluid_pump.fill_cobble" : "screen.rematter.fluid_pump.fill_air")
                    .withStyle(ChatFormatting.GRAY));
        }
    }

    private static final class ChargingPadTooltip implements IBlockComponentProvider {
        @Override public Identifier getUid() { return ReMatterJadePlugin.CHARGING_PAD; }
        @Override public void appendTooltip(ITooltip tooltip, BlockAccessor accessor, IPluginConfig config) {
            if (!accessor.getServerData().contains(AuxiliaryDataProviders.CHARGING_PAD_KEY)) return;
            CompoundTag data = accessor.getServerData().getCompoundOrEmpty(AuxiliaryDataProviders.CHARGING_PAD_KEY);
            if (data.getBooleanOr("locked", true)) {
                tooltip.add(Component.translatable("message.rematter.private_machine").withStyle(ChatFormatting.GRAY));
                return;
            }
            String customName = data.getStringOr("customName", "");
            if (!customName.isEmpty()) tooltip.add(Component.literal(customName).withStyle(ChatFormatting.AQUA));
            boolean active = data.getBooleanOr("active", false);
            tooltip.add(Component.translatable(active ? "jade.rematter.charging_pad.active" : "jade.rematter.charging_pad.idle")
                    .withStyle(active ? ChatFormatting.GREEN : ChatFormatting.GRAY));
            tooltip.add(Component.translatable("jade.rematter.energy",
                    dev.latrox.rematter.client.Quantities.compact(data.getIntOr("energy", 0)),
                    dev.latrox.rematter.client.Quantities.compact(data.getIntOr("capacity", 0))).withStyle(ChatFormatting.GOLD));
        }
    }

    private static final class MatterVoidTooltip implements IBlockComponentProvider {
        @Override public Identifier getUid() { return ReMatterJadePlugin.MATTER_VOID; }
        @Override public void appendTooltip(ITooltip tooltip, BlockAccessor accessor, IPluginConfig config) {
            if (!accessor.getServerData().contains(AuxiliaryDataProviders.MATTER_VOID_KEY)) return;
            CompoundTag data = accessor.getServerData().getCompoundOrEmpty(AuxiliaryDataProviders.MATTER_VOID_KEY);
            if (data.getBooleanOr("locked", true)) {
                tooltip.add(Component.translatable("message.rematter.private_machine").withStyle(ChatFormatting.GRAY));
                return;
            }
            String customName = data.getStringOr("customName", "");
            if (!customName.isEmpty()) tooltip.add(Component.literal(customName).withStyle(ChatFormatting.AQUA));
            boolean paused = data.getBooleanOr("paused", false);
            tooltip.add(Component.translatable(paused ? "jade.rematter.matter_void.paused" : "jade.rematter.matter_void.active")
                    .withStyle(paused ? ChatFormatting.GOLD : ChatFormatting.GREEN));
            boolean wl = data.getBooleanOr("whitelist", false);
            int cnt = data.getIntOr("filterCount", 0);
            tooltip.add(Component.translatable("jade.rematter.matter_void.voided",
                    dev.latrox.rematter.client.Quantities.compact(data.getLongOr("voided", 0L)),
                    Component.translatable(wl ? "screen.rematter.matter_void.whitelist" : "screen.rematter.matter_void.blacklist"))
                    .withStyle(ChatFormatting.GOLD));
            if (cnt > 0) {
                tooltip.add(Component.translatable("jade.rematter.cable_relay_filter",
                        Component.translatable(wl ? "screen.rematter.pipe_valve.filter_whitelist" : "screen.rematter.pipe_valve.filter_blacklist"),
                        cnt).withStyle(ChatFormatting.GRAY));
            }
        }
    }
}
