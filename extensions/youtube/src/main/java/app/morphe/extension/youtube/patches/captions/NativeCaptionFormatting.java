/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.EmbossMaskFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.GetChars;
import android.text.Layout;
import android.text.NoCopySpan;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextDirectionHeuristics;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.style.CharacterStyle;
import android.text.style.ForegroundColorSpan;
import android.text.style.MetricAffectingSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.ReplacementSpan;
import android.text.style.UnderlineSpan;
import android.text.style.UpdateAppearance;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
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
import app.morphe.extension.youtube.settings.Settings;

/** Style fields carried by YouTube's native caption cue and window. */
@SuppressWarnings("unused")
public final class NativeCaptionFormatting {
    private NativeCaptionFormatting() {}

    public static boolean useLazyCaptionText(boolean original) {
        return CaptionsActive.captions() || original;
    }

    /**
     * The styled parser keeps a growing window at every timestamp. Only share runs whose
     * existing spans cannot expand as text arrives. Never mutate a native input or branch.
     */
    public static CharSequence appendStyledCaption(CharSequence previous, CharSequence part) {
        try {
            if (!CaptionsActive.captions() || previous.length() == 0 || !shareable(part))
                return new SpannableStringBuilder(previous).append(part);
            SpannableStringBuilder buffer;
            if (previous instanceof StyledPrefix prefix && prefix.end == prefix.buffer.length()) {
                buffer = prefix.buffer;
            } else {
                buffer = new SpannableStringBuilder(previous);
                if (!shareable(buffer)) return buffer.append(part);
            }
            buffer.append(part);
            return new StyledPrefix(buffer);
        } catch (Exception ex) {
            Logger.printException(() -> "appendStyledCaption failure", ex);
            return new SpannableStringBuilder(previous).append(part);
        }
    }

    private static boolean shareable(CharSequence text) {
        if (!(text instanceof Spanned spans)) return false;
        for (Object span : spans.getSpans(0, text.length(), Object.class)) {
            if ((spans.getSpanFlags(span) & Spanned.SPAN_POINT_MARK_MASK) != Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    || span instanceof NoCopySpan) return false;
        }
        return true;
    }

    /** Read-only timed slice. The parser finishes all appends before publishing the timeline. */
    private static final class StyledPrefix implements Spanned, GetChars {
        private final SpannableStringBuilder buffer;
        private final int end;

        StyledPrefix(SpannableStringBuilder buffer) {
            this.buffer = buffer;
            end = buffer.length();
        }

        private void range(int start, int limit) {
            if (start < 0 || start > limit || limit > end) throw new IndexOutOfBoundsException();
        }

        @Override public int length() { return end; }
        @Override public char charAt(int index) {
            if (index >= end) throw new IndexOutOfBoundsException();
            return buffer.charAt(index);
        }
        @Override public void getChars(int start, int limit, char[] dest, int offset) {
            range(start, limit);
            buffer.getChars(start, limit, dest, offset);
        }
        @Override public CharSequence subSequence(int start, int limit) {
            range(start, limit);
            return buffer.subSequence(start, limit);
        }
        @Override public String toString() { return TextUtils.substring(buffer, 0, end); }

        @Override public <T> T[] getSpans(int start, int limit, Class<T> type) {
            range(start, limit);
            // A point query includes spans starting at that point. Exclude the next segment.
            return buffer.getSpans(start == end ? end - 1 : start, limit, type);
        }
        @Override public int getSpanStart(Object span) {
            final int start = buffer.getSpanStart(span);
            return start < end ? start : -1;
        }
        @Override public int getSpanEnd(Object span) {
            return getSpanStart(span) < 0 ? -1 : buffer.getSpanEnd(span);
        }
        @Override public int getSpanFlags(Object span) {
            return getSpanStart(span) < 0 ? 0 : buffer.getSpanFlags(span);
        }
        @Override public int nextSpanTransition(int start, int limit, Class type) {
            return buffer.nextSpanTransition(start, Math.min(end, limit), type);
        }
    }

    public interface Cue {
        @Nullable Style patch_getCaptionStyle();
        boolean patch_hasSameWindowRowPlacement(Object other);
        default boolean patch_hasPublisherPlacement() { return false; }
        default boolean patch_hasProtectedPublisherTrack() { return false; }
        default int patch_getPublisherAnchor() { return 0; }
        default int patch_getPublisherHorizontalPercent() { return -1; }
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
        default void patch_setCaptionFontSize(float size) {}
    }

    public interface AlternateWindow extends Window {
        int patch_resolvedLineBackground();
        Object patch_getDirectionalMeasureRow();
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
        @Nullable
        default String patch_getResolvedPublisherEdgeColor() { return null; }
        int patch_getForegroundOpacity();
        @Nullable SegmentBackground patch_getSegmentBackground();
    }

    /** Read only from the native outline class resolved by the Legacy outline factory. */
    public interface RichOutline extends CaptionAppearanceStyle.OutlineSpan {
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

    static boolean hasVisibleWindowStyle(Object cue) {
        WindowStyle style = windowStyle(style(cue));
        return style != null && (style.border == 1 || (style.fillOpacity == null
                ? style.fillColor != null : style.fillOpacity > 0));
    }

    // Native presenter and window binding run on the UI thread.
    private static final WeakHashMap<Object, CaptionAppearanceStyle> WINDOW_APPEARANCE = new WeakHashMap<>();

    static boolean protects(@Nullable Object cue) {
        return cue instanceof Cue nativeCue && nativeCue.patch_hasProtectedPublisherTrack();
    }

    // Native roll-up visibility spans alone do not indicate publisher styling.
    static boolean ordinary(Object cue) {
        return cue instanceof StableCaptionBlocks.Cue nativeCue && !protects(cue)
                && !hasPublisherPlacement(cue) && !nativeCue.patch_hasAuthoredCaptionBackground()
                && !hasSegmentBackgrounds(cue) && !hasVisibleWindowStyle(cue);
    }

    /** Only the existing contour choice. Keep row measurements and native insets untouched. */
    public static boolean roundedLine(View row, boolean rounded) {
        if (!CaptionsActive.captions()) return rounded;
        try {
            return rounded || row.getParent() instanceof Window window && ordinary(window.patch_getStyledCue());
        } catch (Exception ex) {
            Logger.printException(() -> "roundedLine failure", ex);
            return rounded;
        }
    }

    static boolean protectsWindow(View view) {
        return view instanceof Window window && protects(window.patch_getStyledCue());
    }

