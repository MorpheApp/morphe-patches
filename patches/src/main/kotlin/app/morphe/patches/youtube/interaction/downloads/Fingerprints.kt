/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.interaction.downloads

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.anyInstruction
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import app.morphe.patches.youtube.video.information.ChannelInformationFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

internal object YouTubeOfflineVideoEndpointFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(
        "Ljava/util/Map;",
        "L",
        "Ljava/lang/String", // Video ID
        "L", // Action
    ),
    filters = listOf(
        anyInstruction(
            string("Unsupported Offline Video Action: "), // 21.14 and lower
            string("Unsupported Offline Video Action: %s") // 21.15+
        )
    )
)

/**
 * Builds the play command of a Downloads card, which starts at the position saved in Downloads.
 */
internal object OfflineDownloadCardCommandFingerprint : Fingerprint(
    filters = listOf(
        // Calculates the start time in seconds from the length and the saved position.
        methodCall(opcode = Opcode.INVOKE_STATIC, parameters = listOf("J", "J"), returnType = "F"),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        string(DOWNLOADS_PLAYLIST_ID, location = MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("Ljava/lang/String;", "Ljava/lang/String;", "I", "F"),
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * The PlaybackStartDescriptor toString(), which logs the video ID and then the playlist ID.
 */
internal object PlaybackStartDescriptorIdsFingerprint : Fingerprint(
    name = "toString",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Ljava/lang/String;",
    filters = listOf(
        methodCall(smali = "Ljava/util/Locale;->getDefault()Ljava/util/Locale;"),
        methodCall(returnType = "Ljava/lang/String;", parameters = listOf()), // Video ID.
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        methodCall( // Playlist ID.
            returnType = "Ljava/lang/String;",
            parameters = listOf(),
            location = MatchAfterImmediately()
        ),
        // 21.49+ adds the embedded player mode at the end.
        string(
            "PlaybackStartDescriptor:\n  VideoId:%s\n  PlaylistId:%s\n  Index:%d\n  VideoIds:%s",
            StringComparisonType.STARTS_WITH
        )
    )
)

/**
 * 21.46+
 *
 * Runnable of the worker that loads the saved player response of a saved video
 * and returns it to the callback.
 */
internal object OfflinePlaybackWorkerRunnableFingerprint : Fingerprint(
    name = "run",
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = { PlaybackStartDescriptorIdsFingerprint.originalClassDef.type }
        ),
        // Returns the Downloads entry of a video ID from the store of the current account.
        methodCall(parameters = listOf("Ljava/lang/String;"), returnType = "L"),
        // Callback with the player response, after which the method returns.
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf("Ljava/lang/Object;", "Ljava/lang/Object;"),
            returnType = "V"
        ),
        opcode(Opcode.RETURN_VOID, location = MatchAfterImmediately()),
        string("Unplayable Video")
    )
)

/**
 * 21.46+
 *
 * Reads the worker of its Runnable.
 * Must be matched against the method of [OfflinePlaybackWorkerRunnableFingerprint].
 */
internal fun offlinePlaybackRunnableWorkerFingerprint(workerType: String) = Fingerprint(
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = workerType)
    )
)

/**
 * 21.45 and older.
 *
 * Loads the saved player response of a saved video and returns it to the callback.
 */
internal object OfflinePlaybackWorkerLegacyFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = { listOf(PlaybackStartDescriptorIdsFingerprint.originalClassDef.type, "L") },
    filters = listOf(
        // Callback with the player response, after which the method returns.
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf("Ljava/lang/Object;", "Ljava/lang/Object;"),
            returnType = "V"
        ),
        opcode(Opcode.RETURN_VOID, location = MatchAfterImmediately()),
        string("Unplayable Video")
    )
)

/**
 * 21.45 and older.
 *
 * Returns the Downloads entry of a video ID from the store of the current account.
 */
internal fun offlinePlaybackEntryLegacyFingerprint(workerType: String) = Fingerprint(
    definingClass = workerType,
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf("Ljava/lang/String;"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            smali = "Lcom/google/common/util/concurrent/ListenableFuture;->get(JLjava/util/concurrent/TimeUnit;)Ljava/lang/Object;"
        )
    )
)

/**
 * Returns the saved playlist of a playlist ID with its videos, or the Downloads list.
 */
