/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3891
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

public class TranslatedCaptionPensPatchTest {
    private static final int DEFAULT_PEN = Integer.MIN_VALUE;

    @SuppressWarnings("ClassCanBeRecord")
    private static final class Track implements PreferredCaptionLanguagePatch.CaptionTrackInterface {
        final String vss;
        Track(String vss) { this.vss = vss; }
        @Override public String patch_getLanguageCode() { return "tr"; }
        @Override public String patch_getVssId() { return vss; }
    }

    @SuppressWarnings("ClassCanBeRecord")
    private static final class Request implements TranslatedCaptionPensPatch.CaptionRequestInterface {
        final Object track;
        Request(Object track) { this.track = track; }
        @Override public Object patch_getCaptionTrack() { return track; }
    }

    private static final Request ORIGINAL = new Request(new Track(".tr"));
    private static final Request TRANSLATED = new Request(new Track("t.en.tr"));

    @Test public void translatedTrackUsesDefaultPen() {
        TranslatedCaptionPensPatch.setParsedRequest(TRANSLATED);
        assertEquals(DEFAULT_PEN, TranslatedCaptionPensPatch.getPenId(7));
        assertEquals(DEFAULT_PEN, TranslatedCaptionPensPatch.getPenId(0));
    }

    @Test public void translatedTrackKeepsWindowStyleAndStillUsesDefaultPen() {
        var attributes = new org.xml.sax.helpers.AttributesImpl();
        attributes.addAttribute("", "ju", "ju", "CDATA", "1");
        attributes.addAttribute("", "pd", "pd", "CDATA", "1");
        attributes.addAttribute("", "wfc", "wfc", "CDATA", "1122867");
        attributes.addAttribute("", "wfo", "wfo", "CDATA", "96");
        try {
            TranslatedCaptionPensPatch.setParsedRequest(TRANSLATED);
            assertEquals(new NativeCaptionFormatting.WindowStyle(1, true, 0x112233, 96, 0, null),
                    NativeCaptionFormatting.readWindowStyle(attributes, null));
            assertEquals(DEFAULT_PEN, TranslatedCaptionPensPatch.getPenId(7));
        } finally {
            TranslatedCaptionPensPatch.setParsedRequest(null);
        }
    }

    @Test public void originalTrackParsedAfterTranslatedKeepsPens() {
        // Cached original tracks are parsed without a new url request.
        TranslatedCaptionPensPatch.setParsedRequest(TRANSLATED);
        TranslatedCaptionPensPatch.setParsedRequest(ORIGINAL);
        assertEquals(7, TranslatedCaptionPensPatch.getPenId(7));
    }

    @Test public void otherRequestsKeepPens() {
        TranslatedCaptionPensPatch.setParsedRequest(TRANSLATED);
        TranslatedCaptionPensPatch.setParsedRequest(new Object());
        assertEquals(7, TranslatedCaptionPensPatch.getPenId(7));

        TranslatedCaptionPensPatch.setParsedRequest(TRANSLATED);
        TranslatedCaptionPensPatch.setParsedRequest(new Request("not a track"));
        assertEquals(7, TranslatedCaptionPensPatch.getPenId(7));

        TranslatedCaptionPensPatch.setParsedRequest(TRANSLATED);
        TranslatedCaptionPensPatch.setParsedRequest(null);
        assertEquals(7, TranslatedCaptionPensPatch.getPenId(7));
    }

    @Test public void failedNativeGetterClearsPreviousTranslationState() {
        TranslatedCaptionPensPatch.setParsedRequest(TRANSLATED);
        TranslatedCaptionPensPatch.setParsedRequest((TranslatedCaptionPensPatch.CaptionRequestInterface) () -> {
            throw new IllegalStateException("getter unavailable");
        });
        assertEquals(7, TranslatedCaptionPensPatch.getPenId(7));
        TranslatedCaptionPensPatch.setParsedRequest(TRANSLATED);
        TranslatedCaptionPensPatch.setParsedRequest((TranslatedCaptionPensPatch.CaptionRequestInterface) () -> {
            throw new NoSuchMethodError("native ABI changed");
        });
        assertEquals(7, TranslatedCaptionPensPatch.getPenId(7));
    }

