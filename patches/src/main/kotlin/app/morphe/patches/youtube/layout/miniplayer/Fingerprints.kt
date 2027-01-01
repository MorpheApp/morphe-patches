/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

@file:Suppress("SpellCheckingInspection")

package app.morphe.patches.youtube.layout.miniplayer

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.OpcodesFilter
import app.morphe.patcher.anyInstruction
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import app.morphe.patches.youtube.video.information.PlaybackStartDescriptorToStringFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

internal const val MINIPLAYER_MODERN_FEATURE_KEY = 45622882L
internal const val MINIPLAYER_DOUBLE_TAP_FEATURE_KEY = 45628823L
internal const val MINIPLAYER_INITIAL_SIZE_FEATURE_KEY = 45640023L
internal const val MINIPLAYER_DISABLED_FEATURE_KEY = 45657015L
internal const val MINIPLAYER_DISABLED_SEARCH_FEATURE_KEY = 45649493L
internal const val MINIPLAYER_DRAG_DROP_FEATURE_KEY = 45628752L
internal const val MINIPLAYER_ANIMATED_EXPAND_FEATURE_KEY = 45644360L
internal const val MINIPLAYER_HORIZONTAL_DRAG_FEATURE_KEY = 45658112L
internal const val MINIPLAYER_ROUNDED_CORNERS_FEATURE_KEY = 45652224L
// In later targets this feature flag does nothing and is dead code.
internal const val MINIPLAYER_MODERN_FEATURE_LEGACY_KEY = 45630429L

// 2026.16+ matches to a feature flag method.
// Earlier targets match to the miniplayer constructor.
internal object MiniplayerModernFeatureFingerprint : Fingerprint(
    filters = listOf(
        literal(MINIPLAYER_MODERN_FEATURE_KEY)
    )
)

internal object MiniplayerModernConstructorFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    filters = listOf(
        literal(MINIPLAYER_INITIAL_SIZE_FEATURE_KEY)
    )
)

private val miniplayerRoundedCornersFilters = listOf(
    methodCall(
        opcode = Opcode.INVOKE_VIRTUAL,
        smali = "Landroid/view/View;->setClipToOutline(Z)V"
    ),
    methodCall(
        opcode = Opcode.INVOKE_VIRTUAL,
        smali = "Landroid/view/View;->setOutlineProvider(Landroid/view/ViewOutlineProvider;)V"
    )
)

/**
 * 21.45+
 */
internal object MiniplayerRoundedCornersFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/view/View;", "Z", "Z"),
    filters = miniplayerRoundedCornersFilters
)

/**
 * 21.44.
 */
internal object MiniplayerRoundedCorners2144Fingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/view/View;", "Z"),
    filters = miniplayerRoundedCornersFilters
)

/**
 * 21.30 - 21.43.
 */
internal object MiniplayerRoundedCornersLegacyFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/view/View;", "L"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            smali = "Landroid/view/View;->setClipToOutline(Z)V"
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            smali = "Landroid/view/View;->setOutlineProvider(Landroid/view/ViewOutlineProvider;)V"
        )
    )
)

internal object MiniplayerDragAndDropFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf("Landroid/view/View;", "Landroid/view/MotionEvent;"),
    filters = listOf(
        opcode(opcode = Opcode.SUB_FLOAT_2ADDR),
        opcode(opcode = Opcode.APUT, location = MatchAfterImmediately()),
        opcode(opcode = Opcode.AGET, location = MatchAfterImmediately()),
        opcode(opcode = Opcode.AGET, location = MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            smali = "Landroid/view/MotionEvent;->getActionMasked()I",
            location = MatchAfterImmediately()
        ),
        opcode(opcode = Opcode.MOVE_RESULT, location = MatchAfterImmediately())
    )
)

/**
 * 21.38+ also read the animated expand feature flag here, 21.30 to 21.35 do not.
 */
internal object MiniplayerAnimatedExpandFingerprint : Fingerprint(
    definingClass = { miniplayerControllerType() },
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("I"),
    filters = listOf(
        opcode(opcode = Opcode.IF_NE),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "L",
            location = MatchAfterImmediately()
        ),
        opcode(opcode = Opcode.MOVE, location = MatchAfterWithin(7)),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "L",
            location = MatchAfterWithin(7)
        )
    )
)

