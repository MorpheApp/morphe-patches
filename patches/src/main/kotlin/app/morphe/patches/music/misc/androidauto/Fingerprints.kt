/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3341
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.music.misc.androidauto

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.InstructionLocation.MatchBeforeWithin
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

internal object CheckCertificateFingerprint : Fingerprint(
    returnType = "Z",
    parameters = listOf("L"),
    strings = listOf(
        "X509",
        "isPartnerSHAFingerprint"
    )
)

/**
 * Anchors [IsGoogleSignedFingerprint] to the class that contains the remote
 * Google-certificates fetch logic.
 */
internal object GoogleCertificatesRemoteFingerprint : Fingerprint(
    returnType = "L",
    parameters = listOf("Ljava/lang/String;"),
    filters = listOf(
        string("Failed to get Google certificates from remote")
    )
)

/**
 * Checks whether the caller is Google-signed. [GoogleCertificatesRemoteFingerprint] limits the match
 * to the certificate verifier class; the method signature alone also matches unrelated methods.
 */
internal object IsGoogleSignedFingerprint : Fingerprint(
    classFingerprint = GoogleCertificatesRemoteFingerprint,
    returnType = "Z",
    parameters = listOf("Ljava/lang/String;")
)

/** Chooses the Google media browser client when Assistant omits its driving mode hint. */
internal object AssistantBrowseUiModeFingerprint : Fingerprint(
    returnType = "L",
    parameters = listOf("L", "Landroid/os/Bundle;"),
    filters = listOf(
        string("android.media.browse.ASSISTANT_DRIVING_MODE"),
        methodCall(definingClass = "Landroid/app/UiModeManager;", name = "getCurrentModeType"),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately())
    )
)

internal object DeviceFileArtworkUriFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    parameters = { listOf("Ljava/lang/String;") },
    returnType = { "Landroid/net/Uri;" },
    filters = listOf(
        fieldAccess(
            definingClass = $$"Landroid/provider/MediaStore$Audio$Media;",
            type = "Landroid/net/Uri;",
            name = "EXTERNAL_CONTENT_URI"
        ),
        string("albumart"),
        methodCall(definingClass = $$"Landroid/net/Uri$Builder;", name = "appendPath")
    )
)

// Replacement Settings tab

/**
 * Omitting this intent from the media browser root hides the stock Settings button.
 * YouTube Music can crash when Android Auto rejects the screen that button opens.
 */
internal object AndroidAutoSettingsIntentFingerprint : Fingerprint(
    filters = listOf(
        string("androidx.media.BrowserRoot.Extras.APPLICATION_PREFERENCES_USING_CAR_APP_LIBRARY_INTENT"),
        methodCall(
            definingClass = "Landroid/os/Bundle;",
            name = "putParcelable",
            parameters = listOf("Ljava/lang/String;", "Landroid/os/Parcelable;"),
            returnType = "V",
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * Builds the stock Settings screen: its rows and their toggle listeners.
 * The browse tab copies this method to build the same rows.
 */
internal object StockSettingsTemplateFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = emptyList(),
    filters = listOf(
        // The screen's CarContext.
        fieldAccess(opcode = Opcode.IGET_OBJECT),
        methodCall(
            name = "getString",
            parameters = listOf("I"),
            returnType = "Ljava/lang/String;",
            location = MatchAfterWithin(6)
        ),
        // The settings controller, which reads the settings and creates the toggle listeners.
        fieldAccess(
            definingClass = "this",
            opcode = Opcode.IGET_OBJECT,
            location = MatchAfterWithin(5)
        ),
        // Separates the storage used and available.
        string(",  "),
        methodCall(definingClass = "Landroidx/car/app/model/Toggle;", name = "<init>"),
        methodCall(definingClass = "Landroidx/car/app/model/ListTemplate;", name = "<init>"),
    ),
)

// Android Auto browse requests, media items, and folder refresh

private const val SINGLE_COLUMN_BROWSE = 58_173_949L
private const val GRID_PHONE_BROWSE_ITEM_PRESENT_FLAG = 0x40000L
private const val NEXT_COMMAND_PRESENT_FLAG = 0x1L
private const val RELOAD_COMMAND_PRESENT_FLAG = 0x2L

// Identify the link to Playlists and how YTM returns its contents to Android Auto

/**
 * Reads the action stored in an Android Auto media ID, such as opening a page or playing music.
 * YTM returns null when it cannot decode the ID, including those for pages added by this patch.
 */
internal fun decodedMediaIdFingerprint(mediaIdType: String) = Fingerprint(
    definingClass = mediaIdType,
    returnType = "L",
    parameters = emptyList(),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = emptyList(),
            returnType = "Ljava/lang/Object;"
        ),
        opcode(Opcode.INSTANCE_OF),
        literal(0),
        opcode(Opcode.CHECK_CAST, location = MatchAfterImmediately()),
        opcode(Opcode.RETURN_OBJECT, location = MatchAfterImmediately())
    )
)

