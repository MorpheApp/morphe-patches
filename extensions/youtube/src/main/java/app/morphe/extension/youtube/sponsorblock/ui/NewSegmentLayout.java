/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6374
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.sponsorblock.ui;

import static app.morphe.extension.shared.StringRef.str;
import static app.morphe.extension.shared.settings.preference.ColorPickerPreference.DISABLED_ALPHA;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.StyleSpan;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.ViewAnimations;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.sponsorblock.SponsorBlockUtils;
import app.morphe.extension.youtube.videoplayer.PlayerIcons;

/**
 * Floating panel shown over the player when creating a new SponsorBlock segment.
 * Supports drag-to-reposition; the position is persisted across sessions via
 * {@link Settings#SB_NEW_SEGMENT_PANEL_POSITION} as relative fractions of the parent's
 * dimensions, so it scales correctly across screen rotations and different screen sizes.
 */
public final class NewSegmentLayout extends FrameLayout {
    private static final ColorStateList rippleColorStateList = new ColorStateList(
            new int[][]{new int[]{android.R.attr.state_enabled}},
            new int[]{0x33ffffff} // Ripple effect color (semi-transparent white)
    );

    private static final String NO_TIME_TEXT = "-:--";

    private final TextView startView, endView;
    private final ImageButton previewButton, publishButton;

    final int defaultBottomMargin;
    final int ctaBottomMargin;

    private float dragStartX, dragStartY;
    private float initialTransX, initialTransY;
    private boolean isDragging;
    // Stored squared to compare against squared distance, avoiding sqrt() in the hot path.
    private final int touchSlopSquare;

    public NewSegmentLayout(final Context context) {
        this(context, null);
    }

    public NewSegmentLayout(final Context context, final AttributeSet attributeSet) {
        this(context, attributeSet, 0);
    }

    public NewSegmentLayout(final Context context, final AttributeSet attributeSet, final int defStyleAttr) {
        this(context, attributeSet, defStyleAttr, 0);
    }

    public NewSegmentLayout(final Context context, final AttributeSet attributeSet,
                            final int defStyleAttr, final int defStyleRes) {
        super(context, attributeSet, defStyleAttr, defStyleRes);

        final int touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        touchSlopSquare = touchSlop * touchSlop;

        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        // The same order in all languages, as the seekbar goes from left to right too.
        //noinspection WrongConstant
        row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        row.setPadding(Dim.dp4, Dim.dp4, Dim.dp4, Dim.dp4);
        addView(row);

        startView = addTimeView(row, true);
        endView = addTimeView(row, false);

        addButton(
                row,
                "morphe_sb_backward",
                "morphe_sb_new_segment_rewind",
                () -> VideoInformation.seekToRelative(-Settings.SB_CREATE_NEW_SEGMENT_STEP.get())
        );
        addButton(
                row,
                "morphe_sb_forward",
                "morphe_sb_new_segment_forward",
                () -> VideoInformation.seekToRelative(Settings.SB_CREATE_NEW_SEGMENT_STEP.get())
        );
        previewButton = addButton(
                row,
                "morphe_sb_compare",
                "morphe_sb_new_segment_preview",
                SponsorBlockUtils::onPreviewClicked
        );
        publishButton = addButton(
                row,
                "morphe_sb_publish",
                "morphe_submit",
                SponsorBlockUtils::onPublishClicked
        );

        updateTimes();

        defaultBottomMargin = ResourceUtils.getDimensionPixelSize("brand_interaction_default_bottom_margin");
        ctaBottomMargin = ResourceUtils.getDimensionPixelSize("brand_interaction_cta_bottom_margin");
    }

