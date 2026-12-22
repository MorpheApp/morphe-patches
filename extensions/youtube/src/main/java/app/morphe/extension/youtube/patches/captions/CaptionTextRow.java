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
import android.graphics.Path;
import android.os.Build;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.View;
import android.view.accessibility.CaptioningManager.CaptionStyle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.shared.PlayerType;

/**
 * Drawing each language independently preserves per-paragraph wrapping and direction.
 */
@SuppressLint("ViewConstructor")
final class CaptionTextRow extends View {
    static final int PADDING = Dim.dp2;
    private static final int CORNER_RADIUS = Dim.dp4;
    private final TextPaint paint = new TextPaint();
    @Nullable private Path lineFill;
    private final Paint background = new Paint(Paint.ANTI_ALIAS_FLAG);
    String text = "";
    private CaptionAppearanceStyle appearance = CaptionAppearanceStyle.DEFAULT;
    @Nullable private CaptionStyle androidStyle;
    private CharSequence styledText = "";
    @Nullable StaticLayout layout;
    @Nullable private StaticLayout automaticLayout;
    boolean bottom;
    private boolean balanced = true;
    private boolean automaticWidth;
    @Nullable private CaptionPhrasing phrasing;
    private int automaticLimit, preferredWidth;
    private int slotHeight;
    private int lastTraceLayout;

    CaptionTextRow(Context context, boolean bottom) {
        super(context);
        this.bottom = bottom;
    }

    boolean configure(String text, TextPaint source,
            CaptionAppearanceStyle appearance, @Nullable CaptionStyle style, int backgroundColor, boolean reset) {
        final boolean textChanged = !this.text.equals(text);
        // Before Android 9 the paints cannot be compared, so the text is measured again.
        final boolean metricsChanged = Build.VERSION.SDK_INT < Build.VERSION_CODES.P
                || !CaptionTextLayout.sameMetrics(paint, source);
        final boolean appearanceChanged = !this.appearance.equals(appearance);
        final int foreground = style == null ? Color.WHITE : style.foregroundColor;
        final boolean foregroundChanged = paint.getColor() != foreground || androidStyle != style;
        final boolean lineBackgroundChanged = background.getColor() != backgroundColor;
        final boolean visualChanged = CaptionViewportPolicy.dualPartNeedsInvalidate(textChanged, metricsChanged,
                appearanceChanged, foregroundChanged, lineBackgroundChanged);
        final boolean layoutChanged = CaptionViewportPolicy.dualPartNeedsLayout(reset, metricsChanged, appearanceChanged,
                textChanged, layout == null);
        if (reset || metricsChanged || appearanceChanged) {
            slotHeight = 0;
            if (automaticWidth) layout = automaticLayout;
        }
        if (appearanceChanged || textChanged) {
            styledText = appearance.applyText(text);
        }
        if (appearanceChanged || textChanged || metricsChanged) {
            clearLayout();
        }
        if (textChanged) setContentDescription(text);
        this.text = text;
        this.appearance = appearance;
        androidStyle = style;
        paint.set(source);
        paint.setColor(foreground);
        background.setColor(backgroundColor);
        if (layoutChanged) forceLayout();
        if (visualChanged) invalidate();
        return layoutChanged;
    }

    int estimatedPairHeight(CaptionTextRow peer) {
        final int height = getMeasuredHeight();
        return height + 2 * PADDING + appearance.relativeHeight(height - 2 * PADDING, peer.appearance);
    }

    void useBalancedWrapping(boolean balanced) {
        if (this.balanced != balanced) {
            clearLayout();
            slotHeight = 0;
        }
        this.balanced = balanced;
    }

    void setPhrasing(@Nullable CaptionPhrasing phrasing) {
        if (this.phrasing == phrasing) return;
        this.phrasing = phrasing;
        clearLayout();
    }

    void setAutomaticWidth(boolean automatic) {
        if (automaticWidth == automatic) return;
        automaticWidth = automatic;
        clearLayout();
        slotHeight = 0;
    }

    private void clearLayout() {
        layout = null;
        automaticLayout = null;
    }