    @Test public void concurrentParsersDoNotShareState() throws Exception {
        CountDownLatch bothSet = new CountDownLatch(2);
        AtomicInteger translatedPen = new AtomicInteger();
        AtomicInteger originalPen = new AtomicInteger();

        Thread translated = new Thread(() -> {
            TranslatedCaptionPensPatch.setParsedRequest(TRANSLATED);
            bothSet.countDown();
            awaitQuietly(bothSet);
            translatedPen.set(TranslatedCaptionPensPatch.getPenId(7));
        });
        Thread original = new Thread(() -> {
            TranslatedCaptionPensPatch.setParsedRequest(ORIGINAL);
            bothSet.countDown();
            awaitQuietly(bothSet);
            originalPen.set(TranslatedCaptionPensPatch.getPenId(7));
        });
        translated.start();
        original.start();
        translated.join();
        original.join();

        assertEquals(DEFAULT_PEN, translatedPen.get());
        assertEquals(7, originalPen.get());
    }

    private static final String PUBLISHER = """
            <timedtext format="3">
              <head>
                <wp id="9" ap="2" ah="80" av="15"/>
                <ws id="4" ju="2" pd="1" wfc="1122867" wfo="0"/>
                <pen id="7" fc="#FFFFFF" fo="190" bc="#000000" bo="0" fs="3" et="4" ec="#123456"/>
                <pen id="8" fc="#FF3399" fo="0"/>
              </head>
              <body>
                <p t="0" d="500" wp="9" ws="4" p="7">Bir &amp; iki</p>
                <p t="500" d="500" wp="9" ws="4" p="8">Üç</p>
              </body>
            </timedtext>
            """;

    @Test public void visibleCueWidePenRetainsNativePlacementAndOriginalInput() throws Exception {
        try {
            TranslatedCaptionPensPatch.setParsedRequest(TRANSLATED);
            assertPublisherInputUnchanged(PUBLISHER);
            assertEquals(7, TranslatedCaptionPensPatch.getPenId(7));
            assertEquals(DEFAULT_PEN, TranslatedCaptionPensPatch.getPenId(8));
            assertEquals(DEFAULT_PEN, TranslatedCaptionPensPatch.getPenId(0));
            assertTrue(TranslatedCaptionPensPatch.preservesPublisherPens());

            var attributes = new org.xml.sax.helpers.AttributesImpl();
            attributes.addAttribute("", "fc", "fc", "CDATA", "#FFFFFF");
            attributes.addAttribute("", "id", "id", "CDATA", "7");
            assertEquals("#ffffff", TranslatedCaptionPensPatch.explicitForegroundColor("#FFFFFF", attributes));
            attributes.setValue(1, "8");
            assertEquals("#FFFFFF", TranslatedCaptionPensPatch.explicitForegroundColor("#FFFFFF", attributes));

            assertPublisherInputUnchanged(PUBLISHER.replace(" p=\"7\">Bir &amp; iki",
                    "><s p=\"7\">Bir &amp; iki</s>"));
            assertEquals(7, TranslatedCaptionPensPatch.getPenId(7));
        } finally {
            TranslatedCaptionPensPatch.setParsedRequest(null);
        }
    }

    @Test public void layeredSegmentedAndUnprovenPensKeepNativeFallback() throws Exception {
        try {
            TranslatedCaptionPensPatch.setParsedRequest(TRANSLATED);
            for (String unsupported : new String[]{
                    PUBLISHER.replace("Bir &amp; iki", "<s p=\"7\">Bir</s><s p=\"8\"> iki</s>"),
                    PUBLISHER.replace("Bir &amp; iki", "<s t=\"0\">Bir</s> iki"),
                    PUBLISHER.replace("t=\"500\"", "t=\"0\""),
                    PUBLISHER.replace("fo=\"190\"", "fo=\"1\""),
                    PUBLISHER.replace("fc=\"#FFFFFF\"", "fc=\"#000000\""),
                    PUBLISHER.replace("fs=\"3\"", "fs=\"3\" rb=\"1\""),
                    PUBLISHER.replace("id=\"8\"", "id=\"7\""),
                    PUBLISHER.replace("id=\"8\"", "id=\"8\" p=\"7\""),
                    "<timedtext>",
            }) {
                assertPublisherInputUnchanged(PUBLISHER);
                assertEquals(7, TranslatedCaptionPensPatch.getPenId(7));
                assertPublisherInputUnchanged(unsupported);
                assertEquals(DEFAULT_PEN, TranslatedCaptionPensPatch.getPenId(7));
                assertFalse(TranslatedCaptionPensPatch.preservesPublisherPens());
            }
        } finally {
            TranslatedCaptionPensPatch.setParsedRequest(null);
        }
    }

