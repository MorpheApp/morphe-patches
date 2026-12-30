/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5997
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.ImageView;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.WindowListeners;

/**
 * Rewind, play and forward buttons of the modern 3 miniplayer for 21.29+.
 * <p>
 * YouTube still creates the buttons and handles their clicks, but never shows rewind and forward,
 * and always puts the play button in the top corner as modern 4 does. Here they are shown in a row
 * along the bottom. Translations are used because they leave the layout of YouTube alone, and both
 * the touch dispatch and the gesture handling of the miniplayer follow them.
 */
final class Modern3MiniplayerControls implements ViewTreeObserver.OnPreDrawListener {

    private static final int REWIND_BUTTON_ID =
            ResourceUtils.getIdIdentifier("modern_miniplayer_rewind_button");
    private static final int FORWARD_BUTTON_ID =
            ResourceUtils.getIdIdentifier("modern_miniplayer_forward_button");
    private static final int PROGRESS_RING_ID =
            ResourceUtils.getIdIdentifier("modern_miniplayer_overlay_circular_progress_bar");

    private static final int BUTTON_GAP = Dim.dp12;
    private static final int BOTTOM_MARGIN = Dim.dp6;

    private static final ColorStateList ICON_TINT = ColorStateList.valueOf(Color.WHITE);

    private final View overlay;
    private final View play;
    private final ImageView rewind;
    private final ImageView forward;
    /**
     * Drawn by YouTube around the play button.
     */
    private final View progressRing;
    /**
     * Background of the play button that rewind and forward have a copy of.
     */
    @Nullable
    private Drawable copiedBackground;

    private Modern3MiniplayerControls(View overlay, View play, ImageView rewind, ImageView forward,
                                      View progressRing) {
        this.overlay = overlay;
        this.play = play;
        this.rewind = rewind;
        this.forward = forward;
        this.progressRing = progressRing;
    }

    /**
     * Called once for each overlay, as YouTube keeps the button after it first looks it up.
     */
    static void bind(View playButton) {
        if (!(playButton.getParent() instanceof View overlay)
                || !(overlay.findViewById(REWIND_BUTTON_ID) instanceof ImageView rewind)
                || !(overlay.findViewById(FORWARD_BUTTON_ID) instanceof ImageView forward)) {
            Logger.printException(() -> "Modern 3 miniplayer buttons not found");
            return;
        }
        View progressRing = overlay.findViewById(PROGRESS_RING_ID);
        if (progressRing == null) {
            Logger.printException(() -> "Modern 3 miniplayer progress ring not found");
            return;
        }

        rewind.setImageTintList(ICON_TINT);
        forward.setImageTintList(ICON_TINT);

        var controls = new Modern3MiniplayerControls(overlay, playButton, rewind, forward, progressRing);
        WindowListeners.addWhileAttached(overlay,
                observer -> observer.addOnPreDrawListener(controls),
                observer -> observer.removeOnPreDrawListener(controls));
    }

    @Override
    public boolean onPreDraw() {
        if (!overlay.isShown()) {
            return true;
        }

        // Zero until the first layout. All of the buttons have the same size.
        final int buttonWidth = play.getWidth();
        final int gap = Math.min(BUTTON_GAP, (overlay.getWidth() - 3 * buttonWidth) / 2);
        // Only the play button fits a very narrow miniplayer, such as of a portrait video.
        final int sideVisibility = gap >= 0 ? View.VISIBLE : View.INVISIBLE;

        show(play, View.VISIBLE);
        show(rewind, sideVisibility);
        show(forward, sideVisibility);
        copyPlayButtonBackground();

        final int step = buttonWidth + gap;
        place(play, 0);
        place(rewind, -step);
        place(forward, step);
        progressRing.setTranslationX(play.getTranslationX());
        progressRing.setTranslationY(play.getTranslationY());

        return true;
    }

    private static void show(View button, int visibility) {
        if (button.getVisibility() != visibility) {
            button.setVisibility(visibility);
        }
        button.setAlpha(1f);
    }

    /**
     * @param offset Distance from the horizontal center of the miniplayer.
     */
    private void place(View button, int offset) {
        final int width = button.getWidth();
        if (width == 0) {
            return;
        }

        final int left = (overlay.getWidth() - width) / 2 + offset;
        final int top = overlay.getHeight() - button.getHeight() - BOTTOM_MARGIN;
        button.setTranslationX(left - button.getLeft());
        button.setTranslationY(top - button.getTop());
    }

    /**
     * YouTube only gives the play button a background that is visible on the video,
     * and can change it after the buttons are created. YouTube fades that background
     * and not the button, so rewind and forward also follow its alpha.
     */
    private void copyPlayButtonBackground() {
        Drawable background = play.getBackground();
        if (background == null) {
            return;
        }

        if (background != copiedBackground) {
            copiedBackground = background;

            Drawable.ConstantState state = background.getConstantState();
            if (state != null) {
                copyPlayButtonBackground(rewind, state);
                copyPlayButtonBackground(forward, state);
            }
        }

        final int alpha = background.getAlpha();
        rewind.getBackground().setAlpha(alpha);
        forward.getBackground().setAlpha(alpha);
    }

    private void copyPlayButtonBackground(View button, Drawable.ConstantState state) {
        button.setBackground(state.newDrawable(button.getResources()).mutate());
        button.setPadding(play.getPaddingLeft(), play.getPaddingTop(),
                play.getPaddingRight(), play.getPaddingBottom());
    }
}
