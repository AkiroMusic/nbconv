# End-to-end workflow

From a NetEase world to a playable world in official Bedrock or Java Edition.

## 0. Before you start

- **Copy the world.** `decrypt` and `fix` rewrite in place. Keep the original untouched.
- **Close the game.** An open world holds file locks on the database.
- **Java 21+** on your PATH.

```
my-world/
├── level.dat
├── levelname.txt
├── db/
│   ├── CURRENT
│   ├── MANIFEST-000123
│   └── *.ldb
└── ...
```

## 1. Build the tool

```bash
./gradlew build
```

Output: `build/libs/nbconv-1.0.0-all.jar` (self-contained, includes LevelDB).

## 2. Decrypt

```bash
java -jar build/libs/nbconv-1.0.0-all.jar decrypt my-world
```

Expected output:

```
decrypted 37 file(s), 14 already plaintext, 51 total
key: "01234567"
```

If it reports the world is not encrypted, you either already ran this or the folder is not a NetEase
world.

## 3. Verify the database

```bash
java -jar build/libs/nbconv-1.0.0-all.jar verify my-world
```

You want to see `OK`, with a non-zero `terrain sub-chunks` count. A world that has been played will
have thousands or tens of thousands.

If this fails, stop here. Running `fix` on a database that does not open will not help.

## 4. Repair player data and entities

```bash
java -jar build/libs/nbconv-1.0.0-all.jar fix my-world
```

Expected output:

```
player: rewritten 27500 -> 27498 bytes (1 length field(s))
entities: read 1800, regrouped into 900 chunk record(s)
```

`player: already standard` means no repair was needed. `player: unreadable, left untouched: ...`
means the fixer could not verify a repair — the record is preserved as-is rather than risked.

Use `--skip-entities` if you only care about the player record.

## 5. Verify again

```bash
java -jar build/libs/nbconv-1.0.0-all.jar verify my-world
```

`per-chunk entity records` should now be greater than zero. `player record` bytes should have dropped
by two per repaired length field.

## 6. Use it

### Official Bedrock Edition

Copy the folder into the world directory:

```
%LOCALAPPDATA%\Packages\Microsoft.MinecraftUWP_8wekyb3d8bbwe\LocalState\games\com.mojang\minecraftWorlds\
```

Each world is its own folder there. Keep the folder name simple; the in-game name comes from
`level.dat`.

### Java Edition

1. Zip the converted Bedrock world folder.
2. Open [chunker.app](https://chunker.app/) and upload the zip.
3. Choose the Java version you play.
4. Download the result and unzip it into your `saves` folder.

With a launcher that isolates versions (PCL, MultiMC and similar), `saves` lives under the instance
folder rather than the shared `.minecraft` root.

## Troubleshooting

| Symptom | Cause | Fix |
|---------|-------|-----|
| `world is not encrypted, or was already decrypted` | Ran `decrypt` twice | Skip to `verify` |
| `missing CURRENT` | Not a world folder, or `db/` is incomplete | Point at the folder containing `level.dat` |
| `verify` fails on terrain count | Database did not open | Re-copy the world from backup and retry `decrypt` |
| Player still missing after `fix` | Repair could not be verified | Check the `fix` output; the record is left intact, not deleted |
| Entities absent downstream | Reader does not render them | Format-level limitation of the downstream tool, not of the conversion |

## What cannot be converted

- **NetEase components and custom blocks.** No vanilla equivalent exists. They become air or vanish.
- **Very old NetEase encryption.** Worlds written by much older China Edition builds may use a
  different scheme. `decrypt` reports when `CURRENT` lacks the expected header rather than guessing.