/**
 * Matches the constructor that stores an Android Auto item's ID, title, and artwork.
 * Used to locate creation of the Playlists link and YTM's artwork conversion.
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

/** Creates Android Auto media items, including the link to Playlists. */
internal object BuildMediaItemFingerprint : Fingerprint(
    returnType = "Lj$/util/Optional;",
    parameters = listOf("L", "Ljava/util/Set;", "L"),
    filters = listOf(
        // Three constructor calls cover media items that can be opened, played, or both.
        MEDIA_DESCRIPTION_CONSTRUCTOR_CALL,
        MEDIA_DESCRIPTION_CONSTRUCTOR_CALL,
        MEDIA_DESCRIPTION_CONSTRUCTOR_CALL
    )
)

/**
 * Delivers the items of a browse request to Android Auto.
 * YTM 9.15 and 9.20 also have an overload that takes only the item list and forwards to this method.
 */
internal object DeliverBrowseItemsFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Ljava/util/List;", "L"),
    filters = listOf(string("MBS: LoadChildrenResult.logCompletion() called before sentTime was set."))
)

/** Returns the message for a media session error code, such as the Premium account requirement. */
internal object SessionErrorMessageFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "Ljava/lang/String;",
    parameters = listOf("Landroid/content/Context;", "I"),
    filters = listOf(
        resourceLiteral(ResourceType.STRING, "free_user_media_browse")
    )
)

/**
 * Sets a media session error from its code. The last call sets the error code and message,
 * and is also called directly for errors with a server message.
 */
internal object SetSessionErrorFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("I"),
    filters = listOf(
        methodCall(reference = { SessionErrorMessageFingerprint.originalMethod }),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately()),
        methodCall(
            definingClass = "this",
            parameters = listOf("I", "Ljava/lang/String;"),
            returnType = "V",
            location = MatchAfterWithin(5)
        )
    )
)

/** YTM reads the requested folder ID through these two fields when it logs an invalid media ID. */
internal object SendEmptyMediaItemsFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = { "V" },
    parameters = { listOf(DeliverBrowseItemsFingerprint.originalClassDef.type, "Z") },
    strings = listOf(string("Invalid media id: ")),
    filters = listOf(
        fieldAccess(definingClass = { DeliverBrowseItemsFingerprint.originalClassDef }, opcode = Opcode.IGET_OBJECT),
        fieldAccess(type = "Ljava/lang/String;", opcode = Opcode.IGET_OBJECT, location = MatchAfterWithin(8))
    )
)

/** YTM's handler of Android Auto browse requests. */
internal object BrowseRequestHandlerFingerprint : Fingerprint(
    classFingerprint = SendEmptyMediaItemsFingerprint,
    returnType = { "V" },
    parameters = { listOf(DeliverBrowseItemsFingerprint.originalClassDef.type) },
    filters = listOf(
        methodCall("Lj$/util/concurrent/ConcurrentHashMap;->containsKey(Ljava/lang/Object;)Z"),
        opcode(Opcode.MOVE_RESULT, MatchAfterImmediately()),
        opcode(Opcode.IF_NEZ, MatchAfterImmediately()),
        string("MBS: Fetching MBFE root for mediaId: `%s`", MatchAfterWithin(8))
    )
)

/** YTM can answer from its browse cache or local library here without starting another root fetch. */
internal object CachedBrowseFingerprint : Fingerprint(
    classFingerprint = SendEmptyMediaItemsFingerprint,
    parameters = { listOf(DeliverBrowseItemsFingerprint.originalClassDef.type) },
    returnType = { "Z" }
)

/** The success callback calls the same delivery method that YTM uses when the root fetch fails. */
internal object RootLoadedFingerprint : Fingerprint(
    filters = listOf(
        string("MBS: MBFE Root loaded for client '%s'"),
        methodCall(definingClass = "this", parameters = emptyList(), returnType = "V", opcode = Opcode.INVOKE_DIRECT)
    )
)

