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
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;

import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;

import app.morphe.extension.reddit.patches.PostButtonStylePatch.Position;
import app.morphe.extension.reddit.patches.QuickButtonsPatch.QuickButton;
import app.morphe.extension.reddit.patches.ShowViewCountPatch.ViewCount;
import app.morphe.extension.reddit.settings.Settings;

/**
 * Live preview of feed posts, action bar buttons and post detail elements for the settings.
 * Reads the current saved settings so restart-only options show their result immediately.
 */
public final class PostPreview extends ScenePreview {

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
    private static final float COMMENT_PILL_PAD_DP = 9f;
    private static final float SHARE_PILL_PAD_DP = 8f;
    private static final float COUNT_TEXT_DP = 12f;
    private static final float COUNT_GAP_DP = 4f;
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
    private static final String SEPARATOR = " · ";
    private static final String VOTE_SCORE_TEXT = "42";
    private static final String COMMENT_COUNT_TEXT = "7";
    private static final String SHARE_COUNT_TEXT = "3";

    private static final int ITEM_VOTE = 0;
    private static final int ITEM_COMMENT = 1;
    private static final int ITEM_FIRST = 2;
    private static final int ITEM_SECOND = 3;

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
    private final Position[] actionPositions = {
            Position.FULL, Position.FULL, Position.FULL, Position.FULL
    };
    private final Position[] firstGroupPositions = new Position[3];
    private final Path pillPath = new Path();
    private final float[] pillCornerRadii = new float[8];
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
    private float cachedPictureTop = -1f;
    private float cachedPictureBottom = -1f;

    private boolean hideJoin;
    private boolean hideMenuButton;
    private boolean hideAward;
    private boolean hideComment;
    private boolean hideVoteButtons;
    private boolean hideVoteCount;
    private boolean hideShareCount;
    private QuickButton firstButton = QuickButton.REPOST;
    private QuickButton secondButton = QuickButton.SHARE;
    private boolean flipActionBar;
    private boolean swapVoteComment;
    private boolean buttonsJoined;
    private boolean buttonsTonal;
    @ColorInt
    private int tonalColor;
    private float innerCornerPx;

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
            hideJoin = hideButtonsIncluded && Settings.HIDE_POST_JOIN_BUTTON.get();
            hideAward = hideButtonsIncluded && Settings.HIDE_POST_AWARD_BUTTON.get();

            final boolean actionBarIncluded = hideButtonsIncluded && HidePostButtonsPatch.isActionBarIncluded();
            hideComment = actionBarIncluded && Settings.HIDE_POST_COMMENT_BUTTON.get();
            hideVoteButtons = actionBarIncluded && Settings.HIDE_POST_VOTE_BUTTONS.get();
            hideVoteCount = actionBarIncluded && Settings.HIDE_POST_VOTE_COUNT.get();
            hideShareCount = actionBarIncluded && Settings.HIDE_POST_SHARE_COUNT.get();

            final boolean hasRepost = !(actionBarIncluded && Settings.HIDE_POST_REPOST_BUTTON.get());
            final boolean hasShare = !(actionBarIncluded && Settings.HIDE_POST_SHARE_BUTTON.get());
            firstButton = QuickButtonsPatch.getShownFirstButton(hasRepost, hasShare);
            secondButton = QuickButtonsPatch.getShownSecondButton(hasRepost, hasShare);

            hideMenuButton = HidePostMenuButtonPatch.isPatchIncluded()
                    && Settings.HIDE_FEED_POST_MENU_BUTTON.get();

            final boolean flipIncluded = FlipPostActionBarPatch.isPatchIncluded();
            flipActionBar = flipIncluded && Settings.FLIP_POST_ACTION_BAR.get();
            swapVoteComment = flipIncluded && Settings.SWAP_POST_VOTE_COMMENT_BUTTONS.get();

            buttonsJoined = PostButtonStylePatch.isPreviewJoined();
            buttonsTonal = PostButtonStylePatch.isPreviewTonal();
            innerCornerPx = CornerStylePatch.getPreviewCornerSize(PostButtonStylePatch.INNER_DP) * density;
            tonalColor = !buttonsTonal ? Color.TRANSPARENT
                    : ThemePatch.isPatchIncluded()
                    ? ThemePatch.getTonalPreviewColor(ThemePatch.getPreviewColors(darkMode, false), false, darkMode)
                    : toArgb(ThemePatch.getTonalColor(darkMode));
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
        setTextStyle(13f, Typeface.DEFAULT_BOLD);
        homeHeaderBaseline = getTextBaseline(headerCy);
        homeTextStartX = headerIconRect.right + 8f * density;

