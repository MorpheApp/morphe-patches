/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6278
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.text.InputType;
import android.text.method.DigitsKeyListener;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Locale;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.AfterTextChanged;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SheetBottomDialog;
import app.morphe.extension.shared.ui.SliderMoved;

/** Shared player sheet for the overflow and native playback speed actions. */
final class PlaybackSpeedSheet {
    /**
     * The slider and the buttons change a factor in hundredths, the precision it is shown with.
     */
    private static final int STEPS_PER_FACTOR = 100;

    private static WeakReference<SheetBottomDialog.SlideDialog> activeDialog = new WeakReference<>(null);

    private final FactorControls speed;
    private final FactorControls pitch;
    private final Switch link;
    private final SheetBottomDialog.SlideDialog dialog;
    private String independentPitch;

    static void show(Activity activity) {
        SheetBottomDialog.SlideDialog shown = activeDialog.get();
        if (shown != null && shown.isShowing()) return;
        PlaybackSpeedSheet sheet = new PlaybackSpeedSheet(activity);
        sheet.dialog.show();
        activeDialog = new WeakReference<>(sheet.dialog);
    }

    // A dialog window is not drawn edge to edge, so resizing for the keyboard still applies to it.
    @SuppressWarnings("deprecation")
    private PlaybackSpeedSheet(Activity activity) {
        LinearLayout sheet = SheetBottomDialog.createMainLayout(activity,
                str("morphe_music_playback_speed_sheet_title"));
        sheet.setFocusableInTouchMode(true);

        LinearLayout controls = new LinearLayout(activity);
        controls.setOrientation(LinearLayout.VERTICAL);
        SheetBottomDialog.addScrollableContent(sheet, controls, 55);

        speed = new FactorControls(activity, str("morphe_music_playback_speed_factor_title"),
                Settings.PLAYBACK_SPEED.get());
        pitch = new FactorControls(activity, str("morphe_music_playback_pitch_factor_title"),
                Settings.PLAYBACK_PITCH.get());
        controls.addView(speed);
        controls.addView(pitch);
        independentPitch = pitch.input.getText().toString();

        link = CustomDialog.createSwitch(activity,
                str("morphe_music_playback_speed_change_pitch_title"), Settings.PLAYBACK_SPEED_CHANGE_PITCH.get());
        controls.addView(link);
        updateLink();
        link.setOnCheckedChangeListener((button, linked) -> {
            if (linked) independentPitch = pitch.input.getText().toString();
            updateLink();
        });
        speed.input.addTextChangedListener((AfterTextChanged) text -> {
            if (link.isChecked()) pitch.input.setText(text);
        });

        TextView defaultNote = CustomDialog.createSecondaryText(activity,
                str("morphe_music_playback_factor_default"), 14);
        defaultNote.setPadding(0, Dim.dp4, 0, 0);
        controls.addView(defaultNote);

        sheet.addView(CustomDialog.createButtonRow(activity,
                CustomDialog.createButton(activity, str("morphe_settings_reset"), this::reset),
                CustomDialog.createAccentButton(activity, str("morphe_music_playback_speed_apply"), this::apply)));

        dialog = SheetBottomDialog.createSlideDialog(activity, sheet);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        }
        sheet.requestFocus();
    }

    private static String formatFactor(float factor) {
        return String.format(Locale.US, "%.2f", factor);
    }

    private void updateLink() {
        final boolean linked = link.isChecked();
        pitch.setEditable(!linked);
        pitch.setText(linked ? speed.input.getText().toString() : independentPitch);
    }

    private void reset() {
        link.setChecked(false);
        speed.setText(formatFactor(PlaybackSpeedPatch.DEFAULT_FACTOR));
        pitch.setText(formatFactor(PlaybackSpeedPatch.DEFAULT_FACTOR));
    }

    private void apply() {
        Float speedFactor = speed.readFactor();
        if (speedFactor == null) return;

        final boolean linked = link.isChecked();
        Float pitchFactor;
        if (linked) {
            // Keep the pitch to use when the speed and pitch are not linked anymore.
            pitchFactor = PlaybackSpeedPatch.parseFactor(independentPitch);
            if (pitchFactor == null) pitchFactor = Settings.PLAYBACK_PITCH.get();
        } else {
            pitchFactor = pitch.readFactor();
            if (pitchFactor == null) return;
        }

        PlaybackSpeedPatch.saveSettings(speedFactor, pitchFactor, linked);
        dialog.dismissImmediately();
    }

    /**
     * Name and value of a factor, above a slider between the buttons that change it by one step.
     */
    private final class FactorControls extends LinearLayout {
        final EditText input;
        private final SeekBar slider;
        private final Button minus;
        private final Button plus;

        FactorControls(Context context, String title, float factor) {
            super(context);
            setOrientation(VERTICAL);
            setPadding(0, 0, 0, Dim.dp16);

            input = CustomDialog.createEditText(context);
            input.setId(View.generateViewId());
            input.setSingleLine(true);
            input.setKeyListener(DigitsKeyListener.getInstance("0123456789.,xX×"));
            input.setRawInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
            input.setText(formatFactor(factor));
            input.setGravity(Gravity.CENTER);
            input.setSelectAllOnFocus(true);
            input.setImeOptions(EditorInfo.IME_ACTION_DONE);
            input.setOnEditorActionListener((view, action, event) -> {
                if (action != EditorInfo.IME_ACTION_DONE) return false;
                apply();
                return true;
            });

            TextView label = CustomDialog.createBoldText(context, title, 16);
            label.setLabelFor(input.getId());
            LinearLayout header = new LinearLayout(context);
            header.setGravity(Gravity.CENTER_VERTICAL);
            header.addView(label, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
            header.addView(input, new LayoutParams(Dim.dp(80), LayoutParams.WRAP_CONTENT));
            addView(header);

            slider = SheetBottomDialog.createSlider(context);
            slider.setMax(toSteps(PlaybackSpeedPatch.MAX_FACTOR) - toSteps(PlaybackSpeedPatch.MIN_FACTOR));
            slider.setContentDescription(title);
            minus = SheetBottomDialog.createStepButton(context, false);
            minus.setContentDescription(str("morphe_music_playback_step_down", title));
            minus.setOnClickListener(view -> step(-1));
            plus = SheetBottomDialog.createStepButton(context, true);
            plus.setContentDescription(str("morphe_music_playback_step_up", title));
            plus.setOnClickListener(view -> step(1));

            LinearLayout sliderRow = SheetBottomDialog.createStepSliderRow(context, minus, slider, plus);
            sliderRow.setPadding(0, Dim.dp8, 0, 0);
            addView(sliderRow);

            showOnSlider(factor);
            slider.setOnSeekBarChangeListener((SliderMoved) (bar, progress, fromUser) -> {
                if (fromUser) setSteps(progress + toSteps(PlaybackSpeedPatch.MIN_FACTOR));
            });
            input.addTextChangedListener((AfterTextChanged) text -> {
                // The slider stays at the last valid value while a partial one is typed.
                Float typed = PlaybackSpeedPatch.parseFactor(text.toString());
                if (typed != null) showOnSlider(typed);
            });
        }

        private static int toSteps(float factor) {
            return Math.round(factor * STEPS_PER_FACTOR);
        }

        private void showOnSlider(float factor) {
            slider.setProgress(toSteps(factor) - toSteps(PlaybackSpeedPatch.MIN_FACTOR));
        }

        private void setSteps(int steps) {
            setText(formatFactor(Utils.clamp((float) steps / STEPS_PER_FACTOR,
                    PlaybackSpeedPatch.MIN_FACTOR, PlaybackSpeedPatch.MAX_FACTOR)));
        }

        private void step(int steps) {
            Float factor = readFactor();
            if (factor != null) setSteps(toSteps(factor) + steps);
        }

        void setText(String text) {
            input.setError(null);
            input.setText(text);
            input.setSelection(input.length());
        }

        void setEditable(boolean enabled) {
            for (View control : new View[]{input, slider, minus, plus}) {
                CustomDialog.setEnabled(control, enabled);
            }
        }

        @Nullable
        Float readFactor() {
            Float factor = PlaybackSpeedPatch.parseFactor(input.getText().toString());
            if (factor == null) {
                input.setError(str("morphe_music_playback_factor_error"));
                input.requestFocus();
            }
            return factor;
        }
    }
}
