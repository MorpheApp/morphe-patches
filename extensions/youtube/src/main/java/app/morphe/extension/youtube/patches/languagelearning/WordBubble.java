/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.languagelearning;

import static app.morphe.extension.youtube.videoplayer.LegacyPlayerControlButton.getDialogBackgroundColor;

import android.app.Activity;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.PathShape;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ui.Dim;

/**
 * The word card as a bubble pointing at the word it is about.
 *
 * <p>Nothing is darkened and nothing is blocked. A sheet has to be closed before the line under it
 * can be read again, which turns reading a subtitle into opening and closing a card once per word.
 * This sits over the upper part of the picture instead, clear of the subtitles, and lets the touch
 * that closes it reach whatever was under it, so tapping the next word both closes this card and
 * opens that one.
 */
final class WordBubble {

    /**
     * How wide the bubble is allowed to get, so a long definition wraps rather than reaching
     * across the screen on a tablet.
     */
    private static final int MAXIMUM_WIDTH = Dim.dp(360);

    /**
     * How far the bubble is kept from the edges of the screen and from the word it points at.
     */
    private static final int SCREEN_MARGIN = Dim.dp16;
    private static final int ANCHOR_GAP = Dim.dp4;

    private static final int POINTER_WIDTH = Dim.dp16;
    private static final int POINTER_HEIGHT = Dim.dp8;

    private WordBubble() {
    }

    /**
     * Shows {@code content} in a bubble pointing at {@code anchor}.
     *
     * @param anchor Where the tapped word is on screen, or null to place the bubble centred.
     * @return A handle that takes the bubble away again.
     */
    @Nullable
    static WordCard.Card show(Activity activity, View content, @Nullable Rect anchor,
                              @Nullable Runnable onDismiss) {
        ViewGroup root = activity.findViewById(android.R.id.content);
        if (root == null) {
            Logger.printDebug(() -> "Cannot show a word bubble, there is nothing to put it in");
            return null;
        }

        final int background = getDialogBackgroundColor();

        LinearLayout bubble = new LinearLayout(activity);
        bubble.setOrientation(LinearLayout.VERTICAL);

        // The definition arrives after the card is on screen and is usually longer than what it
        // replaces, so the card has to grow. Scrolling is what keeps that growth from reaching
        // down over the subtitles when there is not enough room above them for all of it.
        ScrollView body = new ScrollView(activity);
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(Dim.dp16);
        shape.setColor(background);
        body.setBackground(shape);
        body.addView(content);
        bubble.addView(body, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        View pointer = makePointer(activity, background);
        bubble.addView(pointer);

        // Touching the bubble is reading it rather than dismissing it, so this one keeps the
        // touch. Everything else is handed on below.
        bubble.setOnTouchListener((view, event) -> true);

        // Sits under the bubble and over everything else, and never keeps a touch: the tap that
        // closes the card goes on to whatever was beneath it, which is how tapping the next word
        // opens its card in the same movement.
        View dismisser = new View(activity);
        Dismisser handle = new Dismisser(root, dismisser, bubble, onDismiss);
        dismisser.setOnTouchListener((view, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                // Posted rather than taken away here: this runs part way through handing the
                // touch out, and removing views from under that would lose the rest of it.
                view.post(handle::dismiss);
            }
            return false;
        });

        root.addView(dismisser, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START);
        bubble.setLayoutParams(params);
        bubble.setVisibility(View.INVISIBLE);
        root.addView(bubble);

        // Placed again before every draw rather than once. What the card says changes when the
        // lookup lands, and a card placed for what it said while waiting is the wrong size and
        // in the wrong place for what it says afterwards.
        Placer placer = new Placer(root, bubble, body, pointer, anchor);
        ViewTreeObserver.OnPreDrawListener onPreDraw = () -> {
            placer.place();
            return true;
        };
        bubble.getViewTreeObserver().addOnPreDrawListener(onPreDraw);
        handle.onPreDraw = onPreDraw;

        return handle;
    }

    /**
     * Keeps the bubble the right size and in the right place as what it says changes.
     *
     * <p>Everything is worked out again before each draw and only written back when it comes out
     * different, so a card that has settled costs a comparison and asks for no further layout.
     */
    private static final class Placer {
        private final ViewGroup root;
        private final View bubble;
        private final View body;
        private final View pointer;
        @Nullable
        private final Rect anchor;

        private int lastWidth = -1;
        private int lastBodyHeight = -1;
        private int lastLeft = -1;
        private int lastTop = -1;
        private int lastPointerLeft = -1;

        Placer(ViewGroup root, View bubble, View body, View pointer, @Nullable Rect anchor) {
            this.root = root;
            this.bubble = bubble;
            this.body = body;
            this.pointer = pointer;
            this.anchor = anchor;
        }

