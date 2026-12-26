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
import android.animation.TimeInterpolator;
import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorSpace;
import android.graphics.HardwareRenderer;
import android.graphics.Picture;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RenderNode;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.hardware.HardwareBuffer;
import android.media.Image;
import android.media.ImageReader;
import android.os.Build;
import android.text.Layout;
import android.transition.TransitionValues;
import android.transition.Visibility;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.AnimationUtils;
import android.view.animation.DecelerateInterpolator;
import android.widget.EditText;
import android.widget.PopupWindow;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.Objects;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.ui.Dim;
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
     * Fades and zooms in the menu of a floating menu when it opens, and the other way when it closes, with the
     * views of the popup window. The popup window moves when its menu changes size, such as when an item is added
     * after the menu opens, and that stops an animation of the window itself.
     * <p>
     * The menu opens out of the button that opens it: it grows from its point nearest the button, and moves
     * away from the button. From a button at a corner of the menu, as is usual, it moves at 45 degrees.
     * It closes back into the button.
     */
    private static final class FloatingMenuTransition extends Visibility {
        private static final long ENTER_DURATION_MS = 250;
        private static final long EXIT_DURATION_MS = 150;
        private static final float HIDDEN_SCALE = 0.9f;
        /**
         * Out of the button, the menu grows more, so the direction shows.
         */
        private static final float DIRECTIONAL_HIDDEN_SCALE = 0.7f;
        /**
         * How far the menu moves along each axis, with the button at its corner.
         */
        private static final int HIDDEN_OFFSET = Dim.dp16;

        private static final String SNAPSHOT = "morphe:floatingMenu:snapshot";
        private static final String BOUNDS = "morphe:floatingMenu:bounds";

        /**
         * The button that opens the menu. The popup window runs a copy of this transition,
         * made as it is shown or closed, so the button is set before.
         */
        private WeakReference<View> anchor = new WeakReference<>(null);

        FloatingMenuTransition(boolean enter) {
            setMode(enter ? MODE_IN : MODE_OUT);
            setDuration(enter ? ENTER_DURATION_MS : EXIT_DURATION_MS);
            setInterpolator(enter ? new DecelerateInterpolator() : new AccelerateInterpolator());
        }

        /**
         * The app empties the menu as soon as it closes, and the window then shrinks to what is left,
         * so the menu that closes is a picture of the menu taken as it starts to close, in a window
         * that keeps its size.
         */
        @Override
        public void captureStartValues(TransitionValues transitionValues) {
            super.captureStartValues(transitionValues);
            if (getMode() != MODE_OUT) return;

            View view = transitionValues.view;
            final int width = view.getWidth();
            final int height = view.getHeight();
            if (width <= 0 || height <= 0 || !(view.getParent() instanceof View window)
                    || !(window.getLayoutParams() instanceof WindowManager.LayoutParams params)) {
                return;
            }

            try {
                Bitmap snapshot;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    // Drawn with hardware acceleration as on screen: drawn without it, the app's images
                    // decoded by the GPU are copied without their transparency and show as squares,
                    // also once the menu shows again.
                    RenderNode menu = new RenderNode(SNAPSHOT);
                    menu.setPosition(0, 0, width, height);
                    view.draw(menu.beginRecording());
                    menu.endRecording();

                    ImageReader reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 1,
                            HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE | HardwareBuffer.USAGE_GPU_COLOR_OUTPUT);
                    HardwareRenderer renderer = new HardwareRenderer();
                    try {
                        renderer.setOpaque(false);
                        renderer.setSurface(reader.getSurface());
                        renderer.setContentRoot(menu);
                        renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw();
                        try (Image image = reader.acquireNextImage();
                             HardwareBuffer buffer = image.getHardwareBuffer()) {
                            snapshot = Bitmap.wrapHardwareBuffer(buffer, ColorSpace.get(ColorSpace.Named.SRGB));
                        }
                    } finally {
                        renderer.destroy();
                        reader.close();
                        menu.discardDisplayList();
                    }
                    if (snapshot == null) return;
                } else {
                    snapshot = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                    try {
                        // A bitmap is drawn without hardware acceleration, which cannot draw a render node.
                        // The render nodes are left out.
                        view.draw(new Canvas(snapshot) {
                            @Override
                            public void drawRenderNode(@NonNull RenderNode renderNode) {
                            }
                        });
                    } catch (RuntimeException ex) {
                        // Nor can it draw a hardware bitmap, such as an image of the menu decoded by the app, which
                        // a picture records instead. The picture is then drawn into a bitmap with hardware
                        // acceleration. Litho wraps the error of a view it draws in its own exception.
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) throw ex;
                        snapshot.recycle();
                        Picture picture = new Picture();
                        view.draw(picture.beginRecording(width, height));
                        picture.endRecording();
                        snapshot = Bitmap.createBitmap(picture);
                    }
                }
                transitionValues.values.put(SNAPSHOT, snapshot);
                transitionValues.values.put(BOUNDS,
                        new Rect(view.getLeft(), view.getTop(), view.getRight(), view.getBottom()));

                params.width = window.getWidth();
                params.height = window.getHeight();
                view.getContext().getSystemService(WindowManager.class).updateViewLayout(window, params);
            } catch (Exception ex) {
                Logger.printException(() -> "Floating menu snapshot failure", ex);
            }
        }

        @Override
        public Animator onAppear(ViewGroup sceneRoot, View view,
                                 TransitionValues startValues, TransitionValues endValues) {
            final int width = view.getWidth();
            final int height = view.getHeight();
            int[] menuLocation = new int[2];
            view.getLocationOnScreen(menuLocation);
            float[] hidden = getHiddenState(width, height, menuLocation);
            view.setPivotX(hidden[0]);
            view.setPivotY(hidden[1]);

            Animator animator = ObjectAnimator.ofPropertyValuesHolder(view,
                    PropertyValuesHolder.ofFloat(View.ALPHA, 0, 1),
                    PropertyValuesHolder.ofFloat(View.SCALE_X, hidden[2], 1),
                    PropertyValuesHolder.ofFloat(View.SCALE_Y, hidden[2], 1),
                    PropertyValuesHolder.ofFloat(View.TRANSLATION_X, hidden[3], 0),
                    PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, hidden[4], 0));
            animator.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    // Also when the menu closes before the animation ends.
                    view.setAlpha(1);
                    view.setScaleX(1);
                    view.setScaleY(1);
                    view.setTranslationX(0);
                    view.setTranslationY(0);
                }
            });
            return animator;
        }

        @Override
        public Animator onDisappear(ViewGroup sceneRoot, View view,
                                    TransitionValues startValues, TransitionValues endValues) {
            if (startValues == null || !(startValues.values.get(SNAPSHOT) instanceof Bitmap snapshot)
                    || !(startValues.values.get(BOUNDS) instanceof Rect bounds)) {
                return null;
            }

            int[] menuLocation = new int[2];
            sceneRoot.getLocationOnScreen(menuLocation);
            menuLocation[0] += bounds.left;
            menuLocation[1] += bounds.top;
            float[] hidden = getHiddenState(bounds.width(), bounds.height(), menuLocation);

            // Closing is opening backwards.
            BitmapDrawable picture = new BitmapDrawable(view.getResources(), snapshot);
            picture.setBounds(bounds);
            sceneRoot.getOverlay().add(picture);
            view.setAlpha(0);

            ValueAnimator animator = ValueAnimator.ofFloat(0, 1);
            animator.addUpdateListener(animation -> {
                final float fraction = (float) animation.getAnimatedValue();
                final float scale = 1 + (hidden[2] - 1) * fraction;
                final float left = bounds.left + hidden[0] * (1 - scale) + hidden[3] * fraction;
                final float top = bounds.top + hidden[1] * (1 - scale) + hidden[4] * fraction;
                picture.setBounds(Math.round(left), Math.round(top),
                        Math.round(left + bounds.width() * scale), Math.round(top + bounds.height() * scale));
                picture.setAlpha(Math.round(255 * (1 - fraction)));
            });
            animator.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    sceneRoot.getOverlay().remove(picture);
                    // The popup window can be shown again.
                    view.setAlpha(1);
                }
            });
            return animator;
        }

        /**
         * @param menuLocation Where the menu is on the screen.
         * @return The pivot x and y of the menu, its scale, and its translation x and y while it is hidden.
         */
        private float[] getHiddenState(int width, int height, int[] menuLocation) {
            View button = anchor.get();
            if (button == null || !button.isAttachedToWindow() || width <= 0 || height <= 0) {
                return new float[]{width / 2f, height / 2f, HIDDEN_SCALE, 0, 0};
            }

            int[] buttonLocation = new int[2];
            button.getLocationOnScreen(buttonLocation);
            // The point of the menu nearest the middle of the button.
            final float pivotX = Math.max(0, Math.min(width,
                    buttonLocation[0] + button.getWidth() / 2f - menuLocation[0]));
            final float pivotY = Math.max(0, Math.min(height,
                    buttonLocation[1] + button.getHeight() / 2f - menuLocation[1]));
            // From the middle of the menu, -1 at one side and 1 at the other.
            return new float[]{pivotX, pivotY, DIRECTIONAL_HIDDEN_SCALE,
                    HIDDEN_OFFSET * (2 * pivotX / width - 1), HIDDEN_OFFSET * (2 * pivotY / height - 1)};
        }
    }

    /**
     * Injection point.
     * <p>
     * The popup window of a floating menu, such as the menu of a feed video on a tablet, right after it is
     * created. The app shows it without an animation. Unless the animations are always off, it fades and zooms in
     * when it opens, and fades and zooms out when it closes.
     */
    public static void setFloatingMenuAnimation(PopupWindow popupWindow) {
        try {
            if (Settings.FORCE_ANIMATIONS.get() != AnimationsMode.ALWAYS_OFF) {
                popupWindow.setEnterTransition(new FloatingMenuTransition(true));
                popupWindow.setExitTransition(new FloatingMenuTransition(false));
                // If the window is removed at once instead, such as when the screen it is on goes away,
                // the system animates it out.
                popupWindow.setAnimationStyle(ResourceUtils.getIdentifierOrThrow(
                        ResourceType.STYLE, "morphe_floating_menu_animation"));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setFloatingMenuAnimation failure", ex);
        }
    }

    /**
     * Injection point.
     * <p>
     * Right before the popup window of a floating menu is shown.
     *
     * @param anchor The button that opens the menu.
     */
    public static void setFloatingMenuAnchor(PopupWindow popupWindow, View anchor) {
        WeakReference<View> reference = new WeakReference<>(anchor);
        if (popupWindow.getEnterTransition() instanceof FloatingMenuTransition transition) {
            transition.anchor = reference;
        }
        if (popupWindow.getExitTransition() instanceof FloatingMenuTransition transition) {
            transition.anchor = reference;
        }
    }

    public static final class AnimateSearchCursorAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return Settings.FORCE_ANIMATIONS.get() != AnimationsMode.ALWAYS_OFF;
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(Settings.FORCE_ANIMATIONS);
        }
    }

    /**
     * The cursor of the search bar and its animation. The system blinks the cursor and moves it at once,
     * so its cursor is kept transparent, and is only visible while it is drawn here.
     * <p>
     * Each frame of the animation draws the whole search bar again, so there is one only when the cursor
     * looks different from the last frame, instead of at the refresh rate of the screen.
     */
    private static final class AnimatedCursor {
        private static final long MOVE_DURATION_MS = 160;
        /**
         * How long the cursor stays fully visible after it moves, before it fades out and in.
         */
        private static final long FADE_DELAY_MS = 500;
        /**
         * How long the cursor takes to fade out, and then to fade in.
         */
        private static final long FADE_DURATION_MS = 600;
        /**
         * Frames to fade out or in, each one with the same change of the opacity.
         */
        private static final int FADE_FRAMES = 16;

        private static final TimeInterpolator MOVE_INTERPOLATOR = new DecelerateInterpolator();

        private final Drawable drawable;
        private final Rect padding = new Rect();
        private final Runnable drawNextFrame;
        /**
         * The text position the cursor is at or moves to, or -1 if the cursor is not shown.
         */
        private int offset = -1;
        private float startX;
        private float x;
        private float targetX;
        private long moveTime;

        AnimatedCursor(EditText searchBar, Drawable drawable) {
            this.drawable = drawable;
            drawable.getPadding(padding);
            drawable.mutate().setAlpha(0);

            WeakReference<EditText> searchBarRef = new WeakReference<>(searchBar);
            drawNextFrame = () -> {
                EditText view = searchBarRef.get();
                if (view != null) {
                    view.invalidate();
                }
            };
        }

        /**
         * @param newX Horizontal position of the cursor in the search bar.
         */
        void draw(EditText searchBar, Canvas canvas, int newOffset, float newX, int top, int bottom) {
            final long now = AnimationUtils.currentAnimationTimeMillis();
            if (offset < 0) {
                startX = x = targetX = newX;
                moveTime = now;
            } else if (offset != newOffset || targetX != newX) {
                startX = x;
                targetX = newX;
                moveTime = now;
            }
            offset = newOffset;

            final long elapsed = now - moveTime;
            x = startX + (targetX - startX)
                    * MOVE_INTERPOLATOR.getInterpolation(Math.min(1f, (float) elapsed / MOVE_DURATION_MS));

            double opacity = 1;
            long nextFrameDelay = 0;
            if (elapsed >= FADE_DELAY_MS) {
                final long fadeTime = elapsed - FADE_DELAY_MS;
                final double faded = (1 - Math.cos(Math.PI * (fadeTime % FADE_DURATION_MS) / FADE_DURATION_MS)) / 2;
                opacity = fadeTime / FADE_DURATION_MS % 2 == 0 ? 1 - faded : faded;

                final double nextFaded = (Math.floor(faded * FADE_FRAMES) + 1) / FADE_FRAMES;
                nextFrameDelay = (long) Math.ceil(Math.acos(1 - 2 * nextFaded) / Math.PI * FADE_DURATION_MS)
                        - fadeTime % FADE_DURATION_MS;
            } else if (x == targetX) {
                nextFrameDelay = FADE_DELAY_MS - elapsed;
            }

            // The system sets the bounds only when the cursor moves.
            Rect systemBounds = drawable.copyBounds();
            drawable.setBounds(0, top - padding.top, drawable.getIntrinsicWidth(), bottom + padding.bottom);
            drawable.setAlpha((int) Math.round(255 * opacity));
            canvas.save();
            canvas.translate(x - padding.left, 0);
            drawable.draw(canvas);
            canvas.restore();
            drawable.setAlpha(0);
            drawable.setBounds(systemBounds);

            // The search bar is also drawn for other reasons, such as the blink of the system.
            searchBar.removeCallbacks(drawNextFrame);
            searchBar.postOnAnimationDelayed(drawNextFrame, nextFrameDelay);
        }
    }

    /**
     * The cursor of the last search bar. Used only on the main thread.
     */
    @Nullable
    private static AnimatedCursor searchCursor;

    /**
     * Injection point.
     * <p>
     * After the search bar has drawn its text. The cursor fades out and in while nothing is typed,
     * and moves to its new position while typing.
     * The cursor of a text field is available since Android 10.
     */
    public static void drawSearchCursor(EditText searchBar, Canvas canvas) {
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                return;
            }
            Drawable drawable = searchBar.getTextCursorDrawable();
            if (drawable == null) {
                return;
            }

            AnimatedCursor cursor = searchCursor;
            if (!Settings.ANIMATE_SEARCH_CURSOR.isAvailable() || !Settings.ANIMATE_SEARCH_CURSOR.get()
                    // The animations are turned off in the system settings.
                    || !ValueAnimator.areAnimatorsEnabled()) {
                searchCursor = null;
                // Turned off while the app is open, so the system draws its cursor again.
                if (drawable.getAlpha() == 0) {
                    drawable.setAlpha(255);
                }
                return;
            }

            if (cursor == null || cursor.drawable != drawable) {
                searchCursor = cursor = new AnimatedCursor(searchBar, drawable);
            }

            final int offset = searchBar.getSelectionEnd();
            Layout layout = searchBar.getLayout();
            if (layout == null || offset < 0 || offset != searchBar.getSelectionStart()
                    || !searchBar.isFocused() || !searchBar.hasWindowFocus() || !searchBar.isCursorVisible()) {
                cursor.offset = -1;
                return;
            }

            final int line = layout.getLineForOffset(offset);
            final int top = searchBar.getTotalPaddingTop();
            cursor.draw(searchBar, canvas, offset,
                    // The cursor is sharp only at a whole pixel. Between two positions it moves smoothly.
                    Math.round(searchBar.getTotalPaddingLeft() + layout.getPrimaryHorizontal(offset)),
                    top + layout.getLineTop(line), top + layout.getLineBottom(line));
        } catch (Exception ex) {
            Logger.printException(() -> "drawSearchCursor failure", ex);
        }
    }
}
