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

package cb.core.tools.sss.crypto

import cb.core.tools.sss.models.SSSConfig
import cb.core.tools.sss.security.SecureMemory

/**
 * Generates cryptographically secure polynomials for Shamir Secret Sharing.
 * 
 * Creates random polynomials of degree k-1 where the constant term is the secret,
 * ensuring information-theoretic security of the sharing scheme.
 */
class PolynomialGenerator(
    private val randomGenerator: SecureRandomGenerator = SecureRandomGenerator()
) {
    
    /**
     * Generates polynomial coefficients for a single byte of the secret.
     * 
     * The polynomial has the form: f(x) = secret + a₁x + a₂x² + ... + aₖ₋₁xᵏ⁻¹
     * where all coefficients (except the secret) are randomly generated.
     * 
     * @param secretByte The secret value to be the constant term
     * @param config The SSS configuration specifying the threshold
     * @return Array of polynomial coefficients [secret, a₁, a₂, ..., aₖ₋₁]
     */
    fun generateCoefficients(secretByte: Byte, config: SSSConfig): IntArray {
        val coefficients = IntArray(config.threshold)
        
        // The constant term is the secret
        coefficients[0] = secretByte.toInt() and 0xFF
        
        // Generate random coefficients for terms x¹ through xᵏ⁻¹
        for (i in 1 until config.threshold) {
            coefficients[i] = randomGenerator.nextFieldElement()
        }
        
        return coefficients
    }
    
    /**
     * Generates polynomial coefficients for multiple bytes of the secret.
     * 
     * Creates a separate polynomial for each byte of the secret, all with
     * the same degree but independent random coefficients.
     * 
     * @param secretBytes The secret bytes to encode
     * @param config The SSS configuration
     * @return List of coefficient arrays, one per secret byte
     */
    fun generateCoefficientsForSecret(secretBytes: ByteArray, config: SSSConfig): List<IntArray> {
        val threshold = config.threshold
        val randomPerByte = threshold - 1

        // Draw all random coefficients in a single bulk call instead of
        // secretSize * (threshold - 1) individual SecureRandom.nextInt(256) draws.
        val randomBytes = if (randomPerByte > 0) {
            randomGenerator.nextBytes(secretBytes.size * randomPerByte)
        } else {
            ByteArray(0)
        }

        return try {
            List(secretBytes.size) { byteIndex ->
                val coefficients = IntArray(threshold)
                // The constant term is the secret byte.
                coefficients[0] = secretBytes[byteIndex].toInt() and 0xFF
                val base = byteIndex * randomPerByte
                for (i in 1 until threshold) {
                    coefficients[i] = randomBytes[base + (i - 1)].toInt() and 0xFF
                }
                coefficients
            }
        } finally {
            // The bulk buffer held raw coefficients; clear it once copied out.
            SecureMemory.clear(randomBytes)
        }
    }

    /**
     * Generates polynomial coefficients for all bytes of [secretBytes] into a single
     * flat byte-major [ByteArray] of length `secretBytes.size * config.threshold`.
     *
     * Byte `b`'s coefficients live at `[b * threshold, (b + 1) * threshold)` with the
     * secret byte at offset 0. Using one flat `ByteArray` instead of `secretSize`
     * separate `IntArray`s eliminates up to 1024 allocations per split, shrinks memory
     * 4×, and keeps evaluation sequential in L1 cache.
     */
    internal fun generateFlatCoefficientsForSecret(secretBytes: ByteArray, config: SSSConfig): ByteArray {
        val threshold = config.threshold
        val randomPerByte = threshold - 1
        val flat = ByteArray(secretBytes.size * threshold)

        if (randomPerByte == 0) {
            System.arraycopy(secretBytes, 0, flat, 0, secretBytes.size)
            return flat
        }

        val randomBytes = randomGenerator.nextBytes(secretBytes.size * randomPerByte)
        return try {
            for (byteIndex in secretBytes.indices) {
                val flatBase = byteIndex * threshold
                flat[flatBase] = secretBytes[byteIndex]
                System.arraycopy(randomBytes, byteIndex * randomPerByte, flat, flatBase + 1, randomPerByte)
            }
            flat
        } finally {
            SecureMemory.clear(randomBytes)
        }
    }
    
    /**
     * Validates that generated coefficients meet security requirements.
     * 
     * Ensures that:
     * - All coefficients are valid field elements
     * - The polynomial has the correct degree
     * - Higher-degree coefficients are not all zero (which would reduce security)
     * 
     * @param coefficients The polynomial coefficients to validate
     * @param config The SSS configuration
     * @return true if coefficients are valid, false otherwise
     */
    fun validateCoefficients(coefficients: IntArray, config: SSSConfig): Boolean {
        // Check correct number of coefficients
        if (coefficients.size != config.threshold) {
            return false
        }
        
        // Check all coefficients are valid field elements
        if (coefficients.any { it < 0 || it > 255 }) {
            return false
        }
        
        // For threshold > 1, ensure not all higher coefficients are zero
        // (This would effectively reduce the threshold)
        if (config.threshold > 1) {
            val hasNonZeroHigherCoefficient = (1 until coefficients.size).any { coefficients[it] != 0 }
            if (!hasNonZeroHigherCoefficient) {
                return false
            }
        }
        
        return true
    }
}