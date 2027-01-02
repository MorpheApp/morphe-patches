/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.Menu.MenuNavigationItemRenderer;
import app.morphe.extension.shared.ui.ChoiceGroup;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SheetBottomDialog;
import app.morphe.extension.shared.ui.SliderMoved;

/**
 * Adds Smart loudness control to the player menu.
 */
@SuppressWarnings("unused")
public final class SmartLoudnessMenuPatch {

    /**
     * Icon of a gear.
     */
    private static final int ICON_TYPE_SETTINGS_MATERIAL = 189;

    private static final int TEXT_SIZE_TITLE = 16;
    private static final int TEXT_SIZE_BODY = 14;
    private static final int TEXT_SIZE_CAPTION = 12;

    /**
     * Font scale above which the gain options are listed vertically.
     */
    private static final float LARGE_FONT_SCALE = 1.5f;

    private static final PlayerMenuItem MENU_ITEM = new PlayerMenuItem(
            Settings.SMART_LOUDNESS::get,
            "morphe_music_smart_loudness_title",
            ICON_TYPE_SETTINGS_MATERIAL,
            item -> item.setMorpheSmartLoudness(true),
            MenuNavigationItemRenderer::getMorpheSmartLoudness,
            SmartLoudnessMenuPatch::showDialog
    );

    private SmartLoudnessMenuPatch() {
    }

    /**
     * Injection point.
     *
     * @param items The items that the app adds to the end of the player menu.
     * @return The menu item renderer of the Smart loudness item, or null if the menu gets none.
     */
    @Nullable
    public static byte[] getSmartLoudnessMenuItem(List<?> items) {
        return MENU_ITEM.create(items);
    }

    /**
     * Injection point.
     * Called on the main thread when an item of a menu is clicked, before the app closes the menu.
     */
    public static void onMenuItemClick(@Nullable Object item) {
        MENU_ITEM.handleClick(item);
    }

    private static void showDialog() {
        try {
            Activity activity = Utils.getActivity();
            if (activity == null) {
                Logger.printException(() -> "No activity to show the Smart loudness dialog in");
                return;
            }

            LinearLayout content = new LinearLayout(activity);
            content.setOrientation(LinearLayout.VERTICAL);
            content.setPadding(0, 0, 0, Dim.dp16);

            addTargetViews(activity, content);
            addGainViews(activity, content);
            addSongBoostViews(activity, content);

            CustomDialog.Builder builder = new CustomDialog.Builder(activity)
                    .setTitle(str("morphe_music_smart_loudness_title"))
                    .addScrollableContent(content)
                    .setOkButton(str("morphe_settings_close"));
            if (SoundFxEngine.isAvailable()) {
                builder.setNeutralButton(str("morphe_music_sound_studio_title"), () -> SoundFxDialog.show(activity));
            }
            builder.show();
        } catch (Exception ex) {
            Logger.printException(() -> "showDialog failure", ex);
        }
    }

    private static void addTargetViews(Context context, LinearLayout content) {
        String title = str("morphe_music_smart_loudness_target_title");
        TextView targetValue = addTitleRow(context, content, title, targetText(SmartLoudnessPatch.target()), 0);
        SeekBar slider = addSlider(context, content, title,
                SmartLoudnessPatch.MAX_TARGET - SmartLoudnessPatch.MIN_TARGET,
                SmartLoudnessPatch.target() - SmartLoudnessPatch.MIN_TARGET);
        slider.setOnSeekBarChangeListener((SliderMoved) (bar, progress, fromUser) -> {
            if (!fromUser) return;
            final int target = SmartLoudnessPatch.MIN_TARGET + progress;
            Settings.SMART_LOUDNESS_TARGET.save(target);
            targetValue.setText(targetText(target));
        });

        LinearLayout limits = new LinearLayout(context);
        limits.addView(CustomDialog.createText(context, targetText(SmartLoudnessPatch.MIN_TARGET), TEXT_SIZE_CAPTION),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        TextView maxLabel = CustomDialog.createText(context,
                targetText(SmartLoudnessPatch.MAX_TARGET), TEXT_SIZE_CAPTION);
        maxLabel.setGravity(Gravity.END);
        limits.addView(maxLabel);
        content.addView(limits);
    }

    private static void addGainViews(Activity activity, LinearLayout content) {
        TextView gainLabel = CustomDialog.createBoldText(activity,
                str("morphe_music_smart_loudness_max_gain"), TEXT_SIZE_TITLE);
        gainLabel.setPadding(0, Dim.dp16, 0, 0);
        content.addView(gainLabel);

        TextView warning = CustomDialog.createText(activity, "", TEXT_SIZE_BODY);
        warning.setPadding(0, 0, 0, Dim.dp8);
        warning.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);

        ChoiceGroup<Integer> gains = activity.getResources().getConfiguration().fontScale >= LARGE_FONT_SCALE
                ? ChoiceGroup.list(activity)
                : ChoiceGroup.chips(activity);
        gains.setOnPicked(gain -> {
            Runnable apply = () -> {
                Settings.SMART_LOUDNESS_MAX_GAIN.save(gain);
                gains.setChecked(gain);
                updateGainWarning(warning);
            };
            if (needsHighGainConfirmation(gain)) {
                // Keep the saved option checked until the gain is confirmed.
                gains.setChecked(SmartLoudnessPatch.maximumGainDb());
                confirmHighGain(activity, gain, apply);
            } else {
                apply.run();
            }
        });
        List<Integer> options = new ArrayList<>();
        for (int gain : SmartLoudnessPatch.MAX_GAIN_OPTIONS_DB) options.add(gain);
        gains.setOptions(options, gain -> str("morphe_music_smart_loudness_gain_value", gain));
        gains.setChecked(SmartLoudnessPatch.maximumGainDb());
        LinearLayout.LayoutParams gainsParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        gainsParams.topMargin = Dim.dp8;
        gainsParams.bottomMargin = Dim.dp8;
        content.addView(gains.getView(), gainsParams);
        content.addView(warning);
        updateGainWarning(warning);

        Switch autoLimit = CustomDialog.createSwitch(activity,
                str("morphe_music_smart_loudness_auto_limit"), Settings.SMART_LOUDNESS_AUTO_LIMIT.get());
        autoLimit.setOnClickListener(view -> {
            final boolean checked = autoLimit.isChecked();
            Runnable apply = () -> {
                Settings.SMART_LOUDNESS_AUTO_LIMIT.save(checked);
                autoLimit.setChecked(checked);
                updateGainWarning(warning);
            };
            final int gain = SmartLoudnessPatch.maximumGainDb();
            if (!checked && needsHighGainConfirmation(gain)) {
                // Keep it on until the gain is confirmed.
                autoLimit.setChecked(true);
                confirmHighGain(activity, gain, apply);
            } else {
                apply.run();
            }
        });
        content.addView(autoLimit);
        content.addView(CustomDialog.createText(activity,
                str("morphe_music_smart_loudness_auto_limit_summary"), TEXT_SIZE_BODY));
    }

