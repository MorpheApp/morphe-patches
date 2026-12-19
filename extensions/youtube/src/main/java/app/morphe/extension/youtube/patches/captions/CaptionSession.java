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
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.lang.ref.WeakReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Text of the caption cues of one source clock.
 * Translation delivery and display geometry never choose new cue times.
 */
final class CaptionSession {
    static final int MAX_BATCH_TEXTS = 5;

    static final class Failure extends IOException {
        final long retryAfterMs;
        final boolean retryable, deferred;

        Failure(String message, long retryAfterMs, boolean retryable) {
            this(message, retryAfterMs, retryable, false);
        }

        Failure(String message, long retryAfterMs, boolean retryable, boolean deferred) {
            super(message);
            this.deferred = deferred;
            this.retryAfterMs = retryAfterMs;
            this.retryable = retryable;
        }
    }

    /** A single authorized document. The session owns demand, the provider owns transport. */
    interface Translator {
        /** A lock-free check that the source and its local authorization are still current. */
        boolean isCurrent();

        /** Can the current transport send look-ahead with the live text in one request? */
        boolean batchesTexts();

        /**
         * Validate lifetime at each I/O boundary. Check demand between independent sends
         * outside transport locks. Keep replies already paid for across a seek.
         */
        TranslationBatch translateBatch(String source, String target, List<String> texts,
                                        BooleanSupplier active, BooleanSupplier wanted,
                                        Consumer<String> firstReady) throws IOException;

        @Nullable
        String cached(String source, String target, String text);
    }

    /** Optional causes use the same positions as values. No batch-wide failure inference. */
    record TranslationBatch(List<String> values, @Nullable Failure[] failures) {}

    static final class Snapshot {
        final long start, end;
        final String primary, secondary;
        final boolean complete, sourceFallback, awaitingPeer;

        Snapshot(CaptionInterval cue, String primary, String secondary, boolean complete, boolean sourceFallback, boolean awaitingPeer) {
            start = cue.start();
            end = cue.end();
            this.primary = primary;
            this.secondary = secondary;
            this.complete = complete;
            this.sourceFallback = sourceFallback;
            this.awaitingPeer = awaitingPeer;
        }
    }

    enum SecondaryStatus { NONE, WAITING_FOR_PLAYBACK, PREPARING, HELD, SAME_LANGUAGE, UNAVAILABLE, TEMPORARY_FAILURE }

    /** One coherent menu read. A ready translation can differ from the retained sample. */
    record Observation(@Nullable Snapshot sample, SecondaryStatus status, @Nullable Retry retry) {}

    /** A paused position can explain a missing translation. Only demand may advance the session. */
    synchronized Observation observe(long pausedAt) {
        if (position < 0 && pausedAt >= 0 && translatesSecondary() && isActive() && sourceAt(pausedAt) != null) {
            return new Observation(null, SecondaryStatus.WAITING_FOR_PLAYBACK, null);
        }
        final int index = isActive() ? CaptionInterval.indexAt(source, position) : -1;
        if (index < 0) return new Observation(null, SecondaryStatus.NONE, null);
        var sample = retainedAt(position);
        return new Observation(sample, secondaryStatus(index, sample), retryAction(index));
    }

    private SecondaryStatus secondaryStatus(int index, @Nullable Snapshot sample) {
        if (!translatesSecondary() || sample != null && !sample.secondary.isEmpty()) return SecondaryStatus.NONE;
        String value = slotValue(index, SECONDARY_SLOT, ready.get(index));
        if (FAILED_OUTPUT.equals(value)) return SecondaryStatus.UNAVAILABLE;
        if (value != null) return sample == null ? SecondaryStatus.NONE : SecondaryStatus.HELD;
        if (failedAt(index)) return SecondaryStatus.TEMPORARY_FAILURE;
        return running ? SecondaryStatus.PREPARING : SecondaryStatus.NONE;
    }

