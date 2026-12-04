/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2640
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.shared

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterLast
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.InstructionLocation.MatchFirst
import app.morphe.patcher.OpcodesFilter
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import app.morphe.patches.shared.misc.videoinformation.VideoQualityFingerprint
import app.morphe.patches.youtube.video.information.PlaybackSpeedOnItemClickFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

internal const val CLIENT_INFO_CLASS = $$"Lcom/google/protos/youtube/api/innertube/InnertubeContext$ClientInfo;"

internal const val YOUTUBE_MAIN_ACTIVITY_CLASS_TYPE = "Lcom/google/android/apps/youtube/app/watchwhile/MainActivity;"

internal object ActionBarSearchResultsFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Landroid/view/View;",
    filters = listOf(
        resourceLiteral(ResourceType.LAYOUT, "action_bar_search_results_view_mic"),
        methodCall(smali = "Landroid/view/View;->setLayoutDirection(I)V"),
        resourceLiteral(ResourceType.ID, "search_query"),
        checkCast(
            type = "Landroid/widget/TextView;",
            location = MatchAfterWithin(5)
        )
    )
)

internal object BackgroundPlaybackManagerShortsFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "Z",
    parameters = listOf("L"),
    filters = listOf(
        literal(151635310),
        opcode(Opcode.IGET_BOOLEAN, location = MatchAfterWithin(8)),
    )
)

internal object BuildClientContextBodyConstructorFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    returnType = "V",
    filters = listOf(
        string("Android Wear"),
        opcode(Opcode.IF_EQZ),
        string("Android Automotive", location = MatchAfterImmediately()),
        string("Android"),
        fieldAccess(opcode = Opcode.IPUT_OBJECT, location = MatchAfterImmediately())
    )
)

internal object EngagementPanelControllerFingerprint : Fingerprint(
    returnType = "L",
    parameters = listOf("L", "L", "Z", "Z"),
    filters = listOf(
        string("EngagementPanelController: cannot show EngagementPanel before EngagementPanelController.init() has been called."),
        methodCall(smali = "Lj$/util/Optional;->orElse(Ljava/lang/Object;)Ljava/lang/Object;"),
        methodCall(smali = "Lj$/util/Optional;->orElse(Ljava/lang/Object;)Ljava/lang/Object;"),
        opcode(opcode = Opcode.CHECK_CAST, location = MatchAfterWithin(4)),
        opcode(opcode = Opcode.IF_EQZ, location = MatchAfterImmediately()),
        // Not immediately: the engagement panel hook inserts its code before this instruction,
        // and the fingerprint must still match the changed method.
        opcode(opcode = Opcode.IGET_OBJECT, location = MatchAfterWithin(4)),
        literal(45615449L),
        methodCall(smali = "Ljava/util/ArrayDeque;->iterator()Ljava/util/Iterator;"),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Ljava/lang/String;",
            location = MatchAfterWithin(10)
        )
    )
)

internal object InitializePlaybackSpeedValuesFingerprint : Fingerprint(
    parameters = listOf("[L", "I"),
    filters = listOf(
        string("menu_item_playback_speed"),
    )
)

internal object LayoutConstructorFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        literal(159962),
        resourceLiteral(ResourceType.ID, "player_control_previous_button_touch_area"),
        resourceLiteral(ResourceType.ID, "player_control_next_button_touch_area"),
        methodCall(parameters = listOf("Landroid/view/View;", "I"))
    )
)

internal object ModernRelateVideoOverlayFingerprint : Fingerprint(
    filters = listOf(
        literal(45614162L)
    )
)

/**
 * Handles a received push notification. The second parameter is the PushNotificationSupportedRenderers proto.
 */
internal object PushNotificationReceivedFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Landroid/content/Context;", "L"),
    filters = listOf(
        string("Exception processing push notif renderer.")
    )
)

internal object RelateVideoOverlayLayoutParamFingerprint : Fingerprint(
    filters = listOf(
        literal(45661108L)
    )
)

