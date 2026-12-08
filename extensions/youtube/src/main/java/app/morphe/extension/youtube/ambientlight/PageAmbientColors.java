/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5968
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.ambientlight;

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
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.support.v7.widget.RecyclerView;
import android.view.PixelCopy;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.widget.ImageView;
import android.widget.Toolbar;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.NavigationBar;
import app.morphe.extension.youtube.shared.PlayerType;

/**
 * Spreads a glow of the main color of the images of a page from its top, as the 'You' tab does
 * with the color of the avatar.
 * <p>
 * Feed pages (home, subscriptions) take the color of the thumbnails near the top of the screen,
 * and follow them when the page is scrolled. Channel pages take it from the banner and avatar.
 * The glow is the background of the whole page with all its tabs, and the page colored
 * backgrounds in it, such as the bar of the tabs, are made transparent.
 */
@SuppressWarnings("unused")
public final class PageAmbientColors {
    private PageAmbientColors() {
    }

    private enum Page {
        NONE, FEED, CHANNEL
    }

    /** The setting needs an app restart, so it is read once. */
    private static final boolean ENABLED = Settings.INTERFACE_AMBIENT_COLORS.get();

    private static final String[] FEED_BROWSE_IDS = {
            "FEwhat_to_watch", "FEsubscriptions", "FEtrending", "FEexplore"
    };
    private static final int CHANNEL_ID_LENGTH = 24;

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

    /** How far down the window the glow reaches, of its height. */
    private static final float REACH = 0.86f;
    /** Width of the readback of the page, in pixels. */
    private static final int SAMPLE_WIDTH = 48;
    private static final int HUE_BINS = 24;
    /** A pixel this close to the glow as it was drawn shows the glow, and not an image. */
    private static final int GLOW_DISTANCE = 48;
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
    private static final float THUMBNAIL_WIDTH_FRACTION = 0.9f;
    private static final float MIN_THUMBNAIL_HEIGHT_FRACTION = 0.4f;
    private static final float MAX_BLUR_HEIGHT_FRACTION = 0.3f;
    private static final int THUMBNAIL_BLUR_GAP = 2;
    /** Where the image below a thumbnail starts to fade out. */
    private static final float BLUR_FADE_START = 0.15f;
    /** Not a blurred image of a thumbnail. */
    private static final int BLUR_NONE = 0;
    /** Right below the thumbnail, the image fades its bottom into the card. */
    private static final int BLUR_BELOW_THUMBNAIL = 1;
    /** Further down, the image is the background of the metadata of the card. */
    private static final int BLUR_BEHIND_METADATA = 2;

    private static final Handler handler = new Handler(Looper.getMainLooper());
    private static final Map<Object, Page> fragmentPages = new WeakHashMap<>();
    private static final Map<Object, WeakReference<View>> fragmentViews = new WeakHashMap<>();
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
    /**
     * Compact weak view set combining O(1) WeakHashMap deduplication with zero-allocation
     * flat array iteration on 120Hz onPreDraw frames.
     */
    private static final class ViewEntry extends WeakReference<View> {
        int index;

        ViewEntry(View referent, int index) {
            super(referent);
            this.index = index;
        }
    }

    private static final class WeakViewSet {
        private final WeakHashMap<View, ViewEntry> map = new WeakHashMap<>();
        ViewEntry[] entries = new ViewEntry[16];
        int size;

        void add(View view) {
            ViewEntry existing = map.get(view);
            if (existing != null && existing.index >= 0 && existing.index < size && entries[existing.index] == existing) {
                return;
            }
            if (size == entries.length) {
                entries = Arrays.copyOf(entries, size * 2);
            }
            ViewEntry entry = new ViewEntry(view, size);
            entries[size++] = entry;
            map.put(view, entry);
        }

        void remove(View view) {
            ViewEntry existing = map.remove(view);
            if (existing != null && existing.index >= 0 && existing.index < size && entries[existing.index] == existing) {
                removeAt(existing.index);
            }
        }

        void removeAt(int idx) {
            ViewEntry removed = entries[idx];
            View referent = removed.get();
            if (referent != null) map.remove(referent);
            removed.index = -1;
            final int last = --size;
            if (idx != last) {
                ViewEntry moved = entries[last];
                entries[idx] = moved;
                moved.index = idx;
            }
            entries[last] = null;
        }
    }

    /** Views at the top of the page whose background is drawn with the glow over it. */
    private static final WeakViewSet overlayViews = new WeakViewSet();
    /** Blurred images of the thumbnails in the cards, and the fades over them. */
    private static final Map<ImageView, ThumbnailBlurFade> thumbnailBlurs = new WeakHashMap<>();

