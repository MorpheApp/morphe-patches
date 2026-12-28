/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7173
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.preference.Preference;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

import app.morphe.extension.music.patches.lyrics.model.LyricsScrollAnimation;
import app.morphe.extension.music.patches.lyrics.ui.AnimationPreviewView;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.settings.Settings.WordHighlightMode;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.utils.ActivityUtils;

/** Word highlight and scroll animation settings in one dialog with a shared preview. */
@SuppressWarnings({"unused", "deprecation"})
public final class LyricsAnimationPreference extends Preference {

    private record WordOption(WordHighlightMode style, String titleKey, String descriptionKey) {
    }

    private record ScrollOption(LyricsScrollAnimation style, String titleKey, String descriptionKey) {
    }

    private static final List<WordOption> WORD_OPTIONS = List.of(
            new WordOption(WordHighlightMode.SMOOTH,
                    "morphe_music_lyrics_word_anim_smooth", "morphe_music_lyrics_word_anim_smooth_desc"),
            new WordOption(WordHighlightMode.SHARP,
                    "morphe_music_lyrics_word_anim_sharp", "morphe_music_lyrics_word_anim_sharp_desc"),
            new WordOption(WordHighlightMode.CHARACTER,
                    "morphe_music_lyrics_word_anim_character",
                    "morphe_music_lyrics_word_anim_character_desc"),
            new WordOption(WordHighlightMode.KARAOKE,
                    "morphe_music_lyrics_word_anim_karaoke", "morphe_music_lyrics_word_anim_karaoke_desc"));

    private static final List<ScrollOption> SCROLL_OPTIONS = List.of(
            new ScrollOption(LyricsScrollAnimation.SIMPLE,
                    "morphe_music_lyrics_scroll_animation_entry_simple",
                    "morphe_music_lyrics_scroll_animation_simple_desc"),
            new ScrollOption(LyricsScrollAnimation.SPRING,
                    "morphe_music_lyrics_scroll_animation_entry_spring",
                    "morphe_music_lyrics_scroll_animation_spring_desc"),
            new ScrollOption(LyricsScrollAnimation.RELAXED,
                    "morphe_music_lyrics_scroll_animation_entry_relaxed",
                    "morphe_music_lyrics_scroll_animation_relaxed_desc"));

    private boolean dialogOpen;

