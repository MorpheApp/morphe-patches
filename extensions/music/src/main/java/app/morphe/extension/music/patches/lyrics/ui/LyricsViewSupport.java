/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3851
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import static app.morphe.extension.shared.StringRef.str;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ArgbEvaluator;
import android.animation.TimeInterpolator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Paint;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.ClickableSpan;
import android.util.SparseArray;
import android.util.TypedValue;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.requests.LyricsRequests;
import app.morphe.extension.music.patches.lyrics.derive.LyricsTuningConfig;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.settings.preference.LyricsTargetLanguagePreference;
import app.morphe.extension.shared.ui.Dim;

/** All of it is static and reads no state of its own, which is why it lives outside the view. */
public final class LyricsViewSupport {

    /** Lines other than the active one shrink a little, on top of dimming. */
    static float ACTIVE_LINE_SCALE = 1.0f;
    static float INACTIVE_LINE_SCALE = 0.93f;
    static float INACTIVE_LINE_ALPHA = 0.35f;
    /** Every line while the lyrics are scrolled by hand, so all of them read alike. */
    static float BROWSING_LINE_ALPHA = 0.60f;
    /** Compose LinearOutSlowInEasing. */
    static final TimeInterpolator LINEAR_OUT_SLOW_IN =
            new PathInterpolator(0f, 0f, 0.2f, 1f);
    /** The Compose FastOutSlowInEasing. */
    static final TimeInterpolator FAST_OUT_SLOW_IN =
            new PathInterpolator(0.4f, 0f, 0.2f, 1f);
    /** The CSS ease curve, which line looks and the instrumental break dots change along. */
    static final TimeInterpolator EASE =
            new PathInterpolator(0.25f, 0.1f, 0.25f, 1f);
    private static final float FOOTER_ALPHA = 0.6f;
    private static final long HIGHLIGHT_FADE_DURATION_MILLISECONDS = 320;
    private static final String LYRICS_SOURCE_KEY = "morphe_music_lyrics_source_label";
    private static final float FOOTER_TEXT_SIZE_SP = 16;
    private static final float BACKGROUND_TEXT_SIZE_FACTOR = 0.7f;
    private static final float SECTION_TAG_TEXT_SIZE_FACTOR = 0.42f;
    private static final float SECTION_DOT_INSET_FACTOR = 0.18f;
    private static final ArgbEvaluator BUTTON_COLOR_EVALUATOR = new ArgbEvaluator();

    static void onTuningChanged() {
        LyricsTuningConfig.Scale sc = LyricsTuningConfig.get().scale();
        ACTIVE_LINE_SCALE = sc.activeLine();
        INACTIVE_LINE_SCALE = sc.inactiveLine();
        INACTIVE_LINE_ALPHA = sc.inactiveAlpha();
        BROWSING_LINE_ALPHA = sc.browseAlpha();
    }

    private LyricsViewSupport() {
    }

    /** Bolds a paint for lyrics (using the active custom lyrics font when set). */
    static void applyLyricsBoldPaint(Paint paint) {
        paint.setTypeface(LyricsFontManager.mainTypeface());
        paint.setFlags(paint.getFlags()
                | Paint.ANTI_ALIAS_FLAG
                | Paint.SUBPIXEL_TEXT_FLAG
                | Paint.LINEAR_TEXT_FLAG);
        paint.setFontVariationSettings(LyricsFontManager.mainFontVariation());
        paint.setFakeBoldText(false);
    }

    /** Draws a line a little tighter, except a joining script, which spacing would break apart. */
    static float lineLetterSpacing(@Nullable CharSequence text, float textSizeSp) {
        return LyricsTextUtils.containsJoiningScript(text) ? 0f : -0.5f / Math.max(12f, textSizeSp);
    }

    static int leadingRegionSize(Layout layout, int start, int end) {
        if (start != 0 || end <= start || end > layout.getText().length()) {
            return 0;
        }
        return layout.getLineBottom(layout.getLineForOffset(end - 1));
    }

