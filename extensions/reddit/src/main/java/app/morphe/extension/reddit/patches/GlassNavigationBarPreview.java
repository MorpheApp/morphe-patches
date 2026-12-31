/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6571
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RecordingCanvas;
import android.graphics.RectF;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import app.morphe.extension.reddit.patches.GlassNavigationBarPatch.GlassLook;
import app.morphe.extension.reddit.patches.GlassNavigationBarPatch.GlassSearchButtonSide;
import app.morphe.extension.reddit.patches.GlassNavigationBarPatch.GlassStyle;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.settings.preference.RedditSettingsStyle;
import app.morphe.extension.reddit.utils.ComposeUtils;
import app.morphe.extension.reddit.utils.RenderNodeUtils;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.IntegerSetting;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.shared.ui.ViewDirection;

/**
 * Preview of the navigation bar or side rail for the settings, over a fake feed. The bar reads its
 * settings once when the app starts, so the preview shows how the bar looks after a restart.
 * <p>
 * Nothing is shown until {@link #refresh()}, {@link #setPendingValue} or {@link #setTabs} is called.
 */
public final class GlassNavigationBarPreview extends View {

    private static final float VIEW_CORNER_DP = 16;

    private static final float PHONE_HEIGHT_DP = 140;
    private static final float PHONE_BOTTOM_MARGIN_DP = 12;

    private static final float RAIL_VIEW_HEIGHT_DP = 220;
    private static final float RAIL_DEFAULT_WIDTH_DP = 96;
    private static final float RAIL_TAB_HEIGHT_DP = 64;
    private static final float RAIL_TOP_MARGIN_DP = 16;

    private static final float ICON_SIZE_DP = 24;
    private static final float ICON_ABOVE_LABEL_OFFSET_DP = 9;
    private static final float LABEL_BELOW_ICON_OFFSET_DP = 12;
    private static final float LABEL_BESIDE_ICON_GAP_DP = 6;
    private static final float LABEL_PADDING_DP = 8;

    // Colors of the buttons in the Reddit palettes.
    private static final int SELECTED_COLOR_DARK = 0xFFEEF1F3;
    private static final int SELECTED_COLOR_LIGHT = 0xFF181C1F;
    private static final int UNSELECTED_COLOR_DARK = 0xFF8BA2AD;
    private static final int UNSELECTED_COLOR_LIGHT = 0xFF5C6C74;

    private static final int DIVIDER_ALPHA = 0x1F;

    private static final float CARD_PADDING_DP = 10;
    private static final float CARD_GAP_DP = 8;
    private static final float CARD_CORNER_DP = 14;
    private static final float CARD_AVATAR_RADIUS_DP = 16;
    private static final float CARD_LINE_HEIGHT_DP = 8;
    private static final float CARD_LINE_SPACING_DP = 18;
    private static final float CARD_LINE_CORNER_DP = 4;
    /**
     * An avatar and three lines of text.
     */
    private static final int SHAPES_PER_CARD = 4;
    private static final int CARD_SHAPE_LIGHT = 0xEBFFFFFF;
    private static final int CARD_SHAPE_DARK = 0xCC0F172A;

    /**
     * Values of the settings the preview is drawn with.
     *
     * @param blurPx       Radius of the blur, or 0 if the glass is not frosted.
     * @param contentScale How much smaller the icons and labels are drawn.
     */
    private record Style(
            boolean glass,
            GlassLook look,
            float blurPx,
            int readabilityPercent,
            int refractionPercent,
            boolean roundEnds,
            float capsuleHeightPx,
            float rowHeightPx,
            int widthPercent,
            float liftPx,
            boolean showLabels,
            boolean selectedLabelOnly,
            boolean labelBesideIcon,
            boolean slidingSelection,
            boolean searchButton,
            boolean searchButtonAtStart,
            boolean glassDark,
            @ColorInt int pageColor,
            @ColorInt int selectedColor,
            @ColorInt int unselectedColor,
            float contentScale
    ) {
    }

    private static final class Tab {
        final String name;
        @Nullable
        final Drawable icon;
        @Nullable
        final Drawable selectedIcon;
        final RectF rect = new RectF();
        String label = "";
        /**
         * Label shortened to the width of the button.
         */
        String shownLabel = "";

        Tab(String name) {
            this.name = name;
            String iconName = getIconName(name);
            icon = loadIcon(iconName);
            // The app has no selected state for the Create button.
            selectedIcon = iconName == null || HideNavigationButtonsPatch.TAB_POST.equals(name)
                    ? icon
                    : loadIcon(iconName + "_fill");
        }
    }

