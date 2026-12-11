/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4978
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.reddit.screen.dialog.ModalBackdropView;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.reddit.settings.RedditActivityHook;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.ViewDirection;

@SuppressWarnings("unused")
public final class PostSidePanelPatch {

    public enum PanelWidth {
        ONE_THIRD(1f / 3),
        TWO_THIRDS(2f / 3);

        /**
         * Fraction of the feed width.
         */
        final float fraction;

        PanelWidth(float fraction) {
            this.fraction = fraction;
        }
    }

    public enum FeedDim {
        OFF(0f),
        LIGHT(0.38f),
        MEDIUM(0.55f),
        STRONG(0.72f);

        /**
         * Alpha of the backdrop over the feed.
         */
        final float alpha;

        FeedDim(float alpha) {
            this.alpha = alpha;
        }
    }

    private enum Presentation {
        FULL_SCREEN,
        PANEL,
        SHEET
    }

    /**
     * Window width needed to show a post in a panel.
     */
    private static final int MIN_WINDOW_WIDTH_DP = 840;

    /**
     * Width of the navigation rail next to the feed.
     */
    private static final int NAVIGATION_RAIL_WIDTH_DP = 96;

    /**
     * Minimum width of the panel and of the feed next to it when dragging.
     * Both panel width choices are always within these limits.
     */
    private static final int MIN_DRAGGED_WIDTH_DP = 240;

    /**
     * Width of the touch area of the resize handle.
     */
    private static final int HANDLE_WIDTH_DP = 24;

    /**
     * Height of the touch area of the resize handle.
     */
    private static final int HANDLE_HEIGHT_DP = 96;

    /**
     * Horizontal inset of the visible handle pill within its touch area.
     */
    private static final int HANDLE_INSET_HORIZONTAL_DP = 10;

    /**
     * Vertical inset of the visible handle pill within its touch area.
     */
    private static final int HANDLE_INSET_VERTICAL_DP = 28;

    /**
     * Alpha of the visible handle pill, from 0 to 255.
     */
    static final int HANDLE_ALPHA = 115;

    /**
     * Gap between the status bar and the top of the bottom sheet.
     */
    private static final int SHEET_TOP_GAP_DP = 40;

    /**
     * Corner radius of the top of the bottom sheet.
     */
    private static final int SHEET_CORNER_RADIUS_DP = 32;

    private static final long SLIDE_IN_DURATION_MS = 250;

    private static final int MODAL_CONTAINER_ID = ResourceUtils.getIdIdentifier("screen_modal_container");

    private static final int MODAL_BOTTOM_SHEET_LAYOUT_ID =
            ResourceUtils.getIdIdentifier("screen_modal_bottomsheet_layout");

    /**
     * Before Android 11, the androidx insets dispatch that Reddit uses calls the
     * listener saved in this tag instead of the listener set on the view.
     */
    private static final int ON_APPLY_WINDOW_LISTENER_TAG_ID =
            ResourceUtils.getIdIdentifier("tag_on_apply_window_listener");

    /**
     * Screens of this patch and how each is presented. Reddit asks a screen for its presentation
     * many times, so the first answer is kept for the lifetime of the screen.
     */
    private static final Map<Object, Presentation> screenPresentations = new WeakHashMap<>();

    /**
     * Views of the screens shown in a panel or bottom sheet, and their presentation.
     */
    private static final Map<View, Presentation> panelViews = new WeakHashMap<>();

    /**
     * Profile screens opened from the top bar profile button.
     */
    private static final Map<Object, Boolean> profileButtonScreens = new WeakHashMap<>();

    /**
     * View of the profile shown in a panel or bottom sheet.
     */
    @Nullable
    private static WeakReference<View> profilePanelView;

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    private static Presentation getPresentation(Object screen) {
        final boolean sidePanel = Settings.POST_SIDE_PANEL.get();
        final boolean bottomSheet = Settings.POST_BOTTOM_SHEET.get();
        if (!sidePanel && !bottomSheet) {
            return Presentation.FULL_SCREEN;
        }

        synchronized (screenPresentations) {
            Presentation presentation = screenPresentations.get(screen);
            if (presentation == null) {
                if (sidePanel && Utils.isTablet() && Utils.getContext().getResources()
                        .getConfiguration().screenWidthDp >= MIN_WINDOW_WIDTH_DP) {
                    presentation = Presentation.PANEL;
                } else if (bottomSheet) {
                    presentation = Presentation.SHEET;
                } else {
                    presentation = Presentation.FULL_SCREEN;
                }
                screenPresentations.put(screen, presentation);
            }
            return presentation;
        }
    }