        final float dotsSize = DOTS_SIZE_DP * density;
        dotsRect.set(virtualWidth - pad - dotsSize, headerCy - dotsSize / 2f,
                virtualWidth - pad, headerCy + dotsSize / 2f);

        setTextStyle(12f, Typeface.DEFAULT_BOLD);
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
        final int voteCommentCount = addShownItems(flipActionBar ? endItems : startItems,
                swapVoteComment ? ITEM_COMMENT : ITEM_VOTE,
                swapVoteComment ? ITEM_VOTE : ITEM_COMMENT);
        final int otherCount = addShownItems(flipActionBar ? startItems : endItems, ITEM_FIRST, ITEM_SECOND);
        startCount = flipActionBar ? otherCount : voteCommentCount;
        endCount = flipActionBar ? voteCommentCount : otherCount;

        for (int i = 0; i < actionRects.length; i++) {
            actionRects[i].setEmpty();
            actionPositions[i] = Position.FULL;
        }
        if (buttonsJoined) {
            PostButtonStylePatch.computeFirstGroupPositions(
                    !hideVoteButtons, !hideComment, false, swapVoteComment, firstGroupPositions);
            actionPositions[ITEM_VOTE] = firstGroupPositions[0];
            actionPositions[ITEM_COMMENT] = firstGroupPositions[1];

            final boolean showFirst = isShown(ITEM_FIRST);
            final boolean showSecond = isShown(ITEM_SECOND);
            final int otherTotal = (showFirst ? 1 : 0) + (showSecond ? 1 : 0);
            int otherSlot = 0;
            if (showFirst) actionPositions[ITEM_FIRST] = PostButtonStylePatch.getPosition(otherSlot++, otherTotal);
            if (showSecond) actionPositions[ITEM_SECOND] = PostButtonStylePatch.getPosition(otherSlot, otherTotal);
        }

        final float gap = (buttonsJoined ? PostButtonStylePatch.GAP_DP : ACTION_PILL_GAP_DP) * density;
        final float groupGap = ACTION_PILL_GAP_DP * density;
        final float pillH = ACTION_PILL_H_DP * density;
        final float availableW = virtualWidth - 2f * pad;
        final float minTotal = measureItems(startItems, startCount, gap) + measureItems(endItems, endCount, gap)
                + (startCount > 0 && endCount > 0 ? groupGap : 0f);
        actionRowScale = minTotal > availableW ? availableW / minTotal : 1f;
        actionRowAnchorX = layoutRtl ? virtualWidth - pad : pad;

        float x = pad;
        for (int i = 0; i < startCount; i++) {
            final int item = startItems[i];
            final float w = measureActionPill(item);
            actionRects[item].set(x, actionRowTop, x + w, actionRowTop + pillH);
            x += w + gap;
        }

        x = pad + Math.max(minTotal, availableW);
        for (int i = endCount - 1; i >= 0; i--) {
            final int item = endItems[i];
            final float w = measureActionPill(item);
            actionRects[item].set(x - w, actionRowTop, x, actionRowTop + pillH);
            x -= w + gap;
        }

