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
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.registersUsed
import app.morphe.patcher.util.returnEarly
import app.morphe.patches.music.interaction.jam.decode
import app.morphe.patches.music.interaction.jam.implementsType
import app.morphe.patches.music.interaction.jam.resolveProto
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.playservice.is_9_20_or_greater
import app.morphe.patches.music.misc.playservice.is_9_41_or_greater
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.util.cloneMutable
import app.morphe.util.indexOfFirstInstruction
import app.morphe.util.toPublicAccessFlags
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/AndroidAutoPatch;"
private const val PHONE_BROWSE_CLIENT =
    $$"Lapp/morphe/extension/music/patches/AndroidAutoPatch$PhoneBrowseClient;"
private const val PHONE_BROWSE_RESPONSE =
    $$"Lapp/morphe/extension/music/patches/AndroidAutoPatch$PhoneBrowseResponse;"
private const val PHONE_BROWSE_TAB =
    $$"Lapp/morphe/extension/music/patches/AndroidAutoPatch$PhoneBrowseTab;"
private const val GRID_RENDERER =
    $$"Lapp/morphe/extension/music/patches/AndroidAutoPatch$GridRenderer;"
private const val BROWSE_REQUEST =
    $$"Lapp/morphe/extension/music/patches/AndroidAutoPatch$BrowseRequest;"
private const val BROWSE_CACHE =
    $$"Lapp/morphe/extension/music/patches/AndroidAutoPatch$BrowseCache;"
private const val FOLDER_RELOAD =
    $$"Lapp/morphe/extension/music/patches/AndroidAutoPatch$FolderReload;"
private const val PHONE_BROWSE_ITEM =
    $$"Lapp/morphe/extension/music/patches/AndroidAutoPatch$PhoneBrowseItem;"
private const val MEDIA_ITEM_EXTRAS =
    $$"Lapp/morphe/extension/music/patches/AndroidAutoPatch$MediaItemExtras;"
private const val MUSIC_BROWSER_SERVICE_CLASS =
    "Lcom/google/android/apps/youtube/music/mediabrowser/MusicBrowserService;"

// Constructor calls pass the MediaDescriptionCompat instance before the media ID and title.
private const val MEDIA_DESCRIPTION_MEDIA_ID_REGISTER_OFFSET = 1
private const val MEDIA_DESCRIPTION_TITLE_REGISTER_OFFSET = 2

// PlaybackStateCompat.ERROR_CODE_PREMIUM_ACCOUNT_REQUIRED
private const val ERROR_CODE_PREMIUM_ACCOUNT_REQUIRED = 4

// YTM uses the same data type for playlists and songs.
private const val TITLE_FIELD_NAME = "g"
private const val SUBTITLE_FIELD_NAME = "h"

/**
 * Reuses YTM's phone requests and playback commands for Home, Library, and search in Android Auto.
 * Keeps native podcast folders in a Podcasts tab and refreshes folders after Library changes.
 */
val androidAutoPatch = patch(
    name = "Android Auto",
    description = "Bypasses certificate checks and restores YouTube Music Home recommendations, Library collections, and podcasts in Android Auto.",
) {
    dependsOn(
        sharedExtensionPatch,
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

        ignorePremiumSessionError()

        hookPlaylistsTitleMediaIds()
        patchPhoneBrowseClient()
        patchPhoneBrowseResponses()
        val encodeCommandMediaIdMethod = patchPhoneBrowseItem()
        patchBrowseRequests()
        patchFolderRefresh()
        patchPlaylistMediaIdBuilder(encodeCommandMediaIdMethod)
        patchCommandEncoder(encodeCommandMediaIdMethod)
        patchSearch()
        patchSettingsTab()
    }
}

// region Premium account error

/**
 * The server can refuse a client's library request with "Premium account required", such as the
 * request of Android's Bluetooth service in a car. YTM sets that error on the media session all
 * clients share, so it replaces the player in Android Auto. Other errors are still set.
 */
