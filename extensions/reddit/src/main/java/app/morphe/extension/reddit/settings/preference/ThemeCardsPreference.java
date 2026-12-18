/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6649
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.preference.Preference;
import android.preference.PreferenceManager;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.reddit.patches.ThemeColorPreset;
import app.morphe.extension.reddit.patches.ThemeColorPreset.PreviewColors;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.settings.preference.SettingsChangeListener;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.ViewDirection;

@SuppressWarnings("deprecation")
public final class ThemeCardsPreference extends Preference {

    private static final int STOCK_LOGO_ORANGE = 0xFFFF4500;
    private static final int TITLE_ALPHA = Math.round(0.7f * 255);
    private static final int BANNER_ALPHA = Math.round(0.12f * 255);

    private static final View.AccessibilityDelegate BUTTON_DELEGATE = new View.AccessibilityDelegate() {
        @Override
        public void onInitializeAccessibilityNodeInfo(@NonNull View host, @NonNull AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(host, info);
            info.setClassName(Button.class.getName());
        }
    };

    private boolean darkMode;
    @Nullable
    private View containerView;
    @Nullable
    private LinearLayout applyBanner;
    @Nullable
    private TextView applyBannerText;
    @Nullable
    private TextView applyButton;
    private final List<CardEntry> cardEntries = new ArrayList<>();

    private final Runnable refreshCards = this::updateCards;
    private final SettingsChangeListener listener = new SettingsChangeListener(() -> {
        if (containerView != null) {
            containerView.removeCallbacks(refreshCards);
            containerView.post(refreshCards);
        }
    });

    private record CardEntry(
            ThemeColorPreset preset,
            LinearLayout card,
            ThumbnailView thumbnail,
            TextView label
    ) {
    }

    public ThemeCardsPreference(Context context) {
        super(context);
        setKey("morphe_theme_cards");
        setPersistent(false);
        setSelectable(false);
    }

    public void setDarkMode(boolean dark) {
        if (this.darkMode == dark) {
            return;
        }
        this.darkMode = dark;
        updateCards();
    }

    @Override
    protected void onAttachedToHierarchy(PreferenceManager preferenceManager) {
        super.onAttachedToHierarchy(preferenceManager);
        listener.register();
    }

    @Override
    protected void onPrepareForRemoval() {
        super.onPrepareForRemoval();
        if (containerView != null) {
            containerView.removeCallbacks(refreshCards);
        }
        listener.unregister();
    }

