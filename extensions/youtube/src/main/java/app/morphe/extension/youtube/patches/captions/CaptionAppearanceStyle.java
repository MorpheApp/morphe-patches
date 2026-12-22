/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.Build;
import android.text.Layout;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.CharacterStyle;
import android.text.style.LineBackgroundSpan;
import android.text.style.MetricAffectingSpan;
import android.text.style.ReplacementSpan;
import android.text.style.UpdateAppearance;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Arrays;
import java.util.StringJoiner;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/** Per-field overrides. An absent override leaves the native/publisher result intact. */
public final class CaptionAppearanceStyle {
    public enum Field {
        FONT(3), TEXT_COLOR(6), TEXT_OPACITY(10), LINE_COLOR(6), LINE_OPACITY(10),
        WINDOW_COLOR(6), WINDOW_OPACITY(10), SHADOW(3), SHADOW_COLOR(6);

        public final int max;
        Field(int max) { this.max = max; }
    }

    // Persisted option IDs. Keep the first delivery's hard and soft shadow values.
    public static final int OUTLINE = 2;
    public static final int NONE = 3;
    // An empty secondary setting follows the primary. An explicit Default removes its overrides.
    public static final String EXPLICIT_DEFAULT = "1,-1,-1,-1,-1,-1,-1,-1,-1,-1";
    private static final ThreadLocal<Boolean> outlinePass = new ThreadLocal<>();

    private static final Field[] FIELDS = Field.values();
    private static final int[] COLORS = {0xFFFFFF, 0, 0xFFFF00, 0x00FFFF, 0x00FF00, 0xFF0000, 0x0000FF};
    private static final String[] FONTS = {"sans-serif", "serif", "monospace", "sans-serif-condensed"};
    private static final int INHERIT = -1;
    private static final int MIN_WEIGHT = 1;
    private static final int BOLD_WEIGHT = 700;
    public static final CaptionAppearanceStyle DEFAULT = new CaptionAppearanceStyle();
    private final int[] values;
    private final float sizeMultiplier;

    private CaptionAppearanceStyle() {
        values = new int[FIELDS.length];
        Arrays.fill(values, INHERIT);
        sizeMultiplier = 1f;
    }

    private CaptionAppearanceStyle(int[] values, float sizeMultiplier) {
        this.values = values;
        this.sizeMultiplier = sizeMultiplier;
    }

    CaptionAppearanceStyle withSizeMultiplier(float multiplier) {
        return sizeMultiplier == multiplier ? this : new CaptionAppearanceStyle(values, multiplier);
    }

    /** Transfer a measured text extent between the two profiles, excluding fixed insets. */
    int relativeHeight(int height, CaptionAppearanceStyle peer) {
        return Math.round(height * (peer.sizeMultiplier / sizeMultiplier));
    }

    public static Typeface fontSample(int index) {
        if (CaptionCustomFont.isImported(index)) {
            Typeface imported = CaptionCustomFont.current(index);
            return imported == null ? Typeface.DEFAULT : imported;
        }
        return Typeface.create(index == INHERIT ? null : FONTS[index], Typeface.NORMAL);
    }

    public static int colorSample(int index) {
        return 0xFF000000 | COLORS[index];
    }

    public static CaptionAppearanceStyle decode(String setting) {
        if (setting.isEmpty() || EXPLICIT_DEFAULT.equals(setting)) return DEFAULT;
        String[] fields = setting.split(",", -1);
        if (fields.length != FIELDS.length + 1 || !fields[0].equals("1")) return DEFAULT;
        CaptionAppearanceStyle style = new CaptionAppearanceStyle();
        try {
            for (Field field : FIELDS) {
                int value = Integer.parseInt(fields[field.ordinal() + 1]);
                if (validOption(field, value)) style.values[field.ordinal()] = value;
            }
        } catch (NumberFormatException ex) {
            Logger.printDebug(() -> "Invalid numeric caption appearance field");
            return DEFAULT;
        }
        return style;
    }

    public String encode() {
        boolean inherited = true;
        StringJoiner encoded = new StringJoiner(",").add("1");
        for (int value : values) {
            inherited &= value == INHERIT;
            encoded.add(Integer.toString(value));
        }
        return inherited ? "" : encoded.toString();
    }

    @Override public boolean equals(Object other) {
        return other instanceof CaptionAppearanceStyle style && sizeMultiplier == style.sizeMultiplier
                && Arrays.equals(values, style.values);
    }

    @Override public int hashCode() { return 31 * Arrays.hashCode(values) + Float.hashCode(sizeMultiplier); }

    public int get(Field field) { return values[field.ordinal()]; }

    private static boolean validOption(Field field, int value) {
        return (value >= INHERIT && value <= field.max)
                || (field == Field.FONT && CaptionCustomFont.isImported(value));
    }

