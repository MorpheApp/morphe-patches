/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5968
 * https://github.com/MorpheApp/morphe-patches/pull/6375
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.ambientlight;

import static app.morphe.extension.youtube.ambientlight.AmbientColorMath.distance;
import static app.morphe.extension.youtube.ambientlight.AmbientColorMath.withAlpha;
import static app.morphe.extension.youtube.shared.LithoDrawables.getDrawableView;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.support.v7.widget.RecyclerView;
import android.util.LruCache;
import android.view.PixelCopy;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.animation.Animation;
import android.widget.ImageView;
import android.widget.Toolbar;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.BaseVideoInformation;
import app.morphe.extension.shared.patches.RenderNextElementsPatch;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.ColorLuma;
import app.morphe.extension.shared.ui.ColorMix;
import app.morphe.extension.shared.ui.DrawableContainer;
import app.morphe.extension.shared.ui.ThumbnailLoader;
import app.morphe.extension.shared.ui.TranslucentDrawable;
import app.morphe.extension.shared.ui.ViewParents;
import app.morphe.extension.youtube.patches.AmbientModePatch;
import app.morphe.extension.youtube.patches.FeedCardLayoutPatch;
import app.morphe.extension.youtube.patches.GlassTopBarPatch.GlassTopBarDrawable;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.ChannelIds;
import app.morphe.extension.youtube.shared.EngagementPanel;
import app.morphe.extension.youtube.shared.InlinePlayerContainer;
import app.morphe.extension.youtube.shared.NavigationBar;
import app.morphe.extension.youtube.shared.PlayerType;

/**
 * Spreads a glow of the main color of the images of a page from its top.
 * <p>
 * Feed pages (home, subscriptions) take the color of the thumbnails near the top of the screen,
 * and follow them when the page is scrolled. Channel pages take it from the banner and avatar.
 * The search pages, the 'You' tab and its pages, such as the history, the playlists and the downloads,
 * the notifications, the comments a notification opens, the messages and the list of all the
 * subscribed channels glow with the colors of the feed.
 * With its own setting, the watch page glows below the player with the colors of the thumbnail
 * of the video, while YouTube's own Ambient mode is off in the player flyout menu.
 * YouTube's own glow of a page, such as the one of the 'You' tab with the color of the avatar,
 * is hidden, so all pages glow alike.
 * The glow is the background of the whole page with all its tabs, and the page colored
 * backgrounds in it, such as the bar of the tabs, are made transparent.
 */
@SuppressWarnings("unused")
public final class PageAmbientColors {
    private PageAmbientColors() {
    }

    private enum Page {
        NONE, FEED, CHANNEL,
        /**
         * The search pages, the 'You' tab and its pages, the notifications, the comments a
         * notification opens, the messages and the list of all the subscribed channels,
         * which glow with the colors of the feed.
         */
        FEED_COLORED,
        /** The content of the watch page below the player, which glows with the colors of the thumbnail. */
        WATCH,
        /** The comments panel shown over a page, which glows with the colors of that page. */
        PANEL
    }

    /** The settings need an app restart, so they are read once. */
    private static final boolean PAGES_ENABLED = Settings.INTERFACE_AMBIENT_COLORS.get();
    /** Enhanced Ambient mode lights the watch page in its own way, and only one of them can be on. */
    private static final boolean WATCH_ENABLED = Settings.WATCH_PAGE_AMBIENT_COLORS.get()
            && !AmbientLightController.replacesAmbientMode();
    private static final boolean ENABLED = PAGES_ENABLED || WATCH_ENABLED;

    private static final String[] FEED_BROWSE_IDS = {
            "FEwhat_to_watch", "FEsubscriptions", "FEtrending", "FEexplore"
    };
    /**
     * The 'You' tab, the history, the notifications tab, the notifications opened from the top bar,
     * the comments a notification opens, the messages and the list of all the subscribed channels.
     */
    private static final String[] FEED_COLORED_BROWSE_IDS = {
            "FElibrary", "FEhistory", "FEactivity", "FEnotifications_inbox", "FEcomment_stream",
            "FEconnections_inbox", "FEchannels"
    };
    /** The app's value for top bar icons with the color of the theme. */
    private static final int ICON_COLOR_THEME_DEFAULT = 1;
    /** Playlists, also Watch later and Liked videos, are their id after this prefix. */
    private static final String PLAYLIST_BROWSE_ID_PREFIX = "VL";

    /** Images load after the page, so the first color is taken again a few times. */
    private static final long[] FIRST_SAMPLES_MS = {300, 900, 1800, 3200, 5000};
    /** A channel without colors of its own yet, as with a gray avatar, stops glowing. */
    private static final long CHANNEL_NO_COLORS_MS = 3500;
    private static final long[] CHANNEL_SAMPLES_MS = {300, 900, 1800, 3200, 5000, 7500, 10000, 14000};
    /** While a feed is scrolled, its color is taken again this often. */
    private static final long SCROLL_SAMPLE_INTERVAL_MS = 250;
    /** And once more when it stopped. */
    private static final long SCROLL_SAMPLE_DELAY_MS = 150;
    private static final long FADE_MS = 500;
    private static final long CLEAR_DELAY_MS = 120;
    /** The toolbar is drawn again after a page is shown, once the app has set its backgrounds. */
    private static final long[] TOOLBAR_REDRAW_DELAYS_MS = {150, 500};

    /** The eased fall off of the glow: where its strength is the percentage given. */
    private static final float[] VERTICAL_STOPS = {0f, 0.12f, 0.27f, 0.43f, 0.59f, 0.74f, 0.88f, 1f};
    private static final int[] VERTICAL_STRENGTHS = {100, 88, 68, 46, 27, 13, 4, 0};
    private static final float[] CORNER_STOPS = {0f, 0.5f, 1f};
    private static final float[] ACCENT_STOPS = {0f, 0.55f, 1f};
    /** How far down the window the glow reaches, of its height. */
    private static final float REACH = 0.86f;
    /** Width of the readback of the page, in pixels. */
    private static final int SAMPLE_WIDTH = 48;
    /** A new color closer than this to the one shown is not worth a change. */
    private static final int MIN_COLOR_CHANGE = 40;
    /** A background color this close to the page color is taken for the page color. */
    private static final int PAGE_COLOR_DISTANCE = 12;
    /** How deep the view trees of the window and of a page are searched for backgrounds. */
    private static final int MAX_WINDOW_DEPTH = 30;
    private static final int MAX_PAGE_DEPTH = 40;
    /** Status bar scrims are only on the containers near the top of the page tree. */
    private static final int MAX_SCRIM_DEPTH = 5;
    /** The thumbnails of the feeds and the images below them are as wide as the page. */
    private static final float THUMBNAIL_WIDTH_FRACTION = AmbientColorMath.THUMBNAIL_WIDTH_FRACTION;
    private static final float MIN_THUMBNAIL_HEIGHT_FRACTION = AmbientColorMath.MIN_THUMBNAIL_HEIGHT_FRACTION;
    private static final float MAX_BLUR_HEIGHT_FRACTION = AmbientColorMath.MAX_BLUR_HEIGHT_FRACTION;
    private static final int THUMBNAIL_BLUR_GAP = 2;
    /** Where the image below a thumbnail starts to fade out. */
    private static final float BLUR_FADE_START = 0.15f;
    /** Not a blurred image of a thumbnail. */
    private static final int BLUR_NONE = 0;
    /** Right below the thumbnail, the image fades its bottom into the card. */
    private static final int BLUR_BELOW_THUMBNAIL = 1;
    /** Further down, the image is the background of the metadata of the card. */
    private static final int BLUR_BEHIND_METADATA = 2;
    /** Litho has not mounted the thumbnail, which is above the top of the list. */
    private static final int BLUR_UNKNOWN = 3;

    private static final Handler handler = new Handler(Looper.getMainLooper());
    private static final Map<Object, Page> fragmentPages = new WeakHashMap<>();
    private static final Map<Object, WeakReference<View>> fragmentViews = new WeakHashMap<>();
    /** The channel id of a channel page, which its about page has too. */
    private static final Map<Object, String> fragmentChannelIds = new WeakHashMap<>();
    private static final Map<View, PageLight> lights = new WeakHashMap<>();

    /**
     * The fragment of the page last shown. A page that is left is given its browse id again just
     * before the page that is shown, so only this one glows.
     */
    private static WeakReference<Object> currentFragmentRef = new WeakReference<>(null);
    /**
     * A lit page that was left for another lit page. It keeps its glow while it is still shown,
     * so it does not go dark while the new page slides in over it.
     */
    private static WeakReference<Object> handoverFragmentRef = new WeakReference<>(null);
    private static long handoverEnd;
    private static final long HANDOVER_MS = 1500;
    private static final long HANDOVER_CHECK_MS = 100;
    private static final Runnable checkHandoverRunnable = PageAmbientColors::checkHandover;
    /** Views at the top of the page whose background is drawn with the glow over it. */
    private static final Map<View, Boolean> overlayViews = new WeakHashMap<>();
    /** Where the views with the glow were when they were drawn last. */
    private static final Map<View, Long> drawnLocations = new WeakHashMap<>();
    /** Blurred images of the thumbnails in the cards, and the fades over them. */
    private static final Map<ImageView, ThumbnailBlurFade> thumbnailBlurs = new WeakHashMap<>();
    /** The watch page while the Enhanced Ambient mode makes it see-through. */
    private static WeakReference<View> seeThroughPageRef = new WeakReference<>(null);

