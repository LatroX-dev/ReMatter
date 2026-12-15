package dev.latrox.rematter.content;

import static dev.latrox.rematter.content.ChemicalTankBlockEntity.MAX_PORTABLE_TANK_NBT_BYTES;
import static dev.latrox.rematter.content.ChemicalTankBlockEntity.SLOT_COUNT;

import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ReservedSubstances;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.ChemicalTankBlockEntity.TransferMode;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.ValueInput;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import org.jspecify.annotations.Nullable;

/** Tank schemas, world decoding and the stricter checks for portable items and tier upgrades. */
final class TankStorageData {
    private TankStorageData() {}

    private static final Set<String> FIELDS_V1 = Set.of("schema", "owner", "security", "custom_name", "mode",
            "filter_id", "filter_phase", "sub_id", "sub_phase", "amount");
    private static final Set<String> FIELDS_V2 = Set.of("schema", "owner", "security", "custom_name", "mode",
            "filter_kind", "filter_id", "filter_phase", "sub_id", "sub_phase", "fluid", "ext_chem", "amount", "ports", "slots", "void_excess");
    private static final int MAX_PORTABLE_TANK_NBT_DEPTH = 72;

    record Loaded(@Nullable UUID owner, SecurityMode security, String name, TransferMode mode, boolean voidExcess,
                  TankFilter filter, EnumMap<MachinePortMode.Side, MachinePortMode> ports, List<ItemStack> slots,
                  FluidResource fluid, @Nullable SubstanceKey substance, @Nullable Identifier externalChemical, long amount) {}

    static EnumMap<MachinePortMode.Side, MachinePortMode> defaultPortModes() {
        var map = new EnumMap<MachinePortMode.Side, MachinePortMode>(MachinePortMode.Side.class);
        for (var side : MachinePortMode.Side.values()) {
            map.put(side, side == MachinePortMode.Side.FRONT ? MachinePortMode.DISABLED : MachinePortMode.AUTOMATIC);
        }
        return map;
    }

    private static boolean isCanonicalBooleanByte(@Nullable Tag tag) {
        return tag instanceof ByteTag b && (b.byteValue() == 0 || b.byteValue() == 1);
    }

    static boolean fitsPortableBudget(CompoundTag raw) {
        return TankNbtLimits.fits(raw, MAX_PORTABLE_TANK_NBT_DEPTH, MAX_PORTABLE_TANK_NBT_BYTES);
    }

    private static boolean supportedSchema(CompoundTag raw) {
        if (!(raw.get("schema") instanceof IntTag)) return false;
        return switch (raw.getIntOr("schema", -1)) {
            case 1 -> FIELDS_V1.containsAll(raw.keySet());
            case 2 -> FIELDS_V2.containsAll(raw.keySet());
            default -> false;
        };
    }

    private static @Nullable Identifier externalChemical(String raw) {
        if (raw.isEmpty() || raw.length() > CellPartitionData.MAX_ID_LENGTH) return null;
        Identifier id = Identifier.tryParse(raw);
        if (id == null || id.toString().length() > CellPartitionData.MAX_ID_LENGTH) return null;
        return GasExternalBridge.isValidExternalChemical(id) ? id : null;
    }

    private enum Contents { EMPTY, FLUID, SUBSTANCE, EXTERNAL }

    /** Require exactly one content type for every stored amount, on both world and item reads. */
    private static @Nullable Contents contents(CompoundTag raw, long capacity) {
        boolean substance = raw.contains("sub_id") || raw.contains("sub_phase");
        boolean fluid = raw.contains("fluid");
        boolean external = raw.contains("ext_chem");
        int kinds = (substance ? 1 : 0) + (fluid ? 1 : 0) + (external ? 1 : 0);
        if (kinds == 0) return raw.contains("amount") ? null : Contents.EMPTY;
        if (kinds != 1 || !(raw.get("amount") instanceof LongTag amount)
                || amount.longValue() <= 0L || amount.longValue() > capacity) return null;
        if (substance) return Contents.SUBSTANCE;
        return fluid ? Contents.FLUID : Contents.EXTERNAL;
    }

