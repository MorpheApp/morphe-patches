/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.shortsseekbar;

import android.content.res.Resources;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Moves the seekbar of the Shorts player up, from where the app places it (0%) to near the top of the screen (100%),
 * and changes its side margins.
 * <p>
 * The app sets the position of the seekbar again during layout, swipes and animations,
 * so the position is set again before every draw.
 */
@SuppressWarnings("unused")
public final class ShortsSeekbarPositionPatch {

    private static final int reelTimeBarId = ResourceUtils.getIdIdentifier("reel_time_bar");
    private static final int timeBarReferenceId = ResourceUtils.getIdIdentifier("time_bar_reference_view");
    private static final int overlayContainerId = ResourceUtils.getIdIdentifier("reel_player_overlay_container");
    private static final int pageContainerId = ResourceUtils.getIdIdentifier("reel_player_page_container");

    private static final int statusBarHeightId =
            Resources.getSystem().getIdentifier("status_bar_height", "dimen", "android");

    /**
     * Space kept below the status bar when the seekbar is at the top.
     */
    private static final int TOP_SPACE_DP = 44;
    /**
     * Used if the seekbar height is not known.
     */
    private static final int DEFAULT_BAR_HEIGHT_DP = 44;
    /**
     * Used if the space below the seekbar is not known.
     */
    private static final int DEFAULT_BOTTOM_GAP_DP = 18;
    private static final int DEFAULT_STATUS_BAR_HEIGHT_DP = 28;
    /**
     * A wrapper taller than this fraction of the screen fills the screen.
     */
    private static final float FULL_SCREEN_WRAPPER_FRACTION = 0.5f;
    /**
     * A seekbar taller than this fraction of the screen is not measured yet.
     */
    private static final float MAX_BAR_HEIGHT_FRACTION = 0.3f;
    /**
     * The bottom of the seekbar is expected in the bottom part of the screen, below this fraction.
     */
    private static final float MIN_BAR_BOTTOM_FRACTION = 0.45f;
    private static final int SHORTS_CONTAINER_SEARCH_DEPTH = 8;
    private static final int CLIPPING_ANCESTOR_DEPTH = 6;

    private static final Map<ViewGroup, Boolean> trackedWrappers = new WeakHashMap<>();
    private static final Map<View, int[]> originalMargins = new WeakHashMap<>();
    private static WeakReference<View> timeBarReferenceRef = new WeakReference<>(null);
    private static final int[] LOCATION = new int[2];

    private ShortsSeekbarPositionPatch() {
    }

    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * @return If the Shorts player fills the screen down to the bottom, with the navigation bar hidden.
     */
    public static boolean isFullScreenShorts() {
        return isPatchIncluded() && ShortsSeekbarSettings.fullScreenShorts
                && (Settings.HIDE_SHORTS_NAVIGATION_BAR.get() || Settings.HIDE_NAVIGATION_BAR.get());
    }

    /**
     * Injection point.
     * Called when an InlineTimeBarWrapper is laid out.
     */
    public static void onInlineTimeBarWrapperLayout(ViewGroup wrapper) {
        try {
            if (!ShortsSeekbarSettings.isSeekbarChanged() || trackedWrappers.containsKey(wrapper)) {
                return;
            }
            if (!isShortsWrapper(wrapper)) {
                return;
            }

            trackedWrappers.put(wrapper, Boolean.TRUE);
            wrapper.addOnAttachStateChangeListener(new WrapperEnforcer(wrapper));
            applyShortsPositioning(wrapper);
        } catch (Exception ex) {
            Logger.printException(() -> "onInlineTimeBarWrapperLayout failure", ex);
        }
    }

    public static void refreshShortsSeekbar() {
        for (ViewGroup wrapper : new ArrayList<>(trackedWrappers.keySet())) {
            wrapper.post(() -> applyShortsPositioning(wrapper));
        }
    }

    private static boolean isShortsWrapper(ViewGroup wrapper) {
        if (reelTimeBarId != 0 && wrapper.getId() == reelTimeBarId) {
            return true;
        }
        ViewParent parent = wrapper.getParent();
        for (int i = 0; i < SHORTS_CONTAINER_SEARCH_DEPTH && parent instanceof View parentView; i++) {
            final int id = parentView.getId();
            if ((overlayContainerId != 0 && id == overlayContainerId)
                    || (pageContainerId != 0 && id == pageContainerId)) {
                return true;
            }
            parent = parentView.getParent();
        }
        return false;
    }