    /**
     * Injection point.
     *
     * @return If the post screen is shown in a panel or a bottom sheet instead of full screen.
     */
    public static boolean usePanel(Object postScreen) {
        try {
            return getPresentation(postScreen) != Presentation.FULL_SCREEN;
        } catch (Exception ex) {
            Logger.printException(() -> "usePanel failure", ex);
            return false;
        }
    }

    /**
     * Injection point.
     *
     * @return If the post screen is shown in a bottom sheet instead of full screen.
     */
    public static boolean useSheet(Object postScreen) {
        try {
            return getPresentation(postScreen) == Presentation.SHEET;
        } catch (Exception ex) {
            Logger.printException(() -> "useSheet failure", ex);
            return false;
        }
    }

    /**
     * Marks a profile screen opened from the top bar profile button of "Hide navigation buttons".
     */
    public static void setOpenedFromProfileButton(Object profileScreen) {
        synchronized (profileButtonScreens) {
            profileButtonScreens.put(profileScreen, Boolean.TRUE);
        }
    }

    private static boolean isOpenedFromProfileButton(Object screen) {
        synchronized (profileButtonScreens) {
            return Boolean.TRUE.equals(profileButtonScreens.get(screen));
        }
    }

    /**
     * Injection point.
     *
     * @return If the profile screen is shown in a panel or a bottom sheet instead of full screen.
     */
    public static boolean useProfilePanel(Object profileScreen) {
        try {
            return isOpenedFromProfileButton(profileScreen) && usePanel(profileScreen);
        } catch (Exception ex) {
            Logger.printException(() -> "useProfilePanel failure", ex);
            return false;
        }
    }

    /**
     * @return Presentation of a panel or bottom sheet that is still shown, or full screen if none is.
     */
    private static Presentation getShownPanelPresentation() {
        synchronized (panelViews) {
            // The views of closed screens can remain until they are garbage collected.
            for (Map.Entry<View, Presentation> entry : panelViews.entrySet()) {
                if (entry.getKey().isAttachedToWindow()) {
                    return entry.getValue();
                }
            }
        }
        return Presentation.FULL_SCREEN;
    }

    /**
     * @return View of a post panel or bottom sheet that is still shown, or null if none is.
     */
    @Nullable
    private static View getShownPostPanelView() {
        WeakReference<View> profileRef = profilePanelView;
        View profileView = profileRef == null ? null : profileRef.get();
        synchronized (panelViews) {
            for (View view : panelViews.keySet()) {
                if (view != profileView && view.isAttachedToWindow()) {
                    return view;
                }
            }
        }
        return null;
    }

    /**
     * Injection point.
     *
     * @return If the comment editor is shown in a panel or a bottom sheet, because a post or
     *         profile is shown in one. Otherwise, the editor opens behind it.
     */
    public static boolean useComposerPanel(Object composerScreen) {
        try {
            if (!Settings.POST_SIDE_PANEL.get() && !Settings.POST_BOTTOM_SHEET.get()) {
                return false;
            }

            synchronized (screenPresentations) {
                Presentation presentation = screenPresentations.get(composerScreen);
                if (presentation == null) {
                    presentation = getShownPanelPresentation();
                    screenPresentations.put(composerScreen, presentation);
                }
                return presentation != Presentation.FULL_SCREEN;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "useComposerPanel failure", ex);
            return false;
        }
    }

