/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.languagelearning;

import android.os.SystemClock;
import android.view.View;

import androidx.annotation.Nullable;

import j$.time.Duration;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.NavigableSet;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentNavigableMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.ConcurrentSkipListSet;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.captions.StableCaptionBlocks;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Where each subtitle line begins in the video.
 */
public final class SubtitleTimeline {

    /**
     * The least a rewind may move.
     */
    private static final long SHORTEST_REWIND_MS = 2_000;

    /**
     * How long after a double tap another one counts as part of the same run.
     */
    private static final long DOUBLE_TAP_RUN_MS = 1_200;

    /**
     * How far before the line it aimed at a seek can land. While paused the player stops on a
     * keyframe near the line instead of on the line itself.
     */
    private static final long LANDED_EARLY_TOLERANCE_MS = 3_000;

    /** How close reported playback time must be before an asynchronous seek has landed. */
    private static final long SEEK_SETTLED_TOLERANCE_MS = 500;

    /** A seek normally settles in one frame; this also covers a temporarily buffering player. */
    private static final int SEEK_REDRAW_ATTEMPTS = 30;

    private static final long SEEK_REDRAW_POLL_MS = 50;

    private static final NavigableSet<Long> cueTimes = new ConcurrentSkipListSet<>();

    /**
     * The rendered cue at each position, used to redraw subtitles when seeking while paused.
     */
    private static final ConcurrentNavigableMap<Long, CharSequence> cues =
            new ConcurrentSkipListMap<>();

    /**
     * The translation line of bilingual captions at each position, redrawn with the cue.
     */
    private static final ConcurrentNavigableMap<Long, CharSequence> secondaryCues =
            new ConcurrentSkipListMap<>();

    /**
     * Subtitle line views belonging to the current player. Weak references let an old player go.
     */
    private static final Set<View> lines =
            Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * Where the last double tap was aiming, so that a run of them walks line by line.
     */
    private static volatile long lastDoubleTapTargetMs = -1;
    private static volatile long lastDoubleTapAtMs;

    /**
     * @return Whether a seek should land on a subtitle line rather than a number of seconds away.
     *         Only with captions on, and only if they are in a language that is studied.
     */
    private static boolean seekingByLine() {
        return Settings.LANGUAGE_LEARNING_SEEK_TO_SUBTITLE.get()
                && CaptionLanguagePatch.captionsAreShowing()
                && LanguageLearningToolkit.isStudied(CaptionLanguagePatch.showingCaptionLanguage());
    }

    @Nullable
    private static volatile String currentVideoId;

    private SubtitleTimeline() {
    }

    /**
     * Called as each subtitle cue is built, from several threads.
     */
    static void onCue(long timeMs, CharSequence text) {
        // The renderer also constructs timing-only entries with null text a few milliseconds
        // before every real cue. They are not subtitle lines and cannot be drawn or sought to.
        if (!Settings.LANGUAGE_LEARNING_SEEK_TO_SUBTITLE.get()
                || timeMs <= 0 || text == null || text.length() == 0) {
            return;
        }

        forgetOtherVideo();
        cueTimes.add(timeMs);
        cues.put(timeMs, text);
    }

    /**
     * Called as each cue of the translation line of bilingual captions is built. It is not a
     * line to seek to, only one to redraw beside the cue of the same time.
     */
    static void onSecondaryCue(long timeMs, CharSequence text) {
        if (!Settings.LANGUAGE_LEARNING_SEEK_TO_SUBTITLE.get()
                || timeMs <= 0 || text == null || text.length() == 0) {
            return;
        }

        forgetOtherVideo();
        secondaryCues.put(timeMs, text);
    }

    private static void forgetOtherVideo() {
        String videoId = VideoInformation.getVideoId();
        if (!Objects.equals(videoId, currentVideoId)) {
            currentVideoId = videoId;
            cueTimes.clear();
            cues.clear();
            secondaryCues.clear();
            // A run of taps belongs to the video it was made in.
            lastDoubleTapTargetMs = -1;
        }
    }

    /**
     * Remembers a line view which can be updated after a seek while playback is paused.
     */
    static void registerLine(View line) {
        if (!Settings.LANGUAGE_LEARNING_SEEK_TO_SUBTITLE.get()) {
            return;
        }

        synchronized (lines) {
            lines.add(line);
        }
    }

    /**
     * @return Where the line to seek to begins, or null when none is known in that direction.
     */
    @Nullable
    private static Long lineFrom(long timeMs, boolean forward) {
        if (timeMs < 0 || cueTimes.isEmpty()) {
            return null;
        }

        if (forward) {
            return cueTimes.higher(timeMs);
        }

        // The line being spoken, when far enough in for going back to mean playing it again, and
        // otherwise the nearest line before it that is far enough back to be worth going to.
        Long target = cueTimes.floor(timeMs);
        while (target != null && timeMs - target < SHORTEST_REWIND_MS) {
            target = cueTimes.lower(target);
        }

        return target;
    }

    /**
     * Injection point.
     *
     * @param duration How far the player would have seeked, negative to go back.
     */
    @Nullable
    public static Duration doubleTapSeekDuration(@Nullable Duration duration) {
        try {
            if (!seekingByLine() || duration == null) {
                // Nothing of a run of taps is carried over into one the viewer makes after
                // turning this off, which would otherwise send the next tap somewhere of its own.
                lastDoubleTapTargetMs = -1;
                return duration;
            }

            final long original = duration.toMillis();
            final long replacement = doubleTapSeekMillis(original);
            return replacement == original ? duration : Duration.ofMillis(replacement);
        } catch (Exception ex) {
            Logger.printException(() -> "Seeking a double tap by subtitle line failed", ex);
            return duration;
        }
    }

