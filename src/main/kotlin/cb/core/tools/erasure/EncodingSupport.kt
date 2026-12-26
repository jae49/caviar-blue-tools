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

import cb.core.tools.erasure.math.GaloisField
import java.security.MessageDigest
import java.util.HexFormat

/** Single shared hex formatter (avoids per-byte `"%02x".format(...)` boxing). */
private val HEX = HexFormat.of()

/**
 * Computes the lowercase-hex SHA-256 checksum of [data].
 *
 * Shared by both encoders and the decoder so the checksum format is defined once.
 */
internal fun sha256Hex(data: ByteArray): String {
    val hash = MessageDigest.getInstance("SHA-256").digest(data)
    return HEX.formatHex(hash)
}

/** L1/L2-cache-friendly horizontal stripe size for multi-shard GF(256) region loops. */
internal const val GF_STRIPE_SIZE = 16384

/**
 * Generates the parity shards for a systematic Reed-Solomon code.
 *
 * Processes data shards in L1-cache-friendly horizontal stripes and uses a direct
 * overwrite on the first data shard (`j == 0`) followed by multiply-accumulate for
 * remaining data shards. [parityMatrix] is the Cauchy/MDS parity block from
 * `RSMatrix`; [dataShards] must all be [shardSize] bytes.
 */
internal fun encodeParityInto(
    parityMatrix: Array<IntArray>,
    dataShards: List<ByteArray>,
    parityShards: Int,
    shardSize: Int
): List<ByteArray> {
    val result = List(parityShards) { ByteArray(shardSize) }
    if (shardSize == 0 || dataShards.isEmpty()) return result

    var offset = 0
    while (offset < shardSize) {
        val len = minOf(GF_STRIPE_SIZE, shardSize - offset)
        for (i in 0 until parityShards) {
            val parityRow = parityMatrix[i]
            val dest = result[i]
            GaloisField.multiplyRegion(parityRow[0], dataShards[0], offset, dest, offset, len)
            for (j in 1 until dataShards.size) {
                GaloisField.multiplyRegionInto(parityRow[j], dataShards[j], offset, dest, offset, len)
            }
        }
        offset += len
    }
    return result
}
