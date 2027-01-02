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
import app.morphe.patcher.anyInstruction
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

private const val FULL_BLEED_VIEW_MODEL_CLASS = "Lcom/reddit/fullbleedplayer/ui/FullBleedViewModel;"
private const val FULL_BLEED_CHROME_STATE_CLASS = "Lcom/reddit/fullbleedplayer/ui/FullBleedChromeState;"

/**
 * Base activity of the app, which the full screen video player activity extends.
 */
internal object UserLeaveHintFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/legacyactivity/",
    name = "onUserLeaveHint",
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(
            definingClass = "Ljava/lang/System;",
            name = "currentTimeMillis"
        )
    )
)

/**
 * AndroidX ComponentActivity, whose method is final and cannot be overridden by the player activity.
 */
internal object PictureInPictureModeChangedFingerprint : Fingerprint(
    definingClass = "Landroidx/activity/",
    name = "onPictureInPictureModeChanged",
    returnType = "V",
    parameters = listOf("Z", "Landroid/content/res/Configuration;")
)

/**
 * Combines the conditions for the player to be active, and plays or pauses it.
 * The last call passes the combined result as its first argument.
 */
internal object FullBleedUpdateActiveFingerprint : Fingerprint(
    definingClass = FULL_BLEED_VIEW_MODEL_CLASS,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(definingClass = "Ljava/util/Set;", name = "contains"),
        methodCall(definingClass = "Ljava/lang/Boolean;", name = "booleanValue"),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = MatchAfterImmediately()
        ),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            returnType = "V",
            parameters = listOf("Z", "L", "Ljava/lang/Object;")
        )
    )
)

/**
 * Before 2026.45.0 the combined conditions are calculated by the callers,
 * and this method plays or pauses the player with the result.
 */
internal object LegacyFullBleedSetActiveFingerprint : Fingerprint(
    definingClass = FULL_BLEED_VIEW_MODEL_CLASS,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Z"),
    filters = listOf(
        methodCall(definingClass = "Ljava/lang/Boolean;", name = "booleanValue"),
        fieldAccess(opcode = Opcode.IPUT_BOOLEAN, definingClass = "this")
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
            type = { ToggleChromeFingerprint.instructionMatches.last().methodReference.definingClass }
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

internal object ChromeStateNsfwFingerprint : Fingerprint(
    definingClass = FULL_BLEED_CHROME_STATE_CLASS,
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string(", isNsfw="),
        // An outlined helper appends both strings with the two booleans loaded after them,
        // and the second boolean is the one appended after ", isNsfw=".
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

/**
 * Before 2026.45.0 the chrome state has no NSFW flag. The video page holds the analytics model
 * of the post instead, whose flag is set from the post.
 */
internal object LegacyVideoPagePostToStringFingerprint : Fingerprint(
    definingClass = { VideoPageToStringFingerprint.originalClassDef.type },
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string(", postAnalyticsModelPost="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = MatchAfterWithin(5)
        )
    )
)

internal object LegacyPostNsfwToStringFingerprint : Fingerprint(
    definingClass = { LegacyVideoPagePostToStringFingerprint.instructionMatches.last().fieldReference.type },
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string(", nsfw="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/Boolean;",
            location = MatchAfterWithin(5)
        )
    )
)

internal object VideoMetadataToStringFingerprint : Fingerprint(
    definingClass = { VideoPageToStringFingerprint.instructionMatches[2].fieldReference.type },
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string(", dimensions="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = MatchAfterWithin(5)
        )
    )
)

internal object VideoDimensionsToStringFingerprint : Fingerprint(
    definingClass = { VideoMetadataToStringFingerprint.instructionMatches.last().fieldReference.type },
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("VideoDimensions(width="),
        // Width.
        fieldAccess(
            opcode = Opcode.IGET,
            definingClass = "this",
            type = "I",
            location = MatchAfterWithin(5)
        ),
        // Height.
        fieldAccess(
            opcode = Opcode.IGET,
            definingClass = "this",
            type = "I",
            location = MatchAfterWithin(5)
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

/**
 * Handles a tap on the video, which shows or hides the buttons drawn over it.
 */
internal object ToggleChromeFingerprint : Fingerprint(
    filters = listOf(
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            definingClass = "Lcom/reddit/screen/configurationchange/ScreenOrientation;",
            name = "LANDSCAPE"
        ),
        // ChromeStateModification.
        opcode(Opcode.NEW_INSTANCE),
        // Modifier lambda, which is a class shared by many lambdas and selected by a number.
        opcode(Opcode.NEW_INSTANCE, location = MatchAfterImmediately()),
        anyInstruction(
            opcode(Opcode.CONST_4),
            opcode(Opcode.CONST_16),
            location = MatchAfterImmediately()
        ),
        methodCall(
            name = "<init>",
            parameters = listOf("I"),
            returnType = "V",
            location = MatchAfterImmediately()
        ),
        methodCall(
            definingClass = { ChromeStateModificationToStringFingerprint.originalClassDef.type },
            name = "<init>",
            parameters = listOf("Lkotlin/jvm/functions/Function1;"),
            returnType = "V",
            location = MatchAfterImmediately()
        ),
        // Applies the modification.
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("L"),
            returnType = "V",
            location = MatchAfterImmediately()
        )
    )
)
