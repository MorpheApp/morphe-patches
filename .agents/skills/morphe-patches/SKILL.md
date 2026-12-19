---
name: morphe-patches
description: >-
  Workflows and per-app blueprints for creating and maintaining Morphe core-app patches
  (YouTube, YouTube Music, Reddit, and Shared/All) inside MorpheApp/morphe-patches. Use when
  authoring a new patch, wiring core hooks or settings/strings, fixing broken fingerprints on new
  app versions, updating VersionCheckPatch bounds, or validating builds with Gradle and Morphe CLI.
---

# Morphe Core-Apps Patches (`MorpheApp/morphe-patches`)

Follow [CONTRIBUTING.md](../../../CONTRIBUTING.md) and [AGENTS.md](../../../AGENTS.md) as the baseline guidelines. This skill covers **Morphe-maintained core apps** in this repository only (**YouTube**, **YouTube Music**, **Reddit**, and **Shared/All**); external community-maintained app repositories are out of scope.

## Core-App Router (Load Relevant Reference Before Coding)

| Target App | Compatibility Constant | Extension Roots | Settings Mechanism | Reference |
| :--- | :--- | :--- | :--- | :--- |
| **YouTube** | `COMPATIBILITY_YOUTUBE` | `extensions/youtube/src/main/java` + `extensions/shared-youtube/library/src/main/java` | Kotlin `PreferenceScreen.*.addPreferences(...)` | [youtube-patches.md](./references/youtube-patches.md) |
| **YouTube Music** | `COMPATIBILITY_YOUTUBE_MUSIC` | `extensions/music/src/main/java` + `extensions/shared-youtube/library/src/main/java` | Kotlin `PreferenceScreen` / groups (`settingsMenuVideoQualityGroup`) | [music-patches.md](./references/music-patches.md) |
| **Reddit** | `COMPATIBILITY_REDDIT` (`APKM`) | `extensions/reddit/src/main/java` | `setExtensionIsPatchIncluded` + Java `*PreferenceCategory` (`Settings.java`) | [reddit-patches.md](./references/reddit-patches.md) |
| **Shared / All** | App-delegated | `extensions/shared/library/src/main/java`, `extensions/shared-youtube/library/src/main/java`, `extensions/all/change-version-code/src/main/java`, `extensions/assistant/library/src/main/java` (`SettingsAssistantPatch` integrations) | Shared UI/strings helpers (`CustomDialog`, `SheetBottomDialog`, `CheckStringResources`) | [shared-and-extensions.md](./references/shared-and-extensions.md) |

- For fingerprint filters, `addPatchInterface` overloads, `t0`/`t1` smali registers, Gradle tasks, and CLI validation: [fingerprints-and-testing.md](./references/fingerprints-and-testing.md)

---

## Workflow 1: Creating a New Core-App Patch

1. **Choose module & check reusable hooks first**:
   - Single-app patch: `patches/src/main/kotlin/app/morphe/patches/{youtube,music,reddit}/<category>/<feature>/`.
   - Shared across YouTube & Music: `patches/src/main/kotlin/app/morphe/patches/shared/`.
   - Read the matching app reference above so you reuse core hooks (`lithoFilterPatch`, `VideoInformationPatch`, `PlayerResponseMethodHookPatch`, `composePatch`, etc.) rather than writing duplicate hooks.

2. **Analyze decompiled target APK (`smali` / `jadx`)**:
   - Anchor on stable literals (`R$id`/`R$layout` names via `resourceLiteral`, log/UI/proto strings, framework API calls, caller chains).
   - Never hard-code obfuscated class, method, or field names; derive targets dynamically from fingerprint matches.
   - Check `Constants.kt` supported targets; if older targets lack the feature, gate with `VersionCheckPatch` or warn via `Logger.getLogger(this::class.java.name).warning(...)` and return in `execute`.

3. **Implement `Fingerprints.kt`, `*Patch.kt`, and `addPatchInterface`**:
   - Put fingerprints in a sibling `Fingerprints.kt` (`internal object ...Fingerprint : Fingerprint(...)`) using built-in `InstructionFilter`s without `custom = { }` or `anyInstruction`.
   - Declare `dependsOn(...)` (always include `sharedExtensionPatch` / `settingsPatch` / `versionCheckPatch` when used) and `compatibleWith(...)` (`COMPATIBILITY_YOUTUBE`, `COMPATIBILITY_YOUTUBE_MUSIC`, or `COMPATIBILITY_REDDIT`).
   - Expose obfuscated app state/methods to Java extensions using `addPatchInterface()` and `patch_*` methods instead of reflection.

