/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3341
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.androidauto

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.cloneParameters
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.registersUsed
import app.morphe.patcher.util.returnEarly
import app.morphe.patches.music.misc.mediabrowser.MUSIC_BROWSER_SERVICE_CLASS
import app.morphe.patches.music.misc.mediabrowser.MusicBrowserServiceOnCreateFingerprint
import app.morphe.patches.music.misc.mediabrowser.musicBrowserPatch
import app.morphe.patches.music.misc.playservice.is_9_20_or_greater
import app.morphe.patches.music.misc.playservice.is_9_41_or_greater
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.util.toPublicAccessFlags
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/AndroidAutoPatch;"
private const val BROWSE_REQUEST =
    $$"Lapp/morphe/extension/music/patches/AndroidAutoPatch$BrowseRequest;"
private const val BROWSE_CACHE =
    $$"Lapp/morphe/extension/music/patches/AndroidAutoPatch$BrowseCache;"
private const val FOLDER_RELOAD =
    $$"Lapp/morphe/extension/music/patches/AndroidAutoPatch$FolderReload;"
private const val MEDIA_ITEM_EXTRAS =
    $$"Lapp/morphe/extension/music/patches/AndroidAutoPatch$MediaItemExtras;"

// Constructor calls pass the MediaDescriptionCompat instance before the media ID and title.
private const val MEDIA_DESCRIPTION_MEDIA_ID_REGISTER_OFFSET = 1
private const val MEDIA_DESCRIPTION_TITLE_REGISTER_OFFSET = 2

/**
 * Reuses YTM's phone requests and playback commands for Home, Library, and search in Android Auto.
 * Keeps native podcast folders in a Podcasts tab and refreshes folders after Library changes.
 */
val androidAutoPatch = patch(
    name = "Android Auto",
    description = "Bypasses certificate checks and restores YouTube Music Home recommendations, Library collections, and podcasts in Android Auto.",
) {
    dependsOn(
        musicBrowserPatch,
        settingsPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        // region Bypass certificate checks
        CheckCertificateFingerprint.method.returnEarly(true)

        // Devices with real Google Play services installed alongside microG crash inside
        // the Dynamite-based Google signature verifier (IllegalStateException:
        // "Missing DynamiteApplicationContext") before the fingerprint check above is
        // even evaluated.  Report "not Google-signed" immediately, without touching
        // Dynamite; authorization still succeeds via the fingerprint patch above.
        IsGoogleSignedFingerprint.method.returnEarly(false)
        // endregion

        AssistantBrowseUiModeFingerprint.let {
            val result = it.instructionMatches.last()
            val register = result.getInstruction<OneRegisterInstruction>().registerA
            it.method.addInstructions(
                result.index + 1,
                """
                    invoke-static { v$register }, $EXTENSION_CLASS->getAssistantBrowseUiMode(I)I
                    move-result v$register
                """
            )
        }

        if (is_9_41_or_greater) {
            // A missing MediaStore ID produces an invalid album art URI that stops Downloads from loading.
            // Return null so YTM uses its default artwork.
            DeviceFileArtworkUriFingerprint.method.addInstructions(
                0,
                """
                    if-nez p0, :resume
                    const/4 v0, 0x0
                    return-object v0
                    :resume
                    nop
                """
            )
        }

        MusicBrowserServiceOnCreateFingerprint.method.addInstruction(
            0, "invoke-static {}, $EXTENSION_CLASS->onMusicBrowserServiceCreated()V"
        )
        hookPlaylistsTitleMediaIds()
        patchBrowseRequests()
        patchFolderRefresh()
        hookSearchRequests()
        patchSettingsTab()
    }
}

// region Identify the Playlists folder in Android Auto's Library

