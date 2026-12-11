/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4978
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.sidepanel

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_46_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_48_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.AccessFlags

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/PostSidePanelPatch;"

@Suppress("unused")
val postSidePanelPatch = patch(
    name = "Post side panel",
    description = "Adds options to open posts in a panel next to the feed on wide tablet screens, " +
        "or in a bottom sheet over the feed on narrower screens."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        // Show the post screen as a dialog or bottom sheet, which keeps the feed visible behind it.
        val dialogConstructor =
            (if (is_2026_48_0_or_greater) DialogPresentationFingerprint else DialogPresentationLegacyFingerprint)
                .instructionMatches.first().methodReference
        val sheetConstructor = BottomSheetPresentationFingerprint.instructionMatches.first().methodReference

        val (createPanelPresentation, createSheetPresentation) = PostDetailPresentationFingerprint.let {
            val createPanelPresentation = it.classDef.addMethod(
                name = "patch_createPanelPresentation",
                accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
                returnType = it.method.returnType,
                smali = """
                    new-instance v0, ${dialogConstructor.definingClass}
                    const/4 v1, 0x1 # Close when the backdrop is clicked.
                    const/4 v2, 0x0
                    const/16 v3, 0x1e # Default values for the other parameters.
                    invoke-direct { v0, v1, v2, v2, v3 }, $dialogConstructor
                    return-object v0
                """
            )

            val createSheetPresentation = it.classDef.addMethod(
                name = "patch_createSheetPresentation",
                accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
                returnType = it.method.returnType,
                smali = """
                    new-instance v0, ${sheetConstructor.definingClass}
                    const/4 v1, 0x1 # Close when the backdrop is clicked.
                    ${(2..10).joinToString("\n") { "const/4 v$it, 0x0" }}
                    # Default values for the other parameters. With these the backdrop leaves a gap above the sheet.
                    const/16 v11, 0x7ffe
                    invoke-direct/range { v0 .. v11 }, $sheetConstructor
                    return-object v0
                """
            )

            createPanelPresentation to createSheetPresentation
        }

        fun presentationHookSmali(useModalMethod: String) = """
            invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->$useModalMethod(Ljava/lang/Object;)Z
            move-result t0
            if-eqz t0, :full_screen
            invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->useSheet(Ljava/lang/Object;)Z
            move-result t0
            if-eqz t0, :panel
            invoke-static { }, $createSheetPresentation
            move-result-object t0
            return-object t0
            :panel
            invoke-static { }, $createPanelPresentation
            move-result-object t0
            return-object t0
            :full_screen
            nop
        """

        PostDetailPresentationFingerprint.method.addInstructions(0, presentationHookSmali("usePanel"))

        // Lay out the dialog as a panel or bottom sheet.
        ScreenCreateViewFingerprint.let {
            val screenRegister = it.instructionMatches[4].instruction.registersUsed.first()
            val returnMatch = it.instructionMatches.last()
            val viewRegister = returnMatch.instruction.registersUsed.first()
            if (screenRegister > 15 || viewRegister > 15) {
                throw PatchException("Registers out of range: v$screenRegister v$viewRegister")
            }

            it.method.addInstructionsAtControlFlowLabel(
                returnMatch.index,
                "invoke-static { v$screenRegister, v$viewRegister }, $EXTENSION_CLASS->" +
                        "onScreenViewCreated(Ljava/lang/Object;Landroid/view/View;)V"
            )
        }

        // The card transition expands the post to full screen, so open the panel or bottom sheet without it.
        val pushScreen = OpenPostFingerprint.instructionMatches.last().methodReference

        OpenPostWithTransitionFingerprint.method.addInstructions(
            0,
            """
                invoke-static/range { p3 .. p3 }, $EXTENSION_CLASS->usePanel(Ljava/lang/Object;)Z
                move-result v0
                if-eqz v0, :card_transition
                move-object/from16 v0, p1
                move-object/from16 v1, p3
                const/4 v2, 0x0
                invoke-static { v0, v1, v2 }, $pushScreen
                return-void
                :card_transition
                nop
            """
        )

        // The top bar profile button of "Hide navigation buttons" exists with 2026.46.0 and newer.
        if (is_2026_46_0_or_greater) {
            // Show the profile opened from the top bar profile button like a post.
            ProfileDetailsPresentationFingerprint.method.addInstructions(
                0,
                presentationHookSmali("useProfilePanel")
            )
        }

        // Screens pushed as the main screen open behind a panel or bottom sheet. Close a post
        // panel before the push, and open screens from the profile panel on top of it.
        ScreenPushFingerprint.let {
            val pushMatch = it.instructionMatches.last()
            val mainRegister = pushMatch.instruction.registersUsed.last()

            it.method.addInstructions(
                pushMatch.index,
                """
                    invoke-static/range { v$mainRegister .. v$mainRegister }, $EXTENSION_CLASS->pushAsMainScreen(Z)Z
                    move-result v$mainRegister
                """
            )
        }

        // Show the full-screen reply editor like the post or profile it is opened from,
        // so it opens on top of the panel or bottom sheet instead of behind it.
        CommentComposerPresentationFingerprint.method.addInstructions(
            0,
            presentationHookSmali("useComposerPanel")
        )

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
