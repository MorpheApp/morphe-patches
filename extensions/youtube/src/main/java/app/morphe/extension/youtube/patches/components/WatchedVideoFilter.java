/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5697
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.components;

import androidx.annotation.Nullable;

import com.google.protobuf.InvalidProtocolBufferException;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.StringTrieSearch;
import app.morphe.extension.shared.patches.components.BufferAsciiStrings;
import app.morphe.extension.shared.patches.components.ByteArrayFilterGroup;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.patches.components.Filter;
import app.morphe.extension.shared.patches.components.StringFilterGroup;
import app.morphe.extension.youtube.innertube.WatchProgress.Element;
import app.morphe.extension.youtube.innertube.WatchProgress.ElementModel;
import app.morphe.extension.youtube.innertube.WatchProgress.LockupViewModel;
import app.morphe.extension.youtube.innertube.WatchProgress.ThumbnailOverlay;
import app.morphe.extension.youtube.innertube.WatchProgress.VideoThumbnail;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.ChannelIds;
import app.morphe.extension.youtube.shared.NavigationBar;
import app.morphe.extension.youtube.shared.NavigationBar.NavigationButton;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.shared.ShortsPlayerState;

/**
 * Hides the videos that are watched to the set percentage, using the watch progress
 * that YouTube draws in the thumbnail.
 * <p>
 * The feeds and the search results are filtered by their Litho paths. The rows of the channel pages
 * (compact_video.e and grid_video_wrapper.e) do not have the video in the buffer of their path,
 * so they are filtered by their element when it is loaded.
 */
@SuppressWarnings("unused")
public final class WatchedVideoFilter extends Filter {

    public enum Screen {
        HOME,
        SUBSCRIPTIONS,
        SEARCH,
        CHANNEL,
        /**
         * Videos below the player, or next to it with the tablet layout.
         */
        RELATED
    }

    private static final String HOME_BROWSE_ID = "FEwhat_to_watch";
    private static final String SUBSCRIPTIONS_BROWSE_ID = "FEsubscriptions";

    private static final byte[] EMPTY_ELEMENT = new byte[0];

    /**
     * The tracking params of a related video have the feature 'related' (field 6, length 7).
     * The player state can't be used instead, as the page behind the player can load its videos while
     * the player is open, and the related videos can load while the player is still opening.
     */
    private static final byte[] RELATED_VIDEO_FEATURE = {(6 << 3) | 2, 7, 'r', 'e', 'l', 'a', 't', 'e', 'd'};

    private final ByteArrayFilterGroup relatedVideoBuffer = new ByteArrayFilterGroup(null, RELATED_VIDEO_FEATURE);

    /**
     * Components of the videos, whose paths start with the path of the video.
     */
    private final StringTrieSearch exceptions = new StringTrieSearch(
            "metadata.e",
            "thumbnail.e",
            "avatar.e",
            "overflow_button.e"
    );

    public WatchedVideoFilter() {
        addPathCallbacks(
                new StringFilterGroup(
                        Settings.HIDE_WATCHED_VIDEOS,
                        "video_with_context.e",
                        "video_lockup_with_attachment.e",
                        "lockup.e"
                )
        );
    }

    @Override
    public boolean isFiltered(ContextInterface contextInterface, String identifier, String accessibility,
                              CharSequence path, byte[] buffer, BufferAsciiStrings asciiStrings,
                              StringFilterGroup matchedGroup, FilterContentType contentType, int contentIndex) {
        if (contentIndex != 0 || exceptions.matches(path)) {
            return false;
        }
        final boolean isRelatedVideo = relatedVideoBuffer.check(buffer).isFiltered();
        if (!isEnabledOn(isRelatedVideo ? Screen.RELATED : getCurrentScreen(contextInterface))) {
            return false;
        }

        try {
            final float progress = getProgress(Element.parseFrom(buffer));
            if (isRelatedVideo) {
                Logger.printDebug(() -> "Related video has watch progress: " + progress);
            }
            return isWatched(progress, Settings.WATCHED_VIDEO_PERCENTAGE.get());
        } catch (InvalidProtocolBufferException ex) {
            Logger.printException(() -> "isFiltered failure", ex);
            return false;
        }
    }

    /**
     * Injection point.
     * Called when an element is loaded.
     *
     * @return An empty element to hide a watched video of a channel page, otherwise the element.
     */
    public static byte[] filterElement(byte[] bytes) {
        if (!Settings.HIDE_WATCHED_VIDEOS.get() || !Settings.UNWATCHED_VIDEOS_CHANNELS.get()
                || getCurrentScreen(null) != Screen.CHANNEL) {
            return bytes;
        }

        try {
            return isWatched(getProgress(Element.parseFrom(bytes)), Settings.WATCHED_VIDEO_PERCENTAGE.get())
                    ? EMPTY_ELEMENT
                    : bytes;
        } catch (Exception ex) {
            Logger.printException(() -> "filterElement failure", ex);
            return bytes;
        }
    }

