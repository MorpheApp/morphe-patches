/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/issues/1650
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.theme

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import com.android.tools.smali.dexlib2.Opcode

private object NeutralPaletteToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    strings = listOf(
        "Neutral(background=", ", backgroundCanvas=", ", backgroundContainer=", ", backgroundContainerStrong=",
        ", backgroundStrong=", ", backgroundWeak="
    )
)

internal object NeutralPaletteConstructorFingerprint : Fingerprint(
    definingClass = { NeutralPaletteToStringFingerprint.originalClassDef.type },
    name = "<init>",
    parameters = List(25) { "J" },
    returnType = "V"
)

private object SecondaryPaletteToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    strings = listOf("Secondary(background=", ", backgroundHovered=", ", backgroundSelected=")
)

internal object SecondaryPaletteConstructorFingerprint : Fingerprint(
    definingClass = { SecondaryPaletteToStringFingerprint.originalClassDef.type },
    name = "<init>",
    parameters = List(7) { "J" } + "I",
    returnType = "V"
)

private object ProfileHeaderColorsToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    strings = listOf("ProfileHeaderColors(displayName=", ", bannerBackground=", ", collapsedTopAppBarBackground=")
)

internal object ProfileHeaderColorsConstructorFingerprint : Fingerprint(
    definingClass = { ProfileHeaderColorsToStringFingerprint.originalClassDef.type },
    name = "<init>",
    parameters = List(9) { "J" },
    returnType = "V"
)

private object ProfileBannerBoxFingerprint : Fingerprint(
    returnType = "V",
    strings = listOf("profile_banner_box")
)

internal object ProfileBannerGradientFingerprint : Fingerprint(
    definingClass = { ProfileBannerBoxFingerprint.originalClassDef.type },
    returnType = "V",
    parameters = listOf("L", "L", "I"),
    filters = listOf(
        // The cover scrim fades from transparent at 10% to opaque at 90%.
        literal(0.1f.toRawBits().toLong()),
        methodCall("Ljava/lang/Float;->valueOf(F)Ljava/lang/Float;", location = MatchAfterImmediately()),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.SGET_WIDE, type = "J", location = MatchAfterImmediately()),
        literal(0.9f.toRawBits().toLong()),
        methodCall("Ljava/lang/Float;->valueOf(F)Ljava/lang/Float;", location = MatchAfterImmediately()),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.SGET_WIDE, type = "J", location = MatchAfterImmediately())
    )
)

internal object ModToolHighlightBackgroundFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/mod/tools/screen/",
    returnType = "V",
    strings = listOf("mod_tool_item"),
    filters = listOf(
        methodCall(opcode = Opcode.INVOKE_INTERFACE, parameters = emptyList(), returnType = "Z"),
        opcode(Opcode.MOVE_RESULT, MatchAfterImmediately()),
        opcode(Opcode.IF_EQZ, MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IGET_OBJECT),
        methodCall(parameters = emptyList(), returnType = "J", location = MatchAfterImmediately()),
        opcode(Opcode.MOVE_RESULT_WIDE, MatchAfterImmediately())
    )
)

/**
 * The community drawer uses a legacy XML background outside the Compose palette.
 */
internal object CommunityDrawerInflateFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/screens/drawer/community/CommunityDrawerScreen;",
    parameters = listOf("Landroid/view/LayoutInflater;", "Landroid/view/ViewGroup;"),
    returnType = "Landroid/view/View;",
    filters = listOf(
        methodCall(definingClass = "Lcom/reddit/screen/BaseScreen;", returnType = "Landroid/view/View;"),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately())
    )
)

internal object ProfileAboutInflateFingerprint : Fingerprint(
    filters = listOf(
        resourceLiteral(ResourceType.LAYOUT, "profile_account"),
        methodCall("Landroid/view/LayoutInflater;->inflate(ILandroid/view/ViewGroup;Z)Landroid/view/View;"),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately())
    )
)

internal object SubredditAboutWidgetInflateFingerprint : Fingerprint(
    parameters = listOf("Landroid/view/ViewGroup;", "I"),
    returnType = "L",
    filters = listOf(
        resourceLiteral(ResourceType.LAYOUT, "widget_rule_v2"),
        resourceLiteral(ResourceType.LAYOUT, "widget_header_v2"),
        methodCall(
            parameters = listOf("Landroid/view/ViewGroup;", "I", "Landroid/view/ViewGroup;", "Z"),
            returnType = "Landroid/view/View;"
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately())
    )
)

internal object SubredditAboutDividerFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/screens/about/SubredditAboutScreen;",
    parameters = listOf("Landroid/view/LayoutInflater;", "Landroid/view/ViewGroup;"),
    returnType = "Landroid/view/View;",
    filters = listOf(
        resourceLiteral(ResourceType.ATTR, "rdt_horizontal_divider_listing_large_drawable"),
        methodCall(parameters = listOf("Landroid/content/Context;", "I"), returnType = "Landroid/graphics/drawable/Drawable;"),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately())
    )
)

internal object LegacyOptionSheetFrameFingerprint : Fingerprint(
    parameters = listOf("Landroid/view/View;"),
    returnType = "Landroid/view/View;",
    filters = listOf(
        resourceLiteral(ResourceType.LAYOUT, "bottomsheet_frame"),
        resourceLiteral(ResourceType.ID, "bottomsheet_frame"),
        methodCall("Landroid/view/View;->findViewById(I)Landroid/view/View;", location = MatchAfterImmediately()),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately())
    )
)

internal object NativeSheetBackgroundFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/ui/sheet/BottomSheetLayout;",
    name = "setSheetBackground",
    parameters = listOf("Landroid/graphics/drawable/Drawable;"),
    returnType = "V"
)

internal object NativeSheetIndicatorFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/ui/sheet/SheetIndicatorView;",
    name = "<init>",
    parameters = listOf("Landroid/content/Context;", "Landroid/util/AttributeSet;", "I"),
    filters = listOf(
        methodCall("Landroid/content/Context;->getColor(I)I"),
        opcode(Opcode.MOVE_RESULT, MatchAfterImmediately()),
        methodCall("Landroid/graphics/drawable/GradientDrawable;->setColor(I)V", location = MatchAfterImmediately())
    )
)