    /** Identifies the failed cue and its session without retaining a retired document in a view. */
    record Retry(WeakReference<CaptionSession> owner, int index, long deadline) {}

    @Nullable private Retry retryAction(int index) {
        if (!isActive() || index < 0 || !failedAt(index) || !needsRetry(index, false)) return null;
        return new Retry(weakSelf, index, retryAt[index]);
    }

    enum Recovery { PENDING, READY, FAILED, RETIRED }

    synchronized Recovery recovery(Retry action) {
        if (!isActive() || action.owner.get() != this || CaptionInterval.indexAt(source, position) != action.index) return Recovery.RETIRED;
        return switch (status[action.index]) {
            case STATUS_READY -> Recovery.READY;
            case STATUS_FAILED, STATUS_LIMITED -> Recovery.FAILED;
            default -> Recovery.PENDING;
        };
    }

    /** Recheck a displayed action. Even a repeated tap may admit only the original cue once. */
    boolean retry(Retry action) {
        synchronized (this) {
            if (!action.equals(retryAction(CaptionInterval.indexAt(source, position))) || clock.getAsLong() < action.deadline) return false;
            resetAttempts(action.index, MAX_ATTEMPTS - 1);
            status[action.index] = STATUS_PENDING;
            if (running) return true;
            running = true;
        }
        return submit(action);
    }

    private static final byte STATUS_PENDING = 0;
    private static final byte STATUS_LIMITED = 1;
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
    // A queued UI notification can outlive the session and its entire source.
    final WeakReference<CaptionSession> weakSelf = new WeakReference<>(this);
    private final List<? extends CaptionInterval> source;

    private final Translator translator;
    private final Executor worker;
    private final Consumer<CaptionSession> changed, failed;
    private final LongSupplier clock;
    private final boolean translatePrimary, translateSecondary;

    private final byte[] status;
    // Attempts belong to a language. Only the two roles of this cue share a retry deadline.
    private static final byte PERMANENT = -1;
    private final byte[][] attempts;
    private final long[] retryAt;
    private final Map<Integer, String[]> ready
            = Utils.createSizeRestrictedMap(CACHE_CAPACITY, true);

    // A drained window stays valid until either media coverage changes or a wall-clock retry is due.
    private long nextMedia, nextRetry;
    private float playbackRate = 1;
    private volatile boolean active = true;
    private boolean running, failureReported;
    // A replacement session may be installed while paused, before its first playback update.
    private long position = -1, lastDisplayTime = Long.MIN_VALUE;
    private int lastIndex = -1;
    @Nullable
    private Snapshot displayed;

    /**
     * @param translatePrimary   If the primary language is translated.
     *                           False if an uploaded track of the language is shown instead.
     * @param translateSecondary If the secondary language is translated.
     */
    CaptionSession(List<? extends CaptionInterval> source, String sourceLanguage,
                   String primaryLanguage, @Nullable String secondaryLanguage, Translator translator,
                   Executor worker, Consumer<CaptionSession> changed, Consumer<CaptionSession> failed,
                   boolean translatePrimary, boolean translateSecondary) {
        this(source, sourceLanguage, primaryLanguage, secondaryLanguage, translator, worker,
                changed, failed, () -> System.nanoTime() / 1_000_000L, translatePrimary, translateSecondary);
    }