        void place() {
            final int rootWidth = root.getWidth();
            if (rootWidth == 0) {
                return;
            }

            final int width = Math.min(MAXIMUM_WIDTH, rootWidth - 2 * SCREEN_MARGIN);

            final int[] rootOnScreen = new int[2];
            root.getLocationOnScreen(rootOnScreen);

            final int anchorCenterX;
            final int anchorTop;
            if (anchor == null) {
                anchorCenterX = rootWidth / 2;
                anchorTop = root.getHeight() / 2;
            } else {
                anchorCenterX = anchor.centerX() - rootOnScreen[0];
                anchorTop = anchor.top - rootOnScreen[1];
            }

            // Everything between the top of the screen and the word is what there is to work in.
            final int available = anchorTop - SCREEN_MARGIN - ANCHOR_GAP - POINTER_HEIGHT;
            if (available <= 0) {
                return;
            }

            // Measured at the width it will be shown at, so the answer is the height of the text
            // as it will be wrapped rather than as it happens to be wrapped now.
            body.measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            final int bodyHeight = Math.min(body.getMeasuredHeight(), available);

            final int left = clamp(anchorCenterX - width / 2,
                    SCREEN_MARGIN, Math.max(SCREEN_MARGIN, rootWidth - width - SCREEN_MARGIN));
            final int top = anchorTop - bodyHeight - POINTER_HEIGHT - ANCHOR_GAP;

            // The bubble stays on screen even when the word is near an edge, so the pointer moves
            // within it rather than the bubble moving to stay under the word.
            final int pointerLeft = clamp(anchorCenterX - left - POINTER_WIDTH / 2,
                    Dim.dp8, Math.max(Dim.dp8, width - POINTER_WIDTH - Dim.dp8));

            if (width == lastWidth && bodyHeight == lastBodyHeight && left == lastLeft
                    && top == lastTop && pointerLeft == lastPointerLeft) {
                return;
            }
            lastWidth = width;
            lastBodyHeight = bodyHeight;
            lastLeft = left;
            lastTop = top;
            lastPointerLeft = pointerLeft;

            if (body.getLayoutParams() instanceof LinearLayout.LayoutParams params) {
                params.width = width;
                params.height = bodyHeight;
                body.setLayoutParams(params);
            }

            if (bubble.getLayoutParams() instanceof FrameLayout.LayoutParams params) {
                params.width = width;
                params.leftMargin = left;
                params.topMargin = top;
                bubble.setLayoutParams(params);
            }

            if (pointer.getLayoutParams() instanceof LinearLayout.LayoutParams params) {
                params.leftMargin = pointerLeft;
                pointer.setLayoutParams(params);
            }

            bubble.setVisibility(View.VISIBLE);
        }
    }

    /**
     * The triangle under the bubble, which is what makes it point at anything.
     */
    private static View makePointer(Activity activity, int color) {
        Path path = new Path();
        path.moveTo(0, 0);
        path.lineTo(POINTER_WIDTH, 0);
        path.lineTo(POINTER_WIDTH / 2f, POINTER_HEIGHT);
        path.close();

        ShapeDrawable triangle = new ShapeDrawable(
                new PathShape(path, POINTER_WIDTH, POINTER_HEIGHT));
        triangle.getPaint().setColor(color);

        View pointer = new View(activity);
        pointer.setBackground(triangle);
        pointer.setLayoutParams(new LinearLayout.LayoutParams(POINTER_WIDTH, POINTER_HEIGHT));
        return pointer;
    }

    private static int clamp(int value, int minimum, int maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

    /**
     * Takes away the two views this card put on screen, and only those two, so that a card opened
     * since is left where it is.
     */
    private static final class Dismisser implements WordCard.Card {
        private final ViewGroup root;
        private final View dismisser;
        private final View bubble;
        @Nullable
        private final Runnable onDismiss;
        private boolean dismissed;

        /**
         * Set once the bubble is on screen, so that what watches it stops watching with it.
         */
        @Nullable
        ViewTreeObserver.OnPreDrawListener onPreDraw;

        Dismisser(ViewGroup root, View dismisser, View bubble, @Nullable Runnable onDismiss) {
            this.root = root;
            this.dismisser = dismisser;
            this.bubble = bubble;
            this.onDismiss = onDismiss;
        }

        @Override
        public void dismiss() {
            if (dismissed) {
                return;
            }
            dismissed = true;

            if (onPreDraw != null) {
                ViewTreeObserver observer = bubble.getViewTreeObserver();
                if (observer.isAlive()) {
                    observer.removeOnPreDrawListener(onPreDraw);
                }
            }

            root.removeView(bubble);
            root.removeView(dismisser);

            if (onDismiss != null) {
                onDismiss.run();
            }
        }
    }
}
