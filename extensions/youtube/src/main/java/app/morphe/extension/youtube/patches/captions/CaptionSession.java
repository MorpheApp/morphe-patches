/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import androidx.annotation.Nullable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Text of the caption cues of one source clock.
 * Translation delivery and display geometry never choose new cue times.
 */
final class CaptionSession {
    interface Translator {
        List<String> translate(String source, String target, List<String> texts) throws IOException;

        default List<String> translate(String source, String target, List<String> texts,
                                       BooleanSupplier active) throws IOException {
            return translate(source, target, texts);
        }

        default TranslationBatch translateBatch(String source, String target, List<String> texts,
                                                BooleanSupplier active) throws IOException {
            return new TranslationBatch(translate(source, target, texts, active), 0, true);
        }

        @Nullable
        default String cached(String source, String target, String text) {
            return null;
        }
    }

    record TranslationBatch(List<String> values, long retryAfterMs, boolean retryable) {}

    static final class Snapshot {
        final long start, end;
        final String primary, secondary;
        final boolean complete;

        Snapshot(StableCaptionBlockPolicy.Block cue, String primary, String secondary, boolean complete) {
            start = cue.start;
            end = cue.end;
            this.primary = primary;
            this.secondary = secondary;
            this.complete = complete;
        }
    }

    enum SecondaryStatus { NONE, PREPARING, UNAVAILABLE, TEMPORARY_FAILURE }

    synchronized SecondaryStatus secondaryStatus() {
        if (!active || !translateSecondary || secondaryLanguage == null
                || secondaryLanguage.equalsIgnoreCase(sourceLanguage)) return SecondaryStatus.NONE;
        int index = indexOfCue(position);
        if (index < 0) return SecondaryStatus.NONE;

        String value = slotValue(index, SECONDARY_SLOT, ready.get(index));
        if (FAILED_OUTPUT.equals(value)) return SecondaryStatus.UNAVAILABLE;
        if (value != null) return SecondaryStatus.NONE;
        if (status[index] == STATUS_FAILED) return SecondaryStatus.TEMPORARY_FAILURE;
        return running ? SecondaryStatus.PREPARING : SecondaryStatus.NONE;
    }

    private static final byte STATUS_PENDING = 0;
    private static final byte STATUS_REQUESTED = 1;
    private static final byte STATUS_READY = 2;
    private static final byte STATUS_FAILED = 3;

    /**
     * Value of a language that failed permanently for a cue.
     */
    private static final String FAILED_OUTPUT = "";

    private static final int PRIMARY_SLOT = 0;
    private static final int SECONDARY_SLOT = 1;
    private static final int SLOT_COUNT = 2;

    private static final int CACHE_CAPACITY = 64;
    private static final byte MAX_ATTEMPTS = 3;
    private static final long RETRY_BASE_MS = 1000;
    private static final long SEEK_BACK_THRESHOLD_MS = 250;
    private static final long PREFETCH_MS = 30000;
    private static final float MAX_PREFETCH_SPEED = 4;

    final String sourceLanguage, primaryLanguage;
    @Nullable
    final String secondaryLanguage;
    final List<StableCaptionBlockPolicy.Block> source;

    private final Translator translator;
    private final Executor worker;
    private final Runnable changed, failed;
    private final LongSupplier clock;
    private final boolean translatePrimary, translateSecondary;

    private final byte[] status, attempts;
    @Nullable
    private byte[] permanentFailures;
    private final long[] retryAt;
    private final Map<Integer, String[]> ready
            = Utils.createSizeRestrictedMap(CACHE_CAPACITY, true);

    private float playbackRate = 1;
    private boolean active = true, running, failureReported;
    private long position, lastDisplayTime = Long.MIN_VALUE;
    private int lastIndex = -1;
    @Nullable
    private Snapshot displayed;