    CaptionSession(List<? extends CaptionInterval> source, String sourceLanguage,
                   String primaryLanguage, @Nullable String secondaryLanguage, Translator translator,
                   Executor worker, Consumer<CaptionSession> changed, Consumer<CaptionSession> failed, LongSupplier clock,
                   boolean translatePrimary, boolean translateSecondary) {
        this.source = List.copyOf(source);
        this.sourceLanguage = CaptionLanguage.getLanguageKey(Objects.requireNonNull(sourceLanguage));
        this.primaryLanguage = CaptionLanguage.getLanguageKey(Objects.requireNonNull(primaryLanguage));
        this.secondaryLanguage = distinctSecondary(this.primaryLanguage, secondaryLanguage);
        this.translator = translator;
        this.worker = worker;
        this.changed = changed;
        this.failed = failed;
        this.clock = clock;
        this.translatePrimary = translatePrimary;
        this.translateSecondary = translateSecondary;
        status = new byte[source.size()];
        attempts = new byte[SLOT_COUNT][source.size()];
        retryAt = new long[source.size()];

        long previousEnd = -1;
        for (CaptionInterval cue : this.source) {
            if (cue.start() < previousEnd || cue.end() <= cue.start()) {
                throw new IllegalArgumentException("Invalid source clock");
            }
            previousEnd = cue.end();
        }
    }

    /** Resolve unsendable text before either enqueue or a paused sample, even during a seek. */
    private void checkLength(int index) {
        if (status[index] != STATUS_PENDING) return;
        String text = source.get(index).text();
        final int limit = StableCaptionBlockPolicy.MAX_BLOCK_CHARS;
        if (text.length() <= limit || text.length() <= 2 * limit && text.codePointCount(0, text.length()) <= limit) return;
        if (translatesPrimary()) attempts[PRIMARY_SLOT][index] = PERMANENT;
        if (translatesSecondary()) attempts[SECONDARY_SLOT][index] = PERMANENT;
        status[index] = STATUS_FAILED;
    }

    @Nullable
    private static String distinctSecondary(String primary, @Nullable String secondary) {
        if (secondary == null) return null;
        String primaryKey = CaptionLanguage.getLanguageKey(primary);
        String secondaryKey = CaptionLanguage.getLanguageKey(secondary);
        return primaryKey.equals(secondaryKey) ? null : secondaryKey;
    }

    /** The source document binds the input. These fields determine the outputs of its active session. */
    boolean matchesOutputs(String primary, @Nullable String secondary, boolean providerPrimary, boolean providerSecondary) {
        return primaryLanguage.equals(CaptionLanguage.getLanguageKey(primary))
                && translatePrimary == providerPrimary && translateSecondary == providerSecondary
                && Objects.equals(secondaryLanguage, distinctSecondary(primary, secondary));
    }

    boolean translatesPrimary() {
        return translatePrimary && !primaryLanguage.equalsIgnoreCase(sourceLanguage);
    }

    boolean isActive() {
        return active && translator.isCurrent();
    }

    synchronized void invalidate() {
        active = false;
        running = false;
        ready.clear();
        displayed = null;
    }

    /** Called with native media milliseconds and the effective playback multiplier on the UI thread. */
    void demand(long time, float speed) {
        synchronized (this) {
            if (time < 0 || !isActive()) return;
            final float rate = Float.isFinite(speed) && speed > 0 ? speed : 1;
            final boolean rewind = time < position - SEEK_BACK_THRESHOLD_MS;
            final boolean covered = time >= position && time < nextMedia && rate == playbackRate;
            position = time;
            playbackRate = rate;
            if (!rewind && running) return;
            if (covered && (nextRetry == Long.MAX_VALUE || clock.getAsLong() < nextRetry)) return;
            if (!translatesPrimary() && !translatesSecondary()) return;
            if (!scanWindow(null, rewind) || running) return;
            running = true;
        }
        submit(null);
    }

    private boolean submit(@Nullable Retry action) {
        try {
            worker.execute(this::pump);
            return true;
        } catch (RejectedExecutionException rejected) {
            synchronized (this) {
                running = false;
                nextMedia = 0;
                if (action != null) status[action.index] = STATUS_FAILED;
            }
            Logger.printException(() -> "Caption translation worker rejected", rejected);
            return false;
        }
    }

    private boolean translatesSecondary() {
        return translateSecondary && secondaryLanguage != null && !secondaryLanguage.equalsIgnoreCase(sourceLanguage);
    }

