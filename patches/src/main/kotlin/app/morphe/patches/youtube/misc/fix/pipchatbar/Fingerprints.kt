package app.morphe.patches.youtube.misc.fix.pipchatbar

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.string
import app.morphe.patches.youtube.shared.YOUTUBE_MAIN_ACTIVITY_CLASS_TYPE
import com.android.tools.smali.dexlib2.Opcode

internal object PipModeChangedFingerprint : Fingerprint(
    definingClass = YOUTUBE_MAIN_ACTIVITY_CLASS_TYPE,
    name = "onPictureInPictureModeChanged",
    returnType = "V",
    parameters = listOf("Z", "Landroid/content/res/Configuration;"),
)

/**
 * Handles an intent that the main activity gets while it is already open.
 */
internal object MainActivityNewIntentFingerprint : Fingerprint(
    definingClass = YOUTUBE_MAIN_ACTIVITY_CLASS_TYPE,
    returnType = "V",
    parameters = listOf("Landroid/content/Intent;"),
    filters = listOf(
        string("background_failed_dismissible_dialog")
    )
)

/**
 * Constructor of the class that describes a page of the app.
 */
internal object PaneFromParcelFingerprint : Fingerprint(
    name = "<init>",
    returnType = "V",
    parameters = listOf("Landroid/os/Parcel;"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT_OBJECT, type = "Landroid/os/Bundle;"),
        string("Failed to read fragmentClass.")
    )
)
