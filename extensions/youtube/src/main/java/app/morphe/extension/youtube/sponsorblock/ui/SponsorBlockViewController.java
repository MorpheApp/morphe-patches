/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.sponsorblock.ui;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.RelativeLayout;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Objects;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.sponsorblock.SegmentPlaybackController;
import app.morphe.extension.shared.sponsorblock.objects.SponsorSegment;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.videoplayer.LegacyPlayerControlButton;
import app.morphe.extension.youtube.videoplayer.LegacyPlayerControlButton.ButtonVisibility;

@SuppressWarnings("unused")
public class SponsorBlockViewController {
    public static final int ROUNDED_LAYOUT_MARGIN = 12;

    private static WeakReference<ViewGroup> youtubeOverlaysLayoutRef = new WeakReference<>(null);
    private static WeakReference<RelativeLayout> inlineSponsorOverlayRef = new WeakReference<>(null);
    private static WeakReference<NewSegmentLayout> newSegmentLayoutRef = new WeakReference<>(null);
    private static WeakReference<SkipSponsorButton> skipHighlightButtonRef = new WeakReference<>(null);
    private static WeakReference<SkipSponsorButton> skipSponsorButtonRef = new WeakReference<>(null);
    private static boolean canShowViewElements;
    private static boolean newSegmentLayoutVisible;
    @Nullable
    private static SponsorSegment skipHighlight;
    @Nullable
    private static SponsorSegment skipSegment;

    static {
        PlayerType.getOnChange().addObserver(SponsorBlockViewController::playerTypeChanged);
    }

    public static Context getOverLaysViewGroupContext() {
        ViewGroup group = youtubeOverlaysLayoutRef.get();
        if (group == null) {
            return null;
        }
        return group.getContext();
    }

    /**
     * Injection point.
     */
    public static void initialize(ViewGroup viewGroup) {
        try {
            Logger.printDebug(() -> "initializing");

            // hide any old components, just in case they somehow are still hanging around
            hideAll();

            Context context = Utils.getContext();
            RelativeLayout layout = new RelativeLayout(context);
            layout.setLayoutParams(new RelativeLayout.LayoutParams(
                    RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT));
            LayoutInflater.from(context).inflate(ResourceUtils.getIdentifierOrThrow(
                    ResourceType.LAYOUT, "morphe_sb_inline_sponsor_overlay"), layout);
            inlineSponsorOverlayRef = new WeakReference<>(layout);

            viewGroup.addView(layout);
            viewGroup.setOnHierarchyChangeListener(new ViewGroup.OnHierarchyChangeListener() {
                @Override
                public void onChildViewAdded(View parent, View child) {
                    // Ensure SB buttons and controls are always on top, otherwise the end-screen cards can cover the skip button.
                    RelativeLayout layout = inlineSponsorOverlayRef.get();
                    if (layout != null) {
                        layout.bringToFront();
                    }
                }
                @Override
                public void onChildViewRemoved(View parent, View child) {
                }
            });
            youtubeOverlaysLayoutRef = new WeakReference<>(viewGroup);

            SkipSponsorButton skipHighlightButton = Objects.requireNonNull(layout.findViewById(
                    ResourceUtils.getIdentifier(ResourceType.ID, "morphe_sb_skip_highlight_button")));
            skipHighlightButton.setContentDescription(str("morphe_sb_skip_button_compact_highlight"));
            skipHighlightButtonRef = new WeakReference<>(skipHighlightButton);

            SkipSponsorButton skipSponsorButton = Objects.requireNonNull(layout.findViewById(
                    ResourceUtils.getIdentifier(ResourceType.ID, "morphe_sb_skip_sponsor_button")));
            skipSponsorButton.setContentDescription(str("morphe_sb_skip_button_compact"));
            skipSponsorButtonRef = new WeakReference<>(skipSponsorButton);

            // Handles fading in/out with the player overlay.
            new LegacyPlayerControlButton(
                    layout,
                    "morphe_sb_skip_sponsor_button",
                    null,
                    null,
                    () -> {
                        if (SegmentPlaybackController.forceShowSkipButton()) {
                            return ButtonVisibility.FORCE_SHOW;
                        }
                        if (!canShowViewElements) {
                            return ButtonVisibility.DISABLED;
                        }
                        return SegmentPlaybackController.currentlyInsideSkippableSegment()
                                ? ButtonVisibility.ENABLED
                                : ButtonVisibility.DISABLED;
                    },
                    view -> {
                        SkipSponsorButton button = skipSponsorButtonRef.get();
                        if (button != null) {
                            button.skipButtonClicked();
                        }
                    },
                    null
            );

            NewSegmentLayout newSegmentLayout = Objects.requireNonNull(layout.findViewById(
                    ResourceUtils.getIdentifier(ResourceType.ID, "morphe_sb_new_segment_view")));
            newSegmentLayoutRef = new WeakReference<>(newSegmentLayout);


            newSegmentLayout.updateLayout();

            newSegmentLayoutVisible = false;
            skipHighlight = null;
            skipSegment = null;
        } catch (Exception ex) {
            Logger.printException(() -> "initialize failure", ex);
        }
    }

    public static void hideAll() {
        hideSkipHighlightButton();
        hideSkipSegmentButton();
        hideNewSegmentLayout();
    }

    public static void updateLayout() {
        SkipSponsorButton button = skipSponsorButtonRef.get();
        if (button != null) {
            button.updateLayout();
        }

        button = skipHighlightButtonRef.get();
        if (button != null) {
            button.updateLayout();
        }

        NewSegmentLayout newSegmentLayout = newSegmentLayoutRef.get();
        if (newSegmentLayout != null) {
            newSegmentLayout.updateLayout();
        }
    }

