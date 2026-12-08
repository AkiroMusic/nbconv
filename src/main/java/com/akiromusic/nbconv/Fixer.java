package com.akiromusic.nbconv;

import com.akiromusic.nbconv.nbt.NbtException;
import com.akiromusic.nbconv.nbt.NbtLongStringRewriter;
import com.akiromusic.nbconv.nbt.NbtReader;
import com.akiromusic.nbconv.nbt.Tag;
import com.akiromusic.nbconv.nbt.TagType;
import org.iq80.leveldb.DB;
import org.iq80.leveldb.DBIterator;
import org.iq80.leveldb.Options;
import org.iq80.leveldb.impl.Iq80DBFactory;
import org.iq80.leveldb.table.BloomFilterPolicy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Normalises NetEase-specific data so standard Bedrock tooling can read the world.
 * <p>
 * Two transformations are applied:
 * <ol>
 *   <li>Player record long strings are narrowed to 16-bit lengths (see {@link NbtReader}).</li>
 *   <li>Legacy {@code actorprefix} entity records are regrouped into the per-chunk entity records
 *       modern readers expect. NetEase writes entities only in the legacy layout; converters that
 *       read per-chunk records see no entities at all otherwise.</li>
 * </ol>
 */
public final class Fixer {
    /** Summary of a fixer run. */
    public record Summary(String playerResult, int entitiesRead, int entitiesRegrouped,
                          int chunksWritten, Map<String, Integer> skipped) {
    }

    public Summary fix(Path worldDirectory, boolean regroupEntities) throws IOException {
        Path dbDirectory = worldDirectory.resolve("db");
        if (!Files.isDirectory(dbDirectory)) {
            throw new IOException("not a world folder (missing db/): " + worldDirectory);
        }

        Options options = new Options();
        options.compressionType(org.iq80.leveldb.CompressionType.ZLIB_RAW);
        options.createIfMissing(false);
        options.filterPolicy(new BloomFilterPolicy(10));
        Files.deleteIfExists(dbDirectory.resolve("LOCK"));

        String playerResult;
        int entitiesRead = 0;
        int regrouped = 0;
        int chunksWritten = 0;
        Map<String, Integer> skipped = new TreeMap<>();

        try (DB db = Iq80DBFactory.factory.open(dbDirectory.toFile(), options)) {
            playerResult = fixPlayer(db);
            if (regroupEntities) {
                EntityRegroup result = regroup(db);
                entitiesRead = result.read;
                regrouped = result.written;
                chunksWritten = result.chunks;
                skipped = result.skipped;
            }
        }

        return new Summary(playerResult, entitiesRead, regrouped, chunksWritten, skipped);
    }

    /** Narrow player-record long strings; returns a human-readable outcome. */
    private String fixPlayer(DB db) throws IOException {
        byte[] key = NetEaseFormat.LOCAL_PLAYER_KEY.getBytes(StandardCharsets.UTF_8);
        byte[] player = db.get(key);
        if (player == null) return "absent";
        try {
            NbtReader.Result result = new NbtReader(player).parse();
            if (!result.wasRepaired()) return "already standard";
            byte[] rewritten = NbtLongStringRewriter.rewrite(player, result.longStringOffsets);
            // Re-parse the rewritten buffer before writing: never persist something we cannot read back.
            NbtReader.Result check = new NbtReader(rewritten).parse();
            if (check.wasRepaired()) {
                throw new NbtException("rewritten player NBT still needs repair");
            }
            db.put(key, rewritten);
            return "rewritten " + player.length + " -> " + rewritten.length + " bytes ("
                    + result.longStringOffsets.size() + " length field(s))";
        } catch (NbtException e) {
            return "unreadable, left untouched: " + e.getMessage();
        }
    }
    /** Result of regrouping legacy entity records. */
    private static final class EntityRegroup {
        int read;
        int written;
        int chunks;
        final Map<String, Integer> skipped = new TreeMap<>();
    }

