/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5134
 * https://github.com/MorpheApp/morphe-patches/pull/6591
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.holdgesture;

import static app.morphe.extension.shared.StringRef.str;

import android.view.View;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.utils.StringLists;
import app.morphe.extension.youtube.patches.LoopVideoPatch;
import app.morphe.extension.youtube.patches.SaveToWatchLaterPatch;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.captions.TranscriptSearchPatch;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.videoplayer.CopyVideoLinkButton;
import app.morphe.extension.youtube.videoplayer.LoopVideoButton;

/**
 * What an item of the launcher does with the video that plays.
 * The names are the values of the setting that puts actions into the launcher.
 */
public enum LauncherAction {
    /** Keeps touches from the app until the screen is unlocked again. */
    SCREEN_LOCK,
    LOOP,
    /** Saves the picture of the video as an image. */
    SCREENSHOT,
    WATCH_LATER,
    /** Copies a link that opens the video at the time of now. */
    TIMESTAMP_URL,
    /** Opens the search in the transcript of the video. */
    TRANSCRIPT_SEARCH;

    /** What an action needs from the player. */
    interface Host {
        void lockScreen();

        /** A view inside the player, if there is a player. */
        @Nullable
        View playerView();

        /** Shows that a picture of the video was taken. */
        void flashShutter();
    }

    /**
     * @return False if the patch that the action belongs to was not used on the app.
     */
    public boolean isAvailable() {
        return switch (this) {
            case LOOP -> LoopVideoPatch.isPatchIncluded();
            case WATCH_LATER -> SaveToWatchLaterPatch.isPatchIncluded();
            case TRANSCRIPT_SEARCH -> TranscriptSearchPatch.isPatchIncluded() && TranscriptSearchPatch.isEnabled();
            default -> true;
        };
    }

    /**
     * @return Whether the action is something that is switched on now, and running it switches it off.
     */
    boolean isOn() {
        return this == LOOP && Settings.LOOP_VIDEO.get();
    }

    /**
     * @return The actions of the setting, each one once, without those of patches that were not
     *         used on the app.
     */
    public static List<LauncherAction> fromSettings() {
        List<LauncherAction> actions = new ArrayList<>();
        for (String name : StringLists.splitDistinct(Settings.HOLD_GESTURE_LAUNCHER_ACTIONS.get(), ",")) {
            try {
                final LauncherAction action = valueOf(name);
                if (action.isAvailable()) {
                    actions.add(action);
                }
            } catch (IllegalArgumentException ex) {
                // An action of a newer or older version of the patches.
            }
        }
        return actions;
    }

    /** Names the action in the settings. */
    public String title() {
        return str(switch (this) {
            case SCREEN_LOCK -> "morphe_hold_gesture_launcher_action_screen_lock";
            case LOOP -> "morphe_hold_gesture_launcher_action_loop";
            case SCREENSHOT -> "morphe_hold_gesture_launcher_action_screenshot";
            case WATCH_LATER -> "morphe_save_to_watch_later_title";
            case TIMESTAMP_URL -> "morphe_hold_gesture_launcher_action_timestamp_url";
            case TRANSCRIPT_SEARCH -> "morphe_transcript_search_menu_title";
        });
    }

    /** Says what running the action does now. */
    String label() {
        return isOn() ? str("morphe_hold_gesture_launcher_action_loop_off") : title();
    }

    void run(Host host) {
        switch (this) {
            case SCREEN_LOCK -> host.lockScreen();
            case LOOP -> LoopVideoButton.toggleLoop();
            case SCREENSHOT -> VideoFrameSaver.save(host.playerView(), host::flashShutter);
            case WATCH_LATER -> SaveToWatchLaterPatch.saveVideo(VideoInformation.getVideoId());
            case TIMESTAMP_URL -> CopyVideoLinkButton.copyLink(true);
            case TRANSCRIPT_SEARCH -> TranscriptSearchPatch.openSearch();
        }
    }
}
