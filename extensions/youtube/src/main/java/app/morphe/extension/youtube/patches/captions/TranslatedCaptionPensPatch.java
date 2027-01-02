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

    /** Both the response and file-cache entry points replace the request on this parser thread. */
    private static final class ParseState {
        boolean translated, automatic, publisher;
        @Nullable Set<Integer> visiblePens;
        @Nullable CaptionTracks.Track source;
    }
    private static final ThreadLocal<ParseState> parsing = ThreadLocal.withInitial(ParseState::new);

    static boolean isParsedAutomatic() { return parsing.get().automatic; }
    static boolean isAutoTranslated() { return parsing.get().translated; }

    /**
     * Injection point.
     *
     * <p>Called before a request response or a cached caption file is parsed.
     *
     * @param request Caption request, or any other request handled by the same code.
     */
    public static void setParsedRequest(@Nullable Object request) {
        setParsedRequest(request, true);
    }

    // A file has no request URL. Its VSS identifies local formatting only, never a network source.
    private static boolean downloadedAsr(String vss, @Nullable String language) {
        if (language == null || !CaptionLanguage.isLanguageCode(language)) return false;
        if (vss.startsWith("ta.") && vss.endsWith("." + language)) {
            String source = vss.substring(1, vss.length() - language.length() - 1);
            return source.startsWith("a.") && AutoTranslateCaptionsPatch.matchesVss(source, null);
        }
        return vss.startsWith("a.") && AutoTranslateCaptionsPatch.matchesVss(vss, language);
    }

    public static void setResponseParsedRequest(@Nullable Object request) {
        setParsedRequest(request, false);
    }

    private static void setParsedRequest(@Nullable Object request, boolean fromFile) {
        if (!CaptionsActive.captions()) return;
        boolean translated = false;
        boolean automatic = false;
        boolean publisher = false;
        CaptionTracks.Track source = null;
        PreferredCaptionLanguagePatch.CaptionTrackInterface parsedTrack = null;
        try {
            if (request instanceof CaptionRequestInterface captionRequest
                    && captionRequest.patch_getCaptionTrack() instanceof PreferredCaptionLanguagePatch.CaptionTrackInterface track) {
                String vssId = track.patch_getVssId();
                // Auto-translated vss ids are "t" + source vss id + "." + language code.
                translated = vssId.startsWith("t");
                if (StableCaptionBlocks.isEnabled()) source = CaptionTracks.track(track);
                if (source != null) {
                    automatic = source.automatic;
                } else if (track instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface autoTrack) {
                    String url = autoTrack.patch_getUrl();
                    automatic = fromFile && "".equals(url)
                            ? downloadedAsr(vssId, track.patch_getLanguageCode())
                            : AutoTranslateCaptionsPatch.isAutomaticCaption(vssId, url);
                }
                publisher = translated && !automatic && vssId.startsWith("t.");
                parsedTrack = track;
            }
        } catch (RuntimeException | LinkageError ex) {
            Logger.printException(() -> "setParsedRequest failure: " + ex.getClass().getSimpleName());
        }
        // A failed native getter must not leave the previous track state enabled.
        ParseState state = parsing.get();
        state.visiblePens = null;
        PublisherCaptionPolicy.resetParsing();
        state.publisher = publisher;
        state.translated = translated;
        state.automatic = automatic;
        state.source = source;
        StableCaptionBlocks.setAutomaticTrack(automatic, state.source != null);
        if (CaptionWidthTrace.enabled()) {
            CaptionWidthTrace.parser(request instanceof CaptionRequestInterface ? request : null,
                    fromFile ? "file-cache" : "response", parsedTrack);
            CaptionWidthTrace.log("track", "hasTrack=" + (parsedTrack != null)
                    + " automatic=" + automatic + " translated=" + translated);
        }
    }

    /** Injection point. Repair only the paths supported by the installed parser hooks. */
    @Nullable
    public static InputStream repairPublisherInput(@Nullable InputStream input) throws IOException {
        if (!CaptionsActive.captions()) return input;
        return repairInput(input, CaptionAppearanceStyle.isPatchIncluded(), DarkTextCaptionPair.isPatchIncluded());
    }

    @Nullable
    static InputStream repairInput(@Nullable InputStream input, boolean publisherBridge,
                                   boolean darkPairBridge) throws IOException {
        ParseState state = parsing.get();
        final boolean publisher = publisherBridge && state.publisher;
        state.visiblePens = null;
        PublisherCaptionPolicy.resetParsing();
        final boolean repair = state.translated && state.automatic;
        final boolean darkPair = darkPairBridge && !state.translated;
        if (darkPairBridge) DarkTextCaptionPair.finish();
        if (input == null || (!publisher && !repair && !darkPair
                && !StableCaptionBlocks.isCapturing())) return input;
        CaptionInputReplay.Copy copy = CaptionInputReplay.copy(input, CaptionXml.MAX_BYTES);
        if (!copy.complete) {
            if (CaptionWidthTrace.enabled()) CaptionWidthTrace.log("diag-input",
                    "request=" + CaptionWidthTrace.parserRequest() + " status=incomplete");
            return copy.input;
        }
        Document document = CaptionXml.read(copy.bytes);
        var authority = PublisherCaptionPolicy.capture(document, state.automatic);
        // Capture the source captions before the repair removes events from the document.
        CaptionTracks.Track source = state.source;
        state.source = null;
        StableCaptionBlocks.capture(document, source);
        if (authority == PublisherCaptionPolicy.Authority.UNRESOLVED) return copy.input;
        if (darkPair) DarkTextCaptionPair.capture(document);
        if (publisher) {
            Set<Integer> pens = TranslatedPublisherPenPolicy.visiblePens(document);
            if (!pens.isEmpty()) state.visiblePens = pens;
        }
        byte[] repaired = repair
                ? TranslatedRollingCaptionPolicy.repair(copy.bytes, document)
                : darkPair && !state.automatic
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
        return parsing.get().visiblePens != null;
    }

    /** The legacy pen treats uppercase white as an unset color. Keep explicitly authored white. */
    public static String explicitForegroundColor(String color, Attributes attributes) {
        if (!CaptionsActive.captions() || !"#FFFFFF".equals(color) || !"#FFFFFF".equals(attributes.getValue("fc"))) return color;
        if (!isAutoTranslated()) return "#ffffff";
        Set<Integer> pens = parsing.get().visiblePens;
        if (pens != null) {
            try {
                if (pens.contains(Integer.parseInt(attributes.getValue("id")))) return "#ffffff";
            } catch (NumberFormatException ex) {
                Logger.printDebug(() -> "Invalid pen id: " + ex.getClass().getSimpleName());
                // Leave the native default in place for an undefined pen.
            }
        }
        return color;
    }

    /** Apply the parsed script offset using the same styled text passed to the native row. */
    public static void applyScriptOffset(SpannableStringBuilder text, int offset) {
        if (CaptionsActive.captions() && !isAutoTranslated()) applyScriptOffsetToRange(text, 0, text.length(), offset);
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
        if (!CaptionsActive.captions() || !isAutoTranslated()) return penId;
        Set<Integer> pens = parsing.get().visiblePens;
        return pens != null && pens.contains(penId) ? penId : DEFAULT_PEN_ID;
    }
}
