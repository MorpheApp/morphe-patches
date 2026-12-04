/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.FutureTask;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

/** Displays community tracks for the current playback session. */
public final class NekoCapActivity extends Activity {
    private static final String TOKEN = "token";
    private static int generation;
    private static NekoCapPlayback.Session pendingCommunity;
    private NekoCapPlayback.Session communitySession;
    private int token;
    private FutureTask<Void> communityLoad;
    private Dialog communityLoadingDialog;

    static boolean openCommunity(Context context) {
        var capture = NekoCapPlayback.session();
        if (capture == null) {
            message("morphe_community_captions_no_video");
            return false;
        }
        NekoCap.observe(capture.video());
        int next;
        synchronized (NekoCapActivity.class) {
            pendingCommunity = capture;
            next = ++generation;
        }
        try {
            context.startActivity(new Intent(context, NekoCapActivity.class).putExtra(TOKEN, next));
            return true;
        } catch (RuntimeException ex) {
            Logger.printInfo(() -> "Could not open community captions", ex);
            synchronized (NekoCapActivity.class) {
                if (generation == next) pendingCommunity = null;
            }
            message("morphe_community_captions_error");
            return false;
        }
    }

    @Override
    protected void onCreate(@Nullable Bundle state) {
        super.onCreate(state);
        token = getIntent().getIntExtra(TOKEN, 0);
        synchronized (NekoCapActivity.class) {
            communitySession = token == generation ? pendingCommunity : null;
        }
        if (!NekoCapPlayback.owns(communitySession)) done("morphe_community_captions_no_video");
        else showCommunityTracks();
    }

    private void showCommunityTracks() {
        var tracks = NekoCap.tracks(communitySession.video());
        var active = NekoCapPlayback.currentTrack(communitySession);
        if (tracks.isEmpty() && active == null) {
            done("morphe_community_captions_no_tracks");
            return;
        }
        var panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        var dialog = panelDialog(panel, str("morphe_community_captions_provider"));
        if (active != null) {
            addPanelButton(panel, CustomDialog.createButton(this, str("morphe_community_captions_off"), () -> {
                NekoCapPlayback.disable(communitySession);
                dialog.dismiss();
                finish();
            }));
        }
        for (var track : tracks) {
            boolean selected = active != null && active.id().equals(track.id());
            String label = trackLabel(track);
            Runnable choose = () -> {
                if (selected) finish();
                else loadCommunity(track);
                dialog.dismiss();
            };
            var button = selected
                    ? CustomDialog.createAccentButton(this, str("morphe_community_captions_selected", label), choose)
                    : CustomDialog.createButton(this, label, choose);
            button.setSelected(selected);
            addPanelButton(panel, button);
        }
        dialog.show();
    }

    private static void addPanelButton(LinearLayout panel, Button button) {
        button.setSingleLine(false);
        button.setMinHeight(Dim.dp48);
        button.setPaddingRelative(Dim.dp(12), Dim.dp8, Dim.dp(12), Dim.dp8);
        var params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = Dim.dp8;
        panel.addView(button, params);
    }

    static String trackLanguage(NekoCap.Track track) {
        var language = Locale.forLanguageTag(track.language().replace('_', '-'));
        return language.getLanguage().isEmpty() ? track.language() : language.getDisplayName();
    }

    private static String trackLabel(NekoCap.Track track) {
        String author = track.author().isEmpty() ? str("morphe_community_captions_unknown_author") : track.author();
        return str("morphe_community_captions_track", trackLanguage(track), author,
                str(track.verified() ? "morphe_community_captions_verified" : "morphe_community_captions_unverified"),
                track.likes());
    }

    private Dialog panelDialog(LinearLayout panel, String title) {
        var scroll = new ScrollView(this);
        scroll.addView(panel);
        var dialog = new CustomDialog.Builder(this)
                .setTitle(title)
                .addContent(scroll, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, 1))
                .setCancelButton(this::finish)
                .build().getDialog();
        if (dialog.getWindow() != null) {
            Utils.setDialogWindowParameters(dialog.getWindow(), Gravity.BOTTOM, 0, 96, false);
        }
        dialog.setOnCancelListener(ignored -> finish());
        return dialog;
    }

    private void loadCommunity(NekoCap.Track track) {
        if (!NekoCapPlayback.owns(communitySession)) {
            NekoCap.trace("session-before-load");
            done("morphe_community_captions_no_video");
            return;
        }
        var panel = new LinearLayout(this);
        var message = new TextView(this);
        message.setText(str("morphe_community_captions_loading"));
        message.setTextColor(ThemeUtils.getDialogTextColor());
        panel.addView(message);
        communityLoadingDialog = panelDialog(panel, str("morphe_community_captions_provider"));
        communityLoadingDialog.show();
        communityLoad = new FutureTask<>(() -> {
            try {
                var loaded = NekoCap.load(communitySession.video(), track);
                if (Thread.currentThread().isInterrupted()) return null;
                var cues = loaded.plain() == null ? null : loaded.plain().timeline();
                var ass = loaded.ass() == null ? null : NekoCapAssLayer.open(getApplicationContext(), loaded.ass());
                NekoCap.trace(ass == null ? "plain-parsed" : "ass-parsed");
                Utils.runOnMainThread(() -> {
                    if (isFinishing() || isDestroyed() || communityLoad.isCancelled()) {
                        if (ass != null) Utils.runOnBackgroundThread(ass::close);
                        return;
                    }
                    if (NekoCapPlayback.enable(communitySession, track, cues, ass)) {
                        NekoCap.trace("independent-timeline-applied");
                        done("morphe_community_captions_ready");
                    } else {
                        NekoCap.trace("independent-session-rejected");
                        done("morphe_community_captions_no_video");
                    }
                });
            } catch (NekoCap.LoadRejected ex) {
                NekoCap.trace("rejected=" + ex.reason);
                String messageKey = ex.reason == NekoCap.Rejection.RAW_FORMAT
                        ? "morphe_community_captions_raw_format" : "morphe_community_captions_error";
                Utils.runOnMainThread(() -> done(messageKey));
            } catch (IOException | org.json.JSONException ex) {
                Logger.printInfo(() -> "Could not load community captions", ex);
                NekoCap.trace(ex instanceof IOException ? "transport" : "parse-schema");
                Utils.runOnMainThread(() -> done("morphe_community_captions_error"));
            }
            return null;
        }) {
            @Override
            protected void done() {
                NekoCap.clearLoad(this);
                if (isCancelled()) {
                    NekoCap.trace("cancelled");
                    Utils.runOnMainThread(() -> NekoCapActivity.this.done("morphe_community_captions_error"));
                }
            }
        };
        NekoCap.startLoad(communityLoad, communitySession.video());
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (communityLoadingDialog != null) communityLoadingDialog.dismiss();
        if (communityLoad != null) communityLoad.cancel(true);
    }

    @Override
    public void finish() {
        synchronized (NekoCapActivity.class) {
            if (token == generation) {
                pendingCommunity = null;
            }
        }
        super.finish();
    }

    private void done(String message) {
        if (isFinishing() || isDestroyed()) return;
        message(message);
        finish();
    }

    private static void message(String key) { Utils.showToastShort(str(key)); }
}