    /**
     * The words the karaoke pass paints for one line.
     *
     * <p>An only mode drops the original and measures its reading against the text it draws, so the
     * reading's words already sit on the {@code originalStart} base and the originals are not in that text
     * at all; a plain mode keeps the original, which is the base {@link #withReading} moves the reading's
     * onto. Deciding by the reading alone would rob a plain mode of the words it paints.
     */
    static List<WordTiming> wordSpansFor(
            LyricsSpanBuilder.BuildResult result, boolean only,
            List<WordTiming> lineTimings) {
        if (!only) {
            // Syllable readings are drawn by the view from the same timings that light the lyric.
            if (result.showSyllableRomanization()) {
                return result.readingSpans();
            }
            // Keep lyric timings plain-mode identical; appending a reading lost word highlighting.
            return lineTimings;
        }
        List<WordTiming> reading = withMainWordGroups(result.readingSpans(), lineTimings);
        return reading == null || reading.isEmpty() ? Collections.emptyList() : reading;
    }

    /** Reading timings offset into the combined text, separate from the lyric's. */
    static List<WordTiming> readingSpansFor(
            LyricsSpanBuilder.BuildResult result, boolean only,
            List<WordTiming> lineTimings) {
        if (result.showSyllableRomanization() || only) {
            return Collections.emptyList();
        }
        return withReading(lineTimings, result,
                withMainWordGroups(result.readingSpans(), lineTimings));
    }

    /** Copies main word ids onto reading spans so both layers split words alike. */
    private static List<WordTiming> withMainWordGroups(
            @Nullable List<WordTiming> readingSpans, @Nullable List<WordTiming> lineTimings) {
        if (readingSpans == null || readingSpans.isEmpty()
                || lineTimings == null || lineTimings.isEmpty()) {
            return readingSpans;
        }
        List<WordTiming> out = new ArrayList<>(readingSpans.size());
        for (int i = 0; i < readingSpans.size(); i++) {
            WordTiming span = readingSpans.get(i);
            int group = wordGroupAt(span, lineTimings);
            if (group < 0 && i < lineTimings.size()) {
                group = lineTimings.get(i).wordGroup();
            }
            out.add(group == span.wordGroup() ? span : new WordTiming(
                    span.start(), span.end(), span.startMs(), span.endMs(),
                    span.romaji(), span.hasTrailingSpace(), span.ruby(), span.averaged(), group));
        }
        return out;
    }

    private static int wordGroupAt(WordTiming span, List<WordTiming> lineTimings) {
        if (span.startMs() < 0 || span.endMs() <= span.startMs()) {
            return -1;
        }
        int bestGroup = -1;
        long bestOverlap = 0L;
        for (WordTiming timing : lineTimings) {
            if (timing.wordGroup() < 0 || timing.startMs() < 0 || timing.endMs() <= timing.startMs()) {
                continue;
            }
            long overlap = Math.min(span.endMs(), timing.endMs())
                    - Math.max(span.startMs(), timing.startMs());
            if (overlap > bestOverlap) {
                bestOverlap = overlap;
                bestGroup = timing.wordGroup();
            }
        }
        return bestGroup;
    }

    /**
     /** Merge by word id, keeping main and reading spans apart so they cannot merge into one. */
    static List<WordTiming> legacyWordTimings(
            List<WordTiming> timings, int origStart, int romaStart, int romaEnd) {
        List<WordTiming> main = new ArrayList<>(timings.size());
        List<WordTiming> reading = new ArrayList<>();
        for (int i = 0; i < timings.size(); i++) {
            WordTiming wt = timings.get(i);
            final int s = wt.start() + origStart;
            if (romaStart >= 0 && s >= romaStart
                    && (romaEnd <= romaStart || s < romaEnd)) {
                reading.add(wt);
            } else {
                main.add(wt);
            }
        }
        List<WordTiming> out = new ArrayList<>(timings.size());
        out.addAll(mergeByWordGroup(main));
        out.addAll(mergeByWordGroup(reading));
        return out;
    }

