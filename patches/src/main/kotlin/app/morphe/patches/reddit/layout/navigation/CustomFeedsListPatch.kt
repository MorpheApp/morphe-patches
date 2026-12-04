/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.navigation

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.reddit.misc.extension.sharedExtensionPatch
import app.morphe.patches.reddit.misc.version.is_2026_47_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableFieldReference

private const val EXTENSION_CUSTOM_FEED_CLASS =
    "Lapp/morphe/extension/reddit/patches/CustomFeedShortcut;"

private const val EXTENSION_CUSTOM_FEED_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/CustomFeedShortcut$CustomFeedInterface;"

private const val MULTIREDDIT_CLASS = "Lcom/reddit/domain/model/Multireddit;"

internal val customFeedsListPatch = patch {
    dependsOn(sharedExtensionPatch, versionCheckPatch)

    execute {
        if (is_2026_47_0_or_greater) {
            // Custom feeds the app loads are offered in the Custom feed picker and sidebar section.
            mutableClassDefBy(MULTIREDDIT_CLASS).apply {
                addPatchInterface(
                    EXTENSION_CUSTOM_FEED_INTERFACE,
                    "patch_getPath",
                    ImmutableFieldReference(MULTIREDDIT_CLASS, "path", "Ljava/lang/String;")
                )
                addPatchInterface(
                    EXTENSION_CUSTOM_FEED_INTERFACE,
                    "patch_getDisplayName",
                    ImmutableFieldReference(MULTIREDDIT_CLASS, "displayName", "Ljava/lang/String;")
                )
                addPatchInterface(
                    EXTENSION_CUSTOM_FEED_INTERFACE,
                    "patch_getIconUrl",
                    ImmutableFieldReference(MULTIREDDIT_CLASS, "iconUrl", "Ljava/lang/String;")
                )
            }

            listOf(MyCustomFeedsListFingerprint, MyAuthoredCustomFeedsListFingerprint).forEach {
                val listingMatch = it.instructionMatches.last()
                // The first listing constructor argument is the list of custom feeds.
                val feedsRegister = listingMatch.instruction.registersUsed[1]

                it.method.addInstructions(
                    listingMatch.index + 1,
                    "invoke-static/range { v$feedsRegister .. v$feedsRegister }, " +
                        "$EXTENSION_CUSTOM_FEED_CLASS->rememberFeeds(Ljava/util/List;)V"
                )
            }
        }
    }
}