internal object MiniplayerHorizontalDragPlaybackFingerprint : Fingerprint (
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            smali = $$"Landroid/animation/ValueAnimator;->addUpdateListener(Landroid/animation/ValueAnimator$AnimatorUpdateListener;)V",
        ),
        opcode(
            opcode = Opcode.NEW_INSTANCE,
            location = MatchAfterWithin(4)
        ),
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            name = "<init>",
            location = MatchAfterWithin(4)
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            smali = $$"Landroid/animation/ValueAnimator;->addListener(Landroid/animation/Animator$AnimatorListener;)V",
            location = MatchAfterWithin(4)
        ),
        opcode(
            opcode = Opcode.IGET_OBJECT,
            location = MatchAfterWithin(4)
        ),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            returnType = "Ljava/lang/Object;",
            location = MatchAfterWithin(4)
        )
    )
)

/**
 * Rect of the miniplayer when it is dragged. The second instruction match is the
 * field of the previous rect, which is in the class of the miniplayer drag.
 * 21.47+ inlines this into a method of another class.
 */
internal object MiniplayerRectDragFieldsNameFingerprint : Fingerprint (
    filters = listOf(
        opcode(opcode = Opcode.IF_GEZ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Landroid/graphics/Rect;",
            location = MatchAfterImmediately()
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            smali = "Landroid/graphics/Rect;->width()I",
            location = MatchAfterImmediately()
        ),
        opcode(
            opcode = Opcode.MOVE_RESULT,
            location = MatchAfterImmediately()
        ),
        opcode(
            opcode = Opcode.NEG_INT,
            location = MatchAfterImmediately()
        ),
        opcode(
            opcode = Opcode.GOTO,
            location = MatchAfterImmediately()
        ),
        fieldAccess(
            opcode = Opcode.IGET,
            type = "I",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Class that positions the floating miniplayer.
 */
internal fun miniplayerControllerType() =
    MiniplayerRectDragFieldsNameFingerprint.instructionMatches[1].fieldReference.definingClass

internal object MiniplayerHorizontalRepositionFingerprint : Fingerprint(
    definingClass = { miniplayerControllerType() },
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/graphics/Rect;"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET,
            definingClass = "Landroid/graphics/Rect;",
            name = "left"
        )
    )
)

/**
 * 21.44+ has a second class that positions the floating miniplayer, used instead of
 * [miniplayerControllerType] if the account has the feature flags for it.
 * This method is called with every new position:
 * `bounds.set(rect); ... videoRect.set(...); notifyListeners();`
 */
internal object MiniplayerSecondControllerBoundsFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/graphics/Rect;"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Landroid/graphics/Rect;"
        ),
        methodCall(
            smali = "Landroid/graphics/Rect;->set(Landroid/graphics/Rect;)V",
            location = MatchAfterImmediately()
        ),
        // Rect the video is scaled into, then the aspect ratio of the video.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Landroid/graphics/Rect;"
        ),
        fieldAccess(
            opcode = Opcode.IGET,
            type = "F",
            location = MatchAfterImmediately()
        ),
        literal(2.25f),
        literal(0.005f),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf(),
            returnType = "V"
        ),
        opcode(
            opcode = Opcode.RETURN_VOID,
            location = MatchAfterImmediately()
        )
    )
)

internal object MiniplayerOffscreenRectValidatorFingerprint : Fingerprint (
    // Private in 21.44+.
    parameters = listOf("I", "I", "I"),
    filters = listOf(
        opcode(opcode = Opcode.IGET_OBJECT),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Landroid/graphics/Rect;",
            location = MatchAfterImmediately()
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            smali = "Landroid/graphics/Rect;->centerX()I",
            location = MatchAfterImmediately()
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            smali = "Landroid/graphics/Rect;->centerY()I",
            location = MatchAfterWithin(3)
        ),
        newInstance(type = "Landroid/graphics/Point;", location = MatchAfterWithin(3))
    )
)

