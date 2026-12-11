/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3471
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.SystemClock;
import android.text.Layout;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import app.morphe.extension.music.patches.jam.QueueCommand;
import app.morphe.extension.music.patches.lyrics.utils.CharactersConverter;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.AudioVideoModeAccess;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.ViewDirection;

@SuppressWarnings("unused")
public final class EnableAudioVideoSwitchPatch {

    public interface QueueAccess {
        void patch_atvEnqueue(byte[] command);
        Executor patch_atvExecutor();
        int patch_atvCurrentIndex();
        Object[] patch_atvItems();
        String patch_atvVideoId(Object item);
        void patch_atvRemove(Object item);
        void patch_atvMove(int from, int to);
        Object patch_atvPrimaryLane();
        void patch_atvAddListener(Object lane, Object listener);
        @SuppressWarnings("BooleanMethodIsAlwaysInverted")
        boolean patch_atvLocal();
    }

    /**
     * Added during patching to the audio/video switch dispatcher.
     */
    public interface SwitchAccess {
        /**
         * If the user may switch (YouTube Music Premium). Otherwise, the app shows a paywall.
         */
        boolean patch_canSwitchNatively();
    }

    interface Condition {
        boolean ok();
    }

    /**
     * A track of the up next panel or of search results.
     *
     * @param counterparts Other versions the app links to the track.
     */
    private record Track(String videoId, String type, String title, String artist, List<Track> counterparts,
                         String duration) {
        Track(String videoId, String type, String title, String artist, List<Track> counterparts) {
            this(videoId, type, title, artist, counterparts, "");
        }
    }

    /**
     * A track searched in the background.
     *
     * @param source Current track metadata.
     * @param versions Ranked alternatives for the current track.
     */
    private record SearchedTrack(Track source, List<Track> versions, boolean hasMusicVideo, @Nullable String uniqueVideoId) {
    }

    static final String INNERTUBE_URL = "https://music.youtube.com/youtubei/v1/";
    /**
     * Public InnerTube API key of the YouTube Music Android app (ANDROID_MUSIC client).
     * It is not a secret and is the same for every user.
     */
    static final String INNERTUBE_KEY_QUERY = "?key=AIzaSyAOghZGza2MQSZkY_zfZ370N-PUdXEo8AI";
    public static final String SEARCH_URL = INNERTUBE_URL + "search" + INNERTUBE_KEY_QUERY;
    private static final String NEXT_URL = INNERTUBE_URL + "next" + INNERTUBE_KEY_QUERY;

    private static final String ANDROID_CLIENT_NAME = "ANDROID_MUSIC";
    private static final String ANDROID_CLIENT_VERSION = "7.27.52";
    /** The up next panel links the versions of a track for this client. */
    private static final String WEB_CLIENT_NAME = "WEB_REMIX";
    private static final String WEB_CLIENT_VERSION = "1.20260914.01.00";
    private static final String USER_AGENT =
            "com.google.android.apps.youtube.music/" + ANDROID_CLIENT_VERSION + " (Linux; U; Android 14)";

    static final String AUDIO_TYPE = "MUSIC_VIDEO_TYPE_ATV";
    static final String VIDEO_TYPE = "MUSIC_VIDEO_TYPE_OMV";

    private static final int MAX_VERSIONS = 8;
    private static final Pattern MV_LABEL = Pattern.compile(
            "(?<![a-z0-9])(?:official\\s+(?:music\\s+)?video|m\\s*/?\\s*v)(?![a-z0-9])");

    /** Words of other recordings of a song, such as a live version. Both titles must have the same ones. */
    private static final Set<String> VERSION_WORDS = Set.of(
            "acoustic", "cover", "demo", "extended", "instrumental", "karaoke", "live",
            "dj", "remaster", "remastered", "nightcore", "remix", "slowed", "sped"
    );

    /** Positions closer to the start are not restored. */
    private static final long MIN_POSITION_TO_RESTORE_MILLISECONDS = 3_000;
    private static final long SEEK_RETRY_MILLISECONDS = 500;
    private static final long MAX_WAIT_FOR_SEEK_MILLISECONDS = 5_000;
    private static final long MAX_WAIT_FOR_OTHER_VERSION_MILLISECONDS = 3_000;
    /** Seeking to the very end would skip to the next track. */
    private static final long MIN_TIME_BEFORE_END_MILLISECONDS = 500;

    private static final int THUMBNAIL_TIMEOUT_MILLISECONDS = 2_000;
    /** default.jpg is the 120 x 90 thumbnail. */
    private static final int MAX_THUMBNAIL_WIDTH = 160;
    private static final int MAX_THUMBNAIL_HEIGHT = 120;
    private static final int MAX_THUMBNAIL_BYTES = 64 * 1024;

    private static final int VERSION_THUMBNAIL_SIZE_DIP = 48;
    private static final int MAX_SEARCH_KEYWORDS_LENGTH = 160;
    private static final String VERSION_DETAILS_SEPARATOR = "  ·  ";

    /**
     * Weak, so a dialog that outlives its activity does not keep the activity.
     */
    private static WeakReference<CustomDialog> versionDialog = new WeakReference<>(null);
    private static volatile boolean busy;
    private static volatile boolean keepVideo;
    /** The music video the user switched to, so a recreated player keeps showing the video. */
    @Nullable
    private static volatile String selectedVideo;
    private static volatile WeakReference<AudioVideoModeAccess> lastMode = new WeakReference<>(null);
    private static volatile WeakReference<MediaSession> playbackSession = new WeakReference<>(null);
    private static final AtomicLong transportRevision = new AtomicLong();
    /** A switch the app makes itself, see {@link #rememberNativeChoice()}. */
    @Nullable
    private static volatile NativeChoice nativeChoice;

    /**
     * The queue before the app replaced the song with its music video.
     */
    private record NativeChoice(String id, QueueAccess queue, Object[] items, int index, long until) {
    }

    /**
     * The playback of the version switched from.
     *
     * @param revision Transport commands until the switch, so ones made during the switch are kept.
     */
    private record PlaybackTransfer(long position, long revision, long submittedAt, @Nullable PlaybackState state,
                                    WeakReference<MediaSession> session) {
    }

    private static volatile boolean searchingInBackground;

    /** Retains at most one picker's worth. */
    private static final Map<String, Bitmap> thumbnails = Collections.synchronizedMap(
            Utils.createSizeRestrictedMap(MAX_VERSIONS));

    private static volatile WeakReference<QueueAccess> queue = new WeakReference<>(null);

    static final int SONG_VERSIONS_TO_REMEMBER = 300;

    /** Both versions of each track switched, so the toggle returns to the very same entry. */
    private record Counterpart(String id, boolean video) {
    }
    private static final Map<String, Counterpart> switchedVersions = Collections.synchronizedMap(
            Utils.createSizeRestrictedMap(SONG_VERSIONS_TO_REMEMBER));

    /** Only matters if a queue change doesn't get reported. */
    private static final long MAX_WAIT_FOR_QUEUE_CHANGE_MILLISECONDS = 100;

    private static final Object queueChanged = new Object();

    /** Tracks are searched once they played this long, so skipped tracks are not searched. */
    private static final long BACKGROUND_SEARCH_DELAY_MILLISECONDS = 6_000;

    private static final int SEARCHED_TRACKS_TO_REMEMBER = 24;
    private static final Map<String, SearchedTrack> searchedTracks = Collections.synchronizedMap(
            Utils.createSizeRestrictedMap(SEARCHED_TRACKS_TO_REMEMBER));

    static {
        VideoInformation.addVideoIdListener(EnableAudioVideoSwitchPatch::onVideoIdChanged);
    }

    private EnableAudioVideoSwitchPatch() {
    }

    private static void onVideoIdChanged(String id) {
        // Other patches use this class too, such as Crossfade.
        if (!Settings.ENABLE_AUDIO_VIDEO_SWITCH.get()) return;

        Utils.runOnMainThread(() -> {
            dismissVersionDialog();
            FoundVideoDot.update();
            observeNativeChoice(id);
        });
        QueueAccess access = capturedQueue();
        Object row = access == null ? null : queueItem(access, access.patch_atvCurrentIndex());
        var manual = row == null ? null : ManualSongReplacement.manualPair(access, row);
        if (manual != null) {
            syncManualMode(access, row, manual);
            return;
        }
        if (keepVideo && !busy) continueVideo(id);
        if (isBackgroundSearchEnabled()) searchInBackground(id);
    }