    static boolean validatePortableTag(CompoundTag raw, PressurizedTankTier sourceTier, long targetCapacity,
                                       HolderLookup.@Nullable Provider registries) {
        if (raw == null || !(raw.get("schema") instanceof IntTag) || !fitsPortableBudget(raw) || !supportedSchema(raw)) return false;
        if (raw.contains("owner")) {
            if (!(raw.get("owner") instanceof StringTag ownerTag)) return false;
            try { UUID.fromString(ownerTag.value()); }
            catch (IllegalArgumentException invalid) { return false; }
        }
        if (raw.contains("security") && (!(raw.get("security") instanceof StringTag secTag)
                || !SecurityMode.validName(secTag.value()))) return false;
        if (raw.contains("mode")) {
            if (!(raw.get("mode") instanceof StringTag modeTag)) return false;
            var mode = TransferMode.load(modeTag.value());
            if (!mode.id().equals(modeTag.value())) return false;
        }
        if (raw.contains("void_excess") && !isCanonicalBooleanByte(raw.get("void_excess"))) return false;
        if (raw.contains("custom_name") && (!(raw.get("custom_name") instanceof StringTag nameTag)
                || nameTag.value().isEmpty())) return false;
        if (TankFilter.readNbtStrict(raw) == null) return false;
        if (raw.contains("ports")) {
            if (!(raw.get("ports") instanceof IntTag) || !PortSides.validPackedTankPorts(raw.getIntOr("ports", -1))) return false;
        }
        if (raw.contains("slots")) return false; // Portable tank items must never carry hidden container slot items.

        var contents = contents(raw, Math.min(sourceTier.capacity(), targetCapacity));
        if (contents == null) return false;
        return switch (contents) {
            case EMPTY -> true;
            case FLUID -> {
                if (!TankFluidCodec.validateFluidTagStructural(raw.get("fluid"))) yield false;
                if (registries == null) yield true;
                var ops = registries.createSerializationContext(NbtOps.INSTANCE);
                var parsed = FluidResource.CODEC.parse(ops, raw.get("fluid")).result().orElse(FluidResource.EMPTY);
                yield TankFluidCodec.isAcceptableFluid(parsed, registries);
            }
            case SUBSTANCE -> raw.get("sub_id") instanceof StringTag id && raw.get("sub_phase") instanceof StringTag phase
                    && readKey(id.value(), phase.value()) != null;
            case EXTERNAL -> raw.get("ext_chem") instanceof StringTag id && externalChemical(id.value()) != null;
        };
    }

    /** Decode all fields first. A rejection leaves the original tag intact on the block entity. */
    static @Nullable Loaded load(ValueInput input, CompoundTag raw, long capacity) {
        if (!supportedSchema(raw)) return null;

        UUID loadedOwner = null;
        if (raw.contains("owner")) {
            try { loadedOwner = UUID.fromString(raw.getStringOr("owner", "")); }
            catch (IllegalArgumentException invalid) { return null; }
        }
        if (raw.contains("security") && !SecurityMode.validName(raw.getStringOr("security", ""))) return null;
        var mode = TransferMode.load(raw.getStringOr("mode", "buffer"));
        if (raw.contains("mode") && !mode.id().equals(raw.getStringOr("mode", ""))) return null;
        if (raw.contains("void_excess") && !isCanonicalBooleanByte(raw.get("void_excess"))) return null;
        boolean loadedVoidExcess = raw.getBooleanOr("void_excess", false);
        if (raw.contains("custom_name") && raw.getString("custom_name").isEmpty()) return null;

        TankFilter loadedFilter = TankFilter.readNbtStrict(raw);
        if (loadedFilter == null) return null;

        EnumMap<MachinePortMode.Side, MachinePortMode> loadedPorts = defaultPortModes();
        if (raw.contains("ports")) {
            if (!(raw.get("ports") instanceof IntTag) || !PortSides.validPackedTankPorts(raw.getIntOr("ports", -1))) return null;
            int packed = raw.getIntOr("ports", -1);
            for (var side : MachinePortMode.Side.values()) {
                if (side == MachinePortMode.Side.FRONT) continue;
                loadedPorts.put(side, PortSides.unpack(packed, side));
            }
        }

        List<ItemStack> loadedSlots = List.of(ItemStack.EMPTY, ItemStack.EMPTY);
        if (raw.contains("slots")) {
            var decoded = input.read("slots", ItemStack.OPTIONAL_CODEC.listOf());
            if (decoded.isEmpty() || decoded.get().size() != SLOT_COUNT) return null;
            for (var st : decoded.get()) {
                if (!st.isEmpty() && st.getCount() != 1) return null;
            }
            loadedSlots = decoded.get();
        }

        var contents = contents(raw, capacity);
        if (contents == null) return null;
        FluidResource loadedFluid = FluidResource.EMPTY;
        SubstanceKey loadedSub = null;
        Identifier loadedExt = null;
        switch (contents) {
            case EMPTY -> {}
            case FLUID -> {
                loadedFluid = input.read("fluid", FluidResource.CODEC).orElse(FluidResource.EMPTY);
                if (loadedFluid.isEmpty()) return null;
            }
            case SUBSTANCE -> {
                loadedSub = readKey(input.getStringOr("sub_id", ""), input.getStringOr("sub_phase", ""));
                if (loadedSub == null) return null;
            }
            case EXTERNAL -> {
                loadedExt = externalChemical(raw.getStringOr("ext_chem", ""));
                if (loadedExt == null) return null;
            }
        }

        return new Loaded(loadedOwner, raw.getString("security").map(SecurityMode::load).orElse(SecurityMode.PUBLIC),
                CustomNames.sanitize(raw.getStringOr("custom_name", "")), mode, loadedVoidExcess, loadedFilter,
                loadedPorts, loadedSlots, loadedFluid, loadedSub, loadedExt, raw.getLongOr("amount", 0L));
    }

    private static @Nullable SubstanceKey readKey(String id, String phase) {
        if (id.length() > CellPartitionData.MAX_ID_LENGTH) return null;
        try {
            Phase parsed = Phase.valueOf(phase.toUpperCase(Locale.ROOT));
            if (parsed == Phase.SOLID) return null;
            var key = new SubstanceKey(SubstanceId.parse(id), parsed);
            return ReservedSubstances.reserved(key) ? null : key;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
