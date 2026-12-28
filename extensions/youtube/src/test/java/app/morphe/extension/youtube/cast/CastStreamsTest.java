/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7235
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.cast;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Test;
import org.w3c.dom.Element;
import org.xml.sax.InputSource;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.TestEnvironment;
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.Format;
import app.morphe.extension.youtube.cast.CastStreams.Stream;

public class CastStreamsTest {
    private static final String AVC = "video/mp4; codecs=\"avc1.640028\"";
    private static final String VP9 = "video/webm; codecs=\"vp9\"";
    private static final String SIGNATURE = "synthetic-cast-signature";

    @BeforeClass
    public static void setUp() {
        TestEnvironment.bootstrap();
    }

    private static Stream video(int itag, String mimeType, int quality) {
        return new Stream(Format.newBuilder().setItag(itag).setMimeType(mimeType)
                .setUrl("https://example.com/stream?sig=" + SIGNATURE)
                .setWidth(quality * 16 / 9).setHeight(quality).setFps(30)
                .setBitrate(quality * 1000).build());
    }

    private static CastStreams streams(Stream... videos) {
        List<Stream> formats = new ArrayList<>(List.of(videos));
        formats.add(new Stream(Format.newBuilder().setItag(251).setMimeType("audio/webm; codecs=\"opus\"")
                .setBitrate(160000).setAudioSampleRate(48000).build()));
        formats.add(new Stream(Format.newBuilder().setItag(140).setMimeType("audio/mp4; codecs=\"mp4a.40.2\"")
                .setBitrate(128000).setAudioSampleRate(44100).build()));
        return new CastStreams("video", "Title", 30, "agent", formats, List.of());
    }

    private static List<Integer> itags(String manifest) throws Exception {
        var document = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new InputSource(new StringReader(manifest)));
        var representations = document.getElementsByTagName("Representation");
        List<Integer> result = new ArrayList<>();
        for (int i = 0; i < representations.getLength(); i++) {
            Element representation = (Element) representations.item(i);
            String id = representation.getAttribute("id");
            assertEquals("stream/" + id, representation.getElementsByTagName("BaseURL").item(0).getTextContent());
            result.add(Integer.parseInt(id));
        }
        return result;
    }

    @Test
    public void minimumAndMaximumAreInclusiveAndKeepBothAudioFormats() throws Exception {
        CastStreams streams = streams(video(137, AVC, 1080), video(136, AVC, 720),
                video(135, AVC, 480), video(160, AVC, 144));
        assertEquals(List.of(136, 135, 251, 140), itags(streams.dashManifest(720, CastCodecs.H264, 480)));
        assertEquals(List.of(136, 135, 160, 251, 140), itags(streams.dashManifest(720, CastCodecs.H264, 0)));
        assertEquals(List.of(136, 251, 140), itags(streams.dashManifest(720, CastCodecs.H264, 1080)));
    }

    @Test
    public void unavailableMinimumKeepsOnlyTheBestEligibleQuality() throws Exception {
        CastStreams streams = streams(video(248, VP9, 1080), video(135, AVC, 480), video(134, AVC, 360));
        assertEquals(List.of(135, 251, 140), itags(streams.dashManifest(1080, CastCodecs.H264, 720)));
        assertEquals(List.of(248, 251, 140), itags(streams.dashManifest(1080, CastCodecs.VP9, 720)));
    }

    @Test
    public void picksOneCodecFamilyByHighestAllowedQualityAndSkipsHdr() throws Exception {
        CastStreams streams = streams(video(337, "video/webm; codecs=\"vp9.2\"", 2160),
                video(271, VP9, 1440), video(248, VP9, 1080), video(137, AVC, 1080),
                video(247, VP9, 720), video(136, AVC, 720));
        assertEquals(List.of(271, 248, 251, 140), itags(streams.dashManifest(2160, CastCodecs.VP9, 1080)));
        assertEquals(List.of(137, 136, 251, 140), itags(streams.dashManifest(1080, CastCodecs.VP9, 720)));
        assertEquals(137, streams.progressiveVideo(2160).itag);
        assertEquals(140, streams.progressiveAudio().itag);
    }

    @Test
    public void noEligibleVideoDoesNotOverrideTheCapOrDropAudio() throws Exception {
        CastStreams streams = streams(video(137, AVC, 1080));
        assertEquals(List.of(251, 140), itags(streams.dashManifest(720, CastCodecs.H264, 720)));
    }

    @Test
    public void diagnosticsOnlyShowTheOfferedVideosWithoutSignedUrls() {
        Stream high = video(137, AVC, 1080);
        Stream low = video(160, AVC, 144);
        String manifest = streams(high, low).dashManifest(1080, CastCodecs.H264, 720);
        assertFalse(manifest.contains(SIGNATURE));
        assertTrue(Logger.getLogBuffer().stream()
                .anyMatch(line -> line.contains("Cast DASH video streams: [" + high + "]")));
        assertFalse(Logger.getLogBuffer().stream().anyMatch(line -> line.contains(SIGNATURE)));
    }
}