    public static void showSkipHighlightButton(SponsorSegment segment) {
        skipHighlight = Objects.requireNonNull(segment);
        NewSegmentLayout newSegmentLayout = newSegmentLayoutRef.get();
        // Don't show highlight button if create new segment is visible.
        final boolean buttonVisibility = newSegmentLayout == null || newSegmentLayout.getVisibility() != View.VISIBLE;
        updateSkipButton(skipHighlightButtonRef.get(), segment, buttonVisibility);
    }

    /**
     * Same as {@link #setSkipSegment(SponsorSegment)} and it forcefully shows the skip button.
     */
    public static void showSkipSegmentButton(SponsorSegment segment) {
        skipSegment = Objects.requireNonNull(segment);
        updateSkipButton(skipSponsorButtonRef.get(), segment, true);
    }

    /**
     * Sets the skip segment and updates the button, but does not forcefully show the skip button.
     */
    public static void setSkipSegment(SponsorSegment segment) {
        skipSegment = Objects.requireNonNull(segment);
        SkipSponsorButton button = skipSponsorButtonRef.get();
        if (button != null) {
            button.updateSkipButtonText(segment);
        }
    }

    public static void hideSkipHighlightButton() {
        skipHighlight = null;
        updateSkipButton(skipHighlightButtonRef.get(), null, false);
    }

    public static void hideSkipSegmentButton() {
        if (!Settings.SB_AUTO_HIDE_SKIP_BUTTON.get()
                || !SegmentPlaybackController.currentlyInsideSkippableSegment()) {
            // Must retain segment for auto hide while inside segment
            // because skip button is shown when player overlay is active.
            skipSegment = null;
        }
        updateSkipButton(skipSponsorButtonRef.get(), null, false);
    }

    private static void updateSkipButton(@Nullable SkipSponsorButton button,
                                         @Nullable SponsorSegment segment,
                                         boolean visible) {
        if (button == null) {
            return;
        }
        if (segment != null) {
            button.updateSkipButtonText(segment);
        }

        setViewVisibility(button, visible);
    }

    public static void toggleNewSegmentLayoutVisibility() {
        NewSegmentLayout newSegmentLayout = newSegmentLayoutRef.get();
        if (newSegmentLayout == null) { // should never happen
            Logger.printException(() -> "toggleNewSegmentLayoutVisibility failure");
            return;
        }
        newSegmentLayoutVisible = (newSegmentLayout.getVisibility() != View.VISIBLE);
        if (skipHighlight != null) {
            setViewVisibility(skipHighlightButtonRef.get(), !newSegmentLayoutVisible);
        }
        if (newSegmentLayoutVisible && canShowViewElements) {
            newSegmentLayout.showWithAnimation();
        } else {
            newSegmentLayout.hideWithAnimation();
        }
    }

    public static void hideNewSegmentLayout() {
        newSegmentLayoutVisible = false;
        NewSegmentLayout layout = newSegmentLayoutRef.get();
        if (layout != null && layout.getVisibility() == View.VISIBLE) {
            layout.hideWithAnimation();
        }
    }

    private static void setViewVisibility(@Nullable View view, boolean visible) {
        if (view == null) {
            return;
        }

        visible &= canShowViewElements;
        final int desiredVisibility = visible ? View.VISIBLE : View.GONE;
        if (view.getVisibility() != desiredVisibility) {
            view.setVisibility(desiredVisibility);
        }
    }

    private static void playerTypeChanged(PlayerType playerType) {
        try {
            final boolean isWatchFullScreen = playerType == PlayerType.WATCH_WHILE_FULLSCREEN;
            canShowViewElements = (isWatchFullScreen || playerType == PlayerType.WATCH_WHILE_MAXIMIZED);

            NewSegmentLayout newSegmentLayout = newSegmentLayoutRef.get();
            if (newSegmentLayout != null) {
                setLayoutMargins(newSegmentLayout, isWatchFullScreen,
                        newSegmentLayout.defaultBottomMargin, newSegmentLayout.ctaBottomMargin);
            }
            setViewVisibility(newSegmentLayout, newSegmentLayoutVisible);

            SkipSponsorButton skipHighlightButton = skipHighlightButtonRef.get();
            setSkipButtonMargins(skipHighlightButton, isWatchFullScreen);
            setViewVisibility(skipHighlightButton, skipHighlight != null);

            SkipSponsorButton skipSponsorButton = skipSponsorButtonRef.get();
            setSkipButtonMargins(skipSponsorButton, isWatchFullScreen);
            setViewVisibility(skipSponsorButton, skipSegment != null && SegmentPlaybackController.currentlyInsideSkippableSegment());
        } catch (Exception ex) {
            Logger.printException(() -> "playerTypeChanged failure", ex);
        }
    }

    private static void setSkipButtonMargins(@Nullable SkipSponsorButton button, boolean fullScreen) {
        if (button != null) {
            setLayoutMargins(button, fullScreen, button.defaultBottomMargin, button.ctaBottomMargin);
        }
    }
    private static void setLayoutMargins(View view, boolean fullScreen,
                                         int defaultBottomMargin, int ctaBottomMargin) {
        RelativeLayout.LayoutParams params = (RelativeLayout.LayoutParams) view.getLayoutParams();
        if (params == null) {
            Logger.printException(() -> "Unable to setLayoutMargins (params are null)");
            return;
        }
        params.bottomMargin = fullScreen ? ctaBottomMargin : defaultBottomMargin;
        view.setLayoutParams(params);
    }
}
