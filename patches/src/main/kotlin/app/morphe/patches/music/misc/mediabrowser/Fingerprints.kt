/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3341
 * https://github.com/MorpheApp/morphe-patches/pull/3852
 * https://github.com/MorpheApp/morphe-patches/pull/4931
 * https://github.com/MorpheApp/morphe-patches/pull/5153
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.music.misc.mediabrowser

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.InstructionLocation.MatchBeforeWithin
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

internal const val MUSIC_BROWSER_SERVICE_CLASS =
    "Lcom/google/android/apps/youtube/music/mediabrowser/MusicBrowserService;"

// Field number of singleColumnBrowseResultsRenderer in the browse response.
private const val SINGLE_COLUMN_BROWSE = 58_173_949L
private const val GRID_PHONE_BROWSE_ITEM_PRESENT_FLAG = 0x40000L
private const val NEXT_COMMAND_PRESENT_FLAG = 0x1L
private const val RELOAD_COMMAND_PRESENT_FLAG = 0x2L

/**
 * The Android Auto patch reads the media ID and title here to identify the Playlists
 * folder. For playable items, [mediaDescriptionFingerprint] uses the same constructor
 * to find the methods that create the media ID and artwork URI.
 */
internal val MEDIA_DESCRIPTION_CONSTRUCTOR_CALL = methodCall(
    definingClass = "Landroid/support/v4/media/MediaDescriptionCompat;",
    name = "<init>",
    returnType = "V",
    parameters = listOf(
        "Ljava/lang/String;",
        "Ljava/lang/CharSequence;",
        "Ljava/lang/CharSequence;",
        "Ljava/lang/CharSequence;",
        "Landroid/graphics/Bitmap;",
        "Landroid/net/Uri;",
        "Landroid/os/Bundle;",
        "Landroid/net/Uri;"
    )
)

// MusicBrowserService startup

/**
 * MusicBrowserService calls `super.onCreate()` to initialize its dependencies.
 * Hooking the generated superclass gives the patch access to the search and browse
 * clients even when a voice request starts the service before the user opens the app.
 */
internal object MusicBrowserServiceOnCreateFingerprint : Fingerprint(
    name = "onCreate",
    returnType = "V",
    parameters = emptyList(),
    filters = listOf(
        methodCall(
            name = "generatedComponent",
            parameters = emptyList(),
            returnType = "Ljava/lang/Object;"
        ),
        // Other services call generatedComponent() too. This write identifies MusicBrowserService.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = MUSIC_BROWSER_SERVICE_CLASS
        )
    )
)

/**
 * Each provider returns `Object`. The cast tells us which dependency it supplies,
 * and the preceding field read identifies the component that holds the provider.
 */
internal fun dependencyProviderFingerprint(
    dependencyType: String,
    providerReaderClass: String? = null,
) = Fingerprint(
    definingClass = providerReaderClass,
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT),
        methodCall(
            parameters = emptyList(),
            returnType = "Ljava/lang/Object;",
            opcodes = listOf(Opcode.INVOKE_INTERFACE, Opcode.INVOKE_INTERFACE_RANGE),
            location = MatchAfterImmediately()
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        checkCast(dependencyType, location = MatchAfterImmediately())
    )
)

// Requesting Home and Library pages

/**
 * A browse endpoint identifies the page that opens when the user taps an item.
 * The comparison with "FEmusic_home" reveals which field holds the page ID.
 * The patch reads that same field to identify playlists in the Library.
 */
internal object CreatePhoneBrowseRequestFingerprint : Fingerprint(
    returnType = "L",
    parameters = listOf("L"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Ljava/lang/String;"
        ),
        string("FEmusic_home", location = MatchAfterImmediately())
    ),
    // Exclude apply(Object), which makes the same Home check and returns Object.
    custom = { method, _ -> method.returnType != "Ljava/lang/Object;" }
)

/**
 * Playlist search shows how YouTube Music requests a page by its browse ID.
 * The patch reuses these calls to load Home and the Library, replacing
 * "FEplaylist_filter_search" with the requested page's ID.
 */
internal object PhoneBrowseRequestCallsFingerprint : Fingerprint(
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = emptyList(),
            returnType = "L"
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        string("FEplaylist_filter_search", location = MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("Ljava/lang/String;"),
            returnType = "V",
            location = MatchAfterImmediately()
        ),
        // YouTube Music requires clickTrackingParams even when empty. This call sets them.
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = emptyList(),
            returnType = "V",
            location = MatchAfterImmediately()
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("L", "Ljava/util/concurrent/Executor;"),
            returnType = "Lcom/google/common/util/concurrent/ListenableFuture;"
        )
    )
)

