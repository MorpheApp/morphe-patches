/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5411
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.reddit.utils.ComposeUtils.getDensity;
import static app.morphe.extension.reddit.utils.ComposeUtils.unpackFirst;
import static app.morphe.extension.reddit.utils.ComposeUtils.unpackSecond;

import android.content.res.Resources;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.utils.ComposeUtils;
import app.morphe.extension.reddit.utils.ComposeUtils.ContentDrawScope;
import app.morphe.extension.reddit.utils.ComposeUtils.DrawBehind;
import app.morphe.extension.reddit.utils.ComposeUtils.Modifier;
import app.morphe.extension.reddit.utils.ComposeUtils.MutableState;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import kotlin.jvm.functions.Function1;
import kotlin.jvm.functions.Function2;

/**
 * Moves the Home feed tabs into a glass capsule in the top bar row.
 * <p>
 * The tab bar is composed inside the top bar row, and its original place below the top bar
 * composes nothing.
 */
@SuppressWarnings("unused")
public final class GlassNavigationBarTopTabs {

    /**
     * Compose LazyListState of the list feed. Interface added during patching.
     */
    public interface ListState {
        /**
         * @return If the list is scrolled away from the top.
         */
        boolean patch_isScrolled();
    }

    /**
     * Draws the glass capsule behind the tabs.
     */
    private static final DrawBehind CAPSULE_DRAW = new DrawBehind("drawCapsule", scope -> {
        if (isCapsuleActive()) {
            drawCapsule(scope);
        } else if (isTopBarFilledActive()) {
            tabsHeightPx = unpackSecond(scope.patch_getSize());
        }
    });

    /**
     * Draws a pill behind the selected tab, in place of the indicator line.
     */
    private static final class SelectedPillDraw implements Function1<ContentDrawScope, Object> {
        private static final SelectedPillDraw INSTANCE = new SelectedPillDraw();

        private SelectedPillDraw() {
        }

        @Override
        public Object invoke(ContentDrawScope scope) {
            try {
                if (isCapsuleActive()) {
                    drawSelectedPill(scope);
                    return null;
                }
                if (isTopBarFilledActive() && drawFilledSelectedPill(scope)) {
                    return null;
                }
            } catch (Exception ex) {
                Logger.printException(() -> "SelectedPillDraw failure", ex);
            }

            scope.patch_drawContent();
            return null;
        }
    }

    /**
     * Content below the top bar. Composes nothing there while the tabs are in the top bar row.
     */
    private record BelowContent(
            Function2<Object, Object, Object> original) implements Function2<Object, Object, Object> {

        @Override
        public Object invoke(Object composer, Object changed) {
            if (ENABLED && !composingInRow) {
                return null;
            }

            return original.invoke(composer, changed);
        }
    }

    /**
     * Much larger than the weight of the invisible search field in the same row,
     * so the tabs get nearly all the free space of the row.
     */
    private static final float TABS_WEIGHT = 1000;
    private static final float HEADER_HEIGHT_DP = 8;
    private static final float TABLET_TAB_BAR_EXTRA_HEIGHT_DP = 8;
    private static final float TABLET_TABS_MAX_WIDTH_DP = 420;
    private static final float DEFAULT_RAIL_WIDTH_DP = 96;
    static final float CAPSULE_MARGIN_DP = 4;
    static final float TOP_BAR_GLASS_GAP_DP = 8;
    private static final float DEFAULT_TOP_BAR_BUTTON_DIAMETER_DP = 48;
    private static final int TOP_TABS_HEIGHT_MAX_PERCENT = 140;
    private static final float[] PILL_BOUNDS = new float[4];
    static final float SELECTED_PILL_INSET_X_DP = 2;
    static final float SELECTED_PILL_INSET_Y_DP = 4;
    private static final float TAB_CORNER_RADIUS_DP = 100;
    static final float LABEL_FONT_SIZE_SP = 13;
    private static final float LABEL_LINE_HEIGHT_SP = 17;
    private static final float TAB_LINE_HEIGHT_SP = 20;
    private static final float TAB_VERTICAL_PADDING_DP = 17;
    /**
     * TextUnit type bits of a sp value.
     */
    private static final long TEXT_UNIT_TYPE_SP = 0x100000000L;
    /**
     * Default parameter bits of the font size and line height of the label text.
     */
    private static final int LABEL_TEXT_DEFAULT_BITS = (1 << 3) | (1 << 10);

