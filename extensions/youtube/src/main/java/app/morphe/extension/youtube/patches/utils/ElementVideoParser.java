/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6470
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.utils;

import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.patches.BaseVideoInformation;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.Element;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ElementModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupViewModelHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoThumbnail;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoWithContextData;

/**
 * Finds the video and the kind of video in the bytes of an element.
 * Uses no views and no settings, so it can be used by unit tests.
 */
final class ElementVideoParser {

    static final Pattern THUMBNAIL_VIDEO_ID_PATTERN =
            Pattern.compile("/vi(?:_\\w+)?/([A-Za-z0-9_-]{11})/");

    /** Start of the path of the thumbnail urls, such as '/vi/', '/vi_webp/' and '/vi_lc/' (localized thumbnails). */
    static final String THUMBNAIL_PATH = "/vi";

    /**
     * Icon of the badge of a live video on its thumbnail, such as 'yt_outline_experimental_live_black_24'.
     * The live badge text depends on the language, and the avatar of a channel that is live
     * shows the same text on its other videos.
     */
    private static final Pattern LIVE_ICON_PATTERN = Pattern.compile("^yt_\\w+_live_\\w+$");

    /**
     * Duration of a video, such as 4:05 or 1:02:33. Music videos show an icon before it,
     * which can be a character of the same text.
     */
    private static final Pattern DURATION_PATTERN =
            Pattern.compile("(?:^|[^\\p{L}\\p{N}])\\d{1,2}(?:[:.]\\d{2}){1,2}$");
    private static final int MAX_DURATION_TEXT_LENGTH = 12;

    /** Duration of a Short, which is at most 3 minutes long. */
    private static final Pattern SHORTS_DURATION_PATTERN = Pattern.compile("[0-3]:[0-5][0-9]");
    private static final int SHORTS_DURATION_LENGTH = 4;
    /** Path of the title of a Short, from the data of the Short. */
    private static final int[] SHORTS_TITLE_PATH = {22, 1, 1};

    /** Field of the badges in the overlays of a thumbnail. */
    private static final int THUMBNAIL_BADGE_FIELD = 1128;
    private static final int LIVE_BADGE_STYLE = 2;

    /**
     * The bytes of the element last searched on each thread, and their string.
     */
    private static final ThreadLocal<Object[]> lastElementText = ThreadLocal.withInitial(() -> new Object[2]);

    /**
     * @param videoId     The video of the element, or null if the element does not show a single video.
     * @param hasDuration If the video has a duration, and is not a live video or a Short.
     * @param collection  If the element is known to be a mix, a playlist or a shelf.
     */
    private record ElementVideo(@Nullable String videoId, boolean hasDuration, boolean collection) {
    }

    private static final ElementVideo NO_VIDEO = new ElementVideo(null, false, false);
    private static final ElementVideo COLLECTION = new ElementVideo(null, false, true);

    /** Bytes of an element -> its video. The bytes are a buffer of the app that is not changed. */
    private static final Map<byte[], ElementVideo> elementVideos =
            Collections.synchronizedMap(new WeakHashMap<>());

    /** Bytes of an element -> its Shorts, see {@link #findShortsVideoIds(byte[])}. */
    private static final Map<byte[], List<String>> elementShortsVideoIds =
            Collections.synchronizedMap(new WeakHashMap<>());

    private static final Pattern SHORTS_ITEM_PATTERN =
            Pattern.compile(FeedVideoCardsPatch.SHORTS_ITEM_PREFIX + "([A-Za-z0-9_-]{11})$");

    /**
     * @param videoIdCounts Video id -> number of thumbnail urls, in the order they are found.
     * @param identifier    The first text with a template name, or null if none.
     */
    record Thumbnails(Map<String, Integer> videoIdCounts, @Nullable String identifier) {