/** The Playlists folder has no fixed media ID, so recognize it by its translated title. */
private fun hookPlaylistsTitleMediaIds() {
    BuildMediaItemFingerprint.let {
        it.method.apply {
            // Capture the Playlists folder ID and title regardless of which branch creates it.
            it.instructionMatches.reversed().forEach { match ->
                val instructionStartRegister = match.getInstruction<RegisterRangeInstruction>().startRegister

                val mediaIdRegister = instructionStartRegister + MEDIA_DESCRIPTION_MEDIA_ID_REGISTER_OFFSET
                val titleRegister = instructionStartRegister + MEDIA_DESCRIPTION_TITLE_REGISTER_OFFSET

                addInstruction(
                    match.index,
                    "invoke-static/range { v$mediaIdRegister .. v$titleRegister }, " +
                            "$EXTENSION_CLASS->rememberPlaylistsTitleMatch(Ljava/lang/String;Ljava/lang/CharSequence;)V"
                )
            }
        }
    }
}

// endregion

// region Android Auto requests

private fun patchBrowseRequests() {
    addMediaItemExtrasInterface()
    addBrowseRequestInterface()

    val handler = BrowseRequestHandlerFingerprint.method
    patchPendingRootFetch(handler)
    // When the patch handles a page request, skip YTM's handler to avoid returning two results.
    handler.addInstructions(
        0,
        """
            invoke-static { p1 }, $EXTENSION_CLASS->handleBrowseRequest($BROWSE_REQUEST)Z
            move-result v0
            if-eqz v0, :resume
            return-void
            :resume
            nop
        """
    )
}

/** Lets the extension read YTM's promotion flag, which is in the extras of a media item's description. */
private fun addMediaItemExtrasInterface() {
    val itemClass = mutableClassDefBy($$"Landroid/support/v4/media/MediaBrowserCompat$MediaItem;")
    val descriptionType = "Landroid/support/v4/media/MediaDescriptionCompat;"
    val descriptionField = itemClass.instanceFields.single { it.type == descriptionType }
    val extrasField = classDefBy(descriptionType).instanceFields.single { it.type == "Landroid/os/Bundle;" }
    itemClass.addPatchInterface(
        MEDIA_ITEM_EXTRAS,
        "patch_getExtras",
        """
            iget-object p0, p0, $descriptionField
            iget-object p0, p0, $extrasField
            return-object p0
        """
    )
}

/**
 * A root request asks YTM which tabs to show in Android Auto, such as Home and Library.
 * At startup, Android Auto can open two browse connections, each requesting the same tabs.
 * Queue the later request so it doesn't get an empty list while YTM is still loading the tabs.
 */
private fun patchPendingRootFetch(handler: MutableMethod) {
    val (containsKey, moveResult, cacheBranch) = BrowseRequestHandlerFingerprint.instructionMatches
    val (map, client) = containsKey.instruction.registersUsed
    val result = moveResult.getInstruction<OneRegisterInstruction>().registerA
    handler.addInstructions(cacheBranch.index, """
        if-gez v$result, :resume
        return-void
        :resume
        nop
    """)
    val checkRootFetch = "$EXTENSION_CLASS->checkRootFetch(Ljava/util/Map;Ljava/lang/Object;$BROWSE_REQUEST$BROWSE_CACHE)I"
    handler.replaceInstruction(containsKey.index, "invoke-static { v$map, v$client, p1, p0 }, $checkRootFetch")

    CachedBrowseFingerprint.apply {
        classDef.addPatchInterface(BROWSE_CACHE, "patch_sendCachedRoot", method)
    }

    // YTM overwrites p0 during delivery, so preserve the fetch object for finishRootFetch.
    val delivery = RootLoadedFingerprint.instructionMatches.last().getMethodCalled().cloneParameters()
    delivery.addInstructionsAtControlFlowLabel(delivery.instructions.lastIndex,
        "invoke-static { p0 }, $EXTENSION_CLASS->finishRootFetch(Ljava/lang/Object;)V")
}