// MusicBrowserService startup

/**
 * Initializes MusicBrowserService, which serves YTM's pages and search results to Android Auto.
 * Its startup code gives the patch access to the generated component that holds the provider fields.
 */
internal fun browserServiceOnCreateFingerprint(
    musicBrowserServiceType: String
) = Fingerprint(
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
            definingClass = musicBrowserServiceType
        )
    )
)

/**
 * Finds the provider field and getter for YouTube Music's phone browse client, search client, or car settings controller.
 * The patch repeats that lookup in `MusicBrowserService.onCreate` to pass the object to the Android Auto extension.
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

// Locate YTM's phone request clients and browse methods

/** Creates a request for the phone's Library, Home, or a playlist. */
internal object CreatePhoneBrowseRequestFingerprint : Fingerprint(
    returnType = "L",
    parameters = listOf("L"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Ljava/lang/String;"
        ),
        // FEmusic_home identifies the phone's Home page; YTM compares it with the browse ID read above.
        string("FEmusic_home", location = MatchAfterImmediately())
    ),
    // apply(Object) also compares FEmusic_home, but returns a Boolean with declared type Object.
    // Exclude it to select the method that creates the browse request.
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
 * Identifies the continuation token field in the phone browse request's diagnostic string.
 * The request is the one [PhoneBrowseRequestCallsFingerprint] creates.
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

// Read the initial Library response; pagination has a separate parser.

/** Returns TabRenderer wrappers for phone page content, such as Library collections or playlist songs. */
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

/** Finds readers for a phone tab's section container and its decoded renderers. */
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

// Library items and pagination

/** The phone Library's refresh method; its class also parses the results of Library pagination. */
internal object HandleMusicReloadShelfEventFingerprint : Fingerprint(
    name = "handleMusicReloadShelfEvent",
    accessFlags = listOf(AccessFlags.PUBLIC),
    returnType = "V",
    parameters = listOf("L")
)

/** Reads playlist, artist, and podcast renderers from the phone's GridRenderer container. */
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

/** Returns the commands YTM uses to request more Library items or refresh the Library. */
internal object GridPaginationCommandsFingerprint : Fingerprint(
    definingClass = { GridRendererItemsFingerprint.originalMethod.definingClass },
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
    returnType = { "Ljava/util/List;" },
    parameters = { GridRendererItemsFingerprint.originalMethod.parameterTypes },
    filters = listOf(
        // These flags indicate whether pagination (NEXT) or refresh (RELOAD) commands are present.
        literal(NEXT_COMMAND_PRESENT_FLAG),
        literal(RELOAD_COMMAND_PRESENT_FLAG)
    ),
    custom = { method, _ -> method != GridRendererItemsFingerprint.originalMethod }
)

/** Extracts the Library grid returned by pagination, directly from the response or from its first section. */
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
 * Gets the proto of the Library pagination response from the phone browse response
 * ([PhoneBrowseResponseTabsFingerprint]). It returns the type [LibraryPaginationDecoderFingerprint] decodes.
 */
internal object PhoneBrowseResponsePaginationProtoFingerprint : Fingerprint(
    definingClass = { PhoneBrowseResponseTabsFingerprint.originalMethod.definingClass },
    isStatic = false,
    returnType = { LibraryPaginationDecoderFingerprint.originalMethod.parameterTypes.single() },
    parameters = { emptyList() }
)

// Read the playlist browse ID from an item's command

/** Reads the BrowseEndpoint, which identifies the YTM page a command opens. */
internal fun browseEndpointFromCommandFingerprint(
    commandType: String,
    browseEndpointType: String
) = Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = browseEndpointType,
    parameters = listOf(commandType)
)

// Playlist titles and artwork

/**
 * A Library item with a title, artwork and two possible tap actions.
 */
internal val phoneBrowseItemType
    get() = GridRendererItemsFingerprint.instructionMatches.last().fieldReference.type

/**
 * Formats the two lines of text on a Library item. The patch needs the playlist name
 * separately from the details displayed beneath it.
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
 * Reads an item's artwork container, decodes it, then reads the thumbnail details.
 * The second parameter is the Library item.
 * YTM has more than one phone thumbnail renderer with this code, so use it only with matchAll().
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

/** Decodes the artwork message containing a playlist or song's thumbnail details. */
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

/** Creates an Android Auto item using YTM's command encoder and artwork URI converter. */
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

