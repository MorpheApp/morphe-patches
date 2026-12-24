/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.shared;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.TestEnvironment;

public class VideoInformationTest {

    private static final String VIDEO_ID = "aqz-KE-bpKQ";

    private static final List<String> newVideoIds = new ArrayList<>();

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
        VideoInformation.addVideoIdListener(newVideoIds::add);
    }

    @Before
    public void forgetVideoId() throws ReflectiveOperationException {
        Field videoId = VideoInformation.class.getDeclaredField("videoId");
        videoId.setAccessible(true);
        videoId.set(null, null);
        newVideoIds.clear();
    }

    @Test
    public void videoIdNotSetYetIsNotLocalFile() {
        assertEquals("", VideoInformation.getVideoId());
        assertFalse(VideoInformation.isLocalFile());
    }

    @Test
    public void localFileAsFirstTrack() {
        VideoInformation.setVideoId("");
        assertTrue(VideoInformation.isLocalFile());
        assertEquals("", VideoInformation.getVideoId());
        assertEquals("Listeners are told, since the track is now known", List.of(""), newVideoIds);
    }

    @Test
    public void localFileAfterStreamedTrackAndBack() {
        VideoInformation.setVideoId(VIDEO_ID);
        assertFalse(VideoInformation.isLocalFile());

        VideoInformation.setVideoId("");
        assertTrue(VideoInformation.isLocalFile());

        VideoInformation.setVideoId(VIDEO_ID);
        assertFalse(VideoInformation.isLocalFile());
        assertEquals(List.of(VIDEO_ID, "", VIDEO_ID), newVideoIds);
    }
}
