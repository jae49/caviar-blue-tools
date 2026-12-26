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

import cb.core.tools.erasure.math.GaloisField
import cb.core.tools.sss.crypto.PolynomialGenerator
import cb.core.tools.sss.models.*
import cb.core.tools.sss.security.SecureMemory
import cb.core.tools.sss.validation.ConfigValidator

/**
 * Core implementation for splitting secrets into shares using Shamir Secret Sharing.
 * 
 * This class handles the mathematical operations of creating polynomial shares
 * from a secret, leveraging the existing GaloisField infrastructure for
 * field arithmetic operations.
 */
class SecretSplitter(
    private val polynomialGenerator: PolynomialGenerator = PolynomialGenerator(),
    private val configValidator: ConfigValidator = ConfigValidator
) {
    
    /**
     * Splits a secret into shares according to the provided configuration.
     * 
     * @param secret The secret bytes to split
     * @param config The SSS configuration specifying threshold and total shares
     * @return Success result with shares and metadata, or Failure with error details
     */
    fun split(secret: ByteArray, config: SSSConfig): SSSResult<SplitResult> {
        // Validate config and secret size together. SSSConfig's init block already
        // guarantees config invariants, so the extra value here is the secret-size
        // check that init cannot perform. (The high-level API sanitizes any leaky
        // Failure message before it reaches the caller.)
        val validationResult = configValidator.validateForSplitting(config, secret.size)
        if (validationResult is SSSResult.Failure) {
            return SSSResult.Failure(validationResult.error, validationResult.message, validationResult.cause)
        }

        // Generate flat byte-major polynomial coefficients for all bytes of the secret
        val flatCoefficients = polynomialGenerator.generateFlatCoefficientsForSecret(secret, config)
        
        try {
            // Create metadata for validation
            val metadata = ShareMetadata.create(secret, config)
            
            // Create shares by evaluating polynomials at x = 1, 2, ..., n
            val shares = createShares(flatCoefficients, secret.size, config, metadata)
            
            return SSSResult.Success(SplitResult(shares, metadata))
        } finally {
            // Clear polynomial coefficients (including secret constant terms) from memory
            SecureMemory.clear(flatCoefficients)
        }
    }
    
    /**
     * Creates shares by evaluating flat byte-major polynomials at x = 1, 2, ..., n.
     */
    private fun createShares(
        flatCoefficients: ByteArray,
        secretSize: Int,
        config: SSSConfig,
        metadata: ShareMetadata
    ): List<SecretShare> {
        val threshold = config.threshold
        val shares = ArrayList<SecretShare>(config.totalShares)
        
        // Create shares for indices 1 through totalShares
        for (shareIndex in 1..config.totalShares) {
            val shareData = ByteArray(secretSize)
            
            // Evaluate each byte's polynomial at x = shareIndex using pre-indexed mulTable[shareIndex]
            for (byteIndex in 0 until secretSize) {
                shareData[byteIndex] = GaloisField.evaluateFlatPolynomial(
                    flatCoefficients,
                    byteIndex * threshold,
                    threshold,
                    shareIndex
                )
            }
            
            shares.add(SecretShare(
                index = shareIndex,
                data = shareData,
                metadata = metadata
            ))
        }
        
        return shares
    }
    
    /**
     * Result of a successful split operation.
     * 
     * @property shares The generated secret shares
     * @property metadata Metadata for share validation and reconstruction
     */
    data class SplitResult(
        val shares: List<SecretShare>,
        val metadata: ShareMetadata
    )
}