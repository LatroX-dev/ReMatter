package dev.latrox.rematter.content;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

/**
 * Coordinates the on-disk sections of one machine for the duration of a save or load.
 * The block entity handles lifecycle resets and preserves unsupported data without re-encoding it.
 */
record MachinePersistence(MachineBlockEntity machine, MachineInventory slots, MachineInstallation installation,
                          MachineOrderControl orders, MachineRedstone redstone, MachineStructureLink structure,
                          MachineExecution execution, MachineEnergyBuffer energy) {
    void save(ValueOutput output) {
        output.putInt("schema", MachineSchema.VERSION);
        if (slots.preparationRecoveryMask != 0) output.putInt("preparation_recovery_mask", slots.preparationRecoveryMask);
        installation.saveIdentity(output);
        installation.savePorts(output);
        output.putBoolean("network_jobs", orders.networkJobs());
        installation.saveHost(output);
        orders.save(output);
        redstone.save(output);
        installation.saveSound(output);
        structure.save(output);
        machine.extensions().save(output);
        MachineWorkPersistence.saveAnalysis(output, execution.analysis);
        output.store("items", ItemStack.OPTIONAL_CODEC.listOf(), slots.snapshot());
        MachineWorkPersistence.saveProgress(output, machine.work(), machine.networkControlled(), energy);
        machine.fluids().serialize(output.child("tank"));
    }

    /** Called only for a valid inventory, power and tank preview. False keeps the entire input opaque. */
    boolean load(ValueInput input, MachineSchema.Preview preview) {
        installation.loadOwner(input);
        try {
            installation.loadPreferences(input);
            orders.loadSettings(input);
            energy.loadCredit(input);
            redstone.load(input);
            installation.loadSound(input);
        } catch (RuntimeException invalidSettings) {
            return false;
        }
        installation.loadPorts(input);
        orders.loadNetworkMode(input);
        installation.loadHost(input);
        if (!orders.loadControl(input)) return false;
        slots.preparationRecoveryMask = input.getIntOr("preparation_recovery_mask", 0) & 24;
        structure.load(input);
        try {
            machine.extensions().load(input);
        } catch (RuntimeException invalidExtensions) {
            return false;
        }
        execution.analysis = MachineWorkPersistence.loadAnalysis(input);
        // Power capacity and work limits depend on the upgrades in the restored slots.
        slots.restore(preview.items().orElseThrow());
        energy.loadPower(input);
        MachineWorkPersistence.loadProgress(input, machine.work(), machine.networkControlled());
        machine.fluids().deserialize(input.childOrEmpty("tank"));
        return true;
    }
}
