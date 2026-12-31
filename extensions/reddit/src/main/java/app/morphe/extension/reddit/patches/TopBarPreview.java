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
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import app.morphe.extension.reddit.patches.GlassNavigationBarPatch.GlassLook;
import app.morphe.extension.reddit.patches.ThemePatch.PreviewColors;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.utils.ComposeUtils;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.IntegerSetting;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.shared.ui.ViewDirection;

/**
 * Live preview of the top bar, status bar and community header for the settings.
 * Reads the current saved settings so restart-only options show their result immediately.
 */
public final class TopBarPreview extends View {

    public enum Scene {
        HOME,
        SCROLLING,
        COMMUNITY
    }

    private static final float VIRTUAL_WIDTH_DP = 360f;
    private static final float MAX_DRAWN_WIDTH_DP = 420f;
    private static final float HOME_HEIGHT_DP = 150f;
    private static final float SCROLLING_HEIGHT_DP = 110f;
    private static final float COMMUNITY_HEIGHT_DP = 170f;
    private static final float VIEW_CORNER_DP = 16f;
    private static final float PADDING_DP = 16f;

    private static final float STATUS_BAR_H_DP = 24f;
    private static final float GLASS_ROW_H_DP = 56f;
    private static final float GLASS_BUTTON_DP = 48f;
    private static final float NORMAL_TOP_BAR_H_DP = 48f;
    private static final float NORMAL_TABS_H_DP = 40f;
    private static final float BANNER_EXPANDED_H_DP = 64f;
    private static final float BANNER_COLLAPSED_H_DP = 48f;
    private static final float MIN_TAB_TEXT_SIZE_DP = 7f;
    private static final float TAB_LABEL_PADDING_DP = 4f;
    private static final float UNDERLINE_HEIGHT_DP = 2.5f;

    private static final float MUTED_BLEND = 0.38f;
    private static final float DIVIDER_BLEND = 0.12f;

    private static final int BG_LIGHT = Color.WHITE;
    private static final int BG_DARK = 0xFF14181E;
    private static final int CANVAS_LIGHT = 0xFFEEF1F3;
    private static final int CANVAS_DARK = 0xFF181C1F;
    private static final int BOXES_LIGHT = 0xFFE5EBEE;
    private static final int BOXES_DARK = 0xFF2A3236;
    private static final int FG_LIGHT = 0xFF181C1F;
    private static final int FG_DARK = 0xFFEEF1F3;
    private static final int MUTED_LIGHT = 0xFF5C6C74;
    private static final int MUTED_DARK = 0xFF8BA2AD;
    private static final int OUTLINE_LIGHT = 0x33000000;
    private static final int OUTLINE_DARK = 0x33FFFFFF;
    private static final int DIVIDER_LIGHT = 0x1F000000;
    private static final int DIVIDER_DARK = 0x1FFFFFFF;
    private static final int SNOO_COLOR = 0xFFFF4500;
    private static final int FALLBACK_ACCENT_BUTTON = 0xFF1870F4;
    private static final int BORDER_LIGHT = 0x1F000000;
    private static final int BORDER_DARK = 0x29FFFFFF;

    private static final int HOME_FEED_START_COLOR = 0xFF2563EB;
    private static final int HOME_FEED_END_COLOR = 0xFFEC4899;
    private static final int SCROLL_TOP_COLOR = 0xFF0F2942;
    private static final int SCROLL_MID_COLOR = 0xFF2E6F9E;
    private static final int SCROLL_BOTTOM_COLOR = 0xFFF5D7A8;
    private static final int SCROLL_LIGHT_BLOB = 0xCCFFF8E7;
    private static final int SCROLL_DARK_BLOB = 0xCC111827;
    private static final int BANNER_TOP_COLOR = 0xFF1D4ED8;
    private static final int BANNER_BOTTOM_COLOR = 0xFF0F172A;

    private static final String SUBREDDIT_TEXT = "r/android";
    private static final String TIME_TEXT = "12:30";
    private static final int TAB_COUNT = 3;
    private static final int ICON_SEARCH = 0;
    private static final int ICON_ADD = 1;

    private final Scene scene;
    private final float density = ComposeUtils.getDensity();
    private final float virtualWidth;
    private final float virtualHeight;

    private final String searchLabel;
    private final String joinLabel;
    private final String[] tabLabels;

    @Nullable
    private final Drawable logoDrawable;
    @Nullable
    private final Drawable searchIcon;
    @Nullable
    private final Drawable addIcon;

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint imagePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fadePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bannerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint.FontMetrics fontMetrics = new Paint.FontMetrics();

    private final Path viewClipPath = new Path();
    private final Path iconPath = new Path();
    private final RectF sceneRect = new RectF();
    private final RectF borderRect = new RectF();
    private final RectF statusTimeRect = new RectF();
    private final RectF signalRect = new RectF();
    private final RectF batteryRect = new RectF();
    private final RectF workRect = new RectF();

    private final RectF menuRect = new RectF();
    private final RectF avatarRect = new RectF();
    private final RectF avatarInnerRect = new RectF();
    private final RectF logoRect = new RectF();
    private final RectF searchFieldRect = new RectF();
    private final RectF searchIconRect = new RectF();
    private final RectF searchTextRect = new RectF();
    private final RectF capsuleRect = new RectF();
    private final RectF pillRect = new RectF();
    private final RectF underlineRect = new RectF();
    private final RectF[] tabRects = {new RectF(), new RectF(), new RectF()};

    private final RectF backRect = new RectF();
    private final RectF commSearchRect = new RectF();
    private final RectF commCreateRect = new RectF();
    private final RectF commAvatarRect = new RectF();
    private final RectF commAvatarRingRect = new RectF();
    private final RectF joinRect = new RectF();
    private final RectF postCard1 = new RectF();
    private final RectF postCard2 = new RectF();

