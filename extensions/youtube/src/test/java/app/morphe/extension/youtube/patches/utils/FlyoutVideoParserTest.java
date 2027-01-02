/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6489
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.protobuf.ByteString;
import com.google.protobuf.CodedOutputStream;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.AccessibilityContext;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.CollectionThumbnailViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.CompactPlaylistData;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.CompactPlaylistModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ComponentType;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ContentImage;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.Element;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ElementModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ElementType;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.GridVideoData;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.GridVideoModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.GridVideoThumbnail;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.HorizontalShelfModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.InnertubeCommand;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.InnertubeCommandHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupViewModelHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ReelWatchEndpoint;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.RendererContext;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ShortsPivotItemModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ShortsShelfModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ShortsVideoCellData;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ShortsVideoCellModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.TemplateConfig;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.UriTemplateConfig;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoData;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoThumbnail;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoWithContextData;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoWithContextModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.WatchEndpoint;
import app.morphe.extension.youtube.innertube.WatchProgress;

public class FlyoutVideoParserTest {
    private static final String VIDEO_A = "dQw4w9WgXcQ";
    private static final String VIDEO_B = "9bZkp7q19f0";
    private static final String SHORT_ID = "jNQXAC9IVRw";
    private static final String PLAYLIST_ID = "PL1234567890abcdef";
    private static final String MIX_ID = "RD" + VIDEO_A;

    private static byte[] buildElement(String uri, ElementModel model) {
        return Element.newBuilder()
                .setType(ElementType.newBuilder()
                        .setComponentType(ComponentType.newBuilder()
                                .setTemplateConfig(TemplateConfig.newBuilder()
                                        .setUriTemplateConfig(UriTemplateConfig.newBuilder().setUri(uri)))
                                .setModel(model)))
                .build()
                .toByteArray();
    }

    private static ByteString watchOnTap(String videoId) {
        return InnertubeCommandHolder.newBuilder()
                .setInnertubeCommand(InnertubeCommand.newBuilder()
                        .setWatchEndpoint(WatchEndpoint.newBuilder().setVideoId(videoId)))
                .build()
                .toByteString();
    }

    private static ByteString reelOnTap(String videoId) {
        return InnertubeCommandHolder.newBuilder()
                .setInnertubeCommand(InnertubeCommand.newBuilder()
                        .setReelWatchEndpoint(ReelWatchEndpoint.newBuilder().setVideoId(videoId)))
                .build()
                .toByteString();
    }

    private static ByteString thumbnailBytes(String videoId, boolean webp) {
        String path = webp ? "https://i.ytimg.com/vi_webp/" : "https://i.ytimg.com/vi/";
        return ByteString.copyFromUtf8(path + videoId + "/hqdefault.jpg");
    }

