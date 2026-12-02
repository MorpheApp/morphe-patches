/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4621
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.preference.Preference;
import android.util.AttributeSet;
import android.util.Pair;
import android.util.TypedValue;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.List;
import java.util.Objects;

import app.morphe.extension.shared.settings.IntegerSetting;
import app.morphe.extension.shared.settings.preference.SeekBarPreference.SeekBarConfig;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

/**
 * A dialog with a slider for each of several settings, below a preview that follows the sliders.
 * The settings are saved together when the dialog is confirmed.
 * Each setting needs a {@link SeekBarConfig} registered with {@link SeekBarPreference#register}.
 */
@SuppressWarnings({"unused", "deprecation"})
public abstract class SeekBarsPreviewPreference extends Preference {

    public SeekBarsPreviewPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    /**
     * @return The settings of the sliders, in the order they are shown.
     */
    protected abstract IntegerSetting[] getSettings();

    protected record Profile(CharSequence label, IntegerSetting[] settings) {
        public Profile {}
    }

    protected List<Profile> getProfiles() {
        return List.of(new Profile("", getSettings()));
    }

    protected int initialProfile() {
        return 0;
    }

    /**
     * @return The keys of the titles of the sliders, in the same order as the settings.
     */
    protected abstract String[] getTitleKeys();

    /**
     * @param values The values of the sliders, in the same order as the settings,
     *               changed in place as the sliders move.
     * @return The preview shown above the sliders, with the width of the dialog.
     */
    protected abstract View createPreview(Context context, int[] values);

    /**
     * Called when the dialog opens and when a slider moves.
     */
    protected void updatePreview(View preview, int[] values) {
        preview.invalidate();
    }

    protected void updatePreview(View preview, int[] values, int profile) {
        updatePreview(preview, values);
    }

    /** Called for each changed setting when the dialog is confirmed. */
    protected void onSettingSaved(IntegerSetting setting) {}

    protected Runnable addProfileControls(LinearLayout content, int profileCount,
                                            java.util.function.IntSupplier activeProfile, Runnable updatePreview) {
        return () -> {};
    }

    protected void saveProfileControls() {}

    protected void resetProfileControls(int profile) {}

