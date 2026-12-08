package com.akiromusic.nbconv.nbt;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NbtReaderTest {

    @Test
    void readsSimpleCompound() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        namedCompound(out, "", b -> {
            namedInt(b, "SpawnX", 1431);
            namedString(b, "LevelName", "hello");
            namedByte(b, "allowCommands", (byte) 1);
            namedShort(b, "Health", (short) 20);
            namedLong(b, "Time", 2184512L);
            namedFloat(b, "Ratio", 0.5f);
            namedDouble(b, "Precise", 1.25d);
        });

        NbtReader.Result result = new NbtReader(out.toByteArray()).parse();

        assertFalse(result.wasRepaired());
        Tag root = result.root;
        assertEquals(TagType.COMPOUND, root.type);
        assertEquals(1431, root.child("SpawnX").asInt());
        assertEquals("hello", root.child("LevelName").asString());
        assertEquals(2184512L, root.child("Time").asLong());
    }

    @Test
    void readsListsAndNestedCompounds() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        namedCompound(out, "", b -> {
            namedString(b, "LevelName", "nested");
            namedListOfCompounds(b, "Inventory", list -> {
                namedByte(list, "Slot", (byte) 0);
                namedString(list, "Name", "minecraft:stone");
            });
            namedListOfFloats(b, "Pos", new float[]{1.5f, 64f, -30.25f});
        });

        Tag root = new NbtReader(out.toByteArray()).parse().root;

        Tag inventory = root.child("Inventory");
        assertEquals(TagType.LIST, inventory.type);
        Tag.List list = (Tag.List) inventory.value;
        assertEquals(1, list.items.size());
        assertEquals("minecraft:stone", list.items.get(0).child("Name").asString());

        Tag.List pos = (Tag.List) root.child("Pos").value;
        assertEquals(3, pos.items.size());
        assertEquals(64f, (Float) pos.items.get(1).value);
    }

    @Test
    void rejectsTrailingGarbage() throws Exception {
        byte[] data = simpleCompoundWithName("world");
        byte[] withGarbage = new byte[data.length + 3];
        System.arraycopy(data, 0, withGarbage, 0, data.length);
        withGarbage[data.length] = 0x67;      // unknown tag type byte
        withGarbage[data.length + 1] = 0x00;

        assertThrows(NbtException.class, () -> new NbtReader(withGarbage).parse());
    }

    @Test
    void rejectsNonNbtInput() {
        byte[] random = "this is definitely not nbt data".getBytes(StandardCharsets.US_ASCII);
        assertThrows(NbtException.class, () -> new NbtReader(random).parse());
    }

    @Test
    void repairsThirtyTwoBitStringLength() throws Exception {
        // Mirrors the NetEase player record: a "long" tag whose string length was written as int32.
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        namedCompound(out, "", b -> {
            namedByte(b, "saveLongString", (byte) 1);
            b.write(TagType.STRING);
            writeName(b, "scriptData");
            writeInt(b, 9);
            b.write("petBag-ok".getBytes(StandardCharsets.UTF_8));
        });

        NbtReader.Result result = new NbtReader(out.toByteArray()).parse();

        assertTrue(result.wasRepaired());
        assertEquals(1, result.longStringOffsets.size());
        assertEquals("petBag-ok", result.root.child("scriptData").asString());
    }

    @Test
    void rewriteProducesStrictlyReadableBuffer() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        namedCompound(out, "", b -> {
            namedByte(b, "saveLongString", (byte) 1);
            b.write(TagType.STRING);
            writeName(b, "scriptData");
            writeInt(b, 6); // length must match the payload exactly
            b.write("petBag".getBytes(StandardCharsets.UTF_8));
        });
        byte[] original = out.toByteArray();

        NbtReader.Result repaired = new NbtReader(original).parse();
        byte[] rewritten = NbtLongStringRewriter.rewrite(original, repaired.longStringOffsets);
        NbtReader.Result strict = new NbtReader(rewritten).parse();

        assertFalse(strict.wasRepaired());
        assertEquals("petBag", strict.root.child("scriptData").asString());
        assertEquals(original.length - 2, rewritten.length);
    }

    @Test
    void rewriteIsNoOpWithoutRepairs() throws Exception {
        byte[] data = simpleCompoundWithName("world");
        byte[] same = NbtLongStringRewriter.rewrite(data, List.of());
        assertEquals(data.length, same.length);
        assertEquals(data, same);
    }

    // ---- helpers: write little-endian NBT by hand ----

    private interface Body {
        void write(ByteArrayOutputStream out) throws java.io.IOException;
    }

    private static byte[] simpleCompoundWithName(String name) throws java.io.IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        namedCompound(out, "", b -> namedString(b, "LevelName", name));
        return out.toByteArray();
    }

    private static void namedCompound(ByteArrayOutputStream out, String name, Body body) throws java.io.IOException {
        out.write(TagType.COMPOUND);
        writeName(out, name);
        body.write(out);
        out.write(TagType.END);
    }

    private static void namedString(ByteArrayOutputStream out, String name, String value) {
        out.write(TagType.STRING);
        writeName(out, name);
        writeShort(out, value.getBytes(StandardCharsets.UTF_8).length);
        out.writeBytes(value.getBytes(StandardCharsets.UTF_8));
    }

    private static void namedByte(ByteArrayOutputStream out, String name, byte value) {
        out.write(TagType.BYTE);
        writeName(out, name);
        out.write(value);
    }

    private static void namedShort(ByteArrayOutputStream out, String name, short value) {
        out.write(TagType.SHORT);
        writeName(out, name);
        writeShort(out, value);
    }

    private static void namedInt(ByteArrayOutputStream out, String name, int value) {
        out.write(TagType.INT);
        writeName(out, name);
        writeInt(out, value);
    }

    private static void namedLong(ByteArrayOutputStream out, String name, long value) {
        out.write(TagType.LONG);
        writeName(out, name);
        for (int i = 0; i < 8; i++) out.write((int) (value >>> (8 * i)));
    }

    private static void namedFloat(ByteArrayOutputStream out, String name, float value) {
        out.write(TagType.FLOAT);
        writeName(out, name);
        writeInt(out, Float.floatToIntBits(value));
    }

    private static void namedDouble(ByteArrayOutputStream out, String name, double value) {
        out.write(TagType.DOUBLE);
        writeName(out, name);
        long bits = Double.doubleToLongBits(value);
        for (int i = 0; i < 8; i++) out.write((int) (bits >>> (8 * i)));
    }

    private static void namedListOfCompounds(ByteArrayOutputStream out, String name, Body element) throws java.io.IOException {
        out.write(TagType.LIST);
        writeName(out, name);
        out.write(TagType.COMPOUND);
        writeInt(out, 1);
        element.write(out);
        out.write(TagType.END);
    }

    private static void namedListOfFloats(ByteArrayOutputStream out, String name, float[] values) {
        out.write(TagType.LIST);
        writeName(out, name);
        out.write(TagType.FLOAT);
        writeInt(out, values.length);
        for (float v : values) writeInt(out, Float.floatToIntBits(v));
    }

    private static void writeName(ByteArrayOutputStream out, String name) {
        byte[] bytes = name.getBytes(StandardCharsets.UTF_8);
        writeShort(out, bytes.length);
        out.writeBytes(bytes);
    }

    private static void writeShort(ByteArrayOutputStream out, int value) {
        out.write(value & 0xFF);
        out.write((value >>> 8) & 0xFF);
    }

    private static void writeInt(ByteArrayOutputStream out, int value) {
        for (int i = 0; i < 4; i++) out.write((value >>> (8 * i)) & 0xFF);
    }
}
