/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/4149
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.os.Build;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.style.LineBreakConfigSpan;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import org.w3c.dom.Document;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.CancellationException;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.VideoState;

/**
 * Native source timing and paint, with complete immutable text between block boundaries.
 * Does nothing unless stable caption blocks or a secondary caption language are enabled.
 */
@SuppressWarnings("unused")
public final class StableCaptionBlocks {
    private static final ThreadLocal<State> parsing = new ThreadLocal<>();
    private static final Object FIXED_PARAGRAPH = new Object();

    private static final ThreadLocal<TextPaint> metricScratch = ThreadLocal.withInitial(TextPaint::new);

    private static final class BlockWidth {
        final int pixels;
        final TextPaint metrics;
        @Nullable String rejection;

        final CaptionPhrasing phrasing;

        BlockWidth(int pixels, TextPaint metrics, CaptionPhrasing phrasing) {
            this.phrasing = phrasing;
            this.pixels = pixels;
            this.metrics = metrics;
        }
    }

    /**
     * Block rendering is supported on Android 10 and later. Both settings require a restart.
     */
    private static final boolean ENABLED = isPatchIncluded() && CaptionsActive.captions()
            && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
            && (Settings.STABLE_CAPTION_BLOCKS.get()
            || CaptionLanguage.hasSecondaryPreference(Settings.SECONDARY_CAPTION_LANGUAGE.get()));

    private StableCaptionBlocks() {}

    @SuppressWarnings("SameReturnValue")
    private static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    static boolean isEnabled() {
        return ENABLED;
    }

    public interface Timeline {
        // Methods are added during patching.
        List<?> patch_getOriginalCaptions(long time);

        @Nullable
        @SuppressWarnings("SameReturnValue")
        State patch_getBlockState();

        void patch_setBlockState(State state);

        Timeline patch_mergeWith(Timeline other);

        List<Long> patch_getCaptionEventTimes();
    }

    public interface Cue {
        default boolean patch_hasAuthoredCaptionBackground() { return false; }

        int patch_getCaptionId();

        @SuppressWarnings("BooleanMethodIsAlwaysInverted")
        boolean patch_isCaptionVisible();

        default boolean patch_hasDefaultCaptionHorizontalPlacement() {
            return false;
        }

        default boolean patch_hasDefaultCaptionPlacement() {
            return false;
        }

        // Methods are added during patching.
        CharSequence patch_getOriginalCaptionVisible();

        CharSequence patch_getOriginalCaptionFull();

        Frame patch_getBlockFrame();

        Object patch_copyBlockFrame(Frame frame);
    }

    public interface Window {
        // Methods are added during patching.
        Object patch_getCaptionCue();

        Object patch_getCaptionMeasureRow();

        int patch_getCaptionBackgroundColor();

        List<CharSequence> patch_getFullCaptionLines();

        List<CharSequence> patch_getVisibleCaptionLines();

        void patch_setCaptionMeasuredSize(int width, int height);
    }

    public interface Row {
        // Methods are added during patching.
        void patch_setCaptionText(CharSequence text);

        StaticLayout patch_getCaptionLayout();

        boolean patch_usesCaptionRowPadding();
    }

    public static final class Frame {
        final State state;
        @Nullable final CaptionTracks.NativeRequest origin;
        final long time, key;
        final boolean nativeStyle;
        private final boolean gap;
        private final int language;

        Frame(State state, long time, long key) {
            this(state, time, key, -1, false);
        }

        Frame(State state, long time, long key, int language, boolean nativeStyle) {
            this(state, state.nativeRequest, time, key, language, nativeStyle);
        }

        Frame(State state, @Nullable CaptionTracks.NativeRequest origin, long time, long key,
              int language, boolean nativeStyle) {
            this(state, origin, time, key, language, nativeStyle, false);
        }

        private Frame(State state, @Nullable CaptionTracks.NativeRequest origin, long time, long key,
                      int language, boolean nativeStyle, boolean gap) {
            this.gap = gap;
            this.state = state;
            this.origin = origin;
            this.time = time;
            this.key = key;
            this.language = language;
            this.nativeStyle = nativeStyle;
        }

        private long playerTime() {
            var reference = origin == null ? null : origin.owner().catalog().player();
            var player = reference == null ? null : reference.get();
            if (!VideoInformation.isForegroundCaptionPlayer(player)) return time;
            final long now = player.patch_getVideoTime();
            return now < 0 ? time : now;
        }

        /** A delayed window bind can carry an expired event. A plain provider pair shares
         * one clock, whereas merged uploads must stay on the host's independently sampled frame. */
        long providerTime(long position) {
            return state.mergedTracks == null ? Math.max(time, position) : time;
        }

        /** Capture stays active in native mode so the bilingual toggle can reuse this timeline. */
        public boolean usesBlockLayout() {
            if (nativeStyle || origin != state.nativeRequest) return false;
            return CaptionTracks.attachedTranslation(state, origin) != null
                    || state.policy != null && state.automatic && Settings.STABLE_CAPTION_BLOCKS.get();
        }

        private boolean nativeTiming() {
            var policy = state.policy;
            return policy != null && policy.nativeTiming && state.automatic && Settings.STABLE_CAPTION_BLOCKS.get();
        }

        /** Plain merged timelines may use an upload as the carrier, including during source gaps.
         * A separate styled window already supplies the original source cue. */
        @Nullable
        CharSequence sourceText(Cue carrier) {
            var source = state.captured;
            if (source == null || source.policy() == null || !source.policy().nativeTiming) return null;
            return state.nativePair == null && state.unmergedPrimary != null
                    ? UploadedCaptionPair.text(state.unmergedPrimary, time)
                    : carrier.patch_getOriginalCaptionVisible();
        }

