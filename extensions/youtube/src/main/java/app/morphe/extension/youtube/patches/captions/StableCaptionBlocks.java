/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4149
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

    /**
     * Planned width of a block. Marked as rejected if the native layout differs from the plan.
     */
    private static final class BlockWidth {
        final int pixels;
        final TextPaint paint;
        boolean rejected;

        BlockWidth(int pixels, TextPaint paint) {
            this.pixels = pixels;
            this.paint = paint;
        }
    }

    private static final ThreadLocal<TextPaint> metricScratch = ThreadLocal.withInitial(TextPaint::new);

    /**
     * Resolves the paint of a block, which is plain text with at most one full-range caption appearance style.
     *
     * @return False if the text has other metric spans.
     */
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
    private static boolean sameMetrics(TextPaint first, TextPaint second) {
        return first.baselineShift == second.baselineShift && first.density == second.density
                && first.equalsForTextMeasurement(second);
    }

    /**
     * Block rendering is supported on Android 10 and later. Both settings require a restart.
     */
    private static final boolean ENABLED = isPatchIncluded()
            && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
            && (Settings.STABLE_CAPTION_BLOCKS.get()
            || AutoTranslateCaptionsPatch.translationLanguage(Settings.SECONDARY_CAPTION_LANGUAGE.get()) != null);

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
        int patch_getCaptionId();

        @SuppressWarnings("BooleanMethodIsAlwaysInverted")
        boolean patch_isCaptionVisible();

        // Methods are added during patching.
        boolean patch_hasDefaultCaptionHorizontalPlacement();

        boolean patch_hasDefaultCaptionPlacement();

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
        final StableCaptionBlockPolicy policy;
        volatile List<StableCaptionBlockPolicy.Block> blocks;
        volatile boolean cancelled;
        boolean planRequested;
        StableCaptionBlockPolicy.Block last;
        CharSequence text;
        @Nullable BlockWidth lastWidth;
        List<CharSequence> nativeFull, nativeVisible;

        Cache(int width, TextPaint paint, State state, boolean automaticWidth) {
            this.policy = state.policy;
            this.width = width;
            this.automaticWidth = automaticWidth;
            this.paint = new TextPaint();
            this.paint.set(paint);
        }

        boolean matches(int width, TextPaint metrics) {
            return this.width == width && sameMetrics(paint, metrics);
        }

        boolean matches(Cache other) {
            return width == other.width && automaticWidth == other.automaticWidth
                    && sameMetrics(paint, other.paint);
        }

        @SuppressWarnings("deprecation")
        StableCaptionBlockPolicy.Lines measure(String text, int limit, boolean source) {
            if (cancelled) throw new CancellationException();
            StaticLayout layout = source
                    ? new StaticLayout(text, paint, limit, Layout.Alignment.ALIGN_CENTER, 1, 0, true)
                    : blockLayout(text, paint, limit).setIncludePad(true).build();
            // More than two lines never fits, so the widths are not needed.
            if (!source && layout.getLineCount() > 2) return new StableCaptionBlockPolicy.Lines(layout.getLineCount(), 0);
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
                state.policy = StableCaptionBlockPolicy.parse(document);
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
    public static State takeState() {
        if (!ENABLED) return null;
        State state = parsing.get();
        parsing.remove();
        return state != null && (state.policy != null || state.captured != null) ? state : null;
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
            if (state != null && state.unmergedPrimary != null && !CaptionTracks.isCurrentMerge(state)) {
                return state.unmergedPrimary.patch_getOriginalCaptions(time);
            }
            if (state != null && state.nativePair != null) {
                if (!CaptionTracks.isCurrentPresentation(state)) return Collections.emptyList();
                if (state.translation != null && !state.translation.isActive()) CaptionTracks.restoreTranslation(state);
                return state.nativePair.at(time, state);
            }
            original = timeline.patch_getOriginalCaptions(time);
            sampled = true;
            if (state == null || original == null || !CaptionTracks.isCurrentPresentation(state)) return original;
            if (state.translation != null && !state.translation.isActive()) CaptionTracks.restoreTranslation(state);
            CaptionSession session = CaptionTracks.currentTranslation(state);
            boolean nativeSource = state.nativeSource && session != null;
            boolean uploaded = session != null && state.mergedTracks != null;
            var captured = state.captured;
            StableCaptionBlockPolicy policy = session != null && captured != null ? captured.policy : state.policy;
            if (policy == null || original.size() > 1 && !uploaded && !nativeSource) return original;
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
                        return copy == null ? original : Collections.singletonList(copy);
                    }
                }
                return Collections.emptyList();
            }
            long template = blocks ? policy.templateTime(time) : time;
            if (template < 0) return original;

            List<?> source = original;
            if (blocks && (source.isEmpty() || (source.size() == 1 && source.get(0) instanceof Cue c
                            && Utils.isEmpty(c.patch_getOriginalCaptionVisible())))) {
                source = timeline.patch_getOriginalCaptions(template);
            }
            if (source == null || source.size() != 1 || !(source.get(0) instanceof Cue cue)) return original;
            Object copy =
                    cue.patch_copyBlockFrame(
                            blocks ? new Frame(state, time, template) : frame);
            return copy == null ? original : Collections.singletonList(copy);
        } catch (Exception ex) {
            Logger.printException(() -> "present failure", ex);
            if (state != null && state.unmergedPrimary != null) {
                return state.unmergedPrimary.patch_getOriginalCaptions(time);
            }
            return sampled ? original : timeline.patch_getOriginalCaptions(time);
        }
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
            return copy == null || copy == cue ? original : Collections.singletonList(copy);
        } catch (Exception ex) {
            Logger.printException(() -> "centerBlocks failure", ex);
            return original;
        }
    }

    /**
     * Called before native window measurement, after its font/typeface/style have been configured.
     */
    public static void prepare(View view, int widthSpec) {
        if (!ENABLED) return;
        try {
            DualCaptionOverlay.begin(view);
            if (!(view instanceof Window window)
                    || !(window.patch_getCaptionCue() instanceof Cue cue)) return;
            Frame frame = cue.patch_getBlockFrame();
            if (frame == null || frame.nativeStyle) return;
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
            TextPaint metrics = probe.getPaint();
            if (session == null) {
                metrics = metricScratch.get();
                if (!resolveBlockMetrics(probe.getText(), probe.getPaint(), metrics)) return;
            }
            boolean automaticWidth = CaptionViewportPatch.usesAutomaticWidth(view);
            if (cache == null || cache.automaticWidth != automaticWidth
                    || cache.policy != frame.state.policy
                    || !cache.matches(probe.getWidth(), metrics)) {
                if (cache != null) cache.cancelled = true;
                cache = new Cache(probe.getWidth(), metrics, frame.state, automaticWidth);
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
            if (block == null || !block.fits) return;
            if (cache.last != block) {
                SpannableStringBuilder text = new SpannableStringBuilder(block.text);
                // YouTube reuses its Editable through clear()/append(). Remove the marker
                // with its text so it cannot affect the next block or the width probe.
                text.setSpan(FIXED_PARAGRAPH, 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                cache.lastWidth = new BlockWidth(block.layoutWidth, cache.paint);
                text.setSpan(cache.lastWidth, 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                cache.text = text;
                cache.last = block;
            }
            if (cache.lastWidth != null && cache.lastWidth.rejected) return;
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
        if (!ENABLED || !(view instanceof Window window)
                || !(window.patch_getCaptionCue() instanceof Cue cue)) return false;
        Frame frame = cue.patch_getBlockFrame();
        if (frame == null || frame.nativeStyle) return false;
        Cache cache = frame.state.caches.get(view);
        if (cache == null || cache.lastWidth == null || !cache.lastWidth.rejected
                || cache.nativeFull == null || cache.nativeVisible == null) return false;
        List<CharSequence> full = window.patch_getFullCaptionLines();
        List<CharSequence> visible = window.patch_getVisibleCaptionLines();
        if (!marked(full) && !marked(visible)) return false;
        full.clear();
        full.addAll(cache.nativeFull);
        visible.clear();
        visible.addAll(cache.nativeVisible);
        return true;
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
                        ? preferredReadingWidth(cache.width, cache.paint)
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

    @SuppressWarnings("DataFlowIssue")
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
            if (block != null && !block.rejected) {
                TextPaint metrics = metricScratch.get();
                block.rejected = width < block.pixels || !resolveBlockMetrics(text, paint, metrics)
                        || !sameMetrics(block.paint, metrics) || result.getLineCount() > 2;
                for (int line = 0; !block.rejected && line < result.getLineCount(); line++) {
                    block.rejected = result.getLineMax(line) > block.pixels;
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
