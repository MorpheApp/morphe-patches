# YouTube Core Patches Blueprint

Reference for creating and maintaining YouTube patches (`com.google.android.youtube`).

---

## Key Locations

- **Compatibility & Targets**: `patches/src/main/kotlin/app/morphe/patches/youtube/shared/Constants.kt` (`COMPATIBILITY_YOUTUBE`, `ApkFileType.APK_REQUIRED`)
- **Patches**: `patches/src/main/kotlin/app/morphe/patches/youtube/{ad,interaction,layout,misc,shared,video}/`
- **Version Gate**: `patches/src/main/kotlin/app/morphe/patches/youtube/misc/playservice/VersionCheckPatch.kt` (`versionCheckPatch`, `is_20_XX_or_greater`, `is_21_XX_or_greater`)
- **Settings**: `patches/src/main/kotlin/app/morphe/patches/youtube/misc/settings/SettingsPatch.kt` (`settingsPatch`, `PreferenceScreen`)
- **Extension Wiring**: `patches/src/main/kotlin/app/morphe/patches/youtube/misc/extension/SharedExtensionPatch.kt` (`sharedExtensionPatch`, bundles `"youtube"` and `"shared-youtube"`)
- **Extension Code**:
  - YouTube-only: `extensions/youtube/src/main/java/app/morphe/extension/youtube/`
  - Shared YouTube/Music: `extensions/shared-youtube/library/src/main/java/app/morphe/extension/shared/`
- **English Strings**: `patches/src/main/resources/addresources/values/youtube/strings.xml` (or `values/shared-youtube/strings.xml`)

---

## Reusable Core YouTube Hooks (Check Before Writing Custom Hooks)

| Capability | Patch / Helper to Depend On | Typical Usage |
| :--- | :--- | :--- |
| Litho component filtering | `lithoFilterPatch` (`youtube/misc/litho/filter/LithoFilterPatch.kt`) | Call `addLithoFilter(EXTENSION_FILTER)` to hide feed/player Litho components by identifier or buffer |
| Element proto parsing | `elementProtoParserHookPatch` (`youtube/misc/proto/ElementProtoParserHookPatch.kt`) | Call `hookElement("$EXTENSION_CLASS->onElementLoaded")` to inspect Elements proto payloads |
| Litho tree node inspection | `treeNodeElementHookPatch` (`youtube/misc/litho/node/TreeNodeElementHookPatch.kt`) | Inspect/modify rendered Litho node trees |
| Elements action routing | `commandRouterHookPatch` (`youtube/misc/commandrouter/CommandRouterHookPatch.kt`) | Intercept commands from Litho components via `CommandRouterExecuteCommandFingerprint` |
| Player video state & speed/seek | `videoInformationPatch` (`youtube/video/information/VideoInformationPatch.kt`) | Observe/control video ID, length, time, quality, speed, and ExoPlayer interfaces |
| Player state (`FULLSCREEN`, `MINIPLAYER`, etc.) | `playerTypeHookPatch` (`youtube/misc/playertype/PlayerTypeHookPatch.kt`) | Observe `PlayerType` transitions in extensions |
| Video ID hooks | `videoIdPatch` (`youtube/video/videoid/VideoIdPatch.kt`) | `hookVideoId`, `hookBackgroundPlayVideoId`, `hookPlayerResponseVideoId` |
| Player response protobuf hooks | `playerResponseMethodHookPatch` (`youtube/video/playerresponse/PlayerResponseMethodHookPatch.kt`) | Modify player requests/responses via `addPlayerResponseMethodHook(...)` |
| Flyout / player menu hooks | `flyoutPatch` (`youtube/layout/flyout/FlyoutPatch.kt`) | Add/modify items in player flyout menus |
| Player controller init | `videoInformationPatch` (`app.morphe.patches.youtube.video.information.onCreateHook`) | Register player-init hook via `onCreateHook(EXTENSION_CLASS, "initialize")` (passes `PlaybackController`) |
| Activity `onCreate` | `YouTubeActivityOnCreateFingerprint` (`app.morphe.patches.youtube.shared.YouTubeActivityOnCreateFingerprint`) | Register Activity/broadcast setup with `YouTubeActivityOnCreateFingerprint.method.addInstruction(0, ...)` (see `SettingsAssistantPatch.kt` / `HideStatusBarPatch.kt`) |

---

## Canonical Pattern: Patch + Settings + `VersionCheckPatch`

```kotlin
val myFeaturePatch = patch(
    name = "My YouTube feature",
    description = "Configures ... in YouTube.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        versionCheckPatch,
        videoInformationPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.PLAYER.addPreferences(
            SwitchPreference("morphe_my_youtube_feature", summary = true),
            ListPreference("morphe_my_youtube_mode"),
        )

        setExtensionIsPatchIncluded(EXTENSION_CLASS)

        val targetFingerprint = if (is_21_23_or_greater) {
            ModernFeatureFingerprint
        } else {
            LegacyFeatureFingerprint
        }
        // Hook targetFingerprint.method and/or attach addPatchInterface(...)
    }
}
```

- Always declare settings keys in `extensions/youtube/src/main/java/app/morphe/extension/youtube/settings/Settings.java` (matching preference keys) and add matching `<string>` entries to `patches/src/main/resources/addresources/values/youtube/strings.xml`.
- For player sheets or dialogs, reuse `SheetBottomDialog`, `CustomDialog.Builder`, `ThemeUtils`, and `Dim` instead of raw `AlertDialog` or hardcoded colors.
