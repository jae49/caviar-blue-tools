# Shamir Secret Sharing Security Guide

## Table of Contents
1. [Security Model](#security-model)
2. [Threat Analysis](#threat-analysis)
3. [Security Properties](#security-properties)
4. [Implementation Security](#implementation-security)
5. [Operational Security](#operational-security)
6. [Security Recommendations](#security-recommendations)
7. [Known Limitations](#known-limitations)
8. [Security Checklist](#security-checklist)

## Security Model

### Cryptographic Foundation

Shamir Secret Sharing is based on polynomial interpolation over finite fields. This implementation uses:

- **Finite Field**: GF(256) - Galois Field with 256 elements
- **Polynomial Degree**: k-1 where k is the threshold
- **Information Theoretic Security**: k-1 shares reveal zero information about the secret

### Security Assumptions

1. **Random Number Generation**: Cryptographically secure random number generator (SecureRandom)
2. **Finite Field Arithmetic**: Correct implementation of GF(256) operations
3. **Share Independence**: Shares are distributed through independent channels
4. **Computational Bounds**: Adversary cannot brute-force GF(256) exhaustively

## Threat Analysis

### Threats and Mitigations

#### 1. Share Tampering
**Threat**: Attacker modifies share data to corrupt reconstruction or learn information

**Mitigations**:
- SHA-256 integrity checking on each share
- Share set ID prevents mixing shares from different operations
- Comprehensive validation before reconstruction

```kotlin
// Each share includes integrity hash
val share = SecretShare(
    index = 1,
    data = shareData,
    metadata = metadata,
    dataHash = computeDataHash(index, shareData, metadata)
)

// Validation detects tampering
if (!share.verifyIntegrity()) {
    // Share has been tampered with
}
```

#### 2. Insufficient Randomness
**Threat**: Poor randomness in polynomial coefficients reduces security

**Mitigations**:
- Uses Java SecureRandom for all random generation
- Statistical tests validate randomness quality
- No predictable patterns in coefficient generation

```kotlin
class SecureRandomGenerator {
    private val secureRandom = SecureRandom()
    
    fun nextFieldElement(): Int {
        return secureRandom.nextInt(256)
    }
}
```

#### 3. Side-Channel Attacks
**Threat**: Timing or memory access patterns reveal information

**Mitigations**:
- Constant-time comparison for sensitive data
- Secure memory clearing after operations
- No data-dependent branching in critical paths

```kotlin
// Constant-time comparison
fun constantTimeEquals(a: ByteArray?, b: ByteArray?): Boolean {
    if (a === b) return true
    if (a == null || b == null) return false
    if (a.size != b.size) return false
    
    var result = 0
    for (i in a.indices) {
        result = result or (a[i].toInt() xor b[i].toInt())
    }
    
    return result == 0
}
```

#### 4. Information Leakage
**Threat**: Error messages or logs reveal sensitive information

**Mitigations**:
- Sanitized error messages
- No sensitive data in exceptions
- Secure error handler validates all messages

```kotlin
// Safe error message
"Invalid share format"

// Unsafe - reveals details
"Share 3 coefficient 0x4F invalid at byte 127"
```

#### 5. Share Collusion
**Threat**: k-1 shareholders collude to recover secret

**Mitigation**: This is inherent to the threshold scheme. Choose k based on trust model:
- Higher k = more security against collusion
- Lower k = better availability

#### 6. Memory Forensics
**Threat**: Secret remains in memory after use

**Mitigations**:
- Multi-pass secure clearing of sensitive arrays
- Defensive copying with cleanup
- Automatic clearing in finally blocks

```kotlin
fun clear(data: ByteArray?, passes: Int = 3) {
    if (data == null || data.isEmpty()) return

    val rng = ThreadLocalRandom.current()
    repeat(passes) { pass ->
        when (pass % 3) {
            0 -> rng.nextBytes(data)          // Random overwrite (lock-free)
            1 -> Arrays.fill(data, 0xFF.toByte()) // Ones
            2 -> Arrays.fill(data, 0x00.toByte()) // Zeros
        }
    }
    if (passes <= 0 || (passes - 1) % 3 != 2) {
        Arrays.fill(data, 0x00.toByte())
    }
}
```

## Security Properties

### Information Theoretic Security

With k-1 shares, the secret remains perfectly secure:

```kotlin
// Test: k-1 shares reveal no information
val secret = "SuperSecret123"
val config = SSSConfig(threshold = 3, totalShares = 5)
val shares = sss.split(secret, config).getOrThrow().shares

// With only 2 shares (k-1), every possible secret is equally likely
val subset = shares.take(2)
// Cannot determine if secret is "SuperSecret123" or "TotallyDifferent"
```

> **v3 format — no secret-derived data in shares.** Earlier versions embedded
> `SHA-256(original secret)` in every share's metadata. That broke the guarantee
> above: a holder of a *single* share could brute-force or confirm guesses of a
> low-entropy secret (a PIN, password, or short key) offline by comparing hashes.
> From v3, that field is a **commitment to a fresh random salt**
> (`SHA-256(random 32-byte salt)`), generated per split. It is independent of the
> secret, so it leaks nothing, while still giving every share of one split the same
> matching tag. v2 shares remain readable; unauthenticated legacy v1.0 shares are
> rejected by default and require passing `allowLegacyV1 = true` to
> `SecretShare.fromBase64` to prevent downgrade attacks.

### Share Integrity and Binding

Each share includes:
- **Data Hash**: Canonical length-prefixed SHA-256 over `(index, threshold, totalShares, secretSize, secretHash, shareSetId, data)` — detects corruption or tampering of both share bytes and metadata fields
- **Commitment**: `SHA-256(random 32-byte per-split salt)` — a secret-independent matching tag
  (legacy v1/v2 shares carry SHA-256 of the secret here instead)
- **Share Set ID**: Unique, cryptographically random identifier for the split operation
- **Index bounds validation**: `ShareValidator` rejects any share whose index falls outside `1..metadata.totalShares`

This enables:
1. Detection of bit-level corruption and metadata tampering (via the per-share data hash)
2. Verification that shares belong to the same split operation (matching commitment, share-set ID, and optional caller-supplied `ShareMetadata`)

Note: because no secret-derived value is stored, reconstruction is not verified
against a hash of the secret. That check is unnecessary — the per-share data hash
already verifies each contributing share is intact, and Lagrange interpolation then
reconstructs the unique secret determined by those shares.

### Secure Randomness

Statistical tests verify randomness quality:

```kotlin
// Chi-square test for uniform distribution
fun testCoefficientRandomness() {
    val generator = PolynomialGenerator()
    val coefficients = mutableListOf<Int>()
    
    repeat(10000) {
        val poly = generator.generateCoefficients(42.toByte(), config)
        coefficients.addAll(poly.drop(1))
    }
    
    val chiSquare = calculateChiSquare(coefficients)
    assert(chiSquare < criticalValue)
}
```

## Implementation Security

### Defensive Programming

1. **Input Validation**
   ```kotlin
   init {
       require(threshold > 0) { "Threshold must be positive" }
       require(totalShares >= threshold) { "Total shares must be >= threshold" }
       require(secretSize <= MAX_SECRET_SIZE) { "Secret too large" }
   }
   ```

2. **Always-On Cryptographic RNG**
   - `PolynomialGenerator` always draws polynomial coefficients from `SecureRandomGenerator` (`java.security.SecureRandom`). *(Note: `SSSConfig.useSecureRandom` defaults to `true` and is retained for API compatibility; non-secure RNG is never used on the split path.)*

3. **Resource Cleanup**
   ```kotlin
   try {
       val result = processSecret(secret)
       return result
   } finally {
       SecureMemory.clear(secret)  // Always cleanup
   }
   ```

### Memory Security

1. **No String Secrets Internally**
   ```kotlin
   fun split(secret: String, config: SSSConfig): SSSResult<SplitResult> {
       // Convert to bytes immediately
       val secretBytes = secret.toByteArray(Charsets.UTF_8)
       try {
           return split(secretBytes, config)
       } finally {
           SecureMemory.clear(secretBytes)
       }
   }
   ```

2. **Defensive Copies**
   ```kotlin
   fun split(secret: ByteArray, config: SSSConfig): SSSResult<SplitResult> {
       // Work with copy to prevent external modification
       val secretCopy = SecureMemory.defensiveCopy(secret)
       // ... process ...
   }
   ```

### Cryptographic Validation

The implementation includes comprehensive tests for cryptographic properties:

1. **Polynomial Randomness**: Coefficients are uniformly distributed
2. **Share Independence**: Shares are statistically independent
3. **Reconstruction Accuracy**: Original secret is perfectly recovered
4. **Error Detection**: All corruption types are detected

## Operational Security

### Share Distribution

**DO:**
- Use different channels for different shares
- Encrypt shares in transit
- Implement access controls on share storage
- Monitor share access

**DON'T:**
- Send all shares through same channel
- Store shares in same location
- Log share values
- Use predictable share distribution

### Key Management Example

```kotlin
class SecureShareDistribution {
    fun distributeShares(shares: List<SecretShare>, recipients: List<Recipient>) {
        shares.zip(recipients).forEach { (share, recipient) ->
            // Encrypt share for recipient
            val encryptedShare = recipient.publicKey.encrypt(share.toBase64())
            
            // Send through recipient's preferred channel
            when (recipient.channel) {
                Channel.EMAIL -> sendSecureEmail(recipient, encryptedShare)
                Channel.HSM -> storeInHSM(recipient.hsmId, encryptedShare)
                Channel.VAULT -> storeInVault(recipient.vaultPath, encryptedShare)
            }
            
            // Audit log (no share data)
            auditLog.record(
                "Share ${share.index} distributed to ${recipient.id} via ${recipient.channel}"
            )
        }
    }
}
```

### Periodic Security Tasks

1. **Share Rotation**
   ```kotlin
   fun rotateShares(interval: Duration = Duration.ofDays(90)) {
       // Reconstruct with old shares
       val secret = reconstructFromOldShares()
       
       // Generate new shares
       val newShares = sss.split(secret, newConfig)
       
       // Distribute new shares
       distributeNewShares(newShares)
       
       // Revoke old shares
       revokeOldShares()
   }
   ```

2. **Integrity Verification**
   ```kotlin
   fun verifyShareIntegrity(): Map<Int, Boolean> {
       return storedShares.associate { share ->
           share.index to share.verifyIntegrity()
       }
   }
   ```

## Security Recommendations

### Configuration Guidelines

1. **Threshold Selection**
   - **High Security**: k = n-1 (all but one share needed)
   - **Balanced**: k = ⌈(n+1)/2⌉ (majority needed)
   - **High Availability**: k = 2 or 3 (fixed small number)

2. **Total Shares**
   - Consider: Number of trustees, geographic distribution, redundancy needs
   - Typical: 5-7 shares for most applications
   - Maximum: 128 shares (implementation limit)

3. **Secret Size**
   - Maximum: 1024 bytes
   - For larger data: Use SSS to protect encryption key, encrypt data separately

### Integration Security

1. **Secure Transport**
   ```kotlin
   // Always encrypt shares in transit
   val transportShare = TransportSecurity.encrypt(
       share.toBase64(),
       recipientPublicKey
   )
   ```

2. **Access Control**
   ```kotlin
   @RequiresPermission("share.access")
   fun retrieveShare(shareId: Int, userId: String): SecretShare? {
       // Verify user has access to this share
       if (!accessControl.canAccess(userId, shareId)) {
           auditLog.unauthorizedAccess(userId, shareId)
           return null
       }
       
       return shareStore.get(shareId)
   }
   ```

3. **Audit Logging**
   ```kotlin
   class ShareAuditLog {
       fun logShareOperation(
           operation: String,
           userId: String,
           shareIndex: Int,
           success: Boolean
       ) {
           // Log metadata only, never share data
           val entry = AuditEntry(
               timestamp = Instant.now(),
               operation = operation,
               userId = userId,
               shareIndex = shareIndex,
               success = success,
               // No share values or secret data
           )
           secureLog.append(entry)
       }
   }
   ```

## Known Limitations

### Implementation Constraints

1. **Field Size**: Limited to GF(256)
   - Maximum 255 shares (practical limit: 128)
   - Each secret byte processed independently

2. **Secret Size**: Maximum 1024 bytes
   - For larger secrets, use hybrid approach
   - Split encryption key, not the data itself

3. **No Keyed Authentication (MAC / Signature)**: `SecretShare.dataHash` is an unkeyed SHA-256 integrity hash. It detects accidental corruption and naive modification, but an attacker with write access to a share could replace both its data and `dataHash` unless shares are additionally protected by a keyed MAC (e.g., HMAC-SHA-256), AEAD encryption, or digital signatures.

### Theoretical Limitations

1. **Perfect Threshold**: Exactly k shares needed
   - k-1 shares: No information
   - k shares: Complete reconstruction
   - No gradual information release

2. **Share Size**: Each share is same size as secret
   - Storage overhead: n × secret size
   - Network overhead for distribution

3. **Not Cryptographic VSS (Feldman/Pedersen)**: While `share.verifyIntegrity()` and `sss.validateShares(shares)` detect corruption and mismatched metadata before reconstruction, there is no zero-knowledge polynomial commitment proving that a freshly forged share (with a recomputed `dataHash`) lies on the dealer's original polynomial. Use authenticated storage/transport or a VSS scheme if you must defend against malicious dealers or active share forgery.

## Security Checklist

### Before Deployment

- [ ] Review threshold and total shares for your trust model
- [ ] Implement secure share distribution channels
- [ ] Set up access controls for share storage
- [ ] Configure audit logging (no sensitive data)
- [ ] Test share rotation procedures
- [ ] Verify secure random generation on target platform
- [ ] Review error handling doesn't leak information
- [ ] Implement transport encryption for shares

### Operational Security

- [ ] Regular share integrity verification
- [ ] Periodic share rotation (recommend 90 days)
- [ ] Monitor for anomalous share access patterns
- [ ] Maintain share inventory and access logs
- [ ] Test reconstruction procedures regularly
- [ ] Secure backup of share distribution records
- [ ] Incident response plan for compromised shares

### Code Security

- [ ] No hardcoded secrets or thresholds
- [ ] All user inputs validated
- [ ] Sensitive data cleared after use
- [ ] Error messages sanitized
- [ ] No sensitive data in logs
- [ ] Dependencies up to date
- [ ] Security tests passing

## Conclusion

The Shamir Secret Sharing implementation provides strong cryptographic security when used correctly. The key to security is proper operational procedures:

1. Choose appropriate threshold based on trust model
2. Distribute shares through independent secure channels
3. Implement proper access controls and monitoring
4. Regularly verify and rotate shares
5. Follow secure coding practices

By following this security guide and implementing the recommended controls, you can achieve a high level of security for your sensitive data protection needs.