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

package cb.core.tools.sss

import cb.core.tools.sss.models.SSSConfig
import cb.core.tools.sss.models.SecretShare
import java.util.Base64
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Guards the P0.2 fix: shares must not embed anything derived from the secret, so a
 * holder of fewer than `threshold` shares learns nothing (below-threshold security).
 * The per-split matching tag is now a commitment to a random salt (v3 format).
 */
class SaltCommitmentTest {

    private val sss = ShamirSecretSharing()

    @Test
    fun `no share leaks the SHA-256 of the secret`() {
        val secret = "low-entropy-pin-1234".toByteArray()
        val config = SSSConfig(threshold = 3, totalShares = 5)
        val shares = sss.split(secret, config).expectSuccess().shares

        val secretHash = HashHelper.sha256(secret)
        val secretHashB64 = Base64.getEncoder().encodeToString(secretHash)

        for (share in shares) {
            // The commitment must not be the secret's hash.
            assertFalse(share.metadata.secretHash.contentEquals(secretHash),
                "share ${share.index} metadata commitment equals SHA-256(secret)")
            // Neither the data hash nor any serialized bytes may contain it.
            assertFalse(share.dataHash.contentEquals(secretHash))
            val serialized = share.toBase64()
            assertFalse(serialized.contains(secretHashB64),
                "serialized share ${share.index} contains SHA-256(secret)")
        }
    }

    @Test
    fun `two splits of the same secret produce different commitments`() {
        val secret = "same secret".toByteArray()
        val config = SSSConfig(threshold = 2, totalShares = 3)
        val a = sss.split(secret, config).expectSuccess().metadata
        val b = sss.split(secret, config).expectSuccess().metadata
        assertFalse(a.secretHash.contentEquals(b.secretHash))
        assertFalse(a.shareSetId == b.shareSetId)
    }

    @Test
    fun `v3 shares round-trip through serialization and reconstruct`() {
        val secret = "round-trip payload".toByteArray()
        val config = SSSConfig(threshold = 3, totalShares = 5)
        val shares = sss.split(secret, config).expectSuccess().shares

        // Serialize then deserialize each share and reconstruct from a subset.
        val roundTripped = shares.map { SecretShare.fromBase64(it.toBase64()) }
        assertTrue(roundTripped.first().toBase64().startsWith("SSS_${SecretShare.SHARE_VERSION}_"))
        val reconstructed = sss.reconstruct(roundTripped.take(3)).expectSuccess()
        assertEquals(String(secret), String(reconstructed))
    }

    @Test
    fun `v2-labeled shares are still readable (read-compat)`() {
        val secret = "legacy compat".toByteArray()
        val config = SSSConfig(threshold = 3, totalShares = 5)
        val shares = sss.split(secret, config).expectSuccess().shares

        // The modern (5-field) format is structurally identical across v2/v3, so a
        // v2 version label must still parse. Relabel and confirm reconstruction.
        val v2Serialized = shares.map {
            it.toBase64().replaceFirst("SSS_${SecretShare.SHARE_VERSION}_", "SSS_${SecretShare.SHARE_VERSION_V2}_")
        }
        val parsed = v2Serialized.map { SecretShare.fromBase64(it) }
        val reconstructed = sss.reconstruct(parsed.take(3)).expectSuccess()
        assertEquals(String(secret), String(reconstructed))
    }

    @Test
    fun `unsupported version labels are rejected`() {
        val secret = "x".toByteArray()
        val config = SSSConfig(threshold = 2, totalShares = 3)
        val share = sss.split(secret, config).expectSuccess().shares.first()
        val bogus = share.toBase64().replaceFirst("SSS_${SecretShare.SHARE_VERSION}_", "SSS_9.9_")
        var threw = false
        try {
            SecretShare.fromBase64(bogus)
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw, "an unsupported share version must be rejected")
    }

    /** Local SHA-256 helper to avoid depending on production hashing internals. */
    private object HashHelper {
        fun sha256(data: ByteArray): ByteArray =
            java.security.MessageDigest.getInstance("SHA-256").digest(data)
    }
}