    @Override
    protected void onClick() {
        Context context = getContext();

        TypedValue accent = new TypedValue();
        context.getTheme().resolveAttribute(android.R.attr.colorAccent, accent, true);
        final int accentColor = accent.data;

        final List<Profile> profiles = getProfiles();
        final IntegerSetting[] settings = profiles.get(0).settings();
        final String[] titleKeys = getTitleKeys();
        final int[][] pending = new int[profiles.size()][settings.length];
        for (int profile = 0; profile < profiles.size(); profile++) {
            for (int i = 0; i < settings.length; i++) {
                pending[profile][i] = SeekBarPreference.clampToRange(profiles.get(profile).settings()[i]);
            }
        }

        RadioGroup selector = new RadioGroup(context);
        selector.setOrientation(LinearLayout.HORIZONTAL);
        if (profiles.size() > 1) {
            for (int i = 0; i < profiles.size(); i++) {
                RadioButton option = new RadioButton(context);
                option.setId(View.generateViewId());
                option.setText(profiles.get(i).label());
                option.setTextColor(ThemeUtils.getDialogTextColor());
                option.setMinHeight(Dim.dp48);
                selector.addView(option, new RadioGroup.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            }
            selector.check(selector.getChildAt(initialProfile()).getId());
        }
        View preview = createPreview(context, pending[activeProfile(selector)]);
        Runnable update = () -> updatePreview(preview, pending[activeProfile(selector)], activeProfile(selector));

        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, Dim.dp8, 0, Dim.dp8);
        if (profiles.size() > 1) content.addView(selector);
        content.addView(preview, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);

        SeekBar[] seekBars = new SeekBar[settings.length];
        TextView[] valueLabels = new TextView[settings.length];
        for (int i = 0; i < settings.length; i++) {
            final int index = i;
            SeekBarConfig config = SeekBarPreference.configFor(settings[i]);

            TextView title = new TextView(context);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            TextView value = new TextView(context);
            value.setTextColor(accentColor);
            value.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            title.setText(str(titleKeys[i]));
            value.setText(SeekBarPreference.formatLabel(pending[activeProfile(selector)][i], config));
            valueLabels[i] = value;

            LinearLayout titleRow = new LinearLayout(context);
            titleRow.setOrientation(LinearLayout.HORIZONTAL);
            titleRow.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            titleRow.addView(value, LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);

            SeekBar seekBar = new SeekBar(context);
            seekBar.setId(View.generateViewId());
            title.setLabelFor(seekBar.getId());
            seekBar.setContentDescription(title.getText());
            seekBar.setMax((Objects.requireNonNull(config).max() - config.min()) / config.step());
            seekBar.setProgress(SeekBarPreference.valueToProgress(config, pending[activeProfile(selector)][i]));
            seekBar.setProgressTintList(ColorStateList.valueOf(accentColor));
            seekBar.setThumbTintList(ColorStateList.valueOf(accentColor));
            seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                    if (!fromUser) return;
                    pending[activeProfile(selector)][index] = SeekBarPreference.progressToValue(config, progress);
                    value.setText(SeekBarPreference.formatLabel(pending[activeProfile(selector)][index], config));
                    update.run();
                }

                @Override public void onStartTrackingTouch(SeekBar bar) {}
                @Override public void onStopTrackingTouch(SeekBar bar) {}
            });
            seekBars[i] = seekBar;

            LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            titleParams.topMargin = Dim.dp8;
            content.addView(titleRow, titleParams);
            content.addView(seekBar, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        }

        Runnable showControls = addProfileControls(content, profiles.size(), () -> activeProfile(selector), update);
        Runnable showProfile = () -> {
            int profile = activeProfile(selector);
            for (int i = 0; i < settings.length; i++) {
                SeekBarConfig config = Objects.requireNonNull(SeekBarPreference.configFor(settings[i]));
                seekBars[i].setProgress(SeekBarPreference.valueToProgress(config, pending[profile][i]));
                valueLabels[i].setText(SeekBarPreference.formatLabel(pending[profile][i], config));
            }
            showControls.run();
            update.run();
        };
        selector.setOnCheckedChangeListener((group, checkedId) -> showProfile.run());
        showProfile.run();

        Pair<Dialog, LinearLayout> dialogPair = CustomDialog.create(
                context,
                getTitle() != null ? getTitle().toString() : "",
                null,
                null,
                null,
                () -> {
                    saveProfileControls();
                    for (int profile = 0; profile < profiles.size(); profile++) {
                        IntegerSetting[] profileSettings = profiles.get(profile).settings();
                        for (int i = 0; i < settings.length; i++) {
                            IntegerSetting setting = profileSettings[i];
                            if (pending[profile][i] != setting.get()) {
                                setting.save(pending[profile][i]);
                                onSettingSaved(setting);
                                if (setting.rebootApp) AbstractPreferenceFragment.setRestartNeeded();
                            }
                        }
                    }
                },
                () -> {},
                str("morphe_settings_reset"),
                () -> {
                    int profile = activeProfile(selector);
                    IntegerSetting[] profileSettings = profiles.get(profile).settings();
                    for (int i = 0; i < settings.length; i++) pending[profile][i] = profileSettings[i].defaultValue;
                    resetProfileControls(profile);
                    showProfile.run();
                },
                false
        );

        // Insert the content between the title (index 0) and the buttons (index 1).
        ScrollView scroll = new ScrollView(context);
        scroll.addView(content);
        dialogPair.second.addView(scroll, 1, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        dialogPair.first.show();
    }

    private static int activeProfile(RadioGroup selector) {
        return Math.max(0, selector.indexOfChild(selector.findViewById(selector.getCheckedRadioButtonId())));
    }
}
