/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6402
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.support.v7.widget.RecyclerView;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import app.morphe.extension.music.patches.animatedartwork.GlassActionButtons;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.PlayerActionBar;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.TranslucentDrawable;
import app.morphe.extension.shared.ui.ViewDirection;
import app.morphe.extension.shared.ui.glass.GlassCapsuleDrawable;

/**
 * Added to the player layout beside the action bar ({@code @id/video_action_bar}), and never shown itself.
 * <p>
 * The action bar is a Litho list, so the view count cannot be one of its items. The list is given
 * padding at its start instead, and the count is drawn there in its overlay, as a capsule with the
 * height of the buttons, where the like button starts without the padding. The list draws its items
 * over its padding, and the capsule moves with its scroll position, so it scrolls with the buttons.
 */
public final class PlayerViewCountView extends View implements ViewTreeObserver.OnGlobalLayoutListener {

    private static final int ACTION_BAR_ID = ResourceUtils.getIdentifier(ResourceType.ID, "video_action_bar");

    @Nullable
    private ViewGroup actionBar;
    @Nullable
    private CountDrawable countDrawable;
    @Nullable
    private String count;
    private boolean loading;

    public PlayerViewCountView(Context context) {
        super(context);
    }

    public PlayerViewCountView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (!PlayerViewCountPatch.ENABLED) {
            return;
        }
        try {
            if (!(getParent() instanceof View parent)
                    || !(parent.findViewById(ACTION_BAR_ID) instanceof ViewGroup bar)) {
                Logger.printDebug(() -> "Action bar not found");
                return;
            }
            actionBar = bar;
            getViewTreeObserver().addOnGlobalLayoutListener(this);
            PlayerViewCountPatch.addView(this);
        } catch (Exception ex) {
            Logger.printException(() -> "onAttachedToWindow failure", ex);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        try {
            if (actionBar != null) {
                actionBar = null;
                getViewTreeObserver().removeOnGlobalLayoutListener(this);
                PlayerViewCountPatch.removeView(this);
                removeDrawable();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onDetachedFromWindow failure", ex);
        }
        super.onDetachedFromWindow();
    }

    @Override
    public void onGlobalLayout() {
        try {
            update();
        } catch (Exception ex) {
            Logger.printException(() -> "onGlobalLayout failure", ex);
        }
    }

    /**
     * @param formattedCount Formatted view count, or null to show none.
     * @param countLoading   If the count is being fetched.
     */
    void setCount(@Nullable String formattedCount, boolean countLoading) {
        count = formattedCount;
        loading = countLoading;
        update();
    }

    /**
     * Follows the list of the action bar, which Litho can replace.
     */
    private void update() {
        ViewGroup bar = actionBar;
        if (bar == null) {
            return;
        }
        CountDrawable drawable = countDrawable;
        if (drawable != null && !isInside(drawable.list, bar)) {
            // Unmounted, and Litho can use the list somewhere else.
            removeDrawable();
            drawable = null;
        }
        // The buttons are briefly not clickable while Litho mounts them again, and the list is not
        // found then. The count is kept, as taking back its room moves the buttons.
        if (PlayerActionBar.findItemsHost(bar) instanceof RecyclerView list
                && (drawable == null || drawable.list != list)) {
            removeDrawable();
            drawable = new CountDrawable(list);
            list.getOverlay().add(drawable);
            countDrawable = drawable;
        }
        if (drawable == null) {
            return;
        }
        drawable.setText(count, loading);
        drawable.layout();
    }

    private static boolean isInside(View view, View ancestor) {
        ViewParent parent = view.getParent();
        while (parent instanceof View parentView) {
            if (parentView == ancestor) {
                return true;
            }
            parent = parentView.getParent();
        }
        return false;
    }

    private void removeDrawable() {
        CountDrawable drawable = countDrawable;
        if (drawable != null) {
            countDrawable = null;
            drawable.setText(null, false);
            drawable.layout();
            drawable.list.getOverlay().remove(drawable);
        }
    }

    private static final class CountDrawable extends TranslucentDrawable {

        private static final float TEXT_SIZE_SP = 14;
        private static final Typeface TYPEFACE = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        private static final int HORIZONTAL_PADDING = Dim.dp16;
        /**
         * The play icon of the view count on thumbnails, an outlined triangle with round corners,
         * about as large as the icons of the other buttons.
         */
        private static final float ICON_SIZE_DP = 18;
        private static final float ICON_WIDTH_OF_HEIGHT = 0.88f;
        private static final float ICON_STROKE_DP = 2;
        private static final int ICON_GAP = Dim.dp12;
        /**
         * Gap between the count and the like button, about as wide as between the buttons.
         */
        private static final int BUTTON_GAP = Dim.dp8;
        private static final int BACKGROUND_ALPHA = 0x1A;
        /**
         * The scroll position of right to left lists is computed from estimates, and can be off by one pixel.
         */
        private static final int SCROLL_ROUNDING = 1;
        private static final boolean GLASS = Settings.GLASS_ACTION_BUTTONS.get();

        final RecyclerView list;
        private final Paint backgroundPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float iconSize;
        private final Path icon = new Path();
        private final RectF capsule = new RectF();
        private final Rect buttonBounds = new Rect();
        private final Rect clickableBounds = new Rect();

        /**
         * Background of the capsule if the action buttons are glass, so the count looks like them.
         */
        @Nullable
        private final GlassCapsuleDrawable glass;

        @Nullable
        private String text;
        private float textWidth;
        private boolean numberShown;

        /**
         * Start padding of the list without the count, and the padding it was last given.
         */
        private int originalPaddingStart;
        private int appliedPaddingStart = -1;
        private boolean originalClipToPadding;

        /**
         * Where the first button starts without the count, from the start of the list,
         * and its top and bottom. Measured only while the list is not scrolled.
         */
        private int buttonStart = -1;
        private int buttonTop;
        private int buttonBottom;
        private int measuredWidth;
        private int measuredHeight;
        private boolean shown;

        CountDrawable(RecyclerView list) {
            this.list = list;
            textPaint.setTypeface(TYPEFACE);
            textPaint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
                    TEXT_SIZE_SP, list.getResources().getDisplayMetrics()));
            iconSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP,
                    ICON_SIZE_DP, list.getResources().getDisplayMetrics());
            iconPaint.setStyle(Paint.Style.STROKE);
            iconPaint.setStrokeJoin(Paint.Join.ROUND);
            iconPaint.setStrokeCap(Paint.Cap.ROUND);
            iconPaint.setStrokeWidth(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP,
                    ICON_STROKE_DP, list.getResources().getDisplayMetrics()));
            glass = GLASS ? GlassActionButtons.createGlass(list) : null;
        }

        /**
         * @param loading If the count is being fetched: a count already shown keeps its room and
         *                is drawn without its number, so the buttons stay where they are.
         */
        void setText(@Nullable String newText, boolean loading) {
            if (newText == null && loading && text != null) {
                numberShown = false;
                return;
            }
            text = newText;
            numberShown = true;
            textWidth = newText == null ? 0 : textPaint.measureText(newText);
        }

        private int capsuleWidth() {
            return HORIZONTAL_PADDING + (int) Math.ceil(iconSize) + ICON_GAP
                    + (int) Math.ceil(textWidth) + HORIZONTAL_PADDING;
        }

        /**
         * Measures the first button and gives the list room for the count, or takes it back.
         */
        void layout() {
            final int paddingStart = list.getPaddingStart();
            if (paddingStart != appliedPaddingStart) {
                // Not changed yet, or Litho set the padding again.
                originalPaddingStart = paddingStart;
                appliedPaddingStart = paddingStart;
                originalClipToPadding = list.getClipToPadding();
            }
            measureFirstButton();

            final boolean show = text != null && buttonStart >= 0 && buttonBottom > buttonTop;
            final int paddingWithCount = originalPaddingStart + (show ? capsuleWidth() + BUTTON_GAP : 0);
            if (paddingWithCount != appliedPaddingStart) {
                final int added = paddingWithCount - appliedPaddingStart;
                appliedPaddingStart = paddingWithCount;
                final boolean atStart = isAtStart();
                list.setPaddingRelative(paddingWithCount, list.getPaddingTop(),
                        list.getPaddingEnd(), list.getPaddingBottom());
                if (atStart) {
                    moveButtons(added);
                }
            }
            // The buttons scroll over the room of the count, as the count scrolls away with them.
            final boolean clipToPadding = !show && originalClipToPadding;
            if (list.getClipToPadding() != clipToPadding) {
                list.setClipToPadding(clipToPadding);
            }

            shown = show;
            setBounds(0, 0, list.getWidth(), list.getHeight());
            invalidateSelf();
        }

        /**
         * The list lays out its buttons again from where they are, so without this it would keep them
         * where they are, scrolling the count out of view. Litho sets the padding again when another
         * song is played, after the buttons are laid out without the count, so they are moved before
         * they are drawn there.
         */
        private void moveButtons(int distance) {
            final int offset = ViewDirection.isRightToLeft(list) ? -distance : distance;
            for (int i = 0, count = list.getChildCount(); i < count; i++) {
                list.getChildAt(i).offsetLeftAndRight(offset);
            }
        }

        /**
         * @return How far the list is scrolled from its first button. The scroll offset of the list
         *         counts from its left, where the last buttons are in right to left layouts, and
         *         is exact while the first button is laid out.
         */
        private int scrollFromStart() {
            final int offset = list.computeHorizontalScrollOffset();
            if (!ViewDirection.isRightToLeft(list)) {
                return offset;
            }
            final int width = list.getWidth() - list.getPaddingLeft() - list.getPaddingRight();
            return list.computeHorizontalScrollRange() - width - offset;
        }

        private boolean isAtStart() {
            return Math.abs(scrollFromStart()) <= SCROLL_ROUNDING;
        }

        /**
         * Measured once for each size of the list, as Litho can mount the buttons again at any time,
         * such as after a like, when they are not where they stay.
         */
        private void measureFirstButton() {
            if ((buttonStart >= 0 && list.getWidth() == measuredWidth && list.getHeight() == measuredHeight)
                    || list.getChildCount() == 0 || !isAtStart()) {
                return;
            }
            View item = list.getChildAt(0);
            buttonBounds.setEmpty();
            addClickableBounds(item);
            if (buttonBounds.isEmpty()) {
                return;
            }

            final int startInList = ViewDirection.isRightToLeft(list)
                    ? list.getWidth() - buttonBounds.right
                    : buttonBounds.left;
            buttonStart = startInList - (appliedPaddingStart - originalPaddingStart);
            buttonTop = buttonBounds.top;
            buttonBottom = buttonBounds.bottom;
            measuredWidth = list.getWidth();
            measuredHeight = list.getHeight();
        }

        /**
         * Adds the bounds of the clickable views of the first item, such as the like and dislike
         * halves of its button, so the button is measured from its outer edge.
         */
        private void addClickableBounds(View view) {
            if (view.getVisibility() != View.VISIBLE) {
                return;
            }
            if (view.isClickable() && view.getWidth() > 0) {
                clickableBounds.set(0, 0, view.getWidth(), view.getHeight());
                list.offsetDescendantRectToMyCoords(view, clickableBounds);
                buttonBounds.union(clickableBounds);
            }
            if (view instanceof ViewGroup group) {
                for (int i = 0, count = group.getChildCount(); i < count; i++) {
                    addClickableBounds(group.getChildAt(i));
                }
            }
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            String drawnText = text;
            if (!shown || drawnText == null) {
                return;
            }

            final boolean rightToLeft = ViewDirection.isRightToLeft(list);
            final int width = capsuleWidth();
            final int start = buttonStart - scrollFromStart();
            final int left = rightToLeft ? list.getWidth() - start - width : start;
            capsule.set(left, buttonTop, left + width, buttonBottom);

            final int foreground = ThemeUtils.getAppForegroundColor();
            if (glass != null) {
                glass.setBounds(left, buttonTop, left + width, buttonBottom);
                glass.draw(canvas);
            } else {
                backgroundPaint.setColor(foreground);
                backgroundPaint.setAlpha(BACKGROUND_ALPHA);
                final float radius = capsule.height() / 2;
                canvas.drawRoundRect(capsule, radius, radius, backgroundPaint);
            }

            // The play icon is not mirrored, as in the playback controls.
            final float centerY = capsule.centerY();
            final float iconLeft = rightToLeft
                    ? capsule.right - HORIZONTAL_PADDING - iconSize
                    : capsule.left + HORIZONTAL_PADDING;
            final float stroke = iconPaint.getStrokeWidth();
            final float iconHeight = iconSize - stroke;
            final float iconWidth = iconHeight * ICON_WIDTH_OF_HEIGHT;
            final float strokeLeft = iconLeft + stroke / 2;
            icon.rewind();
            icon.moveTo(strokeLeft, centerY - iconHeight / 2);
            icon.lineTo(strokeLeft + iconWidth, centerY);
            icon.lineTo(strokeLeft, centerY + iconHeight / 2);
            icon.close();
            iconPaint.setColor(foreground);
            canvas.drawPath(icon, iconPaint);

            final float textLeft = rightToLeft
                    ? iconLeft - ICON_GAP - textWidth
                    : iconLeft + iconSize + ICON_GAP;
            if (!numberShown) {
                return;
            }
            textPaint.setColor(foreground);
            Paint.FontMetrics metrics = textPaint.getFontMetrics();
            canvas.drawText(drawnText, textLeft, centerY - (metrics.ascent + metrics.descent) / 2, textPaint);
        }
    }
}
