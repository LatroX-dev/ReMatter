package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.MatterNetworkInventory;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ReservedSubstances;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.ChemicalTankBlockEntity.TransferMode;
import java.util.Locale;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jspecify.annotations.Nullable;

/** One journal for the mutually exclusive fluid, substance and external chemical representations. */
final class TankContents {
    private record TankSnapshot(FluidResource fluid, @Nullable SubstanceKey substance,
                                @Nullable Identifier externalChemical, long amount) {}

    private final ChemicalTankBlockEntity tank;
    private final Runnable onChange;
    private FluidResource storedFluid = FluidResource.EMPTY;
    private @Nullable SubstanceKey storedSubstance;
    private @Nullable Identifier storedExternalChemical;
    private long storedAmount;
    private @Nullable FluidResource cachedDisplaySource;
    private HolderLookup.@Nullable Provider cachedDisplayRegistries;
    private FluidResource cachedDisplayResult = FluidResource.EMPTY;

    TankContents(ChemicalTankBlockEntity tank, Runnable onChange) {
        this.tank = tank;
        this.onChange = onChange;
    }

    private final SnapshotJournal<TankSnapshot> journal = new SnapshotJournal<>() {
        @Override protected TankSnapshot createSnapshot() {
            return new TankSnapshot(storedFluid, storedSubstance, storedExternalChemical, storedAmount);
        }
        @Override protected void revertToSnapshot(TankSnapshot snapshot) {
            storedFluid = snapshot.fluid();
            storedSubstance = snapshot.substance();
            storedExternalChemical = snapshot.externalChemical();
            storedAmount = snapshot.amount();
        }
        @Override protected void onRootCommit(TankSnapshot originalState) {
            onChange.run();
        }
    };

    private final ResourceHandler<FluidResource> fluidBridge = new ResourceHandler<>() {
        @Override public int size() { return 1; }

        @Override public FluidResource getResource(int index) {
            if (index != 0 || storedAmount <= 0L || storedFluid.isEmpty()) return FluidResource.EMPTY;
            return storedFluid;
        }

        @Override public long getAmountAsLong(int index) {
            if (index != 0 || storedAmount <= 0L || storedFluid.isEmpty()) return 0L;
            return storedAmount;
        }

        @Override public long getCapacityAsLong(int index, FluidResource resource) {
            if (index != 0 || tank.locked()) return 0L;
            if (!tank.filter().isNone() && tank.filter().kind() != TankFilter.Kind.FLUID) return 0L;
            if (!resource.isEmpty() && !isValid(0, resource)) return 0L;
            return tank.capacity();
        }

        @Override public boolean isValid(int index, FluidResource resource) {
            if (index != 0 || resource.isEmpty() || tank.locked() || !tank.filter().matchesFluid(resource)) return false;
            return ChemicalTankBlockEntity.isAcceptableFluid(resource, tank.getLevel() != null ? tank.getLevel().registryAccess() : null);
        }

        @Override public int insert(int index, FluidResource resource, int amount, TransactionContext tx) {
            if (index != 0 || amount <= 0 || !isValid(0, resource)) return 0;
            if (storedSubstance != null && storedAmount > 0L) return 0;
            if (storedExternalChemical != null && storedAmount > 0L) return 0;
            if (!storedFluid.isEmpty() && storedAmount > 0L && !storedFluid.equals(resource)) return 0;
            long cap = tank.capacity();

            // 1. Already holding a physical FluidResource: exact lossless 1:1 append (optional excess voiding).
            if (!storedFluid.isEmpty() && storedAmount > 0L) {
                long space = Math.max(0L, cap - storedAmount);
                long add = Math.min(amount, space);
                if (add > 0L) {
                    journal.updateSnapshots(tx);
                    storedAmount += add;
                }
                return tank.voidExcess() ? amount : (int) add;
            }

            // 2. Empty tank: store ANY vanilla/modded/patched FluidResource strictly as storedFluid
            //    without silently converting physical fluids (Water, Lava, Oil, etc.) into ReMatter Matter.
            long add = Math.min(amount, cap);
            if (add <= 0L) return 0;
            journal.updateSnapshots(tx);
            storedFluid = resource;
            storedSubstance = null;
            storedExternalChemical = null;
            storedAmount = add;
            return tank.voidExcess() ? amount : (int) add;
        }

        @Override public int extract(int index, FluidResource resource, int amount, TransactionContext tx) {
            if (index != 0 || amount <= 0 || resource.isEmpty() || storedAmount <= 0L || tank.locked()) return 0;
            if (storedFluid.isEmpty() || !storedFluid.equals(resource)) return 0;
            int extracted = (int) Math.min(amount, storedAmount);
            if (extracted <= 0) return 0;
            journal.updateSnapshots(tx);
            storedAmount -= extracted;
            if (storedAmount <= 0L) clearStorageFields();
            return extracted;
        }
    };

