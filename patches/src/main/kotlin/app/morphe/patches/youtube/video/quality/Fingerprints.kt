/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.video.quality

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import app.morphe.patches.shared.CurrentAudioVideoFormatToStringFingerprint
import app.morphe.patches.shared.initialResolutionField
import app.morphe.patches.shared.misc.videoinformation.VideoQualityFingerprint
import app.morphe.patches.youtube.video.information.PlaybackStartDescriptorToStringFingerprint
import app.morphe.patches.youtube.video.information.SetVideoQualityFingerprint
import app.morphe.patches.youtube.video.information.VideoQualitySetterFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

internal object NewFlyoutMenuFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45712556)
    )
)

/**
 * If this flag is off, the initial video quality of the playback start parameters is ignored
 * and YouTube automatically chooses the quality when the video starts.
 */
internal object InitialVideoQualityFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45408049L)
    )
)

/**
 * 'Video quality preferences' setting of YouTube settings
 * (Auto, Higher picture quality, Data saver or Advanced).
 */
internal object VideoQualitySettingEnumFingerprint : Fingerprint(
    name = "<clinit>",
    filters = listOf(
        string("VIDEO_QUALITY_SETTING_ADVANCED_MENU"),
        fieldAccess( // VIDEO_QUALITY_SETTING_ADVANCED_MENU enum value.
            opcode = Opcode.SPUT_OBJECT,
            definingClass = "this",
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * The video quality setting of [VideoQualitySettingEnumFingerprint].
 */
private val videoQualitySettingType
    get() = VideoQualitySettingEnumFingerprint.originalClassDef.type

/**
 * Video quality setting used for a video ID, sent with the SABR requests.
 * It returns the video quality setting of [VideoQualitySettingEnumFingerprint].
 */
internal object VideoQualitySettingFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = { videoQualitySettingType },
    parameters = listOf("Ljava/lang/String;"),
    filters = listOf(
        methodCall(
            definingClass = "Ljava/util/Map;",
            name = "get"
        ),
        checkCast({ videoQualitySettingType })
    )
)

/**
 * Event of the player when the video quality setting changes, such as when a video loads.
 * The quality is 'Auto' (-2), as the event has no quality, unlike the event of a quality
 * selected in the quality menu.
 */
internal object VideoQualitySettingChangedEventFingerprint : Fingerprint(
    name = "<init>",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    parameters = { listOf(videoQualitySettingType, "Z") },
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = { videoQualitySettingType }
        ),
        literal(-2)
    )
)

/**
 * State of the quality menu of regular videos: the qualities, the quality playing, the video
 * quality setting and the quality selected, which the menu shows with a check mark.
 * The quality selected is the quality of the last quality event ([VideoQualitySettingChangedEventFingerprint]),
 * found by its formats or else by its resolution.
 */
internal object QualityMenuSelectedQualityFingerprint : Fingerprint(
    filters = listOf(
        methodCall(smali = "Lj$/util/Optional;->orElse(Ljava/lang/Object;)Ljava/lang/Object;"),
        fieldAccess( // Resolution of the quality event.
            opcode = Opcode.IGET,
            definingClass = { VideoQualitySettingChangedEventFingerprint.originalClassDef.type },
            type = "I",
            location = MatchAfterWithin(8)
        ),
        methodCall(
            definingClass = "Lj$/util/stream/Stream;",
            name = "filter",
            location = MatchAfterWithin(8)
        ),
        methodCall(
            smali = "Lj$/util/Optional;->orElse(Ljava/lang/Object;)Ljava/lang/Object;",
            location = MatchAfterWithin(5)
        ),
        fieldAccess( // Video quality setting of the quality event.
            opcode = Opcode.IGET_OBJECT,
            definingClass = { VideoQualitySettingChangedEventFingerprint.originalClassDef.type },
            type = { videoQualitySettingType }
        )
    )
)

internal const val CLIENT_ABR_STATE_CLASS =
    $$"Lcom/google/android/apps/youtube/proto/ClientAbrStateOuterClass$ClientAbrState;"

/**
 * Client ABR state of the SABR requests sent while the video plays.
 */
internal object ClientAbrStateFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = CLIENT_ABR_STATE_CLASS,
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = CLIENT_ABR_STATE_CLASS,
            type = $$"Lcom/google/android/apps/youtube/proto/streaming/MediaCapabilitiesOuterClass$MediaCapabilities;"
        )
    )
)

