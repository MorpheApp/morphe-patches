/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2269
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics;

import static app.morphe.extension.shared.StringRef.str;

import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Predicate;

import app.morphe.extension.assistant.LyricsEmbeddingBridge;
import app.morphe.extension.music.patches.lyrics.derive.LyricsOutputDevice;
import app.morphe.extension.music.patches.lyrics.derive.LyricsOutputDeviceMonitor;
import app.morphe.extension.music.patches.lyrics.derive.SectionDetector;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsBracketSplitter;
import app.morphe.extension.music.patches.lyrics.model.LyricsEmbeddingIndex;
import app.morphe.extension.music.patches.lyrics.model.LyricsFilter;
import app.morphe.extension.music.patches.lyrics.model.LyricsFilterDefaults;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.LyricsPreference;
import app.morphe.extension.music.patches.lyrics.model.MetadataCleaner;
import app.morphe.extension.music.patches.lyrics.model.MiniLyricsFormatter;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.model.TrackVersion;
import app.morphe.extension.music.patches.lyrics.model.Word;
import app.morphe.extension.music.patches.lyrics.ui.LyricsPaletteCache;
import app.morphe.extension.music.patches.lyrics.requests.DeezerProvider;
import app.morphe.extension.music.patches.lyrics.requests.LRCRedProvider;
import app.morphe.extension.music.patches.lyrics.requests.LocalLyricsFetcher;
import app.morphe.extension.music.patches.lyrics.requests.LunaBeatProvider;
import app.morphe.extension.music.patches.lyrics.requests.LyricsProvider;
import app.morphe.extension.music.patches.lyrics.requests.LyricsRequests;
import app.morphe.extension.music.patches.lyrics.storage.DownloadedLyricsStore;
import app.morphe.extension.music.patches.lyrics.storage.ImportedLyricsStore;
import app.morphe.extension.music.patches.lyrics.storage.LyricsCache;
import app.morphe.extension.music.patches.lyrics.storage.LyricsDeviceOffsetStore;
import app.morphe.extension.music.patches.lyrics.storage.TrackOffsetStore;
import app.morphe.extension.music.patches.lyrics.ui.LyricsPanelInstaller;
import app.morphe.extension.music.patches.lyrics.utils.CharactersConverter;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.LocalMedia;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.theme.ThemeFilterPatch;

/**
 * Fetches lyrics for the current track and tracks playback position.
 *
 * <p>Position is extrapolated from the last {@link PlaybackState} update; the ~1 Hz
 * {@link VideoInformation#getVideoTime()} hook only re-anchors when ahead, or far behind
 * while {@link PlaybackState} is quiet. Seeks and play/pause re-anchor via {@link #onSetPlaybackState}.
 */
public final class LyricsManager {

