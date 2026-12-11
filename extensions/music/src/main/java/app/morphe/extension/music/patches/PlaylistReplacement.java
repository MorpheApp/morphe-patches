package app.morphe.extension.music.patches;

import static app.morphe.extension.shared.StringRef.str;
import java.util.Map;
import java.util.IdentityHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.Logger;
import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.capturedQueue;

public final class PlaylistReplacement {
    public interface Row {
        Object patch_playlistPayload();
        default boolean patch_setPlaylistPayload(byte[] bytes) { return false; }
    }
    static final PlaylistMappings mappings = new PlaylistMappings();
    private static final AtomicBoolean running = new AtomicBoolean();
    private static final AtomicBoolean changed = new AtomicBoolean();
    private static volatile Session session;
    private static final int LOOK_AHEAD = 4;
    static final AtomicLong editRevision = new AtomicLong();
    private static final class Session {
        final String playlist;
        volatile boolean applied;
        final String tappedOccurrence, tappedVideo;
        volatile boolean switchTapped;
        volatile Object retryRow;
        final Map<Object, String> attempted = new IdentityHashMap<>();
        volatile long attemptVersion = -1;
        Session(String playlist, String occurrence, String video) {
            this.playlist = playlist;
            tappedOccurrence = occurrence;
            tappedVideo = video;
            switchTapped = !occurrence.isEmpty() && mappings.get(video) != null;
        }
    }

    static boolean enabled() { return Settings.MANUAL_MUSIC_REPLACEMENT.get(); }
    private static final android.content.SharedPreferences.OnSharedPreferenceChangeListener toggleListener =
            (prefs, key) -> { if ("morphe_music_manual_replacement".equals(key)) {
                editRevision.incrementAndGet();
                ReplacementPreview.cancel();
                Session selected = session;
                if (selected != null) selected.attemptVersion = -1;
                Utils.runOnMainThread(() -> {
                    PlaylistShelfBinding.refresh(null, null);
                    queueChanged();
                });
            } };
    private static boolean listening;

    static synchronized void begin(String playlist) {
        begin(playlist, "", "");
    }
    static synchronized void begin(String playlist, String occurrence, String video) {
        listenForToggle();
        session = enabled() && PlaylistTagsProto.isPlaylistId(playlist) ? new Session(playlist, occurrence, video) : null;
    }
    /** Queue taps carry params; accept only an exact, unambiguous native occurrence. */
    static boolean beginQueueTap(String playlist, String occurrence, String video) {
        if (!enabled() || occurrence.isEmpty() || !PlaylistTagsProto.isPlaylistId(playlist)) return false;
        var queue = capturedQueue();
        if (queue == null || !queue.patch_atvLocal()) return false;
        Object[] rows = queue.patch_atvItems();
        if (rows == null) return false;
        int matches = 0;
        for (Object row : rows) {
            if (!(row instanceof Row nativeRow)) continue;
            var entry = PlaylistTagsProto.entry(PlaylistTagsPatch.serialize(nativeRow.patch_playlistPayload()));
            if (entry != null && playlist.equals(entry.playlist()) && occurrence.equals(entry.occurrence())
                    && video.equals(entry.video()) && video.equals(queue.patch_atvVideoId(row))) matches++;
        }
        if (matches != 1) return false;
        begin(playlist, occurrence, video);
        return true;
    }

    static boolean active(Object token) {
        Session selected = session;
        return token != null && token == selected && (enabled() || selected.applied);
    }

    static synchronized void listenForToggle() {
        if (!listening) {
            app.morphe.extension.shared.settings.Setting.preferences.preferences
                    .registerOnSharedPreferenceChangeListener(toggleListener);
            listening = true;
        }
    }

    private record MenuAction(PlaylistTagsProto.Entry entry, String originalTitle) {}
    private static final Map<String, MenuAction> menuActions = new java.util.LinkedHashMap<>();
    // YT Music 9.49.51 maps TRANSFER_SYNC to yt_outline_arrow_flip_vd_theme_24.
    private static final int ICON_TYPE_TRANSFER_SYNC = 391;
    private static final int MENU_ACTION_TOKEN = 536_870_880;

    /** Insert before native filtering, preserving every original protobuf field byte-for-byte. */
    static byte[] injectMenu(byte[] payload) {
        if (!enabled()) return payload;
        var entry = PlaylistDisplay.playlistMenuEntry(payload);
        if (entry == null) return payload;
        return injectMenu(payload, str(mappings.get(entry) != null
                ? "morphe_music_replace_song_edit" : "morphe_music_replace_song"));
    }