    ResourceHandler<FluidResource> fluidBridge() { return fluidBridge; }
    FluidResource storedFluid() { return storedFluid; }
    @Nullable SubstanceKey storedSubstance() { return storedSubstance; }
    @Nullable Identifier storedExternalChemical() { return storedExternalChemical; }
    long storedAmount() { return storedAmount; }

    void clearStorageFields() {
        storedAmount = 0L;
        storedFluid = FluidResource.EMPTY;
        storedSubstance = null;
        storedExternalChemical = null;
        cachedDisplaySource = null;
        cachedDisplayRegistries = null;
        cachedDisplayResult = FluidResource.EMPTY;
    }

    TankFilter currentContentFilter() {
        if (storedAmount <= 0L) return TankFilter.NONE;
        if (!storedFluid.isEmpty()) {
            Identifier fid = BuiltInRegistries.FLUID.getKey(storedFluid.getFluid());
            TankFilter f = TankFilter.tryFluid(fid);
            return f != null ? f : TankFilter.NONE;
        }
        if (storedSubstance != null) {
            TankFilter f = TankFilter.tryMatter(storedSubstance);
            return f != null ? f : TankFilter.NONE;
        }
        if (storedExternalChemical != null) {
            TankFilter f = TankFilter.tryChemical(storedExternalChemical);
            return f != null ? f : TankFilter.NONE;
        }
        return TankFilter.NONE;
    }
    /** Direct transactional ReMatter substance insertion (Gas Pipes, Mekanism mapped chemicals, Canisters). */
    long insertSubstance(SubstanceKey key, long amount, TransactionContext tx) {
        if (!tank.networkLive() || key == null || amount <= 0L || key.phase() == Phase.SOLID || ReservedSubstances.reserved(key)) return 0L;
        if (!tank.acceptsSubstance(key)) return 0L;
        long space = Math.max(0L, tank.capacity() - storedAmount);
        long add = Math.min(amount, space);
        if (add > 0L) {
            journal.updateSnapshots(tx);
            storedFluid = FluidResource.EMPTY;
            storedExternalChemical = null;
            storedSubstance = key;
            storedAmount += add;
        }
        return tank.voidExcess() ? amount : add;
    }

    /** Direct transactional ReMatter substance extraction (Gas Pipes, Mekanism mapped chemicals, Canisters). */
    long extractSubstance(SubstanceKey key, long amount, TransactionContext tx) {
        if (!tank.networkLive() || key == null || amount <= 0L || storedSubstance == null || !storedSubstance.equals(key) || storedAmount <= 0L) return 0L;
        long extracted = Math.min(amount, storedAmount);
        if (extracted <= 0L) return 0L;
        journal.updateSnapshots(tx);
        storedAmount -= extracted;
        if (storedAmount <= 0L) clearStorageFields();
        return extracted;
    }

    /** Direct transactional insertion of any non-radioactive external Mekanism chemical ID (pass-through storage). */
    long insertExternalChemical(Identifier chemicalId, long amount, TransactionContext tx) {
        if (!tank.networkLive() || chemicalId == null || amount <= 0L || !tank.acceptsExternalChemical(chemicalId)) return 0L;
        long space = Math.max(0L, tank.capacity() - storedAmount);
        long add = Math.min(amount, space);
        if (add > 0L) {
            journal.updateSnapshots(tx);
            storedFluid = FluidResource.EMPTY;
            storedSubstance = null;
            storedExternalChemical = chemicalId;
            storedAmount += add;
        }
        return tank.voidExcess() ? amount : add;
    }

