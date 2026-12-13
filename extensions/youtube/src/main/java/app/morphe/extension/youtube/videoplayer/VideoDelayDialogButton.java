/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3867
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.videoplayer;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.lang.ref.WeakReference;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.shared.settings.preference.SeekBarPreference.SeekBarConfig;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SheetBottomDialog;
import app.morphe.extension.youtube.patches.playback.speed.CustomPlaybackSpeedPatch;
import app.morphe.extension.youtube.patches.utils.FlyoutUtils;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PipDismissHelper;

@SuppressWarnings("unused")
public class VideoDelayDialogButton {

    private static WeakReference<TextView> overlayTextRef = new WeakReference<>(null);

    /**
     * Injection point.
     */
    public static void initializeButton(View controlsView) {
        try {
            if (!Settings.VIDEO_DELAY_OVERLAY_BUTTON.get()) {
                return;
            }

            overlayTextRef = new WeakReference<>(PlayerOverlayButton.addTextButton(
                    controlsView,
                    PlayerButton.VIDEO_DELAY,
                    view -> showDialog(view.getContext()),
                    view -> {
                        setDelay(0);
                        return true;
                    }
            ));

            updateButtonAppearance();
        } catch (Exception ex) {
            Logger.printException(() -> "initializeButton failure", ex);
        }
    }

    /**
     * Adds a menu item to the player settings flyout menu.
     */
    public static int addFlyoutButton(Object flyoutPanel, int nextButtonIndex, boolean isTopFlyout) {
        if (Settings.VIDEO_DELAY_FLYOUT_BUTTON.get() && isTopFlyout) {
            Drawable icon = ResourceUtils.getDrawable("morphe_ic_video_delay");

            nextButtonIndex = FlyoutUtils.addFlyoutButton(
                    flyoutPanel,
                    icon,
                    str("morphe_video_delay_title"),
                    v -> {
                        FlyoutUtils.dismissFlyout();
                        showDialog(v.getContext());
                    },
                    nextButtonIndex
            );
        }
        return nextButtonIndex;
    }

    /**
     * Saves the delay and updates the player button.
     * The new delay applies immediately, as the renderers read it on every playback loop.
     */
    private static void setDelay(int delayMs) {
        Settings.VIDEO_DELAY.save(delayMs);
        updateButtonAppearance();
    }

    /**
     * Updates the button text to show the current delay.
     * Can be called from any thread.
     */
    public static void updateButtonAppearance() {
        Utils.runOnMainThread(() -> {
            try {
                // The button has room for about 4 characters, so the delay is shown in milliseconds without a unit.
                String delayText = String.valueOf(SeekBarPreference.clampToRange(Settings.VIDEO_DELAY));
                TextView overlay = overlayTextRef.get();
                if (overlay != null) {
                    overlay.setText(delayText);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "updateButtonAppearance failure", ex);
            }
        });
    }