private fun ignorePremiumSessionError() {
    SetSessionErrorFingerprint.instructionMatches.last().getMethodCalled().addInstructions(
        0,
        """
            const/4 t0, $ERROR_CODE_PREMIUM_ACCOUNT_REQUIRED
            if-ne p1, t0, :set_error
            return-void
            :set_error
            nop
        """
    )
}

// endregion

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

// region Phone browse requests

/**
 * Reuses YTM's phone client for page and Library pagination requests.
 * Captures the client when MusicBrowserService starts so Android Auto can use it.
 */
private fun patchPhoneBrowseClient() {
    val (createPhoneBrowseRequestMethod, setRequestBrowseIdMethod, initializeTrackingMethod, sendPhoneBrowseRequestMethod) =
        PhoneBrowseRequestCallsFingerprint.instructionMatches.mapNotNull { match ->
            match.instruction.getReference<MethodReference>()
        }
    val phoneBrowseRequestType = createPhoneBrowseRequestMethod.returnType
    val phoneBrowseClientType = createPhoneBrowseRequestMethod.definingClass

    val phoneBrowseClientClass = mutableClassDefBy(phoneBrowseClientType)
    addPhoneBrowseRequestMethod(
        phoneBrowseClientClass,
        createPhoneBrowseRequestMethod,
        setRequestBrowseIdMethod,
        initializeTrackingMethod,
        sendPhoneBrowseRequestMethod,
    )
    addLibraryPaginationRequestMethod(
        phoneBrowseClientClass,
        phoneBrowseRequestType,
        sendPhoneBrowseRequestMethod,
    )
    hookMusicBrowserServiceDependency(
        phoneBrowseClientType,
        PHONE_BROWSE_CLIENT,
        "$EXTENSION_CLASS->setPhoneBrowseClient($PHONE_BROWSE_CLIENT)V",
    )
}

/**
 * Adds bridge methods to request phone pages by browse ID (YTM's page ID) or continuation token.
 * Both use YTM to create and send the request, then return its response future.
 */
private fun addPhoneBrowseRequestMethod(
    phoneBrowseClientClass: MutableClass,
    createPhoneBrowseRequestMethod: MethodReference,
    setRequestBrowseIdMethod: MethodReference,
    initializeTrackingMethod: MethodReference,
    sendPhoneBrowseRequestMethod: MethodReference,
) {
    phoneBrowseClientClass.addPatchInterface(
        PHONE_BROWSE_CLIENT,
        "patch_requestBrowse",
        """
            invoke-virtual { p0 }, $createPhoneBrowseRequestMethod
            move-result-object v0
            invoke-virtual { v0, p1 }, $setRequestBrowseIdMethod
            invoke-virtual { v0 }, $initializeTrackingMethod
            invoke-virtual { p0, v0, p2 }, $sendPhoneBrowseRequestMethod
            move-result-object v0
            return-object v0
        """
    )

    val continuationField = PhoneBrowseContinuationFingerprint.instructionMatches.last().fieldReference
    phoneBrowseClientClass.addPatchInterface(
        PHONE_BROWSE_CLIENT,
        "patch_requestBrowseContinuation",
        """
            invoke-virtual { p0 }, $createPhoneBrowseRequestMethod
            move-result-object v0
            iput-object p1, v0, $continuationField
            invoke-virtual { v0 }, $initializeTrackingMethod
            invoke-virtual { p0, v0, p2 }, $sendPhoneBrowseRequestMethod
            move-result-object v0
            return-object v0
        """
    )
}

// Library pagination requests

