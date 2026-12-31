/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7381
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;

import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;

import app.morphe.extension.reddit.settings.Settings;

/**
 * Live preview of nested comments, flairs, community badges and indent lines for the settings.
 * Reads the current saved settings so restart-only options show their result immediately.
 */
public final class CommentPreview extends LivePreview {

    private static final float HEIGHT_DP = 170f;
    private static final float TOP_PAD_DP = 10f;
    private static final float COMMENT_GAP_DP = 8f;
    private static final float INDENT_DP = 14f;
    private static final float AVATAR_DP = 20f;
    private static final float BADGE_DP = 14f;
    private static final float FLAIR_H_DP = 16f;
    private static final float TEXT_BAR_H_DP = 5f;
    private static final float TEXT_BAR_GAP_DP = 4f;
    private static final int COMMENT_COUNT = 4;
    private static final int INDENT_LINE_COUNT = COMMENT_COUNT - 1;
    private static final int BADGE_COLOR = 0xFFFFB000;

    private static final String[] NAMES = {"alex", "sam", "kim", "max"};
    private static final String AGE_TEXT = "2h";
    private static final int[] TEXT_LINES = {2, 1, 1, 1};
    private static final int[] AVATAR_COLORS = {
            0xFF2563EB,
            0xFF0D9488,
            0xFF7C3AED,
            0xFFD97706
    };

    private final String flairLabel;
    @Nullable
    private final Drawable badgeIcon;

    private final RectF[] avatarRects = {new RectF(), new RectF(), new RectF(), new RectF()};
    private final RectF flairRect = new RectF();
    private final RectF[] badgeRects = {new RectF(), new RectF()};
    private final float[] commentTops = new float[COMMENT_COUNT];
    private final float[] commentBottoms = new float[COMMENT_COUNT];
    private final float[] headerBaselines = new float[COMMENT_COUNT];
    private final float[] textStartXs = new float[COMMENT_COUNT];
    private final float[] ageStartXs = new float[COMMENT_COUNT];
    private final float[] barStartXs = new float[COMMENT_COUNT];
    private final float[] indentLineXs = new float[INDENT_LINE_COUNT];
    private final int[] indentLineColors = new int[INDENT_LINE_COUNT];

    private boolean hideAvatars;
    private boolean hideUserFlairs;
    private boolean hideCommunityBadges;
    private boolean colorizeLines;

    public CommentPreview(Context context) {
        super(context, "morphe_comment_preview");
        flairLabel = str("morphe_preview_flair");
        badgeIcon = ThemePreview.loadIcon(context, "icon_award_fill");
        refresh();
    }

    @Override
    protected float getContentHeightDp() {
        return HEIGHT_DP;
    }

    @Override
    protected void readSettings() {
        final boolean hideIncluded = HideCommentFlairsAndBadgesPatch.isPatchIncluded();
        hideAvatars = hideIncluded && Settings.HIDE_COMMENT_AVATARS.get();
        hideUserFlairs = hideIncluded && Settings.HIDE_COMMENT_USER_FLAIRS.get();
        hideCommunityBadges = hideIncluded && Settings.HIDE_COMMENT_COMMUNITY_BADGES.get();

        colorizeLines = ColorizeCommentIndentLinesPatch.isPatchIncluded()
                && Settings.COLORIZE_COMMENT_INDENT_LINES.get();

        final long originalColor = ((long) dividerColor) << 32;
        for (int i = 0; i < INDENT_LINE_COUNT; i++) {
            final int depth = i + 1;
            indentLineColors[i] = colorizeLines
                    ? toArgb(ColorizeCommentIndentLinesPatch.getLineColor(depth, originalColor))
                    : dividerColor;
        }
    }