internal object MiniplayerOffscreenHandlerFingerprint : Fingerprint(
    definingClass = { miniplayerControllerType() },
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("I", "I", "I", "I"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Landroid/graphics/Rect;"),
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, smali = "Landroid/graphics/Rect;->set(IIII)V")
    )
)

/**
 * Moves the miniplayer to a corner, such as after it is dropped:
 * `w(corner) { rect.set(cornerRect(corner)); animator.start(); }`
 *
 * 21.45 and lower.
 */
internal object MiniplayerSnapToCornerLegacyFingerprint : Fingerprint(
    definingClass = { miniplayerControllerType() },
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        methodCall(
            definingClass = "this",
            parameters = listOf("L"),
            returnType = "Landroid/graphics/Rect;"
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        methodCall(
            smali = "Landroid/graphics/Rect;->set(Landroid/graphics/Rect;)V",
            location = MatchAfterWithin(5)
        ),
        methodCall(
            smali = "Landroid/animation/ValueAnimator;->start()V",
            location = MatchAfterWithin(10)
        )
    )
)

/**
 * Moves the miniplayer to a corner, such as after it is dropped:
 * `w(corner) { animateTo(cornerRect(corner), false, true); }`
 *
 * 21.46+.
 */
internal object MiniplayerSnapToCornerFingerprint : Fingerprint(
    definingClass = { miniplayerControllerType() },
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        methodCall(
            definingClass = "this",
            parameters = listOf("L"),
            returnType = "Landroid/graphics/Rect;"
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        methodCall(
            definingClass = "this",
            parameters = listOf("Landroid/graphics/Rect;", "Z", "Z"),
            returnType = "V",
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * Moves the miniplayer with the animation:
 * `destination.set(rect); if (animator.isRunning()) animator.cancel(); animator.start();`
 */
internal object MiniplayerAnimateToFingerprint : Fingerprint(
    definingClass = { miniplayerControllerType() },
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Landroid/graphics/Rect;"
        ),
        methodCall(
            smali = "Landroid/graphics/Rect;->set(Landroid/graphics/Rect;)V",
            location = MatchAfterWithin(3)
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Landroid/animation/ValueAnimator;",
            location = MatchAfterWithin(5)
        ),
        methodCall(
            smali = "Landroid/animation/ValueAnimator;->isRunning()Z",
            location = MatchAfterImmediately()
        ),
        methodCall(smali = "Landroid/animation/ValueAnimator;->start()V")
    )
)

/**
 * Sets the size of the area the miniplayer is in, and moves the miniplayer to its corner.
 */
internal object MiniplayerLayoutFingerprint : Fingerprint(
    definingClass = { miniplayerControllerType() },
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("I", "I"),
    filters = listOf(
        methodCall(
            definingClass = "this",
            parameters = listOf(),
            returnType = "Landroid/graphics/Rect;"
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        methodCall(
            definingClass = "this",
            parameters = listOf("Landroid/graphics/Rect;"),
            returnType = "V",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Same method as [MiniplayerLayoutFingerprint]. The width of the miniplayer is calculated again
 * only if the miniplayer is too wide for the new size of the area.
 */
internal object MiniplayerLayoutWidthFingerprint : Fingerprint(
    definingClass = { miniplayerControllerType() },
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("I", "I"),
    filters = listOf(
        // Width of the miniplayer.
        fieldAccess(opcode = Opcode.IGET, definingClass = "this", type = "I"),
        // Maximum width.
        methodCall(
            definingClass = "this",
            parameters = listOf(),
            returnType = "I",
            location = MatchAfterImmediately()
        ),
        opcode(Opcode.IF_GT, location = MatchAfterWithin(2)),
        // Default width. 21.43 also has a virtual method for another width before it.
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            definingClass = "this",
            parameters = listOf(),
            returnType = "I",
            location = MatchAfterWithin(30)
        ),
        fieldAccess(
            opcode = Opcode.IPUT,
            definingClass = "this",
            type = "I",
            location = MatchAfterWithin(2)
        )
    )
)

/**
 * Moves the miniplayer to its corner again, such as after the navigation bar
 * hides or shows while scrolling.
 */
internal object MiniplayerBottomBarChangeFingerprint : Fingerprint(
    definingClass = { miniplayerControllerType() },
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = $$"Lj$/util/Optional;"
        ),
        checkCast("Landroid/graphics/Rect;")
    )
)

/**
 * Fling of the miniplayer, which chooses the corner to move to from the fling direction.
 * Some versions have it in onFling, and others in a method that onFling calls.
 * The last two parameters are the fling velocity.
 */
internal object MiniplayerFlingFingerprint : Fingerprint(
    filters = listOf(
        methodCall(smali = "Ljava/lang/Math;->atan2(DD)D"),
        literal(-135.0), // Fling angle of a corner.
        methodCall(smali = $$"Lj$/util/Optional;->empty()Lj$/util/Optional;")
    )
)

internal object NextGenWatchLayoutOnInterceptTouchEventFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/apps/youtube/app/watch/nextgenwatch/ui/NextGenWatchLayout;",
    name = "onInterceptTouchEvent",
    parameters = listOf("Landroid/view/MotionEvent;")
)

internal object NextGenWatchLayoutOnLayoutFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/apps/youtube/app/watch/nextgenwatch/ui/NextGenWatchLayout;",
    name = "onLayout",
    parameters = listOf("Z", "I", "I", "I", "I")
)

