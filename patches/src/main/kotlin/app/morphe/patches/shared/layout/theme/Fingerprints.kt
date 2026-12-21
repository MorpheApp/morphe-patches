/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.shared.layout.theme

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

internal object ThemeFilterInvertAvailableFingerprint : Fingerprint(
    definingClass = THEME_FILTER_EXTENSION_CLASS,
    name = "isInvertAvailable",
    returnType = "Z",
    parameters = listOf()
)

internal object LithoOnBoundsChangeFingerprint : Fingerprint(
    classFingerprint = Fingerprint(
        accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
        returnType = "V",
        parameters = listOf(),
        filters = listOf(
            methodCall(smali = $$"Landroid/graphics/Path;->addRoundRect(Landroid/graphics/RectF;[FLandroid/graphics/Path$Direction;)V"),
            fieldAccess(
                opcode = Opcode.IPUT_OBJECT,
                definingClass = "this",
                type = "Landroid/graphics/Path;"
            )
        )
    ),
    name = "onBoundsChange",
    accessFlags = listOf(AccessFlags.PROTECTED, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/graphics/Rect;"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Landroid/graphics/Paint",
            location = MatchAfterWithin(10)
        ),
        methodCall(
            smali = "Landroid/graphics/Paint;->setColor(I)V",
            location = MatchAfterImmediately()
        )
    )
)

// YT 21.29, Music 9.29 and older.
internal object LithoOnBoundsChangeLegacyFingerprint : Fingerprint(
    name = "onBoundsChange",
    accessFlags = listOf(AccessFlags.PROTECTED, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/graphics/Rect;"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Landroid/graphics/Path;"
        ),

        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Landroid/graphics/Paint",
            location = MatchAfterWithin(10)
        ),
        methodCall(
            smali = "Landroid/graphics/Paint;->setColor(I)V",
            location = MatchAfterImmediately()
        )
    )
)

internal object AccentColorResourceNamesFingerprint : Fingerprint(
    definingClass = THEME_COLOR_EXTENSION_CLASS,
    name = "accentColorResourceNames",
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
    returnType = "Ljava/lang/String;",
    parameters = listOf()
)

internal object TextColorResourceNamesFingerprint : Fingerprint(
    definingClass = THEME_COLOR_EXTENSION_CLASS,
    name = "textColorResourceNames",
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
    returnType = "Ljava/lang/String;",
    parameters = listOf()
)

internal object LightTextColorResourceNamesFingerprint : Fingerprint(
    definingClass = THEME_COLOR_EXTENSION_CLASS,
    name = "lightTextColorResourceNames",
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
    returnType = "Ljava/lang/String;",
    parameters = listOf()
)

internal object DarkColorResourceNamesFingerprint : Fingerprint(
    definingClass = THEME_COLOR_EXTENSION_CLASS,
    name = "darkColorResourceNames",
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
    returnType = "Ljava/lang/String;",
    parameters = listOf()
)

internal object LightColorResourceNamesFingerprint : Fingerprint(
    definingClass = THEME_COLOR_EXTENSION_CLASS,
    name = "lightColorResourceNames",
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
    returnType = "Ljava/lang/String;",
    parameters = listOf()
)

internal object PatchedThemeColorDarkFingerprint : Fingerprint(
    definingClass = THEME_COLOR_EXTENSION_CLASS,
    name = "patchedThemeColorDark",
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
    returnType = "Ljava/lang/String;",
    parameters = listOf()
)

internal object PatchedThemeColorLightFingerprint : Fingerprint(
    definingClass = THEME_COLOR_EXTENSION_CLASS,
    name = "patchedThemeColorLight",
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
    returnType = "Ljava/lang/String;",
    parameters = listOf()
)

internal object LithoImageColorFilterFingerprint : Fingerprint(
    classFingerprint = Fingerprint(
        name = "draw",
        parameters = listOf("Landroid/graphics/Canvas;"),
        returnType = "V",
        filters = listOf(
            methodCall(
                smali = $$"Landroid/graphics/BitmapShader;-><init>(Landroid/graphics/Bitmap;Landroid/graphics/Shader$TileMode;Landroid/graphics/Shader$TileMode;)V"
            ),
            methodCall(
                smali = "Landroid/graphics/Canvas;->drawRect(Landroid/graphics/RectF;Landroid/graphics/Paint;)V"
            )
        )
    ),
    name = "setColorFilter",
    parameters = listOf("Landroid/graphics/ColorFilter;"),
    returnType = "V"
)

internal object LottieLayerColorFingerprint : Fingerprint(
    parameters = listOf(
        "Landroid/graphics/Canvas;",
        "Landroid/graphics/Matrix;",
        "I"
    ),
    returnType = "V",
    filters = listOf(
        methodCall(smali = "Landroid/graphics/Paint;->setColor(I)V")
    )
)
