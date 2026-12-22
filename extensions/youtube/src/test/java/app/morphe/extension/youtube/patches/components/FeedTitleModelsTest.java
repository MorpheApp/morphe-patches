/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6807
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.components;

import static org.junit.Assert.assertEquals;

import com.google.protobuf.ByteString;

import org.junit.Test;

import java.util.HashSet;
import java.util.Set;

import app.morphe.extension.youtube.innertube.ElementTexts.AttributedText;
import app.morphe.extension.youtube.innertube.ElementTexts.CompactVideoData;
import app.morphe.extension.youtube.innertube.ElementTexts.CompactVideoModel;
import app.morphe.extension.youtube.innertube.ElementTexts.ComponentType;
import app.morphe.extension.youtube.innertube.ElementTexts.Element;
import app.morphe.extension.youtube.innertube.ElementTexts.ElementModel;
import app.morphe.extension.youtube.innertube.ElementTexts.ElementType;
import app.morphe.extension.youtube.innertube.ElementTexts.GridVideoModel;
import app.morphe.extension.youtube.innertube.ElementTexts.ListVideoData;
import app.morphe.extension.youtube.innertube.ElementTexts.ListVideoMetadata;
import app.morphe.extension.youtube.innertube.ElementTexts.ListVideoThumbnail;
import app.morphe.extension.youtube.innertube.ElementTexts.VideoData;
import app.morphe.extension.youtube.innertube.ElementTexts.VideoMetadata;
import app.morphe.extension.youtube.innertube.ElementTexts.VideoThumbnail;
import app.morphe.extension.youtube.innertube.ElementTexts.VideoWithContextData;
import app.morphe.extension.youtube.innertube.ElementTexts.VideoWithContextModel;

public class FeedTitleModelsTest {
    private static Element element(ElementModel.Builder model) {
        return Element.newBuilder().setType(
                ElementType.newBuilder().setComponentType(ComponentType.newBuilder().setModel(model))
        ).build();
    }

    private static ListVideoData.Builder listVideo(ByteString title) {
        return ListVideoData.newBuilder()
                .setMetadata(ListVideoMetadata.newBuilder().setTitle(title));
    }

    private static Element compactVideo(ListVideoData.Builder video) {
        return element(ElementModel.newBuilder().setCompactVideoModel(CompactVideoModel.newBuilder()
                .setData(CompactVideoData.newBuilder().setVideoData(video))));
    }

    private static Element gridVideo(ListVideoData.Builder video) {
        return element(ElementModel.newBuilder().setGridVideoModel(GridVideoModel.newBuilder().setData(video)));
    }

    private static Element feedVideo(VideoData.Builder video) {
        return element(ElementModel.newBuilder().setVideoWithContextModel(VideoWithContextModel.newBuilder()
                .setData(VideoWithContextData.newBuilder().setVideoData(video))));
    }

    @Test
    public void collectsNativeFeedAndChannelCardModels() throws Exception {
        String compactTitle = "Long title of a video in a channel or playlist row";
        String gridTitle = "Long title on a channel home grid";
        String feedTitle = "Long title in a subscription or home feed";
        Element root = Element.newBuilder()
                .addChildren(compactVideo(listVideo(ByteString.copyFromUtf8(compactTitle))))
                .addChildren(gridVideo(listVideo(AttributedText.newBuilder()
                        .setContent(gridTitle).build().toByteString())))
                .addChildren(feedVideo(VideoData.newBuilder()
                        .setMetadata(VideoMetadata.newBuilder().setTitle(feedTitle).setByline("Channel name"))))
                .build();

        Set<String> titles = new HashSet<>();
        FeedTitleModels.collect(Element.parseFrom(root.toByteArray()), titles);
        assertEquals(Set.of(compactTitle, gridTitle, feedTitle), titles);
    }

    @Test
    public void ignoresCollectionTitlesAndEmptyModels() {
        Element root = Element.newBuilder()
                .addChildren(gridVideo(listVideo(ByteString.copyFromUtf8("Playlist"))
                        .setThumbnail(ListVideoThumbnail.newBuilder()
                                .setCollectionCountText(ByteString.copyFromUtf8("12 videos")))))
                .addChildren(compactVideo(listVideo(ByteString.copyFromUtf8("Mix"))
                        .setThumbnail(ListVideoThumbnail.newBuilder().setIsMix(true))))
                .addChildren(feedVideo(VideoData.newBuilder()
                        .setMetadata(VideoMetadata.newBuilder().setTitle("Playlist"))
                        .setThumbnail(VideoThumbnail.newBuilder().setIsPlaylist(true))))
                .addChildren(Element.getDefaultInstance())
                .build();

        Set<String> titles = new HashSet<>();
        FeedTitleModels.collect(root, titles);
        assertEquals(Set.of(), titles);
    }
}