    /**
     * @param translatePrimary   If the primary language is translated.
     *                           False if an uploaded track of the language is shown instead.
     * @param translateSecondary If the secondary language is translated.
     */
    CaptionSession(List<StableCaptionBlockPolicy.Block> source, String sourceLanguage,
                   String primaryLanguage, @Nullable String secondaryLanguage, Translator translator,
                   Executor worker, Runnable changed, Runnable failed,
                   boolean translatePrimary, boolean translateSecondary) {
        this(source, sourceLanguage, primaryLanguage, secondaryLanguage, translator, worker,
                changed, failed, () -> System.nanoTime() / 1_000_000L, translatePrimary, translateSecondary);
    }

    @SuppressWarnings("SameParameterValue")
    CaptionSession(List<StableCaptionBlockPolicy.Block> source, String sourceLanguage,
                   String primaryLanguage, @Nullable String secondaryLanguage, Translator translator,
                   Executor worker, Runnable changed, Runnable failed) {
        this(source, sourceLanguage, primaryLanguage, secondaryLanguage, translator, worker,
                changed, failed, true, true);
    }

    @SuppressWarnings("SameParameterValue")
    CaptionSession(List<StableCaptionBlockPolicy.Block> source, String sourceLanguage,
                   String primaryLanguage, @Nullable String secondaryLanguage, Translator translator,
                   Executor worker, Runnable changed, Runnable failed, LongSupplier clock) {
        this(source, sourceLanguage, primaryLanguage, secondaryLanguage, translator, worker,
                changed, failed, clock, true, true);
    }

    private CaptionSession(List<StableCaptionBlockPolicy.Block> source, String sourceLanguage,
                           String primaryLanguage, @Nullable String secondaryLanguage, Translator translator,
                           Executor worker, Runnable changed, Runnable failed, LongSupplier clock,
                           boolean translatePrimary, boolean translateSecondary) {
        this.source = List.copyOf(source);
        this.sourceLanguage = Objects.requireNonNull(sourceLanguage);
        this.primaryLanguage = Objects.requireNonNull(primaryLanguage);
        this.secondaryLanguage = primaryLanguage.equalsIgnoreCase(secondaryLanguage) ? null : secondaryLanguage;
        this.translator = translator;
        this.worker = worker;
        this.changed = changed;
        this.failed = failed;
        this.clock = clock;
        this.translatePrimary = translatePrimary;
        this.translateSecondary = translateSecondary;
        status = new byte[source.size()];
        attempts = new byte[source.size()];
        retryAt = new long[source.size()];

        long previousEnd = -1;
        for (StableCaptionBlockPolicy.Block cue : source) {
            if (cue.start < previousEnd || cue.end <= cue.start) {
                throw new IllegalArgumentException("Invalid source clock");
            }
            previousEnd = cue.end;
        }
    }

    boolean translatesPrimary() {
        return translatePrimary && !primaryLanguage.equalsIgnoreCase(sourceLanguage);
    }

    synchronized long playbackTime() {
        return position;
    }

    synchronized boolean isActive() {
        return active;
    }

    synchronized void invalidate() {
        active = false;
        ready.clear();
        displayed = null;
    }

    void demand(long time) {
        demand(time, 1);
    }

    void demand(long time, float speed) {
        synchronized (this) {
            if (!active) return;

            // A user seek may recover transient failures. Ordinary frames never retry them.
            if (time < position - SEEK_BACK_THRESHOLD_MS) {
                for (int i = 0; i < status.length; i++) {
                    if (status[i] == STATUS_FAILED && !allRequestedSlotsFailed(i)) {
                        status[i] = STATUS_PENDING;
                        attempts[i] = 0;
                        retryAt[i] = 0;
                    }
                }
            }
            position = time;
            playbackRate = Float.isFinite(speed) && speed > 0 ? speed : 1;

            if (running || !needsTranslation()) return;
            running = true;
        }
        worker.execute(this::pump);
    }