    /**
     * Blurs the fake feed behind the glass shapes. The view itself does not use render nodes,
     * because they do not exist on Android 9.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private static final class FrostedGlass {
        private final RenderNode pageNode = new RenderNode("morphe_glass_preview_page");
        final Shape capsule = new Shape("morphe_glass_preview_capsule");
        final Shape button = new Shape("morphe_glass_preview_button");

        /**
         * @param changed If the fake feed is different from the recorded one.
         */
        void recordPage(GlassNavigationBarPreview preview, boolean changed) {
            // The display list can be discarded while the view is not drawn.
            if (!changed && pageNode.hasDisplayList()) {
                return;
            }

            final int width = (int) Math.ceil(preview.sceneWidth);
            final int height = (int) Math.ceil(preview.sceneHeight);
            pageNode.setPosition(0, 0, width, height);
            RecordingCanvas recording = pageNode.beginRecording(width, height);
            try {
                preview.drawPage(recording);
            } finally {
                pageNode.endRecording();
            }
        }

        final class Shape {
            private final RenderNode node;
            @Nullable
            private final GlassNavigationBarRefraction.Layer refraction;

            private float blurPx;
            private int readabilityPercent;
            private boolean dark;

            Shape(String name) {
                node = new RenderNode(name);
                refraction = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                        ? new GlassNavigationBarRefraction.Layer(name + "_refraction")
                        : null;
            }

