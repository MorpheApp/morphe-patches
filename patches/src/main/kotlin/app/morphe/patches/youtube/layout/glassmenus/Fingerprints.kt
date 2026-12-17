/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.glassmenus

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.methodCall
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patches.youtube.misc.playservice.is_21_05_or_greater

/**
 * onCreateView of the sheet to save a video to a playlist, a dialog of its own.
 */
internal object AddToPlaylistCreateViewFingerprint : Fingerprint(
    returnType = "Landroid/view/View;",
    filters = listOf(
        resourceLiteral(ResourceType.LAYOUT, "playlist_add_to_fragment"),
    )
)

/**
 * Creates the view of the account switcher, the dialog of the account button at the top of the You tab.
 */
internal object AccountSwitcherCreateViewFingerprint : Fingerprint(
    returnType = "Landroid/view/View;",
    parameters = listOf("Landroid/content/Context;"),
    filters = listOf(
        resourceLiteral(
            ResourceType.LAYOUT,
            if (is_21_05_or_greater) "fusion_account_selector_layout_old" else "fusion_account_selector_layout"
        ),
        methodCall(
            smali = "Landroid/view/LayoutInflater;->inflate(ILandroid/view/ViewGroup;)Landroid/view/View;",
            location = MatchAfterWithin(2)
        ),
    )
)

/**
 * The touch feedback drawable of the app, which wraps the background of a Litho component, such as a row of a menu.
 * The first instruction match is the constructor of the superclass.
 */
internal object TouchFeedbackDrawableConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/libraries/youtube/rendering/ui/spec/motion/TouchFeedbackDrawable;",
    name = "<init>",
    parameters = listOf("Landroid/graphics/drawable/Drawable;"),
    filters = listOf(
        methodCall(definingClass = "Landroid/graphics/drawable/Drawable;", name = "<init>"),
        methodCall(
            smali = $$"Landroid/graphics/drawable/Drawable;->setCallback(Landroid/graphics/drawable/Drawable$Callback;)V",
            location = MatchAfterWithin(10)
        )
    )
)

/**
 * Shows the "Please wait" progress dialog before the download quality menu. Matches 2 methods: the download button of
 * a video and the download option of a menu.
 */
internal object DownloadProgressDialogFingerprint : Fingerprint(
    filters = listOf(
        resourceLiteral(ResourceType.STRING, "offline_stream_selection_waiting"),
        methodCall(smali = "Landroid/app/ProgressDialog;->show()V"),
    )
)

/**
 * Shows a menu of a command as a list popup anchored to the view that opened it, such as the dropdown of the
 * Shorts header, or the menus of the feed on the accounts of an A/B test. Matches 1 or 2 methods.
 */
internal object MenuListPopupWindowShowFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        methodCall(smali = "Landroid/widget/ListPopupWindow;->setDropDownGravity(I)V"),
        methodCall(
            smali = "Landroid/widget/ListPopupWindow;->setAnchorView(Landroid/view/View;)V",
            location = MatchAfterWithin(5)
        ),
        methodCall(
            smali = "Landroid/widget/ListPopupWindow;->show()V",
            location = MatchAfterWithin(5)
        ),
    )
)
