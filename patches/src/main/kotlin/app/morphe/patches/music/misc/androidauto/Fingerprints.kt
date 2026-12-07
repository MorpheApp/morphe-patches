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
import app.morphe.patcher.string
import app.morphe.patches.music.misc.mediabrowser.MEDIA_DESCRIPTION_CONSTRUCTOR_CALL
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

// Android Auto search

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
