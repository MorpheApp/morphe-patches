/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6470
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.protobuf.ByteString;

import org.junit.Test;

import java.util.List;
import java.util.Map;

import app.morphe.extension.shared.innertube.utils.ProtoWriter;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ClientResource;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.CollectionThumbnailViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ComponentType;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ContentImage;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.Element;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ElementIdentifierProperties;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ElementModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ElementProperties;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ElementType;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupViewModelHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ShortsVideoCellData;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ShortsVideoCellModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ThumbnailBadge;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ThumbnailBadgeIcon;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ThumbnailBadgeIconSource;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ThumbnailBadgeViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ThumbnailBottomOverlayViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ThumbnailOverlay;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ThumbnailViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoData;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoThumbnail;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoWithContextData;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoWithContextModel;

public class ElementVideoParserTest {

    private static final String VIDEO_ID = "dQw4w9WgXcQ";
    private static final String OTHER_VIDEO_ID = "9bZkp7q19f0";

    private static ByteString thumbnails(String... videoIds) {
        StringBuilder urls = new StringBuilder();
        for (String videoId : videoIds) {
            urls.append("https://i.ytimg.com/vi/").append(videoId).append("/hqdefault.jpg ");
        }
        return ByteString.copyFromUtf8(urls.toString());
    }

    private static byte[] element(String identifier, ElementModel.Builder model) {
        return Element.newBuilder()
                .setProperties(ElementProperties.newBuilder().setIdentifierProperties(
                        ElementIdentifierProperties.newBuilder().setIdentifier(identifier)))
                .setType(ElementType.newBuilder().setComponentType(
                        ComponentType.newBuilder().setModel(model)))
                .build().toByteArray();
    }

    private static byte[] lockup(String contentId, ContentImage.Builder image) {
        return element("lockup.e-w|123", ElementModel.newBuilder().setLockupModel(
                LockupModel.newBuilder().setViewModel(LockupViewModelHolder.newBuilder().setLockupViewModel(
                        LockupViewModel.newBuilder().setContentId(contentId).setContentImage(image)))));
    }

    private static ContentImage.Builder image(ThumbnailBadgeViewModel.Builder badge) {
        return ContentImage.newBuilder().setThumbnailViewModel(ThumbnailViewModel.newBuilder()
                .setImage(thumbnails(VIDEO_ID))
                .addOverlays(ThumbnailOverlay.newBuilder().setThumbnailBottomOverlayViewModel(
                        ThumbnailBottomOverlayViewModel.newBuilder().addBadges(
                                ThumbnailBadge.newBuilder().setThumbnailBadgeViewModel(badge)))));
    }

    private static byte[] videoWithContext(String identifier, VideoThumbnail.Builder thumbnail) {
        return element(identifier, ElementModel.newBuilder().setVideoWithContextModel(
                VideoWithContextModel.newBuilder().setData(VideoWithContextData.newBuilder()
                        .setVideoData(VideoData.newBuilder().setThumbnail(thumbnail)))));
    }

    private static void assertVideo(String videoId, byte[] element) {
        assertEquals(videoId, ElementVideoParser.findVideoId(element, true));
        assertEquals(videoId, ElementVideoParser.findVideoId(element, false));
    }

    private static void assertNoVideo(byte[] element) {
        assertNull(ElementVideoParser.findVideoId(element, true));
        assertNull(ElementVideoParser.findVideoId(element, false));
    }

    private static void assertVideoWithoutDuration(byte[] element) {
        assertNull(ElementVideoParser.findVideoId(element, true));
        assertEquals(VIDEO_ID, ElementVideoParser.findVideoId(element, false));
    }

    @Test
    public void findsVideoOfLockup() {
        ContentImage.Builder image = image(ThumbnailBadgeViewModel.newBuilder().setText("12:34"));
        assertVideo(VIDEO_ID, lockup(VIDEO_ID, image));
        // Without the id of the content the video is found by its thumbnail.
        assertVideo(VIDEO_ID, lockup("", image));
    }

    @Test
    public void findsVideoWithAttachmentOfAnotherVideo() {
        assertVideo(VIDEO_ID, videoWithContext("video_lockup_with_attachment.eml|456",
                VideoThumbnail.newBuilder()
                        .setImage(thumbnails(OTHER_VIDEO_ID, VIDEO_ID, VIDEO_ID))
                        .setTimestampText("4:13")));
    }

    @Test
    public void findsVideoOfLocalizedThumbnail() {
        VideoThumbnail.Builder thumbnail = VideoThumbnail.newBuilder()
                .setImage(ByteString.copyFromUtf8(
                        "https://i.ytimg.com/vi_lc/" + VIDEO_ID + "/sddefault_it.jpg?sqp=CKims"))
                .setTimestampText("4:13");
        assertVideo(VIDEO_ID, videoWithContext("video_lockup_with_attachment.eml|456", thumbnail));
    }

    @Test
    public void ignoresMixesAndPlaylists() {
        ThumbnailBadgeViewModel.Builder badge = ThumbnailBadgeViewModel.newBuilder().setText("12:34");
        assertNoVideo(lockup("RD" + VIDEO_ID, image(badge)));
        assertNoVideo(lockup("", image(badge).setCollectionThumbnailViewModel(
                CollectionThumbnailViewModel.getDefaultInstance())));
        assertNoVideo(videoWithContext("video_lockup.eml|456", VideoThumbnail.newBuilder()
                .setImage(thumbnails(VIDEO_ID))
                .setIsPlaylist(true)));
        assertNoVideo(videoWithContext("video_lockup.eml|456", VideoThumbnail.newBuilder()
                .setImage(thumbnails(VIDEO_ID))
                .setVideoCountText("24 videos")));
    }

