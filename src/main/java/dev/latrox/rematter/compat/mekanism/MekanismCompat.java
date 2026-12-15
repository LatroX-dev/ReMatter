package dev.latrox.rematter.compat.mekanism;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.AutomationResourceHandler;
import dev.latrox.rematter.content.ChemicalTankBlockEntity;
import dev.latrox.rematter.content.GasExternalBridge;
import dev.latrox.rematter.content.MachineBlockEntity;
import dev.latrox.rematter.content.MachineKind;
import dev.latrox.rematter.content.MachinePortBlockEntity;
import dev.latrox.rematter.content.MachinePortMode;
import dev.latrox.rematter.content.ModContent;
import dev.latrox.rematter.content.ModSounds;
import dev.latrox.rematter.content.PipeMedium;
import dev.latrox.rematter.content.PipeNetwork;
import dev.latrox.rematter.content.PipeSideOverride;
import dev.latrox.rematter.content.PipeValveBlock;
import dev.latrox.rematter.content.PipeValveBlockEntity;
import dev.latrox.rematter.content.PressurizedCanisterData;
import dev.latrox.rematter.content.PressurizedCanisterItem;
import dev.latrox.rematter.content.SecurityMode;
import dev.latrox.rematter.content.TransferState;
import dev.latrox.rematter.content.TransportPipeBlockEntity;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import mekanism.api.MekanismAPI;
import mekanism.api.chemical.ChemicalResource;
import mekanism.common.capabilities.Capabilities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.TransferPreconditions;
import net.neoforged.neoforge.transfer.access.ItemAccess;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jspecify.annotations.Nullable;

/**
 * Loaded only when Mekanism is present. Compiled against Version Locked 26.1.2-2.11,
 * whose chemical capability is a transactional NeoForge resource handler.
 */
public final class MekanismCompat {
    private static volatile List<ChemicalResource> activeResources = List.of();
    private static volatile List<ChemicalMappings.Mapping> activeMappings = List.of();

    private MekanismCompat() {}

    public static void register(IEventBus modBus) {
        modBus.addListener(MekanismCompat::registerCapabilities);
    }

