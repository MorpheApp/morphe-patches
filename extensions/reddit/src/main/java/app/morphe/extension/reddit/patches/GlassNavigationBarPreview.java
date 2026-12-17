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
import android.graphics.RenderEffect;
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
import android.view.ViewConfiguration;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.reddit.patches.GlassNavigationBarPatch.GlassColor;
import app.morphe.extension.reddit.patches.GlassNavigationBarPatch.GlassSearchButtonSide;
import app.morphe.extension.reddit.patches.GlassNavigationBarPatch.GlassStrength;
import app.morphe.extension.reddit.patches.GlassNavigationBarPatch.GlassStyle;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.settings.preference.RedditSettingsStyle;
import app.morphe.extension.reddit.utils.ComposeUtils;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.IntegerSetting;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.shared.settings.preference.SeekBarPreference.SeekBarConfig;
import app.morphe.extension.shared.ui.ViewDirection;

/**
 * Live preview of the bottom navigation bar or tablet side rail for settings and editors.
 */
@SuppressWarnings("unused")
public final class GlassNavigationBarPreview extends View {

    private static final float VIEW_CORNER_DP = 16f;
    private static final float PHONE_VIRTUAL_HEIGHT_DP = 140f;
    private static final float PHONE_BOTTOM_MARGIN_DP = 12f;
    private static final float TABLET_MEASURED_HEIGHT_DP = 220f;
    private static final float TABLET_DEFAULT_RAIL_WIDTH_DP = 96f;
    private static final float TABLET_RAIL_GAP_DP = 12f;
    private static final float TABLET_TAB_HEIGHT_DP = 64f;
    private static final float TABLET_OUTER_GAP_DP = 16f;
    private static final float ICON_SIZE_DP = 24f;
    private static final float LABEL_BELOW_ICON_OFFSET_DP = 9f;
    private static final float LABEL_BELOW_TEXT_OFFSET_DP = 12f;
    private static final float LABEL_INLINE_GAP_DP = 6f;
    private static final float LABEL_HORIZONTAL_PAD_DP = 8f;
    private static final float BASE_LABEL_SP = 10f;
    private static final float MAX_BLUR_RADIUS_DP = 32f;
    private static final float HIGH_CONTRAST_DARK_MIN_LUMINANCE = 0.179f;
    private static final float DIVIDER_ALPHA = 0.12f;

    private record StyleSnapshot(
            boolean glassOn,
            GlassStrength strength,
            boolean frosted,
            float blurPx,
            int readabilityPct,
            int refractionPct,
            int shinePct,
            int grainPct,
            int opacityPct,
            boolean roundEnds,
            int heightPct,
            int widthPct,
            int positionDp,
            boolean showLabels,
            boolean selectedLabelOnly,
            boolean inlineLabel,
            boolean slidingSelection,
            boolean searchButtonEnabled,
            boolean searchAtStart,
            boolean themeDark,
            boolean glassDark,
            boolean highContrast,
            int labelSizePct,
            int pageColor,
            float contentScale
    ) {
    }

    private static final class TabItem {
        final String name;
        String label;
        @Nullable
        final Drawable outlineIcon;
        @Nullable
        final Drawable fillIcon;
        final RectF rect = new RectF();
        String ellipsizedLabel = "";
        Typeface labelTypeface = Typeface.DEFAULT;

        TabItem(String name, String label, @Nullable Drawable outlineIcon, @Nullable Drawable fillIcon) {
            this.name = name;
            this.label = label;
            this.outlineIcon = outlineIcon;
            this.fillIcon = fillIcon;
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private static final class RefractionHelper {
        static Object create(String name) {
            return GlassNavigationBarRefraction.Layer.create(name, 0f, 0);
        }
    }

    // Isolated so Android 8-11 never resolve RenderNode/GlassNavigationBarBlur.
    @RequiresApi(Build.VERSION_CODES.S)
    private static final class BlurState {
        final RenderNode sourceNode = new RenderNode("morphe_glass_preview_source");
        final RenderNode capsuleNode = new RenderNode("morphe_glass_preview_capsule");
        final RenderNode buttonNode = new RenderNode("morphe_glass_preview_button");
        @Nullable
        final Object capsuleRefraction;
        @Nullable
        final Object buttonRefraction;
        int sourceWidth;
        int sourceHeight;
        @Nullable
        RenderEffect cachedEffect;
        float cachedBlurPx = -1f;
        int cachedReadabilityPct = -1;
        boolean cachedGlassDark;
        @Nullable
        RenderEffect appliedCapsuleEffect;
        @Nullable
        RenderEffect appliedButtonEffect;

        BlurState() {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                capsuleRefraction = RefractionHelper.create("morphe_glass_preview_capsule_refraction");
                buttonRefraction = RefractionHelper.create("morphe_glass_preview_button_refraction");
            } else {
                capsuleRefraction = null;
                buttonRefraction = null;
            }
        }

        private RenderEffect getOrCreateEffect(StyleSnapshot s) {
            if (cachedEffect == null
                    || cachedBlurPx != s.blurPx
                    || cachedReadabilityPct != s.readabilityPct
                    || cachedGlassDark != s.glassDark) {
                cachedEffect = GlassNavigationBarBlur.createRenderEffect(
                        s.blurPx, s.readabilityPct, s.glassDark);
                cachedBlurPx = s.blurPx;
                cachedReadabilityPct = s.readabilityPct;
                cachedGlassDark = s.glassDark;
            }
            return cachedEffect;
        }

        void ensureSource(GlassNavigationBarPreview view, float virtualWidth, float virtualHeight,
                          boolean sourceDirty) {
            final int sw = (int) Math.ceil(virtualWidth);
            final int sh = (int) Math.ceil(virtualHeight);
            if (sw <= 0 || sh <= 0) {
                return;
            }
            if (!sourceDirty && sourceWidth == sw && sourceHeight == sh && sourceNode.hasDisplayList()) {
                return;
            }
            sourceNode.setPosition(0, 0, sw, sh);
            RecordingCanvas rec = sourceNode.beginRecording(sw, sh);
            try {
                view.drawPageAndFeed(rec);
            } finally {
                sourceNode.endRecording();
            }
            sourceWidth = sw;
            sourceHeight = sh;
        }

        void drawCapsuleBlur(Canvas canvas, RectF rect, float radius, StyleSnapshot s) {
            if (!sourceNode.hasDisplayList()) {
                return;
            }
            RenderEffect effect = getOrCreateEffect(s);
            final boolean effectChanged = appliedCapsuleEffect != effect;
            appliedCapsuleEffect = effect;
            GlassNavigationBarBlur.drawBlur(
                    canvas, capsuleNode, sourceNode,
                    rect.left, rect.top, rect.width(), rect.height(), radius,
                    s.pageColor, s.blurPx, effect, effectChanged,
                    s.refractionPct, capsuleRefraction);
        }

        void drawButtonBlur(Canvas canvas, RectF rect, float radius, StyleSnapshot s) {
            if (!sourceNode.hasDisplayList()) {
                return;
            }
            RenderEffect effect = getOrCreateEffect(s);
            final boolean effectChanged = appliedButtonEffect != effect;
            appliedButtonEffect = effect;
            GlassNavigationBarBlur.drawBlur(
                    canvas, buttonNode, sourceNode,
                    rect.left, rect.top, rect.width(), rect.height(), radius,
                    s.pageColor, s.blurPx, effect, effectChanged,
                    s.refractionPct, buttonRefraction);
        }
    }

