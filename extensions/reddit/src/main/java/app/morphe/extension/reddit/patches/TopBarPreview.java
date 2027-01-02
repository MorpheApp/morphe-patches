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
import android.text.TextUtils;

import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;

import app.morphe.extension.reddit.patches.CustomizeSearchBarPatch.SearchBarHeight;
import app.morphe.extension.reddit.patches.GlassNavigationBarPatch.GlassLook;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Utils;

/**
 * Live preview of the top bar, search bar, status bar and community header for the settings.
 * Reads the current saved settings so restart-only options show their result immediately.
 */
public final class TopBarPreview extends ScenePreview {

    public enum Scene {
        HOME,
        SEARCH,
        SCROLLING,
        COMMUNITY
    }

    private static final float HOME_HEIGHT_DP = 150f;
    private static final float SEARCH_HEIGHT_DP = 56f;
    private static final float SCROLLING_HEIGHT_DP = 110f;
    private static final float COMMUNITY_HEIGHT_DP = 170f;

    private static final float STATUS_BAR_H_DP = 24f;
    private static final float GLASS_ROW_H_DP = 56f;
    private static final float GLASS_BUTTON_DP = 48f;
    private static final float NORMAL_TOP_BAR_H_DP = 48f;
    private static final float NORMAL_TABS_H_DP = 40f;
    private static final float FILLED_TABS_H_DP = 48f;
    private static final float FILLED_PLAIN_PAD_MAX_DP = 9f;
    private static final float FILLED_PLAIN_BOX_GAP_DP = 6f;
    private static final float SEARCH_FIELD_H_DP = 36f;
    private static final float SEARCH_LOGO_DP = 28f;
    private static final float SEARCH_LOGO_INSET_DP = 4f;
    private static final float ASK_PILL_H_DP = 28f;
    private static final float ASK_PILL_INSET_DP = 4f;
    private static final float BANNER_EXPANDED_H_DP = 64f;
    private static final float BANNER_COLLAPSED_H_DP = 48f;
    private static final float MIN_TAB_TEXT_SIZE_DP = 7f;
    private static final float TAB_LABEL_PADDING_DP = 4f;
    private static final float PLAIN_TAB_TEXT_SIZE_DP = 14f;
    private static final float PLAIN_TAB_GAP_DP = 24f;
    private static final float PLAIN_TAB_MIN_GAP_DP = 12f;
    private static final float UNDERLINE_HEIGHT_DP = 2.5f;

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
    private static final String SEARCH_LOGO_NAME = "icon_global_search_snoo";
    private static final String FALLBACK_LOGO_NAME = "icon_snoo_logo";
    private static final int MAX_TABS = 4;

    private final Scene scene;
    private final String defaultSearchLabel;
    private String searchLabel;
    private final String askLabel;
    private final String joinLabel;
    private final String forYouLabel;
    private final String followingLabel;
    private final String popularLabel;
    private final String savedLabel;

    private final String[] shownTabLabels = new String[MAX_TABS];
    private final CharSequence[] ellipsizedTabLabels = new CharSequence[MAX_TABS];
    private int tabCount;
    private float fittedTabTextSize;
    private float plainTabTextSize;
    private CharSequence ellipsizedSearchLabel;

    private final String baseLogoName;
    @Nullable
    private String logoDrawableName;
    @Nullable
    private Drawable logoDrawable;
    @Nullable
    private final Drawable searchIcon;
    @Nullable
    private final Drawable addIcon;

    private final Paint imagePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fadePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bannerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Path iconPath = new Path();
    private final RectF statusTimeRect = new RectF();
    private final RectF signalRect = new RectF();
    private final RectF batteryRect = new RectF();

    private final RectF menuRect = new RectF();
    private final RectF avatarRect = new RectF();
    private final RectF avatarInnerRect = new RectF();
    private final RectF logoRect = new RectF();
    private final Path logoClipPath = new Path();
    private final RectF searchFieldRect = new RectF();
    private final RectF askRect = new RectF();
    private final RectF capsuleRect = new RectF();
    private final RectF pillRect = new RectF();
    private final RectF underlineRect = new RectF();
    private final RectF[] tabRects = {new RectF(), new RectF(), new RectF(), new RectF()};
    private final RectF[] filledTabRects = {new RectF(), new RectF(), new RectF(), new RectF()};
    private final float[] boundsBuffer = new float[4];

    private final RectF backRect = new RectF();
    private final RectF commSearchRect = new RectF();
    private final RectF commCreateRect = new RectF();
    private final RectF commAvatarRect = new RectF();
    private final RectF commAvatarRingRect = new RectF();
    private final RectF joinRect = new RectF();
    private final RectF postCard1 = new RectF();
    private final RectF postCard2 = new RectF();

