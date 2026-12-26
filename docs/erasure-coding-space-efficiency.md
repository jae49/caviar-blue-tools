# Erasure Coding Space Efficiency Guide

## Problem: Padding Overhead on Small Payloads

`ReedSolomonEncoder` uses a fixed `EncodingConfig.shardSize` (default `8192` bytes). When encoding payloads smaller than one full chunk (`shardSize * dataShards`), the final chunk is zero-padded to full shard size:

- **1 KB payload with `4+2` (default 8 KB shards)**: 6 × 8 KB = 48 KB total (4,700% overhead).
- **10 KB payload with `4+2` (default 8 KB shards)**: 6 × 8 KB = 48 KB total (380% overhead).

## Solution: `SpaceEfficientReedSolomonEncoder`

`SpaceEfficientReedSolomonEncoder` minimizes padding on single-chunk payloads by sizing shards directly to `ceil(data.size / dataShards)` and storing that actual shard size in `ShardMetadata.config`:

```kotlin
import cb.core.tools.erasure.ReedSolomonDecoder
import cb.core.tools.erasure.SpaceEfficientReedSolomonEncoder
import cb.core.tools.erasure.models.EncodingConfig

val encoder = SpaceEfficientReedSolomonEncoder()
val config = EncodingConfig(dataShards = 4, parityShards = 2) // default shardSize = 8192

// Single-chunk payload (<= 32 KB for 4+2 with 8 KB max shardSize):
// shardSize shrinks to ceil(data.size / 4), giving ~50% parity overhead.
val shards = encoder.encode(data, config)

// Decodes directly with the standard ReedSolomonDecoder
val decoder = ReedSolomonDecoder()
val result = decoder.decode(shards.take(4))
```

### How Sizing Works

1. **Single-chunk threshold**: `config.shardSize` acts as the upper bound for a single chunk (`maxSingleChunk = config.shardSize * config.dataShards`).
   - With `4+2` and default `shardSize = 8192`, payloads up to **32 KB** encode as a single chunk with `actualShardSize = ceil(data.size / dataShards)`:
     - **1 KB payload**: `actualShardSize = 256 B` → 1.5 KB total (**50% overhead**, matching the theoretical minimum `2/4`).
     - **10 KB payload**: `actualShardSize = 2,560 B` → 15 KB total (**50% overhead**).
   - Payloads larger than `config.shardSize * config.dataShards` (e.g., **100 KB** with default `shardSize = 8192`) fall back to standard multi-chunk encoding using `config.shardSize`. If you want single-chunk minimal overhead for a 100 KB `4+2` file, raise `config.shardSize` (e.g., `EncodingConfig(4, 2, shardSize = 32768)` → `actualShardSize = 25,600 B`, 150 KB total / **50% overhead**).
2. **Small `config.shardSize` values**: Configs with `shardSize < 256` (e.g., `shardSize = 64`) are supported cleanly for both single- and multi-chunk data.
3. **Metadata transparency**: `ShardMetadata.config.shardSize` records the exact shard size used, so `ReedSolomonDecoder` requires no special configuration.

### Low-Level `ByteArray` Overload

```kotlin
// Automatic minimal shard size: ceil(data.size / dataShards)
val shardArrays = encoder.encode(data, dataShards = 4, parityShards = 2)

// Explicit shard size (must satisfy shardSize > 0 and shardSize * dataShards >= data.size)
val paddedShardArrays = encoder.encode(data, dataShards = 4, parityShards = 2, shardSize = 512)
```

Passing an explicit `shardSize` too small to hold `data` throws `IllegalArgumentException` rather than silently truncating the input.

### When to Use

- **Small or variable-size files** where default 8 KB shards waste significant space.
- **Storage-constrained environments** where actual storage overhead should closely match `parityShards / dataShards`.
- **Trade-off**: Each encoded object may have a different shard size, which is transparent to `ReedSolomonDecoder` (via `ShardMetadata`) but requires storage layers that handle variable-length blobs.

### Migration

`SpaceEfficientReedSolomonEncoder.encode(data, config)` has the same signature and return type as `ReedSolomonEncoder.encode(data, config)`:

```kotlin
// Before
val encoder = ReedSolomonEncoder()

// After
val encoder = SpaceEfficientReedSolomonEncoder()
```
