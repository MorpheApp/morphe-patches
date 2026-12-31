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
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;

import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;

import app.morphe.extension.reddit.patches.QuickButtonsPatch.QuickButton;
import app.morphe.extension.reddit.patches.ShowViewCountPatch.ViewCount;
import app.morphe.extension.reddit.settings.Settings;

/**
 * Live preview of feed posts, action bar buttons and post detail elements for the settings.
 * Reads the current saved settings so restart-only options show their result immediately.
 */
public final class PostPreview extends LivePreview {

    public enum Scene {
        BUTTONS,
        DETAILS
    }

    private static final float VERTICAL_PAD_DP = 12f;
    private static final float HEADER_ICON_DP = 24f;
    private static final float HEADER_GAP_DP = 8f;
    private static final float TITLE_BAR_H_DP = 10f;
    private static final float TITLE_BAR_GAP_DP = 6f;
    private static final float JOIN_W_DP = 60f;
    private static final float JOIN_H_DP = 24f;
    private static final float DOTS_SIZE_DP = 20f;
    private static final float ACTION_PILL_H_DP = 32f;
    private static final float ACTION_PILL_GAP_DP = 6f;
    private static final float ACTION_ICON_DP = 20f;
    private static final float COMMENT_ROW_H_DP = 32f;
    private static final float COMMENT_ICON_GAP_DP = 14f;
    private static final float DIVIDER_H_DP = 1f;

    private static final float FLAIR_H_DP = 18f;
    private static final float FLAIR_GAP_DP = 6f;
    private static final int FLAIR_BG_COLOR = 0xFF3A3D40;
    private static final int MOD_BADGE_COLOR = 0xFF46A508;
    private static final int AUTHOR_AVATAR_COLOR = 0xFF2563EB;
    private static final float PICTURE_H_DP = 48f;
    private static final float PICTURE_CORNER_DP = 10f;
    private static final int PICTURE_START_COLOR = 0xFF3B82F6;
    private static final int PICTURE_END_COLOR = 0xFF14B8A6;
    private static final float TEXT_BAR_H_DP = 5f;
    private static final float TEXT_BAR_STEP_DP = 9f;
    private static final float TEXT_BAR_TOP_GAP_DP = 8f;
    private static final int MAX_PREVIEW_TEXT_LINES = 8;

    private static final float BUTTONS_HEIGHT_DP =
            VERTICAL_PAD_DP + HEADER_ICON_DP + HEADER_GAP_DP + TITLE_BAR_H_DP
                    + 10f + ACTION_PILL_H_DP + 10f + DIVIDER_H_DP + 6f + COMMENT_ROW_H_DP
                    + VERTICAL_PAD_DP;

    private static final String SUBREDDIT_TEXT = "r/android";
    private static final String AUTHOR_TEXT = "u/reddit";
    private static final String AGE_TEXT = "5h";
    private static final String SEPARATOR = " \u00B7 ";
    private static final String VOTE_SCORE_TEXT = "42";
    private static final String COMMENT_COUNT_TEXT = "7";
    private static final String SHARE_COUNT_TEXT = "3";

    private static final int ITEM_VOTE = 0;
    private static final int ITEM_COMMENT = 1;
    private static final int ITEM_FIRST = 2;
    private static final int ITEM_SECOND = 3;
    private static final int MAX_ACTION_ITEMS = 4;

    private final Scene scene;
    private final String joinLabel;
    private final String flairLabel;
    private final String viewsLabel;

    @Nullable
    private final Drawable upvoteIcon;
    @Nullable
    private final Drawable downvoteIcon;
    @Nullable
    private final Drawable commentIcon;
    @Nullable
    private final Drawable modFillIcon;
    @Nullable
    private final Drawable replyIcon;
    @Nullable
    private final Drawable awardIcon;
    private final Drawable[] quickIcons;

    private final Paint imagePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF headerIconRect = new RectF();
    private final RectF joinRect = new RectF();
    private final RectF dotsRect = new RectF();
    private final RectF titleBar1 = new RectF();
    private final RectF titleBar2 = new RectF();
    private final RectF flairRect = new RectF();
    private final RectF pictureRect = new RectF();
    private final RectF authorAvatarRect = new RectF();
    private final RectF authorDotsRect = new RectF();
    private final RectF authorTitleBar = new RectF();
    private final RectF modBadgeRect = new RectF();

    private final int[] startItems = new int[2];
    private final int[] endItems = new int[2];
    private final RectF[] actionRects = {
            new RectF(), new RectF(), new RectF(), new RectF()
    };
    private int startCount;
    private int endCount;
    private float actionRowTop;
    private float actionRowScale = 1f;
    private float actionRowAnchorX;
    private float buttonsDividerY;
    private float commentRowCenterY;
    private float detailsDividerY;
    private float homeHeaderBaseline;
    private float homeTextStartX;
    private float authorHeaderBaseline;
    private float authorTextStartX;
    private float authorNameWidth;
    private float cachedPictureTop = -1f;
    private float cachedPictureBottom = -1f;