    public LyricsAnimationPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        setTitle(str("morphe_music_lyrics_animation_style_title"));
        updateSummary();
        setOnPreferenceClickListener(preference -> {
            showAnimationDialog(getContext());
            return true;
        });
    }

    private void updateSummary() {
        setSummary(str(wordOptionOf(Settings.wordHighlightMode()).titleKey())
                + " · " + str(scrollOptionOf(Settings.LYRICS_SCROLL_ANIMATION.get()).titleKey()));
    }

    @Override
    protected void onBindView(View view) {
        updateSummary();
        super.onBindView(view);
    }

    private void showAnimationDialog(Context context) {
        if (dialogOpen || !ActivityUtils.canShowDialog(context)) {
            return;
        }
        final boolean wordSyncOn = Settings.LYRICS_WORD_SYNC.get();
        final WordHighlightMode[] selectedWord = {Settings.wordHighlightMode()};
        final LyricsScrollAnimation[] selectedScroll = {Settings.LYRICS_SCROLL_ANIMATION.get()};

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(0, Dim.dp4, 0, Dim.dp4);

        FrameLayout previewRoot = LyricsAppearanceUi.createRoundedPreviewFrame(context, 140);
        GradientDrawable cardBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF1A1D24, 0xFF12141A});
        cardBg.setCornerRadius(Dim.dp(14));
        previewRoot.setBackground(cardBg);
        container.addView(previewRoot);

        AnimationPreviewView preview = new AnimationPreviewView(
                context, new AnimationPreviewView.Style(selectedWord[0], selectedScroll[0]));
        FrameLayout.LayoutParams previewLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
        previewLp.topMargin = Dim.dp(16);
        previewRoot.addView(preview, previewLp);

        TextView badge = LyricsAppearanceUi.addPreviewBadge(previewRoot);
        LyricsAppearanceUi.addPreviewBorder(previewRoot, ThemeUtils.getDialogTextColor());

        final Runnable[] refreshRef = new Runnable[1];
        LinearLayout wordSection = new LinearLayout(context);
        wordSection.setOrientation(LinearLayout.VERTICAL);
        container.addView(wordSection);
        wordSection.addView(CustomDialog.createSectionTitle(
                context, str("morphe_music_lyrics_word_animation_mode_title")));
        LinearLayout wordCards = LyricsAppearanceUi.createSwipeCardRow(context, wordSection);
        TextView wordHint = CustomDialog.createSecondaryText(context, "", 12.5f);
        wordHint.setPadding(Dim.dp2, Dim.dp2, Dim.dp2, Dim.dp4);
        wordSection.addView(wordHint);
        TextView[] wordButtons = new TextView[WORD_OPTIONS.size()];
        for (int i = 0; i < WORD_OPTIONS.size(); i++) {
            final WordOption option = WORD_OPTIONS.get(i);
            wordButtons[i] = LyricsAppearanceUi.addSwipeCard(
                    context, wordCards, str(option.titleKey()), () -> {
                        selectedWord[0] = option.style();
                        refreshRef[0].run();
                    });
            wordButtons[i].setEnabled(wordSyncOn);
        }
        wordSection.setAlpha(wordSyncOn ? 1f : 0.45f);

        container.addView(CustomDialog.createSectionTitle(
                context, str("morphe_music_lyrics_scroll_animation_style_label")));
        LinearLayout scrollCards = LyricsAppearanceUi.createSwipeCardRow(context, container);
        TextView scrollHint = CustomDialog.createSecondaryText(context, "", 12.5f);
        scrollHint.setPadding(Dim.dp2, Dim.dp2, Dim.dp2, Dim.dp4);
        container.addView(scrollHint);
        TextView[] scrollButtons = new TextView[SCROLL_OPTIONS.size()];
        for (int i = 0; i < SCROLL_OPTIONS.size(); i++) {
            final ScrollOption option = SCROLL_OPTIONS.get(i);
            scrollButtons[i] = LyricsAppearanceUi.addSwipeCard(
                    context, scrollCards, str(option.titleKey()), () -> {
                        selectedScroll[0] = option.style();
                        refreshRef[0].run();
                    });
        }

        Runnable refreshUi = () -> {
            preview.setWordHighlightEnabled(wordSyncOn);
            preview.setStyle(new AnimationPreviewView.Style(selectedWord[0], selectedScroll[0]));
            WordOption word = wordOptionOf(selectedWord[0]);
            ScrollOption scroll = scrollOptionOf(selectedScroll[0]);
            badge.setText((wordSyncOn ? str(word.titleKey()) + " · " : "")
                    + str(scroll.titleKey()));
            wordHint.setText(wordSyncOn ? str(word.descriptionKey())
                    : str("morphe_music_lyrics_animation_word_sync_off_hint"));
            scrollHint.setText(str(scroll.descriptionKey()));
            for (int i = 0; i < wordButtons.length; i++) {
                CustomDialog.setButtonColors(wordButtons[i], wordSyncOn
                        && WORD_OPTIONS.get(i).style() == selectedWord[0]);
            }
            for (int i = 0; i < scrollButtons.length; i++) {
                CustomDialog.setButtonColors(
                        scrollButtons[i], SCROLL_OPTIONS.get(i).style() == selectedScroll[0]);
            }
        };
        refreshRef[0] = refreshUi;
        refreshUi.run();

        CustomDialog dialog = new CustomDialog.Builder(context)
                .setTitle(str("morphe_music_lyrics_animation_style_title"))
                .addScrollableContent(container)
                .setOkButton(str("morphe_settings_save"), () -> {
                    Settings.LYRICS_WORD_ANIMATION_MODE.save(selectedWord[0].value);
                    Settings.LYRICS_SCROLL_ANIMATION.save(selectedScroll[0]);
                    updateSummary();
                })
                .setCancelButton()
                .setNeutralButton(str("morphe_settings_reset"), () -> {
                    Settings.LYRICS_WORD_ANIMATION_MODE.resetToDefault();
                    Settings.LYRICS_SCROLL_ANIMATION.resetToDefault();
                    selectedWord[0] = Settings.wordHighlightMode();
                    selectedScroll[0] = Settings.LYRICS_SCROLL_ANIMATION.get();
                    refreshRef[0].run();
                    updateSummary();
                })
                .build();
        dialog.getDialog().setOnDismissListener(d -> dialogOpen = false);
        dialogOpen = true;
        try {
            dialog.show();
        } catch (WindowManager.BadTokenException ex) {
            dialogOpen = false;
            Logger.printDebug(() -> "Could not show animation dialog", ex);
        }
    }

    private static WordOption wordOptionOf(WordHighlightMode style) {
        for (WordOption option : WORD_OPTIONS) {
            if (option.style() == style) {
                return option;
            }
        }
        return WORD_OPTIONS.get(0);
    }

    private static ScrollOption scrollOptionOf(LyricsScrollAnimation style) {
        for (ScrollOption option : SCROLL_OPTIONS) {
            if (option.style() == style) {
                return option;
            }
        }
        return SCROLL_OPTIONS.get(0);
    }
}
