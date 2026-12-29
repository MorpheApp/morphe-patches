/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3953
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.queue;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.text.Layout;
import android.util.Base64;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityManager;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.google.protobuf.MessageLite;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.Future;

import app.morphe.extension.shared.ByteTrieSearch;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.utils.AuthUtils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.innertube.IconOuterClass.Icon;
import app.morphe.extension.shared.innertube.IconOuterClass.YTIconType;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.SingleColumnWatchNextResults;
import app.morphe.extension.shared.innertube.queue.PlaylistQueueRenderer;
import app.morphe.extension.youtube.patches.AddToQueuePatch;
import app.morphe.extension.youtube.patches.LoadVideoPatch;
import app.morphe.extension.youtube.patches.LocalQueuePatch;
import app.morphe.extension.youtube.patches.OpenVideosFullscreenHookPatch;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.originaltitles.RestoreOriginalTitlesPatch;
import app.morphe.extension.youtube.patches.playback.PlaybackSessionSnapshot;
import app.morphe.extension.youtube.patches.utils.FeedVideoCardsPatch;
import app.morphe.extension.youtube.patches.utils.FlyoutUtils;
import app.morphe.extension.youtube.patches.utils.requests.ChannelIdRequest;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.shared.ShortsPlayerState;

@SuppressWarnings("unused")
public final class NativePlaylistQueuePatch {
    private static final String SAVE_VIDEO_IDS_ARGUMENT = "app.morphe.native_playlist_queue.save_video_ids";
    private static final String ENDPOINT_TAG_KEY = "com.google.android.libraries.youtube.innertube.endpoint.tag";
    private static final String SENDER_VIEW_KEY = "com.google.android.libraries.youtube.rendering.elements.sender_view";
    static final String MIX_PLAYLIST_ID_PREFIX = "RD";
    private static final int UNDO_DURATION_MILLISECONDS = 5_000;
    private static final int ACCESSIBLE_UNDO_DURATION_MILLISECONDS = 20_000;

    // Native navigation can be rejected (for example while signed out). A failed
    // click must not authorize a much later, unrelated open of the same video.
    private static final int NAVIGATION_TIMEOUT_MILLISECONDS = 10_000;