    private boolean failedAt(int index) {
        return status[index] == STATUS_FAILED || status[index] == STATUS_LIMITED;
    }

    private boolean needsRetry(int index, boolean automatic) {
        String[] cached = ready.get(index);
        return (translatesPrimary() && missing(index, PRIMARY_SLOT, cached, automatic))
                || (translatesSecondary() && missing(index, SECONDARY_SLOT, cached, automatic));
    }

    private boolean missing(int index, int slot, @Nullable String[] values, boolean automatic) {
        return (!automatic || attempts[slot][index] < MAX_ATTEMPTS) && slotValue(index, slot, values) == null;
    }

    private void resetAttempts(int index, int count) {
        for (byte[] lane : attempts) if (lane[index] > 0) lane[index] = (byte) count;
    }

    @Nullable
    private String slotValue(int index, int slot, @Nullable String[] values) {
        return attempts[slot][index] == PERMANENT ? FAILED_OUTPUT : values == null ? null : values[slot];
    }

    private long lookAhead() {
        return (long) (PREFETCH_MS * Math.min(MAX_PREFETCH_SPEED, Math.max(1, playbackRate)));
    }

    /**
     * Under the session lock. Admission probes without allocating a batch. The worker claims
     * only the latest window, since a queued task may start after a seek or a speed change.
     */
    private boolean scanWindow(@Nullable List<Integer> batch, boolean rewind) {
        final int first = CaptionInterval.firstEndingAfter(source, position);
        final long ahead = lookAhead();
        nextRetry = Long.MAX_VALUE;
        nextMedia = first < source.size() ? source.get(first).end() : Long.MAX_VALUE;
        boolean found = false;
        final int limit = Math.min(source.size(), first + CACHE_CAPACITY);
        for (int i = first; i < limit; i++) {
            CaptionInterval cue = source.get(i);
            if (cue.start() - position > ahead) {
                nextMedia = Math.min(nextMedia, cue.start() - ahead);
                break;
            }
            if (status[i] == STATUS_READY && ready.get(i) != null) continue;
            checkLength(i);
            if (failedAt(i) && !retryDue(i, rewind)) continue;
            found = true;
            if (batch == null) {
                if (!rewind) break;
            } else {
                status[i] = STATUS_PENDING;
                batch.add(i);
                // The worker visits roles in order. Never put future primary texts ahead
                // of a missing companion on the live cue. Look-ahead stays batched.
                if (batch.size() == MAX_BATCH_TEXTS || cue.start() <= position
                        && translatesPrimary() && translatesSecondary()
                        && missing(i, SECONDARY_SLOT, ready.get(i), true)
                        && !translator.batchesTexts()) break;
            }
        }
        return found;
    }

    private boolean retryDue(int i, boolean rewind) {
        // A terminal result belongs to one slot. Eviction can reopen its successful sibling.
        final long now = clock.getAsLong();
        // Seeking may recover local failures, but cannot override a provider's Retry-After.
        if (rewind && (status[i] != STATUS_LIMITED || now >= retryAt[i]) && needsRetry(i, false)) {
            resetAttempts(i, 0);
            status[i] = STATUS_PENDING;
            return true;
        }
        if (!needsRetry(i, true)) return false;
        if (now >= retryAt[i]) return true;
        nextRetry = Math.min(nextRetry, retryAt[i]);
        return false;
    }

