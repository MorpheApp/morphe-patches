/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4576
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.ambientlight;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.support.v7.widget.RecyclerView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;

/**
 * Makes the watch page transparent, so the light surface underneath the window shows through.
 * Litho backgrounds change color in {@link AmbientLightController#getLithoColor}.
 * This class handles the backgrounds of regular views.
 */
@SuppressWarnings("unused")
final class SeeThroughPage {
    private SeeThroughPage() {
    }

    /** Scrims of the watch page that are not page colored. */
    private static final int[] SCRIM_IDS = {
            ResourceUtils.getIdentifier(ResourceType.ID, "watch_panel"),
            ResourceUtils.getIdentifier(ResourceType.ID, "watch_panel_scrim"),
            ResourceUtils.getIdentifier(ResourceType.ID, "video_info_loading_layout"),
    };
    private static final int[] SYSTEM_BAR_BACKGROUND_IDS = {
            android.R.id.statusBarBackground, android.R.id.navigationBarBackground
    };
    private static final int MAX_DEPTH = 48;
    /**
     * Holds the content of the page below the player. While it fades in, as it does when the
     * player leaves fullscreen, YouTube draws black under it.
     */
    private static final int PAGE_CONTENT_ID = ResourceUtils.getIdentifier(ResourceType.ID, "video_metadata_layout");
    /**
     * Holds what is below the player in the first column of a tablet, where the content of the
     * page is the second column only. YouTube draws black under it in the same way.
     */
    private static final int PAGE_INFO_PANEL_ID = ResourceUtils.getIdentifier(ResourceType.ID, "watch_info_panel");
    /**
     * Holds the controls of the miniplayer. While the player is on its way to the miniplayer or
     * back, YouTube can stretch it over the page as a backdrop of one color, under the player
     * and the content of the page, starting a few frames before the player moves. It hides the
     * light of the page, so it shows the light as the page does.
     */
    private static final int PAGE_BACKDROP_ID = ResourceUtils.getIdentifier(ResourceType.ID, "floaty_bar_controls_view");
    /** Holds the list of the watch page and the headers that stick to its top, such as the filter chips. */
    private static final int STICKY_HEADER_CONTAINER_ID =
            ResourceUtils.getIdentifier(ResourceType.ID, "sticky_header_container");

    /**
     * Holds the panels that open over the content of the page, such as the comments, the
     * description and the playlist.
     */
    private static final int PANEL_WRAPPER_ID = ResourceUtils.getIdentifier(ResourceType.ID, "engagement_panel_wrapper");
    /**
     * Holds the panel that opens next to the video in fullscreen, such as the comments. It is a
     * part of the player.
     */
    private static final int PLAYER_PANEL_HOLDER_ID =
            ResourceUtils.getIdentifier(ResourceType.ID, "fullscreen_engagement_panel_holder");
    /** The bar at the bottom of the page that opens the playlist. It lies over the list of the page. */
    private static final int PLAYLIST_BAR_ID = ResourceUtils.getIdentifier(ResourceType.ID, "playlist_entry_point_bar");
    /**
     * The poll of a live chat. It lies over the list of the chat, and over the message that is
     * pinned below the list.
     */
    private static final int LIVE_CHAT_POLL_ID = ResourceUtils.getIdentifier(ResourceType.ID, "live_chat_poll");
    /** How much of the page color stays on what lies over a list, so that it still shows as a thing of its own. */
    private static final int ROUND_LIGHT_ALPHA = 0x40;
    /** Draws a layer in place of what is under it, and not over it. */
    private static final Paint REPLACING_LAYER_PAINT = new Paint();

