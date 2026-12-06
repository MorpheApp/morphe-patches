/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.languagelearning

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.string
import app.morphe.patches.youtube.layout.captions.CaptionRowLayoutFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

/**
 * The subtitle cue class, found by the format string of its own `toString`.
 *
 * Everything else about the class is obfuscated and changes between releases, but the format
 * string does not, and it also documents the field order the constructor takes:
 * `id`, `time`, `text`, `fullText`, `settings`.
 */
internal object SubtitleCueToStringFingerprint : Fingerprint(
    filters = listOf(
        string("id: %d time: %d text: %s fullText: %s settings: %s")
    )
)

/**
 * `(int id, long timeMs, CharSequence text, CharSequence fullText, Object settings)`
 */
internal object SubtitleCueConstructorFingerprint : Fingerprint(
    classFingerprint = SubtitleCueToStringFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    parameters = listOf(
        "I",
        "J",
        "Ljava/lang/CharSequence;",
        "Ljava/lang/CharSequence;",
        "L"
    )
)

/**
 * Builds the event that announces a change of the caption track showing, with the track, the
 * reason, a number and the video id.
 */
internal fun captionTrackChangedEventFingerprint(captionTrackType: String) = Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    parameters = listOf(captionTrackType, "L", "I", "Ljava/lang/String;"),
)

/**
 * Sets the text of one drawn line of subtitles. The line is a plain view that keeps its text in an
 * `Editable` and draws it through a `StaticLayout`.
 */
internal object SubtitleLineSetTextFingerprint : Fingerprint(
    classFingerprint = CaptionRowLayoutFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Ljava/lang/CharSequence;"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Landroid/text/Editable;"),
        methodCall(smali = "Landroid/text/Editable;->clear()V"),
        methodCall(smali = "Landroid/text/Editable;->append(Ljava/lang/CharSequence;)Landroid/text/Editable;"),
        methodCall(definingClass = "this", name = "setContentDescription"),
    )
)