    private boolean immersive;
    private boolean searchButtonActive;
    private boolean topTabsInBar;
    private boolean glassTopTabs;
    private boolean filledTabs;
    private int topTabsHeightPercent = 100;
    private int topTabsWidthPercent = 100;
    private boolean glassDark;
    @Nullable
    private GlassLook glassLook;
    private boolean seeThrough;
    private boolean seeThroughFade;
    private boolean avatarShown;
    private boolean collapsedHeader;
    private boolean showCreateButton;
    private boolean hideSearchBarLogo;
    private boolean hideAskButton;
    private float searchBarScale = 1f;
    @ColorInt
    private int searchBarOutlineColor;

    private float cachedFadeHeight = -1f;
    @ColorInt
    private int cachedFadeColor;
    private float cachedBannerTop = -1f;
    private float cachedBannerBottom = -1f;

    public TopBarPreview(Context context, Scene scene) {
        this(context, scene, getDefaultContentDescriptionKey(scene));
    }

    public TopBarPreview(Context context, Scene scene, String contentDescriptionKey) {
        super(context, contentDescriptionKey);
        this.scene = scene;

        defaultSearchLabel = ThemePreview.redditString("search_hint", "morphe_navigation_bar_tab_search");
        searchLabel = defaultSearchLabel;
        ellipsizedSearchLabel = searchLabel;
        askLabel = ThemePreview.redditString("action_ask", "morphe_search_bar_preview_ask");
        joinLabel = ThemePreview.redditString("action_join", "morphe_theme_preview_join");
        forYouLabel = ThemePreview.redditString("for_you", "morphe_home_tab_for_you");
        followingLabel = ThemePreview.redditString("following_tab", "morphe_home_tab_following");
        popularLabel = ThemePreview.redditString("popular_feed_label", "morphe_navigation_bar_shortcut_popular");
        savedLabel = str("morphe_navigation_bar_shortcut_saved");

        Drawable initialLogo = ThemePreview.loadIcon(context, SEARCH_LOGO_NAME);
        if (initialLogo != null) {
            baseLogoName = SEARCH_LOGO_NAME;
            logoDrawable = initialLogo;
        } else {
            baseLogoName = FALLBACK_LOGO_NAME;
            logoDrawable = ThemePreview.loadIcon(context, FALLBACK_LOGO_NAME);
        }
        logoDrawableName = baseLogoName;
        searchIcon = ThemePreview.loadIcon(context, "icon_search");
        addIcon = ThemePreview.loadIcon(context, "icon_add");

        refresh();
    }

    private static String getDefaultContentDescriptionKey(Scene scene) {
        return switch (scene) {
            case HOME -> "morphe_top_bar_preview_home";
            case SEARCH -> "morphe_search_bar_preview";
            case SCROLLING -> "morphe_top_bar_preview_scrolling";
            case COMMUNITY -> "morphe_top_bar_preview_community";
        };
    }

    @Override
    protected float getContentHeightDp() {
        return switch (scene) {
            case HOME -> HOME_HEIGHT_DP;
            case SEARCH -> SEARCH_HEIGHT_DP;
            case SCROLLING -> SCROLLING_HEIGHT_DP;
            case COMMUNITY -> COMMUNITY_HEIGHT_DP;
        };
    }

    @Override
    protected void readSettings() {
        immersive = ImmersiveModePatch.isPatchIncluded() && Settings.IMMERSIVE_MODE.get();
        searchButtonActive = GlassNavigationBarPatch.isSearchButtonConfigured();
        topTabsInBar = searchButtonActive && Settings.GLASS_NAVIGATION_BAR_TOP_TABS.get();
        glassTopTabs = topTabsInBar && Settings.TAB_STYLE.get().glass;
        filledTabs = TabStylePatch.isPreviewFilled();
        topTabsHeightPercent = getValue(Settings.GLASS_NAVIGATION_BAR_TOP_TABS_HEIGHT);
        topTabsWidthPercent = getValue(Settings.GLASS_NAVIGATION_BAR_TOP_TABS_WIDTH);
        glassDark = GlassNavigationBarPatch.isGlassDark(Settings.GLASS_NAVIGATION_BAR_COLOR.get(), darkMode);
        glassLook = GlassNavigationBarPreview.readGlassLook(this, false);

        seeThrough = !immersive
                && SeeThroughStatusBarPatch.isPatchIncluded()
                && Settings.SEE_THROUGH_STATUS_BAR.get();
        seeThroughFade = seeThrough && Settings.SEE_THROUGH_STATUS_BAR_FADE.get();

        collapsedHeader = CollapsedHeadersPatch.isPatchIncluded()
                && Settings.COLLAPSED_PAGE_HEADERS.get();
        avatarShown = !NavigationProfileButtonPatch.isPatchIncluded()
                || HideNavigationButtonsPatch.isTabRemoved(HideNavigationButtonsPatch.TAB_PROFILE);
        showCreateButton = SubredditCreateButtonPatch.isPatchIncluded()
                && HideNavigationButtonsPatch.isTabRemoved(HideNavigationButtonsPatch.TAB_POST)
                && Settings.SUBREDDIT_CREATE_BUTTON.get();

        hideSearchBarLogo = HideSearchBarLogoPatch.isPatchIncluded()
                && Settings.HIDE_SEARCH_BAR_LOGO.get();
        hideAskButton = HideAskButtonPatch.isPatchIncluded()
                && Settings.HIDE_ASK_BUTTON.get();
        readSearchBarStyle();

        updateLogoDrawable();
        readHomeTabs();
    }

