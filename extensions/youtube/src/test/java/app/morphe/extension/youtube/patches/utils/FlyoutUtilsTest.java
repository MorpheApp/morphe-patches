/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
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

public class FlyoutUtilsTest {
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
        FlyoutUtils.ElementVideo.Resolution video = FlyoutUtils.ElementVideo.resolve(videoCard);
        assertEquals(VIDEO_A, video.videoId());
        assertFalse(video.shortVideo());
        assertFalse(video.nonVideo());

        byte[] emptyContentIdVideo = withExtraField(buildElement("lockup.eml", ElementModel.newBuilder()
                .setLockupModel(LockupModel.newBuilder()
                        .setViewModel(LockupViewModelHolder.newBuilder()
                                .setLockupViewModel(LockupViewModel.newBuilder()
                                        .setContentType(1)))).build()),
                thumbnailBytes(VIDEO_B, true).toByteArray());
        assertEquals(VIDEO_B, FlyoutUtils.ElementVideo.resolve(emptyContentIdVideo).videoId());

        byte[] shortCard = buildElement("lockup.eml", ElementModel.newBuilder()
                .setLockupModel(LockupModel.newBuilder()
                        .setViewModel(LockupViewModelHolder.newBuilder()
                                .setLockupViewModel(LockupViewModel.newBuilder()
                                        .setContentId(SHORT_ID)
                                        .setContentType(3)))).build());
        FlyoutUtils.ElementVideo.Resolution shortRes = FlyoutUtils.ElementVideo.resolve(shortCard);
        assertEquals(SHORT_ID, shortRes.videoId());
        assertTrue(shortRes.shortVideo());
        assertFalse(shortRes.nonVideo());

        byte[] playlistCard = buildElement("lockup.eml", ElementModel.newBuilder()
                .setLockupModel(LockupModel.newBuilder()
                        .setViewModel(LockupViewModelHolder.newBuilder()
                                .setLockupViewModel(LockupViewModel.newBuilder()
                                        .setContentId(PLAYLIST_ID)
                                        .setContentType(2)))).build());
        FlyoutUtils.ElementVideo.Resolution playlist = FlyoutUtils.ElementVideo.resolve(playlistCard);
        assertEquals("", playlist.videoId());
        assertTrue(playlist.nonVideo());

        byte[] mixIdWithoutCollectionThumb = buildElement("lockup.eml", ElementModel.newBuilder()
                .setLockupModel(LockupModel.newBuilder()
                        .setViewModel(LockupViewModelHolder.newBuilder()
                                .setLockupViewModel(LockupViewModel.newBuilder()
                                        .setContentId(MIX_ID)
                                        .setContentType(1)))).build());
        assertTrue(FlyoutUtils.ElementVideo.resolve(mixIdWithoutCollectionThumb).nonVideo());

        byte[] mixCollectionCard = buildElement("lockup.eml", ElementModel.newBuilder()
                .setLockupModel(LockupModel.newBuilder()
                        .setViewModel(LockupViewModelHolder.newBuilder()
                                .setLockupViewModel(LockupViewModel.newBuilder()
                                        .setContentId(MIX_ID)
                                        .setContentType(1)
                                        .setContentImage(ContentImage.newBuilder()
                                                .setCollectionThumbnailViewModel(
                                                        CollectionThumbnailViewModel.getDefaultInstance()))))).build());
        assertTrue(FlyoutUtils.ElementVideo.resolve(mixCollectionCard).nonVideo());

        byte[] actionBar = buildElement("compactify_video_action_bar.eml", ElementModel.newBuilder()
                .setLockupModel(LockupModel.newBuilder()
                        .setViewModel(LockupViewModelHolder.newBuilder()
                                .setVideoActionBarViewModel(VideoActionBarViewModel.getDefaultInstance()))).build());
        assertTrue(FlyoutUtils.ElementVideo.resolve(actionBar).nonVideo());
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
        FlyoutUtils.ElementVideo.Resolution video = FlyoutUtils.ElementVideo.resolve(classicVideo);
        assertEquals(VIDEO_A, video.videoId());
        assertFalse(video.nonVideo());

        byte[] classicMix = buildElement("video_lockup_with_attachment.eml", ElementModel.newBuilder()
                .setVideoWithContextModel(VideoWithContextModel.newBuilder()
                        .setData(VideoWithContextData.newBuilder()
                                .setOnTap(watchOnTap(VIDEO_A))
                                .setVideoData(VideoData.newBuilder()
                                        .setThumbnail(VideoThumbnail.newBuilder()
                                                .setImage(thumbnailBytes(VIDEO_A, false))
                                                .setIsMix(true))))).build());
        FlyoutUtils.ElementVideo.Resolution mix = FlyoutUtils.ElementVideo.resolve(classicMix);
        assertEquals("", mix.videoId());
        assertTrue(mix.nonVideo());