/**
 * Home uses a browse ID for the first page and a continuation token for the next.
 * The request stores both as strings, so use the "continuation" key to find the token field.
 */
internal object PhoneBrowseContinuationFingerprint : Fingerprint(
    definingClass = { PhoneBrowseRequestCallsFingerprint.instructionMatches.first().methodReference.returnType },
    returnType = "Ljava/lang/String;",
    parameters = emptyList(),
    strings = listOf("browseId"),
    filters = listOf(
        string("continuation"),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Ljava/lang/String;",
            location = MatchAfterWithin(2)
        )
    )
)

// Reading the Library grid

/**
 * Home and the Library share a response class. The patch reads the tabs on the
 * first Library page and exposes the protobuf field used by the tabs getter
 * so Android Auto can parse Home responses.
 */
internal object PhoneBrowseResponseTabsFingerprint : Fingerprint(
    accessFlags = listOf(
        AccessFlags.PUBLIC,
        AccessFlags.FINAL,
        AccessFlags.DECLARED_SYNCHRONIZED
    ),
    returnType = "L",
    parameters = emptyList(),
    filters = listOf(literal(SINGLE_COLUMN_BROWSE))
)

/**
 * When building the tabs, YouTube Music skips any tab without a section list.
 * The calls on either side of that null check let the patch read the sections
 * and find the Library grid.
 */
internal object PhoneBrowseTabContentsFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Ljava/util/List;"),
    filters = listOf(
        methodCall(definingClass = "Ljava/util/Iterator;", name = "next"),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        opcode(Opcode.CHECK_CAST, location = MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = emptyList(),
            returnType = "L",
            location = MatchAfterImmediately()
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = emptyList(),
            returnType = "L",
            location = MatchAfterImmediately()
        )
    ),
    strings = listOf("swipe-to-refresh", "FEmusic_trending")
)

/**
 * The reload handler keeps its name after obfuscation. It identifies the Library
 * presenter that reads the grid and decodes later pages.
 */
internal object HandleMusicReloadShelfEventFingerprint : Fingerprint(
    name = "handleMusicReloadShelfEvent",
    accessFlags = listOf(AccessFlags.PUBLIC),
    returnType = "V",
    parameters = listOf("L")
)

/**
 * The Library grid contains several item types. The field guarded by the browse item
 * flag tells us which class needs the playlist getters.
 */
internal object GridRendererItemsFingerprint : Fingerprint(
    classFingerprint = HandleMusicReloadShelfEventFingerprint,
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
    returnType = "Ljava/util/List;",
    parameters = listOf("L"),
    filters = listOf(
        literal(GRID_PHONE_BROWSE_ITEM_PRESENT_FLAG),
        fieldAccess(opcode = Opcode.IGET_OBJECT, location = MatchAfterWithin(3))
    )
)

/**
 * Two methods take the same grid and return a `List`. The checks for the next page
 * and reload flags identify the one that collects commands for loading more items.
 */
internal object GridPaginationCommandsFingerprint : Fingerprint(
    definingClass = { GridRendererItemsFingerprint.originalMethod.definingClass },
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
    returnType = { "Ljava/util/List;" },
    parameters = { GridRendererItemsFingerprint.originalMethod.parameterTypes },
    filters = listOf(
        literal(NEXT_COMMAND_PRESENT_FLAG),
        literal(RELOAD_COMMAND_PRESENT_FLAG)
    ),
    custom = { method, _ -> method != GridRendererItemsFingerprint.originalMethod }
)

/**
 * Later Library pages can contain the grid directly or inside the first section.
 * The decoder handles both layouts without reading `this`, so the patch can call
 * a static copy without opening the Library.
 */
internal object LibraryPaginationDecoderFingerprint : Fingerprint(
    classFingerprint = HandleMusicReloadShelfEventFingerprint,
    accessFlags = listOf(
        AccessFlags.PROTECTED,
        AccessFlags.FINAL,
        AccessFlags.BRIDGE,
        AccessFlags.SYNTHETIC
    ),
    returnType = "Ljava/lang/Object;",
    parameters = listOf("L")
)