    private static final ByteTrieSearch CARD_COMPONENTS = new ByteTrieSearch(
            ByteTrieSearch.convertStringsToBytes("video_lockup_with_attachment.e"));
    private static final Map<String, VideoMetadata> metadataCache =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(1000));

    // Accessed only on the main thread; shared lookups may outlive the queue.
    private static final Set<String> pendingMetadata = new HashSet<>();
    private static final Map<String, QueueRatingActions> ratingActions =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(50));

    /**
     * The last watch next responses that were read, compared by identity. The app parses a response it
     * keeps again, after 'Hide related videos' and the 'Classic Two-Rows' action bar changed it in place.
     * The serialized size of the response saved by the first read is then wrong, so it cannot be serialized.
     * Synchronized on itself.
     */
    private static final WeakReference<?>[] readWatchNextResponses = new WeakReference<?>[8];
    private static int readWatchNextResponseIndex;

    /** Implemented on the native playlist controller during patching. */
    public interface PlaylistController {
        String patch_getVideoId();
        String patch_getPlaylistId();
        Object patch_getModel();
        Object patch_getPanel();
        int patch_findQueueRow(Object target);
        void patch_markQueueRows();
        boolean patch_isAttached();
        Object patch_getNavigator();
        Object patch_updatePanel(byte[] panel);
        void patch_restorePanel(Object expectedModel, Object originalModel);
        void patch_showQueueFeedback(byte[] command);
    }

    /** Native playlist controls, which hold the playlist's navigator. */
    public interface NavigatorOwner {
        Object patch_getNavigator();
    }

    /** Native control owner; weak registration allows eligibility refresh after local edits. */
    public interface PlayerControls {
        Object patch_getNavigator();
        void patch_refreshNavigation();
    }

    /** Native notification owner; its service navigator can load without a watch screen. */
    public interface MediaControls {
        ServiceNavigator patch_getQueueNavigator();
    }

    /** Native adapter publishes capability changes to both notification paths. */
    public interface NotificationControls {
        MediaControls patch_getQueueMediaControls();
        void patch_refreshQueueNotification();
    }

    public interface ServiceNavigator {
        /** No active player is bound while the service is starting or resetting. */
        @Nullable
        String patch_getVideoId();
        NativePlayback patch_getQueuePlayback();
        void patch_navigateQueue(boolean next);
        boolean patch_canNavigateQueue(boolean next);
    }

    /** Newer players keep their watch-history window separately from the queue. */
    public interface DirectQueueNavigator extends ServiceNavigator {
        Enum<?> patch_getQueueNavigationIntent(Object request);
        boolean patch_canNavigateNativeQueue(Object request);
    }

    public interface PlaylistNavigator extends ServiceNavigator {
        Enum<?> patch_getPlaylistIntent(Object request);
        void patch_resumePlaylistNavigation(Object request);
    }

    /** Bridge to YouTube's mutable playback queue, independent of the watch view. */
    public interface NativePlayback {
        boolean patch_isLocalQueue();
        Object patch_getQueueSequence();
        boolean patch_attachQueue(byte[] panel, byte[] currentWatchCommand);
        void patch_updateSnapshot(byte[] panel);
        int patch_getSelectedIndex();
        int patch_getRepeatMode();
        void patch_restoreQueueRepeat(int repeatMode);
        boolean patch_clearQueue();
    }

    public interface RepeatHeader {
        Object patch_getNavigator();
        Object patch_getPanel();
        void patch_enableRepeat();
        void patch_setRepeatMode(int mode);
        void patch_setShuffleAvailable(boolean available);
    }

    /** Native playlist title and its currently bound panel. */
    public interface PlaylistTitle {
        Object patch_getPanel();
        TextView patch_getTitle();
    }

    /** Read-only identity of a model which passed YouTube's stale-video checks. */
    public interface PlaylistModel {
        String patch_getPlaylistId();
    }

    /** Native list whose existing scroll listener requested another page. */
    public interface PagingOwner {
        Object patch_getPlaylistList();
        @Nullable LoadingView patch_getPlaylistLoadingView();
    }

    public interface LoadingView {
        void patch_setPlaylistLoading(boolean loading);
    }

    /** Native listener bridge retains the bound endpoint before logging decorates it. */
    public interface RowClick {
        Object patch_getQueueEndpoint();
    }

    /** Refreshes the native swipe widget's existing foreground background cache. */
    public interface SwipeBackground {
        void patch_refreshQueueSwipeBackground();
    }

    /** Nonserialized ownership bit on native rows from an accepted local panel. */
    public interface QueuePanel {
        boolean patch_isQueueOwned();
    }

    public interface QueueRow {
        boolean patch_isQueueOwned();
    }

    /** Native adapter bridge; its rows are the exact accepted protobuf objects. */
    public interface ReorderItems {
        int patch_getSize();
        Object patch_getQueueRow(int index);
    }

    private static final class DragSession {
        final Object holder;
        final ReorderItems items;
        final Object model;
        final PlaylistQueue snapshot;
        final Object row;
        final int from;
        boolean ended;

        DragSession(Object holder, ReorderItems items, Object row, int from) {
            this.holder = holder;
            this.items = items;
            this.row = row;
            this.from = from;
            model = publishedModel;
            snapshot = queue;
        }
    }

    private static DragSession dragSession;
    private static WeakReference<PlaylistController> controllerRef = new WeakReference<>(null);
    private static volatile PlaylistQueue queue;
    private record MixChoice(String token, String playlistId, String videoId,
                             WeakReference<PlaylistController> controller,
                             WeakReference<NativePlayback> playback, Map<String, String> headers, Locale locale) {}
    private static MixChoice pendingMixChoice;
    private static volatile MixChoice pendingMixAddition;
    private static WeakReference<NativePlayback> nativePlaybackRef = new WeakReference<>(null);
    // Playback wrapper holding the synthetic queue attached by startLocalQueueVideo.
    // Tracked separately so it can be cleared without claiming native queue ownership.
    private static WeakReference<NativePlayback> syntheticLocalPlaybackRef = new WeakReference<>(null);
    // True while startLocalQueueVideo navigates the synthetic queue.
    private static volatile boolean localQueueNavigation;
    private static Object originalModel;
    private static Object publishedModel;
    private record TitleWidth(int original, int applied) {}
    private static final Map<TextView, TitleWidth> originalTitleWidths = new WeakHashMap<>();

    // The running video keeps its original player-response identity when only its
    // navigation is replaced. Retain this exact source/owner through Clear and Undo;
    // do not rewrite shared VideoInformation or claim another playlist/player.
    private record ConvertedPlaylist(String videoId, String playlistId, WeakReference<NativePlayback> playback) {}
    private static volatile ConvertedPlaylist convertedPlaylist;

    // Background playback can confirm selection before the watch screen catches up.
    private static boolean selectionNeedsPublishing;
    private static boolean publishing;
    private static boolean observingPlayer;

    // Main-thread-owned source-page worker, separate from an incoming playlist addition.
    @Nullable
    private static Future<?> playlistRequest;
    @Nullable
    private static Object playlistRequestToken;
    private record PlaylistWindow(PlaylistQueue.Entry playing) {}
    @Nullable
    private static PlaylistQueue.Entry playlistWindowEntry;
    private record PlaylistConversion(WeakReference<PlaylistController> controller, WeakReference<NativePlayback> playback,
                                      WeakReference<Object> model, String videoId, String playlistId,
                                      @Nullable Map<String, String> headers) {}
    private record PlaylistNavigation(WeakReference<PlaylistNavigator> navigator, Object request,
                                      PlaylistQueue.Entry playing, Object origin,
                                      WeakReference<NativePlayback> playback) {}
    @Nullable
    private static PlaylistNavigation playlistNavigation;
    private enum PlaylistOperation { SHUFFLE, SAVE }
    @Nullable
    private static PlaylistOperation playlistOperation;
    private static WeakReference<LoadingView> playlistLoadingView = new WeakReference<>(null);

    // Incoming Next can fetch independently while the queue's source continues paging.
    private record PlaylistAddition(boolean playLast, WeakReference<NativePlayback> playback,
                                    @Nullable PlaylistQueue.Source source) {}
    @Nullable
    private static PlaylistAddition playlistAddition;
    @Nullable
    private static Future<?> playlistAdditionRequest;

    // SharedPreferences holds listeners weakly. Retain ours for the installed patch's lifetime.
    private static final SharedPreferences.OnSharedPreferenceChangeListener QUEUE_SETTING_LISTENER =
            (preferences, key) -> {
                if (Settings.QUEUE_TYPE.key.equals(key) || Settings.NATIVE_QUEUE_FETCH_ON_SCROLL.key.equals(key)) {
                    // Let the setting cache update before checking the chosen provider.
                    Utils.runOnMainThread(() -> {
                        try {
                            if (Settings.QUEUE_TYPE.key.equals(key) && !LocalQueuePatch.isEnabled()) {
                                clearLocalQueuePlayback();
                            }
                            if (!AddToQueuePatch.isNativeQueueEnabled()) {
                                releaseNativeQueue();
                            } else if (Settings.NATIVE_QUEUE_FETCH_ON_SCROLL.key.equals(key)) {
                                if (playlistRequestToken instanceof PlaylistWindow) {
                                    cancelPlaylistRequest();
                                }
                                playlistWindowEntry = null;
                                loadPlaylistWindow();
                            }
                        } catch (Exception ex) {
                            Logger.printException(() -> "Queue type setting change failure", ex);
                        }
                    });
                }
            };

    private static final QueueShortsSession shortsSession = new QueueShortsSession();

    // A return response can precede Shorts detachment. Remember its controller
    // weakly, without transferring the old panel's ownership/restoration baseline.
    private static WeakReference<PlaylistController> shortsControllerRef = new WeakReference<>(null);
    private record RowSelection(PlaylistQueue.Entry entry, int repeatMode) {}
    private static RowSelection pendingSelection;

    // A menu click can open the first video before a watch controller exists.
    // Keep this intent separate from an attached, usable native queue.
    private static QueueStart pendingQueueStart;
    private static int pendingQueueStartInlinePlaybackBlockId;
    private static final class ClosedPlayback {
        final long positionMilliseconds;
        @Nullable PlaylistController feedbackOwner;

        ClosedPlayback(long positionMilliseconds, @Nullable PlaylistController feedbackOwner) {
            this.positionMilliseconds = positionMilliseconds;

            // Keep the dispatcher alive through teardown, then release it on show.
            // The Undo expiry also bounds a close that never finishes. This owner
            // is never used to restore playback.
            this.feedbackOwner = feedbackOwner;
        }
    }

    private record PendingUndo(String token, PlaylistQueue before, WeakReference<NativePlayback> playback,
                               @Nullable ClosedPlayback closedPlayback) {}
    private static PendingUndo pendingUndo;

    // Reload opens a standalone video, which may have no playlist model. Its
    // dispatched intent and completed native playback transition identify the owner.
    private static final class PendingReload {
        final PlaylistQueue before;
        WeakReference<PlaylistController> controller = new WeakReference<>(null);
        boolean opening;
        boolean watchDispatched;

        PendingReload(PlaylistQueue before) {
            this.before = before;
        }
    }
    private static PendingReload pendingReload;
    private static final Set<RepeatHeader> repeatHeaders = Collections.newSetFromMap(new WeakHashMap<>());
    private static final Set<PlayerControls> playerControls = Collections.newSetFromMap(new WeakHashMap<>());
    private static final Set<NotificationControls> notificationControls = Collections.newSetFromMap(new WeakHashMap<>());

    private NativePlaylistQueuePatch() {}

    public static boolean canQueuePlaylist() {
        if (!AddToQueuePatch.isNativeQueueEnabled()) {
            return false;
        }
        if (canStartQueue()) {
            return true;
        }
        PlaylistController controller = readyController();
        if (controller != null) {
            return queue == null ? playbackFor(controller) != null : isQueuePlayback(controller, nativePlaybackRef.get());
        }
        controller = playingPlaylistController();
        return queue == null && controller != null && playbackFor(controller) != null;
    }

    @Nullable
    public static Runnable getPlaylistQueueAction(String playlistId, boolean playLast) {
        if (!AddToQueuePatch.isNativeQueueEnabled() || !PlaylistCardSource.isPlaylistId(playlistId)) {
            return null;
        }
        return () -> {
            if (canStartQueue()) {
                // Next and Last both start at the first playable video without playback.
                startPlaylistQueue(playlistId);
            } else if (queue == null) {
                convertPlayingPlaylist(() -> addPlaylist(playlistId, playLast));
            } else {
                addPlaylist(playlistId, playLast);
            }
        };
    }

    /** Preserve the accepted playing list before handing additions to the existing queue actions. */
    private static void convertPlayingPlaylist(Runnable after) {
        try {
            if (!AddToQueuePatch.isNativeQueueEnabled() || queue != null || publishing
                    || dragSession != null || pendingSelection != null || playlistRequestToken != null) {
                Utils.showSnackbarShort(str("morphe_native_playlist_queue_not_ready"));
                return;
            }
            PlaylistController controller = readyController();
            if (controller != null) {
                // Standalone playback already has the same in-place queue attachment path.
                Object baseline = controller.patch_getModel();
                if (publish(controller, new PlaylistQueue(controller.patch_getVideoId(), VideoInformation.getVideoTitle()), true)) {
                    originalModel = baseline;
                    after.run();
                }
                return;
            }
            controller = playingPlaylistController();
            NativePlayback playback = controller == null ? null : playbackFor(controller);
            if (controller == null || playback == null || !(controller.patch_getPanel() instanceof MessageLite panel)) {
                Utils.showSnackbarShort(str("morphe_native_playlist_queue_not_ready"));
                return;
            }
            String playlistId = controller.patch_getPlaylistId();
            final boolean mix = playlistId.startsWith(MIX_PLAYLIST_ID_PREFIX);
            PlaylistPages.Source owner = PlaylistPages.current();
            PlaylistPage.Account account = owner == null ? null : owner.patch_getPlaylistAccount();
            if (!mix && account == null) {
                Utils.showSnackbarShort(str("morphe_native_playlist_queue_not_ready"));
                return;
            }
            var conversion = new PlaylistConversion(new WeakReference<>(controller), new WeakReference<>(playback),
                    new WeakReference<>(controller.patch_getModel()), controller.patch_getVideoId(), playlistId,
                    mix ? Map.copyOf(AuthUtils.getRequestHeader()) : null);
            var source = mix ? null : new PlaylistQueue.Source(playlistId, account);
            playlistRequestToken = conversion;
            FlyoutUtils.dismissFlyout();
            playlistRequest = Utils.submitOnBackgroundThread(() -> {
                PlaylistQueue candidate = null;
                try {
                    candidate = loadPlayingPlaylist(owner, source, panel, conversion);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                } catch (Exception ex) {
                    Logger.printException(() -> "Could not preserve the playing playlist", ex);
                }
                PlaylistQueue result = Thread.currentThread().isInterrupted() ? null : candidate;
                Utils.runOnMainThread(() -> completePlaylistConversion(conversion, owner, source, result, after));
                return null;
            });
        } catch (Exception ex) {
            cancelPlaylistRequest();
            Logger.printException(() -> "convertPlayingPlaylist failure", ex);
            Utils.showSnackbarShort(str("morphe_native_playlist_queue_unavailable"));
        }
    }

    private static PlaylistQueue loadPlayingPlaylist(@Nullable PlaylistPages.Source owner, @Nullable PlaylistQueue.Source source,
                                                     MessageLite panel, PlaylistConversion conversion) throws Exception {
        Utils.verifyOffMainThread();
        PlaylistPage playing = PlaylistPage.readPanel(panel, conversion.playlistId());
        final int selected = playing.selectedIndex();
        if (selected < 0 || !playing.rows().get(selected).entry().videoId().equals(conversion.videoId())) {
            throw new IllegalArgumentException("Playing playlist has no matching selected occurrence");
        }
        PlaylistPage.Anchor firstRowAnchor = playing.rows().get(0).anchor();
        // Mixes retain the finite generated batch already accepted by the player.
        if (source == null || (firstRowAnchor != null && firstRowAnchor.index() == 0)) {
            return PlaylistQueue.fromPage(playing, source).select(selected);
        }
        PlaylistPage.Anchor anchor = playing.rows().get(selected).anchor();
        if (anchor == null) {
            throw new IllegalArgumentException("Playing playlist row has no anchor");
        }
        PlaylistPage first = PlaylistPages.first(owner, source);
        PlaylistQueue candidate = PlaylistQueue.fromPage(first, source);
        int position = first.find(anchor);
        if (position >= 0) {
            return candidate.select(position);
        }
        // Local playback indexes are contiguous. Recover the prefix through the
        // exact playing occurrence before handing its remaining tail to paging.
        PlaylistQueue.Source candidateSource;
        while ((candidateSource = candidate.source()) != null) {
            PlaylistPage.Anchor candidateAnchor = candidateSource.anchor();
            if (candidateAnchor == null || candidateAnchor.index() >= anchor.index()) {
                break;
            }
            if (Thread.currentThread().isInterrupted()) {
                throw new InterruptedException();
            }
            var page = PlaylistPages.next(owner, candidateSource);
            final int previous = page.page().find(candidateAnchor);
            position = page.page().find(anchor);
            final int boundary = candidateSource.boundary();
            candidate = candidate.appendPage(page.page(), page.end());
            if (position > previous) {
                return candidate.select(boundary + position - previous - 1);
            }
        }
        throw new IllegalArgumentException("Playlist changed before its playing occurrence could be preserved");
    }

    private static void completePlaylistConversion(PlaylistConversion conversion, @Nullable PlaylistPages.Source owner,
                                                   @Nullable PlaylistQueue.Source source, @Nullable PlaylistQueue candidate,
                                                   Runnable after) {
        if (playlistRequestToken != conversion) {
            return;
        }
        playlistRequestToken = null;
        playlistRequest = null;
        try {
            PlaylistController controller = conversion.controller().get();
            NativePlayback playback = conversion.playback().get();
            if (!AddToQueuePatch.isNativeQueueEnabled() || queue != null || controller == null
                    || controller != playingPlaylistController() || controller.patch_getModel() != conversion.model().get()
                    || !conversion.videoId().equals(controller.patch_getVideoId())
                    || !conversion.playlistId().equals(controller.patch_getPlaylistId())
                    || playback == null || playbackFor(controller) != playback
                    || conversion.headers() != null && !conversion.headers().equals(AuthUtils.getRequestHeader())
                    || source != null && !isCurrentOwner(owner, source)) {
                return;
            }
            if (candidate == null) {
                Utils.showSnackbarShort(str("morphe_queue_manager_fetch_failed_add"));
                return;
            }
            if (publish(controller, candidate, true)) {
                convertedPlaylist = new ConvertedPlaylist(conversion.videoId(), conversion.playlistId(),
                        new WeakReference<>(playback));
                // Clear must hide the converted queue instead of reviving the account playlist.
                originalModel = null;
                refreshPlayerControls(controller.patch_getNavigator());
                QueueFullscreenActions.refresh();
                after.run();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "completePlaylistConversion failure", ex);
            Utils.showSnackbarShort(str("morphe_native_playlist_queue_unavailable"));
        }
    }

    private static void addPlaylist(String playlistId, boolean playLast) {
        try {
            if (!canQueuePlaylist() || publishing || pendingSelection != null || dragSession != null) {
                Utils.showSnackbarShort(str("morphe_native_playlist_queue_not_ready"));
                return;
            }
            if (playlistAddition != null || playlistOperation != null || pendingMixAddition != null) {
                Utils.showSnackbarShort(str("morphe_loading"));
                return;
            }
            final boolean mix = playlistId.startsWith(MIX_PLAYLIST_ID_PREFIX);
            PlaylistPages.Source owner = PlaylistPages.current();
            PlaylistPage.Account account = owner == null ? null : owner.patch_getPlaylistAccount();
            PlaylistQueue snapshot = queue;
            if (snapshot == null || (!mix || playLast && snapshot.source() != null) && account == null) {
                Utils.showSnackbarShort(str("morphe_native_playlist_queue_not_ready"));
                return;
            }
            if (playLast) {
                PlaylistNavigation navigation = playlistNavigation;
                cancelPlaylistRequest();
                playlistNavigation = navigation;
            }
            var addition = new PlaylistAddition(playLast, new WeakReference<>(nativePlaybackRef.get()), snapshot.source());
            playlistAddition = addition;
            var source = mix ? (playLast ? snapshot.source() : null) : new PlaylistQueue.Source(playlistId, account);
            Map<String, String> headers = mix ? Map.copyOf(AuthUtils.getRequestHeader()) : null;
            FlyoutUtils.dismissFlyout();
            updatePlaylistLoading();
            playlistAdditionRequest = Utils.submitOnBackgroundThread(() -> {
                List<PlaylistPages.Result> currentPages = null;
                PlaylistQueue incoming = null;
                try {
                    // Last transfers the single paging cursor only after resolving the old source.
                    currentPages = playLast ? remainingPlaylistPages(owner, snapshot) : List.of();
                    if (Thread.currentThread().isInterrupted()) {
                        throw new InterruptedException();
                    }
                    if (mix) {
                        var videos = MixPlaylistRequest.fetch(playlistId, "", headers);
                        if (videos != null) {
                            incoming = PlaylistQueue.fromMetadata(videos);
                        }
                    } else {
                        PlaylistQueue candidate = PlaylistQueue.fromPage(PlaylistPages.first(owner, source), source);
                        if (!playLast) {
                            for (var page : remainingPlaylistPages(owner, candidate)) {
                                candidate = candidate.appendPage(page.page(), page.end());
                            }
                        }
                        incoming = candidate;
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                } catch (Exception ex) {
                    Logger.printException(() -> "Could not load playlist for the active queue", ex);
                }
                PlaylistQueue result = Thread.currentThread().isInterrupted() ? null : incoming;
                List<PlaylistPages.Result> pages = currentPages;
                Utils.runOnMainThread(() -> completePlaylistAddition(addition, owner, source, headers, pages, result));
                return null;
            });
        } catch (Exception ex) {
            cancelPlaylistAddition();
            Logger.printException(() -> "addPlaylist failure", ex);
            Utils.showSnackbarShort(str("morphe_queue_manager_fetch_failed_add"));
        }
    }

    /** Collect pages off main, then replay onto the live edited queue in one native transaction. */
    private static List<PlaylistPages.Result> remainingPlaylistPages(@Nullable PlaylistPages.Source owner,
                                                                     PlaylistQueue snapshot) throws Exception {
        var pages = new ArrayList<PlaylistPages.Result>();
        while (snapshot.source() != null) {
            if (Thread.currentThread().isInterrupted()) {
                throw new InterruptedException();
            }
            if (owner == null) {
                throw new IllegalStateException("Playlist page source is unavailable");
            }
            var page = PlaylistPages.next(owner, snapshot.source());
            snapshot = snapshot.appendPage(page.page(), page.end());
            pages.add(page);
        }
        return pages;
    }

    private static void completePlaylistAddition(PlaylistAddition addition, @Nullable PlaylistPages.Source owner,
                                                 @Nullable PlaylistQueue.Source source, @Nullable Map<String, String> headers,
                                                 @Nullable List<PlaylistPages.Result> pages, @Nullable PlaylistQueue incoming) {
        if (playlistAddition != addition) {
            return;
        }
        boolean committed = false;
        boolean validTarget = false;
        try {
            PlaylistController controller = readyController();
            PlaylistQueue currentQueue = queue;
            if (currentQueue == null || controller == null || !isQueuePlayback(controller, addition.playback().get())
                    || dragSession != null || pendingSelection != null
                    || headers != null && !headers.equals(AuthUtils.getRequestHeader())
                    || source != null && !isCurrentOwner(owner, source)) {
                return;
            }
            if (addition.playLast()) {
                PlaylistQueue.Source expected = addition.source();
                PlaylistQueue.Source current = currentQueue.source();
                if (expected == null ? current != null : current == null || current.origin() != expected.origin()
                        || !Objects.equals(expected.anchor(), current.anchor())) {
                    return;
                }
            }
            validTarget = true;
            if (incoming == null || pages == null) {
                Utils.showSnackbarShort(str("morphe_queue_manager_fetch_failed_add"));
                return;
            }
            syncNativeSelection(controller.patch_getVideoId());
            PlaylistQueue candidate = queue;
            if (candidate == null) {
                return;
            }
            for (var page : pages) {
                candidate = candidate.appendPage(page.page(), page.end());
            }
            candidate = candidate.addPlaylist(incoming, addition.playLast());
            if (publish(controller, candidate, true)) {
                committed = true;
                // A waiting native request still belongs to this playing occurrence.
                // Only this successful Last handoff may change its expected source.
                PlaylistNavigation navigation = playlistNavigation;
                PlaylistQueue.Source expectedSource = addition.source();
                PlaylistQueue.Source candidateSource = candidate.source();
                if (addition.playLast() && expectedSource != null && candidateSource != null
                        && navigation != null && navigation.origin() == expectedSource.origin()) {
                    playlistNavigation = new PlaylistNavigation(navigation.navigator(), navigation.request(),
                            navigation.playing(), candidateSource.origin(), navigation.playback());
                }
                Utils.showSnackbarShort(str("morphe_queue_added"));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "completePlaylistAddition failure", ex);
            Utils.showSnackbarShort(str("morphe_queue_manager_fetch_failed_add"));
        } finally {
            playlistAddition = null;
            playlistAdditionRequest = null;
            updatePlaylistLoading();
            if (committed || validTarget && addition.playLast()) {
                // A failed import must also release navigation waiting on the old source.
                continuePlaylistNavigation();
            } else if (addition.playLast()) {
                playlistNavigation = null;
            }
        }
    }

    private static void cancelPlaylistAddition() {
        playlistAddition = null;
        Future<?> request = playlistAdditionRequest;
        playlistAdditionRequest = null;
        if (request != null && !request.isDone()) {
            request.cancel(true);
        }
        updatePlaylistLoading();
    }

    private static void startPlaylistQueue(String playlistId) {
        try {
            if (!canStartQueue()) {
                Utils.showSnackbarShort(str("morphe_native_playlist_queue_not_ready"));
                return;
            }
            boolean mix = playlistId.startsWith(MIX_PLAYLIST_ID_PREFIX);
            PlaylistPages.Source owner = PlaylistPages.current();
            PlaylistPage.Account account = owner == null ? null : owner.patch_getPlaylistAccount();
            if (!mix && account == null) {
                Utils.showSnackbarShort(str("morphe_native_playlist_queue_not_ready"));
                return;
            }
            cancelPlaylistRequest();
            Object token = new Object();
            playlistRequestToken = token;
            var source = account == null ? null : new PlaylistQueue.Source(playlistId, account);
            Map<String, String> headers = mix ? Map.copyOf(AuthUtils.getRequestHeader()) : null;
            String previousVideoId = VideoInformation.getVideoId();
            FlyoutUtils.dismissFlyout();
            playlistRequest = Utils.submitOnBackgroundThread(() -> {
                PlaylistQueue candidate = null;
                try {
                    if (mix) {
                        // Match the existing Watch/Add Mix dialog's finite-batch request.
                        var videos = MixPlaylistRequest.fetch(playlistId, "", headers);
                        if (videos != null) {
                            candidate = PlaylistQueue.fromMetadata(videos);
                        }
                    } else {
                        candidate = PlaylistQueue.fromPage(PlaylistPages.first(owner, source), source);
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                } catch (Exception ex) {
                    Logger.printException(() -> "Could not load playlist for native queue", ex);
                }
                PlaylistQueue result = candidate;
                Utils.runOnMainThread(() -> completePlaylistStart(token, owner, source, headers, result, previousVideoId));
                return null;
            });
        } catch (Exception ex) {
            cancelPlaylistRequest();
            Logger.printException(() -> "startPlaylistQueue failure", ex);
            Utils.showSnackbarShort(str("morphe_native_playlist_queue_unavailable"));
        }
    }

    private static void completePlaylistStart(Object token, @Nullable PlaylistPages.Source owner,
                                              @Nullable PlaylistQueue.Source source, @Nullable Map<String, String> headers,
                                              @Nullable PlaylistQueue candidate, String previousVideoId) {
        if (playlistRequestToken != token) {
            return;
        }
        playlistRequestToken = null;
        playlistRequest = null;
        try {
            if (!canStartQueue() || (headers != null ? !headers.equals(AuthUtils.getRequestHeader())
                    : source == null || !isCurrentOwner(owner, source))) {
                return;
            }
            if (candidate == null) {
                Utils.showSnackbarShort(str("morphe_queue_manager_fetch_failed_add"));
                return;
            }
            startQueue(new QueueStart(candidate, previousVideoId));
        } catch (Exception ex) {
            Logger.printException(() -> "completePlaylistStart failure", ex);
            Utils.showSnackbarShort(str("morphe_native_playlist_queue_unavailable"));
        }
    }

    /**
     * Injection point.
     * <p>
     * Runs inside YouTube's native near-end scroll branch, with its exact list owner.
     */
    public static void onNativePlaylistScroll(Object list) {
        PlaylistQueue currentQueue = queue;
        if (!AddToQueuePatch.isNativeQueueEnabled() || !Settings.NATIVE_QUEUE_FETCH_ON_SCROLL.get() || !Utils.isCurrentlyOnMainThread()
                || currentQueue == null || currentQueue.source() == null || playlistRequestToken != null || dragSession != null || publishing) {
            return;
        }
        try {
            PlaylistController controller = readyController();
            if (!(controller instanceof PagingOwner paging) || paging.patch_getPlaylistList() != list
                    || !isQueuePlayback(controller, nativePlaybackRef.get())) {
                return;
            }
            loadNextPlaylistPage();
        } catch (Exception ex) {
            Logger.printException(() -> "onNativePlaylistScroll failure", ex);
        }
    }

    private static void loadNextPlaylistPage() {
        if (playlistRequestToken != null || playlistAddition != null && playlistAddition.playLast()) {
            return;
        }
        PlaylistPages.Source owner = PlaylistPages.current();
        PlaylistQueue currentQueue = queue;
        PlaylistQueue.Source source = currentQueue == null ? null : currentQueue.source();
        if (owner == null || source == null) {
            // Same outcome as a failed request: never leave a deferred navigation waiting.
            playlistNavigation = null;
            Utils.showSnackbarShort(str("morphe_queue_manager_fetch_failed_add"));
            return;
        }
        Object token = new Object();
        playlistRequestToken = token;
        playlistRequest = Utils.submitOnBackgroundThread(() -> {
            PlaylistPages.Result page = null;
            try {
                page = PlaylistPages.next(owner, source);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } catch (Exception ex) {
                Logger.printException(() -> "Could not load next native queue page", ex);
            }
            PlaylistPages.Result result = page;
            Utils.runOnMainThread(() -> completePlaylistPage(token, owner, source, result));
            return null;
        });
    }

    /** Native playback windows overlap; request around the playing source row, not the local queue index. */
    private static void loadPlaylistWindow() {
        PlaylistQueue currentQueue = queue;
        if (!AddToQueuePatch.isNativeQueueEnabled() || Settings.NATIVE_QUEUE_FETCH_ON_SCROLL.get()
                || currentQueue == null || currentQueue.source() == null || currentQueue.currentEntry() == playlistWindowEntry
                || playlistRequestToken != null || playlistAddition != null && playlistAddition.playLast()
                || publishing || dragSession != null || pendingSelection != null || isQueueSuspended()) {
            return;
        }
        try {
            PlaylistPage.Anchor anchor = currentQueue.playbackAnchor();
            PlaylistPages.Source owner = PlaylistPages.current();
            PlaylistController controller = readyController();
            PlaylistQueue.Source source = currentQueue.source();
            if (anchor == null || owner == null || controller == null
                    || !isQueuePlayback(controller, nativePlaybackRef.get())
                    || !currentQueue.currentEntry().videoId().equals(VideoInformation.getVideoId())) {
                return;
            }
            var token = new PlaylistWindow(currentQueue.currentEntry());
            playlistWindowEntry = token.playing();
            playlistRequestToken = token;
            playlistRequest = Utils.submitOnBackgroundThread(() -> {
                PlaylistPages.Result page = null;
                try {
                    page = PlaylistPages.window(owner, source, anchor);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                } catch (Exception ex) {
                    Logger.printException(() -> "Could not refresh native queue playlist window", ex);
                }
                PlaylistPages.Result result = page;
                Utils.runOnMainThread(() -> completePlaylistPage(token, owner, source, result));
                return null;
            });
        } catch (Exception ex) {
            Logger.printException(() -> "loadPlaylistWindow failure", ex);
        }
    }

    /**
     * @return If the page source is still the current one, with the account the queue was loaded with.
     */
    private static boolean isCurrentOwner(@Nullable PlaylistPages.Source owner, PlaylistQueue.Source source) {
        return owner != null && owner == PlaylistPages.current()
                && Objects.equals(source.account(), owner.patch_getPlaylistAccount());
    }

    /**
     * @return If the queue is still the one the pages were loaded for, and can be changed now.
     */
    private static boolean canAppendPages(PlaylistPages.Source owner, PlaylistQueue.Source source) {
        PlaylistQueue currentQueue = queue;
        PlaylistQueue.Source currentSource = currentQueue == null ? null : currentQueue.source();
        return AddToQueuePatch.isNativeQueueEnabled()
                && currentSource != null
                && currentSource.origin() == source.origin()
                && Objects.equals(source.anchor(), currentSource.anchor())
                && isCurrentOwner(owner, source)
                && dragSession == null && pendingSelection == null;
    }

    private static void completePlaylistPage(Object token, PlaylistPages.Source owner, PlaylistQueue.Source source,
                                             @Nullable PlaylistPages.Result result) {
        if (playlistRequestToken != token) {
            return;
        }
        playlistRequestToken = null;
        playlistRequest = null;
        final boolean playbackWindow = token instanceof PlaylistWindow;
        try {
            if (!canAppendPages(owner, source)) {
                playlistNavigation = null;
                return;
            }
            PlaylistController controller = readyController();
            if (controller == null || !isQueuePlayback(controller, nativePlaybackRef.get())) {
                playlistNavigation = null;
                return;
            }
            syncNativeSelection(controller.patch_getVideoId());
            PlaylistQueue currentQueue = queue;
            if (currentQueue == null) {
                playlistNavigation = null;
                return;
            }
            if (playbackWindow && (Settings.NATIVE_QUEUE_FETCH_ON_SCROLL.get()
                    || ((PlaylistWindow) token).playing() != currentQueue.currentEntry())) {
                return;
            }
            if (result == null) {
                playlistNavigation = null;
                if (!playbackWindow) {
                    Utils.showSnackbarShort(str("morphe_queue_manager_fetch_failed_add"));
                }
                return;
            }
            if (playbackWindow && !result.end()) {
                PlaylistPage.Anchor sourceAnchor = source.anchor();
                int boundary = sourceAnchor == null ? -1 : result.page().find(sourceAnchor);
                if (boundary < 0 || boundary + 1 == result.page().rows().size()) {
                    return;
                }
            }
            if (publish(controller, currentQueue.appendPage(result.page(), result.end()), !playbackWindow)) {
                continuePlaylistNavigation();
            } else {
                playlistNavigation = null;
            }
        } catch (Exception ex) {
            playlistNavigation = null;
            Logger.printException(() -> "completePlaylistPage failure", ex);
            if (!playbackWindow) {
                Utils.showSnackbarShort(str("morphe_queue_manager_fetch_failed_add"));
            }
        } finally {
            // Playback may have advanced again while this request was in flight.
            loadPlaylistWindow();
        }
    }

    private static void cancelPlaylistRequest() {
        playlistNavigation = null;
        playlistOperation = null;
        playlistRequestToken = null;
        playlistWindowEntry = null;
        Future<?> request = playlistRequest;
        playlistRequest = null;
        if (request != null && !request.isDone()) {
            request.cancel(true);
        }
        updatePlaylistLoading();
    }

    private static void updatePlaylistLoading() {
        LoadingView before = playlistLoadingView.get();
        final boolean loading = playlistOperation != null || playlistAddition != null && playlistAddition.playLast();
        if (!loading && before == null) {
            return;
        }
        PlaylistController controller = controllerRef.get();
        LoadingView view = queue != null && controller instanceof PagingOwner paging
                && controller.patch_getModel() == publishedModel ? paging.patch_getPlaylistLoadingView() : null;
        if (loading && view != null) {
            playlistLoadingView = new WeakReference<>(view);
            view.patch_setPlaylistLoading(true);
        } else {
            playlistLoadingView.clear();
            // A reused account-playlist frame belongs to its new native owner.
            if (before != null && before == view) {
                before.patch_setPlaylistLoading(false);
            }
        }
    }

    private static void finishPlaylist(PlaylistOperation operation) {
        PlaylistQueue snapshot = queue;
        PlaylistQueue.Source source = snapshot == null ? null : snapshot.source();
        if (playlistOperation != null || playlistAddition != null || source == null) {
            return;
        }
        PlaylistPages.Source owner = PlaylistPages.current();
        if (owner == null) {
            Utils.showSnackbarShort(str("morphe_queue_manager_fetch_failed_add"));
            return;
        }
        PlaylistNavigation navigation = playlistNavigation;
        cancelPlaylistRequest();
        playlistNavigation = navigation;
        Object token = new Object();
        playlistRequestToken = token;
        playlistOperation = operation;
        updatePlaylistLoading();
        playlistRequest = Utils.submitOnBackgroundThread(() -> {
            List<PlaylistPages.Result> loaded = null;
            try {
                var pages = remainingPlaylistPages(owner, snapshot);
                if (!Thread.currentThread().isInterrupted()) {
                    loaded = pages;
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } catch (Exception ex) {
                Logger.printException(() -> "Could not finish native queue playlist", ex);
            }
            List<PlaylistPages.Result> pages = loaded;
            Utils.runOnMainThread(() -> completePlaylistOperation(token, owner, source, operation, pages));
            return null;
        });
    }

    private static void completePlaylistOperation(Object token, PlaylistPages.Source owner, PlaylistQueue.Source source,
                                                  PlaylistOperation operation, @Nullable List<PlaylistPages.Result> pages) {
        if (playlistRequestToken != token) {
            return;
        }
        playlistRequestToken = null;
        playlistRequest = null;
        boolean committed = false;
        try {
            if (!canAppendPages(owner, source)) {
                return;
            }
            PlaylistController controller = readyController();
            if (controller == null || !isQueuePlayback(controller, nativePlaybackRef.get())) {
                return;
            }
            if (pages == null) {
                Utils.showSnackbarShort(str("morphe_queue_manager_fetch_failed_add"));
                return;
            }
            syncNativeSelection(controller.patch_getVideoId());
            PlaylistQueue candidate = queue;
            if (candidate == null) {
                return;
            }
            for (var page : pages) {
                candidate = candidate.appendPage(page.page(), page.end());
            }
            if (operation == PlaylistOperation.SHUFFLE) {
                candidate = candidate.shuffle();
            }
            if (publish(controller, candidate, true)) {
                committed = true;
                continuePlaylistNavigation();
                if (operation == PlaylistOperation.SAVE) {
                    var videoIds = new ArrayList<String>();
                    for (var entry : candidate.entries()) {
                        videoIds.add(entry.videoId());
                    }
                    controller.patch_showQueueFeedback(QueueSaveActions.openPicker(videoIds).toByteArray());
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "completePlaylistOperation failure", ex);
            Utils.showSnackbarShort(str("morphe_queue_manager_fetch_failed_add"));
        } finally {
            if (!committed) {
                playlistNavigation = null;
            }
            playlistOperation = null;
            updatePlaylistLoading();
        }
    }

    /**
     * Injection point.
     * <p>
     * Leave background playback navigation intact; cancel idle/UI-only work.
     */
    public static void onUserLeaveHint() {
        if (playlistRequestToken == null && playlistAddition == null && playlistLoadingView.get() == null) {
            return;
        }
        try {
            if (playlistNavigation == null) {
                cancelPlaylistAddition();
                cancelPlaylistRequest();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onUserLeaveHint failure", ex);
        }
    }

    private static boolean isPlaylistBoundary(PlaylistQueue snapshot, int index, @Nullable Enum<?> intent, int repeat) {
        var source = snapshot.source();
        if (source == null || intent == null || index < 0 || index >= snapshot.entries().size()
                || "AUTOPLAY".equals(intent.name()) && repeat == PlaylistQueue.REPEAT_ONE) {
            return false;
        }
        return switch (intent.name()) {
            case "NEXT", "AUTOPLAY", "AUTONAV" -> index + 1 == source.boundary();
            case "PREVIOUS" -> index == source.boundary();
            default -> false;
        };
    }

    /**
     * Injection point.
     * <p>
     * Unloaded source rows have no descriptor yet; never skip them or wrap early.
     */
    public static boolean isUnloadedPlaylistBoundary(Object sequence, @Nullable Enum<?> intent) {
        PlaylistQueue snapshot = queue;
        if (!AddToQueuePatch.isNativeQueueEnabled() || snapshot == null || snapshot.source() == null) {
            return false;
        }
        try {
            NativePlayback playback = nativePlaybackRef.get();
            return playback != null && playback.patch_isLocalQueue() && sequence == playback.patch_getQueueSequence()
                    && isPlaylistBoundary(snapshot, playback.patch_getSelectedIndex(), intent, playback.patch_getRepeatMode());
        } catch (Exception ex) {
            Logger.printException(() -> "isUnloadedPlaylistBoundary failure", ex);
            return false;
        }
    }

    /**
     * Injection point.
     * <p>
     * Preserve the exact native intent, including autoplay policy, while loading its next source rows.
     */
    public static boolean deferPlaylistNavigation(PlaylistNavigator navigator, Object request) {
        PlaylistQueue snapshot = queue;
        PlaylistQueue.Source snapshotSource = snapshot == null ? null : snapshot.source();
        if (!AddToQueuePatch.isNativeQueueEnabled() || snapshotSource == null) {
            return false;
        }
        try {
            if (!ownsNativePlayback(navigator)) {
                return false;
            }
            NativePlayback playback = navigator.patch_getQueuePlayback();
            if (!isPlaylistBoundary(snapshot, playback.patch_getSelectedIndex(),
                    navigator.patch_getPlaylistIntent(request), playback.patch_getRepeatMode())) {
                return false;
            }
            var pending = new PlaylistNavigation(new WeakReference<>(navigator), request,
                    snapshot.entries().get(playback.patch_getSelectedIndex()), snapshotSource.origin(),
                    new WeakReference<>(playback));
            Utils.runOnMainThread(() -> {
                try {
                    PlaylistQueue mainQueue = queue;
                    if (mainQueue == null) {
                        return;
                    }
                    PlaylistQueue.Source mainSource = mainQueue.source();
                    if (mainSource != null && mainSource.origin() != pending.origin()
                            || nativePlaybackRef.get() != playback || !playback.patch_isLocalQueue()) {
                        return;
                    }
                    syncNativeSelection(navigator.patch_getVideoId());
                    mainQueue = queue;
                    if (mainQueue == null) {
                        return;
                    }
                    // Boundary navigation takes priority over a speculative playback window.
                    if (playlistRequestToken instanceof PlaylistWindow) {
                        cancelPlaylistRequest();
                        playlistWindowEntry = pending.playing();
                    }
                    playlistNavigation = pending;
                    if (!isPlaylistBoundary(mainQueue, playback.patch_getSelectedIndex(), navigator.patch_getPlaylistIntent(request),
                            playback.patch_getRepeatMode())) {
                        continuePlaylistNavigation();
                    } else if (playlistRequestToken == null) {
                        loadNextPlaylistPage();
                    }
                } catch (Exception ex) {
                    playlistNavigation = null;
                    Logger.printException(() -> "Deferred playlist navigation failure", ex);
                }
            });
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "deferPlaylistNavigation failure", ex);
            return false;
        }
    }

    private static void continuePlaylistNavigation() {
        PlaylistNavigation pending = playlistNavigation;
        if (pending == null) {
            return;
        }
        playlistNavigation = null;
        PlaylistNavigator navigator = pending.navigator().get();
        NativePlayback playback = pending.playback().get();
        PlaylistQueue currentQueue = queue;
        if (currentQueue == null || navigator == null || playback == null || !ownsNativePlayback(navigator)
                || playback != nativePlaybackRef.get() || currentQueue.currentEntry() != pending.playing()) {
            return;
        }
        PlaylistQueue.Source currentSource = currentQueue.source();
        if (currentSource != null && currentSource.origin() != pending.origin()) {
            return;
        }
        if (isPlaylistBoundary(currentQueue, playback.patch_getSelectedIndex(), navigator.patch_getPlaylistIntent(pending.request()),
                playback.patch_getRepeatMode())) {
            // Previous from an appended outside video needs the original source's actual tail.
            playlistNavigation = pending;
            loadNextPlaylistPage();
            return;
        }
        navigator.patch_resumePlaylistNavigation(pending.request());
    }

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * @return If the playback queue plays this queue, which keeps the playlist ID of a converted playlist.
     */
    public static boolean isQueuePlaying() {
        if (!AddToQueuePatch.isNativeQueueEnabled() || queue == null) {
            return false;
        }
        NativePlayback playback = nativePlaybackRef.get();
        return playback != null && playback.patch_isLocalQueue();
    }

    /**
     * Injection point.
     * <p>
     * Read-only response hook; captures commands even when the action bar is hidden.
     */
    public static void onWatchNextResponse(MessageLite response) {
        if (response == null) {
            return;
        }
        synchronized (readWatchNextResponses) {
            for (WeakReference<?> reference : readWatchNextResponses) {
                if (reference != null && reference.get() == response) {
                    return;
                }
            }
            readWatchNextResponses[readWatchNextResponseIndex] = new WeakReference<>(response);
            readWatchNextResponseIndex = (readWatchNextResponseIndex + 1) % readWatchNextResponses.length;
        }

        byte[] bytes;
        try {
            bytes = response.toByteArray();
        } catch (RuntimeException ex) {
            // A response read before, which is no longer in the array of read responses.
            Logger.printDebug(() -> "Watch next response was changed in place and cannot be serialized", ex);
            return;
        }

        try {
            var results = SingleColumnWatchNextResults.parseFrom(bytes);
            for (var section : results.getPrimaryResults().getSecondaryResults().getSecondaryContentsList()) {
                if (!section.hasSlimVideoMetadataSectionRenderer()) {
                    continue;
                }
                var metadata = section.getSlimVideoMetadataSectionRenderer();
                for (var content : metadata.getTertiaryContentsList()) {
                    QueueRatingActions actions = QueueRatingActions.fromElement(
                            content.getElementRenderer().getNewElement());
                    if (actions == null || (!metadata.getVideoId().isEmpty()
                            && !metadata.getVideoId().equals(actions.videoId()))) {
                        continue;
                    }

                    ratingActions.put(actions.videoId(), actions);

                    // Finish the native response parse before updating any panel.
                    Utils.runOnMainThread(() -> {
                        if (actions.videoId().equals(VideoInformation.getVideoId())) {
                            refreshOwnedPanel(actions.videoId());
                        }
                    });
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onWatchNextResponse failure", ex);
        }
    }

    /**
     * Injection point.
     * <p>
     * Read-only shared element hook; preserves bytes and every other patch's changes.
     */
    public static byte[] onElementLoaded(byte[] bytes) {
        // Cards are parsed on the main thread while the feed scrolls, so skip them
        // when the native queue is off. Missing metadata is fetched when queued.
        if (bytes == null || !AddToQueuePatch.isNativeQueueEnabled() || !CARD_COMPONENTS.matches(bytes)) {
            return bytes;
        }
        byte[] element = bytes.clone();
        Utils.runOnBackgroundThread(() -> {
            try {
                VideoMetadata metadata = VideoMetadata.fromElement(element);
                if (metadata != null) {
                    metadataCache.compute(metadata.videoId(), (videoId, previous) ->
                            previous == null ? metadata : previous.withCapture(metadata));
                }
            } catch (Exception ex) {
                Logger.printException(() -> "onElementLoaded failure", ex);
            }
        });

        return bytes;
    }

    private static void rememberChannel(String videoId, String title, String channelName) {
        metadataCache.compute(videoId, (id, metadata) -> {
            if (metadata == null) {
                return new VideoMetadata(id, title, channelName, "", "", false);
            }
            if (metadata.title().equals(id) && !title.equals(id)) {
                metadata = new VideoMetadata(id, title, metadata.channelName(), metadata.videoInfo(), metadata.duration(),
                        metadata.fullByline(), metadata.panelMetadata(), metadata.lightColorPalette(), metadata.darkColorPalette());
            }

            return metadata.withChannelName(channelName);
        });
    }

    /**
     * Injection point.
     * <p>
     * After a native model acceptance or completed video transition.
     */
    public static void onControllerUpdated(PlaylistController controller) {
        onControllerUpdated(controller, false);
    }

    /**
     * Injection point.
     * <p>
     * A completed native descriptor transition can leave the playlist model null.
     */
    public static void onPlaybackTransition(PlaylistController controller) {
        onControllerUpdated(controller, true);
    }

    private static void onControllerUpdated(PlaylistController controller, boolean playbackTransition) {
        Utils.runOnMainThreadNowOrLater(() -> {
            try {
                PendingReload reload = pendingReload;
                if (playbackTransition && reload != null && reload.opening && !hasPlaylist(controller)
                        && reload.before.currentEntry().videoId().equals(controller.patch_getVideoId())) {
                    reload.controller = new WeakReference<>(controller);
                }

                updateController(controller);
                loadPlaylistWindow();
            } catch (Exception ex) {
                Logger.printException(() -> "onControllerUpdated failure", ex);
            }
        });
    }

    private static void updateController(PlaylistController controller) {
        if (!observingPlayer) {
            Setting.preferences.preferences.registerOnSharedPreferenceChangeListener(QUEUE_SETTING_LISTENER);
            observingPlayer = true;
            PlayerType.getOnChange().addObserver(type -> onPlaybackContextChanged());
            ShortsPlayerState.getOnChange().addObserver(open -> onPlaybackContextChanged());
        }

        // A queued callback may arrive after our synchronous update has returned. Never
        // treat our own accepted model as a new native baseline or publish it again.
        if (publishing) {
            return;
        }
        if (!AddToQueuePatch.isNativeQueueEnabled()) {
            releaseNativeQueue();
            if (queue == null) {
                controllerRef = new WeakReference<>(controller);
            }
            return;
        }

        syncNativeSelection(VideoInformation.getVideoId());

        // A regular return response can arrive before the shared video ID changes.
        // Only native controller callbacks update this candidate; lifecycle rechecks
        // must not overwrite it with the old owner while waiting for that ID.
        if (queue != null && isQueueSuspended() && !controller.patch_getVideoId().isEmpty()) {
            shortsControllerRef = new WeakReference<>(controller);
        }

        if (updateShortsSession(controller)) {
            return;
        }

        // The service can advance while a retained watch screen still describes the
        // previous video. Only the active-ID hooks can commit background selection.
        if (queue != null && !controller.patch_getVideoId().equals(VideoInformation.getVideoId())) {
            return;
        }
        if (waitingForNativeSelection(VideoInformation.getVideoId())) {
            return;
        }
        if (publishedModel != null && controllerRef.get() == controller
                && controller.patch_getModel() == publishedModel
                && controller.patch_getVideoId().equals(queue.currentEntry().videoId())) {
            if (selectionNeedsPublishing && readyController() == controller) {
                publish(controller, queue, false);
            }

            refreshRepeatHeaders();
            return;
        }

        PlaylistController previous = controllerRef.get();
        if (queue != null && previous != controller) {
            if (previous != null && previous.patch_isAttached()
                    && previous.patch_getVideoId().equals(VideoInformation.getVideoId())
                    && (!hasPlaylist(controller) || (!controller.patch_isAttached()
                    && !hasForeignPlaybackPlaylist()))) {
                return;
            }

            // Recreating a watch screen must not discard an owned background
            // session. Its new controller still needs a fresh native baseline.
            if (hasPlaylist(controller) || (!serviceOwnsQueue()
                    && controller.patch_getVideoId().equals(queue.currentEntry().videoId()))) {
                releasePanel();
            } else {
                if (controller.patch_getModel() != publishedModel) {
                    originalModel = controller.patch_getModel();
                }
                publishedModel = null;
            }
        }

        controllerRef = new WeakReference<>(controller);
        if (queue == null) {
            // The native acceptance hook runs immediately after the model store,
            // before its subscriptions and rendering finish. Never reenter it.
            if (pendingQueueStart != null) {
                Utils.runOnMainThread(NativePlaylistQueuePatch::tryStartQueue);
            }
            if (pendingReload != null) {
                Utils.runOnMainThread(NativePlaylistQueuePatch::showPendingReloadFeedback);
            }
            return;
        }

        // A row click authorizes only that exact entry. Wait for the authoritative
        // video-ID hook before committing selection; prefetched responses cannot do it.
        if (!hasPlaylist(controller) && pendingSelection != null
                && controller.patch_getVideoId().equals(pendingSelection.entry().videoId())) {
            return;
        }

        if (hasPlaylist(controller)) {
            Object navigator = controller.patch_getNavigator();
            cancelPlaylistAddition();
            cancelPlaylistRequest();
            queue = null;
            pendingUndo = null;
            shortsSession.reset();
            shortsControllerRef.clear();
            dragSession = null;
            pendingSelection = null;
            originalModel = null;
            publishedModel = null;
            selectionNeedsPublishing = false;
            refreshPlayerControls(navigator);
            QueueFullscreenActions.refresh();
            return;
        }

        dragSession = null;
        String videoId = controller.patch_getVideoId();
        if (!videoId.equals(queue.currentEntry().videoId())) {
            // The active-ID hook and accepted controller must agree. Prefetched
            // responses and Shorts cannot insert entries; account playlists win above.
            PlayerType type = PlayerType.getCurrent();
            if (!VideoInformation.isVideoId(videoId) || type.isNoneOrHidden()
                    || type == PlayerType.INLINE_MINIMAL || hasForeignPlaybackPlaylist()) {
                return;
            }

            pendingSelection = null;
            if (controller.patch_getModel() != publishedModel) {
                originalModel = controller.patch_getModel();
            }

            // Keep the old snapshot until publish attaches the changed rows to the
            // native backend; preassigning queue would conceal the item-list change.
            if (publish(controller, queue.playNextAndSelect(videoId), false)) {
                Utils.showSnackbarShort(str("morphe_queue_added"));
                completeMetadata();
            }

            return;
        }

        originalModel = controller.patch_getModel();
        publish(controller, queue, false);
    }

    private static void onPlaybackContextChanged() {
        Utils.runOnMainThreadNowOrLater(() -> {
            try {
                updatePlaybackContext();
                loadPlaylistWindow();
            } catch (Exception ex) {
                Logger.printException(() -> "onPlaybackContextChanged failure", ex);
            }
        });
    }

    private static void updatePlaybackContext() {
        if (!AddToQueuePatch.isNativeQueueEnabled()) {
            releaseNativeQueue();
            return;
        }

        PlayerType currentType = PlayerType.getCurrent();
        if (ShortsPlayerState.isOpen() || currentType == PlayerType.HIDDEN) {
            pendingReload = null;
        }
        if (pendingUndo != null && pendingUndo.closedPlayback() != null) {
            // Until native close completes, queued notifications can still describe
            // the old mini player or its dismissal animation. Once feedback is shown,
            // an active player means another session and must invalidate this Undo.
            boolean closing = pendingUndo.closedPlayback().feedbackOwner != null
                    && (currentType == PlayerType.WATCH_WHILE_MINIMIZED
                    || currentType == PlayerType.WATCH_WHILE_SLIDING_MINIMIZED_DISMISSED
                    || currentType == PlayerType.WATCH_WHILE_SLIDING_FULLSCREEN_DISMISSED);
            if (ShortsPlayerState.isOpen() || currentType == PlayerType.HIDDEN
                    || (!currentType.isNoneOrHidden() && currentType != PlayerType.INLINE_MINIMAL && !closing)) {
                pendingUndo = null;
            }
        } else if (ShortsPlayerState.isOpen() || currentType.isNoneOrHidden()
                || currentType == PlayerType.INLINE_MINIMAL) {
            pendingUndo = null;
        }

        if (queue != null && (ShortsPlayerState.isOpen() || PlayerType.getCurrent() == PlayerType.HIDDEN)) {
            updateShortsSession(controllerRef.get());
        }

        // The regular player can hide before Shorts attaches, and can reappear
        // before its video-ID callback. Reconcile after the native event finishes.
        Utils.runOnMainThread(() -> {
            try {
                reconcilePlaybackContext();
            } catch (Exception ex) {
                Logger.printException(() -> "reconcilePlaybackContext failure", ex);
            }
        });
    }

    private static void reconcilePlaybackContext() {
        if (queue == null) {
            showClosedQueueFeedback();
            showPendingReloadFeedback();
            tryStartQueue();
            return;
        }

        PlaylistController controller = returningController();
        boolean returningFromShorts = shortsSession.isSuspended();
        if (updateShortsSession(controller)) {
            return;
        }
        PlayerType type = PlayerType.getCurrent();

        // NONE describes the watch UI, not the playback service. Its
        // controller can be cleared while audio continues in the background.
        if ((type == PlayerType.INLINE_MINIMAL || (type == PlayerType.NONE
                && (controller == null || controller.patch_getVideoId().isEmpty())))
                && !serviceOwnsQueue()) {
            releasePanel();
        } else if (returningFromShorts && controller != null) {
            updateController(controller);
        }
    }

    /** Returns true while the retained queue must not observe or control playback. */
    private static boolean updateShortsSession(@Nullable PlaylistController controller) {
        if (queue == null) {
            return false;
        }
        PlaylistController previous = controllerRef.get();
        PlayerType type = PlayerType.getCurrent();
        boolean shortsOpen = ShortsPlayerState.isOpen() || type == PlayerType.HIDDEN;
        if (shortsOpen || shortsSession.isSuspended()) {
            controller = returningController();
        }
        QueueShortsSession.Action action = shortsSession.update(ShortsPlayerState.isOpen(),
                type == PlayerType.HIDDEN, !type.isNoneOrHidden() && type != PlayerType.INLINE_MINIMAL,
                VideoInformation.getVideoId(), controller == null ? "" : controller.patch_getVideoId(),
                controller != null && hasPlaylist(controller),
                serviceOwnsQueue());
        switch (action) {
            case SUSPEND -> {
                pendingSelection = null;
                dragSession = null;
                refreshPlayerControls(previous == null ? null : previous.patch_getNavigator());
                return true;
            }

            case WAIT -> { return true; }
            case RELEASE -> {
                releasePanel();
                return true;
            }

            case RESUME -> {
                // A recreated watch controller needs its own restoration baseline.
                // Claim it only after its regular video matches active playback.
                if (controller != null && controllerRef.get() != controller) {
                    if (controller.patch_getModel() != publishedModel) {
                        originalModel = controller.patch_getModel();
                        publishedModel = null;
                    }

                    controllerRef = new WeakReference<>(controller);
                }

                shortsControllerRef.clear();
                selectionNeedsPublishing = true;
                refreshNotificationControls();
            }

            case NONE -> { }
        }

        return false;
    }

    @Nullable
    private static PlaylistController returningController() {
        PlaylistController previous = controllerRef.get();
        PlaylistController candidate = shortsControllerRef.get();
        if (candidate == null || !candidate.patch_getVideoId().equals(VideoInformation.getVideoId())) {
            return previous;
        }

        // Retain an attached owner over another response for the same video.
        // A confirmed account playlist must instead end the temporary queue.
        if (!hasPlaylist(candidate) && previous != null && previous.patch_isAttached()
                && previous.patch_getVideoId().equals(VideoInformation.getVideoId())) {
            return previous;
        }

        return candidate;
    }

    private static boolean isQueueSuspended() {
        return shortsSession.isSuspended() || ShortsPlayerState.isOpen()
                || PlayerType.getCurrent() == PlayerType.HIDDEN;
    }

    /** Resolve live playback, without treating a retained watch model as a service owner. */
    private static boolean serviceOwnsQueue() {
        if (queue == null || hasForeignPlaybackPlaylist()) {
            return false;
        }
        NativePlayback playback = nativePlaybackRef.get();
        if (playback != null && playback.patch_isLocalQueue()) {
            return true;
        }
        String videoId = queue.currentEntry().videoId();
        if (!videoId.equals(VideoInformation.getVideoId())) {
            return false;
        }
        for (NotificationControls controls : new ArrayList<>(notificationControls)) {
            ServiceNavigator navigator = controls.patch_getQueueMediaControls().patch_getQueueNavigator();
            if (navigator != null && videoId.equals(navigator.patch_getVideoId())) {
                return true;
            }
        }

        return false;
    }

    @Nullable
    private static NativePlayback playbackFor(@Nullable PlaylistController controller) {
        if (controller != null && controller.patch_getNavigator() instanceof ServiceNavigator service) {
            NativePlayback playback = service.patch_getQueuePlayback();
            if (playback != null) {
                return playback;
            }
        }

        ServiceNavigator service = serviceWithPlayback(VideoInformation.getVideoId());
        return service == null ? null : service.patch_getQueuePlayback();
    }

    /** The notification service playing a video, if it has a playback wrapper. */
    @Nullable
    private static ServiceNavigator serviceWithPlayback(String videoId) {
        for (NotificationControls controls : new ArrayList<>(notificationControls)) {
            ServiceNavigator service = controls.patch_getQueueMediaControls().patch_getQueueNavigator();
            if (service != null && videoId.equals(service.patch_getVideoId())
                    && service.patch_getQueuePlayback() != null) {
                return service;
            }
        }

        return null;
    }

    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    private static boolean clearNativeQueue(NativePlayback playback) {
        return playback.patch_clearQueue();
    }

    /**
     * Injection point.
     * <p>
     * Rebind after native service restoration; UI visibility does not own this sequence.
     */
    public static void onNativeQueueResponse(NativePlayback playback) {
        Utils.runOnMainThread(() -> {
            try {
                attachNativeQueueResponse(playback);
            } catch (Exception ex) {
                Logger.printException(() -> "onNativeQueueResponse failure", ex);
            }
        });
    }

    private static void attachNativeQueueResponse(NativePlayback playback) {
        if (!AddToQueuePatch.isNativeQueueEnabled()) {
            releaseNativeQueue();
            return;
        }

        if (queue == null) {
            showPendingReloadFeedback();
            tryStartQueue();
            return;
        }

        if (hasForeignPlaybackPlaylist()) {
            return;
        }
        if (!queue.currentEntry().videoId().equals(VideoInformation.getVideoId())) {
            if (isQueueSuspended()) {
                return;
            }
            PlaylistController controller = readyController();
            if (controller != null && playbackFor(controller) == playback) {
                updateController(controller);
            }
            return;
        }

        if (playback.patch_isLocalQueue()) {
            return;
        }
        boolean current = playbackFor(returningController()) == playback;
        for (NotificationControls controls : new ArrayList<>(notificationControls)) {
            ServiceNavigator service = controls.patch_getQueueMediaControls().patch_getQueueNavigator();
            if (service != null && VideoInformation.getVideoId().equals(service.patch_getVideoId())
                    && service.patch_getQueuePlayback() == playback) {
                current = true;
            }
        }

        if (!current) {
            return;
        }
        if (playback.patch_attachQueue(renderer(queue), currentQueueCommand(queue))) {
            // Opening an owned row can create a new native backend with repeat off.
            // This is still the same local queue, so retain its pre-navigation mode.
            playback.patch_restoreQueueRepeat(queue.repeatMode());
            nativePlaybackRef = new WeakReference<>(playback);
        }
    }

    /**
     * Injection point.
     */
    public static void onNativeQueueSelection() {
        Utils.runOnMainThread(() -> {
            try {
                if (!AddToQueuePatch.isNativeQueueEnabled()) {
                    releaseNativeQueue();
                    return;
                }

                if (queue == null || isQueueSuspended()) {
                    return;
                }
                syncNativeSelection(VideoInformation.getVideoId());
                refreshRepeatHeaders();
                if (selectionNeedsPublishing) {
                    refreshOwnedPanel(VideoInformation.getVideoId());
                }
                loadPlaylistWindow();
            } catch (Exception ex) {
                Logger.printException(() -> "onNativeQueueSelection failure", ex);
            }
        });
    }

    private static boolean waitingForNativeSelection(String videoId) {
        NativePlayback playback = nativePlaybackRef.get();
        return queue != null && playback != null && playback.patch_isLocalQueue()
                && !queue.currentEntry().videoId().equals(videoId)
                && queue.entries().stream().anyMatch(entry -> entry.videoId().equals(videoId));
    }

    private static void syncNativeSelection(String videoId) {
        NativePlayback playback = nativePlaybackRef.get();
        PlaylistQueue currentQueue = queue;
        if (currentQueue == null || playback == null || !playback.patch_isLocalQueue()) {
            return;
        }
        int index = playback.patch_getSelectedIndex();
        if (index < 0 || index >= currentQueue.entries().size() || !currentQueue.entries().get(index).videoId().equals(videoId)) {
            return;
        }
        if (pendingSelection != null && pendingSelection.entry() == currentQueue.entries().get(index)) {
            playback.patch_restoreQueueRepeat(pendingSelection.repeatMode());
            pendingSelection = null;
        }
        if (currentQueue.selectedIndex() != index) {
            currentQueue = currentQueue.select(index);
            selectionNeedsPublishing = true;
            playback.patch_updateSnapshot(renderer(currentQueue));
        }
        // Repeat is observed natively. It does not change the rendered row model.
        // An old-video callback can run before the selected row starts. Do not
        // replace its captured mode with a transient native navigation reset.
        queue = currentQueue.withRepeatMode(pendingSelection == null
                ? playback.patch_getRepeatMode() : pendingSelection.repeatMode());
    }

    /**
     * Injection point.
     * <p>
     * Runs after YouTube's click veto but before its logging decorates the endpoint.
     */
    public static void onRowClicked(RowClick click) {
        try {
            if (dragSession != null) {
                return;
            }
            pendingSelection = null;
            PlaylistController controller = readyController();
            PlaylistQueue currentQueue = queue;
            if (currentQueue == null || controller == null || controller.patch_getModel() != publishedModel) {
                return;
            }
            int index = controller.patch_findQueueRow(click.patch_getQueueEndpoint());
            if (index < 0 || index >= currentQueue.entries().size() || index == currentQueue.selectedIndex()) {
                return;
            }
            NativePlayback playback = playbackFor(controller);
            if (playback == null || !playback.patch_isLocalQueue()) {
                return;
            }
            PlaylistQueue updatedQueue = currentQueue.withRepeatMode(playback.patch_getRepeatMode());
            queue = updatedQueue;
            RowSelection selection = new RowSelection(updatedQueue.entries().get(index), updatedQueue.repeatMode());
            pendingSelection = selection;
            Utils.runOnMainThreadDelayed(() -> {
                if (pendingSelection == selection) {
                    pendingSelection = null;
                }
            }, NAVIGATION_TIMEOUT_MILLISECONDS);

            // Do not publish here: the original listener still needs its bound endpoint.
        } catch (Exception ex) {
            Logger.printException(() -> "onRowClicked failure", ex);
        }
    }

    /**
     * Injection point.
     * <p>
     * Keep the Queue label at its native text width instead of shrinking it in the counter chain.
     */
    public static void onPlaylistTitleBound(PlaylistTitle header) {
        // Without the native queue, only a previously widened title needs restoring.
        if (!AddToQueuePatch.isNativeQueueEnabled() && originalTitleWidths.isEmpty()) {
            return;
        }
        // Native bind can run inside publish, before ownership and row markers are
        // committed. Recheck after it completes and after any newer rebind.
        Utils.runOnMainThread(() -> {
            try {
                TextView title = header.patch_getTitle();
                if (title == null) {
                    return;
                }
                ViewGroup.LayoutParams params = title.getLayoutParams();
                if (params == null) {
                    return;
                }
                PlaylistController controller = readyController();
                Object panel = header.patch_getPanel();
                boolean owned = panel != null && queue != null && publishedModel != null && controller != null
                        && controller.patch_getModel() == publishedModel
                        && panel == controller.patch_getPanel();
                if (owned) {
                    CharSequence text = title.getText();
                    if (Utils.isEmpty(text)) {
                        return;
                    }
                    // ConstraintLayout normalizes the native 0dp/wrap constraint
                    // to constrained WRAP_CONTENT, which can still shrink. Use the
                    // actual styled font metrics and padding, without a fixed dp size.
                    int width = (int) Math.ceil(Layout.getDesiredWidth(text, title.getPaint()))
                            + title.getCompoundPaddingLeft() + title.getCompoundPaddingRight();
                    if (width <= 0 || params.width == width) {
                        return;
                    }
                    originalTitleWidths.compute(title, (view, previous) ->
                            new TitleWidth(previous == null ? params.width : previous.original(), width));
                    params.width = width;
                    title.setLayoutParams(params);
                } else {
                    TitleWidth width = originalTitleWidths.remove(title);
                    if (width != null && params.width == width.applied()) {
                        params.width = width.original();
                        title.setLayoutParams(params);
                    }
                }
            } catch (Exception ex) {
                Logger.printException(() -> "onPlaylistTitleBound failure", ex);
            }
        });
    }

    /**
     * Injection point.
     */
    public static void onRepeatHeaderBound(RepeatHeader header) {
        Utils.runOnMainThreadNowOrLater(() -> {
            try {
                repeatHeaders.add(header);
                PlaylistController controller = ownedNavigator(header.patch_getNavigator());
                if (controller != null && header.patch_getPanel() == controller.patch_getPanel()) {
                    refreshRepeatHeaders();
                }
            } catch (Exception ex) {
                Logger.printException(() -> "onRepeatHeaderBound failure", ex);
            }
        });
    }

    /**
     * Injection point.
     * <p>
     * Intercept only this queue's native header; account playlist actions fall through.
     */
    public static boolean onQueueShuffle(RepeatHeader header) {
        try {
            PlaylistController controller = ownedNavigator(header.patch_getNavigator());
            if (controller == null || header.patch_getPanel() != controller.patch_getPanel()) {
                return false;
            }

            // Consume an owned click during a transition rather than enabling the hidden shuffler.
            if (publishing || pendingSelection != null || dragSession != null) {
                return true;
            }
            if (playlistAddition != null) {
                Utils.showSnackbarShort(str("morphe_loading"));
                return true;
            }
            syncNativeSelection(VideoInformation.getVideoId());
            if (queue.source() != null) {
                finishPlaylist(PlaylistOperation.SHUFFLE);
                return true;
            }
            publish(controller, queue.shuffle(), true);
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "onQueueShuffle failure", ex);
            return false;
        }
    }

    private static void refreshRepeatHeaders() {
        for (RepeatHeader header : new ArrayList<>(repeatHeaders)) {
            PlaylistController controller = ownedNavigator(header.patch_getNavigator());
            if (controller != null && header.patch_getPanel() == controller.patch_getPanel()) {
                header.patch_enableRepeat();
                NativePlayback playback = playbackFor(controller);
                if (playback != null && playback.patch_isLocalQueue()) {
                    header.patch_setRepeatMode(playback.patch_getRepeatMode());
                }
                header.patch_setShuffleAvailable(playback != null
                        && playback.patch_isLocalQueue() && queue.entries().size() > 1);
            }
        }
    }

    /**
     * Injection point.
     */
    public static void onPlayerControlsCreated(PlayerControls controls) {
        Utils.runOnMainThreadNowOrLater(() -> playerControls.add(controls));
    }

    private static void refreshPlayerControls(@Nullable Object navigator) {
        refreshNotificationControls();
        if (navigator == null) {
            return;
        }
        for (PlayerControls controls : new ArrayList<>(playerControls)) {
            if (controls.patch_getNavigator() == navigator) {
                controls.patch_refreshNavigation();
            }
        }
    }

    /** Recompute the main player and notification controls after a Local Queue change. */
    public static void refreshLocalQueueNavigation() {
        Utils.runOnMainThread(() -> {
            try {
                for (PlayerControls controls : new ArrayList<>(playerControls)) {
                    controls.patch_refreshNavigation();
                }
                refreshNotificationControls();
            } catch (Exception ex) {
                Logger.printException(() -> "refreshLocalQueueNavigation failure", ex);
            }
        });
    }

    private static void refreshNotificationControls() {
        for (NotificationControls controls : new ArrayList<>(notificationControls)) {
            controls.patch_refreshQueueNotification();
        }
    }

    /**
     * Injection point.
     */
    public static void onNotificationControlsCreated(NotificationControls controls) {
        // Finish native construction before consulting its providers or publishing
        // a refresh through the original observers.
        Utils.runOnMainThread(() -> {
            try {
                notificationControls.add(controls);
                if (queue != null) {
                    controls.patch_refreshQueueNotification();
                }
            } catch (Exception ex) {
                Logger.printException(() -> "onNotificationControlsCreated failure", ex);
            }
        });
    }

    /**
     * Injection point.
     */
    public static void onNotificationPlaybackChanged(NotificationControls controls) {
        try {
            // The state handler can reset navigation after selection was published.
            // Use the active service, independently of foreground video/panel callbacks.
            if (ownsNativePlayback(controls.patch_getQueueMediaControls().patch_getQueueNavigator())) {
                controls.patch_refreshQueueNotification();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onNotificationPlaybackChanged failure", ex);
        }
    }

    /**
     * Injection point.
     * <p>
     * Bridge contract: bit 0 = Previous, bit 1 = Next; -1 keeps native flags.
     */
    public static int notificationNavigationAvailability(NotificationControls controls) {
        try {
            if (LocalQueuePatch.isEnabled()) {
                boolean previous = LocalQueuePatch.canNavigate(false);
                boolean next = LocalQueuePatch.canNavigate(true)
                        || LocalQueuePatch.hasPendingNotificationNext();
                if (!previous && !next) return -1;
                // The Local Queue owns the direction it can navigate. The other
                // direction falls through to YouTube on press, as in the player,
                // so enable both instead of greying out a working button.
                return 3;
            }

            ServiceNavigator service = controls.patch_getQueueMediaControls().patch_getQueueNavigator();
            if (!ownsNativePlayback(service)) {
                return -1;
            }

            // Both native notification adapters let watch-screen delegates override
            // sequencer events. Query the same service that handles our skip clicks.
            return (service.patch_canNavigateQueue(false) ? 1 : 0)
                    | (service.patch_canNavigateQueue(true) ? 2 : 0);
        } catch (Exception ex) {
            Logger.printException(() -> "notificationNavigationAvailability failure", ex);
            return -1;
        }
    }

    /**
     * Injection point.
     */
    public static boolean playerControlAvailability(PlayerControls controls, boolean next, boolean original) {
        try {
            if (LocalQueuePatch.isEnabled()) {
                if (ShortsPlayerState.isOpen()
                        || PlayerType.getCurrent() == PlayerType.INLINE_MINIMAL) {
                    return original;
                }
                // Keep both controls in the player when the Local Queue has an adjacent
                // video. A direction without a queued target keeps YouTube's own
                // availability and press handling (see onPlayerControlPressed()).
                return LocalQueuePatch.canNavigate(next)
                        || next && LocalQueuePatch.hasPendingNotificationNext() || original;
            }

            if (controls.patch_getNavigator() instanceof ServiceNavigator service && ownsNativePlayback(service)) {
                return service.patch_canNavigateQueue(next);
            }

            return original;
        } catch (Exception ex) {
            Logger.printException(() -> "playerControlAvailability failure", ex);
            return original;
        }
    }

    /**
     * Injection point.
     */
    public static boolean onNextPressed(PlayerControls controls) {
        try {
            if (LocalQueuePatch.isEnabled()) {
                return LocalQueuePatch.onPlayerControlPressed(true);
            }
            return controls.patch_getNavigator() instanceof ServiceNavigator service && navigateNative(service, true);
        } catch (Exception ex) {
            Logger.printException(() -> "onNextPressed failure", ex);
            return false;
        }
    }

    /**
     * Injection point.
     */
    public static boolean onPreviousPressed(PlayerControls controls) {
        try {
            if (LocalQueuePatch.isEnabled()) {
                return LocalQueuePatch.onPlayerControlPressed(false);
            }
            return controls.patch_getNavigator() instanceof ServiceNavigator service && navigateNative(service, false);
        } catch (Exception ex) {
            Logger.printException(() -> "onPreviousPressed failure", ex);
            return false;
        }
    }

    /**
     * Injection point.
     * <p>
     * Runs after native media logging, before either foreground or service skip routing.
     */
    public static boolean onNotificationNext(MediaControls controls) {
        try {
            return navigateNative(controls.patch_getQueueNavigator(), true);
        } catch (Exception ex) {
            Logger.printException(() -> "onNotificationNext failure", ex);
            return false;
        }
    }

    /**
     * Injection point.
     */
    public static boolean onNotificationPrevious(MediaControls controls) {
        try {
            if (LocalQueuePatch.isEnabled()) {
                return LocalQueuePatch.onPlayerControlPressed(false);
            }
            return navigateNative(controls.patch_getQueueNavigator(), false);
        } catch (Exception ex) {
            Logger.printException(() -> "onNotificationPrevious failure", ex);
            return false;
        }
    }

    private static boolean ownsNativePlayback(ServiceNavigator service) {
        if (!AddToQueuePatch.isNativeQueueEnabled() || queue == null || service == null
                || ShortsPlayerState.isOpen()) {
            return false;
        }

        NativePlayback playback = service.patch_getQueuePlayback();
        return playback != null && playback.patch_isLocalQueue() && playback == nativePlaybackRef.get();
    }

    /**
     * Injection point.
     * <p>
     * -1 retains the native watch-window policy for playback that we do not own.
     */
    public static int nativeQueueNavigationAvailability(DirectQueueNavigator navigator, Object request) {
        if ((!ownsNativePlayback(navigator) && !localQueueNavigation)
                || !isQueuePlaybackIntent(navigator.patch_getQueueNavigationIntent(request))) {
            return -1;
        }
        return navigator.patch_canNavigateNativeQueue(request) ? 1 : 0;
    }

    /**
     * Injection point.
     * <p>
     * Called only after the native queue has committed a non-null target descriptor.
     */
    public static boolean retainCommittedQueueNavigation(DirectQueueNavigator navigator, Object request) {
        return (ownsNativePlayback(navigator) || localQueueNavigation)
                && isQueuePlaybackIntent(navigator.patch_getQueueNavigationIntent(request));
    }

    private static boolean isQueuePlaybackIntent(@Nullable Enum<?> intent) {
        return intent != null && switch (intent.name()) {
            case "NEXT", "PREVIOUS", "AUTOPLAY", "AUTONAV" -> true;
            default -> false;
        };
    }

    /** Bypass watch-history shortcuts, retaining the native queue's validation and ordering. */
    private static boolean navigateNative(ServiceNavigator service, boolean next) {
        if (!ownsNativePlayback(service)) {
            return false;
        }
        service.patch_navigateQueue(next);
        return true;
    }

    /**
     * @return If a Local Queue video is being started through the playback service.
     */
    public static boolean isLocalQueueNavigation() {
        return localQueueNavigation;
    }

    /**
     * Loads the next Local Queue video through the playback service while the watch
     * screen is hidden, where an activity command would only run once shown again.
     * Attaching the local rows like the native queue's makes the stock sequencer
     * own the load, so playback continues in the background.
     *
     * @param videoIds Queued videos, starting with the video to load.
     * @return If the next video was dispatched to the service.
     */
    public static boolean startLocalQueueVideo(List<String> videoIds) {
        try {
            String currentVideoId = VideoInformation.getVideoId();
            if (queue != null || ShortsPlayerState.isOpen() || currentVideoId.isEmpty() || videoIds.isEmpty()) {
                return false;
            }

            ServiceNavigator service = serviceWithPlayback(currentVideoId);
            if (service == null) {
                return false;
            }
            NativePlayback playback = service.patch_getQueuePlayback();

            List<String> entries = new ArrayList<>(videoIds.size() + 1);
            entries.add(currentVideoId);
            entries.addAll(videoIds);
            PlaylistQueue candidate = PlaylistQueue.fromSavedVideoIds(entries, 0, PlaylistQueue.REPEAT_OFF);
            if (!playback.patch_attachQueue(renderer(candidate), currentQueueCommand(candidate))) {
                return false;
            }
            if (syntheticLocalPlaybackRef.get() != playback) {
                // A previous wrapper must not keep an older snapshot attached.
                clearLocalQueuePlayback();
                syntheticLocalPlaybackRef = new WeakReference<>(playback);
            }
            playback.patch_restoreQueueRepeat(PlaylistQueue.REPEAT_OFF);

            localQueueNavigation = true;
            try {
                service.patch_navigateQueue(true);
            } finally {
                localQueueNavigation = false;
            }
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "startLocalQueueVideo failure", ex);
            return false;
        }
    }

    /**
     * Clears the synthetic queue attached by {@link #startLocalQueueVideo}, if any.
     * Called when leaving the Local Queue so the playback wrapper does not keep
     * operating on the stale snapshot.
     */
    public static void clearLocalQueuePlayback() {
        try {
            NativePlayback playback = syntheticLocalPlaybackRef.get();
            syntheticLocalPlaybackRef = new WeakReference<>(null);
            // The wrapper may since have been given a different queue by YouTube.
            if (playback != null && playback.patch_isLocalQueue() && !clearNativeQueue(playback)) {
                Logger.printException(() -> "Could not clear synthetic local queue");
            }
        } catch (Exception ex) {
            Logger.printException(() -> "clearLocalQueuePlayback failure", ex);
        }
    }

    @Nullable
    private static PlaylistController ownedNavigator(Object navigator) {
        PlaylistController controller = readyController();
        return queue != null && controller != null && controller.patch_getModel() == publishedModel
                && controller.patch_getNavigator() == navigator ? controller : null;
    }

    /**
     * Injection point.
     * <p>
     * Keep the swipe restore drawable in sync when an attached queue row changes selection.
     */
    public static void onSwipeBackgroundChanged(RowClick row, SwipeBackground background) {
        try {
            if (!Utils.isCurrentlyOnMainThread() || isQueueSuspended()) {
                return;
            }
            PlaylistController controller = controllerRef.get();
            if (controller == null || background == null) {
                return;
            }

            // Binding happens synchronously inside our publication, before publishedModel
            // and ownership bits are committed. Require the exact bound endpoint in the
            // controller's accepted model, including during that initial publication.
            if (!publishing && (queue == null || controller.patch_getModel() != publishedModel)) {
                return;
            }
            Object endpoint = row.patch_getQueueEndpoint();
            if (endpoint != null && controller.patch_findQueueRow(endpoint) >= 0) {
                background.patch_refreshQueueSwipeBackground();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onSwipeBackgroundChanged failure", ex);
        }
    }

    /**
     * Injection point.
     * <p>
     * Save arguments belong to this queue-launched native fragment, including after rotation.
     */
    public static void onQueueSaveArguments(MessageLite endpoint, Bundle arguments) {
        try {
            ArrayList<String> videoIds = QueueSaveActions.copyVideoIds(endpoint);
            if (videoIds != null) {
                arguments.putStringArrayList(SAVE_VIDEO_IDS_ARGUMENT, videoIds);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onQueueSaveArguments failure", ex);
        }
    }

    /**
     * Injection point.
     */
    @Nullable
    public static List<String> getQueueSaveVideoIds(@Nullable Bundle arguments) {
        return arguments == null ? null : arguments.getStringArrayList(SAVE_VIDEO_IDS_ARGUMENT);
    }

    /**
     * Injection point.
     * <p>
     * Override only commands from an owned row or the exact published queue header.
     */
    @Nullable
    public static MessageLite onQueueMenuCommand(MessageLite endpoint, Map<?, ?> context) {
        if (endpoint == null || context == null) {
            return endpoint;
        }
        Object owner = context.get(ENDPOINT_TAG_KEY);
        boolean header = owner instanceof QueuePanel panel && panel.patch_isQueueOwned();
        if (!header && (!(owner instanceof QueueRow row) || !row.patch_isQueueOwned())) {
            return endpoint;
        }
        try {
            var command = PlaylistQueueRenderer.NavigationEndpoint.parseFrom(endpoint.toByteArray());
            if (header && command.hasAddToPlaylistEndpoint()) {
                PlaylistController controller = readyController();
                if (queue == null || controller == null || controller.patch_getModel() != publishedModel
                        || owner != controller.patch_getPanel()
                        || !command.getAddToPlaylistEndpoint().getVideoId().equals(queue.entries().get(0).videoId())) {
                    return null;
                }

                List<String> videoIds = new ArrayList<>();
                for (PlaylistQueue.Entry entry : queue.entries()) {
                    videoIds.add(entry.videoId());
                }

                // The immutable selection is already serialized in this owned menu command.
                if (!command.getQueueSaveVideoIdsList().equals(videoIds)) {
                    return null;
                }
                if (playlistAddition != null) {
                    Utils.showSnackbarShort(str("morphe_loading"));
                    return null;
                }
                if (queue.source() != null) {
                    finishPlaylist(PlaylistOperation.SAVE);
                    return null;
                }
                return endpoint;
            }

            if (!command.hasHideEnclosingAction() || command.hasWatchEndpoint()) {
                return endpoint;
            }
            PlaylistController controller = readyController();
            if (queue == null || controller == null || controller.patch_getModel() != publishedModel) {
                return null;
            }
            if (header) {
                if (owner != controller.patch_getPanel()) {
                    return null;
                }
                NativePlayback playback = playbackFor(controller);
                if (pendingSelection != null || dragSession != null || playback == null) {
                    Utils.showSnackbarShort(str("morphe_native_playlist_queue_unavailable"));
                    return null;
                }

                PlaylistQueue before = queue.withRepeatMode(playback.patch_getRepeatMode());
                if (!clearNativeQueue(playback)) {
                    Utils.showSnackbarShort(str("morphe_native_playlist_queue_unavailable"));
                    return null;
                }

                releasePanel();
                PendingUndo undo = beginUndo(before, playback, null);
                return ((QueueUndoActions.Command) endpoint).patch_parseQueueCommand(clearFeedback(undo));
            }

            int index = controller.patch_findQueueRow(owner);
            if (index < 0 || index >= queue.entries().size()) {
                return null;
            }

            // Check again at activation: a previously revealed button must never
            // remove the current item or race an in-flight row navigation.
            if (index == queue.selectedIndex() || pendingSelection != null || dragSession != null
                    || queue.entries().get(index).videoId().equals(VideoInformation.getVideoId())) {
                return null;
            }

            if (!publish(controller, queue.remove(index), true)) {
                return null;
            }

            // A single-row removal is silent. Consume the local Hide rather than
            // dispatching an account edit or generating an Undo snackbar.
            return null;
        } catch (Exception ex) {
            Logger.printException(() -> "onQueueMenuCommand failure", ex);
            Utils.showSnackbarShort(str("morphe_native_playlist_queue_unavailable"));
            return null;
        }
    }

    private static PendingUndo beginUndo(PlaylistQueue before, @Nullable NativePlayback playback, @Nullable ClosedPlayback closed) {
        PendingUndo undo = new PendingUndo(UUID.randomUUID().toString(), before, new WeakReference<>(playback), closed);
        pendingUndo = undo;

        // Bound snapshots if native feedback never reaches its snackbar factory.
        expireUndo(undo, ACCESSIBLE_UNDO_DURATION_MILLISECONDS);
        return undo;
    }

    private static byte[] clearFeedback(PendingUndo undo) {
        return QueueUndoActions.feedback(undo.token(), str("morphe_native_playlist_queue_cleared"),
                str("offline_undo_snackbar_button_text")).toByteArray();
    }

    /** Returns a request-bound callback for Reload's actual intent dispatch, or null if no queue was cleared. */
    @Nullable
    public static Runnable prepareVideoReload(String videoId) {
        try {
            if (!AddToQueuePatch.isNativeQueueEnabled()) {
                return null;
            }
            // Reload's dismissal/open is delayed. Cancel older capabilities now,
            // before they can restore a queue into the player being replaced.
            pendingUndo = null;
            pendingReload = null;
            clearPendingQueueStart();
            OpenVideosFullscreenHookPatch.keepVideoMinimized(null);
            if (queue == null || !queue.currentEntry().videoId().equals(videoId)) {
                return null;
            }
            PlaylistController controller = readyController();
            if (controller == null || controller.patch_getModel() != publishedModel
                    || pendingSelection != null || dragSession != null) {
                return null;
            }

            NativePlayback playback = playbackFor(controller);
            if (playback == null || !playback.patch_isLocalQueue()) {
                return null;
            }
            PlaylistQueue before = queue.withRepeatMode(playback.patch_getRepeatMode());
            if (!clearNativeQueue(playback)) {
                Logger.printException(() -> "Could not clear native queue before reloading the video");
                return null;
            }

            releasePanel();
            convertedPlaylist = null;
            PendingReload reload = new PendingReload(before);
            pendingReload = reload;
            // Do not retain a queue indefinitely if Reload never opens its player.
            Utils.runOnMainThreadDelayed(() -> {
                if (pendingReload == reload) {
                    pendingReload = null;
                }
            }, NAVIGATION_TIMEOUT_MILLISECONDS);
            return () -> {
                if (pendingReload == reload) {
                    reload.opening = true;
                }
            };
        } catch (Exception ex) {
            pendingReload = null;
            Logger.printException(() -> "Could not prepare native queue Reload Undo", ex);
            return null;
        }
    }

    private static void showPendingReloadFeedback() {
        PendingReload reload = pendingReload;
        if (reload == null || !reload.opening) {
            return;
        }
        PlaylistController controller = readyController();
        if (controller == null || controller != reload.controller.get()
                || !reload.before.currentEntry().videoId().equals(VideoInformation.getVideoId())
                || hasForeignPlaybackPlaylist()) {
            return;
        }

        NativePlayback playback = playbackFor(controller);
        if (playback == null || playback.patch_isLocalQueue()) {
            return;
        }
        pendingReload = null;
        PendingUndo undo = beginUndo(reload.before, playback, null);
        try {
            controller.patch_showQueueFeedback(clearFeedback(undo));
        } catch (Exception ex) {
            if (pendingUndo == undo) {
                pendingUndo = null;
            }
            Logger.printException(() -> "Could not show native queue reload confirmation", ex);
        }
    }

    /**
     * Injection point.
     * <p>
     * Called from accepted native mini-player close clicks or gestures before teardown.
     */
    public static void onQueuePlayerClosing() {
        try {
            if (queue == null) {
                return;
            }
            PlaylistController controller = readyController();
            if (controller == null || controller.patch_getModel() != publishedModel
                    || pendingSelection != null || dragSession != null) {
                return;
            }

            NativePlayback playback = playbackFor(controller);
            long position = VideoInformation.getVideoTime();
            if (playback == null || !playback.patch_isLocalQueue() || position < 0) {
                return;
            }
            PlaylistQueue before = queue.withRepeatMode(playback.patch_getRepeatMode());

            // Detach our local sequence while the original close listener still owns
            // stopping playback. Never keep a disposed backend as the restore target.
            if (!clearNativeQueue(playback)) {
                Logger.printException(() -> "Could not detach native queue before closing the player");
                return;
            }

            releasePanel();
            beginUndo(before, null, new ClosedPlayback(position, controller));

            // The original native dismissal runs before this posted callback.
            Utils.runOnMainThread(NativePlaylistQueuePatch::showClosedQueueFeedback);
        } catch (Exception ex) {
            Logger.printException(() -> "onQueuePlayerClosing failure", ex);
        }
    }

    private static void showClosedQueueFeedback() {
        PendingUndo undo = pendingUndo;
        if (undo == null || undo.closedPlayback() == null || queue != null) {
            return;
        }
        if (!AddToQueuePatch.isNativeQueueEnabled() || ShortsPlayerState.isOpen()) {
            pendingUndo = null;
            return;
        }

        PlayerType type = PlayerType.getCurrent();
        if (type != PlayerType.NONE && type != PlayerType.INLINE_MINIMAL) {
            return;
        }
        PlaylistController owner = undo.closedPlayback().feedbackOwner;
        if (owner == null) {
            return;
        }

        // The activity dispatcher remains callable after its watch controller detaches.
        // Clear this reference so repeated teardown notifications cannot show it twice.
        undo.closedPlayback().feedbackOwner = null;
        try {
            owner.patch_showQueueFeedback(clearFeedback(undo));
        } catch (Exception ex) {
            if (pendingUndo == undo) {
                pendingUndo = null;
            }
            Logger.printException(() -> "Could not show native queue player-close confirmation", ex);
        }
    }

    /** Called by the native snackbar factory only for a matching local Undo capability. */
    static int queueUndoDuration(String token) {
        PendingUndo undo = pendingUndo;
        if (undo == null || !undo.token().equals(token)) {
            return 0;
        }
        AccessibilityManager accessibility = (AccessibilityManager)
                Utils.getContext().getSystemService(Context.ACCESSIBILITY_SERVICE);

        // Match YouTube's native snackbar accessibility predicate on supported versions.
        boolean accessible = accessibility != null && accessibility.isEnabled()
                && accessibility.isTouchExplorationEnabled();

        // A new identity prevents an earlier timer from expiring re-created feedback.
        PendingUndo presented = new PendingUndo(undo.token(), undo.before(), undo.playback(), undo.closedPlayback());
        pendingUndo = presented;
        expireUndo(presented, accessible ? ACCESSIBLE_UNDO_DURATION_MILLISECONDS : UNDO_DURATION_MILLISECONDS);

        // Leave the accessible native action timeout at 20 seconds. Setting a positive
        // 20-second duration would make YouTube add another 10 seconds for accessibility.
        return accessible ? 0 : UNDO_DURATION_MILLISECONDS;
    }

    private static void expireUndo(PendingUndo undo, int duration) {
        Utils.runOnMainThreadDelayed(() -> {
            if (pendingUndo == undo) {
                pendingUndo = null;
            }
        }, duration);
    }

    /**
     * Injection point.
     * <p>
     * Native snackbar activation is not a row/menu action and need not retain that owner.
     */
    public static boolean onQueueUndoCommand(MessageLite endpoint) {
        PendingUndo undo = pendingUndo;
        try {
            return QueueUndoActions.dispatchUndo(endpoint, undo == null ? null : undo.token(), () -> {
                if (undo != null) {
                    undoQueueEdit(undo.token());
                }
            });
        } catch (Exception ex) {
            Logger.printException(() -> "onQueueUndoCommand failure", ex);
            return false;
        }
    }

    private static void undoQueueEdit(String token) {
        PendingUndo undo = pendingUndo;
        if (undo == null || !undo.token().equals(token)) {
            return;
        }
        pendingUndo = null; // A native callback can only activate this capability once.
        if (undo.closedPlayback() != null) {
            if (!canStartQueue() || pendingQueueStart != null) {
                return;
            }
            startQueue(new QueueStart(undo.before(), VideoInformation.getVideoId(),
                    undo.closedPlayback().positionMilliseconds));
            return;
        }

        PlaylistController controller = readyController();
        if (controller == null) {
            return;
        }
        if (pendingSelection != null || dragSession != null) {
            return;
        }
        if (hasForeignPlaybackPlaylist()) {
            return;
        }
        NativePlayback playback = undo.playback().get();
        if (playback == null) {
            return;
        }
        if (playbackFor(controller) != playback) {
            return;
        }
        PlaylistQueue restored = QueueUndoActions.restore(undo.before(), queue,
                VideoInformation.getVideoId());
        if (restored == null) {
            return;
        }
        Object baseline = controller.patch_getModel();
        if (!publish(controller, restored, true)) {
            return;
        }
        originalModel = baseline;
        playback.patch_restoreQueueRepeat(restored.repeatMode());
        queue = restored.withRepeatMode(playback.patch_getRepeatMode());
    }

    /**
     * Injection point.
     * <p>
     * Native row overflow creates its menu context directly, outside shared feed hooks.
     */
    public static void onRowMenuOpened(Map<?, ?> context) {
        try {
            if (context == null) {
                return;
            }
            Object row = context.get(ENDPOINT_TAG_KEY);
            if (row instanceof FlyoutUtils.FlyoutMenuVideoIdInterface
                    && (AddToQueuePatch.isNativeQueueEnabled() || (row instanceof QueueRow owned && owned.patch_isQueueOwned()))) {
                FlyoutUtils.extractFlyoutIdFromMap(context);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onRowMenuOpened failure", ex);
        }
    }

    /**
     * Injection point.
     * <p>
     * Observe native start/end notifications; never replace the gesture listeners.
     */
    public static void onReorderStarted(Object holder, ReorderItems items, int index) {
        try {
            PlaylistController controller = readyController();
            if (queue == null || controller == null || pendingSelection != null
                    || controller.patch_getModel() != publishedModel
                    || items.patch_getSize() != queue.entries().size()
                    || index < 0 || index >= items.patch_getSize()) {
                return;
            }

            Object row = items.patch_getQueueRow(index);
            if (row instanceof QueueRow owned && owned.patch_isQueueOwned()
                    && controller.patch_findQueueRow(row) == index) {
                dragSession = new DragSession(holder, items, row, index);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onReorderStarted failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void onReorderEnded(Object holder, ReorderItems items, int from, int to) {
        DragSession session = dragSession;
        if (session == null || session.holder != holder || session.items != items) {
            return;
        }
        session.ended = true;

        // Let all native observers and coordinator cleanup finish. Hold off metadata
        // publication until then so it cannot rebind the adapter in mid-gesture.
        Utils.runOnMainThread(() -> {
            try {
                if (dragSession != session) {
                    return;
                }
                dragSession = null;
                PlaylistController controller = readyController();
                if (queue != session.snapshot || controller == null
                        || controller.patch_getModel() != session.model) {
                    return;
                }

                boolean validMove = from == session.from && to >= 0 && to < items.patch_getSize()
                        && items.patch_getSize() == queue.entries().size()
                        && items.patch_getQueueRow(to) == session.row;
                PlaylistQueue candidate = validMove ? queue.move(from, to) : queue;
                if (!publish(controller, candidate, validMove)) {
                    publish(controller, session.snapshot, false);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "onReorderEnded failure", ex);
            }
        });
    }

    /**
     * Injection point.
     * <p>
     * Native teardown can cancel a drag without an end notification.
     */
    public static void onReorderHolderUnbound(Object holder) {
        DragSession session = dragSession;
        if (session == null || session.holder != holder || session.ended) {
            return;
        }
        dragSession = null;
        Utils.runOnMainThread(() -> {
            try {
                if (dragSession == null && queue == session.snapshot) {
                    refreshOwnedPanel(session.snapshot.currentEntry().videoId());
                }
            } catch (Exception ex) {
                Logger.printException(() -> "onReorderHolderUnbound failure", ex);
            }
        });
    }

    /**
     * Injection point.
     * <p>
     * Shared video-ID hook; prefetched player responses must not change this state.
     */
    public static void onVideoChanged(String videoId) {
        Utils.runOnMainThread(() -> {
            try {
                updateVideo(videoId);
            } catch (Exception ex) {
                Logger.printException(() -> "onVideoChanged failure", ex);
            }
        });
    }

    private static void updateVideo(String videoId) {
        if (!videoId.equals(VideoInformation.getVideoId())) {
            return;
        }
        if (!AddToQueuePatch.isNativeQueueEnabled()) {
            releaseNativeQueue();
            return;
        }

        if (pendingReload != null && !PlayerType.getCurrent().isNoneOrHidden()
                && PlayerType.getCurrent() != PlayerType.INLINE_MINIMAL
                && !pendingReload.before.currentEntry().videoId().equals(videoId)) {
            pendingReload = null;
        }

        showPendingReloadFeedback();

        // A cleared queue belongs to the uninterrupted ordinary playback session.
        // Returning to its video later must not revive an earlier Undo action.
        if (pendingUndo != null && pendingUndo.closedPlayback() == null
                && !pendingUndo.before().currentEntry().videoId().equals(videoId)) {
            pendingUndo = null;
        }

        tryStartQueue();
        if (queue == null) {
            return;
        }

        // This is a presentation snapshot of native selection, not a second navigator.
        syncNativeSelection(videoId);
        boolean returningFromShorts = shortsSession.isSuspended();
        PlaylistController returningController = returningController();
        if (updateShortsSession(returningController)) {
            return;
        }
        if (returningFromShorts) {
            if (returningController != null) {
                updateController(returningController);
            }
            return;
        }

        if (waitingForNativeSelection(videoId)) {
            return;
        }
        PlaylistQueue currentQueue = queue;
        if (currentQueue == null) {
            return;
        }
        if (pendingSelection != null && pendingSelection.entry().videoId().equals(videoId)) {
            for (int index = 0; index < currentQueue.entries().size(); index++) {
                if (currentQueue.entries().get(index) != pendingSelection.entry()) {
                    continue;
                }
                dragSession = null;
                queue = currentQueue.select(index).withRepeatMode(pendingSelection.repeatMode());
                selectionNeedsPublishing = true;
                pendingSelection = null;

                refreshSelection(videoId);
                return;
            }
        }

        if (!currentQueue.currentEntry().videoId().equals(videoId)) {
            // The active ID can arrive before its watch controller. Retain the
            // sequence until that controller confirms the new regular video.
            if (returningController != null) {
                updateController(returningController);
            }
        } else if (selectionNeedsPublishing) {
            // The Next and Previous buttons, and the end of a video, change the selection
            // without a tapped row, so there is no pending selection.
            refreshSelection(videoId);
        }
        loadPlaylistWindow();
    }

    /** Captures the eligible native menu action for the selected video. */
    @Nullable
    public static Runnable getFlyoutQueueAction(String videoId, boolean playLast) {
        if (canQueueFlyoutVideo(videoId)) {
            // Claim every stock Next/Last click in Native mode. Readiness is checked
            // by the action; a temporarily unavailable controller must not open Premium.
            return () -> addToQueue(videoId, playLast);
        }
        return null;
    }

    public static boolean canQueueFlyoutVideo(String videoId) {
        return AddToQueuePatch.isNativeQueueEnabled() && VideoInformation.isVideoId(videoId);
    }

    /** Adds a video from its thumbnail, starting a queue when needed. */
    public static void addThumbnailVideo(String videoId, boolean playLast) {
        if (!canQueueFlyoutVideo(videoId)) {
            return;
        }
        addToQueue(videoId, playLast, "");
    }

    /** Opens the owned queue, otherwise queues the current video or its playing playlist. */
    public static void openOverlayQueue() {
        if (ownsFullscreenPlaylist()) {
            QueueFullscreenActions.openPlaylistPanel();
        } else {
            queueCurrentVideo();
        }
    }

    /** Queues the current video or its playing playlist without reopening playback. */
    private static void queueCurrentVideo() {
        String videoId = VideoInformation.getVideoId();
        // Only convert the open player in place. A queue that exists but is not
        // shown yet, or is still being started, must not get a duplicate entry.
        if (queue != null || publishing || pendingQueueStart != null || playlistRequestToken != null
                || !canQueueFlyoutVideo(videoId)
                || (readyController() == null && playingPlaylistController() == null)) {
            Utils.showSnackbarShort(str("morphe_native_playlist_queue_not_ready"));
            return;
        }
        addToQueue(videoId, true, VideoInformation.getChannelName());
    }

    /** Release only our session; never modify the Morphe queue or its settings. */
    private static void releaseNativeQueue() {
        cancelPlaylistAddition();
        cancelPlaylistRequest();
        pendingMixChoice = null;
        pendingMixAddition = null;
        convertedPlaylist = null;
        pendingReload = null;
        clearPendingQueueStart();
        pendingUndo = null;
        OpenVideosFullscreenHookPatch.keepVideoMinimized(null);
        if (queue == null) {
            return;
        }
        NativePlayback playback = nativePlaybackRef.get();
        try {
            // Use the same native transaction as Clear: no load, seek, pause or stop.
            if (playback != null && playback.patch_isLocalQueue() && !clearNativeQueue(playback)) {
                Logger.printException(() -> "Could not release native queue");
                return;
            }

            releasePanel();
        } catch (Exception ex) {
            Logger.printException(() -> "releaseNativeQueue failure", ex);
        }
    }

    private static boolean canStartQueue() {
        PlayerType type = PlayerType.getCurrent();
        return AddToQueuePatch.isNativeQueueEnabled() && queue == null && !ShortsPlayerState.isOpen()
                && (type == PlayerType.NONE || type == PlayerType.INLINE_MINIMAL);
    }

    @Nullable
    public static PlaybackSessionSnapshot.Queue captureSessionQueue(String videoId) {
        if (!isPatchIncluded()) return null;
        try {
            PlaylistController controller = controllerRef.get();
            if (controller == null || !videoId.equals(controller.patch_getVideoId())) return null;
            if (queue != null && controller.patch_getModel() == publishedModel
                    && videoId.equals(queue.currentEntry().videoId())) {
                List<String> videoIds = new ArrayList<>(queue.entries().size());
                for (PlaylistQueue.Entry entry : queue.entries()) {
                    videoIds.add(entry.videoId());
                }
                return new PlaybackSessionSnapshot.Queue(videoIds, queue.selectedIndex(), queue.repeatMode());
            }
        } catch (Exception ex) {
            Logger.printException(() -> "captureSessionQueue failure", ex);
        }
        return null;
    }

    public static boolean prepareSessionQueue(PlaybackSessionSnapshot.Queue saved, long positionMilliseconds) {
        if (saved.nativeRepeatMode() == null || !isPatchIncluded()
                || !AddToQueuePatch.isNativeQueueEnabled() || ShortsPlayerState.isOpen()) {
            return false;
        }
        // The session is opened only if the new activity has no open player. If the task was swiped away while the
        // process was kept alive, the player type and the queue are still the ones of the player that was closed.
        releaseNativeQueue();
        if (queue != null) {
            return false;
        }
        var candidate = PlaylistQueue.fromSavedVideoIds(saved.videoIds(), saved.selectedIndex(), saved.nativeRepeatMode());
        expectQueueStart(new QueueStart(candidate, VideoInformation.getVideoId(), positionMilliseconds));
        return true;
    }

    @Nullable
    private static PlaylistController playingPlaylistController() {
        PlaylistController controller = controllerRef.get();
        PlayerType type = PlayerType.getCurrent();
        if (!AddToQueuePatch.isNativeQueueEnabled() || controller == null || !controller.patch_isAttached()
                || !hasPlaylist(controller) || type.isNoneOrHidden() || type == PlayerType.INLINE_MINIMAL
                || ShortsPlayerState.isOpen() || !controller.patch_getVideoId().equals(VideoInformation.getVideoId())) {
            return null;
        }
        return controller;
    }

    @Nullable
    private static PlaylistController readyController() {
        PlaylistController controller = controllerRef.get();
        if (!AddToQueuePatch.isNativeQueueEnabled() || isQueueSuspended() || controller == null
                || !controller.patch_isAttached() || hasPlaylist(controller)
                || queue == null && hasForeignPlaybackPlaylist()
                || PlayerType.getCurrent().isNoneOrHidden()
                || PlayerType.getCurrent() == PlayerType.INLINE_MINIMAL
                || !controller.patch_getVideoId().equals(VideoInformation.getVideoId())) {
            return null;
        }

        return controller;
    }

    private static boolean hasForeignPlaybackPlaylist() {
        String playlistId = VideoInformation.getPlaylistId();
        if (playlistId.isEmpty()) {
            return false;
        }
        ConvertedPlaylist converted = convertedPlaylist;
        if (converted == null || !AddToQueuePatch.isNativeQueueEnabled()
                || !converted.videoId().equals(VideoInformation.getVideoId())
                || !converted.playlistId().equals(playlistId)) {
            return true;
        }

        NativePlayback playback = converted.playback().get();
        if (playback == null) {
            return true;
        }
        // The service can retain our queue after its watch UI is collected.
        if (queue != null && nativePlaybackRef.get() == playback && playback.patch_isLocalQueue()) {
            return false;
        }
        return playback != playbackFor(returningController());
    }

    /**
     * Injection point.
     * <p>
     * Keep a late response for the replaced list from reclaiming this same player.
     */
    public static boolean shouldIgnorePlaylistResponse(NativePlayback playback, MessageLite endpoint) {
        ConvertedPlaylist converted = convertedPlaylist;
        if (converted == null || !AddToQueuePatch.isNativeQueueEnabled() || endpoint == null
                || converted.playback().get() != playback
                || !converted.videoId().equals(VideoInformation.getVideoId())) {
            return false;
        }

        try {
            var command = PlaylistQueueRenderer.NavigationEndpoint.parseFrom(endpoint.toByteArray());
            return command.hasWatchEndpoint()
                    && converted.videoId().equals(command.getWatchEndpoint().getVideoId())
                    && converted.playlistId().equals(command.getWatchEndpoint().getPlaylistId());
        } catch (Exception ex) {
            Logger.printException(() -> "shouldIgnorePlaylistResponse failure", ex);
            return false;
        }
    }

    /**
     * Injection point.
     * <p>
     * Called after native stale-video validation, before storing the incoming model.
     */
    public static boolean shouldIgnorePlaylistModel(PlaylistController controller, PlaylistModel model) {
        ConvertedPlaylist converted = convertedPlaylist;
        return converted != null && AddToQueuePatch.isNativeQueueEnabled() && !publishing
                && converted.videoId().equals(VideoInformation.getVideoId())
                && converted.videoId().equals(controller.patch_getVideoId())
                && converted.playlistId().equals(model.patch_getPlaylistId())
                && converted.playback().get() != null
                && converted.playback().get() == playbackFor(controller);
    }

    private static boolean hasPlaylist(PlaylistController controller) {
        String playlistId = controller.patch_getPlaylistId();
        return playlistId != null && !playlistId.isEmpty();
    }

    private static void addToQueue(String videoId, boolean playLast) {
        String channelName = videoId.equals(FlyoutUtils.getFlyoutVideoId())
                ? FlyoutUtils.getFlyoutChannelName() : "";
        addToQueue(videoId, playLast, channelName);
    }

    private static void addToQueue(String videoId, boolean playLast, String channelName) {
        if (!AddToQueuePatch.isNativeQueueEnabled()) {
            releaseNativeQueue();
            return;
        }

        PlaylistController playlist = playingPlaylistController();
        try {
            if (playlist != null) {
                convertPlayingPlaylist(() -> {
                    if (videoId.equals(VideoInformation.getVideoId())) {
                        // The initial queue already contains this playing occurrence.
                        FlyoutUtils.dismissFlyout();
                        Utils.showSnackbarShort(str("morphe_queue_added"));
                    } else {
                        addToQueue(videoId, playLast, channelName);
                    }
                });
                return;
            }

            if (canStartQueue()) {
                String title = ChannelIdRequest.getVideoTitleIfAvailable(videoId);
                rememberChannel(videoId, title.isEmpty() ? videoId : title, channelName);
                QueueStart start = new QueueStart(new PlaylistQueue(videoId, title), VideoInformation.getVideoId());

                // The shared helper opens YouTube's own watch intent. With false it
                // does not call a native player bridge or require an existing player.
                startQueue(start);
                FlyoutUtils.dismissFlyout();
                return;
            }

            PlaylistController controller = readyController();
            if (controller == null || dragSession != null) {
                Utils.showSnackbarShort(str("morphe_native_playlist_queue_not_ready"));
                return;
            }

            rememberChannel(controller.patch_getVideoId(),
                    VideoInformation.getVideoTitle(), VideoInformation.getChannelName());
            String title = ChannelIdRequest.getVideoTitleIfAvailable(videoId);
            rememberChannel(videoId, title.isEmpty() ? videoId : title, channelName);
            PlaylistQueue candidate = queue == null
                    ? new PlaylistQueue(controller.patch_getVideoId(), VideoInformation.getVideoTitle())
                    : queue;
            if (queue == null) {
                originalModel = controller.patch_getModel();
            }
            // The first queue already contains the playing video. An explicit
            // addition to an existing queue can still create another occurrence.
            PlaylistQueue updated = queue == null && controller.patch_getVideoId().equals(videoId)
                    ? candidate : playLast ? candidate.playLast(videoId) : candidate.playNext(videoId);
            if (publish(controller, updated, true)) {
                FlyoutUtils.dismissFlyout();
                Utils.showSnackbarShort(str("morphe_queue_added"));
                completeMetadata();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "Could not add video to native playlist queue", ex);
            Utils.showSnackbarShort(str("morphe_native_playlist_queue_unavailable"));
        }
    }

    private static void clearPendingQueueStart() {
        int blockId = pendingQueueStartInlinePlaybackBlockId;
        pendingQueueStart = null;
        pendingQueueStartInlinePlaybackBlockId = 0;
        if (blockId != 0) {
            LoadVideoPatch.releaseInlinePlaybackBlock(blockId);
        }
    }

    private static void expectQueueStart(QueueStart start) {
        cancelPlaylistAddition();
        cancelPlaylistRequest();
        clearPendingQueueStart();
        pendingReload = null;
        pendingUndo = null;
        pendingQueueStart = start;
        Utils.runOnMainThreadDelayed(() -> {
            if (pendingQueueStart != start) {
                return;
            }
            clearPendingQueueStart();
            OpenVideosFullscreenHookPatch.keepVideoMinimized(null);
        }, NAVIGATION_TIMEOUT_MILLISECONDS);

        // Fresh starts and Undo both open from the feed, whose preview can otherwise
        // replace the requested video's playback before the queue attaches.
        pendingQueueStartInlinePlaybackBlockId = LoadVideoPatch.blockInlinePlaybackUntilPlayerOpens();
    }

    private static void startQueue(QueueStart start) {
        expectQueueStart(start);
        try {
            LoadVideoPatch.openUrl(start.watchUrl(), false);
        } catch (RuntimeException ex) {
            if (pendingQueueStart == start) {
                clearPendingQueueStart();
                OpenVideosFullscreenHookPatch.keepVideoMinimized(null);
            }

            throw ex;
        }
    }

    /** Commit a first-item queue only after native playback accepts the requested video. */
    private static void tryStartQueue() {
        if (!AddToQueuePatch.isNativeQueueEnabled()) {
            releaseNativeQueue();
            return;
        }

        QueueStart start = pendingQueueStart;
        if (start == null || queue != null || publishing) {
            return;
        }
        String videoId = VideoInformation.getVideoId();
        String requestedId = start.candidate().currentEntry().videoId();
        PlayerType type = PlayerType.getCurrent();
        if (ShortsPlayerState.isOpen() || type == PlayerType.HIDDEN
                || (!type.isNoneOrHidden() && type != PlayerType.INLINE_MINIMAL
                && start.isSupersededBy(videoId))) {
            clearPendingQueueStart();
            OpenVideosFullscreenHookPatch.keepVideoMinimized(null);
            return;
        }

        PlaylistController controller = controllerRef.get();

        // Controller callbacks can precede the active video ID or player type.
        // Recheck when controller, video ID, player type or playback service
        // becomes ready; prefetch alone cannot attach.
        if (controller == null || !requestedId.equals(videoId)
                || !requestedId.equals(controller.patch_getVideoId())) {
            return;
        }

        if (hasPlaylist(controller)) {
            clearPendingQueueStart();
            OpenVideosFullscreenHookPatch.keepVideoMinimized(null);
            return;
        }

        if (readyController() != controller) {
            return;
        }
        Object baseline = controller.patch_getModel();
        if (publish(controller, start.candidate(), false)) {
            originalModel = baseline;
            clearPendingQueueStart();
            if (start.restoresClosedPlayer()) {
                NativePlayback playback = nativePlaybackRef.get();
                PlaylistQueue currentQueue = queue;
                if (playback != null && currentQueue != null) {
                    playback.patch_restoreQueueRepeat(start.candidate().repeatMode());
                    queue = currentQueue.withRepeatMode(playback.patch_getRepeatMode());
                }
                refreshRepeatHeaders();
                refreshPlayerControls(controller.patch_getNavigator());
            } else {
                Utils.showSnackbarShort(str("morphe_queue_added"));
            }
            completeMetadata();
        }
    }

    private static void completeMetadata() {
        for (PlaylistQueue.Entry entry : queue.entries()) {
            // Imported rows retain native metadata; do not fetch once per playlist video.
            if (entry.metadata() != null) {
                continue;
            }
            VideoMetadata metadata = metadataCache.get(entry.videoId());
            if (metadata != null && metadata.isComplete()) {
                continue;
            }
            Locale locale = Requester.getAppLocale();
            String key = entry.videoId() + ":" + locale.toLanguageTag();
            if (!pendingMetadata.add(key)) {
                continue;
            }
            String knownTitle = ChannelIdRequest.getVideoTitleIfAvailable(entry.videoId());
            String capturedTitle = metadata == null ? entry.title() : metadata.title();
            String searchTitle = knownTitle.isEmpty() ? capturedTitle : knownTitle;
            Utils.runOnBackgroundThread(() -> {
                VideoMetadata fetched = PlaylistMetadataRequest.fetch(entry.videoId(), searchTitle, locale);
                Utils.runOnMainThread(() -> {
                    pendingMetadata.remove(key);
                    if (fetched == null || !Requester.getAppLocale().equals(locale)) {
                        return;
                    }
                    metadataCache.compute(entry.videoId(), (videoId, previous) ->
                            previous == null ? fetched : previous.withLookup(fetched));
                    refreshOwnedPanel(entry.videoId());
                });
            });
        }
    }

    private static void refreshSelection(String videoId) {
        // Let the original navigation/response callback finish first.
        Utils.runOnMainThread(() -> {
            try {
                refreshNotificationControls();
                PlaylistController controller = readyController();
                if (controller == null) {
                    return;
                }
                if (controller.patch_getModel() == publishedModel) {
                    refreshOwnedPanel(videoId);
                } else {
                    updateController(controller);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "refreshSelection failure", ex);
            }
        });
    }

    private static void refreshOwnedPanel(String videoId) {
        if (dragSession != null || queue == null
                || queue.entries().stream().noneMatch(item -> item.videoId().equals(videoId))) {
            return;
        }

        PlaylistController controller = readyController();
        if (controller != null && controller.patch_getModel() == publishedModel) {
            publish(controller, queue, false);
        }
    }

    /**
     * Injection point.
     * <p>
     * Keep an individual music-video tap in our queue instead of starting its automatic Mix.
     */
    public static MessageLite prepareQueueVideoCommand(MessageLite endpoint, Map<?, ?> context) {
        if (!Utils.isCurrentlyOnMainThread() || queue == null || publishing
                || pendingSelection != null || dragSession != null || context == null
                || !(endpoint instanceof QueueUndoActions.Command nativeCommand)) {
            return endpoint;
        }

        PlaylistController controller = readyController();
        if (controller == null || !isQueuePlayback(controller, playbackFor(controller))) {
            return endpoint;
        }
        try {
            var command = PlaylistQueueRenderer.NavigationEndpoint.parseFrom(endpoint.toByteArray());
            if (!command.hasWatchEndpoint()) {
                return endpoint;
            }
            var watch = command.getWatchEndpoint();
            View sender = getMixTapSender(watch, context);
            if (sender == null || !FeedVideoCardsPatch.isIndividualVideoTap(sender)) {
                return endpoint;
            }

            // Only the automatic playlist is removed. Retain the original video,
            // player parameters, tracking and unknown fields, then use the native
            // registry to rebuild the command before descriptor construction.
            // Existing video-change handling selects/inserts it in the queue.
            var prepared = command.toBuilder().setWatchEndpoint(watch.toBuilder().clearPlaylistId()).build();
            return nativeCommand.patch_parseQueueCommand(prepared.toByteArray());
        } catch (Exception ex) {
            Logger.printException(() -> "prepareQueueVideoCommand failure", ex);
            return endpoint;
        }
    }

    /**
     * Injection point.
     * <p>
     * Pause an intentional Mix tap before any watch-state mutation, using the native dialog.
     */
    public static boolean onQueueMixTap(@Nullable MessageLite endpoint, @Nullable Map<?, ?> context) {
        if (!AddToQueuePatch.isNativeQueueEnabled() || !Utils.isCurrentlyOnMainThread() || endpoint == null) {
            return false;
        }
        boolean intercepted = false;
        try {
            var command = PlaylistQueueRenderer.NavigationEndpoint.parseFrom(endpoint.toByteArray());
            if (!command.hasWatchEndpoint()) {
                return false;
            }
            if (command.hasQueueMixChoiceToken()) {
                intercepted = true;
                MixChoice choice = pendingMixChoice;
                // The native dialog re-dispatches the original watch command.
                // Only this one-use capability can bypass the prompt or append.
                if (choice == null || !choice.token().equals(command.getQueueMixChoiceToken())) {
                    return true;
                }
                pendingMixChoice = null;
                if (isInvalidMixChoice(choice, choice.controller().get(), choice.playback().get())) {
                    return true;
                }
                if (!command.getQueueMixAdd()) {
                    return false;
                }
                if (playlistAddition != null) {
                    Utils.showSnackbarShort(str("morphe_loading"));
                    return true;
                }
                pendingMixAddition = choice;
                Utils.showSnackbarShort(str("morphe_native_playlist_queue_loading_mix"));
                Utils.runOnBackgroundThread(() -> {
                    if (pendingMixAddition != choice) {
                        return;
                    }
                    var videos = MixPlaylistRequest.fetch(choice.playlistId(), choice.videoId(), choice.headers());
                    if (pendingMixAddition != choice) {
                        return;
                    }
                    Utils.runOnMainThread(() -> completeMixAddition(choice, videos));
                });

                return true;
            }

            // Another explicit watch invalidates old dialog choices and fetches.
            pendingMixChoice = null;
            pendingMixAddition = null;
            if (queue == null || publishing || pendingSelection != null
                    || dragSession != null || context == null) {
                return false;
            }

            var watch = command.getWatchEndpoint();
            View sender = getMixTapSender(watch, context);
            if (sender == null || !FeedVideoCardsPatch.isPlaylistTap(sender)) {
                return false;
            }
            PlaylistController controller = readyController();
            NativePlayback playback = controller == null ? null : playbackFor(controller);
            if (controller == null || !isQueuePlayback(controller, playback)) {
                return false;
            }
            MixChoice choice = new MixChoice(UUID.randomUUID().toString(), watch.getPlaylistId(), watch.getVideoId(),
                    new WeakReference<>(controller), new WeakReference<>(playback),
                    Map.copyOf(AuthUtils.getRequestHeader()), Requester.getAppLocale());
            pendingMixChoice = choice;
            intercepted = true;
            controller.patch_showQueueFeedback(QueueMixActions.dialog(command, choice.token(),
                    str("morphe_native_playlist_queue_mix_choice"), str("morphe_native_playlist_queue_watch_mix"),
                    str("morphe_queue_add_to_queue")).toByteArray());
            return true;
        } catch (Exception ex) {
            pendingMixChoice = null;
            Logger.printException(() -> "onQueueMixTap failure", ex);
            // A failed prompt must not silently discard the playing queue.
            if (intercepted) {
                Utils.showSnackbarShort(str("morphe_native_playlist_queue_unavailable"));
            }
            return intercepted;
        }
    }

    private static boolean isInvalidMixChoice(MixChoice choice, @Nullable PlaylistController controller,
                                              @Nullable NativePlayback playback) {
        return !AddToQueuePatch.isNativeQueueEnabled() || publishing || pendingSelection != null || dragSession != null
                || queue == null || controller == null || controller != readyController()
                || !isQueuePlayback(controller, playback) || playbackFor(controller) != playback
                || !queue.currentEntry().videoId().equals(VideoInformation.getVideoId())
                || !choice.headers().equals(AuthUtils.getRequestHeader()) || !choice.locale().equals(Requester.getAppLocale());
    }

    /** If the controller shows our published model, played by our local native queue. */
    private static boolean isQueuePlayback(PlaylistController controller, @Nullable NativePlayback playback) {
        return controller.patch_getModel() == publishedModel && playback != null
                && playback == nativePlaybackRef.get() && playback.patch_isLocalQueue();
    }

    /**
     * @return The view that dispatched a watch command which starts an automatic Mix
     *         from a video, rather than opening a position of a saved playlist.
     */
    @Nullable
    private static View getMixTapSender(PlaylistQueueRenderer.WatchEndpoint watch, Map<?, ?> context) {
        if (!PlaylistCardSource.isMixStart(watch)) {
            return null;
        }

        return context.get(SENDER_VIEW_KEY) instanceof View view ? view : null;
    }

    private static void completeMixAddition(MixChoice choice, @Nullable List<VideoMetadata> videos) {
        if (pendingMixAddition != choice) {
            return;
        }
        pendingMixAddition = null;
        PlaylistController controller = choice.controller().get();
        NativePlayback playback = choice.playback().get();
        if (isInvalidMixChoice(choice, controller, playback) || controller == null || playback == null) {
            return;
        }
        if (videos == null || videos.isEmpty()) {
            Utils.showSnackbarShort(str("morphe_queue_manager_fetch_failed_add"));
            return;
        }

        try {
            for (VideoMetadata video : videos) {
                metadataCache.put(video.videoId(), video);
            }

            PlaylistQueue updated = queue.addPlaylist(PlaylistQueue.fromMetadata(videos), true)
                    .withRepeatMode(playback.patch_getRepeatMode());
            if (publish(controller, updated, true)) {
                Utils.showSnackbarShort(str("morphe_queue_added"));
                completeMetadata();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "Could not append Mix to native queue", ex);
            Utils.showSnackbarShort(str("morphe_queue_manager_fetch_failed_add"));
        }
    }

    /**
     * Injection point.
     * <p>
     * Native watch dispatch reads this flag before constructing the playback descriptor.
     */
    public static Map<?, ?> prepareQueueStartContext(MessageLite endpoint, Map<?, ?> context) {
        if (endpoint == null || !AddToQueuePatch.isNativeQueueEnabled()) {
            return context;
        }
        QueueStart start = pendingQueueStart;
        try {
            var command = PlaylistQueueRenderer.NavigationEndpoint.parseFrom(endpoint.toByteArray());
            // A deliberate new watch supersedes Clear/close/reload Undo, even for
            // the same video. This hook runs on dispatch, not on prefetch.
            if (command.hasWatchEndpoint()) {
                if (playlistRequestToken instanceof PlaylistConversion) {
                    cancelPlaylistRequest();
                }
                pendingUndo = null;
                PendingReload reload = pendingReload;
                if (reload != null) {
                    var watch = command.getWatchEndpoint();
                    if (reload.opening && !reload.watchDispatched && watch.getPlaylistId().isEmpty()
                            && reload.before.currentEntry().videoId().equals(watch.getVideoId())) {
                        reload.watchDispatched = true;
                    } else {
                        pendingReload = null;
                    }
                }
            }

            if (convertedPlaylist != null && command.hasWatchEndpoint()
                    && !command.getWatchEndpoint().getPlaylistId().isEmpty()) {
                // This hook observes dispatch, not prefetch. An explicit playlist
                // navigation, even to the same video/list, supersedes conversion.
                releaseNativeQueue();
            }

            if (start == null || queue != null) {
                return context;
            }
            Map<?, ?> minimized = start.minimizedContext(endpoint, context);
            if (minimized != context) {
                OpenVideosFullscreenHookPatch.keepVideoMinimized(start.candidate().currentEntry().videoId());
            }

            return minimized;
        } catch (Exception ex) {
            Logger.printException(() -> "prepareQueueStartContext failure", ex);
            return context;
        }
    }

    private static byte[] currentQueueCommand(PlaylistQueue candidate) {
        // The navigation factory must not inherit the playing video's old list ID.
        // This describes navigation only; it is never loaded into the running player.
        return PlaylistQueueRenderer.NavigationEndpoint.newBuilder().setWatchEndpoint(
                PlaylistQueueRenderer.WatchEndpoint.newBuilder()
                        .setVideoId(candidate.currentEntry().videoId())).build().toByteArray();
    }

    private static boolean hasChangedItems(@Nullable PlaylistQueue currentQueue, PlaylistQueue candidate) {
        if (currentQueue == null || currentQueue.entries().size() != candidate.entries().size()) {
            return true;
        }
        // Equal video/title values can still be different occurrences of a
        // duplicated video. A shuffle must also move the native selection.
        for (int index = 0; index < candidate.entries().size(); index++) {
            if (currentQueue.entries().get(index) != candidate.entries().get(index)) {
                return true;
            }
        }
        return false;
    }

    private static boolean publish(PlaylistController controller, PlaylistQueue candidate, boolean reportFailure) {
        publishing = true;
        Object previousModel = controller.patch_getModel();
        Object acceptedModel = null;
        boolean committed = false;
        try {
            NativePlayback playback = playbackFor(controller);
            if (playback == null) {
                if (reportFailure) {
                    Utils.showSnackbarShort(str("morphe_native_playlist_queue_unavailable"));
                }
                return false;
            }

            byte[] panel = renderer(candidate);
            acceptedModel = controller.patch_updatePanel(panel);
            if (acceptedModel == null) {
                if (reportFailure) {
                    Utils.showSnackbarShort(str("morphe_native_playlist_queue_unavailable"));
                }
                return false;
            }

            PlaylistQueue currentQueue = queue;
            boolean changedItems = hasChangedItems(currentQueue, candidate);
            boolean restoringQueue = currentQueue != null && !playback.patch_isLocalQueue();
            if (!playback.patch_isLocalQueue() || changedItems) {
                if (!playback.patch_attachQueue(panel, currentQueueCommand(candidate))) {
                    controller.patch_restorePanel(acceptedModel, previousModel);
                    if (reportFailure) {
                        Utils.showSnackbarShort(str("morphe_native_playlist_queue_unavailable"));
                    }
                    return false;
                }
                if (restoringQueue) {
                    playback.patch_restoreQueueRepeat(candidate.repeatMode());
                }
            } else {
                playback.patch_updateSnapshot(panel);
            }
            nativePlaybackRef = new WeakReference<>(playback);

            // The native sequencer, including its inherited Loop mode, is authoritative.
            candidate = candidate.withRepeatMode(playback.patch_getRepeatMode());
            queue = candidate;
            pendingReload = null;
            if (changedItems) {
                pendingUndo = null;
            }
            publishedModel = acceptedModel;
            selectionNeedsPublishing = false;

            // From here the panel, playback backend and local snapshot agree.
            // A presentation refresh cannot roll back only one of those owners.
            committed = true;
            controller.patch_markQueueRows();
            refreshRepeatHeaders();
            refreshPlayerControls(controller.patch_getNavigator());
            QueueFullscreenActions.refresh();
            return true;
        } catch (Exception ex) {
            if (committed) {
                Logger.printException(() -> "Could not refresh native playlist queue controls", ex);
                return true;
            }

            if (acceptedModel != null && controller.patch_getModel() == acceptedModel) {
                controller.patch_restorePanel(acceptedModel, previousModel);
            }

            Logger.printException(() -> "Could not display native playlist queue", ex);
            if (reportFailure) {
                Utils.showSnackbarShort(str("morphe_native_playlist_queue_unavailable"));
            }
            return false;
        } finally {
            publishing = false;
        }
    }

    private static void releasePanel() {
        cancelPlaylistAddition();
        cancelPlaylistRequest();
        pendingMixChoice = null;
        pendingMixAddition = null;
        pendingReload = null;
        pendingUndo = null;
        clearPendingQueueStart();
        OpenVideosFullscreenHookPatch.keepVideoMinimized(null);
        PlaylistController controller = controllerRef.get();
        Object expectedModel = publishedModel;
        Object restoreModel = originalModel;
        Object navigator = controller == null ? null : controller.patch_getNavigator();
        queue = null;
        nativePlaybackRef.clear();
        shortsSession.reset();
        shortsControllerRef.clear();
        dragSession = null;
        pendingSelection = null;
        originalModel = null;
        publishedModel = null;
        selectionNeedsPublishing = false;

        // A null baseline is valid when YouTube had no playlist before our display.
        if (controller != null && expectedModel != null) {
            try {
                controller.patch_restorePanel(expectedModel, restoreModel);
            } catch (Exception ex) {
                Logger.printException(() -> "Could not restore native playlist panel", ex);
            }
        }

        refreshPlayerControls(navigator);
        QueueFullscreenActions.refresh();
    }

    static boolean ownsFullscreenPlaylist() {
        PlaylistController controller = controllerRef.get();
        NativePlayback playback = nativePlaybackRef.get();

        // Model/backend ownership survives a hidden watch screen. YouTube's native
        // quick-actions controller, rather than this binding, decides visibility.
        return AddToQueuePatch.isNativeQueueEnabled() && queue != null && publishedModel != null && controller != null
                && controller.patch_getModel() == publishedModel
                && playback != null && playback.patch_isLocalQueue();
    }

    private static PlaylistQueueRenderer.Menu playlistMenu(PlaylistQueue source) {
        List<String> videoIds = new ArrayList<>();
        for (PlaylistQueue.Entry entry : source.entries()) {
            videoIds.add(entry.videoId());
        }
        return PlaylistQueueRenderer.Menu.newBuilder().setMenuRenderer(
                        PlaylistQueueRenderer.MenuRenderer.newBuilder()
                                // Only an activated, currently owned header may attach a batch selection.
                                .addItems(serviceMenuItem(str("playlist_save"), YTIconType.BOOKMARK_BORDER,
                                        QueueSaveActions.openPicker(videoIds)))
                                .addItems(serviceMenuItem(str("morphe_native_playlist_queue_clear"), YTIconType.DELETE,
                                        PlaylistQueueRenderer.NavigationEndpoint.newBuilder().setHideEnclosingAction(
                                                PlaylistQueueRenderer.HideEnclosingAction.newBuilder().setHack(true)).build()))
                                .setAccessibility(PlaylistQueueRenderer.Accessibility.newBuilder().setAccessibilityData(
                                        PlaylistQueueRenderer.AccessibilityLabel.newBuilder()
                                                .setLabel(str("accessibility_overflow_menu")))))
                .build();
    }

    private static PlaylistQueueRenderer.Menu rowMenu(PlaylistQueue source, int index) {
        PlaylistQueue.Entry entry = source.entries().get(index);
        String videoId = entry.videoId();
        var items = PlaylistQueueRenderer.MenuRenderer.newBuilder();
        items.addItems(PlaylistQueueRenderer.MenuItem.newBuilder().setMenuNavigationItemRenderer(
                PlaylistQueueRenderer.MenuNavigationItem.newBuilder()
                        .setText(PlaylistQueueRenderer.Text.newBuilder().setSimpleText(str("accessibility_save_to_playlists")))
                        .setIcon(Icon.newBuilder().setYtIconType(YTIconType.BOOKMARK_BORDER))
                        .setNavigationEndpoint(PlaylistQueueRenderer.NavigationEndpoint.newBuilder()
                                .setAddToPlaylistEndpoint(PlaylistQueueRenderer.AddToPlaylistEndpoint.newBuilder()
                                        .setVideoId(videoId)))));

        var download = PlaylistQueueRenderer.NavigationEndpoint.newBuilder().setOfflineVideoEndpoint(
                PlaylistQueueRenderer.OfflineVideoEndpoint.newBuilder().setVideoId(videoId)
                        .setAction(PlaylistQueueRenderer.OfflineVideoEndpoint.Action.INFER_AUTOMATICALLY)
                        .setOnAdd(PlaylistQueueRenderer.NavigationEndpoint.newBuilder()
                                .setGetDownloadActionCommand(PlaylistQueueRenderer.GetDownloadActionCommand.newBuilder()
                                        // Captured native GetDownloadActionCommand parameters for a row action.
                                        .setVideoId(videoId).setParams("CAIQAA%3D%3D"))));
        items.addItems(serviceMenuItem(str("download"), YTIconType.OFFLINE_DOWNLOAD, download.build()));

        String entity = Base64.encodeToString(
                PlaylistQueueRenderer.ShareEntity.newBuilder().setVideoId(videoId).build().toByteArray(), Base64.NO_WRAP);
        String escapedEntity = Uri.encode(entity);
        String sheetId = "native-playlist-queue-share-" + UUID.randomUUID();
        var request = PlaylistQueueRenderer.NavigationEndpoint.newBuilder().setShareEntityServiceEndpoint(
                PlaylistQueueRenderer.ShareEntityServiceEndpoint.newBuilder()
                        .setSerializedShareEntity(escapedEntity)
                        .setPanelType(PlaylistQueueRenderer.ShareEntityServiceEndpoint.PanelType.ACTION_SHEET)
                        .setSheetId(sheetId));

        // Native onShow runs after the named sheet is created. Its service response
        // populates that sheet; no extension layout or share-target list is needed.
        var share = PlaylistQueueRenderer.NavigationEndpoint.newBuilder().setElementsCommand(
                PlaylistQueueRenderer.ElementsCommand.newBuilder().setShowActionSheetCommand(
                        PlaylistQueueRenderer.ShowActionSheetCommand.newBuilder().setSheetId(sheetId)
                                .setOnShow(PlaylistQueueRenderer.ElementsCommand.newBuilder()
                                        .setInnertubeCommand(request))));
        items.addItems(serviceMenuItem(str("accessibility_share_video"), YTIconType.SHARE, share.build()));

        if (index != source.selectedIndex() && !videoId.equals(VideoInformation.getVideoId())) {
            var remove = PlaylistQueueRenderer.NavigationEndpoint.newBuilder().setHideEnclosingAction(
                    PlaylistQueueRenderer.HideEnclosingAction.newBuilder().setHack(true));
            items.addItems(serviceMenuItem(str("remove"), YTIconType.DELETE, remove.build()));
        }

        return PlaylistQueueRenderer.Menu.newBuilder().setMenuRenderer(items
                        .setAccessibility(PlaylistQueueRenderer.Accessibility.newBuilder().setAccessibilityData(
                                PlaylistQueueRenderer.AccessibilityLabel.newBuilder()
                                        .setLabel(str("accessibility_overflow_menu")))))
                .build();
    }

    private static PlaylistQueueRenderer.MenuItem serviceMenuItem(
            String label, YTIconType icon, PlaylistQueueRenderer.NavigationEndpoint endpoint) {
        return PlaylistQueueRenderer.MenuItem.newBuilder().setMenuServiceItemRenderer(
                PlaylistQueueRenderer.MenuServiceItem.newBuilder()
                        .setText(PlaylistQueueRenderer.Text.newBuilder().setSimpleText(label))
                        .setIcon(Icon.newBuilder().setYtIconType(icon))
                        .setServiceEndpoint(endpoint)).build();
    }

    private static byte[] renderer(PlaylistQueue source) {
        var panel = PlaylistQueueRenderer.Panel.newBuilder()
                .setTitle(str("morphe_queue_title"))
                .setSelectedIndex(source.selectedIndex()).setPlaylistId("").setVideoCount(source.totalCount())
                .setLocalSelectedIndex(source.selectedIndex())
                .setMenu(playlistMenu(source));
        var removeLabel = PlaylistQueueRenderer.Accessibility.newBuilder().setAccessibilityData(
                PlaylistQueueRenderer.AccessibilityLabel.newBuilder().setLabel(str("remove")));
        var removeEndpoint = PlaylistQueueRenderer.NavigationEndpoint.newBuilder().setHideEnclosingAction(
                PlaylistQueueRenderer.HideEnclosingAction.newBuilder().setHack(true));
        var swipeToRemove = PlaylistQueueRenderer.SwipeAction.newBuilder().setButtonRenderer(
                PlaylistQueueRenderer.SwipeButton.newBuilder()
                        .setStyle(PlaylistQueueRenderer.SwipeButton.Style.BLACK_FILLED)
                        .setSize(PlaylistQueueRenderer.SwipeButton.Size.DEFAULT).setIsDisabled(false)
                        .setIcon(Icon.newBuilder().setYtIconType(YTIconType.DELETE))
                        .setAccessibilityData(removeLabel).setServiceEndpoint(removeEndpoint)).build();
        for (int index = 0; index < source.entries().size(); index++) {
            PlaylistQueue.Entry entry = source.entries().get(index);
            VideoMetadata metadata = entry.metadata() == null ? metadataCache.get(entry.videoId()) : entry.metadata();
            String title = metadata == null ? entry.title() : metadata.title();
            var image = PlaylistQueueRenderer.Thumbnail.newBuilder()
                    .setUrl("https://i.ytimg.com/vi/" + entry.videoId() + "/hqdefault.jpg")
                    .setWidth(480).setHeight(360);
            var video = PlaylistQueueRenderer.Video.newBuilder()
                    .setVideoId(entry.videoId()).setSelected(index == source.selectedIndex()).setCanReorder(true)
                    .setMenu(rowMenu(source, index))
                    .setNavigationEndpoint(PlaylistQueueRenderer.NavigationEndpoint.newBuilder()
                            .setWatchEndpoint(PlaylistQueueRenderer.WatchEndpoint.newBuilder().setVideoId(entry.videoId())))
                    .setTitle(PlaylistQueueRenderer.Text.newBuilder().setSimpleText(
                            RestoreOriginalTitlesPatch.getTitle(entry.videoId(), title)))
                    .setMainAppStyle(PlaylistQueueRenderer.MainAppStyle.newBuilder()
                            .setValue(PlaylistQueueRenderer.MainAppStyle.Style.PROMINENT_THUMBNAIL))
                    .setThumbnails(PlaylistQueueRenderer.Thumbnails.newBuilder().addImages(image));
            if (metadata != null) {
                video.setShortBylineText(PlaylistQueueRenderer.Text.newBuilder().setSimpleText(metadata.channelName()))
                        .setVideoInfo(PlaylistQueueRenderer.Text.newBuilder().setSimpleText(metadata.videoInfo()))
                        .setLengthText(PlaylistQueueRenderer.Text.newBuilder().setSimpleText(metadata.duration()));
                if (metadata.lightColorPalette() != null) {
                    video.setLightColorPalette(metadata.lightColorPalette());
                }
                if (metadata.darkColorPalette() != null) {
                    video.setDarkColorPalette(metadata.darkColorPalette());
                }
            }

            if (index != source.selectedIndex()
                    && !entry.videoId().equals(VideoInformation.getVideoId())) {
                video.addSwipeButtons(swipeToRemove);
            }

            QueueRatingActions actions = ratingActions.get(entry.videoId());
            if (index == source.selectedIndex() && actions != null && entry.videoId().equals(VideoInformation.getVideoId())) {
                video.addAllActionButtons(actions.buttons(
                        str("offline_playlist_panel_like_button_accessibility_text"),
                        str("offline_playlist_panel_dislike_button_accessibility_text")));
            }

            panel.addItems(PlaylistQueueRenderer.Item.newBuilder().setVideo(video));
        }

        var unavailableVideosMessage = source.unavailableVideosMessage();
        if (unavailableVideosMessage != null) {
            panel.addItems(unavailableVideosMessage);
        }
        return panel.build().toByteArray();
    }
}