private const val RECYCLER_VIEW_CLASS_TYPE = "Landroid/support/v7/widget/RecyclerView;"

/**
 * Called on every layout of a list. If the list has a new size, the size is kept and the list
 * is detached and attached again when an orientation change is pending.
 */
internal object ListLayoutChangeFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(RECYCLER_VIEW_CLASS_TYPE),
    filters = listOf(
        methodCall(definingClass = RECYCLER_VIEW_CLASS_TYPE, name = "getWidth"),
        methodCall(definingClass = RECYCLER_VIEW_CLASS_TYPE, name = "getHeight", location = MatchAfterWithin(2)),
        // Forces the size to be applied again.
        fieldAccess(opcode = Opcode.IGET_BOOLEAN, type = "Z", location = MatchAfterWithin(2)),
        // Last width and height.
        fieldAccess(opcode = Opcode.IGET, type = "I", location = MatchAfterWithin(2)),
        fieldAccess(opcode = Opcode.IGET, type = "I", location = MatchAfterWithin(2)),
        // Same size, only attaches the list.
        methodCall(parameters = listOf(RECYCLER_VIEW_CLASS_TYPE), returnType = "V", location = MatchAfterWithin(3)),
        // New size, kept as the last width and height.
        fieldAccess(opcode = Opcode.IPUT, type = "I", location = MatchAfterWithin(3)),
        fieldAccess(opcode = Opcode.IPUT, type = "I", location = MatchAfterImmediately()),
        // An orientation change is pending, and the list is detached and attached again.
        fieldAccess(opcode = Opcode.IGET_BOOLEAN, type = "Z", location = MatchAfterImmediately())
    )
)

private object MiniplayerDimensionsCalculatorParentFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        resourceLiteral(ResourceType.DIMEN, "floaty_bar_button_top_margin")
    )
)

private object MiniplayerModernViewParentFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("player_overlay_modern_mini_player_controls")
    )
)

internal object MiniplayerModernCloseButtonFingerprint : Fingerprint(
    classFingerprint = MiniplayerModernViewParentFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf(),
    filters = listOf(
        resourceLiteral(ResourceType.ID, "modern_miniplayer_close"),
        checkCast("Landroid/widget/ImageView;")
    )
)

internal object MiniplayerModernExpandButtonFingerprint : Fingerprint(
    classFingerprint = MiniplayerModernViewParentFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf(),
    filters = listOf(
        resourceLiteral(ResourceType.ID, "modern_miniplayer_expand"),
        checkCast("Landroid/widget/ImageView;")
    )
)

internal object MiniplayerModernOverlayViewFingerprint : Fingerprint(
    classFingerprint = MiniplayerModernViewParentFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    parameters = listOf(),
    filters = listOf(
        resourceLiteral(ResourceType.ID, "scrim_overlay"),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterWithin(5))
    )
)