    /** Plan only missing positions. One worker owns the batch, including both provider slots. */
    @Nullable
    private Failure[] translateSlot(List<Integer> batch, int slot) {
        String target = slot == PRIMARY_SLOT ? primaryLanguage : secondaryLanguage;
        List<String> missing = new ArrayList<>(batch.size());
        int[] positions = new int[batch.size()];
        synchronized (this) {
            for (int i = 0; i < batch.size(); i++) {
                final int index = batch.get(i);
                if (!missing(index, slot, ready.get(index), true)) continue;
                positions[missing.size()] = i;
                missing.add(source.get(index).text());
            }
        }
        if (missing.isEmpty()) return null;

        TranslationBatch output;
        try {
            traceProvider(target, "dispatch");
            final int first = batch.get(positions[0]);
            output = translator.translateBatch(sourceLanguage, target, missing, this::isActive, () -> wanted(batch),
                    value -> publishActive(first, slot, value));
            if (output.values == null || output.values.size() != missing.size())
                throw new Failure("Incomplete caption batch", 0, false);
        } catch (Failure failure) {
            traceProvider(target, failure.retryable ? "retryable-failure" : "permanent-failure");
            var failures = new Failure[batch.size()];
            for (int i = 0; i < missing.size(); i++) failures[positions[i]] = failure;
            return failures;
        } catch (CancellationException ex) {
            traceProvider(target, "cancelled");
            return null;
        } catch (IOException | RuntimeException ex) {
            Logger.printInfo(() -> "Caption translation failed: " + ex.getClass().getSimpleName());
            return null;
        }

        Failure[] failures = output.failures == null ? null : new Failure[batch.size()];
        boolean showPrimary = false;
        synchronized (this) {
            if (!isActive()) return null;
            for (int i = 0; i < missing.size(); i++) {
                final int index = batch.get(positions[i]);
                String value = output.values.get(i);
                if (value != null && !value.isBlank()) {
                    var values = ready.computeIfAbsent(index, ignored -> new String[SLOT_COUNT]);
                    // An early reply may already have published this cue.
                    if (slot == PRIMARY_SLOT && translatesSecondary() && values[slot] == null
                            && source.get(index).start() <= position && position < source.get(index).end()) {
                        showPrimary = true;
                    }
                    values[slot] = value;
                } else if (failures != null) {
                    failures[positions[i]] = output.failures[i];
                }
            }
        }
        if (showPrimary) changed.accept(this);
        traceProvider(target, failures == null ? "accepted" : "incomplete");
        return failures;
    }

    /** Publish only the live cue. The worker keeps the original fallback batch and budget. */
    private void publishActive(int index, int slot, String value) {
        synchronized (this) {
            if (!isActive() || CaptionInterval.indexAt(source, position) != index) return;
            ready.computeIfAbsent(index, ignored -> new String[SLOT_COUNT])[slot] = value;
        }
        changed.accept(this);
    }

    private void traceProvider(String target, String status) {
        if (CaptionWidthTrace.enabled() && !sourceLanguage.equalsIgnoreCase(target)) {
            CaptionWidthTrace.log("diag-provider", "session=" + CaptionWidthTrace.id(this)
                    + " target=" + CaptionWidthTrace.token(target) + " status=" + status);
        }
    }

    private enum Publication { NONE, UPDATE, FIRST_FAILURE }

    /** Keep retry accounting for prefetched cues without publishing them to the live player. */
    private synchronized Publication finishBatch(List<Integer> batch, @Nullable Failure[] primary,
                                                  @Nullable Failure[] secondary, boolean superseded) {
        if (!isActive()) return Publication.NONE;
        final int live = superseded ? -1 : CaptionInterval.indexAt(source, position);
        Publication result = Publication.NONE;
        for (int i = 0; i < batch.size(); i++) {
            final int index = batch.get(i);
            String[] values = ready.get(index);
            Failure a = primary == null ? null : primary[i];
            Failure b = secondary == null ? null : secondary[i];
            final int failed = Math.max(recordResult(index, PRIMARY_SLOT, translatesPrimary(), values, a),
                    recordResult(index, SECONDARY_SLOT, !superseded && translatesSecondary(), values, b));
            final long delay = Math.max(a == null || !a.retryable ? 0 : a.retryAfterMs,
                    b == null || !b.retryable ? 0 : b.retryAfterMs);
            final boolean incomplete = translatesPrimary() && (values == null || values[PRIMARY_SLOT] == null)
                    || translatesSecondary() && (values == null || values[SECONDARY_SLOT] == null);
            // A seek withdrew this work. It is still pending if the viewer returns.
            if (failed == 0 && delay == 0 && (a != null && a.deferred || b != null && b.deferred)) continue;
            final long wait = Math.max(delay, failed > 0 ? RETRY_BASE_MS << (failed - 1) : 0);
            retryAt[index] = wait > 0 ? clock.getAsLong() + wait : 0;
            status[index] = delay > 0 ? STATUS_LIMITED : incomplete ? STATUS_FAILED : STATUS_READY;
            if (index == live) {
                result = Publication.UPDATE;
                if (incomplete && !failureReported) {
                    result = Publication.FIRST_FAILURE;
                    failureReported = true;
                }
            }
        }
        return result;
    }

