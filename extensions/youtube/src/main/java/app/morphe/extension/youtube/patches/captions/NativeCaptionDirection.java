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
import android.graphics.Path;
import android.os.Build;
import android.text.Layout;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.SpannedString;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.style.BackgroundColorSpan;
import android.text.style.CharacterStyle;
import android.text.style.LineBackgroundSpan;
import android.text.style.ReplacementSpan;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.patches.captions.NativeCaptionFormatting.SegmentBackground;
import app.morphe.extension.youtube.patches.captions.NativeCaptionFormatting.WindowStyle;

/** Adapts a supported publisher row to the native window's existing layout and draw lifecycle. */
public final class NativeCaptionDirection {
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
    private static final class Limit {
        final Mode mode;
        final int height;
        private SpannedString measuredText;
        private TextPaint measuredPaint;
        private int measuredWidth;

        Limit(Mode mode, int height) {
            this.mode = mode;
            this.height = height;
        }

        int requiredWidth(Spanned text, TextPaint paint) {
            // This span belongs to one prepared native row, not to the cue or player.
            // Cache only the number; fill and stroke layouts keep their own paints.
            boolean cache = Build.VERSION.SDK_INT >= 28;
            if (cache && measuredText != null && measuredText.equals(text)
                    && StableCaptionBlocks.sameMetrics(measuredPaint, paint)) return measuredWidth;
            Plan plan = measure(text, paint, Integer.MAX_VALUE, this);
            int width = plan == null ? 0 : plan.width;
            if (cache) {
                measuredText = new SpannedString(text);
                if (measuredPaint == null) measuredPaint = new TextPaint();
                measuredPaint.set(paint);
                measuredWidth = width;
            }
            return width;
        }
    }
    private record MultiRow(List<CharSequence> visible, List<CharSequence> full,
                            List<CharSequence> nativeVisible, List<CharSequence> nativeFull,
                            CharSequence candidateVisible, CharSequence candidateFull) {
        boolean mounted() {
            return visible.size() == 1 && visible.get(0) == candidateVisible
                    && full.size() == 1 && full.get(0) == candidateFull;
        }

        void restore() {
            if (!mounted()) return;
            visible.clear();
            visible.addAll(nativeVisible);
            full.clear();
            full.addAll(nativeFull);
        }
    }