    @Test
    public void lockupResolvesVideosAndShortsWhileExcludingCollectionsAndActionBars() throws Exception {
        byte[] videoCard = buildElement("lockup.eml", ElementModel.newBuilder()
                .setLockupModel(LockupModel.newBuilder()
                        .setViewModel(LockupViewModelHolder.newBuilder()
                                .setLockupViewModel(LockupViewModel.newBuilder()
                                        .setContentId(VIDEO_A)
                                        .setContentType(1)
                                        .setRendererContext(RendererContext.newBuilder()
                                                .setAccessibilityContext(AccessibilityContext.newBuilder()
                                                        .setLabel("Video A - 3 minutes")))))).build());
        FlyoutVideoParser.Result video = FlyoutVideoParser.parse(videoCard);
        assertEquals(VIDEO_A, video.videoId());
        assertFalse(video.isShort());
        assertFalse(video.isNotVideo());

        byte[] emptyContentIdVideo = withExtraField(buildElement("lockup.eml", ElementModel.newBuilder()
                .setLockupModel(LockupModel.newBuilder()
                        .setViewModel(LockupViewModelHolder.newBuilder()
                                .setLockupViewModel(LockupViewModel.newBuilder()
                                        .setContentType(1)))).build()),
                thumbnailBytes(VIDEO_B, true).toByteArray());
        assertEquals(VIDEO_B, FlyoutVideoParser.parse(emptyContentIdVideo).videoId());

        byte[] shortCard = buildElement("lockup.eml", ElementModel.newBuilder()
                .setLockupModel(LockupModel.newBuilder()
                        .setViewModel(LockupViewModelHolder.newBuilder()
                                .setLockupViewModel(LockupViewModel.newBuilder()
                                        .setContentId(SHORT_ID)
                                        .setContentType(3)))).build());
        FlyoutVideoParser.Result shortRes = FlyoutVideoParser.parse(shortCard);
        assertEquals(SHORT_ID, shortRes.videoId());
        assertTrue(shortRes.isShort());
        assertFalse(shortRes.isNotVideo());

        byte[] playlistCard = buildElement("lockup.eml", ElementModel.newBuilder()
                .setLockupModel(LockupModel.newBuilder()
                        .setViewModel(LockupViewModelHolder.newBuilder()
                                .setLockupViewModel(LockupViewModel.newBuilder()
                                        .setContentId(PLAYLIST_ID)
                                        .setContentType(2)))).build());
        FlyoutVideoParser.Result playlist = FlyoutVideoParser.parse(playlistCard);
        assertEquals("", playlist.videoId());
        assertTrue(playlist.isNotVideo());

        byte[] mixIdWithoutCollectionThumb = buildElement("lockup.eml", ElementModel.newBuilder()
                .setLockupModel(LockupModel.newBuilder()
                        .setViewModel(LockupViewModelHolder.newBuilder()
                                .setLockupViewModel(LockupViewModel.newBuilder()
                                        .setContentId(MIX_ID)
                                        .setContentType(1)))).build());
        assertTrue(FlyoutVideoParser.parse(mixIdWithoutCollectionThumb).isNotVideo());

        byte[] mixCollectionCard = buildElement("lockup.eml", ElementModel.newBuilder()
                .setLockupModel(LockupModel.newBuilder()
                        .setViewModel(LockupViewModelHolder.newBuilder()
                                .setLockupViewModel(LockupViewModel.newBuilder()
                                        .setContentId(MIX_ID)
                                        .setContentType(1)
                                        .setContentImage(ContentImage.newBuilder()
                                                .setCollectionThumbnailViewModel(
                                                        CollectionThumbnailViewModel.getDefaultInstance()))))).build());
        assertTrue(FlyoutVideoParser.parse(mixCollectionCard).isNotVideo());

        byte[] actionBar = buildElement("compactify_video_action_bar.eml", ElementModel.newBuilder()
                .setLockupModel(LockupModel.newBuilder()
                        .setViewModel(LockupViewModelHolder.newBuilder()
                                .setVideoActionBarViewModel(VideoActionBarViewModel.getDefaultInstance()))).build());
        assertTrue(FlyoutVideoParser.parse(actionBar).isNotVideo());
    }

    @Test
    public void classicVideoUsesPrimaryVideoAndExcludesPlaylistsAndMixes() {
        // Includes a second song attachment thumbnail (VIDEO_B) to verify the primary video wins.
        byte[] classicVideo = buildElement("video_lockup_with_attachment.eml", ElementModel.newBuilder()
                .setVideoWithContextModel(VideoWithContextModel.newBuilder()
                        .setData(VideoWithContextData.newBuilder()
                                .setAccessibilityText("Primary title - 4 minutes")
                                .setOnTap(watchOnTap(VIDEO_A))
                                .setAttachment(thumbnailBytes(VIDEO_B, false))
                                .setVideoData(VideoData.newBuilder()
                                        .setThumbnail(VideoThumbnail.newBuilder()
                                                .setImage(thumbnailBytes(VIDEO_A, true)))))).build());
        FlyoutVideoParser.Result video = FlyoutVideoParser.parse(classicVideo);
        assertEquals(VIDEO_A, video.videoId());
        assertFalse(video.isNotVideo());

        byte[] classicMix = buildElement("video_lockup_with_attachment.eml", ElementModel.newBuilder()
                .setVideoWithContextModel(VideoWithContextModel.newBuilder()
                        .setData(VideoWithContextData.newBuilder()
                                .setOnTap(watchOnTap(VIDEO_A))
                                .setVideoData(VideoData.newBuilder()
                                        .setThumbnail(VideoThumbnail.newBuilder()
                                                .setImage(thumbnailBytes(VIDEO_A, false))
                                                .setIsMix(true))))).build());
        FlyoutVideoParser.Result mix = FlyoutVideoParser.parse(classicMix);
        assertEquals("", mix.videoId());
        assertTrue(mix.isNotVideo());

        byte[] classicPlaylist = buildElement("video_lockup_with_attachment.eml", ElementModel.newBuilder()
                .setVideoWithContextModel(VideoWithContextModel.newBuilder()
                        .setData(VideoWithContextData.newBuilder()
                                .setVideoData(VideoData.newBuilder()
                                        .setThumbnail(VideoThumbnail.newBuilder()
                                                .setImage(thumbnailBytes(VIDEO_A, false))
                                                .setVideoCountText("24 videos"))))).build());
        assertTrue(FlyoutVideoParser.parse(classicPlaylist).isNotVideo());
    }