    private boolean allRequestedSlotsFailed(int index) {
        return (!translatePrimary || primaryLanguage.equalsIgnoreCase(sourceLanguage) || permanentlyFailed(index, PRIMARY_SLOT))
                && (!translateSecondary || secondaryLanguage == null || secondaryLanguage.equalsIgnoreCase(sourceLanguage)
                    || permanentlyFailed(index, SECONDARY_SLOT));
    }

    private boolean permanentlyFailed(int index, int slot) {
        return permanentFailures != null && (permanentFailures[index] & (1 << slot)) != 0;
    }

    private void markPermanentFailure(int index, int slot) {
        if (permanentFailures == null) permanentFailures = new byte[source.size()];
        permanentFailures[index] |= (byte) (1 << slot);
    }

    @Nullable
    private String slotValue(int index, int slot, @Nullable String[] values) {
        return permanentlyFailed(index, slot) ? FAILED_OUTPUT : values == null ? null : values[slot];
    }

    private boolean needsTranslation() {
        return (translatePrimary && !primaryLanguage.equalsIgnoreCase(sourceLanguage))
                || (translateSecondary && secondaryLanguage != null
                && !secondaryLanguage.equalsIgnoreCase(sourceLanguage));
    }

    /**
     * @return The cues to translate next, marked as requested. Empty if there are none.
     */
    private List<Integer> nextBatch() {
        List<Integer> batch = new ArrayList<>();
        int low = 0, high = source.size();
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (source.get(mid).end <= position) low = mid + 1;
            else high = mid;
        }
        final int first = low;

