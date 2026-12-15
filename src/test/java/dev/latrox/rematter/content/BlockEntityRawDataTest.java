package dev.latrox.rematter.content;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Random;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.resources.RegistryOps;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import org.junit.jupiter.api.Test;

class BlockEntityRawDataTest {
    @Test
    void unknownPayloadKeepsNativeTypesAndRegistryContextWithoutAliasing() {
        var random = new Random(724654);
        for (int i = 0; i < 512; i++) {
            var fields = new CompoundTag();
            fields.putByte("schema", (byte) i);
            fields.putShort("small", (short) random.nextInt());
            fields.putLong("amount", random.nextLong());
            fields.putString("name", "unknown \u0000 \uD83E\uDDEA " + i);
            var contents = new ListTag();
            contents.add(IntTag.valueOf(random.nextInt()));
            if (i % 2 == 0) contents.add(StringTag.valueOf("mixed"));
            fields.put("contents", contents);
            var child = new CompoundTag();
            child.putLongArray("position", new long[] {random.nextLong(), random.nextLong()});
            child.putByteArray("flags", new byte[] {(byte) random.nextInt()});
            child.putIntArray("id", new int[] {i, i + 1});
            fields.put("future", child);
            var disk = fields.copy();
            disk.putBoolean("keepPacked", true);
            disk.putString("id", "rematter:machine");
            disk.putString("x", "ignored");
            disk.put("components", new CompoundTag());
            var input = TagValueInput.create(ProblemReporter.DISCARDING, RegistryAccess.EMPTY, disk);
            var saved = BlockEntityRawData.read(input);
            assertInstanceOf(RegistryOps.class, saved.ops());
            assertEquals(fields, saved.tag());
            var expectedMachine = fields.copy();
            expectedMachine.putBoolean("keepPacked", true);
            assertEquals(expectedMachine, BlockEntityRawData.readMachine(input));
            var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, RegistryAccess.EMPTY);
            output.store(saved.tag().copy());
            saved.tag().getCompoundOrEmpty("future").remove("id");
            assertEquals(fields, output.buildResult());
            assertEquals(child, disk.get("future"));
        }
    }

    @Test
    void emptyAndMetadataOnlyInputsDoNotInventPayload() {
        var disk = new CompoundTag();
        var input = TagValueInput.create(ProblemReporter.DISCARDING, RegistryAccess.EMPTY, disk);
        assertTrue(BlockEntityRawData.read(input).tag().isEmpty());
        disk.putString("id", "example");
        disk.putBoolean("keepPacked", false);
        assertTrue(BlockEntityRawData.read(input).tag().isEmpty());
    }
}