/**
 * The Library decoder takes the protobuf for the next page. Its parameter type
 * identifies the getter for that message on the browse response.
 */
internal object PhoneBrowseResponsePaginationProtoFingerprint : Fingerprint(
    definingClass = { PhoneBrowseResponseTabsFingerprint.originalMethod.definingClass },
    isStatic = false,
    returnType = { LibraryPaginationDecoderFingerprint.originalMethod.parameterTypes.single() },
    parameters = { emptyList() }
)

// Playlist details and playback

/**
 * A Library item can have two tap actions. The patch reads the browse endpoint of
 * each action to check whether it opens a playlist.
 */
internal fun browseEndpointFromCommandFingerprint(
    commandType: String,
    browseEndpointType: String
) = Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = browseEndpointType,
    parameters = listOf(commandType)
)

internal val phoneBrowseItemType
    get() = GridRendererItemsFingerprint.instructionMatches.last().fieldReference.type

/**
 * The title and subtitle have the same type. In each Library layout, the first text
 * field formatted after `setTypeface` is the title and the second is the subtitle.
 */
internal object PhoneBrowseItemTextFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        string("backgroundColor"),
        methodCall("Landroid/widget/TextView;->setTypeface(Landroid/graphics/Typeface;)V"),
        fieldAccess(
            definingClass = { phoneBrowseItemType },
            opcode = Opcode.IGET_OBJECT,
            location = MatchAfterWithin(3)
        ),
        methodCall(returnType = "Landroid/text/Spanned;", location = MatchAfterWithin(5)),
        fieldAccess(
            definingClass = { phoneBrowseItemType },
            opcode = Opcode.IGET_OBJECT,
            location = MatchAfterWithin(5)
        ),
        methodCall(returnType = "Landroid/text/Spanned;", location = MatchAfterWithin(6))
    )
)

/**
 * Several Library layouts match here. They must all read the same artwork field
 * on the item and the same thumbnail field on the decoded message.
 */
internal object PhoneBrowseItemArtworkFingerprint : Fingerprint(
    returnType = "V",
    parameters = { listOf("L", phoneBrowseItemType, "I") },
    filters = listOf(
        fieldAccess(
            opcodes = listOf(Opcode.IGET_OBJECT),
            definingClass = { phoneBrowseItemType }
        ),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("L", "L"),
            returnType = "Lj$/util/Optional;",
            location = MatchAfterWithin(4)
        ),
        methodCall(definingClass = "Lj$/util/Optional;", name = "get"),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        opcode(Opcode.CHECK_CAST, location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IGET_OBJECT, location = MatchAfterImmediately())
    ),
    strings = listOf("thumbnailOverlayColor")
)

/**
 * The Library stores artwork as an encoded message. YouTube Music's decoder uses
 * its protobuf registry to unpack the message before the patch reads the thumbnail.
 */
internal fun decodeThumbnailFingerprint(thumbnailFieldType: String) = Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "Lcom/google/protobuf/MessageLite;",
    parameters = listOf(thumbnailFieldType),
    filters = listOf(
        methodCall(
            definingClass = "Lcom/google/protobuf/ExtensionRegistryLite;",
            name = "getGeneratedRegistry",
            parameters = emptyList(),
            returnType = "Lcom/google/protobuf/ExtensionRegistryLite;"
        )
    )
)

/**
 * The two static calls produce the media ID and artwork URI passed to the constructor.
 * The first call also tells us which type of playback command the media ID encoder accepts.
 */
internal fun mediaDescriptionFingerprint(thumbnailDetailsType: String) = Fingerprint(
    parameters = listOf("L"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("L"),
            returnType = "Ljava/lang/String;"
        ),
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = thumbnailDetailsType),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf(thumbnailDetailsType),
            returnType = "Landroid/net/Uri;"
        ),
        MEDIA_DESCRIPTION_CONSTRUCTOR_CALL
    )
)

internal fun formatTextFingerprint(textType: String) = Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "Landroid/text/Spanned;",
    parameters = listOf(textType, "Ljava/lang/String;")
)

/**
 * The Library supplies a playlist ID, but the media ID encoder takes a playback command.
 * To build one without specifying a starting song, pass null for the first argument
 * and the playlist ID for the second.
 */
internal fun playlistPlaybackCommandFingerprint(commandType: String) = Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf(
        "Ljava/lang/String;", "Ljava/lang/String;", "I", "F",
        "Ljava/lang/String;", "Ljava/lang/String;", "Z"
    ),
    filters = listOf(
        fieldAccess(
            definingClass = commandType,
            type = commandType,
            opcode = Opcode.SGET_OBJECT
        )
    )
)