/** Converts playlist and song titles or subtitles into display text. */
internal fun formatTextFingerprint(textType: String) = Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "Landroid/text/Spanned;",
    parameters = listOf(textType, "Ljava/lang/String;")
)

// Play a selected playlist

/** YTM's playback command builder accepts a playlist ID without a song ID. */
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

// Refresh after Library changes

/** The request that creates a playlist, one of YTM's requests that change the Library. */
internal object LibraryChangeRequestFingerprint : Fingerprint(
    name = "<init>",
    returnType = "V",
    strings = listOf("playlist/create")
)

/**
 * Calls the request's success callback with its response.
 * The class keeps a request of the base class of [LibraryChangeRequestFingerprint].
 */
internal object RequestSuccessCallbackFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Lcom/google/protobuf/MessageLite;"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf(),
            returnType = "V"
        ),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf("Ljava/lang/Object;"),
            returnType = "V"
        )
    ),
    custom = { _, classDef ->
        val requestBaseType = LibraryChangeRequestFingerprint.originalClassDef.superclass
        classDef.instanceFields.any { field ->
            field.type == requestBaseType
        }
    }
)

/** The successful response clears the cached request body before notifying its caller. */
internal fun requestCompletionFingerprint(method: MethodReference) = Fingerprint(
    definingClass = method.definingClass,
    name = method.name,
    returnType = "V",
    parameters = emptyList(),
    filters = listOf(
        literal(0),
        fieldAccess(opcode = Opcode.IPUT_OBJECT, type = "[B")
    )
)

/** Identifies the endpoint that YTM appends to its request URL. */
internal fun requestUrlFingerprint(requestDataType: String, endpointOwnerType: String) = Fingerprint(
    definingClass = requestDataType,
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = endpointOwnerType,
            type = "Ljava/lang/String;"
        ),
        methodCall(
            definingClass = $$"Landroid/net/Uri$Builder;",
            name = "appendEncodedPath",
            parameters = listOf("Ljava/lang/String;"),
            returnType = $$"Landroid/net/Uri$Builder;"
        )
    )
)

/** Loads an Android Auto folder again to refresh its contents without disconnecting. */
internal fun mediaBrowserReloadFingerprint(baseServiceType: String) = Fingerprint(
    definingClass = baseServiceType,
    returnType = "V",
    parameters = listOf("Ljava/lang/String;", "L", "Landroid/os/Bundle;"),
    filters = listOf(
        string("onLoadChildren must call detach() or sendResult() before returning for package=")
    )
)

/** MediaBrowserServiceCompat removes a folder subscription, such as when Android Auto leaves the folder. */
internal fun removeSubscriptionFingerprint(connectionType: String) = Fingerprint(
    name = "run",
    returnType = "V",
    parameters = emptyList(),
    filters = listOf(
        checkCast(connectionType),
        fieldAccess(opcode = Opcode.IGET_OBJECT, location = MatchAfterWithin(5)),
        opcode(Opcode.IF_NEZ, MatchAfterWithin(5)),
        string("removeSubscription for callback that isn't registered id=", MatchAfterWithin(5))
    )
)

// Third-party Android Auto apps

/**
 * MusicBrowserService's onGetRoot calls the allowlist check right before logging a rejected app.
 * YTM 9.30 and newer also pass the calling app's UID to onGetRoot and the allowlist check.
 */
internal object MediaBrowserGetRootFingerprint : Fingerprint(
    returnType = "L",
    filters = listOf(
        string("MBS: getRoot() failed. Client not allowlisted: %s"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            returnType = "Z",
            location = MatchBeforeWithin(10)
        )
    )
)

/** Checks whether the allowlist lets a media browser client browse. */
internal fun mediaBrowserClientAllowlistFingerprint(allowlistType: String, clientType: String) = Fingerprint(
    definingClass = allowlistType,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf(clientType),
    filters = listOf(
        methodCall(definingClass = "Ljava/util/Set;", name = "contains")
    )
)

/**
 * Stores the package name of the app that opened the browser or requested playback.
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

// Android Auto search

/**
 * Describes what to search for, which filters to apply and whether to search the user's uploads.
 */