    /**
     * Shows a dialog with a slider and a number field for adjusting the delay.
     * Changes are applied immediately, so the sync can be adjusted while the video plays.
     */
    private static void showDialog(Context context) {
        try {
            SeekBarConfig config = SeekBarPreference.configFor(Settings.VIDEO_DELAY);
            if (config == null) return;

            final int foregroundColor = ThemeUtils.getAppForegroundColor();

            LinearLayout mainLayout = SheetBottomDialog.createMainLayout(context, str("morphe_video_delay_title"));

            SeekBar slider = SheetBottomDialog.createSlider(context);
            slider.setMax((config.max() - config.min()) / config.step());
            slider.setProgress(SeekBarPreference.valueToProgress(config, Settings.VIDEO_DELAY.get()));

            // The slider has too many steps to select each one by touch, so -/+ adjust by a single step.
            Button minusButton = CustomPlaybackSpeedPatch.createStyledButton(context, false);
            Button plusButton = CustomPlaybackSpeedPatch.createStyledButton(context, true);

            LinearLayout sliderLayout = createSliderLayout(context, minusButton, slider, plusButton);

            EditText inputField = new EditText(context);
            inputField.setHint(str("morphe_video_delay_dialog_input_hint"));
            inputField.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED);
            inputField.setImeOptions(EditorInfo.IME_ACTION_DONE);
            inputField.setFilters(new InputFilter[]{
                    new InputFilter.LengthFilter(Math.max(String.valueOf(config.min()).length(),
                        String.valueOf(config.max()).length()))
            });
            inputField.setTextColor(foregroundColor);
            inputField.setHintTextColor(Color.GRAY);
            inputField.setBackgroundColor(Color.TRANSPARENT);
            inputField.setPadding(0, 0, 0, 0);
            inputField.setText(String.valueOf(SeekBarPreference.clampToRange(Settings.VIDEO_DELAY)));
            inputField.setLayoutParams(new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView unitView = new TextView(context);
            unitView.setText(config.unit());
            unitView.setTextColor(Color.GRAY);

            LinearLayout fieldBox = new LinearLayout(context);
            fieldBox.setOrientation(LinearLayout.HORIZONTAL);
            fieldBox.setGravity(Gravity.CENTER_VERTICAL);
            CustomDialog.styleCard(fieldBox);
            fieldBox.addView(inputField);
            fieldBox.addView(unitView);

            // Keeps the slider and the number field from updating each other in a loop.
            final boolean[] isUpdating = {false};

            slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (!fromUser || isUpdating[0]) return;
                    final int delayMs = SeekBarPreference.progressToValue(config, progress);
                    setDelay(delayMs);

                    isUpdating[0] = true;
                    inputField.setText(String.valueOf(delayMs));
                    inputField.setSelection(inputField.getText().length());
                    isUpdating[0] = false;
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {}

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {}
            });

            inputField.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

                @Override
                public void onTextChanged(CharSequence s, int start, int before, int count) {}

                @Override
                public void afterTextChanged(Editable s) {
                    if (isUpdating[0]) return;
                    final int delayMs;
                    try {
                        delayMs = Utils.clamp(Integer.parseInt(s.toString()), config.min(), config.max());
                    } catch (NumberFormatException ex) {
                        return; // Empty field.
                    }
                    setDelay(delayMs);

                    isUpdating[0] = true;
                    slider.setProgress(SeekBarPreference.valueToProgress(config, delayMs));
                    isUpdating[0] = false;
                }
            });

            // Changing the number field also saves the delay and moves the slider.
            minusButton.setOnClickListener(v -> inputField.setText(String.valueOf(Math.max(config.min(),
                    SeekBarPreference.clampToRange(Settings.VIDEO_DELAY) - config.step()))));
            plusButton.setOnClickListener(v -> inputField.setText(String.valueOf(Math.min(config.max(),
                    SeekBarPreference.clampToRange(Settings.VIDEO_DELAY) + config.step()))));

            mainLayout.addView(sliderLayout);
            mainLayout.addView(fieldBox);

            SheetBottomDialog.SlideDialog dialog = SheetBottomDialog.createSlideDialog(context, mainLayout);

            // Shows the clamped value if a number outside the range was typed.
            PipDismissHelper.dismissOnPip(dialog, VideoDelayDialogButton::updateButtonAppearance);
            dialog.show();
        } catch (Exception ex) {
            Logger.printException(() -> "showDialog failure", ex);
        }
    }

    private static LinearLayout createSliderLayout(Context context, Button minusButton,
                                                   SeekBar slider, Button plusButton) {
        LinearLayout sliderLayout = new LinearLayout(context);
        sliderLayout.setOrientation(LinearLayout.HORIZONTAL);
        sliderLayout.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams sliderLayoutParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sliderLayoutParams.setMargins(0, Dim.dp8, 0, Dim.dp16);
        sliderLayout.setLayoutParams(sliderLayoutParams);
        sliderLayout.addView(minusButton);
        sliderLayout.addView(slider);
        sliderLayout.addView(plusButton);
        return sliderLayout;
    }
}