    /** Direct transactional extraction of an external Mekanism chemical ID (requires active non-radioactive resolution). */
    long extractExternalChemical(Identifier chemicalId, long amount, TransactionContext tx) {
        if (!tank.networkLive() || chemicalId == null || amount <= 0L || storedExternalChemical == null
                || !storedExternalChemical.equals(chemicalId) || storedAmount <= 0L
                || !GasExternalBridge.isValidExternalChemical(chemicalId)) return 0L;
        long extracted = Math.min(amount, storedAmount);
        if (extracted <= 0L) return 0L;
        journal.updateSnapshots(tx);
        storedAmount -= extracted;
        if (storedAmount <= 0L) clearStorageFields();
        return extracted;
    }

    /** Occupancy-independent substance suitability for NeoForge ResourceHandler#isValid and #getCapacityAsLong. */
    boolean supportsSubstance(SubstanceKey key) {
        if (tank.locked() || key == null || key.phase() == Phase.SOLID || ReservedSubstances.reserved(key)
                || key.id().toString().length() > CellPartitionData.MAX_ID_LENGTH) return false;
        return tank.filter().matchesSubstance(key);
    }

    /** Occupancy-independent external chemical suitability for NeoForge ResourceHandler#isValid and #getCapacityAsLong. */
    boolean supportsExternalChemical(Identifier chemicalId) {
        if (tank.locked() || chemicalId == null || chemicalId.toString().length() > CellPartitionData.MAX_ID_LENGTH) return false;
        if (!GasExternalBridge.isValidExternalChemical(chemicalId)) return false;
        GasExternalBridge.Adapter adapter = GasExternalBridge.get();
        if (adapter != null && adapter.equivalentMatterId(chemicalId) != null) return false;
        return tank.filter().matchesExternalChemical(chemicalId);
    }

    boolean acceptsSubstance(SubstanceKey key) {
        if (!tank.supportsSubstance(key)) return false;
        if (!storedFluid.isEmpty() && storedAmount > 0L) return false;
        if (storedExternalChemical != null && storedAmount > 0L) return false;
        return storedSubstance == null || storedAmount <= 0L || storedSubstance.equals(key);
    }

    boolean acceptsExternalChemical(Identifier chemicalId) {
        if (!tank.supportsExternalChemical(chemicalId)) return false;
        if (!storedFluid.isEmpty() && storedAmount > 0L) return false;
        if (storedSubstance != null && storedAmount > 0L) return false;
        return storedExternalChemical == null || storedAmount <= 0L || storedExternalChemical.equals(chemicalId);
    }

    void transfer(MachineMatterNetwork net, MatterNetworkInventory inv) {
        if (tank.transferMode() == TransferMode.DRAIN_TO_NETWORK && storedSubstance != null && storedAmount > 0L) {
            net.transferTankMatter(tank, storedSubstance, storedAmount, true, moved -> {
                storedAmount -= moved;
                if (storedAmount <= 0L) clearStorageFields();
            });
        } else if (tank.transferMode() == TransferMode.FILL_FROM_NETWORK) {
            SubstanceKey desired = tank.filter().kind() == TankFilter.Kind.MATTER
                    ? tank.filter().matter()
                    : (tank.filter().isNone() ? storedSubstance : null);
            if (desired != null && desired.phase() != Phase.SOLID && !ReservedSubstances.reserved(desired)
                    && storedAmount < tank.capacity() && tank.acceptsSubstance(desired)) {
                long available = inv.amount(desired);
                long reserve = tank.owner() == null || !(tank.getLevel() instanceof ServerLevel srv)
                        ? 0L
                        : NetworkReservesSavedData.get(srv.getServer()).amount(tank.owner(), desired);
                long usable = Math.max(0L, available - reserve);
                net.transferTankMatter(tank, desired, Math.min(usable, tank.capacity() - storedAmount), false, moved -> {
                    storedFluid = FluidResource.EMPTY;
                    storedExternalChemical = null;
                    storedSubstance = desired;
                    storedAmount += moved;
                });
            }
        }
    }

    void restore(TankStorageData.Loaded loaded) {
        storedFluid = loaded.fluid();
        storedSubstance = loaded.substance();
        storedExternalChemical = loaded.externalChemical();
        storedAmount = loaded.amount();
    }

