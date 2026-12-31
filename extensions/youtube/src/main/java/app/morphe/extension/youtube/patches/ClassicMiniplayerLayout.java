/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7303
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.StringRef;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.patches.theme.SeekbarColorPatch;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Contents of the Classic miniplayer, shown over the player. The title and the channel are in a footer
 * below the video, and each button can be placed independently in the footer or over the video.
 */
@SuppressLint("ViewConstructor")
final class ClassicMiniplayerLayout extends FrameLayout {

    private static final int BUTTON_SIZE = Dim.dp40;
    private static final int OVERLAY_BUTTON_PADDING = Dim.dp10;
    private static final int OVERLAY_BUTTON_GAP = Dim.dp4;
    private static final int FOOTER_BUTTON_PADDING = Dim.dp8;
    /**
     * Room the title keeps in a footer that is too narrow for all the buttons.
     */
    private static final int LABELS_MIN_WIDTH = Dim.dp48;
    private static final int PROGRESS_HEIGHT = Dim.dp2;

    private static final int TITLE_COLOR = Color.WHITE;
    private static final int SUBTITLE_COLOR = 0xFFBDBDBD;
    private static final int PROGRESS_COLOR = 0xFFFF3050;
    private static final int RIPPLE_COLOR = 0x50FFFFFF;
    /**
     * Darkens the video behind the overlay buttons.
     */
    private static final int OVERLAY_BUTTON_COLOR = 0x44000000;
    private static final float OVERLAY_BUTTON_ALPHA =
            SeekBarPreference.clampToRange(Settings.MINIPLAYER_CLASSIC_OPACITY) / 100f;
    /**
     * Next and Previous while there is no video to change to.
     */
    private static final float UNAVAILABLE_ALPHA = 0.38f;

    private static final boolean SHOW_NEXT = Settings.MINIPLAYER_CLASSIC_NEXT.get();
    private static final boolean SHOW_PREVIOUS = Settings.MINIPLAYER_CLASSIC_PREVIOUS.get();
    private static final boolean SHOW_PROGRESS = Settings.MINIPLAYER_CLASSIC_PROGRESS.get();

    final TextView title;
    final TextView subtitle;
    final ImageView playPause;
    final ImageView close;
    final ImageView next;
    final ImageView previous;
    private final int footerHeight;
    private final OnTouchListener gesture;
    private final FrameLayout video;
    private final LinearLayout footer;
    private final View progress;
    private final List<ImageView> overlayButtons = new ArrayList<>(4);
    private final List<ClassicMiniplayerButtonPosition> overlayPositions = new ArrayList<>(4);

