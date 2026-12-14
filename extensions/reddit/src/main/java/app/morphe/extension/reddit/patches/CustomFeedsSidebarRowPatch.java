/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import kotlin.jvm.functions.Function0;
import kotlin.jvm.functions.Function2;

@SuppressWarnings("unused")
public final class CustomFeedsSidebarRowPatch {

    /**
     * Interface to use obfuscated members of the sidebar presenter (CommunityDrawerPresenter).
     */
    public interface SidebarPresenterInterface extends SidebarPresenter {
        // Methods are added during patching.
        Object patch_getCustomFeedsRow();

        void patch_rebuildSidebar();
    }

    /**
     * Unique ids of the section rows. The ids of the app rows come from a counter.
     */
    private static final long HEADER_ID = -0x4d6f727068000001L;
    private static final long FEED_ROW_ID_BASE = -0x4d6f727068000100L;

    /**
     * Header row in the current sidebar list.
     */
    @Nullable
    private static volatile Object currentHeader;

    /**
     * Feed rows in the current sidebar list, and the paths of their feeds.
     */
    private static volatile Map<Object, String> currentFeedRows = Collections.emptyMap();

    private static volatile WeakReference<SidebarPresenterInterface> presenterRef = new WeakReference<>(null);

    /**
     * Created on first use, because older app versions have no section and no Kotlin function types.
     */
    private static final class Section {
        private static final Object HEADER_ITEM =
                newHeaderItem(ResourceUtils.getStringIdentifier("label_custom_feeds"));

        private static final String TITLE = ResourceUtils.getString("label_custom_feeds");

        private static final String CREATE_FEED_DESCRIPTION =
                ResourceUtils.getString("label_create_new_custom_feed");

        // Must use anonymous declarations.
        // Using a lambda creates a different bytecode that throws AbstractMethodError when called.
        // noinspection Convert2Lambda
        private static final Function0<Object> CREATE_CLICK = new Function0<>() {
            @Override
            public Object invoke() {
                onCreateClick();
                return null;
            }
        };

        // noinspection Convert2Lambda
        private static final Function2<Object, Object, Object> ADD_ICON = new Function2<>() {
            @Override
            public Object invoke(Object composer, Object changed) {
                drawAddIcon(composer, CREATE_FEED_DESCRIPTION);
                return null;
            }
        };
    }

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * @return If the patch includes the section, which needs a newer app version.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isSectionIncluded() {
        return false; // Modified during patching.
    }

    /**
     * @return If the section is shown.
     */
    static boolean isSectionEnabled() {
        return isSectionIncluded() && Settings.CUSTOM_FEEDS_SIDEBAR_ROW.get();
    }

    /**
     * Injection point.
     * Adds the Custom Feeds row to the Communities section.
     */
    public static void addCommunitiesRow(List<Object> list, Object row) {
        if (!Settings.CUSTOM_FEEDS_SIDEBAR_ROW.get()) {
            list.add(row);
        }
    }

    /**
     * Injection point.
     * Called right before the Favorites section is added.
     */
    public static void addStandaloneRow(List<Object> list, SidebarPresenterInterface presenter) {
        try {
            if (!Settings.CUSTOM_FEEDS_SIDEBAR_ROW.get()) {
                return;
            }

            Object row = presenter.patch_getCustomFeedsRow();
            if (!isSectionIncluded()) {
                list.add(row);
                return;
            }

            presenterRef = new WeakReference<>(presenter);
            final boolean collapsed = Settings.CUSTOM_FEEDS_SIDEBAR_COLLAPSED.get();
            Object header = newHeader(HEADER_ID, Section.HEADER_ITEM, collapsed);
            Map<Object, String> feedRows = new IdentityHashMap<>();

            list.add(newDivider());
            list.add(header);
            if (!collapsed) {
                List<CustomFeedShortcut.FeedEntry> feeds = CustomFeedShortcut.getSidebarFeeds();
                for (int i = 0, size = feeds.size(); i < size; i++) {
                    CustomFeedShortcut.FeedEntry feed = feeds.get(i);
                    Object feedRow = newFeedRow(FEED_ROW_ID_BASE - i, feed.displayName, feed.path, feed.iconUrl);
                    feedRows.put(feedRow, feed.path);
                    list.add(feedRow);
                }
                list.add(row);
            }

            currentHeader = header;
            currentFeedRows = feedRows;
        } catch (Exception ex) {
            Logger.printException(() -> "addStandaloneRow failure", ex);
        }
    }

