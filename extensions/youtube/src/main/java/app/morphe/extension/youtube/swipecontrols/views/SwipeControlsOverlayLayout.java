package app.morphe.extension.youtube.swipecontrols.views;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.RelativeLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.ui.ViewAnimations;
import app.morphe.extension.youtube.patches.GlassPlayerControlsPatch;
import app.morphe.extension.youtube.patches.SoundBoostPatch;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.playback.speed.ReplaySwipeGesture;
import app.morphe.extension.youtube.swipecontrols.SwipeControlsConfigurationProvider;
import app.morphe.extension.youtube.swipecontrols.SwipeControlsConfigurationProvider.SwipeOverlayStyle;
import app.morphe.extension.youtube.swipecontrols.misc.SwipeControlsOverlay;
import app.morphe.extension.youtube.videoplayer.PlayerIcons;

/**
 * Main overlay layout for displaying volume, brightness, and playback speed level with circular, horizontal and vertical progress bars.
 */
@SuppressLint("ViewConstructor")
@SuppressWarnings("unused")
public final class SwipeControlsOverlayLayout extends RelativeLayout implements SwipeControlsOverlay {

    private static final int VOLUME_BOOST_PERCENT_PER_STEP = 25;
    private static final int VOLUME_BOOST_PROGRESS_COLOR = 0xBFFF7043;
    private static final long FADE_DURATION_MILLIS = 100;

    /**
     * Convert dp to pixels based on system display density.
     */
    private static float toDisplayPixels(float dp) {
        return dp * Resources.getSystem().getDisplayMetrics().density;
    }

    private final SwipeControlsConfigurationProvider config;

    // Drawable icons for brightness and volume.
    private final Drawable autoBrightnessIcon;
    private final Drawable lowBrightnessIcon;
    private final Drawable mediumBrightnessIcon;
    private final Drawable highBrightnessIcon;
    private final Drawable fullBrightnessIcon;
    private final Drawable mutedVolumeIcon;
    private final Drawable lowVolumeIcon;
    private final Drawable normalVolumeIcon;
    private final Drawable fullVolumeIcon;
    private final Drawable speedIcon;

    // Progress bars.
    private final CircularProgressView circularProgressView;
    private final HorizontalProgressView horizontalProgressView;
    private final VerticalProgressView verticalBrightnessProgressView;
    private final VerticalProgressView verticalVolumeProgressView;

    @Nullable
    private HorizontalProgressView replayProgressView;

    // Handler and callback for hiding progress bars.
    private final Handler feedbackHideHandler = new Handler(Looper.getMainLooper());
    private final Runnable feedbackHideCallback;

    public SwipeControlsOverlayLayout(Context context, SwipeControlsConfigurationProvider config) {
        super(context);
        this.config = config;

        autoBrightnessIcon = getDrawable("morphe_ic_sc_brightness_auto");
        lowBrightnessIcon = getDrawable("morphe_ic_sc_brightness_low");
        mediumBrightnessIcon = getDrawable("morphe_ic_sc_brightness_medium");
        highBrightnessIcon = getDrawable("morphe_ic_sc_brightness_high");
        fullBrightnessIcon = getDrawable("morphe_ic_sc_brightness_full");
        mutedVolumeIcon = getDrawable("morphe_ic_sc_volume_mute");
        lowVolumeIcon = getDrawable("morphe_ic_sc_volume_low");
        normalVolumeIcon = getDrawable("morphe_ic_sc_volume_normal");
        fullVolumeIcon = getDrawable("morphe_ic_sc_volume_high");
        speedIcon = getDrawable("morphe_ic_sc_speed");

        SwipeOverlayStyle overlayStyle = config.getOverlayStyle();

        // The colors of the bars that show more than one value are set when they are shown.
        final boolean isMinimal = overlayStyle.isMinimal();
        circularProgressView = new CircularProgressView(context, config, isMinimal,
                config.getOverlayBrightnessProgressColor());
        LayoutParams circularParams = new LayoutParams(
                (int) toDisplayPixels(CircularProgressView.SIZE_DP), (int) toDisplayPixels(CircularProgressView.SIZE_DP));
        circularParams.addRule(CENTER_IN_PARENT, TRUE);
        addHiddenView(circularProgressView, circularParams);

        final int screenWidth = getResources().getDisplayMetrics().widthPixels;
        final int layoutWidth = screenWidth * 4 / 5; // Cap at ~360dp.
        horizontalProgressView = new HorizontalProgressView(context, config, isMinimal,
                config.getOverlayBrightnessProgressColor());
        LayoutParams horizontalParams = new LayoutParams(layoutWidth, (int) toDisplayPixels(32f));
        horizontalParams.addRule(CENTER_HORIZONTAL);
        if (overlayStyle.isHorizontalMinimalCenter()) {
            horizontalParams.addRule(CENTER_VERTICAL);
        } else {
            horizontalParams.topMargin = (int) toDisplayPixels(20f);
        }
        addHiddenView(horizontalProgressView, horizontalParams);

        verticalBrightnessProgressView = new VerticalProgressView(context, config, isMinimal,
                config.getOverlayBrightnessProgressColor());
        addHiddenView(verticalBrightnessProgressView, createVerticalParams(ALIGN_PARENT_RIGHT));

        verticalVolumeProgressView = new VerticalProgressView(context, config, isMinimal,
                config.getOverlayVolumeProgressColor());
        addHiddenView(verticalVolumeProgressView, createVerticalParams(ALIGN_PARENT_LEFT));

        feedbackHideCallback = () -> {
            ViewAnimations.fadeOut(circularProgressView, FADE_DURATION_MILLIS);
            ViewAnimations.fadeOut(horizontalProgressView, FADE_DURATION_MILLIS);
            ViewAnimations.fadeOut(verticalBrightnessProgressView, FADE_DURATION_MILLIS);
            ViewAnimations.fadeOut(verticalVolumeProgressView, FADE_DURATION_MILLIS);
        };
    }

