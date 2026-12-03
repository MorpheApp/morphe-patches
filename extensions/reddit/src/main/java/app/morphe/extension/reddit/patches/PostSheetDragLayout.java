/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5803
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.WindowInsets;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.Dim;

@SuppressLint("ViewConstructor")
final class PostSheetDragLayout extends FrameLayout {

    /**
     * Width of the drag pill at the top of the sheet.
     */
    private static final int PILL_WIDTH_DP = 36;

    /**
     * Height of the drag pill at the top of the sheet.
     */
    private static final int PILL_HEIGHT_DP = 4;

    /**
     * Distance from the top of the sheet to the drag pill.
     */
    private static final int PILL_TOP_MARGIN_DP = 8;

    /**
     * Height of the top zone where dragging always moves the sheet regardless of scroll position.
     */
    private static final int TOP_DRAG_ZONE_DP = 72;

    /**
     * Downward fling velocity above which the sheet dismisses.
     */
    private static final int DISMISS_VELOCITY_DP_PER_SEC = 1000;

    /**
     * Fraction of the sheet height past which releasing dismisses the sheet.
     */
    private static final float DISMISS_HEIGHT_FRACTION = 0.25f;

    /**
     * Minimum ratio of vertical to horizontal drag needed to start dragging the sheet.
     */
    private static final float VERTICAL_DRAG_SLOPE = 1.5f;

    /**
     * Duration of the animation that springs the sheet back when not dismissed.
     */
    private static final long SPRING_BACK_DURATION_MS = 200;

    /**
     * Minimum duration of the animated dismiss slide-out.
     */
    private static final long MIN_DISMISS_DURATION_MS = 120;

    /**
     * Full-height duration of the animated dismiss slide-out.
     */
    private static final long FULL_DISMISS_DURATION_MS = 220;

    private final View sheet;
    private final View pill;
    private final int touchSlop;
    private final int topDragZonePx;
    private final int dismissVelocityPxPerSec;
    private final int[] locationBuffer = new int[2];

    @Nullable
    private VelocityTracker velocityTracker;
    private float downX;
    private float downY;
    private float downRawX;
    private float downRawY;
    private boolean isDragging;
    private boolean ignoreGesture;

    PostSheetDragLayout(Context context, View sheet) {
        super(context);
        this.sheet = sheet;

        this.touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        this.topDragZonePx = Dim.dp(TOP_DRAG_ZONE_DP);
        this.dismissVelocityPxPerSec = Dim.dp(DISMISS_VELOCITY_DP_PER_SEC);

        this.pill = new View(context);
        LayoutParams pillLp = new LayoutParams(
                Dim.dp(PILL_WIDTH_DP),
                Dim.dp(PILL_HEIGHT_DP),
                Gravity.TOP | Gravity.CENTER_HORIZONTAL
        );
        pillLp.topMargin = Dim.dp(PILL_TOP_MARGIN_DP);

        final int pillChannel = Utils.isDarkModeEnabled() ? 255 : 0;
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setShape(GradientDrawable.RECTANGLE);
        pillBg.setCornerRadius(Dim.dp2);
        pillBg.setColor(Color.argb(PostSidePanelPatch.HANDLE_ALPHA, pillChannel, pillChannel, pillChannel));

        pill.setBackground(pillBg);
        pill.setElevation(Dim.dp4);
        pill.setClickable(false);
        pill.setFocusable(false);
        pill.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(pill, pillLp);
    }

    @Override
    public void onViewAdded(View child) {
        super.onViewAdded(child);
        if (pill != null && child != pill) {
            pill.bringToFront();
        }
    }