    public CaptionAppearanceStyle with(Field field, int value) {
        if (!validOption(field, value)) throw new IllegalArgumentException(field.name());
        if (get(field) == value) return this;
        int[] copy = values.clone();
        copy[field.ordinal()] = value;
        return new CaptionAppearanceStyle(copy, sizeMultiplier);
    }

    public static boolean isPatchIncluded() { return false; }

    /** Replacement spans whose drawing preserves an existing stroke pass. */
    interface OutlineSafe {}
    /** Shaped native and legacy outlines can also be nested inside a ruby base or note. */
    interface OutlineSpan extends OutlineSafe {}

    /** A transparent Android default can contain a placeholder RGB (notably blue). */
    static int withOpacity(int inherited, int alpha) {
        final int rgb = alpha > 0 && (inherited >>> 24) == 0 ? 0 : inherited & 0xFFFFFF;
        return rgb | (alpha << 24);
    }

    static int resolveColor(int inherited, int rgb, int alphaStep) {
        return resolveColor(inherited, rgb, alphaStep, false);
    }

    private static int resolveColor(int inherited, int rgb, int alphaStep, boolean authoredRgb) {
        final int alpha = alphaStep == INHERIT ? inherited >>> 24 : (alphaStep * 255 + 5) / 10;
        if (rgb != INHERIT) return COLORS[rgb] | (alpha << 24);
        // An explicit SRV3 color is meaningful even when the original fill is transparent.
        return authoredRgb ? (inherited & 0xFFFFFF) | (alpha << 24) : withOpacity(inherited, alpha);
    }

    boolean overridesColor(Field color, Field opacity) {
        return get(color) != INHERIT || get(opacity) != INHERIT;
    }

    int lineColor(int inherited) { return lineColor(inherited, false); }
    int windowColor(int inherited) { return windowColor(inherited, false); }

    int lineColor(int inherited, boolean authoredRgb) {
        return resolveColor(inherited, get(Field.LINE_COLOR), get(Field.LINE_OPACITY), authoredRgb);
    }

    int windowColor(int inherited, boolean authoredRgb) {
        return resolveColor(inherited, get(Field.WINDOW_COLOR), get(Field.WINDOW_OPACITY), authoredRgb);
    }

    /** An imported font that is missing or cannot be loaded keeps the native font. */
    boolean hasFontOverride() {
        int font = get(Field.FONT);
        return font != INHERIT && (!CaptionCustomFont.isImported(font) || CaptionCustomFont.current(font) != null);
    }

    boolean changesText() {
        return sizeMultiplier != 1f || hasFontOverride() || overridesColor(Field.TEXT_COLOR, Field.TEXT_OPACITY)
                || get(Field.SHADOW) != INHERIT;
    }

