package com.akiromusic.nbconv.nbt;

import java.io.ByteArrayOutputStream;

/**
 * Rewrites long-string tags back to spec-compliant 16-bit lengths.
 * <p>
 * The rewrite is byte-preserving outside the length fields: everything before and after each repaired
 * offset is copied verbatim, so tag order, numeric payloads and unknown-but-standard data survive.
 */
public final class NbtLongStringRewriter {
    private NbtLongStringRewriter() {
    }

    /**
     * @param data    the original buffer
     * @param offsets string length-field offsets that were interpreted as 32-bit, ascending
     * @return a new buffer with each of those lengths narrowed to 16 bits
     */
    public static byte[] rewrite(byte[] data, java.util.List<Integer> offsets) {
        if (offsets.isEmpty()) return data;

        ByteArrayOutputStream out = new ByteArrayOutputStream(data.length - 2 * offsets.size());
        int copied = 0;
        for (int offset : offsets) {
            // A 32-bit little-endian length that fits in 16 bits has 0x00 0x00 in its high half,
            // so the low two bytes are already the correct 16-bit value.
            out.write(data, copied, offset - copied);
            out.write(data[offset]);
            out.write(data[offset + 1]);
            copied = offset + 4;
        }
        out.write(data, copied, data.length - copied);
        return out.toByteArray();
    }
}