    static boolean isNativePairFrame(@Nullable StableCaptionBlocks.Frame frame) {
        return frame != null && frame.nativeStyle && frame.state.nativePair != null;
    }

    static CaptionAppearanceStyle forCue(@Nullable Object cue) {
        return forCue(cue, null, protects(cue));
    }

    private static CaptionAppearanceStyle forCue(@Nullable Object cue, @Nullable CharSequence text, boolean publisher) {
        // Keep the track protected for placement, wrapping and cue reuse.
        if (publisher && !CaptionProfiles.overridePublisherStyles()) return CaptionAppearanceStyle.DEFAULT;
        if (CaptionProfiles.independent()) {
            var frame = text == null ? null : StableCaptionBlocks.frameOf(text);
            if (!isNativePairFrame(frame) && cue instanceof StableCaptionBlocks.Cue nativeCue)
                frame = nativeCue.patch_getBlockFrame();
            if (isNativePairFrame(frame)) return frame.secondaryNativeCaption() ? CaptionProfiles.bilingualSecondary() : CaptionProfiles.bilingualPrimary();
        }
        if (!CaptionProfiles.stylingAvailable()
                || (Settings.CAPTION_STYLE.get().isEmpty() && Settings.BILINGUAL_CAPTION_STYLE.get().isEmpty())) {
            return CaptionAppearanceStyle.DEFAULT;
        }
        return CaptionViewportPatch.useBilingualAppearance()
                ? CaptionProfiles.bilingualPrimary() : CaptionProfiles.communitySingle();
    }

    static boolean hasPublisherPlacement(Object cue) {
        return cue instanceof Cue nativeCue && nativeCue.patch_hasPublisherPlacement();
    }

    public static boolean readPublisherPlacement(Attributes attributes, boolean inherited) {
        if (!CaptionsActive.captions()) return inherited;
        if (TranslatedCaptionPensPatch.isParsedAutomatic()) return false;
        return inherited || value(attributes, "ap", 8, null) != null
                || value(attributes, "ah", 100, null) != null
                || value(attributes, "av", 100, null) != null;
    }

    /** Matching text can be redrawn with a different authored background. */
    public static boolean canReuseCue(boolean sameText, Object view, Object nextCue) {
        if (!CaptionsActive.captions()) return sameText;
        try {
            return hasReusableStyle(sameText, view, nextCue);
        } catch (Exception ex) {
            Logger.printException(() -> "canReuseCue failure", ex);
            return sameText;
        }
    }

