/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.layout.buttons.overlay

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.anyInstruction
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.util.containsLiteralInstruction
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

/**
 * Draws the heatmap shown above the seekbar while seeking.
 */
internal object HeatmapDrawFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/libraries/youtube/player/features/markers/HeatMarkerView;",
    name = "onDraw",
    returnType = "V",
    parameters = listOf("Landroid/graphics/Canvas;"),
    filters = listOf(
        methodCall(
            smali = "Landroid/graphics/Canvas;->drawPath(Landroid/graphics/Path;Landroid/graphics/Paint;)V"
        ),
        methodCall(
            smali = "Landroid/graphics/Canvas;->drawRect(FFFFLandroid/graphics/Paint;)V"
        )
    )
)

/**
 * Creates the view that shows the thumbnail over the video, while the video has no frame.
 */
internal object VideoCoverFingerprint : Fingerprint(
    returnType = "Landroid/view/View;",
    parameters = listOf("Landroid/content/Context;"),
    filters = listOf(
        methodCall(
            definingClass = "Lcom/google/android/apps/youtube/app/player/overlay/SizeAdjustableOverlayWrapperLayout;",
            name = "<init>"
        ),
        methodCall(smali = "Landroid/widget/ImageView;->setBackgroundColor(I)V"),
        fieldAccess(
            smali = $$"Landroid/widget/ImageView$ScaleType;->CENTER_CROP:Landroid/widget/ImageView$ScaleType;"
        ),
        methodCall(
            smali = $$"Landroid/widget/ImageView;->setScaleType(Landroid/widget/ImageView$ScaleType;)V"
        )
    )
)

/**
 * Creates the end screen, which shows the thumbnail of the next video over the ended video in the miniplayer.
 */
internal object MiniplayerEndScreenFingerprint : Fingerprint(
    returnType = "Landroid/view/View;",
    parameters = listOf("Landroid/content/Context;"),
    filters = listOf(
        resourceLiteral(ResourceType.ID, "mini_thumbnail"),
        methodCall(name = "findViewById", location = MatchAfterImmediately()),
        checkCast("Landroid/widget/ImageView;", location = MatchAfterWithin(3))
    )
)

/**
 * 21.42+
 */
internal object OverlayCastButtonVisibilityFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        checkCast("Landroidx/mediarouter/app/MediaRouteButton;"),
        methodCall(
            smali = "Landroid/view/View;->setVisibility(I)V",
            location = MatchAfterImmediately()
        ),
        checkCast("Lcom/google/android/libraries/youtube/mdx/mediaroute/entrypoint/MdxEntryPointButton;"),
        methodCall(
            smali = "Landroid/view/View;->setVisibility(I)V",
            location = MatchAfterImmediately()
        ),
        literal(11208L)
    )
)

/**
 * 21.35 - 21.41
 */
internal object OverlayCastButtonVisibilityLegacy2135Fingerprint : Fingerprint(
    classFingerprint = OverlayCastButtonVisibilityLegacyFingerprint,
    returnType = "V",
    parameters = listOf("Landroid/view/View;", "Z"),
    filters = listOf(
        methodCall(smali = "Landroid/view/View;->setVisibility(I)V"),
        methodCall(smali = "Landroid/view/View;->setEnabled(Z)V")
    )
)

/**
 * 21.34 and lower.
 */
internal object OverlayCastButtonVisibilityLegacyFingerprint : Fingerprint(
    isStatic = false,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        anyInstruction(
            methodCall(
                definingClass = "this",
                parameters = listOf("Landroid/view/View;", "Z")
            ),
            methodCall(name = "setVisibility")
        ),
        literal(11208L)
    )
)

internal object CastButtonPlayerFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45690091)
    )
)

/**
 * The method that chooses the toolbar Cast button or the Companion button also reads the flag,
 * together with the flag of the Companion button. The toolbar buttons have their own settings
 * (Navigation bar patch), so that method is not matched.
 */
internal object CastButtonActionFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45690090)
    ),
    custom = { method, _ ->
        !method.containsLiteralInstruction(45826964L)
    }
)

internal object InflateControlsGroupLayoutStubFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    parameters = listOf(),
    returnType = "V",
    filters = listOf(
        resourceLiteral(ResourceType.ID, "youtube_controls_button_group_layout_stub"),
        methodCall(name = "inflate")
    )
)

internal object FullscreenButtonFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    parameters = listOf("Landroid/view/View;"),
    returnType = "V",
    filters = listOf(
        resourceLiteral(ResourceType.ID, "fullscreen_button"),
        opcode(Opcode.CHECK_CAST, MatchAfterWithin(10))
    )
)

internal object TitleAnchorFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        resourceLiteral(ResourceType.ID, "player_collapse_button"),
        opcode(Opcode.CHECK_CAST),

        resourceLiteral(ResourceType.ID, "title_anchor"),
        opcode(Opcode.MOVE_RESULT_OBJECT)
    )
)

internal object SubtitleButtonControllerFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Lcom/google/android/libraries/youtube/common/ui/TouchImageView;"
        ),
        resourceLiteral(ResourceType.STRING, "accessibility_captions_unavailable"),
        resourceLiteral(ResourceType.STRING, "accessibility_captions_button_name"),
    )
)