    @Nullable
    private IntegerSetting pendingSetting;
    private int pendingValue;

    private boolean darkMode;
    private boolean immersive;
    private boolean searchButtonActive;
    private boolean topTabsInBar;
    private boolean glassTopTabs;
    private int topTabsHeightPercent = 100;
    private int topTabsWidthPercent = 100;
    private boolean glassDark;
    @Nullable
    private GlassLook glassLook;
    private boolean seeThrough;
    private boolean seeThroughFade;
    private boolean collapsedHeader;
    private boolean showCreateButton;

    @ColorInt
    private int backgroundColor = BG_LIGHT;
    @ColorInt
    private int canvasColor = CANVAS_LIGHT;
    @ColorInt
    private int boxesColor = BOXES_LIGHT;
    @ColorInt
    private int foregroundColor = FG_LIGHT;
    @ColorInt
    private int accentContentColor = FG_LIGHT;
    @ColorInt
    private int accentButtonColor = FALLBACK_ACCENT_BUTTON;
    @ColorInt
    private int mutedColor = MUTED_LIGHT;
    @ColorInt
    private int outlineColor = OUTLINE_LIGHT;
    @ColorInt
    private int dividerColor = DIVIDER_LIGHT;
    @ColorInt
    private int accentButtonTextColor = Color.WHITE;

    private float scale = 1f;
    private float offsetX;
    private boolean layoutRtl;

    private float cachedFadeHeight = -1f;
    @ColorInt
    private int cachedFadeColor;
    private float cachedBannerTop = -1f;
    private float cachedBannerBottom = -1f;

    public TopBarPreview(Context context, Scene scene) {
        super(context);
        this.scene = scene;
        this.virtualWidth = VIRTUAL_WIDTH_DP * density;
        this.virtualHeight = getSceneHeightDp(scene) * density;

        setContentDescription(str(switch (scene) {
            case HOME -> "morphe_top_bar_preview_home";
            case SCROLLING -> "morphe_top_bar_preview_scrolling";
            case COMMUNITY -> "morphe_top_bar_preview_community";
        }));
        setClickable(false);

        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        strokePaint.setStrokeJoin(Paint.Join.ROUND);

        searchLabel = ThemePreview.redditString("action_search", "morphe_navigation_bar_tab_search");
        joinLabel = ThemePreview.redditString("action_join", "morphe_theme_preview_join");
        tabLabels = new String[]{
                ThemePreview.redditString("home_feed_label", "morphe_navigation_bar_tab_home"),
                ThemePreview.redditString("popular_feed_label", "morphe_navigation_bar_shortcut_popular"),
                ThemePreview.redditString("latest_feed_label", "morphe_theme_preview_latest")
        };

        logoDrawable = ThemePreview.loadIcon(context, "icon_snoo_logo");
        searchIcon = ThemePreview.loadIcon(context, "icon_search");
        addIcon = ThemePreview.loadIcon(context, "icon_add");

        refresh();
    }

    private static float getSceneHeightDp(Scene scene) {
        return switch (scene) {
            case HOME -> HOME_HEIGHT_DP;
            case SCROLLING -> SCROLLING_HEIGHT_DP;
            case COMMUNITY -> COMMUNITY_HEIGHT_DP;
        };
    }

    /**
     * Shows the value of a slider that is not saved yet.
     */
    public void setPendingValue(IntegerSetting setting, int value) {
        pendingSetting = setting;
        pendingValue = value;
        refresh();
    }

    private int getValue(IntegerSetting setting) {
        return SeekBarPreference.clampToRange(setting, setting == pendingSetting ? pendingValue : setting.get());
    }

