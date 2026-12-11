/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.playback.quality;

import android.app.Activity;
import android.content.res.Resources;
import android.support.v7.widget.RecyclerView;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.HeaderViewListAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.patches.CommandRouterPatch;
import app.morphe.extension.youtube.patches.components.AdvancedVideoQualityMenuFilter;
import app.morphe.extension.youtube.patches.utils.FeedVideoCardsPatch;
import app.morphe.extension.youtube.patches.utils.ProtoNode;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.ShortsPlayerState;

/**
 * This patch contains the logic to always open the advanced video quality menu.
 */
@SuppressWarnings("unused")
public final class AdvancedVideoQualityMenuPatch {

    /**
     * Interface to use the obfuscated quality menu of a player.
     */
    public interface QualityMenu {
        // Methods are added during patching.

        /**
         * @return If the menu has qualities to select. The menu does not open otherwise.
         */
        boolean patch_isAvailable();

        void patch_openAdvancedQualityMenu();
    }

    /**
     * The quality menus, and the activity of each one.
     */
    private static final Map<QualityMenu, WeakReference<Activity>> qualityMenus = new WeakHashMap<>();

    /**
     * The windows of the lists of the qualities, and the width the app gave each one.
     */
    private static final Map<Window, Integer> qualityListWindowWidths = new WeakHashMap<>();

    private static final String QUICK_QUALITY_MENU_TEMPLATE = "quick_quality_sheet_content.e";
    private static final int SHOW_SHEET_COMMAND_FIELD = 443434441;
    /**
     * Model of the quick quality menu, and its field of the player the menu is for.
     */
    private static final int QUICK_QUALITY_MENU_MODEL_FIELD = 449854123;
    private static final int QUICK_QUALITY_MENU_PLAYER_FIELD = 7;
    /**
     * Model of the header of the list of the qualities, and its field of the player the header is for.
     */
    private static final int QUALITY_LIST_HEADER_MODEL_FIELD = 449024803;
    private static final int QUALITY_LIST_HEADER_PLAYER_FIELD = 2;
    /**
     * Player of Shorts in the menus of the player. The player of regular videos is 1.
     */
    private static final int SHORTS_PLAYER = 2;
    /**
     * Parent of the recycler view of a sheet, such as the quick quality menu, that is the whole sheet.
     */
    private static final int SHEET_PARENT_DEPTH = 3;

    /**
     * Style of the list of the qualities that shows the current quality above the qualities.
     * The server gives it only to some accounts, the other styles show the qualities alone.
     */
    private static final int QUALITY_LIST_WITH_CURRENT_QUALITY_STYLE = 3;
    /**
     * Smallest screen width, in dp, whose sheets are not as wide as the screen, such as a phone in landscape.
     */
    private static final int SHEET_MAX_WIDTH_SCREEN_WIDTH_DP = 600;

    /**
     * Command that shows the quick quality menu for the player of Shorts, or null if no player menu of
     * regular videos has shown the quick quality menu since the app started.
     */
    @Nullable
    private static volatile byte[] shortsQuickQualityMenuCommand;

    /**
     * Injection point.
     * <p>
     * The quality item of the player menu of regular videos, and of Shorts with
     * {@link #setShortsQuickQualityMenu(byte[])}, shows the quick quality menu.
     * Its "Advanced" item shows the list of the qualities, which the menu builds from the qualities
     * of the video, so the quick menu is hidden and the item is tapped.
     * <p>
     * The hook is called for every Litho recycler view, such as the feeds and the other sheets,
     * so the menu is found by having at least the number of items of the quick quality menu.
     */
    public static void onFlyoutMenuCreate(RecyclerView recyclerView) {
        if (!Settings.ADVANCED_VIDEO_QUALITY_MENU.get()) {
            return;
        }

        recyclerView.getViewTreeObserver().addOnDrawListener(() -> {
            try {
                final int advancedItemIndex = AdvancedVideoQualityMenuFilter.advancedQualityItemIndex;
                if (advancedItemIndex < 0
                        || !(recyclerView.getChildAt(0) instanceof ViewGroup quickQualityMenu)
                        || quickQualityMenu.getChildCount() < AdvancedVideoQualityMenuFilter.qualityItemCount
                        || !(Utils.getParentView(recyclerView, SHEET_PARENT_DEPTH) instanceof ViewGroup sheet)) {
                    return;
                }
                AdvancedVideoQualityMenuFilter.advancedQualityItemIndex = -1;

                Logger.printDebug(() -> "Opening the list of the qualities of the quick quality menu, item: "
                        + advancedItemIndex);
                sheet.setVisibility(View.GONE);
                quickQualityMenu.getChildAt(advancedItemIndex).callOnClick();
            } catch (Exception ex) {
                Logger.printException(() -> "onFlyoutMenuCreate failure", ex);
            }
        });
    }

