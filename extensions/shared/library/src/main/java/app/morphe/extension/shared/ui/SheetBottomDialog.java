/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original first edition code:
 * https://gitlab.com/ReVanced/revanced-patches/-/commit/584b00fd87f83504b8886e4f3f674f8c3943cd91
 * https://gitlab.com/ReVanced/revanced-patches/-/commit/2e9d6959c94df7588b9e34b18770e9f437e91926
 * https://gitlab.com/ReVanced/revanced-patches/-/commit/ece8076f7cefd752b97515014bc50fe4fd80171e
 * https://gitlab.com/ReVanced/revanced-patches/-/commit/2b62fc2224c42da024fd64602346ff30613517c0
 * https://gitlab.com/ReVanced/revanced-patches/-/commit/a426e2af5086367a2a1fee83abbbd2ea230bda06
 * https://gitlab.com/ReVanced/revanced-patches/-/commit/584b00fd87f83504b8886e4f3f674f8c3943cd91
 * https://gitlab.com/ReVanced/revanced-patches/-/commit/14a8f4fb96f5e2a4bc264a54115e0870b1a1ffa8
 * https://github.com/MorpheApp/morphe-patches/commit/f5371ca998c019609c2b5558b3408ab1fec065c8
 * https://github.com/MorpheApp/morphe-patches/pull/2964
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.Context;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Typeface;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.RoundRectShape;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.Scroller;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.function.IntConsumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.IntegerSetting;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.shared.settings.preference.SeekBarPreference.SeekBarConfig;
import app.morphe.extension.shared.theme.ThemeUtils;

/**
 * A utility class for creating a bottom sheet dialog that slides up from the bottom of the screen.
 * The dialog supports drag-to-dismiss functionality, animations, and nested scrolling for scrollable content.
 */
@SuppressWarnings("unused")
public class SheetBottomDialog {

    /**
     * Duration of the slide in and out of every sheet, in milliseconds.
     */
    public static final int ANIMATION_DURATION = 250;

