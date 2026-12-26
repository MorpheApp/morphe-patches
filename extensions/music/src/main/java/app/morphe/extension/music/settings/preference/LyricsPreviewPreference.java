/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.music.patches.lyrics.ui.LyricsBackgroundStyle;
import app.morphe.extension.music.patches.lyrics.ui.LyricsBackgroundStyle.PreviewBackground;
import app.morphe.extension.music.patches.lyrics.ui.LyricsFontManager;
import app.morphe.extension.music.patches.lyrics.ui.LyricsSpanBuilder;
import app.morphe.extension.music.patches.lyrics.ui.LyricsViewSupport;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.SettingsPreviewPreference;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

/**
 * Row with lyrics in the text and on the background of the lyrics panel or of fullscreen lyrics.
 * The one of fullscreen lyrics is hidden while they look like the panel.
 */
@SuppressWarnings({"unused", "deprecation"})
public final class LyricsPreviewPreference extends SettingsPreviewPreference {

    private static final int HEIGHT_DP = 224;
    private static final Set<LyricsPreviewPreference> OPEN_PREVIEWS =
            Collections.newSetFromMap(new WeakHashMap<>());

    private final boolean fullscreen = LyricsAppearanceUi.isFullscreenRow(this);
    @Nullable
    private PreviewCard card;

    public LyricsPreviewPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected View createView(Context context) {
        card = new PreviewCard(context);
        OPEN_PREVIEWS.add(this);
        LyricsAppearanceUi.followPhoto(card.row, this::refresh);
        // A hidden row of a list keeps its height, so the hidden view is the one inside it.
        FrameLayout container = new FrameLayout(context);
        container.addView(card.row);
        return container;
    }

    static void refreshOpenPreviews() {
        for (LyricsPreviewPreference pref : OPEN_PREVIEWS) {
            pref.refresh();
        }
    }

    @Override
    protected void refresh() {
        if (card == null) return;

        final boolean shown = !fullscreen || isEnabled();
        card.row.setVisibility(shown ? View.VISIBLE : View.GONE);
        if (shown) {
            card.update(fullscreen);
        }
    }

    private static final class PreviewCard {
        final View row;
        private final View background;
        private final View dynamicBackground;
        private final TextView activeLine;
        private final TextView translation;
        private final TextView nextLine;
        private final TextView backgroundVocal;
        private final TextView backgroundTranslation;

        PreviewCard(Context context) {
            FrameLayout root = LyricsAppearanceUi.createRoundedPreviewFrame(context, HEIGHT_DP);
            background = new View(context);
            root.addView(background);
            dynamicBackground = LyricsBackgroundStyle.createDynamicPreviewView(context);
            root.addView(dynamicBackground);

            LinearLayout lines = new LinearLayout(context);
            lines.setOrientation(LinearLayout.VERTICAL);
            lines.setGravity(Gravity.CENTER_VERTICAL);
            lines.setPadding(Dim.dp16, Dim.dp12, Dim.dp16, Dim.dp12);
            activeLine = addLine(lines, "morphe_music_lyrics_preview_line_active", true, 0);
            translation = addLine(lines, "morphe_music_lyrics_preview_line_translation", false, Dim.dp2);
            nextLine = addLine(lines, "morphe_music_lyrics_preview_line_next", true, Dim.dp6);
            backgroundVocal = addLine(lines, "morphe_music_lyrics_preview_line_background", true, Dim.dp6);
            backgroundTranslation = addLine(lines,
                    "morphe_music_lyrics_preview_line_background_translation", false, Dim.dp2);
            root.addView(lines);
            LyricsAppearanceUi.addPreviewBorder(root, ThemeUtils.getAppForegroundColor());
            row = createRow(root, Dim.dp(HEIGHT_DP));
        }

        private static TextView addLine(LinearLayout lines, String textKey, boolean bold, int topPadding) {
            TextView line = CustomDialog.toSingleLine(new TextView(lines.getContext()));
            line.setText(str(textKey));
            line.setPadding(0, topPadding, 0, 0);
            if (bold) {
                line.setTypeface(null, Typeface.BOLD);
            }
            lines.addView(line);
            return line;
        }

        void update(boolean fullscreen) {
            PreviewBackground style = LyricsBackgroundStyle.resolvePreviewBackground(
                    row.getContext().getApplicationContext(), fullscreen);
            LyricsBackgroundStyle.updateDynamicPreviewView(
                    dynamicBackground, style.useDynamicBlur(), style.animateBlur());
            background.setBackground(style.drawable());

            final int textSize = LyricsViewSupport.currentTextSizeSp(fullscreen);
            final int backgroundTextSize = LyricsViewSupport.lineTextSizeSp(true, textSize);
            final int color = LyricsBackgroundStyle.resolveTextColor(
                    LyricsBackgroundStyle.savedTextColorSlot(fullscreen),
                    LyricsBackgroundStyle.savedCustomTextColor(fullscreen), style.lightSolidBackground());
            Typeface mainFont = LyricsFontManager.mainTypeface();
            Typeface subFont = LyricsFontManager.regularOrMainTypeface();
            String mainVariation = LyricsFontManager.mainFontVariation();
            styleLine(activeLine, textSize, color, 0xFF, mainFont, mainVariation);
            styleLine(translation, textSize * LyricsSpanBuilder.TRANSLATION_RELATIVE_SIZE, color, 0xCC, subFont, null);
            styleLine(nextLine, textSize, color, 0x59, mainFont, mainVariation);
            styleLine(backgroundVocal, backgroundTextSize, color, 0xFF, mainFont, mainVariation);
            styleLine(backgroundTranslation,
                    backgroundTextSize * LyricsSpanBuilder.TRANSLATION_RELATIVE_SIZE, color, 0xCC, subFont, null);
        }

        private static void styleLine(TextView line, float textSize, int color, int alpha,
                                      @Nullable Typeface typeface, @Nullable String fontVariation) {
            line.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSize);
            line.setTextColor(Utils.withAlpha(color, alpha));
            if (typeface != null) {
                line.setTypeface(typeface);
            }
            line.setFontVariationSettings(fontVariation);
        }
    }
}