    /**
     * Read every {@code actorprefix} record and append it to a per-chunk entity record.
     * <p>
     * Records are keyed by the chunk containing the entity's position. Entities in dimensions other than
     * the overworld and the nether are counted as skipped because Bedrock stores them under a different
     * key layout; the same applies to records with no readable position.
     */
    private EntityRegroup regroup(DB db) throws IOException {
        EntityRegroup out = new EntityRegroup();
        Map<String, ByteArrayOutputStream> buckets = new LinkedHashMap<>();
        Map<String, byte[]> bucketKeys = new LinkedHashMap<>();

        try (DBIterator it = db.iterator()) {
            it.seek(NetEaseFormat.ACTOR_PREFIX.getBytes(StandardCharsets.UTF_8));
            while (it.hasNext()) {
                Map.Entry<byte[], byte[]> entry = it.next();
                byte[] key = entry.getKey();
                if (!startsWith(key, NetEaseFormat.ACTOR_PREFIX)) break;
                byte[] value = entry.getValue();
                out.read++;

                NbtReader.Result parsed;
                try {
                    parsed = new NbtReader(value).parse();
                } catch (NbtException e) {
                    bump(out.skipped, "unreadable");
                    continue;
                }
                Tag root = parsed.root;
                float[] position = floatList(root, "Pos", 3);
                if (position == null) {
                    bump(out.skipped, "no position");
                    continue;
                }
                int dimension = intOr(root, "DimensionId", 0);
                if (dimension != 0 && dimension != 1) {
                    bump(out.skipped, "dimension " + dimension);
                    continue;
                }

                int chunkX = Math.floorDiv((int) Math.floor(position[0]), 16);
                int chunkZ = Math.floorDiv((int) Math.floor(position[2]), 16);
                byte[] chunkKey = chunkKey(chunkX, chunkZ, dimension);
                String mapKey = new String(chunkKey, StandardCharsets.ISO_8859_1);
                buckets.computeIfAbsent(mapKey, k -> new ByteArrayOutputStream())
                        .write(value, 0, value.length);
                bucketKeys.putIfAbsent(mapKey, chunkKey);
            }
        }

        for (Map.Entry<String, ByteArrayOutputStream> entry : buckets.entrySet()) {
            db.put(bucketKeys.get(entry.getKey()), entry.getValue().toByteArray());
            out.written++;
        }
        out.chunks = buckets.size();
        return out;
    }

    /** Build a modern per-chunk entity key. Overworld omits the dimension field. */
    static byte[] chunkKey(int chunkX, int chunkZ, int dimension) {
        ByteBuffer buffer = ByteBuffer.allocate(dimension == 0
                ? NetEaseFormat.OVERWORLD_KEY_LENGTH
                : NetEaseFormat.DIMENSION_KEY_LENGTH).order(ByteOrder.LITTLE_ENDIAN);
        buffer.putInt(chunkX).putInt(chunkZ);
        if (dimension != 0) buffer.putInt(dimension);
        buffer.put(NetEaseFormat.CHUNK_TYPE_ENTITY);
        return buffer.array();
    }

    private static void bump(Map<String, Integer> map, String key) {
        map.merge(key, 1, Integer::sum);
    }

    private static boolean startsWith(byte[] data, String prefix) {
        byte[] p = prefix.getBytes(StandardCharsets.UTF_8);
        if (data.length < p.length) return false;
        for (int i = 0; i < p.length; i++) {
            if (data[i] != p[i]) return false;
        }
        return true;
    }

    private static float[] floatList(Tag compound, String name, int expected) {
        Tag tag = compound.child(name);
        if (tag == null || tag.type != TagType.LIST) return null;
        Tag.List list = (Tag.List) tag.value;
        if (list.elementType != TagType.FLOAT || list.items.size() < expected) return null;
        float[] out = new float[list.items.size()];
        for (int i = 0; i < out.length; i++) out[i] = (Float) list.items.get(i).value;
        return out;
    }

    private static int intOr(Tag compound, String name, int fallback) {
        Tag tag = compound.child(name);
        if (tag == null || tag.type != TagType.INT) return fallback;
        return (Integer) tag.value;
    }
}