        /** Playback and paused reading use the same timeline for each visible overlay lane. */
        @Nullable
        UploadedCaptionPair.Frame lanes(long position, @Nullable CaptionSession.Snapshot cue) {
            if (state.nativePair != null) return cue == null ? null : state.nativePair.fallback(cue);
            if (state.mergedTracks != null) {
                return state.mergedTracks.at(position, cue == null ? "" : cue.primary,
                        cue == null ? "" : cue.secondary, cue == null ? -1 : cue.start);
            }
            return cue == null ? null : new UploadedCaptionPair.Frame(cue.primary, cue.secondary, cue.start, cue.start);
        }

        /** Placement belongs to the whole ordinary document, regardless of optional reflow. */
        public boolean usesDefaultBlockPlacement() {
            return state.automatic && usesBlockLayout();
        }

        /** Injection point: native styled windows need a separate id for each language. */
        public int captionId(int original) {
            if (state.nativePair == null) return original;
            return nativeStyle ? (int) key : language == 1 ? -1 : -2;
        }

        boolean secondaryNativeCaption() {
            return state.nativePair != null && language == 1;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Frame f && f.state == state && f.origin == origin && f.key == key
                    && f.language == language && f.nativeStyle == nativeStyle && f.gap == gap;
        }

        @Override
        public int hashCode() {
            int hash = 31 * System.identityHashCode(state) + System.identityHashCode(origin);
            hash = 31 * hash + Long.hashCode(key);
            hash = 31 * hash + language;
            hash = 31 * hash + Boolean.hashCode(nativeStyle);
            return 31 * hash + Boolean.hashCode(gap);
        }
    }

    public static final class State {
        @Nullable
        volatile CaptionTracks.NativeRequest nativeRequest;
        final boolean automatic;
        @Nullable NativeCaptionPair nativePair;
        @Nullable Timeline unmergedPrimary;
        @Nullable UploadedCaptionPair mergedTracks;
        boolean isNativeSource() {
            return nativePair == null && captured != null && captured.nativeIntervals() != null;
        }
        @Nullable
        volatile StableCaptionBlockPolicy policy;
        @Nullable
        CaptionTracks.Captured captured;
        private final Map<View, Cache> caches = new WeakHashMap<>();
        // UI thread only. Keep the last three geometries across window replacements.
        private final List<Cache.Plan> plans = new ArrayList<>();

        State(boolean automatic) {
            this.automatic = automatic;
        }
    }

    private static final class Cache {
        final int width;
        final int readingWidth;
        final TextPaint paint;
        @Nullable final TextPaint blockMetrics;
        final StableCaptionBlockPolicy policy;
        @Nullable final CaptionPhrasing translatedPhrasing;
        @Nullable List<StableCaptionBlockPolicy.Block> blocks;
        volatile boolean cancelled;
        StableCaptionBlockPolicy.Block last;
        long lastSourceTime = -1;
        CharSequence text;
        @Nullable BlockWidth lastWidth;
        List<CharSequence> nativeFull, nativeVisible;

        Cache(int width, TextPaint paint, @Nullable TextPaint metrics, State state, int readingWidth) {
            this.policy = state.policy;
            // A translation tag can guide line breaks on generated pages without
            // changing source joins, complete cues or provider request boundaries.
            var source = state.captured;
            translatedPhrasing = source != null && source.track().translated
                    ? CaptionPhrasing.forLanguage(source.track().nativeLanguage) : null;
            this.width = width;
            this.readingWidth = readingWidth;
            this.paint = new TextPaint();
            this.paint.set(paint);
            blockMetrics = metrics == null ? null : new TextPaint();
            if (blockMetrics != null) blockMetrics.set(metrics);
        }

        private boolean matchesMetrics(TextPaint base, @Nullable TextPaint effective) {
            if (blockMetrics == null || effective == null) {
                return blockMetrics == effective && CaptionTextLayout.sameMetrics(paint, base);
            }
            return CaptionTextLayout.sameMetrics(blockMetrics, effective);
        }

        boolean fits(String text) {
            return measure(text, readingWidth).fits(readingWidth);
        }

        StableCaptionBlockPolicy.Lines measure(String text, int limit) {
            if (cancelled) throw new CancellationException();
            StaticLayout layout = CaptionTextLayout.blockLayout(text, blockMetrics, limit)
                    .setIncludePad(true).build();
            final int lines = layout.getLineCount();
            return lines > 2 ? new StableCaptionBlockPolicy.Lines(lines, 0)
                    : CaptionTextLayout.layoutLines(layout);
        }

        // Never share mounted text, native restoration buffers or seek history between views.
        private record Plan(int width, int preferred, TextPaint metrics,
                            List<StableCaptionBlockPolicy.Block> blocks) {}

        // Only the captured document and paint are needed off the UI thread.
        // A replaced window cannot install a result into its successor.
        void plan(View view, State state, boolean automatic) {
            // Manual width uses preferred == width, which disables the compact pass.
            var plans = state.plans;
            for (int i = 0; i < plans.size(); i++) {
                Plan plan = plans.get(i);
                if (!CaptionViewportPolicy.compatiblePlanWidth(width, readingWidth, plan.width, plan.preferred)
                        || !CaptionTextLayout.sameMetrics(plan.metrics, blockMetrics)) continue;
                // Keep showing timed pages while the exact width is measured. A one-pixel
                // difference can still change a line break, so only an exact hit skips planning.
                blocks = plan.blocks;
                if (plan.width == width) {
                    plans.add(plans.remove(i));
                    return;
                }
            }
            WeakReference<View> target = new WeakReference<>(view);
            Utils.runOnBackgroundThread(() -> {
                try {
                    var ready = policy.planDisplay(width, readingWidth, automatic, this::measure);
                    Utils.runOnMainThread(() -> {
                        View current = target.get();
                        if (current == null || state.policy != policy || state.caches.get(current) != this) return;
                        if (plans.size() == 3) plans.remove(0);
                        plans.add(new Plan(width, readingWidth, blockMetrics, ready));
                        blocks = ready;
                        current.requestLayout();
                    });
                } catch (CancellationException cancelled) {
                    Logger.printDebug(() -> "Caption plan superseded by a viewport change");
                } catch (Exception ex) {
                    Logger.printException(() -> "Stable caption planning failure", ex);
                }
            });
        }
    }

