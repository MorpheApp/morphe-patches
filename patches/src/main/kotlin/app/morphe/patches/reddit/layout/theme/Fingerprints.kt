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
import app.morphe.patcher.anyInstruction
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import app.morphe.patches.reddit.misc.version.is_2026_50_0_or_greater
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

/**
 * Matches 2 classes with 2026.50.0+, which has a palette class with state and an immutable
 * palette class, both subclasses of an abstract palette class. The same applies to the
 * other palettes.
 */
internal object NeutralPaletteToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    strings = listOf(
        "Neutral(background=",
        ", backgroundCanvas=",
        ", backgroundContainer=",
        ", backgroundContainerStrong=",
        ", backgroundHovered=",
        ", backgroundStrong=",
        ", backgroundWeak="
    )
)

/**
 * The class the app reads neutral colors from: the palette class, or with 2026.50.0+
 * the abstract class of the palette classes.
 */
internal fun neutralPaletteType(): String {
    val classDef = NeutralPaletteToStringFingerprint.matchAll(1..2).first().originalClassDef
    return if (is_2026_50_0_or_greater) classDef.superclass!! else classDef.type
}

/**
 * Parameters are the colors in the order of [NeutralPaletteToStringFingerprint].
 */
internal class NeutralPaletteConstructorFingerprint(paletteClass: String) : Fingerprint(
    definingClass = paletteClass,
    name = "<init>",
    returnType = "V",
    parameters = List(25) { "J" }
)

/**
 * Matches 2 classes with 2026.50.0+, like [NeutralPaletteToStringFingerprint].
 */
internal object SecondaryPaletteToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    strings = listOf("Secondary(background=", ", backgroundHovered=", ", backgroundSelected=")
)

/**
 * Parameters are the normal, hovered and selected fills, then more colors.
 * Before 2026.50.0, R8 merged other palettes into this class, and a last int parameter
 * tells which one it is.
 */
internal class SecondaryPaletteConstructorFingerprint(paletteClass: String) : Fingerprint(
    definingClass = paletteClass,
    name = "<init>",
    returnType = "V",
    parameters = List(7) { "J" } + if (is_2026_50_0_or_greater) listOf() else listOf("I")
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
            definingClass = { neutralPaletteType() },
            parameters = listOf(),
            returnType = "J",
            location = MatchAfterWithin(15)
        ),
        opcode(Opcode.MOVE_RESULT_WIDE, MatchAfterImmediately())
    )
)

/**
 * The community drawer and other legacy screens use XML backgrounds outside the Compose palette.
 */
internal class LegacyScreenOnCreateViewFingerprint(screenClass: String) : Fingerprint(
    definingClass = screenClass,
    returnType = "Landroid/view/View;",
    parameters = listOf("Landroid/view/LayoutInflater;", "Landroid/view/ViewGroup;"),
    filters = listOf(
        methodCall(definingClass = "Lcom/reddit/screen/BaseScreen;", returnType = "Landroid/view/View;"),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately())
    )
)

/**
 * Community info reads the root from BaseScreen instead of using the returned view.
 */
internal object CommunityInfoOnCreateViewFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/screens/info/SubredditInfoScreen;",
    returnType = "Landroid/view/View;",
    parameters = listOf("Landroid/view/LayoutInflater;", "Landroid/view/ViewGroup;"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "Lcom/reddit/screen/BaseScreen;",
            type = "Landroid/view/View;"
        ),
        resourceLiteral(ResourceType.ID, "quarantine_info")
    )
)

internal class LegacyListItemInflateFingerprint(layout: String) : Fingerprint(
    filters = listOf(
        resourceLiteral(ResourceType.LAYOUT, layout),
        methodCall(
            parameters = listOf("Landroid/view/ViewGroup;", "I", "Landroid/view/ViewGroup;", "Z"),
            returnType = "Landroid/view/View;"
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately())
    )
)