    CharSequence applyText(CharSequence text) {
        if (Utils.isEmpty(text)) return text;
        boolean previous = text instanceof Spanned spans
                && spans.nextSpanTransition(-1, text.length(), TextStyle.class) < text.length();
        final boolean apply = changesText();
        if (!previous && !apply) return text;
        SpannableString styled = new SpannableString(text);
        if (previous) {
            for (TextStyle span : styled.getSpans(0, text.length(), TextStyle.class)) styled.removeSpan(span);
            for (BaseOpacity span : styled.getSpans(0, text.length(), BaseOpacity.class)) styled.removeSpan(span);
        }
        if (apply) {
            final int opacity = get(Field.TEXT_OPACITY);
            if (opacity != INHERIT && !(text instanceof Spanned && hasPriorityForeground(styled))) {
                // Set the row default before native character styles establish each run's foreground.
                styled.setSpan(new BaseOpacity((opacity * 255 + 5) / 10), 0, text.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE | Spanned.SPAN_PRIORITY);
            }
            styled.setSpan(new TextStyle(), 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return styled;
    }

    private static boolean hasPriorityForeground(Spanned text) {
        // Equal priorities run in insertion order. An unknown existing paint setter must keep its alpha.
        for (CharacterStyle span : text.getSpans(0, text.length(), CharacterStyle.class)) {
            if ((text.getSpanFlags(span) & Spanned.SPAN_PRIORITY) == Spanned.SPAN_PRIORITY) return true;
        }
        return false;
    }

    boolean hasNoEdge() { return get(Field.SHADOW) == NONE; }

    boolean hasOutline() { return get(Field.SHADOW) == OUTLINE; }

    static float shadowOffset(TextPaint paint) {
        return Math.max(1f, paint.getTextSize() * .065f);
    }

    static boolean isOutlinePass() { return Boolean.TRUE.equals(outlinePass.get()); }

    int foregroundColor(int nativeColor) {
        return preserveTransparency(nativeColor, resolveColor(nativeColor, get(Field.TEXT_COLOR), get(Field.TEXT_OPACITY)));
    }

    int outlineColor(int inherited) {
        int foreground = foregroundColor(inherited);
        return resolveColor(0xFF000000, get(Field.SHADOW_COLOR), INHERIT) & 0xFFFFFF
                | foreground & 0xFF000000;
    }

    /** Use the layout's own shaped and wrapped glyphs, as the native outline does. */
    public static void drawCaptionLayout(Layout layout, Canvas canvas) {
        if (!CaptionsActive.captions()) {
            layout.draw(canvas);
            return;
        }
        CharSequence text = layout.getText();
        if (text instanceof Spanned spans
                && spans.nextSpanTransition(-1, text.length(), TextStyle.class) < text.length()) {
            TextStyle[] styles = spans.getSpans(0, text.length(), TextStyle.class);
            if (styles.length == 1 && styles[0].isOutline() && canDrawOutline(spans)) {
                drawOutline(layout, canvas);
            }
        }
        layout.draw(canvas);
    }

    static void drawOutline(Layout layout, Canvas canvas) {
        TextPaint paint = layout.getPaint();
        Paint.Style style = paint.getStyle();
        Paint.Join join = paint.getStrokeJoin();
        final float width = paint.getStrokeWidth();
        outlinePass.set(true);
        try {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeWidth(Math.max(1, paint.getTextSize() / 14));
            layout.draw(canvas);
        } finally {
            paint.setStyle(style);
            paint.setStrokeJoin(join);
            paint.setStrokeWidth(width);
            outlinePass.remove();
        }
    }

    static boolean canDrawOutline(Spanned text) {
        // A paragraph background or opaque replacement would be drawn again by the outline pass.
        if (text.nextSpanTransition(-1, text.length(), LineBackgroundSpan.class) < text.length()) return false;
        for (ReplacementSpan span : text.getSpans(0, text.length(), ReplacementSpan.class)) {
            if (!(span instanceof OutlineSafe)) return false;
        }
        return true;
    }

    static int preserveTransparency(int authored, int requested) {
        final int alpha = Math.min(authored >>> 24, requested >>> 24);
        return (requested & 0xFFFFFF) | (alpha << 24);
    }

    private static final class BaseOpacity extends CharacterStyle implements UpdateAppearance {
        private final int alpha;

        BaseOpacity(int alpha) { this.alpha = alpha; }

        @Override public void updateDrawState(TextPaint paint) {
            if (paint.getStyle() == Paint.Style.FILL || isOutlinePass()) paint.setAlpha(alpha);
        }
    }

    final class TextStyle extends MetricAffectingSpan {
        @Nullable
        private final Typeface customFont = CaptionCustomFont.isImported(get(Field.FONT))
                ? CaptionCustomFont.current(get(Field.FONT)) : null;

        boolean isOutline() { return hasOutline(); }

        @Override public void updateMeasureState(@NonNull TextPaint paint) {
            if (sizeMultiplier != 1f) paint.setTextSize(paint.getTextSize() * sizeMultiplier);
            int font = get(Field.FONT);
            if (font == INHERIT) return;
            Typeface current = paint.getTypeface();
            int style = current == null ? Typeface.NORMAL : current.getStyle();
            if (CaptionCustomFont.isImported(font)) {
                if (customFont != null) {
                    // Preserve the imported font's own weight and slant as well as native emphasis.
                    if (style == Typeface.NORMAL) {
                        paint.setTypeface(customFont);
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        paint.setTypeface(Typeface.create(customFont,
                                Math.max(customFont.getWeight(), (style & Typeface.BOLD) != 0 ? BOLD_WEIGHT : MIN_WEIGHT),
                                customFont.isItalic() || (style & Typeface.ITALIC) != 0));
                    } else {
                        paint.setTypeface(Typeface.create(customFont, style));
                    }
                }
            } else {
                paint.setTypeface(Typeface.create(FONTS[font], style));
            }
        }

        @Override public void updateDrawState(TextPaint paint) {
            updateMeasureState(paint);
            if (hasOutline() && isOutlinePass()) {
                paint.bgColor = 0;
                paint.clearShadowLayer();
                paint.setColor(outlineColor(paint.getColor()));
            } else if (paint.getStyle() == Paint.Style.FILL) {
                paint.setColor(foregroundColor(paint.getColor()));
                if (paint.getAlpha() == 0 || hasNoEdge()) paint.clearShadowLayer();
                else if (!hasOutline() && get(Field.SHADOW) != INHERIT) {
                    int edge = resolveColor(0xFF000000, get(Field.SHADOW_COLOR), INHERIT);
                    final float offset = shadowOffset(paint);
                    paint.setShadowLayer(get(Field.SHADOW) == 0 ? 0.25f : offset,
                            offset, offset, (edge & 0xFFFFFF) | (paint.getAlpha() << 24));
                }
            } else if (hasNoEdge()) {
                paint.clearShadowLayer();
                paint.setAlpha(0);
            } else if (get(Field.TEXT_OPACITY) != INHERIT) {
                paint.setAlpha(Math.min(paint.getAlpha(), (get(Field.TEXT_OPACITY) * 255 + 5) / 10));
            }
        }
    }
}
