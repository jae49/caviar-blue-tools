package cb.core.tools.erasure.matrix

import cb.core.tools.erasure.GF_STRIPE_SIZE
import cb.core.tools.erasure.math.GaloisField
import cb.core.tools.erasure.models.*
import cb.core.tools.erasure.sha256Hex

/**
 * Systematic Reed-Solomon decoder using matrix inversion.
 * 
 * This decoder can reconstruct the original data from any k shards out of n total shards,
 * where k is the number of data shards. This is the key advantage over polynomial
 * division-based approaches.
 */
class SystematicRSDecoder {
    
    /**
     * Decodes data from available Reed-Solomon shards using the full API.
     * 
     * @param shards List of available Shard objects
     * @return ReconstructionResult indicating success or failure
     */
    fun decode(shards: List<Shard>): ReconstructionResult {
        if (shards.isEmpty()) {
            return ReconstructionResult.Failure(ReconstructionError.INSUFFICIENT_SHARDS)
        }
        
        val firstMeta = shards.first().metadata
        val config = firstMeta.config
        val originalSize = firstMeta.originalSize
        val expectedChecksum = firstMeta.checksum

        if (originalSize <= 0L || originalSize > Int.MAX_VALUE) {
            return ReconstructionResult.Failure(
                ReconstructionError.INVALID_CONFIGURATION,
                "Invalid original size: $originalSize"
            )
        }

        val chunkCapacity = config.shardSize.toLong() * config.dataShards.toLong()
        val expectedChunksLong = ((originalSize - 1L) / chunkCapacity) + 1L
        if (expectedChunksLong > Int.MAX_VALUE) {
            return ReconstructionResult.Failure(
                ReconstructionError.INVALID_CONFIGURATION,
                "Chunk count exceeds supported range"
            )
        }
        val expectedChunks = expectedChunksLong.toInt()
        val maxValidIndex = expectedChunksLong * config.totalShards.toLong()

        // Validate all shards and group deduplicated shards by chunk index
        val chunkMap = HashMap<Int, LinkedHashMap<Int, Shard>>(expectedChunks)
        for (shard in shards) {
            val meta = shard.metadata
            if (meta.config != config ||
                meta.originalSize != originalSize ||
                meta.checksum != expectedChecksum
            ) {
                return ReconstructionResult.Failure(
                    ReconstructionError.INCOMPATIBLE_SHARDS,
                    "Shards have mismatched metadata"
                )
            }
            if (shard.data.size != config.shardSize) {
                return ReconstructionResult.Failure(
                    ReconstructionError.SHARD_SIZE_MISMATCH,
                    "Shard ${shard.index} has size ${shard.data.size}, expected ${config.shardSize}"
                )
            }
            if (shard.index < 0 || shard.index.toLong() >= maxValidIndex) {
                return ReconstructionResult.Failure(
                    ReconstructionError.INVALID_SHARD_INDEX,
                    "Shard index ${shard.index} out of bounds [0, $maxValidIndex)"
                )
            }

            val chunkIdx = shard.index / config.totalShards
            val localIdx = shard.index % config.totalShards
            val chunkShards = chunkMap.getOrPut(chunkIdx) { LinkedHashMap() }
            val existing = chunkShards[localIdx]
            if (existing != null) {
                if (!existing.data.contentEquals(shard.data)) {
                    return ReconstructionResult.Failure(
                        ReconstructionError.CORRUPTED_SHARDS,
                        "Conflicting data for duplicate shard index ${shard.index}"
                    )
                }
            } else {
                chunkShards[localIdx] = shard
            }
        }

        // Verify every expected chunk 0 until expectedChunks has at least dataShards distinct shards
        val orderedChunkGroups = ArrayList<List<Shard>>(expectedChunks)
        for (chunkIdx in 0 until expectedChunks) {
            val chunkShards = chunkMap[chunkIdx]
            if (chunkShards == null || chunkShards.size < config.dataShards) {
                return ReconstructionResult.Failure(ReconstructionError.INSUFFICIENT_SHARDS)
            }
            orderedChunkGroups.add(chunkShards.values.toList())
        }
        
        return try {
            val (reconstructedData, strategy) = reconstructData(orderedChunkGroups, config, originalSize)
            val actualChecksum = sha256Hex(reconstructedData)
            
            if (actualChecksum == expectedChecksum) {
                ReconstructionResult.Success(
                    reconstructedData,
                    ReconstructionDiagnostics(
                        usedShardIndices = shards.map { it.index },
                        decodingStrategy = strategy
                    )
                )
            } else {
                ReconstructionResult.Failure(ReconstructionError.CORRUPTED_SHARDS)
            }
        } catch (e: ArithmeticException) {
            ReconstructionResult.Failure(
                ReconstructionError.MATRIX_INVERSION_FAILED,
                "Matrix inversion failed: ${e.message}"
            )
        } catch (e: IllegalArgumentException) {
            ReconstructionResult.Failure(
                ReconstructionError.INVALID_CONFIGURATION,
                "Invalid configuration: ${e.message}"
            )
        } catch (e: Exception) {
            ReconstructionResult.Failure(
                ReconstructionError.MATH_ERROR,
                "Reconstruction failed: ${e.message}"
            )
        }
    }
    
