/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5197
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.ghostplay;

import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.content.Context;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.provider.Settings;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

/**
 * The round Ghost mode icon and the animations of the Ghost mode dialogs and buttons.
 */
public final class GhostTheme {

    // Morphe icon colors.
    private static final int MORPHE_BLUE = 0xFF1E5AA8;
    private static final int MORPHE_TEAL = 0xFF00AFAE;

    private GhostTheme() {
    }

    /**
     * @return Background of the round Ghost mode icon, with the gradient of the Morphe icon while
     *         Ghost mode is on.
     */
    public static Drawable iconBackground(boolean active) {
        if (!active) return CustomDialog.createCircleBackground(ThemeUtils.getDialogFaintColor());

        GradientDrawable circle = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{MORPHE_BLUE, MORPHE_TEAL}
        );
        circle.setShape(GradientDrawable.OVAL);
        return circle;
    }

    public static boolean areAnimationsEnabled(Context context) {
        return Settings.Global.getFloat(context.getContentResolver(),
                Settings.Global.ANIMATOR_DURATION_SCALE, 1.0f) > 0f;
    }

    /**
     * Bounces the ghost icon when Ghost mode is turned on, and shakes it when turned off.
     */
    public static void playCuteGhostBounce(@Nullable View view, boolean active) {
        if (view == null || !areAnimationsEnabled(view.getContext())) return;
        view.animate().cancel();
        if (active) {
            ObjectAnimator floatY = ObjectAnimator.ofFloat(view, View.TRANSLATION_Y, 0f, -Dim.dp(5), Dim.dp(1), 0f);
            floatY.setDuration(420L);
            floatY.setInterpolator(new OvershootInterpolator(1.4f));

            ObjectAnimator wiggle = ObjectAnimator.ofFloat(view, View.ROTATION, 0f, -12f, 10f, -4f, 0f);
            wiggle.setDuration(420L);

            ObjectAnimator popX = ObjectAnimator.ofFloat(view, View.SCALE_X, 0.88f, 1.12f, 1.0f);
            ObjectAnimator popY = ObjectAnimator.ofFloat(view, View.SCALE_Y, 0.88f, 1.12f, 1.0f);
            popX.setDuration(320L);
            popY.setDuration(320L);

            AnimatorSet set = new AnimatorSet();
            set.playTogether(floatY, wiggle, popX, popY);
            set.start();
        } else {
            ObjectAnimator shake = ObjectAnimator.ofFloat(view, View.ROTATION, 0f, -7f, 5f, 0f);
            shake.setDuration(240L);
            shake.setInterpolator(new DecelerateInterpolator());

            ObjectAnimator dip = ObjectAnimator.ofFloat(view, View.TRANSLATION_Y, 0f, Dim.dp(2), 0f);
            dip.setDuration(240L);

            AnimatorSet set = new AnimatorSet();
            set.playTogether(shake, dip);
            set.start();
        }
    }

    /**
     * Nudges the timer icon.
     */
    public static void playTimerNudge(@Nullable View view) {
        if (view == null || !areAnimationsEnabled(view.getContext())) return;
        ObjectAnimator press = ObjectAnimator.ofFloat(view, View.SCALE_Y, 1f, 0.86f, 1.05f, 1f);
        press.setDuration(320L);
        ObjectAnimator tilt = ObjectAnimator.ofFloat(view, View.ROTATION, 0f, 18f, -8f, 0f);
        tilt.setDuration(380L);
        AnimatorSet set = new AnimatorSet();
        set.playTogether(press, tilt);
        set.start();
    }
}
