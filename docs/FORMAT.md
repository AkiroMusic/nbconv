# NetEase Bedrock world format notes

What `nbconv` had to work around, and how each check was confirmed. Everything below was verified
against a real modern world; none of it is guesswork.

## 1. LevelDB file encryption

Every encrypted file starts with a 4-byte magic:

```
80 1D 30 01
```

Everything after the magic is the original file XORed against an 8-byte repeating key:

```
out[i] = in[i - 4] ^ key[i % key.length]
```

### Where the key comes from

`CURRENT` is itself encrypted, and its plaintext is just the manifest file name plus a newline:

```
MANIFEST-000123\n
```

So the key falls out of XORing the ciphertext against the known plaintext:

```
key[i] = CURRENT[4 + i] ^ ("MANIFEST-000123\n")[i]   for i < 18
```

A key that repeats in both halves (16 bytes, halves identical) is collapsed to 8 bytes.

### How to tell whether a world is encrypted

Two independent signals:

- `CURRENT` begins with `80 1D 30 01`.
- Every `.ldb` file's last 8 bytes differ from the standard LevelDB footer magic
  `57 FB 80 8B 24 75 47 DB`. After decryption they match exactly.

### Which files are encrypted

Only files carrying the magic. In practice that means all `.ldb` tables,
`CURRENT` and `MANIFEST-*`. `level.dat`, `levelname.txt` and the write-ahead `*.log` are plaintext
and are left byte-identical.

## 2. Player record and 32-bit string lengths

Bedrock keeps the local player under the LevelDB key `~local_player`. NetEase writes that NBT with
one deviation: a string whose length is stored as **int32** instead of the spec's int16.

A conforming reader sees the tag as a valid but absurd length, walks past the end of the buffer, or
misaligns and leaves trailing bytes. Typical symptom:

```
java.lang.IllegalArgumentException: Unknown tag type 103
```

The sibling tag `saveLongString = 1` is written alongside it, which is a useful hint but not the
signal the fixer relies on.

### Repair strategy

`NbtReader` parses strictly first, collecting the offset of every string. If the walk does not consume
the buffer exactly, it retries treating candidate offsets as 32-bit lengths — last offset first,
because the corrupt length is what pushes the reader past the tail. Candidates come from the strict
walk plus a scan for fields shaped like a 32-bit length with a zero high half followed by text.

Every repair is re-parsed from the raw bytes before anything is written. If the rewritten buffer does
not parse strictly, the record is left untouched and reported.

The rewrite is byte-preserving: two zero bytes are removed from each repaired length field and
everything else is copied verbatim.

## 3. Entity storage

NetEase writes entities only in the legacy layout:

```
key   = "actorprefix" + 8-byte entity id
value = bare little-endian NBT compound with Pos, Rotation, identifier, ...
```

Modern readers look for per-chunk records instead:

```
key   = chunkX (int32 LE) + chunkZ (int32 LE) [ + dimension (int32 LE) ] + 0x32
value = concatenation of bare NBT compounds, one per entity
```

The dimension field is omitted for the overworld and present for other dimensions. `fix` computes the
chunk from each entity's `Pos`, buckets records accordingly and writes one concatenated record per
chunk.

Entities are skipped (and counted) when:

- the NBT does not parse,
- there is no `Pos` list of three floats,
- the dimension is neither overworld (0) nor nether (1), because those use a different key layout.

## 4. Key layout reference

| Key | Length | Meaning |
|-----|--------|---------|
| `x(4) z(4) type(1) y(1)` | 10 | Sub-chunk terrain; `type = 0x2F`, `y` is the sub-chunk index |
| `x(4) z(4) type(1)` | 9 | Overworld per-chunk record; `type = 0x32` is entities |
| `x(4) z(4) dim(4) type(1)` | 13 | Non-overworld per-chunk record |

All integers are little-endian. The sub-chunk key places the type byte *before* `y`, which is easy
to get wrong when counting bytes.

## 5. Verifying a conversion

Three checks are enough to trust a result:

1. All `.ldb` files end with `57 FB 80 8B 24 75 47 DB`.
2. The database opens and iterates without error.
3. Sub-chunk records exist in the tens of thousands for a played world, and the player record is present.

`nbconv verify` performs all three.