    private void readSearchBarStyle() {
        if (!CustomizeSearchBarPatch.isPatchIncluded()) {
            searchBarScale = 1f;
            searchBarOutlineColor = outlineColor;
            searchLabel = defaultSearchLabel;
            return;
        }

        final String text = CustomizeSearchBarPatch.getHintText();
        searchLabel = text.isEmpty() ? defaultSearchLabel : text;
        searchBarScale = (float) Settings.SEARCH_BAR_HEIGHT.get().dp / SearchBarHeight.DEFAULT.dp;
        searchBarOutlineColor = switch (Settings.SEARCH_BAR_OUTLINE.get()) {
            case ORIGINAL -> outlineColor;
            case GRAY -> CustomizeSearchBarPatch.GRAY;
            // The accent is the text color if no accent is set.
            case THEME -> accentContentColor == foregroundColor
                    ? CustomizeSearchBarPatch.GRAY
                    : accentContentColor;
        };
    }

    private void updateLogoDrawable() {
        final String wantedName = ThemePatch.isPatchIncluded() && ThemePatch.isLogoColored()
                ? ThemePatch.getAccentLogoName(baseLogoName)
                : baseLogoName;
        if (wantedName.equals(logoDrawableName)) {
            return;
        }
        logoDrawableName = wantedName;
        Drawable drawable = ThemePreview.loadIcon(getContext(), wantedName);
        if (drawable == null && !wantedName.equals(baseLogoName)) {
            drawable = ThemePreview.loadIcon(getContext(), baseLogoName);
        }
        logoDrawable = drawable;
    }

    private void readHomeTabs() {
        tabCount = 0;
        final boolean disableModernHome = DisableModernHomePatch.isPatchIncluded()
                && Settings.DISABLE_MODERN_HOME.get();
        if (disableModernHome) {
            return;
        }

        final boolean showPopular = HomeFeedTabsPatch.isPatchIncluded()
                && HomeFeedTabsPatch.showHomeFeedTabs();
        final boolean hideTabsIncluded = HideHomeTabsPatch.isPatchIncluded();
        final boolean hideForYou = hideTabsIncluded && Settings.HIDE_FOR_YOU_TAB.get();
        final boolean hideFollowing = hideTabsIncluded && Settings.HIDE_FOLLOWING_TAB.get();
        final boolean hidePopular = hideTabsIncluded && Settings.HIDE_POPULAR_TAB.get();

        if (!hideForYou) {
            shownTabLabels[tabCount++] = forYouLabel;
        }
        if (!hideFollowing) {
            shownTabLabels[tabCount++] = followingLabel;
        }
        if (showPopular && !hidePopular) {
            shownTabLabels[tabCount++] = popularLabel;
        }

        // If every tab would be hidden (not counting Saved), keep them all like HideHomeTabsPatch.
        if (tabCount == 0) {
            shownTabLabels[tabCount++] = forYouLabel;
            shownTabLabels[tabCount++] = followingLabel;
            if (showPopular) {
                shownTabLabels[tabCount++] = popularLabel;
            }
        }

        if (SavedHomeTabPatch.isPatchIncluded()
                && Settings.HOME_SAVED_TAB.get()
                && Settings.HOME_SAVED_TAB.isAvailable()) {
            shownTabLabels[tabCount++] = savedLabel;
        }
    }

