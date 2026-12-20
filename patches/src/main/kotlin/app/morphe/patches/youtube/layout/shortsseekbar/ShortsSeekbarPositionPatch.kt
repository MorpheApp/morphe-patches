/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.layout.shortsseekbar

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.intOption
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/liquidglass/ShortsSeekbarPositionPatch;"

internal object InlineTimeBarWrapperOnLayoutFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/apps/youtube/app/common/player/overlay/InlineTimeBarWrapper;",
    name = "onLayout",
    returnType = "V",
    parameters = listOf("Z", "I", "I", "I", "I")
)

private val yOffsetDpOption = intOption(
    key = "yOffsetDp",
    default = 24,
    title = "Shorts seekbar default offset (dp)",
    description = "Default starting offset from the bottom for the Shorts seekbar (draggable anywhere on Y-axis in Settings)."
)

@Suppress("unused")
val shortsSeekbarPositionPatch = patch(
    name = "Shorts seekbar position",
    description = "Lets you drag the default YouTube Shorts seekbar anywhere along the Y-axis with side margins and full-screen Shorts.",
    default = false
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    yOffsetDpOption()

    execute {
        val offsetDp by yOffsetDpOption
        val clampedOffset = (offsetDp ?: 24).coerceIn(0, 100)

        PreferenceScreen.SHORTS_PLAYER.addPreferences(
            NonInteractivePreference(
                key = "morphe_shorts_seekbar_position",
                tag = "app.morphe.extension.youtube.settings.preference.ShortsSeekbarPositionPreference",
                selectable = true
            )
        )

        InlineTimeBarWrapperOnLayoutFingerprint.method.addInstructions(
            0,
            """
                const/16 t0, $clampedOffset
                invoke-static { t0 }, $EXTENSION_CLASS->setDefaultYOffsetDp(I)V
                invoke-static { p0 }, $EXTENSION_CLASS->onInlineTimeBarWrapperLayout(Landroid/view/ViewGroup;)V
            """
        )
    }

    finalize {
        classDefByOrNull("Lapp/morphe/extension/youtube/patches/NavigationBarPatch;")?.let { cls ->
            val mutable = mutableClassDefBy(cls)
            mutable.methods.firstOrNull {
                it.name == "setShortsPlayerBottomInset" &&
                    it.parameterTypes == listOf("Landroid/view/View;")
            }?.addInstructions(
                0,
                """
                    invoke-static { p0 }, $EXTENSION_CLASS->shouldSkipShortsBottomInset(Landroid/view/View;)Z
                    move-result t0
                    if-eqz t0, :proceed
                    return-void
                    :proceed
                    nop
                """
            )
            mutable.methods.firstOrNull {
                it.name == "getShortsPlayerBottomRoom" &&
                    it.parameterTypes == listOf("I")
            }?.addInstructions(
                0,
                """
                    invoke-static { }, $EXTENSION_CLASS->shouldZeroShortsBottomRoom()Z
                    move-result t0
                    if-eqz t0, :proceed
                    const/4 t0, 0x0
                    return t0
                    :proceed
                    nop
                """
            )
        }

        classDefByOrNull("Lapp/morphe/extension/youtube/patches/components/ShortsFilter;")?.let { cls ->
            mutableClassDefBy(cls).methods.firstOrNull {
                it.name == "getNavigationBarHeight" &&
                    it.parameterTypes == listOf("I")
            }?.addInstructions(
                0,
                """
                    invoke-static { }, $EXTENSION_CLASS->shouldZeroShortsBottomRoom()Z
                    move-result t0
                    if-eqz t0, :proceed
                    const/4 t0, 0x0
                    return t0
                    :proceed
                    nop
                """
            )
        }
    }
}
