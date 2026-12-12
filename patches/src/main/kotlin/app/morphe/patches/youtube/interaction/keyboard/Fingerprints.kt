/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.interaction.keyboard

import app.morphe.patcher.Fingerprint
import app.morphe.patches.youtube.shared.YOUTUBE_MAIN_ACTIVITY_CLASS_TYPE
import com.android.tools.smali.dexlib2.AccessFlags

/**
 * Where every key the app receives arrives, before the view holding the focus is offered it.
 *
 * <p>The app answers a handful of keys of its own from here, and it checks first whether the focus
 * is a text field so that typing is never taken for a shortcut.
 */
internal object MainActivityDispatchKeyEventFingerprint : Fingerprint(
    definingClass = YOUTUBE_MAIN_ACTIVITY_CLASS_TYPE,
    name = "dispatchKeyEvent",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf("Landroid/view/KeyEvent;")
)
