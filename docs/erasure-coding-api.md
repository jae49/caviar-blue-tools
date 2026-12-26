# Reed-Solomon Erasure Coding API Reference

## Package: `cb.core.tools.erasure`

### Core Classes

#### `ReedSolomonEncoder`

Main class for encoding data into systematic Reed-Solomon shards.

```kotlin
class ReedSolomonEncoder {
    fun encode(data: ByteArray, config: EncodingConfig): List<Shard>
}
```

**Parameters:**
- `data`: Non-empty input data to encode.
- `config`: Encoding configuration (`dataShards`, `parityShards`, `shardSize`).

**Returns:** List of `Shard` objects in chunk order. Each chunk produces `config.totalShards` shards (`config.dataShards` systematic data shards followed by `config.parityShards` parity shards), with global indices `chunkIndex * totalShards + localIndex`.

**Implementation:**
- Systematic matrix-based Reed-Solomon over GF(256) using a shared Cauchy generator ([`RSMatrix`](#rsmatrix)).
- Provably MDS: guarantees reconstruction from **any** `k` valid shards per chunk out of `n` total.

**Throws:**
- `IllegalArgumentException` if `data` is empty.

---

#### `ReedSolomonDecoder`

Main class for reconstructing data from available shards.

```kotlin
class ReedSolomonDecoder {
    fun decode(shards: List<Shard>): ReconstructionResult
    fun canReconstruct(shards: List<Shard>, config: EncodingConfig): Boolean
}
```

**Parameters:**
- `shards`: Available shards in any order. Duplicate identical shards are deduplicated; conflicting duplicates are rejected with `CORRUPTED_SHARDS`.
- `config`: Expected encoding configuration for `canReconstruct`.

**Returns:**
- `decode`: `ReconstructionResult.Success` containing the verified original bytes and `ReconstructionDiagnostics`, or `ReconstructionResult.Failure` with a specific `ReconstructionError`.
- `canReconstruct`: `true` if metadata, shard sizes, and index bounds are consistent and every expected chunk (`0 until expectedChunks`) has at least `config.dataShards` distinct shards.

**Implementation:**
- Fast path (`DecodingStrategy.FAST_PATH_ALL_DATA`): when all data shards are present, copies data shards directly without GF arithmetic.
- Erasure path (`DecodingStrategy.MATRIX_INVERSION`): prioritizes intact data shards (copied directly via `System.arraycopy`), caches inverted $k \times k$ submatrices across chunks with matching erasure patterns, and reconstructs only missing data shards directly into the output buffer.
- Verifies reconstructed output against the SHA-256 checksum in `ShardMetadata`.

---

#### `SpaceEfficientReedSolomonEncoder`

Encoder that minimizes padding overhead on small files by sizing single-chunk shards to `ceil(data.size / dataShards)`.

```kotlin
class SpaceEfficientReedSolomonEncoder {
    fun encode(data: ByteArray, config: EncodingConfig): List<Shard>
    fun encode(
        data: ByteArray,
        dataShards: Int,
        parityShards: Int,
        shardSize: Int? = null
    ): List<ByteArray>
}
```

**Behavior:**
- `encode(data, config)`: If `data.size <= optimalShardSize * config.dataShards` (where `optimalShardSize` is bounded by `config.shardSize`), encodes as a single chunk with `actualShardSize = ceil(data.size / config.dataShards)` and records `actualShardSize` in `ShardMetadata.config`. Larger inputs delegate to standard multi-chunk encoding using `config.shardSize`.
- `encode(data, dataShards, parityShards, shardSize)`: Low-level byte-array interface. When `shardSize` is explicitly provided, requires `shardSize > 0` and `shardSize * dataShards >= data.size` (throws `IllegalArgumentException` rather than truncating).
- Shards produced by `encode(data, config)` decode directly with `ReedSolomonDecoder`.

---

## Models Package: `cb.core.tools.erasure.models`

### `EncodingConfig`

```kotlin
data class EncodingConfig(
    val dataShards: Int,        // Minimum shards per chunk needed for reconstruction (k)
    val parityShards: Int,      // Redundancy shards per chunk (n - k)
    val shardSize: Int = 8192   // Bytes per shard
) {
    val totalShards: Int = dataShards + parityShards
}
```

**Constraints (validated in `init`):**
- `dataShards > 0`
- `parityShards > 0`
- `dataShards + parityShards <= 256` (GF(256) limit)
- `shardSize > 0`

---

### `Shard`

```kotlin
data class Shard(
    val index: Int,             // Non-negative global shard index
    val data: ByteArray,
    val metadata: ShardMetadata
) {
    val isDataShard: Boolean    // (index % metadata.config.totalShards) < metadata.config.dataShards
    val isParityShard: Boolean  // !isDataShard
}
```

**Constraints:** `index >= 0`. Uses content-based `equals`/`hashCode` on `data`.

---

### `ShardMetadata`

```kotlin
data class ShardMetadata(
    val originalSize: Long,
    val config: EncodingConfig,
    val checksum: String,       // Lowercase hex SHA-256 of the original data
    val chunkIndex: Int? = null // Stream chunk index stamped by StreamingEncoder
) {
    val timestamp: Long = System.currentTimeMillis()
}
```

**Note:** `timestamp` is declared in the class body so it is excluded from `equals`/`hashCode`, ensuring deterministic shard equality when encoding identical data twice.

---

### `ReconstructionResult`, `ReconstructionError`, and Diagnostics

```kotlin
sealed class ReconstructionResult {
    data class Success(
        val data: ByteArray,
        val diagnostics: ReconstructionDiagnostics? = null
    ) : ReconstructionResult()

    data class Failure(
        val error: ReconstructionError,
        val message: String? = null,
        val diagnostics: ReconstructionDiagnostics? = null
    ) : ReconstructionResult()

    data class Partial(
        val recoveredBytes: Long,
        val totalBytes: Long,
        val diagnostics: ReconstructionDiagnostics? = null
    ) : ReconstructionResult()
}

enum class ReconstructionError(val description: String) {
    INSUFFICIENT_SHARDS,
    CORRUPTED_SHARDS,
    INVALID_CONFIGURATION,
    MATH_ERROR,
    INCOMPATIBLE_SHARDS,
    MATRIX_INVERSION_FAILED,
    POLYNOMIAL_INTERPOLATION_FAILED,
    SHARD_SIZE_MISMATCH,
    INVALID_SHARD_INDEX,
    DECODING_TIMEOUT
}

data class ReconstructionDiagnostics(
    val usedShardIndices: List<Int>,
    val attemptedCombinations: List<List<Int>>? = null,
    val reconstructionTimeMs: Long? = null,
    val memoryUsedBytes: Long? = null,
    val decodingStrategy: DecodingStrategy? = null,
    val warnings: List<String>? = null,
    val performanceMetrics: PerformanceMetrics? = null
)

enum class DecodingStrategy {
    FAST_PATH_ALL_DATA,
    MATRIX_INVERSION
}

data class PerformanceMetrics(
    val matrixOperationsCount: Int? = null,
    val fieldOperationsCount: Long? = null,
    val chunkProcessingTimeMs: Map<Int, Long>? = null,
    val cacheHitRate: Double? = null
)
```

---

## Streaming Package: `cb.core.tools.erasure.stream`

### `StreamingEncoder`

Cold `Flow`-based encoder for processing large `InputStream`s chunk by chunk.

```kotlin
class StreamingEncoder {
    fun setBufferSize(size: Int)

    fun encodeStream(
        input: InputStream,
        config: EncodingConfig
    ): Flow<Shard>

    fun encodeChunked(
        input: InputStream,
        chunkSize: Int,
        config: EncodingConfig
    ): Flow<List<Shard>>
}
```

**Notes:**
- Neither method is `suspend`; both return cold `Flow`s executed when collected.
- `encodeChunked` emits ready-to-decode `List<Shard>` batches stamped with incrementing `ShardMetadata.chunkIndex` values (`0, 1, 2, ...`) and pairs directly with `StreamingDecoder.decodeStream`.
- `encodeStream` emits a flat `Flow<Shard>` (also stamped with `chunkIndex`) using the buffer size configured via `setBufferSize` (default: 1 MB). Prefer `encodeChunked` when pairing with `StreamingDecoder`.

---

### `StreamingDecoder`

Cold `Flow`-based decoder that buffers incoming shard batches by `ShardMetadata.chunkIndex` and emits reconstructed chunks strictly in order (`0, 1, 2, ...`).

```kotlin
class StreamingDecoder {
    fun decodeStream(shardFlow: Flow<List<Shard>>): Flow<ByteArray>
}

class ReconstructionException(
    message: String,
    val error: ReconstructionError
) : Exception(message)
```

**Behavior:**
- Handles out-of-order shard arrival and incremental delivery across multi-sub-chunk buffers.
- Emitted chunks are removed from the internal buffer immediately; trailing redundant shards for already-emitted chunks are ignored.
- Throws `ReconstructionException` if decoding a chunk fails or if un-reconstructable chunks remain when the upstream flow completes.

---

## Matrix Package: `cb.core.tools.erasure.matrix`

### `RSMatrix`

Single source of truth for the systematic Cauchy/MDS generator matrix used by every encoder and decoder.

```kotlin
object RSMatrix {
    fun parityMatrix(dataShards: Int, parityShards: Int): Array<IntArray>
    fun generator(dataShards: Int, totalShards: Int): Array<IntArray>
}
```

- `parityMatrix(k, m)` returns the cached `m × k` Cauchy matrix $C_{i,j} = (i \oplus (m + j))^{-1}$ in GF(256).
- `generator(k, n)` returns the cached `n × k` systematic `[I_k | C]` matrix.
- **Read-only contract:** Returned arrays are shared cached instances and **must not** be mutated by callers.

### `MatrixUtils`

```kotlin
object MatrixUtils {
    fun invertMatrix(matrix: Array<IntArray>): Array<IntArray>?
    fun extractSubmatrix(matrix: Array<IntArray>, rowIndices: List<Int>): Array<IntArray>
}
```

### `SystematicRSEncoder` and `SystematicRSDecoder`

Lower-level matrix encoder and decoder backing `ReedSolomonEncoder` and `ReedSolomonDecoder`. Both also expose raw `List<ByteArray>` overloads (`encode(data, dataShards, parityShards)` and `decode(shards, shardIndices, dataShards, totalShards)`) for callers managing their own framing/metadata.

---

## Math Package: `cb.core.tools.erasure.math`

### `GaloisField`

GF(256) finite-field arithmetic (primitive polynomial `0x11d`: $x^8 + x^4 + x^3 + x^2 + 1$) backed by precomputed `exp`, `log`, and 64 KB multiplication lookup tables.

```kotlin
object GaloisField {
    fun add(a: Int, b: Int): Int
    fun subtract(a: Int, b: Int): Int
    fun multiply(a: Int, b: Int): Int
    fun divide(a: Int, b: Int): Int
    fun power(base: Int, exponent: Int): Int
    fun inverse(a: Int): Int
    fun exp(exponent: Int): Int
    fun log(value: Int): Int
    fun isValid(value: Int): Boolean

    fun multiplyRegion(
        coeff: Int,
        src: ByteArray,
        srcOffset: Int,
        dest: ByteArray,
        destOffset: Int,
        len: Int
    )

    fun multiplyRegionInto(
        coeff: Int,
        src: ByteArray,
        dest: ByteArray,
        len: Int = src.size
    )

    fun multiplyRegionInto(
        coeff: Int,
        src: ByteArray,
        srcOffset: Int,
        dest: ByteArray,
        destOffset: Int,
        len: Int
    )

    fun evaluatePolynomial(polynomial: IntArray, x: Int): Int
}
```

---

## Error Handling & Thread Safety

- **Encoding** throws `IllegalArgumentException` on invalid configs, empty data, or undersized explicit `shardSize`.
- **Decoding** returns `ReconstructionResult.Failure(error, message)` rather than throwing (except `StreamingDecoder`, which throws `ReconstructionException` on stream failure).
- **Thread safety**: `ReedSolomonEncoder`, `ReedSolomonDecoder`, `SpaceEfficientReedSolomonEncoder`, `RSMatrix`, `MatrixUtils`, and `GaloisField` are thread-safe. `StreamingEncoder` has mutable `bufferSize` state; configure it before concurrent use or use one instance per stream.

---

## Performance Characteristics

Measured on JDK 25 (`gradle slowTests`, 1 MB–4 MB payloads):

| Operation | Complexity | Measured Throughput |
|-----------|------------|---------------------|
| Encoding (`8+4`, 4 MB) | $O(\text{bytes} \times p)$ | ~550 MB/s |
| Encoding (`4+2`, 1 MB) | $O(\text{bytes} \times p)$ | ~650 MB/s |
| Decoding (all data shards) | $O(\text{bytes})$ | Memory-copy speed |
| Decoding (`10+6`, 1 MB, 2–3 erasures) | $O(k^3 + \text{bytes} \times e)$ | ~960–1,650 MB/s |
| Decoding (`10+6`, 1 MB, 6 erasures / max) | $O(k^3 + \text{bytes} \times e)$ | ~815 MB/s |

Where $k$ = `dataShards`, $p$ = `parityShards`, and $e \le p$ = missing data shards (the $O(k^3)$ matrix inversion is cached per unique erasure pattern across all chunks in a decode call).