    /** The editor has no native row. Shape the single sample with the same picture budget. */
    int singlePreviewWidth(int cap, int height) {
        setAutomaticWidth(true);
        final int limit = Math.max(1, cap - 2 * PADDING);
        if (layout == null || automaticLayout != null || automaticLimit != limit) {
            automaticLimit = limit;
            automaticLayout = null;
            StaticLayout natural = CaptionTextLayout.blockLayout(styledText, paint, limit)
                    .setIncludePad(true).build();
            layout = CaptionTextLayout.providerLayout(natural, limit, height - 2 * PADDING,
                    getResources().getConfiguration().getLocales().get(0).getLanguage(),
                    true, new TextPaint());
            slotHeight = 0;
        }
        return Math.min(cap, layout.getWidth() + 2 * PADDING);
    }

    int automaticBoxWidth(int cap) {
        final int totalPadding = Math.round(PADDING * 2);
        final int limit = Math.max(1, cap - totalPadding);
        if (automaticLayout == null || automaticLimit != limit) {
            automaticLimit = limit;
            TextPaint metrics = new TextPaint();
            CaptionTextLayout.resolveBlockMetrics(styledText, paint, metrics);
            preferredWidth = CaptionTextLayout.preferredReadingWidth(limit, metrics);
            // Reuse the shaped paragraph chosen by the bounded width search.
            StaticLayout[] sampled = new StaticLayout[1];
            final int width = StableCaptionBlockPolicy.automaticDisplayWidth(preferredWidth, limit, candidate -> {
                StaticLayout measured = CaptionTextLayout.blockLayout(styledText, paint, candidate)
                        .setIncludePad(true).build();
                sampled[0] = measured;
                return CaptionTextLayout.layoutLines(measured);
            });
            automaticLayout = sampled[0].getWidth() == width ? sampled[0]
                    : CaptionTextLayout.blockLayout(styledText, paint, width).setIncludePad(true).build();
            automaticLayout = CaptionTextLayout.phraseLines(automaticLayout, phrasing, true);
            layout = automaticLayout;
            slotHeight = 0;
        }
        return Math.min(cap, layout.getWidth() + totalPadding);
    }

    /** Do not reflow an already measured cue when its partner arrives or changes. */
    boolean canJoinLines() {
        return slotHeight == 0 && layout.getLineCount() == 2 && text.indexOf('\n') < 0;
    }

    int fitBeside(StaticLayout peer, int pictureWidth) {
        final int width = layout.getWidth();
        final float extent = peer.getLineCount() == 1 ? peer.getLineMax(0) : 0;
        int area = 0;
        if (pictureWidth > 0 && peer.getLineCount() <= 2) {
            area = CaptionViewportPolicy.stableReadingWidth(automaticLimit, pictureWidth,
                    preferredWidth + preferredWidth / 2);
        } else if (extent > 0) {
            // Keep the existing allowance for independent timelines and unknown geometry.
            area = CaptionViewportPolicy.stableReadingWidth(automaticLimit, automaticLimit, width + width / 8);
        }
        final int limit = CaptionViewportPolicy.pairedLineLimit(width, peer.getWidth(), extent, area);
        if (limit <= width) return width + PADDING * 2;

        // Measure the styled text, not the sum of two shaped lines. Only reserve what fits.
        final int natural = (int) Math.ceil(Layout.getDesiredWidth(styledText, paint));
        if (natural > width && natural <= limit) {
            StaticLayout candidate = CaptionTextLayout.blockLayout(styledText, paint, natural)
                    .setIncludePad(true).build();
            if (candidate.getLineCount() == 1 && candidate.getLineMax(0) <= natural
                    && candidate.getHeight() < layout.getHeight()) layout = candidate;
        }
        return layout.getWidth() + PADDING * 2;
    }

