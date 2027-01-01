/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.music.interaction.downloads

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.instanceOf
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import app.morphe.patches.music.layout.hide.flyoutmenu.MenuItemFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

internal object MusicOfflineVideoEndpointFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L", "Ljava/util/Map;"),
    strings = listOf("Object is not an offlineable video: %s"),
    filters = listOf(
        methodCall(
            opcodes = listOf(Opcode.INVOKE_INTERFACE, Opcode.INVOKE_VIRTUAL),
            parameters = listOf("Ljava/lang/String;", "L", "L", "L"),
            returnType = "V"
        )
    )
)

internal object MusicOfflinePlaylistEndpointFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L", "Ljava/util/Map;"),
    strings = listOf("Object is not an offlineable playlist: %s")
)

internal object SaveOfflinePlaylistCallFingerprint : Fingerprint(
    classFingerprint = MusicOfflinePlaylistEndpointFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L", "Ljava/util/Map;", "L"),
    filters = listOf(
        methodCall(
            opcodes = listOf(Opcode.INVOKE_INTERFACE_RANGE, Opcode.INVOKE_VIRTUAL_RANGE),
            parameters = listOf("Ljava/lang/String;", "L", "L", "L", "L"),
            returnType = "V"
        )
    )
)

internal object MusicOfflineUpsellResponseFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Ljava/lang/Object;"),
    filters = listOf(
        checkCast("L"), // Response.
        literal(131899791), // Upsell renderer of the response.
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this"), // Endpoint command.
        string("com.google.android.libraries.youtube.logging.interaction_logger")
    )
)

/**
 * Fetches the player response of a track to save. 9.49+ fetches it in two places: with and without
 * the shared in-flight request.
 */
internal object MusicOfflinePlayerResponseFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf("L"),
    filters = listOf(
        string("Shared in-flight offline player request did not complete for "),
        // Builds the player request.
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            parameters = listOf("L", "I"),
            returnType = "L"
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("L"),
            returnType = "L",
            location = MatchAfterWithin(10)
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

/**
 * Fetches the player response of a track to save. Before 9.49.
 */
internal object MusicOfflinePlayerResponseLegacyFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf("L"),
    filters = listOf(
        string("Some error occurred when reading from the cache player response"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("L"),
            returnType = "L"
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

/**
 * Layout of the menu bottom sheet of songs and videos.
 */
internal object MusicMenuBottomSheetLayoutFingerprint : Fingerprint(
    returnType = "I",
    parameters = listOf(),
    filters = listOf(
        resourceLiteral(ResourceType.LAYOUT, "music_menu_bottom_sheet_dialog_fragment")
    )
)

/**
 * Creates the items of the menu bottom sheet of songs and videos, such as the menus of the downloads list,
 * from the items of the menu renderer.
 */
internal object MusicMenuBottomSheetItemsFingerprint : Fingerprint(
    classFingerprint = MusicMenuBottomSheetLayoutFingerprint,
    accessFlags = listOf(AccessFlags.PROTECTED, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf(),
    filters = listOf(
        // Menu renderer of the bottom sheet.
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Ljava/lang/Object;"),
        methodCall(smali = "Ljava/util/List;->iterator()Ljava/util/Iterator;"),
        methodCall(smali = "Ljava/util/Iterator;->next()Ljava/lang/Object;"),
        // Menu item renderer.
        opcode(Opcode.CHECK_CAST, location = MatchAfterWithin(3)),
        // Adds it to the items of the bottom sheet.
        methodCall(
            name = "add",
            parameters = listOf("Ljava/lang/Object;"),
            returnType = "Z",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Click of an item of a native menu.
 */
internal object MenuItemClickFingerprint : Fingerprint(
    classFingerprint = MenuItemFingerprint,
    name = "onClick",
    returnType = "V",
    parameters = listOf("Landroid/view/View;"),
    filters = listOf(
        // Menu item renderer of the item.
        fieldAccess(definingClass = "this", opcode = Opcode.IGET_OBJECT)
    )
)

/**
 * Builds the entries of the media quality setting from the qualities the app offers.
 */
internal object MusicDownloadQualitySettingFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/apps/youtube/music/settings/fragment/OfflineSettingsFragmentCompat;",
    name = "onCreatePreferences",
    filters = listOf(
        // Qualities with 720p.
        fieldAccess(opcode = Opcode.SGET_OBJECT, type = "Ljava/util/List;"),
        // Qualities without 720p.
        fieldAccess(opcode = Opcode.SGET_OBJECT, location = MatchAfterWithin(5)),
        methodCall(smali = "Ljava/util/List;->size()I", location = MatchAfterImmediately())
    )
)

/**
 * Picks the video and audio streams when a download starts, and pairs them.
 */
internal object MusicDownloadStreamPairFingerprint : Fingerprint(
    returnType = "L",
    parameters = listOf(
        "L", // Streaming data.
        "L", // Player config.
        "I", // Height of the quality.
        "I", // Max height.
        "L", // Audio quality.
        "Z", // Audio only.
        "Ljava/lang/String;" // Audio track.
    ),
    filters = listOf(
        literal(45738203L),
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
        )
    )
)

/**
 * Constructor of the resolver of the offline video endpoint.
 */
internal object MusicOfflineVideoEndpointConstructorFingerprint : Fingerprint(
    classFingerprint = MusicOfflineVideoEndpointFingerprint,
    name = "<init>",
    filters = listOf(
        opcode(Opcode.RETURN_VOID)
    )
)

/**
 * Download controller of songs and videos.
 */
internal object MusicTrackActionsControllerFingerprint : Fingerprint(
    name = "<clinit>",
    strings = listOf(
        "com/google/android/apps/youtube/music/offline/actionscontroller/MusicOfflineTrackEntityActionsController"
    )
)

/**
 * Saves a song or video, after reading if it's already saved.
 */
internal object MusicSaveTrackFingerprint : Fingerprint(
    classFingerprint = MusicTrackActionsControllerFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Ljava/lang/String;", "L", "L", "L"),
    filters = listOf(
        // Track store of the controller.
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this"),
        // Reads the download state of the track.
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("Ljava/lang/String;"),
            returnType = "Lcom/google/common/util/concurrent/ListenableFuture;",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Constructor of the track store, matched in the class of the track store field.
 * The track store is created when the first list with download badges is shown.
 */
internal object MusicTrackStoreConstructorFingerprint : Fingerprint(
    name = "<init>",
    parameters = listOf("Landroid/content/Context;", "L", "L", "Ljava/util/concurrent/Executor;"),
    filters = listOf(
        opcode(Opcode.RETURN_VOID)
    )
)

/**
 * Shows the notification of a song or video that finished downloading.
 * App versions 9.37 to 9.44 also still have the method of [MusicDownloadCompletedNotificationLegacyFingerprint].
 */
internal object MusicDownloadCompletedNotificationFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    parameters = listOf("L", "L"),
    filters = listOf(
        // If the download failed.
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, parameters = listOf("L"), returnType = "Z"),
        // If the download is complete.
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("L"),
            returnType = "Z",
            location = MatchAfterWithin(5)
        ),
        resourceLiteral(ResourceType.STRING, "notification_offline_video_completed")
    )
)

/**
 * Used for app versions before 9.37.
 */
internal object MusicDownloadCompletedNotificationLegacyFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        // If the download failed.
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, parameters = listOf("L"), returnType = "Z"),
        // If the download is complete.
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("L"),
            returnType = "Z",
            location = MatchAfterWithin(5)
        ),
        resourceLiteral(ResourceType.STRING, "notification_offline_video_completed")
    )
)

/**
 * Shows "Video already saved" when a song or video that is already saved is saved again.
 */
internal object MusicVideoAlreadySavedFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Ljava/lang/Object;"),
    strings = listOf("PPSV"),
    filters = listOf(
        resourceLiteral(ResourceType.STRING, "video_already_added_to_offline"),
        // Video ID of the save.
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/lang/String;")
    )
)

