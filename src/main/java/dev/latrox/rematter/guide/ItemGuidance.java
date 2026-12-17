package dev.latrox.rematter.guide;

import dev.latrox.rematter.content.MatterCableBlock;
import dev.latrox.rematter.content.MatterLimits;
import dev.latrox.rematter.content.PipeMedium;
import dev.latrox.rematter.content.PipeTier;
import dev.latrox.rematter.content.PortableEnergyCellTier;
import dev.latrox.rematter.content.PressurizedCanisterTier;
import dev.latrox.rematter.content.PressurizedTankTier;
import dev.latrox.rematter.content.generation.CrystalBurner;
import dev.latrox.rematter.content.generation.PassiveGenerators;
import dev.latrox.rematter.energy.EnergyCubeTier;
import dev.latrox.rematter.energy.EnergyMatrixCellTier;
import dev.latrox.rematter.energy.EnergyMatrixProviderTier;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** One player-facing role, guidance summary, and optional Shift specification table for every ReMatter device and component. */
public final class ItemGuidance {
    public enum Role {
        RESEARCH,
        BREAKDOWN,
        SYNTHESIS,
        REACTION,
        CATALYST,
        PREPARATION,
        HEAT,
        EXTRACTION,
        GENERATOR,
        MATTER_STORAGE,
        TERMINAL,
        MATTER_CELL,
        PRIMAL_CELL,
        FLUID_GAS_STORAGE,
        ENERGY_STORAGE,
        MATTER_CABLE,
        FLUID_TRANSPORT,
        GAS_TRANSPORT,
        ITEM_TRANSPORT,
        ITEM_STORAGE,
        MONITORING,
        LINK,
        MULTIBLOCK_PART,
        STORAGE,
        UPGRADE,
        TOOL,
        COMPONENT;

        public String key() {
            return "tooltip.rematter.role." + name().toLowerCase(Locale.ROOT);
        }
    }

    public record Hint(String key, List<Object> arguments) {
        public Hint {
            arguments = List.copyOf(arguments);
        }

        static Hint of(String key, Object... arguments) {
            return new Hint("tooltip.rematter.guidance." + key, List.of(arguments));
        }

        static Hint detail(String key, Object... arguments) {
            return new Hint("tooltip.rematter.detail." + key, List.of(arguments));
        }
    }

    public record Spec(Role role, List<Hint> hints, List<Hint> shiftDetails) {
        public Spec {
            hints = List.copyOf(hints);
            shiftDetails = List.copyOf(shiftDetails);
        }

        public Spec(Role role, List<Hint> hints) {
            this(role, hints, List.of());
        }
    }

    private static final Map<String, Spec> ITEMS = create();

    private ItemGuidance() {}

    public static Optional<Spec> forItem(String itemId) {
        return Optional.ofNullable(ITEMS.get(itemId));
    }

    public static java.util.Set<String> items() {
        return ITEMS.keySet();
    }

    private static String num(long value) {
        return String.format(Locale.US, "%,d", value);
    }

