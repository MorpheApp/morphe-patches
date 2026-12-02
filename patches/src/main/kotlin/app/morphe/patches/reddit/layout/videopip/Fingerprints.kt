/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5699
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.videopip

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

internal const val FULL_BLEED_VIEW_MODEL_CLASS = "Lcom/reddit/fullbleedplayer/ui/FullBleedViewModel;"
internal const val FULL_BLEED_CHROME_STATE_CLASS = "Lcom/reddit/fullbleedplayer/ui/FullBleedChromeState;"
internal const val CHROME_PRODUCER_TYPE = "Lcom/reddit/fullbleedplayer/data/viewstateproducers/f;"

internal object UserLeaveHintFingerprint : Fingerprint(
    name = "onUserLeaveHint",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(
            definingClass = "Ljava/lang/System;",
            name = "currentTimeMillis"
        )
    )
)

internal object PictureInPictureModeChangedFingerprint : Fingerprint(
    name = "onPictureInPictureModeChanged",
    returnType = "V",
    parameters = listOf("Z", "Landroid/content/res/Configuration;")
)

internal object FullBleedUpdateActiveFingerprint : Fingerprint(
    definingClass = FULL_BLEED_VIEW_MODEL_CLASS,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(definingClass = "Ljava/util/Set;", name = "contains"),
        methodCall(definingClass = "Ljava/lang/Boolean;", name = "booleanValue"),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        methodCall(definingClass = "Ljava/lang/Boolean;", name = "booleanValue"),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately())
    )
)

internal object FullBleedCurrentPageFingerprint : Fingerprint(
    definingClass = FULL_BLEED_VIEW_MODEL_CLASS,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = CHROME_PRODUCER_TYPE
        )
    )
)

internal object VideoPageToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("Video(viewId="),
        string(", videoMetadata="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = MatchAfterWithin(3)
        ),
        string(", chrome="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = FULL_BLEED_CHROME_STATE_CLASS,
            location = MatchAfterWithin(3)
        )
    )
)

internal object ChromeStateToStringFingerprint : Fingerprint(
    definingClass = FULL_BLEED_CHROME_STATE_CLASS,
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string(", isVisible="),
        fieldAccess(
            opcode = Opcode.IGET_BOOLEAN,
            definingClass = "this",
            type = "Z",
            location = MatchAfterWithin(3)
        ),
        string(", isNsfw="),
        // Outlined helper appends the second boolean after ", isNsfw=".
        string(", isSpoiler=", location = MatchAfterImmediately()),
        fieldAccess(
            opcode = Opcode.IGET_BOOLEAN,
            definingClass = "this",
            type = "Z",
            location = MatchAfterImmediately()
        ),
        fieldAccess(
            opcode = Opcode.IGET_BOOLEAN,
            definingClass = "this",
            type = "Z",
            location = MatchAfterImmediately()
        )
    )
)

internal object VideoMediaStateToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("VideoMediaState(key="),
        string(", playerState=")
    )
)

internal object VideoMediaStateConstructorFingerprint : Fingerprint(
    classFingerprint = VideoMediaStateToStringFingerprint,
    name = "<init>",
    returnType = "V",
    parameters = listOf("L", "J", "Z", "L")
)

internal object ChromeStateModificationToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("ChromeStateModification(modifier=")
    )
)

internal object ToggleChromeFingerprint : Fingerprint(
    filters = listOf(
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            definingClass = "Lcom/reddit/screen/configurationchange/ScreenOrientation;",
            name = "LANDSCAPE"
        ),
        opcode(Opcode.NEW_INSTANCE),
        opcode(Opcode.NEW_INSTANCE, location = MatchAfterImmediately()),
        methodCall(
            name = "<init>",
            parameters = listOf("I"),
            returnType = "V",
            location = MatchAfterWithin(1)
        ),
        methodCall(
            definingClass = { ChromeStateModificationToStringFingerprint.originalClassDef },
            name = "<init>",
            parameters = listOf("Lkotlin/jvm/functions/Function1;"),
            returnType = "V",
            location = MatchAfterImmediately()
        ),
        methodCall(
            definingClass = CHROME_PRODUCER_TYPE,
            parameters = listOf("L"),
            returnType = "V",
            location = MatchAfterImmediately()
        )
    )
)
