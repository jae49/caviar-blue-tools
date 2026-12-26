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

import cb.core.tools.erasure.models.EncodingConfig
import cb.core.tools.erasure.models.ReconstructionResult
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class SpaceEfficientReedSolomonEncoderTest {

    private val encoder = SpaceEfficientReedSolomonEncoder()
    private val decoder = ReedSolomonDecoder()

    @Test
    fun `encode handles config shardSize smaller than 256 for single and multi-chunk data`() {
        val config = EncodingConfig(dataShards = 4, parityShards = 2, shardSize = 64)

        val smallData = ByteArray(100) { it.toByte() }
        val smallShards = encoder.encode(smallData, config)
        val smallDecoded = decoder.decode(smallShards.drop(2))
        assertTrue(smallDecoded is ReconstructionResult.Success)
        assertArrayEquals(smallData, (smallDecoded as ReconstructionResult.Success).data)

        val multiChunkData = ByteArray(600) { (it * 5).toByte() }
        val multiShards = encoder.encode(multiChunkData, config)
        val multiDecoded = decoder.decode(multiShards)
        assertTrue(multiDecoded is ReconstructionResult.Success)
        assertArrayEquals(multiChunkData, (multiDecoded as ReconstructionResult.Success).data)
    }

    @Test
    fun `encode rejects explicit shardSize too small to fit data instead of silently truncating`() {
        val data = ByteArray(100) { it.toByte() }

        assertThrows<IllegalArgumentException> {
            encoder.encode(data, dataShards = 4, parityShards = 2, shardSize = 10)
        }
        assertThrows<IllegalArgumentException> {
            encoder.encode(data, dataShards = 4, parityShards = 2, shardSize = 0)
        }
    }
}
