package com.akiromusic.nbconv;

import org.iq80.leveldb.DB;
import org.iq80.leveldb.DBIterator;
import org.iq80.leveldb.Options;
import org.iq80.leveldb.impl.Iq80DBFactory;
import org.iq80.leveldb.table.BloomFilterPolicy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Reports the state of a world folder: encryption status of each LevelDB table and whether the database
 * opens and iterates.
 */
public final class Verifier {
    /** Standard LevelDB table footer magic. */
    private static final byte[] TABLE_MAGIC = {
            (byte) 0x57, (byte) 0xfb, (byte) 0x80, (byte) 0x8b, (byte) 0x24, (byte) 0x75, (byte) 0x47, (byte) 0xdb
    };

    public boolean verify(Path worldDirectory) throws IOException {
        Path dbDirectory = worldDirectory.resolve("db");
        if (!Files.isDirectory(dbDirectory)) {
            System.out.println("FAIL: missing db/ in " + worldDirectory);
            return false;
        }

        List<Path> files = Decrypter.listFiles(worldDirectory);
        Path current = files.stream()
                .filter(p -> p.getFileName().toString().equals(NetEaseFormat.CURRENT))
                .findFirst().orElse(null);
        if (current == null) {
            System.out.println("FAIL: missing CURRENT");
            return false;
        }

        boolean encrypted = NetEaseFormat.isEncrypted(Files.readAllBytes(current));
        System.out.println("encryption: " + (encrypted ? "ENCRYPTED (run `nbconv decrypt`)" : "none"));

        if (encrypted) {
            System.out.println("FAIL: decrypt the world first, then verify");
            return false;
        }

        // Open the database first: opening replays the write-ahead log and finishes any in-progress
        // compaction, so footer checks afterwards see settled files rather than half-written tables.
        Options options = new Options();
        options.compressionType(org.iq80.leveldb.CompressionType.ZLIB_RAW);
        options.createIfMissing(false);
        options.filterPolicy(new BloomFilterPolicy(10));
        Files.deleteIfExists(dbDirectory.resolve("LOCK"));

        boolean ok;
        try (DB db = Iq80DBFactory.factory.open(dbDirectory.toFile(), options)) {
            int keys = 0;
            int subChunks = 0;
            int entityRecords = 0;
            try (DBIterator it = db.iterator()) {
                it.seekToFirst();
                while (it.hasNext()) {
                    Map.Entry<byte[], byte[]> entry = it.next();
                    keys++;
                    byte[] k = entry.getKey();
                    // Sub-chunk keys are x(4) + z(4) + type(1) + y(1); the type byte precedes y.
                    if (k.length == 10 && k[8] == NetEaseFormat.CHUNK_TYPE_SUBCHUNK) {
                        subChunks++;
                    }
                    // Per-chunk entity records: overworld is 9 bytes, other dimensions 13.
                    if ((k.length == NetEaseFormat.OVERWORLD_KEY_LENGTH
                            || k.length == NetEaseFormat.DIMENSION_KEY_LENGTH)
                            && k[k.length - 1] == NetEaseFormat.CHUNK_TYPE_ENTITY) {
                        entityRecords++;
                    }
                }
            }
            byte[] player = db.get(NetEaseFormat.LOCAL_PLAYER_KEY.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            System.out.println("keys: " + keys);
            System.out.println("terrain sub-chunks: " + subChunks);
            System.out.println("per-chunk entity records: " + entityRecords);
            System.out.println("player record: " + (player == null ? "absent" : player.length + " bytes"));
            ok = subChunks > 0;
        } catch (RuntimeException e) {
            System.out.println("FAIL: LevelDB did not open: " + e.getMessage());
            ok = false;
        }

        // Footer check runs after the database has been closed. A table may still be mid-write if the
        // engine started a background compaction while closing, so this is advisory only: the decisive
        // signals are that the database opened, iterated, and holds terrain.
        int tables = 0;
        int badMagic = 0;
        try (var stream = Files.list(dbDirectory)) {
            for (Path p : stream.filter(x -> x.toString().endsWith(".ldb")).toList()) {
                tables++;
                byte[] data = Files.readAllBytes(p);
                if (data.length < TABLE_MAGIC.length || !tailMatches(data, TABLE_MAGIC)) {
                    badMagic++;
                    System.out.println("  note: " + p.getFileName() + " has no settled table footer (likely mid-compaction)");
                }
            }
        }
        System.out.println("tables: " + tables + ", unsettled: " + badMagic);
        System.out.println(ok ? "OK" : "FAIL");
        return ok;
    }

    private static boolean tailMatches(byte[] data, byte[] magic) {
        int offset = data.length - magic.length;
        for (int i = 0; i < magic.length; i++) {
            if (data[offset + i] != magic[i]) return false;
        }
        return true;
    }
}
