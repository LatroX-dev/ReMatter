package dev.latrox.rematter.content;

import static dev.latrox.rematter.content.ChemicalTankBlockEntity.MAX_DISPLAY_FLUID_NBT_BYTES;
import static dev.latrox.rematter.content.ChemicalTankBlockEntity.MAX_STORED_FLUID_NBT_BYTES;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.network.connection.ConnectionType;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import org.jspecify.annotations.Nullable;

/** Lossless validation for stored fluids and separately bounded, optional views for network traffic. */
final class TankFluidCodec {
    private TankFluidCodec() {}

    private static final int MAX_DISPLAY_FLUID_NBT_DEPTH = 16;
    private static final int MAX_STORED_FLUID_NBT_DEPTH = 64;

    static boolean isAcceptableFluid(@Nullable FluidResource resource, HolderLookup.@Nullable Provider registries) {
        if (resource == null || resource.isEmpty()) return false;
        if (resource.isComponentsPatchEmpty()) return true;
        if (hasTransientComponent(resource)) return false;
        var ops = registries != null ? registries.createSerializationContext(NbtOps.INSTANCE) : NbtOps.INSTANCE;
        var encoded = FluidResource.CODEC.encodeStart(ops, resource).result().orElse(null);
        if (encoded == null || !TankNbtLimits.fits(encoded, MAX_STORED_FLUID_NBT_DEPTH, MAX_STORED_FLUID_NBT_BYTES)) {
            return false;
        }
        var roundTripped = FluidResource.CODEC.parse(ops, encoded).result().orElse(FluidResource.EMPTY);
        if (!resource.equals(roundTripped)) return false;
        return !(registries instanceof RegistryAccess access) || fitsStreamLimit(resource, access, MAX_STORED_FLUID_NBT_BYTES);
    }

    /** Context-free structural validation for {@code fluid} NBT tags when no RegistryAccess is available (e.g. Recipe.assemble). */
    static boolean validateFluidTagStructural(@Nullable Tag tag) {
        if (!(tag instanceof CompoundTag compound)) return false;
        if (!TankNbtLimits.fits(compound, MAX_STORED_FLUID_NBT_DEPTH, MAX_STORED_FLUID_NBT_BYTES)) return false;
        for (String key : compound.keySet()) {
            if (!"id".equals(key) && !"components".equals(key)) return false;
        }
        if (!(compound.get("id") instanceof StringTag idTag)) return false;
        Identifier fid = Identifier.tryParse(idTag.value());
        if (fid == null || !BuiltInRegistries.FLUID.containsKey(fid)) return false;
        if (BuiltInRegistries.FLUID.getValue(fid) == Fluids.EMPTY) return false;
        if (compound.contains("components") && !(compound.get("components") instanceof CompoundTag)) return false;
        return true;
    }

    private static boolean hasTransientComponent(FluidResource raw) {
        for (var entry : raw.getComponentsPatch().entrySet()) {
            if (entry.getKey().isTransient()) return true;
        }
        return false;
    }

    private static boolean fitsStreamLimit(FluidResource fluid, RegistryAccess registries, int maxBytes) {
        ByteBuf buffer = Unpooled.buffer(64, maxBytes);
        try {
            var scratch = new RegistryFriendlyByteBuf(buffer, registries, ConnectionType.NEOFORGE);
            FluidResource.STREAM_CODEC.encode(scratch, fluid);
            return scratch.readableBytes() <= maxBytes;
        } catch (RuntimeException ignored) {
            return false;
        } finally {
            buffer.release();
        }
    }

    private static FluidResource plainFallbackFluid(FluidResource raw) {
        Component custom = raw.get(DataComponents.CUSTOM_NAME);
        if (custom != null) {
            String plain = CustomNames.sanitize(custom.getString());
            if (!plain.isEmpty()) {
                return FluidResource.of(raw.getFluid(), DataComponentPatch.builder()
                        .set(DataComponents.CUSTOM_NAME, Component.literal(plain)).build());
            }
        }
        return FluidResource.of(raw.getFluid());
    }

    static FluidResource boundedDisplayFluid(@Nullable FluidResource raw,
                                             HolderLookup.@Nullable Provider registries) {
        if (raw == null || raw.isEmpty()) return FluidResource.EMPTY;
        if (raw.isComponentsPatchEmpty()) return raw;
        var ops = registries != null ? registries.createSerializationContext(NbtOps.INSTANCE) : NbtOps.INSTANCE;
        var encoded = FluidResource.CODEC.encodeStart(ops, raw).result().orElse(null);
        if (encoded == null || !TankNbtLimits.fits(encoded, MAX_DISPLAY_FLUID_NBT_DEPTH, MAX_DISPLAY_FLUID_NBT_BYTES)) {
            return plainFallbackFluid(raw);
        }
        if (registries instanceof RegistryAccess regAccess) {
            if (!fitsStreamLimit(raw, regAccess, MAX_DISPLAY_FLUID_NBT_BYTES)) {
                return plainFallbackFluid(raw);
            }
        } else if (hasTransientComponent(raw)) {
            return plainFallbackFluid(raw);
        }
        return raw;
    }

    static void writeSafeDisplayFluid(RegistryFriendlyByteBuf buf, @Nullable FluidResource displayFluid) {
        FluidResource safe = boundedDisplayFluid(displayFluid, buf.registryAccess());
        if (safe.isEmpty()) {
            buf.writeBoolean(false);
            return;
        }
        if (tryWriteBoundedFluid(buf, safe)) return;
        FluidResource fallback = plainFallbackFluid(safe);
        if (!fallback.equals(safe) && tryWriteBoundedFluid(buf, fallback)) return;
        if (tryWriteBoundedFluid(buf, FluidResource.of(safe.getFluid()))) return;
        buf.writeBoolean(false);
    }

    private static boolean tryWriteBoundedFluid(RegistryFriendlyByteBuf target, FluidResource fluid) {
        ByteBuf rawBuf = Unpooled.buffer(64, MAX_DISPLAY_FLUID_NBT_BYTES);
        try {
            var scratch = new RegistryFriendlyByteBuf(rawBuf, target.registryAccess(), target.getConnectionType());
            FluidResource.STREAM_CODEC.encode(scratch, fluid);
            if (scratch.readableBytes() > MAX_DISPLAY_FLUID_NBT_BYTES) return false;
            target.writeBoolean(true);
            target.writeBytes(scratch);
            return true;
        } catch (RuntimeException ignored) {
            return false;
        } finally {
            rawBuf.release();
        }
    }
}