    private boolean hideJoin;
    private boolean hideMenuButton;
    private boolean hideAward;
    private boolean hideComment;
    private boolean hideRepost;
    private boolean hideShare;
    private boolean hideVoteButtons;
    private boolean hideVoteCount;
    private boolean hideShareCount;
    private QuickButton quick1 = QuickButton.REPOST;
    private QuickButton quick2 = QuickButton.SHARE;
    private boolean flipActionBar;
    private boolean swapVoteComment;

    private boolean showFlair;
    private int postTextLines;
    private boolean showViewCount;
    private boolean hideSubredditIcon;
    private boolean hideUserAvatar;
    private boolean hideUsername;
    private boolean hideModBadge;
    private boolean hideAuthorHeader;

    public PostPreview(Context context, Scene scene) {
        super(context, switch (scene) {
            case BUTTONS -> "morphe_post_buttons_preview";
            case DETAILS -> "morphe_post_details_preview";
        });
        this.scene = scene;

        joinLabel = ThemePreview.redditString("action_join", "morphe_theme_preview_join");
        flairLabel = str("morphe_preview_flair");
        viewsLabel = str("morphe_preview_views");

        upvoteIcon = ThemePreview.loadIcon(context, "icon_upvote");
        downvoteIcon = ThemePreview.loadIcon(context, "icon_downvote");
        commentIcon = ThemePreview.loadIcon(context, "icon_comment");
        modFillIcon = ThemePreview.loadIcon(context, "icon_mod_fill");
        replyIcon = ThemePreview.loadIcon(context, "icon_reply");
        awardIcon = ThemePreview.loadIcon(context, "icon_award");

        QuickButton[] values = QuickButton.values();
        quickIcons = new Drawable[values.length];
        for (QuickButton button : values) {
            String iconName = button.getIconName();
            if (iconName != null) {
                quickIcons[button.ordinal()] = ThemePreview.loadIcon(context, iconName);
            }
        }

        refresh();
    }

    @Override
    protected float getContentHeightDp() {
        if (scene == Scene.BUTTONS) {
            return BUTTONS_HEIGHT_DP;
        }

        float homeH = VERTICAL_PAD_DP + HEADER_ICON_DP + HEADER_GAP_DP
                + TITLE_BAR_H_DP + TITLE_BAR_GAP_DP + TITLE_BAR_H_DP;
        if (showFlair) {
            homeH += FLAIR_GAP_DP + FLAIR_H_DP;
        }
        homeH += HEADER_GAP_DP + PICTURE_H_DP;
        if (postTextLines > 0) {
            homeH += TEXT_BAR_TOP_GAP_DP + postTextLines * TEXT_BAR_STEP_DP - (TEXT_BAR_STEP_DP - TEXT_BAR_H_DP);
        }
        homeH += VERTICAL_PAD_DP;

        final float authorH = VERTICAL_PAD_DP + HEADER_ICON_DP + HEADER_GAP_DP
                + TITLE_BAR_H_DP + VERTICAL_PAD_DP;

        return homeH + DIVIDER_H_DP + authorH;
    }

    @Override
    protected void readSettings() {
        if (scene == Scene.BUTTONS) {
            final boolean hideButtonsIncluded = HidePostButtonsPatch.isPatchIncluded();
            final boolean actionBarIncluded = hideButtonsIncluded && HidePostButtonsPatch.isActionBarIncluded();
            hideJoin = hideButtonsIncluded && Settings.HIDE_POST_JOIN_BUTTON.get();
            hideAward = hideButtonsIncluded && Settings.HIDE_POST_AWARD_BUTTON.get();
            hideComment = hideButtonsIncluded && Settings.HIDE_POST_COMMENT_BUTTON.get();
            hideRepost = hideButtonsIncluded && Settings.HIDE_POST_REPOST_BUTTON.get();
            hideShare = hideButtonsIncluded && Settings.HIDE_POST_SHARE_BUTTON.get();
            hideVoteButtons = actionBarIncluded && Settings.HIDE_POST_VOTE_BUTTONS.get();
            hideVoteCount = actionBarIncluded && Settings.HIDE_POST_VOTE_COUNT.get();
            hideShareCount = actionBarIncluded && Settings.HIDE_POST_SHARE_COUNT.get();
            hideMenuButton = HidePostMenuButtonPatch.isPatchIncluded()
                    && Settings.HIDE_FEED_POST_MENU_BUTTON.get();

            final boolean quickIncluded = QuickButtonsPatch.isPatchIncluded();
            quick1 = quickIncluded ? Settings.QUICK_BUTTON_1.get() : QuickButton.REPOST;
            quick2 = quickIncluded ? Settings.QUICK_BUTTON_2.get() : QuickButton.SHARE;

            final boolean flipIncluded = FlipPostActionBarPatch.isPatchIncluded();
            flipActionBar = flipIncluded && Settings.FLIP_POST_ACTION_BAR.get();
            swapVoteComment = flipIncluded && Settings.SWAP_POST_VOTE_COMMENT_BUTTONS.get();
        } else {
            showFlair = ShowFlairsInHomeFeedPatch.isPatchIncluded()
                    && Settings.SHOW_FLAIRS_IN_HOME_FEED.get();
            final boolean showPostText = ShowPostTextInFeedPatch.isPatchIncluded()
                    && Settings.SHOW_POST_TEXT_IN_FEED.get();
            postTextLines = showPostText
                    ? Math.min(MAX_PREVIEW_TEXT_LINES, getValue(Settings.POST_TEXT_IN_FEED_MAX_LINES))
                    : 0;
            showViewCount = ShowViewCountPatch.isPatchIncluded()
                    && Settings.VIEW_COUNT.get() == ViewCount.SHOW;

            final boolean hideHeaderIncluded = HidePostHeaderElementsPatch.isPatchIncluded();
            hideSubredditIcon = hideHeaderIncluded && Settings.HIDE_FEED_POST_SUBREDDIT_ICON.get();
            hideUserAvatar = hideHeaderIncluded && Settings.HIDE_FEED_POST_USER_AVATAR.get();
            hideUsername = hideHeaderIncluded && Settings.HIDE_FEED_POST_USERNAME.get();
            hideModBadge = hideHeaderIncluded && Settings.HIDE_FEED_POST_MOD_BADGE.get();
            hideAuthorHeader = hideHeaderIncluded && Settings.HIDE_FEED_POST_HEADER.get();
        }
    }

