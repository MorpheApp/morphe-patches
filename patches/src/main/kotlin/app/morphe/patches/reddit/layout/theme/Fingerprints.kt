/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5578
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.theme

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.Opcode

internal object NeutralPaletteToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    strings = listOf(
        "Neutral(background=",
        ", backgroundCanvas=",
        ", backgroundContainerStrong=",
        ", backgroundHovered=",
        ", backgroundStrong=",
        ", backgroundWeak="
    )
)

/**
 * Parameters are the colors in the order of [NeutralPaletteToStringFingerprint].
 */
internal object NeutralPaletteConstructorFingerprint : Fingerprint(
    classFingerprint = NeutralPaletteToStringFingerprint,
    name = "<init>",
    returnType = "V",
    parameters = List(25) { "J" }
)

private object SecondaryPaletteToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    strings = listOf("Secondary(background=", ", backgroundHovered=", ", backgroundSelected=")
)

/**
 * Parameters are the normal, hovered and selected fills, then more colors.
 * R8 merged other palettes into this class, and the last parameter tells which one it is.
 */
internal object SecondaryPaletteConstructorFingerprint : Fingerprint(
    classFingerprint = SecondaryPaletteToStringFingerprint,
    name = "<init>",
    returnType = "V",
    parameters = List(7) { "J" } + "I"
)

private object ProfileHeaderColorsToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    strings = listOf("ProfileHeaderColors(displayName=", ", bannerBackground=", ", collapsedTopAppBarBackground=")
)

/**
 * The 8th parameter is the banner background.
 */
internal object ProfileHeaderColorsConstructorFingerprint : Fingerprint(
    classFingerprint = ProfileHeaderColorsToStringFingerprint,
    name = "<init>",
    returnType = "V",
    parameters = List(9) { "J" }
)

private object ProfileBannerBoxFingerprint : Fingerprint(
    returnType = "V",
    strings = listOf("profile_banner_box")
)

/**
 * Fade of the profile banner, from transparent at 10% to black at 90%.
 */
internal object ProfileBannerGradientFingerprint : Fingerprint(
    classFingerprint = ProfileBannerBoxFingerprint,
    returnType = "V",
    parameters = listOf("L", "L", "I"),
    filters = listOf(
        literal(0.1f),
        methodCall(
            smali = "Ljava/lang/Float;->valueOf(F)Ljava/lang/Float;",
            location = MatchAfterWithin(3)
        ),
        fieldAccess(opcode = Opcode.SGET_WIDE, type = "J", location = MatchAfterWithin(5)),
        literal(0.9f),
        methodCall(
            smali = "Ljava/lang/Float;->valueOf(F)Ljava/lang/Float;",
            location = MatchAfterWithin(3)
        ),
        fieldAccess(opcode = Opcode.SGET_WIDE, type = "J", location = MatchAfterWithin(5))
    )
)

/**
 * Background of a Mod Tools row, with the gilded neutral color for highlighted rows such as Mod Guide.
 */
internal object ModToolHighlightBackgroundFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/mod/tools/screen/",
    returnType = "V",
    strings = listOf("mod_tool_item"),
    filters = listOf(
        methodCall(opcode = Opcode.INVOKE_INTERFACE, parameters = listOf(), returnType = "Z"),
        opcode(Opcode.MOVE_RESULT, MatchAfterImmediately()),
        opcode(Opcode.IF_EQZ, MatchAfterWithin(3)),
        methodCall(
            definingClass = { NeutralPaletteToStringFingerprint.originalClassDef.type },
            parameters = listOf(),
            returnType = "J",
            location = MatchAfterWithin(15)
        ),
        opcode(Opcode.MOVE_RESULT_WIDE, MatchAfterImmediately())
    )
)

/**
 * The community drawer has an XML background, outside the Compose palette.
 */
internal object CommunityDrawerOnCreateViewFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/screens/drawer/community/CommunityDrawerScreen;",
    returnType = "Landroid/view/View;",
    parameters = listOf("Landroid/view/LayoutInflater;", "Landroid/view/ViewGroup;"),
    filters = listOf(
        methodCall(definingClass = "Lcom/reddit/screen/BaseScreen;", returnType = "Landroid/view/View;"),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately())
    )
)

