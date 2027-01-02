/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7098
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.browse

import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.getReference
import app.morphe.patches.music.interaction.jam.implementsType
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

internal const val EXTENSION_BROWSE_CLIENT_INTERFACE =
    "Lapp/morphe/extension/music/shared/BrowseClient;"
private const val EXTENSION_BROWSE_RESPONSE_INTERFACE =
    $$"Lapp/morphe/extension/music/shared/BrowseClient$Response;"

/**
 * The field of the browse response that has the message of the server.
 * Set after [browseClientPatch] has executed.
 */
internal lateinit var browseResponseMessageField: FieldReference
    private set

/**
 * Lets the extension request pages with the client of the app, by browse ID (the page ID of YouTube Music)
 * or continuation token.
 */
internal val browseClientPatch = patch(
    description = "Lets the extension request pages with the client of the app."
) {
    dependsOn(sharedExtensionPatch)

    execute {
        val (createRequestMethod, setBrowseIdMethod, initializeTrackingMethod, sendRequestMethod) =
            BrowseRequestCallsFingerprint.instructionMatches.mapNotNull {
                it.instruction.getReference<MethodReference>()
            }
        val continuationField = BrowseRequestFieldsFingerprint.instructionMatches.last().fieldReference

        mutableClassDefBy(createRequestMethod.definingClass).apply {
            addPatchInterface(
                EXTENSION_BROWSE_CLIENT_INTERFACE,
                "patch_requestBrowse",
                """
                    invoke-virtual { p0 }, $createRequestMethod
                    move-result-object v0
                    invoke-virtual { v0, p1 }, $setBrowseIdMethod
                    invoke-virtual { v0 }, $initializeTrackingMethod
                    invoke-virtual { p0, v0, p2 }, $sendRequestMethod
                    move-result-object v0
                    return-object v0
                """
            )
            addPatchInterface(
                EXTENSION_BROWSE_CLIENT_INTERFACE,
                "patch_requestBrowseContinuation",
                """
                    invoke-virtual { p0 }, $createRequestMethod
                    move-result-object v0
                    iput-object p1, v0, $continuationField
                    invoke-virtual { v0 }, $initializeTrackingMethod
                    invoke-virtual { p0, v0, p2 }, $sendRequestMethod
                    move-result-object v0
                    return-object v0
                """
            )
        }

        val responseClass = mutableClassDefBy(BrowseResponseTabsFingerprint.originalMethod.definingClass)
        browseResponseMessageField = BrowseResponseTabsFingerprint.originalMethod.instructions
            .mapNotNull { it.getReference<FieldReference>() }
            .filter { it.definingClass == responseClass.type }
            .distinct()
            .single { implementsType(it.type, "Lcom/google/protobuf/MessageLite;") }
        responseClass.addPatchInterface(
            EXTENSION_BROWSE_RESPONSE_INTERFACE,
            "patch_getResponse",
            browseResponseMessageField
        )
    }
}
