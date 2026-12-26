/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6988
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches.captions;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.ui.Dim;

/**
 * Shows two lines of captions on the video, or a status message above the bottom of the window.
 */
final class LiveCaptionsOverlay extends LiveCaptionsVideoView<TextView> {

    interface WidthListener {
        void onWidthChanged(float availableWidth);
    }

    interface FrameTickListener {
        void onFrameTick(View video, Rect visibleRect);
    }

    private static final float BOTTOM_MARGIN_FRACTION = 0.24f;
    private static final float MAX_WIDTH_FRACTION = 0.88f;
    private static final float VIDEO_MAX_WIDTH_FRACTION = 0.90f;
    private static final float MAX_WIDTH_DP = 560f;
    private static final float CORNER_RADIUS_DP = 12f;
    private static final float PAD_H_DP = 12f;
    private static final float PAD_V_DP = 8f;
    private static final float TEXT_SIZE_SP = 16f;
    private static final float NARROW_TEXT_SIZE_SP = 14f;
    private static final float NARROW_VIDEO_DP = 280f;
    private static final float VIDEO_MARGIN_BOTTOM_DP = 12f;
    private static final float FULLSCREEN_SIDE_MARGIN_DP = 12f;
    private static final float FULLSCREEN_RIGHT_RESERVE_DP = 64f;
    private static final float FEED_BOTTOM_FLOOR_FRACTION = 0.15f;
    private static final int BACKGROUND_COLOR = 0xCC000000;

    private final TextPaint fallbackPaint = new TextPaint();

    @Nullable
    private WidthListener widthListener;
    @Nullable
    private FrameTickListener frameTickListener;
    private boolean hasContent;
    private boolean isStatus;
    private boolean relayoutPosted;
    private String line1 = "";
    private String line2 = "";
    private String statusText = "";
    @Nullable
    private String lastRenderedText;
    private int currentWidth;
    private int currentHeight;
    private int appliedMaxWidth;
    private float appliedTextSizeSp = TEXT_SIZE_SP;
    private int targetMaxWidth;
    private float targetTextSizeSp = TEXT_SIZE_SP;

    private final View.OnLayoutChangeListener layoutListener =
            (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                final int w = right - left;
                final int h = bottom - top;
                if (w > 0 && h > 0 && (w != currentWidth || h != currentHeight)) {
                    currentWidth = w;
                    currentHeight = h;
                    applyLayoutParams();
                    render();
                }
            };

    private final View.OnLayoutChangeListener captionLayoutListener =
            (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                if (hasContent && !isStatus) {
                    positionOnVideo(false);
                }
            };

    @Override
    void onPreDraw() {
        if (hasContent && !isStatus) {
            positionOnVideo(true);
        }
    }

    private final Runnable relayoutRunnable = () -> {
        relayoutPosted = false;
        TextView tv = view;
        if (tv == null || !hasContent || isStatus) {
            return;
        }
        if (applyTargetSize(tv)) {
            WidthListener listener = widthListener;
            if (listener != null) {
                listener.onWidthChanged(getCaptionAvailableWidth());
            }
            render();
            positionOnVideo(false);
        }
    };

    void setWidthListener(@Nullable WidthListener listener) {
        widthListener = listener;
    }

    void setFrameTickListener(@Nullable FrameTickListener listener) {
        frameTickListener = listener;
    }

    float measureText(String text) {
        if (text == null || text.isEmpty()) {
            return 0f;
        }
        TextView tv = view;
        if (tv != null) {
            return tv.getPaint().measureText(text);
        }
        return fallbackPaint.getTextSize() > 0f ? fallbackPaint.measureText(text) : 0f;
    }

    float getCaptionAvailableWidth() {
        Activity activity = getActivity();
        int width = appliedMaxWidth;
        if (width <= 0 && activity != null) {
            width = computeStatusMaxWidth(activity, currentWidth);
        }
        return Math.max(0, width - Dim.dp(PAD_H_DP) * 2);
    }

