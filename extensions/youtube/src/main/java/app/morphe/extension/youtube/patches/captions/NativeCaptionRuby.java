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
import android.os.Build;
import android.text.Layout;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.SpannedString;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.style.CharacterStyle;
import android.text.style.ForegroundColorSpan;
import android.text.style.ReplacementSpan;

import androidx.annotation.Nullable;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.captions.NativeCaptionFormatting.SegmentBackground;

/** Projects a complete publisher ruby group into one native inline span. */
final class NativeCaptionRuby {
    record Part(int role) {}

    static boolean isPart(int role) {
        return role == 1 || role == 2 || role == 4 || role == 5;
    }

    static void markPart(Spannable text, int start, int end, int role) {
        if (isPart(role) && start < end) {
            text.setSpan(new Part(role), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    static boolean isComplete(int baseRole, int openingRole, int readingRole, int closingRole,
                              String base, String opening, String reading, String closing) {
        return baseRole == 1 && openingRole == 2 && (readingRole == 4 || readingRole == 5) && closingRole == 2
                && (("(".equals(opening) && ")".equals(closing))
                        || ("[".equals(opening) && "]".equals(closing)))
                && isSingleLineText(base) && isSingleLineText(reading);
    }

    private static boolean isSingleLineText(String text) {
        boolean hasText = false;
        for (int i = 0; i < text.length(); ) {
            int codePoint = text.codePointAt(i);
            // Keep explicit line and paragraph breaks outside an indivisible replacement span.
            if (isHardBreak(codePoint)) return false;
            if (!Character.isWhitespace(codePoint) && !Character.isSpaceChar(codePoint) && codePoint != 0x200B) {
                hasText = true;
            }
            i += Character.charCount(codePoint);
        }
        return hasText;
    }

    private static boolean isHardBreak(int codePoint) {
        return (codePoint >= '\n' && codePoint <= '\r')
                || codePoint == 0x85 || codePoint == 0x2028 || codePoint == 0x2029;
    }

    private static int afterLeadingBreaks(CharSequence text, int start, int end) {
        while (start < end && isHardBreak(text.charAt(start))) start++;
        return start;
    }

    static CharSequence layoutText(CharSequence source, CaptionAppearanceStyle appearance) {
        if (!(source instanceof Spanned spans)
                || spans.nextSpanTransition(-1, source.length(), Part.class) == source.length()
                || CaptionVideoGeometry.isCompactCaptionViewport()) return source;
        Part[] parts = spans.getSpans(0, source.length(), Part.class);
        Arrays.sort(parts, Comparator.comparingInt(spans::getSpanStart));
        RoleRun[] runs = new RoleRun[parts.length];
        for (int i = 0; i < parts.length; i++) {
            runs[i] = new RoleRun(parts[i].role, spans.getSpanStart(parts[i]), spans.getSpanEnd(parts[i]));
        }
        SpannableStringBuilder layout = null;
        List<RoleRun> ordered = Arrays.asList(runs);
        for (int i = 0; i < runs.length; i++) {
            Group group = findGroup(source, ordered, i);
            if (group == null) continue;
            int start = group.start;
            int baseEnd = group.baseEnd;
            int readingStart = group.readingStart;
            int readingEnd = group.readingEnd;
            int end = group.end;

            // Other style runs must remain intact when a cluster becomes indivisible.
            Spanned current = layout == null ? spans : layout;
            SegmentBackground[] backgrounds = current.getSpans(start, end, SegmentBackground.class);
            SegmentBackground background = backgrounds.length == 0 ? null : backgrounds[0];
            if (background != null && !coversGroup(current, backgrounds, background, start, end)) continue;
            CharacterStyle[] styles = spans.getSpans(start, end, CharacterStyle.class);
            if (Arrays.stream(styles).anyMatch(style -> (style instanceof ReplacementSpan
                    && !canNestOutline(style, spans.getSpanStart(style), spans.getSpanEnd(style), group))
                    || afterLeadingBreaks(source, spans.getSpanStart(style), start) < start
                    || spans.getSpanEnd(style) > end)) continue;

            if (layout == null) layout = new SpannableStringBuilder(source);
            CharSequence main = NativeCaptionFormatting.resolveLegacyRubyOutline(layout.subSequence(start, baseEnd));
            CharSequence note = NativeCaptionFormatting.resolveLegacyRubyOutline(layout.subSequence(readingStart, readingEnd));
            Spanned fallback = new SpannedString(spans.subSequence(start, end));
            for (CharacterStyle style : styles) {
                int styleStart = spans.getSpanStart(style);
                layout.removeSpan(style);
                if (styleStart < start) {
                    // A pen may include the preceding line separator. Keep it in the outer layout.
                    layout.setSpan(style, styleStart, start, spans.getSpanFlags(style));
                }
            }
            for (SegmentBackground fill : backgrounds) {
                int fillStart = current.getSpanStart(fill), fillEnd = current.getSpanEnd(fill);
                int flags = current.getSpanFlags(fill);
                layout.removeSpan(fill);
                if (fillStart < start) {
                    layout.setSpan(new SegmentBackground(fill.rgb(), fill.opacity()), fillStart, start, flags);
                }
                if (fillEnd > end) {
                    layout.setSpan(new SegmentBackground(fill.rgb(), fill.opacity()), end, fillEnd, flags);
                }
            }
            if (background != null) layout.setSpan(new SegmentBackground(background.rgb(), background.opacity()),
                    start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            layout.setSpan(new RubySpan(appearance.applyText(main), appearance.applyText(note), group.below, fallback),
                    start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            i = group.next - 1;
        }
        return layout == null ? source : layout;
    }

    static boolean canNestOutline(CharacterStyle span, int start, int end, Group group) {
        return span instanceof CaptionAppearanceStyle.OutlineSpan
                && containsRubyText(group, start, end);
    }

    static boolean containsRubyText(Group group, int start, int end) {
        return start < end && ((start >= group.start && end <= group.baseEnd)
                || (start >= group.readingStart && end <= group.readingEnd));
    }

    record RoleRun(int role, int start, int end) {}

    record Group(int start, int baseEnd, int readingStart, int readingEnd, int end, boolean below, int next) {}

    @Nullable
    static Group findGroup(CharSequence text, List<RoleRun> runs, int index) {
        RoleRun base = runs.get(index);
        if (base.role != 1 || (index > 0 && (runs.get(index - 1).end > base.start
                || (runs.get(index - 1).role == 1 && runs.get(index - 1).end == base.start)))) return null;
        int openingIndex = adjacentRoleEnd(runs, index);
        if (openingIndex + 2 >= runs.size()) return null;
        RoleRun opening = runs.get(openingIndex);
        RoleRun reading = runs.get(openingIndex + 1);
        if (reading.role != 4 && reading.role != 5) return null;
        int closingIndex = adjacentRoleEnd(runs, openingIndex + 1);
        if (closingIndex >= runs.size()) return null;
        RoleRun closing = runs.get(closingIndex);
        int baseEnd = runs.get(openingIndex - 1).end;
        int readingEnd = runs.get(closingIndex - 1).end;
        // A separator before the base belongs to the native line layout, even in the same pen.
        int start = afterLeadingBreaks(text, base.start, baseEnd);
        if (opening.start != baseEnd || opening.end != reading.start || closing.start != readingEnd
                || (closingIndex + 1 < runs.size() && runs.get(closingIndex + 1).start < closing.end)
                || !isComplete(base.role, opening.role, reading.role, closing.role,
                        text.subSequence(start, baseEnd).toString(),
                        text.subSequence(opening.start, opening.end).toString(),
                        text.subSequence(reading.start, readingEnd).toString(),
                        text.subSequence(closing.start, closing.end).toString())) return null;
        return new Group(start, baseEnd, reading.start, readingEnd, closing.end,
                reading.role == 5, closingIndex + 1);
    }

    private static int adjacentRoleEnd(List<RoleRun> runs, int start) {
        RoleRun previous = runs.get(start);
        int next = start + 1;
        while (next < runs.size()) {
            RoleRun current = runs.get(next);
            if (current.role != previous.role || current.start != previous.end) break;
            previous = current;
            next++;
        }
        return next;
    }

    static CharSequence fitWidth(CharSequence text, TextPaint paint, int width) {
        if (!(text instanceof Spanned spans)
                || spans.nextSpanTransition(-1, text.length(), RubySpan.class) == text.length()) return text;
        SpannableStringBuilder result = null;
        for (RubySpan ruby : spans.getSpans(0, text.length(), RubySpan.class)) {
            if (ruby.fits(paint, width)) continue;
            if (result == null) result = new SpannableStringBuilder(text);
            int start = spans.getSpanStart(ruby), end = spans.getSpanEnd(ruby);
            result.removeSpan(ruby);
            for (SegmentBackground fill : spans.getSpans(start, end, SegmentBackground.class)) {
                result.removeSpan(fill);
            }
            TextUtils.copySpansFrom(ruby.fallback, 0, end - start, CharacterStyle.class, result, start);
            TextUtils.copySpansFrom(ruby.fallback, 0, end - start, SegmentBackground.class, result, start);
        }
        if (result == null) return text;
        // Restored publisher spans precede the user override just as on the original text path.
        for (CaptionAppearanceStyle.TextStyle style : spans.getSpans(0, text.length(),
                CaptionAppearanceStyle.TextStyle.class)) {
            result.removeSpan(style);
            result.setSpan(style, spans.getSpanStart(style), spans.getSpanEnd(style), spans.getSpanFlags(style));
        }
        return result;
    }

    private static boolean coversGroup(Spanned text, SegmentBackground[] fills, SegmentBackground background,
                                       int start, int end) {
        Arrays.sort(fills, Comparator.comparingInt(text::getSpanStart));
        int cursor = start;
        for (SegmentBackground fill : fills) {
            if (!Objects.equals(background, fill)) return false;
            cursor = extendBackgroundCoverage(cursor, start, end, text.getSpanStart(fill), text.getSpanEnd(fill));
            if (cursor < 0) return false;
        }
        return cursor == end;
    }

    static int extendBackgroundCoverage(int cursor, int start, int end, int fillStart, int fillEnd) {
        int left = Math.max(start, fillStart), right = Math.min(end, fillEnd);
        return left == cursor && right > left ? right : -1;
    }

    static final class RubySpan extends ReplacementSpan implements CaptionAppearanceStyle.OutlineSafe {
        private final CharSequence base;
        private final CharSequence reading;
        private final CharSequence outlineBase;
        private final CharSequence outlineReading;
        private final boolean below;
        private final Spanned fallback;

        // Only the UI thread reads or writes this row-local pair of layouts. Worker measurement
        // stays independent and dynamic metric spans always shape against the supplied paint.
        @Nullable private Glyphs displayGlyphs;
        private final boolean stableMetrics;

        RubySpan(CharSequence base, CharSequence reading, boolean below, Spanned fallback) {
            this.base = base;
            this.reading = reading;
            outlineBase = withoutForeground(base);
            outlineReading = withoutForeground(reading);
            stableMetrics = stableMetrics(base) && stableMetrics(reading);
            this.below = below;
            this.fallback = fallback;
        }

        CharSequence base() { return base; }
        CharSequence reading() { return reading; }
        boolean below() { return below; }

        @Override
        public int getSize(Paint paint, CharSequence text, int start, int end, @Nullable Paint.FontMetricsInt fm) {
            Glyphs glyphs = glyphs(paint);
            if (fm != null) {
                paint.getFontMetricsInt(fm);
                fm.ascent = Math.min(fm.ascent, Math.min(glyphs.baseTop, glyphs.readingTop));
                fm.descent = Math.max(fm.descent, Math.max(glyphs.baseTop + glyphs.base.getHeight(),
                        glyphs.readingTop + glyphs.reading.getHeight()));
                fm.top = Math.min(fm.top, fm.ascent);
                fm.bottom = Math.max(fm.bottom, fm.descent);
            }
            return glyphs.width;
        }

        @Override
        public void draw(Canvas canvas, CharSequence text, int start, int end, float x,
                         int top, int baseline, int bottom, Paint paint) {
            Glyphs glyphs = glyphs(paint);
            draw(canvas, glyphs.base, x + (glyphs.width - glyphs.base.getWidth()) / 2f, baseline + glyphs.baseTop);
            draw(canvas, glyphs.reading, x + (glyphs.width - glyphs.reading.getWidth()) / 2f, baseline + glyphs.readingTop);
        }

        private boolean fits(TextPaint paint, int width) {
            if (Layout.getDesiredWidth(base, paint) > width) return false;
            TextPaint notePaint = new TextPaint();
            notePaint.set(paint);
            notePaint.setTextSize(paint.getTextSize() * 0.5f);
            return Layout.getDesiredWidth(reading, notePaint) <= width;
        }

        private static boolean stableMetrics(CharSequence text) {
            return !(text instanceof Spanned spans)
                    || spans.nextSpanTransition(-1, text.length(), android.text.style.MetricAffectingSpan.class) == text.length();
        }

        private Glyphs glyphs(Paint paint) {
            final boolean outline = paint.getStyle() == Paint.Style.STROKE && !CaptionAppearanceStyle.isOutlinePass();
            CharSequence mainText = outline ? outlineBase : base, noteText = outline ? outlineReading : reading;
            final boolean reusable = stableMetrics && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    && paint instanceof TextPaint && Utils.isCurrentlyOnMainThread();
            if (reusable && displayGlyphs != null && displayGlyphs.base.getText() == mainText
                    && displayGlyphs.reading.getText() == noteText) {
                TextPaint previous = displayGlyphs.base.getPaint(), current = (TextPaint) paint;
                if (previous.equalsForTextMeasurement(current) && previous.density == current.density
                        && previous.baselineShift == current.baselineShift) {
                    previous.set(current);
                    TextPaint notePaint = displayGlyphs.reading.getPaint();
                    notePaint.set(current);
                    notePaint.setTextSize(current.getTextSize() * 0.5f);
                    return displayGlyphs;
                }
            }
            TextPaint basePaint = new TextPaint();
            if (paint instanceof TextPaint textPaint) basePaint.set(textPaint);
            else basePaint.set(paint);
            TextPaint rubyPaint = new TextPaint();
            rubyPaint.set(basePaint);
            rubyPaint.setTextSize(basePaint.getTextSize() * 0.5f);
            StaticLayout main = singleLine(mainText, basePaint);
            StaticLayout note = singleLine(noteText, rubyPaint);
            int top = -main.getLineBaseline(0);
            int noteTop = below ? top + main.getHeight() : top - note.getHeight();
            Glyphs result = new Glyphs(main, note, top, noteTop, Math.max(main.getWidth(), note.getWidth()));
            if (reusable) displayGlyphs = result;
            return result;
        }

        private static CharSequence withoutForeground(CharSequence text) {
            if (!(text instanceof Spanned spans)) return text;
            ForegroundColorSpan[] colors = spans.getSpans(0, text.length(), ForegroundColorSpan.class);
            if (colors.length == 0) return text;
            SpannableStringBuilder outline = new SpannableStringBuilder(text);
            boolean hasTranslucentRuns = false;
            for (ForegroundColorSpan color : colors) {
                outline.removeSpan(color);
                if (color.getForegroundColor() >>> 24 != 255) hasTranslucentRuns = true;
            }
            if (hasTranslucentRuns) {
                // A native stroke supplies the RGB. Keep the resolved alpha of each source run,
                // including a later opaque child that overrides a transparent parent.
                TextPaint foreground = new TextPaint();
                for (int start = 0, end; start < text.length(); start = end) {
                    end = spans.nextSpanTransition(start, text.length(), ForegroundColorSpan.class);
                    foreground.setAlpha(255);
                    for (ForegroundColorSpan color : spans.getSpans(start, end, ForegroundColorSpan.class)) {
                        color.updateDrawState(foreground);
                    }
                    if (foreground.getAlpha() < 255) outline.setSpan(
                            new NativeCaptionFormatting.ForegroundOpacity(foreground.getAlpha()),
                            start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
            return outline;
        }

        private static StaticLayout singleLine(CharSequence text, TextPaint paint) {
            int width = Math.max(1, (int) Math.ceil(Layout.getDesiredWidth(text, paint)));
            StaticLayout.Builder builder = StaticLayout.Builder.obtain(text, 0, text.length(), paint, width)
                    .setIncludePad(false);
            if (Build.VERSION.SDK_INT >= 28) builder.setUseLineSpacingFromFallbacks(true);
            return builder.build();
        }

        private static void draw(Canvas canvas, Layout text, float x, int y) {
            int save = canvas.save();
            canvas.translate(x, y);
            text.draw(canvas);
            canvas.restoreToCount(save);
        }

        private record Glyphs(StaticLayout base, StaticLayout reading, int baseTop, int readingTop, int width) {}
    }
}
