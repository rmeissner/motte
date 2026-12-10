# Plan: Port leanSPHINCS to Kotlin

Component: `shared` (Kotlin Multiplatform module), `rust/` (removed), CI workflows.

---

## Overview

Replace the current leanSphincs integration (the SPHINCs- crates from `nconsigny/SPHINCS-`, built with cargo and called
through UniFFI/JNA, cross-compiled with the Android NDK) with leanSPHINCS from
[ethereum/lean-sphincs](https://github.com/ethereum/lean-sphincs), ported 1:1 to plain Kotlin in `commonMain`. The
SPHINCs- repository is frozen; development continues in ethereum/lean-sphincs, which ships one parameter set, a Python
reference signer (`evm/sphincs.py`), an EVM verifier and a Lean 4 specification (`formal/Scheme/Spec.lean`, normative).

The spike in rmeissner/motte#23 ported `sphincs.py` to Kotlin and Rust, reproduced the Python public keys and
signatures byte for byte and measured (GitHub runner, single-threaded, STANDARD profile): Kotlin on the JVM 433 ms key
generation and 70 ms signing with BouncyCastle hashes, 680 ms and 111 ms with a plain-Kotlin Keccak; Rust 252 ms and
37 ms. Plain Kotlin is fast enough, and it removes the Rust toolchain, the NDK, JNA and UniFFI from the build and makes
leanSPHINCS available on iOS.

Steps (one PR each):

1. Keccak-256 and SHAKE256 in plain Kotlin (`commonMain`), also implementing the missing iOS `keccak()`.
2. leanSPHINCS reference vectors from the Python signer, with their generator script.
3. The leanSPHINCS scheme in `commonMain`, tested against the vectors. The spike PR is closed after this phase.
4. The new `LeanSphincsKeyEngine` API on top of the scheme, replacing the variant/tier API.
5. Remove the Rust crate, UniFFI, JNA and the NDK build.
6. Remove this epic file.

Phases 1 and 2 are independent and can be done in parallel.

---

## Architecture Decision

- **Scheme:** leanSPHINCS as specified by ethereum/lean-sphincs at a pinned commit (`1758c48e152ca22317b8e680242301505db44a19`
  at the time of the spike): `N = 18`, layers `5, 5, 18`, FORS `k = 16, a = 10`, WOTS+C `v = 36, w = 16, T = 340`.
  Public key 36 bytes (`P || root`), secret seed 32 bytes, message 36 bytes, signature 5,646 bytes.
- **Profile:** STANDARD only (`b = 10`: the signer keeps the first 2^10 leaves of the top tree), 340,000 signatures
  per key. AUTOMATED (`b = 18`, 32.6 million signatures) needs about 256 times the key generation work (64 s in Rust,
  111 s in Kotlin on the runner) and a key cache; it is left out.
- **Stateless signing:** the private key is the 32-byte seed only. Each signature regenerates the kept top-tree levels
  (key generation, about 0.5 s on the JVM) instead of storing them (about 37 KB) next to the key. This keeps the
  existing `KeyPair` and secure storage model unchanged.
- **Code location:** the scheme and the engine move to `commonMain` (package `dev.rimeissner.motte.keys`, the scheme
  `internal`). Only the hashes are platform specific.
- **Hashes:** `commonMain` gets a plain-Kotlin Keccak-f[1600] with the Keccak-256 (Ethereum, `0x01` padding) and
  SHAKE256 sponges. leanSPHINCS calls them through `internal expect` functions: BouncyCastle (`KeccakDigest`,
  `SHAKEDigest`) on JVM and Android, the plain-Kotlin Keccak on iOS. BouncyCastle is already a dependency, vetted and
  about 1.6 times faster on the JVM; the plain-Kotlin Keccak is checked against it in `jvmTest`.
- **Key derivation:** `LeanSphincsKeyDerivation` keeps the HMAC-SHA512 construction with a new domain
  (`motte-leansphincs-v2`) and context `"<path>"`, since variants and tiers no longer exist and no leanSphincs keys are
  in use yet.
- **Removed:** `rust/` (crate, workspace, toolchain file), the cargo/UniFFI/NDK Gradle tasks, JNA, `consumer-rules.pro`,
  the NDK version, the Rust steps in CI. The `jvmCommon` source set stays (BouncyCastle-based code shared by JVM and
  Android); the Android device test stays and runs leanSPHINCS on a device.

### Alternatives Considered

- **Rust port through the existing UniFFI pipeline:** about 1.7 times faster than Kotlin with BouncyCastle, but keeps
  cargo, the NDK, JNA and UniFFI in the build (CI took about 12 minutes without a cache), and still no iOS support.
- **Keep the SPHINCs- crates:** the repository is frozen and its schemes are not the ones the ethereum/lean-sphincs
  verifier checks.
- **Plain-Kotlin Keccak on every platform:** one code path for the hashes, but 1.6 times slower on the JVM and Android
  than BouncyCastle. Can be switched later behind the same `expect` functions.
- **Store the kept tree with the key:** signing in about 70 ms instead of about 0.5 s, but needs a new key storage
  format (about 37 KB per key) and integrity protection for it.
- **AUTOMATED profile:** more signatures per key, but minutes of key generation on a phone; a follow-up if needed.

---

## Tech Specs

### Public API (`dev.rimeissner.motte.keys`, `commonMain`)

```kotlin
class LeanSphincsSignature(val bytes: ByteArray) : Signature // 5,646 bytes

class LeanSphincsKeyEngine : KeyEngine<LeanSphincsSignature> {
    override fun sign(keyPair: KeyPair, messageHash: ByteArray): LeanSphincsSignature // message: exactly 36 bytes
    fun verify(publicKey: ByteArray, messageHash: ByteArray, signature: LeanSphincsSignature): Boolean
}

class LeanSphincsKeyPairFactory : KeyPairFactory          // private key: 32-byte seed -> 36-byte public key
class LeanSphincsKeyDerivation(...) : KeyDerivation       // HMAC-SHA512("motte-leansphincs-v2", seed || path)[0, 32)
```

`LeanSphincsVariant` and `LeanSphincsTier` are removed (breaking change; no leanSphincs keys exist yet).

### Internal

- `encoding/Keccak.kt` (`commonMain`): `object Keccak { fun keccak256(data): ByteArray; fun shake256(data, length): ByteArray }`.
  iOS `actual fun ByteArray.keccak()` uses it (today a `TODO`).
- `keys/leansphincs/LeanSphincsHashes.kt`: `internal expect fun leanKeccak256(data: ByteArray): ByteArray` and
  `internal expect fun leanShake256(data: ByteArray, length: Int): ByteArray`; `actual`s in `jvmCommonMain` (BouncyCastle)
  and `iosMain` (`Keccak`).
- `keys/leansphincs/LeanSphincsScheme.kt` (`internal`): `keygen(seed)`, `sign(seed, message)`, `verify(pk, message, sig)`,
  following `sphincs.py` definition by definition, constants and names as in the reference.

### Test cases

- Keccak: known answers (empty input, `"abc"`, SHAKE256 of the empty input), and equality with BouncyCastle for inputs
  of 0 to 300 bytes, around the 136-byte rate boundaries and up to 4,096 bytes, with SHAKE256 outputs up to 700 bytes.
- Scheme: public keys and signatures equal the Python vectors byte for byte; the vectors verify; a changed message, a
  changed signature byte, a short signature and wrong lengths are rejected.
- Engine: sign/verify round trip, derivation is deterministic and path dependent, `fromPrivateKey` matches `derive`,
  wrong message length and missing private key throw, `verify` returns `false` for another key's signature.
- Android device test: derive, sign and verify on a device, logging the signing time.

### Vectors

`scripts/leansphincs/gen_vectors.py <path to evm/sphincs.py> <commit> <output>` runs the Python reference signer
(about 2 minutes per vector) and writes `shared/src/jvmTest/resources/leansphincs/vectors.txt`: one block of
`key=value` hex lines per vector (seed, profile, message, public key, signature), with the lean-sphincs commit in the
header.

---

## Implementation Phases

### Phase 1 — Keccak-256 and SHAKE256 in plain Kotlin

- **Depends on:** nothing (parallel with Phase 2).
- New `shared/src/commonMain/kotlin/dev/rimeissner/motte/encoding/Keccak.kt` (Keccak-f[1600], sponge, Keccak-256,
  SHAKE256; ported from the spike's `KotlinKeccak`).
- `shared/src/iosMain/.../encoding/Hashing.ios.kt`: implement `keccak()` with `Keccak.keccak256`.
- New `shared/src/jvmTest/kotlin/motte/crypto/encoding/KeccakTest.kt` (known answers, BouncyCastle cross-check).
- (~220 lines)

### Phase 2 — leanSPHINCS reference vectors

- **Depends on:** nothing (parallel with Phase 1).
- New `scripts/leansphincs/gen_vectors.py` (from the spike) and `scripts/leansphincs/README.md` (how to regenerate, the
  pinned lean-sphincs commit).
- New `shared/src/jvmTest/resources/leansphincs/vectors.txt` (2 vectors, STANDARD profile).
- (~80 lines plus the vector file)

### Phase 3 — leanSPHINCS scheme

- **Depends on:** Phases 1 and 2.
- New `shared/src/commonMain/kotlin/dev/rimeissner/motte/keys/leansphincs/LeanSphincsScheme.kt` and
  `LeanSphincsHashes.kt`; `actual`s in `jvmCommonMain` and `iosMain`.
- New `shared/src/jvmTest/kotlin/motte/crypto/keys/LeanSphincsSchemeTest.kt` (vectors, rejection cases).
- About 400 lines, above the usual size: it is one algorithm that mirrors `sphincs.py` 1:1 and is reviewed side by side
  with it; splitting it would leave parts without vector tests.
- After the merge, close the spike PR rmeissner/motte#23 (its code is superseded).

### Phase 4 — New leanSPHINCS key engine API

- **Depends on:** Phase 3.
- `shared/src/commonMain/.../keys/LeanSphincs.kt`: the API above (engine, factory, derivation move from
  `jvmCommonMain` to `commonMain`); delete `shared/src/jvmCommonMain/.../keys/LeanSphincsImpl.kt`.
- Rewrite `shared/src/jvmTest/.../LeanSphincsKeyEngineTest.kt`; delete `LeanSphincsBindingsTest.kt`; update
  `shared/src/androidDeviceTest/.../LeanSphincsAndroidTest.kt` and `AppSignerManagerTest` (uses the variant API).
- `README.md`: the leanSPHINCS section (scheme, profile, cost, 36-byte messages, signature limit).
- The Rust build still runs but is unused after this phase.
- (~250 lines, half of them deletions)

### Phase 5 — Remove the Rust build

- **Depends on:** Phase 4.
- Delete `rust/`, `shared/consumer-rules.pro`; remove the cargo, UniFFI and NDK tasks, the JNA dependencies and the
  generated source/resource dirs from `shared/build.gradle.kts`; remove `jna` and `ndk` from `gradle/libs.versions.toml`;
  `.gitignore`.
- `.github/workflows/ci.yml`: remove the NDK install, the Rust lint/test step and `Swatinem/rust-cache`;
  `android-emulator.yml`: remove the NDK install. Regenerate `actions.lock` and list the removed action in the PR.
- `AGENTS.md` and `README.md`: remove `rust/`, the NDK and the Rust commands.
- (mostly deletions, ~300 lines removed)

### Phase 6 — Remove the epic file

- **Depends on:** Phase 5.
- Delete `epics/2026_12_10_port_leansphincs_to_kotlin.md` after checking that every phase was implemented.

---

## Open Questions and Assumptions

- **36-byte messages:** leanSPHINCS signs 36-byte messages; ethereum/lean-sphincs does not define how a 32-byte hash
  maps to them (the EVM verifier takes them as two words, `m0` and `m1`). Assumed: the engine accepts exactly 36 bytes
  and the caller defines the layout; no padding is invented in motte. To be decided when leanSPHINCS is wired into a
  signing flow (e.g. a Safe module).
- **Upstream changes:** lean-sphincs is under audit and "may change for security reasons". The port pins a commit
  through its vectors; an upstream change means new vectors and an update of the port.
- **Normative source:** the port follows `sphincs.py`, which follows `formal/Scheme/Spec.lean` definition by
  definition; reviewers should compare against both.
- **iOS:** the scheme and the plain-Kotlin Keccak compile for iOS, but iOS tests only run on macOS, which CI does not
  cover; correctness on iOS relies on the shared `commonMain` code tested on the JVM. Kotlin/Native performance is not
  measured.
- **Android performance:** not measured yet; the device test logs the signing time (expected to be slower than the
  JVM on the runner).
- **Breaking change:** removes `LeanSphincsVariant`, `LeanSphincsTier` and the 32-byte message API added by the
  previous leanSphincs epic; no keys exist yet. Bumping the library version is left to the maintainer.
- **Security:** neither lean-sphincs nor motte is audited. The port is not constant-time beyond what the hashes are
  (Keccak has no secret-dependent branches or table lookups); WOTS+C counter grinding and the randomizer search depend
  only on public values.