    private static void registerCapabilities(RegisterCapabilitiesEvent event) {
        try {
            var capability = Capabilities.CHEMICAL.block();
            if (!capability.typeClass().equals(ResourceHandler.class)
                    || !capability.contextClass().equals(Direction.class)) {
                ReMatter.LOGGER.warn("Mekanism chemical integration disabled: incompatible chemical capability; expected Version Locked 26.1.2-2.11 API");
                return;
            }
            List<ChemicalResource> resources = new ArrayList<>();
            List<ChemicalMappings.Mapping> mappings = new ArrayList<>();
            for (var mapping : ChemicalMappings.ALL) {
                Identifier id = Identifier.parse(mapping.chemicalId());
                var chemical = MekanismAPI.CHEMICAL_REGISTRY.get(id);
                if (chemical.isEmpty()) {
                    ReMatter.LOGGER.warn("Mekanism chemical mapping unavailable: missing chemical {}", id);
                    continue;
                }
                resources.add(ChemicalResource.of(chemical.get()));
                mappings.add(mapping);
            }
            List<ChemicalResource> registeredResources = List.copyOf(resources);
            List<ChemicalMappings.Mapping> registeredMappings = List.copyOf(mappings);

            // One handler backed by MachineBlockEntity.matterStoreJournal() so direct Mekanism transfers
            // and ReMatter Gas Pipes share a single SnapshotJournal per physical Drive!
            Map<MachineBlockEntity, MekanismChemicalHandler> handlers = new WeakHashMap<>();
            event.registerBlockEntity(capability, ModContent.MACHINE_ENTITY.get(), (machine, side) -> {
                if (side == null || !allowed(machine) || !machine.allowsPort(side, MachinePortMode.CHEMICAL)) return null;
                var delegate = handlers.computeIfAbsent(machine, owner -> handler(owner, registeredResources, registeredMappings));
                var reference = new WeakReference<>(machine);
                var permitted = (java.util.function.BooleanSupplier) () -> {
                    var owner = reference.get();
                    return owner != null && allowed(owner) && owner.allowsPort(side, MachinePortMode.CHEMICAL);
                };
                return new AutomationResourceHandler<>(delegate, permitted, permitted, delegate.size(), ChemicalResource.EMPTY);
            });

            event.registerBlockEntity(capability, ModContent.CHEMICAL_TANK_ENTITY.get(), (tank, side) -> {
                if (!tank.allowsChemicalSide(side)) return null;
                int mappedCount = registeredResources.size();
                var bridge = new ResourceHandler<ChemicalResource>() {
                    @Override public int size() { return mappedCount + 1; }
                    @Override public ChemicalResource getResource(int index) {
                        if (index == mappedCount) {
                            Identifier extId = tank.storedExternalChemical();
                            if (extId == null || tank.storedAmount() <= 0L) return ChemicalResource.EMPTY;
                            var holder = MekanismAPI.CHEMICAL_REGISTRY.get(extId);
                            if (holder.isEmpty()) return ChemicalResource.EMPTY;
                            var res = ChemicalResource.of(holder.get());
                            return res.isRadioactive() ? ChemicalResource.EMPTY : res;
                        }
                        var stored = tank.storedSubstance();
                        var mapping = registeredMappings.get(index);
                        return !registeredResources.get(index).isRadioactive()
                                && ReMatter.chemistry().isKnown(mapping.matter())
                                && stored != null && stored.equals(mapping.matter())
                                && tank.storedAmount() >= mapping.unitsPerChemical()
                                && ChemicalMappings.exportable(ReMatter.chemistry().synthesisPolicy(), mapping)
                                ? registeredResources.get(index) : ChemicalResource.EMPTY;
                    }
                    @Override public long getAmountAsLong(int index) {
                        if (index == mappedCount) {
                            return tank.storedExternalChemical() != null && !getResource(index).isEmpty() ? tank.storedAmount() : 0L;
                        }
                        var stored = tank.storedSubstance();
                        var mapping = registeredMappings.get(index);
                        if (stored == null || !stored.equals(mapping.matter()) || getResource(index).isEmpty()) return 0L;
                        return tank.storedAmount() / mapping.unitsPerChemical();
                    }
                    @Override public long getCapacityAsLong(int index, ChemicalResource resource) {
                        if (tank.locked()) return 0L;
                        if (index == mappedCount) {
                            if (!tank.filter().isNone() && tank.filter().kind() != dev.latrox.rematter.content.TankFilter.Kind.CHEMICAL) {
                                return 0L;
                            }
                            if (!resource.isEmpty() && !isValid(index, resource)) return 0L;
                            return tank.capacity();
                        }
                        var mapping = registeredMappings.get(index);
                        if (registeredResources.get(index).isRadioactive()
                                || !ReMatter.chemistry().isKnown(mapping.matter())
                                || !tank.supportsSubstance(mapping.matter())) return 0L;
                        if (!resource.isEmpty() && !isValid(index, resource)) return 0L;
                        return tank.capacity() / mapping.unitsPerChemical();
                    }
                    @Override public boolean isValid(int index, ChemicalResource resource) {
                        if (resource.isEmpty() || resource.isRadioactive() || tank.locked()) return false;
                        if (index == mappedCount) {
                            int mIdx = registeredResources.indexOf(resource);
                            if (mIdx >= 0 && ReMatter.chemistry().isKnown(registeredMappings.get(mIdx).matter())) return false;
                            Identifier cid = chemicalId(resource);
                            return cid != null && tank.supportsExternalChemical(cid);
                        }
                        var mapping = registeredMappings.get(index);
                        return registeredResources.get(index).equals(resource)
                                && ReMatter.chemistry().isKnown(mapping.matter())
                                && tank.supportsSubstance(mapping.matter());
                    }
                    @Override public int insert(int index, ChemicalResource resource, int amount, TransactionContext tx) {
                        if (amount <= 0 || !isValid(index, resource)) return 0;
                        if (index == mappedCount) {
                            Identifier cid = chemicalId(resource);
                            return cid == null ? 0 : (int) tank.insertExternalChemical(cid, amount, tx);
                        }
                        var mapping = registeredMappings.get(index);
                        if (!tank.acceptsSubstance(mapping.matter())) return 0;
                        long maxChem = tank.voidExcess()
                                ? amount
                                : Math.min(amount, Math.max(0L, tank.capacity() - tank.storedAmount()) / mapping.unitsPerChemical());
                        int units = (int) Math.min(Integer.MAX_VALUE, maxChem);
                        if (units <= 0) return 0;
                        long inserted = tank.insertSubstance(mapping.matter(), Math.multiplyExact((long) units, mapping.unitsPerChemical()), tx);
                        return (int) (inserted / mapping.unitsPerChemical());
                    }
                    @Override public int extract(int index, ChemicalResource resource, int amount, TransactionContext tx) {
                        if (amount <= 0 || resource.isEmpty() || resource.isRadioactive()) return 0;
                        if (index == mappedCount) {
                            Identifier cid = chemicalId(resource);
                            return cid == null ? 0 : (int) tank.extractExternalChemical(cid, amount, tx);
                        }
                        if (registeredResources.get(index).isRadioactive() || !registeredResources.get(index).equals(resource)) return 0;
                        var mapping = registeredMappings.get(index);
                        if (!ReMatter.chemistry().isKnown(mapping.matter())
                                || !ChemicalMappings.exportable(ReMatter.chemistry().synthesisPolicy(), mapping)) return 0;
                        long availUnits = getAmountAsLong(index);
                        int units = (int) Math.min(amount, availUnits);
                        if (units <= 0) return 0;
                        long extracted = tank.extractSubstance(mapping.matter(), (long) units * mapping.unitsPerChemical(), tx);
                        return (int) (extracted / mapping.unitsPerChemical());
                    }
                };
                return new AutomationResourceHandler<>(bridge, () -> tank.allowsChemicalInput(side),
                        () -> tank.allowsChemicalOutput(side), bridge.size(), ChemicalResource.EMPTY);
            });

            event.registerBlockEntity(capability, ModContent.TRANSPORT_PIPE_ENTITY.get(), (pipe, side) -> {
                if (pipe.medium() != PipeMedium.GAS || side == null || !pipe.networkLive()) return null;
                if (pipe.securityMode() != SecurityMode.PUBLIC || pipe.sideOverride(side) == PipeSideOverride.DISABLED) return null;
                WeakReference<TransportPipeBlockEntity> ref = new WeakReference<>(pipe);
                return gasPushHandler(
                        side,
                        () -> {
                            TransportPipeBlockEntity live = ref.get();
                            if (live == null || !live.networkLive() || live.medium() != PipeMedium.GAS
                                    || live.securityMode() != SecurityMode.PUBLIC
                                    || live.sideOverride(side) == PipeSideOverride.DISABLED) return null;
                            return live.getLevel() instanceof ServerLevel sl ? new LiveGasHost(sl, live.getBlockPos()) : null;
                        },
                        () -> {
                            TransportPipeBlockEntity live = ref.get();
                            if (live == null || !live.networkLive() || !(live.getLevel() instanceof ServerLevel sl)) return 0L;
                            return live.remainingBudget(sl.getGameTime());
                        },
                        res -> {
                            TransportPipeBlockEntity live = ref.get();
                            if (live == null || !live.networkLive() || !(live.getLevel() instanceof ServerLevel sl)) return false;
                            if (!live.connectorRedstoneAllows(sl, side)) return false;
                            Identifier cid = chemicalId(res);
                            int idx = registeredResources.indexOf(res);
                            Identifier primary = (idx >= 0 && ReMatter.chemistry().isKnown(registeredMappings.get(idx).matter()))
                                    ? Identifier.tryParse(registeredMappings.get(idx).matter().id().toString())
                                    : cid;
                            Identifier secondary = (primary != null && !primary.equals(cid)) ? cid : GasExternalBridge.companionId(primary);
                            return live.connectorAllowsResource(side, primary, secondary);
                        },
                        registeredResources, registeredMappings);
            });

            event.registerBlockEntity(capability, ModContent.PIPE_VALVE_ENTITY.get(), (valve, side) -> {
                if (side == null || !PipeValveBlock.connectsSide(valve.getBlockState(), side)) return null;
                if (valve.locked() || !valve.networkLive() || valve.securityMode() != SecurityMode.PUBLIC) return null;
                WeakReference<PipeValveBlockEntity> ref = new WeakReference<>(valve);
                return gasPushHandler(
                        side,
                        () -> {
                            PipeValveBlockEntity live = ref.get();
                            if (live == null || live.locked() || !live.networkLive()
                                    || live.securityMode() != SecurityMode.PUBLIC
                                    || !PipeValveBlock.connectsSide(live.getBlockState(), side)
                                    || !live.allowsDirection(side, side.getOpposite())) return null;
                            return live.getLevel() instanceof ServerLevel sl ? new LiveGasHost(sl, live.getBlockPos()) : null;
                        },
                        () -> {
                            PipeValveBlockEntity live = ref.get();
                            if (live == null || live.locked() || !live.networkLive() || !(live.getLevel() instanceof ServerLevel sl)) return 0L;
                            return Math.min(live.remainingBudget(sl.getGameTime()), PipeValveBlockEntity.MAX_RATE_LIMIT);
                        },
                        res -> {
                            PipeValveBlockEntity live = ref.get();
                            if (live == null || live.locked() || !live.allowsDirection(side, side.getOpposite())) return false;
                            Identifier cid = chemicalId(res);
                            int mIdx = registeredResources.indexOf(res);
                            Identifier mid = (mIdx >= 0 && ReMatter.chemistry().isKnown(registeredMappings.get(mIdx).matter()))
                                    ? Identifier.tryParse(registeredMappings.get(mIdx).matter().id().toString()) : null;
                            return live.allowsResource(mid, cid);
                        },
                        registeredResources, registeredMappings);
            });

            GasExternalBridge.install(createExternalGasAdapter(capability, registeredResources, registeredMappings));
            var itemCapability = Capabilities.CHEMICAL.item();
            if (itemCapability.typeClass().equals(ResourceHandler.class)
                    && itemCapability.contextClass().equals(ItemAccess.class)) {
                activeResources = registeredResources;
                activeMappings = registeredMappings;
                event.registerItem(
                        itemCapability,
                        (stack, access) -> new MekanismCanisterHandler(
                                access,
                                registeredResources,
                                registeredMappings,
                                key -> ReMatter.chemistry().isKnown(key),
                                mapping -> ChemicalMappings.exportable(ReMatter.chemistry().synthesisPolicy(), mapping)),
                        ModContent.PRESSURIZED_CANISTERS.values().stream().map(Supplier::get).toArray(Item[]::new));
            }
            ReMatter.LOGGER.info("Mekanism chemical integration registered {} exact mappings; each requires its chemistry definition (Version Locked 26.1.2-2.11 API)", registeredMappings.size());
        } catch (LinkageError incompatibleApi) {
            ReMatter.LOGGER.warn("Mekanism chemical integration disabled: incompatible API; expected Version Locked 26.1.2-2.11", incompatibleApi);
        }
    }