    /**
     * Decodes data from available Reed-Solomon shards.
     * 
     * @param shards List of available shards (some may be missing/null)
     * @param shardIndices List of indices corresponding to available shards
     * @param dataShards Number of data shards (k)
     * @param totalShards Total number of shards (n)
     * @return Reconstructed data, or null if reconstruction fails
     */
    fun decode(
        shards: List<ByteArray>,
        shardIndices: List<Int>,
        dataShards: Int,
        totalShards: Int
    ): ByteArray? {
        require(shards.size == shardIndices.size) {
            "Number of shards must match number of indices"
        }
        require(shards.size >= dataShards) {
            "Need at least $dataShards shards for reconstruction, got ${shards.size}"
        }
        val shardSize = shards[0].size
        val result = ByteArray(dataShards * shardSize)
        return if (decodeInto(shards, shardIndices, dataShards, totalShards, result, 0, result.size, null) != null) {
            result
        } else {
            null
        }
    }

    /**
     * Low-level decode writing directly into `dest[destOffset until destEnd]`.
     *
     * Key optimizations:
     * - Single O(n) pass to locate intact data shards (fast path avoids all GF math).
     * - When erasures occur, intact data shards are always prioritized over parity shards
     *   and copied directly via `System.arraycopy`, so GF reconstruction runs ONLY for
     *   actually missing data shards.
     * - Missing data shards are reconstructed in L1-cache-friendly horizontal stripes
     *   directly into [dest] (zero per-shard temporary buffers), using direct overwrite
     *   on the first non-zero term.
     * - [inverseCache] reuses inverted k×k submatrices across chunks with identical
     *   erasure patterns, dropping inversion cost from O(chunks · k³) to O(k³).
     *
     * @return the [DecodingStrategy] used, or `null` if the submatrix is singular.
     */
    private fun decodeInto(
        shards: List<ByteArray>,
        shardIndices: List<Int>,
        dataShards: Int,
        totalShards: Int,
        dest: ByteArray,
        destOffset: Int,
        destEnd: Int,
        inverseCache: MutableMap<List<Int>, Array<IntArray>>?
    ): DecodingStrategy? {
        require(shards.size == shardIndices.size) {
            "Number of shards must match number of indices"
        }
        require(shards.size >= dataShards) { 
            "Need at least $dataShards shards for reconstruction, got ${shards.size}" 
        }
        require(shardIndices.all { it in 0 until totalShards }) {
            "Invalid shard indices"
        }
        require(shardIndices.toSet().size == shardIndices.size) {
            "Shard indices must be distinct; duplicates cannot reconstruct"
        }
        require(shards.all { it.size == shards[0].size }) {
            "All shards must have the same size"
        }
        
        val shardSize = shards[0].size

        // Single O(n) pass to locate present data shards and parity shards
        val dataShardPos = IntArray(dataShards) { -1 }
        var presentDataCount = 0
        for (pos in shardIndices.indices) {
            val sIdx = shardIndices[pos]
            if (sIdx < dataShards) {
                dataShardPos[sIdx] = pos
                presentDataCount++
            }
        }

        // Fast path: all data shards are present, copy directly into dest
        if (presentDataCount == dataShards) {
            for (i in 0 until dataShards) {
                val outPos = destOffset + i * shardSize
                if (outPos >= destEnd) break
                val copyLen = minOf(shardSize, destEnd - outPos)
                System.arraycopy(shards[dataShardPos[i]], 0, dest, outPos, copyLen)
            }
            return DecodingStrategy.FAST_PATH_ALL_DATA
        }

        // Prioritize all intact data shards first (sorted), then fill remaining slots
        // with sorted parity shards so we minimize reconstruction work and keep
        // inverseCache keys canonical across chunks.
        val selectedIndices = ArrayList<Int>(dataShards)
        val selectedShards = ArrayList<ByteArray>(dataShards)
        for (i in 0 until dataShards) {
            val pos = dataShardPos[i]
            if (pos != -1) {
                selectedIndices.add(i)
                selectedShards.add(shards[pos])
            }
        }
        val neededParity = dataShards - selectedIndices.size
        if (neededParity > 0) {
            val parityPairs = ArrayList<Pair<Int, ByteArray>>(shards.size - presentDataCount)
            for (pos in shardIndices.indices) {
                val sIdx = shardIndices[pos]
                if (sIdx >= dataShards) {
                    parityPairs.add(sIdx to shards[pos])
                }
            }
            parityPairs.sortBy { it.first }
            for (p in 0 until neededParity) {
                selectedIndices.add(parityPairs[p].first)
                selectedShards.add(parityPairs[p].second)
            }
        }

        val fullMatrix = getEncodingMatrix(dataShards, totalShards)
        val invertedMatrix = inverseCache?.get(selectedIndices) ?: run {
            val subMatrix = MatrixUtils.extractSubmatrix(fullMatrix, selectedIndices)
            val inv = MatrixUtils.invertMatrix(subMatrix)
                ?: return null // Matrix is singular, cannot reconstruct
            inverseCache?.put(selectedIndices, inv)
            inv
        }

        // Copy intact data shards directly; collect only missing data shards that
        // actually fall within [destOffset, destEnd).
        val missingShards = IntArray(dataShards - presentDataCount)
        val missingOutPos = IntArray(dataShards - presentDataCount)
        val missingLengths = IntArray(dataShards - presentDataCount)
        var missingCount = 0

        for (i in 0 until dataShards) {
            val outPos = destOffset + i * shardSize
            if (outPos >= destEnd) break
            val shardLen = minOf(shardSize, destEnd - outPos)
            val pos = dataShardPos[i]
            if (pos != -1) {
                System.arraycopy(shards[pos], 0, dest, outPos, shardLen)
            } else {
                missingShards[missingCount] = i
                missingOutPos[missingCount] = outPos
                missingLengths[missingCount] = shardLen
                missingCount++
            }
        }

        // Reconstruct only the missing data shards in L1-cache-friendly horizontal stripes,
        // writing straight into dest without temporary shard buffers.
        if (missingCount > 0) {
            val maxMissingLen = missingLengths[0] // First missing shard has largest length (<= shardSize)
            var offset = 0
            while (offset < maxMissingLen) {
                val stripeLen = minOf(GF_STRIPE_SIZE, maxMissingLen - offset)
                for (m in 0 until missingCount) {
                    val shardLen = missingLengths[m]
                    if (offset >= shardLen) continue
                    val len = minOf(stripeLen, shardLen - offset)
                    val invRow = invertedMatrix[missingShards[m]]
                    val outPos = missingOutPos[m] + offset
                    var written = false
                    for (j in 0 until dataShards) {
                        val coeff = invRow[j]
                        if (coeff == 0) continue
                        if (!written) {
                            GaloisField.multiplyRegion(coeff, selectedShards[j], offset, dest, outPos, len)
                            written = true
                        } else {
                            GaloisField.multiplyRegionInto(coeff, selectedShards[j], offset, dest, outPos, len)
                        }
                    }
                }
                offset += stripeLen
            }
        }

        return DecodingStrategy.MATRIX_INVERSION
    }
    
