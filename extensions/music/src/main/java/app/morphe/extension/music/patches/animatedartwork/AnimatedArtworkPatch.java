/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5082
 * https://github.com/MorpheApp/morphe-patches/pull/5858
 * https://github.com/MorpheApp/morphe-patches/pull/6001
 * https://github.com/MorpheApp/morphe-patches/pull/6024
 * https://github.com/MorpheApp/morphe-patches/pull/6651
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.animatedartwork;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.media.MediaMetadata;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import org.json.JSONException;

import java.io.File;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import app.morphe.extension.music.patches.lyrics.requests.SpotifyProvider;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeFilterPatch;
import app.morphe.extension.shared.ui.glass.GlassBackdrop;
import app.morphe.extension.shared.ui.glass.GlassStyle;
import app.morphe.extension.shared.utils.Folders;
import app.morphe.extension.shared.utils.HashUtils;

/**
 * Shows the Spotify Canvas or Yandex Music video shot of a song as the background of the player,
 * or the animated album artwork of Apple Music over the player artwork.
 */
@SuppressWarnings("unused")
public final class AnimatedArtworkPatch {

    /**
     * After the preferred source, the others are tried in this order.
     * Yandex Music is last, as it blocks the search in some countries.
     */
    public enum ArtworkSource {
        SPOTIFY_CANVAS("_spotify"),
        APPLE_MUSIC(""),
        YANDEX_MUSIC("_yandex");

        /**
         * Added to the song id for the cached file and the variant preference.
         * Empty for Apple Music, which was the only source in earlier versions.
         */
        final String songIdSuffix;

        ArtworkSource(String songIdSuffix) {
            this.songIdSuffix = songIdSuffix;
        }

        boolean isEnabled() {
            return switch (this) {
                case SPOTIFY_CANVAS -> Settings.SPOTIFY_CANVAS.get();
                case APPLE_MUSIC -> Settings.APPLE_MUSIC_ARTWORK.get();
                case YANDEX_MUSIC -> Settings.YANDEX_MUSIC_VIDEO_SHOT.get();
            };
        }

        /**
         * If the artwork is a portrait video shown as the background of the player,
         * instead of a square artwork over the player artwork.
         */
        boolean isPlayerBackground() {
            return this != APPLE_MUSIC;
        }
    }

    private static final boolean ENABLED = Settings.SPOTIFY_CANVAS.get() || Settings.APPLE_MUSIC_ARTWORK.get()
            || Settings.YANDEX_MUSIC_VIDEO_SHOT.get();

    /**
     * Shows all artwork as the player background, and hides the player controls while it plays.
     */
    static final boolean FULLSCREEN_PLAYER = ENABLED && Settings.FULLSCREEN_ANIMATED_PLAYER.get();

    /**
     * Apple Music artwork is square, and mostly cut off when it is shown as the player background.
     */
    private static final boolean FULLSCREEN_EXCLUDE_APPLE_ARTWORK =
            FULLSCREEN_PLAYER && Settings.FULLSCREEN_EXCLUDE_APPLE_ARTWORK.get();

    /**
     * @return If the artwork of the source is shown as the background of the full-screen player.
     */
    private static boolean isFullscreenPlayer(ArtworkSource source) {
        return FULLSCREEN_PLAYER && !(FULLSCREEN_EXCLUDE_APPLE_ARTWORK && source == ArtworkSource.APPLE_MUSIC);
    }

    private static final boolean GLASS_ACTION_BUTTONS = GlassStyle.isShown(Settings.GLASS_ACTION_BUTTONS);

    private static final String CACHE_FOLDER_NAME = "apple_music_artwork";
    private static final int MAX_CACHED_ARTWORKS = 40;

    /**
     * Index of the stream variant used for each song and source, after a variant failed to play.
     */
    private static final String VARIANT_PREFERENCES_NAME = "apple_music_artwork";

    /**
     * Searches and downloads one artwork at a time.
     */
    private static final ExecutorService executor = Executors.newSingleThreadExecutor();

    private static final class Song {
        final String title;
        final String artist;
        /**
         * The app first sets the metadata of a song without the album, or with the album of the
         * previous song, and sets the album shortly after. A change of only the album updates this
         * field and does not start another search.
         */
        @Nullable
        volatile String album;
        /**
         * Identifies the song, without the album.
         */
        final String key;
        /**
         * Duration of the played song in milliseconds, or 0 if the metadata has none.
         * A podcast episode and a song can share title and artist, but not duration.
         */
        final long durationMs;
        /**
         * If Apple Music was searched before the album was set and had no artwork.
         * The album makes the search more exact, so it is searched again once the album is set.
         */
        volatile boolean appleSearchedWithoutAlbum;