/**
 * Quality last selected in the quality menu, kept by YouTube for the next videos.
 * The player uses it as a fixed quality, and it is sent with the SABR requests.
 * The direction is how the selected quality compares to the quality playing when it was selected.
 */
internal object LastSelectedVideoQualityConstructorFingerprint : Fingerprint(
    name = "<init>",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    parameters = listOf("L", "I", "L"),
    filters = listOf(
        fieldAccess( // Time the quality was selected.
            opcode = Opcode.IPUT_WIDE,
            definingClass = "this",
            type = "J"
        ),
        fieldAccess( // Video ID the quality was selected for.
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;"
        ),
        string("last_playback_start_timestamp"),
        fieldAccess( // Time the last playback started.
            opcode = Opcode.IPUT_WIDE,
            definingClass = "this",
            type = "J"
        ),
        fieldAccess( // Resolution of the quality.
            opcode = Opcode.IPUT,
            definingClass = "this",
            type = "I"
        ),
        fieldAccess( // Direction of the quality change.
            opcode = Opcode.IPUT,
            definingClass = "this",
            type = "I"
        )
    )
)

/**
 * Chooses the qualities allowed by the player, when the video starts and again while it plays:
 * the quality last selected in the quality menu ([LastSelectedVideoQualityConstructorFingerprint]),
 * or an automatic quality. It reads the video quality setting with [VideoQualitySettingFingerprint].
 */
internal object VideoQualityConstraintFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    parameters = listOf("Z", "L", "Ljava/lang/String;", "L"),
    filters = listOf(
        methodCall(returnType = { LastSelectedVideoQualityConstructorFingerprint.originalClassDef.type }),
        methodCall(reference = { VideoQualitySettingFingerprint.originalMethod })
    )
)

/**
 * The quality constraint that [VideoQualityConstraintFingerprint] returns.
 */
private val videoQualityConstraintType
    get() = VideoQualityConstraintFingerprint.originalMethod.returnType

internal const val SELECTABLE_FORMATS_TYPE =
    $$"Lcom/google/android/apps/youtube/proto/streaming/SelectableFormatsOuterClass$SelectableFormats;"

/**
 * Chooses the formats the SABR player asks the server for, from the quality constraint,
 * the formats of the video and the media capabilities of the device.
 * 20.26 also has a method with one parameter less that calls it.
 */
internal object SabrFormatSelectionFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    filters = listOf(
        methodCall(definingClass = { videoQualityConstraintType }, returnType = "Z", parameters = listOf("I"))
    ),
    custom = { method, _ ->
        val types = method.parameterTypes.map { it.toString() }
        val index = types.indexOf(SELECTABLE_FORMATS_TYPE)
        types.getOrNull(0) == videoQualityConstraintType
                && types.getOrNull(index - 2) == "Ljava/util/List;"
                && types.getOrNull(index - 1) == "Ljava/util/List;"
                && types.getOrNull(index + 1) ==
                $$"Lcom/google/android/apps/youtube/proto/streaming/MediaCapabilitiesOuterClass$MediaCapabilities;"
    }
)

/**
 * Equality of the quality constraints, which compares the quality range first.
 */
internal object VideoQualityConstraintEqualsFingerprint : Fingerprint(
    definingClass = { videoQualityConstraintType },
    name = "equals",
    filters = listOf(
        fieldAccess( // Quality range.
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this"
        )
    )
)

/**
 * The quality range of a quality constraint, the field [VideoQualityConstraintEqualsFingerprint] compares first.
 */
private val videoQualityRangeType
    get() = VideoQualityConstraintEqualsFingerprint.instructionMatches.first().fieldReference.type

/**
 * Constructor of the quality range of a quality constraint, from the highest to the lowest quality.
 */