    @SuppressLint("MissingSuperCall")
    @Override
    protected View onCreateView(ViewGroup parent) {
        Context context = getContext();
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(0, Dim.dp8, 0, Dim.dp4);
        containerView = root;

        try {
            applyBanner = createApplyBanner(context);
            LinearLayout.LayoutParams bannerParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bannerParams.setMargins(Dim.dp16, 0, Dim.dp16, Dim.dp8);
            root.addView(applyBanner, bannerParams);

            LinearLayout header = new LinearLayout(context);
            header.setOrientation(LinearLayout.HORIZONTAL);
            header.setGravity(Gravity.CENTER_VERTICAL);
            header.setPaddingRelative(Dim.dp16, 0, Dim.dp16, Dim.dp8);

            TextView title = new TextView(context);
            title.setText(str("morphe_theme_cards_title"));
            title.setTextSize(13);
            title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            title.setTextColor(ThemePreviewPreference.getTextColor());
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            titleParams.setMarginEnd(Dim.dp8);
            header.addView(title, titleParams);

            TextView hint = new TextView(context);
            hint.setText(str("morphe_theme_cards_hint"));
            hint.setTextSize(12);
            hint.setTextColor(ThemePreviewPreference.getSecondaryColor());
            hint.setGravity(Gravity.END);
            hint.setSingleLine(true);
            hint.setEllipsize(TextUtils.TruncateAt.END);
            header.addView(hint, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            root.addView(header, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            HorizontalScrollView scrollView = new HorizontalScrollView(context);
            scrollView.setHorizontalScrollBarEnabled(false);
            scrollView.setOverScrollMode(View.OVER_SCROLL_NEVER);

            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPaddingRelative(Dim.dp16, Dim.dp4, Dim.dp16, Dim.dp4);
            row.setClipToPadding(false);

            cardEntries.clear();
            ThemeColorPreset[] presets = ThemeColorPreset.values();
            int cardWidth = Dim.dp(84);
            int thumbHeight = Dim.dp(108);
            for (ThemeColorPreset preset : presets) {
                if (!preset.isAvailable()) {
                    continue;
                }
                LinearLayout card = new LinearLayout(context);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setGravity(Gravity.CENTER_HORIZONTAL);
                card.setClickable(true);
                card.setFocusable(true);
                String name = preset.getName();
                card.setContentDescription(str("morphe_theme_card_theme", name));
                card.setAccessibilityDelegate(ThemePreviewPreference.CHECKABLE_DELEGATE);
                card.setOnClickListener(v -> onCardClick(preset));

                ThumbnailView thumbnail = new ThumbnailView(context);
                card.addView(thumbnail, new LinearLayout.LayoutParams(cardWidth, thumbHeight));

                TextView label = new TextView(context);
                label.setText(name);
                label.setTextSize(12);
                label.setGravity(Gravity.CENTER);
                label.setSingleLine(true);
                label.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                labelParams.topMargin = Dim.dp4;
                card.addView(label, labelParams);

                LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                        cardWidth, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (!cardEntries.isEmpty()) {
                    cardParams.setMarginStart(Dim.dp8);
                }
                row.addView(card, cardParams);
                cardEntries.add(new CardEntry(preset, card, thumbnail, label));
            }

            scrollView.addView(row, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            root.addView(scrollView, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            updateCards();
        } catch (Exception ex) {
            Logger.printException(() -> "onCreateView failure", ex);
        }

        return root;
    }

    @Override
    protected void onBindView(View view) {
        super.onBindView(view);
        updateCards();
    }

    private void onCardClick(ThemeColorPreset preset) {
        try {
            if (!preset.matches()) {
                preset.apply();
                AbstractPreferenceFragment.setRestartNeeded();
            }
            updateCards();
        } catch (Exception ex) {
            Logger.printException(() -> "onCardClick failure", ex);
        }
    }

    private LinearLayout createApplyBanner(Context context) {
        LinearLayout banner = new LinearLayout(context);
        banner.setOrientation(LinearLayout.HORIZONTAL);
        banner.setGravity(Gravity.CENTER_VERTICAL);
        banner.setPadding(Dim.dp12, Dim.dp12, Dim.dp12, Dim.dp12);
        banner.setVisibility(View.GONE);

        applyBannerText = new TextView(context);
        applyBannerText.setText(str("morphe_theme_apply_hint"));
        applyBannerText.setTextSize(14);
        applyBannerText.setMaxLines(2);
        applyBannerText.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textParams.setMarginEnd(Dim.dp12);
        banner.addView(applyBannerText, textParams);

        applyButton = new TextView(context);
        applyButton.setText(str("morphe_theme_apply"));
        applyButton.setTextSize(14);
        applyButton.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        applyButton.setMinimumHeight(Dim.dp36);
        applyButton.setGravity(Gravity.CENTER);
        applyButton.setPaddingRelative(Dim.dp(14), 0, Dim.dp(14), 0);
        applyButton.setSingleLine(true);
        applyButton.setEllipsize(TextUtils.TruncateAt.END);
        applyButton.setClickable(true);
        applyButton.setFocusable(true);
        applyButton.setAccessibilityDelegate(BUTTON_DELEGATE);
        applyButton.setOnClickListener(v -> {
            try {
                Utils.restartApp(context);
            } catch (Exception ex) {
                Logger.printException(() -> "applyTheme failure", ex);
            }
        });
        banner.addView(applyButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        return banner;
    }

    private void updateApplyBanner(@ColorInt int textColor) {
        if (applyBanner == null || applyBannerText == null || applyButton == null) {
            return;
        }
        boolean pending = ThemePreviewPreference.hasPendingChanges();
        applyBanner.setVisibility(pending ? View.VISIBLE : View.GONE);
        if (!pending) {
            return;
        }
        int accent = Settings.THEME_ACCENT.get().getColor(getContext()) | 0xFF000000;
        int settingsBg = RedditSettingsStyle.getSettingsBackgroundColor() | 0xFF000000;
        int bannerBg = ColorUtils.compositeColors(
                ColorUtils.setAlphaComponent(accent, BANNER_ALPHA), settingsBg);
        applyBanner.setBackground(CustomDialog.createRoundedBackground(12, bannerBg));
        applyBannerText.setTextColor(textColor);
        applyButton.setBackground(CustomDialog.createRoundedBackground(18, accent));
        double whiteContrast = ColorUtils.calculateContrast(Color.WHITE, accent);
        double blackContrast = ColorUtils.calculateContrast(Color.BLACK, accent);
        applyButton.setTextColor(whiteContrast >= blackContrast ? Color.WHITE : Color.BLACK);
    }

    private void updateCards() {
        try {
            final int textColor = ThemePreviewPreference.getTextColor();
            final int secondaryColor = ThemePreviewPreference.getSecondaryColor();
            final int dividerColor = ThemePreviewPreference.getDividerColor(
                    RedditSettingsStyle.getSettingsBackgroundColor(), textColor);
            updateApplyBanner(textColor);
            for (CardEntry entry : cardEntries) {
                boolean selected = entry.preset.matches();
                entry.card.setSelected(selected);
                entry.thumbnail.setState(
                        entry.preset.getPreviewColors(darkMode),
                        selected,
                        textColor,
                        dividerColor
                );
                entry.label.setTextColor(selected ? textColor : secondaryColor);
                entry.label.setTypeface(selected
                        ? Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        : Typeface.DEFAULT);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "updateCards failure", ex);
        }
    }

    private static final class ThumbnailView extends View {
        private static final float OUTER_CORNER_DP = 14f;
        private static final float SHEET_CORNER_DP = 16f;
        private static final float BAND_HEIGHT_DP = 26f;
        private static final float SELECTED_BORDER_DP = 3f;
        private static final float DEFAULT_BORDER_DP = 1f;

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

        private final float outerCorner = Dim.dp(OUTER_CORNER_DP);
        private final float sheetCorner = Dim.dp(SHEET_CORNER_DP);
        private final float selectedStrokeWidth = Dim.dp(SELECTED_BORDER_DP);
        private final float defaultStrokeWidth = Dim.dp(DEFAULT_BORDER_DP);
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
            final PreviewColors c = colors;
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
