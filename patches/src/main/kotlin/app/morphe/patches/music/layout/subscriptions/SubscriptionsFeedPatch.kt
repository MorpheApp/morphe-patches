/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7098
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.layout.subscriptions

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.getReference
import app.morphe.patches.music.interaction.jam.implementsType
import app.morphe.patches.music.misc.androidauto.PhoneBrowseContinuationFingerprint
import app.morphe.patches.music.misc.androidauto.PhoneBrowseRequestCallsFingerprint
import app.morphe.patches.music.misc.androidauto.PhoneBrowseResponseTabsFingerprint
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.shared.misc.fix.proto.fixProtoLibraryPatch
import app.morphe.patches.shared.misc.fix.proto.parseProtoWithRegistry
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/subscriptions/SubscriptionsFeedPatch;"
private const val BROWSE_CLIENT_INTERFACE =
    $$"Lapp/morphe/extension/music/patches/subscriptions/SubscriptionsFeedPatch$BrowseClient;"
private const val ROWS_READER_INTERFACE =
    $$"Lapp/morphe/extension/music/patches/subscriptions/SubscriptionsFeedPatch$RowsReader;"
private const val CLIENT_RESPONSE_INTERFACE =
    $$"Lapp/morphe/extension/music/patches/subscriptions/SubscriptionsFeedPatch$ClientResponse;"

/**
 * Adds the page with what the subscribed artists published. The navigation bar has the button that opens it.
 */
internal val subscriptionsFeedPatch = patch(
    description = "Adds a page with the new videos and releases of the subscribed artists."
) {
    dependsOn(
        sharedExtensionPatch,
        fixProtoLibraryPatch
    )

    execute {
        val (createRequestMethod, setBrowseIdMethod, initializeTrackingMethod, sendRequestMethod) =
            PhoneBrowseRequestCallsFingerprint.instructionMatches.mapNotNull {
                it.instruction.getReference<MethodReference>()
            }
        val continuationField = PhoneBrowseContinuationFingerprint.instructionMatches.last().fieldReference

        mutableClassDefBy(createRequestMethod.definingClass).apply {
            fun addRequestMethod(name: String, setPage: String) = addPatchInterface(
                BROWSE_CLIENT_INTERFACE,
                name,
                """
                    invoke-virtual { p0 }, $createRequestMethod
                    move-result-object v0
                    $setPage
                    invoke-virtual { v0 }, $initializeTrackingMethod
                    invoke-virtual { p0, v0, p2 }, $sendRequestMethod
                    move-result-object v0
                    return-object v0
                """
            )

            addRequestMethod("patch_requestPage", "invoke-virtual { v0, p1 }, $setBrowseIdMethod")
            addRequestMethod("patch_requestNextPage", "iput-object p1, v0, $continuationField")
        }

        val responseClass = mutableClassDefBy(PhoneBrowseResponseTabsFingerprint.originalMethod.definingClass)
        val responseMessageField = PhoneBrowseResponseTabsFingerprint.originalMethod.instructions
            .mapNotNull { it.getReference<FieldReference>() }
            .filter { it.definingClass == responseClass.type }
            .distinct()
            .single { implementsType(it.type, "Lcom/google/protobuf/MessageLite;") }
        responseClass.addPatchInterface(CLIENT_RESPONSE_INTERFACE, "patch_getMessage", responseMessageField)

        val messageType = responseMessageField.type
        Fingerprint(definingClass = EXTENSION_CLASS, name = "createResponse").method.addInstructions(
            0,
            """
                ${parseProtoWithRegistry(messageType, "p0", "t0", "t1", "t0")}
                check-cast t0, $messageType
                new-instance t1, ${responseClass.type}
                invoke-direct { t1, t0 }, ${responseClass.type}-><init>($messageType)V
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

        // The app sends all requests for other rows of an open page here.
        ContinuationRequestFingerprint.let {
            it.method.addInstructions(
                it.instructionMatches.first().index + 1,
                """
                    iget-object t0, p1, $continuationField
                    invoke-static { p0, t0, p2, p3 }, $EXTENSION_CLASS->loadRows(${BROWSE_CLIENT_INTERFACE}Ljava/lang/String;Ljava/lang/Object;Ljava/lang/Object;)Z
                    move-result t0
                    if-eqz t0, :send_request
                    return-void
                    :send_request
                    nop
                """
            )
        }

        // The app loads the page like a page of the server, also when the page is refreshed.
        val browseIdField = BrowseRequestIdFingerprint.instructionMatches[1].fieldReference
        PhoneBrowseRequestCallsFingerprint.instructionMatches.last().getMethodCalled().addInstructions(
            0,
            """
                iget-object t0, p1, $browseIdField
                invoke-static { p0, t0 }, $EXTENSION_CLASS->getPage(${BROWSE_CLIENT_INTERFACE}Ljava/lang/String;)Lcom/google/common/util/concurrent/ListenableFuture;
                move-result-object t0
                if-eqz t0, :send_request
                return-object t0
                :send_request
                nop
            """
        )
    }
}
