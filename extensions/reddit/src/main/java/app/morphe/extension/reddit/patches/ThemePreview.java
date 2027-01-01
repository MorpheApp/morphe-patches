/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6649
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextDirectionHeuristics;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import app.morphe.extension.reddit.patches.PostButtonStylePatch.Position;
import app.morphe.extension.reddit.patches.ThemePatch.PreviewColors;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.utils.ComposeUtils;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.ViewDirection;

/**
 * Drawing of the Reddit home feed in the theme colors, where each part can be tapped to choose its color.
 */
public final class ThemePreview extends View {

    public enum Part {
        BACKGROUND,
        CANVAS,
        BOXES,
        ACCENT,
        LOGO,
        INDENT
    }

    public interface OnPartClickListener {
        void onPartClick(Part part, boolean dark);
    }

    private static final float VIRTUAL_WIDTH_DP = 360;
    private static final float VIRTUAL_HEIGHT_DP = 600;
    private static final float VIEW_CORNER_DP = 16;
    private static final float MAX_HEIGHT_SCREEN_RATIO = 0.6f;

    private static final float BOTTOM_BAR_HEIGHT_DP = 64;
    private static final float PADDING_DP = 16;
    private static final float TAB_TEXT_SIZE_DP = 14;
    private static final float TAB_MIN_TEXT_SIZE_DP = 9;
    private static final float TAB_ROW_TOP_DP = 56;
    private static final float TAB_ROW_BOTTOM_DP = 96;
    private static final float TAB_GAP_DP = 24;
    private static final float TAB_FILLED_PAD_X_DP = 9;
    private static final float TAB_FILLED_HEIGHT_DP = 32;

    /**
     * Color of the logo if the app has no logo drawable.
     */
    private static final int FALLBACK_LOGO_COLOR = 0xFFFF4500;
    private static final int HIGHLIGHT_COLOR = 0xFFF08C00;
    private static final float HIGHLIGHT_STROKE_DP = 2;
    private static final float HIGHLIGHT_OUTSET_DP = 3;
    private static final float HIGHLIGHT_BACKGROUND_INSET_DP = 4;
    private static final float HIGHLIGHT_DASH_ON_DP = 6;
    private static final float HIGHLIGHT_DASH_OFF_DP = 4;

    private static final double DARK_LUMINANCE = 0.5;
    private static final float MUTED_BLEND = 0.38f;
    private static final float DIVIDER_BLEND = 0.12f;

    private static final String SUBREDDIT_TEXT = "r/android";
    private static final String LINK_TEXT = "developer.android.com";
    private static final String UPVOTE_COUNT_TEXT = "1.2k";
    private static final String COMMENT_COUNT_TEXT = "42";
    private static final String LOGO_NAME = "icon_snoo_logo";

    private record Style(
            PreviewColors colors,
            @ColorInt int muted,
            @ColorInt int divider,
            @ColorInt int outline,
            @ColorInt int accentButtonText,
            @ColorInt int upvoteText,
            int[] indent,
            int logoResId,
            boolean filledTabs,
            boolean joinedButtons,
            boolean tonalButtons,
            @ColorInt int tonalColor,
            float innerCornerPx
    ) {
    }

    private final float density = ComposeUtils.getDensity();

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint highlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint titlePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint.FontMetrics fontMetrics = new Paint.FontMetrics();

    private final Path sceneClipPath = new Path();
    private final Path sheetPath = new Path();
    private final Path highlightPath = new Path();
    private final Path iconPath = new Path();
    private final Path pillPath = new Path();
    private final float[] topCornerRadii = new float[8];
    private final float[] highlightCornerRadii = new float[8];
    private final float[] pillCornerRadii = new float[8];

    private final RectF sceneBorderRect = new RectF();
    private final RectF menuIconRect = new RectF();
    private final RectF[] menuLineRects = {new RectF(), new RectF(), new RectF()};
    private final RectF logoRect = new RectF();
    private final RectF searchFieldRect = new RectF();
    private final RectF searchIconRect = new RectF();
    private final RectF searchTextRect = new RectF();
    private final RectF avatarRingRect = new RectF();
    private final RectF avatarFillRect = new RectF();

    private final RectF tabHomeRect = new RectF();
    private final RectF tabPopularRect = new RectF();
    private final RectF tabLatestRect = new RectF();
    private final RectF tabHomeShapeRect = new RectF();
    private final RectF tabPopularShapeRect = new RectF();
    private final RectF tabLatestShapeRect = new RectF();
    private final RectF selectedTabRect = new RectF();
    private final RectF selectedTabUnderlineRect = new RectF();
    private float tabTextSize;
    private final RectF sheetRect = new RectF();

    private final RectF communityIconRect = new RectF();
    private final RectF communityTextRect = new RectF();
    private final RectF joinButtonRect = new RectF();
    private final RectF imageAreaRect = new RectF();
    private final RectF linkTextRect = new RectF();

    private final RectF upvotePillRect = new RectF();
    private final RectF upvoteIconRect = new RectF();
    private final RectF upvoteTextRect = new RectF();
    private final RectF commentsPillRect = new RectF();
    private final RectF commentsIconRect = new RectF();
    private final RectF commentsTextRect = new RectF();
    private final RectF sharePillRect = new RectF();
    private final RectF shareIconRect = new RectF();
    private final RectF shareTextRect = new RectF();

    private final RectF dividerCommentsRect = new RectF();
    private final RectF commentsRect = new RectF();
    private final RectF[] indentRects = {new RectF(), new RectF(), new RectF()};
    private final RectF[] commentBar1Rects = {new RectF(), new RectF(), new RectF()};
    private final RectF[] commentBar2Rects = {new RectF(), new RectF(), new RectF()};

    private final RectF bottomBarRect = new RectF();
    private final RectF dividerBottomRect = new RectF();
    private final RectF selectedBottomTabRect = new RectF();
    private final RectF[] bottomIconRects = {
            new RectF(), new RectF(), new RectF(), new RectF(), new RectF()
    };

