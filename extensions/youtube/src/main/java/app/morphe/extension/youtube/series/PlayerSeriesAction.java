/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3114
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.series;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.VideoInformation;

/** Player actions capture their context at the tap; following never launches another video. */
final class PlayerSeriesAction {
    private static WeakReference<Activity> pending = new WeakReference<>(null);

    static String playlist(String video, String responseVideo, String playlist) {
        return !video.isEmpty()
                        && video.equals(responseVideo)
                        && PlaylistInput.suggestible(playlist)
                ? playlist
                : "";
    }

    static void open(Context context) {
        Activity activity = Utils.findActivity(context);
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        if (pending.get() == activity) return;
        String video = activeVideo();
        if (!VideoInformation.isVideoId(video)) {
            HistoryUi.open(activity);
            return;
        }
        String playlist = playlist(
                video,
                VideoInformation.getStartingOrPlayingVideoId(),
                VideoInformation.getPlaylistId());
        pending = new WeakReference<>(activity);
        TrackerService.get(activity).library(rows -> {
                    pending.clear();
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    // A player transition while storage was busy must not open the previous
                    // video's series.
                    if (!video.equals(activeVideo())) return;
                    String followed = followedSeries(rows, playlist, video);
                    if (!followed.isEmpty()) {
                        HistoryUi.openSeries(activity, followed);
                        return;
                    }
                    Consumer<String> done =
                            id ->
                                    Utils.showSnackbarShort(str("morphe_series_tracker_followed"));
                    if (playlist.isEmpty()) {
                        List<PlaylistDiscovery.Match> saved =
                                new ArrayList<>();
                        for (TrackerModels.Series series : rows) {
                            if (series.bookmarkId().equals(video)
                                    || series.episodes().stream()
                                    .anyMatch(e -> e.videoId.equals(video)))
                                saved.add(
                                        new PlaylistDiscovery.Match(
                                                series.id(), series.name(), "", video));
                        }
                        if (saved.size() > 1)
                            PlaylistDiscoverySheet.saved(activity, video, done, saved);
                        else PlaylistDiscoverySheet.show(activity, video, done);
                    } else FollowFlow.fromPlayer(activity, playlist, video, done);
                },
                message -> {
                    pending.clear();
                    if (!activity.isFinishing() && !activity.isDestroyed())
                        Utils.showSnackbarLong(str(message));
                });
    }

    static String followedSeries(
            List<TrackerModels.Series> rows, String playlist, String video) {
        if (!playlist.isEmpty()) {
            for (TrackerModels.Series series : rows) {
                if (series.id().equals(playlist)) {
                    return series.id();
                }
            }
            return "";
        }
        String match = "";
        for (TrackerModels.Series series : rows) {
            if (series.bookmarkId().equals(video)
                    || series.episodes().stream().anyMatch(e -> e.videoId.equals(video))) {
                // Do not arbitrarily pick between two saved playlists containing the same video.
                if (!match.isEmpty()) {
                    return "";
                }
                match = series.id();
            }
        }
        return match;
    }

    static String activeVideo() {
        return PlaybackBridge.videoId();
    }

    private PlayerSeriesAction() {}
}
