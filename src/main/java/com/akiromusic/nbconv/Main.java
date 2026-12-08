package com.akiromusic.nbconv;

import com.akiromusic.nbconv.nbt.NbtException;
import com.akiromusic.nbconv.nbt.NbtLongStringRewriter;
import com.akiromusic.nbconv.nbt.NbtReader;
import com.akiromusic.nbconv.nbt.Tag;
import org.iq80.leveldb.DB;
import org.iq80.leveldb.DBIterator;
import org.iq80.leveldb.Options;
import org.iq80.leveldb.impl.Iq80DBFactory;
import org.iq80.leveldb.table.BloomFilterPolicy;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Command line entry point.
 * <p>
 * Subcommands:
 * <ul>
 *   <li>{@code decrypt <world>} — strip NetEase encryption from a copied world folder in place.</li>
 *   <li>{@code verify <world>} — report whether a world folder is encrypted and whether its
 *       LevelDB opens cleanly.</li>
 *   <li>{@code fix <world>} — repair NetEase player NBT long strings and regroup legacy entity
 *       records into per-chunk records.</li>
 * </ul>
 */
public final class Main {
    public static void main(String[] args) {
        try {
            run(args);
        } catch (UsageException e) {
            System.err.println(e.getMessage());
            System.err.println();
            System.err.println(usage());
            System.exit(2);
        } catch (Exception e) {
            System.err.println("error: " + e.getMessage());
            System.exit(1);
        }
    }

    private static void run(String[] args) throws Exception {
        if (args.length == 0) throw new UsageException("missing subcommand");
        String command = args[0];
        List<String> rest = List.of(args).subList(1, args.length);

        switch (command) {
            case "-h":
            case "--help":
            case "help":
                System.out.println(usage());
                return;
            case "decrypt": {
                Map<String, String> opts = parseOptions(rest, List.of());
                Path world = Path.of(require(opts, "world"));
                Decrypter.Summary s = new Decrypter().decrypt(world);
                System.out.println("decrypted " + s.decrypted() + " file(s), " + s.leftPlain()
                        + " already plaintext, " + s.total() + " total");
                System.out.println("key: \"" + s.keyPreview() + "\"");
                System.out.println("next: nbconv verify " + world + " && nbconv fix " + world);
                return;
            }
            case "verify": {
                Map<String, String> opts = parseOptions(rest, List.of());
                Path world = Path.of(require(opts, "world"));
                boolean ok = new Verifier().verify(world);
                if (!ok) System.exit(1);
                return;
            }
            case "fix": {
                Map<String, String> opts = parseOptions(rest, List.of("--skip-entities"));
                Path world = Path.of(require(opts, "world"));
                boolean entities = !opts.containsKey("--skip-entities");
                Fixer.Summary s = new Fixer().fix(world, entities);
                System.out.println("player: " + s.playerResult());
                if (entities) {
                    System.out.println("entities: read " + s.entitiesRead() + ", regrouped into "
                            + s.chunksWritten() + " chunk record(s)");
                    if (!s.skipped().isEmpty()) {
                        System.out.println("skipped: " + s.skipped());
                    }
                }
                return;
            }
            default:
                throw new UsageException("unknown subcommand: " + command);
        }
    }

    private static String usage() {
        return """
                nbconv — convert NetEase (China Edition) Minecraft Bedrock worlds to standard Bedrock

                Usage:
                  nbconv decrypt <world>
                  nbconv verify  <world>
                  nbconv fix     <world> [--skip-entities]

                <world> is the world folder containing level.dat and db/.
                Copy the world before running decrypt: files are rewritten in place.
                See README.md for the full workflow.
                """;
    }

    private static String require(Map<String, String> opts, String key) throws UsageException {
        String value = opts.get(key);
        if (value == null || value.isBlank()) throw new UsageException("missing required argument: <world>");
        return value;
    }

    /**
     * Accepts {@code --key value} pairs plus the bare world path. The first positional argument is
     * stored under {@code world}.
     */
    private static Map<String, String> parseOptions(List<String> args, List<String> flags) throws UsageException {
        Map<String, String> opts = new LinkedHashMap<>();
        for (int i = 0; i < args.size(); i++) {
            String a = args.get(i);
            if (a.startsWith("--")) {
                if (flags.contains(a)) {
                    opts.put(a, "");
                    continue;
                }
                if (i + 1 >= args.size()) throw new UsageException("option " + a + " needs a value");
                opts.put(a, args.get(++i));
            } else {
                if (opts.containsKey("world")) throw new UsageException("unexpected extra argument: " + a);
                opts.put("world", a);
            }
        }
        return opts;
    }

    private static final class UsageException extends Exception {
        UsageException(String message) {
            super(message);
        }
    }
}