        final long prefetchEnd = position + (long) (PREFETCH_MS * Math.min(MAX_PREFETCH_SPEED, Math.max(1, playbackRate)));
        // Never prefetch more blocks than can remain cached, or evictions requeue completed work.
        final int limit = Math.min(source.size(), first + CACHE_CAPACITY);
        for (int i = first; i < limit && batch.size() < CaptionBlockTranslator.MAX_BATCH_TEXTS; i++) {
            StableCaptionBlockPolicy.Block cue = source.get(i);
            if (cue.start > prefetchEnd) break;

            if (cue.end <= position
                    || status[i] == STATUS_REQUESTED
                    || (status[i] == STATUS_READY && ready.get(i) != null)
                    || (status[i] == STATUS_FAILED
                    && (attempts[i] >= MAX_ATTEMPTS || clock.getAsLong() < retryAt[i]))) {
                continue;
            }

            // Planning fit hints must not suppress valid native text translations.
            if (cue.text.codePointCount(0, cue.text.length()) > StableCaptionBlockPolicy.MAX_BLOCK_CHARS) {
                if (translatePrimary) markPermanentFailure(i, PRIMARY_SLOT);
                if (translateSecondary) markPermanentFailure(i, SECONDARY_SLOT);
                status[i] = STATUS_FAILED;
                attempts[i] = MAX_ATTEMPTS;
                continue;
            }

            status[i] = STATUS_REQUESTED;
            batch.add(i);
        }
        return batch;
    }

    private TranslationBatch translated(@Nullable String target, List<Integer> batch, int slot) throws IOException {
        if (target == null) return new TranslationBatch(Collections.nCopies(batch.size(), ""), 0, true);

        List<String> result = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        for (int index : batch) {
            String value;
            synchronized (this) {
                String[] cached = ready.get(index);
                value = sourceLanguage.equalsIgnoreCase(target)
                        ? source.get(index).text
                        : slotValue(index, slot, cached);
            }
            result.add(value);
            if (value == null) missing.add(source.get(index).text);
        }
        if (missing.isEmpty()) {
            traceProvider(target, "cache-only");
            return new TranslationBatch(result, 0, true);
        }

        traceProvider(target, "dispatch");
        TranslationBatch translated = translator.translateBatch(sourceLanguage, target, missing, this::isActive);
        if (translated.values == null || translated.values.size() != missing.size()) {
            throw new CaptionBlockTranslator.Failure("Incomplete caption batch", 0, false);
        }
        int next = 0;
        for (int i = 0; i < result.size(); i++) {
            if (result.get(i) == null) {
                String value = translated.values.get(next++);
                result.set(i, value == null || value.isBlank() ? null : value);
            }
        }
        return new TranslationBatch(result, translated.retryAfterMs, translated.retryable);
    }

    /**
     * Translates one language of a batch and stores the result.
     *
     * @return Minimum time to wait before retrying the batch.
     */
    private long translateSlot(List<Integer> batch, int slot) {
        TranslationBatch output = null;
        String target = slot == PRIMARY_SLOT ? primaryLanguage : secondaryLanguage;
        traceProvider(target, "start");
        long retryDelay = 0;
        try {
            output = translated(target, batch, slot);
            if (CaptionWidthTrace.enabled()) traceProvider(target,
                    output.values.stream().anyMatch(Objects::nonNull) ? "response-with-output" : "response-empty");
        } catch (CaptionBlockTranslator.Failure failure) {
            traceProvider(target, failure.retryable ? "retryable-failure" : "permanent-failure");
            Logger.printInfo(() -> "Caption translation unavailable" + ": " + failure.getClass().getSimpleName());
            retryDelay = failure.retryAfterMs;
            if (!failure.retryable) {
                synchronized (this) {
                    if (!active) return retryDelay;
                    for (int index : batch) {
                        if (slotValue(index, slot, ready.get(index)) == null) markPermanentFailure(index, slot);
                    }
                }
            }
        } catch (CancellationException ex) {
            traceProvider(target, "cancelled");
            Logger.printDebug(() -> "Caption translation cancelled");
        } catch (IOException ex) {
            traceProvider(target, "io-failure");
            Logger.printInfo(() -> "Caption translation failed" + ": " + ex.getClass().getSimpleName());
        } catch (RuntimeException ex) {
            Logger.printException(() -> "translateSlot failure" + ": " + ex.getClass().getSimpleName());
        }

        if (output != null) {
            retryDelay = output.retryAfterMs;
            synchronized (this) {
                if (!active) {
                    traceProvider(target, "stale");
                    return retryDelay;
                }
                traceProvider(target, "accepted");
                for (int i = 0; i < batch.size(); i++) {
                    int index = batch.get(i);
                    String value = output.values.get(i);
                    if (value == null && !output.retryable) {
                        markPermanentFailure(index, slot);
                    } else if (value != null && !permanentlyFailed(index, slot)) {
                        //noinspection DataFlowIssue
                        ready.computeIfAbsent(index, ignored -> new String[SLOT_COUNT])[slot] = value;
                    }
                }
            }
        }
        return retryDelay;
    }

    private void traceProvider(String target, String status) {
        if (CaptionWidthTrace.enabled() && !sourceLanguage.equalsIgnoreCase(target)) {
            CaptionWidthTrace.log("diag-provider", "session=" + CaptionWidthTrace.id(this)
                    + " target=" + CaptionPlaybackTrace.token(target) + " status=" + status);
        }
    }

    /**
     * Updates the status of the cues of a translated batch.
     *
     * @return If this is the first failure of the session.
     */
    private synchronized boolean finishBatch(List<Integer> batch, long retryDelay) {
        boolean error = false;
        for (int index : batch) {
            String[] values = ready.get(index);
            String first = slotValue(index, PRIMARY_SLOT, values);
            String second = slotValue(index, SECONDARY_SLOT, values);
            final boolean missing = (translatePrimary && first == null)
                    || (translateSecondary && secondaryLanguage != null && second == null);
            final boolean failedOutput = translatePrimary && FAILED_OUTPUT.equals(first)
                    || translateSecondary && secondaryLanguage != null && FAILED_OUTPUT.equals(second);
            if (missing) {
                attempts[index]++;
                retryAt[index] = clock.getAsLong() + Math.max(retryDelay, RETRY_BASE_MS << (attempts[index] - 1));
            } else {
                attempts[index] = failedOutput ? MAX_ATTEMPTS : 0;
            }
            status[index] = missing || failedOutput ? STATUS_FAILED : STATUS_READY;
            error |= missing || failedOutput;
        }

        final boolean firstFailure = error && !failureReported;
        failureReported |= error;
        return firstFailure;
    }

    private void pump() {
        while (true) {
            List<Integer> batch;
            synchronized (this) {
                batch = active ? nextBatch() : List.of();
                if (batch.isEmpty()) {
                    running = false;
                    return;
                }
            }

            long retryDelay = 0;
            for (int slot = 0; slot < SLOT_COUNT; slot++) {
                if (slot == PRIMARY_SLOT && !translatePrimary || slot == SECONDARY_SLOT && !translateSecondary) continue;
                retryDelay = Math.max(retryDelay, translateSlot(batch, slot));
                if (!isActive()) return;

                // One slow target must not hold an already translated language off-screen.
                changed.run();
                if (!isActive()) return;
            }

            if (finishBatch(batch, retryDelay)) failed.run();
        }
    }

    @Nullable
    synchronized Snapshot snapshot(long time) {
        return snapshot(time, false);
    }

    /**
     * @return The cue to show at a time. Null if no cue is shown.
     */
    @Nullable
    synchronized Snapshot snapshot(long time, boolean paused) {
        if (!active) return null;

        int found = indexOfCue(time);
        if (found < 0) {
            lastIndex = -1;
            displayed = null;
            lastDisplayTime = time;
            return null;
        }

        StableCaptionBlockPolicy.Block cue = source.get(found);
        String[] output = ready.get(found);
        String first = !translatePrimary ? "" : primaryLanguage.equalsIgnoreCase(sourceLanguage)
                ? cue.text
                : slotValue(found, PRIMARY_SLOT, output);
        String second;
        if (!translateSecondary || secondaryLanguage == null) {
            second = "";
        } else if (secondaryLanguage.equalsIgnoreCase(sourceLanguage)) {
            second = cue.text;
        } else {
            second = slotValue(found, SECONDARY_SLOT, output);
        }
        if (first == null) first = translator.cached(sourceLanguage, primaryLanguage, cue.text);
        if (second == null)
            second = translator.cached(sourceLanguage, secondaryLanguage, cue.text);
        boolean unavailable = translatePrimary && (FAILED_OUTPUT.equals(first) || (first == null && attempts[found] > 0));
        if (translatePrimary && FAILED_OUTPUT.equals(first)) first = null;
        if (translateSecondary && secondaryLanguage != null && FAILED_OUTPUT.equals(second)) second = null;

        // Do not briefly show another language while the requested translation is pending.
        Snapshot candidate = new Snapshot(cue, first == null ? (unavailable ? cue.text : "") : first,
                second == null ? "" : second, first != null && second != null);

        // Text does not change while it is being read, unless enough of the cue remains.
        final boolean seekBack = lastDisplayTime != Long.MIN_VALUE && time < lastDisplayTime - SEEK_BACK_THRESHOLD_MS;
        if (found != lastIndex || displayed == null || seekBack) {
            displayed = candidate;
        } else if (!displayed.complete
                && (paused || cue.end - time >= StableCaptionBlockPolicy.MIN_DURATION_MS * (double) playbackRate)
                && (!candidate.primary.equals(displayed.primary) || !candidate.secondary.equals(displayed.secondary))) {
            displayed = candidate;
        }
        lastIndex = found;
        lastDisplayTime = time;
        return displayed;
    }

    private int indexOfCue(long time) {
        int low = 0, high = source.size() - 1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            StableCaptionBlockPolicy.Block cue = source.get(mid);
            if (time < cue.start) high = mid - 1;
            else if (time >= cue.end) low = mid + 1;
            else return mid;
        }
        return -1;
    }
}
