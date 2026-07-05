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

/**
 * Generates the parity shards for a systematic Reed-Solomon code.
 *
 * Each of the [parityShards] outputs is produced a whole shard at a time via
 * `GaloisField.multiplyRegionInto` (one table lookup + XOR per byte). [parityMatrix]
 * is the Cauchy/MDS parity block from `RSMatrix`; [dataShards] must all be [shardSize]
 * bytes. This is the single copy of the parity-generation loop used by every encoder.
 */
internal fun encodeParityInto(
    parityMatrix: Array<IntArray>,
    dataShards: List<ByteArray>,
    parityShards: Int,
    shardSize: Int
): List<ByteArray> = List(parityShards) { i ->
    val parityShard = ByteArray(shardSize)
    for (j in dataShards.indices) {
        GaloisField.multiplyRegionInto(parityMatrix[i][j], dataShards[j], parityShard)
    }
    parityShard
}