/**
 * The media browser and the media session both wrap the caller's package name in
 * an object. The constructor's assignment tells us which field holds that name.
 */
internal fun mediaBrowserPackageNameFingerprint(type: String) = Fingerprint(
    definingClass = type,
    name = "<init>",
    returnType = "V",
    parameters = listOf("Ljava/lang/String;"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;"
        )
    )
)

// Searching the catalog and uploads

/**
 * A search for uploaded music can return the Uploads tab without its tracks.
 * The patch requests the tracks by keeping the original "query" and putting
 * the tab's filter in "params".
 */
internal object PhoneSearchRequestFingerprint : Fingerprint(
    returnType = "Ljava/lang/String;",
    parameters = emptyList(),
    filters = listOf(
        string("query"),
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Ljava/lang/String;", location = MatchAfterWithin(2)),
        string("params"),
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Ljava/lang/String;", location = MatchAfterWithin(2)),
        // YouTube Music checks the search type before writing its key, so look back for the field.
        string("musicSearchRequestType"),
        fieldAccess(
            type = { SearchRequestTypeFingerprint.originalClassDef.type },
            opcode = Opcode.IGET_OBJECT,
            location = MatchBeforeWithin(7)
        )
    )
)

/**
 * The Search screen passes a request, a callback and a search policy to the sender.
 * The extension reuses the sender and policy without the screen's callback.
 */
internal object PhoneSearchSubmissionFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        methodCall(parameters = emptyList(), returnType = { PhoneSearchRequestFingerprint.originalClassDef.type }),
        string("executeInnerTubeSearch"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("L", "L", "L"),
            returnType = "V"
        ),
        // Work back from the submit call to the policy getter and then the sender field.
        methodCall(parameters = emptyList(), returnType = "L", location = MatchBeforeWithin(3)),
        fieldAccess(opcode = Opcode.IGET_OBJECT, location = MatchBeforeWithin(2))
    )
)

/**
 * The method that takes the Search screen's callback loads a response converter
 * from a static field. The extension reads the same field to pass the converter
 * to the method that returns a future.
 */
internal fun searchResponseConverterFingerprint(submit: MethodReference) = Fingerprint(
    definingClass = submit.definingClass,
    name = submit.name,
    returnType = submit.returnType,
    parameters = submit.parameterTypes,
    filters = listOf(fieldAccess(opcode = Opcode.SGET_OBJECT))
)

/**
 * Both search methods take the same request and policy. The one returning a
 * `ListenableFuture` lets the extension cancel a search when a new request arrives.
 */
internal fun searchFutureFingerprint(submit: MethodReference, converterType: String) = Fingerprint(
    definingClass = submit.definingClass,
    returnType = "Lcom/google/common/util/concurrent/ListenableFuture;",
    parameters = listOf(
        submit.parameterTypes.first(), converterType, "Ljava/util/concurrent/Executor;", submit.parameterTypes.last()
    )
)

/**
 * The decoder declares `Object` as its return type. The constructor it calls reveals
 * which class wraps the response and which protobuf to expose through `patch_getResponse`.
 */
internal fun searchResponseDecoderFingerprint(senderType: String) = Fingerprint(
    definingClass = senderType,
    parameters = listOf("Lcom/google/protobuf/MessageLite;"),
    returnType = "Ljava/lang/Object;",
    filters = listOf(
        opcode(Opcode.NEW_INSTANCE),
        methodCall(name = "<init>", parameters = listOf("L"), location = MatchAfterWithin(2))
    )
)

/**
 * Both Gemini and Android Auto search the catalog. Android Auto also searches uploads.
 * The enum names identify the fields for each search type after obfuscation.
 */
internal object SearchRequestTypeFingerprint : Fingerprint(
    name = "<clinit>",
    returnType = "V",
    parameters = emptyList(),
    filters = listOf(
        string("MUSIC_SEARCH_REQUEST_TYPE_CATALOG"),
        fieldAccess(opcode = Opcode.SPUT_OBJECT, definingClass = "this"),
        string("MUSIC_SEARCH_REQUEST_TYPE_UPLOADED"),
        fieldAccess(opcode = Opcode.SPUT_OBJECT, definingClass = "this")
    )
)
