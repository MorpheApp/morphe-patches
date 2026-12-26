/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4963
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.interaction.postimages

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patches.all.misc.resources.addResourcesPatch
import app.morphe.patches.shared.misc.litho.relayout.lithoRelayoutPatch
import app.morphe.patches.shared.misc.proto.hookElement
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.textcomponent.hookLithoSpannableString
import app.morphe.patches.shared.misc.textcomponent.lithoSpannableStringPatch
import app.morphe.patches.youtube.interaction.feedactions.FeedComponentHostTouchFingerprint
import app.morphe.patches.youtube.misc.commandrouter.AccountScopedCommandRouterExecuteCommandFingerprint
import app.morphe.patches.youtube.misc.commandrouter.CommandRouterExecuteCommandFingerprint
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.litho.rendernext.hookRenderNextTouch
import app.morphe.patches.youtube.misc.litho.rendernext.hookTouch
import app.morphe.patches.youtube.misc.litho.rendernext.renderNextHookPatch
import app.morphe.patches.youtube.misc.litho.text.lithoTextDrawablePatch
import app.morphe.patches.youtube.misc.proto.elementProtoParserHookPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/OpenPostImagesFullscreenPatch;"

private const val EXTENSION_SHELF_POSTS_CLASS =
    "Lapp/morphe/extension/youtube/patches/CommunityShelfPostsPatch;"

@Suppress("unused")
val openPostImagesFullscreenPatch = patch(
    name = "Open post images in fullscreen",
    description = "Adds options to open the images of posts in fullscreen, to show the full text of the posts " +
            "of community shelves, and to disable opening the community by tapping these posts.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        addResourcesPatch,
        elementProtoParserHookPatch,
        lithoSpannableStringPatch,
        lithoTextDrawablePatch,
        lithoRelayoutPatch,
        renderNextHookPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.FEED_POSTS.addPreferences(
            SwitchPreference("morphe_open_post_images_fullscreen", summary = true),
            SwitchPreference("morphe_show_full_feed_post_text", summary = true),
            SwitchPreference("morphe_expand_feed_post_text", summary = true),
            SwitchPreference("morphe_disable_post_card_community_navigation", summary = true),
        )

        // The element of a post includes the command its images run when tapped.
        hookElement("$EXTENSION_CLASS->onElementLoaded")

        // The posts of a community shelf show a few lines of their text, and cannot expand it.
        hookElement("$EXTENSION_SHELF_POSTS_CLASS->onElementLoaded")
        hookLithoSpannableString(EXTENSION_SHELF_POSTS_CLASS)

        // The most lines are read where the text is measured, and again where it is cut off.
        arrayOf(
            LithoTextMeasureFingerprint,
            LithoTextBoundsFingerprint
        ).forEach {
            val (textMatch, maxLinesMatch) = it.instructionMatches

            it.method.apply {
                val index = maxLinesMatch.index
                val instruction = getInstruction<TwoRegisterInstruction>(index)
                val maxLinesRegister = instruction.registerA

                addInstructions(
                    index + 1,
                    """
                        iget-object t0, v${instruction.registerB}, ${textMatch.fieldReference}
                        invoke-static { t0, v$maxLinesRegister }, $EXTENSION_SHELF_POSTS_CLASS->getTextMaxLines(Ljava/lang/CharSequence;I)I
                        move-result v$maxLinesRegister
                    """
                )
            }
        }

        // Finds what is tapped, as the whole post runs the same command when tapped.
        val onTouch = "$EXTENSION_SHELF_POSTS_CLASS->onHostTouch(Landroid/view/ViewGroup;Landroid/view/MotionEvent;)Z"
        FeedComponentHostTouchFingerprint.method.hookTouch(onTouch)
        hookRenderNextTouch(onTouch)

        arrayOf(
            CommandRouterExecuteCommandFingerprint,
            AccountScopedCommandRouterExecuteCommandFingerprint
        ).forEach {
            it.method.addInstructions(
                0,
                """
                    invoke-static { p1, p2 }, $EXTENSION_SHELF_POSTS_CLASS->onCommand(Lcom/google/protobuf/MessageLite;Ljava/util/Map;)Z
                    move-result t0
                    if-eqz t0, :run_command
                    return-void
                    :run_command
                    nop
                """
            )
        }
    }
}
