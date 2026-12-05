/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3872
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.transition.TransitionValues;
import android.transition.Visibility;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.PopupWindow;

import androidx.annotation.Nullable;

import java.util.Objects;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public final class ForceAnimationsPatch {

    public enum AnimationsMode {
        /**
         * The server decides.
         */
        DEFAULT(null),
        ALWAYS_ON("ANIMATION_DECISION_ON"),
        ALWAYS_OFF("ANIMATION_DECISION_OFF");

        /**
         * Name of the YouTube animation decision this mode uses.
         */
        @Nullable
        private final String decisionName;

        /**
         * The YouTube animation decision constant, looked up on first use.
         */
        @Nullable
        private Enum<?> decision;
        private boolean decisionLookedUp;

        AnimationsMode(@Nullable String decisionName) {
            this.decisionName = decisionName;
        }

        /**
         * @param anyDecision Any constant of the YouTube animation decision enum.
         * @return The decision of this mode, or null to keep the decision of the server.
         */
        @Nullable
        private synchronized Enum<?> getDecision(Enum<?> anyDecision) {
            if (decisionName != null && !decisionLookedUp) {
                decisionLookedUp = true;
                try {
                    for (Enum<?> constant : Objects.requireNonNull(anyDecision.getDeclaringClass().getEnumConstants())) {
                        if (decisionName.equals(constant.name())) {
                            decision = constant;
                            break;
                        }
                    }

                    if (decision == null) {
                        Logger.printException(() -> "Animation decision not found: " + decisionName);
                    }
                } catch (Exception ex) {
                    Logger.printException(() -> "getDecision failure", ex);
                }
            }

            return decision;
        }
    }

    /**
     * Injection point.
     * <p>
     * Decision of YouTube's adaptive animation hints for an animation category, such as the
     * watch transitions, the page transitions or the animated images. The server can throttle
     * or turn off each category, and then the app skips its animations.
     *
     * @param decision The animation decision enum constant.
     */
    public static Object getAnimationDecision(Object decision) {
        AnimationsMode mode = Settings.FORCE_ANIMATIONS.get();
        if (mode == AnimationsMode.DEFAULT || !(decision instanceof Enum<?> original)) {
            return decision;
        }

        Enum<?> forced = mode.getDecision(original);
        return forced != null ? forced : decision;
    }

    /**
     * Injection point.
     * <p>
     * A/B tests that make some animations, such as the page transitions,
     * use their animations without asking for the animation decision.
     */
    public static boolean useAnimationDecision(boolean original) {
        return original || Settings.FORCE_ANIMATIONS.get() != AnimationsMode.DEFAULT;
    }

    /**
     * Fades and zooms in the menu of a floating menu when it opens, with the views of the popup window.
     * The popup window moves when its menu changes size, such as when an item is added after the menu opens,
     * and that stops an animation of the window itself.
     */
    private static final class FloatingMenuEnterTransition extends Visibility {
        private static final long DURATION_MS = 200;
        private static final float START_SCALE = 0.9f;

        FloatingMenuEnterTransition() {
            setMode(MODE_IN);
            setDuration(DURATION_MS);
            setInterpolator(new DecelerateInterpolator());
        }

        @Override
        public Animator onAppear(ViewGroup sceneRoot, View view,
                                 TransitionValues startValues, TransitionValues endValues) {
            Animator animator = ObjectAnimator.ofPropertyValuesHolder(view,
                    PropertyValuesHolder.ofFloat(View.ALPHA, 0, 1),
                    PropertyValuesHolder.ofFloat(View.SCALE_X, START_SCALE, 1),
                    PropertyValuesHolder.ofFloat(View.SCALE_Y, START_SCALE, 1));
            animator.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    // Also when the menu closes before the animation ends.
                    view.setAlpha(1);
                    view.setScaleX(1);
                    view.setScaleY(1);
                }
            });
            return animator;
        }
    }

    /**
     * Injection point.
     * <p>
     * The popup window of a floating menu, such as the menu of a feed video on a tablet, right after it is
     * created. The app shows it without an animation. When the animations are always on, it fades and zooms in
     * when it opens, and fades and zooms out when it closes.
     */
    public static void setFloatingMenuAnimation(PopupWindow popupWindow) {
        try {
            if (Settings.FORCE_ANIMATIONS.get() == AnimationsMode.ALWAYS_ON) {
                popupWindow.setEnterTransition(new FloatingMenuEnterTransition());
                // The window is removed as soon as the menu closes, and the system animates it out.
                popupWindow.setAnimationStyle(ResourceUtils.getIdentifierOrThrow(
                        ResourceType.STYLE, "morphe_floating_menu_animation"));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setFloatingMenuAnimation failure", ex);
        }
    }
}
