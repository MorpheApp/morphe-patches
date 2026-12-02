/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5697
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.components;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.protobuf.ByteString;
import com.google.protobuf.InvalidProtocolBufferException;

import org.junit.Test;

import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ComponentType;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ContentImage;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.Element;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ElementModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ElementType;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupViewModelHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.TemplateConfig;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ThumbnailBottomOverlayViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ThumbnailElementOverlay;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ThumbnailOverlay;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ThumbnailOverlayProgressBar;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ThumbnailOverlayProgressBarViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ThumbnailViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.UriTemplateConfig;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoData;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoThumbnail;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoWithContextData;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoWithContextModel;
import app.morphe.extension.youtube.patches.components.WatchedVideoFilter.Screen;
import app.morphe.extension.youtube.patches.utils.ProtoNode;

public class WatchedVideoFilterTest {
    private static final int TEST_COMPACT_MODEL_FIELD = 199000001;
    private static final int GRID_VIDEO_MODEL_FIELD = 234662488;

    private static Element compact(int modelField, VideoThumbnail.Builder thumbnail) throws Exception {
        byte[] data = VideoData.newBuilder().setThumbnail(thumbnail).build().toByteArray();
        return element(ElementModel.parseFrom(ProtoNode.encodeMessage(modelField,
                ProtoNode.encodeMessage(1, data))).toBuilder());
    }
    private static Element element(ElementModel.Builder model) {
        return Element.newBuilder().setType(ElementType.newBuilder()
                .setComponentType(ComponentType.newBuilder().setModel(model))).build();
    }

    private static Element nestedCompact(String template, byte[] data) throws Exception {
        ElementModel model = ElementModel.parseFrom(ProtoNode.encodeMessage(TEST_COMPACT_MODEL_FIELD,
                ProtoNode.encodeMessage(25, ProtoNode.encodeMessage(17, data))));
        return Element.newBuilder().setType(ElementType.newBuilder().setComponentType(ComponentType.newBuilder()
                .setModel(model).setTemplateConfig(TemplateConfig.newBuilder().setUriTemplateConfig(
                        UriTemplateConfig.newBuilder().setUri(template))))).build();
    }

    @Test
    public void readsChannelThumbnailThroughDifferentDataWrappers() throws Exception {
        VideoThumbnail thumbnail = VideoThumbnail.newBuilder().setProgress(0.95f)
                .setImage(ByteString.copyFromUtf8("https://i.ytimg.com/vi/12345678901/hqdefault.jpg")).build();
        for (String template : new String[]{"compact_video.eml|hash", "grid_video_wrapper.eml|hash"}) {
            assertEquals(0.95f, WatchedVideoFilter.getProgress(nestedCompact(template,
                    ProtoNode.encodeMessage(1, thumbnail.toByteArray()))), 0);
        }
    }

    @Test
    public void doesNotSearchNestedWatchProgressInAnUnknownOrShelfTemplate() throws Exception {
        VideoThumbnail thumbnail = VideoThumbnail.newBuilder().setProgress(1)
                .setImage(ByteString.copyFromUtf8("https://i.ytimg.com/vi/12345678901/hqdefault.jpg")).build();
        for (String template : new String[]{"", "horizontal_shelf.eml|hash", "compact_playlist.eml|hash"}) {
            assertEquals(0, WatchedVideoFilter.getProgress(nestedCompact(template,
                    ProtoNode.encodeMessage(1, thumbnail.toByteArray()))), 0);
        }
    }

    @Test
    public void keepsAmbiguousCardsAndNestedCollections() throws Exception {
        VideoThumbnail first = VideoThumbnail.newBuilder().setProgress(1)
                .setImage(ByteString.copyFromUtf8("https://i.ytimg.com/vi/12345678901/hqdefault.jpg")).build();
        VideoThumbnail second = first.toBuilder().setProgress(0)
                .setImage(ByteString.copyFromUtf8("https://i.ytimg.com/vi/ABCDEFGHIJK/hqdefault.jpg")).build();
        assertEquals(0, WatchedVideoFilter.getProgress(nestedCompact("compact_video.eml|hash",
                ByteString.copyFrom(ProtoNode.encodeMessage(1, first.toByteArray()))
                        .concat(ByteString.copyFrom(ProtoNode.encodeMessage(2, second.toByteArray()))).toByteArray())), 0);
        assertEquals(0, WatchedVideoFilter.getProgress(nestedCompact("compact_video.eml|hash",
                ProtoNode.encodeMessage(1, first.toBuilder().setIsPlaylist(true).build().toByteArray()))), 0);
    }

