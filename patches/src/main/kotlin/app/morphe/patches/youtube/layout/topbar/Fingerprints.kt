/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7239
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.topbar

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.anyInstruction
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

/**
 * Lays out the Home feed below a translucent top bar.
 */
internal const val TRANSLUCENT_TOP_BAR_FLAG = 45849976L

/**
 * Leaves out the background of the translucent top bar, and draws the blurred page behind it.
 * Also makes the top bar of a channel page transparent.
 */
internal const val FROSTED_TOP_BAR_FLAG = 45850330L

/**
 * Gives the header of the top bar a background only while a page opens or closes.
 * Without it, the header keeps the background of the theme, which covers the blur.
 */
internal const val PAGE_TRANSITION_TOP_BAR_BACKGROUND_FLAG = 45826171L

/**
 * Replaces the blur with a nearly opaque color.
 */
internal const val SOLID_TOP_BAR_FLAG = 45851852L

/**
 * Other ways to draw the frosted top bar, which the glass of the extension replaces: a solid color, a top bar that
 * fades out while it is scrolled away, and a blur that is drawn on another thread.
 */
internal val TOP_BAR_STYLE_FLAGS = listOf(SOLID_TOP_BAR_FLAG, 45848109L, 45851776L, 45890676L, 45921666L)

internal val TOP_BAR_FEATURE_FLAGS = listOf(
    TRANSLUCENT_TOP_BAR_FLAG,
    FROSTED_TOP_BAR_FLAG,
    PAGE_TRANSITION_TOP_BAR_BACKGROUND_FLAG
) + TOP_BAR_STYLE_FLAGS

internal object TopBarFeatureFlagsFingerprint : Fingerprint(
    filters = listOf(
        anyInstruction(*TOP_BAR_FEATURE_FLAGS.map { literal(it) }.toTypedArray())
    )
)

/**
 * If the top bar of a browse page is frosted, which is only the case for the Home feed.
 */
internal object BrowsePageFrostedTopBarFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        literal(FROSTED_TOP_BAR_FLAG)
    )
)

/**
 * If the top bar of a browse page is translucent. Checks the same as [BrowsePageFrostedTopBarFingerprint]
 * with another flag.
 */
internal object BrowsePageTranslucentTopBarFingerprint : Fingerprint(
    classFingerprint = BrowsePageFrostedTopBarFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        literal(TRANSLUCENT_TOP_BAR_FLAG)
    )
)

/**
 * If the blur of the frosted top bar can be used, which the app turns off together with
 * the window blur of Android, such as while the battery saver is on.
 */
internal object TopBarBlurSupportedFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "Z",
    parameters = listOf("Landroid/content/Context;"),
    filters = listOf(
        methodCall(parameters = listOf("Landroid/view/WindowManager;"), returnType = "Z")
    )
)

/**
 * Applies the top bar of the shown page. The flag is read each time the background of the top bar changes,
 * before the frosted backdrop is shown or removed.
 */
internal object TopBarUpdateFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        literal(TRANSLUCENT_TOP_BAR_FLAG),
        resourceLiteral(ResourceType.ID, "frosted_top_bar_backdrop_stub")
    )
)

/**
 * Shows the frosted backdrop behind the top bar.
 */
internal object FrostedTopBarShowFingerprint : Fingerprint(
    classFingerprint = TopBarUpdateFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        resourceLiteral(ResourceType.ID, "frosted_top_bar_backdrop")
    )
)

/**
 * Constructor of the frosted backdrop. The first view is the one it is drawn in, and the second is the one behind it.
 */
internal object FrostedTopBarBackdropFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    returnType = "V",
    parameters = listOf(
        "L",
        "L",
        "Landroid/view/View;",
        "Landroid/view/View;",
        "Lcom/google/android/material/appbar/AppBarLayout;",
        "I",
        "I",
        "L"
    ),
    filters = listOf(
        literal(SOLID_TOP_BAR_FLAG)
    )
)

/**
 * Gives the view of the frosted backdrop its height, which ends where the top bar ends, and its background.
 */
internal object FrostedTopBarBoundsFingerprint : Fingerprint(
    classFingerprint = FrostedTopBarBackdropFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(smali = "Lcom/google/android/material/appbar/AppBarLayout;->getBottom()I"),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        methodCall(smali = "Ljava/lang/Math;->max(II)I", location = MatchAfterWithin(5)),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately())
    )
)

/**
 * Sets and removes the drawable of the frosted backdrop. 2 methods.
 */
internal object FrostedTopBarBackgroundFingerprint : Fingerprint(
    classFingerprint = FrostedTopBarBackdropFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(smali = "Landroid/view/View;->setBackground(Landroid/graphics/drawable/Drawable;)V")
    )
)
