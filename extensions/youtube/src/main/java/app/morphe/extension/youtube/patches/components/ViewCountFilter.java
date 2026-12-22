/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5227
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.components;

import static app.morphe.extension.shared.StringRef.str;

import androidx.annotation.Nullable;

import com.google.protobuf.WireFormat;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.components.BufferPhraseFilter;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.patches.components.StringFilterGroup;
import app.morphe.extension.youtube.innertube.ElementTexts.ComponentType;
import app.morphe.extension.youtube.innertube.ElementTexts.Element;
import app.morphe.extension.youtube.innertube.ElementTexts.ElementModel;
import app.morphe.extension.youtube.innertube.ElementTexts.ElementType;
import app.morphe.extension.youtube.innertube.ElementTexts.HorizontalShelfData;
import app.morphe.extension.youtube.innertube.ElementTexts.HorizontalShelfModel;
import app.morphe.extension.youtube.patches.FeedViewCountPatch;
import app.morphe.extension.youtube.patches.utils.CompactNumbers;
import app.morphe.extension.youtube.patches.utils.FeedVideoCardsPatch;
import app.morphe.extension.youtube.patches.utils.ProtoNode;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Hides the videos and Shorts of the home feed, the search results and the Subscriptions feed
 * that have fewer or more views than set.
 * <p>
 * The view count is the shortened view count of the metadata of the element of a video, such as
 * "4.7M", which is the same in every layout and is kept when the view count is not shown.
 * A shortened count is rounded, so 1.2K is 1200 views. Live streams show their viewers instead,
 * so they are not hidden.
 */
@SuppressWarnings("unused")
public final class ViewCountFilter extends BufferPhraseFilter {

    /**
     * Field numbers of the shortened view count inside the metadata of the video, such as "4.7M".
     */
    private static final int[] SHORTENED_VIEW_COUNT_PATH = {FeedViewCountPatch.METADATA_FIELD, 2, 1, 1};

    /**
     * Tag of the metadata of the video. The filter is called for every component of a card,
     * so the elements without it are not parsed.
     */
    private static final byte[] METADATA_TAG = encodeMetadataTag();

    private static final String HORIZONTAL_SHELF_TEMPLATE = "horizontal_shelf.e";

    /**
     * Field number of an item of a horizontal shelf of a feed inside the data of the shelf, such as a video.
     * The items of the shelves of the search results are {@link HorizontalShelfData#ITEMS_FIELD_NUMBER}.
     */
    private static final int HORIZONTAL_SHELF_FEED_ITEM_FIELD = 9;

    private static final int[] HORIZONTAL_SHELF_FEED_ITEM_PATH = horizontalShelfItemPath(
            HORIZONTAL_SHELF_FEED_ITEM_FIELD);

    private static final int[] HORIZONTAL_SHELF_SEARCH_ITEM_PATH = horizontalShelfItemPath(
            HorizontalShelfData.ITEMS_FIELD_NUMBER);

    @Nullable
    private static volatile ViewCountFilter instance;

    private static int[] horizontalShelfItemPath(int itemField) {
        return new int[]{Element.TYPE_FIELD_NUMBER, ElementType.COMPONENTTYPE_FIELD_NUMBER,
                ComponentType.MODEL_FIELD_NUMBER, ElementModel.HORIZONTALSHELFMODEL_FIELD_NUMBER,
                HorizontalShelfModel.DATA_FIELD_NUMBER, itemField};
    }

