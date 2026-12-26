# Caviar Blue Tools

A comprehensive Kotlin library providing enterprise-grade cryptographic and data protection tools, including Reed-Solomon Erasure Coding and Shamir Secret Sharing implementations.

## Features

### Reed-Solomon Erasure Coding (RSEC)
High-performance erasure coding library with systematic matrix-based implementation:
- **Guaranteed reconstruction**: Recovers data from ANY k valid shards out of n total
- **MDS algorithm**: Cauchy generator matrix in GF(256) — every k-of-n subset is recoverable
- **Configurable redundancy**: Support for up to 256 total shards (data + parity)
- **High throughput**: ~550–650 MB/s encode, ~450–1,650 MB/s decode (table-based region multiply, intact-shard fast copy, L1/L2 striping)
- **Streaming support**: Memory-efficient processing of large files with Kotlin coroutines
- **Complete reliability**: No shard combination limitations

### Shamir Secret Sharing (SSS)
Cryptographically secure secret splitting and reconstruction:
- **Threshold sharing**: Split secrets into n shares, requiring k shares to reconstruct
- **Tamper detection**: SHA-256 integrity checking on all shares
- **Attack resistance**: Protection against 9+ known attack vectors
- **Secure memory handling**: Multi-pass clearing of sensitive data
- **Flexible size support**: Secrets up to 1024 bytes, up to 128 shares

## Installation

Add to your Gradle dependencies:

```kotlin
dependencies {
    implementation("cb.core:caviar-blue-tools:1.1.5")
}
```

## Quick Start

### Reed-Solomon Erasure Coding

```kotlin
import cb.core.tools.erasure.*
import cb.core.tools.erasure.models.EncodingConfig

// Configure encoding (8 data shards + 6 parity shards)
val config = EncodingConfig(
    dataShards = 8, 
    parityShards = 6
)
val encoder = ReedSolomonEncoder()
val decoder = ReedSolomonDecoder()

// Encode data
val data = "Your important data".toByteArray()
val shards = encoder.encode(data, config)

// Lose some shards (up to 6 can be lost)
// Any combination of 8 shards will work - guaranteed!
val availableShards = shards.filterIndexed { i, _ -> i != 0 && i != 3 && i != 6 }

// Reconstruct original data from ANY 8 shards
when (val result = decoder.decode(availableShards)) {
    is ReconstructionResult.Success -> {
        val reconstructedData = result.data
        println("Successfully reconstructed!")
    }
    is ReconstructionResult.Failure -> {
        println("Failed: ${result.error}")
    }
}
```

### Shamir Secret Sharing

```kotlin
import cb.core.tools.sss.ShamirSecretSharing
import cb.core.tools.sss.models.SSSConfig

// Create SSS instance
val sss = ShamirSecretSharing()

// Configure sharing (3-of-5 threshold)
val config = SSSConfig(threshold = 3, totalShares = 5)

// Split secret
val secret = "confidential-api-key-12345"
val splitResult = sss.split(secret, config).getOrThrow()

// Distribute shares to different parties...
// Later: collect any 3 shares to reconstruct
val collectedShares = splitResult.shares.take(3)
val reconstructed = sss.reconstructString(collectedShares, splitResult.metadata).getOrThrow()
```

## Advanced Features

### Space-Efficient and Streaming Erasure Coding

```kotlin
val config = EncodingConfig(
    dataShards = 10,
    parityShards = 6
)

// Space-efficient encoder: dynamic shard sizing to minimize padding overhead
val spaceEfficientEncoder = SpaceEfficientReedSolomonEncoder()
val shards = spaceEfficientEncoder.encode(largeData, config)

// Stream large files
val streamEncoder = StreamingEncoder()
val chunkFlow = streamEncoder.encodeChunked(inputStream, chunkSize = config.dataShards * config.shardSize, config = config)
```

### Secure Secret Sharing with Validation

```kotlin
// Split and validate shares before reconstruction
val splitResult = sss.split(secret = sensitiveData, config = config).getOrThrow()
val shares = splitResult.shares

shares.forEach { share ->
    println("Share ${share.index}: ${share.toBase64()}")
    // Each share contains a canonical SHA-256 integrity hash for tamper detection
}

val validation = sss.validateShares(shares.take(config.threshold), splitResult.metadata)
```

## Performance

### Reed-Solomon Benchmarks (measured on JDK 25, 1 MB–4 MB payloads)
- **Encoding**: ~550–650 MB/s depending on configuration
- **Decoding**: ~450–1,650 MB/s depending on configuration and erasure count (~815 MB/s at max erasures for 10+6)
- **Reliability**: 100% reconstruction guarantee from ANY k shards (Cauchy/MDS)

### Shamir Secret Sharing (measured on JDK 25, 3-of-5)
- **Splitting**: ~81 μs for 1 KB secret (~23 μs for 100 B)
- **Reconstruction**: ~9 μs for 1 KB secret (~107 MB/s)
- **Validation overhead**: Included in the measured reconstruction latency above

## Security Features

- **Cryptographically secure randomness** for all operations
- **Tamper detection** with SHA-256 integrity checking
- **Memory security** with multi-pass clearing
- **Side-channel resistance** in critical operations
- **Comprehensive validation** at every layer

## Testing

```bash
# Run fast tests (<30 seconds)
gradle test

# Run performance benchmarks and stress tests
gradle slowTests

# Run all tests
gradle test slowTests
```

## Documentation

- [Documentation Index](docs/README.md)
- [Reed-Solomon Usage Guide](docs/erasure-coding-usage.md)
- [Reed-Solomon API Reference](docs/erasure-coding-api.md)
- [Reed-Solomon Space Efficiency Guide](docs/erasure-coding-space-efficiency.md)
- [Shamir Secret Sharing Usage Guide](docs/sss_usage_guide.md)
- [SSS Security Guide](docs/sss_security_guide.md)
- [SSS Integration Examples](docs/sss_integration_examples.md)
- [Test Suite & Performance Guide](docs/test-performance.md)

## Requirements

- Kotlin 2.4+
- JDK 25 (the build uses a `jvmToolchain(25)`)
- Gradle 9+

## License

Copyright © 2025 John Engelman

Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.

## Contributing

Please read our contributing guidelines before submitting pull requests.

## Support

For issues and feature requests, please use the GitHub issue tracker.