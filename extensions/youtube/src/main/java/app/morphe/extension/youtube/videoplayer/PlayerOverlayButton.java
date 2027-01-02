/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6359
 * https://github.com/MorpheApp/morphe-patches/pull/6551
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.videoplayer;

import android.animation.ValueAnimator;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.Animatable;
import android.graphics.drawable.Animatable2;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.DrawableWrapper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.ToggleButton;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.patches.HidePlayerOverlayButtonsPatch;
import app.morphe.extension.youtube.patches.LegacyPlayerControlsPatch;
import app.morphe.extension.youtube.patches.MoveChapterTitlePatch;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public class PlayerOverlayButton {

    /**
     * The old buttons have no circle behind them and no shadow.
     */
    private static final boolean OLD_STYLE = LegacyPlayerControlsPatch.RESTORE_OLD_PLAYER_BUTTONS;

    public static final int BUTTON_SIZE = (int) ResourceUtils.getDimension(
            "controls_overlay_action_button_size");

    /**
     * Icon opacity of a toggle button whose feature is off, 60 percent.
     */
    private static final int TOGGLE_OFF_ALPHA = 153;

    /**
     * The app's own player icons carry a soft drop shadow, which is what keeps a white icon
     * readable over bright video once the circle behind it is made transparent.
     */
    private static final class ShadowedIconDrawable extends DrawableWrapper {
        private static final int SHADOW_FADE_IN_DURATION = 200;

        @Nullable
        private Bitmap shadow;
        private final Paint shadowPaint = new Paint();
        private int shadowFadeAlpha = 255;
        @Nullable
        private ValueAnimator shadowFade;

        ShadowedIconDrawable(Drawable icon) {
            super(icon);
            // The shadow is left out while the icon animates, so it has to come back at the end.
            if (icon instanceof Animatable2 animated) {
                animated.registerAnimationCallback(new Animatable2.AnimationCallback() {
                    @Override
                    public void onAnimationEnd(Drawable drawable) {
                        fadeInShadow();
                    }
                });
            }
        }

        // Showing the whole shadow in one frame reads as a flicker.
        private void fadeInShadow() {
            if (shadowFade != null) {
                shadowFade.cancel();
            }
            shadowFade = ValueAnimator.ofInt(0, 255);
            shadowFade.setDuration(SHADOW_FADE_IN_DURATION);
            shadowFade.addUpdateListener(animation -> {
                shadowFadeAlpha = (int) animation.getAnimatedValue();
                invalidateSelf();
            });
            shadowFade.start();
        }

        @Override
        protected void onBoundsChange(@NonNull Rect bounds) {
            super.onBoundsChange(bounds);
            shadow = null;
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            // The shadow is a still image, so it would lag behind a rotating or scaling icon.
            final boolean animating = getDrawable() instanceof Animatable animated && animated.isRunning();
            if (!animating) {
                if (shadow == null) {
                    buildShadow();
                }
                if (shadow != null) {
                    // A full shadow under a dimmed icon reads as a dark smudge.
                    shadowPaint.setAlpha(shadowFadeAlpha * getAlpha() / 255);
                    Rect bounds = getBounds();
                    canvas.drawBitmap(shadow, bounds.left, bounds.top, shadowPaint);
                }
            }

            super.draw(canvas);
        }

        private void buildShadow() {
            Drawable icon = getDrawable();
            Rect bounds = getBounds();
            if (icon == null || bounds.isEmpty()) return;

            // Built from the opaque icon, as draw() fades it with the icon.
            final int alpha = icon.getAlpha();
            if (alpha != 255) icon.setAlpha(255);
            shadow = IconShadow.build(icon, bounds.width(), bounds.height());
            if (alpha != 255) icon.setAlpha(alpha);
        }
    }

    /**
     * @return A copy of the circle behind a button of the app, with the opacity of the settings
     *         and drawn as glass if that is on.
     */
    @Nullable
    static Drawable copyButtonBackground(@Nullable Drawable background) {
        return background == null
                ? null
                : HidePlayerOverlayButtonsPatch.styleButtonBackground(copyDrawable(background));
    }

    static Drawable copyDrawable(Drawable background) {
        // Use newDrawable() instead of mutate() so each button gets a
        // fully independent Drawable instance with its own hotspot/ripple
        // state. mutate() only isolates color/alpha state but still shares
        // the ConstantState hotspot, causing the ripple to fire on every
        // button that references the same source drawable simultaneously.
        Drawable.ConstantState state = background.getConstantState();
        return state != null ? state.newDrawable().mutate() : background;
    }

    /**
     * Wraps the current icon so it keeps the shadow after a button swaps its own drawable,
     * which the mute and video scale buttons do when their state changes.
     */
    static void applyIconShadow(View button) {
        if (OLD_STYLE || !(button instanceof ImageView imageView)) return;

        Drawable icon = imageView.getDrawable();
        if (icon != null && !(icon instanceof ShadowedIconDrawable)) {
            imageView.setImageDrawable(addIconShadow(icon));
        }
    }

    /**
     * @return The icon with the shadow of the player icons, or the icon itself if the app has no such shadow.
     */
    public static Drawable addIconShadow(Drawable icon) {
        return IconShadow.isAvailable() ? new ShadowedIconDrawable(icon) : icon;
    }

    private static boolean skipFirstExceptionLog = true;

    /**
     * Tracks the chapter title container, whose end margin must be kept clear of overlay buttons.
     * <p>
     * Call {@link #updateContainerRef} once when a button is first added to locate the view, then call
     * {@link #updateMargin} on every pre-draw pass to keep the margin in sync with the
     * current button count and width.
     */
    private static class ChapterTitleContainer {
        private static final String RESOURCE_NAME = "time_bar_chapter_title_container";
        private static final int CHAPTER_TITLE_ID = ResourceUtils.getIdentifier(
                ResourceType.ID, "time_bar_chapter_title");
        private WeakReference<View> containerRef = new WeakReference<>(null);
        private int lastMarginEnd = -1;

        /**
         * Walks up the view hierarchy from {@code sourceButtonViewGroup} to find the
         * target view by resource name. No-op if already resolved or the ID is missing.
         */
        void updateContainerRef(View sourceButtonView) {
            View currentContainerView = containerRef.get();
            if (currentContainerView != null && currentContainerView.isAttachedToWindow()) {
                return;
            }

            lastMarginEnd = -1;

            final int id = ResourceUtils.getIdentifier(ResourceType.ID, RESOURCE_NAME);
            if (id != 0) {
                View lateParent = sourceButtonView;
                while (true) {
                    View found = lateParent.findViewById(id);
                    if (found != null) {
                        containerRef = new WeakReference<>(found);
                        return;
                    }
                    if (lateParent.getParent() instanceof ViewGroup vg) {
                        lateParent = vg;
                    } else {
                        break;
                    }
                }
            }

            // Useful to prevent initial null error in updateContainerRef() method
            if (skipFirstExceptionLog) {
                skipFirstExceptionLog = false;
                return;
            }

            // Can happen randomly with newer app targets in background playback
            // and sometimes with miniplayer open.
            Logger.printDebug(() -> "Debug: Could not find button overlay: " + RESOURCE_NAME);
        }

        /**
         * Adjusts the container's end margin to reserve space for {@code extraButtonSlots}
         * overlay buttons using the globally calculated {@code widthPercentage}.
         * Skips the layout pass when the computed value hasn't changed.
         *
         * @param muteButton Mute button of YouTube, or null if it is not shown. The container ends
         *                   at the mute button instead of the fullscreen button if it is shown.
         */
        void updateMargin(View fullscreenButton, @Nullable View muteButton,
                          int buttonWidth, int extraButtonSlots, float widthPercentage) {
            View container = containerRef.get();
            if (container == null) return;

            if (CHAPTER_TITLE_ID != 0) {
                if (container.findViewById(CHAPTER_TITLE_ID) instanceof TextView tv) {
                    if (tv.getMaxWidth() != Integer.MAX_VALUE) {
                        tv.setMaxWidth(Integer.MAX_VALUE);
                    }
                }
            }

            int reservedWidth = (int) (extraButtonSlots * widthPercentage * buttonWidth);
            if (muteButton != null) {
                // YouTube already keeps the place of the mute button clear.
                reservedWidth = Math.max(0, reservedWidth - (fullscreenButton.getLeft() - muteButton.getLeft()));
            }

            if (lastMarginEnd == reservedWidth) return;
            lastMarginEnd = reservedWidth;

            if (MoveChapterTitlePatch.timeRowParams(container) instanceof ViewGroup.MarginLayoutParams params) {
                if (params.getMarginEnd() == reservedWidth) return;
                params.setMarginEnd(reservedWidth);
                if (params == container.getLayoutParams()) container.setLayoutParams(params);
            }
        }
    }

    private static class PlayerOverlayButtonController {
        /**
         * Null for the buttons of add-ons, which are always at the bottom.
         */
        @Nullable
        private final PlayerButton id;
        /**
         * Fullscreen button of the player layout the button was added to. Each layout has its own,
         * and a button follows only its own, never the one of another layout.
         */
        private final WeakReference<View> sourceRef;
        private final WeakReference<View> buttonRef;
        @Nullable
        private final BooleanSupplier isEnabled;
        // Track the ConstantState of the source background to detect real drawable changes.
        @Nullable
        private Drawable.ConstantState sourceBackgroundSnapshot;

        private PlayerOverlayButtonController(@Nullable PlayerButton id,
                                              View source,
                                              View newButton,
                                              @Nullable BooleanSupplier enabledInterface) {
            this.id = id;
            sourceRef = new WeakReference<>(source);
            buttonRef = new WeakReference<>(newButton);
            isEnabled = enabledInterface;

            newButton.getViewTreeObserver().addOnPreDrawListener(() -> {
                updateLayoutFromSourceButton();
                return true;
            });
        }

        private boolean isEnabled() {
            return isEnabled == null || isEnabled.getAsBoolean();
        }

        private int getEnabledButtonIndex(View source) {
            int count = 0;
            for (PlayerOverlayButtonController controller : buttonControllers) {
                if (controller == this) {
                    return count;
                }
                if (controller.sourceRef.get() == source && controller.isEnabled()) {
                    count++;
                }
            }
            return count;
        }

        private void updateLayoutFromSourceButton() {
            View source = sourceRef.get();
            View button = buttonRef.get();
            if (source == null || button == null) {
                Logger.printException(() -> "Player buttons is null, source: " + source
                        + " button: " + button);
                return;
            }

            if (!isEnabled()) {
                if (button.getVisibility() != View.GONE) {
                    button.setVisibility(View.GONE);
                }
                return;
            }

            int sourcePaddingLeft = source.getPaddingLeft();
            int sourcePaddingTop = source.getPaddingTop();
            int sourcePaddingRight = source.getPaddingRight();
            int sourcePaddingBottom = source.getPaddingBottom();
            if (OLD_STYLE) {
                // The paddings of the old fullscreen button leave less room than the icon needs, and only
                // move its center. Without the part both sides share, the center is still the same.
                final int horizontal = Math.min(sourcePaddingLeft, sourcePaddingRight);
                final int vertical = Math.min(sourcePaddingTop, sourcePaddingBottom);
                sourcePaddingLeft -= horizontal;
                sourcePaddingTop -= vertical;
                sourcePaddingRight -= horizontal;
                sourcePaddingBottom -= vertical;
            }

            ViewGroup.LayoutParams sourceLayoutParams = source.getLayoutParams();
            // The parent requires its own LayoutParams type (ConstraintSet.clone() casts
            // every child on 21.40+), but sharing the fullscreen button's instance breaks
            // the layout, so the button's own instance is reused.
            ViewGroup.LayoutParams layoutParams = button.getLayoutParams();
            if (!(sourcePaddingLeft == button.getPaddingLeft()
                    && sourcePaddingTop == button.getPaddingTop()
                    && sourcePaddingRight == button.getPaddingRight()
                    && sourcePaddingBottom == button.getPaddingBottom()
                    && sourceLayoutParams.width == layoutParams.width
                    && sourceLayoutParams.height == layoutParams.height)
            ) {
                layoutParams.width = sourceLayoutParams.width;
                layoutParams.height = sourceLayoutParams.height;

                if (layoutParams instanceof ViewGroup.MarginLayoutParams buttonMargins
                        && sourceLayoutParams instanceof ViewGroup.MarginLayoutParams sourceMargins) {
                    buttonMargins.leftMargin = sourceMargins.leftMargin;
                    buttonMargins.topMargin = sourceMargins.topMargin;
                    buttonMargins.rightMargin = sourceMargins.rightMargin;
                    buttonMargins.bottomMargin = sourceMargins.bottomMargin;
                    buttonMargins.setMarginStart(sourceMargins.getMarginStart());
                    buttonMargins.setMarginEnd(sourceMargins.getMarginEnd());
                }

                button.setLayoutParams(layoutParams);
                button.setPadding(
                        sourcePaddingLeft,
                        sourcePaddingTop,
                        sourcePaddingRight,
                        sourcePaddingBottom
                );
            }

            // The mute button of YouTube is to the left of the fullscreen button, so it takes a slot too.
            View muteButton = getShownMuteButton(source);
            final int effectiveCustomButtons = Math.max(0, getNumberOfEnabledButtons(source)
                    - (HIDE_FULLSCREEN_BUTTON_ENABLED ? 1 : 0)) + (muteButton != null ? 1 : 0);
            final float spacingPercentage = getButtonWidthPercentage(effectiveCustomButtons, source);

            // Convert from 0 indexing to 1 indexing.
            int buttonNumber = getEnabledButtonIndex(source) + (HIDE_FULLSCREEN_BUTTON_ENABLED ? 0 : 1);
            // The buttons after the mute button skip its slot, and a button in the place
            // of the hidden fullscreen button stays there.
            if (muteButton != null && buttonNumber >= MUTE_BUTTON_SLOT) {
                buttonNumber++;
            }
            final float xOffset = (int) (source.getX() - buttonNumber * spacingPercentage * source.getWidth());

            if (button.getX() != xOffset) {
                button.setX(xOffset);
            }

            float positionY = source.getY();
            if (HIDE_FULLSCREEN_BUTTON_ENABLED) {
                positionY += HidePlayerOverlayButtonsPatch.FULLSCREEN_HIDDEN_Y_OFFSET;
            }
            if (button.getY() != positionY) {
                button.setY(positionY);
            }

            Drawable sourceButtonBackground = source.getBackground();
            Drawable.ConstantState newConstantState = sourceButtonBackground != null
                    ? sourceButtonBackground.getConstantState()
                    : null;
            if (sourceBackgroundSnapshot != newConstantState) {
                button.setBackground(copyButtonBackground(sourceButtonBackground));
                sourceBackgroundSnapshot = newConstantState;
            }

            applyIconShadow(button);

            final float sourceButtonAlpha = source.getAlpha();
            if (button.getAlpha() != sourceButtonAlpha) {
                button.setAlpha(sourceButtonAlpha);
            }

            final int sourceButtonVisibility = source.getVisibility();
            if (button.getVisibility() != sourceButtonVisibility) {
                button.setVisibility(sourceButtonVisibility);
            }

            chapterTitleContainer.updateMargin(source, muteButton, source.getWidth(),
                    effectiveCustomButtons, spacingPercentage);
        }
    }

    private static final Boolean HIDE_FULLSCREEN_BUTTON_ENABLED = Settings.HIDE_FULLSCREEN_BUTTON.get();

    /** Bottom bar: chapter chip container */
    private static final ChapterTitleContainer chapterTitleContainer = new ChapterTitleContainer();

    private static WeakReference<View> ytSourceButtonRef = new WeakReference<>(null);

    /**
     * Mute button of YouTube, to the left of the fullscreen button. Only some versions and accounts have it.
     */
    private static final int MUTE_TOGGLE_BUTTON_ID =
            ResourceUtils.getIdentifier(ResourceType.ID, "mute_toggle_button");
    private static WeakReference<View> ytMuteButtonRef = new WeakReference<>(null);

    /**
     * Slot of the mute button of YouTube, counted from the fullscreen button.
     */
    private static final int MUTE_BUTTON_SLOT = 1;

    private static final List<PlayerOverlayButtonController> buttonControllers = new ArrayList<>();

    /** ConstantState of the fullscreen button background the opacity was last applied to. */
    @Nullable
    private static Drawable.ConstantState sourceButtonBackgroundSnapshot;

    /**
     * The app assigns the circle background after the view exists, so this re-checks on every
     * pre-draw pass and only does work when the drawable is actually replaced.
     */
    private static void styleSourceButtonBackground(View sourceButton) {
        Drawable background = sourceButton.getBackground();
        if (background == null) return;

        // A null state cannot be tracked, so fall through and rely on mutate() being idempotent.
        Drawable.ConstantState state = background.getConstantState();
        if (state != null && state == sourceButtonBackgroundSnapshot) return;

        Drawable styled = HidePlayerOverlayButtonsPatch.styleButtonBackground(background);
        if (styled != background) {
            sourceButton.setBackground(styled);
        }
        sourceButtonBackgroundSnapshot = styled.getConstantState();
    }

    /**
     * @param fullscreenButton Button the extra buttons are placed to the left of.
     * @return Distance between two bottom buttons, as a fraction of the width of the fullscreen button.
     *         Small enough to keep all buttons on the screen.
     */
    private static float getButtonWidthPercentage(int extraButtons, View fullscreenButton) {
        final float percentage = getButtonWidthPercentage(extraButtons,
                fullscreenButton.getResources().getConfiguration().orientation
                        == Configuration.ORIENTATION_LANDSCAPE);

        final int width = fullscreenButton.getWidth();
        // The button is wider than what is visible of it, so the space beside it can leave the screen.
        final float available = fullscreenButton.getX() + (width - BUTTON_SIZE) / 2f;
        // Not laid out yet, or too small for any button.
        if (extraButtons <= 0 || width == 0 || available <= 0) return percentage;

        return Math.min(percentage, available / (extraButtons * width));
    }

    /**
     * @return Distance between two bottom buttons, as a fraction of the width of the fullscreen button,
     *         so they stay clear of the video time if possible.
     */
    public static float getButtonWidthPercentage(int extraButtons, boolean landscape) {
        if (extraButtons <= 1) return 1.0f;

        // Landscape has far more horizontal room than portrait, so buttons don't need to
        // pack as tightly to stay clear of the time bar even as more of them are added.
        float minPercentage = landscape ? 0.80f : 0.60f;

        // Keep spacing progression to avoid overlapping the time bar.
        return Math.max(minPercentage, 1.10f - extraButtons * 0.10f);
    }

    @Nullable
    private static ViewGroup updateRefsFromSourceButton(View sourceButton) {
        Utils.verifyOnMainThread();

        if (!(sourceButton.getParent() instanceof ViewGroup sourceButtonViewGroup)) {
            Logger.printException(() -> "Unknown button parent: " + sourceButton.getParent());
            return null;
        }

        if (ytSourceButtonRef.get() != sourceButton) {
            // The buttons of a layout that is still in use keep following their own fullscreen button.
            buttonControllers.removeIf(controller -> controller.sourceRef.get() == null
                    || controller.buttonRef.get() == null);
            ytSourceButtonRef = new WeakReference<>(sourceButton);
        }

        // Locate chapter container once; subsequent calls are no-ops.
        chapterTitleContainer.updateContainerRef(sourceButtonViewGroup);

        return sourceButtonViewGroup;
    }

    /**
     * Adds the button to the place it has in the layout of the player buttons.
     *
     * @param id Button of the layout, or null to add it to the left of all other bottom buttons.
     * @return If the button was added.
     */
    private static boolean placeButton(View sourceButton,
                                       @Nullable PlayerButton id,
                                       View button,
                                       @Nullable BooleanSupplier isEnabled) {
        if (id != null && PlayerButtonsLayout.CURRENT.isTop(id)
                && PlayerTopButtons.addFromBottom(sourceButton, new PlayerTopButtons.Button(id, button,
                isEnabled == null ? () -> true : isEnabled))) {
            return true;
        }

        ViewGroup sourceButtonViewGroup = updateRefsFromSourceButton(sourceButton);
        if (sourceButtonViewGroup == null) return false;

        button.setId(View.generateViewId());
        if (OLD_STYLE) {
            button.setBackgroundResource(PlayerTopButtons.getButtonBackgroundId(button.getContext()));
        }
        sourceButtonViewGroup.addView(button);
        addController(new PlayerOverlayButtonController(id, sourceButton, button, isEnabled));
        return true;
    }

    /**
     * The buttons are counted from the fullscreen button, so the rightmost button is the first.
     */
    private static void addController(PlayerOverlayButtonController added) {
        int index = 0;
        while (index < buttonControllers.size() && !isLeftOf(buttonControllers.get(index).id, added.id)) {
            index++;
        }
        buttonControllers.add(index, added);
    }

    private static boolean isLeftOf(@Nullable PlayerButton button, @Nullable PlayerButton other) {
        if (other == null) return false;
        if (button == null) return true;
        PlayerButtonsLayout layout = PlayerButtonsLayout.CURRENT;
        return layout.indexOf(button) < layout.indexOf(other);
    }

    /**
     * Adds an icon button that is shown together with the other player controls.
     *
     * @see #addButton(View, PlayerButton, ImageView, String, BooleanSupplier, View.OnClickListener, View.OnLongClickListener)
     */
    @Nullable
    public static ImageView addButton(View sourceButton,
                                      @Nullable PlayerButton id,
                                      String drawableName,
                                      View.OnClickListener onClickListener,
                                      @Nullable View.OnLongClickListener onLongClickListener) {
        return addButton(sourceButton, id, drawableName, null, onClickListener, onLongClickListener);
    }

    /**
     * Adds an icon button.
     *
     * @see #addButton(View, PlayerButton, ImageView, String, BooleanSupplier, View.OnClickListener, View.OnLongClickListener)
     */
    @Nullable
    public static ImageView addButton(View sourceButton,
                                      @Nullable PlayerButton id,
                                      String drawableName,
                                      @Nullable BooleanSupplier isEnabled,
                                      View.OnClickListener onClickListener,
                                      @Nullable View.OnLongClickListener onLongClickListener) {
        ImageView button = new ImageView(sourceButton.getContext()) {
            @Override
            public boolean dispatchTouchEvent(MotionEvent event) {
                return acceptsTouch(this, event) && super.dispatchTouchEvent(event);
            }
        };
        return addButton(sourceButton, id, button, drawableName, isEnabled, onClickListener, onLongClickListener);
    }

    /**
     * Adds a caller provided button. Used for buttons that draw more than an icon,
     * such as a progress indicator.
     *
     * @param sourceButton        the fullscreen button, used as a position and style anchor.
     * @param id                  place of the button in the layout of the player buttons, or null to add it
     *                            to the left of all other bottom buttons, such as a button of an add-on.
     * @param button              the button to add.
     * @param drawableName        resource name of the drawable to display inside the button.
     * @param isEnabled           if the button is shown, or null to always show it.
     * @param onClickListener     invoked when the button is tapped.
     * @param onLongClickListener invoked when the button is long-pressed.
     * @return the added button, or {@code null} if the button could not be added.
     */
    @Nullable
    public static <T extends ImageView> T addButton(View sourceButton,
                                                    @Nullable PlayerButton id,
                                                    T button,
                                                    String drawableName,
                                                    @Nullable BooleanSupplier isEnabled,
                                                    View.OnClickListener onClickListener,
                                                    @Nullable View.OnLongClickListener onLongClickListener) {
        button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        button.setImageResource(ResourceUtils.getIdentifierOrThrow(
                ResourceType.DRAWABLE, drawableName)
        );
        if (id != null && id.hasAppIcons()) {
            button.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        }
        PlayerIconTint.tint(button);
        PlayerIcons.setClickListeners(button, onClickListener, onLongClickListener);
        return placeButton(sourceButton, id, button, isEnabled) ? button : null;
    }

    /**
     * Adds a button that shows text instead of an icon.
     *
     * @return the created {@link TextView}, or {@code null} if the button could not be added.
     * @see #addButton(View, PlayerButton, ImageView, String, BooleanSupplier, View.OnClickListener, View.OnLongClickListener)
     */
    @Nullable
    public static TextView addTextButton(View sourceButton,
                                         @Nullable PlayerButton id,
                                         View.OnClickListener onClickListener,
                                         @Nullable View.OnLongClickListener onLongClickListener) {
        TextView button = new TextView(sourceButton.getContext()) {
            @Override
            public boolean dispatchTouchEvent(MotionEvent event) {
                return acceptsTouch(this, event) && super.dispatchTouchEvent(event);
            }
        };
        button.setGravity(Gravity.CENTER);
        button.setSingleLine(true);
        PlayerIcons.styleText(button);
        PlayerIcons.setClickListeners(button, onClickListener, onLongClickListener);
        return placeButton(sourceButton, id, button, null) ? button : null;
    }

    /**
     * Buttons placed close together overlap, and the app gives a touch to the one on top.
     * A button that does not accept the touch leaves it to the buttons below.
     *
     * @return If no other button of the row is closer to the finger.
     */
    static boolean acceptsTouch(View button, MotionEvent event) {
        if (event.getActionMasked() != MotionEvent.ACTION_DOWN) return true;

        View source = null;
        for (PlayerOverlayButtonController controller : buttonControllers) {
            if (controller.buttonRef.get() == button) {
                source = controller.sourceRef.get();
                break;
            }
        }
        // The buttons at the top do not overlap.
        if (source == null) return true;

        final float x = button.getX() + event.getX();
        final float distance = distanceToCenter(button, x);
        if (isCloser(source, x, distance) || isCloser(getShownMuteButton(source), x, distance)) {
            return false;
        }
        for (PlayerOverlayButtonController controller : buttonControllers) {
            if (controller.sourceRef.get() == source && isCloser(controller.buttonRef.get(), x, distance)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isCloser(@Nullable View button, float x, float distance) {
        return button != null && button.getVisibility() == View.VISIBLE && distanceToCenter(button, x) < distance;
    }

    private static float distanceToCenter(View button, float x) {
        return Math.abs(button.getX() + button.getWidth() / 2f - x);
    }

    /**
     * Exposes a button to accessibility services as a toggle,
     * so screen readers announce whether its feature is on or off.
     */
    public static void setToggleAccessibilityDelegate(View button, BooleanSupplier isChecked) {
        button.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            @SuppressWarnings("deprecation")
            public void onInitializeAccessibilityNodeInfo(@NonNull View host, @NonNull AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(ToggleButton.class.getName());
                info.setCheckable(true);
                // setChecked(int) is API 36 only, the boolean version still works on every version.
                info.setChecked(isChecked.getAsBoolean());
            }
        });
    }

    /**
     * Dims the icon of a toggle button while its feature is off, like the captions button of the app.
     * The opacity stays when the button changes its icon.
     */
    public static void setToggleState(ImageView button, boolean isOn) {
        button.setImageAlpha(isOn ? 255 : TOGGLE_OFF_ALPHA);
    }

    /**
     * @return The mute button of YouTube beside the fullscreen button, or null if it is not shown.
     */
    @Nullable
    static View getShownMuteButton() {
        return getShownMuteButton(ytSourceButtonRef.get());
    }

    /**
     * @return The mute button of YouTube beside the given fullscreen button, or null if it is not shown.
     */
    @Nullable
    private static View getShownMuteButton(@Nullable View source) {
        if (MUTE_TOGGLE_BUTTON_ID == 0 || source == null
                || !(source.getParent() instanceof ViewGroup sourceParent)) {
            return null;
        }

        View muteButton = ytMuteButtonRef.get();
        if (muteButton == null || muteButton.getParent() != sourceParent) {
            muteButton = sourceParent.findViewById(MUTE_TOGGLE_BUTTON_ID);
            if (muteButton == null) {
                return null;
            }
            ytMuteButtonRef = new WeakReference<>(muteButton);
        }

        return muteButton.getVisibility() == View.VISIBLE ? muteButton : null;
    }

    /**
     * Moves the mute button of YouTube to its slot, so it has the same spacing as the overlay
     * buttons beside it. Without overlay buttons it is left where YouTube places it.
     */
    private static void updateMuteButtonPosition(View source, View muteButton, float spacingPercentage) {
        float translationX = 0;
        if (getNumberOfEnabledButtons(source) > 0 && source.getWidth() > 0) {
            final float x = (int) (source.getX() - MUTE_BUTTON_SLOT * spacingPercentage * source.getWidth());
            translationX = x - muteButton.getLeft();
        }

        if (muteButton.getTranslationX() != translationX) {
            muteButton.setTranslationX(translationX);
        }
    }

    private static int getNumberOfEnabledButtons(View source) {
        int count = 0;
        for (PlayerOverlayButtonController controller : buttonControllers) {
            if (controller.sourceRef.get() == source && controller.isEnabled()) {
                count++;
            }
        }
        return count;
    }

    /**
     * Unconditionally removes YouTube's native maxWidth restrictions from the chapter title,
     * and styles the fullscreen button background that the other overlay buttons copy.
     */
    public static void initializeButton(View controlsViewGroup) {
        Utils.verifyOnMainThread();

        try {
            for (PlayerTopButtons.Button button : PlayerTopButtons.takeBottomButtons(controlsViewGroup)) {
                placeButton(controlsViewGroup, button.id(), button.view(), button.isEnabled());
            }

            if (OLD_STYLE && controlsViewGroup.getLayoutParams() instanceof ViewGroup.MarginLayoutParams params) {
                // The app places the old fullscreen button lower than the video time.
                params.bottomMargin = Dim.dp6;
                controlsViewGroup.setLayoutParams(params);
            }

            chapterTitleContainer.updateContainerRef(controlsViewGroup);
            controlsViewGroup.getViewTreeObserver().addOnPreDrawListener(() -> {
                try {
                    styleSourceButtonBackground(controlsViewGroup);

                    // The view is the fullscreen button the buttons of this layout follow.
                    View muteButton = getShownMuteButton(controlsViewGroup);
                    final int effectiveCustomButtons = Math.max(0, getNumberOfEnabledButtons(controlsViewGroup)
                            - (Settings.HIDE_FULLSCREEN_BUTTON.get() ? 1 : 0))
                            + (muteButton != null ? 1 : 0);

                    int buttonWidth = BUTTON_SIZE;
                    if (controlsViewGroup.getWidth() > 0) {
                        buttonWidth = controlsViewGroup.getWidth();
                    }

                    float spacingPercentage = getButtonWidthPercentage(effectiveCustomButtons, controlsViewGroup);
                    chapterTitleContainer.updateMargin(controlsViewGroup, muteButton, buttonWidth,
                            effectiveCustomButtons, spacingPercentage);

                    if (muteButton != null) {
                        updateMuteButtonPosition(controlsViewGroup, muteButton, spacingPercentage);
                    }
                } catch (Exception ex) {
                    Logger.printDebug(() -> "Could not update overlay button layout", ex);
                }
                return true;
            });
        } catch (Exception ex) {
            Logger.printException(() -> "Failed to initialize overlay button layout", ex);
        }
    }
}
