package app.morphe.extension.music.patches;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.function.Consumer;

import app.morphe.extension.music.patches.album.AlbumRequests;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/** One user-confirmed lookup. Only the still-open editor may commit its result. */
final class ReplacementPreview {
    private record Request(long revision, WeakReference<Consumer<Boolean>> completion) {
        void finish(boolean saved) {
            var callback = completion.get();
            if (callback != null) callback.accept(saved);
        }
    }
    private static volatile Request pending;

    static boolean verifying() {
        Request request = pending;
        return request != null && PlaylistReplacement.editRevision.get() == request.revision();
    }

    static void cancel() {
        Request request = pending;
        pending = null;
        if (request != null) Utils.runOnMainThread(() -> request.finish(false));
    }

    static void start(PlaylistTagsProto.Entry entry, String target, long revision, Consumer<Boolean> completion) {
        Request request = new Request(revision, new WeakReference<>(completion));
        pending = request;
        Utils.runOnBackgroundThread(() -> {
            byte[] bytes = null;
            PlaylistDisplay.Track track = null;
            try {
                bytes = AlbumRequests.getSongs(List.of(target), 12_000).get(target);
                track = ReplacementMetadata.fromRenderer(target, bytes);
            } catch (RuntimeException ex) {
                Logger.printDebug(() -> "Could not resolve the manual replacement renderer", ex);
            }
            byte[] renderer = bytes;
            var metadata = track;
            Utils.runOnMainThread(() -> {
                if (pending != request) return;
                pending = null;
                boolean saved = metadata != null && PlaylistReplacement.enabled()
                        && revision == PlaylistReplacement.editRevision.get()
                        && PlaylistReplacement.mappings.put(entry, target, metadata, renderer);
                Logger.printInfo(() -> "Manual replacement save: source=" + entry.video()
                        + " target=" + target + " result=" + saved);
                if (saved) PlaylistReplacement.queueChanged();
                request.finish(saved);
            });
        });
    }
}
