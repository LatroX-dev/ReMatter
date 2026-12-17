package dev.latrox.rematter.network;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

/** Canonical unsigned LEB128 for catalogue fields in the nonnegative signed-long range. */
final class CatalogNumber {
    private CatalogNumber() {}

    static void write(DataOutputStream out, long value) throws IOException {
        if (value < 0) throw new IllegalArgumentException("Negative catalogue value");
        while (value >= 128) {
            out.writeByte(((int) value & 127) | 128);
            value >>>= 7;
        }
        out.writeByte((int) value);
    }

    static long read(DataInputStream in, long maximum) throws IOException {
        long value = 0;
        for (int shift = 0; shift < Long.SIZE - 1; shift += 7) {
            int part = in.readUnsignedByte();
            value |= (long) (part & 127) << shift;
            if (value > maximum) throw new IllegalArgumentException("Catalogue value exceeds limit");
            if (part < 128) {
                if (shift != 0 && part == 0) throw new IllegalArgumentException("Overlong catalogue value");
                return value;
            }
        }
        throw new IllegalArgumentException("Catalogue value exceeds 63 bits");
    }
}