    /**
     * @param contextInterface Context of the Litho element, or null if not filtering an element.
     * @return The screen that is shown, or null if it is none of the screens that can be filtered.
     */
    @Nullable
    public static Screen getCurrentScreen(@Nullable ContextInterface contextInterface) {
        // The player can be open over any page. The videos below it are found by their buffer.
        if (PlayerType.getCurrent().isMaximizedOrFullscreen() || ShortsPlayerState.isOpen()) {
            return null;
        }

        return getCurrentPage(contextInterface);
    }

    /**
     * Same as {@link #getCurrentScreen(ContextInterface)}, but the player and the Shorts player
     * don't matter: the page behind them can still load its elements.
     */
    @Nullable
    static Screen getCurrentPage(@Nullable ContextInterface contextInterface) {
        String browseId = LayoutComponentsFilter.browseId;
        final boolean subscriptionsTab = HOME_BROWSE_ID.equals(browseId)
                && (contextInterface == null
                ? NavigationButton.getSelectedNavigationButton()
                : NavigationButton.getSelectedNavigationButton(contextInterface)) == NavigationButton.SUBSCRIPTIONS;
        return resolveScreen(browseId, NavigationBar.isSearchBarActive(), subscriptionsTab);
    }

    /**
     * @param browseId         Browse id of the page that was opened last.
     * @param searching        If the search results are shown, which can be behind a page opened from them.
     * @param subscriptionsTab If the Subscriptions tab is selected while the browse id is of the home feed.
     */
    @Nullable
    static Screen resolveScreen(String browseId, boolean searching, boolean subscriptionsTab) {
        if (ChannelIds.isChannelId(browseId)) {
            return Screen.CHANNEL;
        }
        if (searching && browseId.isEmpty()) {
            return Screen.SEARCH;
        }
        if (SUBSCRIPTIONS_BROWSE_ID.equals(browseId) || subscriptionsTab) {
            return Screen.SUBSCRIPTIONS;
        }
        return HOME_BROWSE_ID.equals(browseId)
                ? Screen.HOME
                : null;
    }

    public static boolean isEnabledOn(@Nullable Screen screen) {
        if (screen == null) {
            return false;
        }
        return switch (screen) {
            case HOME -> Settings.UNWATCHED_VIDEOS_HOME.get();
            case SUBSCRIPTIONS -> Settings.UNWATCHED_VIDEOS_SUBSCRIPTIONS.get();
            case SEARCH -> Settings.UNWATCHED_VIDEOS_SEARCH.get();
            case CHANNEL -> Settings.UNWATCHED_VIDEOS_CHANNELS.get();
            case RELATED -> Settings.UNWATCHED_VIDEOS_RELATED.get();
        };
    }

    /**
     * @return The id of the channel whose page is shown, or an empty string if no channel page is shown.
     */
    public static String getCurrentChannelId() {
        String browseId = LayoutComponentsFilter.browseId;
        return ChannelIds.isChannelId(browseId)
                ? browseId
                : "";
    }

    /**
     * @param progress   Watched fraction, from 0 to 1. Zero if unknown.
     * @param percentage Watched percentage from which a video is hidden.
     */
    static boolean isWatched(float progress, int percentage) {
        return progress > 0 && progress >= percentage / 100f;
    }

    /**
     * @return The watched fraction of a video, or 0 if unknown or the element is not a video.
     */
    static float getProgress(Element element) {
        ElementModel model = element.getType().getComponentType().getModel();
        if (model.hasVideoWithContextModel()) {
            return getProgress(model.getVideoWithContextModel().getData().getVideoData().getThumbnail());
        }
        if (model.hasLockupModel()) {
            return getProgress(model.getLockupModel().getViewModel().getLockupViewModel());
        }
        if (model.hasCompactVideoModel()) {
            return getProgress(model.getCompactVideoModel().getData().getVideoData().getThumbnail());
        }
        if (model.hasGridVideoModel()) {
            return getProgress(model.getGridVideoModel().getData().getThumbnail());
        }
        return 0;
    }

    private static float getProgress(VideoThumbnail thumbnail) {
        return thumbnail.getIsPlaylist() || thumbnail.getIsMix()
                ? 0
                : thumbnail.getProgress();
    }

    /**
     * Playlists and mixes have another thumbnail view model, so they have no progress here.
     */
    private static float getProgress(LockupViewModel card) {
        for (ThumbnailOverlay overlay : card.getContentImage().getThumbnailViewModel().getOverlaysList()) {
            if (overlay.hasThumbnailElementOverlay()) {
                // Progress bar that Feed card layout draws over the thumbnail of a classic video
                // converted to a card. It has the watched fraction of the classic layout.
                final float fraction = overlay.getThumbnailElementOverlay().getElement().getType()
                        .getComponentType().getModel().getLockupModel().getViewModel()
                        .getThumbnailBottomOverlayViewModel().getProgressBar()
                        .getThumbnailOverlayProgressBarViewModel().getProgress();
                if (fraction > 0) {
                    return fraction;
                }
            } else {
                // The cards have the watched percentage.
                final float percentage = overlay.getThumbnailBottomOverlayViewModel().getProgressBar()
                        .getThumbnailOverlayProgressBarViewModel().getProgress();
                if (percentage > 0) {
                    return percentage / 100;
                }
            }
        }
        return 0;
    }
}
