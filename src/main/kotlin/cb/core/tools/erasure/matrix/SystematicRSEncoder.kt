package cb.core.tools.erasure.matrix

import cb.core.tools.erasure.encodeParityInto
import cb.core.tools.erasure.models.*
import cb.core.tools.erasure.sha256Hex

/**
 * Systematic Reed-Solomon encoder using matrix multiplication.
 * 
 * This encoder implements a systematic Reed-Solomon code where:
 * - The first k shards contain the original data unchanged
 * - The remaining n-k shards contain parity data
 * 
 * The systematic property ensures that if no data shards are lost,
 * reconstruction requires no computation.
 */
class SystematicRSEncoder {

    /**
     * Encodes data into systematic Reed-Solomon shards using the full API.
     * 
     * @param data Input data to encode
     * @param config Encoding configuration
     * @return List of Shard objects with proper metadata
     */
    fun encode(data: ByteArray, config: EncodingConfig): List<Shard> =
        encode(data, config, streamChunkIndex = null)

    /**
     * Internal overload that stamps [ShardMetadata.chunkIndex] at construction time
     * so streaming callers avoid copying every [Shard] and [ShardMetadata] afterward.
     */
    internal fun encode(data: ByteArray, config: EncodingConfig, streamChunkIndex: Int?): List<Shard> {
        require(data.isNotEmpty()) { "Data cannot be empty" }

        val checksum = sha256Hex(data)
        val metadata = ShardMetadata(
            originalSize = data.size.toLong(),
            config = config,
            checksum = checksum,
            chunkIndex = streamChunkIndex
        )

        // Encode straight from source slices: the only per-shard allocation is the
        // shard's own storage (zero-padded automatically at the tail). No separate
        // pad-whole-input or copy-each-chunk passes. The chunk count matches the old
        // pad+chunk path by the identity ceil(ceil(n/s)/d) == ceil(n/(s*d)).
        val chunkSize = config.shardSize * config.dataShards
        val numChunks = ((data.size - 1) / chunkSize) + 1
        val parityMatrix = RSMatrix.parityMatrix(config.dataShards, config.parityShards)

        val shards = ArrayList<Shard>(numChunks * config.totalShards)
        for (chunkIndex in 0 until numChunks) {
            encodeChunkFromSource(data, chunkIndex * chunkSize, config, metadata, chunkIndex, parityMatrix, shards)
        }

        return shards
    }
    
    /**
     * Encodes data into systematic Reed-Solomon shards (simple interface).
     * 
     * @param data Input data to encode
     * @param dataShards Number of data shards (k)
     * @param parityShards Number of parity shards (n-k)
     * @return List of encoded shards where the first k are data shards
     *         and the remaining are parity shards
     */
    fun encode(data: ByteArray, dataShards: Int, parityShards: Int): List<ByteArray> {
        require(dataShards > 0) { "dataShards must be positive" }
        require(parityShards > 0) { "parityShards must be positive" }
        require(data.isNotEmpty()) { "data cannot be empty" }
        
        val totalShards = dataShards + parityShards
        require(totalShards <= 256) { "Total shards cannot exceed 256 for GF(256)" }
        
        // Calculate shard size (pad if necessary)
        val shardSize = (data.size + dataShards - 1) / dataShards
        
        // Create data shards by splitting input data
        val shards = mutableListOf<ByteArray>()
        for (i in 0 until dataShards) {
            val shard = ByteArray(shardSize)
            val start = i * shardSize
            val end = minOf(start + shardSize, data.size)
            if (start < data.size) {
                data.copyInto(shard, 0, start, end)
                // Remaining bytes are already 0 from ByteArray initialization
            }
            shards.add(shard)
        }
        
        // Systematic encoding: the first k rows of the generator are the identity
        // (the data shards above) and the parity rows are a Cauchy matrix, which
        // guarantees the MDS property (recover from ANY k of n). See RSMatrix.
        val parityMatrix = RSMatrix.parityMatrix(dataShards, parityShards)
        shards.addAll(encodeParityInto(parityMatrix, shards.toList(), parityShards, shardSize))

        return shards
    }
    
    /**
     * Gets the encoding matrix used for systematic Reed-Solomon encoding.
     * This is primarily for testing and debugging purposes.
     * 
     * @param dataShards Number of data shards
     * @param totalShards Total number of shards
     * @return The full encoding matrix
     */
    fun getEncodingMatrix(dataShards: Int, totalShards: Int): Array<IntArray> =
        RSMatrix.generator(dataShards, totalShards)

    /**
     * Encodes one chunk directly from [source] starting at [chunkStart], appending the
     * data shards followed by the parity shards to [out].
     *
     * Each data shard is copied once from the source (the tail shard is zero-padded
     * automatically by the fresh `ByteArray`); there is no intermediate whole-input
     * pad buffer and no per-chunk copy. [parityMatrix] is passed in pre-fetched so it
     * is not looked up per chunk.
     */
    private fun encodeChunkFromSource(
        source: ByteArray,
        chunkStart: Int,
        config: EncodingConfig,
        metadata: ShardMetadata,
        chunkIndex: Int,
        parityMatrix: Array<IntArray>,
        out: MutableList<Shard>
    ) {
        val shardSize = config.shardSize
        val dataShards = ArrayList<ByteArray>(config.dataShards)

        // Create data shards by copying source slices directly.
        for (shardIndex in 0 until config.dataShards) {
            val shardData = ByteArray(shardSize)
            val startIndex = chunkStart + shardIndex * shardSize
            if (startIndex < source.size) {
                val length = minOf(shardSize, source.size - startIndex)
                System.arraycopy(source, startIndex, shardData, 0, length)
            }
            val globalShardIndex = chunkIndex * config.totalShards + shardIndex
            dataShards.add(shardData)
            out.add(Shard(globalShardIndex, shardData, metadata))
        }

        // Generate parity shards a whole shard at a time via region multiply-add.
        val parityShards = encodeParityInto(parityMatrix, dataShards, config.parityShards, shardSize)
        for (parityIndex in parityShards.indices) {
            val globalShardIndex = chunkIndex * config.totalShards + config.dataShards + parityIndex
            out.add(Shard(globalShardIndex, parityShards[parityIndex], metadata))
        }
    }
}