    /**
     * Creates a {@link SlideDialog} that slides up from the bottom of the screen with a specified content view.
     * The dialog supports drag-to-dismiss functionality, allowing the user to drag it downward to close it,
     * with proper handling of nested scrolling for scrollable content (e.g., {@link ListView}).
     * It includes side margins, a top spacer for drag interaction, and can be dismissed by touching outside.
     *
     * @param context     The context used to create the dialog.
     * @param contentView The {@link View} to be displayed inside the dialog, such as a {@link LinearLayout}
     *                    containing a {@link ListView}, buttons, or other UI elements.
     * @return A configured {@link SlideDialog} instance ready to be shown.
     */
    public static SlideDialog createSlideDialog(Context context, View contentView) {
        SlideDialog dialog = new SlideDialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(true);
        dialog.setCanceledOnTouchOutside(true);

        LinearLayout wrapperLayout = new LinearLayout(context);
        wrapperLayout.setOrientation(LinearLayout.VERTICAL);

        // Drag container.
        DraggableLinearLayout dragContainer = new DraggableLinearLayout(context, ANIMATION_DURATION);
        dragContainer.setOrientation(LinearLayout.VERTICAL);
        dragContainer.dialog = dialog;

        // Top spacer - drag handle and tap-to-dismiss area above the sheet content.
        View spacer = new View(context);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Dim.dp40));
        spacer.setOnClickListener(v -> dialog.cancel());
        dragContainer.addView(spacer);

        // Content view.
        ViewGroup parent = (ViewGroup) contentView.getParent();
        if (parent != null) parent.removeView(contentView);
        dragContainer.addView(contentView);

        wrapperLayout.addView(dragContainer);
        LanguageDirection.apply(wrapperLayout);
        dialog.setContentView(wrapperLayout);

        Window window = dialog.getWindow();
        if (window != null) {
            window.setWindowAnimations(0);
            Utils.setDialogWindowParameters(window, Gravity.BOTTOM, 0, 100, false);
        }

        dialog.animView = dragContainer;
        dialog.duration = ANIMATION_DURATION;

        return dialog;
    }

    /**
     * Creates a {@link DraggableLinearLayout} with a rounded background and a centered handle bar,
     * styled for use as the main layout in a {@link SlideDialog}. The layout has vertical orientation,
     * includes padding, and supports drag-to-dismiss functionality with proper handling of nested scrolling
     * for scrollable content (e.g., {@link ListView}) or clickable elements (e.g., buttons, {@link android.widget.SeekBar}).
     *
     * @param context         The context used to create the layout.
     * @param backgroundColor The background color for the layout as an {@link Integer}, or null to use
     *                        the default dialog background color.
     * @return A configured {@link DraggableLinearLayout} with a handle bar and styled background.
     */
    public static DraggableLinearLayout createMainLayout(Context context, @Nullable Integer backgroundColor) {
        DraggableLinearLayout mainLayout = new DraggableLinearLayout(context);
        mainLayout.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams layoutParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        layoutParams.setMargins(Dim.dp8, 0, Dim.dp8, Dim.dp8);
        mainLayout.setLayoutParams(layoutParams);

        ShapeDrawable background = new ShapeDrawable(new RoundRectShape(
                Dim.roundedCorners(12), null, null));
        int color = (backgroundColor != null) ? backgroundColor : ThemeUtils.getDialogBackgroundColor();
        background.getPaint().setColor(color);
        mainLayout.setBackground(background);

        // Add handle bar.
        LinearLayout handleContainer = new LinearLayout(context);
        LinearLayout.LayoutParams containerParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        containerParams.setMargins(0, Dim.dp8, 0, 0);
        handleContainer.setLayoutParams(containerParams);
        handleContainer.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
        View handleBar = new View(context);
        ShapeDrawable handleBackground = CustomDialog.createRoundedBackground(4,
                Utils.adjustColorBrightness(color, 0.9f, 1.25f));
        LinearLayout.LayoutParams handleParams = new LinearLayout.LayoutParams(Dim.dp40, Dim.dp4);
        handleBar.setLayoutParams(handleParams);
        handleBar.setBackground(handleBackground);

        handleContainer.addView(handleBar);
        mainLayout.addView(handleContainer);

        return mainLayout;
    }

    /**
     * Pads a layout of {@link #createMainLayout} for content with margins, such as a title and text,
     * rather than rows that span the whole width.
     */
    public static void setContentPadding(View mainLayout) {
        mainLayout.setPadding(Dim.dp16, 0, Dim.dp16, Dim.dp16);
    }

    /**
     * Share of the screen height a scrollable dialog content takes up at most.
     */
    public static final int DEFAULT_MAX_HEIGHT_PERCENT = 75;

    /**
     * @see #createCappedScrollView(Context, int)
     */
    public static ScrollView createCappedScrollView(Context context) {
        return createCappedScrollView(context, DEFAULT_MAX_HEIGHT_PERCENT);
    }

    /**
     * Creates a {@link ScrollView} that never grows past a share of the screen, so that a long
     * list still leaves the dialog usable, including in landscape.
     *
     * @param context          The context used to create the view.
     * @param maxHeightPercent Share of the screen height the content may take up. Pass one only
     *                         when this dialog has a reason to differ from the default.
     */
    public static ScrollView createCappedScrollView(Context context, int maxHeightPercent) {
        ScrollView scrollView = new ScrollView(context) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                final int maxHeight = Dim.pctHeight(maxHeightPercent);
                // A smaller height of the parent is kept, so a layout weight can shrink the scroll view
                // to leave room for the views below it.
                if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED
                        || MeasureSpec.getSize(heightMeasureSpec) > maxHeight) {
                    heightMeasureSpec = MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST);
                }
                super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            }
        };
        scrollView.setVerticalScrollBarEnabled(false);

        return scrollView;
    }

    /**
     * Creates a centered bold title for a sheet.
     */
    public static TextView createTitle(Context context, String text, int fgColor) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextSize(18);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(fgColor);
        tv.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, Dim.dp8, 0, Dim.dp16);
        tv.setLayoutParams(params);
        return tv;
    }

    /**
     * Creates a labeled slider for a setting with a registered {@link SeekBarConfig}.
     *
     * @param onChanged Called with each value the user selects. It must save the setting.
     */
    public static LinearLayout createSliderRow(Context context, String label, IntegerSetting setting,
                                               int fgColor, IntConsumer onChanged) {
        final SeekBarConfig config = SeekBarPreference.configFor(setting);
        if (config == null) throw new IllegalStateException("No SeekBarConfig registered for " + setting.key);
        final int initialValue = setting.get();

        LinearLayout outer = new LinearLayout(context);
        outer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams outerParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        outerParams.setMargins(0, Dim.dp16, 0, 0);
        outer.setLayoutParams(outerParams);

        TextView labelView = new TextView(context);
        labelView.setText(label);
        labelView.setTextColor(fgColor);
        labelView.setTextSize(16);
        labelView.setTypeface(Typeface.DEFAULT_BOLD);
        outer.addView(labelView);

        LinearLayout seekRow = new LinearLayout(context);
        seekRow.setOrientation(LinearLayout.HORIZONTAL);
        seekRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams seekRowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        seekRowParams.topMargin = Dim.dp16;
        seekRow.setLayoutParams(seekRowParams);

        SeekBar seekBar = new SeekBar(context);
        seekBar.setMax((config.max() - config.min()) / config.step());
        seekBar.setProgress(SeekBarPreference.valueToProgress(config, initialValue));
        seekBar.getProgressDrawable().setColorFilter(new PorterDuffColorFilter(fgColor, PorterDuff.Mode.SRC_IN));
        seekBar.getThumb().setColorFilter(new PorterDuffColorFilter(fgColor, PorterDuff.Mode.SRC_IN));
        seekRow.addView(seekBar, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView valueView = new TextView(context);
        valueView.setText(SeekBarPreference.formatLabel(initialValue, config));
        valueView.setTextColor(fgColor);
        valueView.setTextSize(14);
        valueView.setMinWidth(Dim.dp40);
        valueView.setGravity(Gravity.END);
        seekRow.addView(valueView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        outer.addView(seekRow);

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser) {
                    final int value = SeekBarPreference.progressToValue(config, progress);
                    valueView.setText(SeekBarPreference.formatLabel(value, config));
                    onChanged.accept(value);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { }
            @Override public void onStopTrackingTouch(SeekBar bar) { }
        });

        return outer;
    }

    /**
     * A custom {@link LinearLayout} that provides drag-to-dismiss functionality for a {@link SlideDialog}.
     * This layout intercepts touch events to allow dragging the dialog downward to dismiss it when the
     * content cannot scroll upward. It ensures compatibility with scrollable content (e.g., {@link ListView},
     * {@link ScrollView}) and clickable elements (e.g., buttons, {@link android.widget.SeekBar}) by prioritizing
     * their touch events to prevent conflicts.
     *
     * <p>Dragging is enabled only after the dialog's slide-in animation completes. The dialog is dismissed
     * if dragged beyond 50% of its height or with a downward fling velocity exceeding 800 px/s.</p>
     */
    public static class DraggableLinearLayout extends LinearLayout {
        private static final int MIN_FLING_VELOCITY = 800; // px/s
        private static final float DISMISS_HEIGHT_FRACTION = 0.5f; // 50% of height.

        private float initialTouchRawY; // Raw Y on ACTION_DOWN.
        private float dragOffset; // Current drag translation.
        private boolean isDragging;
        private boolean isDragEnabled;

        private final int animationDuration;
        private final Scroller scroller;
        private final VelocityTracker velocityTracker;
        private final Runnable settleRunnable;

        private SlideDialog dialog;
        private float dismissThreshold;

        /**
         * Constructs a new {@link DraggableLinearLayout} with the specified context.
         */
        public DraggableLinearLayout(Context context) {
            this(context, 0);
        }

        /**
         * Constructs a new {@link DraggableLinearLayout} with the specified context and animation duration.
         *
         * @param context      The context used to initialize the layout.
         * @param animDuration The duration of the drag animation in milliseconds.
         */
        public DraggableLinearLayout(Context context, int animDuration) {
            super(context);
            scroller = new Scroller(context, new DecelerateInterpolator());
            velocityTracker = VelocityTracker.obtain();
            animationDuration = animDuration;
            settleRunnable = this::runSettleAnimation;

            setClickable(true);

            // Enable drag only after slide-in animation finishes.
            isDragEnabled = false;
            postDelayed(() -> isDragEnabled = true, animationDuration + 50);
        }

        /**
         * Updates the dismissal threshold when the layout's size changes.
         */
        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            dismissThreshold = h * DISMISS_HEIGHT_FRACTION;
        }

        /**
         * Intercepts touch events to initiate dragging when the content cannot scroll upward and the
         * touch movement exceeds the system's touch slop.
         */
        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            if (!isDragEnabled) return false;

            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    initialTouchRawY = ev.getRawY();
                    isDragging = false;
                    scroller.forceFinished(true);
                    removeCallbacks(settleRunnable);
                    velocityTracker.clear();
                    velocityTracker.addMovement(ev);
                    dragOffset = getTranslationY();
                    break;

                case MotionEvent.ACTION_MOVE:
                    float dy = ev.getRawY() - initialTouchRawY;
                    if (dy > ViewConfiguration.get(getContext()).getScaledTouchSlop()) {
                        // No drag while a child can still scroll upward.
                        View target = findScrollableChild(this);
                        if (target == null || !target.canScrollVertically(-1)) {
                            isDragging = true;
                            return true; // Intercept touches for drag.
                        }
                    }
                    break;
            }
            return false;
        }

        /**
         * Handles touch events to perform dragging or trigger dismissal/return animations based on
         * drag distance or fling velocity.
         */
        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            if (!isDragEnabled) return super.onTouchEvent(ev);
            velocityTracker.addMovement(ev);

            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_MOVE:
                    if (isDragging) {
                        float deltaY = ev.getRawY() - initialTouchRawY;
                        dragOffset = Math.max(0, deltaY); // Prevent upward drag.
                        setTranslationY(dragOffset); // 1:1 following finger.
                    }
                    return true;

                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    velocityTracker.computeCurrentVelocity(1000);
                    float velocityY = velocityTracker.getYVelocity();

                    // Slide the dialog downward to dismiss it, or back to its original position.
                    scroller.startScroll(0, (int) dragOffset, 0,
                            (dragOffset > dismissThreshold || velocityY > MIN_FLING_VELOCITY
                                    ? getHeight() : 0) - (int) dragOffset,
                            animationDuration);
                    post(settleRunnable);
                    isDragging = false;
                    return true;
            }
            // Consume the touch event to prevent focus changes on child views.
            return true;
        }

        /**
         * Runs the settle animation, updating the layout's translation until the animation completes.
         * Dismisses the dialog if the drag offset reaches the view's height.
         */
        private void runSettleAnimation() {
            if (scroller.computeScrollOffset()) {
                dragOffset = scroller.getCurrY();
                setTranslationY(dragOffset);

                if (dragOffset >= getHeight() && dialog != null) {
                    dialog.dismiss();
                    scroller.forceFinished(true);
                } else {
                    post(settleRunnable);
                }
            } else {
                dragOffset = getTranslationY();
            }
        }

        /**
         * Recursively searches for a scrollable child view within the given view group.
         *
         * @param group The view group to search.
         * @return The scrollable child view, or null if none found.
         */
        private View findScrollableChild(ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child.canScrollVertically(-1)) return child;
                if (child instanceof ViewGroup) {
                    View scroll = findScrollableChild((ViewGroup) child);
                    if (scroll != null) return scroll;
                }
            }
            return null;
        }
    }

    /**
     * A custom dialog that slides up from the bottom of the screen with animation. It supports
     * drag-to-dismiss functionality and ensures smooth dismissal animations without overlapping
     * dismiss calls. The dialog animates a specified view during show and dismiss operations.
     */
    public static class SlideDialog extends Dialog {
        private View animView;
        private boolean isDismissing = false;
        private int duration;
        private final int screenHeight;

        /**
         * Constructs a new {@link SlideDialog} with the specified context.
         */
        public SlideDialog(Context context) {
            super(context);
            screenHeight = context.getResources().getDisplayMetrics().heightPixels;
        }

        /**
         * Displays the dialog with a slide-up animation for the animated view.
         */
        @Override
        public void show() {
            super.show();
            if (animView == null) return;
            animView.setTranslationY(screenHeight);
            animView.animate()
                    .translationY(0)
                    .setDuration(duration)
                    .setListener(null)
                    .start();
        }

        /**
         * Cancels the dialog, triggering a dismissal animation.
         */
        @Override
        @SuppressWarnings("EmptyMethod")
        public void cancel() {
            super.cancel();
        }

        /**
         * Dismisses the dialog at once, without the slide animation.
         */
        public void dismissImmediately() {
            if (animView != null) {
                animView.animate().cancel();
            }
            isDismissing = false;
            dismissIfAttached();
        }

        /**
         * Dismisses the dialog only if its window is still attached. The host activity can be
         * destroyed while the slide animation runs, and dismissing a dialog whose window was
         * already removed throws IllegalArgumentException.
         */
        private void dismissIfAttached() {
            Window window = getWindow();
            View decorView = window == null ? null : window.peekDecorView();
            if (decorView != null && !decorView.isAttachedToWindow()) {
                Logger.printDebug(() -> "Dialog window is no longer attached, skipping dismiss");
                return;
            }
            super.dismiss();
        }

        /**
         * Dismisses the dialog by sliding the content downward.
         * Ensures that dismissal is not triggered multiple times concurrently.
         */
        @Override
        public void dismiss() {
            if (isDismissing) return;
            isDismissing = true;

            if (animView == null) {
                dismissIfAttached();
                isDismissing = false;
                return;
            }

            animView.animate()
                    .translationY(screenHeight)
                    .setDuration(duration)
                    .setListener(new AnimatorListenerAdapter() {
                        @Override
                        public void onAnimationEnd(Animator animation) {
                            isDismissing = false;
                            dismissIfAttached();
                        }
                    })
                    .start();
        }
    }
}
