/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.text.Editable;
import android.text.Html;
import android.text.SpannableStringBuilder;
import android.text.Spanned;

import androidx.annotation.Nullable;

import java.util.ArrayDeque;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.patches.captions.NativeCaptionFormatting.SegmentBackground;
import app.morphe.extension.youtube.settings.Settings;

/** Carries pen styles through the legacy HTML decoders and cumulative text assembly. */
@SuppressWarnings("unused")
public final class LegacyCaptionPen {
    private static final String PREFIX = "morphecaptionpen";
    private static final int BACKGROUND_LENGTH = 9;
    private static final int PAYLOAD_LENGTH = 22;
    private static final int RUBY_SHIFT = 49;
    private static final Pattern TAGS = Pattern.compile("<(/?)(" + PREFIX + "[0-9a-f]{22}1?a?(?:z[0-9a-f]{8})?)>");

    record Style(@Nullable SegmentBackground background, int opacity, int font, int offset, int edge, int edgeColor, int ruby,
                 int horizontalGroup, int size, boolean resolvedEdge) {
        Style(@Nullable SegmentBackground background, int opacity, int font, int offset, int edge,
              int edgeColor, int ruby, int horizontalGroup) {
            this(background, opacity, font, offset, edge, edgeColor, ruby, horizontalGroup, 100, false);
        }

        Style(@Nullable SegmentBackground background, int opacity, int font, int offset, int edge,
              int edgeColor, int ruby) {
            this(background, opacity, font, offset, edge, edgeColor, ruby, 0);
        }

        boolean isDefault() {
            return background == null && opacity < 0 && font == 0 && offset == 1 && edge == 0 && ruby == 0
                    && horizontalGroup == 0 && size == 100;
        }
    }

    private LegacyCaptionPen() {}

    static String tag(Style style) {
        SegmentBackground bg = style.background;
        long background = bg == null ? 0 : ((bg.rgb() + 1L) << 9) | (bg.opacity() + 1);
        long foreground = ((long) style.ruby << RUBY_SHIFT)
                | (Integer.toUnsignedLong(style.edgeColor) << 17) | (style.edge << 14)
                | (style.offset << 12) | (style.font << 9) | (style.opacity + 1);
        return PREFIX + Long.toHexString((1L << 36) | background).substring(1)
                + Long.toHexString((1L << 52) | foreground).substring(1)
                + (style.horizontalGroup == 1 ? "1" : "")
                + (style.resolvedEdge ? "a" : "")
                + (style.size == 100 ? "" : "z" + Long.toHexString((1L << 32) | style.size).substring(1));
    }

    @Nullable
    static Style parse(String tag) {
        int end = PREFIX.length() + PAYLOAD_LENGTH;
        if (!tag.startsWith(PREFIX) || tag.length() < end) return null;
        boolean packed = tag.length() > end && tag.charAt(end) == '1';
        int sizeStart = end + (packed ? 1 : 0);
        boolean resolvedEdge = tag.length() > sizeStart && tag.charAt(sizeStart) == 'a';
        if (resolvedEdge) sizeStart++;
        boolean hasSize = tag.length() == sizeStart + 9 && tag.charAt(sizeStart) == 'z';
        if (tag.length() != sizeStart && !hasSize) return null;
        try {
            int split = PREFIX.length() + BACKGROUND_LENGTH;
            long background = Long.parseLong(tag.substring(PREFIX.length(), split), 16);
            long foreground = Long.parseLong(tag.substring(split, end), 16);
            long rgb = (background >>> 9) - 1;
            int bgOpacity = ((int) background & 0x1FF) - 1;
            int opacity = ((int) foreground & 0x1FF) - 1;
            int offset = ((int) foreground >>> 12) & 3;
            int edge = ((int) foreground >>> 14) & 7;
            int ruby = (int) (foreground >>> RUBY_SHIFT);
            int size = hasSize ? Integer.parseInt(tag.substring(sizeStart + 1), 16) : 100;
            if (size < 0 || rgb > 0xFFFFFF || bgOpacity > 255 || opacity > 255
                    || offset > 2 || edge > 4 || (ruby != 0 && !NativeCaptionRuby.isPart(ruby))) return null;
            SegmentBackground bg = background == 0 ? null : new SegmentBackground((int) rgb, bgOpacity);
            return new Style(bg, opacity, ((int) foreground >>> 9) & 7,
                    offset, edge, (int) (foreground >>> 17), ruby, packed ? 1 : 0, size, resolvedEdge);
        } catch (NumberFormatException ex) {
            Logger.printDebug(() -> "Not a legacy pen tag: " + ex.getClass().getSimpleName());
            // Leave unrelated tags to the existing decoders.
        }
        return null;
    }

