/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.NavigationBar;
import app.morphe.extension.youtube.shared.PlayerType;

/**
 * Blocks Home and Subscriptions browse feed containers immediately once the daily video limit
 * is reached, replacing the feed area (including the Subscriptions channel bar) with a centered
 * limit message while preserving the top toolbar and keeping Search and other screens unaffected.
 */
@SuppressWarnings("unused")
public final class DailyLimitFeedBlocker {

    private static final String HOME_BROWSE_ID = "FEwhat_to_watch";
    private static final String SUBSCRIPTIONS_BROWSE_ID = "FEsubscriptions";
    private static final String OVERLAY_TAG = "morphe_daily_limit_overlay";

    private static final float OVERLAY_TEXT_SIZE_SP = 16f;
    private static final int OVERLAY_HORIZONTAL_PADDING_DP = 24;
    private static final int OVERLAY_VERTICAL_PADDING_DP = 16;
    private static final int MAX_OVERLAY_TOP_MARGIN_DIVISOR = 2;
    private static final long TOOLBAR_LOOKUP_RETRY_DELAY_MS = 250L;
    private static final int MAX_TOOLBAR_LOOKUP_RETRIES = 4;

    private static final int TOOLBAR_CONTAINER_ID =
            ResourceUtils.getIdentifier(ResourceType.ID, "toolbar_container");
    private static final int TOOLBAR_ID =
            ResourceUtils.getIdentifier(ResourceType.ID, "toolbar");

    private static final Map<ViewGroup, TrackedBrowseView> trackedViews =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<View, Boolean> toolbarLayoutListeners =
            Collections.synchronizedMap(new WeakHashMap<>());

    private static volatile boolean globalListenersRegistered;

    private DailyLimitFeedBlocker() {
    }

    private static final class TrackedBrowseView {
        final WeakReference<NavigationBar.BrowsePage> pageRef;
        final WeakReference<ViewGroup> rootRef;
        final Map<View, Integer> hiddenChildren = new WeakHashMap<>();
        @Nullable
        LinearLayout overlayView;
        @Nullable
        TextView messageView;
        @Nullable
        ViewTreeObserver.OnWindowFocusChangeListener windowFocusListener;
        boolean isBlocked;
        boolean updating;
        int toolbarLookupRetries;

        TrackedBrowseView(NavigationBar.BrowsePage page, ViewGroup root) {
            this.pageRef = new WeakReference<>(page);
            this.rootRef = new WeakReference<>(root);
        }
    }

    /**
     * Injection point. Called right before BrowseFragment.onCreateView returns its root View.
     */
    public static void onBrowseViewCreated(@Nullable NavigationBar.BrowsePage browsePage, @Nullable View rootView) {
        try {
            if (!Settings.DAILY_VIDEO_LIMIT_ENABLED.get()) {
                return;
            }
            if (browsePage == null || !(rootView instanceof ViewGroup rootGroup)) {
                return;
            }

            ensureGlobalListenersRegistered();

            TrackedBrowseView tracked;
            final boolean newlyTracked;
            synchronized (trackedViews) {
                tracked = trackedViews.get(rootGroup);
                if (tracked == null) {
                    tracked = new TrackedBrowseView(browsePage, rootGroup);
                    trackedViews.put(rootGroup, tracked);
                    newlyTracked = true;
                } else {
                    newlyTracked = false;
                }
            }

            if (newlyTracked) {
                attachViewListeners(rootGroup, tracked);
            }

            TrackedBrowseView target = tracked;
            Utils.runOnMainThreadNowOrLater(() -> applyState(target));
        } catch (Exception ex) {
            Logger.printException(() -> "onBrowseViewCreated failure", ex);
        }
    }