    /**
     * @param side Rule of the side of the player where the bar is shown.
     */
    private static LayoutParams createVerticalParams(int side) {
        LayoutParams params = new LayoutParams((int) toDisplayPixels(40f), (int) toDisplayPixels(150f));
        params.addRule(side);
        params.addRule(CENTER_VERTICAL);
        // Only the margin of the side the bar is aligned with has an effect.
        final int margin = (int) toDisplayPixels(40f);
        params.setMargins(margin, 0, margin, 0);
        return params;
    }

    private void addHiddenView(View view, LayoutParams params) {
        view.setVisibility(GONE);
        addView(view, params);
    }

    // Function to retrieve drawable resources by name.
    private Drawable getDrawable(String name) {
        Context context = getContext();
        Drawable drawable = getResources().getDrawable(
                ResourceUtils.getIdentifierOrThrow(context, ResourceType.DRAWABLE, PlayerIcons.name(name)),
                context.getTheme()
        );
        drawable.mutate().setTint(SwipeControlsConfigurationProvider.OVERLAY_TEXT_COLOR);
        return drawable;
    }

    /** Shows the selected rewind inside the player, including in portrait mode. */
    public void showReplayFeedback(int seconds, Rect playerBounds) {
        if (replayProgressView == null) {
            replayProgressView = new HorizontalProgressView(getContext(), config, true,
                    config.getOverlaySpeedProgressColor());
            replayProgressView.icon = getDrawable("morphe_replay_video_button");
            replayProgressView.setVisibility(GONE);
            addView(replayProgressView);
        }
        String text = str("morphe_replay_video_swipe_preview", seconds);
        replayProgressView.setProgress(seconds, ReplaySwipeGesture.MAX_REWIND_SECONDS, text, false);
        replayProgressView.setContentDescription(text);
        final int maxWidth = playerBounds.width() * 4 / 5;
        final int height = (int) toDisplayPixels(32f);
        replayProgressView.measure(MeasureSpec.makeMeasureSpec(maxWidth, MeasureSpec.AT_MOST),
                MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
        final int width = replayProgressView.getMeasuredWidth();
        int[] location = new int[2];
        getLocationOnScreen(location);
        LayoutParams params = new LayoutParams(width, height);
        params.leftMargin = playerBounds.centerX() - location[0] - width / 2;
        params.topMargin = playerBounds.centerY() - location[1] - height / 2;
        replayProgressView.setLayoutParams(params);
        // Also cancels a pending fade-out when another swipe starts immediately.
        ViewAnimations.fadeIn(replayProgressView, FADE_DURATION_MILLIS);
    }

    public void hideReplayFeedback() {
        if (replayProgressView != null) ViewAnimations.fadeOut(replayProgressView, FADE_DURATION_MILLIS);
    }

    /**
     * Displays the progress bar with the appropriate value, icon, and type (brightness or volume).
     */
    private void showFeedbackView(String value, int progress, int max, Drawable icon,
                                  boolean isBrightness, boolean isBoosted) {
        SwipeOverlayStyle overlayStyle = config.getOverlayStyle();
        AbstractProgressView viewToShow;
        if (overlayStyle.isCircular()) {
            viewToShow = circularProgressView;
        } else if (overlayStyle.isVertical()) {
            viewToShow = isBrightness
                    ? verticalBrightnessProgressView
                    : verticalVolumeProgressView;
        } else {
            viewToShow = horizontalProgressView;
        }

        // Set the appropriate progress color.
        final int progressColor;
        if (isBrightness) {
            progressColor = config.getOverlayBrightnessProgressColor();
        } else if (isBoosted) {
            progressColor = VOLUME_BOOST_PROGRESS_COLOR;
        } else {
            progressColor = config.getOverlayVolumeProgressColor();
        }
        showProgressView(viewToShow, progressColor, value, progress, max, icon, isBrightness);
    }

    private void showProgressView(AbstractProgressView view, int progressColor, String value,
                                  int progress, int max, Drawable icon, boolean isBrightness) {
        feedbackHideHandler.removeCallbacks(feedbackHideCallback);
        feedbackHideHandler.postDelayed(feedbackHideCallback, config.getOverlayShowTimeoutMillis());

        view.setProgressColor(progressColor);
        view.setProgress(progress, max, value, isBrightness);
        view.icon = icon;
        ViewAnimations.fadeIn(view, FADE_DURATION_MILLIS);
    }

    /**
     * Displays the progress bar for playback speed feedback.
     * Always uses the horizontal bar (or circular for circular styles) to match the horizontal gesture.
     */
    private void showSpeedFeedbackView(float speed) {
        String displayText = VideoInformation.formatSpeedStringX(speed, 2, false);
        final int progress = Math.max(0, Math.min(100, (int) ((speed - 0.25f) / (8.0f - 0.25f) * 100)));

        AbstractProgressView viewToShow = config.getOverlayStyle().isCircular()
                ? circularProgressView
                : horizontalProgressView;
        showProgressView(viewToShow, config.getOverlaySpeedProgressColor(), displayText,
                progress, 100, speedIcon, false);
    }

    // Handle volume change.
    @Override
    public void onVolumeChanged(int newVolume, int maximumVolume, int boostStep) {
        final boolean isBoosted = boostStep > 0;
        final float volumePercentage = ((float) newVolume / maximumVolume) * 100;
        Drawable icon;
        if (newVolume == 0) {
            icon = mutedVolumeIcon;
        } else if (volumePercentage < 25) {
            icon = lowVolumeIcon;
        } else if (volumePercentage < 50) {
            icon = normalVolumeIcon;
        } else {
            icon = fullVolumeIcon;
        }

        // Levels above 100% only exist when volume boost is allowed, so it is the only case
        // where the level is shown as a percentage, and it fills the bar.
        String text;
        if (isBoosted) {
            text = (100 + boostStep * VOLUME_BOOST_PERCENT_PER_STEP) + "%";
        } else if (SoundBoostPatch.isBoostAllowed()) {
            text = (int) Math.rint(volumePercentage) + "%";
        } else {
            text = String.valueOf(newVolume);
        }
        showFeedbackView(text, newVolume, maximumVolume, icon, false, isBoosted);
    }

    // Handle brightness change.
    @Override
    public void onBrightnessChanged(double brightness) {
        final boolean isVertical = config.getOverlayStyle().isVertical();
        if (config.shouldLowestValueEnableAutoBrightness() && brightness <= 0) {
            String displayText = isVertical
                    ? "А"
                    : str("morphe_swipe_lowest_value_enable_auto_brightness_overlay_text");
            showFeedbackView(displayText, 0, 100, autoBrightnessIcon, true, false);
        } else {
            final int brightnessValue = (int) Math.rint(brightness);
            final int clampedProgress = Math.max(0, brightnessValue);
            Drawable icon;
            if (clampedProgress < 25) {
                icon = lowBrightnessIcon;
            } else if (clampedProgress < 50) {
                icon = mediumBrightnessIcon;
            } else if (clampedProgress < 75) {
                icon = highBrightnessIcon;
            } else {
                icon = fullBrightnessIcon;
            }
            String displayText = isVertical
                    ? String.valueOf(clampedProgress)
                    : clampedProgress + "%";
            showFeedbackView(displayText, clampedProgress, 100, icon, true, false);
        }
    }

    // Handle playback speed change.
    @Override
    public void onSpeedChanged(float speed) {
        showSpeedFeedbackView(speed);
    }

    // Begin swipe session.
    @SuppressWarnings("deprecation")
    @Override
    public void onEnterSwipeSession() {
        if (config.shouldEnableHapticFeedback()) {
            performHapticFeedback(
                    HapticFeedbackConstants.LONG_PRESS,
                    HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING
            );
        }
    }

    /**
     * Abstract base class for progress views.
     */
    @SuppressLint("ViewConstructor")
    private abstract static class AbstractProgressView extends View {

        protected final boolean isMinimalStyle;

        protected final Paint progressPaint;
        protected final Paint fillBackgroundPaint;
        protected final Paint textPaint;

        // Rect for text measurement.
        protected final Rect textBounds = new Rect();

        protected int progress = 0;
        protected int maxProgress = 100;
        protected String displayText = "0";
        protected boolean isBrightness = true;
        @Nullable
        protected Drawable icon;

        AbstractProgressView(Context context, SwipeControlsConfigurationProvider config,
                             boolean isMinimalStyle, int progressColor) {
            super(context);
            this.isMinimalStyle = isMinimalStyle;

            GradientDrawable background = new GradientDrawable();
            background.setColor(config.getOverlayBackgroundOpacity());
            setBackground(GlassPlayerControlsPatch.toGlass(
                    shapeBackground(background), GlassPlayerControlsPatch.Surface.SWIPE_OVERLAY));

            progressPaint = createPaint(progressColor, Paint.Style.STROKE, Paint.Cap.ROUND, toDisplayPixels(6f));
            fillBackgroundPaint = createPaint(SwipeControlsConfigurationProvider.OVERLAY_FILL_BACKGROUND_COLOR,
                    Paint.Style.FILL, Paint.Cap.BUTT, 0f);

            textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            textPaint.setColor(SwipeControlsConfigurationProvider.OVERLAY_TEXT_COLOR);
            textPaint.setTextAlign(Paint.Align.CENTER);
            // Also the custom font of the Custom font patch, which a paint without a typeface does not use.
            textPaint.setTypeface(Typeface.DEFAULT);
            textPaint.setTextSize(toDisplayPixels(config.getOverlayTextSize()));
        }

        /**
         * @param background The background of the view, without a shape. Called by the constructor.
         * @return The background with the shape it is drawn in.
         */
        abstract Drawable shapeBackground(GradientDrawable background);

        // Combined paint creation function for both fill and stroke styles.
        private static Paint createPaint(int color, Paint.Style style, Paint.Cap strokeCap, float strokeWidth) {
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setStyle(style);
            paint.setColor(color);
            paint.setStrokeCap(strokeCap);
            paint.setStrokeWidth(strokeWidth);
            return paint;
        }

        void setProgress(int value, int max, String text, boolean isBrightnessMode) {
            progress = value;
            maxProgress = max;
            displayText = text;
            isBrightness = isBrightnessMode;
            invalidate();
            requestLayout();
        }

        void setProgressColor(int color) {
            progressPaint.setColor(color);
            invalidate();
        }

        protected int measureTextWidth(String text, Paint paint) {
            paint.getTextBounds(text, 0, text.length(), textBounds);
            return textBounds.width();
        }
    }

    /**
     * Custom view for rendering a circular progress indicator with icons and text.
     */
    @SuppressLint("ViewConstructor")
    private static final class CircularProgressView extends AbstractProgressView {
        static final float SIZE_DP = 100f;

        private final RectF rectF = new RectF();

        CircularProgressView(Context context, SwipeControlsConfigurationProvider config,
                             boolean isMinimalStyle, int progressColor) {
            super(context, config, isMinimalStyle, progressColor);

            progressPaint.setStrokeWidth(toDisplayPixels(6f));
            fillBackgroundPaint.setStrokeWidth(toDisplayPixels(6f));
            progressPaint.setStrokeCap(Paint.Cap.ROUND);
            fillBackgroundPaint.setStrokeCap(Paint.Cap.BUTT);
            progressPaint.setStyle(Paint.Style.STROKE);
            fillBackgroundPaint.setStyle(Paint.Style.STROKE);
        }

        @Override
        Drawable shapeBackground(GradientDrawable background) {
            // The circle inside the ring.
            background.setShape(GradientDrawable.OVAL);
            return new InsetDrawable(background, (int) toDisplayPixels(SIZE_DP / 6));
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            super.onDraw(canvas);

            final int width = getWidth();
            final int height = getHeight();
            final float size = Math.min(width, height);
            final float inset = toDisplayPixels(6f);
            rectF.set(inset, inset, size - inset, size - inset);

            canvas.drawOval(rectF, fillBackgroundPaint); // Draw the outer ring.

            // Select the paint for drawing based on whether it's brightness or volume.
            final float sweepAngle = ((float) progress / maxProgress) * 360;
            canvas.drawArc(rectF, -90f, sweepAngle, false, progressPaint); // Draw the progress arc.

            // Draw the icon in the center.
            if (icon != null) {
                final int iconSize = (int) toDisplayPixels(isMinimalStyle ? 36f : 24f);
                final int iconX = (width - iconSize) / 2;
                final int iconY = isMinimalStyle
                        ? (height - iconSize) / 2
                        : (height / 2) - (int) toDisplayPixels(24f);
                icon.setBounds(iconX, iconY, iconX + iconSize, iconY + iconSize);
                icon.draw(canvas);
            }

            // If not a minimal style mode, draw the text inside the ring.
            if (!isMinimalStyle) {
                canvas.drawText(displayText, width / 2f, height / 2f + toDisplayPixels(20f), textPaint);
            }
        }
    }

    /**
     * Base class for views with a rectangular progress bar, that are as long as their content.
     */
    @SuppressLint("ViewConstructor")
    private abstract static class BarProgressView extends AbstractProgressView {
        protected final float iconSize = toDisplayPixels(20f);
        protected final float padding = toDisplayPixels(12f);

        BarProgressView(Context context, SwipeControlsConfigurationProvider config,
                        boolean isMinimalStyle, int progressColor) {
            super(context, config, isMinimalStyle, progressColor);

            progressPaint.setStrokeWidth(0f);
            progressPaint.setStrokeCap(Paint.Cap.BUTT);
            progressPaint.setStyle(Paint.Style.FILL);
        }

        @Override
        Drawable shapeBackground(GradientDrawable background) {
            // Limited to half of the shorter side when drawn.
            background.setCornerRadius(Float.MAX_VALUE);
            return background;
        }
    }

    /**
     * Custom view for rendering a rectangular progress bar with icons and text.
     */
    @SuppressLint("ViewConstructor")
    private static final class HorizontalProgressView extends BarProgressView {
        private float textWidth = 0f;
        private final float progressBarHeight = toDisplayPixels(3f);
        private final float progressBarWidth;

        HorizontalProgressView(Context context, SwipeControlsConfigurationProvider config,
                               boolean isMinimalStyle, int progressColor) {
            super(context, config, isMinimalStyle, progressColor);

            progressBarWidth = getResources().getDisplayMetrics().widthPixels / 4f;
        }

        /**
         * Calculate required width based on content.
         *
         * @return Required width to display all elements.
         */
        private float calculateRequiredWidth() {
            textWidth = measureTextWidth(displayText, textPaint);

            return !isMinimalStyle
                    ? padding + iconSize + padding + progressBarWidth + padding + textWidth + padding
                    : padding + iconSize + padding + textWidth + padding;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);

            final int suggestedWidth = MeasureSpec.getSize(widthMeasureSpec);
            final int suggestedHeight = MeasureSpec.getSize(heightMeasureSpec);

            final int requiredWidth = (int) calculateRequiredWidth();
            final int width = Math.min(Math.max(100, requiredWidth), suggestedWidth);

            setMeasuredDimension(width, suggestedHeight);
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            super.onDraw(canvas);

            final float viewWidth = getWidth();
            final float viewHeight = getHeight();
            final float viewHeightHalf = viewHeight / 2;

            textWidth = measureTextWidth(displayText, textPaint);

            final float startX = padding;
            final float iconEndX = startX + iconSize;

            final float textStartX = viewWidth - 1.5f * padding - textWidth;

            if (icon != null) {
                final float iconY = viewHeightHalf - iconSize / 2;
                icon.setBounds(
                        (int) startX,
                        (int) iconY,
                        (int) (startX + iconSize),
                        (int) (iconY + iconSize)
                );
                icon.draw(canvas);
            }

            final float textY = viewHeightHalf + textPaint.getTextSize() / 3;
            textPaint.setTextAlign(Paint.Align.LEFT);

            if (isMinimalStyle) {
                canvas.drawText(displayText, textStartX, textY, textPaint);
            } else {
                final float progressStartX = iconEndX + padding;
                final float progressEndX = textStartX - padding;
                final float progressWidth = progressEndX - progressStartX;

                if (progressWidth > 50) {
                    final float progressBarHeightHalf = progressBarHeight / 2.0f;
                    final float viewHeightHalfMinusProgressBarHeightHalf = viewHeightHalf - progressBarHeightHalf;
                    final float viewHeightHalfPlusProgressBarHeightHalf = viewHeightHalf + progressBarHeightHalf;

                    canvas.drawRoundRect(
                            progressStartX,
                            viewHeightHalfMinusProgressBarHeightHalf,
                            progressEndX,
                            viewHeightHalfPlusProgressBarHeightHalf,
                            progressBarHeightHalf,
                            progressBarHeightHalf,
                            fillBackgroundPaint
                    );

                    final float progressValue = ((float) progress / maxProgress) * progressWidth;
                    canvas.drawRoundRect(
                            progressStartX,
                            viewHeightHalfMinusProgressBarHeightHalf,
                            progressStartX + progressValue,
                            viewHeightHalfPlusProgressBarHeightHalf,
                            progressBarHeightHalf,
                            progressBarHeightHalf,
                            progressPaint
                    );
                }

                canvas.drawText(displayText, textStartX, textY, textPaint);
            }
        }
    }