        Song(String title, String artist, @Nullable String album, long durationMs) {
            this.title = title;
            this.artist = artist;
            this.album = album;
            this.key = title + '|' + artist;
            this.durationMs = durationMs;
        }

        @NonNull
        @Override
        public String toString() {
            return key + '|' + album;
        }
    }

    /**
     * Song that is played. Set on the main thread.
     */
    @Nullable
    private static volatile Song currentSong;

    /**
     * If no music is loaded, such as after the player is closed. The artwork keeps playing
     * while the music is paused.
     */
    private static volatile boolean musicStopped;

    // Full-screen player only.

    /**
     * Cover of the current song, or null if the metadata has none.
     */
    @Nullable
    private static volatile Bitmap currentCover;
    private static volatile long currentDurationMs;
    @Nullable
    private static volatile PlaybackState currentPlaybackState;

    // Main thread only.

    /**
     * Downloaded artwork of the current song, or null if it has none, or it is still searched.
     */
    @Nullable
    private static File artworkFile;

    /**
     * Source of the artwork file.
     */
    private static ArtworkSource artworkSource = ArtworkSource.APPLE_MUSIC;

    /**
     * If the artwork of the current song already failed to play once.
     */
    private static boolean artworkRetried;

    private static WeakReference<ImageView> thumbnailRef = new WeakReference<>(null);

    private static WeakReference<AnimatedArtworkView> artworkViewRef = new WeakReference<>(null);

    private static final List<WeakReference<AnimatedArtworkView>> extraArtworkViews = new ArrayList<>();

    public interface ArtworkFileListener {
        void onArtworkFileChanged(@Nullable File file);
    }

    /** Must be accessed on main thread. */
    private static final List<WeakReference<ArtworkFileListener>> artworkFileListeners = new ArrayList<>();

    public static void addArtworkFileListener(ArtworkFileListener listener) {
        artworkFileListeners.removeIf(ref -> ref.get() == null || ref.get() == listener);
        artworkFileListeners.add(new WeakReference<>(listener));
    }

    public static void removeArtworkFileListener(ArtworkFileListener listener) {
        artworkFileListeners.removeIf(ref -> ref.get() == null || ref.get() == listener);
    }

    private static void notifyArtworkFileChanged() {
        Utils.runOnMainThreadNowOrLater(() -> {
            List<ArtworkFileListener> targets = new ArrayList<>();
            for (WeakReference<ArtworkFileListener> ref : artworkFileListeners) {
                ArtworkFileListener listener = ref.get();
                if (listener != null) targets.add(listener);
            }
            artworkFileListeners.removeIf(ref -> ref.get() == null);
            for (ArtworkFileListener listener : targets) {
                listener.onArtworkFileChanged(artworkFile);
            }
        });
    }

    /**
     * Injection point.
     *
     * @param thumbnail Artwork of the player.
     */
    public static void setPlayerThumbnail(ImageView thumbnail) {
        if (GLASS_ACTION_BUTTONS) GlassActionButtons.setPlayerThumbnail(thumbnail);
        if (!ENABLED) return;

        try {
            thumbnailRef = new WeakReference<>(thumbnail);
            updateArtworkView();
        } catch (Exception ex) {
            Logger.printException(() -> "setPlayerThumbnail failure", ex);
        }
    }

    @Nullable
    public static File currentArtworkFile() {
        return ENABLED ? artworkFile : null;
    }

    /**
     * Blocks for a few seconds.
     *
     * @param artwork Artwork from {@link #currentArtworkFile()}.
     * @return The artwork as a small square animated WebP image.
     * @throws java.io.InterruptedIOException If the thread is interrupted.
     */
    public static byte[] createAnimatedImage(File artwork) throws IOException {
        Utils.verifyOffMainThread();
        return AnimatedImageEncoder.encode(artwork);
    }

    /**
     * @return The file of the current artwork if it is a square artwork shown over the
     * player artwork, and not a video shown as the player background.
     */
    @Nullable
    public static File currentSquareArtworkFile() {
        return ENABLED && !isFullscreenPlayer(artworkSource) && !artworkSource.isPlayerBackground()
                ? artworkFile : null;
    }