    @SuppressWarnings("deprecation")
    // The layouts are built again only when the text or the width changes.
    @SuppressLint({"WrongConstant", "DrawAllocation"})
    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        final int width = Math.max(1, MeasureSpec.getSize(widthSpec) - Math.round(PADDING * 2));
        if (layout == null || (automaticWidth ? layout.getWidth() > width : layout.getWidth() != width)) {
            layout = balanced
                    ? CaptionTextLayout.phraseLines(CaptionTextLayout.blockLayout(styledText, paint, width)
                            .setIncludePad(true).build(), phrasing, true)
                    : new StaticLayout(styledText, paint, width, Layout.Alignment.ALIGN_CENTER, 1, 0, true);
        }
        slotHeight = Math.max(slotHeight, layout.getHeight());
        setMeasuredDimension(
                MeasureSpec.getSize(widthSpec),
                slotHeight + Math.round(PADDING * 2));
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        if (layout == null || text.isEmpty()) return;
        if (CaptionWidthTrace.enabled() && CaptionPlaybackTrace.enabled()) {
            final int current = 31 * System.identityHashCode(layout) + PlayerType.getCurrent().ordinal();
            if (lastTraceLayout != current) {
                lastTraceLayout = current;
                CaptionWidthTrace.log("diag-row-draw", "row=" + CaptionWidthTrace.id(this) + " shown=" + isShown());
            }
        }
        canvas.save();
        canvas.translate(
                automaticWidth ? (getWidth() - layout.getWidth()) / 2f : PADDING,
                bottom ? getHeight() - PADDING - layout.getHeight() : PADDING);
        if (background.getAlpha() != 0) drawLineFill(canvas);
        paint.clearShadowLayer();
        if (androidStyle != null && androidStyle.edgeType > CaptionStyle.EDGE_TYPE_NONE && paint.getAlpha() != 0)
            drawAndroidText(canvas, androidStyle);
        else if (appearance.hasOutline()) CaptionAppearanceStyle.drawCaptionLayout(layout, canvas);
        else layout.draw(canvas);
        canvas.restore();
    }

    // Plain overlay rows have no native caption view to draw the system edge.
    private void drawAndroidText(Canvas canvas, CaptionStyle style) {
        final int foreground = paint.getColor();
        final float offset = CaptionAppearanceStyle.shadowOffset(paint);
        try {
            switch (style.edgeType) {
                case CaptionStyle.EDGE_TYPE_OUTLINE -> {
                    paint.setColor(style.edgeColor);
                    CaptionAppearanceStyle.drawOutline(layout, canvas);
                    paint.setColor(foreground);
                }
                case CaptionStyle.EDGE_TYPE_DROP_SHADOW ->
                        paint.setShadowLayer(offset, offset, offset, style.edgeColor);
                case CaptionStyle.EDGE_TYPE_RAISED, CaptionStyle.EDGE_TYPE_DEPRESSED -> {
                    final boolean raised = style.edgeType == CaptionStyle.EDGE_TYPE_RAISED;
                    paint.setShadowLayer(offset, -offset / 2, -offset / 2, raised ? Color.WHITE : style.edgeColor);
                    layout.draw(canvas);
                    paint.setShadowLayer(offset, offset / 2, offset / 2, raised ? style.edgeColor : Color.WHITE);
                }
            }
            layout.draw(canvas);
        } finally {
            paint.setColor(foreground);
            paint.clearShadowLayer();
        }
    }

    private void drawLineFill(Canvas canvas) {
        // Adjacent padded lines overlap. Composite a translucent color only once.
        final boolean combine = layout.getLineCount() > 1 && background.getAlpha() < 255;
        if (combine) {
            if (lineFill == null) lineFill = new Path();
            lineFill.rewind();
        }
        for (int line = 0; line < layout.getLineCount(); line++) {
            final float left = layout.getLineLeft(line) - PADDING;
            final float top = layout.getLineTop(line) - PADDING;
            final float right = layout.getLineRight(line) + PADDING;
            final float bottom = layout.getLineBottom(line) + PADDING;
            if (combine) lineFill.addRoundRect(left, top, right, bottom, CORNER_RADIUS, CORNER_RADIUS, Path.Direction.CW);
            else canvas.drawRoundRect(left, top, right, bottom, CORNER_RADIUS, CORNER_RADIUS, background);
        }
        if (combine) canvas.drawPath(lineFill, background);
    }
}