    private final RectF highlightRect = new RectF();
    private final RectF hitRect = new RectF();

    private final String searchLabel;
    private final String homeLabel;
    private final String popularLabel;
    private final String latestLabel;
    private final String joinLabel;
    private final String postTitle;
    private final String shareLabel;

    @Nullable
    private final Drawable searchIcon;
    @Nullable
    private final Drawable upvoteIcon;
    @Nullable
    private final Drawable commentIcon;
    @Nullable
    private final Drawable shareIcon;
    private final Drawable[] bottomIcons;

    private int cachedLogoResId = -1;
    @Nullable
    private Drawable logoDrawable;

    @Nullable
    private StaticLayout titleLayout;
    private float titleTop;
    private boolean layoutRtl;

    private boolean darkMode = Utils.isDarkModeEnabled();
    private boolean showStock;
    @Nullable
    private Style style;
    @Nullable
    private Part selectedPart;
    @Nullable
    private OnPartClickListener onPartClickListener;

    private float sceneWidth;
    private float sceneHeight;
    private float scale = 1f;
    private float offsetX;
    private float offsetY;
    private float touchX;
    private float touchY;

    public ThemePreview(Context context) {
        super(context);
        setContentDescription(str("morphe_theme_preview"));
        setClickable(true);

        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        strokePaint.setStrokeJoin(Paint.Join.ROUND);

        highlightPaint.setStyle(Paint.Style.STROKE);
        highlightPaint.setColor(HIGHLIGHT_COLOR);
        highlightPaint.setStrokeWidth(HIGHLIGHT_STROKE_DP * density);
        highlightPaint.setPathEffect(new DashPathEffect(
                new float[]{HIGHLIGHT_DASH_ON_DP * density, HIGHLIGHT_DASH_OFF_DP * density}, 0));

        titlePaint.setTypeface(Typeface.DEFAULT_BOLD);
        titlePaint.setTextSize(16 * density);

        searchLabel = redditString("action_search", "morphe_navigation_bar_tab_search");
        homeLabel = redditString("home_feed_label", "morphe_navigation_bar_tab_home");
        popularLabel = redditString("popular_feed_label", "morphe_navigation_bar_shortcut_popular");
        latestLabel = redditString("latest_feed_label", "morphe_theme_preview_latest");
        joinLabel = redditString("action_join", "morphe_theme_preview_join");
        postTitle = str("morphe_theme_preview_post_title");
        shareLabel = redditString("action_share", "morphe_theme_preview_share");

        searchIcon = loadIcon(context, "icon_search");
        Drawable up = loadIcon(context, "icon_upvote_fill");
        upvoteIcon = up != null ? up : loadIcon(context, "icon_upvote");
        Drawable comment = loadIcon(context, "icon_comment");
        commentIcon = comment != null ? comment : loadIcon(context, "icon_chat");
        shareIcon = loadIcon(context, "icon_share");

        Drawable home = loadIcon(context, "icon_home_fill");
        bottomIcons = new Drawable[]{
                home != null ? home : loadIcon(context, "icon_home"),
                loadIcon(context, "icon_communities"),
                loadIcon(context, "icon_add"),
                loadIcon(context, "icon_chat"),
                loadIcon(context, "icon_notifications")
        };

        refresh();
    }

    public void setDarkMode(boolean dark) {
        if (this.darkMode == dark && style != null) {
            return;
        }
        this.darkMode = dark;
        refresh();
    }

    public void setShowStock(boolean showStock) {
        if (this.showStock == showStock && style != null) {
            return;
        }
        this.showStock = showStock;
        refresh();
    }

    public void setSelectedPart(@Nullable Part part) {
        if (this.selectedPart == part) {
            return;
        }
        this.selectedPart = part;
        invalidate();
    }

    @ColorInt
    public int getPartColor(Part part) {
        Style snapshot = style;
        if (snapshot == null) {
            return Color.TRANSPARENT;
        }
        PreviewColors colors = snapshot.colors;
        return switch (part) {
            case CANVAS -> colors.canvas();
            case BACKGROUND -> colors.background();
            case BOXES -> colors.boxes();
            case ACCENT -> colors.accentButton();
            default -> colors.foreground();
        };
    }

    public void setOnPartClickListener(@Nullable OnPartClickListener listener) {
        this.onPartClickListener = listener;
    }

    public void refresh() {
        try {
            Style nextStyle = readStyle();
            if (nextStyle.logoResId != cachedLogoResId) {
                cachedLogoResId = nextStyle.logoResId;
                logoDrawable = nextStyle.logoResId != 0
                        ? getContext().getDrawable(nextStyle.logoResId)
                        : null;
            }
            style = nextStyle;
            tintIcons(nextStyle);
            updateLayout();
            invalidate();
        } catch (Exception ex) {
            Logger.printException(() -> "refresh failure", ex);
        }
    }

    private Style readStyle() {
        PreviewColors colors = ThemePatch.getPreviewColors(darkMode, showStock);
        final int background = colors.background();
        final int foreground = colors.foreground();
        final int muted = ThemePatch.blendOpaque(foreground, background, MUTED_BLEND);
        final int divider = ThemePatch.blendOpaque(background, foreground, DIVIDER_BLEND);

        int[] indent = new int[indentRects.length];
        int[] palette = !showStock && ColorizeCommentIndentLinesPatch.isPatchIncluded()
                && Settings.COLORIZE_COMMENT_INDENT_LINES.get()
                ? Settings.COLORIZE_COMMENT_INDENT_LINES_PALETTE.get().colors
                : null;
        for (int i = 0; i < indent.length; i++) {
            indent[i] = palette != null ? palette[i % palette.length] : divider;
        }

        String logoName = !showStock && ThemePatch.isLogoColored()
                ? ThemePatch.getAccentLogoName(LOGO_NAME)
                : LOGO_NAME;
        final int logoResId = ResourceUtils.getIdentifier(ResourceType.DRAWABLE, logoName);

        final boolean joinedButtons = PostButtonStylePatch.isPreviewJoined();
        final boolean tonalButtons = PostButtonStylePatch.isPreviewTonal();
        final int tonalColor = tonalButtons
                ? ThemePatch.getTonalPreviewColor(colors, showStock, darkMode)
                : Color.TRANSPARENT;
        final float innerCornerPx = CornerStylePatch.getPreviewCornerSize(PostButtonStylePatch.INNER_DP) * density;

        return new Style(colors, muted, divider, colors.outline(),
                getContentColor(colors.accentButton()), getContentColor(colors.upvote()),
                indent, logoResId, TabStylePatch.isPreviewFilled(),
                joinedButtons, tonalButtons, tonalColor, innerCornerPx);
    }

