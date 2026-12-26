/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4963
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.interaction.postimages

import app.morphe.patches.youtube.interaction.feedactions.FeedComponentHostTouchFingerprint
import app.morphe.patches.youtube.misc.litho.rendernext.renderNextHookPatch
import app.morphe.patches.youtube.misc.litho.rendernext.hookRenderNextTouch
import app.morphe.patches.youtube.misc.litho.rendernext.hookTouch
import app.morphe.patches.shared.misc.litho.relayout.lithoRelayoutPatch
import app.morphe.patches.shared.misc.litho.relayout.LithoTextMountFingerprint
import app.morphe.patches.shared.misc.litho.relayout.LithoTextDrawableDrawFingerprint
import app.morphe.patches.youtube.interaction.posttranslate.ComponentHostGetTextContentFingerprint
import app.morphe.patcher.util.addPatchInterface
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.methodCall
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patches.youtube.misc.commandrouter.commandRouterHookPatch
import app.morphe.patches.youtube.misc.commandrouter.CommandRouterExecuteCommandFingerprint
import app.morphe.patches.youtube.misc.commandrouter.AccountScopedCommandRouterExecuteCommandFingerprint
import app.morphe.patches.all.misc.resources.addResourcesPatch
import app.morphe.patches.shared.misc.proto.hookElement
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.proto.elementProtoParserHookPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/OpenPostImagesFullscreenPatch;"

// Litho's text measurement builds the layout whose height sizes the feed card.
private object FeedTextMeasureFingerprint : Fingerprint(
    isStatic = true,
    returnType = "Landroid/text/Layout;",
    parameters = listOf(
        "L", "I", "Landroid/text/TextUtils\$TruncateAt;", "Z", "I", "F", "F", "F", "I",
        "Ljava/lang/CharSequence;", "Landroid/content/res/ColorStateList;", "I", "I", "F", "I",
        "Landroid/graphics/Typeface;", "I", "L", "F", "I",
    ),
    filters = listOf(methodCall(returnType = "Landroid/text/Layout;", parameters = emptyList())),
)

@Suppress("unused")
val openPostImagesFullscreenPatch = patch(
    name = "Open post images in fullscreen",
    description = "Adds options for fullscreen post images, inline feed text and community navigation.",
) {
    dependsOn(
        sharedExtensionPatch,
        commandRouterHookPatch,
        settingsPatch,
        addResourcesPatch,
        elementProtoParserHookPatch,
        renderNextHookPatch,
        lithoRelayoutPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.FEED_POSTS.addPreferences(
            SwitchPreference("morphe_open_post_images_fullscreen", summary = true),
            SwitchPreference("morphe_disable_post_card_community_navigation", summary = true),
            SwitchPreference("morphe_expand_feed_post_text", summary = true),
            SwitchPreference("morphe_show_full_feed_post_text", summary = true),
        )

        // The element of a post includes the command its images run when tapped.
        hookElement("$EXTENSION_CLASS->onElementLoaded")
        val textTouch = "Lapp/morphe/extension/youtube/patches/FeedPostTextExpansion;->onTouch(Landroid/view/ViewGroup;Landroid/view/MotionEvent;)Z"
        FeedComponentHostTouchFingerprint.method.hookTouch(textTouch)
        hookRenderNextTouch(textTouch)
        FeedTextMeasureFingerprint.matchAll().single().method.addInstructions(0, """
            move-object/from16 v0, p9
            move/from16 v1, p4
            invoke-static { v0, v1 }, Lapp/morphe/extension/youtube/patches/FeedPostTextExpansion;->measureLines(Ljava/lang/CharSequence;I)I
            move-result v0
            move/16 p4, v0
        """)
        ComponentHostGetTextContentFingerprint.let {
            val matches = it.instructionMatches
            val ensure = matches[0].methodReference
            val items = matches[1].fieldReference
            val size = matches[2].methodReference
            val valueAt = matches[3].methodReference
            val content = matches[4].fieldReference
            it.classDef.addPatchInterface(
                "Lapp/morphe/extension/youtube/patches/FeedPostTextExpansion\$MountedHost;",
                "patch_getFeedContents",
                """
                    invoke-virtual { p0 }, $ensure
                    iget-object v0, p0, $items
                    invoke-virtual { v0 }, $size
                    move-result v1
                    new-instance v2, Ljava/util/ArrayList;
                    invoke-direct { v2, v1 }, Ljava/util/ArrayList;-><init>(I)V
                    const/4 v3, 0x0
                    :loop
                    if-ge v3, v1, :done
                    invoke-virtual { v0, v3 }, $valueAt
                    move-result-object v4
                    check-cast v4, ${content.definingClass}
                    iget-object v4, v4, $content
                    invoke-interface { v2, v4 }, Ljava/util/List;->add(Ljava/lang/Object;)Z
                    add-int/lit8 v3, v3, 0x1
                    goto :loop
                    :done
                    return-object v2
                """
            )
        }
        val textField = LithoTextDrawableDrawFingerprint.instructionMatches.first().fieldReference
        LithoTextDrawableDrawFingerprint.classDef.apply {
            val drawableInterface = "Lapp/morphe/extension/youtube/patches/FeedPostTextExpansion\$DrawableLayout;"
            addPatchInterface(drawableInterface, "patch_getFeedLayout", textField)
            addPatchInterface(drawableInterface, "patch_setFeedLayout", textField)
        }
        LithoTextMountFingerprint.let {
            val index = it.instructionMatches.last().index
            val instruction = it.method.getInstruction<TwoRegisterInstruction>(index)
            it.method.addInstruction(index + 1,
                "invoke-static { v${instruction.registerB}, v${instruction.registerA} }, " +
                "Lapp/morphe/extension/youtube/patches/FeedPostTextExpansion;->onTextMounted(Landroid/graphics/drawable/Drawable;Ljava/lang/CharSequence;)V")
        }

        for (method in listOf(CommandRouterExecuteCommandFingerprint.method,
                AccountScopedCommandRouterExecuteCommandFingerprint.method)) {
            method.addInstructions(0, """
                invoke-static { p1, p2 }, $EXTENSION_CLASS->onNestedCommand(Lcom/google/protobuf/MessageLite;Ljava/util/Map;)Z
                move-result v0
                if-eqz v0, :run_original_post_command
                return-void
                :run_original_post_command
                nop
            """)
        }

    }
}