internal object VideoQualityRangeConstructorFingerprint : Fingerprint(
    definingClass = { videoQualityRangeType },
    name = "<init>",
    parameters = listOf("I", "I", "I", "L"),
    filters = listOf(
        fieldAccess( // Highest quality.
            opcode = Opcode.IPUT,
            definingClass = "this",
            type = "I"
        ),
        fieldAccess( // Lowest quality.
            opcode = Opcode.IPUT,
            definingClass = "this",
            type = "I",
            location = MatchAfterImmediately()
        ),
        fieldAccess( // Mode.
            opcode = Opcode.IPUT,
            definingClass = "this",
            type = "I",
            location = MatchAfterImmediately()
        ),
        fieldAccess( // Formats.
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Constructor of the quality constraint with all its fields.
 */
internal object VideoQualityConstraintConstructorFingerprint : Fingerprint(
    definingClass = { videoQualityConstraintType },
    name = "<init>",
    parameters = {
        listOf(
            videoQualityRangeType, videoQualityRangeType, "Z", "Ljava/lang/String;", "I", "I", "J", "I", "I", "L"
        )
    },
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_WIDE,
            definingClass = "this",
            type = "J"
        ),
        fieldAccess( // Last field.
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this"
        )
    )
)

/**
 * Copy of the quality constraint that allows only one quality.
 */
internal object FixedVideoQualityConstraintFingerprint : Fingerprint(
    definingClass = { videoQualityConstraintType },
    returnType = { videoQualityConstraintType },
    parameters = { listOf("I") }
)

internal object ShortsQualityChangeObserverPrimaryFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45387052)
    )
)

internal object ShortsQualityChangeObserverSecondaryFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45399743)
    )
)

/**
 * If this flag is off, the qualities of the quality menu have no formats, and the player ignores
 * the formats of the quality last selected and finds the quality only by its resolution.
 */
internal object QualityFormatsFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45400072)
    )
)

/**
 * The method of the player that sets the video formats to play, and clears the buffered video
 * if the parameter is true.
 */
internal object PlaybackControllerSetVideoFormatsFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf("Z"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Lcom/google/android/libraries/youtube/media/interfaces/PlaybackController;"
        ),
        opcode(Opcode.IF_NEZ, location = MatchAfterImmediately()),
        // The parameter, if the buffered video is cleared.
        opcode(Opcode.IF_EQZ, location = MatchAfterWithin(3)),
        opcode(Opcode.SGET_OBJECT, location = MatchAfterImmediately()) // Video track type.
    )
)

/**
 * The method of the async media fetch controller that sets the video formats to play.
 * If the flag is on, the method sets the formats itself instead of calling
 * [PlaybackControllerSetVideoFormatsFingerprint], and clears the buffered video
 * if the boolean parameter is true.
 */
internal object AsyncMediaFetchControllerSetVideoFormatsFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L", "Z"),
    filters = listOf(
        literal(45779716)
    )
)

/**
 * The method of the player that clears the buffered media of a track, and buffers it again
 * from the time the video started or was last seeked to.
 */
internal fun playbackControllerClearBufferFingerprint(bufferManagerClass: String) = Fingerprint(
    returnType = "V",
    filters = listOf(
        // Stops the media requests.
        methodCall(definingClass = "this", returnType = "V", parameters = listOf()),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = bufferManagerClass
        ),
        string("setStartTimeUs with disposed BufferManager")
    )
)

/**
 * 21.46+ obfuscates the classes of the media player.
 *
 * The player gets the buffered media of a track from the buffer manager,
 * and clears it after the segment that contains a time.
 */
internal object MediaSegmentHolderDiscardBufferAfterSegmentFingerprint : Fingerprint(
    filters = listOf(
        string("discardBufferAfterCurrentSegment with disposed BufferManager"),
        // Returns the buffered media of a track.
        methodCall(
            returnType = "L",
            parameters = listOf("L"),
            location = MatchAfterWithin(10)
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        methodCall(
            returnType = "V",
            parameters = listOf("J"),
            location = MatchAfterImmediately()
        )
    )
)

internal const val MEDIA_SEGMENT_HOLDER_LEGACY_CLASS =
    "Lcom/google/android/libraries/youtube/media/player/exo2/platypus/mediapush/MediaSegmentHolder;"

/**
 * 21.17 - 21.45
 *
 * The call to the method of the buffered media of a track that clears it after the segment
 * that contains a time. Before 21.44 it is called from a method of the buffer manager,
 * and 21.44+ inlines that method into the player.
 */
internal object MediaSegmentHolderDiscardBufferAfterSegmentLegacyFingerprint : Fingerprint(
    filters = listOf(
        string("discardBufferAfterCurrentSegment with disposed BufferManager"),
        methodCall(
            definingClass = MEDIA_SEGMENT_HOLDER_LEGACY_CLASS,
            returnType = "V",
            parameters = listOf("J")
        )
    )
)

/**
 * 21.17 - 21.45
 *
 * The method of the buffer manager that returns the buffered media of a track.
 */
internal object BufferManagerGetMediaSegmentHolderLegacyFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/libraries/youtube/media/player/exo2/platypus/mediapush/BufferManagerImpl;",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = MEDIA_SEGMENT_HOLDER_LEGACY_CLASS,
    parameters = listOf("L")
)