    static void syncManualMode(QueueAccess access, Object row, ManualSongReplacement.Pair pair) {
        Utils.runOnMainThread(() -> {
            String id = VideoInformation.getVideoId();
            if (capturedQueue() != access || queueItem(access, access.patch_atvCurrentIndex()) != row
                    || !id.equals(currentQueueVideoId(access))) return;
            AudioVideoModeAccess mode = lastMode.get();
            if (mode == null) return;
            if (id.equals(pair.audio()) && !mode.patch_isAudioMode()) mode.patch_setAudioMode();
            else if (id.equals(pair.video()) && mode.patch_isAudioMode()) mode.patch_restoreVideoMode();
        });
    }

    public static void capture(QueueAccess access) {
        queue = new WeakReference<>(access);
        Logger.printDebug(() -> "audio/video switch: captured queue " + access.hashCode());
    }

    /**
     * Injection point. The user tapped the song/video switch.
     *
     * @return If the switch is handled here, instead of the app showing its paywall.
     */
    public static boolean onSwitchClicked(Object dispatcher) {
        try {
            if (!Settings.ENABLE_AUDIO_VIDEO_SWITCH.get()) return false;
            AudioVideoModeAccess mode = (AudioVideoModeAccess) dispatcher;
            lastMode = new WeakReference<>(mode);

            QueueAccess manualQueue = capturedQueue();
            Object manualRow = manualQueue == null ? null : queueItem(manualQueue, manualQueue.patch_atvCurrentIndex());
            if (manualRow != null && ManualSongReplacement.manualPair(manualQueue, manualRow) != null)
                return switchVersion(mode, false);

            // A version switched to here can have no link to the original in the app,
            // so the app would only change the mode instead of returning to the original.
            if (((SwitchAccess) dispatcher).patch_canSwitchNatively()
                    && !switchedVersions.containsKey(VideoInformation.getVideoId())
                    && !(mode.patch_isAudioMode() && hasWarmVersions(VideoInformation.getVideoId()))) {
                if (!mode.patch_isAudioMode()) {
                    stopKeepingVideo();
                } else if (!crossfadeBlocksSwitch()) {
                    rememberNativeChoice();
                }
                return false;
            }
            return switchVersion(mode, false);
        } catch (Exception ex) {
            Logger.printException(() -> "onSwitchClicked failure", ex);
            return false;
        }
    }

    /**
     * Injection point. The user tapped the song/video switch of a track the app has no other version for.
     *
     * @return If the switch is handled here, instead of the app showing that there is no other version.
     */
    public static boolean onSwitchUnavailable(Object dispatcher) {
        try {
            if (!Settings.ENABLE_AUDIO_VIDEO_SWITCH.get()) return false;
            return switchVersion((AudioVideoModeAccess) dispatcher, true);
        } catch (Exception ex) {
            Logger.printException(() -> "onSwitchUnavailable failure", ex);
            return false;
        }
    }

    private static boolean crossfadeBlocksSwitch() {
        return Settings.CROSSFADE_ENABLED.isAvailable() && CrossfadePatch.isCrossfadeActive();
    }

    static boolean shouldOpenVersionPicker(boolean unavailable, boolean alreadyInRequestedMode, boolean hasCandidates) {
        return unavailable || !alreadyInRequestedMode || hasCandidates;
    }

    private static boolean switchVersion(AudioVideoModeAccess mode, boolean unavailable) {
        // The native toggle owns its Crossfade message. The unavailable callback only
        // shows the stock "no version" message, so still let the user search there.
        if (!unavailable && crossfadeBlocksSwitch()) return false;
        if (busy) return true;

        final String id = VideoInformation.getVideoId();
        QueueAccess currentQueue = capturedQueue();
        Object currentRow = currentQueue == null ? null : queueItem(currentQueue, currentQueue.patch_atvCurrentIndex());
        var pair = currentRow == null ? null : ManualSongReplacement.manualPair(currentQueue, currentRow);
        final boolean toVideo = pair != null ? id.equals(pair.audio()) : requestsVideo(id, mode.patch_isAudioMode());
        final WeakReference<AudioVideoModeAccess> modeRef = new WeakReference<>(mode);
        lastMode = modeRef;
        busy = true;
        Utils.runOnBackgroundThread(() -> {
            try {
                QueueAccess access = queue.get();
                if (!VideoInformation.isVideoId(id) || !id.equals(VideoInformation.getVideoId())) return;
                Object occurrence = access != null && id.equals(currentQueueVideoId(access))
                        ? queueItem(access, access.patch_atvCurrentIndex()) : null;
                Condition current = () -> id.equals(VideoInformation.getVideoId())
                        && Settings.ENABLE_AUDIO_VIDEO_SWITCH.get()
                        && (occurrence == null || queue.get() == access
                            && queueItem(access, access.patch_atvCurrentIndex()) == occurrence);
                var manual = occurrence == null ? null : ManualSongReplacement.manualPair(access, occurrence);
                if (manual != null) {
                    if (!crossfadeBlocksSwitch()) applyVersion(access, id,
                            toVideo ? manual.video() : manual.audio(), toVideo, modeRef, current);
                    return;
                }
                Counterpart known = switchedVersions.get(id);
                if (occurrence != null && !crossfadeBlocksSwitch()
                        && known != null && known.video == toVideo && VideoInformation.isVideoId(known.id)) {
                    applyVersion(access, id, known.id, toVideo, modeRef, current);
                    return;
                }
                SearchedTrack warm = toVideo ? searchedTracks.get(id) : null;
                Track loaded = warm == null ? loadPickerTrack(id) : warm.source;
                Track track = loaded == null ? new Track(id, "", "", "", List.of()) : loaded;
                if (!current.ok()) return;
                boolean alreadyInMode = !track.type.isEmpty() && isAudio(track.type) != toVideo;
                List<Track> versions = warm == null
                        ? unavailable || !alreadyInMode ? searchPicker(track, toVideo, "") : List.of()
                        : warm.versions;
                if (!current.ok()) return;
                String directVideoId = warm != null ? warm.uniqueVideoId
                        : toVideo && !alreadyInMode && !versions.isEmpty()
                            && titleCreditsMatch(track.title, track.artist, versions.get(0).title)
                            ? versions.get(0).videoId : null;
                if (directVideoId != null && occurrence != null && !crossfadeBlocksSwitch()) {
                    applyVersion(access, id, directVideoId, true, modeRef, current);
                } else if (shouldOpenVersionPicker(unavailable, alreadyInMode, !versions.isEmpty())) {
                    Utils.runOnMainThread(() -> showVersions(occurrence == null ? null : access, track, versions,
                            toVideo && alreadyInMode, toVideo, modeRef, current));
                } else {
                    Utils.runOnMainThread(() -> {
                        if (current.ok()) setMode(modeRef, toVideo);
                    });
                }
            } catch (Exception ex) {
                Logger.printException(() -> "switchVersion failure", ex);
            } finally {
                busy = false;
            }
        });
        return true;
    }

    @Nullable
    private static Track loadPickerTrack(String id) {
        try {
            return loadTrack(id);
        } catch (Exception ex) {
            Logger.printInfo(() -> "audio/video source metadata unavailable", ex);
            return null;
        }
    }

    private static List<Track> searchPicker(Track track, boolean toVideo, String keywords) {
        try {
            List<Track> found = findVersions(track, toVideo, keywords);
            if (toVideo && keywords.isEmpty() && !found.isEmpty() && track.videoId.equals(VideoInformation.getVideoId())) {
                cacheVideos(track, found);
            }
            return found;
        } catch (Exception ex) {
            Logger.printInfo(() -> "audio/video version search failed", ex);
            return List.of();
        }
    }

