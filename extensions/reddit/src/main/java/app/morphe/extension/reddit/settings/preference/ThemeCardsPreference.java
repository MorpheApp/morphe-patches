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
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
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
import app.morphe.extension.shared.ui.ViewDirection;

/**
 * Theme cards that set every theme color at once, and a banner to restart the app
 * while the settings differ from the colors the app started with.
 */
public final class ThemeCardsPreference extends SettingsPreviewPreference {

    private static final int STOCK_LOGO_ORANGE = 0xFFFF4500;
    private static final int TITLE_ALPHA = Math.round(0.7f * 255);

    private boolean darkMode;
    @Nullable
    private RestartBanner restartBanner;
    @Nullable
    private CardRow cardRow;
    private final List<CardEntry> cardEntries = new ArrayList<>();

    private record CardEntry(
            ThemeColorPreset preset,
            LinearLayout card,
            ThumbnailView thumbnail,
            TextView label
    ) {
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
            LinearLayout.LayoutParams bannerParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bannerParams.setMargins(Dim.dp16, 0, Dim.dp16, Dim.dp8);
            root.addView(restartBanner, bannerParams);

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
                TextView label = row.createLabel(context, name);
                LinearLayout card = row.addCard(thumbnail, label);
                card.setContentDescription(str("morphe_theme_card_theme", name));
                card.setAccessibilityDelegate(ThemePreviewPreference.CHECKABLE_DELEGATE);
                card.setOnClickListener(v -> onCardClick(preset));
                cardEntries.add(new CardEntry(preset, card, thumbnail, label));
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
            final int textColor = RedditSettingsStyle.getSettingsTextColor();
            final int secondaryColor = RedditSettingsStyle.getSettingsSecondaryTextColor();
            final int dividerColor = ThemePreviewPreference.getDividerColor(
                    RedditSettingsStyle.getSettingsBackgroundColor(), textColor);
            if (restartBanner != null) {
                restartBanner.update(ThemePatch.isRestartNeeded(), textColor);
            }
            View selectedCard = null;
            for (CardEntry entry : cardEntries) {
                boolean selected = entry.preset.matches();
                if (selected) {
                    selectedCard = entry.card;
                }
                entry.card.setSelected(selected);
                entry.thumbnail.setState(
                        entry.preset.getPreviewColors(darkMode),
                        selected,
                        textColor,
                        dividerColor
                );
                entry.label.setTextColor(selected ? textColor : secondaryColor);
                entry.label.setTypeface(selected
                        ? ThemePreviewPreference.MEDIUM_TYPEFACE
                        : Typeface.DEFAULT);
            }
            if (cardRow != null) {
                cardRow.setSelected(selectedCard);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "refresh failure", ex);
        }
    }

    private static final class ThumbnailView extends View {
        private static final float SHEET_CORNER_DP = 16f;
        private static final float BAND_HEIGHT_DP = 26f;

        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        private final Path clipPath = new Path();
        private final Path sheetPath = new Path();
        private final float[] sheetRadii = new float[8];

        private final RectF cardRect = new RectF();
        private final RectF logoDotRect = new RectF();
        private final RectF headerPillRect = new RectF();
        private final RectF sheetRect = new RectF();
        private final RectF titleBarRect = new RectF();
        private final RectF boxRect = new RectF();
        private final RectF upvotePillRect = new RectF();
        private final RectF outlinePillRect = new RectF();
        private final RectF borderRect = new RectF();

        private final float outerCorner = Dim.dp(CardRow.OUTER_CORNER_DP);
        private final float sheetCorner = Dim.dp(SHEET_CORNER_DP);
        private final float selectedStrokeWidth = Dim.dp(CardRow.SELECTED_BORDER_DP);
        private final float defaultStrokeWidth = Dim.dp(CardRow.DEFAULT_BORDER_DP);
        private final float pillStrokeWidth = Dim.dp(1f);

        @Nullable
        private PreviewColors colors;
        private boolean selected;
        @ColorInt
        private int selectedBorderColor;
        @ColorInt
        private int defaultBorderColor;

        ThumbnailView(Context context) {
            super(context);
            strokePaint.setStyle(Paint.Style.STROKE);
        }

        void setState(PreviewColors colors, boolean selected,
                      @ColorInt int selectedBorderColor, @ColorInt int defaultBorderColor) {
            this.colors = colors;
            this.selected = selected;
            this.selectedBorderColor = selectedBorderColor;
            this.defaultBorderColor = defaultBorderColor;
            invalidate();
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (w <= 0 || h <= 0) {
                return;
            }

            cardRect.set(0, 0, w, h);
            clipPath.rewind();
            clipPath.addRoundRect(cardRect, outerCorner, outerCorner, Path.Direction.CW);

            final float bandH = Dim.dp(BAND_HEIGHT_DP);
            final float pad = Dim.dp(8f);
            final float dotSize = Dim.dp(10f);
            final float dotTop = (bandH - dotSize) / 2f;
            logoDotRect.set(pad, dotTop, pad + dotSize, dotTop + dotSize);

            final float headerPillHeight = Dim.dp(12f);
            final float headerPillTop = (bandH - headerPillHeight) / 2f;
            headerPillRect.set(logoDotRect.right + Dim.dp(5f), headerPillTop,
                    w - pad, headerPillTop + headerPillHeight);

            sheetRect.set(0, bandH, w, h);
            sheetRadii[0] = sheetCorner;
            sheetRadii[1] = sheetCorner;
            sheetRadii[2] = sheetCorner;
            sheetRadii[3] = sheetCorner;
            sheetPath.rewind();
            sheetPath.addRoundRect(sheetRect, sheetRadii, Path.Direction.CW);

            final float titleTop = bandH + Dim.dp(9f);
            titleBarRect.set(pad, titleTop, w - Dim.dp(22f), titleTop + Dim.dp(6f));

            final float boxTop = titleBarRect.bottom + Dim.dp(6f);
            final float boxBottom = h - Dim.dp(24f);
            boxRect.set(pad, boxTop, w - pad, boxBottom);

            final float pillTop = boxBottom + Dim.dp(6f);
            final float pillBottom = pillTop + Dim.dp(11f);
            upvotePillRect.set(pad, pillTop, pad + Dim.dp(26f), pillBottom);
            outlinePillRect.set(upvotePillRect.right + Dim.dp(5f), pillTop,
                    upvotePillRect.right + Dim.dp(31f), pillBottom);

            if (ViewDirection.isRightToLeft(this)) {
                mirror(logoDotRect, w);
                mirror(headerPillRect, w);
                mirror(titleBarRect, w);
                mirror(boxRect, w);
                mirror(upvotePillRect, w);
                mirror(outlinePillRect, w);
            }
        }

        private static void mirror(RectF rect, float width) {
            rect.set(width - rect.right, rect.top, width - rect.left, rect.bottom);
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            PreviewColors c = colors;
            if (c == null || getWidth() <= 0 || getHeight() <= 0) {
                return;
            }

            final int saveCount = canvas.save();
            try {
                canvas.clipPath(clipPath);

                fillPaint.setColor(c.canvas());
                canvas.drawRect(cardRect, fillPaint);

                fillPaint.setColor(STOCK_LOGO_ORANGE);
                canvas.drawOval(logoDotRect, fillPaint);

                strokePaint.setStrokeWidth(pillStrokeWidth);
                strokePaint.setColor(c.outline());
                final float headerRadius = headerPillRect.height() / 2f;
                canvas.drawRoundRect(headerPillRect, headerRadius, headerRadius, strokePaint);

                fillPaint.setColor(c.background());
                canvas.drawPath(sheetPath, fillPaint);

                fillPaint.setColor(ColorUtils.setAlphaComponent(c.foreground(), TITLE_ALPHA));
                final float titleRadius = titleBarRect.height() / 2f;
                canvas.drawRoundRect(titleBarRect, titleRadius, titleRadius, fillPaint);

                fillPaint.setColor(c.boxes());
                final float boxRadius = Dim.dp(8f);
                canvas.drawRoundRect(boxRect, boxRadius, boxRadius, fillPaint);

                fillPaint.setColor(c.upvote());
                final float actionRadius = upvotePillRect.height() / 2f;
                canvas.drawRoundRect(upvotePillRect, actionRadius, actionRadius, fillPaint);

                strokePaint.setColor(c.outline());
                canvas.drawRoundRect(outlinePillRect, actionRadius, actionRadius, strokePaint);
            } catch (Exception ex) {
                Logger.printException(() -> "onDraw failure", ex);
            } finally {
                canvas.restoreToCount(saveCount);
            }

            final float strokeWidth = selected ? selectedStrokeWidth : defaultStrokeWidth;
            final float inset = strokeWidth / 2f;
            borderRect.set(inset, inset, getWidth() - inset, getHeight() - inset);
            final float borderRadius = Math.max(0f, outerCorner - inset);
            strokePaint.setStrokeWidth(strokeWidth);
            strokePaint.setColor(selected ? selectedBorderColor : defaultBorderColor);
            canvas.drawRoundRect(borderRect, borderRadius, borderRadius, strokePaint);
        }
    }
}
