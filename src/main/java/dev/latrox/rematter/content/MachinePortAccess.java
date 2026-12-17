package dev.latrox.rematter.content;

import dev.latrox.rematter.content.preparation.PreparationTier;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.energy.EnergyHandler;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.fluid.FluidStacksResourceHandler;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.item.VanillaContainerWrapper;
import net.neoforged.neoforge.transfer.transaction.RootCommitJournal;
import org.jspecify.annotations.Nullable;

/** Sided capabilities, automation permissions and live revalidation of automatic output. */
final class MachinePortAccess {
    private final MachineBlockEntity machine;
    private final MachineRedstone redstone;
    private final FluidStacksResourceHandler fluids;
    private final ResourceHandler<FluidResource> automatedFluids;
    private boolean pushingOutputs;

    MachinePortAccess(MachineBlockEntity machine, MachineRedstone redstone, FluidStacksResourceHandler fluids) {
        this.machine = machine;
        this.redstone = redstone;
        this.fluids = fluids;
        automatedFluids = new AutomationResourceHandler<>(fluids, this::automationAllowed, 1, FluidResource.EMPTY);
    }

    /** A capability invalidation alone does not wake pipes that cached a missing connection. */
    static void refreshConnections(ServerLevel server, BlockPos pos) {
        if (!LoadedChunks.contains(server, pos)) return;
        server.invalidateCapabilities(pos);
        if (FluidPumpBlockEntity.isUpdateRegionLoaded(server, pos)) {
            server.updateNeighborsAt(pos, server.getBlockState(pos).getBlock());
        } else {
            // At a chunk boundary, only query loaded endpoints.
            TransportPipeBlock.refreshAround(server, pos);
        }
    }

    boolean automationAllowed() {
        return machine.automation() && !machine.networkControlled() && machine.networkLive() && machine.industrialStructureReady();
    }

    private boolean supportsFluidAccess() {
        return machine.kind().decomposition() || machine.kind().synthesis()
                || (machine.kind() == MachineKind.NETWORK_INTERFACE && fluids.getAmountAsLong(0) > 0);
    }

    @Nullable EnergyHandler sidedEnergy(@Nullable Direction side) {
        if (machine.kind().generator()) {
            return machine.allowsPowerOutput(side)
                    ? new PortEnergyHandler(machine.extensions().output(), () -> machine.networkLive() && machine.allowsPowerOutput(side))
                    : null;
        }
        if (!machine.kind().processes() || IndustrialStructure.isIndustrial(machine.kind()) || PreparationTier.manual(machine.kind())
                || !machine.allowsPort(side, MachinePortMode.POWER)) return null;
        return new PortEnergyHandler(machine.energy(), () -> machine.networkLive() && machine.allowsPort(side, MachinePortMode.POWER));
    }

    @Nullable ResourceHandler<FluidResource> sidedFluids(@Nullable Direction side) {
        if (IndustrialStructure.isIndustrial(machine.kind())) return null;
        if (!machine.automation() || !supportsFluidAccess()
                || !machine.allowsPort(side, MachinePortMode.FLUID_INPUT) && !machine.allowsPort(side, MachinePortMode.FLUID_OUTPUT)) return null;
        return new AutomationResourceHandler<>(automatedFluids,
                () -> machine.kind().decomposition() && machine.allowsPort(side, MachinePortMode.FLUID_INPUT),
                () -> machine.allowsPort(side, MachinePortMode.FLUID_OUTPUT), 1, FluidResource.EMPTY);
    }

    ResourceHandler<FluidResource> industrialFluids() {
        return new AutomationResourceHandler<>(automatedFluids,
                () -> machine.kind().decomposition() && automationAllowed(),
                () -> (machine.kind().decomposition() || machine.kind().synthesis()) && automationAllowed(), 1, FluidResource.EMPTY);
    }

    ResourceHandler<FluidResource> playerFluidHandler() {
        if (machine.kind().decomposition()) return fluids;
        return new AutomationResourceHandler<>(fluids, () -> false, () -> true, 1, FluidResource.EMPTY);
    }