internal object PlayerTypeEnumFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.STATIC, AccessFlags.CONSTRUCTOR),
    filters = listOf(
        string("NONE"),
        string("HIDDEN"),
        string("WATCH_WHILE_MINIMIZED"),
        string("WATCH_WHILE_MAXIMIZED"),
        string("WATCH_WHILE_FULLSCREEN"),
        string("WATCH_WHILE_SLIDING_MAXIMIZED_FULLSCREEN"),
        string("WATCH_WHILE_SLIDING_MINIMIZED_MAXIMIZED"),
        string("WATCH_WHILE_SLIDING_MINIMIZED_DISMISSED"),
        string("INLINE_MINIMAL"),
        string("VIRTUAL_REALITY_FULLSCREEN"),
        string("WATCH_WHILE_PICTURE_IN_PICTURE"),
        opcode(Opcode.APUT_OBJECT),
    )
)

// 21.41+ YouTubePlayerOverlaysLayout is no longer a player type listener.
internal object PlayerTypeFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/apps/youtube/app/player/YouTubePlayerViewNotForReflection;",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = { listOf(PlayerTypeEnumFingerprint.originalClassDef.type) }
)

internal object YouTubeMainActivityConstructorFingerprint : Fingerprint(
    definingClass = YOUTUBE_MAIN_ACTIVITY_CLASS_TYPE,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    parameters = listOf()
)

internal object YouTubeActivityOnCreateFingerprint : Fingerprint(
    definingClass = YOUTUBE_MAIN_ACTIVITY_CLASS_TYPE,
    name = "onCreate",
    returnType = "V",
    parameters = listOf("Landroid/os/Bundle;"),
)

internal object RollingNumberTextViewAnimationUpdateFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/graphics/Bitmap;"),
    filters = listOf(
        newInstance("Landroid/text/style/ImageSpan;"),
        methodCall(smali = "Landroid/text/style/ImageSpan;-><init>(Landroid/content/Context;Landroid/graphics/Bitmap;I)V"),
        methodCall(smali = "Landroid/text/SpannableString;->length()I"),
        methodCall(smali = "Landroid/text/SpannableString;->setSpan(Ljava/lang/Object;III)V"),
        methodCall(name = "setText", parameters = listOf("Ljava/lang/CharSequence;"))
    ),
    custom = { _, classDef ->
        classDef.superclass == "Landroid/support/v7/widget/AppCompatTextView;" ||
            classDef.superclass == "Lcom/google/android/libraries/youtube/rendering/ui/spec/typography/YouTubeAppCompatTextView;"
    }
)

internal object SeekbarFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        string("timed_markers_width"),
    )
)

internal object SeekbarOnDrawFingerprint : Fingerprint(
    classFingerprint = SeekbarFingerprint,
    name = "onDraw",
    filters = listOf(
        methodCall(smali = "Ljava/lang/Math;->round(F)I"),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        methodCall(name = "drawCircle", location = MatchAfterLast())
    )
)

internal object StartVideoInformerFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    filters = OpcodesFilter.opcodesToFilters(
        Opcode.INVOKE_INTERFACE,
        Opcode.RETURN_VOID,
    ),
    strings = listOf("pc")
)

internal object ToolBarButtonFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        resourceLiteral(ResourceType.ID, "menu_item_view"),
        methodCall(smali = "Landroid/view/MenuItem;->setShowAsAction(I)V"),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            returnType = "L",
            parameters = listOf("I")
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            returnType = "I",
            parameters = listOf("L")
        ),
        opcode(Opcode.MOVE_RESULT, MatchAfterImmediately()),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Landroid/widget/ImageView;",
            location = MatchAfterWithin(6)
        ),
        methodCall(
            definingClass = "Landroid/content/res/Resources;",
            name = "getDrawable",
            location = MatchAfterWithin(8)
        ),
        methodCall(
            definingClass = "Landroid/widget/ImageView;",
            name = "setImageDrawable",
            location = MatchAfterWithin(4)
        )
    )
)

/**
 * Returns the playback speed menu fragment, which is looked up by its tag.
 * Other menu fragments have the same method.
 */