    public static InteractionResult interactWithMachine(
            ItemStack stack, Level level, BlockPos pos, Player player, InteractionHand hand, @Nullable MachineBlockEntity machine) {
        if (stack.isEmpty() || stack.getItem() instanceof PressurizedCanisterItem || player.isSpectator()) {
            return InteractionResult.TRY_WITH_EMPTY_HAND;
        }
        List<ChemicalResource> resources = activeResources;
        List<ChemicalMappings.Mapping> mappings = activeMappings;
        if (resources.isEmpty() || mappings.isEmpty()) {
            return InteractionResult.TRY_WITH_EMPTY_HAND;
        }
        if (machine != null && machine.kind() == MachineKind.TERMINAL && !player.isShiftKeyDown()) {
            return InteractionResult.TRY_WITH_EMPTY_HAND;
        }
        ResourceHandler<ChemicalResource> itemHandler;
        try {
            @SuppressWarnings("unchecked")
            var resolved = (ResourceHandler<ChemicalResource>)
                    ItemAccess.forPlayerInteraction(player, hand).getCapability(Capabilities.CHEMICAL.item());
            itemHandler = resolved;
        } catch (LinkageError | ClassCastException incompatible) {
            return InteractionResult.TRY_WITH_EMPTY_HAND;
        }
        if (itemHandler == null) {
            return InteractionResult.TRY_WITH_EMPTY_HAND;
        }
        if (level.isClientSide()) {
            return InteractionResult.SUCCESS;
        }
        if (machine == null || !level.mayInteract(player, pos) || !machine.interact(player)
                || TransferState.hasOpenTransaction()) {
            return InteractionResult.SUCCESS;
        }
        if (player.isShiftKeyDown()) {
            if (machine.kind() == MachineKind.TERMINAL && tryDepositChemical(level, pos, player, machine, itemHandler, resources, mappings)) {
                return InteractionResult.SUCCESS;
            }
            tryExtractChemical(level, pos, player, machine, itemHandler, resources, mappings);
            return InteractionResult.SUCCESS;
        }
        tryDepositChemical(level, pos, player, machine, itemHandler, resources, mappings);
        return InteractionResult.SUCCESS;
    }

