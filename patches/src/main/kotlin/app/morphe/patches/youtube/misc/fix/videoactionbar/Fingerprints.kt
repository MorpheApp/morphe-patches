/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.fix.videoactionbar

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patches.youtube.shared.CLIENT_INFO_CLASS
import com.android.tools.smali.dexlib2.Opcode

internal object BuildInnerTubeProtoRequestBodyFingerprint : Fingerprint(
//    classFingerprint = BuildInnerTubeProtoRequestUriFingerprint,
    parameters = listOf("L"),
    returnType = "Lcom/google/protobuf/MessageLite;",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = CLIENT_INFO_CLASS
        )
    )
)

/**
 * [BuildInnerTubeProtoRequestBodyFingerprint] of any request class.
 */
internal object InnerTubeRequestBodyFingerprint : Fingerprint(
    parameters = listOf("L"),
    returnType = "Lcom/google/protobuf/MessageLite;",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = CLIENT_INFO_CLASS
        )
    )
)

internal fun getConfigInfoFingerprint(configInfoClass: String) = object : Fingerprint(
    definingClass = configInfoClass,
    name = "<init>",
    parameters = listOf(),
    returnType = "V",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;"
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;"
        )
    )
) {}

/**
 * Makes the layout of a Litho text. Matches the read of the most lines the text can have,
 * and the read of the text after it.
 */
internal object LithoTextLayoutMaxLinesFingerprint : Fingerprint(
    returnType = "Landroid/text/Layout;",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET, type = "I"),
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Ljava/lang/CharSequence;", location = MatchAfterWithin(3)),
        methodCall(definingClass = "Landroid/text/BoringLayout;", name = "isBoring", location = MatchAfterWithin(3)),
        methodCall(definingClass = $$"Landroid/text/StaticLayout$Builder;", name = "setMaxLines")
    )
)

/**
 * Makes the layout of a RenderNext text, 21.25+. The parameters include the text and the most lines it can have.
 * There are two of them, one for each type of the texts.
 */
internal object RenderNextTextLayoutMaxLinesFingerprint : Fingerprint(
    returnType = "Landroid/text/Layout;",
    parameters = listOf(
        "Ljava/lang/CharSequence;",
        "Landroid/text/TextPaint;",
        "I", // Width.
        $$"Landroid/text/Layout$Alignment;",
        "Landroid/text/TextDirectionHeuristic;",
        "Z",
        "Z",
        $$"Landroid/text/TextUtils$TruncateAt;",
        "I", // Max lines.
        "Z",
        "L",
        "L",
        "Ljava/lang/Integer;"
    ),
    filters = listOf(
        methodCall(definingClass = $$"Landroid/text/StaticLayout$Builder;", name = "setMaxLines")
    )
)

/**
 * The number of lines that RenderNext keeps of a text laid out without a limit, 21.25+.
 * The parameters are the most lines the text can have, its height measure spec, and its layout.
 */
internal object RenderNextTextLineCountFingerprint : Fingerprint(
    returnType = "I",
    parameters = listOf("I", "I", "Landroid/text/Layout;"),
    filters = listOf(
        methodCall(smali = "Landroid/text/Layout;->getLineForVertical(I)I"),
        methodCall(smali = "Ljava/lang/Math;->min(II)I")
    )
)

/**
 * Shows a comment at the start of the fullscreen quick actions, in portrait fullscreen, 21.49+.
 */
internal object PortraitFullscreenPivotFeatureFlagFingerprint : Fingerprint(
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        literal(45901975L)
    )
)

/**
 * [PortraitFullscreenPivotFeatureFlagFingerprint] in landscape fullscreen, 21.49+.
 */
internal object LandscapeFullscreenPivotFeatureFlagFingerprint : Fingerprint(
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        literal(45901976L)
    )
)