private fun addBrowseRequestInterface() {
    val (holder, mediaId) = SendEmptyMediaItemsFingerprint.instructionMatches
    val requestedMediaIdField = mediaId.fieldReference
    skipCustomMediaIdDecoding(requestedMediaIdField)

    val requestClass = DeliverBrowseItemsFingerprint.classDef
    val deliverItemsMethod = DeliverBrowseItemsFingerprint.method
    requestClass.addPatchInterface(
        BROWSE_REQUEST,
        "patch_getRequestedMediaId",
        """
            iget-object p0, p0, ${holder.fieldReference}
            iget-object p0, p0, $requestedMediaIdField
            return-object p0
        """
    )

    requestClass.addPatchInterface(
        BROWSE_REQUEST,
        "patch_deliverBrowseItems",
        """
            const/4 v0, 0x0
            invoke-virtual { p0, p1, v0 }, $deliverItemsMethod
            return-void
        """
    )
    hookBrowseResults(deliverItemsMethod)
}

/**
 * YTM cannot parse our custom media IDs; it logs a warning and returns null.
 * Skip that failed parse and return the same result.
 */
private fun skipCustomMediaIdDecoding(requestedMediaIdField: FieldReference) {
    val decodedMediaIdMethod = decodedMediaIdFingerprint(requestedMediaIdField.definingClass).method
    decodedMediaIdMethod.addInstructions(
        0,
        """
            iget-object v0, p0, $requestedMediaIdField
            invoke-static { v0 }, $EXTENSION_CLASS->isCustomMediaId(Ljava/lang/String;)Z
            move-result v0
            if-eqz v0, :resume
            const/4 v0, 0x0
            return-object v0
            :resume
            nop
        """
    )
}

// endregion

// region Android Auto connections and folder refresh

/** Reloads Android Auto folders after successful Library changes. */
private fun patchFolderRefresh() {
    // Android Auto requests folder updates through MediaBrowserServiceCompat.
    // MediaBrowserService.notifyChildrenChanged does not reach that connection, so refresh through the compat service.
    val serviceSuperclass = classDefBy(MUSIC_BROWSER_SERVICE_CLASS).superclass
        ?: throw PatchException("Could not resolve MusicBrowserService's superclass")
    val baseServiceType = classDefBy(serviceSuperclass).superclass
        ?: throw PatchException("Could not resolve the browser service base class above $serviceSuperclass")
    val reloadFingerprint = mediaBrowserReloadFingerprint(baseServiceType)

    addRequestConnectionGetter(reloadFingerprint.originalMethod)
    addFolderReload(baseServiceType, reloadFingerprint.method)

    // YTM reuses the connection register for its subscriptions map after the null check.
    removeSubscriptionFingerprint(reloadFingerprint.originalMethod.parameterTypes[1].toString()).apply {
        val (_, mediaId, connected) = instructionMatches
        val connection = connected.getInstruction<OneRegisterInstruction>().registerA
        val id = mediaId.getInstruction<TwoRegisterInstruction>().registerA
        method.addInstruction(
            connected.index,
            "invoke-static { v$connection, v$id }, $EXTENSION_CLASS->onFolderClosed(Ljava/lang/Object;Ljava/lang/Object;)V"
        )
    }
    hookLibraryChangeCompletion()
}

/** Identifies the Android Auto connection so refreshes target the right folder subscription. */
private fun addRequestConnectionGetter(reloadMethod: Method) {
    val connectionType = reloadMethod.parameterTypes[1].toString()
    // YTM passes the Android Auto connection to the object that delivers the folder's contents.
    val folderResultConstructor = reloadMethod.instructions.asSequence()
        .mapNotNull { instruction -> instruction.getReference<MethodReference>() }
        .distinct()
        .single { method ->
            method.name == "<init>" && connectionType in method.parameterTypes
        }
    val folderResultClass = mutableClassDefBy(folderResultConstructor.definingClass)
    val resultConnectionField = folderResultClass.fields.single { field ->
        field.type == connectionType
    }

    val requestClass = DeliverBrowseItemsFingerprint.classDef
    // The request can hold other result types; check for the result object that stores the Android Auto connection.
    val resultBaseType = folderResultClass.superclass
        ?: throw PatchException("Could not resolve the Android Auto folder result base class")
    val requestResultField = requestClass.fields.single { field ->
        field.type == resultBaseType
    }

    folderResultClass.accessFlags = folderResultClass.accessFlags.toPublicAccessFlags()
    resultConnectionField.accessFlags = resultConnectionField.accessFlags.toPublicAccessFlags()
    requestClass.addPatchInterface(
        BROWSE_REQUEST,
        "patch_getBrowserConnection",
        """
            iget-object v0, p0, $requestResultField
            instance-of v1, v0, ${folderResultClass.type}
            if-eqz v1, :unknown_connection
            check-cast v0, ${folderResultClass.type}
            iget-object v0, v0, $resultConnectionField
            return-object v0
            :unknown_connection
            # Without the connection, the patch cannot tell whether two requests update the same Android Auto folder.
            const/4 v0, 0x0
            return-object v0
        """
    )
}

