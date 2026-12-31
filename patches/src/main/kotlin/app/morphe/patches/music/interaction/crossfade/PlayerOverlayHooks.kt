/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.interaction.crossfade

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addPatchInterface
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.registersUsed
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.music.interaction.jam.invokeOpcode
import app.morphe.patches.music.video.mode.AudioVideoToggleFingerprint
import app.morphe.patches.music.video.mode.playbackModeStateType
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val OVERLAY_CLASS = "Lapp/morphe/extension/music/patches/crossfade/PlayerOverlay;"
private const val MUSIC_PLAYBACK_CONTROLS =
    "Lcom/google/android/apps/youtube/music/watchpage/MusicPlaybackControls;"

private const val WATCH_WHILE_LAYOUT =
    "Lcom/google/android/apps/youtube/music/watchpage/ui/WatchWhileLayout;"

private const val SWITCH = $$"Lapp/morphe/extension/music/patches/crossfade/PlayerOverlay$Switch;"
private const val SWITCH_GATE = $$"Lapp/morphe/extension/music/patches/crossfade/PlayerOverlay$SwitchGate;"

private const val SWITCH_VIEW =
    "Lcom/google/android/apps/youtube/music/player/audiovideoswitcher/ui/AudioVideoSwitcherToggleView;"

/** player controls with its picture, artwork over the video */
private object PlayerArtworkFingerprint : Fingerprint(
    name = "<init>",
    filters = listOf(resourceLiteral(ResourceType.ID, "player_thumbnail"))
)

/** album art and mini player pagers, built together from their layouts */
private object PlayerPagersFingerprint : Fingerprint(
    name = "<init>",
    filters = listOf(
        resourceLiteral(ResourceType.LAYOUT, "player_view_pager"),
        resourceLiteral(ResourceType.LAYOUT, "mini_player_view_pager"),
    )
)

/** player page, finds its title and the mini player's among its views */
private object PlayerPageFingerprint : Fingerprint(
    filters = listOf(
        resourceLiteral(ResourceType.ID, "mini_player_subtitle"),
        resourceLiteral(ResourceType.ID, "player_view_pager_container"),
    )
)

/** player page hears the queue came to another song */
private object PageQueueListenerFingerprint : Fingerprint(
    classFingerprint = PlayerPageFingerprint,
    returnType = "V",
    parameters = listOf("I", "I")
)

/** player page title and artist update, from a song */
private object PageTextUpdateFingerprint : Fingerprint(
    classFingerprint = PlayerPageFingerprint,
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(methodCall(smali = "Landroid/widget/TextView;->setText(Ljava/lang/CharSequence;)V"))
)

/** player page color change (theme, fade ms) */
private object PageThemeChangeFingerprint : Fingerprint(
    classFingerprint = PlayerPageFingerprint,
    returnType = "V",
    parameters = listOf("L", "J"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this"),
        methodCall(name = "ordinal", returnType = "I")
    )
)

/** takes a song's artwork at screen size and decides between it and the video */
private object TakeArtworkFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        methodCall(smali = "Landroid/content/res/Resources;->getDisplayMetrics()Landroid/util/DisplayMetrics;"),
        methodCall(smali = "Landroid/net/Uri;->equals(Ljava/lang/Object;)Z"),
        methodCall(definingClass = "this", returnType = "V", parameters = listOf())
    )
)

/**
 * decides between artwork and video
 * matches 0 the check if the song plays as a video, 1 the player showing the artwork, 2 the player showing the video
 */
private object DecideArtworkFingerprint : Fingerprint(
    classFingerprint = TakeArtworkFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(definingClass = "this", returnType = "Z", parameters = listOf()),
        methodCall(
            definingClass = { PlayerArtworkFingerprint.originalClassDef.type }, returnType = "V", parameters = listOf()
        ),
        methodCall(
            definingClass = { PlayerArtworkFingerprint.originalClassDef.type }, returnType = "V", parameters = listOf()
        )
    )
)

/** takes the artwork the queue's song gives */
private object PickArtworkFingerprint : Fingerprint(
    classFingerprint = TakeArtworkFingerprint,
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        methodCall(opcode = Opcode.INVOKE_INTERFACE, returnType = "L", parameters = listOf()),
        methodCall(reference = { TakeArtworkFingerprint.originalMethod })
    )
)