    /**
     * @return White or black, whichever is easier to read on the background.
     */
    @ColorInt
    static int getContentColor(@ColorInt int background) {
        return ColorUtils.calculateLuminance(background) < DARK_LUMINANCE ? Color.WHITE : Color.BLACK;
    }

    /**
     * Tints the icons once per style, as setTint creates a tint list.
     */
    private void tintIcons(Style s) {
        if (searchIcon != null) searchIcon.setTint(s.muted);
        if (upvoteIcon != null) upvoteIcon.setTint(s.upvoteText);
        if (commentIcon != null) commentIcon.setTint(s.colors.foreground());
        if (shareIcon != null) shareIcon.setTint(s.colors.foreground());
        for (int i = 0; i < bottomIcons.length; i++) {
            Drawable icon = bottomIcons[i];
            if (icon != null) {
                icon.setTint(i == 0 ? s.colors.accentContent() : s.muted);
            }
        }
    }

    static String redditString(String redditKey, String fallbackKey) {
        return ResourceUtils.getStringIdentifier(redditKey) != 0
                ? ResourceUtils.getString(redditKey)
                : str(fallbackKey);
    }

    @Nullable
    static Drawable loadIcon(Context context, String drawableName) {
        final int id = ResourceUtils.getIdentifier(ResourceType.DRAWABLE, drawableName);
        if (id == 0) {
            return null;
        }
        Drawable drawable = context.getDrawable(id);
        return drawable == null ? null : drawable.mutate();
    }

    // region Layout.

    private float getMaxPreviewHeightPx() {
        return getResources().getDisplayMetrics().heightPixels * MAX_HEIGHT_SCREEN_RATIO;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        final float virtualWidth = VIRTUAL_WIDTH_DP * density;
        final float virtualHeight = VIRTUAL_HEIGHT_DP * density;
        final int width = getDefaultSize(Math.round(virtualWidth), widthMeasureSpec);

        float maxHeight = getMaxPreviewHeightPx();
        final int heightMode = MeasureSpec.getMode(heightMeasureSpec);
        if (heightMode == MeasureSpec.AT_MOST || heightMode == MeasureSpec.EXACTLY) {
            maxHeight = Math.min(maxHeight, MeasureSpec.getSize(heightMeasureSpec));
        }

        final float fitScale = Math.min(width / virtualWidth, maxHeight / virtualHeight);
        final int desiredHeight = Math.max(0, Math.round(virtualHeight * fitScale));
        setMeasuredDimension(width, resolveSize(desiredHeight, heightMeasureSpec));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        updateLayout();
    }

