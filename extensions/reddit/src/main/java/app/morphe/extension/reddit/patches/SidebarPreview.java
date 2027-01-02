/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7456
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;

import androidx.annotation.Nullable;

import app.morphe.extension.reddit.settings.Settings;

/**
 * Live preview of the sidebar for {@link Settings#CUSTOM_FEEDS_SIDEBAR_ROW}.
 */
public final class SidebarPreview extends ScenePreview {

    private static final float HEIGHT_DP = 132f;
    private static final float DRAWER_WIDTH_RATIO = 0.72f;
    private static final float DRAWER_MAX_WIDTH_DP = 270f;
    private static final float TOP_PAD_DP = 10f;
    private static final float HEADER_H_DP = 15f;
    private static final float HEADER_TEXT_DP = 10.5f;
    private static final float ROW_H_DP = 19f;
    private static final float ROW_ICON_DP = 14f;
    private static final float ROW_TEXT_DP = 11.5f;
    private static final float ROW_TEXT_GAP_DP = 8f;
    private static final float DIVIDER_TOP_GAP_DP = 4f;
    private static final float DIVIDER_BOTTOM_GAP_DP = 7f;
    private static final float FALLBACK_ICON_STROKE_DP = 1.5f;
    private static final float FALLBACK_ICON_CORNER_DP = 3f;

    private static final String SUBREDDIT_ONE = "r/android";
    private static final String SUBREDDIT_TWO = "r/design";

    private final RectF drawerRect = new RectF();

    private final String communitiesLabel;
    private final String customFeedsLabel;
    private final String feedOneLabel;
    private final String feedTwoLabel;
    @Nullable
    private final Drawable customFeedIcon;

    private boolean customFeedsSeparate;
    private boolean sectionIncluded;

    public SidebarPreview(Context context) {
        super(context, "morphe_sidebar_preview");

        communitiesLabel = str("morphe_sidebar_preview_communities");
        customFeedsLabel = ThemePreview.redditString(
                "label_custom_feeds", "morphe_sidebar_preview_custom_feeds");
        feedOneLabel = str("morphe_sidebar_preview_feed_one");
        feedTwoLabel = str("morphe_sidebar_preview_feed_two");
        customFeedIcon = ThemePreview.loadIcon(context, "icon_custom_feed");

        refresh();
    }

    @Override
    protected float getContentHeightDp() {
        return HEIGHT_DP;
    }

    @Override
    protected void readSettings() {
        customFeedsSeparate = Settings.CUSTOM_FEEDS_SIDEBAR_ROW.get();
        sectionIncluded = CustomFeedsSidebarRowPatch.isSectionIncluded();
    }

    @Override
    protected void updateContentLayout() {
        final float drawerW = Math.min(virtualWidth * DRAWER_WIDTH_RATIO, DRAWER_MAX_WIDTH_DP * density);
        drawerRect.set(0f, 0f, drawerW, virtualHeight);
        if (layoutRtl) {
            mirror(drawerRect);
        }
    }

    @Override
    protected void drawContent(Canvas canvas) {
        drawSideMenuScene(canvas);
    }

    private void drawSideMenuScene(Canvas canvas) {
        fillPaint.setColor(canvasColor);
        canvas.drawRect(sceneRect, fillPaint);

        final float dLeft = drawerRect.left;
        final float dRight = drawerRect.right;
        fillPaint.setColor(backgroundColor);
        canvas.drawRect(drawerRect, fillPaint);

        final float edgeX = layoutRtl ? dLeft : dRight;
        fillPaint.setColor(dividerColor);
        canvas.drawRect(edgeX - 0.5f * density, 0f, edgeX + 0.5f * density, virtualHeight, fillPaint);

        final float pad = PADDING_DP * density;
        final float startX = layoutRtl ? dRight - pad : dLeft + pad;
        float y = TOP_PAD_DP * density;
        textPaint.setTextAlign(getStartAlign());
        y = drawSectionHeader(canvas, communitiesLabel, startX, y);

        y = drawDrawerRow(canvas, dLeft, dRight, pad, y, SUBREDDIT_ONE, false);
        y = drawDrawerRow(canvas, dLeft, dRight, pad, y, SUBREDDIT_TWO, false);
        if (customFeedsSeparate) {
            y += DIVIDER_TOP_GAP_DP * density;
            fillPaint.setColor(dividerColor);
            canvas.drawRect(dLeft + pad, y, dRight - pad, y + density, fillPaint);
            y += DIVIDER_BOTTOM_GAP_DP * density;

            if (sectionIncluded) {
                y = drawSectionHeader(canvas, customFeedsLabel, startX, y);
                y = drawDrawerRow(canvas, dLeft, dRight, pad, y, feedOneLabel, true);
                drawDrawerRow(canvas, dLeft, dRight, pad, y, feedTwoLabel, true);
            } else {
                drawDrawerRow(canvas, dLeft, dRight, pad, y, customFeedsLabel, true);
            }
        } else {
            drawDrawerRow(canvas, dLeft, dRight, pad, y, customFeedsLabel, true);
        }
    }

    private float drawSectionHeader(Canvas canvas, String label, float startX, float y) {
        final float headerH = HEADER_H_DP * density;
        setTextStyle(HEADER_TEXT_DP, Typeface.DEFAULT_BOLD);
        textPaint.setColor(mutedColor);
        canvas.drawText(label, startX, getTextBaseline(y + headerH / 2f), textPaint);
        return y + headerH;
    }

    private float drawDrawerRow(Canvas canvas, float dLeft, float dRight, float pad, float y,
                                String label, boolean isCustomFeed) {
        final float rowH = ROW_H_DP * density;
        final float iconSize = ROW_ICON_DP * density;
        final float cy = y + rowH / 2f;
        final float iconLeft = layoutRtl ? dRight - pad - iconSize : dLeft + pad;
        workRect.set(iconLeft, cy - iconSize / 2f, iconLeft + iconSize, cy + iconSize / 2f);

        if (isCustomFeed) {
            if (customFeedIcon != null) {
                drawTintedIcon(canvas, customFeedIcon, workRect, foregroundColor);
            } else {
                strokePaint.setColor(foregroundColor);
                strokePaint.setStrokeWidth(FALLBACK_ICON_STROKE_DP * density);
                final float corner = FALLBACK_ICON_CORNER_DP * density;
                canvas.drawRoundRect(workRect, corner, corner, strokePaint);
            }
        } else {
            fillPaint.setColor(boxesColor);
            AvatarShapePatch.drawPreviewAvatar(canvas, workRect, fillPaint);
        }

        setTextStyle(ROW_TEXT_DP, Typeface.DEFAULT);
        textPaint.setColor(foregroundColor);
        textPaint.setTextAlign(getStartAlign());
        final float textX = layoutRtl
                ? workRect.left - ROW_TEXT_GAP_DP * density
                : workRect.right + ROW_TEXT_GAP_DP * density;
        canvas.drawText(label, textX, getTextBaseline(cy), textPaint);
        return y + rowH;
    }
}
