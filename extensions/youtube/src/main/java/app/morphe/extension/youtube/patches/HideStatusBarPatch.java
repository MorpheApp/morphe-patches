/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3337
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.content.res.Configuration;
import android.graphics.Insets;
import android.graphics.Rect;
import android.os.Build;
import android.view.DisplayCutout;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.utils.ActivityLifecycleAdapter;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.EngagementPanel;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.shared.ShortsPlayerState;

@SuppressWarnings({"unused", "deprecation"})
public final class HideStatusBarPatch {

    public enum HideStatusBarMode {
        NEVER,
        /**
         * Only in the tabletop layout of the player on foldable devices, see {@link TabletopStatusBar}.
         */
        TABLETOP,
        ALWAYS
    }

    /**
     * The settings are read once, so the edge to edge top bar and what follows it stay the same
     * until the app restarts, also if a setting is changed and the restart is postponed.
     */
    private static final boolean HIDE_STATUS_BAR =
            Settings.HIDE_STATUS_BAR_MODE.get() == HideStatusBarMode.ALWAYS;

    /**
     * If the status bar is hidden only in the tabletop layout of the player on foldable devices,
     * see {@link TabletopStatusBar}.
     */
    private static final boolean HIDE_STATUS_BAR_TABLETOP =
            Settings.HIDE_STATUS_BAR_MODE.get() == HideStatusBarMode.TABLETOP;

    /**
     * If the portrait player is kept below the display cutout instead of filling the screen
     * behind it, leaving an empty bar at the top.
     */
    private static final boolean AVOID_CUTOUT = Settings.HIDE_STATUS_BAR_AVOID_CUTOUT.get();

    /**
     * If the edge to edge top bar feature flag is turned off for the whole session even if it is
     * not read yet: with the status bar hidden or the window laid out below the status bar at a
     * previous app start. With the status bar hidden only in the tabletop layout it is also turned
     * off, as the flag can't change while the app runs.
     */
    private static final boolean EDGE_TO_EDGE_TOP_BAR_TURNED_OFF = HIDE_STATUS_BAR || HIDE_STATUS_BAR_TABLETOP
            || Settings.WINDOW_BELOW_STATUS_BAR.get();

    /**
     * If the window drawn edge to edge ended above the system navigation buttons at a previous app
     * start, see {@link #watchWindowPosition(Activity)}.
     */
    private static final boolean WINDOW_ABOVE_NAVIGATION_BAR = Settings.WINDOW_ABOVE_NAVIGATION_BAR.get();

    /**
     * Activities whose status bar is hidden, so the status bar of an activity is hidden once.
     */
    private static final Set<Activity> activities = Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * Callback when an activity is started. Used to hide the status bar of the other activities,
     * such as the settings, which are created after the main activity.
     * The status bar is not hidden when the activity is created, because hiding it creates the window
     * and a theme the activity sets after that, such as the Morphe settings theme, is not applied.
     */
    private static final Application.ActivityLifecycleCallbacks ACTIVITY_LIFECYCLE_CALLBACKS
            = new ActivityLifecycleAdapter() {
        public void onActivityStarted(@NonNull Activity activity) {
            try {
                hideStatusBar(activity);
            } catch (Exception ex) {
                Logger.printException(() -> "onActivityStarted failure", ex);
            }
        }
    };

    private static boolean activityLifecycleCallbacksRegistered;