    /**
     * @return If the player background video is on screen. False while it is still loading.
     */
    public static boolean isPlayerBackgroundShown() {
        return getShownPlayerBackground() != null;
    }

    @Nullable
    private static AnimatedArtworkView getShownPlayerBackground() {
        AnimatedArtworkView view = artworkViewRef.get();
        return view != null && view.isShownAsPlayerBackground() ? view : null;
    }

    /**
     * Draws the player background video behind the glass of the player.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    static final class PlayerBackgroundDrawer implements GlassBackdrop.SurfaceDrawer {
        static final PlayerBackgroundDrawer INSTANCE = new PlayerBackgroundDrawer();

        private PlayerBackgroundDrawer() {
        }

        @Override
        public void drawSurface(Canvas canvas, View surfaceView) {
            // The square artworks are never behind the glass.
            if (surfaceView == getShownPlayerBackground()) {
                surfaceView.draw(canvas);
            }
        }

        @Override
        public int stateHash() {
            AnimatedArtworkView view = getShownPlayerBackground();
            return view == null ? 0 : view.frameHash();
        }
    }

    /**
     * Plays a square artwork inside a container, which sets its size.
     */
    public static View attachSquareArtwork(ImageView thumbnail, ViewGroup container, File file,
                                           int width, int height) {
        AnimatedArtworkView view = AnimatedArtworkView.addInto(thumbnail, container, file, width, height);
        extraArtworkViews.add(new WeakReference<>(view));
        return view;
    }

    @Nullable
    public static View attachAnimatedArtwork(ImageView thumbnail) {
        return attachAnimatedArtwork(thumbnail, null);
    }

    @Nullable
    public static View attachAnimatedArtwork(ImageView thumbnail, @Nullable Runnable onPlaybackError) {
        File file = currentArtworkFile();
        if (file == null) return null;
        try {
            Utils.verifyOnMainThread();
            AnimatedArtworkView view = AnimatedArtworkView.addAbove(thumbnail, file);
            view.setPlaybackErrorListener(onPlaybackError);
            extraArtworkViews.add(new WeakReference<>(view));
            view.updatePlayback();
            return view;
        } catch (Exception ex) {
            Logger.printException(() -> "attachAnimatedArtwork failure", ex);
            return null;
        }
    }

    public static void detachAnimatedArtwork(@Nullable View view) {
        if (!(view instanceof AnimatedArtworkView animated)) return;
        Utils.verifyOnMainThread();
        extraArtworkViews.removeIf(ref -> ref.get() == animated);
        animated.remove();
    }

