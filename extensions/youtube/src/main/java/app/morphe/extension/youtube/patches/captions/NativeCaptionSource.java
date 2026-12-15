/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/4149
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

/** Reads complete native phrases once. Each retained interval already has its final timing. */
final class NativeCaptionSource {
    private static final int MAX_ATOMS = 20000, MAX_TEXT_UNITS = 4096;
    // Retain at most 8 MiB of UTF-16 payload. Bound normalization separately for repeated reveal events.
    private static final int MAX_RETAINED_UNITS = 4 * 1024 * 1024;
    private static final int MAX_SAMPLED_UNITS = 16 * 1024 * 1024;
    private static final int MAX_NATIVE_EVENTS = 80000;
    private static final long MAX_NATIVE_CUE_SAMPLES = 1000000;
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private NativeCaptionSource() {}

    /** Uses native complete cue text for translation; word-reveal events do not become fragments. */
    @Nullable
    static List<CaptionInterval.Text> read(StableCaptionBlocks.Timeline timeline,
                                           BooleanSupplier current) {
        List<Long> times = timeline.patch_getCaptionEventTimes();
        if (times.size() < 2 || times.size() > MAX_NATIVE_EVENTS) return null;
        List<CaptionInterval.Text> intervals = new ArrayList<>();
        long cueSamples = 0;
        int sampled = 0, retained = 0;
        for (int i = 0; i < times.size() - 1; i++) {
            if ((i & 63) == 0 && !current.getAsBoolean()) return null;
            final long start = times.get(i), end = times.get(i + 1);
            if (start < 0 || end <= start) return null;
            List<?> cues = timeline.patch_getOriginalCaptions(start);
            if (cues == null) return null;
            if (cues.isEmpty()) continue;
            // Bound the actual visits. A single busy event does not imply
            // that every other event has the same number of windows.
            cueSamples += cues.size();
            if (cueSamples > MAX_NATIVE_CUE_SAMPLES) return null;
            String first = null;
            Set<String> texts = null;
            int characters = 0;
            for (Object item : cues) {
                if (!(item instanceof StableCaptionBlocks.Cue cue) || !cue.patch_isCaptionVisible()) continue;
                CharSequence full = cue.patch_getOriginalCaptionFull();
                if (full == null) continue;
                if (full.length() > MAX_TEXT_UNITS) return null;
                sampled += full.length();
                if (sampled > MAX_SAMPLED_UNITS) return null;
                String text = WHITESPACE.matcher(full.toString().replace("\ufeff", "")).replaceAll(" ");
                // Publisher padding can surround a cue. Inside the cue, U+200B can mark a word boundary.
                int left = 0, right = text.length();
                while (left < right && (text.charAt(left) == '\u200b' || Character.isWhitespace(text.charAt(left)))) {
                    left++;
                }
                while (right > left && (text.charAt(right - 1) == '\u200b' || Character.isWhitespace(text.charAt(right - 1)))) {
                    right--;
                }
                text = text.substring(left, right);
                if (text.isEmpty() || text.equals(first)) continue;
                if (first == null) {
                    first = text;
                    characters = text.length();
                } else {
                    if (texts == null) {
                        texts = new LinkedHashSet<>();
                        texts.add(first);
                    }
                    if (texts.add(text)) characters += 1 + text.length();
                }
                if (characters > MAX_TEXT_UNITS) return null;
            }
            if (first == null) continue;
            String text = texts == null ? first : String.join(" ", texts);
            if (!intervals.isEmpty()) {
                var last = intervals.get(intervals.size() - 1);
                if (last.end() == start && last.text().equals(text)) {
                    intervals.set(intervals.size() - 1, new CaptionInterval.Text(last.start(), end, text));
                    continue;
                }
            }
            retained += text.length();
            if (retained > MAX_RETAINED_UNITS || intervals.size() >= MAX_ATOMS) return null;
            intervals.add(new CaptionInterval.Text(start, end, text));
        }
        return intervals.isEmpty() ? null : List.copyOf(intervals);
    }
}