internal object MiniplayerModernActionButtonFingerprint : Fingerprint(
    classFingerprint = MiniplayerModernViewParentFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf(),
    filters = listOf(
        resourceLiteral(ResourceType.ID, "modern_miniplayer_overlay_action_button"),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterWithin(5))
    )
)

internal object MiniplayerModernOverlayInflationFingerprint : Fingerprint(
    classFingerprint = MiniplayerModernViewParentFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        resourceLiteral(ResourceType.LAYOUT, "modern_miniplayer_controls_overlay"),
        methodCall(
            definingClass = "Landroid/view/LayoutInflater;",
            name = "inflate",
            returnType = "Landroid/view/View;",
            location = MatchAfterWithin(6)
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately())
    )
)

internal object MiniplayerMinimumSizeFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    filters = listOf(
        resourceLiteral(ResourceType.DIMEN, "miniplayer_max_size"),
        anyInstruction( // Default miniplayer width constant.
            literal(192),
            literal(192.0f), // 21.03+
        ),
        anyInstruction( // Default miniplayer height constant.
            literal(128),
            literal(128.0f), // 21.03+
        )
    )
)

internal object MiniplayerOverrideFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    filters = listOf(
        string("appName"),
        methodCall(
            parameters = listOf("Landroid/content/Context;"),
            returnType = "Z",
            location = MatchAfterWithin(10)
        )
    )
)

internal object MiniplayerOverrideNoContextFingerprint : Fingerprint(
    classFingerprint = MiniplayerDimensionsCalculatorParentFingerprint,
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
    returnType = "Z",
    filters = listOf(
        opcode(Opcode.IGET_BOOLEAN) // Anchor to insert the instruction.
    )
)

/**
 * 20.36 and lower. Codes appears to be removed in 20.37+
 */
internal object MiniplayerResponseModelSizeCheckFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf("Ljava/lang/Object;", "Ljava/lang/Object;"),
    filters = OpcodesFilter.opcodesToFilters(
        Opcode.RETURN_OBJECT,
        Opcode.CHECK_CAST,
        Opcode.CHECK_CAST,
        Opcode.INVOKE_STATIC,
        Opcode.MOVE_RESULT,
        Opcode.IF_NEZ,
    )
)

internal object MiniplayerOnCloseHandlerFingerprint : Fingerprint(
    filters = listOf(
        literal(MINIPLAYER_DISABLED_FEATURE_KEY)
    )
)

/**
 * The search results page does not use [MINIPLAYER_DISABLED_FEATURE_KEY], and minimizes
 * the player when going back to the page unless this flag is on.
 */
internal object SearchMiniplayerOnCloseHandlerFingerprint : Fingerprint(
    filters = listOf(
        literal(MINIPLAYER_DISABLED_SEARCH_FEATURE_KEY)
    )
)

// 21.17+
internal object MiniplayerSetIconsFingerprint : Fingerprint(
    classFingerprint = Fingerprint(
        accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
        returnType = "Landroid/graphics/drawable/Drawable;",
        filters = listOf(
            resourceLiteral(ResourceType.DIMEN, "shadow_icon_offset_x"),
            resourceLiteral(ResourceType.DIMEN, "shadow_icon_offset_y")
        )
    ),
    returnType = "V",
    parameters = listOf("Landroid/graphics/drawable/Drawable;", "I"),
    filters = listOf(
        methodCall(smali = "Landroid/widget/ImageView;->setImageDrawable(Landroid/graphics/drawable/Drawable;)V")
    )
)

// 21.16 and lower
internal object MiniplayerSetIconsLegacyFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("I", "Ljava/lang/Runnable;"),
    filters = listOf(
        resourceLiteral(ResourceType.DRAWABLE, "yt_fill_pause_white_36"),
        resourceLiteral(ResourceType.DRAWABLE, "yt_fill_pause_black_36")
    )
)

/**
 * 21.43+
 *
 * Matches the resume (Continue watching) check of the show miniplayer command.
 */