    private static final LyricsManager INSTANCE = new LyricsManager();
    private static final LyricsDisplayState DISPLAY_STATE = new LyricsDisplayState();
    private static final long PENDING_COMMIT_MS = 1500;
    private static final long REBINDING_CONFIRM_MS = 1500;
    /** Shorter tracks are too short for where the lyrics end to say anything. */
    private static final int MIN_CUT_OFF_CHECK_SECONDS = 60;
    /** Lyrics ending before 15% of the track are taken as cut off. */
    private static final long MIN_COMPLETE_MS_PER_SECOND = 150;
    private static final int FIRST_PAINT_HOLD_MS = 800;
    private final ExecutorService lookupExecutor = Executors.newFixedThreadPool(8);
    private final ExecutorService fetchExecutor = Executors.newFixedThreadPool(16);
    private final Set<Future<?>> activeFetches = ConcurrentHashMap.newKeySet();
    private final List<Listener> listeners = new ArrayList<>(2);
    /**
     * Incremented for every track change so that a late response for a previous
     * track is discarded instead of being shown for the current one.
     */
    private final AtomicInteger requestId = new AtomicInteger();
    private final PriorityQueue<ScoredCandidate> candidateQueue = new PriorityQueue<>();
    private final Set<String> shownFingerprints = ConcurrentHashMap.newKeySet();
    private final Map<String, Lyrics> filteredCache =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(32));
    @Nullable
    private volatile TrackInfo currentTrack;

    private record SectionTarget(Lyrics lyrics, TrackInfo track) {
    }

    private record PendingSections(List<String> sections, SectionTarget target) {
    }

    @Nullable
    private volatile SectionTarget autoSectionTarget;

    @Nullable
    private volatile SectionTarget manualSectionTarget;

    @Nullable
    private volatile PendingSections pendingSections;

    /** Volatile so a provider fetch thread can compare its captured id to the binding. */
    private volatile String currentVideoId = "";

    /** Metadata of the current track, kept so it can be read again as the song of an album. */
    @Nullable
    private MediaMetadata currentMetadata;

    /** Content/file URI of the currently displayed track, when played from local storage. */
    @Nullable
    private volatile Uri currentMediaUri;

    /** Version of the current track, for {v} of the track format. Null until it is looked up. */
    @Nullable
    private volatile TrackVersion currentVersion;

    /** Raw (un-cleaned) title/artist of the current track, used for the MediaStore lookup. */
    @Nullable
    private String currentRawTitle;
    @Nullable
    private String currentRawArtist;

    @Nullable
    private PendingTrack pendingTrack;

    private int pendingCommitGeneration;

    @Nullable
    private volatile Lyrics currentLyrics;
    /** Raw (pre-display-filter) lyrics corresponding to {@link #currentLyrics}, for offline write-back. */
    @Nullable
    private volatile Lyrics currentRawLyrics;

    @Nullable
    private volatile List<SkipSegments.Seg> displaySegs;

    @Nullable
    private volatile String displaySegsVideoId;

    /**
     * The candidate segment the open submit dialog previews: playback time counts it
     * exactly like a stored segment until the dialog dismisses and
     * {@link #clearDialogSegment()} runs. Null while no dialog is up.
     */
    @Nullable
    private volatile SkipSegments.Seg dialogPreviewSeg;

    @Nullable
    private volatile String dialogPreviewVideoId;

    private volatile State state = State.IDLE;
    private final PlaybackClock clock = new PlaybackClock();
    private int explicitSeekGeneration;
    private int temporaryOffsetMs = 0;
    /** Saved manual timing offset of the currently active audio output device. */
    private volatile int deviceOffsetMs = 0;
    private volatile boolean phase2Done;
    /**
     * Set to the id of a lookup whose job is only to fill the queue, because the lyric
     * remembered for the track is already on screen. Cleared as soon as the user asks for
     * a different candidate.
     */
    private volatile int suppressForRequest = -1;
    /** Fingerprints of the candidates the user left in order for this track, in that order. */
    @Nullable
    private volatile List<String> rememberedQueue;
    /** Custom search terms remembered for this track, or null when the default terms were used. */
    @Nullable
    private volatile String searchQueryTitle;
    @Nullable
    private volatile String searchQueryArtist;
    /**
     * Fingerprint the remembered lyric had before it was written to disk. Writing drops the raw
     * text the fingerprint was taken from, so this is what tells a later lookup that the lyric
     * it just found is the one already on screen.
     */
    @Nullable
    private volatile String preferredFingerprint;
    /** Whether the user picked the lyric on screen, instead of it being what a lookup found first. */
    private volatile boolean chosenByUser;
    /** The lyric a re-time replaced, so tapping the credit line can put it back. */
    @Nullable
    private volatile SyncPatch activeSyncPatch;
    /**
     * The video id the running lookup belongs to, captured on the thread that starts it:
     * {@link VideoInformation} is not volatile, so a background thread must not read it after
     * another video has started. It names the remembered preference of the playback.
     */
    @Nullable
    private volatile String preferenceVideoId;
    /** Captured binding of the running lookup, read by video-id providers instead of the global hook. */
    @Nullable
    private volatile LyricsProvider.RequestContext lookupContext;
    /**
     * The video id the running load belongs to, so {@link #ensureLoadedForCurrentVideo}
     * can tell that playback reached another video without one of the track events
     * starting a load for it: metadata can arrive empty or not at all on an auto-switch.
     */
    private String loadedForVideoId = "";
    /**
     * The video the lyrics on screen belong to. {@link #currentVideoId} is the video the
     * current track was committed for, which is not the same one while a rebinding still
     * keeps the lyric of the video that played before.
     */
    private String lyricsVideoId = "";
    @Nullable
    private String unconfirmedVideoId;
    /** Volatile so a queued preference write can check it on the lookup thread. */
    private volatile int rebindingGeneration;
    private boolean staleLyricsDropped;

    private LyricsManager() {
        VideoInformation.addVideoIdListener(videoId -> reloadCurrentTrack());
        LyricsPanelInstaller.registerSettingsListener();
        LyricsOutputDeviceMonitor.register(this::onOutputDeviceChanged);
        runOnFetchThread(LunaBeatProvider::preloadIndex);
        runOnFetchThread(() -> {
            MetadataCleaner.resolveSettingBlocking(LyricsFilterDefaults.LYRICS_CUSTOM_REGEX.get());
            MetadataCleaner.resolveSettingBlocking(LyricsFilterDefaults.LYRICS_TEXT_FILTER.get());
            MetadataCleaner.resolveSettingBlocking(LyricsFilterDefaults.LYRICS_CREDIT_LINE_REGEX.get());
            if (LyricsFilterDefaults.LYRICS_EMBEDDING_FILTER.get()) {
                // Protection and word-cloud exclusion use these dialogs too; they may hold a URL.
                MetadataCleaner.resolveSettingBlocking(
                        Settings.LYRICS_WORD_CLOUD_PROPER_NOUNS.get());
                MetadataCleaner.resolveSettingBlocking(
                        Settings.LYRICS_WORD_CLOUD_STOPWORDS.get());
                LyricsEmbeddingIndex.prepare(Utils.getContext(),
                        this::reloadAfterSettingsChange);
            }
        });
    }

    private static void runContained(Runnable body) {
        try {
            body.run();
        } catch (Throwable ex) {
            Logger.printDebug(() -> "runContained failure: " + ex);
        }
    }

    public static LyricsManager getInstance() {
        return INSTANCE;
    }

    public static LyricsDisplayState displayState() {
        return DISPLAY_STATE;
    }

    private <T> Future<T> submitFetch(int id, CompletionService<T> service,
                                      Callable<T> fetch) {
        Future<T> future = service.submit(() -> id == requestId.get() ? fetch.call() : null);
        activeFetches.add(future);
        // The track can change between submission and registration.
        if (id != requestId.get()) {
            future.cancel(true);
            activeFetches.remove(future);
        }
        return future;
    }

    private void cancelPendingFetches() {
        for (Future<?> future : activeFetches) {
            future.cancel(true);
            activeFetches.remove(future);
        }
        SkipSegments.cancelQueuedExcept(currentVideoId);
    }

    private void finishFetches(List<? extends Future<?>> futures) {
        for (Future<?> future : futures) {
            if (!future.isDone()) future.cancel(true);
            activeFetches.remove(future);
        }
    }

    private long trackDurationMs() {
        TrackInfo track = currentTrack;
        return track != null && track.durationSeconds() > 0
                ? (long) (track.durationSeconds() * 1000.0)
                : Long.MAX_VALUE;
    }

    /**
     * Looks up the track's version on Deezer, only when the miniplayer or the media session
     * show the track format, and it has {v}. If the lookup fails, the title shows without {v}.
     */
    private void requestVersion(TrackInfo track) {
        if (!Settings.LYRICS_ENABLED.get()
                || !(Settings.LYRICS_MINIPLAYER.get() || Settings.LYRICS_MEDIASESSION.get())
                || !MiniLyricsFormatter.usesVariant(Settings.LYRICS_MINI_TRACK_FORMAT.get())) {
            return;
        }
        TrackInfo query = TrackVersion.query(track, currentRawTitle, currentRawArtist);
        runOnLookupThread(() -> {
            TrackVersion version;
            try {
                version = DeezerProvider.fetchVersion(query);
            } catch (Exception ex) {
                Logger.printInfo(() -> "Deezer version lookup failed", ex);
                return;
            }
            if (track.equals(currentTrack)) {
                currentVersion = version;
            }
        });
    }

    private void runOnLookupThread(Runnable body) {
        lookupExecutor.execute(() -> runContained(body));
    }

    private void runOnFetchThread(Runnable body) {
        fetchExecutor.execute(() -> runContained(body));
    }

    public void addListener(Listener listener) {
        Utils.verifyOnMainThread();
        if (!listeners.contains(listener)) {
            listeners.add(listener);
        }
        listener.onLyricsChanged(state, currentLyrics);
    }

    public void removeListener(Listener listener) {
        Utils.verifyOnMainThread();
        listeners.remove(listener);
    }

    @Nullable
    public TrackInfo getCurrentTrack() {
        return currentTrack;
    }

    @Nullable
    public TrackVersion getCurrentVersion() {
        return currentVersion;
    }

    @Nullable
    public String getCurrentRawTitle() {
        return currentRawTitle;
    }

    /** The track's untouched metadata artist; see {@link #getCurrentRawTitle()}. */
    @Nullable
    public String getCurrentRawArtist() {
        return currentRawArtist;
    }

    /** Whether lyrics for the current track are loaded and ready to show. */
    public boolean hasLyrics() {
        Lyrics current = currentLyrics;
        return state == State.LOADED && current != null && !current.isEmpty();
    }

    /** Whether the lookup is done, so the panel shows either the lyrics or why there are none. */
    public boolean isLookupDone() {
        State current = state;
        return current != State.IDLE && current != State.LOADING;
    }

    /** The filtered, display-ready lyrics for the current track, or null. */
    @Nullable
    public Lyrics getCurrentLyrics() {
        return currentLyrics;
    }

    private void resetPosition() {
        resetPositionAt(SystemClock.uptimeMillis());
    }

    void resetPositionAt(long now) {
        clock.reset(now);
    }

    /** Global + per-track + per-device timing correction; excludes the miniplayer display look-ahead. */
    public long getSyncedOffsetMs() {
        return (long) Settings.LYRICS_OFFSET_MS.get() + (long) temporaryOffsetMs + (long) deviceOffsetMs;
    }

    /**
     * Current playback position on the released-audio timeline: while the segment switch
     * is on, the time of sponsor block segments already passed is removed first, then the
     * combined timing offset is applied.
     */
    public long getPositionMs() {
        return SkipSegments.contentMs(computeExpectedPositionMs(), syncSegs()) - getSyncedOffsetMs();
    }

    public long getVideoPositionMs() {
        return computeExpectedPositionMs();
    }

    private long computeExpectedPositionMs() {
        return computeExpectedPositionAt(VideoInformation.getVideoTime(), SystemClock.uptimeMillis());
    }

    long computeExpectedPositionAt(long videoTime, long now) {
        return clock.expectedPositionAt(videoTime, now, trackDurationMs());
    }

    public int getTemporaryOffsetMs() {
        return temporaryOffsetMs;
    }

    public int getDeviceOffsetMs() {
        return deviceOffsetMs;
    }

    @Nullable
    public LyricsOutputDevice getCurrentOutputDevice() {
        return LyricsOutputDeviceMonitor.getCurrent();
    }

    public void onOutputDeviceChanged(@Nullable LyricsOutputDevice device) {
        deviceOffsetMs = device == null ? 0 : LyricsDeviceOffsetStore.get(device.key());
        notifyTemporaryOffsetChanged((int) getSyncedOffsetMs());
    }

    public void setDeviceOffsetMs(int ms) {
        LyricsOutputDevice device = LyricsOutputDeviceMonitor.getCurrent();
        if (device == null || device.key().isEmpty()) {
            return;
        }
        final int clamped = LyricsDeviceOffsetStore.clamp(ms);
        deviceOffsetMs = clamped;
        runOnLookupThread(() -> LyricsDeviceOffsetStore.put(device.key(), clamped));
        notifyTemporaryOffsetChanged((int) getSyncedOffsetMs());
    }

    public void setTemporaryOffsetMs(int ms) {
        temporaryOffsetMs = ms;
        notifyTemporaryOffsetChanged((int) getSyncedOffsetMs());
    }

    /** Called after saved offsets are cleared so the in-session value is not written back. */
    public void clearTemporaryOffsetMs() {
        temporaryOffsetMs = 0;
        deviceOffsetMs = 0;
        notifyTemporaryOffsetChanged((int) getSyncedOffsetMs());
    }

    private void notifyTemporaryOffsetChanged(int ms) {
        for (Listener listener : new ArrayList<>(listeners)) {
            try {
                listener.onTemporaryOffsetChanged(ms);
            } catch (Exception ex) {
                Logger.printException(() -> "Temporary offset listener failure", ex);
            }
        }
    }

    /** Called from the panel when the track is about to change or to go away, not per drag frame. */
    public void persistTemporaryOffsetMs() {
        TrackInfo track = currentTrack;
        if (track == null) {
            return;
        }
        final int ms = temporaryOffsetMs;
        runOnLookupThread(() -> TrackOffsetStore.put(track, ms));
    }

    /** Main thread. */
    public boolean isPlaying() {
        return clock.isPlaying();
    }

    /** Main thread. */
    public float getPlaybackSpeed() {
        return clock.getPlaybackSpeed();
    }

    /** The artwork of the current media session track for a window of the app, null if it has none. Main thread. */
    @Nullable
    public Bitmap getCurrentArtworkBitmap() {
        MediaMetadata metadata = currentMetadata;
        if (metadata == null) {
            return null;
        }
        Bitmap artwork = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (artwork == null) artwork = metadata.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if (artwork == null) artwork = metadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        return artwork != null && !artwork.isRecycled() ? ThemeFilterPatch.getWindowArtwork(artwork) : null;
    }

    /** Injection point; main thread. */
    public void onSetMetadata(@Nullable MediaMetadata metadata) {
        Utils.verifyOnMainThread();
        if (metadata == null) {
            return;
        }
        currentMetadata = metadata;
        LyricsPaletteCache.refresh();
        loadTrackOf(metadata);
        ensureLoadedForCurrentVideo();
    }

    /**
     * The song of an album, and the video id of the app itself, can both land after the metadata
     * of a track, so the track is read again whenever either of them arrives.
     */
    public void reloadCurrentTrack() {
        Utils.runOnMainThread(() -> {
            MediaMetadata metadata = currentMetadata;
            if (metadata != null) {
                loadTrackOf(metadata);
            }
            ensureLoadedForCurrentVideo();
        });
    }

    public void reloadAfterSettingsChange() {
        loadedForVideoId = "";
        unconfirmedVideoId = null;
        rebindingGeneration++;
        staleLyricsDropped = false;
        reloadCurrentTrack();
    }

    private void loadTrackOf(MediaMetadata metadata) {
        if (!Settings.LYRICS_ENABLED.get()) {
            return;
        }

        String rawTitle = metadata.getString(MediaMetadata.METADATA_KEY_TITLE);
        String rawArtist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST);
        if (rawTitle == null || rawTitle.trim().isEmpty() || rawArtist == null || rawArtist.trim().isEmpty()) {
            // A later event names this video, so there is nothing to look up yet and the
            // lyric on screen belongs to whatever played before.
            dropStaleLyrics();
            return;
        }

        int durationSeconds = (int) (metadata.getLong(MediaMetadata.METADATA_KEY_DURATION) / 1000);

        String[] parsed = MetadataCleaner.parseCleanTitleAndArtist(rawTitle, rawArtist);
        String effectiveTitle = parsed[1];
        String effectiveArtist = parsed[0];

        TrackInfo track = new TrackInfo(
                effectiveTitle,
                effectiveArtist,
                MetadataCleaner.cleanAlbum(metadata.getString(MediaMetadata.METADATA_KEY_ALBUM)),
                durationSeconds
        );

        if (!track.hasTitleAndArtist()) {
            return;
        }

        Uri mediaUri = LocalMedia.getMediaUri(metadata);
        String mediaId = metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID);
        String videoId = resolveBindingVideoId(mediaId, VideoInformation.getVideoId());
        if (Settings.LYRICS_SB_MATCHING.get()
                && !LocalMedia.isLocalUri(mediaUri) && durationSeconds > 0) {
            SkipSegments.prefetch(videoId);
        }
        TrackInfo existingTrack = currentTrack;
        if (track.equals(existingTrack)) {
            if (pendingTrack != null && pendingTrack.track().equals(track)) {
                cancelPendingTrack();
                notifyTrackTransition(false);
            }
            if (videoId.equals(currentVideoId)) {
                currentRawTitle = rawTitle;
                currentRawArtist = rawArtist;
                currentMediaUri = mediaUri;
                if (track.durationSeconds() > 0
                        && track.durationSeconds() != existingTrack.durationSeconds()) {
                    currentTrack = track;
                }
                if (staleLyricsDropped && unconfirmedVideoId == null) {
                    deferTrackRebinding(videoId, rawTitle, rawArtist, mediaUri);
                } else {
                    notifyTrackTransition(false);
                }
                return;
            }
            currentRawTitle = rawTitle;
            currentRawArtist = rawArtist;
            currentMediaUri = mediaUri;
            deferTrackRebinding(videoId, rawTitle, rawArtist, mediaUri);
            return;
        }
        if (existingTrack == null || durationSeconds > 0 || !videoId.equals(currentVideoId)) {
            cancelPendingTrack();
            commitTrackChange(track, rawTitle, rawArtist, mediaUri, videoId, false);
            return;
        }
        setPendingTrack(track, rawTitle, rawArtist, mediaUri, videoId);
    }

    /**
     * Picks the video id a metadata event binds the track to. Prefers the authoritative
     * {@code METADATA_KEY_MEDIA_ID}, falling back to the player's id hook. Pure, for unit testing.
     *
     * @param mediaId  {@code METADATA_KEY_MEDIA_ID} of the metadata event, or null.
     * @param globalId {@link VideoInformation#getVideoId()} at the time of the event.
     * @return The id to bind this track to; never null (empty when neither is known).
     */
    static String resolveBindingVideoId(@Nullable String mediaId, String globalId) {
        if (VideoInformation.isVideoId(mediaId)) {
            return mediaId;
        }
        return globalId == null ? "" : globalId;
    }

    /**
     * Starts the load a track event failed to start: on an automatic switch the metadata
     * can arrive empty or not at all, so nothing loads the video that is actually playing
     * until the refresh button is pressed. The video id the last load started for is the
     * marker, which makes this idempotent across the events that do arrive.
     */
    private void ensureLoadedForCurrentVideo() {
        if (!Settings.LYRICS_ENABLED.get() || currentTrack == null || pendingTrack != null
                || unconfirmedVideoId != null) {
            return;
        }
        String videoId = VideoInformation.getVideoId();
        if (videoId.isEmpty() || videoId.equals(loadedForVideoId)) {
            return;
        }
        currentVideoId = videoId;
        load(currentTrack, true);
    }

    /**
     * Holds the track while playback reached a video the metadata events have not
     * described yet: the session reports the previous video's metadata first, so
     * deferring lets the next event name the new video before anything is committed.
     */
    private void deferTrackRebinding(String videoId, String rawTitle, String rawArtist,
                                     @Nullable Uri mediaUri) {
        unconfirmedVideoId = videoId;
        rebindingGeneration++;
        final int generation = rebindingGeneration;
        Utils.runOnMainThreadDelayed(() -> confirmTrackRebinding(generation,
                rawTitle, rawArtist, mediaUri), REBINDING_CONFIRM_MS);
    }

    /**
     * Binds the current track to the video playback reached, keeping its lyric. Runs
     * once the metadata events have had their chance to name the new video.
     */
    private void confirmTrackRebinding(int generation, String rawTitle,
                                       String rawArtist, @Nullable Uri mediaUri) {
        if (generation != rebindingGeneration || unconfirmedVideoId == null) {
            return;
        }
        String target = unconfirmedVideoId;
        unconfirmedVideoId = null;
        if (!target.equals(VideoInformation.getVideoId())) {
            return;
        }
        TrackInfo track = currentTrack;
        if (track == null) {
            return;
        }
        commitTrackChange(track, rawTitle, rawArtist, mediaUri, target, true);
    }

    private void dropStaleLyrics() {
        String videoId = VideoInformation.getVideoId();
        if (videoId.isEmpty()) {
            return;
        }
        // The lyric on screen belongs to this very video and nothing awaits another, so
        // nothing is stale.
        if (videoId.equals(lyricsVideoId) && unconfirmedVideoId == null) {
            return;
        }
        unconfirmedVideoId = null;
        rebindingGeneration++;
        requestId.incrementAndGet();
        currentVideoId = videoId;
        cancelPendingFetches();
        cancelPendingTrack();
        suppressForRequest = -1;
        loadedForVideoId = videoId;
        // A lookup that was still loading is cancelled above, so it also has to be loaded again.
        if (state == State.LOADING || state == State.INSTRUMENTAL || hasLyrics()) {
            staleLyricsDropped = true;
        }
        setState(State.NOT_FOUND, null);
    }

    private void commitTrackChange(TrackInfo track, String rawTitle, String rawArtist,
                                   @Nullable Uri mediaUri, String videoId, boolean sameTrack) {
        unconfirmedVideoId = null;
        rebindingGeneration++;
        currentRawTitle = rawTitle;
        currentRawArtist = rawArtist;
        currentMediaUri = mediaUri;
        currentTrack = track;
        currentVideoId = videoId;
        if (!sameTrack) {
            currentVersion = null;
            requestVersion(track);
            // A re-time of the previous track is not revertible from the new one.
            activeSyncPatch = null;
        }
        // Only reached on a real track change, so a loop cannot discard the offset it comes round for again.
        temporaryOffsetMs = TrackOffsetStore.get(track);
        // A rebinding keeps the previous track's lyric, which is what makes it worth
        // telling apart from the video the track was committed for.
        if (!sameTrack) {
            lyricsVideoId = videoId;
        }
        resetPosition();
        load(track, sameTrack);
    }

    private void setPendingTrack(TrackInfo track, String rawTitle, String rawArtist,
                                 @Nullable Uri mediaUri, String videoId) {
        if (pendingTrack != null && pendingTrack.track().equals(track)) {
            return;
        }
        pendingCommitGeneration++;
        pendingTrack = new PendingTrack(track, rawTitle, rawArtist, mediaUri, videoId);
        notifyTrackTransition(true);
        final int generation = pendingCommitGeneration;
        Utils.runOnMainThreadDelayed(() -> {
            if (generation != pendingCommitGeneration || pendingTrack == null) {
                return;
            }
            commitPendingTrack();
        }, PENDING_COMMIT_MS);
    }

    private void cancelPendingTrack() {
        if (pendingTrack == null) {
            return;
        }
        pendingCommitGeneration++;
        pendingTrack = null;
    }

    private void commitPendingTrack() {
        PendingTrack pending = pendingTrack;
        if (pending == null) {
            return;
        }
        pendingTrack = null;
        pendingCommitGeneration++;
        commitTrackChange(pending.track(), pending.rawTitle(), pending.rawArtist(),
                pending.mediaUri(), pending.videoId(), false);
    }

    /** Injection point; main thread. Immediately freezes word-sync when MedialibPlayer pauses. */
    public void onPauseVideo() {
        Utils.verifyOnMainThread();
        onPauseVideoAt(SystemClock.uptimeMillis());
    }

    void onPauseVideoAt(long now) {
        clock.onPause(now, trackDurationMs());
        notifyPlaybackStateChanged();
    }

    /** Injection point; main thread. Immediately resumes word-sync when MedialibPlayer plays. */
    public void onPlayVideo() {
        Utils.verifyOnMainThread();
        onPlayVideoAt(SystemClock.uptimeMillis());
        ensureLoadedForCurrentVideo();
    }

    void onPlayVideoAt(long now) {
        clock.onPlay(now, trackDurationMs());
        notifyPlaybackStateChanged();
    }

    /** Injection point; main thread. */
    public void onSetPlaybackState(@Nullable PlaybackState playbackState) {
        Utils.verifyOnMainThread();
        if (playbackState == null) {
            return;
        }
        applyPlaybackState(
                playbackState.getState(),
                playbackState.getPosition(),
                playbackState.getPlaybackSpeed(),
                VideoInformation.getVideoTime(),
                SystemClock.uptimeMillis()
        );
        ensureLoadedForCurrentVideo();
    }

    void applyPlaybackState(int state, long newPosition, float speed, long videoTime, long now) {
        clock.applyPlaybackState(state, newPosition, speed, videoTime, now, trackDurationMs());
        notifyPlaybackStateChanged();
    }

    public void notifyExplicitSeek(long videoTimeMs) {
        Utils.verifyOnMainThread();
        notifyExplicitSeekAt(videoTimeMs, SystemClock.uptimeMillis());
    }

    void notifyExplicitSeekAt(long videoTimeMs, long now) {
        clock.onSeek(videoTimeMs, now, trackDurationMs());
        explicitSeekGeneration++;
        notifyExplicitSeekListeners(getPositionMs());
    }

    public int getExplicitSeekGeneration() {
        return explicitSeekGeneration;
    }

    public boolean isExplicitSeekSettling() {
        return clock.isExplicitSeekSettling();
    }

    private void notifyExplicitSeekListeners(long lyricPositionMs) {
        for (Listener listener : new ArrayList<>(listeners)) {
            try {
                listener.onExplicitSeek(lyricPositionMs);
            } catch (Exception ex) {
                Logger.printException(() -> "Explicit seek listener failure", ex);
            }
        }
    }

    private void notifyPlaybackStateChanged() {
        final boolean playing = clock.isPlaying();
        for (Listener listener : new ArrayList<>(listeners)) {
            try {
                listener.onPlaybackStateChanged(playing);
            } catch (Exception ex) {
                Logger.printException(() -> "Playback state listener failure", ex);
            }
        }
    }

    private void notifyTrackTransition(boolean transitioning) {
        for (Listener listener : new ArrayList<>(listeners)) {
            try {
                listener.onTrackTransition(transitioning);
            } catch (Exception ex) {
                Logger.printException(() -> "Track transition listener failure", ex);
            }
        }
    }

    public void onDisplayedTrackChanged(@Nullable String title, @Nullable String artist, @Nullable Uri mediaUri) {
        Utils.verifyOnMainThread();
        // The mini player reports the track before it checks whether the feature is on,
        // so it must not be what decides to look lyrics up.
        if (!Settings.LYRICS_ENABLED.get()) {
            return;
        }
        if (title == null || title.trim().isEmpty() || artist == null || artist.trim().isEmpty()) {
            return;
        }

        String[] parsed = MetadataCleaner.parseCleanTitleAndArtist(title, artist);
        String cleanedTitle = parsed[1];
        String cleanedArtist = parsed[0];
        if (cleanedTitle == null || cleanedTitle.isEmpty() || cleanedArtist == null || cleanedArtist.isEmpty()) {
            return;
        }

        TrackInfo current = currentTrack;
        if (current != null
                && Objects.equals(current.title(), cleanedTitle)
                && Objects.equals(current.artist(), cleanedArtist)) {
            currentRawTitle = title;
            currentRawArtist = artist;
            if (mediaUri != null) {
                currentMediaUri = mediaUri;
            }
            return;
        }

        TrackInfo previous = currentTrack;
        TrackInfo track = new TrackInfo(cleanedTitle, cleanedArtist,
                previous == null ? "" : previous.album(),
                previous == null ? 0 : previous.durationSeconds());
        if (previous == null) {
            commitTrackChange(track, title, artist, mediaUri,
                    VideoInformation.getVideoId(), false);
            return;
        }
        if (pendingTrack != null && track.equals(pendingTrack.track())) {
            return;
        }
        setPendingTrack(track, title, artist, mediaUri, VideoInformation.getVideoId());
    }

    private void load(TrackInfo track, boolean keepLyrics) {
        final int id = requestId.incrementAndGet();
        cancelPendingFetches();
        Lyrics current = currentLyrics;
        setState(State.LOADING, keepLyrics ? current : null);
        if (!keepLyrics) {
            currentRawLyrics = null;
        }

        synchronized (candidateQueue) {
            candidateQueue.clear();
            phase2Done = false;
        }
        shownFingerprints.clear();
        filteredCache.clear();
        suppressForRequest = -1;
        staleLyricsDropped = false;
        preferredFingerprint = null;
        chosenByUser = false;
        rememberedQueue = null;
        activeSyncPatch = null;
        searchQueryTitle = null;
        searchQueryArtist = null;
        LyricsRequests.setCustomMatchMode(false);
        LyricsProvider.RequestContext context = captureLookupContext();
        lookupContext = context;
        preferenceVideoId = context.videoId() != null ? context.videoId() : "";
        loadedForVideoId = preferenceVideoId;
        displaySegs = null;
        autoSectionTarget = null;
        manualSectionTarget = null;
        pendingSections = null;

        // Started after this track's own lookup is on its way, so they never wait on
        // each other.
        LyricsPrefetcher.prefetchSuccessorOf(preferenceVideoId);

        runOnLookupThread(() -> runProviderLookup(id, track));
    }

    /**
     * Captures the video binding for a lookup on the main thread, before any background work.
     * Prefers the committed media id and falls back to the player's hook only when needed.
     */
    private LyricsProvider.RequestContext captureLookupContext() {
        String videoId = currentVideoId;
        if (!VideoInformation.isVideoId(videoId)) {
            videoId = VideoInformation.getVideoId();
        }
        if (!VideoInformation.isVideoId(videoId)) {
            return LyricsProvider.RequestContext.none();
        }
        final long lengthMs = VideoInformation.getVideoLength();
        return new LyricsProvider.RequestContext(videoId, lengthMs);
    }

    /**
     * Fetches the next candidate lyrics. Called from the refresh button.
     * Never replaces the current lyrics until a new valid candidate is chosen;
     * the queue is seeded from the 2nd item onward (the current best is skipped).
     */
    public void fetchNextCandidate() {
        Utils.verifyOnMainThread();
        TrackInfo track = currentTrack;
        if (track == null) {
            return;
        }

        final int id = requestId.incrementAndGet();
        cancelPendingFetches();

        suppressForRequest = -1;

        Lyrics current = currentLyrics;
        // What this tap ends up showing is marked as chosen where it is published below,
        // except when it is merely the fallback after the word-synced candidates ran out.
        // Word timings are not given up while there are other lyrics that have them.
        final boolean wordSyncedFirst = Settings.LYRICS_WORD_SYNC.get()
                && current != null && LyricsRequests.syncRank(current) == 2;
        final boolean wasInstrumental = state == State.INSTRUMENTAL;
        setState(State.LOADING, current);

        runOnLookupThread(() -> {
            TrackInfo searchTrack = awaitSkipSegments(id, track);
            if (searchTrack == null) return;
            phase2Done = false;
            // Re-read the file first so retagged lyrics take effect on refresh.
            if (refreshEmbeddedLyrics(id, searchTrack)) {
                return;
            }
            if (pollAndPublishNext(id, track, wordSyncedFirst, true)) {
                return;
            }

            if (!phase2Done) {
                String order = Settings.LYRICS_SOURCE.get();
                List<LyricsProvider> providers = LyricsProviders.providersInOrder(order);
                // The queue still comes from the searched terms, so candidates are fetched
                // with those terms and those providers.
                TrackInfo queryTrack = customQueryTrack(searchTrack);
                if (queryTrack != null) {
                    providers = LyricsProviders.searchableProviders(providers);
                }
                collectRemainingCandidates(id, queryTrack != null ? queryTrack : searchTrack,
                        providers, queryTrack != null);

                if (pollAndPublishNext(id, track, wordSyncedFirst, true)) {
                    return;
                }
                if (id == requestId.get()) {
                    phase2Done = true;
                }
            }
            if (wordSyncedFirst && pollAndPublishNext(id, track, false, false)) {
                return;
            }

            if (wrapToEmbeddedLyrics(id, searchTrack)) {
                return;
            }

            Utils.runOnMainThread(() -> {
                if (id != requestId.get()) {
                    return;
                }
                Lyrics currentFinal = currentLyrics;
                if (currentFinal != null && !currentFinal.isEmpty()) {
                    setState(State.LOADED, currentFinal);
                } else {
                    setState(wasInstrumental ? State.INSTRUMENTAL : State.NOT_FOUND, null);
                }
            });
        });
    }

    /** Re-read the file's lyrics on refresh; a provider result stays so the cycle can wrap back. */
    private boolean refreshEmbeddedLyrics(int id, TrackInfo track) {
        if (id != requestId.get() || !Settings.LYRICS_USE_EMBEDDED.get()) {
            return false;
        }
        Lyrics current = currentLyrics;
        if (current == null || !LocalLyricsFetcher.PROVIDER_NAME.equals(current.providerName())) {
            return false;
        }
        Uri embeddedUri = localUriFor(track);
        if (embeddedUri == null) {
            return false;
        }
        Lyrics embedded = LocalLyricsFetcher.fetch(embeddedUri);
        if (embedded == null || embedded.isEmpty()) {
            return false;
        }
        // Compare after the display filters, so an unchanged file keeps cycling.
        Lyrics prepared;
        try {
            prepared = prepareForDisplay(embedded);
        } catch (Throwable ex) {
            Logger.printDebug(() -> "refreshEmbeddedLyrics failure: " + ex);
            prepared = embedded;
        }
        if (!shouldRefreshLocal(current, prepared)) {
            return false;
        }
        // A changed file that loses word timings does not take them from lyrics on screen
        // that have them; the provider candidates get their turn first instead.
        if (LyricsRequests.syncRank(current) == 2 && LyricsRequests.syncRank(prepared) < 2) {
            return false;
        }
        chosenByUser = true;
        publishFromLookup(id, embedded);
        return true;
    }

    /** True when the refreshed file lyric differs from the one on screen. */
    static boolean shouldRefreshLocal(@Nullable Lyrics current, @Nullable Lyrics fresh) {
        if (current == null || fresh == null || fresh.isEmpty()) {
            return false;
        }
        if (!LocalLyricsFetcher.PROVIDER_NAME.equals(current.providerName())) {
            return false;
        }
        return !LyricsMatch.fingerprint(current).equals(LyricsMatch.fingerprint(fresh));
    }

    /**
     * Starts the refresh cycle over at the embedded lyrics once the provider candidates run out.
     * The embedded lyrics are not a provider and never enter the candidate queue, so without this
     * the last provider result would stay on screen and the file's own lyrics could not be reached
     * again. Resetting the shown set also makes the providers eligible again on the next refresh,
     * so repeated taps keep cycling instead of stopping at the last provider.
     */
    private boolean wrapToEmbeddedLyrics(int id, TrackInfo track) {
        if (id != requestId.get() || !Settings.LYRICS_USE_EMBEDDED.get()) {
            return false;
        }
        Uri embeddedUri = localUriFor(track);
        if (embeddedUri == null) {
            return false;
        }
        Lyrics embedded = LocalLyricsFetcher.fetch(embeddedUri);
        if (embedded == null || embedded.isEmpty()) {
            return false;
        }

        String fingerprint = LyricsMatch.fingerprint(embedded);
        // The cycle starts over here, so every provider becomes reachable again on the next tap.
        shownFingerprints.clear();
        shownFingerprints.add(fingerprint);
        if (!shouldWrapToLocal(currentLyrics, embedded)) {
            return false;
        }
        chosenByUser = true;
        publishFromLookup(id, embedded);
        return true;
    }

    /** Whether refresh has a local lyric to loop back to that is not already on screen. */
    static boolean shouldWrapToLocal(@Nullable Lyrics current, @Nullable Lyrics local) {
        if (local == null || local.isEmpty()) {
            return false;
        }
        return current == null
                || !LyricsMatch.fingerprint(current).equals(LyricsMatch.fingerprint(local));
    }

    /** @param onlyWordSynced Whether to leave candidates without word timings in the queue. */
    private boolean pollAndPublishNext(int id, TrackInfo track, boolean onlyWordSynced,
                                       boolean markChosen) {
        while (true) {
            ScoredCandidate next;
            synchronized (candidateQueue) {
                next = onlyWordSynced ? pollWordSynced(candidateQueue) : candidateQueue.poll();
            }
            if (next == null) {
                return false;
            }
            if (id != requestId.get()) {
                return false;
            }
            if (next.lyrics() != currentLyrics
                    && !shownFingerprints.contains(LyricsMatch.fingerprint(next.lyrics()))
                    && LyricsMatch.isValidLyrics(next.lyrics(), track)) {
                if (markChosen) chosenByUser = true;
                publishFromLookup(id, next.lyrics());
                return true;
            }
        }
    }

    /** The first candidate with word timings, which can be behind others that match the track better. */
    @Nullable
    static ScoredCandidate pollWordSynced(Queue<ScoredCandidate> queue) {
        ScoredCandidate first = null;
        for (ScoredCandidate candidate : queue) {
            if (candidate.rank() == 2 && (first == null || candidate.compareTo(first) < 0)) {
                first = candidate;
            }
        }
        if (first != null) queue.remove(first);
        return first;
    }

    private void collectRemainingCandidates(int id, TrackInfo track,
                                            List<LyricsProvider> providers, boolean search) {
        if (id != requestId.get()) {
            return;
        }
        TrackInfo candidateTrack = LyricsRequests.isCustomMatchMode()
                ? new TrackInfo(track.title(), track.artist(), "", 0) : track;
        LyricsProvider.RequestContext context = lookupContext;
        Set<String> existing = new HashSet<>(shownFingerprints);
        synchronized (candidateQueue) {
            for (ScoredCandidate sc : candidateQueue) {
                existing.add(LyricsMatch.fingerprint(sc.lyrics()));
            }
        }
        Lyrics current = currentLyrics;
        if (current != null) {
            existing.add(LyricsMatch.fingerprint(current));
        }

        CompletionService<List<Lyrics.ScoredLyrics>> cs =
                new ExecutorCompletionService<>(fetchExecutor);
        List<Future<List<Lyrics.ScoredLyrics>>> futures = new ArrayList<>();
        for (LyricsProvider provider : providers) {
            if (!provider.hasCandidates()) {
                continue;
            }
            futures.add(submitFetch(id, cs, () -> {
                try {
                    return search
                            ? provider.fetchCandidatesBySearch(candidateTrack)
                            : provider.fetchCandidates(candidateTrack, context);
                } catch (Exception ex) {
                    Logger.printDebug(() -> "Phase 2 fetch failed: " + provider.name(), ex);
                    return null;
                }
            }));
        }

        int completed = 0;
        while (completed < futures.size()) {
            if (id != requestId.get()) {
                break;
            }
            Future<List<Lyrics.ScoredLyrics>> f;
            try {
                f = cs.poll(5, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Logger.printDebug(() -> "Interrupted polling candidate futures", ex);
                Thread.currentThread().interrupt();
                break;
            }
            if (f == null) {
                Future<List<Lyrics.ScoredLyrics>> extra;
                while ((extra = cs.poll()) != null) {
                    completed++;
                    processCandidateFuture(extra, id, candidateTrack, existing);
                }
                break;
            }
            completed++;
            processCandidateFuture(f, id, candidateTrack, existing);
        }

        finishFetches(futures);
    }

    private void processCandidateFuture(Future<List<Lyrics.ScoredLyrics>> f, int id,
                                        TrackInfo track, Set<String> existing) {
        if (id != requestId.get()) {
            return;
        }
        try {
            List<Lyrics.ScoredLyrics> candidates = f.get();
            if (candidates == null) {
                return;
            }
            for (Lyrics.ScoredLyrics sc : candidates) {
                Lyrics candidate = sc.lyrics();
                if (!LyricsMatch.isValidLyrics(candidate, track)) {
                    continue;
                }
                String fp = LyricsMatch.fingerprint(candidate);
                synchronized (candidateQueue) {
                    if (id == requestId.get() && existing.add(fp)) {
                        int sync = LyricsRequests.syncRank(candidate);
                        int match = sc.score() - sync;
                        int composite = LyricsRequests.composite(match, candidate, 0);
                        candidateQueue.add(new ScoredCandidate(composite, sync, candidate));
                    }
                }
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "Failed to process candidate result", ex);
        }
    }

    /**
     * Shows the lyric the user landed on for this track and arms the queue to be filled
     * around it instead of replacing it. Runs on a lookup thread, and reports whether the
     * lookup that called it has to treat everything it finds as queue material.
     */
    private boolean applyRememberedPreference(int id, TrackInfo track) {
        LyricsPreference preference = LyricsCache.getPreference(preferenceVideoId, track);
        if (preference == null || preference.preferred() == null) {
            return false;
        }
        Lyrics raw = withOriginalBrackets(preference.preferred(), track);
        List<String> queue = preference.queue();
        String queryTitle = preference.queryTitle();
        String queryArtist = preference.queryArtist();
        String storedFingerprint = preference.fingerprint();
        if (!LyricsMatch.isValidLyrics(raw, track)) {
            Logger.printInfo(() -> "LyricsPref skipped: filters keep out the remembered lyric");
            return false;
        }
        if (id != requestId.get()) {
            return false;
        }
        // Everything the lookup ahead of this call reads is armed here, on the thread that
        // reads it: it checks the suppression right after this call returns. The main runnable
        // below is queued before anything that lookup publishes, so publish still sees it.
        rememberedQueue = queue.isEmpty() ? null : queue;
        searchQueryTitle = queryTitle;
        searchQueryArtist = queryArtist;
        preferredFingerprint = storedFingerprint;
        chosenByUser = preference.chosenByUser();
        suppressForRequest = id;
        if (id != requestId.get()) {
            rememberPreferenceDisarmed();
            return false;
        }
        Lyrics preferred;
        try {
            preferred = prepareForDisplay(raw);
        } catch (Throwable ex) {
            Logger.printDebug(() -> "applyRememberedPreference failure: " + ex);
            rememberPreferenceDisarmed();
            return false;
        }
        Lyrics display = preferred;
        Utils.runOnMainThread(() -> {
            if (id != requestId.get()) {
                return;
            }
            if (display == null || display == Lyrics.NOT_FOUND || display.isEmpty()) {
                // Nothing survives the current filters. The lookup ahead was told to hold
                // back, so the suppression is released before it returns empty-handed.
                rememberPreferenceDisarmed();
                setState(State.NOT_FOUND, null);
                return;
            }
            // .pref entries hold display-filtered lyrics, so never treat them as raw offline source.
            currentRawLyrics = null;
            setState(State.LOADED, display);
            shownFingerprints.add(LyricsMatch.fingerprint(display));
            if (storedFingerprint != null) {
                shownFingerprints.add(storedFingerprint);
            }
            Logger.printInfo(() -> "LyricsPref applied: lines=" + (display.lines() != null ? display.lines().size() : 0));
        });
        return true;
    }

    /**
     * A remembered lyric is stored as it was shown, and its background vocals have already lost
     * their brackets if they were not kept at the time. The lyric the provider sent still has them.
     */
    private Lyrics withOriginalBrackets(Lyrics remembered, TrackInfo track) {
        if (!Settings.preserveBackgroundBrackets()) {
            return remembered;
        }
        Lyrics original = LyricsCache.get(track, LyricsMatch.cacheSourceFor(remembered), preferenceVideoId);
        return original != null
                && LyricsMatch.fingerprint(original).equals(LyricsMatch.fingerprint(remembered))
                ? original : remembered;
    }

    private void rememberPreferenceDisarmed() {
        suppressForRequest = -1;
        rememberedQueue = null;
        searchQueryTitle = null;
        searchQueryArtist = null;
        preferredFingerprint = null;
        chosenByUser = false;
    }

    /**
     * Whether a lookup shows what it found in place of the remembered lyric. The provider with
     * the word timings can have failed when the lyric was remembered, but a lyric the user picked
     * stays.
     */
    static boolean replacesRemembered(@Nullable Lyrics found, @Nullable Lyrics remembered,
                                      boolean chosenByUser, boolean wordSync) {
        return wordSync && !chosenByUser && found != null && remembered != null
                && LyricsRequests.syncRank(found) == 2 && LyricsRequests.syncRank(remembered) < 2;
    }

    /**
     * The terms a lookup has to ask about when the user searched them explicitly, or null when
     * the metadata of the playing track is the right thing to ask.
     */
    @Nullable
    private TrackInfo customQueryTrack(TrackInfo track) {
        String title = searchQueryTitle;
        String artist = searchQueryArtist;
        if (title == null || title.isEmpty() || artist == null || artist.isEmpty()) {
            return null;
        }
        return new TrackInfo(title, artist, track.album(), track.durationSeconds());
    }

    /**
     * Swaps the shown lyric for its re-timed copy. Refused when the screen has moved on, so a late
     * answer cannot land on another song.
     */
    public void patchInPlace(Lyrics before, Lyrics after) {
        try {
            Utils.verifyOnMainThread();
            if (!isStillShowing(before)) {
                return;
            }

            Lyrics display = prepareForDisplay(after);
            if (display == null || display == Lyrics.NOT_FOUND || display.isEmpty()) {
                return;
            }

            activeSyncPatch = new SyncPatch(before, LyricsMatch.fingerprint(display));
            setState(State.LOADED, display);
        } catch (Exception ex) {
            Logger.printException(() -> "patchInPlace failure", ex);
        }
    }

    /** Puts back the lyric a re-time replaced, while the re-timed copy is still on screen. */
    public void revertCurrentPatch() {
        try {
            Utils.verifyOnMainThread();
            SyncPatch patch = activeSyncPatch;
            if (patch == null) {
                return;
            }
            // setState() drops the patch once the re-time is no longer what is shown.
            activeSyncPatch = null;
            setState(State.LOADED, prepareForDisplay(patch.before()));
        } catch (Exception ex) {
            Logger.printException(() -> "revertCurrentPatch failure", ex);
        }
    }

    /** By the candidate queue's own comparison, so a re-serialized copy still counts as the same. */
    private boolean isStillShowing(@Nullable Lyrics lyrics) {
        Lyrics shown = currentLyrics;
        if (shown == null || lyrics == null) {
            return false;
        }
        return LyricsMatch.fingerprint(shown).equals(LyricsMatch.fingerprint(lyrics));
    }

    /**
     * Shows lyrics computed outside any provider - transcription, or timings aligned onto text the
     * user already had - as the version for this track, pushing what was showing or waiting behind
     * it. Same {@link #prepareForDisplay} path and remembered preference as any load;
     * {@link #shownFingerprints} keeps refresh from landing on it again.
     */
    public void publishPreferred(@Nullable Lyrics injected) {
        publishPreferred(injected, null);
    }

    /**
     * Same as {@link #publishPreferred(Lyrics)}, but drops candidates matching {@code drop}
     * instead of pushing them back into the queue.
     */
    private void publishPreferred(@Nullable Lyrics injected, @Nullable Predicate<Lyrics> drop) {
        Utils.verifyOnMainThread();
        if (injected == null || injected == Lyrics.NOT_FOUND || injected.isEmpty()) {
            return;
        }

        Lyrics display;
        try {
            // The cache key does not have the translations, which a new import can change.
            filteredCache.clear();
            display = prepareForDisplay(injected);
        } catch (Throwable ex) {
            Logger.printDebug(() -> "publishPreferred failure: " + ex);
            return;
        }
        if (display == null || display == Lyrics.NOT_FOUND || display.isEmpty()) {
            return;
        }

        // Everything lookup-related is about a version this one replaces.
        final int id = requestId.incrementAndGet();
        cancelPendingFetches();

        List<Lyrics> pushedBack = new ArrayList<>();
        Lyrics previous = currentLyrics;
        if (previous != null && !previous.isEmpty() && previous != Lyrics.NOT_FOUND) {
            pushedBack.add(previous);
        }
        synchronized (candidateQueue) {
            for (ScoredCandidate candidate : new ArrayList<>(candidateQueue)) {
                pushedBack.add(candidate.lyrics());
            }
            candidateQueue.clear();
        }

        String chosen = LyricsMatch.fingerprint(display);
        shownFingerprints.clear();
        shownFingerprints.add(chosen);
        rememberedQueue = null;
        preferredFingerprint = chosen;
        chosenByUser = true;
        // Holds back anything still arriving for this request from taking the screen instead.
        suppressForRequest = id;

        setState(State.LOADED, display);

        for (Lyrics candidate : pushedBack) {
            if (candidate == null || candidate.isEmpty() || candidate == Lyrics.NOT_FOUND
                    || drop != null && drop.test(candidate)) {
                continue;
            }
            String fp = LyricsMatch.fingerprint(candidate);
            if (fp.equals(chosen)) {
                continue;
            }
            synchronized (candidateQueue) {
                boolean alreadyQueued = false;
                for (ScoredCandidate queued : candidateQueue) {
                    if (fp.equals(LyricsMatch.fingerprint(queued.lyrics()))) {
                        alreadyQueued = true;
                        break;
                    }
                }
                if (!alreadyQueued) {
                    candidateQueue.add(new ScoredCandidate(
                            LyricsRequests.composite(LyricsRequests.NEUTRAL, candidate, 0),
                            LyricsRequests.syncRank(candidate), candidate));
                }
            }
        }

        LyricsPanelInstaller.enableLyricsTab();
        Utils.runOnMainThreadDelayed(LyricsPanelInstaller::onLyricsPanelDetected, 300);
        rememberPreference(display, injected);
        // prepareForDisplay skips semantic filtering on the main thread; refine off-thread instead.
        scheduleEmbeddingRefinement(id, display);
    }

    /**
     * Puts the queue back in the order the user left it: candidates they had not reached yet
     * keep their remembered place, and anything new arrives after them in score order.
     */
    private void reorderQueueByRemembered() {
        List<String> remembered = rememberedQueue;
        if (remembered == null || remembered.isEmpty()) {
            return;
        }
        synchronized (candidateQueue) {
            if (candidateQueue.isEmpty()) {
                return;
            }
            List<ScoredCandidate> ordered = new ArrayList<>(candidateQueue);
            candidateQueue.clear();
            ordered.sort((a, b) -> {
                int indexA = remembered.indexOf(LyricsMatch.fingerprint(a.lyrics()));
                int indexB = remembered.indexOf(LyricsMatch.fingerprint(b.lyrics()));
                if (indexA != indexB) {
                    // Anything never remembered sorts after everything that was.
                    if (indexA < 0) indexA = Integer.MAX_VALUE;
                    if (indexB < 0) indexB = Integer.MAX_VALUE;
                    return Integer.compare(indexA, indexB);
                }
                return a.compareTo(b);
            });
            candidateQueue.addAll(ordered);
        }
    }

    private List<String> orderedQueueFingerprints() {
        List<ScoredCandidate> ordered = new ArrayList<>();
        synchronized (candidateQueue) {
            while (!candidateQueue.isEmpty()) {
                ordered.add(candidateQueue.poll());
            }
            candidateQueue.addAll(ordered);
        }
        List<String> fingerprints = new ArrayList<>(ordered.size());
        for (ScoredCandidate candidate : ordered) {
            fingerprints.add(LyricsMatch.fingerprint(candidate.lyrics()));
        }
        return fingerprints;
    }

    /**
     * Returns the video ID of the currently loaded track only when {@code preferenceVideoId},
     * {@code currentVideoId}, and {@code lyricsVideoId} agree.
     */
    @Nullable
    public String getActiveVideoId() {
        String videoId = preferenceVideoId;
        if (videoId == null || videoId.isEmpty()
                || !videoId.equals(currentVideoId)
                || !videoId.equals(lyricsVideoId)) {
            return null;
        }
        return videoId;
    }

    /** Stable binding snapshot for a fetch thread; null until an id is committed. */
    @Nullable
    private String authoritativeVideoId() {
        String videoId = currentVideoId;
        return videoId.isEmpty() ? null : videoId;
    }

    /**
     * Whether the result of a lookup still belongs to the current playback and can be cached.
     * A lookup without a video id, such as for a local file, is only checked by its request id.
     */
    private boolean isCacheWriteCurrent(int id) {
        if (id != requestId.get()) {
            return false;
        }
        String videoId = preferenceVideoId;
        return videoId == null || videoId.isEmpty() || videoId.equals(currentVideoId);
    }

    private void rememberPreference(Lyrics shown, @Nullable Lyrics rawSource) {
        TrackInfo track = currentTrack;
        if (track == null || shown == null || shown == Lyrics.NOT_FOUND || shown.isEmpty()) {
            return;
        }
        String videoId = getActiveVideoId();
        if (videoId == null) {
            Logger.printDebug(() -> "Skipping rememberPreference due to mismatched videoId="
                    + preferenceVideoId + " current=" + currentVideoId + " lyrics=" + lyricsVideoId);
            return;
        }
        if (rawSource != null && rawSource != Lyrics.NOT_FOUND && !rawSource.isEmpty()) {
            currentRawLyrics = rawSource;
        }
        Lyrics writeBackSource = rawSource != null ? rawSource : currentRawLyrics;
        String queryTitle = searchQueryTitle;
        String queryArtist = searchQueryArtist;
        String fingerprint = LyricsMatch.fingerprint(shown);
        List<String> queue = orderedQueueFingerprints();
        final boolean chosen = chosenByUser;
        preferredFingerprint = fingerprint;
        // Pin the write to this generation so a queued write cannot land on another video.
        final int writeGeneration = rebindingGeneration;
        final int writeRequest = requestId.get();
        runOnLookupThread(() -> {
            if (writeGeneration != rebindingGeneration || writeRequest != requestId.get()
                    || !videoId.equals(preferenceVideoId) || !videoId.equals(currentVideoId)) {
                Logger.printDebug(() -> "Skipping stale preference write for videoId=" + videoId);
                return;
            }
            // A lyric without word timings never overwrites a remembered one that has them
            // when the shown lyric was picked; the picked one stays the saved choice.
            LyricsPreference existing = LyricsCache.getPreference(videoId, track);
            boolean keepExistingWordSynced = chosen && existing != null
                    && LyricsRequests.syncRank(existing.preferred()) == 2
                    && LyricsRequests.syncRank(shown) < 2;
            if (!keepExistingWordSynced) {
                LyricsCache.putPreference(videoId, track,
                        queryTitle, queryArtist, shown, queue, fingerprint, chosen);
            }
            if (writeBackSource != null
                    && writeBackSource != Lyrics.NOT_FOUND
                    && !writeBackSource.isEmpty()
                    && DownloadLyricsSync.isEnabled()
                    && DownloadedLyricsStore.contains(videoId)
                    && !DownloadedLyricsStore.matchesContent(videoId, writeBackSource)) {
                DownloadedLyricsStore.replace(videoId, writeBackSource);
            }
        });
    }

    private void resnapshotPreference(int id) {
        Utils.runOnMainThread(() -> {
            if (id != requestId.get() || state != State.LOADED) {
                return;
            }
            rememberPreference(currentLyrics, currentRawLyrics);
        });
    }

    /**
     * Collects a lyric found while the remembered one is on screen: it belongs to the queue,
     * not to the screen. A result that only differs from what is shown by the lines that get
     * filtered out is the same lyric and is dropped.
     */
    private void enqueueWhileSuppressed(Lyrics lyrics, Lyrics prepared) {
        String incoming = LyricsMatch.fingerprint(lyrics);
        if (shownFingerprints.contains(incoming)) {
            return;
        }
        if (prepared == null || prepared == Lyrics.NOT_FOUND || prepared.isEmpty()) {
            return;
        }
        String preparedFp = LyricsMatch.fingerprint(prepared);
        if (shownFingerprints.contains(preparedFp)) {
            return;
        }
        Lyrics shown = currentLyrics;
        if (shown != null && preparedFp.equals(LyricsMatch.fingerprint(shown))) {
            return;
        }
        synchronized (candidateQueue) {
            if (shownFingerprints.contains(incoming) || shownFingerprints.contains(preparedFp)) {
                return;
            }
            for (ScoredCandidate candidate : candidateQueue) {
                if (LyricsMatch.fingerprint(candidate.lyrics()).equals(incoming)) {
                    return;
                }
            }
            int sync = LyricsRequests.syncRank(lyrics);
            candidateQueue.add(new ScoredCandidate(
                    LyricsRequests.composite(LyricsRequests.NEUTRAL, lyrics, 0), sync, lyrics));
        }
    }

    /**
     * Shows a lyric imported from a file as the version for this track, unless another song
     * started while the file was read.
     *
     * @return true when the lyric was accepted for the current track.
     */
    public boolean publishImported(@Nullable String videoId, @Nullable Lyrics imported) {
        Utils.verifyOnMainThread();
        TrackInfo track = currentTrack;
        if (videoId == null || !videoId.equals(preferenceVideoId) || track == null
                || imported == null || !LyricsMatch.isValidLyrics(imported, track)) {
            Logger.printDebug(() -> "Imported lyrics are not shown, the song changed or the file is empty");
            return false;
        }
        publishPreferred(imported, LyricsManager::isImportedLyrics);
        return true;
    }

    static boolean isImportedLyrics(@Nullable Lyrics lyrics) {
        return lyrics != null && ImportedLyricsStore.PROVIDER_NAME.equals(lyrics.providerName());
    }

    /**
     * Removes the imported slot of a video id and reloads the track, so embedded tags and
     * providers answer again.
     *
     * @param onComplete Called on the main thread with whether an imported lyric was removed.
     */
    public void clearImported(@Nullable String videoId, Consumer<Boolean> onComplete) {
        Utils.verifyOnMainThread();
        TrackInfo track = currentTrack;
        if (videoId == null || !videoId.equals(preferenceVideoId) || track == null) {
            onComplete.accept(false);
            return;
        }
        final int id = requestId.incrementAndGet();
        cancelPendingFetches();
        setState(State.LOADING, null);
        runOnLookupThread(() -> {
            boolean cleared = false;
            try {
                cleared = ImportedLyricsStore.delete(videoId);
                LyricsPreference preference = LyricsCache.getPreference(videoId, track);
                if (preference != null && isImportedLyrics(preference.preferred())) {
                    LyricsCache.deletePreference(videoId, track);
                    cleared = true;
                }
            } catch (Exception ex) {
                Logger.printException(() -> "clearImported failure", ex);
            }
            final boolean result = cleared;
            Utils.runOnMainThread(() -> {
                if (id != requestId.get() || !videoId.equals(preferenceVideoId)
                        || !Objects.equals(track, currentTrack)) {
                    onComplete.accept(false);
                    return;
                }
                // Loads again even when nothing was removed, as the state was set to loading.
                load(track, false);
                onComplete.accept(result);
            });
        });
    }

    public boolean hasSearchProviders() {
        return !LyricsProviders.searchableProviders(
                LyricsProviders.providersInOrder(Settings.LYRICS_SOURCE.get())).isEmpty();
    }

    /** The custom search terms remembered for this track, or null when defaults were used. */
    @Nullable
    public String[] rememberedSearchTerms() {
        String title = searchQueryTitle;
        if (title == null) {
            return null;
        }
        String artist = searchQueryArtist;
        return new String[]{title, artist != null ? artist : ""};
    }

    /**
     * Searches with the terms the user typed and replaces the candidate queue with what those
     * terms find. Called from the search dialog on the main thread.
     *
     * @param defaultTerms true when the terms are still the track's own metadata, which then
     *                     go through the usual metadata cleaning; typed terms do not.
     */
    public void searchWithCustomQuery(String title, String artist, boolean defaultTerms) {
        Utils.verifyOnMainThread();
        TrackInfo track = currentTrack;
        if (track == null) {
            return;
        }
        cancelPendingTrack();
        String queryTitle = title != null ? title.trim() : "";
        String queryArtist = artist != null ? artist.trim() : "";
        if (queryTitle.isEmpty() || queryArtist.isEmpty()) {
            return;
        }

        final int id = requestId.incrementAndGet();
        cancelPendingFetches();
        LyricsProvider.RequestContext context = captureLookupContext();
        lookupContext = context;
        preferenceVideoId = context.videoId() != null ? context.videoId() : "";
        Lyrics current = currentLyrics;
        setState(State.LOADING, current);
        suppressForRequest = -1;
        rememberedQueue = null;
        chosenByUser = true;
        LyricsRequests.setCustomMatchMode(true);
        if (defaultTerms) {
            searchQueryTitle = null;
            searchQueryArtist = null;
        } else {
            searchQueryTitle = queryTitle;
            searchQueryArtist = queryArtist;
        }

        // Video id providers only know the playing track, so they are asked only when the
        // terms are that track's own metadata.
        List<LyricsProvider> enabledProviders =
                LyricsProviders.providersInOrder(Settings.LYRICS_SOURCE.get());
        List<LyricsProvider> providers = defaultTerms
                ? enabledProviders
                : LyricsProviders.searchableProviders(enabledProviders);
        if (providers.isEmpty()) {
            publishFromLookup(id, Lyrics.NOT_FOUND);
            return;
        }

        runOnLookupThread(() -> {
            TrackInfo searchTrack = awaitSkipSegments(id, track);
            if (searchTrack == null) return;
            TrackInfo queryTrack = defaultTerms
                    ? searchTrack
                    : new TrackInfo(queryTitle, queryArtist, searchTrack.album(),
                    searchTrack.durationSeconds());
            synchronized (candidateQueue) {
                candidateQueue.clear();
                phase2Done = false;
            }
            shownFingerprints.clear();
            // The lyric on screen stays until the search answers.
            if (current != null) {
                shownFingerprints.add(LyricsMatch.fingerprint(current));
            }
            String preferredFp = preferredFingerprint;
            if (preferredFp != null) {
                shownFingerprints.add(preferredFp);
            }

            Tiers tiers = buildTiers(queryTrack,
                    defaultTerms ? currentRawTitle : queryTitle, !defaultTerms);
            boolean[] failed = {false};
            LookupResult fetchResult = fetchFromProviders(id, tiers.original(), tiers.derived(),
                    failed, providers, !defaultTerms);
            Lyrics result = fetchResult.best;
            boolean validResult = LyricsMatch.isValidLyrics(result, track);

            seedCandidateQueue(id, fetchResult.scored, validResult, result);
            resnapshotPreference(id);

            if (id != requestId.get()) {
                return;
            }
            if (validResult) {
                if (!LyricsRequests.isCustomMatchMode() && isCacheWriteCurrent(id)) {
                    LyricsCache.put(track, LyricsMatch.cacheSourceFor(result), result, preferenceVideoId);
                }
                publishFromLookup(id, result);
            } else {
                publishFromLookup(id, fetchResult.providersInstrumental.isEmpty()
                        ? Lyrics.NOT_FOUND : Lyrics.INSTRUMENTAL);
            }

            scheduleQueueFill(id, fetchResult.queueFillPending, tiers.original(),
                    tiers.derived(), providers);
        });
    }

    /**
     * Waits for the segments of the track that are skipped.
     *
     * @return The track with the duration it has without them, or null if the lookup is no longer current.
     */
    @Nullable
    private TrackInfo awaitSkipSegments(int id, TrackInfo track) {
        String videoId = skipSegmentsVideoId();
        // The track can be skipped before the lookup gets a thread.
        if (id != requestId.get()) return null;
        List<SkipSegments.Seg> segments = SkipSegments.await(videoId, track.durationSeconds() * 1000L);
        if (id != requestId.get()) return null;
        displaySegsVideoId = videoId;
        displaySegs = segments;
        return LyricsMatch.withEffectiveDuration(track, segments);
    }

    private void runProviderLookup(int id, TrackInfo trackParam) {
        TrackInfo track = awaitSkipSegments(id, trackParam);
        if (track == null) return;

        // One imported slot per song takes priority over embedded tags, providers and the
        // remembered provider choice until the user clears it.
        Lyrics imported = ImportedLyricsStore.load(preferenceVideoId);
        if (imported != null) {
            publishFromLookup(id, imported);
            return;
        }

        final boolean suppressed = applyRememberedPreference(id, track);

        // Local files take priority: read embedded LYRICS/LYRIC tags before hitting providers.
        if (Settings.LYRICS_USE_EMBEDDED.get()) {
            Uri embeddedUri = localUriFor(track);
            if (embeddedUri != null) {
                Lyrics embedded = LocalLyricsFetcher.fetch(embeddedUri);
                if (embedded != null) {
                    // Nothing reads the cache under this name: embedded lyrics come from the
                    // file every time, so writing them only fills a slot that is never answered.
                    publishFromLookup(id, embedded);
                    if (!suppressed) {
                        return;
                    }
                }
            }
        }

        if (LyricsMatch.isInstrumentalTitle(track)) {
            publishFromLookup(id, Lyrics.INSTRUMENTAL);
            return;
        }

        String order = Settings.LYRICS_SOURCE.get();
        List<LyricsProvider> providers = LyricsProviders.providersInOrder(order);
        TrackInfo queryTrack = customQueryTrack(track);
        if (queryTrack != null) {
            // The queue is being rebuilt from custom terms, which the providers keyed by
            // video id cannot answer. The cache is keyed by the playing track and holds what
            // the default terms found, so its misses say nothing about these terms.
            providers = LyricsProviders.searchableProviders(providers);
        }
        if (providers.isEmpty()) {
            publishFromLookup(id, Lyrics.NOT_FOUND);
            return;
        }
        final boolean wantWordSync = Settings.LYRICS_WORD_SYNC.get();
        int notFoundCached = 0;
        int instrumentalCachedCount = 0;
        Lyrics cachedFallback = null;
        for (LyricsProvider provider : providers) {
            Lyrics cached = LyricsCache.get(track, provider.name(), preferenceVideoId);
            boolean fromInstrumentalCache = false;
            if (cached == Lyrics.INSTRUMENTAL) {
                fromInstrumentalCache = LyricsFilterDefaults.LYRICS_SHOW_INSTRUMENTAL.get();
                if (fromInstrumentalCache) {
                    instrumentalCachedCount++;
                }
                cached = Lyrics.NOT_FOUND;
            }
            if (cached != null && cached != Lyrics.NOT_FOUND) {
                if (!wantWordSync || LyricsRequests.syncRank(cached) == 2) {
                    publishFromLookup(id, cached);
                    if (!suppressed) {
                        return;
                    }
                    continue;
                }
                if (cachedFallback == null) {
                    cachedFallback = cached;
                }
                continue;
            }
            boolean providerMissed = cached == Lyrics.NOT_FOUND && queryTrack == null;
            if (providerMissed && !fromInstrumentalCache) {
                notFoundCached++;
            }
        }
        Lyrics downloaded = DownloadLyricsSync.isEnabled()
                ? DownloadedLyricsStore.load(preferenceVideoId)
                : null;
        if (downloaded != null) {
            if (!wantWordSync || LyricsRequests.syncRank(downloaded) == 2) {
                publishFromLookup(id, downloaded);
                if (!suppressed) {
                    return;
                }
            } else if (cachedFallback == null) {
                cachedFallback = downloaded;
            }
        }
        if (queryTrack == null && cachedFallback == null && instrumentalCachedCount >= 2) {
            publishFromLookup(id, Lyrics.INSTRUMENTAL);
            return;
        }
        if (queryTrack == null && notFoundCached >= providers.size()) {
            publishFromLookup(id, Objects.requireNonNullElse(cachedFallback, Lyrics.NOT_FOUND));
            return;
        }

        if (!Utils.isNetworkConnected()) {
            if (cachedFallback != null) {
                publishFromLookup(id, cachedFallback);
            } else {
                setErrorStateIfCurrent(id);
            }
            return;
        }

        boolean[] failed = {false};
        Lyrics result;

        // Custom terms carry none of the playing track's InnerTube metadata, which says
        // nothing about them.
        Tiers tiers = queryTrack != null
                ? buildTiers(queryTrack, queryTrack.title(), true)
                : buildTiers(track, currentRawTitle, false);

        LookupResult fetchResult = fetchFromProviders(id, tiers.original(), tiers.derived(),
                failed, providers, false);
        if (id != requestId.get()) return;
        result = fetchResult.best != null ? fetchResult.best : cachedFallback;

        boolean validResult = LyricsMatch.isValidLyrics(result, track);
        if (validResult) {
            if (!LyricsRequests.isCustomMatchMode() && isCacheWriteCurrent(id)) {
                LyricsCache.put(track, LyricsMatch.cacheSourceFor(result), result, preferenceVideoId);
            }
            publishFromLookup(id, result);
        }

        seedCandidateQueue(id, fetchResult.scored, validResult, result);
        resnapshotPreference(id);

        scheduleQueueFill(id, fetchResult.queueFillPending, tiers.original(),
                tiers.derived(), providers);

        if (validResult) {
            return;
        }

        // A miss on the track's own terms marks the provider as having nothing; a miss on
        // typed terms says nothing about them and leaves the cache untouched.
        if (queryTrack == null && isCacheWriteCurrent(id)) {
            for (LyricsProvider provider : providers) {
                if (fetchResult.providersInstrumental.contains(provider.name())) {
                    LyricsCache.put(track, provider.name(), Lyrics.INSTRUMENTAL, preferenceVideoId);
                    continue;
                }
                if (fetchResult.providersWithResults.contains(provider.name())) {
                    continue;
                }
                if (fetchResult.providersFailed.contains(provider.name())) {
                    continue;
                }
                if (!fetchResult.providersAttempted.contains(provider.name())) {
                    continue;
                }
                LyricsCache.put(track, provider.name(), Lyrics.NOT_FOUND, preferenceVideoId);
            }
        }
        if (!fetchResult.providersInstrumental.isEmpty()) {
            publishFromLookup(id, Lyrics.INSTRUMENTAL);
        } else if (failed[0]) {
            setErrorStateIfCurrent(id);
        } else {
            publishFromLookup(id, Lyrics.NOT_FOUND);
        }
    }

    private void fillQueueInBackground(int id, List<VariantQuery> originalTier,
                                       List<VariantQuery> derivedTier,
                                       List<LyricsProvider> providers) {
        if (id != requestId.get()) {
            return;
        }
        ProviderStages stages = ProviderStages.of(providers);
        List<LyricsProvider> notAsked = concat(stages.second(), stages.blind());

        List<VariantQuery> work = new ArrayList<>(originalTier);
        work.addAll(derivedTier);

        FetchRound round = new FetchRound(id);
        Set<String> seenPairs = new HashSet<>();

        for (VariantQuery vq : work) {
            for (LyricsProvider provider : originalTier.contains(vq) ? notAsked : stages.all()) {
                String pair = provider.name() + '|' + System.identityHashCode(vq.track())
                        + '|' + vq.penalty();
                if (seenPairs.add(pair)) {
                    round.submit(vq, provider);
                }
            }
        }

        long deadline = SystemClock.uptimeMillis() + 5_000;
        List<ScoredCandidate> collected = new ArrayList<>();
        DisplayState fillDisplay = new DisplayState(false, false);
        int completed = 0;
        while (completed < round.futures.size()) {
            if (id != requestId.get()) {
                break;
            }
            long remaining = deadline - SystemClock.uptimeMillis();
            if (remaining <= 0) {
                break;
            }
            Future<ProviderFetch> f;
            try {
                f = round.service.poll(remaining, TimeUnit.MILLISECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                break;
            }
            if (f == null) {
                break;
            }
            completed++;
            try {
                fillDisplay.accept(f.get(), collected, false);
            } catch (Exception ex) {
                Logger.printDebug(() -> "Queue fill fetch failed", ex);
            }
        }
        Future<ProviderFetch> extra;
        while ((extra = round.service.poll()) != null) {
            try {
                fillDisplay.accept(extra.get(), collected, false);
            } catch (Exception ex) {
                Logger.printDebug(() -> "fillQueueInBackground failure", ex);
            }
        }
        finishFetches(round.futures);

        if (collected.isEmpty() || id != requestId.get()) {
            return;
        }
        Set<String> existing = new HashSet<>(shownFingerprints);
        synchronized (candidateQueue) {
            if (id != requestId.get()) {
                return;
            }
            for (ScoredCandidate sc : candidateQueue) {
                existing.add(LyricsMatch.fingerprint(sc.lyrics()));
            }
            Lyrics current = currentLyrics;
            if (current != null) {
                existing.add(LyricsMatch.fingerprint(current));
            }
            for (ScoredCandidate sc : collected) {
                if (id == requestId.get() && existing.add(LyricsMatch.fingerprint(sc.lyrics()))) {
                    candidateQueue.add(sc);
                }
            }
        }
        reorderQueueByRemembered();
        resnapshotPreference(id);
    }

    /**
     * Resolves the file URI used to read embedded lyrics: prefer a known local URI, otherwise look
     * the on-device file up in the MediaStore by title/artist/duration.
     */
    @Nullable
    private Uri localUriFor(TrackInfo track) {
        if (LocalMedia.isLocalUri(currentMediaUri)) {
            return currentMediaUri;
        }
        if (currentMediaUri != null) {
            return null;
        }
        return LocalLyricsFetcher.resolveMediaStoreUri(
                track.title(), track.artist(), track.durationSeconds(), currentRawTitle, currentRawArtist);
    }

    /**
     * Builds the query tiers for a lookup.
     *
     * @param search true for the user's own terms (matched by title and artist).
     */
    private Tiers buildTiers(TrackInfo track, @Nullable String rawTitle, boolean search) {
        if (LyricsRequests.isCustomMatchMode()) {
            track = new TrackInfo(track.title(), track.artist(), "", 0);
        }
        List<VariantQuery> originalTier = new ArrayList<>();
        List<VariantQuery> derivedTier = new ArrayList<>();
        originalTier.add(new VariantQuery(track, 0, search));
        for (TrackInfo v : CharactersConverter.variants(track)) {
            derivedTier.add(new VariantQuery(v, 1, search));
        }

        if (track.artist() != null) {
            String[] splitArtists = MetadataCleaner.splitArtists(track.artist());
            for (String artist : splitArtists) {
                if (!artist.equals(track.artist())) {
                    derivedTier.add(new VariantQuery(new TrackInfo(
                            track.title(), artist, track.album(), track.durationSeconds()), 2, search));
                }
            }
        }

        TrackInfo trusted = MetadataCleaner.trustedDashSplit(
                rawTitle, track.artist(), track.album(), track.durationSeconds());
        if (trusted != null && !trusted.equals(track)) {
            originalTier.add(new VariantQuery(trusted, 1, search));
        }

        TrackInfo dashSplit = MetadataCleaner.anyDashSplit(
                rawTitle, track.album(), track.durationSeconds());
        if (dashSplit != null && !dashSplit.equals(track) && !dashSplit.equals(trusted)) {
            derivedTier.add(new VariantQuery(dashSplit, 2, search));
        }
        TrackInfo dashSplitRev = MetadataCleaner.anyDashSplitReversed(
                rawTitle, track.album(), track.durationSeconds());
        if (dashSplitRev != null && !dashSplitRev.equals(track)
                && !dashSplitRev.equals(trusted) && !dashSplitRev.equals(dashSplit)) {
            derivedTier.add(new VariantQuery(dashSplitRev, 2, search));
        }
        return new Tiers(originalTier, derivedTier);
    }

    private LookupResult fetchFromProviders(int id, List<VariantQuery> originalTier,
                                            List<VariantQuery> derivedTier,
                                            boolean[] failed,
                                            List<LyricsProvider> providers,
                                            boolean exhaustive) {
        final boolean wordSync = Settings.LYRICS_WORD_SYNC.get();
        final long start = SystemClock.uptimeMillis();
        final long stage1Deadline = start + 2_000;
        final long stage2Deadline = start + 4_000;
        final long stage3Deadline = start + 9_000;

        ProviderStages stages = ProviderStages.of(providers);
        FetchRound round = new FetchRound(id);

        List<ScoredCandidate> scoreCandidates = new ArrayList<>();
        DisplayState display = new DisplayState(wordSync, exhaustive);

        round.submitAll(originalTier, stages.first());

        int completed = 0;
        boolean stage2Submitted = false;
        boolean stage3Submitted = false;
        long endgameAt = start + 5_000;

        completed = pollStage(id, round, completed, stage1Deadline, display, scoreCandidates,
                endgameAt, true);

        if (id == requestId.get() && !display.windowClosed && !stages.second().isEmpty()
                && !display.isInstrumental(round.instrumental)) {
            stage2Submitted = true;
            round.submitAll(originalTier, stages.second());
            completed = pollStage(id, round, completed, stage2Deadline, display,
                    scoreCandidates, endgameAt, true);
        }

        if (id == requestId.get() && !display.windowClosed
                && !display.isInstrumental(round.instrumental)) {
            stage3Submitted = true;
            round.submitAll(derivedTier, stages.all());
            round.submitAll(originalTier, stages.blind());
            completed = pollStage(id, round, completed, stage3Deadline, display,
                    scoreCandidates, endgameAt, false);
        }

        Future<ProviderFetch> extra;
        while ((extra = round.service.poll()) != null) {
            completed++;
            try {
                display.accept(extra.get(), scoreCandidates, false);
            } catch (Exception ex) {
                Logger.printDebug(() -> "Failed to process extra lyrics result", ex);
            }
        }

        failed[0] = round.threadFailed.get();
        round.markUnansweredAsFailed();
        finishFetches(round.futures);

        Lyrics bestResult = display.bestResult;
        if (bestResult == null && display.bestFallback != null) {
            bestResult = display.bestFallback;
        }
        if (bestResult == null) {
            bestResult = bestWithLyrics(scoreCandidates);
        }

        scoreCandidates.sort(null);
        final boolean stage2Needed = !stages.second().isEmpty();
        final boolean queueFillPending = display.windowClosed
                && ((stage2Needed && !stage2Submitted) || !stage3Submitted);
        return new LookupResult(bestResult, scoreCandidates,
                round.withResults, round.failed, round.attempted, round.instrumental,
                queueFillPending);
    }

    private int pollStage(int id, FetchRound round, int completed,
                          long deadline,
                          DisplayState display,
                          List<ScoredCandidate> scoreCandidates,
                          long endgameAt,
                          boolean stage12) {
        while (completed < round.futures.size()) {
            if (id != requestId.get() || Thread.currentThread().isInterrupted()) {
                display.windowClosed = true;
                return completed;
            }
            long now = SystemClock.uptimeMillis();
            if (!display.exhaustive && now >= endgameAt && display.bestResult == null
                    && display.bestFallback != null) {
                display.bestResult = display.bestFallback;
                display.windowClosed = true;
                return completed;
            }
            long remaining = deadline - now;
            if (remaining <= 0) {
                break;
            }
            long wait = now < endgameAt ? Math.min(remaining, endgameAt - now) : remaining;
            Future<ProviderFetch> f;
            try {
                // Recheck stale requests every 100 ms, trading about 10 idle wakeups/s for prompt cancellation.
                // Completed results wake poll immediately; provider timeouts and stage deadlines are unchanged.
                f = round.service.poll(Math.min(wait, 100), TimeUnit.MILLISECONDS);
            } catch (InterruptedException ex) {
                Logger.printDebug(() -> "Interrupted polling provider futures", ex);
                Thread.currentThread().interrupt();
                break;
            }
            if (f == null) {
                if (!display.exhaustive && now >= endgameAt && display.bestResult == null) {
                    if (display.bestFallback != null) {
                        display.bestResult = display.bestFallback;
                    } else {
                        display.bestResult = bestWithLyrics(scoreCandidates);
                    }
                    if (display.bestResult != null) {
                        display.windowClosed = true;
                        return completed;
                    }
                }
                publishBest(id, display);
                continue;
            }
            completed++;
            try {
                boolean complete = display.accept(f.get(), scoreCandidates, stage12);
                publishBest(id, display);
                if (complete) {
                    display.windowClosed = true;
                    return completed;
                }
            } catch (Exception ex) {
                Logger.printDebug(() -> "Could not fetch lyrics", ex);
            }
        }
        return completed;
    }

    /**
     * The word-timed version of the same lyric usually lands moments after the line-synced one,
     * so a first result that carries only line timing waits out {@link #FIRST_PAINT_HOLD_MS}
     * rather than render the song twice.
     */
    private void publishBest(int id, DisplayState display) {
        Lyrics available = display.bestResult != null
                ? display.bestResult : display.bestFallback;
        if (available == null || available == display.published) {
            return;
        }
        final long stamp = SystemClock.uptimeMillis();
        if (display.firstPaintAt == 0L) {
            display.firstPaintAt = stamp;
        }
        final boolean holding = display.wordSync
                && display.published == null
                && !display.exhaustive
                && stamp - display.firstPaintAt < FIRST_PAINT_HOLD_MS
                && LyricsRequests.syncRank(available) < 2;
        if (holding) {
            return;
        }
        display.published = available;
        publishFromLookup(id, available);
    }

    /** The lyrics of the best candidate that has any, or null if none does. Sorts the candidates. */
    @Nullable
    private static Lyrics bestWithLyrics(List<ScoredCandidate> candidates) {
        candidates.sort(null);
        for (ScoredCandidate candidate : candidates) {
            Lyrics lyrics = candidate.lyrics();
            if (lyrics != null && !lyrics.isEmpty() && lyrics != Lyrics.NOT_FOUND) {
                return lyrics;
            }
        }
        return null;
    }

    /** The requests of a lookup to the providers, and what is known of each provider after them. */
    final class FetchRound {
        private final int id;
        /** The binding of the lookup, since the current track can change while the requests run. */
        private final LyricsProvider.RequestContext context = lookupContext;
        final CompletionService<ProviderFetch> service = new ExecutorCompletionService<>(fetchExecutor);
        final List<Future<ProviderFetch>> futures = new ArrayList<>();
        /** The name of the provider each of the futures asks. */
        private final List<String> asked = new ArrayList<>();
        final Set<String> attempted = ConcurrentHashMap.newKeySet();
        final Set<String> withResults = ConcurrentHashMap.newKeySet();
        final Set<String> failed = ConcurrentHashMap.newKeySet();
        /** The providers that say that the track is an instrumental. */
        final Set<String> instrumental = ConcurrentHashMap.newKeySet();
        final AtomicBoolean threadFailed = new AtomicBoolean(false);

        FetchRound(int id) {
            this.id = id;
        }

        void submitAll(List<VariantQuery> queries, List<LyricsProvider> providers) {
            for (VariantQuery query : queries) {
                for (LyricsProvider provider : providers) {
                    submit(query, provider);
                }
            }
        }

        void submit(VariantQuery query, LyricsProvider provider) {
            futures.add(submitFetch(id, service, () -> fetch(provider, query)));
            asked.add(provider.name());
        }

        /**
         * A provider that did not answer before the lookup ended can still have lyrics, so it
         * must not be saved as one that has none.
         */
        void markUnansweredAsFailed() {
            for (int i = 0; i < futures.size(); i++) {
                if (!futures.get(i).isDone()) {
                    failed.add(asked.get(i));
                }
            }
        }

        @Nullable
        private ProviderFetch fetch(LyricsProvider provider, VariantQuery vq) {
            attempted.add(provider.name());
            try {
                LyricsProvider.FetchResult fr = fetchWithRetry(provider, vq, context);
                if (fr == null) {
                    return null;
                }
                withResults.add(provider.name());
                TrackInfo query = vq.track();
                // Trust a video-id-keyed result only if its id still matches the binding and its
                // metadata agrees; other results keep the ordinary match verdict.
                boolean highMatch = fr.isVideoIdKeyed()
                        ? fr.grantsVideoIdTrust(context.videoId(), authoritativeVideoId(), query)
                        : fr.isHighMatch(query);
                if (LyricsMatch.isInstrumental(fr.lyrics(), query)) {
                    // Without a high match this can be another version of the song.
                    if (highMatch) {
                        instrumental.add(provider.name());
                    }
                    return null;
                }
                return new ProviderFetch(fr.lyrics(), fr.matchScore(query), highMatch,
                        fr.isBlind(), vq.penalty());
            } catch (InterruptedException | CancellationException ex) {
                Thread.currentThread().interrupt();
                return null;
            } catch (Exception ex) {
                if (Thread.currentThread().isInterrupted()) {
                    return null;
                }
                Logger.printDebug(() -> "Provider fetch failed: " + provider.name(), ex);
                failed.add(provider.name());
                threadFailed.set(true);
                return null;
            }
        }
    }

    /**
     * Retries a result that looks cut off in transit. Passes the lookup's captured binding so
     * video-id providers fetch for the right video rather than the current global hook value.
     */
    @Nullable
    static LyricsProvider.FetchResult fetchWithRetry(LyricsProvider provider,
                                                     VariantQuery vq,
                                                     LyricsProvider.RequestContext context)
            throws Exception {
        LyricsProvider.FetchResult result = vq.search()
                ? provider.fetchBySearch(vq.track())
                : provider.fetch(vq.track(), context);
        if (!hasLyrics(result)) {
            return null;
        }
        if (!isCutOff(result.lyrics(), vq.track())) {
            return result;
        }
        try {
            LyricsProvider.FetchResult retry = vq.search()
                    ? provider.fetchBySearch(vq.track())
                    : provider.fetch(vq.track(), context);
            return hasLyrics(retry) ? retry : result;
        } catch (InterruptedException | CancellationException ex) {
            throw ex;
        } catch (Exception ex) {
            Logger.printDebug(() -> "Provider retry failed: " + provider.name(), ex);
            return result;
        }
    }

    private static boolean hasLyrics(@Nullable LyricsProvider.FetchResult result) {
        return result != null && result.lyrics() != null && result.lyrics() != Lyrics.NOT_FOUND
                && (result.lyrics() != Lyrics.INSTRUMENTAL
                || LyricsFilterDefaults.LYRICS_SHOW_INSTRUMENTAL.get());
    }

    /** Whether synced lyrics of a track of known length end before the track is barely started. */
    private static boolean isCutOff(Lyrics lyrics, TrackInfo track) {
        if (track.durationSeconds() < MIN_CUT_OFF_CHECK_SECONDS) {
            return false;
        }
        long lastEndMs = 0;
        for (LyricsLine line : lyrics.lines()) {
            lastEndMs = Math.max(lastEndMs, line.endTimeMs());
        }
        return lastEndMs > 0 && lastEndMs < track.durationSeconds() * MIN_COMPLETE_MS_PER_SECOND;
    }

    private void publishFromLookup(int id, Lyrics lyrics) {
        if (id != requestId.get()) {
            return;
        }
        Lyrics display;
        try {
            display = prepareForDisplay(lyrics);
        } catch (Throwable ex) {
            Logger.printDebug(() -> "publishFromLookup failure: " + ex);
            display = lyrics;
        }
        Lyrics raw = lyrics;
        Lyrics prepared = display;
        Utils.runOnMainThread(() -> {
            Lyrics current = currentLyrics;
            if (id == requestId.get() && state == State.LOADED
                    && current != null && prepared != null
                    && LyricsMatch.fingerprint(current).equals(LyricsMatch.fingerprint(prepared))) {
                return;
            }
            publish(id, raw, prepared);
            scheduleEmbeddingRefinement(id, prepared);
        });
    }

    /**
     * Scoring blocks on the model thread, so the semantic filter runs after the lyric is shown.
     * A result is published only if the same lyric is still on screen for the same request.
     */
    private void scheduleEmbeddingRefinement(int id, Lyrics prepared) {
        if (!LyricsFilterDefaults.LYRICS_EMBEDDING_FILTER.get()
                || prepared == null || prepared == Lyrics.NOT_FOUND || prepared.isEmpty()) {
            return;
        }
        String fingerprint = LyricsMatch.fingerprint(prepared);
        runOnLookupThread(() -> {
            if (id != requestId.get() || !LyricsEmbeddingBridge.isAvailable(Utils.getContext())) {
                return;
            }
            Lyrics refined;
            try {
                refined = LyricsFilter.filterLyricsEmbedding(prepared);
            } catch (Throwable ex) {
                Logger.printException(() -> "scheduleEmbeddingRefinement failure", ex);
                return;
            }
            if (refined == prepared) {
                return;
            }
            Utils.runOnMainThread(() -> {
                if (id == requestId.get()
                        && LyricsMatch.fingerprint(currentLyrics).equals(fingerprint)) {
                    setState(State.LOADED, refined);
                }
            });
        });
    }

    private void publish(int id, Lyrics raw, Lyrics prepared) {
        try {
            publishPrepared(id, raw, prepared);
        } catch (Throwable ex) {
            Logger.printDebug(() -> "publish failure: " + ex);
            if (id == requestId.get()) {
                Lyrics current = currentLyrics;
                if (current != null && !current.isEmpty()) {
                    setState(State.LOADED, current);
                } else {
                    setState(State.NOT_FOUND, null);
                }
            }
        }
    }

    private void publishPrepared(int id, Lyrics raw, Lyrics prepared) {
        if (id != requestId.get()) {
            return;
        }

        if (suppressForRequest == id && !replacesRemembered(raw, currentLyrics, chosenByUser,
                Settings.LYRICS_WORD_SYNC.get())) {
            if (raw != null && raw != Lyrics.NOT_FOUND && !raw.isEmpty()) {
                enqueueWhileSuppressed(raw, prepared);
            }
            return;
        }

        String incomingFp = null;
        if (raw != null && raw != Lyrics.NOT_FOUND && !raw.isEmpty()) {
            incomingFp = LyricsMatch.fingerprint(raw);
        }

        final boolean instrumental = LyricsMatch.isInstrumental(raw, currentTrack);
        if (instrumental || prepared == null || prepared == Lyrics.NOT_FOUND || prepared.isEmpty()) {
            // Nothing was found, so the last lyric the user landed on stays the opening one.
            Lyrics current = currentLyrics;
            if (current != null && !current.isEmpty()) {
                setState(State.LOADED, current);
            } else {
                setState(instrumental ? State.INSTRUMENTAL : State.NOT_FOUND, null);
            }
        } else {
            if (incomingFp != null) {
                shownFingerprints.add(incomingFp);
            }
            shownFingerprints.add(LyricsMatch.fingerprint(prepared));
            setState(State.LOADED, prepared);
            LyricsPanelInstaller.enableLyricsTab();
            Utils.runOnMainThreadDelayed(LyricsPanelInstaller::onLyricsPanelDetected, 300);
            rememberPreference(prepared, raw);
        }
    }

    @Nullable
    public String skipSegmentsVideoId() {
        String videoId = currentVideoId;
        if (videoId.isEmpty() || LocalMedia.isLocalUri(currentMediaUri)) {
            return null;
        }
        return videoId;
    }

    /**
     * The candidate segment the open submit dialog wants previewed. Playback time counts
     * it like a stored segment - the lyrics skip it - until {@link #clearDialogSegment()}
     * runs when the dialog leaves. Called again on every A-B change of that dialog.
     */
    public void setDialogSegment(String videoId, long startMs, long endMs) {
        if (endMs <= startMs) {
            clearDialogSegment();
            return;
        }
        dialogPreviewVideoId = videoId;
        dialogPreviewSeg = new SkipSegments.Seg(startMs, endMs, "music_offtopic", 0);
    }

    /** Drops the dialog preview so playback time follows the stored segments again. */
    public void clearDialogSegment() {
        dialogPreviewSeg = null;
        dialogPreviewVideoId = null;
    }

    public void clearDialogSegment(String videoId, long startMs, long endMs) {
        SkipSegments.Seg seg = dialogPreviewSeg;
        if (seg != null && videoId.equals(dialogPreviewVideoId)
                && seg.startMs() == startMs && seg.endMs() == endMs) {
            clearDialogSegment();
        }
    }

    /**
     * Segments playback time is stripped of before comparing with lyric timestamps. Null when
     * the switch is off, the lyrics are video-timeline-matched, or playback is local. Reads the
     * freshest answer every frame - an own fetch replaces the controller's once cached, the
     * previous latch only serves while no answer exists, and a dialog's candidate folds in live.
     */
    @Nullable
    private List<SkipSegments.Seg> syncSegs() {
        if (!Settings.LYRICS_SB_MATCHING.get()) {
            return null;
        }
        if (LyricsMatch.isVideoIdMatchedLyrics(currentLyrics)) {
            return null;
        }
        String videoId = skipSegmentsVideoId();
        if (videoId == null) {
            return null;
        }
        TrackInfo track = currentTrack;
        List<SkipSegments.Seg> base = SkipSegments.peek(videoId,
                track == null ? 0 : track.durationSeconds() * 1000L);
        if (base != null) {
            displaySegsVideoId = videoId;
            displaySegs = base;
        } else {
            List<SkipSegments.Seg> latched = displaySegs;
            base = latched != null && videoId.equals(displaySegsVideoId) ? latched : null;
            if (base == null) {
                SkipSegments.prefetch(videoId);
            }
        }
        SkipSegments.Seg preview = dialogPreviewSeg;
        if (preview == null || !videoId.equals(dialogPreviewVideoId)) {
            return base;
        }
        return SkipSegments.withSegment(base, preview);
    }

    /**
     * Maps a lyric timestamp onto the video timeline a seek has to target: the inverse of
     * the subtraction {@link #getPositionMs()} applies before it reads a lyric time.
     */
    public long toVideoTimeMs(long lyricTimeMs) {
        List<SkipSegments.Seg> segs = syncSegs();
        if (segs == null || segs.isEmpty()) {
            return lyricTimeMs;
        }
        return SkipSegments.remapTimestamp(lyricTimeMs, segs);
    }

    /** The segments a saved file is timed against, the same ones the lyrics are shown with. */
    @Nullable
    public List<SkipSegments.Seg> exportSegs() {
        return syncSegs();
    }

    /**
     * Filters out credit lines and text the user asked to hide, then normalizes the timings
     * of synced lyrics, consulting the short-lived cache of already filtered results.
     */
    private Lyrics prepareForDisplay(Lyrics lyrics) {
        final boolean splitBackground = Settings.LYRICS_SPLIT_BACKGROUND.get();
        final boolean preserveBrackets = Settings.preserveBackgroundBrackets();
        String cacheKey = null;
        if (lyrics != null && lyrics != Lyrics.NOT_FOUND && !lyrics.isEmpty()) {
            // Split, bracket preservation, and section labels change the output, so all belong in the cache key.
            StringBuilder sb = getSb(lyrics, splitBackground, preserveBrackets);
            if (LyricsFilterDefaults.LYRICS_EMBEDDING_FILTER.get()) {
                sb.append("|emb|")
                        .append(LyricsEmbeddingBridge.indexState())
                        .append('|').append(LyricsFilterDefaults.LYRICS_EMBEDDING_REMOVE_THRESHOLD.get())
                        .append('|').append(LyricsFilterDefaults.LYRICS_EMBEDDING_MARGIN.get())
                        .append('|').append(LyricsFilterDefaults.LYRICS_EMBEDDING_MAX_REMOVE_RATIO.get())
                        .append('|').append(LyricsFilterDefaults.LYRICS_EMBEDDING_CREDIT_THRESHOLD.get())
                        .append('|').append(LyricsFilterDefaults.LYRICS_EMBEDDING_DECORATION_THRESHOLD.get())
                        .append('|').append(LyricsFilterDefaults.LYRICS_EMBEDDING_EXCLUDE_THRESHOLD.get())
                        .append('|').append(LyricsFilterDefaults.LYRICS_EMBEDDING_DRY_RUN.get())
                        .append('|').append(LyricsFilterDefaults.LYRICS_EMBEDDING_BASELINE_SIGMAS.get())
                        .append('|').append(LyricsFilterDefaults.LYRICS_EMBEDDING_BASELINE_MIN_SAMPLES.get())
                        .append('|').append(LyricsFilterDefaults.LYRICS_EMBEDDING_MIN_LEXICAL_OVERLAP.get())
                        .append('|').append(LyricsFilterDefaults.LYRICS_EMBEDDING_MIDDLE_LEXICAL_BONUS.get());
            }
            cacheKey = sb.toString();
            Lyrics cached = filteredCache.get(cacheKey);
            if (cached != null) {
                lyrics = cached;
            }
        }

        if (cacheKey == null || lyrics != filteredCache.get(cacheKey)) {
            lyrics = LyricsFilter.filterCreditLines(lyrics, currentTrack, true);
            lyrics = LyricsFilter.filterLyricsText(lyrics);
            // Runs after the regex filters; self-skips on the main thread, which schedules it later.
            lyrics = LyricsFilter.filterLyricsEmbedding(lyrics);
            if (splitBackground) {
                lyrics = LyricsBracketSplitter.apply(lyrics, preserveBrackets);
            }
            lyrics = restoreCachedSections(lyrics);
            if (cacheKey != null) {
                filteredCache.put(cacheKey, lyrics);
            }
        }
        if (lyrics != null && lyrics.synced() && !lyrics.isEmpty()) {
            lyrics = new Lyrics(
                    Lyrics.clampLastWordEnds(
                            Lyrics.fixAnomalousWordTimestamps(lyrics.lines())),
                    lyrics.providerName(), true, lyrics.romanization(),
                    lyrics.translations(), lyrics.romanizations(),
                    lyrics.songwriters(), lyrics.credits(), lyrics.rawFormat(),
                    lyrics.formatType(), lyrics.sourceUrl(), lyrics.about(),
                    lyrics.agentNames());
        }
        return lyrics;
    }

    private Lyrics restoreCachedSections(@Nullable Lyrics lyrics) {
        TrackInfo track = currentTrack;
        if (lyrics == null || lyrics.isEmpty() || track == null
                || !SectionDetector.isEnabled()
                || !SectionDetector.needsDetection(lyrics)) {
            return lyrics;
        }
        List<String> texts = LyricsLine.texts(lyrics.lines());
        List<String> sections = LyricsCache.getSectionAI(track, lyrics.providerName(), texts);
        if (sections == null && DownloadLyricsSync.isEnabled()) {
            sections = DownloadedLyricsStore.loadSections(preferenceVideoId, texts.size());
        }
        Lyrics restored = SectionDetector.applySections(lyrics, sections);
        return restored != null ? restored : lyrics;
    }

    static StringBuilder getSb(Lyrics lyrics, boolean splitBackground, boolean preserveBrackets) {
        List<LyricsLine> lines = lyrics.lines();
        StringBuilder sb = new StringBuilder(lyrics.providerName())
                .append(splitBackground ? (preserveBrackets ? "|bg+br" : "|bg") : "|")
                .append('|').append(lines.size());
        for (LyricsLine line : lines) {
            String part = line.songPart();
            sb.append('|').append(part != null ? part : "").append('|').append(line.text())
                    .append('|').append(line.startTimeMs()).append(',').append(line.endTimeMs());
            for (Word word : line.words()) {
                sb.append(',').append(word.startMs()).append(':').append(word.endMs());
            }
        }
        return sb;
    }

    private void setErrorStateIfCurrent(int id) {
        Utils.runOnMainThread(() -> {
            if (id == requestId.get()) {
                setState(State.ERROR, null);
            }
        });
    }

    private void scheduleQueueFill(int id, boolean pending, List<VariantQuery> original,
                                   List<VariantQuery> derived, List<LyricsProvider> providers) {
        if (id != requestId.get() || !pending) {
            return;
        }
        List<VariantQuery> fillOriginal = List.copyOf(original);
        List<VariantQuery> fillDerived = List.copyOf(derived);
        List<LyricsProvider> fillProviders = List.copyOf(providers);
        runOnLookupThread(
                () -> fillQueueInBackground(id, fillOriginal, fillDerived, fillProviders));
    }

    private void seedCandidateQueue(int id, List<ScoredCandidate> scored, boolean validResult,
                                    @Nullable Lyrics result) {
        synchronized (candidateQueue) {
            if (id == requestId.get()) {
                candidateQueue.clear();
                for (ScoredCandidate sc : scored) {
                    if (validResult && sc.lyrics() == result) {
                        continue;
                    }
                    if (!shownFingerprints.contains(LyricsMatch.fingerprint(sc.lyrics()))) {
                        candidateQueue.add(sc);
                    }
                }
                phase2Done = false;
            }
        }
        reorderQueueByRemembered();
    }

    private void setState(State newState, @Nullable Lyrics lyrics) {
        if (newState == State.ERROR || newState == State.NOT_FOUND
                || newState == State.INSTRUMENTAL) {
            if (suppressForRequest == requestId.get()) {
                // The lyric on screen was chosen by the user; a failed lookup keeps it there.
                return;
            }
        }
        state = newState;
        currentLyrics = lyrics;

        LRCRedProvider.onDisplayed(lyrics);

        // A re-time only stays revertible while its result is still what is on screen.
        SyncPatch patch = activeSyncPatch;
        if (patch != null && (lyrics == null
                || !patch.afterFingerprint().equals(LyricsMatch.fingerprint(lyrics)))) {
            activeSyncPatch = null;
        }

        // A listener may remove itself while being notified.
        for (Listener listener : new ArrayList<>(listeners)) {
            try {
                listener.onLyricsChanged(newState, lyrics);
            } catch (Exception ex) {
                Logger.printException(() -> "Lyrics listener failure", ex);
            }
        }

        if (isLookupDone()) {
            LyricsPanelInstaller.enableLyricsTab();
        }
        if (newState == State.LOADED) {
            // The app never builds its own lyrics into the panel for a music video, so an
            // open one is covered from here instead.
            LyricsPanelInstaller.onLyricsPanelDetected();
            detectSections(lyrics);
        }
    }

    /**
     * Asks the AI for the sections of lyrics that ship without any, and puts them on screen once it
     * answers. A track change while the request is out would leave them on the wrong song, so the
     * callback checks the lyrics and the track it was asked about are still the current ones.
     */
    private void detectSections(@Nullable Lyrics lyrics) {
        if (!SectionDetector.isEnabled()) {
            return;
        }
        if (!SectionDetector.needsDetection(lyrics)) {
            return;
        }
        TrackInfo track = currentTrack;
        Lyrics target = lyrics;
        SectionTarget running = autoSectionTarget;
        if (track == null || (running != null && running.lyrics() == target)) {
            return;
        }
        SectionTarget sectionTarget = new SectionTarget(target, track);
        autoSectionTarget = sectionTarget;
        SectionDetector.detect(track, target,
                () -> autoSectionTarget == sectionTarget, sections -> {
                    if (autoSectionTarget == sectionTarget) {
                        autoSectionTarget = null;
                    }
                    // Sections belong to this exact lyrics object, never to whatever replaced it.
                    if (currentLyrics != target || currentTrack != track) {
                        return;
                    }
                    // The setting can be turned off while the request is in flight.
                    if (!LyricsAvailability.aiSections()) {
                        return;
                    }
                    if (sections == null) {
                        Logger.printDebug(() -> "AI section detection returned no sections for "
                                + track.title() + " - " + track.artist());
                        if (BaseSettings.DEBUG_TOAST_ON_ERROR.get()) {
                            Utils.showToastShort(str("morphe_music_lyrics_ai_section_failed"));
                        }
                        return;
                    }
                    setState(State.LOADED, SectionDetector.applySections(target, sections));
                });
    }

    public void requestSectionDetection() {
        if (!SectionDetector.isEnabled()) {
            return;
        }
        Lyrics target = currentLyrics;
        TrackInfo track = currentTrack;
        if (track == null || !SectionDetector.needsDetection(target)) {
            return;
        }
        if (manualSectionTarget != null) {
            return;
        }
        SectionTarget sectionTarget = new SectionTarget(target, track);
        manualSectionTarget = sectionTarget;
        notifySectionDetectionStateChanged();
        SectionDetector.detect(track, target,
                () -> manualSectionTarget == sectionTarget, sections -> {
                    if (manualSectionTarget == sectionTarget) {
                        manualSectionTarget = null;
                    }
                    if (currentLyrics != target || currentTrack != track) {
                        notifySectionDetectionStateChanged();
                        return;
                    }
                    if (!LyricsAvailability.aiSections()) {
                        notifySectionDetectionStateChanged();
                        return;
                    }
                    if (sections != null) {
                        pendingSections = new PendingSections(sections, sectionTarget);
                    }
                    notifySectionDetectionStateChanged();
                });
    }

    private void notifySectionDetectionStateChanged() {
        for (Listener listener : new ArrayList<>(listeners)) {
            try {
                listener.onSectionDetectionStateChanged();
            } catch (Exception ex) {
                Logger.printException(() -> "Section detection listener failure", ex);
            }
        }
    }

    public void applyPendingSections() {
        if (!LyricsAvailability.aiSections()) {
            return;
        }
        PendingSections pending = pendingSections;
        pendingSections = null;
        if (pending == null || currentLyrics != pending.target().lyrics()
                || currentTrack != pending.target().track()) {
            return;
        }
        setState(State.LOADED, SectionDetector.applySections(pending.target().lyrics(),
                pending.sections()));
    }

    public boolean hasPendingSections() {
        return pendingSections != null;
    }

    public boolean isSectionDetecting() {
        return manualSectionTarget != null;
    }

    public boolean areLyricsSynced() {
        Lyrics lyrics = currentLyrics;
        return lyrics != null && lyrics.synced() && !lyrics.isEmpty();
    }

    /**
     * The text the miniplayer and the media session show for the current position.
     * See {@link LyricsPresentation#miniLine}.
     */
    @Nullable
    public String getCurrentLineText() {
        Lyrics lyrics = currentLyrics;
        if (lyrics == null || !lyrics.synced() || lyrics.isEmpty()) {
            return null;
        }
        TrackInfo track = currentTrack;
        final long durationMs = track == null ? 0 : track.durationSeconds() * 1000L;
        return LyricsPresentation.miniLine(lyrics, durationMs, getPositionMs(),
                currentRawTitle, currentRawArtist);
    }

    public enum State {
        IDLE,
        LOADING,
        LOADED,
        NOT_FOUND,
        INSTRUMENTAL,
        ERROR
    }

    public interface Listener {

        /** Called on the main thread whenever the state or the lyrics change. */
        void onLyricsChanged(State state, @Nullable Lyrics lyrics);

        default void onSectionDetectionStateChanged() {
        }

        /** Called when playback state or seek timeline updates. */
        default void onPlaybackStateChanged(boolean playing) {
        }

        default void onExplicitSeek(long lyricPositionMs) {
        }

        /** Called when a track change is pending before metadata lookup starts or cancels. */
        default void onTrackTransition(boolean transitioning) {
        }

        /** Called when the temporary offset changes outside the panel's own drag. */
        default void onTemporaryOffsetChanged(int offsetMs) {
        }
    }

    record ScoredCandidate(int score, int rank, Lyrics lyrics)
            implements Comparable<ScoredCandidate> {
        @Override
        public int compareTo(ScoredCandidate other) {
            if (score != other.score) return Integer.compare(other.score, score);
            if (rank != other.rank) return Integer.compare(other.rank, rank);
            return 0;
        }
    }

    private record PendingTrack(TrackInfo track, String rawTitle, String rawArtist,
                                @Nullable Uri mediaUri, String videoId) {
    }

    private record SyncPatch(Lyrics before, String afterFingerprint) {
    }

    /**
     * One query of a lookup. {@code search} marks the user's own terms.
     */
    record VariantQuery(TrackInfo track, int penalty, boolean search) {
    }

    /**
     * The providers in the order they are asked.
     *
     * @param first  Asked at once.
     * @param second Asked if the first ones do not have good lyrics soon.
     * @param blind  Do not tell which song their lyrics are of, so they are asked last.
     */
    record ProviderStages(List<LyricsProvider> first, List<LyricsProvider> second, List<LyricsProvider> blind) {
        private static final int FIRST_COUNT = 4;

        static ProviderStages of(List<LyricsProvider> providers) {
            List<LyricsProvider> nonBlind = new ArrayList<>(providers.size());
            List<LyricsProvider> blind = new ArrayList<>();
            for (LyricsProvider provider : providers) {
                (LyricsMatch.isBlindProvider(provider) ? blind : nonBlind).add(provider);
            }
            final int firstCount = Math.min(FIRST_COUNT, nonBlind.size());
            return new ProviderStages(nonBlind.subList(0, firstCount),
                    nonBlind.subList(firstCount, nonBlind.size()), blind);
        }

        List<LyricsProvider> all() {
            return concat(concat(first, second), blind);
        }
    }

    private static <T> List<T> concat(List<T> first, List<T> second) {
        List<T> all = new ArrayList<>(first.size() + second.size());
        all.addAll(first);
        all.addAll(second);
        return all;
    }

    /** The two query tiers of a lookup: exact metadata first, spelling variants after. */
    private record Tiers(List<VariantQuery> original, List<VariantQuery> derived) {
    }

    private record LookupResult(@Nullable Lyrics best,
                                List<ScoredCandidate> scored,
                                Set<String> providersWithResults,
                                Set<String> providersFailed,
                                Set<String> providersAttempted,
                                Set<String> providersInstrumental,
                                boolean queueFillPending) {
    }

    record ProviderFetch(@Nullable Lyrics lyrics, int matchScore, boolean highMatch,
                         boolean blind, int penalty) {
    }
}
