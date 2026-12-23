/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4175
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.interaction.pictureinpicture

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchFirst
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.opcode
import com.android.tools.smali.dexlib2.Opcode

/**
 * Sets the picture-in-picture actions. All app code that updates the actions calls this.
 */
internal object SetPipActionsFingerprint : Fingerprint(
    filters = listOf(
        methodCall(
            smali = $$"Landroid/app/PictureInPictureParams$Builder;->setActions(Ljava/util/List;)Landroid/app/PictureInPictureParams$Builder;"
        )
    )
)

/**
 * Applies the changed picture-in-picture params, such as the actions, to the activity.
 * Does nothing if picture-in-picture is turned off in the YouTube settings.
 */
internal object ApplyPipParamsFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        // If picture-in-picture can be used.
        methodCall(
            definingClass = "this",
            returnType = "Z",
            parameters = listOf(),
            location = MatchFirst()
        ),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        newInstance($$"Landroid/app/PictureInPictureParams$Builder;"),
        // Function.apply(), called on the changes of the params.
        methodCall(
            returnType = "Ljava/lang/Object;",
            parameters = listOf("Ljava/util/function/Function;", "Ljava/lang/Object;")
        )
    )
)

/**
 * If the actions are set up when the picture-in-picture window opens, and not when the app starts.
 * Only this also works if picture-in-picture is turned off in the YouTube settings.
 */
internal object SetUpPipActionsOnEnterFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45789088L)
    )
)
