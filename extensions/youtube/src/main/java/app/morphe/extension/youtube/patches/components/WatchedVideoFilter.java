/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5697
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.components;

import androidx.annotation.Nullable;

import com.google.protobuf.InvalidProtocolBufferException;

import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.StringTrieSearch;
import app.morphe.extension.shared.patches.components.BufferAsciiStrings;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.patches.components.Filter;
import app.morphe.extension.shared.patches.components.StringFilterGroup;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.Element;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ElementModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ThumbnailOverlay;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoThumbnail;
import app.morphe.extension.youtube.patches.UnwatchedChannelButton;
import app.morphe.extension.youtube.patches.utils.ProtoNode;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.NavigationBar;
import app.morphe.extension.youtube.shared.NavigationBar.NavigationButton;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.shared.ShortsPlayerState;

/** Hides video cards using the watch progress already supplied by YouTube. */
@SuppressWarnings("unused")
public final class WatchedVideoFilter extends Filter {
    public enum Screen {
        HOME, SUBSCRIPTIONS, SEARCH, CHANNEL
    }

    private static final int CHANNEL_ID_LENGTH = 24;
    private static final String HOME_BROWSE_ID = "FEwhat_to_watch";
    private static final String SUBSCRIPTIONS_BROWSE_ID = "FEsubscriptions";
    private static final byte[] HIDDEN_ELEMENT = new byte[0];

    private final StringTrieSearch exceptions = new StringTrieSearch(
            "metadata.e", "thumbnail.e", "avatar.e", "overflow_button.e");
    private final StringFilterGroup channelFilterBar = new StringFilterGroup(Settings.UNWATCHED_VIDEOS_BUTTON,
            "chip_bar", "chips_shelf");

    public WatchedVideoFilter() {
        addPathCallbacks(new StringFilterGroup(Settings.HIDE_WATCHED_VIDEOS,
                "home_video_with_context.e", "search_video_with_context.e", "video_with_context.e",
                "video_lockup_with_attachment.e", "compact_video.e", "lockup.e",
                "grid_video_wrapper.e", "grid_video.e"), channelFilterBar);
    }

    /** Channel rows can bypass the path callbacks, so also filter their original element bytes. */
    public static byte[] filterElement(byte[] bytes) {
        if (!Settings.HIDE_WATCHED_VIDEOS.get() || !Settings.UNWATCHED_VIDEOS_CHANNELS.get()
                || getCurrentScreen(null) != Screen.CHANNEL) return bytes;
        try {
            final float elementProgress = getProgress(Element.parseFrom(bytes));
            return isWatched(elementProgress, Settings.WATCHED_VIDEO_PERCENTAGE.get()) ? HIDDEN_ELEMENT : bytes;
        } catch (Exception ex) {
            Logger.printException(() -> "WatchedVideoFilter.filterElement failure", ex);
            return bytes;
        }
    }

    @Override
    public boolean isFiltered(ContextInterface contextInterface, String identifier, String accessibility,
                              CharSequence path, byte[] buffer, BufferAsciiStrings asciiStrings,
                              StringFilterGroup matchedGroup, FilterContentType contentType, int contentIndex) {
        if (matchedGroup == channelFilterBar) {
            UnwatchedChannelButton.onFilterBarLoaded(buffer);
            return false;
        }
        if (!Settings.HIDE_WATCHED_VIDEOS.get() || contentIndex != 0 || exceptions.matches(path)
                || !isEnabledOn(getCurrentScreen(contextInterface))) {
            return false;
        }
        try {
            return isWatched(getProgress(Element.parseFrom(buffer)), Settings.WATCHED_VIDEO_PERCENTAGE.get());
        } catch (InvalidProtocolBufferException ex) {
            Logger.printException(() -> "WatchedVideoFilter.isFiltered failure", ex);
            return false;
        }
    }

    @Nullable
    public static Screen getCurrentScreen(@Nullable ContextInterface contextInterface) {
        if (PlayerType.getCurrent().isMaximizedOrFullscreen() || ShortsPlayerState.isOpen()) {
            return null;
        }
        String browseId = LayoutComponentsFilter.browseId;
        final boolean searching = NavigationBar.isSearchBarActive();
        NavigationButton navigation = null;
        if (HOME_BROWSE_ID.equals(browseId)) {
            navigation = contextInterface == null ? NavigationButton.getSelectedNavigationButton()
                    : NavigationButton.getSelectedNavigationButton(contextInterface);
        }
        return resolveScreen(browseId, searching, navigation == NavigationButton.SUBSCRIPTIONS);
    }

    @Nullable
    static Screen resolveScreen(String browseId, boolean searching, boolean subscriptionsTab) {
        if (browseId.length() == CHANNEL_ID_LENGTH && browseId.startsWith("UC")) {
            return Screen.CHANNEL;
        }
        if (searching && browseId.isEmpty()) {
            return Screen.SEARCH;
        }
        if (SUBSCRIPTIONS_BROWSE_ID.equals(browseId)
                || (HOME_BROWSE_ID.equals(browseId) && subscriptionsTab)) {
            return Screen.SUBSCRIPTIONS;
        }
        return HOME_BROWSE_ID.equals(browseId) ? Screen.HOME : null;
    }

    public static boolean isEnabledOn(@Nullable Screen screen) {
        if (screen == null) return false;
        return switch (screen) {
            case HOME -> Settings.UNWATCHED_VIDEOS_HOME.get();
            case SUBSCRIPTIONS -> Settings.UNWATCHED_VIDEOS_SUBSCRIPTIONS.get();
            case SEARCH -> Settings.UNWATCHED_VIDEOS_SEARCH.get();
            case CHANNEL -> Settings.UNWATCHED_VIDEOS_CHANNELS.get();
        };
    }