    /**
     * @param iconName Base name of the icon.
     * @param labelKey String shown when the button is held, and read by accessibility services.
     */
    private static ImageButton addButton(LinearLayout row, String iconName, String labelKey, Runnable onClick) {
        ImageButton button = new ImageButton(row.getContext());
        button.setImageResource(PlayerIcons.id(iconName));
        button.setScaleType(ImageView.ScaleType.FIT_CENTER);
        button.setPadding(Dim.dp6, Dim.dp6, Dim.dp6, Dim.dp6);
        button.setBackground(new RippleDrawable(rippleColorStateList, null, null));
        String label = str(labelKey);
        button.setContentDescription(label);
        button.setTooltipText(label);
        PlayerIcons.setClickListeners(button, v -> onClick.run(), null);
        row.addView(button, new LinearLayout.LayoutParams(Dim.dp40, Dim.dp36));
        return button;
    }

    /**
     * A tap marks the current time of the video, and tap and hold edits the time by hand.
     */
    private static TextView addTimeView(LinearLayout row, boolean isStart) {
        TextView view = new TextView(row.getContext());
        view.setGravity(Gravity.CENTER);
        view.setTextColor(Color.WHITE);
        // Fixed size regardless of the system font size, since the panel has no room to grow.
        view.setTextSize(TypedValue.COMPLEX_UNIT_PX, Dim.dp(13));
        view.setMaxLines(2);
        view.setEllipsize(TextUtils.TruncateAt.END);
        view.setMinWidth(Dim.dp(84));
        view.setMaxWidth(Dim.dp(104));
        view.setPadding(Dim.dp8, 0, Dim.dp8, 0);
        view.setOnClickListener(v -> SponsorBlockUtils.onMarkTimeClicked(isStart));
        view.setOnLongClickListener(v -> {
            SponsorBlockUtils.onEditTimeClicked(isStart);
            return true;
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, Dim.dp36);
        params.setMarginEnd(Dim.dp4);
        row.addView(view, params);
        return view;
    }

    /**
     * Shows the marked times, and which buttons can be used with them.
     */
    void updateTimes() {
        String start = SponsorBlockUtils.getNewSegmentTimeText(true);
        String end = SponsorBlockUtils.getNewSegmentTimeText(false);
        setTime(startView, "morphe_sb_new_segment_mark_start", start);
        setTime(endView, "morphe_sb_new_segment_mark_end", end);

        // The buttons can still be tapped, and then show what is missing.
        previewButton.setAlpha(start != null && end != null ? 1f : DISABLED_ALPHA);
        // Only the start is the time of a highlight.
        publishButton.setAlpha(start != null && (end == null || SponsorBlockUtils.isNewSegmentPreviewed())
                ? 1f : DISABLED_ALPHA);
    }

    private static void setTime(TextView view, String labelKey, @Nullable String time) {
        String label = str(labelKey);
        SpannableStringBuilder text = new SpannableStringBuilder(label)
                .append('\n')
                .append(time == null ? NO_TIME_TEXT : time);
        text.setSpan(new AbsoluteSizeSpan(Dim.dp(11)), 0, label.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(new StyleSpan(Typeface.BOLD), label.length(), text.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        view.setText(text);
    }

    /**
     * Update the layout of this UI control.
     */
    public void updateLayout() {
        final boolean squareLayout = Settings.SB_SQUARE_LAYOUT.get();

        ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) getLayoutParams();
        final int margin = squareLayout
                ? 0
                : SponsorBlockViewController.ROUNDED_LAYOUT_MARGIN;
        params.setMarginStart(margin);
        setLayoutParams(params);

        GradientDrawable backgroundDrawable = new GradientDrawable();
        backgroundDrawable.setColor(ResourceUtils.getColor("skip_ad_button_background_color"));
        final float cornerRadius = squareLayout ? 0f : Dim.dp16;
        backgroundDrawable.setCornerRadius(cornerRadius);
        setBackground(backgroundDrawable);

        for (TextView view : new TextView[]{startView, endView}) {
            view.setBackground(new RippleDrawable(rippleColorStateList,
                    CustomDialog.createRoundedBackground(squareLayout ? 0 : 12, 0x33FFFFFF), null));
        }
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        // Reapply the saved position on every layout change (first load, rotation, resize).
        // Stored as relative fractions, so scaling to the new parent size preserves the
        // panel's proportional location across orientations (e.g. right edge stays right edge).
        // Skip during an active drag to avoid snapping the panel mid-gesture.
        if (changed && !isDragging && getWidth() > 0 && getHeight() > 0) {
            ViewGroup parent = (ViewGroup) getParent();
            if (parent != null && parent.getWidth() > 0 && parent.getHeight() > 0) {
                final long saved = Settings.SB_NEW_SEGMENT_PANEL_POSITION.get();
                // Position is packed as two 32-bit float bit patterns: X fraction in the upper
                // 32 bits, Y fraction in the lower 32 bits. Default 0L -> (0f, 0f) -> no translation.
                setTranslationX(Float.intBitsToFloat((int) (saved >> 32)) * parent.getWidth());
                setTranslationY(Float.intBitsToFloat((int) saved) * parent.getHeight());
                clampTranslationToBounds();
            }
        }
    }

    /**
     * Required when overriding {@link #onTouchEvent} - ensures accessibility services receive click events.
     */
    @Override
    @SuppressWarnings("EmptyMethod")
    public boolean performClick() {
        return super.performClick();
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                dragStartX = ev.getRawX();
                dragStartY = ev.getRawY();
                initialTransX = getTranslationX();
                initialTransY = getTranslationY();
                isDragging = false;
                // Otherwise a fast drag down minimizes the player before the panel starts to move.
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                return false;
            case MotionEvent.ACTION_MOVE:
                return updateDragging(ev);
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                isDragging = false;
                return false;
        }
        return false;
    }

    /**
     * @return If the finger has moved far enough to drag the panel.
     */
    private boolean updateDragging(MotionEvent ev) {
        if (!isDragging) {
            final float dx = ev.getRawX() - dragStartX;
            final float dy = ev.getRawY() - dragStartY;
            isDragging = dx * dx + dy * dy > touchSlopSquare;
        }
        return isDragging;
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                // A tap between the buttons must not reach the player below the panel.
                return true;
            case MotionEvent.ACTION_MOVE:
                if (updateDragging(ev)) {
                    setTranslationX(initialTransX + (ev.getRawX() - dragStartX));
                    setTranslationY(initialTransY + (ev.getRawY() - dragStartY));
                    clampTranslationToBounds();
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (isDragging) {
                    isDragging = false;
                    saveRelativePosition();
                } else {
                    performClick();
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                isDragging = false;
                return true;
        }
        return false;
    }

    /**
     * Clamps the panel's translation so all four edges stay within the parent's bounds,
     * preventing the panel from becoming unreachable after a screen rotation or resize.
     * The panel starts right above the seekbar, and cannot be moved lower, so it never covers the seekbar.
     * No-op if the parent is unavailable or the view has not completed its first layout pass.
     */
    private void clampTranslationToBounds() {
        ViewGroup parent = (ViewGroup) getParent();
        if (parent == null) return;

        final int width = getWidth();
        if (width == 0 || getHeight() == 0) return;

        final int top = getTop();
        final int left = getLeft();
        final float transX = Math.max(-left, Math.min(getTranslationX(), parent.getWidth() - left - width));
        final float transY = Math.max(-top, Math.min(getTranslationY(), 0));
        setTranslationX(transX);
        setTranslationY(transY);
    }

    private void saveRelativePosition() {
        ViewGroup parent = (ViewGroup) getParent();
        if (parent == null || parent.getWidth() == 0 || parent.getHeight() == 0) return;
        // Save as fractions of parent dimensions so the position scales correctly on rotation.
        // & 0xFFFFFFFFL prevents sign extension when widening the Y int bits to long.
        Settings.SB_NEW_SEGMENT_PANEL_POSITION.save(
                (long) Float.floatToIntBits(getTranslationX() / parent.getWidth()) << 32
                        | (Float.floatToIntBits(getTranslationY() / parent.getHeight()) & 0xFFFFFFFFL));
    }

    void showWithAnimation() {
        ViewAnimations.fadeIn(this, 100);
    }

    void hideWithAnimation() {
        ViewAnimations.fadeOut(this, 100);
    }
}
