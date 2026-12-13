package dev.latrox.rematter.compat.jade;

import dev.latrox.rematter.content.IndustrialStructure;
import dev.latrox.rematter.content.MachineBlockEntity;
import dev.latrox.rematter.content.MachineKind;
import dev.latrox.rematter.content.MachineSnapshot;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import snownee.jade.api.BlockAccessor;
import snownee.jade.api.IServerDataProvider;

/** Server-only data collection from a short machine summary; names are sent as IDs and translated by the client. */
final class MachineDataProvider implements IServerDataProvider<BlockAccessor> {
    static final MachineDataProvider INSTANCE = new MachineDataProvider();
    static final String DATA_KEY = "rematter:machine";
    static final int DETAIL_ROWS = 6;
    private MachineDataProvider() {}

    @Override public Identifier getUid() { return ReMatterJadePlugin.STATUS; }

    @Override
    public void appendServerData(CompoundTag data, BlockAccessor accessor) {
        MachineBlockEntity machine = null;
        if (accessor.getBlockEntity() instanceof MachineBlockEntity found) {
            machine = found;
        } else if (accessor.getBlockState().getBlock() instanceof dev.latrox.rematter.content.PassiveGeneratorPartBlock) {
            machine = dev.latrox.rematter.content.PassiveGeneratorPartBlock.baseEntity(
                    accessor.getLevel(), accessor.getPosition(), accessor.getBlockState());
        }
        if (machine == null) return;
        CompoundTag view = new CompoundTag();
        var summary = machine.summaryFor(accessor.getPlayer(), accessor.showDetails() ? DETAIL_ROWS : 0);
        view.putBoolean("locked", summary == null);
        if (summary != null) {
            if (!machine.customName().isEmpty()) view.putString("customName", machine.customName());
            if (machine.hasAnchorUpgrade()) {
                var ast = machine.anchorStatus();
                view.putBoolean("anchorInstalled", true);
                view.putBoolean("anchorActive", ast.active());
                view.putInt("anchorForced", ast.forcedChunks());
                view.putInt("anchorTotal", ast.ownerTotalChunks());
                view.putInt("anchorMax", ast.maxChunks());
            }
            view.putString("status", summary.status());
            if(machine.settings().target()>0) {
                long visibleTargetStock = machine.targetStockFor(accessor.getPlayer());
                view.putLong("target",machine.settings().target());view.putLong("targetStock",visibleTargetStock);
                view.putBoolean("targetNetwork",!machine.settings().targetSubstance().isEmpty());
            }
            view.putInt("lanes",machine.parallelRunning());view.putInt("laneCapacity",machine.parallelCapacity());
            view.putInt("staleOrders", summary.staleOrders());
            view.putInt("heldOrders", summary.heldOrders());
            view.putBoolean("processes", machine.kind().processes());
            view.putBoolean("hasEnergy", (machine.kind().generator() || machine.kind().processes())
                    && !dev.latrox.rematter.content.preparation.PreparationTier.manual(machine.kind()));
            view.putInt("energy", summary.energy());
            view.putInt("energyCapacity", machine.energyCapacity());
            view.putLong("energyRate", machine.currentEnergyRate());
            if (machine.kind().isEnergyMatrix()) {
                view.putBoolean("energyMatrix", true);
                view.putLong("matrixEnergy", machine.matrixEnergy());
                view.putLong("matrixCapacity", machine.matrixCapacity());
                view.putLong("matrixTransferRate", machine.matrixTransferRate());
                view.putLong("matrixInRate", machine.matrixInRate());
                view.putLong("matrixOutRate", machine.matrixOutRate());
                view.putBoolean("matrixAutoOutput", machine.matrixAutoOutput());
            }
            if (machine.kind().isEnergyReactor()) {
                view.putBoolean("energyReactor", true);
                view.putLong("reactorEnergy", machine.reactorEnergy());
                view.putLong("reactorCapacity", machine.reactorCapacity());
                view.putLong("reactorGenRate", machine.reactorGenRate());
                view.putLong("reactorOutRate", machine.reactorOutRate());
                view.putLong("reactorMaxOutRate", machine.reactorMaxOutputRate());
                view.putInt("reactorFlux", machine.reactorFlux());
                view.putString("reactorFuelMode", machine.reactorFuelMode().id());
                view.putBoolean("reactorCooled", machine.reactorCooled());
            }
            if (machine.kind() == MachineKind.PRIMAL_REACTOR) {
                view.putInt("primalStability", machine.primalStability());
                view.putInt("primalMaxStability", machine.primalMaxStability());
            }
            if (dev.latrox.rematter.content.MachineEnergyPolicy.supportsUpgrades(machine.kind())) {
                view.putInt("speedUpgrades", machine.speedUpgradeCount());
                view.putInt("efficiencyUpgrades", machine.efficiencyUpgradeCount());
                if (IndustrialStructure.isIndustrial(machine.kind())) {
                    view.putInt("parallelUpgrades", machine.parallelUpgradeCount());
                }
            }
            view.putBoolean("generator", machine.kind().generator());
            if (machine.kind().synthesis()) view.putBoolean("pressureInstalled", machine.crystallizationTier() >= 2);
            if (machine.kind().decomposition()) {
                if (machine.hasEnrichmentUpgrade()) view.putBoolean("enrichmentInstalled", true);
                if (machine.kind() == MachineKind.INDUSTRIAL_DECOMPOSER) {
                    view.putString("leachingMode", machine.leachingMode().id());
                }
            }
            view.putInt("progress", summary.progress());
            view.putInt("duration", summary.duration());
            view.putLong("matter", summary.used());
            view.putLong("capacity", summary.capacity());
            view.putString("storageSource", summary.storageSource());
            if (machine.kind() == MachineKind.DRIVE) {
                view.putInt("cellBays", summary.cells().size());
                view.putInt("cellsInstalled", (int) summary.cells().stream().filter(MachineSnapshot.CellView::installed).count());
                view.putBoolean("cellUnreadable", summary.cells().stream().anyMatch(cell -> cell.installed() && !cell.readable()));
            }
            var structure = summary.structure();
            boolean industrial = IndustrialStructure.isIndustrial(machine.kind());
            if (industrial && structure.width() > 0) {
                view.putBoolean("industrialPreparator", machine.kind() == MachineKind.INDUSTRIAL_PREPARATOR);
                view.putInt("structureWidth", structure.width());
                view.putInt("structureDepth", structure.depth());
                view.putInt("structureHeight", structure.height());
                view.putInt("structureRate", structure.workRate());
                view.putInt("structureColumns", structure.moduleCount());
                view.putInt("structureSaving", structure.energySavingPercent());
                view.putInt("grinding", structure.grinding());
                view.putInt("mixing", structure.mixing());
                view.putInt("separation", structure.separation());
                view.putInt("coils", structure.coils());
                view.putInt("chambers", structure.chambers());
            }
            if (industrial) view.putString("structureDiagnostic", structure.diagnostic());
            view.putBoolean("automation", summary.automation());
            view.putInt("fluidAmount", summary.fluidAmount());
            view.putString("fluidId", summary.fluidId());
            view.putInt("shown", summary.entries().size());
            view.putInt("substances", summary.types());
            for (int i = 0; i < summary.entries().size(); i++) {
                MachineSnapshot.Entry entry = summary.entries().get(i);
                CompoundTag line = new CompoundTag();
                line.putString("id", entry.id());
                line.putString("phase", entry.phase());
                line.putLong("amount", entry.amount());
                line.putBoolean("known", entry.known());
                view.put("entry" + i, line);
            }
        }
        data.put(DATA_KEY, view);
    }
}