        /**
         * @return The video of an element that shows a single video, or null if it shows none or many videos.
         */
        @Nullable
        String findSingleVideoId() {
            if (videoIdCounts.size() == 1) {
                return videoIdCounts.keySet().iterator().next();
            }
            if (videoIdCounts.size() != 2 || identifier == null
                    || !identifier.startsWith("video_lockup") || identifier.contains("shelf")) {
                return null;
            }
            // A video with an attachment that shows another thumbnail, such as the song
            // of a music video. The video shows its thumbnail in more sizes.
            String videoId = null;
            int best = 0;
            for (Map.Entry<String, Integer> entry : videoIdCounts.entrySet()) {
                if (entry.getValue() > best) {
                    best = entry.getValue();
                    videoId = entry.getKey();
                }
            }
            return videoId;
        }
    }

    private ElementVideoParser() {
    }

    static boolean hasThumbnailPath(byte[] bytes) {
        return getElementText(bytes).contains(THUMBNAIL_PATH);
    }

    static boolean contains(byte[] bytes, byte[] search) {
        return getElementText(bytes).contains(new String(search, StandardCharsets.ISO_8859_1));
    }

    /**
     * The element hooks search every element on the main thread, while the page loads. Every byte is
     * one character in ISO-8859-1, so the bytes include some bytes when the string of the bytes includes
     * their string, which is searched in native code. That is much faster than a loop that is not compiled
     * yet, as when the app starts. The bytes of an element are a buffer of the app that is not changed,
     * and the hooks are called one after another for it, so the string is made once for all of them.
     *
     * @return The bytes as a string with one character for each byte.
     */
    static String getElementText(byte[] bytes) {
        // Never null, as the thread local has an initial value.
        Object[] last = Objects.requireNonNull(lastElementText.get());
        if (last[0] != bytes) {
            last[1] = new String(bytes, StandardCharsets.ISO_8859_1);
            last[0] = bytes;
        }
        return (String) last[1];
    }

    /**
     * @return The start of the extension of the first template name in the text, or -1 if the text has none,
     *         see {@link FeedVideoCardsPatch#indexOfTemplateExtension(String, int)}.
     */
    static int indexOfTemplateExtension(String text, int start) {
        for (int index = text.indexOf(".e", start); index >= 0; index = text.indexOf(".e", index + 1)) {
            if (text.startsWith("ml", index + 2)) {
                return index;
            }
            int end = index + 2;
            while (end < text.length() && (text.charAt(end) == '-' || (end > index + 2
                    && Character.isLetterOrDigit(text.charAt(end))))) {
                end++;
            }
            if (end < text.length() && text.charAt(end) == '|') {
                return index;
            }
        }
        return -1;
    }

    static boolean hasTemplate(String text) {
        return indexOfTemplateExtension(text, 0) >= 0;
    }

    static boolean isLiveIconText(String text) {
        // Every text of a video is checked, so the pattern is used only for the texts that can match.
        return text.startsWith("yt_") && text.contains("_live_") && LIVE_ICON_PATTERN.matcher(text).matches();
    }

    static boolean isDurationText(String text) {
        final int length = text.length();
        if (length == 0 || length > MAX_DURATION_TEXT_LENGTH) {
            return false;
        }
        // The pattern is used only for the texts that can match. A duration ends with a digit,
        // which is 2 characters outside the BMP, or with a line break after it.
        final char last = text.charAt(length - 1);
        if (!Character.isDigit(last)) {
            final int type = Character.getType(last);
            if (type != Character.SURROGATE && type != Character.CONTROL
                    && type != Character.LINE_SEPARATOR && type != Character.PARAGRAPH_SEPARATOR) {
                return false;
            }
        }
        return DURATION_PATTERN.matcher(text).find();
    }

    static boolean hasLiveIcon(List<ProtoNode> textNodes) {
        for (ProtoNode node : textNodes) {
            if (isLiveIconText(node.getText())) {
                return true;
            }
        }
        return false;
    }

