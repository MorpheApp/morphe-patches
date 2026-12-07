/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.storage;

import android.content.SharedPreferences;

import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.Map;

import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.shared.Logger;

/**
 * Remembers per-track v1/v2 duet color swap state in SharedPreferences, trimmed to an LRU bound.
 */
public final class TrackDuetSwapStore {
    private static final String PREFS_NAME = "morphe_music_lyrics_duet_swap";
    private static final String KEY_PREFIX = "t_";

    /** In-memory fallback used when Android Context is unavailable (JVM unit tests). */
    private static final Map<String, Boolean> MEMORY_SWAPS = new LinkedHashMap<>();

    private TrackDuetSwapStore() {
    }

    public static synchronized boolean isSwapped(@Nullable TrackInfo track) {
        String key = keyFor(track);
        if (key == null) {
            return false;
        }
        SharedPreferences prefs = TrackLruPrefs.open(PREFS_NAME);
        if (prefs == null) {
            return Boolean.TRUE.equals(MEMORY_SWAPS.get(key));
        }
        return prefs.getBoolean(key, false);
    }

    public static synchronized void setSwapped(@Nullable TrackInfo track, boolean swapped) {
        String key = keyFor(track);
        if (key == null) {
            return;
        }
        SharedPreferences prefs = TrackLruPrefs.open(PREFS_NAME);
        if (prefs == null) {
            MEMORY_SWAPS.remove(key);
            if (swapped) {
                MEMORY_SWAPS.put(key, true);
                while (MEMORY_SWAPS.size() > TrackLruPrefs.MAX_ENTRIES) {
                    MEMORY_SWAPS.remove(MEMORY_SWAPS.keySet().iterator().next());
                }
            }
            return;
        }

        SharedPreferences.Editor editor = prefs.edit();
        if (swapped) {
            editor.putBoolean(key, true);
        } else {
            editor.remove(key);
        }
        TrackLruPrefs.updateOrder(prefs, editor, key, swapped);
        editor.apply();
    }

    public static synchronized boolean toggleSwapped(@Nullable TrackInfo track) {
        boolean next = !isSwapped(track);
        setSwapped(track, next);
        return next;
    }

    static synchronized void clearForTest() {
        MEMORY_SWAPS.clear();
        SharedPreferences prefs = TrackLruPrefs.open(PREFS_NAME);
        if (prefs != null) {
            prefs.edit().clear().commit();
        }
    }

    @Nullable
    static String keyFor(@Nullable TrackInfo track) {
        if (track == null) {
            return null;
        }
        String raw = track.cacheKey().trim();
        if (raw.isEmpty()) {
            return null;
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(KEY_PREFIX.length() + 32);
            hex.append(KEY_PREFIX);
            for (int i = 0; i < 16; i++) {
                hex.append(Character.forDigit((digest[i] >>> 4) & 0xF, 16));
                hex.append(Character.forDigit(digest[i] & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException ex) {
            Logger.printDebug(() -> "SHA-256 unavailable for duet swap key", ex);
            return KEY_PREFIX + Integer.toHexString(raw.hashCode());
        }
    }
}