internal object AlertDialogOnCreateFingerprint : Fingerprint(
    name = "onCreate",
    parameters = listOf("Landroid/os/Bundle;"),
    returnType = "V",
    filters = listOf(
        resourceLiteral(ResourceType.ID, "parentPanel"),
        methodCall(smali = "Landroid/view/Window;->findViewById(I)Landroid/view/View;"),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately()),
        resourceLiteral(ResourceType.ID, "buttonPanel")
    )
)

/**
 * After showing the dialog, Reddit applies the tertiary background to the neutral button
 * and then to the negative button.
 */
internal object AlertDialogButtonsFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L", "Z"),
    filters = listOf(
        resourceLiteral(ResourceType.ID, "title_template"),
        resourceLiteral(ResourceType.ATTR, "tertiaryButtonBackground"),
        methodCall(
            parameters = listOf("Landroid/content/Context;", "I"),
            returnType = "Landroid/graphics/drawable/Drawable;"
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately()),
        methodCall(smali = "Landroid/view/View;->setBackground(Landroid/graphics/drawable/Drawable;)V"),
        methodCall(
            parameters = listOf("Landroid/content/Context;", "I"),
            returnType = "Landroid/graphics/drawable/Drawable;"
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately()),
        methodCall(smali = "Landroid/view/View;->setBackground(Landroid/graphics/drawable/Drawable;)V")
    )
)

/**
 * The custom feeds list paints the space above its first row with an item decoration.
 */
internal object CustomFeedListDecorationConstructorFingerprint : Fingerprint(
    name = "<init>",
    parameters = listOf("Landroid/content/Context;", "Z", "Z"),
    filters = listOf(
        resourceLiteral(ResourceType.DIMEN, "single_pad"),
        resourceLiteral(ResourceType.ATTR, "rdt_body_color"),
        methodCall(smali = "Landroid/content/Context;->getColor(I)I"),
        opcode(Opcode.MOVE_RESULT, MatchAfterImmediately()),
        methodCall(smali = "Landroid/graphics/Paint;->setColor(I)V")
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
 * Loads a Reddit logo drawable.
 */
internal sealed class LogoFingerprint(val drawableName: String) : Fingerprint(
    filters = listOf(
        resourceLiteral(ResourceType.DRAWABLE, drawableName)
    )
)

internal object BrandFullColorLogoFingerprint : LogoFingerprint("icon_brand_full_color")

internal object SnooLogoFingerprint : LogoFingerprint("icon_snoo_logo")

/**
 * Snoo of the search bar.
 */
internal object SearchSnooLogoFingerprint : LogoFingerprint("icon_global_search_snoo")

/**
 * Sets the XML theme of an activity before its views are created.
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

/**
 * Extension stub flipped to true on Reddit versions that support Material You accents.
 */
internal object IsAccentSupportedFingerprint : Fingerprint(
    definingClass = EXTENSION_CLASS,
    name = "isAccentSupported",
    returnType = "Z",
    parameters = listOf()
)

/**
 * Static initializer of the Compose color palette, containing the stock accent and brand constants.
 */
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

/**
 * String representation of the Compose brand colors.
 * Matches 2 classes with 2026.50.0+, like [NeutralPaletteToStringFingerprint].
 */
internal object BrandColorsToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("Brand(background=")
    )
)

/**
 * Getters returning the Compose brand colors of a brand palette class ([BrandColorsToStringFingerprint]).
 * The class with state reads a state, and the immutable class of 2026.50.0+ reads a field.
 */
internal class BrandColorGetterFingerprint(paletteClass: String) : Fingerprint(
    definingClass = paletteClass,
    isStatic = false,
    returnType = "J",
    parameters = listOf(),
    filters = listOf(
        anyInstruction(
            methodCall(name = "getValue", returnType = "Ljava/lang/Object;"),
            fieldAccess(opcode = Opcode.IGET_WIDE, definingClass = "this")
        ),
        opcode(Opcode.RETURN_WIDE)
    )
)

