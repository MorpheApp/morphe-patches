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
import android.text.SpannableString;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.style.BackgroundColorSpan;
import android.text.style.CharacterStyle;
import android.text.style.LineBackgroundSpan;
import android.text.style.ReplacementSpan;
import android.view.View;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import app.morphe.extension.youtube.patches.captions.NativeCaptionFormatting.SegmentBackground;
import app.morphe.extension.youtube.patches.captions.NativeCaptionFormatting.WindowStyle;

/** Adapts a supported publisher row to the native window's existing layout and draw lifecycle. */
final class NativeCaptionDirection {
    private static final int MAX_UNITS = 64;

    enum Direction {
        COLUMNS_RTL, COLUMNS_LTR, ROTATED_LTR, ROTATED_RTL;

        boolean columns() { return this == COLUMNS_RTL || this == COLUMNS_LTR; }
        int rotation() { return columns() ? 0 : -90; }

        int columnIndex(int index, int count) {
            return this == COLUMNS_RTL || this == ROTATED_RTL ? count - 1 - index : index;
        }
    }

    @Nullable
    static Direction direction(int print, int scroll) {
        if (scroll != 0 && scroll != 1) return null;
        return switch (print) {
            case 2 -> scroll == 0 ? Direction.COLUMNS_RTL : Direction.COLUMNS_LTR;
            case 3 -> scroll == 0 ? Direction.ROTATED_LTR : Direction.ROTATED_RTL;
            default -> null;
        };
    }

    private record Packed() {}
    private record Mode(Direction direction, int alignment, WeakReference<View> window) {}
    private record Limit(Mode mode, int height) {}
    record Range(int start, int end) {}
    record Unit(int start, int end, boolean packed) {}