    private final Paint pagePaint = new Paint();
    private final Paint card1Paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint card2Paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint decorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint capsulePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dividerPaint = new Paint();
    private final Paint pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fallbackIconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint labelPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint.FontMetrics fontMetrics = new Paint.FontMetrics();

    private final Path viewClipPath = new Path();
    private final RectF capsuleRect = new RectF();
    private final RectF searchButtonRect = new RectF();
    private final RectF pillRect = new RectF();
    private final RectF card1Rect = new RectF();
    private final RectF card2Rect = new RectF();
    private final RectF lastCard1GradientRect = new RectF();
    private final RectF lastCard2GradientRect = new RectF();
    private final RectF[] decorRects = new RectF[8];
    private final int[] decorColors = new int[8];
    private final RectF tempRect = new RectF();

    private final Map<IntegerSetting, Integer> overrides = new HashMap<>();
    private final List<TabItem> tabs = new ArrayList<>();
    private final float touchSlop;
    @Nullable
    private final Drawable searchIcon;

    @Nullable
    private List<String> customTabs;
    private boolean hasLabelOverrides;
    @Nullable
    private String favoriteOverride;
    @Nullable
    private String customFeedOverride;
    @Nullable
    private String selectedTab;
    private int selectedIndex = -1;

    private StyleSnapshot style;
    private float density = 1f;
    private boolean isTablet;
    private boolean searchInBar;
    private boolean hasSearchButton;
    private float labelTextSizePx;
    private int selectedColor;
    private int unselectedColor;
    private float capsuleRadius;

    private float minVirtualHeight;
    private float virtualWidth;
    private float virtualHeight;
    private float scale = 1f;
    private int desiredHeight;

    @Nullable
    private ValueAnimator pillAnimator;
    private float animFraction = 1f;
    private float fromPillLeft;
    private float fromPillRight;
    private float drawnPillLeft;
    private float drawnPillRight;

    @Nullable
    private Object blurState;
    private boolean sourceDirty = true;

    private float downX;
    private float downY;
    private boolean trackingTap;

    public GlassNavigationBarPreview(Context context) {
        super(context);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        for (int i = 0; i < decorRects.length; i++) {
            decorRects[i] = new RectF();
        }
        searchIcon = GlassNavigationBarSearchButton.loadIcon(context);
        setContentDescription(str("morphe_navigation_bar_preview"));
        setClickable(true);
        setFocusable(true);

        pagePaint.setStyle(Paint.Style.FILL);
        card1Paint.setStyle(Paint.Style.FILL);
        card2Paint.setStyle(Paint.Style.FILL);
        decorPaint.setStyle(Paint.Style.FILL);
        capsulePaint.setStyle(Paint.Style.FILL);
        dividerPaint.setStyle(Paint.Style.FILL);
        pillPaint.setStyle(Paint.Style.FILL);

        fallbackIconPaint.setStyle(Paint.Style.STROKE);
        fallbackIconPaint.setStrokeCap(Paint.Cap.ROUND);

        labelPaint.setTextAlign(Paint.Align.CENTER);

        loadState();
    }

    public static boolean isSupported() {
        return GlassNavigationBarPatch.isPatchIncluded()
                || HideNavigationButtonsPatch.isPatchIncluded()
                || HighContrastNavigationButtonsPatch.isPatchIncluded()
                || NavigationLabelSizePatch.isPatchIncluded();
    }

    public void setTabs(@Nullable List<String> names) {
        customTabs = names != null ? new ArrayList<>(names) : null;
        refresh();
    }

    public void setLabelOverrides(@Nullable String favorite, @Nullable String customFeedName) {
        hasLabelOverrides = true;
        favoriteOverride = favorite;
        customFeedOverride = customFeedName;
    }

    public void setOverride(IntegerSetting setting, int value) {
        overrides.put(setting, value);
    }

    public void refresh() {
        try {
            final int prevMeasuredHeight = getMeasuredHeight();
            loadState();
            final int width = getWidth();
            if (width > 0) {
                updateGeometry(width, getHeight());
                if (desiredHeight != prevMeasuredHeight) {
                    requestLayout();
                }
            } else {
                requestLayout();
            }
            sourceDirty = true;
            invalidate();
        } catch (Exception ex) {
            Logger.printException(() -> "refresh failure", ex);
        }
    }

    private int getInt(IntegerSetting setting) {
        Integer override = overrides.get(setting);
        if (override != null) {
            SeekBarConfig config = SeekBarPreference.configFor(setting);
            return config != null ? Utils.clamp(override, config.min(), config.max()) : override;
        }
        return SeekBarPreference.clampToRange(setting);
    }

