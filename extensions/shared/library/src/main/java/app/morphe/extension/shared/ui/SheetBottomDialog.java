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
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.Scroller;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.annotation.StyleRes;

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
     * Corner radius of sheets in dp, the same as the sheets of YouTube and YouTube Music.
     */
    private static final int CORNER_RADIUS_DP = 12;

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
        DraggableLinearLayout dragContainer = new DraggableLinearLayout(context, dialog, null);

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

        return dialog;
    }

    /**
     * Creates a {@link SlideDialog} that fills the screen, for a page rather than a sheet.
     * It cannot be dragged, so the page can have vertical gestures.
     *
     * @param page The content, which must have a background and fit the system windows.
     */
    public static SlideDialog createFullScreenSlideDialog(Context context, View page) {
        SlideDialog dialog = new SlideDialog(context, android.R.style.Theme_DeviceDefault_NoActionBar);
        dialog.setContentView(page);

        Window window = dialog.getWindow();
        if (window != null) {
            window.setWindowAnimations(0);
            // The app is visible behind the page while it slides.
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        }

        dialog.animView = page;

        return dialog;
    }

    /**
     * Lets a dialog of the app that is a sheet at the bottom of the screen be dragged downward to dismiss it,
     * as a sheet of {@link #createSlideDialog}. The whole window content moves, so the window background
     * moves with it.
     *
     * @param dialog  The dialog of the sheet.
     * @param content The content view of the dialog, before it is set to the dialog.
     * @return The view to set as the content of the dialog in place of the content view.
     */
    public static View addDragToDismiss(Dialog dialog, View content) {
        Window window = dialog.getWindow();
        if (window == null) return content;

        DraggableLinearLayout dragContainer = new DraggableLinearLayout(
                content.getContext(), dialog, window.getDecorView());
        dragContainer.addView(content, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT));
        return dragContainer;
    }

    /**
     * Creates the panel of a sheet, with a rounded background and a centered handle bar,
     * to show with {@link #createSlideDialog}.
     */
    public static LinearLayout createMainLayout(Context context) {
        LinearLayout mainLayout = new LinearLayout(context) {
            // Keeps a touch on an empty area, so the drag container around it can intercept the drag.
            @SuppressLint("ClickableViewAccessibility")
            @Override
            public boolean onTouchEvent(MotionEvent event) {
                return true;
            }
        };
        mainLayout.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams layoutParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        layoutParams.setMargins(Dim.dp8, 0, Dim.dp8, Dim.dp8);
        mainLayout.setLayoutParams(layoutParams);

        final int color = ThemeUtils.getDialogBackgroundColor();
        mainLayout.setBackground(CustomDialog.createRoundedBackground(CORNER_RADIUS_DP, color));
        // Keeps the touch ripple of the last row inside the rounded corners.
        mainLayout.setClipToOutline(true);
        mainLayout.addView(createHandleBar(context, color));

        return mainLayout;
    }

    /**
     * Creates the panel of a sheet like {@link #createMainLayout(Context)}, with a title
     * and with margins around the content.
     */
    public static LinearLayout createMainLayout(Context context, CharSequence title) {
        LinearLayout mainLayout = createMainLayout(context);
        setContentPadding(mainLayout);
        mainLayout.addView(createTitle(context, title));
        return mainLayout;
    }

    /**
     * Creates the centered bar at the top of a sheet that shows it can be dragged.
     *
     * @param backgroundColor The background color of the sheet.
     */
    public static View createHandleBar(Context context, int backgroundColor) {
        View handleBar = new View(context);
        handleBar.setBackground(CustomDialog.createRoundedBackground(4,
                Utils.adjustColorBrightness(backgroundColor, 0.9f, 1.25f)));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(Dim.dp40, Dim.dp4);
        params.gravity = Gravity.CENTER_HORIZONTAL;
        params.topMargin = Dim.dp8;
        handleBar.setLayoutParams(params);
        return handleBar;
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
    private static final int DEFAULT_MAX_HEIGHT_PERCENT = 75;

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
        scrollView.setOverScrollMode(View.OVER_SCROLL_NEVER);

        return scrollView;
    }

    /**
     * @see #addScrollableContent(LinearLayout, View, int)
     */
    public static ScrollView addScrollableContent(LinearLayout mainLayout, View content) {
        return addScrollableContent(mainLayout, content, DEFAULT_MAX_HEIGHT_PERCENT);
    }

    /**
     * Adds content in a {@link #createCappedScrollView}, which also shrinks on a short screen,
     * such as in landscape, so the views added below it stay visible.
     */
    public static ScrollView addScrollableContent(LinearLayout mainLayout, View content, int maxHeightPercent) {
        ScrollView scrollView = createCappedScrollView(mainLayout.getContext(), maxHeightPercent);
        scrollView.addView(content);
        mainLayout.addView(scrollView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        return scrollView;
    }

    /**
     * Creates a centered bold title for a sheet.
     */
    public static TextView createTitle(Context context, CharSequence text) {
        TextView tv = CustomDialog.createTitle(context, text);
        tv.setMaxLines(2);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, Dim.dp8, 0, Dim.dp16);
        tv.setLayoutParams(params);
        return tv;
    }

    /**
     * Creates a thin line as wide as the sheet, to set the views below it apart.
     */
    public static View createDivider(Context context) {
        View divider = new View(context);
        divider.setBackgroundColor(ThemeUtils.getDialogFaintColor());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, Dim.dp1));
        params.setMargins(0, Dim.dp4, 0, Dim.dp4);
        divider.setLayoutParams(params);
        return divider;
    }

    /**
     * Creates a row that spans the whole width of a sheet and runs an action when tapped,
     * like the rows of the menus of the app.
     *
     * @param icon   Drawn in the color of the text, or null for none.
     * @param detail Dimmed text at the end of the row, or null for none.
     */
    public static View createActionRow(Context context, @Nullable Drawable icon, CharSequence title,
                                       @Nullable CharSequence detail, Runnable onClick) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(Dim.dp(52));
        row.setPadding(Dim.dp16, 0, Dim.dp16, 0);
        row.setBackgroundResource(ThemeUtils.getThemeResourceId(
                context, android.R.attr.selectableItemBackground));
        row.setOnClickListener(v -> onClick.run());

        if (icon != null) {
            ImageView iconView = new ImageView(context);
            iconView.setImageDrawable(icon);
            iconView.setColorFilter(ThemeUtils.getDialogTextColor());
            LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(Dim.dp24, Dim.dp24);
            iconParams.setMarginEnd(Dim.dp24);
            row.addView(iconView, iconParams);
        }

        row.addView(CustomDialog.toSingleLine(CustomDialog.createText(context, title, 16)),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

        if (detail != null) {
            TextView detailView = CustomDialog.createSecondaryText(context, detail, 14);
            detailView.setSingleLine(true);
            LinearLayout.LayoutParams detailParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            detailParams.setMarginStart(Dim.dp12);
            row.addView(detailView, detailParams);
        }

        return row;
    }

    /**
     * Creates a slider in the text color of the sheet, which takes the width left by the views
     * beside it in a horizontal layout.
     */
    public static SeekBar createSlider(Context context) {
        SeekBar slider = new SeekBar(context);
        ColorFilter colorFilter = new PorterDuffColorFilter(
                ThemeUtils.getDialogTextColor(), PorterDuff.Mode.SRC_IN);
        slider.getProgressDrawable().setColorFilter(colorFilter);
        slider.getThumb().setColorFilter(colorFilter);
        slider.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        return slider;
    }

    /**
     * Creates a row with the slider between the buttons that change its value by one step.
     */
    public static LinearLayout createStepSliderRow(Context context, Button minusButton, SeekBar slider, Button plusButton) {
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(minusButton);
        row.addView(slider);
        row.addView(plusButton);
        return row;
    }

    /**
     * Creates the button beside a slider that changes its value by one step.
     */
    public static Button createStepButton(Context context, boolean isPlus) {
        return createRoundButton(context, new StepSymbolDrawable(isPlus));
    }

    /**
     * Creates a round button that shows only the given drawable, to add to a horizontal layout.
     */
    public static Button createRoundButton(Context context, Drawable foreground) {
        Button button = new Button(context, null, 0); // Disable default theme style.
        button.setBackground(CustomDialog.createRoundedBackground(
                20, ThemeUtils.getCancelOrNeutralButtonBackgroundColor()));
        button.setForeground(foreground);
        ViewAnimations.applyPressEffect(button);
        final int size = Utils.appIsUsingBoldIcons() ? Dim.dp40 : Dim.dp36;
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(size, size);
        params.setMargins(Dim.dp8, 0, Dim.dp8, 0);
        button.setLayoutParams(params);
        return button;
    }

    /**
     * Outlined plus or minus symbol.
     */
    private static final class StepSymbolDrawable extends SinglePaintDrawable {
        private final boolean isPlus;

        StepSymbolDrawable(boolean isPlus) {
            this.isPlus = isPlus;
            paint.setColor(ThemeUtils.getAppForegroundColor());
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(Utils.appIsUsingBoldIcons() ? Dim.dp2 : Dim.dp1);
        }

        @Override
        public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            final int width = bounds.width();
            final int height = bounds.height();
            final float centerX = width / 2f; // Center X coordinate.
            final float centerY = height / 2f; // Center Y coordinate.
            final float size = Math.min(width, height) * 0.25f; // Symbol size is 25% of button dimensions.

            // Draw horizontal line for both plus and minus symbols.
            canvas.drawLine(centerX - size, centerY, centerX + size, centerY, paint);
            if (isPlus) {
                // Draw vertical line for plus symbol.
                canvas.drawLine(centerX, centerY - size, centerX, centerY + size, paint);
            }
        }
    }

    /**
     * Creates a labeled slider for a setting with a registered {@link SeekBarConfig}.
     *
     * @param onChanged Called with each value the user selects. It must save the setting.
     */
    public static LinearLayout createSliderRow(Context context, String label, IntegerSetting setting,
                                               IntConsumer onChanged) {
        SeekBarConfig config = SeekBarPreference.configFor(setting);
        if (config == null) throw new IllegalStateException("No SeekBarConfig registered for " + setting.key);
        final int initialValue = setting.get();

        LinearLayout outer = new LinearLayout(context);
        outer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams outerParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        outerParams.setMargins(0, Dim.dp16, 0, 0);
        outer.setLayoutParams(outerParams);

        outer.addView(CustomDialog.createBoldText(context, label, 16));

        LinearLayout seekRow = new LinearLayout(context);
        seekRow.setOrientation(LinearLayout.HORIZONTAL);
        seekRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams seekRowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        seekRowParams.topMargin = Dim.dp16;
        seekRow.setLayoutParams(seekRowParams);

        SeekBar seekBar = createSlider(context);
        seekBar.setMax((config.max() - config.min()) / config.step());
        seekBar.setProgress(SeekBarPreference.valueToProgress(config, initialValue));
        seekRow.addView(seekBar);

        TextView valueView = CustomDialog.createText(
                context, SeekBarPreference.formatLabel(initialValue, config), 14);
        valueView.setMinWidth(Dim.dp40);
        valueView.setGravity(Gravity.END);
        seekRow.addView(valueView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        outer.addView(seekRow);

        seekBar.setOnSeekBarChangeListener((SliderMoved) (bar, progress, fromUser) -> {
            if (fromUser) {
                final int value = SeekBarPreference.progressToValue(config, progress);
                valueView.setText(SeekBarPreference.formatLabel(value, config));
                onChanged.accept(value);
            }
        });

        return outer;
    }

    /**
     * A custom {@link LinearLayout} that provides drag-to-dismiss functionality for a {@link SlideDialog},
     * or for a dialog of the app that is a sheet at the bottom of the screen.
     * This layout intercepts touch events to allow dragging the dialog downward to dismiss it when the
     * content cannot scroll upward. It ensures compatibility with scrollable content (e.g., {@link ListView},
     * {@link ScrollView}) and clickable elements (e.g., buttons, {@link android.widget.SeekBar}) by prioritizing
     * their touch events to prevent conflicts.
     *
     * <p>Dragging is enabled only after the dialog's slide-in animation completes. The dialog is dismissed
     * if dragged beyond 50% of its height or with a downward fling velocity exceeding 800 px/s.</p>
     */
    private static final class DraggableLinearLayout extends LinearLayout {
        private static final int MIN_FLING_VELOCITY = 800; // px/s
        private static final float DISMISS_HEIGHT_FRACTION = 0.5f; // 50% of height.

        private float initialTouchRawY; // Raw Y on ACTION_DOWN.
        private float dragOffset; // Current drag translation.
        private boolean isDragging;
        private boolean isDragEnabled;

        private final Scroller scroller;
        private final VelocityTracker velocityTracker;
        private final Runnable settleRunnable;

        private final Dialog dialog;
        private final View sheet; // The view that follows the drag.
        private float dismissThreshold;

        /**
         * @param sheet The view that follows the drag, or null to move this layout.
         */
        DraggableLinearLayout(Context context, Dialog dialog, @Nullable View sheet) {
            super(context);
            this.dialog = dialog;
            this.sheet = sheet == null ? this : sheet;
            setOrientation(LinearLayout.VERTICAL);
            scroller = new Scroller(context, new DecelerateInterpolator());
            velocityTracker = VelocityTracker.obtain();
            settleRunnable = this::runSettleAnimation;

            setClickable(true);

            // Enable drag only after slide-in animation finishes.
            isDragEnabled = false;
            postDelayed(() -> isDragEnabled = true, ANIMATION_DURATION + 50);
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
                    dragOffset = sheet.getTranslationY();
                    break;

                case MotionEvent.ACTION_MOVE:
                    float dy = ev.getRawY() - initialTouchRawY;
                    if (dy > ViewConfiguration.get(getContext()).getScaledTouchSlop()) {
                        // No drag while a child can still scroll upward.
                        View target = Utils.getChildView(this, true, view -> view.canScrollVertically(-1));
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
                        sheet.setTranslationY(dragOffset); // 1:1 following finger.
                    }
                    return true;

                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    velocityTracker.computeCurrentVelocity(1000);
                    float velocityY = velocityTracker.getYVelocity();

                    // Slide the dialog downward to dismiss it, or back to its original position.
                    scroller.startScroll(0, (int) dragOffset, 0,
                            (dragOffset > dismissThreshold || velocityY > MIN_FLING_VELOCITY
                                    ? sheet.getHeight() : 0) - (int) dragOffset,
                            ANIMATION_DURATION);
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
                sheet.setTranslationY(dragOffset);

                if (dragOffset >= sheet.getHeight()) {
                    dialog.dismiss();
                    scroller.forceFinished(true);
                } else {
                    post(settleRunnable);
                }
            } else {
                dragOffset = sheet.getTranslationY();
            }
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
        private final int screenHeight;

        private SlideDialog(Context context) {
            this(context, 0);
        }

        private SlideDialog(Context context, @StyleRes int theme) {
            super(context, theme);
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
                    .setDuration(ANIMATION_DURATION)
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
                    .setDuration(ANIMATION_DURATION)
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
