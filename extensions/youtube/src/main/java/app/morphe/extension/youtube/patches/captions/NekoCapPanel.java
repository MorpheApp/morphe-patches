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
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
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
import app.morphe.extension.shared.utils.ActivityUtils;

/**
 * Displays community tracks for the current playback session, as dialogs over the current activity.
 * An activity of its own would need a manifest entry, and root installs that mount the patched app
 * keep the original manifest.
 */
final class NekoCapPanel {
    private final Context context;
    private final Activity host;
    private final NekoCapPlayback.Session communitySession;
    @Nullable
    private Dialog communityTracksDialog;
    private final CaptionDialogs lifecycle;
    @Nullable
    private FutureTask<Void> communityLoad;
    @Nullable
    private Dialog communityLoadingDialog;
    private boolean closed;

    static boolean openCommunity(Context context, @Nullable NekoCapPlayback.Session capture) {
        if (!NekoCapPlayback.owns(capture)) {
            message("morphe_community_captions_no_video");
            return false;
        }
        Activity host = Utils.findActivity(context);
        if (!ActivityUtils.isActive(host)) return false;
        NekoCap.observe(capture.video());
        if (!NekoCapPlayback.isActive(capture) && NekoCap.retry(capture)) {
            message("morphe_community_captions_checking");
            return true;
        }
        var panel = new NekoCapPanel(context, host, capture);
        try {
            panel.showCommunityTracks();
            return true;
        } catch (RuntimeException ex) {
            panel.close();
            Logger.printInfo(() -> "Could not open community captions", ex);
            message("morphe_community_captions_error");
            return false;
        }
    }

    private NekoCapPanel(Context context, Activity host, NekoCapPlayback.Session communitySession) {
        this.context = context;
        this.host = host;
        this.communitySession = communitySession;
        lifecycle = new CaptionDialogs(host, this::close);
    }

    private boolean hostUnavailable() {
        return !ActivityUtils.isActive(host);
    }

    private void showCommunityTracks() {
        var choice = NekoCap.choice();
        if (!communitySession.equals(choice.session())) {
            done("morphe_community_captions_no_video");
            return;
        }
        var tracks = choice.tracks();
        var active = choice.track();
        if (tracks.isEmpty() && active == null) {
            done(choice.label());
            return;
        }
        var panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        var dialog = panelDialog(panel, str("morphe_community_captions_provider"));
        communityTracksDialog = dialog;
        dialog.setOnDismissListener(ignored -> {
            communityTracksDialog = null;
            if (communityLoadingDialog == null) close();
        });
        if (choice.availability() == NekoCap.Availability.FAILED) {
            addPanelButton(panel, CustomDialog.createButton(context, str("morphe_community_captions_retry"), () -> {
                if (NekoCap.retry(communitySession)) message("morphe_community_captions_checking");
                dialog.dismiss();
            }));
        }
        if (active != null) {
            addPanelButton(panel, CustomDialog.createButton(context, str("morphe_community_captions_off"), () -> {
                NekoCap.disable(communitySession);
                dialog.dismiss();
                close();
            }));
        }
        for (var track : tracks) {
            boolean selected = active != null && active.id().equals(track.id());
            String label = trackLabel(track);
            Runnable choose = () -> {
                if (selected) close();
                else loadCommunity(track);
                dialog.dismiss();
            };
            var button = selected
                    ? CustomDialog.createAccentButton(context, str("morphe_community_captions_selected", label), choose)
                    : CustomDialog.createButton(context, label, choose);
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
        var dialog = new CustomDialog.Builder(context)
                .setTitle(title)
                .addScrollableContent(panel)
                .setCancelButton(this::close)
                .build().getDialog();
        if (dialog.getWindow() != null) {
            Utils.setDialogWindowParameters(dialog.getWindow(), Gravity.BOTTOM, 0, 96, false);
        }
        dialog.setOnCancelListener(ignored -> close());
        return dialog;
    }

    private void loadCommunity(NekoCap.Track track) {
        if (closed || communityLoad != null) return;
        if (hostUnavailable() || !NekoCapPlayback.owns(communitySession)) {
            NekoCap.trace("session-before-load");
            done("morphe_community_captions_no_video");
            return;
        }
        var panel = new LinearLayout(context);
        var message = new TextView(context);
        message.setText(str("morphe_community_captions_loading"));
        message.setTextColor(ThemeUtils.getDialogTextColor());
        panel.addView(message);
        communityLoadingDialog = panelDialog(panel, str("morphe_community_captions_provider"));
        communityLoadingDialog.setOnDismissListener(ignored -> close());
        communityLoadingDialog.show();
        communityLoad = new FutureTask<>(() -> {
            try {
                var loaded = NekoCap.load(communitySession, track);
                if (Thread.currentThread().isInterrupted()) return null;
                var ass = loaded.ass() == null ? null : NekoCapAssLayer.open(loaded.ass().script());
                NekoCap.trace(ass == null ? "plain-parsed" : "ass-parsed");
                Utils.runOnMainThread(() -> {
                    if (!closed && !hostUnavailable()
                            && NekoCapPlayback.enable(communityLoad, communitySession, track, loaded.plain(), ass)) {
                        NekoCap.trace("independent-timeline-applied");
                        done(loaded.ass() != null && loaded.ass().shortTerminator()
                                ? "morphe_community_captions_short_end" : "morphe_community_captions_ready");
                    } else {
                        if (ass != null) Utils.runOnBackgroundThread(ass::close);
                        close();
                    }
                });
            } catch (NekoCap.LoadRejected ex) {
                NekoCap.trace("rejected=" + ex.reason);
                String messageKey = ex.reason == NekoCap.Rejection.RAW_FORMAT
                        ? "morphe_community_captions_raw_format" : "morphe_community_captions_error";
                Utils.runOnMainThread(() -> finishFailure(messageKey));
            } catch (Exception ex) {
                Logger.printInfo(() -> "Could not load community captions: " + ex.getClass().getSimpleName());
                NekoCap.trace(ex instanceof IOException ? "transport" : "parse-schema");
                Utils.runOnMainThread(() -> finishFailure("morphe_community_captions_error"));
            }
            return null;
        }) {
            @Override
            protected void done() {
                if (isCancelled()) {
                    NekoCap.clearLoad(this);
                    NekoCap.trace("cancelled");
                    Utils.runOnMainThread(NekoCapPanel.this::close);
                }
            }
        };
        NekoCap.startLoad(communityLoad, communitySession);
    }

    private void finishFailure(String message) {
        if (NekoCap.finishLoad(communityLoad, communitySession) && !hostUnavailable()) done(message);
        else close();
    }

    private void close() {
        if (closed) return;
        closed = true;
        lifecycle.release();
        if (communityLoad != null) {
            communityLoad.cancel(true);
            NekoCap.clearLoad(communityLoad);
        }
        if (communityTracksDialog != null) communityTracksDialog.dismiss();
        if (communityLoadingDialog != null) communityLoadingDialog.dismiss();
    }

    private void done(String message) {
        if (closed) return;
        if (!hostUnavailable()) message(message);
        close();
    }

    private static void message(String key) { Utils.showToastShort(str(key)); }
}
