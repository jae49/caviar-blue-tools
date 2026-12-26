# Reed-Solomon Erasure Coding Usage Guide

## Overview

The Reed-Solomon Erasure Coding module (`cb.core.tools.erasure`) protects data against shard loss by encoding input bytes into `dataShards` systematic data shards plus `parityShards` Cauchy parity shards over GF(256). Because a Cauchy parity matrix is Maximum Distance Separable (MDS), **any** `dataShards` valid shards per chunk out of `dataShards + parityShards` total can reconstruct the original data.

## Key Features

- **Guaranteed any-k-of-n reconstruction**: Cauchy/MDS generator in [`RSMatrix`](erasure-coding-api.md#rsmatrix) with no shard-combination limitations.
- **Systematic encoding**: Intact data shards are copied directly during decoding; GF(256) reconstruction runs only for missing data shards.
- **High throughput**: Table-driven region multiplication, 8-byte word XOR fast path, L1/L2 cache striping, and per-erasure-pattern inverse matrix caching.
- **Space-efficient small-file mode**: [`SpaceEfficientReedSolomonEncoder`](erasure-coding-space-efficiency.md) dynamically shrinks shard size for small payloads.
- **Coroutines streaming**: Cold `Flow`-based `StreamingEncoder` and `StreamingDecoder` for large streams.
- **SHA-256 verification**: Decoded output is verified against the checksum stored in `ShardMetadata`.

## Basic Usage

### Encoding and Decoding

```kotlin
import cb.core.tools.erasure.ReedSolomonDecoder
import cb.core.tools.erasure.ReedSolomonEncoder
import cb.core.tools.erasure.models.EncodingConfig
import cb.core.tools.erasure.models.ReconstructionResult

val config = EncodingConfig(
    dataShards = 4,    // Minimum shards needed per chunk (k)
    parityShards = 2   // Redundancy shards per chunk (n - k)
)

val encoder = ReedSolomonEncoder()
val decoder = ReedSolomonDecoder()

val originalData = "Hello, World!".toByteArray()
val shards = encoder.encode(originalData, config)

// Lose any 2 shards (keeping 4 out of 6) — contiguous or non-contiguous
val nonContiguousShards = listOf(shards[1], shards[2], shards[4], shards[5])

if (decoder.canReconstruct(nonContiguousShards, config)) {
    when (val result = decoder.decode(nonContiguousShards)) {
        is ReconstructionResult.Success -> {
            println("Reconstructed: ${String(result.data)}")
            println("Strategy: ${result.diagnostics?.decodingStrategy}")
            println("Shards used: ${result.diagnostics?.usedShardIndices}")
        }
        is ReconstructionResult.Failure -> {
            println("Failed (${result.error}): ${result.message}")
        }
        is ReconstructionResult.Partial -> {
            println("Partial recovery: ${result.recoveredBytes}/${result.totalBytes}")
        }
    }
}
```

### Multi-Chunk Payloads

Inputs larger than `config.shardSize * config.dataShards` are automatically split into chunks of `config.totalShards` shards each:

- Shard indices are global: `chunkIndex * config.totalShards + localIndex`.
- `shard.isDataShard` is `true` whenever `(shard.index % config.totalShards) < config.dataShards`.
- `decoder.decode(availableShards)` accepts shards in **any order** (including out-of-order chunks) as long as **every** chunk has at least `config.dataShards` distinct shards.

### Streaming Large Files

Use `StreamingEncoder.encodeChunked` paired with `StreamingDecoder.decodeStream` to process large files without loading the whole file into memory:

```kotlin
import cb.core.tools.erasure.models.EncodingConfig
import cb.core.tools.erasure.stream.StreamingDecoder
import cb.core.tools.erasure.stream.StreamingEncoder
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import java.io.File

runBlocking {
    val config = EncodingConfig(dataShards = 8, parityShards = 4, shardSize = 8192)
    val streamEncoder = StreamingEncoder()
    val streamDecoder = StreamingDecoder()

    // Chunk size aligned with one RS chunk (8 * 8192 = 64 KB)
    val streamChunkSize = config.dataShards * config.shardSize

    File("input.bin").inputStream().use { input ->
        File("recovered.bin").outputStream().use { output ->
            // Simulate dropping 2 shards from every streamed chunk
            val survivedShards = streamEncoder
                .encodeChunked(input, streamChunkSize, config)
                .map { chunkShards -> chunkShards.drop(2) }

            streamDecoder.decodeStream(survivedShards).collect { decodedChunk ->
                output.write(decodedChunk)
            }
        }
    }
}
```

**Tip:** `StreamingEncoder.encodeStream(input, config)` emits a flat `Flow<Shard>` stamped with `chunkIndex` (using a buffer size configured via `setBufferSize`, default 1 MB). When feeding `StreamingDecoder.decodeStream`, prefer `encodeChunked` so each emitted `List<Shard>` maps cleanly to a stream chunk.

## Choosing Configuration Values

```kotlin
data class EncodingConfig(
    val dataShards: Int,        // > 0
    val parityShards: Int,      // > 0, dataShards + parityShards <= 256
    val shardSize: Int = 8192   // > 0 (bytes per shard)
)
```

| Use Case | `dataShards` | `parityShards` | Storage Overhead | Max Lost Shards |
|---|---|---|---|---|
| High reliability | 4 | 4 | 100% | 4 of 8 (50%) |
| Balanced | 8 | 4 | 50% | 4 of 12 (33%) |
| Space efficient | 10 | 2 | 20% | 2 of 12 (17%) |
| Distributed storage | 16 | 8 | 50% | 8 of 24 (33%) |

For small payloads where fixed 8 KB shards would create excessive padding overhead, use `SpaceEfficientReedSolomonEncoder` (see the [Space Efficiency Guide](erasure-coding-space-efficiency.md)):

```kotlin
import cb.core.tools.erasure.SpaceEfficientReedSolomonEncoder

val encoder = SpaceEfficientReedSolomonEncoder()
val shards = encoder.encode(smallData, EncodingConfig(dataShards = 4, parityShards = 2))
// Decodes with the standard ReedSolomonDecoder
val result = ReedSolomonDecoder().decode(shards.take(4))
```

## Error Handling and Diagnostics

`ReedSolomonDecoder.decode` validates inputs and returns structured `ReconstructionError` values:

```kotlin
when (val result = decoder.decode(availableShards)) {
    is ReconstructionResult.Success -> {
        val data = result.data
        val strategy = result.diagnostics?.decodingStrategy // FAST_PATH_ALL_DATA or MATRIX_INVERSION
        val usedIndices = result.diagnostics?.usedShardIndices
    }
    is ReconstructionResult.Failure -> when (result.error) {
        ReconstructionError.INSUFFICIENT_SHARDS ->
            println("One or more chunks have fewer than dataShards distinct shards")
        ReconstructionError.CORRUPTED_SHARDS ->
            println("Checksum verification failed or conflicting duplicate shards detected")
        ReconstructionError.INCOMPATIBLE_SHARDS ->
            println("Shards come from different encoding operations (metadata mismatch)")
        ReconstructionError.SHARD_SIZE_MISMATCH ->
            println("One or more shards do not match config.shardSize")
        ReconstructionError.INVALID_SHARD_INDEX ->
            println("One or more shard indices are out of bounds for originalSize/config")
        ReconstructionError.INVALID_CONFIGURATION ->
            println("Invalid metadata configuration: ${result.message}")
        ReconstructionError.MATRIX_INVERSION_FAILED,
        ReconstructionError.MATH_ERROR ->
            println("Decoding computation error: ${result.message}")
        else -> println("Decode failed: ${result.error}")
    }
    is ReconstructionResult.Partial -> Unit
}
```

## Performance Characteristics

Measured on JDK 25 (`gradle slowTests`, 1 MB–4 MB payloads):

| Scenario | Typical Throughput |
|---|---|
| Encode (`4+2`, 1 MB) | ~650 MB/s |
| Encode (`8+4`, 4 MB) | ~550 MB/s |
| Decode (`10+6`, 1 MB, 2–3 erasures) | ~960–1,650 MB/s |
| Decode (`10+6`, 1 MB, 6 erasures / max) | ~815 MB/s |
| Decode (all data shards present) | Fast-path direct `System.arraycopy` |

### Practical Tips

1. **Prefer data shards when > k shards are available**: `ReedSolomonDecoder` automatically prioritizes intact data shards over parity shards and only runs GF(256) reconstruction for missing data shards.
2. **Use streaming for large files**: Avoids holding the full input and all shards in heap simultaneously.
3. **Use `SpaceEfficientReedSolomonEncoder` for small files**: Keeps storage overhead close to `parityShards / dataShards`.
4. **Store `ShardMetadata` alongside shards**: `originalSize`, `config`, and `checksum` are required to reassemble and verify shards on recovery.

## Example: File Protection Service

```kotlin
import cb.core.tools.erasure.ReedSolomonDecoder
import cb.core.tools.erasure.ReedSolomonEncoder
import cb.core.tools.erasure.models.EncodingConfig
import cb.core.tools.erasure.models.ReconstructionResult
import cb.core.tools.erasure.models.Shard
import cb.core.tools.erasure.models.ShardMetadata
import java.io.File

class FileProtectionService(
    private val config: EncodingConfig = EncodingConfig(dataShards = 8, parityShards = 4)
) {
    private val encoder = ReedSolomonEncoder()
    private val decoder = ReedSolomonDecoder()

    fun protectFile(inputFile: File, outputDir: File): ShardMetadata {
        outputDir.mkdirs()
        val shards = encoder.encode(inputFile.readBytes(), config)
        shards.forEach { shard ->
            File(outputDir, "shard_${shard.index}.dat").writeBytes(shard.data)
        }
        return shards.first().metadata
    }

    fun recoverFile(shardDir: File, metadata: ShardMetadata, outputFile: File): Boolean {
        val shards = shardDir.listFiles { f ->
            f.name.startsWith("shard_") && f.name.endsWith(".dat")
        }?.mapNotNull { file ->
            val index = file.name.removePrefix("shard_").removeSuffix(".dat").toIntOrNull()
            index?.let { Shard(index = it, data = file.readBytes(), metadata = metadata) }
        } ?: emptyList()

        return when (val result = decoder.decode(shards)) {
            is ReconstructionResult.Success -> {
                outputFile.writeBytes(result.data)
                true
            }
            else -> false
        }
    }
}
```

## Mathematical Background

- **Finite field**: $\text{GF}(2^8)$ with primitive polynomial $x^8 + x^4 + x^3 + x^2 + 1$ (`0x11d`).
- **Generator matrix**: Systematic `[I_k | C]` where `C` is a Cauchy matrix $C_{i,j} = (i \oplus (m + j))^{-1}$ (`i in 0 until m`, `j in 0 until k`). Every square submatrix of a Cauchy matrix is invertible over GF(256), guaranteeing the MDS property for all valid configurations up to $k + m \le 256$.
- **Decoding**: Gaussian elimination in GF(256) inverts the selected $k \times k$ submatrix once per unique erasure pattern across chunks, followed by region multiply-accumulate for missing data shards only.