    private int[] externalItemSlots(boolean preparation) {
        if (machine.kind().isEnergyMatrix() || machine.kind().passiveGenerator()) return new int[0];
        if (machine.kind().hasChargeSlot()) return new int[]{0};
        return preparation ? new int[]{0, 3, 4, 1} : new int[]{0, 1};
    }

    ResourceHandler<ItemResource> automatedItems(Direction side) {
        Objects.requireNonNull(side);
        return new IndustrialItemHandler(VanillaContainerWrapper.of(machine),
                () -> allowsItemInput(side), () -> allowsItemOutput(side),
                externalItemSlots(PreparationTier.isPreparation(machine.kind())),
                slot -> (!machine.kind().hasChargeSlot() && slot == 1) || machine.recoverySlot(slot));
    }

    @Nullable ResourceHandler<ItemResource> sidedItems(@Nullable Direction side) {
        if (side == null || !machine.automation() || IndustrialStructure.isIndustrial(machine.kind()) || machine.kind().isStorage()
                || !machine.allowsPort(side, MachinePortMode.ITEM_INPUT) && !machine.allowsPort(side, MachinePortMode.ITEM_OUTPUT)) return null;
        return automatedItems(side);
    }

    ResourceHandler<ItemResource> industrialItems() {
        return new IndustrialItemHandler(VanillaContainerWrapper.of(machine),
                this::automationAllowed, this::automationAllowed,
                externalItemSlots(PreparationTier.industrial(machine.kind())),
                slot -> (!machine.kind().hasChargeSlot() && slot == 1) || machine.recoverySlot(slot));
    }

    boolean chemicalAutomationAllowed() {
        return machine.kind().isStorage() && machine.networkStorageStatus().equals("ready") && automationAllowed();
    }

    private boolean visibleTo(@Nullable UUID actorOwner, SecurityMode actorMode) {
        return MachineMatterNetwork.visible(actorMode, machine.securityMode())
                && MachineAccess.canConnectCableToDevice(machine.getLevel(), actorOwner, actorMode,
                        machine.networkOwner(), machine.securityMode());
    }

    boolean allowsGasPipeAccess(@Nullable Direction side, @Nullable UUID actorOwner, SecurityMode actorMode) {
        return side != null && machine.networkLive() && chemicalAutomationAllowed()
                && machine.allowsPort(side, MachinePortMode.CHEMICAL) && visibleTo(actorOwner, actorMode);
    }

    boolean canConnectFluidPipe(@Nullable Direction side, @Nullable UUID actorOwner, SecurityMode actorMode) {
        return side != null && machine.networkLive() && machine.automation() && !IndustrialStructure.isIndustrial(machine.kind())
                && supportsFluidAccess() && (machine.allowsPort(side, MachinePortMode.FLUID_INPUT)
                || machine.allowsPort(side, MachinePortMode.FLUID_OUTPUT)) && visibleTo(actorOwner, actorMode);
    }

    boolean canConnectItemPipe(@Nullable Direction side, @Nullable UUID actorOwner, SecurityMode actorMode) {
        if (side == null || !machine.networkLive() || !machine.automation()
                || IndustrialStructure.isIndustrial(machine.kind()) || machine.kind().isStorage()) return false;
        boolean supportsItems = MachinePortMode.ITEM_INPUT.supported(machine.kind()) || MachinePortMode.ITEM_OUTPUT.supported(machine.kind());
        return supportsItems && (machine.allowsPort(side, MachinePortMode.ITEM_INPUT)
                || machine.allowsPort(side, MachinePortMode.ITEM_OUTPUT)) && visibleTo(actorOwner, actorMode);
    }

