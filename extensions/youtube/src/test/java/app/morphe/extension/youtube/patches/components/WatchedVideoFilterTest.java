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

import org.junit.Test;

import app.morphe.extension.youtube.innertube.WatchProgress.CompactVideoModel;
import app.morphe.extension.youtube.innertube.WatchProgress.ComponentType;
import app.morphe.extension.youtube.innertube.WatchProgress.ContentImage;
import app.morphe.extension.youtube.innertube.WatchProgress.Element;
import app.morphe.extension.youtube.innertube.WatchProgress.ElementModel;
import app.morphe.extension.youtube.innertube.WatchProgress.ElementType;
import app.morphe.extension.youtube.innertube.WatchProgress.GridVideoData;
import app.morphe.extension.youtube.innertube.WatchProgress.GridVideoModel;
import app.morphe.extension.youtube.innertube.WatchProgress.LockupModel;
import app.morphe.extension.youtube.innertube.WatchProgress.LockupViewModel;
import app.morphe.extension.youtube.innertube.WatchProgress.LockupViewModelHolder;
import app.morphe.extension.youtube.innertube.WatchProgress.ThumbnailBottomOverlayViewModel;
import app.morphe.extension.youtube.innertube.WatchProgress.ThumbnailElementOverlay;
import app.morphe.extension.youtube.innertube.WatchProgress.ThumbnailOverlay;
import app.morphe.extension.youtube.innertube.WatchProgress.ThumbnailOverlayProgressBar;
import app.morphe.extension.youtube.innertube.WatchProgress.ThumbnailOverlayProgressBarViewModel;
import app.morphe.extension.youtube.innertube.WatchProgress.ThumbnailViewModel;
import app.morphe.extension.youtube.innertube.WatchProgress.VideoData;
import app.morphe.extension.youtube.innertube.WatchProgress.VideoThumbnail;
import app.morphe.extension.youtube.innertube.WatchProgress.VideoWithContextData;
import app.morphe.extension.youtube.innertube.WatchProgress.VideoWithContextModel;
import app.morphe.extension.youtube.patches.components.WatchedVideoFilter.Screen;

public class WatchedVideoFilterTest {

    private static Element element(ElementModel.Builder model) {
        return Element.newBuilder().setType(ElementType.newBuilder()
                .setComponentType(ComponentType.newBuilder().setModel(model))).build();
    }

    private static Element classic(VideoThumbnail.Builder thumbnail) {
        return element(ElementModel.newBuilder().setVideoWithContextModel(VideoWithContextModel.newBuilder()
                .setData(VideoWithContextData.newBuilder().setVideoData(VideoData.newBuilder()
                        .setThumbnail(thumbnail)))));
    }

    private static ThumbnailBottomOverlayViewModel.Builder progressBar(float progress) {
        return ThumbnailBottomOverlayViewModel.newBuilder().setProgressBar(ThumbnailOverlayProgressBar.newBuilder()
                .setThumbnailOverlayProgressBarViewModel(ThumbnailOverlayProgressBarViewModel.newBuilder()
                        .setProgress(progress)));
    }

    private static Element card(ThumbnailOverlay.Builder overlay) {
        return element(ElementModel.newBuilder().setLockupModel(LockupModel.newBuilder()
                .setViewModel(LockupViewModelHolder.newBuilder().setLockupViewModel(LockupViewModel.newBuilder()
                        .setContentImage(ContentImage.newBuilder().setThumbnailViewModel(
                                ThumbnailViewModel.newBuilder().addOverlays(overlay)))))));
    }

    @Test
    public void readsClassicWatchedFraction() throws Exception {
        Element video = classic(VideoThumbnail.newBuilder().setProgress(0.75f));
        assertEquals(0.75f, WatchedVideoFilter.getProgress(Element.parseFrom(video.toByteArray())), 0);
    }

    @Test
    public void ignoresProgressOfPlaylistsAndMixes() {
        assertEquals(0, WatchedVideoFilter.getProgress(classic(VideoThumbnail.newBuilder()
                .setProgress(1).setIsPlaylist(true))), 0);
        assertEquals(0, WatchedVideoFilter.getProgress(classic(VideoThumbnail.newBuilder()
                .setProgress(1).setIsMix(true))), 0);
    }

