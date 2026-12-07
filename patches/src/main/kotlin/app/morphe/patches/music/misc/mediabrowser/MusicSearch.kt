/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3852
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.mediabrowser

import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.addPatchInterface

private const val PHONE_SEARCH_CLIENT =
    $$"Lapp/morphe/extension/music/patches/MusicBrowserPatch$PhoneSearchClient;"
private const val PHONE_SEARCH_RESPONSE =
    $$"Lapp/morphe/extension/music/patches/MusicBrowserPatch$PhoneSearchResponse;"

/**
 * Lets the extension run Gemini and Android Auto searches even when the user
 * hasn't opened YouTube Music's Search screen on the phone.
 */
internal fun patchPhoneSearchClient() {
    val (createRequest, _, submit, policy, sender) = PhoneSearchSubmissionFingerprint.instructionMatches
    val clientClass = mutableClassDefBy(createRequest.methodReference.definingClass)

    // The Search screen passes a callback to receive results. Reuse the same response
    // converter with the method that returns a ListenableFuture so the extension can
    // handle the results itself and cancel the search when the query changes.
    val converter = searchResponseConverterFingerprint(submit.methodReference)
        .instructionMatches.single().fieldReference
    val search = searchFutureFingerprint(submit.methodReference, converter.type).originalMethod

    val requestFields = PhoneSearchRequestFingerprint.instructionMatches
    val queryField = requestFields[1].fieldReference
    val paramsField = requestFields[3].fieldReference
    val requestTypeField = requestFields.last().fieldReference
    val (_, catalog, _, uploads) = SearchRequestTypeFingerprint.instructionMatches

    clientClass.addPatchInterface(
        PHONE_SEARCH_CLIENT,
        "patch_search",
        """
            invoke-virtual { p0 }, ${createRequest.methodReference}
            move-result-object v1
            iput-object p1, v1, $queryField
            iput-object p3, v1, $paramsField
            if-eqz p2, :catalog
            sget-object v0, ${uploads.fieldReference}
            goto :search_type
            :catalog
            sget-object v0, ${catalog.fieldReference}
            :search_type
            iput-object v0, v1, $requestTypeField
            invoke-virtual { p0 }, ${policy.methodReference}
            move-result-object v4
            iget-object v0, p0, ${sender.fieldReference}
            sget-object v2, $converter
            move-object v3, p4
            invoke-virtual/range { v0 .. v4 }, $search
            move-result-object v0
            return-object v0
        """
    )

    val responseConstructor = searchResponseDecoderFingerprint(sender.fieldReference.type)
        .instructionMatches.last().methodReference
    val responseClass = mutableClassDefBy(responseConstructor.definingClass)
    val responseMessageType = responseConstructor.parameterTypes.single().toString()
    val responseMessageField = responseClass.instanceFields.single { it.type == responseMessageType }
    responseClass.addPatchInterface(PHONE_SEARCH_RESPONSE, "patch_getResponse", responseMessageField)
    hookMusicBrowserServiceDependency(
        clientClass.type, PHONE_SEARCH_CLIENT,
        "$MUSIC_BROWSER_EXTENSION_CLASS->setPhoneSearchClient($PHONE_SEARCH_CLIENT)V",
    )
}