    /**
     * Injection point. Called when a browse page changes or is returned to from cache.
     */
    public static void onBrowseIdChanged(@Nullable String browseId) {
        try {
            if (!Settings.DAILY_VIDEO_LIMIT_ENABLED.get()) {
                return;
            }
            if (isBlockedBrowseId(browseId)) {
                refreshAll();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onBrowseIdChanged failure", ex);
        }
    }

    /**
     * Re-evaluates all tracked Home and Subscriptions containers on the main thread.
     */
    public static void refreshAll() {
        Utils.runOnMainThreadNowOrLater(() -> {
            try {
                List<TrackedBrowseView> snapshot;
                synchronized (trackedViews) {
                    snapshot = new ArrayList<>(trackedViews.values());
                }
                for (TrackedBrowseView tracked : snapshot) {
                    applyState(tracked);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "refreshAll failure", ex);
            }
        });
    }

    private static void ensureGlobalListenersRegistered() {
        if (globalListenersRegistered) {
            return;
        }
        synchronized (DailyLimitFeedBlocker.class) {
            if (globalListenersRegistered) {
                return;
            }
            globalListenersRegistered = true;
            try {
                NavigationBar.addOnNavigationButtonChangedListener(activeButton -> refreshAll());
                PlayerType.getOnChange().addObserver((PlayerType type) -> refreshAll());
            } catch (Exception ex) {
                Logger.printException(() -> "DailyLimitFeedBlocker listener setup failure", ex);
            }
        }
    }

    private static void attachViewListeners(ViewGroup rootGroup, TrackedBrowseView tracked) {
        rootGroup.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(@NonNull View v) {
                attachWindowFocusListener(v, tracked);
                applyState(tracked);
            }

            @Override
            public void onViewDetachedFromWindow(@NonNull View v) {
                detachWindowFocusListener(v, tracked);
            }
        });

        if (rootGroup.isAttachedToWindow()) {
            attachWindowFocusListener(rootGroup, tracked);
        }

