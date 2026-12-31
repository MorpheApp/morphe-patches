/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7381
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.cornerstyle

import app.morphe.patcher.Fingerprint
import app.morphe.patches.reddit.misc.compose.RoundedCornerShapeFingerprint
import app.morphe.patches.reddit.misc.compose.RoundedCornerShapeToStringFingerprint
import com.android.tools.smali.dexlib2.AccessFlags

internal const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/CornerStylePatch;"

/**
 * RoundedCornerShape(topStart, topEnd, bottomEnd, bottomStart).
 */
internal object RoundedCornerShapeFourCornersFingerprint : Fingerprint(
    definingClass = { RoundedCornerShapeFingerprint.originalMethod.definingClass },
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = { RoundedCornerShapeToStringFingerprint.originalClassDef.type },
    parameters = { listOf("F", "F", "F", "F") }
)
