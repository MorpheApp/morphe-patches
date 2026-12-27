/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2524
 * https://github.com/MorpheApp/morphe-patches/pull/4135
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.theme;

import static app.morphe.extension.shared.StringRef.str;
import static app.morphe.extension.youtube.shared.LithoDrawables.getDrawableView;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.PointF;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.support.v7.widget.RecyclerView;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.Spinner;

import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import com.airbnb.lottie.LottieAnimationView;

import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.CustomBrandingPatch;
import app.morphe.extension.shared.patches.RenderNextElementsPatch;
import app.morphe.extension.shared.patches.SplashAnimationPatch;
import app.morphe.extension.shared.patches.SplashAnimationPatch.SplashScreenAnimationStyle;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.shared.theme.BaseThemePatch;
import app.morphe.extension.shared.theme.ThemeColorPatch;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.ColorLuma;
import app.morphe.extension.shared.ui.ViewParents;
import app.morphe.extension.shared.utils.Bytes;
import app.morphe.extension.shared.utils.StreamUtils;
import app.morphe.extension.youtube.ambientlight.PageAmbientColors;
import app.morphe.extension.youtube.patches.FeedCardLayoutPatch;
import app.morphe.extension.youtube.patches.GlassTopBarPatch;
import app.morphe.extension.youtube.patches.NavigationBarPatch.NavigationBarStyle;
import app.morphe.extension.youtube.patches.VersionCheckPatch;
import app.morphe.extension.youtube.patches.playback.RestoredMiniplayerLabel;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.EngagementPanel;
import app.morphe.extension.youtube.shared.ShortsPlayerState;

@SuppressWarnings("unused")
public class ThemePatch extends BaseThemePatch {
    // Color constants used in relation with litho components.
    private static final int[] WHITE_VALUES = {
            0xFFFFFFFF, // Comments chip background.
            0xFFF9F9F9, // Music related results panel background.
            0xFAFFFFFF, // Video chapters list background.
    };

    /**
     * Background of the comments chips of the old layout, and also of the feed video cards.
     */
    private static final int DARK_CHIP_AND_CARD_COLOR = 0xFF212121;

    /** The gray of YouTube that the feed video cards have on a white page. */
    private static final int LIGHT_CARD_COLOR = 0xFFF2F2F2;

    /** The white of a card that is not themed. Only exact colors are themed, see {@link #getFeedCardColor}. */
    private static final int WHITE_CARD_COLOR = Color.WHITE ^ 0x100;

    /** A white card does not stand out from a page that is darker than it by less than this. */
    private static final int LIGHT_CARD_LUMA_TOLERANCE = 6;

    /** The colors of the last light card and its page that were logged. */
    private static String loggedLightCardColors = "";

    /** The lowest red, green or blue of the colors of the gradient of the feed video cards of the light theme. */
    private static final int LIGHT_CARD_FADE_MIN_CHANNEL = 0xF0;

    private static final int[] DARK_VALUES = {
            0xFF282828, // Explore drawer background.
            DARK_CHIP_AND_CARD_COLOR,
            0xFF181818, // Music related results panel background.
            0xFF0F0F0F, // Comments chip background (new layout).
            0xFA212121, // Video chapters list background.
            0xFF222225, // Flyout sub-menu background.
            0xFF0E0E10, // Playlist content background.
            0xFF09090A, // Watch history chip background.
    };

    private static final int FEED_ID = ResourceUtils.getIdentifier(ResourceType.ID, "results");

    private static final int WATCH_LIST_ID = ResourceUtils.getIdentifier(ResourceType.ID, "watch_list");

    /** The container of a page, which has the background color of the page. */
    private static final int PANE_FRAGMENT_CONTAINER_ID =
            ResourceUtils.getIdentifier(ResourceType.ID, "pane_fragment_container");

    /**
     * The view the app dims the status bar with, drawn over the Shorts player.
     */
    private static final int STATUS_BAR_VIEW_ID = ResourceUtils.getIdentifier(ResourceType.ID, "global_status_bar_view");

    private static final int PIVOT_BAR_ID = ResourceUtils.getIdentifier(ResourceType.ID, "pivot_bar");

    /**
     * The container of the app below the navigation bar, whose background shows around the system navigation
     * buttons.
     */
    private static final int PLAYER_CONTAINER_ID = ResourceUtils.getIdentifier(ResourceType.ID,
            "slim_status_bar_player_container");

    /**
     * The background of a page, such as the gradient a channel page has in its own colors.
     * It is as large as the page, next to the layout of the top bar, and it fades out while the page scrolls.
     */
    private static final int PAGE_BACKGROUND_ID = ResourceUtils.getIdentifier(ResourceType.ID,
            "pane_fragment_background_container");

    /**
     * The container of the navigation bar whose system bars of the Shorts player are colored.
     */
    private static WeakReference<View> shortsSystemBarsContainer = new WeakReference<>(null);

    /**
     * Injection point.
     * <p>
     * The background color the server sends for a page, such as the gray of the home feed with the light theme,
     * replaces the color of the theme. With the color of the app itself, the page keeps it as unpatched,
     * and the feed video cards stand out from it. A white light theme keeps it too, because the white feed
     * video cards that YouTube sends with it would not stand out from a white page.
     */
    public static boolean usePageServerBackgroundColor(boolean original) {
        return original && (ThemeColorPatch.isAppDefaultColor() || ThemeColorPatch.isWhiteLightColor());
    }

    /**
     * Injection point.
     * <p>
     * The flags that leave the top bar, the tabs bar and the header of a page without the background
     * of the theme. On a feed page that glows with Interface ambient colors, the glow goes
     * on below them, as the app has it. The same goes for a page with the glass top bar.
     * Other pages keep the background of the theme.
     */
    public static boolean useTransparentTopBar(boolean original) {
        return original && (GlassTopBarPatch.isTopBarGlass() || PageAmbientColors.hasTransparentTopBar());
    }

    /**
     * Injection point.
     * <p>
     * Without this flag, the header of the top bar is given the background of the theme when it is made.
     * No page is shown yet then, so the flag is left on for the glass top bar.
     */
    public static boolean usePageTransitionTopBarBackground(boolean original) {
        return original && (GlassTopBarPatch.isEnabled() || PageAmbientColors.hasTransparentTopBar());
    }

    /**
     * Injection point.
     * <p>
     * When the transparent top bar flags are turned off for the tabs bar, a transparent color
     * from a page with a server background would be made opaque black ({@code 0 | 0xFF000000}).
     */
    @ColorInt
    public static int getTabsBarColor(@ColorInt int color) {
        return color == Color.TRANSPARENT ? ThemeUtils.getAppBackgroundColor() : color;
    }

