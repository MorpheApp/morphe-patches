/*
 * Copyright 2026 Morphe.
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import android.app.AlertDialog;
import android.content.Context;
import android.preference.Preference;
import android.preference.PreferenceManager;
import android.text.format.Formatter;
import android.util.AttributeSet;

import app.morphe.extension.music.patches.SmartVideoCache;
import app.morphe.extension.shared.Utils;

import static app.morphe.extension.shared.StringRef.str;

/** Displays and clears the verified Audio/Video links stored on this device. */
@SuppressWarnings({"unused", "deprecation"})
public final class SmartVideoCachePreference extends Preference {
    private int refresh;
    private boolean deleting;

    public SmartVideoCachePreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        setPersistent(false);
    }

    @Override
    protected void onAttachedToHierarchy(PreferenceManager preferenceManager) {
        super.onAttachedToHierarchy(preferenceManager);
        refreshSummary();
    }

    private void refreshSummary() {
        int request = ++refresh;
        Context context = getContext().getApplicationContext();
        try {
            Utils.runOnBackgroundThread(() -> {
                SmartVideoCache.Stats stats = SmartVideoCache.stats(context);
                Utils.runOnMainThread(() -> {
                    if (refresh != request || deleting) return;
                    if (stats == null) {
                        setSummary(str("morphe_music_smart_video_cache_error"));
                    } else {
                        setSummary(str("morphe_music_smart_video_cache_stats", stats.links(),
                                Formatter.formatFileSize(context, stats.bytes())));
                    }
                });
            });
        } catch (RuntimeException ex) {
            setSummary(str("morphe_music_smart_video_cache_error"));
        }
    }

    @Override
    protected void onClick() {
        if (deleting) return;
        new AlertDialog.Builder(getContext())
                .setTitle(str("morphe_music_smart_video_cache_clear_title"))
                .setMessage(str("morphe_music_smart_video_cache_clear_message"))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(str("morphe_music_smart_video_cache_clear_action"), (dialog, which) -> clear())
                .show();
    }

    private void clear() {
        if (!SmartVideoCache.beginClear()) return;
        deleting = true;
        ++refresh;
        Context context = getContext().getApplicationContext();
        try {
            Utils.runOnBackgroundThread(() -> {
                boolean cleared;
                try {
                    cleared = SmartVideoCache.clear(context);
                } finally {
                    SmartVideoCache.endClear();
                }
                Utils.runOnMainThread(() -> {
                    deleting = false;
                    if (cleared) refreshSummary();
                    else setSummary(str("morphe_music_smart_video_cache_error"));
                });
            });
        } catch (RuntimeException ex) {
            SmartVideoCache.endClear();
            deleting = false;
            setSummary(str("morphe_music_smart_video_cache_error"));
        }
    }
}