    private void loadState() {
        try {
            density = ComposeUtils.getDensity();
            isTablet = GlassNavigationBarPatch.isWideWindow();

            final boolean glassOn = GlassNavigationBarPatch.isPatchIncluded()
                    && Settings.GLASS_NAVIGATION_BAR.get();
            final GlassColor colorMode = Settings.GLASS_NAVIGATION_BAR_COLOR.get();
            final GlassStyle glassStyle = Settings.GLASS_NAVIGATION_BAR_STYLE.get();
            final GlassStrength strength = glassOn
                    ? Settings.GLASS_NAVIGATION_BAR_STRENGTH.get()
                    : GlassStrength.CLEAR;
            final int blurPct = getInt(Settings.GLASS_NAVIGATION_BAR_BLUR);
            final int readabilityPct = getInt(Settings.GLASS_NAVIGATION_BAR_READABILITY);
            final int refractionPct = getInt(Settings.GLASS_NAVIGATION_BAR_REFRACTION);
            final int shinePct = glassOn ? getInt(Settings.GLASS_NAVIGATION_BAR_SHINE) : 0;
            final int grainPct = glassOn ? getInt(Settings.GLASS_NAVIGATION_BAR_GRAIN) : 0;
            final int opacityPct = getInt(Settings.GLASS_NAVIGATION_BAR_OPACITY);
            final boolean roundEnds = Settings.GLASS_NAVIGATION_BAR_ROUND_ENDS.get();
            final int heightPct = getInt(Settings.GLASS_NAVIGATION_BAR_HEIGHT);
            final int widthPct = getInt(Settings.GLASS_NAVIGATION_BAR_WIDTH);
            final int positionDp = glassOn ? getInt(Settings.GLASS_NAVIGATION_BAR_POSITION) : 0;

            final boolean showLabels = !glassOn || Settings.GLASS_NAVIGATION_BAR_SHOW_LABELS.get();
            final boolean selectedLabelOnly = glassOn && showLabels
                    && Settings.GLASS_NAVIGATION_BAR_LABELS_SELECTED_ONLY.get();
            final boolean inlineLabel = !isTablet && selectedLabelOnly
                    && GlassNavigationBarPatch.isLabelBesideIconSupported()
                    && Settings.GLASS_NAVIGATION_BAR_LABEL_BESIDE_ICON.get();
            final boolean slidingSelection = glassOn && !isTablet
                    && GlassNavigationBarPatch.isLabelBesideIconSupported()
                    && Settings.GLASS_NAVIGATION_BAR_SLIDING_SELECTION.get();
            final boolean searchButtonEnabled = glassOn
                    && GlassNavigationBarPatch.isSearchButtonSupported()
                    && Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON.get();
            final boolean searchAtStart =
                    Settings.GLASS_NAVIGATION_BAR_SEARCH_SIDE.get() == GlassSearchButtonSide.START;

            final boolean frosted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    && glassOn && glassStyle == GlassStyle.FROSTED && blurPct > 0;
            final float blurPx = frosted ? blurPct * MAX_BLUR_RADIUS_DP * density / 100f : 0f;

            final boolean themeDark = Utils.isDarkModeEnabled();
            final boolean glassDark = GlassNavigationBarPatch.isGlassDark(colorMode, themeDark);
            final boolean highContrast = HighContrastNavigationButtonsPatch.isPatchIncluded()
                    && Settings.HIGH_CONTRAST_NAVIGATION_BUTTONS.get();
            final int labelSizePct = NavigationLabelSizePatch.isPatchIncluded()
                    ? getInt(Settings.NAVIGATION_LABEL_SIZE)
                    : 100;
            final int pageColor = RedditSettingsStyle.getBackgroundColor();
            final float contentScale = glassOn && !isTablet
                    ? GlassNavigationBarPatch.getBarButtonContentScale(showLabels, inlineLabel, heightPct)
                    : 1f;

            style = new StyleSnapshot(
                    glassOn, strength, frosted, blurPx, readabilityPct, refractionPct,
                    shinePct, grainPct, opacityPct, roundEnds, heightPct, widthPct, positionDp,
                    showLabels, selectedLabelOnly, inlineLabel, slidingSelection,
                    searchButtonEnabled, searchAtStart, themeDark, glassDark, highContrast,
                    labelSizePct, pageColor, contentScale);

            labelTextSizePx = TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP,
                    BASE_LABEL_SP * labelSizePct / 100f,
                    getResources().getDisplayMetrics());

            pagePaint.setColor(pageColor);
            selectedColor = dynamicColor(themeDark ? 0xFFEEF1F3 : 0xFF181C1F);
            final int baseUnselected = dynamicColor(themeDark ? 0xFF8BA2AD : 0xFF5C6C74);
            if (highContrast) {
                final boolean hcDark = glassOn
                        ? glassDark
                        : Color.luminance(baseUnselected) > HIGH_CONTRAST_DARK_MIN_LUMINANCE;
                unselectedColor = hcDark ? Color.WHITE : Color.BLACK;
            } else {
                unselectedColor = baseUnselected;
            }

            fallbackIconPaint.setStrokeWidth(2f * density);

            loadTabs(searchButtonEnabled);
            hasSearchButton = searchButtonEnabled && !searchInBar;
            if (!glassOn || isTablet || !slidingSelection) {
                cancelPillAnimator();
                animFraction = 1f;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "loadState failure", ex);
        }
    }

    private void loadTabs(boolean searchButtonEnabled) {
        List<String> source;
        if (customTabs != null) {
            source = new ArrayList<>(customTabs);
        } else {
            source = new ArrayList<>();
            HideNavigationButtonsPatch.computeTabLists(source, new ArrayList<>());
        }
        searchInBar = source.contains(HideNavigationButtonsPatch.TAB_SEARCH);
        final int cap = HideNavigationButtonsPatch.getMaxVisibleTabs(searchButtonEnabled, searchInBar);
        List<String> capped = HideNavigationButtonsPatch.capVisibleTabs(source, cap);

        Context context = getContext();
        Map<String, Integer> offeredTabs = HideNavigationButtonsPatch.getOfferedTabs();
        if (sameTabNames(capped)) {
            for (TabItem item : tabs) {
                item.label = resolveLabel(context, item.name, offeredTabs);
            }
        } else {
            tabs.clear();
            for (String name : capped) {
                String label = resolveLabel(context, name, offeredTabs);
                Drawable[] icons = loadTabIcons(context, name);
                tabs.add(new TabItem(name, label, icons[0], icons[1]));
            }
        }
        ensureSelectionValid();
    }