    private static boolean tryDepositChemical(
            Level level, BlockPos pos, Player player, MachineBlockEntity machine,
            ResourceHandler<ChemicalResource> itemHandler,
            List<ChemicalResource> resources, List<ChemicalMappings.Mapping> mappings) {
        for (int slot = 0; slot < itemHandler.size(); slot++) {
            ChemicalResource stored = itemHandler.getResource(slot);
            if (stored.isEmpty() || stored.isRadioactive()) continue;
            int mappingIndex = resources.indexOf(stored);
            if (mappingIndex < 0) continue;
            var mapping = mappings.get(mappingIndex);
            if (!ReMatter.chemistry().isKnown(mapping.matter())) continue;
            long spaceUnits = availableSpace(machine, player, mapping.matter());
            int maxChem = (int) Math.min(
                    PressurizedCanisterData.CAPACITY / mapping.unitsPerChemical(),
                    spaceUnits / mapping.unitsPerChemical());
            if (maxChem <= 0) continue;
            final int srcSlot = slot;
            var result = PressurizedCanisterItem.transferScaledDeposit(
                    machine, player, mapping.matter(), mapping.unitsPerChemical(), maxChem,
                    (reqChem, tx) -> itemHandler.extract(srcSlot, stored, reqChem, tx));
            if (result.matterUnits() > 0) {
                result.receipt().show(player, mapping.matter());
                ModSounds.play(level, pos, ModSounds.CANISTER_EMPTY);
                return true;
            }
        }
        return false;
    }

    private static boolean tryExtractChemical(
            Level level, BlockPos pos, Player player, MachineBlockEntity machine,
            ResourceHandler<ChemicalResource> itemHandler,
            List<ChemicalResource> resources, List<ChemicalMappings.Mapping> mappings) {
        for (int m = 0; m < mappings.size(); m++) {
            var mapping = mappings.get(m);
            ChemicalResource chem = resources.get(m);
            if (chem.isRadioactive()
                    || !ReMatter.chemistry().isKnown(mapping.matter())
                    || !ChemicalMappings.exportable(ReMatter.chemistry().synthesisPolicy(), mapping)) {
                continue;
            }
            long stockUnits = availableStock(machine, player, mapping.matter());
            int maxChem = (int) Math.min(
                    PressurizedCanisterData.CAPACITY / mapping.unitsPerChemical(),
                    stockUnits / mapping.unitsPerChemical());
            if (maxChem <= 0) continue;
            for (int slot = 0; slot < itemHandler.size(); slot++) {
                final int targetSlot = slot;
                int movedUnits = PressurizedCanisterItem.transferScaledExtract(
                        machine, player, mapping.matter(), mapping.unitsPerChemical(), maxChem,
                        (wholeChem, tx) -> itemHandler.insert(targetSlot, chem, wholeChem, tx));
                if (movedUnits > 0) {
                    PressurizedCanisterItem.notifyExtraction(level, pos, player, mapping.matter(), movedUnits);
                    return true;
                }
            }
        }
        return false;
    }

    private static long availableSpace(MachineBlockEntity machine, Player viewer, SubstanceKey key) {
        return PressurizedCanisterItem.availableSpace(machine, viewer, key);
    }

    private static long availableStock(MachineBlockEntity machine, Player viewer, SubstanceKey key) {
        return PressurizedCanisterItem.availableStock(machine, viewer, key);
    }

    private static MekanismChemicalHandler handler(MachineBlockEntity owner, List<ChemicalResource> resources,
                                                   List<ChemicalMappings.Mapping> mappings) {
        WeakReference<MachineBlockEntity> reference = new WeakReference<>(owner);
        ChemicalTransfers transfers = new ChemicalTransfers(
                () -> {
                    MachineBlockEntity current = reference.get();
                    return current == null ? null : current.matterStoreJournal();
                },
                () -> allowed(reference.get()),
                key -> ReMatter.chemistry().isKnown(key),
                mapping -> ChemicalMappings.exportable(ReMatter.chemistry().synthesisPolicy(), mapping),
                mappings);
        return new MekanismChemicalHandler(transfers, resources);
    }

    private static boolean allowed(@Nullable MachineBlockEntity machine) {
        if (machine == null || !machine.chemicalAutomationAllowed() || machine.securityMode() != SecurityMode.PUBLIC) return false;
        var level = machine.getLevel();
        var server = level == null ? null : level.getServer();
        return server != null && server.isSameThread();
    }

    private static @Nullable Identifier chemicalId(ChemicalResource resource) {
        if (resource == null || resource.isEmpty()) return null;
        return MekanismAPI.CHEMICAL_REGISTRY.getKey(resource.getChemical());
    }

    private record LiveGasHost(ServerLevel level, BlockPos pos) {}

    /**
     * Exact-coverage transactional push helper for scaled chemicals (`unitsPerChemical` = 2, 5, 10).
     * Every attempt executes inside its own nested child transaction and commits ONLY when the exact
     * accepted internal units divide evenly by {@code unit}; partial fractional remainders are always
     * discarded cleanly with zero leaks into {@code parentTx}.
     */
    public static int pushScaledGasExact(long requestedChem, long maxInternalUnits, long unit,
                                         TransactionContext parentTx,
                                         java.util.function.BiFunction<Long, TransactionContext, Long> pushFn) {
        if (requestedChem <= 0L || maxInternalUnits <= 0L || unit <= 0L) return 0;
        long targetChem = Math.min(requestedChem, maxInternalUnits / unit);
        for (int attempt = 0; attempt < 3 && targetChem > 0L; attempt++) {
            long reqUnits = Math.multiplyExact(targetChem, unit);
            long movedUnits;
            try (var child = Transaction.open(parentTx)) {
                movedUnits = pushFn.apply(reqUnits, child);
                if (movedUnits > 0L && movedUnits % unit == 0L) {
                    long whole = movedUnits / unit;
                    if (whole <= targetChem) {
                        child.commit();
                        return (int) whole;
                    }
                }
            }
            long nextChem = movedUnits / unit;
            if (nextChem <= 0L || nextChem >= targetChem) {
                return 0;
            }
            targetChem = nextChem;
        }
        return 0;
    }

