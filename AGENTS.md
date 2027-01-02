# AGENTS.md

Repository guidance for AI coding agents working in `MorpheApp/morphe-patches`.

## Mandatory Baseline (`CONTRIBUTING.md`)

- Read and follow [CONTRIBUTING.md](./CONTRIBUTING.md) before designing or editing patches, extensions, or strings. It is the canonical specification for Morphe patch guidelines (fingerprint design, smali hooks, `addPatchInterface()`, `AndroidManifest.xml` avoidance, extension style, `values/`-only string rules, and testing).
- For step-by-step core-app creation workflows and maintenance triage, load [morphe-patches](./.agents/skills/morphe-patches/SKILL.md).

## Core Apps vs. Community Repos

- This repository maintains **Morphe core apps only**: **YouTube** (`com.google.android.youtube`), **YouTube Music** (`com.google.android.apps.youtube.music`), **Reddit** (`com.reddit.frontpage`), and **Shared / All** (`shared`, `shared-youtube`, `all`).
- Community-maintained / third-party app patches belong in external template repositories (such as `morphe-patches-template`), **not** here. Do not add new standalone app `Compatibility` targets unless explicitly instructed.
- Canonical compatibility & target lists:
  - `patches/src/main/kotlin/app/morphe/patches/youtube/shared/Constants.kt` (`COMPATIBILITY_YOUTUBE`)
  - `patches/src/main/kotlin/app/morphe/patches/music/shared/Constants.kt` (`COMPATIBILITY_YOUTUBE_MUSIC`)
  - `patches/src/main/kotlin/app/morphe/patches/reddit/shared/Constants.kt` (`COMPATIBILITY_REDDIT`)

## Repository Layout

- **Patches (Kotlin, JVM 17, AnimalSniffer Android API 26)**: `patches/src/main/kotlin/app/morphe/patches/{all,shared,youtube,music,reddit,util}/`
  - Android stubs: `patches/stub/` | Unit tests: `patches/src/test/kotlin/app/morphe/patches/`
- **Extensions (Java, minSdk 26; Reddit 28)**:
  - Library subprojects (`*/library/src/main/java/app/morphe/extension/`): `extensions/shared/library`, `extensions/shared-youtube/library`, `extensions/assistant/library`
  - App modules (`*/src/main/java/app/morphe/extension/`): `extensions/youtube`, `extensions/music`, `extensions/reddit`
  - Feature-specific all-app extension: `extensions/all/change-version-code/src/main/java`
  - YouTube bundles `extensions/youtube` + `extensions/shared-youtube/library`; YouTube Music bundles `extensions/music` + `extensions/shared-youtube/library`.
- **Resources & Strings**: `patches/src/main/resources/`
  - English source of truth: `patches/src/main/resources/addresources/values/{shared,shared-youtube,youtube,music,reddit,sponsorblock}/strings.xml` (never edit `values-*`).

## Agent-Specific Guardrails

- Never hard-code obfuscated class, method, or field identifiers in patches or fingerprints; derive members dynamically from fingerprint matches (`instructionMatches`, `classDef`, `method`).
- Scope style prohibitions in [CONTRIBUTING.md](./CONTRIBUTING.md) (avoiding `custom = { }`, `anyInstruction`, `classDefForEach`, manual index loops, `findFreeRegister()`, `FreeRegisterProvider`, and `findMutableMethodOf`) to **new or modified code**; do not rewrite unrelated working legacy patches.
- Reuse shared UI primitives (`ThemeUtils`, `CustomDialog`, `SheetBottomDialog`, `Dim`) when building extension dialogs or bottom sheets.

## Build & Verification Commands

- String validation & unit tests (matches `.github/workflows/build_pull_request.yml`):
  - `./gradlew :patches:checkStringResources --no-daemon`
  - `./gradlew :patches:test :extensions:youtube:testDebugUnitTest :extensions:music:testDebugUnitTest --no-daemon`
- Full Android patch bundle (`patches/build/libs/*.mpp`):
  - `./gradlew :patches:buildAndroid -PpatchesName="Morphe Test Build" --no-daemon`
- **Morphe CLI validation (when Morphe CLI JAR and target APKs are available locally)**:
  - `java -jar <morphe-cli.jar> patch --validate -p patches/build/libs/patches-*.mpp -o <out.apk> <input.apk>` against the latest non-experimental and latest experimental APKs (and `-f` for minimum version boundary checks).
  - If CLI or APKs are unavailable locally, run the Gradle verification tasks above and report CLI validation as not run.