    static {
        REPLACING_LAYER_PAINT.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC));
    }

    private static View[] clearedViews = new View[32];
    private static Drawable[] clearedDrawables = new Drawable[32];
    private static int[] clearedAlphas = new int[32];
    private static int clearedCount;
    private static final IdentityHashMap<View, Integer> clearedIndex = new IdentityHashMap<>();
    /** The page whose background was replaced. Weak, so a closed page is not kept. */
    private static WeakReference<View> hostRef = new WeakReference<>(null);
    @Nullable
    private static Drawable hostBackground;
    private static WeakReference<ViewGroup> stickyHeaderContainerRef = new WeakReference<>(null);
    private static WeakReference<RecyclerView> watchListRef = new WeakReference<>(null);
    /** Zero-allocation O(1) identity tracker for visible list items and sticky headers. */
    private static final AmbientLightPolicy.IdentitySnapshot<View> listSnapshot =
            new AmbientLightPolicy.IdentitySnapshot<>();
    /** The color the page was last cleared for. */
    private static int pageColor;
    /** The page color of the app itself, see {@link AmbientLightMath#seeThroughColor}. */
    private static int appPageColor;
    private static WeakReference<View> pageContentRef = new WeakReference<>(null);
    @Nullable
    private static Drawable pageContentBackground;
    private static WeakReference<View> pageInfoPanelRef = new WeakReference<>(null);
    @Nullable
    private static Drawable pageInfoPanelBackground;
    private static int searchedInfoPanelWidth = -1;
    /** If the content of the page is fading, which is when YouTube draws black under it. */
    private static boolean pageContentFading;
    private static boolean pageContentVisible = true;
    private static volatile float pageContentAlpha = 1f;
    private static float pageLightAlpha = 1f;
    /** The light over the backdrop of the page, which keeps its own background. */
    private static WeakReference<LightDrawable> pageBackdropLightRef = new WeakReference<>(null);
    @SuppressWarnings("unchecked")
    private static final WeakReference<View>[] systemBarBackgrounds =
            new WeakReference[SYSTEM_BAR_BACKGROUND_IDS.length];
    private static WeakReference<ViewGroup> panelWrapperRef = new WeakReference<>(null);
    private static WeakReference<ViewGroup> playerPanelHolderRef = new WeakReference<>(null);
    /** The views of the panels that show the light in place of their background, with that background. */
    private static final IdentityHashMap<View, Drawable> panelBackgrounds = new IdentityHashMap<>();
    /** The layers of the panels that are drawn in place of what is under them. */
    private static final List<WeakReference<View>> panelLayers = new ArrayList<>();
    /** The light of the rows of a panel whose background is inside YouTube's drawable for touch feedback. */
    private static final IdentityHashMap<View, LightDrawable> panelRowLights = new IdentityHashMap<>();
    /** The colors under the ripples of these rows, with the alpha they had. */
    private static final WeakHashMap<Drawable, Integer> panelRowFills = new WeakHashMap<>();
    private static volatile boolean panelShown;
    private static volatile boolean playerPanelShown;
    /** If a panel that shows the light lies over the player, as when it is dragged up to fill the screen. */
    private static volatile boolean panelOverPlayer;
    private static boolean panelSubtreeDirty = true;
    /** The player, or the view of the page that holds it. */
    private static WeakReference<View> playerRef = new WeakReference<>(null);
    private static final int[] panelLocation = new int[2];
    private static final int[] playerLocation = new int[2];
    private static WeakReference<View> playlistBarRef = new WeakReference<>(null);
    @Nullable
    private static Drawable playlistBarBackground;
    private static WeakReference<View> clippedListRef = new WeakReference<>(null);
    private static final Rect hostLightBounds = new Rect();
    private static final Rect contentLightBounds = new Rect();
    private static final Rect backdropBounds = new Rect();
    private static final Rect listClipBounds = new Rect();
    private static final Rect setClipScratch = new Rect();

    static void onLayoutChanged() {
        panelSubtreeDirty = true;
    }

    /**
     * Clears the page around {@code player}. Run again when the page has changed.
     *
     * @return If any view background, panel light, or detached entry changed during this scan.
     */
    static boolean apply(View page, View player, int pageColor, int appPageColor) {
        boolean changed = false;
        if (hostRef.get() != page || SeeThroughPage.pageColor != pageColor || SeeThroughPage.appPageColor != appPageColor) {
            restore();
            hostRef = new WeakReference<>(page);
            hostBackground = page.getBackground();
            page.setBackground(new LightDrawable(page));
            changed = true;
        }
        // Views can detach when a panel moves between the watch page and fullscreen, and reattach
        // later. Restoring their drawables before dropping them lets them be lit again if they return.
        for (int i = 0; i < clearedCount; ) {
            if (!clearedViews[i].isAttachedToWindow()) {
                clearedDrawables[i].setAlpha(clearedAlphas[i]);
                removeClearedAt(i);
                changed = true;
            } else {
                i++;
            }
        }
        changed |= evictDetachedPanelViews();
        SeeThroughPage.pageColor = pageColor;
        SeeThroughPage.appPageColor = appPageColor;
        playerRef = new WeakReference<>(player);
        ViewGroup panelWrapper = panelWrapperRef.get();
        if (PANEL_WRAPPER_ID != 0 && (panelWrapper == null || !panelWrapper.isAttachedToWindow())) {
            ViewGroup found = page.findViewById(PANEL_WRAPPER_ID) instanceof ViewGroup vg ? vg : null;
            if (found != panelWrapper) {
                panelWrapperRef = new WeakReference<>(found);
                changed = true;
            }
        }
        ViewGroup playerPanelHolder = playerPanelHolderRef.get();
        if (PLAYER_PANEL_HOLDER_ID != 0 && (playerPanelHolder == null || !playerPanelHolder.isAttachedToWindow())) {
            ViewGroup found = player.findViewById(PLAYER_PANEL_HOLDER_ID) instanceof ViewGroup vg ? vg : null;
            if (found != playerPanelHolder) {
                playerPanelHolderRef = new WeakReference<>(found);
                changed = true;
            }
        }
        changed |= clearBackgrounds(page, player, page.getWidth() / 3, pageColor, 0);
        changed |= lightPageContent(page);
        changed |= lightPageInfoPanel(page);
        changed |= lightPageBackdrop(page, player);
        changed |= lightPanels(true, true);
        panelSubtreeDirty = false;
        View playlistBar = playlistBarRef.get();
        if (PLAYLIST_BAR_ID != 0 && (playlistBar == null || !playlistBar.isAttachedToWindow())) {
            View found = page.findViewById(PLAYLIST_BAR_ID);
            if (found != playlistBar) {
                playlistBarRef = new WeakReference<>(found);
                changed = true;
            }
        }
        changed |= lightPlaylistBar();

        ViewGroup sticky = stickyHeaderContainerRef.get();
        if (STICKY_HEADER_CONTAINER_ID != 0 && (sticky == null || !sticky.isAttachedToWindow())) {
            if (page.findViewById(STICKY_HEADER_CONTAINER_ID) instanceof ViewGroup container && sticky != container) {
                stickyHeaderContainerRef = new WeakReference<>(container);
                watchListRef = new WeakReference<>(null);
                changed = true;
            }
        }

        for (ViewParent parent = page.getParent(); parent instanceof View; parent = parent.getParent()) {
            changed |= clear((View) parent);
        }
        View root = page.getRootView();
        for (int i = 0; i < SYSTEM_BAR_BACKGROUND_IDS.length; i++) {
            WeakReference<View> ref = systemBarBackgrounds[i];
            View bar = ref == null ? null : ref.get();
            if (bar == null || !bar.isAttachedToWindow()) {
                bar = root.findViewById(SYSTEM_BAR_BACKGROUND_IDS[i]);
                systemBarBackgrounds[i] = bar == null ? null : new WeakReference<>(bar);
            }
            changed |= clear(bar);
        }
        return changed;
    }

    private static boolean evictDetachedPanelViews() {
        boolean changed = false;
        if (!panelBackgrounds.isEmpty()) {
            for (Iterator<Map.Entry<View, Drawable>> iterator = panelBackgrounds.entrySet().iterator(); iterator.hasNext(); ) {
                Map.Entry<View, Drawable> entry = iterator.next();
                View view = entry.getKey();
                if (!view.isAttachedToWindow()) {
                    Drawable background = view.getBackground();
                    if (background instanceof PanelLight || background instanceof RoundLight) {
                        view.setBackground(entry.getValue());
                    }
                    iterator.remove();
                    changed = true;
                }
            }
        }
        if (!panelRowLights.isEmpty()) {
            changed |= panelRowLights.keySet().removeIf(view -> !view.isAttachedToWindow());
        }
        return changed;
    }

    private static boolean lightPageContent(View page) {
        if (PAGE_CONTENT_ID == 0) return false;
        View existing = pageContentRef.get();
        if (existing != null && existing.isAttachedToWindow() && existing.getBackground() instanceof LightDrawable) {
            return false;
        }
        View content = page.findViewById(PAGE_CONTENT_ID);
        if (content == null || content.getBackground() instanceof LightDrawable) return false;

        restorePageContent();
        pageContentRef = new WeakReference<>(content);
        pageContentBackground = content.getBackground();
        content.setBackground(new LightDrawable(content));
        return true;
    }

    private static void restorePageContent() {
        View content = pageContentRef.get();
        if (content != null) content.setBackground(pageContentBackground);
        pageContentRef = new WeakReference<>(null);
        pageContentBackground = null;
    }

    private static boolean lightPageInfoPanel(View page) {
        if (PAGE_INFO_PANEL_ID == 0) return false;
        View existing = pageInfoPanelRef.get();
        if (existing != null && existing.isAttachedToWindow() && existing.getBackground() instanceof LightDrawable) {
            return false;
        }
        if (existing == null && page.getWidth() == searchedInfoPanelWidth) {
            return false;
        }
        searchedInfoPanelWidth = page.getWidth();
        View panel = page.findViewById(PAGE_INFO_PANEL_ID);
        if (panel == null || panel.getBackground() instanceof LightDrawable) return false;

        restorePageInfoPanel();
        pageInfoPanelRef = new WeakReference<>(panel);
        pageInfoPanelBackground = panel.getBackground();
        panel.setBackground(new LightDrawable(panel));
        return true;
    }

    private static void restorePageInfoPanel() {
        View panel = pageInfoPanelRef.get();
        if (panel != null) panel.setBackground(pageInfoPanelBackground);
        pageInfoPanelRef = new WeakReference<>(null);
        pageInfoPanelBackground = null;
        searchedInfoPanelWidth = -1;
    }

    private static boolean lightPageBackdrop(View page, View player) {
        if (PAGE_BACKDROP_ID == 0) return false;
        LightDrawable light = pageBackdropLightRef.get();
        View existing = light == null ? null : light.view;
        if (existing != null && existing.isAttachedToWindow()
                && page instanceof ViewGroup eg && isChildBefore(eg, existing, player)
                && isChildBefore(eg, existing, pageContentRef.get())) {
            return false;
        }
        View backdrop = page.findViewById(PAGE_BACKDROP_ID);
        // The light on the backdrop is under the views that are drawn after the backdrop. It
        // must not cover the player and the content of the page.
        if (backdrop != null && !(page instanceof ViewGroup group && isChildBefore(group, backdrop, player)
                && isChildBefore(group, backdrop, pageContentRef.get()))) {
            backdrop = null;
        }
        if (backdrop == existing) return false;

        restorePageBackdrop();
        if (backdrop == null) return true;
        light = new LightDrawable(backdrop);
        // An overlay is drawn over what the view draws, and under the views that come after it.
        backdrop.getOverlay().add(light);
        pageBackdropLightRef = new WeakReference<>(light);
        return true;
    }

    /**
     * The panels over the content of the page show the light as the page does. A panel is opaque,
     * and the content of the page is still drawn under it. So a panel does not turn see-through:
     * it shows the light in place of each of its backgrounds, which removes what is under it.
     *
     * @param lists        If the items of the lists are looked at too.
     * @param scanSubtrees If already-lit panel subtrees should be traversed to depth 48.
     */
    private static boolean lightPanels(boolean lists, boolean scanSubtrees) {
        final boolean[] changedOut = {false};
        final boolean onPage = lightPanels(panelWrapperRef.get(), false, lists, scanSubtrees, changedOut);
        // The panel of the player lies over the light around the video, and is lit in the same way.
        final boolean inPlayer = lightPanels(playerPanelHolderRef.get(), true, lists, scanSubtrees, changedOut);
        final boolean anyPanel = onPage || inPlayer;
        if (anyPanel != panelShown || inPlayer != playerPanelShown) {
            final boolean wasShown = panelShown;
            panelShown = anyPanel;
            playerPanelShown = inPlayer;
            if (wasShown && !anyPanel) {
                evictDetachedPanelViews();
            }
            AmbientLightController.onPanelChanged();
            changedOut[0] = true;
        }
        return changedOut[0];
    }

    /**
     * @param inPlayer If the panels are a part of the player. Such a panel lies next to the video.
     * @return If a panel of the wrapper shows the light.
     */
    private static boolean lightPanels(@Nullable ViewGroup wrapper, boolean inPlayer, boolean lists,
                                       boolean scanSubtrees, boolean[] changedOut) {
        View player = inPlayer ? null : playerRef.get();
        boolean shown = false;
        boolean overPlayer = false;
        for (int i = 0; wrapper != null && wrapper.isShown() && i < wrapper.getChildCount(); i++) {
            if (!(wrapper.getChildAt(i) instanceof ViewGroup panel) || panel.getVisibility() != View.VISIBLE) continue;
            Drawable background = panel.getBackground();
            boolean newlyWrapped = false;
            // The view that holds the panel below another one while they slide has a see-through color.
            // What it holds, and the shade over it, would be black.
            if (background == null || (background instanceof ColorDrawable color && Color.alpha(color.getColor()) == 0)) {
                panelBackgrounds.put(panel, background);
                panel.setBackground(new PanelLight(panel, pageColor));
                // What the panel shows was drawn before the panel had the light.
                invalidateBackgrounds(panel, 0);
                newlyWrapped = true;
                changedOut[0] = true;
            } else if (!(background instanceof ColorDrawable color) || !isOpaquePageColor(color.getColor())) {
                // Not a panel as this class knows it. It stays as it is.
                continue;
            } else if (!(background instanceof PanelLight)) {
                newlyWrapped = true;
            }
            if (scanSubtrees || newlyWrapped) {
                // A panel of a tablet is as wide as a column.
                changedOut[0] |= lightPanel(panel, null, panel.getWidth() / 3, lists, 0);
            } else {
                refreshPanelLayers();
            }
            shown = true;
            if (player != null && player.isShown()) {
                panel.getLocationInWindow(panelLocation);
                player.getLocationInWindow(playerLocation);
                overPlayer |= panelLocation[1] < playerLocation[1] + player.getHeight() - 1;
            }
        }
        if (!inPlayer) panelOverPlayer = overPlayer;
        return shown;
    }

    private static void refreshPanelLayers() {
        for (int i = panelLayers.size() - 1; i >= 0; i--) {
            View layer = panelLayers.get(i).get();
            if (layer == null) {
                panelLayers.remove(i);
            } else if (layer.getLayerType() == View.LAYER_TYPE_HARDWARE) {
                layer.setLayerPaint(REPLACING_LAYER_PAINT);
            }
        }
    }

    /**
     * The bar that opens the playlist shows the light too, with round corners, and still hides
     * the list that scrolls under it.
     */
    private static boolean lightPlaylistBar() {
        View bar = playlistBarRef.get();
        if (bar == null || !(bar.getBackground() instanceof GradientDrawable gradient) || gradient instanceof RoundLight
                || gradient.getColor() == null || !isOpaquePageColor(gradient.getColor().getDefaultColor())) {
            return false;
        }
        playlistBarBackground = gradient;
        bar.setBackground(new RoundLight(bar, gradient));
        return true;
    }

    /**
     * A view keeps what it has drawn until it is told to draw again.
     */
    private static void invalidateBackgrounds(View view, int depth) {
        if (depth > MAX_DEPTH || view.getVisibility() != View.VISIBLE) return;

        if (view.getBackground() != null) view.invalidate();
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                invalidateBackgrounds(group.getChildAt(i), depth + 1);
            }
        }
    }

    /**
     * Main thread.
     *
     * @return The width of the panel the view is in, or 0 if it is in none.
     */
    static int panelWidth(@Nullable View view) {
        ViewGroup wrapper = panelWrapperRef.get();
        ViewGroup playerPanelHolder = playerPanelHolderRef.get();
        for (int depth = 0; (wrapper != null || playerPanelHolder != null) && view != null && depth <= MAX_DEPTH; depth++) {
            ViewParent parent = view.getParent();
            if (parent != null && (parent == wrapper || parent == playerPanelHolder)) return view.getWidth();
            view = parent instanceof View parentView ? parentView : null;
        }
        return 0;
    }

    /**
     * Any thread.
     *
     * @return If a panel that shows the light is open. A panel is there to be read.
     */
    static boolean hasPanel() {
        return panelShown;
    }

    /**
     * Any thread.
     *
     * @return If a panel that shows the light lies over the player. The panel hides the video,
     *         so the window draws the light where the video is too, as the surfaces leave it out.
     */
    static boolean isPanelOverPlayer() {
        return panelOverPlayer;
    }

    /**
     * Any thread.
     *
     * @return If the panel of the player, as the comments of fullscreen, shows the light.
     */
    static boolean hasPlayerPanel() {
        return playerPanelShown;
    }

    /**
     * Main thread.
     *
     * @param bounds Gets where the panel of the player is in the window: left, top, right, bottom.
     * @return If the panel of the player shows the light.
     */
    static boolean playerPanel(int[] bounds) {
        ViewGroup holder = playerPanelHolderRef.get();
        for (int i = 0; playerPanelShown && holder != null && holder.isShown() && i < holder.getChildCount(); i++) {
            View panel = holder.getChildAt(i);
            if (panel.getVisibility() == View.VISIBLE && panel.getBackground() instanceof PanelLight) {
                panel.getLocationInWindow(bounds);
                bounds[2] = bounds[0] + panel.getWidth();
                bounds[3] = bounds[1] + panel.getHeight();
                return true;
            }
        }
        Arrays.fill(bounds, 0);
        return false;
    }

    /**
     * Main thread. The rows of a playlist have the color of the page as their background, inside
     * YouTube's drawable for touch feedback: as a color, or as a ripple over a color. They show
     * the light like the other backgrounds of a panel, and still hide what is under them, as a
     * row that is dragged over the others does.
     *
     * @param feedback The drawable of YouTube, which is the background of the row.
     * @return If the light was drawn in place of the background.
     */
    static boolean drawPanelLight(Drawable background, Canvas canvas, Drawable feedback) {
        if (!panelShown || !(feedback.getCallback() instanceof View view)) return false;

        Drawable fill = background instanceof LayerDrawable layers && layers.getNumberOfLayers() > 0
                ? layers.getDrawable(0) : background;
        if (!panelRowFills.containsKey(fill)) {
            final int color;
            if (fill instanceof ColorDrawable colorDrawable) {
                color = colorDrawable.getColor();
            } else if (fill instanceof GradientDrawable gradient && gradient.getColor() != null) {
                color = gradient.getColor().getDefaultColor();
            } else {
                return false;
            }
            if (!isOpaquePageColor(color)) return false;
        }
        ViewGroup wrapper = panelWrapperRef.get();
        ViewGroup playerPanelHolder = playerPanelHolderRef.get();
        View panel = view;
        for (int depth = 0; panel != null && panel.getParent() != wrapper && panel.getParent() != playerPanelHolder;
             depth++) {
            panel = depth < MAX_DEPTH && panel.getParent() instanceof View parent ? parent : null;
        }
        if (panel == null || !(panel.getBackground() instanceof PanelLight) || view.getWidth() < panel.getWidth() / 3) {
            return false;
        }

        LightDrawable light = panelRowLights.get(view);
        if (light == null) {
            light = new LightDrawable(view, true);
            panelRowLights.put(view, light);
        }
        canvas.save();
        canvas.clipRect(background.getBounds());
        light.draw(canvas);
        canvas.restore();
        if (fill != background) {
            // The ripple is drawn without its color.
            if (fill.getAlpha() != 0) {
                if (!panelRowFills.containsKey(fill)) panelRowFills.put(fill, fill.getAlpha());
                fill.mutate().setAlpha(0);
            }
            background.draw(canvas);
        }
        return true;
    }

    /**
     * @param layer The closest view around this one that YouTube draws into a layer of its own, or null.
     */
    private static boolean lightPanel(View view, @Nullable View layer, int minWidth, boolean lists, int depth) {
        if (depth > MAX_DEPTH || view.getVisibility() != View.VISIBLE) return false;

        boolean changed = false;
        if (view.getLayerType() == View.LAYER_TYPE_HARDWARE) layer = view;
        Drawable background = view.getBackground();
        if (view.getWidth() >= minWidth) {
            if (background instanceof ColorDrawable color && !(background instanceof PanelLight)
                    && isOpaquePageColor(color.getColor())) {
                panelBackgrounds.put(view, background);
                background = new PanelLight(view, color.getColor());
                view.setBackground(background);
                changed = true;
            } else if (background instanceof GradientDrawable gradient && !(background instanceof RoundLight)
                    && hasPageColor(gradient)) {
                if (LIVE_CHAT_POLL_ID != 0 && view.getId() == LIVE_CHAT_POLL_ID && gradient.getColor() != null) {
                    // The poll would show the chat under it through a see-through background.
                    panelBackgrounds.put(view, background);
                    view.setBackground(new RoundLight(view, gradient));
                    changed = true;
                } else {
                    // The backgrounds with round corners lie next to each other, and over the light of
                    // the panel. The shade at the top of the description fades into the color of the page.
                    changed |= clear(view);
                }
            }
        }
        // YouTube draws what slides in, as the replies of a comment over the comments, into a
        // layer, and the layer goes over what is under it. The view has left its part of the
        // layer empty for the light, so the layer is drawn in place of what is under it.
        if (background instanceof PanelLight && layer != null && layer.getWidth() == view.getWidth()
                && layer.getHeight() == view.getHeight()) {
            replaceWithLayer(layer);
        }
        if (background instanceof PanelLight && view.getParent() instanceof ViewGroup parent && holdsList(view)) {
            changed |= lightStuckHeaders(parent, view, minWidth);
        }
        if (view instanceof ViewGroup group && (lists || !(view instanceof RecyclerView))) {
            for (int i = 0; i < group.getChildCount(); i++) {
                changed |= lightPanel(group.getChildAt(i), layer, minWidth, lists, depth + 1);
            }
        }
        return changed;
    }

    /**
     * @return If a drawable has the color of the page, or fades from it to nothing.
     */
    private static boolean hasPageColor(GradientDrawable gradient) {
        if (gradient.getColor() != null) {
            return AmbientLightMath.seeThroughColor(gradient.getColor().getDefaultColor(), pageColor, appPageColor) == 0;
        }
        int[] colors = gradient.getColors();
        if (colors == null) return false;

        boolean found = false;
        for (int color : colors) {
            if (Color.alpha(color) == 0) continue;
            if (AmbientLightMath.seeThroughColor(color | 0xFF000000, pageColor, appPageColor) != 0) return false;
            found = true;
        }
        return found;
    }

    private static boolean holdsList(View view) {
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                if (group.getChildAt(i) instanceof RecyclerView) return true;
            }
        }
        return false;
    }

    /**
     * A header of the list of a panel that sticks to the top, as the search field of the
     * transcript, lies over the list as a view of its own. What it draws is see-through, so
     * it shows the light as its background, which hides the list that scrolls under it.
     *
     * @param list The view that holds the list. The headers are drawn after it.
     */
    private static boolean lightStuckHeaders(ViewGroup parent, View list, int minWidth) {
        boolean changed = false;
        for (int i = parent.indexOfChild(list) + 1; i < parent.getChildCount(); i++) {
            View header = parent.getChildAt(i);
            if (header.getVisibility() == View.VISIBLE && header.getBackground() == null
                    && header.getWidth() >= minWidth && header.getHeight() > 0
                    // Not a view that lies over all of the list.
                    && header.getHeight() * 2 < parent.getHeight() && header.getTop() <= list.getTop() + 1) {
                panelBackgrounds.put(header, null);
                header.setBackground(new PanelLight(header, pageColor));
                changed = true;
            }
        }
        return changed;
    }

    private static void replaceWithLayer(View layer) {
        for (WeakReference<View> reference : panelLayers) {
            if (reference.get() == layer) {
                // YouTube has given the view a layer again, which has the paint of every layer.
                layer.setLayerPaint(REPLACING_LAYER_PAINT);
                return;
            }
        }
        panelLayers.removeIf(reference -> reference.get() == null);
        panelLayers.add(new WeakReference<>(layer));
        layer.setLayerPaint(REPLACING_LAYER_PAINT);
    }

    /**
     * @return If a background of this color hides what is under it, and is see-through on the page.
     */
    private static boolean isOpaquePageColor(int color) {
        return Color.alpha(color) != 0 && AmbientLightMath.seeThroughColor(color, pageColor, appPageColor) == 0;
    }

    private static void restorePanels() {
        for (Map.Entry<View, Drawable> entry : panelBackgrounds.entrySet()) {
            Drawable background = entry.getKey().getBackground();
            if (background instanceof PanelLight || background instanceof RoundLight) {
                entry.getKey().setBackground(entry.getValue());
            }
        }
        panelBackgrounds.clear();
        for (WeakReference<View> reference : panelLayers) {
            View layer = reference.get();
            if (layer != null) layer.setLayerPaint(null);
        }
        panelLayers.clear();
        for (View view : panelRowLights.keySet()) view.invalidate();
        panelRowLights.clear();
        for (Map.Entry<Drawable, Integer> entry : panelRowFills.entrySet()) {
            entry.getKey().setAlpha(entry.getValue());
        }
        panelRowFills.clear();
        panelShown = false;
        panelOverPlayer = false;
        playerPanelShown = false;
        panelWrapperRef = new WeakReference<>(null);
        playerPanelHolderRef = new WeakReference<>(null);
        View playlistBar = playlistBarRef.get();
        if (playlistBar != null && playlistBar.getBackground() instanceof RoundLight) {
            playlistBar.setBackground(playlistBarBackground);
        }
        playlistBarRef = new WeakReference<>(null);
        playlistBarBackground = null;
    }

    /**
     * @return If two views are children of a group, and the first is drawn before the second.
     */
    private static boolean isChildBefore(ViewGroup group, View first, @Nullable View second) {
        final int index = group.indexOfChild(first);
        return index >= 0 && second != null && group.indexOfChild(second) > index;
    }

    private static void restorePageBackdrop() {
        LightDrawable light = pageBackdropLightRef.get();
        if (light != null) light.view.getOverlay().remove(light);
        pageBackdropLightRef = new WeakReference<>(null);
    }

    /**
     * @return If a view is as large as the page, which the backdrop is only while it is the
     *         backdrop.
     */
    private static boolean fillsPage(View view) {
        View host = hostRef.get();
        return host != null && view.getWidth() == host.getWidth() && view.getHeight() == host.getHeight();
    }

    static boolean isPageContentFading() {
        return pageContentFading;
    }

    /**
     * @return How much of the page the light covers, from 0 to 1.
     */
    static float lightAlpha() {
        return pageLightAlpha;
    }

    /**
     * Main thread.
     *
     * @return The part of the window that the page fills with the light by itself, or null.
     *         While the page fades, the page under it shows there, and hides what is under both.
     */
    @Nullable
    static Rect lightBounds() {
        return lightBounds(hostRef.get(), null, 1f, hostLightBounds);
    }

    /**
     * @param alpha How much the view shows of itself, from 0 to 1.
     * @return The part of the window where a view that shows this much of itself draws the
     *         light, or null. The view is looked at up to an ancestor.
     */
    @Nullable
    private static Rect lightBounds(@Nullable View view, @Nullable View ancestor, float alpha, Rect bounds) {
        if (view == null || !(view.getBackground() instanceof LightDrawable) || !isDrawn(view, ancestor, alpha)) {
            return null;
        }
        return view.getGlobalVisibleRect(bounds) ? bounds : null;
    }

    /**
     * @return If a view is shown where it is laid out, with nothing of what is under it
     *         showing through. The view is looked at up to an ancestor.
     */
    static boolean isDrawnPlain(View view, @Nullable View ancestor) {
        return isDrawn(view, ancestor, 1f);
    }

    /**
     * @param alpha How much the view shows of itself, from 0 to 1.
     * @return If a view is shown where it is laid out, and shows this much of itself. The view
     *         is looked at up to an ancestor.
     */
    private static boolean isDrawn(View view, @Nullable View ancestor, float alpha) {
        if (!view.isShown()) return false;

        float expectedAlpha = alpha;
        for (View current = view; current != null && current != ancestor; ) {
            if (current.getAlpha() != expectedAlpha || current.getScaleX() != 1f || current.getScaleY() != 1f
                    || current.getRotation() != 0f) {
                return false;
            }
            expectedAlpha = 1f;
            current = current.getParent() instanceof View parent ? parent : null;
        }
        return true;
    }

    /**
     * Any thread.
     *
     * @return How much of the content of the page shows, from 0 to 1. It is hidden in fullscreen.
     */
    static float contentAlpha() {
        return pageContentAlpha;
    }

    /**
     * Main thread. The views of the page draw the light again.
     */
    static void invalidateLight() {
        View host = hostRef.get();
        if (host != null) host.invalidate();
        View content = pageContentRef.get();
        if (content != null) content.invalidate();
        View panel = pageInfoPanelRef.get();
        if (panel != null) panel.invalidate();
        for (View view : panelBackgrounds.keySet()) view.invalidate();
        for (View view : panelRowLights.keySet()) view.invalidate();
        View playlistBar = playlistBarRef.get();
        if (playlistBar != null) playlistBar.invalidate();
        invalidateBackdropLight();
    }

    /**
     * Main thread. The backdrop leaves the light out where the player and the content of the page
     * are, so it draws the light again when they have moved.
     */
    static void invalidateBackdropLight() {
        LightDrawable light = pageBackdropLightRef.get();
        if (light != null && light.view.getVisibility() == View.VISIBLE) light.view.invalidate();
    }

    /**
     * Main thread. A view draws the light for its place in the window, so a view that has moved
     * draws it again.
     */
    static void invalidateMovedLight() {
        invalidateIfMoved(hostRef.get());
        invalidateIfMoved(pageContentRef.get());
        invalidateIfMoved(pageInfoPanelRef.get());
        for (View view : panelBackgrounds.keySet()) {
            Drawable background = view.getBackground();
            if (background instanceof PanelLight panelLight) {
                panelLight.light.invalidateIfMoved();
            } else if (background instanceof RoundLight roundLight) {
                roundLight.light.invalidateIfMoved();
            }
        }
        for (LightDrawable light : panelRowLights.values()) light.invalidateIfMoved();
        View playlistBar = playlistBarRef.get();
        if (playlistBar != null && playlistBar.getBackground() instanceof RoundLight roundLight) {
            roundLight.light.invalidateIfMoved();
        }
    }

    private static void invalidateIfMoved(@Nullable View view) {
        if (view != null && view.getBackground() instanceof LightDrawable light) light.invalidateIfMoved();
    }

    /**
     * YouTube animates some of the backgrounds while the page scrolls, which undoes the clear.
     *
     * @return If the page must be cleared again.
     */
    static boolean keep() {
        // The system gives the bars another background when the player enters or leaves fullscreen.
        for (int i = 0; i < systemBarBackgrounds.length; i++) {
            WeakReference<View> bar = systemBarBackgrounds[i];
            if (bar != null) clear(bar.get());
        }
        View content = pageContentRef.get();
        final boolean contentVisible = content == null || content.getVisibility() == View.VISIBLE;
        // The content is hidden while the player is in the miniplayer, and hidden views are not cleared.
        final boolean contentAppeared = contentVisible && !pageContentVisible;
        pageContentVisible = contentVisible;
        final float contentAlpha = !contentVisible ? 0f : content == null ? 1f : content.getAlpha();
        pageContentFading = contentAlpha != pageContentAlpha;
        pageContentAlpha = contentAlpha;
        // On its way to the miniplayer, YouTube fades the content of the page out, and the page
        // under it comes into view. The light goes with the content.
        final float alpha = AmbientLightController.isSlidingToMiniplayer() ? contentAlpha : 1f;
        if (alpha != pageLightAlpha) {
            pageLightAlpha = alpha;
            AmbientLightController.invalidateWindowLight();
        }
        View page = hostRef.get();
        final int minPageWidth = page == null ? 0 : page.getWidth() / 3;
        for (int i = 0; i < clearedCount; ) {
            View view = clearedViews[i];
            if (!view.isAttachedToWindow()) {
                clearedDrawables[i].setAlpha(clearedAlphas[i]);
                removeClearedAt(i);
                continue;
            }
            Drawable saved = clearedDrawables[i];
            Drawable currentBg = view.getBackground();
            if (currentBg == saved) {
                if (saved.getAlpha() != 0) saved.setAlpha(0);
                i++;
            } else {
                saved.setAlpha(clearedAlphas[i]);
                removeClearedAt(i);
                if (page != null && currentBg != null && isPageBackground(view, currentBg, minPageWidth, pageColor)) {
                    clear(view);
                }
            }
        }
        // A panel opens, and changes what it shows, while the page stays as it is.
        lightPanels(false, panelSubtreeDirty);
        panelSubtreeDirty = false;
        lightPlaylistBar();
        // The headers that stick to the top of the list, such as the filter chips, are see-through too,
        // so the list is not drawn below them.
        ViewGroup container = stickyHeaderContainerRef.get();
        if (container == null || !container.isAttachedToWindow()) {
            setListClip(null, 0);
            return contentAppeared;
        }

        RecyclerView list = watchListRef.get();
        if (list == null || list.getParent() != container) {
            list = null;
            for (int i = 0; i < container.getChildCount(); i++) {
                if (container.getChildAt(i) instanceof RecyclerView child) {
                    list = child;
                    break;
                }
            }
            watchListRef = new WeakReference<>(list);
        }
        if (list == null) {
            setListClip(null, 0);
            return contentAppeared;
        }

        // YouTube shows the filter chips as an item of the list first and then as a header that
        // sticks, each with the color of the page as its background. What shows up in the list is
        // cleared before it is drawn, and not only when the page is cleared again.
        listSnapshot.beginFrame();
        final int listChildCount = list.getChildCount();
        for (int i = 0; i < listChildCount; i++) {
            clearIfNew(list.getChildAt(i), page, minPageWidth);
        }

        final float listTop = list.getY();
        float headersBottom = listTop;
        final int containerChildCount = container.getChildCount();
        for (int i = 0; i < containerChildCount; i++) {
            View header = container.getChildAt(i);
            if (header == list || header.getVisibility() != View.VISIBLE || header.getHeight() == 0) continue;
            clearIfNew(header, page, minPageWidth);
            final float top = header.getY();
            // Only a header that sticks to the top covers the list. A header that scrolls
            // with the list is drawn over its own empty item.
            if (top <= listTop + 1 && top + header.getHeight() > headersBottom) {
                headersBottom = top + header.getHeight();
            }
        }
        listSnapshot.endFrame();
        setListClip(list, (int) (headersBottom - listTop));
        return contentAppeared;
    }

    private static void clearIfNew(View item, @Nullable View page, int minPageWidth) {
        if (item.getVisibility() != View.VISIBLE) return;

        if (listSnapshot.recordAndCheckIsNew(item) && page != null) {
            clearBackgrounds(item, null, minPageWidth, pageColor, 0);
        }
    }

    /**
     * Runs for every frame, so nothing is allocated while the clip stays the same.
     */
    private static void setListClip(@Nullable View list, int top) {
        View clippedList = clippedListRef.get();
        if (clippedList != null && (clippedList != list || top <= 0)) {
            clippedList.setClipBounds(null);
            clippedListRef = new WeakReference<>(null);
        }
        if (list == null || top <= 0) return;

        final int width = list.getWidth();
        final int height = list.getHeight();
        if (!list.getClipBounds(listClipBounds) || listClipBounds.top != top
                || listClipBounds.right != width || listClipBounds.bottom != height) {
            setClipScratch.set(0, top, width, height);
            list.setClipBounds(setClipScratch);
        }
        if (clippedList != list) {
            clippedListRef = new WeakReference<>(list);
        }
    }

    static void restore() {
        for (int i = 0; i < clearedCount; i++) {
            clearedDrawables[i].setAlpha(clearedAlphas[i]);
            clearedViews[i].invalidate();
            clearedViews[i] = null;
            clearedDrawables[i] = null;
        }
        clearedCount = 0;
        clearedIndex.clear();
        Arrays.fill(systemBarBackgrounds, null);
        pageLightAlpha = 1f;
        pageContentAlpha = 1f;
        pageContentFading = false;
        pageContentVisible = true;
        panelSubtreeDirty = true;
        restorePageContent();
        restorePageInfoPanel();
        restorePageBackdrop();
        restorePanels();
        setListClip(null, 0);
        stickyHeaderContainerRef = new WeakReference<>(null);
        watchListRef = new WeakReference<>(null);
        listSnapshot.clear();
        View host = hostRef.get();
        if (host != null) {
            host.setBackground(hostBackground);
        }
        hostRef = new WeakReference<>(null);
        hostBackground = null;
    }

    private static boolean clearBackgrounds(View view, @Nullable View player, int minWidth, int pageColor, int depth) {
        // The panels show the light in their own way.
        if (view == player || view == panelWrapperRef.get() || depth > MAX_DEPTH || view.getVisibility() != View.VISIBLE) {
            return false;
        }

        boolean changed = false;
        Drawable background = view.getBackground();
        if (background != null && isPageBackground(view, background, minWidth, pageColor)) {
            changed = clear(view);
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                changed |= clearBackgrounds(group.getChildAt(i), player, minWidth, pageColor, depth + 1);
            }
        }
        return changed;
    }

    /**
     * @param minWidth A page colored background that is narrower belongs to a small view, and stays.
     */
    private static boolean isPageBackground(View view, Drawable background, int minWidth, int pageColor) {
        if (background instanceof LightDrawable) return false;
        // The second column of the watch page of a tablet is narrower than a third of the page.
        for (int id : SCRIM_IDS) {
            if (id != 0 && view.getId() == id) return true;
        }
        return view.getWidth() >= minWidth && background instanceof ColorDrawable
                && AmbientLightMath.seeThroughColor(((ColorDrawable) background).getColor(), pageColor, appPageColor) == 0;
    }

    private static boolean clear(@Nullable View view) {
        Drawable background = view == null ? null : view.getBackground();
        if (background == null) return false;

        Integer existingIdx = clearedIndex.get(view);
        if (existingIdx != null) {
            final int idx = existingIdx;
            if (clearedDrawables[idx] == background) {
                if (background.getAlpha() != 0) {
                    background.setAlpha(0);
                    return true;
                }
                return false;
            }
            clearedDrawables[idx].setAlpha(clearedAlphas[idx]);
            Drawable mutable = background.mutate();
            clearedDrawables[idx] = mutable;
            clearedAlphas[idx] = mutable.getAlpha();
            mutable.setAlpha(0);
            view.invalidate();
            return true;
        }

        Drawable mutable = background.mutate();
        if (clearedCount == clearedViews.length) {
            final int nextCap = clearedCount * 2;
            clearedViews = Arrays.copyOf(clearedViews, nextCap);
            clearedDrawables = Arrays.copyOf(clearedDrawables, nextCap);
            clearedAlphas = Arrays.copyOf(clearedAlphas, nextCap);
        }
        final int idx = clearedCount++;
        clearedViews[idx] = view;
        clearedDrawables[idx] = mutable;
        clearedAlphas[idx] = mutable.getAlpha();
        clearedIndex.put(view, idx);
        mutable.setAlpha(0);
        view.invalidate();
        return true;
    }

    private static void removeClearedAt(int idx) {
        clearedIndex.remove(clearedViews[idx]);
        final int last = --clearedCount;
        if (idx != last) {
            View moved = clearedViews[last];
            clearedViews[idx] = moved;
            clearedDrawables[idx] = clearedDrawables[last];
            clearedAlphas[idx] = clearedAlphas[last];
            clearedIndex.put(moved, idx);
        }
        clearedViews[last] = null;
        clearedDrawables[last] = null;
    }

    /**
     * A background of a panel that shows the light in place of the color of the page. For
     * YouTube it stays a background of that color, and it draws its color again when YouTube
     * gives it another one.
     */
    private static final class PanelLight extends ColorDrawable {
        private final LightDrawable light;

        PanelLight(View view, int color) {
            super(color);
            light = new LightDrawable(view, true);
        }

        @Override
        public void draw(Canvas canvas) {
            if (!isOpaquePageColor(getColor())) {
                super.draw(canvas);
                return;
            }
            canvas.save();
            canvas.clipRect(getBounds());
            light.draw(canvas);
            canvas.restore();
        }
    }

    /**
     * A background with round corners that shows the light in place of the color of the page,
     * under a little of that color. For YouTube it stays a background of that color.
     */
    private static final class RoundLight extends GradientDrawable {
        private final LightDrawable light;
        private final Path outline = new Path();
        private final RectF bounds = new RectF();
        private final Paint tint = new Paint();
        @Nullable
        private float[] radii;

        RoundLight(View view, GradientDrawable original) {
            setColor(original.getColor());
            try {
                radii = original.getCornerRadii();
            } catch (Exception ex) {
                // Before Android 10 this fails for a drawable that has one radius for all corners.
            }
            if (radii != null) {
                setCornerRadii(radii);
            } else {
                setCornerRadius(original.getCornerRadius());
            }
            light = new LightDrawable(view, true);
        }

        @Override
        public void draw(Canvas canvas) {
            final int color = getColor() == null ? 0 : getColor().getDefaultColor();
            if (!isOpaquePageColor(color)) {
                super.draw(canvas);
                return;
            }
            bounds.set(getBounds());
            outline.rewind();
            if (radii != null) {
                outline.addRoundRect(bounds, radii, Path.Direction.CW);
            } else {
                outline.addRoundRect(bounds, getCornerRadius(), getCornerRadius(), Path.Direction.CW);
            }
            canvas.save();
            canvas.clipPath(outline);
            light.draw(canvas);
            tint.setColor(ROUND_LIGHT_ALPHA << 24 | (color & 0xFFFFFF));
            canvas.drawPaint(tint);
            canvas.restore();
        }
    }

    /**
     * Shows the light in a view. While the surface shows the light, it removes what was drawn
     * below the view, such as the home feed below the page. While the player moves, it draws
     * the light itself. The page has it as its background, and so have the content of the page
     * and the panel below the player of a tablet, as YouTube draws black under them while the
     * page changes. The backdrop of the page has it over what it draws. The views of a panel
     * have it in place of their backgrounds, also those of the panel of the player.
     */
    private static final class LightDrawable extends Drawable {
        private final View view;
        private final boolean inPanel;
        private final int[] location = new int[2];
        private int drawnLeft;
        private int drawnTop;

        LightDrawable(View view) {
            this(view, false);
        }

        LightDrawable(View view, boolean inPanel) {
            this.view = view;
            this.inPanel = inPanel;
        }

        void invalidateIfMoved() {
            view.getLocationInWindow(location);
            if (location[0] != drawnLeft || location[1] != drawnTop) view.invalidate();
        }

        @Override
        public void draw(Canvas canvas) {
            view.getLocationInWindow(location);
            drawnLeft = location[0];
            drawnTop = location[1];
            View content = pageContentRef.get();
            LightDrawable backdropLight = pageBackdropLightRef.get();
            View backdrop = backdropLight == null ? null : backdropLight.view;
            // The content fades by itself, with its light. Where it shows all of its own light,
            // the page under it does not draw. A panel moves by itself, over the content.
            final boolean fadesByItself = view == content || view == pageInfoPanelRef.get() || inPanel;
            final float alpha = fadesByItself ? 1f : pageLightAlpha;
            Rect covered;
            if (fadesByItself) {
                covered = null;
            } else if (this == backdropLight) {
                if (!fillsPage(view)) return;
                // The light of the content fades as much over the backdrop, so the two look
                // like one light as long as they do not lie on each other.
                covered = lightBounds(content, hostRef.get(), alpha, contentLightBounds);
            } else if (backdrop != null && fillsPage(backdrop) && isDrawnPlain(backdrop, view)
                    && backdrop.getGlobalVisibleRect(backdropBounds)) {
                // The backdrop hides the page here, and shows the light itself.
                covered = backdropBounds;
            } else {
                covered = lightBounds(content, view, 1f, contentLightBounds);
            }
            // A panel dragged up over the player hides the video, and is never see-through.
            if (!AmbientLightController.drawWindowLight(canvas, view, true, alpha, covered, inPanel, false)) {
                canvas.drawColor(0, PorterDuff.Mode.CLEAR);
            }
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
}