internal object PlaybackSpeedOnItemClickParentFingerprint : Fingerprint(
    classFingerprint = PlaybackSpeedOnItemClickFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "L",
    parameters = listOf("L", "Ljava/lang/String;"),
    filters = listOf(
        methodCall(name = "getSupportFragmentManager", location = MatchFirst()),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        methodCall(
            returnType = "L",
            parameters = listOf("Ljava/lang/String;"),
            location = MatchAfterImmediately()
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
        opcode(Opcode.CHECK_CAST, location = MatchAfterImmediately()),
    )
)

internal object SpeedLimiterParentFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        string("Playback rate: %f"),
        literal(0.25f),
        literal(4.0f),
    )
)

internal object SpeedLimiterFingerprint : Fingerprint(
    classFingerprint = SpeedLimiterParentFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        literal(0.25f),
        literal(4.0f),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf("F"),
            returnType = "V"
        )
    ),
    custom = { method, _ ->
        method.parameterTypes.firstOrNull() == "F"
    }
)

internal object VideoQualityChangedFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf("L"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET,
            type = "I",
            location = MatchFirst()
        ),
        literal(2, location = MatchAfterImmediately()),
        opcode(Opcode.IF_NE, location = MatchAfterImmediately()),
        newInstance(
            type = { VideoQualityFingerprint.originalClassDef.type },
            location = MatchAfterImmediately()
        ),

        opcode(Opcode.IGET_OBJECT, location = MatchAfterWithin(6)),
        opcode(Opcode.CHECK_CAST),
        fieldAccess( // Video resolution (human-readable).
            opcode = Opcode.IGET,
            type = "I",
            location = MatchAfterImmediately()
        ),
        methodCall( // VideoQuality constructor.
            name = "<init>",
            opcodes = listOf(Opcode.INVOKE_DIRECT, Opcode.INVOKE_DIRECT_RANGE)
        ),
        // The other quality change. Few of the many classes with the literal 2 also have it.
        methodCall(smali = "Ljava/lang/Integer;->intValue()I")
    )
)

internal object WatchNextResponseParserFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    parameters = listOf("Ljava/lang/Object;"),
    returnType = "Ljava/util/List;",
    filters = listOf(
        literal(49399797L),
        opcode(Opcode.SGET_OBJECT),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            location = MatchAfterImmediately()
        ),
        literal(51779735L),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Ljava/lang/Object;",
            location = MatchAfterWithin(5)
        ),
        opcode(
            Opcode.CHECK_CAST,
            location = MatchAfterImmediately()
        ),
        literal(46659098L)
    )
)

internal object VideoPlaybackIntentFingerprint : Fingerprint(
    returnType = "V",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    parameters = listOf("L", "Ljava/util/Map;"),
    filters = listOf(
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, parameters = listOf(), returnType = "L"),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately()),
        string("PLAYBACK_START_DESCRIPTOR_MUTATOR", MatchAfterImmediately()),
        string("force_fullscreen"),
        string("VideoPresenterConstants.VIDEO_THUMBNAIL_BITMAP_KEY")
    )
)

internal object ShortsPlaybackIntentFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PROTECTED, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(
        "L",
        "Ljava/util/Map;",
        "J",
        "Ljava/lang/String;"
    ),
    filters = listOf(
        // None of these strings are unique.
        string("PLAYBACK_START_DESCRIPTOR_MUTATOR"),
        string("com.google.android.apps.youtube.app.endpoint.flags"),
        string("com.google.android.libraries.youtube.rendering.elements.sender_view")
    )
)

// 21.19 and lower
internal object ShortsPlaybackIntentFingerprintLegacy : Fingerprint(
    accessFlags = listOf(AccessFlags.PROTECTED, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(
        "L",
        "Ljava/util/Map;",
        "J",
        "Ljava/lang/String;"
    ),
    filters = listOf(
        // None of these strings are unique.
        string("com.google.android.apps.youtube.app.endpoint.flags"),
        string("ReelWatchFragmentArgs"),
        string("reels_fragment_descriptor")
    )
)