    public static String getCurrentChannelId() {
        String id = LayoutComponentsFilter.browseId;
        return id.length() == CHANNEL_ID_LENGTH && id.startsWith("UC") ? id : "";
    }

    static boolean isWatched(float progress, int percentage) {
        return Float.isFinite(progress) && progress > 0 && progress <= 1
                && progress >= Math.max(1, Math.min(100, percentage)) / 100f;
    }

    static float getProgress(Element element) {
        ElementModel model = element.getType().getComponentType().getModel();
        if (model.hasVideoWithContextModel()) {
            var thumbnail = model.getVideoWithContextModel().getData().getVideoData().getThumbnail();
            return thumbnail.getIsPlaylist() || thumbnail.getIsMix() ? 0 : thumbnail.getProgress();
        }
        if (model.hasLockupModel()) {
            var image = model.getLockupModel().getViewModel().getLockupViewModel().getContentImage();
            if (!image.hasThumbnailViewModel()) return 0;
            for (ThumbnailOverlay overlay : image.getThumbnailViewModel().getOverlaysList()) {
                var bottom = overlay.hasThumbnailElementOverlay()
                        ? overlay.getThumbnailElementOverlay().getElement().getType().getComponentType()
                                .getModel().getLockupModel().getViewModel().getThumbnailBottomOverlayViewModel()
                        : overlay.getThumbnailBottomOverlayViewModel();
                final float progress = bottom.getProgressBar().getThumbnailOverlayProgressBarViewModel().getProgress();
                if (Float.isFinite(progress) && progress > 0 && progress <= 1) return progress;
            }
            return 0;
        }
        final float compactProgress = getCompactProgress(model.toByteArray());
        if (compactProgress > 0) return compactProgress;
        String uri = element.getType().getComponentType().getTemplateConfig().getUriTemplateConfig().getUri();
        if (isCompactVideoTemplate(uri)) {
            ThumbnailProgress thumbnail = new ThumbnailProgress();
            collectThumbnails(ProtoNode.parse(model.toByteArray()), thumbnail);
            if (!thumbnail.ambiguous && !thumbnail.collection) return thumbnail.progress;
        }
        // Only unwrap a single card, never a shelf containing several videos.
        if (element.getChildrenCount() > 0) {
            return element.getChildrenCount() == 1 ? getProgress(element.getChildren(0)) : 0;
        }
        return 0;
    }

    private static boolean isCompactVideoTemplate(String uri) {
        return uri.contains("compact_video.eml") || uri.contains("grid_video_wrapper.eml")
                || uri.contains("grid_video.eml");
    }

    private static final class ThumbnailProgress {
        @Nullable String videoId;
        float progress;
        boolean ambiguous;
        boolean collection;
    }

    /** Inspect a single video's model, whose data wrapper can differ between channel templates. */
    private static void collectThumbnails(@Nullable List<ProtoNode> fields, ThumbnailProgress result) {
        if (fields == null || result.ambiguous) return;
        for (ProtoNode field : fields) {
            if (field.children == null) continue;
            ProtoNode imageField = ProtoNode.field(field.children, 1);
            if (imageField != null && imageField.decodeUtf8().contains("https://i.ytimg.com/vi")) {
                try {
                    VideoThumbnail thumbnail = VideoThumbnail.parseFrom(field.getPayload());
                    String image = thumbnail.getImage().toStringUtf8();
                    final int prefix = image.indexOf("https://i.ytimg.com/vi/");
                    final int webpPrefix = image.indexOf("https://i.ytimg.com/vi_webp/");
                    final int start = prefix >= 0 ? prefix + "https://i.ytimg.com/vi/".length()
                            : webpPrefix >= 0 ? webpPrefix + "https://i.ytimg.com/vi_webp/".length() : -1;
                    final int end = start < 0 ? -1 : image.indexOf('/', start);
                    if (end - start == 11) {
                        String id = image.substring(start, end);
                        if (result.videoId != null && !result.videoId.equals(id)) {
                            result.ambiguous = true;
                            return;
                        }
                        result.videoId = id;
                        result.collection |= thumbnail.getIsPlaylist() || thumbnail.getIsMix();
                        final float progress = thumbnail.getProgress();
                        if (Float.isFinite(progress) && progress > 0 && progress <= 1) {
                            result.progress = Math.max(result.progress, progress);
                        }
                    }
                } catch (InvalidProtocolBufferException ex) {
                    // Most nested messages are other model fields, not VideoThumbnail.
                    Logger.printDebug(() -> "Channel model field is not a thumbnail: " + ex);
                }
            }
            collectThumbnails(field.children, result);
        }
    }

    /**
     * Compact and grid models use a different wrapper around the same VideoData thumbnail.
     * Only inspect its data field, and require a video image URL before accepting progress.
     */
    static float getCompactProgress(byte[] model) {
        var fields = ProtoNode.parse(model);
        if (fields == null || fields.size() != 1) return 0;
        ProtoNode data = ProtoNode.field(fields.get(0).children, 1);
        ProtoNode thumbnailNode = data == null ? null : ProtoNode.field(data.children, 1);
        if (thumbnailNode == null) return 0;
        try {
            VideoThumbnail thumbnail = VideoThumbnail.parseFrom(thumbnailNode.getPayload());
            String image = thumbnail.getImage().toStringUtf8();
            if (image.contains("https://i.ytimg.com/vi/") || image.contains("https://i.ytimg.com/vi_webp/")) {
                return thumbnail.getIsPlaylist() || thumbnail.getIsMix() ? 0 : thumbnail.getProgress();
            }
        } catch (InvalidProtocolBufferException ex) {
            Logger.printDebug(() -> "Compact thumbnail has an unsupported schema: " + ex);
        }
        return 0;
    }
}