    void pushConfiguredOutputs(ServerLevel server, RootCommitJournal itemVisualCommit) {
        if (pushingOutputs || !redstone.allowsEject()) return;
        boolean hasItem = !machine.stack(1).isEmpty() && MachinePortMode.ITEM_OUTPUT.supported(machine.kind());
        boolean hasFluid = fluids.getAmountAsLong(0) > 0 && MachinePortMode.FLUID_OUTPUT.supported(machine.kind());
        if (!hasItem && !hasFluid) return;
        pushingOutputs = true;
        try {
            var itemSource = VanillaContainerWrapper.of(machine);
            for (var side : MachinePortMode.Side.values()) {
                if (!canEject()) return;
                if (!PortSides.available(machine.kind(), side)) continue;
                MachinePortMode mode = machine.portMode(side);
                if (mode != MachinePortMode.ITEM_OUTPUT && mode != MachinePortMode.FLUID_OUTPUT) continue;
                Direction front = machine.getBlockState().getValue(MachineBlock.FACING);
                Direction outward = side.world(front);
                UUID owner = machine.networkOwner();
                SecurityMode security = machine.securityMode();
                var ctx = new PipeNetwork.AccessContext(owner, security);
                if (mode == MachinePortMode.ITEM_OUTPUT && !machine.stack(1).isEmpty()) {
                    ItemStack out = machine.stack(1);
                    PipeNetwork.pushItemAutoEject(server, machine.getBlockPos(), outward, ctx,
                            itemSource, 1, ItemResource.of(out), out.getCount(), itemVisualCommit,
                            () -> stillEjecting(owner, security, outward, mode));
                } else if (mode == MachinePortMode.FLUID_OUTPUT && fluids.getAmountAsLong(0) > 0) {
                    FluidResource resource = fluids.getResource(0);
                    int available = (int) Math.min(Integer.MAX_VALUE, fluids.getAmountAsLong(0));
                    PipeNetwork.pushFluidAutoEject(server, machine.getBlockPos(), outward, ctx,
                            fluids, 0, resource, available, () -> stillEjecting(owner, security, outward, mode));
                }
            }
        } finally {
            pushingOutputs = false;
        }
    }

    private boolean canEject() {
        return machine.networkLive() && machine.autoEject() && automationAllowed() && redstone.allowsEject();
    }

    private boolean stillEjecting(@Nullable UUID owner, SecurityMode security, Direction outward, MachinePortMode mode) {
        return canEject() && Objects.equals(machine.networkOwner(), owner) && machine.securityMode() == security
                && machine.portMode(outward) == mode;
    }

    boolean canTakeItem(int index) {
        return automationAllowed() && !IndustrialStructure.isIndustrial(machine.kind()) && !machine.kind().isStorage()
                && ((!machine.kind().hasChargeSlot() && index == 1) || machine.recoverySlot(index));
    }

    private boolean allowsItemInput(Direction side) {
        return automationAllowed() && !machine.kind().isStorage() && !IndustrialStructure.isIndustrial(machine.kind()) && machine.allowsPort(side, MachinePortMode.ITEM_INPUT);
    }

    private boolean allowsItemOutput(Direction side) {
        return automationAllowed() && !machine.kind().isStorage() && !IndustrialStructure.isIndustrial(machine.kind()) && machine.allowsPort(side, MachinePortMode.ITEM_OUTPUT);
    }

    int[] slotsForFace(Direction side) {
        boolean input = allowsItemInput(side), output = allowsItemOutput(side);
        if (machine.kind().hasChargeSlot()) {
            return input && machine.kind().crystalGenerator() ? new int[]{0} : new int[0];
        }
        if (!input) return output ? (PreparationTier.isPreparation(machine.kind()) ? new int[]{1, 3, 4} : new int[]{1}) : new int[0];
        if (PreparationTier.isPreparation(machine.kind())) return output ? new int[]{0, 3, 4, 1} : new int[]{0, 3, 4};
        return output ? new int[]{0, 1} : new int[]{0};
    }

    boolean canPlaceItemThroughFace(int index, ItemStack stack, Direction side) {
        return allowsItemInput(side) && (index == 0 || PreparationTier.isPreparation(machine.kind()) && (index == 3 || index == 4)) && machine.canPlaceItem(index, stack);
    }

    boolean canTakeItemThroughFace(int index, Direction side) {
        return allowsItemOutput(side) && ((!machine.kind().hasChargeSlot() && index == 1) || machine.recoverySlot(index));
    }
}