    /**
     * Injection point.
     * <p>
     * Called after the app gives the tabs bar of a page its color. The tabs bar gets the colors of the page
     * background behind it, otherwise it is a plain stripe over the gradient of a channel page.
     */
    public static void setTabsBarPageBackground(View tabsBar) {
        try {
            // Interface ambient colors hides the background of the page and draws its own glow below the tabs bar.
            if (PAGE_BACKGROUND_ID != 0 && !Settings.INTERFACE_AMBIENT_COLORS.get()
                    // The app gives a new color to the same drawable.
                    && tabsBar.getBackground() instanceof ColorDrawable background
                    && !(background instanceof TabsBarBackground)) {
                tabsBar.setBackground(new TabsBarBackground(tabsBar, background.getColor()));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setTabsBarPageBackground failure", ex);
        }
    }

    /**
     * Draws the part of the page background that is behind the tabs bar. The color of the tabs bar is drawn below it,
     * so the tabs bar stays opaque and does not show the previous page while its page slides in.
     */
    private static final class TabsBarBackground extends ColorDrawable
            implements View.OnAttachStateChangeListener, ViewTreeObserver.OnPreDrawListener {
        private final View tabsBar;
        private final int[] tabsBarLocation = new int[2];
        private final int[] pageLocation = new int[2];
        private WeakReference<View> pageBackgroundRef = new WeakReference<>(null);
        private int pageBackgroundChildren;
        private int offsetX;
        private int offsetY;

        TabsBarBackground(View tabsBar, @ColorInt int color) {
            super(color);
            this.tabsBar = tabsBar;
            tabsBar.addOnAttachStateChangeListener(this);
            if (tabsBar.isAttachedToWindow()) {
                onViewAttachedToWindow(tabsBar);
            }
        }

        @Override
        public void onViewAttachedToWindow(View view) {
            view.getViewTreeObserver().addOnPreDrawListener(this);
        }

        @Override
        public void onViewDetachedFromWindow(View view) {
            view.getViewTreeObserver().removeOnPreDrawListener(this);
        }

        /**
         * The tabs bar moves over the page background while the page scrolls, without being drawn again.
         */
        @Override
        public boolean onPreDraw() {
            if (tabsBar.getBackground() != this) {
                // The app gave the tabs bar another background.
                tabsBar.removeOnAttachStateChangeListener(this);
                tabsBar.getViewTreeObserver().removeOnPreDrawListener(this);
                return true;
            }

            View pageBackground = pageBackgroundRef.get();
            if (pageBackground == null || !pageBackground.isAttachedToWindow()) {
                pageBackground = findPageBackground();
                pageBackgroundRef = new WeakReference<>(pageBackground);
            }
            int children = 0;
            if (pageBackground instanceof ViewGroup group && group.getVisibility() == View.VISIBLE) {
                children = group.getChildCount();
                tabsBar.getLocationInWindow(tabsBarLocation);
                group.getLocationInWindow(pageLocation);
            }
            final int x = pageLocation[0] - tabsBarLocation[0];
            final int y = pageLocation[1] - tabsBarLocation[1];
            if (children != pageBackgroundChildren || x != offsetX || y != offsetY) {
                pageBackgroundChildren = children;
                offsetX = x;
                offsetY = y;
                invalidateSelf();
            }
            return true;
        }

        /**
         * Only the page of the tabs bar is searched, and not the other pages, which are in layouts of their own.
         */
        @Nullable
        private View findPageBackground() {
            for (ViewParent parent = tabsBar.getParent(); parent instanceof ViewGroup group; parent = parent.getParent()) {
                for (int i = 0, count = group.getChildCount(); i < count; i++) {
                    View child = group.getChildAt(i);
                    if (child.getId() == PAGE_BACKGROUND_ID) {
                        return child;
                    }
                }
            }
            return null;
        }

        @Override
        public void draw(Canvas canvas) {
            super.draw(canvas);

            View pageBackground = pageBackgroundRef.get();
            if (pageBackground != null && pageBackgroundChildren > 0) {
                final int save = canvas.save();
                canvas.clipRect(getBounds());
                canvas.translate(offsetX, offsetY);
                pageBackground.draw(canvas);
                canvas.restoreToCount(save);
            }
        }
    }

    /**
     * Backgrounds with a color of the feed video cards, whose color was chosen before their view was added to a window,
     * see {@link #onBackgroundDraw}.
     */
    private static final Set<Drawable> unattachedCardBackgrounds =
            Collections.newSetFromMap(Collections.synchronizedMap(new WeakHashMap<>()));

    /**
     * Injection point.
     * <p>
     * Called with the original color of a Litho background drawable, before {@link #getValue(int)}.
     * The feed video cards keep their color, otherwise they are not visible on the feed background.
     */
    @ColorInt
    public static int getFeedCardColor(Drawable drawable, @ColorInt int color) {
        try {
            final boolean isDarkCard = color == DARK_CHIP_AND_CARD_COLOR && keepsFeedCardColors();
            if (!isDarkCard && !(color == Color.WHITE && changesLightFeedCards())) {
                return color;
            }
            View view = getDrawableView(drawable);
            if (view == null || !view.isAttachedToWindow()) {
                unattachedCardBackgrounds.add(drawable);
            } else if (!isDarkCard) {
                return getLightFeedCardColor(view);
            } else if (isFeedItem(view)) {
                // Only exact colors are themed, and the lowest bit of green is not visible.
                return color ^ 0x100;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getFeedCardColor failure", ex);
        }
        return color;
    }

    /**
     * Injection point.
     * <p>
     * Called before a Litho background drawable is drawn. Its color is chosen when its bounds change, but the next
     * items of a list are prepared before they are added to the list, and only then it is known if a background
     * is in a feed video card.
     *
     * @return If the color has to be chosen again before the background is drawn.
     */
    public static boolean onBackgroundDraw(Drawable drawable) {
        return !unattachedCardBackgrounds.isEmpty() && unattachedCardBackgrounds.remove(drawable);
    }

    /**
     * Injection point.
     * <p>
     * Called with the original color of a RenderNext background paint unit, before {@link #getValue(int)}.
     * The feed video cards keep their color, as with {@link #getFeedCardColor}.
     */
    @ColorInt
    public static int getRenderNextFeedCardColor(Object unit, @ColorInt int color) {
        try {
            if (color == DARK_CHIP_AND_CARD_COLOR
                    && keepsFeedCardColor(RenderNextElementsPatch.getBackgroundView(unit))) {
                return color ^ 0x100;
            }
            if (color == Color.WHITE) {
                return getLightFeedCardColor(RenderNextElementsPatch.getBackgroundView(unit));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getRenderNextFeedCardColor failure", ex);
        }
        return color;
    }

    /**
     * The feed cards of the light theme are white. YouTube shows them on a page with a gray that the server sends,
     * but older app versions and other pages have the white of the theme, and there the cards have the gray.
     *
     * @param view The view that draws a white background.
     * @return The color of the background, before it is themed.
     */
    @ColorInt
    private static int getLightFeedCardColor(@Nullable View view) {
        if (!changesLightFeedCards() || !isFeedItem(view)) {
            return Color.WHITE;
        }
        int pageColor = ThemeUtils.getThemeLightColor();
        for (View current = view; current != null; current = ViewParents.parentOf(current)) {
            if (current.getId() == PANE_FRAGMENT_CONTAINER_ID) {
                if (current.getBackground() instanceof ColorDrawable page && Color.alpha(page.getColor()) == 0xFF) {
                    pageColor = page.getColor();
                }
                break;
            }
        }
        final int cardColor = ColorLuma.of(Color.WHITE) - ColorLuma.of(pageColor) <= LIGHT_CARD_LUMA_TOLERANCE
                ? LIGHT_CARD_COLOR
                : WHITE_CARD_COLOR;
        if (Logger.isDebugEnabled()) {
            String colors = String.format("Light feed card: #%06X, page: #%06X, theme: #%06X", cardColor & 0xFFFFFF,
                    pageColor & 0xFFFFFF, ThemeUtils.getThemeLightColor() & 0xFFFFFF);
            if (!colors.equals(loggedLightCardColors)) {
                loggedLightCardColors = colors;
                Logger.printDebug(() -> colors);
            }
        }
        return cardColor;
    }

    /**
     * @return If the feed video cards of the light theme have a color that stands out from the page.
     */
    private static boolean changesLightFeedCards() {
        return !Utils.isDarkModeEnabled() && FeedCardLayoutPatch.usesCardLayout();
    }

    /**
     * @return If the feed video cards keep their color with a theme color.
     */
    private static boolean keepsFeedCardColors() {
        return !ThemeColorPatch.isAppDefaultColor()
                // A feed without cards has this color only in places that are themed,
                // such as the header of the Shorts shelf.
                && (!FeedCardLayoutPatch.isPatchIncluded() || FeedCardLayoutPatch.feedShowsCards());
    }

    /**
     * @return If the view that draws a color is in a feed video card, which keeps its color with a theme color.
     */
    private static boolean keepsFeedCardColor(@Nullable View view) {
        return keepsFeedCardColors() && isFeedItem(view);
    }

    /**
     * Injection point.
     * <p>
     * The Shorts player is always dark, so its status bar and navigation bar get the dark theme color,
     * whatever theme the app shows. The app draws the player behind the status bar with a black background,
     * gives the navigation bar a plain color, which with the light theme is a dark color of its own, and
     * shows the background of the app below the navigation bar, around the system navigation buttons.
     * The view the app dims the status bar with is empty and drawn over the player, and the app keeps writing
     * the dimming into its background, so the color is its foreground.
     * With the dark color of the app, the bars keep the colors of the app.
     * The icons of the status bar follow the color, see {@link #setShortsStatusBarIcons(View, boolean, Boolean, int)}.
     * The opaque navigation bar style paints the bars itself.
     */
    public static void setShortsSystemBarsColor(View bottomBarContainer) {
        try {
            if (Settings.NAVIGATION_BAR_STYLE.get() == NavigationBarStyle.OPAQUE
                    || bottomBarContainer == shortsSystemBarsContainer.get()) {
                return;
            }
            shortsSystemBarsContainer = new WeakReference<>(bottomBarContainer);

            final boolean appDarkColor = ThemeColorPatch.isAppDefaultDarkColor();
            final int color = appDarkColor ? Color.BLACK : ThemeUtils.getThemeDarkColor();
            View root = bottomBarContainer.getRootView();

            View statusBarView = root.findViewById(STATUS_BAR_VIEW_ID);
            if (statusBarView != null) {
                Drawable foreground = appDarkColor ? null : new ColorDrawable(color);
                // The icons the app showed before they were changed for the Shorts player.
                Boolean[] appDarkIcons = {null};
                statusBarView.getViewTreeObserver().addOnPreDrawListener(() -> {
                    final boolean open = ShortsPlayerState.isOpen();
                    if (foreground != null) {
                        Drawable current = statusBarView.getForeground();
                        if (open && current != foreground) {
                            statusBarView.setForeground(foreground);
                        } else if (!open && current == foreground) {
                            statusBarView.setForeground(null);
                        }
                    }
                    // With the light theme the app covers the status bar with a translucent white, which only
                    // a white page hides.
                    if (statusBarView.getBackground() instanceof ColorDrawable background
                            && (background.getColor() | 0xFF000000) == Color.WHITE
                            && background.getColor() != Color.WHITE
                            && !Utils.isDarkModeEnabled() && !ThemeColorPatch.isAppDefaultColor()) {
                        ((ColorDrawable) background.mutate()).setColor((background.getColor() & 0xFF000000)
                                | (ThemeUtils.getThemeLightColor() & 0x00FFFFFF));
                    }
                    appDarkIcons[0] = setShortsStatusBarIcons(statusBarView, open, appDarkIcons[0], color);
                    return true;
                });
            }

            if (appDarkColor) {
                return;
            }

            View pivotBar = bottomBarContainer.findViewById(PIVOT_BAR_ID);
            if (pivotBar != null) {
                // Only a plain color, so the background of other navigation bar styles, such as the glass, stays.
                keepShortsBackground(pivotBar, color, true);
            }

            View playerContainer = root.findViewById(PLAYER_CONTAINER_ID);
            if (playerContainer != null) {
                keepShortsBackground(playerContainer, color, false);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setShortsSystemBarsColor failure", ex);
        }
    }

    /**
     * Gives a view the dark theme color as its background while the Shorts player is open.
     *
     * @param plainColorOnly If only a plain color background of the app is replaced.
     */
    private static void keepShortsBackground(View view, @ColorInt int color, boolean plainColorOnly) {
        Drawable background = new ColorDrawable(color);
        // The background the app gave the view, put back when the Shorts player closes,
        // in case the app does not give the view a new one.
        Drawable[] appBackground = {null};
        view.getViewTreeObserver().addOnPreDrawListener(() -> {
            Drawable current = view.getBackground();
            if (ShortsPlayerState.isOpen()) {
                if (current != background && (!plainColorOnly || current instanceof ColorDrawable)) {
                    appBackground[0] = current;
                    view.setBackground(background);
                }
            } else if (current == background) {
                view.setBackground(appBackground[0]);
            }
            return true;
        });
    }

    /**
     * Gives the status bar the icons with the higher contrast ratio on its color while the Shorts player is open,
     * as defined by WCAG, and gives it the icons the app showed again when the player closes. The app keeps
     * the icons of its theme over the player, such as the dark icons of the light theme over the black player.
     * Also used by the opaque navigation bar style, which paints the status bar black over the Shorts player.
     *
     * @param color        The color behind the status bar while the Shorts player is open.
     * @param appDarkIcons If the app showed dark icons before they were changed for the Shorts player,
     *                     or null if they were not changed.
     * @return The value of appDarkIcons for the next call.
     */
    @Nullable
    @SuppressWarnings("deprecation")
    public static Boolean setShortsStatusBarIcons(View view, boolean shortsOpen, @Nullable Boolean appDarkIcons,
                                                  @ColorInt int color) {
        if (!shortsOpen && appDarkIcons == null) {
            return null;
        }

        final boolean darkIcons;
        if (shortsOpen) {
            // The icons are black or white, and the relative luminance of black is 0.
            final float background = Color.luminance(color) + 0.05f;
            darkIcons = background / 0.05f > 1.05f / background;
        } else {
            darkIcons = appDarkIcons;
        }

        // The same flags as the app writes. WindowInsetsController must not be used, as Android ignores
        // these flags for a window after its first call, and the app can no longer change the icons.
        View decorView = view.getRootView();
        final int flags = decorView.getSystemUiVisibility();
        final boolean currentDarkIcons = (flags & View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR) != 0;
        if (currentDarkIcons != darkIcons) {
            decorView.setSystemUiVisibility(darkIcons
                    ? flags | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                    : flags & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        }

        if (!shortsOpen) {
            return null;
        }
        // The icons of the app are those before the first change.
        if (appDarkIcons == null && currentDarkIcons != darkIcons) {
            return currentDarkIcons;
        }
        return appDarkIcons;
    }

    /**
     * Screens the ambient mode image and its scrim with the dark theme color, see {@link #getCinematicBackgroundColor}.
     */
    @Nullable
    private static ColorMatrixColorFilter cinematicThemeFilter;

    /**
     * Injection point.
     * <p>
     * The view below the ambient mode image of the watch page is always black. 21.47+ shows it behind the whole
     * watch page, where older versions show the background of the theme, so it gets the selected dark theme color.
     * The ambient mode image and its scrim fade to black at their bottom edge, so they are screened with the
     * same color: black becomes the theme color and light colors stay almost the same, so the ambient light
     * fades into the background instead of ending at a black edge.
     */
    @ColorInt
    public static int getCinematicBackgroundColor(FrameLayout container, @ColorInt int color) {
        final boolean themed = color == Color.BLACK && Utils.isDarkModeEnabled()
                && !ThemeColorPatch.isAppDefaultColor();
        if (!themed && cinematicThemeFilter == null) {
            return color;
        }

        try {
            if (cinematicThemeFilter == null) {
                final int theme = ThemeUtils.getThemeDarkColor();
                final float red = Color.red(theme);
                final float green = Color.green(theme);
                final float blue = Color.blue(theme);
                // Screen blend: channel * (1 - theme / 255) + theme.
                cinematicThemeFilter = new ColorMatrixColorFilter(new float[]{
                        1 - red / 255, 0, 0, 0, red,
                        0, 1 - green / 255, 0, 0, green,
                        0, 0, 1 - blue / 255, 0, blue,
                        0, 0, 0, 1, 0
                });
            }

            for (int i = 0, count = container.getChildCount(); i < count; i++) {
                if (container.getChildAt(i) instanceof ImageView image
                        && (themed || image.getColorFilter() == cinematicThemeFilter)) {
                    image.setColorFilter(themed ? cinematicThemeFilter : null);
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getCinematicBackgroundColor failure", ex);
        }

        return themed ? ThemeUtils.getThemeDarkColor() : color;
    }

    /**
     * Injection point.
     * <p>
     * The colors of a linear gradient of an Elements component, which the server gives as values and which
     * are not passed through {@link #getValue(int)} like the colors of the other Litho components.
     * A gradient that fades into a background of the app, such as the fade at the end of the collapsed text
     * of a description, then ends in the selected background color. Each color keeps its own alpha.
     * <p>
     * With the dark theme, only the gradients made while the description panel is open are changed. Elsewhere,
     * the same colors are the colors of things that keep their own color, such as the gradient over the blurred
     * avatar at the bottom of the feed video cards, which fades into the color of the card. With the light theme
     * the cards are white as the background, and get the selected color as well, so the gradient has to match.
     * A layout with cards gives them a color that stands out from the page instead, see {@link #onGradientDraw}.
     *
     * @return The colors, or a new array with the changed colors. The array of the app is not changed,
     *         because the app can use it elsewhere.
     */
    public static int[] getGradientColors(int[] colors) {
        try {
            if (colors == null) {
                return null;
            }
            if (isLightCardFade(colors)) {
                final boolean usesCardLayout = FeedCardLayoutPatch.usesCardLayout();
                if (!usesCardLayout && ThemeColorPatch.isAppDefaultColor()) {
                    return colors;
                }
                int[] cardColors = colors.clone();
                if (usesCardLayout) {
                    // The color of the card depends on the page, which is known when the gradient is drawn.
                    themedCardGradientColors.put(cardColors, colors);
                } else {
                    setColor(cardColors, getValue(Color.WHITE));
                }
                return cardColors;
            }
            if (ThemeColorPatch.isAppDefaultColor() || !EngagementPanel.isDescription()) {
                return colors;
            }

            int[] themedColors = null;
            boolean themedCardColor = false;
            for (int i = 0; i < colors.length; i++) {
                final int color = colors[i];
                final int opaqueColor = color | 0xFF000000;
                final int themedColor = getValue(opaqueColor);
                if (themedColor != opaqueColor) {
                    if (themedColors == null) {
                        themedColors = colors.clone();
                    }
                    themedColors[i] = (color & 0xFF000000) | (themedColor & 0x00FFFFFF);
                    themedCardColor |= opaqueColor == DARK_CHIP_AND_CARD_COLOR;
                }
            }
            if (themedColors != null) {
                if (themedCardColor) {
                    themedCardGradientColors.put(themedColors, colors);
                }
                return themedColors;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getGradientColors failure", ex);
        }
        return colors;
    }

    /**
     * Changes all colors to one color. Each color keeps its own alpha.
     */
    private static void setColor(int[] colors, @ColorInt int color) {
        for (int i = 0; i < colors.length; i++) {
            colors[i] = (colors[i] & 0xFF000000) | (color & 0x00FFFFFF);
        }
    }

    /**
     * @return If the colors fade from the opaque white of the feed video cards of the light theme into a translucent
     *         white, such as over the blurred avatar at the bottom of the cards. The last color is not pure white.
     */
    private static boolean isLightCardFade(int[] colors) {
        if (colors.length < 2 || colors[0] != Color.WHITE || Utils.isDarkModeEnabled()) {
            return false;
        }
        for (int color : colors) {
            if (Math.min(Color.red(color), Math.min(Color.green(color), Color.blue(color))) < LIGHT_CARD_FADE_MIN_CHANNEL) {
                return false;
            }
        }
        return true;
    }

    /**
     * The colors of {@link #getGradientColors(int[])} that have the themed color of the feed video cards,
     * or that fade from a feed video card of the light theme, with the original colors of each.
     * Gradients are created on any thread.
     */
    private static final Map<int[], int[]> themedCardGradientColors =
            Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * Linear gradients of Elements components with the colors of {@link #themedCardGradientColors},
     * see {@link #onGradientDraw}.
     */
    private static final Map<Object, int[]> themedCardGradients =
            Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * Linear gradients of Elements components that fade from transparent into an opaque color, see
     * {@link #setGradientColors}. Gradients are created on any thread.
     */
    private static final Set<Object> backgroundFadeGradients =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    /**
     * The image views that are composited as an eraser of their parent, with the drawable each one shows then.
     * Used on the main thread.
     */
    private static final Map<ImageView, Drawable> backgroundFadeViews = new WeakHashMap<>();

    /**
     * Erases what is under the image view with the alpha of its image, inside the layer of the parent.
     */
    private static final Paint BACKGROUND_FADE_ERASER_PAINT = new Paint();

    static {
        BACKGROUND_FADE_ERASER_PAINT.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
    }

    /**
     * Injection point.
     * <p>
     * Called when a linear gradient of an Elements component is created, with the parameters of its constructor
     * up to its colors, which are the colors of {@link #getGradientColors(int[])}. The parameters before the
     * colors are only passed along because the registers are passed as a range.
     *
     * @param gradient The linear gradient, an app class that is not a {@link android.graphics.Shader}.
     */
    public static void setGradientColors(Object gradient, float angle, @Nullable PointF startPoint,
                                         @Nullable PointF endPoint, int[] colors) {
        try {
            if (colors != null && themedCardGradientColors.containsKey(colors)) {
                themedCardGradients.put(gradient, colors);
            }
            // Other gradients made elsewhere are not changed, see getGradientColors.
            if (EngagementPanel.isDescription() && isBackgroundFade(colors)) {
                backgroundFadeGradients.add(gradient);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setGradientColors failure", ex);
        }
    }

    /**
     * @return If the colors fade from transparent into one opaque color, such as the fade at the end of the
     *         collapsed text of a description into the background of the app.
     */
    private static boolean isBackgroundFade(@Nullable int[] colors) {
        if (colors == null || colors.length < 2 || Color.alpha(colors[0]) != 0
                || Color.alpha(colors[colors.length - 1]) != 0xFF) {
            return false;
        }

        final int rgb = colors[0] & 0x00FFFFFF;
        for (int color : colors) {
            if ((color & 0x00FFFFFF) != rgb) {
                return false;
            }
        }
        return true;
    }

    /**
     * @return If a child of the parent that is drawn before the view overlaps it, such as the text that the fade of
     *         a description is drawn over. A fade that is drawn first, such as the backdrop of a floating button
     *         that fades out the list below it, covers what is behind its parent, which an eraser cannot do.
     */
    @RequiresApi(api = Build.VERSION_CODES.Q)
    private static boolean isDrawnOverSibling(ViewGroup parent, View view) {
        for (int i = 0, count = parent.getChildCount(); i < count; i++) {
            View child = parent.getChildAt(parent.getChildDrawingOrder(i));
            if (child == view) {
                return false;
            }
            if (child.getVisibility() == View.VISIBLE
                    && child.getLeft() < view.getRight() && view.getLeft() < child.getRight()
                    && child.getTop() < view.getBottom() && view.getTop() < child.getBottom()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Changes the colors of a gradient over a feed video card to the color the card has.
     *
     * @param view           The view that draws the gradient.
     * @param colors         The colors the gradient was made with.
     * @param originalColors The colors of the app.
     * @return If the colors changed.
     */
    private static boolean setCardGradientColors(View view, int[] colors, int[] originalColors) {
        if (isLightCardFade(originalColors)) {
            final int cardColor = getValue(getLightFeedCardColor(view));
            if (cardColor == Color.WHITE || cardColor == WHITE_CARD_COLOR) {
                return false;
            }
            setColor(colors, cardColor);
            return true;
        }

        if (!keepsFeedCardColor(view)) {
            return false;
        }
        for (int i = 0; i < colors.length; i++) {
            if ((originalColors[i] | 0xFF000000) == DARK_CHIP_AND_CARD_COLOR) {
                colors[i] = originalColors[i];
            }
        }
        return true;
    }

    /**
     * Injection point.
     * <p>
     * Called before an image of an Elements component is drawn, with the linear gradient that is drawn over it.
     * <p>
     * The fade at the end of the collapsed text of a description is an image over the text with a gradient into
     * the opaque background of the app, with a second image over it with a gradient into the translucent tint of
     * the text box. Painted with a color, the fade only matches a plain background of that color, but the panel
     * of the description can show the ambient mode light or another background through it, and the fade then
     * shows as a band. The image of the fade is composited as an eraser into a layer of its parent instead,
     * so the text fades out to whatever is behind the text box, and the second image puts the tint back.
     * Until the layers are used, from the next frame, and where the eraser cannot be used, the fade is drawn
     * with the colors of {@link #getGradientColors(int[])}.
     * <p>
     * A gradient in a feed video card made while the description panel is open or with the light theme, such as
     * the gradient over the blurred avatar at the bottom of the card, gets the color of the card, see
     * {@link #getFeedCardColor}. Where the image is drawn is known only now, so the color of the card is put
     * into the colors the gradient was made with, and the gradient is made again with them.
     *
     * @return If the colors of the gradient changed, and the gradient has to be made again before it is drawn.
     */
    public static boolean onGradientDraw(Drawable drawable, @Nullable Object gradient) {
        if (gradient == null) {
            return false;
        }

        try {
            int[] colors = themedCardGradients.get(gradient);
            View view = colors == null ? null : getGradientView(drawable);
            if (view != null && view.isAttachedToWindow()) {
                themedCardGradients.remove(gradient);
                int[] originalColors = themedCardGradientColors.remove(colors);
                if (originalColors != null && setCardGradientColors(view, colors, originalColors)) {
                    // It no longer fades into the background, and is not an eraser.
                    backgroundFadeGradients.remove(gradient);
                    return true;
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onGradientDraw card colors failure", ex);
        }

        if (!backgroundFadeGradients.contains(gradient)) {
            return false;
        }

        try {
            if (drawable.getCallback() instanceof RenderNextElementsPatch.ImagePaintUnitInterface unit) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !ThemeColorPatch.isAppDefaultColor()) {
                    setRenderNextBackgroundFade(unit);
                }
                return false;
            }

            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                    || ThemeColorPatch.isAppDefaultColor()
                    || !(drawable.getCallback() instanceof ImageView view)
                    || view.getDrawable() != drawable
                    || backgroundFadeViews.get(view) == drawable
                    || !(view.getParent() instanceof ViewGroup parent)
                    || !isDrawnOverSibling(parent, view)) {
                return false;
            }

            // The eraser only erases inside the parent if the parent has a layer of its own.
            final boolean parentLayer = parent.getLayerType() == View.LAYER_TYPE_NONE;
            if (parentLayer) {
                parent.setLayerType(View.LAYER_TYPE_HARDWARE, null);
            }
            view.setLayerType(View.LAYER_TYPE_HARDWARE, BACKGROUND_FADE_ERASER_PAINT);
            backgroundFadeViews.put(view, drawable);

            // The image view is used again for other images, and the parent can lose its layer.
            ViewTreeObserver observer = view.getViewTreeObserver();
            observer.addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                @Override
                public boolean onPreDraw() {
                    if (view.isAttachedToWindow() && view.getDrawable() == drawable
                            && view.getParent() == parent && parent.getLayerType() != View.LAYER_TYPE_NONE) {
                        return true;
                    }

                    view.setLayerType(View.LAYER_TYPE_NONE, null);
                    if (parentLayer && parent.getLayerType() == View.LAYER_TYPE_HARDWARE) {
                        parent.setLayerType(View.LAYER_TYPE_NONE, null);
                    }
                    backgroundFadeViews.remove(view, drawable);
                    (observer.isAlive() ? observer : view.getViewTreeObserver()).removeOnPreDrawListener(this);
                    return true;
                }
            });
        } catch (Exception ex) {
            Logger.printException(() -> "onGradientDraw failure", ex);
        }
        return false;
    }

    /**
     * The RenderNext image paint units that draw a fade into the background over a text of the same view,
     * with that view, see {@link #drawRenderNextImage}. Used on the main thread.
     */
    private static final Map<Object, WeakReference<View>> renderNextBackgroundFades = new WeakHashMap<>();

    /**
     * If {@link #drawRenderNextImage} draws a paint unit itself.
     */
    private static boolean drawingRenderNextFade;

    /**
     * RenderNext draws the fade as an image of the view that draws the text, so the view gets a layer,
     * inside which the fade is drawn as an eraser.
     */
    @RequiresApi(api = Build.VERSION_CODES.Q)
    private static void setRenderNextBackgroundFade(Object unit) {
        if (renderNextBackgroundFades.containsKey(unit)) {
            return;
        }
        View view = RenderNextElementsPatch.findDrawingView(unit);
        if (view == null || !isDrawnOverUnit(view, unit)) {
            return;
        }
        renderNextBackgroundFades.put(unit, new WeakReference<>(view));

        // The layer is not changed while the view draws.
        view.post(() -> {
            final boolean viewLayer = view.getLayerType() == View.LAYER_TYPE_NONE;
            if (viewLayer) {
                view.setLayerType(View.LAYER_TYPE_HARDWARE, null);
            }

            // The view is used again for other elements.
            ViewTreeObserver observer = view.getViewTreeObserver();
            observer.addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                @Override
                public boolean onPreDraw() {
                    if (view.isAttachedToWindow() && RenderNextElementsPatch.isDrawnBy(view, unit)
                            && view.getLayerType() != View.LAYER_TYPE_NONE) {
                        return true;
                    }

                    if (viewLayer && view.getLayerType() == View.LAYER_TYPE_HARDWARE) {
                        view.setLayerType(View.LAYER_TYPE_NONE, null);
                    }
                    renderNextBackgroundFades.remove(unit);
                    (observer.isAlive() ? observer : view.getViewTreeObserver()).removeOnPreDrawListener(this);
                    return true;
                }
            });
        });
    }

    /**
     * @return If a paint unit that the view draws before the unit overlaps it, such as the text that the fade of
     *         a description is drawn over, see {@link #isDrawnOverSibling}.
     */
    private static boolean isDrawnOverUnit(View view, Object unit) {
        Rect bounds = RenderNextElementsPatch.getBounds(view, unit);
        for (Object drawnUnit : RenderNextElementsPatch.getDrawnUnits(view)) {
            if (drawnUnit == unit) {
                return false;
            }
            if (!RenderNextElementsPatch.isEmptyBackground(drawnUnit)
                    && Rect.intersects(bounds, RenderNextElementsPatch.getBounds(view, drawnUnit))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Injection point.
     * <p>
     * Draws the fade at the end of the collapsed text of a description as an eraser inside the layer
     * of the RenderNext view that draws it, as {@link #onGradientDraw} does for Litho.
     *
     * @return If the paint unit was drawn.
     */
    public static boolean drawRenderNextImage(Object unit, Canvas canvas) {
        if (drawingRenderNextFade || renderNextBackgroundFades.isEmpty()) {
            return false;
        }

        try {
            WeakReference<View> viewRef = renderNextBackgroundFades.get(unit);
            View view = viewRef == null ? null : viewRef.get();
            if (view == null || view.getLayerType() == View.LAYER_TYPE_NONE) {
                return false;
            }

            drawingRenderNextFade = true;
            try {
                final int saveCount = canvas.saveLayer(
                        new RectF(RenderNextElementsPatch.getBounds(view, unit)), BACKGROUND_FADE_ERASER_PAINT);
                RenderNextElementsPatch.drawUnit(unit, canvas);
                canvas.restoreToCount(saveCount);
            } finally {
                drawingRenderNextFade = false;
            }
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "drawRenderNextImage failure", ex);
        }
        return false;
    }

    /**
     * @return The view that draws a gradient drawable, for both Litho and RenderNext.
     */
    @Nullable
    private static View getGradientView(Drawable drawable) {
        return drawable.getCallback() instanceof RenderNextElementsPatch.ImagePaintUnitInterface unit
                ? RenderNextElementsPatch.findDrawingView(unit)
                : getDrawableView(drawable);
    }

    /**
     * @return If the closest list of the view is the feed or the list with the related videos of the watch page.
     *         Items of lists nested in them, such as chips, are not feed items.
     */
    private static boolean isFeedItem(@Nullable View view) {
        while (view != null) {
            View parent = ViewParents.parentOf(view);
            if (parent instanceof RecyclerView recyclerView) {
                final int id = recyclerView.getId();
                return id == FEED_ID || id == WATCH_LIST_ID;
            }
            view = parent;
        }
        return false;
    }

    /**
     * Injection point.
     * <p>
     * Change the color of Litho components.
     * If the color of the component matches one of the values, return the background color.
     *
     * @param originalValue The original color value.
     * @return The new or original color value.
     */
    @ColorInt
    public static int getValue(@ColorInt int originalValue) {
        return processColorValue(originalValue, DARK_VALUES, WHITE_VALUES);
    }

    /**
     * Injection point.
     */
    public static boolean gradientLoadingScreenEnabled(boolean original) {
        return Settings.GRADIENT_LOADING_SCREEN.get();
    }

    /**
     * Injection point.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean useLotteLaunchSplashScreen(boolean original) {
        Logger.printDebug(() -> "Lottie splash screen flag: " + original);
        return true; // Force lottie animation view.
    }

    /**
     * The dark backdrop the glow animation is drawn on.
     */
    @ColorInt
    private static final int RIVE_GLOW_ORIGINAL_BACKGROUND_COLOR = 0xFF09090A;

    /**
     * The backdrop color of the glow animation, as it is written in the Rive file:
     * a color keyframe (property key 88) followed by the ARGB color in little endian order.
     */
    private static final byte[] RIVE_GLOW_BACKGROUND_KEYFRAME = { 0x58, 0x0A, 0x09, 0x09, (byte) 0xFF };

    /**
     * The glow animation is made for a 440 x 956 phone screen, but the app shows only
     * a square in the middle of it, and the glow is cut off at the edges of the square.
     */
    private static final float RIVE_GLOW_ARTBOARD_WIDTH = 440;
    private static final float RIVE_GLOW_ARTBOARD_HEIGHT = 956;

    /**
     * The artboard size of the glow animation, as it is written in the Rive file:
     * the width (property key 7) and height (property key 8), each followed by a little endian float.
     */
    private static final byte[] RIVE_GLOW_ARTBOARD_SIZE = {
            0x07, 0x00, 0x00, (byte) 0xDC, 0x43,
            0x08, 0x00, 0x00, 0x6F, 0x44
    };

    private static final byte RIVE_PROPERTY_KEY_WIDTH = 7;
    private static final byte RIVE_PROPERTY_KEY_HEIGHT = 8;
    private static final byte RIVE_PROPERTY_KEY_ORIGIN_X = 11;
    private static final byte RIVE_PROPERTY_KEY_ORIGIN_Y = 12;

    /**
     * The timeline of the glow animation, as it is written in the Rive file: a linear animation
     * (type 31) named "Timeline 1", 150 frames long, that loops. Its keyed objects follow it.
     * It has no frame rate, so it plays at the default 60 frames per second.
     * Its last keyframe is at frame 108.
     */
    private static final byte[] RIVE_GLOW_TIMELINE = {
            0x1F, 0x37, 0x0A, 'T', 'i', 'm', 'e', 'l', 'i', 'n', 'e', ' ', '1',
            0x39, (byte) 0x96, 0x01, 0x3B, 0x01, 0x00
    };
    private static final int RIVE_GLOW_LAST_FRAME = 108;

    /**
     * Keyframes added to the timeline of the glow animation. The animation starts with a glow
     * that covers the whole screen, and it fades in from the backdrop instead of appearing at once:
     * the artboard (keyed object type 25, object id 0) has its opacity (keyed property type 26,
     * property key 18) go from 0 at frame 0 to 1 at frame 20 (linear keyframes of type 30).
     */
    private static final byte[] RIVE_GLOW_FADE_IN_KEYFRAMES = {
            0x19, 0x33, 0x00, 0x00,
            0x1A, 0x35, 0x12, 0x00,
            0x1E, 0x44, 0x01, 0x46, 0x00, 0x00, 0x00, 0x00, 0x00,
            0x1E, 0x43, 0x14, 0x44, 0x01, 0x46, 0x00, 0x00, (byte) 0x80, 0x3F, 0x00
    };

    /**
     * The key the app keeps the Rive file of a raw resource in memory with, followed by the resource id.
     */
    private static final String RIVE_RAW_RESOURCE_KEY_PREFIX = "raw_res_";

    /**
     * The color the glow animation is drawn on, or 0 if the animation is not shown.
     */
    @ColorInt
    private static volatile int riveGlowBackgroundColor;

    /**
     * The artboard size that fills the screen at the scale the app draws the glow animation with,
     * or 0 to keep the original size.
     */
    private static volatile float riveGlowArtboardWidth;
    private static volatile float riveGlowArtboardHeight;

    /**
     * How long the system splash screen is kept at most while the glow animation loads.
     */
    private static final long RIVE_SPLASH_SCREEN_TIMEOUT_MILLISECONDS = 1500;

    /**
     * How long the system splash screen fades out when the glow animation has drawn.
     */
    private static final long RIVE_SPLASH_SCREEN_FADE_OUT_MILLISECONDS = 300;

    /**
     * Removes the system splash screen that is kept while the glow animation loads,
     * or null if it is not kept. Used on the main thread.
     */
    @Nullable
    private static volatile Runnable riveSplashScreenRemover;

    /**
     * How many frames the glow animation draws before the device is known to support it.
     */
    private static final int RIVE_SPLASH_SCREEN_SUPPORTED_FRAMES = 30;

    /**
     * Values of {@link Settings#RIVE_SPLASH_SCREEN_STATE}. The state is set to failed before the
     * animation starts, and set to played when the animation has drawn. If the app closes in
     * between, it stays failed and the animation is turned off on the next launch.
     * After the animation has played once, it is not checked again.
     */
    private static final int RIVE_SPLASH_SCREEN_STATE_NOT_PLAYED = 0;
    private static final int RIVE_SPLASH_SCREEN_STATE_PLAYED = 1;
    private static final int RIVE_SPLASH_SCREEN_STATE_FAILED = -1;

    /**
     * Frames the glow animation still has to draw before the device is known to support it,
     * or 0 if the animation is not starting.
     */
    private static volatile int riveSplashScreenFramesUntilSupported;

    /**
     * If the activity has not started since the glow animation was set up.
     */
    private static volatile boolean riveSplashScreenFirstStart;

    /**
     * Closes the splash screen when the Rive animation has played,
     * or null if the animation is not waiting for its first frame.
     */
    @Nullable
    private static volatile Runnable riveSplashScreenCloser;

    /**
     * The view the Rive animation is drawn in, until the splash screen starts
     * and the view is made to close the splash screen when tapped.
     */
    private static volatile WeakReference<View> riveSplashScreenView = new WeakReference<>(null);

    /**
     * The duration setting is shown for the Rive styles.
     */
    public static final class RiveSplashScreenDurationAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return isRiveSplashScreenEnabled();
        }
    }

    /**
     * The Morphe Glow 1 animation for the dark theme, which is played in place of the startup
     * animation of the app. It has the same backdrop and artboard size as the glow animation, so it is changed the same
     * way, and it fades in by itself.
     */
    private static final String RIVE_GLOW_MORPHE_1_DARK_RESOURCE = "morphe_startup_animation_glow_1_dark";

    /**
     * The Morphe Glow 1 animation for the light theme, with the same glow colors as the dark theme
     * animation but less bright.
     */
    private static final String RIVE_GLOW_MORPHE_1_LIGHT_RESOURCE = "morphe_startup_animation_glow_1_light";

    /**
     * The Morphe Glow 1 animation for the dark theme with the Morphe play icon,
     * played if the launcher icon is the play icon.
     */
    private static final String RIVE_GLOW_MORPHE_1_PLAY_DARK_RESOURCE = "morphe_startup_animation_glow_1_play_dark";

    /**
     * The Morphe Glow 1 play animation for the light theme, with a less bright glow.
     */
    private static final String RIVE_GLOW_MORPHE_1_PLAY_LIGHT_RESOURCE = "morphe_startup_animation_glow_1_play_light";

    /**
     * The Morphe Glow 2 animation for the dark theme, which is played in place of the startup animation of the app.
     */
    private static final String RIVE_GLOW_MORPHE_2_DARK_RESOURCE = "morphe_startup_animation_glow_2_dark";

    /**
     * The Morphe Glow 2 animation for the light theme, with a less bright glow.
     */
    private static final String RIVE_GLOW_MORPHE_2_LIGHT_RESOURCE = "morphe_startup_animation_glow_2_light";

    /**
     * The Morphe Glow 2 animation for the dark theme with the Morphe play icon,
     * played if the launcher icon is the play icon.
     */
    private static final String RIVE_GLOW_MORPHE_2_PLAY_DARK_RESOURCE = "morphe_startup_animation_glow_2_play_dark";

    /**
     * The Morphe Glow 2 play animation for the light theme, with a less bright glow.
     */
    private static final String RIVE_GLOW_MORPHE_2_PLAY_LIGHT_RESOURCE = "morphe_startup_animation_glow_2_play_light";

    /**
     * The Morphe Glow 2 animations are made for the square view, and have no backdrop.
     */
    private static final float RIVE_GLOW_MORPHE_2_ARTBOARD_WIDTH = 432;
    private static final float RIVE_GLOW_MORPHE_2_ARTBOARD_HEIGHT = 432;

    /**
     * The artboard size of the Morphe Glow 2 animations, as it is written in the Rive file.
     */
    private static final byte[] RIVE_GLOW_MORPHE_2_ARTBOARD_SIZE = {
            0x07, 0x00, 0x00, (byte) 0xD8, 0x43,
            0x08, 0x00, 0x00, (byte) 0xD8, 0x43
    };

    /**
     * The timeline of the Morphe Glow 1 animations, as it is written in the Rive file: a linear
     * animation (type 31) named "Focus", 300 frames long, that loops, and ends with its frame rate
     * (property key 56) of 120 frames per second. Its last keyframe is at frame 188.
     */
    private static final byte[] RIVE_GLOW_MORPHE_1_TIMELINE = {
            0x1F, 0x37, 0x05, 'F', 'o', 'c', 'u', 's',
            0x39, (byte) 0xAC, 0x02, 0x3B, 0x01, 0x38, 0x78
    };
    private static final int RIVE_GLOW_MORPHE_1_LAST_FRAME = 188;

    /**
     * The timeline of the Morphe Glow 2 animations, as it is written in the Rive file: a linear
     * animation (type 31) named "Morphe" that ends with its frame rate (property key 56) of
     * 60 frames per second. Its last keyframe is at frame 78.
     */
    private static final byte[] RIVE_GLOW_MORPHE_2_TIMELINE = {
            0x1F, 0x37, 0x06, 'M', 'o', 'r', 'p', 'h', 'e', 0x38, 0x3C
    };
    private static final int RIVE_GLOW_MORPHE_2_LAST_FRAME = 78;

    /**
     * How long the logo is shown after the Rive animation has ended, until the splash screen closes.
     */
    private static final long RIVE_SPLASH_SCREEN_END_HOLD_MILLISECONDS = 100;

    private static final byte RIVE_PROPERTY_KEY_FPS = 56;

    /**
     * Ends the properties of an object in a Rive file.
     */
    private static final byte RIVE_OBJECT_END = 0;

    private static final boolean DISABLE_RIVE_V1_LIBRARY = isRiveSplashScreenEnabled();

    private static boolean riveSplashScreenCrashChecked;

    private static boolean isRiveSplashScreenEnabled() {
        return SharedYouTubeSettings.SPLASH_SCREEN_STYLE.get().isRive();
    }

    /**
     * If the glow animation of the app is played. Otherwise, the Morphe Glow styles
     * play their own animation in place of the startup animation of the app.
     */
    private static boolean isRiveGlowStyle() {
        return SharedYouTubeSettings.SPLASH_SCREEN_STYLE.get() == SplashScreenAnimationStyle.RIVE_GLOW;
    }

    /**
     * If the animation played has the backdrop and artboard size of the glow animation of the app:
     * the glow animation, or the Morphe Glow 1 animation.
     */
    private static boolean isRiveGlowLayout() {
        SplashScreenAnimationStyle style = SharedYouTubeSettings.SPLASH_SCREEN_STYLE.get();
        return style == SplashScreenAnimationStyle.RIVE_GLOW || style == SplashScreenAnimationStyle.RIVE_GLOW_MORPHE;
    }

    /**
     * Some devices crash when drawing the glow animation, because the Rive renderer
     * uses GPU features they do not have. If the app closed before the animation could draw
     * the last time it started, the animation is turned off. Checked once when the app starts,
     * before this launch shows the animation.
     */
    private static synchronized void checkRiveSplashScreenCrash() {
        if (riveSplashScreenCrashChecked) {
            return;
        }
        riveSplashScreenCrashChecked = true;

        if (Settings.RIVE_SPLASH_SCREEN_STATE.get() == RIVE_SPLASH_SCREEN_STATE_FAILED) {
            Logger.printInfo(() -> "App closed before the glow splash screen could draw, changing splash screen style");
            Settings.RIVE_SPLASH_SCREEN_STATE.save(RIVE_SPLASH_SCREEN_STATE_NOT_PLAYED);
            // The default style can be a Rive animation.
            SharedYouTubeSettings.SPLASH_SCREEN_STYLE.save(SplashAnimationPatch.getDefaultLottieStyle());
            Utils.showToastLong(str("morphe_splash_screen_style_glow_not_supported"));
        }
    }

    /**
     * The Rive file of the splash screen: the glow animation of the app for the glow style,
     * and the startup animation of the light or the dark theme for the Morphe Glow styles.
     */
    private static boolean isRiveSplashScreenFile(int resourceId) {
        if (isRiveGlowStyle()) {
            return resourceId == ResourceUtils.getIdentifier(ResourceType.RAW, "rive_phantom");
        }

        return resourceId == ResourceUtils.getIdentifier(ResourceType.RAW, "rive_startup_animation_light")
                || resourceId == ResourceUtils.getIdentifier(ResourceType.RAW, "rive_startup_animation_dark");
    }

    /**
     * Injection point.
     */
    public static boolean useRiveSplashScreen(boolean original) {
        try {
            if (isRiveSplashScreenEnabled()) {
                checkRiveSplashScreenCrash();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "useRiveSplashScreen failure", ex);
        }

        return isRiveSplashScreenEnabled();
    }

    /**
     * Injection point.
     * <p>
     * The app shows the Rive startup animation only if it uses its original Rive library,
     * and the server can change it to the separate v1 library. The app reads the choice
     * more than once while starting, and all reads must get the same result.
     */
    public static boolean disableRiveV1Library() {
        return DISABLE_RIVE_V1_LIBRARY;
    }

    /**
     * Injection point.
     * <p>
     * 21.39+ plays the glow animation if this is on, and otherwise the startup animation
     * of the light or the dark theme.
     */
    public static boolean useRiveGlowSplashScreen(boolean original) {
        return useRiveSplashScreen(original) && isRiveGlowStyle();
    }

    /**
     * The background color the system drew the splash screen of this launch with.
     *
     * @return The color, or 0 if it is not a color.
     */
    @ColorInt
    private static int getSplashScreenBackgroundColor(Activity activity) throws PackageManager.NameNotFoundException {
        PackageManager packageManager = activity.getPackageManager();

        int themeId = ThemeColorPatch.getLaunchSplashScreenTheme();
        if (themeId == 0) {
            themeId = packageManager.getActivityInfo(activity.getComponentName(), 0).getThemeResource();
        }

        // The system resolves the theme with the configuration of the device,
        // and not with the theme color variant that the contexts of the app use.
        Resources.Theme theme = packageManager
                .getResourcesForApplication(activity.getApplicationInfo())
                .newTheme();
        theme.applyStyle(themeId, true);

        // Android 12+ uses the splash screen background unless it is transparent,
        // and otherwise the window background.
        int[] attributes = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                ? new int[]{android.R.attr.windowBackground, android.R.attr.windowSplashScreenBackground}
                : new int[]{android.R.attr.windowBackground};

        // TypedArray is AutoCloseable only on Android 12+, so it is recycled in finally.
        //noinspection resource
        TypedArray array = theme.obtainStyledAttributes(attributes);
        try {
            for (int i = attributes.length - 1; i >= 0; i--) {
                final int type = array.getType(i);
                if (type >= TypedValue.TYPE_FIRST_COLOR_INT && type <= TypedValue.TYPE_LAST_COLOR_INT) {
                    final int color = array.getColor(i, 0);
                    if (Color.alpha(color) != 0) {
                        return color;
                    }
                }
            }
            return 0;
        } finally {
            array.recycle();
        }
    }

    /**
     * Injection point.
     *
     * @param animationView The view that the Rive animation is drawn in.
     */
    public static void setRiveSplashScreenBackground(View animationView) {
        try {
            if (!isRiveSplashScreenEnabled()) {
                return;
            }
            RestoredMiniplayerLabel.setSplashAnimationView(animationView);
            if (!(animationView.getParent() instanceof View parent)) {
                return;
            }

            Activity activity = Utils.findActivity(animationView.getContext());

            // The glow animation is drawn on the color of the splash screen, so it continues
            // it. The Rive file is changed to use the color when it is read.
            int color = activity != null
                    ? getSplashScreenBackgroundColor(activity)
                    : 0;
            if (Color.alpha(color) != 0xFF) {
                Logger.printDebug(() -> "Splash screen background is not an opaque color");
                color = RIVE_GLOW_ORIGINAL_BACKGROUND_COLOR;
            }

            // The app draws the artboard to cover a square view, so the width of the artboard
            // fits the square. The view is changed to fill the screen, and the artboard is
            // given the shape of the screen at that same scale.
            float artboardWidth = 0;
            float artboardHeight = 0;
            ViewGroup.LayoutParams params = animationView.getLayoutParams();
            if (activity != null && params.width > 0) {
                final float originalArtboardWidth = isRiveGlowLayout()
                        ? RIVE_GLOW_ARTBOARD_WIDTH
                        : RIVE_GLOW_MORPHE_2_ARTBOARD_WIDTH;
                final float artboardUnitsPerPixel = originalArtboardWidth / params.width;
                Rect windowBounds = getWindowBounds(activity);
                artboardWidth = windowBounds.width() * artboardUnitsPerPixel;
                artboardHeight = windowBounds.height() * artboardUnitsPerPixel;

                params.width = ViewGroup.LayoutParams.MATCH_PARENT;
                params.height = ViewGroup.LayoutParams.MATCH_PARENT;
                animationView.setLayoutParams(params);
            } else {
                Logger.printDebug(() -> "Glow animation view is not a fixed size");
            }

            riveGlowArtboardWidth = artboardWidth;
            riveGlowArtboardHeight = artboardHeight;
            riveGlowBackgroundColor = color;
            parent.setBackgroundColor(color);

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && activity != null) {
                keepSplashScreenUntilRiveFrame(activity);
            }

            // Set to played when the animation has drawn, and back to not played if the app is stopped first.
            if (Settings.RIVE_SPLASH_SCREEN_STATE.get() != RIVE_SPLASH_SCREEN_STATE_PLAYED) {
                Settings.RIVE_SPLASH_SCREEN_STATE.save(RIVE_SPLASH_SCREEN_STATE_FAILED);
                riveSplashScreenFramesUntilSupported = RIVE_SPLASH_SCREEN_SUPPORTED_FRAMES;
            }
            riveSplashScreenFirstStart = true;
            riveSplashScreenView = new WeakReference<>(animationView);
        } catch (Exception ex) {
            Logger.printException(() -> "setRiveSplashScreenBackground failure", ex);
        }
    }

    /**
     * The system removes its splash screen when the app has drawn, which is before
     * the glow animation has loaded. The splash screen is instead kept until the
     * animation has drawn, and then it fades out while the animation fades in.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private static void keepSplashScreenUntilRiveFrame(Activity activity) {
        activity.getSplashScreen().setOnExitAnimationListener(splashScreenView -> {
            riveSplashScreenRemover = () -> splashScreenView.animate()
                    .alpha(0)
                    .setDuration(RIVE_SPLASH_SCREEN_FADE_OUT_MILLISECONDS)
                    .withEndAction(splashScreenView::remove);

            // In case the animation never draws.
            Utils.runOnMainThreadDelayed(ThemePatch::removeRiveSplashScreen,
                    RIVE_SPLASH_SCREEN_TIMEOUT_MILLISECONDS);
        });
    }

    private static void removeRiveSplashScreen() {
        Runnable remover = riveSplashScreenRemover;
        if (remover != null) {
            riveSplashScreenRemover = null;
            remover.run();
        }
    }

    /**
     * Injection point.
     * <p>
     * Called for each frame the Rive renderer draws.
     */
    public static void onRiveFrameAvailable() {
        try {
            if (riveSplashScreenRemover != null) {
                Utils.runOnMainThreadNowOrLater(ThemePatch::removeRiveSplashScreen);
            }

            Runnable closer = riveSplashScreenCloser;
            if (closer != null) {
                riveSplashScreenCloser = null;
                Utils.runOnMainThreadDelayed(closer, getRiveSplashScreenDuration());
            }

            final int framesUntilSupported = riveSplashScreenFramesUntilSupported;
            if (framesUntilSupported == 1) {
                riveSplashScreenFramesUntilSupported = 0;
                Settings.RIVE_SPLASH_SCREEN_STATE.save(RIVE_SPLASH_SCREEN_STATE_PLAYED);
            } else if (framesUntilSupported > 1) {
                riveSplashScreenFramesUntilSupported = framesUntilSupported - 1;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onRiveFrameAvailable failure", ex);
        }
    }

    /**
     * Injection point.
     * <p>
     * The glow animation is not drawn while the app is stopped, so it cannot crash the app.
     */
    public static void onSplashScreenStop() {
        try {
            cancelRiveSplashScreenSupportCheck();
        } catch (Exception ex) {
            Logger.printException(() -> "onSplashScreenStop failure", ex);
        }
    }

    /**
     * The animation stops drawing before the device is known to support it,
     * so the next launch checks it again.
     */
    private static void cancelRiveSplashScreenSupportCheck() {
        if (riveSplashScreenFramesUntilSupported > 0) {
            riveSplashScreenFramesUntilSupported = 0;
            Settings.RIVE_SPLASH_SCREEN_STATE.save(RIVE_SPLASH_SCREEN_STATE_NOT_PLAYED);
        }
    }

    /**
     * How long the Rive animation plays from its first frame until the splash screen closes.
     * The animation is sped up or slowed down to end just before then.
     */
    private static long getRiveSplashScreenDuration() {
        return SeekBarPreference.clampToRange(Settings.RIVE_SPLASH_SCREEN_DURATION);
    }

    /**
     * Injection point.
     * <p>
     * The app closes the splash screen after a timeout, in case the animation never draws.
     * The Rive animation is closed when it has played for its duration after the
     * animation has loaded, so the timeout is made long enough for both.
     *
     * @param original The timeout in milliseconds, counted from when the activity is created.
     */
    public static long getSplashScreenTimeout(long original) {
        try {
            if (isRiveSplashScreenEnabled()) {
                return Math.max(original, RIVE_SPLASH_SCREEN_TIMEOUT_MILLISECONDS + getRiveSplashScreenDuration());
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getSplashScreenTimeout failure", ex);
        }
        return original;
    }

    /**
     * Injection point.
     * <p>
     * A home feed that is shown quickly closes the Rive animation before it has drawn
     * anything, so on the first start it closes when it has played for its duration instead.
     * Stopping the app cancels the timeout of the app, and then the home feed closes it as usual.
     * Tapping the animation closes it.
     *
     * @param splashScreen       Removes the splash screen when run.
     * @param riveAnimationShown If the app shows a Rive animation.
     * @return If the home feed does not close the animation.
     */
    public static boolean skipSplashScreenCloseOnHomeFeed(Runnable splashScreen, boolean riveAnimationShown) {
        try {
            if (riveAnimationShown && riveSplashScreenFirstStart) {
                riveSplashScreenFirstStart = false;

                riveSplashScreenCloser = splashScreen;

                View view = riveSplashScreenView.get();
                if (view != null) {
                    view.setOnClickListener(v -> {
                        try {
                            Logger.printDebug(() -> "Rive splash screen tapped");
                            riveSplashScreenCloser = null;
                            // The view is removed and stops drawing.
                            cancelRiveSplashScreenSupportCheck();
                            splashScreen.run();
                        } catch (Exception ex) {
                            Logger.printException(() -> "Rive splash screen click failure", ex);
                        }
                    });
                }
                return true;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "skipSplashScreenCloseOnHomeFeed failure", ex);
        }
        return false;
    }

    private static Rect getWindowBounds(Activity activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return activity.getWindowManager().getCurrentWindowMetrics().getBounds();
        }

        DisplayMetrics metrics = activity.getResources().getDisplayMetrics();
        return new Rect(0, 0, metrics.widthPixels, metrics.heightPixels);
    }

    /**
     * Injection point.
     * <p>
     * The app keeps the Rive file of a raw resource in memory, and the key of the glow animation
     * is changed for each background color, artboard size and logo. Otherwise, a file changed for
     * an earlier launch would be used.
     *
     * @param key The key of a raw resource, which is the prefix followed by the resource id.
     * @return The key to keep the Rive file in memory with.
     */
    public static String getRiveRawResourceKey(String key) {
        try {
            final int backgroundColor = riveGlowBackgroundColor;
            if (backgroundColor != 0
                    && key.startsWith(RIVE_RAW_RESOURCE_KEY_PREFIX)
                    && isRiveSplashScreenFile(Integer.parseInt(key.substring(RIVE_RAW_RESOURCE_KEY_PREFIX.length())))) {
                return key + "_" + Integer.toHexString(backgroundColor)
                        + "_" + riveGlowArtboardWidth + "x" + riveGlowArtboardHeight
                        + "_" + SharedYouTubeSettings.SPLASH_SCREEN_STYLE.get().name()
                        + (CustomBrandingPatch.iconIsPlay() ? "_play" : "")
                        + "_" + getRiveSplashScreenDuration();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getRiveRawResourceKey failure", ex);
        }

        return key;
    }

    /**
     * Injection point.
     * <p>
     * Called when the app reads the Rive file of a raw resource it has not cached yet.
     * The splash screen reads its file after the background and size are set.
     * The Morphe Glow styles play their own animation in place of the startup animation of the app.
     *
     * @param fileBytes  The Rive file of a raw resource, or null if it could not be read.
     * @param resourceId The raw resource the file was read from.
     * @return The Rive file to play.
     */
    @Nullable
    public static byte[] getRiveFile(@Nullable byte[] fileBytes, int resourceId) {
        try {
            final int backgroundColor = riveGlowBackgroundColor;
            if (fileBytes == null || backgroundColor == 0 || !isRiveSplashScreenFile(resourceId)) {
                return fileBytes;
            }

            final float artboardWidth = riveGlowArtboardWidth;
            final float artboardHeight = riveGlowArtboardHeight;
            final boolean resizeArtboard = artboardWidth > 0 && artboardHeight > 0;

            if (!isRiveGlowStyle()) {
                // The app plays the startup animation of the light theme in the light theme.
                final boolean lightTheme = resourceId
                        == ResourceUtils.getIdentifier(ResourceType.RAW, "rive_startup_animation_light");

                if (!isRiveGlowLayout()) {
                    // The Morphe Glow 2 animations have no backdrop, and fade in by themselves.
                    String resourceName;
                    if (CustomBrandingPatch.iconIsPlay()) {
                        resourceName = lightTheme
                                ? RIVE_GLOW_MORPHE_2_PLAY_LIGHT_RESOURCE
                                : RIVE_GLOW_MORPHE_2_PLAY_DARK_RESOURCE;
                    } else {
                        resourceName = lightTheme
                                ? RIVE_GLOW_MORPHE_2_LIGHT_RESOURCE
                                : RIVE_GLOW_MORPHE_2_DARK_RESOURCE;
                    }
                    fileBytes = setRiveFrameRate(
                            readRawResource(ResourceUtils.getIdentifier(ResourceType.RAW, resourceName)),
                            RIVE_GLOW_MORPHE_2_TIMELINE, RIVE_GLOW_MORPHE_2_LAST_FRAME);
                    return resizeArtboard
                            ? setRiveArtboardSize(fileBytes, RIVE_GLOW_MORPHE_2_ARTBOARD_SIZE,
                            RIVE_GLOW_MORPHE_2_ARTBOARD_WIDTH, RIVE_GLOW_MORPHE_2_ARTBOARD_HEIGHT,
                            artboardWidth, artboardHeight)
                            : fileBytes;
                }

                String resourceName;
                if (CustomBrandingPatch.iconIsPlay()) {
                    resourceName = lightTheme
                            ? RIVE_GLOW_MORPHE_1_PLAY_LIGHT_RESOURCE
                            : RIVE_GLOW_MORPHE_1_PLAY_DARK_RESOURCE;
                } else {
                    resourceName = lightTheme
                            ? RIVE_GLOW_MORPHE_1_LIGHT_RESOURCE
                            : RIVE_GLOW_MORPHE_1_DARK_RESOURCE;
                }
                fileBytes = setRiveFrameRate(
                        readRawResource(ResourceUtils.getIdentifier(ResourceType.RAW, resourceName)),
                        RIVE_GLOW_MORPHE_1_TIMELINE, RIVE_GLOW_MORPHE_1_LAST_FRAME);
            }

            if (backgroundColor != RIVE_GLOW_ORIGINAL_BACKGROUND_COLOR) {
                setRiveGlowBackgroundColor(fileBytes, backgroundColor);
            }

            if (resizeArtboard) {
                fileBytes = setRiveArtboardSize(fileBytes, RIVE_GLOW_ARTBOARD_SIZE,
                        RIVE_GLOW_ARTBOARD_WIDTH, RIVE_GLOW_ARTBOARD_HEIGHT, artboardWidth, artboardHeight);
            }

            // The Morphe Glow 1 animation fades in by itself.
            if (!isRiveGlowStyle()) {
                return fileBytes;
            }

            final int timelineIndex = Bytes.indexOf(fileBytes, RIVE_GLOW_TIMELINE, 0);
            if (timelineIndex < 0) {
                Logger.printException(() -> "Could not find the timeline of the glow animation");
                return fileBytes;
            }

            fileBytes = replaceBytes(fileBytes, timelineIndex + RIVE_GLOW_TIMELINE.length, 0,
                    RIVE_GLOW_FADE_IN_KEYFRAMES);
            return setRiveFrameRate(fileBytes, RIVE_GLOW_TIMELINE, RIVE_GLOW_LAST_FRAME);
        } catch (Exception ex) {
            Logger.printException(() -> "getRiveFile failure", ex);
        }

        return fileBytes;
    }

    private static byte[] readRawResource(int resourceId) throws IOException {
        try (InputStream input = Utils.getContext().getResources().openRawResource(resourceId)) {
            return StreamUtils.readBytes(input);
        }
    }

    /**
     * Changes the frame rate of a Rive animation, so its last keyframe is at the end of
     * the duration setting. The runtime finds the time of each keyframe from its frame number
     * and the frame rate, so this changes the speed of the whole animation.
     *
     * @param timelineBytes The timeline as it is written in the Rive file. It ends with its frame rate,
     *                      or with the end of its properties if it plays at the default frame rate.
     * @param lastFrame     The frame of the last keyframe.
     */
    private static byte[] setRiveFrameRate(byte[] fileBytes, byte[] timelineBytes, int lastFrame) {
        final int index = Bytes.indexOf(fileBytes, timelineBytes, 0);
        if (index < 0) {
            Logger.printException(() -> "Could not find the timeline of the Rive animation");
            return fileBytes;
        }

        final long animationMilliseconds = getRiveSplashScreenDuration() - RIVE_SPLASH_SCREEN_END_HOLD_MILLISECONDS;
        final int frameRate = Math.round(lastFrame * 1000f / animationMilliseconds);
        Logger.printDebug(() -> "Rive animation frame rate: " + frameRate);

        // The property key followed by the frame rate as a variable length unsigned integer.
        byte[] frameRateProperty = frameRate < 0x80
                ? new byte[]{RIVE_PROPERTY_KEY_FPS, (byte) frameRate}
                : new byte[]{RIVE_PROPERTY_KEY_FPS, (byte) (frameRate & 0x7F | 0x80), (byte) (frameRate >>> 7)};

        final int end = index + timelineBytes.length;
        if (timelineBytes[timelineBytes.length - 1] == RIVE_OBJECT_END) {
            // Add the frame rate before the end of the properties.
            return replaceBytes(fileBytes, end - 1, 0, frameRateProperty);
        }

        // Replace the frame rate property, which has a one byte value.
        return replaceBytes(fileBytes, end - 2, 2, frameRateProperty);
    }

    private static void setRiveGlowBackgroundColor(byte[] fileBytes, @ColorInt int color) {
        final int index = Bytes.indexOf(fileBytes, RIVE_GLOW_BACKGROUND_KEYFRAME, 0);
        if (index < 0) {
            Logger.printException(() -> "Could not find the background color of the glow animation");
            return;
        }

        // Replace the color after the property key.
        ByteBuffer.wrap(fileBytes, index + 1, Integer.BYTES)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putInt(color);
    }

    /**
     * @param sizeBytes      The width and height of the artboard, as they are written in the Rive file.
     * @param originalWidth  The width of the artboard in the Rive file.
     * @param originalHeight The height of the artboard in the Rive file.
     */
    private static byte[] setRiveArtboardSize(byte[] fileBytes, byte[] sizeBytes,
                                              float originalWidth, float originalHeight,
                                              float width, float height) {
        final int index = Bytes.indexOf(fileBytes, sizeBytes, 0);
        if (index < 0) {
            Logger.printException(() -> "Could not find the artboard size of the Rive animation");
            return fileBytes;
        }

        // The content is drawn from the origin of the artboard, which is a fraction of its size.
        // The origin keeps the content in the middle of the resized artboard.
        final float originX = (width - originalWidth) / 2 / width;
        final float originY = (height - originalHeight) / 2 / height;

        // Each property is a one byte property key followed by a float.
        byte[] artboardProperties = ByteBuffer.allocate(4 * (1 + Float.BYTES))
                .order(ByteOrder.LITTLE_ENDIAN)
                .put(RIVE_PROPERTY_KEY_WIDTH).putFloat(width)
                .put(RIVE_PROPERTY_KEY_HEIGHT).putFloat(height)
                .put(RIVE_PROPERTY_KEY_ORIGIN_X).putFloat(originX)
                .put(RIVE_PROPERTY_KEY_ORIGIN_Y).putFloat(originY)
                .array();

        return replaceBytes(fileBytes, index, sizeBytes.length, artboardProperties);
    }

    private static byte[] replaceBytes(byte[] array, int index, int length, byte[] replacement) {
        final int end = index + length;
        return ByteBuffer.allocate(array.length - length + replacement.length)
                .put(array, 0, index)
                .put(replacement)
                .put(array, end, array.length - end)
                .array();
    }

    /**
     * Injection point.
     * Modern Lottie style animation.
     */
    public static void setSplashAnimationLottie(LottieAnimationView view, int resourceId) {
        try {
            RestoredMiniplayerLabel.setSplashAnimationView(view);
            // The Morphe styles replace the YouTube logo animation with the Morphe one.
            if (SplashAnimationPatch.setBrandedSplashAnimation(view)) {
                return;
            }

            if (!SeekbarColorPatch.isCustomSeekbarColorEnabled()
                    // Black and white animations cannot use color replacements.
                    || SplashAnimationPatch.isMonochrome()) {
                view.patch_setAnimation(resourceId);
                return;
            }

            // The logo animates from the same red the progress bar is drawn with,
            // so only the fixed colors of the progress bar are replaced.
            SplashAnimationPatch.setSplashAnimationFixedColors(view, resourceId, Map.of(
                    "[1,0,0.2,1]", SeekbarColorPatch.getSeekbarColor(),
                    "[1,0.152941176471,0.56862745098,1]", SeekbarColorPatch.getSeekbarAccentColor()
            ));
        } catch (Exception ex) {
            Logger.printException(() -> "setSplashAnimationLottie failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static boolean showSplashScreen(boolean original) {
        final boolean show = SharedYouTubeSettings.SPLASH_SCREEN_STYLE.get()
                != SplashScreenAnimationStyle.DISABLED && original;
        // The removal of the startup animation is only hooked with 21.30 and newer.
        if (VersionCheckPatch.IS_21_30_OR_GREATER) {
            RestoredMiniplayerLabel.setSplashScreenShowing(show);
        }
        return show;
    }

    /**
     * Injection point.
     * <p>
     * Called when the startup animation is removed from the window.
     */
    public static void onSplashScreenRemoved() {
        try {
            RestoredMiniplayerLabel.onSplashScreenRemoved();
        } catch (Exception ex) {
            Logger.printException(() -> "onSplashScreenRemoved failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static int showSplashScreen(int i, int i2) {
        if (SharedYouTubeSettings.SPLASH_SCREEN_STYLE.get() != SplashScreenAnimationStyle.DISABLED || i != i2) {
            return i;
        }
        return i - 1;
    }

    /**
     * Injection point.
     */
    public static int getLoadingScreenType(int original) {
        SplashScreenAnimationStyle style = SharedYouTubeSettings.SPLASH_SCREEN_STYLE.get();

        if (style == SplashScreenAnimationStyle.DISABLED) {
            return original;
        }

        final int replacement = style.style;
        if (original != replacement) {
            Logger.printDebug(() -> "Overriding splash screen style from: "
                    + SplashScreenAnimationStyle.styleFromOrdinal(original) + " to: " + style);
        }

        return replacement;
    }

    /**
     * Injection point.
     */
    public static void overrideSpinnerPopupBackground(View view) {
        try {
            if (view instanceof Spinner spinner) {
                int backgroundColor = ThemeUtils.getAppBackgroundColor();
                spinner.setPopupBackgroundDrawable(new ColorDrawable(backgroundColor));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "overrideSpinnerPopupBackground failure", ex);
        }
    }
}