    private int recordResult(int index, int slot, boolean translated, @Nullable String[] values, @Nullable Failure failure) {
        byte[] lane = attempts[slot];
        // An exhausted lane skipped this batch. Refilling its sibling cannot restart its delay.
        if (!translated || lane[index] == PERMANENT || lane[index] == MAX_ATTEMPTS) return 0;
        if (failure != null) {
            if (failure.deferred) return 0;
            if (!failure.retryable) {
                lane[index] = PERMANENT;
                return 0;
            }
        }
        if (values != null && values[slot] != null) lane[index] = 0;
        else lane[index]++;
        return lane[index];
    }

    // Called between sends, outside transport locks. Keep replies already paid for.
    private synchronized boolean wanted(List<Integer> batch) {
        return source.get(batch.get(batch.size() - 1)).end() > position
                && source.get(batch.get(0)).start() - position <= lookAhead();
    }

    private void pump() {
        List<Integer> batch = new ArrayList<>(MAX_BATCH_TEXTS);
        while (true) {
            synchronized (this) {
                batch.clear();
                if (isActive()) scanWindow(batch, false);
                if (batch.isEmpty()) {
                    running = false;
                    return;
                }
            }

            Failure[] primary = translatesPrimary() ? translateSlot(batch, PRIMARY_SLOT) : null;
            if (translatesPrimary() && translatesSecondary()) {
                // A seek during the primary call or its redraw can supersede the entire batch.
                if (!isActive()) return;
                if (!wanted(batch)) {
                    if (primary != null) finishBatch(batch, primary, null, true);
                    continue;
                }
            }
            Failure[] secondary = translatesSecondary() ? translateSlot(batch, SECONDARY_SLOT) : null;
            Publication result = finishBatch(batch, primary, secondary, false);
            if (!isActive()) return;
            if (result != Publication.NONE) changed.accept(this);
            if (result == Publication.FIRST_FAILURE && isActive()) failed.accept(this);
        }
    }

    @Nullable
    private String rendered(int index, int slot, @Nullable String[] values, String text,
                            @Nullable String language, boolean enabled) {
        if (!enabled || language == null) return "";
        if (language.equalsIgnoreCase(sourceLanguage)) return text;
        String value = slotValue(index, slot, values);
        return value != null ? value : translator.cached(sourceLanguage, language, text);
    }

    @Nullable
    Snapshot snapshot(long time) {
        return snapshot(time, false);
    }

    @Nullable
    Snapshot snapshot(long time, boolean paused) {
        return snapshot(time, paused, time);
    }

    /** The selected interval and actual remaining exposure can differ on a merged native frame. */
    @Nullable
    Snapshot snapshot(long time, boolean paused, long positionMs) {
        return snapshot(time, paused, positionMs, null);
    }

