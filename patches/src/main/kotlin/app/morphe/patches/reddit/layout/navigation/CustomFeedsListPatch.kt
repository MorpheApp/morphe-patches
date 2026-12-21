/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.navigation

import app.morphe.patcher.Fingerprint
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

/**
 * Passes the custom feeds the app loads for the signed-in user to the extension.
 * Used by the start page, the Custom feed navigation bar button and the Custom Feeds sidebar section.
 */
internal val customFeedsListPatch = patch {
    dependsOn(sharedExtensionPatch, versionCheckPatch)

    execute {
        mutableClassDefBy(MULTIREDDIT_CLASS).apply {
            listOf(
                "patch_getPath" to "path",
                "patch_getDisplayName" to "displayName",
                "patch_getIconUrl" to "iconUrl"
            ).forEach { (methodName, fieldName) ->
                addPatchInterface(
                    EXTENSION_CUSTOM_FEED_INTERFACE,
                    methodName,
                    ImmutableFieldReference(MULTIREDDIT_CLASS, fieldName, "Ljava/lang/String;")
                )
            }
        }

        fun hookFeedList(fingerprint: Fingerprint, extensionMethod: String) {
            val listingMatch = fingerprint.instructionMatches.last()
            // The first listing constructor argument is the list of custom feeds.
            val feedsRegister = listingMatch.instruction.registersUsed[1]

            fingerprint.method.addInstructions(
                listingMatch.index + 1,
                "invoke-static { v$feedsRegister }, " +
                        "$EXTENSION_CUSTOM_FEED_CLASS->$extensionMethod(Ljava/util/List;)V"
            )
        }

        hookFeedList(MyCustomFeedsListFingerprint, "rememberAllFeeds")
        // Only the navigation shortcut uses the separate list of feeds the user created.
        if (is_2026_47_0_or_greater) {
            hookFeedList(MyAuthoredCustomFeedsListFingerprint, "rememberFeeds")
        }
    }
}
