package dev.latrox.rematter.content;

import static dev.latrox.rematter.content.MatterMonitorBlockEntity.MAX_DETAIL_LABEL_LENGTH;
import static dev.latrox.rematter.content.MatterMonitorBlockEntity.MAX_DETAIL_SUB_LENGTH;
import static dev.latrox.rematter.content.MatterMonitorBlockEntity.MAX_DETAIL_UNIT_LENGTH;
import static dev.latrox.rematter.content.MatterMonitorBlockEntity.MAX_WALL_ROWS;

import dev.latrox.rematter.content.MatterMonitorBlockEntity.DisplayMode;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.OverviewData;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.Reading;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.WallRow;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.ValueInput;
import org.jspecify.annotations.Nullable;

/** Encodes an already visibility-checked reading for wall updates and menus. */
final class MonitorReadingCodec {
    private MonitorReadingCodec() {}

    static int fluidHintColor(Fluid fluid) {
        if (fluid == Fluids.WATER || fluid == Fluids.FLOWING_WATER) return 0xFF3F76E4;
        if (fluid == Fluids.LAVA || fluid == Fluids.FLOWING_LAVA) return 0xFFE86320;
        return 0xFF54B8F1;
    }

    static String cleanDetailLabel(@Nullable String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String trimmed = raw.strip();
        return trimmed.length() > MAX_DETAIL_LABEL_LENGTH ? trimmed.substring(0, MAX_DETAIL_LABEL_LENGTH) : trimmed;
    }

    private static String cleanDetailUnit(@Nullable String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String trimmed = raw.strip();
        return trimmed.length() > MAX_DETAIL_UNIT_LENGTH ? trimmed.substring(0, MAX_DETAIL_UNIT_LENGTH) : trimmed;
    }

    private static String cleanDetailSub(@Nullable String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String trimmed = raw.strip();
        return trimmed.length() > MAX_DETAIL_SUB_LENGTH ? trimmed.substring(0, MAX_DETAIL_SUB_LENGTH) : trimmed;
    }

    static Reading read(ValueInput input) {
        var overview = input.read("ov", CompoundTag.CODEC).map(OverviewData::readTag).orElse(OverviewData.EMPTY);
        var rows = input.read("rows", CompoundTag.CODEC.listOf(0, MAX_WALL_ROWS))
                .map(tags -> tags.stream().map(WallRow::readTag).toList()).orElse(List.of());
        return new Reading(input.getLongOr("p", 0L), input.getLongOr("s", 0L), input.getLongOr("t", 0L),
                input.getBooleanOr("ready", false), cleanDetailLabel(input.getStringOr("dl", "")),
                input.getIntOr("dc", 0), cleanDetailUnit(input.getStringOr("du", "")),
                cleanDetailSub(input.getStringOr("ds", "")), overview, rows);
    }

    static void write(CompoundTag tag, Reading reading, DisplayMode displayMode) {
        tag.putLong("p", reading.primary());
        tag.putLong("s", reading.secondary());
        tag.putLong("t", reading.trend());
        if (!reading.detailLabel().isEmpty()) tag.putString("dl", reading.detailLabel());
        if (reading.detailColor() != 0) tag.putInt("dc", reading.detailColor());
        if (!reading.detailUnit().isEmpty()) tag.putString("du", reading.detailUnit());
        if (!reading.detailSub().isEmpty()) tag.putString("ds", reading.detailSub());
        if (displayMode == DisplayMode.OVERVIEW) {
            tag.put("ov", reading.overview().writeTag());
        }
        if (!reading.wallRows().isEmpty()) {
            var rowList = new ListTag();
            for (var r : reading.wallRows()) rowList.add(r.writeTag());
            tag.put("rows", rowList);
        }
    }

    static void writeMenu(RegistryFriendlyByteBuf buf, Reading reading) {
        buf.writeVarLong(Math.max(0L, reading.primary()));
        buf.writeVarLong(Math.max(0L, reading.secondary()));
        buf.writeLong(reading.trend());
        buf.writeBoolean(reading.ready());
        buf.writeUtf(reading.detailLabel(), MAX_DETAIL_LABEL_LENGTH);
        buf.writeInt(reading.detailColor());
        buf.writeUtf(reading.detailUnit(), MAX_DETAIL_UNIT_LENGTH);
        buf.writeUtf(reading.detailSub(), MAX_DETAIL_SUB_LENGTH);
        reading.overview().writeBuf(buf);
    }
}