    // Reads as the condition it checks, which the callers negate to bail out.
    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    private static boolean canApplyVersion() {
        if (!crossfadeBlocksSwitch()) return true;
        Utils.showToastShort(str("morphe_music_crossfade_video_mode_disabled_toast"));
        return false;
    }

    private static void applyVersion(@Nullable QueueAccess access, String id, String target, boolean toVideo,
                                     WeakReference<AudioVideoModeAccess> mode, Condition current) {
        if (!current.ok() || crossfadeBlocksSwitch()) return;
        if (access == null) {
            Utils.runOnMainThread(() -> {
                if (current.ok()) Utils.showToastShort(str("morphe_music_audio_video_switch_queue_failed"));
            });
            return;
        }
        AudioVideoModeAccess dispatcher = mode.get();
        if (dispatcher == null) return;
        Object sourceRow = queueItem(access, access.patch_atvCurrentIndex());
        var manualPair = ManualSongReplacement.manualPair(access, sourceRow);
        PlaybackTransfer[] transfer = new PlaybackTransfer[1];
        boolean wasAudio = dispatcher.patch_isAudioMode();
        AutoSongVersionPatch.keepChosenVersion(target, id);
        if (!switchInQueue(Utils.getContext(), access, id, target, current, () -> {
            WeakReference<MediaSession> session = playbackSession;
            MediaSession active = session.get();
            transfer[0] = new PlaybackTransfer(VideoInformation.getVideoTime(), transportRevision.get(),
                    SystemClock.elapsedRealtime(), active == null ? null : active.getController().getPlaybackState(), session);
            if (toVideo) dispatcher.patch_restoreVideoModeSilent();
            else dispatcher.patch_forceAudioModeSilent();
        }, manualPair != null)) {
            if (transfer[0] != null && current.ok()) {
                if (wasAudio) dispatcher.patch_forceAudioModeSilent();
                else dispatcher.patch_restoreVideoModeSilent();
            }
            Utils.runOnMainThread(() -> {
                if (current.ok()) Utils.showToastShort(str("morphe_music_audio_video_switch_queue_failed"));
            });
            return;
        }
        if (manualPair != null) ManualSongReplacement.transfer(access, sourceRow,
                queueItem(access, access.patch_atvCurrentIndex()), manualPair, toVideo);
        if (await(() -> target.equals(VideoInformation.getVideoId()), MAX_WAIT_FOR_OTHER_VERSION_MILLISECONDS)
                && queue.get() == access && target.equals(currentQueueVideoId(access))) {
            Object selected = queueItem(access, access.patch_atvCurrentIndex());
            if (selected == null) return;
            Condition sameTarget = () -> queue.get() == access && target.equals(VideoInformation.getVideoId())
                    && queueItem(access, access.patch_atvCurrentIndex()) == selected;
            rememberSwitch(toVideo ? target : id, toVideo ? id : target);
            selectedVideo = toVideo ? target : null;
            keepVideo = toVideo;
            long switchTime = SystemClock.uptimeMillis();
            Utils.runOnMainThread(() -> {
                if (!sameTarget.ok()) return;
                // Publish the prepared state after the selected version is confirmed.
                if (toVideo) dispatcher.patch_restoreVideoMode();
                else dispatcher.patch_setAudioMode();
                restorePlayback(transfer[0], sameTarget, switchTime);
            });
        }
    }

    /**
     * Injection point.
     */
    public static void setMediaSession(MediaSession session, @Nullable MediaMetadata metadata) {
        if (Settings.ENABLE_AUDIO_VIDEO_SWITCH.get() && playbackSession.get() != session) {
            playbackSession = new WeakReference<>(session);
        }
    }

    /**
     * Injection point. Play, pause or seek of the media session, such as from the notification.
     */
    public static void onTransportCommand() {
        if (Settings.ENABLE_AUDIO_VIDEO_SWITCH.get()) {
            transportRevision.incrementAndGet();
        }
    }

    /**
     * Injection point. The switch of a track without other version can be tapped to search for one.
     *
     * @param available If the app has another version of the track.
     * @return If the icons of the switch are not dimmed.
     */
    public static boolean isSwitchAvailable(boolean available) {
        return available || Settings.ENABLE_AUDIO_VIDEO_SWITCH.get();
    }

    /**
     * Injection point. Replaces the call that dims the switch of a track without other version.
     */
    public static void setSwitchAlpha(View switchView, float alpha) {
        switchView.setAlpha(Settings.ENABLE_AUDIO_VIDEO_SWITCH.get() ? 1f : alpha);
    }

    private static void rememberNativeChoice() {
        QueueAccess access = queue.get();
        if (access == null || !access.patch_atvLocal()) return;
        Object[] items = access.patch_atvItems();
        int index = access.patch_atvCurrentIndex();
        if (items != null && index >= 0 && index < items.length && items[index] != null) {
            NativeChoice choice = new NativeChoice(VideoInformation.getVideoId(), access, items.clone(), index,
                    SystemClock.uptimeMillis() + MAX_WAIT_FOR_OTHER_VERSION_MILLISECONDS);
            nativeChoice = choice;
            Utils.runOnMainThreadDelayed(() -> {
                if (nativeChoice == choice) nativeChoice = null;
            }, MAX_WAIT_FOR_OTHER_VERSION_MILLISECONDS);
        }
    }

    private static void observeNativeChoice(String id) {
        NativeChoice choice = nativeChoice;
        if (choice == null || !id.equals(VideoInformation.getVideoId()) || choice.id.equals(id) || choice.queue != queue.get()
                || SystemClock.uptimeMillis() > choice.until || choice.index != choice.queue.patch_atvCurrentIndex()) return;
        Object[] items = choice.queue.patch_atvItems();
        AudioVideoModeAccess mode = lastMode.get();
        if (mode != null && !mode.patch_isAudioMode() && id.equals(videoAt(choice.queue, choice.index))
                && onlyReplaced(choice.items, items, choice.index)) {
            nativeChoice = null;
            rememberSwitch(id, choice.id);
            selectedVideo = id;
            keepVideo = true;
        }
    }

    private static void continueVideo(String id) {
        Utils.runOnMainThread(() -> {
            QueueAccess access = queue.get();
            AudioVideoModeAccess mode = lastMode.get();
            if (ReplacementPreview.verifying() || !keepVideo || busy || crossfadeBlocksSwitch() || !Settings.ENABLE_AUDIO_VIDEO_SWITCH.get()
                    || access == null || !access.patch_atvLocal() || mode == null) return;
            int index = access.patch_atvCurrentIndex();
            Object item = queueItem(access, index);
            if (item == null || PlaylistReplacement.mapped(access, index)
                    || !id.equals(VideoInformation.getVideoId())
                    || !id.equals(access.patch_atvVideoId(item))) return;
            Condition current = () -> !ReplacementPreview.verifying() && keepVideo && Settings.ENABLE_AUDIO_VIDEO_SWITCH.get()
                    && queue.get() == access && id.equals(VideoInformation.getVideoId())
                    && queueItem(access, access.patch_atvCurrentIndex()) == item
                    && !PlaylistReplacement.mapped(access, access.patch_atvCurrentIndex());
            busy = true;
            Utils.runOnBackgroundThread(() -> {
                try {
                    Track source = loadPickerTrack(id);
                    if (source == null || !isAudio(source.type) || !current.ok()) return;
                    for (Track linked : source.counterparts) {
                        if (VIDEO_TYPE.equals(linked.type) && suitableVersion(source, linked, true)
                                && containsSongTitle(source.title, linked.title)
                                && (source.artist.isEmpty() || linked.artist.isEmpty()
                                    || normalize(source.artist).equals(normalize(linked.artist)))) {
                            applyVersion(access, id, linked.videoId, true, new WeakReference<>(mode), current);
                            return;
                        }
                    }
                    Utils.runOnMainThread(() -> {
                        if (current.ok() && !mode.patch_isAudioMode()) mode.patch_setAudioMode();
                    });
                } finally {
                    busy = false;
                }
            });
        });
    }

