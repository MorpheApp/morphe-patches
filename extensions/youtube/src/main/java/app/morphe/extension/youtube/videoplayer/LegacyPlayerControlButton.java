/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.videoplayer;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BooleanSetting;

@SuppressWarnings("unused")
public class LegacyPlayerControlButton {

    public enum ButtonVisibility {
        ENABLED,
        DISABLED,
        FORCE_SHOW
    }

    public interface PlayerControlButtonStatus {
        ButtonVisibility status();
    }

    private static final List<ViewTreeObserver.OnPreDrawListener> pendingListeners = new ArrayList<>();

    private final WeakReference<View> buttonRef;
    private final WeakReference<TextView> textOverlayRef;

    private static WeakReference<View> ytSourceButtonRef = new WeakReference<>(null);
    private final PlayerControlButtonStatus enabledStatus;
    private final WeakReference<View> containerRef;

    public LegacyPlayerControlButton(View controlsViewGroup,
                                     String buttonId,
                                     @Nullable String textOverlayId,
                                     @Nullable String imageResourceName,
                                     BooleanSetting setting,
                                     View.OnClickListener onClickListener,
                                     @Nullable View.OnLongClickListener longClickListener) {
        this(
                controlsViewGroup,
                buttonId,
                buttonId,
                textOverlayId,
                imageResourceName,
                setting,
                onClickListener,
                longClickListener
        );
    }

    public LegacyPlayerControlButton(View controlsViewGroup,
                                     String buttonId,
                                     @Nullable String textOverlayId,
                                     @Nullable String imageResourceName,
                                     PlayerControlButtonStatus enabledStatus,
                                     View.OnClickListener onClickListener,
                                     @Nullable View.OnLongClickListener longClickListener) {
        this(
                controlsViewGroup,
                buttonId,
                buttonId,
                textOverlayId,
                imageResourceName,
                enabledStatus,
                onClickListener,
                longClickListener
        );
    }

    public LegacyPlayerControlButton(View controlsViewGroup,
                                     String viewToHide,
                                     String buttonId,
                                     @Nullable String textOverlayId,
                                     @Nullable String imageResourceName,
                                     BooleanSetting enabledStatus,
                                     View.OnClickListener onClickListener,
                                     @Nullable View.OnLongClickListener longClickListener) {
        this(
                controlsViewGroup,
                viewToHide,
                buttonId,
                textOverlayId,
                imageResourceName,
                () -> enabledStatus.get()
                        ? ButtonVisibility.ENABLED
                        : ButtonVisibility.DISABLED,
                onClickListener,
                longClickListener
        );
    }

    public LegacyPlayerControlButton(View controlsViewGroup,
                                     String viewToHide,
                                     String buttonId,
                                     @Nullable String textOverlayId,
                                     @Nullable String imageResourceName,
                                     PlayerControlButtonStatus enabledStatus,
                                     View.OnClickListener onClickListener,
                                     @Nullable View.OnLongClickListener longClickListener) {
        this.enabledStatus = enabledStatus;

        View containerView = Utils.getChildViewByResourceName(controlsViewGroup, viewToHide);
        containerView.setVisibility(View.GONE);
        containerRef = new WeakReference<>(containerView);

        ViewTreeObserver.OnPreDrawListener onPreDrawListener = () -> {
            updateLayoutFromSourceButton();
            return true;
        };

        View ytButton = findSourceButton(controlsViewGroup);
        if (ytButton == null) {
            // Currently only happens with SB skip button.
            Logger.printDebug(() -> "Adding pending listener from an already initialized button");
            pendingListeners.add(onPreDrawListener);
        } else {
            ytButton.getViewTreeObserver().addOnPreDrawListener(onPreDrawListener);
        }

        View button = Utils.getChildViewByResourceName(controlsViewGroup, buttonId);

        if (imageResourceName != null) {
            ((ImageView) button).setImageResource(PlayerIcons.id(imageResourceName));
        }

        PlayerIcons.setClickListeners(button, onClickListener, longClickListener);

        buttonRef = new WeakReference<>(button);

        TextView tempTextOverlay = null;
        if (textOverlayId != null) {
            tempTextOverlay = Utils.getChildViewByResourceName(controlsViewGroup, textOverlayId);
            PlayerIcons.styleText(tempTextOverlay);
        }
        textOverlayRef = new WeakReference<>(tempTextOverlay);
    }