    /**
     * Injection point.
     *
     * @return If the screen is pushed as the main screen. False while the profile panel is shown,
     *         so the screen opens on top of it. A post panel or bottom sheet is closed first,
     *         otherwise the screen opens behind it.
     */
    @SuppressWarnings("deprecation")
    public static boolean pushAsMainScreen(boolean main) {
        if (!main) return false;
        try {
            WeakReference<View> profileRef = profilePanelView;
            View profileView = profileRef == null ? null : profileRef.get();
            if (profileView != null && profileView.isAttachedToWindow()) {
                return false;
            }

            View postPanelView = getShownPostPanelView();
            if (postPanelView != null) {
                Activity activity = RedditActivityHook.unwrapActivity(postPanelView.getContext());
                if (activity != null) {
                    activity.onBackPressed();
                }
            }
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "pushAsMainScreen failure", ex);
            return true;
        }
    }

    @Nullable
    private static Presentation getStoredPresentation(Object screen) {
        synchronized (screenPresentations) {
            return screenPresentations.get(screen);
        }
    }

    /**
     * Injection point.
     *
     * @param screenView View of any screen. A post screen in a panel or bottom sheet is shown as
     *                   a modal backdrop with the screen in a container.
     */
    public static void onScreenViewCreated(Object screen, View screenView) {
        try {
            Presentation presentation = getStoredPresentation(screen);
            if (presentation == null || presentation == Presentation.FULL_SCREEN) {
                return;
            }

            synchronized (panelViews) {
                panelViews.put(screenView, presentation);
            }

            if (isOpenedFromProfileButton(screen)) {
                profilePanelView = new WeakReference<>(screenView);
            }

            if (presentation == Presentation.SHEET) {
                setupBottomSheet((ModalBackdropView) screenView);
                return;
            }

            ModalBackdropView backdrop = (ModalBackdropView) screenView;
            backdrop.setBackdropAlpha(Settings.POST_SIDE_PANEL_DIM.get().alpha);
            removeSystemBarPadding(backdrop);

            // Panel width dragged to, as a fraction of the feed width. 0 if not dragged.
            float[] draggedFraction = {
                    Settings.POST_SIDE_PANEL_REMEMBER_WIDTH.get()
                            ? Settings.POST_SIDE_PANEL_DRAGGED_WIDTH.get()
                            : 0
            };

            // The post screen keeps some sizes from its first layout, such as the media height.
            // Use the window width from the configuration, so the first layout is already a panel.
            final int windowWidth = Dim.dp(backdrop.getResources().getConfiguration().screenWidthDp);
            final int startMargin = getPanelStartMargin(windowWidth, draggedFraction[0]);

            ViewGroup panel = backdrop.findViewById(MODAL_CONTAINER_ID);
            ViewGroup.MarginLayoutParams panelParams = (ViewGroup.MarginLayoutParams) panel.getLayoutParams();
            panelParams.width = ViewGroup.LayoutParams.MATCH_PARENT;
            panelParams.height = ViewGroup.LayoutParams.MATCH_PARENT;
            panelParams.setMargins(0, 0, 0, 0);
            // The constraint set Reddit applies to the dialog also sets the relative margins.
            panelParams.setMarginStart(startMargin);
            panelParams.setMarginEnd(0);
            panel.setLayoutParams(panelParams);
            panel.setClipToOutline(startMargin > 0);
            panel.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    // Round only the start corners by extending the outline past the end edge.
                    final int radius = Dim.dp16;
                    final int width = view.getWidth();
                    final int height = view.getHeight();
                    if (ViewDirection.isRightToLeft(view)) {
                        outline.setRoundRect(-radius, 0, width, height, radius);
                    } else {
                        outline.setRoundRect(0, 0, width + radius, height, radius);
                    }
                }
            });

            View content = panel.getChildAt(0);
            ViewGroup.LayoutParams contentParams = content.getLayoutParams();
            contentParams.width = ViewGroup.LayoutParams.MATCH_PARENT;
            contentParams.height = ViewGroup.LayoutParams.MATCH_PARENT;
            content.setLayoutParams(contentParams);

            View handle = addResizeHandle(backdrop, panel, panelParams, draggedFraction);
            handle.setVisibility(startMargin > 0 ? View.VISIBLE : View.GONE);

            if (startMargin > 0) {
                // The animation starts when the view is attached.
                final int panelWidth = windowWidth - startMargin;
                panel.setTranslationX(ViewDirection.isRightToLeft(panel) ? -panelWidth : panelWidth);
                panel.animate()
                        .translationX(0)
                        .setDuration(SLIDE_IN_DURATION_MS)
                        .setInterpolator(new DecelerateInterpolator())
                        .start();
            }

            // Window size changes, such as rotating the device.
            // Dragging the panel also lays out the backdrop again, but with the same width.
            backdrop.addOnLayoutChangeListener((view, left, top, right, bottom,
                                                oldLeft, oldTop, oldRight, oldBottom) -> {
                if (right - left == oldRight - oldLeft) {
                    return;
                }

                final int newStartMargin = getPanelStartMargin(right - left, draggedFraction[0]);
                if (newStartMargin == panelParams.getMarginStart()) {
                    return;
                }

                // Layout params cannot change during layout.
                view.post(() -> {
                    panelParams.setMarginStart(newStartMargin);
                    panel.setLayoutParams(panelParams);
                    panel.setClipToOutline(newStartMargin > 0);
                    handle.setVisibility(newStartMargin > 0 ? View.VISIBLE : View.GONE);
                });
            });
        } catch (Exception ex) {
            Logger.printException(() -> "onScreenViewCreated failure", ex);
        }
    }

    /**
     * Adds a handle to the start edge of the panel, to resize the panel by dragging it.
     */
    @SuppressLint("ClickableViewAccessibility")
    private static View addResizeHandle(ModalBackdropView backdrop, ViewGroup panel,
                                        ViewGroup.MarginLayoutParams panelParams,
                                        float[] draggedFraction) {
        View handle = new View(backdrop.getContext());

        final int pillChannel = Utils.isDarkModeEnabled() ? 255 : 0;
        GradientDrawable pill = new GradientDrawable();
        pill.setCornerRadius(Dim.dp2);
        pill.setColor(Color.argb(HANDLE_ALPHA, pillChannel, pillChannel, pillChannel));
        final int insetHorizontal = Dim.dp(HANDLE_INSET_HORIZONTAL_DP);
        final int insetVertical = Dim.dp(HANDLE_INSET_VERTICAL_DP);
        handle.setBackground(new InsetDrawable(pill,
                insetHorizontal, insetVertical, insetHorizontal, insetVertical));
        handle.setContentDescription(str("morphe_post_side_panel_resize_handle"));
        handle.setElevation(Dim.dp4);

        float[] downRawX = new float[1];
        int[] downPanelWidth = new int[1];

        handle.setOnTouchListener((view, event) -> {
            try {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        view.getParent().requestDisallowInterceptTouchEvent(true);
                        downRawX[0] = event.getRawX();
                        downPanelWidth[0] = panel.getWidth();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        final float dx = event.getRawX() - downRawX[0];
                        final int windowWidth = backdrop.getWidth();
                        final int panelWidth = clampDraggedWidth(windowWidth, Math.round(
                                downPanelWidth[0] + (ViewDirection.isRightToLeft(backdrop) ? dx : -dx)));
                        draggedFraction[0] = panelWidth / (float) getFeedWidth(windowWidth);
                        panelParams.setMarginStart(windowWidth - panelWidth);
                        panel.setLayoutParams(panelParams);
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        view.getParent().requestDisallowInterceptTouchEvent(false);
                        if (draggedFraction[0] > 0 && Settings.POST_SIDE_PANEL_REMEMBER_WIDTH.get()) {
                            Settings.POST_SIDE_PANEL_DRAGGED_WIDTH.save(draggedFraction[0]);
                        }
                        return true;
                    default:
                        return false;
                }
            } catch (Exception ex) {
                Logger.printException(() -> "onTouch failure", ex);
                return false;
            }
        });

        panel.addView(handle, new FrameLayout.LayoutParams(
                Dim.dp(HANDLE_WIDTH_DP), Dim.dp(HANDLE_HEIGHT_DP),
                Gravity.START | Gravity.CENTER_VERTICAL));
        return handle;
    }

    private static int getFeedWidth(int windowWidth) {
        return windowWidth - Dim.dp(NAVIGATION_RAIL_WIDTH_DP);
    }

    /**
     * @return Panel width that leaves both the panel and the feed at least the minimum dragged width.
     */
    private static int clampDraggedWidth(int windowWidth, int panelWidth) {
        final int minWidth = Dim.dp(MIN_DRAGGED_WIDTH_DP);
        return Math.max(minWidth, Math.min(getFeedWidth(windowWidth) - minWidth, panelWidth));
    }

    /**
     * Dialogs are padded for the system bars, but the post screen pads itself like it does in full screen.
     */
    private static void removeSystemBarPadding(View backdrop) {
        View.OnApplyWindowInsetsListener listener = (view, insets) -> {
            view.setPadding(0, 0, 0, 0);
            return insets;
        };
        backdrop.setOnApplyWindowInsetsListener(listener);
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            backdrop.setTag(ON_APPLY_WINDOW_LISTENER_TAG_ID, listener);
        }
        backdrop.setPadding(0, 0, 0, 0);
    }

    /**
     * @return Start margin of the panel, or 0 to fill a window that is too narrow for a panel.
     */
    private static int getPanelStartMargin(int windowWidth, float draggedFraction) {
        if (windowWidth < Dim.dp(MIN_WINDOW_WIDTH_DP)) {
            return 0;
        }

        final int feedWidth = getFeedWidth(windowWidth);
        if (draggedFraction > 0) {
            // The width may have been dragged in a wider window.
            return windowWidth - clampDraggedWidth(windowWidth, Math.round(feedWidth * draggedFraction));
        }

        return windowWidth - (int) (feedWidth * Settings.POST_SIDE_PANEL_WIDTH.get().fraction);
    }

    @SuppressLint("ClickableViewAccessibility")
    private static void setupBottomSheet(ModalBackdropView root) {
        View sheet = root.findViewById(MODAL_BOTTOM_SHEET_LAYOUT_ID);
        ViewGroup container = root.findViewById(MODAL_CONTAINER_ID);
        View content = container.getChildAt(0);

        Activity activity = RedditActivityHook.unwrapActivity(root.getContext());
        Window window = activity != null ? activity.getWindow() : null;
        if (window != null) {
            final boolean lightStatusBar = isLightStatusBar(window);
            // The feed stays attached behind the sheet, so it does not restore the icon color that the post changed.
            root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(@NonNull View v) {
                }

                @Override
                public void onViewDetachedFromWindow(@NonNull View v) {
                    v.removeOnAttachStateChangeListener(this);
                    setLightStatusBar(window, lightStatusBar);
                }
            });
        }

        Context context = root.getContext();
        final int topGap = Dim.dp(SHEET_TOP_GAP_DP);
        if (root.isAttachedToWindow()) {
            applyBottomSheetTopGap(root, sheet, topGap);
        } else {
            root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(@NonNull View v) {
                    v.removeOnAttachStateChangeListener(this);
                    applyBottomSheetTopGap(v, sheet, topGap);
                }

                @Override
                public void onViewDetachedFromWindow(@NonNull View v) {
                }
            });
        }

        final int cornerRadius = Dim.dp(SHEET_CORNER_RADIUS_DP);
        sheet.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight() + cornerRadius, cornerRadius);
            }
        });
        sheet.setClipToOutline(true);
        sheet.invalidateOutline();

        sheet.addOnLayoutChangeListener((v, left, top, right, bottom,
                                         oldLeft, oldTop, oldRight, oldBottom) -> {
            if (v.getPaddingBottom() != 0) {
                v.post(() -> v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), 0));
            }
        });

        container.removeView(content);
        PostSheetDragLayout wrapper = new PostSheetDragLayout(context, sheet);
        wrapper.addView(
                content,
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        );
        container.addView(
                wrapper,
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        );

        final int touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        float[] downX = new float[1];
        float[] downY = new float[1];
        root.setOnTouchListener((v, event) -> {
            final int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                downX[0] = event.getX();
                downY[0] = event.getY();
                return true;
            }
            if (action == MotionEvent.ACTION_UP) {
                final float x = event.getX();
                final float y = event.getY();
                final float dx = x - downX[0];
                final float dy = y - downY[0];
                final boolean movedLessThanSlop = dx * dx + dy * dy < (float) touchSlop * touchSlop;
                final boolean outsideSheet = y < sheet.getTop() + sheet.getTranslationY()
                        || x < sheet.getLeft()
                        || x > sheet.getRight();
                if (movedLessThanSlop && outsideSheet) {
                    wrapper.dismissAnimated();
                }
                return true;
            }
            return false;
        });
    }

    // Below Android 11 the system window inset is the only way to read the status bar height.
    @SuppressWarnings("deprecation")
    private static void applyBottomSheetTopGap(View root, View sheet, int topGap) {
        WindowInsets insets = root.getRootWindowInsets();
        int top = 0;
        if (insets != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                top = insets.getInsets(WindowInsets.Type.statusBars()).top;
            } else {
                top = insets.getSystemWindowInsetTop();
            }
        }
        root.setPadding(
                root.getPaddingLeft(),
                top + topGap,
                root.getPaddingRight(),
                root.getPaddingBottom()
        );
        sheet.setPadding(
                sheet.getPaddingLeft(),
                sheet.getPaddingTop(),
                sheet.getPaddingRight(),
                0
        );
    }

    @SuppressWarnings("deprecation")
    private static boolean isLightStatusBar(Window window) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController controller = window.getInsetsController();
            return controller != null
                    && (controller.getSystemBarsAppearance()
                    & WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS) != 0;
        }
        return (window.getDecorView().getSystemUiVisibility()
                & View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR) != 0;
    }

    @SuppressWarnings("deprecation")
    private static void setLightStatusBar(Window window, boolean light) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                controller.setSystemBarsAppearance(
                        light ? WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS : 0,
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                );
            }
            return;
        }
        View decorView = window.getDecorView();
        int visibility = decorView.getSystemUiVisibility();
        if (light) {
            visibility |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        } else {
            visibility &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        }
        decorView.setSystemUiVisibility(visibility);
    }
}