    void onActivityResumed(Activity activity) {
        if (!isUsable(activity)) {
            return;
        }
        updateFallbackTextSize(activity);
        setActivity(activity);
        if (hasContent) {
            attachIfNeeded();
            updatePreDrawRegistration();
            render();
            if (!isStatus) {
                positionOnVideo(true);
            }
        }
    }

    void setCaption(String firstLine, String secondLine) {
        line1 = firstLine != null ? firstLine : "";
        line2 = secondLine != null ? secondLine : "";
        statusText = "";
        final boolean modeChanged = isStatus;
        isStatus = false;
        hasContent = !line1.isEmpty() || !line2.isEmpty();
        if (!hasContent) {
            lastRenderedText = null;
            detachView();
            return;
        }
        attachIfNeeded();
        if (view == null) {
            return;
        }
        if (modeChanged) {
            lastRenderedText = null;
            applyLayoutParams();
        }
        updatePreDrawRegistration();
        positionOnVideo(true);
        applyTargetSize(view);
        render();
        positionOnVideo(false);
    }

    void showStatus(String message) {
        String trimmed = message != null ? message.trim() : "";
        if (trimmed.isEmpty()) {
            return;
        }
        line1 = "";
        line2 = "";
        statusText = trimmed;
        final boolean modeChanged = !isStatus;
        isStatus = true;
        hasContent = true;
        attachIfNeeded();
        updatePreDrawRegistration();
        if (modeChanged) {
            lastRenderedText = null;
            applyLayoutParams();
        }
        if (view != null) {
            view.setTranslationX(0f);
            view.setTranslationY(0f);
            view.setVisibility(View.VISIBLE);
        }
        render();
    }

    void hide() {
        hasContent = false;
        isStatus = false;
        line1 = "";
        line2 = "";
        statusText = "";
        lastRenderedText = null;
        detachView();
    }

    @Override
    void createView(Activity activity, ViewGroup decorGroup) {
        TextView tv = createTextView(activity);
        view = tv;
        currentWidth = decorGroup.getWidth();
        currentHeight = decorGroup.getHeight();
        if (currentWidth <= 0 || currentHeight <= 0) {
            DisplayMetrics dm = activity.getResources().getDisplayMetrics();
            currentWidth = dm.widthPixels;
            currentHeight = dm.heightPixels;
        }
        appliedTextSizeSp = TEXT_SIZE_SP;
        targetTextSizeSp = TEXT_SIZE_SP;
        updateFallbackTextSize(activity);
        appliedMaxWidth = computeStatusMaxWidth(activity, currentWidth);
        targetMaxWidth = appliedMaxWidth;
        decorGroup.addOnLayoutChangeListener(layoutListener);
        tv.addOnLayoutChangeListener(captionLayoutListener);
        if (isStatus) {
            tv.setGravity(Gravity.CENTER_HORIZONTAL);
            tv.setMaxWidth(appliedMaxWidth);
            decorGroup.addView(tv, makeLayoutParams(activity, currentHeight, true, 0, 0));
        } else {
            tv.setGravity(Gravity.START | Gravity.TOP);
            decorGroup.addView(tv, makeLayoutParams(activity, currentHeight, false, appliedMaxWidth, computeCaptionHeight(tv)));
            tv.setVisibility(View.INVISIBLE);
        }
        lastRenderedText = null;
        decorGroup.bringChildToFront(tv);
    }

    @Override
    void detachView() {
        relayoutPosted = false;
        lastRenderedText = null;
        View decor = getDecor();
        if (decor != null) {
            decor.removeOnLayoutChangeListener(layoutListener);
        }
        if (view != null) {
            view.removeCallbacks(relayoutRunnable);
            view.removeOnLayoutChangeListener(captionLayoutListener);
        }
        super.detachView();
    }

    private void updatePreDrawRegistration() {
        if (hasContent && !isStatus) {
            registerPreDraw();
        } else {
            unregisterPreDraw();
        }
    }

