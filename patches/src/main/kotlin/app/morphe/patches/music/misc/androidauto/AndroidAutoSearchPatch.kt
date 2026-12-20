/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3852
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.androidauto

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.validate
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.getReference
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

private const val SEARCH_PATCH_CLASS =
    "Lapp/morphe/extension/music/patches/AndroidAutoSearchPatch;"
private const val PHONE_SEARCH_CLIENT =
    $$"Lapp/morphe/extension/music/patches/AndroidAutoSearchPatch$PhoneSearchClient;"
private const val PHONE_SEARCH_RESPONSE =
    $$"Lapp/morphe/extension/music/patches/AndroidAutoSearchPatch$PhoneSearchResponse;"
private const val SEARCH_REQUEST =
    $$"Lapp/morphe/extension/music/patches/AndroidAutoSearchPatch$SearchRequest;"
private const val FUTURE = "Lcom/google/common/util/concurrent/ListenableFuture;"

// region Phone search client and responses

/**
 * Lets Android Auto search YouTube Music without opening the Search screen on the phone.
 */
internal fun patchSearch() {
    val (createRequest, _, submitSearch, getSearchPolicy, requestSender) =
        PhoneSearchSubmissionFingerprint.instructionMatches
    val clientClass = mutableClassDefBy(createRequest.methodReference.definingClass)
    val senderField = requestSender.fieldReference
    val submitMethod = submitSearch.methodReference
    val responseConverter = searchResponseConverterFingerprint(submitMethod)
        .instructionMatches.single().fieldReference
    val searchMethod = searchWithFutureFingerprint(submitMethod, responseConverter.type).originalMethod
    if (validate) {
        check(getSearchPolicy.methodReference.returnType == submitMethod.parameterTypes.last().toString()) {
            "Unexpected phone search policy getter"
        }
        check(senderField.definingClass == clientClass.type) { "Unexpected phone search sender field" }
    }

    val (queryField, paramsField, requestTypeField) = PhoneSearchRequestFingerprint.instructionMatches
        .mapNotNull { it.instruction.getReference<FieldReference>() }
    val (_, musicType, _, uploadsType) = SearchRequestTypeFingerprint.instructionMatches

    clientClass.addPatchInterface(
        PHONE_SEARCH_CLIENT,
        "patch_search",
        """
            invoke-virtual { p0 }, ${createRequest.methodReference}
            move-result-object v1
            iput-object p1, v1, $queryField
            iput-object p3, v1, $paramsField
            if-eqz p2, :music
            sget-object v0, ${uploadsType.fieldReference}
            goto :search_type
            :music
            sget-object v0, ${musicType.fieldReference}
            :search_type
            iput-object v0, v1, $requestTypeField
            invoke-virtual { p0 }, ${getSearchPolicy.methodReference}
            move-result-object v4
            iget-object v0, p0, $senderField
            sget-object v2, $responseConverter
            move-object v3, p4
            invoke-virtual/range { v0 .. v4 }, $searchMethod
            move-result-object v0
            return-object v0
        """
    )

    val responseConstructor = searchResponseDecoderFingerprint(senderField.type)
        .instructionMatches.last().methodReference
    val responseClass = mutableClassDefBy(responseConstructor.definingClass)
    val responseMessageType = responseConstructor.parameterTypes.single().toString()
    val responseMessageField = responseClass.instanceFields.single { it.type == responseMessageType }
    responseClass.addPatchInterface(PHONE_SEARCH_RESPONSE, "patch_getResponse", responseMessageField)

    // MusicBrowserService starts before Android Auto can submit its first query.
    hookMusicBrowserServiceDependency(
        clientClass.type, PHONE_SEARCH_CLIENT,
        "$SEARCH_PATCH_CLASS->setPhoneSearchClient($PHONE_SEARCH_CLIENT)V",
    )
    hookSearchRequests()
}

// endregion

// region Android Auto search requests

/**
 * Replaces the online search after YouTube Music checks the requesting app.
 * Offline searches still use the local Library.
 */
private fun hookSearchRequests() {
    val deliverSearchResultsMethod = SearchResultDeliveryFingerprint.method
    val searchRequestClass = mutableClassDefBy(deliverSearchResultsMethod.definingClass)
    val queryField = searchRequestClass.instanceFields.single { it.type == "Ljava/lang/String;" }
    searchRequestClass.addPatchInterface(SEARCH_REQUEST, "patch_query", queryField)
    searchRequestClass.addPatchInterface(
        SEARCH_REQUEST,
        "patch_deliverSearchResults",
        deliverSearchResultsMethod
    )

    SearchRequestHandlerFingerprint.apply {
        val (_, onlineSearch, _, offlineResult) = instructionMatches
        val offlineResultsRegister = offlineResult.getInstruction<OneRegisterInstruction>().registerA
        method.addInstruction(
            offlineResult.index + 1,
            "invoke-static { p1, v$offlineResultsRegister }, " +
                    "$SEARCH_PATCH_CLASS->onOfflineSearch($SEARCH_REQUEST$FUTURE)V"
        )

        // Some branches jump straight to the online search. They must run the hook too.
        method.addInstructionsAtControlFlowLabel(onlineSearch.index, """
            invoke-static { p1 }, $SEARCH_PATCH_CLASS->handleSearch($SEARCH_REQUEST)Z
            move-result t0
            if-eqz t0, :native_search
            return-void
            :native_search
            nop
        """)
        method.addInstruction(0, "invoke-static { p1 }, $SEARCH_PATCH_CLASS->onSearchRequest($SEARCH_REQUEST)V")
    }
}

// endregion