    /**
     * Gets the encoding matrix used for systematic Reed-Solomon encoding.
     * Must match the matrix used by the encoder.
     * 
     * @param dataShards Number of data shards
     * @param totalShards Total number of shards
     * @return The full encoding matrix
     */
    private fun getEncodingMatrix(dataShards: Int, totalShards: Int): Array<IntArray> =
        RSMatrix.generator(dataShards, totalShards)
    
    /**
     * The single reconstruction-feasibility check, shared with [cb.core.tools.erasure.ReedSolomonDecoder].
     * Verifies metadata consistency, shard sizing/index bounds, and that every expected chunk
     * (0 until expectedChunks) has at least `config.dataShards` distinct shards.
     */
    internal fun canReconstruct(shards: List<Shard>, config: EncodingConfig): Boolean {
        if (shards.isEmpty()) return false
        val firstMeta = shards.first().metadata
        if (firstMeta.config != config || firstMeta.originalSize <= 0L || firstMeta.originalSize > Int.MAX_VALUE) {
            return false
        }

        val chunkCapacity = config.shardSize.toLong() * config.dataShards.toLong()
        val expectedChunksLong = ((firstMeta.originalSize - 1L) / chunkCapacity) + 1L
        if (expectedChunksLong > Int.MAX_VALUE) return false
        val expectedChunks = expectedChunksLong.toInt()
        val maxValidIndex = expectedChunksLong * config.totalShards.toLong()

        val perChunkIndices = HashMap<Int, HashSet<Int>>(expectedChunks)
        for (shard in shards) {
            val meta = shard.metadata
            if (meta.config != config ||
                meta.originalSize != firstMeta.originalSize ||
                meta.checksum != firstMeta.checksum ||
                shard.data.size != config.shardSize ||
                shard.index < 0 ||
                shard.index.toLong() >= maxValidIndex
            ) {
                return false
            }
            val chunkIdx = shard.index / config.totalShards
            perChunkIndices.getOrPut(chunkIdx) { HashSet() }.add(shard.index % config.totalShards)
        }

        if (perChunkIndices.size < expectedChunks) return false
        for (chunkIdx in 0 until expectedChunks) {
            val localIndices = perChunkIndices[chunkIdx] ?: return false
            if (localIndices.size < config.dataShards) return false
        }
        return true
    }
    
