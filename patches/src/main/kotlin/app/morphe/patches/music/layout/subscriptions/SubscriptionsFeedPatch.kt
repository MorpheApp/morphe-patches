/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7098
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.layout.subscriptions

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.music.misc.browse.BrowseRequestCallsFingerprint
import app.morphe.patches.music.misc.browse.BrowseRequestFieldsFingerprint
import app.morphe.patches.music.misc.browse.EXTENSION_BROWSE_CLIENT_INTERFACE
import app.morphe.patches.music.misc.browse.browseClientPatch
import app.morphe.patches.music.misc.browse.browseResponseMessageField
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.shared.misc.fix.proto.fixProtoLibraryPatch
import app.morphe.patches.shared.misc.fix.proto.parseProtoWithRegistry

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/subscriptions/SubscriptionsFeedPatch;"
private const val ROWS_READER_INTERFACE =
    $$"Lapp/morphe/extension/music/patches/subscriptions/SubscriptionsFeedPatch$RowsReader;"

/**
 * Adds the page with what the subscribed artists published. The navigation bar has the button that opens it.
 */
internal val subscriptionsFeedPatch = patch(
    description = "Adds a page with the new videos and releases of the subscribed artists."
) {
    dependsOn(
        sharedExtensionPatch,
        fixProtoLibraryPatch,
        browseClientPatch
    )

    execute {
        val responseType = browseResponseMessageField.definingClass
        val messageType = browseResponseMessageField.type
        Fingerprint(definingClass = EXTENSION_CLASS, name = "createResponse").method.addInstructions(
            0,
            """
                ${parseProtoWithRegistry(messageType, "p0", "t0", "t1", "t0")}
                check-cast t0, $messageType
                new-instance t1, $responseType
                invoke-direct { t1, t0 }, $responseType-><init>($messageType)V
                return-object t1
            """
        )

        val readRowsMethod = ContinuationRowsReaderFingerprint.method
        val callbackMethod = ContinuationCallbackFingerprint.instructionMatches.single().methodReference
        Fingerprint(definingClass = EXTENSION_CLASS, name = "deliverRows").method.addInstructions(
            0,
            """
                check-cast p0, ${readRowsMethod.definingClass}
                invoke-virtual { p0, p2 }, $readRowsMethod
                check-cast p1, ${callbackMethod.definingClass}
                invoke-interface { p1, p2 }, $callbackMethod
                return-void
            """
        )

        // The reader of the rows has the list, which the extension refreshes if there are new rows.
        mutableClassDefBy(ListRowsReaderFingerprint.originalMethod.definingClass).addPatchInterface(
            ROWS_READER_INTERFACE,
            "patch_refreshList",
            """
                iget-object v0, p0, ${ListRowsReaderFingerprint.instructionMatches.first().fieldReference}
                invoke-virtual { v0 }, ${RefreshListFingerprint.originalMethod}
                return-void
            """
        )

        val (_, browseIdField, _, continuationField) = BrowseRequestFieldsFingerprint.instructionMatches

        // The app sends all requests for other rows of an open page here.
        ContinuationRequestFingerprint.let {
            it.method.addInstructions(
                it.instructionMatches.first().index + 1,
                """
                    iget-object t0, p1, ${continuationField.fieldReference}
                    invoke-static { p0, t0, p2, p3 }, $EXTENSION_CLASS->loadRows(${EXTENSION_BROWSE_CLIENT_INTERFACE}Ljava/lang/String;Ljava/lang/Object;Ljava/lang/Object;)Z
                    move-result t0
                    if-eqz t0, :send_request
                    return-void
                    :send_request
                    nop
                """
            )
        }

        // The app loads the page like a page of the server, also when the page is refreshed.
        BrowseRequestCallsFingerprint.instructionMatches.last().getMethodCalled().addInstructions(
            0,
            """
                iget-object t0, p1, ${browseIdField.fieldReference}
                invoke-static { p0, t0 }, $EXTENSION_CLASS->getPage(${EXTENSION_BROWSE_CLIENT_INTERFACE}Ljava/lang/String;)Lcom/google/common/util/concurrent/ListenableFuture;
                move-result-object t0
                if-eqz t0, :send_request
                return-object t0
                :send_request
                nop
            """
        )
    }
}
