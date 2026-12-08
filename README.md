# nbconv — NetEase Minecraft World Converter

[![CI](https://github.com/AkiroMusic/nbconv/actions/workflows/ci.yml/badge.svg)](https://github.com/AkiroMusic/nbconv/actions/workflows/ci.yml)
[![License](https://img.shields.io/badge/license-MIT-6C8CFF?style=flat-square)](LICENSE)
[![Java](https://img.shields.io/badge/java-21%2B-2CC5E0?style=flat-square)](build.gradle.kts)

**EN** | [中文](#中文)

`nbconv` converts a **Minecraft China Edition (NetEase)** Bedrock world into a **standard Bedrock** world that any official build — Windows 10/11, mobile, console-adjacent tooling, or a Bedrock→Java converter such as Chunker — can read.

NetEase encrypts its Bedrock worlds to keep them separate from international builds. `nbconv` removes that encryption, then repairs the two other format differences that break standard readers:

1. **`decrypt`** — strips the XOR cipher from every LevelDB file (`.ldb`, `CURRENT`, `MANIFEST-*`).
2. **`fix`** — rewrites NetEase's 32-bit-length "long strings" in the player record, and regroups legacy `actorprefix` entities into modern per-chunk records.
3. **`verify`** — opens the database and reports terrain, entity and player coverage.

The result is a normal Bedrock world folder. Drop it into `com.mojang/minecraftWorlds` and it loads in the official game; or feed it to Chunker to obtain a Java Edition save.

> **Back up your world first.** `decrypt` and `fix` rewrite files in place. Work on a copy.

## Requirements

- Java 21 or newer (`java -version`)
- A world folder containing `level.dat` and `db/`
- No Gradle needed to run — a self-contained jar is produced by the build

## Quick start

```bash
# 1. Build once (produces build/libs/nbconv-1.0.0-all.jar)
./gradlew build

# 2. Work on a copy, never the original
cp -r /path/to/netease-world ./my-world

# 3. Strip encryption
java -jar build/libs/nbconv-1.0.0-all.jar decrypt my-world

# 4. Check the database opens and has terrain
java -jar build/libs/nbconv-1.0.0-all.jar verify my-world

# 5. Repair player data and regroup entities
java -jar build/libs/nbconv-1.0.0-all.jar fix my-world

# 6. Verify again, then play
java -jar build/libs/nbconv-1.0.0-all.jar verify my-world
```

On Windows use `gradlew.bat` and `.\build\libs\nbconv-1.0.0-all.jar`.

### What the output looks like

```
$ nbconv decrypt my-world
decrypted 37 file(s), 14 already plaintext, 51 total
key: "01234567"

$ nbconv verify my-world
encryption: none
keys: 100000
terrain sub-chunks: 52000
per-chunk entity records: 0
player record: 27500 bytes
OK

$ nbconv fix my-world
player: rewritten 27500 -> 27498 bytes (1 length field(s))
entities: read 1800, regrouped into 900 chunk record(s)
```

## Using the result in Minecraft

**Bedrock Edition (official):** copy the converted folder into
`%LOCALAPPDATA%\Packages\Microsoft.MinecraftUWP_8wekyb3d8bbwe\LocalState\games\com.mojang\minecraftWorlds\`.

**Java Edition:** convert the Bedrock folder with [Chunker](https://chunker.app/). See [docs/WORKFLOW.md](docs/WORKFLOW.md) for a complete walkthrough including the Java step.

## What is preserved and what is not

| Preserved | Notes |
|-----------|-------|
| Terrain, biomes, block states | Full sub-chunk coverage |
| Player position, inventory, gamemode | Requires the `fix` step |
| Containers and their contents | Chests, furnaces, barrels, hoppers, dispensers |
| In-game maps | Map items are carried through |
| World settings | Game rules, spawn point, seed, difficulty |

| Not preserved | Why |
|---------------|-----|
| NetEase components / custom blocks | These have no vanilla equivalent; they become air or are dropped |
| Some wall connection states | A handful of cobblestone wall variants have no direct mapping |
| Entities in dimensions other than overworld/nether | Stored under a different key layout; counted as skipped by `fix` |

`fix` prints a `skipped:` summary whenever it drops records, so nothing disappears silently. Entity records are regrouped but whether your downstream reader renders them is up to that reader — Chunker's open-source build, for example, only handles paintings and item frames.

## How it works

The format details are documented in [docs/FORMAT.md](docs/FORMAT.md). Short version:

- **Encryption.** Files begin with `80 1D 30 01` followed by the payload XORed against an 8-byte repeating key. `CURRENT` holds the manifest name under the same cipher, so XORing it back against the known plaintext recovers the key.
- **Long strings.** The player record's `scriptData` tag uses a 32-bit string length where the NBT spec requires 16 bits. A 16-bit reader misaligns and leaves trailing bytes. `nbconv` re-parses with candidate offsets and verifies the repair before writing.
- **Entity storage.** NetEase writes entities as `actorprefix` + entity id. Modern readers expect per-chunk records keyed by chunk coordinates. `fix` buckets each entity by its `Pos` and writes one record per chunk.

## Building from source

```bash
./gradlew build      # compile, test, produce the fat jar
./gradlew test       # unit tests only
```

The test suite uses synthetic NBT and LevelDB-shaped fixtures, so it runs without any real world.

## Credits

The format knowledge behind this tool came from the Minecraft modding community. Ideas were informed by these projects; no code was copied from them.

- [NetEaseMC-Decryptor](https://github.com/ihaiming/NetEaseMC-Decryptor) — GPL-3.0, browser-based decryptor
- [MCWorld-Converter](https://github.com/Carbonateds/MCWorld-Converter) — desktop decryptor
- [Chunker](https://github.com/HiveGames-OSS/Chunker) — MIT, Bedrock↔Java converter
- [Amulet](https://github.com/Amulet-Team/Amulet-Map-Editor) — Bedrock format reference

LevelDB access uses [`com.hivemc.leveldb`](https://github.com/HiveGamesOSS/leveldb-mcpe-java) (Apache-2.0).

## License

MIT — see [LICENSE](LICENSE). Use it, modify it, ship it.

---

## 中文

`nbconv` 把**网易我的世界（中国版）基岩存档**转换成**标准基岩存档**，官方基岩版、以及 Chunker 这类基岩转 Java 工具都能直接读取。

网易用 XOR 加密把存档隔离开，并额外改了两处格式。`nbconv` 分三步处理：`decrypt` 剥掉加密、`verify` 确认数据库能打开且有地形、`fix` 修复玩家数据里的 32 位长度字符串并把旧式 `actorprefix` 实体整理成现代按区块存储。

> **先备份。** 所有命令就地改写文件，请务必在副本上操作。

### 快速使用

```bash
./gradlew build                                   # 构建，产出 build/libs/nbconv-1.0.0-all.jar
cp -r 你的存档 ./my-world                          # 复制一份
java -jar build/libs/nbconv-1.0.0-all.jar decrypt my-world
java -jar build/libs/nbconv-1.0.0-all.jar verify  my-world
java -jar build/libs/nbconv-1.0.0-all.jar fix     my-world
java -jar build/libs/nbconv-1.0.0-all.jar verify  my-world
```

### 保留与丢失

保留：地形与群系、方块状态、玩家位置/背包/游戏模式、容器内容物、地图、世界设置。

丢失：网易组件与自定义方块（无原版对应物）、部分圆石墙连接状态、主世界/下界之外维度的实体（`fix` 会在 `skipped:` 里列出数量，不会静默丢弃）。

实体被整理成按区块存储，但下游读取器是否渲染取决于它本身——例如 Chunker 开源版只处理画和展示框。

### 许可

MIT，随便用。格式知识来自社区（[NetEaseMC-Decryptor](https://github.com/ihaiming/NetEaseMC-Decryptor)、[MCWorld-Converter](https://github.com/Carbonateds/MCWorld-Converter)、[Chunker](https://github.com/HiveGames-OSS/Chunker)），本仓库代码为独立实现。