    /**
     * Reads the current saved settings again.
     */
    public void refresh() {
        try {
            darkMode = Utils.isDarkModeEnabled();
            if (ThemePatch.isPatchIncluded()) {
                PreviewColors colors = ThemePatch.getPreviewColors(darkMode, false);
                backgroundColor = colors.background();
                canvasColor = colors.canvas();
                boxesColor = colors.boxes();
                foregroundColor = colors.foreground();
                accentContentColor = colors.accentContent();
                accentButtonColor = colors.accentButton();
                outlineColor = colors.outline();
                mutedColor = ThemePatch.blendOpaque(foregroundColor, backgroundColor, MUTED_BLEND);
                dividerColor = ThemePatch.blendOpaque(backgroundColor, foregroundColor, DIVIDER_BLEND);
            } else {
                backgroundColor = darkMode ? BG_DARK : BG_LIGHT;
                canvasColor = darkMode ? CANVAS_DARK : CANVAS_LIGHT;
                boxesColor = darkMode ? BOXES_DARK : BOXES_LIGHT;
                foregroundColor = darkMode ? FG_DARK : FG_LIGHT;
                accentContentColor = foregroundColor;
                accentButtonColor = FALLBACK_ACCENT_BUTTON;
                outlineColor = darkMode ? OUTLINE_DARK : OUTLINE_LIGHT;
                mutedColor = darkMode ? MUTED_DARK : MUTED_LIGHT;
                dividerColor = darkMode ? DIVIDER_DARK : DIVIDER_LIGHT;
            }
            accentButtonTextColor = ThemePreview.getContentColor(accentButtonColor);

            immersive = ImmersiveModePatch.isPatchIncluded() && Settings.IMMERSIVE_MODE.get();
            searchButtonActive = GlassNavigationBarPatch.isSearchButtonConfigured();
            topTabsInBar = searchButtonActive && Settings.GLASS_NAVIGATION_BAR_TOP_TABS.get();
            glassTopTabs = topTabsInBar && Settings.GLASS_NAVIGATION_BAR_TOP_TABS_GLASS.get();
            topTabsHeightPercent = glassTopTabs ? getValue(Settings.GLASS_NAVIGATION_BAR_TOP_TABS_HEIGHT) : 100;
            topTabsWidthPercent = getValue(Settings.GLASS_NAVIGATION_BAR_TOP_TABS_WIDTH);
            glassDark = GlassNavigationBarPatch.isGlassDark(Settings.GLASS_NAVIGATION_BAR_COLOR.get(), darkMode);
            glassLook = GlassNavigationBarPreview.readGlassLook(false, pendingSetting, pendingValue);

            seeThrough = !immersive
                    && SeeThroughStatusBarPatch.isPatchIncluded()
                    && Settings.SEE_THROUGH_STATUS_BAR.get();
            seeThroughFade = seeThrough && Settings.SEE_THROUGH_STATUS_BAR_FADE.get();

            collapsedHeader = CollapsedHeadersPatch.isPatchIncluded()
                    && Settings.COLLAPSED_PAGE_HEADERS.get();
            showCreateButton = SubredditCreateButtonPatch.isPatchIncluded()
                    && HideNavigationButtonsPatch.isTabRemoved(HideNavigationButtonsPatch.TAB_POST)
                    && Settings.SUBREDDIT_CREATE_BUTTON.get();

            updateLayout();
            invalidate();
        } catch (Exception ex) {
            Logger.printException(() -> "refresh failure", ex);
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        final int width = MeasureSpec.getSize(widthMeasureSpec);
        final float maxW = Math.min(width, MAX_DRAWN_WIDTH_DP * density);
        final float fitScale = maxW > 0f ? maxW / virtualWidth : 1f;
        final int height = Math.round(virtualHeight * fitScale);
        setMeasuredDimension(width, resolveSize(height, heightMeasureSpec));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        updateLayout();
    }

    private void updateLayout() {
        final int w = getWidth();
        final int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }

        final float drawnW = Math.min(w, MAX_DRAWN_WIDTH_DP * density);
        scale = Math.min(drawnW / virtualWidth, h / virtualHeight);
        offsetX = (w - virtualWidth * scale) / 2f;

        sceneRect.set(0f, 0f, virtualWidth, virtualHeight);
        final float corner = VIEW_CORNER_DP * density;
        viewClipPath.rewind();
        viewClipPath.addRoundRect(sceneRect, corner, corner, Path.Direction.CW);
        final float halfStroke = 0.5f * density;
        borderRect.set(halfStroke, halfStroke, virtualWidth - halfStroke, virtualHeight - halfStroke);

        layoutRtl = ViewDirection.isRightToLeft(this);
        layoutStatusBar();
        switch (scene) {
            case HOME -> layoutHomeScene();
            case SCROLLING -> layoutScrollingScene();
            case COMMUNITY -> layoutCommunityScene();
        }
    }

    private float getStatusBarHeight() {
        return immersive ? 0f : STATUS_BAR_H_DP * density;
    }

    private void layoutStatusBar() {
        if (immersive) {
            return;
        }
        final float statusH = STATUS_BAR_H_DP * density;
        final float pad = PADDING_DP * density;
        statusTimeRect.set(pad, 0f, pad + 48f * density, statusH);

        final float batteryW = 16f * density;
        final float batteryH = 9f * density;
        final float batteryTop = (statusH - batteryH) / 2f;
        batteryRect.set(virtualWidth - pad - batteryW, batteryTop, virtualWidth - pad, batteryTop + batteryH);

        final float signalW = 12f * density;
        final float signalH = 9f * density;
        final float signalTop = (statusH - signalH) / 2f;
        signalRect.set(batteryRect.left - 6f * density - signalW, signalTop,
                batteryRect.left - 6f * density, signalTop + signalH);

        if (layoutRtl) {
            mirror(statusTimeRect);
            mirror(signalRect);
            mirror(batteryRect);
        }
    }

    private float getGlassRowHeight() {
        final float base = GLASS_ROW_H_DP * density;
        if (!topTabsInBar) {
            return base;
        }
        return Math.max(base, GLASS_BUTTON_DP * density * topTabsHeightPercent / 100f);
    }