    /**
     * Main activities whose window position is watched once they are started.
     */
    private static final Set<Activity> windowPositionActivities = Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * Callback when an activity is started. The window of the main activity is not created
     * when it is initialized, so its position is watched once it is started.
     */
    private static final Application.ActivityLifecycleCallbacks WINDOW_POSITION_LIFECYCLE_CALLBACKS
            = new ActivityLifecycleAdapter() {
        public void onActivityStarted(@NonNull Activity activity) {
            try {
                if (windowPositionActivities.remove(activity)) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        watchWindowPosition(activity);
                    }
                    if (HIDE_STATUS_BAR_TABLETOP) {
                        tabletopStatusBar = new WeakReference<>(new TabletopStatusBar(activity));
                    }
                }
            } catch (Exception ex) {
                Logger.printException(() -> "onActivityStarted window position failure", ex);
            }
        }
    };

    private static boolean windowPositionLifecycleCallbacksRegistered;

    /**
     * Status bar of the last started main activity, with {@link #HIDE_STATUS_BAR_TABLETOP}.
     * Kept alive by the listeners of its window.
     */
    private static volatile WeakReference<TabletopStatusBar> tabletopStatusBar = new WeakReference<>(null);

    /**
     * If a video is watched in the player that fills the screen in portrait, not in fullscreen.
     * The display cutout inset is then left out, so the video is laid out at the top of the screen
     * instead of below the cutout. It is added back in the miniplayer, in fullscreen and without
     * a video.
     * <p>
     * With {@link Settings#HIDE_STATUS_BAR_AVOID_CUTOUT} the inset is kept while watching,
     * so the video is laid out below the cutout.
     */
    private static volatile boolean isWatchingVideo;

    /**
     * If the Shorts player is open. The top inset is then left out the same as while watching
     * a video, so Shorts fills the screen behind the display cutout, see
     * {@link #setSystemWindowInsetTop(Rect, View)}.
     */
    private static volatile boolean isShortsOpen;

    /**
     * Value of the edge to edge top bar feature flag used by the whole app, or null if not read yet.
     * Kept for the whole session, so what depends on it never changes while the app runs.
     */
    @Nullable
    private static volatile Boolean edgeToEdgeTopBar;

    /**
     * If the pages are not laid out for the edge to edge top bar, see {@link #setEdgeToEdgePages(boolean)}.
     */
    private static volatile boolean edgeToEdgePagesMissing;

    /**
     * Largest top system window inset the main window can have: the part of the status bar that is
     * over the window, or -1 if the window is at the top of the screen or not full screen,
     * see {@link #setWindowInsetsTop(Rect, Rect)}.
     */
    private static volatile int maxWindowInsetTop = -1;

    /**
     * Main activity last initialized, whose window shows the player, see {@link #getPlayerOverlaysInsets(Rect)}.
     */
    private static WeakReference<Activity> mainActivity = new WeakReference<>(null);

    /**
     * Last top inset of the player overlays logged, see {@link #getPlayerOverlaysInsets(Rect)}.
     */
    @Nullable
    private static String lastPlayerOverlaysInsetsLog;

    /**
     * Last system window insets logged, see {@link #setSystemWindowInsetTop(Rect, View)}.
     */
    @Nullable
    private static volatile String lastInsetTopLog;

    /**
     * Height of the status bar background view last logged, see {@link #hideStatusBarBackground(View)}.
     */
    private static int lastStatusBarBackgroundHeight = -1;

    /**
     * Last top inset logged as kept within the status bar over the window, see {@link #limitInsetTop(Rect, String)}.
     */
    @Nullable
    private static volatile String lastLimitedInsetTop;

    /**
     * Changed during patching since this class is also
     * used by {@link NavigationBarPatch}.
     */
    @SuppressWarnings("SameReturnValue")
    private static boolean isPatchIncluded() {
        return false;  // Modified during patching.
    }

    /**
     * @return If the window is drawn behind the system bars, or null if the app did not read
     *         the edge to edge top bar feature flag yet and its value is not known.
     */
    @Nullable
    static Boolean isEdgeToEdgeTopBar() {
        Boolean edgeToEdge = edgeToEdgeTopBar;
        if (edgeToEdge == null && isPatchIncluded() && EDGE_TO_EDGE_TOP_BAR_TURNED_OFF) {
            return false;
        }
        return edgeToEdge;
    }

    /**
     * @return If the window is not drawn behind the system navigation buttons even with the edge
     *         to edge top bar, as found at a previous app start.
     */
    static boolean isWindowAboveNavigationBar() {
        return isPatchIncluded() && WINDOW_ABOVE_NAVIGATION_BAR;
    }

    /**
     * @return If the status bar of the main window is hidden on all pages. It can still be shown,
     *         such as in multi-window.
     */
    static boolean isStatusBarHidden() {
        if (!HIDE_STATUS_BAR || !isPatchIncluded()) {
            return false;
        }
        Activity activity = mainActivity.get();
        return activity != null && !isStatusBarVisible(activity.getWindow().getDecorView());
    }

    /**
     * Injection point.
     * <p>
     * Called before {@link #useEdgeToEdgeTopBar(boolean)} with the feature flag that lays out the Shorts player
     * and the feeds for the edge to edge top bar. Some accounts are given the edge to edge top bar without it.
     * The room for the system navigation buttons is then added twice, which leaves an empty band above the
     * navigation bar (<a href="https://github.com/MorpheApp/morphe-patches/issues/6712">issue 6712</a>).
     */
    public static void setEdgeToEdgePages(boolean enabled) {
        // Only the first read of the edge to edge top bar flag is used.
        if (edgeToEdgeTopBar == null) {
            edgeToEdgePagesMissing = !enabled;
        }
    }

    /**
     * Injection point.
     * <p>
     * The flag draws the window behind the status bar and gives the top bars the status bar inset.
     * It is read by many classes, and on some devices they do not get the same value. The window
     * is then laid out below the status bar while the top bars still make room for it, or the
     * other way around (<a href="https://github.com/MorpheApp/morphe-patches/issues/2969">issue 2969</a>).
     * The first value read is used everywhere, so the app keeps its own value but uses it consistently.
     * <p>
     * With the status bar hidden, the edge to edge layout leaves an empty bar of the height of
     * the status bar above the player, so the flag is turned off and the top bars are laid out
     * with {@link #setSystemWindowInsetTop(Rect, View)}.
     * <p>
     * The flag is also turned off if the window was laid out below the status bar,
     * see {@link #watchWindowPosition(Activity)}, and if the pages are not laid out for it,
     * see {@link #setEdgeToEdgePages(boolean)}.
     */
    public static boolean useEdgeToEdgeTopBar(boolean original) {
        Boolean value = edgeToEdgeTopBar;
        if (value == null) {
            synchronized (HideStatusBarPatch.class) {
                value = edgeToEdgeTopBar;
                if (value == null) {
                    final boolean used = original && !EDGE_TO_EDGE_TOP_BAR_TURNED_OFF && !edgeToEdgePagesMissing;
                    value = used;
                    edgeToEdgeTopBar = value;
                    Logger.printDebug(() -> "Edge to edge top bar: " + used + " (original: " + original
                            + ", hide status bar: " + HIDE_STATUS_BAR
                            + ", hide status bar in tabletop: " + HIDE_STATUS_BAR_TABLETOP
                            + ", window below status bar: " + Settings.WINDOW_BELOW_STATUS_BAR.get()
                            + ", edge to edge pages missing: " + edgeToEdgePagesMissing + ")");
                }
            }
        }
        return value;
    }

    /**
     * Injection point.
     * <p>
     * The status bar color that follows the scrolling top bar only exists with the edge to edge
     * top bar. Without it the status bar view is never set up, and the first scroll of the
     * top bar crashes the app (<a href="https://github.com/MorpheApp/morphe-patches/issues/3805">issue 3805</a>).
     * This flag can be read before the edge to edge top bar flag, which is then turned off later
     * if the status bar is hidden.
     */
    public static boolean useStatusBarScrollColor(boolean original) {
        Boolean edgeToEdge = edgeToEdgeTopBar;
        if (edgeToEdge == null) {
            edgeToEdge = !EDGE_TO_EDGE_TOP_BAR_TURNED_OFF;
        }
        return original && edgeToEdge;
    }

    /**
     * Injection point.
     * <p>
     * Called when the main activity is created.
     */
    public static void initialize(Activity activity) {
        mainActivity = new WeakReference<>(activity);

        // The window position and the tabletop layout are watched once the activity is started,
        // see watchWindowPosition() and TabletopStatusBar.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R || HIDE_STATUS_BAR_TABLETOP) {
            try {
                if (!windowPositionLifecycleCallbacksRegistered) {
                    windowPositionLifecycleCallbacksRegistered = true;
                    activity.getApplication().registerActivityLifecycleCallbacks(WINDOW_POSITION_LIFECYCLE_CALLBACKS);

                    if (HIDE_STATUS_BAR_TABLETOP) {
                        EngagementPanel.getOnTabletopChange().addObserver(open -> updateTabletopStatusBar());
                        PlayerType.getOnChange().addObserver(type -> updateTabletopStatusBar());
                    }
                }
                windowPositionActivities.add(activity);
            } catch (Exception ex) {
                Logger.printException(() -> "initialize window position failure", ex);
            }
        }

        if (!HIDE_STATUS_BAR) {
            return;
        }

        try {
            if (!activityLifecycleCallbacksRegistered) {
                activityLifecycleCallbacksRegistered = true;
                activity.getApplication().registerActivityLifecycleCallbacks(ACTIVITY_LIFECYCLE_CALLBACKS);

                PlayerType.getOnChange().addObserver((PlayerType type) -> {
                    final boolean watchingVideo = type == PlayerType.WATCH_WHILE_MAXIMIZED;
                    if (watchingVideo != isWatchingVideo) {
                        isWatchingVideo = watchingVideo;
                        applyInsetsAgain();
                    }
                });
                ShortsPlayerState.getOnChange().addObserver((Boolean open) -> {
                    if (open != isShortsOpen) {
                        isShortsOpen = open;
                        applyInsetsAgain();
                    }
                });
            }
            hideStatusBar(activity);
        } catch (Exception ex) {
            Logger.printException(() -> "initialize failure", ex);
        }
    }

    /**
     * The top inset depends on the player, so it is applied again
     * when the player or Shorts fills the screen or leaves it.
     */
    private static void applyInsetsAgain() {
        for (Activity hiddenStatusBarActivity : activities) {
            hiddenStatusBarActivity.getWindow().getDecorView().requestApplyInsets();
        }
    }

    /**
     * Some devices keep the window out of the status bar area, for example Samsung devices with
     * the app not allowed to use the camera cutout area. The edge to edge top bar still makes room
     * for the status bar above the top bars, which is then drawn as a second status bar below
     * the real one and covers the top bars (<a href="https://github.com/MorpheApp/morphe-patches/issues/2969">issue 2969</a>).
     * <p>
     * The flag is read before the window is laid out, so the position is saved and the flag is
     * turned off from the next app start. Only the full screen window in portrait with the status bar
     * shown is checked, where the status bar is above the window. 21.49+ has no flag, and the top
     * inset of the views is kept within the part of the status bar over the window instead,
     * see {@link #setWindowInsetsTop(Rect, Rect)}.
     * <p>
     * The same way, a window drawn edge to edge, or by Android 15 and later, is expected to end behind
     * the system navigation buttons, which the navigation bar covering them relies on. Some devices and Android versions
     * keep it above them, and the room for them is then added twice, see
     * {@link NavigationBarPatch#useTranslucentNavigationBar(boolean)}. The bottom of the window is
     * saved, and the flags of the translucent navigation bar are turned off from the next app start.
     */
    @RequiresApi(api = Build.VERSION_CODES.R)
    private static void watchWindowPosition(Activity activity) {
        View decorView = activity.getWindow().getDecorView();
        // Width, height and status bar visibility of the window last checked,
        // so the position is only read when they change.
        int[] lastSize = {-1, -1, -1};
        int[] location = new int[2];

        decorView.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            try {
                WindowInsets insets = decorView.getRootWindowInsets();
                if (insets == null) {
                    return;
                }

                final int width = decorView.getWidth();
                final int height = decorView.getHeight();
                final boolean statusBarVisible = insets.isVisible(WindowInsets.Type.statusBars());
                final int statusBar = statusBarVisible ? 1 : 0;
                if ((width == lastSize[0] && height == lastSize[1] && statusBar == lastSize[2])
                        || width == 0 || height == 0) {
                    return;
                }
                lastSize[0] = width;
                lastSize[1] = height;
                lastSize[2] = statusBar;

                decorView.getLocationOnScreen(location);
                final int windowTop = location[1];

                // The status bar of the display, also while it is hidden.
                final int statusBarBottom = activity.getWindowManager().getMaximumWindowMetrics()
                        .getWindowInsets().getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top;
                // Only the full screen window, the system lays out the others itself.
                // The caption bar of a desktop window is also part of the top inset.
                final int maxInsetTop = windowTop > 0 && !activity.isInMultiWindowMode()
                        && !activity.isInPictureInPictureMode()
                        ? Math.max(statusBarBottom - windowTop,
                        insets.getInsets(WindowInsets.Type.captionBar()).top)
                        : -1;
                if (maxInsetTop != maxWindowInsetTop) {
                    Logger.printDebug(() -> "Largest window inset top: " + maxInsetTop
                            + " (window top: " + windowTop + ", status bar bottom: " + statusBarBottom + ")");
                    maxWindowInsetTop = maxInsetTop;
                    // The insets were already handed to the views.
                    decorView.requestApplyInsets();
                }

                // The keyboard can resize the window on some devices.
                if (insets.isVisible(WindowInsets.Type.ime())
                        || activity.isInMultiWindowMode() || activity.isInPictureInPictureMode()
                        || activity.getResources().getConfiguration().orientation
                        != Configuration.ORIENTATION_PORTRAIT) {
                    return;
                }
                final int windowBottom = windowTop + height;
                final int displayHeight = activity.getWindowManager().getMaximumWindowMetrics().getBounds().height();
                DisplayCutout cutout = insets.getDisplayCutout();
                Logger.printDebug(() -> "Window top: " + windowTop + " bottom: " + windowBottom
                        + " display height: " + displayHeight
                        + " status bar inset: " + insets.getInsets(WindowInsets.Type.statusBars()).top
                        + " stable: " + insets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top
                        + " cutout: " + insets.getInsets(WindowInsets.Type.displayCutout()).top
                        + " cutout safe inset: " + (cutout == null ? 0 : cutout.getSafeInsetTop())
                        + " system bars stable: " + insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars()).top
                        + " navigation bar inset: " + insets.getInsets(WindowInsets.Type.navigationBars()).bottom);

                // Without the edge to edge top bar the app itself can lay the window out below
                // the status bar (it uses the default display cutout mode on Android 14 and lower)
                // and above the system navigation buttons, so only a window that was drawn edge to edge
                // tells that the device keeps it there. Otherwise, the flags would stay off for good
                // after one app start without them.
                final boolean edgeToEdge = Boolean.TRUE.equals(edgeToEdgeTopBar);

                // With the status bar hidden, the window can be laid out below the display cutout instead.
                if (statusBarVisible) {
                    final boolean belowStatusBar = windowTop > 0;
                    if ((!belowStatusBar || edgeToEdge)
                            && belowStatusBar != Settings.WINDOW_BELOW_STATUS_BAR.get()) {
                        Logger.printDebug(() -> "Window below status bar: " + belowStatusBar
                                + ", applied from the next app start");
                        Settings.WINDOW_BELOW_STATUS_BAR.save(belowStatusBar);
                    }
                }

                // Only with the system navigation buttons at the bottom of the screen. The navigation bar
                // covering them can change how the window is laid out, so only a window laid out with it
                // tells that the device keeps the window above them. On Android 15 and later the navigation
                // bar covers them also without the edge to edge top bar, such as with the status bar hidden.
                if ((edgeToEdge || NavigationBarPatch.isNavigationBarCoveringSystemButtons())
                        && insets.isVisible(WindowInsets.Type.navigationBars())
                        && insets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom > 0) {
                    final boolean aboveNavigationBar = windowBottom < displayHeight;
                    if ((!aboveNavigationBar || NavigationBarPatch.isNavigationBarCoveringSystemButtons())
                            && aboveNavigationBar != Settings.WINDOW_ABOVE_NAVIGATION_BAR.get()) {
                        Logger.printDebug(() -> "Window above navigation bar: " + aboveNavigationBar
                                + ", applied from the next app start");
                        Settings.WINDOW_ABOVE_NAVIGATION_BAR.save(aboveNavigationBar);
                    }
                }
            } catch (Exception ex) {
                Logger.printException(() -> "watchWindowPosition failure", ex);
            }
        });
    }

    private static void updateTabletopStatusBar() {
        TabletopStatusBar statusBar = tabletopStatusBar.get();
        if (statusBar != null) {
            statusBar.postUpdate();
        }
    }

    /**
     * @return The tabletop status bar of the main activity if it is hidden now, or null.
     */
    @Nullable
    private static TabletopStatusBar getHiddenTabletopStatusBar() {
        if (!HIDE_STATUS_BAR_TABLETOP) {
            return null;
        }
        TabletopStatusBar statusBar = tabletopStatusBar.get();
        return statusBar != null && statusBar.hidden ? statusBar : null;
    }

    /**
     * Hides the status bar of the main activity while the player fills the screen in the tabletop
     * layout of a foldable device, with the video on the upper half and the controls on the lower half.
     * The layout is found by its engagement panel, which is also shown when the device is not
     * folded but the app is told it is, so it follows what is shown and not the hinge angle.
     * <p>
     * The edge to edge top bar is turned off for the whole session (see
     * {@link #EDGE_TO_EDGE_TOP_BAR_TURNED_OFF}), so only the status bar is changed here.
     */
    private static final class TabletopStatusBar {
        private final Activity activity;
        private final Window window;
        private final View decorView;

        /**
         * Status bar background views hidden while the status bar is hidden,
         * with the visibility to restore.
         */
        private final Map<View, Integer> hiddenBackgrounds = new WeakHashMap<>();

        private volatile boolean hidden;

        /**
         * System bars behavior before the status bar was hidden, restored when it is shown again.
         */
        private int systemBarsBehavior;

        private TabletopStatusBar(Activity activity) {
            this.activity = activity;
            window = activity.getWindow();
            decorView = window.getDecorView();

            // The app shows the status bar again after some dialogs, and showing it can fail during
            // a posture change, so the state is checked again whenever the window is laid out.
            decorView.getViewTreeObserver().addOnGlobalLayoutListener(this::update);
            postUpdate();
        }

        /**
         * The engagement panel and player type change before the app shows the new layout.
         */
        private void postUpdate() {
            decorView.post(this::update);
        }

        private boolean isTabletopPlayer() {
            return PlayerType.getCurrent() == PlayerType.WATCH_WHILE_MAXIMIZED
                    && EngagementPanel.isTabletopOpen()
                    && !activity.isInPictureInPictureMode()
                    && !activity.isInMultiWindowMode();
        }

        /**
         * @return If the app hides the status bar itself, in fullscreen and picture in picture.
         */
        private boolean isStatusBarHiddenByApp() {
            PlayerType type = PlayerType.getCurrent();
            return type == PlayerType.WATCH_WHILE_FULLSCREEN
                    || type == PlayerType.WATCH_WHILE_SLIDING_MAXIMIZED_FULLSCREEN
                    || type == PlayerType.VIRTUAL_REALITY_FULLSCREEN
                    || type == PlayerType.WATCH_WHILE_PICTURE_IN_PICTURE
                    || activity.isInPictureInPictureMode();
        }

        private void update() {
            // A newer main activity replaced this one.
            if (tabletopStatusBar.get() != this) {
                return;
            }

            try {
                if (isTabletopPlayer()) {
                    if (!hidden) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            WindowInsetsController controller = window.getInsetsController();
                            if (controller == null) {
                                return;
                            }
                            systemBarsBehavior = controller.getSystemBarsBehavior();
                        }
                        hidden = true;
                        Logger.printDebug(() -> "Tabletop status bar hidden");
                        hideStatusBar(window, decorView);
                        decorView.requestApplyInsets();
                    } else if (isStatusBarVisible(decorView)) {
                        hideStatusBar(window, decorView);
                    }
                } else if (hidden) {
                    // Stays hidden until the status bar is shown, so it is tried again.
                    if (!isStatusBarHiddenByApp() && !showStatusBar()) {
                        return;
                    }
                    for (Map.Entry<View, Integer> entry : hiddenBackgrounds.entrySet()) {
                        View view = entry.getKey();
                        if (view.getVisibility() == View.INVISIBLE) {
                            view.setVisibility(entry.getValue());
                        }
                    }
                    hiddenBackgrounds.clear();
                    hidden = false;
                    Logger.printDebug(() -> "Tabletop status bar shown, player: " + PlayerType.getCurrent());
                    decorView.requestApplyInsets();
                }
            } catch (Exception ex) {
                Logger.printException(() -> "TabletopStatusBar update failure", ex);
            }
        }

        /**
         * @return If the status bar is shown, or false if the window has no insets controller yet.
         */
        private boolean showStatusBar() {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowInsetsController controller = window.getInsetsController();
                if (controller == null) {
                    return false;
                }
                controller.setSystemBarsBehavior(systemBarsBehavior);
                controller.show(WindowInsets.Type.statusBars());
                return true;
            }
            decorView.setSystemUiVisibility(decorView.getSystemUiVisibility()
                    & ~(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY));
            return true;
        }

        private boolean isInWindow(View view) {
            return view.getRootView() == decorView;
        }

        private void hideBackground(View view) {
            if (isInWindow(view)) {
                hiddenBackgrounds.putIfAbsent(view, view.getVisibility());
                view.setVisibility(View.INVISIBLE);
            }
        }
    }

    private static void hideStatusBar(Activity activity) {
        if (!activities.add(activity)) {
            return;
        }

        Window window = activity.getWindow();
        hideStatusBar(window);
        addDisplayCutoutInset(window);
    }

    /**
     * Injection point.
     * <p>
     * Called when a Morphe settings submenu is shown, which is a dialog with its own window.
     * The submenu toolbar is laid out below the display cutout by the submenu itself.
     */
    public static void hideStatusBar(Dialog dialog) {
        if (!HIDE_STATUS_BAR) {
            return;
        }

        try {
            Window window = dialog.getWindow();
            if (window != null) {
                hideStatusBar(window);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "hideStatusBar failure", ex);
        }
    }

    /**
     * Injection point.
     * <p>
     * Called before the dialog with the live chat input field is shown. On Android 16+ the app moves the field
     * above the keyboard with the insets of the window. The window wraps its content, and Android measures such
     * a window without the height of the status bar, also when the status bar is hidden. The window is then too
     * short for the screen, and the field ends behind the keyboard by the height of the status bar
     * (<a href="https://github.com/MorpheApp/morphe-patches/issues/7320">issue 7320</a>).
     * The content already fills the window, so the window can fill the screen. The window then also controls
     * the status bar, so the status bar must be hidden in it.
     */
    public static void setLiveChatInputLayout(Dialog dialog) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA
                || (!HIDE_STATUS_BAR && getHiddenTabletopStatusBar() == null)) {
            return;
        }

        try {
            Window window = dialog.getWindow();
            if (window != null) {
                window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
                hideStatusBar(window);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setLiveChatInputLayout failure", ex);
        }
    }

    /**
     * The app shows the status bar again after fullscreen and some dialogs,
     * so it is hidden again whenever the window is laid out with it visible.
     * A swipe from the top edge still shows it for a moment.
     */
    private static void hideStatusBar(Window window) {
        View decorView = window.getDecorView();

        hideStatusBar(window, decorView);
        decorView.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            if (isStatusBarVisible(decorView)) {
                hideStatusBar(window, decorView);
            }
        });
    }

    /**
     * Injection point.
     * <p>
     * The status bar background view is sized with the stable status bar inset,
     * so when the status bar is hidden it covers the search bar and channel page top bar.
     * <p>
     * The first height is read from the stable insets of the window before its position is known,
     * see {@link #watchWindowPosition(Activity)}, so on a window kept below the status bar it still
     * has the height of the whole status bar and draws an empty bar above the top bars
     * (<a href="https://github.com/MorpheApp/morphe-patches/issues/2969">issue 2969</a>).
     * The height is kept within the part of the status bar over the window.
     * <p>
     * 21.49+ always uses the edge to edge top bar, and the header of some pages, such as a playlist, scrolls
     * behind the status bar and is covered there only by this view. The top bars are laid out below the display
     * cutout when the status bar is hidden, so the view is then drawn down to the cutout instead of being hidden,
     * otherwise the header shows above the top bar (<a href="https://github.com/MorpheApp/morphe-patches/issues/6766">issue 6766</a>).
     * The app keeps setting the height of the view, so its drawing is clipped instead.
     */
    public static void hideStatusBarBackground(View view) {
        final int height = view.getHeight();
        final int maxInsetTop = maxWindowInsetTop;
        if (height != lastStatusBarBackgroundHeight) {
            lastStatusBarBackgroundHeight = height;
            Logger.printDebug(() -> "Status bar background height: " + height
                    + " (largest window inset top: " + maxInsetTop + ")");
        }

        ViewGroup.LayoutParams params = view.getLayoutParams();
        if (maxInsetTop >= 0 && params != null && params.height > maxInsetTop) {
            Logger.printDebug(() -> "Status bar background height limited: " + params.height + " -> " + maxInsetTop);
            params.height = maxInsetTop;
            view.setLayoutParams(params);
        }

        if (HIDE_STATUS_BAR) {
            WindowInsets insets = VersionCheckPatch.IS_21_49_OR_GREATER ? view.getRootWindowInsets() : null;
            final int cutoutInsetTop = insets == null ? 0 : getDisplayCutoutInsetTop(insets);
            if (cutoutInsetTop > 0) {
                view.setClipBounds(new Rect(0, 0, Integer.MAX_VALUE, cutoutInsetTop));
            } else {
                view.setVisibility(View.INVISIBLE);
            }
            return;
        }

        TabletopStatusBar tabletop = getHiddenTabletopStatusBar();
        if (tabletop != null) {
            tabletop.hideBackground(view);
        }
    }

    /**
     * Injection point.
     * <p>
     * Without the edge to edge top bar, the app lays out the top bars with the system window insets
     * of a stable layout, which keep the height of the status bar when it is hidden and leave
     * an empty bar above the top bars.
     * The top inset is replaced by the inset of a display cutout at the top, so the top bars
     * are still laid out below a front camera hole, the same as with the status bar inset.
     * <p>
     * While watching a video or Shorts the top inset is removed, so the player fills the screen behind
     * the cutout. With {@link Settings#HIDE_STATUS_BAR_AVOID_CUTOUT} it is kept, so the top bars
     * stay aligned with the player below the cutout. The status bar hidden in the tabletop layout
     * is only hidden while watching a video.
     */
    public static void setSystemWindowInsetTop(Rect systemWindowInsets, @Nullable View view) {
        if (view == null) {
            return;
        }

        final boolean watchingVideo;
        if (HIDE_STATUS_BAR) {
            watchingVideo = isWatchingVideo || isShortsOpen;
        } else {
            TabletopStatusBar tabletop = getHiddenTabletopStatusBar();
            if (tabletop == null || !tabletop.isInWindow(view)) {
                return;
            }
            watchingVideo = true;
        }

        try {
            View decorView = view.getRootView();
            WindowInsets insets = decorView.getRootWindowInsets();
            if (insets == null) {
                return;
            }
            final int insetTop = systemWindowInsets.top;
            final boolean statusBarVisible = isStatusBarVisible(decorView);
            if (!statusBarVisible) {
                systemWindowInsets.top = watchingVideo && !AVOID_CUTOUT
                        ? 0 : getDisplayCutoutInsetTop(insets);
            }

            String insetTopLog = "System window inset top: " + insetTop + " -> " + systemWindowInsets.top
                    + ", status bar visible: " + statusBarVisible + ", watching: " + watchingVideo
                    + ", player type: " + PlayerType.getCurrent()
                    + ", display cutout top: " + getDisplayCutoutInsetTop(insets)
                    + ", stable inset top: " + insets.getStableInsetTop();
            if (!insetTopLog.equals(lastInsetTopLog)) {
                lastInsetTopLog = insetTopLog;
                Logger.printDebug(() -> insetTopLog);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setSystemWindowInsetTop failure", ex);
        }
    }

    /**
     * Injection point.
     * <p>
     * In fullscreen and in multi-window the player overlays make room for the display cutout, for
     * the stable insets and with 21.25+ for the system window insets. The stable insets keep the height
     * of the status bar also when it is hidden, and on some devices so do the system window insets.
     * The overlays can also keep the insets read before the screen was rotated to landscape,
     * with the display cutout still at the top. The top bar of the overlays is then laid out below
     * an empty bar (<a href="https://github.com/MorpheApp/morphe-patches/issues/6508">issue 6508</a>).
     * While the status bar is hidden, the top inset is kept within the display cutout at the top
     * of the window, so the overlays still make room for a front camera hole.
     * The status bar can still be shown, such as in multi-window, and then nothing is changed.
     */
    public static Rect getPlayerOverlaysInsets(Rect insets) {
        Rect overlaysInsets = insets;
        if (insets.top != 0 && (HIDE_STATUS_BAR || getHiddenTabletopStatusBar() != null)) {
            try {
                Activity activity = mainActivity.get();
                View decorView = activity == null ? null : activity.getWindow().getDecorView();
                WindowInsets windowInsets = decorView == null ? null : decorView.getRootWindowInsets();
                if (windowInsets != null && !isStatusBarVisible(decorView)) {
                    final int maxInsetTop = getDisplayCutoutInsetTop(windowInsets);
                    if (insets.top > maxInsetTop) {
                        overlaysInsets = new Rect(insets);
                        overlaysInsets.top = maxInsetTop;
                    }
                }
            } catch (Exception ex) {
                Logger.printException(() -> "getPlayerOverlaysInsets failure", ex);
            }
        }

        if (insets.top != 0 || HIDE_STATUS_BAR || HIDE_STATUS_BAR_TABLETOP) {
            // The insets of the window when the overlays are laid out, to compare them with
            // the insets the overlays use, which can be read before the screen was rotated.
            String windowInsetsLog = "none";
            try {
                Activity activity = mainActivity.get();
                View decorView = activity == null ? null : activity.getWindow().getDecorView();
                WindowInsets windowInsets = decorView == null ? null : decorView.getRootWindowInsets();
                if (windowInsets != null) {
                    windowInsetsLog = "display cutout top: " + getDisplayCutoutInsetTop(windowInsets)
                            + ", stable inset top: " + windowInsets.getStableInsetTop()
                            + ", status bar visible: " + isStatusBarVisible(decorView)
                            + ", landscape: " + (activity.getResources().getConfiguration().orientation
                            == Configuration.ORIENTATION_LANDSCAPE);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "getPlayerOverlaysInsets window insets failure", ex);
            }

            String insetsLog = "Player overlays insets: " + insets + " -> top " + overlaysInsets.top
                    + ", player type: " + PlayerType.getCurrent() + ", window: " + windowInsetsLog;
            if (!insetsLog.equals(lastPlayerOverlaysInsetsLog)) {
                lastPlayerOverlaysInsetsLog = insetsLog;
                Logger.printDebug(() -> insetsLog);
            }
        }
        return overlaysInsets;
    }

    /**
     * Injection point. 20.51 - 21.48.
     * <p>
     * Without the edge to edge top bar, the layout of the window consumes the window insets,
     * so the views of the player are not given new insets. The player overlays keep the insets
     * read when the player was created, such as the insets of portrait in fullscreen landscape,
     * and the top bar of the overlays is laid out below an empty bar
     * (<a href="https://github.com/MorpheApp/morphe-patches/issues/6508">issue 6508</a>).
     * The overlays then use the insets the layout of the window sends on every change,
     * the same as 20.26 does without the edge to edge top bar.
     *
     * @param insets             The insets the views of the player are given.
     * @param windowLayoutInsets The insets the layout of the window sends.
     * @return The insets the player overlays use.
     */
    public static Object getPlayerOverlaysInsetsSource(Object insets, @Nullable Object windowLayoutInsets) {
        final boolean useWindowLayoutInsets = EDGE_TO_EDGE_TOP_BAR_TURNED_OFF && windowLayoutInsets != null;
        Logger.printDebug(() -> "Player overlays insets source: "
                + (useWindowLayoutInsets ? "window layout" : "player views")
                + " (player views: " + (insets == null ? null : insets.getClass().getName())
                + ", window layout: " + (windowLayoutInsets == null ? null : windowLayoutInsets.getClass().getName())
                + ", edge to edge top bar: " + isEdgeToEdgeTopBar() + ")");
        return useWindowLayoutInsets ? windowLayoutInsets : insets;
    }

    /**
     * Injection point.
     * <p>
     * Without the edge to edge top bar, Shorts pads its player with the top inset of the window
     * from {@link #setSystemWindowInsetTop(Rect, View)}. The window is already laid out below
     * that inset, so with the status bar hidden the top padding is left out. Otherwise, with
     * {@link Settings#HIDE_STATUS_BAR_AVOID_CUTOUT}, the Shorts player is laid out below
     * the display cutout twice.
     */
    public static void setShortsPlayerPadding(View view, int left, int top, int right, int bottom) {
        view.setPadding(left, HIDE_STATUS_BAR ? 0 : top, right, bottom);
    }

    /**
     * Injection point.
     * <p>
     * 21.49+ always uses the edge to edge top bar, which gives the top bars the top inset of the window.
     * Some devices keep the window below the status bar but still give it the status bar inset, and
     * the top bars then make room for a status bar that is not over the window, leaving an empty bar
     * above them (<a href="https://github.com/MorpheApp/morphe-patches/issues/2969">issue 2969</a>).
     * The top inset is kept within the part of the status bar over the window,
     * see {@link #watchWindowPosition(Activity)}.
     */
    public static void setWindowInsetsTop(Rect systemWindowInsets, Rect stableInsets) {
        limitInsetTop(systemWindowInsets, "system window");
        limitInsetTop(stableInsets, "stable");
    }

    /**
     * Injection point.
     * <p>
     * The top bars also make room for the display cutout, and on some devices the cutout of a window
     * kept below the status bar still reaches into the window, the same as the insets of
     * {@link #setWindowInsetsTop(Rect, Rect)}. The cutout can't be lower than the status bar,
     * so its top is kept within the part of the status bar over the window.
     */
    public static void setDisplayCutoutInsetTop(@Nullable Rect safeInsets) {
        if (safeInsets != null) {
            limitInsetTop(safeInsets, "display cutout");
        }
    }

    private static void limitInsetTop(Rect insets, String name) {
        final int maxInsetTop = maxWindowInsetTop;
        if (maxInsetTop >= 0 && insets.top > maxInsetTop) {
            String limited = name + " inset top limited: " + insets.top + " -> " + maxInsetTop;
            if (!limited.equals(lastLimitedInsetTop)) {
                lastLimitedInsetTop = limited;
                Logger.printDebug(() -> limited);
            }
            insets.top = maxInsetTop;
        }
    }

    /**
     * Injection point.
     * <p>
     * The player is laid out below the top stable inset. Without the edge to edge top bar, the watch page
     * is already laid out below the status bar with a top margin, but 21.29 and older targets still give
     * the player the stable insets of the whole window, which keep the height of the status bar also when
     * it is hidden. The player is then laid out below the status bar twice, or below an empty bar with
     * the status bar hidden. Newer targets read the insets of the watch layout, which gets none because
     * the main view consumes them, but they start with the insets of the whole window if it already has them.
     * <p>
     * With {@link Settings#HIDE_STATUS_BAR_AVOID_CUTOUT} the top inset is kept while watching a video,
     * so the player stays below the display cutout. It is still removed when the window is already laid
     * out below the status bar, to not add the room for the cutout twice.
     */
    public static Rect getPlayerStableInsets(Rect insets) {
        if (insets.top != 0 && Boolean.FALSE.equals(edgeToEdgeTopBar)) {
            if (AVOID_CUTOUT && (isWatchingVideo || getHiddenTabletopStatusBar() != null)
                    && !Settings.WINDOW_BELOW_STATUS_BAR.get()) {
                return insets;
            }
            Rect playerInsets = new Rect(insets);
            playerInsets.top = 0;
            return playerInsets;
        }
        return insets;
    }

    /**
     * Injection point.
     * <p>
     * With the edge to edge top bar, the views laid out with the window insets are laid out again
     * every time the system UI visibility is applied. Without it, they are laid out again only when
     * the window insets change, which they don't with the status bar hidden. After the player leaves
     * fullscreen, the player overlays then keep the padding computed while the player was still in
     * fullscreen, which moves their top buttons down by the height of the display cutout
     * (<a href="https://github.com/MorpheApp/morphe-patches/issues/5885">issue 5885</a>).
     *
     * @return If the views are told to lay out again, the same as with the edge to edge top bar.
     */
    public static boolean notifySystemUiChanged() {
        return HIDE_STATUS_BAR || HIDE_STATUS_BAR_TABLETOP;
    }

    private static int getDisplayCutoutInsetTop(WindowInsets insets) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return insets.getInsets(WindowInsets.Type.displayCutout()).top;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            DisplayCutout cutout = insets.getDisplayCutout();
            return cutout == null ? 0 : cutout.getSafeInsetTop();
        }
        // Display cutouts have no API before Android 9.
        return 0;
    }

    /**
     * The top bars are laid out below the status bar using its inset, which is empty when the status bar
     * is hidden, so the top bars are covered by a display cutout at the top, such as a front camera hole.
     * The hidden status bar inset is replaced by the inset of the display cutout, so the top bars
     * are laid out below the cutout. Display cutouts not at the top, such as in landscape, have no top inset.
     * Display cutouts have no API before Android 9.
     */
    private static void addDisplayCutoutInset(Window window) {
        View content = window.findViewById(android.R.id.content);
        if (content == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return;
        }

        content.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Insets cutout = insets.getInsets(WindowInsets.Type.displayCutout());
                Insets statusBars = insets.getInsets(WindowInsets.Type.statusBars());
                if (!insets.isVisible(WindowInsets.Type.statusBars()) && cutout.top > statusBars.top) {
                    insets = new WindowInsets.Builder(insets)
                            .setInsets(WindowInsets.Type.statusBars(),
                                    Insets.of(statusBars.left, cutout.top, statusBars.right, statusBars.bottom))
                            .build();
                }
            } else {
                // The status bar is a part of the system window insets, which have no top inset when it's hidden.
                DisplayCutout cutout = insets.getDisplayCutout();
                if (cutout != null && cutout.getSafeInsetTop() > insets.getSystemWindowInsetTop()) {
                    insets = insets.replaceSystemWindowInsets(insets.getSystemWindowInsetLeft(),
                            cutout.getSafeInsetTop(), insets.getSystemWindowInsetRight(),
                            insets.getSystemWindowInsetBottom());
                }
            }
            return view.onApplyWindowInsets(insets);
        });
    }

    private static boolean isStatusBarVisible(View decorView) {
        WindowInsets insets = decorView.getRootWindowInsets();
        if (insets == null) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return insets.isVisible(WindowInsets.Type.statusBars());
        }
        return (decorView.getSystemUiVisibility() & View.SYSTEM_UI_FLAG_FULLSCREEN) == 0;
    }

    private static void hideStatusBar(Window window, View decorView) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                controller.hide(WindowInsets.Type.statusBars());
            }
            return;
        }
        decorView.setSystemUiVisibility(decorView.getSystemUiVisibility()
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }
}
