package com.akiromusic.nbconv.nbt;

import java.nio.charset.StandardCharsets;

/**
 * A single parsed NBT tag, kept as a raw value slot plus its type.
 * <p>
 * Only the payload shapes needed by the fixer are modelled; unknown-but-standard payloads are still
 * walked correctly because {@link NbtReader} records their byte ranges instead of decoding them.
 */
public final class Tag {
    public final int type;
    public final String name;
    public final Object value;

    public Tag(int type, String name, Object value) {
        this.type = type;
        this.name = name;
        this.value = value;
    }

    /** Convenience for compound children. */
    public Tag child(String key) {
        if (type != TagType.COMPOUND) throw new IllegalStateException("not a compound: " + name);
        return ((Compound) value).get(key);
    }

    public String asString() {
        return (String) value;
    }

    public int asInt() {
        return (Integer) value;
    }

    public long asLong() {
        return (Long) value;
    }

    @Override
    public String toString() {
        return "Tag{" + type + "," + name + "}";
    }

    /** Ordered compound payload. */
    public static final class Compound {
        public final java.util.List<Tag> entries = new java.util.ArrayList<>();

        public Tag get(String key) {
            for (Tag t : entries) {
                if (t.name.equals(key)) return t;
            }
            return null;
        }
    }

    /** List payload; element type is uniform per the NBT spec. */
    public static final class List {
        public final int elementType;
        public final java.util.List<Tag> items = new java.util.ArrayList<>();

        public List(int elementType) {
            this.elementType = elementType;
        }
    }

    /** Numbers and raw arrays are decoded to their natural Java type. */
    static Object decodePrimitive(int type, byte[] b, int[] pos) {
        switch (type) {
            case TagType.BYTE:
                return b[pos[0]++];
            case TagType.SHORT:
                return readShort(b, pos);
            case TagType.INT:
                return readInt(b, pos);
            case TagType.LONG:
                return readLong(b, pos);
            case TagType.FLOAT:
                return Float.intBitsToFloat(readInt(b, pos));
            case TagType.DOUBLE:
                return Double.longBitsToDouble(readLong(b, pos));
            default:
                throw new IllegalArgumentException("not a primitive: " + type);
        }
    }

    static int readShort(byte[] b, int[] pos) {
        ensure(b, pos[0], 2);
        int v = (b[pos[0]] & 0xFF) | ((b[pos[0] + 1] & 0xFF) << 8);
        pos[0] += 2;
        return (short) v;
    }

    static int readInt(byte[] b, int[] pos) {
        ensure(b, pos[0], 4);
        int v = (b[pos[0]] & 0xFF)
                | ((b[pos[0] + 1] & 0xFF) << 8)
                | ((b[pos[0] + 2] & 0xFF) << 16)
                | ((b[pos[0] + 3] & 0xFF) << 24);
        pos[0] += 4;
        return v;
    }

    static long readLong(byte[] b, int[] pos) {
        ensure(b, pos[0], 8);
        long v = 0;
        for (int i = 7; i >= 0; i--) {
            v = (v << 8) | (b[pos[0] + i] & 0xFFL);
        }
        pos[0] += 8;
        return v;
    }

    static String readString(byte[] b, int[] pos, int lengthBytes) {
        ensure(b, pos[0], lengthBytes);
        int len = lengthBytes == 2 ? readShort(b, pos) & 0xFFFF : readInt(b, pos);
        if (len < 0) throw new IllegalArgumentException("negative string length " + len);
        ensure(b, pos[0], len);
        String s = new String(b, pos[0], len, StandardCharsets.UTF_8);
        pos[0] += len;
        return s;
    }

    static void ensure(byte[] b, int off, int need) {
        if (off < 0 || need < 0 || off + need > b.length) {
            throw new IndexOutOfBoundsException("need " + need + " at " + off + " of " + b.length);
        }
    }
}