    static List<WordTiming> combinedWordTimings(
            List<WordTiming> main, @Nullable List<WordTiming> reading) {
        List<WordTiming> out = new ArrayList<>(main.size()
                + (reading != null ? reading.size() : 0));
        out.addAll(mergeByWordGroup(main));
        if (reading != null && !reading.isEmpty()) {
            out.addAll(mergeByWordGroup(reading));
        }
        return out;
    }

    static List<WordTiming> mergeByWordGroup(List<WordTiming> timings) {
        List<WordTiming> out = new ArrayList<>(timings.size());
        List<Integer> groupAt = new ArrayList<>();
        for (int i = 0; i < timings.size(); i++) {
            WordTiming wt = timings.get(i);
            final int group = wt.wordGroup();
            if (group < 0) {
                out.add(wt);
                groupAt.add(-1);
                continue;
            }
            int at = groupAt.indexOf(group);
            if (at < 0) {
                out.add(wt);
                groupAt.add(group);
                continue;
            }
            WordTiming prev = out.get(at);
            out.set(at, new WordTiming(
                    Math.min(prev.start(), wt.start()), Math.max(prev.end(), wt.end()),
                    earlier(prev.startMs(), wt.startMs()), Math.max(prev.endMs(), wt.endMs()),
                    prev.romaji() != null ? prev.romaji() : wt.romaji(),
                    prev.hasTrailingSpace() || wt.hasTrailingSpace(),
                    prev.ruby() != null ? prev.ruby() : wt.ruby(),
                    prev.averaged() || wt.averaged(), group));
        }
        return out;
    }

    private static long earlier(long a, long b) {
        if (a < 0L) return b;
        if (b < 0L) return a;
        return Math.min(a, b);
    }

    /**
     * Puts the reading's words on the line's offset base: the view adds {@code originalTextStart} to
     * every offset it is given, and the reading sits elsewhere in the text, so its offsets move by the
     * difference.
     */
    static List<WordTiming> withReading(
            List<WordTiming> lineTimings,
            LyricsSpanBuilder.BuildResult result) {
        return withReading(lineTimings, result, result.readingSpans());
    }

    static List<WordTiming> withReading(
            List<WordTiming> lineTimings,
            LyricsSpanBuilder.BuildResult result,
            @Nullable List<WordTiming> readingSpans) {
        if (readingSpans == null || readingSpans.isEmpty() || result.romaStart() < 0) {
            return Collections.emptyList();
        }
        final int shift = result.romaStart() - result.originalStart();
        List<WordTiming> shifted = new ArrayList<>(readingSpans.size());
        for (WordTiming span : readingSpans) {
            shifted.add(new WordTiming(
                    span.start() + shift, span.end() + shift, span.startMs(), span.endMs(),
                    null, span.hasTrailingSpace(), null, span.averaged(), span.wordGroup()));
        }
        return shifted;
    }

    /* Eases the highlight between lines the way the built-in panel does, shrinking the dimmed ones. */

    /**
     * {@return true while a word-synced line should paint unswept text at the dimmed unsung alpha}
     *
     * <p>Karaoke highlights only the word currently being sung, so completed lines keep their
     * unsung alpha through completion and deactivation fade-out instead of snapping to
     * {@code lookCurAlpha}.</p>
     */
    static boolean shouldDimBaseForWordSweep(
            int unsungColor,
            boolean hasTimings,
            boolean sweepEnabled,
            boolean allSung,
            boolean activeLine,
            boolean lookAnimating,
            boolean karaokeMode) {
        return unsungColor != 0
                && hasTimings
                && sweepEnabled
                && (!allSung || karaokeMode)
                && (activeLine || lookAnimating);
    }