    @Override
    protected void updateContentLayout() {
        switch (scene) {
            case BUTTONS -> layoutButtonsScene();
            case DETAILS -> layoutDetailsScene();
        }
    }

    private void layoutButtonsScene() {
        final float pad = PADDING_DP * density;
        final float top = VERTICAL_PAD_DP * density;
        final float iconSize = HEADER_ICON_DP * density;
        headerIconRect.set(pad, top, pad + iconSize, top + iconSize);

        final float headerCy = top + iconSize / 2f;
        textPaint.setTextSize(13f * density);
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        textPaint.getFontMetrics(fontMetrics);
        homeHeaderBaseline = headerCy - (fontMetrics.ascent + fontMetrics.descent) / 2f;
        homeTextStartX = headerIconRect.right + 8f * density;

        final float dotsSize = DOTS_SIZE_DP * density;
        dotsRect.set(virtualWidth - pad - dotsSize, headerCy - dotsSize / 2f,
                virtualWidth - pad, headerCy + dotsSize / 2f);

        textPaint.setTextSize(12f * density);
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        final float joinW = Math.max(JOIN_W_DP * density, textPaint.measureText(joinLabel) + 20f * density);
        final float joinH = JOIN_H_DP * density;
        final float joinRight = hideMenuButton ? virtualWidth - pad : dotsRect.left - 8f * density;
        joinRect.set(joinRight - joinW, headerCy - joinH / 2f, joinRight, headerCy + joinH / 2f);

        final float titleTop = headerIconRect.bottom + HEADER_GAP_DP * density;
        final float titleW = (virtualWidth - 2f * pad) * 0.82f;
        titleBar1.set(pad, titleTop, pad + titleW, titleTop + TITLE_BAR_H_DP * density);

        actionRowTop = titleBar1.bottom + 10f * density;
        layoutActionRow(pad);

        buttonsDividerY = actionRowTop + ACTION_PILL_H_DP * density + 10f * density;
        commentRowCenterY = buttonsDividerY + DIVIDER_H_DP * density + 6f * density
                + COMMENT_ROW_H_DP * density / 2f;

        if (layoutRtl) {
            mirror(headerIconRect);
            mirror(dotsRect);
            mirror(joinRect);
            mirror(titleBar1);
            homeTextStartX = virtualWidth - homeTextStartX;
        }
    }

