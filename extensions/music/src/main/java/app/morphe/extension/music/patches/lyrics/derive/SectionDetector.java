/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2269
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.derive;

import android.os.Looper;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;

import app.morphe.extension.music.patches.lyrics.DownloadLyricsSync;
import app.morphe.extension.music.patches.lyrics.LyricsManager;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.storage.DownloadedLyricsStore;
import app.morphe.extension.music.patches.lyrics.storage.LyricsCache;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Asks the AI which part of the song each lyric line belongs to, only for lyrics that ship
 * without any section of their own: a provider-published label beats one inferred from the text.
 * The answer names only the line opening a section, mapping straight onto {@link LyricsLine#songPart()}.
 */
public final class SectionDetector {

    private static final ExecutorService executor = Executors.newCachedThreadPool();

    private static final String SKIP = "SKIP";

    private SectionDetector() {
    }

    /**
     * Whether sections are detected with AI. The setting keeps its value while showing sections
     * or lyrics is turned off, so its availability is checked too.
     */
    public static boolean isEnabled() {
        return Settings.LYRICS_USE_AI_SECTION.get() && Settings.LYRICS_USE_AI_SECTION.isAvailable();
    }

    public static boolean needsDetection(@Nullable Lyrics lyrics) {
        if (lyrics == null || lyrics.isEmpty() || lyrics == Lyrics.NOT_FOUND) {
            return false;
        }
        for (LyricsLine line : lyrics.lines()) {
            String part = line.songPart();
            if (part != null && !part.isEmpty()) {
                return false;
            }
        }
        return true;
    }

    /** Runs inline for background work; posts to the main thread only for foreground callers. */
    private static void deliver(Runnable action, boolean background) {
        if (background || Looper.myLooper() == Looper.getMainLooper()) {
            action.run();
        } else {
            Utils.runOnMainThread(action);
        }
    }

    public static void detect(TrackInfo track, Lyrics lyrics, BooleanSupplier stillWanted,
                              Callback callback) {
        // Sections of downloaded lyrics are saved with them, for offline playback.
        final String videoId = DownloadLyricsSync.isEnabled()
                ? LyricsManager.getInstance().getActiveVideoId()
                : null;
        detectInternal(track, lyrics, videoId, false, stillWanted, callback);
    }

    /**
     * Background form used by the offline download sync: same cache and AI request as the
     * foreground form, saved under the explicitly captured {@code videoId}.
     */
    public static void detectInBackground(TrackInfo track, Lyrics lyrics, @Nullable String videoId,
                                          BooleanSupplier stillWanted, Callback callback) {
        detectInternal(track, lyrics, videoId, true, stillWanted, callback);
    }

    private static void detectInternal(TrackInfo track, Lyrics lyrics, @Nullable String videoId,
                                       boolean background, BooleanSupplier stillWanted,
                                       Callback callback) {
        List<LyricsLine> lines = lyrics.lines();
        final List<String> texts = new ArrayList<>(lines.size());
        for (LyricsLine line : lines) {
            texts.add(line.text());
        }
        final String source = lyrics.providerName();

        executor.execute(() -> {
            try {
                if (!stillWanted.getAsBoolean()) {
                    deliver(() -> callback.onSections(null), background);
                    return;
                }
                List<String> cached = LyricsCache.getSectionAI(track, source, texts);
                if (hasAnySection(cached)) {
                    final List<String> result = cached;
                    deliver(() -> callback.onSections(result), background);
                    return;
                }

                final LyricsAiEndpointConfig.Endpoint endpoint = LyricsAiEndpointConfig.effective(
                        LyricsAiEndpointConfig.Feature.SECTION);
                if (!OpenAIClient.fitsOneRequest(texts)) {
                    deliver(() -> callback.onSections(null), background);
                    return;
                }
                final String prompt = OpenAIClient.renderPrompt(
                        Settings.LYRICS_AI_SECTION_PROMPT.get(), "section",
                        "", track.title(), track.artist(), texts);

                // First try the configured cloud endpoint. Only a failed request (no
                // response) falls through to on-device Gemini Nano; a non-null answer,
                // even an all-SKIP "no sections" one, stands and is not re-asked on device.
                String response = null;
                try {
                    response = OpenAIClient.request(endpoint, prompt);
                } catch (Exception ex) {
                    Logger.printDebug(() -> "Section AI request failed, trying on-device", ex);
                }
                List<String> detected = response == null
                        ? null : OpenAIClient.mapResponse(response, texts);
                if (response == null) {
                    detected = onDeviceDetect(prompt, texts);
                }
                if (hasAnySection(detected)) {
                    LyricsCache.putSectionAI(track, source, texts, detected);
                    if (DownloadedLyricsStore.matchesLines(videoId, texts)) {
                        DownloadedLyricsStore.saveSections(videoId, detected);
                    }
                } else {
                    detected = null;
                }
                final List<String> result = detected;
                deliver(() -> callback.onSections(result), background);
            } catch (Exception ex) {
                Logger.printException(() -> "detect failure", ex);
                deliver(() -> callback.onSections(null), background);
            }
        });
    }

    /**
     * Last-resort detection with the on-device model. Returns null when it is not installed or
     * its answer is unusable, so the caller reports no sections rather than a broken label.
     */
    @Nullable
    private static List<String> onDeviceDetect(String prompt, List<String> lines) {
        final String response = app.morphe.extension.assistant.LyricsGenerativeAiBridge.generate(
                app.morphe.extension.shared.Utils.getContext(), prompt);
        return response == null ? null : OpenAIClient.mapResponse(response, lines);
    }

    /** Only the lines the AI named keep a label, which is how the view already reads a section. */
    @Nullable
    public static Lyrics applySections(Lyrics lyrics, @Nullable List<String> sections) {
        if (sections == null) {
            return null;
        }
        List<LyricsLine> lines = lyrics.lines();
        List<LyricsLine> out = new ArrayList<>(lines.size());
        boolean changed = false;
        for (int i = 0; i < lines.size(); i++) {
            LyricsLine line = lines.get(i);
            String label = getLabel(sections, i);
            if (Objects.equals(label, line.songPart())) {
                out.add(line);
                continue;
            }
            changed = true;
            out.add(new LyricsLine(line.startTimeMs(), line.endTimeMs(), line.text(),
                    line.words(), line.agentId(), line.isDuet(), line.isBG(), label));
        }
        if (!changed) {
            return null;
        }
        return new Lyrics(out, lyrics.providerName(), lyrics.synced(),
                lyrics.romanization(), lyrics.translations(), lyrics.romanizations(),
                lyrics.songwriters(), lyrics.credits(), lyrics.rawFormat(),
                lyrics.formatType(), lyrics.sourceUrl(), lyrics.about(), lyrics.agentNames());
    }

    /** {@return true when {@code label} is empty or an AI skip placeholder (e.g. {@code "SKIP: ..."})} */
    public static boolean isSkipLabel(@Nullable String label) {
        if (OpenAIClient.isSkipToken(label)) {
            return true;
        }
        String t = label.trim();
        return t.regionMatches(true, 0, SKIP, 0, SKIP.length())
                && (t.length() == SKIP.length() || Character.isWhitespace(t.charAt(SKIP.length())));
    }

    private static boolean hasAnySection(@Nullable List<String> sections) {
        if (sections == null) {
            return false;
        }
        for (int i = 0; i < sections.size(); i++) {
            if (getLabel(sections, i) != null) {
                return true;
            }
        }
        return false;
    }

    @Nullable
    private static String getLabel(List<String> sections, int i) {
        String label = i < sections.size() ? sections.get(i) : null;
        if (label != null) {
            label = label.trim();
            // mapLines already turns a skipped line into an empty entry; SKIP placeholders are
            // rejected here too so cached or unparsed answers cannot become section labels.
            if (isSkipLabel(label)) {
                label = null;
            }
        }
        return label;
    }

    public interface Callback {
        void onSections(@Nullable List<String> sections);
    }
}
