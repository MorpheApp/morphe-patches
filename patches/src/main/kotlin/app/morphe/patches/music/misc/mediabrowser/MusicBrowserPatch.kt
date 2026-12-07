/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3341
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.mediabrowser

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patches.music.interaction.jam.decode
import app.morphe.patches.music.interaction.jam.implementsType
import app.morphe.patches.music.interaction.jam.resolveProto
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.util.cloneMutable
import app.morphe.util.indexOfFirstInstruction
import app.morphe.util.toPublicAccessFlags
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter

internal const val MUSIC_BROWSER_EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/MusicBrowserPatch;"
private const val PHONE_BROWSE_CLIENT =
    $$"Lapp/morphe/extension/music/patches/MusicBrowserPatch$PhoneBrowseClient;"
private const val PHONE_BROWSE_RESPONSE =
    $$"Lapp/morphe/extension/music/patches/MusicBrowserPatch$PhoneBrowseResponse;"
private const val PHONE_BROWSE_TAB =
    $$"Lapp/morphe/extension/music/patches/MusicBrowserPatch$PhoneBrowseTab;"
private const val GRID_RENDERER =
    $$"Lapp/morphe/extension/music/patches/MusicBrowserPatch$GridRenderer;"
private const val PHONE_BROWSE_ITEM =
    $$"Lapp/morphe/extension/music/patches/MusicBrowserPatch$PhoneBrowseItem;"

/**
 * Shares YTM's search, Library and playback methods so Gemini support and Android Auto
 * can be selected independently.
 */
internal val musicBrowserPatch = patch(
    description = "Exposes YouTube Music's catalog, Library playlists and playback commands."
) {
    dependsOn(sharedExtensionPatch)

    execute {
        patchPhoneBrowseClient()
        patchPhoneBrowseResponses()
        val encoder = patchPhoneBrowseItem()
        patchPlaylistMediaIdBuilder(encoder)
        patchCommandEncoder(encoder)
        patchPhoneSearchClient()
    }
}

// region Phone browse requests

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
        "$MUSIC_BROWSER_EXTENSION_CLASS->setPhoneBrowseClient($PHONE_BROWSE_CLIENT)V",
    )
}

/**
 * Requests phone pages by browse ID or continuation token.
 * The Library uses a separate command for pagination.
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

private fun addLibraryPaginationRequestMethod(
    phoneBrowseClientClass: MutableClass,
    phoneBrowseRequestType: String,
    sendPhoneBrowseRequestMethod: MethodReference,
) {
    val getGridPaginationCommandsMethod = GridPaginationCommandsFingerprint.originalMethod

    // The grid reader returns a List, which hides the command type. One of the methods
    // it calls returns the command accepted by the Library request builder.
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

/**
 * A voice request can start MusicBrowserService before the Search or Library screen opens.
 * Get the requested client or settings controller from the service as soon as it starts.
 *
 * @param providerReaderClass Limits the lookup to this class if several providers return the same type.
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

    // Several components can provide the same dependency. Select the provider whose
    // component MusicBrowserService reads in onCreate.
    val onCreateMethod = MusicBrowserServiceOnCreateFingerprint.method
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
    // Insert the call while this register still holds the component.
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

/**
 * The Library's pagination decoder reads only its argument and never accesses `this`.
 * A static copy lets the extension decode a page without opening the Library screen.
 */
private fun addPaginatedLibraryGridDecoder(
    decodePaginatedLibraryGridMethod: Method,
): Method {
    val clonedDecoderMethod = decodePaginatedLibraryGridMethod.cloneMutable(
        name = "patch_decodePaginatedLibraryGrid",
        accessFlags = AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
        // A static method has no implicit "this" in p0. Reserve that slot so the response stays in p1.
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

/**
 * All layouts must read the same fields in the same order since they share one set of getters.
 */
private fun Fingerprint.browseItemFields() = matchAll()
    .map { match -> match.instructionMatches.mapNotNull { it.instruction.getReference<FieldReference>() } }
    .distinct()
    .single()

/**
 * The method that builds a media description for a Library item also encodes its playback command.
 * Reuse that encoder for playlists and search results.
 */
private fun patchPhoneBrowseItem(): MethodReference {
    val (artworkContainerField, thumbnailDetailsField) = PhoneBrowseItemArtworkFingerprint.browseItemFields()
    val (titleField, subtitleField) = PhoneBrowseItemTextFingerprint.browseItemFields()
    if (titleField == subtitleField || titleField.type != subtitleField.type) {
        throw PatchException("Expected separate title and subtitle fields of the same type")
    }

    val browseIdField = CreatePhoneBrowseRequestFingerprint.instructionMatches.first().fieldReference
    val (encodeCommandMatch, _, artworkUriMatch) =
        mediaDescriptionFingerprint(thumbnailDetailsField.type).instructionMatches
    val encodeCommandMediaIdMethod = encodeCommandMatch.methodReference
    val createArtworkUriMethod = artworkUriMatch.methodReference
    val itemCommandType = encodeCommandMediaIdMethod.parameterTypes.single().toString()

    // Both tap actions have the same command type. Check both browse IDs in the
    // extension so the playlist lookup doesn't depend on the order of the fields.
    val commandFields = classDefBy(phoneBrowseItemType).instanceFields.filter { it.type == itemCommandType }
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

private fun MutableClass.addPlaylistBrowseIdGetter(
    interfaceMethodName: String,
    firstCommandField: FieldReference,
    secondCommandField: FieldReference,
    commandToBrowseEndpointMethod: Method,
    browseIdField: FieldReference,
) {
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
            invoke-static { v0, v1 }, $MUSIC_BROWSER_EXTENSION_CLASS->resolvePlaylistBrowseId(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;
            move-result-object v0
            return-object v0
        """
    )
}

/**
 * Use YTM's formatter so a title split across text runs matches the name shown in the Library.
 */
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

// region Playback commands

/**
 * The Library supplies a playlist ID. The media ID encoder expects a playback
 * command, so use YouTube Music's playlist builder to create one.
 */
private fun patchPlaylistMediaIdBuilder(encodeCommandMediaIdMethod: MethodReference) {
    val commandType = encodeCommandMediaIdMethod.parameterTypes.single().toString()
    val createPlaybackCommandMethod = playlistPlaybackCommandFingerprint(commandType).originalMethod
    val buildCommandMethod = createPlaybackCommandMethod.instructions
        .mapNotNull { instruction -> instruction.getReference<MethodReference>() }
        .distinct()
        .single { method -> method.name == "build" && method.parameterTypes.isEmpty() }
    val patchClass = mutableClassDefBy(MUSIC_BROWSER_EXTENSION_CLASS)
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

/**
 * A search result already includes a serialized playback command. Decode it with
 * YouTube Music's protobuf registry so its media ID encoder can read the command.
 */
private fun patchCommandEncoder(encoder: MethodReference) {
    val command = resolveProto(encoder.parameterTypes.single().toString(), "Music playback command")
    val patchClass = mutableClassDefBy(MUSIC_BROWSER_EXTENSION_CLASS)
    val stub = patchClass.methods.single { it.name == "encodeCommand" }
    stub.addInstructions(0, """
        ${command.decode("p0", "t0", "t1")}
        invoke-static { t0 }, $encoder
        move-result-object t0
        return-object t0
    """)
}

// endregion