    private static void addSongBoostViews(Context context, LinearLayout content) {
        String title = str("morphe_music_smart_loudness_song_boost");
        final int percent = SmartLoudnessPatch.songBoostPercent();
        TextView boostValue = addTitleRow(context, content, title, songBoostText(percent), Dim.dp16);
        SeekBar slider = addSlider(context, content, title, SmartLoudnessPatch.MAX_SONG_BOOST_PERCENT, percent);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            private boolean tracking;

            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                boostValue.setText(songBoostText(progress));
                // Keys and accessibility actions change the progress without a touch.
                if (fromUser && !tracking) saveSongBoost(bar);
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
                tracking = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                tracking = false;
                saveSongBoost(bar);
            }
        });
        content.addView(CustomDialog.createText(context,
                str("morphe_music_smart_loudness_song_boost_summary"), TEXT_SIZE_BODY));
    }

    /**
     * @return The view of the value, at the end of the row.
     */
    private static TextView addTitleRow(Context context, LinearLayout content, String title, String value,
                                        int topPadding) {
        LinearLayout row = new LinearLayout(context);
        row.setPadding(0, topPadding, 0, 0);
        row.addView(CustomDialog.createBoldText(context, title, TEXT_SIZE_TITLE),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        TextView valueView = CustomDialog.createText(context, value, TEXT_SIZE_TITLE);
        row.addView(valueView);
        content.addView(row);
        return valueView;
    }

    private static SeekBar addSlider(Context context, LinearLayout content, String title, int max, int progress) {
        SeekBar slider = SheetBottomDialog.createSlider(context);
        slider.setContentDescription(title);
        slider.setMax(max);
        slider.setProgress(progress);
        content.addView(slider, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        return slider;
    }

    private static void saveSongBoost(SeekBar slider) {
        final int percent = slider.getProgress();
        final int saved = SmartLoudnessPatch.songBoostPercent();
        if (percent <= SmartLoudnessPatch.SONG_BOOST_CONFIRM_PERCENT
                || saved > SmartLoudnessPatch.SONG_BOOST_CONFIRM_PERCENT) {
            Settings.SMART_LOUDNESS_SONG_BOOST.save(percent);
            return;
        }

        // Keep the saved boost until the higher boost is confirmed.
        slider.setProgress(saved);
        new CustomDialog.Builder(slider.getContext())
                .setTitle(str("morphe_music_smart_loudness_song_boost"))
                .setMessage(str("morphe_music_smart_loudness_song_boost_confirm", percent))
                .setOkButton(() -> {
                    Settings.SMART_LOUDNESS_SONG_BOOST.save(percent);
                    slider.setProgress(percent);
                })
                .setCancelButton()
                .show();
    }

    private static String songBoostText(int percent) {
        return str("morphe_music_smart_loudness_song_boost_value", percent, SmartLoudnessPatch.songBoostDb(percent));
    }

    private static boolean needsHighGainConfirmation(int gain) {
        return gain > SmartLoudnessPatch.DEFAULT_MAX_GAIN_DB && gain > Settings.SMART_LOUDNESS_CONFIRMED_GAIN.get();
    }

    private static void confirmHighGain(Context context, int gain, Runnable apply) {
        new CustomDialog.Builder(context)
                .setTitle(str("morphe_music_smart_loudness_max_gain"))
                .setMessage(str("morphe_music_smart_loudness_confirm_gain", gain))
                .setOkButton(() -> {
                    Settings.SMART_LOUDNESS_CONFIRMED_GAIN.save(gain);
                    apply.run();
                })
                .setCancelButton()
                .show();
    }

    private static String targetText(int target) {
        return str("morphe_music_smart_loudness_target_value", target);
    }

    private static void updateGainWarning(TextView warning) {
        warning.setText(str("morphe_music_smart_loudness_gain_warning", SmartLoudnessPatch.effectiveMaxGainDb()));
        warning.setVisibility(SmartLoudnessPatch.maximumGainDb() > SmartLoudnessPatch.DEFAULT_MAX_GAIN_DB
                ? View.VISIBLE
                : View.GONE);
    }
}