    @Test
    public void ignoresElementsOfManyVideos() {
        assertNoVideo(videoWithContext("horizontal_video_shelf.eml|789", VideoThumbnail.newBuilder()
                .setImage(thumbnails(VIDEO_ID, OTHER_VIDEO_ID))
                .setTimestampText("3:33")));
    }

    @Test
    public void liveVideoHasNoDuration() {
        // The duration is the length of the live stream so far.
        assertVideoWithoutDuration(lockup(VIDEO_ID, image(ThumbnailBadgeViewModel.newBuilder()
                .setText("12:34")
                .setIcon(ThumbnailBadgeIcon.newBuilder().addSources(
                        ThumbnailBadgeIconSource.newBuilder().setClientResource(ClientResource.newBuilder()
                                .setImageName("yt_outline_experimental_live_black_24")))))));
    }

    @Test
    public void shortHasNoDuration() {
        assertVideoWithoutDuration(element(FeedVideoCardsPatch.SHORTS_ITEM_PREFIX + VIDEO_ID,
                ElementModel.newBuilder().setShortsVideoCellModel(ShortsVideoCellModel.newBuilder().setData(
                        ShortsVideoCellData.newBuilder().setAccessibilityText(
                                "https://i.ytimg.com/vi/" + VIDEO_ID + "/oar2.jpg 0:19")))));
    }

    @Test
    public void findsItemOfShort() {
        for (String prefix : new String[]{"", "subscriptions-"}) {
            List<ProtoNode> textNodes = ProtoNode.textNodes(ProtoNode.parse(element(
                    prefix + FeedVideoCardsPatch.SHORTS_ITEM_PREFIX + VIDEO_ID, ElementModel.newBuilder())));
            assertTrue(prefix, ElementVideoParser.hasShortsItem(textNodes, VIDEO_ID));
            assertFalse(prefix, ElementVideoParser.hasShortsItem(textNodes, OTHER_VIDEO_ID));
        }
    }

    private static String shortsDuration(ProtoWriter element) {
        return ElementVideoParser.findShortsDuration(ProtoNode.textNodes(ProtoNode.parse(element.toByteArray())));
    }

    @Test
    public void findsDurationOfShort() {
        assertEquals("0:45", shortsDuration(new ProtoWriter().writeString(1, "Title 12:30").writeString(2, "0:45")));
        assertEquals("3:00", shortsDuration(new ProtoWriter().writeString(1, "3:00").writeString(2, "3:00")));
        assertNull(shortsDuration(new ProtoWriter().writeString(1, "Title").writeString(2, "1.2M views")));
        // Longer than a Short, and more than one time.
        assertNull(shortsDuration(new ProtoWriter().writeString(1, "12:30")));
        assertNull(shortsDuration(new ProtoWriter().writeString(1, "0:45").writeString(2, "0:46")));
        // The title of the Short.
        assertNull(shortsDuration(new ProtoWriter().writeMessage(22, new ProtoWriter()
                .writeMessage(1, new ProtoWriter().writeString(1, "3:16")))));
    }

    @Test
    public void recognizesDurations() {
        for (String text : new String[]{"4:05", "1:02:33", "4.05", "4:05\n"}) {
            assertTrue(text, ElementVideoParser.isDurationText(text));
        }
        for (String text : new String[]{"", "LIVE", "24 videos", "a4:05", "Chapter 1 4:05"}) {
            assertFalse(text, ElementVideoParser.isDurationText(text));
        }
    }

    private static Map<String, Boolean> badgeLabels(byte[] element) {
        return ElementVideoParser.findBadgeLabels(ProtoNode.textNodes(ProtoNode.parse(element)));
    }

    /** The image of the elements: a list of sources, each with its url. */
    private static VideoThumbnail.Builder thumbnail(String badge, int style) {
        ByteString url = ByteString.copyFromUtf8("https://i.ytimg.com/vi/" + VIDEO_ID + "/hqdefault.jpg");
        ByteString source = ByteString.copyFrom(new byte[]{0x0A, (byte) url.size()}).concat(url);
        ByteString image = ByteString.copyFrom(new byte[]{0x0A, (byte) source.size()}).concat(source);
        return VideoThumbnail.newBuilder().setImage(image).setTimestampText(badge).setBadgeStyle(style);
    }

    @Test
    public void findsBadgeLabelsInPlaceOfTheDuration() {
        String identifier = "video_with_context.e|123";
        // With and without the icon, which not all devices show.
        assertEquals(Map.of("SHORTS", false), badgeLabels(videoWithContext(identifier,
                thumbnail("SHORTS", 0).setBadgeIcon("yt_outline_youtube_shorts_black_24"))));
        assertEquals(Map.of("Short", false), badgeLabels(videoWithContext(identifier, thumbnail("Short", 1))));
        assertEquals(Map.of("24 videos", false), badgeLabels(videoWithContext(identifier,
                thumbnail("", 0).setVideoCountText("24 videos").setIsPlaylist(true))));
        assertEquals(Map.of("LIVE", true), badgeLabels(videoWithContext(identifier, thumbnail("LIVE", 2))));
        // The duration is found by its text.
        assertEquals(Map.of(), badgeLabels(videoWithContext(identifier, thumbnail("4:05", 0))));

        assertEquals(Map.of("Short", false), badgeLabels(lockup(VIDEO_ID,
                image(ThumbnailBadgeViewModel.newBuilder().setText("Short").setBadgeStyle(1)))));
        assertEquals(Map.of("LIVE", true), badgeLabels(lockup(VIDEO_ID,
                image(ThumbnailBadgeViewModel.newBuilder().setText("LIVE").setBadgeStyle(2)))));
    }
}