    void save(ValueOutput output) {
        if (storedAmount > 0L) {
            if (!storedFluid.isEmpty()) {
                output.store("fluid", FluidResource.CODEC, storedFluid);
                output.putLong("amount", storedAmount);
            } else if (storedSubstance != null) {
                output.putString("sub_id", storedSubstance.id().toString());
                output.putString("sub_phase", storedSubstance.phase().name().toLowerCase(Locale.ROOT));
                output.putLong("amount", storedAmount);
            } else if (storedExternalChemical != null) {
                output.putString("ext_chem", storedExternalChemical.toString());
                output.putLong("amount", storedAmount);
            }
        }
    }

    /** Per-instance cached bounded display FluidResource (O(1) reference hit across menu ticks and viewers). */
    FluidResource cachedDisplayFluid(HolderLookup.@Nullable Provider registries) {
        if (storedAmount <= 0L || storedFluid.isEmpty()) return FluidResource.EMPTY;
        if (storedFluid.isComponentsPatchEmpty()) return storedFluid;
        if (cachedDisplaySource == storedFluid && cachedDisplayRegistries == registries) {
            return cachedDisplayResult;
        }
        FluidResource resolved = ChemicalTankBlockEntity.boundedDisplayFluid(storedFluid, registries);
        cachedDisplaySource = storedFluid;
        cachedDisplayRegistries = registries;
        cachedDisplayResult = resolved;
        return resolved;
    }

    void writeDisplay(CompoundTag tag, HolderLookup.Provider registries) {
        if (storedAmount > 0L) {
            if (!storedFluid.isEmpty()) {
                Identifier id = BuiltInRegistries.FLUID.getKey(storedFluid.getFluid());
                if (id != null) {
                    tag.putString("fluid_id", id.toString());
                    FluidResource safeFluid = tank.cachedDisplayFluid(registries);
                    if (!safeFluid.isEmpty() && !safeFluid.isComponentsPatchEmpty()) {
                        FluidResource.CODEC.encodeStart(registries.createSerializationContext(NbtOps.INSTANCE), safeFluid)
                                .result().ifPresent(encoded -> tag.put("fluid", encoded));
                    }
                    tag.putLong("amount", storedAmount);
                }
            } else if (storedSubstance != null) {
                tag.putString("sub_id", storedSubstance.id().toString());
                tag.putString("sub_phase", storedSubstance.phase().name().toLowerCase(Locale.ROOT));
                tag.putLong("amount", storedAmount);
            } else if (storedExternalChemical != null) {
                tag.putString("ext_chem", storedExternalChemical.toString());
                tag.putLong("amount", storedAmount);
            }
        }
    }

    void readDisplay(ValueInput input) {
        clearStorageFields();
        long amt = Math.clamp(input.getLongOr("amount", 0L), 0L, tank.capacity());
        if (amt > 0L) {
            var fullFluid = input.read("fluid", FluidResource.CODEC);
            var rawFluid = input.getString("fluid_id");
            var rawExt = input.getString("ext_chem");
            var rawId = input.getString("sub_id");
            var rawPhase = input.getString("sub_phase");
            if (fullFluid.isPresent() && !fullFluid.get().isEmpty()) {
                storedFluid = fullFluid.get();
                storedAmount = amt;
            } else if (rawFluid.isPresent()) {
                Identifier fid = Identifier.tryParse(rawFluid.get());
                if (fid != null && BuiltInRegistries.FLUID.containsKey(fid)) {
                    Fluid fluid = BuiltInRegistries.FLUID.getValue(fid);
                    if (fluid != Fluids.EMPTY) {
                        storedFluid = FluidResource.of(fluid);
                        storedAmount = amt;
                    }
                }
            } else if (rawExt.isPresent() && rawExt.get().length() <= CellPartitionData.MAX_ID_LENGTH) {
                Identifier cid = Identifier.tryParse(rawExt.get());
                if (cid != null) {
                    storedExternalChemical = cid;
                    storedAmount = amt;
                }
            } else if (rawId.isPresent() && rawPhase.isPresent() && rawId.get().length() <= CellPartitionData.MAX_ID_LENGTH) {
                try {
                    storedSubstance = new SubstanceKey(SubstanceId.parse(rawId.get()), Phase.valueOf(rawPhase.get().toUpperCase(Locale.ROOT)));
                    storedAmount = amt;
                } catch (IllegalArgumentException ignored) {
                    clearStorageFields();
                }
            }
        }
    }
}
