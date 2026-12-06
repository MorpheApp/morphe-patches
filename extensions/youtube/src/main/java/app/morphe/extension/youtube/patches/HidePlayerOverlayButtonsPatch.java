/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.DrawableWrapper;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.RelativeLayout;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.function.Consumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public final class HidePlayerOverlayButtonsPatch {

    public static final int FULLSCREEN_HIDDEN_Y_OFFSET = 100000;

    private static final boolean HIDE_AUTOPLAY_BUTTON_ENABLED = Settings.HIDE_AUTOPLAY_BUTTON.get();
    private static final Boolean HIDE_FULLSCREEN_BUTTON_ENABLED = Settings.HIDE_FULLSCREEN_BUTTON.get();

    /**
     * Container of the captions button of the inline player of the feed.
     */
    private static final int INLINE_CAPTIONS_BUTTON_CONTAINER_ID =
            ResourceUtils.getIdentifier(ResourceType.ID, "caption_toggle_container");

    private static final int CONTROL_BUTTONS_BACKGROUND_OPACITY =
            SeekBarPreference.clampToRange(Settings.PLAYER_CONTROL_BUTTONS_BACKGROUND_OPACITY);

    /** At the app default the drawables are left untouched, so the stock look stays exact. */
    private static final boolean CONTROL_BUTTONS_BACKGROUND_OPACITY_CHANGED =
            CONTROL_BUTTONS_BACKGROUND_OPACITY
                    != Settings.PLAYER_CONTROL_BUTTONS_BACKGROUND_OPACITY.defaultValue;

    /**
     * Injection point.
     */
    public static boolean hideAutoplayButton() {
        return HIDE_AUTOPLAY_BUTTON_ENABLED;
    }

    /**
     * Injection point.
     */
    public static int hideCastButton(int original) {
        if (Settings.HIDE_CAST_BUTTON.get()) {
            return View.GONE;
        }

        return original;
    }

    /**
     * Injection point.
     */
    public static void hideCastButton(View parentView) {
        if (!Settings.HIDE_CAST_BUTTON.get()) {
            return;
        }

        hideView(parentView, "media_route_button");
    }

    /**
     * Injection point.
     */
    public static boolean hideCastButton(boolean original) {
        if (Settings.HIDE_CAST_BUTTON.get()) {
            return false;
        }

        return original;
    }

    /**
     * Injection point.
     */
    public static void hideCaptionsButton(ImageView imageView) {
        if (imageView == null) return;

        final boolean hide = Settings.HIDE_CAPTIONS_BUTTON.get();
        imageView.setVisibility(hide ? ImageView.GONE : ImageView.VISIBLE);

        // The inline player of the feed (feed autoplay) shows the button over a round background
        // of its container, which would stay as an empty button.
        if (hide && imageView.getParent() instanceof View container
                && container.getId() == INLINE_CAPTIONS_BUTTON_CONTAINER_ID) {
            container.setVisibility(View.GONE);
        }
    }

    /**
     * Injection point.
     */
    public static void hideCollapseButton(ImageView imageView) {
        if (!Settings.HIDE_COLLAPSE_BUTTON.get()) return;

        // Make the collapse button invisible
        imageView.setImageResource(android.R.color.transparent);
        imageView.setImageAlpha(0);
        imageView.setEnabled(false);

        // Adjust layout params if RelativeLayout
        var layoutParams = imageView.getLayoutParams();
        if (layoutParams instanceof RelativeLayout.LayoutParams) {
            RelativeLayout.LayoutParams lp = new RelativeLayout.LayoutParams(0, 0);
            imageView.setLayoutParams(lp);
        } else {
            Logger.printDebug(() -> "Unknown collapse button layout params: " + layoutParams);
        }
    }

    /**
     * Injection point.
     */
    public static void setTitleAnchorStartMargin(View titleAnchorView) {
        if (!Settings.HIDE_COLLAPSE_BUTTON.get()) return;

        var layoutParams = titleAnchorView.getLayoutParams();
        if (layoutParams instanceof RelativeLayout.LayoutParams relativeParams) {
            relativeParams.setMarginStart(0);
        } else {
            Logger.printDebug(() -> "Unknown title anchor layout params: " + layoutParams);
        }
    }

    private static final boolean HIDE_PLAYER_PREVIOUS_NEXT_BUTTONS_ENABLED
            = Settings.HIDE_PLAYER_PREVIOUS_NEXT_BUTTONS.get();

    /**
     * Injection point.
     */
    public static void hidePreviousNextButtons(View parentView) {
        if (!HIDE_PLAYER_PREVIOUS_NEXT_BUTTONS_ENABLED) {
            return;
        }

        hideView(parentView, "player_control_previous_button_touch_area");
        hideView(parentView, "player_control_next_button_touch_area");
    }


    /**
     * Injection point.
     */
    public static void hideSettingsButton(View parentView) {
        if (!Settings.HIDE_SETTINGS_BUTTON.get()) {
            return;
        }

        hideView(parentView, "player_overflow_button");
    }

    /**
     * Injection point.
     */
    public static ImageView hideFullscreenButton(ImageView imageView) {
        if (!HIDE_FULLSCREEN_BUTTON_ENABLED) {
            return imageView;
        }

        if (LegacyPlayerControlsPatch.RESTORE_OLD_PLAYER_BUTTONS) {
            imageView.setVisibility(View.GONE);
            return null;
        }

        // Cannot remove the button because the bold overlay player buttons
        // rely on the draw updates to control fade in/out.
        // Move the button offscreen so it's not visible anymore.
        imageView.setY(imageView.getY() - FULLSCREEN_HIDDEN_Y_OFFSET);
        return imageView;
    }

    /**
     * Injection point.
     */
    public static View styleControlButtonsBackground(View rootView) {
        try {
            // Each button is an ImageView with a background set to another drawable.
            if (Settings.HIDE_PLAYER_CONTROL_BUTTONS_BACKGROUND.get()) {
                forEachImageViewRecursive(rootView, imageView -> imageView.setBackground(null));
                stylePillBackgrounds(rootView);
            } else if (CONTROL_BUTTONS_BACKGROUND_OPACITY_CHANGED) {
                forEachImageViewRecursive(rootView, imageView -> {
                    Drawable background = imageView.getBackground();
                    if (background != null) {
                        imageView.setBackground(applyControlButtonsBackgroundOpacity(background));
                    }
                });

                stylePillBackgrounds(rootView);
            }

            if (SHADE_CENTER_CONTROL_BUTTONS_ENABLED) {
                forEachImageViewRecursive(rootView, HidePlayerOverlayButtonsPatch::shadeCenterControlButton);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "styleControlButtonsBackground failure", ex);
        }

        return rootView;
    }

    private static final boolean SHADE_CENTER_CONTROL_BUTTONS_ENABLED =
            Settings.SHADE_PLAYER_CENTER_CONTROL_BUTTONS.get()
                    && !Settings.HIDE_PLAYER_CONTROL_BUTTONS_BACKGROUND.get();

    /**
     * The play, previous and next buttons declare the same circle as the buttons around the
     * edges of the player, but it is drawn in a color that shows nothing over a light video.
     * A dark circle is put underneath it, and the original is kept on top for its ripple.
     */
    private static void shadeCenterControlButton(ImageView imageView) {
        GradientDrawable shade = new GradientDrawable();
        shade.setShape(GradientDrawable.OVAL);
        shade.setColor(Color.argb(CONTROL_BUTTONS_BACKGROUND_OPACITY * 255 / 100, 0, 0, 0));

        Drawable original = imageView.getBackground();
        imageView.setBackground(original == null
                ? shade
                : new LayerDrawable(new Drawable[]{shade, original}));
    }

    /**
     * Bottom overlay views that carry the same background as the control buttons,
     * but drawn as a pill instead of a circle.
     */
    private static final String[] PILL_BACKGROUND_RESOURCE_NAMES = {
            "timestamps_container", // Current time and duration.
            "time_bar_chapter_title",
            "time_bar_timeline_title",
    };

    private static class PillBackground {
        private final int id;
        private WeakReference<View> viewRef = new WeakReference<>(null);
        /** ConstantState of the background the opacity was last applied to. */
        @Nullable
        private Drawable.ConstantState backgroundSnapshot;

        PillBackground(String resourceName) {
            id = ResourceUtils.getIdentifier(ResourceType.ID, resourceName);
        }

        /**
         * The timestamps pill is a container nested inside the one carrying the id,
         * and older app targets leave that inner container unnamed.
         */
        private static View pillOf(View view) {
            if (view instanceof ViewGroup group && group.getChildCount() > 0) {
                View first = group.getChildAt(0);
                if (first instanceof ViewGroup inner) {
                    return inner;
                }
            }
            return view;
        }

        void update(View rootView) {
            if (id == 0) return;

            View pill = viewRef.get();
            if (pill == null || !pill.isAttachedToWindow()) {
                View container = rootView.findViewById(id);
                if (container == null) return;

                pill = pillOf(container);
                viewRef = new WeakReference<>(pill);
                backgroundSnapshot = null;
            }

            Drawable background = pill.getBackground();
            if (background == null) return;

            if (Settings.HIDE_PLAYER_CONTROL_BUTTONS_BACKGROUND.get()) {
                pill.setBackground(null);
                backgroundSnapshot = null;
                return;
            }

            // A null state cannot be tracked, so fall through and rely on mutate() being idempotent.
            Drawable.ConstantState state = background.getConstantState();
            if (state != null && state == backgroundSnapshot) return;

            Drawable styled = applyControlButtonsBackgroundOpacity(background);
            if (styled != background) {
                pill.setBackground(styled);
            }
            backgroundSnapshot = styled.getConstantState();
        }
    }

    /**
     * The pills live in the bottom overlay container, which is inflated from a stub of its own
     * and can appear after the control buttons, so they are resolved on a draw pass instead.
     */
    private static void stylePillBackgrounds(View controlsView) {
        // The buttons and the bottom overlay are inflated into the same controls layout,
        // so the pills are searched for from the shared parent and not from the buttons.
        if (!(controlsView.getParent() instanceof ViewGroup controlsLayout)) {
            Logger.printDebug(() -> "Unknown control buttons parent: " + controlsView.getParent());
            return;
        }

        PillBackground[] pills = new PillBackground[PILL_BACKGROUND_RESOURCE_NAMES.length];
        for (int i = 0, length = pills.length; i < length; i++) {
            pills[i] = new PillBackground(PILL_BACKGROUND_RESOURCE_NAMES[i]);
        }

        controlsView.getViewTreeObserver().addOnPreDrawListener(() -> {
            try {
                for (PillBackground pill : pills) {
                    pill.update(controlsLayout);
                }
            } catch (Exception ex) {
                Logger.printDebug(() -> "Could not style player overlay pill background", ex);
            }
            return true;
        });
    }

    /**
     * Also used for the bottom overlay buttons, which copy their background from the
     * fullscreen button instead of declaring one in a layout.
     *
     * @return the drawable to use, unchanged if the opacity is left at the app default.
     */
    public static Drawable applyControlButtonsBackgroundOpacity(Drawable background) {
        if (CONTROL_BUTTONS_BACKGROUND_OPACITY_CHANGED
                && !Settings.HIDE_PLAYER_CONTROL_BUTTONS_BACKGROUND.get()) {
            // Mutate so the color does not leak into the same drawable used elsewhere.
            background = background.mutate();
            setSolidColorOpacityRecursive(background);
        }

        return background;
    }

    /**
     * The circle's transparency is baked into its solid color, so the color is replaced.
     * setAlpha() only scales what is already there and can never exceed the app default.
     */
    private static void setSolidColorOpacityRecursive(Drawable drawable) {
        if (drawable instanceof GradientDrawable gradient) {
            ColorStateList color = gradient.getColor();
            if (color != null) {
                final int rgb = color.getDefaultColor();
                // Replacing the alpha rather than scaling it keeps this safe to apply twice.
                gradient.setColor(Color.argb(
                        CONTROL_BUTTONS_BACKGROUND_OPACITY * 255 / 100,
                        Color.red(rgb),
                        Color.green(rgb),
                        Color.blue(rgb)));
            }
        } else if (drawable instanceof LayerDrawable layers) {
            for (int i = 0, count = layers.getNumberOfLayers(); i < count; i++) {
                setSolidColorOpacityRecursive(layers.getDrawable(i));
            }
        } else if (drawable instanceof DrawableWrapper wrapper) {
            // The bottom buttons get the circle wrapped in an InsetDrawable, which is not a
            // LayerDrawable and would otherwise be skipped.
            setSolidColorOpacityRecursive(wrapper.getDrawable());
        }
    }

    private static void hideView(View parentView, String name) {
        int resourceId = ResourceUtils.getIdentifierOrThrow(ResourceType.ID, name);

        // Must use a deferred call to main thread to hide the button.
        // Otherwise, the layout crashes if set to hidden now.
        Utils.runOnMainThread(() -> {
            View targetView = parentView.findViewById(resourceId);

            if (targetView == null) {
                Logger.printException(() -> "Could not find player button: R.id." + name);
                return;
            }

            Logger.printDebug(() -> "Hiding player button: R.id." + name);
            Utils.hideViewByRemovingFromParentUnderCondition(true, targetView);
        });
    }

    private static void forEachImageViewRecursive(View currentView, Consumer<ImageView> action) {
        if (currentView instanceof ImageView imageView) {
            action.accept(imageView);
        }

        if (currentView instanceof ViewGroup viewGroup) {
            for (int i = 0; i < viewGroup.getChildCount(); i++) {
                forEachImageViewRecursive(viewGroup.getChildAt(i), action);
            }
        }
    }
}