    private static final boolean ENABLED = GlassNavigationBarPatch.isSearchButtonEnabled()
            && Settings.GLASS_NAVIGATION_BAR_TOP_TABS.get();
    private static final boolean GLASS_TABS = ENABLED && Settings.TAB_STYLE.get().glass;
    private static final int HEIGHT_PERCENT = SeekBarPreference.clampToRange(
            Settings.GLASS_NAVIGATION_BAR_TOP_TABS_HEIGHT);
    private static final int WIDTH_PERCENT = SeekBarPreference.clampToRange(
            Settings.GLASS_NAVIGATION_BAR_TOP_TABS_WIDTH);

    /**
     * Read when the top bar is drawn, so Compose draws it again when the feed on screen changes.
     */
    @Nullable
    private static final MutableState FEED_CHANGE = isTrackingFeeds()
            ? (MutableState) ComposeUtils.newMutableState(0)
            : null;
    private static int feedChangeCount;

    @Nullable
    private static WeakReference<BelowContent> belowContentRef;
    @Nullable
    private static WeakReference<Object> pagerRef;
    /**
     * Weight and capsule modifier of the tab bar. Created once.
     */
    @Nullable
    private static Object tabsModifier;
    @Nullable
    private static Object tabShape;

    /**
     * If the tab bar is being composed inside the top bar row.
     */
    private static boolean composingInRow;
    private static boolean tabsInRow;
    private static float tabsHeightPx;
    private static float capsuleHeightPx;

    private GlassNavigationBarTopTabs() {
    }

    static boolean isEnabled() {
        return ENABLED;
    }

    private static boolean isCapsuleActive() {
        return ENABLED && GLASS_TABS;
    }

    /**
     * @return If the tabs are in the top bar without glass, and the selected tab is in a solid pill.
     */
    private static boolean isTopBarFilledActive() {
        return ENABLED && !isCapsuleActive() && TabStylePatch.isFilled();
    }

    static int getHeightPercent() {
        return HEIGHT_PERCENT;
    }

    /**
     * @return The height of the glass of the top bar buttons, or the default if it is not drawn yet.
     */
    static float getButtonHeightPx(float density) {
        final float buttonGlassPx = GlassNavigationBarPatch.getTopBarButtonGlassHeightPx();
        return buttonGlassPx > 0
                ? buttonGlassPx
                : DEFAULT_TOP_BAR_BUTTON_DIAMETER_DP * density;
    }

    /**
     * @param baseHeightPx Height of the pill and boxes if they only grow with the tab.
     * @return The height, which above 100 percent grows until it is the button height at the maximum percent.
     */
    static float getFilledTabHeight(float tabHeightPx, float baseHeightPx, int percent, float buttonHeightPx) {
        if (percent <= 100) {
            return baseHeightPx;
        }
        final float start = baseHeightPx * 100f / percent;
        final float fraction = Math.min(1f, (percent - 100f) / (TOP_TABS_HEIGHT_MAX_PERCENT - 100f));
        final float target = start + (buttonHeightPx - start) * fraction;
        return Math.min(tabHeightPx, Math.max(start, target));
    }

    /**
     * @return If the tabs are currently shown in the top bar row.
     */
    static boolean isShown() {
        return ENABLED && tabsInRow;
    }

    /**
     * @return If {@link FeedHookPatch} must track the feeds for this patch.
     *         The top bar is see-through only with the app bar drawn by "See-through status bar".
     */
    static boolean isTrackingFeeds() {
        return ENABLED && SeeThroughStatusBarPatch.isSeeThroughEnabled();
    }

    /**
     * @return If the list feed on screen is at the top, or if there is no list feed on screen.
     */
    static boolean isFeedOnScreenAtTop() {
        if (FEED_CHANGE != null) {
            FEED_CHANGE.patch_getValue();
        }

        return !(FeedHookPatch.findOnScreenFeedState() instanceof ListState state)
                || !state.patch_isScrolled();
    }

