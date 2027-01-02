/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5272
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.reddit.utils.ComposeUtils.getDensity;
import static app.morphe.extension.reddit.utils.ComposeUtils.pack;
import static app.morphe.extension.reddit.utils.ComposeUtils.unpackFirst;
import static app.morphe.extension.reddit.utils.ComposeUtils.unpackSecond;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Path;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.ChecksSdkIntAtLeast;
import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;

import com.reddit.launch.bottomnav.BottomNavScreen;
import com.reddit.screen.ComposeBottomSheetScreen;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.utils.ComposeUtils;
import app.morphe.extension.reddit.utils.ComposeUtils.ContentDrawScope;
import app.morphe.extension.reddit.utils.ComposeUtils.DrawBehind;
import app.morphe.extension.reddit.utils.ComposeUtils.Modifier;
import app.morphe.extension.reddit.utils.ComposeUtils.MutableState;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.shared.ui.ViewDirection;
import kotlin.jvm.functions.Function0;
import kotlin.jvm.functions.Function1;

@SuppressWarnings("unused")
public final class GlassNavigationBarPatch {

    public enum GlassColor {
        AUTO,
        LIGHT,
        DARK
    }

    public enum GlassStyle {
        TINTED,
        FROSTED
    }

    public enum GlassStrength {
        CLEAR,
        BALANCED,
        SOLID
    }

    public enum GlassSearchButtonSide {
        END,
        START
    }

