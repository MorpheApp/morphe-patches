/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5360
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.OvalShape;
import android.net.Uri;
import android.os.Build;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.reddit.patches.GlassNavigationBarPatch.GlassStrength;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.Dim;
import kotlin.jvm.functions.Function0;

/**
 * Round search button next to the floating navigation bar of {@link GlassNavigationBarPatch}.
 * It is a view above all screens, so it is hidden on screens without the navigation bar
 * and while a side drawer is over the navigation bar.
 */
final class GlassNavigationBarSearchButton extends View {

    private static final int SEARCH_ICON = ResourceUtils.getIdentifier(ResourceType.DRAWABLE, "icon_search");
    private static final int ICON_SIZE = Dim.dp24;

    private static final String BUTTON_TAG = "morphe_glass_navigation_bar_search_button";

    private static final String SEARCH_LINK = "reddit://reddit/search";

    /**
     * Layout of the side drawers, which open over the navigation bar.
     */
    private static final String DRAWER_LAYOUT_CLASS = "androidx.drawerlayout.widget.DrawerLayout";

    private static final int RIPPLE_COLOR = 0x33888888;
    private static final int ICON_COLOR_LIGHT = 0xFF1C1C1E;

    /**
     * Space between the button under the side rail and the bottom of the screen.
     */
    static final int RAIL_BOTTOM_MARGIN = Dim.dp16;

    /**
     * Space around the circle for its shadow, in pixels.
     */
    private static final int SHADOW_MARGIN = GlassNavigationBarEdge.getShadowMargin();

    private static WeakReference<GlassNavigationBarSearchButton> buttonRef = new WeakReference<>(null);
    /**
     * Attached navigation bar views. A link opens another activity, so there can be more than one window.
     * Weak keys ensure a missed detach cannot keep a view here.
     */
    private static final Set<View> bottomNavViews = Collections.newSetFromMap(new WeakHashMap<>());
    // Weak keys ensure a missed detach cannot keep the search button hidden forever.
    private static final Set<Object> openSheets = Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * If the current screen shows the navigation bar.
     * Screens opened from Home are not detected otherwise, because all screens are in one Compose view.
     */
    private static boolean showBottomNav = true;

    /**
     * Navigation bar state of a screen in the navigation stack.
     */
    private static final class ScreenState {
        final boolean showBottomNav;
        /**
         * Higher for states built later, or for screens attached later.
         */
        long order;
        boolean attached = true;

        ScreenState(boolean showBottomNav, long order) {
            this.showBottomNav = showBottomNav;
            this.order = order;
        }
    }

    /**
     * During a transition between screens, the app builds the state of both screens,
     * and the last built state can be of the screen that is closing. The state of the
     * front screen is then found again when the closing screen is detached.
     * Weak keys ensure a missed detach cannot keep a screen here.
     */
    private static final Map<Object, ScreenState> screenStates = new WeakHashMap<>();
    private static long stateOrder;

    /**
     * Screen whose state the app builds next.
     */
    @Nullable
    private static Object composingScreen;

    @Nullable
    private static Function0<?> searchAction;

    /**
     * Position of the button, in pixels. Set when the navigation bar or side rail is drawn.
     */
    private static boolean isOnRail;
    private static int buttonSize, startMargin, sideMargin, bottomMargin;

    private static int barOffset;
    private static boolean isBarHidden;

    private final Paint circlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int[] location = new int[2];
    private final int[] parentLocation = new int[2];

    private final Drawable icon;

    /**
     * Drawer layout of the window, and its child with the navigation bar. Its other children are the drawers,
     * which the drawer layout hides while they are closed.
     */
    private WeakReference<ViewGroup> drawerLayoutRef = new WeakReference<>(null);
    private WeakReference<View> drawerContentRef = new WeakReference<>(null);
    private boolean isDrawerShown;

    // A drawer moves without a layout pass, so it is checked before each frame is drawn.
    private final ViewTreeObserver.OnPreDrawListener drawerListener = () -> {
        try {
            final boolean shown = isDrawerShown();
            if (isDrawerShown != shown) {
                isDrawerShown = shown;
                update();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "drawerListener failure", ex);
        }
        return true;
    };

    private GlassNavigationBarSearchButton(Context context) {
        super(context);
        setTag(BUTTON_TAG);
        setContentDescription(str("morphe_glass_navigation_bar_search_button_label"));
        setForeground(new RippleDrawable(ColorStateList.valueOf(RIPPLE_COLOR), null,
                new InsetDrawable(new ShapeDrawable(new OvalShape()), SHADOW_MARGIN)));
        setOnClickListener(v -> {
            try {
                openSearch();
            } catch (Exception ex) {
                Logger.printException(() -> "onClick failure", ex);
            }
        });

        icon = Objects.requireNonNull(context.getDrawable(SEARCH_ICON)).mutate();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getViewTreeObserver().addOnPreDrawListener(drawerListener);
    }

