package com.akiromusic.nbconv.nbt;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Little-endian NBT reader with optional repair of "long string" tags.
 * <p>
 * Bedrock and NetEase Bedrock store NBT little-endian, but some NetEase tooling writes a string with a
 * 32-bit length where the spec requires 16 bits. A real-world case is the {@code scriptData} tag in a
 * player record, guarded by a sibling {@code saveLongString=1} flag. A 16-bit-only reader either overruns
 * the buffer or silently misaligns and leaves trailing bytes.
 * <p>
 * Strategy: parse strictly while recording the offset of every string payload. If the buffer is not
 * fully consumed, retry treating a recorded offset as 32-bit — last offset first, because the corrupted
 * length is what pushes the reader past the tail. This repairs the layout without hard-coding tag names.
 * Every returned result has been re-read from scratch and verified to consume the buffer exactly.
 */
public final class NbtReader {
    private final byte[] data;

    public NbtReader(byte[] data) {
        this.data = data;
    }

    /** A successful, fully verified parse. */
    public static final class Result {
        public final Tag root;
        /** Offsets whose string length was read as 32-bit, ascending. Empty when no repair was needed. */
        public final List<Integer> longStringOffsets;

        Result(Tag root, List<Integer> longStringOffsets) {
            this.root = root;
            this.longStringOffsets = longStringOffsets;
        }

        public boolean wasRepaired() {
            return !longStringOffsets.isEmpty();
        }
    }

    /**
     * Parse the buffer, repairing long-string tags if a strict pass cannot consume it entirely.
     *
     * @throws NbtException when no interpretation parses cleanly
     */
    public Result parse() throws NbtException {
        // Strict pass: collect every string offset seen before the structural break.
        Pass strict = new Pass(Set.of());
        try {
            strict.run();
        } catch (RuntimeException ignored) {
            // Offsets gathered before the break remain valid.
        }
        if (strict.completed && strict.end == data.length) {
            return new Result(strict.root, List.of());
        }

        List<Integer> candidates = new ArrayList<>(strict.stringOffsets);
        // A corrupted length can break the walk before later strings are reached, so also scan the
        // whole buffer for offsets that look like a plausible 32-bit-length string field.
        for (int offset : scanStringCandidates()) {
            if (!candidates.contains(offset)) candidates.add(offset);
        }
        candidates.sort(Integer::compare);

        // Try single repairs from the end of the buffer backwards.
        for (int i = candidates.size() - 1; i >= 0; i--) {
            Integer repaired = tryRepair(Set.of(candidates.get(i)));
            if (repaired != null) {
                return new Result(repairedRoot, List.of(candidates.get(i)));
            }
        }
        // Then pairs, which covers records with two trailing long strings.
        for (int i = candidates.size() - 1; i >= 0; i--) {
            for (int j = i - 1; j >= 0; j--) {
                Set<Integer> offsets = Set.of(candidates.get(i), candidates.get(j));
                if (tryRepair(offsets) != null) {
                    List<Integer> sorted = new ArrayList<>(offsets);
                    sorted.sort(Integer::compare);
                    return new Result(repairedRoot, sorted);
                }
            }
        }

        if (strict.root == null) {
            throw new NbtException("not valid little-endian NBT");
        }
        throw new NbtException("parsed " + strict.end + " of " + data.length + " bytes; "
                + candidates.size() + " candidate string offset(s) tried as 32-bit lengths without success");
    }