    private static final PorterDuffXfermode SRC_ATOP = new PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP);
    private static final PorterDuffXfermode DST_IN = new PorterDuffXfermode(PorterDuff.Mode.DST_IN);

    /**
     * The blur behind the bar at the top of a page, shown once the page is scrolled. It blurs
     * the list, but not the glow behind it.
     */
    private static final int FROSTED_TOP_BAR_BACKDROP_ID = ResourceUtils.getIdentifier(ResourceType.ID, "frosted_top_bar_backdrop");
    private static final int TOOLBAR_ID = ResourceUtils.getIdentifier(ResourceType.ID, "toolbar");
    /** The app darkens the status bar with this view over everything. */
    private static final int STATUS_BAR_VIEW_ID = ResourceUtils.getIdentifier(ResourceType.ID, "global_status_bar_view");
    /** The new content indicators of the top bar, which have a ring of the page color. */
    private static final int NEW_CONTENT_COUNT_ID = ResourceUtils.getIdentifier(ResourceType.ID, "new_content_count");
    private static final int NEW_CONTENT_DOT_ID = ResourceUtils.getIdentifier(ResourceType.ID, "new_content_dot");
    /** The inline player of the feeds, which is drawn below the page. */
    private static final int INLINE_PLAYER_CONTAINER_ID = ResourceUtils.getIdentifier(ResourceType.ID, "inline_player_container");
    private static WeakReference<View> inlinePlayerContainerRef = new WeakReference<>(null);

    private static boolean hasId(View view, int id) {
        return id != 0 && view.getId() == id;
    }

    private static boolean isOverlay(View view) {
        return hasId(view, FROSTED_TOP_BAR_BACKDROP_ID);
    }

    private static boolean isIndicator(View view) {
        return hasId(view, NEW_CONTENT_COUNT_ID) || hasId(view, NEW_CONTENT_DOT_ID);
    }

    /** Toolbars filled with the page color and the glow. */
    private static final Map<View, Boolean> opaqueViews = new WeakHashMap<>();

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
                    if (Color.alpha(color.getColor()) == 255 && distance(color.getColor(), pageColor) <= PAGE_COLOR_DISTANCE) {
                        color.setAlpha(0);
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
    private static final WeakViewSet aroundViews = new WeakViewSet();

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
                aroundViews.add(statusBar);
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
                    aroundViews.add(view);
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
        for (View v = root; v != null; v = v.getParent() instanceof View parent ? parent : null) {
            rootPath.add(v);
        }
        View child = view;
        for (View v = view.getParent() instanceof View parent ? parent : null; v != null;
             child = v, v = v.getParent() instanceof View parent ? parent : null) {
            final int index = rootPath.indexOf(v);
            if (index > 0 && v instanceof ViewGroup group) {
                return group.indexOfChild(child) <= group.indexOfChild(rootPath.get(index - 1));
            }
        }
        return true;
    }

    /** Those the app gave a background again are drawn with the glow again. */
    private static void rewrapAroundViews(View root) {
        int pageColor = 0;
        boolean hasPageColor = false;
        for (int i = 0; i < aroundViews.size; ) {
            View view = aroundViews.entries[i].get();
            if (view == null) {
                aroundViews.removeAt(i);
                continue;
            }
            i++;
            if (view == root || isInside(view, root)) continue;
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
            if (!hasPageColor) {
                pageColor = ThemeUtils.getAppBackgroundColor();
                hasPageColor = true;
            }
            Drawable overlay = PageLight.overlayFor(view, background, pageColor, false);
            if (overlay != null) {
                if (isNotDrawnAfter(view, root)) setOutsidePage(overlay);
                view.setBackground(overlay);
            }
        }
    }

    /** The colors of the page shown last, which a new page starts with. */
    private static boolean hasSeedColors;
    private static int seedPrimary, seedAccent;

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
        return !navigatingAway && fragment != null && fragment == currentFragmentRef.get();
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
            if (view != null && view.isShown()) {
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
     * A tab of the navigation bar that is not a feed was selected, and its page is not given yet.
     * The page left stops glowing at once, as the 'You' tab shows a glow of its own.
     */
    private static volatile boolean navigatingAway;

    static {
        if (ENABLED) {
            NavigationBar.addOnNavigationButtonChangedListener(button -> Utils.runOnMainThread(() -> {
                final boolean away = button != NavigationBar.NavigationButton.HOME
                        && button != NavigationBar.NavigationButton.SUBSCRIPTIONS;
                if (away == navigatingAway) return;
                navigatingAway = away;
                for (PageLight light : lights.values()) {
                    light.onCurrentChanged();
                }
                invalidateToolbar();
            }));
        }
    }

    private static Page pageOf(@Nullable String browseId) {
        return switch (AmbientColorMath.classifyBrowseId(browseId)) {
            case AmbientColorMath.PAGE_FEED -> Page.FEED;
            case AmbientColorMath.PAGE_CHANNEL -> Page.CHANNEL;
            default -> Page.NONE;
        };
    }

    /**
     * The page of the last browse id, set at once, as the app reads its flags of the top bar
     * while it shows the page.
     */
    private static volatile Page shownPage = Page.NONE;

    /**
     * @return If the page shown glows. Other pages, such as the 'You' tab, keep the top bar of the theme.
     */
    public static boolean isShownPageLit() {
        return ENABLED && !navigatingAway && shownPage != Page.NONE;
    }

    /**
     * Injection point. Called with every browse page that is shown, including cached ones.
     */
    public static void setBrowsePage(NavigationBar.BrowsePage fragment, @Nullable String browseId) {
        if (!ENABLED) return;
        try {
            Page page = pageOf(browseId);
            shownPage = page;
            Utils.runOnMainThread(() -> {
                Object previous = currentFragmentRef.get();
                currentFragmentRef = new WeakReference<>(fragment);
                // The page left is given its browse id again before the new page, and stays dark.
                Page previousPage = previous == null ? null : fragmentPages.get(previous);
                final boolean handOver = previous != fragment && !navigatingAway && page != Page.NONE
                        && previousPage != null && previousPage != Page.NONE;
                if (previous != fragment) navigatingAway = false;
                fragmentPages.put(fragment, page);
                if (previous != fragment) {
                    handler.removeCallbacks(checkHandoverRunnable);
                    handoverFragmentRef = new WeakReference<>(handOver ? previous : null);
                    if (handOver) {
                        handoverEnd = SystemClock.uptimeMillis() + HANDOVER_MS;
                        handler.postDelayed(checkHandoverRunnable, HANDOVER_CHECK_MS);
                    }
                    // The page left stops glowing at once, or once it is no longer shown if the new
                    // page glows too, and does not show over the new one.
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
            Logger.printException(() -> "setBrowsePage failure", ex);
        }
    }

    /**
     * Injection point. Called when the search results are shown, which are not a browse page.
     */
    public static void clearBrowseId() {
        if (!ENABLED) return;
        shownPage = Page.NONE;
        Utils.runOnMainThread(() -> {
            currentFragmentRef = new WeakReference<>(null);
            handoverFragmentRef = new WeakReference<>(null);
            handler.removeCallbacks(checkHandoverRunnable);
            updateStatusBar(false);
            for (PageLight light : lights.values()) {
                light.onCurrentChanged();
            }
            invalidateToolbar();
            invalidateToolbarSoon();
        });
    }

    /**
     * Injection point. The view a browse fragment created.
     */
    public static void onBrowseViewCreated(NavigationBar.BrowsePage fragment, @Nullable View view) {
        if (!ENABLED || view == null) return;
        try {
            fragmentViews.put(fragment, new WeakReference<>(view));
            Utils.runOnMainThread(() -> apply(fragment));
        } catch (Exception ex) {
            Logger.printException(() -> "onBrowseViewCreated failure", ex);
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
                light = new PageLight(view);
                lights.put(view, light);
            }
            light.fragmentRef = new WeakReference<>(fragment);
            light.setPage(page);
        } catch (Exception ex) {
            Logger.printException(() -> "apply failure", ex);
        }
    }

    private static boolean isInsideLitPage(View view) {
        for (View parent = parentOf(view); parent != null; parent = parentOf(parent)) {
            PageLight light = lights.get(parent);
            if (light != null && light.isLit()) return true;
        }
        return false;
    }

    @Nullable
    private static View parentOf(View view) {
        return view.getParent() instanceof View parent ? parent : null;
    }

    /** The glow of the page in view, which the toolbar continues. */
    @Nullable
    private static PageLight shownLight() {
        PageLight handover = null;
        for (PageLight light : lights.values()) {
            View root = light.rootRef.get();
            if (root == null || !light.isLit() || !light.hasColors || !root.isShown()) continue;
            if (light.isCurrent()) return light;
            if (light.isHandingOver()) handover = light;
        }
        return handover;
    }

    private static void invalidateToolbar() {
        for (int i = 0; i < overlayViews.size; ) {
            View view = overlayViews.entries[i].get();
            if (view == null) {
                overlayViews.removeAt(i);
            } else {
                view.invalidate();
                i++;
            }
        }
        // These are not redrawn when the page is, and would keep an old or a fading glow.
        for (int i = 0; i < aroundViews.size; ) {
            View view = aroundViews.entries[i].get();
            if (view == null) {
                aroundViews.removeAt(i);
            } else {
                view.invalidate();
                i++;
            }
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

    private static final class LithoDrawableEntry extends WeakReference<Drawable> {
        int index;
        @Nullable
        WeakReference<Object> verifiedCallbackRef;
        @Nullable
        WeakReference<View> verifiedHostRef;
        @Nullable
        WeakReference<View> verifiedRootRef;

        LithoDrawableEntry(Drawable referent, int index) {
            super(referent);
            this.index = index;
        }

        void setVerified(@Nullable Drawable.Callback callback, View host, View root) {
            verifiedCallbackRef = callback == null ? null : new WeakReference<>(callback);
            verifiedHostRef = new WeakReference<>(host);
            verifiedRootRef = new WeakReference<>(root);
        }
    }

    private static final class WeakLithoTable {
        private final WeakHashMap<Drawable, LithoDrawableEntry> map = new WeakHashMap<>();
        LithoDrawableEntry[] entries = new LithoDrawableEntry[32];
        int size;

        boolean isEmpty() {
            return size == 0;
        }

        void put(Drawable drawable, @Nullable Drawable.Callback callback,
                 @Nullable View host, @Nullable View root) {
            LithoDrawableEntry existing = map.get(drawable);
            if (existing != null && existing.index >= 0 && existing.index < size && entries[existing.index] == existing) {
                if (host != null && root != null) existing.setVerified(callback, host, root);
                return;
            }
            if (size == entries.length) {
                entries = Arrays.copyOf(entries, size * 2);
            }
            LithoDrawableEntry entry = new LithoDrawableEntry(drawable, size);
            if (host != null && root != null) entry.setVerified(callback, host, root);
            entries[size++] = entry;
            map.put(drawable, entry);
        }

        void remove(Drawable drawable) {
            LithoDrawableEntry existing = map.remove(drawable);
            if (existing != null && existing.index >= 0 && existing.index < size && entries[existing.index] == existing) {
                removeAt(existing.index);
            }
        }

        void removeAt(int idx) {
            LithoDrawableEntry removed = entries[idx];
            Drawable referent = removed.get();
            if (referent != null) map.remove(referent);
            removed.index = -1;
            final int last = --size;
            if (idx != last) {
                LithoDrawableEntry moved = entries[last];
                entries[idx] = moved;
                moved.index = idx;
            }
            entries[last] = null;
        }

        List<Drawable> drainLive() {
            if (size == 0) return List.of();
            List<Drawable> live = new ArrayList<>(size);
            for (int i = 0; i < size; i++) {
                Drawable d = entries[i].get();
                if (d != null) live.add(d);
                entries[i].index = -1;
                entries[i] = null;
            }
            size = 0;
            map.clear();
            return live;
        }
    }

    /** Litho backgrounds of the page color that wait to be mounted in the page. Main thread. */
    private static final WeakLithoTable lithoPending = new WeakLithoTable();
    /** Litho backgrounds of the page color the glow shows through. Main thread. */
    private static final WeakLithoTable lithoSeeThrough = new WeakLithoTable();
    private static final Rect chooseColorBoundsScratch = new Rect();

    /**
     * Injection point, from the Litho color hook of the Ambient mode patch.
     * <p>
     * Litho draws backgrounds such as those of the Shorts shelf, the bar of the channels of the
     * subscriptions feed and the cards of the feed card layout itself, and not as the
     * background of a view. Those of the page color are transparent in a glowing page.
     *
     * @return The color to draw the drawable with.
     */
    public static int getLithoColor(Drawable drawable, int color) {
        if (!ENABLED) return color;
        try {
            final int pageColor = ThemeUtils.getAppBackgroundColor();
            // The page color, a darker one, and a slightly raised one, which is drawn as a
            // translucent fill, as the Enhanced ambient mode does on the watch page.
            final int replacement = AmbientLightMath.seeThroughColor(color, pageColor, pageColor);
            if (Looper.myLooper() != Looper.getMainLooper()) {
                if (replacement != color) {
                    final Drawable pending = drawable;
                    handler.post(() -> lithoPending.put(pending, null, null, null));
                }
                return color;
            }
            if (replacement == color) {
                lithoSeeThrough.remove(drawable);
                lithoPending.remove(drawable);
                return color;
            }
            View host = hostOf(drawable);
            PageLight light = shownLight();
            View root = light == null ? null : light.rootRef.get();
            if (host == null || !host.isAttachedToWindow() || root == null) {
                // The color is often chosen before the drawable is mounted.
                lithoSeeThrough.remove(drawable);
                lithoPending.put(drawable, null, null, null);
                return color;
            }
            lithoPending.remove(drawable);
            // Not the small backgrounds of buttons.
            final int width = drawable.getBounds().width();
            final boolean insideRoot = isInside(host, root);
            // A fill of another lit page that is still shown, as the Subscriptions feed while a
            // channel opens over it, also stays see-through.
            final boolean inPage = insideRoot
                    || (width >= root.getWidth() / 2 && host.isShown() && isInsideOtherPage(host, root));
            if (!inPage || width < root.getWidth() / 2) {
                lithoSeeThrough.remove(drawable);
                // A fill of a page that is not shown, such as the channel bar of the Subscriptions
                // feed under an opened channel, is chosen again when its page is shown again.
                if (!inPage && width >= root.getWidth() / 2) lithoPending.put(drawable, null, null, null);
                return color;
            }
            lithoSeeThrough.put(drawable, drawable.getCallback(), host, insideRoot ? root : null);
            // A drawable keeps the color it has when it is given the color 0; preserve 1 LSB on black themes.
            return AmbientColorMath.transparentizePageLithoColor(color, replacement);
        } catch (Exception ex) {
            Logger.printException(() -> "getLithoColor failure", ex);
            return color;
        }
    }

    @Nullable
    private static View hostOf(Drawable drawable) {
        Drawable.Callback callback = drawable.getCallback();
        while (callback instanceof Drawable parent) {
            callback = parent.getCallback();
        }
        return callback instanceof View view ? view : null;
    }

    /**
     * Litho mounts a drawable again elsewhere and keeps its color while its bounds stay the same.
     * The drawables that left the page get their color back, and those mounted in it lose it.
     */
    private static void updateLithoDrawables(View root) {
        if (lithoPending.isEmpty() && lithoSeeThrough.isEmpty()) return;
        List<Drawable> changed = null;
        for (int i = 0; i < lithoSeeThrough.size; ) {
            LithoDrawableEntry entry = lithoSeeThrough.entries[i];
            Drawable drawable = entry.get();
            if (drawable == null) {
                lithoSeeThrough.removeAt(i);
                continue;
            }
            View cachedHost = entry.verifiedHostRef == null ? null : entry.verifiedHostRef.get();
            View cachedRoot = entry.verifiedRootRef == null ? null : entry.verifiedRootRef.get();
            Object cachedCallback = entry.verifiedCallbackRef == null ? null : entry.verifiedCallbackRef.get();
            if (cachedHost != null && cachedRoot == root
                    && drawable.getCallback() == cachedCallback && cachedHost.isAttachedToWindow()) {
                i++;
                continue;
            }
            View host = hostOf(drawable);
            if (host != null && host.isAttachedToWindow() && isInside(host, root)) {
                entry.setVerified(drawable.getCallback(), host, root);
                i++;
                continue;
            }
            // A fill of another page, as the Subscriptions feed while a channel opens over it,
            // keeps its color while that page is still shown, and is chosen again with it.
            if (host != null && host.isShown() && isInsideOtherPage(host, root)) {
                i++;
                continue;
            }
            lithoSeeThrough.removeAt(i);
            if (changed == null) changed = new ArrayList<>(4);
            changed.add(drawable);
        }
        for (int i = 0; i < lithoPending.size; ) {
            LithoDrawableEntry entry = lithoPending.entries[i];
            Drawable drawable = entry.get();
            if (drawable == null) {
                lithoPending.removeAt(i);
                continue;
            }
            View host = hostOf(drawable);
            if (host == null || !host.isAttachedToWindow() || !isInside(host, root)) {
                i++;
                continue;
            }
            lithoPending.removeAt(i);
            if (changed == null) changed = new ArrayList<>(4);
            changed.add(drawable);
        }
        if (changed == null) return;
        // This calls getLithoColor, which adds the drawables to the tables again.
        for (int i = 0, n = changed.size(); i < n; i++) {
            chooseColorAgain(changed.get(i));
        }
    }

    private static boolean isInsideOtherPage(View view, View root) {
        for (PageLight light : lights.values()) {
            View other = light.rootRef.get();
            if (other != null && other != root && isInside(view, other)) return true;
        }
        return false;
    }

    private static void restoreLithoDrawables() {
        List<Drawable> drawables = lithoSeeThrough.drainLive();
        for (int i = 0, n = drawables.size(); i < n; i++) {
            chooseColorAgain(drawables.get(i));
        }
    }

    /**
     * The color of a drawable is chosen when its bounds change.
     */
    private static void chooseColorAgain(Drawable drawable) {
        chooseColorBoundsScratch.set(drawable.getBounds());
        drawable.setBounds(0, 0, 0, 0);
        drawable.setBounds(chooseColorBoundsScratch);
        drawable.invalidateSelf();
    }

    private static boolean isInside(View view, View ancestor) {
        for (View parent = view; parent != null; parent = parentOf(parent)) {
            if (parent == ancestor) return true;
        }
        return false;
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
     * @return The banner of a channel: the largest image as wide as the page near its top.
     */
    @Nullable
    private static View findBanner(View view, int pageWidth) {
        if (view.getVisibility() != View.VISIBLE) return null;
        if (view instanceof ImageView && view.getWidth() >= pageWidth * 0.9f
                && view.getHeight() >= view.getWidth() * 0.12f && view.getHeight() <= view.getWidth() * 0.8f) {
            return view;
        }
        if (view instanceof ViewGroup group) {
            View best = null;
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                View banner = findBanner(group.getChildAt(i), pageWidth);
                if (banner != null && (best == null
                        || (long) banner.getWidth() * banner.getHeight() > (long) best.getWidth() * best.getHeight())) {
                    best = banner;
                }
            }
            return best;
        }
        return null;
    }

    /**
     * The glow color of an image color: deep and rich on a dark page, pale on a light one.
     */
    private static int glowColor(int color, boolean dark) {
        return AmbientColorMath.pageGlowColor(color, dark);
    }

    private static int mix(int from, int to, float fraction) {
        return AmbientColorMath.mixArgb(from, to, fraction);
    }

    private static int distance(int first, int second) {
        return AmbientColorMath.rgbDistance(first, second);
    }

    /** The color with its alpha scaled by the alpha given. */
    private static int withAlpha(int color, int alpha) {
        return AmbientColorMath.withScaledAlpha(color, alpha);
    }

    /**
     * The glow of one page. It is the background of the view of the page, and draws the
     * background the view had under it.
     */
    private static final class PageLight extends Drawable implements Drawable.Callback {
        final WeakReference<View> rootRef;
        WeakReference<Object> fragmentRef = new WeakReference<>(null);
        @Nullable
        private final Drawable original;
        private Page page = Page.NONE;
        private boolean scrollSamplePending;
        /** The window position of the banner of a channel when it was first found, or else -1. */
        private int bannerTop = -1;

        /** Colors as shown, faded from {@code from} to {@code to}. */
        private int fromPrimary, fromAccent, toPrimary, toAccent;
        private long fadeStart;
        boolean hasColors;
        /** When the page was last set, for the first samples of a channel. */
        private long pageSetTime;
        private boolean sampledColors;

        private static final float[] VERTICAL_STOPS = {0f, 0.12f, 0.27f, 0.43f, 0.59f, 0.74f, 0.88f, 1f};
        private static final float[] CORNER_STOPS = {0f, 0.5f, 1f};
        private static final float[] ACCENT_STOPS = {0f, 0.55f, 1f};

        private final Paint verticalPaint = new Paint(Paint.DITHER_FLAG);
        private final Paint cornerPaint = new Paint(Paint.DITHER_FLAG);
        private final Paint accentPaint = new Paint(Paint.DITHER_FLAG);
        private final int[] verticalColors = new int[VERTICAL_STOPS.length];
        private final int[] radialColors = new int[3];
        private final Matrix shaderMatrix = new Matrix();
        private int shaderPrimary, shaderAccent, shaderWidth, shaderHeight;
        private boolean shaderDark;

        private boolean sampleInFlight;
        @Nullable
        private Bitmap sampleBitmap;
        @Nullable
        private Bitmap expectedBitmap;
        @Nullable
        private Canvas expectedCanvas;
        private final Rect sampleRect = new Rect();
        private final Rect listSearchRect = new Rect();
        private final Rect drawGlowRect = new Rect();
        private int[] samplePixels = new int[0];
        private int[] glowPixels = new int[0];
        private final float[] analyzeScratch = new float[AmbientColorMath.SCRATCH_FLOATS];
        private final int[] analyzeOutColors = new int[2];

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

        PageLight(View root) {
            rootRef = new WeakReference<>(root);
            original = root.getBackground();
            if (original != null) {
                original.setCallback(this);
            }
            root.setBackground(this);
            // A new page, as the home page that is made again when its tab is selected, starts
            // with the colors of the page shown last, and does not fade in from nothing.
            if (hasSeedColors) {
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
                }
            });
        }

        boolean isLit() {
            return page != Page.NONE;
        }

        boolean isCurrent() {
            return PageAmbientColors.isCurrent(fragmentRef.get());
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
            }
            invalidateSelf();
            root.invalidate();
        }

        void setPage(Page page) {
            this.page = page;
            pageSetTime = SystemClock.uptimeMillis();
            sampledColors = false;
            bannerTop = -1;
            View root = rootRef.get();
            if (root == null) return;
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
                final long now = SystemClock.uptimeMillis();
                for (long delay : page == Page.CHANNEL ? CHANNEL_SAMPLES_MS : FIRST_SAMPLES_MS) {
                    handler.postAtTime(this::sample, firstSamplesToken, now + delay);
                }
                if (page == Page.CHANNEL) {
                    handler.postAtTime(() -> {
                        if (!sampledColors && isCurrent()) fadeOut();
                    }, firstSamplesToken, now + CHANNEL_NO_COLORS_MS);
                }
            } else {
                listen(false);
                releaseSampleBuffers();
                restoreBackgrounds();
            }
            invalidateSelf();
        }

        private void releaseSampleBuffers() {
            if (!sampleInFlight) {
                if (sampleBitmap != null) {
                    sampleBitmap.recycle();
                    sampleBitmap = null;
                }
                if (expectedBitmap != null) {
                    expectedBitmap.recycle();
                    expectedBitmap = null;
                }
                expectedCanvas = null;
            }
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
        }

        /**
         * The app sets some backgrounds again without a layout, as the blur behind the top bar
         * when the page starts to scroll. They are drawn with the glow over them again before
         * the frame is drawn.
         */
        private void onPreDraw() {
            try {
                View root = rootRef.get();
                if (root == null || !isLit() || !isCurrent() || !root.isShown()) return;
                updateStatusBar(true);
                rewrapAroundViews(root);
                // When the app starts, the toolbar can be made after the page.
                View toolbar = NavigationBar.getToolbarLayout();
                if (toolbar != null && !(toolbar.getBackground() instanceof Overlay)) invalidateToolbar();
                if (hasColors) {
                    redrawUnlit(toolbar);
                    for (int i = 0; i < aroundViews.size; i++) redrawUnlit(aroundViews.entries[i].get());
                    for (int i = 0; i < overlayViews.size; i++) redrawUnlit(overlayViews.entries[i].get());
                    View decor = root.getRootView();
                    redrawUnlit(decor);
                }
                int pageColor = 0;
                boolean hasPageColor = false;
                for (int i = 0; i < overlayViews.size; ) {
                    View view = overlayViews.entries[i].get();
                    if (view == null) {
                        overlayViews.removeAt(i);
                        continue;
                    }
                    i++;
                    Drawable background = view.getBackground();
                    if (background instanceof Overlay || !isInside(view, root)) continue;
                    if (opaqueViews.containsKey(view)) {
                        makeOpaqueToolbar(view);
                        continue;
                    }
                    if (background == null) continue;
                    if (!hasPageColor) {
                        pageColor = ThemeUtils.getAppBackgroundColor();
                        hasPageColor = true;
                    }
                    Drawable overlay = overlayFor(view, background, pageColor, isOverlay(view));
                    if (overlay != null) view.setBackground(overlay);
                }
                updateLithoDrawables(root);
                redrawMoved(root);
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
            View root = rootRef.get();
            if (page != Page.FEED || root == null || !root.isShown() || !isCurrent()) return;
            if (!scrollSamplePending) {
                scrollSamplePending = true;
                handler.postDelayed(scrollSampleRunnable, SCROLL_SAMPLE_INTERVAL_MS);
            }
            handler.removeCallbacks(sampleRunnable);
            handler.postDelayed(sampleRunnable, SCROLL_SAMPLE_INTERVAL_MS + SCROLL_SAMPLE_DELAY_MS);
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
                if (isCurrent()) glowAroundPage(root);
            } catch (Exception ex) {
                Logger.printException(() -> "clearPageBackgrounds failure", ex);
            }
        }

        private void clearPageBackgrounds(View view, View root, int minWidth, int pageColor, int depth) {
            if (depth > MAX_PAGE_DEPTH) return;
            final boolean overlay = isOverlay(view);
            if (view != root && overlay) {
                // Also while hidden, as it is shown when the page starts to scroll.
                wrapBackground(view, pageColor, minWidth);
            }
            if (view.getVisibility() != View.VISIBLE) return;
            if (view instanceof ViewGroup && depth <= MAX_SCRIM_DEPTH) hideStatusBarScrims(view);
            if (view != root && page == Page.CHANNEL && isTopToolbar(view, root, minWidth)) {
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

        private static final int[] toolbarCheckLocation = new int[2];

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
            view.getLocationInWindow(toolbarCheckLocation);
            return toolbarCheckLocation[1] < root.getRootView().getHeight() / 4;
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
            overlayViews.add(view);
            opaqueViews.put(view, Boolean.TRUE);
        }

        private void wrapBackground(View view, int pageColor, int minWidth) {
            Drawable background = view.getBackground();
            if (background == null || background instanceof Overlay || background instanceof PageLight) return;
            final boolean overlayId = isOverlay(view);
            if (!overlayId && view.getWidth() < minWidth) return;
            Drawable overlay = overlayFor(view, background, pageColor, overlayId);
            if (overlay != null) {
                view.setBackground(overlay);
                overlayViews.add(view);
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
                return null;
            }
            if (always) return new ToolbarLight(view, background);
            // The app bar of a feed can be filled with the page color, as a shape drawable that
            // is not a plain color. The glow is drawn only where it is filled.
            if (isAppBar(view)) {
                return new ToolbarLight(view, background);
            }
            if (background instanceof GradientDrawable) {
                Integer color = solidColor(background);
                if (color != null && Color.alpha(color) > 0 && distance(color, pageColor) <= PAGE_COLOR_DISTANCE) {
                    return new ToolbarLight(view, background);
                }
            }
            return null;
        }

        private void restoreBackgrounds() {
            View root = rootRef.get();
            if (root == null) return;
            for (int i = overlayViews.size - 1; i >= 0; i--) {
                View view = overlayViews.entries[i].get();
                if (view == null) {
                    overlayViews.removeAt(i);
                } else if (isInside(view, root) && view.getBackground() instanceof Overlay overlay) {
                    view.setBackground(overlay.original());
                    overlayViews.removeAt(i);
                }
            }
            restoreLithoDrawables();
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

            float fraction = Math.min(1f, (SystemClock.uptimeMillis() - fadeStart) / (float) FADE_MS);
            int primary = mix(fromPrimary, toPrimary, fraction);
            int accent = mix(fromAccent, toAccent, fraction);

            root.getLocationInWindow(location);
            int rootX = location[0];
            int width = root.getWidth();
            int height = root.getRootView().getHeight();
            boolean dark = Utils.isDarkModeEnabled();
            final float reach = height * REACH;
            if (primary != shaderPrimary || accent != shaderAccent || width != shaderWidth
                    || height != shaderHeight || dark != shaderDark) {
                shaderPrimary = primary;
                shaderAccent = accent;
                shaderWidth = width;
                shaderHeight = height;
                shaderDark = dark;
                // With the light of the corner, about 85% at the top.
                final int strength = dark ? 0xB8 : 0xA8;
                // An eased fall off, so that the glow has no visible end.
                // A long and soft fall off over most of the screen, with the same strength at the top.
                verticalColors[0] = withAlpha(primary, strength);
                verticalColors[1] = withAlpha(primary, strength * 88 / 100);
                verticalColors[2] = withAlpha(primary, strength * 68 / 100);
                verticalColors[3] = withAlpha(primary, strength * 46 / 100);
                verticalColors[4] = withAlpha(primary, strength * 27 / 100);
                verticalColors[5] = withAlpha(primary, strength * 13 / 100);
                verticalColors[6] = withAlpha(primary, strength * 4 / 100);
                verticalColors[7] = withAlpha(primary, 0);
                verticalPaint.setShader(new LinearGradient(0, 0, 0, reach,
                        verticalColors, VERTICAL_STOPS, Shader.TileMode.CLAMP));
                // Brighter in the top left corner, as light falling in.
                int bright = AmbientColorMath.pageBrighter(primary, dark);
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
                    shaderMatrix.setScale(1f, Math.min(1f, (reach * 0.8f - accentY) / accentRadius), accentX, accentY);
                    accentLight.setLocalMatrix(shaderMatrix);
                    accentPaint.setShader(accentLight);
                }
            }

            float dx = rootX - viewWindowX;
            float dy = -viewWindowY;
            if (dy + reach <= bounds.top || dy >= bounds.bottom) return;

            PorterDuffXfermode mode = atop ? SRC_ATOP : null;
            verticalPaint.setXfermode(mode);
            cornerPaint.setXfermode(mode);
            accentPaint.setXfermode(mode);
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

            if (animate && fraction < 1f && (fromPrimary != toPrimary || fromAccent != toAccent)) {
                invalidateSelf();
                invalidateToolbar();
            }
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            keepCallback(original, this);
            View root = rootRef.get();
            // A page in a lit page shows the glow of that page.
            final boolean lit = root != null && isLit() && !isInsideLitPage(root);
            final boolean current = lit && isCurrent();
            final boolean drawn = current || (lit && isHandingOver());
            // While one lit page slides over the other, each is drawn with the page color below its
            // glow, so that the glow of the page below does not show through the one above.
            final boolean handingOver = drawn && handoverFragmentRef.get() != null;
            final int saveCount = canvas.save();
            if (drawn) clipOutInlinePlayer(canvas, root);
            if (handingOver) {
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
            View container = inlinePlayerContainerRef.get();
            if (container == null || !container.isAttachedToWindow()) {
                container = INLINE_PLAYER_CONTAINER_ID == 0
                        ? null
                        : root.getRootView().findViewById(INLINE_PLAYER_CONTAINER_ID);
                if (container == null) return;
                inlinePlayerContainerRef = new WeakReference<>(container);
            }
            if (!(container instanceof ViewGroup group) || !container.isShown()) return;
            root.getLocationInWindow(location);
            final int rootX = location[0];
            final int rootY = location[1];
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                View player = group.getChildAt(i);
                if (player.getVisibility() != View.VISIBLE || player.getWidth() == 0) continue;
                player.getLocationInWindow(location);
                final int left = location[0] - rootX;
                final int top = location[1] - rootY;
                canvas.clipOutRect(left, top, left + player.getWidth(), top + player.getHeight());
            }
        }

        private final Paint fillPaint = new Paint();

        /**
         * Reads back the page as it is on screen, and takes the main color of its images.
         */
        private void sample() {
            try {
                if (sampleInFlight) return;
                View root = rootRef.get();
                if (root == null || !isLit() || !isCurrent() || !root.isShown()) return;
                if (PlayerType.getCurrent().isMaximizedOrFullscreen()) return;
                Activity activity = Utils.getActivity();
                if (activity == null) return;
                Window window = activity.getWindow();
                final int windowHeight = root.getRootView().getHeight();

                Rect rect = sampleRect;
                if (!root.getGlobalVisibleRect(rect)) return;
                // Below the toolbar.
                View toolbar = NavigationBar.getToolbarLayout();
                if (toolbar != null && toolbar.isShown()) {
                    toolbar.getLocationInWindow(location);
                    int toolbarBottom = location[1] + toolbar.getHeight();
                    if (toolbarBottom < rect.top + windowHeight / 3) {
                        rect.top = Math.max(rect.top, toolbarBottom);
                    }
                }

                final Page sampledPage = page;
                if (sampledPage == Page.CHANNEL) {
                    // The banner and the avatar, which are at the top while the page is new.
                    // Banners load slowly, and a page without colors yet is sampled for longer.
                    if (SystemClock.uptimeMillis() - pageSetTime > CHANNEL_SAMPLES_MS[CHANNEL_SAMPLES_MS.length - 1] + 500) {
                        return;
                    }
                    // The header scrolls with the page, and what is at the top then are videos.
                    View banner = findBanner(root, rect.width());
                    if (banner != null) {
                        banner.getLocationInWindow(location);
                        if (bannerTop < 0) bannerTop = location[1];
                        if (location[1] < bannerTop - windowHeight / 50) return;
                    } else if (bannerTop >= 0) {
                        // Scrolled out of the list.
                        return;
                    }
                    RecyclerView list = findList(root, listSearchRect, rect.width() / 2, windowHeight / 4);
                    if (list != null && list.computeVerticalScrollOffset() > 0) return;
                    rect.bottom = Math.min(rect.bottom, rect.top + Math.round(rect.width() * 0.5f));
                } else {
                    // The images near the top, where the glow is.
                    rect.bottom = Math.min(rect.bottom, Math.round(windowHeight * 0.6f));
                }
                if (rect.width() <= 0 || rect.height() <= 0) return;

                final int sampleWidth = SAMPLE_WIDTH;
                final int sampleHeight = Math.max(8, Math.min(160,
                        Math.round(SAMPLE_WIDTH * rect.height() / (float) rect.width())));
                if (sampleBitmap == null || sampleBitmap.isRecycled()
                        || sampleBitmap.getWidth() != sampleWidth || sampleBitmap.getHeight() != sampleHeight) {
                    if (sampleBitmap != null && !sampleBitmap.isRecycled()) sampleBitmap.recycle();
                    if (expectedBitmap != null && !expectedBitmap.isRecycled()) expectedBitmap.recycle();
                    sampleBitmap = Bitmap.createBitmap(sampleWidth, sampleHeight, Bitmap.Config.ARGB_8888);
                    expectedBitmap = Bitmap.createBitmap(sampleWidth, sampleHeight, Bitmap.Config.ARGB_8888);
                    expectedCanvas = new Canvas(expectedBitmap);
                }
                final Bitmap bitmap = sampleBitmap;
                final Bitmap expected = expectedBitmap;
                final Canvas canvas = expectedCanvas;
                // What the glow looks like there now, so that it is not taken for an image.
                final int saveCount = canvas.save();
                canvas.drawColor(ThemeUtils.getAppBackgroundColor(), PorterDuff.Mode.SRC);
                canvas.scale(sampleWidth / (float) rect.width(), sampleHeight / (float) rect.height());
                drawGlowRect.set(0, 0, rect.width(), rect.height());
                drawGlow(canvas, drawGlowRect, rect.left, rect.top, false);
                canvas.restoreToCount(saveCount);

                sampleInFlight = true;
                PixelCopy.request(window, rect, bitmap, result -> {
                    sampleInFlight = false;
                    try {
                        if (!isLit()) {
                            releaseSampleBuffers();
                            return;
                        }
                        if (result != PixelCopy.SUCCESS || page != sampledPage || !isCurrent()) return;
                        analyze(bitmap, expected);
                    } catch (Exception ex) {
                        Logger.printException(() -> "analyze failure", ex);
                    }
                }, handler);
            } catch (Exception ex) {
                sampleInFlight = false;
                Logger.printException(() -> "sample failure", ex);
            }
        }

        private void analyze(Bitmap bitmap, Bitmap expected) {
            final int width = bitmap.getWidth();
            final int height = bitmap.getHeight();
            final int pixelCount = width * height;
            if (samplePixels.length < pixelCount) {
                samplePixels = new int[pixelCount];
                glowPixels = new int[pixelCount];
            }
            bitmap.getPixels(samplePixels, 0, width, 0, 0, width, height);
            expected.getPixels(glowPixels, 0, width, 0, 0, width, height);

            final boolean dark = Utils.isDarkModeEnabled();
            if (!AmbientColorMath.analyzePageColors(samplePixels, glowPixels, width, height,
                    page == Page.CHANNEL, dark, analyzeScratch, analyzeOutColors)) {
                return;
            }
            sampledColors = true;
            setColors(analyzeOutColors[0], analyzeOutColors[1]);
        }

        /** The page had no colors of its own, and does not keep those of the page before. */
        private void fadeOut() {
            if (!hasColors || Color.alpha(toPrimary) == 0) return;
            float fraction = Math.min(1f, (SystemClock.uptimeMillis() - fadeStart) / (float) FADE_MS);
            fromPrimary = mix(fromPrimary, toPrimary, fraction);
            fromAccent = mix(fromAccent, toAccent, fraction);
            toPrimary &= 0x00FFFFFF;
            toAccent &= 0x00FFFFFF;
            fadeStart = SystemClock.uptimeMillis();
            invalidateSelf();
            invalidateToolbar();
        }

        private void setColors(int primary, int accent) {
            if (hasColors && Color.alpha(toPrimary) != 0 && distance(primary, toPrimary) < MIN_COLOR_CHANGE
                    && distance(accent, toAccent) < MIN_COLOR_CHANGE) {
                return;
            }
            float fraction = Math.min(1f, (SystemClock.uptimeMillis() - fadeStart) / (float) FADE_MS);
            if (hasColors) {
                fromPrimary = mix(fromPrimary, toPrimary, fraction);
                fromAccent = mix(fromAccent, toAccent, fraction);
            } else {
                // Fade in from nothing.
                fromPrimary = primary & 0x00FFFFFF;
                fromAccent = accent & 0x00FFFFFF;
            }
            toPrimary = primary;
            toAccent = accent;
            hasColors = true;
            fadeStart = SystemClock.uptimeMillis();
            if (isCurrent()) {
                hasSeedColors = true;
                seedPrimary = primary;
                seedAccent = accent;
                View root = rootRef.get();
                if (root != null) updateLithoDrawables(root);
            }
            invalidateSelf();
            invalidateToolbar();
        }

        @Override
        protected void onBoundsChange(@NonNull Rect bounds) {
            if (original != null) original.setBounds(bounds);
        }

        @Override
        public void setAlpha(int alpha) {
            if (original != null) original.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
            if (original != null) original.setColorFilter(colorFilter);
        }

        @Deprecated
        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }

        @Override
        public boolean getPadding(@NonNull Rect padding) {
            return original != null && original.getPadding(padding);
        }

        @Override
        public void invalidateDrawable(@NonNull Drawable who) {
            invalidateSelf();
        }

        @Override
        public void scheduleDrawable(@NonNull Drawable who, @NonNull Runnable what, long when) {
            scheduleSelf(what, when);
        }

        @Override
        public void unscheduleDrawable(@NonNull Drawable who, @NonNull Runnable what) {
            unscheduleSelf(what);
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
        if (kind == BLUR_NONE) return;
        ThumbnailBlurFade fade = new ThumbnailBlurFade(view, kind);
        thumbnailBlurs.put(view, fade);
        view.setForeground(fade);
        // The fade takes away from what the view draws, and not from the page under it.
        view.setLayerType(View.LAYER_TYPE_HARDWARE, null);
    }

    /** Litho uses its image views again for other images. */
    private static void checkThumbnailBlurs(View root) {
        for (ImageView view : new ArrayList<>(thumbnailBlurs.keySet())) {
            if (view == null || !isInside(view, root)) continue;
            ThumbnailBlurFade fade = thumbnailBlurs.get(view);
            final int kind = thumbnailBlurKind(view, root);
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

    private static void invalidateThumbnailBlurs() {
        for (ImageView view : thumbnailBlurs.keySet()) {
            if (view != null) view.invalidate();
        }
    }

    private static final int[] blurCheckLocation = new int[2];
    private static final int[] thumbCheckLocation = new int[2];

    /**
     * An image as wide as the page and much less high, below a thumbnail of the same row.
     */
    private static int thumbnailBlurKind(ImageView view, View root) {
        final int width = view.getWidth();
        final int height = view.getHeight();
        final int pageWidth = root.getWidth();
        // Also before its image is loaded, which does not lay out the page again.
        if (width < pageWidth * THUMBNAIL_WIDTH_FRACTION
                || height <= 0 || height > width * MAX_BLUR_HEIGHT_FRACTION) {
            return BLUR_NONE;
        }
        View row = view;
        boolean insideListRow = false;
        while (true) {
            View parent = parentOf(row);
            if (parent == null || parent == root) break;
            if (parent instanceof RecyclerView) {
                insideListRow = true;
                break;
            }
            row = parent;
        }
        if (!insideListRow) return BLUR_NONE;
        view.getLocationInWindow(blurCheckLocation);
        final int top = blurCheckLocation[1];
        View thumbnail = findThumbnailAbove(row, view, top, width);
        if (thumbnail == null) return BLUR_NONE;
        thumbnail.getLocationInWindow(blurCheckLocation);
        return AmbientColorMath.classifyThumbnailBlurKind(
                width, height, pageWidth, true, true, top, blurCheckLocation[1] + thumbnail.getHeight());
    }

    @Nullable
    private static View findThumbnailAbove(View view, ImageView blur, int top, int width) {
        if (view.getVisibility() != View.VISIBLE) return null;
        if (view instanceof ImageView && view != blur && view.getWidth() >= width * THUMBNAIL_WIDTH_FRACTION
                && view.getHeight() >= view.getWidth() * MIN_THUMBNAIL_HEIGHT_FRACTION) {
            view.getLocationInWindow(thumbCheckLocation);
            return thumbCheckLocation[1] + view.getHeight() <= top + THUMBNAIL_BLUR_GAP ? view : null;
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
    private static final class ThumbnailBlurFade extends Drawable {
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
            // Until the view is checked again, after Litho used it for another image.
            if (view.getHeight() > view.getWidth() * MAX_BLUR_HEIGHT_FRACTION) return;
            PageLight light = shownLight();
            View root = light == null ? null : light.rootRef.get();
            if (root == null || !isInside(view, root)) return;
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

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
        }

        @Deprecated
        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    private interface Overlay {
        @Nullable
        Drawable original();

        boolean isOpaque();

        /** If it was last drawn while no page glowed, and is drawn again once one does. */
        boolean drewUnlit();

        void recordDrawnLocation(int x, int y);

        boolean hasMovedFromDrawn(int x, int y);
    }

    /** Views drawn before the page had its glow, as when the app starts, are drawn again. */
    private static void redrawUnlit(@Nullable View view) {
        if (view != null && view.getBackground() instanceof Overlay overlay && overlay.drewUnlit()) {
            view.invalidate();
        }
    }

    private static final int[] overlayLocation = new int[2];
    private static final int[] pageLocation = new int[2];
    private static final int[] movedCheckLocation = new int[2];

    /**
     * The glow of a view depends on where it is in the window, but a view that is moved without
     * a layout, as the tabs of a channel while its header collapses, is not drawn again.
     */
    private static void redrawMoved(View root) {
        for (int i = 0; i < overlayViews.size; ) {
            View view = overlayViews.entries[i].get();
            if (view == null) {
                overlayViews.removeAt(i);
                continue;
            }
            i++;
            if (!view.isShown() || !(view.getBackground() instanceof Overlay overlay) || !isInside(view, root)) {
                continue;
            }
            view.getLocationInWindow(movedCheckLocation);
            if (overlay.hasMovedFromDrawn(movedCheckLocation[0], movedCheckLocation[1])) {
                view.invalidate();
            }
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
                                    boolean opaque, boolean outsidePage, Overlay wrapper) {
        if (original != null) {
            original.setBounds(bounds);
        }
        PageLight light = shownLight();
        if (view == null || light == null) {
            if (original != null) original.draw(canvas);
            return;
        }
        view.getLocationInWindow(overlayLocation);
        wrapper.recordDrawnLocation(overlayLocation[0], overlayLocation[1]);
        if (outsidePage) {
            View root = light.rootRef.get();
            if (root == null) return;
            root.getLocationInWindow(pageLocation);
            final int left = pageLocation[0] - overlayLocation[0];
            final int top = pageLocation[1] - overlayLocation[1];
            if (opaque) {
                canvas.save();
                canvas.clipOutRect(left, top, left + root.getWidth(), top + root.getHeight());
                drawOverlay(canvas, view, original, bounds, true, false, wrapper);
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
            canvas.clipOutRect(left, top, left + root.getWidth(), top + root.getHeight());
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
     * A color background with the glow over it. It is still a ColorDrawable, and its color and
     * alpha are those of the background it draws.
     */
    private static final class ColorLight extends ColorDrawable implements Overlay, Drawable.Callback {
        private final WeakReference<View> viewRef;
        @Nullable
        private final ColorDrawable original;
        final boolean opaque;
        boolean outsidePage;
        /** Draws nothing while a page glows. */
        boolean hiddenWhenLit;

        ColorLight(View view, ColorDrawable background, boolean opaque) {
            super(background.getColor());
            viewRef = new WeakReference<>(view);
            original = background;
            this.opaque = opaque;
            background.setCallback(this);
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
        private boolean hasDrawnLocation;
        private int drawnX;
        private int drawnY;

        @Override
        public boolean drewUnlit() {
            return drewUnlit;
        }

        @Override
        public void recordDrawnLocation(int x, int y) {
            hasDrawnLocation = true;
            drawnX = x;
            drawnY = y;
        }

        @Override
        public boolean hasMovedFromDrawn(int x, int y) {
            return hasDrawnLocation && (drawnX != x || drawnY != y);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            keepCallback(original, this);
            drewUnlit = shownLight() == null;
            if (hiddenWhenLit) {
                if (shownLight() == null && original != null) {
                    original.setBounds(getBounds());
                    original.draw(canvas);
                }
                return;
            }
            drawOverlay(canvas, viewRef.get(), original, getBounds(), opaque, outsidePage, this);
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
            return this;
        }

        @Override
        protected void onBoundsChange(@NonNull Rect bounds) {
            if (original != null) original.setBounds(bounds);
        }

        @Override
        public void invalidateDrawable(@NonNull Drawable who) {
            invalidateSelf();
        }

        @Override
        public void scheduleDrawable(@NonNull Drawable who, @NonNull Runnable what, long when) {
            scheduleSelf(what, when);
        }

        @Override
        public void unscheduleDrawable(@NonNull Drawable who, @NonNull Runnable what) {
            unscheduleSelf(what);
        }
    }

    private static final class ToolbarLight extends Drawable implements Overlay, Drawable.Callback {
        private final WeakReference<View> viewRef;
        @Nullable
        final Drawable original;
        final boolean opaque;
        boolean outsidePage;

        ToolbarLight(View view, @Nullable Drawable background) {
            this(view, background, false);
        }

        ToolbarLight(View view, @Nullable Drawable background, boolean opaque) {
            viewRef = new WeakReference<>(view);
            original = background;
            this.opaque = opaque;
            if (background != null) {
                background.setCallback(this);
            }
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
        private boolean hasDrawnLocation;
        private int drawnX;
        private int drawnY;

        @Override
        public boolean drewUnlit() {
            return drewUnlit;
        }

        @Override
        public void recordDrawnLocation(int x, int y) {
            hasDrawnLocation = true;
            drawnX = x;
            drawnY = y;
        }

        @Override
        public boolean hasMovedFromDrawn(int x, int y) {
            return hasDrawnLocation && (drawnX != x || drawnY != y);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            keepCallback(original, this);
            drewUnlit = shownLight() == null;
            drawOverlay(canvas, viewRef.get(), original, getBounds(), opaque, outsidePage, this);
        }

        @Override
        protected void onBoundsChange(@NonNull Rect bounds) {
            if (original != null) original.setBounds(bounds);
        }

        @Override
        public void setAlpha(int alpha) {
            if (original != null) original.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
            if (original != null) original.setColorFilter(colorFilter);
        }

        @Deprecated
        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }

        @Override
        public boolean getPadding(@NonNull Rect padding) {
            return original != null && original.getPadding(padding);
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

        @Override
        public void invalidateDrawable(@NonNull Drawable who) {
            invalidateSelf();
        }

        @Override
        public void scheduleDrawable(@NonNull Drawable who, @NonNull Runnable what, long when) {
            scheduleSelf(what, when);
        }

        @Override
        public void unscheduleDrawable(@NonNull Drawable who, @NonNull Runnable what) {
            unscheduleSelf(what);
        }
    }
}