    private void positionOnVideo(boolean allowSearch) {
        TextView tv = view;
        View decor = getDecor();
        if (tv == null || decor == null || isStatus) {
            return;
        }
        int windowW = decor.getWidth();
        int windowH = decor.getHeight();
        if (windowW > 0 && windowH > 0) {
            currentWidth = windowW;
            currentHeight = windowH;
        } else {
            windowW = currentWidth;
            windowH = currentHeight;
        }

        final boolean fullScreen = isFullScreen();
        View video = videoFinder.resolve(decor, allowSearch, fullScreen, videoRect);
        if (video == null) {
            setVisible(false);
            return;
        }
        if (allowSearch) {
            FrameTickListener tick = frameTickListener;
            if (tick != null) {
                tick.onFrameTick(video, videoRect);
            }
        }

        final int videoW = videoRect.width();
        final int videoH = videoRect.height();
        final int rangeLeft;
        final int rangeRight;
        final int desiredMaxWidth;
        if (fullScreen) {
            final int sidePad = Dim.dp(FULLSCREEN_SIDE_MARGIN_DP);
            rangeLeft = videoRect.left + sidePad;
            rangeRight = Math.min(videoRect.right - sidePad, windowW - Dim.dp(FULLSCREEN_RIGHT_RESERVE_DP));
            final int rangeW = Math.max(0, rangeRight - rangeLeft);
            desiredMaxWidth = Math.min(rangeW, Dim.dp(MAX_WIDTH_DP));
        } else {
            rangeLeft = videoRect.left;
            rangeRight = videoRect.right;
            desiredMaxWidth = Math.min(Math.round(videoW * VIDEO_MAX_WIDTH_FRACTION), Dim.dp(MAX_WIDTH_DP));
        }
        final float desiredTextSize = videoW < Dim.dp(NARROW_VIDEO_DP) ? NARROW_TEXT_SIZE_SP : TEXT_SIZE_SP;
        targetMaxWidth = desiredMaxWidth;
        targetTextSizeSp = desiredTextSize;
        if ((desiredMaxWidth != appliedMaxWidth || desiredTextSize != appliedTextSizeSp) && !relayoutPosted) {
            relayoutPosted = true;
            tv.post(relayoutRunnable);
        }

        final int tvW = tv.getWidth();
        final int tvH = tv.getHeight();
        if (tvW <= 0 || tvH <= 0) {
            setVisible(false);
            return;
        }

        final int desiredBottom = videoRect.bottom - Dim.dp(VIDEO_MARGIN_BOTTOM_DP);
        final float floorFraction = fullScreen ? BOTTOM_MARGIN_FRACTION : FEED_BOTTOM_FLOOR_FRACTION;
        final int floorBottom = windowH - Math.round(windowH * floorFraction);
        final int bottom = Math.min(desiredBottom, floorBottom);
        final int top = bottom - tvH;
        final int left = rangeLeft + (rangeRight - rangeLeft - tvW) / 2;

        final boolean fits = tvW <= videoW
                && tvH <= videoH
                && left >= videoRect.left
                && left + tvW <= videoRect.right
                && top >= videoRect.top
                && bottom <= videoRect.bottom;
        if (!fits) {
            setVisible(false);
            return;
        }

        showAt(left, top);
    }

