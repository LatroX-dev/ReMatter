package dev.latrox.rematter.content;

import static dev.latrox.rematter.content.ChemicalTankBlockEntity.exactFluidTotal;
import static dev.latrox.rematter.content.ChemicalTankBlockEntity.preservedExactFill;

import dev.latrox.rematter.chemistry.SubstanceKey;
import java.util.Optional;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.access.ItemAccess;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.fluid.FluidUtil;
import net.neoforged.neoforge.transfer.item.VanillaContainerWrapper;
import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;

/** Player-held canisters and buckets. Validate exact component preservation before extracting. */
final class TankHandTransfer {
    private TankHandTransfer() {}

    static boolean interactCanister(ChemicalTankBlockEntity tank, ResourceHandler<FluidResource> fluidBridge,
                                     Player player, ItemStack stack) {
        if (!tank.networkLive() || player.isSpectator() || !tank.canAccess(player) || stack.getCount() != 1
                || !(stack.getItem() instanceof PressurizedCanisterItem canisterItem)
                || TransferState.hasOpenTransaction()) return false;
        int canCap = canisterItem.capacity();
        PressurizedCanisterData.State state = PressurizedCanisterData.read(stack);

        // A failed top-up must never fall back to depositing or voiding the held contents.
        if (state instanceof PressurizedCanisterData.State.Matter matter) {
            return transferMatter(tank, player, stack, matter, canCap);
        }
        if (state instanceof PressurizedCanisterData.State.Fluid fluid) {
            return transferFluid(tank, fluidBridge, player, stack, fluid, canCap);
        }
        return state instanceof PressurizedCanisterData.State.Empty && tank.storedAmount() > 0L
                && fillEmptyCanister(tank, fluidBridge, stack, canCap);
    }

    private static boolean transferMatter(ChemicalTankBlockEntity tank, Player player, ItemStack stack,
                                          PressurizedCanisterData.State.Matter matter, int canCap) {
        if (player.isShiftKeyDown()) {
            if (tank.storedSubstance() != null && tank.storedSubstance().equals(matter.key())
                    && matter.amount() < canCap && tank.storedAmount() > 0L) {
                try (var tx = Transaction.openRoot()) {
                    long moved = tank.extractSubstance(matter.key(), canCap - matter.amount(), tx);
                    if (moved <= 0L) return false;
                    writeCanisterMatter(stack, matter.key(), matter.amount() + (int) moved, tx);
                    tx.commit();
                }
                ModSounds.play(tank.getLevel(), tank.getBlockPos(), ModSounds.CANISTER_FILL);
                return true;
            }
            return false;
        }
        if (!tank.acceptsSubstance(matter.key())) return false;
        try (var tx = Transaction.openRoot()) {
            long moved = tank.insertSubstance(matter.key(), matter.amount(), tx);
            if (moved <= 0L) return false;
            int rem = matter.amount() - (int) moved;
            writeCanisterMatter(stack, matter.key(), rem, tx);
            tx.commit();
        }
        ModSounds.play(tank.getLevel(), tank.getBlockPos(), ModSounds.CANISTER_EMPTY);
        return true;
    }

    private static boolean transferFluid(ChemicalTankBlockEntity tank, ResourceHandler<FluidResource> fluidBridge,
                                         Player player, ItemStack stack, PressurizedCanisterData.State.Fluid fluidState,
                                         int canCap) {
        Fluid fluid = BuiltInRegistries.FLUID.getOptional(fluidState.fluidId()).orElse(Fluids.EMPTY);
        if (fluid == Fluids.EMPTY) return false;
        FluidResource resource = FluidResource.of(fluid);
        if (player.isShiftKeyDown()) {
            if (fluidState.amount() < canCap
                    && resource.equals(fluidBridge.getResource(0)) && fluidBridge.getAmountAsLong(0) > 0L) {
                try (var tx = Transaction.openRoot()) {
                    int moved = fluidBridge.extract(0, resource, canCap - fluidState.amount(), tx);
                    if (moved <= 0) return false;
                    writeCanisterFluid(stack, fluidState.fluidId(), fluidState.amount() + moved, tx);
                    tx.commit();
                }
                ModSounds.play(tank.getLevel(), tank.getBlockPos(), ModSounds.CANISTER_FILL);
                return true;
            }
            return false;
        }
        try (var tx = Transaction.openRoot()) {
            int moved = fluidBridge.insert(0, resource, fluidState.amount(), tx);
            if (moved <= 0) return false;
            writeCanisterFluid(stack, fluidState.fluidId(), fluidState.amount() - moved, tx);
            tx.commit();
        }
        ModSounds.play(tank.getLevel(), tank.getBlockPos(), ModSounds.CANISTER_EMPTY);
        return true;
    }