internal object SavedPlaylistVideosFingerprint : Fingerprint(
    returnType = "Landroid/util/Pair;",
    parameters = listOf(),
    filters = listOf(
        methodCall(smali = "Landroid/text/TextUtils;->isEmpty(Ljava/lang/CharSequence;)Z"),
        // Playlists of the store of the account.
        methodCall(opcode = Opcode.INVOKE_INTERFACE, parameters = listOf(), returnType = "L"),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        // Saved playlist of the playlist ID, or null if it's not saved.
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf("Ljava/lang/String;"),
            returnType = "L",
            location = MatchAfterImmediately()
        ),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf("Ljava/lang/String;"),
            returnType = "Ljava/util/List;"
        ),
        string(DOWNLOADS_PLAYLIST_ID)
    )
)

/**
 * Matched against the method that returns the Downloads entry of a video ID,
 * for the store of the current account.
 */
internal fun offlineStoreGetterFingerprint(storeType: String) = Fingerprint(
    filters = listOf(
        methodCall(definingClass = "this", parameters = listOf(), returnType = storeType)
    )
)

/**
 * Copies the position of a Downloads entry to the playback position record (entity type 76).
 */
internal fun offlineDownloadPositionCopyFingerprint(entryType: String) = Fingerprint(
    returnType = "Lj$/util/Optional;",
    parameters = listOf(entryType),
    filters = listOf(
        literal(76),
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, parameters = listOf("Ljava/lang/String;"), returnType = "V"),
        // Saved position in seconds.
        fieldAccess(opcode = Opcode.IGET_WIDE, definingClass = entryType, location = MatchAfterImmediately()),
        methodCall(
            smali = "Ljava/lang/Long;->valueOf(J)Ljava/lang/Long;",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Length of the video in milliseconds, from the length in seconds.
 */
internal fun offlineDownloadDurationFingerprint(playerResponseModelClass: String) = Fingerprint(
    definingClass = playerResponseModelClass,
    returnType = "J",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            definingClass = "Ljava/util/concurrent/TimeUnit;",
            name = "SECONDS"
        ),
        methodCall( // Length in seconds.
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = "this",
            returnType = "I",
            parameters = listOf(),
            location = MatchAfterImmediately()
        ),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        opcode(Opcode.INT_TO_LONG, location = MatchAfterImmediately()),
        methodCall(
            smali = "Ljava/util/concurrent/TimeUnit;->toMillis(J)J",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * LocalDirector loadVideo(), which calls the method that loads the player response.
 */
internal fun localDirectorLoadFingerprint(playerResponseModelType: String, descriptorType: String) = Fingerprint(
    classFingerprint = ChannelInformationFingerprint,
    returnType = "V",
    parameters = listOf(playerResponseModelType, descriptorType),
    // Not a filter, as the exception is before the call in some versions, such as 21.40.
    strings = listOf("loadVideo() called on LocalDirector in wrong state"),
    filters = listOf(
        methodCall(definingClass = "this", parameters = listOf("L", descriptorType), returnType = "V")
    )
)

/**
 * Matched against the method that loads the player response, for the player of the load target.
 */
internal fun localDirectorLoadPlayerFingerprint(loadTargetType: String, playerResponseModelType: String) = Fingerprint(
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = loadTargetType),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            returnType = playerResponseModelType,
            parameters = listOf(),
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Matched against the method that loads the player response,
 * for the first write of the start time and the call that starts playback.
 */
internal fun localDirectorStartPlaybackFingerprint(descriptorType: String, playerType: String) = Fingerprint(
    filters = listOf(
        // Start time the playback was requested with, such as of a link with a timestamp.
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = descriptorType,
            parameters = listOf(),
            returnType = "J"
        ),
        opcode(Opcode.MOVE_RESULT_WIDE, location = MatchAfterImmediately()),
        anyInstruction(
            // Start time setter.
            methodCall(opcode = Opcode.INVOKE_STATIC, parameters = listOf(playerType, "J"), returnType = "V"),
            // The setter inlined, such as in 21.49.
            fieldAccess(opcode = Opcode.IPUT_WIDE, type = "J")
        ),
        methodCall(definingClass = "this", parameters = listOf("Z", "I", playerType), returnType = "V")
    )
)

/**
 * Saves or removes a playlist, such as from the Download button of a playlist page header.
 */
internal object YouTubeOfflinePlaylistEndpointFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(
        "L",
        "Ljava/util/Map;",
        "Ljava/lang/String;", // Playlist ID
        "L", // Action
    ),
    filters = listOf(
        anyInstruction(
            string("Unsupported Offline Playlist Action: "), // 20.x
            string("Unsupported Offline Playlist Action: %d") // 21.x
        )
    )
)

/**
 * Matches the offline playlist endpoint method, to find the call that saves a playlist with its offlineability
 * renderer. The quality picker of the playlist is shown by the called method.
 */
internal object SaveOfflinePlaylistCallFingerprint : Fingerprint(
    classFingerprint = YouTubeOfflinePlaylistEndpointFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(
        "L",
        "Ljava/util/Map;",
        "Ljava/lang/String;",
        "L",
    ),
    filters = listOf(
        methodCall(
            parameters = listOf(
                "Ljava/lang/String;", // Playlist ID
                "L", // Offlineability renderer
                "L",
                "L"
            ),
            returnType = "V"
        )
    )
)

/**
 * Matches the action that adds a playlist to Downloads. It ends without adding videos if the playlist is already saved.
 */
internal object AddOfflinePlaylistActionFingerprint : Fingerprint(
    interfaces = listOf("Ljava/util/concurrent/Callable;"),
    returnType = "Ljava/lang/Object;",
    parameters = listOf(),
    filters = listOf(
        // The saved playlist, or null.
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("Ljava/lang/String;"),
            returnType = "L"
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately()),
        opcode(Opcode.IF_EQZ, MatchAfterImmediately()),
        opcode(Opcode.RETURN_OBJECT, MatchAfterWithin(20)),
        string("[Offline] Failed inserting playlist ", StringComparisonType.STARTS_WITH)
    )
)

