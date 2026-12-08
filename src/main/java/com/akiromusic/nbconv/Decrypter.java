package com.akiromusic.nbconv;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Removes NetEase's XOR encryption from a world folder.
 * <p>
 * Only files carrying the 4-byte encrypted header are touched, so plaintext files (level.dat, the
 * LevelDB write-ahead log, world metadata) are left byte-identical. The key lives in CURRENT and is
 * derived once per world.
 */
public final class Decrypter {
    /** Per-world summary returned for logging and tests. */
    public record Summary(int decrypted, int leftPlain, int total, String keyPreview) {
    }

    public Summary decrypt(Path worldDirectory) throws IOException {
        Path dbDirectory = worldDirectory.resolve("db");
        if (!Files.isDirectory(dbDirectory)) {
            throw new IOException("not a world folder (missing db/): " + worldDirectory);
        }

        List<Path> files = listFiles(worldDirectory);
        Path current = files.stream()
                .filter(p -> p.getFileName().toString().equals(NetEaseFormat.CURRENT))
                .findFirst()
                .orElseThrow(() -> new IOException("missing CURRENT in " + dbDirectory));
        Path manifest = files.stream()
                .filter(p -> p.getFileName().toString().startsWith(NetEaseFormat.MANIFEST_PREFIX))
                .findFirst()
                .orElseThrow(() -> new IOException("missing MANIFEST-* in " + dbDirectory));

        byte[] currentBytes = Files.readAllBytes(current);
        if (!NetEaseFormat.isEncrypted(currentBytes)) {
            throw new IOException("world is not encrypted, or was already decrypted: " + worldDirectory);
        }
        byte[] key = NetEaseFormat.deriveKey(currentBytes, manifest.getFileName().toString());

        int decrypted = 0;
        int plain = 0;
        for (Path file : files) {
            byte[] data = Files.readAllBytes(file);
            if (!NetEaseFormat.isEncrypted(data)) {
                plain++;
                continue;
            }
            byte[] body = new byte[data.length - NetEaseFormat.ENCRYPTED_HEADER.length];
            System.arraycopy(data, NetEaseFormat.ENCRYPTED_HEADER.length, body, 0, body.length);
            Files.write(file, NetEaseFormat.xor(body, key));
            decrypted++;
        }

        return new Summary(decrypted, plain, files.size(), preview(key));
    }

    /** Printable rendering of the key for logs; leading/trailing spaces are quoted. */
    private static String preview(byte[] key) {
        StringBuilder sb = new StringBuilder();
        for (byte b : key) {
            int c = b & 0xFF;
            if (c >= 0x20 && c < 0x7F) {
                sb.append((char) c);
            } else {
                sb.append(String.format("\\x%02x", c));
            }
        }
        return sb.toString();
    }

    static List<Path> listFiles(Path root) throws IOException {
        List<Path> out = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(root)) {
            walk.filter(Files::isRegularFile).forEach(out::add);
        }
        out.sort(Path::compareTo);
        return out;
    }
}
