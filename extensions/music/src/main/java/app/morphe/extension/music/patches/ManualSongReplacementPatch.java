/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6279
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.capturedQueue;

import android.app.Activity;
import android.content.SharedPreferences;

import androidx.annotation.Nullable;

import com.google.protobuf.MessageLite;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

import app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.QueueAccess;
import app.morphe.extension.music.patches.PlaylistTagsProto.Entry;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.Menu.MenuItem;
import app.morphe.extension.shared.innertube.Menu.MenuNavigationItemRenderer;
import app.morphe.extension.shared.settings.Setting;

/**
 * Plays saved song replacements when a playlist plays.
 */
@SuppressWarnings("unused")
public final class ManualSongReplacementPatch {
    /**
     * Queue item.
     */
    public interface Row {
        Object patch_playlistPayload();

        default boolean patch_setPlaylistPayload(byte[] bytes) {
            return false;
        }
    }

    /**
     * Upcoming queue items that get replaced, after the current item.
     */
    private static final int TRACKS_TO_LOOK_AHEAD = 4;
    private static final int MAX_ATTEMPTED_ROWS = 32;

    /**
     * The playlist that plays, from the tap that started it.
     */
    private static final class Session {
        final String playlist;
        final String tappedOccurrence;
        final String tappedVideo;
        /**
         * If the tapped track is replaced and still plays its source.
         */
        volatile boolean switchTapped;
        volatile boolean applied;
        @Nullable
        volatile Object retryRow;
        final Map<Object, String> attempted = new IdentityHashMap<>();
        long attemptedVersion = -1;

        Session(String playlist, String occurrence, String video) {
            this.playlist = playlist;
            tappedOccurrence = occurrence;
            tappedVideo = video;
            switchTapped = !occurrence.isEmpty() && ReplacementMappings.target(video) != null;
        }
    }

    @Nullable
    private static volatile Session session;
    private static final AtomicBoolean scanning = new AtomicBoolean();
    private static final AtomicBoolean changed = new AtomicBoolean();
    private static boolean listening;

    private static final SharedPreferences.OnSharedPreferenceChangeListener toggleListener = (preferences, key) -> {
        if (Settings.MANUAL_MUSIC_REPLACEMENT.key.equals(key)) {
            Utils.runOnMainThread(() -> {
                PlaylistShelfBinding.refresh(null);
                queueChanged();
            });
        }
    };

    private ManualSongReplacementPatch() {
    }

    static boolean enabled() {
        return Settings.MANUAL_MUSIC_REPLACEMENT.get();
    }

    /**
     * Shows or restores replaced rows when the setting changes.
     */
    static synchronized void listenForToggle() {
        if (listening) return;
        Setting.preferences.preferences.registerOnSharedPreferenceChangeListener(toggleListener);
        listening = true;
    }

    static void begin(String playlist) {
        begin(playlist, "", "");
    }

    static synchronized void begin(String playlist, String occurrence, String video) {
        listenForToggle();
        session = enabled() && PlaylistTagsProto.isPlaylistId(playlist) ? new Session(playlist, occurrence, video) : null;
    }

    /**
     * A tap in the queue starts a session only for exactly one item of the queue.
     *
     * @return If a session started.
     */
    static boolean beginQueueTap(String playlist, String occurrence, String video) {
        if (!enabled() || occurrence.isEmpty() || !PlaylistTagsProto.isPlaylistId(playlist)) return false;
        QueueAccess queue = capturedQueue();
        if (queue == null || !queue.patch_atvLocal()) return false;
        Object[] rows = queue.patch_atvItems();
        if (rows == null) return false;

        Entry tapped = new Entry(playlist, occurrence, video);
        int matches = 0;
        for (Object row : rows) {
            byte[] payload = QueueOrigin.payload(row);
            if (payload != null && tapped.equals(QueueOrigin.entry(payload))
                    && video.equals(queue.patch_atvVideoId(row))) matches++;
        }
        if (matches != 1) return false;
        begin(playlist, occurrence, video);
        return true;
    }

    private static boolean active(@Nullable Session selected) {
        return selected != null && selected == session && (enabled() || selected.applied);
    }

    /**
     * Injection point.
     * Called on the main thread when an item of a menu is clicked.
     */
    public static void menuClick(@Nullable Object item) {
        if (!enabled() || !(item instanceof MessageLite message)) return;
        try {
            MenuNavigationItemRenderer renderer = MenuItem.parseFrom(message.toByteArray())
                    .getMenuNavigationItemRenderer();
            if (!renderer.hasMorpheReplaceSongVideoId()) return;

            Activity activity = Utils.getActivity();
            if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
            ReplacementDialog.show(activity, renderer.getMorpheReplaceSongVideoId(),
                    renderer.getMorpheReplaceSongTitle());
        } catch (Exception ex) {
            Logger.printException(() -> "menuClick failure", ex);
        }
    }