    private boolean sameTabNames(List<String> names) {
        if (names.size() != tabs.size()) {
            return false;
        }
        for (int i = 0, n = names.size(); i < n; i++) {
            if (!names.get(i).equals(tabs.get(i).name)) {
                return false;
            }
        }
        return true;
    }

    private void ensureSelectionValid() {
        selectedIndex = indexOfTab(selectedTab);
        if (selectedIndex >= 0) {
            return;
        }
        cancelPillAnimator();
        animFraction = 1f;
        drawnPillLeft = 0f;
        drawnPillRight = 0f;
        final int homeIndex = indexOfTab(HideNavigationButtonsPatch.TAB_HOME);
        if (homeIndex >= 0) {
            selectedIndex = homeIndex;
            selectedTab = tabs.get(homeIndex).name;
        } else if (!tabs.isEmpty()) {
            selectedIndex = 0;
            selectedTab = tabs.get(0).name;
        } else {
            selectedTab = null;
        }
    }

    private int indexOfTab(@Nullable String name) {
        if (name == null) {
            return -1;
        }
        for (int i = 0, n = tabs.size(); i < n; i++) {
            if (name.equals(tabs.get(i).name)) {
                return i;
            }
        }
        return -1;
    }

    private String resolveLabel(Context context, String name, Map<String, Integer> offeredTabs) {
        String favorite = hasLabelOverrides
                ? favoriteOverride
                : NavigationShortcuts.getFavoriteSubreddit();
        String customFeedName = hasLabelOverrides
                ? customFeedOverride
                : CustomFeedShortcut.getChosenName();
        String shortcutLabel = NavigationShortcuts.getBarLabel(name, favorite, customFeedName);
        if (shortcutLabel != null) {
            return shortcutLabel;
        }
        Integer resId = offeredTabs.get(name);
        if (resId != null && resId != 0) {
            return context.getString(resId);
        }
        String fallback = switch (name) {
            case HideNavigationButtonsPatch.TAB_HOME -> str("morphe_navigation_bar_tab_home");
            case "Communities", "MyCommunities" -> str("morphe_navigation_bar_tab_communities");
            case "Answers" -> str("morphe_navigation_bar_tab_answers");
            case HideNavigationButtonsPatch.TAB_POST -> str("morphe_navigation_bar_tab_create");
            case "Chat" -> str("morphe_navigation_bar_tab_chat");
            case "Inbox", "UnifiedInbox" -> str("morphe_navigation_bar_tab_inbox");
            case "Games" -> str("morphe_navigation_bar_tab_games");
            case HideNavigationButtonsPatch.TAB_PROFILE -> str("morphe_navigation_bar_tab_profile");
            case HideNavigationButtonsPatch.TAB_SEARCH -> str("morphe_navigation_bar_tab_search");
            default -> name;
        };
        return !fallback.isEmpty() ? fallback : name;
    }

    private static Drawable[] loadTabIcons(Context context, String tabName) {
        Drawable outline = null;
        Drawable fill = null;
        String base = resolveIconBaseName(tabName);
        if (base != null) {
            final int outlineId = ResourceUtils.getIdentifier(ResourceType.DRAWABLE, "icon_" + base);
            if (outlineId != 0) {
                Drawable d = context.getDrawable(outlineId);
                if (d != null) {
                    outline = d.mutate();
                }
            }
            if (!HideNavigationButtonsPatch.TAB_POST.equals(tabName)) {
                final int fillId = ResourceUtils.getIdentifier(ResourceType.DRAWABLE, "icon_" + base + "_fill");
                if (fillId != 0) {
                    Drawable d = context.getDrawable(fillId);
                    if (d != null) {
                        fill = d.mutate();
                    }
                }
            }
        }
        if (fill == null) {
            fill = outline;
        }
        if (outline == null) {
            outline = fill;
        }
        return new Drawable[]{outline, fill};
    }

