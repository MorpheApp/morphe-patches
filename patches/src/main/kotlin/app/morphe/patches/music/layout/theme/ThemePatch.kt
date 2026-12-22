/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2524
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.music.layout.theme

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceFile
import app.morphe.patcher.patch.resourceXmlOrNull
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.playservice.is_9_30_or_greater
import app.morphe.patches.music.misc.playservice.versionCheckPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.music.shared.MusicActivityOnCreateFingerprint
import app.morphe.patches.shared.layout.theme.THEME_COLOR_EXTENSION_CLASS
import app.morphe.patches.shared.layout.theme.THEME_DEFAULT_COLOR_NAMES_DARK
import app.morphe.patches.shared.layout.theme.ThemeTextColors
import app.morphe.patches.shared.layout.theme.baseThemePatch
import app.morphe.patches.shared.layout.theme.baseThemeResourcePatch
import app.morphe.patches.shared.layout.theme.hookThemeFilter
import app.morphe.patches.shared.layout.theme.hookValueColors
import app.morphe.patches.shared.layout.theme.themeColorsPreference
import app.morphe.patches.shared.layout.theme.usePatchedThemeColor
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_CLASS = "Lapp/morphe/extension/music/patches/theme/ThemePatch;"

private const val HEADER_FADE_LAYOUT_CLASS =
    "app.morphe.extension.music.patches.theme.HeaderFadeLayout"

private const val DETAIL_PAGE_HEADER_LAYOUT = "res/layout/music_element_header.xml"

/**
 * The first frame of each animation of the play button, which aapt extracts from the animated vector.
 */
private val PLAY_BUTTON_VECTORS = listOf(
    "player_play_pause_vector_transition",
    "player_play_pause_vector_transition_delhi",
    "player_pause_play_vector_transition",
    "player_pause_play_vector_transition_delhi"
).map { $$"res/drawable/$$${it}__0.xml" }

private const val WHITE_BACK_ARROW = "@drawable/yt_outline_arrow_left_white_24"

private const val THEMED_BACK_ARROW_NAME = "morphe_theme_arrow_left"

private val BACK_ARROW_LAYOUTS = listOf(
    "res/layout/preference_activity.xml",
    "res/layout/two_pane_preference_activity.xml",
    "res/layout/browser_activity.xml",
    "res/layout/playlist_settings_editor_fragment.xml"
)

private val musicColorNamesDark = {
    THEME_DEFAULT_COLOR_NAMES_DARK + setOf(
        "yt_black_pure",
        "yt_black_pure_opacity80",
        "ytm_color_grey_11",
        "ytm_color_grey_12",
        "material_grey_800"
    )
}

/**
 * The header of a playlist, album or artist page ends in a translucent black, which is only
 * invisible while the app background is pure black.
 * https://github.com/MorpheApp/morphe-patches/issues/200
 */
private val headerFadeResourcePatch = patch(
    description = "Fades the header of a detail page into the app background."
) {
    execute {
        resourceXmlOrNull(DETAIL_PAGE_HEADER_LAYOUT)?.use { layout ->
            layout.elements()
                .filter { it.attribute("android:id") == "@id/elements_container" }
                .toList()
                .forEach { container ->
                    // The fade layout replaces the container, keeping its attributes but not its children.
                    container.removeChildren()
                    container.tag = HEADER_FADE_LAYOUT_CLASS
                }
        }
    }
}

/**
 * The play button of the miniplayer is drawn with the static white of the app, which no theme replaces,
 * and the back arrow of the settings is a white bitmap without a tint.
 */
private val iconColorResourcePatch = patch(
    description = "Gives the play button and the back arrow the text color of the app."
) {
    execute {
        PLAY_BUTTON_VECTORS.forEach { path ->
            resourceXmlOrNull(path)?.use { vector ->
                vector.elements("path")
                    .filter { it.attribute("android:fillColor")?.endsWith("ytStaticBrandWhite") == true }
                    .toList()
                    // The full player tints the same drawable dark over a circle of its own.
                    .forEach { it.setAttribute("android:fillColor", "@color/ytm_color_white") }
            }
        }

        resourceFile("res/drawable/$THEMED_BACK_ARROW_NAME.xml", false).writeText(
            """
                <?xml version="1.0" encoding="utf-8"?>
                <bitmap xmlns:android="http://schemas.android.com/apk/res/android"
                    android:src="$WHITE_BACK_ARROW"
                    android:tint="@color/ytm_color_white" />
            """.trimIndent()
        )

        BACK_ARROW_LAYOUTS.forEach { path ->
            resourceXmlOrNull(path)?.use { layout ->
                layout.elements()
                    .filter { it.attribute("app:navigationIcon") == WHITE_BACK_ARROW }
                    .toList()
                    .forEach { it.setAttribute("app:navigationIcon", "@drawable/$THEMED_BACK_ARROW_NAME") }
            }
        }
    }
}

