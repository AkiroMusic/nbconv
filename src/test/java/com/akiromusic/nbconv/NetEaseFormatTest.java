package com.akiromusic.nbconv;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NetEaseFormatTest {

    @Test
    void derivesKeyFromCurrentAgainstManifestName() {
        byte[] key = "12345678".getBytes(StandardCharsets.US_ASCII);
        byte[] current = encryptedCurrent("MANIFEST-004557", key);

        byte[] derived = NetEaseFormat.deriveKey(current, "MANIFEST-004557");

        assertArrayEquals(key, derived);
    }

    @Test
    void collapsesDuplicatedSixteenByteKeyToEight() {
        byte[] key = "ABCDEFGHABCDEFGH".getBytes(StandardCharsets.US_ASCII);
        byte[] current = encryptedCurrent("MANIFEST-000001", key);

        byte[] derived = NetEaseFormat.deriveKey(current, "MANIFEST-000001");

        assertArrayEquals("ABCDEFGH".getBytes(StandardCharsets.US_ASCII), derived);
    }

    @Test
    void rejectsCurrentWithoutHeader() {
        byte[] notEncrypted = "MANIFEST-004557\n".getBytes(StandardCharsets.US_ASCII);
        assertThrows(IllegalArgumentException.class,
                () -> NetEaseFormat.deriveKey(notEncrypted, "MANIFEST-004557"));
    }

    @Test
    void encryptedHeaderDetection() {
        assertTrue(NetEaseFormat.isEncrypted(new byte[]{(byte) 0x80, 0x1D, 0x30, 0x01, 0x00}));
        assertFalse(NetEaseFormat.isEncrypted("MANIFEST".getBytes(StandardCharsets.US_ASCII)));
        assertFalse(NetEaseFormat.isEncrypted(new byte[]{0x1F, (byte) 0x8B}));
    }

    @Test
    void xorIsItsOwnInverse() {
        byte[] payload = "the quick brown fox".getBytes(StandardCharsets.US_ASCII);
        byte[] key = "key".getBytes(StandardCharsets.US_ASCII);

        byte[] once = NetEaseFormat.xor(payload, key);
        byte[] twice = NetEaseFormat.xor(once, key);

        assertArrayEquals(payload, twice);
    }

    /** Build a CURRENT file: header followed by the manifest name XORed with the repeating key. */
    private static byte[] encryptedCurrent(String manifestName, byte[] key) {
        byte[] plaintext = (manifestName + "\n").getBytes(StandardCharsets.US_ASCII);
        byte[] ciphertext = NetEaseFormat.xor(plaintext, key);
        byte[] out = new byte[NetEaseFormat.ENCRYPTED_HEADER.length + ciphertext.length];
        System.arraycopy(NetEaseFormat.ENCRYPTED_HEADER, 0, out, 0, NetEaseFormat.ENCRYPTED_HEADER.length);
        System.arraycopy(ciphertext, 0, out, NetEaseFormat.ENCRYPTED_HEADER.length, ciphertext.length);
        return out;
    }
}