    /** {@return main text alpha for base layout rendering on a word-synced line} */
    static float resolveUnsungMainAlpha(
            boolean lineLookInitialized,
            boolean hasWordSweep,
            float lookCurUnsungAlpha,
            float lookCurAlpha,
            boolean dimUninitialized,
            float baseTextAlpha,
            float lineAlpha) {
        if (lineLookInitialized) {
            return hasWordSweep ? lookCurUnsungAlpha : lookCurAlpha;
        }
        return (dimUninitialized ? LyricsColors.UNSUNG_ALPHA : baseTextAlpha / 255f) * lineAlpha;
    }

    /** {@return the alpha of an inactive line this many lines from the sung one, in spotlight mode} */
    static float spotlightAlpha(int distance) {
        LyricsTuningConfig.Scale sc = LyricsTuningConfig.get().scale();
        float[] a = sc.spotlightAlphas();
        int idx = Math.min(distance, a.length - 1);
        if (idx < 0) idx = 0;
        return a[idx];
    }

    /** Relaxed scrolling only applies on top of spring scrolling. */
    static boolean isRelaxScrollEnabled() {
        return Settings.LYRICS_SPRING_SCROLL.get() && Settings.LYRICS_RELAX_SCROLL.get();
    }

    /** Relaxed scrolling keeps inactive lines full size. */
    static boolean isLineScaleDisabled() {
        return !Settings.LYRICS_LINE_SCALE.get() || isRelaxScrollEnabled();
    }

    /** {@return the scale of an inactive line this many lines from the sung one, in spotlight mode} */
    static float spotlightScale(int distance) {
        LyricsTuningConfig.Scale sc = LyricsTuningConfig.get().scale();
        float[] s = sc.spotlightScales();
        // Keep the original mapping: distance 0/1 -> first two, 2/3 -> next two, 4 -> fifth, rest -> last.
        int idx;
        if (distance <= 1) idx = Math.min(distance, 1);
        else if (distance <= 3) idx = 2 + Math.min(distance - 2, 1);
        else if (distance == 4) idx = 4;
        else idx = s.length - 1;
        if (idx >= s.length) idx = s.length - 1;
        if (idx < 0) idx = 0;
        return s[idx];
    }

