# Plan: Agent Support

Component: repository tooling (root project, `.github/`, `:shared`, `:safe` build configuration)

PR strategy: merge each

---

## Overview

Prepare the Motte repository so coding agents (and humans) can work on it with clear ownership, documented conventions and fast feedback from lint and unit tests.

Steps (each a separate PR):

1. **CODEOWNERS**: add `.github/CODEOWNERS`, assigning all files to `@rmeissner`.
2. **Lint runner**: add ktlint through the `org.jlleitschuh.gradle.ktlint` Gradle plugin, with an `.editorconfig` and a baseline for existing violations. Existing violations are recorded in per-module baselines, so Phase 2 reformats no code. Phase 2.a fixes the violations and removes the baselines.
2.a. **Fix existing lint violations**: format the code of `:shared` and `:safe` and remove the baselines, so `ktlintCheck` runs without a baseline.
3. **Unit test runner and CI**: configure the existing Kotlin test tasks so they give readable output, and add a GitHub Actions workflow that runs lint and the JVM unit tests on every PR and on pushes to `main`. No new tests are added.
4. **AGENTS.md / CLAUDE.md**: add `AGENTS.md`, which describes the project layout, the build, lint and test commands, and the conventions. Add a `CLAUDE.md` that only points to `AGENTS.md`.
5. **Cleanup**: remove this epic file.

---

## Architecture Decision

- **ktlint over detekt**: the project already declares `kotlin.code.style=official`, and ktlint enforces exactly that. It is also easy to auto-fix with `ktlintFormat`, which suits agents. detekt (static analysis for code smells) can be added later.
- **Gradle plugin instead of a CLI binary**: the `org.jlleitschuh.gradle.ktlint` plugin supports Kotlin Multiplatform source sets. It needs no extra tool on developer machines or in CI (only the Gradle wrapper), and it adds the `ktlintCheck` and `ktlintFormat` tasks to every module.
- **Baseline for existing violations**: formatting the existing code would mix a large mechanical diff into a tooling PR. Per-module ktlint baselines (`config/ktlint/<module>-baseline.xml`) hold the existing violations in Phase 2, so the check fails only on new ones. Reformatting is a separate, dedicated PR (Phase 2.a), which also removes the baselines.
- **Unit tests via existing Kotlin tasks**: the Kotlin Multiplatform plugin already provides `jvmTest` and `allTests`. iOS test targets need macOS, so CI (Linux) runs `jvmTest`, which covers `commonTest` and `jvmTest` sources for both modules.
- **`AGENTS.md` as the single source of truth**: other agents read `AGENTS.md`, so the instructions live there. `CLAUDE.md` only points to it, which avoids duplicated, drifting docs.

### Alternatives Considered

- **detekt or detekt + ktlint**: rejected for now. It needs more configuration and a larger baseline. It can be added later.
- **Reformat all code instead of a baseline**: rejected for this epic, as above. It can be a follow-up PR.
- **Gradle tasks only, without CI**: rejected. CI gives agents and reviewers the same feedback on every PR.
- **Run `allTests` on a macOS runner**: rejected for now (slower, more expensive runners). It can be added as a separate job later.

---

## Tech Specs

### CODEOWNERS

`.github/CODEOWNERS`:

```
* @rmeissner
```

### Lint

- `gradle/libs.versions.toml`: add a `ktlint` plugin entry (`org.jlleitschuh.gradle.ktlint`, latest stable version that works with Gradle 8.9 and Kotlin 2.3).
- Root `build.gradle.kts`: declare the plugin with `apply false`, as is done for the other plugins, and apply it to all subprojects (`subprojects { apply(plugin = ...) }`), or apply it in each module's `plugins {}` block, whichever keeps the configuration-cache-enabled build working.
- `.editorconfig` at the root: `ktlint_code_style = ktlint_official`, or `intellij_idea` if `ktlint_official` produces a far larger baseline. Choose one and document it. Also add standard settings (UTF-8, LF, final newline, 4-space indent for `*.kt`/`*.kts`).
- Baseline (Phase 2 only): generate per module with `./gradlew ktlintGenerateBaseline` and configure the plugin to use it. Phase 2.a removes the baselines and this configuration.
- Resulting commands:
  - `./gradlew ktlintCheck`: lint all modules.
  - `./gradlew ktlintFormat`: auto-fix.

### Unit tests

