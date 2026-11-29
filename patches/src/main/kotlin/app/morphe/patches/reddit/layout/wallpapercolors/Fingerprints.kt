/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.wallpapercolors

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

internal const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/WallpaperColorsPatch;"

internal object IsLogoSupportedFingerprint : Fingerprint(
    definingClass = EXTENSION_CLASS,
    name = "isLogoSupported",
    returnType = "Z",
    parameters = listOf()
)

internal object ColorPaletteFingerprint : Fingerprint(
    name = "<clinit>",
    returnType = "V",
    filters = listOf(
        literal(0xFFF7F8FDL),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("J"),
            returnType = "J",
            location = MatchAfterWithin(3)
        ),
        literal(0xFF1870F4L),
        literal(0xFFFF4500L)
    )
)

private object BrandColorsToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("Brand(background=")
    )
)

internal object BrandColorGetterFingerprint : Fingerprint(
    classFingerprint = BrandColorsToStringFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC),
    returnType = "J",
    parameters = listOf(),
    filters = listOf(
        methodCall(name = "getValue", returnType = "Ljava/lang/Object;"),
        opcode(Opcode.RETURN_WIDE)
    )
)

internal object PrimaryColorsToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = "this",
            parameters = listOf(),
            returnType = "J"
        ),
        string("Primary(background=")
    )
)

internal object SearchSnooLogoFingerprint : Fingerprint(
    filters = listOf(
        resourceLiteral(ResourceType.DRAWABLE, "icon_global_search_snoo")
    )
)

internal object BrandFullColorLogoFingerprint : Fingerprint(
    filters = listOf(
        resourceLiteral(ResourceType.DRAWABLE, "icon_brand_full_color")
    )
)

internal object SnooLogoFingerprint : Fingerprint(
    filters = listOf(
        resourceLiteral(ResourceType.DRAWABLE, "icon_snoo_logo")
    )
)

internal object ThemeDelegateOnCreateFingerprint : Fingerprint(
    name = "onCreate",
    returnType = "V",
    parameters = listOf("Landroid/os/Bundle;"),
    filters = listOf(
        string("RedditThemeDelegate.onPreCreate"),
        methodCall(definingClass = "Landroid/content/Context;", name = "setTheme")
    )
)
