# YouTube Music Core Patches Blueprint

Reference for creating and maintaining YouTube Music patches (`com.google.android.apps.youtube.music`).

---

## Key Locations

- **Compatibility & Targets**: `patches/src/main/kotlin/app/morphe/patches/music/shared/Constants.kt` (`COMPATIBILITY_YOUTUBE_MUSIC`, `ApkFileType.APK_REQUIRED`)
- **Patches**: `patches/src/main/kotlin/app/morphe/patches/music/{ad,interaction,layout,misc,shared,video}/`
- **Version Gate**: `patches/src/main/kotlin/app/morphe/patches/music/misc/playservice/VersionCheckPatch.kt` (`versionCheckPatch`)
- **Settings**: `patches/src/main/kotlin/app/morphe/patches/music/misc/settings/SettingsPatch.kt` (`settingsPatch`, `PreferenceScreen`, `newIntent`)
- **Extension Wiring**: `patches/src/main/kotlin/app/morphe/patches/music/misc/extension/SharedExtensionPatch.kt` (`sharedExtensionPatch`, bundles `"music"` and `"shared-youtube"`)
- **Extension Code**:
  - Music-only: `extensions/music/src/main/java/app/morphe/extension/music/`
  - Shared YouTube/Music: `extensions/shared-youtube/library/src/main/java/app/morphe/extension/shared/`
- **English Strings**: `patches/src/main/resources/addresources/values/music/strings.xml` (or `values/shared-youtube/strings.xml`)

---

## Reusable Core YouTube Music Hooks

| Capability | Patch / Helper to Depend On | Notes |
| :--- | :--- | :--- |
| Proto default instance & parser helpers | `fixProtoLibraryPatch` (`shared/misc/fix/proto/FixProtoLibraryPatch.kt`) | Provides `protoDefaultInstance(type)` and `parseByteArrayMethodRef` when decoding obfuscated proto renderers |
| Litho component filtering | `lithoFilterPatch` (`music/misc/litho/filter/LithoFilterPatch.kt`) | Filters Litho elements in Music feeds/player |
| Litho node & proto parser | `treeNodeElementHookPatch` (`music/misc/litho/node/TreeNodeElementHookPatch.kt`), `elementProtoParserHookPatch` (`music/misc/proto/ElementProtoParserHookPatch.kt`) | Inspects/modifies rendered Litho trees and Elements protos |
| Player response hooks | `playerResponseMethodHookPatch` (`music/video/playerresponse/PlayerResponseMethodHookPatch.kt`) | Intercepts Music player responses |
| Track/video info & ExoPlayer | `videoInformationPatch` (`music/video/information/VideoInformationPatch.kt`) | Playback speed/pitch/quality/media track state + `addPatchInterface` |
| Auth header / account hooks | `authHookPatch` (`music/misc/auth/AuthHookPatch.kt`) | Captures request auth headers for Music API actions |
| Resource icons / layouts | `settingsResourcePatch` + `copyResources("settings", ...)` | Note Music strips horizontal category dividers in `values/styles.xml` and hides titles when menu icons are off |

---

## Music Settings Registration Patterns

- Most Music patches declare preferences via `PreferenceScreen.<SCREEN>.addPreferences(...)` (similar to YouTube):
  - `PreferenceScreen.GENERAL`, `PreferenceScreen.PLAYER`, `PreferenceScreen.MISCELLANEOUS`, etc., defined in `patches/src/main/kotlin/app/morphe/patches/music/misc/settings/SettingsPatch.kt`.
- Some feature-owned preference groups (such as video quality settings in `ModernVideoQualityMenuPatch.kt`) append via group references like:

```kotlin
settingsMenuVideoQualityGroup.add(
    SwitchPreference("morphe_music_modern_video_quality_menu", summary = true)
)
```

- Music intent trampolines route through `GoogleApiActivity` via `newIntent(...)` and rewrite fallback package names via `setOrGetFallbackPackageName(MUSIC_PACKAGE_NAME)`.
- Always call `it.clearMatch()` when modifying shared fingerprints like `SettingsHeadersOnCreatePreferencesFingerprint` that multiple patches inspect.
- Whenever logic applies to both YouTube and YouTube Music (e.g., `VideoEffects` / `GlassMenus` / `LithoColor`), move shared Java code to `extensions/shared-youtube/library` and shared Kotlin patch base code to `patches/src/main/kotlin/app/morphe/patches/shared/`.