    private void layoutHomeScene() {
        final float statusH = getStatusBarHeight();
        final float pad = PADDING_DP * density;

        if (searchButtonActive) {
            final float rowH = getGlassRowHeight();
            final float buttonSize = GLASS_BUTTON_DP * density;
            final float buttonTop = statusH + (rowH - buttonSize) / 2f;
            menuRect.set(pad, buttonTop, pad + buttonSize, buttonTop + buttonSize);
            avatarRect.set(virtualWidth - pad - buttonSize, buttonTop, virtualWidth - pad, buttonTop + buttonSize);
            final float avatarInset = GlassNavigationBarPatch.TOP_BAR_BUTTON_GLASS_EXTRA_DP * density;
            avatarInnerRect.set(avatarRect);
            avatarInnerRect.inset(avatarInset, avatarInset);

            if (topTabsInBar) {
                final float freeLeft = menuRect.right + GlassNavigationBarTopTabs.TOP_BAR_GLASS_GAP_DP * density;
                final float freeRight = avatarRect.left - GlassNavigationBarTopTabs.TOP_BAR_GLASS_GAP_DP * density;
                final float freeWidth = Math.max(0f, freeRight - freeLeft);
                final float capsuleWidth = freeWidth * Math.min(topTabsWidthPercent, 100) / 100f;
                final float capsuleLeft = freeLeft + (freeWidth - capsuleWidth) / 2f;
                final float capsuleHeight = buttonSize * topTabsHeightPercent / 100f;
                final float capsuleTop = statusH + (rowH - capsuleHeight) / 2f;
                capsuleRect.set(capsuleLeft, capsuleTop, capsuleLeft + capsuleWidth, capsuleTop + capsuleHeight);

                final float marginX = GlassNavigationBarTopTabs.CAPSULE_MARGIN_DP * density;
                final float innerLeft = capsuleRect.left + (capsuleRect.width() > 2f * marginX ? marginX : 0f);
                final float innerRight = capsuleRect.right - (capsuleRect.width() > 2f * marginX ? marginX : 0f);
                final float tabW = Math.max(0f, innerRight - innerLeft) / TAB_COUNT;
                for (int i = 0; i < TAB_COUNT; i++) {
                    final float left = innerLeft + i * tabW;
                    tabRects[i].set(left, capsuleTop, left + tabW, capsuleTop + capsuleHeight);
                }

                final float insetX = GlassNavigationBarTopTabs.SELECTED_PILL_INSET_X_DP * density;
                final float insetY = GlassNavigationBarTopTabs.SELECTED_PILL_INSET_Y_DP * density;
                pillRect.set(tabRects[0]);
                pillRect.inset(
                        Math.min(insetX, Math.max(0f, pillRect.width() / 2f - 1f)),
                        Math.min(insetY, Math.max(0f, pillRect.height() / 2f - 1f)));

                final float ulH = UNDERLINE_HEIGHT_DP * density;
                final float ulTop = tabRects[0].bottom - ulH;
                underlineRect.set(tabRects[0].left + 6f * density, ulTop,
                        Math.max(tabRects[0].left + 6f * density, tabRects[0].right - 6f * density), tabRects[0].bottom);
            } else {
                layoutPlainTabRow(statusH + rowH);
            }

            if (layoutRtl) {
                mirror(menuRect);
                mirror(avatarRect);
                mirror(avatarInnerRect);
                mirror(capsuleRect);
                mirror(pillRect);
                mirror(underlineRect);
                for (RectF rect : tabRects) {
                    mirror(rect);
                }
            }
        } else {
            final float topBarH = NORMAL_TOP_BAR_H_DP * density;
            menuRect.set(pad, statusH + 12f * density, pad + 24f * density, statusH + 36f * density);
            logoRect.set(48f * density, statusH + 8f * density, 80f * density, statusH + 40f * density);

            final float avatarSize = 32f * density;
            avatarRect.set(virtualWidth - pad - avatarSize, statusH + 8f * density,
                    virtualWidth - pad, statusH + 40f * density);
            final float ring = 2f * density;
            avatarInnerRect.set(avatarRect.left + ring, avatarRect.top + ring,
                    avatarRect.right - ring, avatarRect.bottom - ring);

            final float gap = 8f * density;
            searchFieldRect.set(logoRect.right + gap, statusH + 6f * density,
                    avatarRect.left - gap, statusH + topBarH - 6f * density);
            searchIconRect.set(searchFieldRect.left + 12f * density, statusH + 15f * density,
                    searchFieldRect.left + 30f * density, statusH + 33f * density);
            searchTextRect.set(searchIconRect.right + 8f * density, searchFieldRect.top,
                    searchFieldRect.right - 12f * density, searchFieldRect.bottom);

            layoutPlainTabRow(statusH + topBarH);

            if (layoutRtl) {
                mirror(menuRect);
                mirror(logoRect);
                mirror(avatarRect);
                mirror(avatarInnerRect);
                mirror(searchFieldRect);
                mirror(searchIconRect);
                mirror(searchTextRect);
                mirror(underlineRect);
                for (RectF rect : tabRects) {
                    mirror(rect);
                }
            }
        }

        imagePaint.setShader(new LinearGradient(
                0f, 0f, virtualWidth, virtualHeight,
                HOME_FEED_START_COLOR, HOME_FEED_END_COLOR, Shader.TileMode.CLAMP));
    }

