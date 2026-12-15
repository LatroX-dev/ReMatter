package dev.latrox.rematter.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.core.RegistryAccess;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import org.junit.jupiter.api.Test;

final class TankTagLimitsTest {
    @Test
    void rawFallbackPreservesUnknownFieldsButNeverReplaysPlacementMetadata() {
        var original = new CompoundTag();
        original.putString("id", "rematter:pressurized_tank");
        original.putInt("x", 1);
        original.putInt("y", 2);
        original.putInt("z", 3);
        original.putBoolean("keepPacked", true);
        original.put("components", new CompoundTag());
        original.putInt("schema", 99);
        var unknown = new CompoundTag();
        unknown.putString("id", "other:substance");
        unknown.putLong("amount", Long.MAX_VALUE);
        original.put("future_storage", unknown);

        var input = TagValueInput.create(ProblemReporter.DISCARDING, RegistryAccess.EMPTY, original);
        var retained = BlockEntityRawData.read(input).tag();
        assertEquals(Set.of("schema", "future_storage"), retained.keySet());
        assertEquals(unknown, retained.get("future_storage"));
        var output = TagValueOutput.createWithoutContext(ProblemReporter.DISCARDING);
        output.store(retained.copy());
        assertEquals(retained, output.buildResult());
        assertTrue(original.contains("keepPacked"));
    }

    @Test
    void mixedListsAndWrapperShapedCompoundsConsumeTheirExtraWireDepth() {
        var values = new ListTag();
        values.add(StringTag.valueOf("x"));
        values.add(IntTag.valueOf(1));
        assertFalse(TankNbtLimits.fits(values, 1, 256));
        assertTrue(TankNbtLimits.fits(values, 2, 256));

        var wrapper = new CompoundTag();
        wrapper.putString("", "item");
        var nested = new ListTag();
        nested.add(wrapper);
        assertFalse(TankNbtLimits.fits(nested, 2, 256));
        assertTrue(TankNbtLimits.fits(nested, 3, 256));
    }

    @Test
    void budgetsIncludeModifiedUtfAndWholePrimitiveArrays() {
        var tag = new CompoundTag();
        tag.putString("µ", "a\0\u20AC");
        // End + type + two length prefixes + 2-byte key + 1, 2 and 3-byte payload characters.
        assertFalse(TankNbtLimits.fits(tag, 1, 13));
        assertTrue(TankNbtLimits.fits(tag, 1, 14));
        assertFalse(TankNbtLimits.fits(tag, 0, 100));

        var longs = new CompoundTag();
        longs.putLongArray("x", new long[100]);
        assertFalse(TankNbtLimits.fits(longs, 1, 808));
        assertTrue(TankNbtLimits.fits(longs, 1, 809));
    }

    @Test
    void bothTankSchemasRequireExactlyOneQuantityBearingContentAndRespectBothTierLimits() {
        var source = PressurizedTankTier.BASIC;
        var tag = new CompoundTag();
        for (int schema : new int[]{1, 2}) {
            tag.putInt("schema", schema);
            tag.putString("sub_id", "test:unavailable");
            tag.putString("sub_phase", "gas");
            tag.putLong("amount", source.capacity());
            assertTrue(TankStorageData.validatePortableTag(tag, source, source.capacity(), null));
            assertFalse(TankStorageData.validatePortableTag(tag, source, source.capacity() - 1, null));
            tag.putLong("amount", source.capacity() + 1);
            assertFalse(TankStorageData.validatePortableTag(tag, source, Long.MAX_VALUE, null));
            tag.putInt("amount", 1);
            assertFalse(TankStorageData.validatePortableTag(tag, source, source.capacity(), null));
            tag.putLong("amount", 1L);
            tag.put("fluid", new CompoundTag());
            assertFalse(TankStorageData.validatePortableTag(tag, source, source.capacity(), null));
            tag.remove("fluid");
            tag.remove("sub_id");
            assertFalse(TankStorageData.validatePortableTag(tag, source, source.capacity(), null));
            tag.remove("sub_phase");
            assertFalse(TankStorageData.validatePortableTag(tag, source, source.capacity(), null));
            tag.remove("amount");
            assertTrue(TankStorageData.validatePortableTag(tag, source, source.capacity(), null));
        }
    }

    @Test
    void portablePortChecksUseTheRawNibbleBeforeAnyFallbackCanMaskIt() {
        var tag = new CompoundTag();
        tag.putInt("schema", 2);
        int ports = PortSides.pack(side -> side == MachinePortMode.Side.FRONT
                ? MachinePortMode.DISABLED : MachinePortMode.AUTOMATIC);
        tag.putInt("ports", ports);
        assertTrue(TankStorageData.validatePortableTag(tag, PressurizedTankTier.BASIC, 64_000L, null));
        tag.putInt("ports", ports | 0x0F);
        assertFalse(TankStorageData.validatePortableTag(tag, PressurizedTankTier.BASIC, 64_000L, null));
        tag.putLong("ports", ports);
        assertFalse(TankStorageData.validatePortableTag(tag, PressurizedTankTier.BASIC, 64_000L, null));
    }
}
