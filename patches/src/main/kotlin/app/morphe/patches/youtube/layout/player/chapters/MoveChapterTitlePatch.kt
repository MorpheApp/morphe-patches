/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7343
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.player.chapters

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.listDecodableFiles
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.layout.hide.general.HideTimeBarChapterTitleFingerprint
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.fix.videoactionbar.LandscapeFullscreenPivotFeatureFlagFingerprint
import app.morphe.patches.youtube.misc.fix.videoactionbar.PortraitFullscreenPivotFeatureFlagFingerprint
import app.morphe.patches.youtube.misc.playservice.is_21_49_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.util.insertLiteralOverride
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import java.util.logging.Logger

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/MoveChapterTitlePatch;"
private const val ANCHOR_ID = "@+id/morphe_chapter_title_anchor"

@Suppress("unused")
val moveChapterTitlePatch = patch(
    name = "Move chapter title",
    description = "Adds options to move the player chapter title in portrait and landscape.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        versionCheckPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.PLAYER_COMPONENTS.addPreferences(
            SwitchPreference("morphe_move_chapter_title_above_timestamp", summary = true),
            ListPreference("morphe_chapter_title_landscape_position"),
            SwitchPreference("morphe_swap_chapter_title_quick_actions", summary = true),
            SwitchPreference("morphe_wrap_chapter_title_beside_actions", summary = true),
            SwitchPreference("morphe_adaptive_chapter_title_size", summary = true),
            SwitchPreference("morphe_maximize_chapter_title_height", summary = true),
        )

        var patchedLayoutCount = 0
        listDecodableFiles("res/layout*/*.xml")
            .filter { it.substringAfterLast('/').contains("bottom_ui_container") }
            .sorted()
            .forEach { path ->
                resourceXml(path).use { layout ->
                    val chapterContainer = layout.elementByAttributeOrNull(
                        "android:id",
                        "@id/time_bar_chapter_title_container"
                    ) ?: return@use
                    val timestampsContainer = layout.elementByAttributeOrNull(
                        "android:id",
                        "@id/timestamps_container"
                    ) ?: return@use

                    val parent = chapterContainer.parent ?: return@use
                    // Skip alternate layouts where timestamps_container is nested inside another container
                    // (e.g. aligned at the bottom-right next to the fullscreen button).
                    if (parent !== timestampsContainer.parent) return@use

                    val constraintAttr = chapterContainer.attributeNames.firstOrNull {
                        it.endsWith(":layout_constraintLeft_toLeftOf") ||
                            it.endsWith(":layout_constraintStart_toStartOf") ||
                            it.endsWith(":layout_constraintBottom_toTopOf") ||
                            it.endsWith(":layout_constraintBottom_toBottomOf")
                    } ?: return@use
                    val nsPrefix = constraintAttr.substringBefore(':')
                    val usesStartEnd = chapterContainer.attributeNames.any {
                        it.endsWith(":layout_constraintStart_toStartOf") ||
                            it.endsWith(":layout_constraintEnd_toStartOf")
                    }
                    val goneBottomMargin = timestampsContainer.attribute("android:layout_marginBottom")
                        ?: timestampsContainer.attribute("android:layout_marginVertical")
                        ?: timestampsContainer.attribute("android:paddingBottom")

                    // Keep a hidden Space carrying native ConstraintLayout.LayoutParams compiled by
                    // the app so runtime toggling swaps constraints without obfuscated field reflection.
                    // The app requires that all views of the layout have an id.
                    parent.insertChild(chapterContainer.index + 1, "Space") {
                        setAttribute("android:id", ANCHOR_ID)
                        setAttribute("android:layout_width", "0dp")
                        setAttribute("android:layout_height", "wrap_content")
                        setAttribute("android:visibility", "gone")
                        setAttribute("$nsPrefix:layout_constraintBottom_toTopOf", "@id/timestamps_container")
                        if (usesStartEnd) {
                            setAttribute("$nsPrefix:layout_constraintStart_toStartOf", "parent")
                            setAttribute("$nsPrefix:layout_constraintEnd_toEndOf", "parent")
                        } else {
                            setAttribute("$nsPrefix:layout_constraintLeft_toLeftOf", "parent")
                            setAttribute("$nsPrefix:layout_constraintRight_toRightOf", "parent")
                        }
                        if (!goneBottomMargin.isNullOrEmpty()) {
                            setAttribute("$nsPrefix:layout_goneMarginBottom", goneBottomMargin)
                        }
                    }
                    patchedLayoutCount++
                }
            }

        if (patchedLayoutCount == 0) {
            Logger.getLogger(this::class.java.name)
                .warning("No compatible bottom_ui_container layout found for Move chapter title.")
        }

        HideTimeBarChapterTitleFingerprint.let {
            it.clearMatch()
            it.method.apply {
                val index = it.instructionMatches.last().index
                val register = getInstruction<OneRegisterInstruction>(index).registerA

                addInstruction(
                    index + 1,
                    "invoke-static { v$register }, $EXTENSION_CLASS->moveChapterTitle(Landroid/view/View;)V"
                )
            }
        }

        if (is_21_49_or_greater) {
            listOf(
                PortraitFullscreenPivotFeatureFlagFingerprint to "useFullscreenPivot",
                LandscapeFullscreenPivotFeatureFlagFingerprint to "useLandscapeFullscreenPivot"
            ).forEach { (fingerprint, methodName) ->
                fingerprint.method.insertLiteralOverride(
                    fingerprint.instructionMatches.first().index,
                    "$EXTENSION_CLASS->$methodName(Z)Z"
                )
            }
        }
    }
}