    private void applyLayoutParams() {
        TextView tv = view;
        if (tv == null) {
            return;
        }
        Context ctx = tv.getContext();
        if (isStatus) {
            appliedMaxWidth = computeStatusMaxWidth(ctx, currentWidth);
            appliedTextSizeSp = TEXT_SIZE_SP;
            targetMaxWidth = appliedMaxWidth;
            targetTextSizeSp = TEXT_SIZE_SP;
            updateFallbackTextSize(ctx);
            tv.setGravity(Gravity.CENTER_HORIZONTAL);
            tv.setMaxWidth(appliedMaxWidth);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, TEXT_SIZE_SP);
            tv.setTranslationX(0f);
            tv.setTranslationY(0f);
            tv.setLayoutParams(makeLayoutParams(ctx, currentHeight, true, 0, 0));
        } else {
            tv.setGravity(Gravity.START | Gravity.TOP);
            tv.setLayoutParams(makeLayoutParams(ctx, currentHeight, false, appliedMaxWidth, computeCaptionHeight(tv)));
        }
        tv.bringToFront();
    }

    /**
     * @return If the size of the caption box or of its text changed.
     */
    private boolean applyTargetSize(TextView tv) {
        boolean changed = false;
        if (targetMaxWidth > 0 && targetMaxWidth != appliedMaxWidth) {
            appliedMaxWidth = targetMaxWidth;
            changed = true;
        }
        if (targetTextSizeSp != appliedTextSizeSp) {
            appliedTextSizeSp = targetTextSizeSp;
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, appliedTextSizeSp);
            updateFallbackTextSize(tv.getContext());
            changed = true;
        }
        if (changed) {
            applyCaptionBoxSize(tv);
        }
        return changed;
    }

    private void applyCaptionBoxSize(TextView tv) {
        ViewGroup.LayoutParams lp = tv.getLayoutParams();
        final int h = computeCaptionHeight(tv);
        if (lp != null && (lp.width != appliedMaxWidth || lp.height != h)) {
            lp.width = appliedMaxWidth;
            lp.height = h;
            tv.setLayoutParams(lp);
        }
    }

    private void updateFallbackTextSize(Context context) {
        fallbackPaint.setTextSize(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP,
                appliedTextSizeSp,
                context.getResources().getDisplayMetrics()));
    }

    private static int computeCaptionHeight(TextView tv) {
        return tv.getLineHeight() * 2 + tv.getPaddingTop() + tv.getPaddingBottom();
    }

    private void render() {
        TextView tv = view;
        if (tv == null || !hasContent) {
            return;
        }
        if (isStatus) {
            tv.setMaxLines(3);
            if (!statusText.equals(lastRenderedText)) {
                lastRenderedText = statusText;
                tv.setText(statusText);
            }
            return;
        }
        tv.setMaxLines(2);
        final int availWidth = Math.max(0, appliedMaxWidth - tv.getPaddingLeft() - tv.getPaddingRight());
        String first = ellipsizeLine(line1, tv.getPaint(), availWidth);
        String second = ellipsizeLine(line2, tv.getPaint(), availWidth);
        String combined = second.isEmpty() ? first : first + "\n" + second;
        if (!combined.equals(lastRenderedText)) {
            lastRenderedText = combined;
            tv.setText(combined);
        }
    }

    private static String ellipsizeLine(String line, TextPaint paint, int availWidth) {
        if (line.isEmpty() || availWidth <= 0) {
            return line;
        }
        if (paint.measureText(line) <= availWidth) {
            return line;
        }
        return TextUtils.ellipsize(line, paint, availWidth, TextUtils.TruncateAt.END).toString();
    }

    private static TextView createTextView(Context context) {
        TextView tv = new TextView(context);
        tv.setClickable(false);
        tv.setFocusable(false);
        tv.setFocusableInTouchMode(false);
        tv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, TEXT_SIZE_SP);
        tv.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        tv.setGravity(Gravity.START | Gravity.TOP);
        tv.setIncludeFontPadding(false);
        tv.setMaxLines(2);
        final int padH = Dim.dp(PAD_H_DP);
        final int padV = Dim.dp(PAD_V_DP);
        tv.setPadding(padH, padV, padH, padV);
        tv.setElevation(Dim.dp16);

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(BACKGROUND_COLOR);
        bg.setCornerRadius(Dim.dp(CORNER_RADIUS_DP));
        tv.setBackground(bg);
        return tv;
    }

    private static ViewGroup.LayoutParams makeLayoutParams(
            Context context,
            int height,
            boolean status,
            int width,
            int captionHeight) {
        if (!status) {
            return new FrameLayout.LayoutParams(
                    width,
                    captionHeight,
                    Gravity.TOP | Gravity.LEFT);
        }
        if (height <= 0) {
            DisplayMetrics dm = context.getResources().getDisplayMetrics();
            height = dm.heightPixels;
        }
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = Math.round(height * BOTTOM_MARGIN_FRACTION);
        return lp;
    }

    private static int computeStatusMaxWidth(Context context, int windowWidth) {
        final int w = windowWidth > 0 ? windowWidth : context.getResources().getDisplayMetrics().widthPixels;
        return Math.min(Math.round(w * MAX_WIDTH_FRACTION), Dim.dp(MAX_WIDTH_DP));
    }
}
