/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7303
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import app.morphe.extension.shared.StringRef;
import app.morphe.extension.shared.ui.Dim;

/** Contents of the Classic miniplayer. The native watch player owns playback and video rendering. */
final class ClassicMiniplayerLayout extends FrameLayout {
    final TextView title;
    final TextView subtitle;
    final ImageView playPause;
    final ImageView close;
    final ControlButton next;
    final ControlButton previous;
    private final LinearLayout footer;
    private final FrameLayout video;
    private final View progress;
    private final int footerHeight;
    private final float overlayAlpha;
    private final boolean nextCorner;
    private final boolean showProgress;
    private float fraction;

    ClassicMiniplayerLayout(Context context, int footerHeight,
                            boolean showNext, boolean showClose, boolean playCorner,
                            boolean closeCorner, boolean nextCorner, boolean showPrevious,
                            boolean showProgress, int opacity) {
        super(context);
        this.footerHeight = footerHeight;
        this.overlayAlpha = ClassicMiniplayerOptions.opacity(opacity);
        this.nextCorner = nextCorner;
        this.showProgress = showProgress;
        setMotionEventSplittingEnabled(false);

        video = new FrameLayout(context);
        video.setMotionEventSplittingEnabled(false);
        LayoutParams videoParams = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
        videoParams.bottomMargin = footerHeight;
        addView(video, videoParams);

        footer = new LinearLayout(context);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.setMotionEventSplittingEnabled(false);
        footer.setBackgroundColor(Color.BLACK);
        addView(footer, new LayoutParams(LayoutParams.MATCH_PARENT, footerHeight, Gravity.BOTTOM));

        LinearLayout labels = new LinearLayout(context);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setGravity(Gravity.CENTER_VERTICAL);
        labels.setPaddingRelative(Dim.dp8, 0, Dim.dp4, 0);
        footer.addView(labels, new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f));
        title = text(context, 14, Color.WHITE);
        subtitle = text(context, 12, 0xFFBDBDBD);
        labels.addView(title, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        labels.addView(subtitle, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        playPause = button(context, "accessibility_play", 0);
        close = button(context, "accessibility_bottom_sheet_close_button", 1);
        next = button(context, "accessibility_next", 2);
        previous = button(context, "accessibility_previous", 3);
        place(playPause, ClassicMiniplayerOptions.position(true, playCorner), Gravity.TOP | Gravity.LEFT);
        place(next, ClassicMiniplayerOptions.position(showNext, nextCorner), Gravity.BOTTOM | Gravity.RIGHT);
        place(close, ClassicMiniplayerOptions.position(showClose, closeCorner), Gravity.TOP | Gravity.RIGHT);
        place(previous, ClassicMiniplayerOptions.position(showPrevious, true), Gravity.BOTTOM | Gravity.LEFT);

        progress = new View(context);
        progress.setBackgroundColor(0xFFFF3050);
        video.addView(progress, new LayoutParams(0, Dim.dp(2), Gravity.BOTTOM | Gravity.LEFT));
        progress.setVisibility(showProgress ? VISIBLE : GONE);
        progress.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    private static TextView text(Context context, int sp, int color) {
        TextView text = new TextView(context);
        text.setTextSize(sp);
        text.setTextColor(color);
        text.setSingleLine(true);
        text.setEllipsize(TextUtils.TruncateAt.END);
        return text;
    }

    private static ControlButton button(Context context, String description, int icon) {
        ControlButton view = new ControlButton(context);
        view.setImageDrawable(new ControlIcon(icon));
        view.setScaleType(ImageView.ScaleType.FIT_CENTER);
        view.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        view.setContentDescription(StringRef.str(description));
        view.setFocusable(true);
        view.setClickable(true);
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), null, null));
        return view;
    }

    // Android skips OnTouchListener for disabled views. Keep unavailable queue
    // controls disabled for accessibility and clicks, while sharing the gesture path.
    static final class ControlButton extends ImageView {
        private OnTouchListener disabledGesture;

        ControlButton(Context context) {
            super(context);
        }

        void setDisabledGesture(OnTouchListener gesture) {
            disabledGesture = gesture;
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (!isEnabled() && disabledGesture != null) {
                return disabledGesture.onTouch(this, event);
            }
            return super.onTouchEvent(event);
        }
    }

    void setDisabledQueueGesture(OnTouchListener gesture) {
        next.setDisabledGesture(gesture);
        previous.setDisabledGesture(gesture);
    }

    private void place(ImageView button, ClassicMiniplayerOptions.Position position, int gravity) {
        switch (position) {
            case HIDDEN -> button.setVisibility(GONE);
            case FOOTER -> footer.addView(button, new LinearLayout.LayoutParams(Dim.dp(40), LayoutParams.MATCH_PARENT));
            case OVERLAY -> {
                GradientDrawable backdrop = new GradientDrawable();
                backdrop.setShape(GradientDrawable.OVAL);
                backdrop.setColor(0x44000000);
                button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x50FFFFFF), backdrop, null));
                button.setAlpha(overlayAlpha);
                video.addView(button, new LayoutParams(Dim.dp(40), Dim.dp(40), gravity));
            }
        }
    }

    void updateActions(boolean nextAvailable, boolean previousAvailable, long time, long duration) {
        next.setEnabled(nextAvailable);
        // Disabled controls still consume taps so they cannot expand the player.
        next.setClickable(true);
        next.setFocusable(nextAvailable);
        next.setAlpha((nextCorner ? overlayAlpha : 1f) * (nextAvailable ? 1f : 0.38f));
        previous.setEnabled(previousAvailable);
        previous.setClickable(true);
        previous.setFocusable(previousAvailable);
        previous.setAlpha(overlayAlpha * (previousAvailable ? 1f : 0.38f));
        float newFraction = ClassicMiniplayerOptions.progress(time, duration);
        if (showProgress && fraction != newFraction) {
            fraction = newFraction;
            progress.requestLayout();
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        int videoHeight = Math.max(0, MeasureSpec.getSize(heightMeasureSpec) - footerHeight);
        int overlaySize = ClassicMiniplayerOptions.cornerSize(width, videoHeight, Dim.dp(40));
        int count = (playPause.getParent() == footer ? 1 : 0)
                + (next.getParent() == footer ? 1 : 0) + (close.getParent() == footer ? 1 : 0);
        int footerSize = ClassicMiniplayerOptions.footerSize(width, count, Dim.dp(40), Dim.dp(48));
        for (ImageView button : new ImageView[]{playPause, next, close, previous}) {
            if (button.getParent() == video) {
                button.getLayoutParams().width = overlaySize;
                button.getLayoutParams().height = overlaySize;
                int padding = overlaySize / 4;
                if (button.getPaddingLeft() != padding) button.setPadding(padding, padding, padding, padding);
            } else if (button.getParent() == footer) {
                button.getLayoutParams().width = footerSize;
                int padding = Math.min(Dim.dp8, footerSize / 5);
                if (button.getPaddingLeft() != padding) button.setPadding(padding, Dim.dp8, padding, Dim.dp8);
            }
        }
        progress.getLayoutParams().width = Math.round(width * fraction);
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }

    /** Compact, theme-independent glyphs. The play icon is subsequently bound to native playback state. */
    private static final class ControlIcon extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int icon;

        ControlIcon(int icon) {
            this.icon = icon;
            paint.setColor(Color.WHITE);
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override
        public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            int save = canvas.save();
            canvas.translate(bounds.left, bounds.top);
            canvas.scale(bounds.width() / 24f, bounds.height() / 24f);
            if (icon == 1) {
                paint.setStrokeWidth(2.5f);
                canvas.drawLine(6, 6, 18, 18, paint);
                canvas.drawLine(6, 18, 18, 6, paint);
            } else {
                if (icon == 3) {
                    canvas.translate(24, 0);
                    canvas.scale(-1, 1);
                }
                Path path = new Path();
                path.moveTo(5, 4);
                path.lineTo(icon == 0 ? 21 : 17, 12);
                path.lineTo(5, 20);
                path.close();
                canvas.drawPath(path, paint);
                if (icon != 0) canvas.drawRect(18, 4, 21, 20, paint);
            }
            canvas.restoreToCount(save);
        }

        @Override public int getIntrinsicWidth() { return Dim.dp(24); }
        @Override public int getIntrinsicHeight() { return Dim.dp(24); }
        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