/**
 * 21.17 - 21.42
 *
 * The method of the buffered media of an audio or video track that clears
 * the media before the segment that contains a time.
 */
internal object SampleHolderDiscardBufferBeforeSegmentLegacyFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/libraries/youtube/media/player/exo2/platypus/mediapush/SampleHolder;",
    returnType = "V",
    parameters = listOf("J"),
    filters = listOf(
        methodCall(smali = "Ljava/lang/Math;->min(JJ)J"),
        methodCall(smali = "Ljava/util/List;->subList(II)Ljava/util/List;"),
        methodCall(smali = "Ljava/util/List;->clear()V")
    )
)

/**
 * 21.43+
 *
 * Same as [SampleHolderDiscardBufferBeforeSegmentLegacyFingerprint],
 * with the parameters: time, playback time and size of the media kept before the playback time.
 */
internal object SampleHolderDiscardBufferBeforeSegmentFingerprint : Fingerprint(
    classFingerprint = Fingerprint(
        strings = listOf(
            "SampleHolder: timestamp regression on incoming segment push: " +
                    "incomingStartUs=%d, lastBufferedEndTimeUs=%d"
        )
    ),
    returnType = "V",
    parameters = listOf("J", "J", "J"),
    filters = listOf(
        methodCall(definingClass = "this", returnType = "Z", parameters = listOf("J", "J", "J")),
        methodCall(definingClass = "this", returnType = "V", parameters = listOf("J", "J", "J"))
    )
)

/**
 * The method of the buffered media of a track that saves the end time of its first segment.
 * The media before a time is cleared only if the time is after it.
 */
internal fun mediaSegmentHolderSetFirstSegmentEndTimeFingerprint(mediaSegmentHolderClass: String) = Fingerprint(
    definingClass = mediaSegmentHolderClass,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(smali = "Ljava/util/List;->isEmpty()Z"),
        // End time of the buffered media segment.
        methodCall(returnType = "J", parameters = listOf()),
        fieldAccess(opcode = Opcode.IPUT_WIDE, definingClass = "this", type = "J")
    )
)

/**
 * The method of the media source that clears the media buffered before the playback time,
 * called by the player while the video is loaded.
 */
internal fun mediaPushMediaSourceDiscardBufferFingerprint(bufferManagerClass: String) = Fingerprint(
    returnType = "V",
    // The playback time, and in 21.50+ another parameter before it.
    filters = listOf(
        // Time of a live stream that is not set.
        fieldAccess(opcode = Opcode.SGET_WIDE, type = "J"),
        // 21.50+ also reads the buffer manager before, for other checks.
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = bufferManagerClass),
        methodCall(smali = "Ljava/lang/Math;->max(JJ)J", location = MatchAfterWithin(8))
    )
)

/**
 * The player in front saves the client playback nonce (CPN) of the video of each video stage event,
 * in the method that also gives the video ID of the player (VideoIdFingerprint).
 * An ad saves its own CPN in another branch.
 */
internal fun getPlayingVideoCpnFingerprint(videoIdMethod: MethodReference) = object : Fingerprint(
    definingClass = videoIdMethod.definingClass,
    name = videoIdMethod.name,
    returnType = "V",
    parameters = videoIdMethod.parameterTypes.map { it.toString() },
    filters = listOf(
        fieldAccess( // CPN of the video of the event.
            opcode = Opcode.IGET_OBJECT,
            definingClass = videoIdMethod.parameterTypes.first().toString(),
            type = "Ljava/lang/String;"
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = MatchAfterImmediately()
        )
    )
) {}

internal fun getCurrentVideoFormatConstructorFingerprint(
    videoQualityArray: String
) = object : Fingerprint(
    classFingerprint = CurrentAudioVideoFormatToStringFingerprint,
    name = "<init>",
    returnType = "V",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = videoQualityArray
        )
    )
) {}

internal object DefaultOverflowOverlayOnClickFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/libraries/youtube/player/features/overlay/overflow/ui/DefaultOverflowOverlay;",
    name = "onClick",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/view/View;"),
    filters = listOf(
        opcode(Opcode.IF_NE),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = MatchAfterWithin(2)
        ),
    )
)

