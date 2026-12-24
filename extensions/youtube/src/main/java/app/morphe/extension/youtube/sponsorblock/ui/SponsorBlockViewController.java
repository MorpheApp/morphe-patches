/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6374
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.sponsorblock.ui;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.graphics.Point;
import android.graphics.Rect;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.RelativeLayout;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.sponsorblock.SegmentPlaybackController;
import app.morphe.extension.shared.sponsorblock.objects.SponsorSegment;
import app.morphe.extension.youtube.patches.components.LayoutComponentsFilter;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.videoplayer.PlayerControlsVisibility;
import app.morphe.extension.youtube.videoplayer.PlayerControlsVisibility.ButtonVisibility;

@SuppressWarnings("unused")
public class SponsorBlockViewController {
    public static final int ROUNDED_LAYOUT_MARGIN = 12;

    private static final int TIMESTAMP_ID = ResourceUtils.getIdentifier(ResourceType.ID, "timestamps_container");

    private static final ViewTreeObserver.OnGlobalLayoutListener layoutListener =
            SponsorBlockViewController::placeAboveBottomRow;

    private static WeakReference<ViewGroup> youtubeOverlaysLayoutRef = new WeakReference<>(null);
    private static WeakReference<RelativeLayout> inlineSponsorOverlayRef = new WeakReference<>(null);
    private static WeakReference<NewSegmentLayout> newSegmentLayoutRef = new WeakReference<>(null);
    private static WeakReference<SkipSponsorButton> skipHighlightButtonRef = new WeakReference<>(null);
    private static WeakReference<SkipSponsorButton> skipSponsorButtonRef = new WeakReference<>(null);
    private static WeakReference<View> seekbarRef = new WeakReference<>(null);
    private static WeakReference<View> bottomRowRef = new WeakReference<>(null);
    /**
     * Padding of the overlay by its size, as the player controls are only measured while they are shown.
     */
    private static final Map<Point, Point> paddingBySize = new HashMap<>();
    static {
        // The buttons can be shown in fullscreen before the player controls are.
        String[] saved = Settings.SB_FULLSCREEN_PADDING.get().split(",");
        if (saved.length == 4) {
            paddingBySize.put(new Point(Integer.parseInt(saved[0]), Integer.parseInt(saved[1])),
                    new Point(Integer.parseInt(saved[2]), Integer.parseInt(saved[3])));
        }
    }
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
            viewGroup.getViewTreeObserver().removeOnGlobalLayoutListener(layoutListener);
            viewGroup.getViewTreeObserver().addOnGlobalLayoutListener(layoutListener);

            SkipSponsorButton skipHighlightButton = Objects.requireNonNull(layout.findViewById(
                    ResourceUtils.getIdentifier(ResourceType.ID, "morphe_sb_skip_highlight_button")));
            skipHighlightButton.setContentDescription(str("morphe_sb_skip_button_compact_highlight"));
            skipHighlightButtonRef = new WeakReference<>(skipHighlightButton);

            SkipSponsorButton skipSponsorButton = Objects.requireNonNull(layout.findViewById(
                    ResourceUtils.getIdentifier(ResourceType.ID, "morphe_sb_skip_sponsor_button")));
            skipSponsorButton.setContentDescription(str("morphe_sb_skip_button_compact"));
            skipSponsorButtonRef = new WeakReference<>(skipSponsorButton);

            for (SkipSponsorButton button : new SkipSponsorButton[]{skipHighlightButton, skipSponsorButton}) {
                ((RelativeLayout.LayoutParams) button.getLayoutParams()).bottomMargin = button.bottomMargin;
            }

