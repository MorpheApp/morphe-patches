/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/3837
 * https://github.com/MorpheApp/morphe-patches/pull/3891
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.SubscriptSpan;
import android.text.style.SuperscriptSpan;

import androidx.annotation.Nullable;

import org.w3c.dom.Document;
import org.xml.sax.Attributes;

import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Set;

import app.morphe.extension.shared.Logger;


@SuppressWarnings("unused")
public class TranslatedCaptionPensPatch {

    /**
     * Interface to use obfuscated methods.
     */
    public interface CaptionRequestInterface {
        // Method is added during patching.

        /**
         * @return The requested object. A caption track if this is a caption request.
         */
        @Nullable
        Object patch_getCaptionTrack();
    }

    /**
     * Pen id that is never declared by a timed text document.
     * Looking it up returns the default pen, which uses the user caption style.
     */
    private static final int DEFAULT_PEN_ID = Integer.MIN_VALUE;

    /**
     * If the caption track parsed on the current thread is auto-translated.
     * Caption tracks are parsed on background threads, and different tracks can be parsed at the same time.
     */
    private static final ThreadLocal<Boolean> isAutoTranslatedTrack = new ThreadLocal<>();

    /**
     * If the caption track parsed on the current thread is an automatic caption track.
     */
    private static final ThreadLocal<Boolean> isParsedAutomaticTrack = new ThreadLocal<>();

    private static final ThreadLocal<Boolean> isTranslatedPublisherTrack = new ThreadLocal<>();
    private static final ThreadLocal<Set<Integer>> visiblePublisherPens = new ThreadLocal<>();

    static boolean isParsedAutomatic() {
        return Boolean.TRUE.equals(isParsedAutomaticTrack.get());
    }

    static boolean isAutoTranslated() {
        return Boolean.TRUE.equals(isAutoTranslatedTrack.get());
    }

    /**
     * Injection point.
     *
     * <p>Called before a request response or a cached caption file is parsed.
     *
     * @param request Caption request, or any other request handled by the same code.
     */
    public static void setParsedRequest(@Nullable Object request) {
        setParsedRequest(request, "file-cache");
    }

    public static void setResponseParsedRequest(@Nullable Object request) {
        setParsedRequest(request, "response");
    }

    private static void setParsedRequest(@Nullable Object request, String path) {
        boolean translated = false;
        boolean automatic = false;
        boolean publisher = false;
        PreferredCaptionLanguagePatch.CaptionTrackInterface parsedTrack = null;
        try {
            if (request instanceof CaptionRequestInterface captionRequest
                    && captionRequest.patch_getCaptionTrack() instanceof PreferredCaptionLanguagePatch.CaptionTrackInterface track) {
                parsedTrack = track;
                String vssId = track.patch_getVssId();
                // Auto-translated vss ids are "t" + source vss id + "." + language code.
                translated = vssId.startsWith("t");
                automatic = track instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface autoTrack
                        && AutoTranslateCaptionsPatch.isAutomaticCaption(vssId, autoTrack.patch_getUrl());
                publisher = translated && !automatic && vssId.startsWith("t.");
            }
        } catch (RuntimeException | LinkageError ex) {
            Logger.printException(() -> "setParsedRequest failure", ex);
        }
        // A failed native getter must not leave the previous track state enabled.
        visiblePublisherPens.remove();
        PublisherCaptionPolicy.resetParsing();
        isTranslatedPublisherTrack.set(publisher);
        isAutoTranslatedTrack.set(translated);
        isParsedAutomaticTrack.set(automatic);
        CaptionTracks.setTrack(parsedTrack);
        StableCaptionBlocks.setAutomaticTrack(automatic);
        if (CaptionWidthTrace.enabled()) {
            CaptionWidthTrace.parser(request, path, parsedTrack);
            CaptionWidthTrace.log("track", "hasTrack=" + (parsedTrack != null)
                    + " automatic=" + automatic + " translated=" + translated);
        }
    }

    /**
     * Injection point.
     *
     * <p>Called before a caption track file is decoded.
     */
    public static InputStream repairInput(@Nullable InputStream input) throws IOException {
        return repairInput(input, false, false);
    }