- Configure all `Test` tasks (root `build.gradle.kts` `subprojects` block, or per module) with `testLogging` that shows failed tests with full exception output, and the passed/skipped/failed events.
- Commands:
  - `./gradlew jvmTest`: JVM unit tests (common and JVM sources) for all modules.
  - `./gradlew :shared:jvmTest --tests "<pattern>"`: a single test class or method.
  - `./gradlew allTests`: all targets (iOS targets need macOS).

### CI

`.github/workflows/ci.yml`:

- Triggers: `pull_request` and `push` to `main`.
- One job on `ubuntu-latest`: checkout, `actions/setup-java` (Temurin 21), `gradle/actions/setup-gradle`, then `./gradlew ktlintCheck jvmTest`.
- Upload test reports (`**/build/reports/tests/`) as an artifact when the job fails.
- Pin actions to major versions. Keep permissions minimal (`contents: read`).

### AGENTS.md / CLAUDE.md

`AGENTS.md` contains:

- A short project description (KMP libraries for key management and crypto apps; security-sensitive and not audited).
- The module layout: `:shared` (signing, encryption, keys, mnemonics, solidity encoding, math, graphics) and `:safe` (Safe transaction service API and actions), with their source sets (`commonMain`, `jvmMain`, `iosMain`, tests).
- Commands: build, `ktlintCheck`, `ktlintFormat`, `jvmTest`, a single test, `publishToMavenLocal`.
- Conventions: Kotlin official code style; put platform-specific code in `jvmMain`/`iosMain` behind `expect`/`actual`; keep crypto changes minimal and well tested; no new dependencies without a reason; epics are planned under `epics/`.
- The PR expectations: lint and `jvmTest` must pass, and each PR should have a single purpose.

`CLAUDE.md` contains only a short pointer to `AGENTS.md` (`@AGENTS.md`, so Claude Code imports it).

---

## Implementation Phases

### Phase 1: CODEOWNERS

- **Depends on:** none. **Can run in parallel** with Phases 2 and 3.
- Files: `.github/CODEOWNERS` (new).

### Phase 2: Lint runner (ktlint)

- **Depends on:** none. **Can run in parallel** with Phase 1.
- Files: `gradle/libs.versions.toml`, `build.gradle.kts`, `.editorconfig` (new), `config/ktlint/baseline.xml` (new, generated), and module `build.gradle.kts` files if needed.
- Verify: `./gradlew ktlintCheck` passes on the unchanged sources; adding an obvious violation makes it fail (not committed).
- The generated baseline may exceed the ~300-line budget. That is acceptable, as it is generated and not reviewed line by line. No source files are reformatted.

### Phase 2.a: Fix existing lint violations

- **Depends on:** Phase 2. **Can run in parallel** with Phase 3.
- Files: Kotlin sources of `:shared` and `:safe`, removal of `config/ktlint/*-baseline.xml`, root `build.gradle.kts` (remove the baseline configuration).
- Verify: `./gradlew ktlintCheck` passes without a baseline; `./gradlew jvmTest` gives the same result as before.
- Formatting and style only, no behaviour or public API change. Rules that cannot be satisfied without that are disabled in `.editorconfig` with a comment.
- The diff is mechanical (`ktlintFormat`) and exceeds the ~300-line budget. That is acceptable.

### Phase 3: Unit test runner and CI

- **Depends on:** Phase 2 (the CI runs `ktlintCheck`).
- Files: `build.gradle.kts` (test logging), `.github/workflows/ci.yml` (new).
- Verify: `./gradlew ktlintCheck jvmTest` passes locally.

### Phase 4: AGENTS.md and CLAUDE.md

- **Depends on:** Phases 2 and 3 (the documented commands must exist).
- Files: `AGENTS.md` (new), `CLAUDE.md` (new).

### Phase 5: Remove epic file

- **Depends on:** Phases 1–4.
- Files: `epics/2026_12_03_agent_support.md` (deleted).
- Verify that every earlier phase is merged before removing.

---

## Open Questions and Assumptions

- **Assumption**: `@rmeissner` owns all files. Per-module ownership can be added later.
- **Assumption**: CI runs on Linux only, so iOS tests are not run in CI.
- **Known issue**: `safe/src/commonTest/.../TransactionServiceApiTest.kt` calls the live Safe transaction service over the network, which may make CI flaky. This epic adds no and changes no tests. If it turns out flaky, a follow-up can exclude or mock it.
- **Assumption**: the Gradle wrapper (8.9) stays as is. If the ktlint plugin requires a newer Gradle, Phase 2 stops and reports this instead of bumping Gradle (a bump would be a separate PR).
- **Follow-up (out of scope)**: add a `.github/pull_request_template.md`.