            void draw(Canvas canvas, RectF rect, float radius, Style style) {
                int margin = (int) Math.ceil(style.blurPx);
                boolean refract = false;
                if (refraction != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                        && style.refractionPercent > 0) {
                    final float shift = GlassNavigationBarRefraction.getShiftPx(style.refractionPercent);
                    refraction.setShift(shift);
                    margin += (int) Math.ceil(shift);
                    refract = true;
                }

                final int left = (int) Math.floor(rect.left);
                final int top = (int) Math.floor(rect.top);
                RenderNodeUtils.recordArea(node, pageNode, left - margin, top - margin,
                        (int) Math.ceil(rect.right) - left + 2 * margin,
                        (int) Math.ceil(rect.bottom) - top + 2 * margin,
                        style.pageColor);

                // Android 12.0 can keep showing the old blurred content until the node gets a new effect.
                if (Build.VERSION.SDK_INT == Build.VERSION_CODES.S
                        || blurPx != style.blurPx
                        || readabilityPercent != style.readabilityPercent
                        || dark != style.glassDark) {
                    blurPx = style.blurPx;
                    readabilityPercent = style.readabilityPercent;
                    dark = style.glassDark;
                    node.setRenderEffect(GlassNavigationBarBlur.createRenderEffect(
                            blurPx, readabilityPercent, dark));
                }

                GlassNavigationBarBlur.drawBlurredArea(canvas, node, refract ? refraction : null, margin,
                        rect.left, rect.top, rect.width(), rect.height(), radius);
            }
        }
    }

    private final Paint cardPaint1 = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cardPaint2 = new Paint(Paint.ANTI_ALIAS_FLAG);
    /**
     * Used for everything that is filled with a plain color.
     */
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint missingIconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint labelPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint.FontMetrics fontMetrics = new Paint.FontMetrics();

    private final Path viewClipPath = new Path();
    private final RectF card1 = new RectF();
    private final RectF card2 = new RectF();
    private final RectF[] cardShapes = new RectF[2 * SHAPES_PER_CARD];
    private final RectF capsuleRect = new RectF();
    private final RectF searchButtonRect = new RectF();
    private final RectF pillRect = new RectF();

    @Nullable
    private final Drawable searchIcon = loadIcon("search");
    private final float density = ComposeUtils.getDensity();

    /**
     * Setting of a slider that is not saved yet, and its value.
     */
    @Nullable
    private IntegerSetting pendingSetting;
    private int pendingValue;

    /**
     * Tabs and shortcut names that are not saved yet, or null to use the saved ones.
     */
    @Nullable
    private List<String> pendingTabs;
    @Nullable
    private String pendingFavorite;
    @Nullable
    private String pendingCustomFeedName;

    /**
     * Null until the settings are read.
     */
    @Nullable
    private Style style;
    private boolean isRail;
    private final List<Tab> tabs = new ArrayList<>();
    private int selectedIndex = -1;

    /**
     * The bar is laid out in the size it has in the app, and is scaled to the view.
     */
    private float scale = 1;
    private float iconSizeDp = ICON_SIZE_DP;
    private float sceneWidth;
    private float sceneHeight;
    private float capsuleRadius;

    /**
     * Sides of the button the pill slides from, and the sides it was last drawn at.
     */
    private float fromLeft, fromRight, drawnLeft, drawnRight;
    private float fraction = 1;
    @Nullable
    private ValueAnimator pillAnimator;

    @Nullable
    private FrostedGlass frostedGlass;
    private boolean pageChanged = true;

    private float touchX;
    private float touchY;

    public GlassNavigationBarPreview(Context context) {
        super(context);
        setContentDescription(str("morphe_navigation_bar_preview"));
        setClickable(true);

        for (int i = 0; i < cardShapes.length; i++) {
            cardShapes[i] = new RectF();
        }
        missingIconPaint.setStyle(Paint.Style.STROKE);
        missingIconPaint.setStrokeWidth(2 * density);
        labelPaint.setTextAlign(Paint.Align.CENTER);
    }

    /**
     * @return If a patch that changes the look of the bar is included.
     */
    public static boolean isSupported() {
        return GlassNavigationBarPatch.isPatchIncluded()
                || HideNavigationButtonsPatch.isPatchIncluded()
                || HighContrastNavigationButtonsPatch.isPatchIncluded()
                || NavigationIconSizePatch.isPatchIncluded()
                || NavigationLabelSizePatch.isPatchIncluded();
    }

    /**
     * Shows the value of a slider that is not saved yet.
     */
    public void setPendingValue(IntegerSetting setting, int value) {
        pendingSetting = setting;
        pendingValue = value;
        refresh();
    }

    /**
     * Shows tabs that are not saved yet.
     *
     * @param favoriteSubreddit Subreddit of the Favorite shortcut, or null if none is chosen.
     * @param customFeedName    Name of the Custom feed shortcut feed, or null if none is chosen.
     */
    public void setTabs(List<String> names, @Nullable String favoriteSubreddit, @Nullable String customFeedName) {
        pendingTabs = names;
        pendingFavorite = favoriteSubreddit;
        pendingCustomFeedName = customFeedName;
        refresh();
    }

    /**
     * Reads the settings again.
     */
    public void refresh() {
        try {
            isRail = GlassNavigationBarPatch.isWideWindow();
            style = readStyle();
            labelPaint.setTextSize(TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP,
                    NavigationLabelSizePatch.DEFAULT_FONT_SIZE_SP * getLabelSizePercent() / 100,
                    getResources().getDisplayMetrics()));
            iconSizeDp = ICON_SIZE_DP * getIconSizePercent() / 100;
            updateTabs(style.searchButton);
            if (!style.slidingSelection) {
                stopPillAnimation();
            }

            updateLayout();
            if (getMeasuredHeight() != getPreviewHeight(getWidth())) {
                requestLayout();
            }
            invalidate();
        } catch (Exception ex) {
            Logger.printException(() -> "refresh failure", ex);
        }
    }

    private int getValue(IntegerSetting setting) {
        return getSettingValue(setting, pendingSetting, pendingValue);
    }

    private static int getSettingValue(IntegerSetting setting,
                                       @Nullable IntegerSetting pendingSetting,
                                       int pendingValue) {
        return SeekBarPreference.clampToRange(setting, setting == pendingSetting ? pendingValue : setting.get());
    }

    static GlassLook readGlassLook(boolean frosted,
                                   @Nullable IntegerSetting pendingSetting,
                                   int pendingValue) {
        return new GlassLook(
                Settings.GLASS_NAVIGATION_BAR_STRENGTH.get(),
                frosted,
                getSettingValue(Settings.GLASS_NAVIGATION_BAR_OPACITY, pendingSetting, pendingValue),
                getSettingValue(Settings.GLASS_NAVIGATION_BAR_SHINE, pendingSetting, pendingValue),
                getSettingValue(Settings.GLASS_NAVIGATION_BAR_GRAIN, pendingSetting, pendingValue));
    }

    private int getIconSizePercent() {
        return NavigationIconSizePatch.isPatchIncluded() ? getValue(Settings.NAVIGATION_ICON_SIZE) : 100;
    }

    private int getLabelSizePercent() {
        return NavigationLabelSizePatch.isPatchIncluded() ? getValue(Settings.NAVIGATION_LABEL_SIZE) : 100;
    }

    private Style readStyle() {
        final boolean glass = GlassNavigationBarPatch.isGlassBarConfigured();
        final boolean showLabels = !glass || Settings.GLASS_NAVIGATION_BAR_SHOW_LABELS.get();
        final boolean selectedLabelOnly = glass && showLabels
                && Settings.GLASS_NAVIGATION_BAR_LABELS_SELECTED_ONLY.get();
        final boolean labelBesideIcon = !isRail && selectedLabelOnly
                && GlassNavigationBarPatch.isLabelBesideIconSupported()
                && Settings.GLASS_NAVIGATION_BAR_LABEL_BESIDE_ICON.get();
        final boolean slidingSelection = !isRail && glass
                && GlassNavigationBarPatch.isLabelBesideIconSupported()
                && Settings.GLASS_NAVIGATION_BAR_SLIDING_SELECTION.get();
        final boolean searchButton = GlassNavigationBarPatch.isSearchButtonConfigured();

        final int blurPercent = getValue(Settings.GLASS_NAVIGATION_BAR_BLUR);
        final boolean frosted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && glass
                && Settings.GLASS_NAVIGATION_BAR_STYLE.get() == GlassStyle.FROSTED
                && blurPercent > 0;
        GlassLook look = readGlassLook(frosted, pendingSetting, pendingValue);

        final int heightPercent = getValue(Settings.GLASS_NAVIGATION_BAR_HEIGHT);
        final float rowHeightDp = glass
                ? GlassNavigationBarPatch.BAR_ROW_HEIGHT_DP
                        + GlassNavigationBarPatch.getBarRowExtraHeightDp(heightPercent)
                : NavigationIconSizePatch.getBarRowHeight(
                        NavigationLabelSizePatch.getBarRowHeight(
                                GlassNavigationBarPatch.BAR_ROW_HEIGHT_DP, getLabelSizePercent()),
                        getIconSizePercent());

        final boolean darkTheme = Utils.isDarkModeEnabled();
        final boolean glassDark = GlassNavigationBarPatch.isGlassDark(
                Settings.GLASS_NAVIGATION_BAR_COLOR.get(), darkTheme);
        int unselectedColor = darkTheme ? UNSELECTED_COLOR_DARK : UNSELECTED_COLOR_LIGHT;
        if (HighContrastNavigationButtonsPatch.isPatchIncluded()
                && Settings.HIGH_CONTRAST_NAVIGATION_BUTTONS.get()) {
            if (glass) {
                unselectedColor = glassDark ? Color.WHITE : Color.BLACK;
            } else {
                unselectedColor = toArgb(HighContrastNavigationButtonsPatch.getHighContrastColor(
                        Color.pack(unselectedColor)));
            }
        }

        return new Style(
                glass,
                look,
                frosted ? GlassNavigationBarBlur.getBlurRadiusPx(blurPercent) : 0,
                getValue(Settings.GLASS_NAVIGATION_BAR_READABILITY),
                getValue(Settings.GLASS_NAVIGATION_BAR_REFRACTION),
                Settings.GLASS_NAVIGATION_BAR_ROUND_ENDS.get(),
                GlassNavigationBarPatch.getBarCapsuleHeightPx(density, heightPercent),
                rowHeightDp * density,
                getValue(Settings.GLASS_NAVIGATION_BAR_WIDTH),
                glass ? getValue(Settings.GLASS_NAVIGATION_BAR_POSITION) * density : 0,
                showLabels,
                selectedLabelOnly,
                labelBesideIcon,
                slidingSelection,
                searchButton,
                Settings.GLASS_NAVIGATION_BAR_SEARCH_SIDE.get() == GlassSearchButtonSide.START,
                glassDark,
                RedditSettingsStyle.getBackgroundColor(),
                darkTheme ? SELECTED_COLOR_DARK : SELECTED_COLOR_LIGHT,
                unselectedColor,
                glass && !isRail
                        ? GlassNavigationBarPatch.getBarButtonContentScale(
                                showLabels, labelBesideIcon, heightPercent)
                        : 1
        );
    }

    @ColorInt
    private static int toArgb(long composeColor) {
        return (int) (composeColor >>> 32);
    }

    // region Tabs.

    private void updateTabs(boolean searchButton) {
        final boolean pending = pendingTabs != null;
        List<String> names = HideNavigationButtonsPatch.getConfiguredTabs(pendingTabs, searchButton);

        List<Tab> oldTabs = new ArrayList<>(tabs);
        String selectedName = selectedIndex >= 0 ? tabs.get(selectedIndex).name : null;
        String favorite = pending ? pendingFavorite : NavigationShortcuts.getFavoriteSubreddit();
        String customFeedName = pending ? pendingCustomFeedName : CustomFeedShortcut.getChosenName();
        Map<String, Integer> offeredTabs = HideNavigationButtonsPatch.getOfferedTabs();

        tabs.clear();
        for (String name : names) {
            Tab tab = findTab(oldTabs, name);
            if (tab == null) {
                tab = new Tab(name);
            }
            String label = NavigationShortcuts.getBarLabel(name, favorite, customFeedName);
            if (label == null) {
                Integer labelResId = offeredTabs.get(name);
                label = HideNavigationButtonsPatch.getTabLabel(
                        getContext(), name, labelResId == null ? 0 : labelResId);
            }
            tab.label = label;
            tabs.add(tab);
        }

        selectedIndex = names.indexOf(selectedName);
        if (selectedIndex < 0) {
            stopPillAnimation();
            selectedIndex = names.indexOf(HideNavigationButtonsPatch.TAB_HOME);
            if (selectedIndex < 0 && !names.isEmpty()) {
                selectedIndex = 0;
            }
        }
    }

    @Nullable
    private static Tab findTab(List<Tab> tabs, String name) {
        for (Tab tab : tabs) {
            if (tab.name.equals(name)) {
                return tab;
            }
        }
        return null;
    }

    @Nullable
    private static Drawable loadIcon(@Nullable String iconName) {
        Drawable icon = iconName == null ? null : ResourceUtils.getDrawable("icon_" + iconName);
        // Icons are tinted, and drawables of the same resource share their state.
        return icon == null ? null : icon.mutate();
    }

    /**
     * @return Name of the drawable of a tab, or null if the tab is unknown.
     */
    @Nullable
    private static String getIconName(String tabName) {
        return switch (tabName) {
            case HideNavigationButtonsPatch.TAB_HOME -> "home";
            case "Communities", "MyCommunities" -> "communities";
            case "Answers" -> "answers";
            case HideNavigationButtonsPatch.TAB_POST -> "add";
            case "Chat" -> "chat";
            case "Inbox", "UnifiedInbox" -> "notifications";
            case "Games" -> "play";
            case HideNavigationButtonsPatch.TAB_PROFILE -> "user";
            case HideNavigationButtonsPatch.TAB_SEARCH -> "search";
            default -> {
                // Some drawables have another name than the Compose icon.
                String iconName = NavigationShortcuts.getIconName(tabName);
                yield iconName == null ? null : switch (iconName) {
                    case "rslash" -> "community";
                    case "modqueue" -> "mod_queue";
                    case "customfeed" -> "custom_feed";
                    default -> iconName;
                };
            }
        };
    }

    // endregion

    // region Layout.

    private float getScreenWidthPx() {
        return getResources().getDisplayMetrics().widthPixels;
    }

    private int getPreviewHeight(int width) {
        return Math.round(isRail
                ? RAIL_VIEW_HEIGHT_DP * density
                : PHONE_HEIGHT_DP * density * width / getScreenWidthPx());
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        final int width = getDefaultSize((int) getScreenWidthPx(), widthMeasureSpec);
        setMeasuredDimension(width, resolveSize(getPreviewHeight(width), heightMeasureSpec));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        updateLayout();
    }

    private void updateLayout() {
        final int width = getWidth();
        final int height = getHeight();
        if (style == null || width <= 0 || height <= 0) {
            return;
        }

        if (isRail) {
            // The whole rail is shown, and the page fills the rest of the width.
            scale = Math.min(1, height / getRailHeight());
            sceneWidth = width / scale;
            sceneHeight = height / scale;
        } else {
            sceneWidth = getScreenWidthPx();
            sceneHeight = PHONE_HEIGHT_DP * density;
            scale = width / sceneWidth;
        }

        viewClipPath.rewind();
        viewClipPath.addRoundRect(0, 0, width, height,
                VIEW_CORNER_DP * density, VIEW_CORNER_DP * density, Path.Direction.CW);
        layoutFeed();
        layoutBar();
        pageChanged = true;
    }

    private void layoutBar() {
        searchButtonRect.setEmpty();
        if (isRail) {
            layoutRail();
        } else if (style.glass) {
            layoutGlassBar();
        } else {
            layoutPlainBar();
        }

        if (ViewDirection.isRightToLeft(this)) {
            mirror(capsuleRect);
            mirror(searchButtonRect);
            for (Tab tab : tabs) {
                mirror(tab.rect);
            }
        }
        shortenLabels();
    }

    private void mirror(RectF rect) {
        if (!rect.isEmpty()) {
            rect.set(sceneWidth - rect.right, rect.top, sceneWidth - rect.left, rect.bottom);
        }
    }

    /**
     * @return If the round search button is shown, which it is not while Search is a tab.
     */
    private boolean isSearchButtonShown() {
        return style.searchButton && findTab(tabs, HideNavigationButtonsPatch.TAB_SEARCH) == null;
    }

    private void layoutPlainBar() {
        final float bottom = sceneHeight - PHONE_BOTTOM_MARGIN_DP * density;
        final float top = bottom - style.rowHeightPx;
        capsuleRect.set(0, top, sceneWidth, sceneHeight);
        capsuleRadius = 0;
        layoutTabs(0, top, sceneWidth, bottom);
    }

    private void layoutGlassBar() {
        final float side = GlassNavigationBarPatch.getCapsuleSidePx(sceneWidth, density, style.widthPercent);
        final float rowTop = sceneHeight - PHONE_BOTTOM_MARGIN_DP * density - style.liftPx - style.rowHeightPx;
        final float top = rowTop + (style.rowHeightPx - style.capsuleHeightPx) / 2;
        final float height = GlassNavigationBarPatch.getDrawnCapsuleHeightPx(
                style.capsuleHeightPx, style.rowHeightPx, style.liftPx,
                Boolean.TRUE.equals(GlassNavigationBarPatch.isThreeButtonNavigationMode()));
        final float bottom = top + height;

        float left = side;
        float right = sceneWidth - side;
        if (isSearchButtonShown()) {
            final float buttonSpace = GlassNavigationBarPatch.getSearchButtonSpacePx(height, density);
            if (style.searchButtonAtStart) {
                searchButtonRect.set(left, top, left + height, bottom);
                left += buttonSpace;
            } else {
                searchButtonRect.set(right - height, top, right, bottom);
                right -= buttonSpace;
            }
        }

        capsuleRect.set(left, top, right, bottom);
        capsuleRadius = GlassNavigationBarPatch.getCapsuleRadius(right - left, height, density, style.roundEnds);
        layoutTabs(left, top, right, bottom);
    }

    private void layoutTabs(float left, float top, float right, float bottom) {
        // A label beside the icon makes the selected button twice as wide.
        final int wideIndex = style.labelBesideIcon && tabs.size() > 1 ? selectedIndex : -1;
        final float width = (right - left) / (wideIndex < 0 ? tabs.size() : tabs.size() + 1);
        float x = left;
        for (int i = 0, count = tabs.size(); i < count; i++) {
            final float tabWidth = i == wideIndex ? 2 * width : width;
            tabs.get(i).rect.set(x, top, x + tabWidth, bottom);
            x += tabWidth;
        }
    }

    private float getRailWidth() {
        final float width = GlassNavigationBarPatch.getRailWidthPx();
        return width > 0 ? width : RAIL_DEFAULT_WIDTH_DP * density;
    }

    private float getRailButtonWidth() {
        return getRailWidth() - 2 * GlassNavigationBarPatch.RAIL_GAP_DP * density;
    }

    private float getRailButtonsHeight() {
        final int count = tabs.size();
        return (count * RAIL_TAB_HEIGHT_DP + (count + 1) * GlassNavigationBarPatch.RAIL_GAP_DP) * density;
    }

    private float getRailHeight() {
        final float margin = GlassNavigationBarSearchButton.RAIL_BOTTOM_MARGIN;
        return RAIL_TOP_MARGIN_DP * density + getRailButtonsHeight() + margin
                + (isSearchButtonShown() ? getRailButtonWidth() + margin : 0);
    }

    private void layoutRail() {
        final float gap = GlassNavigationBarPatch.RAIL_GAP_DP * density;
        final float width = getRailButtonWidth();
        final float right = gap + width;
        final float top = RAIL_TOP_MARGIN_DP * density;

        if (style.glass) {
            float railBottom = sceneHeight;
            if (isSearchButtonShown()) {
                final float buttonBottom = sceneHeight - GlassNavigationBarSearchButton.RAIL_BOTTOM_MARGIN;
                searchButtonRect.set(gap, buttonBottom - width, right, buttonBottom);
                railBottom = searchButtonRect.top - gap;
            }
            if (GlassNavigationBarPatch.isRailCenteredInWindow()) {
                capsuleRect.set(gap, top, right, top + getRailButtonsHeight());
            } else {
                capsuleRect.set(gap, 0, right, railBottom);
            }
            capsuleRadius = GlassNavigationBarPatch.getCapsuleRadius(
                    capsuleRect.width(), capsuleRect.height(), density, style.roundEnds);
        } else {
            capsuleRect.set(0, 0, getRailWidth(), sceneHeight);
            capsuleRadius = 0;
        }

        final float tabHeight = RAIL_TAB_HEIGHT_DP * density;
        float y = top + gap;
        for (Tab tab : tabs) {
            tab.rect.set(gap, y, right, y + tabHeight);
            y += tabHeight + gap;
        }
    }

    private void shortenLabels() {
        for (int i = 0, count = tabs.size(); i < count; i++) {
            Tab tab = tabs.get(i);
            final boolean selected = i == selectedIndex;
            if (!style.showLabels || (style.selectedLabelOnly && !selected)) {
                tab.shownLabel = "";
                continue;
            }

            float width = tab.rect.width() - LABEL_PADDING_DP * density;
            if (style.labelBesideIcon) {
                width -= (iconSizeDp + LABEL_BESIDE_ICON_GAP_DP) * density;
            }
            labelPaint.setTypeface(getLabelTypeface(selected));
            tab.shownLabel = TextUtils.ellipsize(
                    tab.label, labelPaint, Math.max(0, width), TextUtils.TruncateAt.END).toString();
        }
    }

    private static Typeface getLabelTypeface(boolean selected) {
        return selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT;
    }

    private void layoutFeed() {
        final float padding = CARD_PADDING_DP * density;
        final float halfGap = CARD_GAP_DP * density / 2;
        // The end of the cards is below the view.
        final float bottom = sceneHeight + CARD_CORNER_DP * density;
        if (isRail) {
            card1.set(padding, padding, sceneWidth - padding, sceneHeight / 2 - halfGap);
            card2.set(padding, sceneHeight / 2 + halfGap, sceneWidth - padding, bottom);
        } else {
            card1.set(padding, padding, sceneWidth / 2 - halfGap, bottom);
            card2.set(sceneWidth / 2 + halfGap, padding, sceneWidth - padding, bottom);
        }

        cardPaint1.setShader(createCardGradient(card1, 0xFF1D4ED8, 0xFF06B6D4));
        cardPaint2.setShader(createCardGradient(card2, 0xFFE11D48, 0xFFF97316));
        layoutCardShapes(card1, 0);
        layoutCardShapes(card2, SHAPES_PER_CARD);
    }

    private static Shader createCardGradient(RectF card, int startColor, int endColor) {
        return new LinearGradient(card.left, card.top, card.right, card.bottom,
                startColor, endColor, Shader.TileMode.CLAMP);
    }

    private void layoutCardShapes(RectF card, int firstShape) {
        final float radius = CARD_AVATAR_RADIUS_DP * density;
        final float centerX = card.left + 30 * density;
        // The bar covers the bottom of the cards.
        final float centerY = isRail ? card.centerY() : card.bottom - 56 * density;
        cardShapes[firstShape].set(centerX - radius, centerY - radius, centerX + radius, centerY + radius);

        final float left = card.left + 14 * density;
        final float lineLeft = centerX + radius + 10 * density;
        final float lineTop = centerY - (isRail ? 22 : 14) * density;
        layoutCardLine(card, firstShape + 1, lineLeft, lineTop, 110);
        layoutCardLine(card, firstShape + 2, left, lineTop + CARD_LINE_SPACING_DP * density, 126);
        layoutCardLine(card, firstShape + 3, left, lineTop + 2 * CARD_LINE_SPACING_DP * density, 96);

        if (isRail && ViewDirection.isRightToLeft(this)) {
            for (int i = 0; i < SHAPES_PER_CARD; i++) {
                mirror(cardShapes[firstShape + i]);
            }
        }
    }

    private void layoutCardLine(RectF card, int shape, float left, float top, float maxWidthDp) {
        cardShapes[shape].set(left, top,
                Math.min(card.right - 14 * density, left + maxWidthDp * density),
                top + CARD_LINE_HEIGHT_DP * density);
    }

    // endregion

    // region Drawing.

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        if (style == null) {
            return;
        }

        final int saveCount = canvas.save();
        try {
            canvas.clipPath(viewClipPath);
            canvas.scale(scale, scale);

            drawPage(canvas);
            if (style.glass) {
                drawGlass(canvas);
                drawPill(canvas);
            } else {
                drawPlainBar(canvas);
            }
            drawTabs(canvas);
        } catch (Exception ex) {
            Logger.printException(() -> "onDraw failure", ex);
        } finally {
            canvas.restoreToCount(saveCount);
        }
    }

    private void drawPage(Canvas canvas) {
        fillPaint.setColor(style.pageColor);
        canvas.drawRect(0, 0, sceneWidth, sceneHeight, fillPaint);

        final float cardRadius = CARD_CORNER_DP * density;
        canvas.drawRoundRect(card1, cardRadius, cardRadius, cardPaint1);
        canvas.drawRoundRect(card2, cardRadius, cardRadius, cardPaint2);

        final float lineRadius = CARD_LINE_CORNER_DP * density;
        for (int i = 0; i < cardShapes.length; i++) {
            final int shape = i % SHAPES_PER_CARD;
            // The middle line has the other color, so the glass is seen over light and dark content.
            fillPaint.setColor((i < SHAPES_PER_CARD) == (shape != 2) ? CARD_SHAPE_LIGHT : CARD_SHAPE_DARK);
            if (shape == 0) {
                AvatarShapePatch.drawPreviewAvatar(canvas, cardShapes[i], fillPaint);
            } else {
                canvas.drawRoundRect(cardShapes[i], lineRadius, lineRadius, fillPaint);
            }
        }
    }

    private void drawGlass(Canvas canvas) {
        final boolean frosted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && style.look.frosted() && canvas.isHardwareAccelerated();
        if (frosted) {
            if (frostedGlass == null) {
                frostedGlass = new FrostedGlass();
            }
            frostedGlass.recordPage(this, pageChanged);
            pageChanged = false;
        }

        GlassNavigationBarEdge.drawShadow(canvas, capsuleRect.left, capsuleRect.top,
                capsuleRect.width(), capsuleRect.height(), capsuleRadius, style.look.strength());
        if (frosted) {
            frostedGlass.capsule.draw(canvas, capsuleRect, capsuleRadius, style);
        }
        fillPaint.setColor(toArgb(GlassNavigationBarPatch.getGlassColor(style.glassDark, style.look)));
        canvas.drawRoundRect(capsuleRect, capsuleRadius, capsuleRadius, fillPaint);
        GlassNavigationBarEdge.drawEdges(canvas, capsuleRect.left, capsuleRect.top,
                capsuleRect.width(), capsuleRect.height(), capsuleRadius, style.glassDark, style.look);

        if (!searchButtonRect.isEmpty()) {
            final float size = searchButtonRect.height();
            GlassNavigationBarEdge.drawShadow(canvas, searchButtonRect.left, searchButtonRect.top,
                    size, size, size / 2, style.look.strength());
            if (frosted) {
                frostedGlass.button.draw(canvas, searchButtonRect, size / 2, style);
            }
            canvas.save();
            canvas.translate(searchButtonRect.left, searchButtonRect.top);
            GlassNavigationBarSearchButton.drawButtonFace(
                    canvas, size, style.glassDark, style.look, fillPaint, searchIcon,
                    Math.round(iconSizeDp * density));
            canvas.restore();
        }
    }

    private void drawPlainBar(Canvas canvas) {
        fillPaint.setColor(style.pageColor);
        canvas.drawRect(capsuleRect, fillPaint);
        if (!isRail) {
            fillPaint.setColor(Utils.withAlpha(style.selectedColor, DIVIDER_ALPHA));
            canvas.drawRect(0, capsuleRect.top, sceneWidth, capsuleRect.top + 1, fillPaint);
        }
    }

    private void drawPill(Canvas canvas) {
        if (selectedIndex < 0) {
            return;
        }

        pillRect.set(tabs.get(selectedIndex).rect);
        if (fraction < 1) {
            pillRect.left = fromLeft + (pillRect.left - fromLeft) * fraction;
            pillRect.right = fromRight + (pillRect.right - fromRight) * fraction;
        }
        drawnLeft = pillRect.left;
        drawnRight = pillRect.right;

        final float inset = GlassNavigationBarPatch.BAR_PILL_INSET_DP * density;
        pillRect.inset(inset, inset);
        if (pillRect.isEmpty()) {
            return;
        }
        final float radius = GlassNavigationBarPatch.getPillRadius(
                pillRect.width(), pillRect.height(), density, style.roundEnds);
        fillPaint.setColor(toArgb(GlassNavigationBarPatch.getPillColor(style.glassDark)));
        canvas.drawRoundRect(pillRect, radius, radius, fillPaint);
    }

    private void drawTabs(Canvas canvas) {
        final float iconSize = iconSizeDp * density;
        for (int i = 0, count = tabs.size(); i < count; i++) {
            Tab tab = tabs.get(i);
            final boolean selected = i == selectedIndex;
            final float centerX = tab.rect.centerX();
            final float centerY = tab.rect.centerY();
            float iconX = centerX;
            float iconY = centerY;
            float labelX = centerX;
            float labelY = centerY;

            labelPaint.setTypeface(getLabelTypeface(selected));
            if (!tab.shownLabel.isEmpty()) {
                if (style.labelBesideIcon) {
                    final float gap = LABEL_BESIDE_ICON_GAP_DP * density;
                    final float labelWidth = labelPaint.measureText(tab.shownLabel);
                    final float direction = ViewDirection.isRightToLeft(this) ? -1 : 1;
                    iconX -= direction * (gap + labelWidth) / 2;
                    labelX += direction * (gap + iconSize) / 2;
                } else {
                    final float iconGrowth = (iconSizeDp - ICON_SIZE_DP) / 2;
                    iconY -= (ICON_ABOVE_LABEL_OFFSET_DP + iconGrowth) * density;
                    labelY += (LABEL_BELOW_ICON_OFFSET_DP + iconGrowth) * density;
                }
            }

            final int color = selected ? style.selectedColor : style.unselectedColor;
            canvas.save();
            canvas.scale(style.contentScale, style.contentScale, centerX, centerY);
            drawIcon(canvas, selected ? tab.selectedIcon : tab.icon,
                    iconX - iconSize / 2, iconY - iconSize / 2, iconSize, color);
            labelPaint.setColor(color);
            labelPaint.getFontMetrics(fontMetrics);
            canvas.drawText(tab.shownLabel, labelX,
                    labelY - (fontMetrics.ascent + fontMetrics.descent) / 2, labelPaint);
            canvas.restore();
        }
    }

    private void drawIcon(Canvas canvas, @Nullable Drawable icon, float left, float top, float size,
                          @ColorInt int color) {
        if (icon == null) {
            // Unknown tab.
            final float inset = 3 * density;
            final float radius = 4 * density;
            missingIconPaint.setColor(color);
            canvas.drawRoundRect(left + inset, top + inset, left + size - inset, top + size - inset,
                    radius, radius, missingIconPaint);
            return;
        }

        icon.setBounds(Math.round(left), Math.round(top), Math.round(left + size), Math.round(top + size));
        icon.setTint(color);
        icon.draw(canvas);
    }

    // endregion

    // region Selection.

    // The click itself is handled by the super class.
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
            selectTabAt(touchX / scale, touchY / scale);
        } catch (Exception ex) {
            Logger.printException(() -> "performClick failure", ex);
        }
        return super.performClick();
    }

    /**
     * Moves the selection like a tap on the bar does, but opens nothing.
     */
    private void selectTabAt(float x, float y) {
        for (int i = 0, count = tabs.size(); i < count; i++) {
            Tab tab = tabs.get(i);
            if (!tab.rect.contains(x, y)) {
                continue;
            }
            // The Create button opens the post composer and is never selected.
            if (i == selectedIndex || HideNavigationButtonsPatch.TAB_POST.equals(tab.name)) {
                return;
            }

            selectedIndex = i;
            layoutBar();
            if (style.slidingSelection && drawnRight > drawnLeft && ValueAnimator.areAnimatorsEnabled()) {
                fromLeft = drawnLeft;
                fromRight = drawnRight;
                fraction = 0;
                getPillAnimator().start();
            }
            invalidate();
            return;
        }
    }

    private ValueAnimator getPillAnimator() {
        if (pillAnimator == null) {
            pillAnimator = ValueAnimator.ofFloat(0, 1);
            pillAnimator.setDuration(GlassNavigationBarSlidingPill.ANIMATION_DURATION_MS);
            pillAnimator.setInterpolator(GlassNavigationBarSlidingPill.INTERPOLATOR);
            pillAnimator.addUpdateListener(animation -> {
                fraction = animation.getAnimatedFraction();
                invalidate();
            });
        }
        return pillAnimator;
    }

    private void stopPillAnimation() {
        if (pillAnimator != null) {
            pillAnimator.cancel();
        }
        fraction = 1;
    }

    @Override
    protected void onDetachedFromWindow() {
        stopPillAnimation();
        super.onDetachedFromWindow();
    }

    // endregion
}
