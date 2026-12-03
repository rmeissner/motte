# Plan: leanSphincs Key Engine

Component: `shared` (Kotlin MPP library, `jvm` target) and a new Rust crate `rust/motte-leansphincs`.

PR strategy: merge each

---

## Overview

Motte's key handling (`KeyEngine`, `KeyPair`, `Signature`, `AppSignerManager`) is built around secp256k1 ECDSA. This epic adds the post-quantum, hash-based signature scheme **leanSphincs** as a second key engine, with the variant (leanSphincs, leanSphincs-s, leanSphincs-f) selectable by the integrator.

The signing logic is not re-implemented: it comes from the Rust signers in [nconsigny/SPHINCS-](https://github.com/nconsigny/SPHINCS-) (`signers/leansphincs-keccak`, `signers/leansphincs-s-keccak`, `signers/leansphincs-f-keccak`), wrapped in a small Rust crate and exposed to the JVM with [UniFFI](https://mozilla.github.io/uniffi-rs/latest/).

Steps (one PR each):

1. Generalize the Kotlin key abstractions (`Signature`, `KeyEngine`, key derivation in `AppSignerManager`) so that a non-ECDSA engine fits. Pure refactor, ECDSA behaviour unchanged.
2. Add the Rust crate `rust/motte-leansphincs`: a UniFFI wrapper over the three leanSphincs crates with Rust tests. *(parallel to 1)*
3. Build the Rust crate from Gradle, generate the Kotlin bindings and bundle the native library into the `jvm` target. *(after 2, parallel to 1)*
4. Implement `LeanSphincsKeyEngine`, `LeanSphincsKeyPairFactory` and `LeanSphincsKeyDerivation` on top of the bindings, with tests and README docs. *(after 1 and 3)*
5. Remove this epic file.

---

## Architecture Decision

**Rust core, consumed as pinned git dependencies.** The three leanSphincs crates are standalone crates (own `[workspace]`, only dependency `tiny-keccak`) that differ only in their constants and digest layout. A new crate `rust/motte-leansphincs` depends on them as `git` dependencies pinned to one upstream commit (`rev = "61b63f1aa07c630747db080f65fc5f9e23141d2d"`), and `Cargo.lock` is committed. Nothing is vendored, so the PR only contains the wrapper, and an upgrade is a one-line `rev` change. A spike confirmed that the three crates build side by side (crate names `leansphincs_keccak`, `leansphincs_s_keccak`, `leansphincs_f_keccak`) and that a Light-tier keygen + sign + verify takes ~0.3 s in release mode.

**UniFFI (proc-macro mode, no UDL) for the JVM binding.** The wrapper crate is a `cdylib` with `#[uniffi::export]` functions; its `uniffi-bindgen` binary generates the Kotlin bindings from the built library (`generate --library`). The generated Kotlin uses JNA to load the native library from the classpath. The bindings are generated at build time into `shared/build/generated/` and not committed.

**Variant and tier are engine configuration, not key data.** `KeyPair` stays `(publicKey, privateKey)`: for leanSphincs the private key is the 32-byte master secret and the public key the 32-byte `root ‖ P`. Which variant and which tier (height `b` of the kept subtree) a key belongs to is fixed when the engine/derivation is constructed: `LeanSphincsKeyEngine(variant, tier)`. Switching variants means using another engine instance. Because the public key depends on variant and tier, **one master secret must only ever be used with one variant and one tier**; the key derivation domain-separates both (see Tech Specs) so the same mnemonic can serve all of them safely.

**Stateless signing.** Each `sign` call regenerates the kept subtree from the master secret (`key_gen(seed, b)` then `sign`). This keeps the engine free of persisted state. The Light tier (`b = 13`) costs ~0.06–0.3 s per signature; Standard (`b = 20`) ~8 s. The Full tier needs the upstream node-cache key file and is out of scope (see Open Questions).

**Generalized Kotlin abstractions.** `Signature` becomes an interface implemented by `EcdsaSignature` (the former `Signature` class) and later `LeanSphincsSignature`; `KeyEngine` becomes generic in its signature type, so ECDSA callers keep typed access to `r`, `s`, `v`. `AppSignerManager` no longer depends on `HDNodeFactory` directly but on a `KeyDerivation` (`seed + path -> KeyPair`): BIP-32 for ECDSA, an HMAC-based derivation for leanSphincs.

### Alternatives Considered

- **Vendoring the Rust sources** (~3.4 K lines per variant): reviewable only as a bulk copy and drifts from upstream. Rejected in favour of pinned git dependencies.
- **One generic crate parameterized over the variant constants:** would require rewriting upstream code; the variants also differ in digest layout, not only in constants. Rejected; the wrapper dispatches over the three crates with a small macro.
- **Hand-written JNI (`jni` crate) instead of UniFFI:** more boilerplate and unsafe glue to review; UniFFI was requested and also opens a path to Swift bindings for iOS.
- **Committing the generated Kotlin bindings:** ~1.2 K generated lines per change and a drift risk between the `.kt` file and the native library. Rejected; they are generated at build time.
- **Porting leanSphincs to Kotlin:** a second, unaudited implementation of a research scheme. Rejected.
- **leanSphincs-layered:** only has a Python reference signer upstream; out of scope.

---

## Tech Specs

### Rust crate `rust/motte-leansphincs`

- `rust/Cargo.toml`: workspace with the single member `motte-leansphincs`; `rust/Cargo.lock` committed; `rust/target` ignored.
- `rust/motte-leansphincs/Cargo.toml`: `crate-type = ["cdylib", "lib"]`, edition 2024, dependencies `uniffi = { version = "0.33", features = ["cli"] }`, `thiserror`, and the three leanSphincs crates as git dependencies pinned to `rev = "61b63f1aa07c630747db080f65fc5f9e23141d2d"`. Binary `uniffi-bindgen` (`fn main() { uniffi::uniffi_bindgen_main() }`).
- `rust/motte-leansphincs/uniffi.toml`: `[bindings.kotlin] package_name = "dev.rimeissner.motte.leansphincs.ffi"`, `cdylib_name = "motte_leansphincs"`.
- Exported API (`src/lib.rs`, `uniffi::setup_scaffolding!()`):

  ```rust
  #[derive(uniffi::Enum)] pub enum LeanSphincsVariant { LeanSphincs, LeanSphincsS, LeanSphincsF }
  #[derive(uniffi::Enum)] pub enum LeanSphincsTier { Light, Standard } // b = 13, b = 20

  #[derive(Debug, thiserror::Error, uniffi::Error)]
  pub enum LeanSphincsError { InvalidMasterSecret, InvalidMessage, InvalidPublicKey, InvalidSignature }

  #[uniffi::export] fn public_key(variant, tier, master_secret: Vec<u8>) -> Result<Vec<u8>, LeanSphincsError>   // 32 bytes
  #[uniffi::export] fn sign(variant, tier, master_secret: Vec<u8>, message: Vec<u8>) -> Result<Vec<u8>, LeanSphincsError>
  #[uniffi::export] fn verify(variant, public_key: Vec<u8>, message: Vec<u8>, signature: Vec<u8>) -> Result<bool, LeanSphincsError>
  #[uniffi::export] fn signature_size(variant) -> u32 // 5684 / 4164 / 4660
  ```

  `master_secret`, `message` and `public_key` must be exactly 32 bytes, otherwise the matching error. `verify` returns `false` for a well-formed but invalid signature and `InvalidSignature` for a signature of the wrong length. Tier and verification do not interact: a signature verifies against the public key of the tier that produced it.
- Rust tests: sign/verify round trip per variant (Light tier); signature sizes; public key deterministic and different across variants and tiers; signature of one variant rejected by the others; tampered signature and wrong message rejected; length errors; one pinned regression vector per variant (public key and SHA-256 of the signature for a fixed seed and message) so an upstream `rev` bump that changes outputs is noticed. Standard-tier tests are `#[ignore]` (slow).

### Gradle integration (`shared/build.gradle.kts`)

- Tasks (configuration-cache compatible, `org.gradle.configuration-cache=true` is set):
  - `cargoBuildLeanSphincs`: `cargo build --release --manifest-path ../rust/Cargo.toml -p motte-leansphincs`, inputs `rust/**` (without `target`), output the host `cdylib`.
  - `generateLeanSphincsBindings`: runs `uniffi-bindgen generate --library <cdylib> --language kotlin --no-format --out-dir build/generated/uniffi/kotlin`.
  - `copyLeanSphincsNativeLib`: copies the `cdylib` to `build/generated/uniffi/resources/<jna-resource-prefix>/` (e.g. `linux-x86-64`, `darwin-aarch64`), the path JNA loads from.
- `jvmMain` gets the generated Kotlin and resources as source dirs; JVM compile depends on the bindings task and resource processing on the copy task.
- Dependency `net.java.dev.jna:jna` (latest 5.x) in `libs.versions.toml` and `jvmMain`.
- README: Rust toolchain (≥ 1.85, edition 2024) is required to build `shared`.

### Kotlin API

`commonMain` (`dev.rimeissner.motte.keys`):

```kotlin
interface Signature { fun toByteArray(): ByteArray }
class EcdsaSignature(val r: ByteArray, val s: ByteArray, val v: Int) : Signature  // r(32) ‖ s(32) ‖ v(1)
interface KeyEngine<out S : Signature> { fun sign(keyPair: KeyPair, messageHash: ByteArray): S }
interface KeyDerivation { fun derive(seed: ByteArray, path: String): KeyPair }
class Bip32KeyDerivation(private val nodeFactory: HDNodeFactory) : KeyDerivation

enum class LeanSphincsVariant(val id: String, val signatureSize: Int) {
    LEAN_SPHINCS("leanSphincs", 5684), LEAN_SPHINCS_S("leanSphincs-s", 4164), LEAN_SPHINCS_F("leanSphincs-f", 4660)
}
enum class LeanSphincsTier(val id: String) { LIGHT("light"), STANDARD("standard") }
class LeanSphincsSignature(val variant: LeanSphincsVariant, val bytes: ByteArray) : Signature
```

`jvmMain` (`dev.rimeissner.motte.keys`):

```kotlin
class LeanSphincsKeyEngine(val variant: LeanSphincsVariant, val tier: LeanSphincsTier = LeanSphincsTier.LIGHT) : KeyEngine<LeanSphincsSignature> {
    override fun sign(keyPair: KeyPair, messageHash: ByteArray): LeanSphincsSignature
    fun verify(publicKey: ByteArray, messageHash: ByteArray, signature: LeanSphincsSignature): Boolean
}
class LeanSphincsKeyPairFactory(variant, tier) : KeyPairFactory           // master secret -> KeyPair
class LeanSphincsKeyDerivation(variant, tier, keyPairFactory = LeanSphincsKeyPairFactory(variant, tier)) : KeyDerivation
```

- `AppSignerManager<S : Signature>(generalStorage, secureStorage, keyEngine: KeyEngine<S>, keyDerivation: KeyDerivation, mnemonicsFactory, random, appSignerId)`; `sign` returns `S`. The mnemonic, storage and authorization flow are unchanged.
- **leanSphincs key derivation:** `masterSecret = HMAC-SHA512(key = "motte-leansphincs-v1", data = seed ‖ UTF-8("<variant.id>/<tier.id>/<path>"))[0, 32)`, with `seed` the BIP-39 seed of the mnemonic. Variant, tier and path are bound into every master secret, so one mnemonic never yields the same master secret for two variants or tiers.
- `sign` requires a 32-byte `messageHash` and a private key, like `BouncyKeyEngine`; a signature of another variant passed to `verify` returns `false`.
- Kotlin tests (`jvmTest`): sign/verify per variant; switching variants gives different public keys and non-interchangeable signatures; derivation is deterministic and separated by variant, tier and path; `AppSignerManager` end to end with a leanSphincs engine; input validation. Only the Light tier runs in the default test suite.

---

## Implementation Phases

### Phase 1 — Generalize key abstractions (refactor)

- **Depends on:** –. **Can run in parallel** with Phases 2 and 3.
- `shared/src/commonMain/.../keys/KeyTypes.kt`: `Signature` interface, `EcdsaSignature`, generic `KeyEngine<out S>`, `KeyDerivation`.
- New `shared/src/commonMain/.../keys/Bip32KeyDerivation.kt`.
- `shared/src/jvmMain/.../keys/BouncyCastleImpl.kt`: `BouncyKeyEngine : KeyEngine<EcdsaSignature>`.
- `shared/src/commonMain/.../signing/AppSigner.kt`: generic `AppSignerManager<S>`, `KeyDerivation` instead of `HDNodeFactory`.
- Update `BouncyKeyEngineTest`, `AppSignerManagerTest`; add a test for `EcdsaSignature.toByteArray()` (65 bytes, `r`/`s` left-padded/stripped to 32 bytes).
- No behaviour change for ECDSA: existing test vectors stay as they are. (~150 lines)

### Phase 2 — Rust UniFFI crate

- **Depends on:** –. **Can run in parallel** with Phase 1.
- New `rust/Cargo.toml`, `rust/Cargo.lock`, `rust/motte-leansphincs/{Cargo.toml,uniffi.toml,src/lib.rs,src/bin/uniffi-bindgen.rs}`, `.gitignore` (`rust/target`).
- API, errors and tests as in Tech Specs. `cargo test --release` and `cargo clippy` pass. (~300 lines, lock file excluded)

### Phase 3 — Gradle build and Kotlin bindings

- **Depends on:** Phase 2. **Can run in parallel** with Phase 1.
- `shared/build.gradle.kts` (cargo, bindings and copy tasks, source dirs), `gradle/libs.versions.toml` (JNA), `README.md` (Rust toolchain prerequisite).
- Smoke test `shared/src/jvmTest/.../keys/LeanSphincsBindingsTest.kt`: loads the native library through the generated bindings, checks `signatureSize` for each variant and one Light-tier sign/verify round trip. (~120 lines)

### Phase 4 — leanSphincs key engine

- **Depends on:** Phases 1 and 3.
- New `shared/src/commonMain/.../keys/LeanSphincs.kt` (variant, tier, signature types).
- New `shared/src/jvmMain/.../keys/LeanSphincsImpl.kt` (`LeanSphincsKeyEngine`, `LeanSphincsKeyPairFactory`, `LeanSphincsKeyDerivation`, mapping to the FFI enums and errors).
- New `shared/src/jvmTest/.../keys/LeanSphincsKeyEngineTest.kt`, extend `AppSignerManagerTest` with a leanSphincs case.
- `README.md`: "Post-quantum signing (leanSphincs)": choosing a variant and tier, signature sizes, per-key signature lifetimes (Light: leanSphincs 210 K, -s/-f 20 K; Standard: 22 M / 2²¹), stateless signing cost, research-prototype warning, one master secret per variant and tier. (~280 lines)

### Phase 5 — Remove the epic file

- **Depends on:** Phase 4.
- Delete `epics/2026_12_03_add_leansphincs_key_engine.md` after checking that every phase was implemented.

---

## Open Questions and Assumptions

- **Platforms:** only the `jvm` target gets leanSphincs. The UniFFI Kotlin bindings are JVM/JNA code; iOS (UniFFI Swift bindings or cinterop) and an Android target (cross-compiling with the NDK, JNA `aar`) are follow-ups.
- **Published artifacts:** the build bundles the native library of the build host only. Publishing a jar for several OS/architectures needs a cross-compiling CI setup (not part of this epic; the repo has no CI yet).
- **Full tier and cached keys:** the upstream crates support the Full tier (`b = 26`) and a persisted node cache (key file) that makes Standard/Full signing fast. Both need a place to persist key material next to the mnemonic and are left for a follow-up.
- **Key derivation:** the HMAC derivation above is motte-specific and not compatible with the SPHINCS- WASM signer (`HMAC-SHA512("sphincs-c6-v1", seed)`, used for the C13 scheme). Assumed acceptable since no leanSphincs keys exist in motte yet.
- **Security:** the upstream code is an unaudited research prototype (as is motte). leanSphincs is stateless, but each key has a bounded signature lifetime that depends on the variant and tier; integrators have to stay below it.
- **Licensing:** the upstream crates are MIT (with MIT/Apache-2.0 credits to leanSphincs/leanVM); they are fetched, not vendored, so no license files are copied into motte.
- **Versioning:** Phase 1 is a breaking API change (`Signature`, `KeyEngine`, `AppSignerManager`). Bumping the library version is left to the maintainer's release commits.
