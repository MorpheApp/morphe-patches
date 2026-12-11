package app.morphe.extension.music.patches;

import android.content.Context;
import android.content.SharedPreferences;
import app.morphe.extension.shared.Utils;

/** Device-local choices, shared by source video ID rather than playlist occurrence. */
final class PlaylistMappings {
    private final GlobalSongMappings cache = new GlobalSongMappings();
    private SharedPreferences prefs;
    volatile long version;
    private final java.util.LinkedHashMap<String, Selection> decoded = new java.util.LinkedHashMap<>(8, .75f, true);

    private void load() {
        if (prefs != null) return;
        Context context = Utils.getContext();
        if (context == null) return;
        // Do not promote legacy per-occurrence choices to global choices without user consent.
        SharedPreferences source = context.getSharedPreferences("morphe_manual_song_global_mappings", Context.MODE_PRIVATE);
        cache.load(source.getAll());
        prefs = source;
    }

    synchronized boolean isEmpty() { load(); return cache.isEmpty(); }
    synchronized String get(String source) { load(); return cache.get(source); }
    String get(PlaylistTagsProto.Entry row) { return get(row.video()); }

    /** A choice is usable only with metadata for the exact same target. */
    record Selection(String target, PlaylistDisplay.Track track, byte[] renderer) {
        @Override public boolean equals(Object other) {
            return this == other || other instanceof Selection s && target.equals(s.target)
                    && track.equals(s.track) && java.util.Arrays.equals(renderer, s.renderer);
        }
        @Override public int hashCode() {
            return 31 * java.util.Objects.hash(target, track) + java.util.Arrays.hashCode(renderer);
        }
    }

    synchronized Selection selection(PlaylistTagsProto.Entry row) {
        load();
        String target = cache.get(row.video());
        if (prefs == null || target == null) return null;
        var cached = decoded.get(row.video());
        if (cached != null && target.equals(cached.target())) return cached;
        try {
            var track = ReplacementMetadata.decode(target, prefs.getString("meta." + row.video(), null));
            byte[] renderer = NativePlaylistReplacement.decode(target, prefs.getString("native." + row.video(), null));
            if (track == null || !NativePlaylistReplacement.hasMenu(renderer)) return null;
            var choice = new Selection(target, track, renderer);
            decoded.put(row.video(), choice);
            if (decoded.size() > 8) decoded.remove(decoded.keySet().iterator().next());
            return choice;
        } catch (ClassCastException malformed) {
            return null;
        }
    }

    String activeTarget(PlaylistTagsProto.Entry row) {
        var selection = selection(row);
        return selection == null ? null : selection.target();
    }

    synchronized boolean put(PlaylistTagsProto.Entry row, String target, PlaylistDisplay.Track track, byte[] renderer) {
        load();
        if (prefs == null || !GlobalSongMappings.validPair(row.video(), target)) return false;
        String metadata = ReplacementMetadata.encode(target, track);
        String nativeData = NativePlaylistReplacement.encode(target, renderer);
        if (metadata == null || nativeData == null || !NativePlaylistReplacement.hasMenu(renderer)) return false;
        prefs.edit().putString(row.video(), target)
                .putString("meta." + row.video(), metadata)
                .putString("native." + row.video(), nativeData).apply();
        cache.put(row.video(), target);
        decoded.remove(row.video());
        version++;
        Utils.runOnMainThread(() -> PlaylistShelfBinding.refresh(row, null));
        return true;
    }

    synchronized void remove(PlaylistTagsProto.Entry row) {
        load();
        app.morphe.extension.shared.Logger.printInfo(() -> "Manual replacement restore: source=" + row.video());
        if (prefs != null) prefs.edit().remove(row.video()).remove("meta." + row.video()).remove("native." + row.video()).apply();
        cache.remove(row.video());
        decoded.remove(row.video());
        version++;
        PlaylistReplacement.queueChanged();
        Utils.runOnMainThread(() -> PlaylistShelfBinding.refresh(row, null));
    }

    synchronized void clear() {
        load();
        PlaylistReplacement.editRevision.incrementAndGet();
        if (prefs != null) prefs.edit().clear().apply();
        cache.clear();
        decoded.clear();
        version++;
        PlaylistReplacement.queueChanged();
        Utils.runOnMainThread(() -> PlaylistShelfBinding.refresh(null, null));
    }
}
