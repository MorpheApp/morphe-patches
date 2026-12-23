/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4621
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.preference.Preference;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.IntegerSetting;
import app.morphe.extension.shared.settings.preference.SeekBarPreference.SeekBarConfig;
import app.morphe.extension.shared.ui.ChoiceGroup;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SliderMoved;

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

    /**
     * Draws the screen behind a preview of glass, with content so the translucency of the glass shows.
     *
     * @param contentBottom Bottom of the content, as a fraction of the height.
     */
    protected static void drawPreviewScreen(Canvas canvas, Paint paint, RectF rect,
                                            float width, float height, float contentBottom) {
        final boolean dark = Utils.isDarkModeEnabled();
        final float corner = Dim.dp12;

        rect.set(0, 0, width, height);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(dark ? Color.rgb(24, 24, 24) : Color.rgb(236, 236, 236));
        canvas.drawRoundRect(rect, corner, corner, paint);

        paint.setColor(dark ? Color.rgb(70, 90, 130) : Color.rgb(150, 180, 230));
        rect.set(width * 0.06f, height * 0.12f, width * 0.55f, height * contentBottom);
        canvas.drawRoundRect(rect, corner, corner, paint);
        paint.setColor(dark ? Color.rgb(130, 70, 70) : Color.rgb(240, 170, 160));
        rect.set(width * 0.6f, height * 0.12f, width * 0.94f, height * contentBottom);
        canvas.drawRoundRect(rect, corner, corner, paint);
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

        List<Profile> profiles = getProfiles();
        IntegerSetting[] settings = profiles.get(0).settings();
        String[] titleKeys = getTitleKeys();
        int[][] pending = new int[profiles.size()][settings.length];
        for (int profile = 0; profile < profiles.size(); profile++) {
            for (int i = 0; i < settings.length; i++) {
                pending[profile][i] = SeekBarPreference.clampToRange(profiles.get(profile).settings()[i]);
            }
        }

        ChoiceGroup<Integer> selector = ChoiceGroup.chips(context);
        if (profiles.size() > 1) {
            List<Integer> indexes = new ArrayList<>();
            for (int i = 0; i < profiles.size(); i++) indexes.add(i);
            selector.setOptions(indexes, i -> profiles.get(i).label());
            selector.setChecked(initialProfile());
        }
        View preview = createPreview(context, pending[activeProfile(selector)]);
        Runnable update = () -> updatePreview(preview, pending[activeProfile(selector)], activeProfile(selector));

        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, Dim.dp8, 0, Dim.dp8);
        if (profiles.size() > 1) {
            LinearLayout.LayoutParams selectorParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            selectorParams.bottomMargin = Dim.dp8;
            content.addView(selector.getView(), selectorParams);
        }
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
            seekBar.setOnSeekBarChangeListener((SliderMoved) (bar, progress, fromUser) -> {
                if (!fromUser) return;
                pending[activeProfile(selector)][index] = SeekBarPreference.progressToValue(config, progress);
                value.setText(SeekBarPreference.formatLabel(pending[activeProfile(selector)][index], config));
                update.run();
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
        selector.setOnPicked(profile -> showProfile.run());
        showProfile.run();

        new CustomDialog.Builder(context)
                .setTitle(getTitle() != null ? getTitle().toString() : "")
                .addScrollableContent(content)
                .setOkButton(() -> {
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
                })
                .setCancelButton()
                .setNeutralButton(str("morphe_settings_reset"), () -> {
                    int profile = activeProfile(selector);
                    IntegerSetting[] profileSettings = profiles.get(profile).settings();
                    for (int i = 0; i < settings.length; i++) pending[profile][i] = profileSettings[i].defaultValue;
                    resetProfileControls(profile);
                    showProfile.run();
                })
                .keepOpenOnNeutralClick()
                .show();
    }

    private static int activeProfile(ChoiceGroup<Integer> selector) {
        Integer profile = selector.getChecked();
        return profile == null ? 0 : profile;
    }
}