    /**
     * Injection point.
     * <p>
     * The server gives the quick quality menu only to some accounts, and only in the player menu of
     * regular videos. The quality item of Shorts opens the old quick menu of the app instead.
     * The quick quality menu shows the qualities of the player that its model names, so its command is
     * kept, with the player of Shorts, for {@link #openAvailableQualityMenu(QualityMenu)}.
     * The command is kept only until the app closes, as the server can change the menu.
     */
    public static byte[] setShortsQuickQualityMenu(byte[] bytes) {
        try {
            if (!Settings.ADVANCED_VIDEO_QUALITY_MENU.get()
                    || !FeedVideoCardsPatch.getElementText(bytes).contains(QUICK_QUALITY_MENU_TEMPLATE)) {
                return bytes;
            }

            List<ProtoNode> element = ProtoNode.parse(bytes);
            ProtoNode command = element == null ? null : findQuickQualityMenuCommand(element);
            if (command != null && setPlayer(command.children,
                    QUICK_QUALITY_MENU_MODEL_FIELD, QUICK_QUALITY_MENU_PLAYER_FIELD)) {
                // The header shows the current quality of the player.
                setPlayer(command.children, QUALITY_LIST_HEADER_MODEL_FIELD, QUALITY_LIST_HEADER_PLAYER_FIELD);
                // The element is returned unchanged, only the copy of the command is for Shorts.
                shortsQuickQualityMenuCommand = ProtoNode.write(command.children);
                Logger.printDebug(() -> "Quick quality menu found for Shorts");
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setShortsQuickQualityMenu failure", ex);
        }
        return bytes;
    }

    /**
     * @return The innermost command that shows the quick quality menu, as a command can also show
     *         a player menu with the quality item.
     */
    @Nullable
    private static ProtoNode findQuickQualityMenuCommand(List<ProtoNode> message) {
        for (ProtoNode node : message) {
            if (node.children == null) {
                continue;
            }
            ProtoNode command = findQuickQualityMenuCommand(node.children);
            if (command != null) {
                return command;
            }
            if (showsQuickQualityMenu(node.children)) {
                return node;
            }
        }
        return null;
    }

    /**
     * @return If the command shows the quick quality menu itself.
     */
    private static boolean showsQuickQualityMenu(List<ProtoNode> command) {
        for (ProtoNode node : command) {
            if (node.children != null && node.getFieldNumber() == SHOW_SHEET_COMMAND_FIELD
                    && new String(node.getPayload(), StandardCharsets.ISO_8859_1).contains(QUICK_QUALITY_MENU_TEMPLATE)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Sets the player of the models to the player of Shorts.
     *
     * @return If a model has the field of the player.
     */
    private static boolean setPlayer(List<ProtoNode> message, int modelField, int playerField) {
        boolean found = false;
        for (ProtoNode model : ProtoNode.findMessages(message, modelField)) {
            ProtoNode player = ProtoNode.field(model.children, playerField);
            if (player != null && player.getVarint() != null) {
                player.setVarint(SHORTS_PLAYER);
                found = true;
            }
        }
        return found;
    }

    /**
     * Injection point.
     */
    public static void setQualityMenu(QualityMenu menu, Activity activity) {
        qualityMenus.put(menu, new WeakReference<>(activity));
    }

    /**
     * Injection point.
     * <p>
     * YouTube has a quality menu for each kind of player. While it knows neither a regular video nor a Short
     * to be open, a server flag can make it open a menu that never gets the qualities. The other menus
     * all have the qualities of the video that is playing.
     * <p>
     * The quality item of Shorts shows the quick quality menu with {@link #setShortsQuickQualityMenu(byte[])}
     * if a player menu of regular videos has shown it.
     *
     * @return If the menu that has the qualities, or the quick quality menu, was opened instead.
     */
    public static boolean openAvailableQualityMenu(QualityMenu menu) {
        try {
            if (!Settings.ADVANCED_VIDEO_QUALITY_MENU.get()) {
                return false;
            }

            byte[] command = shortsQuickQualityMenuCommand;
            if (command != null && ShortsPlayerState.isOpen()
                    && CommandRouterPatch.executeCommand(command, new HashMap<>())) {
                Logger.printDebug(() -> "Opening the quick quality menu of Shorts");
                return true;
            }

            if (menu.patch_isAvailable()) {
                return false;
            }

            WeakReference<Activity> activityRef = qualityMenus.get(menu);
            Activity activity = activityRef == null ? null : activityRef.get();
            for (Map.Entry<QualityMenu, WeakReference<Activity>> entry : qualityMenus.entrySet()) {
                QualityMenu otherMenu = entry.getKey();
                if (activity != null && otherMenu != null && entry.getValue().get() == activity
                        && otherMenu.patch_isAvailable()) {
                    Logger.printDebug(() -> "Opening the quality menu that has the qualities");
                    otherMenu.patch_openAdvancedQualityMenu();
                    return true;
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "openAvailableQualityMenu failure", ex);
        }
        return false;
    }

    /**
     * Injection point.
     * <p>
     * Quality menu of the player of regular videos or Shorts.
     *
     * @param original If the menu with all the qualities is opened, instead of the quick menu.
     */
    public static boolean openAdvancedQualityMenu(boolean original) {
        return original || Settings.ADVANCED_VIDEO_QUALITY_MENU.get();
    }

    /**
     * Injection point.
     *
     * @param style Style of the list of the qualities, from the server.
     */
    public static int getQualityListStyle(int style) {
        return Settings.ADVANCED_VIDEO_QUALITY_MENU.get() ? QUALITY_LIST_WITH_CURRENT_QUALITY_STYLE : style;
    }

    /**
     * Injection point.
     * <p>
     * On wide screens, such as a phone in landscape, the sheets of the player, such as the player menu
     * that opens the list of the qualities, have the maximum width of the sheets of YouTube.
     * The list of the qualities is as wide as the screen instead, so it gets the same width.
     * <p>
     * The app sets the width only when the list is shown, so the width is set again whenever the window is
     * laid out, such as when the screen rotates or the size of the app changes while the list is open.
     *
     * @param window The window of the list of the qualities.
     * @param width  Width of the window, or {@link android.view.ViewGroup.LayoutParams#MATCH_PARENT}.
     */
    public static int getQualityListMenuWidth(Window window, int width) {
        try {
            if (!Settings.ADVANCED_VIDEO_QUALITY_MENU.get()) {
                return width;
            }

            if (qualityListWindowWidths.put(window, width) == null) {
                window.getDecorView().addOnLayoutChangeListener((view, left, top, right, bottom,
                                                                 oldLeft, oldTop, oldRight, oldBottom) -> view.post(() -> {
                    Integer appWidth = qualityListWindowWidths.get(window);
                    if (appWidth == null) {
                        return;
                    }

                    WindowManager.LayoutParams attributes = window.getAttributes();
                    final int listWidth = getQualityListMenuWidth(window, appWidth);
                    if (attributes.width != listWidth) {
                        window.setLayout(listWidth, attributes.height);
                    }
                }));
            }

            Resources resources = window.getContext().getResources();
            DisplayMetrics metrics = resources.getDisplayMetrics();
            if (metrics.widthPixels / metrics.density < SHEET_MAX_WIDTH_SCREEN_WIDTH_DP) {
                return width;
            }

            final int maxWidth = resources.getDimensionPixelSize(ResourceUtils.getIdentifierOrThrow(
                    ResourceType.DIMEN, "bottom_sheet_default_max_width"));
            return width < 0 || width > maxWidth ? maxWidth : width;
        } catch (Exception ex) {
            Logger.printException(() -> "getQualityListMenuWidth failure", ex);
        }
        return width;
    }

    /**
     * Injection point.
     * <p>
     * The list of the qualities has no drag handle, unlike the other sheets of the player.
     * The handle is the one of the sheets of YouTube, with its drawable and sizes.
     * <p>
     * The handle is above the header of the current quality, inside the list, so it scrolls with the list
     * when the sheet is shorter than the list, such as in landscape.
     *
     * @param view The view of the list of the qualities.
     */
    public static void addDragHandle(View view) {
        try {
            if (!Settings.ADVANCED_VIDEO_QUALITY_MENU.get() || !(view instanceof LinearLayout list)) {
                return;
            }

            View handle = new View(view.getContext());
            handle.setBackgroundResource(ResourceUtils.getIdentifierOrThrow(
                    ResourceType.DRAWABLE, "bottom_panel_gripper"));
            // The sizes of the handle of YouTube, which are only resources since 21.28.
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(Dim.dp40, Dim.dp4);
            params.gravity = Gravity.CENTER_HORIZONTAL;
            params.topMargin = Dim.dp8;

            if (list.findViewById(ResourceUtils.getIdentifier(ResourceType.ID, "bottom_sheet_list_view"))
                    instanceof ListView listView
                    && listView.getAdapter() instanceof HeaderViewListAdapter adapter
                    && adapter.getHeadersCount() == 1) {
                View header = adapter.getView(0, null, listView);
                if (header.getParent() == null) {
                    LinearLayout headerWithHandle = new LinearLayout(view.getContext());
                    headerWithHandle.setOrientation(LinearLayout.VERTICAL);
                    headerWithHandle.addView(handle, params);
                    headerWithHandle.addView(header);

                    // The app skips exactly one header when a quality is selected, so the header is replaced.
                    // The list updates whether its headers can be selected only when a header is removed,
                    // so the header is removed after the new one is added.
                    listView.addHeaderView(headerWithHandle, adapter.getItem(0), adapter.isEnabled(0));
                    listView.removeHeaderView(header);
                    return;
                }
            }

            list.addView(handle, 0, params);
        } catch (Exception ex) {
            Logger.printException(() -> "addDragHandle failure", ex);
        }
    }
}
