/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6548
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.musiclinks;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;

import app.morphe.extension.music.patches.musiclinks.MusicServiceLinks.Service;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

/**
 * Opened by the button of the system share sheet. Asks for the music service to copy the link of,
 * without a layout of its own, and closes with the dialog.
 */
@SuppressWarnings("unused")
public final class ShareMusicServiceLinkActivity extends Activity {

    private static final String EXTRA_VIDEO_ID = "morphe_video_id";

    @Nullable
    private CustomDialog dialog;

    static Intent createIntent(Context context, String videoId) {
        return new Intent(context, ShareMusicServiceLinkActivity.class).putExtra(EXTRA_VIDEO_ID, videoId);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        String videoId = getIntent().getStringExtra(EXTRA_VIDEO_ID);
        if (videoId == null) {
            finish();
            return;
        }

        dialog = new CustomDialog.Builder(this)
                .setTitle(str("morphe_music_share_music_service_link_title"))
                .setCancelButton()
                .build();
        for (Service service : Service.values()) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Dim.dp36);
            params.bottomMargin = Dim.dp8;
            dialog.addContent(CustomDialog.createButton(this, service.displayName, () -> {
                dialog.dismiss();
                copyLink(service, videoId);
            }), params);
        }
        dialog.getDialog().setOnDismissListener(d -> finish());
        dialog.show();
    }

    @Override
    protected void onDestroy() {
        // Still open if the activity is recreated, such as when the screen rotates. The listener is
        // removed first, as it would also finish the new activity.
        if (dialog != null) {
            dialog.getDialog().setOnDismissListener(null);
            dialog.dismiss();
        }
        super.onDestroy();
    }

    private static void copyLink(Service service, String videoId) {
        Utils.runOnBackgroundThread(() -> {
            String link = null;
            try {
                link = MusicServiceLinks.findLink(service, videoId);
            } catch (Exception ex) {
                Logger.printInfo(() -> "Could not find the " + service.displayName + " link of: " + videoId, ex);
            }

            String finalLink = link;
            Utils.runOnMainThread(() -> {
                if (finalLink == null) {
                    Utils.showToastShort(str("morphe_music_share_music_service_link_not_found", service.displayName));
                    return;
                }
                Logger.printDebug(() -> "Copied " + finalLink);
                Utils.setClipboard(finalLink);
                Utils.showToastShort(str("morphe_music_share_music_service_link_copied", service.displayName));
            });
        });
    }
}