internal object HidePremiumVideoQualityGetArrayFingerprint : Fingerprint(
    // Cannot use patch declaration of class because this is starts_with matching of the synthetic method.
    definingClass = "Lapp/morphe/extension/youtube/patches/playback/quality/HidePremiumVideoQualityPatch",
    name = "apply",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Ljava/lang/Object;",
    parameters = listOf("I"),
    custom = { _, classDef ->
        AccessFlags.SYNTHETIC.isSet(classDef.accessFlags)
    }
)

/**
 * The method that returns the initial video quality of the playback start parameters,
 * used by the player each time it loads the video, such as when the app returns from the background.
 */
internal object PlaybackStartParametersInitialResolutionFingerprint : Fingerprint(
    returnType = "Ljava/lang/Integer;",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            reference = { initialResolutionField() }
        ),
        methodCall(smali = "Lj$/util/Optional;->orElse(Ljava/lang/Object;)Ljava/lang/Object;"),
        checkCast("Ljava/lang/Integer;")
    )
)

/**
 * A method of the class of [PlaybackStartParametersInitialResolutionFingerprint] that gets
 * the playback start descriptor of its player, which has the video the player loads.
 */
internal object PlayerPlaybackStartDescriptorFingerprint : Fingerprint(
    classFingerprint = PlaybackStartParametersInitialResolutionFingerprint,
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this"
        ),
        methodCall(
            returnType = { PlaybackStartDescriptorToStringFingerprint.originalClassDef.type },
            parameters = listOf(),
            location = MatchAfterImmediately()
        )
    )
)

/**
 * The method of [VideoQualitySetterFingerprint] that sets the qualities the quality menu shows.
 * The qualities are set to a field of the menu of [VideoQualityItemOnClickFingerprint],
 * which is an array of [VideoQualityFingerprint].
 */
internal object VideoQualityMenuQualitiesFingerprint : Fingerprint(
    classFingerprint = VideoQualitySetterFingerprint,
    returnType = "V",
    parameters = listOf("[L", "I", "Z"),
    strings = listOf("menu_item_video_quality"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = { VideoQualityItemOnClickFingerprint.originalClassDef.type },
            type = { "[${VideoQualityFingerprint.originalClassDef.type}" }
        )
    )
)

private object VideoQualityItemOnClickParentFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        string("VIDEO_QUALITIES_MENU_BOTTOM_SHEET_FRAGMENT")
    )
)

internal object VideoQualityItemOnClickFingerprint : Fingerprint(
    classFingerprint = VideoQualityItemOnClickParentFingerprint,
    name = "onItemClick",
    returnType = "V",
    parameters = listOf(
        "Landroid/widget/AdapterView;",
        "Landroid/view/View;",
        "I",
        "J"
    )
)

/**
 * The method of the quality menu that sets the quality by its resolution.
 */
internal object SetVideoQualityResolutionFingerprint : Fingerprint(
    definingClass = { SetVideoQualityFingerprint.instructionMatches[1].fieldReference.type },
    returnType = "V",
    parameters = listOf("I")
)

/**
 * The item click listener of the Shorts quality menu, which sets the selected quality by its resolution.
 * The listener is either the menu of [VideoQualityItemOnClickFingerprint] or a class it calls.
 */
internal object VideoQualityItemSetResolutionFingerprint : Fingerprint(
    name = "onItemClick",
    returnType = "V",
    parameters = listOf(
        "Landroid/widget/AdapterView;",
        "Landroid/view/View;",
        "I",
        "J"
    ),
    filters = listOf(
        methodCall(reference = { SetVideoQualityResolutionFingerprint.originalMethod })
    )
)

/**
 * Opens the menu with all the qualities (if the parameter is true), or the quick menu.
 */
internal object ShortsQualityMenuFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    parameters = listOf("Z"),
    returnType = "V",
    filters = listOf(
        fieldAccess( // If the menu has qualities to select.
            opcode = Opcode.IGET_BOOLEAN,
            definingClass = "this",
            type = "Z"
        ),
        resourceLiteral(
            type = ResourceType.STRING,
            name = "video_quality_unavailable_announcement"
        )
    )
)

/**
 * The quality menu of a player, created with the activity that shows it.
 */