        byte[] classicPlaylist = buildElement("video_lockup_with_attachment.eml", ElementModel.newBuilder()
                .setVideoWithContextModel(VideoWithContextModel.newBuilder()
                        .setData(VideoWithContextData.newBuilder()
                                .setVideoData(VideoData.newBuilder()
                                        .setThumbnail(VideoThumbnail.newBuilder()
                                                .setImage(thumbnailBytes(VIDEO_A, false))
                                                .setVideoCountText("24 videos"))))).build());
        assertTrue(FlyoutUtils.ElementVideo.resolve(classicPlaylist).nonVideo());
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
        FlyoutUtils.ElementVideo.Resolution shortCell = FlyoutUtils.ElementVideo.resolve(shortCellBytes);
        assertEquals(SHORT_ID, shortCell.videoId());
        assertTrue(shortCell.shortVideo());
        assertFalse(shortCell.nonVideo());

        byte[] pivotShortBytes = withExtraField(buildElement("shorts_pivot_item.eml", ElementModel.newBuilder()
                .setShortsPivotItemModel(ShortsPivotItemModel.newBuilder()
                        .setData(ShortsVideoCellData.newBuilder()
                                .setAccessibilityText("Channel Short - 50K views"))).build()),
                ("shorts-shelf-item-" + SHORT_ID).getBytes(StandardCharsets.US_ASCII));
        FlyoutUtils.ElementVideo.Resolution pivotShort = FlyoutUtils.ElementVideo.resolve(pivotShortBytes);
        assertEquals(SHORT_ID, pivotShort.videoId());
        assertTrue(pivotShort.shortVideo());

        byte[] gridVideoBytes = withExtraField(buildElement("grid_video_wrapper.eml", ElementModel.newBuilder()
                .setGridVideoModel(GridVideoModel.newBuilder()
                        .setAccessibilityText("Grid video - 10 minutes")).build()),
                thumbnailBytes(VIDEO_B, true).toByteArray());
        assertEquals(VIDEO_B, FlyoutUtils.ElementVideo.resolve(gridVideoBytes).videoId());

        byte[] gridCollection = buildElement("grid_video.eml", ElementModel.newBuilder()
                .setGridVideoModel(GridVideoModel.newBuilder()
                        .setData(GridVideoData.newBuilder()
                                .setThumbnail(GridVideoThumbnail.newBuilder()
                                        .setCollectionCountText(ByteString.copyFromUtf8("12 episodes"))))).build());
        assertTrue(FlyoutUtils.ElementVideo.resolve(gridCollection).nonVideo());

        byte[] compactPlaylist = buildElement("compact_playlist.eml", ElementModel.newBuilder()
                .setCompactPlaylistModel(CompactPlaylistModel.newBuilder()
                        .setData(CompactPlaylistData.newBuilder().setAccessibilityText("Playlist"))).build());
        assertTrue(FlyoutUtils.ElementVideo.resolve(compactPlaylist).nonVideo());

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
        assertEquals(VIDEO_A, FlyoutUtils.ElementVideo.resolve(compactVideoBytes).videoId());
    }

    @Test
    public void multiItemShelfDefersToTappedTitleAndMatchesEarliestWebpOrShortPrefix() {
        byte[] shelf = buildElement("horizontal_shelf.eml", ElementModel.newBuilder()
                .setHorizontalShelfModel(HorizontalShelfModel.getDefaultInstance()).build());
        FlyoutUtils.ElementVideo.Resolution shelfRes = FlyoutUtils.ElementVideo.resolve(shelf);
        assertEquals("", shelfRes.videoId());
        assertFalse(shelfRes.shortVideo());
        assertFalse(shelfRes.nonVideo());

        byte[] shortsShelf = buildElement("shorts_shelf.eml", ElementModel.newBuilder()
                .setShortsShelfModel(ShortsShelfModel.getDefaultInstance()).build());
        FlyoutUtils.ElementVideo.Resolution shortsShelfRes = FlyoutUtils.ElementVideo.resolve(shortsShelf);
        assertEquals("", shortsShelfRes.videoId());
        assertTrue(shortsShelfRes.shortVideo());
        assertFalse(shortsShelfRes.nonVideo());

        // Card 1 uses webp thumbnail (VIDEO_A), followed by Card 2 using jpg thumbnail (VIDEO_B).
        byte[] shelfPayload = ("First Shelf Video https://i.ytimg.com/vi_webp/" + VIDEO_A + "/mqdefault.webp "
                + "Second Shelf Video https://i.ytimg.com/vi/" + VIDEO_B + "/mqdefault.jpg "
                + "Third Shelf Short shorts-shelf-item-" + SHORT_ID)
                .getBytes(StandardCharsets.UTF_8);

        assertEquals(VIDEO_A, FlyoutUtils.ElementVideo.findAfterTitle(shelfPayload, "First Shelf Video - 5 minutes"));
        assertEquals(VIDEO_B, FlyoutUtils.ElementVideo.findAfterTitle(shelfPayload, "Second Shelf Video - 8 minutes"));
        assertEquals(SHORT_ID, FlyoutUtils.ElementVideo.findAfterTitle(shelfPayload, "Third Shelf Short - 10K views"));
    }
}