    /**
     * Called when a feed is added or the feed visibility changes.
     */
    static void onFeedsChanged() {
        MutableState change = FEED_CHANGE;
        if (change == null || !ENABLED) {
            return;
        }

        // Feeds are added while they are composed, so the state is changed afterward.
        Utils.runOnMainThread(() -> {
            try {
                change.patch_setValue(++feedChangeCount);
            } catch (Exception ex) {
                Logger.printException(() -> "onFeedsChanged failure", ex);
            }
        });
    }

    /**
     * Injection point.
     *
     * @param below Content shown below the Home top bar.
     */
    @SuppressWarnings("unchecked")
    @Nullable
    public static Function2<?, ?, ?> getTopBarBelow(@Nullable Function2<?, ?, ?> below) {
        if (!ENABLED || below == null) {
            return below;
        }

        try {
            // Recomposition passes the replaced content again.
            if (below instanceof BelowContent content) {
                belowContentRef = new WeakReference<>(content);
                return below;
            }

            // Keep the same instance, so Compose can skip the content.
            BelowContent content = belowContentRef == null ? null : belowContentRef.get();
            if (content == null || content.original != below) {
                content = new BelowContent((Function2<Object, Object, Object>) below);
                belowContentRef = new WeakReference<>(content);
            }

            return content;
        } catch (Exception ex) {
            Logger.printException(() -> "getTopBarBelow failure", ex);
        }

        return below;
    }

    /**
     * Injection point.
     *
     * @param composer Composer of the Home top bar row, after the search field.
     */
    public static void composeTabsInRow(@Nullable Object composer) {
        if (!ENABLED || composer == null) {
            return;
        }

        try {
            BelowContent content = belowContentRef == null ? null : belowContentRef.get();
            if (content == null) {
                tabsInRow = false;
                return;
            }

            composingInRow = true;
            try {
                content.original.invoke(composer, 0);
            } finally {
                composingInRow = false;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "composeTabsInRow failure", ex);
        }
    }

    /**
     * Injection point.
     *
     * @param modifier Modifier of the Home tab bar.
     */
    @Nullable
    public static Object getTabBarModifier(@Nullable Modifier modifier) {
        if (!ENABLED || modifier == null) {
            return modifier;
        }

        try {
            // Recomposition passes the replaced modifier again.
            final boolean replaced = modifier == tabsModifier;

            if (composingInRow) {
                tabsInRow = true;
            }

            if (replaced) {
                return modifier;
            }

            // The original modifier is not used, because it gives the tab bar
            // its full height in the top bar row.
            if (tabsModifier == null) {
                Modifier weight = (Modifier) ComposeUtils.newWeightModifier(TABS_WEIGHT, true);
                if (weight == null) {
                    return modifier;
                }
                final float extraDp;
                if (GlassNavigationBarPatch.isWideWindow()) {
                    final float railWidthPx = GlassNavigationBarPatch.getRailWidthPx();
                    final float railDp = railWidthPx > 0
                            ? railWidthPx / getDensity()
                            : DEFAULT_RAIL_WIDTH_DP;
                    final float areaDp = GlassNavigationBarPatch.getScreenWidthDp() - railDp;
                    final float targetDp = TABLET_TABS_MAX_WIDTH_DP * Math.min(WIDTH_PERCENT, 100) / 100f;
                    extraDp = Math.max(0, (areaDp - targetDp) / 2);
                } else {
                    extraDp = WIDTH_PERCENT >= 100
                            ? 0
                            : getTabsAreaDp() * (100 - WIDTH_PERCENT) / 200f;
                }
                final float gap = GlassNavigationBarPatch.TOP_BAR_BUTTON_GLASS_EXTRA_DP / 2
                        + TOP_BAR_GLASS_GAP_DP - CAPSULE_MARGIN_DP + extraDp;
                tabsModifier = ((Modifier) weight.patch_padding(gap, 0, gap, 0))
                        .patch_drawWithContent(CAPSULE_DRAW);
            }

            return tabsModifier;
        } catch (Exception ex) {
            Logger.printException(() -> "getTabBarModifier failure", ex);
        }

        return modifier;
    }

    /**
     * Injection point.
     *
     * @param evenly If the tabs are spread evenly.
     */
    public static boolean spreadTabsEvenly(boolean evenly) {
        return evenly || ENABLED;
    }