    private void updateLayout() {
        sceneWidth = VIRTUAL_WIDTH_DP * density;
        sceneHeight = VIRTUAL_HEIGHT_DP * density;

        final int width = getWidth();
        final int height = getHeight();
        if (width > 0 && height > 0) {
            scale = Math.min(width / sceneWidth, height / sceneHeight);
            offsetX = (width - sceneWidth * scale) / 2f;
            offsetY = (height - sceneHeight * scale) / 2f;
        } else {
            scale = 1f;
            offsetX = 0f;
            offsetY = 0f;
        }

        sceneClipPath.rewind();
        final float corner = VIEW_CORNER_DP * density;
        sceneClipPath.addRoundRect(0, 0, sceneWidth, sceneHeight, corner, corner, Path.Direction.CW);
        final float halfBorder = 0.5f * density;
        sceneBorderRect.set(halfBorder, halfBorder, sceneWidth - halfBorder, sceneHeight - halfBorder);

        layoutTopBar();
        layoutTopTabs();
        layoutPost();
        layoutComments();
        layoutBottomBar();

        sheetPath.rewind();
        topCornerRadii[0] = corner;
        topCornerRadii[1] = corner;
        topCornerRadii[2] = corner;
        topCornerRadii[3] = corner;
        sheetPath.addRoundRect(sheetRect, topCornerRadii, Path.Direction.CW);

        layoutRtl = ViewDirection.isRightToLeft(this);
        if (layoutRtl) {
            mirrorAllRects();
        }
        setIconBounds();

        final int titleWidth = Math.round((VIRTUAL_WIDTH_DP - 2 * PADDING_DP) * density);
        // The scene is mirrored, so the title starts at the right even if it is not translated.
        titleLayout = StaticLayout.Builder.obtain(postTitle, 0, postTitle.length(), titlePaint, titleWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setTextDirection(layoutRtl ? TextDirectionHeuristics.RTL : TextDirectionHeuristics.LTR)
                .setMaxLines(2)
                .setEllipsize(TextUtils.TruncateAt.END)
                .build();
    }

    private void layoutTopBar() {
        final float pad = PADDING_DP * density;
        menuIconRect.set(pad, 16 * density, pad + 24 * density, 40 * density);
        menuLineRects[0].set(19 * density, 21 * density, 37 * density, 23 * density);
        menuLineRects[1].set(19 * density, 27 * density, 37 * density, 29 * density);
        menuLineRects[2].set(19 * density, 33 * density, 37 * density, 35 * density);

        logoRect.set(48 * density, 12 * density, 80 * density, 44 * density);

        final float avatarSize = 32 * density;
        final float avatarRight = sceneWidth - pad;
        avatarRingRect.set(avatarRight - avatarSize, 12 * density, avatarRight, 44 * density);
        final float ring = AvatarShapePatch.getPreviewRingInset(avatarSize, 2 * density);
        avatarFillRect.set(avatarRingRect.left + ring, avatarRingRect.top + ring,
                avatarRingRect.right - ring, avatarRingRect.bottom - ring);

        final float gap = 8 * density;
        searchFieldRect.set(logoRect.right + gap, 8 * density, avatarRingRect.left - gap, 48 * density);
        searchIconRect.set(searchFieldRect.left + 12 * density, 19 * density,
                searchFieldRect.left + 30 * density, 37 * density);
        searchTextRect.set(searchIconRect.right + 8 * density, searchFieldRect.top,
                searchFieldRect.right - 12 * density, searchFieldRect.bottom);
    }

    private void layoutTopTabs() {
        final float pad = PADDING_DP * density;
        final float top = TAB_ROW_TOP_DP * density;
        final float bottom = TAB_ROW_BOTTOM_DP * density;
        final float gap = TAB_GAP_DP * density;
        final boolean filled = style != null && style.filledTabs;

        float textSize = TAB_TEXT_SIZE_DP * density;
        textPaint.setTextSize(textSize);
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        float homeWidth = textPaint.measureText(homeLabel);
        textPaint.setTypeface(Typeface.DEFAULT);
        float popularWidth = textPaint.measureText(popularLabel);
        float latestWidth = textPaint.measureText(latestLabel);

        if (filled) {
            final float shapePadX = TAB_FILLED_PAD_X_DP * density;
            final float totalLabelsWidth = homeWidth + popularWidth + latestWidth;
            final float maxLabelsWidth = Math.max(0f,
                    sceneWidth - 2f * pad - 2f * shapePadX - 2f * gap);
            if (totalLabelsWidth > maxLabelsWidth && totalLabelsWidth > 0f) {
                textSize = Math.max(TAB_MIN_TEXT_SIZE_DP * density,
                        textSize * maxLabelsWidth / totalLabelsWidth);
                textPaint.setTextSize(textSize);
                textPaint.setTypeface(Typeface.DEFAULT_BOLD);
                homeWidth = textPaint.measureText(homeLabel);
                textPaint.setTypeface(Typeface.DEFAULT);
                popularWidth = textPaint.measureText(popularLabel);
                latestWidth = textPaint.measureText(latestLabel);
            }
            tabTextSize = textSize;

            final float shapeHeight = TAB_FILLED_HEIGHT_DP * density;
            final float shapeTop = top + (bottom - top - shapeHeight) / 2f;
            float x = pad + shapePadX;
            tabHomeRect.set(x, top, x + homeWidth, bottom);
            tabHomeShapeRect.set(x - shapePadX, shapeTop, x + homeWidth + shapePadX, shapeTop + shapeHeight);
            selectedTabRect.set(tabHomeShapeRect);
            selectedTabUnderlineRect.setEmpty();

            x += homeWidth + gap;
            tabPopularRect.set(x, top, x + popularWidth, bottom);
            tabPopularShapeRect.set(x - shapePadX, shapeTop, x + popularWidth + shapePadX, shapeTop + shapeHeight);

            x += popularWidth + gap;
            tabLatestRect.set(x, top, x + latestWidth, bottom);
            tabLatestShapeRect.set(x - shapePadX, shapeTop, x + latestWidth + shapePadX, shapeTop + shapeHeight);
        } else {
            tabTextSize = textSize;
            float x = pad;
            tabHomeRect.set(x, top, x + homeWidth, bottom);
            selectedTabUnderlineRect.set(x, bottom - 3 * density, x + homeWidth, bottom);
            selectedTabRect.set(x, top + 9 * density, x + homeWidth, bottom);

            x += homeWidth + gap;
            tabPopularRect.set(x, top, x + popularWidth, bottom);

            x += popularWidth + gap;
            tabLatestRect.set(x, top, x + latestWidth, bottom);

            tabHomeShapeRect.setEmpty();
            tabPopularShapeRect.setEmpty();
            tabLatestShapeRect.setEmpty();
        }

        sheetRect.set(0, bottom, sceneWidth, sceneHeight);
    }

    private void layoutPost() {
        final float pad = PADDING_DP * density;
        final float rightEdge = sceneWidth - pad;

        communityIconRect.set(pad, 113 * density, pad + 20 * density, 133 * density);
        communityTextRect.set(communityIconRect.right + 8 * density, 109 * density,
                rightEdge - 80 * density, 137 * density);

        textPaint.setTextSize(12 * density);
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        final float joinWidth = Math.max(52 * density, textPaint.measureText(joinLabel) + 24 * density);
        joinButtonRect.set(rightEdge - joinWidth, 110 * density, rightEdge, 136 * density);

        titleTop = 146 * density;
        imageAreaRect.set(pad, 198 * density, rightEdge, 348 * density);

        textPaint.setTypeface(Typeface.DEFAULT);
        final float linkWidth = textPaint.measureText(LINK_TEXT);
        linkTextRect.set(pad, 356 * density, Math.min(rightEdge, pad + linkWidth), 374 * density);

        final float rowTop = 384 * density;
        final float rowBottom = 416 * density;
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        final boolean joined = style != null && style.joinedButtons;
        final float innerGap = (joined ? PostButtonStylePatch.GAP_DP : 8) * density;
        final float groupGap = 8 * density;

        float x = pad;
        x = layoutActionPill(x, rowTop, rowBottom, UPVOTE_COUNT_TEXT,
                upvotePillRect, upvoteIconRect, upvoteTextRect) + innerGap;
        x = layoutActionPill(x, rowTop, rowBottom, COMMENT_COUNT_TEXT,
                commentsPillRect, commentsIconRect, commentsTextRect) + groupGap;
        layoutActionPill(x, rowTop, rowBottom, shareLabel,
                sharePillRect, shareIconRect, shareTextRect);
    }

    private float layoutActionPill(float left, float top, float bottom, String text,
                                   RectF pillRect, RectF iconRect, RectF textRect) {
        final float padH = 10 * density;
        final float iconSize = 16 * density;
        final float iconTextGap = 4 * density;
        final float textWidth = textPaint.measureText(text);
        final float width = padH + iconSize + iconTextGap + textWidth + padH;
        final float iconTop = (top + bottom - iconSize) / 2f;

        pillRect.set(left, top, left + width, bottom);
        iconRect.set(left + padH, iconTop, left + padH + iconSize, iconTop + iconSize);
        textRect.set(iconRect.right + iconTextGap, top, left + width - padH, bottom);
        return left + width;
    }

    private void layoutComments() {
        final float dividerTop = 428 * density;
        dividerCommentsRect.set(0, dividerTop, sceneWidth, dividerTop + density);

        final float pad = PADDING_DP * density;
        final float bottomDividerTop = sceneHeight - BOTTOM_BAR_HEIGHT_DP * density;
        commentsRect.set(pad, dividerCommentsRect.bottom + 4 * density,
                sceneWidth - pad, bottomDividerTop - 4 * density);

        final float startY = 440 * density;
        final float rowStep = 32 * density;
        final float baseX = PADDING_DP * density;
        final float indentStep = 12 * density;
        final float lineWidth = 2 * density;

        for (int i = 0; i < indentRects.length; i++) {
            final float rowTop = startY + i * rowStep;
            final float lineX = baseX + i * indentStep;
            indentRects[i].set(lineX, rowTop + 2 * density, lineX + lineWidth, rowTop + 22 * density);

            final float barLeft = lineX + 10 * density;
            commentBar1Rects[i].set(barLeft, rowTop + 3 * density, barLeft + 64 * density, rowTop + 9 * density);
            commentBar2Rects[i].set(barLeft, rowTop + 13 * density,
                    barLeft + (156 - i * 18) * density, rowTop + 20 * density);
        }
    }

    private void layoutBottomBar() {
        final float top = sceneHeight - BOTTOM_BAR_HEIGHT_DP * density;
        bottomBarRect.set(0, top, sceneWidth, sceneHeight);
        dividerBottomRect.set(0, top, sceneWidth, top + density);

        final float slotWidth = sceneWidth / bottomIconRects.length;
        final float iconSize = 24 * density;
        final float highlightSize = 36 * density;
        final float cy = (top + density + sceneHeight) / 2f;

        for (int i = 0; i < bottomIconRects.length; i++) {
            final float cx = (i + 0.5f) * slotWidth;
            bottomIconRects[i].set(cx - iconSize / 2f, cy - iconSize / 2f,
                    cx + iconSize / 2f, cy + iconSize / 2f);
            if (i == 0) {
                selectedBottomTabRect.set(cx - highlightSize / 2f, cy - highlightSize / 2f,
                        cx + highlightSize / 2f, cy + highlightSize / 2f);
            }
        }
    }

    private void mirrorAllRects() {
        mirror(menuIconRect);
        for (RectF rect : menuLineRects) {
            mirror(rect);
        }
        mirror(logoRect);
        mirror(searchFieldRect);
        mirror(searchIconRect);
        mirror(searchTextRect);
        mirror(avatarRingRect);
        mirror(avatarFillRect);

        mirror(tabHomeRect);
        mirror(tabPopularRect);
        mirror(tabLatestRect);
        mirror(tabHomeShapeRect);
        mirror(tabPopularShapeRect);
        mirror(tabLatestShapeRect);
        mirror(selectedTabRect);
        mirror(selectedTabUnderlineRect);

        mirror(communityIconRect);
        mirror(communityTextRect);
        mirror(joinButtonRect);
        mirror(imageAreaRect);
        mirror(linkTextRect);

        mirror(upvotePillRect);
        mirror(upvoteIconRect);
        mirror(upvoteTextRect);
        mirror(commentsPillRect);
        mirror(commentsIconRect);
        mirror(commentsTextRect);
        mirror(sharePillRect);
        mirror(shareIconRect);
        mirror(shareTextRect);

        mirror(commentsRect);
        for (int i = 0; i < indentRects.length; i++) {
            mirror(indentRects[i]);
            mirror(commentBar1Rects[i]);
            mirror(commentBar2Rects[i]);
        }

        mirror(selectedBottomTabRect);
        for (RectF rect : bottomIconRects) {
            mirror(rect);
        }
    }

    private void setIconBounds() {
        setBounds(logoDrawable, logoRect);
        setBounds(searchIcon, searchIconRect);
        setBounds(upvoteIcon, upvoteIconRect);
        setBounds(commentIcon, commentsIconRect);
        setBounds(shareIcon, shareIconRect);
        for (int i = 0; i < bottomIcons.length; i++) {
            setBounds(bottomIcons[i], bottomIconRects[i]);
        }
    }

    private static void setBounds(@Nullable Drawable drawable, RectF rect) {
        if (drawable != null) {
            drawable.setBounds(Math.round(rect.left), Math.round(rect.top),
                    Math.round(rect.right), Math.round(rect.bottom));
        }
    }

    private void mirror(RectF rect) {
        rect.set(sceneWidth - rect.right, rect.top, sceneWidth - rect.left, rect.bottom);
    }

    // endregion

    // region Drawing.

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        Style snapshot = style;
        if (snapshot == null || sceneWidth <= 0 || sceneHeight <= 0) {
            return;
        }

        final int saveCount = canvas.save();
        try {
            canvas.translate(offsetX, offsetY);
            canvas.scale(scale, scale);
            canvas.clipPath(sceneClipPath);

            fillPaint.setColor(snapshot.colors.canvas());
            canvas.drawRect(0, 0, sceneWidth, sceneHeight, fillPaint);

            fillPaint.setColor(snapshot.colors.background());
            canvas.drawPath(sheetPath, fillPaint);

            drawTopBar(canvas, snapshot);
            drawTopTabs(canvas, snapshot);
            drawPost(canvas, snapshot);
            drawComments(canvas, snapshot);
            drawBottomBar(canvas, snapshot);

            strokePaint.setStrokeWidth(density);
            strokePaint.setColor(snapshot.divider);
            final float corner = (VIEW_CORNER_DP - 0.5f) * density;
            canvas.drawRoundRect(sceneBorderRect, corner, corner, strokePaint);

            if (selectedPart != null) {
                drawHighlight(canvas, selectedPart);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onDraw failure", ex);
        } finally {
            canvas.restoreToCount(saveCount);
        }
    }

    private void drawTopBar(Canvas canvas, Style s) {
        fillPaint.setColor(s.colors.accentContent());
        final float lineRadius = density;
        for (RectF line : menuLineRects) {
            canvas.drawRoundRect(line, lineRadius, lineRadius, fillPaint);
        }

        if (logoDrawable != null) {
            logoDrawable.draw(canvas);
        } else {
            fillPaint.setColor(FALLBACK_LOGO_COLOR);
            canvas.drawOval(logoRect, fillPaint);
        }

        strokePaint.setColor(s.outline);
        strokePaint.setStrokeWidth(density);
        final float searchRadius = searchFieldRect.height() / 2f;
        canvas.drawRoundRect(searchFieldRect, searchRadius, searchRadius, strokePaint);

        if (searchIcon != null) {
            searchIcon.draw(canvas);
        } else {
            drawFallbackSearchIcon(canvas, searchIconRect, s.muted);
        }
        textPaint.setTextSize(14 * density);
        textPaint.setTypeface(Typeface.DEFAULT);
        textPaint.setColor(s.muted);
        drawAlignedText(canvas, searchLabel, searchTextRect, textPaint);

        fillPaint.setColor(s.colors.accentContent());
        canvas.drawOval(avatarRingRect, fillPaint);
        fillPaint.setColor(s.colors.boxes());
        AvatarShapePatch.drawPreviewAvatar(canvas, avatarFillRect, fillPaint);
    }

    private void drawTopTabs(Canvas canvas, Style s) {
        if (s.filledTabs) {
            final float pillRadius = Math.min(tabHomeShapeRect.width(), tabHomeShapeRect.height()) / 2f;
            fillPaint.setColor(s.colors.accentContent());
            canvas.drawRoundRect(tabHomeShapeRect, pillRadius, pillRadius, fillPaint);

            final float boxRadius = TabStylePatch.BOX_CORNER_DP * density;
            fillPaint.setColor(TabStylePatch.getBoxColor(darkMode));
            canvas.drawRoundRect(tabPopularShapeRect, boxRadius, boxRadius, fillPaint);
            canvas.drawRoundRect(tabLatestShapeRect, boxRadius, boxRadius, fillPaint);

            textPaint.setTextSize(tabTextSize);
            textPaint.setTypeface(Typeface.DEFAULT_BOLD);
            textPaint.setColor(TabStylePatch.getContrastingLabelColor(s.colors.accentContent()));
            drawCenteredText(canvas, homeLabel, tabHomeRect, textPaint);

            textPaint.setTypeface(Typeface.DEFAULT);
            textPaint.setColor(s.muted);
            drawCenteredText(canvas, popularLabel, tabPopularRect, textPaint);
            drawCenteredText(canvas, latestLabel, tabLatestRect, textPaint);
            return;
        }

        textPaint.setTextSize(tabTextSize);
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        textPaint.setColor(s.colors.accentContent());
        drawCenteredText(canvas, homeLabel, tabHomeRect, textPaint);

        fillPaint.setColor(s.colors.accentContent());
        canvas.drawRoundRect(selectedTabUnderlineRect, 1.5f * density, 1.5f * density, fillPaint);

        textPaint.setTypeface(Typeface.DEFAULT);
        textPaint.setColor(s.muted);
        drawCenteredText(canvas, popularLabel, tabPopularRect, textPaint);
        drawCenteredText(canvas, latestLabel, tabLatestRect, textPaint);
    }

    private void drawPost(Canvas canvas, Style s) {
        fillPaint.setColor(s.colors.boxes());
        AvatarShapePatch.drawPreviewAvatar(canvas, communityIconRect, fillPaint);

        textPaint.setTextSize(13 * density);
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        textPaint.setColor(s.colors.foreground());
        drawAlignedText(canvas, SUBREDDIT_TEXT, communityTextRect, textPaint);

        fillPaint.setColor(s.colors.accentButton());
        final float joinRadius = joinButtonRect.height() / 2f;
        canvas.drawRoundRect(joinButtonRect, joinRadius, joinRadius, fillPaint);
        textPaint.setTextSize(12 * density);
        textPaint.setColor(s.accentButtonText);
        drawCenteredText(canvas, joinLabel, joinButtonRect, textPaint);

        if (titleLayout != null) {
            titlePaint.setColor(s.colors.foreground());
            canvas.save();
            canvas.translate(PADDING_DP * density, titleTop);
            titleLayout.draw(canvas);
            canvas.restore();
        }

        fillPaint.setColor(s.colors.boxes());
        canvas.drawRoundRect(imageAreaRect, 12 * density, 12 * density, fillPaint);

        textPaint.setTextSize(12 * density);
        textPaint.setTypeface(Typeface.DEFAULT);
        textPaint.setColor(s.colors.accentButton());
        drawAlignedText(canvas, LINK_TEXT, linkTextRect, textPaint);

        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        final Position votePos = s.joinedButtons ? Position.START : Position.FULL;
        final Position commentPos = s.joinedButtons ? Position.END : Position.FULL;
        drawActionPill(canvas, upvotePillRect, upvoteIconRect, upvoteTextRect,
                s.colors.upvote(), s.upvoteText, false, votePos, s.innerCornerPx,
                upvoteIcon, UPVOTE_COUNT_TEXT, 0);
        drawActionPill(canvas, commentsPillRect, commentsIconRect, commentsTextRect,
                s.tonalButtons ? s.tonalColor : s.outline, s.colors.foreground(), !s.tonalButtons,
                commentPos, s.innerCornerPx, commentIcon, COMMENT_COUNT_TEXT, 1);
        drawActionPill(canvas, sharePillRect, shareIconRect, shareTextRect,
                s.tonalButtons ? s.tonalColor : s.outline, s.colors.foreground(), !s.tonalButtons,
                Position.FULL, s.innerCornerPx, shareIcon, shareLabel, 2);
    }

    private void drawActionPill(Canvas canvas, RectF pillRect, RectF iconRect, RectF textRect,
                                @ColorInt int pillColor, @ColorInt int contentColor,
                                boolean outlined, Position position, float innerCornerPx,
                                @Nullable Drawable icon, String text, int fallbackType) {
        if (position == Position.FULL) {
            final float radius = pillRect.height() / 2f;
            if (outlined) {
                strokePaint.setColor(pillColor);
                strokePaint.setStrokeWidth(density);
                canvas.drawRoundRect(pillRect, radius, radius, strokePaint);
            } else {
                fillPaint.setColor(pillColor);
                canvas.drawRoundRect(pillRect, radius, radius, fillPaint);
            }
        } else {
            Path path = PostButtonStylePatch.buildButtonPath(pillPath, pillCornerRadii,
                    pillRect.left, pillRect.top, pillRect.right, pillRect.bottom,
                    position, innerCornerPx, layoutRtl);
            if (outlined) {
                strokePaint.setColor(pillColor);
                strokePaint.setStrokeWidth(density);
                canvas.drawPath(path, strokePaint);
            } else {
                fillPaint.setColor(pillColor);
                canvas.drawPath(path, fillPaint);
            }
        }

        if (icon != null) {
            icon.draw(canvas);
        } else {
            drawFallbackActionIcon(canvas, iconRect, contentColor, fallbackType);
        }

        textPaint.setColor(contentColor);
        drawCenteredText(canvas, text, textRect, textPaint);
    }

    private void drawComments(Canvas canvas, Style s) {
        fillPaint.setColor(s.divider);
        canvas.drawRect(dividerCommentsRect, fillPaint);

        final float lineRadius = density;
        final float barRadius = 3 * density;

        for (int i = 0; i < indentRects.length; i++) {
            fillPaint.setColor(s.indent[i]);
            canvas.drawRoundRect(indentRects[i], lineRadius, lineRadius, fillPaint);

            fillPaint.setColor(s.divider);
            canvas.drawRoundRect(commentBar1Rects[i], barRadius, barRadius, fillPaint);
            canvas.drawRoundRect(commentBar2Rects[i], barRadius, barRadius, fillPaint);
        }
    }

    private void drawBottomBar(Canvas canvas, Style s) {
        fillPaint.setColor(s.colors.background());
        canvas.drawRect(bottomBarRect, fillPaint);

        fillPaint.setColor(s.divider);
        canvas.drawRect(dividerBottomRect, fillPaint);

        for (int i = 0; i < bottomIconRects.length; i++) {
            Drawable icon = bottomIcons[i];
            if (icon != null) {
                icon.draw(canvas);
            } else {
                drawFallbackBoxIcon(canvas, bottomIconRects[i], i == 0 ? s.colors.accentContent() : s.muted);
            }
        }
    }

    private void drawFallbackSearchIcon(Canvas canvas, RectF rect, @ColorInt int color) {
        strokePaint.setColor(color);
        strokePaint.setStrokeWidth(1.8f * density);
        final float r = rect.width() * 0.3f;
        final float cx = rect.left + rect.width() * 0.42f;
        final float cy = rect.top + rect.height() * 0.42f;
        canvas.drawCircle(cx, cy, r, strokePaint);
        canvas.drawLine(cx + r * 0.7f, cy + r * 0.7f, rect.right - 2 * density, rect.bottom - 2 * density, strokePaint);
    }

    private void drawFallbackActionIcon(Canvas canvas, RectF rect, @ColorInt int color, int type) {
        strokePaint.setColor(color);
        strokePaint.setStrokeWidth(1.6f * density);
        final float cx = rect.centerX();
        final float cy = rect.centerY();
        iconPath.rewind();
        if (type == 0) {
            iconPath.moveTo(cx, rect.top + 2 * density);
            iconPath.lineTo(rect.right - 2 * density, cy + density);
            iconPath.lineTo(cx + 2 * density, cy + density);
            iconPath.lineTo(cx + 2 * density, rect.bottom - 2 * density);
            iconPath.lineTo(cx - 2 * density, rect.bottom - 2 * density);
            iconPath.lineTo(cx - 2 * density, cy + density);
            iconPath.lineTo(rect.left + 2 * density, cy + density);
            iconPath.close();
            fillPaint.setColor(color);
            canvas.drawPath(iconPath, fillPaint);
        } else if (type == 1) {
            final float inset = 2 * density;
            canvas.drawRoundRect(rect.left + inset, rect.top + inset,
                    rect.right - inset, rect.bottom - 3 * density, 3 * density, 3 * density, strokePaint);
        } else {
            iconPath.moveTo(rect.left + 3 * density, rect.bottom - 3 * density);
            iconPath.lineTo(cx, rect.top + 3 * density);
            iconPath.lineTo(rect.right - 3 * density, rect.bottom - 3 * density);
            canvas.drawPath(iconPath, strokePaint);
        }
    }

    private void drawFallbackBoxIcon(Canvas canvas, RectF rect, @ColorInt int color) {
        final float inset = 3 * density;
        final float radius = 4 * density;
        strokePaint.setColor(color);
        strokePaint.setStrokeWidth(2 * density);
        canvas.drawRoundRect(rect.left + inset, rect.top + inset,
                rect.right - inset, rect.bottom - inset, radius, radius, strokePaint);
    }

    private void drawAlignedText(Canvas canvas, String text, RectF rect, TextPaint paint) {
        paint.setTextAlign(layoutRtl ? Paint.Align.RIGHT : Paint.Align.LEFT);
        paint.getFontMetrics(fontMetrics);
        final float x = layoutRtl ? rect.right : rect.left;
        final float y = rect.centerY() - (fontMetrics.ascent + fontMetrics.descent) / 2f;
        canvas.drawText(text, x, y, paint);
    }

    private void drawCenteredText(Canvas canvas, String text, RectF rect, TextPaint paint) {
        paint.setTextAlign(Paint.Align.CENTER);
        paint.getFontMetrics(fontMetrics);
        final float y = rect.centerY() - (fontMetrics.ascent + fontMetrics.descent) / 2f;
        canvas.drawText(text, rect.centerX(), y, paint);
    }

    private void drawHighlight(Canvas canvas, Part part) {
        switch (part) {
            case BACKGROUND -> {
                highlightRect.set(sheetRect);
                final float inset = HIGHLIGHT_BACKGROUND_INSET_DP * density;
                highlightRect.inset(inset, inset);
                final float radius = (VIEW_CORNER_DP - HIGHLIGHT_BACKGROUND_INSET_DP) * density;
                canvas.drawRoundRect(highlightRect, radius, radius, highlightPaint);
            }
            case CANVAS -> {
                highlightRect.set(0, 0, sceneWidth, sheetRect.top);
                final float inset = HIGHLIGHT_BACKGROUND_INSET_DP * density;
                highlightRect.inset(inset, inset);
                final float radius = (VIEW_CORNER_DP - HIGHLIGHT_BACKGROUND_INSET_DP) * density;
                highlightCornerRadii[0] = radius;
                highlightCornerRadii[1] = radius;
                highlightCornerRadii[2] = radius;
                highlightCornerRadii[3] = radius;
                highlightPath.rewind();
                highlightPath.addRoundRect(highlightRect, highlightCornerRadii, Path.Direction.CW);
                canvas.drawPath(highlightPath, highlightPaint);
            }
            case BOXES -> {
                drawPartOutline(canvas, avatarFillRect);
                drawPartOutline(canvas, communityIconRect);
                drawPartOutline(canvas, imageAreaRect);
            }
            case ACCENT -> {
                drawPartOutline(canvas, menuIconRect);
                drawPartOutline(canvas, avatarRingRect);
                drawPartOutline(canvas, selectedTabRect);
                drawPartOutline(canvas, joinButtonRect);
                drawPartOutline(canvas, linkTextRect);
                drawPartOutline(canvas, upvotePillRect);
                drawPartOutline(canvas, selectedBottomTabRect);
            }
            case LOGO -> drawPartOutline(canvas, logoRect);
            case INDENT -> drawPartOutline(canvas, commentsRect);
        }
    }

    private void drawPartOutline(Canvas canvas, RectF rect) {
        highlightRect.set(rect);
        final float outset = HIGHLIGHT_OUTSET_DP * density;
        highlightRect.inset(-outset, -outset);
        final float radius = 6 * density;
        canvas.drawRoundRect(highlightRect, radius, radius, highlightPaint);
    }

    // endregion

    // region Interaction.

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        touchX = event.getX();
        touchY = event.getY();
        return super.onTouchEvent(event);
    }