    private static final PorterDuffXfermode SRC_ATOP = new PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP);
    private static final PorterDuffXfermode DST_IN = new PorterDuffXfermode(PorterDuff.Mode.DST_IN);

    /**
     * The blur behind the bar at the top of a page, shown once the page is scrolled. It blurs
     * the list, but not the glow behind it, which {@link GlassTopBarDrawable} draws below the blur.
     */
    private static final int FROSTED_TOP_BAR_BACKDROP_ID = ResourceUtils.getIdentifier(ResourceType.ID, "frosted_top_bar_backdrop");
    /** The bar of the filter chips below the toolbar, which is part of the top bar whatever its color is. */
    private static final int FILTER_BAR_ID = ResourceUtils.getIdentifier(ResourceType.ID, "filter_bar");
    private static final int TOOLBAR_ID = ResourceUtils.getIdentifier(ResourceType.ID, "toolbar");
    /** The app darkens the status bar with this view over everything. */
    private static final int STATUS_BAR_VIEW_ID = ResourceUtils.getIdentifier(ResourceType.ID, "global_status_bar_view");
    /** The new content indicators of the top bar, which have a ring of the page color. */
    private static final int NEW_CONTENT_COUNT_ID = ResourceUtils.getIdentifier(ResourceType.ID, "new_content_count");
    private static final int NEW_CONTENT_DOT_ID = ResourceUtils.getIdentifier(ResourceType.ID, "new_content_dot");
    /** The channel sidebar of the tablet Subscriptions feed, beside the list of videos. */
    private static final int PARENT_CONTAINER_ID = ResourceUtils.getIdentifier(ResourceType.ID, "parent_container");
    /** The floating filter chips bar over the tablet Subscriptions video list. */
    private static final int FILTER_CONTAINER_ID = ResourceUtils.getIdentifier(ResourceType.ID, "filter_container");
    /** YouTube's own background behind a browse page, such as a channel's tinted background. */
    private static final int PANE_FRAGMENT_BACKGROUND_CONTAINER_ID = ResourceUtils.getIdentifier(
            ResourceType.ID, "pane_fragment_background_container");
    /** The feed list whose white cards stand out from a light gray page background. */
    private static final int FEED_ID = ResourceUtils.getIdentifier(ResourceType.ID, "results");
    /** The container of the subscriptions channel and filter bars. */
    private static final int MYSUBS_ELEMENT_CONTAINER_ID = ResourceUtils.getIdentifier(
            ResourceType.ID, "mysubs_element_container");
    /** The container of the pages, which has the page color the server sends for a page as its background. */
    private static final int PANE_FRAGMENT_CONTAINER_ID = ResourceUtils.getIdentifier(
            ResourceType.ID, "pane_fragment_container");
    /** The header of a playlist, which collapses when its page is scrolled. */
    private static final int COLLAPSING_HEADER_CONTAINER_ID = ResourceUtils.getIdentifier(
            ResourceType.ID, "collapsing_header_container");

    /**
     * The panel shown over the page of any tab, such as the comments a feed card opens. It is as high as the window,
     * and transparent above its header.
     */
    private static final int APP_PANEL_ID = ResourceUtils.getIdentifier(ResourceType.ID, "app_engagement_panel");
    private static final int PANEL_HEADER_ID = ResourceUtils.getIdentifier(ResourceType.ID, "header_container");
    private static WeakReference<View> appPanelRef = new WeakReference<>(null);

    /** Stands for the watch page, which is not a fragment, in the maps of the pages. */
    private static final Object WATCH_PAGE = new Object();
    /** Stands for the page below the watch page, if it is not known. */
    private static final Object NO_PAGE = new Object();
    /** The player of the watch page, below which the page glows. */
    private static final int WATCH_PLAYER_ID = ResourceUtils.getIdentifier(ResourceType.ID, "watch_player");
    /** Darkens the content of the watch page while a panel is open over it, and keeps its color. */
    private static final int WATCH_PANEL_SCRIM_ID = ResourceUtils.getIdentifier(ResourceType.ID, "watch_panel_scrim");
    /** The status bar above the player, which YouTube's own Ambient mode lights. */
    private static final int WATCH_STATUS_BAR_ID = ResourceUtils.getIdentifier(ResourceType.ID, "watch_status_bar_view");
    /** The content of the watch page below the player. */
    private static final int WATCH_PANEL_ID = ResourceUtils.getIdentifier(ResourceType.ID, "watch_panel");
    private static WeakReference<View> watchStatusBarRef = new WeakReference<>(null);
    private static WeakReference<View> watchPanelRef = new WeakReference<>(null);
    /** The page the watch page was opened over, which is shown again once the player leaves the watch page. */
    private static WeakReference<Object> pageBehindWatchRef = new WeakReference<>(null);
    /** The content of the watch page is made after the player is maximized, so it is looked for again a few times. */
    private static final long[] WATCH_CONTENT_RETRY_DELAYS_MS = {100, 300, 600, 1000, 2000};
    private static final Object watchContentRetryToken = new Object();
    /** Each thumbnail is read back at this fraction of its size, which is enough for its colors. */
    private static final int THUMBNAIL_SAMPLE_SIZE = 4;
    private static final int WATCH_COLORS_CACHE_SIZE = 64;
    /** The colors of a gray thumbnail. */
    private static final int[] NO_COLORS = {};
    /** {@code [primary, accent]} of the thumbnails of the videos, or {@link #NO_COLORS}. Main thread. */
    private static final LruCache<WatchColorsKey, int[]> watchColors = new LruCache<>(WATCH_COLORS_CACHE_SIZE);
    /** The video whose thumbnail is loading. Main thread. */
    @Nullable
    private static WatchColorsKey watchColorsLoading;

    private static boolean hasId(View view, int id) {
        return id != 0 && view.getId() == id;
    }

    private static boolean isOverlay(View view) {
        return hasId(view, FROSTED_TOP_BAR_BACKDROP_ID) || hasId(view, FILTER_BAR_ID);
    }

    private static boolean isIndicator(View view) {
        return hasId(view, NEW_CONTENT_COUNT_ID) || hasId(view, NEW_CONTENT_DOT_ID);
    }

    /** Toolbars filled with the page color and the glow. */
    private static final Map<View, Boolean> opaqueViews = new WeakHashMap<>();
    /**
     * The backgrounds of the promos of pages with nothing to show, which the server fills with
     * the page color of the app's own dark or light theme, not the color of the patched theme.
     */
    private static final Map<View, Boolean> promoBackgrounds = new WeakHashMap<>();
    /** Browse background containers hidden while their page glows, restored when it stops. */
    private static final Map<View, Boolean> hiddenPaneBackgrounds = new WeakHashMap<>();

    private static final Map<View, Boolean> scrimsChecked = new WeakHashMap<>();

    /** A bar whose drawables the Shorts had, which can have new ones of the page color. */
    static void checkScrimsAgain(View view) {
        scrimsChecked.remove(view);
    }

    /**
     * A CoordinatorLayout, a CollapsingToolbarLayout or an AppBarLayout can draw the status bar
     * area with a color of its own, which is not their background. That color is hidden when it
     * is the page color.
     */
    private static void hideStatusBarScrims(View view) {
        if (scrimsChecked.containsKey(view)) return;
        boolean candidate = false;
        for (Class<?> type = view.getClass(); type != null && type != ViewGroup.class; type = type.getSuperclass()) {
            String name = type.getSimpleName();
            if (name.contains("CoordinatorLayout") || name.contains("CollapsingToolbarLayout")
                    || name.contains("AppBarLayout") || name.contains("DrawerLayout")
                    || name.contains("Insets")) {
                candidate = true;
                break;
            }
        }
        scrimsChecked.put(view, Boolean.TRUE);
        if (!candidate) return;
        final int pageColor = ThemeUtils.getAppBackgroundColor();
        try {
            for (Class<?> type = view.getClass(); type != null && type != ViewGroup.class; type = type.getSuperclass()) {
                for (Field field : type.getDeclaredFields()) {
                    if (Modifier.isStatic(field.getModifiers()) || !Drawable.class.isAssignableFrom(field.getType())) {
                        continue;
                    }
                    field.setAccessible(true);
                    if (!(field.get(view) instanceof ColorDrawable color) || color == view.getBackground()) continue;
                    // The state of a color drawable of a resource is shared with every other
                    // drawable of the same color, such as the window background of an
                    // activity that opens later, which would show nothing.
                    ColorDrawable own = (ColorDrawable) color.mutate();
                    // The app fades the scrim of a collapsing toolbar in and out with its alpha,
                    // which is not the alpha of its color.
                    final int alpha = own.getAlpha();
                    own.setAlpha(255);
                    final int baseColor = own.getColor();
                    own.setAlpha(alpha);
                    if (Color.alpha(baseColor) == 255 && distance(baseColor, pageColor) <= PAGE_COLOR_DISTANCE) {
                        // Hidden with its color, and not its alpha, which the app sets again
                        // when the scrim fades, as when the page is scrolled.
                        own.setColor(Color.TRANSPARENT);
                    }
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "hideStatusBarScrims failure", ex);
        }
        view.invalidate();
    }

    /** The status bar color the app had, while it is transparent over the glow. */
    @Nullable
    private static Integer savedStatusBarColor;

    /**
     * The app gives the status bar of some pages, as those of a channel, the page color. Over a
     * glowing page it is transparent, and the window background under it shows the glow.
     */
    @SuppressWarnings("deprecation")
    private static void updateStatusBar(boolean glow) {
        try {
            Activity activity = Utils.getActivity();
            if (activity == null) return;
            Window window = activity.getWindow();
            final int color = window.getStatusBarColor();
            if (glow) {
                if (color != Color.TRANSPARENT && Color.alpha(color) == 255
                        && distance(color, ThemeUtils.getAppBackgroundColor()) <= PAGE_COLOR_DISTANCE) {
                    savedStatusBarColor = color;
                    window.setStatusBarColor(Color.TRANSPARENT);
                }
                View decor = window.getDecorView();
                Drawable background = decor.getBackground();
                if (!(background instanceof Overlay)) {
                    // Without a background the window is filled with the page color.
                    ToolbarLight light = new ToolbarLight(decor, background, background == null);
                    light.outsidePage = true;
                    decor.setBackground(light);
                }
            } else if (savedStatusBarColor != null) {
                if (color == Color.TRANSPARENT) window.setStatusBarColor(savedStatusBarColor);
                savedStatusBarColor = null;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "updateStatusBar failure", ex);
        }
    }

    private static boolean isAppBar(View view) {
        for (Class<?> type = view.getClass(); type != null && type != ViewGroup.class; type = type.getSuperclass()) {
            if (type.getSimpleName().contains("AppBarLayout")) return true;
        }
        return false;
    }

    /** Backgrounds above the page, as under the status bar, that show the glow around the page. */
    private static final Map<View, Boolean> aroundViews = new WeakHashMap<>();

    private static void setOutsidePage(Drawable overlay) {
        if (overlay instanceof ColorLight color) {
            color.outsidePage = true;
        } else if (overlay instanceof ToolbarLight toolbar) {
            toolbar.outsidePage = true;
        }
    }

    /**
     * The views above the top of the page, as a container that fills the status bar with the page
     * color, show the glow there over their background.
     */
    private static void glowAroundPage(View root) {
        root.getLocationInWindow(bandLocation);
        final int pageTop = bandLocation[1];
        View window = root.getRootView();
        // The view that darkens the status bar is not drawn while a page glows:
        // the glow of the page, or of the surrounding views, shows there.
        View statusBar = STATUS_BAR_VIEW_ID == 0 ? null : window.findViewById(STATUS_BAR_VIEW_ID);
        if (statusBar != null) {
            Drawable background = statusBar.getBackground();
            if (background instanceof ColorLight light && !light.hiddenWhenLit) {
                background = light.original();
            }
            if (background instanceof ColorDrawable color && !(background instanceof ColorLight)) {
                ColorLight light = new ColorLight(statusBar, color, false);
                light.hiddenWhenLit = true;
                statusBar.setBackground(light);
                aroundViews.put(statusBar, Boolean.TRUE);
            }
        }
        if (pageTop > 0) {
            glowAroundPage(window, root, pageTop, root.getWidth() / 2, ThemeUtils.getAppBackgroundColor(), 0);
        }
    }

    private static final int[] bandLocation = new int[2];

    private static void glowAroundPage(View view, View root, int pageTop, int minWidth, int pageColor, int depth) {
        if (view == root || depth > MAX_WINDOW_DEPTH || view.getVisibility() != View.VISIBLE) return;
        view.getLocationInWindow(bandLocation);
        if (bandLocation[1] >= pageTop) return;
        if (view.getWidth() >= minWidth) {
            if (view instanceof ViewGroup) hideStatusBarScrims(view);
            Drawable background = view.getBackground();
            // The window background is done by updateStatusBar.
            if (background != null && depth > 0 && !hasId(view, STATUS_BAR_VIEW_ID) && !(background instanceof Overlay)
                    && !ShortsAmbientColors.isShortsLight(background)
                    && !(background instanceof PageLight)) {
                Drawable overlay = PageLight.overlayFor(view, background, pageColor, false);
                if (overlay != null) {
                    // A view over the page, as the one that covers the window while the app
                    // starts, is drawn with the whole glow.
                    if (isNotDrawnAfter(view, root)) setOutsidePage(overlay);
                    view.setBackground(overlay);
                    aroundViews.put(view, Boolean.TRUE);
                }
            }
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                glowAroundPage(group.getChildAt(i), root, pageTop, minWidth, pageColor, depth + 1);
            }
        }
    }

    /** @return If the view is not drawn after the page, in the order of their common parent. */
    private static boolean isNotDrawnAfter(View view, View root) {
        List<View> rootPath = new ArrayList<>();
        for (View v = root; v != null; v = ViewParents.parentOf(v)) {
            rootPath.add(v);
        }
        View child = view;
        for (View v = ViewParents.parentOf(view); v != null;
             child = v, v = ViewParents.parentOf(v)) {
            final int index = rootPath.indexOf(v);
            if (index > 0 && v instanceof ViewGroup group) {
                return group.indexOfChild(child) <= group.indexOfChild(rootPath.get(index - 1));
            }
        }
        return true;
    }

    /** Those the app gave a background again are drawn with the glow again. */
    private static void rewrapAroundViews(View root) {
        for (View view : aroundViews.keySet()) {
            if (view == null || view == root || ViewParents.isInside(view, root)) continue;
            Drawable background = view.getBackground();
            if (background == null || background instanceof Overlay
                    || ShortsAmbientColors.isShortsLight(background)) continue;
            if (hasId(view, STATUS_BAR_VIEW_ID)) {
                if (background instanceof ColorDrawable color) {
                    ColorLight light = new ColorLight(view, color, false);
                    light.hiddenWhenLit = true;
                    view.setBackground(light);
                }
                continue;
            }
            Drawable overlay = PageLight.overlayFor(view, background, ThemeUtils.getAppBackgroundColor(), false);
            if (overlay != null) {
                if (isNotDrawnAfter(view, root)) setOutsidePage(overlay);
                view.setBackground(overlay);
            }
        }
    }

    /** The colors of the page shown last, which a new page starts with. */
    private static boolean hasSeedColors;
    private static int seedPrimary, seedAccent;
    /** The channel whose header the seed colors are of, or null. */
    @Nullable
    private static String seedChannelId;

    /** The colors of the feed shown last, which the search pages glow with. */
    private static boolean hasFeedColors;
    private static int feedPrimary, feedAccent;

    private static final Map<Drawable, Boolean> ringsRemoved = new WeakHashMap<>();

    /**
     * The ring of an indicator is drawn with the page color, which is a dark ring on the glow.
     * On a page without the glow the ring is not seen, so it is not given back.
     */
    private static void removeIndicatorRing(View indicator) {
        if (!(indicator.getBackground() instanceof GradientDrawable shape) || ringsRemoved.containsKey(shape)) return;
        GradientDrawable mutated = (GradientDrawable) shape.mutate();
        mutated.setStroke(0, Color.TRANSPARENT);
        ringsRemoved.put(mutated, Boolean.TRUE);
    }

    private static boolean isCurrent(@Nullable Object fragment) {
        // The watch page is shown over the page of any tab.
        return (!navigatingAway || fragment == WATCH_PAGE) && fragment != null && fragment == currentFragmentRef.get();
    }

    private static boolean isHandingOver(@Nullable Object fragment) {
        return !navigatingAway && fragment != null && fragment == handoverFragmentRef.get()
                && SystemClock.uptimeMillis() < handoverEnd;
    }

    /** The page left stops glowing once it is no longer shown. */
    private static void checkHandover() {
        Object fragment = handoverFragmentRef.get();
        if (fragment == null) return;
        if (SystemClock.uptimeMillis() < handoverEnd) {
            View view = viewOf(fragment);
            if (view != null && isDrawn(view)) {
                handler.postDelayed(checkHandoverRunnable, HANDOVER_CHECK_MS);
                return;
            }
        }
        handoverFragmentRef = new WeakReference<>(null);
        for (PageLight light : lights.values()) {
            light.onCurrentChanged();
        }
        invalidateToolbar();
    }

    /**
     * A tab of the navigation bar without a lit page was selected, and its page is not given yet.
     * The page left stops glowing at once.
     */
    private static volatile boolean navigatingAway;

    /**
     * A tab of the navigation bar that is not a feed was selected, and its page is not given yet.
     * Its top bar keeps the background of the theme at once.
     */
    private static volatile boolean feedTabLeft;

    static {
        if (PAGES_ENABLED) {
            NavigationBar.addOnNavigationButtonChangedListener(button -> Utils.runOnMainThread(() -> {
                final boolean feed = button == NavigationBar.NavigationButton.HOME
                        || button == NavigationBar.NavigationButton.SUBSCRIPTIONS;
                feedTabLeft = !feed;
                // The added buttons open the same lit pages as the 'You' tab.
                final boolean away = !feed && button != NavigationBar.NavigationButton.LIBRARY
                        && button != NavigationBar.NavigationButton.NOTIFICATIONS
                        && button != NavigationBar.NavigationButton.MESSAGES
                        && button != NavigationBar.NavigationButton.WATCH_LATER
                        && button != NavigationBar.NavigationButton.DOWNLOADS
                        && button != NavigationBar.NavigationButton.HISTORY;
                if (away == navigatingAway) return;
                navigatingAway = away;
                for (PageLight light : lights.values()) {
                    light.onCurrentChanged();
                }
                invalidateToolbar();
            }));
            PlayerType.getOnChange().addObserver(type -> Utils.runOnMainThreadNowOrLater(() -> {
                View statusBar = watchStatusBarRef.get();
                if (statusBar != null && isPlayerOnWatchPage()) statusBar.setAlpha(1);
            }));
        }
        if (WATCH_ENABLED) {
            PlayerType.getOnChange().addObserver(type -> Utils.runOnMainThreadNowOrLater(PageAmbientColors::updateWatchPage));
            VideoInformation.onVideoIdChange.addObserver(videoId -> Utils.runOnMainThreadNowOrLater(PageAmbientColors::updateWatchColors));
            AmbientModePatch.observeAmbientModeAllowed(PageAmbientColors::updateWatchPage);
            // The app can be opened on the watch page, before this class is loaded.
            Utils.runOnMainThread(PageAmbientColors::updateWatchPage);
        }
    }

    private static Page pageOf(@Nullable String browseId) {
        if (browseId == null) return Page.NONE;
        for (String id : FEED_BROWSE_IDS) {
            if (id.equals(browseId)) return Page.FEED;
        }
        if (ChannelIds.isChannelId(browseId)) return Page.CHANNEL;
        for (String id : FEED_COLORED_BROWSE_IDS) {
            if (id.equals(browseId)) return Page.FEED_COLORED;
        }
        if (browseId.startsWith(PLAYLIST_BROWSE_ID_PREFIX)) return Page.FEED_COLORED;
        return Page.NONE;
    }

    /**
     * The page of the last browse id, set at once, as the app reads its flags of the top bar
     * while it shows the page.
     */
    private static volatile Page shownPage = Page.NONE;

    /**
     * @return If the page shown glows below a transparent top bar, as the app has it.
     *         The search pages and the 'You' tab keep the top bar of the theme, which hides
     *         YouTube's own glow of the 'You' tab. A channel keeps it too: its transparent top
     *         bar and tabs bar show the page under them while it slides in and out, and its bars
     *         of the theme are drawn with the glow.
     */
    public static boolean hasTransparentTopBar() {
        return PAGES_ENABLED && !feedTabLeft && shownPage == Page.FEED;
    }

    /**
     * Injection point. Called with every browse page that is shown, including cached ones.
     */
    public static void setBrowsePage(NavigationBar.BrowsePage fragment, @Nullable String browseId) {
        if (!PAGES_ENABLED) return;
        if (fragment != currentFragmentRef.get()) {
            // A page hidden below another one, as the home feed below the search page,
            // is given its browse id again when the app returns from the background.
            View view = viewOf(fragment);
            if (view != null && view.getVisibility() != View.VISIBLE) return;
        }
        Page page = pageOf(browseId);
        if (page == Page.CHANNEL) fragmentChannelIds.put(fragment, browseId);
        showPage(fragment, page);
    }

    /**
     * Injection point. Called with how the top bar of a page changes while its header is scrolled.
     * <p>
     * The server gives some channels a dark background with white icons in the top bar and in the status bar,
     * also in the light theme. The glow hides that background, so the icons have the color of the theme instead.
     *
     * @param iconColor            {@link #ICON_COLOR_THEME_DEFAULT}, or 2 for white icons.
     * @param headerVerticalOffset 1 if the header is drawn below the top bar, whose icons are then over the header.
     */
    public static int getTopBarIconColor(int iconColor, int headerVerticalOffset) {
        return PAGES_ENABLED && shownPage == Page.CHANNEL && headerVerticalOffset != 1
                ? ICON_COLOR_THEME_DEFAULT
                : iconColor;
    }

    /**
     * Injection point. Called when the search results are shown, which are not a browse page.
     */
    public static void setSearchResultsPage(NavigationBar.SearchResultsPage fragment) {
        if (!PAGES_ENABLED) return;
        showPage(fragment, Page.FEED_COLORED);
    }

    private static void showPage(Object fragment, Page page) {
        try {
            // The flags of the top bar are of the browse pages, which the watch page is shown over.
            if (page != Page.WATCH) shownPage = page;
            // At once on the main thread, as the page left can be removed in the same frame, as the search page
            // when the search results are shown. A later frame would show neither page with its glow.
            Utils.runOnMainThreadNowOrLater(() -> {
                Object previous = currentFragmentRef.get();
                if (previous == WATCH_PAGE && fragment != WATCH_PAGE && isWatchPageShown()) {
                    // A page given while the watch page is shown, as a channel opened from it,
                    // is shown once the player leaves the watch page.
                    if (fragment != pageBehindWatchRef.get()) {
                        pageBehindWatchRef = new WeakReference<>(fragment);
                        navigatingAway = false;
                        feedTabLeft = false;
                    }
                    fragmentPages.put(fragment, page);
                    apply(fragment);
                    return;
                }
                currentFragmentRef = new WeakReference<>(fragment);
                // The page left is given its browse id again before the new page, and stays dark.
                // A lit page left keeps its glow while it is still shown, also below a page that
                // does not glow, as a playlist opened from the search results slides in over them.
                Page previousPage = previous == null ? null : fragmentPages.get(previous);
                final boolean handOver = previous != fragment && !navigatingAway
                        && previousPage != null && previousPage != Page.NONE;
                // The page the watch page was opened over is not a new page once the watch page is left.
                final boolean watchPageLeft = previous == WATCH_PAGE
                        && (fragment == NO_PAGE || fragment == pageBehindWatchRef.get());
                if (previous != fragment && page != Page.WATCH && !watchPageLeft) {
                    navigatingAway = false;
                    feedTabLeft = false;
                }
                fragmentPages.put(fragment, page);
                if (previous != fragment) {
                    handler.removeCallbacks(checkHandoverRunnable);
                    handoverFragmentRef = new WeakReference<>(handOver ? previous : null);
                    if (handOver) {
                        handoverEnd = SystemClock.uptimeMillis() + HANDOVER_MS;
                        handler.postDelayed(checkHandoverRunnable, HANDOVER_CHECK_MS);
                    }
                    // The page left stops glowing at once, or once it is no longer shown,
                    // and does not show over the new one.
                    for (PageLight light : lights.values()) {
                        light.onCurrentChanged();
                    }
                }
                apply(fragment);
                if (page == Page.NONE) updateStatusBar(false);
                invalidateToolbar();
                invalidateToolbarSoon();
            });
        } catch (Exception ex) {
            Logger.printException(() -> "showPage failure", ex);
        }
    }

    /**
     * @return If the player is on the watch page, or on its way to fullscreen, where the watch page stays the page shown.
     */
    private static boolean isPlayerOnWatchPage() {
        PlayerType type = PlayerType.getCurrent();
        return type == PlayerType.WATCH_WHILE_MAXIMIZED || type == PlayerType.WATCH_WHILE_FULLSCREEN
                || type == PlayerType.WATCH_WHILE_SLIDING_MAXIMIZED_FULLSCREEN;
    }

    /**
     * The content of the watch page fades out as soon as the player leaves for the miniplayer, but the app fades
     * the light above the player only with the position of the player, so it would cover the glow of the page
     * below it until the player is minimized. The app does not change the alpha of the view that holds the light.
     */
    private static void fadeWatchStatusBar(View root) {
        if (isPlayerOnWatchPage() || WATCH_STATUS_BAR_ID == 0 || WATCH_PANEL_ID == 0) return;
        View statusBar = watchStatusBarRef.get();
        View panel = watchPanelRef.get();
        if (statusBar == null || panel == null || !statusBar.isAttachedToWindow() || !panel.isAttachedToWindow()) {
            View window = root.getRootView();
            statusBar = window.findViewById(WATCH_STATUS_BAR_ID);
            panel = window.findViewById(WATCH_PANEL_ID);
            if (statusBar == null || panel == null) return;
            watchStatusBarRef = new WeakReference<>(statusBar);
            watchPanelRef = new WeakReference<>(panel);
        }
        float alpha = panel.isShown() ? 1 : 0;
        for (View view = panel; alpha > 0 && view != null; view = view.getParent() instanceof View parent ? parent : null) {
            alpha *= view.getAlpha();
        }
        if (statusBar.getAlpha() != alpha) statusBar.setAlpha(alpha);
    }

    /**
     * @return If the watch page is shown and glows, in place of YouTube's own Ambient mode.
     */
    private static boolean isWatchPageShown() {
        return WATCH_ENABLED && isPlayerOnWatchPage() && !AmbientModePatch.isAmbientModeOn();
    }

    /**
     * @return If the watch page is the current page, and its content was not made again since.
     */
    private static boolean isWatchPageCurrent() {
        if (currentFragmentRef.get() != WATCH_PAGE) return false;
        View content = viewOf(WATCH_PAGE);
        return content != null && content.isAttachedToWindow();
    }

    /**
     * The watch page glows once the player is maximized, and the page it was opened over glows again
     * once the player leaves it, as to the miniplayer.
     */
    private static void updateWatchPage() {
        try {
            handler.removeCallbacksAndMessages(watchContentRetryToken);
            if (isWatchPageShown()) {
                showWatchPage(0);
                return;
            }
            if (fragmentPages.get(WATCH_PAGE) == Page.WATCH && AmbientModePatch.isAmbientModeOn()) {
                // YouTube's own Ambient mode is behind the content of the watch page, which must not cover it.
                fragmentPages.put(WATCH_PAGE, Page.NONE);
                apply(WATCH_PAGE);
            }
            if (currentFragmentRef.get() == WATCH_PAGE) leaveWatchPage();
        } catch (Exception ex) {
            Logger.printException(() -> "updateWatchPage failure", ex);
        }
    }

    private static void showWatchPage(int attempt) {
        try {
            if (!isWatchPageShown() || isWatchPageCurrent()) return;
            View content = findWatchContent();
            if (content == null) {
                if (attempt < WATCH_CONTENT_RETRY_DELAYS_MS.length) {
                    handler.postAtTime(() -> showWatchPage(attempt + 1), watchContentRetryToken,
                            SystemClock.uptimeMillis() + WATCH_CONTENT_RETRY_DELAYS_MS[attempt]);
                }
                return;
            }
            Object behind = currentFragmentRef.get();
            if (behind != WATCH_PAGE) pageBehindWatchRef = new WeakReference<>(behind);
            fragmentViews.put(WATCH_PAGE, new WeakReference<>(content));
            showPage(WATCH_PAGE, Page.WATCH);
            updateWatchColors();
        } catch (Exception ex) {
            Logger.printException(() -> "showWatchPage failure", ex);
        }
    }

    /**
     * The watch page keeps its glow while it fades out, as the page under it was left for it.
     */
    private static void leaveWatchPage() {
        Object behind = pageBehindWatchRef.get();
        Page page = behind == null ? null : fragmentPages.get(behind);
        if (page == null) {
            // The app was opened on the watch page, or the other pages do not glow.
            showPage(NO_PAGE, Page.NONE);
        } else {
            showPage(behind, page);
        }
    }

    @Nullable
    private static View findWatchContent() {
        Activity activity = Utils.getActivity();
        if (activity == null || SeeThroughPage.PAGE_CONTENT_ID == 0) return null;
        View content = activity.getWindow().getDecorView().findViewById(SeeThroughPage.PAGE_CONTENT_ID);
        return content != null && content.isAttachedToWindow() && content.getWidth() > 0 ? content : null;
    }

    /** The glow of a video is deep in the dark theme and pale in the light theme. */
    private record WatchColorsKey(String videoId, boolean dark) {
        static WatchColorsKey current() {
            return new WatchColorsKey(VideoInformation.getVideoId(), Utils.isDarkModeEnabled());
        }
    }

    /**
     * The colors of the thumbnail of the video of the watch page shown, loaded once for each video.
     */
    private static void updateWatchColors() {
        try {
            if (currentFragmentRef.get() != WATCH_PAGE) return;
            WatchColorsKey key = WatchColorsKey.current();
            // The id is part of the url.
            if (!BaseVideoInformation.isVideoId(key.videoId)) return;
            int[] colors = watchColors.get(key);
            if (colors != null) {
                setWatchColors(colors);
                return;
            }
            if (key.equals(watchColorsLoading)) return;
            watchColorsLoading = key;
            Utils.runOnBackgroundThread(() -> {
                int[] loaded = loadThumbnailColors(key);
                Utils.runOnMainThread(() -> {
                    if (key.equals(watchColorsLoading)) watchColorsLoading = null;
                    // If it failed it is loaded again the next time, as the network may be back.
                    if (loaded != null) watchColors.put(key, loaded);
                    // Without its colors, the video does not keep those of the video before.
                    if (key.equals(WatchColorsKey.current())) setWatchColors(loaded == null ? NO_COLORS : loaded);
                });
            });
        } catch (Exception ex) {
            Logger.printException(() -> "updateWatchColors failure", ex);
        }
    }

    private static void setWatchColors(int[] colors) {
        if (currentFragmentRef.get() != WATCH_PAGE) return;
        View view = viewOf(WATCH_PAGE);
        PageLight light = view == null ? null : lights.get(view);
        if (light == null) return;
        if (colors == NO_COLORS) {
            light.fadeOut();
        } else {
            light.setColors(colors[0], colors[1]);
        }
    }

    /**
     * @return {@code [primary, accent]}, {@link #NO_COLORS} if the thumbnail has too little color,
     *         or null if it could not be loaded.
     */
    @Nullable
    private static int[] loadThumbnailColors(WatchColorsKey key) {
        try {
            Bitmap bitmap = ThumbnailLoader.download(key.videoId, THUMBNAIL_SAMPLE_SIZE);
            if (bitmap == null) return null;
            final int width = bitmap.getWidth();
            final int height = bitmap.getHeight();
            int[] pixels = new int[width * height];
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
            bitmap.recycle();
            int[] colors = new int[2];
            // No glow is drawn over the thumbnail.
            return AmbientColorMath.pageColors(pixels, new int[pixels.length], width, height, false, key.dark, colors)
                    ? colors : NO_COLORS;
        } catch (Exception ex) {
            Logger.printException(() -> "loadThumbnailColors failure", ex);
            return null;
        }
    }

    /**
     * Injection point. The view a browse fragment created.
     */
    public static void onBrowseViewCreated(NavigationBar.BrowsePage fragment, @Nullable View view) {
        onViewCreated(fragment, view);
    }

    /**
     * Injection point. The view the search results created.
     */
    public static void onSearchResultsViewCreated(NavigationBar.SearchResultsPage fragment, @Nullable View view) {
        onViewCreated(fragment, view);
    }

    /**
     * Injection point. The container of the promo of a page with nothing to show, such as the
     * subscriptions with no channel, after its background color is set.
     */
    public static void setPromoBackground(View view) {
        if (!PAGES_ENABLED) return;
        try {
            promoBackgrounds.put(view, Boolean.TRUE);
        } catch (Exception ex) {
            Logger.printException(() -> "setPromoBackground failure", ex);
        }
    }

    /**
     * Injection point. The view the search page created, which is made again every time it is opened.
     */
    public static void onSearchViewCreated(Object fragment, @Nullable View view) {
        if (!PAGES_ENABLED || view == null) return;
        fragmentViews.put(fragment, new WeakReference<>(view));
        showPage(fragment, Page.FEED_COLORED);
    }

    /**
     * Injection point. The view the downloads page created, which is not a browse page.
     */
    public static void onDownloadsViewCreated(Object fragment, @Nullable View view) {
        if (!PAGES_ENABLED || view == null) return;
        fragmentViews.put(fragment, new WeakReference<>(view));
        showPage(fragment, Page.FEED_COLORED);
    }

    private static void onViewCreated(Object fragment, @Nullable View view) {
        if (!PAGES_ENABLED || view == null) return;
        try {
            fragmentViews.put(fragment, new WeakReference<>(view));
            Utils.runOnMainThreadNowOrLater(() -> apply(fragment));
        } catch (Exception ex) {
            Logger.printException(() -> "onViewCreated failure", ex);
        }
    }

    /**
     * @return The view the fragment returned when it was created.
     */
    @Nullable
    private static View viewOf(Object fragment) {
        WeakReference<View> viewRef = fragmentViews.get(fragment);
        return viewRef == null ? null : viewRef.get();
    }

    private static void apply(Object fragment) {
        try {
            Page page = fragmentPages.get(fragment);
            View view = viewOf(fragment);
            if (page == null || view == null) return;

            PageLight light = lights.get(view);
            if (light == null) {
                if (page == Page.NONE) return;
                // A page in a page, such as a tab, shows the glow of the surrounding page.
                if (isInsideLitPage(view)) return;
                // The watch page glows with the colors of its video, and not those of the page before.
                light = new PageLight(view, page != Page.WATCH);
                lights.put(view, light);
            }
            light.fragmentRef = new WeakReference<>(fragment);
            light.channelId = fragmentChannelIds.get(fragment);
            light.setPage(page);
        } catch (Exception ex) {
            Logger.printException(() -> "apply failure", ex);
        }
    }

    private static boolean isInsideLitPage(View view) {
        for (View parent = ViewParents.parentOf(view); parent != null; parent = ViewParents.parentOf(parent)) {
            PageLight light = lights.get(parent);
            if (light != null && light.isLit()) return true;
        }
        return false;
    }

    /**
     * A page hidden by another page, such as the search page or a channel sliding in over it,
     * is still drawn with its views until its animation ends.
     */
    private static boolean isDrawn(View view) {
        if (!view.isAttachedToWindow()) return false;
        for (View parent = view; parent != null; parent = ViewParents.parentOf(parent)) {
            if (parent.getVisibility() != View.VISIBLE && parent.getAnimation() == null) return false;
        }
        return true;
    }

    /**
     * The comments panel of the feed cards glows with the page under it. The view can also show other panels, which
     * keep their color. The comments of the watch page are in another view, which has the light of the video, and this
     * panel does not glow over the watch page either.
     */
    private static void updatePanel(View root) {
        View panel = appPanelRef.get();
        if (panel == null || !panel.isAttachedToWindow()) {
            panel = APP_PANEL_ID == 0 ? null : root.getRootView().findViewById(APP_PANEL_ID);
            if (panel == null) return;
            appPanelRef = new WeakReference<>(panel);
        }
        if (!panel.isShown()) return;
        PageLight page = !PlayerType.getCurrent().isMaximizedOrFullscreen()
                && FeedCardLayoutPatch.isCommentsPanel(EngagementPanel.getLastOpenedPanelId()) ? shownLight() : null;
        PageLight light = lights.get(panel);
        if (page == null || page.page == Page.WATCH) {
            if (light != null && light.isLit()) light.setPage(Page.NONE);
            return;
        }
        if (light == null) {
            light = new PageLight(panel, false);
            lights.put(panel, light);
        }
        light.setPanelColors(page);
        if (!light.isLit()) light.setPage(Page.PANEL);
    }

    private static boolean isPanelGlowing() {
        View panel = appPanelRef.get();
        PageLight light = panel == null ? null : lights.get(panel);
        return light != null && light.isLit() && panel.isShown();
    }

    /**
     * @return The glow of the panel if the view is in it, or else of the page in view.
     */
    @Nullable
    private static PageLight shownLight(@Nullable View view) {
        View panel = appPanelRef.get();
        if (view == null || panel == null || !ViewParents.isInside(view, panel)) return shownLight();
        PageLight light = lights.get(panel);
        return light != null && light.isLit() ? light : null;
    }

    /** The glow of the page in view, which the toolbar continues. */
    @Nullable
    private static PageLight shownLight() {
        PageLight handover = null;
        for (PageLight light : lights.values()) {
            View root = light.rootRef.get();
            if (root == null || !light.isLit() || light.page == Page.PANEL || !light.hasColors || !isDrawn(root)) continue;
            if (light.isCurrent()) return light;
            if (light.isHandingOver()) handover = light;
        }
        return handover;
    }

    private static void invalidateToolbar() {
        for (View view : overlayViews.keySet()) {
            if (view != null) view.invalidate();
        }
        // These are not redrawn when the page is, and would keep an old or a fading glow.
        for (View view : aroundViews.keySet()) {
            if (view != null) view.invalidate();
        }
        for (PageLight light : lights.values()) {
            light.invalidateStatusBarCover();
        }
        invalidateThumbnailBlurs();
        View toolbar = NavigationBar.getToolbarLayout();
        if (toolbar == null) return;
        if (!(toolbar.getBackground() instanceof Overlay)) {
            if (lights.isEmpty()) return;
            toolbar.setBackground(new ToolbarLight(toolbar, toolbar.getBackground()));
        }
        toolbar.invalidate();
    }

    private static int seeThroughColor(int color) {
        return AmbientLightMath.seeThroughColor(color, ThemeUtils.getAppBackgroundColor(), Utils.isDarkModeEnabled()
                ? AmbientLightMath.APP_DARK_PAGE_COLOR
                : AmbientLightMath.APP_LIGHT_PAGE_COLOR);
    }

    /**
     * The white feed cards stand out from the gray that the server sends as the page color of a light page,
     * such as the home feed, which the app draws in place of its own white page.
     * If the page is white as well, the cards that fade from the colors of the avatar are the only ones of its color.
     *
     * @param replacement The color from {@link #seeThroughColor(int)}.
     * @return The color that replaces the color of a background of the view.
     */
    private static int seeThroughColor(View view, int color, int replacement) {
        if (replacement != 0 || Utils.isDarkModeEnabled()) return replacement;
        boolean inFeed = false;
        for (View current = ViewParents.parentOf(view); current != null; current = ViewParents.parentOf(current)) {
            if (hasId(current, MYSUBS_ELEMENT_CONTAINER_ID)) {
                return 0;
            }
            if (hasId(current, PANE_FRAGMENT_CONTAINER_ID)) {
                if (!inFeed || !(current.getBackground() instanceof ColorDrawable page)) return 0;
                final int raised = AmbientLightMath.raisedOnLightPage(color, page.getColor());
                return raised == 0 && FeedCardLayoutPatch.usesCardLayout()
                        ? AmbientLightMath.cardOnLightPage(color, page.getColor())
                        : raised;
            }
            inFeed |= hasId(current, FEED_ID);
        }
        return 0;
    }

    /** Litho backgrounds of the page color that wait to be mounted in the page. Main thread. */
    private static final Map<Drawable, Boolean> lithoPending = new WeakHashMap<>();
    /** Litho backgrounds of the page color the glow shows through. Main thread. */
    private static final Map<Drawable, Boolean> lithoSeeThrough = new WeakHashMap<>();
    /** The last Litho fill of a color other than the page color that covers its whole view. Main thread. */
    private static final Map<View, Drawable> lithoHostFills = new WeakHashMap<>();
    /** Litho fills filled with the color of the glow behind them, and that color. Main thread. */
    private static final Map<Drawable, Integer> lithoGlowFills = new WeakHashMap<>();

    /**
     * Injection point, from the Litho color hook of the Ambient mode patch.
     * <p>
     * Litho draws backgrounds such as those of the Shorts shelf, the bar of the channels of the
     * subscriptions feed and the feed cards, and not as the
     * background of a view. Those of the page color are transparent in a glowing page.
     *
     * @return The color to draw the drawable with.
     */
    public static int getLithoColor(Drawable drawable, int color) {
        if (!ENABLED) return color;
        try {
            // The page color, a darker one, and a slightly raised one, which is drawn as a
            // translucent fill, as the Enhanced ambient mode does on the watch page.
            int replacement = seeThroughColor(color);
            if (!Utils.isCurrentlyOnMainThread()) {
                if (replacement != color) {
                    Drawable pending = drawable;
                    handler.post(() -> lithoPending.put(pending, Boolean.TRUE));
                }
                return color;
            }
            lithoGlowFills.remove(drawable);
            View host = getDrawableView(drawable);
            if (host != null) replacement = seeThroughColor(host, color, replacement);
            if (replacement == color) {
                lithoSeeThrough.remove(drawable);
                lithoPending.remove(drawable);
                Rect bounds = drawable.getBounds();
                if (host != null && bounds.left == 0 && bounds.top == 0 && bounds.width() == host.getWidth()
                        && bounds.height() == host.getHeight() && lithoHostFills.put(host, drawable) != drawable) {
                    // A fill over it that was chosen before it stays as well.
                    for (Drawable seeThrough : new ArrayList<>(lithoSeeThrough.keySet())) {
                        View seeThroughHost = seeThrough == null ? null : getDrawableView(seeThrough);
                        if (seeThroughHost != null && seeThroughHost != host && ViewParents.isInside(seeThroughHost, host)
                                && seeThrough.getBounds().equals(bounds)) {
                            handler.post(() -> chooseColorAgain(seeThrough));
                        }
                    }
                }
                return color;
            }
            PageLight light = shownLight(host);
            View root = light == null ? null : light.rootRef.get();
            if (host == null || !host.isAttachedToWindow() || root == null) {
                // The color is often chosen before the drawable is mounted.
                lithoSeeThrough.remove(drawable);
                lithoPending.put(drawable, Boolean.TRUE);
                return color;
            }
            lithoPending.remove(drawable);
            // Not the small backgrounds of buttons.
            final int width = drawable.getBounds().width();
            final int minWidth = paneWidth(host, root) / 2;
            // A fill of another lit page that is still shown, as the Subscriptions feed while a
            // channel opens over it, also stays see-through.
            final boolean inPage = ViewParents.isInside(host, root)
                    || (width >= minWidth && isDrawn(host) && isInsideOtherPage(host, root));
            if (!inPage || width < minWidth || isHeaderButton(host, width, root)) {
                lithoSeeThrough.remove(drawable);
                // A fill of a page that is not shown, such as the channel bar of the Subscriptions
                // feed under an opened channel, is chosen again when its page is shown again.
                if (!inPage && width >= minWidth) lithoPending.put(drawable, Boolean.TRUE);
                return color;
            }
            // A fill that covers a fill of another color, as the rows of a playlist over the background
            // revealed when a row is swiped to remove it, is filled with the color of the glow behind it.
            Rect bounds = drawable.getBounds();
            for (View view = host; view != null && view != root && !(view instanceof RecyclerView)
                    && view.getWidth() == bounds.width() && view.getHeight() == bounds.height();
                 view = ViewParents.parentOf(view)) {
                Drawable covered = lithoHostFills.get(view);
                if (covered != null && covered != drawable && getDrawableView(covered) == view
                        && covered.getBounds().equals(bounds)) {
                    lithoSeeThrough.remove(drawable);
                    final int glow = light.glowColorAt(host, bounds);
                    lithoGlowFills.put(drawable, glow);
                    return glow;
                }
            }
            lithoSeeThrough.put(drawable, Boolean.TRUE);
            return AmbientColorMath.seeThroughLithoColor(color, replacement);
        } catch (Exception ex) {
            Logger.printException(() -> "getLithoColor failure", ex);
            return color;
        }
    }

    /**
     * RenderNext views with a background of the page color, and if the glow shows through it. Main thread.
     */
    private static final Map<View, Boolean> renderNextViews = new WeakHashMap<>();
    /**
     * RenderNext images that are not drawn while the glow shows through the background below them,
     * mapped to the background paint unit that hides them. Main thread.
     */
    private static final Map<Object, WeakReference<Object>> renderNextHiddenImages = new WeakHashMap<>();
    /** RenderNext backgrounds the glow shows through. Main thread. */
    private static final Map<Object, Boolean> renderNextSeeThrough = new WeakHashMap<>();
    /** The last RenderNext background of a color other than the page color that covers its whole view. Main thread. */
    private static final Map<View, WeakReference<Object>> renderNextHostFills = new WeakHashMap<>();
    /** RenderNext backgrounds filled with the color of the glow behind them, and that color. Main thread. */
    private static final Map<Object, Integer> renderNextGlowFills = new WeakHashMap<>();

    /**
     * Injection point.
     */
    public static boolean isRenderNextImageHidden(Object unit, Canvas canvas) {
        if (renderNextHiddenImages.isEmpty()) return false;
        WeakReference<Object> backgroundRef = renderNextHiddenImages.get(unit);
        if (backgroundRef == null) return false;
        Object background = backgroundRef.get();
        if (background != null && renderNextSeeThrough.containsKey(background)) return true;
        renderNextHiddenImages.remove(unit);
        return false;
    }

    /**
     * @return Vertical offset of {@code view} inside its {@link RecyclerView} item row,
     *         or {@code -1} if {@code view} is not inside a {@link RecyclerView}.
     */
    private static int listRowOffsetY(View view) {
        int offsetY = 0;
        for (View current = view; current != null; ) {
            View parent = ViewParents.parentOf(current);
            if (parent == null) return -1;
            if (parent instanceof RecyclerView) return offsetY;
            offsetY += current.getTop();
            current = parent;
        }
        return -1;
    }

    /**
     * A background is drawn before the images over it, so they are chosen every time they are drawn.
     */
    private static void hideRenderNextImages(View view, Object backgroundUnit, Rect background) {
        final int rowOffsetY = listRowOffsetY(view);
        if (rowOffsetY < 0) return;
        hideRenderNextImages(view, 0, 0, rowOffsetY, backgroundUnit, background);
    }

    private static void hideRenderNextImages(View target, int dx, int dy, int rowOffsetY,
                                             Object backgroundUnit, Rect background) {
        for (RenderNextElementsPatch.DrawnImage image : RenderNextElementsPatch.getDrawnImages(target)) {
            Object imageUnit = image.unit();
            Rect bounds = image.bounds();
            if (RenderNextElementsPatch.hasBounds(imageUnit) && AmbientColorMath.isCardBlurImage(
                    background.left, background.top, background.right, background.bottom,
                    bounds.left + dx, bounds.top + dy, bounds.right + dx, bounds.bottom + dy,
                    rowOffsetY)) {
                renderNextHiddenImages.put(imageUnit, new WeakReference<>(backgroundUnit));
            } else {
                WeakReference<Object> ownerRef = renderNextHiddenImages.get(imageUnit);
                if (ownerRef != null && ownerRef.get() == backgroundUnit) {
                    renderNextHiddenImages.remove(imageUnit);
                }
            }
        }
        if (target instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                View child = group.getChildAt(i);
                if (child.getVisibility() == View.VISIBLE) {
                    hideRenderNextImages(child, dx + child.getLeft(), dy + child.getTop(),
                            rowOffsetY, backgroundUnit, background);
                }
            }
        }
    }

    /**
     * RenderNext draws the backgrounds of its elements itself, without a drawable, so their color
     * is chosen every time they are drawn. See {@link #getLithoColor(Drawable, int)}.
     *
     * @param unit The RenderNext paint unit that draws the background.
     * @return The color to draw the background with.
     */
    static int getRenderNextColor(Object unit, int color) {
        if (!ENABLED) return color;
        try {
            int replacement = seeThroughColor(color);
            if (replacement == color) {
                keepRenderNextColor(unit);
                if (Utils.isCurrentlyOnMainThread()) {
                    View view = RenderNextElementsPatch.getBackgroundView(unit);
                    if (view != null) {
                        Rect bounds = RenderNextElementsPatch.getBounds(view, unit);
                        if (bounds.left == 0 && bounds.top == 0 && bounds.width() == view.getWidth()
                                && bounds.height() == view.getHeight()) {
                            renderNextHostFills.put(view, new WeakReference<>(unit));
                        }
                    }
                }
                return color;
            }
            View view = RenderNextElementsPatch.getBackgroundView(unit);
            if (view == null || !Utils.isCurrentlyOnMainThread()) return color;

            replacement = seeThroughColor(view, color, replacement);
            PageLight light = shownLight(view);
            View root = light == null ? null : light.rootRef.get();
            final boolean inPage = root != null
                    && (ViewParents.isInside(view, root) || (isDrawn(view) && isInsideOtherPage(view, root)));
            if (!inPage) {
                // The view is drawn again once it is in the glowing page, also if it showed the glow before, as
                // a card of the feed that is drawn again while the watch page covers the feed. Its other
                // backgrounds that still show the glow are drawn again with their own color.
                if (Boolean.TRUE.equals(renderNextViews.put(view, Boolean.FALSE))) {
                    clearRenderNextView(view);
                    handler.post(() -> RenderNextElementsPatch.invalidateWithLayers(view));
                }
                keepRenderNextColor(unit);
                return color;
            }
            // Not the small backgrounds of buttons.
            Rect bounds = RenderNextElementsPatch.getBounds(view, unit);
            if (bounds.width() < paneWidth(view, root) / 2 || isHeaderButton(view, bounds.width(), root)) {
                keepRenderNextColor(unit);
                return color;
            }
            renderNextViews.put(view, Boolean.TRUE);
            // A background that covers a background of another color, as the rows of a playlist over the
            // background revealed when a row is swiped to remove it, is filled with the color of the glow behind it.
            for (View current = view; current != null && current != root && !(current instanceof RecyclerView)
                    && current.getWidth() == bounds.width() && current.getHeight() == bounds.height();
                 current = ViewParents.parentOf(current)) {
                WeakReference<Object> coveredRef = renderNextHostFills.get(current);
                Object covered = coveredRef == null ? null : coveredRef.get();
                if (covered != null && covered != unit
                        // The background of the view itself, which is not one of its paint units.
                        && RenderNextElementsPatch.getBackgroundView(covered) == current) {
                    keepRenderNextColor(unit);
                    final int glow = light.glowColorAt(view, bounds);
                    renderNextGlowFills.put(unit, glow);
                    return glow;
                }
            }
            return seeThroughRenderNextColor(view, unit, bounds, color, replacement);
        } catch (Exception ex) {
            Logger.printException(() -> "getRenderNextColor failure", ex);
            return color;
        }
    }

    /**
     * @param replacement A translucent color that replaces the color, or 0 if it is made transparent.
     * @return The color to draw a RenderNext background with, that the light below it shows through.
     */
    static int seeThroughRenderNextColor(View view, Object unit, Rect bounds, int color, int replacement) {
        // A background over another one, such as below the avatar glow of a card, would add to its color.
        for (Object other : RenderNextElementsPatch.getDrawnUnits(view)) {
            if (other != unit && renderNextSeeThrough.containsKey(other)
                    && RenderNextElementsPatch.getBounds(view, other).contains(bounds)) {
                keepRenderNextColor(unit);
                return color & 0x00FFFFFF;
            }
        }
        renderNextSeeThrough.put(unit, Boolean.TRUE);
        hideRenderNextImages(view, unit, bounds);
        return AmbientColorMath.seeThroughLithoColor(color, replacement);
    }

    /**
     * The background is drawn with its own color, and any images it hid are shown again.
     */
    static void keepRenderNextColor(Object unit) {
        if (!renderNextSeeThrough.isEmpty()) {
            renderNextSeeThrough.remove(unit);
        }
        if (!renderNextGlowFills.isEmpty()) {
            renderNextGlowFills.remove(unit);
        }
    }

    static void clearRenderNextView(@Nullable View view) {
        if (view == null || renderNextSeeThrough.isEmpty()) return;
        for (Object unit : RenderNextElementsPatch.getDrawnUnits(view)) {
            renderNextSeeThrough.remove(unit);
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                clearRenderNextView(group.getChildAt(i));
            }
        }
    }

    /**
     * Draws the RenderNext views that entered or left the glowing page again.
     */
    private static void updateRenderNextViews(View root) {
        // The color of the glow behind a background changes as it scrolls and as the glow fades.
        if (!renderNextGlowFills.isEmpty()) {
            PageLight light = lights.get(root);
            List<View> changed = new ArrayList<>();
            for (Iterator<Map.Entry<Object, Integer>> iterator = renderNextGlowFills.entrySet().iterator(); iterator.hasNext(); ) {
                Map.Entry<Object, Integer> entry = iterator.next();
                Object unit = entry.getKey();
                if (unit == null) continue;
                View view = RenderNextElementsPatch.getBackgroundView(unit);
                if (view != null && (!ViewParents.isInside(view, root) || !view.isShown())) continue;
                if (view == null || light == null || light.glowColorAt(view,
                        RenderNextElementsPatch.getBounds(view, unit)) != entry.getValue()) {
                    // Added again when it is drawn again.
                    iterator.remove();
                    if (view != null) changed.add(view);
                }
            }
            for (View view : changed) {
                RenderNextElementsPatch.invalidateWithLayers(view);
            }
        }
        if (renderNextViews.isEmpty()) return;
        for (Iterator<Map.Entry<View, Boolean>> iterator = renderNextViews.entrySet().iterator(); iterator.hasNext(); ) {
            Map.Entry<View, Boolean> entry = iterator.next();
            View view = entry.getKey();
            if (view == null) continue;
            final boolean wasSeeThrough = entry.getValue();
            final boolean inPage = ViewParents.isInside(view, root)
                    || (wasSeeThrough && isDrawn(view) && isInsideOtherPage(view, root));
            if (wasSeeThrough == inPage) continue;
            if (!wasSeeThrough && !view.isAttachedToWindow()) continue;
            iterator.remove();
            if (!inPage) clearRenderNextView(view);
            RenderNextElementsPatch.invalidateWithLayers(view);
        }
    }

    private static void restoreRenderNextViews() {
        List<View> views = new ArrayList<>();
        for (Object unit : renderNextGlowFills.keySet()) {
            View view = unit == null ? null : RenderNextElementsPatch.getBackgroundView(unit);
            if (view != null) views.add(view);
        }
        renderNextGlowFills.clear();
        restoreRenderNextViews(views, renderNextViews);
    }

    /**
     * Gives the views their background back, and also those of the map that are see-through.
     *
     * @param seeThrough If the view is see-through. All views are removed.
     */
    static void restoreRenderNextViews(List<View> views, Map<View, Boolean> seeThrough) {
        seeThrough.forEach((view, isSeeThrough) -> {
            if (view != null && isSeeThrough) {
                views.add(view);
            }
        });
        seeThrough.clear();
        for (View view : views) {
            clearRenderNextView(view);
            RenderNextElementsPatch.invalidateWithLayers(view);
        }
    }

    /**
     * Litho mounts a drawable again elsewhere and keeps its color while its bounds stay the same.
     * The drawables that left the page get their color back, and those mounted in it lose it.
     */
    private static void updateLithoDrawables(View root) {
        if (lithoPending.isEmpty() && lithoSeeThrough.isEmpty() && lithoGlowFills.isEmpty()) return;
        List<Drawable> changed = new ArrayList<>();
        // The color of the glow behind a fill changes as it scrolls and as the glow fades.
        PageLight light = lithoGlowFills.isEmpty() ? null : lights.get(root);
        for (Map.Entry<Drawable, Integer> entry : lithoGlowFills.entrySet()) {
            Drawable drawable = entry.getKey();
            if (drawable == null) continue;
            View host = getDrawableView(drawable);
            if (host != null && (!ViewParents.isInside(host, root) || !host.isShown())) continue;
            if (host == null || light == null || light.glowColorAt(host, drawable.getBounds()) != entry.getValue()) {
                changed.add(drawable);
            }
        }
        for (Iterator<Drawable> iterator = lithoSeeThrough.keySet().iterator(); iterator.hasNext(); ) {
            Drawable drawable = iterator.next();
            if (drawable == null) continue;
            View host = getDrawableView(drawable);
            if (host == null || !ViewParents.isInside(host, root)) {
                // A fill of another page, as the Subscriptions feed while a channel opens over it,
                // keeps its color while that page is still shown, and is chosen again with it.
                if (host != null && isDrawn(host) && isInsideOtherPage(host, root)) continue;
                iterator.remove();
                changed.add(drawable);
            }
        }
        for (Iterator<Drawable> iterator = lithoPending.keySet().iterator(); iterator.hasNext(); ) {
            Drawable drawable = iterator.next();
            if (drawable == null) continue;
            View host = getDrawableView(drawable);
            if (host == null || !host.isAttachedToWindow() || !ViewParents.isInside(host, root)) continue;
            iterator.remove();
            changed.add(drawable);
        }
        // This calls getLithoColor, which adds the drawables to the maps again.
        for (Drawable drawable : changed) {
            chooseColorAgain(drawable);
        }
    }

    private static boolean isInsideOtherPage(View view, View root) {
        for (PageLight light : lights.values()) {
            View other = light.rootRef.get();
            if (other != null && other != root && ViewParents.isInside(view, other)) return true;
        }
        return false;
    }

    private static void restoreLithoDrawables() {
        List<Drawable> drawables = new ArrayList<>(lithoSeeThrough.keySet());
        drawables.addAll(lithoGlowFills.keySet());
        lithoSeeThrough.clear();
        lithoGlowFills.clear();
        for (Drawable drawable : drawables) {
            if (drawable != null) chooseColorAgain(drawable);
        }
    }

    /**
     * The color of a drawable is chosen when its bounds change.
     */
    private static void chooseColorAgain(Drawable drawable) {
        Rect bounds = new Rect(drawable.getBounds());
        drawable.setBounds(0, 0, 0, 0);
        drawable.setBounds(bounds);
        drawable.invalidateSelf();
    }

    /**
     * @return The width of the pane of the page that holds {@code view}, such as the channel
     *         sidebar of the tablet Subscriptions feed, or of the page itself.
     */
    private static int paneWidth(View view, View root) {
        if (PARENT_CONTAINER_ID != 0) {
            for (View current = view; current != null && current != root; current = ViewParents.parentOf(current)) {
                if (hasId(current, PARENT_CONTAINER_ID)) {
                    final int width = current.getWidth();
                    if (width > 0) return width;
                }
            }
        }
        return root.getWidth();
    }

    /**
     * Excludes a vertical side pane (such as the tablet Subscriptions channel sidebar) from the
     * feed sample rectangle so the glow follows the video thumbnails rather than sidebar icons.
     */
    private static void excludeSidePane(View root, Rect rect) {
        if (PARENT_CONTAINER_ID == 0) return;
        View sidebar = root.findViewById(PARENT_CONTAINER_ID);
        if (sidebar == null || !sidebar.isShown()) return;
        Rect sidebarRect = new Rect();
        if (!sidebar.getGlobalVisibleRect(sidebarRect)) return;
        final int sidebarWidth = sidebarRect.width();
        if (sidebarWidth <= 0 || sidebarWidth >= rect.width() / 2) return;
        if (sidebarRect.left <= rect.left + 1 && sidebarRect.right < rect.right) {
            rect.left = sidebarRect.right;
        } else if (sidebarRect.right >= rect.right - 1 && sidebarRect.left > rect.left) {
            rect.right = sidebarRect.left;
        }
    }

    private static void invalidateToolbarSoon() {
        for (long delay : TOOLBAR_REDRAW_DELAYS_MS) {
            handler.postDelayed(PageAmbientColors::invalidateToolbar, delay);
        }
    }

    @Nullable
    private static RecyclerView findList(View view, Rect rect, int minWidth, int minHeight) {
        if (view.getVisibility() != View.VISIBLE) return null;
        if (view instanceof RecyclerView list) {
            return list.getGlobalVisibleRect(rect) && rect.width() >= minWidth && rect.height() >= minHeight
                    ? list : null;
        }
        if (view instanceof ViewGroup group) {
            RecyclerView best = null;
            long bestArea = 0;
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                RecyclerView list = findList(group.getChildAt(i), rect, minWidth, minHeight);
                if (list != null) {
                    list.getGlobalVisibleRect(rect);
                    long area = (long) rect.width() * rect.height();
                    if (area > bestArea) {
                        bestArea = area;
                        best = list;
                    }
                }
            }
            return best;
        }
        return null;
    }

    /**
     * @return The channel top toolbar, whose bottom marks the start of the channel header.
     */
    @Nullable
    private static View findTopToolbar(View view, View root, int minWidth, int depth) {
        if (depth > MAX_PAGE_DEPTH || view.getVisibility() != View.VISIBLE) return null;
        if (view != root && PageLight.isTopToolbar(view, root, minWidth)) return view;
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                View found = findTopToolbar(group.getChildAt(i), root, minWidth, depth + 1);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void visibleWindowRect(View view, int windowX, int windowY,
                                          int left, int top, int right, int bottom,
                                          Rect scratch, Rect out) {
        if (!view.getGlobalVisibleRect(scratch)) {
            out.setEmpty();
            return;
        }
        out.set(windowX + left, windowY + top, windowX + right, windowY + bottom);
        if (!out.intersect(scratch)) {
            out.setEmpty();
        }
    }

    /**
     * Checks if an image is the one that is searched for, and a better match than the images before.
     */
    private interface ImageCheck {
        /**
         * @param located If the window position of the view is known already.
         * @return The window top of the image, or {@link Integer#MIN_VALUE} if it is not a better match.
         */
        int check(View view, int left, int top, int right, int bottom, boolean located);
    }

    /**
     * Checks all images of the view and its children, except the ones of the top toolbar.
     *
     * @param location Set to the window position of the view before a check that has it located.
     * @return The window top of the best match, or {@link Integer#MIN_VALUE} if none is found.
     */
    private static int findImage(View view, View root, int minToolbarWidth, int[] location,
                                 ImageCheck check, int depth) {
        if (depth > MAX_PAGE_DEPTH || view.getVisibility() != View.VISIBLE) return Integer.MIN_VALUE;
        if (view != root && PageLight.isTopToolbar(view, root, minToolbarWidth)) return Integer.MIN_VALUE;
        if (view instanceof ImageView) {
            return check.check(view, 0, 0, view.getWidth(), view.getHeight(), false);
        }
        int bestTop = Integer.MIN_VALUE;
        if (RenderNextElementsPatch.isRenderNextView(view)) {
            boolean located = false;
            for (RenderNextElementsPatch.DrawnImage image : RenderNextElementsPatch.getDrawnImages(view)) {
                if (!RenderNextElementsPatch.hasBounds(image.unit())) continue;
                Rect bounds = image.bounds();
                if (!located) {
                    view.getLocationInWindow(location);
                    located = true;
                }
                final int found = check.check(view, bounds.left, bounds.top, bounds.right, bounds.bottom, true);
                if (found != Integer.MIN_VALUE) bestTop = found;
            }
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                final int found = findImage(group.getChildAt(i), root, minToolbarWidth, location, check, depth + 1);
                if (found != Integer.MIN_VALUE) bestTop = found;
            }
        }
        return bestTop;
    }

    private static int checkBannerCandidate(View view, int left, int top, int right, int bottom,
                                            int pageWidth, int maxBottom, int[] location, boolean located,
                                            long[] bestArea, Rect scratch, Rect outVisible) {
        final int width = right - left;
        final int height = bottom - top;
        if (!AmbientColorMath.isChannelBanner(width, height, pageWidth)) return Integer.MIN_VALUE;
        if (!located) view.getLocationInWindow(location);
        final int windowTop = location[1] + top;
        final long area = (long) width * height;
        if (windowTop >= maxBottom || area <= bestArea[0]) return Integer.MIN_VALUE;
        bestArea[0] = area;
        visibleWindowRect(view, location[0], location[1], left, top, right, bottom, scratch, outVisible);
        return windowTop;
    }

    /**
     * @return The window top of the channel banner (with its visible bounds in {@code outVisible}),
     *         or {@link Integer#MIN_VALUE} if none is found.
     */
    private static int findBanner(View root, int pageWidth, int maxBottom,
                                  int[] location, Rect scratch, Rect outVisible) {
        long[] bestArea = {0};
        return findImage(root, root, pageWidth / 2, location, (view, left, top, right, bottom, located) ->
                checkBannerCandidate(view, left, top, right, bottom, pageWidth, maxBottom,
                        location, located, bestArea, scratch, outVisible), 0);
    }

    private static int checkAvatarCandidate(View view, int left, int top, int right, int bottom,
                                            int minTop, int maxBottom, int minSize, int maxSize,
                                            int[] location, boolean located, int[] bestScore,
                                            Rect scratch, Rect outVisible) {
        final int width = right - left;
        final int height = bottom - top;
        if (width < minSize || width > maxSize || height < minSize || height > maxSize) return Integer.MIN_VALUE;
        if (!located) view.getLocationInWindow(location);
        final int windowTop = location[1] + top;
        if (!AmbientColorMath.isChannelAvatar(width, height, windowTop, minTop, maxBottom, minSize, maxSize)) {
            return Integer.MIN_VALUE;
        }
        final int area = width * height;
        if (bestScore[0] != Integer.MAX_VALUE && (windowTop > bestScore[0]
                || (windowTop == bestScore[0] && area <= bestScore[1]))) {
            return Integer.MIN_VALUE;
        }
        bestScore[0] = windowTop;
        bestScore[1] = area;
        visibleWindowRect(view, location[0], location[1], left, top, right, bottom, scratch, outVisible);
        return windowTop;
    }

    /**
     * @return The window top of the channel header avatar (with its visible bounds in {@code outVisible}),
     *         or {@link Integer#MIN_VALUE} if none is found.
     */
    private static int findChannelAvatar(View root, int minToolbarWidth,
                                         int minTop, int maxBottom, int minSize, int maxSize,
                                         int[] location, Rect scratch, Rect outVisible) {
        int[] bestScore = {Integer.MAX_VALUE, 0};
        return findImage(root, root, minToolbarWidth, location, (view, left, top, right, bottom, located) ->
                checkAvatarCandidate(view, left, top, right, bottom, minTop, maxBottom, minSize, maxSize,
                        location, located, bestScore, scratch, outVisible), 0);
    }

    private static int mapSampleStart(int value, int origin, int span, int sampleSpan) {
        return Math.max(0, Math.min(sampleSpan, (int) Math.ceil((value - origin) * (double) sampleSpan / span)));
    }

    private static int mapSampleEnd(int value, int origin, int span, int sampleSpan) {
        return Math.max(0, Math.min(sampleSpan, (value - origin) * sampleSpan / span));
    }

    private static void mapRegionToSample(Rect source, Rect union, int sampleHeight, int[] out, int offset) {
        final int left = mapSampleStart(source.left, union.left, union.width(), SAMPLE_WIDTH);
        final int top = mapSampleStart(source.top, union.top, union.height(), sampleHeight);
        int right = mapSampleEnd(source.right, union.left, union.width(), SAMPLE_WIDTH);
        int bottom = mapSampleEnd(source.bottom, union.top, union.height(), sampleHeight);
        if (right <= left) right = Math.min(SAMPLE_WIDTH, left + 1);
        if (bottom <= top) bottom = Math.min(sampleHeight, top + 1);
        out[offset] = left;
        out[offset + 1] = top;
        out[offset + 2] = right;
        out[offset + 3] = bottom;
    }

    /**
     * The glow of one page. It is the background of the view of the page, and draws the
     * background the view had under it.
     */
    private static final class PageLight extends BackgroundLight {
        final WeakReference<View> rootRef;
        WeakReference<Object> fragmentRef = new WeakReference<>(null);
        private Page page = Page.NONE;
        private boolean scrollSamplePending;
        /** The page scrolled since the last frame. */
        private boolean scrolled;
        /** The window position of the banner of a channel when it was first found, or else -1. */
        private int bannerTop = -1;
        /** The window position of the avatar of a channel without a banner, or else -1. */
        private int avatarTop = -1;

        /** Colors as shown, faded from {@code from} to {@code to}. */
        private int fromPrimary, fromAccent, toPrimary, toAccent;
        private long fadeStart;
        private boolean fading;
        boolean hasColors;
        /** When the page was last set, for the first samples of a channel. */
        private long pageSetTime;
        private boolean sampledColors;
        @Nullable
        String channelId;
        /**
         * The page starts with the colors of the header of its own channel, as the about page of a
         * channel opened from it, or the channel shown again after it. A page without the header
         * keeps them, and does not take the colors of its text, as the links of the about page.
         */
        private boolean keepsChannelColors;

        private final Paint verticalPaint = new Paint(Paint.DITHER_FLAG);
        private final Paint cornerPaint = new Paint(Paint.DITHER_FLAG);
        private final Paint accentPaint = new Paint(Paint.DITHER_FLAG);
        private int shaderPrimary, shaderAccent, shaderWidth;
        private float shaderReach;
        private boolean shaderDark;
        // The shaders copy these.
        private final int[] verticalColors = new int[VERTICAL_STOPS.length];
        private final int[] radialColors = new int[3];
        private final Matrix shaderMatrix = new Matrix();

        /** Reused between samples, one of which is read back at a time. */
        private boolean sampling;
        @Nullable
        private Bitmap sampleBitmap, expectedBitmap;
        @Nullable
        private Canvas expectedCanvas;
        private int[] samplePixels = new int[0];
        private int[] glowPixels = new int[0];
        private final int[] sampledPageColors = new int[2];
        private final int[] channelSampleRegions = new int[8];

        private final Runnable clearRunnable = this::clearPageBackgrounds;
        /** Token of the delayed first samples of the page. */
        private final Object firstSamplesToken = new Object();
        private final Runnable sampleRunnable = this::sample;
        private final ViewTreeObserver.OnGlobalLayoutListener layoutListener = this::onLayout;
        private final ViewTreeObserver.OnPreDrawListener preDrawListener = () -> {
            onPreDraw();
            return true;
        };
        private final ViewTreeObserver.OnScrollChangedListener scrollListener = this::onScrolled;
        private boolean listening;
        private final int[] location = new int[2];
        /** Bounds of the inline preview player clipped out on the last draw, in root coordinates. */
        private final Rect drawnInlinePlayerClip = new Rect();
        private final Rect inlinePlayerClip = new Rect();
        /** YouTube's own browse background container inside this page, if inflated. */
        private WeakReference<View> paneBackgroundRef = new WeakReference<>(null);
        /** The channel's pinned top toolbar, whose top marks the bottom of the status bar area. */
        private WeakReference<View> topToolbarRef = new WeakReference<>(null);
        /**
         * Covers the status bar strip inside an edge-to-edge channel page above its pinned toolbar,
         * so scrolled header content does not show behind the transparent status bar.
         */
        @Nullable
        private StatusBarCover statusBarCover;
        private boolean statusBarCoverAttached;

        PageLight(View root, boolean seeded) {
            super(root.getBackground());
            rootRef = new WeakReference<>(root);
            root.setBackground(this);
            // A new page, as the home page that is made again when its tab is selected, starts
            // with the colors of the page shown last, and does not fade in from nothing.
            if (seeded && hasSeedColors) {
                fromPrimary = toPrimary = seedPrimary;
                fromAccent = toAccent = seedAccent;
                hasColors = true;
            }
            root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(@NonNull View view) {
                    listen(isLit());
                }

                @Override
                public void onViewDetachedFromWindow(@NonNull View view) {
                    listen(false);
                    if (page == Page.WATCH) {
                        removeAbovePlayerLight();
                        // The content of the watch page may be made again without a change of the player.
                        handler.post(PageAmbientColors::updateWatchPage);
                    }
                }
            });
        }

        boolean isLit() {
            return page != Page.NONE;
        }

        boolean isCurrent() {
            return page == Page.PANEL || PageAmbientColors.isCurrent(fragmentRef.get());
        }

        boolean isHandingOver() {
            return PageAmbientColors.isHandingOver(fragmentRef.get());
        }

        void onCurrentChanged() {
            View root = rootRef.get();
            if (root == null) return;
            if (!isCurrent()) {
                handler.removeCallbacks(sampleRunnable);
                scrollSamplePending = false;
            } else if (isLit() && hasColors) {
                // A page shown again, as the home page after a channel left with back, keeps colors
                // that are not set again, and a channel opened from it starts with them.
                rememberColors();
            }
            invalidateSelf();
            invalidateStatusBarCover();
            root.invalidate();
        }

        void setPage(Page page) {
            this.page = page;
            pageSetTime = SystemClock.uptimeMillis();
            sampledColors = false;
            keepsChannelColors = page == Page.CHANNEL && hasColors && channelId != null
                    && channelId.equals(seedChannelId) && Color.alpha(toPrimary) != 0;
            // The banner of a channel shown before is not where the banner of this one is.
            bannerTop = -1;
            avatarTop = -1;
            topToolbarRef = new WeakReference<>(null);
            View root = rootRef.get();
            if (root == null) return;
            if (page != Page.CHANNEL) removeStatusBarCover(root);
            if (page != Page.WATCH) removeAbovePlayerLight();
            if (root.getBackground() != this) {
                root.setBackground(this);
            }
            handler.removeCallbacks(sampleRunnable);
            // The first samples of a page shown again start over.
            handler.removeCallbacksAndMessages(firstSamplesToken);
            if (isLit()) {
                listen(true);
                if (isCurrent()) clearPageBackgrounds();
                handler.postDelayed(clearRunnable, CLEAR_DELAY_MS);
                if (page == Page.FEED_COLORED) {
                    // These pages have few images of their own, and glow with the colors of the feed.
                    if (hasFeedColors) setColors(feedPrimary, feedAccent);
                    invalidateSelf();
                    return;
                }
                if (page == Page.WATCH || page == Page.PANEL) {
                    // The colors of the thumbnail are set once loaded, and those of a panel are already set.
                    invalidateSelf();
                    return;
                }
                final long now = SystemClock.uptimeMillis();
                for (long delay : page == Page.CHANNEL ? CHANNEL_SAMPLES_MS : FIRST_SAMPLES_MS) {
                    handler.postAtTime(this::sample, firstSamplesToken, now + delay);
                }
                if (page == Page.CHANNEL) {
                    handler.postAtTime(() -> {
                        if (!sampledColors && !keepsChannelColors && isCurrent()) fadeOut();
                    }, firstSamplesToken, now + CHANNEL_NO_COLORS_MS);
                }
            } else {
                listen(false);
                if (!sampling) releaseSampleBitmaps();
                restoreBackgrounds();
            }
            invalidateSelf();
        }

        private void releaseSampleBitmaps() {
            sampleBitmap = expectedBitmap = null;
            expectedCanvas = null;
        }

        private void listen(boolean listen) {
            View root = rootRef.get();
            if (root == null || listen == listening) return;
            ViewTreeObserver observer = root.getViewTreeObserver();
            if (!observer.isAlive()) return;
            listening = listen;
            if (listen) {
                observer.addOnGlobalLayoutListener(layoutListener);
                observer.addOnScrollChangedListener(scrollListener);
                observer.addOnPreDrawListener(preDrawListener);
            } else {
                observer.removeOnGlobalLayoutListener(layoutListener);
                observer.removeOnScrollChangedListener(scrollListener);
                observer.removeOnPreDrawListener(preDrawListener);
            }
        }

        /**
         * Before the frame is drawn, so that a new background never shows without the glow.
         */
        private void onLayout() {
            View root = rootRef.get();
            if (root == null || !root.isShown() || !isCurrent()) return;
            handler.removeCallbacks(clearRunnable);
            clearPageBackgrounds();
            try {
                updatePanel(root);
            } catch (Exception ex) {
                Logger.printException(() -> "updatePanel failure", ex);
            }
        }

        /**
         * The app sets some backgrounds again without a layout, as the blur behind the top bar
         * when the page starts to scroll. They are drawn with the glow over them again before
         * the frame is drawn.
         */
        private void onPreDraw() {
            try {
                View root = rootRef.get();
                if (root == null || !isLit()) return;
                // Also while the page is hidden, as in fullscreen.
                if (page == Page.WATCH) updateAbovePlayer(root);
                if (!root.isShown()) return;
                if (!isCurrent()) {
                    // The page left with back is still drawn while the next one slides in, and
                    // the app sets some of its backgrounds again, as the loading frame filled
                    // with the page color, which would cover its glow until it is cleared again.
                    if (isHandingOver()) rewrapOverlayViews(root);
                    return;
                }
                // The status bar of the watch page is above the player.
                if (page != Page.WATCH && page != Page.PANEL) {
                    updateStatusBar(true);
                    fadeWatchStatusBar(root);
                }
                if (page != Page.PANEL) rewrapAroundViews(root);
                View paneBackground = paneBackgroundRef.get();
                if (paneBackground != null && paneBackground.getVisibility() == View.VISIBLE
                        && ViewParents.isInside(paneBackground, root)) {
                    hidePaneBackground(paneBackground);
                }
                updateStatusBarCover(root);
                // When the app starts, the toolbar can be made after the page.
                View toolbar = NavigationBar.getToolbarLayout();
                if (toolbar != null && !(toolbar.getBackground() instanceof Overlay)) invalidateToolbar();
                if (hasColors) {
                    redrawUnlit(toolbar);
                    for (View view : aroundViews.keySet()) redrawUnlit(view);
                    for (View view : overlayViews.keySet()) redrawUnlit(view);
                    View decor = root.getRootView();
                    redrawUnlit(decor);
                }
                rewrapOverlayViews(root);
                // Litho mounts the images of a row while the list scrolls, without a layout.
                if (scrolled) {
                    scrolled = false;
                    fadeThumbnailBlurs(root, root, 0);
                }
                updateLithoDrawables(root);
                updateRenderNextViews(root);
                redrawMoved(root);
                // Inline preview playback starts, moves, and stops without invalidating the page.
                inlinePlayerBounds(root, inlinePlayerClip);
                if (!inlinePlayerClip.equals(drawnInlinePlayerClip)) {
                    invalidateSelf();
                    root.invalidate();
                }
            } catch (Exception ex) {
                Logger.printException(() -> "onPreDraw failure", ex);
            }
        }

        private final Runnable scrollSampleRunnable = () -> {
            scrollSamplePending = false;
            sample();
        };

        /**
         * A feed follows the images in view while it is scrolled, and not only once it stopped.
         */
        private void onScrolled() {
            scrolled = true;
            View root = rootRef.get();
            if (page != Page.FEED || root == null || !root.isShown() || !isCurrent()) return;
            if (!scrollSamplePending) {
                scrollSamplePending = true;
                handler.postDelayed(scrollSampleRunnable, SCROLL_SAMPLE_INTERVAL_MS);
            }
            handler.removeCallbacks(sampleRunnable);
            handler.postDelayed(sampleRunnable, SCROLL_SAMPLE_INTERVAL_MS + SCROLL_SAMPLE_DELAY_MS);
        }

        /** The backgrounds the app set again over the glow are drawn with it over them again. */
        private static void rewrapOverlayViews(View root) {
            for (View view : overlayViews.keySet()) {
                if (view == null) continue;
                Drawable background = view.getBackground();
                if (background instanceof Overlay || !ViewParents.isInside(view, root)) continue;
                if (opaqueViews.containsKey(view)) {
                    makeOpaqueToolbar(view);
                    continue;
                }
                if (background == null) continue;
                Drawable overlay = overlayFor(view, background, ThemeUtils.getAppBackgroundColor(),
                        isOverlay(view));
                if (overlay != null) view.setBackground(overlay);
            }
        }

        /**
         * Draws the glow over the page colored backgrounds in the page, such as the bar of the
         * tabs, the toolbar of a channel and the blur behind the top bar. These keep their own
         * background, which the app can still change, as the toolbar of a channel that is filled
         * once the page is scrolled: the glow is drawn only where they are filled, and on the
         * page color it looks the same as the glow behind them.
         */
        private void clearPageBackgrounds() {
            try {
                View root = rootRef.get();
                if (root == null || !isLit() || !root.isShown()) return;
                checkThumbnailBlurs(root);
                clearPageBackgrounds(root, root, root.getWidth() / 2, ThemeUtils.getAppBackgroundColor(), 0);
                updateStatusBarCover(root);
                // Above the content of the watch page is the player.
                if (isCurrent() && page != Page.WATCH && page != Page.PANEL) glowAroundPage(root);
            } catch (Exception ex) {
                Logger.printException(() -> "clearPageBackgrounds failure", ex);
            }
        }

        private void clearPageBackgrounds(View view, View root, int minWidth, int pageColor, int depth) {
            if (depth > MAX_PAGE_DEPTH) return;
            if (view != root && hasId(view, PANE_FRAGMENT_BACKGROUND_CONTAINER_ID)) {
                hidePaneBackground(view);
                return;
            }
            if (view != root && hasId(view, WATCH_PANEL_SCRIM_ID)) return;
            final boolean overlay = isOverlay(view);
            if (view != root && overlay) {
                // Also while hidden, as it is shown when the page starts to scroll.
                wrapBackground(view, pageColor, minWidth);
            }
            if (view.getVisibility() != View.VISIBLE) return;
            if (view != root && hasId(view, PARENT_CONTAINER_ID) && view.getWidth() > 0) {
                minWidth = Math.min(minWidth, view.getWidth() / 2);
            }
            if (view instanceof ViewGroup && depth <= MAX_SCRIM_DEPTH && page != Page.WATCH && page != Page.PANEL) hideStatusBarScrims(view);
            final boolean channelToolbar = view != root && page == Page.CHANNEL && isTopToolbar(view, root, minWidth);
            if (channelToolbar || (view != root && hasId(view, FILTER_CONTAINER_ID) && view.getWidth() >= minWidth)
                    || promoBackgrounds.containsKey(view)) {
                if (channelToolbar) topToolbarRef = new WeakReference<>(view);
                makeOpaqueToolbar(view);
            } else if (view != root && !overlay) {
                if (isIndicator(view)) {
                    removeIndicatorRing(view);
                } else {
                    wrapBackground(view, pageColor, minWidth);
                    if (view instanceof ImageView image) fadeThumbnailBlur(image, root);
                }
            }
            if (view instanceof ViewGroup group) {
                // Of a list only its pages and rows as wide as the page, and not the cards of a shelf.
                final boolean list = view instanceof RecyclerView;
                for (int i = 0, count = group.getChildCount(); i < count; i++) {
                    View child = group.getChildAt(i);
                    if (list && child.getWidth() < minWidth) continue;
                    clearPageBackgrounds(child, root, minWidth, pageColor, depth + 1);
                }
            }
        }

        /**
         * The toolbar of a channel, which the header and the tabs are scrolled under. It is
         * transparent, and a blur shows the page under it. On the glow it is filled with the page
         * color and the glow, as the bars of the home page look.
         */
        private static boolean isTopToolbar(View view, View root, int minWidth) {
            if (view.getWidth() < minWidth) return false;
            if (!(view instanceof Toolbar) && !"Toolbar".equals(view.getClass().getSimpleName())
                    && !hasId(view, TOOLBAR_ID)) {
                return false;
            }
            int[] location = new int[2];
            view.getLocationInWindow(location);
            return location[1] < root.getRootView().getHeight() / 4;
        }

        private static void makeOpaqueToolbar(View view) {
            Drawable background = view.getBackground();
            if (background instanceof Overlay overlay) {
                if (overlay.isOpaque()) return;
                background = overlay.original();
            }
            view.setBackground(background instanceof ColorDrawable color
                    ? new ColorLight(view, color, true)
                    : new ToolbarLight(view, background, true));
            overlayViews.put(view, Boolean.TRUE);
            opaqueViews.put(view, Boolean.TRUE);
        }

        private void wrapBackground(View view, int pageColor, int minWidth) {
            Drawable background = view.getBackground();
            if (background == null && hasId(view, COLLAPSING_HEADER_CONTAINER_ID)) {
                // The app fills it with the page color once the playlist is left with back, which is then drawn
                // with the glow before the frame is drawn, see rewrapOverlayViews.
                overlayViews.put(view, Boolean.TRUE);
            }
            if (background == null || background instanceof Overlay || background instanceof PageLight) return;
            final boolean overlayId = isOverlay(view);
            if (!overlayId && view.getWidth() < minWidth) return;
            Drawable overlay = overlayFor(view, background, pageColor, overlayId);
            if (overlay != null) {
                view.setBackground(overlay);
                overlayViews.put(view, Boolean.TRUE);
            }
        }

        @Nullable
        private static Integer solidColor(Drawable background) {
            if (background instanceof ColorDrawable color) {
                return color.getColor();
            }
            if (background instanceof GradientDrawable gradient) {
                ColorStateList colors = gradient.getColor();
                return colors == null ? null : colors.getDefaultColor();
            }
            return null;
        }

        /**
         * @return The background with the glow drawn over it, or null if it is not of the page.
         *         A transparent color is of the page too, as the app can fill it later.
         */
        @Nullable
        static Drawable overlayFor(View view, Drawable background, int pageColor, boolean always) {
            if (background instanceof ColorDrawable color) {
                final int value = color.getColor();
                if (always || Color.alpha(value) == 0 || distance(value, pageColor) <= PAGE_COLOR_DISTANCE) {
                    // Still a ColorDrawable, which the app may expect its background to be.
                    return new ColorLight(view, color, false);
                }
                // Some bars of a channel without a banner have the plain black background of the app,
                // which is darker than a dark theme color. Fill them as the page with the glow.
                if (Color.alpha(value) == 255 && ColorLuma.of(pageColor) <= 64
                        && ColorLuma.of(value) <= 24) {
                    return new ColorLight(view, color, true);
                }
                return null;
            }
            if (always) return new ToolbarLight(view, background);
            // The app bar of a feed can be filled with the page color, as a shape drawable that
            // is not a plain color. The glow is drawn only where it is filled.
            if (isAppBar(view)) {
                return new ToolbarLight(view, background);
            }
            if (background instanceof GradientDrawable gradient) {
                Integer color = solidColor(background);
                if (color != null && Color.alpha(color) > 0 && distance(color, pageColor) <= PAGE_COLOR_DISTANCE) {
                    View panel = appPanelRef.get();
                    return panel != null && ViewParents.isInside(view, panel)
                            ? new GradientLight(view, gradient)
                            : new ToolbarLight(view, background);
                }
            }
            // The touch feedback of the native rows, as those of the history, can be the solid
            // ripple of the theme: its content, not a mask, fills the row with the page background
            // under the ripple. It is kept, as the ripple is masked by it, and the glow is drawn over it.
            Drawable current = background.getCurrent();
            if (current instanceof LayerDrawable layers && !(current instanceof RippleDrawable)) {
                for (int i = 0, count = layers.getNumberOfLayers(); i < count; i++) {
                    if (layers.getDrawable(i) instanceof RippleDrawable ripple) current = ripple;
                }
            }
            if (current instanceof RippleDrawable ripple) {
                for (int i = 0, count = ripple.getNumberOfLayers(); i < count; i++) {
                    if (ripple.getId(i) == android.R.id.mask) continue;
                    Integer color = solidColor(ripple.getDrawable(i).getCurrent());
                    if (color != null && Color.alpha(color) == 255
                            && distance(color, pageColor) <= PAGE_COLOR_DISTANCE) {
                        return new ToolbarLight(view, background);
                    }
                }
            }
            return null;
        }

        private void hidePaneBackground(View view) {
            paneBackgroundRef = new WeakReference<>(view);
            if (view.getVisibility() == View.VISIBLE) {
                view.setVisibility(View.INVISIBLE);
                hiddenPaneBackgrounds.put(view, Boolean.TRUE);
            }
        }

        private void restorePaneBackgrounds(View root) {
            paneBackgroundRef = new WeakReference<>(null);
            for (View view : new ArrayList<>(hiddenPaneBackgrounds.keySet())) {
                if (view != null && ViewParents.isInside(view, root)) {
                    hiddenPaneBackgrounds.remove(view);
                    if (view.getVisibility() == View.INVISIBLE) {
                        view.setVisibility(View.VISIBLE);
                    }
                }
            }
        }

        private void updateStatusBarCover(View root) {
            int coverHeight = 0;
            if (page == Page.CHANNEL) {
                View toolbar = topToolbarRef.get();
                if (toolbar != null && toolbar.isShown() && ViewParents.isInside(toolbar, root)) {
                    root.getLocationInWindow(location);
                    final int rootTop = location[1];
                    toolbar.getLocationInWindow(location);
                    final int toolbarTop = location[1];
                    if (toolbarTop > rootTop && toolbarTop < root.getRootView().getHeight() / 4) {
                        coverHeight = toolbarTop - rootTop;
                    }
                }
            }
            final int width = coverHeight > 0 ? root.getWidth() : 0;
            if (coverHeight > 0 && width > 0) {
                if (statusBarCover == null) {
                    statusBarCover = new StatusBarCover();
                }
                if (!statusBarCoverAttached) {
                    root.getOverlay().add(statusBarCover);
                    statusBarCoverAttached = true;
                }
                Rect bounds = statusBarCover.getBounds();
                if (bounds.left != 0 || bounds.top != 0 || bounds.right != width || bounds.bottom != coverHeight) {
                    statusBarCover.setBounds(0, 0, width, coverHeight);
                }
            } else {
                removeStatusBarCover(root);
            }
        }

        private void removeStatusBarCover(View root) {
            if (statusBarCoverAttached && statusBarCover != null) {
                root.getOverlay().remove(statusBarCover);
                statusBarCoverAttached = false;
            }
        }

        void invalidateStatusBarCover() {
            if (statusBarCoverAttached && statusBarCover != null) {
                statusBarCover.invalidateSelf();
            }
            if (abovePlayerLight != null) abovePlayerLight.invalidateSelf();
        }

        /**
         * The status bar above the player of the watch page, which shows the glow too. In the light theme it stays
         * black, as its icons are white there.
         */
        @Nullable
        private AbovePlayerLight abovePlayerLight;
        private final Rect abovePlayerBounds = new Rect();
        /** The height above the player while it is maximized. */
        private int abovePlayerHeight;

        /**
         * The player moves on its way to the miniplayer and to fullscreen, without a layout of the page.
         * What is above it then is not only the status bar, and is not covered.
         */
        private void updateAbovePlayer(View root) {
            abovePlayerBounds.setEmpty();
            View player = playerRef.get();
            if (Utils.isDarkModeEnabled() && root.isShown() && player != null && player.isShown()) {
                player.getLocationInWindow(playerLocation);
                if (PlayerType.getCurrent() == PlayerType.WATCH_WHILE_MAXIMIZED) {
                    abovePlayerHeight = playerLocation[1];
                }
                final int height = Math.min(playerLocation[1], abovePlayerHeight);
                if (height > 0) {
                    abovePlayerBounds.set(0, 0, root.getRootView().getWidth(), height);
                }
            }
            if (abovePlayerLight == null) {
                if (abovePlayerBounds.isEmpty()) return;
                abovePlayerLight = new AbovePlayerLight(root.getRootView());
            }
            if (!abovePlayerLight.getBounds().equals(abovePlayerBounds)) {
                abovePlayerLight.setBounds(abovePlayerBounds);
            }
        }

        private void removeAbovePlayerLight() {
            if (abovePlayerLight != null) {
                abovePlayerLight.remove();
                abovePlayerLight = null;
            }
        }

        private final class AbovePlayerLight extends TranslucentDrawable {
            private final Paint paint = new Paint();
            private final WeakReference<View> windowRef;

            /**
             * @param window The root view of the window, as the status bar is not a part of the page.
             */
            AbovePlayerLight(View window) {
                windowRef = new WeakReference<>(window);
                window.getOverlay().add(this);
            }

            void remove() {
                View window = windowRef.get();
                if (window != null) window.getOverlay().remove(this);
            }

            @Override
            public void draw(@NonNull Canvas canvas) {
                Rect bounds = getBounds();
                if (bounds.isEmpty() || !hasColors || (!isCurrent() && !isHandingOver())) return;
                final int primary = ColorMix.mix(fromPrimary, toPrimary, fadeFraction());
                if (Color.alpha(primary) == 0) return;
                paint.setColor(ThemeUtils.getAppBackgroundColor() | 0xFF000000);
                canvas.drawRect(bounds, paint);
                // As strong as the top of the glow below the player.
                paint.setColor(withAlpha(primary, glowStrength(true)));
                canvas.drawRect(bounds, paint);
            }
        }

        /** @return How far the colors shown are faded from the last ones to the new ones. */
        private float fadeFraction() {
            return Math.min(1f, (SystemClock.uptimeMillis() - fadeStart) / (float) FADE_MS);
        }

        /** @return The alpha of the main color at the top of the glow. */
        private static int glowStrength(boolean dark) {
            return dark ? 0xB8 : 0xA8;
        }

        private void restoreBackgrounds() {
            View root = rootRef.get();
            if (root == null) return;
            removeStatusBarCover(root);
            restorePaneBackgrounds(root);
            for (View view : new ArrayList<>(overlayViews.keySet())) {
                if (view != null && ViewParents.isInside(view, root) && view.getBackground() instanceof Overlay overlay) {
                    view.setBackground(overlay.original());
                    overlayViews.remove(view);
                }
            }
            restoreLithoDrawables();
            restoreRenderNextViews();
        }

        private final class StatusBarCover extends TranslucentDrawable {
            @Override
            public void draw(@NonNull Canvas canvas) {
                View root = rootRef.get();
                if (root == null || page != Page.CHANNEL || !hasColors || isInsideLitPage(root)) return;
                if (!isCurrent() && !isHandingOver()) return;
                Rect bounds = getBounds();
                if (bounds.isEmpty()) return;
                canvas.save();
                canvas.clipRect(bounds);
                canvas.drawColor(ThemeUtils.getAppBackgroundColor() | 0xFF000000);
                canvas.restore();
                root.getLocationInWindow(location);
                drawGlow(canvas, bounds, location[0], location[1], false);
            }
        }

        private final Bitmap glowSample = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
        private final Canvas glowSampleCanvas = new Canvas(glowSample);
        private final Rect glowSampleBounds = new Rect();
        private final int[] glowSampleLocation = new int[2];

        /**
         * @return The opaque color of the page and its glow at the center of these bounds of the view,
         *         or of their part on the page, as of a row swiped beyond the side of the page.
         */
        int glowColorAt(View view, Rect bounds) {
            View root = rootRef.get();
            view.getLocationInWindow(glowSampleLocation);
            int x = bounds.centerX();
            if (root != null) {
                root.getLocationInWindow(location);
                final int pageLeft = location[0] - glowSampleLocation[0];
                final int pageRight = pageLeft + root.getWidth() - 1;
                x = Math.max(Math.max(bounds.left, pageLeft),
                        Math.min(x, Math.min(bounds.right - 1, pageRight)));
            }
            final int y = bounds.centerY();
            glowSample.eraseColor(ThemeUtils.getAppBackgroundColor() | 0xFF000000);
            glowSampleBounds.set(x, y, x + 1, y + 1);
            glowSampleCanvas.save();
            glowSampleCanvas.translate(-x, -y);
            drawGlow(glowSampleCanvas, glowSampleBounds, glowSampleLocation[0], glowSampleLocation[1], false);
            glowSampleCanvas.restore();
            return glowSample.getPixel(0, 0) | 0xFF000000;
        }

        /**
         * Draws the glow into a canvas whose origin is at the window position given.
         * Only the area of the bounds is drawn.
         */
        void drawGlow(Canvas canvas, Rect bounds, int viewWindowX, int viewWindowY, boolean animate) {
            drawGlow(canvas, bounds, viewWindowX, viewWindowY, animate, false);
        }

        /**
         * @param atop Draw only over what the canvas already has, as over a background that may
         *             be transparent or filled.
         */
        void drawGlow(Canvas canvas, Rect bounds, int viewWindowX, int viewWindowY, boolean animate,
                      boolean atop) {
            View root = rootRef.get();
            if (root == null || !hasColors) return;

            float fraction = fadeFraction();
            int primary = ColorMix.mix(fromPrimary, toPrimary, fraction);
            int accent = ColorMix.mix(fromAccent, toAccent, fraction);

            root.getLocationInWindow(location);
            int rootX = location[0];
            int width = root.getWidth();
            int height = root.getRootView().getHeight();
            // A page that is not laid out yet, as the page shown again after closing Shorts,
            // has no size and nothing to light.
            if (width <= 0 || height <= 0) return;
            boolean dark = Utils.isDarkModeEnabled();
            // The window position the glow starts at.
            final int origin = glowOrigin(root, rootX, location[1]);
            final float reach = (height - origin) * REACH;
            if (reach <= 0) return;
            if (primary != shaderPrimary || accent != shaderAccent || width != shaderWidth
                    || reach != shaderReach || dark != shaderDark) {
                shaderPrimary = primary;
                shaderAccent = accent;
                shaderWidth = width;
                shaderReach = reach;
                shaderDark = dark;
                // With the light of the corner, about 85% at the top.
                final int strength = glowStrength(dark);
                // An eased fall off, so that the glow has no visible end.
                // A long and soft fall off over most of the screen, with the same strength at the top.
                for (int i = 0; i < VERTICAL_STOPS.length; i++) {
                    verticalColors[i] = withAlpha(primary, strength * VERTICAL_STRENGTHS[i] / 100);
                }
                verticalPaint.setShader(new LinearGradient(0, 0, 0, reach,
                        verticalColors, VERTICAL_STOPS, Shader.TileMode.CLAMP));
                // Brighter in the top left corner, as light falling in.
                int bright = AmbientColorMath.brighter(primary, dark);
                // Both lights end above the end of the glow, also on a wide screen,
                // so that they are not cut off there.
                float cornerX = width * 0.08f;
                float cornerRadius = Math.max(width * 0.9f, reach * 0.7f);
                radialColors[0] = withAlpha(bright, 0x70);
                radialColors[1] = withAlpha(bright, 0x2A);
                radialColors[2] = withAlpha(bright, 0);
                RadialGradient corner = new RadialGradient(cornerX, 0, cornerRadius,
                        radialColors, CORNER_STOPS, Shader.TileMode.CLAMP);
                shaderMatrix.setScale(1f, Math.min(1f, reach * 0.85f / cornerRadius), cornerX, 0);
                corner.setLocalMatrix(shaderMatrix);
                cornerPaint.setShader(corner);
                if (accent == primary) {
                    accentPaint.setShader(null);
                } else {
                    float accentX = width * 0.98f;
                    float accentY = reach * 0.08f;
                    float accentRadius = width * 0.85f;
                    radialColors[0] = withAlpha(accent, strength * 50 / 100);
                    radialColors[1] = withAlpha(accent, strength * 16 / 100);
                    radialColors[2] = withAlpha(accent, 0);
                    RadialGradient accentLight = new RadialGradient(accentX, accentY, accentRadius,
                            radialColors, ACCENT_STOPS, Shader.TileMode.CLAMP);
                    shaderMatrix.setScale(1f, Math.min(1f, (reach * 0.8f - accentY) / accentRadius),
                            accentX, accentY);
                    accentLight.setLocalMatrix(shaderMatrix);
                    accentPaint.setShader(accentLight);
                }
            }

            float dx = rootX - viewWindowX;
            float dy = origin - viewWindowY;
            if (dy + reach <= bounds.top || dy >= bounds.bottom) return;

            // A page that is not lit, as the search page, slides in over this one below the status
            // bar, and this page is still drawn above it. The glow fades with the animation of this
            // page, instead of going at once when the page is hidden, or coming back at once.
            int alpha = 255;
            Animation animation = root.getAnimation();
            if (animation != null && page != Page.PANEL && handoverFragmentRef.get() == null) {
                // Between two lit pages, as a channel opened from the home page or left with back,
                // each keeps its glow, also before the new page is given.
                boolean litPageAnimates = false;
                for (Map.Entry<View, PageLight> entry : lights.entrySet()) {
                    View other = entry.getKey();
                    if (other != null && other != root && other.getAnimation() != null
                            && entry.getValue().isLit()) {
                        litPageAnimates = true;
                        break;
                    }
                }
                if (!litPageAnimates) {
                    final long duration = animation.computeDurationHint();
                    final float progress = !animation.hasStarted() ? 0f : duration <= 0 ? 1f
                            : Math.max(0f, Math.min(1f, (root.getDrawingTime() - animation.getStartTime()) / (float) duration));
                    alpha = Math.round(255 * (root.getVisibility() == View.VISIBLE ? progress : 1f - progress));
                    if (animate && progress < 1f) {
                        // While it animates the page is drawn from what it and its views drew last.
                        invalidateSelf();
                        for (View view : drawnLocations.keySet()) {
                            if (view != null && ViewParents.isInside(view, root)) view.invalidate();
                        }
                        invalidateToolbar();
                    }
                    if (alpha == 0) return;
                }
            }

            PorterDuffXfermode mode = atop ? SRC_ATOP : null;
            verticalPaint.setXfermode(mode);
            cornerPaint.setXfermode(mode);
            accentPaint.setXfermode(mode);
            verticalPaint.setAlpha(alpha);
            cornerPaint.setAlpha(alpha);
            accentPaint.setAlpha(alpha);
            canvas.save();
            canvas.clipRect(bounds);
            canvas.translate(dx, dy);
            float top = Math.max(0, bounds.top - dy);
            float bottom = Math.min(reach, bounds.bottom - dy);
            canvas.drawRect(0, top, width, bottom, verticalPaint);
            canvas.drawRect(0, top, width, bottom, cornerPaint);
            if (accentPaint.getShader() != null) {
                canvas.drawRect(0, top, width, bottom, accentPaint);
            }
            canvas.restore();

            // A fade between equal colors draws nothing new.
            if (animate && fading) {
                if (fraction < 1f && (fromPrimary != toPrimary || fromAccent != toAccent)) {
                    invalidateSelf();
                    invalidateToolbar();
                } else {
                    // Redraw the toolbar and surrounding views once more on the final frame
                    // so they do not stay stuck on the previous fade step or accent.
                    fading = false;
                    invalidateToolbar();
                }
            }
        }

        private WeakReference<View> playerRef = new WeakReference<>(null);
        private final int[] playerLocation = new int[2];

        /**
         * @return The window position the glow starts at: the top of the window, the top of a panel, or below
         *         the player of the watch page. The player is not above the content of the page in the
         *         layout of a tablet, and there it starts at the top of the content.
         */
        private int glowOrigin(View root, int rootX, int rootY) {
            if (page == Page.PANEL) {
                View header = PANEL_HEADER_ID == 0 ? null : root.findViewById(PANEL_HEADER_ID);
                if (header == null) return rootY;
                header.getLocationInWindow(playerLocation);
                return playerLocation[1];
            }
            if (page != Page.WATCH) return 0;
            View player = playerRef.get();
            if (player == null || !player.isAttachedToWindow()) {
                View parent = ViewParents.parentOf(root);
                player = parent == null || WATCH_PLAYER_ID == 0 ? null : parent.findViewById(WATCH_PLAYER_ID);
                if (player == null) return rootY;
                playerRef = new WeakReference<>(player);
            }
            if (!player.isShown()) return rootY;
            player.getLocationInWindow(playerLocation);
            final int overlap = Math.min(playerLocation[0] + player.getWidth(), rootX + root.getWidth())
                    - Math.max(playerLocation[0], rootX);
            if (overlap < root.getWidth() / 2) return rootY;
            return Math.max(rootY, playerLocation[1] + Math.round(player.getHeight() * player.getScaleY()));
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            keepCallback(original, this);
            View root = rootRef.get();
            // A page in a lit page shows the glow of that page.
            final boolean lit = root != null && isLit() && !isInsideLitPage(root);
            final boolean current = lit && isCurrent();
            // The glow of a panel is drawn over the backgrounds in it, which have its shape.
            final boolean drawn = page != Page.PANEL && (current || (lit && isHandingOver()));
            // While one lit page slides over the other, each is drawn with the page color below its
            // glow, so that the glow of the page below does not show through the one above.
            final boolean handingOver = drawn && handoverFragmentRef.get() != null;
            final int saveCount = canvas.save();
            if (drawn) {
                clipOutInlinePlayer(canvas, root);
            } else {
                drawnInlinePlayerClip.setEmpty();
            }
            // The content of the watch page has no background of its own, and its page colored backgrounds
            // are see-through: the page under the watch page would show through them.
            if (handingOver || page == Page.WATCH) {
                fillPaint.setColor(ThemeUtils.getAppBackgroundColor() | 0xFF000000);
                canvas.drawRect(getBounds(), fillPaint);
            }
            if (original != null) {
                original.setBounds(getBounds());
                original.draw(canvas);
            }
            if (drawn) {
                root.getLocationInWindow(location);
                drawGlow(canvas, getBounds(), location[0], location[1], true);
            }
            canvas.restoreToCount(saveCount);
        }

        /**
         * The video of an inline preview is drawn below the page, which is transparent over it.
         * The glow is not drawn there, or it would tint the video.
         */
        private void clipOutInlinePlayer(Canvas canvas, View root) {
            inlinePlayerBounds(root, drawnInlinePlayerClip);
            if (!drawnInlinePlayerClip.isEmpty()) {
                canvas.clipOutRect(drawnInlinePlayerClip);
            }
        }

        private void inlinePlayerBounds(View root, Rect out) {
            out.setEmpty();
            ViewGroup container = InlinePlayerContainer.findShown(root);
            if (container == null) return;
            root.getLocationInWindow(location);
            final int rootX = location[0];
            final int rootY = location[1];
            for (int i = 0, count = container.getChildCount(); i < count; i++) {
                View player = container.getChildAt(i);
                if (player.getVisibility() != View.VISIBLE || player.getWidth() == 0 || player.getHeight() == 0) {
                    continue;
                }
                player.getLocationInWindow(location);
                final int left = location[0] - rootX;
                final int top = location[1] - rootY;
                final int width = Math.round(player.getWidth() * player.getScaleX());
                final int height = Math.round(player.getHeight() * player.getScaleY());
                if (width <= 0 || height <= 0) continue;
                if (out.isEmpty()) {
                    out.set(left, top, left + width, top + height);
                } else {
                    out.union(left, top, left + width, top + height);
                }
            }
        }

        private final Paint fillPaint = new Paint();

        /**
         * Reads back the page as it is on screen, and takes the main color of its images.
         */
        private void sample() {
            try {
                if (sampling) return;
                View root = rootRef.get();
                if (root == null || !isLit() || !isCurrent() || !root.isShown()) return;
                // The page would take the colors of the panel that covers it, which glows with the colors of the page.
                if (isPanelGlowing()) return;
                if (PlayerType.getCurrent().isMaximizedOrFullscreen()) return;
                Activity activity = Utils.getActivity();
                if (activity == null) return;
                Window window = activity.getWindow();
                final int windowHeight = root.getRootView().getHeight();

                Rect rect = new Rect();
                if (!root.getGlobalVisibleRect(rect)) return;

                Page sampledPage = page;
                Rect bannerRect = new Rect();
                Rect avatarRect = new Rect();
                int ignoredForeground = 0;
                if (sampledPage == Page.CHANNEL) {
                    // The banner and the avatar, which are at the top while the page is new.
                    // Banners load slowly, and a page without colors yet is sampled for longer.
                    if (SystemClock.uptimeMillis() - pageSetTime > CHANNEL_SAMPLES_MS[CHANNEL_SAMPLES_MS.length - 1] + 500) {
                        return;
                    }
                    // On channel pages NavigationBar.getToolbarLayout() is toolbar_container, which
                    // wraps the whole collapsing header (banner, avatar, buttons). On bannerless
                    // channels its height can be under a third of the screen, which would push
                    // rect.top below the avatar and sample the tab content instead. Use the actual
                    // top toolbar inside the page.
                    View pageToolbar = findTopToolbar(root, root, rect.width() / 2, 0);
                    if (pageToolbar != null) {
                        pageToolbar.getLocationInWindow(location);
                        int pageToolbarBottom = location[1] + pageToolbar.getHeight();
                        if (pageToolbarBottom < rect.top + windowHeight / 3) {
                            rect.top = Math.max(rect.top, pageToolbarBottom);
                        }
                    }
                    // The header scrolls with the page, and what is at the top then are videos.
                    final float density = root.getResources().getDisplayMetrics().density;
                    final int pageWidth = rect.width();
                    Rect visibleScratch = new Rect();
                    final int foundBannerTop = findBanner(root, pageWidth, rect.top + windowHeight / 2,
                            location, visibleScratch, bannerRect);
                    if (foundBannerTop != Integer.MIN_VALUE) {
                        if (bannerTop < 0) bannerTop = foundBannerTop;
                        if (foundBannerTop < bannerTop - windowHeight / 50) return;
                        if (!bannerRect.isEmpty() && !bannerRect.intersect(rect)) {
                            bannerRect.setEmpty();
                        }
                    } else if (bannerTop >= 0) {
                        // Scrolled out of the list.
                        return;
                    }
                    final int minAvatarSize = Math.round(44 * density);
                    final int maxAvatarSize = Math.round(140 * density);
                    final int avatarMinTop = !bannerRect.isEmpty()
                            ? bannerRect.bottom - bannerRect.height() / 2
                            : rect.top;
                    final int avatarMaxBottom = !bannerRect.isEmpty()
                            ? bannerRect.bottom + Math.round(180 * density)
                            : rect.top + Math.max(Math.round(pageWidth * 0.5f), Math.round(240 * density));
                    final int foundAvatarTop = findChannelAvatar(root, pageWidth / 2,
                            avatarMinTop, avatarMaxBottom, minAvatarSize, maxAvatarSize,
                            location, visibleScratch, avatarRect);
                    if (foundAvatarTop != Integer.MIN_VALUE) {
                        if (foundBannerTop == Integer.MIN_VALUE) {
                            if (avatarTop < 0) avatarTop = foundAvatarTop;
                            if (foundAvatarTop < avatarTop - windowHeight / 50) return;
                        }
                        if (!avatarRect.isEmpty() && !avatarRect.intersect(rect)) {
                            avatarRect.setEmpty();
                        }
                    } else if (foundBannerTop == Integer.MIN_VALUE && avatarTop >= 0) {
                        return;
                    }
                    RecyclerView list = findList(root, new Rect(), pageWidth / 2, windowHeight / 4);
                    if (list != null && list.computeVerticalScrollOffset() > 0) return;
                    // Restrict sampling to the banner and avatar images so custom foreground colors
                    // on the channel title, handle, and subscribe button do not dominate the glow.
                    if (!bannerRect.isEmpty() && !avatarRect.isEmpty()) {
                        rect.set(bannerRect);
                        rect.union(avatarRect);
                    } else if (!bannerRect.isEmpty()) {
                        rect.set(bannerRect);
                    } else if (!avatarRect.isEmpty()) {
                        rect.set(avatarRect);
                    } else {
                        if (keepsChannelColors) return;
                        rect.bottom = Math.min(rect.bottom, rect.top + Math.round(pageWidth * 0.5f));
                        ignoredForeground = ThemeUtils.getAppForegroundColor();
                    }
                } else {
                    // Below the toolbar.
                    View toolbar = NavigationBar.getToolbarLayout();
                    if (toolbar != null && toolbar.isShown()) {
                        int[] toolbarLocation = new int[2];
                        toolbar.getLocationInWindow(toolbarLocation);
                        int toolbarBottom = toolbarLocation[1] + toolbar.getHeight();
                        if (toolbarBottom < rect.top + windowHeight / 3) {
                            rect.top = Math.max(rect.top, toolbarBottom);
                        }
                    }
                    // The images near the top, where the glow is.
                    rect.bottom = Math.min(rect.bottom, Math.round(windowHeight * 0.6f));
                    excludeSidePane(root, rect);
                }
                if (rect.width() <= 0 || rect.height() <= 0) return;

                final int sampleWidth = SAMPLE_WIDTH;
                final int sampleHeight = Math.max(8, Math.min(160,
                        Math.round(SAMPLE_WIDTH * rect.height() / (float) rect.width())));
                int[] sampleRegions;
                if (!bannerRect.isEmpty() && !avatarRect.isEmpty()) {
                    mapRegionToSample(bannerRect, rect, sampleHeight, channelSampleRegions, 0);
                    mapRegionToSample(avatarRect, rect, sampleHeight, channelSampleRegions, 4);
                    sampleRegions = channelSampleRegions;
                } else {
                    sampleRegions = null;
                }
                if (expectedCanvas == null || sampleBitmap == null || sampleBitmap.getHeight() != sampleHeight) {
                    sampleBitmap = Bitmap.createBitmap(sampleWidth, sampleHeight, Bitmap.Config.ARGB_8888);
                    expectedBitmap = Bitmap.createBitmap(sampleWidth, sampleHeight, Bitmap.Config.ARGB_8888);
                    expectedCanvas = new Canvas(expectedBitmap);
                }
                Bitmap bitmap = sampleBitmap;
                Bitmap expected = expectedBitmap;
                // What the glow looks like there now, so that it is not taken for an image.
                Canvas canvas = expectedCanvas;
                canvas.save();
                canvas.drawColor(ThemeUtils.getAppBackgroundColor(), PorterDuff.Mode.SRC);
                canvas.scale(sampleWidth / (float) rect.width(), sampleHeight / (float) rect.height());
                drawGlow(canvas, new Rect(0, 0, rect.width(), rect.height()), rect.left, rect.top, false);
                canvas.restore();

                final int sampledIgnoredForeground = ignoredForeground;
                Rect copiedRect = new Rect(rect);
                sampling = true;
                // Before Android 14 the request blocks until the copy is finished.
                Utils.runOnBackgroundThread(() -> {
                    try {
                        PixelCopy.request(window, copiedRect, bitmap, result -> {
                            sampling = false;
                            try {
                                if (!isLit()) {
                                    releaseSampleBitmaps();
                                    return;
                                }
                                if (result != PixelCopy.SUCCESS || page != sampledPage || !isCurrent()) return;
                                analyze(bitmap, expected, sampledIgnoredForeground, sampleRegions);
                            } catch (Exception ex) {
                                Logger.printException(() -> "analyze failure", ex);
                            }
                        }, handler);
                    } catch (IllegalArgumentException ex) {
                        // The window has no surface, such as while the app opens or closes.
                        // The page is sampled again with the next change.
                        handler.post(() -> sampling = false);
                        Logger.printDebug(() -> "Window cannot be sampled", ex);
                    } catch (Exception ex) {
                        handler.post(() -> sampling = false);
                        Logger.printException(() -> "sample copy failure", ex);
                    }
                });
            } catch (Exception ex) {
                sampling = false;
                Logger.printException(() -> "sample failure", ex);
            }
        }

        private void analyze(Bitmap bitmap, Bitmap expected, int ignoredForeground, @Nullable int[] sampleRegions) {
            final int width = bitmap.getWidth();
            final int height = bitmap.getHeight();
            final int count = width * height;
            if (samplePixels.length != count) {
                samplePixels = new int[count];
                glowPixels = new int[count];
            }
            bitmap.getPixels(samplePixels, 0, width, 0, 0, width, height);
            expected.getPixels(glowPixels, 0, width, 0, 0, width, height);
            if (!AmbientColorMath.pageColors(samplePixels, glowPixels, width, height,
                    page == Page.CHANNEL, Utils.isDarkModeEnabled(), ignoredForeground, sampleRegions,
                    sampledPageColors)) {
                return;
            }
            sampledColors = true;
            setColors(sampledPageColors[0], sampledPageColors[1]);
        }

        /** The page had no colors of its own, and does not keep those of the page before. */
        private void fadeOut() {
            if (!hasColors || Color.alpha(toPrimary) == 0) return;
            float fraction = fadeFraction();
            fromPrimary = ColorMix.mix(fromPrimary, toPrimary, fraction);
            fromAccent = ColorMix.mix(fromAccent, toAccent, fraction);
            toPrimary &= 0x00FFFFFF;
            toAccent &= 0x00FFFFFF;
            fadeStart = SystemClock.uptimeMillis();
            fading = true;
            invalidateSelf();
            invalidateToolbar();
        }

        private void setPanelColors(PageLight light) {
            if (hasColors && toPrimary == light.toPrimary && toAccent == light.toAccent) return;
            fromPrimary = toPrimary = light.toPrimary;
            fromAccent = toAccent = light.toAccent;
            hasColors = true;
            invalidateToolbar();
        }

        private void setColors(int primary, int accent) {
            if (hasColors && Color.alpha(toPrimary) != 0 && distance(primary, toPrimary) < MIN_COLOR_CHANGE
                    && distance(accent, toAccent) < MIN_COLOR_CHANGE) {
                return;
            }
            float fraction = fadeFraction();
            if (hasColors) {
                fromPrimary = ColorMix.mix(fromPrimary, toPrimary, fraction);
                fromAccent = ColorMix.mix(fromAccent, toAccent, fraction);
            } else {
                // Fade in from nothing.
                fromPrimary = primary & 0x00FFFFFF;
                fromAccent = accent & 0x00FFFFFF;
            }
            toPrimary = primary;
            toAccent = accent;
            hasColors = true;
            fadeStart = SystemClock.uptimeMillis();
            fading = true;
            if (isCurrent()) {
                rememberColors();
                View root = rootRef.get();
                if (root != null) {
                    updateLithoDrawables(root);
                    updateRenderNextViews(root);
                }
            }
            invalidateSelf();
            invalidateToolbar();
        }

        /** The colors of the page shown, which a new page starts with. */
        private void rememberColors() {
            // The colors of a video are not those of a page, and those of a panel are of the page under it.
            if (page == Page.WATCH || page == Page.PANEL) return;
            hasSeedColors = true;
            seedPrimary = toPrimary;
            seedAccent = toAccent;
            seedChannelId = page == Page.CHANNEL && (sampledColors || keepsChannelColors) ? channelId : null;
            if (page == Page.FEED) {
                hasFeedColors = true;
                feedPrimary = toPrimary;
                feedAccent = toAccent;
            }
        }
    }

    /**
     * A view that is given a new background clears the callback of its old one, which the wrapper
     * still draws. Without it, a change the app makes to the old background, such as the status bar
     * of the 'You' tab that becomes opaque when scrolled, would not redraw the view.
     */
    private static void keepCallback(@Nullable Drawable original, Drawable.Callback wrapper) {
        if (original != null && original.getCallback() != wrapper) {
            original.setCallback(wrapper);
        }
    }

    /**
     * The cards of a newer A/B test show a blurred image of the bottom of the thumbnail, that
     * fades into the color of the card, right below the thumbnail or behind the metadata. The
     * card is see-through on a glowing page, and the image would be a band with a hard edge.
     * In a lit page the image below the thumbnail fades out into the glow instead, and the
     * image behind the metadata is not shown, as the rest of the card.
     */
    private static void fadeThumbnailBlur(ImageView view, View root) {
        if (thumbnailBlurs.containsKey(view) || view.getForeground() != null) return;
        final int kind = thumbnailBlurKind(view, root);
        if (kind == BLUR_NONE || kind == BLUR_UNKNOWN) return;
        ThumbnailBlurFade fade = new ThumbnailBlurFade(view, kind);
        thumbnailBlurs.put(view, fade);
        view.setForeground(fade);
        // The fade takes away from what the view draws, and not from the page under it.
        view.setLayerType(View.LAYER_TYPE_HARDWARE, null);
    }

    /**
     * @return The page that the view is in while it glows, or null if it does not glow:
     *         the watch page while it is see-through, or a lit page. Also the page left, as the home feed
     *         while a channel opened from it slides in, which keeps its glow until it is no longer shown.
     */
    @Nullable
    private static View glowingRootOf(View view) {
        View root = seeThroughPageRef.get();
        if (root != null && ViewParents.isInside(view, root)) return root;
        for (PageLight light : lights.values()) {
            root = light.rootRef.get();
            if (root != null && light.isLit() && light.hasColors
                    && (light.isCurrent() || light.isHandingOver())
                    && isDrawn(root) && ViewParents.isInside(view, root)) {
                return root;
            }
        }
        return null;
    }

    /**
     * The header of a playlist has a background of its own. Its 'Play all' button is wider than half of the page
     * and is white as a light page. Its black text is not readable over the header without it.
     *
     * @param width The width of a background of the view.
     * @return If the background is of a button in the header of a playlist.
     */
    private static boolean isHeaderButton(View view, int width, View root) {
        PageLight light = lights.get(root);
        if (light == null || light.page != Page.FEED_COLORED) return false;
        for (View current = view; current != null && current != root; current = ViewParents.parentOf(current)) {
            if (hasId(current, COLLAPSING_HEADER_CONTAINER_ID)) return width < current.getWidth();
        }
        return false;
    }

    private static void fadeThumbnailBlurs(View view, View root, int depth) {
        if (depth > MAX_PAGE_DEPTH || view.getVisibility() != View.VISIBLE) return;
        if (view instanceof ImageView image) {
            fadeThumbnailBlur(image, root);
        } else if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                fadeThumbnailBlurs(group.getChildAt(i), root, depth + 1);
            }
        }
    }

    /** Litho uses its image views again for other images. */
    private static void checkThumbnailBlurs(View root) {
        for (ImageView view : new ArrayList<>(thumbnailBlurs.keySet())) {
            if (view == null || !ViewParents.isInside(view, root)) continue;
            ThumbnailBlurFade fade = thumbnailBlurs.get(view);
            final int kind = thumbnailBlurKind(view, root);
            // The image keeps its fade while its thumbnail is above the top of the list.
            if (kind == BLUR_UNKNOWN) continue;
            if (kind != BLUR_NONE) {
                if (fade != null && fade.kind != kind) {
                    fade.kind = kind;
                    view.invalidate();
                }
                continue;
            }
            thumbnailBlurs.remove(view);
            if (view.getForeground() == fade) view.setForeground(null);
            view.setLayerType(View.LAYER_TYPE_NONE, null);
        }
    }

    /**
     * The cards of the watch page are see-through with the Enhanced Ambient mode, as in a lit page,
     * and their blurred images of the thumbnail fade out the same way.
     * Run again when the page has changed or scrolled.
     *
     * @param page The watch page while it is see-through, or null once it is not.
     */
    static void fadeSeeThroughPageThumbnailBlurs(@Nullable View page) {
        View oldPage = seeThroughPageRef.get();
        if (oldPage != page) {
            seeThroughPageRef = new WeakReference<>(page);
            if (oldPage != null) {
                for (ImageView view : new ArrayList<>(thumbnailBlurs.keySet())) {
                    if (view == null || !ViewParents.isInside(view, oldPage)) continue;
                    ThumbnailBlurFade fade = thumbnailBlurs.remove(view);
                    if (view.getForeground() == fade) view.setForeground(null);
                    view.setLayerType(View.LAYER_TYPE_NONE, null);
                }
            }
        }
        if (page == null) return;
        checkThumbnailBlurs(page);
        fadeThumbnailBlurs(page, page, 0);
    }

    private static void invalidateThumbnailBlurs() {
        for (ImageView view : thumbnailBlurs.keySet()) {
            if (view != null) view.invalidate();
        }
    }

    /**
     * An image as wide as the page and much less high, below a thumbnail of the same row.
     * Litho mounts only what the list shows, so the thumbnail of a row that starts above the top
     * of the list is not there.
     */
    private static int thumbnailBlurKind(ImageView view, View root) {
        final int width = view.getWidth();
        final int height = view.getHeight();
        // Also before its image is loaded, which does not lay out the page again.
        if (width <= 0 || height <= 0 || height > width * MAX_BLUR_HEIGHT_FRACTION) {
            return BLUR_NONE;
        }
        View row = view;
        View list;
        while (true) {
            list = ViewParents.parentOf(row);
            if (list == null || list == root) return BLUR_NONE;
            if (list instanceof RecyclerView) break;
            row = list;
        }
        if (list.getWidth() < root.getWidth() / 2 || width < list.getWidth() * THUMBNAIL_WIDTH_FRACTION) {
            return BLUR_NONE;
        }
        int[] location = new int[2];
        view.getLocationInWindow(location);
        final int top = location[1];
        View thumbnail = findThumbnailAbove(row, view, top, width);
        if (thumbnail == null) {
            ViewGroup group = (ViewGroup) list;
            if (row.getTop() >= (group.getClipToPadding() ? group.getPaddingTop() : 0)) return BLUR_NONE;
            return BLUR_UNKNOWN;
        }
        thumbnail.getLocationInWindow(location);
        return top - (location[1] + thumbnail.getHeight()) <= THUMBNAIL_BLUR_GAP
                ? BLUR_BELOW_THUMBNAIL
                : BLUR_BEHIND_METADATA;
    }

    @Nullable
    private static View findThumbnailAbove(View view, ImageView blur, int top, int width) {
        if (view.getVisibility() != View.VISIBLE) return null;
        if (view instanceof ImageView && view != blur && view.getWidth() >= width * THUMBNAIL_WIDTH_FRACTION
                && view.getHeight() >= view.getWidth() * MIN_THUMBNAIL_HEIGHT_FRACTION) {
            int[] location = new int[2];
            view.getLocationInWindow(location);
            return location[1] + view.getHeight() <= top + THUMBNAIL_BLUR_GAP ? view : null;
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                View found = findThumbnailAbove(group.getChildAt(i), blur, top, width);
                if (found != null) return found;
            }
        }
        return null;
    }

    /**
     * Drawn over the image in its own layer, while the page of the image glows: keeps the top
     * of an image below the thumbnail and takes it away towards the bottom, and takes away all
     * of an image behind the metadata.
     */
    private static final class ThumbnailBlurFade extends TranslucentDrawable {
        private final WeakReference<View> viewRef;
        private final Paint paint = new Paint();
        private int kind;
        private int shaderHeight = -1;

        ThumbnailBlurFade(View view, int kind) {
            viewRef = new WeakReference<>(view);
            this.kind = kind;
            paint.setXfermode(DST_IN);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            View view = viewRef.get();
            if (view == null || view.getLayerType() == View.LAYER_TYPE_NONE) return;
            View root = glowingRootOf(view);
            if (root == null) return;
            // Until the view is checked again, after Litho used it for another image.
            if (view.getHeight() > view.getWidth() * MAX_BLUR_HEIGHT_FRACTION) return;
            Rect bounds = getBounds();
            if (kind == BLUR_BEHIND_METADATA) {
                canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR);
                return;
            }
            if (bounds.height() != shaderHeight) {
                shaderHeight = bounds.height();
                paint.setShader(new LinearGradient(0, bounds.top, 0, bounds.bottom,
                        new int[]{Color.BLACK, Color.BLACK, Color.TRANSPARENT},
                        new float[]{0f, BLUR_FADE_START, 1f}, Shader.TileMode.CLAMP));
            }
            canvas.drawRect(bounds, paint);
        }
    }

    private interface Overlay {
        @Nullable
        Drawable original();

        boolean isOpaque();

        /** If it was last drawn while no page glowed, and is drawn again once one does. */
        boolean drewUnlit();
    }

    /**
     * @return The glow drawn over the background of the view. A view of the watch page has the glow of the
     *         watch page only, also while the page under it glows, as while the player leaves to the miniplayer.
     */
    @Nullable
    private static PageLight lightOver(View view) {
        View watch = viewOf(WATCH_PAGE);
        if (watch == null || !ViewParents.isInside(view, watch)) return shownLight(view);
        PageLight light = lights.get(watch);
        return light != null && light.isLit() && light.hasColors && (light.isCurrent() || light.isHandingOver())
                ? light : null;
    }

    /** Views drawn before the page had its glow, as when the app starts, are drawn again. */
    private static void redrawUnlit(@Nullable View view) {
        if (view != null && view.getBackground() instanceof Overlay overlay && overlay.drewUnlit()) {
            view.invalidate();
        }
    }

    private static final int[] overlayLocation = new int[2];

    private static final int[] pageLocation = new int[2];

    private static long packLocation(int[] location) {
        return ((long) location[0] << 32) | (location[1] & 0xFFFFFFFFL);
    }

    /**
     * The glow of a view depends on where it is in the window, but a view that is moved without
     * a layout, as the tabs of a channel while its header collapses, is not drawn again.
     */
    private static void redrawMoved(View root) {
        int[] location = new int[2];
        for (Map.Entry<View, Long> entry : drawnLocations.entrySet()) {
            View view = entry.getKey();
            if (view == null || !view.isShown() || !ViewParents.isInside(view, root)) continue;
            view.getLocationInWindow(location);
            if (packLocation(location) != entry.getValue()) view.invalidate();
        }
    }

    /**
     * Draws the background with the part of the glow of the page behind it over it.
     *
     * @param opaque      Fill the bounds with the page color and the glow, whatever the background is,
     *                    as a toolbar the content of the page is scrolled under.
     * @param outsidePage Only around the page, which draws the glow itself, as the window
     *                    background under the status bar.
     */
    private static void drawOverlay(Canvas canvas, @Nullable View view, @Nullable Drawable original, Rect bounds,
                                    boolean opaque, boolean outsidePage) {
        if (original != null) {
            original.setBounds(bounds);
        }
        PageLight light = view == null ? null : lightOver(view);
        if (view == null || light == null) {
            if (original != null) original.draw(canvas);
            return;
        }
        view.getLocationInWindow(overlayLocation);
        drawnLocations.put(view, packLocation(overlayLocation));
        if (outsidePage) {
            View root = light.rootRef.get();
            if (root == null) return;
            root.getLocationInWindow(pageLocation);
            final int left = pageLocation[0] - overlayLocation[0];
            final int top = pageLocation[1] - overlayLocation[1];
            // While one lit page slides over the other, as a channel left with back, the page is
            // not where its layout puts it, and each page fills its part with the page color.
            // The glow is drawn under them, and not cut out where the page will be.
            final boolean clipPage = root.getAnimation() == null || handoverFragmentRef.get() == null;
            if (opaque) {
                canvas.save();
                if (clipPage) canvas.clipOutRect(left, top, left + root.getWidth(), top + root.getHeight());
                drawOverlay(canvas, view, original, bounds, true, false);
                canvas.restore();
                return;
            }
            if (original == null) return;
            // The background is still drawn under the page, which can have none of its own.
            final int alpha = original instanceof ColorDrawable color
                    ? Color.alpha(color.getColor()) * color.getAlpha() / 255 : -1;
            if (alpha == 0) return;
            final int layer = alpha == 255 ? -1
                    : canvas.saveLayer(bounds.left, bounds.top, bounds.right, bounds.bottom, null);
            original.draw(canvas);
            canvas.save();
            if (clipPage) canvas.clipOutRect(left, top, left + root.getWidth(), top + root.getHeight());
            light.drawGlow(canvas, bounds, overlayLocation[0], overlayLocation[1], false, alpha != 255);
            canvas.restore();
            if (layer >= 0) canvas.restoreToCount(layer);
            return;
        }
        if (opaque) {
            canvas.save();
            canvas.clipRect(bounds);
            canvas.drawColor(ThemeUtils.getAppBackgroundColor());
            canvas.restore();
            light.drawGlow(canvas, bounds, overlayLocation[0], overlayLocation[1], false);
            return;
        }
        // The page already glows behind it. The glow is only drawn over what the background
        // fills, as the bar that is filled when the page is scrolled, and not twice. Also
        // outside the page, where a background without a fill would show a cut glow.
        if (original == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && original instanceof GlassTopBarDrawable glass) {
            // Over the glass the glow would cover the blurred feed.
            // The glass also draws views of the feed, which can change the shared location.
            final int windowX = overlayLocation[0];
            final int windowY = overlayLocation[1];
            glass.draw(canvas, (glassCanvas, glassBounds) ->
                    light.drawGlow(glassCanvas, glassBounds, windowX, windowY, false));
            return;
        }
        if (original instanceof ColorDrawable color) {
            final int alpha = Color.alpha(color.getColor()) * color.getAlpha() / 255;
            if (alpha == 0) return;
            if (alpha == 255) {
                // Filled: the same without a layer.
                original.draw(canvas);
                light.drawGlow(canvas, bounds, overlayLocation[0], overlayLocation[1], false);
                return;
            }
        }
        int layer = canvas.saveLayer(bounds.left, bounds.top, bounds.right, bounds.bottom, null);
        original.draw(canvas);
        light.drawGlow(canvas, bounds, overlayLocation[0], overlayLocation[1], false, true);
        canvas.restoreToCount(layer);
    }

    /**
     * A ColorDrawable drawn in place of a color background of a view, with the light over it.
     * Its color, alpha, tint and color filter are those of the background it wraps, so YouTube
     * still changes the background through it.
     */
    abstract static class WrappedColorLight extends ColorDrawable implements DrawableContainer {
        final WeakReference<View> viewRef;
        /**
         * Null only while the constructor of ColorDrawable runs.
         */
        @Nullable
        final ColorDrawable original;

        WrappedColorLight(View view, ColorDrawable background) {
            super(background.getColor());
            viewRef = new WeakReference<>(view);
            original = background;
            background.setCallback(this);
        }

        @Override
        public void setColor(int color) {
            if (original == null) {
                // From the constructor of ColorDrawable.
                super.setColor(color);
            } else {
                original.setColor(color);
            }
        }

        @Override
        public int getColor() {
            return original == null ? super.getColor() : original.getColor();
        }

        @Override
        public void setAlpha(int alpha) {
            if (original == null) {
                super.setAlpha(alpha);
            } else {
                original.setAlpha(alpha);
            }
        }

        @Override
        public int getAlpha() {
            return original == null ? super.getAlpha() : original.getAlpha();
        }

        @Override
        public void setTintList(@Nullable ColorStateList tint) {
            if (original == null) {
                super.setTintList(tint);
            } else {
                original.setTintList(tint);
            }
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
            if (original == null) {
                super.setColorFilter(colorFilter);
            } else {
                original.setColorFilter(colorFilter);
            }
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }

        @NonNull
        @Override
        public Drawable mutate() {
            // The backgrounds of the same resource share their color, and a color the app gives
            // this view must not change the other views.
            if (original != null) original.mutate();
            return this;
        }

        @Override
        protected void onBoundsChange(@NonNull Rect bounds) {
            if (original != null) original.setBounds(bounds);
        }
    }

    /**
     * A color background with the glow over it. It is still a ColorDrawable, and its color and
     * alpha are those of the background it draws.
     */
    private static final class ColorLight extends WrappedColorLight implements Overlay {
        final boolean opaque;
        boolean outsidePage;
        /**
         * Draws nothing while a page with a transparent top bar glows. On a page that keeps the
         * top bar of the theme, it is filled as the top bar when the page scrolls, and is drawn
         * with the glow as the top bar. The app also fills it while a channel slides in, so the
         * page under it does not show in the status bar, and the fill is drawn as the page.
         * It is drawn as the page while any lit page slides in.
         */
        boolean hiddenWhenLit;

        ColorLight(View view, ColorDrawable background, boolean opaque) {
            super(view, background);
            this.opaque = opaque;
        }

        @Nullable
        @Override
        public Drawable original() {
            return original;
        }

        @Override
        public boolean isOpaque() {
            return opaque;
        }

        private boolean drewUnlit;

        @Override
        public boolean drewUnlit() {
            return drewUnlit;
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            keepCallback(original, this);
            drewUnlit = shownLight() == null;
            if (hiddenWhenLit) {
                PageLight light = shownLight();
                if (light == null) {
                    if (original != null) {
                        original.setBounds(getBounds());
                        original.draw(canvas);
                    }
                    return;
                }
                // The app clears the fill while a page slides in, as a playlist opened from the You tab,
                // so the page it leaves would show in the status bar.
                View root = light.rootRef.get();
                if (root != null && root.getAnimation() != null && handoverFragmentRef.get() != null) {
                    drawOverlay(canvas, viewRef.get(), original, getBounds(), true, outsidePage);
                    return;
                }
                if (light.page != Page.FEED_COLORED) {
                    if (original != null && Color.alpha(original.getColor()) * original.getAlpha() / 255 == 255) {
                        drawOverlay(canvas, viewRef.get(), original, getBounds(), true, outsidePage);
                    }
                    return;
                }
            }
            drawOverlay(canvas, viewRef.get(), original, getBounds(), opaque, outsidePage);
        }
    }

    /**
     * The background of a part of a panel with the glow over it. The app casts it to a {@link GradientDrawable},
     * to change its corners as the panel opens and is dragged.
     */
    private static final class GradientLight extends GradientDrawable implements Overlay {
        private final WeakReference<View> viewRef;
        private final GradientDrawable original;

        GradientLight(View view, GradientDrawable original) {
            viewRef = new WeakReference<>(view);
            this.original = original;
            super.setColor(original.getColor());
            float[] radii = null;
            try {
                radii = original.getCornerRadii();
            } catch (Exception ex) {
                // Before Android 10 this fails for a drawable that has one radius for all corners.
            }
            if (radii == null) {
                super.setCornerRadius(original.getCornerRadius());
            } else {
                super.setCornerRadii(radii);
            }
        }

        @Override
        public void setColor(int color) {
            super.setColor(color);
            original.setColor(color);
        }

        @Override
        public void setColor(@Nullable ColorStateList color) {
            super.setColor(color);
            original.setColor(color);
        }

        @Override
        public void setCornerRadius(float radius) {
            super.setCornerRadius(radius);
            original.setCornerRadius(radius);
        }

        @Override
        public void setCornerRadii(@Nullable float[] radii) {
            super.setCornerRadii(radii);
            original.setCornerRadii(radii);
        }

        @Override
        public Drawable original() {
            return original;
        }

        @Override
        public boolean isOpaque() {
            return false;
        }

        @Override
        public boolean drewUnlit() {
            return false;
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            View view = viewRef.get();
            PageLight light = view == null ? null : lightOver(view);
            if (light == null) {
                super.draw(canvas);
                return;
            }
            view.getLocationInWindow(overlayLocation);
            drawnLocations.put(view, packLocation(overlayLocation));
            Rect bounds = getBounds();
            final int layer = canvas.saveLayer(bounds.left, bounds.top, bounds.right, bounds.bottom, null);
            super.draw(canvas);
            light.drawGlow(canvas, bounds, overlayLocation[0], overlayLocation[1], false, true);
            canvas.restoreToCount(layer);
        }
    }

    private static final class ToolbarLight extends BackgroundLight implements Overlay {
        private final WeakReference<View> viewRef;
        final boolean opaque;
        boolean outsidePage;

        ToolbarLight(View view, @Nullable Drawable background) {
            this(view, background, false);
        }

        ToolbarLight(View view, @Nullable Drawable background, boolean opaque) {
            super(background);
            viewRef = new WeakReference<>(view);
            this.opaque = opaque;
        }

        @Nullable
        @Override
        public Drawable original() {
            return original;
        }

        @Override
        public boolean isOpaque() {
            return opaque;
        }

        private boolean drewUnlit;

        @Override
        public boolean drewUnlit() {
            return drewUnlit;
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            keepCallback(original, this);
            drewUnlit = shownLight() == null;
            drawOverlay(canvas, viewRef.get(), original, getBounds(), opaque, outsidePage);
        }

        @Override
        protected boolean onStateChange(@NonNull int[] state) {
            return original != null && original.setState(state);
        }

        @Override
        public boolean isStateful() {
            return original != null && original.isStateful();
        }

        @Override
        public boolean setVisible(boolean visible, boolean restart) {
            if (original != null) original.setVisible(visible, restart);
            return super.setVisible(visible, restart);
        }
    }
}
