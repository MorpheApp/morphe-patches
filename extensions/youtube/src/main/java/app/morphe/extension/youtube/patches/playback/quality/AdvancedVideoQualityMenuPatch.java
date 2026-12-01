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

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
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
     * as the quality item is found by the quick quality menu in its buffer.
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
            } else if (node.getFieldNumber() == INNERTUBE_COMMAND_FIELD && showsQuickQualityMenu(node.children)) {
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

    private static boolean showsQuickQualityMenu(List<ProtoNode> message) {
        for (ProtoNode node : message) {
            if (node.children == null) {
                continue;
            }
            if (node.getFieldNumber() == SHOW_SHEET_COMMAND_FIELD) {
                if (new String(node.getPayload(), StandardCharsets.ISO_8859_1).contains(QUICK_QUALITY_MENU_TEMPLATE)) {
                    return true;
                }
            } else if (showsQuickQualityMenu(node.children)) {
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
}