    private static ResourceHandler<ChemicalResource> gasPushHandler(
            Direction enteredFace,
            Supplier<@Nullable LiveGasHost> hostSupplier,
            LongSupplier remainingBudgetUnits,
            Predicate<ChemicalResource> acceptPredicate,
            List<ChemicalResource> resources, List<ChemicalMappings.Mapping> mappings) {
        return new ResourceHandler<>() {
            @Override public int size() { return 1; }
            @Override public ChemicalResource getResource(int index) { return ChemicalResource.EMPTY; }
            @Override public long getAmountAsLong(int index) { return 0L; }
            @Override public long getCapacityAsLong(int index, ChemicalResource resource) {
                if (index != 0 || hostSupplier.get() == null) return 0L;
                if (!resource.isEmpty() && !isValid(index, resource)) return 0L;
                long budgetU = remainingBudgetUnits.getAsLong();
                if (!resource.isEmpty()) {
                    int idx = resources.indexOf(resource);
                    if (idx >= 0 && ReMatter.chemistry().isKnown(mappings.get(idx).matter())) {
                        return budgetU / mappings.get(idx).unitsPerChemical();
                    }
                }
                return budgetU;
            }
            @Override public boolean isValid(int index, ChemicalResource resource) {
                return index == 0 && !resource.isEmpty() && !resource.isRadioactive()
                        && hostSupplier.get() != null && acceptPredicate.test(resource);
            }
            @Override public int extract(int index, ChemicalResource resource, int amount, TransactionContext tx) {
                TransferPreconditions.checkNonEmptyNonNegative(resource, amount);
                return 0;
            }
            @Override public int insert(int index, ChemicalResource resource, int amount, TransactionContext tx) {
                TransferPreconditions.checkNonEmptyNonNegative(resource, amount);
                if (index != 0 || amount <= 0 || resource.isRadioactive() || !acceptPredicate.test(resource)) return 0;
                LiveGasHost host = hostSupplier.get();
                if (host == null) return 0;
                long budgetU = remainingBudgetUnits.getAsLong();
                if (budgetU <= 0L) return 0;

                Identifier cid = chemicalId(resource);
                int idx = resources.indexOf(resource);
                if (idx >= 0) {
                    var mapping = mappings.get(idx);
                    if (ReMatter.chemistry().isKnown(mapping.matter())) {
                        long unit = mapping.unitsPerChemical();
                        return pushScaledGasExact(amount, budgetU, unit, tx,
                                (reqU, childTx) -> PipeNetwork.pushGasTransactional(
                                        host.level(), host.pos(), enteredFace,
                                        PipeNetwork.AccessContext.ANONYMOUS_PUBLIC,
                                        mapping.matter(), cid, reqU, childTx));
                    }
                }
                if (cid == null) return 0;
                long req = Math.min(amount, budgetU);
                return (int) PipeNetwork.pushGasTransactional(host.level(), host.pos(), enteredFace,
                        PipeNetwork.AccessContext.ANONYMOUS_PUBLIC, null, cid, req, tx);
            }
        };
    }