    private static void showVersions(@Nullable QueueAccess access, Track source, List<Track> versions, boolean pictureOnly,
                                     boolean toVideo, WeakReference<AudioVideoModeAccess> mode, Condition current) {
        Activity activity = Utils.getActivity();
        if (activity == null || activity.isFinishing() || !current.ok()) return;
        dismissVersionDialog();

        EditText query = CustomDialog.createSearchBar(activity,
                str("morphe_music_audio_video_switch_search_again"), null);
        CustomDialog dialog = new CustomDialog.Builder(activity)
                .setTitle(str("morphe_music_audio_video_switch_versions"))
                .setCancelButton()
                .setNeutralButton(str("morphe_music_audio_video_switch_search_again"), () -> {
                    String keywords = query.getText().toString().trim();
                    if (keywords.isEmpty() || keywords.length() > MAX_SEARCH_KEYWORDS_LENGTH || busy || !current.ok()) {
                        return;
                    }
                    busy = true;
                    dismissVersionDialog();
                    Utils.runOnBackgroundThread(() -> {
                        try {
                            List<Track> found = searchPicker(source, toVideo, keywords);
                            Utils.runOnMainThread(() -> showVersions(access, source, found, pictureOnly, toVideo, mode, current));
                        } finally {
                            busy = false;
                        }
                    });
                })
                // An empty or too long search keeps the dialog open to correct it.
                .keepOpenOnNeutralClick()
                .build();

        LinearLayout rows = new LinearLayout(activity);
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.addView(query, marginBelow());
        if (pictureOnly) {
            rows.addView(CustomDialog.createButton(activity, str("morphe_music_audio_video_switch_current_picture"), () -> {
                if (!current.ok() || !canApplyVersion()) return;
                dialog.dismiss();
                setMode(mode, true);
            }), marginBelow());
        }
        List<WeakReference<ImageView>> artwork = new ArrayList<>();
        for (Track track : versions) {
            rows.addView(versionRow(activity, track, artwork, () -> {
                if (busy || !current.ok() || !canApplyVersion()) return;
                dialog.dismiss();
                busy = true;
                Utils.runOnBackgroundThread(() -> {
                    try {
                        applyVersion(access, source.videoId, track.videoId, toVideo, mode, current);
                    } finally {
                        busy = false;
                    }
                });
            }));
        }
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(rows);
        dialog.addContent(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        versionDialog = new WeakReference<>(dialog);
        dialog.getDialog().setOnDismissListener(ignored -> {
            if (versionDialog.get() == dialog) versionDialog = new WeakReference<>(null);
        });
        dialog.show();
        WeakReference<CustomDialog> dialogRef = new WeakReference<>(dialog);
        if (!versions.isEmpty()) Utils.runOnBackgroundThread(() -> loadArtwork(versions, artwork, dialogRef, current));
    }

    private static void dismissVersionDialog() {
        CustomDialog dialog = versionDialog.get();
        if (dialog != null) dialog.dismiss();
    }

    private static LinearLayout.LayoutParams marginBelow() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = Dim.dp8;
        return params;
    }