internal object QualityMenuConstructorFingerprint : Fingerprint(
    classFingerprint = ShortsQualityMenuFingerprint,
    name = "<init>",
    filters = listOf(
        methodCall(smali = "Ljava/lang/Object;-><init>()V")
    )
)

/**
 * Shows the list of the qualities, the quality menu that has all the qualities.
 */
internal object QualityListMenuFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        string("VIDEO_QUALITIES_MENU_BOTTOM_SHEET_FRAGMENT")
    )
)

/**
 * Creates the view of the list of the qualities ([QualityListMenuFingerprint]) with the view of its style.
 */
internal object QualityListMenuViewFingerprint : Fingerprint(
    classFingerprint = QualityListMenuFingerprint,
    returnType = "Landroid/view/View;",
    parameters = listOf("Landroid/view/LayoutInflater;", "Landroid/view/ViewGroup;", "Landroid/os/Bundle;"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            returnType = "Landroid/view/View;",
            parameters = listOf("Landroid/view/LayoutInflater;", "Landroid/view/ViewGroup;", "Landroid/os/Bundle;")
        )
    )
)

/**
 * Sets the size of the window of a sheet, such as the list of the qualities ([QualityListMenuFingerprint]),
 * when the sheet is shown. The class is a superclass of the sheets.
 */
internal object SheetWindowLayoutFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(smali = "Landroid/app/Dialog;->getWindow()Landroid/view/Window;"),
        methodCall(smali = "Landroid/content/res/TypedArray;->getDimension(IF)F"),
        methodCall(smali = "Landroid/view/Window;->setLayout(II)V"),
        methodCall(smali = "Landroid/view/Window;->setBackgroundDrawable(Landroid/graphics/drawable/Drawable;)V")
    )
)

/**
 * Sets the style of the list of the qualities ([QualityListMenuFingerprint]), which comes from the server,
 * and creates the view of that style: with the current quality above the qualities, or without it.
 */
internal object QualityListStyleFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("[L", "I", "Z"),
    filters = listOf(
        string("menu_item_video_quality"),
        fieldAccess( // Style of the list.
            opcode = Opcode.IPUT,
            definingClass = { QualityListMenuFingerprint.originalClassDef.type },
            type = "I"
        ),
        opcode(Opcode.IF_NE, location = MatchAfterImmediately()),
        opcode(Opcode.NEW_INSTANCE, location = MatchAfterImmediately()),
        opcode(Opcode.NEW_INSTANCE, location = MatchAfterWithin(4))
    )
)

/**
 * Method of the player response loader that adds the offline copy of a video to the player response
 * of the video loaded online. It creates the uri of an offline stream, which expires 5 hours later.
 */
internal object OfflineVideoStreamUriFingerprint : Fingerprint(
    filters = listOf(
        literal(45368475),
        literal(18000000) // 5 hours.
    )
)

/**
 * Loads the offline copy of a video, if there is one, for the player response of the video loaded online.
 */
internal object OfflineVideoLookupFingerprint : Fingerprint(
    classFingerprint = OfflineVideoStreamUriFingerprint,
    // The last parameter is the video id. 21.49+ has another parameter before it.
    filters = listOf(
        methodCall(
            smali = "Lcom/google/common/util/concurrent/ListenableFuture;->get(JLjava/util/concurrent/TimeUnit;)Ljava/lang/Object;"
        )
    )
)

/**
 * Replaces the formats of the player response of the video loaded online with the streams
 * of its offline copy ([OfflineVideoLookupFingerprint]).
 */
internal fun offlineVideoPlayerResponseFingerprint(lookupMethod: MethodReference) = Fingerprint(
    classFingerprint = OfflineVideoStreamUriFingerprint,
    filters = listOf(
        methodCall(reference = lookupMethod),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

/**
 * Enum of how an offline copy of a video was saved, by the user or by YouTube itself.
 */
internal object OfflineVideoOriginFingerprint : Fingerprint(
    name = "<clinit>",
    strings = listOf("AUTO_OFFLINE", "EMERGENCY_BUFFER")
)

/**
 * Constructor of the offline copy of a video, which saves how it was saved ([OfflineVideoOriginFingerprint]).
 */
internal fun offlineVideoConstructorFingerprint(offlineVideoClass: String) = Fingerprint(
    definingClass = offlineVideoClass,
    name = "<init>",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = { OfflineVideoOriginFingerprint.originalClassDef.type }
        )
    )
)