    static boolean hasShortsItem(List<ProtoNode> textNodes, String videoId) {
        for (ProtoNode node : textNodes) {
            String text = node.getText();
            // The Shorts filter of the subscriptions feed has 'subscriptions-' before the prefix.
            if (text.contains(FeedVideoCardsPatch.SHORTS_ITEM_PREFIX) && text.endsWith(videoId)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return The Shorts of an element, in the order they are shown, such as of a row of the Shorts grid of a channel.
     *         A row can have the Shorts of the next rows too, after its own.
     */
    static List<String> findShortsVideoIds(byte[] element) {
        return elementShortsVideoIds.computeIfAbsent(element, bytes -> {
            List<ProtoNode> root = getElementText(bytes).contains(FeedVideoCardsPatch.SHORTS_ITEM_PREFIX)
                    ? ProtoNode.parse(bytes)
                    : null;
            if (root == null) {
                return Collections.emptyList();
            }
            Set<String> videoIds = new LinkedHashSet<>();
            for (ProtoNode node : ProtoNode.textNodes(root)) {
                Matcher matcher = SHORTS_ITEM_PATTERN.matcher(node.getText());
                if (matcher.find()) {
                    videoIds.add(matcher.group(1));
                }
            }
            return new ArrayList<>(videoIds);
        });
    }

    static boolean hasDuration(List<ProtoNode> textNodes) {
        for (ProtoNode node : textNodes) {
            if (isDurationText(node.getText().trim())) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param textNodes The texts of a Short.
     * @return The duration of the Short, or null if its element does not include it.
     */
    @Nullable
    static String findShortsDuration(List<ProtoNode> textNodes) {
        String duration = null;
        for (ProtoNode node : textNodes) {
            String text = node.getText().trim();
            // Every text of the Short is checked, so the pattern is used only for the texts that can match.
            if (text.length() != SHORTS_DURATION_LENGTH || !SHORTS_DURATION_PATTERN.matcher(text).matches()) {
                continue;
            }
            // The title can look like a duration, or the texts have more than one time.
            if (node.pathEndsWith(SHORTS_TITLE_PATH) || (duration != null && !duration.equals(text))) {
                return null;
            }
            duration = text;
        }
        return duration;
    }

    /**
     * Finds the badges that a thumbnail shows in place of the duration, such as of a Short, a live video, a mix
     * or a playlist. Their text depends on the language, and only some of them show an icon beside it, so they are
     * known by the field of the element.
     *
     * @return The texts of the badges, and if they are the red badge of a live video.
     */
    static Map<String, Boolean> findBadgeLabels(List<ProtoNode> textNodes) {
        Map<String, Boolean> labels = new HashMap<>();
        for (ProtoNode node : textNodes) {
            ProtoNode badge = node.getParent();
            String text = node.getText().trim();
            if (badge == null || text.isEmpty() || isDurationText(text)) {
                continue;
            }
            final int field = node.getFieldNumber();
            final int styleField;
            if (badge.getFieldNumber() == THUMBNAIL_BADGE_FIELD) {
                if (field != 2) {
                    continue;
                }
                styleField = 3;
            } else {
                // The timestamp of a video, or the video count of a playlist.
                if (field != 2 && field != 6) {
                    continue;
                }
                // The message of the thumbnail starts with its image, which has the url.
                ProtoNode url = ProtoNode.field(ProtoNode.message(badge.children, 1, 1), 1);
                if (url == null || !url.isText() || !url.getText().contains(THUMBNAIL_PATH)) {
                    continue;
                }
                styleField = 4;
            }
            ProtoNode style = ProtoNode.field(badge.children, styleField);
            Long value = style == null ? null : style.getVarint();
            labels.put(text, value != null && value == LIVE_BADGE_STYLE);
        }
        return labels;
    }

    static Thumbnails findThumbnails(List<ProtoNode> textNodes) {
        Map<String, Integer> videoIdCounts = new LinkedHashMap<>();
        String identifier = null;
        for (ProtoNode node : textNodes) {
            String text = node.getText();
            if (identifier == null && hasTemplate(text)) {
                identifier = text;
            }
            if (!text.contains(THUMBNAIL_PATH)) {
                continue;
            }
            Matcher matcher = THUMBNAIL_VIDEO_ID_PATTERN.matcher(text);
            while (matcher.find()) {
                videoIdCounts.merge(matcher.group(1), 1, Integer::sum);
            }
        }
        return new Thumbnails(videoIdCounts, identifier);
    }

    /**
     * @param withDuration If only a video with a duration is returned, so never a live video or a Short.
     * @return The video of an element that shows a single video, or null if it shows something else,
     *         such as a mix, a playlist or a shelf.
     */
    @Nullable
    static String findVideoId(byte[] element, boolean withDuration) {
        ElementVideo video = getElementVideo(element);
        return withDuration && !video.hasDuration() ? null : video.videoId();
    }

    /**
     * @return If the element shows a mix, a playlist or a shelf (true), a single video (false),
     *         or is not parsed yet (null).
     */
    @Nullable
    static Boolean isCollection(byte[] element) {
        ElementVideo video = getElementVideo(element);
        if (video.collection) {
            return Boolean.TRUE;
        }
        return video.videoId != null ? Boolean.FALSE : null;
    }

    private static ElementVideo getElementVideo(byte[] element) {
        ElementVideo video = elementVideos.get(element);
        if (video == null) {
            video = parseVideo(element);
            elementVideos.put(element, video);
        }
        return video;
    }

    private static ElementVideo parseVideo(byte[] bytes) {
        if (!hasThumbnailPath(bytes)) {
            return NO_VIDEO;
        }
        try {
            ElementModel model = Element.parseFrom(bytes).getType().getComponentType().getModel();
            if (isCollection(model)) {
                return COLLECTION;
            }
            List<ProtoNode> root = ProtoNode.parse(bytes);
            if (root == null) {
                return NO_VIDEO;
            }
            List<ProtoNode> textNodes = ProtoNode.textNodes(root);

            // The id of the content is not set in every element.
            String videoId = model.getLockupModel().getViewModel().getLockupViewModel().getContentId();
            if (videoId.isEmpty()) {
                videoId = findThumbnails(textNodes).findSingleVideoId();
            }
            // The content of a playlist or a mix has the id of the playlist.
            if (!BaseVideoInformation.isVideoId(videoId)) {
                return NO_VIDEO;
            }
            final boolean isShort = model.hasShortsVideoCellModel() || model.hasShortsPivotItemModel()
                    || hasShortsItem(textNodes, videoId);
            return new ElementVideo(videoId, !isShort && !hasLiveIcon(textNodes) && hasDuration(textNodes), false);
        } catch (Exception ex) {
            Logger.printException(() -> "parseVideo failure", ex);
            return NO_VIDEO;
        }
    }

    /**
     * @return If the element is known to not be the card of a single video, such as a mix, a playlist,
     *         a shelf or a part of the player, which can have the thumbnail of a single video.
     */
    static boolean isCollection(ElementModel model) {
        if (model.hasCompactPlaylistModel() || model.hasHorizontalShelfModel()
                || model.hasShortsShelfModel() || model.hasShelfHeaderModel()) {
            return true;
        }
        if (model.hasLockupModel()) {
            LockupViewModelHolder holder = model.getLockupModel().getViewModel();
            LockupViewModel lockup = holder.getLockupViewModel();
            if (holder.hasReelPlayerOverlayViewModel() || holder.hasReelActionBarViewModel()
                    || holder.hasReelMetapanelViewModel()
                    || lockup.getContentImage().hasCollectionThumbnailViewModel()) {
                return true;
            }
            // New-UI video cards (lockup_css) embed compactify_video_action_bar.e.
            return holder.hasVideoActionBarViewModel()
                    && !BaseVideoInformation.isVideoId(lockup.getContentId());
        }
        if (model.hasVideoWithContextModel()) {
            VideoWithContextData data = model.getVideoWithContextModel().getData();
            VideoThumbnail thumbnail = data.getVideoData().getThumbnail();
            return thumbnail.getIsPlaylist() || thumbnail.getIsMix()
                    || !thumbnail.getVideoCountText().isEmpty() || data.getCollectionStack() != 0;
        }
        return !model.getGridVideoModel().getData().getThumbnail().getCollectionCountText().isEmpty();
    }
}
