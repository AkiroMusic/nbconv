package com.akiromusic.nbconv;

import java.nio.charset.StandardCharsets;

/**
 * Constants and helpers for the NetEase China Edition Bedrock world format.
 */
public final class NetEaseFormat {
    /** Magic prefix written at the head of every encrypted file: 0x80 0x1D 0x30 0x01. */
    public static final byte[] ENCRYPTED_HEADER = {(byte) 0x80, 0x1D, 0x30, 0x01};

    /** Name of the LevelDB file holding the round-robin key material. */
    public static final String CURRENT = "CURRENT";

    /** Prefix of the manifest file whose name feeds the key derivation. */
    public static final String MANIFEST_PREFIX = "MANIFEST-";

    /** NetEase stores the player record under this LevelDB key. */
    public static final String LOCAL_PLAYER_KEY = "~local_player";

    /** Legacy per-entity storage key prefix; each suffix is an 8-byte entity id. */
    public static final String ACTOR_PREFIX = "actorprefix";

    /** Bedrock chunk key type byte for entity records. */
    public static final byte CHUNK_TYPE_ENTITY = 0x32;

    /** Bedrock chunk key type byte for sub-chunk terrain. */
    public static final byte CHUNK_TYPE_SUBCHUNK = 0x2F;

    /** Bedrock key segment length for overworld chunk keys: x(4) + z(4) + type(1). */
    public static final int OVERWORLD_KEY_LENGTH = 9;

    /** Bedrock key segment length for non-overworld chunk keys: x(4) + z(4) + dimension(4) + type(1). */
    public static final int DIMENSION_KEY_LENGTH = 13;

    /** Apply the XOR cipher to a payload: {@code out[i] = in[i] ^ key[i % key.length]}. */
    public static byte[] xor(byte[] data, byte[] key) {
        byte[] out = new byte[data.length];
        for (int i = 0; i < data.length; i++) {
            out[i] = (byte) (data[i] ^ key[i % key.length]);
        }
        return out;
    }

    /**
     * Derive the XOR key from the CURRENT file.
     * <p>
     * CURRENT holds {@code [4-byte magic][ciphertext]}, where the ciphertext is the manifest file name
     * (ASCII, newline-terminated) XORed with the repeating key. XORing it back against the known
     * plaintext yields the key. When the derived key repeats in both halves it is collapsed to 8 bytes.
     *
     * @param current          the raw CURRENT file contents
     * @param manifestFileName the manifest file name, e.g. {@code MANIFEST-004557}
     * @return the key bytes
     * @throws IllegalArgumentException when CURRENT does not carry the expected structure
     */
    public static byte[] deriveKey(byte[] current, String manifestFileName) {
        if (current.length < ENCRYPTED_HEADER.length) {
            throw new IllegalArgumentException("CURRENT is too short to be encrypted output");
        }
        for (int i = 0; i < ENCRYPTED_HEADER.length; i++) {
            if (current[i] != ENCRYPTED_HEADER[i]) {
                throw new IllegalArgumentException("CURRENT lacks the encrypted-file header");
            }
        }
        byte[] ciphertext = new byte[current.length - ENCRYPTED_HEADER.length];
        System.arraycopy(current, ENCRYPTED_HEADER.length, ciphertext, 0, ciphertext.length);

        byte[] plaintext = (manifestFileName + "\n").getBytes(StandardCharsets.UTF_8);
        int len = Math.min(ciphertext.length, plaintext.length);
        if (len == 0) throw new IllegalArgumentException("nothing to derive a key from");

        byte[] key = new byte[len];
        for (int i = 0; i < len; i++) {
            key[i] = (byte) (ciphertext[i] ^ plaintext[i]);
        }
        // A 16-byte key whose halves match is just an 8-byte key written twice.
        if (key.length == 16 && java.util.Arrays.equals(
                java.util.Arrays.copyOfRange(key, 0, 8),
                java.util.Arrays.copyOfRange(key, 8, 16))) {
            key = java.util.Arrays.copyOfRange(key, 0, 8);
        }
        return key;
    }

    /** True when the buffer starts with the encrypted-file magic. */
    public static boolean isEncrypted(byte[] data) {
        if (data.length < ENCRYPTED_HEADER.length) return false;
        for (int i = 0; i < ENCRYPTED_HEADER.length; i++) {
            if (data[i] != ENCRYPTED_HEADER[i]) return false;
        }
        return true;
    }

    private NetEaseFormat() {
    }
}