            // Handles fading in/out with the player overlay.
            PlayerControlsVisibility.follow(
                    skipSponsorButton,
                    () -> {
                        if (newSegmentLayoutVisible) {
                            return ButtonVisibility.DISABLED;
                        }
                        if (SegmentPlaybackController.forceShowSkipButton()) {
                            return ButtonVisibility.FORCE_SHOW;
                        }
                        if (!canShowViewElements) {
                            return ButtonVisibility.DISABLED;
                        }
                        return SegmentPlaybackController.currentlyInsideSkippableSegment()
                                ? ButtonVisibility.ENABLED
                                : ButtonVisibility.DISABLED;
                    }
            );
            skipSponsorButton.setOnClickListener(view -> skipSponsorButton.skipButtonClicked());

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
        // Don't show highlight button if create new segment is visible.
        updateSkipButton(skipHighlightButtonRef.get(), segment, !newSegmentLayoutVisible);
    }

    /**
     * Same as {@link #setSkipSegment(SponsorSegment)} and it forcefully shows the skip button.
     */
    public static void showSkipSegmentButton(SponsorSegment segment) {
        skipSegment = Objects.requireNonNull(segment);
        updateSkipButton(skipSponsorButtonRef.get(), segment, !newSegmentLayoutVisible);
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

    public static boolean isNewSegmentLayoutVisible() {
        return newSegmentLayoutVisible;
    }

    public static void showNewSegmentLayout() {
        NewSegmentLayout layout = newSegmentLayoutRef.get();
        if (layout == null) { // should never happen
            Logger.printException(() -> "showNewSegmentLayout failure");
            return;
        }
        newSegmentLayoutVisible = true;
        // The panel is in the place of the skip buttons.
        setViewVisibility(skipHighlightButtonRef.get(), false);
        setViewVisibility(skipSponsorButtonRef.get(), false);
        updateNewSegmentLayout();
        if (canShowViewElements) {
            layout.showWithAnimation();
        }
    }

    public static void hideNewSegmentLayout() {
        final boolean wasVisible = newSegmentLayoutVisible;
        newSegmentLayoutVisible = false;
        NewSegmentLayout layout = newSegmentLayoutRef.get();
        if (layout != null && layout.getVisibility() == View.VISIBLE) {
            layout.hideWithAnimation();
        }
        if (wasVisible) {
            setViewVisibility(skipHighlightButtonRef.get(), skipHighlight != null);
            redrawSeekbar();
        }
    }

    /**
     * Shows the marked times of the new segment in the panel and the seekbar.
     */
    public static void updateNewSegmentLayout() {
        NewSegmentLayout layout = newSegmentLayoutRef.get();
        if (layout != null) {
            layout.updateTimes();
        }
        redrawSeekbar();
    }

    /**
     * Injection point.
     */
    public static void setSeekbar(View seekbar) {
        if (seekbarRef.get() != seekbar) {
            seekbarRef = new WeakReference<>(seekbar);
        }
    }

    /**
     * The seekbar does not redraw on its own while the video is paused.
     */
    private static void redrawSeekbar() {
        View seekbar = seekbarRef.get();
        if (seekbar != null) {
            seekbar.invalidate();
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
            canShowViewElements = playerType == PlayerType.WATCH_WHILE_FULLSCREEN
                    || playerType == PlayerType.WATCH_WHILE_MAXIMIZED;
            placeAboveBottomRow();

            NewSegmentLayout newSegmentLayout = newSegmentLayoutRef.get();
            setViewVisibility(newSegmentLayout, newSegmentLayoutVisible);

            SkipSponsorButton skipHighlightButton = skipHighlightButtonRef.get();
            setViewVisibility(skipHighlightButton, skipHighlight != null && !newSegmentLayoutVisible);

            SkipSponsorButton skipSponsorButton = skipSponsorButtonRef.get();
            setViewVisibility(skipSponsorButton, skipSegment != null && !newSegmentLayoutVisible
                    && SegmentPlaybackController.currentlyInsideSkippableSegment());
        } catch (Exception ex) {
            Logger.printException(() -> "playerTypeChanged failure", ex);
        }
    }

    /**
     * The app raises the bottom row of the player in fullscreen, by a distance that depends on the screen,
     * and insets it from the sides. The buttons and the panel are raised by the same distance to stay above
     * the row, and start where the timestamp starts.
     */
    private static void placeAboveBottomRow() {
        RelativeLayout layout = inlineSponsorOverlayRef.get();
        if (layout == null || !layout.isAttachedToWindow() || !canShowViewElements) {
            return;
        }
        View row = findBottomRow(layout);
        Point size = new Point(layout.getWidth(), layout.getHeight());
        Point padding = paddingBySize.get(size);
        // The hidden player controls keep the bounds of their last layout, which can be of
        // another player height, as the player of a 4:3 video is taller.
        if (row != null && row.isShown()) {
            Rect layoutBounds = getBoundsInWindow(layout);
            Rect rowBounds = getBoundsInWindow(row);
            final int bottom = Math.max(0, layoutBounds.bottom - rowBounds.bottom);

            // Without the timestamp, the row starts in its place. The app makes the timestamp invisible before
            // the row while the player controls hide, and then the row still starts after the timestamp.
            View timestamp = TIMESTAMP_ID == 0 ? null : ((View) row.getParent()).findViewById(TIMESTAMP_ID);
            Rect startBounds = timestamp != null && timestamp.getVisibility() != View.GONE && timestamp.getWidth() > 0
                    ? getBoundsInWindow(timestamp)
                    : rowBounds;
            // The timestamp is at the right in right to left languages.
            final int inset = Math.min(startBounds.left - layoutBounds.left, layoutBounds.right - startBounds.right);
            final int side = Math.max(0, inset - (Settings.SB_SQUARE_LAYOUT.get() ? 0 : ROUNDED_LAYOUT_MARGIN));
            padding = new Point(side, bottom);
            if (!padding.equals(paddingBySize.put(size, padding))
                    && PlayerType.getCurrent() == PlayerType.WATCH_WHILE_FULLSCREEN) {
                Settings.SB_FULLSCREEN_PADDING.save(size.x + "," + size.y + "," + padding.x + "," + padding.y);
            }
        }
        if (padding != null && (layout.getPaddingLeft() != padding.x || layout.getPaddingBottom() != padding.y)) {
            layout.setPadding(padding.x, 0, padding.x, padding.y);
        }
    }

    @Nullable
    private static View findBottomRow(View layout) {
        View row = bottomRowRef.get();
        if (row == null || !row.isAttachedToWindow()) {
            row = null;
            // The closest one, as the app can have more than one player layout.
            for (ViewParent parent = layout.getParent(); row == null && parent instanceof View view;
                 parent = parent.getParent()) {
                row = view.findViewById(LayoutComponentsFilter.CONTAINER_ID);
            }
            bottomRowRef = new WeakReference<>(row);
        }
        return row;
    }

    /**
     * Without translations, as the app moves the player controls while it shows and hides them.
     */
    private static Rect getBoundsInWindow(View view) {
        Rect bounds = new Rect(0, 0, view.getWidth(), view.getHeight());
        ((ViewGroup) view.getRootView()).offsetDescendantRectToMyCoords(view, bounds);
        return bounds;
    }
}