    public static Spanned fromHtml(String source) {
        if (!Settings.CAPTIONS_ACTIVE) return Html.fromHtml(source, Html.FROM_HTML_MODE_LEGACY);
        if (!source.contains("<" + PREFIX)) return Html.fromHtml(source, Html.FROM_HTML_MODE_LEGACY);
        Ranges ranges = new Ranges();
        // With an unknown first tag, Android's HTML parser may treat the pen as the
        // document root and postpone closing it until after later segments.
        Spanned parsed = Html.fromHtml("<html><body>" + source + "</body></html>",
                Html.FROM_HTML_MODE_LEGACY, null,
                (opening, name, output, reader) -> ranges.accept(opening, name, output, output.length()));
        SpannableStringBuilder text = new SpannableStringBuilder(parsed);
        applyStyles(text);
        return text;
    }

    public static CharSequence restore(CharSequence decoded) {
        if (!Settings.CAPTIONS_ACTIVE) return decoded;
        var matcher = TAGS.matcher(decoded);
        if (!matcher.find()) return decoded;
        // The native lightweight decoder copies unknown inline tags literally.
        // Remove only our own annotations, retaining its handling of style runs and whitespace.
        SpannableStringBuilder text = decoded instanceof SpannableStringBuilder builder
                ? builder : new SpannableStringBuilder(decoded);
        Ranges ranges = new Ranges();
        int removed = 0;
        matcher.reset(text.toString());
        while (matcher.find()) {
            int start = matcher.start() - removed;
            String name = matcher.group(2);
            if (parse(name) == null) continue;
            int size = matcher.end() - matcher.start();
            text.delete(start, start + size);
            removed += size;
            ranges.accept(matcher.group(1).isEmpty(), name, text, start);
        }
        applyStyles(text);
        return text;
    }

    private static void applyStyles(SpannableStringBuilder text) {
        // Apply after HTML decoding so the authored opacity follows the native foreground color span.
        Style[] styles = text.getSpans(0, text.length(), Style.class);
        for (int i = 0; i < styles.length; i++) {
            Style style = styles[i];
            int start = text.getSpanStart(style);
            int end = text.getSpanEnd(style);
            text.removeSpan(style);
            // Outline replaces a whole word. Timed segments with the same pen can form that word.
            while (i + 1 < styles.length && canJoinOutline(style, end, styles[i + 1],
                    text.getSpanStart(styles[i + 1]))) {
                Style next = styles[++i];
                end = text.getSpanEnd(next);
                text.removeSpan(next);
            }
            NativeCaptionFormatting.applyLegacyPen(text, start, end, style);
        }
    }

    static boolean canJoinOutline(Style first, int firstEnd, Style next, int nextStart) {
        return first.edge() == 3 && first.ruby() == 0 && first.horizontalGroup() == 0 && firstEnd == nextStart && first.equals(next);
    }

    private static final class Ranges {
        private record Start(String tag, int index) {}
        private final ArrayDeque<Start> open = new ArrayDeque<>();

        void accept(boolean opening, String name, Editable text, int index) {
            Style style = parse(name);
            if (style == null) return;
            if (opening) {
                open.push(new Start(name, index));
            } else if (!open.isEmpty() && open.peek().tag.equals(name)) {
                int start = open.pop().index;
                if (start < index) text.setSpan(style, start, index, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
    }
}