    private static boolean fillEmptyCanister(ChemicalTankBlockEntity tank, ResourceHandler<FluidResource> fluidBridge,
                                             ItemStack stack, int canCap) {
        if (!tank.storedFluid().isEmpty()) {
            if (!tank.storedFluid().isComponentsPatchEmpty()) return false;
            Identifier fluidId = BuiltInRegistries.FLUID.getKey(tank.storedFluid().getFluid());
            if (fluidId == null || tank.storedFluid().getFluid() == Fluids.EMPTY) return false;
            try (var tx = Transaction.openRoot()) {
                int moved = fluidBridge.extract(0, tank.storedFluid(), canCap, tx);
                if (moved <= 0) return false;
                writeCanisterFluid(stack, fluidId, moved, tx);
                tx.commit();
            }
            ModSounds.play(tank.getLevel(), tank.getBlockPos(), ModSounds.CANISTER_FILL);
            return true;
        }
        if (tank.storedSubstance() != null) {
            SubstanceKey key = tank.storedSubstance();
            if (!PressurizedCanisterData.validMatter(key)) return false;
            try (var tx = Transaction.openRoot()) {
                long moved = tank.extractSubstance(key, canCap, tx);
                if (moved <= 0L) return false;
                writeCanisterMatter(stack, key, (int) moved, tx);
                tx.commit();
            }
            ModSounds.play(tank.getLevel(), tank.getBlockPos(), ModSounds.CANISTER_FILL);
            return true;
        }
        return false;
    }

    private static void writeCanisterMatter(ItemStack stack, SubstanceKey key, int amount, TransactionContext tx) {
        snapshotCanister(stack, tx);
        PressurizedCanisterData.writeMatter(stack, key, amount);
    }

    private static void writeCanisterFluid(ItemStack stack, Identifier fluidId, int amount, TransactionContext tx) {
        snapshotCanister(stack, tx);
        PressurizedCanisterData.writeFluid(stack, fluidId, amount);
    }

    private static void snapshotCanister(ItemStack stack, TransactionContext tx) {
        var type = PressurizedCanisterData.TYPE.get();
        var component = new SnapshotJournal<Optional<PressurizedCanisterData>>() {
            @Override protected Optional<PressurizedCanisterData> createSnapshot() {
                return Optional.ofNullable(stack.get(type));
            }
            @Override protected void revertToSnapshot(Optional<PressurizedCanisterData> previous) {
                if (previous.isPresent()) stack.set(type, previous.get());
                else stack.remove(type);
            }
        };
        component.updateSnapshots(tx);
    }

    private static boolean handContainerPreservesExactFill(ChemicalTankBlockEntity tank, ItemStack held, FluidResource res) {
        if (held.isEmpty() || res.isEmpty()) return false;
        var probeContainer = new SimpleContainer(1);
        probeContainer.setItem(0, held.copyWithCount(1));
        var probeWrapper = VanillaContainerWrapper.of(probeContainer);
        var probeAccess = ItemAccess.forHandlerIndexStrict(probeWrapper, 0);
        var probeCap = probeAccess.getCapability(Capabilities.Fluid.ITEM);
        var before = exactFluidTotal(probeCap, res);
        if (before == null) return false;
        int amount = (int) Math.min(Integer.MAX_VALUE, tank.storedAmount());
        if (amount <= 0) return false;
        try (var sim = Transaction.openRoot()) {
            int inserted = probeCap.insert(res, amount, sim);
            if (inserted <= 0) return false;
            var after = exactFluidTotal(probeAccess.getCapability(Capabilities.Fluid.ITEM), res);
            return preservedExactFill(before, after, inserted);
        }
    }

    private static ResourceHandler<FluidResource> insertOnlyFluidBridge(ResourceHandler<FluidResource> fluidBridge) {
        return new ResourceHandler<>() {
            @Override public int size() { return fluidBridge.size(); }
            @Override public FluidResource getResource(int index) { return fluidBridge.getResource(index); }
            @Override public long getAmountAsLong(int index) { return fluidBridge.getAmountAsLong(index); }
            @Override public long getCapacityAsLong(int index, FluidResource resource) { return fluidBridge.getCapacityAsLong(index, resource); }
            @Override public boolean isValid(int index, FluidResource resource) { return fluidBridge.isValid(index, resource); }
            @Override public int insert(int index, FluidResource resource, int amount, TransactionContext tx) {
                return fluidBridge.insert(index, resource, amount, tx);
            }
            @Override public int extract(int index, FluidResource resource, int amount, TransactionContext tx) { return 0; }
        };
    }

    static boolean interactBucket(ChemicalTankBlockEntity tank, ResourceHandler<FluidResource> fluidBridge,
                                  Player player, InteractionHand hand) {
        if (!tank.networkLive() || player.isSpectator() || !tank.canAccess(player)
                || TransferState.hasOpenTransaction()) return false;
        ResourceHandler<FluidResource> handler = fluidBridge;
        if (!tank.storedFluid().isEmpty()
                && !handContainerPreservesExactFill(tank, player.getItemInHand(hand), tank.storedFluid())) {
            handler = insertOnlyFluidBridge(fluidBridge);
        }
        return FluidUtil.interactWithFluidHandler(player, hand, tank.getBlockPos(), handler, null);
    }
}