    /**
     * Finds the button of the app that all buttons follow, and starts the buttons that were waiting for it.
     *
     * @return The button, or null if no controls with it were created yet.
     */
    @Nullable
    static View findSourceButton(View controlsViewGroup) {
        View ytButton = ytSourceButtonRef.get();
        // This check will ensure the destruction of the old button instance after the app enters onResume() mode.
        if (ytButton == null || !ytButton.isAttachedToWindow()) {
            ytButton = Utils.getChildViewByResourceName(controlsViewGroup, "player_overflow_button");
            ytSourceButtonRef = new WeakReference<>(ytButton);
        }
        if (ytButton != null) {
            ViewTreeObserver viewTreeObserver = ytButton.getViewTreeObserver();
            for (ViewTreeObserver.OnPreDrawListener pendingListener : pendingListeners) {
                viewTreeObserver.addOnPreDrawListener(pendingListener);
            }
            pendingListeners.clear();
        }
        return ytButton;
    }

    private void updateLayoutFromSourceButton() {
        View source = ytSourceButtonRef.get();
        View container = containerRef.get();

        if (source == null || container == null) {
            Logger.printDebug(() -> "Button views are null, source: " + source + " container: " + container);
            return;
        }

        final float sourceButtonAlpha;
        final int sourceButtonVisibility;
        switch (enabledStatus.status()) {
            case ENABLED -> {
                sourceButtonAlpha = source.getAlpha();
                sourceButtonVisibility = source.getVisibility();
            }
            case DISABLED -> {
                sourceButtonAlpha = 0.0f;
                sourceButtonVisibility = View.GONE;
            }
            case FORCE_SHOW -> {
                sourceButtonAlpha = 1.0f;
                sourceButtonVisibility = View.VISIBLE;
            }
            default -> throw new IllegalStateException("Unknown status: " + enabledStatus.status());
        }

        if (container.getAlpha() != sourceButtonAlpha) {
            container.setAlpha(sourceButtonAlpha);
        }

        if (container.getVisibility() != sourceButtonVisibility) {
            container.setVisibility(sourceButtonVisibility);
        }
    }

    /**
     * Sets the icon of the button.
     * @param resourceId Drawable identifier, or zero to hide the icon.
     */
    public void setIcon(int resourceId) {
        Utils.verifyOnMainThread();

        View button = buttonRef.get();
        if (button instanceof ImageView imageButton) {
            imageButton.setImageResource(resourceId);
            imageButton.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        }
    }

    /**
     * Sets the alpha of the button's image drawable (0-255).
     * Unlike {@link View#setAlpha}, this is not overridden by visibility animations.
     */
    public void setImageAlpha(int alpha) {
        Utils.verifyOnMainThread();

        View button = buttonRef.get();
        if (button instanceof ImageView imageButton) {
            imageButton.setImageAlpha(alpha);
        }
    }

    /**
     * Sets the text to be displayed on the text overlay.
     * @param text The text to set on the overlay, or null to clear the text.
     */
    public void setTextOverlay(CharSequence text) {
        Utils.verifyOnMainThread();

        TextView textOverlay = textOverlayRef.get();
        if (textOverlay != null) {
            textOverlay.setText(text);
        }
    }

    public void setVisibility(int visiblity) {
        Utils.verifyOnMainThread();
        View button = buttonRef.get();
        if (button != null) {
            button.setVisibility(visiblity);
        }
    }
}
