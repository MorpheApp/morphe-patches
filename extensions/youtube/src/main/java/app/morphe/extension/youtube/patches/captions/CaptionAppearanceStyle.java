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
import android.text.style.LineBackgroundSpan;
import android.text.style.MetricAffectingSpan;
import android.text.style.ReplacementSpan;

import androidx.annotation.NonNull;

import java.util.Arrays;
import java.util.StringJoiner;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.settings.Settings;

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
    private static volatile Cached single = new Cached("", DEFAULT);
    private static volatile Cached dual = single;
    private static volatile Cached secondary = single;
    private static volatile SecondaryProfile resolvedSecondary;

    private record SecondaryProfile(CaptionAppearanceStyle primary, CaptionAppearanceStyle secondary,
                                    int primarySize, int secondarySize, CaptionAppearanceStyle resolved) {}
    private final int[] values;
    private final float sizeMultiplier;

    private record Cached(String setting, CaptionAppearanceStyle style) {}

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
        if (setting.isEmpty()) return DEFAULT;
        String[] fields = setting.split(",", -1);
        if (fields.length != FIELDS.length + 1 || !fields[0].equals("1")) return DEFAULT;
        CaptionAppearanceStyle style = new CaptionAppearanceStyle();
        try {
            for (Field field : FIELDS) {
                int value = Integer.parseInt(fields[field.ordinal() + 1]);
                if (validOption(field, value)) style.values[field.ordinal()] = value;
            }
        } catch (NumberFormatException ex) {
            Logger.printDebug(() -> "Invalid caption appearance style: " + setting, ex);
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
        int[] copy = values.clone();
        copy[field.ordinal()] = value;
        return new CaptionAppearanceStyle(copy, sizeMultiplier);
    }

    private static CaptionAppearanceStyle current(boolean bilingual) {
        String setting = (bilingual ? Settings.BILINGUAL_CAPTION_STYLE : Settings.CAPTION_STYLE).get();
        Cached cached = bilingual ? dual : single;
        if (cached.setting.equals(setting)) return cached.style;
        cached = new Cached(setting, decode(setting));
        if (bilingual) dual = cached;
        else single = cached;
        return cached.style;
    }

    public static boolean isPatchIncluded() { return false; }

    static CaptionAppearanceStyle current() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !isPatchIncluded() || (Settings.CAPTION_STYLE.get().isEmpty()
                && Settings.BILINGUAL_CAPTION_STYLE.get().isEmpty())) return DEFAULT;
        return current(CaptionViewportPatch.useBilingualAppearance());
    }

    static CaptionAppearanceStyle communitySingle() {
        return current(false);
    }

    static CaptionAppearanceStyle bilingualPrimary() {
        return current(true);
    }

    static CaptionAppearanceStyle bilingualSecondary() {
        CaptionAppearanceStyle primary = bilingualPrimary();
        if (!BilingualCaptionAppearance.independent()) return primary;
        String setting = Settings.BILINGUAL_SECONDARY_CAPTION_STYLE.get();
        Cached cached = secondary;
        if (!setting.isEmpty() && !cached.setting.equals(setting)) {
            secondary = cached = new Cached(setting, decode(setting));
        }
        CaptionAppearanceStyle style = setting.isEmpty() ? primary : cached.style;
        int primarySize = Settings.BILINGUAL_CAPTION_SCALE.get();
        int secondarySize = Settings.BILINGUAL_SECONDARY_CAPTION_SCALE.get();
        SecondaryProfile resolved = resolvedSecondary;
        if (resolved != null && resolved.primary == primary && resolved.secondary == style
                && resolved.primarySize == primarySize && resolved.secondarySize == secondarySize) {
            return resolved.resolved;
        }
        CaptionAppearanceStyle result = BilingualCaptionAppearance.secondaryStyle(primary, style,
                primarySize, secondarySize);
        resolvedSecondary = new SecondaryProfile(primary, style, primarySize, secondarySize, result);
        return result;
    }

    static boolean isNativePairFrame(StableCaptionBlocks.Frame frame) {
        return frame != null && frame.nativeStyle && frame.state.nativePair != null;
    }

    static CaptionAppearanceStyle forCue(Object cue) {
        return forCue(cue, null);
    }

    static CaptionAppearanceStyle forCue(Object cue, StableCaptionBlocks.Frame frame) {
        return forCue(cue, frame, PublisherCaptionPolicy.protects(cue));
    }

    static CaptionAppearanceStyle forCue(Object cue, StableCaptionBlocks.Frame frame, boolean publisher) {
        // Authored tracks must bypass every Morphe appearance field, including independent dual styles.
        if (publisher) return DEFAULT;
        // The normal profile selection keeps independent native pair styles.
        if (BilingualCaptionAppearance.independent()) {
            if (!isNativePairFrame(frame) && cue instanceof StableCaptionBlocks.Cue nativeCue)
                frame = nativeCue.patch_getBlockFrame();
            if (isNativePairFrame(frame)) return frame.secondaryNativeCaption() ? bilingualSecondary() : bilingualPrimary();
        }
        return current();
    }

    /**
     * The RGB of a fully transparent color is not visible, such as Android's transparent blue
     * "no window" color, so raising its opacity must show black and not that RGB.
     */
    static int visibleRgb(int color) {
        return (color >>> 24) == 0 ? 0 : color & 0xFFFFFF;
    }

    static int resolveColor(int inherited, int rgb, int alphaStep) {
        int color = rgb != INHERIT ? COLORS[rgb]
                : alphaStep > 0 ? visibleRgb(inherited) : inherited & 0xFFFFFF;
        int alpha = alphaStep == INHERIT ? inherited >>> 24 : (alphaStep * 255 + 5) / 10;
        return color | (alpha << 24);
    }

    boolean overridesColor(Field color, Field opacity) {
        return get(color) != INHERIT || get(opacity) != INHERIT;
    }

    int color(int inherited, Field color, Field opacity) {
        return resolveColor(inherited, get(color), get(opacity));
    }

    int lineColor(int inherited) { return color(inherited, Field.LINE_COLOR, Field.LINE_OPACITY); }
    int windowColor(int inherited) { return color(inherited, Field.WINDOW_COLOR, Field.WINDOW_OPACITY); }

    /** An explicit Morphe edge replaces the base edge on ordinary captions. */
    boolean hasShadowOverride() { return get(Field.SHADOW) != INHERIT; }

    int foregroundColor(int inherited) {
        return color(inherited, Field.TEXT_COLOR, Field.TEXT_OPACITY);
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
        if (!previous && !changesText()) return text;
        SpannableString styled = new SpannableString(text);
        if (previous) {
            for (TextStyle span : styled.getSpans(0, text.length(), TextStyle.class)) styled.removeSpan(span);
        }
        if (changesText()) styled.setSpan(new TextStyle(), 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return styled;
    }

    boolean hasNoEdge() { return get(Field.SHADOW) == NONE; }

    boolean hasOutline() { return get(Field.SHADOW) == OUTLINE; }

    static boolean isOutlinePass() { return Boolean.TRUE.equals(outlinePass.get()); }

    int outlineColor(int inherited) {
        int foreground = foregroundColor(inherited);
        return resolveColor(0xFF000000, get(Field.SHADOW_COLOR), INHERIT) & 0xFFFFFF
                | foreground & 0xFF000000;
    }

    /** Use the layout's own shaped and wrapped glyphs, as the native outline does. */
    public static void drawCaptionLayout(Layout layout, Canvas canvas) {
        CharSequence text = layout.getText();
        if (text instanceof Spanned spans
                && spans.nextSpanTransition(-1, text.length(), TextStyle.class) < text.length()) {
            TextStyle[] styles = spans.getSpans(0, text.length(), TextStyle.class);
            if (styles.length == 1 && styles[0].isOutline() && canDrawOutline(spans)) {
                TextPaint paint = layout.getPaint();
                Paint.Style style = paint.getStyle();
                Paint.Join join = paint.getStrokeJoin();
                float width = paint.getStrokeWidth();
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
        }
        layout.draw(canvas);
    }

    static boolean canDrawOutline(Spanned text) {
        // A paragraph background or opaque replacement would be drawn again by the outline pass.
        if (text.nextSpanTransition(-1, text.length(), LineBackgroundSpan.class) < text.length()) return false;
        for (ReplacementSpan span : text.getSpans(0, text.length(), ReplacementSpan.class)) {
            if (!(span instanceof NativeCaptionRuby.RubySpan)
                    && !(span instanceof NativeCaptionFormatting.LegacyOutline)
                    && !(span instanceof NativeCaptionFormatting.RichOutline)) return false;
        }
        return true;
    }

    final class TextStyle extends MetricAffectingSpan {
        boolean isOutline() { return hasOutline(); }

        @Override public void updateMeasureState(@NonNull TextPaint paint) {
            if (sizeMultiplier != 1f) paint.setTextSize(paint.getTextSize() * sizeMultiplier);
            int font = get(Field.FONT);
            if (font == INHERIT) return;
            Typeface current = paint.getTypeface();
            int style = current == null ? Typeface.NORMAL : current.getStyle();
            if (CaptionCustomFont.isImported(font)) {
                Typeface customFont = CaptionCustomFont.current(font);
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
                    float offset = Math.max(1f, paint.getTextSize() * 0.065f);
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
