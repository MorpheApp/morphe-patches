/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.video.quality

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchFirst
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.string
import app.morphe.patches.shared.misc.videoinformation.VideoQualityFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

/**
 * Sets the qualities of the quality menu and the index of the quality playing.
 * Called when the format of the video stream changes, with the 'Auto' quality first.
 */
internal object VideoQualityMenuSetQualitiesFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = { listOf("[${VideoQualityFingerprint.originalClassDef.type}", "I", "Z") },
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = { "[${VideoQualityFingerprint.originalClassDef.type}" },
            location = MatchFirst()
        ),
        fieldAccess(
            opcode = Opcode.IPUT,
            definingClass = "this",
            type = "I",
            location = MatchAfterImmediately()
        ),
        fieldAccess(
            opcode = Opcode.IPUT_BOOLEAN,
            definingClass = "this",
            type = "Z",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * The item click listener of the quality menu,
 * which sets the resolution of the selected quality with the listener of the menu.
 */
internal object VideoQualityItemOnClickFingerprint : Fingerprint(
    name = "onItemClick",
    returnType = "V",
    parameters = listOf(
        "Landroid/widget/AdapterView;",
        "Landroid/view/View;",
        "I",
        "J"
    ),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET,
            definingClass = { VideoQualityFingerprint.originalClassDef.type },
            type = "I"
        ),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf("I"),
            returnType = "V",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Handles the command of the Quality item of the player menu,
 * and shows the old list of the qualities ([VideoQualityItemOnClickFingerprint]).
 */
internal object VideoQualityPickerCommandFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        string("VIDEO_QUALITIES_MENU_BOTTOM_SHEET_FRAGMENT")
    )
)

/**
 * Shows a menu in the sheet of the player menu, with the menu renderer, the object the commands
 * of the items are tagged with, the toggle state of the items and the interaction logger.
 */
internal object MenuSheetShowMenuFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L", "Ljava/lang/Object;", "L", "L"),
    filters = listOf(
        string("MUSIC_MENU_BOTTOM_SHEET_FRAGMENT_TAG")
    )
)