    // Only complete authored multiline cues need state; the ordinary row path is unchanged.
    private static final WeakHashMap<View, MultiRow> multiRows = new WeakHashMap<>();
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
                || !nativeStylesSupported(content, false) || !nativeStylesSupported(visible.get(0), false)) return;
        Mode mode = new Mode(direction, style.alignment(), new WeakReference<>(window));
        mark(visible, mode);
        if (visible != full) mark(full, mode);
    }

    static void bindMultiRow(View window, List<CharSequence> visible, List<CharSequence> full,
                             @Nullable WindowStyle style, @Nullable Object boundCue) {
        multiRows.remove(window);
        if (style == null || !style.directionalDrawing() || visible == full || full.size() < 2
                || !(boundCue instanceof StableCaptionBlocks.Cue cue)) return;
        Direction direction = direction(style.printDirection(), style.scrollDirection());
        if (direction == null) return;
        StableCaptionBlocks.Frame frame = cue.patch_getBlockFrame();
        if (frame != null && (!frame.nativeStyle || frame.state.nativePair != null)) return;
        CharSequence source = cue.patch_getOriginalCaptionFull();
        CharSequence shown = cue.patch_getOriginalCaptionVisible();
        if (source == null || shown == null || !source.toString().contentEquals(shown)
                || !matchesSplitRows(source, full) || !matchesSplitRows(shown, visible)
                || !nativeStylesSupported(source, false) || !nativeStylesSupported(shown, false)) return;
        Mode mode = new Mode(direction, style.alignment(), new WeakReference<>(window));
        Object protection = PublisherCaptionPolicy.protects(boundCue) ? PublisherCaptionPolicy.ProtectedLine.INSTANCE : null;
        multiRows.put(window, new MultiRow(visible, full, new ArrayList<>(visible), new ArrayList<>(full),
                NativeCaptionFormatting.markedText(shown, style, mode, protection),
                NativeCaptionFormatting.markedText(source, style, mode, protection)));
    }

    static boolean matchesSplitRows(CharSequence source, List<CharSequence> rows) {
        List<Range> ranges = sourceLines(source.toString());
        if (ranges == null || ranges.size() != rows.size() || ranges.size() < 2
                || ranges.size() > MAX_UNITS) return false;
        for (int i = 0; i < ranges.size(); i++) {
            Range range = ranges.get(i);
            if (!source.subSequence(range.start, range.end).toString().contentEquals(rows.get(i))) return false;
        }
        return true;
    }

    public static void prepareMultiRow(View view) {
        try {
            MultiRow state = multiRows.get(view);
            if (state == null) return;
            state.restore();
            if (CaptionViewportPatch.isCompactCaptionViewport()
                    || !state.visible.equals(state.nativeVisible) || !state.full.equals(state.nativeFull)
                    || !(view.getParent() instanceof View viewport) || viewportHeight(viewport) <= 0) return;
            state.visible.clear();
            state.visible.add(state.candidateVisible);
            state.full.clear();
            state.full.add(state.candidateFull);
        } catch (Exception ex) {
            Logger.printException(() -> "prepareMultiRow failure", ex);
        }
    }

    public static boolean restoreMultiRowAfterMismatch(View view) {
        MultiRow state = multiRows.get(view);
        if (state == null || !state.mounted()) return false;
        try {
            Object measureRow = view instanceof NativeCaptionFormatting.AlternateWindow alternate
                    ? alternate.patch_getDirectionalMeasureRow()
                    : view instanceof StableCaptionBlocks.Window window ? window.patch_getCaptionMeasureRow() : null;
            Plan measured = directionalLayout(measureRow);
            if (measured != null && view instanceof ViewGroup group) {
                int visible = 0;
                boolean mounted = false;
                for (int i = 0; i < group.getChildCount(); i++) {
                    View row = group.getChildAt(i);
                    if (row.getVisibility() != View.VISIBLE) continue;
                    visible++;
                    Plan plan = directionalLayout(row);
                    mounted = plan != null && plan.width == measured.width && plan.height == measured.height
                            && row.getMeasuredWidth() <= view.getMeasuredWidth()
                            && row.getMeasuredHeight() <= view.getMeasuredHeight();
                }
                if (visible == 1 && mounted) return false;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "restoreMultiRowAfterMismatch failure", ex);
        }
        // On failure, fall back to the unchanged native rows.
        state.restore();
        return true;
    }

    @Nullable
    private static Plan directionalLayout(@Nullable Object row) {
        if (!(row instanceof StableCaptionBlocks.Row captionRow)) return null;
        StaticLayout layout = captionRow.patch_getCaptionLayout();
        if (layout == null || layout.getLineCount() != 1
                || !(layout.getText() instanceof Spanned spans)) return null;
        DirectionSpan[] directions = spans.getSpans(0, spans.length(), DirectionSpan.class);
        return directions.length == 1 && spans.getSpanStart(directions[0]) == 0
                && spans.getSpanEnd(directions[0]) == spans.length() ? directions[0].plan : null;
    }

    private static void mark(List<CharSequence> lines, Mode mode) {
        lines.set(0, NativeCaptionFormatting.markedText(lines.get(0), mode));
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

    private static boolean nativeStylesSupported(CharSequence text, boolean prepared) {
        if (!(text instanceof Spanned spans)) return true;
        int length = text.length();
        if (hasSpan(spans, LineBackgroundSpan.class)
                || hasSpan(spans, BackgroundColorSpan.class)) return false;
        for (ReplacementSpan span : spans.getSpans(0, length, ReplacementSpan.class)) {
            if (!(span instanceof NativeCaptionRuby.RubySpan
                    || span instanceof NativeCaptionFormatting.RichOutline
                    || span instanceof NativeCaptionFormatting.LegacyOutline)) return false;
        }
        if (prepared) {
            for (NativeCaptionRuby.Part part : spans.getSpans(0, length, NativeCaptionRuby.Part.class)) {
                int start = spans.getSpanStart(part), end = spans.getSpanEnd(part);
                boolean covered = false;
                for (NativeCaptionRuby.RubySpan ruby : spans.getSpans(start, end, NativeCaptionRuby.RubySpan.class)) {
                    if (spans.getSpanStart(ruby) <= start && spans.getSpanEnd(ruby) >= end) covered = true;
                }
                if (!covered) return false;
            }
        }
        SegmentBackground[] fills = spans.getSpans(0, length, SegmentBackground.class);
        if (fills.length == 0) return true;
        // Gaps use the native default. Overlapping fills have ambiguous precedence.
        Arrays.sort(fills, Comparator.comparingInt(spans::getSpanStart));
        int end = 0;
        for (SegmentBackground fill : fills) {
            if (spans.getSpanStart(fill) < end) return false;
            end = spans.getSpanEnd(fill);
        }
        return true;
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
        int height = viewportHeight(viewport) / 2 - row.getPaddingTop() - row.getPaddingBottom();
        if (height <= 0) return text;
        SpannableString result = new SpannableString(text);
        result.setSpan(new Limit(modes[0], height), 0, result.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return result;
    }

    private static int viewportHeight(View viewport) {
        // Both presenters set their measured dimensions before measuring their child windows.
        int measured = viewport.getMeasuredHeight();
        return measured > 0 ? measured : viewport.getHeight();
    }

    public static float desiredWidth(CharSequence text, TextPaint paint) {
        float nativeWidth = Layout.getDesiredWidth(text, paint);
        try {
            if (!(text instanceof Spanned spans) || !hasSpan(spans, Limit.class)
                    || (!hasSpan(spans, NativeCaptionRuby.RubySpan.class)
                        && !hasSpan(spans, NativeCaptionFormatting.RichOutline.class)
                        && !hasSpan(spans, NativeCaptionFormatting.LegacyOutline.class)
                        && text.toString().indexOf('\n') < 0)
                    || !nativeStylesSupported(text, true)) return nativeWidth;
            Limit[] limits = spans.getSpans(0, text.length(), Limit.class);
            if (limits.length != 1) return nativeWidth;
            // A vertical reading beside the base or several columns can need more
            // width than the horizontal advance. The native measure spec still caps it.
            return Math.max(nativeWidth, limits[0].requiredWidth(spans, paint));
        } catch (Exception ex) {
            Logger.printException(() -> "desiredWidth failure", ex);
            return nativeWidth;
        }
    }

    @Nullable
    static List<Unit> groupedUnits(String text, List<Unit> groups) {
        if (!validSource(text, false)) return null;
        BreakIterator graphemes = BreakIterator.getCharacterInstance(Locale.ROOT);
        graphemes.setText(text);
        List<Unit> result = new ArrayList<>();
        int group = 0;
        for (int start = 0; start < text.length();) {
            if (result.size() == MAX_UNITS) return null;
            Unit range = group < groups.size() ? groups.get(group) : null;
            int end;
            if (range != null && range.start <= start) {
                if (range.start != start || range.end <= start || range.end > text.length()
                        || !graphemes.isBoundary(range.end)
                        || (range.packed && !asciiAlphanumeric(text, start, range.end))) return null;
                end = range.end;
                result.add(range);
                group++;
            } else {
                end = graphemes.following(start);
                if (end == BreakIterator.DONE || (range != null && range.start < end)) return null;
                int codePoint = text.codePointAt(start);
                // Converter-inserted zero-width break opportunities are not vertical cells.
                if (codePoint == 0x200B && end == start + 1) {
                    start = end;
                    continue;
                }
                if (!upright(codePoint)) return null;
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
        return group == groups.size() && !result.isEmpty() ? result : null;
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
        // Web's upright direction keeps printable ASCII and common CJK punctuation upright.
        if ((codePoint >= 0x20 && codePoint <= 0x7E) || codePoint == 0x3000
                || codePoint == 0x3001 || codePoint == 0x3002) return true;
        if (!Character.isLetter(codePoint)) return false;
        return switch (Character.UnicodeScript.of(codePoint)) {
            case HAN, HIRAGANA, KATAKANA -> true;
            default -> false;
        };
    }

    static CharSequence fitLayout(CharSequence text, TextPaint paint, int width) {
        if (!(text instanceof Spanned spans) || !hasSpan(spans, Limit.class)) return text;
        Limit[] limits = spans.getSpans(0, text.length(), Limit.class);
        if (limits.length != 1 || width <= 0 || !nativeStylesSupported(text, true)) return text;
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

    private interface Cell {
        int width();
        int height();
        void draw(Canvas canvas, Paint paint, float sizeFactor);
        void drawBackground(Canvas canvas, Background background);
    }

    private record Background(Paint paint, Path selection, int userColor, CaptionAppearanceStyle appearance) {}

    private record GlyphCell(StaticLayout layout, int rotation, float scale, int width, int height) implements Cell {
        private void transform(Canvas canvas) {
            if (rotation == -90) canvas.translate(0, height);
            if (rotation != 0) canvas.rotate(rotation);
            if (scale != 1f) canvas.scale(scale, 1f);
        }

        @Override public void draw(Canvas canvas, Paint paint, float sizeFactor) {
            transform(canvas);
            TextPaint cellPaint = layout.getPaint();
            if (paint instanceof TextPaint styled) cellPaint.set(styled);
            else cellPaint.set(paint);
            cellPaint.setTextSize(cellPaint.getTextSize() * sizeFactor);
            cellPaint.bgColor = 0;
            CaptionAppearanceStyle.drawCaptionLayout(layout, canvas);
        }

        @Override public void drawBackground(Canvas canvas, Background background) {
            transform(canvas);
            NativeCaptionFormatting.drawBackgroundRuns(canvas, layout, background.selection,
                    background.paint, background.userColor, background.appearance);
        }
    }

    private record RubyCell(Column base, Column note, int baseWidth, int noteWidth,
                            boolean noteLeft, @Nullable SegmentBackground fill) implements Cell {
        @Override public int width() { return baseWidth + noteWidth; }
        @Override public int height() { return Math.max(base.height, note.height); }

        @Override public void draw(Canvas canvas, Paint paint, float sizeFactor) {
            drawColumn(canvas, base, noteLeft ? noteWidth : 0, (height() - base.height) / 2f,
                    baseWidth, paint, sizeFactor, null);
            drawColumn(canvas, note, noteLeft ? 0 : baseWidth, (height() - note.height) / 2f,
                    noteWidth, paint, sizeFactor * 0.5f, null);
        }

        @Override public void drawBackground(Canvas canvas, Background background) {
            int color = background.appearance.lineColor(fill == null
                    ? background.userColor : fill.resolve(background.userColor));
            if (android.graphics.Color.alpha(color) == 0) return;
            background.paint.setColor(color);
            canvas.drawRect(0, 0, width(), height(), background.paint);
        }
    }
    private record Column(List<Cell> cells, int height) {
        int width() {
            int width = 0;
            for (Cell cell : cells) width = Math.max(width, cell.width());
            return width;
        }
    }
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
            for (Range line : lines) {
                Cell cell = measureCell(text.subSequence(line.start, line.end), paint, direction.rotation(), false, em);
                if (cell == null || cell.height() > limit.height) return null;
                columns.add(new Column(List.of(cell), cell.height()));
            }
            return plan(columns, width, limit.mode);
        }

        Packed[] marks = text.getSpans(0, text.length(), Packed.class);
        List<Unit> groups = new ArrayList<>(marks.length);
        for (Packed mark : marks) groups.add(new Unit(text.getSpanStart(mark), text.getSpanEnd(mark), true));
        NativeCaptionRuby.RubySpan[] rubies = text.getSpans(0, text.length(), NativeCaptionRuby.RubySpan.class);
        for (NativeCaptionRuby.RubySpan ruby : rubies) {
            groups.add(new Unit(text.getSpanStart(ruby), text.getSpanEnd(ruby), false));
        }
        groups.sort(Comparator.comparingInt(Unit::start));
        List<List<Unit>> rows = groupedRows(source, lines, groups);
        if (rows == null) return null;
        List<Column> columns = new ArrayList<>();
        for (List<Unit> units : rows) {
            List<Cell> cells = new ArrayList<>();
            int height = 0;
            for (Unit unit : units) {
                NativeCaptionRuby.RubySpan[] ruby = rubies.length == 0 ? rubies
                        : text.getSpans(unit.start, unit.end, NativeCaptionRuby.RubySpan.class);
                Cell cell = ruby.length == 0 ? measureCell(text.subSequence(unit.start, unit.end), paint, 0, unit.packed, em)
                        : ruby.length == 1 && text.getSpanStart(ruby[0]) == unit.start && text.getSpanEnd(ruby[0]) == unit.end
                            ? measureRuby(ruby[0], paint, em, text.getSpans(unit.start, unit.end, SegmentBackground.class)) : null;
                if (cell == null || cell.height() > limit.height) return null;
                if (height + cell.height() > limit.height) {
                    columns.add(new Column(cells, height));
                    cells = new ArrayList<>();
                    height = 0;
                }
                cells.add(cell);
                height += cell.height();
            }
            columns.add(new Column(cells, height));
        }
        return plan(columns, width, limit.mode);
    }

    private static Plan plan(List<Column> columns, int width, Mode mode) {
        int columnWidth = 0, height = 0;
        for (Column column : columns) {
            columnWidth = Math.max(columnWidth, column.width());
            height = Math.max(height, column.height);
        }
        long totalWidth = (long) columnWidth * columns.size();
        return totalWidth > width ? null
                : new Plan(mode.direction, mode.alignment, columns, columnWidth, (int) totalWidth, height);
    }

    @Nullable
    static List<List<Unit>> groupedRows(String source, List<Range> lines, List<Unit> ranges) {
        if (lines.size() == 1) {
            List<Unit> units = groupedUnits(source, ranges);
            return units == null ? null : List.of(units);
        }
        List<List<Unit>> rows = new ArrayList<>();
        int unitCount = 0, nextGroup = 0;
        for (Range line : lines) {
            List<Unit> groups = new ArrayList<>();
            while (nextGroup < ranges.size() && ranges.get(nextGroup).start < line.end) {
                Unit group = ranges.get(nextGroup++);
                if (group.start < line.start || group.end > line.end) return null;
                groups.add(new Unit(group.start - line.start, group.end - line.start, group.packed));
            }
            List<Unit> units = groupedUnits(source.substring(line.start, line.end), groups);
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
        text = NativeCaptionFormatting.resolveLegacyDirectionalOutline(text);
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
        return new GlyphCell(layout, rotation, scale,
                rotation == 0 ? (int) Math.ceil(width * scale) : layout.getHeight(),
                rotation == 0 ? layout.getHeight() : width);
    }

    @Nullable
    private static Cell measureRuby(NativeCaptionRuby.RubySpan ruby, TextPaint paint, int em,
                                    SegmentBackground[] fills) {
        TextPaint notePaint = new TextPaint();
        notePaint.set(paint);
        notePaint.setTextSize(paint.getTextSize() * 0.5f);
        Column base = rubyColumn(ruby.base(), paint, em);
        Column note = rubyColumn(ruby.reading(), notePaint, Math.max(1, em / 2));
        if (base == null || note == null) return null;
        // Upright ruby is placed on the right (over) or left (under) of its base.
        return new RubyCell(base, note, base.width(), note.width(), ruby.below(),
                fills.length == 0 ? null : fills[0]);
    }

    @Nullable
    private static Column rubyColumn(CharSequence text, TextPaint paint, int em) {
        if (text instanceof Spanned spans) {
            for (ReplacementSpan span : spans.getSpans(0, text.length(), ReplacementSpan.class)) {
                if (!(span instanceof NativeCaptionFormatting.RichOutline
                        || span instanceof NativeCaptionFormatting.LegacyOutline)) return null;
            }
        }
        List<Unit> units = groupedUnits(text.toString(), List.of());
        if (units == null) return null;
        List<Cell> cells = new ArrayList<>(units.size());
        int height = 0;
        for (Unit unit : units) {
            Cell cell = measureCell(text.subSequence(unit.start, unit.end), paint, 0, false, em);
            if (cell == null) return null;
            cells.add(cell);
            height += cell.height();
        }
        return new Column(cells, height);
    }

    private static void drawColumn(Canvas canvas, Column column, float left, float y,
                                   int width, Paint paint, float sizeFactor, @Nullable Background background) {
        for (Cell cell : column.cells) {
            int state = canvas.save();
            try {
                canvas.translate(left + (width - cell.width()) * 0.5f, y);
                if (background == null) cell.draw(canvas, paint, sizeFactor);
                else cell.drawBackground(canvas, background);
            } finally {
                canvas.restoreToCount(state);
            }
            y += cell.height();
        }
    }

    /** The native row background prepass must follow the same cells as the text, not the outer replacement span. */
    static boolean drawBackgrounds(Canvas canvas, Layout layout, Paint paint, int userColor,
                                   CaptionAppearanceStyle appearance) {
        if (!(layout.getText() instanceof Spanned spans)) return false;
        DirectionSpan[] directions = spans.getSpans(0, spans.length(), DirectionSpan.class);
        if (directions.length != 1 || layout.getLineCount() != 1) return false;
        directions[0].drawPlan(canvas, layout.getLineLeft(0), layout.getLineBaseline(0), paint,
                new Background(paint, new Path(), userColor, appearance));
        return true;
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
            drawPlan(canvas, x, baseline, paint, null);
        }

        private void drawPlan(Canvas canvas, float x, int baseline, Paint paint, @Nullable Background background) {
            for (int i = 0; i < plan.columns.size(); i++) {
                Column column = plan.columns.get(i);
                float left = x + plan.direction.columnIndex(i, plan.columns.size()) * plan.columnWidth;
                float y = baseline - plan.height + switch (plan.alignment) {
                    case 1 -> plan.direction.columns() ? plan.height - column.height : 0f;
                    case 2 -> (plan.height - column.height) * 0.5f;
                    default -> plan.direction.columns() ? 0f : plan.height - column.height;
                };
                drawColumn(canvas, column, left, y, plan.columnWidth, paint, 1f, background);
            }
        }
    }
}