    private static GasExternalBridge.Adapter createExternalGasAdapter(
            net.neoforged.neoforge.capabilities.BlockCapability<ResourceHandler<ChemicalResource>, @Nullable Direction> capability,
            List<ChemicalResource> resources, List<ChemicalMappings.Mapping> mappings) {
        Map<Identifier, ChemicalMappings.Mapping> matterToMapping = new HashMap<>();
        Map<Identifier, ChemicalMappings.Mapping> extToMapping = new HashMap<>();
        for (var mapping : mappings) {
            Identifier cid = Identifier.tryParse(mapping.chemicalId());
            Identifier mid = Identifier.tryParse(mapping.matter().id().toString());
            if (cid != null && mid != null) {
                matterToMapping.put(mid, mapping);
                extToMapping.put(cid, mapping);
            }
        }

        return new GasExternalBridge.Adapter() {
            private boolean isOwnNode(Level level, BlockPos pos) {
                var be = level.getBlockEntity(pos);
                return be instanceof TransportPipeBlockEntity
                        || be instanceof PipeValveBlockEntity
                        || be instanceof ChemicalTankBlockEntity
                        || be instanceof MachineBlockEntity
                        || be instanceof MachinePortBlockEntity;
            }

            @Override
            public boolean hasExternalChemicalEndpoint(Level level, BlockPos pos, Direction side) {
                if (isOwnNode(level, pos)) return false;
                return level.getCapability(capability, pos, side) != null;
            }

            @Override
            public boolean isValidExternalChemical(Identifier chemicalId) {
                var holder = MekanismAPI.CHEMICAL_REGISTRY.get(chemicalId);
                if (holder.isEmpty()) return false;
                return !ChemicalResource.of(holder.get()).isRadioactive();
            }

            @Override
            public long unitsPerExternalChemical(Identifier chemicalId) {
                var mapping = extToMapping.get(chemicalId);
                return mapping != null && ReMatter.chemistry().isKnown(mapping.matter())
                        ? mapping.unitsPerChemical() : 1L;
            }

            @Override
            public @Nullable Identifier equivalentExternalId(Identifier matterId) {
                var mapping = matterToMapping.get(matterId);
                return mapping != null && ReMatter.chemistry().isKnown(mapping.matter())
                        ? Identifier.tryParse(mapping.chemicalId()) : null;
            }

            @Override
            public @Nullable Identifier equivalentMatterId(Identifier externalId) {
                var mapping = extToMapping.get(externalId);
                return mapping != null && ReMatter.chemistry().isKnown(mapping.matter())
                        ? Identifier.tryParse(mapping.matter().id().toString()) : null;
            }

            @Override
            public long measureExternalChemical(ServerLevel level, BlockPos pos, Direction side, @Nullable Identifier filterId) {
                if (isOwnNode(level, pos)) return 0L;
                ResourceHandler<ChemicalResource> handler = level.getCapability(capability, pos, side);
                if (handler == null) return 0L;
                long total = 0L;
                for (int i = 0; i < handler.size(); i++) {
                    ChemicalResource res = handler.getResource(i);
                    if (res.isEmpty() || res.isRadioactive()) continue;
                    Identifier cid = chemicalId(res);
                    if (cid == null) continue;
                    int idx = resources.indexOf(res);
                    boolean knownMapping = idx >= 0 && ReMatter.chemistry().isKnown(mappings.get(idx).matter());
                    Identifier mid = knownMapping ? Identifier.tryParse(mappings.get(idx).matter().id().toString()) : null;
                    if (filterId != null
                            && !GasExternalBridge.idsEquivalent(filterId, cid)
                            && !GasExternalBridge.idsEquivalent(filterId, mid)) {
                        continue;
                    }
                    long rawAmt = Math.max(0L, handler.getAmountAsLong(i));
                    long scale = knownMapping ? mappings.get(idx).unitsPerChemical() : 1L;
                    long normalized = GasExternalBridge.saturatingMultiply(rawAmt, scale);
                    total = GasExternalBridge.saturatingAdd(total, normalized);
                }
                return total;
            }

            @Override
            public List<GasExternalBridge.ExtractedGas> listExtractable(
                    ServerLevel level, BlockPos pos, Direction side, long maxAmount, int startSlotOffset, int maxCandidates) {
                if (isOwnNode(level, pos) || maxAmount <= 0L || maxCandidates <= 0) return List.of();
                ResourceHandler<ChemicalResource> handler = level.getCapability(capability, pos, side);
                if (handler == null || handler.size() <= 0) return List.of();
                int slots = handler.size();
                int start = Math.floorMod(startSlotOffset, slots);
                var attempted = new LinkedHashSet<Identifier>();
                var out = new ArrayList<GasExternalBridge.ExtractedGas>();
                for (int i = 0; i < slots && out.size() < maxCandidates; i++) {
                    int slot = (start + i) % slots;
                    ChemicalResource res = handler.getResource(slot);
                    if (res.isEmpty() || res.isRadioactive() || handler.getAmountAsLong(slot) <= 0L) continue;
                    Identifier cid = chemicalId(res);
                    if (cid == null || !attempted.add(cid)) continue;
                    int idx = resources.indexOf(res);
                    if (idx >= 0 && ReMatter.chemistry().isKnown(mappings.get(idx).matter())) {
                        var mapping = mappings.get(idx);
                        long maxChem = maxAmount / mapping.unitsPerChemical();
                        if (maxChem <= 0L) continue;
                        int sim;
                        try (var tx = Transaction.openRoot()) {
                            // Simulate via unindexed extract to match extractExternal even if an earlier slot is input-only.
                            sim = handler.extract(res, (int) Math.min(Integer.MAX_VALUE, maxChem), tx);
                        }
                        if (sim > 0) {
                            out.add(new GasExternalBridge.ExtractedGas(mapping.matter(), cid,
                                    GasExternalBridge.saturatingMultiply(sim, mapping.unitsPerChemical())));
                        }
                    } else {
                        int sim;
                        try (var tx = Transaction.openRoot()) {
                            sim = handler.extract(res, (int) Math.min(Integer.MAX_VALUE, maxAmount), tx);
                        }
                        if (sim > 0) {
                            out.add(new GasExternalBridge.ExtractedGas(null, cid, sim));
                        }
                    }
                }
                return out;
            }

            @Override
            public long extractExternal(ServerLevel level, BlockPos pos, Direction side,
                                        @Nullable SubstanceKey matterKey, @Nullable Identifier externalId,
                                        long amount, TransactionContext tx) {
                if (isOwnNode(level, pos) || amount <= 0L) return 0L;
                ResourceHandler<ChemicalResource> handler = level.getCapability(capability, pos, side);
                if (handler == null) return 0L;
                if (matterKey != null) {
                    for (int m = 0; m < mappings.size(); m++) {
                        var mapping = mappings.get(m);
                        if (!mapping.matter().equals(matterKey)) continue;
                        ChemicalResource res = resources.get(m);
                        if (res.isRadioactive() || !ReMatter.chemistry().isKnown(mapping.matter())) return 0L;
                        long reqChem = amount / mapping.unitsPerChemical();
                        if (reqChem <= 0L) return 0L;
                        int pulled = handler.extract(res, (int) Math.min(Integer.MAX_VALUE, reqChem), tx);
                        return (long) pulled * mapping.unitsPerChemical();
                    }
                }
                if (externalId != null) {
                    var holder = MekanismAPI.CHEMICAL_REGISTRY.get(externalId);
                    if (holder.isEmpty()) return 0L;
                    ChemicalResource res = ChemicalResource.of(holder.get());
                    if (res.isRadioactive()) return 0L;
                    return handler.extract(res, (int) Math.min(Integer.MAX_VALUE, amount), tx);
                }
                return 0L;
            }

            @Override
            public long insertExternal(ServerLevel level, BlockPos pos, Direction side,
                                       @Nullable SubstanceKey matterKey, @Nullable Identifier externalId,
                                       long amount, TransactionContext tx) {
                if (isOwnNode(level, pos) || amount <= 0L) return 0L;
                ResourceHandler<ChemicalResource> handler = level.getCapability(capability, pos, side);
                if (handler == null) return 0L;
                if (matterKey != null) {
                    for (int m = 0; m < mappings.size(); m++) {
                        var mapping = mappings.get(m);
                        if (!mapping.matter().equals(matterKey)) continue;
                        ChemicalResource res = resources.get(m);
                        if (res.isRadioactive()
                                || !ReMatter.chemistry().isKnown(mapping.matter())
                                || !ChemicalMappings.exportable(ReMatter.chemistry().synthesisPolicy(), mapping)) {
                            return 0L;
                        }
                        long reqChem = amount / mapping.unitsPerChemical();
                        if (reqChem <= 0L) return 0L;
                        int pushed = handler.insert(res, (int) Math.min(Integer.MAX_VALUE, reqChem), tx);
                        return (long) pushed * mapping.unitsPerChemical();
                    }
                }
                if (externalId != null) {
                    var holder = MekanismAPI.CHEMICAL_REGISTRY.get(externalId);
                    if (holder.isEmpty()) return 0L;
                    ChemicalResource res = ChemicalResource.of(holder.get());
                    if (res.isRadioactive()) return 0L;
                    return handler.insert(res, (int) Math.min(Integer.MAX_VALUE, amount), tx);
                }
                return 0L;
            }

            @SuppressWarnings("unchecked")
            private @Nullable ResourceHandler<ChemicalResource> itemChemicalHandler(ItemAccess access) {
                var itemCap = Capabilities.CHEMICAL.item();
                if (!itemCap.typeClass().equals(ResourceHandler.class)
                        || !itemCap.contextClass().equals(ItemAccess.class)) return null;
                return (ResourceHandler<ChemicalResource>) access.getCapability((net.neoforged.neoforge.capabilities.ItemCapability<?, ItemAccess>) itemCap);
            }

            @Override
            public boolean isChemicalItem(ItemStack stack) {
                if (stack.isEmpty()) return false;
                return itemChemicalHandler(ItemAccess.forStack(stack)) != null;
            }

            @Override
            public boolean hasChemicalContents(ItemStack stack) {
                if (stack.isEmpty()) return false;
                ResourceHandler<ChemicalResource> cap = itemChemicalHandler(ItemAccess.forStack(stack));
                if (cap == null) return false;
                for (int i = 0; i < cap.size(); i++) {
                    ChemicalResource res = cap.getResource(i);
                    if (!res.isEmpty() && !res.isRadioactive() && cap.getAmountAsLong(i) > 0L) return true;
                }
                return false;
            }

            @Override
            public long drainChemicalItem(ItemAccess itemAccess, ChemicalTankBlockEntity tank, long maxRate, TransactionContext tx) {
                if (maxRate <= 0L || tank.locked()) return 0L;
                ResourceHandler<ChemicalResource> cap = itemChemicalHandler(itemAccess);
                if (cap == null) return 0L;
                for (int i = 0; i < cap.size(); i++) {
                    ChemicalResource res = cap.getResource(i);
                    if (res.isEmpty() || res.isRadioactive() || cap.getAmountAsLong(i) <= 0L) continue;
                    Identifier cid = chemicalId(res);
                    if (cid == null) continue;
                    int idx = resources.indexOf(res);
                    if (idx >= 0 && ReMatter.chemistry().isKnown(mappings.get(idx).matter())) {
                        var mapping = mappings.get(idx);
                        if (!tank.acceptsSubstance(mapping.matter())) continue;
                        long unit = mapping.unitsPerChemical();
                        long roomUnits = tank.voidExcess()
                                ? maxRate / unit
                                : Math.min(Math.max(0L, tank.capacity() - tank.storedAmount()), maxRate) / unit;
                        int req = (int) Math.min(Integer.MAX_VALUE, roomUnits);
                        if (req <= 0) continue;
                        int simPulled;
                        try (var sim = Transaction.open(tx)) { simPulled = cap.extract(res, req, sim); }
                        if (simPulled <= 0) continue;
                        try (var child = Transaction.open(tx)) {
                            int pulled = cap.extract(res, simPulled, child);
                            if (pulled <= 0) continue;
                            long internal = Math.multiplyExact((long) pulled, unit);
                            long inserted = tank.insertSubstance(mapping.matter(), internal, child);
                            if (inserted == internal) {
                                child.commit();
                                return inserted;
                            }
                        }
                    } else {
                        if (!tank.acceptsExternalChemical(cid)) continue;
                        long unit = unitsPerExternalChemical(cid);
                        long budgetExt = maxRate / unit;
                        long roomExt = tank.voidExcess()
                                ? budgetExt
                                : Math.min(Math.max(0L, tank.capacity() - tank.storedAmount()), budgetExt);
                        int req = (int) Math.min(Integer.MAX_VALUE, roomExt);
                        if (req <= 0) continue;
                        int simPulled;
                        try (var sim = Transaction.open(tx)) { simPulled = cap.extract(res, req, sim); }
                        if (simPulled <= 0) continue;
                        try (var child = Transaction.open(tx)) {
                            int pulled = cap.extract(res, simPulled, child);
                            if (pulled <= 0) continue;
                            long inserted = tank.insertExternalChemical(cid, pulled, child);
                            if (inserted == pulled) {
                                child.commit();
                                return inserted;
                            }
                        }
                    }
                }
                return 0L;
            }

            @Override
            public List<Identifier> listExternalChemicals() {
                var out = new ArrayList<Identifier>();
                for (var entry : MekanismAPI.CHEMICAL_REGISTRY.entrySet()) {
                    Identifier cid = entry.getKey().identifier();
                    if (cid == null || cid.toString().length() > dev.latrox.rematter.content.CellPartitionData.MAX_ID_LENGTH) continue;
                    if (!isValidExternalChemical(cid)) continue;
                    if (equivalentMatterId(cid) != null) continue;
                    out.add(cid);
                }
                out.sort(Identifier::compareTo);
                return out;
            }

            @Override
            public @Nullable Identifier chemicalFromItem(ItemStack stack) {
                if (stack.isEmpty()) return null;
                ResourceHandler<ChemicalResource> cap = itemChemicalHandler(ItemAccess.forStack(stack));
                if (cap == null) return null;
                for (int i = 0; i < cap.size(); i++) {
                    ChemicalResource res = cap.getResource(i);
                    if (res.isEmpty() || cap.getAmountAsLong(i) <= 0L || res.isRadioactive()) continue;
                    Identifier cid = MekanismAPI.CHEMICAL_REGISTRY.getKey(res.getChemical());
                    if (cid != null && cid.toString().length() <= dev.latrox.rematter.content.CellPartitionData.MAX_ID_LENGTH) return cid;
                }
                return null;
            }

            @Override
            public GasExternalBridge.@Nullable TankSummary readTankSummary(ServerLevel level, BlockPos pos, Direction side, int tankIndex) {
                if (level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null) return null;
                var be = level.getBlockEntity(pos);
                if (be instanceof dev.latrox.rematter.content.ChemicalTankBlockEntity
                        || be instanceof dev.latrox.rematter.content.MachineBlockEntity
                        || be instanceof dev.latrox.rematter.content.MachinePortBlockEntity) {
                    return null;
                }
                if (be != null && be.getClass().getPackageName().startsWith("dev.latrox.rematter.")) {
                    return null;
                }
                try {
                    ResourceHandler<ChemicalResource> cap = level.getCapability(capability, pos, side);
                    if (cap == null) return null;
                    int size = cap.size();
                    if (size <= 0) return null;
                    if (tankIndex >= 0) {
                        if (tankIndex >= size) return null;
                        ChemicalResource res = cap.getResource(tankIndex);
                        if (res == null) return null;
                        long amt = Math.max(0L, cap.getAmountAsLong(tankIndex));
                        if (!res.isEmpty() && amt > 0L) {
                            if (res.isRadioactive()) return null;
                            Identifier cid = MekanismAPI.CHEMICAL_REGISTRY.getKey(res.getChemical());
                            long rawCap = cap.getCapacityAsLong(tankIndex, res);
                            long tankCap = Math.max(amt, rawCap);
                            if (tankCap <= 0L) return null;
                            int tint = 0xFF000000 | (res.getChemicalTint() & 0x00FFFFFF);
                            return new GasExternalBridge.TankSummary(cid, amt, tankCap, tint);
                        }
                        long emptyCap = Math.max(0L, cap.getCapacityAsLong(tankIndex, ChemicalResource.EMPTY));
                        return emptyCap > 0L ? new GasExternalBridge.TankSummary(null, 0L, emptyCap, 0) : null;
                    }
                    int scanned = Math.min(size, 64);
                    long firstEmptyCap = 0L;
                    for (int i = 0; i < scanned; i++) {
                        ChemicalResource res = cap.getResource(i);
                        if (res == null) continue;
                        long amt = Math.max(0L, cap.getAmountAsLong(i));
                        if (!res.isEmpty() && amt > 0L) {
                            if (res.isRadioactive()) continue;
                            Identifier cid = MekanismAPI.CHEMICAL_REGISTRY.getKey(res.getChemical());
                            long rawCap = cap.getCapacityAsLong(i, res);
                            long tankCap = Math.max(amt, rawCap);
                            if (tankCap <= 0L) continue;
                            int tint = 0xFF000000 | (res.getChemicalTint() & 0x00FFFFFF);
                            return new GasExternalBridge.TankSummary(cid, amt, tankCap, tint);
                        }
                        if (firstEmptyCap == 0L) {
                            firstEmptyCap = Math.max(0L, cap.getCapacityAsLong(i, ChemicalResource.EMPTY));
                        }
                    }
                    return firstEmptyCap > 0L ? new GasExternalBridge.TankSummary(null, 0L, firstEmptyCap, 0) : null;
                } catch (RuntimeException ignored) {
                    return null;
                }
            }

            @Override
            public long fillChemicalItem(ItemAccess itemAccess, ChemicalTankBlockEntity tank, long maxRate, TransactionContext tx) {
                if (maxRate <= 0L || tank.locked() || tank.storedAmount() <= 0L) return 0L;
                ResourceHandler<ChemicalResource> cap = itemChemicalHandler(itemAccess);
                if (cap == null) return 0L;
                SubstanceKey stored = tank.storedSubstance();
                if (stored != null) {
                    for (int m = 0; m < mappings.size(); m++) {
                        var mapping = mappings.get(m);
                        if (!mapping.matter().equals(stored)) continue;
                        ChemicalResource res = resources.get(m);
                        if (res.isRadioactive()
                                || !ReMatter.chemistry().isKnown(mapping.matter())
                                || !ChemicalMappings.exportable(ReMatter.chemistry().synthesisPolicy(), mapping)) {
                            return 0L;
                        }
                        long unit = mapping.unitsPerChemical();
                        int req = (int) Math.min(Integer.MAX_VALUE, Math.min(tank.storedAmount(), maxRate) / unit);
                        if (req <= 0) return 0L;
                        int simAcc;
                        try (var sim = Transaction.open(tx)) { simAcc = cap.insert(res, req, sim); }
                        if (simAcc <= 0) return 0L;
                        try (var child = Transaction.open(tx)) {
                            int accepted = cap.insert(res, simAcc, child);
                            if (accepted <= 0) return 0L;
                            long internal = Math.multiplyExact((long) accepted, unit);
                            long extracted = tank.extractSubstance(stored, internal, child);
                            if (extracted == internal) {
                                child.commit();
                                return extracted;
                            }
                        }
                        return 0L;
                    }
                    return 0L;
                }
                Identifier extId = tank.storedExternalChemical();
                if (extId != null) {
                    var holder = MekanismAPI.CHEMICAL_REGISTRY.get(extId);
                    if (holder.isEmpty()) return 0L;
                    ChemicalResource res = ChemicalResource.of(holder.get());
                    if (res.isRadioactive()) return 0L;
                    long unit = unitsPerExternalChemical(extId);
                    long budgetExt = maxRate / unit;
                    int req = (int) Math.min(Integer.MAX_VALUE, Math.min(tank.storedAmount(), budgetExt));
                    if (req <= 0) return 0L;
                    int simAcc;
                    try (var sim = Transaction.open(tx)) { simAcc = cap.insert(res, req, sim); }
                    if (simAcc <= 0) return 0L;
                    try (var child = Transaction.open(tx)) {
                        int accepted = cap.insert(res, simAcc, child);
                        if (accepted <= 0) return 0L;
                        long extracted = tank.extractExternalChemical(extId, accepted, child);
                        if (extracted == accepted) {
                            child.commit();
                            return extracted;
                        }
                    }
                }
                return 0L;
            }
        };
    }
}
