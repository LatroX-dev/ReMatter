package dev.latrox.rematter.content;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.energy.*;
import dev.latrox.rematter.celltransfer.*;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.TransparentBlock;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModContent {
    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(ReMatter.MOD_ID);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(ReMatter.MOD_ID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, ReMatter.MOD_ID);
    public static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(Registries.MENU, ReMatter.MOD_ID);
    public static final DeferredRegister<CreativeModeTab> TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, ReMatter.MOD_ID);
    public static final Map<MachineKind, DeferredBlock<MachineBlock>> MACHINES = new EnumMap<>(MachineKind.class);
    public static final Map<IndustrialModuleKind, DeferredBlock<IndustrialModuleBlock>> INDUSTRIAL_MODULES = new EnumMap<>(IndustrialModuleKind.class);
    public static final Map<EnergyCubeTier,DeferredBlock<EnergyCubeBlock>> ENERGY_CUBES=new EnumMap<>(EnergyCubeTier.class);
    public static final Map<EnergyMatrixCellTier, DeferredBlock<EnergyMatrixCellBlock>> ENERGY_MATRIX_CELLS = new EnumMap<>(EnergyMatrixCellTier.class);
    public static final Map<EnergyMatrixProviderTier, DeferredBlock<EnergyMatrixProviderBlock>> ENERGY_MATRIX_PROVIDERS = new EnumMap<>(EnergyMatrixProviderTier.class);
    public static final Map<PressurizedTankTier, DeferredBlock<ChemicalTankBlock>> PRESSURIZED_TANKS = new EnumMap<>(PressurizedTankTier.class);
    public static final Map<PressurizedTankTier, DeferredItem<ChemicalTankItem>> PRESSURIZED_TANK_ITEMS = new EnumMap<>(PressurizedTankTier.class);
    public static final Map<StorageBinTier, DeferredBlock<StorageBinBlock>> STORAGE_BINS = new EnumMap<>(StorageBinTier.class);
    public static final Map<StorageBinTier, DeferredItem<StorageBinItem>> STORAGE_BIN_ITEMS = new EnumMap<>(StorageBinTier.class);
    public static final Map<PressurizedCanisterTier, DeferredItem<PressurizedCanisterItem>> PRESSURIZED_CANISTERS = new EnumMap<>(PressurizedCanisterTier.class);
    public static final Map<PortableEnergyCellTier, DeferredItem<PortableEnergyCellItem>> PORTABLE_ENERGY_CELLS = new EnumMap<>(PortableEnergyCellTier.class);
    public static final Map<PipeTier, DeferredBlock<TransportPipeBlock>> FLUID_PIPES = new EnumMap<>(PipeTier.class);
    public static final Map<PipeTier, DeferredItem<BlockItem>> FLUID_PIPE_ITEMS = new EnumMap<>(PipeTier.class);
    public static final Map<PipeTier, DeferredBlock<TransportPipeBlock>> GAS_PIPES = new EnumMap<>(PipeTier.class);
    public static final Map<PipeTier, DeferredItem<BlockItem>> GAS_PIPE_ITEMS = new EnumMap<>(PipeTier.class);
    public static final Map<PipeTier, DeferredBlock<TransportPipeBlock>> ITEM_PIPES = new EnumMap<>(PipeTier.class);
    public static final Map<PipeTier, DeferredItem<BlockItem>> ITEM_PIPE_ITEMS = new EnumMap<>(PipeTier.class);
    static {
        for (var tier : PressurizedTankTier.values()) {
            var block = BLOCKS.registerBlock(tier.id(), p -> new ChemicalTankBlock(p, tier),
                    p -> p.mapColor(MapColor.METAL).strength(3.5F, 10.0F).sound(SoundType.METAL).noOcclusion()
                            .lightLevel(state -> state.getValue(ChemicalTankBlock.ACTIVE) ? 5 : 0).pushReaction(PushReaction.BLOCK));
            PRESSURIZED_TANKS.put(tier, block);
            PRESSURIZED_TANK_ITEMS.put(tier, ITEMS.registerItem(tier.id(),
                    p -> new ChemicalTankItem(block.get(), p.useBlockDescriptionPrefix())));
        }
        for (var tier : StorageBinTier.values()) {
            var block = BLOCKS.registerBlock(tier.id(), p -> new StorageBinBlock(p, tier),
                    p -> p.mapColor(MapColor.METAL).strength(3.5F, 10.0F).sound(SoundType.METAL).pushReaction(PushReaction.BLOCK));
            STORAGE_BINS.put(tier, block);
            STORAGE_BIN_ITEMS.put(tier, ITEMS.registerItem(tier.id(),
                    p -> new StorageBinItem(block.get(), p.useBlockDescriptionPrefix())));
        }
        for (var tier : PressurizedCanisterTier.values()) {
            PRESSURIZED_CANISTERS.put(tier, ITEMS.registerItem(tier.id(), p -> new PressurizedCanisterItem(p, tier)));
        }
        for (var tier : PortableEnergyCellTier.values()) {
            PORTABLE_ENERGY_CELLS.put(tier, ITEMS.registerItem(tier.id(), p -> new PortableEnergyCellItem(p, tier)));
        }
        for (var tier : PipeTier.values()) {
            String fId = tier.blockId(PipeMedium.FLUID);
            var fBlock = BLOCKS.registerBlock(fId, p -> new TransportPipeBlock(p, PipeMedium.FLUID, tier),
                    p -> p.mapColor(MapColor.NONE).strength(2.0F).sound(SoundType.GLASS).noOcclusion().dynamicShape().pushReaction(PushReaction.BLOCK));
            FLUID_PIPES.put(tier, fBlock);
            FLUID_PIPE_ITEMS.put(tier, ITEMS.registerSimpleBlockItem(fBlock));

            String gId = tier.blockId(PipeMedium.GAS);
            var gBlock = BLOCKS.registerBlock(gId, p -> new TransportPipeBlock(p, PipeMedium.GAS, tier),
                    p -> p.mapColor(MapColor.METAL).strength(2.5F).sound(SoundType.METAL).noOcclusion().dynamicShape().pushReaction(PushReaction.BLOCK));
            GAS_PIPES.put(tier, gBlock);
            GAS_PIPE_ITEMS.put(tier, ITEMS.registerSimpleBlockItem(gBlock));

            String iId = tier.blockId(PipeMedium.ITEM);
            var iBlock = BLOCKS.registerBlock(iId, p -> new TransportPipeBlock(p, PipeMedium.ITEM, tier),
                    p -> p.mapColor(MapColor.NONE).strength(2.0F).sound(SoundType.GLASS).noOcclusion().dynamicShape().pushReaction(PushReaction.BLOCK));
            ITEM_PIPES.put(tier, iBlock);
            ITEM_PIPE_ITEMS.put(tier, ITEMS.registerSimpleBlockItem(iBlock));
        }
        for(var tier:EnergyCubeTier.values()) {
            var block=BLOCKS.registerBlock(tier.id(),p->new EnergyCubeBlock(tier,p),
                    p->p.mapColor(MapColor.METAL).strength(4.0F,12.0F).sound(SoundType.METAL).noOcclusion().pushReaction(PushReaction.BLOCK));
            ENERGY_CUBES.put(tier,block);
            ITEMS.registerItem(tier.id(),p->new EnergyCubeItem(block.get(),p.useBlockDescriptionPrefix()));
        }
        for (var tier : EnergyMatrixCellTier.values()) {
            var block = BLOCKS.registerBlock(tier.id(), p -> new EnergyMatrixCellBlock(tier, p),
                    p -> p.mapColor(MapColor.METAL).strength(6.0F, 24.0F).sound(SoundType.METAL)
                            .lightLevel(s -> tier == EnergyMatrixCellTier.PRIMAL ? 6 : 2).pushReaction(PushReaction.BLOCK));
            ENERGY_MATRIX_CELLS.put(tier, block);
            ITEMS.registerSimpleBlockItem(block);
        }
        for (var tier : EnergyMatrixProviderTier.values()) {
            var block = BLOCKS.registerBlock(tier.id(), p -> new EnergyMatrixProviderBlock(tier, p),
                    p -> p.mapColor(MapColor.METAL).strength(6.0F, 24.0F).sound(SoundType.METAL)
                            .lightLevel(s -> tier == EnergyMatrixProviderTier.PRIMAL ? 6 : 2).pushReaction(PushReaction.BLOCK));
            ENERGY_MATRIX_PROVIDERS.put(tier, block);
            ITEMS.registerSimpleBlockItem(block);
        }
        for (MachineKind kind : MachineKind.values()) {
            var block = BLOCKS.registerBlock(kind.id(), p -> MachineBlock.create(kind, p), p -> {
                p.mapColor(MapColor.METAL).strength(4.0F, 12.0F).sound(SoundType.METAL).lightLevel(state -> {
                    if (IndustrialStructure.isIndustrial(kind)) {
                        if (state.getValue(MachineBlock.ACTIVE)) return 12;
                        return kind == MachineKind.PRIMAL_REACTOR ? 4 : kind == MachineKind.ENERGY_REACTOR ? 3 : 0;
                    }
                    if (!state.getValue(MachineBlock.ACTIVE)) return 0;
                    return switch (kind) {
                        case CRYSTAL_GENERATOR, INDUSTRIAL_CRYSTAL_GENERATOR, SINTER_FURNACE -> 10;
                        case RESONANCE_GENERATOR -> 9;
                        case THERMAL_GRADIENT_GENERATOR -> 7;
                        case WIND_GENERATOR -> 3;
                        case PHOTOVOLTAIC_GENERATOR -> 2;
                        default -> 0;
                    };
                });
                if (kind.passiveGenerator()) p.pushReaction(PushReaction.BLOCK);
                return MachineBlock.occludes(kind) ? p : p.noOcclusion();
            });
            MACHINES.put(kind, block);
            ITEMS.registerSimpleBlockItem(block, p -> p.stacksTo(1));
        }
        for (IndustrialModuleKind kind : IndustrialModuleKind.values()) {
            var block = BLOCKS.registerBlock(kind.id(), p -> new IndustrialModuleBlock(kind, p),
                    p -> p.mapColor(MapColor.METAL).strength(4.0F, 12.0F).sound(SoundType.METAL).noOcclusion()
                            .lightLevel(state -> state.getValue(IndustrialModuleBlock.ACTIVE) ? 12 : 0));
            INDUSTRIAL_MODULES.put(kind, block);
            ITEMS.registerItem(kind.id(), properties -> new IndustrialModuleItem(block.get(),properties.useBlockDescriptionPrefix()));
        }
    }
    public static final DeferredBlock<PassiveGeneratorPartBlock> WIND_GENERATOR_PART = BLOCKS.registerBlock("wind_generator_part",
            p -> PassiveGeneratorPartBlock.create(MachineKind.WIND_GENERATOR, p),
            p -> p.mapColor(MapColor.METAL).strength(4.0F, 12.0F).sound(SoundType.METAL).noOcclusion().randomTicks()
                    .lightLevel(PassiveGeneratorPartBlock::lightEmission).pushReaction(PushReaction.BLOCK));
    public static final DeferredBlock<PassiveGeneratorPartBlock> RESONANCE_GENERATOR_PART = BLOCKS.registerBlock("resonance_generator_part",
            p -> PassiveGeneratorPartBlock.create(MachineKind.RESONANCE_GENERATOR, p),
            p -> p.mapColor(MapColor.METAL).strength(4.0F, 12.0F).sound(SoundType.METAL).noOcclusion().randomTicks()
                    .lightLevel(PassiveGeneratorPartBlock::lightEmission).pushReaction(PushReaction.BLOCK));
    public static final DeferredBlock<CellTransferStationBlock> CELL_TRANSFER_STATION=BLOCKS.registerBlock("cell_transfer_station",CellTransferStationBlock::new,
            p->p.mapColor(MapColor.METAL).strength(4.0F,12.0F).sound(SoundType.METAL).noOcclusion().pushReaction(PushReaction.BLOCK));
    public static final DeferredItem<CellTransferStationItem> CELL_TRANSFER_STATION_ITEM=ITEMS.registerItem("cell_transfer_station",p->new CellTransferStationItem(CELL_TRANSFER_STATION.get(),p.useBlockDescriptionPrefix()));
    public static final DeferredBlock<MatterCableBlock> MATTER_CABLE = BLOCKS.registerBlock("matter_cable", MatterCableBlock::new,
            p -> p.mapColor(MapColor.COLOR_LIGHT_GREEN).strength(2.0F).sound(SoundType.METAL).noOcclusion().pushReaction(PushReaction.BLOCK));
    public static final DeferredBlock<MatterCableBlock> REINFORCED_MATTER_CABLE = BLOCKS.registerBlock("reinforced_matter_cable",
            p -> new MatterCableBlock(MatterCableBlock.Tier.REINFORCED, p),
            p -> p.mapColor(MapColor.COLOR_RED).strength(2.5F).sound(SoundType.METAL).noOcclusion().pushReaction(PushReaction.BLOCK));
    public static final DeferredBlock<MatterCableBlock> RESONANT_MATTER_CABLE = BLOCKS.registerBlock("resonant_matter_cable",
            p -> new MatterCableBlock(MatterCableBlock.Tier.RESONANT, p),
            p -> p.mapColor(MapColor.COLOR_LIGHT_BLUE).strength(3.0F).sound(SoundType.METAL).noOcclusion().pushReaction(PushReaction.BLOCK));
    public static final DeferredBlock<MatterCableBlock> PRIMAL_MATTER_CABLE = BLOCKS.registerBlock("primal_matter_cable",
            p -> new MatterCableBlock(MatterCableBlock.Tier.PRIMAL, p),
            p -> p.mapColor(MapColor.COLOR_PURPLE).strength(3.5F).sound(SoundType.METAL).noOcclusion().pushReaction(PushReaction.BLOCK));
    public static final DeferredBlock<Block> REACTOR_CASING = BLOCKS.registerSimpleBlock("reactor_casing",
            p -> p.mapColor(MapColor.METAL).strength(5.0F, 15.0F).sound(SoundType.METAL).pushReaction(PushReaction.BLOCK));
    public static final DeferredBlock<Block> TRANSMUTATION_REACTOR_CASING = BLOCKS.registerSimpleBlock("transmutation_reactor_casing",
            p -> p.mapColor(MapColor.COLOR_PURPLE).strength(8.0F, 30.0F).sound(SoundType.NETHERITE_BLOCK).pushReaction(PushReaction.BLOCK));
    public static final DeferredBlock<Block> PRIMAL_REACTOR_CASING = BLOCKS.registerSimpleBlock("primal_reactor_casing",
            p -> p.mapColor(MapColor.COLOR_PURPLE).strength(12.0F, 60.0F).sound(SoundType.NETHERITE_BLOCK).lightLevel(s -> 4).pushReaction(PushReaction.BLOCK));
    public static final DeferredBlock<Block> ENERGY_MATRIX_CASING = BLOCKS.registerSimpleBlock("energy_matrix_casing",
            p -> p.mapColor(MapColor.METAL).strength(6.0F, 24.0F).sound(SoundType.METAL).pushReaction(PushReaction.BLOCK));
    public static final DeferredBlock<Block> ENERGY_REACTOR_CASING = BLOCKS.registerSimpleBlock("energy_reactor_casing",
            p -> p.mapColor(MapColor.COLOR_RED).strength(10.0F, 45.0F).sound(SoundType.NETHERITE_BLOCK).lightLevel(s -> 3).pushReaction(PushReaction.BLOCK));
    public static final DeferredItem<BlockItem> MATTER_CABLE_ITEM = ITEMS.registerSimpleBlockItem(MATTER_CABLE);
    public static final DeferredItem<BlockItem> REINFORCED_MATTER_CABLE_ITEM = ITEMS.registerSimpleBlockItem(REINFORCED_MATTER_CABLE);
    public static final DeferredItem<BlockItem> RESONANT_MATTER_CABLE_ITEM = ITEMS.registerSimpleBlockItem(RESONANT_MATTER_CABLE);
    public static final DeferredItem<BlockItem> PRIMAL_MATTER_CABLE_ITEM = ITEMS.registerSimpleBlockItem(PRIMAL_MATTER_CABLE);
    public static final DeferredItem<BlockItem> REACTOR_CASING_ITEM = ITEMS.registerSimpleBlockItem(REACTOR_CASING);
    public static final DeferredItem<BlockItem> TRANSMUTATION_REACTOR_CASING_ITEM = ITEMS.registerSimpleBlockItem(TRANSMUTATION_REACTOR_CASING);
    public static final DeferredItem<BlockItem> PRIMAL_REACTOR_CASING_ITEM = ITEMS.registerSimpleBlockItem(PRIMAL_REACTOR_CASING);
    public static final DeferredItem<BlockItem> ENERGY_MATRIX_CASING_ITEM = ITEMS.registerSimpleBlockItem(ENERGY_MATRIX_CASING);
    public static final DeferredItem<BlockItem> ENERGY_REACTOR_CASING_ITEM = ITEMS.registerSimpleBlockItem(ENERGY_REACTOR_CASING);
    // Lets light through and casts no ambient shade, like vanilla glass: the interior of a hall stays visible.
    public static final DeferredBlock<ReactorGlassBlock> REACTOR_GLASS = BLOCKS.registerBlock("reactor_glass", ReactorGlassBlock::new,
            p -> p.mapColor(MapColor.NONE).strength(3.0F, 12.0F).sound(SoundType.GLASS).noOcclusion().pushReaction(PushReaction.BLOCK));
    public static final DeferredBlock<ReactorGlassBlock> TRANSMUTATION_REACTOR_GLASS = BLOCKS.registerBlock("transmutation_reactor_glass", ReactorGlassBlock::new,
            p -> p.mapColor(MapColor.NONE).strength(6.0F, 24.0F).sound(SoundType.GLASS).noOcclusion().pushReaction(PushReaction.BLOCK));
    public static final DeferredBlock<ReactorGlassBlock> PRIMAL_REACTOR_GLASS = BLOCKS.registerBlock("primal_reactor_glass", ReactorGlassBlock::new,
            p -> p.mapColor(MapColor.NONE).strength(10.0F, 48.0F).sound(SoundType.GLASS).noOcclusion().lightLevel(s -> 4).pushReaction(PushReaction.BLOCK));
    public static final DeferredBlock<ReactorGlassBlock> ENERGY_MATRIX_GLASS = BLOCKS.registerBlock("energy_matrix_glass", ReactorGlassBlock::new,
            p -> p.mapColor(MapColor.NONE).strength(5.0F, 20.0F).sound(SoundType.GLASS).noOcclusion().pushReaction(PushReaction.BLOCK));
    public static final DeferredBlock<ReactorGlassBlock> ENERGY_REACTOR_GLASS = BLOCKS.registerBlock("energy_reactor_glass", ReactorGlassBlock::new,
            p -> p.mapColor(MapColor.NONE).strength(8.0F, 36.0F).sound(SoundType.GLASS).noOcclusion().lightLevel(s -> 3).pushReaction(PushReaction.BLOCK));
    public static final DeferredBlock<MachinePortBlock> MACHINE_PORT = BLOCKS.registerBlock("machine_port", MachinePortBlock::new,
            p -> p.mapColor(MapColor.METAL).strength(5.0F, 15.0F).sound(SoundType.METAL));
    public static final DeferredBlock<MachinePortBlock> TRANSMUTATION_MACHINE_PORT = BLOCKS.registerBlock("transmutation_machine_port", MachinePortBlock::new,
            p -> p.mapColor(MapColor.COLOR_PURPLE).strength(8.0F, 30.0F).sound(SoundType.NETHERITE_BLOCK));
    public static final DeferredBlock<MachinePortBlock> PRIMAL_MACHINE_PORT = BLOCKS.registerBlock("primal_machine_port", MachinePortBlock::new,
            p -> p.mapColor(MapColor.COLOR_PURPLE).strength(12.0F, 60.0F).sound(SoundType.NETHERITE_BLOCK).lightLevel(s -> 4));
    public static final DeferredBlock<MachinePortBlock> ENERGY_MATRIX_PORT = BLOCKS.registerBlock("energy_matrix_port", MachinePortBlock::new,
            p -> p.mapColor(MapColor.METAL).strength(6.0F, 24.0F).sound(SoundType.METAL));
    public static final DeferredBlock<MachinePortBlock> ENERGY_REACTOR_PORT = BLOCKS.registerBlock("energy_reactor_port", MachinePortBlock::new,
            p -> p.mapColor(MapColor.COLOR_RED).strength(10.0F, 45.0F).sound(SoundType.NETHERITE_BLOCK).lightLevel(s -> 3));
    public static final DeferredItem<BlockItem> REACTOR_GLASS_ITEM = ITEMS.registerSimpleBlockItem(REACTOR_GLASS);
    public static final DeferredItem<BlockItem> TRANSMUTATION_REACTOR_GLASS_ITEM = ITEMS.registerSimpleBlockItem(TRANSMUTATION_REACTOR_GLASS);
    public static final DeferredItem<BlockItem> PRIMAL_REACTOR_GLASS_ITEM = ITEMS.registerSimpleBlockItem(PRIMAL_REACTOR_GLASS);
    public static final DeferredItem<BlockItem> ENERGY_MATRIX_GLASS_ITEM = ITEMS.registerSimpleBlockItem(ENERGY_MATRIX_GLASS);
    public static final DeferredItem<BlockItem> ENERGY_REACTOR_GLASS_ITEM = ITEMS.registerSimpleBlockItem(ENERGY_REACTOR_GLASS);
    public static final DeferredItem<BlockItem> MACHINE_PORT_ITEM = ITEMS.registerSimpleBlockItem(MACHINE_PORT);
    public static final DeferredItem<BlockItem> TRANSMUTATION_MACHINE_PORT_ITEM = ITEMS.registerSimpleBlockItem(TRANSMUTATION_MACHINE_PORT);
    public static final DeferredItem<BlockItem> PRIMAL_MACHINE_PORT_ITEM = ITEMS.registerSimpleBlockItem(PRIMAL_MACHINE_PORT);
    public static final DeferredItem<BlockItem> ENERGY_MATRIX_PORT_ITEM = ITEMS.registerSimpleBlockItem(ENERGY_MATRIX_PORT);
    public static final DeferredItem<BlockItem> ENERGY_REACTOR_PORT_ITEM = ITEMS.registerSimpleBlockItem(ENERGY_REACTOR_PORT);

    public static Block reactorCasing(MachineKind kind) {
        return switch (kind) {
            case TRANSMUTATION_REACTOR -> TRANSMUTATION_REACTOR_CASING.get();
            case PRIMAL_REACTOR -> PRIMAL_REACTOR_CASING.get();
            case ENERGY_MATRIX -> ENERGY_MATRIX_CASING.get();
            case ENERGY_REACTOR -> ENERGY_REACTOR_CASING.get();
            default -> REACTOR_CASING.get();
        };
    }

    public static ReactorGlassBlock reactorGlass(MachineKind kind) {
        return switch (kind) {
            case TRANSMUTATION_REACTOR -> TRANSMUTATION_REACTOR_GLASS.get();
            case PRIMAL_REACTOR -> PRIMAL_REACTOR_GLASS.get();
            case ENERGY_MATRIX -> ENERGY_MATRIX_GLASS.get();
            case ENERGY_REACTOR -> ENERGY_REACTOR_GLASS.get();
            default -> REACTOR_GLASS.get();
        };
    }

    public static MachinePortBlock machinePort(MachineKind kind) {
        return switch (kind) {
            case TRANSMUTATION_REACTOR -> TRANSMUTATION_MACHINE_PORT.get();
            case PRIMAL_REACTOR -> PRIMAL_MACHINE_PORT.get();
            case ENERGY_MATRIX -> ENERGY_MATRIX_PORT.get();
            case ENERGY_REACTOR -> ENERGY_REACTOR_PORT.get();
            default -> MACHINE_PORT.get();
        };
    }

    public static boolean isAnyReactorCasing(net.minecraft.world.level.block.state.BlockState state) {
        return REACTOR_CASING.isBound() && state.is(REACTOR_CASING.get())
                || TRANSMUTATION_REACTOR_CASING.isBound() && state.is(TRANSMUTATION_REACTOR_CASING.get())
                || PRIMAL_REACTOR_CASING.isBound() && state.is(PRIMAL_REACTOR_CASING.get())
                || ENERGY_MATRIX_CASING.isBound() && state.is(ENERGY_MATRIX_CASING.get())
                || ENERGY_REACTOR_CASING.isBound() && state.is(ENERGY_REACTOR_CASING.get());
    }

    public static boolean isAnyReactorGlass(net.minecraft.world.level.block.state.BlockState state) {
        return REACTOR_GLASS.isBound() && state.is(REACTOR_GLASS.get())
                || TRANSMUTATION_REACTOR_GLASS.isBound() && state.is(TRANSMUTATION_REACTOR_GLASS.get())
                || PRIMAL_REACTOR_GLASS.isBound() && state.is(PRIMAL_REACTOR_GLASS.get())
                || ENERGY_MATRIX_GLASS.isBound() && state.is(ENERGY_MATRIX_GLASS.get())
                || ENERGY_REACTOR_GLASS.isBound() && state.is(ENERGY_REACTOR_GLASS.get());
    }

    public static boolean isAnyMachinePort(net.minecraft.world.level.block.state.BlockState state) {
        return state.getBlock() instanceof MachinePortBlock;
    }

    public static boolean isAnyShellBlock(net.minecraft.world.level.block.state.BlockState state) {
        return isAnyReactorCasing(state) || isAnyReactorGlass(state) || isAnyMachinePort(state);
    }
    public static final DeferredItem<Item> SPEED_UPGRADE = ITEMS.registerSimpleItem("speed_upgrade", p -> p.stacksTo(4));
    public static final DeferredItem<Item> EFFICIENCY_UPGRADE = ITEMS.registerSimpleItem("efficiency_upgrade", p -> p.stacksTo(4));
    public static final DeferredItem<Item> PARALLEL_UPGRADE = ITEMS.registerSimpleItem("parallel_upgrade", p -> p.stacksTo(3));
    public static final DeferredItem<Item> PRESSURE_MODULE = ITEMS.registerSimpleItem("pressure_module", p -> p.stacksTo(1));
    public static final DeferredItem<Item> EXTRACTION_FOCUS_UPGRADE = ITEMS.registerSimpleItem("extraction_focus_upgrade", p -> p.stacksTo(1));
    public static final DeferredItem<Item> ENRICHMENT_UPGRADE = ITEMS.registerSimpleItem("enrichment_upgrade", p -> p.stacksTo(1));
    public static final DeferredItem<Item> MASS_COMPRESSION_UPGRADE = ITEMS.registerSimpleItem("mass_compression_upgrade", p -> p.stacksTo(1));
    public static final DeferredItem<Item> DIMENSIONAL_CARD = ITEMS.registerSimpleItem("dimensional_card", p -> p.stacksTo(1));
    public static final DeferredItem<Item> ANCHOR_UPGRADE = ITEMS.registerSimpleItem("anchor_upgrade", p -> p.stacksTo(1));
    public static final DeferredItem<Item> BORE_CORE = ITEMS.registerSimpleItem("bore_core");
    public static final DeferredItem<Item> PARTICLE_RESONATOR = ITEMS.registerSimpleItem("particle_resonator");
    public static final DeferredItem<Item> MATRIX_BLEND = ITEMS.registerSimpleItem("matrix_blend");
    public static final DeferredItem<Item> MATRIX_CRYSTAL = ITEMS.registerSimpleItem("matrix_crystal");
    public static final DeferredItem<Item> MATRIX_CLUSTER = ITEMS.registerSimpleItem("matrix_cluster");
    public static final DeferredItem<Item> SILITH = ITEMS.registerSimpleItem("silith");
    public static final DeferredItem<Item> ARGIL = ITEMS.registerSimpleItem("argil");
    public static final DeferredItem<Item> RHEDON = ITEMS.registerSimpleItem("rhedon");
    public static final DeferredItem<Item> VIREL = ITEMS.registerSimpleItem("virel");
    public static final DeferredItem<Item> LUMIN = ITEMS.registerSimpleItem("lumin");
    public static final DeferredItem<Item> OPTICAL_CIRCUIT = ITEMS.registerSimpleItem("optical_circuit");
    public static final DeferredItem<Item> RESONANT_CIRCUIT = ITEMS.registerSimpleItem("resonant_circuit");
    public static final DeferredItem<Item> PRESSURE_SEAL = ITEMS.registerSimpleItem("pressure_seal");
    public static final DeferredItem<Item> DISPLAY_PANEL = ITEMS.registerSimpleItem("display_panel");
    public static final DeferredItem<Item> MACHINE_FRAME = ITEMS.registerSimpleItem("machine_frame");
    public static final DeferredItem<Item> STRUCTURAL_BARS = ITEMS.registerSimpleItem("structural_bars");
    public static final DeferredItem<Item> CONTROL_CIRCUIT = ITEMS.registerSimpleItem("control_circuit");
    public static final DeferredItem<Item> CELL_HOUSING = ITEMS.registerSimpleItem("cell_housing");
    public static final DeferredItem<Item> IRON_DUST = ITEMS.registerSimpleItem("iron_dust");
    public static final DeferredItem<Item> COPPER_DUST = ITEMS.registerSimpleItem("copper_dust");
    public static final DeferredItem<Item> GOLD_DUST = ITEMS.registerSimpleItem("gold_dust");
    public static final DeferredItem<Item> LAPIS_DUST = ITEMS.registerSimpleItem("lapis_dust");
    public static final DeferredItem<Item> AMETHYST_DUST = ITEMS.registerSimpleItem("amethyst_dust");
    public static final DeferredItem<Item> EMERALD_DUST = ITEMS.registerSimpleItem("emerald_dust");
    public static final DeferredItem<Item> RHEVON_INGOT = ITEMS.registerSimpleItem("rhevon_ingot");
    public static final DeferredItem<Item> RHEVON_DUST = ITEMS.registerSimpleItem("rhevon_dust");
    public static final DeferredItem<Item> LUMIVEX_INGOT = ITEMS.registerSimpleItem("lumivex_ingot");
    public static final DeferredItem<Item> LUMIVEX_DUST = ITEMS.registerSimpleItem("lumivex_dust");
    public static final DeferredItem<Item> VIRELITE_BLEND = ITEMS.registerSimpleItem("virelite_blend");
    public static final DeferredItem<Item> VIRELITE_CERAMIC = ITEMS.registerSimpleItem("virelite_ceramic");
    public static final DeferredItem<Item> DIAMOND_LATTICE = ITEMS.registerSimpleItem("diamond_lattice");
    public static final DeferredItem<Item> ENDER_CONDUCTOR = ITEMS.registerSimpleItem("ender_conductor");
    public static final DeferredItem<Item> NETHERITE_SHEATH = ITEMS.registerSimpleItem("netherite_sheath");
    private static final List<DeferredItem<Item>> ADVANCED_POWDERS = List.of(
            ITEMS.registerSimpleItem("diamond_powder"), ITEMS.registerSimpleItem("diamond_matrix_blend"),
            ITEMS.registerSimpleItem("ender_pearl_powder"), ITEMS.registerSimpleItem("ender_conductor_blend"),
            ITEMS.registerSimpleItem("netherite_powder"), ITEMS.registerSimpleItem("netherite_sheath_blend"));
    private static final List<DeferredItem<Item>> COLORED_MATRIX_CRYSTALS =
            List.of("ice", "copper", "leaf", "blue", "violet", "amber", "ember", "mint").stream()
                    .map(family -> ITEMS.registerSimpleItem(family + "_matrix_crystal")).toList();
    public static final DeferredItem<MatterCellItem> MATTER_CELL_4M = ITEMS.registerItem("matter_cell_4m", p -> new MatterCellItem(p, MatterLimits.CELL_4M));
    public static final DeferredItem<MatterCellItem> MATTER_CELL_16M = ITEMS.registerItem("matter_cell_16m", p -> new MatterCellItem(p, MatterLimits.CELL_16M));
    public static final DeferredItem<MatterCellItem> MATTER_CELL_64M = ITEMS.registerItem("matter_cell_64m", p -> new MatterCellItem(p, MatterLimits.CELL_64M));
    public static final DeferredItem<MatterCellItem> MATTER_CELL_256M = ITEMS.registerItem("matter_cell_256m", p -> new MatterCellItem(p, MatterLimits.CELL_256M));
    public static final DeferredItem<VoidMatterCellItem> VOID_MATTER_CELL = ITEMS.registerItem("void_matter_cell", VoidMatterCellItem::new);
    public static final DeferredItem<PressurizedCanisterItem> PRESSURIZED_CANISTER = PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.BASIC);
    public static final DeferredItem<Item> AUTOMATION_PATTERN = ITEMS.registerSimpleItem("automation_pattern", p -> p.stacksTo(1));
    public static final DeferredItem<MatterWrenchItem> MATTER_WRENCH = ITEMS.registerItem("matter_wrench", MatterWrenchItem::new);
    public static final DeferredItem<ConfigurationCardItem> CONFIGURATION_CARD = ITEMS.registerItem("configuration_card", ConfigurationCardItem::new);
    public static final DeferredItem<SecurityCardItem> SECURITY_CARD = ITEMS.registerItem("security_card", SecurityCardItem::new);
    public static final DeferredItem<Item> SPECTROMETER_LENS = ITEMS.registerSimpleItem("spectrometer_lens", p -> p.stacksTo(1));
    public static final DeferredItem<ResearchDataDiskItem> RESEARCH_DISK = ITEMS.registerItem("research_disk", ResearchDataDiskItem::new);
    public static final DeferredItem<Item> PLATINUM_CATALYST = ITEMS.registerSimpleItem("platinum_catalyst", p -> p.stacksTo(1));
    public static final DeferredItem<Item> NICKEL_CATALYST = ITEMS.registerSimpleItem("nickel_catalyst", p -> p.stacksTo(1));
    public static final DeferredBlock<MatterMonitorBlock> MATTER_MONITOR = BLOCKS.registerBlock("matter_monitor", MatterMonitorBlock::new,
            p -> p.mapColor(MapColor.METAL).strength(3.0F, 9.0F).sound(SoundType.METAL).noOcclusion()
                    .lightLevel(state -> state.getValue(MatterMonitorBlock.ACTIVE) ? 6 : 0).pushReaction(PushReaction.BLOCK));
    public static final DeferredItem<BlockItem> MATTER_MONITOR_ITEM = ITEMS.registerSimpleBlockItem(MATTER_MONITOR);
    public static final DeferredBlock<ChemicalTankBlock> CHEMICAL_TANK = PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC);
    public static final DeferredItem<ChemicalTankItem> CHEMICAL_TANK_ITEM = PRESSURIZED_TANK_ITEMS.get(PressurizedTankTier.BASIC);
    public static final DeferredBlock<PipeValveBlock> PIPE_VALVE = BLOCKS.registerBlock("pipe_valve", PipeValveBlock::new,
            p -> p.mapColor(MapColor.METAL).strength(3.0F, 9.0F).sound(SoundType.METAL).noOcclusion()
                    .lightLevel(state -> state.getValue(PipeValveBlock.OPEN) ? 4 : 0).pushReaction(PushReaction.BLOCK));
    public static final DeferredItem<BlockItem> PIPE_VALVE_ITEM = ITEMS.registerSimpleBlockItem(PIPE_VALVE);
    public static final DeferredBlock<WirelessAccessPointBlock> WIRELESS_ACCESS_POINT = BLOCKS.registerBlock("wireless_access_point", WirelessAccessPointBlock::new,
            p -> p.mapColor(MapColor.METAL).strength(3.5F, 10.0F).sound(SoundType.METAL).noOcclusion().pushReaction(PushReaction.BLOCK));
    public static final DeferredItem<BlockItem> WIRELESS_ACCESS_POINT_ITEM = ITEMS.registerSimpleBlockItem(WIRELESS_ACCESS_POINT);
    public static final DeferredBlock<MatterLevelEmitterBlock> MATTER_LEVEL_EMITTER = BLOCKS.registerBlock("matter_level_emitter", MatterLevelEmitterBlock::new,
            p -> p.mapColor(MapColor.METAL).strength(3.0F, 9.0F).sound(SoundType.METAL).noOcclusion().pushReaction(PushReaction.BLOCK));
    public static final DeferredItem<BlockItem> MATTER_LEVEL_EMITTER_ITEM = ITEMS.registerSimpleBlockItem(MATTER_LEVEL_EMITTER);
    public static final DeferredBlock<MatterCableRelayBlock> MATTER_CABLE_RELAY = BLOCKS.registerBlock("matter_cable_relay", MatterCableRelayBlock::new,
            p -> p.mapColor(MapColor.METAL).strength(3.0F, 9.0F).sound(SoundType.METAL).noOcclusion()
                    .lightLevel(state -> state.getValue(MatterCableRelayBlock.OPEN) ? 4 : 0).pushReaction(PushReaction.BLOCK));
    public static final DeferredItem<BlockItem> MATTER_CABLE_RELAY_ITEM = ITEMS.registerSimpleBlockItem(MATTER_CABLE_RELAY);
    public static final DeferredBlock<SpatialAnchorBlock> SPATIAL_ANCHOR = BLOCKS.registerBlock("spatial_anchor", SpatialAnchorBlock::new,
            p -> p.mapColor(MapColor.METAL).strength(4.0F, 12.0F).sound(SoundType.METAL).noOcclusion()
                    .lightLevel(state -> state.getValue(SpatialAnchorBlock.ACTIVE) ? 6 : 0).pushReaction(PushReaction.BLOCK));
    public static final DeferredItem<BlockItem> SPATIAL_ANCHOR_ITEM = ITEMS.registerSimpleBlockItem(SPATIAL_ANCHOR, p -> p.stacksTo(1));
    public static final DeferredBlock<FluidPumpBlock> FLUID_PUMP = BLOCKS.registerBlock("fluid_pump", FluidPumpBlock::new,
            p -> p.mapColor(MapColor.METAL).strength(3.5F, 10.0F).sound(SoundType.METAL)
                    .lightLevel(state -> state.getValue(FluidPumpBlock.ACTIVE) ? 4 : 0).pushReaction(PushReaction.BLOCK));
    public static final DeferredItem<BlockItem> FLUID_PUMP_ITEM = ITEMS.registerSimpleBlockItem(FLUID_PUMP);
    public static final DeferredBlock<QuantumControllerBlock> QUANTUM_CONTROLLER = BLOCKS.registerBlock("quantum_energy_controller", QuantumControllerBlock::new,
            p -> p.mapColor(MapColor.METAL).strength(4.0F, 12.0F).sound(SoundType.METAL).noOcclusion()
                    .lightLevel(state -> 11).pushReaction(PushReaction.BLOCK));
    public static final DeferredItem<BlockItem> QUANTUM_CONTROLLER_ITEM = ITEMS.registerSimpleBlockItem(QUANTUM_CONTROLLER);
    public static final DeferredBlock<QuantumConnectorBlock> QUANTUM_CONNECTOR = BLOCKS.registerBlock("quantum_energy_connector", QuantumConnectorBlock::new,
            p -> p.mapColor(MapColor.METAL).strength(3.0F, 10.0F).sound(SoundType.METAL).noOcclusion()
                    .lightLevel(state -> 9).pushReaction(PushReaction.BLOCK));
    public static final DeferredItem<BlockItem> QUANTUM_CONNECTOR_ITEM = ITEMS.registerSimpleBlockItem(QUANTUM_CONNECTOR);
    public static final DeferredBlock<ChargingPadBlock> CHARGING_PAD = BLOCKS.registerBlock("charging_pad", ChargingPadBlock::new,
            p -> p.mapColor(MapColor.METAL).strength(3.5F, 10.0F).sound(SoundType.METAL).noOcclusion()
                    .lightLevel(state -> state.getValue(ChargingPadBlock.ACTIVE) ? 6 : 0).pushReaction(PushReaction.BLOCK));
    public static final DeferredItem<BlockItem> CHARGING_PAD_ITEM = ITEMS.registerSimpleBlockItem(CHARGING_PAD);
    public static final DeferredBlock<MatterVoidBlock> MATTER_VOID = BLOCKS.registerBlock("matter_void", MatterVoidBlock::new,
            p -> p.mapColor(MapColor.METAL).strength(3.5F, 10.0F).sound(SoundType.METAL).pushReaction(PushReaction.BLOCK));
    public static final DeferredItem<BlockItem> MATTER_VOID_ITEM = ITEMS.registerSimpleBlockItem(MATTER_VOID);
    public static final DeferredItem<Item> WIRELESS_BOOSTER = ITEMS.registerSimpleItem("wireless_booster", p -> p.stacksTo(16));
    public static final DeferredItem<WirelessMatterTerminalItem> WIRELESS_MATTER_TERMINAL = ITEMS.registerItem("wireless_matter_terminal", WirelessMatterTerminalItem::new);
    public static final DeferredItem<Item> ENERGY_CORE = ITEMS.registerSimpleItem("energy_core");
    public static final DeferredItem<PortableEnergyCellItem> PORTABLE_ENERGY_CELL = PORTABLE_ENERGY_CELLS.get(PortableEnergyCellTier.BASIC);
    public static final DeferredItem<Item> CELL_RACK = ITEMS.registerSimpleItem("cell_rack");
    public static final DeferredItem<MatterRecoveryItem> RECOVERED_MATTER = ITEMS.registerItem("recovered_matter", MatterRecoveryItem::new);
    public static final DeferredItem<TutorialBookItem> GUIDE = ITEMS.registerItem("guide", TutorialBookItem::new);
    public static final Supplier<BlockEntityType<CellTransferStationBlockEntity>> CELL_TRANSFER_STATION_ENTITY=BLOCK_ENTITIES.register("cell_transfer_station",
            ()->new BlockEntityType<>(CellTransferStationBlockEntity::new,false,CELL_TRANSFER_STATION.get()));
    public static final Supplier<MenuType<CellTransferMenu>> CELL_TRANSFER_MENU=MENUS.register("cell_transfer_station",()->IMenuTypeExtension.create(CellTransferMenu::new));
    public static final Supplier<BlockEntityType<EnergyCubeBlockEntity>> ENERGY_CUBE_ENTITY=BLOCK_ENTITIES.register("energy_cube",
            ()->new BlockEntityType<>(EnergyCubeBlockEntity::new,false,ENERGY_CUBES.values().stream().map(Supplier::get).toArray(Block[]::new)));
    public static final Supplier<MenuType<EnergyCubeMenu>> ENERGY_CUBE_MENU=MENUS.register("energy_cube",
            ()->IMenuTypeExtension.create(EnergyCubeMenu::new));
    public static final Supplier<BlockEntityType<MachineBlockEntity>> MACHINE_ENTITY = BLOCK_ENTITIES.register("machine",
            () -> new BlockEntityType<>(MachineBlockEntity::new, false, MACHINES.values().stream().map(Supplier::get).toArray(Block[]::new)));
    public static final Supplier<MenuType<MachineMenu>> MACHINE_MENU = MENUS.register("machine",
            () -> IMenuTypeExtension.create(MachineMenu::new));
    public static final Supplier<BlockEntityType<MachinePortBlockEntity>> MACHINE_PORT_ENTITY = BLOCK_ENTITIES.register("machine_port",
            () -> new BlockEntityType<>(MachinePortBlockEntity::new, false,
                    MACHINE_PORT.get(), TRANSMUTATION_MACHINE_PORT.get(), PRIMAL_MACHINE_PORT.get(),
                    ENERGY_MATRIX_PORT.get(), ENERGY_REACTOR_PORT.get()));
    public static final Supplier<BlockEntityType<IndustrialModuleBlockEntity>> INDUSTRIAL_MODULE_ENTITY = BLOCK_ENTITIES.register("industrial_module",
            () -> new BlockEntityType<>(IndustrialModuleBlockEntity::new, false, INDUSTRIAL_MODULES.values().stream().map(Supplier::get).toArray(Block[]::new)));
    public static final Supplier<BlockEntityType<WirelessAccessPointBlockEntity>> WIRELESS_ACCESS_POINT_ENTITY = BLOCK_ENTITIES.register("wireless_access_point",
            () -> new BlockEntityType<>(WirelessAccessPointBlockEntity::new, false, WIRELESS_ACCESS_POINT.get()));
    public static final Supplier<MenuType<WirelessAccessPointMenu>> WIRELESS_ACCESS_POINT_MENU = MENUS.register("wireless_access_point",
            () -> IMenuTypeExtension.create(WirelessAccessPointMenu::new));
    public static final Supplier<BlockEntityType<MatterLevelEmitterBlockEntity>> MATTER_LEVEL_EMITTER_ENTITY = BLOCK_ENTITIES.register("matter_level_emitter",
            () -> new BlockEntityType<>(MatterLevelEmitterBlockEntity::new, false, MATTER_LEVEL_EMITTER.get()));
    public static final Supplier<MenuType<MatterLevelEmitterMenu>> MATTER_LEVEL_EMITTER_MENU = MENUS.register("matter_level_emitter",
            () -> IMenuTypeExtension.create(MatterLevelEmitterMenu::new));
    public static final Supplier<BlockEntityType<MatterCableRelayBlockEntity>> MATTER_CABLE_RELAY_ENTITY = BLOCK_ENTITIES.register("matter_cable_relay",
            () -> new BlockEntityType<>(MatterCableRelayBlockEntity::new, false, MATTER_CABLE_RELAY.get()));
    public static final Supplier<MenuType<MatterCableRelayMenu>> MATTER_CABLE_RELAY_MENU = MENUS.register("matter_cable_relay",
            () -> IMenuTypeExtension.create(MatterCableRelayMenu::new));
    public static final Supplier<BlockEntityType<SpatialAnchorBlockEntity>> SPATIAL_ANCHOR_ENTITY = BLOCK_ENTITIES.register("spatial_anchor",
            () -> new BlockEntityType<>(SpatialAnchorBlockEntity::new, false, SPATIAL_ANCHOR.get()));
    public static final Supplier<MenuType<SpatialAnchorMenu>> SPATIAL_ANCHOR_MENU = MENUS.register("spatial_anchor",
            () -> IMenuTypeExtension.create(SpatialAnchorMenu::new));
    public static final Supplier<BlockEntityType<MatterMonitorBlockEntity>> MATTER_MONITOR_ENTITY = BLOCK_ENTITIES.register("matter_monitor",
            () -> new BlockEntityType<>(MatterMonitorBlockEntity::new, false, MATTER_MONITOR.get()));
    public static final Supplier<MenuType<MatterMonitorMenu>> MATTER_MONITOR_MENU = MENUS.register("matter_monitor",
            () -> IMenuTypeExtension.create(MatterMonitorMenu::new));
    public static final Supplier<BlockEntityType<ChemicalTankBlockEntity>> CHEMICAL_TANK_ENTITY = BLOCK_ENTITIES.register("pressurized_tank",
            () -> new BlockEntityType<>(ChemicalTankBlockEntity::new, false,
                    PRESSURIZED_TANKS.values().stream().map(Supplier::get).toArray(Block[]::new)));
    public static final Supplier<MenuType<ChemicalTankMenu>> CHEMICAL_TANK_MENU = MENUS.register("pressurized_tank",
            () -> IMenuTypeExtension.create(ChemicalTankMenu::new));
    public static final Supplier<BlockEntityType<StorageBinBlockEntity>> STORAGE_BIN_ENTITY = BLOCK_ENTITIES.register("storage_bin",
            () -> new BlockEntityType<>(StorageBinBlockEntity::new, false,
                    STORAGE_BINS.values().stream().map(Supplier::get).toArray(Block[]::new)));
    public static final Supplier<MenuType<StorageBinMenu>> STORAGE_BIN_MENU = MENUS.register("storage_bin",
            () -> IMenuTypeExtension.create(StorageBinMenu::new));
    public static final Supplier<BlockEntityType<FluidPumpBlockEntity>> FLUID_PUMP_ENTITY = BLOCK_ENTITIES.register("fluid_pump",
            () -> new BlockEntityType<>(FluidPumpBlockEntity::new, false, FLUID_PUMP.get()));
    public static final Supplier<MenuType<FluidPumpMenu>> FLUID_PUMP_MENU = MENUS.register("fluid_pump",
            () -> IMenuTypeExtension.create(FluidPumpMenu::new));
    public static final Supplier<BlockEntityType<QuantumControllerBlockEntity>> QUANTUM_CONTROLLER_ENTITY = BLOCK_ENTITIES.register("quantum_energy_controller",
            () -> new BlockEntityType<>(QuantumControllerBlockEntity::new, false, QUANTUM_CONTROLLER.get()));
    public static final Supplier<BlockEntityType<QuantumConnectorBlockEntity>> QUANTUM_CONNECTOR_ENTITY = BLOCK_ENTITIES.register("quantum_energy_connector",
            () -> new BlockEntityType<>(QuantumConnectorBlockEntity::new, false, QUANTUM_CONNECTOR.get()));
    public static final Supplier<MenuType<QuantumMenu>> QUANTUM_MENU = MENUS.register("quantum_energy",
            () -> IMenuTypeExtension.create(QuantumMenu::new));
    public static final Supplier<BlockEntityType<ChargingPadBlockEntity>> CHARGING_PAD_ENTITY = BLOCK_ENTITIES.register("charging_pad",
            () -> new BlockEntityType<>(ChargingPadBlockEntity::new, false, CHARGING_PAD.get()));
    public static final Supplier<MenuType<ChargingPadMenu>> CHARGING_PAD_MENU = MENUS.register("charging_pad",
            () -> IMenuTypeExtension.create(ChargingPadMenu::new));
    public static final Supplier<BlockEntityType<MatterVoidBlockEntity>> MATTER_VOID_ENTITY = BLOCK_ENTITIES.register("matter_void",
            () -> new BlockEntityType<>(MatterVoidBlockEntity::new, false, MATTER_VOID.get()));
    public static final Supplier<MenuType<MatterVoidMenu>> MATTER_VOID_MENU = MENUS.register("matter_void",
            () -> IMenuTypeExtension.create(MatterVoidMenu::new));
    public static final Supplier<BlockEntityType<TransportPipeBlockEntity>> TRANSPORT_PIPE_ENTITY = BLOCK_ENTITIES.register("transport_pipe",
            () -> new BlockEntityType<>(TransportPipeBlockEntity::new, false,
                    java.util.stream.Stream.of(FLUID_PIPES.values(), GAS_PIPES.values(), ITEM_PIPES.values())
                            .flatMap(java.util.Collection::stream)
                            .map(Supplier::get).toArray(Block[]::new)));
    public static final Supplier<BlockEntityType<PipeValveBlockEntity>> PIPE_VALVE_ENTITY = BLOCK_ENTITIES.register("pipe_valve",
            () -> new BlockEntityType<>(PipeValveBlockEntity::new, false, PIPE_VALVE.get()));
    public static final Supplier<MenuType<PipeValveMenu>> PIPE_VALVE_MENU = MENUS.register("pipe_valve",
            () -> IMenuTypeExtension.create(PipeValveMenu::new));
    public static final Supplier<MenuType<PipeConnectorMenu>> PIPE_CONNECTOR_MENU = MENUS.register("pipe_connector",
            () -> IMenuTypeExtension.create(PipeConnectorMenu::new));
    public static final Supplier<MenuType<dev.latrox.rematter.primal.DimensionalEntangledLinkMenu>> DIMENSIONAL_LINK_MENU = MENUS.register("dimensional_entangled_link",
            () -> IMenuTypeExtension.create(dev.latrox.rematter.primal.DimensionalEntangledLinkMenu::new));
    public static final Supplier<MenuType<dev.latrox.rematter.primal.EntangledLinkMenu>> ENTANGLED_LINK_MENU = MENUS.register("entangled_link",
            () -> IMenuTypeExtension.create(dev.latrox.rematter.primal.EntangledLinkMenu::new));
    public static final Supplier<MenuType<ConfigurationCardMenu>> CONFIGURATION_CARD_MENU = MENUS.register("configuration_card",
            () -> IMenuTypeExtension.create(ConfigurationCardMenu::new));
    public static final Supplier<CreativeModeTab> TAB = TABS.register("rematter",
            () -> CreativeModeTab.builder().title(Component.translatable("itemGroup.rematter"))
                    .icon(() -> new ItemStack(MACHINES.get(MachineKind.DECOMPOSER).get()))
                    .displayItems((parameters, output) -> {
                        MACHINES.forEach((kind, block) -> output.accept(block.get()));
                        output.accept(CELL_TRANSFER_STATION_ITEM.get());
                        output.accept(WIRELESS_ACCESS_POINT_ITEM.get());
                        output.accept(MATTER_LEVEL_EMITTER_ITEM.get());
                        output.accept(MATTER_MONITOR_ITEM.get());
                        PRESSURIZED_TANKS.values().forEach(block -> output.accept(block.get()));
                        STORAGE_BINS.values().forEach(block -> output.accept(block.get()));
                        output.accept(MATTER_CABLE_RELAY_ITEM.get());
                        output.accept(PIPE_VALVE_ITEM.get());
                        output.accept(SPATIAL_ANCHOR_ITEM.get());
                        output.accept(FLUID_PUMP_ITEM.get());
                        output.accept(CHARGING_PAD_ITEM.get());
                        output.accept(QUANTUM_CONTROLLER_ITEM.get());
                        output.accept(QUANTUM_CONNECTOR_ITEM.get());
                        output.accept(MATTER_VOID_ITEM.get());
                        ENERGY_CUBES.values().forEach(block->output.accept(block.get()));
                        output.accept(MATTER_CABLE_ITEM.get());
                        output.accept(REINFORCED_MATTER_CABLE_ITEM.get());
                        output.accept(RESONANT_MATTER_CABLE_ITEM.get());
                        output.accept(PRIMAL_MATTER_CABLE_ITEM.get());
                        FLUID_PIPES.values().forEach(block -> output.accept(block.get()));
                        GAS_PIPES.values().forEach(block -> output.accept(block.get()));
                        ITEM_PIPES.values().forEach(block -> output.accept(block.get()));
                        output.accept(MATTER_WRENCH.get());
                        output.accept(CONFIGURATION_CARD.get());
                        output.accept(SECURITY_CARD.get());
                        output.accept(RESEARCH_DISK.get());
                        output.accept(SPECTROMETER_LENS.get());
                        output.accept(PLATINUM_CATALYST.get());
                        output.accept(NICKEL_CATALYST.get());
                        output.accept(WIRELESS_BOOSTER.get());
                        output.accept(WIRELESS_MATTER_TERMINAL.get());
                        output.accept(WirelessMatterTerminalItem.createCharged());
                        output.accept(ENERGY_CORE.get());
                        for (var tier : PortableEnergyCellTier.values()) {
                            output.accept(PORTABLE_ENERGY_CELLS.get(tier).get());
                            output.accept(PortableEnergyCellItem.createCharged(tier));
                        }
                        output.accept(CELL_RACK.get());
                        output.accept(REACTOR_CASING_ITEM.get());
                        output.accept(REACTOR_GLASS_ITEM.get());
                        output.accept(MACHINE_PORT_ITEM.get());
                        output.accept(TRANSMUTATION_REACTOR_CASING_ITEM.get());
                        output.accept(TRANSMUTATION_REACTOR_GLASS_ITEM.get());
                        output.accept(TRANSMUTATION_MACHINE_PORT_ITEM.get());
                        output.accept(PRIMAL_REACTOR_CASING_ITEM.get());
                        output.accept(PRIMAL_REACTOR_GLASS_ITEM.get());
                        output.accept(PRIMAL_MACHINE_PORT_ITEM.get());
                        output.accept(ENERGY_MATRIX_CASING_ITEM.get());
                        output.accept(ENERGY_MATRIX_GLASS_ITEM.get());
                        output.accept(ENERGY_MATRIX_PORT_ITEM.get());
                        ENERGY_MATRIX_CELLS.values().forEach(block -> output.accept(block.get()));
                        ENERGY_MATRIX_PROVIDERS.values().forEach(block -> output.accept(block.get()));
                        output.accept(ENERGY_REACTOR_CASING_ITEM.get());
                        output.accept(ENERGY_REACTOR_GLASS_ITEM.get());
                        output.accept(ENERGY_REACTOR_PORT_ITEM.get());
                        INDUSTRIAL_MODULES.values().forEach(block -> output.accept(block.get()));
                        output.accept(SPEED_UPGRADE.get());
                        output.accept(EFFICIENCY_UPGRADE.get());
                        output.accept(PARALLEL_UPGRADE.get());
                        output.accept(PRESSURE_MODULE.get());
                        output.accept(EXTRACTION_FOCUS_UPGRADE.get());
                        output.accept(ENRICHMENT_UPGRADE.get());
                        output.accept(MASS_COMPRESSION_UPGRADE.get());
                        output.accept(DIMENSIONAL_CARD.get());
                        output.accept(ANCHOR_UPGRADE.get());
                        output.accept(BORE_CORE.get());
                        output.accept(PARTICLE_RESONATOR.get());
                        output.accept(MATRIX_BLEND.get());
                        output.accept(MATRIX_CRYSTAL.get());
                        COLORED_MATRIX_CRYSTALS.forEach(item -> output.accept(item.get()));
                        output.accept(MATRIX_CLUSTER.get());
                        output.accept(SILITH.get());
                        output.accept(ARGIL.get());
                        output.accept(RHEDON.get());
                        output.accept(VIREL.get());
                        output.accept(LUMIN.get());
                        output.accept(OPTICAL_CIRCUIT.get());
                        output.accept(RESONANT_CIRCUIT.get());
                        output.accept(PRESSURE_SEAL.get());
                        output.accept(DISPLAY_PANEL.get());
                        output.accept(MACHINE_FRAME.get());
                        output.accept(STRUCTURAL_BARS.get());
                        output.accept(CONTROL_CIRCUIT.get());
                        output.accept(CELL_HOUSING.get());
                        output.accept(IRON_DUST.get());
                        output.accept(COPPER_DUST.get());
                        output.accept(GOLD_DUST.get());
                        output.accept(LAPIS_DUST.get());
                        output.accept(AMETHYST_DUST.get());
                        output.accept(EMERALD_DUST.get());
                        output.accept(RHEVON_INGOT.get());
                        output.accept(RHEVON_DUST.get());
                        output.accept(LUMIVEX_INGOT.get());
                        output.accept(LUMIVEX_DUST.get());
                        output.accept(VIRELITE_BLEND.get());
                        output.accept(VIRELITE_CERAMIC.get());
                        ADVANCED_POWDERS.forEach(item -> output.accept(item.get()));
                        output.accept(DIAMOND_LATTICE.get());
                        output.accept(ENDER_CONDUCTOR.get());
                        output.accept(NETHERITE_SHEATH.get());
                        output.accept(MATTER_CELL_4M.get());
                        output.accept(MATTER_CELL_16M.get());
                        output.accept(MATTER_CELL_64M.get());
                        output.accept(MATTER_CELL_256M.get());
                        output.accept(VOID_MATTER_CELL.get());
                        PRESSURIZED_CANISTERS.values().forEach(item -> output.accept(item.get()));
                        dev.latrox.rematter.primal.PrimalContent.creativeItems().forEach(output::accept);
                        output.accept(GUIDE.get());
                    }).build());

    private ModContent() {}
    public static void register(IEventBus bus) {
        // Migrate legacy pre-0.9 Matter Cell IDs cleanly while preserving all stored MatterCellData.
        ITEMS.addAlias(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "matter_cell_64k"),
                Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "matter_cell_4m"));
        // Migrate pre-0.11 industrial controller IDs to unified Reactor controller names cleanly.
        BLOCKS.addAlias(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "industrial_decomposer_controller"),
                Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "decomposer_reactor_controller"));
        ITEMS.addAlias(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "industrial_decomposer_controller"),
                Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "decomposer_reactor_controller"));
        BLOCKS.addAlias(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "industrial_synthesizer_controller"),
                Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "synthesizer_reactor_controller"));
        ITEMS.addAlias(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "industrial_synthesizer_controller"),
                Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "synthesizer_reactor_controller"));
        ITEMS.addAlias(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "matter_cell_256k"),
                Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "matter_cell_16m"));
        ITEMS.addAlias(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "matter_cell_1m"),
                Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "matter_cell_64m"));
        // Migrate legacy chemical_tank IDs cleanly to pressurized_tank while preserving worlds and NBT.
        BLOCKS.addAlias(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "chemical_tank"),
                Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "pressurized_tank"));
        ITEMS.addAlias(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "chemical_tank"),
                Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "pressurized_tank"));
        BLOCK_ENTITIES.addAlias(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "chemical_tank"),
                Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "pressurized_tank"));
        MENUS.addAlias(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "chemical_tank"),
                Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "pressurized_tank"));
        BLOCKS.register(bus);
        ITEMS.register(bus);
        BLOCK_ENTITIES.register(bus);
        MENUS.register(bus);
        TABS.register(bus);
        ModSounds.SOUNDS.register(bus);
        CableOwners.TYPES.register(bus);
        MatterCellData.register(bus);
        CellPartitionData.register(bus);
        PressurizedCanisterData.register(bus);
        WrenchMode.register(bus);
        SecurityMode.register(bus);
        ConfigurationCardData.register(bus);
        ResearchDiskData.register(bus);
        WirelessTerminalData.register(bus);
        PortableEnergyCellData.register(bus);
        EnergyUpgradeRecipe.register(bus);
        MatterCellUpgradeRecipe.register(bus);
        StorageBinUpgradeRecipe.register(bus);
        CanisterShapedRecipe.register(bus);
        CanisterEmptyRecipe.register(bus);
        dev.latrox.rematter.content.preparation.PreparationRecipes.register(bus);
        bus.addListener(ModContent::registerCapabilities);
        bus.addListener(MachineSnapshot::register);
    }
    private static void registerCapabilities(RegisterCapabilitiesEvent event) {
        event.registerBlock(Capabilities.Energy.BLOCK,
                (level, pos, state, blockEntity, side) -> MatterCablePower.capability(level, pos, side),
                MATTER_CABLE.get(), REINFORCED_MATTER_CABLE.get(), RESONANT_MATTER_CABLE.get(), PRIMAL_MATTER_CABLE.get());
        event.registerBlock(Capabilities.Energy.BLOCK, (level, pos, state, blockEntity, side) -> {
            if (side == null || !MatterCableRelayBlock.connectsSide(state, side)) return null;
            return MatterCablePower.capability(level, pos, side);
        }, MATTER_CABLE_RELAY.get());
        event.registerBlockEntity(Capabilities.Energy.BLOCK,ENERGY_CUBE_ENTITY.get(),EnergyCubeBlockEntity::sidedEnergy);
        event.registerBlockEntity(Capabilities.Item.BLOCK,ENERGY_CUBE_ENTITY.get(),EnergyCubeBlockEntity::sidedItems);
        event.registerBlockEntity(Capabilities.Energy.BLOCK, MACHINE_ENTITY.get(), MachineBlockEntity::sidedEnergy);
        event.registerBlockEntity(Capabilities.Item.BLOCK, MACHINE_ENTITY.get(), MachineBlockEntity::sidedItems);
        event.registerBlockEntity(Capabilities.Fluid.BLOCK, MACHINE_ENTITY.get(), MachineBlockEntity::sidedFluids);
        event.registerBlockEntity(Capabilities.Energy.BLOCK, MACHINE_PORT_ENTITY.get(), MachinePortBlockEntity::energy);
        event.registerBlockEntity(Capabilities.Item.BLOCK, MACHINE_PORT_ENTITY.get(), MachinePortBlockEntity::items);
        event.registerBlockEntity(Capabilities.Fluid.BLOCK, MACHINE_PORT_ENTITY.get(), MachinePortBlockEntity::fluids);
        event.registerBlockEntity(Capabilities.Energy.BLOCK, WIRELESS_ACCESS_POINT_ENTITY.get(), WirelessAccessPointBlockEntity::sidedEnergy);
        event.registerBlockEntity(Capabilities.Energy.BLOCK, SPATIAL_ANCHOR_ENTITY.get(), SpatialAnchorBlockEntity::energyHandler);
        event.registerBlockEntity(Capabilities.Fluid.BLOCK, CHEMICAL_TANK_ENTITY.get(), ChemicalTankBlockEntity::fluidHandler);
        event.registerBlockEntity(Capabilities.Item.BLOCK, STORAGE_BIN_ENTITY.get(), StorageBinBlockEntity::itemHandler);
        event.registerBlockEntity(Capabilities.Energy.BLOCK, FLUID_PUMP_ENTITY.get(), FluidPumpBlockEntity::energyHandler);
        event.registerBlockEntity(Capabilities.Fluid.BLOCK, FLUID_PUMP_ENTITY.get(), FluidPumpBlockEntity::fluidHandler);
        event.registerBlockEntity(Capabilities.Energy.BLOCK, QUANTUM_CONNECTOR_ENTITY.get(), QuantumExternalPort::create);
        event.registerBlockEntity(Capabilities.Energy.BLOCK, CHARGING_PAD_ENTITY.get(), ChargingPadBlockEntity::energyHandler);
        event.registerBlockEntity(Capabilities.Item.BLOCK, CHARGING_PAD_ENTITY.get(), ChargingPadBlockEntity::itemHandler);
        event.registerBlockEntity(Capabilities.Item.BLOCK, MATTER_VOID_ENTITY.get(), MatterVoidBlockEntity::itemHandler);
        event.registerBlockEntity(Capabilities.Fluid.BLOCK, MATTER_VOID_ENTITY.get(), MatterVoidBlockEntity::fluidHandler);
        event.registerBlockEntity(Capabilities.Fluid.BLOCK, TRANSPORT_PIPE_ENTITY.get(), TransportPipeBlockEntity::fluidHandler);
        event.registerBlockEntity(Capabilities.Fluid.BLOCK, PIPE_VALVE_ENTITY.get(), PipeValveBlockEntity::fluidHandler);
        event.registerBlockEntity(Capabilities.Item.BLOCK, TRANSPORT_PIPE_ENTITY.get(), TransportPipeBlockEntity::itemHandler);
        event.registerBlockEntity(Capabilities.Item.BLOCK, PIPE_VALVE_ENTITY.get(), PipeValveBlockEntity::itemHandler);
        event.registerItem(Capabilities.Fluid.ITEM, PressurizedCanisterFluidHandler::of,
                PRESSURIZED_CANISTERS.values().stream().map(Supplier::get).toArray(Item[]::new));
        event.registerItem(Capabilities.Energy.ITEM,
                (stack, access) -> new net.neoforged.neoforge.transfer.energy.ItemAccessEnergyHandler(
                        access, WirelessTerminalData.ENERGY.get(), WirelessMatterTerminalItem.CAPACITY,
                        WirelessMatterTerminalItem.MAX_CHARGE_RATE, WirelessMatterTerminalItem.MAX_CHARGE_RATE) {
                    @Override
                    protected net.neoforged.neoforge.transfer.item.ItemResource update(
                            net.neoforged.neoforge.transfer.item.ItemResource resource, int newAmount) {
                        return newAmount <= 0
                                ? resource.without(WirelessTerminalData.ENERGY.get())
                                : resource.with(WirelessTerminalData.ENERGY.get(), newAmount);
                    }
                },
                WIRELESS_MATTER_TERMINAL.get());
        for (var tier : PortableEnergyCellTier.values()) {
            event.registerItem(Capabilities.Energy.ITEM,
                    (stack, access) -> new net.neoforged.neoforge.transfer.energy.ItemAccessEnergyHandler(
                            access, PortableEnergyCellData.ENERGY.get(), tier.capacity(),
                            tier.maxTransfer(), tier.maxTransfer()) {
                        @Override
                        protected net.neoforged.neoforge.transfer.item.ItemResource update(
                                net.neoforged.neoforge.transfer.item.ItemResource resource, int newAmount) {
                            return newAmount <= 0
                                    ? resource.without(PortableEnergyCellData.ENERGY.get())
                                    : resource.with(PortableEnergyCellData.ENERGY.get(), newAmount);
                        }
                    },
                    PORTABLE_ENERGY_CELLS.get(tier).get());
        }
        event.registerItem(Capabilities.Energy.ITEM,
                EnergyCubeItem::itemEnergyHandler,
                ENERGY_CUBES.values().stream().map(block -> block.get().asItem()).toArray(Item[]::new));
    }
}