/**
 * Matches the method that adds the videos to saved playlists that were added to the playlists since,
 * and removes the videos that were removed.
 */
internal object RefreshOfflinePlaylistsFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf(
        "L", // Account
        "Ljava/util/List;", // Playlist IDs
        "Ljava/util/Map;",
        "Ljava/util/Map;",
        "Z",
        "Z" // If the server is not asked which playlists changed
    ),
    filters = listOf(
        string("[Offline] Playlist size doesn't match number of playlist videos")
    )
)

/**
 * Filters of the code that decides if a sync saves the videos that were added to a saved playlist since.
 * It does not save them if the saved playlist already has a video that is not saved.
 */
private val syncOfflinePlaylistFilters = listOf(
    methodCall(smali = "Ljava/util/Map;->get(Ljava/lang/Object;)Ljava/lang/Object;"),
    opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately()),
    checkCast("Ljava/lang/Integer;", MatchAfterImmediately()),
    opcode(Opcode.IF_EQZ, MatchAfterWithin(1)),
    methodCall(smali = "Ljava/lang/Integer;->intValue()I", location = MatchAfterImmediately()),
    opcode(Opcode.IF_EQ, MatchAfterWithin(4)),
    // Number of videos of the playlist that are not saved.
    methodCall(
        opcode = Opcode.INVOKE_VIRTUAL,
        parameters = listOf("Ljava/lang/String;"),
        returnType = "I",
        location = MatchAfterImmediately()
    ),
    opcode(Opcode.MOVE_RESULT, MatchAfterImmediately()),
    opcode(Opcode.IF_LEZ, MatchAfterImmediately())
)

/**
 * Same method as [RefreshOfflinePlaylistsFingerprint].
 */
internal object SyncOfflinePlaylistsFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf("L", "Ljava/util/List;", "Ljava/util/Map;", "Ljava/util/Map;", "Z", "Z"),
    filters = syncOfflinePlaylistFilters
)

/**
 * Matches the sync that the app runs without the actions of Downloads.
 */
internal object SyncOfflinePlaylistsRunnableFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    name = "run",
    returnType = "V",
    parameters = listOf(),
    filters = syncOfflinePlaylistFilters
)

/**
 * Asks the server now which saved playlists changed, and syncs the changed playlists.
 * Matches both schedulers of the app, which a server flag picks from.
 */
internal object CheckOfflinePlaylistsNowFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Ljava/lang/String;"), // Identity of the account
    filters = listOf(
        string("forceSync"),
        string("offline_pas", StringComparisonType.STARTS_WITH)
    )
)

/**
 * Checks the saved playlists, and syncs the playlists that changed for the server, or all playlists.
 */
internal object SyncOfflinePlaylistsCheckFingerprint : Fingerprint(
    returnType = "I",
    parameters = listOf(
        "Ljava/lang/String;", // Identity of the account
        "L",
        "Z" // If all playlists are synced
    ),
    filters = listOf(
        string("[Offline] PlaylistSyncCheckRequest failed")
    )
)

/**
 * Schedules the next check of the saved playlists with the interval of the server,
 * when the saved videos of an account are loaded. Matches both schedulers of the app.
 */