    /**
     * @return A version with its artwork beside its title, artist and length, which picks it when tapped.
     */
    private static View versionRow(Context context, Track track, List<WeakReference<ImageView>> artwork,
                                   Runnable onClick) {
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(Dim.dp(56));
        row.setPadding(0, Dim.dp4, 0, Dim.dp4);
        final int background = ThemeUtils.getThemeResourceId(context, android.R.attr.selectableItemBackground);
        if (background != 0) row.setBackgroundResource(background);
        row.setOnClickListener(view -> onClick.run());

        ImageView image = new ImageView(context);
        image.setImageBitmap(thumbnails.get(track.videoId));
        artwork.add(new WeakReference<>(image));
        row.addView(image, new LinearLayout.LayoutParams(Dim.dp(VERSION_THUMBNAIL_SIZE_DIP),
                Dim.dp(VERSION_THUMBNAIL_SIZE_DIP)));

        TextView details = new TextView(context);
        details.setText(versionDetails(track));
        details.setTextSize(14);
        details.setTextColor(ThemeUtils.getDialogTextColor());
        details.setPaddingRelative(Dim.dp12, 0, 0, 0);
        row.addView(details, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        return row;
    }

    private static String versionDetails(Track track) {
        StringBuilder details = new StringBuilder();
        for (String value : new String[]{track.title, track.artist, track.duration}) {
            if (value.isEmpty()) continue;
            if (Utils.isNotEmpty(details)) details.append(VERSION_DETAILS_SEPARATOR);
            details.append(value);
        }
        return details.toString();
    }

    private static void loadArtwork(List<Track> versions, List<WeakReference<ImageView>> artwork,
                                    WeakReference<CustomDialog> dialog, Condition current) {
        for (int i = 0; i < versions.size(); i++) {
            CustomDialog open = dialog.get();
            if (open == null || !open.getDialog().isShowing() || !current.ok()) return;
            Bitmap bitmap = thumbnail(versions.get(i).videoId);
            var image = artwork.get(i);
            if (bitmap != null) Utils.runOnMainThread(() -> {
                ImageView target = image.get();
                if (target != null && target.isAttachedToWindow()) target.setImageBitmap(bitmap);
            });
        }
    }

    @Nullable
    private static Bitmap thumbnail(String id) {
        Bitmap cached = thumbnails.get(id);
        if (cached != null) return cached;
        HttpURLConnection connection = null;
        try {
            connection = Requester.openConnection("https://i.ytimg.com/vi/" + id + "/default.jpg");
            connection.setConnectTimeout(THUMBNAIL_TIMEOUT_MILLISECONDS);
            connection.setReadTimeout(THUMBNAIL_TIMEOUT_MILLISECONDS);
            try (var input = connection.getInputStream()) {
                byte[] bytes = new byte[MAX_THUMBNAIL_BYTES];
                int length = 0;
                int count;
                while (length < bytes.length && (count = input.read(bytes, length, bytes.length - length)) > 0) {
                    length += count;
                }
                if (length == bytes.length) return null;
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(bytes, 0, length, options);
                if (options.outWidth <= 0 || options.outHeight <= 0
                        || options.outWidth > MAX_THUMBNAIL_WIDTH || options.outHeight > MAX_THUMBNAIL_HEIGHT) {
                    return null;
                }
                Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, length);
                if (bitmap != null) thumbnails.put(id, bitmap);
                return bitmap;
            }
        } catch (IOException ex) {
            Logger.printInfo(() -> "audio/video thumbnail unavailable: " + id, ex);
            return null;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static boolean isAudio(String type) {
        return AUDIO_TYPE.equals(type);
    }

    private static void setMode(WeakReference<AudioVideoModeAccess> modeRef, boolean video) {
        AudioVideoModeAccess mode = modeRef.get();
        if (mode == null || mode.patch_isAudioMode() != video) return;
        if (video) {
            mode.patch_restoreVideoMode();
        } else {
            stopKeepingVideo();
            mode.patch_setAudioMode();
        }
    }

    /**
     * The user chose the song, so the next tracks are no longer switched to their music video.
     */
    private static void stopKeepingVideo() {
        keepVideo = false;
        selectedVideo = null;
    }

    private static void restorePlayback(PlaybackTransfer transfer, Condition current, long switchTime) {
        if (transfer == null || !current.ok() || transfer.revision != transportRevision.get()
                || SystemClock.uptimeMillis() - switchTime > MAX_WAIT_FOR_SEEK_MILLISECONDS) return;
        MediaSession session = transfer.session.get();
        PlaybackState ready = session == null ? null : session.getController().getPlaybackState();
        if (session != playbackSession.get()) return;
        if (session != null && (ready == null || !stablePlayback(ready.getState())
                || ready.getLastPositionUpdateTime() < transfer.submittedAt)) {
            Utils.runOnMainThreadDelayed(() -> restorePlayback(transfer, current, switchTime), SEEK_RETRY_MILLISECONDS);
            return;
        }
        long length = VideoInformation.getVideoLength();
        if (transfer.position >= MIN_POSITION_TO_RESTORE_MILLISECONDS
                && VideoInformation.getVideoTime() < transfer.position
                && (length <= 0 || !VideoInformation.seekTo(playbackSeekTarget(transfer.position, length)))) {
            Utils.runOnMainThreadDelayed(() -> restorePlayback(transfer, current, switchTime), SEEK_RETRY_MILLISECONDS);
            return;
        }
        if (ready != null && transfer.state != null) {
            int action = playbackStateToRestore(transfer.state.getState(), ready.getState(),
                    transfer.revision, transportRevision.get());
            if (action == PlaybackState.STATE_PAUSED) session.getController().getTransportControls().pause();
            else if (action == PlaybackState.STATE_PLAYING) session.getController().getTransportControls().play();
        }
    }

    static long playbackSeekTarget(long position, long length) {
        // VideoInformation treats a seek at <=500 ms from the end as skip-to-end.
        return Math.min(position, Math.max(0, length - MIN_TIME_BEFORE_END_MILLISECONDS - 1));
    }

    static int playbackStateToRestore(int saved, int ready, long savedRevision, long currentRevision) {
        return stablePlayback(saved) && saved != ready && savedRevision == currentRevision
                ? saved : PlaybackState.STATE_NONE;
    }

    static boolean stablePlayback(int state) {
        return state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_PAUSED;
    }

    static QueueAccess capturedQueue() {
        return queue.get();
    }

    static void notifyQueueChanged() {
        synchronized (queueChanged) {
            queueChanged.notifyAll();
        }
    }

    static boolean requestsVideo(String id, boolean nativeAudioMode) {
        Counterpart next = switchedVersions.get(id);
        return next == null ? nativeAudioMode : next.video;
    }

    static boolean hasSelectedVideo() {
        return Settings.ENABLE_AUDIO_VIDEO_SWITCH.get() && VideoInformation.getVideoId().equals(selectedVideo);
    }

    static void rememberSwitch(String video, String audio) {
        synchronized (switchedVersions) {
            Counterpart previous = switchedVersions.remove(video);
            if (previous != null) switchedVersions.remove(previous.id, new Counterpart(video, true));
            previous = switchedVersions.remove(audio);
            if (previous != null) switchedVersions.remove(previous.id, new Counterpart(audio, false));
            switchedVersions.put(video, new Counterpart(audio, false));
            switchedVersions.put(audio, new Counterpart(video, true));
        }
    }

    static boolean onlyReplaced(Object[] before, @Nullable Object[] after, int index) {
        if (after == null || before.length != after.length || before[index] == after[index]) return false;
        for (int i = 0; i < before.length; i++) {
            if (i != index && before[i] != after[i]) return false;
        }
        return true;
    }

    /**
     * The queue's own current item is authoritative for switching; the watch-page videoId may lag
     * behind after an in-queue track change. Falls back to the watch page when no queue exists.
     */
    private static String currentQueueVideoId(QueueAccess access) {
        if (access != null) {
            try {
                String id = videoAt(access, access.patch_atvCurrentIndex());
                if (id != null) return id;
            } catch (Exception ex) {
                Logger.printException(() -> "currentQueueVideoId failure", ex);
            }
        }
        return VideoInformation.getVideoId();
    }

    /**
     * Replaces the current occurrence while preserving the other queue items.
     */
    static boolean switchInQueue(
            Context context,
            @Nullable QueueAccess access,
            String currentId,
            String targetId
    ) {
        return switchInQueue(context, access, currentId, targetId, () -> true, () -> {}, false);
    }

    static boolean switchManualInQueue(Context context, QueueAccess access, String currentId, String targetId) {
        return switchInQueue(context, access, currentId, targetId, () -> true, () -> {}, true);
    }

    private static boolean switchInQueue(Context context, @Nullable QueueAccess access, String currentId,
                                         String targetId, Condition current, Runnable prepare) {
        return switchInQueue(context, access, currentId, targetId, current, prepare, false);
    }

    private static boolean switchInQueue(Context context, QueueAccess access, String currentId,
                                         String targetId, Condition current, Runnable prepare, boolean allowDuplicate) {
        synchronized (AutoSongVersionPatch.queueEditLock) {
            return switchLocked(context, access, currentId, targetId, current, prepare, allowDuplicate);
        }
    }

    private static boolean switchLocked(Context context, QueueAccess access, String currentId,
                                        String targetId, Condition current, Runnable prepare, boolean allowDuplicate) {
        if (access == null || !access.patch_atvLocal()) return false;
        Executor executor = access.patch_atvExecutor();
        if (executor == null) return false;
        if (allowDuplicate) {
            try { if (!ManualSongReplacement.reconcile(access)) return false; }
            catch (Exception ex) { return false; }
        }
        int[] slot = {-1};
        Object[][] before = new Object[1][];
        Object[] target = new Object[1];
        boolean[] removed = {false};
        try {
            byte[] command = QueueCommand.encode(targetId, true);
            runOnQueueExecutor(executor, () -> {
                int index = access.patch_atvCurrentIndex();
                Object[] items = access.patch_atvItems();
                if (!current.ok() || capturedQueue() != access || items == null || index < 0 || index >= items.length
                        || !currentId.equals(access.patch_atvVideoId(items[index]))) return;
                for (Object item : items) {
                    if (!allowDuplicate && item != null && targetId.equals(access.patch_atvVideoId(item))) return;
                }
                before[0] = items.clone();
                slot[0] = index;
                if (allowDuplicate && !ManualSongReplacement.sent(access, before[0], items[index], targetId, index + 1)) return;
                access.patch_atvEnqueue(command);
            });
            int index = slot[0];
            if (index < 0 || !await(() -> capturedQueue() != access
                    || targetId.equals(videoAt(access, index + 1)) && (!allowDuplicate
                        || onlyInserted(before[0], access.patch_atvItems(), index, queueItem(access, index + 1))), 2_000)) return false;
            runOnQueueExecutor(executor, () -> {
                Object inserted = queueItem(access, index + 1);
                if (!current.ok() || capturedQueue() != access || access.patch_atvCurrentIndex() != index
                        || inserted == null || !targetId.equals(access.patch_atvVideoId(inserted))
                        || !onlyInserted(before[0], access.patch_atvItems(), index, inserted)) return;
                prepare.run();
                target[0] = inserted;
                dispatchMediaKeyEvent(context);
            });
            if (target[0] == null || !await(() -> capturedQueue() != access
                    || access.patch_atvCurrentIndex() == index + 1 && queueItem(access, index + 1) == target[0], 3_000)) return false;
            runOnQueueExecutor(executor, () -> {
                if (capturedQueue() != access || !access.patch_atvLocal()
                        || access.patch_atvCurrentIndex() != index + 1
                        || !onlyInserted(before[0], access.patch_atvItems(), index, target[0])) return;
                if (allowDuplicate) {
                    Object[] expected = before[0].clone(); expected[index] = target[0];
                    ManualSongReplacement.removing(expected);
                }
                var manual = allowDuplicate ? ManualSongReplacement.manualPair(access, before[0][index]) : null;
                access.patch_atvRemove(before[0][index]);
                if (allowDuplicate) ManualSongReplacement.transfer(access, before[0][index], target[0],
                        manual, manual != null && targetId.equals(manual.video()));
                removed[0] = true;
            });
            boolean confirmed = removed[0] && await(() -> capturedQueue() == access
                    && access.patch_atvCurrentIndex() == index && queueItem(access, index) == target[0]
                    && onlyReplaced(before[0], access.patch_atvItems(), index), MAX_WAIT_FOR_OTHER_VERSION_MILLISECONDS);
            if (allowDuplicate && confirmed) ManualSongReplacement.settled();
            return confirmed;
        } catch (Exception ex) {
            Logger.printException(() -> "switchInQueue failure", ex);
            return false;
        } finally {
            int index = slot[0];
            if (allowDuplicate && index >= 0 && !removed[0]) {
                try { ManualSongReplacement.reconcile(access); }
                catch (Exception ex) { Logger.printException(() -> "manual enqueue reconciliation failed", ex); }
            }
            if (index >= 0 && !removed[0]) {
                try {
                    runOnQueueExecutor(executor, () -> {
                        Object inserted = queueItem(access, index + 1);
                        if (capturedQueue() == access && access.patch_atvLocal()
                                && access.patch_atvCurrentIndex() == index && inserted != null
                                && targetId.equals(access.patch_atvVideoId(inserted))
                                && onlyInserted(before[0], access.patch_atvItems(), index, inserted)) {
                            if (allowDuplicate) ManualSongReplacement.removing(before[0]);
                            access.patch_atvRemove(inserted);

                        }
                    });
                } catch (Exception ex) {
                    Logger.printException(() -> "switchInQueue cleanup failure", ex);
                }
            }
        }
    }

    static boolean onlyInserted(Object[] before, @Nullable Object[] after, int source, Object inserted) {
        if (after == null || after.length != before.length + 1 || after[source + 1] != inserted) return false;
        for (int i = 0; i < before.length; i++) {
            if (before[i] != after[i <= source ? i : i + 1]) return false;
        }
        return true;
    }

    @Nullable
    private static Object queueItem(QueueAccess access, int index) {
        Object[] items = access.patch_atvItems();
        return items == null || index < 0 || index >= items.length ? null : items[index];
    }

    static String videoAt(QueueAccess access, int index) {
        Object[] items = access.patch_atvItems();
        if (items == null || index < 0 || index >= items.length) return null;
        return access.patch_atvVideoId(items[index]);
    }

    /** Native queue mutations only ever run on YouTube Music's own queue executor. */
    static void runOnQueueExecutor(Executor executor, Runnable task)
            throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        executor.execute(() -> {
            try {
                task.run();
            } catch (Exception ex) {
                Logger.printException(() -> "audio/video switch: queue task failed", ex);
            } finally {
                latch.countDown();
            }
        });
        if (!latch.await(5, TimeUnit.SECONDS)) {
            Logger.printDebug(() -> "audio/video switch: queue task timed out");
        }
    }

    /**
     * Waits for the condition, checks again whenever the queue changes.
     */
    static boolean await(Condition condition, long timeoutMs) {
        long deadline = SystemClock.uptimeMillis() + timeoutMs;
        while (true) {
            try {
                if (condition.ok()) return true;
            } catch (Exception ex) {
                Logger.printException(() -> "audio/video switch: queue poll failed", ex);
                return false;
            }
            long remaining = deadline - SystemClock.uptimeMillis();
            if (remaining <= 0) return false;
            try {
                synchronized (queueChanged) {
                    queueChanged.wait(Math.min(remaining, MAX_WAIT_FOR_QUEUE_CHANGE_MILLISECONDS));
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    /**
     * Dispatches a media key event via AudioManager. This is the same mechanism used by Bluetooth
     * headsets and does not require any special permissions. Both ACTION_DOWN and ACTION_UP are
     * sent, as some players ignore events without a matching up event.
     */
    static void dispatchMediaKeyEvent(Context context) {
        if (context.getSystemService(Context.AUDIO_SERVICE) instanceof AudioManager audioManager) {
            try {
                long now = SystemClock.uptimeMillis();
                audioManager.dispatchMediaKeyEvent(
                        new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_NEXT, 0));
                audioManager.dispatchMediaKeyEvent(
                        new KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_NEXT, 0));
            } catch (Exception ex) {
                Logger.printException(() -> "dispatchMediaKeyEvent failure", ex);
            }
        }
    }

    // region Background search

    private static boolean hasWarmVersions(String id) {
        SearchedTrack result = searchedTracks.get(id);
        return isBackgroundSearchEnabled() && result != null && !result.versions.isEmpty();
    }

    private static boolean isBackgroundSearchEnabled() {
        return Settings.ENABLE_AUDIO_VIDEO_SWITCH.get() && Settings.AUDIO_VIDEO_BACKGROUND_SEARCH.get();
    }

    /**
     * Keeps the found versions, so the switch needs no search and shows if a music video exists.
     */
    private static void cacheVideos(Track track, List<Track> versions) {
        // Two are enough to know if only one music video is certain.
        List<String> trusted = versions.stream()
                .filter(candidate -> isTrustedVideo(track, candidate))
                .limit(2)
                .map(Track::videoId)
                .collect(Collectors.toList());
        searchedTracks.put(track.videoId, new SearchedTrack(
                new Track(track.videoId, track.type, track.title, track.artist, List.of(), track.duration),
                versions, !trusted.isEmpty(), uniqueCandidate(trusted)));
        Utils.runOnMainThread(FoundVideoDot::update);
    }

    /**
     * If the candidate is surely the music video of the track.
     */
    private static boolean isTrustedVideo(Track track, Track candidate) {
        if (!VIDEO_TYPE.equals(candidate.type)) return false;
        if (titleCreditsMatch(track.title, track.artist, candidate.title)) return true;
        for (Track linked : track.counterparts) {
            if (linked.videoId.equals(candidate.videoId)) return true;
        }
        return !track.artist.isEmpty() && normalize(track.artist).equals(normalize(candidate.artist))
                && containsSongTitle(track.title, candidate.title);
    }

    @Nullable
    static String uniqueCandidate(List<String> trustedIds) {
        return trustedIds.size() == 1 ? trustedIds.get(0) : null;
    }

    // Reads as the condition it checks, which the callers negate to bail out.
    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    private static boolean canSearchOnNetwork() {
        return !Settings.AUDIO_VIDEO_BACKGROUND_SEARCH_WIFI_ONLY.get()
                || Utils.getNetworkType() == Utils.NetworkType.OTHER;
    }

    private static void searchInBackground(String videoId) {
        Utils.runOnMainThreadDelayed(() -> {
            // A switched track returns to the version it was switched from.
            if (!isBackgroundSearchEnabled() || searchingInBackground || busy
                    || !videoId.equals(VideoInformation.getVideoId()) || searchedTracks.containsKey(videoId)
                    || switchedVersions.containsKey(videoId)) {
                return;
            }
            if (!canSearchOnNetwork()) {
                Logger.printDebug(() -> "audio/video switch: not searching " + videoId + " on mobile data");
                return;
            }

            searchingInBackground = true;
            Utils.runOnBackgroundThread(() -> {
                try {
                    Track track = loadTrack(videoId);
                    // A music video played as a song only changes the mode, so nothing is searched.
                    if (track == null || !isAudio(track.type)) {
                        Logger.printDebug(() -> "audio/video switch: " + videoId + " is not a song in up next");
                        return;
                    }
                    List<Track> versions = findVersions(track, true, "");
                    if (!isBackgroundSearchEnabled() || !videoId.equals(VideoInformation.getVideoId())) return;
                    cacheVideos(track, versions);
                    for (Track candidate : versions) {
                        if (busy || !isBackgroundSearchEnabled() || !videoId.equals(VideoInformation.getVideoId())
                                || !canSearchOnNetwork()) break;
                        thumbnail(candidate.videoId);
                    }
                } catch (IOException ex) {
                    Logger.printInfo(() -> "audio/video switch: background search failed", ex);
                } catch (Exception ex) {
                    Logger.printException(() -> "searchInBackground failure", ex);
                } finally {
                    searchingInBackground = false;
                }
            });
        }, BACKGROUND_SEARCH_DELAY_MILLISECONDS);
    }

    /**
     * Injection point.
     */
    public static void onSwitchViewInflated(View switchView) {
        try {
            if (!Settings.ENABLE_AUDIO_VIDEO_SWITCH.get()) return;

            // A recreated player starts in the mode the app chose, not in the video switched to.
            if (hasSelectedVideo()) switchView.post(() -> {
                AudioVideoModeAccess mode = lastMode.get();
                if (mode != null && mode.patch_isAudioMode() && hasSelectedVideo()) mode.patch_restoreVideoMode();
            });
            if (isBackgroundSearchEnabled()) FoundVideoDot.add(switchView);
        } catch (Exception ex) {
            Logger.printException(() -> "onSwitchViewInflated failure", ex);
        }
    }

    /**
     * Dot on the video side of the switch, if a music video of the song was found.
     */
    private static final class FoundVideoDot extends Drawable {
        private static final int DOT_COLOR = 0xFF43A047;
        private static final float DOT_RADIUS_DIP = 2.5f;

        private static final int VIDEO_ICON_ID = ResourceUtils.getIdIdentifier("video_icon");
        private static final int VIDEO_TEXT_ID = ResourceUtils.getIdIdentifier("video_text");

        /** Main thread only. */
        private static final Set<View> views = Collections.newSetFromMap(new WeakHashMap<>());

        /** Main thread only. */
        private static boolean visible;

        private final View view;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        private FoundVideoDot(View view) {
            this.view = view;
            paint.setColor(DOT_COLOR);
        }

        static void add(View switchView) {
            // The icon or the label is shown, depending on the app version and a server flag.
            for (int id : new int[]{VIDEO_ICON_ID, VIDEO_TEXT_ID}) {
                View view = switchView.findViewById(id);
                if (view == null) continue;
                view.getOverlay().add(new FoundVideoDot(view));
                views.add(view);
            }
        }

        static void update() {
            SearchedTrack searched = searchedTracks.get(VideoInformation.getVideoId());
            boolean show = isBackgroundSearchEnabled() && searched != null && searched.hasMusicVideo;
            if (visible == show) return;
            visible = show;
            for (View view : views) {
                view.invalidate();
            }
        }

        /**
         * The icon or the text, in the coordinates of the view.
         */
        private RectF contentBounds() {
            RectF bounds = new RectF(0, 0, view.getWidth(), view.getHeight());
            if (view instanceof ImageView image && image.getDrawable() != null) {
                bounds.set(image.getDrawable().getBounds());
                image.getImageMatrix().mapRect(bounds);
                bounds.offset(image.getPaddingLeft(), image.getPaddingTop());
            } else if (view instanceof TextView text && text.getLayout() != null) {
                Layout layout = text.getLayout();
                bounds.set(layout.getLineLeft(0), layout.getLineTop(0),
                        layout.getLineRight(0), layout.getLineBottom(0));
                bounds.offset(text.getTotalPaddingLeft(), text.getTotalPaddingTop());
            }
            return bounds;
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            if (!visible) return;
            RectF bounds = contentBounds();
            float radius = DOT_RADIUS_DIP * view.getResources().getDisplayMetrics().density;
            float x = ViewDirection.isRightToLeft(view) ? bounds.left : bounds.right;
            canvas.drawCircle(x, bounds.top, radius, paint);
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
        }

        @Deprecated
        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    // endregion

    // region Finding the other version

    /**
     * The track as shown in the up next panel, with the other versions the app links to it.
     */
    @Nullable
    private static Track loadTrack(String videoId) throws Exception {
        JSONObject response = requestJson(NEXT_URL, WEB_CLIENT_NAME, WEB_CLIENT_VERSION,
                new JSONObject().put("videoId", videoId).put("isAudioOnly", true));

        List<JSONObject> wrappers = new ArrayList<>();
        collect(response, "playlistPanelVideoWrapperRenderer", wrappers);
        for (JSONObject wrapper : wrappers) {
            List<JSONObject> versions = new ArrayList<>();
            versions.add(child(wrapper, "primaryRenderer", "playlistPanelVideoRenderer"));
            JSONArray counterparts = wrapper.optJSONArray("counterpart");
            for (int i = 0; counterparts != null && i < counterparts.length(); i++) {
                versions.add(child(counterparts.optJSONObject(i), "counterpartRenderer", "playlistPanelVideoRenderer"));
            }

            Track track = null;
            List<Track> others = new ArrayList<>();
            for (JSONObject row : versions) {
                if (row == null) continue;
                Track version = panelTrack(row, List.of());
                if (videoId.equals(version.videoId)) track = version;
                else others.add(version);
            }
            if (track != null) return panelTrack(rowOf(versions, videoId), others);
        }

        List<JSONObject> rows = new ArrayList<>();
        collect(response, "playlistPanelVideoRenderer", rows);
        JSONObject row = rowOf(rows, videoId);
        return row == null ? null : panelTrack(row, List.of());
    }

    @Nullable
    private static JSONObject rowOf(List<JSONObject> rows, String videoId) {
        for (JSONObject row : rows) {
            if (row != null && videoId.equals(row.optString("videoId"))) return row;
        }
        return null;
    }

    private static Track panelTrack(JSONObject row, List<Track> counterparts) {
        JSONObject endpoint = child(row, "navigationEndpoint", "watchEndpoint");
        JSONObject byline = row.optJSONObject("longBylineText");
        JSONArray runs = byline == null ? null : byline.optJSONArray("runs");
        JSONObject firstRun = runs == null ? null : runs.optJSONObject(0);
        return new Track(
                row.optString("videoId"),
                endpoint == null ? "" : musicVideoType(endpoint),
                flatten(row.opt("title"), 0),
                firstRun == null ? "" : firstRun.optString("text"),
                counterparts,
                flatten(row.opt("lengthText"), 0)
        );
    }

    private static List<Track> findVersions(Track current, boolean toVideo, String keywords) throws Exception {
        Map<String, Track> ranked = new LinkedHashMap<>();
        if (keywords.isEmpty()) {
            for (Track track : current.counterparts) {
                if (suitableVersion(current, track, toVideo)) ranked.put(track.videoId, track);
            }
            if (current.title.isBlank()) return ranked.values().stream().limit(MAX_VERSIONS).collect(Collectors.toList());
        }

        JSONObject response;
        try {
            response = requestJson(SEARCH_URL, ANDROID_CLIENT_NAME, ANDROID_CLIENT_VERSION,
                    new JSONObject().put("query", keywords.isEmpty() ? buildQuery(current.title, current.artist) : keywords));
        } catch (Exception ex) {
            if (ranked.isEmpty()) throw ex;
            Logger.printInfo(() -> "audio/video search failed; retaining linked versions", ex);
            return ranked.values().stream().limit(MAX_VERSIONS).collect(Collectors.toList());
        }
        Map<String, Track> items = new LinkedHashMap<>();
        collectItems(response, "", null, items);
        String expectedTitle = current.title.isBlank() ? keywords : current.title;
        items.values().stream().filter(track -> !ranked.containsKey(track.videoId)
                        && suitableVersion(current, track, toVideo)
                        && containsSongTitle(expectedTitle, track.title)
                        && (current.artist.isBlank() || track.artist.isBlank()
                            || containsSongTitle(current.artist, track.artist)
                            || containsSongTitle(current.artist, track.title)))
                .sorted(java.util.Comparator.comparingInt((Track track) -> {
                    int score = VIDEO_TYPE.equals(track.type) ? 2 : 0;
                    if (toVideo && titleCreditsMatch(current.title, current.artist, track.title)) score += 12;
                    if (toVideo && hasMvLabel(track.title)) score += 4;
                    if (!current.artist.isEmpty() && normalize(current.artist).equals(normalize(track.artist))) score += 8;
                    return score;
                }).reversed())
                .limit(Math.max(0, MAX_VERSIONS - ranked.size()))
                .forEach(track -> ranked.put(track.videoId, track));
        return ranked.values().stream().limit(MAX_VERSIONS).collect(Collectors.toList());
    }

    static boolean titleCreditsMatch(String song, String artist, String title) {
        return !isOfficialAudioTitle(title) && !normalize(song).equals(normalize(artist)) && containsSongTitle(song, title)
                && containsSongTitle(artist, title) && sameVersion(song + " " + artist, title);
    }

    // Reads as the condition it checks, which the callers negate to bail out.
    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    private static boolean isOfficialAudioTitle(String title) {
        return containsSongTitle("official audio", title.replaceAll("[()\\[\\]]", " "));
    }

    private static boolean suitableVersion(Track source, Track target, boolean toVideo) {
        return VideoInformation.isVideoId(target.videoId) && !source.videoId.equals(target.videoId)
                && (!toVideo || !isOfficialAudioTitle(target.title))
                && !target.type.isEmpty() && isAudio(target.type) != toVideo
                && sameVersion(source.title, target.title);
    }

    private static String buildQuery(String title, String artist) {
        StringBuilder query = new StringBuilder(stripDecorations(title).trim());
        String channel = stripDecorations(artist)
                .replaceFirst("(?i)\\s*-\\s*Topic\\s*$", "")
                .replaceFirst("(?i)\\s*VEVO\\s*$", "")
                .trim();
        if (!channel.isEmpty() && !channel.equalsIgnoreCase(query.toString())) {
            if (Utils.isNotEmpty(query)) query.append(' ');
            query.append(channel);
        }
        return query.toString().replaceAll("\\s+", " ").trim();
    }

    private static String stripDecorations(String value) {
        if (value == null) return "";
        return value.replaceAll("\\s*[(\\[].*?[)\\]]", " ");
    }

    /**
     * A live, remix or other version is a different recording than the original.
     */
    private static boolean sameVersion(String expected, String actual) {
        return versionWords(expected).equals(versionWords(actual));
    }

    private static Set<String> versionWords(String title) {
        Set<String> words = new LinkedHashSet<>();
        for (String word : title.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (VERSION_WORDS.contains(word)) words.add(word);
        }
        return words;
    }

    static boolean containsSongTitle(String source, String candidate) {
        String title = normalize(source);
        String actual = normalize(candidate);
        if (title.isEmpty() || actual.isEmpty()) return false;
        if (title.codePoints().anyMatch(point -> Character.UnicodeScript.of(point) == Character.UnicodeScript.HAN)) {
            String expected = CharactersConverter.toSimplified(title).replace(" ", "");
            return CharactersConverter.toSimplified(actual).replace(" ", "").contains(expected);
        }
        return (" " + actual + " ").contains(" " + title + " ");
    }

    static boolean hasMvLabel(String title) {
        return MV_LABEL.matcher(Normalizer.normalize(title, Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT)).find();
    }

    static String normalize(String value) {
        String text = stripDecorations(Normalizer.normalize(value, Normalizer.Form.NFKC)).toLowerCase(Locale.ROOT);
        // Keep letters of every script.
        text = text.replaceAll("[^\\p{L}\\p{N} ]+", " ");
        return text.replaceAll("\\s+", " ").trim();
    }

    @Nullable
    private static JSONObject child(@Nullable JSONObject object, String... names) {
        for (String name : names) {
            if (object == null) return null;
            object = object.optJSONObject(name);
        }
        return object;
    }

    private static void collect(Object node, String key, List<JSONObject> out) {
        if (node instanceof JSONObject object) {
            JSONObject match = object.optJSONObject(key);
            if (match != null) {
                out.add(match);
                return;
            }
            Iterator<String> keys = object.keys();
            while (keys.hasNext()) {
                collect(object.opt(keys.next()), key, out);
            }
        } else if (node instanceof JSONArray array) {
            for (int i = 0; i < array.length(); i++) {
                collect(array.opt(i), key, out);
            }
        }
    }

    private static void collectItems(Object node, String nearestTitle, @Nullable JSONObject renderer, Map<String, Track> out) {
        if (node instanceof JSONObject object) {
            String ownTitle = directTitle(object);
            if (!ownTitle.isEmpty()) {
                nearestTitle = ownTitle;
                renderer = object;
            }

            Iterator<String> keys = object.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                Object value = object.opt(key);
                if ("watchEndpoint".equals(key) && value instanceof JSONObject endpoint) {
                    addEndpoint(endpoint, nearestTitle, renderer == null ? object : renderer, out);
                } else {
                    collectItems(value, nearestTitle, renderer, out);
                }
            }
        } else if (node instanceof JSONArray array) {
            for (int i = 0; i < array.length(); i++) {
                collectItems(array.opt(i), nearestTitle, renderer, out);
            }
        }
    }

    private static void addEndpoint(JSONObject endpoint, String nearestTitle, JSONObject row, Map<String, Track> out) {
        String videoId = endpoint.optString("videoId", "");
        if (!VideoInformation.isVideoId(videoId)) return;
        String type = musicVideoType(endpoint);

        String artist = flatten(row.opt("subtitle"), 0);
        if (artist.isEmpty()) artist = flatten(row.opt("longBylineText"), 0);
        String duration = flatten(row.opt("lengthText"), 0);
        JSONArray columns = row.optJSONArray("flexColumns");
        if (columns != null && artist.isEmpty()) {
            artist = flatten(child(columns.optJSONObject(1), "musicResponsiveListItemFlexColumnRenderer", "text"), 0);
        }
        JSONArray fixed = row.optJSONArray("fixedColumns");
        if (fixed != null && duration.isEmpty()) {
            duration = flatten(child(fixed.optJSONObject(0), "musicResponsiveListItemFixedColumnRenderer", "text"), 0);
        }
        Track existing = out.get(videoId);
        if (existing == null) {
            out.put(videoId, new Track(videoId, type, nearestTitle, artist, List.of(), duration));
        } else if (existing.type.isEmpty() || existing.title.isEmpty()) {
            out.put(videoId, new Track(videoId,
                    existing.type.isEmpty() ? type : existing.type,
                    existing.title.isEmpty() ? nearestTitle : existing.title,
                    existing.artist.isEmpty() ? artist : existing.artist, List.of(),
                    existing.duration.isEmpty() ? duration : existing.duration));
        }
    }

    static String musicVideoType(JSONObject endpoint) {
        JSONObject configs = endpoint.optJSONObject("watchEndpointMusicSupportedConfigs");
        if (configs == null) return "";
        JSONObject musicConfig = configs.optJSONObject("watchEndpointMusicConfig");
        return musicConfig == null ? "" : musicConfig.optString("musicVideoType", "");
    }

    private static String directTitle(JSONObject object) {
        String[] keys = {"title", "flexColumns", "primaryText", "secondaryText"};
        for (String key : keys) {
            if (!object.has(key)) continue;
            JSONArray columns = "flexColumns".equals(key) ? object.optJSONArray(key) : null;
            if (columns != null) {
                String text = flatten(child(columns.optJSONObject(0), "musicResponsiveListItemFlexColumnRenderer", "text"), 0);
                if (!text.isEmpty()) return text;
            }
            String text = flatten(object.opt(key), 0);
            if (!text.isEmpty()) return text;
        }
        return "";
    }

    private static String flatten(Object value, int depth) {
        if (depth > 8) return "";
        if (value instanceof String string) return string;
        if (value instanceof JSONObject object) {
            if (object.has("simpleText")) return object.optString("simpleText", "");
            for (String key : new String[]{"runs", "flexColumns", "text"}) {
                if (!object.has(key)) continue;
                String text = flatten(object.opt(key), depth + 1);
                if (!text.isEmpty()) return text;
            }
            return "";
        }
        if (value instanceof JSONArray array) {
            StringBuilder builder = new StringBuilder();
            for (int i = 0, length = array.length(); i < length; i++) {
                String text = flatten(array.opt(i), depth + 1);
                if (text.isEmpty()) continue;
                if (Utils.isNotEmpty(builder)) builder.append(' ');
                builder.append(text);
            }
            return builder.toString();
        }
        return "";
    }

    private static JSONObject requestJson(String url, String clientName, String clientVersion,
                                          JSONObject payload) throws Exception {
        HttpURLConnection connection = Requester.openConnection(url);
        connection.setConnectTimeout(10_000);
        connection.setReadTimeout(15_000);
        connection.setRequestProperty("User-Agent", USER_AGENT);

        JSONObject client = new JSONObject()
                .put("clientName", clientName)
                .put("clientVersion", clientVersion)
                .put("hl", "en")
                .put("gl", "US");
        if (ANDROID_CLIENT_NAME.equals(clientName)) client.put("androidSdkVersion", 34);
        byte[] body = payload.put("context", new JSONObject().put("client", client))
                .toString()
                .getBytes(StandardCharsets.UTF_8);
        connection.setRequestMethod("POST");
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        try (OutputStream output = connection.getOutputStream()) {
            output.write(body);
        }

        final int status = connection.getResponseCode();
        if (status < 400) {
            return Requester.parseJSONObject(connection);
        }
        return new JSONObject(Requester.parseErrorString(connection));
    }

    // endregion
}