    @Override
    protected void updateContentLayout() {
        final float pad = PADDING_DP * density;
        final float indent = INDENT_DP * density;
        final float avatarSize = AVATAR_DP * density;
        final float badgeSize = BADGE_DP * density;
        final float lineHalfW = (colorizeLines ? 2f : 1f) * density / 2f;

        for (int i = 0; i < INDENT_LINE_COUNT; i++) {
            final float x = pad + i * indent + lineHalfW;
            indentLineXs[i] = layoutRtl ? virtualWidth - x : x;
        }

        float y = TOP_PAD_DP * density;
        for (int i = 0; i < COMMENT_COUNT; i++) {
            commentTops[i] = y;
            final float startX = pad + i * indent;
            avatarRects[i].set(startX, y, startX + avatarSize, y + avatarSize);

            final float cy = y + avatarSize / 2f;
            textPaint.setTextSize(12f * density);
            textPaint.setTypeface(Typeface.DEFAULT_BOLD);
            textPaint.getFontMetrics(fontMetrics);
            headerBaselines[i] = cy - (fontMetrics.ascent + fontMetrics.descent) / 2f;

            float cursor = hideAvatars ? startX : avatarRects[i].right + 6f * density;
            textStartXs[i] = cursor;
            cursor += textPaint.measureText(NAMES[i]) + 5f * density;

            if (i == 0) {
                textPaint.setTextSize(9.5f * density);
                textPaint.setTypeface(Typeface.DEFAULT_BOLD);
                final float flairW = textPaint.measureText(flairLabel) + 12f * density;
                final float flairH = FLAIR_H_DP * density;
                flairRect.set(cursor, cy - flairH / 2f, cursor + flairW, cy + flairH / 2f);
                if (!hideUserFlairs) {
                    cursor = flairRect.right + 5f * density;
                }
            }

            if (i == 0 || i == 1) {
                badgeRects[i].set(cursor, cy - badgeSize / 2f, cursor + badgeSize, cy + badgeSize / 2f);
                if (!hideCommunityBadges) {
                    cursor = badgeRects[i].right + 5f * density;
                }
            }

            ageStartXs[i] = cursor;
            barStartXs[i] = hideAvatars ? startX : avatarRects[i].right + 6f * density;

            if (layoutRtl) {
                mirror(avatarRects[i]);
                if (i == 0) {
                    mirror(flairRect);
                }
                if (i == 0 || i == 1) {
                    mirror(badgeRects[i]);
                }
                textStartXs[i] = virtualWidth - textStartXs[i];
                ageStartXs[i] = virtualWidth - ageStartXs[i];
                barStartXs[i] = virtualWidth - barStartXs[i];
            }

            final float barsH = TEXT_LINES[i] * TEXT_BAR_H_DP * density
                    + (TEXT_LINES[i] - 1) * TEXT_BAR_GAP_DP * density;
            commentBottoms[i] = y + avatarSize + TEXT_BAR_GAP_DP * density + barsH;
            y = commentBottoms[i] + COMMENT_GAP_DP * density;
        }
    }

    @Override
    protected void drawContent(Canvas canvas) {
        fillPaint.setColor(backgroundColor);
        canvas.drawRect(sceneRect, fillPaint);

        final float lineWidth = (colorizeLines ? 2f : 1f) * density;
        strokePaint.setStrokeWidth(lineWidth);
        final float lastBottom = commentBottoms[COMMENT_COUNT - 1];
        for (int i = 0; i < INDENT_LINE_COUNT; i++) {
            strokePaint.setColor(indentLineColors[i]);
            final float x = indentLineXs[i];
            canvas.drawLine(x, commentTops[i + 1], x, lastBottom, strokePaint);
        }

        final float pad = PADDING_DP * density;
        for (int i = 0; i < COMMENT_COUNT; i++) {
            if (!hideAvatars) {
                fillPaint.setColor(AVATAR_COLORS[i]);
                AvatarShapePatch.drawPreviewAvatar(canvas, avatarRects[i], fillPaint);
            }

            textPaint.setTextAlign(layoutRtl ? Paint.Align.RIGHT : Paint.Align.LEFT);
            textPaint.setTextSize(12f * density);
            textPaint.setTypeface(Typeface.DEFAULT_BOLD);
            textPaint.setColor(mutedColor);
            canvas.drawText(NAMES[i], textStartXs[i], headerBaselines[i], textPaint);

            if (i == 0 && !hideUserFlairs) {
                fillPaint.setColor(boxesColor);
                final float r = flairRect.height() / 2f;
                canvas.drawRoundRect(flairRect, r, r, fillPaint);
                textPaint.setTextSize(9.5f * density);
                textPaint.setTypeface(Typeface.DEFAULT_BOLD);
                textPaint.setColor(foregroundColor);
                drawCenteredText(canvas, flairLabel, flairRect);
            }

            if ((i == 0 || i == 1) && !hideCommunityBadges) {
                drawBadge(canvas, badgeRects[i], BADGE_COLOR);
            }

            textPaint.setTextAlign(layoutRtl ? Paint.Align.RIGHT : Paint.Align.LEFT);
            textPaint.setTextSize(11f * density);
            textPaint.setTypeface(Typeface.DEFAULT);
            textPaint.setColor(mutedColor);
            canvas.drawText(AGE_TEXT, ageStartXs[i], headerBaselines[i], textPaint);

            final float barTop0 = commentTops[i] + AVATAR_DP * density + TEXT_BAR_GAP_DP * density;
            final float availableW = Math.max(0f, layoutRtl ? barStartXs[i] - pad : virtualWidth - pad - barStartXs[i]);
            for (int line = 0; line < TEXT_LINES[i]; line++) {
                final float ratio = TEXT_LINES[i] == 1
                        ? (i == 3 ? 0.62f : 0.78f)
                        : (line == 0 ? 0.92f : 0.58f);
                final float w = availableW * ratio;
                final float left = layoutRtl ? barStartXs[i] - w : barStartXs[i];
                final float top = barTop0 + line * (TEXT_BAR_H_DP + TEXT_BAR_GAP_DP) * density;
                drawRoundedBar(canvas, left, top, left + w, top + TEXT_BAR_H_DP * density, mutedColor);
            }
        }
    }

    private void drawBadge(Canvas canvas, RectF rect, @ColorInt int color) {
        if (drawTintedIcon(canvas, badgeIcon, rect, color)) {
            return;
        }
        fillPaint.setColor(color);
        canvas.drawOval(rect, fillPaint);
    }
}
