package dev.latrox.rematter.network;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Replace a bounded tail of the previous ID. Valid registry IDs contain only ASCII. */
final class ItemIdDelta {
    private ItemIdDelta() {}

    static void write(DataOutputStream out, String previous, String item, int limit) throws IOException {
        if (item.length() > limit) throw new IllegalArgumentException("Item ID exceeds transport limit");
        int shared = 0;
        while (shared < previous.length() && shared < item.length()
                && previous.charAt(shared) == item.charAt(shared)) shared++;
        CatalogNumber.write(out, previous.length() - shared);
        CatalogNumber.write(out, item.length() - shared);
        out.writeBytes(item.substring(shared));
    }

    static String read(DataInputStream in, String previous, int limit) throws IOException {
        int shared = previous.length() - (int) CatalogNumber.read(in, previous.length());
        int length = (int) CatalogNumber.read(in, limit - shared);
        byte[] suffix = new byte[length];
        in.readFully(suffix);
        return previous.substring(0, shared) + new String(suffix, StandardCharsets.US_ASCII);
    }
}
