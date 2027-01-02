# Reddit Core Patches Blueprint

Reference for creating and maintaining Reddit patches (`com.reddit.frontpage`).

---

## Key Locations

- **Compatibility & Targets**: `patches/src/main/kotlin/app/morphe/patches/reddit/shared/Constants.kt` (`COMPATIBILITY_REDDIT`, `ApkFileType.APKM`, plus `COMPATIBILITY_REDDIT_INCLUDING_LEGACY` for legacy exceptions)
- **Patches**: `patches/src/main/kotlin/app/morphe/patches/reddit/{ad,font,layout,misc,nsfw,shared}/`
- **Version Gate**: `patches/src/main/kotlin/app/morphe/patches/reddit/misc/version/VersionCheckPatch.kt` (`versionCheckPatch`, `is_YYYY_MM_Z_or_greater`)
- **Settings Patch**: `patches/src/main/kotlin/app/morphe/patches/reddit/misc/settings/SettingsPatch.kt` (`settingsPatch`, Compose styling & legacy fallback)
- **Extension Wiring**: `patches/src/main/kotlin/app/morphe/patches/reddit/misc/extension/SharedExtensionPatch.kt`
- **Extension & Java Settings UI**: `extensions/reddit/src/main/java/app/morphe/extension/reddit/`
  - `settings/Settings.java`
  - `settings/preference/categories/*PreferenceCategory.java` (all extending `ConditionalPreferenceCategory`)
- **English Strings**: `patches/src/main/resources/addresources/values/reddit/strings.xml`

---

## Key Architectural Differences From YouTube & Music

### 1. Settings UI Is Registered in Java Extensions (Not Kotlin `PreferenceScreen`)
Reddit does **not** inject `SwitchPreference` via Kotlin `PreferenceScreen`. Instead:
1. In the Kotlin patch (`execute { }`), register inclusion:
   ```kotlin
   setExtensionIsPatchIncluded(EXTENSION_CLASS)
   ```
   Also expose `public static boolean isPatchIncluded()` in the Java extension class (`extensions/reddit/.../patches/<Feature>Patch.java`).
2. Declare setting keys (`BooleanSetting`, `StringSetting`, `EnumSetting`, etc.) in `extensions/reddit/src/main/java/app/morphe/extension/reddit/settings/Settings.java`.
3. Add preference items inside the matching `extensions/reddit/src/main/java/app/morphe/extension/reddit/settings/preference/categories/*PreferenceCategory.java` (`FeedPreferenceCategory`, `AdsPreferenceCategory`, `CommentsPreferenceCategory`, `GeneralPreferenceCategory`, `MediaPreferenceCategory`, `NavigationBarPreferenceCategory`, `PostsPreferenceCategory`, `MiscellaneousPreferenceCategory`), gated by `<FeaturePatch>.isPatchIncluded()` in `getSettingsStatus()`.
4. Add `morphe_*` strings to `patches/src/main/resources/addresources/values/reddit/strings.xml`.

### 2. Jetpack Compose & Feed Hooks
Modern Reddit screens (and `2026.25.0+` settings) are Compose-driven:
- **Compose helpers**: `composePatch` (`patches/src/main/kotlin/app/morphe/patches/reddit/misc/compose/ComposePatch.kt`), plus Compose fingerprints such as `ComposeComposableLambdaFingerprint`, `ComposeSelectionContainerFingerprint`, `SettingsToggleFingerprint`, `ModifierCompanionFingerprint`.
- **Wrapping composables / packing arguments**: See `patches/src/main/kotlin/app/morphe/patches/reddit/layout/copytext/CopyTextPatch.kt` for wrapping composables with synthetic `addMethod(name = "patch_...", accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC), ...)` helpers and invoking `invoke-static/range`.
- **Feed filtering & models**: `feedHookPatch` (`reddit/misc/feed/FeedHookPatch.kt`) and `FlairFiltersPatch.kt` show hooking both legacy `Listing` feeds and modern `FeedElement` models using `addPatchInterface(...)` (e.g., mapping `FieldReference` getters directly to interface methods) and `classDef.interfaces.add(...)`.
- **Feature flags**: `featureFlagHookPatch` (`reddit/misc/flag/FeatureFlagHookPatch.kt`) for overriding Reddit runtime feature flags cleanly.

### 3. Version Gating & Older Versions
- If a patch cannot support older Reddit targets in `COMPATIBILITY_REDDIT`:
  1. Depend on `versionCheckPatch`.
  2. Guard `execute { }` with `if (!is_2026_XX_0_or_greater) { Logger.getLogger(this::class.java.name).warning("..."); return@execute }`.
  3. Explicitly document the minimum version in the patch `description` (e.g., `"This patch works with Reddit 2026.24.0 and newer."`).
