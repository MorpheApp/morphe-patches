/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6841
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.text.TextPaint;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.patches.RenderNextElementsPatch;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.ViewDirection;

/**
 * Shows the dislikes after the icon of the dislike button, in the like and dislike button of the player
 * drawn by RenderNext.
 * <p>
 * RenderNext lays out the button in its native code, and the dislike button has no text. But the like count
 * is measured in Java, so it is measured wider by the room of the dislikes. The separator and the dislike icon,
 * which are after the like count, are then drawn nearer to it, and the dislikes in the room left after the icon.
 * Litho uses none of this.
 */
final class RenderNextDislikeCount {

    /**
     * Element key of the button that has both the like and the dislike button.
     */
    private static final String SEGMENTED_BUTTON_KEY = "Key_SegmentedLikeDislikeButtonVMWithController";

    /**
     * Gap between the dislike icon and the dislikes.
     */
    private static final int COUNT_START_MARGIN = Dim.dp4;

    /**
     * Added after the dislikes. The app leaves less space after an icon than after a text, so without it
     * the dislikes are nearer to the end of the button than the texts of the other buttons.
     */
    private static final int COUNT_END_MARGIN = Dim.dp(5);

    /**
     * The room for the dislikes in the like count of an element.
     *
     * @param width The width added to the like count.
     * @param paint The paint of the like count.
     */
    private record CountRoom(String dislikes, int width, TextPaint paint) {
    }

    /**
     * RenderNext node tree processor that draws the button -> the room for the dislikes of the button.
     */
    private static final Map<Object, CountRoom> countRooms = Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * RenderNext root view -> the button it draws. Main thread only.
     */
    private static final Map<View, SegmentedButton> segmentedButtons = new WeakHashMap<>();

    private RenderNextDislikeCount() {
    }

    /**
     * Called by the thread that lays out a RenderNext element, when the like count of its button is measured.
     *
     * @param dislikes The dislikes of the opened video, or null if not known yet.
     * @return The width to add to the like count.
     */
    static int measureRoom(Object processor, TextPaint numberPaint, @Nullable String dislikes) {
        TextPaint paint = new TextPaint(numberPaint);
        final int width = dislikes == null
                ? 0
                : COUNT_START_MARGIN + (int) Math.ceil(paint.measureText(dislikes)) + COUNT_END_MARGIN;
        countRooms.put(processor, new CountRoom(dislikes == null ? "" : dislikes, width, paint));
        return width;
    }

    /**
     * Called when a RenderNext root view, or a view in it, is laid out.
     */
    static void onLayout(ViewGroup root) {
        if (!countRooms.isEmpty() && !segmentedButtons.containsKey(root) && getCountRoom(root) != null) {
            segmentedButtons.put(root, new SegmentedButton(root));
        }
    }

    @Nullable
    private static CountRoom getCountRoom(ViewGroup root) {
        Object processor = RenderNextElementsPatch.getRootViewProcessor(root);
        return processor == null ? null : countRooms.get(processor);
    }

    /**
     * @return The gap before the like count drawn by the paint unit. The like count is drawn in the center
     *         of its bounds, but the room for the dislikes is only after it.
     */
    static float getNumberOffset(Object unit, float offset) {
        for (SegmentedButton button : segmentedButtons.values()) {
            if (button.numberUnit == unit) {
                return button.rightToLeft ? 2 * offset : 0;
            }
        }
        return offset;
    }

    /**
     * @return If the paint unit is drawn by {@link SegmentedButton}, and RenderNext must not draw it.
     */
    static boolean isDrawnElsewhere(Object unit) {
        for (SegmentedButton button : segmentedButtons.values()) {
            if (!button.drawingMovedUnits && button.movedUnits.contains(unit)) {
                return true;
            }
        }
        return false;
    }

    /**
     * RenderNext finds the touched button by the bounds of its native code, so the touches of the dislike icon,
     * which is drawn nearer to the like count, are moved to where these bounds are.
     *
     * @return If the touch was handled.
     */
    static boolean onTouch(ViewGroup root, MotionEvent event) {
        SegmentedButton button = segmentedButtons.isEmpty() ? null : segmentedButtons.get(root);
        return button != null && button.onTouch(event);
    }