/** Retains folder subscriptions so Library changes can reload them on the current Auto connection. */
private fun addFolderReload(
    baseServiceType: String,
    reloadMethod: MutableMethod,
) {
    val baseServiceClass = mutableClassDefBy(baseServiceType)
    baseServiceClass.addPatchInterface(
        FOLDER_RELOAD,
        "patch_reloadFolder",
        reloadMethod
    )
    val rememberSubscriptionMethod = "$EXTENSION_CLASS->rememberSubscription(" +
            FOLDER_RELOAD +
            "Ljava/lang/String;Ljava/lang/Object;)Z"
    reloadMethod.addInstructions(
        0,
        """
            invoke-static { p0, p1, p2 }, $rememberSubscriptionMethod
            move-result t0
            if-eqz t0, :load
            return-void
            :load
            nop
        """
    )
}

/** Refreshes Android Auto when a successful request changes the Library. */
private fun hookLibraryChangeCompletion() {
    val requestBaseType = LibraryChangeRequestFingerprint.originalClassDef.superclass
        ?: throw PatchException("Could not resolve the Library request base class")
    val endpointOwnerType = classDefBy(requestBaseType).superclass
        ?: throw PatchException("Could not resolve the request endpoint's declaring class")

    // Callback and future requests both clear their serialized body after a successful response.
    val completionMethods = RequestSuccessCallbackFingerprint.matchAll()
        .map { match -> match.instructionMatches.first().methodReference }
        .distinct()
    completionMethods.forEach { completionReference ->
        val completionMethod = requestCompletionFingerprint(completionReference).method
        val requestDataClass = classDefBy(completionMethod.definingClass)
        val requestField = requestDataClass.instanceFields.single { field -> field.type == requestBaseType }
        // Read the endpoint field used to build the request URL, rather than its obfuscated name.
        val endpointField = requestUrlFingerprint(requestDataClass.type, endpointOwnerType)
            .instructionMatches.first().fieldReference
        completionMethod.addInstructions(
            0,
            """
                iget-object v0, p0, $requestField
                iget-object v0, v0, $endpointField
                invoke-static { v0 }, $EXTENSION_CLASS->onRequestSucceeded(Ljava/lang/String;)V
            """
        )
    }
}

// endregion

// region Android Auto browse results

/** Adds Podcasts and applies Home and Library layout changes before results reach Android Auto. */
private fun hookBrowseResults(deliverItemsMethod: MutableMethod) {
    // YTM 9.15 lacks the size guard used by later versions; oversized results otherwise leave Auto loading.
    val sizeLimitInstructions = if (is_9_20_or_greater) "" else """
            invoke-static { p1 }, $EXTENSION_CLASS->limitBrowseItems(Ljava/util/List;)Ljava/util/List;
            move-result-object p1
        """

    val handleBrowseResultMethod = "$EXTENSION_CLASS->handleBrowseResult(" +
            BROWSE_REQUEST +
            "Ljava/util/List;)Ljava/util/List;"

    val loadHomeMethod = "$EXTENSION_CLASS->loadHome(" +
        BROWSE_REQUEST + "Ljava/util/List;)Z"
    deliverItemsMethod.addInstructions(
        0,
        """
            invoke-static { p0, p1 }, $handleBrowseResultMethod
            move-result-object p1
            invoke-static { p0, p1 }, $loadHomeMethod
            move-result t0
            if-eqz t0, :native_delivery
            return-void
            :native_delivery
            $sizeLimitInstructions
            nop
        """
    )
}

// endregion