internal object ProfileAboutInflateFingerprint : Fingerprint(
    filters = listOf(
        resourceLiteral(ResourceType.LAYOUT, "profile_account"),
        methodCall(
            smali = "Landroid/view/LayoutInflater;->inflate(ILandroid/view/ViewGroup;Z)Landroid/view/View;",
            location = MatchAfterWithin(3)
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately())
    )
)

/**
 * Inflates each kind of widget of the community About tab with the same helper.
 */
internal object CommunityAboutWidgetInflateFingerprint : Fingerprint(
    returnType = "L",
    parameters = listOf("Landroid/view/ViewGroup;", "I"),
    filters = listOf(
        resourceLiteral(ResourceType.LAYOUT, "widget_rule_v2"),
        resourceLiteral(ResourceType.LAYOUT, "widget_header_v2"),
        methodCall(
            parameters = listOf("Landroid/view/ViewGroup;", "I", "Landroid/view/ViewGroup;", "Z"),
            returnType = "Landroid/view/View;"
        )
    )
)

/**
 * The community About list draws the gaps between sections with an XML drawable.
 */
internal object CommunityAboutDividerFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/screens/about/SubredditAboutScreen;",
    returnType = "Landroid/view/View;",
    parameters = listOf("Landroid/view/LayoutInflater;", "Landroid/view/ViewGroup;"),
    filters = listOf(
        resourceLiteral(ResourceType.ATTR, "rdt_horizontal_divider_listing_large_drawable"),
        methodCall(
            parameters = listOf("Landroid/content/Context;", "I"),
            returnType = "Landroid/graphics/drawable/Drawable;",
            location = MatchAfterWithin(3)
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately())
    )
)

/**
 * Legacy option sheets, such as the community sort sheet, inflate their frame from XML.
 */
internal object LegacyOptionSheetFrameFingerprint : Fingerprint(
    returnType = "Landroid/view/View;",
    parameters = listOf("Landroid/view/View;"),
    filters = listOf(
        resourceLiteral(ResourceType.LAYOUT, "bottomsheet_frame"),
        resourceLiteral(ResourceType.ID, "bottomsheet_frame"),
        methodCall(
            smali = "Landroid/view/View;->findViewById(I)Landroid/view/View;",
            location = MatchAfterWithin(3)
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately())
    )
)

internal object SheetBackgroundFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/ui/sheet/BottomSheetLayout;",
    name = "setSheetBackground",
    returnType = "V",
    parameters = listOf("Landroid/graphics/drawable/Drawable;")
)

internal object SheetIndicatorConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/ui/sheet/SheetIndicatorView;",
    name = "<init>",
    parameters = listOf("Landroid/content/Context;", "Landroid/util/AttributeSet;", "I"),
    filters = listOf(
        methodCall(smali = "Landroid/content/Context;->getColor(I)I"),
        opcode(Opcode.MOVE_RESULT, MatchAfterImmediately()),
        methodCall(
            smali = "Landroid/graphics/drawable/GradientDrawable;->setColor(I)V",
            location = MatchAfterWithin(3)
        )
    )
)

/**
 * Extension stub flipped to true on Reddit versions that have the recolorable logo drawables.
 */
internal object IsLogoSupportedFingerprint : Fingerprint(
    definingClass = EXTENSION_CLASS,
    name = "isLogoSupported",
    returnType = "Z",
    parameters = listOf()
)

/**
 * Search bar Snoo logo drawable lookup.
 */
internal object SearchSnooLogoFingerprint : Fingerprint(
    filters = listOf(
        resourceLiteral(ResourceType.DRAWABLE, "icon_global_search_snoo")
    )
)

/**
 * Full-color Reddit brand logo drawable lookup.
 */
internal object BrandFullColorLogoFingerprint : Fingerprint(
    filters = listOf(
        resourceLiteral(ResourceType.DRAWABLE, "icon_brand_full_color")
    )
)

/**
 * Snoo logo drawable lookup.
 */
internal object SnooLogoFingerprint : Fingerprint(
    filters = listOf(
        resourceLiteral(ResourceType.DRAWABLE, "icon_snoo_logo")
    )
)

/**
 * Legacy activity theme setup where Reddit applies its XML theme before views are created.
 */
internal object ThemeDelegateOnCreateFingerprint : Fingerprint(
    name = "onCreate",
    returnType = "V",
    parameters = listOf("Landroid/os/Bundle;"),
    filters = listOf(
        string("RedditThemeDelegate.onPreCreate"),
        methodCall(definingClass = "Landroid/content/Context;", name = "setTheme")
    )
)