    private static Element classic(VideoThumbnail.Builder thumbnail) {
        return element(ElementModel.newBuilder().setVideoWithContextModel(VideoWithContextModel.newBuilder()
                .setData(VideoWithContextData.newBuilder().setVideoData(VideoData.newBuilder()
                        .setThumbnail(thumbnail)))));
    }

    private static ThumbnailBottomOverlayViewModel.Builder progress(float value) {
        return ThumbnailBottomOverlayViewModel.newBuilder().setProgressBar(ThumbnailOverlayProgressBar.newBuilder()
                .setThumbnailOverlayProgressBarViewModel(ThumbnailOverlayProgressBarViewModel.newBuilder()
                        .setProgress(value)));
    }

    private static Element card(ThumbnailOverlay.Builder overlay) {
        return element(ElementModel.newBuilder().setLockupModel(LockupModel.newBuilder()
                .setViewModel(LockupViewModelHolder.newBuilder().setLockupViewModel(LockupViewModel.newBuilder()
                        .setContentImage(ContentImage.newBuilder().setThumbnailViewModel(
                                ThumbnailViewModel.newBuilder().addOverlays(overlay)))))));
    }

    @Test
    public void includesExactThresholdAndKeepsLowerProgress() {
        assertFalse(WatchedVideoFilter.isWatched(0.899f, 90));
        assertTrue(WatchedVideoFilter.isWatched(0.9f, 90));
        assertTrue(WatchedVideoFilter.isWatched(0.91f, 90));
        assertFalse(WatchedVideoFilter.isWatched(0.99f, 100));
        assertTrue(WatchedVideoFilter.isWatched(1, 100));
        assertTrue(WatchedVideoFilter.isWatched(0.01f, 1));
    }

    @Test
    public void neverHidesUnknownOrMalformedProgress() {
        for (float value : new float[]{0, -1, 1.01f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY}) {
            assertFalse(WatchedVideoFilter.isWatched(value, 1));
        }
        assertEquals(0, WatchedVideoFilter.getProgress(Element.getDefaultInstance()), 0);
        assertEquals(0, WatchedVideoFilter.getProgress(classic(VideoThumbnail.newBuilder())), 0);
    }

    @Test
    public void boundsImportedPercentage() {
        assertFalse(WatchedVideoFilter.isWatched(0, 0));
        assertFalse(WatchedVideoFilter.isWatched(0.001f, -1));
        assertTrue(WatchedVideoFilter.isWatched(0.01f, Integer.MIN_VALUE));
        assertFalse(WatchedVideoFilter.isWatched(0.99f, Integer.MAX_VALUE));
        assertTrue(WatchedVideoFilter.isWatched(1, Integer.MAX_VALUE));
    }

    @Test
    public void readsClassicProgressFromSerializedCard() throws Exception {
        Element original = classic(VideoThumbnail.newBuilder().setProgress(0.75f));
        assertEquals(0.75f, WatchedVideoFilter.getProgress(Element.parseFrom(original.toByteArray())), 0);
    }

    @Test
    public void keepsClassicCollectionsEvenWhenTheyCarryProgress() {
        assertEquals(0, WatchedVideoFilter.getProgress(classic(VideoThumbnail.newBuilder()
                .setProgress(1).setIsPlaylist(true))), 0);
        assertEquals(0, WatchedVideoFilter.getProgress(classic(VideoThumbnail.newBuilder()
                .setProgress(1).setIsMix(true))), 0);
    }

    @Test
    public void readsCompactChannelRowsAndGridThumbnails() throws Exception {
        for (int field : new int[]{TEST_COMPACT_MODEL_FIELD, GRID_VIDEO_MODEL_FIELD}) {
            Element row = compact(field, VideoThumbnail.newBuilder().setProgress(0.95f)
                    .setImage(ByteString.copyFromUtf8("https://i.ytimg.com/vi/12345678901/hqdefault.jpg")));
            assertEquals(0.95f, WatchedVideoFilter.getProgress(Element.parseFrom(row.toByteArray())), 0);
            assertTrue(WatchedVideoFilter.isWatched(WatchedVideoFilter.getProgress(row), 90));
        }
    }

    @Test
    public void requiresVideoImageBeforeUsingCompactProgress() throws Exception {
        for (String image : new String[]{"", "avatar", "https://yt3.ggpht.com/avatar"}) {
            Element row = compact(TEST_COMPACT_MODEL_FIELD, VideoThumbnail.newBuilder().setProgress(1)
                    .setImage(ByteString.copyFromUtf8(image)));
            assertEquals(0, WatchedVideoFilter.getProgress(row), 0);
        }
    }