    private static byte[] encodeMetadataTag() {
        try {
            return ProtoNode.encode(output -> output.writeTag(
                    FeedViewCountPatch.METADATA_FIELD, WireFormat.WIRETYPE_LENGTH_DELIMITED));
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    public ViewCountFilter() {
        instance = this;
    }

    /**
     * Injection point.
     * <p>
     * The Shorts of the grids of Shorts (shorts_video_cell.e) are hidden here, so their list items are removed
     * when they are created. When the Litho filter hides a Short, RenderNext has already laid out the grid,
     * and the Short leaves an empty cell.
     * <p>
     * The videos of the horizontal shelves (horizontal_shelf.e) are removed from the shelf here,
     * as RenderNext draws the shelf and its videos as one element.
     */
    public static byte[] onElementLoaded(byte[] bytes) {
        ViewCountFilter filter = instance;
        try {
            if (filter != null && filter.isHiddenShort(bytes)) {
                return KeywordContentFilter.EMPTY_BYTE_ARRAY;
            }
            if (filter != null && filter.isShelfInActiveFeed(bytes)) {
                return removeHiddenShelfVideos(bytes);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onElementLoaded failure", ex);
        }

        return bytes;
    }

    private boolean isHiddenShort(byte[] bytes) {
        return FeedVideoCardsPatch.getElementText(bytes).contains(KeywordContentFilter.SHORTS_CELL_TEMPLATE)
                && isActiveForFeedContext(null)
                && isElementFiltered(bytes, KeywordContentFilter.SHORTS_CELL_TEMPLATE, startsWithFilter);
    }

    private boolean isShelfInActiveFeed(byte[] bytes) {
        return FeedVideoCardsPatch.getElementText(bytes).contains(HORIZONTAL_SHELF_TEMPLATE)
                && isActiveForFeedContext(null);
    }

    /**
     * @return The bytes of the shelf without its videos that have fewer or more views than set,
     *         or no bytes if every video of the shelf is hidden.
     */
    private static byte[] removeHiddenShelfVideos(byte[] bytes) throws IOException {
        final long minimum = Settings.HIDE_VIDEOS_BY_VIEWS_MINIMUM.get();
        final long maximum = Settings.HIDE_VIDEOS_BY_VIEWS_MAXIMUM.get();
        if ((minimum <= 0 && maximum <= 0) || !FeedVideoCardsPatch.contains(bytes, METADATA_TAG)) {
            return bytes;
        }

        List<ProtoNode> root = ProtoNode.parse(bytes);
        if (root == null) {
            return bytes;
        }

        List<ProtoNode> videos = ProtoNode.findMessages(root, HORIZONTAL_SHELF_FEED_ITEM_PATH);
        videos.addAll(ProtoNode.findMessages(root, HORIZONTAL_SHELF_SEARCH_ITEM_PATH));
        List<ProtoNode> hiddenVideos = findHiddenVideos(videos, minimum, maximum);
        if (hiddenVideos.isEmpty()) {
            return bytes;
        }
        if (hiddenVideos.size() == videos.size()) {
            Logger.printDebug(() -> "Removed horizontal shelf");
            return KeywordContentFilter.EMPTY_BYTE_ARRAY;
        }

        for (ProtoNode video : hiddenVideos) {
            video.remove();
        }
        Logger.printDebug(() -> "Removed " + hiddenVideos.size() + " videos of a horizontal shelf");
        return ProtoNode.write(root);
    }

    private static List<ProtoNode> findHiddenVideos(List<ProtoNode> videos, long minimum, long maximum) {
        List<ProtoNode> hiddenVideos = new ArrayList<>();
        for (ProtoNode video : videos) {
            if (getHiddenViewCount(video.children, minimum, maximum) != null) {
                hiddenVideos.add(video);
            }
        }
        return hiddenVideos;
    }

    @Override
    protected void reparseIfNeeded() {
        // Nothing to parse. The settings are read for each video.
    }

    @Override
    protected boolean isActiveForFeedContext(@Nullable ContextInterface contextInterface) {
        return KeywordContentFilter.isActiveForFeedContext(contextInterface, Settings.HIDE_VIDEOS_BY_VIEWS_HOME,
                Settings.HIDE_VIDEOS_BY_VIEWS_SEARCH, Settings.HIDE_VIDEOS_BY_VIEWS_SUBSCRIPTIONS);
    }

    @Override
    @Nullable
    protected String matchBuffer(byte[] buffer, CharSequence path, StringFilterGroup matchedGroup,
                                 @Nullable ContextInterface contextInterface) {
        final long minimum = Settings.HIDE_VIDEOS_BY_VIEWS_MINIMUM.get();
        final long maximum = Settings.HIDE_VIDEOS_BY_VIEWS_MAXIMUM.get();
        if (minimum <= 0 && maximum <= 0) {
            return null;
        }

        if (!FeedVideoCardsPatch.contains(buffer, METADATA_TAG)) {
            return null;
        }

        try {
            List<ProtoNode> root = ProtoNode.parse(buffer);
            if (root == null) {
                return null;
            }

            return getHiddenViewCount(root, minimum, maximum);
        } catch (Exception ex) {
            Logger.printException(() -> "matchBuffer failure", ex);
            return null;
        }
    }

    /**
     * @return The view count of the video, if it has fewer or more views than set.
     */
    @Nullable
    private static String getHiddenViewCount(List<ProtoNode> video, long minimum, long maximum) {
        String viewCountText = null;
        for (ProtoNode node : ProtoNode.textNodes(video)) {
            String text = node.getText();
            if (FeedVideoCardsPatch.isLiveIconText(text)) {
                return null;
            }
            if (viewCountText == null && node.pathEndsWith(SHORTENED_VIEW_COUNT_PATH)) {
                viewCountText = text;
            }
        }
        if (viewCountText == null) {
            return null;
        }

        Long views = CompactNumbers.parse(viewCountText, Locale.getDefault());
        if (views == null) {
            String text = viewCountText;
            Logger.printDebug(() -> "Unknown view count: " + text);
            return null;
        }

        if ((minimum > 0 && views < minimum) || (maximum > 0 && views > maximum)) {
            return viewCountText;
        }
        return null;
    }

    @Override
    protected void onBroadFilterDetected(@Nullable String matched) {
        Utils.showSnackbarLong(str("morphe_hide_videos_by_views_toast_broad"));
    }
}
