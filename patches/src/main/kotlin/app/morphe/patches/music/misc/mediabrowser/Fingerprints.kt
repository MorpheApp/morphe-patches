/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3341
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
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

private const val SINGLE_COLUMN_BROWSE = 58_173_949L
private const val GRID_PHONE_BROWSE_ITEM_PRESENT_FLAG = 0x40000L
private const val NEXT_COMMAND_PRESENT_FLAG = 0x1L
private const val RELOAD_COMMAND_PRESENT_FLAG = 0x2L

/**
 * Both the Playlists folder and individual media items use this constructor.
 * It identifies where the media ID, title and artwork are available together.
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
 * MusicBrowserService inherits `onCreate` from a generated superclass. The write
 * to a field on MusicBrowserService distinguishes it from other generated methods.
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
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = MUSIC_BROWSER_SERVICE_CLASS
        )
    )
)

/**
 * The provider returns Object. The cast identifies the browse client, search client or settings controller.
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

// Phone browse requests

/**
 * YouTube Music compares the browse ID with "FEmusic_home" to recognize Home.
 * The playlist getter reads that same field from a Library item's tap actions.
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
    // apply(Object) makes the same comparison but declares Object as its return type.
    custom = { method, _ -> method.returnType != "Ljava/lang/Object;" }
)

/**
 * Playlist search creates a browse request, sets its browse ID and empty tracking data, then sends it.
 * The phone browse bridge reuses these four methods with the requested browse ID.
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
 * The request contains several strings. The "continuation" label identifies the
 * field that carries the token for the next page of Home.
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

// Library pages

/**
 * The first Library page uses the single-column browse layout. The tab getter
 * also reads the response field used by `patch_getResponse`.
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
 * A tab may have no sections. The null check separates the call that gets
 * the section list from the call that reads its contents.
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
 * The Library refresh handler is in the same class as the pagination decoder and both grid readers.
 */
internal object HandleMusicReloadShelfEventFingerprint : Fingerprint(
    name = "handleMusicReloadShelfEvent",
    accessFlags = listOf(AccessFlags.PUBLIC),
    returnType = "V",
    parameters = listOf("L")
)

/**
 * The grid can hold several kinds of items. The field read after the browse item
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
 * Two methods take a Library grid and return a list. The one that reads
 * pagination commands checks for both NEXT and RELOAD.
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
 * Extracts the Library grid from a later page, either directly or from its first section.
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
 * Use the parameter type from [LibraryPaginationDecoderFingerprint] to find the
 * getter that supplies the next page's protobuf to the decoder.
 */
internal object PhoneBrowseResponsePaginationProtoFingerprint : Fingerprint(
    definingClass = { PhoneBrowseResponseTabsFingerprint.originalMethod.definingClass },
    isStatic = false,
    returnType = { LibraryPaginationDecoderFingerprint.originalMethod.parameterTypes.single() },
    parameters = { emptyList() }
)

// Library items and playback

/**
 * Reads the BrowseEndpoint, which identifies the page a command opens.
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
 * The title and subtitle have the same type. Both layouts format the title first.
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
 * Several Library layouts display thumbnails. Use `matchAll()` so `browseItemFields`
 * can check that they all read the same artwork fields.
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
 * The media item builder encodes the playback command before converting the artwork to a URI.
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
 * The first two parameters are both strings. A playlist request leaves the
 * starting song ID null and passes the playlist ID as the second argument.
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
 * Both the browser client and the media session caller store the package name in their constructor.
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

// Catalog and upload searches

/**
 * The query and params fields are both strings. Their labels distinguish the
 * user's search text from the parameters used to request the Uploads tab.
 */
internal object PhoneSearchRequestFingerprint : Fingerprint(
    returnType = "Ljava/lang/String;",
    parameters = emptyList(),
    filters = listOf(
        string("query"),
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Ljava/lang/String;", location = MatchAfterWithin(2)),
        string("params"),
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Ljava/lang/String;", location = MatchAfterWithin(2)),
        // Unlike the query and params, YTM reads the search type before its label.
        string("musicSearchRequestType"),
        fieldAccess(
            type = { SearchRequestTypeFingerprint.originalClassDef.type },
            opcode = Opcode.IGET_OBJECT,
            location = MatchBeforeWithin(7)
        )
    )
)

/**
 * YouTube Music loads the sender and search policy before submitting the query.
 * Match the submission first, then look back for the two inputs.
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
        methodCall(parameters = emptyList(), returnType = "L", location = MatchBeforeWithin(3)),
        fieldAccess(opcode = Opcode.IGET_OBJECT, location = MatchBeforeWithin(2))
    )
)

/**
 * When the Search screen supplies a callback, the sender loads the response converter
 * from a static field. [searchFutureFingerprint] uses the type of that field to find
 * the method that accepts the converter directly.
 */
internal fun searchResponseConverterFingerprint(submit: MethodReference) = Fingerprint(
    definingClass = submit.definingClass,
    name = submit.name,
    returnType = submit.returnType,
    parameters = submit.parameterTypes,
    filters = listOf(fieldAccess(opcode = Opcode.SGET_OBJECT))
)

/**
 * The method returning a future takes the same request and policy types as `submit`.
 * The extension supplies the matching converter and its own executor.
 */
internal fun searchFutureFingerprint(submit: MethodReference, converterType: String) = Fingerprint(
    definingClass = submit.definingClass,
    returnType = "Lcom/google/common/util/concurrent/ListenableFuture;",
    parameters = listOf(
        submit.parameterTypes.first(), converterType, "Ljava/util/concurrent/Executor;", submit.parameterTypes.last()
    )
)

/**
 * The decoder declares Object as its return type. Its constructor call reveals
 * which class wraps the decoded response and which protobuf it stores.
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