    /**
     * Injection point.
     */
    public static void onSetMetadata(@Nullable MediaMetadata metadata) {
        if (!ENABLED || metadata == null) return;

        try {
            String title = getMetadataString(metadata, MediaMetadata.METADATA_KEY_TITLE);
            String artist = getMetadataString(metadata, MediaMetadata.METADATA_KEY_ARTIST);
            // The app also sets the metadata without the artist while a song plays.
            if (title == null || artist == null) return;

            final long durationMs = Math.max(0, metadata.getLong(MediaMetadata.METADATA_KEY_DURATION));
            Song song = new Song(title, artist,
                    getMetadataString(metadata, MediaMetadata.METADATA_KEY_ALBUM), durationMs);
            if (FULLSCREEN_PLAYER) {
                if (durationMs > 0) {
                    currentDurationMs = durationMs;
                }
                Bitmap cover = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
                if (cover == null) cover = metadata.getBitmap(MediaMetadata.METADATA_KEY_ART);
                // Keep the cover of the song if the app sets its metadata again without it.
                Song previous = currentSong;
                if (cover != null || previous == null || !previous.key.equals(song.key)) {
                    currentCover = ThemeFilterPatch.getWindowArtwork(cover);
                }
            }
            Utils.runOnMainThreadNowOrLater(() -> setCurrentSong(song));
        } catch (Exception ex) {
            Logger.printException(() -> "onSetMetadata failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void onSetPlaybackState(@Nullable PlaybackState state) {
        if (!ENABLED || state == null) return;

        try {
            if (FULLSCREEN_PLAYER) {
                currentPlaybackState = state;
            }

            final int playbackState = state.getState();
            final boolean stopped = playbackState == PlaybackState.STATE_NONE
                    || playbackState == PlaybackState.STATE_STOPPED;
            if (musicStopped == stopped) return;
            musicStopped = stopped;

            Utils.runOnMainThreadNowOrLater(() -> {
                AnimatedArtworkView artworkView = artworkViewRef.get();
                if (artworkView != null) {
                    artworkView.updatePlayback();
                }
                for (WeakReference<AnimatedArtworkView> ref : extraArtworkViews) {
                    AnimatedArtworkView extra = ref.get();
                    if (extra != null) {
                        extra.updatePlayback();
                    }
                }
                extraArtworkViews.removeIf(ref -> ref.get() == null);
            });
        } catch (Exception ex) {
            Logger.printException(() -> "onSetPlaybackState failure", ex);
        }
    }

    static boolean isMusicStopped() {
        return musicStopped;
    }

    @Nullable
    static String getCurrentTitle() {
        Song song = currentSong;
        return song != null ? song.title : null;
    }

    @Nullable
    static String getCurrentArtist() {
        Song song = currentSong;
        return song != null ? song.artist : null;
    }

    @Nullable
    static Bitmap getCurrentCover() {
        return currentCover;
    }

    static long getCurrentDurationMs() {
        return currentDurationMs;
    }

    static long getCurrentPositionMs() {
        PlaybackState state = currentPlaybackState;
        if (state == null) return 0;

        long position = state.getPosition();
        if (state.getState() == PlaybackState.STATE_PLAYING) {
            position += (long) ((SystemClock.elapsedRealtime() - state.getLastPositionUpdateTime())
                    * state.getPlaybackSpeed());
        }
        final long duration = currentDurationMs;
        if (duration > 0) position = Math.min(position, duration);
        return Math.max(0, position);
    }

    @Nullable
    private static String getMetadataString(MediaMetadata metadata, String key) {
        String value = metadata.getString(key);
        if (value == null) return null;
        value = value.trim();
        return value.isEmpty() ? null : value;
    }

    private static void setCurrentSong(Song song) {
        Song previousSong = currentSong;
        if (previousSong != null && previousSong.key.equals(song.key)) {
            String album = song.album;
            if (album != null && !album.equals(previousSong.album)) {
                Logger.printDebug(() -> "Album changed: " + album + " for: " + previousSong.key);
                previousSong.album = album;
                if (previousSong.appleSearchedWithoutAlbum && artworkFile == null) {
                    previousSong.appleSearchedWithoutAlbum = false;
                    executor.execute(() -> findArtwork(previousSong, List.of(ArtworkSource.APPLE_MUSIC)));
                }
            }
            return;
        }

        Logger.printDebug(() -> "Song changed: " + song);
        currentSong = song;
        artworkFile = null;
        artworkRetried = false;
        updateArtworkView();
        notifyArtworkFileChanged();

        executor.execute(() -> findArtwork(song));
    }

    /**
     * Adds, replaces or removes the artwork view to match the current artwork and player.
     */
    private static void updateArtworkView() {
        Utils.verifyOnMainThread();
        ImageView thumbnail = thumbnailRef.get();
        File file = artworkFile;
        final boolean playerBackground = isFullscreenPlayer(artworkSource) || artworkSource.isPlayerBackground();

        AnimatedArtworkView artworkView = artworkViewRef.get();
        if (artworkView != null && !artworkView.shows(thumbnail, file, playerBackground)) {
            artworkView.remove();
            artworkView = null;
        }

        if (artworkView == null && thumbnail != null && file != null) {
            artworkView = playerBackground
                    ? AnimatedArtworkView.addPlayerBackground(thumbnail, file)
                    : AnimatedArtworkView.addAbove(thumbnail, file);
        }

        artworkViewRef = new WeakReference<>(artworkView);
    }

    /**
     * Called when the artwork view could not play its file.
     */
    static void onArtworkPlaybackError(AnimatedArtworkView artworkView) {
        AnimatedArtworkView mainView = artworkViewRef.get();
        // An embedded view of a previous artwork is ignored, like a previous main view.
        if (artworkView != mainView && !(artworkView.embedded && artworkView.playsFile(artworkFile))) return;

        artworkView.remove();
        // The embedded view plays the same file, so the main view is replaced as well.
        if (mainView != null && mainView != artworkView) mainView.remove();
        artworkViewRef = new WeakReference<>(null);

        File missingFile = artworkFile;
        if (missingFile != null && !missingFile.exists()) {
            // The system or the app cleared the cache. The file is downloaded again.
            Logger.printDebug(() -> "Artwork file was deleted, downloading again: " + missingFile);
            artworkFile = null;
            notifyArtworkFileChanged();
            Song song = currentSong;
            if (song != null) {
                executor.execute(() -> findArtwork(song));
            }
            return;
        }

        if (!artworkRetried) {
            Logger.printDebug(() -> "Artwork failed to play, trying again");
            artworkRetried = true;
            updateArtworkView();
            return;
        }

        Song song = currentSong;
        File file = artworkFile;
        ArtworkSource source = artworkSource;
        artworkFile = null;
        notifyArtworkFileChanged();
        if (song == null || file == null) return;

        executor.execute(() -> {
            try {
                Logger.printDebug(() -> "Artwork failed to play, using the next variant");
                SharedPreferences preferences = getVariantPreferences();
                String variantKey = getSongId(song) + source.songIdSuffix;
                preferences.edit().putInt(variantKey, preferences.getInt(variantKey, 0) + 1).apply();
                Utils.deleteQuietly(file);

                findArtwork(song);
            } catch (Exception ex) {
                Logger.printException(() -> "onArtworkPlaybackError failure", ex);
            }
        });
    }

    private static void findArtwork(Song song) {
        findArtwork(song, getEnabledSources());
    }

    private static void findArtwork(Song song, List<ArtworkSource> sources) {
        try {
            String songId = getSongId(song);
            File folder = new File(Utils.getContext().getCacheDir(), CACHE_FOLDER_NAME);

            for (ArtworkSource source : sources) {
                if (song != currentSong) return;

                File file;
                try {
                    file = findArtwork(song, songId, source, folder);
                } catch (IOException | JSONException ex) {
                    Logger.printInfo(() -> "Could not get the " + source + " artwork of: " + song, ex);
                    continue;
                }
                if (file == null) continue;

                Utils.runOnMainThreadNowOrLater(() -> {
                    if (song != currentSong) return;
                    artworkFile = file;
                    artworkSource = source;
                    updateArtworkView();
                    notifyArtworkFileChanged();
                });
                return;
            }

            Logger.printDebug(() -> "No animated artwork for: " + song);
        } catch (Exception ex) {
            Logger.printException(() -> "findArtwork failure", ex);
        }
    }

    /**
     * @return The preferred source first.
     */
    private static List<ArtworkSource> getEnabledSources() {
        ArtworkSource preferred = Settings.ANIMATED_ARTWORK_PRIORITY.get();
        List<ArtworkSource> sources = new ArrayList<>();
        if (preferred.isEnabled()) sources.add(preferred);
        for (ArtworkSource source : ArtworkSource.values()) {
            if (source != preferred && source.isEnabled()) sources.add(source);
        }
        return sources;
    }

    /**
     * @return The cached or downloaded artwork of the source, or null if it has none.
     */
    @Nullable
    private static File findArtwork(Song song, String songId, ArtworkSource source, File folder)
            throws Exception {
        String variantKey = songId + source.songIdSuffix;
        final int variant = getVariantPreferences().getInt(variantKey, 0);
        File file = new File(folder, variantKey + "_" + variant + ".mp4");
        if (file.exists()) {
            // Keeps the artworks that are played again when the oldest ones are deleted.
            if (!file.setLastModified(System.currentTimeMillis())) {
                Logger.printDebug(() -> "Could not update the modified time of: " + file);
            }
            return file;
        }

        List<String> variantUrls;
        if (source == ArtworkSource.SPOTIFY_CANVAS) {
            String url = new SpotifyProvider().findCanvasUrl(song.title, song.artist, song.durationMs);
            variantUrls = url == null ? List.of() : List.of(url);
        } else if (source == ArtworkSource.YANDEX_MUSIC) {
            String url = YandexMusicCatalog.findVideoShot(song.title, song.artist, song.album, song.durationMs);
            variantUrls = url == null ? List.of() : List.of(url);
        } else {
            String album = song.album;
            String playlistUrl = AppleMusicCatalog.findMotionArtwork(song.title, song.artist, album, song.durationMs);
            if (playlistUrl == null && album == null) {
                album = song.album;
                if (album == null) {
                    song.appleSearchedWithoutAlbum = true;
                } else if (song == currentSong) {
                    // The album was set during the search.
                    playlistUrl = AppleMusicCatalog.findMotionArtwork(song.title, song.artist, album, song.durationMs);
                }
            }
            variantUrls = playlistUrl == null ? List.of() : HlsDownloader.getVariantUrls(playlistUrl);
        }
        if (variant >= variantUrls.size() || song != currentSong) return null;

        if (!folder.isDirectory() && !folder.mkdirs()) {
            throw new IOException("Could not create folder: " + folder);
        }
        String url = variantUrls.get(variant);
        if (source.isPlayerBackground()) {
            HlsDownloader.downloadVideo(url, file);
        } else {
            HlsDownloader.download(url, file);
        }
        Logger.printDebug(() -> "Downloaded " + source + " artwork variant " + variant + " of "
                + variantUrls.size() + " (" + file.length() + " bytes) for: " + song);

        trimCache(folder);
        return file;
    }

    private static SharedPreferences getVariantPreferences() {
        return Utils.getContext().getSharedPreferences(VARIANT_PREFERENCES_NAME, Context.MODE_PRIVATE);
    }

    private static String getSongId(Song song) {
        // The duration is part of the id, so the artwork cached for a song is never
        // served for a podcast episode with the same title and artist.
        String idInput = song.key + '|' + song.durationMs / 1000;
        return HashUtils.hashHex(HashUtils.MD5, idInput);
    }

    /**
     * Deletes the oldest artworks.
     */
    private static void trimCache(File folder) {
        List<File> files = new ArrayList<>(Folders.list(folder));
        files.sort(Comparator.comparingLong(File::lastModified));
        for (int i = 0, count = files.size() - MAX_CACHED_ARTWORKS; i < count; i++) {
            Utils.deleteQuietly(files.get(i));
        }
    }

    /**
     * Corner radius dimensions of the full size player. Medium is only in older app versions.
     */
    private static final String[] MAXIMIZED_RADIUS_NAMES = {
            "watch_fragment_corner_radius_maximized_large",
            "watch_fragment_corner_radius_maximized_medium"
    };

    /**
     * Ids of {@link #MAXIMIZED_RADIUS_NAMES}, looked up once the setting is first used.
     */
    @Nullable
    private static int[] maximizedRadiusIds;

    /**
     * Ids of {@link #MAXIMIZED_RADIUS_NAMES} with references resolved. A layout attribute gives
     * the id of the last resource of a reference chain, and in newer app versions the large
     * radius refers to a shared radius.
     */
    @Nullable
    private static int[] resolvedMaximizedRadiusIds;

    private static void loadCornerRadiusIds(Resources resources) {
        if (maximizedRadiusIds != null) return;

        final int count = MAXIMIZED_RADIUS_NAMES.length;
        int[] ids = new int[count];
        int[] resolvedIds = new int[count];
        TypedValue value = new TypedValue();
        for (int i = 0; i < count; i++) {
            final int id = ResourceUtils.getIdentifier(ResourceType.DIMEN, MAXIMIZED_RADIUS_NAMES[i]);
            if (id == 0) continue;

            ids[i] = id;
            resources.getValue(id, value, true);
            resolvedIds[i] = value.resourceId;
        }

        maximizedRadiusIds = ids;
        resolvedMaximizedRadiusIds = resolvedIds;
    }

    private static boolean containsCornerRadiusId(@Nullable int[] ids, int id) {
        if (ids == null || id == 0) return false;

        for (int candidate : ids) {
            if (candidate == id) return true;
        }
        return false;
    }

    /**
     * Injection point. Replaces the layout attribute reads of the player layout.
     */
    public static int getDimensionPixelSize(TypedArray array, int index, int defaultValue) {
        if (Settings.SHARP_ALBUM_ART_CORNERS.get()) {
            try {
                loadCornerRadiusIds(array.getResources());
                if (containsCornerRadiusId(resolvedMaximizedRadiusIds, array.getResourceId(index, 0))) {
                    return 0;
                }
            } catch (Exception ex) {
                Logger.printException(() -> "getDimensionPixelSize failure", ex);
            }
        }

        return array.getDimensionPixelSize(index, defaultValue);
    }

    /**
     * Injection point. Replaces the dimension reads of the swiped artwork pages.
     */
    public static int getDimensionPixelSize(Resources resources, int id) {
        if (Settings.SHARP_ALBUM_ART_CORNERS.get()) {
            try {
                loadCornerRadiusIds(resources);
                if (containsCornerRadiusId(maximizedRadiusIds, id)) {
                    return 0;
                }
            } catch (Exception ex) {
                Logger.printException(() -> "getDimensionPixelSize failure", ex);
            }
        }

        return resources.getDimensionPixelSize(id);
    }
}