    private void layoutActionRow(float pad) {
        startCount = 0;
        endCount = 0;

        final boolean showFirst = !hideRepost && quick1 != QuickButton.NONE;
        final boolean showSecond = !hideShare && quick2 != QuickButton.NONE;
        final boolean showShareCount = quick2 == QuickButton.SHARE && !hideShareCount;

        int voteCommentCount = 0;
        int[] voteComment = flipActionBar ? endItems : startItems;
        if (swapVoteComment) {
            if (!hideComment) {
                voteComment[voteCommentCount++] = ITEM_COMMENT;
            }
            if (!hideVoteButtons) {
                voteComment[voteCommentCount++] = ITEM_VOTE;
            }
        } else {
            if (!hideVoteButtons) {
                voteComment[voteCommentCount++] = ITEM_VOTE;
            }
            if (!hideComment) {
                voteComment[voteCommentCount++] = ITEM_COMMENT;
            }
        }

        int otherCount = 0;
        int[] other = flipActionBar ? startItems : endItems;
        if (showFirst) {
            other[otherCount++] = ITEM_FIRST;
        }
        if (showSecond) {
            other[otherCount++] = ITEM_SECOND;
        }

        if (flipActionBar) {
            startCount = otherCount;
            endCount = voteCommentCount;
        } else {
            startCount = voteCommentCount;
            endCount = otherCount;
        }

        for (int i = 0; i < MAX_ACTION_ITEMS; i++) {
            actionRects[i].setEmpty();
        }

        final float gap = ACTION_PILL_GAP_DP * density;
        final float pillH = ACTION_PILL_H_DP * density;
        final float availableW = Math.max(0f, virtualWidth - 2f * pad);

        float startW = 0f;
        for (int i = 0; i < startCount; i++) {
            if (i > 0) {
                startW += gap;
            }
            startW += measureActionPill(startItems[i], showShareCount);
        }

        float endW = 0f;
        for (int i = 0; i < endCount; i++) {
            if (i > 0) {
                endW += gap;
            }
            endW += measureActionPill(endItems[i], showShareCount);
        }

        final float minTotal = startW + endW + (startCount > 0 && endCount > 0 ? gap : 0f);
        actionRowScale = minTotal > availableW && minTotal > 0f ? availableW / minTotal : 1f;
        actionRowAnchorX = layoutRtl ? virtualWidth - pad : pad;

        float x = pad;
        for (int i = 0; i < startCount; i++) {
            final int id = startItems[i];
            final float w = measureActionPill(id, showShareCount);
            actionRects[id].set(x, actionRowTop, x + w, actionRowTop + pillH);
            x += w + gap;
        }

        final float endRight = minTotal > availableW
                ? pad + minTotal
                : virtualWidth - pad;
        float rx = endRight;
        for (int i = endCount - 1; i >= 0; i--) {
            final int id = endItems[i];
            final float w = measureActionPill(id, showShareCount);
            actionRects[id].set(rx - w, actionRowTop, rx, actionRowTop + pillH);
            rx -= w + gap;
        }

        if (layoutRtl) {
            for (int i = 0; i < MAX_ACTION_ITEMS; i++) {
                mirror(actionRects[i]);
            }
        }
    }

    private float measureActionPill(int item, boolean showShareCount) {
        final float icon = ACTION_ICON_DP * density;
        textPaint.setTextSize(12f * density);
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        return switch (item) {
            case ITEM_VOTE -> {
                final float scorePart = hideVoteCount
                        ? 0f
                        : 4f * density + textPaint.measureText(VOTE_SCORE_TEXT);
                yield 9f * density + icon + scorePart + 7f * density + density + 7f * density + icon + 9f * density;
            }
            case ITEM_COMMENT -> 9f * density + icon + 4f * density
                    + textPaint.measureText(COMMENT_COUNT_TEXT) + 10f * density;
            case ITEM_SECOND -> showShareCount
                    ? 8f * density + icon + 4f * density + textPaint.measureText(SHARE_COUNT_TEXT) + 10f * density
                    : 36f * density;
            default -> 36f * density;
        };
    }