4. **Implement Java extension, preferences & English strings**:
   - Check the patch's setting early and return immediately when disabled ("disabled patches do nothing").
   - Wrap non-trivial injection points with `Logger.printException(() -> "<method> failure", ex)`.
   - Wire settings via the **app's own mechanism** (Kotlin `PreferenceScreen` in YouTube/Music; `setExtensionIsPatchIncluded` + `Settings.java` + `*PreferenceCategory.java` in Reddit).
   - Add strings **only** to `patches/src/main/resources/addresources/values/{youtube,music,reddit,shared,shared-youtube,sponsorblock}/strings.xml` (`%s` for 1 arg, `%1$s`/`%2$s` for 2+ args).

5. **Verify**:
   - Run Gradle (`:patches:checkStringResources`, `:patches:test`, `:extensions:youtube:testDebugUnitTest`, `:extensions:music:testDebugUnitTest`, `:patches:buildAndroid`).
   - If Morphe CLI and target APKs exist locally, run `--validate` against the latest non-experimental and latest experimental APKs.

---

## Workflow 2: Maintaining & Fixing Existing Patches on New App Versions

1. **Locate the failure**:
   - Identify whether failure is in fingerprint resolution (`>1` or `0` matches under `--validate`), shifted instruction indices, or runtime behavior on a new experimental APK.
   - Locate the method in both the last working decompiled APK and the new APK using its stable string/resource anchors.

2. **Apply the minimal, version-safe fix** (do not rewrite unrelated legacy patches):
   - **Shared fingerprint mutated by earlier patches**: Call `MyFingerprint.clearMatch()` before reading `instructionMatches` or method instructions.
   - **Register/instruction reordering**: Use `MatchAfterWithin(n)` / `MatchBeforeWithin(n)` with +1 to +5 slack, or omit fragile `InstructionLocation`s if still unique under `--validate`.
   - **Ambiguous (`>1` match) fingerprint**: Add a more specific `string(...)`, `resourceLiteral(...)`, `methodCall(...)` owner/signature, or `fieldAccess(...)` filter rather than `custom = { }`.
   - **Structural split across app versions**: Keep the working legacy `Fingerprint`, add a new modern `Fingerprint`, add a property to the app's `VersionCheckPatch.kt` (`is_XX_YY_or_greater` / `is_YYYY_MM_Z_or_greater`), and branch on that flag inside the patch instead of using `anyInstruction`.
   - **Extension/runtime regression**: Verify setting-off behavior stays a true no-op, verify nullability (`@Nullable`) and `try/catch` logging (`morphe:` logs), and check `Constants.kt` targets (`isExperimental`).

3. **Verify boundaries**:
   - Run Gradle checks (`:patches:checkStringResources`, unit tests, `:patches:buildAndroid`).
   - If Morphe CLI and APKs are available locally: run `--validate` on both the latest non-experimental and latest experimental APKs, and test the minimum supported APK with `-f` (bypass version gate) whenever changing version bounds.

---

## Triage Reference

| Symptom | Likely Cause | Action |
| :--- | :--- | :--- |
| `--validate` fails with `> 1` match | Filters too broad | Add `string(...)`, `resourceLiteral(...)`, or full `methodCall(...)` types |
| `--validate` fails with `0` matches on new APK | Method refactored or inlined | Re-anchor from old vs new decompiled APKs; widen `MatchAfterWithin` or split via `VersionCheckPatch` |
| Shared fingerprint indexes shifted/missing | Earlier patch edited same method | Call `Fingerprint.clearMatch()` before inspecting `instructionMatches` |
| Reddit settings toggle missing in UI | Missing `setExtensionIsPatchIncluded` or category entry | Call `setExtensionIsPatchIncluded(EXTENSION_CLASS)` and register in `*PreferenceCategory.java` |
| `:patches:checkStringResources` error | `%d`/`%f`, `%1$s` on single arg, or `values-*` mismatch | Edit only `values/*/strings.xml`; use `%s` for 1 arg, `%1$s`/`%2$s` for 2+ |
| AnimalSniffer error in `:patches` | Used JDK API > Android API 26 | Replace with API 26 compatible calls |