    @Test public void publisherPensDoNotCarryOverToOtherParserPaths() throws Exception {
        try {
            TranslatedCaptionPensPatch.setParsedRequest(TRANSLATED);
            assertPublisherInputUnchanged(PUBLISHER);
            assertEquals(7, TranslatedCaptionPensPatch.getPenId(7));
            var input = new ByteArrayInputStream(PUBLISHER.getBytes(StandardCharsets.UTF_8));
            TranslatedCaptionPensPatch.repairInput(input).close();
            assertEquals(DEFAULT_PEN, TranslatedCaptionPensPatch.getPenId(7));

            assertPublisherInputUnchanged(PUBLISHER);
            TranslatedCaptionPensPatch.setParsedRequest(new Request(new Track("ta.en.tr")));
            assertPublisherInputUnchanged(PUBLISHER);
            assertEquals(DEFAULT_PEN, TranslatedCaptionPensPatch.getPenId(7));
        } finally {
            TranslatedCaptionPensPatch.setParsedRequest(null);
        }
    }

    private static void assertPublisherInputUnchanged(String xml) throws Exception {
        byte[] source = xml.getBytes(StandardCharsets.UTF_8);
        // The JVM has no patch-installed capability flag. Exercise the installed parser path explicitly.
        var repair = TranslatedCaptionPensPatch.class.getDeclaredMethod(
                "repairInput", java.io.InputStream.class, boolean.class, boolean.class);
        repair.setAccessible(true);
        var publisher = TranslatedCaptionPensPatch.class.getDeclaredField("isTranslatedPublisherTrack");
        publisher.setAccessible(true);
        boolean preservePublisher = Boolean.TRUE.equals(((ThreadLocal<?>) publisher.get(null)).get());
        try (var stream = (java.io.InputStream) repair.invoke(
                null, new ByteArrayInputStream(source), preservePublisher, false)) {
            assertArrayEquals(source, stream.readAllBytes());
        }
    }

    @Test public void uninstalledPublisherBridgeKeepsNativePenFallback() throws Exception {
        try {
            TranslatedCaptionPensPatch.setParsedRequest(TRANSLATED);
            try (var stream = TranslatedCaptionPensPatch.repairPublisherInput(
                    new ByteArrayInputStream(PUBLISHER.getBytes(StandardCharsets.UTF_8)))) {
                assertArrayEquals(PUBLISHER.getBytes(StandardCharsets.UTF_8), stream.readAllBytes());
            }
            assertEquals(DEFAULT_PEN, TranslatedCaptionPensPatch.getPenId(7));
            assertFalse(TranslatedCaptionPensPatch.preservesPublisherPens());
        } finally {
            TranslatedCaptionPensPatch.setParsedRequest(null);
        }
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException ex) {
            throw new RuntimeException(ex);
        }
    }

    @Test public void onlyExplicitPureWhiteBypassesTheLegacyDefaultSentinel() {
        var attributes = new org.xml.sax.helpers.AttributesImpl();
        assertEquals("#FFFFFF", TranslatedCaptionPensPatch.explicitForegroundColor("#FFFFFF", attributes));

        attributes.addAttribute("", "fc", "fc", "CDATA", "#FFFFFF");
        assertEquals("#ffffff", TranslatedCaptionPensPatch.explicitForegroundColor("#FFFFFF", attributes));

        attributes.setValue(0, "#FEFEFE");
        assertEquals("#FEFEFE", TranslatedCaptionPensPatch.explicitForegroundColor("#FEFEFE", attributes));
    }

    @Test public void explicitWhiteDoesNotChangeTheTranslatedPenFallback() throws Exception {
        var field = TranslatedCaptionPensPatch.class.getDeclaredField("isAutoTranslatedTrack");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        var translating = (ThreadLocal<Boolean>) field.get(null);
        var attributes = new org.xml.sax.helpers.AttributesImpl();
        attributes.addAttribute("", "fc", "fc", "CDATA", "#FFFFFF");
        try {
            translating.set(true);
            assertEquals("#FFFFFF", TranslatedCaptionPensPatch.explicitForegroundColor("#FFFFFF", attributes));
        } finally {
            translating.remove();
        }
    }
}