private object SetArtworkFingerprint : Fingerprint(
    classFingerprint = PlayerArtworkFingerprint,
    returnType = "V",
    parameters = listOf("Landroid/graphics/Bitmap;"),
    filters = listOf(methodCall(name = "setImageBitmap"))
)

/** player page action bar, like dislike comments save */
private object VideoActionBarFingerprint : Fingerprint(
    name = "<clinit>",
    strings = listOf("com/google/android/apps/youtube/music/watchpage/VideoActionBarPresenter")
)

/** action bar update for a song */
private object DrawActionsFingerprint : Fingerprint(
    classFingerprint = VideoActionBarFingerprint,
    isStatic = false,
    returnType = "V",
    parameters = listOf("Ljava/lang/String;")
)

/** action bar update from the page data, keeps its song */
private object DrawActionsFromFingerprint : Fingerprint(
    classFingerprint = VideoActionBarFingerprint,
    returnType = "V",
    parameters = listOf("Ljava/lang/String;", "L"),
    filters = listOf(fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this", type = "Ljava/lang/String;"))
)

/** engagement panels incl comments, opened from the player page buttons */
private object EngagementPanelsFingerprint : Fingerprint(
    strings = listOf("EngagementPanelController: failed to get a valid EngagementPanel instance.")
)

/** show engagement panel command handler, the comments button sends it */
private object ShowEngagementPanelCommandFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L", "Ljava/util/Map;"),
    strings = listOf("Show Engagement Panel Command Exception ", "Engagement Panel failed to load.")
)

/** player page tabs, up next lyrics related, each with a title view */
private object PlayerTabsFingerprint : Fingerprint(
    filters = listOf(resourceLiteral(ResourceType.LAYOUT, "player_page_tab_title"))
)

private object UpdateTabsFingerprint : Fingerprint(
    classFingerprint = PlayerTabsFingerprint,
    isStatic = false,
    returnType = "V",
    parameters = listOf("L", "Ljava/util/List;")
)

/** song and video switch at the top of the player page */
private object AudioVideoSwitchFingerprint : Fingerprint(
    name = "<init>",
    filters = listOf(resourceLiteral(ResourceType.LAYOUT, "audio_video_switch_toggle"))
)

/** draws the switch or a part of it */
private object SwitchDrawsFingerprint : Fingerprint(
    classFingerprint = AudioVideoSwitchFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(methodCall(definingClass = "this", returnType = "V", parameters = listOf("Z")))
)

/** draws the whole switch unless it shows the same already */
private object SwitchDrawFingerprint : Fingerprint(
    classFingerprint = AudioVideoSwitchFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(methodCall(definingClass = SWITCH_VIEW, name = "getVisibility"))
)

/** tap on the switch */
private object SwitchTapFingerprint : Fingerprint(
    name = "onClick",
    returnType = "V",
    parameters = listOf("Landroid/view/View;"),
    filters = listOf(
        fieldAccess(definingClass = { AudioVideoSwitchFingerprint.originalClassDef.type }, opcode = Opcode.IGET_BOOLEAN)
    )
)

/** queue song with both versions, song and video */
private object SongPairFingerprint : Fingerprint(
    strings = listOf("Counterpart renderer absent in response. ")
)

/** playback notification build and post */
private object PlaybackNotificationFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Z"),
    strings = listOf("PlaybackNotificationsGroup")
)

/** what the platform media session shows, notification and lock screen */
private object MediaSessionMetadataFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Landroid/support/v4/media/MediaMetadataCompat;"),
    filters = listOf(
        methodCall(smali = "Landroid/media/session/MediaSession;->setMetadata(Landroid/media/MediaMetadata;)V")
    )
)

private object MediaSessionStateFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Landroid/support/v4/media/session/PlaybackStateCompat;"),
    filters = listOf(
        methodCall(smali = "Landroid/media/session/MediaSession;->setPlaybackState(Landroid/media/session/PlaybackState;)V")
    )
)

// calls the overlay hook first, true returns right away, hook gets the view and the method's params
private fun MutableMethod.holdWhen(hook: String) {
    val types = parameterTypes.map(Any::toString)
    addInstructions(
        0,
        """
            invoke-static/range { ${registers()} }, $OVERLAY_CLASS->$hook(Ljava/lang/Object;${
                types.joinToString("") { if (it.startsWith("L")) "Ljava/lang/Object;" else it }
            })Z
            move-result v0
            if-eqz v0, :continue
            return-void
            :continue
            nop
        """
    )
}