/** Adds a bridge to request Library pages using pagination commands from YTM's responses. */
private fun addLibraryPaginationRequestMethod(
    phoneBrowseClientClass: MutableClass,
    phoneBrowseRequestType: String,
    sendPhoneBrowseRequestMethod: MethodReference,
) {
    val getGridPaginationCommandsMethod = GridPaginationCommandsFingerprint.originalMethod

    // The pagination request accepts the command type created by getGridPaginationCommandsMethod.
    val paginationReaderReturnTypes =
        getGridPaginationCommandsMethod.instructions.asSequence()
            .mapNotNull { instruction -> instruction.getReference<MethodReference>() }
            .map { reference -> reference.returnType }
            .toSet()
    val createPaginationRequestMethod = classDefBy(phoneBrowseClientClass.type)
        .methods.singleOrNull { method ->
            method.returnType == phoneBrowseRequestType &&
                    method.parameterTypes.singleOrNull()?.toString() in paginationReaderReturnTypes
        } ?: throw PatchException("Could not resolve the Library pagination request method")
    val paginationCommandType = createPaginationRequestMethod
        .parameterTypes.single().toString()

    phoneBrowseClientClass.addPatchInterface(
        PHONE_BROWSE_CLIENT,
        "patch_requestLibraryPagination",
        """
            check-cast p1, $paginationCommandType
            invoke-virtual { p0, p1 }, $createPaginationRequestMethod
            move-result-object p1
            invoke-virtual { p0, p1, p2 }, $sendPhoneBrowseRequestMethod
            move-result-object p1
            return-object p1
        """
    )
}

// Obtain dependencies when YTM's media service starts

/**
 * Passes a YTM object to the extension when MusicBrowserService starts.
 *
 * @param providerReaderClass Limits the provider lookup to this class, if the type alone matches several providers.
 */
internal fun hookMusicBrowserServiceDependency(
    dependencyType: String,
    extensionInterface: String,
    setter: String,
    providerReaderClass: String? = null,
) {
    val providerCandidates =
        dependencyProviderFingerprint(dependencyType, providerReaderClass)
            .matchAll()
            .map { match ->
                val (providerFieldMatch, providerGetMatch) = match.instructionMatches
                providerFieldMatch.fieldReference to providerGetMatch.methodReference
            }
            .distinctBy { (field, _) -> field }
    // Select the provider on the component used when MusicBrowserService starts.
    // The components are read from each other, so the read of the component is searched for.
    val onCreateMethod = browserServiceOnCreateFingerprint(MUSIC_BROWSER_SERVICE_CLASS).method
    val (componentReadIndex, providerField, providerGetMethod) = providerCandidates
        .mapNotNull { (providerField, providerGetMethod) ->
            val index = onCreateMethod.indexOfFirstInstruction {
                opcode == Opcode.IGET_OBJECT &&
                    getReference<FieldReference>()?.type == providerField.definingClass
            }
            if (index < 0) null else Triple(index, providerField, providerGetMethod)
        }
        .singleOrNull()
        ?: throw PatchException(
            "Could not resolve MusicBrowserService's provider for $dependencyType",
        )
    val generatedComponentRegister =
        onCreateMethod.getInstruction<TwoRegisterInstruction>(componentReadIndex).registerA
    val insertionIndex = componentReadIndex + 1

    onCreateMethod.addInstructions(
        insertionIndex,
        """
            iget-object t0, v$generatedComponentRegister, $providerField
            invoke-interface { t0 }, $providerGetMethod
            move-result-object t0
            check-cast t0, $extensionInterface
            invoke-static { t0 }, $setter
        """
    )
}

// endregion

// region Read Library responses

/**
 * The first phone Library response wraps its grid in tabs and sections.
 * Later responses can contain the grid directly or inside their first section.
 */
private fun patchPhoneBrowseResponses() {
    addPhoneBrowseResponseInterface()
    addPhoneBrowseTabInterface()
    addGridRendererInterface()
}

// Library pagination responses

/**
 * Reuses YTM's Library pagination parser without creating the phone's Library screen.
 * It reads the grid directly or from the first section. An unrecognized result returns null.
 */
private fun addPaginatedLibraryGridDecoder(
    decodePaginatedLibraryGridMethod: Method,
): Method {
    // YTM's pagination parser only needs response data, so copy it as a static method for Android Auto
    // without creating the object that manages the phone's Library screen.
    val clonedDecoderMethod = decodePaginatedLibraryGridMethod.cloneMutable(
        name = "patch_decodePaginatedLibraryGrid",
        accessFlags = AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
        // The original method uses p0 for "this" and p1 for the response.
        // Keep an unused first argument so the copied code still finds the response in p1.
        parameters = listOf(
            ImmutableMethodParameter(decodePaginatedLibraryGridMethod.definingClass,
                null, null),
        ) + decodePaginatedLibraryGridMethod.parameters,
    )
    mutableClassDefBy(decodePaginatedLibraryGridMethod.definingClass).methods.add(
        clonedDecoderMethod,
    )
    return clonedDecoderMethod
}