    @Override
    public boolean performClick() {
        try {
            final float x = (touchX - offsetX) / scale;
            final float y = (touchY - offsetY) / scale;
            if (scale > 0 && x >= 0 && x <= sceneWidth && y >= 0 && y <= sceneHeight) {
                Part tapped = hitTest(x, y);
                selectedPart = tapped;
                invalidate();
                if (onPartClickListener != null) {
                    onPartClickListener.onPartClick(tapped, darkMode);
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "performClick failure", ex);
        }
        return super.performClick();
    }

    private Part hitTest(float x, float y) {
        final boolean accentTappable = ThemePatch.isAccentSupported();
        final boolean logoTappable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S;
        final boolean indentTappable = ColorizeCommentIndentLinesPatch.isPatchIncluded();

        // Check in reverse drawing order (smallest / topmost first).
        if (accentTappable && selectedBottomTabRect.contains(x, y)) {
            return Part.ACCENT;
        }
        if (indentTappable && commentsRect.contains(x, y)) {
            return Part.INDENT;
        }
        if (accentTappable && upvotePillRect.contains(x, y)) {
            return Part.ACCENT;
        }
        if (accentTappable && hitWithSlop(linkTextRect, x, y, 4 * density)) {
            return Part.ACCENT;
        }
        if (imageAreaRect.contains(x, y)) {
            return Part.BOXES;
        }
        if (accentTappable && joinButtonRect.contains(x, y)) {
            return Part.ACCENT;
        }
        if (communityIconRect.contains(x, y)) {
            return Part.BOXES;
        }
        if (accentTappable && hitWithSlop(selectedTabRect, x, y, 4 * density)) {
            return Part.ACCENT;
        }
        if (avatarFillRect.contains(x, y)) {
            return Part.BOXES;
        }
        if (accentTappable && avatarRingRect.contains(x, y)) {
            return Part.ACCENT;
        }
        if (logoTappable && logoRect.contains(x, y)) {
            return Part.LOGO;
        }
        if (accentTappable && menuIconRect.contains(x, y)) {
            return Part.ACCENT;
        }
        return y < sheetRect.top ? Part.CANVAS : Part.BACKGROUND;
    }

    private boolean hitWithSlop(RectF rect, float x, float y, float slop) {
        hitRect.set(rect);
        hitRect.inset(-slop, -slop);
        return hitRect.contains(x, y);
    }

    // endregion
}