    /**
     * Custom view for rendering a vertical progress bar with icons and text.
     */
    @SuppressLint("ViewConstructor")
    private static final class VerticalProgressView extends BarProgressView {
        private final float progressBarWidth = toDisplayPixels(3f);
        private final float progressBarHeight;

        VerticalProgressView(Context context, SwipeControlsConfigurationProvider config,
                             boolean isMinimalStyle, int progressColor) {
            super(context, config, isMinimalStyle, progressColor);

            progressBarHeight = getResources().getDisplayMetrics().widthPixels / 3f;
        }

        /**
         * Calculate required height based on content.
         *
         * @return Required height to display all elements.
         */
        private float calculateRequiredHeight() {
            return !isMinimalStyle
                    ? padding + iconSize + padding + progressBarHeight + padding + textPaint.getTextSize() + padding
                    : padding + iconSize + padding + textPaint.getTextSize() + padding;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);

            final int suggestedWidth = MeasureSpec.getSize(widthMeasureSpec);
            final int suggestedHeight = MeasureSpec.getSize(heightMeasureSpec);

            final int requiredHeight = (int) calculateRequiredHeight();
            final int height = Math.min(Math.max(100, requiredHeight), suggestedHeight);

            setMeasuredDimension(suggestedWidth, height);
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            super.onDraw(canvas);