    /**
     * @return If the queue item at the index plays a replacement, or is about to.
     */
    static boolean mapped(QueueAccess queue, int index) {
        if (!enabled() || !queue.patch_atvLocal()) return false;
        Object[] rows = queue.patch_atvItems();
        if (rows == null || index < 0 || index >= rows.length) return false;
        Object row = rows[index];
        if (ManualSongReplacement.replacedEntry(queue, row) != null) return true;

        Session selected = session;
        byte[] payload = QueueOrigin.payload(row);
        if (!active(selected) || payload == null || ReplacementMappings.isEmpty()) return false;
        Entry entry = QueueOrigin.entry(payload);
        return entry != null && selected.playlist.equals(entry.playlist())
                && entry.video().equals(queue.patch_atvVideoId(row))
                && ReplacementMappings.target(entry.video()) != null;
    }

    /**
     * Replaces queue items in the background after the queue or the saved replacements change.
     */
    static void queueChanged() {
        Session selected = session;
        if (!active(selected) || ReplacementMappings.isEmpty() && !selected.applied) return;
        changed.set(true);
        if (!scanning.compareAndSet(false, true)) return;

        Utils.runOnBackgroundThread(() -> {
            try {
                do {
                    changed.set(false);
                    scan(session);
                } while (changed.get());
            } catch (Exception ex) {
                Logger.printException(() -> "queueChanged failure", ex);
            } finally {
                scanning.set(false);
                if (changed.get()) queueChanged();
            }
        });
    }

    private static void scan(@Nullable Session selected) throws Exception {
        QueueAccess queue = capturedQueue();
        if (!active(selected) || queue == null || !queue.patch_atvLocal()) return;
        synchronized (AutoSongVersionPatch.queueEditLock) {
            if (!ManualSongReplacement.reconcile(queue)) return;
        }
        AutoSongVersionPatch.listenToQueue(queue);

        Object[] rows = queue.patch_atvItems();
        int current = queue.patch_atvCurrentIndex();
        if (rows == null || current < 0 || current >= rows.length) return;

        long version = ReplacementMappings.version;
        if (selected.attemptedVersion != version) {
            selected.attempted.clear();
            selected.attemptedVersion = version;
        }

        final int end = Math.min(rows.length, current + TRACKS_TO_LOOK_AHEAD + 1);
        for (int i = current; i < end && active(selected); i++) {
            Object row = rows[i];
            if (ManualSongReplacement.explicitVideo(queue, row)) continue;
            Entry previous = ManualSongReplacement.replacedEntry(queue, row);
            byte[] payload = previous == null ? QueueOrigin.payload(row) : null;
            Entry entry = previous != null ? previous : payload == null ? null : QueueOrigin.entry(payload);
            if (entry == null || !selected.playlist.equals(entry.playlist()) || !enabled() && previous == null) continue;

            // Saving a replacement never interrupts the playing track. Only tapping
            // a replaced track switches the track that plays.
            if (i == current && row != selected.retryRow && !(selected.switchTapped
                    && selected.tappedOccurrence.equals(entry.occurrence())
                    && selected.tappedVideo.equals(entry.video()))) continue;

            String currentId = queue.patch_atvVideoId(row);
            if (previous == null && !entry.video().equals(currentId)) continue;
            if (previous != null) selected.applied = true;

            String choice = enabled() ? ReplacementMappings.target(entry.video()) : null;
            String id = choice == null ? entry.video() : choice;
            if (id.equals(currentId)) {
                selected.attempted.remove(row);
                if (i == current && id.equals(VideoInformation.getVideoId())) selected.switchTapped = false;
                continue;
            }
            // The queue can load before the player reports the tapped track.
            if (i == current && !currentId.equals(VideoInformation.getVideoId())) continue;
            if (id.equals(selected.attempted.get(row))) continue;
            if (selected.attempted.size() >= MAX_ATTEMPTED_ROWS) selected.attempted.clear();
            selected.attempted.put(row, id);

            boolean replaced = ManualSongReplacement.replace(Utils.getContext(), queue, row, id,
                    () -> active(selected) && Objects.equals(choice,
                            enabled() ? ReplacementMappings.target(entry.video()) : null));
            Logger.printDebug(() -> "Manual song replacement: " + entry.video() + " -> " + id + " replaced: " + replaced);
            if (replaced) {
                selected.applied = true;
                selected.retryRow = null;
                if (i == current && id.equals(VideoInformation.getVideoId())) selected.switchTapped = false;
                // Read the queue again after it changed.
                changed.set(true);
            } else {
                // Try again on the next queue or player change.
                selected.attempted.remove(row);
                selected.retryRow = row;
            }
            return;
        }
    }
}