internal object ScheduleOfflinePlaylistsCheckFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Ljava/lang/String;"), // Identity of the account
    filters = listOf(
        string("offline_pas", StringComparisonType.STARTS_WITH),
        methodCall(
            parameters = listOf("Ljava/lang/String;"),
            returnType = "J"
        )
    )
)

/**
 * Matches the offline video endpoint method, to find the call that saves a video with its offlineability renderer.
 * The quality picker and the Premium upsell of the video are both shown by the called method.
 */
internal object SaveOfflineVideoCallFingerprint : Fingerprint(
    classFingerprint = YouTubeOfflineVideoEndpointFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(
        "Ljava/util/Map;",
        "L",
        "Ljava/lang/String",
        "L",
    ),
    filters = listOf(
        methodCall(
            parameters = listOf(
                "Ljava/lang/String;", // Video ID
                "L", // Offlineability renderer
                "L",
                "L",
                "L",
                "I"
            ),
            returnType = "V"
        )
    )
)

/**
 * Resolves a command with the first command mapping that supports it.
 */
internal object ResolveCommandFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L", "Ljava/util/Map;"),
    filters = listOf(
        anyInstruction(
            string("Unknown command not resolved"), // 20.x
            string("Unknown command not resolved %s") // 21.x
        )
    )
)

/**
 * Response callback of the 'ypc/get_offline_upsell' endpoint.
 */
internal object OfflineUpsellResponseFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Ljava/lang/Object;"),
    filters = listOf(
        checkCast("L"), // Response.
        literal(131899791), // Upsell renderer of the response.
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this"), // Endpoint command.
        string("YpcGetOfflineUpsellResponse_videoIdKey")
    )
)

/**
 * Reads the player response a video is saved with from the cache, or fetches it and puts it into the cache.
 * 21.47+ can also share a fetch that is in progress, and then caches a compressed copy.
 */
internal object OfflinePlayerResponseFingerprint : Fingerprint(
    classFingerprint = FetchContentLengthFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf("L"),
    filters = listOf(
        // Cache read.
        methodCall(
            parameters = listOf("Ljava/lang/Object;"),
            returnType = "Lcom/google/common/util/concurrent/ListenableFuture;"
        ),
        // Cache write.
        methodCall(
            parameters = listOf("Ljava/lang/Object;", "Ljava/lang/Object;"),
            returnType = "Lcom/google/common/util/concurrent/ListenableFuture;"
        ),
        // Callback of the cache write.
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf(
                "Lcom/google/common/util/concurrent/ListenableFuture;",
                "Ljava/util/concurrent/Executor;",
                "L"
            ),
            returnType = "V",
            location = MatchAfterWithin(8)
        )
    )
)

/**
 * Fetches the player response. 21.47+ has two calls.
 * Must be used with the method of [OfflinePlayerResponseFingerprint].
 */
internal fun offlinePlayerResponseFetchCall(playerResponseModel: String) = methodCall(
    parameters = listOf("L"),
    returnType = playerResponseModel
)

/**
 * Updates the offline state of a saved video with the state of the 'player/refresh' response.
 * Matches two methods, one for each of the two ways the app refreshes saved videos.
 */
internal object UpdateOfflineVideoPolicyFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(
        "L",
        "J", // Time of the refresh.
        "L", // Offline state.
        "L" // Video policy.
    ),
    filters = listOf(
        anyInstruction(
            string("[Offline] UpdateVideoPolicy failed for video "), // 20.x
            string("[Offline] UpdateVideoPolicy failed for video %s") // 21.x
        )
    )
)

/**
 * The offline setting category of YouTube Settings > Background & downloads.
 */
internal object OfflineSettingCategoryToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("OfflineSettingCategory{isFullHdFormatOptionAvailable=")
    )
)

/**
 * Parameters are in the order of the fields in [OfflineSettingCategoryToStringFingerprint].
 */
internal object OfflineSettingCategoryConstructorFingerprint : Fingerprint(
    classFingerprint = OfflineSettingCategoryToStringFingerprint,
    name = "<init>",
    parameters = listOf(
        "Z", // Full HD format option is available.
        "Z", // Recommendations are enabled.
        "Z", // Download quality is enabled.
        "Z", // Smart downloads are displayed.
        "L",
        "L",
        "L"
    )
)

/**
 * Shows the bottom sheet of a ShowActionSheetCommand. If bit 512 of the command is set,
 * the field read after it tells the sheet to skip the collapsed state and open fully expanded.
 */
internal object ShowActionSheetCommandFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        string("ShowActionSheetCommand needs to provided."),
        literal(512, opcodes = listOf(Opcode.AND_INT_LIT16)),
        fieldAccess(opcode = Opcode.IGET_BOOLEAN)
    )
)