    @Test
    public void readsWatchedFractionOfChannelRows() {
        VideoThumbnail.Builder thumbnail = VideoThumbnail.newBuilder().setProgress(0.25f);
        Element compactVideo = element(ElementModel.newBuilder().setCompactVideoModel(CompactVideoModel.newBuilder()
                .setData(VideoWithContextData.newBuilder().setVideoData(VideoData.newBuilder()
                        .setThumbnail(thumbnail)))));
        Element gridVideo = element(ElementModel.newBuilder().setGridVideoModel(GridVideoModel.newBuilder()
                .setData(GridVideoData.newBuilder().setThumbnail(thumbnail))));
        assertEquals(0.25f, WatchedVideoFilter.getProgress(compactVideo), 0);
        assertEquals(0.25f, WatchedVideoFilter.getProgress(gridVideo), 0);
    }

    @Test
    public void readsCardWatchedPercentage() {
        Element video = card(ThumbnailOverlay.newBuilder().setThumbnailBottomOverlayViewModel(progressBar(95)));
        assertEquals(0.95f, WatchedVideoFilter.getProgress(video), 0.0001f);
        assertFalse(WatchedVideoFilter.isWatched(WatchedVideoFilter.getProgress(card(ThumbnailOverlay.newBuilder()
                .setThumbnailBottomOverlayViewModel(progressBar(1)))), 90));
    }

    @Test
    public void readsWatchedFractionOfConvertedClassicCard() {
        Element progressElement = element(ElementModel.newBuilder().setLockupModel(LockupModel.newBuilder()
                .setViewModel(LockupViewModelHolder.newBuilder().setThumbnailBottomOverlayViewModel(progressBar(0.5f)))));
        Element video = card(ThumbnailOverlay.newBuilder().setThumbnailElementOverlay(
                ThumbnailElementOverlay.newBuilder().setElement(progressElement)));
        assertEquals(0.5f, WatchedVideoFilter.getProgress(video), 0);
    }

    @Test
    public void hasNoProgressWithoutVideo() {
        assertEquals(0, WatchedVideoFilter.getProgress(Element.getDefaultInstance()), 0);
        assertEquals(0, WatchedVideoFilter.getProgress(classic(VideoThumbnail.newBuilder())), 0);
        assertEquals(0, WatchedVideoFilter.getProgress(card(ThumbnailOverlay.newBuilder())), 0);
    }

    @Test
    public void hidesFromPercentage() {
        assertFalse(WatchedVideoFilter.isWatched(0, 1));
        assertFalse(WatchedVideoFilter.isWatched(0.899f, 90));
        assertTrue(WatchedVideoFilter.isWatched(0.9f, 90));
        assertTrue(WatchedVideoFilter.isWatched(1, 100));
        assertFalse(WatchedVideoFilter.isWatched(0.99f, 100));
    }

    @Test
    public void resolvesScreens() {
        assertEquals(Screen.HOME, WatchedVideoFilter.resolveScreen("FEwhat_to_watch", false, false));
        assertEquals(Screen.SUBSCRIPTIONS, WatchedVideoFilter.resolveScreen("FEsubscriptions", false, false));
        assertEquals(Screen.SUBSCRIPTIONS, WatchedVideoFilter.resolveScreen("FEwhat_to_watch", false, true));
        assertEquals(Screen.SEARCH, WatchedVideoFilter.resolveScreen("", true, false));
        assertEquals(Screen.CHANNEL, WatchedVideoFilter.resolveScreen("UC1234567890123456789012", false, false));
        // A page opened from the search results.
        assertEquals(Screen.CHANNEL, WatchedVideoFilter.resolveScreen("UC1234567890123456789012", true, false));
        assertNull(WatchedVideoFilter.resolveScreen("FEhistory", true, false));

        for (String browseId : new String[]{"FEhistory", "FElibrary", "VLPL123", "UCshort", ""}) {
            assertNull(WatchedVideoFilter.resolveScreen(browseId, false, false));
        }
    }
}
