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

package cb.core.tools.sss.models

import cb.core.tools.sss.security.SecureMemory
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import java.util.HexFormat

/**
 * Metadata associated with each secret share for validation and reconstruction.
 * 
 * @property threshold The minimum number of shares required for reconstruction
 * @property totalShares The total number of shares that were generated
 * @property secretSize The size of the original secret in bytes
 * @property secretHash Per-split commitment: SHA-256 of a random salt, used only to
 *   match shares to one split operation. It is independent of the secret and leaks
 *   nothing about it (v3+). Legacy v1/v2 shares carry SHA-256 of the secret here.
 * @property timestamp When the share was created
 * @property shareSetId Unique identifier for this set of shares
 */
data class ShareMetadata(
    val threshold: Int,
    val totalShares: Int,
    val secretSize: Int,
    val secretHash: ByteArray,
    val timestamp: Instant = Instant.now(),
    val shareSetId: String = generateShareSetId()
) {
    init {
        require(threshold > 0) { 
            "Threshold must be positive, got: $threshold" 
        }
        require(totalShares >= threshold) { 
            "Total shares ($totalShares) must be at least threshold ($threshold)" 
        }
        require(secretSize > 0) { 
            "Secret size must be positive, got: $secretSize" 
        }
        require(secretHash.size == 32) { 
            "Secret hash must be SHA-256 (32 bytes), got: ${secretHash.size} bytes" 
        }
        require(shareSetId.isNotBlank()) { 
            "Share set ID cannot be blank" 
        }
    }

    /**
     * Checks if this metadata is compatible with another for share combination.
     * 
     * Metadata is compatible if all parameters match exactly, including:
     * - Threshold and total shares configuration
     * - Secret size and hash
     * - Share set ID (ensures shares are from the same split operation)
     * 
     * @param other The metadata to compare with
     * @return true if metadata is compatible for reconstruction
     */
    fun isCompatibleWith(other: ShareMetadata): Boolean {
        return threshold == other.threshold &&
                totalShares == other.totalShares &&
                secretSize == other.secretSize &&
                SecureMemory.constantTimeEquals(secretHash, other.secretHash) &&
                shareSetId == other.shareSetId
    }

    /**
     * Validates if a reconstructed secret matches the expected hash.
     * 
     * Verifies both the size and SHA-256 hash of the reconstructed secret
     * to ensure successful and accurate reconstruction.
     * 
     * @param secret The reconstructed secret bytes
     * @return true if the secret matches expected size and hash
     */
    fun validateSecret(secret: ByteArray): Boolean {
        return secret.size == secretSize &&
                SecureMemory.constantTimeEquals(computeSecretHash(secret), secretHash)
    }

    /**
     * Serializes metadata to Base64 for embedding in shares.
     * 
     * Encodes all metadata fields into a pipe-delimited string, then Base64
     * encodes the result for safe storage and transmission.
     * 
     * @return Base64-encoded metadata string
     */
    fun toBase64(): String {
        val parts = listOf(
            threshold.toString(),
            totalShares.toString(),
            secretSize.toString(),
            Base64.getEncoder().encodeToString(secretHash),
            timestamp.toEpochMilli().toString(),
            shareSetId
        )
        return Base64.getEncoder().encodeToString(parts.joinToString("|").toByteArray())
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ShareMetadata) return false

        return threshold == other.threshold &&
                totalShares == other.totalShares &&
                secretSize == other.secretSize &&
                SecureMemory.constantTimeEquals(secretHash, other.secretHash) &&
                shareSetId == other.shareSetId
    }

    override fun hashCode(): Int {
        var result = threshold
        result = 31 * result + totalShares
        result = 31 * result + secretSize
        result = 31 * result + secretHash.contentHashCode()
        result = 31 * result + shareSetId.hashCode()
        return result
    }

    override fun toString(): String {
        return "ShareMetadata(threshold=$threshold, totalShares=$totalShares, " +
                "secretSize=$secretSize, shareSetId=$shareSetId, timestamp=$timestamp)"
    }

    companion object {
        /** Size in bytes of the random per-split salt whose hash forms the commitment. */
        const val SALT_SIZE = 32

        // SecureRandom is thread-safe, so a shared instance is safe here (unlike
        // MessageDigest, which must be created per-call — see computeSecretHash).
        private val secureRandom = SecureRandom()
        private val HEX = HexFormat.of()

        /**
         * Computes SHA-256 hash of a secret.
         *
         * Used to create a fingerprint of the original secret for integrity
         * verification after reconstruction.
         *
         * @param secret The secret data to hash
         * @return 32-byte SHA-256 hash
         */
        fun computeSecretHash(secret: ByteArray): ByteArray {
            // Local MessageDigest per call: it is stateful and not thread-safe,
            // so a shared instance corrupts hashes under concurrent use.
            return MessageDigest.getInstance("SHA-256").digest(secret)
        }

        /**
         * Generates a unique share set identifier.
         *
         * Uses cryptographically secure randomness so IDs cannot be guessed or
         * correlated across split operations. A millisecond timestamp prefix is
         * kept only for human readability; uniqueness comes from the random suffix.
         *
         * @return Unique identifier string in format "timestamp-randomHex"
         */
        fun generateShareSetId(): String {
            val timestamp = System.currentTimeMillis()
            val randomBytes = ByteArray(9)
            secureRandom.nextBytes(randomBytes)
            val randomHex = HEX.formatHex(randomBytes)
            return "$timestamp-$randomHex"
        }

        /**
         * Deserializes metadata from Base64.
         * 
         * Decodes a Base64 string back into ShareMetadata, parsing the
         * pipe-delimited fields.
         * 
         * @param encoded Base64-encoded metadata string
         * @return Deserialized ShareMetadata instance
         * @throws IllegalArgumentException if format is invalid
         */
        fun fromBase64(encoded: String): ShareMetadata {
            val decoded = String(Base64.getDecoder().decode(encoded))
            val parts = decoded.split("|")
            
            require(parts.size == 6) { 
                "Invalid metadata format, expected 6 parts, got ${parts.size}" 
            }

            return ShareMetadata(
                threshold = parts[0].toInt(),
                totalShares = parts[1].toInt(),
                secretSize = parts[2].toInt(),
                secretHash = Base64.getDecoder().decode(parts[3]),
                timestamp = Instant.ofEpochMilli(parts[4].toLong()),
                shareSetId = parts[5]
            )
        }

        /**
         * Creates metadata for a secret and configuration.
         * 
         * Factory method that generates appropriate metadata including
         * computing the secret hash and generating a unique share set ID.
         * 
         * @param secret The secret data being split
         * @param config The configuration for splitting
         * @return New ShareMetadata instance
         */
        fun create(secret: ByteArray, config: SSSConfig): ShareMetadata {
            // Commit to a fresh random salt rather than to the secret itself.
            // Embedding SHA-256(secret) in every share (the pre-v3 behavior) let a
            // holder of a SINGLE share brute-force or confirm guesses of low-entropy
            // secrets offline, breaking Shamir's below-threshold security guarantee.
            // SHA-256(random salt) still gives every share of one split the same
            // matching tag while revealing nothing about the secret.
            val salt = ByteArray(SALT_SIZE)
            secureRandom.nextBytes(salt)
            return ShareMetadata(
                threshold = config.threshold,
                totalShares = config.totalShares,
                secretSize = secret.size,
                secretHash = computeSecretHash(salt)
            )
        }
    }
}