    @SuppressWarnings("deprecation")
    @Override
    public WindowInsets dispatchApplyWindowInsets(@Nullable WindowInsets insets) {
        if (insets == null) {
            return super.dispatchApplyWindowInsets(null);
        }
        // Root already pads for the status bar, so strip top inset before the post toolbar sees it.
        WindowInsets stripped = insets.replaceSystemWindowInsets(
                insets.getSystemWindowInsetLeft(),
                0,
                insets.getSystemWindowInsetRight(),
                insets.getSystemWindowInsetBottom()
        );
        return super.dispatchApplyWindowInsets(stripped);
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        final int action = ev.getActionMasked();
        if (ev.getPointerCount() > 1) {
            ignoreGesture = true;
            recycleVelocityTracker();
            return false;
        }

        switch (action) {
            case MotionEvent.ACTION_DOWN:
                isDragging = false;
                ignoreGesture = false;
                downX = ev.getX();
                downY = ev.getY();
                downRawX = ev.getRawX();
                downRawY = ev.getRawY();
                recycleVelocityTracker();
                trackMovement(ev);
                return false;

            case MotionEvent.ACTION_MOVE:
                if (ignoreGesture) {
                    return false;
                }
                if (isDragging) {
                    return true;
                }
                trackMovement(ev);
                if (shouldStartDrag(ev)) {
                    startDrag();
                    return true;
                }
                return false;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                isDragging = false;
                ignoreGesture = false;
                recycleVelocityTracker();
                return false;

            default:
                return false;
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        final int action = ev.getActionMasked();
        if (ev.getPointerCount() > 1) {
            return isDragging;
        }

        switch (action) {
            case MotionEvent.ACTION_DOWN:
                isDragging = false;
                ignoreGesture = false;
                downX = ev.getX();
                downY = ev.getY();
                downRawX = ev.getRawX();
                downRawY = ev.getRawY();
                recycleVelocityTracker();
                trackMovement(ev);
                return true;

            case MotionEvent.ACTION_MOVE:
                if (ignoreGesture) {
                    return false;
                }
                trackMovement(ev);
                if (!isDragging && shouldStartDrag(ev)) {
                    startDrag();
                }
                if (isDragging) {
                    final float translation = Math.max(0f, ev.getRawY() - downRawY - touchSlop);
                    sheet.setTranslationY(translation);
                    return true;
                }
                return false;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (isDragging) {
                    finishDrag();
                    return true;
                }
                ignoreGesture = false;
                recycleVelocityTracker();
                return false;

            default:
                return false;
        }
    }

    private boolean shouldStartDrag(MotionEvent ev) {
        final float dy = ev.getY() - downY;
        final float dx = Math.abs(ev.getX() - downX);
        if (dy <= touchSlop || dy <= VERTICAL_DRAG_SLOPE * dx) {
            return false;
        }
        return downY <= topDragZonePx || !canChildScrollUp(this, downRawX, downRawY);
    }

    private void startDrag() {
        isDragging = true;
        sheet.animate().cancel();
        ViewParent parent = getParent();
        if (parent != null) {
            parent.requestDisallowInterceptTouchEvent(true);
        }
    }

    private void finishDrag() {
        isDragging = false;
        float velocityY = 0f;
        if (velocityTracker != null) {
            velocityTracker.computeCurrentVelocity(1000);
            velocityY = velocityTracker.getYVelocity();
        }
        recycleVelocityTracker();

        final int sheetHeight = sheet.getHeight();
        final boolean shouldDismiss = (sheetHeight > 0 && sheet.getTranslationY() > sheetHeight * DISMISS_HEIGHT_FRACTION)
                || velocityY > dismissVelocityPxPerSec;
        if (shouldDismiss) {
            dismissAnimated();
        } else {
            sheet.animate()
                    .translationY(0f)
                    .setDuration(SPRING_BACK_DURATION_MS)
                    .setInterpolator(new DecelerateInterpolator())
                    .start();
        }
    }

    void dismissAnimated() {
        sheet.animate().cancel();
        final int sheetHeight = sheet.getHeight();
        if (sheetHeight > 0) {
            final float remaining = sheetHeight - sheet.getTranslationY();
            final long duration = Math.max(
                    MIN_DISMISS_DURATION_MS,
                    (long) (FULL_DISMISS_DURATION_MS * remaining / sheetHeight)
            );
            sheet.animate()
                    .translationY(sheetHeight)
                    .setDuration(duration)
                    .setInterpolator(new DecelerateInterpolator())
                    .withEndAction(() -> {
                        // Hide before Reddit's own close animation resets translationY back to 0.
                        sheet.setVisibility(View.INVISIBLE);
                        dismissSheet();
                    })
                    .start();
        } else {
            dismissSheet();
        }
    }

    @SuppressWarnings("deprecation")
    private void dismissSheet() {
        Context ctx = getContext();
        while (ctx instanceof ContextWrapper) {
            if (ctx instanceof Activity) {
                ((Activity) ctx).onBackPressed();
                return;
            }
            Context base = ((ContextWrapper) ctx).getBaseContext();
            if (base == ctx) {
                break;
            }
            ctx = base;
        }
    }

    private void trackMovement(MotionEvent ev) {
        if (velocityTracker == null) {
            velocityTracker = VelocityTracker.obtain();
        }
        // Offset to screen coordinates so sheet translation does not cancel out finger velocity.
        MotionEvent rawEvent = MotionEvent.obtain(ev);
        rawEvent.offsetLocation(ev.getRawX() - ev.getX(), ev.getRawY() - ev.getY());
        velocityTracker.addMovement(rawEvent);
        rawEvent.recycle();
    }

    private void recycleVelocityTracker() {
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
    }

    private boolean canChildScrollUp(View view, float rawX, float rawY) {
        if (view.getVisibility() != View.VISIBLE) {
            return false;
        }
        if (view != this) {
            view.getLocationOnScreen(locationBuffer);
            final int left = locationBuffer[0];
            final int top = locationBuffer[1];
            final int right = left + view.getWidth();
            final int bottom = top + view.getHeight();
            if (rawX < left || rawX >= right || rawY < top || rawY >= bottom) {
                return false;
            }
            if (view.canScrollVertically(-1)) {
                return true;
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = group.getChildCount() - 1; i >= 0; i--) {
                if (canChildScrollUp(group.getChildAt(i), rawX, rawY)) {
                    return true;
                }
            }
        }
        return false;
    }
}
