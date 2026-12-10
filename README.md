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

## Post-quantum signing (leanSPHINCS)

`LeanSphincsKeyEngine` signs with the hash-based [leanSPHINCS](https://github.com/ethereum/lean-sphincs) scheme, ported to plain Kotlin (`commonMain`, so it also runs on iOS). It plugs into `AppSignerManager` together with `LeanSphincsKeyDerivation`:

```kotlin
val signer = AppSignerManager(
    generalStorage, secureStorage,
    keyEngine = LeanSphincsKeyEngine(),
    keyDerivation = LeanSphincsKeyDerivation(),
    mnemonicsFactory, random,
)
```

> [!WARNING]
> Neither leanSPHINCS nor this port is audited. Do not use it to protect real funds.

- **Profile and lifetime:** the STANDARD profile only. A key can sign at most 340,000 messages; integrators must stay below this limit. Keys are 36 bytes (public) and 32 bytes (the seed), signatures have 5,646 bytes.
- **Cost:** signing is stateless, so every signature regenerates the top of the key tree from the seed: about 0.4 s for key generation and about 0.5 s for a signature on the JVM.
- **Messages:** exactly 36 bytes. Their layout is up to the caller; motte does not pad or hash.
- **Key derivation:** `LeanSphincsKeyDerivation` derives the seed as `HMAC-SHA512("motte-leansphincs-v2", seed || path)[0, 32)`.

### Android device test

`shared/src/androidDeviceTest` holds a smoke test that derives a key, signs and verifies with leanSPHINCS on Android and logs the signing time. It still needs the Rust toolchain with the Android targets and the NDK (see [Build prerequisites](#build-prerequisites)).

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