    /**
     * Injection point.
     *
     * @return If the click was handled.
     */
    public static boolean onItemClick(SidebarPresenterInterface presenter, Object item) {
        try {
            if (!Settings.CUSTOM_FEEDS_SIDEBAR_ROW.get()) {
                return false;
            }

            if (item == currentHeader) {
                Settings.CUSTOM_FEEDS_SIDEBAR_COLLAPSED.save(!Settings.CUSTOM_FEEDS_SIDEBAR_COLLAPSED.get());
                presenter.patch_rebuildSidebar();
                return true;
            }

            String path = currentFeedRows.get(item);
            if (path != null) {
                openFeed(presenter, path);
                return true;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onItemClick failure", ex);
        }
        return false;
    }

    /**
     * Injection point.
     * Called while a section header is drawn.
     */
    public static void drawCreateButton(String title, Object composer) {
        try {
            if (Settings.CUSTOM_FEEDS_SIDEBAR_ROW.get() && title.equals(Section.TITLE)) {
                drawAddButton(Section.CREATE_CLICK, composer);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "drawCreateButton failure", ex);
        }
    }

    /**
     * Called by the button drawn by {@link #drawAddButton(Function0, Object)}.
     *
     * @return The icon content of the Create button.
     */
    private static Function2<Object, Object, Object> getAddIcon() {
        return Section.ADD_ICON;
    }

    private static void openFeed(SidebarPresenterInterface presenter, String path) {
        Activity activity = presenter.patch_getActivity();
        if (activity == null) {
            Logger.printDebug(() -> "No activity to open feed: " + path);
            return;
        }
        presenter.patch_closeSidebar();

        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(CustomFeedShortcut.getLink(path)));
        intent.setPackage(activity.getPackageName());
        activity.startActivity(intent);
    }

    private static void onCreateClick() {
        try {
            SidebarPresenterInterface presenter = presenterRef.get();
            Activity activity = presenter == null ? null : presenter.patch_getActivity();
            if (activity == null) {
                Logger.printDebug(() -> "No activity to open the Create custom feed screen");
                return;
            }
            presenter.patch_closeSidebar();
            openCreateScreen(activity);
        } catch (Exception ex) {
            Logger.printException(() -> "onCreateClick failure", ex);
        }
    }

    /**
     * @return A section type (HeaderItem).
     */
    @SuppressWarnings("SameParameterValue")
    private static Object newHeaderItem(int titleResId) {
        return null; // Modified during patching.
    }

    /**
     * @return A section header row (HeaderItemUiModel).
     */
    @SuppressWarnings("SameParameterValue")
    private static Object newHeader(long uniqueId, Object headerItem, boolean collapsed) {
        return null; // Modified during patching.
    }

    /**
     * @return A divider row (DividerItemUiModel).
     */
    private static Object newDivider() {
        return null; // Modified during patching.
    }

    /**
     * @return A community row (SubredditItemUiModel).
     */
    private static Object newFeedRow(long uniqueId, String name, String path, @Nullable String iconUrl) {
        return null; // Modified during patching.
    }

    private static void drawAddIcon(Object composer, String description) {
        // Modified during patching.
    }

    private static void drawAddButton(Function0<Object> onClick, Object composer) {
        // Modified during patching.
    }

    private static void openCreateScreen(Context context) {
        // Modified during patching.
    }
}
