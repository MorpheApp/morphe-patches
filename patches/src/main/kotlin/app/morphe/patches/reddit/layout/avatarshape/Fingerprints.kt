/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7381
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.avatarshape

import app.morphe.patcher.Fingerprint
import com.android.tools.smali.dexlib2.AccessFlags

internal const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/AvatarShapePatch;"

/**
 * Returns the Compose Shape for a design system AvatarShape, 2026.24.0+
 */
internal object AvatarOutlineFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf(
        "Lcom/reddit/ui/compose/ds/AvatarShape;",
        "Lcom/reddit/ui/compose/ds/AvatarSize;",
        "F"
    )
)