            final float viewWidth = getWidth();
            final float viewHeight = getHeight();
            final float viewWidthHalf = viewWidth / 2;

            final float startY = padding;
            final float iconEndY = startY + iconSize;

            final float textStartY = viewHeight - padding - textPaint.getTextSize() / 2;

            if (icon != null) {
                final float iconX = viewWidthHalf - iconSize / 2;
                icon.setBounds(
                        (int) iconX,
                        (int) startY,
                        (int) (iconX + iconSize),
                        (int) (startY + iconSize)
                );
                icon.draw(canvas);
            }

            textPaint.setTextAlign(Paint.Align.CENTER);

            if (isMinimalStyle) {
                canvas.drawText(displayText, viewWidthHalf, textStartY, textPaint);
            } else {
                final float progressStartY = iconEndY + padding;
                final float progressEndY = textStartY - textPaint.getTextSize() - padding;
                final float progressHeight = progressEndY - progressStartY;

                if (progressHeight > 50) {
                    final float progressBarWidthHalf = progressBarWidth / 2;
                    final float viewWidthHalfMinusProgressBarWidthHalf = viewWidthHalf - progressBarWidthHalf;
                    final float viewWidthHalfPlusProgressBarWidthHalf = viewWidthHalf + progressBarWidthHalf;

                    canvas.drawRoundRect(
                            viewWidthHalfMinusProgressBarWidthHalf,
                            progressStartY,
                            viewWidthHalfPlusProgressBarWidthHalf,
                            progressEndY,
                            progressBarWidthHalf,
                            progressBarWidthHalf,
                            fillBackgroundPaint
                    );

                    final float progressValue = ((float) progress / maxProgress) * progressHeight;
                    canvas.drawRoundRect(
                            viewWidthHalfMinusProgressBarWidthHalf,
                            progressEndY - progressValue,
                            viewWidthHalfPlusProgressBarWidthHalf,
                            progressEndY,
                            progressBarWidthHalf,
                            progressBarWidthHalf,
                            progressPaint
                    );
                }
                canvas.drawText(displayText, viewWidthHalf, textStartY, textPaint);
            }
        }
    }
}