    private static byte[] withExtraField(byte[] element, byte[] fieldBytes) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(element);
        CodedOutputStream coded = CodedOutputStream.newInstance(out);
        coded.writeByteArray(999, fieldBytes);
        coded.flush();
        return out.toByteArray();
    }

    @Test
    public void shortsCellsAndChannelRowsResolveVideosAndExcludeCollections() throws Exception {
        byte[] shortCellBytes = withExtraField(buildElement("shorts_video_cell.eml", ElementModel.newBuilder()
                .setShortsVideoCellModel(ShortsVideoCellModel.newBuilder()
                        .setData(ShortsVideoCellData.newBuilder()
                                .setAccessibilityText("Short clip - 1M views"))).build()),
                reelOnTap(SHORT_ID).toByteArray());
        FlyoutVideoParser.Result shortCell = FlyoutVideoParser.parse(shortCellBytes);
        assertEquals(SHORT_ID, shortCell.videoId());
        assertTrue(shortCell.isShort());
        assertFalse(shortCell.isNotVideo());

        byte[] pivotShortBytes = withExtraField(buildElement("shorts_pivot_item.eml", ElementModel.newBuilder()
                .setShortsPivotItemModel(ShortsPivotItemModel.newBuilder()
                        .setData(ShortsVideoCellData.newBuilder()
                                .setAccessibilityText("Channel Short - 50K views"))).build()),
                ("shorts-shelf-item-" + SHORT_ID).getBytes(StandardCharsets.US_ASCII));
        FlyoutVideoParser.Result pivotShort = FlyoutVideoParser.parse(pivotShortBytes);
        assertEquals(SHORT_ID, pivotShort.videoId());
        assertTrue(pivotShort.isShort());

        byte[] gridVideoBytes = withExtraField(buildElement("grid_video_wrapper.eml", ElementModel.newBuilder()
                .setGridVideoModel(GridVideoModel.newBuilder()
                        .setAccessibilityText("Grid video - 10 minutes")).build()),
                thumbnailBytes(VIDEO_B, true).toByteArray());
        assertEquals(VIDEO_B, FlyoutVideoParser.parse(gridVideoBytes).videoId());

        byte[] gridCollection = buildElement("grid_video.eml", ElementModel.newBuilder()
                .setGridVideoModel(GridVideoModel.newBuilder()
                        .setData(GridVideoData.newBuilder()
                                .setThumbnail(GridVideoThumbnail.newBuilder()
                                        .setCollectionCountText(ByteString.copyFromUtf8("12 episodes"))))).build());
        assertTrue(FlyoutVideoParser.parse(gridCollection).isNotVideo());

        byte[] compactPlaylist = buildElement("compact_playlist.eml", ElementModel.newBuilder()
                .setCompactPlaylistModel(CompactPlaylistModel.newBuilder()
                        .setData(CompactPlaylistData.newBuilder().setAccessibilityText("Playlist"))).build());
        assertTrue(FlyoutVideoParser.parse(compactPlaylist).isNotVideo());

        byte[] compactVideoBytes = withExtraField(WatchProgress.Element.newBuilder()
                .setType(WatchProgress.ElementType.newBuilder()
                        .setComponentType(WatchProgress.ComponentType.newBuilder()
                                .setModel(WatchProgress.ElementModel.newBuilder()
                                        .setCompactVideoModel(WatchProgress.CompactVideoModel.newBuilder()
                                                .setData(WatchProgress.VideoWithContextData.newBuilder()
                                                        .setVideoData(WatchProgress.VideoData.newBuilder()
                                                                .setThumbnail(WatchProgress.VideoThumbnail.newBuilder()
                                                                        .setProgress(0.5f))))))))
                .build()
                .toByteArray(), watchOnTap(VIDEO_A).toByteArray());
        assertEquals(VIDEO_A, FlyoutVideoParser.parse(compactVideoBytes).videoId());
    }

    @Test
    public void multiItemShelfDefersToTappedTitleAndMatchesEarliestWebpOrShortPrefix() {
        byte[] shelf = buildElement("horizontal_shelf.eml", ElementModel.newBuilder()
                .setHorizontalShelfModel(HorizontalShelfModel.getDefaultInstance()).build());
        FlyoutVideoParser.Result shelfRes = FlyoutVideoParser.parse(shelf);
        assertEquals("", shelfRes.videoId());
        assertFalse(shelfRes.isShort());
        assertFalse(shelfRes.isNotVideo());

        byte[] shortsShelf = buildElement("shorts_shelf.eml", ElementModel.newBuilder()
                .setShortsShelfModel(ShortsShelfModel.getDefaultInstance()).build());
        FlyoutVideoParser.Result shortsShelfRes = FlyoutVideoParser.parse(shortsShelf);
        assertEquals("", shortsShelfRes.videoId());
        assertTrue(shortsShelfRes.isShort());
        assertFalse(shortsShelfRes.isNotVideo());

        // Card 1 uses webp thumbnail (VIDEO_A), followed by Card 2 using jpg thumbnail (VIDEO_B).
        byte[] shelfPayload = ("First Shelf Video https://i.ytimg.com/vi_webp/" + VIDEO_A + "/mqdefault.webp "
                + "Second Shelf Video https://i.ytimg.com/vi/" + VIDEO_B + "/mqdefault.jpg "
                + "Third Shelf Short shorts-shelf-item-" + SHORT_ID)
                .getBytes(StandardCharsets.UTF_8);

        assertEquals(VIDEO_A, FlyoutVideoParser.findVideoIdOfDescription(shelfPayload, "First Shelf Video - 5 minutes"));
        assertEquals(VIDEO_B, FlyoutVideoParser.findVideoIdOfDescription(shelfPayload, "Second Shelf Video - 8 minutes"));
        assertEquals(SHORT_ID, FlyoutVideoParser.findVideoIdOfDescription(shelfPayload, "Third Shelf Short - 10K views"));
    }

    @Test
    public void localizedThumbnailsAreOfTheirOwnVideo() {
        byte[] shelf = ("First Shelf Video https://i.ytimg.com/vi_lc/" + VIDEO_A + "/sddefault_it.jpg?sqp=CKims "
                + "Second Shelf Video https://i.ytimg.com/vi/" + VIDEO_B + "/mqdefault.jpg ")
                .getBytes(StandardCharsets.UTF_8);
        assertEquals(VIDEO_A, FlyoutVideoParser.findVideoIdOfDescription(shelf, "First Shelf Video - 5 minutes"));
        assertEquals(VIDEO_B, FlyoutVideoParser.findVideoIdOfDescription(shelf, "Second Shelf Video - 8 minutes"));
    }

    private static byte[] shelf(String... titlesAndVideoIds) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < titlesAndVideoIds.length; i += 2) {
            text.append(titlesAndVideoIds[i]).append(" https://i.ytimg.com/vi/")
                    .append(titlesAndVideoIds[i + 1]).append("/hqdefault.jpg ");
        }
        return text.toString().getBytes(StandardCharsets.UTF_8);
    }

    @Test
    public void titlesWithTheSameStartFindTheirOwnVideo() {
        byte[] series = shelf(
                "Space walk: episode 1", VIDEO_A,
                "Space walk: episode 2", VIDEO_B);
        assertEquals(VIDEO_A, FlyoutVideoParser.findVideoIdOfTitle(series, "Space walk: episode 1", List.of()));
        assertEquals(VIDEO_B, FlyoutVideoParser.findVideoIdOfTitle(series, "Space walk: episode 2", List.of()));
        // The end of a title can be cut off or changed.
        assertEquals(VIDEO_A, FlyoutVideoParser.findVideoIdOfTitle(series, "Space walk: episode one", List.of()));
    }

    private static byte[] shelfCard(String title, String duration, String metadata, String videoId) throws Exception {
        ByteArrayOutputStream texts = new ByteArrayOutputStream();
        CodedOutputStream coded = CodedOutputStream.newInstance(texts);
        coded.writeString(1, title);
        coded.writeString(2, duration);
        coded.writeString(3, metadata);
        coded.flush();

        ByteArrayOutputStream card = new ByteArrayOutputStream();
        coded = CodedOutputStream.newInstance(card);
        coded.writeByteArray(1, texts.toByteArray());
        coded.writeString(2, title + " - " + duration + " - " + metadata);
        coded.writeBytes(6, watchOnTap(videoId));
        coded.flush();
        return card.toByteArray();
    }

    private static byte[] shelfOfCards(byte[]... cards) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        CodedOutputStream coded = CodedOutputStream.newInstance(out);
        for (byte[] card : cards) {
            coded.writeByteArray(17, card);
        }
        coded.flush();
        return out.toByteArray();
    }

    @Test
    public void videosWithTheSameTitleFindTheirOwnVideo() throws Exception {
        byte[] shelf = shelfOfCards(
                shelfCard("Daily stream", "10:01", "1K views • 1 day ago", VIDEO_A),
                shelfCard("Daily stream", "20:02", "1K views • 1 day ago", VIDEO_B));
        assertEquals(VIDEO_A, FlyoutVideoParser.findVideoIdOfDescription(shelf,
                "Daily stream - 10:01 - 1K views • 1 day ago"));
        assertEquals(VIDEO_B, FlyoutVideoParser.findVideoIdOfDescription(shelf,
                "Daily stream - 20:02 - 1K views • 1 day ago"));
        assertEquals(VIDEO_A, FlyoutVideoParser.findVideoIdOfTitle(shelf, "Daily stream",
                List.of("10:01", "Daily stream", "1K views • 1 day ago")));
        assertEquals(VIDEO_B, FlyoutVideoParser.findVideoIdOfTitle(shelf, "Daily stream",
                List.of("20:02", "Daily stream", "1K views • 1 day ago")));
    }

    @Test
    public void descriptionsWithTheSameStartFindTheirOwnVideo() throws Exception {
        byte[] shelf = shelfOfCards(
                shelfCard("The big trip: part 1", "10:01", "1K views", VIDEO_A),
                shelfCard("The big trip: part 2", "20:02", "2K views", VIDEO_B));
        assertEquals(VIDEO_B, FlyoutVideoParser.findVideoIdOfDescription(shelf,
                "The big trip: part 2 - 20:02 - 2K views"));
    }

    @Test
    public void metadataIsMatchedAsAWhole() {
        byte[] channel = shelf(
                "The Nature Channel • 1M views", VIDEO_A,
                "The Nature Channel • 2M views", VIDEO_B);
        assertEquals(VIDEO_B, FlyoutVideoParser.findVideoIdOfText(channel, "The Nature Channel • 2M views"));
        assertEquals("", FlyoutVideoParser.findVideoIdOfText(channel, "The Nature Channel • 3M views"));
    }

    @Test
    public void findsTitlesWithSpecialCharacters() {
        byte[] shelf = shelf(
                "宇宙の旅 (4K) [HDR]", VIDEO_A,
                "C++ \\E .* étoiles", VIDEO_B);
        assertEquals(VIDEO_A, FlyoutVideoParser.findVideoIdOfTitle(shelf, "宇宙の旅 (4K) [HDR]", List.of()));
        assertEquals(VIDEO_B, FlyoutVideoParser.findVideoIdOfTitle(shelf, "C++ \\E .* étoiles", List.of()));
        assertEquals("", FlyoutVideoParser.findVideoIdOfTitle(shelf, "• - ", List.of()));
        assertEquals("", FlyoutVideoParser.findVideoIdOfTitle(shelf, "", List.of()));
    }

    @Test
    public void unknownBuffersHaveNoVideo() {
        for (byte[] buffer : new byte[][]{null, {}, "not an element".getBytes(StandardCharsets.US_ASCII)}) {
            FlyoutVideoParser.Result result = FlyoutVideoParser.parse(buffer);
            assertEquals("", result.videoId());
            assertFalse(result.isShort());
            assertFalse(result.isNotVideo());
        }
    }
}