private fun Method.registers() = "p0 .. p${parameterTypes.sumOf { if (it.toString() == "J") 2L else 1L }}"

// objects come before any long among the params
private fun MutableClass.hold(method: MutableMethod, hook: String, type: String, call: String) {
    method.holdWhen(hook)
    replay(method, type, call)
}

private fun MutableClass.replay(method: MutableMethod, type: String, call: String) = addPatchInterface(
    "Lapp/morphe/extension/music/patches/crossfade/PlayerOverlay\$$type;",
    call,
    method.parameterTypes.map(Any::toString).withIndex().filter { it.value.startsWith("L") }
        .joinToString("") { "check-cast p${it.index + 1}, ${it.value}\n" } +
            """
                ${method.invokeOpcode}/range { ${method.registers()} }, $method
                return-void
            """
)

internal fun hookPlayerOverlay() {
    val pageListener = PageQueueListenerFingerprint.originalMethod
    Fingerprint(
        classFingerprint = PlayerPagersFingerprint,
        name = pageListener.name,
        returnType = "V",
        parameters = listOf("I", "I")
    ).let { it.classDef.hold(it.method, "holdIndex", "Pager", "patch_overlayIndex") }
    PageTextUpdateFingerprint.let { it.classDef.hold(it.method, "holdRefresh", "Drawn", "patch_overlayDraw") }
    PageThemeChangeFingerprint.let { it.classDef.hold(it.method, "holdTheme", "Page", "patch_overlayTheme") }

    val (choose, showArtwork, showVideo) = DecideArtworkFingerprint.instructionMatches.map { it.getMethodCalled() }
    val showArtworkIndex = DecideArtworkFingerprint.instructionMatches[1].index
    val pickArtwork = PickArtworkFingerprint.method
    val artworkOf = PickArtworkFingerprint.instructionMatches.first().methodReference
    TakeArtworkFingerprint.classDef.apply {
        hold(TakeArtworkFingerprint.method, "holdDraw", "Drawn", "patch_overlayDraw")
        replay(DecideArtworkFingerprint.method, "ArtworkLoader", "patch_overlayDecide")
        replay(pickArtwork, "ArtworkLoader", "patch_overlayTake")
    }
    // a hold's own load takes the artwork and leaves the player video alone, that choice clears it after
    choose.addInstructions(
        0,
        """
            invoke-static { }, $OVERLAY_CLASS->loadsHeld()Z
            move-result v0
            if-eqz v0, :continue
            const/4 v0, 0x0
            return v0
            :continue
            nop
        """
    )
    DecideArtworkFingerprint.method.apply {
        addInstructions(
            showArtworkIndex + 1,
            """
                invoke-static { }, $OVERLAY_CLASS->loadsHeld()Z
                move-result t0
                if-eqz t0, :continue
                return-void
                :continue
                nop
            """
        )
    }
    // song with a video beside it has both artworks and picks one by the app mode
    Fingerprint(
        classFingerprint = SongPairFingerprint,
        name = artworkOf.name,
        returnType = artworkOf.returnType,
        parameters = listOf(),
        filters = listOf(
            methodCall(returnType = playbackModeStateType, parameters = listOf()),
            opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
        )
    ).apply {
        val (index, mode) = instructionMatches.last().let { it.index to it.instruction.registersUsed.single() }
        method.addInstructions(
            index + 1,
            """
                invoke-static/range { v$mode .. v$mode }, $OVERLAY_CLASS->artworkMode(Ljava/lang/Object;)Ljava/lang/Object;
                move-result-object v$mode
                check-cast v$mode, $playbackModeStateType
            """
        )
    }
    pickArtwork.addInstructions(
        0, "invoke-static/range { p0 .. p1 }, $OVERLAY_CLASS->onSong(Ljava/lang/Object;Ljava/lang/Object;)V"
    )
    showVideo.holdWhen("holdVideo")
    showArtwork.addInstructions(0, "invoke-static/range { p0 .. p0 }, $OVERLAY_CLASS->onArtworkShown(Ljava/lang/Object;)V")
    val setArtwork = SetArtworkFingerprint.method
    setArtwork.addInstructions(
        0, "invoke-static/range { p0 .. p1 }, $OVERLAY_CLASS->onArtwork(Ljava/lang/Object;Landroid/graphics/Bitmap;)V"
    )
    setArtwork.findInstructionIndicesReversedOrThrow(Opcode.RETURN_VOID).forEach { index ->
        setArtwork.addInstructionsAtControlFlowLabel(
            index, "invoke-static/range { p0 .. p0 }, $OVERLAY_CLASS->onArtworkTaken(Ljava/lang/Object;)V"
        )
    }
    PlayerArtworkFingerprint.classDef.addPatchInterface(
        $$"Lapp/morphe/extension/music/patches/crossfade/PlayerOverlay$Artwork;",
        "patch_overlayArtwork",
        """
            if-eqz p1, :video
            invoke-virtual { p0 }, $showArtwork
            return-void
            :video
            invoke-virtual { p0 }, $showVideo
            return-void
        """
    )

    // layout follows the app mode, set and laid out again by a listener that holds the layout
    val layout = mutableClassDefBy(WATCH_WHILE_LAYOUT)
    Fingerprint(
        returnType = "V",
        filters = listOf(
            fieldAccess(opcode = Opcode.IGET_OBJECT, type = WATCH_WHILE_LAYOUT),
            fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = WATCH_WHILE_LAYOUT, type = playbackModeStateType),
            methodCall(definingClass = WATCH_WHILE_LAYOUT, parameters = emptyList(), returnType = "V")
        )
    ).apply {
        val (_, setsMode, laysOut) = instructionMatches
        val (mode, page) = setsMode.instruction.registersUsed
        method.addInstructionsAtControlFlowLabel(
            setsMode.index,
            """
                invoke-static { v$page, v$mode }, $OVERLAY_CLASS->holdMode(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;
                move-result-object v$mode
                check-cast v$mode, $playbackModeStateType
            """
        )
        layout.addPatchInterface(
            $$"Lapp/morphe/extension/music/patches/crossfade/PlayerOverlay$Layout;",
            "patch_overlayMode",
            """
                check-cast p1, $playbackModeStateType
                iput-object p1, p0, ${setsMode.fieldReference}
                invoke-virtual { p0 }, ${laysOut.methodReference}
                return-void
            """
        )
    }

    // as the queue comes to a song the app sets the mode it needs or keeps the one it has
    val setMode = AudioVideoToggleFingerprint.instructionMatches[2].methodReference
    val sendsMode = methodCall(returnType = "V", parameters = listOf(playbackModeStateType))
    Fingerprint(
        returnType = "V",
        parameters = listOf("Ljava/lang/Object;", "L"),
        filters = listOf(
            fieldAccess(opcode = Opcode.IGET_BOOLEAN),
            opcode(Opcode.INSTANCE_OF),
            sendsMode,
            // read right before the call, 9.50 keeps it as a plain object and casts it
            fieldAccess(opcode = Opcode.IGET_OBJECT, location = MatchAfterImmediately()),
            methodCall(reference = { setMode }, location = MatchAfterWithin(3)),
            sendsMode,
            methodCall(reference = { setMode }, location = MatchAfterWithin(5))
        )
    ).apply {
        val (loading, song, reports, provider) = instructionMatches
        val report = reports.methodReference
        val keeper = mutableClassDefBy(report.definingClass)
        method.addInstructionsAtControlFlowLabel(
            song.index,
            "invoke-static { v${loading.instruction.registersUsed[1]}, v${song.instruction.registersUsed[1]} }, " +
                    "$OVERLAY_CLASS->onQueueSong(Ljava/lang/Object;Ljava/lang/Object;)V"
        )
        keeper.addPatchInterface(
            $$"Lapp/morphe/extension/music/patches/crossfade/PlayerOverlay$ModeKeeper;",
            "patch_overlayRemember",
            """
                check-cast p1, $playbackModeStateType
                invoke-virtual { p0, p1 }, $report
                iget-object v0, p0, ${provider.fieldReference}
                check-cast v0, ${setMode.definingClass}
                invoke-virtual { v0, p1 }, $setMode
                return-void
            """
        )
    }

    val actionBar = VideoActionBarFingerprint.classDef
    val watchNextType = DrawActionsFromFingerprint.originalMethod.parameterTypes[1].toString()
    actionBar.hold(DrawActionsFingerprint.method, "holdDraw", "Drawn", "patch_overlayDraw")
    actionBar.hold(DrawActionsFromFingerprint.method, "holdDrawFrom", "DrawnFrom", "patch_overlayDrawFrom")

    Fingerprint(
        classFingerprint = EngagementPanelsFingerprint,
        isStatic = false,
        returnType = "V",
        parameters = listOf(watchNextType)
    ).let { it.classDef.hold(it.method, "holdDraw", "Drawn", "patch_overlayDraw") }

    ShowEngagementPanelCommandFingerprint.method.holdWhen("holdShowPanel")

    UpdateTabsFingerprint.let { it.classDef.hold(it.method, "holdDraw", "Drawn", "patch_overlayDraw") }

    val switch = AudioVideoSwitchFingerprint.classDef
    val draw = SwitchDrawFingerprint.method
    SwitchDrawsFingerprint.matchAll().map { it.method }.forEach { method ->
        method.holdWhen("holdSwitch")
        // draws the app mode and whether the song has both, the outgoing's while a hold has it drawn
        val modeProvider = AudioVideoToggleFingerprint.instructionMatches[1].methodReference.definingClass
        method.findInstructionIndicesReversedOrThrow(
            methodCall(definingClass = modeProvider, returnType = "L", parameters = listOf())
        ).forEach { index ->
            val type = method.getInstruction(index).getReference<MethodReference>()!!.returnType
            val register = method.getInstruction<OneRegisterInstruction>(index + 1).registerA
            val hook = if (type == playbackModeStateType) "switchMode" else "switchState"
            method.addInstructions(
                index + 2,
                """
                    invoke-static/range { v$register .. v$register }, $OVERLAY_CLASS->$hook(Ljava/lang/Object;)Ljava/lang/Object;
                    move-result-object v$register
                    check-cast v$register, $type
                """
            )
        }
    }
    val dispatcher = AudioVideoToggleFingerprint.classDef
    val canSwitch = AudioVideoToggleFingerprint.instructionMatches.first().getMethodCalled()
    dispatcher.addPatchInterface(SWITCH_GATE, "patch_overlayGate", canSwitch)
    val dispatcherField = switch.fields.single { it.type == dispatcher.type }
    switch.addPatchInterface(
        SWITCH,
        "patch_overlayCanSwitch",
        """
            iget-object v0, p0, $dispatcherField
            invoke-virtual { v0 }, ${dispatcher.type}->patch_overlayGate()Z
            move-result v0
            return v0
        """
    )
    // its own tap means the song on screen
    SwitchTapFingerprint.method.addInstructions(
        0,
        """
            invoke-static/range { p1 .. p1 }, $OVERLAY_CLASS->onSwitchTapped(Landroid/view/View;)Z
            move-result v0
            if-eqz v0, :continue
            return-void
            :continue
            nop
        """
    )
    switch.replay(draw, "Drawn", "patch_overlayDraw")

    // built from the current song and posted, thats when the system media player reads the session
    PlaybackNotificationFingerprint.let {
        it.classDef.hold(it.method, "holdNotification", "Notifier", "patch_overlayNotify")
    }

    val controls = Fingerprint(
        definingClass = MUSIC_PLAYBACK_CONTROLS,
        accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
        returnType = "V",
        parameters = listOf("J", "J", "J", "J")
    )
    val timeBars = Fingerprint(
        name = controls.originalMethod.name,
        accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
        returnType = "V",
        parameters = listOf("J", "J", "J", "J")
    ).matchAll()
    timeBars.forEach { it.classDef.hold(it.method, "holdTimes", "TimeBar", "patch_overlayTimes") }

    mapOf(
        MediaSessionMetadataFingerprint to
                "sessionMetadata(Landroid/media/session/MediaSession;Landroid/media/MediaMetadata;)Landroid/media/MediaMetadata;",
        MediaSessionStateFingerprint to
                "sessionState(Landroid/media/session/MediaSession;Landroid/media/session/PlaybackState;)Landroid/media/session/PlaybackState;"
    ).forEach { (fingerprint, hook) ->
        val call = fingerprint.instructionMatches.single()
        val (session, value) = call.instruction.registersUsed
        fingerprint.method.addInstructions(
            call.index,
            """
                invoke-static { v$session, v$value }, $OVERLAY_CLASS->$hook
                move-result-object v$value
            """
        )
    }
}
