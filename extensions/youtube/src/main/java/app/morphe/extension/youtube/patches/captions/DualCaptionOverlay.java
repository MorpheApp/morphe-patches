/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.annotation.SuppressLint;
import android.content.Context;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.CaptioningManager.CaptionStyle;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.Dim;

/**
 * Overlay of the caption window that shows both languages of bilingual captions.
 * The paragraphs keep their own clocks and text metrics but share a width budget and anchor.
 */
@SuppressWarnings("unused")
public final class DualCaptionOverlay extends ViewGroup {
    private static final Map<View, WeakReference<DualCaptionOverlay>> layers = new WeakHashMap<>();

    /** Space between the languages, as a fraction of the text size. */
    static final float LANGUAGE_MARGIN_TEXT_SIZE = .28f;

    private final CaptionTextRow primary, secondary;
    private final Map<View, Float> originalAlphas = new WeakHashMap<>();
    private boolean active, primaryBelow, hiddenForSpace;
    private int gap;
    @Nullable private CaptionTextRow held;
    private int requestedWidth, widthCap, contentWidthLimit;
    private WeakReference<CaptionSession> session = new WeakReference<>(null);
    @Nullable private UploadedCaptionPair.Frame lanes;

    DualCaptionOverlay(Context context) {
        super(context);
        setClickable(false);
        primary = new CaptionTextRow(context, true);
        secondary = new CaptionTextRow(context, false);
        addView(primary, new ViewGroup.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        addView(secondary, new ViewGroup.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    @Nullable
    private static DualCaptionOverlay get(View view) {
        WeakReference<DualCaptionOverlay> reference = layers.get(view);
        return reference == null ? null : reference.get();
    }

    static void begin(View view) {
        DualCaptionOverlay layer = get(view);
        if (layer == null) return;
        layer.active = false;
        layer.hiddenForSpace = false;
        layer.setVisibility(GONE);
        for (Map.Entry<View, Float> entry : layer.originalAlphas.entrySet())
            if (entry.getKey().getAlpha() == 0f) entry.getKey().setAlpha(entry.getValue());
        layer.originalAlphas.clear();
    }

    @SuppressLint("NewApi")
    static void show(View view, UploadedCaptionPair.Frame lanes, TextPaint paint, int textWidth, int contentWidth,
                     CaptionSession session, @Nullable CaptionSession.Snapshot cue, boolean providerPair) {
        String first = lanes.primary(), second = lanes.secondary();
        if (!(view instanceof ViewGroup group) || !(view instanceof StableCaptionBlocks.Window window)
                || first.isEmpty() && second.isEmpty()) return;
        final int width = CaptionViewportPolicy.overlayWidth(textWidth, contentWidth, CaptionTextRow.PADDING * 2);
        DualCaptionOverlay layer = get(view);
        if (layer == null) {
            layer = new DualCaptionOverlay(view.getContext());
            layers.put(view, new WeakReference<>(layer));
            group.getOverlay().add(layer);
        }
        final boolean newSession = layer.session.get() != session;
        var previous = layer.lanes;
        final boolean reset = newSession || previous == null || layer.widthCap != width;
        if (newSession) {
            layer.session = new WeakReference<>(session);
            if (CaptionWidthTrace.enabled() && CaptionPlaybackTrace.enabled()) {
                CaptionWidthTrace.log("diag-provider-rows", "session=" + CaptionWidthTrace.id(session)
                        + " primary=" + CaptionWidthTrace.id(layer.primary) + " target=" + CaptionWidthTrace.token(session.primaryLanguage)
                        + " companion=" + CaptionWidthTrace.id(layer.secondary) + " target=" + CaptionWidthTrace.token(session.secondaryLanguage));
            }
        }
        layer.widthCap = width;
        layer.contentWidthLimit = contentWidth;
        boolean wasVisible = layer.getVisibility() == VISIBLE;
        int previousRequestedWidth = layer.requestedWidth;
        layer.primary.setPhrasing(providerPair && !session.primaryLanguage.equals(session.sourceLanguage)
                ? CaptionPhrasing.forLanguage(session.primaryLanguage) : null);
        layer.secondary.setPhrasing(providerPair && session.secondaryLanguage != null
                ? CaptionPhrasing.forLanguage(session.secondaryLanguage) : null);
        CaptionAppearanceStyle primary = CaptionProfiles.bilingualPrimary();
        final boolean ordinary = CaptionPosition.hasDefaultPlacement(view);
        final boolean below = ordinary && CaptionProfiles.primaryBelow();
        final boolean changed = layer.bind(first, second, paint, primary,
                CaptionProfiles.bilingualSecondary(primary), CaptionBaseStyle.overlayStyle(),
                window.patch_getCaptionBackgroundColor(),
                reset || previous.firstKey() != lanes.firstKey(), reset || previous.secondKey() != lanes.secondKey());
        // A pending row sets the anchor for this sample, in either display order.
        if (!ordinary || !providerPair || layer.primaryBelow != below) layer.held = null;
        if (ordinary && providerPair && cue != null && cue.awaitingPeer && first.isEmpty() != second.isEmpty())
            layer.held = first.isEmpty() ? layer.secondary : layer.primary;
        final boolean automatic = CaptionViewportPatch.usesAutomaticWidth(view);
        var picture = automatic && providerPair && view.getParent() instanceof ViewGroup parent
                ? CaptionViewportPatch.contentBounds(parent) : null;
        layer.requestedWidth = layer.groupWidth(width, automatic, cue == null || cue.complete,
                picture == null ? 0 : picture.pixelWidth());
        layer.lanes = lanes;
        final boolean arrangementChanged = layer.arrange(below,
                ordinary ? CaptionProfiles.gap() : -1, paint.getTextSize());
        final boolean layoutChanged = changed || arrangementChanged || previousRequestedWidth != layer.requestedWidth;
        if (CaptionViewportPolicy.dualOverlayNeedsForceLayout(wasVisible, layoutChanged))
            layer.forceLayout();
        layer.active = true;
        if (!wasVisible) layer.setVisibility(VISIBLE);
    }

    /** Bind both profiles. The host supplies its actual line color. */
    boolean bind(String first, String second, TextPaint paint,
                 CaptionAppearanceStyle main, CaptionAppearanceStyle companion,
                 @Nullable CaptionStyle style, int nativeLine, boolean resetFirst, boolean resetSecond) {
        // Playback's host window owns the shared fill and any authored border.
        // Keep a withheld companion invisible until onMeasure decides whether it fits again.
        primary.setVisibility(first.isEmpty() ? GONE : VISIBLE);
        secondary.setVisibility(second.isEmpty() ? GONE : hiddenForSpace ? INVISIBLE : VISIBLE);
        final boolean firstChanged = primary.configure(first, paint, main, style, main.lineColor(nativeLine), resetFirst);
        final boolean secondChanged = secondary.configure(second, paint, companion, style, companion.lineColor(nativeLine), resetSecond);
        // The row already knows when its identity, text or metrics changed.
        if (held == primary && firstChanged || held == secondary && secondChanged) held = null;
        return firstChanged || secondChanged;
    }

    void useBalancedPrimary(boolean balanced) { primary.useBalancedWrapping(balanced); }

    int singlePreviewWidth(int cap, int height) {
        return primary.singlePreviewWidth(cap, height);
    }

    int groupWidth(int cap, boolean automatic, boolean complete, int pictureWidth) {
        primary.setAutomaticWidth(automatic);
        secondary.setAutomaticWidth(automatic);
        if (!automatic || cap <= 0) return cap;
        int first = primary.getVisibility() == GONE ? 0 : primary.automaticBoxWidth(cap);
        int second = secondary.getVisibility() == GONE ? 0 : secondary.automaticBoxWidth(cap);
        if (complete && first > 0 && second > 0) {
            final boolean joinFirst = primary.canJoinLines(), joinSecond = secondary.canJoinLines();
            // Do not spend extra width across an internal speaker change in either language.
            if (pictureWidth > 0 && (joinFirst || joinSecond)
                    && (primary.text.indexOf(">>", 1) >= 0 || secondary.text.indexOf(">>", 1) >= 0))
                pictureWidth = 0;
            // Compare against the same starting pair in either display order.
            StaticLayout original = primary.layout;
            if (joinFirst) first = primary.fitBeside(secondary.layout, pictureWidth);
            if (joinSecond) second = secondary.fitBeside(original, pictureWidth);
        }
        return Math.min(cap, Math.max(1, Math.max(first, second)));
    }

    boolean arrange(boolean below, int gapSetting, float textSize) {
        final boolean paired = primary.getVisibility() != GONE && secondary.getVisibility() != GONE;
        final int automatic = Math.max(Dim.dp4, Math.round(textSize * LANGUAGE_MARGIN_TEXT_SIZE));
        final int spacing = paired || held != null ? CaptionProfiles.gapPixels(gapSetting,
                getResources().getDisplayMetrics().density, automatic) : 0;
        below &= paired || held != null;
        final boolean changed = primaryBelow != below || gap != spacing;
        primaryBelow = below;
        primary.bottom = !below;
        secondary.bottom = below;
        gap = spacing;
        return changed;
    }

    /** A pending blank translation is not an obstacle for an authored native window. */
    static boolean active(View view) {
        DualCaptionOverlay layer = get(view);
        return layer != null && layer.active;
    }

    /** Apply the same position to the reserved pair before and after the late row is measured. */
    static float reservationOffset(View view, int position) {
        DualCaptionOverlay layer = get(view);
        if (layer == null || !layer.active || layer.held == null || layer.held.getVisibility() != VISIBLE) return 0;
        // Reserve the same line count at the other profile's size until both texts are known.
        CaptionTextRow peer = layer.held == layer.primary ? layer.secondary : layer.primary;
        final int reserved = layer.held.estimatedPairHeight(peer) + layer.gap;
        final boolean upper = layer.held == (layer.primaryBelow ? layer.secondary : layer.primary);
        final int height = layer.getMeasuredHeight();
        final int inner = view.getHeight() - view.getPaddingTop() - view.getPaddingBottom();
        return CaptionViewportPolicy.reservationOffset(position, upper, reserved - height,
                Math.max(0, inner - height)) * view.getScaleY();
    }

    static boolean hasText(View view) {
        DualCaptionOverlay layer = get(view);
        if (layer != null && layer.active
                && (!layer.primary.text.isEmpty() || !layer.secondary.text.isEmpty())) return true;
        if (view instanceof StableCaptionBlocks.Window window) {
            for (CharSequence text : window.patch_getVisibleCaptionLines())
                if (Utils.isNotEmpty(text)) return true;
        }
        return false;
    }

    /**
     * Injection point.
     * Called after the native measurement, and reserves the height of the overlay.
     */
    public static void afterMeasure(View view) {
        if (!StableCaptionBlocks.isEnabled()) return;
        try {
            DualCaptionOverlay layer = get(view);
            if (layer == null
                    || !layer.active
                    || !(view instanceof ViewGroup group)
                    || !(view instanceof StableCaptionBlocks.Window window)) return;

            final int width = layer.requestedWidth;
            if (width <= 0) {
                begin(view);
                return;
            }
            ViewGroup parent = view.getParent() instanceof ViewGroup viewport ? viewport : null;
            final int height = parent == null ? 0 : parent.getMeasuredHeight();
            final int available = height <= 0 ? Integer.MAX_VALUE
                    : (int) CaptionPresentation.area(parent, height, CaptionVideoGeometry.positionClip(parent)).height() - view.getPaddingTop() - view.getPaddingBottom();
            layer.measureLanes(width, available);
            final int paddedHeight = layer.getMeasuredHeight() + view.getPaddingTop() + view.getPaddingBottom();
            final int padding = view.getPaddingLeft() + view.getPaddingRight();
            final int windowLimit = layer.contentWidthLimit + padding;
            final int expandedWidth = Math.max(view.getMeasuredWidth(), width + padding);
            window.patch_setCaptionMeasuredSize(
                    Math.min(windowLimit, expandedWidth),
                    Math.max(view.getMeasuredHeight(), paddedHeight));
            place(layer, view, view.getMeasuredWidth(), view.getMeasuredHeight());
            if (CaptionWidthTrace.enabled()) {
                CaptionWidthTrace.log("dual", "window=" + CaptionWidthTrace.id(view)
                        + " cap=" + windowLimit + " measured=" + view.getMeasuredWidth() + " overlay=" + width
                        + " primary={" + CaptionWidthTrace.lines(layer.primary.layout)
                        + "} secondary={" + CaptionWidthTrace.lines(layer.secondary.layout) + '}');
            }

            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                layer.originalAlphas.putIfAbsent(child, child.getAlpha());
                child.setAlpha(0f);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "afterMeasure failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void afterLayout(View view) {
        if (!StableCaptionBlocks.isEnabled()) return;
        try {
            DualCaptionOverlay layer = get(view);
            if (layer != null && layer.active) {
                place(layer, view, view.getWidth(), view.getHeight());
            }
        } catch (Exception ex) {
            Logger.printException(() -> "afterLayout failure", ex);
        }
    }

    static void placeInViewport(View view, CaptionViewportPolicy.Bounds area) {
        DualCaptionOverlay layer = get(view);
        if (layer == null || !layer.active) return;
        CaptionSession owner = layer.session.get();
        var window = (StableCaptionBlocks.Window) view;
        if (!(window.patch_getCaptionCue() instanceof StableCaptionBlocks.Cue cue)
                || cue.patch_getBlockFrame() == null) {
            begin(view);
            return;
        }
        var frame = cue.patch_getBlockFrame();
        if (owner == null || CaptionTracks.currentTranslation(frame.state, frame.origin) != owner) {
            // The native children can still contain our last marked primary. Restore them at the next
            // native measurement, after prepare has recovered the original lines for this binding.
            layer.active = false;
            layer.hiddenForSpace = false;
            layer.setVisibility(GONE);
            view.requestLayout();
            return;
        }
        final float scale = view.getScaleY();
        if (!(scale > 0) || view.getRotation() != 0 || view.getRotationX() != 0 || view.getRotationY() != 0) {
            begin(view);
            return;
        }
        final float origin = view.getY() + view.getPivotY() * (1 - scale);
        final int safeTop = Math.max(view.getPaddingTop(), (int) Math.ceil((area.top() - origin) / scale));
        final int safeBottom = Math.min(view.getHeight() - view.getPaddingBottom(),
                (int) Math.floor((area.bottom() - origin) / scale));
        final int previous = layer.getMeasuredHeight();
        // The host may expose less than the presenter, especially at a protected authored anchor.
        layer.measureLanes(layer.requestedWidth, safeBottom - safeTop);
        final int padding = view.getPaddingTop() + view.getPaddingBottom();
        final int presenterCapacity = (int) (area.height() / scale) - padding;
        final int natural = layer.naturalHeight();
        // A paused expansion can readmit both roles on the next host measure. An already large
        // window clipped by its anchor gains nothing from another layout request.
        if (natural <= presenterCapacity && natural + padding > view.getMeasuredHeight()
                || natural > presenterCapacity && previous != layer.getMeasuredHeight()) view.requestLayout();
        final int y = Math.max(safeTop, safeBottom - layer.getMeasuredHeight());
        final int x = (view.getWidth() - layer.getMeasuredWidth()) / 2;
        layer.layout(x, y, x + layer.getMeasuredWidth(), y + layer.getMeasuredHeight());
        if (safeBottom < y + layer.getHeight() || safeTop > y) {
            layer.setClipBounds(new android.graphics.Rect(0, Math.max(0, safeTop - y), layer.getWidth(),
                    Math.max(0, safeBottom - y)));
        } else if (layer.getClipBounds() != null) layer.setClipBounds(null);
    }

    boolean companionHiddenForSpace() { return hiddenForSpace; }

    void measureLanes(int width, int height) {
        measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(Math.min(0x3fffffff, Math.max(0, height)), MeasureSpec.AT_MOST));
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        final int natural = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        final int first = measurePart(primary, widthSpec, natural), second = measurePart(secondary, widthSpec, natural);
        final int available = MeasureSpec.getMode(heightSpec) == MeasureSpec.UNSPECIFIED
                ? Integer.MAX_VALUE : MeasureSpec.getSize(heightSpec);
        final int spacing = first > 0 && second > 0 ? gap : 0;
        hiddenForSpace = second > 0 && !CaptionViewportPolicy.fitsLanes(first, second, spacing, available);
        if (second > 0) secondary.setVisibility(hiddenForSpace ? INVISIBLE : VISIBLE);
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), first + (hiddenForSpace ? 0 : spacing + second));
    }

    private static int measurePart(CaptionTextRow part, int width, int height) {
        if (part.getVisibility() == GONE) return 0;
        part.measure(width, height);
        return part.getMeasuredHeight();
    }

    private int naturalHeight() {
        final int first = primary.getVisibility() == GONE ? 0 : primary.getMeasuredHeight();
        final int second = secondary.getVisibility() == GONE ? 0 : secondary.getMeasuredHeight();
        return first + second + (first > 0 && second > 0 ? gap : 0);
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        CaptionTextRow upper = primaryBelow ? secondary : primary, lower = primaryBelow ? primary : secondary;
        int y = 0;
        if (upper.getVisibility() == VISIBLE) {
            upper.layout(0, 0, right - left, upper.getMeasuredHeight());
            y = upper.getMeasuredHeight() + gap;
        }
        if (lower.getVisibility() == VISIBLE)
            lower.layout(0, y, right - left, y + lower.getMeasuredHeight());
    }

    /** A visible upload can outlast the provider sample or have a different start. */
    record Reading(UploadedCaptionPair.Frame frame, String primary, String secondary) {
        @Nullable
        static Reading visible(UploadedCaptionPair.Frame bound, UploadedCaptionPair.Frame current,
                               boolean firstVisible, boolean secondVisible) {
            String primary = firstVisible && bound.firstKey() == current.firstKey()
                    && bound.primary().equals(current.primary()) ? bound.primary() : "";
            String companion = secondVisible && bound.secondKey() == current.secondKey()
                    && bound.secondary().equals(current.secondary()) ? bound.secondary() : "";
            return primary.isEmpty() && companion.isEmpty() ? null : new Reading(bound, primary, companion);
        }
    }

    @Nullable
    static Reading reading(@Nullable CaptionTracks.NativeRequest request, CaptionSession owner, long time) {
        for (var entry : layers.entrySet()) {
            View view = entry.getKey();
            var layer = entry.getValue().get();
            if (view == null || layer == null || !layer.active || layer.session.get() != owner
                    || !view.isShown() || layer.getVisibility() != VISIBLE || layer.lanes == null
                    || CaptionPresentation.suppressed(view)) continue;
            // A ViewOverlay need not have an ordinary chain of visible parents. Check its host above.
            var clip = layer.getClipBounds();
            if (clip != null && clip.isEmpty()) continue;
            var frame = CaptionPresentation.ownedFrame(view, request);
            if (frame == null) continue;
            var current = frame.lanes(time, owner.retainedAt(time));
            if (current == null || CaptionTracks.currentTranslation(frame.state, request) != owner) continue;
            return Reading.visible(layer.lanes, current,
                    layer.primary.getVisibility() == VISIBLE, layer.secondary.getVisibility() == VISIBLE);
        }
        return null;
    }

    static boolean hiddenCompanion(CaptionTracks.NativeRequest request) {
        for (var entry : layers.entrySet()) {
            View view = entry.getKey();
            DualCaptionOverlay layer = entry.getValue().get();
            if (layer != null && layer.active && layer.hiddenForSpace && view != null && view.isShown()
                    && CaptionPresentation.ownedFrame(view, request) != null) return true;
        }
        return false;
    }

    private static void place(DualCaptionOverlay layer, View view, int width, int height) {
        int x = (width - layer.getMeasuredWidth()) / 2;
        int y = height - view.getPaddingBottom() - layer.getMeasuredHeight();
        layer.layout(
                x,
                Math.max(0, y),
                x + layer.getMeasuredWidth(),
                Math.max(0, y) + layer.getMeasuredHeight());
    }
}