    static byte[] injectMenu(byte[] payload, String title) {
        if (PlaylistDisplay.playlistMenuEntry(payload) == null) return payload;
        try {
            var input = com.google.protobuf.CodedInputStream.newInstance(payload);
            int anchor = -1;
            while (!input.isAtEnd()) {
                int tag = input.readTag();
                if (tag == 10) {
                    byte[] item = input.readByteArray();
                    var row = new ProtoMessage(item);
                    if (!row.messageField(66_441_155).stringField(MENU_ACTION_TOKEN).isEmpty()) return payload;
                    if (anchor < 0 && PlaylistDisplay.isAddToQueue(row)) anchor = input.getTotalBytesRead();
                } else if (!input.skipField(tag)) return payload;
            }
            if (anchor < 0) return payload;
            byte[] item = menuItemForPayload(payload, title);
            if (item == null) return payload;
            byte[] prefix = java.util.Arrays.copyOf(payload, anchor);
            var out = new java.io.ByteArrayOutputStream(payload.length + item.length + 6);
            byte[] inserted = NativePlaylistReplacement.appendBytes(prefix, 1, item);
            out.write(inserted, 0, inserted.length);
            out.write(payload, anchor, payload.length - anchor);
            return out.toByteArray();
        } catch (java.io.IOException | IllegalArgumentException malformed) {
            return payload;
        }
    }

    /** Only a command originating from a native row on its own live playlist page may add this item. */
    static byte[] menuItemForPayload(byte[] payload, String title) {
        var entry = PlaylistDisplay.playlistMenuEntry(payload);
        Logger.printDebug(() -> "Manual replacement menu: entry=" + entry
                + " " + PlaylistDisplay.menuDiagnostic(payload) + " recognized=" + (entry != null));
        if (entry == null) return null;
        String menuToken = java.util.UUID.randomUUID().toString();
        synchronized (menuActions) {
            menuActions.put(menuToken, new MenuAction(entry, PlaylistDisplay.originalTitle(payload)));
            if (menuActions.size() > 8) menuActions.remove(menuActions.keySet().iterator().next());
        }
        var nav = app.morphe.extension.shared.innertube.Menu.MenuNavigationItemRenderer.newBuilder()
                .setText(app.morphe.extension.shared.innertube.Menu.MenuText.newBuilder().addRuns(
                        app.morphe.extension.shared.innertube.Menu.MenuTextRun.newBuilder()
                                .setText(title)))
                .setIcon(app.morphe.extension.shared.innertube.Menu.MenuIcon.newBuilder().setIconType(ICON_TYPE_TRANSFER_SYNC))
                .setMorpheReplacementToken(menuToken);
        return app.morphe.extension.shared.innertube.Menu.MenuItem.newBuilder()
                .setMenuNavigationItemRenderer(nav).build().toByteArray();
    }

    public static void menuClick(Object item) {
        if (!enabled()) return;
        synchronized (menuActions) {
            if (menuActions.isEmpty()) return;
        }
        byte[] bytes = PlaylistTagsPatch.serialize(item);
        if (bytes == null) return;
        MenuAction action;
        try {
            String token = new ProtoMessage(bytes).messageField(66_441_155).stringField(MENU_ACTION_TOKEN);
            if (token.isEmpty()) return;
            synchronized (menuActions) {
                action = menuActions.remove(token);
            }
        } catch (IllegalArgumentException malformed) {
            return;
        }
        var context = Utils.getActivity();
        if (context == null || action == null || context.isFinishing() || context.isDestroyed()) return;
        ManualReplacementDialog.show(context, action.entry(), action.originalTitle());
    }

    /** Prevent automatic version selection from changing a manual queue choice. */
    static boolean mapped(EnableAudioVideoSwitchPatch.QueueAccess queue, int index) {
        if (!enabled() || !queue.patch_atvLocal()) return false;
        Object[] rows = queue.patch_atvItems();
        if (rows == null || index < 0 || index >= rows.length || !(rows[index] instanceof Row row)) return false;
        byte[] payload = PlaylistTagsPatch.serialize(row.patch_playlistPayload());
        var original = ManualSongReplacement.replacedEntry(queue, rows[index]);
        if (original != null) return true;
        Session selected = session;
        if (!active(selected) || mappings.isEmpty()) return false;
        var key = PlaylistTagsProto.entry(payload);
        if (key == null || !selected.playlist.equals(key.playlist())
                || !key.video().equals(queue.patch_atvVideoId(row))) return false;
        return mappings.activeTarget(key) != null;
    }

