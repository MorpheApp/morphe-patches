/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5735
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.EmbossMaskFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.Layout;
import android.provider.Settings;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextDirectionHeuristics;
import android.text.TextPaint;
import android.text.style.CharacterStyle;
import android.text.style.ForegroundColorSpan;
import android.text.style.MetricAffectingSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.ReplacementSpan;
import android.text.style.UnderlineSpan;
import android.text.style.UpdateAppearance;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.CaptioningManager;

import androidx.annotation.Nullable;

import org.xml.sax.Attributes;

import java.text.BreakIterator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.WeakHashMap;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.captions.CaptionAppearanceStyle.Field;

/** Style fields carried by YouTube's native caption cue and window. */
@SuppressWarnings("unused")
public final class NativeCaptionFormatting {
    private NativeCaptionFormatting() {}

    public interface Cue {
        @Nullable Style patch_getCaptionStyle();
        boolean patch_hasSameWindowRowPlacement(Object other);
        boolean patch_hasPublisherPlacement();
        int patch_getPublisherAnchor();
        int patch_getPublisherHorizontalPercent();
    }

    public interface Style {
        @Nullable Integer patch_getLineColor();
        @Nullable Integer patch_getLineOpacity();
        @Nullable WindowStyle patch_getPublisherWindowStyle();
    }

    public interface Window {
        @Nullable Object patch_getStyledCue();
        int patch_getUserLineColor();
        int patch_getUserWindowColor();
        void patch_setUserWindowColor(int color);
    }

    /** Alternate window view that does not apply the authored row background itself. */
    public interface AlternateWindow extends Window {
        int patch_resolvedLineBackground();
    }

    public interface Pen {
        int patch_getRubyPart();
        int patch_getHorizontalGroup();
        boolean patch_isBold();
        boolean patch_isUnderlined();
        int patch_getFontFamily();
        int patch_getCaptionSize();
        int patch_getScriptOffset();
        int patch_getLegacyForegroundOpacity();
        int patch_getPenEdge();
        String patch_getPenEdgeColor();
        int patch_getForegroundOpacity();
        @Nullable SegmentBackground patch_getSegmentBackground();
    }

    /** Read only from the native outline class resolved by the Legacy outline factory. */
    public interface RichOutline {
        @Nullable Integer patch_getOutlineForeground();
        int patch_getOutlineColor();
    }

    private static final class Fonts {
        private static final Typeface[] families = new Typeface[8];
        private static final Typeface DEFAULT = Typeface.create("sans-serif", Typeface.NORMAL);
    }

    @Nullable
    private static Style style(@Nullable Object cue) {
        return cue instanceof Cue nativeCue ? nativeCue.patch_getCaptionStyle() : null;
    }

    @Nullable
    private static Integer color(@Nullable Style style) {
        return style == null ? null : style.patch_getLineColor();
    }

    @Nullable
    private static Integer opacity(@Nullable Style style) {
        return style == null ? null : style.patch_getLineOpacity();
    }

    @Nullable
    private static WindowStyle windowStyle(@Nullable Style style) {
        return style == null ? null : style.patch_getPublisherWindowStyle();
    }

    /** Appearance of each window when it was last bound. Native windows are bound on the main thread. */
    private static final WeakHashMap<Object, CaptionAppearanceStyle> WINDOW_APPEARANCE = new WeakHashMap<>();

    /** If the cue has authored placement, backgrounds or window style. */
    static boolean hasPublisherStyle(Object cue) {
        Style style = style(cue);
        return hasPublisherPlacement(cue) || color(style) != null || opacity(style) != null
                || hasSegmentBackgrounds(cue) || hasVisibleWindowStyle(cue);
    }

    private static boolean hasVisibleWindowStyle(Object cue) {
        WindowStyle style = windowStyle(style(cue));
        return style != null && (style.border == 1 || (style.fillOpacity == null
                ? style.fillColor != null : style.fillOpacity > 0));
    }

    private static boolean hasPublisherPlacement(Object cue) {
        return cue instanceof Cue nativeCue && nativeCue.patch_hasPublisherPlacement();
    }

    /**
     * Injection point.
     */
    public static boolean readPublisherPlacement(Attributes attributes, boolean inherited) {
        if (TranslatedCaptionPensPatch.isParsedAutomatic()) return false;
        return inherited || value(attributes, "ap", 8, null) != null
                || value(attributes, "ah", 100, null) != null
                || value(attributes, "av", 100, null) != null;
    }

    /**
     * Injection point.
     *
     * <p>Matching text can be redrawn with a different authored background.
     */
    public static boolean canReuseCue(boolean sameText, Object view, Object nextCue) {
        if (!sameText || !(view instanceof Window window)) return sameText;
        if (!CaptionAppearanceStyle.forCue(nextCue).equals(
                WINDOW_APPEARANCE.getOrDefault(view, CaptionAppearanceStyle.DEFAULT))) return false;
        Object previousCue = window.patch_getStyledCue();
        if (previousCue == nextCue) return true;
        if (hasPublisherPlacement(previousCue) != hasPublisherPlacement(nextCue)) return false;
        // The presenter uses the new cue for outer positioning, but the bound window
        // still reads its own cue for horizontal row alignment and scrolling.
        if (nextCue instanceof Cue next && !next.patch_hasSameWindowRowPlacement(previousCue)) return false;
        if (previousCue instanceof StableCaptionBlocks.Cue previousText
                && nextCue instanceof StableCaptionBlocks.Cue nextText) {
            CharSequence previousFull = previousText.patch_getOriginalCaptionFull();
            CharSequence nextFull = nextText.patch_getOriginalCaptionFull();
            // YouTube exposes the currently visible prefix and the complete text used for
            // measurement separately. The presenter only compares the visible prefix.
            if ((hasPendingCaptionText(previousText, previousFull)
                    || hasPendingCaptionText(nextText, nextFull))
                    && !Objects.equals(previousFull, nextFull)) return false;
        }
        Style previous = style(previousCue);
        Style next = style(nextCue);
        WindowStyle nextWindow = windowStyle(next);
        // A distinct vertical cue can have different packed ranges even with identical text.
        if (nextWindow != null && nextWindow.directionalDrawing()) return false;
        return previous == next || (Objects.equals(color(previous), color(next))
                && Objects.equals(opacity(previous), opacity(next))
                && Objects.equals(windowStyle(previous), nextWindow));
    }