    @Override
    protected void onDetachedFromWindow() {
        getViewTreeObserver().removeOnPreDrawListener(drawerListener);
        super.onDetachedFromWindow();
    }

    /**
     * Finds the drawer layout that the navigation bar is in.
     */
    private void setDrawerLayout(View bottomNavView) {
        View child = bottomNavView;
        ViewParent parent = child.getParent();
        while (parent instanceof ViewGroup group) {
            if (isDrawerLayout(group)) {
                drawerLayoutRef = new WeakReference<>(group);
                drawerContentRef = new WeakReference<>(child);
                return;
            }
            child = group;
            parent = group.getParent();
        }
    }

    private static boolean isDrawerLayout(View view) {
        for (Class<?> type = view.getClass(); type != null; type = type.getSuperclass()) {
            if (DRAWER_LAYOUT_CLASS.equals(type.getName())) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return If a side drawer is open or moving.
     */
    private boolean isDrawerShown() {
        ViewGroup drawerLayout = drawerLayoutRef.get();
        View content = drawerContentRef.get();
        if (drawerLayout == null || content == null || content.getParent() != drawerLayout) {
            return false;
        }

        for (int i = 0, count = drawerLayout.getChildCount(); i < count; i++) {
            View child = drawerLayout.getChildAt(i);
            if (child != content && child.getVisibility() == VISIBLE) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (SHADOW_MARGIN > 0 && event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            // Ignore touches on the shadow.
            final float radius = getWidth() / 2f;
            final float x = event.getX() - radius;
            final float y = event.getY() - radius;
            final float circleRadius = radius - SHADOW_MARGIN;
            if (x * x + y * y > circleRadius * circleRadius) {
                return false;
            }
        }

        return super.dispatchTouchEvent(event);
    }

    @Nullable
    static Drawable loadIcon(Context context) {
        if (SEARCH_ICON == 0) {
            return null;
        }
        Drawable drawable = context.getDrawable(SEARCH_ICON);
        return drawable != null ? drawable.mutate() : null;
    }

    static void drawButtonShadow(Canvas canvas, float size, GlassStrength strength) {
        GlassNavigationBarEdge.drawShadow(canvas, 0, 0, size, size, size / 2f, strength);
    }

    static void drawButtonFace(Canvas canvas, float size, boolean dark,
                               GlassStrength strength, boolean frosted,
                               int opacityPercent, int shinePercent, int grainPercent,
                               Paint circlePaint, @Nullable Drawable icon) {
        final float radius = size / 2f;
        circlePaint.setColor((int) (GlassNavigationBarPatch.getGlassColor(
                dark, opacityPercent, strength, frosted) >>> 32));
        canvas.drawCircle(radius, radius, radius, circlePaint);

        GlassNavigationBarEdge.drawEdges(canvas, 0, 0, size, size, radius, dark,
                strength, frosted, shinePercent, grainPercent);

        if (icon != null) {
            final int iconStart = (int) ((size - ICON_SIZE) / 2f);
            icon.setBounds(iconStart, iconStart, iconStart + ICON_SIZE, iconStart + ICON_SIZE);
            icon.setTint(dark ? Color.WHITE : ICON_COLOR_LIGHT);
            icon.draw(canvas);
        }
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        try {
            final int size = getWidth() - 2 * SHADOW_MARGIN;
            final boolean dark = GlassNavigationBarPatch.isGlassDark();

            canvas.translate(SHADOW_MARGIN, SHADOW_MARGIN);
            drawButtonShadow(canvas, size, GlassNavigationBarPatch.STRENGTH);
            if (GlassNavigationBarPatch.FROSTED_ENABLED && getParent() instanceof View parent) {
                // The page behind the navigation bar fills the parent.
                getLocationInWindow(location);
                parent.getLocationInWindow(parentLocation);
                GlassNavigationBarBlur.drawButtonBackdrop(
                        canvas,
                        location[0] - parentLocation[0] + SHADOW_MARGIN,
                        parent.getHeight() - (location[1] - parentLocation[1] + SHADOW_MARGIN),
                        size,
                        GlassNavigationBarPatch.getPageColor()
                );
            }
            drawButtonFace(canvas, size, dark,
                    GlassNavigationBarPatch.STRENGTH, GlassNavigationBarPatch.FROSTED_ENABLED,
                    GlassNavigationBarPatch.OPACITY_PERCENT,
                    GlassNavigationBarShine.SHINE_PERCENT, GlassNavigationBarShine.GRAIN_PERCENT,
                    circlePaint, icon);
        } catch (Exception ex) {
            Logger.printException(() -> "onDraw failure", ex);
        }
    }

    static void onBottomNavAttached(@Nullable View bottomNavView) {
        if (bottomNavView != null) {
            bottomNavViews.add(bottomNavView);
            // The activity can be new.
            useWindowOf(bottomNavView);
        }
        update();
    }

    static void onBottomNavDetached(@Nullable View bottomNavView) {
        if (bottomNavView != null) {
            bottomNavViews.remove(bottomNavView);

            // A link opens another activity, which takes the button. When it closes,
            // use the button of a window that still shows its navigation bar again.
            GlassNavigationBarSearchButton button = buttonRef.get();
            if (button != null && button.getRootView() == bottomNavView.getRootView()) {
                for (View view : bottomNavViews) {
                    if (view.isAttachedToWindow()) {
                        useWindowOf(view);
                        break;
                    }
                }
            }
        }
        update();
    }

    /**
     * Uses the button in the window of the navigation bar, and adds it if needed.
     */
    private static void useWindowOf(View bottomNavView) {
        ViewGroup content = bottomNavView.getRootView().findViewById(android.R.id.content);
        if (content == null) {
            Logger.printDebug(() -> "No content view");
            return;
        }

        GlassNavigationBarSearchButton button = content.findViewWithTag(BUTTON_TAG);
        if (button == null) {
            button = new GlassNavigationBarSearchButton(content.getContext());
            content.addView(button, new FrameLayout.LayoutParams(0, 0, Gravity.BOTTOM | Gravity.END));
        }
        button.setDrawerLayout(bottomNavView);
        buttonRef = new WeakReference<>(button);
    }

    static void onBottomSheetAttached(Object sheet) {
        openSheets.add(sheet);
        update();
    }

    static void onBottomSheetDetached(Object sheet) {
        openSheets.remove(sheet);
        update();
    }

    static void setComposingScreen(@Nullable Object screen) {
        composingScreen = screen;
    }

    static void setShowBottomNav(boolean show) {
        Object screen = composingScreen;
        composingScreen = null;
        if (screen != null) {
            screenStates.put(screen, new ScreenState(show, ++stateOrder));
        }

        applyShowBottomNav(show);
    }

    static void onScreenAttached(Object screen) {
        ScreenState state = screenStates.get(screen);
        if (state != null) {
            state.attached = true;
            state.order = ++stateOrder;
            applyShowBottomNav(state.showBottomNav);
        }
    }

    /**
     * Uses the state of the attached screen that was built or attached last.
     */
    static void onScreenDetached(Object screen) {
        ScreenState detached = screenStates.get(screen);
        if (detached == null) {
            return;
        }
        detached.attached = false;

        ScreenState latest = null;
        for (ScreenState state : screenStates.values()) {
            if (state.attached && (latest == null || state.order > latest.order)) {
                latest = state;
            }
        }
        if (latest != null) {
            applyShowBottomNav(latest.showBottomNav);
        }
    }

    private static void applyShowBottomNav(boolean show) {
        if (showBottomNav != show) {
            showBottomNav = show;
            update();
        }
    }

    static void setSearchAction(Function0<?> action) {
        if (searchAction != action) {
            searchAction = action;
            update();
        }
    }

    /**
     * Opens search, the same as the search field at the top of Home.
     * Before Home was shown, opens the search screen with its deep link instead.
     */
    static void openSearch() {
        if (searchAction != null) {
            searchAction.invoke();
            return;
        }

        Activity activity = Utils.getActivity();
        if (activity == null) {
            Logger.printDebug(() -> "Cannot open search, no activity");
            return;
        }

        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(SEARCH_LINK));
        intent.setPackage(activity.getPackageName());
        activity.startActivity(intent);
    }

    /**
     * @param size         Diameter of the button.
     * @param sideMargin   Space between the button and its side of the screen.
     * @param bottomMargin Space between the button and the bottom of the navigation bar.
     */
    static void setBounds(int size, int sideMargin, int bottomMargin) {
        if (isOnRail
                || buttonSize != size
                || GlassNavigationBarSearchButton.sideMargin != sideMargin
                || GlassNavigationBarSearchButton.bottomMargin != bottomMargin) {
            isOnRail = false;
            buttonSize = size;
            GlassNavigationBarSearchButton.sideMargin = sideMargin;
            GlassNavigationBarSearchButton.bottomMargin = bottomMargin;
            // Called while the navigation bar draws.
            Utils.runOnMainThread(GlassNavigationBarSearchButton::update);
        }
    }

    /**
     * @param size        Diameter of the button.
     * @param startMargin Space between the button and the start of the screen.
     */
    static void setRailBounds(int size, int startMargin) {
        if (!isOnRail
                || buttonSize != size
                || GlassNavigationBarSearchButton.startMargin != startMargin) {
            isOnRail = true;
            buttonSize = size;
            GlassNavigationBarSearchButton.startMargin = startMargin;
            // Called while the side rail draws.
            Utils.runOnMainThread(GlassNavigationBarSearchButton::update);
        }
    }

    /**
     * @param offset How far down the navigation bar is moved, in pixels.
     * @param hidden If the navigation bar is moved off the screen.
     */
    static void setBarOffset(int offset, boolean hidden) {
        if (barOffset == offset && isBarHidden == hidden) {
            return;
        }
        barOffset = offset;

        if (isBarHidden != hidden) {
            // The glass can be taller than the navigation bar.
            isBarHidden = hidden;
            update();
            return;
        }

        GlassNavigationBarSearchButton button = buttonRef.get();
        if (button != null) {
            button.setTranslationY(offset);
            if (GlassNavigationBarPatch.FROSTED_ENABLED) {
                // The blurred area moves with the button.
                button.invalidate();
            }
        }
    }

    /**
     * Draws the button again, such as after the theme changes.
     */
    static void redraw() {
        GlassNavigationBarSearchButton button = buttonRef.get();
        if (button != null) {
            button.invalidate();
        }
    }

    /**
     * @return Pixels from the bottom of the screen to the top edge of the rail search button,
     *         including shadow margins, or 0 if not visible on the rail.
     */
    static int getRailButtonClearance() {
        GlassNavigationBarSearchButton button = buttonRef.get();
        if (!isOnRail || button == null || button.getVisibility() != VISIBLE) {
            return 0;
        }

        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) button.getLayoutParams();
        return params.bottomMargin + params.height;
    }

    @SuppressWarnings("deprecation")
    private static int getNavigationBarInset(View view) {
        WindowInsets insets = view.getRootWindowInsets();
        if (insets == null) {
            return 0;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return insets.getInsets(WindowInsets.Type.navigationBars()).bottom;
        }
        return insets.getSystemWindowInsetBottom();
    }

    /**
     * If a navigation bar is attached to the window of the button.
     */
    private static boolean isBottomNavInWindow(View button) {
        View root = button.getRootView();
        for (View bottomNavView : bottomNavViews) {
            if (bottomNavView.isAttachedToWindow() && bottomNavView.getRootView() == root) {
                return true;
            }
        }
        return false;
    }

    static void update() {
        GlassNavigationBarSearchButton button = buttonRef.get();
        if (button == null) {
            return;
        }

        final boolean show = GlassNavigationBarPatch.isSearchButtonShown()
                && buttonSize > 0
                && isBottomNavInWindow(button)
                && showBottomNav
                && !isBarHidden
                && openSheets.isEmpty()
                && !button.isDrawerShown;
        final int visibility = show ? VISIBLE : GONE;
        final boolean visibilityChanged = button.getVisibility() != visibility;
        button.setVisibility(visibility);
        if (!show) {
            if (isOnRail && visibilityChanged) {
                FeedAutoScrollButton.onSearchButtonChanged();
            }
            return;
        }

        // The view is larger than the circle by the shadow margin.
        final int viewSize = buttonSize + 2 * SHADOW_MARGIN;
        final int gravity;
        final int viewStartMargin;
        final int viewEndMargin;
        final int viewBottomMargin;
        if (isOnRail) {
            gravity = Gravity.BOTTOM | Gravity.START;
            viewStartMargin = startMargin - SHADOW_MARGIN;
            viewEndMargin = 0;
            viewBottomMargin = getNavigationBarInset(button) + RAIL_BOTTOM_MARGIN - SHADOW_MARGIN;
        } else {
            if (GlassNavigationBarPatch.isSearchButtonAtStart()) {
                gravity = Gravity.BOTTOM | Gravity.START;
                viewStartMargin = sideMargin - SHADOW_MARGIN;
                viewEndMargin = 0;
            } else {
                gravity = Gravity.BOTTOM | Gravity.END;
                viewStartMargin = 0;
                viewEndMargin = sideMargin - SHADOW_MARGIN;
            }
            viewBottomMargin = bottomMargin - SHADOW_MARGIN;
        }

        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) button.getLayoutParams();
        final boolean layoutChanged = params.width != viewSize
                || params.gravity != gravity
                || params.getMarginStart() != viewStartMargin
                || params.getMarginEnd() != viewEndMargin
                || params.bottomMargin != viewBottomMargin;
        if (layoutChanged) {
            params.width = viewSize;
            params.height = viewSize;
            params.gravity = gravity;
            params.setMarginStart(viewStartMargin);
            params.setMarginEnd(viewEndMargin);
            params.bottomMargin = viewBottomMargin;
            button.setLayoutParams(params);
        }
        button.setTranslationY(isOnRail ? 0 : barOffset);

        if (isOnRail && (visibilityChanged || layoutChanged)) {
            FeedAutoScrollButton.onSearchButtonChanged();
        }
    }
}
