# AGENTS.md

Motte is a collection of Kotlin Multiplatform libraries for building key management crypto apps (see `README.md`).

> [!WARNING]
> The code is not audited and is security sensitive: it handles signing keys, mnemonics and encryption. Keep changes to key management and crypto code minimal, explain them, and cover them with tests.

## Project layout

Gradle project with two modules (`settings.gradle.kts`), package root `dev.rimeissner.motte`. Targets are JVM, Android (`shared` only, `com.android.kotlin.multiplatform.library`, `minSdk` 24) and iOS (`iosX64`, `iosArm64`, `iosSimulatorArm64`). Building `shared` needs an Android SDK (`ANDROID_HOME` or `sdk.dir` in the git-ignored `local.properties`).

- `shared/`: core building blocks, one package per topic under `dev.rimeissner.motte`: `signing`, `encryption`, `keys`, `mnemonics`, `encoding`, `math`, `solidity` (ABI encoding/decoding), `graphics`, `utils`.
- `safe/`: Safe transaction service API (`safe.api`, `safe.api.txs`) and Safe actions (`safe.actions`). Builds on `shared`.
- `rust/`: Cargo workspace with `motte-leansphincs`, a UniFFI wrapper over the leanSphincs signers. `shared` builds it with cargo, generates the Kotlin bindings (`dev.rimeissner.motte.leansphincs.ffi`, not committed) into `shared/build/generated/uniffi` and bundles the host native library into the `jvm` target and cross-compiles it with the Android NDK (version pinned in `gradle/libs.versions.toml`, `ANDROID_NDK_HOME` or `<sdk>/ndk/<version>`) into the AAR as `jniLibs` (`:shared:assemble`; `jvmTest`/`ktlintCheck` do not need the NDK). Needs rustup; the toolchain is pinned in `rust/rust-toolchain.toml`.

Source sets in each module:

- `commonMain`: platform independent code and `expect` declarations.
- `jvmCommonMain` (`shared` only, shared by `jvm` and `android`) / `jvmMain` / `androidMain` / `iosMain`: `actual` implementations (e.g. BouncyCastle based on JVM) and the generated UniFFI bindings. `jvmMain` adds the host native library and the JNA jar, `androidMain` the JNA aar. `safe` has `commonMain` only.
- Tests: `shared/src/jvmTest` (JVM only, mocks in `motte/crypto/mocks`), `shared/src/androidDeviceTest` (instrumented, needs a device or emulator; CI only compiles it), `safe/src/commonTest` (runs on the JVM in CI).

## Commands

Run from the repository root with the Gradle wrapper (a cold start takes a while).

```sh
./gradlew build                                   # compile and check all modules
./gradlew ktlintCheck                             # lint, must pass
./gradlew ktlintFormat                            # auto-fix lint violations
./gradlew jvmTest                                 # JVM unit tests of all modules
./gradlew :shared:jvmTest --tests "<pattern>"     # single test class or method
./gradlew :shared:assemble                       # builds the Android AAR (shared/build/outputs/aar) and the other artifacts
./gradlew :shared:connectedAndroidDeviceTest     # runs the Android device test on a connected phone or emulator
./gradlew allTests                                # all targets (iOS needs macOS)
./gradlew publishToMavenLocal                     # publish to the local Maven repository
(cd rust && cargo clippy --all-targets -- -D warnings && cargo test --release)  # Rust lint and tests
```

Notes:

- `safe`'s `TransactionServiceApiTest` calls a live network service, so it needs internet access and may be rate-limited when run locally.
- iOS targets can only be built and tested on macOS; on Linux use `jvmTest`.

## Conventions

- Code style is enforced by ktlint (`ktlint_official` style, configured in `.editorconfig`). Fix violations with `ktlintFormat` or by hand; do not disable or suppress rules to get a green check unless there is a documented reason (as a comment in `.editorconfig`).
- Platform specific code goes into `jvmCommonMain` (JVM and Android) / `iosMain` behind `expect`/`actual` declarations from `commonMain`. Prefer `commonMain` whenever possible.
- Add no new dependencies without a clear reason; versions live in `gradle/libs.versions.toml`.
- Add tests for new behavior. Never change or delete a test just to make it pass; fix the code or explain why the expectation is wrong.
- Larger features are planned as epics under `epics/` (one PR per phase).

## Pull requests

- CI (`.github/workflows/ci.yml`) runs `./gradlew ktlintCheck jvmTest` on Ubuntu; both must pass locally before you open a PR.
- One purpose per PR, ideally around 300 changed lines. Do not mix in unrelated refactoring or formatting.
- Actions in `.github/workflows/` are locked in `.github/workflows/actions.lock`, which pins each one to its commit SHA. After adding, removing or updating an action, regenerate it with `gh actions-lock` (extension `github/gh-actions-lock`); never edit it by hand. Keep actions current and list any new or changed action with its commit SHA in the PR description so it can be allowlisted.
- `.github/CODEOWNERS` assigns all files to the repository owner.
