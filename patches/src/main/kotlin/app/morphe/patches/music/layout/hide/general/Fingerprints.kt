/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.layout.hide.general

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
import app.morphe.patches.music.layout.miniplayer.WATCH_WHILE_LAYOUT_CLASS
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

/**
 * Bottom status bar that shows "No connection", "Bad connection" and "Back online".
 */
internal object SlimStatusBarFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/libraries/youtube/slimstatusbar/SlimStatusBar;",
    name = "onFinishInflate",
    returnType = "V",
    parameters = listOf()
)

/**
 * Shows the offline prompt ("No connection", "Looks like you're offline") with a button to Downloads.
 */
internal object OfflineMealbarFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        resourceLiteral(ResourceType.STRING, "offline_mealbar_title"),
        resourceLiteral(ResourceType.STRING, "offline_mealbar_message")
    )
)

internal object AudioVideoSwitchPillContainerFingerprint : Fingerprint(
    filters = listOf(
        resourceLiteral(ResourceType.ID, "audio_video_switch_pill_container"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            name = "findViewById"
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

internal object ChipCloudFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        resourceLiteral(ResourceType.LAYOUT, "chip_cloud"),
        opcode(Opcode.CONST_4, location = MatchAfterImmediately()),
        opcode(Opcode.INVOKE_STATIC, location = MatchAfterImmediately()),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

/**
 * Sets the height of the chip cloud layout. Pull to refresh calls this with wrap content.
 */
internal object ChipCloudSetHeightFingerprint : Fingerprint(
    classFingerprint = ChipCloudFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("I"),
    filters = listOf(
        methodCall(definingClass = "Landroid/widget/RelativeLayout;", name = "getLayoutParams"),
        fieldAccess(
            opcode = Opcode.IPUT,
            definingClass = $$"Landroid/view/ViewGroup$LayoutParams;",
            name = "height"
        ),
        methodCall(definingClass = "Landroid/widget/RelativeLayout;", name = "setLayoutParams")
    )
)

/**
 * Binds the floating Play button of Liked music and other playlists.
 */
internal object FloatingPlayButtonFingerprint : Fingerprint(
    name = "onCreateView",
    filters = listOf(
        resourceLiteral(ResourceType.ID, "extended_floating_action_button"),
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, name = "findViewById"),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

internal object OverlayQueueLoopButtonFingerprint : Fingerprint(
    filters = listOf(
        resourceLiteral(ResourceType.ID, "overlay_queue_loop_button_view"),
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, name = "findViewById"),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

internal object OverlayQueueShuffleButtonFingerprint : Fingerprint(
    filters = listOf(
        resourceLiteral(ResourceType.ID, "overlay_queue_shuffle_button_view"),
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, name = "findViewById"),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

/**
 * Binds the views of the player page, the collapse button among them.
 */
internal object WatchWhileLayoutBindViewsFingerprint : Fingerprint(
    definingClass = WATCH_WHILE_LAYOUT_CLASS,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT_OBJECT, type = "Landroid/widget/ImageView;")
    )
)

/**
 * Binds the collapse button of the controls that are shown over a video.
 */
internal object OverlayCollapseButtonFingerprint : Fingerprint(
    filters = listOf(
        resourceLiteral(ResourceType.ID, "player_collapse_button"),
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, name = "findViewById"),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

/**
 * Adds the arrow to the end of the song title, or removes it if the title opens nothing.
 */
internal object PlayerTitleArrowFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(
            definingClass = "Lcom/google/android/libraries/youtube/common/ui/YouTubeTextView;",
            name = "getCompoundDrawablesRelative"
        )
    )
)

internal object PlaybackQueueLoopButtonFingerprint : Fingerprint(
    filters = listOf(
        resourceLiteral(ResourceType.ID, "playback_queue_loop_button_view"),
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, name = "findViewById"),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

internal object PlaybackQueueShuffleButtonFingerprint : Fingerprint(
    filters = listOf(
        resourceLiteral(ResourceType.ID, "playback_queue_shuffle_button_view"),
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, name = "findViewById"),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

/**
 * Renders the search suggestions response of the search page. Before a query is typed, the
 * response holds the search history shelves, the entry point buttons and the 'You may also like'
 * shelf. Matches the section list being passed to the list controller, right before the loading
 * spinner is updated.
 */
internal object SearchSuggestionsRenderFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L"),
    strings = listOf(
        "renderSuggestions",
        "Search Suggestions Response has Section List but also more than one renderer."
    ),
    filters = listOf(
        opcode(Opcode.NEW_INSTANCE),
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            name = "<init>",
            parameters = listOf("L"),
            location = MatchAfterImmediately()
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            returnType = "V",
            parameters = listOf("L"),
            location = MatchAfterImmediately()
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Lcom/google/android/apps/youtube/music/ui/components/loading/LoadingFrameLayout;",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Converts a section list item to its renderer. It is in the section list wrapper,
 * which [SearchSuggestionsRenderFingerprint] creates. The parameter is the section list item.
 */
internal object SectionListItemRendererFingerprint : Fingerprint(
    definingClass = { SearchSuggestionsRenderFingerprint.instructionMatches[1].methodReference.definingClass },
    returnType = { "Lj$/util/Optional;" },
    parameters = { listOf("L") }
)

/**
 * A bit of the music shelf item bit field set when the item is a search history entry.
 */
private const val MUSIC_SHELF_ITEM_SEARCH_HISTORY_BIT = 0x8000000L

/**
 * A bit of the music shelf item bit field set when the item is a suggested search.
 */
private const val MUSIC_SHELF_ITEM_SUGGESTED_SEARCH_BIT = 0x4000000L

/**
 * Returns the renderers of a music shelf. Each shelf item holds one renderer,
 * selected by a bit of the item bit field.
 */
internal object MusicShelfItemsFingerprint : Fingerprint(
    returnType = "Ljava/util/List;",
    parameters = listOf("L"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT),
        literal(MUSIC_SHELF_ITEM_SEARCH_HISTORY_BIT),
        fieldAccess(opcode = Opcode.IGET_OBJECT, location = MatchAfterWithin(6)),
        literal(MUSIC_SHELF_ITEM_SUGGESTED_SEARCH_BIT),
        fieldAccess(opcode = Opcode.IGET_OBJECT, location = MatchAfterWithin(6))
    )
)

/**
 * Copies a proto list into a mutable list with the given capacity.
 * The list is the type of the shelf items field that [MusicShelfItemsFingerprint] reads first.
 */
internal object ProtoListMutableCopyFingerprint : Fingerprint(
    definingClass = { MusicShelfItemsFingerprint.instructionMatches.first().fieldReference.type },
    returnType = { MusicShelfItemsFingerprint.instructionMatches.first().fieldReference.type },
    parameters = { listOf("I") }
)

/**
 * The Library tab binds its floating New button as an extended button. Other fragments bind
 * a view with the same id as a different class, so the cast tells the Library button apart.
 */
internal object NewButtonFingerprint : Fingerprint(
    name = "onCreateView",
    filters = listOf(
        resourceLiteral(ResourceType.ID, "floating_action_button"),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterWithin(3)),
        checkCast(
            "Lcom/google/android/material/floatingactionbutton/ExtendedFloatingActionButton;",
            location = MatchAfterImmediately()
        )
    )
)
