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
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import kotlin.jvm.functions.Function0;
import kotlin.jvm.functions.Function2;

@SuppressWarnings("unused")
public final class CustomFeedsSidebarRowPatch {

    public interface SidebarPresenterInterface {
        // Methods are added during patching.
        Object patch_getCustomFeedsRow();

        void patch_closeCustomFeedsSidebar();

        void patch_rebuildCustomFeedsSidebar();

        @Nullable
        Activity patch_getCustomFeedsActivity();
    }

    private static final long FEED_ID_BASE = -0x4d6f727068000100L;
    private static final String CUSTOM_FEEDS_LABEL_KEY = "label_custom_feeds";
    private static final String CREATE_FEED_DESCRIPTION_KEY = "label_create_new_custom_feed";

    private static final Object HEADER_MARKER = new Object();
    private static final Object TRACKED_LOCK = new Object();
    private static final Map<Object, Object> trackedItems = new IdentityHashMap<>();
    private static volatile Object cachedHeaderItem;
    private static volatile String cachedCustomFeedsTitle;
    private static volatile String cachedCreateFeedDescription;
    private static volatile WeakReference<SidebarPresenterInterface> presenterRef;

    // Must use anonymous declaration so the extension shrinker keeps invoke().
    // noinspection Convert2Lambda
    private static final Function0<Object> ON_CREATE_CLICK = new Function0<>() {
        @Override
        public Object invoke() {
            onCreateClicked();
            return null;
        }
    };

    // noinspection Convert2Lambda
    private static final Function2<Object, Object, Object> ADD_ICON = new Function2<>() {
        @Override
        public Object invoke(Object composer, Object changed) {
            try {
                drawAddIcon(composer, createFeedDescription());
            } catch (Exception ex) {
                Logger.printException(() -> "ADD_ICON failure", ex);
            }
            return null;
        }
    };

    private CustomFeedsSidebarRowPatch() {
    }

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    public static Function2<Object, Object, Object> getAddIcon() {
        return ADD_ICON;
    }

    /**
     * Injection point.
     */
    public static void addCommunitiesRow(List<Object> list, Object row) {
        if (!Settings.CUSTOM_FEEDS_SIDEBAR_ROW.get()) {
            list.add(row);
        }
    }

    /**
     * Injection point.
     */
    public static void addStandaloneRow(@Nullable List<Object> list,
                                        @Nullable SidebarPresenterInterface presenter) {
        if (!Settings.CUSTOM_FEEDS_SIDEBAR_ROW.get() || list == null || presenter == null) {
            return;
        }
        presenterRef = new WeakReference<>(presenter);
        Object customFeedsRow = presenter.patch_getCustomFeedsRow();
        if (customFeedsRow == null) {
            return;
        }
        try {
            Object item = headerItem();
            if (item == null) {
                list.add(customFeedsRow);
                return;
            }
            final boolean collapsed = Settings.CUSTOM_FEEDS_SIDEBAR_COLLAPSED.get();
            Object header = newHeader(item, collapsed);
            if (header == null) {
                list.add(customFeedsRow);
                return;
            }

            List<Object> section = new ArrayList<>();
            Object divider = newDivider();
            if (divider != null) {
                section.add(divider);
            }
            synchronized (TRACKED_LOCK) {
                trackedItems.clear();
                trackedItems.put(header, HEADER_MARKER);
            }
            section.add(header);

            if (!collapsed) {
                List<CustomFeedShortcut.FeedEntry> feeds = CustomFeedShortcut.getSidebarFeeds();
                for (int i = 0; i < feeds.size(); i++) {
                    CustomFeedShortcut.FeedEntry entry = feeds.get(i);
                    if (entry.path.isEmpty() || entry.displayName.isEmpty()) {
                        continue;
                    }
                    Object row = newFeedRow(FEED_ID_BASE - i, entry.displayName, entry.path, entry.iconUrl);
                    if (row != null) {
                        synchronized (TRACKED_LOCK) {
                            trackedItems.put(row, entry.path);
                        }
                        section.add(row);
                    }
                }
                section.add(customFeedsRow);
            }

            list.addAll(section);
        } catch (Exception ex) {
            Logger.printException(() -> "addStandaloneRow failure", ex);
            list.add(customFeedsRow);
        }
    }

