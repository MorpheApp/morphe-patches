/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6649
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.RectF;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.reddit.patches.ThemeColorPreset;
import app.morphe.extension.reddit.patches.ThemePatch;
import app.morphe.extension.reddit.patches.ThemePatch.PreviewColors;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.settings.preference.SettingsPreviewPreference;
import app.morphe.extension.shared.ui.Dim;

/**
 * Theme cards that set every theme color at once, and a banner to restart the app
 * while the settings differ from the colors the app started with.
 */
public final class ThemeCardsPreference extends SettingsPreviewPreference {

    private static final int TITLE_ALPHA = Math.round(0.7f * 255);

    private boolean darkMode;
    @Nullable
    private RestartBanner restartBanner;
    @Nullable
    private CardRow cardRow;
    private final List<CardEntry> cardEntries = new ArrayList<>();

    private record CardEntry(ThemeColorPreset preset, CardRow.Card card, ThumbnailView thumbnail) {
    }

    public ThemeCardsPreference(Context context) {
        super(context, "morphe_theme_cards");
    }

    public void setDarkMode(boolean dark) {
        if (this.darkMode == dark) {
            return;
        }
        this.darkMode = dark;
        refresh();
    }

    @Override
    protected View createView(Context context) {
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(0, Dim.dp8, 0, Dim.dp4);

        try {
            restartBanner = new RestartBanner(context, str("morphe_theme_apply_hint"));
            root.addView(restartBanner);

            CardRow row = new CardRow(context,
                    str("morphe_theme_cards_title"), str("morphe_theme_cards_hint"));
            cardRow = row;
            cardEntries.clear();
            for (ThemeColorPreset preset : ThemeColorPreset.values()) {
                if (!preset.isAvailable()) {
                    continue;
                }
                String name = preset.getName();
                ThumbnailView thumbnail = new ThumbnailView(context);
                CardRow.Card card = row.addCard(thumbnail, name);
                card.setContentDescription(str("morphe_theme_card_theme", name));
                card.setAccessibilityDelegate(ThemePreviewPreference.CHECKABLE_DELEGATE);
                card.setOnClickListener(v -> onCardClick(preset));
                cardEntries.add(new CardEntry(preset, card, thumbnail));
            }
            root.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        } catch (Exception ex) {
            Logger.printException(() -> "createView failure", ex);
        }

        return root;
    }

    private void onCardClick(ThemeColorPreset preset) {
        try {
            if (!preset.matches()) {
                preset.apply();
                AbstractPreferenceFragment.setRestartNeeded();
            }
            refresh();
        } catch (Exception ex) {
            Logger.printException(() -> "onCardClick failure", ex);
        }
    }

    @Override
    protected void refresh() {
        try {
            if (restartBanner != null) {
                restartBanner.update(ThemePatch.isRestartNeeded());
            }
            View selectedCard = null;
            for (CardEntry entry : cardEntries) {
                final boolean selected = entry.preset.matches();
                if (selected) {
                    selectedCard = entry.card;
                }
                entry.card.setSelected(selected);
                entry.thumbnail.setColors(entry.preset.getPreviewColors(darkMode));
            }
            if (cardRow != null) {
                cardRow.setSelectedCard(selectedCard);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "refresh failure", ex);
        }
    }

    private static final class ThumbnailView extends CardThumbnailView {
        private final RectF rect = new RectF();

        @Nullable
        private PreviewColors colors;

        ThumbnailView(Context context) {
            super(context);
        }

        void setColors(PreviewColors colors) {
            this.colors = colors;
            invalidate();
        }

        @Override
        void drawApp(Canvas canvas, float width, float height) {
            PreviewColors colors = this.colors;
            if (colors == null) {
                return;
            }
            final float pad = Dim.dp8;
            final float right = width - pad;
            final float barHeight = Dim.dp(TOP_BAR_HEIGHT_DP);

            // Top bar with the logo and the search bar.
            canvas.drawColor(colors.canvas());
            final float logoRadius = Dim.dp10 / 2f;
            fillPaint.setColor(LOGO_COLOR);
            canvas.drawCircle(pad + logoRadius, barHeight / 2f, logoRadius, fillPaint);

            final float searchTop = (barHeight - Dim.dp12) / 2f;
            rect.set(pad + Dim.dp10 + Dim.dp(5f), searchTop, right, searchTop + Dim.dp12);
            strokePaint.setStrokeWidth(Dim.dp1);
            strokePaint.setColor(colors.outline());
            drawPill(canvas, rect, strokePaint);

            rect.set(0, barHeight, width, height);
            fillPaint.setColor(colors.background());
            canvas.drawPath(getRoundedPath(rect, Dim.dp16, Dim.dp16, 0, 0), fillPaint);

            // Post with a title, an image and two buttons.
            final float titleTop = barHeight + Dim.dp(9f);
            rect.set(pad, titleTop, width - Dim.dp(22f), titleTop + Dim.dp6);
            fillPaint.setColor(ColorUtils.setAlphaComponent(colors.foreground(), TITLE_ALPHA));
            drawPill(canvas, rect, fillPaint);

            rect.set(pad, rect.bottom + Dim.dp6, right, height - Dim.dp24);
            fillPaint.setColor(colors.boxes());
            canvas.drawRoundRect(rect, Dim.dp8, Dim.dp8, fillPaint);

            final float buttonTop = rect.bottom + Dim.dp6;
            final float buttonWidth = Dim.dp(26f);
            rect.set(pad, buttonTop, pad + buttonWidth, buttonTop + Dim.dp(11f));
            fillPaint.setColor(colors.upvote());
            drawPill(canvas, rect, fillPaint);
            rect.offset(buttonWidth + Dim.dp(5f), 0);
            drawPill(canvas, rect, strokePaint);
        }
    }
}
