# AGENTS.md

Repository guidance for AI coding agents working in `MorpheApp/morphe-patches`.

## Core Apps vs. Community Repos

- This repository develops and maintains **Morphe core app targets only**:
  - **YouTube** (`com.google.android.youtube`)
  - **YouTube Music** (`com.google.android.apps.youtube.music`)
  - **Reddit** (`com.reddit.frontpage`)
  - **Shared / All** (`shared`, `shared-youtube`, `all`)
- Community-maintained / third-party app patches belong in external template repositories (such as `morphe-patches-template`), **not** here. Do not add new standalone app `Compatibility` targets unless explicitly instructed.
- Canonical compatibility declarations and version targets live in:
  - `patches/src/main/kotlin/app/morphe/patches/youtube/shared/Constants.kt` (`COMPATIBILITY_YOUTUBE`)
  - `patches/src/main/kotlin/app/morphe/patches/music/shared/Constants.kt` (`COMPATIBILITY_YOUTUBE_MUSIC`)
  - `patches/src/main/kotlin/app/morphe/patches/reddit/shared/Constants.kt` (`COMPATIBILITY_REDDIT`)
- For step-by-step core-app patch creation and maintenance playbooks, load [morphe-patches](./.agents/skills/morphe-patches/SKILL.md).

## Repository Layout

- **Patches (Kotlin, JVM 17, AnimalSniffer Android API 26)**: `patches/src/main/kotlin/app/morphe/patches/{all,shared,youtube,music,reddit,util}/`
  - Android stubs for patch compilation: `patches/stub/`
  - Unit tests: `patches/src/test/kotlin/app/morphe/patches/`
- **Extensions (Java, minSdk 26)**:
  - Library subprojects (`*/library/src/main/java/app/morphe/extension/`): `extensions/shared/library`, `extensions/shared-youtube/library`, `extensions/assistant/library`
  - App modules (`*/src/main/java/app/morphe/extension/`): `extensions/youtube`, `extensions/music`, `extensions/reddit`
  - Feature-specific all-app extension: `extensions/all/change-version-code/src/main/java`
  - YouTube bundles `extensions/youtube` + `extensions/shared-youtube/library`; YouTube Music bundles `extensions/music` + `extensions/shared-youtube/library`.
  - Do not use JDK APIs unavailable on Android API 26 in `patches` (enforced by AnimalSniffer).
- **Resources & Strings**: `patches/src/main/resources/`
  - Source of truth (English): `patches/src/main/resources/addresources/values/{shared,shared-youtube,youtube,music,reddit,sponsorblock}/strings.xml`

## Hard Rules

### Disabled Patches Do Nothing
- When all settings of a patch are turned off, the patch must behave as if omitted: no UI changes, no background threads/network/DB work, and minimal overhead in hot hooks (check the setting early and return).

### Fingerprints & Code Discovery
- Never hard-code obfuscated class, method, or field identifiers in patches or fingerprints; derive members dynamically from fingerprint matches (`instructionMatches`, `classDef`, `method`).
- **For new or modified code** (do not rewrite unrelated working legacy patches):
  - Use `Fingerprint` and built-in `InstructionFilter`s (`string`, `literal`, `resourceLiteral`, `methodCall`, `fieldAccess`, `opcode`). Avoid `classDefForEach`, manual instruction-index loops, custom `InstructionFilter { }` lambdas, and `anyInstruction`.
  - Avoid `Fingerprint` `custom = { }` blocks; if unavoidable, inspect only simple constants/properties (never iterate instructions). Declare a sibling `classFingerprint` instead.
  - Split major version differences into separate fingerprints selected via `VersionCheckPatch` (`is_XX_YY_or_greater` / `is_YYYY_MM_Z_or_greater`) instead of `anyInstruction`.
- Unless using `matchAll()`, a `Fingerprint` must match exactly one method (`--validate` fails otherwise). Do not use `matchOrNull()` or fail-silent fallbacks; gate version-specific code with `VersionCheckPatch`.
- Prefer no `InstructionLocation` when the fingerprint is already unique under `--validate`. Use `MatchAfterImmediately()` only when spec-adjacent (e.g., `invoke*` followed by `move-result*`); otherwise use `MatchAfterWithin(n)` / `MatchBeforeWithin(n)` with +1 to +5 instruction slack.
- Call `clearMatch()` before reusing a shared fingerprint that earlier patches may have mutated.

### Smali & App-Extension Interop
- Resolve called/accessed members via `instructionMatches[i].getMethodCalled()` and `fieldReference` (avoid `mutableClassDefBy(...).findMutableMethodOf(...)` in new or modified code).
- In new or modified smali hooks, use patcher register helpers (`p0Register`, `registersUsed[N]`) and scratch registers (`t0`, `t1`, ...) instead of manual register math, `findFreeRegister()`, or `FreeRegisterProvider`.
- Prefer inline `:label` + `nop` inside inserted smali blocks; use `ExternalLabel` only for existing instructions outside the block.
- Prefer `addPatchInterface()` and `patch_*` methods on obfuscated classes over Java reflection from extensions.
- Avoid `AndroidManifest.xml` edits (root mounts reuse stock manifests). Show custom screens as dialogs/sheets over existing activities instead of declaring new activities.

### Extension Code Style (Java)
- Keep code simple and direct; avoid defensive boilerplate, speculative threading, or unnecessary wrappers.
- Wrap non-trivial injection points with `try { ... } catch (Exception ex) { Logger.printException(() -> "<method> failure", ex); }`. Never swallow exceptions silently.
- Use `@Nullable` for nullable parameters/fields/returns; avoid `@NonNull` except on overrides/interface implementations.
- Keep comments plain ASCII unless quoting literal text. Use named constants instead of magic numbers; reuse `ThemeUtils`, `CustomDialog`, `SheetBottomDialog`, and `Dim`.

### Strings & Translations
- Only edit English `patches/src/main/resources/addresources/values/*/strings.xml`. Never edit translated `values-*/` files (synced by Crowdin).
- Use `%s` for single-argument strings and `%1$s`, `%2$s`, ... for multi-argument strings (never `%d`/`%f` unless formatting precision like `%.1f`).

## Build & Verification Commands

- String validation & unit tests (matches CI `.github/workflows/build_pull_request.yml`):
  - `./gradlew :patches:checkStringResources --no-daemon`
  - `./gradlew :patches:test :extensions:youtube:testDebugUnitTest :extensions:music:testDebugUnitTest --no-daemon`
- Full Android patch bundle build (`patches/build/libs/*.mpp`):
  - `./gradlew :patches:buildAndroid -PpatchesName="Morphe Test Build" --no-daemon`
- **Morphe CLI validation (when Morphe CLI JAR and target APKs are available locally)**:
  - Validate fingerprints on the latest non-experimental and latest experimental APKs (`java -jar <morphe-cli.jar> patch --validate -p patches/build/libs/patches-*.mpp -o <out.apk> <input.apk>`).
  - When adding or adjusting `VersionCheckPatch` bounds, test the minimum supported APK with `-f` (bypass version check).
  - If CLI or APKs are unavailable locally, run the Gradle verification tasks above and report CLI validation as not run.