    /**
     * Injection point.
     */
    public static int onItemClick(@Nullable List<?> items, int index) {
        try {
            if (!Settings.CUSTOM_FEEDS_SIDEBAR_ROW.get()
                    || items == null || index < 0 || index >= items.size()) {
                return 0;
            }
            Object item = items.get(index);
            if (item == null) {
                return 0;
            }
            Object tracked;
            synchronized (TRACKED_LOCK) {
                tracked = trackedItems.get(item);
            }
            if (tracked == null) {
                return 0;
            }
            if (tracked == HEADER_MARKER) {
                Settings.CUSTOM_FEEDS_SIDEBAR_COLLAPSED.save(
                        !Settings.CUSTOM_FEEDS_SIDEBAR_COLLAPSED.get());
                return 1;
            }
            if (tracked instanceof String) {
                openFeed((String) tracked);
                return 2;
            }
            return 0;
        } catch (Exception ex) {
            Logger.printException(() -> "onItemClick failure", ex);
            return 0;
        }
    }

    /**
     * Injection point.
     */
    public static void drawCreateButton(@Nullable String title, @Nullable Object composer) {
        try {
            if (!Settings.CUSTOM_FEEDS_SIDEBAR_ROW.get() || title == null || composer == null) {
                return;
            }
            String expectedTitle = customFeedsTitle();
            if (expectedTitle == null || !expectedTitle.equals(title)) {
                return;
            }
            drawAddButton(ON_CREATE_CLICK, composer);
        } catch (Exception ex) {
            Logger.printException(() -> "drawCreateButton failure", ex);
        }
    }

    static void onCreateClicked() {
        try {
            WeakReference<SidebarPresenterInterface> ref = presenterRef;
            SidebarPresenterInterface presenter = ref != null ? ref.get() : null;
            Activity activity = Utils.getActivity();
            if (activity == null && presenter != null) {
                activity = presenter.patch_getCustomFeedsActivity();
            }
            if (activity == null) {
                return;
            }
            openCreateScreen(activity);
            if (presenter != null) {
                presenter.patch_closeCustomFeedsSidebar();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onCreateClicked failure", ex);
        }
    }

    @Nullable
    private static Object headerItem() {
        Object cached = cachedHeaderItem;
        if (cached != null) {
            return cached;
        }
        final int titleRes = ResourceUtils.getStringIdentifier(CUSTOM_FEEDS_LABEL_KEY);
        if (titleRes == 0) {
            return null;
        }
        Object created = newHeaderItem(titleRes);
        if (created != null) {
            cachedHeaderItem = created;
        }
        return created;
    }

    @Nullable
    private static String customFeedsTitle() {
        String cached = cachedCustomFeedsTitle;
        if (cached != null) {
            return cached;
        }
        if (ResourceUtils.getStringIdentifier(CUSTOM_FEEDS_LABEL_KEY) == 0) {
            return null;
        }
        String resolved = ResourceUtils.getString(CUSTOM_FEEDS_LABEL_KEY);
        if (!resolved.isEmpty()) {
            cachedCustomFeedsTitle = resolved;
        }
        return resolved;
    }

    @Nullable
    private static String createFeedDescription() {
        String cached = cachedCreateFeedDescription;
        if (cached != null) {
            return cached;
        }
        if (ResourceUtils.getStringIdentifier(CREATE_FEED_DESCRIPTION_KEY) == 0) {
            return null;
        }
        String resolved = ResourceUtils.getString(CREATE_FEED_DESCRIPTION_KEY);
        if (!resolved.isEmpty()) {
            cachedCreateFeedDescription = resolved;
        }
        return resolved;
    }

    private static void openFeed(String path) {
        try {
            Activity activity = Utils.getActivity();
            Context launchContext = activity != null ? activity : Utils.getContext();
            if (launchContext == null) {
                return;
            }
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse("reddit://reddit/" + path));
            intent.setPackage(launchContext.getPackageName());
            if (activity == null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            launchContext.startActivity(intent);
        } catch (Exception ex) {
            Logger.printException(() -> "openFeed failure", ex);
        }
    }

    private static Object newHeaderItem(int titleRes) {
        return null; // Modified during patching.
    }

    private static Object newHeader(Object headerItem, boolean collapsed) {
        return null; // Modified during patching.
    }

    private static Object newDivider() {
        return null; // Modified during patching.
    }

    private static Object newFeedRow(long id, String name, String path, @Nullable String iconUrl) {
        return null; // Modified during patching.
    }

    static void drawAddIcon(Object composer, @Nullable String description) {
        // Modified during patching.
    }

    private static void drawAddButton(Object onClick, Object composer) {
        // Modified during patching.
    }

    private static void openCreateScreen(Context context) {
        // Modified during patching.
    }
}