    private static boolean hasReusableStyle(boolean sameText, Object view, Object nextCue) {
        if (!sameText || !(view instanceof Window window)) return sameText;
        if (!forCue(nextCue).equals(
                WINDOW_APPEARANCE.getOrDefault(view, CaptionAppearanceStyle.DEFAULT))) return false;
        Object previousCue = window.patch_getStyledCue();
        if (previousCue == nextCue) return true;
        if (protects(previousCue) != protects(nextCue)) return false;
        if (hasPublisherPlacement(previousCue) != hasPublisherPlacement(nextCue)) return false;
        // The Web width constraint follows ah, so the bound window must not keep an older ah.
        if (previousCue instanceof Cue previous && nextCue instanceof Cue next
                && next.patch_hasPublisherPlacement()
                && previous.patch_getPublisherHorizontalPercent() != next.patch_getPublisherHorizontalPercent()) return false;

        // The presenter uses the new cue for outer positioning, but the bound window
        // still reads its own cue for horizontal row alignment and scrolling.
        if (nextCue instanceof Cue next && !next.patch_hasSameWindowRowPlacement(previousCue)) return false;
        if (previousCue instanceof StableCaptionBlocks.Cue previousText
                && nextCue instanceof StableCaptionBlocks.Cue nextText) {
            // The native window measures the full styled text independently of the visible prefix.
            // Equal lengths do not imply equal spans (for example, a reserved font-size change).
            if (!Objects.equals(previousText.patch_getOriginalCaptionFull(),
                    nextText.patch_getOriginalCaptionFull())) return false;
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

    /** Same precedence as the stock SubtitleWindowView row background. */
    public static int resolveLineBackground(int userColor, @Nullable Object cue) {
        Style style = style(cue);
        Integer color = color(style);
        if (color != null) return color;
        Integer opacity = opacity(style);
        return opacity == null ? userColor : CaptionAppearanceStyle.withOpacity(userColor, opacity);
    }

    /** The regular presenter can apply the publisher's alpha before the row draw hook runs. */
    static int correctSolidLine(int paint, int userColor, @Nullable Object cue) {
        if ((userColor >>> 24) != 0 || (paint & 0xFFFFFF) != userColor) return paint;
        Style style = style(cue);
        Integer alpha = opacity(style);
        return alpha != null && alpha == (paint >>> 24) && color(style) == null
                ? CaptionAppearanceStyle.withOpacity(userColor, alpha) : paint;
    }

    public static int resolveAlternateLineBackground(int userColor, @Nullable Object cue) {
        if (!CaptionsActive.captions()) return userColor;
        try {
            final int nativeColor = resolveLineBackground(userColor, cue);
            CaptionAppearanceStyle appearance = forCue(cue);
            final boolean override = appearance.overridesColor(Field.LINE_COLOR, Field.LINE_OPACITY);
            if (!override) return nativeColor;
            // The shared row draw hook paints per-run backgrounds for this cue.
            return hasSegmentBackgrounds(cue) ? Color.TRANSPARENT
                    : appearance.lineColor(nativeColor, color(style(cue)) != null);
        } catch (Exception ex) {
            Logger.printException(() -> "resolveAlternateLineBackground failure", ex);
            return userColor;
        }
    }

    public static void refreshLineBackground(ViewGroup view) {
        if (!CaptionsActive.captions()) return;
        try {
            final int color = ((AlternateWindow) view).patch_resolvedLineBackground();
            for (int i = 0, count = view.getChildCount(); i < count; i++) {
                view.getChildAt(i).setBackgroundColor(color);
            }
            view.invalidate();
        } catch (Exception ex) {
            Logger.printException(() -> "refreshLineBackground failure", ex);
        }
    }

    /** Resolve the Web pen color once, before either native parser path constructs spans. */
    @Nullable
    public static String readPublisherEdgeColor(Attributes attrs) {
        try {
            if (TranslatedCaptionPensPatch.isAutoTranslated() || TranslatedCaptionPensPatch.isParsedAutomatic()
                    || attrs.getValue("p") != null) return null;
            int edge = value(attrs, "et", 4, 0);
            if (edge == 0) return null;
            Integer opacity = value(attrs, "fo", 255, attrs.getValue("fo") == null ? 255 : null);
            if (opacity == null) return null;
            String raw = attrs.getValue("ec");
            Integer rgb = hexColor(raw);
            if (raw != null && rgb == null) return null;
            int color = publisherEdgeColor(rgb, opacity);
            return "#" + Long.toHexString((1L << 32) | Integer.toUnsignedLong(color))
                    .substring(1).toUpperCase(Locale.ROOT);
        } catch (Exception ex) {
            Logger.printException(() -> "readPublisherEdgeColor failure", ex);
            return null;
        }
    }

    static int publisherEdgeColor(@Nullable Integer rgb, int foregroundOpacity) {
        // Preserve the established invisible-spacer guard. Explicit Web edge colors
        // otherwise retain their own alpha; the default follows foreground opacity.
        int alpha = foregroundOpacity == 0 ? 0 : rgb == null ? foregroundOpacity : 255;
        return (alpha << 24) | (rgb == null ? 0x222222 : rgb);
    }

    public static void appendLegacyEmphasis(StringBuilder tags, Object source, boolean closing) {
        if (!CaptionsActive.captions()) return;
        Pen pen = (Pen) source;
        int family = pen.patch_getFontFamily();
        int offset = pen.patch_getScriptOffset();
        int edge = pen.patch_getPenEdge();
        String rawEdgeColor = pen.patch_getPenEdgeColor();
        int edgeColor = 0;
        if (edge > 0 && edge <= 5 && rawEdgeColor != null && !rawEdgeColor.isEmpty()) {
            try {
                edgeColor = Color.parseColor(rawEdgeColor);
                edge = Math.min(edge, 4);
            } catch (IllegalArgumentException ex) {
                Logger.printDebug(() -> "Invalid caption pen edge color");
                edge = 0;
            }
        } else {
            edge = 0;
        }
        int ruby = pen.patch_getRubyPart();
        if (!NativeCaptionRuby.isPart(ruby) || TranslatedCaptionPensPatch.isAutoTranslated()) ruby = 0;
        var style = new LegacyCaptionPen.Style(pen.patch_getSegmentBackground(),
                pen.patch_getLegacyForegroundOpacity() - 1, supportsFont(family) ? family : 0,
                offset == 0 || offset == 2 ? offset : 1, edge, edgeColor, ruby,
                TranslatedCaptionPensPatch.isAutoTranslated() ? 0 : pen.patch_getHorizontalGroup(),
                pen.patch_getCaptionSize() < 0 ? 100 : pen.patch_getCaptionSize(),
                pen.patch_getResolvedPublisherEdgeColor() != null);
        String emphasis = legacyEmphasis(pen.patch_isBold(), pen.patch_isUnderlined(), closing);
        if (!closing) tags.append(emphasis);
        if (!style.isDefault()) tags.append(closing ? "</" : "<").append(LegacyCaptionPen.tag(style)).append('>');
        if (closing) tags.append(emphasis);
    }

    static String legacyEmphasis(boolean bold, boolean underline, boolean closing) {
        if (closing) return underline ? (bold ? "</u></b>" : "</u>") : (bold ? "</b>" : "");
        return bold ? (underline ? "<b><u>" : "<b>") : (underline ? "<u>" : "");
    }

    /** Replace the native publisher size before script spans measure their baseline. */
    public static void applyPublisherSize(Spannable text, Object source) {
        if (!CaptionsActive.captions()) return;
        try {
            if (!(source instanceof Pen pen)) return;
            int size = pen.patch_getCaptionSize();
            if (size < 0 || size >= 100) return;
            for (RelativeSizeSpan span : text.getSpans(0, text.length(), RelativeSizeSpan.class)) {
                // The Rich parser creates one plain size span covering this pen's entire segment.
                if (span.getClass() != RelativeSizeSpan.class || text.getSpanStart(span) != 0
                        || text.getSpanEnd(span) != text.length()) continue;
                int flags = text.getSpanFlags(span);
                text.removeSpan(span);
                text.setSpan(new RelativeSizeSpan(publisherSizeScale(size)), 0, text.length(), flags);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "applyPublisherSize failure", ex);
        }
    }

    public static void applyPen(SpannableStringBuilder text, Object source) {
        if (!CaptionsActive.captions() || Utils.isEmpty(text) || !(source instanceof Pen pen)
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
        if ((edge == 1 || edge == 2) && opacity > 0) {
            try {
                text.setSpan(new AuthorEdge(edge, Color.parseColor(pen.patch_getPenEdgeColor()),
                                Math.min(255, opacity), pen.patch_getResolvedPublisherEdgeColor() != null),
                        0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } catch (IllegalArgumentException ex) {
                Logger.printDebug(() -> "Invalid pen edge color: " + ex.getClass().getSimpleName());
                // Keep the native user edge if the authored color is invalid.
            }
        }
    }

    private static final Pattern OUTLINE_WORDS = Pattern.compile("\\S+");

    static void applyLegacyPen(Spannable text, int start, int end, LegacyCaptionPen.Style style) {
        int flags = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE;
        NativeCaptionRuby.markPart(text, start, end, style.ruby());
        NativeCaptionDirection.markPacked(text, start, end, style.horizontalGroup());
        if (style.background() != null) text.setSpan(style.background(), start, end, flags);
        if (style.opacity() >= 0) text.setSpan(new ForegroundOpacity(style.opacity()), start, end, flags);
        // Android's script spans read the current paint ascent to place the baseline.
        if (style.size() != 100) {
            text.setSpan(new LegacySize(style.size()), start, end, flags);
        }
        TranslatedCaptionPensPatch.applyScriptOffsetToRange(text, start, end, style.offset());
        applyFont(text, start, end, style.font());
        if (style.opacity() == 0 || style.edge() == 0) return;
        int opacity = style.opacity() < 0 ? 255 : style.opacity();
        if (style.edge() == 3) {
            int color = style.edgeColor();
            if (!style.resolvedEdge()) {
                color = (color & 0xFFFFFF) | ((Color.alpha(color) * opacity / 255) << 24);
            }
            final boolean incomplete = applyLegacyOutline(text, start, end, color, opacity,
                    false, CaptionAppearanceStyle.DEFAULT);
            if (incomplete || style.ruby() == 1 || style.ruby() == 4 || style.ruby() == 5) {
                // Preserve unresolved author metadata for indivisible Ruby/directional cells.
                // The ordinary horizontal layout still uses only the native-safe outline spans.
                text.setSpan(new DeferredLegacyOutline(color, opacity, CaptionAppearanceStyle.DEFAULT),
                        start, end, flags);
            }
        } else {
            text.setSpan(new LegacyEdge(style.edge(), style.edgeColor(), opacity, style.resolvedEdge()), start, end, flags);
        }
    }

    static CharSequence resolveLegacyRubyOutline(CharSequence content) {
        return resolveDeferredOutline(content, false);
    }

    static CharSequence resolveLegacyDirectionalOutline(CharSequence content) {
        return resolveDeferredOutline(content, true);
    }

    private static CharSequence resolveDeferredOutline(CharSequence content, boolean directional) {
        if (!(content instanceof Spanned spans)
                || spans.nextSpanTransition(-1, content.length(), DeferredLegacyOutline.class) == content.length()) return content;
        var outlines = spans.getSpans(0, content.length(), DeferredLegacyOutline.class);
        if (outlines.length == 0) return content;
        SpannableString result = new SpannableString(content);
        for (DeferredLegacyOutline outline : outlines) {
            int start = spans.getSpanStart(outline);
            int end = spans.getSpanEnd(outline);
            final boolean incomplete = applyLegacyOutline(result, start, end, outline.color, outline.opacity,
                    directional, outline.appearance);
            if (!incomplete) result.removeSpan(outline);
        }
        return result;
    }

    private static boolean applyLegacyOutline(Spannable text, int start, int end, int color, int opacity,
                                               boolean directional, CaptionAppearanceStyle appearance) {
        var words = OUTLINE_WORDS.matcher(text).region(start, end);
        BreakIterator lineBreaks = BreakIterator.getLineInstance(Locale.ROOT);
        BreakIterator graphemes = directional ? BreakIterator.getCharacterInstance(Locale.ROOT) : null;
        if (graphemes != null) graphemes.setText(text.toString());
        boolean incomplete = false;
        while (words.find()) {
            int wordEnd = words.end();
            int wordStart = legacyOutlineWordStart(text, words.start(), wordEnd);
            // Replacing only part of a word can change shaping and wrapping.
            if (wordStart == wordEnd) continue;
            ReplacementSpan[] replacements = text.getSpans(wordStart, wordEnd, ReplacementSpan.class);
            if (replacements.length == 1 && replacements[0] instanceof LegacyOutline
                    && text.getSpanStart(replacements[0]) <= wordStart
                    && text.getSpanEnd(replacements[0]) >= wordEnd) continue;
            if (!(graphemes != null ? graphemes.isBoundary(wordStart) && graphemes.isBoundary(wordEnd)
                        && isSafeLegacyOutlineRun(text, wordStart, wordEnd)
                    : isWholeLegacyOutlineWord(text, wordStart, wordEnd, lineBreaks))
                    || text.nextSpanTransition(wordStart, wordEnd, MetricAffectingSpan.class) < wordEnd
                    || replacements.length != 0
                    || text.getSpans(wordStart, wordEnd, UnderlineSpan.class).length != 0) {
                incomplete = true;
                continue;
            }
            var colors = text.getSpans(wordStart, wordEnd, ForegroundColorSpan.class);
            Integer foreground = null;
            if (colors.length != 0) {
                foreground = colors[0].getForegroundColor();
                if (!hasUniformLegacyForeground(text, wordStart, wordEnd, foreground)) {
                    incomplete = true;
                    continue;
                }
            }
            var outline = newNativeOutline(null, color);
            if (outline != null) {
                text.setSpan(new LegacyOutline(outline, resolveOutlineForeground(foreground, appearance), opacity),
                        wordStart, wordEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else incomplete = true;
        }
        return incomplete;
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
        if (!isSafeLegacyOutlineRun(text, start, end)) return false;
        // A replacement must not hide ordinary break opportunities, such as between CJK glyphs.
        lineBreaks.setText(text.subSequence(start, end).toString());
        return lineBreaks.next() == end - start;
    }

    static boolean isSafeLegacyOutlineRun(CharSequence text, int start, int end) {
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
        return true;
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
        // Resolve the family against the native row paint before StyleSpan applies
        // bold/italic. Otherwise, a styled default Typeface can look like a user font.
        if (font != null) text.setSpan(new AuthorFont(font, family), start, end,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE | (1 << Spanned.SPAN_PRIORITY_SHIFT));
    }

    /** Filled by the bytecode patch with the same outline span used by Rich captions. */
    @Nullable
    private static ReplacementSpan newNativeOutline(@Nullable Integer foreground, int color) {
        return null;
    }

    private interface LegacyEffect {}

    private record DeferredLegacyOutline(int color, int opacity, CaptionAppearanceStyle appearance)
            implements LegacyEffect {
        DeferredLegacyOutline withAppearance(CaptionAppearanceStyle appearance) {
            return appearance == this.appearance ? this : new DeferredLegacyOutline(color, opacity, appearance);
        }
    }

    static final class LegacyOutline extends ReplacementSpan implements LegacyEffect, CaptionAppearanceStyle.OutlineSpan {
        private final ReplacementSpan nativeOutline;
        @Nullable private final Integer foreground;
        private final int opacity;

        LegacyOutline(ReplacementSpan nativeOutline, @Nullable Integer foreground, int opacity) {
            this.nativeOutline = nativeOutline;
            this.foreground = foreground;
            this.opacity = opacity;
        }

        LegacyOutline withAppearance(CaptionAppearanceStyle appearance) {
            Integer color = resolveOutlineForeground(foreground, appearance);
            return Objects.equals(color, foreground) ? this : new LegacyOutline(nativeOutline, color, opacity);
        }

        @Override
        public int getSize(@NonNull Paint paint, CharSequence text, int start, int end,
                           @Nullable Paint.FontMetricsInt metrics) {
            return nativeOutline.getSize(paint, text, start, end, metrics);
        }

        @Override
        public void draw(@NonNull Canvas canvas, CharSequence text, int start, int end, float x, int top, int y,
                         int bottom, @NonNull Paint paint) {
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

    static float publisherSizeScale(int size) {
        // SRV3 sizes use a quarter of the distance from 100%, including smaller text.
        return 1.0f + ((size - 100) / 100.0f) * 0.25f;
    }

    static final class LegacySize extends RelativeSizeSpan {
        LegacySize(int size) {
            super(publisherSizeScale(size));
        }

        // Native presenters compare spans when deciding whether a window still fits its cue.
        @Override public boolean equals(Object other) {
            return other instanceof LegacySize span && getSizeChange() == span.getSizeChange();
        }

        @Override public int hashCode() {
            return Float.floatToIntBits(getSizeChange());
        }
    }

    static final class ForegroundOpacity extends CharacterStyle implements UpdateAppearance {
        private final int opacity;

        ForegroundOpacity(int opacity) {
            this.opacity = opacity;
        }

        @Override
        public void updateDrawState(TextPaint paint) {
            int alpha = Math.min(paint.getAlpha(), opacity);
            paint.setAlpha(alpha);
            if (alpha == 0) paint.clearShadowLayer();
        }
    }

    public static int readLegacyForegroundOpacity(Attributes attrs) {
        return value(attrs, "fo", 255, -1) + 1;
    }

    public record SegmentBackground(int rgb, int opacity) {
        int resolve(int userColor, CaptionAppearanceStyle appearance) {
            return appearance.lineColor(resolve(userColor), rgb >= 0);
        }

        int resolve(int userColor) {
            final int alpha = opacity < 0 ? 255 : opacity;
            return rgb < 0 ? CaptionAppearanceStyle.withOpacity(userColor, alpha) : rgb | (alpha << 24);
        }
    }

    public static int readHorizontalGroup(Attributes attrs, int inherited) {
        return value(attrs, "hg", 1, inherited);
    }

    public static int readRubyPart(Attributes attrs, int inherited) {
        // Match the Web player's ruby-position mapping (6 under, 7 over).
        int role = value(attrs, "rb", 7, inherited);
        return switch (role) {
            case 6 -> 5;
            case 7 -> 4;
            default -> role;
        };
    }

    @Nullable
    public static SegmentBackground readSegmentBackground(Attributes attrs, @Nullable SegmentBackground inherited) {
        String raw = attrs.getValue("bc");
        int rgb = -1;
        if (raw != null) {
            String hex = raw.startsWith("#") ? raw.substring(1) : raw;
            if (hex.length() == 6 && !hex.startsWith("+")) {
                try {
                    rgb = Integer.parseInt(hex, 16);
                } catch (NumberFormatException ex) {
                    Logger.printDebug(() -> "Invalid caption segment background color");
                    // Keep the inherited color.
                }
            }
        }
        Integer opacity = value(attrs, "bo", 255, null);
        if (rgb < 0 && opacity == null) return inherited;
        return new SegmentBackground(rgb >= 0 || inherited == null ? rgb : inherited.rgb,
                opacity != null ? opacity : inherited == null ? -1 : inherited.opacity);
    }

    static boolean hasSegmentBackgrounds(@Nullable Object cue) {
        return cue instanceof StableCaptionBlocks.Cue nativeCue
                && hasSegmentBackgrounds(nativeCue.patch_getOriginalCaptionFull());
    }

    private static boolean hasSegmentBackgrounds(@Nullable CharSequence text) {
        return text instanceof Spanned spans
                && spans.nextSpanTransition(-1, spans.length(), SegmentBackground.class) < spans.length();
    }

    /**
     * Draws authored backgrounds before both native text passes. The return value is the alpha
     * for the stock row draw when it still needs to run.
     */
    public static int drawSegmentBackgrounds(View row, Canvas canvas, Layout layout, Path rowPath, Paint paint) {
        if (!CaptionsActive.captions()) return paint.getAlpha();
        final int original = paint.getColor();
        try {
            return drawLineBackground(row, canvas, layout, rowPath, paint, original);
        } catch (Exception ex) {
            Logger.printException(() -> "drawSegmentBackgrounds failure", ex);
            return original >>> 24;
        } finally {
            if (paint.getColor() != original) paint.setColor(original);
        }
    }

    private static int drawLineBackground(View row, Canvas canvas, Layout layout, Path rowPath, Paint paint, int original) {
        if (!(row.getParent() instanceof Window window)) return paint.getAlpha();
        CharSequence text = layout.getText();
        boolean styled = hasSegmentBackgrounds(text);
        Object cue = window.patch_getStyledCue();
        final boolean segmented = styled || hasSegmentBackgrounds(cue);
        if (!segmented && window instanceof AlternateWindow) return paint.getAlpha();
        CaptionAppearanceStyle appearance = forCue(cue);
        final boolean hasOverride = appearance.overridesColor(Field.LINE_COLOR, Field.LINE_OPACITY);
        int userColor = window.patch_getUserLineColor();
        final int line = !segmented && original != userColor && paint.getShader() == null
                ? correctSolidLine(original, userColor, cue) : original;
        if (!segmented && !hasOverride && line == original) return paint.getAlpha();
        if (!styled) {
            final int base = segmented ? userColor : line;
            drawRowBackground(canvas, rowPath, paint, hasOverride
                    ? appearance.lineColor(base, !segmented && color(style(cue)) != null) : base);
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
                final boolean antialias = paint.isAntiAlias();
                final int save = canvas.save();
                try {
                    if (((StableCaptionBlocks.Row) row).patch_usesCaptionRowPadding()) {
                        canvas.translate(row.getPaddingLeft(), 0);
                    }
                    // Android selection geometry follows the shaped runs, including bidi and wrapping.
                    paint.setAntiAlias(false);
                    if (!NativeCaptionDirection.drawBackgrounds(canvas, layout, paint, userColor, appearance))
                        drawBackgroundRuns(canvas, layout, new Path(), paint, userColor, appearance);
                } finally {
                    paint.setAntiAlias(antialias);
                    canvas.restoreToCount(save);
                }
            }
        }
        return 0;
    }

    private static int backgroundAt(Spanned text, int start, int end, int defaultColor,
                                    CaptionAppearanceStyle appearance) {
        SegmentBackground[] backgrounds = text.getSpans(start, end, SegmentBackground.class);
        return backgrounds.length == 0 ? appearance.lineColor(defaultColor)
                : backgrounds[0].resolve(defaultColor, appearance);
    }

    static void drawBackgroundRuns(Canvas canvas, Layout layout, Path selection, Paint paint,
                                   int userColor, CaptionAppearanceStyle appearance) {
        CharSequence text = layout.getText();
        for (int start = 0; start < text.length();) {
            int end = text.length();
            int color = appearance.lineColor(userColor);
            if (text instanceof Spanned spans) {
                end = spans.nextSpanTransition(start, end, SegmentBackground.class);
                color = backgroundAt(spans, start, end, userColor, appearance);
            }
            if (Color.alpha(color) != 0) {
                paint.setColor(color);
                drawBackgroundRange(canvas, layout, selection, paint, start, end);
            }
            start = end;
        }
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
                Logger.printDebug(() -> "Could not load caption font: " + ex.getClass().getSimpleName());
                // A missing optional asset should not affect cue parsing.
                Fonts.families[id] = Fonts.DEFAULT;
            }
        }
        return Fonts.families[id];
    }

    private static final class AuthorFont extends MetricAffectingSpan {
        private final Typeface font;
        private final int family;

        AuthorFont(Typeface font, int family) {
            this.font = font;
            this.family = family;
        }

        @Override public void updateDrawState(TextPaint paint) {
            updateMeasureState(paint);
        }

        @Override public void updateMeasureState(@NonNull TextPaint paint) {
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

    // The converter positions fragments inside a fixed-width, dot-delimited row.
    // Do not change ordinary prose or spaces in proportional fonts.
    static boolean isPaddedMonospaceFragment(CharSequence text) {
        int start = 0, end = text.length();
        if (end > 256) return false;
        while (start < end && (text.charAt(start) == '\u200b' || text.charAt(start) == ' ')) start++;
        while (end > start && (text.charAt(end - 1) == '\u200b' || text.charAt(end - 1) == ' ')) end--;
        if (end - start < 7 || text.charAt(start) != '.' || text.charAt(end - 1) != '.'
                || text.charAt(start + 1) != '\u00a0' || text.charAt(start + 2) != '\u00a0'
                || text.charAt(end - 2) != '\u00a0' || text.charAt(end - 3) != '\u00a0') return false;
        boolean visible = false;
        for (int i = start + 1; i < end - 1; i++) {
            char c = text.charAt(i);
            if (c == '\u00a0') continue;
            if (c < ' ' || c > '~') return false;
            visible |= c != ' ';
        }
        return visible;
    }

    private static CharSequence preserveMonospacePadding(CharSequence text) {
        if (!(text instanceof Spanned spans) || !isPaddedMonospaceFragment(text)
                || spans.getSpans(0, text.length(), ReplacementSpan.class).length != 0
                || spans.getSpans(0, text.length(), NativeCaptionRuby.Part.class).length != 0) return text;
        int start = text.toString().indexOf('\u00a0'), end = text.toString().lastIndexOf('\u00a0') + 1;
        AuthorFont[] fonts = spans.getSpans(start, end, AuthorFont.class);
        if (fonts.length != 1 || fonts[0].family != 1 || spans.getSpanStart(fonts[0]) > start
                || spans.getSpanEnd(fonts[0]) < end) return text;
        SpannableString result = new SpannableString(text);
        for (int i = start; i < end;) {
            if (text.charAt(i) != '\u00a0') { i++; continue; }
            int next = i + 1;
            while (next < end && text.charAt(next) == '\u00a0') next++;
            result.setSpan(new MonospacePadding(), i, next, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            i = next;
        }
        return result;
    }

    private static final class MonospacePadding extends ReplacementSpan {
        @Override public int getSize(@NonNull Paint paint, CharSequence text, int start, int end,
                                     @Nullable Paint.FontMetricsInt fm) {
            // Android can shape leading NBSPs with a fallback font even when the
            // selected typeface contains them. Use the actual styled glyph advance.
            return Math.round(paint.measureText("\u00a0") * (end - start));
        }

        @Override public void draw(@NonNull Canvas canvas, CharSequence text, int start, int end,
                                   float x, int top, int y, int bottom, @NonNull Paint paint) {
            // Non-breaking padding has no ink.
        }
    }

    private static class AuthorEdge extends CharacterStyle implements UpdateAppearance {
        @SuppressWarnings("deprecation")
        private static final EmbossMaskFilter bevel = new EmbossMaskFilter(
                new float[]{1, 1, 1}, 0.18f, 9, 2);
        private final int type;
        private final int color;
        private final int opacity;

        private final boolean resolvedAlpha;

        AuthorEdge(int type, int color, int opacity, boolean resolvedAlpha) {
            this.type = type;
            this.color = color;
            this.opacity = opacity;
            this.resolvedAlpha = resolvedAlpha;
        }

        @Override public void updateDrawState(TextPaint paint) {
            if (paint.getStyle() != android.graphics.Paint.Style.FILL
                    || paint.getMaskFilter() != null
                    || (resolvedAlpha && paint.getAlpha() == 0)
                    || (Build.VERSION.SDK_INT >= 29 && paint.getShadowLayerRadius() > 0)) return;
            if (type == 2) paint.setMaskFilter(bevel);
            float offset = type == 4 ? paint.getTextSize() * 0.0625f
                    : Math.max(1f, paint.getTextSize() * 0.065f);
            // A zero radius disables Android's shadow layer.
            int alpha = resolvedAlpha ? Color.alpha(color)
                    : (Color.alpha(color) * Math.min(opacity, paint.getAlpha())) / 255;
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
        LegacyEdge(int type, int color, int opacity, boolean resolvedAlpha) {
            super(type, color, opacity, resolvedAlpha);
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

    @Nullable
    public static WindowStyle readWindowStyle(Attributes attrs, @Nullable WindowStyle inherited) {
        if (!CaptionsActive.captions()) return inherited;
        // Window attributes belong to the delivered cue and do not map source words to target words.
        int alignment = value(attrs, "ju", 2, inherited == null ? -1 : inherited.alignment);
        int printDirection = value(attrs, "pd", 3, inherited == null ? 0 : inherited.printDirection);
        int scrollDirection = value(attrs, "sd", 3, inherited == null ? 0 : inherited.scrollDirection);
        Integer fill = windowColor(attrs, "wfc", inherited == null ? null : inherited.fillColor);
        Integer alpha = value(attrs, "wfo", 255, inherited == null ? null : inherited.fillOpacity);
        int border = value(attrs, "wbt", Integer.MAX_VALUE, inherited == null ? 0 : inherited.border) == 1 ? 1 : 0;
        Integer borderColor = windowColor(attrs, "wbc", inherited == null ? null : inherited.borderColor);
        if (alignment < 0 && printDirection == 0 && scrollDirection == 0
                && fill == null && alpha == null && border == 0) return null;
        return new WindowStyle(alignment, printDirection == 1, fill, alpha, border, borderColor,
                printDirection, scrollDirection,
                printDirection >= 2 && !TranslatedCaptionPensPatch.isAutoTranslated());
    }

    @Nullable
    private static Integer windowColor(Attributes attrs, String name, @Nullable Integer fallback) {
        String raw = attrs.getValue(name);
        // SRV3 XML uses CSS hexadecimal colors; retain the existing numeric representation too.
        if (raw != null && raw.startsWith("#")) {
            Integer rgb = hexColor(raw);
            return rgb == null ? fallback : rgb;
        }
        return value(attrs, name, 0xFFFFFF, fallback);
    }

    private static final Pattern HEX_COLOR = Pattern.compile("#[0-9a-fA-F]{6}");

    @Nullable
    private static Integer hexColor(@Nullable String raw) {
        return raw != null && HEX_COLOR.matcher(raw).matches()
                ? Integer.parseInt(raw.substring(1), 16) : null;
    }

    private static int value(Attributes attrs, String name, int max, int fallback) {
        Integer parsed = parseIntAttribute(attrs, name, max);
        return parsed == null ? fallback : parsed;
    }

    @Nullable
    private static Integer value(Attributes attrs, String name, int max, @Nullable Integer fallback) {
        Integer parsed = parseIntAttribute(attrs, name, max);
        return parsed == null ? fallback : parsed;
    }

    @Nullable
    private static Integer parseIntAttribute(Attributes attrs, String name, int max) {
        String raw = attrs.getValue(name);
        if (raw == null) return null;
        try {
            int value = Integer.parseInt(raw);
            if (value >= 0 && value <= max) return value;
        } catch (NumberFormatException ex) {
            Logger.printDebug(() -> "Invalid caption attribute: " + name);
        }
        return null;
    }

    public static int rowAlignment(@Nullable WindowStyle style) {
        return style == null ? 0 : switch (style.alignment) {
            case 0 -> 1;
            case 1 -> 3;
            case 2 -> 2;
            default -> 0;
        };
    }

    public static int alternateRowAnchor(@Nullable Object cue, int anchor) {
        return switch (rowAlignment(windowStyle(style(cue)))) {
            case 1 -> (anchor & ~7) | 1;
            case 2 -> (anchor & ~7) | 2;
            case 3 -> (anchor & ~7) | 4;
            default -> anchor;
        };
    }

    public static void applyWindowCue(ViewGroup view, List<CharSequence> visible, List<CharSequence> full) {
        if (!CaptionsActive.captions()) return;
        try {
            Window window = (Window) view;
            Object cue = window.patch_getStyledCue();
            CaptionAppearanceStyle appearance = forCue(cue);
            if (appearance.equals(CaptionAppearanceStyle.DEFAULT)) WINDOW_APPEARANCE.remove(view);
            else WINDOW_APPEARANCE.put(view, appearance);
            WindowStyle style = windowStyle(style(cue));
            CaptionViewportPatch.refreshBoundFontSize(view);
            Object protection = protects(cue) ? PublisherCaptionPolicy.ProtectedLine.INSTANCE : null;
            Object alignment = style != null && (style.alignment >= 0 || style.rtl) ? style : null;
            if (protection != null || alignment != null) markLines(visible, full, protection, alignment);
            NativeCaptionDirection.markSingleRow(view, visible, full, style);
            NativeCaptionDirection.bindMultiRow(view, visible, full, style, cue);
            var frame = cue instanceof StableCaptionBlocks.Cue nativeCue ? nativeCue.patch_getBlockFrame() : null;
            if (CaptionProfiles.independent() && isNativePairFrame(frame)) {
                markLines(visible, full, frame);
            }
            if ((style != null && style.paintsWindow()) || view.getBackground() instanceof AuthorWindowBackground
                    || appearance.overridesColor(Field.WINDOW_COLOR, Field.WINDOW_OPACITY)) {
                view.setBackgroundColor(window.patch_getUserWindowColor());
            }
        } catch (Exception ex) {
            Logger.printException(() -> "applyWindowCue failure", ex);
        }
    }

    public static CharSequence prepareRowText(View row, CharSequence text, int userEdge) {
        if (!CaptionsActive.captions()) return text;
        try {
            return styleRowText(row, text, userEdge);
        } catch (Exception ex) {
            Logger.printException(() -> "prepareRowText failure", ex);
            return text;
        }
    }

    private static CharSequence styleRowText(View row, CharSequence text, int userEdge) {
        Object cue = row.getParent() instanceof Window window ? window.patch_getStyledCue() : null;
        final boolean publisher = protects(cue) || PublisherCaptionPolicy.protectsText(text);
        CaptionAppearanceStyle appearance = forCue(cue, text, publisher);
        if (appearance.hasOutline() && (userEdge != 0
                || (text instanceof Spanned spans && !CaptionAppearanceStyle.canDrawOutline(spans)))) {
            appearance = appearance.with(Field.SHADOW, -1);
        }
        if (text instanceof Spanned styled
                && styled.nextSpanTransition(-1, text.length(), AuthorFont.class) < text.length()
                && appearance.hasFontOverride()) {
            // Remove only publisher font spans, before Ruby/directional layout consumes them.
            SpannableString adjusted = new SpannableString(text);
            for (AuthorFont font : adjusted.getSpans(0, text.length(), AuthorFont.class)) {
                adjusted.removeSpan(font);
            }
            text = adjusted;
        }
        if (text instanceof Spanned styled) {
            RichOutline[] richOutlines = styled.nextSpanTransition(-1, text.length(), RichOutline.class) < text.length()
                    ? styled.getSpans(0, text.length(), RichOutline.class) : null;
            boolean hasRichOutlines = richOutlines != null;
            LegacyEffect[] effects = styled.getSpans(0, text.length(), LegacyEffect.class);
            boolean hasSoftShadow = styled.nextSpanTransition(-1, text.length(), RichSoftShadow.class) < text.length();
            final boolean overrideEdge = userEdge != 0 || appearance.get(Field.SHADOW) >= 0;
            if (hasRichOutlines) {
                text = applyRichOutlines((Spanned) text, richOutlines, appearance,
                        overrideEdge);
            }
            if (overrideEdge || (effects.length != 0 && appearance.changesText())) {
                SpannableString adjusted = new SpannableString(text);
                // Publisher outlines are kept and only follow a text color or opacity override.
                final boolean recolorOutlines = publisher
                        && appearance.overridesColor(Field.TEXT_COLOR, Field.TEXT_OPACITY);
                for (LegacyEffect effect : effects) {
                    final boolean outline = effect instanceof LegacyOutline || effect instanceof DeferredLegacyOutline;
                    if (overrideEdge || (outline && !publisher)) {
                        adjusted.removeSpan(effect);
                    } else if (outline && recolorOutlines) {
                        // Ruby and vertical cells can materialize their outline after the row is styled.
                        LegacyEffect replacement = effect instanceof LegacyOutline legacy
                                ? legacy.withAppearance(appearance)
                                : ((DeferredLegacyOutline) effect).withAppearance(appearance);
                        if (replacement == effect) continue;
                        final int start = adjusted.getSpanStart(effect);
                        final int end = adjusted.getSpanEnd(effect);
                        final int flags = adjusted.getSpanFlags(effect);
                        adjusted.removeSpan(effect);
                        adjusted.setSpan(replacement, start, end, flags);
                    }
                }
                if (overrideEdge) {
                    for (AuthorEdge edge : adjusted.getSpans(0, text.length(), AuthorEdge.class)) {
                        adjusted.removeSpan(edge);
                    }
                }
                text = adjusted;
            }
            if (hasSoftShadow) text = suppressRichSoftShadows((Spanned) text,
                    overrideEdge);
        }
        text = appearance.applyText(NativeCaptionRuby.layoutText(preserveMonospacePadding(text), appearance));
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
                                                   boolean removeEdge) {
        SpannableString result = null;
        for (RichOutline outline : outlines) {
            Integer original = outline.patch_getOutlineForeground();
            int edge = outline.patch_getOutlineColor();
            Integer foreground = resolveOutlineForeground(original, appearance);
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
    static Integer resolveOutlineForeground(@Nullable Integer authored,
                                            CaptionAppearanceStyle appearance) {
        if (appearance == CaptionAppearanceStyle.DEFAULT || authored == null || (authored >>> 24) == 0)
            return authored;
        return appearance.foregroundColor(authored);
    }

    static SpannableString markedText(CharSequence text, Object... markers) {
        SpannableString marked = new SpannableString(text);
        for (Object marker : markers) {
            if (marker != null) marked.setSpan(marker, 0, marked.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return marked;
    }

    private static void markLines(List<CharSequence> visible, List<CharSequence> full, Object... markers) {
        for (List<CharSequence> lines : visible == full ? List.of(visible) : List.of(visible, full)) {
            for (int i = 0, count = lines.size(); i < count; i++) {
                CharSequence line = lines.get(i);
                if (Utils.isNotEmpty(line)) lines.set(i, markedText(line, markers));
            }
        }
    }

    public static boolean applyWindowBackground(ViewGroup view, int userColor) {
        if (!CaptionsActive.captions()) return false;
        try {
            Window window = (Window) view;
            window.patch_setUserWindowColor(userColor);
            WindowStyle style = windowStyle(style(window.patch_getStyledCue()));
            CaptionAppearanceStyle appearance = forCue(window.patch_getStyledCue());
            final boolean override = appearance.overridesColor(Field.WINDOW_COLOR, Field.WINDOW_OPACITY);
            if (!override && (style == null || !style.paintsWindow())) return false;
            final int fill = style == null ? appearance.windowColor(userColor)
                    : resolveWindowFill(style, userColor, appearance);
            final int border = style != null && style.border == 1 ? 0xFF000000 | (style.borderColor == null ? 0xFFFFFF : style.borderColor) : 0;
            if (!override && Color.alpha(fill) == 0 && border == 0 && userColor == 0) return false;
            if (view.getBackground() instanceof AuthorWindowBackground current) {
                current.apply(fill, border);
            } else {
                AuthorWindowBackground background = new AuthorWindowBackground(view.getResources().getDisplayMetrics().density);
                background.apply(fill, border);
                view.setBackground(background);
            }
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "applyWindowBackground failure", ex);
            return false;
        }
    }

    static int resolveWindowFill(WindowStyle style, int userColor, CaptionAppearanceStyle appearance) {
        return appearance.windowColor(resolveWindowFill(style, userColor), style.fillColor != null);
    }

    static int resolveWindowFill(WindowStyle style, int userColor) {
        if (style.fillColor == null) {
            return style.fillOpacity == null ? userColor : CaptionAppearanceStyle.withOpacity(userColor, style.fillOpacity);
        }
        return style.fillColor | ((style.fillOpacity == null ? 255 : style.fillOpacity) << 24);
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

    /** CSS left/right are physical sides, not paragraph-relative alignment. */
    static Layout.Alignment publisherLayoutAlignment(WindowStyle style, Layout.Alignment fallback) {
        return switch (style.alignment) {
            case 0 -> style.rtl ? Layout.Alignment.ALIGN_OPPOSITE : Layout.Alignment.ALIGN_NORMAL;
            case 1 -> style.rtl ? Layout.Alignment.ALIGN_NORMAL : Layout.Alignment.ALIGN_OPPOSITE;
            case 2 -> Layout.Alignment.ALIGN_CENTER;
            default -> fallback;
        };
    }

    @Nullable
    static StaticLayout layout(CharSequence text, TextPaint paint, int width, Layout.Alignment alignment,
                               float spacingMult, float spacingAdd, boolean includePad) {
        if (!(text instanceof Spanned spans)
                || spans.nextSpanTransition(-1, text.length(), WindowStyle.class) == text.length()) return null;
        WindowStyle[] styles = spans.getSpans(0, text.length(), WindowStyle.class);
        if (styles.length == 0) return null;
        WindowStyle style = styles[0];
        Layout.Alignment authorAlignment = publisherLayoutAlignment(style, alignment);
        if (!style.rtl && (style.printDirection != 0 || style.alignment < 0
                || (style.alignment == 2 && authorAlignment == alignment))) return null;
        return StaticLayout.Builder.obtain(text, 0, text.length(), paint, width)
                .setTextDirection(style.rtl ? TextDirectionHeuristics.RTL
                        : style.alignment == 2 ? TextDirectionHeuristics.FIRSTSTRONG_LTR : TextDirectionHeuristics.LTR)
                .setAlignment(authorAlignment)
                .setLineSpacing(spacingAdd, spacingMult)
                .setIncludePad(includePad)
                .build();
    }
}