/** Home and collections read the browse response. Library pagination uses YTM's grid parser. */
private fun addPhoneBrowseResponseInterface() {
    val getTabsMethod = PhoneBrowseResponseTabsFingerprint.originalMethod
    val decodePaginatedLibraryGridMethod = LibraryPaginationDecoderFingerprint.originalMethod

    val getLibraryPaginationResponseProtoMethod = PhoneBrowseResponsePaginationProtoFingerprint.method

    val paginatedLibraryGridDecoderMethod = addPaginatedLibraryGridDecoder(
        decodePaginatedLibraryGridMethod,
    )
    val phoneBrowseResponseClass = mutableClassDefBy(getTabsMethod.definingClass)
    val responseFields = getTabsMethod.instructions
        .mapNotNull { it.getReference<FieldReference>() }
        .filter { it.definingClass == phoneBrowseResponseClass.type }
        .distinct()
    val responseProto = responseFields.single { implementsType(it.type, "Lcom/google/protobuf/MessageLite;") }
    phoneBrowseResponseClass.addPatchInterface(PHONE_BROWSE_RESPONSE, "patch_getResponse", responseProto)
    phoneBrowseResponseClass.addPatchInterface(PHONE_BROWSE_RESPONSE, "patch_getTabs", getTabsMethod)

    phoneBrowseResponseClass.addPatchInterface(
        PHONE_BROWSE_RESPONSE,
        "patch_getPaginatedLibraryGrid",
        """
            invoke-virtual { p0 }, $getLibraryPaginationResponseProtoMethod
            move-result-object p0
            const/4 v0, 0x0
            invoke-static { v0, p0 }, $paginatedLibraryGridDecoderMethod
            move-result-object p0
            check-cast p0, $GRID_RENDERER
            return-object p0
        """
    )
}

/** Exposes a phone tab's decoded section contents so the Library grid can be read. */
private fun addPhoneBrowseTabInterface() {
    val (getSectionListMethod, getSectionRenderersMethod) = PhoneBrowseTabContentsFingerprint
        .instructionMatches.filter { it.instruction.opcode == Opcode.INVOKE_VIRTUAL }
        .map { it.methodReference }
    val phoneBrowseTabClass = mutableClassDefBy(getSectionListMethod.definingClass)
    phoneBrowseTabClass.addPatchInterface(
        PHONE_BROWSE_TAB,
        "patch_getSectionContents",
        """
            invoke-virtual { p0 }, $getSectionListMethod
            move-result-object p0
            if-eqz p0, :no_sections
            invoke-virtual { p0 }, $getSectionRenderersMethod
            move-result-object p0
            return-object p0
            :no_sections
            const/4 p0, 0x0
            return-object p0
        """
    )
}

/** Exposes Library item renderers and pagination commands from YTM's GridRenderer container. */
private fun addGridRendererInterface() {
    val getItemsMethod = GridRendererItemsFingerprint.method
    val getPaginationCommandsMethod = GridPaginationCommandsFingerprint.method
    // The getters below call these private methods from the GridRenderer class.
    listOf(getItemsMethod, getPaginationCommandsMethod).forEach { method ->
        method.accessFlags = method.accessFlags.toPublicAccessFlags()
    }

    val gridRendererType = getItemsMethod.parameterTypes.single().toString()
    val gridRendererClass = mutableClassDefBy(gridRendererType)
    mapOf("patch_getItems" to getItemsMethod, "patch_getPaginationCommands" to getPaginationCommandsMethod)
        .forEach { (name, getter) ->
            gridRendererClass.addPatchInterface(
                GRID_RENDERER,
                name,
                """
                    invoke-static { p0 }, $getter
                    move-result-object p0
                    return-object p0
                """
            )
        }
}

// endregion

// region Library items

