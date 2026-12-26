/*
 * Copyright 2025 John Engelman
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package cb.core.tools.erasure

import cb.core.tools.erasure.matrix.RSMatrix
import cb.core.tools.erasure.models.*

/**
 * Space-efficient Reed-Solomon encoder that minimizes storage overhead.
 * 
 * Key optimizations:
 * 1. Dynamic shard sizing based on data size
 * 2. Single-chunk encoding for smaller files
 * 3. Minimal padding overhead
 * 
 * This encoder ensures that the actual storage overhead closely matches
 * the theoretical overhead (parityShards/dataShards).
 */
class SpaceEfficientReedSolomonEncoder {
    
    /**
     * Encodes data with automatic shard size calculation for minimal overhead.
     * 
     * @param data Input data to encode
     * @param config Base configuration (shard size will be optimized)
     * @return List of space-efficient shards
     */
    fun encode(data: ByteArray, config: EncodingConfig): List<Shard> {
        require(data.isNotEmpty()) { "Data cannot be empty" }
        
        // Calculate optimal shard size
        val optimalShardSize = calculateOptimalShardSize(data.size, config)
        val optimizedConfig = config.copy(shardSize = optimalShardSize)
        
        // For single-chunk data, use direct encoding
        if (data.size.toLong() <= optimalShardSize.toLong() * config.dataShards.toLong()) {
            return encodeSingleChunk(data, optimizedConfig)
        }
        
        // For multi-chunk data, use standard chunking
        return encodeMultiChunk(data, optimizedConfig)
    }
    
    /**
     * Encodes data with a specific shard size (for compatibility).
     */
    fun encode(data: ByteArray, dataShards: Int, parityShards: Int, shardSize: Int? = null): List<ByteArray> {
        require(dataShards > 0) { "dataShards must be positive" }
        require(parityShards > 0) { "parityShards must be positive" }
        require(data.isNotEmpty()) { "data cannot be empty" }
        
        val totalShards = dataShards + parityShards
        require(totalShards <= 256) { "Total shards cannot exceed 256 for GF(256)" }
        
        // Calculate optimal shard size if not provided, and verify caller-provided size fits data
        val minRequiredShardSize = ((data.size - 1) / dataShards) + 1
        val actualShardSize = shardSize ?: minRequiredShardSize
        require(actualShardSize > 0) { "shardSize must be positive" }
        require(actualShardSize.toLong() * dataShards.toLong() >= data.size.toLong()) {
            "shardSize ($actualShardSize) * dataShards ($dataShards) is smaller than data size (${data.size})"
        }
        
        // Create data shards by splitting input data
        val shards = mutableListOf<ByteArray>()
        for (i in 0 until dataShards) {
            val shard = ByteArray(actualShardSize)
            val start = i * actualShardSize
            val end = minOf(start + actualShardSize, data.size)
            if (start < data.size) {
                data.copyInto(shard, 0, start, end)
            }
            shards.add(shard)
        }
        
        // Cauchy parity matrix (MDS); region multiply-add a whole shard at a time.
        val parityMatrix = RSMatrix.parityMatrix(dataShards, parityShards)
        shards.addAll(encodeParityInto(parityMatrix, shards.toList(), parityShards, actualShardSize))

        return shards
    }
    
    private fun calculateOptimalShardSize(dataSize: Int, config: EncodingConfig): Int {
        // The minimal-padding shard size, clamped to a practical range. Cap the
        // lower bound at maxShardSize so configs with shardSize < 256 do not crash.
        val maxShardSize = config.shardSize
        val minShardSize = minOf(256, maxShardSize)
        val idealShardSize = ((dataSize - 1) / config.dataShards) + 1
        return idealShardSize.coerceIn(minShardSize, maxShardSize)
    }
    
    private fun encodeSingleChunk(data: ByteArray, config: EncodingConfig): List<Shard> {
        val checksum = sha256Hex(data)
        
        // Minimal padding - only pad to make divisible by dataShards
        val actualShardSize = ((data.size - 1) / config.dataShards) + 1
        
        // Create metadata with the actual shard size used
        val actualConfig = config.copy(shardSize = actualShardSize)
        val metadata = ShardMetadata(
            originalSize = data.size.toLong(),
            config = actualConfig,
            checksum = checksum
        )
        
        val shards = mutableListOf<Shard>()
        
        // Create data shards
        for (i in 0 until config.dataShards) {
            val shardData = ByteArray(actualShardSize)
            val start = i * actualShardSize
            val end = minOf(start + actualShardSize, data.size)
            if (start < data.size) {
                System.arraycopy(data, start, shardData, 0, end - start)
            }
            shards.add(Shard(i, shardData, metadata))
        }
        
        // Cauchy parity matrix (MDS); region multiply-add a whole shard at a time.
        val parityMatrix = RSMatrix.parityMatrix(config.dataShards, config.parityShards)
        val parity = encodeParityInto(parityMatrix, shards.map { it.data }, config.parityShards, actualShardSize)
        for (i in parity.indices) {
            shards.add(Shard(config.dataShards + i, parity[i], metadata))
        }

        return shards
    }

    private fun encodeMultiChunk(data: ByteArray, config: EncodingConfig): List<Shard> {
        // For larger files, use the standard encoder
        val standardEncoder = ReedSolomonEncoder()
        return standardEncoder.encode(data, config)
    }
}