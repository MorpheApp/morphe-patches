/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/1842
 * https://github.com/MorpheApp/morphe-patches/pull/6377
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.music.layout.sponsorblock

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterLast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patches.music.shared.MUSIC_PLAYBACK_CONTROLS_TIME_BAR_CLASS_TYPE
import com.android.tools.smali.dexlib2.Opcode

/**
 * The seekbar of the full player. The matches draw the loaded part and the played part.
 */
internal object MusicTimeBarDrawFingerprint : Fingerprint(
    definingClass = MUSIC_PLAYBACK_CONTROLS_TIME_BAR_CLASS_TYPE,
    name = "draw",
    returnType = "V",
    filters = List(2) {
        methodCall(
            definingClass = "this",
            returnType = "V",
            parameters = listOf("Landroid/graphics/Canvas;", "Landroid/graphics/Rect;", "Landroid/graphics/Paint;")
        )
    }
)

/**
 * The progress bar of the miniplayer, which has the same superclass as the seekbar of the full player.
 * The first match is called on the bounds of the bar, and the last match draws the thumb.
 */
internal object MiniPlayerTimeBarDrawFingerprint : Fingerprint(
    superclass = { MusicTimeBarDrawFingerprint.originalClassDef.superclass!! },
    name = "onDraw",
    returnType = "V",
    parameters = listOf("Landroid/graphics/Canvas;"),
    filters = listOf(
        methodCall(smali = "Landroid/graphics/Rect;->height()I"),
        methodCall(definingClass = "Landroid/graphics/Canvas;", name = "drawCircle", location = MatchAfterLast())
    )
)

/**
 * Matches {@code MusicPlaybackControlsTimeBar.onMeasure(int, int)}.
 * Resolves the Rect field used for seekbar bounds.
 */
internal object MusicTimeBarOnMeasureFingerprint : Fingerprint(
    definingClass = MUSIC_PLAYBACK_CONTROLS_TIME_BAR_CLASS_TYPE,
    name = "onMeasure",
    returnType = "V",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Landroid/graphics/Rect;",
            location = MatchAfterLast()
        )
    )
)