internal object PhoneSearchRequestFingerprint : Fingerprint(
    returnType = "Ljava/lang/String;",
    parameters = emptyList(),
    filters = listOf(
        string("query"),
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Ljava/lang/String;", location = MatchAfterWithin(2)),
        string("params"),
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Ljava/lang/String;", location = MatchAfterWithin(2)),
        string("musicSearchRequestType"),
        fieldAccess(
            type = { SearchRequestTypeFingerprint.originalClassDef.type },
            opcode = Opcode.IGET_OBJECT,
            location = MatchBeforeWithin(7)
        )
    )
)

/**
 * Submits a query from the phone's Search screen. Android Auto reuses this client and its search settings.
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
 * Prepares search results for the phone's Search screen. Android Auto uses the same
 * conversion when it submits a search without opening that screen.
 */
internal fun searchResponseConverterFingerprint(submitSearch: MethodReference) = Fingerprint(
    definingClass = submitSearch.definingClass,
    name = submitSearch.name,
    returnType = submitSearch.returnType,
    parameters = submitSearch.parameterTypes,
    filters = listOf(fieldAccess(opcode = Opcode.SGET_OBJECT))
)

/**
 * Runs a search without opening the phone's Search screen. Android Auto can cancel the
 * pending request when the query changes.
 */
internal fun searchWithFutureFingerprint(submitSearch: MethodReference, converterType: String) = Fingerprint(
    definingClass = submitSearch.definingClass,
    returnType = "Lcom/google/common/util/concurrent/ListenableFuture;",
    parameters = listOf(
        submitSearch.parameterTypes.first(),
        converterType,
        "Ljava/util/concurrent/Executor;",
        submitSearch.parameterTypes.last()
    )
)

/**
 * YouTube Music keeps the server's reply inside its search result object.
 * The patch reads that reply to get each item's playback command.
 */
internal fun searchResponseDecoderFingerprint(requestSenderType: String) = Fingerprint(
    definingClass = requestSenderType,
    parameters = listOf("Lcom/google/protobuf/MessageLite;"),
    returnType = "Ljava/lang/Object;",
    filters = listOf(
        opcode(Opcode.NEW_INSTANCE),
        methodCall(name = "<init>", parameters = listOf("L"), location = MatchAfterWithin(2))
    )
)

/**
 * Selects the same search source as the YouTube Music and Uploads tabs on the phone.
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

/** Returns a completed list of search results to Android Auto. */
internal object SearchResultDeliveryFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Ljava/util/List;"),
    strings = listOf("MBS: SearchResult.sendResult() called multiple times.")
)

/** YTM's ContentSupplier handles requests for folder contents and search results in Android Auto. */
internal object ContentSupplierFingerprint : Fingerprint(
    name = "<clinit>",
    strings = listOf("com/google/android/apps/youtube/music/mediabrowser/content/ContentSupplier"),
)

/** YTM checks the caller before an online search and searches the local Library when offline. */
internal object SearchRequestHandlerFingerprint : Fingerprint(
    classFingerprint = ContentSupplierFingerprint,
    returnType = "V",
    parameters = { listOf(SearchResultDeliveryFingerprint.originalClassDef.type) },
    filters = listOf(
        methodCall("Landroid/text/TextUtils;->isEmpty(Ljava/lang/CharSequence;)Z"),
        fieldAccess(
            definingClass = { SearchResultDeliveryFingerprint.originalClassDef },
            opcode = Opcode.IGET_OBJECT,
            location = MatchAfterWithin(9)
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("Ljava/lang/String;"),
            returnType = "Lcom/google/common/util/concurrent/ListenableFuture;"
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately())
    )
)

// Gemini voice searches

/**
 * Receives requests to play something by name. The patch takes over the Google app's
 * search here while Android Auto is connected.
 */
internal object PlayFromSearchFingerprint : Fingerprint(
    isStatic = false,
    returnType = "V",
    parameters = listOf("Ljava/lang/String;", "Landroid/os/Bundle;"),
    filters = listOf(
        string("MSC: onPlayFromSearch(). appPkg: '%s' query: '%s'"),
        fieldAccess(opcode = Opcode.IGET_OBJECT, location = MatchBeforeWithin(8))
    )
)

/**
 * Lets YouTube Music build the queue and start playback for the result selected by the patch.
 */
internal object PlayFromMediaIdFingerprint : Fingerprint(
    classFingerprint = PlayFromSearchFingerprint,
    isStatic = false,
    returnType = "V",
    parameters = listOf("Ljava/lang/String;", "Landroid/os/Bundle;"),
    filters = listOf(string("MSC: onPlayFromMediaId(). appPkg: '%s' mediaId: '%s'"))
)