/** Exposes Library playlist metadata and returns YTM's media ID encoder for playback. */
private fun patchPhoneBrowseItem(): MethodReference {
    val phoneBrowseItemFields = classDefBy(phoneBrowseItemType).instanceFields.toList()

    // Both phone thumbnail renderers must agree on the container and decoded thumbnail fields.
    val (artworkContainerField, thumbnailDetailsField) = PhoneBrowseItemArtworkFingerprint
        .matchAll()
        .map { match ->
            match.instructionMatches.mapNotNull { it.instruction.getReference<FieldReference>() }
        }
        .distinct()
        .single()
    val titleField = phoneBrowseItemFields.single { it.name == TITLE_FIELD_NAME }
    val subtitleField = phoneBrowseItemFields.single { it.name == SUBTITLE_FIELD_NAME }
    if (artworkContainerField.type == titleField.type || titleField.type != subtitleField.type) {
        throw PatchException("Unexpected phone Browse item metadata fields")
    }

    val browseIdField = CreatePhoneBrowseRequestFingerprint.instructionMatches
        .single { match -> match.instruction.opcode == Opcode.IGET_OBJECT }
        .instruction
        .getReference<FieldReference>()
        ?: throw PatchException("Could not resolve the BrowseEndpoint browse ID field")
    // The native item builder encodes its command before converting its artwork.
    val (encodeCommandMatch, _, artworkUriMatch) =
        mediaDescriptionFingerprint(thumbnailDetailsField.type).instructionMatches
    val encodeCommandMediaIdMethod = encodeCommandMatch.methodReference
    val createArtworkUriMethod = artworkUriMatch.methodReference
    val itemCommandType = encodeCommandMediaIdMethod.parameterTypes.single().toString()
    // Both tap commands are read; resolvePlaylistBrowseId does not depend on their order.
    val commandFields = phoneBrowseItemFields.filter { it.type == itemCommandType }
    if (commandFields.size != 2) throw PatchException("Expected two phone item commands")

    val commandToBrowseEndpointMethod = browseEndpointFromCommandFingerprint(
        itemCommandType,
        browseIdField.definingClass,
    ).originalMethod

    val formatTextMethod = formatTextFingerprint(titleField.type).originalMethod

    val phoneBrowseItemClass = mutableClassDefBy(phoneBrowseItemType)
    phoneBrowseItemClass.addPlaylistBrowseIdGetter(
        "patch_getPlaylistBrowseId",
        commandFields[0],
        commandFields[1],
        commandToBrowseEndpointMethod,
        browseIdField,
    )
    phoneBrowseItemClass.addTextGetter(
        "patch_getTitle",
        titleField,
        formatTextMethod,
    )
    phoneBrowseItemClass.addTextGetter(
        "patch_getSubtitle",
        subtitleField,
        formatTextMethod,
    )
    addArtworkUriGetter(phoneBrowseItemClass, artworkContainerField, thumbnailDetailsField, createArtworkUriMethod)
    return encodeCommandMediaIdMethod
}

/** Reads both tap actions so conflicting playlist browse IDs can be rejected. */
private fun MutableClass.addPlaylistBrowseIdGetter(
    interfaceMethodName: String,
    firstCommandField: FieldReference,
    secondCommandField: FieldReference,
    commandToBrowseEndpointMethod: Method,
    browseIdField: FieldReference,
) {
    // YTM throws if the command does not open a page. collectPlaylistsFromGrid catches this and skips the item.
    addPatchInterface(
        PHONE_BROWSE_ITEM,
        interfaceMethodName,
        """
            const/4 v0, 0x0
            iget-object v2, p0, $firstCommandField
            if-eqz v2, :check_second_command
            invoke-static { v2 }, $commandToBrowseEndpointMethod
            move-result-object v2
            iget-object v0, v2, $browseIdField

            :check_second_command
            const/4 v1, 0x0
            iget-object v2, p0, $secondCommandField
            if-eqz v2, :resolve_browse_id
            invoke-static { v2 }, $commandToBrowseEndpointMethod
            move-result-object v2
            iget-object v1, v2, $browseIdField

            :resolve_browse_id
            invoke-static { v0, v1 }, $EXTENSION_CLASS->resolvePlaylistBrowseId(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;
            move-result-object v0
            return-object v0
        """
    )
}