    @Nullable
    private static String resolveIconBaseName(String tabName) {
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
                String shortcutIcon = NavigationShortcuts.getIconName(tabName);
                if (shortcutIcon == null) {
                    yield null;
                }
                yield switch (shortcutIcon) {
                    case "rslash" -> "community";
                    case "modqueue" -> "mod_queue";
                    case "customfeed" -> "custom_feed";
                    default -> shortcutIcon;
                };
            }
        };
    }

    private static int dynamicColor(int argb) {
        return (int) (ThemePatch.color(argb & 0xFFFFFFFFL) >>> 32);
    }

    private boolean showTabLabel(boolean selected) {
        if (!style.showLabels) {
            return false;
        }
        return selected || !style.selectedLabelOnly;
    }

    private boolean isRtl() {
        return ViewDirection.isRightToLeft(this);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        try {
            final int widthMode = MeasureSpec.getMode(widthMeasureSpec);
            final int widthSize = MeasureSpec.getSize(widthMeasureSpec);
            final int width = widthMode == MeasureSpec.UNSPECIFIED
                    ? getResources().getDisplayMetrics().widthPixels
                    : widthSize;
            computeDimensions(width);
            final int measuredHeight = resolveSize(Math.max(1, desiredHeight), heightMeasureSpec);
            if (isTablet && minVirtualHeight > 0f) {
                scale = Math.min(1f, measuredHeight / minVirtualHeight);
                virtualHeight = scale > 0f
                        ? Math.max(minVirtualHeight, measuredHeight / scale)
                        : minVirtualHeight;
                virtualWidth = scale > 0f ? width / scale : virtualWidth;
            }
            setMeasuredDimension(width, measuredHeight);
        } catch (Exception ex) {
            Logger.printException(() -> "onMeasure failure", ex);
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w > 0 && h > 0) {
            try {
                updateGeometry(w, h);
                sourceDirty = true;
            } catch (Exception ex) {
                Logger.printException(() -> "onSizeChanged failure", ex);
            }
        }
    }

    private float getRailWidthPx() {
        final float railW = GlassNavigationBarPatch.getRailWidthPx();
        return railW > 0f ? railW : TABLET_DEFAULT_RAIL_WIDTH_DP * density;
    }

    private void computeDimensions(int viewWidth) {
        if (isTablet) {
            final float railW = getRailWidthPx();
            final float sideGap = TABLET_RAIL_GAP_DP * density;
            final float capW = Math.max(0f, railW - 2f * sideGap);
            final int n = tabs.size();
            final float capH = n > 0
                    ? (n * TABLET_TAB_HEIGHT_DP + (n + 1) * TABLET_RAIL_GAP_DP) * density
                    : 2f * sideGap;
            final float railBottomMargin = GlassNavigationBarSearchButton.RAIL_BOTTOM_MARGIN;
            minVirtualHeight = TABLET_OUTER_GAP_DP * density
                    + capH
                    + (hasSearchButton ? (railBottomMargin + capW) : 0f)
                    + railBottomMargin;
            virtualHeight = minVirtualHeight;
            desiredHeight = Math.round(TABLET_MEASURED_HEIGHT_DP * density);
            scale = minVirtualHeight > 0f ? Math.min(1f, desiredHeight / minVirtualHeight) : 1f;
            virtualWidth = (viewWidth > 0 && scale > 0f) ? viewWidth / scale : railW;
        } else {
            float w = getResources().getDisplayMetrics().widthPixels;
            if (w <= 0f) {
                w = viewWidth > 0 ? viewWidth : 1080f;
            }
            virtualWidth = w;
            virtualHeight = PHONE_VIRTUAL_HEIGHT_DP * density;
            minVirtualHeight = virtualHeight;
            scale = viewWidth > 0 ? viewWidth / virtualWidth : 1f;
            desiredHeight = Math.round(virtualHeight * scale);
        }
    }

    private void updateGeometry(int viewWidth, int viewHeight) {
        computeDimensions(viewWidth);
        if (isTablet && viewHeight > 0 && minVirtualHeight > 0f) {
            scale = Math.min(1f, viewHeight / minVirtualHeight);
            virtualHeight = scale > 0f
                    ? Math.max(minVirtualHeight, viewHeight / scale)
                    : minVirtualHeight;
            virtualWidth = scale > 0f ? viewWidth / scale : virtualWidth;
        }
        final float clipRadius = VIEW_CORNER_DP * density;
        viewClipPath.reset();
        tempRect.set(0f, 0f, viewWidth, viewHeight);
        viewClipPath.addRoundRect(tempRect, clipRadius, clipRadius, Path.Direction.CW);

        updateRects();
        updateFakeFeed();
    }

    private void updateRects() {
        if (style == null) {
            return;
        }
        if (isTablet) {
            updateTabletRects();
        } else {
            updatePhoneRects();
        }
        if (isRtl()) {
            mirrorRectX(capsuleRect, virtualWidth);
            mirrorRectX(searchButtonRect, virtualWidth);
            for (TabItem item : tabs) {
                mirrorRectX(item.rect, virtualWidth);
            }
        }
        updateEllipsizedLabels();
    }

    private void updatePhoneRects() {
        final int n = tabs.size();
        if (style.glassOn) {
            final float capH = GlassNavigationBarPatch.getBarCapsuleHeightPx(density, style.heightPct);
            final float rowHeight = GlassNavigationBarPatch.getBarRowHeightPx(density, style.heightPct);
            final float sideGap = GlassNavigationBarPatch.getCapsuleSidePx(virtualWidth, density, style.widthPct);
            float left = sideGap;
            float capW = virtualWidth - 2f * sideGap;
            final float liftPx = style.positionDp * density;
            final float rowBottom = virtualHeight - PHONE_BOTTOM_MARGIN_DP * density - liftPx;
            final float rowTop = rowBottom - rowHeight;
            final float top = rowTop + (rowHeight - capH) / 2f;
            final float clampedH = GlassNavigationBarPatch.isThreeButtonNavigation()
                    ? Math.min(capH, rowHeight - (top - rowTop) + liftPx)
                    : capH;
            final float bottom = top + clampedH;

            if (hasSearchButton) {
                final float diameter = clampedH;
                final float reserve = diameter + GlassNavigationBarPatch.SEARCH_BUTTON_GAP_DP * density;
                final boolean onLeft = style.searchAtStart;
                capW = Math.max(0f, capW - reserve);
                if (onLeft) {
                    left += reserve;
                }
                final float btnLeft = onLeft ? sideGap : (virtualWidth - sideGap - diameter);
                searchButtonRect.set(btnLeft, top, btnLeft + diameter, bottom);
            } else {
                searchButtonRect.setEmpty();
            }
            capsuleRect.set(left, top, left + capW, bottom);
            capsuleRadius = GlassNavigationBarPatch.getCapsuleRadius(
                    capW, clampedH, density, style.roundEnds);
            if (n > 0 && capW > 0f) {
                if (style.inlineLabel && n >= 2 && selectedIndex >= 0) {
                    final float unit = capW / (n + 1);
                    float x = left;
                    for (int i = 0; i < n; i++) {
                        final float tw = i == selectedIndex ? (capW - unit * (n - 1)) : unit;
                        tabs.get(i).rect.set(x, top, x + tw, bottom);
                        x += tw;
                    }
                } else {
                    final float tw = capW / n;
                    for (int i = 0; i < n; i++) {
                        final float x = left + i * tw;
                        tabs.get(i).rect.set(x, top, x + tw, bottom);
                    }
                }
            }
        } else {
            searchButtonRect.setEmpty();
            final float barTop = virtualHeight
                    - (GlassNavigationBarPatch.BAR_ROW_HEIGHT_DP + PHONE_BOTTOM_MARGIN_DP) * density;
            final float rowBottom = virtualHeight - PHONE_BOTTOM_MARGIN_DP * density;
            capsuleRect.set(0f, barTop, virtualWidth, virtualHeight);
            capsuleRadius = 0f;
            if (n > 0) {
                final float tw = virtualWidth / n;
                for (int i = 0; i < n; i++) {
                    final float x = i * tw;
                    tabs.get(i).rect.set(x, barTop, x + tw, rowBottom);
                }
            }
        }
    }

    private void updateTabletRects() {
        final float railW = getRailWidthPx();
        final float sideGap = TABLET_RAIL_GAP_DP * density;
        final float capW = Math.max(0f, railW - 2f * sideGap);
        final int n = tabs.size();
        final float capH = n > 0
                ? (n * TABLET_TAB_HEIGHT_DP + (n + 1) * TABLET_RAIL_GAP_DP) * density
                : 2f * sideGap;
        final float capTop = TABLET_OUTER_GAP_DP * density;
        final float capBottom = capTop + capH;

        if (style.glassOn) {
            if (hasSearchButton) {
                final float diameter = capW;
                final float btnLeft = (railW - diameter) / 2f;
                final float btnBottom = virtualHeight - GlassNavigationBarSearchButton.RAIL_BOTTOM_MARGIN;
                final float btnTop = btnBottom - diameter;
                searchButtonRect.set(btnLeft, btnTop, btnLeft + diameter, btnBottom);
            } else {
                searchButtonRect.setEmpty();
            }

            if (GlassNavigationBarPatch.isRailCentered()) {
                capsuleRect.set(sideGap, capTop, sideGap + capW, capBottom);
            } else {
                final float nonCenteredBottom = hasSearchButton
                        ? Math.max(capBottom, searchButtonRect.top - sideGap)
                        : virtualHeight;
                capsuleRect.set(sideGap, 0f, sideGap + capW, nonCenteredBottom);
            }
            capsuleRadius = GlassNavigationBarPatch.getCapsuleRadius(
                    capsuleRect.width(), capsuleRect.height(), density, style.roundEnds);
        } else {
            capsuleRect.set(0f, 0f, railW, virtualHeight);
            capsuleRadius = 0f;
            searchButtonRect.setEmpty();
        }

        float y = capTop + TABLET_RAIL_GAP_DP * density;
        final float tabH = TABLET_TAB_HEIGHT_DP * density;
        for (int i = 0; i < n; i++) {
            tabs.get(i).rect.set(sideGap, y, sideGap + capW, y + tabH);
            y += tabH + TABLET_RAIL_GAP_DP * density;
        }
    }

    private static void mirrorRectX(RectF rect, float width) {
        if (!rect.isEmpty()) {
            rect.set(width - rect.right, rect.top, width - rect.left, rect.bottom);
        }
    }

    private void updateEllipsizedLabels() {
        labelPaint.setTextSize(labelTextSizePx);
        for (int i = 0, n = tabs.size(); i < n; i++) {
            TabItem item = tabs.get(i);
            final boolean sel = i == selectedIndex;
            item.labelTypeface = sel ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT;
            labelPaint.setTypeface(item.labelTypeface);
            float maxW = item.rect.width() - LABEL_HORIZONTAL_PAD_DP * density;
            if (sel && style.inlineLabel) {
                maxW -= (ICON_SIZE_DP + LABEL_INLINE_GAP_DP) * density;
            }
            maxW = Math.max(0f, maxW);
            item.ellipsizedLabel = maxW > 0f
                    ? TextUtils.ellipsize(item.label, labelPaint, maxW, TextUtils.TruncateAt.END)
                            .toString()
                    : "";
        }
    }

    private void updateFakeFeed() {
        final float pad = 10f * density;
        final float gap = 8f * density;
        final float extendBottom = virtualHeight + 16f * density;
        if (isTablet) {
            final float midY = virtualHeight / 2f;
            card1Rect.set(pad, pad, virtualWidth - pad, midY - gap / 2f);
            card2Rect.set(pad, midY + gap / 2f, virtualWidth - pad, extendBottom);
        } else {
            final float midX = virtualWidth / 2f;
            card1Rect.set(pad, pad, midX - gap / 2f, extendBottom);
            card2Rect.set(midX + gap / 2f, pad, virtualWidth - pad, extendBottom);
        }

        if (card1Paint.getShader() == null || !lastCard1GradientRect.equals(card1Rect)) {
            lastCard1GradientRect.set(card1Rect);
            card1Paint.setShader(new LinearGradient(
                    card1Rect.left, card1Rect.top, card1Rect.right, card1Rect.bottom,
                    0xFF1D4ED8, 0xFF06B6D4, Shader.TileMode.CLAMP));
        }
        if (card2Paint.getShader() == null || !lastCard2GradientRect.equals(card2Rect)) {
            lastCard2GradientRect.set(card2Rect);
            card2Paint.setShader(new LinearGradient(
                    card2Rect.left, card2Rect.top, card2Rect.right, card2Rect.bottom,
                    0xFFE11D48, 0xFFF97316, Shader.TileMode.CLAMP));
        }

        setupCardDecor(0, card1Rect, true);
        setupCardDecor(4, card2Rect, false);

        if (isTablet && isRtl()) {
            mirrorRectX(card1Rect, virtualWidth);
            mirrorRectX(card2Rect, virtualWidth);
            for (RectF r : decorRects) {
                mirrorRectX(r, virtualWidth);
            }
        }
    }

    private void setupCardDecor(int offset, RectF card, boolean lightPrimary) {
        final int primary = lightPrimary ? 0xEBFFFFFF : 0xCC0F172A;
        final int secondary = lightPrimary ? 0xB30F172A : 0xEBFFFFFF;
        final float r = 16f * density;
        final float cx = card.left + 30f * density;
        final float cy = isTablet ? card.centerY() : (card.bottom - 58f * density);
        decorRects[offset].set(cx - r, cy - r, cx + r, cy + r);
        decorColors[offset] = primary;

        final float lineStart = cx + r + 10f * density;
        final float lineEnd = Math.min(card.right - 14f * density, lineStart + 110f * density);
        final float yBase = isTablet ? (cy - 22f * density) : (card.bottom - 72f * density);
        final float lineH = 8f * density;

        decorRects[offset + 1].set(lineStart, yBase, lineEnd, yBase + lineH);
        decorColors[offset + 1] = primary;

        decorRects[offset + 2].set(
                card.left + 14f * density,
                yBase + 18f * density,
                Math.min(card.right - 14f * density, card.left + 140f * density),
                yBase + 18f * density + lineH);
        decorColors[offset + 2] = secondary;

        decorRects[offset + 3].set(
                card.left + 14f * density,
                yBase + 36f * density,
                Math.min(card.right - 14f * density, card.left + 110f * density),
                yBase + 36f * density + lineH);
        decorColors[offset + 3] = primary;
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private BlurState getBlurState() {
        if (blurState == null) {
            blurState = new BlurState();
        }
        return (BlurState) blurState;
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        final int vw = getWidth();
        final int vh = getHeight();
        if (style == null || vw <= 0 || vh <= 0 || scale <= 0f || virtualWidth <= 0f || virtualHeight <= 0f) {
            return;
        }
        final int saveCount = canvas.save();
        try {
            canvas.clipPath(viewClipPath);
            canvas.scale(scale, scale);

            drawPageAndFeed(canvas);

            if (style.glassOn) {
                final boolean doBlur = style.frosted
                        && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                        && canvas.isHardwareAccelerated();
                if (doBlur) {
                    getBlurState().ensureSource(this, virtualWidth, virtualHeight, sourceDirty);
                    sourceDirty = false;
                }
                drawGlassCapsule(canvas, doBlur);
                if (!searchButtonRect.isEmpty()) {
                    drawSearchButton(canvas, doBlur);
                }
                drawSelectedPill(canvas);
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

    private void drawPageAndFeed(Canvas canvas) {
        canvas.drawRect(0f, 0f, virtualWidth, virtualHeight, pagePaint);
        final float cardRadius = 14f * density;
        canvas.drawRoundRect(card1Rect, cardRadius, cardRadius, card1Paint);
        canvas.drawRoundRect(card2Rect, cardRadius, cardRadius, card2Paint);
        final float lineRadius = 4f * density;
        for (int i = 0; i < decorRects.length; i++) {
            RectF r = decorRects[i];
            if (r.isEmpty()) {
                continue;
            }
            decorPaint.setColor(decorColors[i]);
            if (i == 0 || i == 4) {
                canvas.drawOval(r, decorPaint);
            } else {
                canvas.drawRoundRect(r, lineRadius, lineRadius, decorPaint);
            }
        }
    }

    private void drawGlassCapsule(Canvas canvas, boolean doBlur) {
        final float w = capsuleRect.width();
        final float h = capsuleRect.height();
        if (w <= 0f || h <= 0f) {
            return;
        }
        GlassNavigationBarEdge.drawShadow(
                canvas, capsuleRect.left, capsuleRect.top, w, h, capsuleRadius, style.strength);
        if (doBlur && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getBlurState().drawCapsuleBlur(canvas, capsuleRect, capsuleRadius, style);
        }
        capsulePaint.setColor((int) (GlassNavigationBarPatch.getGlassColor(
                style.glassDark, style.opacityPct, style.strength, style.frosted) >>> 32));
        canvas.drawRoundRect(capsuleRect, capsuleRadius, capsuleRadius, capsulePaint);
        GlassNavigationBarEdge.drawEdges(
                canvas, capsuleRect.left, capsuleRect.top, w, h, capsuleRadius,
                style.glassDark, style.strength, style.frosted, style.shinePct, style.grainPct);
    }

    private void drawSearchButton(Canvas canvas, boolean doBlur) {
        final float size = searchButtonRect.height();
        if (size <= 0f) {
            return;
        }
        final int saveCount = canvas.save();
        try {
            canvas.translate(searchButtonRect.left, searchButtonRect.top);
            GlassNavigationBarSearchButton.drawButtonShadow(canvas, size, style.strength);
            if (doBlur && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                canvas.translate(-searchButtonRect.left, -searchButtonRect.top);
                getBlurState().drawButtonBlur(canvas, searchButtonRect, size / 2f, style);
                canvas.translate(searchButtonRect.left, searchButtonRect.top);
            }
            GlassNavigationBarSearchButton.drawButtonFace(
                    canvas, size, style.glassDark, style.strength, style.frosted,
                    style.opacityPct, style.shinePct, style.grainPct,
                    capsulePaint, searchIcon);
        } finally {
            canvas.restoreToCount(saveCount);
        }
    }

    private void drawPlainBar(Canvas canvas) {
        capsulePaint.setColor(style.pageColor);
        canvas.drawRect(capsuleRect, capsulePaint);
        if (!isTablet) {
            final int lineAlpha = Math.round(255f * DIVIDER_ALPHA);
            dividerPaint.setColor((selectedColor & 0x00FFFFFF) | (lineAlpha << 24));
            canvas.drawRect(0f, capsuleRect.top, virtualWidth, capsuleRect.top + 1f, dividerPaint);
        }
    }

    private void drawSelectedPill(Canvas canvas) {
        if (selectedIndex < 0 || selectedIndex >= tabs.size()) {
            return;
        }
        RectF tab = tabs.get(selectedIndex).rect;
        final float radius;
        if (isTablet) {
            radius = GlassNavigationBarPatch.computeRailPillRect(
                    pillRect, capsuleRect.left, capsuleRect.width(),
                    tab.top, tab.height(), density, style.roundEnds);
            if (pillRect.isEmpty()) {
                return;
            }
            drawnPillLeft = pillRect.left;
            drawnPillRight = pillRect.right;
        } else {
            radius = GlassNavigationBarPatch.computeBarPillRect(
                    pillRect, tab.left, tab.width(),
                    capsuleRect.top, capsuleRect.height(), density, style.roundEnds);
            if (pillRect.isEmpty()) {
                return;
            }
            final float targetLeft = pillRect.left;
            final float targetRight = pillRect.right;
            final float left;
            final float right;
            if (animFraction >= 1f || drawnPillRight <= drawnPillLeft) {
                left = targetLeft;
                right = targetRight;
            } else {
                left = fromPillLeft + (targetLeft - fromPillLeft) * animFraction;
                right = fromPillRight + (targetRight - fromPillRight) * animFraction;
            }
            drawnPillLeft = left;
            drawnPillRight = right;
            pillRect.set(left, pillRect.top, right, pillRect.bottom);
        }

        final long baseColor = style.glassDark
                ? GlassNavigationBarPatch.PILL_COLOR_DARK
                : GlassNavigationBarPatch.PILL_COLOR_LIGHT;
        pillPaint.setColor((int) (ThemePatch.getPillColor(baseColor) >>> 32));
        canvas.drawRoundRect(pillRect, radius, radius, pillPaint);
    }

    private void drawTabs(Canvas canvas) {
        final float iconSize = ICON_SIZE_DP * density;
        final float halfIcon = iconSize / 2f;
        final boolean rtl = isRtl();
        final float contentScale = style.contentScale;

        labelPaint.setTextSize(labelTextSizePx);

        for (int i = 0, n = tabs.size(); i < n; i++) {
            TabItem item = tabs.get(i);
            RectF r = item.rect;
            if (r.isEmpty()) {
                continue;
            }
            final boolean selected = i == selectedIndex;
            final int fg = selected ? selectedColor : unselectedColor;
            final boolean showLabel = showTabLabel(selected) && !item.ellipsizedLabel.isEmpty();
            final float cx = r.centerX();
            final float cy = r.centerY();
            Drawable icon = selected ? item.fillIcon : item.outlineIcon;

            final int saveCount = contentScale < 1f ? canvas.save() : 0;
            if (contentScale < 1f) {
                canvas.scale(contentScale, contentScale, cx, cy);
            }
            try {
                if (showLabel && selected && style.inlineLabel) {
                    labelPaint.setTypeface(item.labelTypeface);
                    labelPaint.setColor(fg);
                    labelPaint.getFontMetrics(fontMetrics);
                    final float labelW = labelPaint.measureText(item.ellipsizedLabel);
                    final float gap = LABEL_INLINE_GAP_DP * density;
                    final float totalW = iconSize + gap + labelW;
                    final float startX = cx - totalW / 2f;
                    final float iconLeft = rtl ? (startX + labelW + gap) : startX;
                    final float textCx = rtl
                            ? (startX + labelW / 2f)
                            : (startX + iconSize + gap + labelW / 2f);

                    drawTabIcon(canvas, icon, iconLeft, cy - halfIcon, iconSize, fg);
                    final float baseline = cy - (fontMetrics.ascent + fontMetrics.descent) / 2f;
                    canvas.drawText(item.ellipsizedLabel, textCx, baseline, labelPaint);
                } else if (showLabel) {
                    final float iconCy = cy - LABEL_BELOW_ICON_OFFSET_DP * density;
                    final float textCy = cy + LABEL_BELOW_TEXT_OFFSET_DP * density;
                    drawTabIcon(canvas, icon, cx - halfIcon, iconCy - halfIcon, iconSize, fg);

                    labelPaint.setTypeface(item.labelTypeface);
                    labelPaint.setColor(fg);
                    labelPaint.getFontMetrics(fontMetrics);
                    final float baseline = textCy - (fontMetrics.ascent + fontMetrics.descent) / 2f;
                    canvas.drawText(item.ellipsizedLabel, cx, baseline, labelPaint);
                } else {
                    drawTabIcon(canvas, icon, cx - halfIcon, cy - halfIcon, iconSize, fg);
                }
            } finally {
                if (contentScale < 1f) {
                    canvas.restoreToCount(saveCount);
                }
            }
        }
    }

    private void drawTabIcon(
            Canvas canvas, @Nullable Drawable icon, float left, float top, float size, int tint) {
        if (icon != null) {
            icon.setBounds(
                    Math.round(left),
                    Math.round(top),
                    Math.round(left + size),
                    Math.round(top + size));
            icon.setTint(tint);
            icon.draw(canvas);
        } else {
            final float inset = 3f * density;
            final float corner = 4f * density;
            tempRect.set(left + inset, top + inset, left + size - inset, top + size - inset);
            fallbackIconPaint.setColor(tint);
            canvas.drawRoundRect(tempRect, corner, corner, fallbackIconPaint);
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                downX = event.getX();
                downY = event.getY();
                trackingTap = true;
                return true;
            }
            case MotionEvent.ACTION_MOVE -> {
                if (trackingTap) {
                    final float dx = event.getX() - downX;
                    final float dy = event.getY() - downY;
                    if (dx * dx + dy * dy > touchSlop * touchSlop) {
                        trackingTap = false;
                    }
                }
                return true;
            }
            case MotionEvent.ACTION_UP -> {
                if (trackingTap && scale > 0f) {
                    trackingTap = false;
                    handleTap(event.getX() / scale, event.getY() / scale);
                    performClick();
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL -> {
                trackingTap = false;
                return true;
            }
            default -> {
                return super.onTouchEvent(event);
            }
        }
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    private void handleTap(float vx, float vy) {
        if (style == null) {
            return;
        }
        try {
            for (int i = 0, n = tabs.size(); i < n; i++) {
                TabItem item = tabs.get(i);
                if (!item.rect.contains(vx, vy)) {
                    continue;
                }
                if (HideNavigationButtonsPatch.TAB_POST.equals(item.name) || i == selectedIndex) {
                    return;
                }
                final boolean animate = style.glassOn
                        && !isTablet
                        && style.slidingSelection
                        && drawnPillRight > drawnPillLeft
                        && animatorsEnabled();
                if (animate) {
                    fromPillLeft = drawnPillLeft;
                    fromPillRight = drawnPillRight;
                }
                selectedIndex = i;
                selectedTab = item.name;
                updateRects();
                if (animate) {
                    startPillAnimator();
                } else {
                    cancelPillAnimator();
                    animFraction = 1f;
                    invalidate();
                }
                return;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "handleTap failure", ex);
        }
    }

    private void startPillAnimator() {
        ValueAnimator anim = pillAnimator;
        if (anim == null) {
            anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(GlassNavigationBarSlidingPill.ANIMATION_DURATION_MS);
            anim.setInterpolator(GlassNavigationBarSlidingPill.INTERPOLATOR);
            anim.addUpdateListener(a -> {
                animFraction = a.getAnimatedFraction();
                invalidate();
            });
            pillAnimator = anim;
        }
        anim.cancel();
        animFraction = 0f;
        anim.start();
    }

    private void cancelPillAnimator() {
        if (pillAnimator != null) {
            pillAnimator.cancel();
        }
        animFraction = 1f;
    }

    private static boolean animatorsEnabled() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.O || ValueAnimator.areAnimatorsEnabled();
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelPillAnimator();
        super.onDetachedFromWindow();
    }
}