    @Override
    protected void updateContentLayout() {
        if (scene != Scene.SEARCH) {
            layoutStatusBar();
        }
        switch (scene) {
            case HOME -> layoutHomeScene();
            case SEARCH -> layoutSearchScene();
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

    private float getPlainTabsHeightDp() {
        final float baseDp = filledTabs ? FILLED_TABS_H_DP : NORMAL_TABS_H_DP;
        return GlassNavigationBarTopTabs.scaleTabRowHeight(
                baseDp, topTabsHeightPercent, false, filledTabs,
                getResources().getConfiguration().fontScale);
    }

    private float getBarTabsHeightDp() {
        if (glassTopTabs) {
            return GLASS_BUTTON_DP * topTabsHeightPercent / 100f;
        }
        return GlassNavigationBarTopTabs.scaleTabRowHeight(
                NORMAL_TABS_H_DP, topTabsHeightPercent, true, filledTabs,
                getResources().getConfiguration().fontScale);
    }

    private float getGlassRowHeight() {
        final float base = GLASS_ROW_H_DP * density;
        if (!topTabsInBar) {
            return base;
        }
        return Math.max(base, getBarTabsHeightDp() * density);
    }

    private void layoutHomeScene() {
        final float statusH = getStatusBarHeight();
        final float pad = PADDING_DP * density;

        if (searchButtonActive) {
            final float rowH = getGlassRowHeight();
            final float buttonSize = GLASS_BUTTON_DP * density;
            final float buttonTop = statusH + (rowH - buttonSize) / 2f;
            menuRect.set(pad, buttonTop, pad + buttonSize, buttonTop + buttonSize);
            if (avatarShown) {
                avatarRect.set(virtualWidth - pad - buttonSize, buttonTop, virtualWidth - pad, buttonTop + buttonSize);
                final float avatarInset = GlassNavigationBarPatch.TOP_BAR_BUTTON_GLASS_EXTRA_DP * density;
                avatarInnerRect.set(avatarRect);
                avatarInnerRect.inset(avatarInset, avatarInset);
            } else {
                avatarRect.setEmpty();
                avatarInnerRect.setEmpty();
            }

            if (topTabsInBar) {
                if (tabCount > 0) {
                    final float freeLeft = menuRect.right + GlassNavigationBarTopTabs.TOP_BAR_GLASS_GAP_DP * density;
                    final float freeRight = avatarShown
                            ? avatarRect.left - GlassNavigationBarTopTabs.TOP_BAR_GLASS_GAP_DP * density
                            : virtualWidth - pad;
                    final float freeWidth = Math.max(0f, freeRight - freeLeft);
                    final float capsuleWidth = freeWidth * Math.min(topTabsWidthPercent, 100) / 100f;
                    final float capsuleLeft = freeLeft + (freeWidth - capsuleWidth) / 2f;
                    final float capsuleHeight = getBarTabsHeightDp() * density;
                    final float capsuleTop = statusH + (rowH - capsuleHeight) / 2f;
                    capsuleRect.set(capsuleLeft, capsuleTop, capsuleLeft + capsuleWidth, capsuleTop + capsuleHeight);

                    final float marginX = GlassNavigationBarTopTabs.CAPSULE_MARGIN_DP * density;
                    final float innerLeft = capsuleRect.left + (capsuleRect.width() > 2f * marginX ? marginX : 0f);
                    final float innerRight = capsuleRect.right - (capsuleRect.width() > 2f * marginX ? marginX : 0f);
                    final float tabW = Math.max(0f, innerRight - innerLeft) / tabCount;
                    for (int i = 0; i < tabCount; i++) {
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
                            Math.max(tabRects[0].left + 6f * density, tabRects[0].right - 6f * density),
                            tabRects[0].bottom);

                    if (filledTabs && !glassTopTabs) {
                        layoutFilledBarTabRects();
                    }

                    fittedTabTextSize = computeFittedTabTextSize();
                    textPaint.setTextSize(fittedTabTextSize);
                    for (int i = 0; i < tabCount; i++) {
                        textPaint.setTypeface(i == 0 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                        final float maxW = Math.max(0f, tabRects[i].width() - TAB_LABEL_PADDING_DP * density);
                        ellipsizedTabLabels[i] = TextUtils.ellipsize(
                                shownTabLabels[i], textPaint, maxW, TextUtils.TruncateAt.END);
                    }
                } else {
                    capsuleRect.setEmpty();
                    pillRect.setEmpty();
                    underlineRect.setEmpty();
                }
            } else if (tabCount > 0) {
                layoutPlainTabRow(statusH + rowH);
            } else {
                underlineRect.setEmpty();
            }

            if (layoutRtl) {
                mirror(menuRect);
                mirror(avatarRect);
                mirror(avatarInnerRect);
                mirror(capsuleRect);
                mirror(pillRect);
                mirror(underlineRect);
                for (int i = 0; i < tabCount; i++) {
                    mirror(tabRects[i]);
                    if (filledTabs && !glassTopTabs) {
                        mirror(filledTabRects[i]);
                    }
                }
            }
        } else {
            final float topBarH = NORMAL_TOP_BAR_H_DP * density;
            menuRect.set(pad, statusH + 12f * density, pad + 24f * density, statusH + 36f * density);

            final float fieldRight;
            if (avatarShown) {
                final float avatarSize = 32f * density;
                avatarRect.set(virtualWidth - pad - avatarSize, statusH + 8f * density,
                        virtualWidth - pad, statusH + 40f * density);
                final float ring = AvatarShapePatch.getPreviewRingInset(avatarSize, 2f * density);
                avatarInnerRect.set(avatarRect.left + ring, avatarRect.top + ring,
                        avatarRect.right - ring, avatarRect.bottom - ring);
                fieldRight = avatarRect.left - 8f * density;
            } else {
                avatarRect.setEmpty();
                avatarInnerRect.setEmpty();
                fieldRight = virtualWidth - pad;
            }

            final float fieldH = SEARCH_FIELD_H_DP * searchBarScale * density;
            final float fieldTop = statusH + (topBarH - fieldH) / 2f;
            searchFieldRect.set(48f * density, fieldTop, fieldRight, fieldTop + fieldH);

            layoutSearchFieldLogo();
            updateEllipsizedSearchLabel(false);

            if (tabCount > 0) {
                layoutPlainTabRow(statusH + topBarH);
            } else {
                underlineRect.setEmpty();
            }

            if (layoutRtl) {
                mirror(menuRect);
                mirror(logoRect);
                mirror(avatarRect);
                mirror(avatarInnerRect);
                mirror(searchFieldRect);
                mirror(underlineRect);
                for (int i = 0; i < tabCount; i++) {
                    mirror(tabRects[i]);
                    if (filledTabs && !glassTopTabs) {
                        mirror(filledTabRects[i]);
                    }
                }
            }
        }

        imagePaint.setShader(new LinearGradient(
                0f, 0f, virtualWidth, virtualHeight,
                HOME_FEED_START_COLOR, HOME_FEED_END_COLOR, Shader.TileMode.CLAMP));
    }

    private void layoutSearchScene() {
        final float pad = PADDING_DP * density;
        final float fieldH = SEARCH_FIELD_H_DP * searchBarScale * density;
        final float fieldTop = (virtualHeight - fieldH) / 2f;
        searchFieldRect.set(pad, fieldTop, virtualWidth - pad, fieldTop + fieldH);

        layoutSearchFieldLogo();

        final float askInset = ASK_PILL_INSET_DP * searchBarScale * density;
        final float askH = ASK_PILL_H_DP * searchBarScale * density;
        final float askTop = searchFieldRect.centerY() - askH / 2f;
        setTextStyle(12f, Typeface.DEFAULT_BOLD);
        final float askW = Math.max(46f * density, textPaint.measureText(askLabel) + 20f * density);
        askRect.set(searchFieldRect.right - askInset - askW, askTop,
                searchFieldRect.right - askInset, askTop + askH);

        updateEllipsizedSearchLabel(!hideAskButton);

        if (layoutRtl) {
            mirror(searchFieldRect);
            mirror(logoRect);
            mirror(askRect);
        }
    }

    private void layoutSearchFieldLogo() {
        final float logoSize = SEARCH_LOGO_DP * searchBarScale * density;
        final float inset = SEARCH_LOGO_INSET_DP * searchBarScale * density;
        final float logoTop = searchFieldRect.centerY() - logoSize / 2f;
        logoRect.set(searchFieldRect.left + inset, logoTop,
                searchFieldRect.left + inset + logoSize, logoTop + logoSize);
    }

    private void updateEllipsizedSearchLabel(boolean withAskPill) {
        final float pad = 8f * density;
        final float leftLimit = hideSearchBarLogo
                ? searchFieldRect.left + pad
                : logoRect.right + pad;
        final float rightLimit = withAskPill
                ? askRect.left - pad
                : searchFieldRect.right - pad;
        final float center = searchFieldRect.centerX();
        final float maxHalfW = Math.max(0f, Math.min(center - leftLimit, rightLimit - center));
        setTextStyle(14f * searchBarScale, Typeface.DEFAULT);
        ellipsizedSearchLabel = TextUtils.ellipsize(
                searchLabel, textPaint, maxHalfW * 2f, TextUtils.TruncateAt.END);
    }

    private void layoutFilledBarTabRects() {
        final float insetX = TabStylePatch.BOX_INSET_X_DP * density;
        final float fontScale = getResources().getConfiguration().fontScale;
        final float buttonHeightPx = GLASS_BUTTON_DP * density;
        for (int i = 0; i < tabCount; i++) {
            RectF tab = tabRects[i];
            RectF target = filledTabRects[i];
            if (TabStylePatch.computeBounds(tab.width(), tab.height(), density, fontScale,
                    topTabsHeightPercent, buttonHeightPx, boundsBuffer)) {
                target.set(
                        tab.left + boundsBuffer[0],
                        tab.top + boundsBuffer[1],
                        tab.left + boundsBuffer[2],
                        tab.top + boundsBuffer[3]);
            } else {
                target.set(tab);
                target.inset(Math.min(insetX, Math.max(0f, target.width() / 2f - 1f)), 0f);
            }
        }
    }

    private float computeFilledPlainPadX(float gapPx) {
        return Math.max(0f, Math.min(FILLED_PLAIN_PAD_MAX_DP * density,
                (gapPx - FILLED_PLAIN_BOX_GAP_DP * density) / 2f));
    }

    private void layoutPlainTabRow(float top) {
        final float bottom = top + getPlainTabsHeightDp() * density;
        final float pad = PADDING_DP * density;
        final float availableW = Math.max(0f, virtualWidth - 2f * pad);

        float textSize = PLAIN_TAB_TEXT_SIZE_DP * density;
        float gap = PLAIN_TAB_GAP_DP * density;
        float totalLabelsW = measurePlainTabLabels(textSize);
        float padX = filledTabs ? computeFilledPlainPadX(gap) : 0f;

        if (tabCount > 1 && totalLabelsW + gap * (tabCount - 1) + 2f * padX > availableW) {
            gap = PLAIN_TAB_MIN_GAP_DP * density;
            padX = filledTabs ? computeFilledPlainPadX(gap) : 0f;
        }
        final float maxLabelsW = Math.max(0f, availableW - gap * Math.max(0, tabCount - 1) - 2f * padX);
        if (totalLabelsW > maxLabelsW && totalLabelsW > 0f) {
            textSize = Math.max(MIN_TAB_TEXT_SIZE_DP * density, textSize * maxLabelsW / totalLabelsW);
        }
        plainTabTextSize = textSize;

        final float pillH = (bottom - top) * TabStylePatch.SHAPE_HEIGHT_FRACTION;
        final float pillTop = top + (bottom - top - pillH) / 2f;
        textPaint.setTextSize(plainTabTextSize);
        float x = pad + padX;
        for (int i = 0; i < tabCount; i++) {
            textPaint.setTypeface(i == 0 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            final float w = textPaint.measureText(shownTabLabels[i]);
            tabRects[i].set(x, top, x + w, bottom);
            if (filledTabs) {
                filledTabRects[i].set(x - padX, pillTop, x + w + padX, pillTop + pillH);
            }
            if (i == 0) {
                underlineRect.set(x, bottom - UNDERLINE_HEIGHT_DP * density, x + w, bottom);
            }
            x += w + gap;
        }
    }

    private float measurePlainTabLabels(float textSize) {
        textPaint.setTextSize(textSize);
        float total = 0f;
        for (int i = 0; i < tabCount; i++) {
            textPaint.setTypeface(i == 0 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            total += textPaint.measureText(shownTabLabels[i]);
        }
        return total;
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

            setTextStyle(12f, Typeface.DEFAULT_BOLD);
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

    @Override
    protected void drawContent(Canvas canvas) {
        switch (scene) {
            case HOME -> drawHomeScene(canvas);
            case SEARCH -> drawSearchScene(canvas);
            case SCROLLING -> drawScrollingScene(canvas);
            case COMMUNITY -> drawCommunityScene(canvas);
        }
    }

    private void drawHomeScene(Canvas canvas) {
        fillPaint.setColor(canvasColor);
        canvas.drawRect(sceneRect, fillPaint);

        final float statusH = getStatusBarHeight();
        final float tabsH = tabCount > 0 ? getPlainTabsHeightDp() * density : 0f;
        final float headerHeight = searchButtonActive
                ? getGlassRowHeight() + (topTabsInBar ? 0f : tabsH)
                : NORMAL_TOP_BAR_H_DP * density + tabsH;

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

    private void drawSearchScene(Canvas canvas) {
        fillPaint.setColor(backgroundColor);
        canvas.drawRect(sceneRect, fillPaint);

        drawSearchField(canvas, !hideAskButton);
    }

    private void drawSearchField(Canvas canvas, boolean withAskPill) {
        strokePaint.setColor(searchBarOutlineColor);
        strokePaint.setStrokeWidth(density);
        final float searchR = searchFieldRect.height() / 2f;
        canvas.drawRoundRect(searchFieldRect, searchR, searchR, strokePaint);

        if (!hideSearchBarLogo) {
            if (logoDrawable != null) {
                logoDrawable.setBounds(Math.round(logoRect.left), Math.round(logoRect.top),
                        Math.round(logoRect.right), Math.round(logoRect.bottom));
                logoClipPath.rewind();
                logoClipPath.addOval(logoRect, Path.Direction.CW);
                final int saveCount = canvas.save();
                try {
                    canvas.clipPath(logoClipPath);
                    logoDrawable.draw(canvas);
                } finally {
                    canvas.restoreToCount(saveCount);
                }
            } else {
                fillPaint.setColor(SNOO_COLOR);
                canvas.drawOval(logoRect, fillPaint);
            }
        }

        if (withAskPill) {
            drawRoundedBar(canvas, askRect, boxesColor);
            setTextStyle(12f, Typeface.DEFAULT_BOLD);
            textPaint.setColor(foregroundColor);
            drawCenteredText(canvas, askLabel, askRect);
        }

        setTextStyle(14f * searchBarScale, Typeface.DEFAULT);
        textPaint.setColor(mutedColor);
        textPaint.setTextAlign(Paint.Align.CENTER);
        final float baseline = getTextBaseline(searchFieldRect.centerY());
        canvas.drawText(ellipsizedSearchLabel, 0, ellipsizedSearchLabel.length(),
                searchFieldRect.centerX(), baseline, textPaint);
    }

    private void drawGlassHomeTopBar(Canvas canvas, float statusH) {
        if (glassLook == null) {
            return;
        }
        final float rowH = getGlassRowHeight();
        final float tabsH = !topTabsInBar && tabCount > 0 ? getPlainTabsHeightDp() * density : 0f;
        final float barBottom = statusH + rowH + tabsH;
        fillPaint.setColor(backgroundColor);
        canvas.drawRect(0f, statusH, virtualWidth, barBottom, fillPaint);

        drawGlassShape(canvas, menuRect, menuRect.height() / 2f);
        if (avatarShown) {
            drawGlassShape(canvas, avatarRect, avatarRect.height() / 2f);
        }

        final int glassIconColor = glassDark ? Color.WHITE : Color.BLACK;
        final int glassAccentColor = glassDark == darkMode ? accentContentColor : glassIconColor;
        drawMenuLines(canvas, menuRect.centerX(), menuRect.centerY(), glassAccentColor);

        if (avatarShown) {
            fillPaint.setColor(accentContentColor);
            canvas.drawOval(avatarInnerRect, fillPaint);
            workRect.set(avatarInnerRect);
            final float inset = AvatarShapePatch.getPreviewRingInset(avatarInnerRect.width(), 3f * density);
            workRect.inset(inset, inset);
            fillPaint.setColor(boxesColor);
            AvatarShapePatch.drawPreviewAvatar(canvas, workRect, fillPaint);
        }

        if (topTabsInBar) {
            if (tabCount == 0) {
                return;
            }
            if (glassTopTabs) {
                drawGlassShape(canvas, capsuleRect, capsuleRect.height() / 2f);
                if (!pillRect.isEmpty()) {
                    fillPaint.setColor(filledTabs
                            ? accentContentColor
                            : toArgb(GlassNavigationBarPatch.getPillColor(glassDark)));
                    final float pillR = Math.min(pillRect.width(), pillRect.height()) / 2f;
                    canvas.drawRoundRect(pillRect, pillR, pillR, fillPaint);
                }
            } else if (filledTabs) {
                drawFilledTabShapes(canvas);
            } else {
                fillPaint.setColor(accentContentColor);
                canvas.drawRoundRect(underlineRect, 1.5f * density, 1.5f * density, fillPaint);
            }

            textPaint.setTextSize(fittedTabTextSize);
            textPaint.setTextAlign(Paint.Align.CENTER);
            final float baseline = getTextBaseline(capsuleRect.centerY());
            final int selectedColor = filledTabs
                    ? TabStylePatch.getContrastingLabelColor(accentContentColor)
                    : (glassTopTabs ? glassAccentColor : accentContentColor);
            final int unselectedColor = glassTopTabs ? Utils.withAlpha(glassIconColor, 0xB8) : mutedColor;

            for (int i = 0; i < tabCount; i++) {
                textPaint.setTypeface(i == 0 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                textPaint.setColor(i == 0 ? selectedColor : unselectedColor);
                CharSequence label = ellipsizedTabLabels[i];
                canvas.drawText(label, 0, label.length(), tabRects[i].centerX(), baseline, textPaint);
            }
        } else if (tabCount > 0) {
            drawPlainTabs(canvas);
        }
    }

    private float computeFittedTabTextSize() {
        float size = GlassNavigationBarTopTabs.LABEL_FONT_SIZE_SP * density;
        final float minSize = MIN_TAB_TEXT_SIZE_DP * density;
        final float insetX = filledTabs && !glassTopTabs
                ? TabStylePatch.BOX_INSET_X_DP
                : GlassNavigationBarTopTabs.SELECTED_PILL_INSET_X_DP;
        final float maxLabelW = Math.max(0f, tabRects[0].width()
                - 2f * insetX * density
                - TAB_LABEL_PADDING_DP * density);
        if (maxLabelW <= 0f) {
            return minSize;
        }

        textPaint.setTextSize(size);
        float widest = 0f;
        for (int i = 0; i < tabCount; i++) {
            textPaint.setTypeface(i == 0 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            widest = Math.max(widest, textPaint.measureText(shownTabLabels[i]));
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
        final float tabsH = tabCount > 0 ? getPlainTabsHeightDp() * density : 0f;
        fillPaint.setColor(canvasColor);
        canvas.drawRect(0f, statusH, virtualWidth,
                statusH + NORMAL_TOP_BAR_H_DP * density + tabsH, fillPaint);

        drawMenuLines(canvas, menuRect.centerX(), menuRect.centerY(), accentContentColor);
        drawSearchField(canvas, false);

        if (avatarShown) {
            fillPaint.setColor(accentContentColor);
            canvas.drawOval(avatarRect, fillPaint);
            fillPaint.setColor(boxesColor);
            AvatarShapePatch.drawPreviewAvatar(canvas, avatarInnerRect, fillPaint);
        }

        if (tabCount > 0) {
            drawPlainTabs(canvas);
        }
    }

    private void drawMenuLines(Canvas canvas, float cx, float cy, @ColorInt int color) {
        final float halfW = 8.5f * density;
        final float halfH = density;
        for (int i = -1; i <= 1; i++) {
            final float lineCy = cy + i * 5.5f * density;
            drawRoundedBar(canvas, cx - halfW, lineCy - halfH, cx + halfW, lineCy + halfH, color);
        }
    }

    private void drawFilledTabShapes(Canvas canvas) {
        final int boxColor = TabStylePatch.getBoxColor(darkMode);
        final float boxR = TabStylePatch.BOX_CORNER_DP * density;
        for (int i = 0; i < tabCount; i++) {
            RectF rect = filledTabRects[i];
            if (rect.isEmpty()) {
                continue;
            }
            if (i == 0) {
                drawRoundedBar(canvas, rect, accentContentColor);
            } else {
                fillPaint.setColor(boxColor);
                canvas.drawRoundRect(rect, boxR, boxR, fillPaint);
            }
        }
    }

    private void drawPlainTabs(Canvas canvas) {
        if (filledTabs) {
            drawFilledTabShapes(canvas);
        }
        textPaint.setTextSize(plainTabTextSize);
        textPaint.setTextAlign(Paint.Align.CENTER);
        final float baseline = getTextBaseline(tabRects[0].centerY());
        final int selectedColor = filledTabs
                ? TabStylePatch.getContrastingLabelColor(accentContentColor)
                : accentContentColor;

        for (int i = 0; i < tabCount; i++) {
            textPaint.setTypeface(i == 0 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            textPaint.setColor(i == 0 ? selectedColor : mutedColor);
            canvas.drawText(shownTabLabels[i], tabRects[i].centerX(), baseline, textPaint);
        }
        if (!filledTabs) {
            fillPaint.setColor(accentContentColor);
            canvas.drawRoundRect(underlineRect, 1.5f * density, 1.5f * density, fillPaint);
        }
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
        drawTintedIcon(canvas, searchIcon, commSearchRect, Color.WHITE);
        if (showCreateButton) {
            drawTintedIcon(canvas, addIcon, commCreateRect, Color.WHITE);
        }

        if (collapsedHeader) {
            fillPaint.setColor(SNOO_COLOR);
            AvatarShapePatch.drawPreviewAvatar(canvas, commAvatarRect, fillPaint);

            setTextStyle(15f, Typeface.DEFAULT_BOLD);
            textPaint.setColor(Color.WHITE);
            textPaint.setTextAlign(getStartAlign());
            final float baseline = getTextBaseline(statusH + bannerH / 2f);
            final float titleX = layoutRtl
                    ? commAvatarRect.left - 8f * density
                    : commAvatarRect.right + 8f * density;
            canvas.drawText(SUBREDDIT_TEXT, titleX, baseline, textPaint);
        } else {
            fillPaint.setColor(backgroundColor);
            canvas.drawRect(0f, bannerBottom, virtualWidth, bannerBottom + 36f * density, fillPaint);

            fillPaint.setColor(backgroundColor);
            AvatarShapePatch.drawPreviewAvatar(canvas, commAvatarRingRect, fillPaint);
            fillPaint.setColor(SNOO_COLOR);
            AvatarShapePatch.drawPreviewAvatar(canvas, commAvatarRect, fillPaint);

            final float textX = layoutRtl
                    ? commAvatarRect.left - 10f * density
                    : commAvatarRect.right + 10f * density;
            textPaint.setTextAlign(getStartAlign());
            setTextStyle(15f, Typeface.DEFAULT_BOLD);
            textPaint.setColor(foregroundColor);
            canvas.drawText(SUBREDDIT_TEXT, textX, bannerBottom + 16f * density, textPaint);

            final float membersW = 74f * density;
            final float membersLeft = layoutRtl ? textX - membersW : textX;
            drawRoundedBar(canvas, membersLeft, bannerBottom + 23f * density,
                    membersLeft + membersW, bannerBottom + 29f * density, mutedColor);

            drawRoundedBar(canvas, joinRect, accentButtonColor);
            textPaint.setTextSize(12f * density);
            textPaint.setColor(accentButtonTextColor);
            drawCenteredText(canvas, joinLabel, joinRect);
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
        drawRoundedBar(canvas, barLeft1, card.top + pad + 4f * density,
                barLeft1 + barW1, card.top + pad + 11f * density, mutedColor);

        final float barW2 = Math.max(0f, card.width() - 2f * pad - 48f * density);
        final float barLeft2 = layoutRtl ? card.right - pad - barW2 : card.left + pad;
        drawRoundedBar(canvas, barLeft2, card.top + pad + 24f * density,
                barLeft2 + barW2, card.top + pad + 32f * density, foregroundColor);
    }

    private void drawStatusBarContent(Canvas canvas, @ColorInt int color) {
        setTextStyle(11f, Typeface.DEFAULT_BOLD);
        textPaint.setColor(color);
        textPaint.setTextAlign(getStartAlign());
        canvas.drawText(TIME_TEXT, layoutRtl ? statusTimeRect.right : statusTimeRect.left,
                getTextBaseline(statusTimeRect.centerY()), textPaint);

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
}