// Read playlist titles and artwork

/** Titles and subtitles are stored as YTM text objects; use its formatter to read them. */
private fun MutableClass.addTextGetter(
    interfaceMethodName: String,
    textField: FieldReference,
    formatTextMethod: Method,
) {
    addPatchInterface(
        PHONE_BROWSE_ITEM,
        interfaceMethodName,
        """
            iget-object v0, p0, $textField
            # No separate pronunciation text is needed for the title or subtitle.
            const/4 v1, 0x0
            invoke-static { v0, v1 }, $formatTextMethod
            move-result-object v0
            return-object v0
        """
    )
}

/** Uses YTM's artwork URI converter so Android Auto can load the phone item's thumbnail. */
private fun addArtworkUriGetter(
    itemClass: MutableClass,
    artworkContainerField: FieldReference,
    thumbnailDetailsField: FieldReference,
    createArtworkUriMethod: MethodReference,
) {
    val decodeArtworkPayloadMethod = decodeThumbnailFingerprint(
        artworkContainerField.type,
    ).originalMethod
    itemClass.addPatchInterface(
        PHONE_BROWSE_ITEM,
        "patch_getArtworkUri",
        """
            iget-object v0, p0, $artworkContainerField
            invoke-static { v0 }, $decodeArtworkPayloadMethod
            move-result-object v0
            if-eqz v0, :no_artwork
            check-cast v0, ${thumbnailDetailsField.definingClass}
            iget-object v0, v0, $thumbnailDetailsField
            invoke-static { v0 }, $createArtworkUriMethod
            move-result-object v0
            return-object v0
            :no_artwork
            const/4 v0, 0x0
            return-object v0
        """
    )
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

// region Playlist playback

/** Uses YTM's playlist playback command so selecting a playlist loads its queue. */
private fun patchPlaylistMediaIdBuilder(encodeCommandMediaIdMethod: MethodReference) {
    val commandType = encodeCommandMediaIdMethod.parameterTypes.single().toString()
    val createPlaybackCommandMethod = playlistPlaybackCommandFingerprint(commandType).originalMethod
    val buildCommandMethod = createPlaybackCommandMethod.instructions
        .mapNotNull { instruction -> instruction.getReference<MethodReference>() }
        .distinct()
        .single { method -> method.name == "build" && method.parameterTypes.isEmpty() }
    val patchClass = mutableClassDefBy(EXTENSION_CLASS)
    val stub = patchClass.methods.single { it.name == "createPlaylistMediaId" }
    stub.addInstructions(
        0,
        """
            # No song ID; use the playlist ID and default playback options.
            const/4 t0, 0x0
            move-object t1, p0
            const/4 t2, 0x0
            const/4 t3, 0x0
            const/4 t4, 0x0
            const/4 t5, 0x0
            const/4 t6, 0x0
            invoke-static/range { t0 .. t6 }, $createPlaybackCommandMethod
            move-result-object t0
            invoke-virtual { t0 }, $buildCommandMethod
            move-result-object t0
            check-cast t0, $commandType
            invoke-static { t0 }, $encodeCommandMediaIdMethod
            move-result-object t0
            return-object t0
        """
    )
}

// endregion

// region Methods added to YTM classes

/**
 * Connects the Java encodeCommand stub to YTM's command parser and Android Auto media ID encoder.
 * Command parsing uses YTM's generated protobuf registry.
 */
private fun patchCommandEncoder(encoder: MethodReference) {
    val command = resolveProto(encoder.parameterTypes.single().toString(), "Android Auto playback command")
    val patchClass = mutableClassDefBy(EXTENSION_CLASS)
    val stub = patchClass.methods.single { it.name == "encodeCommand" }
    stub.addInstructions(0, """
        ${command.decode("p0", "t0", "t1")}
        invoke-static { t0 }, $encoder
        move-result-object t0
        return-object t0
    """)
}

// endregion
