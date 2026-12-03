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
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.youtube.patches.utils.FeedVideoCardsPatch;
import app.morphe.extension.youtube.patches.utils.ProtoNode;
import app.morphe.extension.youtube.settings.Settings;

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

    private static final int INNERTUBE_COMMAND_FIELD = 169495254;
    private static final int COMMAND_TRACKING_FIELD = 2;
    private static final int SHOW_SHEET_COMMAND_FIELD = 443434441;
    private static final int ELEMENTS_COMMAND_FIELD = 204158123;
    private static final int SERIAL_COMMAND_FIELD = 170382656;
    private static final int SERIAL_COMMAND_COMMANDS_FIELD = 1;
    private static final int HIDE_SHEET_COMMAND_FIELD = 225399221;
    private static final int HIDE_SHEET_ENABLED_FIELD = 1;
    /**
     * Opens the quality menu of the player that is open, a Short or a regular video.
     */
    private static final int VIDEO_QUALITY_PICKER_ENDPOINT_FIELD = 77611383;
    /**
     * A field that the app does not have, see {@link #replaceQuickQualityMenu(List)}.
     */
    private static final int REPLACED_COMMAND_FIELD = 1;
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
     * Injection point.
     * <p>
     * The quality item of the player menu of regular videos and Shorts has the command that shows the quick
     * quality menu. The list of the qualities is a menu of that menu, so the item opens the quality menu
     * of the player instead, which shows the list with {@link #openAdvancedQualityMenu(boolean)}.
     */
    public static byte[] openQualityMenuOfPlayer(byte[] bytes) {
        try {
            if (!Settings.ADVANCED_VIDEO_QUALITY_MENU.get()
                    || !FeedVideoCardsPatch.getElementText(bytes).contains(QUICK_QUALITY_MENU_TEMPLATE)) {
                return bytes;
            }

            List<ProtoNode> element = ProtoNode.parse(bytes);
            if (element != null && replaceQuickQualityMenu(element)) {
                Logger.printDebug(() -> "Replaced the quick quality menu");
                return ProtoNode.write(element);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "openQualityMenuOfPlayer failure", ex);
        }
        return bytes;
    }

    /**
     * Replaces the innermost commands that show the quick quality menu, as a command can also show
     * a player menu with the quality item. The replaced command is kept in the new command,
     * as the quality item is found by the quick quality menu in its buffer. Only the command that shows
     * the menu is replaced, as the commands that hold it close the player menu of regular videos.
     *
     * @return If a command was replaced.
     */
    static boolean replaceQuickQualityMenu(List<ProtoNode> message) throws IOException {
        boolean replaced = false;
        for (ProtoNode node : message) {
            if (node.children == null) {
                continue;
            }
            if (replaceQuickQualityMenu(node.children)) {
                replaced = true;
            } else if (showsQuickQualityMenu(node.children)) {
                ProtoNode tracking = ProtoNode.field(node.children, COMMAND_TRACKING_FIELD);
                byte[] openMenu = ProtoNode.encodeMessage(INNERTUBE_COMMAND_FIELD,
                        ProtoNode.encodeMessage(VIDEO_QUALITY_PICKER_ENDPOINT_FIELD,
                                ProtoNode.encodeMessage(REPLACED_COMMAND_FIELD, node.getPayload())));
                byte[] hidePlayerMenu = ProtoNode.encodeMessage(HIDE_SHEET_COMMAND_FIELD,
                        ProtoNode.encode(output -> output.writeBool(HIDE_SHEET_ENABLED_FIELD, true)));
                byte[] commands = ProtoNode.encodeMessage(ELEMENTS_COMMAND_FIELD,
                        ProtoNode.encodeMessage(SERIAL_COMMAND_FIELD, ProtoNode.concat(
                                ProtoNode.encodeMessage(SERIAL_COMMAND_COMMANDS_FIELD, hidePlayerMenu),
                                ProtoNode.encodeMessage(SERIAL_COMMAND_COMMANDS_FIELD, openMenu))));
                node.setPayload(tracking == null
                        ? commands
                        : ProtoNode.concat(
                                ProtoNode.encodeMessage(COMMAND_TRACKING_FIELD, tracking.getPayload()), commands));
                replaced = true;
            }
        }
        return replaced;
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
     *
     * @return If the menu that has the qualities was opened instead.
     */
    public static boolean openAvailableQualityMenu(QualityMenu menu) {
        try {
            if (!Settings.ADVANCED_VIDEO_QUALITY_MENU.get() || menu.patch_isAvailable()) {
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
     *
     * @param view The view of the list of the qualities.
     */
    public static void addDragHandle(View view) {
        try {
            if (!Settings.ADVANCED_VIDEO_QUALITY_MENU.get() || !(view instanceof LinearLayout list)) {
                return;
            }

            Resources resources = view.getResources();
            View handle = new View(view.getContext());
            handle.setBackgroundResource(ResourceUtils.getIdentifierOrThrow(
                    ResourceType.DRAWABLE, "bottom_panel_gripper"));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    resources.getDimensionPixelSize(ResourceUtils.getIdentifierOrThrow(
                            ResourceType.DIMEN, "yt_sys_measurement_size_hero")),
                    resources.getDimensionPixelSize(ResourceUtils.getIdentifierOrThrow(
                            ResourceType.DIMEN, "yt_sys_measurement_size_min")));
            params.gravity = Gravity.CENTER_HORIZONTAL;
            params.topMargin = resources.getDimensionPixelSize(ResourceUtils.getIdentifierOrThrow(
                    ResourceType.DIMEN, "yt_sys_measurement_size_mini"));
            list.addView(handle, 0, params);
        } catch (Exception ex) {
            Logger.printException(() -> "addDragHandle failure", ex);
        }
    }
}
