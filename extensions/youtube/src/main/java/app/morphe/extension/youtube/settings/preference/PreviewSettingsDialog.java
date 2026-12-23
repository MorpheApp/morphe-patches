/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.content.res.ColorStateList;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;

import app.morphe.extension.shared.ui.ChoiceGroup;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

/**
 * A settings dialog with a live preview above controls that scroll,
 * used by the settings that are edited together in one dialog.
 */
public final class PreviewSettingsDialog {

    private static final float TITLE_TEXT_SIZE = 14;
    private static final float SUMMARY_TEXT_SIZE = 12;
    private static final int PREVIEW_CORNER_RADIUS_DP = 12;

    private final Context context;
    private final int accentColor;
    private final LinearLayout controls;
    private final CustomDialog.Builder builder;

    /**
     * @param previewHeight The height of the preview, in pixels.
     */
    public PreviewSettingsDialog(Context context, String title, View preview, int previewHeight) {
        this.context = context;
        TypedValue accent = new TypedValue();
        context.getTheme().resolveAttribute(android.R.attr.colorAccent, accent, true);
        this.accentColor = accent.data;
        controls = new LinearLayout(context);
        controls.setOrientation(LinearLayout.VERTICAL);

        FrameLayout previewFrame = new FrameLayout(context);
        previewFrame.setBackground(CustomDialog.createRoundedBackground(PREVIEW_CORNER_RADIUS_DP, 0));
        previewFrame.setClipToOutline(true);
        previewFrame.addView(preview, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams previewParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, previewHeight);
        previewParams.bottomMargin = Dim.dp8;

        builder = new CustomDialog.Builder(context)
                .setTitle(title)
                .addContent(previewFrame, previewParams)
                .addScrollableContent(controls);
    }

    /**
     * Adds a view below the controls added before it.
     */
    public void addControl(View view) {
        controls.addView(view);
    }

    public void addSectionTitle(String title) {
        controls.addView(CustomDialog.createSectionTitle(context, title));
    }

    /**
     * Adds chips with one option checked.
     *
     * @param checked The option checked, or null for none.
     */
    public <T> ChoiceGroup<T> addChips(List<T> options, Function<T, String> label,
                                       @Nullable T checked, Consumer<T> onPicked) {
        ChoiceGroup<T> chips = ChoiceGroup.chips(context, onPicked);
        chips.setOptions(options, label);
        chips.setChecked(checked);
        View view = chips.getView();
        view.setPadding(0, Dim.dp4, 0, Dim.dp8);
        controls.addView(view);
        return chips;
    }

    /**
     * Adds a row of equally sized buttons.
     */
    public LinearLayout addButtonRow(Button... buttons) {
        LinearLayout row = CustomDialog.createButtonRow(context, buttons);
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) row.getLayoutParams();
        params.setMargins(0, Dim.dp8, 0, Dim.dp8);
        controls.addView(row);
        return row;
    }

    /**
     * Adds dimmed text, such as a note below the controls.
     */
    public void addNote(String text) {
        TextView note = CustomDialog.createSecondaryText(context, text, SUMMARY_TEXT_SIZE);
        note.setPadding(0, Dim.dp8, 0, 0);
        controls.addView(note);
    }

    /**
     * Adds a switch with a summary below it.
     */
    public Switch addSwitch(String title, @Nullable String summary, boolean checked, Consumer<Boolean> onChanged) {
        Switch view = CustomDialog.createSwitch(context, title, checked);
        view.setTextSize(TITLE_TEXT_SIZE);
        view.setOnCheckedChangeListener((button, isChecked) -> onChanged.accept(isChecked));
        controls.addView(view);
        addSummary(summary);
        return view;
    }

    private void addSummary(@Nullable String summary) {
        if (summary == null) return;
        TextView view = CustomDialog.createSecondaryText(context, summary, SUMMARY_TEXT_SIZE);
        view.setPadding(0, 0, 0, Dim.dp6);
        controls.addView(view);
    }

    /**
     * A slider with its title and value.
     */
    public static final class Slider {
        private final SeekBar seekBar;
        private final TextView valueText;
        private final int min;
        private final String format;

        private Slider(SeekBar seekBar, TextView valueText, int min, String format) {
            this.seekBar = seekBar;
            this.valueText = valueText;
            this.min = min;
            this.format = format;
        }

        /**
         * Shows a value set elsewhere, such as by a reset.
         */
        public void setValue(int value) {
            seekBar.setProgress(value - min);
            valueText.setText(String.format(format, value));
        }
    }

    /**
     * Adds a slider with its title, value and summary.
     *
     * @param format    Format of the value, such as "%d%%".
     * @param onChanged Called while the slider moves.
     * @param onStopped Called when the slider is let go, such as to save the value.
     */
    public Slider addSlider(String title, @Nullable String summary, int min, int max, int value, String format,
                            IntConsumer onChanged, Runnable onStopped) {
        LinearLayout header = new LinearLayout(context);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, Dim.dp8, 0, 0);
        TextView titleView = CustomDialog.createText(context, title, TITLE_TEXT_SIZE);
        header.addView(titleView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView valueText = CustomDialog.createText(context, "", TITLE_TEXT_SIZE);
        valueText.setTextColor(accentColor);
        valueText.setPaddingRelative(Dim.dp8, 0, 0, 0);
        header.addView(valueText);
        controls.addView(header);

        SeekBar seekBar = new SeekBar(context);
        seekBar.setId(View.generateViewId());
        titleView.setLabelFor(seekBar.getId());
        seekBar.setContentDescription(title);
        seekBar.setProgressTintList(ColorStateList.valueOf(accentColor));
        seekBar.setThumbTintList(ColorStateList.valueOf(accentColor));
        seekBar.setMax(max - min);
        Slider slider = new Slider(seekBar, valueText, min, format);
        slider.setValue(value);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                final int current = min + progress;
                valueText.setText(String.format(format, current));
                if (fromUser) onChanged.accept(current);
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                onStopped.run();
            }
        });
        controls.addView(seekBar);
        addSummary(summary);
        return slider;
    }

    /**
     * Adds a Reset button that keeps the dialog open.
     */
    public void setResetButton(Runnable onReset) {
        builder.setNeutralButton(str("morphe_settings_reset"), onReset).keepOpenOnNeutralClick();
    }

    /**
     * Shows the dialog with an OK button.
     *
     * @param onDismissed Called when the dialog is closed in any way.
     */
    public void show(Runnable onDismissed) {
        CustomDialog dialog = builder.setOkButton().build();
        dialog.getDialog().setOnDismissListener(d -> onDismissed.run());
        dialog.show();
    }
}
