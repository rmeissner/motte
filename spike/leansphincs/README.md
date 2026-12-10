# Spike: leanSPHINCS in Kotlin and Rust

Can motte replace the SPHINCs- crates (now frozen) with leanSPHINCS from
[ethereum/lean-sphincs](https://github.com/ethereum/lean-sphincs), ported 1:1 from its Python reference signer
`evm/sphincs.py`, and should the port be Rust (UniFFI, as today) or plain Kotlin?

Spike code: it is not wired into the library and not reviewed for production use.

## What is here

| Path | What |
|---|---|
| `spike/leansphincs/gen_vectors.py` | Writes `vectors.txt` with the Python reference signer (2 seeds, profile STANDARD). |
| `spike/leansphincs/vectors.txt` | The vectors, from `ethereum/lean-sphincs@1758c48e`. |
| `shared/src/jvmTest/kotlin/motte/crypto/spike/` | Kotlin port (`LeanSphincsSpike`), Keccak-256/SHAKE256 in plain Kotlin (`KotlinKeccak`) or BouncyCastle, tests and benchmark. |
| `spike/leansphincs/rust/` | Rust port (hashes from the `sha3` crate), test and benchmark. Not part of the `rust/` workspace. |
| `.github/workflows/leansphincs-spike.yml` | Regenerates the vectors in Python, runs both ports against them and benchmarks; results in the job summaries. |

## Correctness

Both ports reproduce the Python public keys and signatures byte for byte (Kotlin with both hash backends), verify
them, and reject a changed message, a changed signature byte and a short signature. The plain-Kotlin Keccak matches
known answers and BouncyCastle on 309 random inputs (up to 4,096 bytes in, up to 700 bytes out).

## Results (dev container, 4 cores, single-threaded)

The workflow's job summaries have the numbers from a GitHub runner, plus the AUTOMATED profile key generation.

| Implementation | keygen STANDARD | sign | verify |
|---|---|---|---|
| Rust, `sha3` crate | 179 ms | 26 ms | 0.26 ms |
| Kotlin (JVM), BouncyCastle | 286 ms | 44 ms | 0.45 ms |
| Kotlin (JVM), plain-Kotlin Keccak | 491 ms | 74 ms | 0.73 ms |
| Python reference | ~114 s | ~16 s | |

For comparison, today's SPHINCs- `leansphincs-keccak` (a different scheme, stateless signing includes key
generation): keygen + sign 208 ms (Light, b=13) and 23.4 s (Standard, b=20) in Rust; 223 ms (Light) through UniFFI.

Notes:

- leanSPHINCS signing needs the kept top-tree levels from key generation (2^10 leaves, about 37 KB with STANDARD).
  Either keep them with the key, or regenerate per signature: keygen + sign.
- AUTOMATED (b=18) key generation is 256 times the work of STANDARD (see the workflow summary); it needs a cache.
- Not measured: Android (ART) and Kotlin/Native on iOS.