/**
 * String representation of the Compose upvote colors.
 * Matches 2 classes with 2026.50.0+, like [NeutralPaletteToStringFingerprint].
 */
internal object UpvotePaletteToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("Upvote(background=")
    )
)

/**
 * Before 2026.50.0, R8 merged the downvote palette into this class, and a last int parameter
 * tells which one it is.
 */
internal class UpvotePaletteConstructorFingerprint(paletteClass: String) :
    Fingerprint(
        definingClass = paletteClass,
        name = "<init>",
        returnType = "V",
        parameters = List(10) { "J" } + if (is_2026_50_0_or_greater) listOf() else listOf("I")
    )

/**
 * String representation of the Compose primary button colors, calling the color getter first.
 * With 2026.50.0+ this is the palette class with state.
 */
internal object PrimaryColorsToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    filters = listOf(
        methodCall(
            opcodes = listOf(Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_VIRTUAL_RANGE),
            definingClass = "this",
            parameters = listOf(),
            returnType = "J"
        ),
        string("Primary(background=")
    )
)

/**
 * String representation of the immutable primary button colors of 2026.50.0+,
 * reading the color field first.
 */
internal object ImmutablePrimaryColorsToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_WIDE,
            definingClass = "this"
        ),
        string("Primary(background=")
    )
)

/**
 * Getter of the color that [ImmutablePrimaryColorsToStringFingerprint] reads first, 2026.50.0+
 */
internal object ImmutablePrimaryColorGetterFingerprint : Fingerprint(
    classFingerprint = ImmutablePrimaryColorsToStringFingerprint,
    isStatic = false,
    returnType = "J",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(reference = { ImmutablePrimaryColorsToStringFingerprint.instructionMatches.first().fieldReference }),
        opcode(Opcode.RETURN_WIDE, location = MatchAfterImmediately())
    )
)

/**
 * Color of the tab indicator: a palette getter, or with 2026.50.0+ a method that takes the theme.
 */
private fun tabIndicatorColorFilter() = anyInstruction(
    methodCall(opcode = Opcode.INVOKE_VIRTUAL, parameters = listOf(), returnType = "J"),
    methodCall(opcode = Opcode.INVOKE_STATIC, parameters = listOf("L", "L", "Z"), returnType = "J")
)

/**
 * Indicator below the selected top tab. Chooses its color for the selected and the other state.
 */
internal object TabIndicatorFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("I", "L", "L", "Z"),
    filters = listOf(
        tabIndicatorColorFilter(),
        opcode(Opcode.MOVE_RESULT_WIDE, location = MatchAfterImmediately()),
        tabIndicatorColorFilter(),
        opcode(Opcode.MOVE_RESULT_WIDE, location = MatchAfterImmediately()),
        literal(1.0f),
        literal(2.0f)
    )
)

/**
 * Navigation icon of the main top app bar, which opens the community drawer.
 */
internal object TopAppBarNavigationIconFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        string("main_top_app_bar_navigation_icon"),
        resourceLiteral(ResourceType.STRING, "community_menu_icon_content_description"),
        methodCall(
            opcode = Opcode.INVOKE_STATIC_RANGE,
            parameters = listOf("L", "Ljava/lang/String;", "L", "J", "Z", "L", "I", "I"),
            returnType = "V"
        )
    )
)

/**
 * Ring around the avatar of the navigation button of the account.
 */
internal object NavigationAvatarRingFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    name = "invoke",
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Ljava/lang/Object;", "Ljava/lang/Object;"),
    filters = listOf(
        literal(28f),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("L", "F"),
            returnType = "L",
            location = MatchAfterImmediately()
        ),
        // 2026.50.0+ gets the palette with a getter, which is further away.
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf(),
            returnType = "J",
            location = MatchAfterWithin(10)
        ),
        opcode(Opcode.MOVE_RESULT_WIDE, location = MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("L", "J", "L"),
            returnType = "L",
            location = MatchAfterWithin(2)
        )
    )
)
