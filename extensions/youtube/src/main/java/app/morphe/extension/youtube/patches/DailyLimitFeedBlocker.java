/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6073
 * https://github.com/MorpheApp/morphe-patches/pull/6093
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.shared.NavigationBar;

/**
 * Replaces the Home and Subscriptions feeds with a message once the daily video limit is reached.
 */
@SuppressWarnings("unused")
public final class DailyLimitFeedBlocker {

    private static final String HOME_BROWSE_ID = "FEwhat_to_watch";
    private static final String SUBSCRIPTIONS_BROWSE_ID = "FEsubscriptions";

    private static final float MESSAGE_TEXT_SIZE_SP = 16;
    private static final int MESSAGE_PADDING_DP = 24;

    /**
     * Container of the feed below the toolbar.
     */
    private static final int CONTENTS_ID =
            ResourceUtils.getIdentifier(ResourceType.ID, "pane_fragment_contents");

    /**
     * Bar of the toolbar and the views below it, such as feed chips and the channel bar.
     */
    private static final int APP_BAR_ID =
            ResourceUtils.getIdentifier(ResourceType.ID, "appbar_layout");

    private static final int TOOLBAR_CONTAINER_ID =
            ResourceUtils.getIdentifier(ResourceType.ID, "toolbar_container");

    private static final class Page {
        final WeakReference<View> viewRef;
        /**
         * Views hidden while the feed is blocked.
         */
        final Set<View> hiddenViews = new HashSet<>();
        @Nullable
        TextView messageView;
        boolean blocked;

        Page(View view) {
            viewRef = new WeakReference<>(view);
        }
    }

    /**
     * Browse pages and their view. Used only on the main thread.
     */
    private static final Map<NavigationBar.BrowsePage, Page> pages = new WeakHashMap<>();

    /**
     * Injection point.
     */
    public static void onBrowseViewCreated(NavigationBar.BrowsePage browsePage, @Nullable View view) {
        if (!DailyLimitManager.ENABLED || view == null) return;
        try {
            Page page = new Page(view);
            pages.put(browsePage, page);
            update(browsePage, page);
        } catch (Exception ex) {
            Logger.printException(() -> "onBrowseViewCreated failure", ex);
        }
    }

    /**
     * Injection point. Called when a browse page is shown.
     */
    public static void setBrowsePage(NavigationBar.BrowsePage browsePage, @Nullable String browseId) {
        if (!DailyLimitManager.ENABLED) return;
        try {
            Page page = pages.get(browsePage);
            if (page != null) {
                update(browsePage, page);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setBrowsePage failure", ex);
        }
    }

    /**
     * Updates all pages, such as after a video is watched.
     */
    static void updateAllPages() {
        Utils.runOnMainThread(() -> {
            try {
                for (Map.Entry<NavigationBar.BrowsePage, Page> entry : pages.entrySet()) {
                    update(entry.getKey(), entry.getValue());
                }
            } catch (Exception ex) {
                Logger.printException(() -> "updateAllPages failure", ex);
            }
        });
    }

    private static void update(NavigationBar.BrowsePage browsePage, Page page) {
        View view = page.viewRef.get();
        if (view == null) return;
        ViewGroup contents = view.findViewById(CONTENTS_ID);
        if (contents == null) return;

        String browseId = browsePage.patch_getBrowseId();
        page.blocked = (HOME_BROWSE_ID.equals(browseId) || SUBSCRIPTIONS_BROWSE_ID.equals(browseId))
                && DailyLimitManager.isLimitReached();
        TextView messageView = page.messageView;
        if (!page.blocked) {
            if (messageView != null) {
                messageView.setVisibility(View.GONE);
                for (View hidden : page.hiddenViews) {
                    hidden.setVisibility(View.VISIBLE);
                }
                page.hiddenViews.clear();
            }
            return;
        }

        if (messageView == null) {
            messageView = createMessageView(contents);
            page.messageView = messageView;
            // Views below the toolbar, such as the channel bar, can be shown after the page is.
            view.addOnLayoutChangeListener((v, left, top, right, bottom,
                                            oldLeft, oldTop, oldRight, oldBottom) -> {
                try {
                    if (page.blocked) {
                        hideFeed(page, v);
                    }
                } catch (Exception ex) {
                    Logger.printException(() -> "onLayoutChange failure", ex);
                }
            });
        }
        messageView.setText(str("morphe_daily_video_limit_reached_message",
                DailyLimitManager.getWatchedCount(), DailyLimitManager.getMaxVideos()));
        messageView.setVisibility(View.VISIBLE);
        hideFeed(page, view);
    }

    /**
     * Hides all views of the page except the toolbar and the message.
     */
    private static void hideFeed(Page page, View view) {
        ViewGroup contents = view.findViewById(CONTENTS_ID);
        if (contents != null) {
            hideChildren(page, contents, page.messageView);
        }
        ViewGroup appBar = view.findViewById(APP_BAR_ID);
        if (appBar != null) {
            hideChildren(page, appBar, appBar.findViewById(TOOLBAR_CONTAINER_ID));
        }
    }

    private static void hideChildren(Page page, ViewGroup parent, @Nullable View keep) {
        for (int i = 0, count = parent.getChildCount(); i < count; i++) {
            View child = parent.getChildAt(i);
            if (child != keep && child.getVisibility() == View.VISIBLE) {
                child.setVisibility(View.GONE);
                page.hiddenViews.add(child);
            }
        }
    }

    private static TextView createMessageView(ViewGroup contents) {
        TextView messageView = new TextView(contents.getContext());
        messageView.setGravity(Gravity.CENTER);
        messageView.setTextSize(TypedValue.COMPLEX_UNIT_SP, MESSAGE_TEXT_SIZE_SP);
        messageView.setTypeface(Typeface.DEFAULT_BOLD);
        messageView.setTextColor(ThemeUtils.getAppForegroundColor());
        final int padding = Dim.dp(MESSAGE_PADDING_DP);
        messageView.setPadding(padding, padding, padding, padding);
        contents.addView(messageView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return messageView;
    }
}
