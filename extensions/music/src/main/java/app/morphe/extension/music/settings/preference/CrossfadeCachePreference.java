/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.text.format.Formatter;
import android.preference.Preference;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;

import app.morphe.extension.music.patches.crossfade.FeatureStore;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.CustomDialog;

/**
 * Shows the space the song analysis takes, and clears it on tap.
 */
@SuppressWarnings({"unused", "deprecation"})
public final class CrossfadeCachePreference extends Preference {
    private static final long WATCH_MS = 1000;

    private boolean loading;
    /** {@link FeatureStore#changes()} of the shown size. */
    private int seen = -1;
    /** Row that is on screen, which checks for changes until it is gone. */
    @Nullable
    private View watched;
    private long songs = -1;
    private long bytes;

    public CrossfadeCachePreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onBindView(View view) {
        super.onBindView(view);
        if (songs < 0) refresh();
        if (watched != view) {
            watched = view;
            view.postDelayed(() -> watch(view), WATCH_MS);
        }
    }

    private void watch(View view) {
        if (watched != view) return;
        if (!view.isAttachedToWindow()) {
            watched = null;
            return;
        }
        if (songs >= 0 && FeatureStore.changes() != seen) refresh();
        view.postDelayed(() -> watch(view), WATCH_MS);
    }

    private void refresh() {
        if (loading) return;
        loading = true;
        // only the first load shows it, later ones keep the summary
        if (songs < 0) setSummary(str("morphe_music_crossfade_cache_loading"));
        int changes = FeatureStore.changes();
        Utils.runOnBackgroundThread(() -> {
            long[] usage = FeatureStore.usage();
            Utils.runOnMainThread(() -> {
                loading = false;
                seen = changes;
                songs = usage[0];
                bytes = usage[1];
                setSummary(summary());
            });
        });
    }

    private String summary() {
        if (songs == 0) return str("morphe_music_crossfade_cache_empty");
        String size = Formatter.formatShortFileSize(getContext(), bytes);
        return songs == 1
                ? str("morphe_music_crossfade_cache_summary_one", size)
                : str("morphe_music_crossfade_cache_summary", size, songs);
    }

    @Override
    protected void onClick() {
        if (loading || songs < 0) return;
        if (songs == 0) {
            Utils.showToastShort(str("morphe_music_crossfade_cache_empty"));
            return;
        }
        new CustomDialog.Builder(getContext())
                .setTitle(str("morphe_music_crossfade_cache_clear_title"))
                .setMessage(str("morphe_music_crossfade_cache_clear_message", summary()))
                .setOkButton(str("morphe_settings_clear"), () -> Utils.runOnBackgroundThread(() -> {
                    FeatureStore.clear();
                    Utils.runOnMainThread(() -> {
                        Utils.showToastShort(str("morphe_music_crossfade_cache_cleared_toast"));
                        songs = -1;
                        refresh();
                    });
                }))
                .setCancelButton()
                .show();
    }
}
