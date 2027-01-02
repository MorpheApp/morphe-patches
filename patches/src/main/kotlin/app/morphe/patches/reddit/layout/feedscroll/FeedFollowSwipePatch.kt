/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7234
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.feedscroll

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.validate
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.reddit.layout.volumekeys.PostDetailPagerPageSelectedFingerprint
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_40_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import java.util.logging.Logger

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/FeedFollowSwipePatch;"
private const val OPENED_POST_PROVIDER_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/FeedFollowSwipePatch$OpenedPostProvider;"
private const val POST_PAGE_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/FeedFollowSwipePatch$PostPage;"

@Suppress("unused")
val feedFollowSwipePatch = patch(
    name = "Feed follows swiped posts",
    description = "Adds an option to show the last viewed post in the feed after swiping between posts, " +
        "instead of the post that was opened first. This patch works with Reddit 2026.40.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        if (!is_2026_40_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).info(
                "'Feed follows swiped posts' does not work with Reddit 2026.39.0 and earlier"
            )
        }
        val commitMatches = FeedStateCommitFingerprint.instructionMatches
        val flowField = commitMatches[0].fieldReference
        val wrapperField = commitMatches[1].fieldReference
        val emitMethod = commitMatches[2].methodReference
        val wrapperType = wrapperField.type

        // Write the wrapper field directly so Keep feed position's early return in the setter is bypassed.
        RememberOpenedPostFingerprint.classDef.apply {
            addPatchInterface(
                OPENED_POST_PROVIDER_INTERFACE,
                "patch_setOpenedPost",
                """
                    new-instance v0, $wrapperType
                    invoke-direct { v0, p1 }, $wrapperType-><init>(Ljava/lang/String;)V
                    iput-object v0, p0, $wrapperField
                    return-void
                """
            )
            addPatchInterface(
                OPENED_POST_PROVIDER_INTERFACE,
                "patch_applyOpenedPost",
                """
                    iget-object v0, p0, $flowField
                    iget-object v1, p0, $wrapperField
                    invoke-virtual { v0, v1 }, $emitMethod
                    return-void
                """
            )
        }

        PostDetailPageToStringFingerprint.let {
            it.classDef.addPatchInterface(
                POST_PAGE_INTERFACE,
                "patch_getBasePostId",
                it.instructionMatches.last().fieldReference
            )
        }

        PostDetailPagerConstructorFingerprint.let {
            it.method.addInstructions(
                it.instructionMatches.first().index + 1,
                "invoke-static { p0, p1 }, $EXTENSION_CLASS->onPagerCreated(Ljava/lang/Object;Landroid/os/Bundle;)V"
            )
        }

        PostDetailPagerPageSelectedFingerprint.let {
            val linkIdMatch = it.instructionMatches[1]
            val pageMatch = it.instructionMatches[2]
            val linkIdRegister = linkIdMatch.getInstruction<TwoRegisterInstruction>().registerA
            val pageRegister = pageMatch.getInstruction<TwoRegisterInstruction>().registerA

            if (validate) {
                check(pageMatch.fieldReference.type == PostDetailPageToStringFingerprint.originalClassDef.type) {
                    "Unexpected page model type: ${pageMatch.fieldReference.type}"
                }
            }

            it.method.addInstructions(
                linkIdMatch.index + 1,
                "invoke-static { p0, v$pageRegister, v$linkIdRegister }, " +
                    "$EXTENSION_CLASS->onPageSelected(Ljava/lang/Object;${POST_PAGE_INTERFACE}" +
                    "Ljava/lang/String;)V"
            )
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }

    finalize {
        if (!is_2026_40_0_or_greater) return@finalize

        // Runs in finalize so it is before the early return of "Keep feed position".
        RememberOpenedPostFingerprint.method.addInstructions(
            0,
            "invoke-static { p0, p1 }, $EXTENSION_CLASS->onPostOpened(${OPENED_POST_PROVIDER_INTERFACE}Ljava/lang/String;)V"
        )
    }
}
