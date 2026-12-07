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
import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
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
    private final Application.ActivityLifecycleCallbacks lifecycle = new Application.ActivityLifecycleCallbacks() {
        public void onActivityDestroyed(Activity activity) {
            if (activity == host) close();
        }
        public void onActivityCreated(Activity activity, Bundle state) {}
        public void onActivityStarted(Activity activity) {}
        public void onActivityResumed(Activity activity) {}
        public void onActivityPaused(Activity activity) {}
        public void onActivityStopped(Activity activity) {}
        public void onActivitySaveInstanceState(Activity activity, Bundle state) {}
    };
    @Nullable
    private FutureTask<Void> communityLoad;
    @Nullable
    private Dialog communityLoadingDialog;
    private boolean closed;

    static boolean openCommunity(Context context) {
        var capture = NekoCapPlayback.session();
        if (capture == null) {
            message("morphe_community_captions_no_video");
            return false;
        }
        Activity host = findActivity(context);
        if (host == null || host.isFinishing() || host.isDestroyed()) return false;
        NekoCap.observe(capture.video());
        var panel = new NekoCapPanel(context, host, capture);
        try {
            host.getApplication().registerActivityLifecycleCallbacks(panel.lifecycle);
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
    }

    @Nullable
    private static Activity findActivity(Context context) {
        while (context instanceof ContextWrapper wrapper) {
            if (context instanceof Activity activity) return activity;
            context = wrapper.getBaseContext();
        }
        return null;
    }

    private boolean hostUnavailable() {
        return host.isFinishing() || host.isDestroyed();
    }

    private void showCommunityTracks() {
        if (!NekoCapPlayback.owns(communitySession)) {
            done("morphe_community_captions_no_video");
            return;
        }
        var tracks = NekoCap.tracks(communitySession.video());
        var active = NekoCapPlayback.currentTrack(communitySession);
        if (tracks.isEmpty() && active == null) {
            done("morphe_community_captions_no_tracks");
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
        if (active != null) {
            addPanelButton(panel, CustomDialog.createButton(context, str("morphe_community_captions_off"), () -> {
                NekoCapPlayback.disable(communitySession);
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
        var scroll = new ScrollView(context);
        scroll.addView(panel);
        var dialog = new CustomDialog.Builder(context)
                .setTitle(title)
                .addContent(scroll, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, 1))
                .setCancelButton(this::close)
                .build().getDialog();
        if (dialog.getWindow() != null) {
            Utils.setDialogWindowParameters(dialog.getWindow(), Gravity.BOTTOM, 0, 96, false);
        }
        dialog.setOnCancelListener(ignored -> close());
        return dialog;
    }

    private void loadCommunity(NekoCap.Track track) {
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
                var loaded = NekoCap.load(communitySession.video(), track);
                if (Thread.currentThread().isInterrupted()) return null;
                var cues = loaded.plain() == null ? null : loaded.plain().timeline();
                var ass = loaded.ass() == null ? null : NekoCapAssLayer.open(loaded.ass());
                NekoCap.trace(ass == null ? "plain-parsed" : "ass-parsed");
                Utils.runOnMainThread(() -> {
                    if (closed || hostUnavailable() || communityLoad.isCancelled()) {
                        if (ass != null) Utils.runOnBackgroundThread(ass::close);
                        close();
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
                    Utils.runOnMainThread(() -> NekoCapPanel.this.done("morphe_community_captions_error"));
                }
            }
        };
        NekoCap.startLoad(communityLoad, communitySession.video());
    }

    private void close() {
        if (closed) return;
        closed = true;
        host.getApplication().unregisterActivityLifecycleCallbacks(lifecycle);
        if (communityLoad != null) communityLoad.cancel(true);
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