    private static boolean hasPendingCaptionText(StableCaptionBlocks.Cue cue, @Nullable CharSequence full) {
        CharSequence visible = cue.patch_getOriginalCaptionVisible();
        return visible != null && full != null && full.length() > visible.length();
    }

    /**
     * Injection point.
     *
     * <p>Same precedence as the stock SubtitleWindowView row background.
     */
    public static int resolveLineBackground(int userColor, @Nullable Object cue) {
        Style style = style(cue);
        Integer color = color(style);
        int nativeColor;
        if (color != null) nativeColor = color;
        else {
            Integer opacity = opacity(style);
            nativeColor = opacity == null ? userColor : (userColor & 0xFFFFFF) | (opacity << 24);
        }
        CaptionAppearanceStyle appearance = CaptionAppearanceStyle.forCue(cue);
        if (!appearance.overridesColor(Field.LINE_COLOR, Field.LINE_OPACITY)) return nativeColor;
        if (hasUserBackgroundPreference(Utils.getContext(), true)) return userColor;
        // The shared row draw hook paints the per-run backgrounds of this cue.
        return hasSegmentBackgrounds(cue) ? Color.TRANSPARENT : appearance.lineColor(nativeColor);
    }

    /**
     * Injection point.
     */
    public static void refreshLineBackground(ViewGroup view) {
        int color = ((AlternateWindow) view).patch_resolvedLineBackground();
        for (int i = 0, count = view.getChildCount(); i < count; i++) {
            view.getChildAt(i).setBackgroundColor(color);
        }
        view.invalidate();
    }

    /**
     * Injection point.
     */
    public static void appendLegacyEmphasis(StringBuilder tags, Object source, boolean closing) {
        Pen pen = (Pen) source;
        int family = pen.patch_getFontFamily();
        int offset = pen.patch_getScriptOffset();
        int edge = pen.patch_getPenEdge();
        Integer parsedEdgeColor = edge > 0 && edge <= 5 ? parseColor(pen.patch_getPenEdgeColor()) : null;
        int edgeColor = parsedEdgeColor == null ? 0 : parsedEdgeColor;
        edge = parsedEdgeColor == null ? 0 : Math.min(edge, 4);
        int ruby = pen.patch_getRubyPart();
        if (!NativeCaptionRuby.isPart(ruby) || TranslatedCaptionPensPatch.isAutoTranslated()) ruby = 0;
        var style = new LegacyCaptionPen.Style(pen.patch_getSegmentBackground(),
                pen.patch_getLegacyForegroundOpacity() - 1, supportsFont(family) ? family : 0,
                offset == 0 || offset == 2 ? offset : 1, edge, edgeColor, ruby,
                TranslatedCaptionPensPatch.isAutoTranslated() ? 0 : pen.patch_getHorizontalGroup(),
                pen.patch_getCaptionSize() < 0 ? 100 : pen.patch_getCaptionSize());
        String emphasis = legacyEmphasis(pen.patch_isBold(), pen.patch_isUnderlined(), closing);
        if (!closing) tags.append(emphasis);
        if (!style.isDefault()) tags.append(closing ? "</" : "<").append(LegacyCaptionPen.tag(style)).append('>');
        if (closing) tags.append(emphasis);
    }

    static String legacyEmphasis(boolean bold, boolean underline, boolean closing) {
        if (closing) return underline ? (bold ? "</u></b>" : "</u>") : (bold ? "</b>" : "");
        return bold ? (underline ? "<b><u>" : "<b>") : (underline ? "<u>" : "");
    }

    @Nullable
    private static Integer parseColor(@Nullable String color) {
        if (color == null || color.isEmpty()) return null;
        try {
            return Color.parseColor(color);
        } catch (IllegalArgumentException ex) {
            Logger.printDebug(() -> "Invalid caption color: " + color, ex);
            return null;
        }
    }