    /**
     * Scan the buffer for offsets that could be a string length field written as int32: a 4-byte
     * little-endian value whose high half is zero and whose value fits within the remaining bytes,
     * immediately followed by valid UTF-8. Returns offsets in ascending order.
     */
    private List<Integer> scanStringCandidates() {
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i + 4 <= data.length; i++) {
            int len = (data[i] & 0xFF)
                    | ((data[i + 1] & 0xFF) << 8)
                    | ((data[i + 2] & 0xFF) << 16)
                    | ((data[i + 3] & 0xFF) << 24);
            // A 16-bit-sourced length has zero high half; that is the shape we are repairing.
            if (len < 0 || len > data.length - i - 4) continue;
            if ((data[i + 2] & 0xFF) != 0 || (data[i + 3] & 0xFF) != 0) continue;
            if (len < 1) continue;
            // The payload must be printable UTF-8 for this to be a plausible string field.
            boolean printable = true;
            for (int j = i + 4; j < i + 4 + len && j < data.length; j++) {
                int c = data[j] & 0xFF;
                if (c == 0 || c == 0xFF) {
                    printable = false;
                    break;
                }
            }
            if (printable) out.add(i);
        }
        return out;
    }

    /** Holds the last successfully repaired root for the caller of {@link #tryRepair}. */
    private Tag repairedRoot;

    /** Run one full parse with the given offsets treated as 32-bit strings; null unless it consumes all. */
    private Integer tryRepair(Set<Integer> longStringOffsets) {
        Pass pass = new Pass(longStringOffsets);
        try {
            pass.run();
        } catch (RuntimeException e) {
            return null;
        }
        if (!pass.completed || pass.end != data.length) return null;
        repairedRoot = pass.root;
        return pass.end;
    }

    /** One parse attempt: builds the tag tree and records string payload offsets. */
    private final class Pass {
        final Set<Integer> longStrings;
        final List<Integer> stringOffsets = new ArrayList<>();
        Tag root;
        int end;
        boolean completed;

        Pass(Set<Integer> longStrings) {
            this.longStrings = longStrings;
        }

        void run() {
            int[] pos = {0};
            root = readNamed(pos, 0);
            end = pos[0];
            completed = true;
        }

        private Tag readNamed(int[] pos, int depth) {
            if (depth > 256) throw new IllegalArgumentException("nesting too deep");
            int type = data[pos[0]++] & 0xFF;
            if (!TagType.isKnown(type)) {
                throw new IllegalArgumentException("unknown tag type " + type + " at " + (pos[0] - 1));
            }
            int nameLen = shortAt(pos[0]);
            Tag.ensure(data, pos[0] + 2, nameLen);
            String name = new String(data, pos[0] + 2, nameLen, StandardCharsets.UTF_8);
            pos[0] += 2 + nameLen;
            Object value = readPayload(pos, type, depth);
            return new Tag(type, name, value);
        }

        private Object readPayload(int[] pos, int type, int depth) {
            switch (type) {
                case TagType.BYTE:
                case TagType.SHORT:
                case TagType.INT:
                case TagType.LONG:
                case TagType.FLOAT:
                case TagType.DOUBLE:
                    return Tag.decodePrimitive(type, data, pos);

                case TagType.STRING: {
                    int width = longStrings.contains(pos[0]) ? 4 : 2;
                    stringOffsets.add(pos[0]);
                    return Tag.readString(data, pos, width);
                }

                case TagType.BYTE_ARRAY: {
                    int n = readIntAt(pos);
                    Tag.ensure(data, pos[0], n);
                    byte[] out = new byte[n];
                    System.arraycopy(data, pos[0], out, 0, n);
                    pos[0] += n;
                    return out;
                }

                case TagType.INT_ARRAY: {
                    int n = readIntAt(pos);
                    Tag.ensure(data, pos[0], Math.multiplyExact(n, 4));
                    int[] out = new int[n];
                    for (int i = 0; i < n; i++) out[i] = Tag.readInt(data, pos);
                    return out;
                }

                case TagType.LONG_ARRAY: {
                    int n = readIntAt(pos);
                    Tag.ensure(data, pos[0], Math.multiplyExact(n, 8));
                    long[] out = new long[n];
                    for (int i = 0; i < n; i++) out[i] = Tag.readLong(data, pos);
                    return out;
                }

                case TagType.LIST: {
                    int elementType = data[pos[0]++] & 0xFF;
                    int count = readIntAt(pos);
                    if (count < 0) throw new IllegalArgumentException("negative list length");
                    if (count > 0 && !TagType.isKnown(elementType)) {
                        throw new IllegalArgumentException("unknown list element type " + elementType);
                    }
                    Tag.List list = new Tag.List(elementType);
                    for (int i = 0; i < count; i++) {
                        // List elements appear without a name field.
                        Object v = readPayload(pos, elementType, depth + 1);
                        list.items.add(new Tag(elementType, "", v));
                    }
                    return list;
                }

                case TagType.COMPOUND: {
                    Tag.Compound compound = new Tag.Compound();
                    while (true) {
                        if (pos[0] >= data.length) throw new IllegalArgumentException("compound runs past buffer");
                        if ((data[pos[0]] & 0xFF) == TagType.END) {
                            pos[0]++;
                            return compound;
                        }
                        compound.entries.add(readNamed(pos, depth + 1));
                    }
                }

                default:
                    throw new IllegalArgumentException("unhandled tag type " + type);
            }
        }

        private int readIntAt(int[] pos) {
            int v = Tag.readInt(data, pos);
            if (v < 0) throw new IllegalArgumentException("negative length " + v);
            return v;
        }

        private int shortAt(int pos) {
            Tag.ensure(data, pos, 2);
            return ((data[pos] & 0xFF) | ((data[pos + 1] & 0xFF) << 8)) & 0xFFFF;
        }
    }
}