val themePatch = baseThemePatch(
    extensionClassDescriptor = EXTENSION_CLASS,
    useModernLithoColorHook = {
        is_9_30_or_greater
    },
    block = {
        dependsOn(
            sharedExtensionPatch,
            settingsPatch,
            versionCheckPatch,
            baseThemeResourcePatch(
                colorNamesDark = musicColorNamesDark,
                // The red of the app is its brand, such as the logo, and not an accent.
                includeAccent = false,
                // Most text and icons take their color from these, which the value hooks do not reach.
                textColors = ThemeTextColors(
                    darkColors = setOf(
                        // The white of the interface, which the app keeps apart from the white over artwork.
                        "ytm_color_white",
                        "ytm_text_color_secondary",
                        "ytm_text_color_secondary_translucent",
                        "primary_text_default_material_dark",
                        "secondary_text_default_material_dark",
                        // The played part of the seekbar, which is white like the text.
                        "inline_time_bar_progress_color"
                    ),
                    darkStyleItems = mapOf(
                        "yt.sys.color.baseline.dark" to setOf(
                            "yt_sys_color_baseline_text_primary",
                            "yt_sys_color_baseline_text_secondary"
                        ),
                        // The tint of almost every icon of the app.
                        "Base.Theme.YouTubeMusic" to setOf("colorControlNormal"),
                        "Theme.YouTubeMusic" to setOf("colorControlNormal")
                    )
                ),
                // The theme of the launcher activity, which the system draws the splash with.
                splashScreenThemeParent = "@style/Theme.YouTubeMusic.Home"
            ),
            headerFadeResourcePatch,
            iconColorResourcePatch,
            lightThemePatch
        )

        compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)
    },

    executeBlock = {
        // The app has no light theme of its own, so its colors are inverted for one.
        hookThemeFilter(MusicActivityOnCreateFingerprint.method)

        // Text and icons the app colors with a plain white value.
        hookValueColors()

        // The splash screen is drawn by the system with the theme of the launcher activity, so
        // the activity is handed over as soon as it exists. A patched background color is
        // already a part of that theme, and no theme is generated to hand over.
        if (!usePatchedThemeColor) {
            MusicActivityOnCreateFingerprint.method.addInstruction(
                0,
                "invoke-static { p0 }, $THEME_COLOR_EXTENSION_CLASS" +
                        "->setSplashScreenTheme(Landroid/app/Activity;)V"
            )
        }

        // Color of the new content count of the top bar, which is red in the app and does
        // not go with a Material You background.
        TopBarNewContentCountFingerprint.let {
            it.method.apply {
                // Not the last match, which is the call that inflates the stub.
                val checkCastIndex = it.instructionMatches[2].index
                val stubRegister = getInstruction<OneRegisterInstruction>(checkCastIndex).registerA

                addInstruction(
                    checkCastIndex + 1,
                    "invoke-static { v$stubRegister }, $THEME_COLOR_EXTENSION_CLASS" +
                            "->onNewContentIndicator(Landroid/view/ViewStub;)V"
                )
            }
        }

        // The same button shows a dot when there is no count, and the dot is a view of the
        // layout instead of a stub, so it is colored as soon as the top bar creates it.
        TopBarNewContentDotFingerprint.let {
            it.method.apply {
                val moveResultIndex = it.instructionMatches[2].index
                val dotRegister = getInstruction<OneRegisterInstruction>(moveResultIndex).registerA

                addInstruction(
                    moveResultIndex + 1,
                    "invoke-static { v$dotRegister }, $THEME_COLOR_EXTENSION_CLASS" +
                            "->onNewContentIndicator(Landroid/view/View;)V"
                )
            }
        }

        PreferenceScreen.APPEARANCE.addPreferences(
            themeColorsPreference(summaryKey = "morphe_music_theme_colors_summary")
        )
    }
)
