/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.interaction.crossfade

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.fieldAccess
import app.morphe.patches.music.shared.MUSIC_PLAYBACK_CONTROLS_TIME_BAR_CLASS_TYPE
import com.android.tools.smali.dexlib2.Opcode

private const val MARKS_CLASS = "$EXTENSION_PACKAGE/SeekBarMarks;"

/** player page seek bar drawing itself */
private object TimeBarDrawFingerprint : Fingerprint(
    definingClass = MUSIC_PLAYBACK_CONTROLS_TIME_BAR_CLASS_TYPE,
    name = "draw",
    returnType = "V"
)

/** seek bar measuring itself, sets the Rect it draws its bar in */
private object TimeBarOnMeasureFingerprint : Fingerprint(
    definingClass = MUSIC_PLAYBACK_CONTROLS_TIME_BAR_CLASS_TYPE,
    name = "onMeasure",
    returnType = "V",
    filters = listOf(fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Landroid/graphics/Rect;"))
)

internal fun hookSeekBarMarks() {
    val rectField = TimeBarOnMeasureFingerprint.instructionMatches.single().fieldReference
    TimeBarDrawFingerprint.method.addInstructions(
        1,
        """
            iget-object t0, p0, $rectField
            invoke-static { p0, t0, p1 }, $MARKS_CLASS->draw(Landroid/view/View;Landroid/graphics/Rect;Landroid/graphics/Canvas;)V
        """
    )
}