    /** Parser behavior follows the native hooks that were actually installed. */
    public static InputStream repairPublisherInput(@Nullable InputStream input) throws IOException {
        return repairInput(input, CaptionAppearanceStyle.isPatchIncluded()
                        && Boolean.TRUE.equals(isTranslatedPublisherTrack.get()),
                DarkTextCaptionPair.isPatchIncluded());
    }

    private static InputStream repairInput(@Nullable InputStream input, boolean publisher, boolean darkPairBridge) throws IOException {
        visiblePublisherPens.remove();
        PublisherCaptionPolicy.resetParsing();
        boolean repair = isAutoTranslated() && isParsedAutomatic();
        boolean darkPair = darkPairBridge && !isAutoTranslated();
        if (darkPairBridge) DarkTextCaptionPair.finish();
        if (input == null || (!publisher && !repair && !darkPair
                && !StableCaptionBlocks.isCapturing() && !CaptionTracks.observing())) return input;
        CaptionInputReplay.Copy copy = CaptionInputReplay.copy(input, CaptionXml.MAX_BYTES);
        if (!copy.complete) {
            if (CaptionWidthTrace.enabled()) CaptionWidthTrace.log("diag-input",
                    "request=" + CaptionWidthTrace.parserRequest() + " status=incomplete");
            return copy.input;
        }
        Document document = CaptionXml.read(copy.bytes);
        PublisherCaptionPolicy.capture(document, isParsedAutomatic());
        // Capture the source captions before the repair removes events from the document.
        StableCaptionBlocks.capture(document);
        if (darkPair) DarkTextCaptionPair.capture(document);
        if (publisher) {
            Set<Integer> pens = TranslatedPublisherPenPolicy.visiblePens(document);
            if (!pens.isEmpty()) visiblePublisherPens.set(pens);
        }
        byte[] repaired = repair
                ? TranslatedRollingCaptionPolicy.repair(copy.bytes, document)
                : darkPair && !isParsedAutomatic()
                    ? PublisherCaptionLayers.repair(copy.bytes, document)
                    : copy.bytes;
        if (repaired == copy.bytes) return copy.input;
        return new FilterInputStream(new ByteArrayInputStream(repaired)) {
            @Override
            public void close() throws IOException {
                try {
                    super.close();
                } finally {
                    input.close();
                }
            }
        };
    }

    static boolean preservesPublisherPens() {
        return visiblePublisherPens.get() != null;
    }

    /** The legacy pen treats uppercase white as an unset color. Keep explicitly authored white. */
    public static String explicitForegroundColor(String color, Attributes attributes) {
        if (!"#FFFFFF".equals(color) || !"#FFFFFF".equals(attributes.getValue("fc"))) return color;
        if (!isAutoTranslated()) return "#ffffff";
        Set<Integer> pens = visiblePublisherPens.get();
        if (pens != null) {
            try {
                if (pens.contains(Integer.parseInt(attributes.getValue("id")))) return "#ffffff";
            } catch (NumberFormatException ex) {
                Logger.printDebug(() -> "Invalid pen id", ex);
                // Leave the native default in place for an undefined pen.
            }
        }
        return color;
    }

    /** Apply the parsed script offset using the same styled text passed to the native row. */
    public static void applyScriptOffset(SpannableStringBuilder text, int offset) {
        if (!isAutoTranslated()) applyScriptOffsetToRange(text, 0, text.length(), offset);
    }

    static void applyScriptOffsetToRange(Spannable text, int start, int end, int offset) {
        if ((offset != 0 && offset != 2) || start == end) return;
        text.setSpan(offset == 0 ? new SubscriptSpan() : new SuperscriptSpan(),
                start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    /**
     * Injection point.
     *
     * <p>Auto-translated tracks keep the pen ids of the original track, but the translated text
     * does not line up with the original styled segments. Channels that use an invisible pen
     * for padding characters can end up with the entire translated line using that pen,
     * which shows only the caption background.
     *
     * @param penId Pen id of a timed text element.
     * @return The pen id to use.
     */
    public static int getPenId(int penId) {
        if (!isAutoTranslated()) return penId;
        Set<Integer> pens = visiblePublisherPens.get();
        return pens != null && pens.contains(penId) ? penId : DEFAULT_PEN_ID;
    }
}