internal object ShowMiniplayerCommandFingerprint: Fingerprint(
    classFingerprint = Fingerprint(
        filters = listOf(
            literal(164817L),
            literal(121253L)
        )
    ),
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L", "L", "Ljava/util/Map;"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            definingClass = "this",
            returnType = "Z"
        ),
        opcode(
            opcode = Opcode.MOVE_RESULT,
            location = MatchAfterImmediately()
        ),
        opcode(
            opcode = Opcode.IF_EQZ,
            location = MatchAfterImmediately()
        )
    )
)

/**
 * 21.42.
 *
 * Matches the resume (Continue watching) flag check of the show miniplayer command.
 */
internal object ShowMiniplayerCommandLegacy2142Fingerprint: Fingerprint(
    classFingerprint = Fingerprint(
        filters = listOf(
            literal(164817L),
            literal(121253L)
        )
    ),
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L", "L", "Ljava/util/Map;"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_BOOLEAN,
            type = "Z"
        ),
        opcode(
            opcode = Opcode.IF_EQZ,
            location = MatchAfterImmediately()
        )
    )
)

/**
 * 21.41 and lower.
 *
 * Matches the resume (Continue watching) flag check of the show miniplayer command.
 */
internal object ShowMiniplayerCommandLegacyFingerprint: Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L", "Ljava/util/Map;"),
    filters = listOf(
        opcode(Opcode.IF_NEZ),
        opcode(
            opcode = Opcode.IF_EQZ,
            location = MatchAfterImmediately()
        ),
        fieldAccess(
            opcode = Opcode.IGET_BOOLEAN,
            type = "Z",
            location = MatchAfterWithin(5)
        ),
        opcode(
            opcode = Opcode.IF_EQZ,
            location = MatchAfterImmediately()
        ),
        literal(164817L),
        literal(121253L)
    )
)

internal object MiniplayerControlsFingerprint : Fingerprint(
    name = "<init>",
    filters = listOf(
        resourceLiteral(ResourceType.ID, "controls_layout"),
        checkCast("Landroid/view/ViewGroup;", location = MatchAfterWithin(5))
    )
)

/**
 * Creates the class of the minimal miniplayer contents, unless the account has the feature flag that skips it:
 * `if (!flags.skip) { new Contents(container); }`
 *
 * 21.44+.
 */
internal object MiniplayerControlsCreationFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_BOOLEAN, type = "Z"),
        opcode(
            opcode = Opcode.IF_NEZ,
            location = MatchAfterImmediately()
        ),
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            definingClass = { MiniplayerControlsFingerprint.classDef.type },
            name = "<init>",
            location = MatchAfterWithin(100)
        )
    )
)

internal object MiniplayerControlsVisibilityFingerprint : Fingerprint(
    classFingerprint = MiniplayerControlsFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            smali = $$"Landroid/view/ViewGroup;->getLayoutParams()Landroid/view/ViewGroup$LayoutParams;"
        ),
        literal(8),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            smali = "Landroid/view/ViewGroup;->setVisibility(I)V",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Measures the minimal miniplayer container in the bounds of the bar, while YouTube shows it.
 */
internal object MiniplayerContainerMeasureFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/apps/youtube/app/watch/nextgenwatch/ui/NextGenWatchLayout;",
    name = "onMeasure",
    filters = listOf(
        // Whether the container is shown.
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, parameters = listOf(), returnType = "Z"),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            returnType = "Landroid/graphics/Rect;",
            location = MatchAfterImmediately()
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            returnType = "Landroid/graphics/Rect;",
            location = MatchAfterImmediately()
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        // The container.
        fieldAccess(opcode = Opcode.IGET_OBJECT, location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Landroid/view/View;", location = MatchAfterImmediately())
    )
)

/**
 * Sets which views of the watch layout are shown, on every measure. 21.39+ also hides the minimal
 * miniplayer container once it is faded out, earlier versions only fade it.
 */
internal object MiniplayerContainerVisibilityFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/apps/youtube/app/watch/nextgenwatch/ui/NextGenWatchLayout;",
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(reference = { MiniplayerContainerMeasureFingerprint.instructionMatches[7].fieldReference }),
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Landroid/view/View;", location = MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("Landroid/view/View;", "Z"),
            returnType = "V",
            location = MatchAfterWithin(10)
        )
    )
)

/**
 * Reports the height the snackbars and the other bottom messages take, for every frame they slide.
 * The first call passes it on, once every check has allowed it. YouTube moves its own miniplayer
 * up by it.
 */
internal object BottomUiContainerReportHeightFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/apps/youtube/app/common/ui/bottomui/BottomUiContainer;",
    returnType = "V",
    parameters = listOf("I"),
    filters = listOf(
        methodCall(parameters = listOf("L", "I"), returnType = "V")
    )
)

/**
 * End of the animation of a horizontal drag of the miniplayer.
 * It is in the class of the method that [MiniplayerHorizontalDragPlaybackFingerprint] calls.
 */
internal object MiniplayerHorizontalDragAnimationEndFingerprint : Fingerprint(
    definingClass = { MiniplayerHorizontalDragPlaybackFingerprint.instructionMatches[2].methodReference.definingClass },
    name = "onAnimationEnd",
    filters = listOf(
        // Updates the corner of the miniplayer from where it is now.
        methodCall(
            definingClass = { miniplayerControllerType() },
            parameters = listOf(),
            returnType = "V"
        )
    )
)

/**
 * Sets if the miniplayer is off screen, and pauses the playback while it is:
 * `if (isOffscreen() != offscreen) { subject.onNext(offscreen); ... updatePlayback(); }`
 *
 * 21.42+.
 */
internal object MiniplayerOffscreenPlaybackFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Z"),
    filters = listOf(
        methodCall(definingClass = "this", parameters = listOf(), returnType = "Z"),
        opcode(opcode = Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        opcode(opcode = Opcode.IF_EQ, location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", location = MatchAfterImmediately()),
        methodCall(
            smali = "Ljava/lang/Boolean;->valueOf(Z)Ljava/lang/Boolean;",
            location = MatchAfterImmediately()
        ),
        methodCall(
            parameters = listOf("Ljava/lang/Object;"),
            returnType = "V",
            location = MatchAfterWithin(3)
        ),
        fieldAccess(opcode = Opcode.IPUT_BOOLEAN, definingClass = "this"),
        methodCall(
            definingClass = "this",
            parameters = listOf(),
            returnType = "V",
            location = MatchAfterImmediately()
        )
    )
)

/** Presence bit of the start paused field of the playback start descriptor proto. */
private const val START_PAUSED_PRESENCE_BIT = 0x4000L

/** Presence bit of the start position field of the playback start descriptor proto. */
private const val START_POSITION_PRESENCE_BIT = 0x200L

/** Starts the video paused. Used by the native startup miniplayer of YouTube Premium. */
internal object PlaybackStartDescriptorStartPausedFingerprint : Fingerprint(
    classFingerprint = PlaybackStartDescriptorToStringFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        literal(START_PAUSED_PRESENCE_BIT),
        fieldAccess(opcode = Opcode.IPUT_BOOLEAN, type = "Z")
    )
)

/** Sets the start position in milliseconds. */
internal object PlaybackStartDescriptorStartPositionFingerprint : Fingerprint(
    classFingerprint = PlaybackStartDescriptorToStringFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("J"),
    filters = listOf(
        literal(START_POSITION_PRESENCE_BIT),
        fieldAccess(opcode = Opcode.IPUT_WIDE, type = "J")
    )
)

/** Builds a playback start descriptor from a command, a local proto or a list of video IDs. */
internal object PlaybackStartDescriptorBuilderFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf(),
    filters = listOf(
        string("Only one of localProto, command, videoIdList can be set"),
        // Video ID list.
        fieldAccess(definingClass = "this", opcode = Opcode.IGET_OBJECT, type = "Ljava/util/List;"),
        methodCall(definingClass = "Ljava/util/List;", name = "get")
    )
)

/**
 * Brings the children of the watch layout to the front in the order YouTube draws them.
 */
internal object WatchLayoutChildrenOrderFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/apps/youtube/app/watch/nextgenwatch/ui/NextGenWatchLayout;",
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(opcode = Opcode.INVOKE_SUPER, name = "bringChildToFront"),
        methodCall(opcode = Opcode.INVOKE_SUPER, name = "bringChildToFront"),
        methodCall(opcode = Opcode.INVOKE_SUPER, name = "bringChildToFront")
    )
)