    private void layoutDetailsScene() {
        final float pad = PADDING_DP * density;
        final float iconSize = HEADER_ICON_DP * density;
        final float dotsSize = DOTS_SIZE_DP * density;

        final float homeTop = VERTICAL_PAD_DP * density;
        headerIconRect.set(pad, homeTop, pad + iconSize, homeTop + iconSize);
        final float homeCy = homeTop + iconSize / 2f;
        homeTextStartX = hideSubredditIcon ? pad : headerIconRect.right + 8f * density;
        dotsRect.set(virtualWidth - pad - dotsSize, homeCy - dotsSize / 2f,
                virtualWidth - pad, homeCy + dotsSize / 2f);

        textPaint.setTextSize(13f * density);
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        textPaint.getFontMetrics(fontMetrics);
        homeHeaderBaseline = homeCy - (fontMetrics.ascent + fontMetrics.descent) / 2f;

        final float title1Top = headerIconRect.bottom + HEADER_GAP_DP * density;
        final float contentW = virtualWidth - 2f * pad;
        titleBar1.set(pad, title1Top, pad + contentW * 0.92f, title1Top + TITLE_BAR_H_DP * density);
        final float title2Top = titleBar1.bottom + TITLE_BAR_GAP_DP * density;
        titleBar2.set(pad, title2Top, pad + contentW * 0.56f, title2Top + TITLE_BAR_H_DP * density);

        float afterTitle = titleBar2.bottom;
        if (showFlair) {
            final float flairTop = afterTitle + FLAIR_GAP_DP * density;
            textPaint.setTextSize(10f * density);
            textPaint.setTypeface(Typeface.DEFAULT_BOLD);
            final float flairW = textPaint.measureText(flairLabel) + 16f * density;
            flairRect.set(pad, flairTop, pad + flairW, flairTop + FLAIR_H_DP * density);
            afterTitle = flairRect.bottom;
        } else {
            flairRect.setEmpty();
        }

        final float picTop = afterTitle + HEADER_GAP_DP * density;
        pictureRect.set(pad, picTop, virtualWidth - pad, picTop + PICTURE_H_DP * density);
        if (cachedPictureTop != pictureRect.top || cachedPictureBottom != pictureRect.bottom) {
            cachedPictureTop = pictureRect.top;
            cachedPictureBottom = pictureRect.bottom;
            imagePaint.setShader(new LinearGradient(
                    pictureRect.left, pictureRect.top, pictureRect.right, pictureRect.bottom,
                    PICTURE_START_COLOR, PICTURE_END_COLOR, Shader.TileMode.CLAMP));
        }

        float homeBottom = pictureRect.bottom;
        if (postTextLines > 0) {
            homeBottom += TEXT_BAR_TOP_GAP_DP * density
                    + (postTextLines * TEXT_BAR_STEP_DP - (TEXT_BAR_STEP_DP - TEXT_BAR_H_DP)) * density;
        }
        detailsDividerY = homeBottom + VERTICAL_PAD_DP * density;

        final float authorTop = detailsDividerY + DIVIDER_H_DP * density + VERTICAL_PAD_DP * density;
        authorAvatarRect.set(pad, authorTop, pad + iconSize, authorTop + iconSize);
        final float authorCy = authorTop + iconSize / 2f;
        authorTextStartX = hideUserAvatar ? pad : authorAvatarRect.right + 8f * density;
        authorDotsRect.set(virtualWidth - pad - dotsSize, authorCy - dotsSize / 2f,
                virtualWidth - pad, authorCy + dotsSize / 2f);

        textPaint.setTextSize(13f * density);
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        textPaint.getFontMetrics(fontMetrics);
        authorHeaderBaseline = authorCy - (fontMetrics.ascent + fontMetrics.descent) / 2f;
        authorNameWidth = textPaint.measureText(AUTHOR_TEXT);

        final float badgeSize = 13f * density;
        final float badgeLeft = authorTextStartX + authorNameWidth + 4f * density;
        modBadgeRect.set(badgeLeft, authorCy - badgeSize / 2f, badgeLeft + badgeSize, authorCy + badgeSize / 2f);

        final float authorTitleTop = hideAuthorHeader
                ? authorTop
                : authorAvatarRect.bottom + HEADER_GAP_DP * density;
        authorTitleBar.set(pad, authorTitleTop, pad + contentW * 0.78f, authorTitleTop + TITLE_BAR_H_DP * density);

        if (layoutRtl) {
            mirror(headerIconRect);
            mirror(dotsRect);
            mirror(titleBar1);
            mirror(titleBar2);
            mirror(flairRect);
            mirror(authorAvatarRect);
            mirror(authorDotsRect);
            mirror(modBadgeRect);
            mirror(authorTitleBar);
            homeTextStartX = virtualWidth - homeTextStartX;
            authorTextStartX = virtualWidth - authorTextStartX;
        }
    }

    @Override
    protected void drawContent(Canvas canvas) {
        fillPaint.setColor(backgroundColor);
        canvas.drawRect(sceneRect, fillPaint);

        switch (scene) {
            case BUTTONS -> drawButtonsScene(canvas);
            case DETAILS -> drawDetailsScene(canvas);
        }
    }

    private void drawButtonsScene(Canvas canvas) {
        fillPaint.setColor(SNOO_COLOR);
        AvatarShapePatch.drawPreviewAvatar(canvas, headerIconRect, fillPaint);

        drawNameAndAge(canvas, homeTextStartX, homeHeaderBaseline, SUBREDDIT_TEXT);

        if (!hideJoin) {
            fillPaint.setColor(accentButtonColor);
            final float r = joinRect.height() / 2f;
            canvas.drawRoundRect(joinRect, r, r, fillPaint);
            textPaint.setTextSize(12f * density);
            textPaint.setTypeface(Typeface.DEFAULT_BOLD);
            textPaint.setColor(accentButtonTextColor);
            drawCenteredText(canvas, joinLabel, joinRect);
        }
        if (!hideMenuButton) {
            drawVerticalDots(canvas, dotsRect.centerX(), dotsRect.centerY(), mutedColor);
        }

        drawRoundedBar(canvas, titleBar1.left, titleBar1.top, titleBar1.right, titleBar1.bottom, foregroundColor);

        drawActionRow(canvas);

        fillPaint.setColor(dividerColor);
        canvas.drawRect(0f, buttonsDividerY, virtualWidth, buttonsDividerY + DIVIDER_H_DP * density, fillPaint);

        drawCommentActionRow(canvas);
    }

    private void drawActionRow(Canvas canvas) {
        if (startCount == 0 && endCount == 0) {
            return;
        }

        final boolean showShareCount = quick2 == QuickButton.SHARE && !hideShareCount;
        final float rowCy = actionRowTop + ACTION_PILL_H_DP * density / 2f;
        final int saveCount = canvas.save();
        if (actionRowScale < 1f) {
            canvas.scale(actionRowScale, actionRowScale, actionRowAnchorX, rowCy);
        }

        for (int i = 0; i < startCount; i++) {
            drawActionPill(canvas, startItems[i], showShareCount);
        }
        for (int i = 0; i < endCount; i++) {
            drawActionPill(canvas, endItems[i], showShareCount);
        }

        canvas.restoreToCount(saveCount);
    }