    /**
     * Called before a caption track is parsed.
     */
    static void setAutomaticTrack(boolean automatic, boolean captureSource) {
        if (!ENABLED) return;
        parsing.remove();
        if (captureSource || automatic && Settings.STABLE_CAPTION_BLOCKS.get()) {
            parsing.set(new State(automatic));
        }
    }

    static boolean isCapturing() {
        return parsing.get() != null;
    }

    static void capture(@Nullable Document document, @Nullable CaptionTracks.Track source) {
        try {
            State state = parsing.get();
            if (state != null && state.automatic && Settings.STABLE_CAPTION_BLOCKS.get()) {
                state.policy = StableCaptionBlockPolicy.parseForStableBlocks(
                        document, CaptionPhrasing.forLanguage(
                                source == null || source.translated ? null : source.nativeLanguage));
            }
            if (CaptionWidthTrace.enabled()) {
                CaptionWidthTrace.log("capture", "request=" + CaptionWidthTrace.parserRequest()
                        + " state=" + CaptionWidthTrace.id(state)
                        + " automatic=" + (state != null && state.automatic)
                        + " stableSetting=" + Settings.STABLE_CAPTION_BLOCKS.get()
                        + " xml=" + (document == null ? "unavailable" : document.getDocumentElement().getTagName())
                        + " " + (state == null || state.policy == null ? "noPolicy" : state.policy.traceSource()));
            }
            // Bind an eligible display plan to its exact track. Only a configured second
            // language can need a separate translation source, even with its menu toggle off.
            if (state != null && source != null && (state.policy != null
                    || !source.translated && CaptionTracks.hasSecondaryLanguage())) {
                state.captured = CaptionTracks.Captured.fromXml(source, document, state.policy);
            }
        } catch (Exception ex) {
            // A caption file that cannot be captured uses the native captions.
            Logger.printException(() -> "capture failure", ex);
        }
    }

    static void requestLayout(State state) {
        for (View view : new ArrayList<>(state.caches.keySet())) {
            if (view != null) view.requestLayout();
        }
    }

    /**
     * Injection point.
     * Called at the end of the caption timeline constructor.
     */
    @Nullable
    public static State takeState(Object timeline) {
        if (!ENABLED) return null;
        State state = parsing.get();
        parsing.remove();
        boolean transfer = state != null && (state.policy != null || state.captured != null);
        try {
            if (CaptionWidthTrace.enabled()) CaptionWidthTrace.timeline(timeline, state, transfer,
                    state != null && state.policy != null, state != null && state.captured != null);
        } catch (Exception ex) {
            Logger.printException(() -> "takeState failure", ex);
        }
        return transfer ? state : null;
    }