    /**
     * Injection point.
     */
    public static void applyPen(SpannableStringBuilder text, Object source) {
        if (text.length() == 0 || !(source instanceof Pen pen)
                || (TranslatedCaptionPensPatch.isAutoTranslated()
                    && !TranslatedCaptionPensPatch.preservesPublisherPens())) return;
        SegmentBackground background = pen.patch_getSegmentBackground();
        if (background != null) {
            // Each occurrence needs its own span when the parser appends multiple segments.
            text.setSpan(new SegmentBackground(background.rgb, background.opacity), 0, text.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        NativeCaptionRuby.markPart(text, 0, text.length(), pen.patch_getRubyPart());
        if (!TranslatedCaptionPensPatch.isAutoTranslated()) {
            NativeCaptionDirection.markPacked(text, 0, text.length(), pen.patch_getHorizontalGroup());
        }
        applyFont(text, 0, text.length(), pen.patch_getFontFamily());
        int edge = pen.patch_getPenEdge();
        int opacity = pen.patch_getForegroundOpacity();
        if (edge == 4) {
            text.setSpan(new RichSoftShadow(opacity == 0), 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        // Keep the native user edge if the authored color is invalid.
        Integer edgeColor = (edge == 1 || edge == 2) && opacity > 0
                ? parseColor(pen.patch_getPenEdgeColor()) : null;
        if (edgeColor != null) {
            text.setSpan(new AuthorEdge(edge, edgeColor, Math.min(255, opacity)),
                    0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    private static final Pattern OUTLINE_WORDS = Pattern.compile("\\S+");
    private static final Pattern HEX_COLOR = Pattern.compile("[0-9a-fA-F]{6}");
    private static final Pattern NUMBER = Pattern.compile("\\d{1,10}");

    static void applyLegacyPen(Spannable text, int start, int end, LegacyCaptionPen.Style style) {
        int flags = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE;
        NativeCaptionRuby.markPart(text, start, end, style.ruby());
        NativeCaptionDirection.markPacked(text, start, end, style.horizontalGroup());
        if (style.background() != null) text.setSpan(style.background(), start, end, flags);
        if (style.opacity() >= 0) text.setSpan(new LegacyOpacity(style.opacity()), start, end, flags);
        // Android's script spans read the current paint ascent to place the baseline.
        if (style.size() != 100) {
            text.setSpan(new LegacySize(style.size()), start, end, flags);
        }
        TranslatedCaptionPensPatch.applyScriptOffsetToRange(text, start, end, style.offset());
        applyFont(text, start, end, style.font());
        if (style.opacity() == 0 || style.edge() == 0) return;
        int opacity = style.opacity() < 0 ? 255 : style.opacity();
        if (style.edge() == 3) {
            if (style.ruby() == 1 || style.ruby() == 4 || style.ruby() == 5) {
                // Ruby delimiters are not word boundaries in the native fallback text.
                // Wait for a validated group before applying its authored outline.
                text.setSpan(new LegacyRubyOutline(style.edgeColor(), opacity), start, end, flags);
            }
            applyLegacyOutline(text, start, end, style.edgeColor(), opacity);
        } else {
            text.setSpan(new LegacyEdge(style.edge(), style.edgeColor(), opacity), start, end, flags);
        }
    }

    static CharSequence resolveLegacyRubyOutline(CharSequence content) {
        if (!(content instanceof Spanned spans)) return content;
        var outlines = spans.getSpans(0, content.length(), LegacyRubyOutline.class);
        if (outlines.length == 0) return content;
        SpannableString result = new SpannableString(content);
        for (LegacyRubyOutline outline : outlines) {
            int start = spans.getSpanStart(outline);
            int end = spans.getSpanEnd(outline);
            result.removeSpan(outline);
            applyLegacyOutline(result, start, end, outline.color, outline.opacity);
        }
        return result;
    }

    private static void applyLegacyOutline(Spannable text, int start, int end, int edgeColor, int opacity) {
        int alpha = Color.alpha(edgeColor) * opacity / 255;
        int color = (edgeColor & 0xFFFFFF) | (alpha << 24);
        var words = OUTLINE_WORDS.matcher(text).region(start, end);
        BreakIterator lineBreaks = BreakIterator.getLineInstance(Locale.ROOT);
        while (words.find()) {
            int wordEnd = words.end();
            int wordStart = legacyOutlineWordStart(text, words.start(), wordEnd);
            // Replacing only part of a word can change shaping and wrapping.
            if (wordStart == wordEnd || !isWholeLegacyOutlineWord(text, wordStart, wordEnd, lineBreaks)
                    || text.nextSpanTransition(wordStart, wordEnd, MetricAffectingSpan.class) < wordEnd
                    || text.getSpans(wordStart, wordEnd, ReplacementSpan.class).length != 0
                    || text.getSpans(wordStart, wordEnd, UnderlineSpan.class).length != 0) continue;
            var colors = text.getSpans(wordStart, wordEnd, ForegroundColorSpan.class);
            Integer foreground = null;
            if (colors.length != 0) {
                foreground = colors[0].getForegroundColor();
                if (!hasUniformLegacyForeground(text, wordStart, wordEnd, foreground)) continue;
            }
            var outline = newNativeOutline(null, color);
            if (outline != null) {
                text.setSpan(new LegacyOutline(outline, foreground, opacity),
                        wordStart, wordEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
    }

    static int legacyOutlineWordStart(CharSequence text, int start, int end) {
        // Keep authored zero-width line breaks outside the replacement span.
        while (start < end && text.charAt(start) == '\u200b') start++;
        return start;
    }

    static boolean isWholeLegacyOutlineWord(CharSequence text, int start, int end, BreakIterator lineBreaks) {
        if (start > 0 && text.charAt(start - 1) != '\u200b'
                && !Character.isWhitespace(text.charAt(start - 1))) return false;
        if (end < text.length() && !Character.isWhitespace(text.charAt(end))) return false;
        // The stock outline measures and draws a replacement as one run without bidi context.
        for (int i = start; i < end; ) {
            int codePoint = Character.codePointAt(text, i);
            switch (Character.getDirectionality(codePoint)) {
                case Character.DIRECTIONALITY_RIGHT_TO_LEFT,
                     Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC,
                     Character.DIRECTIONALITY_ARABIC_NUMBER,
                     Character.DIRECTIONALITY_RIGHT_TO_LEFT_EMBEDDING,
                     Character.DIRECTIONALITY_RIGHT_TO_LEFT_OVERRIDE,
                     Character.DIRECTIONALITY_RIGHT_TO_LEFT_ISOLATE,
                     Character.DIRECTIONALITY_FIRST_STRONG_ISOLATE -> { return false; }
            }
            i += Character.charCount(codePoint);
        }
        // A replacement must not hide ordinary break opportunities, such as between CJK glyphs.
        lineBreaks.setText(text.subSequence(start, end).toString());
        return lineBreaks.next() == end - start;
    }

    private static boolean hasUniformLegacyForeground(Spanned text, int start, int end, int color) {
        // The HTML decoders can emit a separate foreground span for each timed piece.
        // An uncovered piece uses the native foreground and cannot be assumed to match.
        for (int i = start; i < end; ) {
            int next = text.nextSpanTransition(i, end, ForegroundColorSpan.class);
            var colors = text.getSpans(i, next, ForegroundColorSpan.class);
            if (colors.length == 0 || colors[colors.length - 1].getForegroundColor() != color) return false;
            i = next;
        }
        return true;
    }

    private static boolean supportsFont(int family) {
        return family > 0 && family <= 7 && family != 4;
    }

    private static void applyFont(Spannable text, int start, int end, int family) {
        if (!supportsFont(family)) return;
        Typeface font = font(family);
        if (font != null) text.setSpan(new AuthorFont(font), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    /** Filled by the bytecode patch with the same outline span used by Rich captions. */
    @Nullable
    private static ReplacementSpan newNativeOutline(@Nullable Integer foreground, int color) {
        return null;
    }

    private interface LegacyEffect {}

    private record LegacyRubyOutline(int color, int opacity) implements LegacyEffect {}

    static final class LegacyOutline extends ReplacementSpan implements LegacyEffect {
        private final ReplacementSpan nativeOutline;
        @Nullable private final Integer foreground;
        private final int opacity;

        LegacyOutline(ReplacementSpan nativeOutline, @Nullable Integer foreground, int opacity) {
            this.nativeOutline = nativeOutline;
            this.foreground = foreground;
            this.opacity = opacity;
        }

        @Override
        public int getSize(Paint paint, CharSequence text, int start, int end, @Nullable Paint.FontMetricsInt metrics) {
            return nativeOutline.getSize(paint, text, start, end, metrics);
        }

        @Override
        public void draw(Canvas canvas, CharSequence text, int start, int end, float x, int top, int y,
                         int bottom, Paint paint) {
            int savedColor = paint.getColor();
            int color = foreground == null ? savedColor : foreground;
            int alpha = Math.min(Color.alpha(color), opacity);
            if (alpha == 0) return;
            paint.setColor((color & 0xFFFFFF) | (alpha << 24));
            try {
                // TextLine applies the metric spans to TextPaint but passes the unshifted
                // baseline to replacement spans. Android already accounts for the shift in layout.
                int baseline = paint instanceof TextPaint textPaint ? y + textPaint.baselineShift : y;
                nativeOutline.draw(canvas, text, start, end, x, top, baseline, bottom, paint);
            } finally {
                paint.setColor(savedColor);
            }
        }
    }

    static float legacySizeScale(int size) {
        // Match the stock Rich parser, including its sub-100 scale.
        return size < 100 ? size / 100.0f : 1.0f + ((size - 100) / 100.0f) * 0.25f;
    }

    static final class LegacySize extends RelativeSizeSpan {
        LegacySize(int size) {
            super(legacySizeScale(size));
        }

        // Native presenters compare spans when deciding whether a window still fits its cue.
        @Override public boolean equals(Object other) {
            return other instanceof LegacySize span && getSizeChange() == span.getSizeChange();
        }

        @Override public int hashCode() {
            return Float.floatToIntBits(getSizeChange());
        }
    }

    private static final class LegacyOpacity extends CharacterStyle implements UpdateAppearance {
        private final int opacity;

        LegacyOpacity(int opacity) {
            this.opacity = opacity;
        }

        @Override
        public void updateDrawState(TextPaint paint) {
            int alpha = Math.min(paint.getAlpha(), opacity);
            paint.setAlpha(alpha);
            if (alpha == 0) paint.clearShadowLayer();
        }
    }

    /**
     * Injection point.
     */
    public static int readLegacyForegroundOpacity(Attributes attrs) {
        return value(attrs, "fo", 255, -1) + 1;
    }

    public record SegmentBackground(int rgb, int opacity) {
        int resolve(int userColor) {
            int color = rgb < 0 ? userColor & 0xFFFFFF : rgb;
            return color | ((opacity < 0 ? 255 : opacity) << 24);
        }
    }

    /**
     * Injection point.
     */
    public static int readHorizontalGroup(Attributes attrs, int inherited) {
        return value(attrs, "hg", 1, inherited);
    }

    /**
     * Injection point.
     */
    public static int readRubyPart(Attributes attrs, int inherited) {
        // SRV3 documents alternate roles for the same above/below annotations.
        int role = value(attrs, "rb", 7, inherited);
        return switch (role) {
            case 6 -> 4;
            case 7 -> 5;
            default -> role;
        };
    }

    /**
     * Injection point.
     */
    @Nullable
    public static SegmentBackground readSegmentBackground(Attributes attrs, @Nullable SegmentBackground inherited) {
        String raw = attrs.getValue("bc");
        int rgb = -1;
        if (raw != null) {
            String hex = raw.startsWith("#") ? raw.substring(1) : raw;
            // An invalid color keeps the inherited color.
            if (HEX_COLOR.matcher(hex).matches()) rgb = Integer.parseInt(hex, 16);
        }
        Integer opacity = value(attrs, "bo", 255, null);
        if (rgb < 0 && opacity == null) return inherited;
        return new SegmentBackground(rgb >= 0 || inherited == null ? rgb : inherited.rgb,
                opacity != null ? opacity : inherited == null ? -1 : inherited.opacity);
    }

    private static boolean hasSegmentBackgrounds(@Nullable Object cue) {
        return cue instanceof StableCaptionBlocks.Cue nativeCue
                && hasSegmentBackgrounds(nativeCue.patch_getOriginalCaptionFull());
    }

    private static boolean hasSegmentBackgrounds(@Nullable CharSequence text) {
        return text instanceof Spanned spans
                && spans.nextSpanTransition(-1, spans.length(), SegmentBackground.class) < spans.length();
    }

    /**
     * Injection point.
     *
     * <p>Draws authored backgrounds before both native text passes. The return value is the alpha
     * for the stock row draw when it still needs to run.
     */
    public static int drawSegmentBackgrounds(View row, Canvas canvas, Layout layout, Path rowPath, Paint paint) {
        if (!(row.getParent() instanceof Window window)) return paint.getAlpha();
        CharSequence text = layout.getText();
        boolean styled = hasSegmentBackgrounds(text);
        boolean segmented = styled || hasSegmentBackgrounds(window.patch_getStyledCue());
        CaptionAppearanceStyle appearance = CaptionAppearanceStyle.forCue(window.patch_getStyledCue());
        boolean override = appearance.overridesColor(Field.LINE_COLOR, Field.LINE_OPACITY)
                && !hasUserBackgroundPreference(row.getContext(), true);
        if (!segmented && (!override || window instanceof AlternateWindow)) return paint.getAlpha();

        int userColor = window.patch_getUserLineColor();
        int original = paint.getColor();
        if (!styled || hasUserBackgroundPreference(row.getContext(), true)) {
            int base = segmented ? userColor : original;
            drawRowBackground(canvas, rowPath, paint, override ? appearance.lineColor(base) : base);
        } else {
            Spanned spans = (Spanned) text;
            int length = spans.length();
            int firstEnd = spans.nextSpanTransition(0, length, SegmentBackground.class);
            int firstColor = backgroundAt(spans, 0, firstEnd, userColor, appearance);
            int start = firstEnd;
            while (start < length) {
                int end = spans.nextSpanTransition(start, length, SegmentBackground.class);
                if (backgroundAt(spans, start, end, userColor, appearance) != firstColor) break;
                start = end;
            }
            if (start == length) {
                drawRowBackground(canvas, rowPath, paint, firstColor);
            } else {
                int save = canvas.save();
                boolean antialias = paint.isAntiAlias();
                if (((StableCaptionBlocks.Row) row).patch_usesCaptionRowPadding()) {
                    canvas.translate(row.getPaddingLeft(), 0);
                }
                // Android selection geometry follows the shaped runs, including bidi and wrapping.
                Path selection = new Path();
                paint.setAntiAlias(false);
                for (start = 0; start < length;) {
                    int end = spans.nextSpanTransition(start, length, SegmentBackground.class);
                    int color = backgroundAt(spans, start, end, userColor, appearance);
                    if (Color.alpha(color) != 0) {
                        paint.setColor(color);
                        drawBackgroundRange(canvas, layout, selection, paint, start, end);
                    }
                    start = end;
                }
                paint.setAntiAlias(antialias);
                canvas.restoreToCount(save);
            }
        }
        paint.setColor(original);
        return 0;
    }

    private static int backgroundAt(Spanned text, int start, int end, int defaultColor,
                                    CaptionAppearanceStyle appearance) {
        SegmentBackground[] backgrounds = text.getSpans(start, end, SegmentBackground.class);
        return appearance.lineColor(backgrounds.length == 0 ? defaultColor : backgrounds[0].resolve(defaultColor));
    }

    private static void drawRowBackground(Canvas canvas, Path path, Paint paint, int color) {
        if (Color.alpha(color) == 0) return;
        paint.setColor(color);
        canvas.drawPath(path, paint);
    }

    private static void drawBackgroundRange(Canvas canvas, Layout layout, Path selection, Paint paint,
                                            int start, int end) {
        for (int line = layout.getLineForOffset(start); start < end; line++) {
            int next = Math.min(end, layout.getLineEnd(line));
            int visibleEnd = Math.min(next, layout.getLineVisibleEnd(line));
            if (start < visibleEnd) {
                layout.getSelectionPath(start, visibleEnd, selection);
                int save = canvas.save();
                // A selection that ends at a soft wrap can extend into the following line.
                canvas.clipRect(layout.getLineLeft(line), layout.getLineTop(line),
                        layout.getLineRight(line), layout.getLineBottom(line));
                canvas.drawPath(selection, paint);
                canvas.restoreToCount(save);
            }
            start = next;
        }
    }

    @Nullable
    private static synchronized Typeface font(int id) {
        if (Fonts.families[id] == null) {
            Context context = Utils.getContext();
            if (context == null) return null;
            try {
                Fonts.families[id] = switch (id) {
                    case 1 -> Typeface.createFromAsset(context.getAssets(), "fonts/MonoSerif-Regular.ttf");
                    case 2 -> Typeface.create("serif", Typeface.NORMAL);
                    case 3 -> Typeface.create("monospace", Typeface.NORMAL);
                    case 5 -> Typeface.createFromAsset(context.getAssets(), "fonts/ComingSoon-Regular.ttf");
                    case 6 -> Typeface.createFromAsset(context.getAssets(), "fonts/DancingScript-Regular.ttf");
                    case 7 -> Typeface.createFromAsset(context.getAssets(), "fonts/CarroisGothicSC-Regular.ttf");
                    default -> Fonts.DEFAULT;
                };
            } catch (RuntimeException ex) {
                // A missing optional asset should not affect cue parsing.
                Logger.printException(() -> "Caption font " + id + " failure", ex);
                Fonts.families[id] = Fonts.DEFAULT;
            }
        }
        return Fonts.families[id];
    }

    private static final class AuthorFont extends MetricAffectingSpan {
        private final Typeface font;

        AuthorFont(Typeface font) {
            this.font = font;
        }

        @Override public void updateDrawState(TextPaint paint) {
            updateMeasureState(paint);
        }

        @Override public void updateMeasureState(TextPaint paint) {
            Typeface current = paint.getTypeface();
            // The native row carries the currently selected user family. Keep a custom family.
            if (current != null) {
                Typeface base = Typeface.create(current, Typeface.NORMAL);
                if (!base.equals(Fonts.DEFAULT) && !base.equals(Typeface.DEFAULT)) return;
            }
            int style = current == null ? Typeface.NORMAL : current.getStyle();
            Typeface chosen = Typeface.create(font, style);
            int missing = style & ~chosen.getStyle();
            if ((missing & Typeface.BOLD) != 0) paint.setFakeBoldText(true);
            if ((missing & Typeface.ITALIC) != 0) paint.setTextSkewX(-0.25f);
            paint.setTypeface(chosen);
        }
    }

    private static class AuthorEdge extends CharacterStyle implements UpdateAppearance {
        private static final EmbossMaskFilter bevel = new EmbossMaskFilter(
                new float[]{1, 1, 1}, 0.18f, 9, 2);
        private final int type;
        private final int color;
        private final int opacity;

        AuthorEdge(int type, int color, int opacity) {
            this.type = type;
            this.color = color;
            this.opacity = opacity;
        }

        @Override public void updateDrawState(TextPaint paint) {
            if (paint.getStyle() != android.graphics.Paint.Style.FILL
                    || paint.getMaskFilter() != null
                    || (Build.VERSION.SDK_INT >= 29 && paint.getShadowLayerRadius() > 0)) return;
            if (type == 2) paint.setMaskFilter(bevel);
            float offset = type == 4 ? paint.getTextSize() * 0.0625f
                    : Math.max(1f, paint.getTextSize() * 0.065f);
            // A zero radius disables Android's shadow layer.
            int alpha = (Color.alpha(color) * Math.min(opacity, paint.getAlpha())) / 255;
            paint.setShadowLayer(type == 4 ? offset : 0.25f, offset, offset, (color & 0xFFFFFF) | (alpha << 24));
        }
    }

    private record RichSoftShadow(boolean transparent) {}

    private static final class ClearAuthoredShadow extends CharacterStyle implements UpdateAppearance {
        @Override public void updateDrawState(TextPaint paint) {
            paint.clearShadowLayer();
        }
    }

    private static final class LegacyEdge extends AuthorEdge implements LegacyEffect {
        LegacyEdge(int type, int color, int opacity) {
            super(type, color, opacity);
        }
    }

    public record WindowStyle(int alignment, boolean rtl, @Nullable Integer fillColor,
                              @Nullable Integer fillOpacity, int border, @Nullable Integer borderColor,
                              int printDirection, int scrollDirection, boolean directionalDrawing) {
        public WindowStyle(int alignment, boolean rtl, @Nullable Integer fillColor,
                           @Nullable Integer fillOpacity, int border, @Nullable Integer borderColor) {
            this(alignment, rtl, fillColor, fillOpacity, border, borderColor, rtl ? 1 : 0, 0, false);
        }

        boolean paintsWindow() {
            return fillColor != null || fillOpacity != null || border > 0;
        }
    }

    /**
     * Injection point.
     */
    @Nullable
    public static WindowStyle readWindowStyle(Attributes attrs, @Nullable WindowStyle inherited) {
        // Window attributes belong to the delivered cue and do not map source words to target words.
        int alignment = value(attrs, "ju", 2, inherited == null ? -1 : inherited.alignment);
        int printDirection = value(attrs, "pd", 3, inherited == null ? 0 : inherited.printDirection);
        int scrollDirection = value(attrs, "sd", 3, inherited == null ? 0 : inherited.scrollDirection);
        Integer fill = value(attrs, "wfc", 0xFFFFFF, inherited == null ? null : inherited.fillColor);
        Integer alpha = value(attrs, "wfo", 255, inherited == null ? null : inherited.fillOpacity);
        int border = value(attrs, "wbt", Integer.MAX_VALUE, inherited == null ? 0 : inherited.border) == 1 ? 1 : 0;
        Integer borderColor = value(attrs, "wbc", 0xFFFFFF, inherited == null ? null : inherited.borderColor);
        if (alignment < 0 && printDirection == 0 && scrollDirection == 0
                && fill == null && alpha == null && border == 0) return null;
        return new WindowStyle(alignment, printDirection == 1, fill, alpha, border, borderColor,
                printDirection, scrollDirection,
                printDirection >= 2 && !TranslatedCaptionPensPatch.isAutoTranslated());
    }

    @Nullable
    private static Integer value(Attributes attrs, String name, int max, @Nullable Integer fallback) {
        String raw = attrs.getValue(name);
        if (raw == null || !NUMBER.matcher(raw).matches()) return fallback;
        long value = Long.parseLong(raw);
        return value <= max ? Integer.valueOf((int) value) : fallback;
    }

    /**
     * Injection point.
     */
    public static int rowAlignment(@Nullable WindowStyle style) {
        return style == null ? 0 : switch (style.alignment) {
            case 0 -> 1;
            case 1 -> 3;
            case 2 -> 2;
            default -> 0;
        };
    }

    /**
     * Injection point.
     */
    public static int alternateRowAnchor(@Nullable Object cue, int anchor) {
        return switch (rowAlignment(windowStyle(style(cue)))) {
            case 1 -> (anchor & ~7) | 1;
            case 2 -> (anchor & ~7) | 2;
            case 3 -> (anchor & ~7) | 4;
            default -> anchor;
        };
    }

    /**
     * Injection point.
     */
    public static void applyWindowCue(ViewGroup view, List<CharSequence> visible, List<CharSequence> full) {
        Window window = (Window) view;
        CaptionAppearanceStyle appearance = CaptionAppearanceStyle.forCue(window.patch_getStyledCue());
        if (appearance.equals(CaptionAppearanceStyle.DEFAULT)) WINDOW_APPEARANCE.remove(view);
        else WINDOW_APPEARANCE.put(view, appearance);
        WindowStyle style = windowStyle(style(window.patch_getStyledCue()));
        if (style != null && (style.alignment >= 0 || style.rtl)) {
            markLines(visible, style);
            markLines(full, style);
        }
        NativeCaptionDirection.markSingleRow(view, visible, full, style);
        var frame = window.patch_getStyledCue() instanceof StableCaptionBlocks.Cue cue
                ? cue.patch_getBlockFrame() : null;
        if (BilingualCaptionAppearance.independent() && frame != null && frame.nativeStyle
                && frame.state.nativePair != null) {
            markLines(visible, frame);
            markLines(full, frame);
        }
        if ((style != null && style.paintsWindow()) || view.getBackground() instanceof AuthorWindowBackground
                || appearance.overridesColor(Field.WINDOW_COLOR, Field.WINDOW_OPACITY)) {
            view.setBackgroundColor(window.patch_getUserWindowColor());
        }
    }

    /**
     * Injection point.
     *
     * <p>Android caption preferences take precedence over the authored edge and foreground.
     */
    public static CharSequence prepareRowText(View row, CharSequence text, int userEdge) {
        Context context = row.getContext();
        CaptionAppearanceStyle appearance;
        StableCaptionBlocks.Frame frame = BilingualCaptionAppearance.independent()
                ? StableCaptionBlocks.frameOf(text) : null;
        if (frame != null && frame.nativeStyle && frame.state.nativePair != null) {
            appearance = frame.secondaryNativeCaption()
                    ? CaptionAppearanceStyle.bilingualSecondary() : CaptionAppearanceStyle.bilingualPrimary();
        } else {
            appearance = row.getParent() instanceof Window window
                    ? CaptionAppearanceStyle.forCue(window.patch_getStyledCue()) : CaptionAppearanceStyle.current();
        }
        appearance = appearance.accessible(context);
        if (appearance.hasOutline() && (userEdge != 0
                || (text instanceof Spanned spans && !CaptionAppearanceStyle.canDrawOutline(spans)))) {
            appearance = appearance.with(Field.SHADOW, -1);
        }
        if (text instanceof Spanned styled) {
            RichOutline[] richOutlines = styled.nextSpanTransition(-1, text.length(), RichOutline.class) < text.length()
                    ? styled.getSpans(0, text.length(), RichOutline.class) : null;
            LegacyEffect[] effects = styled.getSpans(0, text.length(), LegacyEffect.class);
            boolean hasAuthorEdge = styled.nextSpanTransition(-1, text.length(), AuthorEdge.class) < text.length();
            boolean hasSoftShadow = styled.nextSpanTransition(-1, text.length(), RichSoftShadow.class) < text.length();
            boolean systemEdge = (richOutlines != null || effects.length != 0 || hasAuthorEdge || hasSoftShadow)
                    && (userEdge != 0 || hasUserEdgePreference(context));
            Integer systemForeground = null;
            if (richOutlines != null
                    || styled.nextSpanTransition(-1, text.length(), ForegroundColorSpan.class) < text.length()) {
                CaptioningManager.CaptionStyle system = declaredCaptionStyle(context,
                        "accessibility_captioning_foreground_color");
                if (system != null && system.hasForegroundColor()) {
                    systemForeground = system.foregroundColor;
                    text = applySystemForeground(text, systemForeground);
                }
            }
            boolean overrideEdge = appearance.get(Field.SHADOW) >= 0;
            boolean removeEdge = overrideEdge || systemEdge;
            if (richOutlines != null) {
                text = applyRichOutlines((Spanned) text, richOutlines, appearance, systemForeground, removeEdge);
            }
            if (removeEdge || (effects.length != 0 && appearance.changesText())) {
                SpannableString adjusted = new SpannableString(text);
                for (LegacyEffect effect : effects) {
                    if (removeEdge || effect instanceof LegacyOutline || effect instanceof LegacyRubyOutline) {
                        adjusted.removeSpan(effect);
                    }
                }
                if (removeEdge) {
                    for (AuthorEdge edge : adjusted.getSpans(0, text.length(), AuthorEdge.class)) {
                        adjusted.removeSpan(edge);
                    }
                }
                text = adjusted;
            }
            if (hasSoftShadow) {
                text = suppressRichSoftShadows((Spanned) text, overrideEdge || (systemEdge && userEdge == 0));
            }
        }
        text = appearance.applyText(NativeCaptionRuby.layoutText(text, appearance));
        return NativeCaptionDirection.withViewportLimit(row, text);
    }

    private static CharSequence suppressRichSoftShadows(Spanned text, boolean override) {
        SpannableString result = null;
        for (RichSoftShadow shadow : text.getSpans(0, text.length(), RichSoftShadow.class)) {
            if (!override && !shadow.transparent()) continue;
            if (result == null) result = new SpannableString(text);
            // Native attaches soft shadow after the pen hook. Append the draw guard here.
            result.setSpan(new ClearAuthoredShadow(), text.getSpanStart(shadow), text.getSpanEnd(shadow),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return result == null ? text : result;
    }

    private static CharSequence applyRichOutlines(Spanned text, RichOutline[] outlines,
                                                  CaptionAppearanceStyle appearance,
                                                  @Nullable Integer systemForeground, boolean removeEdge) {
        SpannableString result = null;
        for (RichOutline outline : outlines) {
            Integer original = outline.patch_getOutlineForeground();
            int edge = outline.patch_getOutlineColor();
            Integer foreground = resolveOutlineForeground(original, systemForeground, appearance);
            int edgeColor = foreground != null && Color.alpha(foreground) == 0 ? 0 : edge;
            if (!removeEdge && Objects.equals(original, foreground) && edgeColor == edge) continue;
            CharacterStyle replacement = removeEdge
                    ? foreground == null ? null : new ForegroundColorSpan(foreground)
                    : newNativeOutline(foreground, edgeColor);
            if (!removeEdge && replacement == null) continue;
            if (result == null) result = new SpannableString(text);
            result.removeSpan(outline);
            if (replacement != null) result.setSpan(replacement, text.getSpanStart(outline),
                    text.getSpanEnd(outline), text.getSpanFlags(outline));
        }
        return result == null ? text : result;
    }

    @Nullable
    static Integer resolveOutlineForeground(@Nullable Integer authored, @Nullable Integer system,
                                            CaptionAppearanceStyle appearance) {
        if (authored == null) return null;
        if (system != null) return resolveSystemForeground(authored, system);
        if (Color.alpha(authored) == 0) return authored;
        return appearance.color(authored, Field.TEXT_COLOR, Field.TEXT_OPACITY);
    }

    /** Android user RGB with the authored alpha, so transparent source glyphs stay hidden. */
    static int resolveSystemForeground(int authored, int system) {
        int alpha = Math.min(authored >>> 24, system >>> 24);
        return (system & 0xFFFFFF) | (alpha << 24);
    }

    private static CharSequence applySystemForeground(CharSequence text, int system) {
        if (!(text instanceof Spanned spans)) return text;
        SpannableString copy = null;
        for (ForegroundColorSpan span : spans.getSpans(0, text.length(), ForegroundColorSpan.class)) {
            int original = span.getForegroundColor();
            int resolved = resolveSystemForeground(original, system);
            if (span instanceof SystemForeground || resolved == original) continue;
            if (copy == null) copy = new SpannableString(text);
            copy.removeSpan(span);
            copy.setSpan(new SystemForeground(resolved), spans.getSpanStart(span),
                    spans.getSpanEnd(span), spans.getSpanFlags(span));
        }
        return copy == null ? text : copy;
    }

    private static final class SystemForeground extends ForegroundColorSpan {
        SystemForeground(int color) {
            super(color);
        }

        @Override public void updateDrawState(TextPaint paint) {
            // Legacy restores fo in a separate span. Keep that cap regardless of span order.
            paint.setColor(resolveSystemForeground(paint.getColor(), getForegroundColor()));
        }
    }

    static boolean hasDeclaredStylePreference(int preset, boolean customFieldPresent) {
        return preset >= 0 || (preset == -1 && customFieldPresent);
    }

    static boolean hasUserBackgroundPreference(Context context, boolean row) {
        CaptioningManager.CaptionStyle style = declaredCaptionStyle(context, row
                ? "accessibility_captioning_background_color" : "accessibility_captioning_window_color");
        return style != null && (row ? style.hasBackgroundColor() : style.hasWindowColor());
    }

    static boolean hasUserEdgePreference(Context context) {
        CaptioningManager.CaptionStyle style = declaredCaptionStyle(context, "accessibility_captioning_edge_type");
        return style != null && style.hasEdgeType();
    }

    /** @return The Android caption style, if the user has set the field. */
    @Nullable
    static CaptioningManager.CaptionStyle declaredCaptionStyle(Context context, String field) {
        ContentResolver settings = context.getContentResolver();
        // Android uses preset 0 when absent and stores -1 for the custom preset.
        int preset = Settings.Secure.getInt(settings, "accessibility_captioning_preset", Integer.MIN_VALUE);
        boolean customFieldPresent = preset == -1 && Settings.Secure.getString(settings, field) != null;
        if (!hasDeclaredStylePreference(preset, customFieldPresent)) return null;
        CaptioningManager manager = context.getSystemService(CaptioningManager.class);
        return manager == null ? null : manager.getUserStyle();
    }

    private static void markLines(List<CharSequence> lines, Object style) {
        for (int i = 0, count = lines.size(); i < count; i++) {
            CharSequence line = lines.get(i);
            if (line.length() == 0) continue;
            SpannableString marked = new SpannableString(line);
            marked.setSpan(style, 0, marked.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            lines.set(i, marked);
        }
    }

    /**
     * Injection point.
     */
    public static boolean applyWindowBackground(ViewGroup view, int userColor) {
        Window window = (Window) view;
        window.patch_setUserWindowColor(userColor);
        WindowStyle style = windowStyle(style(window.patch_getStyledCue()));
        CaptionAppearanceStyle appearance = CaptionAppearanceStyle.forCue(window.patch_getStyledCue());
        boolean override = appearance.overridesColor(Field.WINDOW_COLOR, Field.WINDOW_OPACITY)
                && !hasUserBackgroundPreference(view.getContext(), false);
        if (!override && (style == null || !style.paintsWindow())) return false;
        boolean userFill = style != null && (style.fillColor != null || style.fillOpacity != null)
                && hasUserBackgroundPreference(view.getContext(), false);
        int fill = style == null ? userColor : resolveWindowFill(style, userColor, userFill);
        if (override) fill = appearance.windowColor(fill);
        int border = style != null && style.border == 1
                ? 0xFF000000 | (style.borderColor == null ? 0xFFFFFF : style.borderColor) : 0;
        if (!override && Color.alpha(fill) == 0 && border == 0 && userColor == 0) return false;
        if (view.getBackground() instanceof AuthorWindowBackground current) {
            current.apply(fill, border);
        } else {
            AuthorWindowBackground background = new AuthorWindowBackground(view.getResources().getDisplayMetrics().density);
            background.apply(fill, border);
            view.setBackground(background);
        }
        return true;
    }

    static int resolveWindowFill(WindowStyle style, int userColor, boolean userFill) {
        if (userFill) return userColor;
        int rgb = style.fillColor == null ? userColor & 0xFFFFFF : style.fillColor;
        int alpha = style.fillOpacity != null ? style.fillOpacity
                : style.fillColor == null ? userColor >>> 24 : 255;
        return rgb | (alpha << 24);
    }

    private static final class AuthorWindowBackground extends GradientDrawable {
        private final int stroke;
        private int fill;
        private int border;

        AuthorWindowBackground(float density) {
            stroke = Math.max(1, Math.round(density));
            setColor(Color.TRANSPARENT);
        }

        void apply(int fillColor, int borderColor) {
            if (fill != fillColor) {
                fill = fillColor;
                setColor(fill);
            }
            if (border != borderColor) {
                border = borderColor;
                setStroke(border == 0 ? 0 : stroke, border);
            }
        }
    }

    @Nullable
    static StaticLayout layout(CharSequence text, TextPaint paint, int width, Layout.Alignment alignment,
                               float spacingMult, float spacingAdd, boolean includePad) {
        if (!(text instanceof Spanned spans)
                || spans.nextSpanTransition(-1, text.length(), WindowStyle.class) == text.length()) return null;
        WindowStyle[] styles = spans.getSpans(0, text.length(), WindowStyle.class);
        if (styles.length == 0) return null;
        WindowStyle style = styles[0];
        if (!style.rtl) return null;
        Layout.Alignment authorAlignment = switch (style.alignment) {
            case 0 -> Layout.Alignment.ALIGN_OPPOSITE;
            case 1 -> Layout.Alignment.ALIGN_NORMAL;
            case 2 -> Layout.Alignment.ALIGN_CENTER;
            default -> alignment;
        };
        return StaticLayout.Builder.obtain(text, 0, text.length(), paint, width)
                .setTextDirection(TextDirectionHeuristics.RTL)
                .setAlignment(authorAlignment)
                .setLineSpacing(spacingAdd, spacingMult)
                .setIncludePad(includePad)
                .build();
    }
}