    private static final class SegmentedButton extends Drawable
            implements ViewTreeObserver.OnPreDrawListener, View.OnAttachStateChangeListener {
        private final ViewGroup root;
        /**
         * The view that draws the button, or null if RenderNext has not added it yet.
         */
        @Nullable
        private ViewGroup host;
        /**
         * The like count.
         */
        @Nullable
        Object numberUnit;
        /**
         * The separator and the dislike icon, which are drawn by this drawable.
         */
        List<Object> movedUnits = Collections.emptyList();
        boolean drawingMovedUnits;
        boolean rightToLeft;
        /**
         * Where the button of the dislikes starts for RenderNext.
         */
        private int separatorEdge;
        /**
         * The side of the dislike icon that the dislikes are drawn at, once the icon is moved.
         */
        private int iconEdge;
        /**
         * The top of the like count.
         */
        private int numberTop;
        @Nullable
        private CountRoom room;
        private String dislikes = "";
        /**
         * The dislikes that the like count was last measured again for.
         */
        private String relayoutDislikes = "";
        /**
         * If the current touch started on the dislike icon, outside the bounds that RenderNext has for it.
         */
        private boolean touchMoved;
        private boolean movingTouch;

        SegmentedButton(ViewGroup root) {
            this.root = root;
            root.addOnAttachStateChangeListener(this);
            if (root.isAttachedToWindow()) {
                onViewAttachedToWindow(root);
            }
        }

        @Override
        public void onViewAttachedToWindow(@NonNull View view) {
            root.getViewTreeObserver().addOnPreDrawListener(this);
        }

        @Override
        public void onViewDetachedFromWindow(@NonNull View view) {
            root.getViewTreeObserver().removeOnPreDrawListener(this);
            root.removeOnAttachStateChangeListener(this);
            clear();
            segmentedButtons.remove(root);
        }

        private void clear() {
            if (host != null) {
                host.getOverlay().remove(this);
                host = null;
            }
            numberUnit = null;
            movedUnits = Collections.emptyList();
            room = null;
        }

        /**
         * RenderNext can change what it draws at any time, such as the dislike icon after a vote.
         */
        @Override
        public boolean onPreDraw() {
            try {
                update();
            } catch (Exception ex) {
                Logger.printException(() -> "SegmentedButton update failure", ex);
            }
            return true;
        }

        private void update() {
            CountRoom newRoom = getCountRoom(root);
            ViewGroup newHost = newRoom == null ? null : findHost(root, false);
            if (newHost != host) {
                clear();
                if (newHost != null) {
                    host = newHost;
                    newHost.getOverlay().add(this);
                }
            }
            if (newHost == null) {
                return;
            }

            findUnits(newHost, newRoom.width);
            setBounds(0, 0, newHost.getWidth(), newHost.getHeight());

            // The dislikes change with the vote, and can be fetched after the like count was measured.
            String newDislikes = ReturnYouTubeDislikePatch.getOpenedVideoDislikes();
            if (newDislikes == null) {
                newDislikes = newRoom.dislikes;
            }
            if (newRoom != room || !newDislikes.equals(dislikes)) {
                room = newRoom;
                dislikes = newDislikes;
                RenderNextElementsPatch.invalidateWithLayers(newHost);
            }
            if (numberUnit != null && !newDislikes.equals(newRoom.dislikes) && !newDislikes.equals(relayoutDislikes)) {
                relayoutDislikes = newDislikes;
                RenderNextElementsPatch.relayoutText(newHost, numberUnit);
            }
        }

        /**
         * @return The view that draws the like count and the dislike icon.
         */
        @Nullable
        private static ViewGroup findHost(ViewGroup group, boolean inButton) {
            if (inButton && !RenderNextElementsPatch.getDrawnImages(group).isEmpty()) {
                return group;
            }
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                if (group.getChildAt(i) instanceof ViewGroup child) {
                    String keyPath = RenderNextElementsPatch.getElementKeyPath(child);
                    ViewGroup host = findHost(child, inButton
                            || (keyPath != null && keyPath.contains(SEGMENTED_BUTTON_KEY)));
                    if (host != null) {
                        return host;
                    }
                }
            }
            return null;
        }