    private void drawActionPill(Canvas canvas, int item, boolean showShareCount) {
        RectF rect = actionRects[item];
        final float r = rect.height() / 2f;
        strokePaint.setColor(outlineColor);
        strokePaint.setStrokeWidth(density);
        canvas.drawRoundRect(rect, r, r, strokePaint);

        final float iconSize = ACTION_ICON_DP * density;
        final float iconTop = rect.centerY() - iconSize / 2f;

        switch (item) {
            case ITEM_VOTE -> {
                final float dir = layoutRtl ? -1f : 1f;
                float cursor = layoutRtl ? rect.right - 9f * density : rect.left + 9f * density;
                setHorizontalRect(workRect, cursor, iconTop, iconSize, iconSize, dir);
                drawVoteIcon(canvas, upvoteIcon, workRect, foregroundColor, true);
                cursor += dir * iconSize;

                if (!hideVoteCount) {
                    cursor += dir * 4f * density;
                    textPaint.setTextSize(12f * density);
                    textPaint.setTypeface(Typeface.DEFAULT_BOLD);
                    textPaint.setColor(foregroundColor);
                    textPaint.setTextAlign(layoutRtl ? Paint.Align.RIGHT : Paint.Align.LEFT);
                    textPaint.getFontMetrics(fontMetrics);
                    final float baseline = rect.centerY() - (fontMetrics.ascent + fontMetrics.descent) / 2f;
                    canvas.drawText(VOTE_SCORE_TEXT, cursor, baseline, textPaint);
                    cursor += dir * textPaint.measureText(VOTE_SCORE_TEXT);
                }

                cursor += dir * 7f * density;
                fillPaint.setColor(outlineColor);
                final float divHalf = 0.5f * density;
                canvas.drawRect(cursor - divHalf, rect.top + 8f * density,
                        cursor + divHalf, rect.bottom - 8f * density, fillPaint);
                cursor += dir * (density + 7f * density);

                setHorizontalRect(workRect, cursor, iconTop, iconSize, iconSize, dir);
                drawVoteIcon(canvas, downvoteIcon, workRect, foregroundColor, false);
            }
            case ITEM_COMMENT -> {
                final float dir = layoutRtl ? -1f : 1f;
                float cursor = layoutRtl ? rect.right - 9f * density : rect.left + 9f * density;
                setHorizontalRect(workRect, cursor, iconTop, iconSize, iconSize, dir);
                drawTintedIcon(canvas, commentIcon, workRect, foregroundColor);
                cursor += dir * (iconSize + 4f * density);

                textPaint.setTextSize(12f * density);
                textPaint.setTypeface(Typeface.DEFAULT_BOLD);
                textPaint.setColor(foregroundColor);
                textPaint.setTextAlign(layoutRtl ? Paint.Align.RIGHT : Paint.Align.LEFT);
                textPaint.getFontMetrics(fontMetrics);
                final float baseline = rect.centerY() - (fontMetrics.ascent + fontMetrics.descent) / 2f;
                canvas.drawText(COMMENT_COUNT_TEXT, cursor, baseline, textPaint);
            }
            case ITEM_FIRST -> drawCenteredIcon(canvas, quickIcons[quick1.ordinal()], rect, iconSize,
                    foregroundColor, isDirectionalQuickButton(quick1));
            case ITEM_SECOND -> {
                Drawable icon = quickIcons[quick2.ordinal()];
                final boolean directional = isDirectionalQuickButton(quick2);
                if (showShareCount) {
                    final float dir = layoutRtl ? -1f : 1f;
                    float cursor = layoutRtl ? rect.right - 8f * density : rect.left + 8f * density;
                    setHorizontalRect(workRect, cursor, iconTop, iconSize, iconSize, dir);
                    if (directional) {
                        drawDirectionalIcon(canvas, icon, workRect, foregroundColor);
                    } else {
                        drawTintedIcon(canvas, icon, workRect, foregroundColor);
                    }
                    cursor += dir * (iconSize + 4f * density);

                    textPaint.setTextSize(12f * density);
                    textPaint.setTypeface(Typeface.DEFAULT_BOLD);
                    textPaint.setColor(foregroundColor);
                    textPaint.setTextAlign(layoutRtl ? Paint.Align.RIGHT : Paint.Align.LEFT);
                    textPaint.getFontMetrics(fontMetrics);
                    final float baseline = rect.centerY() - (fontMetrics.ascent + fontMetrics.descent) / 2f;
                    canvas.drawText(SHARE_COUNT_TEXT, cursor, baseline, textPaint);
                } else {
                    drawCenteredIcon(canvas, icon, rect, iconSize, foregroundColor, directional);
                }
            }
        }
    }