    private static Map<String, Spec> create() {
        var items = new HashMap<String, Spec>();

        // Core processing & multiblock controllers
        add(items, "analyzer", Role.RESEARCH, "analyzer");
        add(items, "decomposer", Role.BREAKDOWN, "decomposer");
        add(items, "decomposer_reactor_controller", Role.BREAKDOWN, "industrial_decomposer");
        add(items, "material_synthesizer", Role.SYNTHESIS, "synthesizer");
        add(items, "synthesizer_reactor_controller", Role.SYNTHESIS, "industrial_synthesizer");
        add(items, "chemical_processor", Role.REACTION, "reactor");
        add(items, "chemical_reactor_controller", Role.REACTION, "industrial_reactor");
        add(items, "transmutation_reactor_controller", Role.REACTION, "transmutation_reactor");
        add(items, "primal_reactor_controller", Role.REACTION, "primal_reactor");
        add(items, "primal_converter", Role.REACTION, "converter");
        add(items, "material_preparator", Role.PREPARATION, "preparator");
        add(items, "hand_preparator", Role.PREPARATION, "hand_preparator");
        add(items, "preparation_reactor_controller", Role.PREPARATION, "industrial_preparator");
        add(items, "sinter_furnace", Role.HEAT, "sinter_furnace");
        add(items, "atmospheric_collector", Role.EXTRACTION, "atmospheric_collector");
        add(items, "deep_extractor", Role.EXTRACTION, "deep_extractor");

        // Matter storage & terminals
        add(items, "matter_drive", Role.MATTER_STORAGE, "drive");
        add(items, "cell_transfer_station", Role.MATTER_STORAGE, "cell_transfer");
        add(items, "matter_terminal", Role.TERMINAL, "terminal");
        add(items, "wireless_matter_terminal", Role.TERMINAL, "wireless_matter_terminal");

        // Matter & Primal Cells (consistent across every finite, void, and primal cartridge)
        addCell(items, "matter_cell_4m", MatterLimits.CELL_4M);
        addCell(items, "matter_cell_16m", MatterLimits.CELL_16M);
        addCell(items, "matter_cell_64m", MatterLimits.CELL_64M);
        addCell(items, "matter_cell_256m", MatterLimits.CELL_256M);
        items.put("rematter:void_matter_cell", new Spec(Role.MATTER_CELL,
                List.of(Hint.of("void_matter_cell")),
                List.of(Hint.detail("void_matter_cell"))));
        addPrimalCell(items, "primal_cell_16k", 16_000L);
        addPrimalCell(items, "primal_cell_64k", 64_000L);
        addPrimalCell(items, "primal_cell_256k", 256_000L);
        addPrimalCell(items, "primal_cell_1m", 1_000_000L);
        addPrimalCell(items, "primal_cell_4m", 4_000_000L);

        // Energy Storage (Energy Matrix, Energy Cubes, Portable Energy Cells)
        add(items, "energy_matrix_controller", Role.ENERGY_STORAGE, "energy_matrix");
        for (var tier : EnergyCubeTier.values()) {
            items.put("rematter:" + tier.id(), new Spec(Role.ENERGY_STORAGE,
                    List.of(Hint.of("energy_cube")),
                    List.of(Hint.detail("energy_cube", num(tier.capacity()), num(tier.transferRate())))));
        }
        for (var tier : PortableEnergyCellTier.values()) {
            items.put("rematter:" + tier.id(), new Spec(Role.ENERGY_STORAGE,
                    List.of(Hint.of("portable_energy_cell", num(tier.capacity()), num(tier.maxTransfer()))),
                    List.of(Hint.detail("portable_energy_cell"))));
        }

        // Generators (Crystal, Passive & Energy Reactor) — all carry a unified Slot 1 FE charge slot
        items.put("rematter:crystal_generator", new Spec(Role.GENERATOR,
                List.of(Hint.of("generator", num(64_000), num(1_280_000), num(CrystalBurner.STANDARD_RATE), num(MatterLimits.GENERATOR_ENERGY))),
                List.of(Hint.detail("crystal_generator", num(2_048), num(MatterLimits.GENERATOR_ENERGY)))));
        items.put("rematter:industrial_crystal_generator", new Spec(Role.GENERATOR,
                List.of(Hint.of("generator", num(64_000), num(1_280_000), num(CrystalBurner.INDUSTRIAL_RATE), num(MatterLimits.INDUSTRIAL_GENERATOR_ENERGY))),
                List.of(Hint.detail("crystal_generator", num(16_384), num(MatterLimits.INDUSTRIAL_GENERATOR_ENERGY)))));
        items.put("rematter:thermal_gradient_generator", new Spec(Role.GENERATOR,
                List.of(Hint.of("thermal_gradient_generator")),
                List.of(Hint.detail("thermal_gradient_generator", num(MatterLimits.PASSIVE_TIER1_ENERGY), num(PassiveGenerators.TIER1_MAX_PUSH)))));
        items.put("rematter:photovoltaic_generator", new Spec(Role.GENERATOR,
                List.of(Hint.of("photovoltaic_generator")),
                List.of(Hint.detail("photovoltaic_generator", num(MatterLimits.PASSIVE_TIER1_ENERGY), num(PassiveGenerators.TIER1_MAX_PUSH)))));
        items.put("rematter:wind_generator", new Spec(Role.GENERATOR,
                List.of(Hint.of("wind_generator")),
                List.of(Hint.detail("wind_generator", num(MatterLimits.PASSIVE_TIER1_ENERGY), num(PassiveGenerators.TIER1_MAX_PUSH)))));
        items.put("rematter:resonance_generator", new Spec(Role.GENERATOR,
                List.of(Hint.of("resonance_generator")),
                List.of(Hint.detail("resonance_generator",
                        PassiveGenerators.RESONANCE_RANGE,
                        PassiveGenerators.RESONANCE_MAX_RANGE,
                        PassiveGenerators.RESONANCE_BASE_MAX_ORES,
                        PassiveGenerators.resonanceMaxOres(4),
                        num(PassiveGenerators.resonanceMaxOreRate(4)),
                        num(PassiveGenerators.resonanceEndVoidRate(4)),
                        num(MatterLimits.PASSIVE_TIER2_ENERGY),
                        num(PassiveGenerators.TIER2_MAX_PUSH)))));
        items.put("rematter:energy_reactor_controller", new Spec(Role.GENERATOR,
                List.of(Hint.of("energy_reactor")),
                List.of(Hint.detail("energy_reactor"))));

        // Matter & FE Cables (all 4 tiers)
        items.put("rematter:matter_cable", cable(MatterCableBlock.Tier.BASIC));
        items.put("rematter:reinforced_matter_cable", cable(MatterCableBlock.Tier.REINFORCED));
        items.put("rematter:resonant_matter_cable", cable(MatterCableBlock.Tier.RESONANT));
        items.put("rematter:primal_matter_cable", cable(MatterCableBlock.Tier.PRIMAL));

        // Fluid, Gas & Item Pipes (all 4 tiers)
        for (var tier : PipeTier.values()) {
            String rate = num(tier.ratePerTick());
            items.put("rematter:" + tier.blockId(PipeMedium.FLUID), new Spec(Role.FLUID_TRANSPORT,
                    List.of(Hint.of("fluid_pipe", rate)),
                    List.of(Hint.detail("fluid_pipe", rate))));
            items.put("rematter:" + tier.blockId(PipeMedium.GAS), new Spec(Role.GAS_TRANSPORT,
                    List.of(Hint.of("gas_pipe", rate)),
                    List.of(Hint.detail("gas_pipe", rate))));
            String batch = num(tier.itemBatchSize());
            String perSec = num((tier.itemBatchSize() * 20L) / tier.itemIntervalTicks());
            items.put("rematter:" + tier.blockId(PipeMedium.ITEM), new Spec(Role.ITEM_TRANSPORT,
                    List.of(Hint.of("item_pipe", batch, perSec)),
                    List.of(Hint.detail("item_pipe", batch, tier.itemIntervalTicks()))));
        }

        // Fluid & Gas Storage (Pressurized Tanks & Canisters)
        for (var tier : PressurizedTankTier.values()) {
            items.put("rematter:" + tier.id(), new Spec(Role.FLUID_GAS_STORAGE,
                    List.of(Hint.of("pressurized_tank", num(tier.capacity()))),
                    List.of(Hint.detail("pressurized_tank", num(tier.networkRate())))));
        }
        for (var tier : PressurizedCanisterTier.values()) {
            items.put("rematter:" + tier.id(), new Spec(Role.FLUID_GAS_STORAGE,
                    List.of(Hint.of("pressurized_canister", num(tier.capacity()), num(tier.capacity() / 1_000))),
                    List.of(Hint.detail("pressurized_canister"))));
        }

        // Bulk Item Storage (Storage Bins, all 4 tiers)
        for (var tier : dev.latrox.rematter.content.StorageBinTier.values()) {
            items.put("rematter:" + tier.id(), new Spec(Role.ITEM_STORAGE,
                    List.of(Hint.of("storage_bin", num(tier.capacity()))),
                    List.of(Hint.detail("storage_bin", num(tier.ejectBatchSize())))));
        }

        // Utility Logistics Devices
        items.put("rematter:fluid_pump", new Spec(Role.EXTRACTION,
                List.of(Hint.of("fluid_pump")),
                List.of(Hint.detail("fluid_pump"))));
        items.put("rematter:charging_pad", new Spec(Role.ENERGY_STORAGE,
                List.of(Hint.of("charging_pad")),
                List.of(Hint.detail("charging_pad"))));
        items.put("rematter:matter_void", new Spec(Role.STORAGE,
                List.of(Hint.of("matter_void")),
                List.of(Hint.detail("matter_void"))));

        // Monitoring & Sensors
        items.put("rematter:matter_monitor", new Spec(Role.MONITORING,
                List.of(Hint.of("matter_monitor")),
                List.of(Hint.detail("matter_monitor"))));
        items.put("rematter:matter_level_emitter", new Spec(Role.MONITORING,
                List.of(Hint.of("matter_level_emitter")),
                List.of(Hint.detail("matter_level_emitter"))));

        // Network & Logistics
        add(items, "network_interface", Role.LINK, "interface");
        items.put("rematter:pipe_valve", new Spec(Role.LINK,
                List.of(Hint.of("pipe_valve")),
                List.of(Hint.detail("pipe_valve"))));
        items.put("rematter:matter_cable_relay", new Spec(Role.LINK,
                List.of(Hint.of("matter_cable_relay")),
                List.of(Hint.detail("matter_cable_relay"))));
        add(items, "wireless_access_point", Role.LINK, "wireless_access_point");
        for (String id : List.of("quantum_energy_controller", "quantum_energy_connector")) {
            items.put("rematter:" + id, new Spec(Role.LINK, List.of(Hint.of(id)), List.of(Hint.detail(id))));
        }
        add(items, "entangled_link", Role.LINK, "entangled_link");
        add(items, "dimensional_entangled_link", Role.LINK, "dimensional_entangled_link");
        add(items, "spatial_anchor", Role.LINK, "spatial_anchor");

        // Tools & Research Artifacts
        add(items, "matter_wrench", Role.TOOL, "matter_wrench");
        items.put("rematter:configuration_card", new Spec(Role.TOOL,
                List.of(Hint.of("configuration_card")),
                List.of(Hint.detail("configuration_card"))));
        add(items, "security_card", Role.TOOL, "security_card");
        add(items, "automation_pattern", Role.TOOL, "automation_pattern");
        add(items, "guide", Role.RESEARCH, "guide");
        add(items, "research_disk", Role.RESEARCH, "research_disk");
        add(items, "spectrometer_lens", Role.RESEARCH, "spectrometer_lens");
        add(items, "discovery_lens", Role.RESEARCH, "discovery_lens");

        // Catalysts
        add(items, "platinum_catalyst", Role.CATALYST, "platinum_catalyst");
        add(items, "nickel_catalyst", Role.CATALYST, "nickel_catalyst");

        // Upgrades
        add(items, "speed_upgrade", Role.UPGRADE, "speed_upgrade");
        add(items, "efficiency_upgrade", Role.UPGRADE, "efficiency_upgrade");
        add(items, "parallel_upgrade", Role.UPGRADE, "parallel_upgrade");
        add(items, "pressure_module", Role.UPGRADE, "pressure_module");
        add(items, "extraction_focus_upgrade", Role.UPGRADE, "extraction_focus_upgrade");
        add(items, "enrichment_upgrade", Role.UPGRADE, "enrichment_upgrade");
        add(items, "mass_compression_upgrade", Role.UPGRADE, "mass_compression_upgrade");
        add(items, "anchor_upgrade", Role.UPGRADE, "anchor_upgrade");
        add(items, "wireless_booster", Role.UPGRADE, "wireless_booster");
        add(items, "dimensional_card", Role.UPGRADE, "dimensional_card");

        // Technical Components
        add(items, "energy_core", Role.COMPONENT, "energy_core");
        add(items, "bore_core", Role.COMPONENT, "bore_core");
        add(items, "particle_resonator", Role.COMPONENT, "particle_resonator");
        add(items, "primal_matrix_core", Role.COMPONENT, "primal_matrix_core");
        add(items, "resonant_circuit", Role.COMPONENT, "resonant_circuit");
        add(items, "pressure_seal", Role.COMPONENT, "pressure_seal");
        add(items, "display_panel", Role.COMPONENT, "display_panel");
        add(items, "cell_housing", Role.COMPONENT, "cell_housing");
        add(items, "cell_rack", Role.COMPONENT, "cell_rack");
        add(items, "control_circuit", Role.COMPONENT, "control_circuit");
        add(items, "optical_circuit", Role.COMPONENT, "optical_circuit");
        add(items, "machine_frame", Role.COMPONENT, "machine_frame");
        add(items, "diamond_lattice", Role.COMPONENT, "diamond_lattice");
        add(items, "ender_conductor", Role.COMPONENT, "ender_conductor");
        add(items, "netherite_sheath", Role.COMPONENT, "netherite_sheath");
        add(items, "structural_bars", Role.COMPONENT, "structural_bars");

        // Multiblock Components (shells, ports, interior modules)
        add(items, "reactor_casing", Role.MULTIBLOCK_PART, "reactor_shell");
        add(items, "reactor_glass", Role.MULTIBLOCK_PART, "reactor_shell");
        add(items, "machine_port", Role.MULTIBLOCK_PART, "machine_port");
        add(items, "grinding_unit", Role.MULTIBLOCK_PART, "grinding");
        add(items, "mixing_basin", Role.MULTIBLOCK_PART, "mixing");
        add(items, "separation_unit", Role.MULTIBLOCK_PART, "precision");
        items.put("rematter:field_coil", new Spec(Role.MULTIBLOCK_PART, List.of(Hint.of("field", 4, 8))));
        items.put("rematter:reaction_chamber", new Spec(Role.MULTIBLOCK_PART, List.of(Hint.of("room", 16000))));
        add(items, "particle_emitter", Role.MULTIBLOCK_PART, "particle_emitter");
        add(items, "primal_condenser_core", Role.MULTIBLOCK_PART, "primal_condenser_core");
        add(items, "reactor_fuel_core", Role.MULTIBLOCK_PART, "reactor_fuel_core");
        add(items, "reactor_induction_coil", Role.MULTIBLOCK_PART, "reactor_induction_coil");
        add(items, "energy_matrix_casing", Role.MULTIBLOCK_PART, "energy_matrix_shell");
        add(items, "energy_matrix_glass", Role.MULTIBLOCK_PART, "energy_matrix_shell");
        add(items, "energy_matrix_port", Role.MULTIBLOCK_PART, "energy_matrix_shell");
        for (var tier : EnergyMatrixCellTier.values()) {
            items.put("rematter:" + tier.id(), new Spec(Role.MULTIBLOCK_PART,
                    List.of(Hint.of("energy_matrix_cell", num(tier.capacity())))));
        }
        for (var tier : EnergyMatrixProviderTier.values()) {
            items.put("rematter:" + tier.id(), new Spec(Role.MULTIBLOCK_PART,
                    List.of(Hint.of("energy_matrix_provider", num(tier.transferRate())))));
        }
        add(items, "energy_reactor_casing", Role.MULTIBLOCK_PART, "energy_reactor_shell");
        add(items, "energy_reactor_glass", Role.MULTIBLOCK_PART, "energy_reactor_shell");
        add(items, "energy_reactor_port", Role.MULTIBLOCK_PART, "energy_reactor_shell");
        add(items, "transmutation_reactor_casing", Role.MULTIBLOCK_PART, "transmutation_shell");
        add(items, "transmutation_reactor_glass", Role.MULTIBLOCK_PART, "transmutation_shell");
        add(items, "transmutation_machine_port", Role.MULTIBLOCK_PART, "transmutation_shell");
        add(items, "primal_reactor_casing", Role.MULTIBLOCK_PART, "primal_shell");
        add(items, "primal_reactor_glass", Role.MULTIBLOCK_PART, "primal_shell");
        add(items, "primal_machine_port", Role.MULTIBLOCK_PART, "primal_shell");

        // Function-key Matrix Crystals (shared colour language)
        Map.of("ice", Role.RESEARCH, "copper", Role.BREAKDOWN, "leaf", Role.SYNTHESIS, "violet", Role.REACTION,
                "amber", Role.PREPARATION, "ember", Role.HEAT, "blue", Role.LINK, "mint", Role.STORAGE)
                .forEach((colour, role) -> add(items, colour + "_matrix_crystal", role, "key_crystal"));

        return Map.copyOf(items);
    }

    private static Spec cable(MatterCableBlock.Tier tier) {
        return new Spec(Role.MATTER_CABLE,
                List.of(Hint.of("cable_rates", tier.matterRate(), tier.energyRate()), Hint.of("shared_budget")),
                List.of(Hint.detail("matter_cable", num(tier.networkLimit()))));
    }

    private static void addCell(Map<String, Spec> items, String id, long capacity) {
        items.put("rematter:" + id, new Spec(Role.MATTER_CELL,
                List.of(Hint.of("matter_cell", num(capacity), MatterLimits.CELL_TYPES)),
                List.of(Hint.detail("matter_cell"))));
    }

    private static void addPrimalCell(Map<String, Spec> items, String id, long capacity) {
        items.put("rematter:" + id, new Spec(Role.PRIMAL_CELL,
                List.of(Hint.of("primal_cell", num(capacity))),
                List.of(Hint.detail("primal_cell"))));
    }

    private static void add(Map<String, Spec> items, String item, Role role, String key) {
        items.put("rematter:" + item, new Spec(role, List.of(Hint.of(key))));
    }
}