    static void queueChanged() {
        Session selected = session;
        if (!active(selected)) return;
        if (mappings.isEmpty() && !selected.applied) return;
        changed.set(true);
        if (!running.compareAndSet(false, true)) return;
        Utils.runOnBackgroundThread(() -> {
            try {
                do {
                    changed.set(false);
                    scan(session);
                } while (changed.get());
            } finally {
                running.set(false);
                if (changed.get()) queueChanged();
            }
        });
    }

    private static void scan(Session selected) {
        var queue = capturedQueue();
        if (!active(selected) || queue == null || !queue.patch_atvLocal() || ReplacementPreview.verifying()) return;
        try {
            synchronized (AutoSongVersionPatch.queueEditLock) {
                if (!ManualSongReplacement.reconcile(queue)) return;
            }
        } catch (Exception ex) { return; }
        AutoSongVersionPatch.listenToQueue(queue);
        Object[] rows = queue.patch_atvItems();
        int current = queue.patch_atvCurrentIndex();
        if (rows == null || current < 0 || current >= rows.length) return;
        // The shared native queue event handles only the current tap and next few rows.
        long version = mappings.version;
        if (selected.attemptVersion != version) {
            selected.attempted.clear();
            selected.attemptVersion = version;
        }
        for (int i = current; i < Math.min(rows.length, current + LOOK_AHEAD + 1) && active(selected); i++) {
            Object row = rows[i];
            if (ManualSongReplacement.explicitVideo(queue, row)) continue;
            var previous = ManualSongReplacement.replacedEntry(queue, row);
            byte[] payload = row instanceof Row nativeRow
                    ? PlaylistTagsPatch.serialize(nativeRow.patch_playlistPayload()) : null;
            final var key = previous != null ? previous : PlaylistTagsProto.entry(payload);
            if (key == null || !selected.playlist.equals(key.playlist()) || !enabled() && previous == null) continue;
            // Saving a mapping never interrupts the item already playing. Only a fresh row tap
            // may switch its exact occurrence after the native playlist has loaded.
            if (i == current && row != selected.retryRow && !(selected.switchTapped && selected.tappedOccurrence.equals(key.occurrence())
                    && selected.tappedVideo.equals(key.video()))) continue;
            String currentId = queue.patch_atvVideoId(row);
            if (previous == null && !key.video().equals(currentId)) continue;
            if (previous != null) selected.applied = true;
            String choice = enabled() ? mappings.activeTarget(key) : null;
            String id = choice == null ? key.video() : choice;
            if (id.equals(currentId)) {
                selected.attempted.remove(row);
                if (i == current && id.equals(VideoInformation.getVideoId())) selected.switchTapped = false;
                continue;
            }
            // Queue loading can precede the player-id callback. Keep the tap pending until
            // both native sources agree; neither an attempt nor a switch happened yet.
            if (i == current && !currentId.equals(VideoInformation.getVideoId())) continue;
            if (id.equals(selected.attempted.get(row))) continue;
            if (selected.attempted.size() >= 32) selected.attempted.remove(selected.attempted.keySet().iterator().next());
            selected.attempted.put(row, id);
            try {
                String result = ManualSongReplacement.replace(Utils.getContext(), queue, row, id,
                        () -> active(selected) && java.util.Objects.equals(choice, enabled() ? mappings.activeTarget(key) : null));
                Logger.printDebug(() -> "manual replacement: " + key.video() + " -> " + id + " result=" + result
                        + " selected=" + EnableAudioVideoSwitchPatch.videoAt(queue, queue.patch_atvCurrentIndex())
                        + " player=" + VideoInformation.getVideoId());
                // Re-read after a mutation instead of operating on a stale queue snapshot.
                if ("Song replaced".equals(result)) {
                    selected.applied = true;
                    selected.retryRow = null;
                    // A native queue mutation can complete before the player callback.
                    if (i == current && id.equals(VideoInformation.getVideoId())) selected.switchTapped = false;
                    changed.set(true);
                } else {
                    // A failed native transaction is not an applied choice. Retry only
                    // when an existing queue/player event schedules another scan.
                    selected.attempted.remove(row);
                    selected.retryRow = row;
                }
                return;
            } catch (Exception ignored) {
                selected.attempted.remove(row);
            }
        }
    }
}