    static void fadeTo(TextView lineView, float alpha) {
        if (!(lineView instanceof LyricsLineView view)) {
            return;
        }
        if (view.isSecondary()) {
            // A background vocal shows and hides with its own expansion instead.
            if (view.fadeAnimator != null) {
                view.fadeAnimator.cancel();
                view.fadeAnimator = null;
            }
            view.lineAlpha = 1f;
            view.fadeTargetAlpha = 1f;
            return;
        }
        // Called on every highlight tick, so a fade already heading here is left to finish.
        if (view.fadeAnimator != null && Math.abs(view.fadeTargetAlpha - alpha) < 0.005f) {
            return;
        }
        if (view.fadeAnimator != null) {
            view.fadeAnimator.cancel();
            view.fadeAnimator = null;
        }
        view.fadeTargetAlpha = alpha;
        final float targetScale = (alpha >= 1f || isLineScaleDisabled()) ? ACTIVE_LINE_SCALE : INACTIVE_LINE_SCALE;
        final float startAlpha = view.lineAlpha;
        final float startScale = view.lineScale;
        if (Math.abs(startAlpha - alpha) < 0.01f && Math.abs(startScale - targetScale) < 0.005f) {
            view.lineAlpha = alpha;
            view.lineScale = targetScale;
            applyLineScaleTransform(view, targetScale);
            view.invalidate();
            return;
        }
        ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(HIGHLIGHT_FADE_DURATION_MILLISECONDS);
        animator.setInterpolator(FAST_OUT_SLOW_IN);
        animator.addUpdateListener(animation -> {
            final float t = (float) animation.getAnimatedValue();
            view.lineAlpha = startAlpha + (alpha - startAlpha) * t;
            view.lineScale = startScale + (targetScale - startScale) * t;
            applyLineScaleTransform(view, view.lineScale);
            view.invalidate();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (view.fadeAnimator == animation) {
                    view.fadeAnimator = null;
                }
            }
        });
        view.fadeAnimator = animator;
        animator.start();
    }

    static void applyLineScaleTransform(LyricsLineView view, float scale) {
        if (view.isSecondary()) {
            return;
        }
        final int w = view.getWidth();
        final int h = view.getHeight();
        if (w > 0) {
            final boolean isEnd = view.isRightAligned();
            view.setPivotX(view.isCentered() ? w / 2f : (isEnd ? w - view.getPaddingRight() : view.getPaddingLeft()));
        }
        if (h > 0) {
            view.setPivotY(h * 0.5f);
        }
        view.setScaleX(scale);
        view.setScaleY(scale);
    }

    static void applyFooterStyle(TextView footer) {
        footer.setTextSize(TypedValue.COMPLEX_UNIT_SP, FOOTER_TEXT_SIZE_SP);
        footer.setTextColor(LyricsColors.secondaryTextColor());
        footer.setTypeface(LyricsFontManager.regularOrMainTypeface());
        // The secondary color alone is brighter than the app draws this line, which
        // sits dimmer than even the inactive lyrics above it.
        footer.setAlpha(FOOTER_ALPHA);
    }

    /**
     * Bottom padding below the footer text so the last lines and credits stay clear of the pinned
     * bottom controls without letting manual or automatic scroll push all text off-screen.
     */
    static int computeFooterBottomPaddingPx(
            int viewportHeightPx,
            int footerTopPaddingPx,
            int footerContentHeightPx,
            int containerBottomPaddingPx,
            int anchorPx,
            int minToolbarClearancePx,
            int preferredToolbarClearancePx) {
        final int safeMin = Math.max(0, minToolbarClearancePx);
        final int safePreferred = Math.max(safeMin, preferredToolbarClearancePx);
        if (viewportHeightPx <= 0) {
            return safePreferred;
        }
        final int proportional = Math.round(viewportHeightPx * 0.25f);
        final int toolbarRoom = Math.max(safeMin, Math.min(safePreferred, proportional));
        final int maxAnchorRoom = Math.max(0,
                viewportHeightPx - Math.max(0, anchorPx)
                        - Math.max(0, footerTopPaddingPx)
                        - Math.max(0, footerContentHeightPx)
                        - Math.max(0, containerBottomPaddingPx));
        return Math.min(toolbarRoom, Math.max(safeMin, maxAnchorRoom));
    }

    /**
     * Clamps a desired scroll offset against the scrollable range, including any pending gap or
     * secondary-vocal height changes that have not been committed by layout yet.
     */
    static int clampScrollTargetY(
            int rawTargetY,
            int viewportHeightPx,
            int linesHeightPx,
            int pendingDeltaPx) {
        if (viewportHeightPx <= 0 || linesHeightPx <= 0) {
            return Math.max(0, rawTargetY);
        }
        final int projectedLinesHeight = Math.max(0, linesHeightPx + pendingDeltaPx);
        final int maxScroll = Math.max(0, projectedLinesHeight - viewportHeightPx);
        return Math.max(0, Math.min(maxScroll, rawTargetY));
    }

    public static int lineTextSizeSp(boolean isBackground, int textSize) {
        return isBackground
                ? Math.round(textSize * BACKGROUND_TEXT_SIZE_FACTOR)
                : textSize;
    }

    static int currentTextSizeSp(boolean fullscreen) {
        boolean separate = Settings.LYRICS_TEXT_COLOR_SEPARATE.get();
        return (fullscreen && separate ? Settings.LYRICS_FULLSCREEN_TEXT_SIZE : Settings.LYRICS_TEXT_SIZE).get();
    }

    static int sectionTagTextSizeSp() {
        return sectionTagTextSizeSp(Settings.LYRICS_TEXT_SIZE.get());
    }

    static int sectionTagTextSizeSp(int textSizeSp) {
        return Math.round(textSizeSp * SECTION_TAG_TEXT_SIZE_FACTOR);
    }

    static int scaledPixels(@NonNull Context context, float factor) {
        return scaledPixels(context, factor, Settings.LYRICS_TEXT_SIZE.get());
    }

    static int scaledPixels(@NonNull Context context, float factor, int textSizeSp) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
                textSizeSp * factor,
                context.getResources().getDisplayMetrics()));
    }

    static int sectionTagPaddingHorizontal(@NonNull Context context) {
        return scaledPixels(context, LyricsPanelView.SECTION_TAG_PADDING_HORIZONTAL_FACTOR);
    }

    static int sectionTagPaddingHorizontal(@NonNull Context context, int textSizeSp) {
        return scaledPixels(context, LyricsPanelView.SECTION_TAG_PADDING_HORIZONTAL_FACTOR, textSizeSp);
    }

    static int sectionDotInset(@NonNull Context context) {
        return scaledPixels(context, SECTION_DOT_INSET_FACTOR);
    }

    static void fadeDualButtonOut(View button) {
        button.animate().alpha(0f).scaleX(0.6f).scaleY(0.6f)
                .setDuration(LyricsPanelView.BUTTON_STATE_FADE_MILLISECONDS).start();
    }

    /** So the next merge starts from whole again. */
    static void resetDualButton(View button) {
        button.animate().cancel();
        button.setAlpha(1f);
        button.setScaleX(1f);
        button.setScaleY(1f);
    }

    static void fadeDualButtonIn(View button) {
        button.setAlpha(0f);
        button.setScaleX(0.6f);
        button.setScaleY(0.6f);
        button.animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setDuration(LyricsPanelView.BUTTON_STATE_FADE_MILLISECONDS).start();
    }

    /**
     * Eases a button between its two colors: pill, label and icon change at once, so a single animator
     * drives all of them.
     */
    static void fadeButtonColors(TextView button, int background, int foreground) {
        // The tag is free on these buttons and keeps the running animator with its view.
        if (button.getTag() instanceof ValueAnimator running) {
            running.cancel();
        }

        GradientDrawable pill;
        if (button.getBackground() instanceof GradientDrawable existing) {
            pill = existing;
        } else {
            pill = new GradientDrawable();
            pill.setShape(GradientDrawable.RECTANGLE);
            pill.setCornerRadius(Dim.dp20);
            button.setBackground(pill);
        }

        ColorStateList pillColor = pill.getColor();
        final int fromBackground = pillColor == null ? background : pillColor.getDefaultColor();
        final int fromForeground = button.getCurrentTextColor();
        // All of them: the dual pill's far twin would keep the inactive tint while it is up.
        Drawable[] icons = button.getCompoundDrawablesRelative();

        // Nothing to ease from before the panel is on screen, or when nothing changed.
        if (!button.isAttachedToWindow()
                || (fromBackground == background && fromForeground == foreground)) {
            setButtonColors(button, pill, icons, background, foreground);
            return;
        }

        ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(LyricsPanelView.BUTTON_STATE_FADE_MILLISECONDS);
        animator.addUpdateListener(update -> {
            final float fraction = update.getAnimatedFraction();
            setButtonColors(button, pill, icons,
                    (int) BUTTON_COLOR_EVALUATOR.evaluate(fraction, fromBackground, background),
                    (int) BUTTON_COLOR_EVALUATOR.evaluate(fraction, fromForeground, foreground));
        });
        button.setTag(animator);
        animator.start();
    }

    static void setButtonColors(TextView button, GradientDrawable pill,
                                @NonNull Drawable[] icons, int background, int foreground) {
        pill.setColor(background);
        button.setTextColor(foreground);
        for (Drawable icon : icons) {
            if (icon != null) {
                icon.mutate().setTint(foreground);
            }
        }
        button.invalidate();
    }

    static boolean hasTranslation(@Nullable List<String> translated, List<LyricsLine> originals) {
        if (translated == null) {
            return false;
        }
        final int size = Math.min(translated.size(), originals.size());
        for (int i = 0; i < size; i++) {
            String text = translated.get(i);
            if (text != null && !text.isEmpty() && !text.equals(originals.get(i).text())) {
                return true;
            }
        }
        return false;
    }

    static String displayProviderName(@Nullable String providerName) {
        if (providerName == null) return null;
        return switch (providerName) {
            case "SpicyLyrics" -> "Spicy Lyrics";
            default -> providerName;
        };
    }

    static CharSequence sourceText(String providerName, boolean translated,
                                   boolean translatedFromGoogle, boolean translatedFromAI, @Nullable String translatedAiModel,
                                   boolean romanized, boolean romanizedFromGoogle, boolean romanizedFromAI, boolean romanizedFromEmbedded,
                                   @Nullable String romanizedAiModel, OnlyModeState.Mode onlyMode,
                                   @Nullable String romanizedLocalDictionary,
                                   @Nullable Runnable onTranslationLanguage,
                                   @Nullable Runnable onRomanizationLanguage,
                                   @Nullable Runnable onSourceClicked) {
        SpannableStringBuilder text = new SpannableStringBuilder();
        appendSourceLine(text, String.format(str(LYRICS_SOURCE_KEY), displayProviderName(providerName)), onSourceClicked);

        if (onlyMode != OnlyModeState.Mode.ROMA) {
            if (translated && translatedFromGoogle) {
                appendLink(text, str("morphe_music_lyrics_translated_by_google"),
                        true, onTranslationLanguage);
            } else if (translated && translatedFromAI && translatedAiModel != null) {
                appendLink(text, String.format(str("morphe_music_lyrics_translated_by_ai"),
                        translatedAiModel), true, onTranslationLanguage);
            }
        }
        if (onlyMode != OnlyModeState.Mode.TRANS) {
            final String rubyProvider = LyricsTargetLanguagePreference.rubyProviderLabel();
            String source = null;
            if (LyricsRequests.isRomanizationOff()) {
                // No romanization, so the ruby takes its place.
                if (rubyProvider != null) {
                    source = String.format(str("morphe_music_lyrics_romanized_by"), rubyProvider);
                }
            } else if (romanized) {
                if (romanizedFromGoogle) {
                    source = str("morphe_music_lyrics_romanized_by_google");
                } else if (romanizedFromAI && romanizedAiModel != null) {
                    source = String.format(str("morphe_music_lyrics_romanized_by"), romanizedAiModel);
                } else if (romanizedLocalDictionary != null) {
                    // Named and nothing more: the licenses are in the licenses dialog.
                    source = String.format(str("morphe_music_lyrics_romanized_by"),
                            romanizedLocalDictionary);
                } else if (romanizedFromEmbedded && rubyProvider != null) {
                    source = String.format(str("morphe_music_lyrics_romanized_by"), rubyProvider);
                }
                if (source != null && rubyProvider != null && !source.contains(rubyProvider)) {
                    source = str("morphe_music_lyrics_with_ruby_provider", source, rubyProvider);
                }
            }
            if (source != null) {
                appendLink(text, source, false, onRomanizationLanguage);
            }
        }
        return text;
    }

    /** Appends a source line that opens its URL, not a language picker. */
    private static void appendSourceLine(SpannableStringBuilder out, String line, Runnable onSource) {
        out.append(line);
        final int start = out.length() - line.length();
        final int end = out.length();
        out.setSpan(new ClickableSpan() {
            @Override
            public void onClick(@NonNull View widget) {
                if (onSource != null) onSource.run();
            }

            @Override
            public void updateDrawState(@NonNull TextPaint ds) {
                ds.setUnderlineText(false);
            }
        }, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    /** Appends {@code line} as its own line, tappable to open its side's language picker. */
    private static void appendLink(SpannableStringBuilder out, String line, boolean translation,
                                   @Nullable Runnable onPicked) {
        out.append('\n');
        final int start = out.length();
        out.append(line);
        out.setSpan(new LanguageSpan(translation, onPicked), start, out.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    /** A footer line that opens the target language picker for its side. */
    static final class LanguageSpan extends ClickableSpan {
        final boolean translation;
        @Nullable
        final Runnable onPicked;

        LanguageSpan(boolean translation, @Nullable Runnable onPicked) {
            this.translation = translation;
            this.onPicked = onPicked;
        }

        @Override
        public void onClick(View widget) {
            LyricsTargetLanguagePreference.showLanguageDialog(
                    widget.getContext(), translation, onPicked);
        }

        @Override
        public void updateDrawState(TextPaint ds) {
            ds.setUnderlineText(false);
        }
    }

    private static final long BLUR_ANIMATION_DURATION_MS = 300L;
    /** Blur of the lines next to the sung one, relative to the text size. */
    private static final float NEAR_LINE_BLUR_EM = 0.035f;
    /** Blur of every line further away. */
    private static final float FAR_LINE_BLUR_EM = 0.070f;
    private static final SparseArray<RenderEffect> BLUR_EFFECT_CACHE = new SparseArray<>(32);

    /** {@return the blur radius of an inactive line this many lines from the sung one} */
    static float inactiveBlurRadius(int distance, float textSizePx) {
        return (distance <= 1 ? NEAR_LINE_BLUR_EM : FAR_LINE_BLUR_EM) * textSizePx;
    }

    @Nullable
    static RenderEffect getCachedBlurEffect(float radius) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || radius < 0.5f) {
            return null;
        }
        int bucket = Math.min(250, Math.max(5, Math.round(radius * 10f)));
        RenderEffect cached = BLUR_EFFECT_CACHE.get(bucket);
        if (cached == null) {
            float r = bucket / 10f;
            cached = RenderEffect.createBlurEffect(r, r, Shader.TileMode.DECAL);
            BLUR_EFFECT_CACHE.put(bucket, cached);
        }
        return cached;
    }

    /**
     * Manages smooth {@link RenderEffect} blur transitions and deduplicates redundant updates
     * for a single view on Android 12 and later.
     */
    static final class BlurTarget {
        private final View view;
        @Nullable
        private ValueAnimator animator;
        @Nullable
        private RenderEffect currentEffect;
        private float currentRadius;

        BlurTarget(View view) {
            this.view = view;
        }

        void animateTo(float targetRadius, boolean instant, boolean suppressed) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                return;
            }
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
            if (instant || Math.abs(currentRadius - targetRadius) < 0.1f) {
                setRadius(targetRadius, suppressed);
                return;
            }
            ValueAnimator anim = ValueAnimator.ofFloat(currentRadius, targetRadius);
            anim.setDuration(BLUR_ANIMATION_DURATION_MS);
            anim.setInterpolator(EASE);
            anim.addUpdateListener(a -> setRadius((Float) a.getAnimatedValue(), suppressed));
            anim.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    if (animator == animation) {
                        animator = null;
                        setRadius(targetRadius, suppressed);
                    }
                }
            });
            animator = anim;
            anim.start();
        }

        void setRadius(float radius, boolean suppressed) {
            currentRadius = radius;
            refresh(suppressed);
        }

        void refresh(boolean suppressed) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                return;
            }
            RenderEffect effect = (suppressed || currentRadius < 0.5f)
                    ? null
                    : getCachedBlurEffect(currentRadius);
            if (currentEffect == effect) {
                return;
            }
            currentEffect = effect;
            view.setRenderEffect(effect);
        }

        void clearEffect() {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && currentEffect != null) {
                currentEffect = null;
                view.setRenderEffect(null);
            }
        }

        void cancel() {
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
        }
    }
}