    private static void applyShortsPositioning(ViewGroup wrapper) {
        try {
            if (!wrapper.isAttachedToWindow()) {
                return;
            }

            View root = wrapper.getRootView();
            Resources resources = wrapper.getResources();
            final float screenHeight = root.getHeight() > 0
                    ? root.getHeight()
                    : resources.getDisplayMetrics().heightPixels;
            final float topSafePx = getStatusBarHeight(resources) + Dim.dp(TOP_SPACE_DP);

            // The wrapper can fill the screen. Then the seekbar in it is moved, which also keeps the touches
            // of the seekbar working anywhere on the screen.
            View child = wrapper.getChildCount() > 0 ? wrapper.getChildAt(0) : null;
            final boolean wrapperIsFullScreen = wrapper.getHeight() > screenHeight * FULL_SCREEN_WRAPPER_FRACTION;
            View target = (wrapperIsFullScreen && child != null) ? child : wrapper;
            if (wrapperIsFullScreen && wrapper.getTranslationY() != 0f) {
                wrapper.setTranslationY(0f);
            }

            final int targetHeight = target.getHeight();
            final float barHeight = (targetHeight > 0 && targetHeight < screenHeight * MAX_BAR_HEIGHT_FRACTION)
                    ? targetHeight
                    : Dim.dp(DEFAULT_BAR_HEIGHT_DP);

            target.getLocationOnScreen(LOCATION);
            final float naturalBottomY = (LOCATION[1] - target.getTranslationY()) + targetHeight;
            final float naturalBottomGap;
            if (targetHeight > 0 && targetHeight < screenHeight * FULL_SCREEN_WRAPPER_FRACTION
                    && naturalBottomY > screenHeight * MIN_BAR_BOTTOM_FRACTION
                    && naturalBottomY <= screenHeight + barHeight) {
                naturalBottomGap = Math.max(0f, screenHeight - naturalBottomY);
            } else {
                naturalBottomGap = Dim.dp(DEFAULT_BOTTOM_GAP_DP);
            }

            final float maxLiftPx = Math.max(0f, screenHeight - naturalBottomGap - topSafePx - barHeight);
            final float targetTranslationY = -maxLiftPx
                    * ShortsSeekbarSettings.yOffsetPercent / ShortsSeekbarSettings.POSITION_MAX;
            if (Math.abs(target.getTranslationY() - targetTranslationY) > 0.5f) {
                target.setTranslationY(targetTranslationY);
            }
            // The other view is not moved, so the seekbar is never moved twice.
            if (target == wrapper && child != null && child.getTranslationY() != 0f) {
                child.setTranslationY(0f);
            }

            final int sideMarginDp = ShortsSeekbarSettings.sideMarginDp;
            // Also put back after the setting was turned off.
            if (sideMarginDp > 0 || !originalMargins.isEmpty()) {
                View reference = findTimeBarReference(root);
                if (reference != null && reference.getLayoutParams() instanceof ViewGroup.MarginLayoutParams params) {
                    int[] orig = originalMargins.get(reference);
                    if (orig == null) {
                        orig = new int[]{params.leftMargin, params.rightMargin};
                        originalMargins.put(reference, orig);
                    }
                    final int targetLeft = sideMarginDp > 0 ? Dim.dp(sideMarginDp) : orig[0];
                    final int targetRight = sideMarginDp > 0 ? Dim.dp(sideMarginDp) : orig[1];
                    if (params.leftMargin != targetLeft || params.rightMargin != targetRight) {
                        params.leftMargin = targetLeft;
                        params.rightMargin = targetRight;
                        reference.setLayoutParams(params);
                    }
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "applyShortsPositioning failure", ex);
        }
    }

    @Nullable
    private static View findTimeBarReference(View root) {
        View reference = timeBarReferenceRef.get();
        if ((reference == null || reference.getRootView() != root) && timeBarReferenceId != 0) {
            reference = root.findViewById(timeBarReferenceId);
            timeBarReferenceRef = new WeakReference<>(reference);
        }
        return reference;
    }

    private static final class WrapperEnforcer implements View.OnAttachStateChangeListener,
            ViewTreeObserver.OnPreDrawListener {
        private final ViewGroup wrapper;

        WrapperEnforcer(ViewGroup wrapper) {
            this.wrapper = wrapper;
            if (wrapper.isAttachedToWindow()) {
                onViewAttachedToWindow(wrapper);
            }
        }

        @Override
        public void onViewAttachedToWindow(View view) {
            // The seekbar is moved outside the bounds of its parents.
            disableAncestorClipping(wrapper);
            view.getViewTreeObserver().addOnPreDrawListener(this);
        }

        @Override
        public void onViewDetachedFromWindow(View view) {
            view.getViewTreeObserver().removeOnPreDrawListener(this);
        }

        @Override
        public boolean onPreDraw() {
            if (ShortsSeekbarSettings.isSeekbarChanged()) {
                applyShortsPositioning(wrapper);
            }
            return true;
        }
    }

    private static void disableAncestorClipping(ViewGroup view) {
        view.setClipChildren(false);
        view.setClipToPadding(false);
        ViewParent parent = view.getParent();
        for (int i = 0; i < CLIPPING_ANCESTOR_DEPTH && parent instanceof ViewGroup group; i++) {
            group.setClipChildren(false);
            group.setClipToPadding(false);
            parent = group.getParent();
        }
    }

    private static int getStatusBarHeight(Resources resources) {
        return statusBarHeightId > 0
                ? resources.getDimensionPixelSize(statusBarHeightId)
                : Dim.dp(DEFAULT_STATUS_BAR_HEIGHT_DP);
    }
}
