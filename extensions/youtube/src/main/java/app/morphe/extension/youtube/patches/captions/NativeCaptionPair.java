/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4376
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.shared.Utils;

/** Keeps native styled cues and gives each language its own window identifiers. */
final class NativeCaptionPair {
    final UploadedCaptionPair tracks;
    @Nullable private final StableCaptionBlocks.Timeline source;
    // Keep one bit for the lane. -1 and -2 belong to generated windows. Reserve the top
    // of the positive range for unusual host IDs without keeping a history of ordinary cues.
    private static final int MAX_EXCEPTIONS = 20_000;
    private static final int DIRECT_LIMIT = (1 << 30) - MAX_EXCEPTIONS;
    private final Map<Integer, Integer> exceptional = new HashMap<>();

    NativeCaptionPair(UploadedCaptionPair tracks, @Nullable StableCaptionBlocks.Timeline source) {
        this.tracks = tracks;
        this.source = source;
    }

    List<?> at(long time, StableCaptionBlocks.State state, @Nullable CaptionTracks.NativeRequest origin,
                            @Nullable CaptionSession translation) {
        CaptionInterval block = source != null && translation != null && translation.isActive()
                ? translation.sourceAt(time) : null;
        // A gap in the provider schedule need not be a gap in the original timeline.
        var first = tracks.first() == null && block == null ? source : tracks.first();
        List<Object> cues = new ArrayList<>();
        if (!append(cues, first, time, state, origin, 0)
                || !append(cues, tracks.second(), time, state, origin, 1)) {
            return state.unmergedPrimary.patch_getOriginalCaptions(time);
        }
        if (source != null && block != null) {
            for (Object item : source.patch_getOriginalCaptions(time)) {
                if (!(item instanceof StableCaptionBlocks.Cue cue) || !cue.patch_isCaptionVisible()) continue;
                CharSequence text = cue.patch_getOriginalCaptionVisible();
                if (Utils.isEmpty(text)) continue;
                final int language = tracks.first() == null ? 0 : 1;
                Object copy = cue.patch_copyBlockFrame(
                        new StableCaptionBlocks.Frame(state, origin, time, block.start(), language, false));
                if (copy != null) cues.add(copy);
                else if (language == 0) return state.unmergedPrimary.patch_getOriginalCaptions(time);
                break;
            }
        }
        return cues;
    }

    private synchronized int exceptionalId(int original) {
        Integer known = exceptional.get(original);
        if (known != null) return known;
        // Never evict and reassign a live window. Preserve the native primary on exhaustion.
        if (exceptional.size() == MAX_EXCEPTIONS) return -1;
        final int next = DIRECT_LIMIT + exceptional.size();
        exceptional.put(original, next);
        return next;
    }

    private boolean append(List<Object> cues, @Nullable StableCaptionBlocks.Timeline timeline, long time,
                        StableCaptionBlocks.State state, @Nullable CaptionTracks.NativeRequest origin, int language) {
        if (timeline == null) return true;
        for (Object item : timeline.patch_getOriginalCaptions(time)) {
            if (!(item instanceof StableCaptionBlocks.Cue cue)) continue;
            final int original = cue.patch_getCaptionId();
            final int slot = original >= 0 && original < DIRECT_LIMIT ? original : exceptionalId(original);
            if (slot < 0) return false;
            final int id = slot * 2 + language;
            Object copy = cue.patch_copyBlockFrame(new StableCaptionBlocks.Frame(state, origin, time, id, language, true));
            if (copy == null) return false;
            cues.add(copy);
        }
        return true;
    }

    /** The native windows already show uploaded slots; the overlay only draws missing slots. */
    UploadedCaptionPair.Frame fallback(CaptionSession.Snapshot translated) {
        return new UploadedCaptionPair.Frame(tracks.first() == null ? translated.primary : "",
                tracks.second() == null ? translated.secondary : "", translated.start, translated.start);
    }
}