    public static final class FrostedGlassAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return Settings.GLASS_NAVIGATION_BAR.get()
                    && Settings.GLASS_NAVIGATION_BAR_STYLE.get() == GlassStyle.FROSTED;
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(Settings.GLASS_NAVIGATION_BAR, Settings.GLASS_NAVIGATION_BAR_STYLE);
        }
    }

    /**
     * Reddit theme colors.
     */
    public interface NeutralColors {
        // Methods are added during patching.

        /**
         * @return Background color of the feed and of the navigation bar.
         */
        long patch_getBackground();

        /**
         * @return Background color behind the side rail.
         */
        long patch_getRailBackground();
    }

    /**
     * Label item of a bottom bar button, or a tab item of the bottom bar.
     */
    public interface BarLabel {
        // Method is added during patching.
        String patch_getLabel();
    }

    /**
     * Compose ColumnMeasurePolicy.
     */
    public interface ColumnPolicy {
        // Method is added during patching.

        /**
         * @return RowMeasurePolicy with the same arrangement that centers the content vertically.
         */
        Object patch_newRowPolicy();
    }

    /**
     * Draws a capsule behind the content.
     */
    private static final DrawBehind BAR_CAPSULE_DRAW =
            new DrawBehind("drawBarCapsule", GlassNavigationBarPatch::drawBarCapsule);
    private static final DrawBehind RAIL_CAPSULE_DRAW =
            new DrawBehind("drawRailCapsule", GlassNavigationBarPatch::drawRailCapsule);

    /**
     * Draws nothing, hiding the search field while keeping its layout space.
     */
    private static final class EmptyDraw implements Function1<ContentDrawScope, Object> {
        private static final EmptyDraw INSTANCE = new EmptyDraw();

        private EmptyDraw() {
        }

        @Override
        public Object invoke(ContentDrawScope scope) {
            return null;
        }
    }

    /**
     * Draws glass behind the menu button or the avatar.
     */
    private static final DrawBehind TOP_BAR_BUTTON_DRAW =
            new DrawBehind("drawTopBarButtonGlass", GlassNavigationBarPatch::drawTopBarButtonGlass);

    /**
     * Draws a soft pill behind the selected bottom navigation bar button or side rail button.
     */
    private static final DrawBehind BAR_PILL_DRAW =
            new DrawBehind("drawBarPill", GlassNavigationBarPatch::drawBarPill);

    private static void drawBarPill(ContentDrawScope scope) {
        if (!isBarPillActive()) {
            drawRailPill(scope);
        } else if (!SLIDING_SELECTION || !GlassNavigationBarSlidingPill.isDrawn()) {
            drawNavPill(scope);
        }
    }

    /**
     * Makes the icon and the label of a bottom bar button smaller, in the middle of the button.
     */
    private static final class BarButtonContentDraw implements Function1<ContentDrawScope, Object> {
        private static final BarButtonContentDraw INSTANCE = new BarButtonContentDraw();

        private BarButtonContentDraw() {
        }

        @Override
        public Object invoke(ContentDrawScope scope) {
            Canvas canvas = null;
            int saveCount = 0;

            try {
                final long size = scope.patch_getSize();
                canvas = scope.patch_getCanvas().patch_getNativeCanvas();
                saveCount = canvas.save();
                canvas.scale(BAR_BUTTON_CONTENT_SCALE, BAR_BUTTON_CONTENT_SCALE,
                        unpackFirst(size) / 2, unpackSecond(size) / 2);
            } catch (Exception ex) {
                Logger.printException(() -> "BarButtonContentDraw failure", ex);
            }

            scope.patch_drawContent();

            if (canvas != null) {
                canvas.restoreToCount(saveCount);
            }
            return null;
        }
    }

    /**
     * Keeps the touch ripple of a bottom bar button inside the glass.
     * The icon, the label and the notification badge above the icon fit in the glass,
     * since they are made smaller if the glass is shorter than they are.
     */
    private static final class BarButtonClipDraw implements Function1<ContentDrawScope, Object> {
        private static final BarButtonClipDraw INSTANCE = new BarButtonClipDraw();

        private final Path path = new Path();

        private BarButtonClipDraw() {
        }

        @Override
        public Object invoke(ContentDrawScope scope) {
            Canvas canvas = null;
            int saveCount = 0;

            try {
                if (barCapsuleHeightPx > 0) {
                    final float width = unpackFirst(scope.patch_getSize());
                    final float top = barCapsuleTopPx;
                    final float bottom = barCapsuleTopPx + barCapsuleHeightPx;
                    // The first and last buttons end where the glass ends.
                    final float radius = Math.min(barCapsuleRadiusPx, Math.min(width, bottom - top) / 2);

                    path.rewind();
                    path.addRoundRect(0, top, width, bottom, radius, radius, Path.Direction.CW);
                    canvas = scope.patch_getCanvas().patch_getNativeCanvas();
                    saveCount = canvas.save();
                    canvas.clipPath(path);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "BarButtonClipDraw failure", ex);
            }

            scope.patch_drawContent();

            if (canvas != null) {
                canvas.restoreToCount(saveCount);
            }
            return null;
        }
    }

    /**
     * Click action of the hidden search field.
     */
    private static final class NoClick implements Function0<Object> {
        private static final NoClick INSTANCE = new NoClick();

        private NoClick() {
        }

        @Override
        public Object invoke() {
            return null;
        }
    }

    /**
     * Look of the glass shapes.
     */
    record GlassLook(GlassStrength strength, boolean frosted, int opacityPercent,
                     int shinePercent, int grainPercent) {
    }

    private static final class BarSelection {
        final WeakReference<Object> bar;
        /**
         * Label of the selected button, or null if the bar has none.
         */
        @Nullable
        String label;

        BarSelection(Object bar, @Nullable String label) {
            this.bar = new WeakReference<>(bar);
            this.label = label;
        }
    }

    /**
     * Mask of everything except the alpha of a packed Compose sRGB color.
     */
    private static final long COLOR_WITHOUT_ALPHA_MASK = 0x00FFFFFFFFFFFFFFL;

    /**
     * Chat view source of the Chats tab of the Inbox.
     */
    private static final String CHAT_SOURCE_INBOX = "MessageInbox";
    private static final String FEED_TYPE_CUSTOM = "CUSTOM";

    private static final int GLASS_RGB_DARK = 0x1C1C1E;
    private static final int GLASS_RGB_LIGHT = 0xF2F2F7;

    /**
     * The tint of frosted glass is lighter, so more of the blurred page shows.
     */
    private static final float FROSTED_OPACITY = 0.6f;

    /**
     * Solid glass is at least this opaque.
     */
    private static final int SOLID_MIN_OPACITY_PERCENT = 85;

    /**
     * Corner radius if the ends are not round.
     */
    private static final float CORNER_RADIUS_DP = 18;

    /**
     * Height of the row of buttons. The bar also covers the system navigation bar below it.
     */
    static final float BAR_ROW_HEIGHT_DP = 50;
    private static final float BAR_CAPSULE_HEIGHT_DP = 60;
    private static final float BAR_CAPSULE_INSET_DP = 20;
    static final float BAR_PILL_INSET_DP = 6;
    /**
     * Height of the icon and the label below it in a bottom bar button.
     */
    private static final float BAR_BUTTON_CONTENT_HEIGHT_DP = 44;
    private static final float LABEL_GAP_DP = 6;
    /**
     * Black at 7% opacity.
     */
    private static final long PILL_COLOR_LIGHT = 0x12000000L << 32;
    /**
     * White at 14% opacity.
     */
    private static final long PILL_COLOR_DARK = 0x24FFFFFFL << 32;

    /**
     * A taller system navigation bar has buttons and can be almost opaque.
     */
    private static final float GESTURE_NAVIGATION_MAX_HEIGHT_DP = 32;

    /**
     * Rail height needed for Reddit to show the buttons in the middle of the rail.
     */
    private static final float RAIL_CENTERED_MIN_HEIGHT_DP = 500;
    static final float RAIL_GAP_DP = 12;

    /**
     * Narrower windows show the bottom navigation bar instead of the side rail.
     */
    private static final int SIDE_RAIL_MIN_WIDTH_DP = 600;
    private static final float SEARCH_BUTTON_GAP_DP = 10;

    /**
     * How much larger the glass behind the menu button and the avatar is than the button.
     */
    static final float TOP_BAR_BUTTON_GLASS_EXTRA_DP = 8;

    /**
     * Minimum height of a top bar button. Smaller slots are empty (such as a hidden avatar).
     */
    private static final float MIN_TOP_BAR_BUTTON_DP = 12;

    static final boolean GLASS_ENABLED = Settings.GLASS_NAVIGATION_BAR.get();
    static final int BLUR_PERCENT = SeekBarPreference.clampToRange(Settings.GLASS_NAVIGATION_BAR_BLUR);
    private static final int HEIGHT_PERCENT = SeekBarPreference.clampToRange(Settings.GLASS_NAVIGATION_BAR_HEIGHT);
    private static final int WIDTH_PERCENT = SeekBarPreference.clampToRange(Settings.GLASS_NAVIGATION_BAR_WIDTH);
    /**
     * How much taller the row of buttons is, so a capsule taller than the default fits in it.
     */
    private static final float BAR_ROW_EXTRA_HEIGHT_DP = GLASS_ENABLED
            ? getBarRowExtraHeightDp(HEIGHT_PERCENT)
            : 0;
    /**
     * How far the bottom bar is lifted.
     */
    private static final int POSITION_DP = GLASS_ENABLED
            ? SeekBarPreference.clampToRange(Settings.GLASS_NAVIGATION_BAR_POSITION)
            : 0;
    private static final boolean HIDE_LABELS = GLASS_ENABLED && !Settings.GLASS_NAVIGATION_BAR_SHOW_LABELS.get();
    private static final boolean SELECTED_LABEL_ONLY = GLASS_ENABLED && !HIDE_LABELS
            && Settings.GLASS_NAVIGATION_BAR_LABELS_SELECTED_ONLY.get();
    private static final boolean LABEL_BESIDE_ICON = SELECTED_LABEL_ONLY
            && isLabelBesideIconSupported()
            && Settings.GLASS_NAVIGATION_BAR_LABEL_BESIDE_ICON.get();
    /**
     * Needs the button positions, which are hooked with label beside icon.
     */
    private static final boolean SLIDING_SELECTION = GLASS_ENABLED
            && isLabelBesideIconSupported()
            && Settings.GLASS_NAVIGATION_BAR_SLIDING_SELECTION.get();
    /**
     * How much smaller the icon and the label of a bottom bar button are, so they fit in a shorter pill.
     * An icon without a label below it always fits.
     */
    private static final float BAR_BUTTON_CONTENT_SCALE = GLASS_ENABLED
            ? getBarButtonContentScale(!HIDE_LABELS, LABEL_BESIDE_ICON, HEIGHT_PERCENT)
            : 1;
    private static final boolean SEARCH_BUTTON_ENABLED = GLASS_ENABLED
            && isSearchButtonSupported()
            && Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON.get();
    private static final boolean SEARCH_TAB_ADDED = SEARCH_BUTTON_ENABLED
            && HideNavigationButtonsPatch.isSearchTabAdded();
    private static final boolean SEARCH_BUTTON_AT_START = SEARCH_BUTTON_ENABLED
            && Settings.GLASS_NAVIGATION_BAR_SEARCH_SIDE.get() == GlassSearchButtonSide.START;

    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.S)
    static final boolean FROSTED_ENABLED = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            && GLASS_ENABLED
            && Settings.GLASS_NAVIGATION_BAR_STYLE.get() == GlassStyle.FROSTED
            && BLUR_PERCENT > 0;

    /**
     * Look of the glass of this app start.
     */
    static final GlassLook LOOK = new GlassLook(
            GLASS_ENABLED ? Settings.GLASS_NAVIGATION_BAR_STRENGTH.get() : GlassStrength.CLEAR,
            FROSTED_ENABLED,
            SeekBarPreference.clampToRange(Settings.GLASS_NAVIGATION_BAR_OPACITY),
            GLASS_ENABLED ? SeekBarPreference.clampToRange(Settings.GLASS_NAVIGATION_BAR_SHINE) : 0,
            GLASS_ENABLED ? SeekBarPreference.clampToRange(Settings.GLASS_NAVIGATION_BAR_GRAIN) : 0
    );

    /**
     * If the Reddit theme is dark, which can be different from the system theme.
     */
    private static boolean isDarkTheme;

    /**
     * Opaque background color of the page.
     */
    @ColorInt
    private static int pageColor = Color.BLACK;

    private static boolean isRailCentered;

    /**
     * If the side rail is shown instead of the bottom navigation bar.
     */
    private static boolean isRailShown;

    /**
     * Full glass height of the top bar buttons, in pixels.
     */
    private static float topBarButtonGlassHeightPx;
    private static float railWidthPx;

    /**
     * Height of the bottom bar, including the system navigation bar, in pixels.
     */
    private static float barHeightPx;
    /**
     * Glass of the bottom bar, in pixels from the top of the bar.
     */
    private static float barCapsuleTopPx;
    private static float barCapsuleHeightPx;
    private static float barCapsuleRadiusPx;
    /**
     * Changed to make the bottom bars measure their buttons again, used by label beside icon.
     */
    @Nullable
    private static MutableState barMeasureState;
    private static int barMeasureCount;
    /**
     * If a change of the measure state is posted to the main thread and not done yet.
     */
    private static boolean barMeasureChangePosted;
    /**
     * Selected button of each bottom bar, since each activity has its own bar.
     * A bar is identified by its list of tab items.
     */
    private static final List<BarSelection> barSelections = new ArrayList<>();
    /**
     * Tab items of the bottom bar that composes its buttons while measuring them.
     */
    @Nullable
    private static Object measuringBar;
    /**
     * If the measuring bar composed its buttons. A bar that only measures again keeps its buttons.
     */
    private static boolean measuringBarComposed;
    private static boolean measuringBarHasSelection;
    /**
     * Label of the last selected button, used for a bar that has not composed its buttons yet.
     */
    @Nullable
    private static String lastSelectedBarLabel;
    /**
     * Label of a button that was selected outside a measure pass, until a bar with it measures.
     * The selected button is composed before its bar measures, so the bar uses the new selection
     * at once instead of measuring with the old selection first.
     */
    @Nullable
    private static String pendingBarLabel;
    @Nullable
    private static Object barButtonRowPolicy;
    /**
     * Width of each bottom bar button in the current measure pass, or null to keep the widths.
     */
    @Nullable
    private static int[] barItemWidths;

    private static int navBarInteractionModeResId = -1;

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * @return If the app version supports the search button.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isSearchButtonSupported() {
        return false; // Modified during patching.
    }

    /**
     * @return If the app version supports placing the selected button's label beside its icon.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isLabelBesideIconSupported() {
        return false; // Modified during patching.
    }

    /**
     * Injection point.
     *
     * @return Background color of the navigation bar, and of the area it slides over.
     */
    public static long getBarColor(long color) {
        if (!GLASS_ENABLED) {
            return color;
        }

        updateTheme(color);
        return color & COLOR_WITHOUT_ALPHA_MASK;
    }

    /**
     * Injection point.
     */
    public static float getBarElevation(float elevation) {
        return GLASS_ENABLED ? 0 : elevation;
    }

    /**
     * Injection point.
     *
     * @param draw Draws the line on top of the navigation bar.
     */
    public static Function1<?, ?> getBarDraw(Function1<?, ?> draw) {
        return GLASS_ENABLED ? BAR_CAPSULE_DRAW : draw;
    }

    /**
     * Injection point.
     */
    public static Object getBarModifier(Modifier modifier) {
        try {
            if (!GLASS_ENABLED) {
                return modifier;
            }

            setRailShown(false);

            // The buttons sit inside the capsule, which leaves room for the search button on its side.
            final float side = getSidePadding(getScreenWidthDp(), WIDTH_PERCENT)
                    + BAR_CAPSULE_INSET_DP * WIDTH_PERCENT / 100;
            final float searchSpace = isSearchButtonShown()
                    ? BAR_CAPSULE_HEIGHT_DP * HEIGHT_PERCENT / 100 + SEARCH_BUTTON_GAP_DP
                    : 0;
            final float start = SEARCH_BUTTON_AT_START ? side + searchSpace : side;
            final float end = SEARCH_BUTTON_AT_START ? side : side + searchSpace;
            return modifier.patch_padding(start, 0, end, 0);
        } catch (Exception ex) {
            Logger.printException(() -> "getBarModifier failure", ex);
        }

        return modifier;
    }

    /**
     * Injection point.
     *
     * @param original Height of the bottom navigation bar buttons, in dp.
     */
    public static float getBarRowHeight(float original) {
        return original + BAR_ROW_EXTRA_HEIGHT_DP;
    }

    /**
     * Injection point.
     *
     * @param modifier Modifier of the row of buttons in the bottom navigation bar.
     */
    @Nullable
    public static Object getBarRowModifier(@Nullable Modifier modifier) {
        if (modifier == null || !SLIDING_SELECTION) {
            return modifier;
        }

        try {
            return modifier.patch_drawWithContent(GlassNavigationBarSlidingPill.ROW_DRAW);
        } catch (Exception ex) {
            Logger.printException(() -> "getBarRowModifier failure", ex);
        }

        return modifier;
    }

    /**
     * Injection point.
     *
     * @param modifier Modifier of everything that is behind the navigation bar.
     */
    public static Object getContentModifier(Modifier modifier) {
        return FROSTED_ENABLED
                ? modifier.patch_drawWithContent(GlassNavigationBarBlur.ContentDraw.INSTANCE)
                : modifier;
    }

    /**
     * Injection point.
     * <p>
     * Reddit ends the content of some screens above the navigation bar, which leaves a solid strip
     * behind the floating bar. Only screens with a list at the bottom are changed, since the bar
     * would cover the controls of any other screen.
     *
     * @param original If the content of the screen ends above the navigation bar.
     */
    public static boolean padContentForBottomNav(Object screen, boolean original) {
        if (!original || !isBarPillActive()) {
            return original;
        }

        try {
            return switch (screen.getClass().getName()) {
                case "com.reddit.communitiestab.compose.CommunitiesTabScreen",
                     "com.reddit.communitiestab.CommunitiesTabScreen",
                     "com.reddit.drafts.screen.DraftsScreen",
                     "com.reddit.feeds.history.impl.screen.HistoryFeedScreen",
                     "com.reddit.profile.ui.screens.detail.ProfileDetailsNavTabScreen",
                     "com.reddit.profile.ui.screens.detail.ProfileDetailsScreen",
                     "com.reddit.unifiedinbox.impl.home.UnifiedInboxScreen",
                     "com.reddit.screen.customfeed.customfeed.CustomFeedComposeScreen",
                     "com.reddit.screen.customfeed.customfeed.CustomFeedScreen",
                     "com.reddit.feeds.custom.impl.screen.CustomFeedPostsScreen",
                     "com.reddit.screen.customfeed.host.MyCustomFeedsHostScreen",
                     "com.reddit.screen.customfeed.mine.MyCustomFeedsScreen" -> false;
                default -> true;
            };
        } catch (Exception ex) {
            Logger.printException(() -> "padContentForBottomNav failure", ex);
        }

        return true;
    }

    /**
     * Injection point.
     *
     * @param list My custom feeds list. Reddit adds the height of the system navigation bar to its padding.
     */
    public static void setCustomFeedsListPadding(ViewGroup list) {
        try {
            if (isBarPillActive()) {
                addListBottomPadding(list, 0);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setCustomFeedsListPadding failure", ex);
        }
    }

    /**
     * Injection point.
     *
     * @param list Communities of a custom feed. Reddit adds no padding for the system navigation bar.
     */
    public static void setCustomFeedCommunitiesListPadding(ViewGroup list) {
        try {
            if (isBarPillActive()) {
                // The window insets are not available until the list is attached.
                list.post(() -> addListBottomPadding(list,
                        GlassNavigationBarSearchButton.getNavigationBarInset(list)));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setCustomFeedCommunitiesListPadding failure", ex);
        }
    }

    /**
     * Lets the rows scroll behind the floating bar while the last row can still be scrolled above it.
     */
    private static void addListBottomPadding(ViewGroup list, int navigationBarInset) {
        list.setClipToPadding(false);
        list.setPadding(list.getPaddingLeft(), list.getPaddingTop(), list.getPaddingRight(),
                list.getPaddingBottom() + navigationBarInset + Math.round(getFloatingBarSpacePx(getDensity())));
    }

    /**
     * Injection point.
     *
     * @param original Space below the last post for the system navigation bar, in dp.
     * @param feedType Type of the feed, or null if the feed has none.
     */
    public static float getFeedBottomPadding(float original, @Nullable Enum<?> feedType) {
        try {
            if (feedType != null && FEED_TYPE_CUSTOM.equals(feedType.name()) && isBarPillActive()) {
                final float density = getDensity();
                return original + getFloatingBarSpacePx(density) / density;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getFeedBottomPadding failure", ex);
        }

        return original;
    }

    /**
     * Injection point.
     *
     * @param original Bottom padding of the toast in dp.
     */
    public static float getToastBottomPadding(float original) {
        if (!GLASS_ENABLED) {
            return original;
        }

        try {
            // The bar can scroll back into view before the toast disappears.
            if (isBarPillActive() && GlassNavigationBarSearchButton.canShowBottomNav()) {
                return Math.max(original, (barHeightPx - barCapsuleTopPx + getLift()) / getDensity());
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getToastBottomPadding failure", ex);
        }

        return original;
    }

    /**
     * Injection point.
     *
     * @param modifier Modifier of the create chat button, which is at the bottom of its screen.
     * @param source   Chat view source of the screen of the button.
     */
    public static Object getCreateChatButtonModifier(Modifier modifier, @Nullable Object source) {
        // The bar floats over the Chats tab of the Inbox, so the button is placed above it.
        if (!isBarPillActive()
                || !(source instanceof Enum<?> sourceEnum)
                || !CHAT_SOURCE_INBOX.equals(sourceEnum.name())) {
            return modifier;
        }

        try {
            final float density = getDensity();
            final float barHeight = barHeightPx > 0 ? barHeightPx : getBarRowHeightPx(density);
            return modifier.patch_padding(0, 0, 0, (barHeight + getLift()) / density);
        } catch (Exception ex) {
            Logger.printException(() -> "getCreateChatButtonModifier failure", ex);
        }

        return modifier;
    }

    /**
     * Injection point.
     */
    public static void setRailHeight(float heightDp) {
        isRailCentered = heightDp > RAIL_CENTERED_MIN_HEIGHT_DP;
    }

    /**
     * Injection point.
     *
     * @param slide     How far the bar is slid down while it hides, in pixels.
     * @param barHeight Height of the bar, in pixels.
     */
    public static float getBarSlide(float slide, float barHeight) {
        if (POSITION_DP == 0 && !FROSTED_ENABLED && !SEARCH_BUTTON_ENABLED) {
            return slide;
        }

        try {
            if (barHeight > 0) {
                // The lift decreases while the bar hides, so it still slides fully away.
                slide -= getLift() * (1 - slide / barHeight);
            }
            updateBarOffset(slide, barHeight > 0 && slide >= barHeight);
        } catch (Exception ex) {
            Logger.printException(() -> "getBarSlide failure", ex);
        }

        return slide;
    }

    /**
     * Injection point.
     *
     * @param modifier Modifier of the bar, if it does not hide on the current screen.
     */
    public static Object getStaticBarModifier(Modifier modifier) {
        if (POSITION_DP == 0 && !FROSTED_ENABLED && !SEARCH_BUTTON_ENABLED) {
            return modifier;
        }

        try {
            updateBarOffset(-getLift(), false);

            if (POSITION_DP > 0) {
                return modifier.patch_offset(0, -POSITION_DP);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getStaticBarModifier failure", ex);
        }

        return modifier;
    }

    /**
     * Injection point.
     *
     * @param barHeight Height of the bar, in pixels.
     * @return How far the create button is above the bottom of the screen.
     */
    public static float getCreateButtonOffset(float barHeight) {
        return POSITION_DP == 0 ? barHeight : barHeight + getLift();
    }

    /**
     * Injection point.
     *
     * @return If the buttons show their labels.
     */
    public static boolean showLabel(boolean original) {
        return original && !HIDE_LABELS;
    }

    /**
     * Injection point.
     *
     * @param label    Label item of the bottom bar button.
     * @param selected If the bottom bar button is selected.
     */
    public static void onBarButton(BarLabel label, boolean selected) {
        if (!SLIDING_SELECTION || !selected) {
            return;
        }

        try {
            GlassNavigationBarSlidingPill.setSelected(label.patch_getLabel());
        } catch (Exception ex) {
            Logger.printException(() -> "onBarButton failure", ex);
        }
    }

    /**
     * Injection point.
     *
     * @param label    Label item of the bottom bar button.
     * @param selected If the bottom bar button is selected.
     * @return If the bottom bar button shows its label, when labels are shown.
     */
    public static boolean showBarButtonLabel(BarLabel label, boolean selected) {
        if (isLabelBesideIconActive()) {
            try {
                if (measuringBar == null) {
                    // A button changed outside a measure pass, and its bar is unknown.
                    // The bars measure again, which composes their buttons again.
                    if (selected) {
                        lastSelectedBarLabel = label.patch_getLabel();
                        pendingBarLabel = lastSelectedBarLabel;
                    }
                    measureBarsAgain();
                } else {
                    measuringBarComposed = true;
                    if (selected) {
                        measuringBarHasSelection = true;
                        String text = label.patch_getLabel();
                        if (setBarSelection(measuringBar, text)) {
                            lastSelectedBarLabel = text;
                            measureBarsAgain();
                        }
                    }
                }
            } catch (Exception ex) {
                Logger.printException(() -> "showBarButtonLabel failure", ex);
            }
        }

        return selected || !SELECTED_LABEL_ONLY;
    }

    /**
     * Injection point.
     *
     * @param selected If the bottom navigation bar button is selected.
     * @param modifier Modifier of the bottom navigation bar button.
     */
    @Nullable
    public static Object getBarButtonModifier(boolean selected, @Nullable Modifier modifier) {
        if (modifier == null || !GLASS_ENABLED) {
            return modifier;
        }

        Object drawn = selected
                ? modifier.patch_drawWithContent(BAR_PILL_DRAW)
                : modifier;
        if (!isBarPillActive()) {
            // Side rail buttons span the width of the rail, so clipping them would cut the ripple.
            return drawn;
        }

        return drawn instanceof Modifier drawnModifier
                ? drawnModifier.patch_drawWithContent(BarButtonClipDraw.INSTANCE)
                : drawn;
    }

    /**
     * Injection point.
     *
     * @param modifier Modifier of the bottom navigation bar button, after the modifier that draws its ripple.
     */
    @Nullable
    public static Object getBarButtonContentModifier(@Nullable Modifier modifier) {
        if (modifier == null || BAR_BUTTON_CONTENT_SCALE >= 1 || !isBarPillActive()) {
            return modifier;
        }

        try {
            return modifier.patch_drawWithContent(BarButtonContentDraw.INSTANCE);
        } catch (Exception ex) {
            Logger.printException(() -> "getBarButtonContentModifier failure", ex);
        }

        return modifier;
    }

    /**
     * Injection point.
     *
     * @param original Space above the icon of a bottom navigation bar button, in dp.
     */
    public static float getBarButtonTopSpace(float original) {
        return isBarPillActive() ? 0 : original;
    }

    /**
     * Injection point.
     *
     * @param columnPolicy Measure policy of a bottom bar button.
     * @param selected     If the bottom bar button is selected.
     */
    public static Object getBarButtonPolicy(ColumnPolicy columnPolicy, boolean selected) {
        if (!selected || !isLabelBesideIconActive()) {
            return columnPolicy;
        }

        try {
            if (barButtonRowPolicy == null) {
                barButtonRowPolicy = columnPolicy.patch_newRowPolicy();
            }
            return barButtonRowPolicy;
        } catch (Exception ex) {
            Logger.printException(() -> "getBarButtonPolicy failure", ex);
        }

        return columnPolicy;
    }

    /**
     * Injection point.
     *
     * @param spacer Modifier of the space between the icon and the label of a bottom bar button.
     */
    @Nullable
    public static Object getBarLabelSpacer(@Nullable Modifier spacer) {
        if (spacer == null || !isLabelBesideIconActive()) {
            return spacer;
        }

        try {
            return spacer.patch_padding(LABEL_GAP_DP, 0, 0, 0);
        } catch (Exception ex) {
            Logger.printException(() -> "getBarLabelSpacer failure", ex);
        }

        return spacer;
    }

    /**
     * Injection point.
     *
     * @param widths Width of each bottom bar button, in pixels.
     * @param total  Width of the bottom bar, in pixels.
     * @param items  Tab items of the bottom bar.
     */
    public static void setBarItemWidths(int[] widths, int total, List<?> items) {
        barItemWidths = null;
        measuringBar = null;

        if (!isLabelBesideIconActive()) {
            return;
        }

        try {
            // The bar reads the state while measuring, so it measures again when the state changes.
            getBarMeasureState().patch_getValue();

            final int count = items.size();
            if (count == 0) {
                return;
            }

            measuringBar = items;
            measuringBarComposed = false;
            measuringBarHasSelection = false;

            BarSelection selection = findBarSelection(items);
            String label = selection != null ? selection.label : lastSelectedBarLabel;
            String pending = pendingBarLabel;
            if (pending != null && indexOfBarLabel(items, pending) >= 0) {
                pendingBarLabel = null;
                setBarSelection(items, pending);
                label = pending;
            }
            if (label == null) {
                return;
            }

            final int selectedIndex = indexOfBarLabel(items, label);
            if (selectedIndex >= 0) {
                // The selected button gets two shares of the width.
                final int width = total / (count + 1);
                Arrays.fill(widths, width);
                widths[selectedIndex] = total - width * (count - 1);
                barItemWidths = widths;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setBarItemWidths failure", ex);
        }
    }

    /**
     * @return Index of the tab item with the label, or -1 if the bar has none.
     */
    private static int indexOfBarLabel(List<?> items, String label) {
        for (int i = 0, count = items.size(); i < count; i++) {
            if (label.equals(((BarLabel) items.get(i)).patch_getLabel())) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Injection point.
     *
     * @param original Width of the bottom bar button, in pixels.
     * @param measured Bottom bar buttons that are already measured.
     */
    public static int getBarItemWidth(int original, List<?> measured) {
        // All buttons are composed before the first one is measured.
        if (measuringBar != null && measured.isEmpty()) {
            try {
                // Buttons that did not compose in this pass did not report the selected button,
                // so the bar keeps its selection.
                if (measuringBarComposed && !measuringBarHasSelection) {
                    // A bar that never had a selected button only needs to measure again
                    // if it used the label of another bar.
                    final boolean isNewBar = findBarSelection(measuringBar) == null;
                    if (setBarSelection(measuringBar, null)
                            && (!isNewBar || barItemWidths != null)) {
                        measureBarsAgain();
                    }
                }
            } catch (Exception ex) {
                Logger.printException(() -> "getBarItemWidth failure", ex);
            } finally {
                measuringBar = null;
            }
        }

        int[] widths = barItemWidths;
        return widths == null ? original : widths[measured.size()];
    }

    /**
     * Injection point.
     *
     * @param widths    Width of each bottom bar button, in pixels.
     * @param positions Position of each bottom bar button in the row, filled after this call.
     * @param items     Tab items of the bottom bar.
     */
    public static void setBarItemPositions(int[] widths, int[] positions, List<?> items) {
        if (SLIDING_SELECTION) {
            GlassNavigationBarSlidingPill.setRow(widths, positions, items);
        }
    }

    /**
     * Injection point.
     *
     * @param modifier Modifier of the search field at the top of Home.
     */
    public static Object getSearchFieldModifier(Modifier modifier) {
        return SEARCH_BUTTON_ENABLED
                ? modifier.patch_drawWithContent(EmptyDraw.INSTANCE)
                : modifier;
    }

    /**
     * Injection point.
     *
     * @param action Opens search, if the search field at the top of Home is clicked.
     */
    public static Function0<?> getSearchFieldClick(Function0<?> action) {
        try {
            if (SEARCH_BUTTON_ENABLED) {
                GlassNavigationBarSearchButton.setSearchAction(action);
                return NoClick.INSTANCE;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getSearchFieldClick failure", ex);
        }

        return action;
    }

    /**
     * Injection point.
     *
     * @param modifier Modifier of the menu button or of the avatar at the top of Home.
     */
    public static Object getTopBarButtonModifier(Modifier modifier) {
        return SEARCH_BUTTON_ENABLED
                ? modifier.patch_drawWithContent(TOP_BAR_BUTTON_DRAW)
                : modifier;
    }

    /**
     * @return If the glass of the Home top bar buttons and tabs blurs the feed.
     */
    private static boolean isTopBarFrosted() {
        return FROSTED_ENABLED && SEARCH_BUTTON_ENABLED;
    }

    /**
     * @param modifier Modifier of the Home feed.
     */
    static Object getFeedFrostedModifier(Modifier modifier) {
        return isTopBarFrosted()
                ? modifier.patch_drawWithContent(GlassNavigationBarBlur.FeedDraw.INSTANCE)
                : modifier;
    }

    /**
     * @param modifier Modifier of the Home top bar, outside its graphics layer.
     */
    static Object getTopBarFrostedModifier(Modifier modifier) {
        return isTopBarFrosted()
                ? modifier.patch_drawWithContent(GlassNavigationBarBlur.TopBarDraw.INSTANCE)
                : modifier;
    }

    /**
     * Injection point.
     */
    public static void onScreenAttached(Object screen, @Nullable View view) {
        if (!GLASS_ENABLED) {
            return;
        }

        try {
            if (screen instanceof BottomNavScreen) {
                GlassNavigationBarSearchButton.onBottomNavAttached(view);
            } else if (screen instanceof ComposeBottomSheetScreen) {
                GlassNavigationBarSearchButton.onBottomSheetAttached(screen);
            } else {
                GlassNavigationBarSearchButton.onScreenAttached(screen);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onScreenAttached failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void onScreenDetached(Object screen, @Nullable View view) {
        if (!GLASS_ENABLED) {
            return;
        }

        try {
            if (screen instanceof BottomNavScreen) {
                GlassNavigationBarSearchButton.onBottomNavDetached(view);
            } else if (screen instanceof ComposeBottomSheetScreen) {
                GlassNavigationBarSearchButton.onBottomSheetDetached(screen);
            } else {
                GlassNavigationBarSearchButton.onScreenDetached(screen);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onScreenDetached failure", ex);
        }
    }

    /**
     * Injection point.
     *
     * @param screen Screen of the navigation stack that the app builds the state of,
     *               before {@link #setShowBottomNav(boolean)} is called with its state.
     */
    public static void setComposingScreen(Object screen) {
        if (!GLASS_ENABLED) {
            return;
        }

        try {
            GlassNavigationBarSearchButton.setComposingScreen(screen);
        } catch (Exception ex) {
            Logger.printException(() -> "setComposingScreen failure", ex);
        }
    }

    /**
     * Injection point.
     *
     * @param show If the current screen shows the bottom navigation bar.
     */
    public static void setShowBottomNav(boolean show) {
        if (!GLASS_ENABLED) {
            return;
        }

        try {
            GlassNavigationBarSearchButton.setShowBottomNav(show);
        } catch (Exception ex) {
            Logger.printException(() -> "setShowBottomNav failure", ex);
        }
    }

    /**
     * Injection point.
     *
     * @param modifier Modifier of the column with the buttons of the side rail.
     */
    public static Object getRailModifier(Modifier modifier) {
        if (!GLASS_ENABLED) {
            return modifier;
        }

        setRailShown(true);
        return modifier.patch_drawWithContent(RAIL_CAPSULE_DRAW);
    }

    /**
     * Injection point.
     *
     * @return Color behind the side rail.
     */
    public static long getRailBackground(NeutralColors colors) {
        if (!GLASS_ENABLED) {
            return colors.patch_getRailBackground();
        }

        final long color = colors.patch_getBackground();
        updateTheme(color);
        return color;
    }

    /**
     * @return If search is a round button next to the navigation bar or under the side rail.
     */
    static boolean isSearchButtonEnabled() {
        return SEARCH_BUTTON_ENABLED;
    }

    /**
     * @return If the navigation bar is a glass bar, with the current settings.
     */
    static boolean isGlassBarConfigured() {
        return isPatchIncluded() && Settings.GLASS_NAVIGATION_BAR.get();
    }

    static boolean isSearchButtonConfigured() {
        return isGlassBarConfigured() && isSearchButtonSupported() && Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON.get();
    }

    /**
     * @return If the round search button is shown, which it is not while Search is a navigation bar tab.
     */
    static boolean isSearchButtonShown() {
        return SEARCH_BUTTON_ENABLED && !SEARCH_TAB_ADDED;
    }

    /**
     * @return If the search button is at the start of the bar instead of the end.
     */
    static boolean isSearchButtonAtStart() {
        return SEARCH_BUTTON_AT_START;
    }

    static boolean isBarPillActive() {
        return GLASS_ENABLED && !isRailShown && !isWideWindow();
    }

    private static boolean isLabelBesideIconActive() {
        return LABEL_BESIDE_ICON && isBarPillActive();
    }

    private static MutableState getBarMeasureState() {
        if (barMeasureState == null) {
            barMeasureState = (MutableState) ComposeUtils.newMutableState(barMeasureCount);
        }
        return barMeasureState;
    }

    private static void measureBarsAgain() {
        if (measuringBar == null) {
            changeBarMeasureState();
            return;
        }

        // A bar does not measure again for a state change made while it measures,
        // so the state is changed after the measure pass.
        if (!barMeasureChangePosted) {
            barMeasureChangePosted = true;
            Utils.runOnMainThread(() -> {
                barMeasureChangePosted = false;
                changeBarMeasureState();
            });
        }
    }

    private static void changeBarMeasureState() {
        getBarMeasureState().patch_setValue(++barMeasureCount);
    }

    /**
     * @param label Label of the selected button of the bar, or null if it has none.
     * @return If the bar is new or its selected button changed.
     */
    private static boolean setBarSelection(Object bar, @Nullable String label) {
        BarSelection selection = findBarSelection(bar);
        if (selection == null) {
            barSelections.add(new BarSelection(bar, label));
            return true;
        }
        if (Objects.equals(selection.label, label)) {
            return false;
        }
        selection.label = label;
        return true;
    }

    @Nullable
    private static BarSelection findBarSelection(Object bar) {
        BarSelection found = null;
        Iterator<BarSelection> iterator = barSelections.iterator();
        while (iterator.hasNext()) {
            BarSelection selection = iterator.next();
            Object selectionBar = selection.bar.get();
            if (selectionBar == null) {
                iterator.remove();
            } else if (selectionBar == bar) {
                found = selection;
            }
        }
        return found;
    }

    static float getTopBarButtonGlassHeightPx() {
        return topBarButtonGlassHeightPx;
    }

    /**
     * @return How much smaller the icon and the label of a bottom bar button are drawn.
     */
    static float getBarButtonContentScale(boolean showLabels, boolean labelBesideIcon, int heightPercent) {
        if (!showLabels || labelBesideIcon) {
            return 1;
        }
        return Math.min(1, (BAR_CAPSULE_HEIGHT_DP * heightPercent / 100 - 2 * BAR_PILL_INSET_DP)
                / BAR_BUTTON_CONTENT_HEIGHT_DP);
    }

    /**
     * @return If the buttons of the side rail are centered in a window as tall as this one.
     */
    static boolean isRailCenteredInWindow() {
        return getWindowConfiguration().screenHeightDp > RAIL_CENTERED_MIN_HEIGHT_DP;
    }

    /**
     * @return Width of the side rail in pixels, or 0 if its glass was not drawn yet.
     */
    static float getRailWidthPx() {
        return railWidthPx;
    }

    private static void setRailShown(boolean shown) {
        if (isRailShown != shown) {
            isRailShown = shown;
            if (SEARCH_BUTTON_ENABLED) {
                GlassNavigationBarSearchButton.update();
            }
        }
    }

    /**
     * @return If the window is wide enough for the side rail instead of the bottom navigation bar.
     */
    static boolean isWideWindow() {
        return getScreenWidthDp() >= SIDE_RAIL_MIN_WIDTH_DP;
    }

    static int getScreenWidthDp() {
        return getWindowConfiguration().screenWidthDp;
    }

    private static Configuration getWindowConfiguration() {
        // Split screen windows are narrower than the display.
        Activity activity = Utils.getActivity();
        Context context = activity == null ? Utils.getContext() : activity;
        return context.getResources().getConfiguration();
    }

    /**
     * @param color Packed Compose sRGB color, with the ARGB color in the upper 32 bits.
     */
    private static void updateTheme(long color) {
        final int newPageColor = (int) (color >>> 32) | 0xFF000000;
        final boolean changed = pageColor != newPageColor;
        pageColor = newPageColor;
        isDarkTheme = Color.luminance(pageColor) < 0.5f;

        if (changed && SEARCH_BUTTON_ENABLED) {
            GlassNavigationBarSearchButton.redraw();
        }
    }

    /**
     * @return Space on each side of the navigation bar, in the unit of the width.
     */
    private static float getSidePadding(float width, int widthPercent) {
        return width * (100 - widthPercent) / 200;
    }

    /**
     * @return Space between each side of the bar and the capsule, in pixels.
     */
    static float getCapsuleSidePx(float width, float density, int widthPercent) {
        return getSidePadding(width, widthPercent)
                + BAR_CAPSULE_INSET_DP * density * widthPercent / 100;
    }

    /**
     * @return Height the capsule is drawn at. It does not go behind a system navigation bar with buttons.
     */
    static float getDrawnCapsuleHeightPx(float capsuleHeight, float rowHeight, float lift,
                                         boolean threeButtonNavigation) {
        final float top = (rowHeight - capsuleHeight) / 2;
        return threeButtonNavigation
                ? Math.min(capsuleHeight, rowHeight - top + lift)
                : capsuleHeight;
    }

    /**
     * @return Space the search button takes from the capsule, in pixels. The button is as tall as the capsule.
     */
    static float getSearchButtonSpacePx(float capsuleHeight, float density) {
        return capsuleHeight + SEARCH_BUTTON_GAP_DP * density;
    }

    /**
     * @return How far the bottom bar is lifted, in pixels.
     */
    static float getLift() {
        return POSITION_DP * getDensity();
    }

    /**
     * @param barOffset How far down the bar is moved, in pixels.
     * @param hidden    If the bar is moved off the screen.
     */
    private static void updateBarOffset(float barOffset, boolean hidden) {
        if (FROSTED_ENABLED) {
            GlassNavigationBarBlur.setBarOffset(Math.round(barOffset));
        }
        if (SEARCH_BUTTON_ENABLED) {
            GlassNavigationBarSearchButton.setBarOffset(Math.round(barOffset), hidden);
        }
    }

    private static void drawBarCapsule(ContentDrawScope scope) {
        final long size = scope.patch_getSize();
        final float width = unpackFirst(size);
        final float barHeight = unpackSecond(size);
        final float density = getDensity();
        final float rowHeight = getBarRowHeightPx(density);

        float left = getCapsuleSidePx(width, density, WIDTH_PERCENT);
        final float fullHeight = getBarCapsuleHeightPx(density);
        final float top = (rowHeight - fullHeight) / 2;
        final float height = getDrawnCapsuleHeightPx(fullHeight, rowHeight, getLift(),
                isThreeButtonNavigation(barHeight, rowHeight, density));

        float capsuleWidth = width - 2 * left;
        if (isSearchButtonShown()) {
            // The search button is a circle as tall as the capsule, at the side of the bar.
            GlassNavigationBarSearchButton.setBounds(
                    Math.round(height),
                    Math.round(left),
                    Math.round(barHeight - top - height)
            );

            final float buttonWidth = getSearchButtonSpacePx(height, density);
            capsuleWidth -= buttonWidth;
            if (ViewDirection.isRightToLeft() != SEARCH_BUTTON_AT_START) {
                left += buttonWidth;
            }
        }

        barHeightPx = barHeight;
        barCapsuleTopPx = top;
        barCapsuleHeightPx = height;
        barCapsuleRadiusPx = getCapsuleRadius(capsuleWidth, height, density);

        drawCapsule(scope, left, top, capsuleWidth, height, density, true);
    }

    /**
     * @return If the system navigation bar has three buttons, or null if unknown.
     */
    @SuppressLint("DiscouragedApi")
    @Nullable
    static Boolean isThreeButtonNavigationMode() {
        try {
            Resources res = Utils.getContext().getResources();
            if (navBarInteractionModeResId < 0) {
                navBarInteractionModeResId = res.getIdentifier(
                        "config_navBarInteractionMode", "integer", "android"
                );
            }
            if (navBarInteractionModeResId != 0) {
                // 0 = 3-button, 1 = 2-button, 2 = gestural.
                return res.getInteger(navBarInteractionModeResId) == 0;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "isThreeButtonNavigation failure", ex);
        }
        return null;
    }

    private static boolean isThreeButtonNavigation(float barHeight, float rowHeight, float density) {
        Boolean mode = isThreeButtonNavigationMode();
        if (mode != null) {
            return mode;
        }
        return barHeight - rowHeight > GESTURE_NAVIGATION_MAX_HEIGHT_DP * density;
    }

    private static void drawRailCapsule(ContentDrawScope scope) {
        final long size = scope.patch_getSize();
        final float density = getDensity();
        final float gap = RAIL_GAP_DP * density;
        // If not centered then the buttons use all space below the header.
        final float verticalGap = isRailCentered ? gap : 0;

        railWidthPx = unpackFirst(size);
        final float capsuleWidth = railWidthPx - 2 * gap;
        if (isSearchButtonShown()) {
            // The circle is as wide as the rail capsule and starts where the capsule starts.
            GlassNavigationBarSearchButton.setRailBounds(
                    Math.round(capsuleWidth),
                    Math.round(gap)
            );
        }

        drawCapsule(
                scope,
                gap,
                -verticalGap,
                capsuleWidth,
                unpackSecond(size) + 2 * verticalGap,
                density,
                false
        );
    }

    static float getCapsuleRadius(float width, float height, float density, boolean roundEnds) {
        return roundEnds ? Math.min(width, height) / 2 : CORNER_RADIUS_DP * density;
    }

    private static float getCapsuleRadius(float width, float height, float density) {
        return getCapsuleRadius(width, height, density, Settings.GLASS_NAVIGATION_BAR_ROUND_ENDS.get());
    }

    /**
     * @param hasPageBehind If the page is behind the capsule, and not only a plain color.
     */
    private static void drawCapsule(ContentDrawScope scope, float left, float top, float width,
                                    float height, float density, boolean hasPageBehind) {
        if (width <= 0 || height <= 0) {
            return;
        }

        final float radius = getCapsuleRadius(width, height, density);
        final boolean dark = isGlassDark();
        Canvas canvas = scope.patch_getCanvas().patch_getNativeCanvas();

        GlassNavigationBarEdge.drawShadow(canvas, left, top, width, height, radius, LOOK.strength());

        if (FROSTED_ENABLED && hasPageBehind) {
            GlassNavigationBarBlur.drawBackdrop(scope, left, top, width, height, radius, pageColor);
        }

        scope.patch_drawRoundRect(
                getGlassColor(dark, LOOK),
                pack(left, top),
                pack(width, height),
                pack(radius, radius)
        );

        GlassNavigationBarEdge.drawEdges(canvas, left, top, width, height, radius, dark, LOOK);
    }

    /**
     * Draws a circle, or a pill if the button is wider than tall.
     */
    private static void drawTopBarButtonGlass(ContentDrawScope scope) {
        final long size = scope.patch_getSize();
        final float density = getDensity();
        final float elementHeight = unpackSecond(size);
        if (elementHeight < MIN_TOP_BAR_BUTTON_DP * density) {
            return;
        }

        final float extra = TOP_BAR_BUTTON_GLASS_EXTRA_DP * density;
        final float height = elementHeight + extra;
        final float width = Math.max(unpackFirst(size) + extra, height);
        final float left = (unpackFirst(size) - width) / 2;
        final float top = -extra / 2;

        topBarButtonGlassHeightPx = height;
        drawTopBarGlass(scope, left, top, width, height);
    }

    /**
     * Draws a glass pill behind a top bar element.
     */
    static void drawTopBarGlass(ContentDrawScope scope, float left, float top,
                                float width, float height) {
        if (width <= 0 || height <= 0) {
            return;
        }

        final float radius = height / 2;
        final boolean dark = isGlassDark();
        Canvas canvas = scope.patch_getCanvas().patch_getNativeCanvas();

        GlassNavigationBarEdge.drawShadow(canvas, left, top, width, height, radius, LOOK.strength());

        if (FROSTED_ENABLED) {
            GlassNavigationBarBlur.drawTopBarBackdrop(scope, left, top, width, height, radius);
        }

        scope.patch_drawRoundRect(
                getGlassColor(dark, LOOK),
                pack(left, top),
                pack(width, height),
                pack(radius, radius)
        );

        GlassNavigationBarEdge.drawOutline(canvas, left, top, width, height, radius, dark, LOOK);
    }

    static float getBarRowExtraHeightDp(int heightPercent) {
        return Math.max(0, BAR_CAPSULE_HEIGHT_DP * (heightPercent - 100) / 100);
    }

    /**
     * @return Height of the row of buttons of the bottom bar, in pixels.
     */
    static float getBarRowHeightPx(float density) {
        return (BAR_ROW_HEIGHT_DP + BAR_ROW_EXTRA_HEIGHT_DP) * density;
    }

    /**
     * @return Space the floating bar takes above the system navigation bar, in pixels.
     */
    private static float getFloatingBarSpacePx(float density) {
        return getBarRowHeightPx(density) + getLift();
    }

    static float getBarCapsuleHeightPx(float density, int heightPercent) {
        return BAR_CAPSULE_HEIGHT_DP * density * heightPercent / 100;
    }

    private static float getBarCapsuleHeightPx(float density) {
        return getBarCapsuleHeightPx(density, HEIGHT_PERCENT);
    }

    private static void drawNavPill(ContentDrawScope scope) {
        final long size = scope.patch_getSize();
        if (unpackSecond(size) > 0) {
            drawBarPill(scope, 0, unpackFirst(size));
        }
    }

    static float getPillRadius(float width, float height, float density, boolean roundEnds) {
        return roundEnds
                ? Math.min(width, height) / 2
                : (CORNER_RADIUS_DP - BAR_PILL_INSET_DP) * density;
    }

    /**
     * Draws the pill of a bottom bar button.
     *
     * @param buttonLeft  Left of the button in the scope, in pixels.
     * @param buttonWidth Width of the button, in pixels.
     */
    static void drawBarPill(ContentDrawScope scope, float buttonLeft, float buttonWidth) {
        final float density = getDensity();
        final float inset = BAR_PILL_INSET_DP * density;
        final float pillWidth = buttonWidth - 2 * inset;
        final float pillHeight = getBarCapsuleHeightPx(density) - 2 * inset;
        if (pillWidth <= 0 || pillHeight <= 0) {
            return;
        }

        final float top = (getBarRowHeightPx(density) - pillHeight) / 2;
        final float radius = getPillRadius(pillWidth, pillHeight, density,
                Settings.GLASS_NAVIGATION_BAR_ROUND_ENDS.get());

        drawPill(scope, buttonLeft + inset, top, pillWidth, pillHeight, radius);
    }

    private static void drawRailPill(ContentDrawScope scope) {
        final long size = scope.patch_getSize();
        final float width = unpackFirst(size);
        final float height = unpackSecond(size);
        if (width <= 0 || height <= 0) {
            return;
        }

        // The pill is inset from the rail capsule, which is inset from the rail.
        final float density = getDensity();
        final float inset = BAR_PILL_INSET_DP * density;
        final float sideInset = RAIL_GAP_DP * density + inset;
        final float pillWidth = width - 2 * sideInset;
        final float pillHeight = height - 2 * inset;
        if (pillWidth <= 0 || pillHeight <= 0) {
            return;
        }

        final float radius = getPillRadius(pillWidth, pillHeight, density,
                Settings.GLASS_NAVIGATION_BAR_ROUND_ENDS.get());

        drawPill(scope, sideInset, inset, pillWidth, pillHeight, radius);
    }

    /**
     * Draws a pill behind a selected button or tab.
     */
    static void drawPill(ContentDrawScope scope, float left, float top,
                         float width, float height, float radius) {
        drawPill(scope, left, top, width, height, radius, getPillColor(isGlassDark()));
    }

    static void drawPill(ContentDrawScope scope, float left, float top,
                         float width, float height, float radius, long color) {
        scope.patch_drawRoundRect(
                color,
                pack(left, top),
                pack(width, height),
                pack(radius, radius)
        );
    }

    static long getPillColor(boolean dark) {
        return ThemePatch.getPillColor(dark ? PILL_COLOR_DARK : PILL_COLOR_LIGHT);
    }

    static int getPageColor() {
        return pageColor;
    }

    static long getPackedPageColor() {
        return ((long) pageColor) << 32;
    }

    static boolean isGlassDark(GlassColor color, boolean darkTheme) {
        return switch (color) {
            case AUTO -> darkTheme;
            case LIGHT -> false;
            case DARK -> true;
        };
    }

    static boolean isGlassDark() {
        return isGlassDark(Settings.GLASS_NAVIGATION_BAR_COLOR.get(), isDarkTheme);
    }

    static long getGlassColor(boolean dark, GlassLook look) {
        final int opacityPercent = look.strength() == GlassStrength.SOLID
                ? Math.max(look.opacityPercent(), SOLID_MIN_OPACITY_PERCENT)
                : look.opacityPercent();
        final float opacity = look.frosted() ? FROSTED_OPACITY : 1;
        final long alpha = Math.round(255 * opacityPercent * opacity / 100);
        // Follows the background of the Theme patch, if it is used.
        final int rgb = ThemePatch.getGlassColor(dark ? GLASS_RGB_DARK : GLASS_RGB_LIGHT, dark) & 0xFFFFFF;
        final long argb = (alpha << 24) | rgb;

        return argb << 32;
    }
}