private const val REMOVE_OFFLINE_TRACK_STRING = "Couldn't delete single track through orchestration: %s"

/**
 * Matches {@code MusicTrackDownloadController.removeSingleTrack(String, String)}.
 * Removes a saved song or video, after any prompt is confirmed.
 */
internal object MusicRemoveOfflineTrackFingerprint : Fingerprint(
    returnType = "L",
    parameters = listOf(
        "Ljava/lang/String;", // Video ID
        "Ljava/lang/String;"
    ),
    filters = listOf(
        string(REMOVE_OFFLINE_TRACK_STRING)
    )
)

/**
 * Removes a saved song or video with its own copy of the code of [MusicRemoveOfflineTrackFingerprint].
 * Returns early without removing it if the app cannot remove it right now.
 */
internal object MusicRemoveOfflineTrackActionFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Ljava/lang/String;"), // Video ID
    filters = listOf(
        opcode(Opcode.RETURN_VOID), // Early return.
        string(REMOVE_OFFLINE_TRACK_STRING)
    )
)

/**
 * Constructor of the class of [MusicRemoveOfflineTrackFingerprint].
 */
internal object MusicRemoveOfflineTrackConstructorFingerprint : Fingerprint(
    classFingerprint = MusicRemoveOfflineTrackFingerprint,
    name = "<init>",
    filters = listOf(
        opcode(Opcode.RETURN_VOID)
    )
)

private const val ANDROID_CONTEXT = "Landroid/content/Context;"
private const val DRAWABLE = "Landroid/graphics/drawable/Drawable;"

internal object GlideImageFingerprint : Fingerprint(
    name = "<init>",
    strings = listOf("GlideImage"),
)

/**
 * Applies the image processors of an Elements image to its drawable.
 * Parameter 1 is the Elements image source.
 */
internal object ElementsImageTargetFingerprint : Fingerprint(
    returnType = DRAWABLE,
    parameters = listOf(DRAWABLE, "L", "L"),
    strings = listOf("Failed to parse PB Image Processor Extension in ImageProcessorExtensionResolver."),
    filters = listOf(methodCall(smali = "$DRAWABLE->setAutoMirrored(Z)V")),
)

/**
 * Checks if the drawable of an Elements image source is a vector drawable.
 * The first call gets the resource id of the image source.
 */
internal object ElementsVectorDrawableFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "Z",
    parameters = listOf(ANDROID_CONTEXT, "L"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf(ANDROID_CONTEXT, "L"),
            returnType = "I",
        ),
        methodCall(
            smali = "Landroid/content/res/Resources;->getDrawable(ILandroid/content/res/Resources\$Theme;)$DRAWABLE"
        ),
        instanceOf("Landroid/graphics/drawable/BitmapDrawable;"),
        instanceOf("Landroid/graphics/drawable/NinePatchDrawable;"),
    ),
)

/**
 * Converts an Elements image to a Glide image component, and stores the image source in it.
 * Parameter 0 is the Litho ComponentContext.
 */
internal object ElementsImageConverterFingerprint : Fingerprint(
    returnType = "L",
    strings = listOf("ImageType.image missing"),
    filters = listOf(
        methodCall(reference = { GlideImageFingerprint.method }),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = { GlideImageFingerprint.classDef.type },
            type = { ElementsImageTargetFingerprint.method.parameterTypes[1] },
        ),
    ),
)

/**
 * Litho ComponentContext getter of the Android context.
 */
internal object LithoComponentContextAndroidContextFingerprint : Fingerprint(
    definingClass = { ElementsImageConverterFingerprint.method.parameterTypes.first() },
    returnType = ANDROID_CONTEXT,
    parameters = listOf(),
    filters = listOf(fieldAccess(opcode = Opcode.IGET_OBJECT, type = ANDROID_CONTEXT)),
)