    /**
     * Injection point.
     *
     * @param pager Pager state of the Home feed tabs.
     */
    public static void setTabBarPager(@Nullable Object pager) {
        if (ENABLED) {
            pagerRef = pager == null ? null : new WeakReference<>(pager);
        }
    }

    private static float scaleTabRowHeight(float heightDp) {
        return HEIGHT_PERCENT == 100
                ? heightDp
                : scaleTabRowHeight(heightDp, HEIGHT_PERCENT, ENABLED, TabStylePatch.isFilled(),
                        Resources.getSystem().getConfiguration().fontScale);
    }

    /**
     * @return The height of a Home tab row without glass, never too low for its label.
     */
    static float scaleTabRowHeight(float heightDp, int percent, boolean inTopBar, boolean filled, float fontScale) {
        final float scaled = heightDp * percent / 100f;
        if (percent >= 100) {
            return scaled;
        }
        if (!inTopBar && !filled) {
            return heightDp;
        }
        return Math.max(scaled, Math.min(heightDp, TAB_VERTICAL_PADDING_DP + TAB_LINE_HEIGHT_SP * fontScale));
    }

    /**
     * Injection point.
     *
     * @param height Height of the Home tab bar header below the top bar.
     */
    public static float getHeaderHeight(float height) {
        if (!ENABLED) {
            return scaleTabRowHeight(height);
        }
        return GlassNavigationBarPatch.isWideWindow() ? 0 : HEADER_HEIGHT_DP;
    }

    /**
     * Injection point.
     * On wide windows the Home tab bar leaves the labels only 12dp, too short for the glass labels.
     *
     * @param height Height of the Home tab bar, in dp.
     */
    public static float getTabBarHeight(float height) {
        final float result = ENABLED && GlassNavigationBarPatch.isWideWindow()
                ? height + TABLET_TAB_BAR_EXTRA_HEIGHT_DP
                : height;
        return isCapsuleActive() ? result : scaleTabRowHeight(result);
    }

    /**
     * Injection point.
     *
     * @param modifier Modifier of a Home tab.
     */
    @Nullable
    public static Object getTabModifier(@Nullable Modifier modifier) {
        if (!ENABLED || modifier == null) {
            return modifier;
        }

        try {
            if (tabShape == null) {
                tabShape = ComposeUtils.newRoundedCornerShape(
                        isTopBarFilledActive() ? TabStylePatch.BOX_CORNER_DP : TAB_CORNER_RADIUS_DP);
            }

            Object clipped = modifier.patch_clip(tabShape);
            if (TabStylePatch.isFilled()) {
                if (isCapsuleActive()) {
                    TabStylePatch.markGlassTab(clipped);
                } else {
                    TabStylePatch.markTopBarTab(clipped);
                }
            }
            return clipped;
        } catch (Exception ex) {
            Logger.printException(() -> "getTabModifier failure", ex);
        }

        return modifier;
    }

    /**
     * Injection point.
     *
     * @param padding Top padding of a Home tab.
     */
    public static float getTabTopPadding(float padding) {
        return ENABLED ? 0 : padding;
    }

    /**
     * Injection point.
     *
     * @param fontSize Font size of a Home tab label, as a TextUnit.
     */
    public static long getLabelFontSize(long fontSize) {
        return ENABLED ? packSp(LABEL_FONT_SIZE_SP) : fontSize;
    }

    /**
     * Injection point.
     *
     * @param lineHeight Line height of a Home tab label, as a TextUnit.
     */
    public static long getLabelLineHeight(long lineHeight) {
        return ENABLED ? packSp(LABEL_LINE_HEIGHT_SP) : lineHeight;
    }

    /**
     * Injection point.
     *
     * @param mask Default parameter mask of a Home tab label.
     */
    public static int getLabelDefaultMask(int mask) {
        // Clear the default bits of the font size and line height, so the values above are used.
        return ENABLED ? mask & ~LABEL_TEXT_DEFAULT_BITS : mask;
    }