    /**
     * @param gesture Handles all touches, so a swipe or a resize can also start on a button.
     */
    ClassicMiniplayerLayout(Context context, int footerHeight, OnTouchListener gesture) {
        super(context);
        this.footerHeight = footerHeight;
        this.gesture = gesture;

        video = new FrameLayout(context);
        LayoutParams videoParams = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
        videoParams.bottomMargin = footerHeight;
        addView(video, videoParams);

        footer = new LinearLayout(context);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        addView(footer, new LayoutParams(LayoutParams.MATCH_PARENT, footerHeight, Gravity.BOTTOM));

        LinearLayout labels = new LinearLayout(context);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setPaddingRelative(Dim.dp8, 0, Dim.dp4, 0);
        title = createLabel(context, 14, TITLE_COLOR);
        subtitle = createLabel(context, 12, SUBTITLE_COLOR);
        labels.addView(title, LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        labels.addView(subtitle, LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        footer.addView(labels, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));

        previous = addButton(context, "accessibility_previous", SHOW_PREVIOUS,
                Settings.MINIPLAYER_CLASSIC_PREVIOUS_POSITION.get());
        playPause = addButton(context, "accessibility_play", true,
                Settings.MINIPLAYER_CLASSIC_PLAY_POSITION.get());
        next = addButton(context, "accessibility_next", SHOW_NEXT,
                Settings.MINIPLAYER_CLASSIC_NEXT_POSITION.get());
        close = addButton(context, "accessibility_bottom_sheet_close_button",
                Settings.MINIPLAYER_CLASSIC_CLOSE.get(), Settings.MINIPLAYER_CLASSIC_CLOSE_POSITION.get());

        progress = new View(context);
        progress.setBackgroundColor(
                SeekbarColorPatch.isPatchIncluded() && SeekbarColorPatch.isCustomSeekbarColorEnabled()
                        ? SeekbarColorPatch.getSeekbarColor()
                        : PROGRESS_COLOR);
        progress.setPivotX(0);
        progress.setScaleX(0);
        progress.setVisibility(SHOW_PROGRESS ? VISIBLE : GONE);
        video.addView(progress, new LayoutParams(LayoutParams.MATCH_PARENT, PROGRESS_HEIGHT, Gravity.BOTTOM));
    }

    private static TextView createLabel(Context context, int textSize, int color) {
        TextView label = new TextView(context);
        label.setTextSize(textSize);
        label.setTextColor(color);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        return label;
    }

    /**
     * @param position Where the button is displayed if enabled.
     */
    @SuppressLint("ClickableViewAccessibility")
    private ImageView addButton(Context context, String descriptionName, boolean show,
                                ClassicMiniplayerButtonPosition position) {
        ImageView button = new ImageView(context) {
            @Override
            public boolean onTouchEvent(MotionEvent event) {
                // Not a touch listener, which Android skips for a disabled view.
                return gesture.onTouch(this, event);
            }
        };
        button.setContentDescription(StringRef.str(descriptionName));
        button.setScaleType(ImageView.ScaleType.FIT_CENTER);
        button.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        if (!show) return button;

        GradientDrawable circle = null;
        if (position != ClassicMiniplayerButtonPosition.FOOTER) {
            circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(OVERLAY_BUTTON_COLOR);
            button.setAlpha(OVERLAY_BUTTON_ALPHA);
            // Absolute coordinates keep placements consistent in RTL. Calculated again
            // whenever the video changes size or aspect ratio.
            video.addView(button, new LayoutParams(BUTTON_SIZE, BUTTON_SIZE, Gravity.TOP | Gravity.LEFT));
            overlayButtons.add(button);
            overlayPositions.add(position);
        } else {
            footer.addView(button, BUTTON_SIZE, BUTTON_SIZE);
        }
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(RIPPLE_COLOR), circle, null));
        return button;
    }

    boolean showsQueueButtons() {
        return SHOW_NEXT || SHOW_PREVIOUS;
    }

    void setQueueButtonsAvailable(boolean nextAvailable, boolean previousAvailable) {
        setAvailable(next, nextAvailable);
        setAvailable(previous, previousAvailable);
    }

    private void setAvailable(ImageView button, boolean available) {
        button.setEnabled(available);
        button.setAlpha((button.getParent() == video ? OVERLAY_BUTTON_ALPHA : 1f)
                * (available ? 1f : UNAVAILABLE_ALPHA));
    }

    void setProgress(long time, long length) {
        if (SHOW_PROGRESS) {
            // Scaled, as a new width would lay out the whole page again.
            progress.setScaleX(length <= 0 ? 0 : Math.max(0, Math.min(1, (float) time / length)));
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        // The buttons are smaller if there is no room for them, such as above the keyboard in landscape.
        final int width = MeasureSpec.getSize(widthMeasureSpec);
        final int videoHeight = Math.max(0, MeasureSpec.getSize(heightMeasureSpec) - footerHeight);
        var positions = ClassicMiniplayerButtonPosition.layout(overlayPositions,
                width, videoHeight, BUTTON_SIZE, OVERLAY_BUTTON_GAP);
        for (int i = 0; i < overlayButtons.size(); i++) {
            ImageView button = overlayButtons.get(i);
            var bounds = positions.get(i);
            var params = (LayoutParams) button.getLayoutParams();
            params.width = bounds.size();
            params.height = bounds.size();
            params.leftMargin = bounds.left();
            params.topMargin = bounds.top();
            int padding = Math.min(OVERLAY_BUTTON_PADDING, bounds.size() / 4);
            button.setPadding(padding, padding, padding, padding);
        }

        final int footerButtons = footer.getChildCount() - 1;
        if (footerButtons > 0) {
            fitButtons(footer, Math.max(0, width - LABELS_MIN_WIDTH) / footerButtons, FOOTER_BUTTON_PADDING);
        }

        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }

    private static void fitButtons(ViewGroup parent, int maxSize, int padding) {
        final int size = Math.min(BUTTON_SIZE, maxSize);
        final int fittingPadding = Math.min(padding, size / 4);
        for (int i = 0, count = parent.getChildCount(); i < count; i++) {
            if (parent.getChildAt(i) instanceof ImageView button) {
                ViewGroup.LayoutParams params = button.getLayoutParams();
                params.width = size;
                params.height = size;
                button.setPadding(fittingPadding, fittingPadding, fittingPadding, fittingPadding);
            }
        }
    }
}