    @Test
    public void readsCompactWebpThumbnail() throws Exception {
        Element row = compact(TEST_COMPACT_MODEL_FIELD, VideoThumbnail.newBuilder().setProgress(1)
                .setImage(ByteString.copyFromUtf8("https://i.ytimg.com/vi_webp/12345678901/hqdefault.webp")));
        assertEquals(1, WatchedVideoFilter.getProgress(row), 0);
    }

    @Test
    public void keepsCompactCollectionsAndMissingProgress() throws Exception {
        VideoThumbnail.Builder thumbnail = VideoThumbnail.newBuilder()
                .setImage(ByteString.copyFromUtf8("https://i.ytimg.com/vi/12345678901/hqdefault.jpg"));
        assertEquals(0, WatchedVideoFilter.getProgress(compact(TEST_COMPACT_MODEL_FIELD, thumbnail)), 0);
        assertEquals(0, WatchedVideoFilter.getProgress(compact(TEST_COMPACT_MODEL_FIELD,
                thumbnail.setProgress(1).setIsPlaylist(true))), 0);
        assertEquals(0, WatchedVideoFilter.getProgress(compact(TEST_COMPACT_MODEL_FIELD,
                thumbnail.setIsPlaylist(false).setIsMix(true))), 0);
    }

    @Test
    public void readsNativeCardProgress() throws Exception {
        Element original = card(ThumbnailOverlay.newBuilder().setThumbnailBottomOverlayViewModel(progress(0.9f)));
        assertEquals(0.9f, WatchedVideoFilter.getProgress(Element.parseFrom(original.toByteArray())), 0);
    }

    @Test
    public void readsConvertedClassicCardProgress() {
        Element overlay = element(ElementModel.newBuilder().setLockupModel(LockupModel.newBuilder()
                .setViewModel(LockupViewModelHolder.newBuilder().setThumbnailBottomOverlayViewModel(progress(1)))));
        Element original = card(ThumbnailOverlay.newBuilder().setThumbnailElementOverlay(
                ThumbnailElementOverlay.newBuilder().setElement(overlay)));
        assertEquals(1, WatchedVideoFilter.getProgress(original), 0);
    }

    @Test
    public void keepsCardsWithoutVideoThumbnailOrProgress() {
        assertEquals(0, WatchedVideoFilter.getProgress(element(ElementModel.newBuilder()
                .setLockupModel(LockupModel.getDefaultInstance()))), 0);
        assertEquals(0, WatchedVideoFilter.getProgress(card(ThumbnailOverlay.newBuilder())), 0);
    }

    @Test
    public void unwrapsSingleCardButNeverHidesWholeShelf() {
        Element watched = classic(VideoThumbnail.newBuilder().setProgress(1));
        assertEquals(1, WatchedVideoFilter.getProgress(Element.newBuilder().addChildren(watched).build()), 0);
        assertEquals(0, WatchedVideoFilter.getProgress(Element.newBuilder().addChildren(watched)
                .addChildren(Element.getDefaultInstance()).build()), 0);
    }

    @Test(expected = InvalidProtocolBufferException.class)
    public void rejectsTruncatedWireData() throws Exception {
        Element.parseFrom(new byte[]{10, 10, 1});
    }

    @Test
    public void resolvesFourRequestedScreensAndHomeSubscriptionsTab() {
        assertEquals(Screen.HOME, WatchedVideoFilter.resolveScreen("FEwhat_to_watch", false, false));
        assertEquals(Screen.SUBSCRIPTIONS, WatchedVideoFilter.resolveScreen("FEsubscriptions", false, false));
        assertEquals(Screen.SUBSCRIPTIONS, WatchedVideoFilter.resolveScreen("FEwhat_to_watch", false, true));
        assertEquals(Screen.SEARCH, WatchedVideoFilter.resolveScreen("", true, false));
        assertEquals(Screen.CHANNEL, WatchedVideoFilter.resolveScreen("UC1234567890123456789012", false, false));
    }

    @Test
    public void keepsHistoryPlaylistsAndUnidentifiedPages() {
        for (String id : new String[]{"FEhistory", "FElibrary", "VLPL123", "UCshort", ""}) {
            assertNull(WatchedVideoFilter.resolveScreen(id, false, false));
        }
    }

    @Test
    public void usesBrowsePageOverSearchBehindIt() {
        assertEquals(Screen.CHANNEL, WatchedVideoFilter.resolveScreen("UC1234567890123456789012", true, false));
        assertEquals(Screen.HOME, WatchedVideoFilter.resolveScreen("FEwhat_to_watch", true, false));
        assertNull(WatchedVideoFilter.resolveScreen("FEhistory", true, false));
    }
}
