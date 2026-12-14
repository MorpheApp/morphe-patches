/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6374
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.sponsorblock.ui;

import static app.morphe.extension.shared.StringRef.str;

import android.view.View;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.sponsorblock.SegmentPlaybackController;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.sponsorblock.SponsorBlockUtils;
import app.morphe.extension.youtube.videoplayer.PlayerButton;
import app.morphe.extension.youtube.videoplayer.PlayerTopButtons;
import app.morphe.extension.youtube.whitelist.ChannelWhitelistDialog;
import app.morphe.extension.youtube.whitelist.WhitelistType;

/**
 * Button at the top of the player that opens the segments of the video,
 * to vote on them or create a new one.
 */
@SuppressWarnings("unused")
public final class SponsorBlockButton {

    private SponsorBlockButton() {
    }

    /**
     * Injection point.
     */
    public static void initializeTopButton(View controlsView) {
        try {
            PlayerTopButtons.add(
                    controlsView,
                    PlayerButton.SPONSOR_BLOCK_CREATE_SEGMENT,
                    SponsorBlockButton::isButtonEnabled,
                    SponsorBlockButton::onClick,
                    v -> {
                        ChannelWhitelistDialog.show(v.getContext(), WhitelistType.SPONSOR_BLOCK);
                        return true;
                    }
            ).setContentDescription(str("morphe_sponsorblock_screen_title"));
        } catch (Exception ex) {
            Logger.printException(() -> "initializeTopButton failure", ex);
        }
    }

    private static boolean isButtonEnabled() {
        return Settings.SB_ENABLED.get() && Settings.SB_PLAYER_BUTTON.get()
                && !SegmentPlaybackController.isAdProgressTextVisible();
    }

    private static void onClick(View view) {
        if (SponsorBlockViewController.isNewSegmentLayoutVisible()) {
            SponsorBlockViewController.hideNewSegmentLayout();
        } else {
            SponsorBlockUtils.showSegmentsSheet(view.getContext());
        }
    }
}