    private fun reconstructData(
        orderedChunkGroups: List<List<Shard>>,
        config: EncodingConfig,
        originalSize: Long
    ): Pair<ByteArray, DecodingStrategy> {
        val totalOutputSize = originalSize.toInt()
        val result = ByteArray(totalOutputSize)
        val chunkSize = config.shardSize * config.dataShards
        // Shared across all chunks: every chunk in a file usually has the same
        // erasure pattern, so the same k×k inverse is reused instead of recomputed.
        val inverseCache = HashMap<List<Int>, Array<IntArray>>()
        var usedMatrixInversion = false

        for (chunkIndex in orderedChunkGroups.indices) {
            val destOffset = chunkIndex * chunkSize
            val destEnd = minOf(destOffset + chunkSize, totalOutputSize)
            val strategy = reconstructChunkInto(
                orderedChunkGroups[chunkIndex],
                config,
                result,
                destOffset,
                destEnd,
                inverseCache
            )
            if (strategy == DecodingStrategy.MATRIX_INVERSION) {
                usedMatrixInversion = true
            }
        }

        val overallStrategy = if (usedMatrixInversion) {
            DecodingStrategy.MATRIX_INVERSION
        } else {
            DecodingStrategy.FAST_PATH_ALL_DATA
        }
        return result to overallStrategy
    }
    
    private fun reconstructChunkInto(
        shards: List<Shard>,
        config: EncodingConfig,
        dest: ByteArray,
        destOffset: Int,
        destEnd: Int,
        inverseCache: MutableMap<List<Int>, Array<IntArray>>
    ): DecodingStrategy {
        val shardData = ArrayList<ByteArray>(shards.size)
        val shardIndices = ArrayList<Int>(shards.size)
        for (shard in shards) {
            shardData.add(shard.data)
            shardIndices.add(shard.index % config.totalShards)
        }

        return decodeInto(
            shardData,
            shardIndices,
            config.dataShards,
            config.totalShards,
            dest,
            destOffset,
            destEnd,
            inverseCache
        ) ?: throw IllegalStateException("Failed to reconstruct chunk")
    }
}