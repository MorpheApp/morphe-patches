/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4840
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.dearrow;

import static app.morphe.extension.shared.StringRef.str;

import android.view.View;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.videoplayer.PlayerButton;
import app.morphe.extension.youtube.videoplayer.PlayerIcons;
import app.morphe.extension.youtube.videoplayer.PlayerTopButtons;

/**
 * Button at the top of the player that opens the DeArrow titles and thumbnails of the video,
 * to vote on them or submit new ones.
 */
@SuppressWarnings("unused")
public final class DeArrowVoteButton {

    private DeArrowVoteButton() {
    }

    /**
     * Injection point.
     */
    public static void initializeTopButton(View controlsView) {
        try {
            PlayerTopButtons.add(
                    controlsView,
                    PlayerButton.DEARROW_VOTE,
                    PlayerIcons.id("morphe_yt_dearrow"),
                    Settings.DEARROW_VOTE_BUTTON::get,
                    DeArrowVoteButton::showDialog,
                    null
            ).setContentDescription(str("morphe_dearrow_vote_title"));
        } catch (Exception ex) {
            Logger.printException(() -> "initializeTopButton failure", ex);
        }
    }

    private static void showDialog(View view) {
        try {
            DeArrowVoteDialog.show(view);
        } catch (Exception ex) {
            Logger.printException(() -> "showDialog failure", ex);
        }
    }
}
