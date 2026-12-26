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

package cb.core.tools.erasure.stream

import cb.core.tools.erasure.ReedSolomonDecoder
import cb.core.tools.erasure.models.ReconstructionError
import cb.core.tools.erasure.models.ReconstructionResult
import cb.core.tools.erasure.models.Shard
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

class StreamingDecoder {
    private val decoder = ReedSolomonDecoder()
    
    fun decodeStream(shardFlow: Flow<List<Shard>>): Flow<ByteArray> = flow {
        val chunkMap = mutableMapOf<Int, MutableList<Shard>>()
        // Emit chunks strictly in order. Only chunk [nextChunkToEmit] is examined per
        // batch (not a full rescan of everything accumulated), and emitted chunks are
        // removed from the map so memory is bounded by the out-of-order window.
        var nextChunkToEmit = 0

        shardFlow.collect { shards ->
            for (shard in shards) {
                val chunkIndex = shard.metadata.chunkIndex ?: 0
                // Ignore trailing/redundant shards for chunks already decoded and emitted.
                if (chunkIndex < nextChunkToEmit) continue
                chunkMap.getOrPut(chunkIndex) { mutableListOf() }.add(shard)
            }

            // Drain as many consecutive completed chunks as are ready.
            while (true) {
                val chunkShards = chunkMap[nextChunkToEmit] ?: break
                val config = chunkShards.firstOrNull()?.metadata?.config ?: break
                if (!decoder.canReconstruct(chunkShards, config)) break

                when (val result = decoder.decode(chunkShards)) {
                    is ReconstructionResult.Success -> {
                        emit(result.data)
                        chunkMap.remove(nextChunkToEmit)
                        nextChunkToEmit++
                    }
                    is ReconstructionResult.Failure -> {
                        throw ReconstructionException(
                            "Failed to reconstruct chunk $nextChunkToEmit: ${result.error}",
                            result.error
                        )
                    }
                    // Not enough valid shards yet — wait for more before advancing.
                    is ReconstructionResult.Partial -> break
                }
            }
        }

        if (chunkMap.isNotEmpty()) {
            val unprocessedChunks = chunkMap.keys.sorted().joinToString(", ")
            throw ReconstructionException(
                "Unable to reconstruct chunks: $unprocessedChunks",
                ReconstructionError.INSUFFICIENT_SHARDS
            )
        }
    }
}

class ReconstructionException(
    message: String,
    val error: ReconstructionError
) : Exception(message)