/**
 * Creates the ShowActionSheetCommand of the quality picker of a download.
 */
internal object DownloadQualityPickerCommandFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    filters = listOf(
        resourceLiteral(ResourceType.RAW, "download_options_picker_footer_element_android"),
        // Sets the bit of the footer of the command.
        fieldAccess(opcode = Opcode.IPUT, type = "I")
    )
)

/**
 * Creates the offline setting category of [OfflineSettingCategoryToStringFingerprint]
 * from the setting category of the server.
 */
internal object OfflineSettingCategoryFromProtoFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = { OfflineSettingCategoryToStringFingerprint.originalClassDef.type },
    parameters = listOf("L")
)

/**
 * Creates the setting categories of YouTube Settings from the settings of the server,
 * for both kinds of settings the settings response has.
 */
internal object SettingCategoriesFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "Ljava/util/List;",
    parameters = listOf("[Ljava/lang/Object;", "L"),
    filters = listOf(
        opcode(Opcode.ARRAY_LENGTH),
        // Setting categories of a setting.
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf("Ljava/lang/Object;"),
            returnType = "Ljava/lang/Object;"
        ),
        checkCast("Ljava/util/Collection;", location = MatchAfterWithin(3)),
        methodCall(
            smali = "Ljava/util/List;->addAll(Ljava/util/Collection;)Z",
            location = MatchAfterImmediately()
        ),
        opcode(Opcode.RETURN_OBJECT)
    )
)

/**
 * Creates a player response model from the bytes of a player response.
 */
internal fun playerResponseModelFromBytesFingerprint(playerResponseModel: String) = Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = playerResponseModel,
    parameters = listOf("[B", "J"),
    filters = listOf(
        methodCall(
            parameters = listOf("[B", "Lcom/google/protobuf/MessageLite;"),
            returnType = "Lcom/google/protobuf/MessageLite;"
        ),
        // Player response. YT Music 9.45+ has another method with these parameters,
        // which parses with a fallback and casts another object much later.
        opcode(Opcode.CHECK_CAST, location = MatchAfterWithin(2))
    )
)

internal fun playerResponseGetterFingerprint(playerResponseModelClass: String, playerResponse: String) = Fingerprint(
    definingClass = playerResponseModelClass,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = playerResponse,
    parameters = listOf()
)

/**
 * Reads the interaction logger from the context of a command, as the interaction logger interface.
 */
internal object InteractionLoggerContextFingerprint : Fingerprint(
    filters = listOf(
        string("com.google.android.libraries.youtube.logging.interaction_logger"),
        opcode(Opcode.CONST_CLASS, location = MatchAfterImmediately())
    )
)

/**
 * Extension method, that returns the interaction logger that logs nothing.
 */
internal object NoOpInteractionLoggerFingerprint : Fingerprint(
    definingClass = EXTENSION_IN_APP_DOWNLOADS_CLASS,
    name = "getNoOpInteractionLogger",
    returnType = "Ljava/lang/Object;",
    parameters = listOf()
)

/**
 * Fetches the content length of a stream, if the server did not give it.
 */
internal object FetchContentLengthFingerprint : Fingerprint(
    returnType = "L",
    filters = listOf(
        string("fetchContentLengthIfNecessary failed")
    )
)

/**
 * Picks the stream of a download quality, either the video stream or the audio stream.
 * Used by the quality picker and when the download starts.
 */
internal object DownloadStreamSelectorFingerprint : Fingerprint(
    classFingerprint = FetchContentLengthFingerprint,
    returnType = "L",
    parameters = listOf(
        "I", // Height of the quality.
        "I", // Max height.
        "I", // Audio quality.
        "L", // Streaming data.
        "Z", // Audio stream.
        "L"  // Player config.
    )
)

/**
 * Picks the video and audio streams when a download starts, and pairs them.
 */
internal object DownloadTransferStreamsFingerprint : Fingerprint(
    returnType = "L",
    parameters = listOf(
        "I", // Height of the quality.
        "I", // Audio quality.
        "Ljava/lang/String;", // Audio track.
        "Ljava/lang/String;", // Video ID.
        "L", // Streaming data.
        "L", // Player config.
        "L",
        "Z"
    ),
    filters = listOf(
        // Picks the streams.
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf("L", "L", "L")
        ),
        // Pairs the video stream with the audio stream.
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            name = "<init>",
            parameters = listOf("L", "L"),
            location = MatchAfterWithin(30)
        ),
        string("Stream pair could not be found.")
    )
)
