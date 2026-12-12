/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/4149
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.annotation.SuppressLint;
import android.graphics.text.LineBreaker;
import android.os.Build;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.style.MetricAffectingSpan;
import android.view.View;

import androidx.annotation.Nullable;

import org.w3c.dom.Document;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;
import java.util.concurrent.CancellationException;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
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

    private static TextPaint scratchMetrics() {
        return Objects.requireNonNull(metricScratch.get());
    }

    private static final class BlockWidth {
        final int pixels;
        final TextPaint metrics;
        @Nullable String rejection;

        BlockWidth(int pixels, TextPaint metrics) {
            this.pixels = pixels;
            this.metrics = metrics;
        }
    }

    /** A stable block is plain text with at most one full-range Morphe text style. */
    static boolean resolveBlockMetrics(CharSequence text, TextPaint base, TextPaint out) {
        out.set(base);
        if (text instanceof Spanned spans
                && spans.nextSpanTransition(-1, text.length(), MetricAffectingSpan.class) < text.length()) {
            MetricAffectingSpan[] styles = spans.getSpans(0, text.length(), MetricAffectingSpan.class);
            if (styles.length != 1 || !(styles[0] instanceof CaptionAppearanceStyle.TextStyle)
                    || spans.getSpanStart(styles[0]) != 0 || spans.getSpanEnd(styles[0]) != text.length()) {
                return false;
            }
            styles[0].updateMeasureState(out);
        }
        return true;
    }

    static int preferredReadingWidth(int cap, TextPaint paint) {
        // Measure a representative word with the effective typography, including stretch and spacing.
        return CaptionViewportPolicy.preferredReadingWidth(cap, paint.measureText("caption") / 7f);
    }

    @SuppressLint("NewApi")
    static boolean sameMetrics(TextPaint first, TextPaint second) {
        return first.baselineShift == second.baselineShift && first.density == second.density
                && first.equalsForTextMeasurement(second);
    }

    /**
     * Block rendering is supported on Android 10 and later. Both settings require a restart.
     */
    private static final boolean ENABLED = isPatchIncluded()
            && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
            && (Settings.STABLE_CAPTION_BLOCKS.get()
            || CaptionLanguage.hasSecondaryPreference(Settings.SECONDARY_CAPTION_LANGUAGE.get()));

    /**
     * Number of block plans kept, for the inner, outer portrait and outer landscape displays.
     * Plans are kept across recreating the native views.
     */
    private static final int MAX_READY_PLANS = 3;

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
        final long time, key;
        final boolean nativeStyle;
        private final int language;

        Frame(State state, long time, long key) {
            this(state, time, key, -1, false);
        }

        Frame(State state, long time, long key, int language, boolean nativeStyle) {
            this.state = state;
            this.time = time;
            this.key = key;
            this.language = language;
            this.nativeStyle = nativeStyle;
        }

        /** Capture stays active in native mode so the bilingual toggle can reuse this timeline. */
        public boolean usesBlockLayout() {
            if (nativeStyle) return false;
            CaptionSession session = state.translation;
            return session != null && session.isActive()
                    || state.policy != null && state.automatic && Settings.STABLE_CAPTION_BLOCKS.get();
        }

        /** Recenter generated blocks without replacing settings on publisher cues. */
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
            return other instanceof Frame f && f.state == state && f.key == key
                    && f.language == language && f.nativeStyle == nativeStyle;
        }

        @Override
        public int hashCode() {
            int hash = 31 * System.identityHashCode(state) + Long.hashCode(key);
            hash = 31 * hash + language;
            return 31 * hash + Boolean.hashCode(nativeStyle);
        }
    }

    public static final class State {
        @Nullable
        volatile CaptionTracks.NativeRequest nativeRequest;
        final boolean automatic;
        @Nullable NativeCaptionPair nativePair;
        @Nullable Timeline unmergedPrimary;
        @Nullable UploadedCaptionPair mergedTracks;
        boolean nativeSource;
        @Nullable
        volatile StableCaptionBlockPolicy policy;
        @Nullable
        volatile CaptionSession translation;
        @Nullable
        CaptionTracks.Captured captured;
        private final Map<View, Cache> caches = new WeakHashMap<>();
        private final List<Cache> ready = new ArrayList<>();

        State(boolean automatic) {
            this.automatic = automatic;
        }
    }

    private static final class Cache {
        final int width;
        final boolean automaticWidth;
        final TextPaint paint;
        @Nullable final TextPaint blockMetrics;
        final StableCaptionBlockPolicy policy;
        volatile List<StableCaptionBlockPolicy.Block> blocks;
        volatile boolean cancelled;
        boolean planRequested;
        StableCaptionBlockPolicy.Block last;
        CharSequence text;
        @Nullable BlockWidth lastWidth;
        List<CharSequence> nativeFull, nativeVisible;

        Cache(int width, TextPaint paint, @Nullable TextPaint metrics, State state, boolean automaticWidth) {
            this.policy = state.policy;
            this.width = width;
            this.automaticWidth = automaticWidth;
            this.paint = new TextPaint();
            this.paint.set(paint);
            blockMetrics = metrics == null ? null : new TextPaint();
            if (blockMetrics != null) blockMetrics.set(metrics);
        }

        boolean matches(StaticLayout probe, @Nullable TextPaint effectiveMetrics) {
            return width == probe.getWidth() && matchesMetrics(probe.getPaint(), effectiveMetrics);
        }

        boolean matches(Cache other) {
            return width == other.width && automaticWidth == other.automaticWidth
                    && matchesMetrics(other.paint, other.blockMetrics);
        }

        private boolean matchesMetrics(TextPaint base, @Nullable TextPaint effective) {
            if (blockMetrics == null || effective == null) {
                return blockMetrics == effective && sameMetrics(paint, base);
            }
            return sameMetrics(blockMetrics, effective);
        }

        StableCaptionBlockPolicy.Lines measure(String text, int limit, boolean source) {
            return measure(text, limit, source, false);
        }

        @SuppressWarnings("deprecation")
        private StableCaptionBlockPolicy.Lines measure(String text, int limit, boolean source,
                                                       boolean measureOverflow) {
            if (cancelled) throw new CancellationException();
            TextPaint metrics = blockMetrics == null ? paint : blockMetrics;
            StaticLayout layout = source
                    ? new StaticLayout(text, metrics, limit, Layout.Alignment.ALIGN_CENTER, 1, 0, true)
                    : blockLayout(text, metrics, limit).setIncludePad(true).build();
            int count = layout.getLineCount();
            if (!source && !measureOverflow && count > 2) return new StableCaptionBlockPolicy.Lines(count, 0);
            return layoutLines(layout);
        }
    }

    /**
     * Called before a caption track is parsed.
     */
    static void setAutomaticTrack(boolean automatic) {
        if (!ENABLED) return;
        parsing.remove();
        if (CaptionTracks.observing() || automatic && Settings.STABLE_CAPTION_BLOCKS.get()) {
            parsing.set(new State(automatic));
        }
    }

    static boolean isCapturing() {
        return parsing.get() != null;
    }

    static void capture(@Nullable Document document) {
        try {
            State state = parsing.get();
            if (state != null && state.automatic && Settings.STABLE_CAPTION_BLOCKS.get()) {
                state.policy = StableCaptionBlockPolicy.parseForStableBlocks(
                        document, CaptionWidthTrace.enabled());
            }
            StableCaptionBlockPolicy policy = state == null ? null : state.policy;
            if (CaptionWidthTrace.enabled()) {
                CaptionWidthTrace.log("capture", "request=" + CaptionWidthTrace.parserRequest()
                        + " state=" + CaptionWidthTrace.id(state)
                        + " automatic=" + (state != null && state.automatic)
                        + " stableSetting=" + Settings.STABLE_CAPTION_BLOCKS.get()
                        + " xml=" + (document == null ? "unavailable" : document.getDocumentElement().getTagName())
                        + " " + (policy == null ? "noPolicy" : policy.traceSource()));
            }
            CaptionTracks.observe(document, state);
        } catch (Exception ex) {
            // A caption file that cannot be captured uses the native captions.
            Logger.printException(() -> "capture failure", ex);
        }
    }

    static void refreshTranslation(State state, CaptionSession session) {
        if (state.translation != session || !session.isActive()) return;
        requestLayout(state);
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
        State state = ENABLED ? parsing.get() : null;
        if (ENABLED) parsing.remove();
        boolean transfer = state != null && (state.policy != null || state.captured != null);
        if (CaptionWidthTrace.enabled()) CaptionWidthTrace.timeline(timeline, state, transfer);
        return transfer ? state : null;
    }

    /** Native player stages recreate cues, but retain their styled full-text sequence. */
    public static CharSequence carryFrame(@Nullable CharSequence text, @Nullable Frame frame) {
        if (Utils.isEmpty(text) || frame == null) return text;
        SpannableStringBuilder copy = new SpannableStringBuilder(text);
        for (Frame previous : copy.getSpans(0, copy.length(), Frame.class))
            copy.removeSpan(previous);
        copy.setSpan(frame, 0, copy.length(), Spanned.SPAN_INCLUSIVE_INCLUSIVE);
        return copy;
    }

    @Nullable
    public static Frame frameOf(@Nullable CharSequence text) {
        if (!(text instanceof Spanned spanned) || Utils.isEmpty(text)) return null;
        Frame[] frames = spanned.getSpans(0, text.length(), Frame.class);
        return frames.length == 1 ? frames[0] : null;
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
            if (state != null && state.unmergedPrimary != null && CaptionTracks.isStaleMerge(state)) {
                traceFrame(timeline, state, "stale-merge");
                return state.unmergedPrimary.patch_getOriginalCaptions(time);
            }
            if (state != null && state.nativePair != null) {
                if (state.translation != null && !state.translation.isActive()) CaptionTracks.restoreTranslation(state);
                traceFrame(timeline, state, "native-pair");
                return state.nativePair.at(time, state);
            }
            original = timeline.patch_getOriginalCaptions(time);
            sampled = true;
            if (state == null || original == null || !CaptionTracks.isCurrentPresentation(state)) {
                traceFrame(timeline, state, state == null ? "no-state" : original == null ? "no-native-sample" : "stale-owner");
                return original;
            }
            if (state.translation != null && !state.translation.isActive()) CaptionTracks.restoreTranslation(state);
            CaptionSession session = CaptionTracks.currentTranslation(state);
            boolean nativeSource = state.nativeSource && session != null;
            boolean uploaded = session != null && state.mergedTracks != null;
            var captured = state.captured;
            StableCaptionBlockPolicy policy = session != null && captured != null ? captured.policy : state.policy;
            if (policy == null || original.size() > 1 && !uploaded && !nativeSource) {
                traceFrame(timeline, state, policy == null ? "no-policy" : "multiple-native-cues");
                return original;
            }
            Frame frame = new Frame(state, time, Long.MIN_VALUE);
            boolean blocks = frame.usesBlockLayout();
            // Native sampling can run ahead on a worker. Only the UI sample drives provider demand.
            if (session != null && time >= 0 && Utils.isCurrentlyOnMainThread()) session.demand(time);
            if (uploaded || nativeSource) {
                if (nativeSource && policy.templateTime(time) < 0) return original;
                // The merged timeline has the cues of all languages, and the overlay shows the text.
                // Keep one visible cue as the window of the overlay.
                for (Object candidate : original) {
                    if (!(candidate instanceof Cue cue)) continue;
                    CharSequence text = cue.patch_getOriginalCaptionVisible();
                    if (Utils.isNotEmpty(text)) {
                        Object copy = cue.patch_copyBlockFrame(new Frame(state, time, time));
                        traceFrame(timeline, state, copy == null ? "copy-failed" : "overlay-frame");
                        return copy == null ? original : Collections.singletonList(copy);
                    }
                }
                traceFrame(timeline, state, "no-visible-overlay-cue");
                return Collections.emptyList();
            }
            long template = blocks ? policy.templateTime(time) : time;
            if (template < 0) {
                traceFrame(timeline, state, "no-template");
                return original;
            }

            List<?> source = original;
            if (blocks && (source.isEmpty() || (source.size() == 1 && source.get(0) instanceof Cue c
                            && Utils.isEmpty(c.patch_getOriginalCaptionVisible())))) {
                source = timeline.patch_getOriginalCaptions(template);
            }
            if (source == null || source.size() != 1 || !(source.get(0) instanceof Cue cue)) {
                traceFrame(timeline, state, "no-single-template-cue");
                return original;
            }
            Object copy =
                    cue.patch_copyBlockFrame(
                            blocks ? new Frame(state, time, template) : frame);
            traceFrame(timeline, state, copy == null ? "copy-failed" : blocks ? "stable-frame" : "plain-frame");
            return copy == null ? original : Collections.singletonList(copy);
        } catch (Exception ex) {
            Logger.printException(() -> "present failure", ex);
            if (state != null && state.unmergedPrimary != null) {
                return state.unmergedPrimary.patch_getOriginalCaptions(time);
            }
            return sampled ? original : timeline.patch_getOriginalCaptions(time);
        }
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
     * Called before native window measurement, once the font, typeface, and style have been configured.
     */
    public static void prepare(View view, int widthSpec) {
        NativeCaptionDirection.prepareMultiRow(view);
        if (!ENABLED) return;
        try {
            DualCaptionOverlay.begin(view);
            if (!(view instanceof Window window)
                    || !(window.patch_getCaptionCue() instanceof Cue cue)) return;
            Frame frame = cue.patch_getBlockFrame();
            if (frame == null || frame.nativeStyle) {
                if (CaptionWidthTrace.enabled()) {
                    CaptionWidthTrace.log("fallback", "window=" + CaptionWidthTrace.id(view)
                            + " reason=" + (frame == null ? "noFrame" : "nativeStyle"));
                }
                return;
            }
            Cache cache = frame.state.caches.get(view);
            List<CharSequence> full = window.patch_getFullCaptionLines(),
                    visible = window.patch_getVisibleCaptionLines();
            List<CharSequence> nativeFull, nativeVisible;
            if (marked(full) || marked(visible)) {
                if (cache == null || cache.nativeFull == null) return;
                nativeFull = cache.nativeFull;
                nativeVisible = cache.nativeVisible;
                full.clear();
                full.addAll(nativeFull);
                visible.clear();
                visible.addAll(nativeVisible);
            } else {
                nativeFull = new ArrayList<>(full);
                nativeVisible = new ArrayList<>(visible);
            }
            if (!CaptionTracks.isCurrentPresentation(frame.state)) return;
            CaptionSession session = CaptionTracks.currentTranslation(frame.state);
            if (session != null && frame.time >= 0) session.demand(frame.time);
            if (session == null && frame.state.policy == null) return;
            Object nativeRow = window.patch_getCaptionMeasureRow();
            if (!(nativeRow instanceof Row row) || !(nativeRow instanceof View measure)) return;
            int width =
                    View.MeasureSpec.getSize(widthSpec)
                            - view.getPaddingLeft()
                            - view.getPaddingRight();
            if (width <= 0) return;
            // EXACTLY discovers native legacy/new padding semantics without guessing row fields.
            row.patch_setCaptionText("M");
            measure.measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            StaticLayout probe = row.patch_getCaptionLayout();
            if (probe == null || probe.getWidth() <= 0) return;
            TextPaint effectiveMetrics = null;
            if (session == null) {
                effectiveMetrics = scratchMetrics();
                if (!resolveBlockMetrics(probe.getText(), probe.getPaint(), effectiveMetrics)) {
                    if (CaptionWidthTrace.enabled()) {
                        CaptionWidthTrace.log("fallback", "window=" + CaptionWidthTrace.id(view)
                                + " reason=unsupportedMetrics");
                    }
                    return;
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
            boolean automaticWidth = CaptionViewportPatch.usesAutomaticWidth(view);
            if (cache == null || cache.automaticWidth != automaticWidth
                    || cache.policy != frame.state.policy
                    || !cache.matches(probe, effectiveMetrics)) {
                if (cache != null) cache.cancelled = true;
                cache = new Cache(probe.getWidth(), probe.getPaint(), effectiveMetrics, frame.state, automaticWidth);
                frame.state.caches.put(view, cache);
            }
            cache.nativeFull = nativeFull;
            cache.nativeVisible = nativeVisible;
            if (!frame.usesBlockLayout()) return;
            if (session != null) {
                renderTranslation(view, frame, cache, width, full, visible, session);
                return;
            }
            if (!cache.planRequested) {
                cache.planRequested = true;
                planBlocks(view, frame.state, cache);
            }
            StableCaptionBlockPolicy.Block block =
                    cache.blocks == null
                            ? null
                            : StableCaptionBlockPolicy.at(cache.blocks, frame.time);
            if (block == null || !block.fits) {
                if (CaptionWidthTrace.enabled()) {
                    CaptionWidthTrace.log("fallback", "window=" + CaptionWidthTrace.id(view)
                            + " state=" + CaptionWidthTrace.id(frame.state)
                            + " reason=" + (cache.blocks == null ? "planPending" : block == null ? "noBlock" : "doesNotFit"));
                    if (block != null && block.rejection != null) traceFitRejection(view, frame.time, cache, block);
                }
                return;
            }
            if (cache.blockMetrics == null) return;
            if (cache.last != block) {
                SpannableStringBuilder text = new SpannableStringBuilder(block.text);
                // YouTube reuses the Editable buffer through clear()/append(). Remove the marker
                // with its text so it cannot affect the next block or the width probe.
                text.setSpan(FIXED_PARAGRAPH, 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                cache.lastWidth = new BlockWidth(block.layoutWidth, cache.blockMetrics);
                text.setSpan(cache.lastWidth, 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                cache.text = text;
                cache.last = block;
                if (CaptionWidthTrace.enabled()) {
                    traceSelected(view, cache, block);
                }
            }
            if (cache.lastWidth != null && cache.lastWidth.rejection != null) return;
            full.clear();
            full.add(cache.text);
            visible.clear();
            visible.add(cache.text);
        } catch (Exception ex) {
            Logger.printException(() -> "prepare failure", ex);
        }
    }

    /**
     * Called before native onMeasure returns. A rejected block is measured again with
     * the unchanged native cue, bypassing prepare and the planner on the retry.
     */
    public static boolean restoreAfterLayoutMismatch(View view) {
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

    private static void traceFitRejection(View view, long time, Cache cache, StableCaptionBlockPolicy.Block block) {
        String context = "window=" + CaptionWidthTrace.id(view) + " policy=" + CaptionWidthTrace.id(cache.policy)
                + " plan=" + CaptionWidthTrace.id(cache.blocks);
        if (!CaptionWidthTrace.reserve("fitRejectedSample", context + " start=" + block.start)) return;
        Utils.runOnBackgroundThread(() -> {
            try {
                String details = cache.policy.describeFitRejection(block, cache.width,
                        (text, width, source) -> cache.measure(text, width, source, true));
                CaptionWidthTrace.log("fitRejected", context + " playbackMs=" + time + " " + details);
            } catch (CancellationException ex) {
                CaptionWidthTrace.log("fitRejected", context + " playbackMs=" + time + " reason=cacheCancelled");
            }
        });
    }

    private static void traceSelected(View view, Cache cache, StableCaptionBlockPolicy.Block block) {
        try {
            int width = block.layoutWidth > 0 ? block.layoutWidth : cache.width;
            StableCaptionBlockPolicy.Lines lines = cache.measure(block.text, width, false);
            CaptionWidthTrace.log("plan", "window=" + CaptionWidthTrace.id(view)
                    + " blockMs=" + block.start + ':' + block.end
                    + " cap=" + cache.width + " sourceTarget=" + block.sourceTarget
                    + (cache.automaticWidth ? " expanded="
                            + CaptionViewportPolicy.expandedReadingWidth(block.sourceTarget, cache.width) : "")
                    + " selected=" + block.layoutWidth + " lines=" + lines.count() + " widest=" + lines.widest());
        } catch (RuntimeException ex) {
            Logger.printDebug(() -> "CW plan error=" + ex.getClass().getSimpleName());
        }
    }

    /**
     * Uses a matching plan if one exists, otherwise measures the plan in the background.
     */
    private static void planBlocks(View view, State state, Cache cache) {
        for (Cache previous : state.ready) {
            if (previous.policy == cache.policy && previous.matches(cache)) {
                state.ready.remove(previous);
                state.ready.add(0, previous);
                cache.blocks = previous.blocks;
                return;
            }
        }

        WeakReference<View> redraw = new WeakReference<>(view);
        StableCaptionBlockPolicy policy = cache.policy;
        Utils.runOnBackgroundThread(() -> {
            try {
                int preferred = cache.automaticWidth
                        ? preferredReadingWidth(cache.width, cache.blockMetrics == null ? cache.paint : cache.blockMetrics)
                        : cache.width;
                cache.blocks = policy.planDisplay(cache.width, preferred, cache.automaticWidth, cache::measure);
            } catch (CancellationException ex) {
                Logger.printDebug(() -> "Plan cancelled");
                cache.blocks = List.of();
            } catch (Exception ex) {
                Logger.printException(() -> "plan failure", ex);
                cache.blocks = List.of();
            }

            Utils.runOnMainThread(() -> {
                if (cache.cancelled || state.policy != policy) return;

                if (!cache.blocks.isEmpty()) {
                    state.ready.removeIf(cache::matches);
                    state.ready.add(0, cache);
                    if (state.ready.size() > MAX_READY_PLANS) state.ready.remove(MAX_READY_PLANS);
                }
                View target = redraw.get();
                if (target != null) target.requestLayout();
            });
        });
    }

    private static void renderTranslation(View view, Frame frame, Cache cache, int contentWidth,
                                          List<CharSequence> full, List<CharSequence> visible, CaptionSession session) {
        long time = frame.time;
        if (frame.state.nativePair != null) {
            CaptionSession.Snapshot cue = session.snapshot(time, VideoState.getCurrent() == VideoState.PAUSED);
            if (cue == null) {
                replace(full, visible, "");
                return;
            }
            UploadedCaptionPair.Frame fallback = frame.state.nativePair.fallback(cue);
            DualCaptionOverlay.show(view, fallback.primary(), fallback.secondary(), cache.paint, cache.width,
                    contentWidth, session, fallback.firstKey(), fallback.secondKey(), cue.complete,
                    frame.state.nativePair.tracks.first() == null, frame.state.nativePair.tracks.second() == null);
            replace(full, visible, fallback.primary());
            return;
        }
        UploadedCaptionPair.Frame uploaded = CaptionTracks.uploadedFrame(frame.time, session);
        if (uploaded != null) {
            DualCaptionOverlay.show(view, uploaded.primary(), uploaded.secondary(), cache.paint, cache.width,
                    contentWidth, session, uploaded.firstKey(), uploaded.secondKey(), true);
            replace(full, visible, uploaded.primary());
            return;
        }
        CaptionSession.Snapshot cue = session.snapshot(time, VideoState.getCurrent() == VideoState.PAUSED);
        if (cue == null) {
            if (!session.primaryLanguage.equals(session.sourceLanguage)) replace(full, visible, "");
            return;
        }
        if (session.secondaryLanguage != null) {
            DualCaptionOverlay.show(view, cue.primary, cue.secondary, cache.paint, cache.width,
                    contentWidth, session, cue.start, cue.start, cue.complete);
        }
        replace(full, visible, cue.primary);
    }

    private static void replace(List<CharSequence> full, List<CharSequence> visible, String text) {
        SpannableStringBuilder marked = new SpannableStringBuilder(text);
        if (!text.isEmpty()) {
            marked.setSpan(FIXED_PARAGRAPH, 0, marked.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        full.clear();
        full.add(marked);
        visible.clear();
        visible.add(marked);
    }

    static StableCaptionBlockPolicy.Lines layoutLines(StaticLayout layout) {
        int count = layout.getLineCount();
        float widest = 0;
        for (int line = 0; line < count; line++) widest = Math.max(widest, layout.getLineMax(line));
        return new StableCaptionBlockPolicy.Lines(count, (int) Math.ceil(widest));
    }

    @SuppressLint("InlinedApi")
    static StaticLayout.Builder blockLayout(CharSequence text, TextPaint paint, int width) {
        return StaticLayout.Builder.obtain(text, 0, text.length(), paint, width)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setBreakStrategy(LineBreaker.BREAK_STRATEGY_BALANCED)
                .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE);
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
        if (ENABLED && line == 0 && layout.getText() instanceof Spanned text
                && text.getSpanStart(FIXED_PARAGRAPH) >= 0 && blockWidth(text) != null) {
            return Math.max(layout.getWidth(), layout.getLineMax(line));
        }
        return layout.getLineMax(line);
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
        if (ENABLED
                && text instanceof Spanned spans && spans.getSpanStart(FIXED_PARAGRAPH) >= 0) {
            BlockWidth block = blockWidth(spans);
            StaticLayout result = blockLayout(text, paint, block == null ? width : Math.min(width, block.pixels))
                    .setLineSpacing(spacingAdd, spacingMult)
                    .setIncludePad(includePad)
                    .build();
            if (block != null && block.rejection == null) {
                TextPaint effective = scratchMetrics();
                boolean resolved = resolveBlockMetrics(text, paint, effective);
                if (width < block.pixels) block.rejection = "width";
                else if (!resolved || !sameMetrics(block.metrics, effective))
                    block.rejection = "metrics";
                else if (result.getLineCount() > 2) block.rejection = "lines";
                else {
                    for (int line = 0; line < result.getLineCount(); line++) {
                        if (result.getLineMax(line) <= block.pixels) continue;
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
            return result;
        }
        text = NativeCaptionDirection.fitLayout(text, paint, width);
        text = NativeCaptionRuby.fitWidth(text, paint, width);
        StaticLayout authored = NativeCaptionFormatting.layout(text, paint, width, alignment,
                spacingMult, spacingAdd, includePad);
        return authored != null ? authored : new StaticLayout(text, paint, width, alignment,
                spacingMult, spacingAdd, includePad);
    }
}
