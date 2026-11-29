/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5582
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.repostdownload

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.findFreeRegister
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patches.reddit.layout.collapseall.ActionBarActionConstructorFingerprint
import app.morphe.patches.reddit.layout.postbuttons.ActionBarActionToStringFingerprint
import app.morphe.patches.reddit.layout.postbuttons.ActionBarButtonFingerprint
import app.morphe.patches.reddit.layout.postbuttons.PostFooterFingerprint
import app.morphe.patches.reddit.misc.downloadall.ShareActionDownloadMediaFingerprint
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_44_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import java.util.logging.Logger

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/RepostButtonDownloadPatch;"
private const val EXTENSION_ACTION_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/RepostButtonDownloadPatch$ActionBarAction;"
private const val EXTENSION_LINK_LOADER_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/RepostButtonDownloadPatch$ShareSheetLinkLoader;"
private const val EXTENSION_SHARE_ACTION_HANDLER_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/RepostButtonDownloadPatch$ShareActionHandler;"

@Suppress("unused")
val repostButtonDownloadPatch = patch(
    name = "Repost button downloads",
    description = "Adds an option to turn the Repost button below posts into a Download button. " +
            "This patch works with Reddit 2026.44.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        if (!is_2026_44_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).warning(
                "'Repost button downloads' does not work with Reddit 2026.43.0 and earlier"
            )
        }

        hookActionBar()

        hookShareSheet()

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}

/**
 * Replaces the repost button of post action bars with a download button, which runs the share click.
 */
private fun hookActionBar() {
    ActionBarActionConstructorFingerprint.let {
        it.classDef.apply {
            addPatchInterface(
                EXTENSION_ACTION_INTERFACE,
                "patch_getOnClick",
                it.instructionMatches.first().fieldReference
            )

            // Action: no label, default modifier, enabled.
            addPatchInterface(
                EXTENSION_ACTION_INTERFACE,
                "patch_newDownloadAction",
                """
                    new-instance v0, ${it.method.definingClass}
                    move-object v1, p1
                    const/4 v2, 0x0
                    const/4 v3, 0x0
                    const/4 v4, 0x1
                    move-object v5, p2
                    check-cast v5, Lkotlin/jvm/functions/Function0;
                    const-wide/16 v6, 0x0
                    const/4 v8, 0x6
                    invoke-direct/range { v0 .. v8 }, ${it.method}
                    return-object v0
                """
            )
        }
    }

    // All post action bars call the same composable, which comments also use but without a repost button.
    // Parameters: vote state, comment, modifier, appearance, repost, share, mod, composer, flags.
    val actionType = ActionBarActionToStringFingerprint.originalClassDef.type
    PostFooterFingerprint.instructionMatches.last().getMethodCalled().addInstructions(
        0,
        """
            invoke-static/range { p4 .. p5 }, $EXTENSION_CLASS->getRepostButton(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;
            move-result-object p4
            check-cast p4, $actionType
        """
    )

    // The download icon in the style of the other buttons, outlined or filled. The style is read
    // without a composable call, as this runs before the button starts its restart group.
    val iconStyleMatches = IconStyleFingerprint.instructionMatches
    val consumeMethod = iconStyleMatches[1].methodReference
    val outlinedIcon = OutlinedDownloadIconFingerprint.instructionMatches.last().fieldReference
    val filledIcon = FilledDownloadIconFingerprint.instructionMatches.last().fieldReference
    val getDownloadIconMethod = ImmutableMethod(
        ActionBarButtonFingerprint.classDef.type,
        "patch_getDownloadIcon",
        listOf(ImmutableMethodParameter(IconStyleFingerprint.method.parameterTypes.first().toString(), null, null)),
        outlinedIcon.type,
        AccessFlags.PRIVATE.value or AccessFlags.STATIC.value,
        null,
        null,
        MutableMethodImplementation(3)
    ).toMutable().apply {
        addInstructionsWithLabels(
            0,
            """
                check-cast p0, ${consumeMethod.definingClass}
                sget-object v0, ${iconStyleMatches[0].fieldReference}
                invoke-virtual { p0, v0 }, $consumeMethod
                move-result-object v0
                sget-object v1, $ICON_STYLE_CLASS->Filled:$ICON_STYLE_CLASS
                if-ne v0, v1, :outlined
                sget-object v0, $filledIcon
                return-object v0
                :outlined
                sget-object v0, $outlinedIcon
                return-object v0
            """
        )
    }
    ActionBarButtonFingerprint.classDef.methods.add(getDownloadIconMethod)

    // Parameters: action, icon, appearance, modifier, ..., composer, flags.
    ActionBarButtonFingerprint.method.apply {
        val register = findFreeRegister(0)

        addInstructionsWithLabels(
            0,
            """
                invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->isDownloadAction(Ljava/lang/Object;)Z
                move-result v$register
                if-eqz v$register, :keep_icon
                invoke-static/range { p7 .. p7 }, $getDownloadIconMethod
                move-result-object p1
                :keep_icon
                nop
            """
        )
    }
}

/**
 * Runs the Download action of the share sheet once it has loaded the post, if a download button was clicked.
 */
private fun hookShareSheet() {
    ShareSheetLoadLinkEndFingerprint.let {
        val eventHandlerField = it.instructionMatches.first().fieldReference
        val shareActionHandlerField =
            ShareSheetEventHandlerConstructorFingerprint.instructionMatches.first().fieldReference

        it.classDef.addPatchInterface(
            EXTENSION_LINK_LOADER_INTERFACE,
            "patch_getShareActionHandler",
            """
                iget-object v0, p0, $eventHandlerField
                iget-object v0, v0, $shareActionHandlerField
                return-object v0
            """
        )

        it.method.addInstruction(
            it.instructionMatches.last().index,
            "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->" +
                    "onShareSheetLinkLoaded($EXTENSION_LINK_LOADER_INTERFACE)V"
        )
    }

    ShareActionDownloadMediaFingerprint.let {
        it.classDef.apply {
            // Own name, so this patch and 'Download all from gallery' can both be included.
            addPatchInterface(
                EXTENSION_SHARE_ACTION_HANDLER_INTERFACE,
                "patch_launchMediaDownload",
                it.instructionMatches[1].methodReference
            )

            // The share action handler is in the package of the package-private coroutine class.
            val constructor = DownloadMediaConstructorFingerprint.method
            val nullArguments = List(constructor.parameterTypes.size - 1) { "v1" }.joinToString()
            addPatchInterface(
                EXTENSION_SHARE_ACTION_HANDLER_INTERFACE,
                "patch_newDownloadMedia",
                """
                    new-instance v0, ${constructor.definingClass}
                    const/4 v1, 0x0
                    invoke-direct { v0, p0, $nullArguments }, $constructor
                    return-object v0
                """
            )
        }
    }
}
