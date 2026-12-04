> [!WARNING]
> Code in this repository is not audited and may contain serious security holes. Use at your own risk.

# Motte

<p align="center">
    <img width="631" height="400" alt="image" src="./docs/motte_castle_explainer.png" />
</p>

A motte is an artificial mound made of earth and stone upon which the castle's keep (fortified tower) was built, providing a raised, defensible position. 

Motte provides a collection of libraries (the mound) written for Kotlin MPP to build key management crypto apps (the castle's keep) with.

## Build prerequisites

Building `shared` also builds the Rust crate in `rust/` (leanSphincs bindings), so a Rust toolchain is required. Install [rustup](https://rustup.rs); the toolchain version pinned in `rust/rust-toolchain.toml` is installed automatically on the first build. The native library of the build host is bundled into the `jvm` target.

The `shared` module also has an Android target (`minSdk` 24), so an Android SDK with platform 36 is required: set `ANDROID_HOME` or put `sdk.dir=/path/to/sdk` into `local.properties`.

The Android library (AAR) bundles the leanSphincs native library for `arm64-v8a`, `armeabi-v7a` and `x86_64`, cross-compiled with the Android NDK. Building it (`./gradlew :shared:assemble`, output in `shared/build/outputs/aar`) needs the NDK version pinned in `gradle/libs.versions.toml` (`ndk`): install it with `sdkmanager --install "ndk;<version>"`. It is found via `ANDROID_NDK_HOME` or `<sdk>/ndk/<version>`. The Rust Android targets are installed by rustup from `rust/rust-toolchain.toml`. `jvmTest` and `ktlintCheck` do not need the NDK. Consumer R8 rules for JNA and the bindings are in `shared/consumer-rules.pro`.

## Publish to local Maven

To use the Motte in local projects, currently the only way is to publish the library to the local Maven repository. For this run the following command:

```sh
./gradlew publishToMavenLocal
```

After this the library can be used in a local project as any other library:

`libs.version.toml`
```toml
[versions]
motte = "0.1.0"

[libraries]
motte = { group = "dev.rimeissner.motte", name = "shared", version.ref = "motte" }
```

`build.gradle.kts`
```kts
dependencies {
    implementation(libs.motte)
}
```

## Post-quantum signing (leanSphincs)

`LeanSphincsKeyEngine` (JVM only) signs with the hash-based [leanSphincs](https://github.com/nconsigny/SPHINCS-) schemes. It plugs into `AppSignerManager` together with `LeanSphincsKeyDerivation`:

```kotlin
val variant = LeanSphincsVariant.LEAN_SPHINCS_S
val tier = LeanSphincsTier.LIGHT
val signer = AppSignerManager(
    generalStorage, secureStorage,
    keyEngine = LeanSphincsKeyEngine(variant, tier),
    keyDerivation = LeanSphincsKeyDerivation(variant, tier),
    mnemonicsFactory, random,
)
```

> [!WARNING]
> The upstream signers are an unaudited research prototype. Do not use them to protect real funds.

- **Variants:** `LEAN_SPHINCS` (5684 byte signatures), `LEAN_SPHINCS_S` (4164) and `LEAN_SPHINCS_F` (4660). Signatures only verify for the variant that created them; `verify` returns `false` otherwise. The public key (32 bytes) is the same for all variants of one master secret and tier.
- **Tiers and lifetime:** a key can only sign a bounded number of messages. `LIGHT`: about 210 K signatures (`LEAN_SPHINCS`) or 20 K (`-s`, `-f`). `STANDARD`: about 22 M (`LEAN_SPHINCS`) or 2^21 (`-s`, `-f`). Integrators must stay below this limit.
- **Cost:** signing is stateless, so every signature regenerates the key tree from the master secret: about 0.1-0.3 s for `LIGHT` and about 8 s for `STANDARD`.
- **One master secret per variant and tier:** never use a master secret with more than one variant or tier. `LeanSphincsKeyDerivation` binds variant, tier and path into the derived master secret, so one mnemonic can safely serve all of them.

### Android device test

`shared/src/androidDeviceTest` holds a smoke test that loads the native library on Android, derives a key, signs and verifies with every variant. It needs the Rust toolchain with the Android targets and the NDK (see [Build prerequisites](#build-prerequisites)).

- **On a phone:** enable developer options and USB debugging, connect it over USB and accept the debugging prompt, check that `adb devices` lists it, then run `./gradlew :shared:connectedAndroidDeviceTest`. Use an `arm64-v8a` or `armeabi-v7a` phone, or an `x86_64` emulator; the test report is in `shared/build/reports/androidTests/`.
- **On an emulator in CI:** run the manual workflow "Android emulator test" from the Actions tab (`workflow_dispatch`). It is not part of the regular checks; the regular CI only compiles the device test (`./gradlew :shared:assembleAndroidDeviceTest`).

## Encryption of Signing Keys

To securely store the signing key/ mnemonic (which cannot be stored in the AndroidKeyStore) multistep encryption is utilized.

In a first step the key is encrypted using a device key. This key should be stored in the secure storage (aka strong box) of the device.

The second step is to use an app key to encrypted the encrypted data from the first encryption step.

This app key itself should be stored encrypted too. To allow different user authentication methods this key might be stored multiple times.

It is noteworthy that the encrypted signing key/ mnemonic will be stored in the App storage, which should not be considered secure. Same applies to the encrypted app keys.

![Encryption Flow](./docs/encryption_flow.png)

### Attack Scenarios

*Encrypted signing key/ mnemonic gets leaked:*

The strong device key ensures that in this case the signing key/ mnemonic cannot be recovered. Even with a weak user authentication the signing key/ mnemonic will be secure.

*App gets compromise/ device key gets leaked:*

In this case the security depends on the user authentication. Biometric authentication on modern devices can be considered secure, as long as no physical access to the device AND biometric material is present. It is essential that a strong password is chosen to avoid a compromise in this case.

*Device gets stolen/ user authentication gets (partially compromise):*

As the other steps are protecting against data extraction it is essential that the app integrating the signing logic protects itself against brute force attacks (i.e. by applying delays). Also the previous considerations apply.

*Materialized key gets exposed in memory:*

This is something the operation system should prevent. To minimize the impact of leakage it is recommended to use multisignature approaches, where the signer is just one of multiple singers.