        if (layoutRtl) {
            for (RectF rect : actionRects) {
                mirror(rect);
            }
        }
    }

    private boolean isShown(int item) {
        return switch (item) {
            case ITEM_VOTE -> !hideVoteButtons;
            case ITEM_COMMENT -> !hideComment;
            default -> getQuickButton(item) != QuickButton.NONE;
        };
    }

    /**
     * @return The number of items that are shown and were added.
     */
    private int addShownItems(int[] items, int first, int second) {
        int count = 0;
        if (isShown(first)) {
            items[count++] = first;
        }
        if (isShown(second)) {
            items[count++] = second;
        }
        return count;
    }

    private QuickButton getQuickButton(int item) {
        return item == ITEM_FIRST ? firstButton : secondButton;
    }

    /**
     * The count belongs to the Share button, in whichever position it is shown.
     */
    private boolean showShareCount(QuickButton button) {
        return button == QuickButton.SHARE && !hideShareCount;
    }

    private float measureItems(int[] items, int count, float gap) {
        float width = gap * Math.max(0, count - 1);
        for (int i = 0; i < count; i++) {
            width += measureActionPill(items[i]);
        }
        return width;
    }

    private float measureActionPill(int item) {
        final float icon = ACTION_ICON_DP * density;
        setTextStyle(COUNT_TEXT_DP, Typeface.DEFAULT_BOLD);
        return switch (item) {
            case ITEM_VOTE -> {
                final float scorePart = hideVoteCount
                        ? 0f
                        : COUNT_GAP_DP * density + textPaint.measureText(VOTE_SCORE_TEXT);
                yield 9f * density + icon + scorePart + 7f * density + density + 7f * density + icon + 9f * density;
            }
            case ITEM_COMMENT -> COMMENT_PILL_PAD_DP * density + icon + COUNT_GAP_DP * density
                    + textPaint.measureText(COMMENT_COUNT_TEXT) + 10f * density;
            default -> showShareCount(getQuickButton(item))
                    ? SHARE_PILL_PAD_DP * density + icon + COUNT_GAP_DP * density
                            + textPaint.measureText(SHARE_COUNT_TEXT) + 10f * density
                    : 36f * density;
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

        setTextStyle(13f, Typeface.DEFAULT_BOLD);
        homeHeaderBaseline = getTextBaseline(homeCy);

        final float title1Top = headerIconRect.bottom + HEADER_GAP_DP * density;
        final float contentW = virtualWidth - 2f * pad;
        titleBar1.set(pad, title1Top, pad + contentW * 0.92f, title1Top + TITLE_BAR_H_DP * density);
        final float title2Top = titleBar1.bottom + TITLE_BAR_GAP_DP * density;
        titleBar2.set(pad, title2Top, pad + contentW * 0.56f, title2Top + TITLE_BAR_H_DP * density);

        float afterTitle = titleBar2.bottom;
        if (showFlair) {
            final float flairTop = afterTitle + FLAIR_GAP_DP * density;
            setTextStyle(10f, Typeface.DEFAULT_BOLD);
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

        setTextStyle(13f, Typeface.DEFAULT_BOLD);
        authorHeaderBaseline = getTextBaseline(authorCy);
        final float authorNameWidth = textPaint.measureText(AUTHOR_TEXT);

        final float badgeSize = 13f * density;
        final float badgeLeft = authorTextStartX + (hideUsername ? 0f : authorNameWidth + 4f * density);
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
            drawRoundedBar(canvas, joinRect, accentButtonColor);
            setTextStyle(12f, Typeface.DEFAULT_BOLD);
            textPaint.setColor(accentButtonTextColor);
            drawCenteredText(canvas, joinLabel, joinRect);
        }
        if (!hideMenuButton) {
            drawVerticalDots(canvas, dotsRect.centerX(), dotsRect.centerY(), mutedColor);
        }

        drawRoundedBar(canvas, titleBar1, foregroundColor);

        drawActionRow(canvas);

        fillPaint.setColor(dividerColor);
        canvas.drawRect(0f, buttonsDividerY, virtualWidth, buttonsDividerY + DIVIDER_H_DP * density, fillPaint);

        drawCommentActionRow(canvas);
    }

    private void drawActionRow(Canvas canvas) {
        final float rowCy = actionRowTop + ACTION_PILL_H_DP * density / 2f;
        final int saveCount = canvas.save();
        canvas.scale(actionRowScale, actionRowScale, actionRowAnchorX, rowCy);

        for (int i = 0; i < startCount; i++) {
            drawActionPill(canvas, startItems[i]);
        }
        for (int i = 0; i < endCount; i++) {
            drawActionPill(canvas, endItems[i]);
        }

        canvas.restoreToCount(saveCount);
    }

    private void drawActionPill(Canvas canvas, int item) {
        RectF rect = actionRects[item];
        final Position position = actionPositions[item];
        if (position == Position.FULL && !buttonsTonal) {
            final float r = rect.height() / 2f;
            strokePaint.setColor(outlineColor);
            strokePaint.setStrokeWidth(density);
            canvas.drawRoundRect(rect, r, r, strokePaint);
        } else {
            Path path = PostButtonStylePatch.buildButtonPath(pillPath, pillCornerRadii,
                    rect.left, rect.top, rect.right, rect.bottom, position, innerCornerPx, layoutRtl);
            if (buttonsTonal) {
                fillPaint.setColor(tonalColor);
                canvas.drawPath(path, fillPaint);
            } else {
                strokePaint.setColor(outlineColor);
                strokePaint.setStrokeWidth(density);
                canvas.drawPath(path, strokePaint);
            }
        }

        final float iconSize = ACTION_ICON_DP * density;
        final float dir = layoutRtl ? -1f : 1f;
        final float startX = layoutRtl ? rect.right : rect.left;

        switch (item) {
            case ITEM_VOTE -> {
                float cursor = startX + dir * 9f * density;
                setIconRect(cursor, rect.centerY(), dir);
                drawTintedIcon(canvas, upvoteIcon, workRect, foregroundColor);
                cursor += dir * iconSize;

                if (!hideVoteCount) {
                    cursor += dir * COUNT_GAP_DP * density;
                    cursor += dir * drawCount(canvas, VOTE_SCORE_TEXT, cursor, rect.centerY(), dir, foregroundColor);
                }

                cursor += dir * 7f * density;
                fillPaint.setColor(outlineColor);
                final float divHalf = 0.5f * density;
                canvas.drawRect(cursor - divHalf, rect.top + 8f * density,
                        cursor + divHalf, rect.bottom - 8f * density, fillPaint);
                cursor += dir * (density + 7f * density);

                setIconRect(cursor, rect.centerY(), dir);
                drawTintedIcon(canvas, downvoteIcon, workRect, foregroundColor);
            }
            case ITEM_COMMENT -> {
                final float iconX = startX + dir * COMMENT_PILL_PAD_DP * density;
                setIconRect(iconX, rect.centerY(), dir);
                drawTintedIcon(canvas, commentIcon, workRect, foregroundColor);
                drawCount(canvas, COMMENT_COUNT_TEXT, iconX + dir * (iconSize + COUNT_GAP_DP * density),
                        rect.centerY(), dir, foregroundColor);
            }
            default -> {
                QuickButton button = getQuickButton(item);
                if (showShareCount(button)) {
                    final float iconX = startX + dir * SHARE_PILL_PAD_DP * density;
                    setIconRect(iconX, rect.centerY(), dir);
                    drawCount(canvas, SHARE_COUNT_TEXT, iconX + dir * (iconSize + COUNT_GAP_DP * density),
                            rect.centerY(), dir, foregroundColor);
                } else {
                    setIconRect(rect.centerX() - dir * iconSize / 2f, rect.centerY(), dir);
                }

                Drawable icon = quickIcons[button.ordinal()];
                if (button == QuickButton.REPOST || button == QuickButton.SHARE) {
                    drawDirectionalIcon(canvas, icon, workRect, foregroundColor);
                } else {
                    drawTintedIcon(canvas, icon, workRect, foregroundColor);
                }
            }
        }
    }

    private void drawCommentActionRow(Canvas canvas) {
        final float pad = PADDING_DP * density;
        final float iconSize = ACTION_ICON_DP * density;
        final float gap = COMMENT_ICON_GAP_DP * density;
        // Drawn from the end edge backwards so it stays end-aligned regardless of Award/score visibility.
        final float dir = layoutRtl ? 1f : -1f;
        float cursor = layoutRtl ? pad : virtualWidth - pad;

        setIconRect(cursor, commentRowCenterY, dir);
        drawTintedIcon(canvas, downvoteIcon, workRect, mutedColor);
        cursor += dir * (iconSize + COUNT_GAP_DP * density);

        if (!hideVoteCount) {
            cursor += dir * drawCount(canvas, VOTE_SCORE_TEXT, cursor, commentRowCenterY, dir, mutedColor);
            cursor += dir * COUNT_GAP_DP * density;
        }

        setIconRect(cursor, commentRowCenterY, dir);
        drawTintedIcon(canvas, upvoteIcon, workRect, mutedColor);
        cursor += dir * (iconSize + gap);

        if (!hideAward) {
            setIconRect(cursor, commentRowCenterY, dir);
            drawTintedIcon(canvas, awardIcon, workRect, mutedColor);
            cursor += dir * (iconSize + gap);
        }

        setIconRect(cursor, commentRowCenterY, dir);
        drawDirectionalIcon(canvas, replyIcon, workRect, mutedColor);
        cursor += dir * (iconSize + gap);

        drawVerticalDots(canvas, cursor + dir * iconSize / 2f, commentRowCenterY, mutedColor);
    }

    /**
     * Sets {@link #workRect} to the bounds of an action icon.
     *
     * @param edgeX Edge the icon starts at.
     * @param dir   1 if the icon is on the right of the edge, or -1 if it is on the left.
     */
    private void setIconRect(float edgeX, float centerY, float dir) {
        final float size = ACTION_ICON_DP * density;
        final float left = dir > 0f ? edgeX : edgeX - size;
        workRect.set(left, centerY - size / 2f, left + size, centerY + size / 2f);
    }

    /**
     * Draws the count of a button.
     *
     * @param edgeX Edge the text starts at.
     * @param dir   1 if the text is on the right of the edge, or -1 if it is on the left.
     * @return The width of the text.
     */
    private float drawCount(Canvas canvas, String text, float edgeX, float centerY, float dir, @ColorInt int color) {
        setTextStyle(COUNT_TEXT_DP, Typeface.DEFAULT_BOLD);
        textPaint.setColor(color);
        textPaint.setTextAlign(dir > 0f ? Paint.Align.LEFT : Paint.Align.RIGHT);
        canvas.drawText(text, edgeX, getTextBaseline(centerY), textPaint);
        return textPaint.measureText(text);
    }

    private void drawDetailsScene(Canvas canvas) {
        final float pad = PADDING_DP * density;

        if (!hideSubredditIcon) {
            fillPaint.setColor(SNOO_COLOR);
            AvatarShapePatch.drawPreviewAvatar(canvas, headerIconRect, fillPaint);
        }
        drawNameAndAge(canvas, homeTextStartX, homeHeaderBaseline, SUBREDDIT_TEXT);
        drawVerticalDots(canvas, dotsRect.centerX(), dotsRect.centerY(), mutedColor);

        drawRoundedBar(canvas, titleBar1, foregroundColor);
        drawRoundedBar(canvas, titleBar2, foregroundColor);

        if (showFlair) {
            drawRoundedBar(canvas, flairRect, FLAIR_BG_COLOR);
            setTextStyle(10f, Typeface.DEFAULT_BOLD);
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

        drawRoundedBar(canvas, authorTitleBar, foregroundColor);
    }

    private void drawAuthorHeaderText(Canvas canvas) {
        final float dir = layoutRtl ? -1f : 1f;
        float cursor = authorTextStartX;
        if (!hideUsername) {
            cursor = drawHeaderText(canvas, AUTHOR_TEXT, cursor, authorHeaderBaseline, true);
        }

        // The app hides the post age together with the username, but still shows the badge.
        if (!hideModBadge) {
            drawTintedIcon(canvas, modFillIcon, modBadgeRect, MOD_BADGE_COLOR);
            cursor = layoutRtl ? modBadgeRect.left : modBadgeRect.right;
        }

        if (hideUsername) {
            if (!hideModBadge) {
                cursor += dir * 4f * density;
            }
        } else {
            cursor = drawHeaderText(canvas, SEPARATOR, cursor, authorHeaderBaseline, false);
            cursor = drawHeaderText(canvas, AGE_TEXT, cursor, authorHeaderBaseline, false);
            if (showViewCount) {
                cursor = drawHeaderText(canvas, SEPARATOR, cursor, authorHeaderBaseline, false);
            }
        }
        if (showViewCount) {
            drawHeaderText(canvas, viewsLabel, cursor, authorHeaderBaseline, false);
        }
    }

    private void drawNameAndAge(Canvas canvas, float startX, float baseline, String name) {
        float cursor = drawHeaderText(canvas, name, startX, baseline, true);
        cursor = drawHeaderText(canvas, SEPARATOR, cursor, baseline, false);
        drawHeaderText(canvas, AGE_TEXT, cursor, baseline, false);
    }

    /**
     * @param isName If the text is the name of the header, otherwise it is a detail after the name.
     * @return Where the next text starts.
     */
    private float drawHeaderText(Canvas canvas, String text, float startX, float baseline, boolean isName) {
        setTextStyle(13f, isName ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        textPaint.setColor(isName ? foregroundColor : mutedColor);
        textPaint.setTextAlign(getStartAlign());
        canvas.drawText(text, startX, baseline, textPaint);
        final float width = textPaint.measureText(text);
        return layoutRtl ? startX - width : startX + width;
    }

    private void drawVerticalDots(Canvas canvas, float cx, float cy, @ColorInt int color) {
        fillPaint.setColor(color);
        final float r = 1.6f * density;
        final float step = 4.6f * density;
        canvas.drawCircle(cx, cy - step, r, fillPaint);
        canvas.drawCircle(cx, cy, r, fillPaint);
        canvas.drawCircle(cx, cy + step, r, fillPaint);
    }
}
