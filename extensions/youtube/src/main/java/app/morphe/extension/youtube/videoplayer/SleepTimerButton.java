/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6359
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.videoplayer;

import static app.morphe.extension.shared.StringRef.str;

import android.view.View;

import androidx.annotation.Nullable;

import com.google.protobuf.MessageLite;

import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.CommandRouterPatch;
import app.morphe.extension.youtube.patches.utils.ProtoNode;
import app.morphe.extension.youtube.patches.utils.ShowSheetCommand;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Opens the sleep timer sheet with the same command as the sleep timer item of the player settings menu.
 */
@SuppressWarnings("unused")
public class SleepTimerButton {

    /**
     * Interface to use the obfuscated player settings menu.
     */
    public interface PlayerSettingsMenu {
        // Method is added during patching.

        /**
         * @return Menus of the current video from the server. A menu the server did not send is null.
         */
        MessageLite[] patch_getMenus();
    }

    private static final String SLEEP_TIMER_SHEET_TEMPLATE = "sleep_timer_sheet_content.e";

    private static volatile WeakReference<PlayerSettingsMenu> settingsMenuRef = new WeakReference<>(null);

    /**
     * Last command found. The sheet is the same for all videos, and some videos have no menus,
     * such as downloaded videos that play offline.
     */
    @Nullable
    private static byte[] showSheetCommand;

    /**
     * Injection point.
     */
    public static void setPlayerSettingsMenu(PlayerSettingsMenu menu) {
        settingsMenuRef = new WeakReference<>(menu);
    }

    /**
     * Injection point.
     */
    public static void initializeTopButton(View controlsView) {
        try {
            PlayerTopButtons.add(
                    controlsView,
                    PlayerButton.SLEEP_TIMER,
                    Settings.SLEEP_TIMER_BUTTON::get,
                    view -> openSleepTimer(),
                    null
            );
        } catch (Exception ex) {
            Logger.printException(() -> "initializeTopButton failure", ex);
        }
    }

    private static void openSleepTimer() {
        try {
            byte[] command = findShowSheetCommand();
            if (command != null) {
                showSheetCommand = command;
            }

            if (showSheetCommand == null) {
                Utils.showToastShort(str("morphe_sleep_timer_button_not_available_toast"));
            } else if (!CommandRouterPatch.executeCommand(showSheetCommand, new HashMap<>())) {
                Logger.printDebug(() -> "No command router of a shown activity");
            }
        } catch (Exception ex) {
            Logger.printException(() -> "openSleepTimer failure", ex);
        }
    }

    @Nullable
    private static byte[] findShowSheetCommand() throws Exception {
        PlayerSettingsMenu settingsMenu = settingsMenuRef.get();
        if (settingsMenu == null) {
            return null;
        }

        for (MessageLite menu : settingsMenu.patch_getMenus()) {
            if (menu == null) {
                continue;
            }

            byte[] bytes = menu.toByteArray();
            if (!new String(bytes, StandardCharsets.ISO_8859_1).contains(SLEEP_TIMER_SHEET_TEMPLATE)) {
                continue;
            }

            List<ProtoNode> message = ProtoNode.parse(bytes);
            ProtoNode command = message == null
                    ? null
                    : ShowSheetCommand.find(message, SLEEP_TIMER_SHEET_TEMPLATE);
            if (command != null) {
                return ProtoNode.write(command.children);
            }
        }

        Logger.printDebug(() -> "Player settings menus have no sleep timer");
        return null;
    }
}
