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

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import kotlin.random.Random
import cb.core.tools.erasure.models.EncodingConfig
import cb.core.tools.erasure.models.ReconstructionResult
import cb.core.tools.erasure.models.ReconstructionError

class FastIntegrationTest {

    @Test
    fun testBasicErasureRecovery() {
        // Create 256 bytes of random data
        val originalData = ByteArray(256) { Random.nextBytes(1)[0] }
        
        // Configure encoding: 4 data shards + 2 parity shards = 6 total shards
        val config = EncodingConfig(dataShards = 4, parityShards = 2)
        
        // Create encoder and decoder instances
        val encoder = ReedSolomonEncoder()
        val decoder = ReedSolomonDecoder()
        
        // Encode the data into shards
        val allShards = encoder.encode(originalData, config)
        assertEquals(6, allShards.size, "Should have 6 total shards (4 data + 2 parity)")
        
        // Test 1: Use all data shards (no reconstruction needed)
        val dataShards = allShards.take(4)
        val result1 = decoder.decode(dataShards)
        assertTrue(result1 is ReconstructionResult.Success)
        assertArrayEquals(originalData, (result1 as ReconstructionResult.Success).data)
        
        // Test 2: Use minimum shards with one erasure
        val minShards = listOf(allShards[0], allShards[1], allShards[2], allShards[3]) // Use first 4 shards
        val result2 = decoder.decode(minShards)
        assertTrue(result2 is ReconstructionResult.Success)
        assertArrayEquals(originalData, (result2 as ReconstructionResult.Success).data)

        // Test 3: EVERY 4-of-6 combination reconstructs. The systematic Cauchy/MDS
        // generator guarantees any-k-of-n recovery (this assertion was removed when the
        // now-deleted polynomial path could not handle some combinations).
        val indices = allShards.indices.toList()
        for (combo in indices.combinations(config.dataShards)) {
            val subset = combo.map { allShards[it] }
            val result3 = decoder.decode(subset)
            assertTrue(result3 is ReconstructionResult.Success,
                "Reconstruction failed for shard combination $combo")
            assertArrayEquals(originalData, (result3 as ReconstructionResult.Success).data,
                "Data mismatch for shard combination $combo")
        }
    }

    /** All size-[k] index combinations of this list, order-independent. */
    private fun <T> List<T>.combinations(k: Int): List<List<T>> {
        if (k == 0) return listOf(emptyList())
        if (k > size) return emptyList()
        val result = mutableListOf<List<T>>()
        for (i in indices) {
            val head = this[i]
            for (tail in subList(i + 1, size).combinations(k - 1)) {
                result.add(listOf(head) + tail)
            }
        }
        return result
    }
    
    @Test
    fun testSmallDataSizes() {
        val encoder = ReedSolomonEncoder()
        val decoder = ReedSolomonDecoder()
        val config = EncodingConfig(dataShards = 2, parityShards = 1)
        
        // Test various small sizes
        val sizes = listOf(1, 10, 100, 512)
        
        for (size in sizes) {
            val data = ByteArray(size) { (it % 256).toByte() }
            val shards = encoder.encode(data, config)
            
            // Test with minimum shards
            val minShards = shards.take(2)
            val result = decoder.decode(minShards)
            
            assertTrue(result is ReconstructionResult.Success, 
                "Failed to reconstruct data of size $size")
            assertArrayEquals(data, (result as ReconstructionResult.Success).data,
                "Data mismatch for size $size")
        }
    }
    
    @Test
    fun testInsufficientShardsFailureFast() {
        val originalData = ByteArray(100) { Random.nextBytes(1)[0] }
        val config = EncodingConfig(dataShards = 4, parityShards = 2)
        
        val encoder = ReedSolomonEncoder()
        val decoder = ReedSolomonDecoder()
        
        val allShards = encoder.encode(originalData, config)
        
        // Use only 3 shards (less than the minimum required 4)
        val insufficientShards = allShards.take(3)
        
        val result = decoder.decode(insufficientShards)
        assertTrue(result is ReconstructionResult.Failure, 
            "Reconstruction should fail with insufficient shards")
        
        val failure = result as ReconstructionResult.Failure
        assertEquals(ReconstructionError.INSUFFICIENT_SHARDS, failure.error,
            "Should report insufficient shards error")
    }
}