        /**
         * The button draws, in order: the background of the like button, the like icon, the like count,
         * the separator, the background of the dislike button and the dislike icon.
         */
        private void findUnits(ViewGroup host, int roomWidth) {
            numberUnit = null;
            Rect number = null;
            List<Object> units = RenderNextElementsPatch.getDrawnUnits(host);
            for (Object unit : units) {
                if (RenderNextElementsPatch.isRollingNumber(unit)) {
                    numberUnit = unit;
                    number = RenderNextElementsPatch.getBounds(host, unit);
                    break;
                }
            }
            if (number == null || roomWidth == 0) {
                movedUnits = Collections.emptyList();
                return;
            }

            rightToLeft = ViewDirection.isRightToLeft(host);
            List<Object> newMovedUnits = new ArrayList<>(2);
            Rect icon = null;
            for (RenderNextElementsPatch.DrawnImage image : RenderNextElementsPatch.getDrawnImages(host)) {
                if (isAfter(image.bounds(), number)) {
                    newMovedUnits.add(image.unit());
                    icon = image.bounds();
                }
            }
            if (icon == null) {
                movedUnits = Collections.emptyList();
                return;
            }
            numberTop = number.top;
            separatorEdge = rightToLeft ? icon.right : icon.left;
            for (Object unit : units) {
                Rect bounds = RenderNextElementsPatch.getBounds(host, unit);
                // Between the like count and the icon, unlike the background of the dislike button.
                if (unit != numberUnit && isAfter(bounds, number) && isAfter(icon, bounds)) {
                    newMovedUnits.add(unit);
                    separatorEdge = rightToLeft ? bounds.right : bounds.left;
                }
            }
            iconEdge = rightToLeft ? icon.left + roomWidth : icon.right - roomWidth;
            movedUnits = newMovedUnits;
        }

        private boolean isAfter(Rect bounds, Rect other) {
            return rightToLeft
                    ? bounds.right <= other.left
                    : bounds.left >= other.right;
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            CountRoom currentRoom = room;
            if (currentRoom == null || movedUnits.isEmpty()) {
                return;
            }

            final int saveCount = canvas.save();
            canvas.translate(rightToLeft ? currentRoom.width : -currentRoom.width, 0);
            drawingMovedUnits = true;
            try {
                for (Object unit : movedUnits) {
                    RenderNextElementsPatch.drawUnit(unit, canvas);
                }
            } finally {
                drawingMovedUnits = false;
                canvas.restoreToCount(saveCount);
            }

            TextPaint paint = currentRoom.paint;
            paint.setTextAlign(rightToLeft ? Paint.Align.RIGHT : Paint.Align.LEFT);
            // The baseline of the like count, which the app draws from the top of its bounds.
            final float baseline = numberTop - paint.getFontMetrics().top;
            canvas.drawText(dislikes, iconEdge + (rightToLeft ? -COUNT_START_MARGIN : COUNT_START_MARGIN),
                    baseline, paint);
        }

        boolean onTouch(MotionEvent event) {
            if (movingTouch || host == null || room == null || movedUnits.isEmpty()) {
                return false;
            }
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                Rect position = new Rect();
                root.offsetDescendantRectToMyCoords(host, position);
                final float x = event.getX() - position.left;
                touchMoved = rightToLeft
                        ? x > separatorEdge && x <= separatorEdge + room.width
                        : x < separatorEdge && x >= separatorEdge - room.width;
            }
            if (!touchMoved) {
                return false;
            }

            MotionEvent moved = MotionEvent.obtain(event);
            moved.offsetLocation(rightToLeft ? -room.width : room.width, 0);
            movingTouch = true;
            try {
                return root.dispatchTouchEvent(moved);
            } finally {
                movingTouch = false;
                moved.recycle();
            }
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
        }

        @Deprecated
        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
