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
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Build;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.CaptioningManager;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.StringRef;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.shared.PlayerType;

/**
 * Overlay of the caption window that shows both languages of bilingual captions.
 * The languages are two independent paragraphs that share only their bottom anchor.
 */
@SuppressWarnings("unused")
public final class DualCaptionOverlay extends LinearLayout {
    private static final Map<View, WeakReference<DualCaptionOverlay>> layers = new WeakHashMap<>();

    static final int PART_PADDING = Dim.dp2;
    /** Space between the languages, as a fraction of the text size. */
    static final float LANGUAGE_MARGIN_TEXT_SIZE = .28f;

    private final Part primary, secondary;
    private final Map<View, Float> originalAlphas = new WeakHashMap<>();
    private boolean active, sizeNotified;
    private boolean hasWindowBackgroundColor;
    private int windowBackgroundColor;
    private int requestedWidth, widthCap, contentWidthLimit;
    private WeakReference<CaptionSession> session = new WeakReference<>(null);
    private long firstKey = Long.MIN_VALUE, secondKey = Long.MIN_VALUE;

    private DualCaptionOverlay(Context context) {
        super(context);
        setOrientation(VERTICAL);
        setClickable(false);
        primary = new Part(context, true);
        secondary = new Part(context, false);
        addView(primary, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        addView(secondary, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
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
        layer.setVisibility(GONE);
        for (Map.Entry<View, Float> entry : layer.originalAlphas.entrySet())
            if (entry.getKey().getAlpha() == 0f) entry.getKey().setAlpha(entry.getValue());
        layer.originalAlphas.clear();
    }

    @SuppressLint("NewApi")
    static void show(View view, String first, String second, TextPaint paint, int textWidth, int contentWidth,
            CaptionSession session, long firstKey, long secondKey, boolean complete) {
        show(view, first, second, paint, textWidth, contentWidth, session, firstKey, secondKey, complete, true, true);
    }

    @SuppressLint("NewApi")
    static void show(View view, String first, String second, TextPaint paint, int textWidth, int contentWidth,
            CaptionSession session, long firstKey, long secondKey, boolean complete,
            boolean primarySlot, boolean secondarySlot) {
        if (!(view instanceof ViewGroup group) || !(view instanceof StableCaptionBlocks.Window window)) return;
        int width = CaptionViewportPolicy.overlayWidth(textWidth, contentWidth, PART_PADDING * 2);
        DualCaptionOverlay layer = get(view);
        if (layer == null) {
            layer = new DualCaptionOverlay(view.getContext());
            layers.put(view, new WeakReference<>(layer));
            group.getOverlay().add(layer);
        }
        CaptioningManager manager =
                (CaptioningManager) view.getContext().getSystemService(Context.CAPTIONING_SERVICE);
        CaptioningManager.CaptionStyle style = manager.getUserStyle();
        Context context = view.getContext();
        CaptionAppearanceStyle appearance = CaptionAppearanceStyle.bilingualPrimary().accessible(context);
        CaptionAppearanceStyle secondaryAppearance = CaptionAppearanceStyle.bilingualSecondary().accessible(context);
        int resolvedWindowBackground = appearance.overlayWindowColor(context,
                style.hasWindowColor() ? style.windowColor : Color.TRANSPARENT);
        boolean windowBackgroundChanged = CaptionViewportPolicy.dualWindowBackgroundChanged(
                layer.hasWindowBackgroundColor, layer.windowBackgroundColor, resolvedWindowBackground);
        if (windowBackgroundChanged) {
            layer.setBackgroundColor(resolvedWindowBackground);
            layer.windowBackgroundColor = resolvedWindowBackground;
            layer.hasWindowBackgroundColor = true;
        }
        boolean newSession = layer.session.get() != session;
        boolean reset = newSession || layer.widthCap != width
                || !layer.primary.paint.equalsForTextMeasurement(paint);
        if (newSession) {
            layer.session = new WeakReference<>(session);
            layer.sizeNotified = false;
        }
        layer.widthCap = width;
        layer.contentWidthLimit = contentWidth;
        boolean wasVisible = layer.getVisibility() == VISIBLE;
        int previousRequestedWidth = layer.requestedWidth;
        int backgroundColor = appearance.overlayLineColor(context, window.patch_getCaptionBackgroundColor());
        layer.primary.setVisibility(primarySlot ? VISIBLE : GONE);
        layer.secondary.setVisibility(secondarySlot ? VISIBLE : GONE);
        boolean primaryNeedsLayout = layer.primary.configure(first, paint, style, appearance, backgroundColor,
                reset || layer.firstKey != firstKey, !complete);
        int secondaryBackground = secondaryAppearance.overlayLineColor(context, window.patch_getCaptionBackgroundColor());
        boolean secondaryNeedsLayout = layer.secondary.configure(second, paint, style, secondaryAppearance,
                secondaryBackground, reset || layer.secondKey != secondKey, !complete);
        layer.requestedWidth = automaticGroupWidth(layer.primary, layer.secondary, width,
                CaptionViewportPatch.usesAutomaticWidth(view), complete);
        layer.firstKey = firstKey;
        layer.secondKey = secondKey;
        boolean mayArrange = primarySlot && secondarySlot && CaptionPosition.hasDefaultPlacement(view);
        int automaticGap = Math.max(Dim.dp4, Math.round(paint.getTextSize() * LANGUAGE_MARGIN_TEXT_SIZE));
        int gap = primarySlot && secondarySlot ? automaticGap : 0;
        if (mayArrange) gap = BilingualCaptionAppearance.gapPixels(BilingualCaptionAppearance.gap(),
                context.getResources().getDisplayMetrics().density, gap);
        boolean arrangementChanged = arrange(layer, layer.primary, layer.secondary,
                mayArrange && BilingualCaptionAppearance.primaryBelow(), gap);
        boolean layoutChanged = primaryNeedsLayout || secondaryNeedsLayout || arrangementChanged
                || previousRequestedWidth != layer.requestedWidth;
        if (CaptionViewportPolicy.dualOverlayNeedsForceLayout(wasVisible, layoutChanged))
            layer.forceLayout();
        layer.active = true;
        if (!wasVisible) layer.setVisibility(VISIBLE);
    }

    static int automaticGroupWidth(Part primary, Part secondary, int cap, boolean automatic, boolean complete) {
        primary.setAutomaticWidth(automatic);
        secondary.setAutomaticWidth(automatic);
        if (!automatic || cap <= 0) return cap;
        int first = primary.getVisibility() == GONE ? 0 : primary.automaticBoxWidth(cap);
        int second = secondary.getVisibility() == GONE ? 0 : secondary.automaticBoxWidth(cap);
        int width = Math.max(1, Math.max(first, second));
        if (complete && first > 0 && second > 0 && first != second
                && !primary.text.isEmpty() && !secondary.text.isEmpty()) {
            (first < second ? primary : secondary).trySharedWidth(width);
        }
        return width;
    }

    static boolean arrange(LinearLayout group, Part primary, Part secondary, boolean primaryBelow, int gap) {
        Part lower = primaryBelow ? primary : secondary;
        boolean changed = false;
        if (group.getChildAt(1) != lower) {
            group.bringChildToFront(lower);
            changed = true;
        }
        int primaryMargin = primaryBelow ? gap : 0;
        int secondaryMargin = primaryBelow ? 0 : gap;
        LayoutParams primaryParams = (LayoutParams) primary.getLayoutParams();
        LayoutParams secondaryParams = (LayoutParams) secondary.getLayoutParams();
        if (primaryParams.topMargin != primaryMargin) {
            primaryParams.topMargin = primaryMargin;
            changed = true;
        }
        if (secondaryParams.topMargin != secondaryMargin) {
            secondaryParams.topMargin = secondaryMargin;
            changed = true;
        }
        boolean primaryBottom = !primaryBelow;
        if (primary.bottom != primaryBottom || secondary.bottom != primaryBelow) changed = true;
        primary.bottom = primaryBottom;
        secondary.bottom = primaryBelow;
        return changed;
    }

    /** A pending blank translation is not an obstacle for an authored native window. */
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
            layer.measure(
                    MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));

            final int paddedHeight = layer.getMeasuredHeight() + view.getPaddingTop() + view.getPaddingBottom();
            if (view.getParent() instanceof View parent) {
                int height = parent.getHeight() - parent.getPaddingTop() - parent.getPaddingBottom();
                if (CaptionPosition.isEnabled() && CaptionViewportPatch.isRegularCaptionViewport()
                        && CaptionPosition.hasDefaultPlacement(view)
                        && parent instanceof ViewGroup viewport && parent instanceof CaptionPosition.Viewport) {
                    height = CaptionPosition.safeVerticalBounds(viewport, viewport.getMeasuredHeight()).height();
                }
                if (height > 0 && paddedHeight > height && !CaptionViewportPatch.isCompactCaptionViewport()) {
                    // The native children already contain the full primary translation.
                    begin(view);
                    if (!layer.sizeNotified) {
                        layer.sizeNotified = true;
                        Utils.showToastShort(StringRef.str("morphe_caption_blocks_too_large"));
                    }
                    return;
                }
            }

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
                // Keep the window inside the overlay. When the overlay shrinks while the video
                // is paused, such as in picture-in-picture, a window moved up to avoid the player
                // controls is not placed again and can be below the overlay.
                if (view.getParent() instanceof View parent) {
                    final int top = parent.getPaddingTop();
                    final int bottom = parent.getHeight() - parent.getPaddingBottom() - view.getHeight();
                    if (bottom >= top) {
                        view.offsetTopAndBottom(Math.max(top, Math.min(bottom, view.getTop())) - view.getTop());
                    }
                }
                place(layer, view, view.getWidth(), view.getHeight());
            }
        } catch (Exception ex) {
            Logger.printException(() -> "afterLayout failure", ex);
        }
    }

    /**
     * Injection point.
     * Layout of the subtitle overlay. The caption windows do not get a new layout
     * if the overlay shrinks while their size stays the same.
     */
    public static void afterViewportLayout(View view) {
        final boolean blocksEnabled = StableCaptionBlocks.isEnabled();
        final boolean positionEnabled = CaptionPosition.hasCustomPosition();
        try {
            if (view instanceof ViewGroup parent) {
                boolean compact = CaptionViewportPatch.isCompactCaptionViewport();
                CompactCaptionLayout.restore(parent);
                CaptionViewportPatch.onViewportLayout(parent);
                if (blocksEnabled) {
                    for (int i = 0; i < parent.getChildCount(); i++) afterLayout(parent.getChildAt(i));
                    NativeCaptionPlacement.afterLayout(parent, compact);
                }
                if (CaptionViewportPatch.isRegularCaptionViewport()) CaptionPosition.alignHorizontally(parent);
                if (positionEnabled) CaptionPosition.apply(parent);
                if (compact) CompactCaptionLayout.fit(parent);
                if (CaptionPlaybackTrace.enabled()) CaptionPlaybackTrace.viewportLayout(parent);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "afterViewportLayout failure", ex);
        }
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

    /**
     * Drawing each language independently preserves per-paragraph wrapping and direction.
     */
    @SuppressLint("ViewConstructor")
    static final class Part extends View {
        private final TextPaint paint = new TextPaint();
        private final Paint background = new Paint(Paint.ANTI_ALIAS_FLAG);
        private String text = "";
        private CaptioningManager.CaptionStyle style;
        private CaptionAppearanceStyle appearance = CaptionAppearanceStyle.DEFAULT;
        private CharSequence styledText = "";
        private StaticLayout layout;
        private StaticLayout automaticLayout;
        @Nullable private StaticLayout sharedLayout;
        private int sharedWidth;
        private int pendingHeightWidth, pendingHeight;
        private final float padding;
        private boolean bottom;
        private boolean pending;
        private boolean balanced = true;
        private boolean automaticWidth;
        private int automaticLimit;
        private int slotHeight;
        private int lastTraceLayout;

        Part(Context context, boolean bottom) {
            super(context);
            this.bottom = bottom;
            padding = PART_PADDING;
        }

        boolean configure(String text, TextPaint source, CaptioningManager.CaptionStyle style,
                CaptionAppearanceStyle appearance, int backgroundColor, boolean reset, boolean pending) {
            boolean textChanged = !this.text.equals(text);
            // Before Android 9 the paints cannot be compared, so the text is measured again.
            boolean metricsChanged = Build.VERSION.SDK_INT < Build.VERSION_CODES.P
                    || !paint.equalsForTextMeasurement(source)
                    || paint.baselineShift != source.baselineShift || paint.density != source.density;
            boolean appearanceChanged = !this.appearance.equals(appearance);
            boolean pendingChanged = this.pending != pending;
            boolean styleChanged = !sameCaptionStyle(this.style, style);
            boolean foregroundChanged = paint.getColor() != style.foregroundColor;
            boolean lineBackgroundChanged = background.getColor() != backgroundColor;
            boolean visualChanged = CaptionViewportPolicy.dualPartNeedsInvalidate(textChanged, metricsChanged,
                    appearanceChanged, styleChanged, foregroundChanged, lineBackgroundChanged);
            boolean layoutChanged = CaptionViewportPolicy.dualPartNeedsLayout(reset, metricsChanged, appearanceChanged,
                    textChanged, pendingChanged, layout == null);
            if (reset || metricsChanged) slotHeight = 0;
            if (metricsChanged) pendingHeightWidth = 0;
            if (appearanceChanged || textChanged) {
                styledText = appearance.applyText(text);
            }
            if (appearanceChanged || metricsChanged) {
                pendingHeightWidth = 0;
                slotHeight = 0;
            }
            if (appearanceChanged || textChanged || metricsChanged) {
                clearLayout();
            }
            this.pending = pending;
            if (textChanged) setContentDescription(text);
            this.text = text;
            this.style = style;
            this.appearance = appearance;
            paint.set(source);
            paint.setColor(style.foregroundColor);
            background.setColor(backgroundColor);
            if (layoutChanged) forceLayout();
            if (visualChanged) invalidate();
            return layoutChanged;
        }

        private static boolean sameCaptionStyle(CaptioningManager.CaptionStyle first,
                                                CaptioningManager.CaptionStyle second) {
            return first == second || first != null && second != null
                    && first.foregroundColor == second.foregroundColor
                    && first.backgroundColor == second.backgroundColor
                    && first.edgeType == second.edgeType
                    && first.edgeColor == second.edgeColor;
        }

        void useBalancedWrapping(boolean balanced) {
            if (this.balanced != balanced) {
                clearLayout();
                slotHeight = 0;
            }
            this.balanced = balanced;
        }

        void setAutomaticWidth(boolean automatic) {
            if (automaticWidth == automatic) return;
            automaticWidth = automatic;
            clearLayout();
            slotHeight = 0;
            pendingHeightWidth = 0;
        }

        private void clearLayout() {
            layout = null;
            automaticLayout = null;
            sharedLayout = null;
            sharedWidth = 0;
        }

        int automaticBoxWidth(int cap) {
            int totalPadding = Math.round(padding * 2);
            int limit = Math.max(1, cap - totalPadding);
            if (automaticLayout == null || automaticLimit != limit) {
                automaticLimit = limit;
                TextPaint metrics = new TextPaint();
                StableCaptionBlocks.resolveBlockMetrics(styledText, paint, metrics);
                int preferred = StableCaptionBlocks.preferredReadingWidth(limit, metrics);
                // Reuse the chosen layout. At most the target, one expansion and the safety cap are measured.
                StaticLayout[] sampled = new StaticLayout[1];
                int width = StableCaptionBlockPolicy.automaticDisplayWidth(preferred, limit, candidate -> {
                    StaticLayout measured = StableCaptionBlocks.blockLayout(styledText, paint, candidate)
                            .setIncludePad(true).build();
                    sampled[0] = measured;
                    return StableCaptionBlocks.layoutLines(measured);
                });
                automaticLayout = sampled[0].getWidth() == width ? sampled[0]
                        : StableCaptionBlocks.blockLayout(styledText, paint, width).setIncludePad(true).build();
                sharedWidth = 0;
                sharedLayout = null;
            }
            layout = automaticLayout;
            return Math.min(cap, layout.getWidth() + totalPadding);
        }

        private void trySharedWidth(int groupWidth) {
            int ownWidth = layout.getWidth();
            int target = CaptionViewportPolicy.sharedSingleLineWidth(ownWidth, layout.getLineCount(),
                    groupWidth - Math.round(padding * 2));
            if (target <= ownWidth || text.indexOf('\n') >= 0) return;
            if (sharedWidth != target) {
                sharedWidth = target;
                StaticLayout candidate = StableCaptionBlocks.blockLayout(styledText, paint, target)
                        .setIncludePad(true).build();
                sharedLayout = candidate.getLineCount() == 1 && candidate.getLineMax(0) <= target
                        ? candidate : null;
            }
            if (sharedLayout != null) layout = sharedLayout;
        }

        @SuppressWarnings("deprecation")
        // The layouts are built again only when the text or the width changes.
        @SuppressLint({"WrongConstant", "DrawAllocation"})
        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            final int width = Math.max(1, MeasureSpec.getSize(widthSpec) - Math.round(padding * 2));
            if (layout == null || (automaticWidth ? layout.getWidth() > width : layout.getWidth() != width)) {
                layout = balanced
                        ? StableCaptionBlocks.blockLayout(styledText, paint, width).setIncludePad(true).build()
                        : new StaticLayout(styledText, paint, width, Layout.Alignment.ALIGN_CENTER, 1, 0, true);
            }
            // Pending translations may arrive mid-cue. Keep their slots until the next cue
            // so completing a translation cannot move text that is already being read.
            if (pending && pendingHeightWidth != width) {
                pendingHeight = StaticLayout.Builder.obtain(appearance.applyText("\n"), 0, 1, paint, width)
                        .setIncludePad(true).build().getHeight();
                pendingHeightWidth = width;
            }
            slotHeight = Math.max(slotHeight, layout.getHeight());
            if (pending) slotHeight = Math.max(slotHeight, pendingHeight);
            setMeasuredDimension(
                    MeasureSpec.getSize(widthSpec),
                    slotHeight + Math.round(padding * 2));
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            if (CaptionPlaybackTrace.enabled() && !text.isEmpty() && layout != null) {
                int current = 31 * System.identityHashCode(layout) + PlayerType.getCurrent().ordinal();
                if (lastTraceLayout != current) {
                    lastTraceLayout = current;

                    if (CaptionWidthTrace.enabled() && getParent() instanceof DualCaptionOverlay layer) {
                        CaptionSession session = layer.session.get();
                        if (session != null) {
                            boolean first = this == layer.primary;
                            CaptionWidthTrace.log("diag-provider-draw", "session=" + CaptionWidthTrace.id(session)
                                    + " slot=" + (first ? "primary" : "secondary") + " target="
                                    + CaptionPlaybackTrace.token(first ? session.primaryLanguage : session.secondaryLanguage)
                                    + " shown=" + isShown());
                        }
                    }
                }
            }
            if (layout == null || text.isEmpty()) return;
            canvas.save();
            canvas.translate(
                    automaticWidth ? (getWidth() - layout.getWidth()) / 2f : padding,
                    bottom ? getHeight() - padding - layout.getHeight() : padding);
            for (int line = 0; line < layout.getLineCount(); line++)
                canvas.drawRoundRect(
                        layout.getLineLeft(line) - padding,
                        layout.getLineTop(line) - padding,
                        layout.getLineRight(line) + padding,
                        layout.getLineBottom(line) + padding,
                        padding,
                        padding,
                        background);
            int color = paint.getColor();
            paint.clearShadowLayer();
            if (appearance.hasOutline()) {
                CaptionAppearanceStyle.drawCaptionLayout(layout, canvas);
                canvas.restore();
                return;
            }
            if (appearance.hasNoEdge()) {
                layout.draw(canvas);
                canvas.restore();
                return;
            }
            if (style.edgeType == CaptioningManager.CaptionStyle.EDGE_TYPE_OUTLINE) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(1, paint.getTextSize() / 14));
                paint.setStrokeJoin(Paint.Join.ROUND);
                paint.setColor(style.edgeColor);
                layout.draw(canvas);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(color);
            } else if (style.edgeType != CaptioningManager.CaptionStyle.EDGE_TYPE_NONE) {
                float offset =
                        style.edgeType == CaptioningManager.CaptionStyle.EDGE_TYPE_DEPRESSED
                                ? -padding
                                : padding;
                paint.setShadowLayer(padding, offset, offset, style.edgeColor);
            }
            layout.draw(canvas);
            canvas.restore();
        }
    }
}