    @Nullable
    synchronized Snapshot snapshot(long time, boolean paused, long positionMs, @Nullable CharSequence nativeText) {
        if (!isActive()) return null;

        final int found = CaptionInterval.indexAt(source, time);
        if (found < 0) {
            lastIndex = -1;
            displayed = null;
            lastDisplayTime = time;
            return null;
        }

        if (found == lastIndex && displayed != null && displayed.complete && time >= lastDisplayTime) {
            lastDisplayTime = time;
            return visibleSource(nativeText);
        }
        if (found != lastIndex) checkLength(found);
        CaptionInterval cue = source.get(found);
        String[] output = ready.get(found);
        String first = rendered(found, PRIMARY_SLOT, output, cue.text(), primaryLanguage, translatePrimary);
        String second = rendered(found, SECONDARY_SLOT, output, cue.text(), secondaryLanguage, translateSecondary);
        if (translatesPrimary() && FAILED_OUTPUT.equals(first)) first = null;
        // A provider cooldown defers delivery without charging an attempt. Keep the
        // source available throughout the wait and any outstanding retry.
        final boolean unavailable = translatesPrimary() && first == null
                && (attempts[PRIMARY_SLOT][found] != 0 || retryAt[found] > 0);
        if (translatesSecondary() && FAILED_OUTPUT.equals(second)) second = null;

        final boolean complete = first != null && second != null;
        if (first == null) first = unavailable ? cue.text() : "";
        if (second == null) second = "";

        // The player can sample many times while a request is pending. Allocate only
        // when a replacement can actually be displayed.
        final boolean seekBack = lastDisplayTime != Long.MIN_VALUE && time < lastDisplayTime - SEEK_BACK_THRESHOLD_MS;
        boolean replace = found != lastIndex || displayed == null || seekBack;
        final boolean current = positionMs >= cue.start() && positionMs < cue.end();
        final boolean readable = current && (paused || cue.end() - Math.max(time, positionMs)
                >= StableCaptionBlockPolicy.MIN_DURATION_MS * (double) playbackRate);
        if (!replace && !displayed.complete) {
            if (readable) {
                replace = translatesPrimary() && !unavailable && !first.equals(displayed.primary)
                        || translatesSecondary() && !second.equals(displayed.secondary)
                        || unavailable != displayed.sourceFallback;
            } else if (current && unavailable && displayed.primary.isEmpty()) {
                // Recover only the primary. A new companion still needs time to be read.
                replace = true;
                second = displayed.secondary;
            }
        }
        if (replace) {
            if (unavailable && sourceLanguage.equalsIgnoreCase(secondaryLanguage)) second = "";
            // Keep the reservation stable for this sample, even if a later refresh misses the deadline.
            displayed = new Snapshot(cue, first, second, complete, unavailable,
                    readable && !complete && secondaryLanguage != null);
        }
        lastIndex = found;
        lastDisplayTime = time;
        return visibleSource(nativeText);
    }

    /** One request may span several complete native cues. Update only the source lane,
     * including source fallback, without admitting a late translation or changing its key. */
    private Snapshot visibleSource(@Nullable CharSequence text) {
        if (text == null) return displayed;
        final boolean first = displayed.sourceFallback || translatePrimary && sourceLanguage.equalsIgnoreCase(primaryLanguage);
        final boolean second = !first && translateSecondary && sourceLanguage.equalsIgnoreCase(secondaryLanguage);
        if (first && !displayed.primary.contentEquals(text) || second && !displayed.secondary.contentEquals(text)) {
            displayed = new Snapshot(source.get(lastIndex), first ? text.toString() : displayed.primary,
                    second ? text.toString() : displayed.secondary, displayed.complete, displayed.sourceFallback,
                    displayed.awaitingPeer);
        }
        return displayed;
    }

    @Nullable synchronized Snapshot retainedAt(long time) {
        return isActive() && displayed != null && displayed.start <= time && time < displayed.end ? displayed : null;
    }

    @Nullable
    CaptionInterval sourceAt(long time) {
        final int index = CaptionInterval.indexAt(source, time);
        return index < 0 ? null : source.get(index);
    }
}