    private void drawCommentActionRow(Canvas canvas) {
        final float pad = PADDING_DP * density;
        final float iconSize = ACTION_ICON_DP * density;
        final float iconTop = commentRowCenterY - iconSize / 2f;
        final float gap = COMMENT_ICON_GAP_DP * density;
        // Drawn from the end edge backwards so it stays end-aligned regardless of Award/score visibility.
        final float dir = layoutRtl ? 1f : -1f;
        float cursor = layoutRtl ? pad : virtualWidth - pad;

        setHorizontalRect(workRect, cursor, iconTop, iconSize, iconSize, dir);
        drawVoteIcon(canvas, downvoteIcon, workRect, mutedColor, false);
        cursor += dir * (iconSize + 4f * density);

        if (!hideVoteCount) {
            textPaint.setTextSize(12f * density);
            textPaint.setTypeface(Typeface.DEFAULT_BOLD);
            textPaint.setColor(mutedColor);
            textPaint.setTextAlign(layoutRtl ? Paint.Align.LEFT : Paint.Align.RIGHT);
            textPaint.getFontMetrics(fontMetrics);
            final float baseline = commentRowCenterY - (fontMetrics.ascent + fontMetrics.descent) / 2f;
            canvas.drawText(VOTE_SCORE_TEXT, cursor, baseline, textPaint);
            cursor += dir * (textPaint.measureText(VOTE_SCORE_TEXT) + 4f * density);
        }

        setHorizontalRect(workRect, cursor, iconTop, iconSize, iconSize, dir);
        drawVoteIcon(canvas, upvoteIcon, workRect, mutedColor, true);
        cursor += dir * (iconSize + gap);

        if (!hideAward) {
            setHorizontalRect(workRect, cursor, iconTop, iconSize, iconSize, dir);
            drawTintedIcon(canvas, awardIcon, workRect, mutedColor);
            cursor += dir * (iconSize + gap);
        }

        setHorizontalRect(workRect, cursor, iconTop, iconSize, iconSize, dir);
        drawDirectionalIcon(canvas, replyIcon, workRect, mutedColor);
        cursor += dir * (iconSize + gap);

        setHorizontalRect(workRect, cursor, iconTop, iconSize, iconSize, dir);
        drawVerticalDots(canvas, workRect.centerX(), commentRowCenterY, mutedColor);
    }

    private void drawDetailsScene(Canvas canvas) {
        final float pad = PADDING_DP * density;

        if (!hideSubredditIcon) {
            fillPaint.setColor(SNOO_COLOR);
            AvatarShapePatch.drawPreviewAvatar(canvas, headerIconRect, fillPaint);
        }
        drawNameAndAge(canvas, homeTextStartX, homeHeaderBaseline, SUBREDDIT_TEXT);
        drawVerticalDots(canvas, dotsRect.centerX(), dotsRect.centerY(), mutedColor);

        drawRoundedBar(canvas, titleBar1.left, titleBar1.top, titleBar1.right, titleBar1.bottom, foregroundColor);
        drawRoundedBar(canvas, titleBar2.left, titleBar2.top, titleBar2.right, titleBar2.bottom, foregroundColor);

        if (showFlair) {
            fillPaint.setColor(FLAIR_BG_COLOR);
            final float r = flairRect.height() / 2f;
            canvas.drawRoundRect(flairRect, r, r, fillPaint);
            textPaint.setTextSize(10f * density);
            textPaint.setTypeface(Typeface.DEFAULT_BOLD);
            textPaint.setColor(Color.WHITE);
            drawCenteredText(canvas, flairLabel, flairRect);
        }

        final float picR = CornerStylePatch.getPreviewCornerSize(PICTURE_CORNER_DP) * density;
        canvas.drawRoundRect(pictureRect, picR, picR, imagePaint);

        if (postTextLines > 0) {
            final float lineStart = pictureRect.top + pictureRect.height() + TEXT_BAR_TOP_GAP_DP * density;
            final float fullW = virtualWidth - 2f * pad;
            for (int i = 0; i < postTextLines; i++) {
                final boolean isLast = i == postTextLines - 1;
                final float widthRatio = isLast ? (postTextLines == 1 ? 0.74f : 0.56f) : (i % 2 == 0 ? 0.96f : 0.88f);
                final float barW = fullW * widthRatio;
                final float left = layoutRtl ? virtualWidth - pad - barW : pad;
                final float top = lineStart + i * TEXT_BAR_STEP_DP * density;
                drawRoundedBar(canvas, left, top, left + barW, top + TEXT_BAR_H_DP * density, mutedColor);
            }
        }

        fillPaint.setColor(dividerColor);
        canvas.drawRect(0f, detailsDividerY, virtualWidth, detailsDividerY + DIVIDER_H_DP * density, fillPaint);

        if (!hideAuthorHeader) {
            if (!hideUserAvatar) {
                fillPaint.setColor(AUTHOR_AVATAR_COLOR);
                AvatarShapePatch.drawPreviewAvatar(canvas, authorAvatarRect, fillPaint);
            }
            drawAuthorHeaderText(canvas);
            drawVerticalDots(canvas, authorDotsRect.centerX(), authorDotsRect.centerY(), mutedColor);
        }

        drawRoundedBar(canvas, authorTitleBar.left, authorTitleBar.top,
                authorTitleBar.right, authorTitleBar.bottom, foregroundColor);
    }