    /**
     * Injection point.
     *
     * @param modifier Modifier of a tab row indicator.
     * @param pager    Pager state of the tab row.
     */
    @Nullable
    public static Object getIndicatorModifier(@Nullable Modifier modifier, @Nullable Object pager) {
        if (!ENABLED || modifier == null || pager == null) {
            return modifier;
        }

        try {
            // Other tab rows use the same indicator.
            if ((isCapsuleActive() || isTopBarFilledActive())
                    && pagerRef != null && pagerRef.get() == pager) {
                return modifier.patch_drawWithContent(SelectedPillDraw.INSTANCE);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getIndicatorModifier failure", ex);
        }

        return modifier;
    }

    private static long packSp(float value) {
        return TEXT_UNIT_TYPE_SP | (Float.floatToRawIntBits(value) & 0xFFFFFFFFL);
    }

    private static float getTabsAreaDp() {
        final float density = getDensity();
        final float topBarButtonDiameterDp = getButtonHeightPx(density) / density;
        return Math.max(0, GlassNavigationBarPatch.getScreenWidthDp()
                - 2 * (topBarButtonDiameterDp + GlassNavigationBarPatch.TOP_BAR_BUTTON_GLASS_EXTRA_DP
                        + TOP_BAR_GLASS_GAP_DP));
    }

    private static void drawCapsule(ContentDrawScope scope) {
        final long size = scope.patch_getSize();
        final float width = unpackFirst(size);
        final float height = unpackSecond(size);
        final float marginX = CAPSULE_MARGIN_DP * getDensity();
        final float buttonHeight = GlassNavigationBarPatch.getTopBarButtonGlassHeightPx();
        final float capsuleHeight = (buttonHeight > 0 ? buttonHeight : height) * HEIGHT_PERCENT / 100f;

        tabsHeightPx = height;
        capsuleHeightPx = capsuleHeight;

        GlassNavigationBarPatch.drawTopBarGlass(scope, marginX, (height - capsuleHeight) / 2,
                width - 2 * marginX, capsuleHeight);
    }

    private static void drawSelectedPill(ContentDrawScope scope) {
        if (tabsHeightPx <= 0 || capsuleHeightPx <= 0) {
            return;
        }

        final long size = scope.patch_getSize();
        final float width = unpackFirst(size);
        final float height = unpackSecond(size);
        final float density = getDensity();
        final float left = SELECTED_PILL_INSET_X_DP * density;
        final float pillWidth = width - 2 * left;
        final float pillHeight = capsuleHeightPx - 2 * SELECTED_PILL_INSET_Y_DP * density;
        if (pillWidth <= 0 || pillHeight <= 0) {
            return;
        }

        // The indicator is at the bottom of the tab bar, so center the pill on the tab bar.
        final float top = height - tabsHeightPx / 2 - pillHeight / 2;
        final float radius = Math.min(pillWidth, pillHeight) / 2;

        if (TabStylePatch.isFilled()) {
            final long color = TabStylePatch.getSelectedColor();
            if (color != 0L) {
                GlassNavigationBarPatch.drawPill(scope, left, top, pillWidth, pillHeight, radius, color);
                return;
            }
        }
        GlassNavigationBarPatch.drawPill(scope, left, top, pillWidth, pillHeight, radius);
    }

    /**
     * @return False if the color of the pill is not known yet.
     */
    private static boolean drawFilledSelectedPill(ContentDrawScope scope) {
        final long color = TabStylePatch.getSelectedColor();
        if (color == 0L) {
            return false;
        }

        final long size = scope.patch_getSize();
        final float width = unpackFirst(size);
        final float height = unpackSecond(size);
        final float tabHeight = tabsHeightPx > 0 ? tabsHeightPx : height;
        final float density = getDensity();
        final float fontScale = Resources.getSystem().getConfiguration().fontScale;
        if (!TabStylePatch.computeBounds(width, tabHeight, density, fontScale,
                HEIGHT_PERCENT, getButtonHeightPx(density), PILL_BOUNDS)) {
            return true;
        }

        final float pillWidth = PILL_BOUNDS[2] - PILL_BOUNDS[0];
        final float pillHeight = PILL_BOUNDS[3] - PILL_BOUNDS[1];
        // The indicator is at the bottom of the tab bar, so center the pill on the tab bar.
        final float top = height - tabHeight / 2f - pillHeight / 2f;
        final float radius = Math.min(pillWidth, pillHeight) / 2f;
        GlassNavigationBarPatch.drawPill(scope, PILL_BOUNDS[0], top, pillWidth, pillHeight, radius, color);
        return true;
    }
}