    /** Native player stages recreate cues, but retain their styled full-text sequence. */
    @Nullable
    public static CharSequence carryFrame(@Nullable CharSequence text, @Nullable Frame frame) {
        if (Utils.isEmpty(text) || frame == null) return text;
        try {
            SpannableStringBuilder copy = new SpannableStringBuilder(text);
            for (Frame previous : copy.getSpans(0, copy.length(), Frame.class))
                copy.removeSpan(previous);
            // Native rows clear and refill the same Editable. An inclusive span survives
            // clear() and otherwise retains every earlier frame on each reused row.
            copy.setSpan(frame, 0, copy.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            return copy;
        } catch (Exception ex) {
            Logger.printException(() -> "carryFrame failure", ex);
            return text;
        }
    }

    @Nullable
    public static Frame frameOf(@Nullable CharSequence text) {
        if (!(text instanceof Spanned spanned) || Utils.isEmpty(text)) return null;
        Frame[] frames = spanned.getSpans(0, text.length(), Frame.class);
        return frames.length == 1 ? frames[0] : null;
    }

    /**
     * Drag targets are speculative. Keep the native preview, without binding a provider frame
     * that would change demand or the last readable translation even on a canceled drag.
     */
    public static List<?> preview(Timeline timeline, long time) {
        Timeline source = timeline;
        boolean useBlocks = false;
        if (ENABLED) {
            try {
                State state = timeline.patch_getBlockState();
                if (state != null) {
                    if (state.unmergedPrimary != null) source = state.unmergedPrimary;
                    useBlocks = CaptionTracks.attachedTranslation(state, state.nativeRequest) == null;
                }
            } catch (Exception ex) {
                Logger.printException(() -> "preview failure", ex);
            }
        }
        return useBlocks ? present(timeline, time) : source.patch_getOriginalCaptions(time);
    }

    /**
     * Injection point.
     * Called instead of the caption sampler, if the timeline has a block state.
     */
    @SuppressWarnings("DataFlowIssue")
    public static List<?> present(Timeline timeline, long time) {
        List<?> original = null;
        boolean sampled = false;
        State state = null;
        try {
            state = timeline.patch_getBlockState();
            // Native sampling can block while the same cached state is rebound to a different request.
            CaptionTracks.NativeRequest origin = state == null ? null : state.nativeRequest;
            if (state != null && state.unmergedPrimary != null && !CaptionTracks.isCurrentMerge(state, origin)) {
                traceFrame(timeline, state, "stale-merge");
                return state.unmergedPrimary.patch_getOriginalCaptions(time);
            }
            List<?> result;
            if (state != null && state.nativePair != null) {
                traceFrame(timeline, state, "native-pair");
                result = state.nativePair.at(time, state, origin, CaptionTracks.attachedTranslation(state, origin));
            } else {
                original = timeline.patch_getOriginalCaptions(time);
                sampled = true;
                result = presentOriginal(timeline, time, state, origin, original);
            }
            // Sampling either representation can block while its owner or uploaded tracks change.
            if (state != null && state.unmergedPrimary != null && !CaptionTracks.isCurrentMerge(state, origin)) {
                return state.unmergedPrimary.patch_getOriginalCaptions(time);
            }
            return result;
        } catch (Exception ex) {
            Logger.printException(() -> "present failure", ex);
            if (state != null && state.unmergedPrimary != null) {
                return state.unmergedPrimary.patch_getOriginalCaptions(time);
            }
            return sampled ? original : timeline.patch_getOriginalCaptions(time);
        }
    }

    private static List<?> presentOriginal(Timeline timeline, long time, @Nullable State state,
                                           @Nullable CaptionTracks.NativeRequest origin, @Nullable List<?> original) {
        if (state == null || original == null || !CaptionTracks.isCurrentPresentation(state, origin)) {
            traceFrame(timeline, state, state == null ? "no-state" : original == null ? "no-native-sample" : "stale-owner");
            return original;
        }
        CaptionSession session = CaptionTracks.attachedTranslation(state, origin);
        final boolean nativeSource = state.isNativeSource() && session != null;
        final boolean uploaded = session != null && state.mergedTracks != null;
        var captured = state.captured;
        StableCaptionBlockPolicy policy = session != null && captured != null ? captured.policy() : state.policy;
        if (!nativeSource && (policy == null || original.size() > 1 && !uploaded)) {
            traceFrame(timeline, state, policy == null ? "no-policy" : "multiple-native-cues");
            return original;
        }
        Frame frame = new Frame(state, origin, time, Long.MIN_VALUE, -1, false);
        final boolean blocks = frame.usesBlockLayout();
        // Native sampling can run ahead on a worker. Only the UI sample drives provider demand.
        if (session != null && time >= 0 && Utils.isCurrentlyOnMainThread())
            session.demand(frame.providerTime(frame.playerTime()), VideoInformation.getPlaybackSpeed());
        if (uploaded || nativeSource) {
            if (!uploaded && nativeSource && session.sourceAt(time) == null) return original;
            // The merged timeline has the cues of all languages, and the overlay shows the text.
            // Keep one visible cue as the window of the overlay.
            for (Object candidate : original) {
                if (!(candidate instanceof Cue cue)) continue;
                CharSequence text = cue.patch_getOriginalCaptionVisible();
                if (Utils.isNotEmpty(text)) {
                    Object copy = cue.patch_copyBlockFrame(new Frame(state, origin, time, time, -1, false));
                    traceFrame(timeline, state, copy == null ? "copy-failed" : "overlay-frame");
                    return copy == null ? original : Collections.singletonList(copy);
                }
            }
            traceFrame(timeline, state, "no-visible-overlay-cue");
            return Collections.emptyList();
        }
        if (session == null ? frame.nativeTiming() : policy.nativeTiming) {
            // The host has already resolved overlaps, visibility and clears. Never sample a
            // different time, or turn the last word of a progressive cue into a whole page.
            if (original.size() != 1 || !(original.get(0) instanceof Cue cue) || !cue.patch_isCaptionVisible()
                    || !NativeCaptionFormatting.ordinary(cue) || Utils.isEmpty(cue.patch_getOriginalCaptionVisible())
                    || !TextUtils.equals(cue.patch_getOriginalCaptionVisible(), cue.patch_getOriginalCaptionFull()))
                return original;
            // Providers still need a distinct binding when identical text occurs in consecutive
            // source intervals. The key never substitutes text or changes the host sample.
            Object copy = cue.patch_copyBlockFrame(session == null ? frame
                    : new Frame(state, origin, time, policy.templateTime(time), -1, false));
            return copy == null || copy == cue ? original : Collections.singletonList(copy);
        }
        final boolean empty = blocks && (original.isEmpty() || original.size() == 1
                && original.get(0) instanceof Cue c && Utils.isEmpty(c.patch_getOriginalCaptionVisible()));
        // A missing native sample can only bridge a short, uncleared inter-row gap.
        // Leave silence inside a row and native-complete timing alone.
        final boolean gap = empty && session == null;
        if (gap && !original.isEmpty() && original.get(0) instanceof Cue current
                && (!current.patch_isCaptionVisible() || !NativeCaptionFormatting.ordinary(current))) return original;
        final long template = blocks ? policy.templateTime(time, gap) : time;
        if (template < 0) {
            traceFrame(timeline, state, "no-template");
            return original;
        }

        List<?> source = empty ? timeline.patch_getOriginalCaptions(template) : original;
        final Cue cue;
        if (source != null && source.size() == 1 && source.get(0) instanceof Cue candidate) {
            cue = candidate;
            if (gap && (!cue.patch_isCaptionVisible() || Utils.isEmpty(cue.patch_getOriginalCaptionVisible())
                    || !NativeCaptionFormatting.ordinary(cue) || !CaptionTracks.isCurrentPresentation(state, origin)))
                return original;
        } else {
            traceFrame(timeline, state, "no-single-template-cue");
            return original;
        }
        // Keep authored settings on native fallbacks while a progressive plan is being measured.
        if (blocks && session == null && !NativeCaptionFormatting.ordinary(cue)) return original;
        Object copy =
                cue.patch_copyBlockFrame(
                        blocks ? new Frame(state, origin, time, template, -1, false, gap) : frame);
        traceFrame(timeline, state, copy == null ? "copy-failed" : blocks ? "stable-frame" : "plain-frame");
        return copy == null ? original : Collections.singletonList(copy);
    }

    private static void traceFrame(Timeline timeline, @Nullable State state, String status) {
        if (CaptionWidthTrace.enabled()) CaptionWidthTrace.log("diag-frame",
                "timeline=" + CaptionWidthTrace.id(timeline) + " state=" + CaptionWidthTrace.id(state)
                        + " status=" + status);
    }

    /**
     * Player subclasses may recreate cue placement; only marked ASR blocks use default center
     * placement.
     */
    public static List<?> centerBlocks(@Nullable List<?> original) {
        if (!ENABLED || original == null || original.size() != 1
                || !(original.get(0) instanceof Cue cue)) {
            return original;
        }
        try {
            Frame frame = cue.patch_getBlockFrame();
            if (frame == null || !frame.usesBlockLayout()) return original;
            Object copy = cue.patch_copyBlockFrame(frame);
            if (CaptionWidthTrace.enabled()) {
                CaptionWidthTrace.log("center", "state=" + CaptionWidthTrace.id(frame.state)
                        + " incomingDefault=" + cue.patch_hasDefaultCaptionPlacement()
                        + " resultDefault=" + (copy instanceof Cue result && result.patch_hasDefaultCaptionPlacement())
                        + " replaced=" + (copy != null && copy != cue));
            }
            return copy == null || copy == cue ? original : Collections.singletonList(copy);
        } catch (Exception ex) {
            Logger.printException(() -> "centerBlocks failure", ex);
            return original;
        }
    }

    /**
     * Before native measurement. Only a complete ordinary cue needs the measured native
     * rows back for an optional visual correction. All other paths finish preparation here.
     */
    @Nullable
    public static Frame prepare(View view, int widthSpec) {
        try {
            CaptionPresentation.restore(view);
            NativeCaptionDirection.prepareMultiRow(view);
            if (!ENABLED) return null;
            DualCaptionOverlay.begin(view);
            if (!(view instanceof Window window)
                    || !(window.patch_getCaptionCue() instanceof Cue cue)) return null;
            Frame frame = cue.patch_getBlockFrame();
            if (frame == null || frame.nativeStyle) {
                if (CaptionWidthTrace.enabled()) {
                    CaptionWidthTrace.log("fallback", "window=" + CaptionWidthTrace.id(view)
                            + " reason=" + (frame == null ? "noFrame" : "nativeStyle"));
                }
                return null;
            }
            Cache cache = frame.state.caches.get(view);
            List<CharSequence> full = window.patch_getFullCaptionLines(),
                    visible = window.patch_getVisibleCaptionLines();
            List<CharSequence> nativeFull = null, nativeVisible = null;
            if (frame.gap) {
                // Borrow the native window only. Pending plans, stale frames and rejected
                // layouts must fall back to silence, never to the previous native row.
                full.clear();
                visible.clear();
            } else if (marked(full) || marked(visible)) {
                if (cache == null || cache.nativeFull == null) return null;
                nativeFull = cache.nativeFull;
                nativeVisible = cache.nativeVisible;
                full.clear();
                full.addAll(nativeFull);
                visible.clear();
                visible.addAll(nativeVisible);
            }
            if (!CaptionTracks.isCurrentPresentation(frame.state, frame.origin)) return null;
            CaptionSession session = CaptionTracks.attachedTranslation(frame.state, frame.origin);
            if (session == null && frame.nativeTiming()) {
                // A later bilingual toggle can invalidate the window even when no layout cache is needed.
                if (cache == null && CaptionTracks.hasSecondaryLanguage()) frame.state.caches.put(view, null);
                return frame;
            }
            final long position = session == null ? frame.time : frame.playerTime();
            if (session != null && frame.time >= 0)
                session.demand(frame.providerTime(position), VideoInformation.getPlaybackSpeed());
            if (!frame.usesBlockLayout()) return null;
            Object nativeRow = window.patch_getCaptionMeasureRow();
            if (!(nativeRow instanceof Row row) || !(nativeRow instanceof View measure)) return null;
            int width =
                    View.MeasureSpec.getSize(widthSpec)
                            - view.getPaddingLeft()
                            - view.getPaddingRight();
            if (width <= 0) return null;
            // EXACTLY discovers native legacy/new padding semantics without guessing row fields.
            row.patch_setCaptionText("M");
            measure.measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            StaticLayout probe = row.patch_getCaptionLayout();
            if (probe == null || probe.getWidth() <= 0) return null;
            TextPaint effectiveMetrics = null;
            if (session == null) {
                effectiveMetrics = metricScratch.get();
                if (!CaptionTextLayout.resolveBlockMetrics(probe.getText(), probe.getPaint(), effectiveMetrics)) {
                    if (CaptionWidthTrace.enabled()) {
                        CaptionWidthTrace.log("fallback", "window=" + CaptionWidthTrace.id(view)
                                + " reason=unsupportedMetrics");
                    }
                    return null;
                }
            }
            if (CaptionWidthTrace.enabled()) {
                CaptionWidthTrace.log("probe", "window=" + CaptionWidthTrace.id(view)
                        + " state=" + CaptionWidthTrace.id(frame.state)
                        + " effectiveSpec=" + View.MeasureSpec.getSize(widthSpec)
                        + " rowSpec=" + width + " fontPx=" + Math.round(probe.getPaint().getTextSize())
                        + " metrics=" + CaptionWidthTrace.metrics(effectiveMetrics == null ? probe.getPaint() : effectiveMetrics)
                        + " cacheWidth=" + (cache == null ? 0 : cache.width));
            }
            final boolean automatic = session == null && CaptionViewportPatch.automaticWidthProfile();
            int limit = probe.getWidth();
            if (automatic && view.getParent() instanceof ViewGroup parent) {
                var picture = CaptionViewportPatch.contentBounds(parent);
                if (picture != null) {
                    final int padding = View.MeasureSpec.getSize(widthSpec) - limit;
                    limit = Math.min(limit, picture.pixelWidth() - padding);
                    if (limit <= 0) return null;
                }
            }
            final int preferred = automatic ? CaptionTextLayout.preferredReadingWidth(limit, effectiveMetrics) : limit;
            if (cache == null || cache.width != limit || cache.readingWidth != preferred
                    || cache.policy != frame.state.policy || !cache.matchesMetrics(probe.getPaint(), effectiveMetrics)) {
                if (cache != null) cache.cancelled = true;
                cache = new Cache(limit, probe.getPaint(), effectiveMetrics, frame.state, preferred);
                frame.state.caches.put(view, cache);
                if (session == null) cache.plan(view, frame.state, automatic);
            }
            cache.nativeFull = nativeFull == null ? new ArrayList<>(full) : nativeFull;
            cache.nativeVisible = nativeVisible == null ? new ArrayList<>(visible) : nativeVisible;
            if (session != null) {
                renderTranslation(view, frame, cache, width, full, visible, session, position, frame.sourceText(cue));
                return null;
            }
            if (cache.blocks == null) return null;
            if (frame.time < cache.lastSourceTime) cache.last = null;
            cache.lastSourceTime = frame.time;
            StableCaptionBlockPolicy.Block block = StableCaptionBlockPolicy.at(cache.blocks, frame.time);
            if (block == null || !CaptionTracks.isCurrentPresentation(frame.state, frame.origin)) return null;
            if (!block.fits) {
                if (cache.last != null && cache.lastWidth != null && cache.lastWidth.rejection == null
                        && full.size() == 2 && visible.size() == 2) {
                    CharSequence text = full.get(0), shown = visible.get(0);
                    if (text != null && TextUtils.equals(text, shown)) {
                        final int keep = cache.policy.nativeSuffix(cache.last, block, frame.time, text);
                        if (keep > 0) {
                            CharSequence suffix = text.subSequence(keep, text.length());
                            full.set(0, suffix);
                            visible.set(0, shown == text ? suffix : shown.subSequence(keep, shown.length()));
                        }
                    }
                }
                return null;
            }
            if (cache.last != block) {
                mark(cache, block.text, Math.min(block.layoutWidth, cache.width), cache.translatedPhrasing != null
                        ? cache.translatedPhrasing : cache.policy.phrasing);
                cache.last = block;
                if (CaptionWidthTrace.enabled()) {
                    CaptionWidthTrace.log("plan", "window=" + CaptionWidthTrace.id(view) + " start=" + block.start
                            + " end=" + block.end + " width=" + block.layoutWidth);
                }
            }
            mount(cache, full, visible);
        } catch (Exception ex) {
            Logger.printException(() -> "prepare failure", ex);
        }
        return null;
    }

    private static int readingWidth(View view, int width, @Nullable TextPaint metrics) {
        if (metrics == null || !CaptionViewportPatch.automaticWidthProfile()) return width;
        var video = view.getParent() instanceof ViewGroup parent ? CaptionViewportPatch.contentBounds(parent) : null;
        return CaptionViewportPolicy.stableReadingWidth(width, video == null ? width : video.pixelWidth(),
                CaptionTextLayout.preferredReadingWidth(width, metrics));
    }

    private static void mark(Cache cache, String value, int width, CaptionPhrasing phrasing) {
        SpannableStringBuilder text = new SpannableStringBuilder(value);
        // YouTube reuses its Editable. Both markers must disappear when the text is cleared.
        text.setSpan(FIXED_PARAGRAPH, 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        cache.lastWidth = new BlockWidth(width, cache.blockMetrics, phrasing);
        text.setSpan(cache.lastWidth, 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        cache.text = text;
    }

    private static boolean mount(Cache cache, List<CharSequence> full, List<CharSequence> visible) {
        if (cache.lastWidth.rejection != null) return false;
        full.clear();
        full.add(cache.text);
        visible.clear();
        visible.add(cache.text);
        return true;
    }

    /** Inspect actual shaped rows before doing any work on a complete caption. A successful
     * replacement gets the same final native measurement and mismatch recovery as a planned page. */
    public static boolean reflow(View view, int widthSpec, Frame frame) {
        try {
            if (!(view instanceof ViewGroup group) || !(view instanceof Window window)
                    || !(window.patch_getCaptionCue() instanceof Cue cue) || cue.patch_getBlockFrame() != frame)
                return false;
            var visible = window.patch_getVisibleCaptionLines();
            var full = window.patch_getFullCaptionLines();
            final int rows = visible.size();
            if (rows < 1 || rows > 2 || rows != full.size() || group.getChildCount() < rows) return false;
            int width = View.MeasureSpec.getSize(widthSpec) - view.getPaddingLeft() - view.getPaddingRight();
            int count = 0;
            float widest = 0;
            StaticLayout layout = null;
            for (int i = 0; i < rows; i++) {
                View child = group.getChildAt(i);
                if (!(child instanceof Row row) || (layout = row.patch_getCaptionLayout()) == null
                        || !TextUtils.equals(layout.getText(), visible.get(i))) return false;
                if (i == 0 && row.patch_usesCaptionRowPadding())
                    width -= child.getPaddingLeft() + child.getPaddingRight();
                count += layout.getLineCount();
                for (int j = 0; j < layout.getLineCount(); j++) widest = Math.max(widest, layout.getLineMax(j));
            }
            TextPaint metrics = metricScratch.get();
            if (width <= 0 || !CaptionTextLayout.resolveBlockMetrics(layout.getText(), layout.getPaint(), metrics))
                return false;
            final int limit = readingWidth(view, width, metrics);
            final boolean overflow = count > 2 || widest > limit;
            if (rows == 1 && !overflow) return false;
            var policy = frame.state.policy;
            String value = policy.reflow(cue.patch_getOriginalCaptionVisible().toString(), overflow);
            if (value == null || !CaptionTracks.isCurrentPresentation(frame.state, frame.origin)) return false;
            Cache cache = frame.state.caches.get(view);
            if (cache == null || limit != cache.readingWidth || cache.policy != policy
                    || !cache.matchesMetrics(layout.getPaint(), metrics)) {
                cache = new Cache(width, layout.getPaint(), metrics, frame.state, limit);
                frame.state.caches.put(view, cache);
            }
            if (cache.text == null || !value.contentEquals(cache.text)) {
                if (!cache.fits(value)) return false;
                mark(cache, value, limit, policy.phrasing);
            }
            cache.nativeFull = new ArrayList<>(full);
            cache.nativeVisible = new ArrayList<>(visible);
            return mount(cache, full, visible);
        } catch (Exception ex) {
            Logger.printException(() -> "native reflow failure", ex);
            return false;
        }
    }

    /**
     * Called before native onMeasure returns. A rejected block is measured again with
     * the unchanged native cue, bypassing prepare and the planner on the retry.
     */
    public static boolean restoreAfterLayoutMismatch(View view) {
        try {
            return restoreNativeLines(view);
        } catch (Exception ex) {
            Logger.printException(() -> "restoreAfterLayoutMismatch failure", ex);
            return false;
        }
    }

    private static boolean restoreNativeLines(View view) {
        if (NativeCaptionDirection.restoreMultiRowAfterMismatch(view)) return true;
        if (!ENABLED || !(view instanceof Window window)
                || !(window.patch_getCaptionCue() instanceof Cue cue)) return false;
        Frame frame = cue.patch_getBlockFrame();
        if (frame == null || frame.nativeStyle) return false;
        Cache cache = frame.state.caches.get(view);
        if (cache == null || cache.lastWidth == null || cache.lastWidth.rejection == null
                || cache.nativeFull == null || cache.nativeVisible == null) return false;
        List<CharSequence> full = window.patch_getFullCaptionLines();
        List<CharSequence> visible = window.patch_getVisibleCaptionLines();
        if (!marked(full) && !marked(visible)) return false;
        full.clear();
        full.addAll(cache.nativeFull);
        visible.clear();
        visible.addAll(cache.nativeVisible);
        if (CaptionWidthTrace.enabled()) {
            CaptionWidthTrace.log("fallback", "window=" + CaptionWidthTrace.id(view)
                    + " state=" + CaptionWidthTrace.id(frame.state) + " reason=finalLayoutMismatch"
                    + " detail=" + cache.lastWidth.rejection);
        }
        return true;
    }

    @SuppressWarnings("DataFlowIssue")
    private static void renderTranslation(View view, Frame frame, Cache cache, int contentWidth,
                                          List<CharSequence> full, List<CharSequence> visible,
                                          CaptionSession session, long position, @Nullable CharSequence nativeText) {
        var tracks = frame.state.mergedTracks;
        if (tracks != null && !CaptionTracks.isCurrentMerge(frame.state, frame.origin)) return;
        final long time = frame.providerTime(position);
        var cue = session.snapshot(time, VideoState.getCurrent() == VideoState.PAUSED, position, nativeText);
        var lanes = frame.lanes(time, cue);
        if (lanes == null) {
            if (frame.state.nativePair != null || !session.primaryLanguage.equals(session.sourceLanguage)
                    || time > frame.time && session.sourceAt(frame.time) != null)
                replace(full, visible, "", null);
            return;
        }
        // Either native lane sample may cross a seek, track replacement or account retirement.
        if (tracks != null && !CaptionTracks.isCurrentMerge(frame.state, frame.origin)
                || CaptionTracks.currentTranslation(frame.state, frame.origin) != session) return;
        ProviderBox box = null;
        if (tracks != null || session.secondaryLanguage != null) {
            DualCaptionOverlay.show(view, lanes, cache.paint, cache.width, contentWidth, session, cue,
                    tracks == null && frame.state.nativePair == null && cue != null && !cue.sourceFallback);
        } else if (frame.state.nativePair == null && cue != null && cue.complete && !cue.sourceFallback
                && session.translatesPrimary() && cue.primary.indexOf('\n') < 0) {
            box = providerBox(view, contentWidth, cache.width, session.primaryLanguage);
        }
        replace(full, visible, lanes.primary(), box);
    }

    /** A translated paragraph carries picture bounds, never a temporal plan or a source fallback. */
    private record ProviderBox(int width, int height, String language) {}

    @Nullable
    private static ProviderBox providerBox(View window, int contentWidth, int rowWidth, String language) {
        if (!CaptionVideoGeometry.isRegularCaptionViewport() || !CaptionViewportPatch.automaticWidthProfile()
                || !(window.getParent() instanceof ViewGroup parent)
                || !CaptionPosition.hasDefaultHorizontalPlacement(window)) return null;

        // During rotation the picture can lag the native measure by a frame. Keep the
        // typography limit on the current row until the viewport supplies fresh bounds.
        var safe = CaptionPosition.nativeVerticalBounds(parent, parent.getMeasuredHeight());
        var picture = CaptionViewportPatch.contentBounds(parent);
        int width = rowWidth;
        if (picture != null) {
            final int padding = window.getPaddingLeft() + window.getPaddingRight() + contentWidth - rowWidth;
            width = Math.min(rowWidth, picture.pixelWidth() - padding);
            safe = safe.intersect(picture);
        }
        final int height = safe.height() - window.getPaddingTop() - window.getPaddingBottom();
        return width > 0 && height > 0 ? new ProviderBox(width, height, language) : null;
    }

    private static void replace(List<CharSequence> full, List<CharSequence> visible, String text,
                                @Nullable ProviderBox box) {
        SpannableStringBuilder marked = new SpannableStringBuilder(text);
        if (!text.isEmpty()) {
            marked.setSpan(FIXED_PARAGRAPH, 0, marked.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (box != null) marked.setSpan(box, 0, marked.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        full.clear();
        full.add(marked);
        visible.clear();
        visible.add(marked);
    }

    /** A plain stable cue acquires generated placement only after the actual row accepted its text. */
    static boolean showsLocalPage(View view) {
        return view instanceof Window w && marked(w.patch_getVisibleCaptionLines());
    }

    /**
     * The legacy row includes both paddings in its measured width but draws at x = 0.
     * Center the actual paragraph, even when the extra padding exceeds the picture.
     */
    static int unpaddedBlockWidth(@Nullable View view) {
        if (!ENABLED || !(view instanceof Row row) || row.patch_usesCaptionRowPadding()) return 0;
        StaticLayout layout = row.patch_getCaptionLayout();
        if (layout == null || !(layout.getText() instanceof Spanned spans)
                || spans.nextSpanTransition(-1, spans.length(), BlockWidth.class) != 0
                || !CaptionViewportPatch.automaticWidthProfile()) return 0;
        return layout.getWidth();
    }

    private static boolean marked(List<CharSequence> lines) {
        for (CharSequence text : lines)
            if (text instanceof Spanned spans && spans.getSpanStart(FIXED_PARAGRAPH) >= 0)
                return true;
        return false;
    }

    @Nullable
    private static BlockWidth blockWidth(Spanned text) {
        BlockWidth[] widths = text.getSpans(0, text.length(), BlockWidth.class);
        return widths.length == 1 ? widths[0] : null;
    }

    /**
     * Injection point. Keep enough room for the planned line breaks when YouTube
     * measures a row and then rebuilds its layout at the measured width.
     */
    public static float measuredLineWidth(StaticLayout layout, int line) {
        final float nativeWidth = layout.getLineMax(line);
        if (!ENABLED || line != 0) return nativeWidth;
        try {
            if (layout.getText() instanceof Spanned text && text.getSpanStart(FIXED_PARAGRAPH) >= 0
                    // A tighter intrinsic box can undo an accepted phrase break on the next measure.
                    && (blockWidth(text) != null || Build.VERSION.SDK_INT >= 35
                    && text.nextSpanTransition(-1, text.length(), LineBreakConfigSpan.class) < text.length())) {
                return Math.max(layout.getWidth(), nativeWidth);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "measuredLineWidth failure", ex);
        }
        return nativeWidth;
    }

    /** Preserve the native constructor for every unmarked caption, including prepared tracks. */
    @SuppressWarnings("deprecation")
    public static StaticLayout createLayout(
            CharSequence text,
            TextPaint paint,
            int width,
            Layout.Alignment alignment,
            float spacingMult,
            float spacingAdd,
            boolean includePad) {
        try {
            return buildCaptionLayout(text, paint, width, alignment, spacingMult, spacingAdd, includePad);
        } catch (Exception ex) {
            Logger.printException(() -> "createLayout failure", ex);
            return new StaticLayout(text, paint, width, alignment, spacingMult, spacingAdd, includePad);
        }
    }

    @SuppressWarnings("deprecation")
    private static StaticLayout buildCaptionLayout(
            CharSequence text,
            TextPaint paint,
            int width,
            Layout.Alignment alignment,
            float spacingMult,
            float spacingAdd,
            boolean includePad) {
        if (ENABLED
                && text instanceof Spanned spans && spans.getSpanStart(FIXED_PARAGRAPH) >= 0) {
            BlockWidth block = blockWidth(spans);
            if (block == null) {
                ProviderBox[] boxes = spans.getSpans(0, text.length(), ProviderBox.class);
                if (boxes.length == 1) {
                    ProviderBox box = boxes[0];
                    StaticLayout natural = CaptionTextLayout.blockLayout(text, paint, Math.min(width, box.width))
                            .setLineSpacing(spacingAdd, spacingMult).setIncludePad(includePad).build();
                    if (natural.getHeight() <= box.height || width <= box.width)
                        return CaptionTextLayout.providerLayout(natural, box.width, box.height,
                                box.language, includePad, metricScratch.get());
                }
            }
            StaticLayout result = CaptionTextLayout.blockLayout(text, paint, block == null ? width : Math.min(width, block.pixels))
                    .setLineSpacing(spacingAdd, spacingMult)
                    .setIncludePad(includePad)
                    .build();
            if (block != null && block.rejection == null) {
                TextPaint effective = metricScratch.get();
                final boolean resolved = CaptionTextLayout.resolveBlockMetrics(text, paint, effective);
                // Native AT_MOST measurement shrinks short text to its intrinsic width.
                // The reading width is a ceiling. Validate the final shape in the actual box.
                if (!resolved || !CaptionTextLayout.sameMetrics(block.metrics, effective))
                    block.rejection = "metrics";
                else if (result.getLineCount() > 2) block.rejection = "lines";
                else {
                    for (int line = 0; line < result.getLineCount(); line++) {
                        if (result.getLineMax(line) <= result.getWidth()) continue;
                        block.rejection = "overflow";
                        break;
                    }
                }
                if (CaptionWidthTrace.enabled() && block.rejection != null) {
                    CaptionWidthTrace.log("layoutMismatch", "planned=" + block.pixels + " input=" + width
                            + " expected=" + CaptionWidthTrace.metrics(block.metrics)
                            + " actual=" + CaptionWidthTrace.metrics(effective) + " detail=" + block.rejection
                            + " " + CaptionWidthTrace.lines(result));
                }
            }
            return block != null && block.rejection == null
                    ? CaptionTextLayout.phraseLines(result, block.phrasing, includePad) : result;
        }
        text = NativeCaptionDirection.fitLayout(text, paint, width);
        text = NativeCaptionRuby.fitWidth(text, paint, width);
        StaticLayout authored = NativeCaptionFormatting.layout(text, paint, width, alignment,
                spacingMult, spacingAdd, includePad);
        return authored != null ? authored : new StaticLayout(text, paint, width, alignment,
                spacingMult, spacingAdd, includePad);
    }
}