    private void drawAuthorHeaderText(Canvas canvas) {
        final float dir = layoutRtl ? -1f : 1f;
        textPaint.setTextSize(13f * density);
        textPaint.setTextAlign(layoutRtl ? Paint.Align.RIGHT : Paint.Align.LEFT);

        if (hideUsername) {
            if (showViewCount) {
                textPaint.setTypeface(Typeface.DEFAULT);
                textPaint.setColor(mutedColor);
                canvas.drawText(viewsLabel, authorTextStartX, authorHeaderBaseline, textPaint);
            }
            return;
        }

        float cursor = authorTextStartX;
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        textPaint.setColor(foregroundColor);
        cursor = drawTextAdvance(canvas, AUTHOR_TEXT, cursor, authorHeaderBaseline, dir);

        if (!hideModBadge) {
            if (!drawTintedIcon(canvas, modFillIcon, modBadgeRect, MOD_BADGE_COLOR)) {
                fillPaint.setColor(MOD_BADGE_COLOR);
                canvas.drawOval(modBadgeRect, fillPaint);
            }
            cursor += dir * (modBadgeRect.width() + 4f * density);
        }

        textPaint.setTypeface(Typeface.DEFAULT);
        textPaint.setColor(mutedColor);
        cursor = drawTextAdvance(canvas, SEPARATOR, cursor, authorHeaderBaseline, dir);
        cursor = drawTextAdvance(canvas, AGE_TEXT, cursor, authorHeaderBaseline, dir);
        if (showViewCount) {
            cursor = drawTextAdvance(canvas, SEPARATOR, cursor, authorHeaderBaseline, dir);
            canvas.drawText(viewsLabel, cursor, authorHeaderBaseline, textPaint);
        }
    }

    private void drawNameAndAge(Canvas canvas, float startX, float baseline, String name) {
        final float dir = layoutRtl ? -1f : 1f;
        textPaint.setTextSize(13f * density);
        textPaint.setTextAlign(layoutRtl ? Paint.Align.RIGHT : Paint.Align.LEFT);

        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        textPaint.setColor(foregroundColor);
        float cursor = drawTextAdvance(canvas, name, startX, baseline, dir);

        textPaint.setTypeface(Typeface.DEFAULT);
        textPaint.setColor(mutedColor);
        cursor = drawTextAdvance(canvas, SEPARATOR, cursor, baseline, dir);
        canvas.drawText(AGE_TEXT, cursor, baseline, textPaint);
    }

    private float drawTextAdvance(Canvas canvas, String text, float cursor, float baseline, float dir) {
        canvas.drawText(text, cursor, baseline, textPaint);
        return cursor + dir * textPaint.measureText(text);
    }

    private static boolean isDirectionalQuickButton(QuickButton button) {
        return button == QuickButton.REPOST || button == QuickButton.SHARE;
    }

    private void drawCenteredIcon(Canvas canvas, @Nullable Drawable icon, RectF container,
                                  float size, @ColorInt int color, boolean directional) {
        final float half = size / 2f;
        workRect.set(container.centerX() - half, container.centerY() - half,
                container.centerX() + half, container.centerY() + half);
        if (directional) {
            drawDirectionalIcon(canvas, icon, workRect, color);
        } else {
            drawTintedIcon(canvas, icon, workRect, color);
        }
    }

    private void drawVoteIcon(Canvas canvas, @Nullable Drawable icon, RectF rect,
                              @ColorInt int color, boolean up) {
        if (drawTintedIcon(canvas, icon, rect, color)) {
            return;
        }
        final float cx = rect.centerX();
        final float cy = rect.centerY();
        final float dir = up ? -1f : 1f;
        strokePaint.setColor(color);
        strokePaint.setStrokeWidth(1.6f * density);
        iconPath.rewind();
        iconPath.moveTo(cx - 5f * density, cy - dir * 1f * density);
        iconPath.lineTo(cx, cy + dir * 5.5f * density);
        iconPath.lineTo(cx + 5f * density, cy - dir * 1f * density);
        canvas.drawPath(iconPath, strokePaint);
    }

    private void drawVerticalDots(Canvas canvas, float cx, float cy, @ColorInt int color) {
        fillPaint.setColor(color);
        final float r = 1.6f * density;
        final float step = 4.6f * density;
        canvas.drawCircle(cx, cy - step, r, fillPaint);
        canvas.drawCircle(cx, cy, r, fillPaint);
        canvas.drawCircle(cx, cy + step, r, fillPaint);
    }

    private static void setHorizontalRect(RectF out, float edgeX, float top,
                                          float width, float height, float dir) {
        if (dir >= 0f) {
            out.set(edgeX, top, edgeX + width, top + height);
        } else {
            out.set(edgeX - width, top, edgeX, top + height);
        }
    }
}