    static void markPacked(Spannable text, int start, int end, int group) {
        if (group == 1 && start < end) {
            text.setSpan(new Packed(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    static void markSingleRow(View window, List<CharSequence> visible, List<CharSequence> full,
                              @Nullable WindowStyle style) {
        if (style == null || !style.directionalDrawing() || visible.size() != 1 || full.size() != 1) return;
        Direction direction = direction(style.printDirection(), style.scrollDirection());
        if (direction == null) return;
        CharSequence content = full.get(0);
        if (!validSource(content, true) || !content.toString().contentEquals(visible.get(0))
                || !nativeStylesSupported(content)) return;
        Mode mode = new Mode(direction, style.alignment(), new WeakReference<>(window));
        mark(visible, mode);
        if (visible != full) mark(full, mode);
    }

    private static void mark(List<CharSequence> lines, Mode mode) {
        SpannableString text = new SpannableString(lines.get(0));
        text.setSpan(mode, 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        lines.set(0, text);
    }

    private static boolean validSource(CharSequence text, boolean allowBreaks) {
        if (text.length() == 0 || text.length() > 256) return false;
        int lineStart = 0;
        for (int i = 0; i < text.length(); i++) {
            int value = text.charAt(i);
            if (allowBreaks && value == '\n') {
                if (i == lineStart) return false;
                lineStart = i + 1;
            } else if (Character.isISOControl(value) || value == 0x2028 || value == 0x2029) {
                return false;
            }
        }
        return lineStart < text.length();
    }

    @Nullable
    static List<Range> sourceLines(String text) {
        if (!validSource(text, true)) return null;
        List<Range> lines = new ArrayList<>();
        int start = 0;
        for (int end = text.indexOf('\n'); end >= 0; end = text.indexOf('\n', start)) {
            lines.add(new Range(start, end));
            start = end + 1;
        }
        lines.add(new Range(start, text.length()));
        return lines;
    }

    private static boolean nativeStylesSupported(CharSequence text) {
        if (!(text instanceof Spanned spans)) return true;
        int length = text.length();
        if (hasSpan(spans, ReplacementSpan.class)
                || hasSpan(spans, NativeCaptionRuby.Part.class)
                || hasSpan(spans, LineBackgroundSpan.class)
                || hasSpan(spans, BackgroundColorSpan.class)) return false;
        SegmentBackground[] fills = spans.getSpans(0, length, SegmentBackground.class);
        if (fills.length == 0) return true;
        // The native row path can fill a uniform block. Sliced backgrounds need cell geometry.
        Arrays.sort(fills, Comparator.comparingInt(spans::getSpanStart));
        int end = 0;
        for (SegmentBackground fill : fills) {
            if (!Objects.equals(fill, fills[0]) || spans.getSpanStart(fill) != end) return false;
            end = spans.getSpanEnd(fill);
        }
        return end == length;
    }

    private static boolean hasSpan(Spanned spans, Class<?> type) {
        return spans.nextSpanTransition(-1, spans.length(), type) < spans.length();
    }

    static CharSequence withViewportLimit(View row, CharSequence text) {
        if (!(text instanceof Spanned spans) || !hasSpan(spans, Mode.class)) return text;
        Mode[] modes = spans.getSpans(0, text.length(), Mode.class);
        if (modes.length != 1 || CaptionViewportPatch.isCompactCaptionViewport()) return text;
        View window = modes[0].window.get();
        if (!(window instanceof NativeCaptionFormatting.Window)
                || !(window.getParent() instanceof View viewport)) return text;
        // The native full-text measuring row is detached. Use the same window limit
        // for it and the corresponding visible row before the window chooses its bounds.
        int height = viewport.getHeight() / 2 - row.getPaddingTop() - row.getPaddingBottom();
        if (height <= 0) return text;
        SpannableString result = new SpannableString(text);
        result.setSpan(new Limit(modes[0], height), 0, result.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return result;
    }

    @Nullable
    static List<Unit> units(String text, List<Range> packed) {
        if (!validSource(text, false)) return null;
        BreakIterator graphemes = BreakIterator.getCharacterInstance(Locale.ROOT);
        graphemes.setText(text);
        List<Unit> result = new ArrayList<>();
        int group = 0;
        for (int start = 0; start < text.length();) {
            if (result.size() == MAX_UNITS) return null;
            Range range = group < packed.size() ? packed.get(group) : null;
            int end;
            if (range != null && range.start <= start) {
                if (range.start != start || range.end <= start || range.end > text.length()
                        || !graphemes.isBoundary(range.end)
                        || !asciiAlphanumeric(text, start, range.end)) return null;
                end = range.end;
                result.add(new Unit(start, end, true));
                group++;
            } else {
                end = graphemes.following(start);
                if (end == BreakIterator.DONE || (range != null && range.start < end)) return null;
                int codePoint = text.codePointAt(start);
                if (!(codePoint < 128 && Character.isLetterOrDigit(codePoint)) && !upright(codePoint)) return null;
                for (int i = start + Character.charCount(codePoint); i < end;) {
                    int mark = text.codePointAt(i);
                    int type = Character.getType(mark);
                    if (type != Character.NON_SPACING_MARK && type != Character.COMBINING_SPACING_MARK
                            && type != Character.ENCLOSING_MARK) return null;
                    i += Character.charCount(mark);
                }
                result.add(new Unit(start, end, false));
            }
            start = end;
        }
        return group == packed.size() ? result : null;
    }

    private static boolean asciiAlphanumeric(String text, int start, int end) {
        if (end - start > 4) return false;
        for (int i = start; i < end; i++) {
            char c = text.charAt(i);
            if (c >= 128 || !Character.isLetterOrDigit(c)) return false;
        }
        return true;
    }

    private static boolean upright(int codePoint) {
        if (codePoint == ' ' || codePoint == 0x3000 || codePoint == 0x200B) return true;
        if (!Character.isLetter(codePoint)) return false;
        return switch (Character.UnicodeScript.of(codePoint)) {
            case HAN, HIRAGANA, KATAKANA -> true;
            default -> false;
        };
    }

    static CharSequence fitLayout(CharSequence text, TextPaint paint, int width) {
        if (!(text instanceof Spanned spans) || !hasSpan(spans, Limit.class)) return text;
        Limit[] limits = spans.getSpans(0, text.length(), Limit.class);
        if (limits.length != 1 || width <= 0 || !nativeStylesSupported(text)) return text;
        Limit limit = limits[0];
        Plan plan = measure(spans, paint, width, limit);
        if (plan == null) return text;
        // StaticLayout splits on LF before ReplacementSpan is measured. Keep the original
        // source in the inner layouts and use one paragraph only in the outer layout.
        String source = text.toString();
        SpannableString mounted;
        if (source.indexOf('\n') >= 0) {
            mounted = new SpannableString(source.replace('\n', '\u200B'));
            TextUtils.copySpansFrom(spans, 0, text.length(), null, mounted, 0);
        } else {
            mounted = new SpannableString(text);
        }
        for (CharacterStyle style : spans.getSpans(0, text.length(), CharacterStyle.class)) {
            mounted.removeSpan(style);
        }
        mounted.setSpan(new DirectionSpan(plan), 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return mounted;
    }

    private record Cell(StaticLayout layout, int rotation, float scale, int width, int height) {}
    private record Column(List<Cell> cells, int height) {}
    private record Plan(Direction direction, int alignment, List<Column> columns,
                        int columnWidth, int width, int height) {}

    @Nullable
    private static Plan measure(Spanned text, TextPaint paint, int width, Limit limit) {
        Direction direction = limit.mode.direction;
        int em = Math.max(1, (int) Math.ceil(paint.getTextSize()));
        String source = text.toString();
        List<Range> lines = sourceLines(source);
        if (lines == null || lines.size() > MAX_UNITS) return null;
        if (!direction.columns()) {
            if (hasSpan(text, Packed.class)) return null;
            // Both authored modes rotate counter-clockwise. Only the source column order differs.
            List<Column> columns = new ArrayList<>(lines.size());
            int columnWidth = 0, height = 0;
            for (Range line : lines) {
                Cell cell = measureCell(text.subSequence(line.start, line.end), paint, direction.rotation(), false, em);
                if (cell == null || cell.height > limit.height) return null;
                columns.add(new Column(List.of(cell), cell.height));
                columnWidth = Math.max(columnWidth, cell.width);
                height = Math.max(height, cell.height);
            }
            long totalWidth = (long) columnWidth * columns.size();
            if (totalWidth > width) return null;
            return new Plan(direction, limit.mode.alignment, columns, columnWidth, (int) totalWidth, height);
        }

        Packed[] marks = text.getSpans(0, text.length(), Packed.class);
        List<Range> ranges = new ArrayList<>(marks.length);
        for (Packed mark : marks) ranges.add(new Range(text.getSpanStart(mark), text.getSpanEnd(mark)));
        ranges.sort(Comparator.comparingInt(Range::start));
        List<List<Unit>> rows = columnRows(source, lines, ranges);
        if (rows == null) return null;
        List<Column> columns = new ArrayList<>();
        int columnWidth = 0, totalHeight = 0;
        for (List<Unit> units : rows) {
            List<Cell> cells = new ArrayList<>();
            int height = 0;
            for (Unit unit : units) {
                Cell cell = measureCell(text.subSequence(unit.start, unit.end), paint,
                        0, unit.packed, em);
                if (cell == null || cell.height > limit.height) return null;
                if (height + cell.height > limit.height) {
                    columns.add(new Column(cells, height));
                    cells = new ArrayList<>();
                    height = 0;
                }
                cells.add(cell);
                height += cell.height;
                columnWidth = Math.max(columnWidth, cell.width);
                totalHeight = Math.max(totalHeight, height);
            }
            columns.add(new Column(cells, height));
        }
        long totalWidth = (long) columnWidth * columns.size();
        if (totalWidth > width) return null;
        return new Plan(direction, limit.mode.alignment, columns, columnWidth, (int) totalWidth, totalHeight);
    }

    @Nullable
    static List<List<Unit>> columnRows(String source, List<Range> lines, List<Range> ranges) {
        if (lines.size() == 1) {
            List<Unit> units = units(source, ranges);
            return units == null ? null : List.of(units);
        }
        List<List<Unit>> rows = new ArrayList<>();
        int unitCount = 0, nextGroup = 0;
        for (Range line : lines) {
            List<Range> groups = new ArrayList<>();
            while (nextGroup < ranges.size() && ranges.get(nextGroup).start < line.end) {
                Range group = ranges.get(nextGroup++);
                if (group.start < line.start || group.end > line.end) return null;
                groups.add(new Range(group.start - line.start, group.end - line.start));
            }
            List<Unit> units = units(source.substring(line.start, line.end), groups);
            if (units == null || units.size() > MAX_UNITS - unitCount) return null;
            unitCount += units.size();
            for (int i = 0; i < units.size(); i++) {
                Unit unit = units.get(i);
                units.set(i, new Unit(line.start + unit.start, line.start + unit.end, unit.packed));
            }
            rows.add(units);
        }
        return nextGroup == ranges.size() ? rows : null;
    }

    @Nullable
    private static Cell measureCell(CharSequence text, TextPaint source, int rotation, boolean packed, int em) {
        TextPaint paint = new TextPaint();
        paint.set(source);
        int width = Math.max(1, (int) Math.ceil(Layout.getDesiredWidth(text, paint)));
        StaticLayout.Builder builder = StaticLayout.Builder.obtain(text, 0, text.length(), paint, width)
                .setIncludePad(false)
                .setMaxLines(2);
        if (Build.VERSION.SDK_INT >= 28) builder.setUseLineSpacingFromFallbacks(true);
        StaticLayout layout = builder.build();
        if (layout.getLineCount() != 1 || layout.getLineEnd(0) != text.length()) return null;
        float scale = packed ? Math.min(1f, (float) em / width) : 1f;
        return new Cell(layout, rotation, scale,
                rotation == 0 ? (int) Math.ceil(width * scale) : layout.getHeight(),
                rotation == 0 ? layout.getHeight() : width);
    }

    private static final class DirectionSpan extends ReplacementSpan {
        private final Plan plan;

        DirectionSpan(Plan plan) { this.plan = plan; }

        @Override
        public int getSize(Paint paint, CharSequence text, int start, int end, @Nullable Paint.FontMetricsInt fm) {
            if (fm != null) {
                paint.getFontMetricsInt(fm);
                fm.ascent = Math.min(fm.ascent, -plan.height);
                fm.top = Math.min(fm.top, fm.ascent);
            }
            return plan.width;
        }

        @Override
        public void draw(Canvas canvas, CharSequence text, int start, int end, float x, int top,
                         int baseline, int bottom, Paint paint) {
            for (int i = 0; i < plan.columns.size(); i++) {
                Column column = plan.columns.get(i);
                float left = x + plan.direction.columnIndex(i, plan.columns.size()) * plan.columnWidth;
                float y = baseline - plan.height + switch (plan.alignment) {
                    case 1 -> plan.direction.columns() ? plan.height - column.height : 0f;
                    case 2 -> (plan.height - column.height) * 0.5f;
                    default -> plan.direction.columns() ? 0f : plan.height - column.height;
                };
                for (Cell cell : column.cells) {
                    int state = canvas.save();
                    try {
                        canvas.translate(left + (plan.columnWidth - cell.width) * 0.5f, y);
                        if (cell.rotation == -90) canvas.translate(0, cell.height);
                        if (cell.rotation != 0) canvas.rotate(cell.rotation);
                        if (cell.scale != 1f) canvas.scale(cell.scale, 1f);
                        TextPaint cellPaint = cell.layout.getPaint();
                        if (paint instanceof TextPaint styled) cellPaint.set(styled);
                        else cellPaint.set(paint);
                        cellPaint.bgColor = 0; // Background remains with the native window and row.
                        CaptionAppearanceStyle.drawCaptionLayout(cell.layout, canvas);
                    } finally {
                        canvas.restoreToCount(state);
                    }
                    y += cell.height;
                }
            }
        }
    }
}
