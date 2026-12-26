# Test Suite & Performance Guide

## Test Organization

The test suite uses JUnit 6 (`@Tag("slow")`) to split quick verification from heavy benchmarks and stress tests:

### Fast Tests (Default — ~3–5 seconds)
Run with: `gradle test`

Runs in parallel across forked JVMs (`maxParallelForks = availableProcessors / 2`) and covers all core unit, integration, MDS, corruption, concurrency, and security tests (**337 tests**):

- **Erasure Coding (`cb.core.tools.erasure`)**:
  - `GaloisFieldTest`, `MatrixUtilsTest`, `RSMatrixMdsTest` (exhaustive any-$k$-of-$n$ invertibility & round-trip verification)
  - `ReedSolomonEncoderTest`, `ReedSolomonDecoderTest`, `SpaceEfficientReedSolomonEncoderTest`, `EncodingConfigTest`
  - `StreamingEncoderTest`, `StreamingDecoderTest`
  - `FastIntegrationTest`, `Phase1ValidationTest`, `Phase3IntegrationTest`, `RegressionTest`, `ShardCombinationTest`, `SystematicRSTest`, `SimplePerformanceTest`
- **Shamir Secret Sharing (`cb.core.tools.sss`)**:
  - `ShamirSecretSharingTest`, `SecretSplitterTest`, `SecretReconstructorTest`
  - `PolynomialGeneratorTest`, `SecureRandomGeneratorTest`, `ConfigValidatorTest`
  - `SSSConfigTest`, `SecretShareTest`, `ShareMetadataTest`, `SSSResultTest`
  - `EdgeCaseSecretTest`, `ExtremeConfigurationTest`, `ErrorRecoveryTest`, `IntegrationEdgeCaseTest`
  - `ShareCorruptionTest`, `SaltCommitmentTest`, `ConcurrencyTest`, `CryptographicPropertyTest`
  - `SecurityValidationTest`, `AttackSimulationTest`

### Slow Tests (`@Tag("slow")` — ~3–6 seconds)
Run with: `gradle slowTests`

Covers throughput benchmarks, large payloads, and high-iteration stress tests (**43 tests**):

- **Erasure Coding**: `MathBenchmark`, `PerformanceBenchmark`, `TwentyShardPerformanceTest`, `ExtensiveDataSizeTest`, `IntegrationTest`, `RequestedIntegrationTest`, plus `@Tag("slow")` methods in `ShardCombinationTest` and `SystematicRSTest`.
- **Shamir Secret Sharing**: `PerformanceBaselineTest`, `StressTest`, plus `@Tag("slow")` methods in `SecurityValidationTest` and `AttackSimulationTest`.

## Running Tests

```bash
# Fast tests only (default)
gradle test

# Slow benchmarks and stress tests only
gradle slowTests

# Full test suite
gradle test slowTests

# Specific test class
gradle test --tests "*RSMatrixMdsTest*"

# View benchmark stdout
gradle slowTests --rerun-tasks --tests "*PerformanceBenchmark*" --info
```

## Build Performance Settings

[gradle.properties](../gradle.properties) enables Gradle build cache, configuration cache, parallel execution, and a 2 GB JVM heap (`-Xmx2g`), keeping incremental `gradle test` runs to a few seconds.
