package dev.latrox.rematter.content;

import net.minecraft.nbt.ByteArrayTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

/** Bounds tag traversal, including modified UTF-8 keys and extra compound wrappers in mixed lists. */
final class TankNbtLimits {
    private TankNbtLimits() {}

    private static boolean consumeBytes(int[] remaining, long bytes) {
        if (bytes < 0L || bytes > remaining[0]) return false;
        remaining[0] -= (int) bytes;
        return true;
    }

    private static boolean consumeUtf(int[] remaining, String s) {
        if (2L + s.length() > remaining[0]) return false;
        int len = 2;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            len += (c >= 1 && c <= 0x7F) ? 1 : (c > 0x7FF ? 3 : 2);
            if (len > remaining[0]) return false;
        }
        remaining[0] -= len;
        return true;
    }

    private static boolean measureTag(Tag tag, int remainingDepth, int[] remaining) {
        if (remainingDepth < 0) return false;
        if (tag instanceof CompoundTag compound) {
            // Minecraft NbtAccounter.pushDepth() counts every CompoundTag container, including empty ones.
            if (remainingDepth <= 0 || !consumeBytes(remaining, 1)) return false;
            for (String key : compound.keySet()) {
                if (!consumeUtf(remaining, key) || !consumeBytes(remaining, 1)) return false;
                Tag child = compound.get(key);
                if (child != null && !measureTag(child, remainingDepth - 1, remaining)) return false;
            }
            return true;
        }
        if (tag instanceof ByteArrayTag arr) {
            return consumeBytes(remaining, 4L + arr.size());
        }
        if (tag instanceof IntArrayTag arr) {
            return consumeBytes(remaining, 4L + (long) arr.size() * 4L);
        }
        if (tag instanceof LongArrayTag arr) {
            return consumeBytes(remaining, 4L + (long) arr.size() * 8L);
        }
        if (tag instanceof ListTag list) {
            // Minecraft NbtAccounter.pushDepth() counts every ListTag container, including empty ones.
            if (remainingDepth <= 0 || !consumeBytes(remaining, 5) || list.size() > remaining[0]) return false;
            byte rawType = 0;
            for (int i = 0; i < list.size(); i++) {
                byte elementType = list.get(i).getId();
                if (rawType == 0) {
                    rawType = elementType;
                } else if (rawType != elementType) {
                    rawType = Tag.TAG_COMPOUND;
                    break;
                }
            }
            for (int i = 0; i < list.size(); i++) {
                Tag element = list.get(i);
                // Mixed ListTags wrap non-compound (and wrapper-shaped compound) elements in CompoundTag("", elem) on wire.
                boolean wrapped = rawType == Tag.TAG_COMPOUND
                        && !(element instanceof CompoundTag c && !(c.size() == 1 && c.contains("")));
                if (wrapped && (remainingDepth <= 1 || !consumeBytes(remaining, 4))) return false;
                if (!measureTag(element, remainingDepth - (wrapped ? 2 : 1), remaining)) return false;
            }
            return true;
        }
        if (tag instanceof StringTag str) {
            return consumeUtf(remaining, str.value());
        }
        return consumeBytes(remaining, tag.sizeInBytes());
    }

    static boolean fits(Tag tag, int maxDepth, int maxBytes) {
        int[] remaining = {maxBytes};
        return measureTag(tag, maxDepth, remaining);
    }
}
