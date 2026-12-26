# Caviar Blue Tools Documentation

Live API references, usage guides, and security documentation for `cb.core.tools`:

## Reed-Solomon Erasure Coding (`cb.core.tools.erasure`)
- [API Reference](erasure-coding-api.md) — Public classes, models, streaming APIs, `RSMatrix`, `MatrixUtils`, and `GaloisField`.
- [Usage Guide](erasure-coding-usage.md) — Encoding, multi-chunk decoding, streaming with coroutines, diagnostics, and examples.
- [Space Efficiency Guide](erasure-coding-space-efficiency.md) — Minimizing padding overhead for small payloads with `SpaceEfficientReedSolomonEncoder`.

## Shamir Secret Sharing (`cb.core.tools.sss`)
- [Usage Guide](sss_usage_guide.md) — Splitting, reconstructing, validating, and serializing shares.
- [Security Guide](sss_security_guide.md) — Threat model, v3 random-salt commitments, canonical integrity hashing, and operational best practices.
- [Integration Examples](sss_integration_examples.md) — Architectural integration sketches for databases, cloud storage, KMS/Vault, gRPC/REST, HSMs, and disaster recovery.

## Development & Testing
- [Test Suite & Performance Guide](test-performance.md) — Fast vs. slow test organization and benchmark commands.

> Historical implementation plans and phase summaries are archived under [`plans/`](plans/).