    /**
     * @return How far to seek so that playback lands on a subtitle line, or {@code original} when
     * there is no line to land on.
     */
    private static long doubleTapSeekMillis(long original) {
        final boolean forward = original >= 0;
        final long now = VideoInformation.getVideoTime();
        if (now < 0) {
            return original;
        }

        // Tapping again before the first tap has been acted on adds to it rather than replacing
        // it, so each tap in a run is measured from where the one before it was aiming.
        final long uptime = SystemClock.uptimeMillis();
        final boolean continuing = lastDoubleTapTargetMs >= 0
                && uptime - lastDoubleTapAtMs < DOUBLE_TAP_RUN_MS;
        final long from = continuing ? lastDoubleTapTargetMs : now;

        Long line = lineFrom(continuing ? from : lineOrigin(now, lastDoubleTapTargetMs), forward);
        if (line == null) {
            return original;
        }

        lastDoubleTapTargetMs = line;
        lastDoubleTapAtMs = uptime;
        onSubtitleSeek(line);

        return line - from;
    }

    /**
     * @return The time to look for the next line from. This is the line the last seek aimed at if
     *         it landed just before it, because that line would otherwise be found again.
     */
    static long lineOrigin(long nowMs, long lastTargetMs) {
        final boolean landedEarly = nowMs < lastTargetMs
                && lastTargetMs - nowMs <= LANDED_EARLY_TOLERANCE_MS;
        return landedEarly ? lastTargetMs : nowMs;
    }

    /**
     * Consumes the pause boundary crossed by a subtitle seek and immediately redraws its cue.
     */
    private static void onSubtitleSeek(long targetMs) {
        SubtitleSegmentPauser.onSubtitleSeek(targetMs);

        CharSequence cue = cues.get(targetMs);
        if (cue == null) {
            return;
        }
        CharSequence secondary = secondaryCues.get(targetMs);

        // Give immediate feedback, then draw again once the asynchronous player seek actually
        // reaches its target. Otherwise YouTube can repaint the old cue over this first update.
        Utils.runOnMainThreadNowOrLater(() -> {
            redraw(cue, secondary);
            redrawWhenSeekSettles(targetMs, cue, secondary, 0);
        });
    }

    private static void redrawWhenSeekSettles(long targetMs, CharSequence cue,
                                              @Nullable CharSequence secondary, int attempt) {
        final long playerTime = VideoInformation.getVideoTime();
        final boolean settled = playerTime >= 0
                && Math.abs(playerTime - targetMs) <= SEEK_SETTLED_TOLERANCE_MS;

        if (settled) {
            redraw(cue, secondary);
            return;
        }
        if (attempt < SEEK_REDRAW_ATTEMPTS) {
            Utils.runOnMainThreadDelayed(
                    () -> redrawWhenSeekSettles(targetMs, cue, secondary, attempt + 1),
                    SEEK_REDRAW_POLL_MS);
        }
    }

    /**
     * Replaces the text in the subtitle views already on screen. The renderer creates one view
     * per newline, so the cached cue is split the same way and assigned from top to bottom. With
     * bilingual captions the views showing the translation get the translation of the same time,
     * or nothing when it is not known, rather than the cue or a stale translation.
     */
    private static void redraw(CharSequence cue, @Nullable CharSequence secondary) {
        try {
            List<View> primaryViews = new ArrayList<>();
            List<View> secondaryViews = new ArrayList<>();
            synchronized (lines) {
                for (View line : lines) {
                    if (!(line instanceof SubtitleLineView) || !line.isShown()) {
                        continue;
                    }

                    CharSequence old = ((SubtitleLineView) line).patch_getSubtitleText();
                    if (old == null || old.length() == 0) {
                        continue;
                    }
                    if (StableCaptionBlocks.captionLane(old) == StableCaptionBlocks.LANE_SECONDARY) {
                        secondaryViews.add(line);
                    } else {
                        primaryViews.add(line);
                    }
                }
            }

            fill(primaryViews, cue);
            fill(secondaryViews, secondary);
        } catch (Exception ex) {
            Logger.printException(() -> "Redrawing subtitles after a seek failed", ex);
        }
    }

    private static void fill(List<View> views, @Nullable CharSequence text) {
        views.sort(Comparator.comparingInt(SubtitleTimeline::topOnScreen));
        List<CharSequence> textLines = text == null ? List.of() : splitLines(text);
        for (int i = 0; i < views.size(); i++) {
            CharSequence replacement = i < textLines.size() ? textLines.get(i) : "";
            ((SubtitleLineView) views.get(i)).patch_setSubtitleText(replacement);
        }
    }

    private static int topOnScreen(View view) {
        int[] position = new int[2];
        view.getLocationOnScreen(position);
        return position[1];
    }

    private static List<CharSequence> splitLines(CharSequence text) {
        List<CharSequence> result = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                result.add(text.subSequence(start, i));
                start = i + 1;
            }
        }
        result.add(text.subSequence(start, text.length()));
        return result;
    }
}
