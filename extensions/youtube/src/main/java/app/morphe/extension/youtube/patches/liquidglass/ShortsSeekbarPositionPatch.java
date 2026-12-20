/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.liquidglass;

import android.content.res.Resources;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;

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

    private static final Map<ViewGroup, Boolean> trackedWrappers = new WeakHashMap<>();
    private static final Map<View, int[]> originalMargins = new WeakHashMap<>();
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
            if (trackedWrappers.containsKey(wrapper)) {
                return;
            }
            if (!isShortsWrapper(wrapper)) {
                return;
            }

            trackedWrappers.put(wrapper, Boolean.TRUE);
            wrapper.addOnAttachStateChangeListener(new WrapperEnforcer(wrapper));
            if (ShortsSeekbarSettings.isSeekbarChanged()) {
                // The seekbar is moved outside the bounds of its parents.
                disableAncestorClipping(wrapper);
                applyShortsPositioning(wrapper);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onInlineTimeBarWrapperLayout failure", ex);
        }
    }

    static void refreshShortsSeekbar() {
        for (ViewGroup wrapper : new ArrayList<>(trackedWrappers.keySet())) {
            wrapper.post(() -> applyShortsPositioning(wrapper));
        }
    }

    private static boolean isShortsWrapper(ViewGroup wrapper) {
        if (reelTimeBarId != 0 && wrapper.getId() == reelTimeBarId) {
            return true;
        }
        ViewParent parent = wrapper.getParent();
        for (int i = 0; i < 8 && parent instanceof View parentView; i++) {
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
            final float topSafePx = getStatusBarHeight(resources) + Dim.dp(44);

            // The wrapper can fill the screen. Then the seekbar in it is moved, which also keeps the touches
            // of the seekbar working anywhere on the screen.
            View child = wrapper.getChildCount() > 0 ? wrapper.getChildAt(0) : null;
            final boolean wrapperIsFullScreen = wrapper.getHeight() > screenHeight * 0.5f;
            View target = (wrapperIsFullScreen && child != null) ? child : wrapper;
            if (wrapperIsFullScreen && wrapper.getTranslationY() != 0f) {
                wrapper.setTranslationY(0f);
            }

            final int targetHeight = target.getHeight();
            final float barHeight = (targetHeight > 0 && targetHeight < screenHeight * 0.3f)
                    ? targetHeight
                    : Dim.dp(44);

            target.getLocationOnScreen(LOCATION);
            final float naturalBottomY = (LOCATION[1] - target.getTranslationY()) + targetHeight;
            final float naturalBottomGap;
            if (targetHeight > 0 && targetHeight < screenHeight * 0.5f
                    && naturalBottomY > screenHeight * 0.45f && naturalBottomY <= screenHeight + barHeight) {
                naturalBottomGap = Math.max(0f, screenHeight - naturalBottomY);
            } else {
                naturalBottomGap = Dim.dp(18);
            }

            final float maxLiftPx = Math.max(0f, screenHeight - naturalBottomGap - topSafePx - barHeight);
            final float targetTranslationY = -(maxLiftPx * (ShortsSeekbarSettings.yOffsetPercent / 100f));
            if (Math.abs(target.getTranslationY() - targetTranslationY) > 0.5f) {
                target.setTranslationY(targetTranslationY);
            }
            // The other view is not moved, so the seekbar is never moved twice.
            if (target == wrapper && child != null && child.getTranslationY() != 0f) {
                child.setTranslationY(0f);
            }

            if (ShortsSeekbarSettings.isSeekbarChanged()) {
                disableAncestorClipping(wrapper);
            }

            final int sideMarginDp = ShortsSeekbarSettings.sideMarginDp;
            if (timeBarReferenceId != 0) {
                View reference = root.findViewById(timeBarReferenceId);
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
            view.getViewTreeObserver().addOnPreDrawListener(this);
        }

        @Override
        public void onViewDetachedFromWindow(View view) {
            ViewTreeObserver vto = view.getViewTreeObserver();
            if (vto != null && vto.isAlive()) {
                vto.removeOnPreDrawListener(this);
            }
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
        for (int i = 0; i < 6 && parent instanceof ViewGroup group; i++) {
            group.setClipChildren(false);
            group.setClipToPadding(false);
            parent = group.getParent();
        }
    }

    private static int getStatusBarHeight(Resources resources) {
        final int id = resources.getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? resources.getDimensionPixelSize(id) : Dim.dp(28);
    }
}