        rootGroup.addOnLayoutChangeListener((v, left, top, right, bottom,
                                             oldLeft, oldTop, oldRight, oldBottom) -> {
            if (!tracked.isBlocked || tracked.updating) {
                return;
            }
            tracked.updating = true;
            try {
                View toolbar = findToolbarView(rootGroup);
                if (toolbar != null) {
                    tracked.toolbarLookupRetries = 0;
                    ensureToolbarLayoutListener(toolbar);
                }
                View topBarRootChild = enforceBlockedChildren(rootGroup, tracked, toolbar);
                updateOverlayTopMargin(rootGroup, tracked, toolbar, topBarRootChild);
            } catch (Exception ex) {
                Logger.printException(() -> "onLayoutChange failure", ex);
            } finally {
                tracked.updating = false;
            }
        });
    }

    private static void ensureToolbarLayoutListener(View toolbar) {
        synchronized (toolbarLayoutListeners) {
            if (toolbarLayoutListeners.containsKey(toolbar)) {
                return;
            }
            toolbarLayoutListeners.put(toolbar, Boolean.TRUE);
        }
        toolbar.addOnLayoutChangeListener((v, left, top, right, bottom,
                                           oldLeft, oldTop, oldRight, oldBottom) -> {
            if (top != oldTop || bottom != oldBottom) {
                refreshAll();
            }
        });
    }

    private static void attachWindowFocusListener(View view, TrackedBrowseView tracked) {
        try {
            if (tracked.windowFocusListener != null) {
                return;
            }
            ViewTreeObserver observer = view.getViewTreeObserver();
            if (!observer.isAlive()) {
                return;
            }
            ViewTreeObserver.OnWindowFocusChangeListener listener = hasFocus -> {
                if (hasFocus) {
                    refreshAll();
                }
            };
            tracked.windowFocusListener = listener;
            observer.addOnWindowFocusChangeListener(listener);
        } catch (Exception ex) {
            Logger.printException(() -> "attachWindowFocusListener failure", ex);
        }
    }

    private static void detachWindowFocusListener(View view, TrackedBrowseView tracked) {
        try {
            ViewTreeObserver.OnWindowFocusChangeListener listener = tracked.windowFocusListener;
            if (listener == null) {
                return;
            }
            tracked.windowFocusListener = null;
            ViewTreeObserver observer = view.getViewTreeObserver();
            if (observer.isAlive()) {
                observer.removeOnWindowFocusChangeListener(listener);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "detachWindowFocusListener failure", ex);
        }
    }

    private static void applyState(TrackedBrowseView tracked) {
        ViewGroup root = tracked.rootRef.get();
        NavigationBar.BrowsePage page = tracked.pageRef.get();
        if (root == null || page == null) {
            return;
        }

        String browseId = page.patch_getBrowseId();
        final boolean shouldBlock = isBlockedBrowseId(browseId) && DailyLimitManager.isLimitReached();

        if (!shouldBlock && !tracked.isBlocked && tracked.overlayView == null) {
            return;
        }

        tracked.updating = true;
        try {
            if (shouldBlock) {
                tracked.isBlocked = true;
                ensureOverlayAttached(root, tracked);
                updateOverlayContent(tracked);
                View toolbar = findToolbarView(root);
                if (toolbar != null) {
                    tracked.toolbarLookupRetries = 0;
                    ensureToolbarLayoutListener(toolbar);
                } else if (tracked.toolbarLookupRetries < MAX_TOOLBAR_LOOKUP_RETRIES) {
                    tracked.toolbarLookupRetries++;
                    Utils.runOnMainThreadDelayed(() -> applyState(tracked), TOOLBAR_LOOKUP_RETRY_DELAY_MS);
                }
                View topBarRootChild = enforceBlockedChildren(root, tracked, toolbar);
                updateOverlayTopMargin(root, tracked, toolbar, topBarRootChild);
                if (tracked.overlayView != null) {
                    tracked.overlayView.setVisibility(View.VISIBLE);
                }
            } else {
                tracked.isBlocked = false;
                tracked.toolbarLookupRetries = 0;
                if (tracked.overlayView != null) {
                    tracked.overlayView.setVisibility(View.GONE);
                }
                restoreHiddenChildren(tracked);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "applyState failure", ex);
        } finally {
            tracked.updating = false;
        }
    }

    private static void ensureOverlayAttached(ViewGroup root, TrackedBrowseView tracked) {
        LinearLayout overlay = tracked.overlayView;
        if (overlay == null) {
            View existing = root.findViewWithTag(OVERLAY_TAG);
            if (existing instanceof LinearLayout existingOverlay) {
                overlay = existingOverlay;
                tracked.overlayView = existingOverlay;
                if (existingOverlay.getChildCount() > 0
                        && existingOverlay.getChildAt(0) instanceof TextView existingText) {
                    tracked.messageView = existingText;
                }
            }
        }

        if (overlay == null) {
            Context context = root.getContext();
            overlay = new LinearLayout(context);
            overlay.setTag(OVERLAY_TAG);
            overlay.setOrientation(LinearLayout.VERTICAL);
            overlay.setGravity(Gravity.CENTER);
            overlay.setClickable(true);
            overlay.setFocusable(true);

            TextView messageView = new TextView(context);
            messageView.setGravity(Gravity.CENTER);
            messageView.setTextSize(TypedValue.COMPLEX_UNIT_SP, OVERLAY_TEXT_SIZE_SP);
            messageView.setTypeface(Typeface.DEFAULT_BOLD);
            final int horizontalPadding = Dim.dp(OVERLAY_HORIZONTAL_PADDING_DP);
            final int verticalPadding = Dim.dp(OVERLAY_VERTICAL_PADDING_DP);
            messageView.setPadding(horizontalPadding, verticalPadding, horizontalPadding, verticalPadding);
            overlay.addView(messageView, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            ));

            tracked.overlayView = overlay;
            tracked.messageView = messageView;
        }

        if (overlay.getParent() != root) {
            if (overlay.getParent() instanceof ViewGroup oldParent) {
                oldParent.removeView(overlay);
            }
            root.addView(overlay, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
            ));
        }
    }

    private static void updateOverlayContent(TrackedBrowseView tracked) {
        LinearLayout overlay = tracked.overlayView;
        TextView messageView = tracked.messageView;
        if (overlay == null || messageView == null) {
            return;
        }

        overlay.setBackgroundColor(ThemeUtils.getAppBackgroundColor());
        messageView.setTextColor(ThemeUtils.getAppForegroundColor());

        final int watched = DailyLimitManager.getWatchedCountToday();
        final int max = DailyLimitManager.getMaxVideosPerDay();
        messageView.setText(str("morphe_daily_video_limit_reached_message", watched, max));
    }

    @Nullable
    private static View findToolbarView(ViewGroup root) {
        if (TOOLBAR_CONTAINER_ID != 0) {
            View localContainer = root.findViewById(TOOLBAR_CONTAINER_ID);
            if (localContainer != null && localContainer != root) {
                return localContainer;
            }
        }

        View rootWindow = root.getRootView();
        View toolbarLayout = NavigationBar.getToolbarLayout();
        if (toolbarLayout != null && toolbarLayout != root
                && (toolbarLayout.getRootView() == rootWindow || isDescendantOf(toolbarLayout, root))) {
            return toolbarLayout;
        }

        if (TOOLBAR_CONTAINER_ID != 0 && rootWindow != null && rootWindow != root) {
            View windowContainer = rootWindow.findViewById(TOOLBAR_CONTAINER_ID);
            if (windowContainer != null && windowContainer != root) {
                return windowContainer;
            }
        }

        if (TOOLBAR_ID != 0) {
            View localToolbar = root.findViewById(TOOLBAR_ID);
            if (localToolbar != null && localToolbar != root) {
                return localToolbar;
            }
            if (rootWindow != null && rootWindow != root) {
                View windowToolbar = rootWindow.findViewById(TOOLBAR_ID);
                if (windowToolbar != null && windowToolbar != root) {
                    return windowToolbar;
                }
            }
        }

        return null;
    }

    private static boolean isDescendantOf(View view, ViewGroup ancestor) {
        ViewParent parent = view.getParent();
        while (parent != null) {
            if (parent == ancestor) {
                return true;
            }
            parent = parent.getParent();
        }
        return false;
    }

    @Nullable
    private static View enforceBlockedChildren(ViewGroup root, TrackedBrowseView tracked,
                                               @Nullable View toolbar) {
        LinearLayout overlay = tracked.overlayView;
        Set<View> protectedAncestors = null;
        View topBarRootChild = null;

        if (toolbar != null && isDescendantOf(toolbar, root)) {
            protectedAncestors = Collections.newSetFromMap(new WeakHashMap<>());
            View current = toolbar;
            while (current != null && current != root) {
                protectedAncestors.add(current);
                ViewParent parent = current.getParent();
                if (parent == root) {
                    topBarRootChild = current;
                    break;
                }
                current = parent instanceof View parentView ? parentView : null;
            }
            for (View ancestor : protectedAncestors) {
                Integer savedVisibility = tracked.hiddenChildren.remove(ancestor);
                if (savedVisibility != null && ancestor.getVisibility() == savedVisibility) {
                    ancestor.setVisibility(View.VISIBLE);
                }
            }
        }

        if (protectedAncestors != null && !protectedAncestors.isEmpty()) {
            hideSiblingsAlongProtectedPath(root, tracked, protectedAncestors, toolbar, overlay);
        } else {
            hideNonOverlayChildren(root, tracked, overlay);
        }

        if (!(root instanceof LinearLayout)) {
            final int childCount = root.getChildCount();
            if (overlay != null && childCount > 0 && root.getChildAt(childCount - 1) != overlay) {
                overlay.bringToFront();
            }
            if (topBarRootChild != null && topBarRootChild.getParent() == root) {
                final int updatedCount = root.getChildCount();
                if (updatedCount > 0 && root.getChildAt(updatedCount - 1) != topBarRootChild) {
                    topBarRootChild.bringToFront();
                }
            }
        }

        return topBarRootChild;
    }

    private static void hideSiblingsAlongProtectedPath(ViewGroup container,
                                                       TrackedBrowseView tracked,
                                                       Set<View> protectedAncestors,
                                                       View toolbar,
                                                       @Nullable View overlay) {
        final int hiddenVisibility = container instanceof LinearLayout ? View.GONE : View.INVISIBLE;
        final int childCount = container.getChildCount();
        for (int i = 0; i < childCount; i++) {
            View child = container.getChildAt(i);
            if (child == null || child == overlay) {
                continue;
            }
            if (protectedAncestors.contains(child)) {
                if (child != toolbar && child instanceof ViewGroup childGroup) {
                    hideSiblingsAlongProtectedPath(childGroup, tracked, protectedAncestors, toolbar, overlay);
                }
                continue;
            }
            if (child.getVisibility() == View.VISIBLE) {
                tracked.hiddenChildren.put(child, hiddenVisibility);
                child.setVisibility(hiddenVisibility);
            }
        }
    }

    private static void hideNonOverlayChildren(ViewGroup root, TrackedBrowseView tracked,
                                               @Nullable View overlay) {
        final int hiddenVisibility = root instanceof LinearLayout ? View.GONE : View.INVISIBLE;
        final int childCount = root.getChildCount();
        for (int i = 0; i < childCount; i++) {
            View child = root.getChildAt(i);
            if (child == null || child == overlay) {
                continue;
            }
            if (child.getVisibility() == View.VISIBLE) {
                tracked.hiddenChildren.put(child, hiddenVisibility);
                child.setVisibility(hiddenVisibility);
            }
        }
    }

    private static void updateOverlayTopMargin(ViewGroup root, TrackedBrowseView tracked,
                                               @Nullable View toolbar,
                                               @Nullable View topBarRootChild) {
        LinearLayout overlay = tracked.overlayView;
        if (overlay == null) {
            return;
        }

        final int topMargin;
        if (root instanceof LinearLayout && topBarRootChild != null) {
            // LinearLayout already stacks the overlay below the preserved top bar child.
            topMargin = 0;
        } else {
            topMargin = computeToolbarBottomInRoot(root, toolbar);
        }

        ViewGroup.LayoutParams lp = overlay.getLayoutParams();
        if (lp instanceof ViewGroup.MarginLayoutParams marginLp) {
            if (marginLp.topMargin != topMargin) {
                marginLp.topMargin = topMargin;
                overlay.setLayoutParams(marginLp);
            }
            if (overlay.getTranslationY() != 0f) {
                overlay.setTranslationY(0f);
            }
        } else if (overlay.getTranslationY() != topMargin) {
            overlay.setTranslationY(topMargin);
        }
    }

    private static int computeToolbarBottomInRoot(ViewGroup root, @Nullable View toolbar) {
        if (toolbar == null || !toolbar.isAttachedToWindow() || !root.isAttachedToWindow()) {
            return 0;
        }
        if (toolbar.getVisibility() != View.VISIBLE) {
            return 0;
        }
        final int toolbarHeight = toolbar.getHeight();
        final int rootHeight = root.getHeight();
        if (toolbarHeight <= 0 || rootHeight <= 0) {
            return 0;
        }

        int[] toolbarLocation = new int[2];
        int[] rootLocation = new int[2];
        toolbar.getLocationInWindow(toolbarLocation);
        root.getLocationInWindow(rootLocation);

        final int bottomInRoot = (toolbarLocation[1] + toolbarHeight) - rootLocation[1];
        if (bottomInRoot <= 0) {
            return 0;
        }
        final int maxMargin = rootHeight / MAX_OVERLAY_TOP_MARGIN_DIVISOR;
        return Math.min(bottomInRoot, maxMargin);
    }

    private static void restoreHiddenChildren(TrackedBrowseView tracked) {
        for (Map.Entry<View, Integer> entry : tracked.hiddenChildren.entrySet()) {
            View child = entry.getKey();
            Integer hiddenVisibility = entry.getValue();
            if (child != null && hiddenVisibility != null && child.getVisibility() == hiddenVisibility) {
                child.setVisibility(View.VISIBLE);
            }
        }
        tracked.hiddenChildren.clear();
    }

    private static boolean isBlockedBrowseId(@Nullable String browseId) {
        return HOME_BROWSE_ID.equals(browseId) || SUBSCRIPTIONS_BROWSE_ID.equals(browseId);
    }
}