    private void layoutPlainTabRow(float top) {
        final float bottom = top + NORMAL_TABS_H_DP * density;
        final float gap = 24f * density;
        textPaint.setTextSize(14f * density);
        float x = PADDING_DP * density;
        for (int i = 0; i < TAB_COUNT; i++) {
            textPaint.setTypeface(i == 0 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            final float w = textPaint.measureText(tabLabels[i]);
            tabRects[i].set(x, top, x + w, bottom);
            if (i == 0) {
                underlineRect.set(x, bottom - UNDERLINE_HEIGHT_DP * density, x + w, bottom);
            }
            x += w + gap;
        }
    }

    private void layoutScrollingScene() {
        imagePaint.setShader(new LinearGradient(
                0f, 0f, 0f, virtualHeight,
                new int[]{SCROLL_TOP_COLOR, SCROLL_MID_COLOR, SCROLL_BOTTOM_COLOR},
                new float[]{0f, 0.45f, 1f},
                Shader.TileMode.CLAMP));
    }

    private void layoutCommunityScene() {
        final float statusH = getStatusBarHeight();
        final float bannerH = (collapsedHeader ? BANNER_COLLAPSED_H_DP : BANNER_EXPANDED_H_DP) * density;
        final float bannerBottom = statusH + bannerH;

        if (cachedBannerTop != statusH || cachedBannerBottom != bannerBottom) {
            cachedBannerTop = statusH;
            cachedBannerBottom = bannerBottom;
            bannerPaint.setShader(new LinearGradient(
                    0f, statusH, virtualWidth, bannerBottom,
                    BANNER_TOP_COLOR, BANNER_BOTTOM_COLOR, Shader.TileMode.CLAMP));
        }

        final float pad = PADDING_DP * density;
        final float iconSize = 24f * density;
        final float iconTop = statusH + 12f * density;
        backRect.set(pad, iconTop, pad + iconSize, iconTop + iconSize);
        final float actionSize = 20f * density;
        final float actionTop = iconTop + (iconSize - actionSize) / 2f;
        commSearchRect.set(virtualWidth - pad - actionSize, actionTop, virtualWidth - pad, actionTop + actionSize);
        commCreateRect.set(commSearchRect.left - 12f * density - actionSize, actionTop,
                commSearchRect.left - 12f * density, actionTop + actionSize);

        if (collapsedHeader) {
            final float avSize = 26f * density;
            final float cy = statusH + bannerH / 2f;
            final float avLeft = backRect.right + 8f * density;
            commAvatarRect.set(avLeft, cy - avSize / 2f, avLeft + avSize, cy + avSize / 2f);
            commAvatarRingRect.setEmpty();
            joinRect.setEmpty();
        } else {
            final float avSize = 44f * density;
            final float avTop = bannerBottom - 18f * density;
            commAvatarRect.set(pad, avTop, pad + avSize, avTop + avSize);
            commAvatarRingRect.set(commAvatarRect);
            commAvatarRingRect.inset(-2.5f * density, -2.5f * density);

            textPaint.setTextSize(12f * density);
            textPaint.setTypeface(Typeface.DEFAULT_BOLD);
            final float joinW = Math.max(54f * density, textPaint.measureText(joinLabel) + 22f * density);
            final float joinH = 26f * density;
            final float joinTop = bannerBottom + 8f * density;
            joinRect.set(virtualWidth - pad - joinW, joinTop, virtualWidth - pad, joinTop + joinH);
        }

        final float postsTop = collapsedHeader
                ? bannerBottom + 10f * density
                : bannerBottom + 44f * density;
        final float postH = 54f * density;
        postCard1.set(pad, postsTop, virtualWidth - pad, postsTop + postH);
        postCard2.set(pad, postCard1.bottom + 8f * density, virtualWidth - pad, postCard1.bottom + 8f * density + postH);

        if (layoutRtl) {
            mirror(backRect);
            mirror(commSearchRect);
            mirror(commCreateRect);
            mirror(commAvatarRect);
            mirror(commAvatarRingRect);
            mirror(joinRect);
        }
    }

    private void mirror(RectF rect) {
        if (!rect.isEmpty()) {
            rect.set(virtualWidth - rect.right, rect.top, virtualWidth - rect.left, rect.bottom);
        }
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        if (getWidth() <= 0 || getHeight() <= 0) {
            return;
        }

        final int saveCount = canvas.save();
        try {
            canvas.translate(offsetX, 0f);
            canvas.scale(scale, scale);
            canvas.clipPath(viewClipPath);

            switch (scene) {
                case HOME -> drawHomeScene(canvas);
                case SCROLLING -> drawScrollingScene(canvas);
                case COMMUNITY -> drawCommunityScene(canvas);
            }

            strokePaint.setStrokeWidth(density);
            strokePaint.setColor(darkMode ? BORDER_DARK : BORDER_LIGHT);
            final float corner = (VIEW_CORNER_DP - 0.5f) * density;
            canvas.drawRoundRect(borderRect, corner, corner, strokePaint);
        } catch (Exception ex) {
            Logger.printException(() -> "onDraw failure", ex);
        } finally {
            canvas.restoreToCount(saveCount);
        }
    }

    private void drawHomeScene(Canvas canvas) {
        fillPaint.setColor(canvasColor);
        canvas.drawRect(sceneRect, fillPaint);

        final float statusH = getStatusBarHeight();
        final float headerHeight = searchButtonActive
                ? getGlassRowHeight() + (topTabsInBar ? 0f : NORMAL_TABS_H_DP * density)
                : (NORMAL_TOP_BAR_H_DP + NORMAL_TABS_H_DP) * density;

        // Colourful feed picture below the top bar so glass shapes have rich content behind them.
        final float feedTop = statusH + headerHeight + 4f * density;
        final float pad = PADDING_DP * density;
        workRect.set(pad, feedTop, virtualWidth - pad, virtualHeight + VIEW_CORNER_DP * density);
        final float cardCorner = 14f * density;
        canvas.drawRoundRect(workRect, cardCorner, cardCorner, imagePaint);

        fillPaint.setColor(0x38FFFFFF);
        canvas.drawCircle(virtualWidth * 0.25f, feedTop + 34f * density, 24f * density, fillPaint);
        canvas.drawCircle(virtualWidth * 0.78f, feedTop + 44f * density, 28f * density, fillPaint);

        if (searchButtonActive) {
            drawGlassHomeTopBar(canvas, statusH);
        } else {
            drawNormalHomeTopBar(canvas, statusH);
        }

        if (!immersive) {
            fillPaint.setColor(backgroundColor);
            canvas.drawRect(0f, 0f, virtualWidth, statusH, fillPaint);
            drawStatusBarContent(canvas, foregroundColor);
        }
    }

    private void drawGlassHomeTopBar(Canvas canvas, float statusH) {
        if (glassLook == null) {
            return;
        }
        final float rowH = getGlassRowHeight();
        final float barBottom = statusH + rowH + (topTabsInBar ? 0f : NORMAL_TABS_H_DP * density);
        fillPaint.setColor(backgroundColor);
        canvas.drawRect(0f, statusH, virtualWidth, barBottom, fillPaint);

        drawGlassShape(canvas, menuRect, menuRect.height() / 2f);
        drawGlassShape(canvas, avatarRect, avatarRect.height() / 2f);

        final int glassIconColor = glassDark ? Color.WHITE : Color.BLACK;
        final int glassAccentColor = glassDark == darkMode ? accentContentColor : glassIconColor;
        drawMenuLines(canvas, menuRect.centerX(), menuRect.centerY(), glassAccentColor);

        fillPaint.setColor(accentContentColor);
        canvas.drawOval(avatarInnerRect, fillPaint);
        workRect.set(avatarInnerRect);
        workRect.inset(3f * density, 3f * density);
        fillPaint.setColor(boxesColor);
        canvas.drawOval(workRect, fillPaint);

        if (topTabsInBar) {
            if (glassTopTabs) {
                drawGlassShape(canvas, capsuleRect, capsuleRect.height() / 2f);
                if (!pillRect.isEmpty()) {
                    fillPaint.setColor(toArgb(GlassNavigationBarPatch.getPillColor(glassDark)));
                    final float pillR = Math.min(pillRect.width(), pillRect.height()) / 2f;
                    canvas.drawRoundRect(pillRect, pillR, pillR, fillPaint);
                }
            } else {
                fillPaint.setColor(accentContentColor);
                canvas.drawRoundRect(underlineRect, 1.5f * density, 1.5f * density, fillPaint);
            }

            final float fittedSize = computeFittedTabTextSize();
            textPaint.setTextSize(fittedSize);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.getFontMetrics(fontMetrics);
            final float baseline = capsuleRect.centerY() - (fontMetrics.ascent + fontMetrics.descent) / 2f;
            final int selectedColor = glassTopTabs ? glassAccentColor : accentContentColor;
            final int unselectedColor = glassTopTabs ? Utils.withAlpha(glassIconColor, 0xB8) : mutedColor;

            for (int i = 0; i < TAB_COUNT; i++) {
                textPaint.setTypeface(i == 0 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                textPaint.setColor(i == 0 ? selectedColor : unselectedColor);
                final float maxW = Math.max(0f, tabRects[i].width() - TAB_LABEL_PADDING_DP * density);
                CharSequence label = TextUtils.ellipsize(
                        tabLabels[i], textPaint, maxW, TextUtils.TruncateAt.END);
                canvas.drawText(label, 0, label.length(), tabRects[i].centerX(), baseline, textPaint);
            }
        } else {
            drawPlainTabs(canvas);
        }
    }

    private float computeFittedTabTextSize() {
        float size = GlassNavigationBarTopTabs.LABEL_FONT_SIZE_SP * density;
        final float minSize = MIN_TAB_TEXT_SIZE_DP * density;
        final float maxLabelW = Math.max(0f, tabRects[0].width()
                - 2f * GlassNavigationBarTopTabs.SELECTED_PILL_INSET_X_DP * density
                - TAB_LABEL_PADDING_DP * density);
        if (maxLabelW <= 0f) {
            return minSize;
        }

        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        textPaint.setTextSize(size);
        float widest = 0f;
        for (int i = 0; i < TAB_COUNT; i++) {
            textPaint.setTypeface(i == 0 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            widest = Math.max(widest, textPaint.measureText(tabLabels[i]));
        }
        if (widest > maxLabelW && widest > 0f) {
            size = Math.max(minSize, size * maxLabelW / widest);
        }
        return size;
    }

    private void drawGlassShape(Canvas canvas, RectF rect, float radius) {
        if (glassLook == null || rect.isEmpty()) {
            return;
        }
        GlassNavigationBarEdge.drawShadow(canvas, rect.left, rect.top,
                rect.width(), rect.height(), radius, glassLook.strength());
        fillPaint.setColor(toArgb(GlassNavigationBarPatch.getGlassColor(glassDark, glassLook)));
        canvas.drawRoundRect(rect, radius, radius, fillPaint);
        GlassNavigationBarEdge.drawOutline(canvas, rect.left, rect.top,
                rect.width(), rect.height(), radius, glassDark, glassLook);
    }

    private void drawNormalHomeTopBar(Canvas canvas, float statusH) {
        fillPaint.setColor(canvasColor);
        canvas.drawRect(0f, statusH, virtualWidth,
                statusH + (NORMAL_TOP_BAR_H_DP + NORMAL_TABS_H_DP) * density, fillPaint);

        drawMenuLines(canvas, menuRect.centerX(), menuRect.centerY(), accentContentColor);

        if (logoDrawable != null) {
            logoDrawable.setBounds(Math.round(logoRect.left), Math.round(logoRect.top),
                    Math.round(logoRect.right), Math.round(logoRect.bottom));
            logoDrawable.draw(canvas);
        } else {
            fillPaint.setColor(SNOO_COLOR);
            canvas.drawOval(logoRect, fillPaint);
        }

        strokePaint.setColor(outlineColor);
        strokePaint.setStrokeWidth(density);
        final float searchR = searchFieldRect.height() / 2f;
        canvas.drawRoundRect(searchFieldRect, searchR, searchR, strokePaint);

        drawTintedIcon(canvas, searchIcon, searchIconRect, mutedColor, ICON_SEARCH);
        textPaint.setTextSize(14f * density);
        textPaint.setTypeface(Typeface.DEFAULT);
        textPaint.setColor(mutedColor);
        drawAlignedText(canvas, searchLabel, searchTextRect);

        fillPaint.setColor(accentContentColor);
        canvas.drawOval(avatarRect, fillPaint);
        fillPaint.setColor(boxesColor);
        canvas.drawOval(avatarInnerRect, fillPaint);

        drawPlainTabs(canvas);
    }

    private void drawPlainTabs(Canvas canvas) {
        textPaint.setTextSize(14f * density);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.getFontMetrics(fontMetrics);
        final float baseline = tabRects[0].centerY() - (fontMetrics.ascent + fontMetrics.descent) / 2f;

        for (int i = 0; i < TAB_COUNT; i++) {
            textPaint.setTypeface(i == 0 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            textPaint.setColor(i == 0 ? accentContentColor : mutedColor);
            canvas.drawText(tabLabels[i], tabRects[i].centerX(), baseline, textPaint);
        }
        fillPaint.setColor(accentContentColor);
        canvas.drawRoundRect(underlineRect, 1.5f * density, 1.5f * density, fillPaint);
    }

    private void drawScrollingScene(Canvas canvas) {
        canvas.drawRect(sceneRect, imagePaint);

        // Light and dark patches so both see-through and fade are easy to judge.
        fillPaint.setColor(SCROLL_LIGHT_BLOB);
        canvas.drawCircle(virtualWidth * 0.72f, virtualHeight * 0.62f, 44f * density, fillPaint);
        fillPaint.setColor(SCROLL_DARK_BLOB);
        canvas.drawRoundRect(20f * density, 44f * density, 165f * density, 96f * density,
                14f * density, 14f * density, fillPaint);
        fillPaint.setColor(0xB8FFFFFF);
        canvas.drawRoundRect(34f * density, 58f * density, 130f * density, 66f * density,
                4f * density, 4f * density, fillPaint);
        canvas.drawRoundRect(34f * density, 72f * density, 108f * density, 79f * density,
                3.5f * density, 3.5f * density, fillPaint);

        if (immersive) {
            return;
        }

        final float statusH = STATUS_BAR_H_DP * density;
        final int statusTextColor;
        if (seeThrough) {
            if (seeThroughFade) {
                if (cachedFadeHeight != statusH || cachedFadeColor != backgroundColor) {
                    cachedFadeHeight = statusH;
                    cachedFadeColor = backgroundColor;
                    fadePaint.setShader(new LinearGradient(
                            0f, 0f, 0f, statusH,
                            SeeThroughStatusBarPatch.getFadeColors(backgroundColor),
                            null, Shader.TileMode.CLAMP));
                }
                canvas.drawRect(0f, 0f, virtualWidth, statusH, fadePaint);
                statusTextColor = ThemePreview.getContentColor(backgroundColor);
            } else {
                statusTextColor = Color.WHITE;
            }
        } else {
            fillPaint.setColor(backgroundColor);
            canvas.drawRect(0f, 0f, virtualWidth, statusH, fillPaint);
            statusTextColor = ThemePreview.getContentColor(backgroundColor);
        }

        drawStatusBarContent(canvas, statusTextColor);
    }

    private void drawCommunityScene(Canvas canvas) {
        final float statusH = getStatusBarHeight();
        fillPaint.setColor(canvasColor);
        canvas.drawRect(sceneRect, fillPaint);

        final float bannerH = (collapsedHeader ? BANNER_COLLAPSED_H_DP : BANNER_EXPANDED_H_DP) * density;
        final float bannerBottom = statusH + bannerH;
        canvas.drawRect(0f, statusH, virtualWidth, bannerBottom, bannerPaint);

        drawBackArrow(canvas, backRect, Color.WHITE);
        drawTintedIcon(canvas, searchIcon, commSearchRect, Color.WHITE, ICON_SEARCH);
        if (showCreateButton) {
            drawTintedIcon(canvas, addIcon, commCreateRect, Color.WHITE, ICON_ADD);
        }

        if (collapsedHeader) {
            fillPaint.setColor(SNOO_COLOR);
            canvas.drawOval(commAvatarRect, fillPaint);

            textPaint.setTypeface(Typeface.DEFAULT_BOLD);
            textPaint.setTextSize(15f * density);
            textPaint.setColor(Color.WHITE);
            textPaint.setTextAlign(layoutRtl ? Paint.Align.RIGHT : Paint.Align.LEFT);
            textPaint.getFontMetrics(fontMetrics);
            final float cy = statusH + bannerH / 2f;
            final float baseline = cy - (fontMetrics.ascent + fontMetrics.descent) / 2f;
            final float titleX = layoutRtl
                    ? commAvatarRect.left - 8f * density
                    : commAvatarRect.right + 8f * density;
            canvas.drawText(SUBREDDIT_TEXT, titleX, baseline, textPaint);
        } else {
            fillPaint.setColor(backgroundColor);
            canvas.drawRect(0f, bannerBottom, virtualWidth, bannerBottom + 36f * density, fillPaint);

            fillPaint.setColor(backgroundColor);
            canvas.drawOval(commAvatarRingRect, fillPaint);
            fillPaint.setColor(SNOO_COLOR);
            canvas.drawOval(commAvatarRect, fillPaint);

            final float textX = layoutRtl
                    ? commAvatarRect.left - 10f * density
                    : commAvatarRect.right + 10f * density;
            textPaint.setTextAlign(layoutRtl ? Paint.Align.RIGHT : Paint.Align.LEFT);
            textPaint.setTypeface(Typeface.DEFAULT_BOLD);
            textPaint.setTextSize(15f * density);
            textPaint.setColor(foregroundColor);
            canvas.drawText(SUBREDDIT_TEXT, textX, bannerBottom + 16f * density, textPaint);

            final float membersW = 74f * density;
            final float membersLeft = layoutRtl ? textX - membersW : textX;
            fillPaint.setColor(mutedColor);
            canvas.drawRoundRect(membersLeft, bannerBottom + 23f * density,
                    membersLeft + membersW, bannerBottom + 29f * density,
                    3f * density, 3f * density, fillPaint);

            fillPaint.setColor(accentButtonColor);
            final float joinR = joinRect.height() / 2f;
            canvas.drawRoundRect(joinRect, joinR, joinR, fillPaint);
            textPaint.setTextSize(12f * density);
            textPaint.setColor(accentButtonTextColor);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.getFontMetrics(fontMetrics);
            final float joinBaseline = joinRect.centerY() - (fontMetrics.ascent + fontMetrics.descent) / 2f;
            canvas.drawText(joinLabel, joinRect.centerX(), joinBaseline, textPaint);
        }

        drawMiniPost(canvas, postCard1);
        if (postCard2.top < virtualHeight) {
            drawMiniPost(canvas, postCard2);
        }

        if (!immersive) {
            fillPaint.setColor(backgroundColor);
            canvas.drawRect(0f, 0f, virtualWidth, statusH, fillPaint);
            drawStatusBarContent(canvas, foregroundColor);
        }
    }

    private void drawMiniPost(Canvas canvas, RectF card) {
        fillPaint.setColor(backgroundColor);
        final float r = 12f * density;
        canvas.drawRoundRect(card, r, r, fillPaint);
        strokePaint.setColor(dividerColor);
        strokePaint.setStrokeWidth(density);
        canvas.drawRoundRect(card, r, r, strokePaint);

        final float pad = 10f * density;
        final float av = 16f * density;
        final float ax = layoutRtl ? card.right - pad - av : card.left + pad;
        workRect.set(ax, card.top + pad, ax + av, card.top + pad + av);
        fillPaint.setColor(mutedColor);
        canvas.drawOval(workRect, fillPaint);

        final float barW1 = Math.max(0f, card.width() * 0.34f);
        final float barLeft1 = layoutRtl ? workRect.left - 8f * density - barW1 : workRect.right + 8f * density;
        fillPaint.setColor(mutedColor);
        canvas.drawRoundRect(barLeft1, card.top + pad + 4f * density,
                barLeft1 + barW1, card.top + pad + 11f * density, 3f * density, 3f * density, fillPaint);

        final float barW2 = Math.max(0f, card.width() - 2f * pad - 48f * density);
        final float barLeft2 = layoutRtl ? card.right - pad - barW2 : card.left + pad;
        fillPaint.setColor(foregroundColor);
        canvas.drawRoundRect(barLeft2, card.top + pad + 24f * density,
                barLeft2 + barW2, card.top + pad + 32f * density, 4f * density, 4f * density, fillPaint);
    }

    private void drawStatusBarContent(Canvas canvas, @ColorInt int color) {
        textPaint.setTextSize(11f * density);
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        textPaint.setColor(color);
        drawAlignedText(canvas, TIME_TEXT, statusTimeRect);

        fillPaint.setColor(color);
        final float barW = 2.6f * density;
        final float barGap = 1.6f * density;
        for (int i = 0; i < 3; i++) {
            final float h = (3.5f + i * 2.5f) * density;
            final float left = signalRect.left + i * (barW + barGap);
            canvas.drawRoundRect(left, signalRect.bottom - h, left + barW, signalRect.bottom,
                    0.8f * density, 0.8f * density, fillPaint);
        }

        final float bodyRight = batteryRect.right - 2f * density;
        strokePaint.setColor(color);
        strokePaint.setStrokeWidth(density);
        workRect.set(batteryRect.left, batteryRect.top, bodyRight, batteryRect.bottom);
        canvas.drawRoundRect(workRect, 2f * density, 2f * density, strokePaint);
        workRect.inset(2f * density, 2f * density);
        workRect.right = workRect.left + workRect.width() * 0.72f;
        canvas.drawRoundRect(workRect, 0.5f * density, 0.5f * density, fillPaint);
        canvas.drawRect(bodyRight + 0.5f * density, batteryRect.centerY() - 2f * density,
                batteryRect.right, batteryRect.centerY() + 2f * density, fillPaint);
    }

    private void drawMenuLines(Canvas canvas, float cx, float cy, @ColorInt int color) {
        fillPaint.setColor(color);
        final float halfW = 8.5f * density;
        final float halfH = density;
        final float step = 5.5f * density;
        canvas.drawRoundRect(cx - halfW, cy - step - halfH, cx + halfW, cy - step + halfH,
                halfH, halfH, fillPaint);
        canvas.drawRoundRect(cx - halfW, cy - halfH, cx + halfW, cy + halfH,
                halfH, halfH, fillPaint);
        canvas.drawRoundRect(cx - halfW, cy + step - halfH, cx + halfW, cy + step + halfH,
                halfH, halfH, fillPaint);
    }

    private void drawBackArrow(Canvas canvas, RectF rect, @ColorInt int color) {
        final float cx = rect.centerX();
        final float cy = rect.centerY();
        final float dir = layoutRtl ? -1f : 1f;
        strokePaint.setColor(color);
        strokePaint.setStrokeWidth(2f * density);
        iconPath.rewind();
        iconPath.moveTo(cx + dir * 7f * density, cy);
        iconPath.lineTo(cx - dir * 6f * density, cy);
        iconPath.moveTo(cx - dir * 1f * density, cy - 5.5f * density);
        iconPath.lineTo(cx - dir * 6.5f * density, cy);
        iconPath.lineTo(cx - dir * 1f * density, cy + 5.5f * density);
        canvas.drawPath(iconPath, strokePaint);
    }

    private void drawTintedIcon(Canvas canvas, @Nullable Drawable icon, RectF rect,
                                @ColorInt int color, int fallbackType) {
        if (icon != null) {
            icon.setBounds(Math.round(rect.left), Math.round(rect.top),
                    Math.round(rect.right), Math.round(rect.bottom));
            icon.setTint(color);
            icon.draw(canvas);
            return;
        }
        strokePaint.setColor(color);
        strokePaint.setStrokeWidth(1.8f * density);
        if (fallbackType == ICON_SEARCH) {
            final float r = rect.width() * 0.28f;
            final float cx = rect.left + rect.width() * 0.42f;
            final float cy = rect.top + rect.height() * 0.42f;
            canvas.drawCircle(cx, cy, r, strokePaint);
            canvas.drawLine(cx + r * 0.7f, cy + r * 0.7f,
                    rect.right - 3f * density, rect.bottom - 3f * density, strokePaint);
        } else {
            final float cx = rect.centerX();
            final float cy = rect.centerY();
            final float arm = rect.width() * 0.3f;
            canvas.drawLine(cx - arm, cy, cx + arm, cy, strokePaint);
            canvas.drawLine(cx, cy - arm, cx, cy + arm, strokePaint);
        }
    }

    private void drawAlignedText(Canvas canvas, String text, RectF rect) {
        textPaint.setTextAlign(layoutRtl ? Paint.Align.RIGHT : Paint.Align.LEFT);
        textPaint.getFontMetrics(fontMetrics);
        final float x = layoutRtl ? rect.right : rect.left;
        final float y = rect.centerY() - (fontMetrics.ascent + fontMetrics.descent) / 2f;
        canvas.drawText(text, x, y, textPaint);
    }

    @ColorInt
    private static int toArgb(long composeColor) {
        return (int) (composeColor >>> 32);
    }
}
